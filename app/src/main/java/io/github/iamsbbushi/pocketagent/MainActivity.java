package io.github.iamsbbushi.pocketagent;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import rikka.shizuku.Shizuku;

public final class MainActivity extends Activity {
    private static final java.util.concurrent.atomic.AtomicReference<String> PENDING_SEARCH = new java.util.concurrent.atomic.AtomicReference<>();
    private static final java.util.concurrent.atomic.AtomicBoolean MESSAGE_MUTATION = new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.function.BiConsumer<Context,Intent> DEFAULT_TURN_STARTER = Context::startForegroundService;
    private static volatile java.util.function.BiConsumer<Context,Intent> turnStarter = DEFAULT_TURN_STARTER;
    static void setTurnStarterForTest(java.util.function.BiConsumer<Context,Intent> starter) {
        if (!BuildConfig.DEBUG) throw new IllegalStateException("Test hook is available in debug builds only");
        turnStarter = starter == null ? DEFAULT_TURN_STARTER : starter;
    }
    static void queueSearch(String prompt) { PENDING_SEARCH.set(prompt); }
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final ExecutorService contextIO = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicInteger contextGeneration = new java.util.concurrent.atomic.AtomicInteger();
    private String contextKey = "";
    private TextView contextUsageButton;
    private final Map<String, MessageViews> rows = new HashMap<>();
    private UiStallMonitor uiStalls;
    private ChatStore store;
    private Prefs prefs;
    private ChatStore.Conversation conversation;
    private ScrollView chatScroll;
    private LinearLayout chatMessages;
    private EditText chatInput;
    private Button sendButton, stopButton, modeButton;
    private Button attachButton;
    private LinearLayout attachmentDrafts;
    private static final int PICK_ATTACHMENTS = 3401;
    private String attachmentConversation = "";
    private volatile boolean importingAttachments;
    private Spinner modelSpinner;
    private List<ModelRegistry.Model> displayedModels = Collections.emptyList();
    private TextView modelCatalogStatus;
    private TextView title, subtitle, connectionStatus, settingsShizukuStatus, settingsGlowStatus;
    private boolean changingModel;
    private boolean emptyState;
    private boolean showLatestMessages=true;
    private int visibleMessageEnd;
    private String renderedConversationId="";
    private int renderedWindowStart=-1,renderedWindowEnd=-1;
    private TextView historyRange;
    private volatile boolean deletingConversation;

