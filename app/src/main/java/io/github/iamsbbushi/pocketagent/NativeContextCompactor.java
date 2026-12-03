package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** One owned V2 server for an explicit manual compaction, never a fake history truncation. */
final class NativeContextCompactor {
    private static final AtomicBoolean ACTIVE = new AtomicBoolean();
    private NativeContextCompactor() {}
    static boolean begin() { return ACTIVE.compareAndSet(false, true); }
    static boolean isRunning() { return ACTIVE.get(); }
    static void end() { ACTIVE.set(false); }

    static void compact(Context context, String conversationId, String session, String expectedModel) throws Exception {
        NativeContextStore.validateSession(session);
        if (PhoneAgentService.isRunning()) throw new IOException("请先等待当前任务结束");
        NativeContextStore.Snapshot snapshot = NativeContextStore.read(context, session, expectedModel);
        if (!snapshot.knownSession()) throw new IOException("原生会话不存在，未执行压缩");
        if (snapshot.reverted()) throw new IOException("会话存在未确认的回退，未执行压缩");
        String model = snapshot.nativeModel();
        if (model.isBlank() || !model.equals(expectedModel)) throw new IOException("会话模型已变化，请重新打开上下文面板");
        if (!DeepSeekProvider.isDeepSeek(model))
            throw new IOException("仅支持 DeepSeek 官方付费模型的会话压缩");

        Prefs prefs = new Prefs(context);
        boolean socks = prefs.useProxy(model);
        ModelConnectProxy proxy = null; Process server = null;
        try {
            RuntimeBootstrap.Paths paths = new OpenCodeRuntime(context).prepareRuntime(conversationId);
            if (PhoneAgentService.isRunning()) throw new IOException("任务已开始，未执行压缩");
            proxy = new ModelConnectProxy(socks, prefs.proxyHost(), prefs.proxyPort(), prefs.searchProxy());
            int proxyPort = proxy.start();
            String key = new DeepSeekCredentialStore(context).load();
            if (key == null || key.isBlank()) throw new IOException("请先在设置中填写 DeepSeek API Key");
            DeepSeekProvider.configureProject(paths.project);
            ProcessBuilder builder = RuntimeBootstrap.builder(paths, model, null, "http://127.0.0.1:" + proxyPort);
            builder.command().subList(4, builder.command().size()).clear();
            builder.command().addAll(List.of("serve", "--hostname", "127.0.0.1", "--port", "0", "--stdio"));
            Map<String,String> env = builder.environment();
            String password = randomToken(), streamToken = randomToken();
            env.put("OPENCODE_PASSWORD", password);
            env.put("PHONE_STREAM_TOKEN", streamToken);
            env.put("PHONE_COMPACTION_ONLY", "1");
            env.put("PHONE_USE_ENABLED", "0"); env.put("PHONE_WORKSPACE_ENABLED", "0");
            env.put("PHONE_OCR_ENABLED", "0"); env.put("PHONE_SEARCH_ENABLED", "0");
            env.put("PHONE_MEMORY_ENABLED", "0"); env.put("PHONE_SKILLS_ENABLED", "0");
            env.put("PHONE_SKILL_NAMES", "[]"); env.put("PHONE_WORKSPACE_DIR", paths.project.getAbsolutePath());
            env.put("DEEPSEEK_API_KEY", key);
            server = builder.start();
            Process owned = server;
            ArrayBlockingQueue<String> ready = new ArrayBlockingQueue<>(1);
            Thread reader = new Thread(() -> {
                try (BufferedReader lines = new BufferedReader(new InputStreamReader(owned.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = lines.readLine()) != null) {
                        String url = NativeV2Process.readyUrl(line);
                        if (url != null) ready.offer(url);
                    }
                } catch (IOException ignored) { }
                finally { ready.offer(""); }
            }, "opencode-compact-server-output");
            reader.setDaemon(true); reader.start();
            String origin = ready.poll(30, TimeUnit.SECONDS);
            if (origin == null || origin.isEmpty()) throw new IOException("OpenCode 本地压缩服务未就绪");
            NativeV2Process.verifyHealth(origin, password);
            NativeV2Process.verifyPhonePlugin(origin, password, paths.project, () -> false);
            String directory = URLEncoder.encode(paths.project.getCanonicalPath(), "UTF-8").replace("+", "%20");
            verifySummaryModel(readAgents(origin, password, directory), model);
            JSONObject ack = new JSONObject(new String(LoopbackHttp.compact(origin, session, password, directory), StandardCharsets.UTF_8));
            String id = acceptedId(ack, session);
            // A 200 above is only admission; wait for idle and inspect this exact compaction message.
            LoopbackHttp.waitForSession(origin, session, password, directory, 180000);
            JSONObject result = NativeContextStore.compactionResult(context, session, id);
            requireCompleted(result);
        } finally {
            try {
                if (server != null) {
                    try { server.getOutputStream().close(); } catch (IOException ignored) { }
                    try {
                        if (!server.waitFor(3, TimeUnit.SECONDS)) {
                            server.destroy(); if (!server.waitFor(2, TimeUnit.SECONDS)) server.destroyForcibly();
                        }
                    } catch (InterruptedException interrupted) {
                        server.destroyForcibly(); Thread.currentThread().interrupt();
                    }
                }
            } finally {
                if (proxy != null) proxy.close();
            }
        }
    }

