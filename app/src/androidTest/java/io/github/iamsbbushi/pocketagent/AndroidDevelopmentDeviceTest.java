package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import static org.junit.Assert.*;

/** Actual phone compilation under app UID, no model request, no phone control task. */
@RunWith(AndroidJUnit4.class)
public final class AndroidDevelopmentDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    @Test public void buildAndVerifyNativeJavaApkEntirelyOnPhone() throws Exception {
        assertFalse("Do not interrupt a user's AI task",PhoneAgentService.isRunning());
        String project="android-projects/local-build-check-"+UUID.randomUUID();
        WorkspaceFiles files=AppStorage.workspace(context());
        JSONObject created=AndroidProject.create(files,project,"com.example.opencodenativecheck","OpenCode 原生构建验收");
        assertTrue(created.getBoolean("created"));
        try(ActivityScenario<MainActivity> foreground=ActivityReady.launch();AndroidDevTools tools=new AndroidDevTools(context())){
            JSONObject result=tools.execute("android_build",new JSONObject().put("project",project));
            Files.write(new File(context().getFilesDir(),"android-dev-device-report.json").toPath(),result.toString(2).getBytes(StandardCharsets.UTF_8));
            assertTrue(result.toString(),result.getBoolean("ok"));
            assertTrue(result.getBoolean("built"));assertTrue(result.getBoolean("signature_v2_verified"));assertTrue(result.getBoolean("manifest_verified"));
            assertFalse(result.getBoolean("remote_build"));assertFalse(result.getBoolean("uses_termux"));assertFalse(result.getBoolean("uses_jdk"));
            File apk=files.resolve(result.getString("apk"));assertTrue(apk.isFile());assertTrue(apk.length()>1000);
            assertEquals(result.getString("sha256"),AndroidNativeBuilder.sha256(apk));
            assertEquals(android.os.Process.myUid(),result.getInt("uid"));
            for(String stage:new String[]{"aapt2_compile","aapt2_link","java_compile","d8","package","zipalign","sign"})assertTrue(stage,result.getJSONObject("timing_ms").has(stage));
        }
    }
    @Test public void invalidJavaFailsWithoutClaimingAnApk() throws Exception {
        String project="android-projects/invalid-build-check-"+UUID.randomUUID();
        WorkspaceFiles files=AppStorage.workspace(context());AndroidProject.create(files,project,"com.example.invalidbuildcheck","失败诊断验收");
        Files.write(files.resolve(project+"/app/src/main/java/com/example/invalidbuildcheck/MainActivity.java").toPath(),"package com.example.invalidbuildcheck; public class MainActivity { BAD SYNTAX }".getBytes(StandardCharsets.UTF_8));
        try(ActivityScenario<MainActivity> foreground=ActivityReady.launch();AndroidDevTools tools=new AndroidDevTools(context())){
            JSONObject result=tools.execute("android_build",new JSONObject().put("project",project));
            assertFalse(result.toString(),result.getBoolean("ok"));assertFalse(result.getBoolean("built"));assertFalse(result.has("apk"));
            assertEquals("java_compile",result.getString("stage"));assertFalse(result.optString("log").isEmpty());
        }
    }
    @Test public void loopbackToolsRequireAuthenticationWorkAndWorkspace() throws Exception {
        String token="android-development-isolated-test";
        String project="android-projects/bridge-check-"+UUID.randomUUID();
        JSONObject args=new JSONObject().put("project",project).put("package_name","com.example.bridgecheck").put("app_name","开发工具协议验收");
        java.util.concurrent.atomic.AtomicInteger glow=new java.util.concurrent.atomic.AtomicInteger();
        try(PhoneUseBridgeServer chat=new PhoneUseBridgeServer(context(),token,false,false,"","")){
            chat.setPhoneActivityListener(active->{if(active)glow.incrementAndGet();});int port=chat.start();
            assertEquals(401,request(port,"wrong","android_status",new JSONObject()).getInt("http"));
            assertEquals(200,request(port,token,"android_status",new JSONObject()).getInt("http"));
            assertEquals(400,request(port,token,"android_create_project",args).getInt("http"));
            assertEquals(400,request(port,token,"android_build",new JSONObject().put("project",project)).getInt("http"));
            assertEquals(400,request(port,token,"android_install_dependencies",new JSONObject().put("project",project).put("preset","camerax")).getInt("http"));
        }
        try(PhoneUseBridgeServer work=new PhoneUseBridgeServer(context(),token,false,true,"","")){
            work.setPhoneActivityListener(active->{if(active)glow.incrementAndGet();});int port=work.start();
            assertEquals(200,request(port,token,"android_create_project",args).getInt("http"));
            assertEquals(200,request(port,token,"android_inspect_project",new JSONObject().put("project",project)).getInt("http"));
            assertEquals(400,request(port,token,"android_create_project",args).getInt("http"));
            assertEquals(400,request(port,token,"android_inspect_project",new JSONObject().put("project","../outside")).getInt("http"));
            assertEquals(400,request(port,token,"android_unknown",new JSONObject()).getInt("http"));
            assertEquals(400,request(port,token,"android_install_dependencies",new JSONObject().put("project",project).put("preset","unknown")).getInt("http"));
        }
        assertEquals("Development tools must not activate phone-control glow",0,glow.get());
    }
    private JSONObject request(int port,String token,String action,JSONObject args) throws Exception {
        byte[] payload=new JSONObject().put("action",action).put("args",args).toString().getBytes(StandardCharsets.UTF_8);
        try(java.net.Socket socket=new java.net.Socket()){
            socket.connect(new java.net.InetSocketAddress("127.0.0.1",port),3000);socket.setSoTimeout(5000);
            java.io.OutputStream out=socket.getOutputStream();
            out.write(("POST /tool HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nx-phone-use-token: "+token+"\r\nContent-Length: "+payload.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(payload);out.flush();
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
            while((n=socket.getInputStream().read(buffer))!=-1){if(bytes.size()+n>512000)throw new java.io.IOException("Response too large");bytes.write(buffer,0,n);}
            String response=bytes.toString("UTF-8");int split=response.indexOf("\r\n\r\n");assertTrue(split>0);
            return new JSONObject().put("http",Integer.parseInt(response.substring(0,response.indexOf("\r\n")).split(" ")[1])).put("body",new JSONObject(response.substring(split+4)));
        }
    }
}
