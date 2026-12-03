package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Real Android UI actions against synthetic chats; intercept dispatch before any model request. */
@RunWith(AndroidJUnit4.class)
public final class MessageResendDeviceTest {
    private static final String DRAFT = "UNSENT_DRAFT_FIXTURE";
    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final ChatStore store = ChatStore.get(app);
    private final Prefs prefs = new Prefs(app);
    private final LinkedBlockingQueue<Intent> launches = new LinkedBlockingQueue<>();

    @Test public void latestReplyRetryUsesOriginalUserTextAndReplacesBothMessages() throws Exception {
        String previous = store.current().id;
        ChatStore.Conversation chat = createFixture();
        ChatStore.Turn old = complete(chat, "USER_TO_KEEP", "OLD_FAILED_REPLY");
        old.reply().status = "error"; old.reply().error = "synthetic fixture";
        store.save();
        MainActivity.setTurnStarterForTest((context, intent) -> launches.add(intent));
        try (ActivityScenario<MainActivity> scenario = ActivityReady.launch()) {
            clickRow(scenario, "message-resend:", old.reply().id);
            Intent sent = awaitLaunch();
            assertEquals("USER_TO_KEEP", sent.getStringExtra("prompt"));
            assertTrue(launches.isEmpty());
            assertEquals(2, chat.entries.size());
            assertNull(chat.entry(old.user().id)); assertNull(chat.entry(old.reply().id));
            assertNotNull(chat.entry(sent.getStringExtra("entry")));
            assertEquals("", chat.sessionId);
            assertEquals("", RevisedConversationContext.beforeReply(chat, sent.getStringExtra("entry")));
            assertDraft(scenario, chat);
            ChatStore.Conversation cold = new ChatStore(new File(app.getFilesDir(), "conversations.json")).find(chat.id);
            assertNotNull(cold); assertEquals(2, cold.entries.size());
            assertEquals(sent.getStringExtra("entry"), cold.entries.get(1).id);
            assertFalse(PhoneAgentService.isRunning());
        } finally { cleanup(chat, previous); }
    }

    @Test public void editOlderTurnConfirmsRollbackAndSendsOnlyEditedPromptPlusEarlierContext() throws Exception {
        String previous = store.current().id;
        ChatStore.Conversation chat = createFixture();
        ChatStore.Turn prefix = complete(chat, "KEEP_QUESTION", "KEEP_REPLY");
        ChatStore.Turn target = complete(chat, "OLD_QUESTION", "OLD_REPLY");
        ChatStore.Turn tail = complete(chat, "LATER_QUESTION", "LATER_REPLY");
        ChatAttachment attachment = new AttachmentStore(AppStorage.workspace(app)).importFile(chat.id,
                "fixture-retry.txt", "text/plain", new ByteArrayInputStream("synthetic".getBytes(StandardCharsets.UTF_8)), List.of());
        target.user().attachments.add(attachment); store.save();
        MainActivity.setTurnStarterForTest((context, intent) -> launches.add(intent));
        try (ActivityScenario<MainActivity> scenario = ActivityReady.launch()) {
            clickRow(scenario, "message-resend:", target.user().id);
            assertNotNull(waitText("回到这一轮并重试？"));
            clickText("取消");
            assertEquals(6, chat.entries.size()); assertTrue(launches.isEmpty());

            clickRow(scenario, "message-actions:", target.reply().id);
            clickText("编辑并重发");
            AccessibilityNodeInfo input = waitText("OLD_QUESTION");
            assertEquals("android.widget.EditText", input.getClassName().toString());
            assertTrue(waitText("同时发送原附件（1 个）").isChecked());
            Bundle value = new Bundle(); value.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "EDITED_QUESTION");
            assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, value));
            clickText("回退并发送");

            Intent sent = awaitLaunch(); String replyId = sent.getStringExtra("entry");
            assertEquals("EDITED_QUESTION", sent.getStringExtra("prompt"));
            assertEquals(4, chat.entries.size());
            assertSame(prefix.user(), chat.entries.get(0)); assertSame(prefix.reply(), chat.entries.get(1));
            assertNull(chat.entry(target.user().id)); assertNull(chat.entry(target.reply().id));
            assertNull(chat.entry(tail.user().id)); assertNull(chat.entry(tail.reply().id));
            assertEquals(attachment.id, chat.entries.get(2).attachments.get(0).id);
            String history = RevisedConversationContext.beforeReply(chat, replyId);
            assertTrue(history.contains("KEEP_QUESTION")); assertTrue(history.contains("KEEP_REPLY"));
            for (String omitted : List.of("OLD_QUESTION", "OLD_REPLY", "LATER_QUESTION", "LATER_REPLY", "EDITED_QUESTION"))
                assertFalse(omitted, history.contains(omitted));
            assertDraft(scenario, chat);
            assertTrue(launches.isEmpty()); assertFalse(PhoneAgentService.isRunning());
        } finally { cleanup(chat, previous); }
    }

    private ChatStore.Conversation createFixture() {
        ChatStore.Conversation chat = store.create(ModelRegistry.all().get(0).id, false);
        chat.rename("RETRY_UI_FIXTURE");
        chat.sessionId = "ses_syntheticRetryFixture123";
        prefs.saveDraft(chat.id, DRAFT);
        return chat;
    }

    private static ChatStore.Turn complete(ChatStore.Conversation chat, String text, String response) {
        ChatStore.Turn turn = chat.addTurn(text, List.of());
        turn.reply().status = "complete"; turn.reply().content = response;
        return turn;
    }

    private void cleanup(ChatStore.Conversation chat, String previous) throws Exception {
        MainActivity.setTurnStarterForTest(null);
        if (store.find(chat.id) != null) store.delete(chat.id);
        prefs.clearConversationState(chat.id);
        if (store.find(previous) != null) store.select(previous);
    }

    private Intent awaitLaunch() throws Exception {
        Intent sent = launches.poll(12, TimeUnit.SECONDS);
        assertNotNull("No replacement turn was dispatched", sent);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        return sent;
    }

    private void assertDraft(ActivityScenario<MainActivity> scenario, ChatStore.Conversation chat) {
        scenario.onActivity(activity -> assertEquals(DRAFT, ((EditText)activity.findViewById(R.id.chatInput)).getText().toString()));
        assertEquals(DRAFT, prefs.draft(chat.id));
    }

    private static void clickRow(ActivityScenario<MainActivity> scenario, String tag, String id) {
        scenario.onActivity(activity -> {
            View action = activity.findViewById(R.id.chatMessages).findViewWithTag(tag + id);
            assertNotNull("Message control not found", action);
            assertTrue(action.performClick());
        });
    }

    private static AccessibilityNodeInfo waitText(String expected) throws Exception {
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            AccessibilityNodeInfo root = InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
            if (root != null) for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(expected))
                if (expected.contentEquals(node.getText())) return node;
            Thread.sleep(65);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("UI text not found: " + expected);
    }

    private static void clickText(String text) throws Exception {
        AccessibilityNodeInfo node = waitText(text);
        for (int depth = 0; node != null && depth < 4; depth++, node = node.getParent())
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        fail("Could not click: " + text);
    }
}
