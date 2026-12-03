package io.github.iamsbbushi.pocketagent;

import android.content.*;
import android.os.IBinder;
import android.os.DeadObjectException;
import org.json.JSONObject;
import java.util.UUID;
import java.util.concurrent.*;

/** Work-mode adapter shared by the OpenCode tool bridge and local UI. */
final class AndroidReverseClient implements AutoCloseable {
    private final Context context;
    private final String id=UUID.randomUUID().toString();
    private volatile IAndroidReverseService service;
    private volatile ServiceConnection connection;
    private volatile boolean closed,timedOut;
    AndroidReverseClient(Context context){this.context=context.getApplicationContext();}
    JSONObject execute(String action,JSONObject args) throws Exception {
        if(closed)throw new InterruptedException("逆向工具已停止");
        CountDownLatch connected=new CountDownLatch(1);
        ServiceConnection callback=new ServiceConnection(){
            public void onServiceConnected(ComponentName n,IBinder b){if(!closed)service=IAndroidReverseService.Stub.asInterface(b);connected.countDown();}
            public void onServiceDisconnected(ComponentName n){service=null;}
        };
        connection=callback;
        if(!context.bindService(new Intent(context,AndroidReverseService.class),callback,Context.BIND_AUTO_CREATE|Context.BIND_IMPORTANT))throw new IllegalStateException("无法启动本地逆向进程");
        ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor();
        try{
            if(!connected.await(10,TimeUnit.SECONDS)||service==null)throw new IllegalStateException("本地逆向进程连接超时");
            if(closed)throw new InterruptedException("逆向工具已停止");
            IAndroidReverseService target=service;
            timer.schedule(()->{timedOut=true;try{target.cancel(id);}catch(Exception ignored){}},180,TimeUnit.SECONDS);
            try{return new JSONObject(target.execute(action,args.toString(),id));}
            catch(DeadObjectException error){return new JSONObject().put("ok",false).put("action",action).put("timed_out",timedOut).put("cancelled",closed)
                    .put("error",timedOut?"逆向工具超过 180 秒，工作进程已停止；未确认输出成功":closed?"逆向工具已取消":"逆向工作进程退出，未确认输出成功；不会返回旧产物或自动重试");}
        }finally{timer.shutdownNow();unbind();}
    }
    private void unbind(){ServiceConnection c=connection;connection=null;service=null;if(c!=null)try{context.unbindService(c);}catch(IllegalArgumentException ignored){}}
    @Override public void close(){closed=true;IAndroidReverseService s=service;if(s!=null)try{s.cancel(id);}catch(Exception ignored){}unbind();}
}
