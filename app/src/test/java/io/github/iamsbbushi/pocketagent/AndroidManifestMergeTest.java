package io.github.iamsbbushi.pocketagent;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.Assert.*;

public class AndroidManifestMergeTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private File xml(String name,String value) throws Exception {File file=new File(temp.getRoot(),name);Files.write(file.toPath(),value.getBytes(StandardCharsets.UTF_8));return file;}
    @Test public void officialMergerPreservesProvidersReplacesPlaceholdersAndHonorsToolsRemoval() throws Exception {
        String ns="xmlns:android=\"http://schemas.android.com/apk/res/android\" xmlns:tools=\"http://schemas.android.com/tools\"";
        File main=xml("main.xml","<manifest "+ns+" package=\"com.example.app\"><uses-permission android:name=\"android.permission.CAMERA\" tools:node=\"remove\"/><application android:label=\"app\"/></manifest>");
        File lib=xml("lib.xml","<manifest "+ns+" package=\"com.example.library\"><uses-sdk android:minSdkVersion=\"19\"/><uses-permission android:name=\"android.permission.CAMERA\"/><application><provider android:name=\".Provider\" android:authorities=\"${applicationId}.${suffix}\" android:exported=\"false\"/></application></manifest>");
        File output=new File(temp.getRoot(),"merged.xml");AndroidManifestMerge.merge(main,List.of(lib),output,"com.example.app",26,34,Map.of("suffix","local"),new StringWriter());
        String merged=new String(Files.readAllBytes(output.toPath()),StandardCharsets.UTF_8);assertTrue(merged,merged.contains("com.example.app.local"));assertTrue(merged,merged.contains("com.example.library.Provider"));
        assertFalse(merged,merged.contains("android.permission.CAMERA"));assertTrue(merged,merged.contains("android:minSdkVersion=\"26\""));
    }
    @Test public void missingPlaceholderFailsWithDiagnostic() throws Exception {
        File main=xml("main.xml","<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\" package=\"com.example.app\"><application android:label=\"${missing}\"/></manifest>");
        try{AndroidManifestMerge.merge(main,List.of(),new File(temp.getRoot(),"out.xml"),"com.example.app",26,34,Map.of(),new StringWriter());fail();}
        catch(IOException expected){assertTrue(expected.toString(),expected.toString().contains("missing"));}
    }
    @Test public void libraryMinSdkConflictIsNotHiddenByConfigOverride() throws Exception {
        String ns="xmlns:android=\"http://schemas.android.com/apk/res/android\"";
        File main=xml("main.xml","<manifest "+ns+" package=\"com.example.app\"><application/></manifest>");
        File lib=xml("lib.xml","<manifest "+ns+" package=\"com.example.lib\"><uses-sdk android:minSdkVersion=\"30\"/><application/></manifest>");
        try{AndroidManifestMerge.merge(main,List.of(lib),new File(temp.getRoot(),"out.xml"),"com.example.app",26,34,Map.of(),new StringWriter());fail();}
        catch(IOException expected){assertTrue(expected.toString(),expected.toString().contains("minSdkVersion"));}
    }
}
