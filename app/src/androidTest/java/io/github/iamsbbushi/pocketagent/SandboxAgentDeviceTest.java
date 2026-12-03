package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

/** Opt-in online test: isolated files/preferences; a test-only guard permits only one `id` shell call. */
@RunWith(AndroidJUnit4.class)
public class SandboxAgentDeviceTest {
    @Test public void offlineReadOnlyShizukuIdPreservesRotation() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        int auto = android.provider.Settings.System.getInt(context.getContentResolver(),
                android.provider.Settings.System.ACCELEROMETER_ROTATION, -1);
        int rotation = android.provider.Settings.System.getInt(context.getContentResolver(),
                android.provider.Settings.System.USER_ROTATION, -1);
        long deadline = android.os.SystemClock.uptimeMillis() + 10000;
        while (!ShizukuShell.authorized() && android.os.SystemClock.uptimeMillis() < deadline) Thread.sleep(100);
        assertTrue("Shizuku must already be started and authorized", ShizukuShell.authorized());
        JSONObject result = ShizukuShell.get(context).execute("id", 5000, 4096);
        assertTrue(result.toString(), result.optBoolean("ok"));
        assertTrue(result.toString(), result.optString("output").contains("uid=2000"));
        assertEquals(auto, android.provider.Settings.System.getInt(context.getContentResolver(),
                android.provider.Settings.System.ACCELEROMETER_ROTATION, -1));
        assertEquals(rotation, android.provider.Settings.System.getInt(context.getContentResolver(),
                android.provider.Settings.System.USER_ROTATION, -1));
        Bundle report = new Bundle(); report.putString("stream", "SHIZUKU_READ_ONLY_ID_PASS uid=2000 rotation_unchanged=true\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(2, report);
    }

