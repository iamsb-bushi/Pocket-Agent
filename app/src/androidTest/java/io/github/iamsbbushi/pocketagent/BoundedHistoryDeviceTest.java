package io.github.iamsbbushi.pocketagent;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.*;
import java.util.Map;
import android.view.View;
import android.os.Bundle;
import static org.junit.Assert.*;

/** One offline 70-message fixture, no model requests, no real history mutation. */
@RunWith(AndroidJUnit4.class)
public class BoundedHistoryDeviceTest {
    @Test public void largeHistoryIsBoundedAndEarlierMessagesRemainReachable()throws Exception{
        assertFalse(PhoneAgentService.isRunning());
        ChatStore.Conversation fixture=new ChatStore.Conversation();fixture.id="bounded-history-fixture";fixture.modelId=DeepSeekProvider.FLASH;fixture.title="历史分页验收";
        for(int i=0;i<70;i++){ChatStore.Entry e=fixture.add(i%2==0?"user":"assistant","message "+i+"\n"+"示例内容".repeat(100));e.status="complete";}
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            scenario.onActivity(a->{try{
                Field chat=MainActivity.class.getDeclaredField("conversation");chat.setAccessible(true);Object original=chat.get(a);
                Field rows=MainActivity.class.getDeclaredField("rows");rows.setAccessible(true);Method render=MainActivity.class.getDeclaredMethod("renderConversation",boolean.class);render.setAccessible(true);
                try{
                    chat.set(a,fixture);long began=System.nanoTime();render.invoke(a,true);
                    Map<?,?> map=(Map<?,?>)rows.get(a);assertEquals(16,map.size());assertTrue(map.containsKey(fixture.entries.get(69).id));
                    View older=a.getWindow().getDecorView().findViewWithTag("history-older");assertNotNull(older);older.performClick();
                    map=(Map<?,?>)rows.get(a);assertEquals(16,map.size());assertTrue(map.containsKey(fixture.entries.get(53).id));assertFalse(map.containsKey(fixture.entries.get(69).id));
                    View newer=a.getWindow().getDecorView().findViewWithTag("history-newer");assertNotNull(newer);newer.performClick();
                    assertTrue(((Map<?,?>)rows.get(a)).containsKey(fixture.entries.get(69).id));assertEquals(70,fixture.entries.size());
                    Object row=((Map<?,?>)rows.get(a)).get(fixture.entries.get(69).id);Field block=row.getClass().getDeclaredField("reasoningBlock");block.setAccessible(true);Object text=block.get(row);Field controls=text.getClass().getDeclaredField("controls");controls.setAccessible(true);assertNull("Folded detail must not allocate paging buttons",controls.get(text));
                    Bundle b=new Bundle();b.putString("stream","BOUNDED_HISTORY total=70 rows=16 older_newer_pass=true three_renders_ms="+(System.nanoTime()-began)/1000000+"\n");InstrumentationRegistry.getInstrumentation().sendStatus(2,b);
                }finally{chat.set(a,original);render.invoke(a,true);}
            }catch(Exception e){throw new AssertionError(e);}});
        }
    }
}
