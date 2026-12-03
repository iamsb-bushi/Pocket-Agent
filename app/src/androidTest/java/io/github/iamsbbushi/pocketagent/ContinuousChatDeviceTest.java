package io.github.iamsbbushi.pocketagent;

import android.content.Intent;
import android.graphics.Bitmap;
import android.app.Instrumentation;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import android.widget.EditText;
import java.io.File;
import java.io.FileOutputStream;

/** Live acceptance: real free-model calls, native session continuation, Phone Use and history. */
@org.junit.Ignore("Requires explicit authorization, a paid DeepSeek key, and a real device task")
@RunWith(AndroidJUnit4.class)
public final class ContinuousChatDeviceTest {
    private ActivityScenario<MainActivity> scenario;
    private MainActivity activity;
    @Before public void launch() { scenario = ActivityReady.launch(); scenario.onActivity(value -> activity = value); }
    @After public void close() { if (scenario != null) scenario.close(); }
    private MainActivity getActivity() { return activity; }
    private Instrumentation getInstrumentation() { return InstrumentationRegistry.getInstrumentation(); }

    @Test
    public void testContinuousChatAndPhoneUse() throws Exception {
        MainActivity activity = getActivity();
        getInstrumentation().runOnMainSync(() -> {
            activity.findViewById(R.id.newChatButton).performClick();
            ChatStore.Conversation conversation = ChatStore.get(activity).current();
            conversation.modelId = DeepSeekProvider.FLASH;
            conversation.phoneMode = false;
            conversation.workspaceMode = false;
            ChatStore.get(activity).save();
        });
        ChatStore.Entry first = send("请记住我的暗号 POCKET7426，回复一句中文即可。");
        assertTrue("First live reply missing", first.content.contains("POCKET7426"));
        String session = ChatStore.get(activity).current().sessionId;
        assertTrue("No native OpenCode session", session.startsWith("ses_"));
        ChatStore.Entry second = send("我刚才告诉你的暗号是什么？只回复暗号。");
        assertEquals("POCKET7426", second.content.trim());
        assertEquals("Conversation started a new native session", session, ChatStore.get(activity).current().sessionId);
        getInstrumentation().runOnMainSync(() -> {
            ChatStore.get(activity).current().phoneMode = true;
            ChatStore.get(activity).save();
        });
        assertTrue("Phone Use permission is not enabled", PhoneController.isReady(activity));
        ChatStore.Entry phone = send("打开计算器，清空旧计算，计算 31 加 48，按等号后读取屏幕核对结果。请用中文简短回复。");
        assertTrue("No calculator result in reply", phone.content.contains("79"));
        assertTrue("No native phone tool execution", phone.tools.stream().anyMatch(line -> line.contains("phone_click")));
        assertTrue("No final screen inspection", phone.tools.stream().anyMatch(line -> line.contains("phone_get_screen")));
        getInstrumentation().runOnMainSync(() -> activity.startActivity(
                new Intent(activity, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
        Thread.sleep(1000);
        ChatStore.Entry recall = send("不要操作手机。你刚才帮我计算了哪道题，结果是多少？并且我的暗号是什么？用中文回复。");
        assertTrue("Lost phone-task context", recall.content.contains("31") && recall.content.contains("48") && recall.content.contains("79"));
        assertTrue("Lost earlier chat context", recall.content.contains("POCKET7426"));
        assertTrue("Explicit no-phone instruction ignored", recall.tools.stream().noneMatch(line -> line.startsWith("phone_")));
        assertEquals(session, ChatStore.get(activity).current().sessionId);
        ChatStore.get(activity).save();
        assertTrue("History file absent", new File(activity.getFilesDir(), "conversations.json").length() > 100);
        Bitmap screenshot = getInstrumentation().getUiAutomation().takeScreenshot();
        File output = new File(activity.getExternalFilesDir(null), "chatbox-v3.png");
        try (FileOutputStream stream = new FileOutputStream(output)) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream); }
        screenshot.recycle();
    }

    private ChatStore.Entry send(String prompt) throws Exception {
        MainActivity activity = getActivity();
        int before = ChatStore.get(activity).current().entries.size();
        getInstrumentation().runOnMainSync(() -> {
            ((EditText) activity.findViewById(R.id.chatInput)).setText(prompt);
            activity.findViewById(R.id.sendButton).performClick();
        });
        long deadline = System.currentTimeMillis() + 180000;
        final ChatStore.Entry[] reply = new ChatStore.Entry[1];
        while (System.currentTimeMillis() < deadline) {
            getInstrumentation().runOnMainSync(() -> {
                ChatStore.Conversation conversation = ChatStore.get(activity).current();
                if (conversation.entries.size() >= before + 2) {
                    ChatStore.Entry last = conversation.entries.get(before + 1);
                    if (!"running".equals(last.status) && !PhoneAgentService.isRunning()) reply[0] = last;
                }
            });
            if (reply[0] != null) break;
            Thread.sleep(500);
        }
        assertNotNull("Reply timed out: " + prompt, reply[0]);
        assertEquals("Model turn failed: " + reply[0].error, "complete", reply[0].status);
        return reply[0];
    }
}