    static String acceptedId(JSONObject ack, String session) throws IOException {
        JSONObject item = ack == null ? null : ack.optJSONObject("data");
        if (item == null || !session.equals(item.optString("sessionID")) || !"compaction".equals(item.optString("type")))
            throw new IOException("压缩请求返回格式无效，结果未确认");
        String id = item.optString("id");
        if (!id.matches("msg_[A-Za-z0-9]{8,80}")) throw new IOException("压缩任务标识无效，结果未确认");
        return id;
    }

    private static JSONObject readAgents(String origin, String password, String directory) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try {
                return new JSONObject(new String(LoopbackHttp.get(origin, "/api/agent", password, directory,
                        262144, 10000), StandardCharsets.UTF_8));
            } catch (IOException error) {
                // The V2 location may briefly return 503 while other plugins activate.
                if (!"OpenCode 本地服务返回 HTTP 503".equals(error.getMessage()) || System.nanoTime() >= deadline) throw error;
                Thread.sleep(250);
            }
        }
    }

    /** An alternate summary model could have different proxy/cost settings: fail closed. */
    static void verifySummaryModel(JSONObject response, String expectedModel) throws IOException {
        org.json.JSONArray agents = response == null ? null : response.optJSONArray("data");
        if (agents == null) throw new IOException("无法确认压缩模型，未发送请求");
        for (int i = 0; i < agents.length(); i++) {
            JSONObject agent = agents.optJSONObject(i);
            if (agent == null || !"compaction".equals(agent.optString("id"))) continue;
            if (!agent.has("model") || agent.isNull("model")) return;
            JSONObject model = agent.optJSONObject("model");
            if (model == null || !expectedModel.equals(NativeContextStore.modelId(model)))
                throw new IOException("压缩专用模型与当前会话模型不同，无法确认该模型的代理和费用，未发送请求");
            return;
        }
    }

    static void requireCompleted(JSONObject result) throws IOException {
        if (result == null) throw new IOException("压缩状态尚未确认，请稍后查看");
        if (!"completed".equals(result.optString("status"))) {
            JSONObject error = result.optJSONObject("error");
            String message = error == null ? "" : error.optString("message", "");
            String type = error == null ? "" : error.optString("type", "");
            if ("compaction.unavailable".equals(type)) message = "当前没有可供压缩的内容";
            else if ("provider.free-limit".equals(type)) message = "模型提供方限制了请求，请检查 API Key、余额或稍后重试";
            else if ("provider.auth".equals(type)) message = "模型认证失败，请检查模型或密钥设置";
            else if (message.contains("summary did not match the required template")) message = "模型未按要求生成摘要，请重试或切换模型";
            if (message.length() > 240) message = message.substring(0, 240) + "…";
            throw new IOException("压缩未完成" + (message.isBlank() ? "" : "：" + message));
        }
    }

    private static String randomToken() {
        byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
