package io.github.iamsbbushi.pocketagent;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Process-scoped HTTP CONNECT proxy used only by the embedded OpenCode child.
 * It either connects directly or through the configured SOCKS listener.  A
 * SOCKS failure is never retried directly.
 */
public final class ModelConnectProxy implements AutoCloseable {
    private static final int MAX_HEADER = 32 * 1024;

    private final boolean useSocks;
    private final String socksHost;
    private final int socksPort;
    private final boolean scopedRoutes;
    private final boolean searchSocks;
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private volatile boolean running;
    private ServerSocket listener;
    private Thread acceptThread;
    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private volatile String connectionError;

    public ModelConnectProxy(boolean useSocks, String socksHost, int socksPort) {
        this(useSocks, socksHost, socksPort, false, false);
    }

    ModelConnectProxy(boolean modelSocks, String socksHost, int socksPort, boolean searchSocks) {
        this(modelSocks, socksHost, socksPort, true, searchSocks);
    }

    private ModelConnectProxy(boolean useSocks, String socksHost, int socksPort, boolean scoped, boolean searchSocks) {
        this.useSocks = useSocks;
        this.socksHost = socksHost;
        this.socksPort = socksPort;
        this.scopedRoutes = scoped;
        this.searchSocks = searchSocks;
    }

    public synchronized int start() throws IOException {
        if (running) return listener.getLocalPort();
        listener = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        running = true;
        acceptThread = new Thread(this::acceptLoop, "model-connect-proxy");
        acceptThread.start();
        return listener.getLocalPort();
    }

    public String routeLabel() {
        return useSocks ? "SOCKS " + socksHost + ":" + socksPort + "（失败不回退）" : "系统网络（按 VPN 分应用规则）";
    }

