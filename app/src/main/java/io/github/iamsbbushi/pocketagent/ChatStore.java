package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** User-visible conversations persist separately from the official runtime's native sessions. */
final class ChatStore {
    private static volatile ChatStore instance;
    static ChatStore loaded(){return instance;}
    private final JsonDiskFile file;
    private final CoalescingJsonWriter writer;
    private static final java.util.concurrent.Executor IO=java.util.concurrent.Executors.newSingleThreadExecutor(task->{Thread t=new Thread(task,"chat-persistence");t.setDaemon(true);return t;});
    volatile String storageError = "";
    final List<Conversation> conversations = new ArrayList<>();
    String selectedId = "";
    private SavedRetry retryInFlight;

    static synchronized ChatStore get(Context context) {
        if (instance == null) instance = new ChatStore(context.getApplicationContext());
        return instance;
    }

    private ChatStore(Context context) {
        this(new File(context.getFilesDir(), "conversations.json"));
    }

    ChatStore(File path) {
        file = new JsonDiskFile(path);
        writer=new CoalescingJsonWriter(file,IO,error->{storageError=error.getMessage()==null?error.toString():error.getMessage();android.util.Log.e("OpenCodeChat","Cannot persist async conversation",error);},ms->{if(ms>=32)android.util.Log.i("OpenCodePerf","chat_disk_ms="+ms+" thread="+Thread.currentThread().getName());});
        try {
            JSONObject root = file.read();
            if (root == null) return;
            if (root.optInt("version") < 1 || root.optInt("version") > 2) throw new java.io.IOException("未知会话版本");
            selectedId = root.optString("selected_id");
            JSONArray array = root.optJSONArray("conversations");
            if (array != null) for (int i = 0; i < array.length(); i++) {
                Conversation conversation = Conversation.from(array.getJSONObject(i));
                for (Entry entry : conversation.entries) {
                    if ("running".equals(entry.status)) {
                        entry.status = "interrupted";
                        entry.error = "上次任务中断；可继续发送消息。";
                    }
                }
                conversations.add(conversation);
            }
        } catch (Exception error) { storageError = error.getMessage(); }
    }

    synchronized Conversation current() {
        Conversation result = find(selectedId);
        if (result == null) result = create(ModelRegistry.all().get(0).id, false);
        return result;
    }

    synchronized Conversation find(String id) {
        for (Conversation item : conversations) if (item.id.equals(id)) return item;
        return null;
    }

    synchronized Conversation create(String modelId, boolean phoneMode) {
        Conversation item = new Conversation();
        item.id = UUID.randomUUID().toString();
        item.title = "新对话";
        item.titleSource = "pending";
        item.modelId = modelId;
        item.phoneMode = phoneMode;
        item.updated = System.currentTimeMillis();
        conversations.add(0, item);
        selectedId = item.id;
        save();
        return item;
    }

    synchronized void selectAsync(String id){if(find(id)!=null){selectedId=id;saveAsync();}}
    synchronized void select(String id) {
        if (find(id) != null) { selectedId = id; save(); }
    }

    record Turn(Entry user, Entry reply) {}

    /** The same user prompt is the anchor whether the user tapped their bubble or the AI reply. */
    record RetryTarget(String chatId, String userId, int revision, int index, int messageCount,
                       int laterCount, String lastId, String prompt, List<ChatAttachment> attachments) {}

    synchronized RetryTarget retryTarget(String chatId, String rowId) throws Exception {
        Conversation chat = editableConversation(chatId);
        Entry row = chat.entry(rowId);
        if (row == null) throw new IllegalArgumentException("消息已不存在");
        int index = chat.entries.indexOf(row);
        if ("assistant".equals(row.role)) {
            if (index == 0) throw new IllegalArgumentException("找不到这条回复对应的用户消息");
            Entry previous = chat.entries.get(--index);
            if (!"user".equals(previous.role) || (!row.replyTo.isEmpty() && !row.replyTo.equals(previous.id)))
                throw new IllegalArgumentException("找不到这条回复对应的用户消息");
            row = previous;
        }
        if (!"user".equals(row.role)) throw new IllegalArgumentException("找不到可重新发送的用户消息");
        int size = chat.entries.size();
        int nextTurn = index + 1;
        while (nextTurn < size && !"user".equals(chat.entries.get(nextTurn).role)) nextTurn++;
        return new RetryTarget(chatId, row.id, row.revision, index, size, size - nextTurn,
                chat.entries.get(size - 1).id, row.content, Collections.unmodifiableList(new ArrayList<>(row.attachments)));
    }

