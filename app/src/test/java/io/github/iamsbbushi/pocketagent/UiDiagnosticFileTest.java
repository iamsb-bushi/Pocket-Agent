package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import static org.junit.Assert.*;

public class UiDiagnosticFileTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void createsPrivateSubdirectoryAndAppendsLines()throws Exception{File root=new File(temp.getRoot(),"diagnostics");UiDiagnosticFile f=new UiDiagnosticFile(root);f.append("{\"type\":\"a\"}");f.append("{\"type\":\"b\"}");assertEquals(2,Files.readAllLines(new File(root,"ui-stalls.jsonl").toPath()).size());}
    @Test public void rotationIsBoundedAndKeepsPreviousFile()throws Exception{File root=temp.newFolder();UiDiagnosticFile f=new UiDiagnosticFile(root);for(int i=0;i<700;i++)f.append("x".repeat(1000));assertTrue(new File(root,"ui-stalls.jsonl").length()<=UiDiagnosticFile.LIMIT);assertTrue(new File(root,"ui-stalls.previous.jsonl").length()<=UiDiagnosticFile.LIMIT);assertEquals(2,root.listFiles().length);}
    @Test public void oversizedRecordCannotWipeExistingDiagnostics()throws Exception{File root=temp.newFolder();UiDiagnosticFile f=new UiDiagnosticFile(root);f.append("keep");try{f.append("x".repeat(UiDiagnosticFile.LIMIT));fail();}catch(java.io.IOException expected){}assertEquals("keep\n",new String(Files.readAllBytes(new File(root,"ui-stalls.jsonl").toPath()),java.nio.charset.StandardCharsets.UTF_8));}
}
