package io.github.iamsbbushi.pocketagent;
import android.os.Bundle;
import android.os.StrictMode;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.lang.reflect.*;
import java.nio.file.Files;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

/** Deferred: never run while the user's real foreground task is active. No model request. */
@RunWith(AndroidJUnit4.class)
public final class ChatPerformanceDeviceTest {
    @Test public void collapsedLogsStayEmptyAndExpandedLogsAreBounded() throws Exception {
        assertFalse("User task must finish before acceptance",PhoneAgentService.isRunning());
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            scenario.onActivity(activity->{
                try {
                    Field chatField=MainActivity.class.getDeclaredField("conversation");chatField.setAccessible(true);
                    Field rowsField=MainActivity.class.getDeclaredField("rows");rowsField.setAccessible(true);
                    Method render=MainActivity.class.getDeclaredMethod("renderConversation",boolean.class);render.setAccessible(true);
                    Object original=chatField.get(activity);ChatStore.Conversation fixture=new ChatStore.Conversation();
                    fixture.id="isolated-ui-perf";fixture.title="性能验收";fixture.modelId=DeepSeekProvider.FLASH;
                    ChatStore.Entry reply=fixture.add("assistant","short answer");reply.status="complete";reply.reasoning="r".repeat(60320);
                    for(int i=0;i<400;i++)reply.tools.add("tool "+i+" "+"x".repeat(1000));
                    try {
                        chatField.set(activity,fixture);long started=System.nanoTime();render.invoke(activity,true);
                        Object row=((Map<?,?>)rowsField.get(activity)).get(reply.id);
                        TextView detail=text(row,"toolDetail"),reasoning=text(row,"reasoningDetail");
                        assertEquals(0,detail.length());assertEquals(0,reasoning.length());
                        for(int i=0;i<30;i++)render.invoke(activity,false);
                        assertEquals(0,detail.length());text(row,"toolToggle").performClick();
                        assertTrue(detail.length()>0);assertTrue(detail.length()<=TextPages.LIMIT+1);
                        text(row,"reasoningToggle").performClick();assertTrue(reasoning.length()<=TextPages.LIMIT+1);
                        Bundle report=new Bundle();report.putString("stream","UI_PERF fixture_tools_chars>400000 repeated_renders=30 elapsed_ms="+(System.nanoTime()-started)/1000000+" collapsed_text=0 expanded_limit="+TextPages.LIMIT+"\n");
                        InstrumentationRegistry.getInstrumentation().sendStatus(2,report);
                    }finally{chatField.set(activity,original);render.invoke(activity,true);}
                }catch(Exception error){throw new AssertionError(error);}
            });
        }
    }
    @Test public void asyncSnapshotDoesNotDoDiskIoOnMainThread() throws Exception {
        assertFalse("User task must finish before acceptance",PhoneAgentService.isRunning());
        File root=new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(),"chat-perf-"+UUID.randomUUID());assertTrue(root.mkdirs());
        File file=new File(root,"chat.json");ChatStore store=new ChatStore(file);ChatStore.Conversation chat=store.create(DeepSeekProvider.FLASH,false);
        chat.add("assistant","fixture".repeat(60000)).status="complete";AtomicInteger violations=new AtomicInteger();
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                StrictMode.ThreadPolicy previous=StrictMode.getThreadPolicy();
                try {
                    StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyListener(Runnable::run,v->violations.incrementAndGet()).build());
                    store.saveAsync();
                }finally{StrictMode.setThreadPolicy(previous);}
            });
            long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while(file.length()<300000&&System.nanoTime()<deadline)Thread.sleep(25);
            assertTrue(file.length()>300000);assertEquals(0,violations.get());assertEquals("",store.storageError);
        }finally{
            // Wait for writer completion before deleting only this private test directory.
            store.save();
            try(java.util.stream.Stream<java.nio.file.Path> paths=Files.walk(root.toPath())){
                for(java.nio.file.Path p:paths.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(p);
            }
        }
    }
    private TextView text(Object row,String name) throws Exception {Field field=row.getClass().getDeclaredField(name);field.setAccessible(true);return (TextView)field.get(row);}
}