    record SavedRetry(Conversation live, Conversation staged, Turn turn) {}

    /** Stage and persist off-main before swapping visible state or starting a model. */
    SavedRetry saveRetry(RetryTarget target, String prompt, List<ChatAttachment> attachments) throws Exception {
        if (prompt == null || prompt.trim().isEmpty() || prompt.length() > RevisedConversationContext.MAX_CHARS)
            throw new IOException("重发内容不能为空或超过 256000 字");
        AttachmentStore.validateLimits(attachments);
        SavedRetry saved;
        synchronized (this) {
            if (!target.equals(retryTarget(target.chatId(), target.userId())))
                throw new IllegalStateException("消息已变化，请重新打开重试或编辑");
            Conversation live = find(target.chatId());
            Conversation staged = live.prefix(target.index());
            staged.detachContext();
            if (staged.entries.isEmpty() && (staged.wantsAiTitle() || "ai".equals(staged.titleSource))) {
                staged.title = "新对话";
                staged.titleSource = "pending";
            }
            Turn turn = staged.addTurn(prompt, attachments);
            turn.reply().runtimeStatus = "正在提交重发…";
            if (!target.prompt().equals(prompt)) {
                turn.user().contentEdited = true;
                turn.user().revision = 1;
                turn.user().editedAt = staged.updated;
            }
            saved = new SavedRetry(live, staged, turn);
            retryInFlight = saved;
        }
        try {
            // Fail before altering the original conversation if the preserved prefix cannot be sent.
            RevisedConversationContext.beforeReply(saved.staged(), saved.turn().reply().id);
            JSONObject replacement;
            synchronized (this) { replacement = snapshot(saved.live(), saved.staged()); }
            writer.writeSync(replacement, true);
            return saved;
        } catch (Exception error) {
            synchronized (this) { retryInFlight = null; }
            throw error;
        }
    }

    /** UI owner thread, while the caller still holds the message-mutation gate. */
    synchronized void publishRetry(SavedRetry saved) {
        if (retryInFlight != saved) throw new IllegalStateException("重发记录尚未保存");
        Conversation live = saved.live(), staged = saved.staged();
        live.entries.clear(); live.entries.addAll(staged.entries);
        live.title = staged.title; live.titleSource = staged.titleSource; live.updated = staged.updated;
        live.sessionId = staged.sessionId; live.contextRebuild = staged.contextRebuild;
        live.retiredSessions.clear(); live.retiredSessions.addAll(staged.retiredSessions);
        retryInFlight = null;
    }

    /** Remove a conversation without leaving it in the last-good recovery copy. */
    synchronized Conversation delete(String id) throws Exception {
        if (retryInFlight != null) throw new IllegalStateException("请等待重发保存完成");
        if (!storageError.isEmpty()) throw new java.io.IOException("会话文件异常，删除前请先备份 / 修复：" + storageError);
        int index = -1;
        for (int i = 0; i < conversations.size(); i++) if (conversations.get(i).id.equals(id)) { index = i; break; }
        if (index < 0) throw new IllegalArgumentException("找不到要删除的会话");
        Conversation removed = conversations.remove(index);
        String previous = selectedId;
        if (id.equals(selectedId)) selectedId = conversations.isEmpty() ? "" : conversations.get(0).id;
        try { writer.writeSync(snapshot(),true); }
        catch (Exception error) { conversations.add(index, removed); selectedId = previous; throw error; }
        return removed;
    }

    /** Local history mutation only. Never starts a runtime or invokes a model. */
    synchronized boolean editMessage(String conversationId, String entryId, int expectedRevision,
                                     boolean reasoning, String text, boolean affectContext) throws Exception {
        Conversation chat = editableConversation(conversationId);
        Entry entry = editableEntry(chat, entryId, expectedRevision);
        if (reasoning && !"assistant".equals(entry.role)) throw new IllegalArgumentException("用户消息没有模型思考文本");
        if (text == null || text.length() > 256000) throw new IllegalArgumentException("单条编辑内容最多 256000 字");
        if (text.equals(reasoning ? entry.reasoning : entry.content)) return false;
        String oldText = reasoning ? entry.reasoning : entry.content;
        boolean oldContentEdited = entry.contentEdited, oldReasoningEdited = entry.reasoningEdited;
        int oldRevision = entry.revision; long oldEdited = entry.editedAt;
        ContextState previous = new ContextState(chat);
        if (reasoning) { entry.reasoning = text; entry.reasoningEdited = true; }
        else { entry.content = text; entry.contentEdited = true; }
        entry.revision++; entry.editedAt = System.currentTimeMillis(); chat.updated = entry.editedAt;
        if (affectContext) chat.detachContext();
        try { writer.writeSync(snapshot(),true); }
        catch (Exception error) {
            if (reasoning) entry.reasoning = oldText; else entry.content = oldText;
            entry.contentEdited = oldContentEdited; entry.reasoningEdited = oldReasoningEdited;
            entry.revision = oldRevision; entry.editedAt = oldEdited; previous.restore(chat); throw error;
        }
        return true;
    }

