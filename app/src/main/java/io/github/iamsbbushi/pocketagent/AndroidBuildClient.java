package io.github.iamsbbushi.pocketagent;

import android.content.*;
import android.os.IBinder;
import android.os.DeadObjectException;
import org.json.JSONObject;
import java.util.concurrent.*;

/** Bounded Binder call; project execution stays in the dedicated compiler process. */
final class AndroidBuildClient implements AutoCloseable {
    private final Context context;
    private volatile IAndroidBuildService service;
    private volatile ServiceConnection connection;
    private volatile boolean closed;
    AndroidBuildClient(Context context) { this.context=context.getApplicationContext(); }
    JSONObject build(String project) throws Exception {
        if (closed) throw new InterruptedException("编译客户端已停止");
        long started=System.currentTimeMillis();
        CountDownLatch connected=new CountDownLatch(1);
        ServiceConnection callback=new ServiceConnection() {
            public void onServiceConnected(ComponentName name,IBinder binder){if (!closed) service=IAndroidBuildService.Stub.asInterface(binder);connected.countDown();}
            public void onServiceDisconnected(ComponentName name){service=null;}
        };
        connection=callback;
        if (!context.bindService(new Intent(context,AndroidBuildService.class),callback,Context.BIND_AUTO_CREATE|Context.BIND_IMPORTANT)) throw new IllegalStateException("无法启动内置编译器");
        ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
        try {
            if (!connected.await(10,TimeUnit.SECONDS) || service==null) throw new IllegalStateException("内置编译器连接超时");
            if (closed) throw new InterruptedException("编译已停止");
            IAndroidBuildService active=service;
            timer.schedule(() -> { try { active.cancel(); } catch(Exception ignored){} },180,TimeUnit.SECONDS);
            try { return new JSONObject(active.build(project)); }
            catch (DeadObjectException error) {
                JSONObject result=new JSONObject().put("ok",false).put("built",false).put("stage","compiler_process")
                        .put("error",closed?"本地编译已停止":"编译进程已退出，未确认本次构建成功；可在前台重试，不会自动重试或返回旧 APK");
                if(android.os.Build.VERSION.SDK_INT>=30){
                    for(android.app.ApplicationExitInfo info:context.getSystemService(android.app.ActivityManager.class).getHistoricalProcessExitReasons(context.getPackageName(),0,16)){
                        if(info.getTimestamp()>=started&&info.getProcessName().endsWith(":androidbuild")){
                            result.put("process_exit_reason",info.getReason()).put("process_exit_description",info.getDescription());break;
                        }
                    }
                }
                return result;
            }
        } finally { timer.shutdownNow(); unbind(); }
    }
    private void unbind(){ServiceConnection active=connection;connection=null;service=null;if(active!=null)try{context.unbindService(active);}catch(IllegalArgumentException ignored){}}
    @Override public void close(){closed=true;IAndroidBuildService active=service;if(active!=null)try{active.cancel();}catch(Exception ignored){}unbind();}
}
