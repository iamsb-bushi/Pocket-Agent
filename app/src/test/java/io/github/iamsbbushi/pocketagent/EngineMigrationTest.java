package io.github.iamsbbushi.pocketagent;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class EngineMigrationTest {
    @Test public void legacySessionIsRetainedAndContextDetachedOnlyOnce()throws Exception {
        ChatStore.Conversation c=new ChatStore.Conversation();c.id="chat";c.title="History";c.modelId="big-pickle";
        c.sessionId="ses_legacy1234";c.add("user","preserve me");c.add("assistant","real old reply").status="complete";
        assertTrue(c.prepareEngine("2.2.6"));assertEquals("",c.sessionId);assertTrue(c.contextRebuild);
        assertEquals(java.util.List.of("ses_legacy1234"),c.retiredSessions);
        assertFalse(c.prepareEngine("2.2.6"));assertEquals(2,c.entries.size());
        c.add("user","new request");ChatStore.Entry reply=c.add("assistant","");
        assertTrue(RevisedConversationContext.beforeReply(c,reply.id).contains("preserve me"));
        c.sessionId="ses_v2new1234";c.sessionEngine="2.2.6";c.contextRebuild=false;
        ChatStore.Conversation saved=ChatStore.Conversation.from(c.toJson());
        assertEquals("2.2.6",saved.sessionEngine);assertFalse(saved.prepareEngine("2.3.0"));
        assertEquals("ses_v2new1234",saved.sessionId);assertEquals("",RevisedConversationContext.beforeReply(saved,reply.id));
    }
    @Test public void missingProvenanceInAnOldFileDefaultsToV1WithoutDeletingVisibleMessages()throws Exception {
        JSONObject old=new JSONObject("{\"id\":\"chat\",\"session\":\"ses_legacy1234\",\"messages\":[{\"role\":\"user\",\"content\":\"history\"}]}");
        ChatStore.Conversation c=ChatStore.Conversation.from(old);assertEquals("1.18.34",c.sessionEngine);
        assertTrue(c.prepareEngine("2.2.6"));assertEquals("history",c.entries.get(0).content);
    }
}
