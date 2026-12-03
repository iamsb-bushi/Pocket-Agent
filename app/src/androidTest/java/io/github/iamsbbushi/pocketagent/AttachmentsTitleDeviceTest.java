package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

/** Opt-in real CHAT acceptance. No phone_* / OCR / memory / skills task. */
@RunWith(AndroidJUnit4.class)
public final class AttachmentsTitleDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    private File state(){return new File(context().getFilesDir(),"attachments-title-device-state.json");}
    private JSONObject readState() throws Exception {return new JSONObject(new String(Files.readAllBytes(state().toPath()),StandardCharsets.UTF_8));}
    private void write(File file,JSONObject data) throws Exception {Files.write(file.toPath(),data.toString(2).getBytes(StandardCharsets.UTF_8));}

    @Test public void prepareIsolatedUploadConversation() throws Exception {
        assertFalse("Do not interrupt a user's AI task",PhoneAgentService.isRunning());
        assertTrue("Live title test requires existing enabled setting; do not change global settings",new Prefs(context()).aiTitlesEnabled());
        assertFalse("Do not overwrite a prior acceptance state",state().exists());
        ChatStore store=ChatStore.get(context());String previous=store.current().id;
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            scenario.onActivity(activity->{
                activity.findViewById(R.id.newChatButton).performClick();
                ChatStore.Conversation conversation=store.current();
                conversation.modelId=DeepSeekProvider.FLASH;
                conversation.phoneMode=false;conversation.workspaceMode=false;
                new Prefs(activity).setLearningForConversation(conversation.id,false);
                store.save();
            });
        }
        write(state(),new JSONObject().put("previous",previous).put("conversation",store.current().id));
    }

    @Test public void uploadedDraftSurvivesColdRestart() throws Exception {
        JSONObject metadata=readState();ChatStore.Conversation conversation=ChatStore.get(context()).find(metadata.getString("conversation"));
        assertNotNull(conversation);assertEquals(0,conversation.entries.size());assertEquals(1,conversation.draftAttachments.size());
        ChatAttachment attachment=conversation.draftAttachments.get(0);
        assertTrue(attachment.name.startsWith("OpenCode-upload-check-"));
        new AttachmentStore(AppStorage.workspace(context())).validateFile(attachment);
        assertTrue(AppStorage.workspace(context()).read(attachment.path).contains("OPENCODE_UPLOAD_TEST_8427"));
        metadata.put("attachment",attachment.toJson()).put("draft_reload_verified",true);write(state(),metadata);
    }

    @Test public void runOneIsolatedChatWithAttachmentAndAiTitle() throws Exception {
        assertFalse(PhoneAgentService.isRunning());
        JSONObject metadata=readState();assertTrue(metadata.getBoolean("draft_reload_verified"));
        ChatStore store=ChatStore.get(context());ChatStore.Conversation conversation=store.find(metadata.getString("conversation"));
        assertEquals(conversation.id,store.current().id);assertEquals(0,conversation.entries.size());
        assertEquals(1,conversation.draftAttachments.size());assertFalse(conversation.phoneMode);assertFalse(conversation.workspaceMode);
        assertFalse(new Prefs(context()).learningForConversation(conversation.id));
        long started=android.os.SystemClock.elapsedRealtime();
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()){
            scenario.onActivity(activity->{
                ((EditText)activity.findViewById(R.id.chatInput)).setText("只从附加的文本文件读取校验码，原样回复完整校验码。不要操作手机，不要联网搜索，不要保存记忆或经验包，不要使用工具。");
                activity.findViewById(R.id.sendButton).performClick();
            });
            long deadline=started+180000;
            while(android.os.SystemClock.elapsedRealtime()<deadline){
                final boolean[] finished={false};
                scenario.onActivity(activity->finished[0]=conversation.entries.size()==2&&!PhoneAgentService.isRunning()&&!"running".equals(conversation.entries.get(1).status));
                if(finished[0])break;Thread.sleep(250);
            }
        }
        JSONObject report=new JSONObject().put("conversation",conversation.id).put("session",conversation.sessionId)
                .put("title",conversation.title).put("title_source",conversation.titleSource).put("total_ms",android.os.SystemClock.elapsedRealtime()-started)
                .put("model",conversation.modelId).put("phone_mode",conversation.phoneMode).put("work_mode",conversation.workspaceMode)
                .put("entry_count",conversation.entries.size()).put("turns_sent",1);
        if(conversation.entries.size()>=2){ChatStore.Entry answer=conversation.entries.get(1);report.put("answer",answer.content).put("status",answer.status).put("error",answer.error).put("tools",new org.json.JSONArray(answer.tools));}
        write(new File(context().getFilesDir(),"attachments-title-device-report.json"),report);
        assertEquals(report.toString(),2,conversation.entries.size());ChatStore.Entry answer=conversation.entries.get(1);
        assertEquals(report.toString(),"complete",answer.status);assertTrue(report.toString(),answer.content.contains("OPENCODE_UPLOAD_TEST_8427"));
        assertTrue(report.toString(),answer.tools.stream().noneMatch(line->line.contains("phone_")||line.contains("vision_")||line.contains("memory_")||line.contains("skills_")));
        assertEquals(report.toString(),"ai",conversation.titleSource);assertEquals(1,conversation.entries.get(0).attachments.size());assertTrue(conversation.draftAttachments.isEmpty());
        assertFalse("Title metadata leaked into chat",answer.content.contains("opencode_title_"));
    }
    @Test public void prepareRetryAfterObservedNativeTitleRejection() throws Exception {
        assertFalse(PhoneAgentService.isRunning());JSONObject metadata=readState();ChatStore store=ChatStore.get(context());
        ChatStore.Conversation previous=store.find(metadata.getString("conversation"));assertEquals(2,previous.entries.size());
        assertEquals("complete",previous.entries.get(1).status);assertTrue(previous.entries.get(1).content.contains("OPENCODE_UPLOAD_TEST_8427"));
        assertEquals("pending",previous.titleSource);
        ChatStore.Conversation retry=store.create(previous.modelId,false);retry.workspaceMode=false;
        new Prefs(context()).setLearningForConversation(retry.id,false);retry.draftAttachments.addAll(previous.entries.get(0).attachments);store.save();
        metadata.put("native_title_rejected_conversation",previous.id).put("conversation",retry.id).put("draft_reload_verified",true);write(state(),metadata);
    }
    @Test public void completedAttachmentAndAiTitleSurviveColdRestart() throws Exception {
        JSONObject metadata=readState();ChatStore.Conversation conversation=ChatStore.get(context()).find(metadata.getString("conversation"));
        assertNotNull(conversation);assertEquals("ai",conversation.titleSource);assertFalse(conversation.title.isBlank());
        assertEquals(2,conversation.entries.size());assertEquals("complete",conversation.entries.get(1).status);
        assertEquals("OPENCODE_UPLOAD_TEST_8427",conversation.entries.get(1).content.trim());
        assertEquals(1,conversation.entries.get(0).attachments.size());
        new AttachmentStore(AppStorage.workspace(context())).validateFile(conversation.entries.get(0).attachments.get(0));
    }
    @Test public void restorePreviousSelectedConversation() throws Exception {
        assertFalse(PhoneAgentService.isRunning());ChatStore store=ChatStore.get(context());String previous=readState().getString("previous");
        assertNotNull(store.find(previous));store.select(previous);assertEquals(previous,store.current().id);
    }
}
