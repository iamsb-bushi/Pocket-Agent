package io.github.iamsbbushi.pocketagent;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;

public final class NativeContextCompactorTest {
    private static JSONObject compaction(String provider, String model) throws Exception {
        JSONObject item = new JSONObject().put("id", "compaction");
        if (provider != null || model != null) {
            JSONObject ref = new JSONObject();
            if (provider != null) ref.put("providerID", provider);
            if (model != null) ref.put("id", model);
            item.put("model", ref);
        }
        return new JSONObject().put("data", new JSONArray().put(item));
    }

    @Test public void matchesOpenCodeNormalizedModelId() throws Exception {
        NativeContextCompactor.verifySummaryModel(compaction("opencode", "fixture"), "fixture");
    }

    @Test public void matchesNonOpenCodeNormalizedModelId() throws Exception {
        NativeContextCompactor.verifySummaryModel(
                compaction("deepseek", "deepseek-flash"), "deepseek/deepseek-flash");
    }

    @Test public void missingCompactionOrModelMeansSessionModelIsKept() throws Exception {
        NativeContextCompactor.verifySummaryModel(new JSONObject().put("data", new JSONArray()), "fixture");
        NativeContextCompactor.verifySummaryModel(
                new JSONObject().put("data", new JSONArray().put(new JSONObject().put("id", "other"))), "fixture");
        NativeContextCompactor.verifySummaryModel(
                new JSONObject().put("data", new JSONArray().put(new JSONObject().put("id", "compaction"))), "fixture");
    }

    @Test public void rejectsDifferentProvider() throws Exception {
        assertThrows(IOException.class,
                () -> NativeContextCompactor.verifySummaryModel(compaction("other-provider", "fixture"), "fixture"));
    }

    @Test public void rejectsMissingModelReferenceFields() throws Exception {
        assertThrows(IOException.class,
                () -> NativeContextCompactor.verifySummaryModel(compaction(null, "fixture"), "fixture"));
        assertThrows(IOException.class,
                () -> NativeContextCompactor.verifySummaryModel(compaction("opencode", null), "fixture"));
    }

    @Test public void rejectsDataThatIsNotAnArray() {
        assertThrows(IOException.class,
                () -> NativeContextCompactor.verifySummaryModel(new JSONObject().put("data", "not-an-array"), "fixture"));
    }

    @Test public void admissionIsNotCompletion() throws Exception {
        String session = "ses_1234567890abcdef", id = "msg_1234567890abcdef";
        JSONObject accepted = new JSONObject().put("data", new JSONObject().put("type", "compaction")
                .put("sessionID", session).put("id", id));
        assertEquals(id, NativeContextCompactor.acceptedId(accepted, session));
        assertThrows(IOException.class, () -> NativeContextCompactor.requireCompleted(null));
        assertThrows(IOException.class, () -> NativeContextCompactor.requireCompleted(new JSONObject().put("status", "running")));
        NativeContextCompactor.requireCompleted(new JSONObject().put("status", "completed"));
        assertThrows(IOException.class, () -> NativeContextCompactor.acceptedId(accepted, "ses_other000"));
    }

    @Test public void failureIsNotReportedAsSuccessAndKnownErrorsAreTranslated() throws Exception {
        JSONObject failed = new JSONObject().put("status", "failed")
                .put("error", new JSONObject().put("message", "synthetic model error"));
        assertTrue(assertThrows(IOException.class, () -> NativeContextCompactor.requireCompleted(failed))
                .getMessage().contains("synthetic model error"));
        JSONObject unavailable = new JSONObject().put("status", "failed")
                .put("error", new JSONObject().put("type", "compaction.unavailable").put("message", "Nothing to compact yet"));
        assertTrue(assertThrows(IOException.class, () -> NativeContextCompactor.requireCompleted(unavailable))
                .getMessage().contains("没有可供压缩"));
    }
}
