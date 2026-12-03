package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class LoopbackHttpTest {
    private static final class Fixture implements AutoCloseable {
        final ServerSocket server;
        final Thread worker;
        final AtomicReference<String> request = new AtomicReference<>();
        final AtomicReference<Exception> error = new AtomicReference<>();
        Fixture(String response) throws Exception {
            server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            worker = new Thread(() -> {
                try (Socket client = server.accept()) {
                    client.setSoTimeout(3000);
                    BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                    StringBuilder received = new StringBuilder();
                    String line;
                    int contentLength = 0;
                    while ((line = in.readLine()) != null && !line.isEmpty()) {
                        received.append(line).append('\n');
                        if (line.regionMatches(true, 0, "Content-Length:", 0, 15))
                            contentLength = Integer.parseInt(line.substring(15).trim());
                    }
                    for (int i = 0; i < contentLength; i++) received.append((char) in.read());
                    request.set(received.toString());
                    client.getOutputStream().write(response.getBytes(StandardCharsets.UTF_8));
                    client.getOutputStream().flush();
                } catch (Exception ex) { error.set(ex); }
            });
            worker.setDaemon(true); worker.start();
        }
        String url() { return "http://127.0.0.1:" + server.getLocalPort(); }
        @Override public void close() throws Exception {
            worker.join(4000); server.close();
            assertFalse("fixture did not finish", worker.isAlive());
            assertNull(error.get());
        }
    }

    @Test public void localAuthenticatedRequestUsesBoundedContentLength() throws Exception {
        String body = "{\"version\":\"2.2.6\"}";
        try (Fixture fixture = new Fixture("HTTP/1.1 200 OK\r\nContent-Length: "
                + body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body)) {
            byte[] bytes = LoopbackHttp.get(fixture.url(), "/api/info", "fixture-pass", null, 100, 3000);
            assertEquals(body, new String(bytes, StandardCharsets.UTF_8));
            String auth = Base64.getEncoder().encodeToString("opencode:fixture-pass".getBytes(StandardCharsets.UTF_8));
            assertTrue(fixture.request.get().contains("Authorization: Basic " + auth));
            assertTrue(fixture.request.get().contains("Host: 127.0.0.1:" + fixture.server.getLocalPort()));
        }
    }

    @Test public void handlesChunkedAndForwardsOnlyEncodedDirectory() throws Exception {
        String response = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "4;test=yes\r\n1234\r\n2\r\n56\r\n0\r\nx-fixture: ok\r\n\r\n";
        try (Fixture fixture = new Fixture(response)) {
            assertEquals("123456", new String(LoopbackHttp.get(fixture.url(), "/api/plugin", "token",
                    "%2Fdata%2Fproject", 100, 3000), StandardCharsets.UTF_8));
            assertTrue(fixture.request.get().contains("x-opencode-directory: %2Fdata%2Fproject"));
        }
    }

    @Test public void refusesRemoteOriginsUnexpectedPathsAndHeaderInjection() {
        for (String url : List.of("https://127.0.0.1:1234", "http://localhost:1234", "http://192.0.2.1:1234",
                "http://user@127.0.0.1:1234", "http://127.0.0.1:1234/x", "http://127.0.0.1:1234?q=x"))
            assertThrows(url, java.io.IOException.class, () -> LoopbackHttp.get(url, "/api/info", "pw", null, 100, 10));
        assertThrows(java.io.IOException.class, () -> LoopbackHttp.get("http://127.0.0.1:1234", "/other", "pw", null, 100, 10));
        assertThrows(java.io.IOException.class, () -> LoopbackHttp.get("http://127.0.0.1:1234", "/api/plugin", "pw", "x\r\ninject", 100, 10));
    }

    @Test public void rejectsBadStatusOversizeConflictingAndTruncatedResponses() throws Exception {
        for (String response : List.of("HTTP/1.1 302 Found\r\nContent-Length: 0\r\n\r\n",
                "HTTP/1.1 200 OK\r\nContent-Length: 200\r\n\r\n",
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nTransfer-Encoding: chunked\r\n\r\n",
                "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nabc")) {
            try (Fixture fixture = new Fixture(response)) {
                assertThrows(java.io.IOException.class, () -> LoopbackHttp.get(fixture.url(), "/api/info", "pw", null, 100, 3000));
            }
        }
    }

    @Test public void compactPostsToSessionEndpointAndReturnsJsonBody() throws Exception {
        String body = "{\"data\":{\"id\":\"inbox_123\"}}";
        try (Fixture fixture = new Fixture("HTTP/1.1 200 OK\r\nContent-Length: "
                + body.getBytes(StandardCharsets.UTF_8).length + "\r\nConnection: close\r\n\r\n" + body)) {
            byte[] result = LoopbackHttp.compact(fixture.url(), "ses_12345678", "fixture-pass", null);
            assertEquals(body, new String(result, StandardCharsets.UTF_8));
            assertTrue(fixture.request.get().startsWith("POST /api/session/ses_12345678/compact HTTP/1.1\n"));
            assertTrue(fixture.request.get().endsWith("{}"));
        }
    }

    @Test public void waitForSessionPostsAndAcceptsOnlyNoContent() throws Exception {
        try (Fixture fixture = new Fixture("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")) {
            LoopbackHttp.waitForSession(fixture.url(), "ses_abcdefgh", "fixture-pass", null, 3000);
            assertTrue(fixture.request.get().startsWith("POST /api/experimental/session/ses_abcdefgh/wait HTTP/1.1\n"));
            assertTrue(fixture.request.get().contains("Content-Length: 0\n"));
        }
    }

    @Test public void compactAndWaitRejectInvalidSessionIdsBeforeConnecting() {
        String unreachable = "http://127.0.0.1:1";
        assertThrows(java.io.IOException.class, () -> LoopbackHttp.compact(unreachable, "../bad", "pw", null));
        assertThrows(java.io.IOException.class, () -> LoopbackHttp.compact(unreachable, "ses_short", "pw", null));
        assertThrows(java.io.IOException.class, () -> LoopbackHttp.waitForSession(unreachable, "bad", "pw", null, 100));
    }

    @Test public void compactAndWaitRejectUnexpectedHttpStatuses() throws Exception {
        try (Fixture fixture = new Fixture("HTTP/1.1 409 Conflict\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")) {
            assertThrows(java.io.IOException.class,
                    () -> LoopbackHttp.compact(fixture.url(), "ses_12345678", "pw", null));
        }
        try (Fixture fixture = new Fixture("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")) {
            assertThrows(java.io.IOException.class,
                    () -> LoopbackHttp.waitForSession(fixture.url(), "ses_12345678", "pw", null, 3000));
        }
    }
}
