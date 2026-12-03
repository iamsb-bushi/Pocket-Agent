package io.github.iamsbbushi.pocketagent;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;

/** Official, user-funded DeepSeek API only; no model reverse proxy or anonymous fallback. */
final class DeepSeekProvider {
    static final String FLASH = "deepseek/deepseek-flash";
    static final String PRO = "deepseek/deepseek-v4-pro";
    static final String BASE_URL = "https://api.deepseek.com";
    static final String PRICING = "https://api-docs.deepseek.com/quick_start/pricing/";
    static final long CONTEXT_WINDOW = 1_000_000L;
    private DeepSeekProvider() {}

    static boolean isDeepSeek(String id) { return FLASH.equals(id) || PRO.equals(id); }

    static String nativeModel(String id) throws IOException {
        if (!isDeepSeek(id)) throw new IOException("只允许使用 DeepSeek 官方付费模型");
        return id;
    }

    /** V2 provider policy is enforced by the bundled runtime, not just the model picker. */
    static JSONArray providerPolicy() throws Exception {
        return new JSONArray()
                .put(new JSONObject().put("action", "provider.use").put("resource", "*").put("effect", "deny"))
                .put(new JSONObject().put("action", "provider.use").put("resource", "deepseek").put("effect", "allow"))
                .put(new JSONObject().put("action", "integration.use").put("resource", "opencode").put("effect", "deny"))
                .put(new JSONObject().put("action", "websearch.use").put("resource", "opencode").put("effect", "deny"));
    }

    static void writeGlobalPolicy(File home) throws Exception {
        File file = new File(home, ".config/opencode/opencode.jsonc");
        RuntimeBootstrap.writeText(file, new JSONObject().put("policies", providerPolicy()).toString());
    }

    static void configureProject(File project) throws Exception {
        File file = new File(project, "opencode.jsonc");
        JSONObject config = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        JSONObject models = new JSONObject().put("deepseek-flash", model("DeepSeek Flash", true))
                .put("deepseek-v4-pro", model("DeepSeek V4 Pro", false));
        JSONObject settings = new JSONObject().put("baseURL", BASE_URL);
        JSONObject provider = new JSONObject().put("name", "DeepSeek 官方 API（付费）")
                .put("env", new JSONArray().put("DEEPSEEK_API_KEY"))
                .put("package", "@opencode/ai/providers/deepseek")
                .put("body", new JSONObject().put("safety_check", new JSONObject().put("level", "high")))
                .put("settings", settings).put("models", models);
        config.put("model", FLASH);
        config.put("providers", new JSONObject().put("deepseek", provider));
        config.put("policies", providerPolicy());
        RuntimeBootstrap.writeText(file, config.toString());
    }

    private static JSONObject model(String name, boolean vision) throws Exception {
        JSONArray input = new JSONArray().put("text");
        if (vision) input.put("image");
        JSONObject capabilities = new JSONObject().put("tools", true).put("input", input)
                .put("output", new JSONArray().put("text"))
                .put("reasoning", new JSONObject().put("supported", true)).put("temperature", true);
        return new JSONObject().put("name", name).put("capabilities", capabilities)
                .put("limit", new JSONObject().put("context", CONTEXT_WINDOW).put("output", 8192));
    }
}
