package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.os.RemoteException;
import android.system.Os;
import android.system.OsConstants;
import androidx.annotation.Keep;
import org.json.JSONObject;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Shizuku starts this IBinder in a separate shell/root process, not an Android Service. */
@Keep
public final class ShellUserService extends IShellBridge.Stub {
    private final ShellCommandRunner runner = new ShellCommandRunner(ShellUserService::killGroup);
    private int expectedUid = -1;

    @Keep public ShellUserService() {}
    @Keep public ShellUserService(Context context) { expectedUid = context.getApplicationInfo().uid; }

    @Override public String execute(String command, int timeoutMs, int outputBytes) throws RemoteException {
        try {
            if (expectedUid >= 0 && android.os.Binder.getCallingUid() != expectedUid)
                throw new SecurityException("shell 服务调用方 UID 不匹配");
            if (command == null || command.trim().isEmpty() || command.length() > 16_384 || command.indexOf('\0') >= 0)
                throw new IllegalArgumentException("shell 命令为空或过长");
            // An independent process group lets stop/timeout also terminate ordinary child processes.
            ProcessBuilder builder = new ProcessBuilder("/system/bin/setsid", "/system/bin/sh", "-c", command)
                    .directory(new File("/data/local/tmp"));
            builder.environment().put("PATH", "/system/bin:/system/xbin:/vendor/bin");
            builder.environment().put("LANG", "C.UTF-8");
            JSONObject result = runner.run(builder, timeoutMs, outputBytes)
                    .put("uid", Os.getuid()).put("backend", "shizuku");
            String serialized = result.toString();
            if (serialized.length() > 350_000) {
                result.put("output", result.optString("output").substring(0, Math.min(50_000, result.optString("output").length())))
                        .put("truncated", true);
                serialized = result.toString();
            }
            return serialized;
        } catch (Exception exception) {
            throw new RemoteException(exception.getMessage() == null ? exception.toString() : exception.getMessage());
        }
    }

    @Override public void cancelAll() { runner.cancelAll(); }
    @Override public void destroy() { runner.cancelAll(); System.exit(0); }

    private static void killGroup(Process process) {
        long pid = -1;
        try {
            Method method = Process.class.getMethod("pid");
            pid = ((Number) method.invoke(process)).longValue();
        } catch (Exception ignored) {
            for (Class<?> type = process.getClass(); type != null; type = type.getSuperclass()) {
                try {
                    Field field = type.getDeclaredField("pid");
                    field.setAccessible(true);
                    pid = ((Number) field.get(process)).longValue();
                    break;
                } catch (Exception unavailable) { /* UserService has no hidden-API restrictions. */ }
            }
        }
        if (pid > 1 && pid <= Integer.MAX_VALUE) {
            try { Os.kill(-(int) pid, OsConstants.SIGKILL); } catch (Exception ignored) {}
        }
    }
}
