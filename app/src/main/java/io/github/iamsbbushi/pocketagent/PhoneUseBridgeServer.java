package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PhoneUseBridgeServer implements AutoCloseable {
    private static final int MAX_HEADER = 48 * 1024;
    private static final int MAX_BODY = 512 * 1024;

    private final String token;
    private final PhoneController controller;
    private final VisionOcrClient vision;
    private volatile java.util.function.Consumer<Boolean> phoneActivity=active->{};
    private final Context context;
    private final boolean phoneEnabled;
    private final boolean workspaceEnabled;
    private final AndroidDevTools androidDev;
    private volatile NetworkDownloads downloads;
    private final String prompt, conversationId;
    private final LearningTools learning;
    private final MemoryStore learningMemory;
    private final SkillStore learningSkills;
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private volatile boolean running;
    private ServerSocket listener;
    private Thread acceptThread;

    public PhoneUseBridgeServer(Context context, String token) {
        this(context, token, true, "", "");
    }

    PhoneUseBridgeServer(Context context, String token, boolean phoneEnabled, String prompt, String conversationId) {
        this(context, token, phoneEnabled, prompt, conversationId, null, null);
    }
    PhoneUseBridgeServer(Context context, String token, boolean phoneEnabled, String prompt, String conversationId,
                         MemoryStore learningMemory, SkillStore learningSkills) {
        this(context,token,phoneEnabled,false,prompt,conversationId,learningMemory,learningSkills);
    }
    PhoneUseBridgeServer(Context context, String token, boolean phoneEnabled, boolean workspaceEnabled, String prompt, String conversationId) {
        this(context,token,phoneEnabled,workspaceEnabled,prompt,conversationId,null,null);
    }
    private PhoneUseBridgeServer(Context context, String token, boolean phoneEnabled, boolean workspaceEnabled, String prompt, String conversationId,
                         MemoryStore learningMemory, SkillStore learningSkills) {
        this.token = token;
        this.context = context.getApplicationContext();
        this.phoneEnabled = phoneEnabled;
        this.workspaceEnabled = workspaceEnabled;
        this.androidDev = new AndroidDevTools(context);
        this.prompt = prompt;
        this.conversationId = conversationId;
        this.learning = new LearningTools(prompt, conversationId);
        this.learningMemory = learningMemory; this.learningSkills = learningSkills;
        this.controller = new PhoneController(context);
        this.vision = new VisionOcrClient(context);
    }

    public synchronized int start() throws IOException {
        if (running) return listener.getLocalPort();
        listener = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        running = true;
        acceptThread = new Thread(this::acceptLoop, "phone-use-bridge");
        acceptThread.start();
        return listener.getLocalPort();
    }
    void setPhoneActivityListener(java.util.function.Consumer<Boolean> listener){phoneActivity=listener;}

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = listener.accept();
                workers.execute(() -> handle(socket));
            } catch (SocketException exception) {
                if (running) running = false;
            } catch (IOException exception) {
                if (running) running = false;
            }
        }
    }

    private void handle(Socket socket) {
        try (Socket client = socket;
             BufferedInputStream input = new BufferedInputStream(client.getInputStream());
             BufferedOutputStream output = new BufferedOutputStream(client.getOutputStream())) {
            client.setSoTimeout(30_000);
            Request request = readRequest(input);
            if ("GET".equals(request.method) && "/health".equals(request.path)) {
                writeJson(output, 200, new JSONObject()
                        .put("ok", true)
                        .put("accessibility", PhoneUseAccessibilityService.isReady())
                        .put("shizuku_authorized", ShizukuShell.authorized()));
                return;
            }
            if (!"POST".equals(request.method) || !"/tool".equals(request.path)) {
                writeError(output, 404, "接口不存在");
                return;
            }
            if (!constantTimeEquals(token, request.headers.get("x-phone-use-token"))) {
                writeError(output, 401, "Phone Use token 无效");
                return;
            }
            JSONObject payload = new JSONObject(new String(request.body, StandardCharsets.UTF_8));
            String action = payload.optString("action", "");
            JSONObject args = payload.optJSONObject("args");
            if (args == null) args = new JSONObject();
            try {
                JSONObject result;
                if ("network_download".equals(action)) {
                    if(!workspaceEnabled)throw new IllegalStateException("文件下载需要全能 Work 模式");
                    Prefs prefs=new Prefs(context);
                    if(!running||!prefs.searchEnabled())throw new IllegalStateException("联网下载已关闭或任务已停止");
                    NetworkDownloads downloader;
                    synchronized(this) {
                        if(!running)throw new IllegalStateException("任务已停止");
                        if(downloads==null)downloads=new NetworkDownloads(AppStorage.workspace(context),()->running&&new Prefs(context).searchEnabled(),
                                (url,proxy)->(java.net.HttpURLConnection)url.openConnection(proxy),new AndroidDownloadPublish(context));
                        downloader=downloads;
                    }
                    java.net.Proxy route=prefs.searchProxy()
                            ?new java.net.Proxy(java.net.Proxy.Type.SOCKS,java.net.InetSocketAddress.createUnresolved(prefs.proxyHost(),prefs.proxyPort())):java.net.Proxy.NO_PROXY;
                    result=downloader.download(args,route);
                } else if (action.startsWith("android_")) {
                    if ((AndroidReverseEngine.isAction(action) || "android_create_project".equals(action) || "android_build".equals(action) || "android_install_dependencies".equals(action)) && !workspaceEnabled)
                        throw new IllegalStateException("Android 工程创建 / 编译需要全能 Work 模式");
                    if (!running) throw new IllegalStateException("任务已停止");
                    result = androidDev.execute(action,args);
                } else if (action.startsWith("memory_") || action.startsWith("skills_")) result = learningAction(action, args);
                else if("vision_ocr_image".equals(action)){
                    if(!new Prefs(context).ocrEnabled())throw new IllegalStateException("图像 OCR 已关闭");
                    String focus=args.optString("focus");if(focus.length()>1000)throw new IllegalArgumentException("OCR focus 过长");
                    java.io.File image=AppStorage.workspace(context).resolve(args.getString("filePath"));
                    result=OcrImages.recognize(context,vision,OcrImages.read(image),focus).put("source","workspace_image");
                }else {
                    if (!phoneEnabled) throw new IllegalStateException("本轮没有启用 Phone Use");
                    if(!running)throw new IllegalStateException("手机任务已停止");
                    if(!"capabilities".equals(action))phoneActivity.accept(true);
                    if("ocr_screen".equals(action)){
                        if(!new Prefs(context).ocrEnabled())throw new IllegalStateException("图像 OCR 已关闭");
                        String focus=args.optString("focus");if(focus.length()>1000)throw new IllegalArgumentException("OCR focus 过长");
                        result=OcrImages.recognize(context,vision,controller.captureScreenshot(),focus).put("source","phone_screenshot");
                    }else result = controller.execute(action, args);
                }
                writeJson(output, 200, result);
            } catch (Exception exception) {
                if(!action.startsWith("memory_")&&!action.startsWith("skills_")&&!action.startsWith("vision_")&&!action.startsWith("android_")&&!"network_download".equals(action))phoneActivity.accept(false);
                writeError(output, 400, safeMessage(exception));
            }
        } catch (Exception ignored) {
            // A child process disconnect must not stop the bridge.
        }
    }

    void recordTool(JSONObject event) { learning.recordTool(event); }

    private JSONObject learningAction(String action, JSONObject args) throws Exception {
        Prefs prefs = new Prefs(context);
        boolean allowed = prefs.learningForConversation(conversationId);
        return learning.execute(action, args, new LearningTools.Settings(allowed && prefs.memoryEnabled(), prefs.autoMemoryEnabled(),
                prefs.historyMemoryEnabled(), allowed && prefs.skillsEnabled(), prefs.autoSkillsEnabled()),
                action.startsWith("memory_") ? learningMemory == null ? AppStorage.memory(context) : learningMemory : null,
                action.startsWith("skills_") ? learningSkills == null ? AppStorage.skills(context) : learningSkills : null);
    }

    private static Request readRequest(BufferedInputStream input) throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int state = 0;
        while (header.size() < MAX_HEADER) {
            int value = input.read();
            if (value < 0) throw new EOFException("请求头不完整");
            header.write(value);
            if (state == 0 && value == '\r') state = 1;
            else if (state == 1 && value == '\n') state = 2;
            else if (state == 2 && value == '\r') state = 3;
            else if (state == 3 && value == '\n') break;
            else state = value == '\r' ? 1 : 0;
        }
        if (header.size() >= MAX_HEADER) throw new IOException("请求头过大");
        String raw = header.toString(StandardCharsets.ISO_8859_1.name());
        String[] lines = raw.split("\r\n");
        String[] start = lines[0].split(" ", 3);
        if (start.length < 2) throw new IOException("请求行无效");
        Map<String, String> headers = new HashMap<>();
        for (int index = 1; index < lines.length; index++) {
            int colon = lines[index].indexOf(':');
            if (colon > 0) headers.put(lines[index].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                    lines[index].substring(colon + 1).trim());
        }
        int length;
        try { length = Integer.parseInt(headers.getOrDefault("content-length", "0")); }
        catch (NumberFormatException exception) { throw new IOException("Content-Length 无效"); }
        if (length < 0 || length > MAX_BODY) throw new IOException("请求体过大");
        byte[] body = new byte[length];
        int offset = 0;
        while (offset < length) {
            int count = input.read(body, offset, length - offset);
            if (count < 0) throw new EOFException("请求体不完整");
            offset += count;
        }
        return new Request(start[0].toUpperCase(Locale.ROOT), start[1].split("\\?", 2)[0], headers, body);
    }

    private static void writeJson(BufferedOutputStream output, int status, JSONObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        String head = String.format(Locale.US,
                "HTTP/1.1 %d OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: %d\r\nConnection: close\r\n\r\n",
                status, bytes.length);
        output.write(head.getBytes(StandardCharsets.US_ASCII));
        output.write(bytes);
        output.flush();
    }

    private static void writeError(BufferedOutputStream output, int status, String message) throws Exception {
        writeJson(output, status, new JSONObject().put("ok", false).put("error", message));
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) return false;
        int different = expected.length() ^ actual.length();
        int length = Math.max(expected.length(), actual.length());
        for (int index = 0; index < length; index++) {
            char left = index < expected.length() ? expected.charAt(index) : 0;
            char right = index < actual.length() ? actual.charAt(index) : 0;
            different |= left ^ right;
        }
        return different == 0;
    }

    @Override
    public synchronized void close() {
        running = false;
        phoneActivity.accept(false);
        vision.close();
        controller.close();
        androidDev.close();
        if(downloads!=null)downloads.close();
        if (listener != null) {
            try { listener.close(); } catch (IOException ignored) {}
            listener = null;
        }
        workers.shutdownNow();
        if (acceptThread != null) acceptThread.interrupt();
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.trim().isEmpty() ? throwable.getClass().getSimpleName() : message;
    }

    private static final class Request {
        final String method;
        final String path;
        final Map<String, String> headers;
        final byte[] body;

        Request(String method, String path, Map<String, String> headers, byte[] body) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.body = body;
        }
    }
}