    @org.junit.Ignore("Legacy online free-model fixture is not part of paid-only builds")
    @Test public void legacyOnlineFreeModelFixture() throws Exception {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertNull("Refuse to reuse the user's in-memory ChatStore", ChatStore.loaded());
        for (String field : new String[]{"memory", "skills"}) {
            Field owner = AppStorage.class.getDeclaredField(field); owner.setAccessible(true);
            assertNull("Refuse to reuse user " + field, owner.get(null));
        }
        File root = new File(base.getCacheDir(), "agent-v2-sandbox-" + UUID.randomUUID());
        assertTrue(root.mkdirs());
        File sandboxFiles = new File(root, "files"); assertTrue(sandboxFiles.mkdirs());
        String prefsName = "agent_v2_sandbox_" + UUID.randomUUID().toString().replace("-", "");
        Context sandbox = new ContextWrapper(base) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getFilesDir() { return sandboxFiles; }
            @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                return base.getSharedPreferences(prefsName, mode);
            }
        };
        try {
            Prefs prefs = new Prefs(sandbox);
            prefs.setMemoryEnabled(false); prefs.setSkillsEnabled(false); prefs.setSearchEnabled(false);
            prefs.setUseProxy(DeepSeekProvider.FLASH, false);
            long binderDeadline = android.os.SystemClock.uptimeMillis() + 10000;
            while (!ShizukuShell.authorized() && android.os.SystemClock.uptimeMillis() < binderDeadline) Thread.sleep(100);
            assertTrue("Shizuku must already be started and authorized; test never requests permissions", ShizukuShell.authorized());

            RuntimeBootstrap.Paths paths = RuntimeBootstrap.prepare(sandbox, "phone-project");
            File configDir = new File(paths.project, ".opencode"), tools = new File(configDir, "tools");
            RuntimeBootstrap.mkdir(tools);
            Field source = OpenCodeRuntime.class.getDeclaredField("PHONE_TOOLS"); source.setAccessible(true);
            RuntimeBootstrap.writeText(new File(tools, "phone.ts"), (String) source.get(null));
            for (String name : new String[]{"memory", "skills", "vision", "android", "network"})
                copyAsset(base, name + "-tools.ts", new File(tools, name + ".ts"));
            for (String name : new String[]{"phone-policy.mjs", "native-stream-events.mjs"})
                copyAsset(base, name, new File(configDir, name));
            String plugin;
            try (InputStream input = base.getAssets().open("native-v2-plugin.mjs")) {
                plugin = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
            String filter = "export function toolEnabled(name, options) {";
            String hook = "    await ctx.tool.hook('execute.before', event => {";
            assertTrue(plugin.contains(filter)); assertTrue(plugin.contains(hook));
            plugin = plugin.replace(filter, filter + "\n  return name === 'phone_shell' && options.phone\n/*test-only*/")
                    .replace(hook, "    let sandboxShellUsed = false\n" + hook
                            + "\n      if (event.tool !== 'phone_shell' || event.input?.command !== 'id' || sandboxShellUsed) "
                            + "throw new Error('Sandbox allows exactly one id command only')\n      sandboxShellUsed = true");
            RuntimeBootstrap.writeText(new File(configDir, "native-v2-plugin.mjs"), plugin);
            RuntimeBootstrap.writeText(new File(configDir, "plugins/native-stream.ts"), "export { default } from '../native-v2-plugin.mjs'\n");
            RuntimeBootstrap.writeText(new File(paths.project, "AGENTS.md"),
                    "The only allowed test action is exactly one phone_shell call with command id. Never read the screen or modify files.\n");
            RuntimeBootstrap.writeText(new File(paths.project, "opencode.jsonc"),
                    "{\"$schema\":\"https://opencode.ai/config.json\",\"permission\":{\"*\":\"allow\"},\"lsp\":false,\"formatter\":false}");

            String token = UUID.randomUUID().toString().replace("-", "");
            try (PhoneUseBridgeServer bridge = new PhoneUseBridgeServer(sandbox, token, true, false, "sandbox", "sandbox");
                 ModelConnectProxy proxy = new ModelConnectProxy(false, prefs.proxyHost(), prefs.proxyPort(), false)) {
                int port = bridge.start();
                ProcessBuilder builder = RuntimeBootstrap.builder(paths, DeepSeekProvider.FLASH, "Isolated phone test",
                        "http://127.0.0.1:" + proxy.start());
                Map<String, String> env = builder.environment();
                env.put("PHONE_USE_URL", "http://127.0.0.1:" + port + "/tool");
                env.put("PHONE_USE_TOKEN", token); env.put("PHONE_STREAM_TOKEN", token);
                env.put("PHONE_USE_ENABLED", "1"); env.put("PHONE_WORKSPACE_ENABLED", "0");
                env.put("PHONE_OCR_ENABLED", "0"); env.put("PHONE_SEARCH_ENABLED", "0");
                env.put("PHONE_MEMORY_ENABLED", "0"); env.put("PHONE_SKILLS_ENABLED", "0");
                env.put("PHONE_SKILL_NAMES", "[]"); env.put("PHONE_WORKSPACE_DIR", paths.project.getAbsolutePath());
                Process process = RuntimeBootstrap.start(builder);
                ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
                timer.schedule(process::destroyForcibly, 150, TimeUnit.SECONDS);
                StringBuilder output = new StringBuilder();
                try {
                    process.getOutputStream().write(("This is one isolated test. Call phone_shell exactly once with the exact "
                            + "command id, then report the returned UID. Do not call other tools, read the screen, or modify anything.")
                            .getBytes(StandardCharsets.UTF_8));
                    process.getOutputStream().close();
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null)
                            if (output.length() < 256 * 1024) output.append(line).append('\n');
                    }
                    int exit = process.waitFor();
                    String log = output.toString();
                    assertEquals("Isolated runtime failed:\n" + log, 0, exit);
                    assertTrue("Model did not call the real phone_shell:\n" + log, log.contains("phone_shell"));
                    assertTrue("Shizuku did not return shell UID:\n" + log, log.contains("uid=2000"));
                    assertTrue("Shizuku execution binder did not connect", ShizukuShell.executionConnected());
                    Bundle report = new Bundle(); report.putString("stream", "SANDBOX_REAL_MODEL_SHIZUKU_ID_PASS no_user_memory=true no_screen=true\n");
                    InstrumentationRegistry.getInstrumentation().sendStatus(2, report);
                } finally { timer.shutdownNow(); process.destroyForcibly(); }
            }
        } finally {
            base.deleteSharedPreferences(prefsName);
            if (!root.getCanonicalPath().startsWith(base.getCacheDir().getCanonicalPath() + "/agent-v2-sandbox-"))
                throw new IllegalStateException("Refusing unsafe sandbox cleanup");
            try (java.util.stream.Stream<Path> paths = Files.walk(root.toPath())) {
                paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try { Files.delete(path); } catch (Exception error) { throw new RuntimeException(error); }
                });
            }
        }
    }

    private static void copyAsset(Context context, String name, File target) throws Exception {
        RuntimeBootstrap.mkdir(target.getParentFile());
        try (InputStream input = context.getAssets().open(name)) {
            Files.copy(input, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
