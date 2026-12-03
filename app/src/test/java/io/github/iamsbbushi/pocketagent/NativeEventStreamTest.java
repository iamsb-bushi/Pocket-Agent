package io.github.iamsbbushi.pocketagent;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class NativeEventStreamTest {
    private JSONObject event(String type,JSONObject properties)throws Exception{return new JSONObject().put("type","phone_stream_event").put("token","test").put("sessionID","ses_A").put("event",new JSONObject().put("type",type).put("properties",properties));}
    private JSONObject part(String id,String type,String body)throws Exception{return new JSONObject().put("id",id).put("messageID","msg_A").put("sessionID","ses_A").put("type",type).put("text",body);}
    private void role(NativeEventStream stream,String role)throws Exception{stream.accept(event("message.updated",new JSONObject().put("info",new JSONObject().put("id","msg_A").put("role",role))));}
    private NativeEventStream.Update snapshot(NativeEventStream stream,String id,String type,String body)throws Exception{return stream.accept(event("message.part.updated",new JSONObject().put("part",part(id,type,body))));}
    private NativeEventStream.Update delta(NativeEventStream stream,String id,String body)throws Exception{return stream.accept(event("message.part.delta",new JSONObject().put("partID",id).put("messageID","msg_A").put("field","text").put("delta",body)));}
    @Test public void emitsRealPartialTextBeforeCompletedCliAndDoesNotRepeatIt()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");snapshot(stream,"p1","text","");
        assertEquals("你",delta(stream,"p1","你").snapshot());assertEquals("你好",delta(stream,"p1","好").snapshot());
        assertNull(stream.accept(new JSONObject().put("type","text").put("sessionID","ses_A").put("part",part("p1","text","你好"))).snapshot());
    }
    @Test public void shorterIntermediateSnapshotsDoNotEraseDeltas()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");snapshot(stream,"p1","text","");delta(stream,"p1","abc");
        assertNull(snapshot(stream,"p1","text","a").snapshot());assertEquals("abcd",delta(stream,"p1","d").snapshot());
    }
    @Test public void userTextAndReasoningAreNeverVisibleAnswerText()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");role(stream,"user");assertNull(snapshot(stream,"p1","text","private user text").snapshot());assertNull(delta(stream,"p1","x").snapshot());
        role(stream,"assistant");assertNull(snapshot(stream,"r1","reasoning","private reasoning").snapshot());assertNull(delta(stream,"r1","hidden").snapshot());
    }
    @Test public void rejectsWrongTokensAndOtherSessions()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");
        JSONObject record=event("message.part.updated",new JSONObject().put("part",part("p1","text","secret")));
        assertNull(stream.accept(new JSONObject(record.toString()).put("token","wrong")).snapshot());assertNull(stream.accept(record.put("sessionID","ses_B")).snapshot());
    }
    @Test public void multiplePartsAndSseAppendDeltaAreConsistent()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");assertEquals("A",snapshot(stream,"a","text","A").snapshot());
        assertEquals("A\n\nB",snapshot(stream,"b","text","B").snapshot());assertEquals("\n\nB",NativeEventStream.appended("A","A\n\nB"));
        try{NativeEventStream.appended("old","different");fail();}catch(java.io.IOException expected){}
    }
    @Test public void toolLifecycleTransitionsAreDeduplicatedAgainstCli()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");JSONObject p=part("tool1","tool","").put("tool","phone_get_screen").put("state",new JSONObject().put("status","running"));
        assertNotNull(stream.accept(event("message.part.updated",new JSONObject().put("part",p))).forwarded());
        p.getJSONObject("state").put("status","completed").put("output","real output");assertNotNull(stream.accept(event("message.part.updated",new JSONObject().put("part",p))).forwarded());
        assertNull(stream.accept(new JSONObject().put("type","tool_use").put("sessionID","ses_A").put("part",p)).forwarded());
    }
    @Test public void nativeErrorsAndLegacyNonTextEventsRemainAvailable()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");assertEquals("error",stream.accept(event("session.error",new JSONObject().put("error",new JSONObject().put("name","actual error")))).forwarded().getString("type"));
        assertNotNull(stream.accept(new JSONObject().put("type","step_finish")).forwarded());
    }
    @Test public void completedTextStillWorksWithoutPluginEvents()throws Exception{
        NativeEventStream stream=new NativeEventStream("test");assertEquals("legacy",stream.accept(new JSONObject("{\"type\":\"text\",\"part\":{\"text\":\"legacy\"}}")).snapshot());
    }
    @Test public void returnedReasoningHasASeparateDeduplicatedStreamNotAnswerText() throws Exception {
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");
        snapshot(stream,"r1","reasoning","");
        NativeEventStream.Update first=delta(stream,"r1","已返回思考");
        assertNull(first.snapshot());assertEquals("reasoning_snapshot",first.forwarded().getString("type"));
        assertEquals("已返回思考",first.forwarded().getString("text"));
        assertNull(snapshot(stream,"r1","reasoning","已").forwarded());
        assertNull(stream.accept(new JSONObject().put("type","reasoning").put("sessionID","ses_A").put("part",part("r1","reasoning","已返回思考"))).forwarded());
        assertEquals("answer only",snapshot(stream,"t1","text","answer only").snapshot());
        assertEquals("已返回思考\n\n第二步",snapshot(stream,"r2","reasoning","第二步").forwarded().getString("text"));
    }
    @Test public void reasoningNeverDecodesEncryptedMetadataOrAcceptsOtherUsersSessionsOrTokens() throws Exception {
        NativeEventStream stream=new NativeEventStream("test");role(stream,"user");
        assertNull(snapshot(stream,"r1","reasoning","user data").forwarded());
        role(stream,"assistant");JSONObject p=part("r2","reasoning","").put("metadata",new JSONObject().put("encrypted_content","opaque-not-text"));
        assertNull(stream.accept(event("message.part.updated",new JSONObject().put("part",p))).forwarded());
        JSONObject bad=event("message.part.updated",new JSONObject().put("part",part("r3","reasoning","other data")));
        assertNull(stream.accept(new JSONObject(bad.toString()).put("token","wrong")).forwarded());
        assertNull(stream.accept(bad.put("sessionID","ses_B")).forwarded());
    }
    @Test public void nativeTitleIsSessionMetadataNotAnswerAndRejectsWrongInfo() throws Exception {
        NativeEventStream stream=new NativeEventStream("test"); role(stream,"assistant");
        JSONObject p=new JSONObject().put("info",new JSONObject().put("id","ses_A").put("title","附件分析"));
        NativeEventStream.Update title=stream.accept(event("session.updated",p));
        assertNull(title.snapshot()); assertEquals("session_title",title.forwarded().getString("type"));
        assertEquals("附件分析",title.forwarded().getString("title"));
        assertNull(stream.accept(event("session.updated",p)).forwarded());
        p.getJSONObject("info").put("id","ses_B").put("title","private");
        assertNull(stream.accept(event("session.updated",p)).forwarded());
    }
    @Test public void requestPhasesAreAuthenticatedAndNotAnswerText() throws Exception {
        NativeEventStream stream=new NativeEventStream("test");
        JSONObject raw=event("phone.request",new JSONObject().put("phase","response_headers").put("status",200));
        NativeEventStream.Update u=stream.accept(raw);assertNull(u.snapshot());assertEquals("request_phase",u.forwarded().getString("type"));assertEquals(200,u.forwarded().getInt("http_status"));
        assertNull(stream.accept(new JSONObject(raw.toString()).put("token","wrong")).forwarded());
    }
    @Test public void actualNativeRetryDoesNotBecomeFakeReply()throws Exception {
        NativeEventStream stream=new NativeEventStream("test");NativeEventStream.Update u=stream.accept(event("session.status",new JSONObject().put("status",new JSONObject().put("type","retry").put("attempt",2))));
        assertNull(u.snapshot());assertEquals("retry",u.forwarded().getString("phase"));assertEquals(2,u.forwarded().getInt("attempt"));
    }
    @Test public void lateServerDeltasCannotDuplicateACompletedV2CliSnapshot()throws Exception {
        NativeEventStream stream=new NativeEventStream("test");role(stream,"assistant");
        assertEquals("complete",stream.accept(new JSONObject().put("type","text").put("sessionID","ses_A").put("part",part("p1","text","complete"))).snapshot());
        assertNull(delta(stream,"p1","com").snapshot());
        assertNull(snapshot(stream,"p1","text","complete").snapshot());
    }
}
