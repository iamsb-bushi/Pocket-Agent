package io.github.iamsbbushi.pocketagent;

import android.content.*;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

/** Real app UID, isolated stores and native offline runtime. Never calls a model or operates phone UI. */
@RunWith(AndroidJUnit4.class)
public final class LearningFeatureDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    private File root;
    @Before public void prepare() throws Exception {root=new File(context().getCacheDir(),"learning-feature-"+UUID.randomUUID());assertTrue(root.mkdirs());}
    @After public void clean() throws Exception {
        if(root==null || !root.getCanonicalPath().startsWith(context().getCacheDir().getCanonicalPath()+"/learning-feature-"))throw new IOException("Unsafe test cleanup");
        try(java.util.stream.Stream<Path> paths=Files.walk(root.toPath())){paths.sorted(Comparator.reverseOrder()).forEach(path->{try{Files.delete(path);}catch(IOException e){throw new RuntimeException(e);}});}
    }
    private void report(String message){Bundle status=new Bundle();status.putString("stream",message+"\n");InstrumentationRegistry.getInstrumentation().sendStatus(2,status);}
    private void copyAsset(String name,File target) throws Exception {
        RuntimeBootstrap.mkdir(target.getParentFile());
        try(InputStream input=context().getAssets().open(name)){
            Files.copy(input,target.toPath(),StandardCopyOption.REPLACE_EXISTING);
        }
    }
    @Test public void memoryAndSkillPackagesSurviveDiskReloadExportImport() throws Exception {
        File memoryFile=new File(root,"memory.json"),skillsFile=new File(root,"skills.json");MemoryStore memory=new MemoryStore(memoryFile);SkillStore skills=new SkillStore(skillsFile);
        String content="完整记忆全文 · DEVICE_MEMORY_7426";String id=memory.remember(content,"preference","device-sandbox").getString("id");memory.recordHistory("sandbox-chat","原始问答片段","完整保存回复");
        JSONObject snapshot=new MemoryStore(memoryFile).snapshot();assertEquals(content,snapshot.getJSONArray("facts").getJSONObject(0).getString("content"));assertEquals(id,snapshot.getJSONArray("activity").getJSONObject(0).getString("id"));
        skills.install(SkillStore.create("device-skill-check","设备验收的隔离经验包","## Workflow\nDEVICE_SKILL_7426\n按任务权限检查输出。",new JSONObject().put("references/check.md","SUPPORTING_FILE_7426")),0,"manual","device-sandbox","隔离验证",null);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();new SkillStore(skillsFile).exportZip("device-skill-check",bytes);
        JSONObject imported=SkillStore.previewImport(new ByteArrayInputStream(bytes.toByteArray()),"bundle.zip");SkillStore restored=new SkillStore(new File(root,"imported.json"));restored.install(imported,0,"imported","bundle.zip","测试导入",null);
        assertEquals("SUPPORTING_FILE_7426",restored.read("device-skill-check","references/check.md").getString("content"));
        restored.setEnabled("device-skill-check",false);assertEquals(0,new SkillStore(new File(root,"imported.json")).list(true).length());
        memory.forget(id);Files.write(memoryFile.toPath(),"corrupt".getBytes(StandardCharsets.UTF_8));assertEquals(0,new MemoryStore(memoryFile).facts().length());
        report("REAL_DISK_RELOAD_EXPORT_IMPORT_PASS uid="+android.os.Process.myUid());
    }
    @Test public void authenticatedLoopbackToolsPersistAndRespectControlsWithoutPhoneUse() throws Exception {
        String prefsName="learning_device_sandbox_"+UUID.randomUUID();Context base=context();
        Context wrapper=new ContextWrapper(base){
            @Override public Context getApplicationContext(){return this;}
            @Override public SharedPreferences getSharedPreferences(String name,int mode){return base.getSharedPreferences(prefsName,mode);}
        };
        Prefs prefs=new Prefs(wrapper);prefs.setMemoryEnabled(true);prefs.setSkillsEnabled(true);prefs.setAutoMemoryEnabled(true);
        MemoryStore memory=new MemoryStore(new File(root,"memory.json"));SkillStore skills=new SkillStore(new File(root,"skills.json"));
        try(PhoneUseBridgeServer bridge=new PhoneUseBridgeServer(wrapper,"sandbox-token-7426",false,
                "我喜欢简体中文，先给结论；把检查流程保存为 skill 经验包。","sandbox-chat",memory,skills)){
            int port=bridge.start();assertEquals(401,request(port,"wrong","memory_search",new JSONObject()).getInt("http"));
            JSONObject result=request(port,"sandbox-token-7426","memory_remember",new JSONObject().put("content","默认简体中文，先给结论").put("kind","preference")
                    .put("reason","稳定偏好").put("evidence","我喜欢简体中文，先给结论"));assertEquals(200,result.getInt("http"));
            assertTrue(result.getJSONObject("body").getBoolean("saved"));assertEquals(1,new MemoryStore(new File(root,"memory.json")).facts().length());
            assertEquals(400,request(port,"sandbox-token-7426","screen",new JSONObject()).getInt("http"));
            JSONObject args=new JSONObject().put("name","sandbox-check").put("description","用户请求保存的检查流程").put("body","先检查输出，再报告观察到的结果。").put("reason","用户要求保存经验包");
            assertEquals(200,request(port,"sandbox-token-7426","skills_save",args).getInt("http"));
            assertEquals(200,request(port,"sandbox-token-7426","skills_read",new JSONObject().put("name","sandbox-check")).getInt("http"));
            prefs.setMemoryEnabled(false);assertEquals(400,request(port,"sandbox-token-7426","memory_search",new JSONObject()).getInt("http"));
            prefs.setSkillsEnabled(false);assertEquals(400,request(port,"sandbox-token-7426","skills_list",new JSONObject()).getInt("http"));
            report("AUTHENTICATED_LEARNING_BRIDGE_PASS no_model_call no_phone_action");
        }finally{assertTrue(base.deleteSharedPreferences(prefsName));}
    }
    private JSONObject request(int port,String token,String action,JSONObject args) throws Exception {
        // Production uses native Bun sockets, not Android HttpURLConnection's external cleartext policy.
        // Keep the app's HTTPS-only Java policy; exercise the exact loopback HTTP wire protocol instead.
        byte[] payload=new JSONObject().put("action",action).put("args",args).toString().getBytes(StandardCharsets.UTF_8);
        try(Socket client=new Socket()){
            client.connect(new InetSocketAddress("127.0.0.1",port),3000);client.setSoTimeout(5000);
            OutputStream out=client.getOutputStream();out.write(("POST /tool HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nx-phone-use-token: "+token
                    +"\r\nContent-Length: "+payload.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(payload);out.flush();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
            while((n=client.getInputStream().read(buffer))!=-1){if(bytes.size()+n>512000)throw new IOException("Test response too large");bytes.write(buffer,0,n);}
            String response=bytes.toString("UTF-8");int split=response.indexOf("\r\n\r\n");assertTrue(response,split>0);
            int code=Integer.parseInt(response.substring(0,response.indexOf("\r\n")).split(" ")[1]);
            return new JSONObject().put("http",code).put("body",new JSONObject(response.substring(split+4)));
        }
    }
    private RuntimeBootstrap.Paths isolatedPaths() throws Exception {
        File lib=new File(context().getApplicationInfo().nativeLibraryDir),home=new File(root,"home"),project=new File(root,"project"),tmp=new File(root,"tmp");
        RuntimeBootstrap.mkdir(home);RuntimeBootstrap.mkdir(project);RuntimeBootstrap.mkdir(tmp);
        RuntimeBootstrap.mkdir(new File(home,".local/share/opencode"));RuntimeBootstrap.mkdir(new File(home,".local/state"));RuntimeBootstrap.mkdir(new File(home,".cache"));
        File bootstrap=installOfflineBootstrap(),modules=new File(bootstrap,"node_modules");assertTrue(modules.isDirectory());
        for(File config:new File[]{new File(home,".config/opencode"),new File(project,".opencode")}){
            RuntimeBootstrap.mkdir(config);Os.symlink(modules.getAbsolutePath(),new File(config,"node_modules").getAbsolutePath());
            for(String path:new String[]{"package.json","package-lock.json"})Files.copy(new File(bootstrap,path).toPath(),new File(config,path).toPath());
        }
        RuntimeBootstrap.writeText(new File(project,"opencode.jsonc"),"{\"lsp\":false,\"formatter\":false,\"permission\":{\"skill\":{\"*\":\"allow\"}}}");
        return new RuntimeBootstrap.Paths(lib,new File(lib,"libopencode_loader.so"),new File(lib,"libopencode.so"),home,tmp,project);
    }
    private File installOfflineBootstrap() throws Exception {
        // V2 is the executable/runtime version; the bundled Zod/schema helpers
        // intentionally retain the separately pinned V1 bootstrap version.
        File destination=new File(root,"offline-bootstrap-"+RuntimeBootstrap.BOOTSTRAP_VERSION);
        RuntimeBootstrap.mkdir(destination);
        String prefix=destination.getCanonicalPath()+File.separator;long total=0;int count=0;byte[] buffer=new byte[64*1024];
        try(ZipInputStream zip=new ZipInputStream(context().getAssets().open("opencode-bootstrap-"+RuntimeBootstrap.BOOTSTRAP_VERSION+".zip"))){
            ZipEntry entry;
            while((entry=zip.getNextEntry())!=null){
                if(++count>15000)throw new IOException("Offline bootstrap fixture contains too many entries");
                File target=new File(destination,entry.getName());
                if(!target.getCanonicalPath().startsWith(prefix))throw new IOException("Unsafe offline bootstrap fixture path");
                if(entry.isDirectory())RuntimeBootstrap.mkdir(target);
                else{
                    RuntimeBootstrap.mkdir(target.getParentFile());
                    try(OutputStream output=new FileOutputStream(target)){
                        int read;while((read=zip.read(buffer))>=0){total+=read;if(total>128L*1024*1024)throw new IOException("Offline bootstrap fixture is too large");output.write(buffer,0,read);}
                    }
                }
                zip.closeEntry();
            }
        }
        assertTrue("Bundled offline schema helper is incomplete",new File(destination,"node_modules/@opencode-ai/plugin/dist/tool.js").isFile());
        return destination;
    }
    @Test public void realNativeBusStreamsBeforeModelCompletes() throws Exception { runStreamFixture(false); }
    @Test public void originalNativeVisionAttachmentReachesImageProvider() throws Exception { runStreamFixture(true); }

    @Test public void paidProviderConfigurationRejectsOtherModelsOffline() throws Exception {
        RuntimeBootstrap.Paths paths=isolatedPaths();
        DeepSeekProvider.writeGlobalPolicy(paths.home);
        DeepSeekProvider.configureProject(paths.project);
        JSONObject root=new JSONObject(new String(Files.readAllBytes(new File(paths.project,"opencode.jsonc").toPath()),StandardCharsets.UTF_8));
        JSONObject providers=root.getJSONObject("providers"), provider=providers.getJSONObject("deepseek");
        assertEquals(1,providers.length());
        assertEquals("https://api.deepseek.com",provider.getJSONObject("settings").getString("baseURL"));
        assertEquals("high",provider.getJSONObject("body").getJSONObject("safety_check").getString("level"));
        assertEquals(2,provider.getJSONObject("models").length());
        try { DeepSeekProvider.nativeModel("opencode/big-pickle"); fail("Free provider accepted"); }
        catch(IOException expected) { /* Correct: no model call occurs. */ }
        report("PAID_ONLY_CONFIG_OFFLINE_PASS no_model_call=true");
    }

    private void runStreamFixture(boolean image) throws Exception {
        RuntimeBootstrap.Paths paths=isolatedPaths();java.util.concurrent.CountDownLatch partial=new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean early=new java.util.concurrent.atomic.AtomicBoolean(),attached=new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))){server.setSoTimeout(25000);
            java.util.concurrent.Future<?> response=worker.submit(()->{try(Socket client=server.accept()){
                client.setSoTimeout(20000);InputStream in=client.getInputStream();ByteArrayOutputStream head=new ByteArrayOutputStream();int c;
                while(head.size()<64000&&(c=in.read())!=-1){head.write(c);byte[] b=head.toByteArray();int n=b.length;if(n>=4&&b[n-4]==13&&b[n-3]==10&&b[n-2]==13&&b[n-1]==10)break;}
                String headers=head.toString("US-ASCII");java.util.regex.Matcher size=java.util.regex.Pattern.compile("(?im)^Content-Length: *([0-9]+)").matcher(headers);if(!size.find())throw new IOException("Fixture request missing length: "+headers);
                int length=Integer.parseInt(size.group(1));if(length>2*1024*1024)throw new IOException("Fixture body too large");byte[] body=new byte[length];int offset=0,n;while(offset<length&&(n=in.read(body,offset,length-offset))>0)offset+=n;
                String request=new String(body,StandardCharsets.UTF_8);attached.set(request.contains("image_url")||request.contains("input_image"));
                OutputStream out=client.getOutputStream();out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                String first=image?"{\"text\":\"OCR_FIXTURE":"NATIVE_STREAM_FIRST";
                String second=image?"7426\",\"uncertain\":false}":"_END";
                sendFixture(out,first,false);out.flush();early.set(partial.await(12,java.util.concurrent.TimeUnit.SECONDS));
                sendFixture(out,second,false);sendFixture(out,"",true);out.write("data: [DONE]\n\n".getBytes(StandardCharsets.US_ASCII));out.flush();
            }catch(Exception e){throw new RuntimeException(e);}});
            JSONObject capabilities=new JSONObject().put("tools",true)
                    .put("input",new JSONArray().put("text").put("image"))
                    .put("output",new JSONArray().put("text"))
                    .put("reasoning",new JSONObject().put("supported",false)).put("temperature",true);
            JSONObject fixtureModel=new JSONObject().put("name","Local fixture").put("capabilities",capabilities)
                    .put("limit",new JSONObject().put("context",8192).put("output",2048));
            JSONObject fixtureProvider=new JSONObject().put("name","Isolated local fixture")
                    .put("env",new JSONArray().put("FIXTURE_API_KEY"))
                    .put("package","@opencode/ai/providers/openai-compatible")
                    .put("settings",new JSONObject().put("baseURL","http://127.0.0.1:"+server.getLocalPort()+"/v1"))
                    .put("models",new JSONObject().put("stream-test",fixtureModel));
            JSONObject config=new JSONObject().put("$schema","https://opencode.ai/config.json")
                    .put("model","fixture/stream-test").put("providers",new JSONObject().put("fixture",fixtureProvider))
                    .put("permission",new JSONObject().put("*","deny")).put("lsp",false).put("formatter",false);
            RuntimeBootstrap.writeText(new File(paths.project,"opencode.jsonc"),config.toString());
            File opencode=new File(paths.project,".opencode"),tools=new File(opencode,"tools");RuntimeBootstrap.mkdir(tools);
            copyAsset("native-stream-events.mjs",new File(opencode,"native-stream-events.mjs"));
            copyAsset("native-v2-plugin.mjs",new File(opencode,"native-v2-plugin.mjs"));
            copyAsset("phone-policy.mjs",new File(opencode,"phone-policy.mjs"));
            for(String name:new String[]{"phone","memory","skills","vision","android","network"})
                RuntimeBootstrap.writeText(new File(tools,name+".ts"),"export {}\n");
            RuntimeBootstrap.writeText(new File(opencode,"plugins/native-stream.ts"),"export { default } from '../native-v2-plugin.mjs'\n");
            ProcessBuilder builder=RuntimeBootstrap.builder(paths,ModelRegistry.all().get(0).id,"Offline stream fixture","http://127.0.0.1:9");
            int flag=builder.command().indexOf("--model");builder.command().set(flag+1,"fixture/stream-test");builder.environment().put("PHONE_STREAM_TOKEN","fixture-stream");builder.environment().put("FIXTURE_API_KEY","fixture-key");
            if(image){android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(30,30,android.graphics.Bitmap.Config.ARGB_8888);bitmap.eraseColor(android.graphics.Color.WHITE);
                File file=new File(paths.project,"fixture.jpg");try(FileOutputStream out=new FileOutputStream(file)){bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,90,out);}finally{bitmap.recycle();}
                builder.command().add("--file");builder.command().add(file.getAbsolutePath());}
            Process process=RuntimeBootstrap.start(builder);java.util.concurrent.ScheduledExecutorService timer=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();timer.schedule(process::destroyForcibly,45000,java.util.concurrent.TimeUnit.MILLISECONDS);
            NativeEventStream stream=new NativeEventStream("fixture-stream");String answer="";StringBuilder diagnostics=new StringBuilder();
            try{process.getOutputStream().write("Read the fixture image if attached; otherwise reply directly. Do not use tools.".getBytes(StandardCharsets.UTF_8));process.getOutputStream().close();
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(process.getInputStream(),StandardCharsets.UTF_8))){String line;
                    while((line=reader.readLine())!=null){if(diagnostics.length()<12000)diagnostics.append(line).append('\n');try{NativeEventStream.Update update=stream.accept(new JSONObject(line));if(update.snapshot()!=null){answer=update.snapshot();partial.countDown();}}catch(org.json.JSONException ignored){}}
                }
                int exit=process.waitFor();response.get(5,java.util.concurrent.TimeUnit.SECONDS);assertEquals(diagnostics.toString(),0,exit);
                assertTrue("No actual partial native Bus event before upstream completion:\n"+diagnostics,early.get());
                if(image){assertTrue("Attached image did not reach the actual provider request",attached.get());assertEquals("OCR_FIXTURE7426",OcrResult.parse(answer,"fixture",30,30).getString("text"));}
                else assertEquals("NATIVE_STREAM_FIRST_END",answer);
                report("REAL_NATIVE_STREAM_FIXTURE_PASS early_delta=true image_attachment="+image+" no_external_model_call");
            }finally{timer.shutdownNow();process.destroyForcibly();partial.countDown();}
        }finally{worker.shutdownNow();}
    }
    private void sendFixture(OutputStream out,String text,boolean finished)throws Exception{
        JSONObject delta=new JSONObject();if(!finished)delta.put("content",text);
        JSONObject value=new JSONObject().put("id","chatcmpl-fixture").put("object","chat.completion.chunk").put("created",1).put("model","stream-test")
                .put("choices",new JSONArray().put(new JSONObject().put("index",0).put("delta",delta).put("finish_reason",finished?"stop":JSONObject.NULL)));
        out.write(("data: "+value+"\n\n").getBytes(StandardCharsets.UTF_8));
    }
    private JSONObject nativeRun(RuntimeBootstrap.Paths paths,boolean bun,String... args) throws Exception {
        ProcessBuilder builder=RuntimeBootstrap.builder(paths,ModelRegistry.all().get(0).id,"offline acceptance","http://127.0.0.1:9");
        List<String> payload=new ArrayList<>(builder.command().subList(0,4));payload.addAll(Arrays.asList(args));StringBuilder script=new StringBuilder();
        for(String word:payload)script.append("'").append(word.replace("'","'\\''")).append("' ");
        builder.command(new File(paths.libraryDir,"liblinux_exec.so").getAbsolutePath(),"--session","--applet","sh","-c",script.toString());
        String token=UUID.randomUUID().toString().replace("-","");builder.environment().put("OPENCODE_LINUX_SESSION_TOKEN",token);if(bun)builder.environment().put("BUN_BE_BUN","1");
        ShellCommandRunner runner=new ShellCommandRunner(p->{});
        try{return runner.run(builder,30000,256000,"OPENCODE_LINUX_SESSION_"+token+":",pid->{try{Os.kill(-pid,OsConstants.SIGKILL);}catch(Exception ignored){}});}
        finally{runner.cancelAll();}
    }
    @Test public void originalNativeOpenCodeDiscoversSyncedSkillWithoutModelRequest() throws Exception {
        RuntimeBootstrap.Paths paths=isolatedPaths();SkillStore skills=new SkillStore(new File(root,"skills.json"));
        skills.install(SkillStore.create("device-skill-check","原生按需发现验收","DEVICE_SKILL_7426\n只保存可复用操作步骤。",null),0,"manual","test","验证原生发现",null);
        skills.syncNative(new File(paths.project,".opencode/skills"),true);JSONObject result=nativeRun(paths,false,"debug","skill");
        report("NATIVE_SKILL_DISCOVERY exit="+result.optInt("exit_code")+" found="+result.optString("output").contains("DEVICE_SKILL_7426"));assertEquals(result.toString(),0,result.getInt("exit_code"));assertTrue(result.getString("output").contains("device-skill-check"));assertTrue(result.getString("output").contains("DEVICE_SKILL_7426"));
    }
    @Test public void learningToolModulesParseWithBundledNativeBunAndOfflineSdk() throws Exception {
        RuntimeBootstrap.Paths paths=isolatedPaths();File tools=new File(paths.project,".opencode/tools");RuntimeBootstrap.mkdir(tools);
        for(String name:new String[]{"memory-tools.ts","skills-tools.ts","vision-tools.ts","android-tools.ts"})try(InputStream input=context().getAssets().open(name)){Files.copy(input,new File(tools,name).toPath());}
        File script=new File(tools,"check.ts");RuntimeBootstrap.writeText(script,"""
            import * as memory from './memory-tools.ts'
            import * as skills from './skills-tools.ts'
            import * as vision from './vision-tools.ts'
            import * as android from './android-tools.ts'
            if (Object.keys(memory).length !== 3 || Object.keys(skills).length !== 4 || Object.keys(vision).length !== 1 || Object.keys(android).length !== 5) throw new Error('Wrong native tool count')
            for (const module of [memory, skills, vision, android]) for (const [name, value] of Object.entries(module)) {
              if (!value.description || !value.args || typeof value.execute !== 'function') throw new Error('Invalid tool ' + name)
            }
            skills.save.args.supporting_files.parse({'references/test.md': 'text'})
            memory.remember.args.expected_revision.parse(1)
            vision.ocr_image.args.filePath.parse('image.jpg')
            vision.ocr_image.args.focus.parse('Read visible text')
            android.create_project.args.package_name.parse('com.example.demo')
            android.build.args.project.parse('android-projects/demo')
            android.install_dependencies.args.preset.parse('camerax')
            console.log('OFFLINE_NATIVE_TOOL_SDK_PASS memory=3 skills=4 vision=1 android=5')
            """);
        JSONObject result=nativeRun(paths,true,script.getAbsolutePath());report("NATIVE_TOOL_SDK exit="+result.optInt("exit_code")+"\n"+result.optString("output"));
        assertEquals(result.toString(),0,result.getInt("exit_code"));assertTrue(result.getString("output").contains("OFFLINE_NATIVE_TOOL_SDK_PASS"));
    }

    @Test public void nativeWorkGuardCombinesRealLinuxAndAuthenticatedPhoneCapabilities() throws Exception {
        RuntimeBootstrap.Paths paths=isolatedPaths();File policy=new File(paths.project,"phone-policy.mjs");
        try(InputStream input=context().getAssets().open("phone-policy.mjs")){Files.copy(input,policy.toPath());}
        Map<String,String> env=new HashMap<>();AgentMode.WORK.applyEnvironment(env);
        assertEquals("1",env.get("PHONE_USE_ENABLED"));assertEquals("1",env.get("PHONE_WORKSPACE_ENABLED"));
        String token="work-sandbox-"+UUID.randomUUID();
        try(PhoneUseBridgeServer bridge=new PhoneUseBridgeServer(context(),token,AgentMode.WORK.phoneEnabled(),"仅核验能力，不操作手机。","offline-work-test")){
            int port=bridge.start();assertEquals(401,request(port,"wrong","capabilities",new JSONObject()).getInt("http"));
            File script=new File(paths.project,"check-work.ts");
            String header="process.env.PHONE_USE_ENABLED="+JSONObject.quote(env.get("PHONE_USE_ENABLED"))+";\n"
                    +"process.env.PHONE_WORKSPACE_ENABLED="+JSONObject.quote(env.get("PHONE_WORKSPACE_ENABLED"))+";\n"
                    +"process.env.PHONE_WORKSPACE_DIR="+JSONObject.quote(paths.project.getAbsolutePath())+";\n"
                    +"const url="+JSONObject.quote("http://127.0.0.1:"+port+"/tool")+";\n"
                    +"const token="+JSONObject.quote(token)+";\n"
                    +"const launcher="+JSONObject.quote(new File(paths.libraryDir,"liblinux_exec.so").getAbsolutePath())+";\n";
            RuntimeBootstrap.writeText(script,header+"""
                import { PhoneGuard } from './phone-policy.mjs'
                const hook=(await PhoneGuard())['tool.execute.before']
                await hook({tool:'phone_get_capabilities'},{args:{}})
                await hook({tool:'bash'},{args:{workdir:process.cwd()}})
                const response=await fetch(url,{method:'POST',headers:{'content-type':'application/json','x-phone-use-token':token},
                  body:JSON.stringify({action:'capabilities',args:{}})})
                const phone=await response.json()
                if(response.status!==200 || !phone.ok || typeof phone.shizuku_authorized!=='boolean') throw new Error('Phone capabilities bridge failed')
                const linux=Bun.spawnSync([launcher,'--applet','sh','-c','printf WORK_LINUX_MARKER > work-check.txt; rg -n WORK_LINUX_MARKER work-check.txt'],{cwd:process.cwd()})
                if(linux.exitCode!==0 || !new TextDecoder().decode(linux.stdout).includes('1:WORK_LINUX_MARKER')) throw new Error('Real Linux command failed')
                // Prove that the native guard also supports the legacy Workspace-only environment.
                process.env.PHONE_USE_ENABLED='0'
                await hook({tool:'phone_get_capabilities'},{args:{}})
                process.env.PHONE_WORKSPACE_ENABLED='0'
                let rejected=false
                try { await hook({tool:'phone_get_capabilities'},{args:{}}) } catch { rejected=true }
                if(!rejected) throw new Error('Chat mode gained phone tools')
                console.log('UNIFIED_WORK_OFFLINE_PASS real_linux=true authenticated_phone_capabilities=true no_model_or_phone_action')
                """);
            JSONObject result=nativeRun(paths,true,script.getAbsolutePath());
            report("UNIFIED_WORK_NATIVE exit="+result.optInt("exit_code")+"\n"+result.optString("output"));
            assertEquals(result.toString(),0,result.getInt("exit_code"));assertTrue(result.getString("output").contains("UNIFIED_WORK_OFFLINE_PASS"));
        }
        try(PhoneUseBridgeServer bridge=new PhoneUseBridgeServer(context(),token,AgentMode.CHAT.phoneEnabled(),"仅核验聊天隔离。","offline-chat-test")){
            assertEquals(400,request(bridge.start(),token,"capabilities",new JSONObject()).getInt("http"));
        }
    }
}
