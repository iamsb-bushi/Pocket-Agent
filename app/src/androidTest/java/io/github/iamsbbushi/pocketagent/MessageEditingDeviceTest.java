package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

/** Real dialogs with isolated synthetic messages. Never sends, invokes a model, or controls another app. */
@RunWith(AndroidJUnit4.class)
public final class MessageEditingDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    private void report(String value){Bundle status=new Bundle();status.putString("stream",value+"\n");InstrumentationRegistry.getInstrumentation().sendStatus(2,status);}

    private File coldFixture(){return new File(context().getCacheDir(),"message-edits-cold-290/conversations.json");}

    @Test public void writeEditedStateForColdStart() throws Exception {
        File file=coldFixture();assertTrue(file.getParentFile().isDirectory()||file.getParentFile().mkdirs());
        assertFalse("Clean up the previous isolated cold fixture first",file.exists());
        ChatStore isolated=new ChatStore(file);ChatStore.Conversation chat=isolated.create(DeepSeekProvider.FLASH,false);
        chat.sessionId="ses_offlineColdFixture1234";ChatStore.Entry user=chat.add("user","deleted cold user");
        ChatStore.Entry reply=chat.add("assistant","old cold answer");reply.status="complete";isolated.save();
        isolated.editMessage(chat.id,reply.id,0,false,"edited cold answer",true);
        isolated.editMessage(chat.id,reply.id,1,true,"edited cold thought annotation",true);
        isolated.deleteMessage(chat.id,user.id,0,true);
        assertEquals("",isolated.storageError);assertTrue(new File(file+".bak").isFile());
        report("MESSAGE_EDIT_COLD_WRITE_PASS isolated_store=true model_calls=0");
    }

    /** Run after an adb force-stop between the write and read methods. */
    @Test public void reloadEditedStateAfterColdStartAndRecover() throws Exception {
        File file=coldFixture();assertTrue("Run writeEditedStateForColdStart first",file.isFile());
        try {
            ChatStore isolated=new ChatStore(file);ChatStore.Conversation chat=isolated.current();
            assertEquals("",isolated.storageError);assertTrue(chat.contextRebuild);assertEquals("",chat.sessionId);
            assertEquals(1,chat.retiredSessions.size());assertEquals("ses_offlineColdFixture1234",chat.retiredSessions.get(0));
            assertEquals(1,chat.entries.size());ChatStore.Entry reply=chat.entries.get(0);
            assertEquals("edited cold answer",reply.content);assertEquals("edited cold thought annotation",reply.reasoning);
            assertTrue(reply.contentEdited);assertTrue(reply.reasoningEdited);assertEquals(2,reply.revision);
            Files.write(file.toPath(),"broken fixture primary".getBytes(StandardCharsets.UTF_8));
            ChatStore recovered=new ChatStore(file);assertEquals("",recovered.storageError);
            assertEquals(chat.toJson().toString(),recovered.current().toJson().toString());
            // Removing one message deliberately preserves the independently stored conversation title.
            assertFalse(recovered.current().entries.stream().anyMatch(entry->entry.content.contains("deleted cold user")));
            report("MESSAGE_EDIT_COLD_RELOAD_PASS process_restarted=true recovery_current=true deleted_text_not_resurrected=true model_calls=0");
        } finally {
            for(File path:new File[]{file,new File(file+".bak"),new File(file+".next"),new File(file+".bak.next")})Files.deleteIfExists(path.toPath());
            Files.deleteIfExists(file.getParentFile().toPath());
        }
    }

    @Test public void messageMenusEditDeleteAndColdReloadWithoutModelCalls() throws Exception {
        assertFalse(PhoneAgentService.isRunning());
        ChatStore store=ChatStore.get(context());Prefs prefs=new Prefs(context());String previous=store.current().id;
        Map<String,String> original=new LinkedHashMap<>();
        for(ChatStore.Conversation chat:store.conversations)original.put(chat.id,chat.toJson().toString());
        ChatStore.Conversation fixture=store.create(ModelRegistry.all().get(0).id,false);
        fixture.rename("MESSAGE_EDIT_UI_"+UUID.randomUUID().toString().substring(0,8));
        // Only a local marker: no corresponding native session is created or deleted.
        fixture.sessionId="ses_offlineUiFixture1234";
        ChatStore.Entry user=fixture.add("user","Original synthetic user text");
        ChatStore.Entry reply=fixture.add("assistant","Original synthetic AI answer");reply.status="complete";
        reply.reasoning="Synthetic returned thought text";reply.tools.add("Synthetic past tool receipt (not executed)");
        store.save();long started=SystemClock.elapsedRealtime();
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()) {
            openAction(scenario,user.id,"仅修订本地记录");
            AccessibilityNodeInfo choice=waitText("下次主动发送时，按当前全部可见历史重建上下文");
            assertTrue(choice.isChecked());assertTrue(choice.performAction(AccessibilityNodeInfo.ACTION_CLICK));
            setDialogText("用户修订 UI fixture");assertTrue(actOnText("保存"));
            waitSaved(scenario,()->user.revision==1);
            assertEquals("用户修订 UI fixture",user.content);assertEquals("Original synthetic AI answer",reply.content);
            assertFalse(fixture.contextRebuild);assertEquals("ses_offlineUiFixture1234",fixture.sessionId);

            openAction(scenario,reply.id,"仅修订本地记录");
            assertTrue(waitText("下次主动发送时，按当前全部可见历史重建上下文").isChecked());
            setDialogText("AI 修订 UI fixture");assertTrue(actOnText("保存"));waitSaved(scenario,()->reply.revision==1);
            assertTrue(fixture.contextRebuild);assertEquals("",fixture.sessionId);
            assertEquals(1,fixture.retiredSessions.size());assertEquals("用户修订 UI fixture",user.content);

            openAction(scenario,reply.id,"编辑思考文本");
            choice=waitText("下次主动发送时，按当前全部可见历史重建上下文");
            assertTrue(choice.isChecked());assertFalse(choice.isEnabled());
            setDialogText("人工修订思考 UI fixture");assertTrue(actOnText("保存"));waitSaved(scenario,()->reply.revision==2);
            assertTrue(reply.reasoningEdited);assertEquals("AI 修订 UI fixture",reply.content);assertEquals(1,reply.tools.size());
            scenario.onActivity(activity->{
                View toggle=activity.findViewById(R.id.chatMessages).findViewWithTag("message-reasoning:"+reply.id);
                assertNotNull(toggle);assertTrue(toggle.performClick());
                assertTrue(containsText(activity.findViewById(R.id.chatMessages),"人工修订思考 UI fixture"));
                assertTrue(((TextView)toggle).getText().toString().contains("人工修订"));
            });
            // A real Activity recreation reads the same persisted records, not a regenerated reply.
            scenario.recreate();waitSaved(scenario,()->true);
            ChatStore.Conversation cold=new ChatStore(new File(context().getFilesDir(),"conversations.json")).find(fixture.id);
            assertNotNull(cold);assertEquals("人工修订思考 UI fixture",cold.entry(reply.id).reasoning);
            assertEquals("AI 修订 UI fixture",cold.entry(reply.id).content);assertTrue(cold.contextRebuild);
            // Exercise the exact next-send context helper without ever starting the runtime.
            cold.add("user","NEXT_SEND_FIXTURE");ChatStore.Entry next=cold.add("assistant","");
            String history=RevisedConversationContext.beforeReply(cold,next.id);
            assertTrue(history.contains("用户修订 UI fixture"));assertTrue(history.contains("AI 修订 UI fixture"));
            assertTrue(history.contains("user_edited_reasoning_note"));assertFalse(history.contains("NEXT_SEND_FIXTURE"));
            assertFalse(history.contains("Original synthetic"));assertFalse(history.contains("Synthetic past tool receipt"));

            openAction(scenario,reply.id,"删除思考文本");assertTrue(actOnText("删除"));waitSaved(scenario,()->reply.revision==3);
            assertEquals("",reply.reasoning);assertTrue(reply.reasoningEdited);assertEquals("AI 修订 UI fixture",reply.content);
            openAction(scenario,user.id,"删除消息");assertTrue(actOnText("取消"));
            assertEquals(2,fixture.entries.size());assertEquals(1,user.revision);
            openAction(scenario,user.id,"删除消息");assertTrue(actOnText("删除"));waitSaved(scenario,()->fixture.entry(user.id)==null);
            assertNotNull(fixture.entry(reply.id));assertEquals(1,fixture.entries.size());
            scenario.onActivity(activity->assertNull(activity.findViewById(R.id.chatMessages).findViewWithTag("message-actions:"+user.id)));
            openAction(scenario,reply.id,"删除消息");assertTrue(actOnText("删除"));waitSaved(scenario,()->fixture.entries.isEmpty());
            scenario.onActivity(activity->assertNull(activity.findViewById(R.id.chatMessages).findViewWithTag("message-actions:"+reply.id)));
            cold=new ChatStore(new File(context().getFilesDir(),"conversations.json")).find(fixture.id);
            assertNotNull(cold);assertTrue(cold.entries.isEmpty());assertTrue(cold.contextRebuild);
            assertFalse(PhoneAgentService.isRunning());
            report("MESSAGE_EDIT_UI_PASS edits=4 deletes=2 canceled_deletes=1 cold_reload=true revised_context=true model_calls=0 agent_tasks=0 total_ms="+(SystemClock.elapsedRealtime()-started));
        } finally {
            if(store.find(fixture.id)!=null)store.delete(fixture.id);
            prefs.clearConversationState(fixture.id);
            if(store.find(previous)!=null)store.select(previous);
        }
        assertEquals(original.size(),store.conversations.size());
        for(Map.Entry<String,String> item:original.entrySet())assertEquals("Existing conversation changed",item.getValue(),store.find(item.getKey()).toJson().toString());
        assertEquals(previous,store.selectedId);
        report("MESSAGE_EDIT_PRESERVATION_PASS original_conversations="+original.size()+" selected_restored=true original_records_unchanged=true");
    }

    private void openAction(ActivityScenario<MainActivity> scenario,String id,String action) throws Exception {
        scenario.onActivity(activity->{
            View button=activity.findViewById(R.id.chatMessages).findViewWithTag("message-actions:"+id);
            assertNotNull("Message action button missing",button);assertTrue(button.performClick());
        });
        assertTrue("Message menu missing: "+action,actOnText(action));
    }
    private void waitSaved(ActivityScenario<MainActivity> scenario,BooleanSupplier condition) throws Exception {
        long deadline=SystemClock.uptimeMillis()+10000;boolean[] done={false};
        do {
            scenario.onActivity(activity->done[0]=condition.getAsBoolean()&&activity.findViewById(R.id.sendButton).isEnabled());
            if(done[0])return;Thread.sleep(50);
        }while(SystemClock.uptimeMillis()<deadline);
        fail("Local persistence / UI completion timed out");
    }
    private AccessibilityNodeInfo waitText(String text) throws Exception {
        long deadline=SystemClock.uptimeMillis()+6000;
        do {
            AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
            if(root!=null)for(AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(text))
                if(node.getText()!=null && text.contentEquals(node.getText()))return node;
            Thread.sleep(60);
        }while(SystemClock.uptimeMillis()<deadline);
        throw new AssertionError("UI text not found: "+text);
    }
    private boolean actOnText(String text) throws Exception {
        AccessibilityNodeInfo node=waitText(text);
        for(int depth=0;node!=null&&depth<4;depth++,node=node.getParent())
            if(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return true;
        return false;
    }
    private void setDialogText(String value) throws Exception {
        long deadline=SystemClock.uptimeMillis()+6000;
        do {
            AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
            AccessibilityNodeInfo input=findEditor(root);
            if(input!=null){Bundle args=new Bundle();args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,value);
                if(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))return;}
            Thread.sleep(60);
        }while(SystemClock.uptimeMillis()<deadline);
        fail("Message editor not found");
    }
    private AccessibilityNodeInfo findEditor(AccessibilityNodeInfo node) {
        if(node==null)return null;if("android.widget.EditText".contentEquals(node.getClassName()))return node;
        for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo result=findEditor(node.getChild(i));if(result!=null)return result;}return null;
    }
    private static boolean containsText(View view,String text) {
        if(view instanceof TextView label&&label.getVisibility()==View.VISIBLE&&label.getText().toString().contains(text))return true;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++)if(containsText(group.getChildAt(i),text))return true;
        return false;
    }
}
