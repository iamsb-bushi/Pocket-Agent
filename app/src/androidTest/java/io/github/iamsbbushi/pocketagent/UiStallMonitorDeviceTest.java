package io.github.iamsbbushi.pocketagent;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.json.JSONObject;
import java.io.File;
import java.nio.file.Files;
import java.lang.reflect.Field;
import static org.junit.Assert.*;

/** One deliberate 900 ms fixture, never a model/phone Agent task or a real recurrence claim. */
@RunWith(AndroidJUnit4.class)
public class UiStallMonitorDeviceTest {
    @Test public void foregroundWatchdogCapturesSyntheticBlockWithoutConversationText()throws Exception{
        assertFalse(PhoneAgentService.isRunning());
        long began=System.currentTimeMillis();
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            // Let a fresh foreground heartbeat be dispatched before the one deliberate block.
            Thread.sleep(500);
            scenario.onActivity(a->{try{
                Field field=MainActivity.class.getDeclaredField("uiStalls");field.setAccessible(true);UiStallMonitor monitor=(UiStallMonitor)field.get(a);
                try(UiStallMonitor.Scope ignored=monitor.section("synthetic_test_block")){Thread.sleep(900);}
            }catch(Exception e){throw new AssertionError(e);}});
            File file=new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getFilesDir(),"diagnostics/ui-stalls.jsonl");
            long deadline=System.currentTimeMillis()+5000;boolean found=false;
            while(!found&&System.currentTimeMillis()<deadline){
                if(file.isFile())for(String line:Files.readAllLines(file.toPath())){
                    JSONObject event=new JSONObject(line);
                    if(event.optLong("timestamp_ms")<began||!"main_stall".equals(event.optString("type"))||!"synthetic_test_block".equals(event.optString("stage")))continue;
                    assertTrue(event.getLong("pending_ms")>=500);assertTrue(event.getJSONArray("stack").toString().contains("UiStallMonitorDeviceTest"));
                    assertFalse(event.has("content"));assertFalse(event.has("prompt"));assertFalse(event.has("session"));found=true;
                }
                if(!found)Thread.sleep(100);
            }
            assertTrue("Foreground main-thread stall must produce a local stack record",found);
            assertTrue(file.length()<=UiDiagnosticFile.LIMIT);
        }
    }
}
