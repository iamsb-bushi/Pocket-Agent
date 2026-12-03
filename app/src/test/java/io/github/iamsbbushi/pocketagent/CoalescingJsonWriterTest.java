package io.github.iamsbbushi.pocketagent;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public final class CoalescingJsonWriterTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static class Manual implements Executor {
        final List<Runnable> tasks=new ArrayList<>();
        public void execute(Runnable task){tasks.add(task);}
        void drain(){while(!tasks.isEmpty())tasks.remove(0).run();}
    }
    @Test public void burstKeepsOnlyLatestPendingSnapshot() throws Exception {
        JsonDiskFile disk=new JsonDiskFile(new File(temp.getRoot(),"chat.json"));Manual executor=new Manual();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,executor,error->{throw new AssertionError(error);});
        for(int i=0;i<1000;i++)writer.submit(new JSONObject().put("n",i));
        assertEquals(1,executor.tasks.size());executor.drain();assertEquals(999,disk.read().getInt("n"));
    }
    @Test public void syncMutationInvalidatesStaleQueuedHistory() throws Exception {
        File path=new File(temp.getRoot(),"chat.json");JsonDiskFile disk=new JsonDiskFile(path);Manual executor=new Manual();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,executor,error->{throw new AssertionError(error);});
        writer.submit(new JSONObject().put("content","old secret"));writer.writeSync(new JSONObject().put("content","edited"),true);
        executor.drain();assertEquals("edited",disk.read().getString("content"));
        java.nio.file.Files.write(path.toPath(),"broken".getBytes());assertEquals("edited",disk.read().getString("content"));
    }
    @Test public void laterAsyncSnapshotFollowsSyncCommit() throws Exception {
        JsonDiskFile disk=new JsonDiskFile(new File(temp.getRoot(),"chat.json"));Manual executor=new Manual();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,executor,error->{throw new AssertionError(error);});
        writer.submit(new JSONObject().put("n",1));writer.writeSync(new JSONObject().put("n",2),false);
        writer.submit(new JSONObject().put("n",3));executor.drain();assertEquals(3,disk.read().getInt("n"));
    }
    @Test public void diskLockDoesNotBlockSubmissionAndLatestWins() throws Exception {
        JsonDiskFile disk=new JsonDiskFile(new File(temp.getRoot(),"chat.json"));ExecutorService worker=Executors.newSingleThreadExecutor();
        CountDownLatch entered=new CountDownLatch(1);AtomicReference<Throwable> failure=new AtomicReference<>();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,r->worker.execute(()->{entered.countDown();r.run();}),failure::set);
        try {
            synchronized(disk){writer.submit(new JSONObject().put("n",1));assertTrue(entered.await(2,TimeUnit.SECONDS));writer.submit(new JSONObject().put("n",2));}
            worker.submit(()->{}).get(5,TimeUnit.SECONDS);assertNull(failure.get());assertEquals(2,disk.read().getInt("n"));
        }finally{worker.shutdownNow();}
    }
    @Test public void jsonEncodingOccursOnWorkerNotSubmittingThread() throws Exception {
        JsonDiskFile disk=new JsonDiskFile(new File(temp.getRoot(),"chat.json"));ExecutorService worker=Executors.newSingleThreadExecutor();
        Thread owner=Thread.currentThread();AtomicReference<Thread> encoded=new AtomicReference<>();
        JSONObject value=new JSONObject(){@Override public String toString(){encoded.set(Thread.currentThread());return "{\"n\":42}";}};
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,worker,error->{throw new AssertionError(error);});
        try{writer.submit(value);worker.submit(()->{}).get(5,TimeUnit.SECONDS);assertNotSame(owner,encoded.get());assertEquals(42,disk.read().getInt("n"));}finally{worker.shutdownNow();}
    }
    @Test public void diskErrorIsReportedAndDrainCanRunAgain() throws Exception {
        JsonDiskFile disk=new JsonDiskFile(temp.newFolder("not-a-file"));Manual executor=new Manual();List<Exception> errors=new ArrayList<>();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,executor,errors::add);
        writer.submit(new JSONObject().put("n",1));executor.drain();assertEquals(1,errors.size());
        writer.submit(new JSONObject().put("n",2));executor.drain();assertEquals(2,errors.size());
    }
    @Test public void finalCallbackRunsAfterPendingCommit() throws Exception {
        JsonDiskFile disk=new JsonDiskFile(new File(temp.getRoot(),"chat.json"));Manual executor=new Manual();List<String> completed=new ArrayList<>();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,executor,error->{throw new AssertionError(error);});
        writer.submit(new JSONObject().put("n",9));writer.afterPending(()->{try{completed.add("saved="+disk.read().getInt("n"));}catch(Exception error){throw new AssertionError(error);}});
        assertTrue(completed.isEmpty());executor.drain();assertEquals(List.of("saved=9"),completed);
    }
    @Test public void telemetryExceptionDoesNotTurnSuccessfulCommitIntoStorageFailure()throws Exception {
        JsonDiskFile disk=new JsonDiskFile(new File(temp.getRoot(),"chat.json"));Manual executor=new Manual();AtomicReference<Exception> failure=new AtomicReference<>();
        CoalescingJsonWriter writer=new CoalescingJsonWriter(disk,executor,failure::set,ms->{throw new RuntimeException("diagnostics fixture");});
        writer.submit(new JSONObject().put("value","committed"));executor.drain();assertNull(failure.get());assertEquals("committed",disk.read().getString("value"));
    }
}
