package io.github.iamsbbushi.pocketagent;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import org.json.JSONObject;
import java.util.concurrent.atomic.AtomicBoolean;

/** Non-exported, separate-process compiler; a timeout never kills the chat app. */
public final class AndroidBuildService extends Service {
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile AndroidNativeBuilder builder;
    private final IAndroidBuildService.Stub binder = new IAndroidBuildService.Stub() {
        @Override public String build(String project) {
            if (!busy.compareAndSet(false, true)) return "{\"ok\":false,\"error\":\"已有本地 APK 正在编译\"}";
            try { builder = new AndroidNativeBuilder(AndroidBuildService.this); return builder.build(project).toString(); }
            catch (Throwable error) {
                try { return new JSONObject().put("ok",false).put("error",error.toString()).toString(); }
                catch (Exception ignored) { return "{\"ok\":false,\"error\":\"本地编译失败\"}"; }
            } finally { builder = null; busy.set(false); }
        }
        @Override public void cancel() {
            AndroidNativeBuilder active = builder; if (active != null) active.cancel();
            if (active != null) new Handler(Looper.getMainLooper()).postDelayed(() -> {
                // An old cancellation must not terminate a newer build or an idle process.
                if (busy.get() && builder == active) android.os.Process.killProcess(android.os.Process.myPid());
            }, 200);
        }
    };
    @Override public IBinder onBind(Intent intent) { return binder; }
    @Override public void onDestroy() { AndroidNativeBuilder active=builder; if(active!=null)active.cancel(); super.onDestroy(); }
}