    public String lastError() { return connectionError; }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = listener.accept();
                activeSockets.add(client);
                workers.execute(() -> handle(client));
            } catch (IOException exception) {
                if (running) running = false;
            }
        }
    }

    private void handle(Socket client) {
        try (Socket local = client;
             BufferedInputStream input = new BufferedInputStream(local.getInputStream());
             BufferedOutputStream output = new BufferedOutputStream(local.getOutputStream())) {
            try {
            local.setSoTimeout(30_000);
            String header = readHeader(input);
            String first = header.substring(0, header.indexOf("\r\n"));
            String[] parts = first.split(" ", 3);
            if (parts.length < 2) {
                writeStatus(output, 400, "Invalid request");
                return;
            }
            if (!"CONNECT".equalsIgnoreCase(parts[0])) {
                local.setSoTimeout(0); // The native search client owns its request timeout.
                forwardHttp(header, parts, input, output);
                return;
            }
            HostPort target = HostPort.parse(parts[1]);
            Socket remote = openRemote(target.host, target.port);
            try {
                remote.setSoTimeout(0);
                local.setSoTimeout(0); // A model can think for longer than the HTTP header timeout.
                output.write("HTTP/1.1 200 Connection Established\r\nConnection: keep-alive\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                output.flush();
                Thread upstream = new Thread(() -> relay(input, remote), "model-proxy-upstream");
                upstream.start();
                relay(remote, output);
                try { upstream.join(1000); } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            } finally {
                activeSockets.remove(remote);
                try { remote.close(); } catch (IOException ignored) {}
            }
            } catch (Exception exception) {
                connectionError = "应用内连接失败（模型与搜索独立路由，SOCKS 不回退）：" + safeMessage(exception);
                writeStatus(output, 502, safeMessage(exception));
            }
        } catch (Exception ignored) {
        } finally {
            activeSockets.remove(client);
        }
    }

    private void forwardHttp(String header, String[] parts, BufferedInputStream input, BufferedOutputStream output) throws Exception {
        java.net.URI uri = new java.net.URI(parts[1]);
        if (!"http".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
            throw new IOException("Expected an absolute HTTP URL");
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) path = "/";
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        StringBuilder request = new StringBuilder(parts[0] + " " + path + " HTTP/1.1\r\n");
        String[] lines = header.split("\r\n");
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i];
            int colon = line.indexOf(':'); if (colon <= 0) continue;
            String key = line.substring(0, colon).toLowerCase(Locale.ROOT);
            if (key.equals("connection") || key.startsWith("proxy-")) continue;
            request.append(line).append("\r\n");
        }
        request.append("Connection: close\r\n\r\n");
        Socket remote = openRemote(uri.getHost(), uri.getPort() < 0 ? 80 : uri.getPort());
        try {
            remote.getOutputStream().write(request.toString().getBytes(StandardCharsets.ISO_8859_1));
            remote.getOutputStream().flush();
            Thread body = new Thread(() -> relay(input, remote), "search-http-upstream"); body.setDaemon(true); body.start();
            relay(remote, output);
        } finally { activeSockets.remove(remote); remote.close(); }
    }

    private Socket openRemote(String host, int port) throws IOException {
        if (blockedProviderHost(host)) throw new IOException("此版本不连接 OpenCode 模型服务");
        boolean socks = scopedRoutes ? routeThroughSocks(host, useSocks, searchSocks) : useSocks;
        Socket socket;
        if (socks) {
            if (socksHost == null || socksHost.trim().isEmpty() || socksPort < 1 || socksPort > 65535) {
                throw new IOException("SOCKS 配置无效");
            }
            socket = new Socket(new Proxy(Proxy.Type.SOCKS,
                    new InetSocketAddress(socksHost.trim(), socksPort)));
            // Unresolved target lets the SOCKS server resolve the hostname.
        } else {
            socket = new Socket();
        }
        activeSockets.add(socket);
        try {
            socket.connect(socks ? InetSocketAddress.createUnresolved(host, port)
                    : new InetSocketAddress(host, port), 15_000);
            return socket;
        } catch (IOException exception) {
            activeSockets.remove(socket);
            try { socket.close(); } catch (IOException ignored) {}
            throw exception;
        }
    }

    static boolean routeThroughSocks(String host, boolean model, boolean search) {
        String value = host.toLowerCase(Locale.ROOT);
        return value.equals("api.deepseek.com") ? model : search;
    }

    static boolean blockedProviderHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        return value.equals("opencode.ai") || value.endsWith(".opencode.ai");
    }

    private static void relay(BufferedInputStream input, Socket remote) {
        try (BufferedOutputStream output = new BufferedOutputStream(remote.getOutputStream())) {
            relay(input, output);
        } catch (IOException ignored) {}
    }

    private static void relay(Socket remote, BufferedOutputStream output) {
        try (BufferedInputStream input = new BufferedInputStream(remote.getInputStream())) {
            relay(input, output);
        } catch (IOException ignored) {}
    }

    private static void relay(BufferedInputStream input, BufferedOutputStream output) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            if (read == 0) continue;
            output.write(buffer, 0, read);
            output.flush();
        }
    }

    private static String readHeader(BufferedInputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int state = 0;
        while (bytes.size() < MAX_HEADER) {
            int value = input.read();
            if (value < 0) throw new EOFException("代理请求头不完整");
            bytes.write(value);
            if (state == 0 && value == '\r') state = 1;
            else if (state == 1 && value == '\n') state = 2;
            else if (state == 2 && value == '\r') state = 3;
            else if (state == 3 && value == '\n') {
                return bytes.toString(StandardCharsets.US_ASCII.name());
            } else state = value == '\r' ? 1 : 0;
        }
        throw new IOException("代理请求头过大");
    }

    private static void writeStatus(BufferedOutputStream output, int code, String message) throws IOException {
        String clean = message == null ? "Proxy error" : message.replace('\r', ' ').replace('\n', ' ');
        byte[] body = clean.getBytes(StandardCharsets.UTF_8);
        String head = String.format(Locale.US,
                "HTTP/1.1 %d Proxy Error\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: %d\r\nConnection: close\r\n\r\n",
                code, body.length);
        output.write(head.getBytes(StandardCharsets.US_ASCII));
        output.write(body);
        output.flush();
    }

    @Override
    public synchronized void close() {
        running = false;
        if (listener != null) {
            try { listener.close(); } catch (IOException ignored) {}
            listener = null;
        }
        workers.shutdownNow();
        for (Socket socket : activeSockets) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        activeSockets.clear();
        if (acceptThread != null) acceptThread.interrupt();
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.trim().isEmpty() ? throwable.getClass().getSimpleName() : message;
    }

    private static final class HostPort {
        final String host;
        final int port;

        private HostPort(String host, int port) {
            this.host = host;
            this.port = port;
        }

        static HostPort parse(String value) throws IOException {
            int colon = value.lastIndexOf(':');
            if (colon < 1) throw new IOException("CONNECT 目标无效");
            String host = value.substring(0, colon);
            if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
            try {
                int port = Integer.parseInt(value.substring(colon + 1));
                if (port < 1 || port > 65535) throw new NumberFormatException();
                return new HostPort(host, port);
            } catch (NumberFormatException exception) {
                throw new IOException("CONNECT 端口无效");
            }
        }
    }
}
