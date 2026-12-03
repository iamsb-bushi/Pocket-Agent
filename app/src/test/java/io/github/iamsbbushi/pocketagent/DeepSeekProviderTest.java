package io.github.iamsbbushi.pocketagent;

import static org.junit.Assert.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class DeepSeekProviderTest {
    @Test public void onlyOfficialPaidModelsAreSelectable() throws Exception {
        assertEquals(2, ModelRegistry.all().size());
        assertNotNull(ModelRegistry.find(DeepSeekProvider.FLASH));
        assertNotNull(ModelRegistry.find(DeepSeekProvider.PRO));
        for (String id : List.of("big-pickle", "opencode/big-pickle", "deepseek-v4.1-flash-free", "deepseek/deepseek-flash-free", "other/model")) {
            assertNull(ModelRegistry.find(id));
            assertThrows(java.io.IOException.class, () -> DeepSeekProvider.nativeModel(id));
        }
        assertThrows(UnsupportedOperationException.class, () -> ModelRegistry.update(List.of()));
        assertEquals(DeepSeekProvider.FLASH, DeepSeekProvider.nativeModel(DeepSeekProvider.FLASH));
    }

    @Test public void projectUsesOnlyOfficialEndpointAndSafetyReview() throws Exception {
        File dir = Files.createTempDirectory("paid-provider-").toFile();
        File config = new File(dir, "opencode.jsonc");
        Files.write(config.toPath(), "{\"permission\":{\"*\":\"deny\"}}".getBytes(StandardCharsets.UTF_8));
        DeepSeekProvider.configureProject(dir);
        JSONObject root = new JSONObject(new String(Files.readAllBytes(config.toPath()), StandardCharsets.UTF_8));
        assertEquals(DeepSeekProvider.FLASH, root.getString("model"));
        JSONObject providers = root.getJSONObject("providers");
        assertEquals(1, providers.length());
        JSONObject deepseek = providers.getJSONObject("deepseek");
        JSONObject settings = deepseek.getJSONObject("settings");
        assertEquals("https://api.deepseek.com", settings.getString("baseURL"));
        assertEquals("high", deepseek.getJSONObject("body").getJSONObject("safety_check").getString("level"));
        assertEquals(2, deepseek.getJSONObject("models").length());
        assertEquals("DEEPSEEK_API_KEY", deepseek.getJSONArray("env").getString(0));
        assertFalse(root.toString().contains("Bearer public"));
        JSONArray policies = root.getJSONArray("policies");
        assertEquals("deny", policies.getJSONObject(0).getString("effect"));
        assertEquals("deepseek", policies.getJSONObject(1).getString("resource"));
    }

    @Test public void contentFilterIsDetectedWithoutMisclassifyingOtherErrors() throws Exception {
        assertTrue(OpenCodeRuntime.isContentFiltered(new JSONObject().put("type", "error")
                .put("error", new JSONObject().put("type", "provider.content-filter"))));
        assertFalse(OpenCodeRuntime.isContentFiltered(new JSONObject().put("type", "error")
                .put("error", new JSONObject().put("type", "provider.auth"))));
        NativeEventStream stream = new NativeEventStream("fixture");
        JSONObject event = new JSONObject().put("type", "phone_stream_event").put("token", "fixture")
                .put("sessionID", "ses_test1234").put("event", new JSONObject().put("type", "session.error")
                        .put("properties", new JSONObject().put("error", new JSONObject()
                                .put("type", "provider.content-filter").put("message", "Provider blocked the response"))));
        assertTrue(OpenCodeRuntime.isContentFiltered(stream.accept(event).forwarded()));
    }

    @Test public void openCodeHostIsBlockedByTheOutboundForwarder() {
        assertTrue(ModelConnectProxy.blockedProviderHost("opencode.ai"));
        assertTrue(ModelConnectProxy.blockedProviderHost("models.opencode.ai"));
        assertFalse(ModelConnectProxy.blockedProviderHost("api.deepseek.com"));
        assertFalse(ModelConnectProxy.blockedProviderHost("notopencode.ai"));
    }
}
