package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Owns a V2 foreground server's stdin lease and its CLI. No daemon or system service. */
final class NativeV2Process extends Process {
    private final Process server, client;
    private final PipedInputStream input = new PipedInputStream(256 * 1024);
    private final PipedOutputStream output;
    private final Object outputLock = new Object();
    private final Thread serverReader, clientReader, reaper;
    private volatile boolean closing;

    static Process start(ProcessBuilder builder, int prefixSize, BooleanSupplier cancelled) throws Exception {
        List<String> command = new ArrayList<>(builder.command());
        if (prefixSize < 1 || prefixSize >= command.size()) throw new IOException("OpenCode 启动命令无效");
        byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
        String password = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        List<String> serve = new ArrayList<>(command.subList(0, prefixSize));
        serve.addAll(List.of("serve", "--hostname", "127.0.0.1", "--port", "0", "--stdio"));
        ProcessBuilder background = new ProcessBuilder(serve).directory(builder.directory()).redirectErrorStream(true);
        background.environment().clear(); background.environment().putAll(builder.environment());
        background.environment().put("OPENCODE_PASSWORD", password);
        Process server = background.start();
        BufferedReader reader = new BufferedReader(new InputStreamReader(server.getInputStream(), StandardCharsets.UTF_8));
        BlockingQueue<String> ready = new LinkedBlockingQueue<>(1);
        // Start draining before waiting for readiness, but retain only bounded diagnostics.
        StringBuilder diagnostics = new StringBuilder();
        CompletableFuture<NativeV2Process> owner = new CompletableFuture<>();
        Thread serverReader = new Thread(() -> {
            try {
                String line;
                while ((line = reader.readLine()) != null) {
                    String url = readyUrl(line);
                    if (url != null && !owner.isDone()) { ready.offer(url); continue; }
                    if (line.startsWith("{")) {
                        NativeV2Process current = owner.get(35, TimeUnit.SECONDS);
                        current.writeLine(line);
                    } else synchronized (diagnostics) {
                        if (diagnostics.length() < 4096) diagnostics.append(line, 0, Math.min(line.length(), 4096-diagnostics.length())).append('\n');
                    }
                }
            } catch (Exception ignored) { /* Closing the owned process closes its pipes. */ }
            finally { ready.offer(""); }
        }, "opencode-v2-server-output");
        serverReader.setDaemon(true); serverReader.start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            String url = null;
            while (url == null && System.nanoTime() < deadline) {
                if (cancelled.getAsBoolean()) throw new InterruptedException("任务已停止");
                String candidate = ready.poll(100, TimeUnit.MILLISECONDS);
                if (candidate != null) {
                    if (candidate.isEmpty()) throw new IOException("OpenCode V2 本地服务启动失败：" + diagnostics);
                    url = candidate;
                }
            }
            if (url == null) throw new IOException("OpenCode V2 本地服务启动超过 30 秒");
            verifyHealth(url, password);
            if (!builder.environment().getOrDefault("PHONE_STREAM_TOKEN", "").isEmpty())
                verifyPhonePlugin(url, password, builder.directory(), cancelled);
            if (cancelled.getAsBoolean()) throw new InterruptedException("任务已停止");
            command.add(prefixSize + 1, "--server"); command.add(prefixSize + 2, url);
            builder.command(command);
            builder.environment().put("OPENCODE_PASSWORD", password);
            // Only the server connects remotely. The CLI must not send local credentials to a proxy.
            for (String key : List.of("HTTPS_PROXY","HTTP_PROXY","https_proxy","http_proxy","ALL_PROXY","all_proxy")) builder.environment().remove(key);
            // The official API key is required only by the server, never by the local CLI.
            builder.environment().remove("DEEPSEEK_API_KEY");
            NativeV2Process process = new NativeV2Process(server, builder.start(), serverReader);
            owner.complete(process);
            return process;
        } catch (Exception error) {
            owner.completeExceptionally(error);
            terminate(server);
            throw error;
        }
    }

    static String readyUrl(String line) {
        try {
            String url = new JSONObject(line).getString("url");
            URI uri = URI.create(url);
            return "http".equals(uri.getScheme()) && "127.0.0.1".equals(uri.getHost())
                    && uri.getPort() > 0 && uri.getPort() <= 65535 && uri.getUserInfo() == null
                    && (uri.getPath().isEmpty() || "/".equals(uri.getPath())) && uri.getQuery() == null
                    && uri.getFragment() == null ? url : null;
        } catch (Exception ignored) { return null; }
    }

    static void verifyHealth(String url, String password) throws Exception {
        byte[] bytes = LoopbackHttp.get(url, "/api/info", password, null, 65536, 5000);
        JSONObject info = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (!RuntimeBootstrap.VERSION.equals(info.optString("version"))) throw new IOException("本地 OpenCode 服务版本不匹配");
    }

    /** Fail closed: never submit a chat/agent prompt before the app's V2 guard is active. */
    static void verifyPhonePlugin(String url, String password, File project,
                                          BooleanSupplier cancelled) throws Exception {
        File expected = new File(project, ".opencode/plugins/native-stream.ts").getCanonicalFile();
        String directory = URLEncoder.encode(project.getCanonicalPath(), "UTF-8").replace("+", "%20");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            if (cancelled.getAsBoolean()) throw new InterruptedException("任务已停止");
            byte[] bytes = LoopbackHttp.get(url, "/api/plugin", password, directory, 262144, 3000);
            org.json.JSONArray plugins = new JSONObject(new String(bytes,StandardCharsets.UTF_8)).optJSONArray("data");
                if (plugins != null) for(int i=0;i<plugins.length();i++) {
                    JSONObject item=plugins.optJSONObject(i);
                    if(item==null || !"phone.runtime-v2".equals(item.optString("id")))continue;
                    JSONObject source=item.optJSONObject("source"),state=item.optJSONObject("state"),features=item.optJSONObject("features");
                    if(source==null || !"local".equals(source.optString("type")) || source.optString("path").isBlank()
                            || !expected.equals(new File(source.optString("path")).getCanonicalFile())
                            || features==null || !features.optBoolean("server"))
                        throw new IOException("OpenCode 手机工具插件来源不匹配，已停止任务");
                    String status=state==null?"":state.optString("status");
                    if("active".equals(status))return;
                    if("failed".equals(status)||"error".equals(status))throw new IOException("OpenCode 手机工具插件加载失败，已停止任务");
                }
            Thread.sleep(250);
        }
        throw new IOException("OpenCode 手机工具插件未在 30 秒内就绪，已停止任务");
    }

    private NativeV2Process(Process server, Process client, Thread serverReader) throws IOException {
        this.server=server; this.client=client; this.serverReader=serverReader; output=new PipedOutputStream(input);
        clientReader = new Thread(() -> {
            try (BufferedReader reader=new BufferedReader(new InputStreamReader(client.getInputStream(),StandardCharsets.UTF_8))) {
                String line; while ((line=reader.readLine())!=null) writeLine(line);
            } catch (IOException ignored) {}
        },"opencode-v2-cli-output");
        clientReader.setDaemon(true); clientReader.start();
        reaper = new Thread(() -> {
            try {
                client.waitFor();
                // Close the lease even when the CLI exits normally: no leaked background server.
                try { server.getOutputStream().close(); } catch(IOException ignored) {}
                if (!server.waitFor(3,TimeUnit.SECONDS)) terminate(server);
                serverReader.join(); clientReader.join();
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); terminate(server); }
            finally { try { output.close(); } catch(IOException ignored) {} }
        },"opencode-v2-owner");
        reaper.setDaemon(true); reaper.start();
    }

    private void writeLine(String line) throws IOException {
        synchronized(outputLock) { output.write((line+"\n").getBytes(StandardCharsets.UTF_8)); output.flush(); }
    }
    private static void terminate(Process process) {
        try { process.getOutputStream().close(); } catch(IOException ignored) {}
        process.destroy(); if(process.isAlive())process.destroyForcibly();
    }
    @Override public OutputStream getOutputStream(){return client.getOutputStream();}
    @Override public InputStream getInputStream(){return input;}
    @Override public InputStream getErrorStream(){return new ByteArrayInputStream(new byte[0]);}
    @Override public int waitFor() throws InterruptedException { reaper.join(); return client.exitValue(); }
    @Override public boolean waitFor(long timeout,TimeUnit unit)throws InterruptedException { reaper.join(Math.max(1,unit.toMillis(timeout)));return !reaper.isAlive(); }
    @Override public int exitValue(){if(reaper.isAlive())throw new IllegalThreadStateException();return client.exitValue();}
    @Override public boolean isAlive(){return reaper.isAlive();}
    @Override public void destroy(){if(closing)return;closing=true;terminate(client);terminate(server);try{input.close();}catch(IOException ignored){}}
    @Override public Process destroyForcibly(){destroy();return this;}
}
