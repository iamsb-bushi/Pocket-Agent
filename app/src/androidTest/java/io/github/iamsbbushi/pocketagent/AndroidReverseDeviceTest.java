package io.github.iamsbbushi.pocketagent;
import android.content.Context;
import android.os.Bundle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipFile;
import static org.junit.Assert.*;

/** Only an independently generated fixture. No model, control agent or target APK install. */
@RunWith(AndroidJUnit4.class)
public final class AndroidReverseDeviceTest {
 private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
 private void report(String value){Bundle b=new Bundle();b.putString("stream",value+"\n");InstrumentationRegistry.getInstrumentation().sendStatus(2,b);}
 private JSONObject execute(AndroidDevTools tools,String action,String input,String output,JSONObject results) throws Exception {
  JSONObject result=tools.execute(action,new JSONObject().put("input",input).put("output",output));
  results.put(action,result);Files.write(new File(context().getFilesDir(),"android-reverse-device-report.json").toPath(),results.toString(2).getBytes(StandardCharsets.UTF_8));
  assertTrue(result.toString(),result.optBoolean("ok"));assertNotEquals(android.os.Process.myPid(),result.getInt("worker_pid"));
  report(action+" PASS "+result.optLong("duration_ms")+" ms");return result;
 }
 @Test public void jadxSecureXmlStillRejectsDoctype() throws Exception {
  jadx.api.security.impl.JadxSecurity security=new jadx.api.security.impl.JadxSecurity(jadx.api.security.JadxSecurityFlag.all());
  byte[] xml="<!DOCTYPE x [<!ENTITY e SYSTEM 'file:///nonexistent-reverse-fixture'>]><x>&e;</x>".getBytes(StandardCharsets.UTF_8);
  assertThrows(RuntimeException.class,()->security.parseXml(new java.io.ByteArrayInputStream(xml)));report("REVERSE_JADX_SECURE_XML_PASS");
 }
 @Test public void nativeBunSdkToBridgeToRealSmali() throws Exception {
  assertFalse(PhoneAgentService.isRunning());
  RuntimeBootstrap.Paths paths=RuntimeBootstrap.prepare(context(),"reverse-module-check-"+UUID.randomUUID());
  File tools=new File(paths.project,".opencode/tools");RuntimeBootstrap.mkdir(tools);
  try(java.io.InputStream input=context().getAssets().open("android-tools.ts")){Files.copy(input,new File(tools,"android.ts").toPath());}
  String fixture="reverse-native-probe-"+UUID.randomUUID();WorkspaceFiles workspace=AppStorage.workspace(context());
  workspace.writeNew(fixture+"/smali/Hello.smali",".class public Lprobe/Hello;\n.super Ljava/lang/Object;\n.method public static answer()I\n.registers 1\nconst/16 v0, 0x2a\nreturn v0\n.end method\n");
  File script=new File(tools,"check.ts");RuntimeBootstrap.writeText(script,"""
   import * as android from './android.ts'
   for(const name of ['reverse_status','jadx','baksmali','smali','apktool_decode','apktool_build'])
     if(typeof android[name]?.execute !== 'function') throw new Error('Missing real tool '+name)
   const status=JSON.parse(await android.reverse_status.execute({}))
   if(!status.local || !status.apktool || !status.jadx) throw new Error('Bad engine status')
   const result=JSON.parse(await android.smali.execute({input:process.env.PROBE_INPUT,output:process.env.PROBE_OUTPUT}))
   if(!result.ok || result.bytes < 112) throw new Error('Smali failed')
   console.log('REVERSE_NATIVE_SDK_BRIDGE_PASS')
   """);
  java.util.concurrent.atomic.AtomicInteger glow=new java.util.concurrent.atomic.AtomicInteger();
  String token=UUID.randomUUID().toString();
  try(ActivityScenario<MainActivity> foreground=ActivityReady.launch();PhoneUseBridgeServer bridge=new PhoneUseBridgeServer(context(),token,false,true,"","")){
   bridge.setPhoneActivityListener(active->{if(active)glow.incrementAndGet();});int port=bridge.start();
   ProcessBuilder builder=new ProcessBuilder(paths.loader.getAbsolutePath(),"--library-path",paths.libraryDir.getAbsolutePath(),paths.binary.getAbsolutePath(),script.getAbsolutePath()).directory(paths.project);
   builder.environment().put("BUN_BE_BUN","1");builder.environment().put("HOME",paths.home.getAbsolutePath());builder.environment().put("TMPDIR",paths.tmp.getAbsolutePath());
   builder.environment().put("PHONE_USE_URL","http://127.0.0.1:"+port+"/tool");builder.environment().put("PHONE_USE_TOKEN",token);
   builder.environment().put("PROBE_INPUT",fixture+"/smali");builder.environment().put("PROBE_OUTPUT",fixture+"/classes.dex");
   JSONObject result=new ShellCommandRunner(process->process.destroy()).run(builder,60000,64000);
   assertTrue(result.toString(),result.optBoolean("ok"));assertTrue(result.toString(),result.optString("output").contains("REVERSE_NATIVE_SDK_BRIDGE_PASS"));
   assertTrue(workspace.resolve(fixture+"/classes.dex").isFile());assertEquals(0,glow.get());report("REVERSE_NATIVE_SDK_BRIDGE_PASS model_calls=0 phone_glow=0");
  }
 }
 @Test public void actualFiveEnginesRoundTripOnPhone() throws Exception {
  assertFalse("Do not interrupt a user task",PhoneAgentService.isRunning());
  WorkspaceFiles files=AppStorage.workspace(context());String root="reverse-check-"+UUID.randomUUID();JSONObject results=new JSONObject().put("fixture",root);
  try(ActivityScenario<MainActivity> foreground=ActivityReady.launch();AndroidDevTools tools=new AndroidDevTools(context())){
   results.put("status",tools.execute("android_reverse_status",new JSONObject()));
   AndroidProject.create(files,root+"/seed","com.example.reverseprobe","Reverse local probe");
   JSONObject built=tools.execute("android_build",new JSONObject().put("project",root+"/seed"));assertTrue(built.toString(),built.optBoolean("ok"));results.put("fixture_build",built);
   String apk=built.getString("apk");String hash=AndroidNativeBuilder.sha256(files.resolve(apk));
   execute(tools,"android_baksmali",apk,root+"/bak",results);assertTrue(files.resolve(root+"/bak/smali/com/example/reverseprobe/MainActivity.smali").isFile());
   execute(tools,"android_smali",root+"/bak/smali",root+"/assembled.dex",results);
   assertFalse(com.android.tools.smali.dexlib2.DexFileFactory.loadDexFile(files.resolve(root+"/assembled.dex"),com.android.tools.smali.dexlib2.Opcodes.getDefault()).getClasses().isEmpty());
   execute(tools,"android_apktool_decode",apk,root+"/decoded",results);assertTrue(files.resolve(root+"/decoded/apktool.yml").isFile());
   String decodedHash=AndroidNativeBuilder.sha256(files.resolve(root+"/decoded/apktool.yml"));
   JSONObject rebuilt=execute(tools,"android_apktool_build",root+"/decoded",root+"/rebuilt-unsigned.apk",results);assertFalse(rebuilt.getBoolean("signed"));
   assertEquals(decodedHash,AndroidNativeBuilder.sha256(files.resolve(root+"/decoded/apktool.yml")));
   try(ZipFile z=new ZipFile(files.resolve(root+"/rebuilt-unsigned.apk"))){assertNotNull(z.getEntry("classes.dex"));assertNotNull(z.getEntry("AndroidManifest.xml"));assertNotNull(z.getEntry("resources.arsc"));}
   execute(tools,"android_jadx",apk,root+"/java",results);
   try(java.util.stream.Stream<java.nio.file.Path> paths=Files.walk(files.resolve(root+"/java").toPath())){assertTrue(paths.anyMatch(p->p.getFileName().toString().equals("MainActivity.java")));}
   assertEquals(hash,AndroidNativeBuilder.sha256(files.resolve(apk)));
   JSONObject refused=tools.execute("android_smali",new JSONObject().put("input",root+"/bak/smali").put("output",root+"/assembled.dex"));assertFalse(refused.toString(),refused.optBoolean("ok"));results.put("overwrite_refused",refused);
   JSONObject traversal=tools.execute("android_jadx",new JSONObject().put("input",apk).put("output","../escape"));assertFalse(traversal.toString(),traversal.optBoolean("ok"));results.put("traversal_refused",traversal);
   results.put("ok",true).put("model_calls",0).put("agent_tasks",0);Files.write(new File(context().getFilesDir(),"android-reverse-device-report.json").toPath(),results.toString(2).getBytes(StandardCharsets.UTF_8));report("REVERSE_FIVE_ENGINES_PASS model_calls=0 agent_tasks=0");
  }
 }
}
