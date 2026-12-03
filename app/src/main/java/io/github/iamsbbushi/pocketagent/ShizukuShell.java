package io.github.iamsbbushi.pocketagent;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import org.json.JSONObject;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import rikka.shizuku.Shizuku;

/** Permission-checked Binder transport; no deprecated Shizuku.newProcess/rish/adb dependency. */
final class ShizukuShell {
    private static ShizukuShell instance;
    private final Object lock = new Object();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Shizuku.UserServiceArgs args;
    private volatile IShellBridge remote;
    private CountDownLatch connecting;
    private String connectionError = "";

    static synchronized ShizukuShell get(Context context) {
        if (instance == null) instance = new ShizukuShell(context.getApplicationContext());
        return instance;
    }

    static boolean serverRunning() {
        try { return Shizuku.pingBinder() && !Shizuku.isPreV11(); } catch (Exception ignored) { return false; }
    }

    static boolean authorized() {
        try { return serverRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED; }
        catch (Exception ignored) { return false; }
    }

    static String status() {
        if (!serverRunning()) return "Shizuku 未运行 / 尚未连接";
        if (!authorized()) return "Shizuku 运行中 · 此应用待授权";
        try { return "Shizuku 已授权 · " + (executionConnected() ? "执行服务已连接" : "执行服务待连接")
                + " · UID " + Shizuku.getUid() + (Shizuku.getUid() == 2000 ? "（ADB shell）" : ""); }
        catch (Exception ignored) { return "Shizuku 已授权"; }
    }

    static boolean executionConnected() {
        ShizukuShell current = instance;
        IShellBridge service = current == null ? null : current.remote;
        return service != null && service.asBinder().pingBinder();
    }

    private ShizukuShell(Context context) {
        args = new Shizuku.UserServiceArgs(new ComponentName(context, ShellUserService.class))
                .tag("opencode-phone-shell").daemon(false).processNameSuffix("phone_shell").version(5);
        Shizuku.addBinderDeadListener(() -> {
            synchronized (lock) {
                remote = null;
                connectionError = "Shizuku 服务已断开";
                if (connecting != null) connecting.countDown();
                connecting = null;
            }
        });
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            synchronized (lock) {
                remote = IShellBridge.Stub.asInterface(binder);
                Log.i("PhoneShizuku", "ShellUserService Binder connected");
                connectionError = "";
                if (connecting != null) connecting.countDown();
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            synchronized (lock) {
                remote = null;
                Log.w("PhoneShizuku", "ShellUserService Binder disconnected");
                connectionError = "Shizuku 执行服务已断开";
                if (connecting != null) connecting.countDown();
                connecting = null;
            }
        }
    };

    JSONObject execute(String command, int timeoutMs, int outputBytes) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("shell 不可在 UI 线程执行");
        if (!authorized()) throw new IllegalStateException(status() + "；请在设置中授权 Shizuku");
        IShellBridge service = ensureConnected();
        // Recheck at each command, including a cached UserService connection.
        if (!authorized()) throw new IllegalStateException("Shizuku 权限已撤销");
        return new JSONObject(service.execute(command, timeoutMs, outputBytes));
    }

    private IShellBridge ensureConnected() throws Exception {
        CountDownLatch wait;
        synchronized (lock) {
            if (remote != null && remote.asBinder().pingBinder()) return remote;
            if (connecting == null || connecting.getCount() == 0) {
                connecting = new CountDownLatch(1);
                connectionError = "";
                main.post(() -> {
                    try {
                        Log.i("PhoneShizuku", "Binding ShellUserService");
                        Shizuku.bindUserService(args, connection);
                    }
                    catch (Exception exception) {
                        Log.e("PhoneShizuku", "ShellUserService bind failed", exception);
                        synchronized (lock) {
                            connectionError = exception.getMessage();
                            if (connecting != null) connecting.countDown();
                        }
                    }
                });
            }
            wait = connecting;
        }
        if (!wait.await(15, TimeUnit.SECONDS)) {
            synchronized (lock) { if (connecting == wait) connecting = null; }
            Log.e("PhoneShizuku", "ShellUserService did not attach; Shizuku authorization is not execution readiness");
            throw new IllegalStateException("启动 Shizuku 执行服务超时");
        }
        synchronized (lock) {
            if (remote != null && remote.asBinder().pingBinder()) return remote;
            throw new IllegalStateException(connectionError.isEmpty() ? "Shizuku 执行服务未连接" : connectionError);
        }
    }

    void cancelAll() {
        IShellBridge service = remote;
        if (service != null) {
            try { service.cancelAll(); } catch (Exception ignored) {}
        }
    }
}
