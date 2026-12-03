package io.github.iamsbbushi.pocketagent;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** A chat turn survives Activity recreation and switching to the phone app being operated. */
public final class PhoneAgentService extends Service {
    static final String ACTION_RUN = BuildConfig.APPLICATION_ID + ".RUN_TURN";
    static final String ACTION_STOP = BuildConfig.APPLICATION_ID + ".STOP_TURN";
    static final String ACTION_UPDATE = BuildConfig.APPLICATION_ID + ".TURN_UPDATE";
    private static final int NOTIFICATION_ID = 11436;
    private static final String CHANNEL = "agent_turn";
    private static volatile boolean running;
    private static volatile String activeConversation = "";
    private final Handler main = new Handler(Looper.getMainLooper());
    private OpenCodeRuntime runtime;
    private ChatStore store;
    private boolean streamUiPending;
    private final StreamMailbox mailbox=new StreamMailbox();
    private Runnable streamDrain;
    private void queueStream(ChatStore.Conversation chat,ChatStore.Entry entry,String value,boolean reasoning){
        if(mailbox.offer(value,reasoning))main.postDelayed(streamDrain,80);
    }
    private void applyStream(ChatStore.Conversation chat,ChatStore.Entry entry){
        main.removeCallbacks(streamDrain);
        StreamMailbox.Batch batch=mailbox.drain();
        if(batch.reasoning()!=null){entry.reasoning=batch.reasoning();entry.runtimeStatus="正在思考";}
        if(batch.text()!=null){entry.content=batch.text();entry.runtimeStatus="正在回复";}
        if(batch.text()!=null||batch.reasoning()!=null)streamChanged(chat,entry);
    }
    static String progress(ChatStore.Entry entry){
        int active=0;String name="";
        for(ToolActivity t:entry.toolCalls.values())if(t.active()){active++;name=t.name;}
        return active>0?"工具运行中 · "+name+(active>1?" 等 "+active+" 项":""):entry.runtimeStatus;
    }
    private boolean savePending;
    private final Runnable persistState=()->{savePending=false;store.saveAsync();};
    private void requestPersistence(){if(!savePending){savePending=true;main.postDelayed(persistState,700);}}
    private void flushPersistence(){main.removeCallbacks(persistState);savePending=false;store.saveAsync();}
    private void flushPersistence(Runnable completed){main.removeCallbacks(persistState);savePending=false;store.saveAsync(completed);}
    private volatile boolean turnStopping;
    private volatile String glowOwner="";
    private final java.util.concurrent.atomic.AtomicBoolean glowPermissionReported=new java.util.concurrent.atomic.AtomicBoolean();

    static boolean isRunning() { return running; }
    static String activeConversation() { return activeConversation; }

    @Override public void onCreate() {
        super.onCreate();
        store = ChatStore.get(this);
        runtime = new OpenCodeRuntime(this);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "AI 对话与手机任务", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if (ACTION_STOP.equals(intent.getAction())) {
            turnStopping=true;PhoneGlow.end(glowOwner);
            new Thread(() -> runtime.stop(), "stop-agent-turn").start();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        ChatStore.Conversation conversation = store.find(intent.getStringExtra("conversation"));
        if (conversation == null) { stopSelf(); return START_NOT_STICKY; }
        ChatStore.Entry entry = conversation.entry(intent.getStringExtra("entry"));
        if (entry == null) { stopSelf(); return START_NOT_STICKY; }
        streamDrain=()->applyStream(conversation,entry);
        glowOwner=entry.id;glowPermissionReported.set(false);
        turnStopping=false;running=true;
        activeConversation = conversation.id;
        entry.runtimeStatus = "正在启动内置 OpenCode…";
        Notification notification = notification(conversation.title);
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NOTIFICATION_ID, notification);
        changed(conversation);
        try {
            java.util.List<ChatAttachment> attachments = new java.util.ArrayList<>();
            for (ChatStore.Entry item : conversation.entries) {
                if (item.id.equals(entry.id)) break;
                if ("user".equals(item.role)) { attachments.clear(); attachments.addAll(item.attachments); }
            }
            ModelRegistry.Model selectedModel = ModelRegistry.find(entry.modelId);
            if (selectedModel == null) throw new IllegalArgumentException("只支持 DeepSeek 官方付费模型，请在对话中重新选择");
            if (conversation.prepareEngine(RuntimeBootstrap.VERSION)) requestPersistence();
            runtime.start(selectedModel, intent.getStringExtra("prompt"),
                    conversation.sessionId, conversation.phoneMode, conversation.workspaceMode, conversation.id, attachments,
                    RevisedConversationContext.beforeReply(conversation,entry.id),new OpenCodeRuntime.Listener() {
                @Override public void onStatus(String status) {
                    main.post(() -> { entry.runtimeStatus = "正在准备模型连接"; changed(conversation); });
                }
                @Override public void onPhase(String phase){main.post(()->{
                    if("running".equals(entry.status)){entry.runtimeStatus=phase;changed(conversation);}
                });}
                @Override public void onToolEvent(org.json.JSONObject part){main.post(()->{
                    if(!"running".equals(entry.status))return;
                    if(ToolActivity.update(entry.toolCalls,part,System.currentTimeMillis())){
                        entry.toolRevision++;entry.runtimeStatus="等待模型继续响应";changed(conversation);
                    }
                });
                }
                @Override public void onSession(String id) {
                    main.post(() -> {
                        if (!id.equals(conversation.sessionId)) { conversation.sessionId = id; conversation.sessionEngine=RuntimeBootstrap.VERSION; conversation.contextRebuild=false;requestPersistence(); }
                    });
                }
                @Override public void onTitle(String title) {
                    main.post(() -> {
                        if (new Prefs(PhoneAgentService.this).aiTitlesEnabled() && conversation.applyAiTitle(title)) changed(conversation);
                    });
                }
                @Override public void onText(String text) {
                    main.post(() -> {
                        if (!entry.content.isEmpty()) entry.content += "\n\n";
                        entry.content += text;
                        changed(conversation);
                    });
                }
                @Override public void onTextSnapshot(String text){queueStream(conversation,entry,text,false);}
                @Override public void onReasoningSnapshot(String text){queueStream(conversation,entry,text,true);}
                @Override public void onContentFiltered(){main.post(()->{
                    conversation.detachContext();
                    requestPersistence();
                });}
                @Override public void onPhoneControl(boolean active){if(active&&!turnStopping&&running&&entry.id.equals(glowOwner)){
                    if(new Prefs(PhoneAgentService.this).phoneGlowEnabled()&&!PhoneGlow.permitted(PhoneAgentService.this)&&glowPermissionReported.compareAndSet(false,true))
                        main.post(()->{entry.tools.add("跑马灯未显示：系统悬浮窗未授权；请在设置授权跨 App 悬浮窗，不会回退到软件内。手机任务继续运行。");changed(conversation);});
                    PhoneGlow.begin(PhoneAgentService.this,entry.id);
                }else PhoneGlow.end(entry.id);}
                @Override public void onTool(String text) {
                    main.post(() -> { entry.tools.add(text); changed(conversation); });
                }
                @Override public void onFinished(boolean success, String message) {
                    main.post(() -> finish(conversation, entry, success, message));
                }
            });
        } catch (Exception exception) {
            finish(conversation, entry, false, exception.getMessage());
        }
        return START_NOT_STICKY;
    }

