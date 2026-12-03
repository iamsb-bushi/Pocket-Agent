package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class NetworkDownloadsTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private JSONObject args() throws Exception{return new JSONObject().put("url","https://fixture.invalid/file").put("filePath","downloads/library.bin");}
    private File target(){return new File(temp.getRoot(),"downloads/library.bin");}
    private void noPartial() throws Exception {
        try(java.util.stream.Stream<java.nio.file.Path> paths=Files.walk(temp.getRoot().toPath())){
            assertFalse(paths.anyMatch(p->p.getFileName().toString().startsWith(".import-download-")));
        }
    }
    private static String sha(byte[] bytes) throws Exception {
        StringBuilder out=new StringBuilder();for(byte b:MessageDigest.getInstance("SHA-256").digest(bytes))out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
    }
    private static final class Response extends HttpURLConnection {
        byte[] data;long length;int status=200;String location;boolean disconnected,bodyRead;Runnable beforeRead=()->{};
        Response(byte[] data) throws Exception {super(new URL("https://fixture.invalid"));this.data=data;length=data.length;}
        public void disconnect(){disconnected=true;}
        public boolean usingProxy(){return false;}
        public void connect(){}
        public int getResponseCode(){return status;}
        public long getContentLengthLong(){return length;}
        public String getContentType(){return "application/octet-stream";}
        public String getHeaderField(String name){return "Location".equals(name)?location:null;}
        public InputStream getInputStream(){bodyRead=true;beforeRead.run();return new ByteArrayInputStream(data);}
    }
    private static final class Transport implements NetworkDownloads.Connections {
        Queue<Response> queued=new ArrayDeque<>();List<URL> urls=new ArrayList<>();List<Proxy> routes=new ArrayList<>();IOException failure;
        Transport(Response... replies){queued.addAll(Arrays.asList(replies));}
        public HttpURLConnection open(URL url,Proxy proxy) throws IOException {
            urls.add(url);routes.add(proxy);if(failure!=null)throw failure;
            Response response=queued.poll();if(response==null)throw new IOException("Unexpected request");return response;
        }
    }
    private NetworkDownloads downloader(Transport transport) throws Exception{return new NetworkDownloads(new WorkspaceFiles(temp.getRoot()),()->true,transport);}

    @Test public void streamsBinaryVerifiesHashAndPublishesCompleteFile() throws Exception {
        byte[] bytes={0,1,2,-1,13,10,42};Response response=new Response(bytes);Transport transport=new Transport(response);
        try(NetworkDownloads client=downloader(transport)){
            JSONObject result=client.download(args().put("sha256",sha(bytes).toUpperCase(Locale.ROOT)),Proxy.NO_PROXY);
            assertTrue(result.getBoolean("ok"));assertEquals(bytes.length,result.getLong("bytes"));assertEquals(sha(bytes),result.getString("sha256"));
            assertEquals("downloads/library.bin",result.getString("filePath"));assertEquals(target().getAbsolutePath(),result.getString("absolute_path"));
            assertEquals("direct",result.getString("route"));assertArrayEquals(bytes,Files.readAllBytes(target().toPath()));
            assertSame(Proxy.NO_PROXY,transport.routes.get(0));assertFalse(response.getInstanceFollowRedirects());assertFalse(response.getUseCaches());
            assertEquals("identity",response.getRequestProperty("Accept-Encoding"));assertTrue(response.disconnected);noPartial();
        }
    }
    @Test public void relativeRedirectKeepsExplicitSocksRoute() throws Exception {
        Response redirect=new Response(new byte[0]);redirect.status=302;redirect.location="/final";Response finalReply=new Response(new byte[]{9});
        Transport transport=new Transport(redirect,finalReply);Proxy socks=new Proxy(Proxy.Type.SOCKS,InetSocketAddress.createUnresolved("127.0.0.1",10808));
        try(NetworkDownloads client=downloader(transport)){
            JSONObject result=client.download(args(),socks);assertEquals(1,result.getInt("redirects"));assertEquals("socks",result.getString("route"));
            assertEquals("https://fixture.invalid/final",transport.urls.get(1).toString());assertSame(socks,transport.routes.get(0));assertSame(socks,transport.routes.get(1));
            assertTrue(redirect.disconnected);assertTrue(finalReply.disconnected);
        }
    }
    @Test public void socksFailureNeverRetriesDirect() throws Exception {
        Transport transport=new Transport();transport.failure=new IOException("SOCKS fixture unavailable");
        Proxy socks=new Proxy(Proxy.Type.SOCKS,InetSocketAddress.createUnresolved("127.0.0.1",1));
        try(NetworkDownloads client=downloader(transport)){
            assertThrows(IOException.class,()->client.download(args(),socks));assertEquals(1,transport.routes.size());assertSame(socks,transport.routes.get(0));
            assertFalse(target().exists());noPartial();
        }
    }
    @Test public void declaredSizeLimitFailsBeforeReadingBody() throws Exception {
        Response response=new Response(new byte[]{1,2,3,4});
        try(NetworkDownloads client=downloader(new Transport(response))){assertThrows(IOException.class,()->client.download(args().put("max_bytes",3),Proxy.NO_PROXY));}
        assertFalse(response.bodyRead);assertFalse(target().exists());noPartial();
    }
    @Test public void unknownLengthStillEnforcesStreamLimit() throws Exception {
        Response response=new Response(new byte[]{1,2,3,4});response.length=-1;
        try(NetworkDownloads client=downloader(new Transport(response))){assertThrows(IOException.class,()->client.download(args().put("max_bytes",3),Proxy.NO_PROXY));}
        assertFalse(target().exists());noPartial();
    }
    @Test public void truncatedResponseDoesNotPublish() throws Exception {
        Response response=new Response(new byte[]{1,2,3});response.length=5;
        try(NetworkDownloads client=downloader(new Transport(response))){assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));}
        assertFalse(target().exists());noPartial();
    }
    @Test public void mismatchedHashDoesNotPublish() throws Exception {
        try(NetworkDownloads client=downloader(new Transport(new Response(new byte[]{1})))){
            assertThrows(IOException.class,()->client.download(args().put("sha256","0".repeat(64)),Proxy.NO_PROXY));
        }
        assertFalse(target().exists());noPartial();
    }
    @Test public void badStatusNeverCreatesOutput() throws Exception {
        Response response=new Response(new byte[]{1});response.status=404;
        try(NetworkDownloads client=downloader(new Transport(response))){assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));}
        assertFalse(response.bodyRead);assertFalse(target().exists());noPartial();
    }
    @Test public void redirectLoopAndHttpsDowngradeAreRejected() throws Exception {
        Response[] loop=new Response[6];for(int i=0;i<loop.length;i++){loop[i]=new Response(new byte[0]);loop[i].status=302;loop[i].location="/loop";}
        Transport transport=new Transport(loop);
        try(NetworkDownloads client=downloader(transport)){assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));}
        assertEquals(6,transport.urls.size());
        Response downgrade=new Response(new byte[0]);downgrade.status=307;downgrade.location="http://fixture.invalid/insecure";transport=new Transport(downgrade);
        try(NetworkDownloads client=downloader(transport)){assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));}
        assertEquals(1,transport.urls.size());assertFalse(target().exists());noPartial();
    }
    @Test public void unsafeUrlsPathsLimitsAndHashesFailBeforeNetwork() throws Exception {
        Transport transport=new Transport();
        try(NetworkDownloads client=downloader(transport)){
            for(String path:List.of("../outside",".opencode/tools/memory.ts","AGENTS.md","opencode.jsonc",".git/config","/absolute","a\\b"))
                assertThrows(Exception.class,()->client.download(args().put("filePath",path),Proxy.NO_PROXY));
            for(String url:List.of("file:///secret","https://user:password@fixture.invalid/file","https://fixture.invalid/a\n\nb","https://fixture.invalid/a b"))
                assertThrows(Exception.class,()->client.download(args().put("url",url),Proxy.NO_PROXY));
            assertThrows(Exception.class,()->client.download(args().put("max_bytes",0),Proxy.NO_PROXY));
            assertThrows(Exception.class,()->client.download(args().put("max_bytes",WorkspaceFiles.MAX_FILE+1),Proxy.NO_PROXY));
            assertThrows(Exception.class,()->client.download(args().put("timeout_sec",181),Proxy.NO_PROXY));
            assertThrows(Exception.class,()->client.download(args().put("sha256","broken"),Proxy.NO_PROXY));
        }
        assertTrue(transport.urls.isEmpty());noPartial();
    }
    @Test public void existingAndRacingFilesAreNeverOverwritten() throws Exception {
        assertTrue(target().getParentFile().mkdirs());Files.write(target().toPath(),new byte[]{8});Transport transport=new Transport();
        try(NetworkDownloads client=downloader(transport)){assertThrows(Exception.class,()->client.download(args(),Proxy.NO_PROXY));}
        assertTrue(transport.urls.isEmpty());assertArrayEquals(new byte[]{8},Files.readAllBytes(target().toPath()));Files.delete(target().toPath());
        Response response=new Response(new byte[]{1});response.beforeRead=()->{try{Files.write(target().toPath(),new byte[]{7});}catch(IOException failure){throw new RuntimeException(failure);}};
        try(NetworkDownloads client=downloader(new Transport(response))){assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));}
        assertArrayEquals(new byte[]{7},Files.readAllBytes(target().toPath()));noPartial();
    }
    @Test public void symlinkOutsideWorkspaceFailsBeforeNetwork() throws Exception {
        File workspace=temp.newFolder("workspace"),outside=temp.newFolder("elsewhere");
        try { Files.createSymbolicLink(new File(workspace,"link").toPath(),outside.toPath()); }
        catch(IOException|UnsupportedOperationException unavailable){org.junit.Assume.assumeNoException("Host cannot create symlinks",unavailable);}
        Transport transport=new Transport();
        try(NetworkDownloads client=new NetworkDownloads(new WorkspaceFiles(workspace),()->true,transport)){assertThrows(Exception.class,()->client.download(args().put("filePath","link/file"),Proxy.NO_PROXY));}
        assertTrue(transport.urls.isEmpty());assertFalse(new File(outside,"file").exists());
    }
    @Test public void disabledOrStoppedDownloadDoesNotPublish() throws Exception {
        AtomicBoolean enabled=new AtomicBoolean(false);Response response=new Response(new byte[]{1});Transport transport=new Transport(response);
        try(NetworkDownloads client=new NetworkDownloads(new WorkspaceFiles(temp.getRoot()),enabled::get,transport)){
            assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));assertTrue(transport.urls.isEmpty());enabled.set(true);
            response.beforeRead=()->enabled.set(false);assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));
        }
        assertFalse(target().exists());noPartial();
    }
    @Test public void closeCancelsActiveConnectionAndPreventsFutureRequests() throws Exception {
        Response response=new Response(new byte[]{1});Transport transport=new Transport(response);
        try(NetworkDownloads client=downloader(transport)){
            response.beforeRead=client::close;assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));
            assertTrue(response.disconnected);assertThrows(IOException.class,()->client.download(args(),Proxy.NO_PROXY));assertEquals(1,transport.urls.size());
        }
        assertFalse(target().exists());noPartial();
    }

    @Test public void realHttpConnectionStreamsLocalFixture() throws Exception {
        byte[] payload={0,42,-1,10,13};
        try(ServerSocket server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));
            NetworkDownloads client=new NetworkDownloads(new WorkspaceFiles(temp.getRoot()),()->true)){
            java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor();
            try {
                java.util.concurrent.Future<?> served=worker.submit(()->{
                    try(Socket peer=server.accept()){
                        peer.setSoTimeout(5000);BufferedReader input=new BufferedReader(new InputStreamReader(peer.getInputStream(),java.nio.charset.StandardCharsets.US_ASCII));
                        String line;while((line=input.readLine())!=null&&!line.isEmpty()){}
                        OutputStream output=peer.getOutputStream();output.write(("HTTP/1.1 200 OK\r\nContent-Length: "+payload.length+"\r\nConnection: close\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));output.write(payload);output.flush();
                    }catch(IOException failure){throw new RuntimeException(failure);}
                });
                JSONObject result=client.download(args().put("url","http://127.0.0.1:"+server.getLocalPort()+"/fixture").put("sha256",sha(payload)),Proxy.NO_PROXY);
                assertEquals(payload.length,result.getLong("bytes"));assertArrayEquals(payload,Files.readAllBytes(target().toPath()));served.get(5,java.util.concurrent.TimeUnit.SECONDS);noPartial();
            }finally{worker.shutdownNow();}
        }
    }
}