    synchronized Entry deleteMessage(String conversationId, String entryId, int expectedRevision,
                                      boolean affectContext) throws Exception {
        Conversation chat = editableConversation(conversationId);
        Entry entry = editableEntry(chat, entryId, expectedRevision);
        int index = chat.entries.indexOf(entry); ContextState previous = new ContextState(chat);
        chat.entries.remove(index); chat.updated = System.currentTimeMillis();
        if (affectContext) chat.detachContext();
        try { writer.writeSync(snapshot(),true); }
        catch (Exception error) { chat.entries.add(index, entry); previous.restore(chat); throw error; }
        return entry;
    }

    private Conversation editableConversation(String id) throws Exception {
        if (retryInFlight != null) throw new IllegalStateException("请等待重发保存完成");
        if (!storageError.isEmpty()) throw new java.io.IOException("会话文件异常，请先备份 / 修复：" + storageError);
        Conversation chat = find(id);
        if (chat == null) throw new IllegalArgumentException("会话不存在");
        for (Entry entry : chat.entries) if ("running".equals(entry.status))
            throw new IllegalStateException("先停止当前回复，再编辑或删除消息");
        return chat;
    }

    private Entry editableEntry(Conversation chat, String id, int revision) {
        Entry entry = chat.entry(id);
        if (entry == null) throw new IllegalArgumentException("消息已不存在");
        if (!"user".equals(entry.role) && !"assistant".equals(entry.role)) throw new IllegalArgumentException("不支持编辑此消息类型");
        if (entry.revision != revision) throw new IllegalStateException("消息已经修改，请重新打开编辑框");
        return entry;
    }

    private static final class ContextState {
        final String session; final boolean pending; final long updated; final List<String> retired;
        ContextState(Conversation chat) { session=chat.sessionId;pending=chat.contextRebuild;updated=chat.updated;retired=new ArrayList<>(chat.retiredSessions); }
        void restore(Conversation chat) { chat.sessionId=session;chat.contextRebuild=pending;chat.updated=updated;chat.retiredSessions.clear();chat.retiredSessions.addAll(retired); }
    }

    private JSONObject snapshot() throws Exception {
        return snapshot(null, null);
    }

    private JSONObject snapshot(Conversation original, Conversation replacement) throws Exception {
        JSONArray array = new JSONArray();
        for (Conversation item : conversations) array.put((item == original ? replacement : item).toJson());
        return new JSONObject().put("version", 2).put("selected_id", selectedId).put("conversations", array);
    }

    synchronized void save() {
        if (retryInFlight != null) return; // A read/export must not overwrite the staged retry with the old in-memory view.
        if (!storageError.isEmpty()) return; // Preserve a damaged store for recovery, never silently erase it.
        try {
            writer.writeSync(snapshot(),false);
        } catch (Exception exception) {
            storageError = exception.getMessage();
            android.util.Log.e("OpenCodeChat", "Cannot persist conversation", exception);
        }
    }

    /** Capture mutable UI state on its owner thread; JSON encoding/read/copy/fsync run off-main. */
    synchronized void saveAsync() {
        saveAsync(null);
    }
    synchronized void saveAsync(Runnable completed) {
        if(retryInFlight!=null){if(completed!=null)writer.afterPending(completed);return;}
        if(!storageError.isEmpty()){if(completed!=null)completed.run();return;}
        long start=System.nanoTime();
        try { writer.submit(snapshot()); }
        catch(Exception error){storageError=error.getMessage()==null?error.toString():error.getMessage();}
        long elapsed=(System.nanoTime()-start)/1000000;
        if(elapsed>=16)android.util.Log.w("OpenCodePerf","chat_snapshot_ms="+elapsed);
        if(completed!=null)writer.afterPending(completed);
    }

