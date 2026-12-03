package io.github.iamsbbushi.pocketagent;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.util.zip.ZipInputStream;
import static org.junit.Assert.*;

public class StoragePersistenceTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void recoversValidatedBackupButPreservesCorruptedPrimary() throws Exception {
        File f=new File(temp.getRoot(),"json");JsonDiskFile disk=new JsonDiskFile(f);
        disk.write(new JSONObject().put("n",1));disk.write(new JSONObject().put("n",2));Files.write(f.toPath(),"broken".getBytes());
        assertEquals(1,new JsonDiskFile(f).read().getInt("n"));assertEquals("broken",new String(Files.readAllBytes(f.toPath())));
        disk.write(new JSONObject().put("n",3));assertEquals(3,disk.read().getInt("n"));
    }
    @Test(expected=IOException.class) public void corruptedDataIsNotSilentlyEmpty() throws Exception {
        File f=new File(temp.getRoot(),"json");Files.write(f.toPath(),"broken".getBytes());new JsonDiskFile(f).read();
    }
    @Test public void oldConversationSchemaKeepsSessionAndPhoneMode() throws Exception {
        JSONObject old=new JSONObject("{\"id\":\"old\",\"title\":\"hello\",\"model\":\"big-pickle\",\"session\":\"ses_123\",\"phone_mode\":true,\"messages\":[]}");
        ChatStore.Conversation c=ChatStore.Conversation.from(old);
        assertEquals("ses_123",c.sessionId);assertTrue(c.phoneMode);assertFalse(c.workspaceMode);
        c.workspaceMode=true;assertTrue(ChatStore.Conversation.from(c.toJson()).workspaceMode);
    }
    @Test public void chatStorePersistsAndMarksInterruptedTurnWithoutLosingHistory() throws Exception {
        File file=new File(temp.getRoot(),"conversations.json");ChatStore a=new ChatStore(file);
        ChatStore.Conversation chat=a.create("big-pickle",true);chat.sessionId="ses_ABC";chat.workspaceMode=true;
        chat.add("user","context");chat.add("assistant","");a.save();
        ChatStore b=new ChatStore(file);assertEquals(chat.id,b.selectedId);assertEquals("ses_ABC",b.current().sessionId);
        assertEquals("interrupted",b.current().entries.get(1).status);assertEquals("context",b.current().entries.get(0).content);
    }
    @Test public void deletingConversationCannotResurrectFromRecoveryCopy() throws Exception {
        File file=new File(temp.getRoot(),"conversations.json");ChatStore store=new ChatStore(file);
        ChatStore.Conversation first=store.create("big-pickle",false);
        ChatStore.Conversation second=store.create("big-pickle",false);
        store.delete(second.id);
        ChatStore reopened=new ChatStore(file);
        assertNull(reopened.find(second.id));assertEquals(first.id,reopened.current().id);
        Files.write(file.toPath(),"broken".getBytes());
        ChatStore recovered=new ChatStore(file);
        assertNull(recovered.find(second.id));assertEquals(first.id,recovered.current().id);
    }
    @Test public void historicalModelIdIsNotSilentlyReplaced() throws Exception {
        JSONObject old=new JSONObject("{\"id\":\"old\",\"title\":\"old\",\"model\":\"removed-free\",\"messages\":[]}");
        assertEquals("removed-free",ChatStore.Conversation.from(old).modelId);
    }
    @Test public void workspacePersistsAndExportsOnlyUserFiles() throws Exception {
        File root=temp.newFolder();WorkspaceFiles a=new WorkspaceFiles(root);a.writeNew("src/a.txt","marker42 中文");
        assertEquals("marker42 中文",new WorkspaceFiles(root).read("src/a.txt"));
        new File(root,".opencode").mkdir();Files.write(new File(root,".opencode/token").toPath(),"PRIVATE".getBytes());
        ByteArrayOutputStream output=new ByteArrayOutputStream();a.exportZip(output);
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(output.toByteArray()))){
            assertEquals("src/a.txt",z.getNextEntry().getName());assertEquals("marker42 中文",new String(z.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));assertNull(z.getNextEntry());
        }
    }
    @Test public void preventsTraversalReservedPathsAndOverwrite() throws Exception {
        WorkspaceFiles w=new WorkspaceFiles(temp.newFolder());
        for(String name:new String[]{"../escape",".opencode/token","AGENTS.md","opencode.jsonc","/absolute","x/../../escape"}){
            try{w.resolve(name);fail(name);}catch(IOException expected){}
        }
        w.writeNew("file.txt","original");try{w.writeNew("file.txt","bad");fail();}catch(IOException expected){}
        assertEquals("original",w.read("file.txt"));
    }
}
