package io.github.iamsbbushi.pocketagent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.json.JSONObject;
import static org.junit.Assert.*;

/** Run explicitly after install. A successful APK build does not pass these checks. */
@RunWith(AndroidJUnit4.class)
public class LinuxUserlandDeviceTest {
    @Test public void bundledLinuxAndNativeOpenCodeExecuteWithoutTermux() throws Exception {
        android.content.Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        try(LinuxEnvironment linux=new LinuxEnvironment(context)) {
            JSONObject r=linux.execute("id; busybox | head -1; rg --version; opencode --version",15000,16000);
            assertEquals(r.toString(),0,r.getInt("exit_code"));
            assertTrue(r.toString(),r.getString("output").contains("BusyBox v1.37.0"));
            assertTrue(r.toString(),r.getString("output").contains("ripgrep 14.1.1"));
            assertTrue(r.toString(),r.getString("output").contains(RuntimeBootstrap.VERSION));
            assertEquals(android.os.Process.myUid(),r.getInt("uid"));
            assertFalse(r.getBoolean("timed_out"));
        }
    }
    @Test public void nativeRgFindsRealWorkspaceFile() throws Exception {
        android.content.Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        WorkspaceFiles files=AppStorage.workspace(context);String name="device-test-"+java.util.UUID.randomUUID()+".txt";
        files.writeNew(name,"DEVICE_RG_MARKER_42\n");
        try(LinuxEnvironment linux=new LinuxEnvironment(context)) {
            JSONObject r=linux.execute("rg -n DEVICE_RG_MARKER_42 "+name,5000,8192);
            assertTrue(r.toString(),r.getBoolean("ok"));assertTrue(r.getString("output").contains("1:DEVICE_RG_MARKER_42"));
        }finally{java.nio.file.Files.delete(files.resolve(name).toPath());}
    }
    @Test public void androidMemoryReloadAndTimeoutAreReal() throws Exception {
        android.content.Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        java.io.File temp=new java.io.File(context.getCacheDir(),"memory-device-"+java.util.UUID.randomUUID()+".json");
        try {
            MemoryStore m=new MemoryStore(temp);m.remember("DEVICE_MEMORY_42","note","device-test");
            assertEquals("DEVICE_MEMORY_42",new MemoryStore(temp).facts().getJSONObject(0).getString("content"));
        }finally{java.nio.file.Files.deleteIfExists(temp.toPath());java.nio.file.Files.deleteIfExists(new java.io.File(temp+".bak").toPath());}
        try(LinuxEnvironment linux=new LinuxEnvironment(context)) {
            JSONObject r=linux.execute("sleep 10",300,8192);assertTrue(r.toString(),r.getBoolean("timed_out"));assertFalse(r.getBoolean("ok"));
        }
    }

    @Test public void timeoutKillsLinuxBackgroundChildren() throws Exception {
        android.content.Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        WorkspaceFiles files=AppStorage.workspace(context);
        String name="device-orphan-"+java.util.UUID.randomUUID()+".txt";
        try(LinuxEnvironment linux=new LinuxEnvironment(context)) {
            JSONObject r=linux.execute("(sleep 2; echo ORPHAN > "+name+") & wait",300,8192);
            assertTrue(r.toString(),r.getBoolean("timed_out"));
            assertTrue(r.toString(),r.getInt("process_group")>1);
            Thread.sleep(2500);
            assertFalse("Timed-out Linux child survived and wrote a file",files.resolve(name).exists());
        }finally{java.nio.file.Files.deleteIfExists(files.resolve(name).toPath());}
    }

    @Test public void cancelKillsLinuxBackgroundChildren() throws Exception {
        android.content.Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        WorkspaceFiles files=AppStorage.workspace(context);
        String name="device-cancel-"+java.util.UUID.randomUUID()+".txt";
        java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
        try(LinuxEnvironment linux=new LinuxEnvironment(context)) {
            java.util.concurrent.Future<JSONObject> future=worker.submit(()->linux.execute("(sleep 2; echo ORPHAN > "+name+") & wait",10000,8192));
            long deadline=System.currentTimeMillis()+5000;
            while(linux.activeCount()==0 && System.currentTimeMillis()<deadline)Thread.sleep(10);
            assertEquals(1,linux.activeCount());linux.close();
            JSONObject r=future.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(r.toString(),r.getBoolean("cancelled"));assertFalse(r.toString(),r.getBoolean("ok"));
            Thread.sleep(2500);assertFalse("Cancelled background child survived",files.resolve(name).exists());
        }finally{worker.shutdownNow();java.nio.file.Files.deleteIfExists(files.resolve(name).toPath());}
    }

    @Test public void apkLaunchersRunFromZygoteAppUid() throws Exception {
        android.content.Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        RuntimeBootstrap.Paths p=RuntimeBootstrap.prepare(context,"phone-project");
        ShellCommandRunner runner=new ShellCommandRunner(process -> {});
        JSONObject system=runner.run(new ProcessBuilder("/system/bin/setsid","/system/bin/sh","-c","id"),3000,8192);
        assertTrue(system.toString(),system.getBoolean("ok"));
        ProcessBuilder busybox=new ProcessBuilder(new java.io.File(p.libraryDir,"liblinux_exec.so").getAbsolutePath(),"--applet","busybox");
        LinuxEnvironment.configure(p,busybox.environment());
        JSONObject r=runner.run(busybox,3000,8192);
        assertTrue(r.toString(),r.getBoolean("ok"));
        assertTrue(r.toString(),r.getString("output").contains("BusyBox v1.37.0"));
        android.util.Log.i("PhoneAcceptance","System shell and APK launcher: "+system+" / "+r);
    }
}
