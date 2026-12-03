package io.github.iamsbbushi.pocketagent;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Saved memories, reference-history fragments and an inspectable mutation log. V1 upgrades in place. */
final class MemoryStore {
    private final JsonDiskFile file;
    private final List<JSONObject> facts = new ArrayList<>(), history = new ArrayList<>();
    private final List<JSONObject> activity = new ArrayList<>();
    static final int MAX_FACTS = 200, MAX_HISTORY = 100;
    MemoryStore(File path) throws Exception {
        file = new JsonDiskFile(path);
        JSONObject root = file.read();
        if (root == null) return;
        if (root.optInt("version") != 1 && root.optInt("version") != 2) throw new IOException("不支持的记忆文件版本，未覆盖原文件");
        load(root.optJSONArray("facts"), facts, MAX_FACTS);
        load(root.optJSONArray("history"), history, MAX_HISTORY);
        if (root.optInt("version") == 2) load(root.optJSONArray("activity"), activity, 300);
        for (JSONObject item : facts) {
            if (!item.has("created")) item.put("created", item.optLong("updated"));
            if (!item.has("revision")) item.put("revision", 1);
            if (!item.has("origin")) item.put("origin", "legacy_user");
            if (!item.has("pinned")) item.put("pinned", true);
        }
    }
    private static void load(JSONArray array, List<JSONObject> target, int limit) throws Exception {
        if (array == null || array.length() > limit) throw new IOException("记忆条目无效");
        for (int i = 0; i < array.length(); i++) target.add(new JSONObject(array.getJSONObject(i).toString()));
    }
    synchronized JSONArray facts() throws Exception { return new JSONArray(facts.toString()); }
    synchronized JSONArray history() throws Exception { return new JSONArray(history.toString()); }
    synchronized JSONArray activity() throws Exception { return new JSONArray(activity.toString()); }
    synchronized JSONObject snapshot() throws Exception {
        return new JSONObject().put("version", 2).put("facts", facts()).put("history", history()).put("activity", activity());
    }
    synchronized JSONObject remember(String content, String kind, String source) throws Exception {
        return rememberDetailed(content, kind, source, "manual", "", "用户保存", "", true);
    }
    synchronized JSONObject rememberDetailed(String content, String kind, String source, String origin,
                                            String key, String reason, String evidence, boolean pinned) throws Exception {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty() || text.length() > 2000) throw new IllegalArgumentException("记忆须为 1—2000 字");
        if (!List.of("preference", "fact", "note", "project", "workflow").contains(kind)) throw new IllegalArgumentException("未知记忆类型");
        if (key.length() > 100 || reason.length() > 500 || evidence.length() > 1000) throw new IllegalArgumentException("记忆来源信息过长");
        for (JSONObject item : facts) if (text.equals(item.optString("content"))) return new JSONObject(item.toString());
        if (!key.isEmpty() && facts.stream().anyMatch(x -> key.equals(x.optString("key"))))
            throw new IllegalArgumentException("此主题已有记忆，请读取 ID 和 revision 后更新，避免重复矛盾");
        if (facts.size() >= MAX_FACTS) throw new IOException("记忆已满，请先删除不再需要的条目");
        long now = System.currentTimeMillis();
        JSONObject item = new JSONObject().put("id", UUID.randomUUID().toString()).put("kind", kind)
                .put("content", text).put("source", source).put("created", now).put("updated", now)
                .put("origin", origin).put("key", key).put("reason", reason).put("evidence", evidence)
                .put("revision", 1).put("pinned", pinned);
        List<JSONObject> oldLog = new ArrayList<>(activity);
        facts.add(0, item);
        log("remember", item.optString("id"), source, origin);
        try { save(); } catch (Exception e) { facts.remove(item); activity.clear(); activity.addAll(oldLog); throw e; }
        return new JSONObject(item.toString());
    }
    synchronized void update(String id, String content) throws Exception {
        updateDetailed(id, content, -1, "manual", "manual", "用户编辑", "", false);
    }
    synchronized JSONObject updateDetailed(String id, String content, int expectedRevision, String source, String origin,
                                           String reason, String evidence, boolean automatic) throws Exception {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty() || text.length() > 2000) throw new IllegalArgumentException("记忆须为 1—2000 字");
        if (reason.length() > 500 || evidence.length() > 1000) throw new IllegalArgumentException("记忆来源信息过长");
        for (int i = 0; i < facts.size(); i++) if (id.equals(facts.get(i).optString("id"))) {
            JSONObject old = facts.get(i);
            if (expectedRevision >= 0 && expectedRevision != old.optInt("revision", 1)) throw new IOException("记忆已被修改，请重新读取后更新");
            if (automatic && old.optBoolean("pinned", true)) throw new IllegalStateException("此记忆已固定，模型不能自动修改");
            JSONObject next = new JSONObject(old.toString()).put("content", text).put("updated", System.currentTimeMillis())
                    .put("source", source).put("origin", origin).put("reason", reason).put("evidence", evidence)
                    .put("revision", old.optInt("revision", 1) + 1);
            List<JSONObject> oldLog = new ArrayList<>(activity);
            facts.set(i, next);
            log("update", id, source, origin);
            try { save(); } catch (Exception e) { facts.set(i, old); activity.clear(); activity.addAll(oldLog); throw e; }
            return new JSONObject(next.toString());
        }
        throw new IllegalArgumentException("记忆不存在");
    }
    synchronized void setPinned(String id, boolean pinned) throws Exception {
        for (JSONObject item : facts) if (id.equals(item.optString("id"))) {
            JSONObject old = new JSONObject(item.toString());
            List<JSONObject> oldLog = new ArrayList<>(activity);
            item.put("pinned", pinned).put("revision", item.optInt("revision", 1) + 1).put("updated", System.currentTimeMillis());
            log(pinned?"pin":"unpin",id,"user","manual");
            try { save(); } catch (Exception e) { facts.set(facts.indexOf(item), old); activity.clear();activity.addAll(oldLog);throw e; }
            return;
        }
        throw new IllegalArgumentException("记忆不存在");
    }
    synchronized boolean forget(String id) throws Exception {
        for (int i = 0; i < facts.size(); i++) if (id.equals(facts.get(i).optString("id"))) {
            JSONObject removed = facts.remove(i);
            List<JSONObject> oldLog = new ArrayList<>(activity);
            // The audit trail deliberately contains no old content/evidence after forgetting.
            log("forget", id, "user", "manual");
            try { save(); } catch (Exception e) { facts.add(i, removed); activity.clear(); activity.addAll(oldLog); throw e; }
            return true;
        }
        return false;
    }
    synchronized void clear() throws Exception {
        List<JSONObject> oldFacts = new ArrayList<>(facts), oldHistory = new ArrayList<>(history), oldLog = new ArrayList<>(activity);
        facts.clear(); history.clear(); activity.clear();
        try { save(); } catch (Exception e) { facts.addAll(oldFacts); history.addAll(oldHistory); activity.addAll(oldLog); throw e; }
    }
    synchronized boolean forgetHistory(String conversation) throws Exception {
        List<JSONObject> old = new ArrayList<>(history);
        boolean removed = history.removeIf(x -> conversation.equals(x.optString("conversation")));
        if (removed) try { save(); } catch (Exception e) { history.clear(); history.addAll(old); throw e; }
        return removed;
    }
    synchronized void clearHistory() throws Exception {
        List<JSONObject> old = new ArrayList<>(history); history.clear();
        try { save(); } catch (Exception e) { history.addAll(old); throw e; }
    }
    synchronized void recordHistory(String conversation, String user, String assistant) throws Exception {
        List<JSONObject> old = new ArrayList<>(history);
        history.removeIf(x -> conversation.equals(x.optString("conversation")));
        history.add(0, new JSONObject().put("conversation", conversation).put("user", clip(user, 4000))
                .put("assistant", clip(assistant, 4000)).put("updated", System.currentTimeMillis()));
        while (history.size() > MAX_HISTORY) history.remove(history.size() - 1);
        try { save(); } catch (Exception e) { history.clear(); history.addAll(old); throw e; }
    }
    synchronized void seedHistory(JSONArray records) throws Exception {
        List<JSONObject> old = new ArrayList<>(history);
        for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.getJSONObject(i);
            String id = record.getString("conversation");
            if (history.stream().anyMatch(x -> id.equals(x.optString("conversation")))) continue;
            history.add(0, new JSONObject().put("conversation", id).put("user", clip(record.getString("user"), 4000))
                    .put("assistant", clip(record.getString("assistant"), 4000)).put("updated", record.optLong("updated")));
        }
        history.sort((a,b) -> Long.compare(b.optLong("updated"), a.optLong("updated")));
        while (history.size() > MAX_HISTORY) history.remove(history.size() - 1);
        try { save(); } catch (Exception e) { history.clear(); history.addAll(old); throw e; }
    }
    synchronized JSONObject search(String query, String excludeConversation, boolean includeHistory, int maxChars) throws Exception {
        int budget = Math.max(256, Math.min(12000, maxChars));
        JSONArray selected = new JSONArray(), recent = new JSONArray();
        List<JSONObject> sorted = new ArrayList<>(facts);
        sorted.sort((a, b) -> Integer.compare(score(b.optString("content"), query), score(a.optString("content"), query)));
        int size = 0;
        for (JSONObject item : sorted) {
            String json = item.toString();
            if (size + json.length() > budget || selected.length() >= 12) continue;
            selected.put(new JSONObject(json)); size += json.length();
        }
        if (includeHistory) {
            List<JSONObject> sortedHistory = new ArrayList<>(history);
            sortedHistory.sort((a, b) -> Integer.compare(score(b.toString(), query), score(a.toString(), query)));
            for (JSONObject item : sortedHistory) {
                if (excludeConversation.equals(item.optString("conversation"))) continue;
                String json = item.toString();
                if (size + json.length() > budget || recent.length() >= 3) continue;
                recent.put(new JSONObject(json)); size += json.length();
            }
        }
        return new JSONObject().put("facts", selected).put("history", recent);
    }
    private static int score(String value, String query) {
        String text = value.toLowerCase(Locale.ROOT), q = query.toLowerCase(Locale.ROOT);
        int result = 0;
        for (String word : q.split("[^\\p{L}\\p{N}]+")) if (word.length() >= 2) {
            if (text.contains(word)) result += 10;
            // CJK queries have no spaces: use overlapping pairs, bounded by query length.
            for (int i = 0; i < Math.min(word.length() - 1, 200); i++)
                if (text.contains(word.substring(i, i + 2))) result++;
        }
        return result;
    }
    static String explicitContent(String prompt) {
        if (prompt == null) return "";
        String text = prompt.trim();
        for (String prefix : new String[]{"记住：", "记住:", "请记住：", "请记住:", "remember:", "remember："})
            if (text.toLowerCase(Locale.ROOT).startsWith(prefix)) return text.substring(prefix.length()).trim();
        return "";
    }
    static boolean permitsMutation(String prompt, boolean forget) {
        if (prompt == null) return false;
        String text = prompt.trim().toLowerCase(Locale.ROOT);
        String[] prefixes = forget ? new String[]{"忘记", "请忘记", "请你忘记", "帮我忘记", "删除记忆", "请删除记忆", "forget ", "please forget ", "delete memory"}
                : new String[]{"记住", "请记住", "请你记住", "帮我记住", "麻烦记住", "remember ", "remember:", "please remember ", "memorize "};
        for (String prefix : prefixes) if (text.startsWith(prefix)) return true;
        return false;
    }
    private void log(String action, String id, String source, String origin) throws Exception {
        activity.add(0, new JSONObject().put("action", action).put("id", id).put("source", source)
                .put("origin", origin).put("updated", System.currentTimeMillis()));
        while (activity.size() > 300) activity.remove(activity.size() - 1);
    }
    private void save() throws Exception {
        file.writeReplacingRecovery(snapshot());
    }
    private static String clip(String value, int limit) { return value.length() > limit ? value.substring(0, limit) : value; }
}
