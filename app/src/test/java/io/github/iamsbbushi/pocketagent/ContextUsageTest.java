package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public final class ContextUsageTest {
    private JSONObject message(long input, long output, long reasoning, long read, long write) throws Exception {
        return new JSONObject().put("model", new JSONObject().put("id", "fixture-model"))
                .put("tokens", new JSONObject().put("input", input).put("output", output)
                        .put("reasoning", reasoning).put("cache", new JSONObject().put("read", read).put("write", write)));
    }

    @Test public void totalIncludesInputOutputReasoningAndBothCacheCounters() throws Exception {
        ContextUsage usage = ContextUsage.fromAssistant(message(100, 20, 30, 40, 10), 400, false);
        assertNotNull(usage);
        assertEquals(100, usage.input);
        assertEquals(20, usage.output);
        assertEquals(30, usage.reasoning);
        assertEquals(40, usage.cacheRead);
        assertEquals(10, usage.cacheWrite);
        assertEquals(200, usage.used);
        assertEquals("fixture-model", usage.modelId);
        assertEquals(Integer.valueOf(50), usage.percentage());
        assertEquals("200 tokens / 400 tokens (50%)", usage.format());
    }

    @Test public void absentOrZeroUsageIsNotInvented() throws Exception {
        assertNull(ContextUsage.fromAssistant(new JSONObject(), 100, false));
        assertNull(ContextUsage.fromAssistant(message(0, 0, 0, 0, 0), 100, false));
        assertNull(ContextUsage.fromAssistant(null, 100, false));
    }

    @Test public void malformedNegativeAndFractionalCountersAreRejected() throws Exception {
        assertNull(ContextUsage.fromAssistant(new JSONObject().put("tokens", "bad"), 100, false));
        JSONObject negative = message(1, 0, 0, 0, 0);
        negative.getJSONObject("tokens").put("input", -1);
        assertNull(ContextUsage.fromAssistant(negative, 100, false));
        JSONObject fractional = message(1, 0, 0, 0, 0);
        fractional.getJSONObject("tokens").put("input", 1.5);
        assertNull(ContextUsage.fromAssistant(fractional, 100, false));
    }

    @Test public void overflowingTotalIsRejected() throws Exception {
        assertNull(ContextUsage.fromAssistant(message(Long.MAX_VALUE, 1, 0, 0, 0), 0, false));
    }

    @Test public void unknownLimitOmitsPercentAndStaleIsVisible() throws Exception {
        ContextUsage usage = ContextUsage.fromAssistant(message(1_500, 0, 0, 0, 0), 0, true);
        assertNotNull(usage);
        assertEquals(0, usage.limit);
        assertNull(usage.percentage());
        assertTrue(usage.format().contains("窗口未知"));
        assertFalse(usage.format().contains("%"));
        assertTrue(usage.format().contains("可能已过期"));
    }

    @Test public void invalidNegativeLimitBecomesUnknownAndMissingModelIsEmpty() throws Exception {
        JSONObject data = message(1, 0, 0, 0, 0);
        data.remove("model");
        ContextUsage usage = ContextUsage.fromAssistant(data, -5, false);
        assertNotNull(usage);
        assertEquals("", usage.modelId);
        assertNull(usage.percentage());
    }

    @Test public void usageAboveWindowIsNotMisrepresentedAsExactlyFull() throws Exception {
        ContextUsage usage = ContextUsage.fromAssistant(message(150, 0, 0, 0, 0), 100, false);
        assertEquals(Integer.valueOf(150), usage.percentage());
    }
}
