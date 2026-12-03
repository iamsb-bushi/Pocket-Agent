package io.github.iamsbbushi.pocketagent;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;
import static org.junit.Assert.*;

public class SkillStoreTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private File file(){return new File(temp.getRoot(),"skills.json");}
    private static String read(Path path) throws IOException{return new String(Files.readAllBytes(path),StandardCharsets.UTF_8);}
    private static void write(Path path,String text) throws IOException{Files.write(path,text.getBytes(StandardCharsets.UTF_8));}
    private JSONObject pack() throws Exception {return SkillStore.create("phone-calculator","计算器任务时使用","## Workflow\n先读取屏幕；计算后核对结果。",new JSONObject().put("references/limits.md","只使用当前任务已启用的手机权限"));}
    private byte[] zip(String... paths) throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();try(ZipOutputStream zip=new ZipOutputStream(bytes)){
            for(String path:paths){zip.putNextEntry(new ZipEntry(path));zip.write((path.endsWith("SKILL.md")?pack().getString("markdown"):"reference").getBytes(StandardCharsets.UTF_8));zip.closeEntry();}}
        return bytes.toByteArray();
    }
    @Test public void importExportRestartKeepAllFilesAndMetadata() throws Exception {
        SkillStore store=new SkillStore(file());JSONObject imported=SkillStore.previewImport(new ByteArrayInputStream(zip("phone-calculator/SKILL.md","phone-calculator/references/a.md")),"bundle.zip");
        store.install(imported,0,"imported","bundle.zip","用户导入",null);SkillStore reloaded=new SkillStore(file());
        assertEquals("imported",reloaded.list(false).getJSONObject(0).getString("origin"));assertEquals("reference",reloaded.read("phone-calculator","references/a.md").getString("content"));
        ByteArrayOutputStream output=new ByteArrayOutputStream();reloaded.exportZip("phone-calculator",output);
        JSONObject roundtrip=SkillStore.previewImport(new ByteArrayInputStream(output.toByteArray()),"export.zip");
        assertEquals(imported.toString(),roundtrip.toString());
    }
    @Test public void frontmatterSupportsQuotedAndBlockDescriptions() throws Exception {
        JSONObject p=SkillStore.fromMarkdown("---\nname: 'phone-calculator'\ndescription: >-\n  先检查手机屏幕\n  再确认结果\nmetadata:\n  owner: user\n---\n\n步骤\n",new JSONObject());
        assertEquals("先检查手机屏幕 再确认结果",p.getString("description"));assertTrue(p.getString("markdown").contains("owner: user"));
    }
    @Test public void revisionsPreventOverwriteAndUpdatesRetainFiles() throws Exception {
        SkillStore store=new SkillStore(file());store.install(pack(),0,"manual","manual","a",null);
        assertThrows(IOException.class,()->store.install(pack(),0,"model","chat","b",null));
        JSONObject updated=SkillStore.fromMarkdown(pack().getString("markdown").replace("核对结果","验证结果"),pack().getJSONObject("files"));
        store.install(updated,1,"manual","manual","更新",null);assertEquals(2,store.get("phone-calculator").getInt("revision"));
        assertEquals(1,store.get("phone-calculator").getJSONObject("files").length());
        assertThrows(IOException.class,()->store.install(updated,1,"manual","manual","过时",null));
    }
    @Test public void disabledSkillRemainsVisibleToUserButNotModel() throws Exception {
        SkillStore store=new SkillStore(file());store.install(pack(),0,"manual","manual","a",null);store.setEnabled("phone-calculator",false);
        assertEquals(0,store.list(true).length());assertEquals(1,store.list(false).length());
        assertThrows(IllegalStateException.class,()->store.read("phone-calculator","SKILL.md"));assertTrue(store.preview("phone-calculator","SKILL.md").getString("content").contains("Workflow"));
    }
    @Test public void nativeFilesRefreshRemoveDisabledAndPreserveUnownedFiles() throws Exception {
        SkillStore store=new SkillStore(file());store.install(pack(),0,"manual","manual","a",null);File nativeDir=temp.newFolder("native");
        assertEquals("phone-calculator",store.syncNative(nativeDir,true).getString(0));
        assertEquals(pack().getString("markdown"),read(new File(nativeDir,"phone-calculator/SKILL.md").toPath()));
        File unrelated=new File(nativeDir,"not-managed.txt");write(unrelated.toPath(),"keep");
        store.setEnabled("phone-calculator",false);store.syncNative(nativeDir,true);
        assertFalse(new File(nativeDir,"phone-calculator/SKILL.md").exists());assertEquals("keep",read(unrelated.toPath()));
        store.setEnabled("phone-calculator",true);assertEquals(1,store.syncNative(nativeDir,true).length());
    }
    @Test public void nativeDirectoryCollisionIsNotOverwritten() throws Exception {
        SkillStore store=new SkillStore(file());store.install(pack(),0,"manual","manual","a",null);File nativeDir=temp.newFolder("native");
        File collision=new File(nativeDir,"phone-calculator");assertTrue(collision.mkdir());File user=new File(collision,"SKILL.md");write(user.toPath(),"USER");
        assertThrows(IOException.class,()->store.syncNative(nativeDir,true));assertEquals("USER",read(user.toPath()));
    }
    @Test public void deletedSkillCannotReturnViaRecovery() throws Exception {
        SkillStore store=new SkillStore(file());store.install(pack(),0,"manual","manual","a",null);store.delete("phone-calculator");
        write(file().toPath(),"corrupt");assertEquals(0,new SkillStore(file()).list(false).length());
    }
    @Test public void rejectsArchiveTraversalAndMultipleEntrypoints() throws Exception {
        assertThrows(IOException.class,()->SkillStore.previewImport(new ByteArrayInputStream(zip("phone-calculator/SKILL.md","../bad")),"bad.zip"));
        assertThrows(IOException.class,()->SkillStore.previewImport(new ByteArrayInputStream(zip("phone-calculator/SKILL.md","other/SKILL.md")),"bad.zip"));
        assertThrows(IOException.class,()->SkillStore.previewImport(new ByteArrayInputStream(zip("wrong-name/SKILL.md")),"bad.zip"));
        assertThrows(IOException.class,()->SkillStore.previewImport(new ByteArrayInputStream(zip("phone-calculator/SKILL.md","other/reference.txt")),"bad.zip"));
    }
    @Test public void rejectsInvalidNameDescriptionAndNonUtf8Entry() throws Exception {
        assertThrows(IllegalArgumentException.class,()->SkillStore.create("Bad--Name","x","body",null));
        assertThrows(IOException.class,()->SkillStore.create("valid-name","","body",null));
        assertThrows(IOException.class,()->SkillStore.previewImport(new ByteArrayInputStream(new byte[]{(byte)0xff}),"SKILL.md"));
        assertThrows(IOException.class,()->SkillStore.fromMarkdown("---\nname: phone-calculator\nname: other\ndescription: x\n---\nbody\n",new JSONObject()));
    }
    @Test public void rejectsOversizedMarkdownAndSupportingTraversal() throws Exception {
        assertThrows(IOException.class,()->SkillStore.create("large","description","x".repeat(SkillStore.MAX_MARKDOWN),null));
        assertThrows(IOException.class,()->SkillStore.create("valid","description","body",new JSONObject().put("../escape","bad")));
    }
    @Test public void unknownSchemaDoesNotOverwrite() throws Exception {
        write(file().toPath(),"{\"version\":99}");assertThrows(IOException.class,()->new SkillStore(file()));assertEquals("{\"version\":99}",read(file().toPath()));
    }
}
