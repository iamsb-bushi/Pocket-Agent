package io.github.iamsbbushi.pocketagent;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
public class OcrResultTest {
    @Test public void structuredTranscriptionPreservesUncertaintyAndModel()throws Exception{
        JSONObject value=OcrResult.parse("{\"text\":\"OCR 7426\",\"language\":\"zh\",\"uncertain\":false}","muse",1024,1600);
        assertEquals("OCR 7426",value.getString("text"));assertFalse(value.getBoolean("uncertain"));assertEquals("muse",value.getString("model"));assertEquals(1024,value.getInt("image_width"));
    }
    @Test public void fencedAndPlainTextAreUsableButPlainIsMarkedUncertain()throws Exception{
        assertEquals("text",OcrResult.parse("```json\n{\"text\":\"text\"}\n```","v",1,1).getString("text"));
        assertTrue(OcrResult.parse("possible word","v",1,1).getBoolean("uncertain"));
    }
    @Test(expected=IllegalArgumentException.class)public void missingTextFieldIsNotInvented()throws Exception{OcrResult.parse("{\"irrelevant\":true}","v",1,1);}
    @Test(expected=IllegalArgumentException.class)public void oversizedTranscriptionIsRejected()throws Exception{OcrResult.parse("x".repeat(16001),"v",1,1);}
    @Test public void ocrUsesOnlyPaidVisionModel(){assertEquals(1,ModelRegistry.visionModels().size());assertEquals(DeepSeekProvider.FLASH,ModelRegistry.visionModels().get(0).id);assertNull(ModelRegistry.find("big-pickle"));assertEquals(2,ModelRegistry.all().size());}
}
