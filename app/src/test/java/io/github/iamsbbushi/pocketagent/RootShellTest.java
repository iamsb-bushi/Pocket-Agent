package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.junit.Assert.*;

public final class RootShellTest {
    @Before public void before() { RootShell.forgetAuthorization(); }
    @After public void after() { RootShell.forgetAuthorization(); }

    private static Process fixture(String... args) throws IOException {
        String executable = new File(System.getProperty("java.home"), "bin/java" + (File.separatorChar == '\\' ? ".exe" : "")).getPath();
        String classes;
        try { classes = new File(Probe.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getPath(); }
        catch (Exception error) { throw new IOException(error); }
        java.util.List<String> command = new java.util.ArrayList<>(java.util.List.of(executable, "-cp", classes, Probe.class.getName()));
        command.addAll(java.util.Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().remove("JAVA_TOOL_OPTIONS");
        return builder.start();
    }

    @Test public void unverifiedOrDeniedRootCannotExecute() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        RootShell shell = new RootShell(command -> { calls.incrementAndGet(); return fixture("denied"); }, pid -> fail("unexpected kill"));
        assertThrows(IllegalStateException.class, () -> shell.execute("id", 1000, 128));
        assertEquals(0, calls.get());
        assertFalse(shell.probe().getBoolean("ok"));
        assertFalse(RootShell.isReady());
        assertThrows(IllegalStateException.class, () -> shell.execute("id", 1000, 128));
        assertEquals(1, calls.get());
    }

    @Test public void verifiedRootUsesSessionHandshakeAndPreservesCommand() throws Exception {
        AtomicReference<String> command = new AtomicReference<>();
        RootShell shell = new RootShell(script -> {
            command.set(script);
            if ("id -u".equals(script)) return fixture("root");
            Matcher match = Pattern.compile("OPENCODE_ROOT_SESSION_[a-f0-9]+:").matcher(script);
            if (!match.find()) throw new IOException("missing fixture handshake");
            return fixture("command", match.group());
        }, pid -> fail("unexpected kill"));
        assertTrue(shell.probe().getBoolean("ok"));
        JSONObject result = shell.execute("echo 'quoted value'", 3000, 4096);
        assertTrue(result.toString(), result.getBoolean("ok"));
        assertEquals(0, result.getInt("uid"));
        assertEquals("root", result.getString("backend"));
        assertEquals("ROOT_FIXTURE_OK", result.getString("output").trim());
        assertTrue(command.get().contains("/system/bin/setsid"));
        assertTrue(command.get().contains("id -u"));
        assertTrue(command.get().contains("quoted value"));
    }

    @Test public void timeoutCallsGroupTerminator() throws Exception {
        AtomicInteger killed = new AtomicInteger();
        RootShell shell = new RootShell(script -> {
            if ("id -u".equals(script)) return fixture("root");
            Matcher match = Pattern.compile("OPENCODE_ROOT_SESSION_[a-f0-9]+:").matcher(script);
            if (!match.find()) throw new IOException("missing fixture handshake");
            return fixture("wait", match.group());
        }, killed::set);
        assertTrue(shell.probe().getBoolean("ok"));
        JSONObject result = shell.execute("sleep 60", 500, 4096);
        assertTrue(result.toString(), result.getBoolean("timed_out"));
        assertFalse(result.getBoolean("ok"));
        assertEquals(23456, killed.get());
    }

    @Test public void missingHandshakeIsNeverReportedAsVerifiedSuccess() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        RootShell shell = new RootShell(script -> { calls.incrementAndGet(); return fixture("root"); }, pid -> {});
        assertTrue(shell.probe().getBoolean("ok"));
        JSONObject result = shell.execute("id -u", 3000, 4096);
        assertFalse(result.toString(), result.getBoolean("ok"));
        assertEquals(-1, result.getInt("uid"));assertFalse(RootShell.isReady());
        assertEquals(2, calls.get());
    }

    public static final class Probe {
        public static void main(String[] args) throws Exception {
            if ("root".equals(args[0])) { System.out.println("0"); return; }
            if ("denied".equals(args[0])) { System.out.println("2000"); return; }
            System.out.println(args[1] + "23456");
            System.out.println("ROOT_FIXTURE_OK"); System.out.flush();
            if ("wait".equals(args[0])) Thread.sleep(60000);
        }
    }
}
