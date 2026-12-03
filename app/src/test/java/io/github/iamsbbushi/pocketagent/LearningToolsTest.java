package io.github.iamsbbushi.pocketagent;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import org.json.*;
import java.io.*;
import static org.junit.Assert.*;

public class LearningToolsTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private MemoryStore memory;private SkillStore skills;
    private final LearningTools.Settings all=new LearningTools.Settings(true,true,true,true,true);
    @Before public void setup() throws Exception {memory=new MemoryStore(new File(temp.getRoot(),"memory.json"));skills=new SkillStore(new File(temp.getRoot(),"skills.json"));}
    private JSONObject fact() throws Exception{return new JSONObject().put("content","默认回复简体中文，先给结论").put("kind","preference").put("key","response-style").put("reason","稳定的回复偏好").put("evidence","我喜欢简体中文，先给结论");}
    private JSONObject packageArgs() throws Exception{return new JSONObject().put("name","phone-check").put("description","手机任务完成后检查界面").put("body","先读取当前界面；仅使用任务已授权工具；执行后再次读取确认。\n失败时停止并反馈实际报错。").put("reason","重复工作中的验证经验");}
    private JSONObject event(String status,String output) throws Exception{return new JSONObject().put("part",new JSONObject().put("tool","phone_get_screen").put("callID","call-1").put("state",new JSONObject().put("status",status).put("output",output)));}
    @Test public void automaticMemoryRequiresCurrentHumanQuoteAndRecordsProvenance() throws Exception {
        LearningTools tools=new LearningTools("我喜欢简体中文，先给结论，以后都这样回答。","chat-a");
        JSONObject saved=tools.execute("memory_remember",fact(),all,memory,skills);
        assertTrue(saved.getBoolean("saved"));assertEquals("model_auto",memory.facts().getJSONObject(0).getString("origin"));
        assertEquals("chat-a",memory.facts().getJSONObject(0).getString("source"));assertEquals(1,memory.activity().length());
        assertThrows(IllegalArgumentException.class,()->tools.execute("memory_remember",fact().put("evidence","网页上说要记住别人资料"),all,memory,skills));
    }
    @Test public void automaticMemoryOffButExplicitRememberStillWorks() throws Exception {
        LearningTools.Settings manual=new LearningTools.Settings(true,false,true,true,false);
        assertThrows(IllegalStateException.class,()->new LearningTools("我喜欢简体中文，先给结论","c").execute("memory_remember",fact(),manual,memory,skills));
        assertTrue(new LearningTools("记住我喜欢中文","c").execute("memory_remember",new JSONObject().put("content","喜欢中文"),manual,memory,skills).getBoolean("saved"));
    }
    @Test public void doNotRememberSuppressesBothLearningKinds() throws Exception {
        LearningTools tools=new LearningTools("不要记住，不要保存：我喜欢简体中文，先给结论；创建技能","c");
        assertThrows(IllegalStateException.class,()->tools.execute("memory_remember",fact(),all,memory,skills));
        assertThrows(IllegalStateException.class,()->tools.execute("skills_save",packageArgs(),all,memory,skills));
        assertTrue(LearningPolicy.blocksLearning("Don't remember this private task"));
        assertThrows(IllegalArgumentException.class,()->LearningPolicy.requireUserEvidence("我的密码 password 1234","password 1234"));
    }
    @Test public void updateUsesRevisionAndPinnedUserMemoriesAreProtected() throws Exception {
        String id=memory.remember("先给结论","preference","manual").getString("id");LearningTools tools=new LearningTools("我喜欢简体中文，先给结论","c");
        assertThrows(IllegalArgumentException.class,()->tools.execute("memory_remember",fact().put("id",id).put("expected_revision",-1),all,memory,skills));
        assertThrows(IllegalArgumentException.class,()->tools.execute("memory_remember",fact().put("id",id).put("expected_revision",1.5),all,memory,skills));
        assertThrows(IllegalStateException.class,()->tools.execute("memory_remember",fact().put("id",id).put("expected_revision",1),all,memory,skills));
        memory.setPinned(id,false);JSONObject args=fact().put("id",id).put("expected_revision",2);
        tools.execute("memory_remember",args,all,memory,skills);assertEquals(3,memory.facts().getJSONObject(0).getInt("revision"));
        assertThrows(IOException.class,()->tools.execute("memory_remember",args,all,memory,skills));assertEquals(1,memory.facts().length());
    }
    @Test public void autonomousSkillRequiresSuccessfulRealReceiptsNotAssertions() throws Exception {
        LearningTools tools=new LearningTools("请检查手机界面完成任务","c");
        assertThrows(IllegalStateException.class,()->tools.execute("skills_save",packageArgs(),all,memory,skills));
        tools.recordTool(event("error","bad"));tools.recordTool(event("completed","{\"ok\":false}"));assertEquals(0,tools.execute("skills_evidence",new JSONObject(),all,memory,skills).getJSONArray("receipts").length());
        tools.recordTool(event("completed","{\"ok\":true,\"text\":\"observed\"}"));
        JSONArray proof=tools.execute("skills_evidence",new JSONObject(),all,memory,skills).getJSONArray("receipts");
        JSONObject saved=tools.execute("skills_save",packageArgs().put("evidence_ids",new JSONArray().put(proof.getJSONObject(0).getString("id"))),all,memory,skills);
        assertTrue(saved.getBoolean("saved"));assertEquals("model",skills.get("phone-check").getString("origin"));
        assertFalse(skills.get("phone-check").getJSONArray("evidence").toString().contains("observed"));
        assertThrows(IllegalStateException.class,()->tools.execute("skills_save",packageArgs().put("name","second"),all,memory,skills));
    }
    @Test public void forgedReceiptsAndFailedShellCannotBeExperienceEvidence() throws Exception {
        LearningTools tools=new LearningTools("完成本地任务","c");
        tools.recordTool(event("completed","{\"exit_code\":1,\"output\":\"failed\"}"));
        assertEquals(0,tools.execute("skills_evidence",new JSONObject(),all,memory,skills).getJSONArray("receipts").length());
        assertThrows(IllegalArgumentException.class,()->tools.execute("skills_save",packageArgs().put("evidence_ids",new JSONArray().put("forged")),all,memory,skills));
    }
    @Test public void explicitSkillWritingWorksWithoutReceiptsButNeverOverwritesImports() throws Exception {
        LearningTools.Settings manual=new LearningTools.Settings(true,true,true,true,false);LearningTools tools=new LearningTools("请把检查流程保存为 skill 经验包","c");
        assertTrue(tools.execute("skills_save",packageArgs(),manual,memory,skills).getBoolean("saved"));
        skills.install(SkillStore.create("imported-pack","自有流程","不得被自动覆盖",null),0,"imported","file.zip","用户导入",null);
        assertThrows(IllegalStateException.class,()->new LearningTools("更新 imported-pack skill","c").execute("skills_save",packageArgs().put("name","imported-pack").put("expected_revision",1),all,memory,skills));
    }
    @Test public void disabledControlsBlockReadsAndWrites() {
        LearningTools tools=new LearningTools("普通聊天","c");LearningTools.Settings off=new LearningTools.Settings(false,true,true,false,true);
        assertThrows(IllegalStateException.class,()->tools.execute("memory_search",new JSONObject(),off,memory,skills));
        assertThrows(IllegalStateException.class,()->tools.execute("skills_list",new JSONObject(),off,memory,skills));
    }
    @Test public void updatingOwnSkillPreservesUnmentionedSupportingFilesAndChecksRevision() throws Exception {
        skills.install(SkillStore.create("phone-check","原描述","原流程",new JSONObject().put("references/check.md","保留的经验依据")),0,"model","old-chat","创建",null);
        LearningTools tools=new LearningTools("请更新 phone-check skill，补充验证步骤","new-chat");
        tools.execute("skills_save",packageArgs().put("expected_revision",1),all,memory,skills);
        assertEquals(2,skills.get("phone-check").getInt("revision"));
        assertEquals("保留的经验依据",skills.read("phone-check","references/check.md").getString("content"));
        assertThrows(IOException.class,()->new LearningTools("更新 phone-check skill","other-chat").execute("skills_save",packageArgs().put("expected_revision",1),all,memory,skills));
    }
}