    private void streamChanged(ChatStore.Conversation conversation,ChatStore.Entry entry) {
        if(!streamUiPending){streamUiPending=true;main.postDelayed(()->{
            streamUiPending=false;
            requestPersistence();
            sendBroadcast(new Intent(ACTION_UPDATE).setPackage(getPackageName()).putExtra("conversation",conversation.id),BuildConfig.APPLICATION_ID + ".INTERNAL_EVENTS");
        },80);}
    }

    private void finish(ChatStore.Conversation conversation, ChatStore.Entry entry, boolean success, String message) {
        applyStream(conversation,entry);
        for(ToolActivity t:entry.toolCalls.values())if(t.active()){t.status="interrupted";t.ended=System.currentTimeMillis();entry.toolRevision++;}
        turnStopping=true;PhoneGlow.end(entry.id);
        if (success && entry.content.isEmpty()) entry.content = message;
        entry.status = success ? "complete" : "error";
        if (!success) entry.error = message == null ? "任务未完成" : message;
        entry.runtimeStatus = success ? "已完成" : "已停止或未完成";
        changed(conversation);
        Prefs prefs = new Prefs(this);
        if (success && prefs.memoryEnabled() && prefs.historyMemoryEnabled() && prefs.learningForConversation(conversation.id)) {
            String lastUser = "";
            for (ChatStore.Entry item : conversation.entries) if ("user".equals(item.role)) lastUser = item.content;
            String user = lastUser;
            try { if (!LearningPolicy.blocksLearning(user)) AppStorage.memory(this).recordHistory(conversation.id, user, entry.content); }
            catch (Exception error) { entry.tools.add("记忆保存失败：" + error.getMessage()); }
        }
        // Retain foreground lifetime until the final snapshot has left the disk worker.
        // Keep running=true so a new turn cannot be stopped by this old turn's callback.
        flushPersistence(()->main.post(()->{
            running=false;activeConversation="";
            sendBroadcast(new Intent(ACTION_UPDATE).setPackage(getPackageName()).putExtra("conversation",conversation.id),BuildConfig.APPLICATION_ID + ".INTERNAL_EVENTS");
            stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
        }));
    }

    private void changed(ChatStore.Conversation conversation) {
        conversation.updated = System.currentTimeMillis();
        requestPersistence();
        streamChanged(conversation,null);
    }

    private Notification notification(String title) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PhoneAgentService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Pocket Agent · 正在回复").setContentText(title)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(null, "停止", stop).build()).build();
    }

    @Override public void onDestroy() {
        if(store!=null&&savePending)flushPersistence();
        turnStopping=true;PhoneGlow.end(glowOwner);
        main.removeCallbacksAndMessages(null);
        if (runtime != null) runtime.close();
        running = false;
        activeConversation = "";
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
