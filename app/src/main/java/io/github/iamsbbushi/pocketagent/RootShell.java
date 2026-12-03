package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/** Explicitly selected su backend. It never falls back to root from automatic mode. */
final class RootShell {
    interface Starter { Process start(String command) throws IOException; }
    private static volatile boolean verified;
    private final Starter starter;
    private final IntConsumer groupKiller;
    private final ShellCommandRunner runner = new ShellCommandRunner(Process::destroyForcibly);

    RootShell() {
        this(command -> new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start(),
                RootShell::killGroup);
    }

    RootShell(Starter starter, IntConsumer groupKiller) {
        this.starter = starter;
        this.groupKiller = groupKiller;
    }

    static boolean isReady() { return verified; }
    static void forgetAuthorization() { verified = false; }

    /** Calling this may show the device's existing root-manager authorization dialog. */
    JSONObject probe() throws Exception {
        verified = false;
        try {
            JSONObject result = runner.run(starter.start("id -u"), 30_000, 4096);
            verified = result.optBoolean("ok") && "0".equals(result.optString("output").trim());
            return result.put("ok", verified).put("backend", "root").put("uid", verified ? 0 : -1);
        } catch (IOException error) {
            throw new IOException("未找到或无法启动 su；请确认设备已 Root 且 Root 管理器允许本应用", error);
        }
    }

    JSONObject execute(String command, int timeoutMs, int outputBytes) throws Exception {
        if (!verified) throw new IllegalStateException("Root 尚未验证；请在设置中选择 Root 并点击授权测试");
        if (command == null || command.trim().isEmpty() || command.length() > 32_768)
            throw new IllegalArgumentException("Root 命令为空或过长");
        String prefix = "OPENCODE_ROOT_SESSION_" + UUID.randomUUID().toString().replace("-", "") + ":";
        String script = "if [ \"$(id -u)\" != 0 ]; then echo 'Root authorization unavailable'; exit 126; fi; "
                + "printf '%s%s\\n' " + PhoneController.quote(prefix) + " \"$$\"; " + command;
        String launch = "exec /system/bin/setsid -w /system/bin/sh -c " + PhoneController.quote(script);
        JSONObject result;
        try { result = runner.run(starter.start(launch), timeoutMs, outputBytes, prefix, groupKiller); }
        catch (IOException error) { verified = false; throw new IOException("Root 执行服务不可用，请重新授权测试", error); }
        boolean confirmed = result.optInt("process_group", -1) > 1;
        if (!confirmed) {
            verified = false;
            result.put("ok", false).put("root_verification_error", "本次命令未能验证 Root 身份或进程组");
        }
        return result.put("backend", "root").put("uid", confirmed ? 0 : -1);
    }

    void cancelAll() { runner.cancelAll(); }

    private static void killGroup(int pid) {
        if (pid <= 1) return;
        Process killer = null;
        try {
            killer = new ProcessBuilder("su", "-c", "/system/bin/kill -9 -- -" + pid)
                    .redirectErrorStream(true).start();
            if (!killer.waitFor(2, TimeUnit.SECONDS)) killer.destroyForcibly();
        } catch (Exception ignored) { if (killer != null) killer.destroyForcibly(); }
    }
}
