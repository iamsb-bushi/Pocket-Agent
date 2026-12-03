package io.github.iamsbbushi.pocketagent;

import org.junit.Test;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class NativeV2ProcessTest {
    @Test public void readinessAcceptsOnlyPrivateLoopbackHttpWithoutCredentialsOrRedirects() {
        assertEquals("http://127.0.0.1:4023",NativeV2Process.readyUrl("{\"url\":\"http://127.0.0.1:4023\"}"));
        for(String s:List.of("https://127.0.0.1:4023","http://example.com:4023","http://127.0.0.1:0","http://x:y@127.0.0.1:4023","http://127.0.0.1:4023/other","http://127.0.0.1:4023?password=x"))
            assertNull(s,NativeV2Process.readyUrl("{\"url\":\""+s+"\"}"));
    }

    private ProcessBuilder fixture(String operation,Path folder) {
        String exe=new File(System.getProperty("java.home"),"bin/java"+(System.getProperty("os.name").startsWith("Windows")?".exe":"")).getAbsolutePath();
        // Gradle workers use a small system classpath; resolve actual compiled locations explicitly.
        String cp;
        try { cp=new File(Fixture.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath()+File.pathSeparator
                +new File(JSONObject.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getAbsolutePath(); }
        catch(Exception error){throw new IllegalStateException(error);}
        ProcessBuilder b=new ProcessBuilder(exe,"-cp",cp,Fixture.class.getName(),operation);
        b.environment().put("FIXTURE_DIR",folder.toString());return b;
    }

    @Test public void ownsServerLeaseMergesBothStreamsAndClosesServerAfterNormalExit()throws Exception {
        Path dir=Files.createTempDirectory("opencode-v2-lease");
        ProcessBuilder b=fixture("run",dir);b.environment().put("HTTPS_PROXY","http://not-used.invalid:1");
        Process child=NativeV2Process.start(b,4,()->false);
        child.getOutputStream().write("fixture".getBytes(StandardCharsets.UTF_8));child.getOutputStream().close();
        String output=new String(child.getInputStream().readAllBytes(),StandardCharsets.UTF_8);
        assertEquals(output,0,child.waitFor());assertTrue(output,output.contains("fixture-cli"));
        assertFalse(child.isAlive());assertTrue(Files.exists(dir.resolve("server-lease-ended")));
        assertFalse(b.environment().containsKey("HTTPS_PROXY"));
    }

    @Test public void cancellationBeforeReadyCannotLeaveAnOwnedServer()throws Exception {
        Path dir=Files.createTempDirectory("opencode-v2-cancel");
        assertThrows(InterruptedException.class,()->NativeV2Process.start(fixture("run",dir),4,()->true));
    }

    public static class Fixture {
        public static void main(String[] args)throws Exception {
            if("serve".equals(args[0])) {
                try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
                    Thread health=new Thread(()->{
                        try(Socket socket=server.accept()) {
                            BufferedReader reader=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.UTF_8));
                            String line;while((line=reader.readLine())!=null&&!line.isEmpty()){}
                            byte[] json=("{\"version\":\""+RuntimeBootstrap.VERSION+"\"}").getBytes(StandardCharsets.UTF_8);
                            OutputStream out=socket.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nContent-Length: "+json.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));out.write(json);out.flush();
                        }catch(Exception ignored){}
                    });health.setDaemon(true);health.start();
                    System.out.println("{\"url\":\"http://127.0.0.1:"+server.getLocalPort()+"\"}");System.out.flush();
                    while(System.in.read()!=-1){}
                    Files.write(Path.of(System.getenv("FIXTURE_DIR"),"server-lease-ended"),"closed".getBytes(StandardCharsets.UTF_8));
                }
            } else { System.in.readAllBytes();System.out.println("{\"type\":\"text\",\"part\":{\"text\":\"fixture-cli\"}}"); }
        }
    }
}
