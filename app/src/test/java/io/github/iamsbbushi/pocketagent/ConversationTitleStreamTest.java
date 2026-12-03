package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import static org.junit.Assert.*;
public final class ConversationTitleStreamTest {
    @Test public void metadataNeverAppearsDuringAnySplitAndTitleOnlyEmitsOnce(){
        String value="OPENCODE_UPLOAD_TEST_8427\n<opencode_title_nonce1>附件校验码读取</opencode_title_nonce1>";
        ConversationTitleStream stream=new ConversationTitleStream("nonce1");int titles=0;
        for(int i=0;i<=value.length();i++){
            ConversationTitleStream.View view=stream.update(value.substring(0,i),false);
            assertTrue("Leaked metadata: "+view.body(),"OPENCODE_UPLOAD_TEST_8427".startsWith(view.body()));
            if(!view.title().isEmpty()){titles++;assertEquals("附件校验码读取",view.title());}
        }
        assertEquals(1,titles);assertEquals("OPENCODE_UPLOAD_TEST_8427",stream.update(value,true).body());assertEquals("",stream.update(value,true).title());
    }
    @Test public void disabledNamingNeverModifiesBody(){
        ConversationTitleStream stream=new ConversationTitleStream(null);assertEquals("",stream.instructions());
        assertEquals("正文\n<opencode_title_other>x",stream.update("正文\n<opencode_title_other>x",false).body());
    }
    @Test public void anotherTurnsNonceDoesNotHideBody(){
        ConversationTitleStream stream=new ConversationTitleStream("nonce1");String raw="正文\n<opencode_title_other>other</opencode_title_other>";
        assertEquals(raw,stream.update(raw,true).body());assertEquals("",stream.update(raw,true).title());
    }
    @Test public void possiblePrefixRestoredAtEndAndIncompleteMetadataDoesNotInventTitle(){
        ConversationTitleStream stream=new ConversationTitleStream("nonce1");assertEquals("正文",stream.update("正文\n<opencode_",false).body());
        assertEquals("正文\n<opencode_",stream.update("正文\n<opencode_",true).body());
        assertEquals("正文",stream.update("正文\n<opencode_title_nonce1>unfinished",true).body());assertEquals("",stream.update("正文\n<opencode_title_nonce1>unfinished",true).title());
    }
    @Test public void ordinarySnapshotsStayIdenticalAndDefaultTitleRejected(){
        ConversationTitleStream stream=new ConversationTitleStream("nonce1");assertEquals("正文\n\n第二段",stream.update("正文\n\n第二段",true).body());
        assertEquals("",stream.update("正文\n<opencode_title_nonce1>Phone Use</opencode_title_nonce1>",true).title());
    }
    @Test public void instructionsAreTaskIndependentAndNonceCannotInjectInstructions(){
        assertTrue(new ConversationTitleStream("abc").instructions().contains("<opencode_title_abc>"));
        try{new ConversationTitleStream("bad>prompt");fail();}catch(IllegalArgumentException expected){}
    }
}
