package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class MessageEditingTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private File path(){return new File(temp.getRoot(),"conversations.json");}
    private ChatStore fixture() {
        ChatStore store=new ChatStore(path());ChatStore.Conversation chat=store.create("big-pickle",false);
        chat.sessionId="ses_original1234";chat.rename("Original title");chat.setMode(AgentMode.WORK);
        chat.add("user","old user");ChatStore.Entry reply=chat.add("assistant","old answer");
        reply.status="complete";reply.reasoning="returned reasoning";reply.tools.add("actual past tool receipt");
        store.save();return store;
    }

    @Test public void userAssistantAndReasoningEditsPersistWithoutRegeneratingOtherMessages() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();String user=chat.entries.get(0).id,reply=chat.entries.get(1).id;
        assertTrue(store.editMessage(chat.id,user,0,false,"new user\n中文",true));
        assertEquals("old answer",chat.entry(reply).content);
        assertTrue(store.editMessage(chat.id,reply,0,false,"new answer",true));
        assertTrue(store.editMessage(chat.id,reply,1,true,"edited reasoning note",true));
        ChatStore.Conversation cold=new ChatStore(path()).current();
        assertEquals("new user\n中文",cold.entry(user).content);assertEquals("new answer",cold.entry(reply).content);
        assertEquals("edited reasoning note",cold.entry(reply).reasoning);assertTrue(cold.entry(reply).reasoningEdited);
        assertEquals(2,cold.entry(reply).revision);assertEquals("complete",cold.entry(reply).status);
        assertEquals("actual past tool receipt",cold.entry(reply).tools.get(0));
        assertEquals("Original title",cold.title);assertEquals("manual",cold.titleSource);assertEquals(AgentMode.WORK,cold.mode());
        assertEquals("big-pickle",cold.modelId);assertEquals(chat.id,cold.id);assertEquals(chat.id,store.selectedId);
        assertTrue(cold.contextRebuild);assertEquals("",cold.sessionId);assertEquals(1,cold.retiredSessions.size());
        assertEquals("ses_original1234",cold.retiredSessions.get(0));
    }

    @Test public void displayOnlyChangeKeepsNativeContextUntilExplicitRebuild() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry user=chat.entries.get(0);
        store.editMessage(chat.id,user.id,0,false,"display change",false);
        assertEquals("ses_original1234",chat.sessionId);assertFalse(chat.contextRebuild);assertTrue(chat.retiredSessions.isEmpty());
        store.editMessage(chat.id,user.id,1,false,"context change",true);
        assertTrue(chat.contextRebuild);assertEquals("",chat.sessionId);
    }

    @Test public void clearingReasoningLeavesAnswerAndToolEvidenceUntouched() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry reply=chat.entries.get(1);
        store.editMessage(chat.id,reply.id,0,true,"",true);
        assertEquals("",reply.reasoning);assertTrue(reply.reasoningEdited);assertEquals("old answer",reply.content);
        assertEquals(1,reply.tools.size());assertEquals("",new ChatStore(path()).current().entry(reply.id).reasoning);
    }

    @Test public void deletesOneRoleAtATimeAndNeverDeletesAttachmentFiles() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry user=chat.entries.get(0),reply=chat.entries.get(1);
        File attachment=temp.newFile("upload.bin");Files.write(attachment.toPath(),new byte[]{1,2,3});
        user.attachments.add(new ChatAttachment("fixture","file.bin","uploads/fixture/file.bin","application/octet-stream",3,"0".repeat(64)));
        store.save();store.deleteMessage(chat.id,user.id,0,true);
        assertNull(chat.entry(user.id));assertNotNull(chat.entry(reply.id));assertTrue(attachment.isFile());
        store.deleteMessage(chat.id,reply.id,0,true);
        assertEquals(0,new ChatStore(path()).current().entries.size());assertTrue(attachment.isFile());assertTrue(chat.contextRebuild);
    }

    @Test public void recoveryNeverResurrectsDeletedOrPreEditText() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();String user=chat.entries.get(0).id,reply=chat.entries.get(1).id;
        store.editMessage(chat.id,reply,0,false,"replacement only",true);store.deleteMessage(chat.id,user,0,true);
        Files.write(path().toPath(),"broken".getBytes(StandardCharsets.UTF_8));
        ChatStore recovered=new ChatStore(path());assertEquals("",recovered.storageError);
        assertNull(recovered.current().entry(user));assertEquals("replacement only",recovered.current().entry(reply).content);
    }

    @Test public void failedDiskWriteRollsBackMessageContextAndOrdering() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry reply=chat.entries.get(1);
        String before=chat.toJson().toString();Files.createDirectory(new File(path()+".next").toPath());
        assertThrows(IOException.class,()->store.editMessage(chat.id,reply.id,0,false,"must not commit",true));
        assertEquals(before,chat.toJson().toString());assertSame(reply,chat.entry(reply.id));
        assertThrows(IOException.class,()->store.deleteMessage(chat.id,reply.id,0,true));
        assertEquals(before,chat.toJson().toString());assertEquals(before,new ChatStore(path()).current().toJson().toString());
    }

    @Test public void staleDialogsRunningTurnsAndUserReasoningAreRejected() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry user=chat.entries.get(0),reply=chat.entries.get(1);
        assertThrows(IllegalArgumentException.class,()->store.editMessage(chat.id,user.id,0,true,"not model text",true));
        store.editMessage(chat.id,reply.id,0,false,"one edit",true);
        assertThrows(IllegalStateException.class,()->store.editMessage(chat.id,reply.id,0,false,"stale",true));
        assertThrows(IllegalStateException.class,()->store.deleteMessage(chat.id,reply.id,0,true));
        reply.status="running";
        assertThrows(IllegalStateException.class,()->store.editMessage(chat.id,user.id,0,false,"during generation",true));
        assertThrows(IllegalStateException.class,()->store.deleteMessage(chat.id,user.id,0,true));
    }

    @Test public void unchangedOrOversizedEditDoesNotDetachSession() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry user=chat.entries.get(0);
        assertFalse(store.editMessage(chat.id,user.id,0,false,user.content,true));
        assertThrows(IllegalArgumentException.class,()->store.editMessage(chat.id,user.id,0,false,"x".repeat(256001),true));
        assertEquals(0,user.revision);assertEquals("ses_original1234",chat.sessionId);assertFalse(chat.contextRebuild);
    }

    @Test public void laterExplicitSendUsesRevisedHistoryWithoutDuplicateCurrentRequestOrFakeReceipts() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();ChatStore.Entry user=chat.entries.get(0),reply=chat.entries.get(1);
        store.editMessage(chat.id,user.id,0,false,"edited question",true);
        store.editMessage(chat.id,reply.id,0,false,"edited answer",true);
        store.editMessage(chat.id,reply.id,1,true,"user reasoning annotation",true);
        chat.add("user","CURRENT_REQUEST_MARKER");ChatStore.Entry current=chat.add("assistant","");
        String context=RevisedConversationContext.beforeReply(chat,current.id);
        assertTrue(context.contains("edited question"));assertTrue(context.contains("edited answer"));assertTrue(context.contains("user reasoning annotation"));
        assertFalse(context.contains("old user"));assertFalse(context.contains("old answer"));assertFalse(context.contains("returned reasoning"));
        assertFalse(context.contains("actual past tool receipt"));assertFalse(context.contains("CURRENT_REQUEST_MARKER"));
        assertTrue(context.contains("user_edited_reasoning_note"));assertEquals("",chat.sessionId);
        // A later native session can be attached normally; no perpetual transcript reinjection.
        chat.sessionId="ses_newcontext123";chat.contextRebuild=false;
        assertEquals("",RevisedConversationContext.beforeReply(chat,current.id));
        assertEquals(2,chat.allSessionIds().size());
    }

    @Test public void deletedMessagesAndUneditedReasoningAreAbsentFromRebuiltHistory() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();String user=chat.entries.get(0).id;
        store.deleteMessage(chat.id,user,0,true);chat.add("user","new turn");ChatStore.Entry current=chat.add("assistant","");
        String history=RevisedConversationContext.beforeReply(chat,current.id);
        assertFalse(history.contains("old user"));assertFalse(history.contains("returned reasoning"));assertTrue(history.contains("old answer"));
    }

    @Test public void oversizedRebuildFailsRatherThanSilentlyDroppingHistory() throws Exception {
        ChatStore store=fixture();ChatStore.Conversation chat=store.current();chat.detachContext();
        chat.entries.get(0).content="x".repeat(RevisedConversationContext.MAX_CHARS);
        chat.add("user","new turn");ChatStore.Entry current=chat.add("assistant","");
        assertThrows(IOException.class,()->RevisedConversationContext.beforeReply(chat,current.id));
        assertTrue(chat.contextRebuild);assertEquals("",chat.sessionId);
    }

    @Test public void untouchedLegacyEntryDoesNotGainRevisionOrReasoningFields() throws Exception {
        JSONObject raw=new JSONObject("{\"id\":\"legacy\",\"role\":\"assistant\",\"content\":\"hello\",\"model\":\"big-pickle\",\"status\":\"complete\",\"error\":\"\",\"runtime_status\":\"\",\"tools\":[]}");
        JSONObject encoded=ChatStore.Entry.from(raw).toJson();assertEquals(raw.toString(),encoded.toString());
        assertFalse(encoded.has("reasoning"));assertFalse(encoded.has("revision"));
    }
}
