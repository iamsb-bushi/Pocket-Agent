package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.FrameMetrics;
import android.view.Window;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

/** Foreground-only diagnostics. Never restarts the App, stops an Agent, or uploads data. */
final class UiStallMonitor implements AutoCloseable {
    private final Handler main=new Handler(Looper.getMainLooper()),worker;
    private final HandlerThread thread=new HandlerThread("ui-stall-diagnostics");
    private final UiStallDetector detector=new UiStallDetector();
    private final AtomicInteger generation=new AtomicInteger();
    private final UiDiagnosticFile file;
    private final Window window;
    private volatile boolean enabled,closed;
    private volatile String stage="event/layout/draw";
    private volatile int rows,messages;
    private long lastFrameReport=-10000;
    private final Runnable tick=new Runnable(){@Override public void run(){
        if(!enabled||closed)return;
        long now=SystemClock.uptimeMillis(),delay=detector.capture(now);
        if(delay>0){
            JSONArray stack=new JSONArray();StackTraceElement[] frames=Looper.getMainLooper().getThread().getStackTrace();
            for(int i=0;i<Math.min(64,frames.length);i++)stack.put(frames[i].toString());
            try{write(base("main_stall").put("pending_ms",delay).put("stack",stack));}catch(Exception ignored){}
        }
        if(detector.ping(now)){
            int epoch=generation.get();
            main.post(()->{
                long acknowledged=SystemClock.uptimeMillis();
                worker.post(()->{if(enabled&&!closed&&epoch==generation.get()){
                    long elapsed=detector.acknowledge(acknowledged);
                    if(elapsed>=UiStallDetector.THRESHOLD_MS)try{write(base("main_recovered").put("pending_ms",elapsed));}catch(Exception ignored){}
                }});
            });
        }
        worker.postDelayed(this,250);
    }};
    private final Window.OnFrameMetricsAvailableListener frames=(w,metrics,dropped)->{
        if(!enabled||closed)return;
        long total=metrics.getMetric(FrameMetrics.TOTAL_DURATION),now=SystemClock.uptimeMillis();
        if(total<100_000_000L||now-lastFrameReport<2000)return;
        lastFrameReport=now;
        try{write(base("slow_frame").put("total_ms",total/1_000_000.0)
                .put("layout_measure_ms",metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)/1_000_000.0)
                .put("draw_ms",metrics.getMetric(FrameMetrics.DRAW_DURATION)/1_000_000.0)
                .put("sync_ms",metrics.getMetric(FrameMetrics.SYNC_DURATION)/1_000_000.0)
                .put("first_draw",metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME)==1).put("metrics_dropped",dropped));}catch(Exception ignored){}
    };
    UiStallMonitor(Context context,Window window){
        this.window=window;file=new UiDiagnosticFile(new File(context.getFilesDir(),"diagnostics"));
        thread.start();worker=new Handler(thread.getLooper());window.addOnFrameMetricsAvailableListener(frames,worker);
    }
    void start(){if(closed)return;enabled=true;generation.incrementAndGet();worker.post(()->{detector.reset();worker.removeCallbacks(tick);tick.run();});}
    void pause(){enabled=false;generation.incrementAndGet();worker.removeCallbacks(tick);}
    void state(int rows,int messages){this.rows=rows;this.messages=messages;}
    Scope section(String name){String previous=stage;stage=name;return new Scope(previous,name,SystemClock.uptimeMillis());}
    final class Scope implements AutoCloseable {
        final String previous,name;final long start;
        Scope(String previous,String name,long start){this.previous=previous;this.name=name;this.start=start;}
        @Override public void close(){stage=previous;long elapsed=SystemClock.uptimeMillis()-start;
            if(elapsed>=100&&!closed)worker.post(()->{try{write(base("slow_operation").put("operation",name).put("elapsed_ms",elapsed));}catch(Exception ignored){}});
        }
    }
    private JSONObject base(String type)throws Exception{return new JSONObject().put("type",type).put("version",BuildConfig.VERSION_NAME)
            .put("timestamp_ms",System.currentTimeMillis()).put("uptime_ms",SystemClock.uptimeMillis()).put("stage",stage)
            .put("attached_message_rows",rows).put("conversation_messages",messages).put("agent_running",PhoneAgentService.isRunning());}
    private void write(JSONObject record){try{file.append(record.toString());}catch(Exception e){android.util.Log.w("OpenCodePerf","UI diagnostic write failed",e);}}
    @Override public void close(){if(closed)return;pause();closed=true;window.removeOnFrameMetricsAvailableListener(frames);thread.quitSafely();}
}
