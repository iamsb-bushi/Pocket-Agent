package io.github.iamsbbushi.pocketagent;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import org.json.JSONObject;

/** One bounded job in a non-exported worker process. OOM/cancellation cannot kill chat. */
public final class AndroidReverseService extends Service {
    private final Object lock=new Object();
    private String active;
    private final java.util.Set<String> cancelled=new java.util.HashSet<>();
    @Override public void onCreate(){
        super.onCreate();
        // ART omits this HotSpot property; Apktool OSDetection dereferences it.
        // Process-local only: no Android setting, system proxy or chat property is changed.
        if(System.getProperty("sun.arch.data.model")==null)System.setProperty("sun.arch.data.model",android.os.Process.is64Bit()?"64":"32");
        try{android.system.Os.setsid();}
        catch(Exception notSessionLeader){
            try{String stat=new String(java.nio.file.Files.readAllBytes(new java.io.File("/proc/self/stat").toPath()),java.nio.charset.StandardCharsets.US_ASCII);
                String[] fields=stat.substring(stat.lastIndexOf(')')+2).split(" ");
                if(Integer.parseInt(fields[2])!=android.os.Process.myPid())throw new IllegalStateException("逆向进程无法创建独立进程组",notSessionLeader);
            }catch(Exception error){throw new IllegalStateException("无法隔离逆向工具的子进程",error);}
        }
    }
    private final IAndroidReverseService.Stub binder=new IAndroidReverseService.Stub(){
        @Override public String execute(String action,String args,String requestId){
            synchronized(lock){if(cancelled.remove(requestId))return "{\"ok\":false,\"error\":\"逆向任务已取消\"}";if(active!=null)return "{\"ok\":false,\"error\":\"本地逆向工具正在运行\"}";active=requestId;}
            try{return new AndroidReverseEngine(AndroidReverseService.this,AppStorage.workspace(AndroidReverseService.this)).execute(action,new JSONObject(args)).toString();}
            catch(Throwable error){android.util.Log.e("OpenCodeReverse",action+" failed",error);try{org.json.JSONArray causes=new org.json.JSONArray();Throwable cause=error;for(int i=0;i<8&&cause!=null;i++){causes.put(cause.toString());cause=cause.getCause();}return new JSONObject().put("ok",false).put("error",error.toString()).put("causes",causes).put("action",action).toString();}catch(Exception ignored){return "{\"ok\":false,\"error\":\"逆向工具失败\"}";}}
            finally{synchronized(lock){active=null;}}
        }
        @Override public void cancel(String requestId){synchronized(lock){if(requestId.equals(active)){try{android.system.Os.kill(-android.os.Process.myPid(),android.system.OsConstants.SIGKILL);}catch(Exception ignored){android.os.Process.killProcess(android.os.Process.myPid());}}else{if(cancelled.size()>128)cancelled.clear();cancelled.add(requestId);}}}
    };
    @Override public IBinder onBind(Intent intent){return binder;}
}