    static final class Conversation {
        String id, title, modelId;
        String sessionId = "";
        String sessionEngine = "1.18.34";
        boolean contextRebuild;
        final List<String> retiredSessions = new ArrayList<>();
        boolean phoneMode;
        boolean workspaceMode;
        String titleSource = "legacy";
        final List<ChatAttachment> draftAttachments = new ArrayList<>();
        long updated;
        final List<Entry> entries = new ArrayList<>();

        AgentMode mode() { return AgentMode.from(phoneMode, workspaceMode); }

        void setMode(AgentMode mode) {
            phoneMode = mode == AgentMode.PHONE;
            workspaceMode = mode == AgentMode.WORK;
        }

        boolean wantsAiTitle() { return "pending".equals(titleSource); }

        boolean applyAiTitle(String proposed) {
            String value = ConversationTitle.clean(proposed);
            if (!wantsAiTitle() || value.isEmpty()) return false;
            title = value; titleSource = "ai"; return true;
        }

        void rename(String value) { title = value; titleSource = "manual"; }

        void detachContext() {
            if (!sessionId.isBlank() && !retiredSessions.contains(sessionId)) retiredSessions.add(sessionId);
            sessionId = ""; contextRebuild = true;
        }

        /** Native V1 sessions stay untouched for rollback; rebuild from local visible history once. */
        boolean prepareEngine(String version) {
            if (sessionId.isBlank() || sessionEngine.split("\\.")[0].equals(version.split("\\.")[0])) return false;
            detachContext(); return true;
        }

        List<String> allSessionIds() {
            List<String> ids = new ArrayList<>(retiredSessions);
            if (!sessionId.isBlank() && !ids.contains(sessionId)) ids.add(sessionId);
            return ids;
        }

        Entry add(String role, String content) {
            Entry entry = new Entry();
            entry.id = UUID.randomUUID().toString();
            entry.role = role;
            entry.content = content;
            entry.modelId = modelId;
            entry.status = "assistant".equals(role) ? "running" : "complete";
            entries.add(entry);
            updated = System.currentTimeMillis();
            if ("user".equals(role) && "新对话".equals(title)) {
                String oneLine = content.replace('\n', ' ').trim();
                title = oneLine.length() > 24 ? oneLine.substring(0, 24) + "…" : oneLine;
            }
            return entry;
        }

        Turn addTurn(String prompt, List<ChatAttachment> attachments) {
            Entry user = add("user", prompt);
            user.attachments.addAll(attachments);
            Entry reply = add("assistant", "");
            reply.replyTo = user.id;
            return new Turn(user, reply);
        }

        private Conversation prefix(int end) {
            Conversation result = new Conversation();
            result.id = id; result.title = title; result.titleSource = titleSource;
            result.modelId = modelId; result.updated = updated;
            result.phoneMode = phoneMode; result.workspaceMode = workspaceMode;
            result.sessionId = sessionId; result.sessionEngine = sessionEngine;
            result.contextRebuild = contextRebuild; result.retiredSessions.addAll(retiredSessions);
            result.draftAttachments.addAll(draftAttachments);
            result.entries.addAll(entries.subList(0, end));
            return result;
        }

        Entry entry(String entryId) {
            for (Entry item : entries) if (item.id.equals(entryId)) return item;
            return null;
        }

        JSONObject toJson() throws Exception {
            JSONArray messages = new JSONArray();
            for (Entry entry : entries) messages.put(entry.toJson());
            JSONObject value = new JSONObject().put("id", id).put("title", title).put("model", modelId)
                    .put("session", sessionId).put("session_engine", sessionEngine).put("phone_mode", phoneMode).put("workspace_mode", workspaceMode).put("updated", updated)
                    .put("messages", messages);
            if (!"legacy".equals(titleSource)) value.put("title_source", titleSource);
            if (contextRebuild) value.put("context_rebuild_pending", true);
            if (!retiredSessions.isEmpty()) value.put("retired_sessions", new JSONArray(retiredSessions));
            if (!draftAttachments.isEmpty()) { JSONArray files = new JSONArray(); for (ChatAttachment item : draftAttachments) files.put(item.toJson()); value.put("draft_attachments", files); }
            return value;
        }

