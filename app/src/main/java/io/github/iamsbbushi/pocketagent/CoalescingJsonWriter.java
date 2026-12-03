package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** At most one pending immutable snapshot. Sync edits invalidate stale queued saves. */
final class CoalescingJsonWriter {
    private final JsonDiskFile disk;
    private final Executor executor;
    private final Consumer<Exception> errors;
    private final java.util.function.LongConsumer timing;
    private final AtomicLong revision=new AtomicLong();
    private Job pending;
    private boolean scheduled;
    private static final class Job {
        final long revision;final JSONObject snapshot;
        Job(long revision,JSONObject snapshot){this.revision=revision;this.snapshot=snapshot;}
    }
    CoalescingJsonWriter(JsonDiskFile disk,Executor executor,Consumer<Exception> errors){this(disk,executor,errors,value->{});}
    CoalescingJsonWriter(JsonDiskFile disk,Executor executor,Consumer<Exception> errors,java.util.function.LongConsumer timing){this.disk=disk;this.executor=executor;this.errors=errors;this.timing=timing;}
    synchronized void submit(JSONObject snapshot){
        pending=new Job(revision.incrementAndGet(),snapshot);
        if(!scheduled){scheduled=true;executor.execute(this::drain);}
    }
    void writeSync(JSONObject snapshot,boolean replaceRecovery) throws IOException {
        revision.incrementAndGet();
        synchronized(disk){if(replaceRecovery)disk.writeReplacingRecovery(snapshot);else disk.write(snapshot);}
    }
    void afterPending(Runnable complete){executor.execute(()->{synchronized(disk){/* wait for any active disk commit */}complete.run();});}
    private void drain(){
        while(true){
            Job job;
            synchronized(this){job=pending;pending=null;if(job==null){scheduled=false;return;}}
            try {
                long start=System.nanoTime();
                synchronized(disk){if(job.revision==revision.get())disk.write(job.snapshot);}
                try{timing.accept((System.nanoTime()-start)/1000000);}catch(RuntimeException ignored){/* Telemetry must not invalidate a successful disk commit. */}
            }catch(Exception error){errors.accept(error);}
        }
    }
}
