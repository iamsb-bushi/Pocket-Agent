package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import static org.junit.Assert.*;

public class AttachmentTitleTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private ChatAttachment file(AttachmentStore store, String name, String content) throws Exception {
        return store.importFile("conversation-1", name, "text/plain", new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)), List.of());
    }
    @Test public void importPersistsPrivateBytesAndMetadataWithoutUriGrant() throws Exception {
        WorkspaceFiles workspace = new WorkspaceFiles(temp.newFolder()); AttachmentStore attachments = new AttachmentStore(workspace);
        ChatAttachment item = file(attachments, "报告.md", "FILE_MARKER 中文");
        assertEquals("FILE_MARKER 中文", workspace.read(item.path));
        assertEquals(item.path, ChatAttachment.from(item.toJson()).path);
        assertEquals(1, attachments.nativeFiles(List.of(item), false).size());
        assertTrue(AttachmentStore.promptData(List.of(item)).contains(item.path));
    }
    @Test public void duplicateNamesNeverOverwritePreviousUpload() throws Exception {
        WorkspaceFiles workspace = new WorkspaceFiles(temp.newFolder()); AttachmentStore attachments = new AttachmentStore(workspace);
        ChatAttachment a=file(attachments,"same.txt","a"), b=file(attachments,"same.txt","b");
        assertNotEquals(a.path,b.path); assertEquals("a", workspace.read(a.path)); assertEquals("b", workspace.read(b.path));
    }
    @Test public void oversizeRollsBackAndCountAndTotalsAreBounded() throws Exception {
        WorkspaceFiles workspace = new WorkspaceFiles(temp.newFolder()); AttachmentStore attachments = new AttachmentStore(workspace);
        try { attachments.importFile("c", "large.txt", "text/plain", new ByteArrayInputStream(new byte[(int)AttachmentStore.MAX_FILE+1]), List.of()); fail(); }
        catch (IOException expected) {}
        assertTrue(workspace.list().isEmpty());
        ChatAttachment a = file(attachments, "a.txt", "a");
        try { attachments.importFile("c", "b.txt", "text/plain", new ByteArrayInputStream(new byte[0]), List.of(a,a,a,a,a)); fail(); }
        catch (IOException expected) {}
        ChatAttachment large = new ChatAttachment("x","x","uploads/c/x","application/zip",AttachmentStore.MAX_FILE,"0".repeat(64));
        try { AttachmentStore.validateLimits(List.of(large,large,large)); fail(); } catch (IOException expected) {}
    }
    @Test public void preventsTraversalAndDetectsChangedFileBeforeSending() throws Exception {
        WorkspaceFiles workspace = new WorkspaceFiles(temp.newFolder()); AttachmentStore attachments = new AttachmentStore(workspace);
        ChatAttachment a=file(attachments,"../../a.txt","original");
        assertFalse(a.name.contains("/")); assertFalse(a.path.contains(".."));
        Files.write(workspace.resolve(a.path).toPath(), "modified".getBytes(StandardCharsets.UTF_8));
        try { attachments.validateFile(a); fail(); } catch (IOException expected) {}
        try { new ChatAttachment("id","x","uploads/../../private","text/plain",1,"0".repeat(64)); fail(); }
        catch (IllegalArgumentException expected) {}
    }
    @Test public void binaryRemainsReferenceAndImagesNeedVision() throws Exception {
        WorkspaceFiles workspace = new WorkspaceFiles(temp.newFolder()); AttachmentStore attachments = new AttachmentStore(workspace);
        ChatAttachment image=attachments.importFile("c","test.png","image/png",new ByteArrayInputStream(new byte[]{1,2}),List.of());
        assertEquals(0,attachments.nativeFiles(List.of(image),false).size()); assertEquals(1,attachments.nativeFiles(List.of(image),true).size());
        ChatAttachment zip=attachments.importFile("c","code.zip","application/zip",new ByteArrayInputStream(new byte[]{1,2}),List.of());
        assertEquals(0,attachments.nativeFiles(List.of(zip),true).size());
    }
    @Test public void draftsHistoryAndTitleSurviveReload() throws Exception {
        WorkspaceFiles workspace=new WorkspaceFiles(temp.newFolder()); ChatAttachment a=file(new AttachmentStore(workspace),"upload.txt","hello");
        File disk=new File(temp.getRoot(),"chat.json"); ChatStore store=new ChatStore(disk); ChatStore.Conversation c=store.create("big-pickle",false);
        c.draftAttachments.add(a); c.add("user","请分析附件").attachments.add(a); assertTrue(c.applyAiTitle("附件分析")); store.save();
        ChatStore.Conversation restored=new ChatStore(disk).current();
        assertEquals(a.sha256,restored.draftAttachments.get(0).sha256); assertEquals(a.path,restored.entries.get(0).attachments.get(0).path);
        assertEquals("附件分析",restored.title); assertEquals("ai",restored.titleSource);
    }
    @Test public void manualAndLegacyTitlesAreNeverOverwrittenByLateAi() throws Exception {
        ChatStore.Conversation c=new ChatStore.Conversation(); c.titleSource="pending"; c.rename("手工标题");
        assertFalse(c.applyAiTitle("AI 标题")); assertEquals("手工标题",c.title);
        ChatStore.Conversation legacy=ChatStore.Conversation.from(new JSONObject("{\"id\":\"old\",\"title\":\"已有标题\",\"messages\":[]}"));
        assertFalse(legacy.applyAiTitle("新标题")); assertFalse(legacy.toJson().has("title_source"));
    }
    @Test public void titleCleanupRejectsDefaultsAndDoesNotSplitUnicode() {
        assertEquals("",ConversationTitle.clean("New session - 2026-10-10")); assertEquals("",ConversationTitle.clean("Phone Use"));
        assertEquals("文件上传",ConversationTitle.clean("标题：\"文件上传\"\n解释"));
        assertEquals(40,ConversationTitle.clean("😀".repeat(50)).codePointCount(0,ConversationTitle.clean("😀".repeat(50)).length()));
    }
}
