package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class ShellCommandRunnerTest {
    private static ProcessBuilder probe(String mode) throws Exception {
        String executable = new File(System.getProperty("java.home"), "bin/java" + (File.separatorChar == '\\' ? ".exe" : "")).getPath();
        String classes = new File(Probe.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath();
        ProcessBuilder builder = new ProcessBuilder(executable, "-cp", classes, Probe.class.getName(), mode);
        // The Windows AIDL build uses JAVA_TOOL_OPTIONS; do not make JVM startup
        // diagnostics part of the synthetic command's intended stdout fixture.
        builder.environment().remove("JAVA_TOOL_OPTIONS");
        return builder;
    }

    @Test public void successfulOutputAndExitAreReal() throws Exception {
        JSONObject result = new ShellCommandRunner(Process::destroyForcibly).run(probe("success"), 5000, 8192);
        assertTrue(result.getBoolean("ok"));
        assertEquals(0, result.getInt("exit_code"));
        assertEquals("RUNNER_OK", result.getString("output").trim());
        assertFalse(result.getBoolean("truncated"));
    }

    @Test public void nonzeroExitIsNotSuccess() throws Exception {
        JSONObject result = new ShellCommandRunner(Process::destroyForcibly).run(probe("failure"), 5000, 8192);
        assertFalse(result.getBoolean("ok")); assertEquals(7, result.getInt("exit_code"));
    }

    @Test public void oversizedOutputIsDrainedButBounded() throws Exception {
        JSONObject result = new ShellCommandRunner(Process::destroyForcibly).run(probe("large"), 5000, 128);
        assertTrue(result.getBoolean("ok")); assertTrue(result.getBoolean("truncated"));
        assertEquals(128, result.getString("output").length());
    }

    @Test public void timeoutTerminatesProcess() throws Exception {
        JSONObject result = new ShellCommandRunner(Process::destroyForcibly).run(probe("wait"), 500, 8192);
        assertFalse(result.getBoolean("ok")); assertTrue(result.getBoolean("timed_out"));
        assertTrue(result.getLong("duration_ms") < 5000);
    }

    @Test public void cancellationReachesRunningProcess() throws Exception {
        ShellCommandRunner runner = new ShellCommandRunner(Process::destroyForcibly);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<JSONObject> future = executor.submit(() -> runner.run(probe("wait"), 60000, 8192));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (runner.activeCount() == 0 && System.nanoTime() < deadline) Thread.sleep(10);
            assertEquals(1, runner.activeCount()); runner.cancelAll();
            JSONObject result = future.get(5, TimeUnit.SECONDS);
            assertTrue(result.getBoolean("cancelled")); assertFalse(result.getBoolean("ok"));
            assertEquals(0, runner.activeCount());
        } finally { executor.shutdownNow(); }
    }

    @Test public void launcherHandshakeIsHiddenFromCommandOutput() throws Exception {
        JSONObject result=new ShellCommandRunner(Process::destroyForcibly).run(probe("handshake"),5000,8192,"SESSION_TEST:",pid -> {});
        assertTrue(result.toString(),result.getBoolean("ok"));assertEquals(23456,result.getInt("process_group"));
        assertEquals("RUNNER_OK",result.getString("output").trim());
    }

    @Test public void missingHandshakeDoesNotDropErrorOutput() throws Exception {
        JSONObject result=new ShellCommandRunner(Process::destroyForcibly).run(probe("success"),5000,8192,"SESSION_TEST:",pid -> {});
        assertEquals("RUNNER_OK",result.getString("output").trim());assertEquals(-1,result.getInt("process_group"));
    }

    @Test public void timeoutTerminatesReportedProcessGroup() throws Exception {
        java.util.concurrent.atomic.AtomicInteger killed=new java.util.concurrent.atomic.AtomicInteger();
        JSONObject result=new ShellCommandRunner(Process::destroyForcibly).run(probe("handshakeWait"),500,8192,"SESSION_TEST:",killed::set);
        assertTrue(result.toString(),result.getBoolean("timed_out"));assertEquals(23456,killed.get());
        assertEquals(23456,result.getInt("process_group"));
    }

    public static class Probe {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "success": System.out.println("RUNNER_OK"); return;
                case "failure": System.exit(7); return;
                case "large": for (int i = 0; i < 10000; i++) System.out.print("0123456789"); return;
                case "wait": System.out.println("READY"); System.out.flush(); Thread.sleep(60000); return;
                case "handshake": System.out.println("SESSION_TEST:23456"); System.out.println("RUNNER_OK"); return;
                case "handshakeWait": System.out.println("SESSION_TEST:23456"); System.out.println("READY"); System.out.flush(); Thread.sleep(60000); return;
                default: System.exit(2);
            }
        }
    }
}
