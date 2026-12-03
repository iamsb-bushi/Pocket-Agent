package io.github.iamsbbushi.pocketagent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Offline fixture only; no user data, remote network or phone control. */
@RunWith(AndroidJUnit4.class)
public class LoopbackHttpDeviceTest {
    @Test public void loopbackHealthWorksWithoutRelaxingCleartextPolicy() throws Exception {
        boolean before = android.security.NetworkSecurityPolicy.getInstance()
                .isCleartextTrafficPermitted("127.0.0.1");
        assertFalse("The test must exercise the default denied cleartext policy", before);
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            AtomicReference<Exception> error = new AtomicReference<>();
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    String line; while ((line = reader.readLine()) != null && !line.isEmpty()) { }
                    String body = "{\"version\":\"2.2.6\"}";
                    String response = "HTTP/1.1 200 OK\r\nContent-Length: " + body.length()
                            + "\r\nConnection: close\r\n\r\n" + body;
                    socket.getOutputStream().write(response.getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().flush();
                } catch (Exception ex) { error.set(ex); }
            });
            worker.setDaemon(true); worker.start();
            String body = new String(LoopbackHttp.get("http://127.0.0.1:" + server.getLocalPort(),
                    "/api/info", "fixture", null, 100, 3000), StandardCharsets.UTF_8);
            assertEquals("{\"version\":\"2.2.6\"}", body);
            worker.join(3000); assertFalse(worker.isAlive()); assertNull(error.get());
        }
        assertEquals(before, android.security.NetworkSecurityPolicy.getInstance()
                .isCleartextTrafficPermitted("127.0.0.1"));
    }
}
