package io.github.iamsbbushi.pocketagent;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public final class MessageRetryTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private File path() { return new File(temporary.getRoot(), "conversations.json"); }

    private static ChatStore.Turn turn(ChatStore.Conversation chat, String prompt, String answer) {
        ChatStore.Turn turn = chat.addTurn(prompt, List.of());
        turn.reply().content = answer;
        turn.reply().status = "complete";
        return turn;
    }

    @Test public void retryOfReplyReusesUserPromptAndReplacesBothRows() throws Exception {
        ChatStore store = new ChatStore(path());
        ChatStore.Conversation chat = store.create("big-pickle", false);
        chat.sessionId = "ses_nativeBeforeRetry123";
        chat.title = "旧自动标题"; chat.titleSource = "ai";
        ChatStore.Turn old = turn(chat, "Original user request", "Answer must not be used as the prompt");
        old.reply().status = "error"; old.reply().tools.add("old tool log");
        store.save();

        ChatStore.RetryTarget target = store.retryTarget(chat.id, old.reply().id);
        assertEquals(store.retryTarget(chat.id, old.user().id), target);
        assertEquals(0, target.laterCount());
        assertEquals("Original user request", target.prompt());
        ChatStore.SavedRetry saved = store.saveRetry(target, target.prompt(), target.attachments());
        // UI doesn't observe an intermediate half-replaced turn; the disk is committed first.
        assertSame(old.reply(), chat.entries.get(1));
        assertEquals(saved.turn().reply().id, new ChatStore(path()).current().entries.get(1).id);
        store.save(); // an export or stale background save cannot overwrite the new pair
        assertEquals(saved.turn().reply().id, new ChatStore(path()).current().entries.get(1).id);
        store.publishRetry(saved);
        assertEquals(2, chat.entries.size());
        assertNull(chat.entry(old.user().id)); assertNull(chat.entry(old.reply().id));
        assertEquals("Original user request", chat.entries.get(0).content);
        ChatStore.Entry next = chat.entries.get(1);
        assertEquals(chat.entries.get(0).id, next.replyTo);
        assertEquals("running", next.status);
        assertEquals("", next.content);
        assertTrue(next.tools.isEmpty());
        assertEquals("", chat.sessionId);
        assertEquals(List.of("ses_nativeBeforeRetry123"), chat.retiredSessions);
        assertEquals("", RevisedConversationContext.beforeReply(chat, next.id));
        assertEquals("pending", chat.titleSource);
    }

    @Test public void olderEditKeepsOnlyPrefixForModelAndPreservesAttachmentsDraftAndOtherChats() throws Exception {
        ChatStore store = new ChatStore(path());
        ChatStore.Conversation other = store.create("big-pickle", false);
        turn(other, "Unrelated", "Unchanged");
        ChatStore.Conversation chat = store.create("big-pickle", false);
        chat.rename("手工标题"); chat.setMode(AgentMode.WORK);
        ChatStore.Turn prefix = turn(chat, "PREFIX_USER", "PREFIX_REPLY");
        ChatStore.Turn old = turn(chat, "REMOVED_USER", "REMOVED_REPLY");
        ChatStore.Turn later = turn(chat, "LATER_USER", "LATER_REPLY");
        ChatAttachment attachment = new ChatAttachment("a", "input.txt", "uploads/a.txt", "text/plain",1,"0".repeat(64));
        ChatAttachment draft = new ChatAttachment("b", "draft.txt", "uploads/b.txt", "text/plain",1,"1".repeat(64));
        old.user().attachments.add(attachment); chat.draftAttachments.add(draft); store.save();
        String otherBefore = other.toJson().toString();

        ChatStore.RetryTarget target = store.retryTarget(chat.id, old.user().id);
        assertEquals(2, target.laterCount());
        ChatStore.SavedRetry saved = store.saveRetry(target, "EDITED_PROMPT", target.attachments());
        store.publishRetry(saved);
        assertEquals(4, chat.entries.size());
        assertSame(prefix.user(), chat.entries.get(0)); assertSame(prefix.reply(), chat.entries.get(1));
        assertNull(chat.entry(old.user().id)); assertNull(chat.entry(old.reply().id));
        assertNull(chat.entry(later.user().id)); assertNull(chat.entry(later.reply().id));
        assertEquals("EDITED_PROMPT", saved.turn().user().content);
        assertTrue(saved.turn().user().contentEdited);
        assertEquals(List.of(attachment), saved.turn().user().attachments);
        assertEquals(List.of(draft), chat.draftAttachments);
        assertEquals("手工标题", chat.title); assertEquals(AgentMode.WORK, chat.mode());
        String history = RevisedConversationContext.beforeReply(chat, saved.turn().reply().id);
        assertTrue(history.contains("PREFIX_USER")); assertTrue(history.contains("PREFIX_REPLY"));
        for (String removed : List.of("REMOVED_USER", "REMOVED_REPLY", "LATER_USER", "LATER_REPLY", "EDITED_PROMPT"))
            assertFalse(removed, history.contains(removed));
        assertEquals(otherBefore, new ChatStore(path()).find(other.id).toJson().toString());
        // Cold load through the recovery copy must not bring the replaced branch back.
        Files.write(path().toPath(), "broken primary".getBytes(StandardCharsets.UTF_8));
        ChatStore.Conversation recovered = new ChatStore(path()).current();
        assertEquals(saved.turn().reply().id, recovered.entries.get(3).id);
        assertNull(recovered.entry(old.reply().id)); assertNull(recovered.entry(later.reply().id));
    }

    @Test public void failedWriteOrOversizedPrefixLeavesBothSidesAndOldSessionIntact() throws Exception {
        ChatStore store = new ChatStore(path());
        ChatStore.Conversation chat = store.create("big-pickle", false);
        chat.sessionId = "ses_preserveOriginal123";
        ChatStore.Turn prefix = turn(chat, "x".repeat(RevisedConversationContext.MAX_CHARS), "prior reply");
        ChatStore.Turn old = turn(chat, "request", "original reply");
        store.save();
        String before = chat.toJson().toString();
        ChatStore.RetryTarget target = store.retryTarget(chat.id, old.user().id);
        assertThrows(IOException.class, () -> store.saveRetry(target, "edit", List.of()));
        assertEquals(before, chat.toJson().toString());
        assertEquals(before, new ChatStore(path()).current().toJson().toString());

        prefix.user().content = "short prefix"; store.save(); before = chat.toJson().toString();
        Files.createDirectory(new File(path()+".next").toPath());
        assertThrows(IOException.class, () -> store.saveRetry(target, "edit", List.of()));
        assertEquals(before, chat.toJson().toString());
        assertEquals(before, new ChatStore(path()).current().toJson().toString());
    }

    @Test public void rejectsRunningOrStaleTargetAndDoesNotPairAnOrphanWithAnotherUser() throws Exception {
        ChatStore store = new ChatStore(path());
        ChatStore.Conversation chat = store.create("big-pickle", false);
        ChatStore.Turn first = turn(chat, "first", "answer1");
        ChatStore.Turn second = turn(chat, "second", "answer2");
        ChatStore.RetryTarget stale = store.retryTarget(chat.id, second.reply().id);
        second.reply().status = "running";
        assertThrows(IllegalStateException.class, () -> store.retryTarget(chat.id, second.user().id));
        second.reply().status = "complete";
        store.editMessage(chat.id, second.user().id, 0, false, "changed", false);
        assertThrows(IllegalStateException.class, () -> store.saveRetry(stale, "stale edit", List.of()));
        store.deleteMessage(chat.id, first.reply().id, 0, true);
        store.deleteMessage(chat.id, second.user().id, 1, true);
        assertSame(first.user(), chat.entries.get(0));
        // second.reply is now visually next to the first user, but its explicit binding blocks a wrong retry.
        assertThrows(IllegalArgumentException.class, () -> store.retryTarget(chat.id, second.reply().id));
    }

    @Test public void legacyAdjacentReplyRemainsRetryableWithoutMigration() throws Exception {
        ChatStore store = new ChatStore(path());
        ChatStore.Conversation chat = store.create("big-pickle", false);
        chat.add("user", "legacy question");
        ChatStore.Entry reply = chat.add("assistant", "legacy answer"); reply.status = "complete";
        store.save();
        ChatStore loaded = new ChatStore(path());
        assertEquals("legacy question", loaded.retryTarget(chat.id, reply.id).prompt());
    }
}
