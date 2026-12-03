package io.github.iamsbbushi.pocketagent;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipFile;
import static org.junit.Assert.*;

/** Explicit opt-in live acceptance. Run write and reload in separate app processes.
 * Preserves all existing user chats/settings; creates visibly named test chats/files.
 * Real model calls are intentionally not part of the default Gradle/JVM test task. */
@RunWith(AndroidJUnit4.class)
public final class PocketAcceptanceDeviceTest {
    private static final String MARKER="PHONE_MEM7426";
    private static final String FILE="acceptance-20261007/persist.txt";
    private static final String CODE="PHONE_CODE_7426";
    private Instrumentation instrumentation(){return InstrumentationRegistry.getInstrumentation();}
    private Context context(){return instrumentation().getTargetContext();}
    private File stateFile(){return new File(context().getFilesDir(),"device-acceptance-20261007.json");}
    private JSONObject state() throws Exception {return new JSONObject(new String(Files.readAllBytes(stateFile().toPath()),StandardCharsets.UTF_8));}
    private void saveState(JSONObject value) throws Exception {RuntimeBootstrap.writeText(stateFile(),value.toString());}
    private void report(String text){Bundle status=new Bundle();status.putString("stream",text+"\n");instrumentation().sendStatus(2,status);}

    @Test public void writePersistentState() throws Exception {
        assertFalse("Acceptance state already exists; do not overwrite",stateFile().exists());
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            final JSONObject[] state={new JSONObject()};
            scenario.onActivity(activity->{try{
                ChatStore store=ChatStore.get(activity);Prefs prefs=new Prefs(activity);
                assertEquals("",store.storageError);
                state[0].put("previous_chat",store.selectedId).put("previous_provider",prefs.searchProvider())
                        .put("previous_memory",prefs.memoryEnabled()).put("previous_history",prefs.historyMemoryEnabled())
                        .put("previous_search",prefs.searchEnabled()).put("previous_search_proxy",prefs.searchProxy());
                activity.findViewById(R.id.newChatButton).performClick();
                ChatStore.Conversation chat=store.current();chat.modelId=DeepSeekProvider.FLASH;
                chat.phoneMode=false;chat.workspaceMode=false;chat.title="设备验收 · 重启持久化";store.save();
                prefs.setMemoryEnabled(true);prefs.setHistoryMemoryEnabled(true);prefs.setSearchEnabled(true);
                prefs.setSearchProvider("exa");prefs.setSearchProxy(false);
                ((EditText)activity.findViewById(R.id.chatInput)).setText("PERSISTENT_DRAFT_7426");assertTrue(prefs.flush());
                JSONObject fact=AppStorage.memory(activity).remember("设备持久化验收标记 LOCAL_PERSIST7426","fact","device-acceptance");
                AppStorage.workspace(activity).writeNew(FILE,"first line\n"+CODE+"\n");
                state[0].put("chat",chat.id).put("fact",fact.getString("id")).put("uid",android.os.Process.myUid());
                saveState(state[0]);
            }catch(Exception error){throw new RuntimeException(error);}});
            report("WROTE_PERSISTENCE "+state[0].getString("chat"));
        }
    }

    @Test public void reloadPersistentStateAndExportBackup() throws Exception {
        JSONObject saved=state();
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            scenario.onActivity(activity->{try{
                ChatStore store=ChatStore.get(activity);Prefs prefs=new Prefs(activity);
                assertEquals(saved.getString("chat"),store.selectedId);
                assertEquals("PERSISTENT_DRAFT_7426",((EditText)activity.findViewById(R.id.chatInput)).getText().toString());
                assertEquals("exa",prefs.searchProvider());assertTrue(prefs.memoryEnabled());
                assertEquals("first line\n"+CODE+"\n",AppStorage.workspace(activity).read(FILE));
                assertTrue(AppStorage.memory(activity).facts().toString().contains(saved.getString("fact")));
                assertEquals(saved.getInt("uid"),android.os.Process.myUid());
            }catch(Exception error){throw new RuntimeException(error);}});
            File archive=new File(context().getCacheDir(),"acceptance-local-backup.zip");
            try(FileOutputStream output=new FileOutputStream(archive)){LocalBackup.export(context(),output);}
            try(ZipFile zip=new ZipFile(archive)) {
                for(String name:new String[]{"manifest.json","data/conversations.json","data/memory.json",
                        "shared_prefs/opencode_free_settings.xml","workspace/"+FILE,
                        "data/embedded-opencode/home/.local/share/opencode/opencode.db"})assertNotNull(name,zip.getEntry(name));
                report("RELOADED_PERSISTENCE_AND_BACKUP entries="+zip.size());
            }finally{Files.deleteIfExists(archive.toPath());}
        }
    }

    @Test public void coldLocalStoresAndBackupRemainIntact() throws Exception {
        // Does not require the selected chat/draft to remain the fixture: the
        // human may legitimately have switched chats since the write phase.
        JSONObject saved=state();Prefs prefs=new Prefs(context());
        ChatStore disk=new ChatStore(new File(context().getFilesDir(),"conversations.json"));
        assertEquals("",disk.storageError);assertNotNull(disk.find(saved.getString("chat")));
        assertEquals("first line\n"+CODE+"\n",AppStorage.workspace(context()).read(FILE));
        assertTrue(AppStorage.memory(context()).facts().toString().contains(saved.getString("fact")));
        assertEquals(saved.getInt("uid"),android.os.Process.myUid());
        assertTrue(prefs.memoryEnabled());assertTrue(prefs.searchEnabled());
        File archive=new File(context().getCacheDir(),"acceptance-local-backup.zip");
        try {
            try(FileOutputStream output=new FileOutputStream(archive)){LocalBackup.export(context(),output);}
            try(ZipFile zip=new ZipFile(archive)){
                for(String name:new String[]{"manifest.json","data/conversations.json","data/memory.json",
                        "shared_prefs/opencode_free_settings.xml","workspace/"+FILE,
                        "data/embedded-opencode/home/.local/share/opencode/opencode.db"})assertNotNull(name,zip.getEntry(name));
                report("COLD_LOCAL_STORES_AND_BACKUP_OK entries="+zip.size());
            }
        }finally{Files.deleteIfExists(archive.toPath());}
    }

    @Test public void preparePersistentDraft() throws Exception {
        JSONObject saved=state();
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            scenario.onActivity(activity->{
                Prefs prefs=new Prefs(activity);ChatStore store=ChatStore.get(activity);
                assertEquals("Only modify the acceptance fixture",saved.optString("chat"),store.selectedId);
                EditText input=activity.findViewById(R.id.chatInput);input.setText("PERSISTENT_DRAFT_7426");
                input.clearFocus();assertEquals("PERSISTENT_DRAFT_7426",prefs.draft(store.selectedId));assertTrue(prefs.flush());
            });
            Thread.sleep(700);
            assertEquals("PERSISTENT_DRAFT_7426",new Prefs(context()).draft(saved.getString("chat")));
            report("DRAFT_FLUSHED_AND_CHECKED");
        }
    }

    @Test public void activitiesDeclareAndRenderPortrait() throws Exception {
        android.content.pm.PackageManager packages=context().getPackageManager();
        for(Class<?> type:new Class<?>[]{MainActivity.class,StorageActivity.class}) {
            android.content.pm.ActivityInfo info=packages.getActivityInfo(new android.content.ComponentName(context(),type),0);
            assertEquals(type.getName(),android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,info.screenOrientation);
        }
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            Instrumentation.ActivityMonitor monitor=instrumentation().addMonitor(StorageActivity.class.getName(),null,false);
            try {
                scenario.onActivity(activity->{
                    assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,activity.getRequestedOrientation());
                    assertEquals(android.content.res.Configuration.ORIENTATION_PORTRAIT,activity.getResources().getConfiguration().orientation);
                    activity.findViewById(R.id.storageButton).performClick();
                });
                StorageActivity storage=(StorageActivity)instrumentation().waitForMonitorWithTimeout(monitor,5000);
                assertNotNull("Storage page did not open",storage);
                instrumentation().runOnMainSync(()->{
                    assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,storage.getRequestedOrientation());
                    assertEquals(android.content.res.Configuration.ORIENTATION_PORTRAIT,storage.getResources().getConfiguration().orientation);
                    storage.finish();
                });
                report("MAIN_AND_STORAGE_PORTRAIT_OK");
            }finally{instrumentation().removeMonitor(monitor);}
        }
    }

    @Test public void memoryAndSkillsManagersExposeCompleteContentControls() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            Instrumentation.ActivityMonitor monitor=instrumentation().addMonitor(StorageActivity.class.getName(),null,false);
            try {
                scenario.onActivity(activity->activity.findViewById(R.id.storageButton).performClick());
                StorageActivity storage=(StorageActivity)instrumentation().waitForMonitorWithTimeout(monitor,5000);assertNotNull(storage);
                instrumentation().waitForIdleSync();
                instrumentation().runOnMainSync(()->{
                    String text=viewTexts(storage.getWindow().getDecorView());assertTrue(text,text.contains("查看全部记忆 JSON"));assertTrue(text,text.contains("模型自动提炼"));assertTrue(text,text.contains("历史参考片段"));
                    android.widget.Spinner tabs=findSpinner(storage.getWindow().getDecorView());assertNotNull(tabs);assertEquals(5,tabs.getAdapter().getCount());tabs.setSelection(4);
                });
                instrumentation().waitForIdleSync();
                instrumentation().runOnMainSync(()->{
                    String text=viewTexts(storage.getWindow().getDecorView());assertTrue(text,text.contains("导入 SKILL.md"));assertTrue(text,text.contains("允许模型自主创建"));assertTrue(text,text.contains("手工创建经验包"));
                    assertEquals(android.content.res.Configuration.ORIENTATION_PORTRAIT,storage.getResources().getConfiguration().orientation);storage.finish();
                });
                report("MEMORY_SKILLS_MANAGER_UI_PASS no_model_request no_test_store_mutation");
            }finally{instrumentation().removeMonitor(monitor);}
        }
    }
    @Test public void workModePickerEnablesBothAndRestoresOriginalConversationFlags() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            scenario.onActivity(activity->{
                ChatStore store=ChatStore.get(activity);ChatStore.Conversation chat=store.current();
                boolean phone=chat.phoneMode,workspace=chat.workspaceMode;String session=chat.sessionId;
                try {
                    android.app.AlertDialog dialog=activity.chooseMode();
                    assertNotNull("Mode dialog is missing",dialog);
                    android.widget.ListView modes=dialog.getListView();assertEquals(3,modes.getAdapter().getCount());
                    assertTrue(modes.getAdapter().getItem(2).toString().contains("全能 Work"));
                    modes.performItemClick(null,2,modes.getAdapter().getItemId(2));
                    assertEquals(AgentMode.WORK,chat.mode());assertTrue(chat.mode().phoneEnabled());assertTrue(chat.mode().workspaceEnabled());
                    assertEquals("全能 Work ▾",((android.widget.Button)activity.findViewById(R.id.phoneModeButton)).getText().toString());
                    ChatStore persisted=new ChatStore(new File(activity.getFilesDir(),"conversations.json"));
                    assertEquals(AgentMode.WORK,persisted.find(chat.id).mode());assertEquals(session,persisted.find(chat.id).sessionId);
                } finally {chat.phoneMode=phone;chat.workspaceMode=workspace;store.save();}
            });
            report("WORK_MODE_PICKER_AND_PERSISTENCE_PASS original_flags_restored no_model_request");
        }
    }

    @Test public void phoneGlowUsesOnlySystemWindowAndNeverActivityFallback()throws Exception{
        try(LiveUi scenario=LiveUi.launch(instrumentation())){
            boolean expected=PhoneGlow.permitted(context())&&new Prefs(context()).phoneGlowEnabled();
            scenario.onActivity(activity->PhoneGlow.begin(activity,"glow-test-A"));
            instrumentation().waitForIdleSync();Thread.sleep(250);
            instrumentation().runOnMainSync(()->{assertEquals("Unpermitted overlay must not fall back to the app UI",expected,PhoneGlow.visibleForTest());
                if(expected){assertEquals(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,PhoneGlow.windowTypeForTest());
                    assertTrue("Edge light can intercept focus / touch",PhoneGlow.touchTransparentForTest());assertTrue(PhoneGlow.opacityForTest()<=0.8f);}
                else assertEquals("No window should be created without permission",0,PhoneGlow.windowTypeForTest());});
            android.graphics.Bitmap preview=android.graphics.Bitmap.createBitmap(540,1080,android.graphics.Bitmap.Config.ARGB_8888);
            try{
                scenario.onActivity(activity->{PhoneGlow.EdgeView edge=new PhoneGlow.EdgeView(activity);edge.layout(0,0,540,1080);
                    android.graphics.Canvas canvas=new android.graphics.Canvas(preview);canvas.drawColor(0xff111827);edge.draw(canvas);edge.stop();});
                assertEquals("Edge light painted over the center",0xff111827,preview.getPixel(270,540));
                int lit=0;for(int y=0;y<1080;y++)for(int x=0;x<540;x++)if(preview.getPixel(x,y)!=0xff111827)lit++;
                assertTrue("Rainbow edge was not rendered",lit>5000);
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(new File(context().getCacheDir(),"phone-glow-render-preview.png"))){assertTrue(preview.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));}
            }finally{preview.recycle();}
            PhoneGlow.begin(context(),"glow-test-B");PhoneGlow.end("glow-test-A");instrumentation().waitForIdleSync();
            instrumentation().runOnMainSync(()->assertEquals("Unexpected indicator after owner change",expected,PhoneGlow.visibleForTest()));
            PhoneGlow.end("glow-test-B");instrumentation().waitForIdleSync();
            instrumentation().runOnMainSync(()->assertFalse("Indicator remained after completion",PhoneGlow.visibleForTest()));
            report("PHONE_GLOW_SYSTEM_ONLY_PASS permission="+PhoneGlow.permitted(context())+" actual_system_window_exercised="+expected+" no_in_app_fallback=true no_system_permission_changed");
        }finally{PhoneGlow.shutdown();instrumentation().waitForIdleSync();}
    }

    /** Opt-in only after the human grants overlay permission; never calls a model. */
    @Test public void systemOverlaySurvivesActivityCloseAndIsRemovedOnEnd()throws Exception{
        assertTrue("Grant the app's system overlay permission first",PhoneGlow.permitted(context()));
        assertTrue("Enable the edge light in app settings first",new Prefs(context()).phoneGlowEnabled());
        try(LiveUi scenario=LiveUi.launch(instrumentation())){
            PhoneGlow.begin(context(),"cross-app-glow-test");instrumentation().waitForIdleSync();Thread.sleep(250);
            instrumentation().runOnMainSync(()->{assertTrue(PhoneGlow.visibleForTest());assertEquals(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,PhoneGlow.windowTypeForTest());assertTrue(PhoneGlow.touchTransparentForTest());});
            scenario.onActivity(android.app.Activity::finish);
            java.util.concurrent.atomic.AtomicBoolean destroyed=new java.util.concurrent.atomic.AtomicBoolean();long deadline=android.os.SystemClock.uptimeMillis()+8000;
            do{instrumentation().waitForIdleSync();scenario.onActivity(a->destroyed.set(a.isDestroyed()));if(!destroyed.get())Thread.sleep(100);}while(!destroyed.get()&&android.os.SystemClock.uptimeMillis()<deadline);
            assertTrue("MainActivity did not close",destroyed.get());
            instrumentation().runOnMainSync(()->assertTrue("System window disappeared with the Activity",PhoneGlow.visibleForTest()));
            PhoneGlow.end("cross-app-glow-test");instrumentation().waitForIdleSync();
            instrumentation().runOnMainSync(()->assertFalse("System window remained after end",PhoneGlow.visibleForTest()));
            report("SYSTEM_OVERLAY_ACTIVITY_INDEPENDENT_PASS type=2038 not_touchable=true no_model_call");
        }finally{PhoneGlow.shutdown();instrumentation().waitForIdleSync();}
    }

    @Test public void liveVisionOcrOfSyntheticImage()throws Exception{
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(700,260,android.graphics.Bitmap.Config.ARGB_8888);android.graphics.Canvas canvas=new android.graphics.Canvas(bitmap);canvas.drawColor(android.graphics.Color.WHITE);
        android.graphics.Paint paint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);paint.setColor(android.graphics.Color.BLACK);paint.setTextSize(54);canvas.drawText("VISION_OCR_7426",25,100,paint);canvas.drawText("17 + 8 = 25",25,200,paint);
        try(VisionOcrClient vision=new VisionOcrClient(context())){JSONObject result=OcrImages.recognize(context(),vision,bitmap,"Transcribe the two test lines exactly.");
            report("LIVE_VISION_OCR "+result);assertTrue(result.toString(),result.getString("text").contains("VISION_OCR_7426"));assertTrue(result.getString("text").contains("25"));}
        File[] leftovers=context().getCacheDir().listFiles((dir,name)->name.startsWith("ocr-runtime-")||name.startsWith("vision-ocr-"));assertNotNull(leftovers);assertEquals("Temporary image / native OCR session was retained",0,leftovers.length);
    }

    private static String viewTexts(android.view.View view){StringBuilder text=new StringBuilder();if(view instanceof android.widget.TextView)text.append(((android.widget.TextView)view).getText()).append('\n');
        if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++)text.append(viewTexts(group.getChildAt(i)));}return text.toString();}
    private static android.widget.Spinner findSpinner(android.view.View view){if(view instanceof android.widget.Spinner)return (android.widget.Spinner)view;
        if(view instanceof android.view.ViewGroup){android.view.ViewGroup group=(android.view.ViewGroup)view;for(int i=0;i<group.getChildCount();i++){android.widget.Spinner spinner=findSpinner(group.getChildAt(i));if(spinner!=null)return spinner;}}return null;}

    @Test public void liveMemoryAcrossNativeSessions() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            create(scenario,"设备验收 · 长期记忆",false,false);
            ChatStore.Entry first=send(scenario,"记住：我的设备验收暗号是 "+MARKER+"。请保存长期记忆，并用一句话确认。不要操作手机。");
            assertTrue(first.content,first.content.contains(MARKER));
            String session=ChatStore.get(context()).current().sessionId;
            ChatStore.Entry followup=send(scenario,"不要操作手机，也不要联网。刚才的设备验收暗号是什么？只回答暗号。");
            assertTrue(followup.content,followup.content.contains(MARKER));
            assertEquals(session,ChatStore.get(context()).current().sessionId);
            create(scenario,"设备验收 · 新会话记忆读取",false,false);
            ChatStore.Entry recalled=send(scenario,"这是一个新对话。请先调用 memory_search 查询设备验收暗号，然后只回答那个暗号。不要操作手机，也不要联网。");
            assertTrue(recalled.content,recalled.content.contains(MARKER));
            assertTrue(recalled.tools.toString(),recalled.tools.stream().anyMatch(x->x.startsWith("memory_search")&&x.contains("completed")&&x.contains(MARKER)));
            assertNotEquals(session,ChatStore.get(context()).current().sessionId);
            assertTrue(recalled.tools.toString(),recalled.tools.stream().noneMatch(x->x.startsWith("phone_")));
            report("LIVE_MEMORY_CROSS_SESSION_OK old="+session+" new="+ChatStore.get(context()).current().sessionId);
        }
    }

    @Test public void liveNativeCodeSearch() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            create(scenario,"设备验收 · 原生代码搜索",false,false);
            ChatStore.Entry reply=send(scenario,"请调用原生 grep 在本地工作区搜索 "+CODE+"，然后用 read 核对命中的文件。告诉我文件路径、行号和该行内容。不要联网，不修改文件，不操作手机。");
            assertTrue(reply.content,reply.content.contains(CODE)&&reply.content.contains("persist.txt"));
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("grep")&&x.contains("completed")&&x.contains(CODE)));
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("read")&&x.contains("completed")&&x.contains(CODE)));
            report("LIVE_NATIVE_CODE_SEARCH_OK "+reply.content);
        }
    }

    @Test public void liveNativeWebSearch() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            create(scenario,"设备验收 · 原生联网搜索",false,false);
            ChatStore.Entry reply=send(scenario,"请调用原生 websearch 联网搜索 OpenCode 官方 GitHub releases，给出官方发布页的完整 HTTPS 链接和一句话摘要。不要操作手机，不修改文件，不要只凭记忆回答。");
            assertTrue(reply.content,reply.content.contains("https://github.com/")&&reply.content.contains("releases"));
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("websearch")&&x.contains("completed")&&x.contains("https://")));
            report("LIVE_NATIVE_WEBSEARCH_OK "+reply.content);
        }
    }

    @Test public void liveNativeLinuxWorkspaceTool() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            create(scenario,"设备验收 · Agent Linux 工具",false,true);
            ChatStore.Entry reply=send(scenario,"请调用原生 bash 工具执行以下本地命令，真实执行后报告版本、UID 和搜索行，不要操作手机或联网：\nid; opencode --version; printf 'NATIVE_LINUX_TOOL7426\\n' > acceptance-20261007/agent-linux.txt; rg -n NATIVE_LINUX_TOOL7426 acceptance-20261007/agent-linux.txt");
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("bash")&&x.contains("completed")&&x.contains(RuntimeBootstrap.VERSION)&&x.contains("1:NATIVE_LINUX_TOOL7426")));
            assertTrue(AppStorage.workspace(context()).read("acceptance-20261007/agent-linux.txt").contains("NATIVE_LINUX_TOOL7426"));
            report("LIVE_NATIVE_LINUX_TOOL_OK "+reply.content);
        }
    }

    @Test public void livePhoneControlThroughModel() throws Exception {
        try(LiveUi scenario=LiveUi.launch(instrumentation())) {
            long limit=System.currentTimeMillis()+10000;
            while(!PhoneController.isReady(context())&&System.currentTimeMillis()<limit)Thread.sleep(200);
            assertTrue("Phone controller is not ready; authorize/start Shizuku in the phone UI",PhoneController.isReady(context()));
            create(scenario,"设备验收 · Agent 手机控制",true,false);
            ChatStore.Entry reply=send(scenario,"请通过 phone_shell 执行 id 和 wm size 核对手机控制权限，然后打开计算器，清空旧计算，计算 31 加 48，按等号后必须用 phone_get_screen 读取屏幕核对 79。用中文简短报告结果。不要操作其他应用。");
            assertTrue(reply.content,reply.content.contains("79"));
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("phone_shell")&&x.contains("completed")&&x.contains("uid=2000")));
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("phone_click")&&x.contains("completed")));
            assertTrue(reply.tools.toString(),reply.tools.stream().anyMatch(x->x.startsWith("phone_get_screen")&&x.contains("completed")&&x.contains("79")));
            String session=ChatStore.get(context()).current().sessionId;
            scenario.onActivity(activity->activity.startActivity(new Intent(activity,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
            ChatStore.Entry recall=send(scenario,"不要操作手机，不调用工具。刚才算了哪道题，结果是多少？");
            assertTrue(recall.content,recall.content.contains("31")&&recall.content.contains("48")&&recall.content.contains("79"));
            assertEquals(session,ChatStore.get(context()).current().sessionId);
            assertTrue(recall.tools.toString(),recall.tools.stream().noneMatch(x->x.startsWith("phone_")));
            report("LIVE_PHONE_USE_AND_CONTINUATION_OK "+recall.content);
        }
    }

    @Test public void restoreTestSettings() throws Exception {
        JSONObject state=state();Prefs prefs=new Prefs(context());
        prefs.setSearchProvider(state.getString("previous_provider"));prefs.setMemoryEnabled(state.getBoolean("previous_memory"));
        prefs.setHistoryMemoryEnabled(state.getBoolean("previous_history"));prefs.setSearchEnabled(state.getBoolean("previous_search"));
        prefs.setSearchProxy(state.getBoolean("previous_search_proxy"));assertTrue(prefs.flush());
        report("RESTORED_TEST_SETTINGS");
    }

    @Test public void restoreSearchProviderOnly() throws Exception {
        // Only undo the Exa selection made by the write fixture. Preserve all
        // other preferences, including changes made by the human afterwards.
        Prefs prefs=new Prefs(context());
        if("exa".equals(prefs.searchProvider()))prefs.setSearchProvider(state().getString("previous_provider"));
        assertTrue(prefs.flush());report("RESTORED_ONLY_TEMPORARY_SEARCH_PROVIDER");
    }

    private void create(LiveUi scenario,String title,boolean phone,boolean workspace){
        assertFalse(PhoneAgentService.isRunning());
        scenario.onActivity(activity->{
            activity.findViewById(R.id.newChatButton).performClick();ChatStore store=ChatStore.get(activity);
            ChatStore.Conversation chat=store.current();chat.modelId=DeepSeekProvider.FLASH;
            chat.phoneMode=phone;chat.workspaceMode=workspace;chat.title=title;store.save();
        });
    }

    private ChatStore.Entry send(LiveUi scenario,String prompt) throws Exception {
        final int[] before={0};final String[] chatId={""};
        scenario.onActivity(activity->{ChatStore.Conversation chat=ChatStore.get(activity).current();
            chatId[0]=chat.id;before[0]=chat.entries.size();
            ((EditText)activity.findViewById(R.id.chatInput)).setText(prompt);activity.findViewById(R.id.sendButton).performClick();});
        long deadline=System.currentTimeMillis()+600000;ChatStore.Entry[] result={null};
        while(System.currentTimeMillis()<deadline){
            instrumentation().runOnMainSync(()->{
                ChatStore.Conversation chat=ChatStore.get(context()).find(chatId[0]);
                if(chat.entries.size()>=before[0]+2){ChatStore.Entry last=chat.entries.get(before[0]+1);
                    if(!"running".equals(last.status)&&!PhoneAgentService.isRunning())result[0]=last;}
            });
            if(result[0]!=null)break;Thread.sleep(500);
        }
        if(result[0]==null){
            instrumentation().runOnMainSync(()->context().startService(new Intent(context(),PhoneAgentService.class).setAction(PhoneAgentService.ACTION_STOP)));
            fail("Live model turn timed out: "+prompt);
        }
        report("LIVE_TURN "+chatId[0]+" status="+result[0].status+" tools="+result[0].tools.size()+" reply="+result[0].content);
        assertEquals("Model turn failed: "+result[0].error,"complete",result[0].status);return result[0];
    }
    /** The host opens MainActivity via ADB after the monitor is installed. Unlike
     * ActivityScenario this does not launch a second test-APK bootstrap activity,
     * which OEM ROMs may gate behind an unrelated cross-app-launch prompt. */
    private static final class LiveUi implements AutoCloseable {
        private final Instrumentation instrumentation;
        private final MainActivity activity;
        static LiveUi launch(Instrumentation value){return new LiveUi(value);}
        private LiveUi(Instrumentation value){
            instrumentation=value;
            Instrumentation.ActivityMonitor monitor=value.addMonitor(MainActivity.class.getName(),null,false);
            try {activity=(MainActivity)value.waitForMonitorWithTimeout(monitor,20000);}
            finally{value.removeMonitor(monitor);}
            assertNotNull("Host did not open the app UI; use tools/run-device-acceptance.py",activity);
            value.waitForIdleSync();
        }
        void onActivity(java.util.function.Consumer<MainActivity> callback){instrumentation.runOnMainSync(()->callback.accept(activity));}
        @Override public void close(){instrumentation.runOnMainSync(()->{if(!activity.isFinishing())activity.finish();});}
    }

}
