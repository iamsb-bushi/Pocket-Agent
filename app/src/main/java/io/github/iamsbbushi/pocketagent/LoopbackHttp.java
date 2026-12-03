package io.github.iamsbbushi.pocketagent;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/** Minimal bounded HTTP client for the owned V2 loopback service only. */
final class LoopbackHttp {
    private static final int MAX_HEADERS = 32 * 1024;

    private LoopbackHttp() {}

    static byte[] get(String origin, String path, String password, String directory,
                      int maxBytes, int timeoutMs) throws IOException {
        return request(origin, path, password, directory, maxBytes, timeoutMs, "GET", null, 200);
    }

    /** The compact endpoint only queues work. Check its id after the session is idle. */
    static byte[] compact(String origin, String session, String password, String directory) throws IOException {
        validateSession(session);
        return request(origin, "/api/session/" + session + "/compact", password, directory,
                65536, 30000, "POST", "{}", 200);
    }

    static void waitForSession(String origin, String session, String password, String directory,
                               int timeoutMs) throws IOException {
        validateSession(session);
        request(origin, "/api/experimental/session/" + session + "/wait", password, directory,
                4096, timeoutMs, "POST", "", 204);
    }

    private static void validateSession(String session) throws IOException {
        if (session == null || !session.matches("ses_[A-Za-z0-9]{8,80}"))
            throw new IOException("原生会话标识无效");
    }

    private static byte[] request(String origin, String path, String password, String directory,
                                  int maxBytes, int timeoutMs, String method, String body, int expected) throws IOException {
        URI uri;
        try { uri = URI.create(origin); } catch (Exception error) { throw new IOException("本地服务地址无效", error); }
        if (!"http".equals(uri.getScheme()) || !"127.0.0.1".equals(uri.getHost())
                || uri.getPort() < 1 || uri.getPort() > 65535 || uri.getUserInfo() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))
                || uri.getQuery() != null || uri.getFragment() != null
                || !("GET".equals(method) && ("/api/info".equals(path) || "/api/plugin".equals(path) || "/api/agent".equals(path))
                || "POST".equals(method) && (path.matches("/api/session/ses_[A-Za-z0-9]{8,80}/compact")
                || path.matches("/api/experimental/session/ses_[A-Za-z0-9]{8,80}/wait"))))
            throw new IOException("拒绝非本机 OpenCode 服务地址");
        if (password == null || !password.matches("[A-Za-z0-9_-]{1,128}")
                || directory != null && (directory.indexOf('\r') >= 0 || directory.indexOf('\n') >= 0))
            throw new IOException("本地服务请求参数无效");
        if (maxBytes < 1 || maxBytes > 1024 * 1024 || timeoutMs < 1 || timeoutMs > 180000)
            throw new IOException("本地服务请求限制无效");

        byte[] auth = ("opencode:" + password).getBytes(StandardCharsets.UTF_8);
        String request = method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + uri.getPort()
                + "\r\nAuthorization: Basic " + Base64.getEncoder().encodeToString(auth)
                + "\r\nAccept: application/json\r\nAccept-Encoding: identity\r\nConnection: close\r\n"
                + (directory == null ? "" : "x-opencode-directory: " + directory + "\r\n")
                + (body == null ? "" : "Content-Type: application/json\r\nContent-Length: "
                + body.getBytes(StandardCharsets.UTF_8).length + "\r\n") + "\r\n" + (body == null ? "" : body);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), uri.getPort()), timeoutMs);
            socket.setSoTimeout(timeoutMs);
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return readResponse(new BufferedInputStream(socket.getInputStream()), maxBytes, expected);
        }
    }

    private static byte[] readResponse(InputStream input, int limit, int expected) throws IOException {
        String status = line(input, 4096);
        if (!status.matches("HTTP/1\\.[01] [0-9]{3}(?: .*)?")) throw new IOException("本地服务 HTTP 状态无效");
        int code = Integer.parseInt(status.substring(9, 12));
        long length = -1;
        boolean chunked = false;
        int totalHeaders = status.length() + 2;
        while (true) {
            String header = line(input, 4096);
            totalHeaders += header.length() + 2;
            if (totalHeaders > MAX_HEADERS) throw new IOException("本地服务响应头过大");
            if (header.isEmpty()) break;
            int split = header.indexOf(':');
            if (split <= 0) throw new IOException("本地服务响应头无效");
            String name = header.substring(0, split).trim().toLowerCase(Locale.ROOT);
            String value = header.substring(split + 1).trim();
            if ("content-length".equals(name)) {
                if (length != -1 || !value.matches("[0-9]{1,12}")) throw new IOException("本地服务响应长度无效");
                length = Long.parseLong(value);
            } else if ("transfer-encoding".equals(name)) {
                if (chunked || !"chunked".equalsIgnoreCase(value)) throw new IOException("本地服务传输编码无效");
                chunked = true;
            } else if ("content-encoding".equals(name) && !"identity".equalsIgnoreCase(value)) {
                throw new IOException("本地服务内容编码无效");
            }
        }
        if (code != expected) throw new IOException("OpenCode 本地服务返回 HTTP " + code);
        if (chunked && length != -1) throw new IOException("本地服务响应长度冲突");
        if (code == 204) return new byte[0];
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (chunked) {
            while (true) {
                String chunk = line(input, 4096).split(";", 2)[0].trim();
                if (!chunk.matches("[0-9a-fA-F]{1,8}")) throw new IOException("本地服务分块无效");
                long size = Long.parseLong(chunk, 16);
                if (size == 0) {
                    int trailers = 0;
                    while (true) {
                        String trailer = line(input, 4096);
                        trailers += trailer.length() + 2;
                        if (trailers > MAX_HEADERS) throw new IOException("本地服务尾部过大");
                        if (trailer.isEmpty()) break;
                    }
                    break;
                }
                if (size > limit - body.size()) throw new IOException("本地服务响应过大");
                copyExactly(input, body, (int) size);
                if (input.read() != '\r' || input.read() != '\n') throw new IOException("本地服务分块终止符无效");
            }
        } else if (length >= 0) {
            if (length > limit) throw new IOException("本地服务响应过大");
            copyExactly(input, body, (int) length);
        } else {
            byte[] buffer = new byte[4096]; int read;
            while ((read = input.read(buffer)) != -1) {
                if (read > limit - body.size()) throw new IOException("本地服务响应过大");
                body.write(buffer, 0, read);
            }
        }
        return body.toByteArray();
    }

    private static String line(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int last = -1, value;
        while ((value = input.read()) != -1) {
            if (value == '\n') {
                if (last != '\r') throw new IOException("本地服务行结束符无效");
                byte[] data = line.toByteArray();
                return new String(data, 0, data.length - 1, StandardCharsets.ISO_8859_1);
            }
            if (line.size() >= limit) throw new IOException("本地服务行过长");
            line.write(value); last = value;
        }
        throw new EOFException("本地服务响应提前结束");
    }

    private static void copyExactly(InputStream input, ByteArrayOutputStream output, int length) throws IOException {
        byte[] buffer = new byte[4096];
        while (length > 0) {
            int count = input.read(buffer, 0, Math.min(buffer.length, length));
            if (count < 0) throw new EOFException("本地服务响应提前结束");
            output.write(buffer, 0, count); length -= count;
        }
    }
}
