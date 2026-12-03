package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

/** Uses production offline packs/compiler, not host-built substitutes or fake AARs. */
@RunWith(AndroidJUnit4.class)
public final class AndroidLibrariesDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    private InputStream fixture(String name) throws Exception {return InstrumentationRegistry.getInstrumentation().getContext().getAssets().open("android-lib-probe/"+name);}
    private void write(WorkspaceFiles files,String path,String text) throws Exception {
        File file=files.resolve(path);file.getParentFile().mkdirs();Files.write(file.toPath(),text.getBytes(StandardCharsets.UTF_8));
    }
    @Test public void buildRealCameraXAndTensorFlowLiteApkOnPhone() throws Exception {
        assertFalse("Do not interrupt a user's AI task",PhoneAgentService.isRunning());
        String project="android-projects/aar-jni-check-"+UUID.randomUUID();WorkspaceFiles files=AppStorage.workspace(context());
        AndroidProject.create(files,project,"com.example.opencodelibcheck","OpenCode 依赖验收");
        JSONObject installs=new JSONObject();
        try(ActivityScenario<MainActivity> foreground=ActivityReady.launch();AndroidDevTools tools=new AndroidDevTools(context())) {
            for(String preset:new String[]{"camerax","tensorflow-lite"}){
                JSONObject result=tools.execute("android_install_dependencies",new JSONObject().put("project",project).put("preset",preset));
                assertTrue(result.toString(),result.getBoolean("ok"));assertTrue(result.getBoolean("offline"));assertEquals(0,result.getInt("network_requests"));installs.put(preset,result);
                assertEquals(0,tools.execute("android_install_dependencies",new JSONObject().put("project",project).put("preset",preset)).getInt("installed"));
            }
            // Also exercise raw jniLibs input with an actual ARM64 CameraX library, deduplicated by SHA.
            for(String path:AndroidProject.files(files,project+"/app/libs",".aar"))if(path.contains("camera-core-")){
                try(ZipFile aar=new ZipFile(files.resolve(path));InputStream input=aar.getInputStream(aar.getEntry("jni/arm64-v8a/libimage_processing_util_jni.so"))){files.importFile(project+"/app/src/main/jniLibs/arm64-v8a/libimage_processing_util_jni.so",input);}
            }
            String manifest="<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" xmlns:tools=\"http://schemas.android.com/tools\" package=\"com.example.opencodelibcheck\">"
                    +"<uses-permission android:name=\"android.permission.CAMERA\" tools:node=\"remove\"/><uses-permission android:name=\"android.permission.INTERNET\" tools:node=\"remove\"/>"
                    +"<application android:label=\"OpenCode 依赖验收\" android:debuggable=\"true\" android:extractNativeLibs=\"true\" android:theme=\"@android:style/Theme.Material.Light.NoActionBar\">"
                    +"<activity android:name=\".MainActivity\" android:exported=\"true\" android:screenOrientation=\"portrait\"><intent-filter><action android:name=\"android.intent.action.MAIN\"/><category android:name=\"android.intent.category.LAUNCHER\"/></intent-filter></activity></application></manifest>";
            write(files,project+"/app/src/main/AndroidManifest.xml",manifest);
            try(InputStream input=fixture("MainActivity.java")){write(files,project+"/app/src/main/java/com/example/opencodelibcheck/MainActivity.java",new String(input.readAllBytes(),StandardCharsets.UTF_8));}
            File model=files.resolve(project+"/app/src/main/assets/probe-add.tflite");model.getParentFile().mkdirs();
            try(OutputStream out=Files.newOutputStream(model.toPath());InputStream in=fixture("add.tflite")){
                long size=in.transferTo(out);byte[] zeros=new byte[65536];while(size<17L*1024*1024){int n=(int)Math.min(zeros.length,17L*1024*1024-size);out.write(zeros,0,n);size+=n;}
            }
            JSONObject result=tools.execute("android_build",new JSONObject().put("project",project));
            // Always persist the real diagnostic, including failure stages.
            Files.write(new File(context().getFilesDir(),"android-libraries-device-report.json").toPath(),new JSONObject().put("build",result).put("installs",installs).toString(2).getBytes(StandardCharsets.UTF_8));
            assertTrue(result.toString(),result.getBoolean("ok"));assertTrue(result.getBoolean("built"));assertTrue(result.getBoolean("signature_v2_verified"));
            assertEquals("Google 31.2.2",result.getString("manifest_merger"));assertTrue(result.getInt("aar_count")>=20);
            assertEquals(2,result.getJSONArray("jni_libraries").length());assertTrue(result.getLong("apk_bytes")>16L*1024*1024);
            assertEquals(1,result.getJSONArray("abis").length());assertEquals("arm64-v8a",result.getJSONArray("abis").getString(0));
            assertFalse(result.getBoolean("remote_build"));assertFalse(result.getBoolean("uses_termux"));
            try(ZipFile apk=new ZipFile(files.resolve(result.getString("apk")))){
                for(String name:new String[]{"lib/arm64-v8a/libtensorflowlite_jni.so","lib/arm64-v8a/libimage_processing_util_jni.so","assets/probe-add.tflite"}){
                    ZipEntry entry=apk.getEntry(name);assertNotNull(name,entry);assertEquals(name,ZipEntry.STORED,entry.getMethod());
                }
                assertEquals(17L*1024*1024,apk.getEntry("assets/probe-add.tflite").getSize());
                assertNotNull(apk.getEntry("classes.dex"));assertNotNull(apk.getEntry("resources.arsc"));
                for(Enumeration<? extends ZipEntry> e=apk.entries();e.hasMoreElements();){String name=e.nextElement().getName();assertFalse(name,name.startsWith("lib/x86")||name.startsWith("lib/armeabi"));}
            }
        }
    }
    @Test public void dependencyPackConflictNeverOverwritesUserFile() throws Exception {
        WorkspaceFiles files=AppStorage.workspace(context());String project="android-projects/pack-conflict-check-"+UUID.randomUUID();AndroidProject.create(files,project,"com.example.packconflict","冲突验收");
        JSONObject pack=AndroidDependencyPacks.catalog(context()).getJSONObject("presets").getJSONObject("tensorflow-lite");
        String path=project+"/app/libs/"+pack.getJSONArray("artifacts").getJSONObject(0).getString("file");write(files,path,"user file must survive");
        try{AndroidDependencyPacks.install(context(),files,project,"tensorflow-lite");fail("Must reject a conflicting local dependency");}
        catch(IOException expected){assertTrue(expected.toString(),expected.getMessage().contains("不覆盖"));}
        assertEquals("user file must survive",files.read(path));assertEquals(1,AndroidProject.files(files,project+"/app/libs","").size());
        try{AndroidDependencyPacks.install(context(),files,project,"unknown");fail();}catch(IOException expected){}
    }
}
