package io.github.iamsbbushi.pocketagent;
import org.json.JSONObject;
import java.util.LinkedHashMap;
import org.junit.Test;
import static org.junit.Assert.*;

public class ToolActivityTest {
    private JSONObject part(String id,String status)throws Exception{return new JSONObject().put("id","part-"+id).put("callID",id).put("tool","read").put("state",new JSONObject().put("status",status));}
    @Test public void lifecycleUsesOneCardAndTerminalCannotBeResurrected()throws Exception{
        LinkedHashMap<String,ToolActivity> calls=new LinkedHashMap<>();
        assertTrue(ToolActivity.update(calls,part("a","pending"),1));assertTrue(ToolActivity.update(calls,part("a","running"),2));
        assertFalse(ToolActivity.update(calls,part("a","running"),3));assertEquals(1,calls.size());
        assertTrue(ToolActivity.update(calls,part("a","completed"),4));assertFalse(ToolActivity.update(calls,part("a","running"),5));
        assertEquals("已完成",calls.get("a").label());assertEquals(4,calls.get("a").ended);
    }
    @Test public void sameNameDifferentCallsAndActivePriorityArePreserved()throws Exception{
        LinkedHashMap<String,ToolActivity> calls=new LinkedHashMap<>();ToolActivity.update(calls,part("active","running"),1);
        for(int i=0;i<100;i++)ToolActivity.update(calls,part(""+i,"completed"),2);
        assertEquals(101,calls.size());assertEquals(8,ToolActivity.visible(calls).size());
        assertEquals("active",ToolActivity.visible(calls).get(0).id);
    }
    @Test public void persistedCardRoundTripsWithoutArgumentsOrResults()throws Exception{
        LinkedHashMap<String,ToolActivity> calls=new LinkedHashMap<>();ToolActivity.update(calls,part("a","error"),5);
        ToolActivity t=ToolActivity.from(calls.get("a").toJson());assertEquals("失败",t.label());assertEquals("a",t.id);assertFalse(t.active());
    }
    @Test public void missingOrUnknownLifecycleDoesNotInventRunningState()throws Exception{
        LinkedHashMap<String,ToolActivity> calls=new LinkedHashMap<>();assertFalse(ToolActivity.update(calls,new JSONObject(),1));
        assertFalse(ToolActivity.update(calls,part("a","made-up"),1));assertTrue(calls.isEmpty());
    }
}
