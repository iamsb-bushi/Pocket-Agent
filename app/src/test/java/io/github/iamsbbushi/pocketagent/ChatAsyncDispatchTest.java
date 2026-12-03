package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Offline prerequisite used by sendMessage: callback observes persisted user/reply entries. */
public class ChatAsyncDispatchTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void completionHappensAfterBothTurnEntriesAndLatestSelectionPersist()throws Exception{
        File file=new File(temp.getRoot(),"chat.json");ChatStore store=new ChatStore(file);ChatStore.Conversation chat=store.create("big-pickle",false);
        chat.add("user","offline dispatch fixture");chat.add("assistant","").runtimeStatus="pending save";
        CountDownLatch completed=new CountDownLatch(1);AtomicReference<String> written=new AtomicReference<>();AtomicReference<Exception> error=new AtomicReference<>();
        store.saveAsync(()->{try{written.set(new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));}catch(Exception e){error.set(e);}finally{completed.countDown();}});
        assertTrue(completed.await(10,TimeUnit.SECONDS));assertNull(error.get());assertTrue(written.get().contains("offline dispatch fixture"));assertTrue(written.get().contains("pending save"));assertEquals("",store.storageError);
    }
    @Test public void damagedStoreReportsFailureWithoutSilentlyWritingOverIt()throws Exception{
        File file=new File(temp.getRoot(),"chat.json");Files.write(file.toPath(),"broken".getBytes(StandardCharsets.UTF_8));ChatStore store=new ChatStore(file);
        assertFalse(store.storageError.isEmpty());CountDownLatch finished=new CountDownLatch(1);store.saveAsync(finished::countDown);assertTrue(finished.await(1,TimeUnit.SECONDS));assertEquals("broken",new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8));
    }
}
