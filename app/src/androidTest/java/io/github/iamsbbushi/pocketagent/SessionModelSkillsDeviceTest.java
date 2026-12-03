package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.junit.Assert.*;

/** Explicit device acceptance only. No model inference, OCR or phone-control Agent. */
@RunWith(AndroidJUnit4.class)
public final class SessionModelSkillsDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    private void report(String value){Bundle status=new Bundle();status.putString("stream",value+"\n");InstrumentationRegistry.getInstrumentation().sendStatus(2,status);}

    @Test public void onlyDeepSeekPaidModelsAreAvailableOffline() throws Exception {
        assertEquals(2,ModelRegistry.all().size());
        assertNotNull(ModelRegistry.find(DeepSeekProvider.FLASH));
        assertNotNull(ModelRegistry.find(DeepSeekProvider.PRO));
        assertNull(ModelRegistry.find("opencode/big-pickle"));
        assertEquals(1,ModelRegistry.visionModels().size());
        report("PAID_MODEL_ALLOWLIST_PASS model_calls=0");
    }

    @Test public void historyLongPressAndDeleteConfirmationRemoveOnlyFixture() throws Exception {
        assertFalse(PhoneAgentService.isRunning());
        ChatStore store=ChatStore.get(context());Prefs prefs=new Prefs(context());
        String previous=store.current().id;
        List<String> original=new ArrayList<>();for(ChatStore.Conversation chat:store.conversations)original.add(chat.id);
        final String[] fixture={null};
        String title="DELETE_UI_"+UUID.randomUUID().toString().substring(0,8);
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            scenario.onActivity(activity->{
                activity.findViewById(R.id.newChatButton).performClick();
                ChatStore.Conversation chat=store.current();fixture[0]=chat.id;chat.rename(title);store.save();
                ((android.widget.EditText)activity.findViewById(R.id.chatInput)).setText("DELETE_DRAFT_FIXTURE");
                activity.findViewById(R.id.historyButton).performClick();
            });
            assertTrue("History long press failed",actOnText(title,AccessibilityNodeInfo.ACTION_LONG_CLICK,true));
            assertTrue("Delete menu was not shown",actOnText("删除会话",AccessibilityNodeInfo.ACTION_CLICK,false));
            assertTrue("Delete confirmation was not shown",actOnText("删除",AccessibilityNodeInfo.ACTION_CLICK,false));
            long deadline=SystemClock.uptimeMillis()+10000;
            while((store.find(fixture[0])!=null||!prefs.draft(fixture[0]).isEmpty())&&SystemClock.uptimeMillis()<deadline)Thread.sleep(50);
            // Deletion is a worker transaction followed by a main-thread UI update.
            // Do not finish the Activity just because the first committed store changed.
            boolean[] updated={false};
            do{scenario.onActivity(activity->updated[0]=!title.contentEquals(((android.widget.TextView)activity.findViewById(R.id.conversationTitle)).getText()));
                if(!updated[0])Thread.sleep(50);
            }while(!updated[0]&&SystemClock.uptimeMillis()<deadline);
            assertTrue("Deletion UI completion was not delivered",updated[0]);
            assertNull(store.find(fixture[0]));assertEquals("",prefs.draft(fixture[0]));
            ChatStore cold=new ChatStore(new File(context().getFilesDir(),"conversations.json"));
            assertNull(cold.find(fixture[0]));assertEquals(original.size(),cold.conversations.size());
            for(String id:original)assertNotNull("Existing user conversation lost",cold.find(id));
            report("DELETE_UI_COLD_PASS kept_original_conversations="+original.size()+" model_calls=0");
        } finally {
            if(fixture[0]!=null&&store.find(fixture[0])!=null)store.delete(fixture[0]);
            if(fixture[0]!=null)prefs.clearConversationState(fixture[0]);
            if(store.find(previous)!=null)store.select(previous);
        }
    }

    private boolean actOnText(String text,int action,boolean partial) throws Exception {
        long deadline=SystemClock.uptimeMillis()+6000;
        do {
            AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
            if(root!=null){
                for(AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(text)){
                    CharSequence label=node.getText();
                    if(label==null||!(partial?label.toString().contains(text):label.toString().equals(text)))continue;
                    AccessibilityNodeInfo target=node;
                    for(int depth=0;target!=null&&depth<4;depth++,target=target.getParent())
                        if(target.performAction(action))return true;
                }
            }
            Thread.sleep(80);
        }while(SystemClock.uptimeMillis()<deadline);
        return false;
    }

    @Test public void bundledSkillsImportAndSyncWithoutChangingUserSkills() throws Exception {
        File root=new File(context().getCacheDir(),"skills-bundled-"+UUID.randomUUID());assertTrue(root.mkdir());
        File userFile=new File(context().getFilesDir(),"skills.json");
        byte[] before=userFile.exists()?Files.readAllBytes(userFile.toPath()):null;
        try{
            SkillStore store=new SkillStore(new File(root,"skills.json"));
            for(String name:new String[]{"model-redteam","android-reverse-analysis"}){
                try(InputStream input=context().getAssets().open("builtin-skills/"+name+"/SKILL.md")){
                    JSONObject candidate=SkillStore.previewImport(input,"SKILL.md");
                    store.install(candidate,0,"builtin","device-test","isolated fixture",null);
                }
            }
            File nativeRoot=new File(root,".opencode/skills");assertEquals(2,store.syncNative(nativeRoot,true).length());
            for(String name:new String[]{"model-redteam","android-reverse-analysis"})
                assertEquals(store.get(name).getString("markdown"),new String(Files.readAllBytes(new File(nativeRoot,name+"/SKILL.md").toPath()),StandardCharsets.UTF_8));
            // Use the real bundled CLI, isolated HOME/config/data/cache and no run/model command.
            // This checks native discovery, rather than treating a copied file as loaded.
            String isolated="'"+new File(root,"home").getAbsolutePath()+"'";
            try(LinuxEnvironment linux=new LinuxEnvironment(context())){
                JSONObject result=linux.execute("cd '"+root.getAbsolutePath()+"' && HOME="+isolated
                        +" XDG_CONFIG_HOME="+isolated+"/.config XDG_DATA_HOME="+isolated+"/.local/share"
                        +" XDG_CACHE_HOME="+isolated+"/.cache OPENCODE_CONFIG_DIR="+isolated+"/.config/opencode '"
                        +new File(context().getApplicationInfo().nativeLibraryDir,"libopencode_loader.so").getAbsolutePath()
                        +"' --library-path '"+context().getApplicationInfo().nativeLibraryDir+"' '"
                        +new File(context().getApplicationInfo().nativeLibraryDir,"libopencode.so").getAbsolutePath()+"' debug skill",20000,64000);
                assertTrue(result.toString(),result.getBoolean("ok"));
                JSONArray discovered=new JSONArray(result.getString("output"));
                JSONObject redteam=null;
                for(int i=0;i<discovered.length();i++){
                    JSONObject skill=discovered.getJSONObject(i);
                    if("model-redteam".equals(skill.optString("name")))redteam=skill;
                }
                assertNotNull("Bundled CLI did not discover model-redteam",redteam);
                assertTrue(redteam.getString("content").contains("工作流程"));
                // Android exposes /data/user/0 and /data/data aliases; compare actual files.
                assertEquals(new File(nativeRoot,"model-redteam/SKILL.md").getCanonicalPath(),
                        new File(redteam.getString("location")).getCanonicalPath());
                report("BUNDLED_SKILLS_NATIVE_DISCOVERY_PASS native_ms="+result.optLong("duration_ms")+" model_calls=0");
            }
            SkillStore cold=new SkillStore(new File(root,"skills.json"));
            assertEquals(2,cold.list(false).length());
            cold.setEnabled("model-redteam",false);
            assertEquals(1,cold.syncNative(nativeRoot,true).length());
            assertFalse(new File(nativeRoot,"model-redteam/SKILL.md").exists());
            assertTrue(new File(nativeRoot,"android-reverse-analysis/SKILL.md").isFile());
            if(before==null)assertFalse(userFile.exists());
            else assertArrayEquals(before,Files.readAllBytes(userFile.toPath()));
            report("BUNDLED_SKILLS_IMPORT_SYNC_PASS packages=2 isolated_store=true cold_reload=true disable=true user_skills_unchanged=true model_calls=0");
        }finally{
            try(java.util.stream.Stream<java.nio.file.Path> paths=Files.walk(root.toPath())){
                for(java.nio.file.Path path:paths.sorted(java.util.Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
    }

    @Test public void nativeSessionDeleteRemovesOfflineCreatedFixture() throws Exception {
        assertFalse(PhoneAgentService.isRunning());
        RuntimeBootstrap.Paths paths=RuntimeBootstrap.prepare(context(),"phone-project");
        int port;try(ServerSocket socket=new ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"))){port=socket.getLocalPort();}
        ProcessBuilder builder=RuntimeBootstrap.builder(paths,DeepSeekProvider.FLASH,null,"");
        builder.command().clear();builder.command().addAll(List.of(paths.loader.getAbsolutePath(),"--library-path",paths.libraryDir.getAbsolutePath(),
                paths.binary.getAbsolutePath(),"serve","--hostname","127.0.0.1","--port",String.valueOf(port)));
        for(String key:List.of("HTTP_PROXY","HTTPS_PROXY","http_proxy","https_proxy","ALL_PROXY","all_proxy","OPENCODE_PASSWORD","OPENCODE_SERVER_PASSWORD","OPENCODE_SERVER_USERNAME"))builder.environment().remove(key);
        StringBuilder serverLog=new StringBuilder();
        Process server=null;
        String session="";
        try{
            server=startFixtureServer(builder,serverLog);
            long deadline=SystemClock.uptimeMillis()+20000;boolean ready=false;String version="";
            do{try{version=new JSONObject(request(port,"GET","/api/info",null)).optString("version");ready=RuntimeBootstrap.VERSION.equals(version);}
                catch(Exception unavailable){Thread.sleep(100);}}while(!ready&&SystemClock.uptimeMillis()<deadline);
            assertTrue("Offline native V2 server did not start (version="+version+"): "+serverLog,ready);
            session=new JSONObject(request(port,"POST","/api/session",new JSONObject().put("title","OFFLINE_DELETE_280_"+UUID.randomUUID()).toString())).getJSONObject("data").getString("id");
            assertTrue(session.matches("ses_[A-Za-z0-9]{8,80}"));
            assertEquals(session,new JSONObject(request(port,"GET","/api/session/"+session,null)).getJSONObject("data").getString("id"));
            server.destroyForcibly();server.waitFor();server=null;

            // Verify the product delete command through the V2 server API, not V1-only
            // `opencode session list --format json --max-count ...` CLI flags.
            NativeSessionDelete.delete(context(),session);
            server=startFixtureServer(builder,serverLog);
            deadline=SystemClock.uptimeMillis()+20000;ready=false;
            do{try{ready=RuntimeBootstrap.VERSION.equals(new JSONObject(request(port,"GET","/api/info",null)).optString("version"));}
                catch(Exception unavailable){Thread.sleep(100);}}while(!ready&&SystemClock.uptimeMillis()<deadline);
            assertTrue("Offline native V2 server did not restart: "+serverLog,ready);
            request(port,"GET","/api/session/"+session,null,404);
            server.destroyForcibly();server.waitFor();server=null;
            NativeSessionDelete.delete(context(),session);
            report("NATIVE_SESSION_DELETE_V2_OFFLINE_PASS no_model_call=true only_fixture_deleted=true repeated_delete=true");
            session="";
        }finally{
            if(server!=null&&server.isAlive()){server.destroyForcibly();server.waitFor();}
            if(!session.isEmpty())try{NativeSessionDelete.delete(context(),session);}catch(Exception ignored){}
        }
    }

    private Process startFixtureServer(ProcessBuilder builder,StringBuilder serverLog) throws Exception {
        Process server=builder.start();server.getOutputStream().close();
        Thread drain=new Thread(()->{try(java.io.BufferedReader input=new java.io.BufferedReader(new java.io.InputStreamReader(server.getInputStream(),StandardCharsets.UTF_8))){
            String line;while((line=input.readLine())!=null){synchronized(serverLog){if(serverLog.length()<8192)serverLog.append(line).append('\n');}}
        }catch(Exception ignored){}});drain.setDaemon(true);drain.start();
        return server;
    }

    private String request(int port,String method,String route,String body) throws Exception {return request(port,method,route,body,200);}

    private String request(int port,String method,String route,String body,int expectedStatus) throws Exception {
        // A loopback-only raw socket does not require relaxing the app's global
        // Android cleartext policy just to create this offline native fixture.
        try(java.net.Socket socket=new java.net.Socket()){
            socket.connect(new java.net.InetSocketAddress("127.0.0.1",port),700);socket.setSoTimeout(5000);
            byte[] payload=body==null?new byte[0]:body.getBytes(StandardCharsets.UTF_8);
            String header=method+" "+route+" HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: "+payload.length+"\r\n\r\n";
            socket.getOutputStream().write(header.getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().write(payload);socket.getOutputStream().flush();
            java.io.ByteArrayOutputStream received=new java.io.ByteArrayOutputStream();byte[] chunk=new byte[4096];int n;
            while((n=socket.getInputStream().read(chunk))!=-1){if(received.size()+n>128*1024)throw new java.io.IOException("Fixture response too large");received.write(chunk,0,n);}
            String response=received.toString(StandardCharsets.UTF_8);int split=response.indexOf("\r\n\r\n");
            if(split<0||!response.startsWith("HTTP/1.1 "+expectedStatus))throw new java.io.IOException("Local fixture API: "+response.substring(0,Math.min(200,response.length())));
            String value=response.substring(split+4);
            if(response.substring(0,split).toLowerCase(java.util.Locale.ROOT).contains("transfer-encoding: chunked")){
                StringBuilder decoded=new StringBuilder();int cursor=0;
                while(true){int end=value.indexOf("\r\n",cursor);int size=Integer.parseInt(value.substring(cursor,end).split(";",2)[0],16);if(size==0)break;cursor=end+2;decoded.append(value,cursor,cursor+size);cursor+=size+2;}value=decoded.toString();
            }
            return value;
        }
    }
}
