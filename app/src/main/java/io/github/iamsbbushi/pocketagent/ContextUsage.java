package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;

/** Token usage reported for one completed OpenCode assistant step. */
public final class ContextUsage {
    public final long input;
    public final long output;
    public final long reasoning;
    public final long cacheRead;
    public final long cacheWrite;
    public final long used;
    /** Zero means the caller does not know the model's context window. */
    public final long limit;
    public final boolean stale;
    public final String modelId;

    private ContextUsage(long input, long output, long reasoning, long cacheRead, long cacheWrite,
                         long used, long limit, boolean stale, String modelId) {
        this.input = input;
        this.output = output;
        this.reasoning = reasoning;
        this.cacheRead = cacheRead;
        this.cacheWrite = cacheWrite;
        this.used = used;
        this.limit = limit > 0 ? limit : 0;
        this.stale = stale;
        this.modelId = modelId;
    }

    /**
     * Parses a V2 assistant message object (not its wrapper). Returns null when usage is absent,
     * zero, malformed, negative, or cannot be represented without overflow.
     */
    public static ContextUsage fromAssistant(JSONObject data, long limit, boolean stale) {
        if (data == null) return null;
        JSONObject tokens = data.optJSONObject("tokens");
        if (tokens == null) return null;
        JSONObject cache = tokens.optJSONObject("cache");
        if (cache == null) return null;
        Long input = nonNegativeInteger(tokens, "input");
        Long output = nonNegativeInteger(tokens, "output");
        Long reasoning = nonNegativeInteger(tokens, "reasoning");
        Long cacheRead = nonNegativeInteger(cache, "read");
        Long cacheWrite = nonNegativeInteger(cache, "write");
        if (input == null || output == null || reasoning == null || cacheRead == null || cacheWrite == null) return null;
        try {
            long used = Math.addExact(Math.addExact(Math.addExact(Math.addExact(input, output), reasoning), cacheRead), cacheWrite);
            if (used == 0) return null;
            JSONObject model = data.optJSONObject("model");
            String modelId = model == null ? "" : model.optString("id", "");
            return new ContextUsage(input, output, reasoning, cacheRead, cacheWrite, used, limit, stale, modelId);
        } catch (ArithmeticException overflow) {
            return null;
        }
    }

    /** Percentage is unknown when no positive model context limit was supplied. */
    public Integer percentage() {
        if (limit <= 0) return null;
        return (int) Math.min(Integer.MAX_VALUE, Math.round((double) used * 100.0 / (double) limit));
    }

    /** Human-readable usage, omitting percentage when the model window is unknown. */
    public String format() {
        String result = formatCount(used);
        if (limit > 0) result += " / " + formatCount(limit) + " (" + percentage() + "%)";
        else result += " (窗口未知)";
        if (stale) result += " · 可能已过期";
        return result;
    }

    private static Long nonNegativeInteger(JSONObject object, String key) {
        Object value = object.opt(key);
        if (!(value instanceof Number)) return null;
        try {
            long result = new java.math.BigDecimal(value.toString()).longValueExact();
            return result < 0 ? null : result;
        } catch (NumberFormatException | ArithmeticException invalid) {
            return null;
        }
    }

    private static String formatCount(long value) {
        if (value < 1_000) return value + " tokens";
        return String.format(java.util.Locale.ROOT, "%.1fk tokens", value / 1_000.0);
    }
}