    private final Shizuku.OnBinderReceivedListener shizukuReceived = this::shizukuChanged;
    private final Shizuku.OnBinderDeadListener shizukuDead = this::shizukuChanged;
    private final Shizuku.OnRequestPermissionResultListener shizukuPermission = (code, result) -> {
        if (code == 2201) {
            shizukuChanged();
            toast(result == PackageManager.PERMISSION_GRANTED ? "Shizuku 已授权，可发送手机任务" : "Shizuku 未授权；聊天仍可使用");
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (PhoneAgentService.ACTION_UPDATE.equals(intent.getAction())) {
                renderConversation(false);return;
            }
            refreshHeader();
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        uiStalls=new UiStallMonitor(this,getWindow());uiStalls.start();
        prefs = new Prefs(this);
        chatScroll = findViewById(R.id.chatScroll);
        chatMessages = findViewById(R.id.chatMessages);
        chatInput = findViewById(R.id.chatInput);
        sendButton = findViewById(R.id.sendButton);
        stopButton = findViewById(R.id.stopAgentButton);
        modeButton = findViewById(R.id.phoneModeButton);
        attachButton = findViewById(R.id.attachButton);
        attachmentDrafts = findViewById(R.id.attachmentDrafts);
        if (savedInstanceState != null) attachmentConversation = savedInstanceState.getString("attachment_conversation", "");
        modelSpinner = findViewById(R.id.modelSpinner);
        title = findViewById(R.id.conversationTitle);
        subtitle = findViewById(R.id.conversationSubtitle);
        connectionStatus = findViewById(R.id.connectionStatus);
        modelCatalogStatus = findViewById(R.id.modelCatalogStatus);
        contextUsageButton = findViewById(R.id.contextUsageButton);
        contextUsageButton.setOnClickListener(view -> showContextPanel());
        modelCatalogStatus.setOnClickListener(v -> DeepSeekSettings.show(this));
        setupInsets();
        subtitle.setText("正在后台读取本地会话…");
        chatInput.setEnabled(false);
        sendButton.setEnabled(false);attachButton.setEnabled(false);modeButton.setEnabled(false);modelSpinner.setEnabled(false);
        for(int id:new int[]{R.id.historyButton,R.id.newChatButton,R.id.settingsButton,R.id.storageButton})findViewById(id).setEnabled(false);
        final Context app=getApplicationContext();
        new Thread(()->{
            try{
                long loadStarted=System.nanoTime();ChatStore loaded=ChatStore.get(app);ChatStore.Conversation selected=loaded.current();
                android.util.Log.i("OpenCodePerf","chat_load_ms="+(System.nanoTime()-loadStarted)/1000000+" thread="+Thread.currentThread().getName());
                runOnUiThread(()->{if(isDestroyed())return;store=loaded;conversation=selected;finishChatSetup();});
            }catch(Exception error){runOnUiThread(()->{if(!isDestroyed()){subtitle.setText("本地会话加载失败，原数据已保留");toast(error.getMessage()==null?error.toString():error.getMessage());}});}
        },"chat-history-load").start();
    }
    private void finishChatSetup(){
        modelCatalogStatus.setText("仅支持 DeepSeek 官方 API · 按量付费 · 点击设置 Key");
        chatInput.setEnabled(true);
        for(int id:new int[]{R.id.historyButton,R.id.newChatButton,R.id.settingsButton,R.id.storageButton})findViewById(id).setEnabled(true);
        setupModels();
        sendButton.setOnClickListener(view -> sendMessage());
        attachButton.setOnClickListener(view -> pickAttachments());
        stopButton.setOnClickListener(view -> startService(new Intent(this, PhoneAgentService.class).setAction(PhoneAgentService.ACTION_STOP)));
        modeButton.setOnClickListener(view -> chooseMode());
        findViewById(R.id.historyButton).setOnClickListener(view -> showHistory());
        findViewById(R.id.newChatButton).setOnClickListener(view -> newConversation());
        findViewById(R.id.settingsButton).setOnClickListener(view -> showSettings());
        findViewById(R.id.storageButton).setOnClickListener(view -> startActivity(new Intent(this, StorageActivity.class)));
        chatInput.setText(prefs.draft(conversation.id));
        chatInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable value) { prefs.saveDraft(conversation.id, value.toString()); }
        });
        title.setOnClickListener(view -> renameConversation(conversation));
        registerUpdates();
        ShizukuShell.get(this);
        Shizuku.addBinderReceivedListenerSticky(shizukuReceived);
        Shizuku.addBinderDeadListener(shizukuDead);
        Shizuku.addRequestPermissionResultListener(shizukuPermission);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2001);
        renderConversation(true);
        if (!store.storageError.isEmpty()) toast("会话数据未覆盖：" + store.storageError);
        handleSearchIntent(getIntent());
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerUpdates() {
        IntentFilter filter = new IntentFilter(PhoneAgentService.ACTION_UPDATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        // Older Android has no NOT_EXPORTED flag; a signature permission restricts the sender.
        else registerReceiver(receiver, filter, BuildConfig.APPLICATION_ID + ".INTERNAL_EVENTS", null);
    }

    private void setupInsets() {
        View root = findViewById(R.id.appRoot);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
                view.setPadding(bars.left, bars.top, bars.right, bottom);
            } else view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        root.requestApplyInsets();
    }

    private void setupModels() {
        changingModel = true;
        List<ModelRegistry.Model> available = new ArrayList<>(ModelRegistry.all());
        if (ModelRegistry.find(conversation.modelId) == null) {
            conversation.modelId = DeepSeekProvider.FLASH;
            store.saveAsync();
        }
        displayedModels = available;
        List<ModelRegistry.Model> models = available;
        ArrayAdapter<ModelRegistry.Model> adapter = new ArrayAdapter<ModelRegistry.Model>(this,
                android.R.layout.simple_spinner_item, displayedModels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView text = (TextView) super.getView(position, convertView, parent);
                text.setText(shortModel(models.get(position).name));
                text.setTextSize(12); text.setTextColor(getColor(R.color.text));
                text.setSingleLine(true); text.setEllipsize(TextUtils.TruncateAt.END);
                text.setPadding(dp(6), 0, dp(6), 0);
                return text;
            }
            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView text = new TextView(MainActivity.this);
                ModelRegistry.Model model = models.get(position);
                text.setText(model.name + "\n" + model.id);
                text.setTextSize(12); text.setTextColor(getColor(R.color.text));
                text.setPadding(dp(14), dp(12), dp(14), dp(12));
                return text;
            }
        };
        modelSpinner.setOnItemSelectedListener(null);
        modelSpinner.setAdapter(adapter);
        selectModel();
        changingModel = false;
        modelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (changingModel || MESSAGE_MUTATION.get() || position != modelSpinner.getSelectedItemPosition()) return;
                String selected = models.get(position).id;
                if (selected.equals(conversation.modelId)) return;
                if (DeepSeekProvider.isDeepSeek(selected)) {
                    String conversationId = conversation.id;
                    new AlertDialog.Builder(MainActivity.this).setTitle("DeepSeek 官方 API · 非免费")
                            .setMessage("该模型需要你自己的 DeepSeek API Key，按官方标准计费；当前对话内容会发送到 DeepSeek。")
                            .setPositiveButton("知道了，选择", (dialog, which) -> {
                                if (!conversation.id.equals(conversationId)) { selectModel(); return; }
                                conversation.modelId = selected; store.saveAsync(); refreshHeader();
                            })
                            .setNegativeButton("取消", (dialog, which) -> selectModel())
                            .setOnCancelListener(dialog -> selectModel()).show();
                    return;
                }
                conversation.modelId = selected;
                store.saveAsync(); refreshHeader();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void selectModel() {
        changingModel = true;
        boolean found = false;
        for (int i = 0; i < displayedModels.size(); i++) if (displayedModels.get(i).id.equals(conversation.modelId)) {
            modelSpinner.setSelection(i); found = true; break;
        }
        if (!found) { setupModels(); return; }
        changingModel = false;
    }

    private void sendMessage() {
        String prompt = chatInput.getText().toString().trim();
        List<ChatAttachment> files = new ArrayList<>(conversation.draftAttachments);
        if (files.isEmpty() && ("/context".equals(prompt) || "/compact".equals(prompt))) {
            chatInput.setText(""); showContextPanel(); return;
        }
        submitTurn(prompt, files, null);
    }

    private boolean submitTurn(String text, List<ChatAttachment> sendingFiles, ChatStore.RetryTarget retry) {
        if (messageMutationBusy()) { toast("请等待当前任务结束"); return false; }
        if (retry != null && !retry.chatId().equals(conversation.id)) { toast("当前对话已变化，未重发"); return false; }
        boolean blank = text.trim().isEmpty();
        if (blank && sendingFiles.isEmpty()) {
            if (retry != null) toast("请输入消息或保留原附件");
            return false;
        }
        String prompt = blank ? "请查看附加的文件。" : text;
        if (retry != null && prompt.length() > RevisedConversationContext.MAX_CHARS) {
            toast("重发内容不能超过 256000 字"); return false;
        }
        if (ModelRegistry.find(conversation.modelId) == null) { toast("仅支持 DeepSeek 官方付费模型，请重新选择"); return false; }
        if (DeepSeekProvider.isDeepSeek(conversation.modelId)) {
            boolean configured;
            try { configured = new DeepSeekCredentialStore(this).hasKey(); } catch (Exception ignored) { configured = false; }
            if (!configured) {
                new AlertDialog.Builder(this).setTitle("DeepSeek API 是付费服务")
                        .setMessage("请先自行填写 DeepSeek API Key。模型调用、OCR 和上下文压缩均可能按官方价格计费。")
                        .setPositiveButton("去设置", (d, w) -> DeepSeekSettings.show(this))
                        .setNegativeButton("取消", null).show();
                return false;
            }
        }
        try { AttachmentStore.validateLimits(sendingFiles); }
        catch (Exception error) { toast(error.getMessage()); return false; }
        if (!store.storageError.isEmpty()) { toast("无法保存会话：" + store.storageError); return false; }
        if (conversation.mode().requiresPhoneAtStartup() && !PhoneController.isReady(this)) {
            if ("root".equals(prefs.phoneBackend())) {
                new AlertDialog.Builder(this).setTitle("Root 尚未授权测试")
                        .setMessage("请到设置中点击“授权并测试 Root”，并在手机的 Root 管理器中允许本应用。")
                        .setPositiveButton("去设置", (dialog, which) -> showSettings())
                        .setNegativeButton("取消", null).show();
                return false;
            }
            new AlertDialog.Builder(this).setTitle("启用手机控制")
                    .setMessage("可授权 Shizuku 使用 ADB shell，或启用本应用的无障碍服务。普通聊天不需要手机控制权限。")
                    .setPositiveButton("授权 Shizuku", (dialog, which) -> requestShizuku())
                    .setNeutralButton("无障碍设置", (dialog, which) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNegativeButton("改为聊天", (dialog, which) -> {
                        if (messageMutationBusy() || (retry != null && !retry.chatId().equals(conversation.id))) return;
                        conversation.setMode(AgentMode.CHAT); store.saveAsync(); submitTurn(prompt, sendingFiles, retry);
                    }).show();
            return false;
        }
        if (retry != null) return retryTurn(retry, prompt, sendingFiles);
        String chatId = conversation.id;
        boolean saveExplicitMemory;
        try { saveExplicitMemory = rememberExplicitly(this, prefs, chatId, prompt); }
        catch (Exception error) { toast("记忆保存失败：" + detail(error)); return false; }
        ChatStore.Entry reply = conversation.addTurn(prompt, sendingFiles).reply();
        conversation.draftAttachments.clear();
        if (saveExplicitMemory) reply.tools.add("本地长期记忆已保存；可在记忆页编辑 / 删除");
        MESSAGE_MUTATION.set(true);showLatestMessages=true;
        reply.runtimeStatus="正在保存本地消息…";
        chatInput.setText(""); hideChatKeyboard();
        renderConversation(false);refreshHeader();scrollBottom();
        store.saveAsync(() -> runOnUiThread(() -> launchSavedTurn(chatId, prompt, reply, false)));
        return true;
    }

    private boolean retryTurn(ChatStore.RetryTarget target, String prompt, List<ChatAttachment> files) {
        if (!MESSAGE_MUTATION.compareAndSet(false, true)) return false;
        refreshHeader(); hideChatKeyboard();
        Context app = getApplicationContext();
        new Thread(() -> {
            ChatStore.SavedRetry saved;
            try {
                if (!files.isEmpty()) {
                    AttachmentStore attachments = new AttachmentStore(AppStorage.workspace(app));
                    for (ChatAttachment attachment : files) attachments.validateFile(attachment);
                }
                saved = store.saveRetry(target, prompt, files);
            } catch (Exception error) {
                runOnUiThread(() -> {
                    MESSAGE_MUTATION.set(false);
                    if (!isDestroyed()) { refreshHeader(); toast("未重发，原消息保留：" + detail(error)); }
                });
                return;
            }
            ChatStore.Entry reply = saved.turn().reply();
            // This cache is not the user's separate long-term memory or workspace.
            try { AppStorage.memory(app).forgetHistory(target.chatId()); }
            catch (Exception error) { reply.tools.add("本轮已回退，历史参考清理失败：" + detail(error)); }
            try {
                if (rememberExplicitly(app, prefs, target.chatId(), prompt))
                    reply.tools.add("本地长期记忆已保存；可在记忆页编辑 / 删除");
            } catch (Exception error) { reply.tools.add("本轮重发，记忆保存失败：" + detail(error)); }
            runOnUiThread(() -> {
                store.publishRetry(saved);
                showLatestMessages = true;
                launchSavedTurn(target.chatId(), prompt, reply, true);
            });
        }, "retry-local-turn").start();
        return true;
    }

    private void hideChatKeyboard() {
        ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(chatInput.getWindowToken(), 0);
    }

    private static boolean rememberExplicitly(Context app, Prefs prefs, String chatId, String prompt) throws Exception {
        String content = MemoryStore.explicitContent(prompt);
        if (!prefs.memoryEnabled() || !prefs.learningForConversation(chatId)
                || LearningPolicy.blocksLearning(prompt) || content.isEmpty()) return false;
        AppStorage.memory(app).remember(content, "note", chatId);
        return true;
    }

    private static String detail(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
    }

    /** Only a locally persisted user/reply pair can reach the foreground runtime. */
    private void launchSavedTurn(String chatId, String prompt, ChatStore.Entry reply, boolean resetRows) {
        Intent intent=new Intent(this,PhoneAgentService.class).setAction(PhoneAgentService.ACTION_RUN)
                .putExtra("conversation",chatId).putExtra("entry",reply.id).putExtra("prompt",prompt);
        try {
            if (!store.storageError.isEmpty()) throw new IllegalStateException("会话未能保存：" + store.storageError);
            turnStarter.accept(getApplicationContext(), intent);
        } catch (Exception error) {
            reply.status="error"; reply.error=detail(error); reply.runtimeStatus="未启动模型"; store.saveAsync();
        } finally {
            MESSAGE_MUTATION.set(false);
            if (!isDestroyed()) {
                renderConversation(resetRows && chatId.equals(conversation.id));
                refreshHeader();
            }
        }
    }

    private void renderConversation(boolean reset) {
        if(conversation==null)return;
        if(uiStalls==null){renderConversationBody(reset);return;}
        uiStalls.state(rows.size(),conversation==null?0:conversation.entries.size());
        try(UiStallMonitor.Scope ignored=uiStalls.section("chat.render")){renderConversationBody(reset);}
        uiStalls.state(rows.size(),conversation==null?0:conversation.entries.size());
    }
    private void renderConversationBody(boolean reset) {
        long renderStarted=System.nanoTime();
        boolean follow = reset || chatScroll.getChildCount() == 0
                || chatScroll.getScrollY() + chatScroll.getHeight() >= chatMessages.getHeight() - dp(110);
        if(!conversation.id.equals(renderedConversationId)){renderedConversationId=conversation.id;showLatestMessages=true;reset=true;}
        MessageWindow window=new MessageWindow(conversation.entries.size(),showLatestMessages,visibleMessageEnd);
        if(window.start!=renderedWindowStart||window.end!=renderedWindowEnd)reset=true;
        renderedWindowStart=window.start;renderedWindowEnd=window.end;
        if (reset || (emptyState && !conversation.entries.isEmpty())) {
            chatMessages.removeAllViews(); rows.clear(); emptyState = false;historyRange=null;
            chatMessages.setGravity(Gravity.TOP | Gravity.START);
        }
        if (conversation.entries.isEmpty() && chatMessages.getChildCount() == 0) {
            chatMessages.setGravity(Gravity.CENTER);
            LinearLayout welcome = new LinearLayout(this);
            welcome.setOrientation(LinearLayout.VERTICAL); welcome.setGravity(Gravity.CENTER);
            welcome.setPadding(dp(16), dp(12), dp(16), dp(24));
            android.widget.ImageView mark = new android.widget.ImageView(this);
            mark.setImageResource(R.drawable.chat_icon_terminal);
            mark.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            mark.setBackground(round(getColor(R.color.chat_panel), 15, getColor(R.color.border)));
            welcome.addView(mark, new LinearLayout.LayoutParams(dp(52), dp(52)));
            TextView heading = text("今天想做些什么？", 24, R.color.text);
            heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); heading.setGravity(Gravity.CENTER);
            heading.setPadding(0, dp(16), 0, dp(8)); welcome.addView(heading);
            TextView hint = text("问个问题、写段代码，或交给我一个手机任务。", 14, R.color.muted);
            hint.setGravity(Gravity.CENTER); hint.setLineSpacing(dp(4), 1); welcome.addView(hint);
            chatMessages.addView(welcome, new LinearLayout.LayoutParams(-1,-2)); emptyState = true;
        }
        if(reset&&(window.older()||window.newer())){
            LinearLayout pages=new LinearLayout(this);pages.setGravity(Gravity.CENTER_VERTICAL);
            Button older=button("更早消息");older.setTag("history-older");older.setEnabled(window.older());
            Button newer=button("更新消息");newer.setTag("history-newer");newer.setEnabled(window.newer());
            TextView range=text("",11,R.color.muted);historyRange=range;
            pages.addView(older);pages.addView(range);pages.addView(newer);chatMessages.addView(pages);
            older.setOnClickListener(v->{showLatestMessages=false;visibleMessageEnd=window.start;renderConversation(true);});
            newer.setOnClickListener(v->{visibleMessageEnd=Math.min(conversation.entries.size(),window.end+MessageWindow.SIZE);showLatestMessages=visibleMessageEnd==conversation.entries.size();renderConversation(true);});
        }
        if(historyRange!=null)setTextIfChanged(historyRange,(window.start+1)+"–"+window.end+" / "+window.total);
        for (ChatStore.Entry entry : conversation.entries.subList(window.start,window.end)) {
            MessageViews row = rows.get(entry.id);
            if (row == null) { row = createRow(entry); rows.put(entry.id, row); }
            if(!row.dirty(entry))continue;
            setTextIfChanged(row.label,("user".equals(entry.role) ? "你" : "OpenCode · " + shortModel(modelName(entry.modelId)))
                    + (entry.contentEdited || entry.reasoningEdited ? " · 已编辑" : ""));
            row.reasoningToggle.setVisibility("assistant".equals(entry.role) && (!entry.reasoning.isEmpty() || entry.reasoningEdited) ? View.VISIBLE : View.GONE);
            setTextIfChanged(row.reasoningToggle,"思考文本" + (entry.reasoningEdited ? " · 人工修订" : "")
                    + (entry.reasoning.isEmpty() ? "（已清空）" : "") + (row.reasoningExpanded ? "  ▴" : "  ▾"));
            row.reasoningBlock.update(Collections.singletonList(entry.reasoning),false,row.reasoningExpanded && !entry.reasoning.isEmpty());
            String content = entry.content;
            if (!entry.attachments.isEmpty()) {
                StringBuilder files = new StringBuilder();
                for (ChatAttachment item : entry.attachments) files.append("\n📎 ").append(item.name).append(" · ").append(AttachmentStore.sizeLabel(item.size));
                content += files;
            }
            row.bodyBlock.update(Collections.singletonList(content),!"user".equals(entry.role)&&!"running".equals(entry.status),!content.isEmpty());
            boolean busy = "running".equals(entry.status);
            String state = busy ? (entry.runtimeStatus.isEmpty() ? "正在准备…" : PhoneAgentService.progress(entry)) : entry.error;
            row.spinner.setVisibility(busy?View.VISIBLE:View.GONE);
            updateToolCards(row,entry);
            setTextIfChanged(row.state,state);
            row.state.setTextColor(getColor(busy ? R.color.muted : R.color.error));
            row.state.setVisibility(state.isEmpty() ? View.GONE : View.VISIBLE);
            ((View) row.state.getParent()).setVisibility(busy || !state.isEmpty() ? View.VISIBLE : View.GONE);
            row.toolToggle.setVisibility(entry.tools.isEmpty() ? View.GONE : View.VISIBLE);
            setTextIfChanged(row.toolToggle,"查看工具日志 · " + entry.tools.size() + " 条  " + (row.expanded ? "▴" : "▾"));
            row.toolBlock.update(entry.tools,false,row.expanded&&!entry.tools.isEmpty());
        }
        refreshHeader();
        renderAttachmentDrafts();
        if (follow) scrollBottom();
        long elapsed=(System.nanoTime()-renderStarted)/1000000;
        if(elapsed>=16)android.util.Log.w("OpenCodePerf","chat_render_ms="+elapsed+" rows="+rows.size());
    }

    private MessageViews createRow(ChatStore.Entry entry) {
        boolean user = "user".equals(entry.role);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        layout.setMargins(user ? dp(32) : 0, dp(4), 0, dp(12)); row.setLayoutParams(layout);
        row.setPadding(user ? dp(13) : dp(2), 0, user ? dp(6) : 0, user ? dp(13) : dp(6));
        if (user) row.setBackground(round(getColor(R.color.user_bubble), 18, 0));
        TextView label = text(user ? "你" : "OpenCode · " + shortModel(modelName(entry.modelId)), 12, R.color.muted);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setMaxLines(2); label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout heading=new LinearLayout(this);heading.setOrientation(LinearLayout.HORIZONTAL);heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(label,new LinearLayout.LayoutParams(0,-2,1));
        TextView resend=text("↻",18,R.color.muted);
        resend.setMinWidth(dp(44));resend.setMinHeight(dp(48));resend.setGravity(Gravity.CENTER);
        resend.setBackgroundResource(R.drawable.chat_control_background);
        resend.setContentDescription("重试这一轮");resend.setTag("message-resend:"+entry.id);heading.addView(resend);
        TextView more=text("⋯",22,R.color.muted);
        more.setMinWidth(dp(48));more.setMinHeight(dp(48));more.setGravity(Gravity.CENTER);
        more.setBackgroundResource(R.drawable.chat_control_background);
        more.setContentDescription("消息操作");more.setTag("message-actions:"+entry.id);heading.addView(more);row.addView(heading);
        MessageViews result = new MessageViews();
        result.label=label;
        result.reasoningToggle=text("",12,R.color.primary);result.reasoningToggle.setPadding(0,dp(4),0,dp(8));row.addView(result.reasoningToggle);
        result.reasoningToggle.setTag("message-reasoning:"+entry.id);
        result.reasoningBlock=new TextBlock(row,13,R.color.muted);result.reasoningDetail=result.reasoningBlock.view;
        result.reasoningDetail.setPadding(dp(9),dp(9),dp(9),dp(9));
        result.reasoningToggle.setOnClickListener(view->{result.reasoningExpanded=!result.reasoningExpanded;renderConversation(false);});
        result.bodyBlock=new TextBlock(row,16,R.color.text);result.body=result.bodyBlock.view;
        if (user) result.body.setPadding(0,0,dp(7),0);
        result.body.setTag("message-body:"+entry.id);
        result.body.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        result.body.setOnClickListener(view -> retryMessage(conversation.id, entry.id, true));
        result.body.setLineSpacing(dp(4), 1.05f);
        result.toolCards=new LinearLayout(this);result.toolCards.setOrientation(LinearLayout.VERTICAL);row.addView(result.toolCards);
        result.toolToggle = text("", 12, R.color.primary); result.toolToggle.setPadding(0, dp(10), 0, dp(6)); row.addView(result.toolToggle);
        result.toolBlock=new TextBlock(row,11,R.color.muted);result.toolDetail=result.toolBlock.view;
        result.toolDetail.setPadding(dp(9), dp(9), dp(9), dp(9)); result.toolDetail.setBackground(round(getColor(R.color.chat_panel), 8, 0));

        result.toolToggle.setOnClickListener(view -> { result.expanded = !result.expanded; renderConversation(false); });
        LinearLayout statusLine=new LinearLayout(this);statusLine.setGravity(Gravity.CENTER_VERTICAL);statusLine.setPadding(0,dp(8),0,0);
        result.spinner=new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleSmall);
        statusLine.addView(result.spinner,new LinearLayout.LayoutParams(dp(16),dp(16)));
        result.state = text("", 12, R.color.muted); result.state.setPadding(dp(7),0,0,0);statusLine.addView(result.state,new LinearLayout.LayoutParams(0,-2,1));row.addView(statusLine);
        more.setOnClickListener(view->messageActions(conversation.id,entry.id));
        resend.setOnClickListener(view->retryMessage(conversation.id,entry.id,false));
        label.setOnLongClickListener(view->{messageActions(conversation.id,entry.id);return true;});
        chatMessages.addView(row);
        return result;
    }

    private void updateToolCards(MessageViews row,ChatStore.Entry entry){
        if(row.shownToolRevision==entry.toolRevision && row.shownToolStatus.equals(entry.status))return;
        row.shownToolRevision=entry.toolRevision;row.shownToolStatus=entry.status;
        row.toolCards.removeAllViews();
        for(ToolActivity call:ToolActivity.visible(entry.toolCalls)){
            LinearLayout card=new LinearLayout(this);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(10),dp(8),dp(10),dp(8));
            card.setBackground(round(getColor(R.color.chat_panel),10,0));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(5);row.toolCards.addView(card,params);
            String symbol=call.active()?"◌ ":"error".equals(call.status)?"! ":"completed".equals(call.status)?"✓ ":"— ";
            TextView name=text(symbol+call.name,12,R.color.text);name.setMaxLines(1);name.setEllipsize(TextUtils.TruncateAt.END);card.addView(name,new LinearLayout.LayoutParams(0,-2,1));
            TextView state=text(call.label(),11,"error".equals(call.status)?R.color.error:R.color.muted);card.addView(state);
            card.setContentDescription(call.name+" · "+call.label());
            card.setOnClickListener(v->{row.expanded=!row.expanded;renderConversation(false);});
        }
        row.toolCards.setVisibility(entry.toolCalls.isEmpty()?View.GONE:View.VISIBLE);
    }

    private boolean messageMutationBusy() {
        if (PhoneAgentService.isRunning() || NativeContextCompactor.isRunning() || MESSAGE_MUTATION.get() || deletingConversation || importingAttachments) return true;
        // Includes a just-enqueued foreground turn, before Service.onStartCommand runs.
        for(ChatStore.Conversation chat:store.conversations) for(ChatStore.Entry entry:chat.entries)
            if("running".equals(entry.status))return true;
        return false;
    }

    private void messageActions(String conversationId,String entryId) {
        ChatStore.Conversation chat=store.find(conversationId);ChatStore.Entry entry=chat==null?null:chat.entry(entryId);
        if(entry==null){toast("消息已不存在");return;}
        List<String> actions=new ArrayList<>();actions.add("重试这一轮");actions.add("编辑并重发");actions.add("仅修订本地记录");
        if("assistant".equals(entry.role)) { actions.add("编辑思考文本");if(!entry.reasoning.isEmpty())actions.add("删除思考文本"); }
        actions.add("删除消息");actions.add("保存到长期记忆");
        new AlertDialog.Builder(this).setTitle("消息操作").setItems(actions.toArray(new String[0]),(dialog,which)->{
            switch(actions.get(which)) {
                case "重试这一轮" -> retryMessage(chat.id,entry.id,false);
                case "编辑并重发" -> retryMessage(chat.id,entry.id,true);
                case "仅修订本地记录" -> editMessageDialog(chat,entry,false);
                case "编辑思考文本" -> editMessageDialog(chat,entry,true);
                case "删除思考文本" -> confirmDeleteMessage(chat,entry,true);
                case "删除消息" -> confirmDeleteMessage(chat,entry,false);
                default -> rememberMessage(chat,entry);
            }
        }).show();
    }

    private void retryMessage(String chatId, String entryId, boolean edit) {
        if (!chatId.equals(conversation.id)) { toast("当前对话已变化"); return; }
        if (messageMutationBusy()) { toast("请等当前任务结束后再重试"); return; }
        ChatStore.RetryTarget target;
        try { target = store.retryTarget(chatId, entryId); }
        catch (Exception error) { toast(detail(error)); return; }
        boolean agentMode = conversation.mode().phoneEnabled();
        if (!edit && target.laterCount() == 0 && !agentMode) {
            submitTurn(target.prompt(), target.attachments(), target);
            return;
        }
        String notice = "回到这条用户消息发送前，用当前模型重新发送。原消息与旧回复会被替换";
        if (target.laterCount() > 0) notice += "，后面的 " + target.laterCount() + " 条消息也会从当前对话移除";
        notice += "。输入框草稿不变。";
        if (agentMode || target.laterCount() > 0)
            notice += "\n\n已经执行的手机操作和文件改动不会撤销。" + (agentMode ? "重发可能再次执行操作。" : "");
        if (!edit) {
            new AlertDialog.Builder(this).setTitle("回到这一轮并重试？").setMessage(notice)
                    .setPositiveButton("回退并重试", (dialog, which) -> submitTurn(target.prompt(), target.attachments(), target))
                    .setNegativeButton("取消", null).show();
            return;
        }
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(6), dp(20), dp(8));
        panel.addView(text(notice, 12, R.color.muted));
        EditText input = new EditText(this); input.setTag("message-resend-input");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setSingleLine(false); input.setMinLines(3); input.setMaxLines(7); input.setGravity(Gravity.TOP | Gravity.START);
        input.setHint("要重新发送的用户消息"); input.setText(target.prompt()); panel.addView(input);
        CheckBox attachments = new CheckBox(this); attachments.setTag("message-resend-attachments");
        attachments.setText("同时发送原附件（" + target.attachments().size() + " 个）");
        attachments.setChecked(!target.attachments().isEmpty());
        attachments.setVisibility(target.attachments().isEmpty() ? View.GONE : View.VISIBLE); panel.addView(attachments);
        ScrollView scroll = new ScrollView(this); scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("编辑并重发").setView(scroll)
                .setPositiveButton("回退并发送", null).setNegativeButton("取消", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            List<ChatAttachment> files = attachments.isChecked() ? target.attachments() : Collections.emptyList();
            if (submitTurn(input.getText().toString().trim(), files, target)) dialog.dismiss();
        }));
        dialog.show();
    }

    private CheckBox messageContextChoice(ChatStore.Conversation chat) {
        CheckBox choice=new CheckBox(this);choice.setTag("message-edit-context");
        choice.setText("下次主动发送时，按当前全部可见历史重建上下文");
        choice.setChecked(true);choice.setEnabled(!chat.contextRebuild);
        return choice;
    }

    private void editMessageDialog(ChatStore.Conversation chat,ChatStore.Entry entry,boolean reasoning) {
        if(messageMutationBusy()){toast("请先停止当前任务，等待保存完成");return;}
        final int revision=entry.revision;
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(18),dp(8),dp(18),dp(8));
        TextView hint=text(reasoning ? "仅编辑模型实际返回或你手工添加的思考记录，不修改服务器内部推理。保存不重新生成回复。"
                : "编辑用户或 AI 消息，只保存，不重新生成。后续回复和已执行操作不重做。",12,R.color.muted);fields.addView(hint);
        EditText input=new EditText(this);input.setTag("message-edit-input");input.setSingleLine(false);input.setMinLines(4);input.setMaxLines(12);
        input.setGravity(Gravity.TOP|Gravity.START);input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setText(reasoning?entry.reasoning:entry.content);fields.addView(input,new LinearLayout.LayoutParams(-1,-2));
        CheckBox context=messageContextChoice(chat);fields.addView(context);
        fields.addView(text("不勾选则只改本机显示，现有原生上下文保留。以后选择重建时，会采用当时全部可见历史；旧 Session 保留在本机，但不再续用。旧附件只作为文件引用，不自动重发图片。",11,R.color.muted));
        ScrollView scroll=new ScrollView(this);scroll.addView(fields);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(reasoning?"编辑思考文本（不重新生成）":"仅修订本地记录")
                .setView(scroll).setPositiveButton("保存",null).setNegativeButton("取消",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(applyMessageChange(chat.id,entry.id,revision,false,reasoning,input.getText().toString(),context.isChecked()))dialog.dismiss();
        }));dialog.show();
    }

    private void confirmDeleteMessage(ChatStore.Conversation chat,ChatStore.Entry entry,boolean reasoningOnly) {
        if(messageMutationBusy()){toast("请先停止当前任务，等待保存完成");return;}
        final int revision=entry.revision;CheckBox context=messageContextChoice(chat);
        new AlertDialog.Builder(this).setTitle(reasoningOnly?"删除思考文本？":"删除这条消息？")
                .setMessage(reasoningOnly ? "只清空这条 AI 消息的思考记录，正文和工具记录保留；不重新调用模型。"
                        : "只删除选中的用户 / AI 消息，其他消息保留。不撤销已经完成的手机操作或文件变化；上传文件、已独立保存的记忆和 Skills 保留。旧原生 Session 不在这里擦除。")
                .setView(context).setPositiveButton("删除",(d,w)->applyMessageChange(chat.id,entry.id,revision,!reasoningOnly,reasoningOnly,"",context.isChecked()))
                .setNegativeButton("取消",null).show();
    }

    private boolean applyMessageChange(String chatId,String entryId,int revision,boolean delete,boolean reasoning,String value,boolean affectContext) {
        if(messageMutationBusy() || !MESSAGE_MUTATION.compareAndSet(false,true)){toast("请先停止任务，等待保存完成");return false;}
        refreshHeader();
        final android.content.Context app=getApplicationContext();
        new Thread(()->{
            String result;long started=android.os.SystemClock.elapsedRealtime();
            try {
                boolean changed;
                if(delete){store.deleteMessage(chatId,entryId,revision,affectContext);changed=true;}
                else changed=store.editMessage(chatId,entryId,revision,reasoning,value,affectContext);
                result=changed ? (delete?"消息已删除":"修改已保存")+"，未调用模型" : "内容未变，未调用模型";
                if(changed && (!reasoning || delete)) {
                    try { AppStorage.memory(app).forgetHistory(chatId); }
                    catch(Exception error){result+="；历史参考清理失败："+error.getMessage();}
                }
                android.util.Log.i("OpenCodeChat","local_edit kind="+(delete?"delete":reasoning?"reasoning":"text")
                        +" duration_ms="+(android.os.SystemClock.elapsedRealtime()-started)+" model_calls=0");
            } catch(Exception error){result="未保存："+error.getMessage();}
            finally { MESSAGE_MUTATION.set(false); }
            String outcome=result;
            runOnUiThread(()->{if(isDestroyed())return;if(chatId.equals(conversation.id))renderConversation(true);else refreshHeader();toast(outcome);});
        },"edit-local-message").start();
        return true;
    }

    private void rememberMessage(ChatStore.Conversation chat,ChatStore.Entry entry) {
        EditText value=field("","要记住的偏好 / 事实",false);value.setSingleLine(false);
        value.setText(entry.content.length()>2000?entry.content.substring(0,2000):entry.content);
        new AlertDialog.Builder(this).setTitle("保存到长期记忆").setView(value).setPositiveButton("保存",(d,w)->{
            try{AppStorage.memory(this).remember(value.getText().toString(),"note",chat.id);toast("已保存到本机记忆");}
            catch(Exception error){toast(error.getMessage());}
        }).setNegativeButton("取消",null).show();
    }

    private void refreshHeader() {
        if (conversation == null || title == null) return;
        setTextIfChanged(title,conversation.title);
        boolean busy = PhoneAgentService.isRunning();
        boolean pendingTurn=false;for(ChatStore.Entry e:conversation.entries)if("running".equals(e.status)){pendingTurn=true;break;}
        boolean compacting=NativeContextCompactor.isRunning();
        boolean blocked=busy||compacting||pendingTurn||MESSAGE_MUTATION.get();
        setTextIfChanged(subtitle,MESSAGE_MUTATION.get()?"正在保存本地消息…":busy ? (conversation.id.equals(PhoneAgentService.activeConversation()) ? "正在回复 · 可以停止" : "另一个对话正在执行任务")
                : conversation.entries.isEmpty() ? "Pocket Agent" : "已保存 · " + conversation.entries.size() + " 条消息" + (conversation.contextRebuild?" · 修订待续聊":""));
        AgentMode mode = conversation.mode();
        setTextIfChanged(modeButton,mode.buttonLabel);
        setTextIfChanged(connectionStatus,"DeepSeek 官方 API · 付费" + " · " + (prefs.useProxy(conversation.modelId) ? "模型专用 SOCKS" : "系统网络 / VPN")
                + (mode.phoneEnabled() ? PhoneController.isReady(this) ? " · " + PhoneController.backendLabel(this) : " · 手机控制待授权" : " · 不操作手机")
                + (mode.workspaceEnabled() ? " · 本地 Linux / 代码" : "")
                + (prefs.memoryEnabled() && prefs.learningForConversation(conversation.id) ? " · 记忆" : "")
                + (prefs.skillsEnabled() && prefs.learningForConversation(conversation.id) ? " · Skills" : "")
                + (!prefs.learningForConversation(conversation.id) ? " · 不跨会话学习" : "") + (prefs.searchEnabled() ? " · 搜索" : ""));
        sendButton.setVisibility(busy ? View.GONE : View.VISIBLE); sendButton.setEnabled(!blocked && !importingAttachments);
        attachButton.setEnabled(!blocked && !importingAttachments);
        stopButton.setVisibility(busy ? View.VISIBLE : View.GONE);
        modelSpinner.setEnabled(!blocked); modeButton.setEnabled(!blocked);
        refreshContextUsage(false);
    }

    /** Only read native metadata on a background thread, never on each streaming update. */
    private void refreshContextUsage(boolean force) {
        if (conversation == null || contextUsageButton == null) return;
        String chat = conversation.id, session = conversation.sessionId, model = conversation.modelId;
        boolean active = PhoneAgentService.isRunning(), compacting = NativeContextCompactor.isRunning();
        boolean rebuilding = conversation.contextRebuild;
        String key = chat + "|" + session + "|" + model + "|" + active + "|" + compacting + "|" + rebuilding;
        if (!force && key.equals(contextKey)) return;
        contextKey = key; int generation = contextGeneration.incrementAndGet();
        if (compacting) { setContextBadge("压缩中", "上下文正在压缩"); return; }
        if (active) { setContextBadge("运行中", "模型正在运行，上下文用量将在结束后更新"); return; }
        if (rebuilding || session == null || session.isBlank()) { setContextBadge("—", rebuilding ? "上下文等待重建" : "当前没有原生上下文"); return; }
        setContextBadge("读取中", "正在读取上下文占用");
        Context app = getApplicationContext();
        contextIO.execute(() -> {
            NativeContextStore.Snapshot value = null;
            try { value = NativeContextStore.read(app, session, model); } catch (Exception ignored) { }
            NativeContextStore.Snapshot result = value;
            runOnUiThread(() -> {
                if (isDestroyed() || generation != contextGeneration.get() || conversation == null || !chat.equals(conversation.id)) return;
                ContextUsage usage = result == null ? null : result.usage();
                String label = usage == null ? "—" : usage.percentage() == null ? "已记录" : usage.percentage() + "%";
                setContextBadge(label, usage == null ? "暂无上下文用量，点击查看详情"
                        : "最近一次模型调用 " + usage.format() + "，点击查看详情和压缩");
            });
        });
    }

    private void setContextBadge(String value, String description) {
        contextUsageButton.setText("上下文\n" + value);
        contextUsageButton.setContentDescription(description);
    }

    private void showContextPanel() {
        if (conversation == null) return;
        String chat = conversation.id, session = conversation.sessionId, model = conversation.modelId;
        boolean rebuilding = conversation.contextRebuild;
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(8), dp(20), dp(8));
        TextView status = text("正在读取 OpenCode 本地会话…", 14, R.color.text); panel.addView(status);
        android.widget.ProgressBar progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        progressParams.topMargin = dp(12); panel.addView(progress, progressParams);
        TextView details = text("", 12, R.color.muted); details.setPadding(0, dp(12), 0, 0); panel.addView(details);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("上下文占用")
                .setView(panel).setNegativeButton("关闭", null).setPositiveButton("压缩上下文", null).show();
        Button compact = dialog.getButton(AlertDialog.BUTTON_POSITIVE); compact.setEnabled(false);
        if (rebuilding || session == null || session.isBlank()) {
            status.setText(rebuilding ? "历史已修订，下一次发送时会重建原生上下文。" : "当前对话还没有原生上下文。");
            details.setText("发送并收到模型回复后，可查看最近一次请求的 Token 用量。"); return;
        }
        Context app = getApplicationContext();
        contextIO.execute(() -> {
            NativeContextStore.Snapshot snapshot = null; String failure = "";
            try { snapshot = NativeContextStore.read(app, session, model); }
            catch (Exception error) { failure = error.getMessage() == null ? "本地会话读取失败" : error.getMessage(); }
            NativeContextStore.Snapshot result = snapshot; String problem = failure;
            runOnUiThread(() -> {
                if (isDestroyed() || !dialog.isShowing()) return;
                if (conversation == null || !chat.equals(conversation.id) || !session.equals(conversation.sessionId)) {
                    status.setText("当前对话已变化，请重新打开面板。"); return;
                }
                if (!problem.isEmpty() || result == null) { status.setText("读取失败：" + problem); return; }
                ContextUsage usage = result.usage();
                if (!result.knownSession()) status.setText("未找到原生会话；历史消息不会被删除。");
                else if (result.compacted()) status.setText("上下文已压缩，等待下一次模型调用更新占用。");
                else if (usage == null) status.setText("尚无可用的模型 Token 统计。");
                else {
                    status.setText(usage.format());
                    Integer percent = usage.percentage();
                    if (percent != null) { progress.setVisibility(View.VISIBLE); progress.setProgress(Math.min(100, percent)); }
                }
                String note = "显示 OpenCode 最近一次有效模型步骤的用量，不是全部历史累计；新增消息、工具和系统指令会影响下一次请求。\n输入 /context 或 /compact 也可打开此面板。";
                if (usage != null) note += "\n\n输入 " + usage.input + " · 输出 " + usage.output + " · 推理 " + usage.reasoning
                        + "\n缓存读取 " + usage.cacheRead + " · 缓存写入 " + usage.cacheWrite;
                if (result.window() <= 0) note += "\n\n当前模型的上下文窗口未知，因此不显示百分比。";
                if (!result.nativeModel().isBlank()) note += "\n\n原生会话模型：" + result.nativeModel();
                if (usage != null && !usage.modelId.isBlank() && !model.endsWith(usage.modelId))
                    note += "\n模型已切换：用量来自上一次模型 " + usage.modelId + "。";
                if (result.reverted()) note += "\n\n检测到尚未确认的回退，为保护原记录，暂不能压缩。";
                details.setText(note);
                boolean allowed = result.knownSession() && !result.reverted() && !result.nativeModel().isBlank()
                        && !messageMutationBusy();
                compact.setEnabled(allowed);
                compact.setOnClickListener(view -> confirmContextCompaction(dialog, chat, session, result.nativeModel()));
            });
        });
    }

    private void confirmContextCompaction(AlertDialog panel, String chat, String session, String nativeModel) {
        if (conversation == null || !chat.equals(conversation.id) || !session.equals(conversation.sessionId) || messageMutationBusy()) {
            toast("请等待当前任务结束，并确认仍在原会话中"); return;
        }
        new AlertDialog.Builder(this).setTitle("压缩当前上下文？")
                .setMessage("将调用 OpenCode 原生压缩：把部分旧上下文概括为摘要，保留本地原始对话。摘要可能遗漏细节。\n\n原生会话模型："
                        + nativeModel + "。如果压缩专用模型与会话模型不同，本版会停止操作。此次 DeepSeek 模型请求按量付费。")
                .setNegativeButton("取消", null).setPositiveButton("开始压缩", (d, w) -> {
                    if (messageMutationBusy() || !NativeContextCompactor.begin()) { toast("请先等待当前任务结束"); return; }
                    panel.dismiss(); refreshHeader(); toast("正在使用 OpenCode 压缩上下文…");
                    Context app = getApplicationContext();
                    java.lang.ref.WeakReference<MainActivity> activity = new java.lang.ref.WeakReference<>(this);
                    new Thread(() -> {
                        String outcome;
                        try { NativeContextCompactor.compact(app, chat, session, nativeModel); outcome = "上下文压缩完成；下一次回复后更新占用"; }
                        catch (Exception error) { outcome = "压缩未完成：" + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()); }
                        finally { NativeContextCompactor.end(); }
                        String result = outcome;
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                            MainActivity screen = activity.get();
                            if (screen != null && !screen.isDestroyed()) { screen.refreshHeader(); screen.refreshContextUsage(true); screen.toast(result); }
                        });
                    }, "opencode-context-compaction").start();
                }).show();
    }

    AlertDialog chooseMode() {
        return new AlertDialog.Builder(this).setTitle("本对话的模式")
                .setSingleChoiceItems(AgentMode.choices(), conversation.mode().ordinal(),
                        (dialog, which) -> { if(!MESSAGE_MUTATION.get()){conversation.setMode(AgentMode.values()[which]); store.save(); refreshHeader();} dialog.dismiss(); }).show();
    }

    private void newConversation() {
        if(MESSAGE_MUTATION.get()){toast("请等消息保存完成");return;}
        AgentMode mode = conversation.mode();
        String modelId = ModelRegistry.find(conversation.modelId) == null ? ModelRegistry.all().get(0).id : conversation.modelId;
        conversation = store.create(modelId, mode == AgentMode.PHONE); conversation.setMode(mode); store.save();
        chatInput.setText(prefs.draft(conversation.id)); selectModel(); renderConversation(true);
    }

    private void showHistory() {
        if(MESSAGE_MUTATION.get()){toast("请等待本地保存完成");return;}
        List<ChatStore.Conversation> history = new ArrayList<>(store.conversations);
        history.sort((a, b) -> Long.compare(b.updated, a.updated));
        SimpleDateFormat date = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        Dialog drawer = new Dialog(this); drawer.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(12), dp(16), dp(12), dp(12));
        panel.setBackgroundColor(getColor(R.color.chat_panel));
        TextView heading = text("Pocket Agent", 16, R.color.text);
        heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); heading.setPadding(dp(10),0,0,dp(12)); panel.addView(heading);
        Button fresh = button("＋ 新建对话");
        fresh.setMinHeight(dp(48)); fresh.setGravity(Gravity.START|Gravity.CENTER_VERTICAL); fresh.setPadding(dp(10),0,dp(10),0);
        fresh.setTextColor(getColor(R.color.text)); fresh.setStateListAnimator(null);
        fresh.setBackground(round(getColor(R.color.card),12,getColor(R.color.composer_border)));
        panel.addView(fresh); fresh.setOnClickListener(view -> { drawer.dismiss(); newConversation(); });
        TextView recent = text("对话历史", 12, R.color.muted);
        recent.setPadding(dp(10),dp(22),0,dp(8)); panel.addView(recent);
        ListView list = new ListView(this); list.setDivider(null);
        list.setAdapter(new ArrayAdapter<ChatStore.Conversation>(this, android.R.layout.simple_list_item_1, history) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                ChatStore.Conversation item = getItem(position);
                boolean selected = item.id.equals(conversation.id);
                LinearLayout row = (LinearLayout) convertView;
                if (row == null) {
                    row = new LinearLayout(MainActivity.this); row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(dp(10),dp(9),dp(10),dp(9)); row.setMinimumHeight(dp(54));
                    TextView name = text("",14,R.color.text); name.setMaxLines(1); name.setEllipsize(TextUtils.TruncateAt.END); row.addView(name);
                    TextView detail = text("",11,R.color.muted); detail.setMaxLines(1); detail.setEllipsize(TextUtils.TruncateAt.END); row.addView(detail);
                }
                TextView name = (TextView) row.getChildAt(0);
                name.setText(item.title); name.setTypeface(Typeface.create(selected ? "sans-serif-medium" : "sans-serif",Typeface.NORMAL));
                ((TextView) row.getChildAt(1)).setText((selected ? "当前 · " : "") + date.format(new Date(item.updated)) + " · " + shortModel(modelName(item.modelId)));
                row.setBackground(selected ? round(getColor(R.color.user_bubble),10,0) : null);
                return row;
            }
        });
        panel.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (MESSAGE_MUTATION.get()) { toast("请等待本地保存完成"); return; }
            store.selectAsync(history.get(position).id); conversation = store.current(); chatInput.setText(prefs.draft(conversation.id)); selectModel(); renderConversation(true); drawer.dismiss();
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            ChatStore.Conversation item = history.get(position);
            new AlertDialog.Builder(this).setTitle(item.title).setItems(new String[]{"重命名", "删除会话"}, (dialog, choice) -> {
                drawer.dismiss();
                if (choice == 0) renameConversation(item); else confirmDeleteConversation(item);
            }).show();
            return true;
        });
        drawer.setContentView(panel); drawer.show();
        Window window = drawer.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent); window.setGravity(Gravity.START);
            window.setLayout(Math.min(dp(360),(int) (getResources().getDisplayMetrics().widthPixels * .87)), ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private void renameConversation(ChatStore.Conversation item) {
        EditText input = new EditText(this); input.setSingleLine(true); input.setText(item.title);
        new AlertDialog.Builder(this).setTitle("重命名对话").setView(input).setPositiveButton("保存", (dialog, which) -> {
            if (MESSAGE_MUTATION.get()) { toast("请等待本地保存完成"); return; }
            String name = input.getText().toString().trim(); if (!name.isEmpty()) { item.rename(name); store.save(); refreshHeader(); }
        }).setNegativeButton("取消", null).show();
    }

    private void confirmDeleteConversation(ChatStore.Conversation item) {
        if (PhoneAgentService.isRunning() || NativeContextCompactor.isRunning() || deletingConversation || MESSAGE_MUTATION.get()) { toast("请先等待当前任务结束，再删除会话"); return; }
        CheckBox nativeHistory = new CheckBox(this);
        nativeHistory.setText("同时删除 OpenCode 原生 Session 记录");
        nativeHistory.setChecked(false);
        nativeHistory.setEnabled(!item.allSessionIds().isEmpty());
        nativeHistory.setPadding(dp(18), dp(5), dp(18), dp(5));
        new AlertDialog.Builder(this).setTitle("删除会话？")
                .setMessage("删除本机对话、草稿与该会话的历史参考；已单独保存的长期记忆、Skills 和工作区文件保留。勾选后逐个删除当前及修订前的原生 Session；部分失败不回滚已删 Session，本机对话保留，可重试。")
                .setView(nativeHistory).setPositiveButton("删除", (dialog, which) -> {
                    if (PhoneAgentService.isRunning() || deletingConversation || MESSAGE_MUTATION.get()) { toast("当前有任务正在运行，未删除"); return; }
                    deletingConversation = true;
                    final boolean removeNative = nativeHistory.isChecked();
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> {
                        try {
                            if (removeNative) for(String session:item.allSessionIds())NativeSessionDelete.delete(app,session);
                            store.delete(item.id);
                            String cleanupIssue = "";
                            try { AppStorage.memory(app).forgetHistory(item.id); }
                            catch (Exception error) { cleanupIssue = "历史参考清理失败：" + error.getMessage(); }
                            if (!prefs.clearConversationState(item.id)) cleanupIssue += " 草稿配置清理失败";
                            String outcome = cleanupIssue.isEmpty() ? "会话已从本机删除" : "会话已删除，但" + cleanupIssue;
                            runOnUiThread(() -> {
                                deletingConversation = false;
                                if (isDestroyed()) return;
                                if (item.id.equals(conversation.id)) {
                                    conversation = store.current(); chatInput.setText(prefs.draft(conversation.id));
                                    selectModel(); renderConversation(true);
                                }
                                toast(outcome);
                            });
                        } catch (Exception error) {
                            runOnUiThread(() -> { deletingConversation = false; if (!isDestroyed()) toast("删除未完成：" + error.getMessage()); });
                        }
                    }, "delete-local-conversation").start();
                }).setNegativeButton("取消", null).show();
    }

    private void showSettings() {
        LinearLayout panel = new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL); panel.setPadding(dp(20), dp(8), dp(20), dp(12));
        ScrollView scroll = new ScrollView(this); scroll.addView(panel);
        ModelRegistry.Model model = ModelRegistry.find(conversation.modelId);
        Button deepSeek = button("DeepSeek 官方 API 设置（付费 / 非免费）"); panel.addView(deepSeek);
        deepSeek.setOnClickListener(v -> DeepSeekSettings.show(this));
        panel.addView(text("仅支持 DeepSeek 官方 API。需自行填写 Key；聊天、OCR 和上下文压缩按官方标准计费。", 11, R.color.muted));
        if (model == null) {
            panel.addView(text("此会话模型不可用，请选择 DeepSeek 官方付费模型。", 12, R.color.muted));
            new AlertDialog.Builder(this).setTitle("模型设置").setView(scroll).setPositiveButton("关闭", null).show();
            return;
        }
        Switch aiTitles = new Switch(this); aiTitles.setText("AI 自动命名新对话（首轮原生 title agent）");
        aiTitles.setChecked(prefs.aiTitlesEnabled()); panel.addView(aiTitles);
        aiTitles.setOnCheckedChangeListener((view, checked) -> prefs.setAiTitlesEnabled(checked));
        panel.addView(text("标题随首轮正常回复生成；手工标题和旧会话不会被覆盖。", 11, R.color.muted));
        TextView modelLabel = text(shortModel(model.name) + " · 仅模型连接代理", 14, R.color.text); panel.addView(modelLabel);
        Switch proxy = new Switch(this); proxy.setText("此模型仅通过 SOCKS"); proxy.setChecked(prefs.useProxy(model.id)); panel.addView(proxy);
        EditText host = field(prefs.proxyHost(), "SOCKS 地址", false); panel.addView(host);
        EditText port = field(String.valueOf(prefs.proxyPort()), "SOCKS 端口", true); panel.addView(port);
        TextView hint = text("关闭 SOCKS：使用系统网络，按 VPN 的分应用规则连接，并非绕过 VPN。开启 SOCKS：此模型经指定端口连接（默认 v2rayNG 127.0.0.1:10808），失败不回退。不会修改系统代理或 VPN 设置。", 11, R.color.muted); panel.addView(hint);
        proxy.setOnCheckedChangeListener((view, checked) -> { prefs.setUseProxy(model.id, checked); refreshHeader(); });
        Button permission = button("Phone Use 无障碍权限"); panel.addView(permission); permission.setOnClickListener(view -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        Switch glow=new Switch(this);glow.setText("AI 控制手机时显示系统悬浮跑马灯");glow.setChecked(prefs.phoneGlowEnabled());panel.addView(glow);
        settingsGlowStatus=text(PhoneGlow.permissionStatus(this),12,R.color.muted);panel.addView(settingsGlowStatus);
        glow.setOnCheckedChangeListener((v,on)->{prefs.setPhoneGlowEnabled(on);PhoneGlow.refresh();
            if(on&&!PhoneGlow.permitted(this))new AlertDialog.Builder(this).setTitle("跑马灯需要系统悬浮窗权限")
                    .setMessage("跑马灯显示在被控制 App 的屏幕边缘，不依赖 Pocket Agent 页面。未授权时不显示软件内替代效果。")
                    .setPositiveButton("去授权",(d,w)->openOverlayPermissionSettings()).setNegativeButton("稍后",null).show();});
        Button overlay=button("授权系统悬浮窗（跨 App 跑马灯）");panel.addView(overlay);
        overlay.setOnClickListener(v->openOverlayPermissionSettings());
        panel.addView(text("始终使用真正的系统悬浮窗，Shizuku / 无障碍后端都需要单独授权。切换 App 或退出对话页不会关闭；AI 任务完成 / 停止 / 错误后关闭，不抢焦点或触摸。",11,R.color.muted));
        Switch ocr=new Switch(this);ocr.setText("允许 DeepSeek Flash 图像 OCR（额外付费，图片会上传）");ocr.setChecked(prefs.ocrEnabled());panel.addView(ocr);
        ocr.setOnCheckedChangeListener((v,on)->prefs.setOcrEnabled(on));
        Button vision=button("OCR 图像模型："+prefs.ocrModelId());panel.addView(vision);
        vision.setOnClickListener(v->{java.util.List<ModelRegistry.Model> models=ModelRegistry.visionModels();
            if(models.isEmpty()){toast("当前没有支持图像输入的模型");return;}
            String[] names=new String[models.size()];int selected=0;
            for(int i=0;i<models.size();i++){names[i]=models.get(i).name;if(models.get(i).id.equals(prefs.ocrModelId()))selected=i;}
            new AlertDialog.Builder(this).setTitle("文本模型调用的独立图像 OCR 模型").setSingleChoiceItems(names,selected,(d,i)->{prefs.setOcrModelId(models.get(i).id);vision.setText("OCR 图像模型："+prefs.ocrModelId());d.dismiss();}).show();});
        panel.addView(text("OCR 使用 DeepSeek Flash，单独发送付费请求；截图仅临时保留，识别后删除。",11,R.color.muted));
        TextView phoneLabel = text("手机控制权限", 15, R.color.text); phoneLabel.setPadding(0, dp(20), 0, dp(8)); panel.addView(phoneLabel);
        settingsShizukuStatus = text(ShizukuShell.status(), 12, R.color.muted); panel.addView(settingsShizukuStatus);
        Button authorize = button("授权 Shizuku（ADB shell）"); panel.addView(authorize);
        authorize.setOnClickListener(view -> requestShizuku());
        Button backend = button("控制后端：" + backendPreferenceLabel()); panel.addView(backend);
        backend.setOnClickListener(view -> {
            if (messageMutationBusy()) { toast("请等当前任务结束后再切换控制后端"); return; }
            String current = prefs.phoneBackend();
            new AlertDialog.Builder(this).setTitle("手机操作后端")
                    .setSingleChoiceItems(new String[]{"自动：优先无障碍，备用 Shizuku", "仅无障碍控件操作", "仅 Shizuku / ADB", "Root / su（需设备已 Root）"},
                            "accessibility".equals(current) ? 1 : "shizuku".equals(current) ? 2 : "root".equals(current) ? 3 : 0,
                            (d, which) -> { prefs.setPhoneBackend(new String[]{"auto", "accessibility", "shizuku", "root"}[which]);
                                backend.setText("控制后端：" + backendPreferenceLabel()); refreshHeader(); d.dismiss();
                                if (which == 3 && !RootShell.isReady()) toast("请点击下方“授权并测试 Root”"); }).show();
        });
        TextView rootStatus = text(RootShell.isReady() ? "Root 已验证 · UID 0" : "Root 尚未验证", 12, R.color.muted);
        panel.addView(rootStatus);
        Button rootTest = button("授权并测试 Root（id -u）"); rootTest.setTag("root-test"); panel.addView(rootTest);
        rootTest.setOnClickListener(view -> {
            if (messageMutationBusy()) { toast("请等当前任务结束后再测试 Root"); return; }
            rootTest.setEnabled(false); rootStatus.setText("正在请求 Root；如手机弹窗请自行确认…");
            new Thread(() -> {
                String message;
                try { org.json.JSONObject result = new RootShell().probe();
                    message = result.optBoolean("ok") ? "Root 已验证 · UID 0" : "Root 不可用或未授权（未得到 UID 0）";
                } catch (Exception error) { message = error.getMessage(); }
                String resultMessage = message;
                runOnUiThread(() -> { if (!isDestroyed()) { rootStatus.setText(resultMessage); rootTest.setEnabled(true); refreshHeader(); } });
            }, "root-authorization-probe").start();
        });
        Switch shellSwitch = new Switch(this); shellSwitch.setText("允许 Phone Use 调用 shell 命令"); shellSwitch.setChecked(prefs.shellEnabled()); panel.addView(shellSwitch);
        shellSwitch.setOnCheckedChangeListener((view, checked) -> prefs.setShellEnabled(checked));
        TextView shellHint = text("Phone Use / 全能 Work 均可调用；命令记入工具日志。Shizuku 的 UID 2000 不是 Root；仅选择并验证 Root 后才使用 UID 0。自动模式不会切换到 Root。", 11, R.color.muted); panel.addView(shellHint);
        TextView shellTestResult = text("", 11, R.color.muted); panel.addView(shellTestResult);
        Button shellTest = button("测试 Shizuku：id / wm size"); panel.addView(shellTest);
        shellTest.setOnClickListener(view -> {
            shellTest.setEnabled(false); shellTestResult.setText("正在以 Shizuku 执行…");
            network.execute(() -> {
                try {
                    org.json.JSONObject result = ShizukuShell.get(this).execute("id; wm size", 5000, 8192);
                    runOnUiThread(() -> { shellTestResult.setText("UID " + result.optInt("uid", -1) + " / exit " + result.optInt("exit_code", -1)
                            + "\n" + result.optString("output")); shellTest.setEnabled(true); shizukuChanged(); });
                } catch (Exception exception) {
                    runOnUiThread(() -> { shellTestResult.setText("测试失败：" + exception.getMessage()); shellTest.setEnabled(true); shizukuChanged(); });
                }
            });
        });
        Button storage = button("记忆 / 本地文件 / Linux / 搜索"); panel.addView(storage);
        storage.setOnClickListener(view -> startActivity(new Intent(this, StorageActivity.class)));
        TextView about = text("Pocket Agent " + BuildConfig.VERSION_NAME + " · OpenCode 运行时 " + RuntimeBootstrap.VERSION + "\n使用 DeepSeek 官方付费 API；本应用与 DeepSeek、OpenCode 官方无隶属关系。全能 Work 集成代码 / Linux / Phone Use，无需 Termux。", 11, R.color.muted); about.setPadding(0, dp(14), 0, 0); panel.addView(about);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("设置").setView(scroll)
                .setPositiveButton("保存", (d, which) -> saveProxy(host, port)).setNegativeButton("关闭", null).create();
        dialog.setOnDismissListener(d -> { settingsShizukuStatus = null; settingsGlowStatus = null; }); dialog.show();
    }

    private void openOverlayPermissionSettings(){
        try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,android.net.Uri.parse("package:"+getPackageName())));}
        catch(android.content.ActivityNotFoundException error){toast("请在手机应用权限中开启 Pocket Agent 的悬浮窗权限");}
    }

    private String backendPreferenceLabel() {
        return "root".equals(prefs.phoneBackend()) ? "Root / su" : "shizuku".equals(prefs.phoneBackend()) ? "仅 Shizuku / ADB" : "accessibility".equals(prefs.phoneBackend()) ? "仅无障碍" : "自动";
    }

    private void shizukuChanged() {
        if (settingsShizukuStatus != null) settingsShizukuStatus.setText(ShizukuShell.status());
        if (store != null) refreshHeader();
    }

    private void requestShizuku() {
        if (!ShizukuShell.serverRunning()) {
            toast("请先打开 Shizuku 并启动服务");
            Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
            if (launch != null) startActivity(launch);
            return;
        }
        if (ShizukuShell.authorized()) { shizukuChanged(); toast("Shizuku 已授权"); return; }
        if (Shizuku.shouldShowRequestPermissionRationale()) { toast("请在 Shizuku 的授权应用列表中允许 Pocket Agent"); return; }
        Shizuku.requestPermission(2201);
    }

    private boolean saveProxy(EditText host, EditText port) {
        String address = host.getText().toString().trim(); int value = parsePort(port.getText().toString());
        if (address.isEmpty() || value < 1) { toast("SOCKS 地址或端口无效"); return false; }
        prefs.saveProxy(address, value); refreshHeader(); return true;
    }

    private TextView text(String value, int size, int color) {
        TextView text = new TextView(this); text.setText(value); text.setTextSize(size); text.setTextColor(getColor(color)); return text;
    }
    private Button button(String title) { Button button = new Button(this); button.setText(title); button.setTextSize(12); button.setAllCaps(false); return button; }
    private EditText field(String value, String hint, boolean numeric) {
        EditText field = new EditText(this); field.setSingleLine(true); field.setText(value); field.setHint(hint); field.setTextSize(14);
        field.setInputType(numeric ? android.text.InputType.TYPE_CLASS_NUMBER : android.text.InputType.TYPE_CLASS_TEXT); return field;
    }
    private GradientDrawable round(int color, int radius, int border) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(dp(1), border); return shape;
    }
    private void scrollBottom() { chatScroll.post(() -> {
        if (chatScroll.getChildCount() > 0) chatScroll.scrollTo(0,
                Math.max(0, chatScroll.getChildAt(0).getHeight() - chatScroll.getHeight()));
    }); }
    private void pickAttachments() {
        if (messageMutationBusy()) return;
        if (conversation.draftAttachments.size() >= AttachmentStore.MAX_COUNT) { toast("每条消息最多附加 5 个文件"); return; }
        attachmentConversation = conversation.id;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(picker, PICK_ATTACHMENTS); }
        catch (android.content.ActivityNotFoundException error) { toast("手机没有可用的文件选择器"); }
    }

    private void renderAttachmentDrafts() {
        if (attachmentDrafts == null) return;
        attachmentDrafts.removeAllViews();
        attachmentDrafts.setVisibility(conversation.draftAttachments.isEmpty() ? View.GONE : View.VISIBLE);
        for (ChatAttachment item : new ArrayList<>(conversation.draftAttachments)) {
            LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
            TextView label = text("📎 " + item.name + " · " + AttachmentStore.sizeLabel(item.size), 12, R.color.text);
            label.setSingleLine(true); label.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button remove = button("移除"); remove.setContentDescription("移除附件 " + item.name);
            remove.setEnabled(!PhoneAgentService.isRunning() && !MESSAGE_MUTATION.get() && !importingAttachments);
            row.addView(remove, new LinearLayout.LayoutParams(dp(64), dp(36)));
            remove.setOnClickListener(view -> {
                if (messageMutationBusy()) return;
                conversation.draftAttachments.remove(item); store.save(); renderAttachmentDrafts();
            });
            attachmentDrafts.addView(row);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_ATTACHMENTS || resultCode != RESULT_OK || data == null) return;
        ChatStore.Conversation target = store.find(attachmentConversation);
        if (target == null || messageMutationBusy()) { toast("会话已关闭或任务正在运行，请重新附加"); return; }
        List<android.net.Uri> files = new ArrayList<>();
        if (data.getClipData() != null) for (int i=0;i<data.getClipData().getItemCount();i++) files.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) files.add(data.getData());
        if (files.size() + target.draftAttachments.size() > AttachmentStore.MAX_COUNT) { toast("每条消息最多附加 5 个文件"); return; }
        if (files.isEmpty()) return;
        importingAttachments = true; refreshHeader(); renderAttachmentDrafts();
        network.execute(() -> {
            String problem = ""; int imported = 0;
            try {
                AttachmentStore attachments = new AttachmentStore(AppStorage.workspace(this));
                for (android.net.Uri uri : files) {
                    String name = "attachment.bin";
                    try (android.database.Cursor cursor = getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                        if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
                    }
                    String mime = getContentResolver().getType(uri);
                    ChatAttachment item;
                    try (java.io.InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new java.io.IOException("无法读取所选文件");
                        item = attachments.importFile(target.id, name, mime, input, new ArrayList<>(target.draftAttachments));
                    }
                    synchronized (store) { target.draftAttachments.add(item); store.save(); }
                    if (!store.storageError.isEmpty()) throw new java.io.IOException(store.storageError);
                    imported++;
                }
            } catch (Exception error) { problem = error.getMessage() == null ? error.toString() : error.getMessage(); }
            int count = imported; String failure = problem;
            runOnUiThread(() -> {
                importingAttachments = false;
                if (isDestroyed()) return;
                renderAttachmentDrafts(); refreshHeader();
                toast(failure.isEmpty() ? "已附加 " + count + " 个文件，发送后才交给模型" : "已附加 " + count + " 个；" + failure);
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("attachment_conversation", attachmentConversation);
        super.onSaveInstanceState(state);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_SHORT).show(); }
    private static int parsePort(String text) { try { int value = Integer.parseInt(text.trim()); return value > 0 && value <= 65535 ? value : -1; } catch (Exception ignored) { return -1; } }
    private static String shortModel(String name) { return name.replace(" Contributor Free", "").replace(" Free", ""); }
    private static String modelName(String id) { ModelRegistry.Model model = ModelRegistry.find(id); return model == null ? "模型" : model.name; }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handleSearchIntent(intent); }
    private void handleSearchIntent(Intent intent) {
        // The exported launcher never trusts external Intent extras as automatic user actions.
        if(conversation==null)return;
        String prompt = PENDING_SEARCH.getAndSet(null);
        if (prompt == null || messageMutationBusy()) return;
        conversation = store.create(conversation.modelId, false); selectModel(); renderConversation(true);
        chatInput.setText(prompt); sendMessage();
    }
    @Override protected void onResume() { super.onResume(); if(uiStalls!=null)uiStalls.start(); if (store != null) { renderConversation(false); shizukuChanged(); }
        PhoneGlow.refresh();
        if(settingsGlowStatus!=null)settingsGlowStatus.setText(PhoneGlow.permissionStatus(this)); }
    @Override protected void onPause() { if(uiStalls!=null)uiStalls.pause();super.onPause(); }
    @Override protected void onDestroy() {
        if(uiStalls!=null)uiStalls.close();
        try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        Shizuku.removeBinderReceivedListener(shizukuReceived); Shizuku.removeBinderDeadListener(shizukuDead);
        Shizuku.removeRequestPermissionResultListener(shizukuPermission);
        network.shutdownNow(); contextIO.shutdown(); super.onDestroy();
    }
    private static void setTextIfChanged(TextView view,String value){if(!TextUtils.equals(view.getText(),value))view.setText(value);}
    private final class TextBlock {
        final TextView view;final LinearLayout container;
        TextView indicator;LinearLayout controls;Button previous,next;
        List<String> source=Collections.emptyList();boolean markdown,visible,renderedMarkdown,selectable;int page;String rendered="";
        TextBlock(LinearLayout parent,int size,int color){
            container=new LinearLayout(MainActivity.this);container.setOrientation(LinearLayout.VERTICAL);parent.addView(container);
            view=text("",size,color);
            if(Build.VERSION.SDK_INT>=29)view.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
            view.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);container.addView(view);
        }
        private void ensureControls(){
            if(controls!=null)return;
            controls=new LinearLayout(MainActivity.this);previous=button("上一段");next=button("下一段");indicator=text("",11,R.color.muted);
            controls.addView(previous);controls.addView(indicator);controls.addView(next);container.addView(controls);
            previous.setOnClickListener(v->{page--;update(source,markdown,visible);});next.setOnClickListener(v->{page++;update(source,markdown,visible);});
        }
        void update(List<String> source,boolean markdown,boolean visible){
            this.source=source;this.markdown=markdown;this.visible=visible;container.setVisibility(visible?View.VISIBLE:View.GONE);
            if(!visible){if(controls!=null)controls.setVisibility(View.GONE);if(!rendered.isEmpty()){view.setText("");rendered="";}return;}
            if(!selectable){view.setTextIsSelectable(true);selectable=true;}
            if(markdown)view.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            TextPages value=TextPages.of(source,page);page=value.page;
            if(!value.text.equals(rendered)||renderedMarkdown!=markdown){view.setText(markdown?MarkdownText.render(value.text):value.text);rendered=value.text;renderedMarkdown=markdown;}
            if(value.pages>1)ensureControls();
            if(controls!=null)controls.setVisibility(value.pages>1?View.VISIBLE:View.GONE);
            if(value.pages>1){setTextIfChanged(indicator,(page+1)+" / "+value.pages);previous.setEnabled(page>0);next.setEnabled(page+1<value.pages);}
        }
    }
    private final class MessageViews {
        TextView label,body, state, toolToggle, toolDetail, reasoningToggle, reasoningDetail;
        LinearLayout toolCards;
        android.widget.ProgressBar spinner;
        int shownToolRevision=-1;String shownToolStatus="";
        TextBlock bodyBlock,reasoningBlock,toolBlock;
        String boundContent,boundReasoning,boundStatus,boundRuntime,boundError,boundModel;
        int boundTools=-1,boundToolRevision=-1,boundAttachments=-1,boundRevision=-1;
        boolean boundExpanded,boundReasoningExpanded;
        boolean dirty(ChatStore.Entry e){
            boolean dirty=boundContent!=e.content||boundReasoning!=e.reasoning||boundStatus!=e.status||boundRuntime!=e.runtimeStatus||boundError!=e.error||boundModel!=e.modelId
                ||boundTools!=e.tools.size()||boundToolRevision!=e.toolRevision||boundAttachments!=e.attachments.size()||boundRevision!=e.revision
                ||boundExpanded!=expanded||boundReasoningExpanded!=reasoningExpanded;
            boundContent=e.content;boundReasoning=e.reasoning;boundStatus=e.status;boundRuntime=e.runtimeStatus;boundError=e.error;boundModel=e.modelId;
            boundTools=e.tools.size();boundToolRevision=e.toolRevision;boundAttachments=e.attachments.size();boundRevision=e.revision;boundExpanded=expanded;boundReasoningExpanded=reasoningExpanded;
            return dirty;
        }
        String lastContent = "\u0000";
        String lastReasoning = "\u0000";
        boolean expanded,reasoningExpanded;
    }
}
