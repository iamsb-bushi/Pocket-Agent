package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public final class ModelConnectProxyTest {
    private static String header(InputStream input) throws Exception {
        StringBuilder value = new StringBuilder();
        while (!value.toString().endsWith("\r\n\r\n")) {
            int next = input.read(); if (next < 0) break; value.append((char) next);
        }
        return value.toString();
    }
    private static void connect(Socket socket, String target) throws Exception {
        socket.setSoTimeout(3000);
        socket.getOutputStream().write(("CONNECT " + target + " HTTP/1.1\r\nHost: " + target + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        socket.getOutputStream().flush();
    }
    @Test public void failedSocksReturns502WithoutDirectFallback() throws Exception {
        int closedPort;
        try (ServerSocket unused = new ServerSocket(0)) { closedPort = unused.getLocalPort(); }
        try (ServerSocket directTarget = new ServerSocket(0);
             ModelConnectProxy proxy = new ModelConnectProxy(true, "127.0.0.1", closedPort)) {
            directTarget.setSoTimeout(400);
            try (Socket client = new Socket("127.0.0.1", proxy.start())) {
                connect(client, "127.0.0.1:" + directTarget.getLocalPort());
                assertTrue(header(client.getInputStream()).startsWith("HTTP/1.1 502"));
                assertTrue(proxy.lastError().contains("SOCKS"));
                try { directTarget.accept().close(); fail("SOCKS failure fell back to direct"); }
                catch (SocketTimeoutException expected) { }
            }
        }
    }
    @Test public void directConnectRelaysRealBytes() throws Exception {
        try (ServerSocket target = new ServerSocket(0);
             ModelConnectProxy proxy = new ModelConnectProxy(false, "", 0)) {
            Thread remote = new Thread(() -> {
                try (Socket socket = target.accept()) {
                    int value = socket.getInputStream().read(); socket.getOutputStream().write(value); socket.getOutputStream().flush();
                } catch (Exception ignored) { }
            }); remote.start();
            try (Socket client = new Socket("127.0.0.1", proxy.start())) {
                connect(client, "127.0.0.1:" + target.getLocalPort());
                assertTrue(header(client.getInputStream()).startsWith("HTTP/1.1 200"));
                client.getOutputStream().write(79); client.getOutputStream().flush();
                assertEquals(79, client.getInputStream().read());
            }
            remote.join(3000); assertFalse(remote.isAlive());
        }
    }
    @Test public void socksReceivesDomainWithoutLocalDnsResolution() throws Exception {
        AtomicReference<String> name = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();
        try (ServerSocket socks = new ServerSocket(0);
             ModelConnectProxy proxy = new ModelConnectProxy(true, "127.0.0.1", socks.getLocalPort())) {
            Thread remote = new Thread(() -> {
                try (Socket socket = socks.accept()) {
                    InputStream input = socket.getInputStream(); OutputStream output = socket.getOutputStream();
                    assertEquals(5, input.read()); int count = input.read();
                    for (int i = 0; i < count; i++) assertTrue(input.read() >= 0);
                    output.write(new byte[]{5, 0}); output.flush();
                    assertEquals(5, input.read()); assertEquals(1, input.read()); assertEquals(0, input.read());
                    assertEquals("SOCKS must carry a domain", 3, input.read());
                    byte[] host = input.readNBytes(input.read()); name.set(new String(host, StandardCharsets.US_ASCII));
                    assertEquals(443, (input.read() << 8) | input.read());
                    output.write(new byte[]{5, 0, 0, 1, 127, 0, 0, 1, 0, 1}); output.flush();
                    int value = input.read(); output.write(value); output.flush();
                } catch (Throwable exception) { error.set(exception); }
            }); remote.start();
            try (Socket client = new Socket("127.0.0.1", proxy.start())) {
                connect(client, "never-resolve-this.invalid:443");
                assertTrue(header(client.getInputStream()).startsWith("HTTP/1.1 200"));
                client.getOutputStream().write(83); client.getOutputStream().flush();
                assertEquals(83, client.getInputStream().read());
            }
            remote.join(3000); assertNull(error.get()); assertEquals("never-resolve-this.invalid", name.get());
        }
    }
    @Test public void httpWebfetchUsesSearchRouteAndForwardsPath() throws Exception {
        AtomicReference<String> request=new AtomicReference<>();
        try(ServerSocket target=new ServerSocket(0); ModelConnectProxy proxy=new ModelConnectProxy(true,"127.0.0.1",1,false)) {
            Thread server=new Thread(()->{try(Socket socket=target.accept()) {
                request.set(header(socket.getInputStream()));
                socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nHELLO".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            }catch(Exception ignored){}});server.start();
            try(Socket client=new Socket("127.0.0.1",proxy.start())) {
                client.setSoTimeout(3000);client.getOutputStream().write(("GET http://127.0.0.1:"+target.getLocalPort()+"/docs?q=42 HTTP/1.1\r\nHost: 127.0.0.1\r\nProxy-Authorization: secret\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                client.getOutputStream().flush();assertTrue(header(client.getInputStream()).startsWith("HTTP/1.1 200"));
                assertEquals("HELLO",new String(client.getInputStream().readNBytes(5),StandardCharsets.US_ASCII));
            }
            server.join(3000);assertTrue(request.get().startsWith("GET /docs?q=42 HTTP/1.1\r\n"));
            assertFalse(request.get().contains("Proxy-Authorization"));
        }
    }
}
