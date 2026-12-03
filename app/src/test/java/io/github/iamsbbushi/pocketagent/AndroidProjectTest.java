package io.github.iamsbbushi.pocketagent;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.json.JSONObject;
import java.io.IOException;
import static org.junit.Assert.*;
public class AndroidProjectTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void createsRealJavaAndXmlNativeProjectAndRejectsOverwrite() throws Exception {
        WorkspaceFiles files=new WorkspaceFiles(temp.newFolder());JSONObject result=AndroidProject.create(files,"projects/demo","com.example.demo","原生 & App");
        assertTrue(result.getBoolean("created"));assertEquals(1,result.getInt("java_sources"));
        assertTrue(files.read("projects/demo/app/src/main/java/com/example/demo/MainActivity.java").contains("extends Activity"));
        assertTrue(files.read("projects/demo/app/src/main/res/values/strings.xml").contains("&amp;"));
        assertTrue(files.read("projects/demo/app/src/main/AndroidManifest.xml").contains("portrait"));
        assertTrue(files.read("projects/demo/app/build.gradle.kts").contains("fileTree(\"libs\")"));
        assertTrue(files.read("projects/demo/gradle.properties").contains("kotlin.stdlib.default.dependency=false"));
        try{AndroidProject.create(files,"projects/demo","com.example.demo","x");fail();}catch(IOException expected){}
    }
    @Test public void validatesPackageAndConfinesProjectPaths() throws Exception {
        WorkspaceFiles files=new WorkspaceFiles(temp.newFolder());
        for(String pkg:new String[]{"bad","Com.example.app","com.example.class","com.example.a;bad"}){
            try{AndroidProject.create(files,"x",pkg,"x");fail(pkg);}catch(IllegalArgumentException expected){}
        }
        for(String path:new String[]{"../x",".opencode/x","/outside"})try{AndroidProject.create(files,path,"com.example.demo","x");fail(path);}catch(IOException expected){}
    }
    @Test public void unsupportedFormatAndSdkFailInsteadOfPretendingToBuild() throws Exception {
        WorkspaceFiles files=new WorkspaceFiles(temp.newFolder());files.writeNew("x/android-project.json","{\"format\":\"unknown\"}");
        try{AndroidProject.inspect(files,"x");fail();}catch(IOException expected){}
        AndroidProject.create(files,"good","com.example.demo","x");
        assertEquals(34,AndroidProject.inspect(files,"good").getInt("compile_sdk"));
    }
}