        static Conversation from(JSONObject value) throws Exception {
            Conversation item = new Conversation();
            item.id = value.getString("id");
            item.title = value.optString("title", "新对话");
            item.modelId = value.optString("model", ModelRegistry.all().get(0).id);
            // A model can disappear from the live free catalog. Preserve historical
            // selections and show them as unavailable; never silently rewrite history.
            if (item.modelId.isBlank()) item.modelId = ModelRegistry.all().get(0).id;
            item.sessionId = value.optString("session");
            item.sessionEngine = value.optString("session_engine", "1.18.34");
            item.contextRebuild = value.optBoolean("context_rebuild_pending");
            JSONArray retired = value.optJSONArray("retired_sessions");
            if (retired != null) for (int i=0;i<retired.length();i++) {
                String id = retired.getString(i); if (!id.isBlank() && !item.retiredSessions.contains(id)) item.retiredSessions.add(id);
            }
            item.phoneMode = value.optBoolean("phone_mode");
            item.workspaceMode = value.optBoolean("workspace_mode");
            item.updated = value.optLong("updated");
            item.titleSource = value.optString("title_source", "legacy");
            JSONArray files = value.optJSONArray("draft_attachments");
            if (files != null) for (int i=0;i<files.length();i++) item.draftAttachments.add(ChatAttachment.from(files.getJSONObject(i)));
            JSONArray messages = value.optJSONArray("messages");
            if (messages != null) for (int i = 0; i < messages.length(); i++) item.entries.add(Entry.from(messages.getJSONObject(i)));
            return item;
        }
    }

    static final class Entry {
        String id, role, content, modelId, status;
        String replyTo = "";
        String error = "", runtimeStatus = "";
        String reasoning = "";
        boolean contentEdited, reasoningEdited;
        int revision;
        long editedAt;
        final java.util.LinkedHashMap<String,ToolActivity> toolCalls=new java.util.LinkedHashMap<>();
        int toolRevision;
        final List<String> tools = new ArrayList<>();
        final List<ChatAttachment> attachments = new ArrayList<>();

        JSONObject toJson() throws Exception {
            JSONArray log = new JSONArray();
            for (String tool : tools) log.put(tool);
            JSONObject value = new JSONObject().put("id", id).put("role", role).put("content", content)
                    .put("model", modelId).put("status", status).put("error", error)
                    .put("runtime_status", runtimeStatus).put("tools", log);
            if (!replyTo.isEmpty()) value.put("reply_to", replyTo);
            if(!toolCalls.isEmpty()){JSONArray calls=new JSONArray();for(ToolActivity call:toolCalls.values())calls.put(call.toJson());value.put("tool_calls",calls);}
            if (!reasoning.isEmpty() || reasoningEdited) value.put("reasoning", reasoning);
            if (contentEdited) value.put("content_edited", true);
            if (reasoningEdited) value.put("reasoning_edited", true);
            if (revision > 0) value.put("revision", revision).put("edited_at", editedAt);
            if (!attachments.isEmpty()) { JSONArray files = new JSONArray(); for (ChatAttachment item : attachments) files.put(item.toJson()); value.put("attachments", files); }
            return value;
        }

        static Entry from(JSONObject value) throws Exception {
            Entry item = new Entry();
            item.id = value.optString("id", UUID.randomUUID().toString());
            item.role = value.optString("role", "assistant");
            item.content = value.optString("content");
            item.modelId = value.optString("model");
            item.status = value.optString("status", "complete");
            item.replyTo = value.optString("reply_to");
            item.error = value.optString("error");
            item.runtimeStatus = value.optString("runtime_status");
            item.reasoning = value.optString("reasoning");
            item.contentEdited = value.optBoolean("content_edited");
            item.reasoningEdited = value.optBoolean("reasoning_edited");
            item.revision = value.optInt("revision"); item.editedAt = value.optLong("edited_at");
            JSONArray calls=value.optJSONArray("tool_calls");
            if(calls!=null)for(int i=0;i<calls.length();i++){ToolActivity t=ToolActivity.from(calls.getJSONObject(i));if(t.active()){t.status="interrupted";}item.toolCalls.put(t.id,t);}
            JSONArray log = value.optJSONArray("tools");
            if (log != null) for (int i = 0; i < log.length(); i++) item.tools.add(log.optString(i));
            JSONArray files = value.optJSONArray("attachments");
            if (files != null) for (int i=0;i<files.length();i++) item.attachments.add(ChatAttachment.from(files.getJSONObject(i)));
            return item;
        }
    }
}
