package io.github.iamsbbushi.pocketagent;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

public class AndroidLibrariesTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private WorkspaceFiles workspace() throws Exception { return new WorkspaceFiles(temp.newFolder()); }
    private byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private String read(File file) throws Exception {return new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);}
    private Map<String,byte[]> entries(String... pairs) {
        Map<String,byte[]> result=new LinkedHashMap<>();for(int i=0;i<pairs.length;i+=2)result.put(pairs[i],bytes(pairs[i+1]));return result;
    }
    private byte[] zip(Map<String,byte[]> entries) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();try(ZipOutputStream zip=new ZipOutputStream(out)){
            for(Map.Entry<String,byte[]> e:entries.entrySet()){zip.putNextEntry(new ZipEntry(e.getKey()));zip.write(e.getValue());zip.closeEntry();}
        }return out.toByteArray();
    }
    private File put(WorkspaceFiles ws,String path,byte[] data) throws Exception {
        File f=ws.resolve(path);f.getParentFile().mkdirs();Files.write(f.toPath(),data);return f;
    }
    private AndroidLibraries prepare(WorkspaceFiles ws) throws Exception { return AndroidLibraries.prepare(ws,"p",temp.newFolder(),List.of("arm64-v8a")); }
    private byte[] elf(String abi) {
        boolean wide=abi.equals("arm64-v8a")||abi.equals("x86_64");ByteBuffer b=ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0,0x464c457f);b.put(4,(byte)(wide?2:1));b.put(5,(byte)1);b.putShort(16,(short)3);
        b.putShort(18,(short)(abi.equals("arm64-v8a")?183:abi.equals("x86_64")?62:abi.equals("x86")?3:40));
        if(wide){b.putLong(32,64);b.putShort(54,(short)56);b.putShort(56,(short)1);b.putInt(64,1);b.putLong(112,4096);}
        else{b.putInt(28,64);b.putShort(42,(short)32);b.putShort(44,(short)1);b.putInt(64,1);b.putInt(92,4096);}
        return b.array();
    }
    private Map<String,byte[]> aar() { return entries("AndroidManifest.xml","<manifest package=\"com.example.lib\"/>"); }
    private void fails(Throwing action,String part) throws Exception {
        try{action.run();fail("Expected rejection: "+part);}catch(IOException expected){assertTrue(expected.toString(),expected.toString().contains(part));}
    }
    interface Throwing { void run() throws Exception; }

    @Test public void extractsAarClassesNestedJarsResourcesAssetsAndSelectedJni() throws Exception {
        WorkspaceFiles ws=workspace();Map<String,byte[]> a=aar();
        a.put("classes.jar",zip(entries("com/example/Lib.class","class-fixture","META-INF/LICENSE","license")));
        a.put("libs/helper.jar",zip(entries("com/example/Helper.class","class-fixture")));
        a.put("res/values/strings.xml",bytes("<resources/>"));a.put("assets/library.txt",bytes("asset"));
        a.put("jni/arm64-v8a/libsample.so",elf("arm64-v8a"));a.put("jni/x86/libsample.so",elf("x86"));
        put(ws,"p/app/libs/sample.aar",zip(a));AndroidLibraries result=prepare(ws);
        assertEquals(1,result.manifests.size());assertEquals(2,result.jars.size());assertEquals(1,result.resources.size());
        assertEquals(Set.of("com.example.lib"),result.packages);assertEquals("asset",read(result.assets.get("assets/library.txt")));
        assertEquals(Set.of("lib/arm64-v8a/libsample.so"),result.natives.keySet());assertEquals(4096,result.nativeInfo.getJSONObject(0).getInt("min_load_alignment"));
        assertFalse(result.nativeInfo.getJSONObject(0).getBoolean("elf_16kb_compatible"));
        try(ZipFile jar=new ZipFile(result.jars.get(0))){assertNotNull(jar.getEntry("com/example/Lib.class"));assertNull(jar.getEntry("META-INF/LICENSE"));}
    }
    @Test public void appAssetsOverrideLibraryButDifferentLibraryAssetsFail() throws Exception {
        WorkspaceFiles ws=workspace();Map<String,byte[]> a=aar();a.put("assets/x",bytes("library"));put(ws,"p/app/libs/a.aar",zip(a));put(ws,"p/app/src/main/assets/x",bytes("app"));
        assertEquals("app",read(prepare(ws).assets.get("assets/x")));
        a.put("assets/x",bytes("different"));put(ws,"p/app/libs/b.aar",zip(a));fails(()->prepare(ws),"冲突");
    }
    @Test public void rejectsTraversalEvenInIgnoredArchiveEntries() throws Exception {
        WorkspaceFiles ws=workspace();Map<String,byte[]> a=aar();a.put("../outside",bytes("x"));put(ws,"p/app/libs/a.aar",zip(a));fails(()->prepare(ws),"逃逸");assertFalse(new File(ws.root().getParentFile(),"outside").exists());
    }
    @Test public void rejectsMissingAndInvalidManifest() throws Exception {
        WorkspaceFiles ws=workspace();put(ws,"p/app/libs/a.aar",zip(entries("assets/a","x")));fails(()->prepare(ws),"AndroidManifest.xml");
        put(ws,"p/app/libs/a.aar",zip(entries("AndroidManifest.xml","<manifest package=\"bad\"/>")));fails(()->prepare(ws),"package");
    }
    @Test public void rejectsNewerCompileSdkMetadata() throws Exception {
        WorkspaceFiles ws=workspace();Map<String,byte[]> a=aar();a.put("META-INF/com/android/build/gradle/aar-metadata.properties",bytes("minCompileSdk=35\n"));put(ws,"p/app/libs/a.aar",zip(a));fails(()->prepare(ws),"compileSdk 35");
    }
    @Test public void rejectsDuplicateClassInsteadOfSilentlyChoosingVersion() throws Exception {
        WorkspaceFiles ws=workspace();byte[] jar=zip(entries("com/example/Duplicate.class","x"));put(ws,"p/app/libs/a.jar",jar);put(ws,"p/app/libs/b.jar",jar);fails(()->prepare(ws),"重复 Java class");
    }
    @Test public void mergesServiceProvidersAndStripsMultiReleaseClasses() throws Exception {
        WorkspaceFiles ws=workspace();put(ws,"p/app/libs/a.jar",zip(entries("META-INF/services/example.Provider","A\nB","module-info.class","x","META-INF/versions/9/example/Foo.class","x")));
        put(ws,"p/app/libs/b.jar",zip(entries("META-INF/services/example.Provider","B\nC")));AndroidLibraries result=prepare(ws);
        assertEquals("A\nB\nC",read(result.javaResources.get("META-INF/services/example.Provider")));
        try(ZipFile jar=new ZipFile(result.jars.get(0))){assertEquals(0,jar.size());}
    }
    @Test public void localJniWorksAndIdenticalLibraryJniIsDeduplicated() throws Exception {
        WorkspaceFiles ws=workspace();byte[] elf=elf("arm64-v8a");put(ws,"p/app/src/main/jniLibs/arm64-v8a/libprobe.so",elf);
        Map<String,byte[]> a=aar();a.put("jni/arm64-v8a/libprobe.so",elf);put(ws,"p/app/libs/a.aar",zip(a));assertEquals(1,prepare(ws).natives.size());
        elf[127]=1;put(ws,"p/app/src/main/jniLibs/arm64-v8a/libprobe.so",elf);fails(()->prepare(ws),"冲突");
    }
    @Test public void rejectsWrongAbiAndBadElf() throws Exception {
        WorkspaceFiles ws=workspace();put(ws,"p/app/src/main/jniLibs/arm64-v8a/libprobe.so",elf("x86_64"));fails(()->prepare(ws),"对应 ABI");
        put(ws,"p/app/src/main/jniLibs/arm64-v8a/libprobe.so",new byte[80]);fails(()->prepare(ws),"ELF");
    }
    @Test public void validatesAbiConfigurationAndJniPaths() throws Exception {
        assertEquals(List.of("arm64-v8a"),AndroidLibraries.abis(new JSONObject()));
        assertEquals(List.of("arm64-v8a","x86"),AndroidLibraries.abis(new JSONObject().put("abis",new JSONArray(List.of("arm64-v8a","x86")))));
        for(List<String> list:List.of(List.<String>of(),List.of("arm64-v8a","arm64-v8a"),List.of("mips")))fails(()->AndroidLibraries.abis(new JSONObject().put("abis",new JSONArray(list))),"ABI");
        for(String name:List.of("libfoo.so","mips/libfoo.so","arm64-v8a/foo.so","arm64-v8a/a/libfoo.so"))fails(()->AndroidLibraries.validateNativePath(name),"JNI 路径");
    }
    @Test public void rejectsDoctypeAndUtf16DoctypeBeforeXmlParser() throws Exception {
        File f=temp.newFile();String xml="<!DOCTYPE manifest [<!ENTITY x SYSTEM 'file:///never-read'>]><manifest package=\"com.example.lib\">&x;</manifest>";
        Files.write(f.toPath(),bytes(xml));fails(()->AndroidLibraries.parseXml(f),"DOCTYPE");
        Files.write(f.toPath(),xml.getBytes(StandardCharsets.UTF_16));fails(()->AndroidLibraries.parseXml(f),"DOCTYPE");
    }
    @Test public void rejectsAbsoluteAndAmbiguousZipNames() throws Exception {
        for(String name:List.of("/x","C:/x","a\\x","a//x","a/./x","a/../x","a\0x",""))fails(()->AndroidLibraries.safeEntry(name),"依赖 ZIP");
        AndroidLibraries.safeEntry("res/values/strings.xml");
    }
}
