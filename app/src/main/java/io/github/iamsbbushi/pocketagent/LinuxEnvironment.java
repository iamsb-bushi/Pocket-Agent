package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.system.Os;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.Files;
import java.util.Map;

/** Embedded musl Linux userland on the Android Linux kernel, under the app UID. */
final class LinuxEnvironment implements AutoCloseable {
    private final Context context;
    private final ShellCommandRunner runner = new ShellCommandRunner(process -> {});
    LinuxEnvironment(Context context) { this.context = context.getApplicationContext(); }

    static synchronized File prepare(RuntimeBootstrap.Paths paths) throws Exception {
        File launcher = new File(paths.libraryDir, "liblinux_exec.so");
        for (String name : new String[]{"liblinux_exec.so", "libbusybox.so", "libripgrep.so", "libpcre2.so"})
            if (!new File(paths.libraryDir, name).isFile()) throw new java.io.IOException("内置 Linux 组件缺失：" + name);
        File bin = new File(paths.home.getParentFile(), "linux/bin"); RuntimeBootstrap.mkdir(bin);
        for (String name : new String[]{"sh", "ash", "busybox", "rg", "cat", "ls", "pwd", "echo", "printf",
                "mkdir", "rmdir", "touch", "cp", "mv", "rm", "head", "tail", "sed", "awk", "grep", "find", "sort",
                "uniq", "wc", "cut", "tr", "tee", "xargs", "tar", "gzip", "gunzip", "unzip", "date", "sleep",
                "env", "id", "uname", "which", "true", "false", "test", "stat", "du", "df", "readlink", "sha256sum"}) {
            File link = new File(bin, name);
            if (Files.isSymbolicLink(link.toPath())) {
                if (Files.readSymbolicLink(link.toPath()).toString().equals(launcher.getAbsolutePath())) continue;
                Files.delete(link.toPath()); // APK install path changes on upgrades; refresh only owned links.
            } else if (link.exists()) throw new java.io.IOException("Linux 命令路径被普通文件占用：" + name);
            Os.symlink(launcher.getAbsolutePath(), link.getAbsolutePath());
        }
        return bin;
    }
    static void configure(RuntimeBootstrap.Paths paths, Map<String, String> env) throws Exception {
        File bin = prepare(paths);
        env.put("SHELL", new File(bin, "sh").getAbsolutePath());
        env.put("PATH", bin.getAbsolutePath() + ":/system/bin");
        env.put("HOME", paths.home.getAbsolutePath());
        env.put("TMPDIR", paths.tmp.getAbsolutePath());
        env.put("LANG", "C.UTF-8"); env.put("LC_ALL", "C.UTF-8");
        env.put("XDG_DATA_HOME", new File(paths.home, ".local/share").getAbsolutePath());
        env.put("XDG_CONFIG_HOME", new File(paths.home, ".config").getAbsolutePath());
        env.put("XDG_CACHE_HOME", new File(paths.home, ".cache").getAbsolutePath());
        env.put("XDG_STATE_HOME", new File(paths.home, ".local/state").getAbsolutePath());
        env.put("OPENCODE_DB", new File(paths.home, ".local/share/opencode/opencode-phone-v2.db").getAbsolutePath());
        env.put("OPENCODE_DISABLE_AUTOUPDATE", "1"); env.put("OPENCODE_DISABLE_MODELS_FETCH", "1");
        // Never inject an OpenCode free-model catalog into this paid-only app.
        env.remove("OPENCODE_MODELS_PATH");
        env.put("OPENCODE_DISABLE_FFF", "1"); env.put("OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER", "1");
    }
    JSONObject execute(String command, int timeout, int maxOutput) throws Exception {
        if (command == null || command.isBlank() || command.length() > 16000) throw new IllegalArgumentException("命令须为 1—16000 字");
        RuntimeBootstrap.Paths paths = RuntimeBootstrap.prepare(context, "phone-project");
        prepare(paths);
        String token=java.util.UUID.randomUUID().toString().replace("-", "");
        ProcessBuilder builder = new ProcessBuilder(new File(paths.libraryDir,"liblinux_exec.so").getAbsolutePath(),
                "--session", "--applet", "sh", "-c", command)
                .directory(paths.project);
        configure(paths, builder.environment());
        builder.environment().put("OPENCODE_LINUX_SESSION_TOKEN",token);
        // This is a local terminal, not a global or model proxy. Do not inherit an unrelated process proxy.
        for (String key : new String[]{"HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy", "ALL_PROXY", "all_proxy"}) builder.environment().remove(key);
        return runner.run(builder, timeout, maxOutput,"OPENCODE_LINUX_SESSION_"+token+":", pid -> {
            try { Os.kill(-pid,android.system.OsConstants.SIGKILL); } catch(Exception ignored) {}
        }).put("uid", android.os.Process.myUid())
                .put("environment", "Linux musl / BusyBox ash / ripgrep").put("cwd", paths.project.getAbsolutePath());
    }
    @Override public void close() { runner.cancelAll(); }
    int activeCount() { return runner.activeCount(); }
}
