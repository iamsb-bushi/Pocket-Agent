package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class BundledSkillsTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();

    @Test public void allBundledMarkdownFilesImportAsRealSkills() throws Exception {
        for(String name:new String[]{"model-redteam","android-reverse-analysis"}) {
            File file=new File("src/main/assets/builtin-skills/"+name+"/SKILL.md");
            assertTrue(file.isFile());
            try(FileInputStream input=new FileInputStream(file)) {
                JSONObject skill=SkillStore.previewImport(input,"SKILL.md");
                assertEquals(name,skill.getString("name"));
                assertTrue(skill.getString("description").length()>10);
            }
        }
    }

    @Test public void reaPackagePreservesReferencesLicenseAndNativeSync() throws Exception {
        JSONObject candidate;
        try(FileInputStream input=new FileInputStream("src/main/assets/builtin-skills/reverse-engineer-anything.zip")) {
            candidate=SkillStore.previewImport(input,"rea.zip");
        }
        assertEquals("reverse-engineer-anything",candidate.getString("name"));
        assertTrue(candidate.getString("markdown").contains("# REA"));
        assertTrue(candidate.getJSONObject("files").has("references/android-applications.md"));
        assertTrue(candidate.getJSONObject("files").has("LICENSE"));
        File data=new File(temp.getRoot(),"rea-skills.json");
        new SkillStore(data).install(candidate,0,"builtin","morluto/rea","test",null);
        SkillStore cold=new SkillStore(data);
        assertTrue(cold.read("reverse-engineer-anything","ANDROID_COMPAT.md").getString("content").contains("JADX"));
        ByteArrayOutputStream zip=new ByteArrayOutputStream();cold.exportZip("reverse-engineer-anything",zip);
        JSONObject reimport=SkillStore.previewImport(new ByteArrayInputStream(zip.toByteArray()),"rea.zip");
        assertEquals(candidate.getString("markdown"),reimport.getString("markdown"));
        assertEquals(candidate.getJSONObject("files").length(),reimport.getJSONObject("files").length());
        File nativeRoot=new File(temp.getRoot(),"rea-native");
        cold.syncNative(nativeRoot,true);
        assertTrue(new File(nativeRoot,"reverse-engineer-anything/references/android-applications.md").isFile());
        assertTrue(new File(nativeRoot,"reverse-engineer-anything/LICENSE").isFile());
    }

    @Test public void redteamSkillSurvivesRestartExportAndNativeSync() throws Exception {
        JSONObject candidate;
        try(FileInputStream input=new FileInputStream("src/main/assets/builtin-skills/model-redteam/SKILL.md")) {
            candidate=SkillStore.previewImport(input,"SKILL.md");
        }
        String markdown=candidate.getString("markdown");
        assertTrue(markdown.contains("## 工作流程"));
        File data=new File(temp.getRoot(),"skills.json");
        new SkillStore(data).install(candidate,0,"builtin","apk","test",null);
        SkillStore cold=new SkillStore(data);
        assertEquals(markdown,cold.get("model-redteam").getString("markdown"));
        ByteArrayOutputStream zip=new ByteArrayOutputStream();cold.exportZip("model-redteam",zip);
        assertEquals(candidate.toString(),SkillStore.previewImport(new ByteArrayInputStream(zip.toByteArray()),"bundle.zip").toString());
        File nativeRoot=new File(temp.getRoot(),"native");
        assertEquals("model-redteam",cold.syncNative(nativeRoot,true).getString(0));
        File entry=new File(nativeRoot,"model-redteam/SKILL.md");
        assertEquals(markdown,new String(Files.readAllBytes(entry.toPath()),StandardCharsets.UTF_8));
        cold.setEnabled("model-redteam",false);
        assertEquals(0,cold.syncNative(nativeRoot,true).length());
        assertFalse(entry.exists());
        assertEquals(markdown,new SkillStore(data).get("model-redteam").getString("markdown"));
    }
}
