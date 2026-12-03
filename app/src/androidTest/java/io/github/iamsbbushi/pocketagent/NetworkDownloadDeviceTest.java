package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

/** Opt-in acceptance after reconnecting ADB. No model request, phone control or preference changes. */
@RunWith(AndroidJUnit4.class)
public final class NetworkDownloadDeviceTest {
    private Context context(){return InstrumentationRegistry.getInstrumentation().getTargetContext();}
    @Test public void nativePublicationRejectsRacingTargetAndMovesCompleteBytes() throws Exception {
        File source=new File(context().getCacheDir(),"download-publish-src-"+UUID.randomUUID()),target=new File(context().getCacheDir(),"download-publish-dst-"+UUID.randomUUID());
        AndroidDownloadPublish publisher=new AndroidDownloadPublish(context());
        try {
            Files.write(source.toPath(),new byte[]{1,2,3});Files.write(target.toPath(),new byte[]{9});
            assertThrows(IOException.class,()->publisher.publish(source,target));
            assertArrayEquals(new byte[]{9},Files.readAllBytes(target.toPath()));assertTrue(source.isFile());
            Files.delete(target.toPath());publisher.publish(source,target);assertFalse(source.exists());
            assertArrayEquals(new byte[]{1,2,3},Files.readAllBytes(target.toPath()));
        }finally{Files.deleteIfExists(source.toPath());Files.deleteIfExists(target.toPath());}
    }
    @Test public void bundledNativeBunLoadsDownloadToolWithRealPluginSdk() throws Exception {
        assertFalse("Do not interrupt a user's AI task",PhoneAgentService.isRunning());
        RuntimeBootstrap.Paths paths=RuntimeBootstrap.prepare(context(),"network-module-check-"+UUID.randomUUID());
        File tools=new File(paths.project,".opencode/tools");RuntimeBootstrap.mkdir(tools);
        try(InputStream input=context().getAssets().open("network-tools.ts")){Files.copy(input,new File(tools,"network.ts").toPath());}
        File script=new File(tools,"check.ts");RuntimeBootstrap.writeText(script,"""
            import * as network from './network.ts'
            if (Object.keys(network).join(',') !== 'download') throw new Error('Wrong tool export')
            if (!network.download.description || typeof network.download.execute !== 'function') throw new Error('Invalid tool')
            network.download.args.filePath.parse('downloads/test.aar')
            network.download.args.sha256.parse('a'.repeat(64))
            if (network.download.args.max_bytes.safeParse(67108865).success) throw new Error('Size validation missing')
            console.log('NETWORK_NATIVE_TOOL_SDK_PASS')
            """);
        ProcessBuilder builder=new ProcessBuilder(paths.loader.getAbsolutePath(),"--library-path",paths.libraryDir.getAbsolutePath(),paths.binary.getAbsolutePath(),script.getAbsolutePath()).directory(paths.project).redirectErrorStream(true);
        builder.environment().put("BUN_BE_BUN","1");builder.environment().put("HOME",paths.home.getAbsolutePath());builder.environment().put("TMPDIR",paths.tmp.getAbsolutePath());
        try {
            Process process=builder.start();
            try {
                ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int count;
                while((count=process.getInputStream().read(buffer))!=-1){if(output.size()+count>65536)throw new IOException("Native output too large");output.write(buffer,0,count);}
                assertTrue(process.waitFor(15,java.util.concurrent.TimeUnit.SECONDS));String text=output.toString("UTF-8");
                assertEquals(text,0,process.exitValue());assertTrue(text,text.contains("NETWORK_NATIVE_TOOL_SDK_PASS"));
            }finally{process.destroy();}
        }finally{
            try(java.util.stream.Stream<java.nio.file.Path> files=Files.walk(paths.project.toPath())){
                for(java.nio.file.Path path:files.sorted(java.util.Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList()))Files.deleteIfExists(path);
            }
        }
    }
    @Test public void loopbackRequiresTokenAndWorkWithoutGlow() throws Exception {
        assertFalse("Do not interrupt a user's AI task",PhoneAgentService.isRunning());
        AtomicInteger glow=new AtomicInteger();String token="isolated-network-check";
        JSONObject args=new JSONObject().put("url","https://example.com/").put("filePath","../outside");
        try(PhoneUseBridgeServer chat=new PhoneUseBridgeServer(context(),token,false,false,"","")){
            chat.setPhoneActivityListener(active->{if(active)glow.incrementAndGet();});int port=chat.start();
            assertEquals(401,request(port,"wrong",args).getInt("http"));
            assertEquals(400,request(port,token,args).getInt("http"));
        }
        try(PhoneUseBridgeServer work=new PhoneUseBridgeServer(context(),token,false,true,"","")){
            work.setPhoneActivityListener(active->{if(active)glow.incrementAndGet();});
            assertEquals(400,request(work.start(),token,args).getInt("http"));
        }
        assertEquals(0,glow.get());
    }
    @Test public void realHttpsDownloadPersistsAndRefusesOverwrite() throws Exception {
        assertFalse("Do not interrupt a user's AI task",PhoneAgentService.isRunning());
        org.junit.Assume.assumeTrue("Enable online search/download before acceptance",new Prefs(context()).searchEnabled());
        String name="downloads/device-network-check-"+UUID.randomUUID()+".html",token="isolated-network-https";
        File target=AppStorage.workspace(context()).resolve(name);AtomicInteger glow=new AtomicInteger();
        JSONObject args=new JSONObject().put("url","https://example.com/").put("filePath",name).put("max_bytes",262144).put("timeout_sec",45);
        try(PhoneUseBridgeServer work=new PhoneUseBridgeServer(context(),token,false,true,"","")){
            work.setPhoneActivityListener(active->{if(active)glow.incrementAndGet();});int port=work.start();
            JSONObject response=request(port,token,args);assertEquals(response.toString(),200,response.getInt("http"));
            JSONObject result=response.getJSONObject("body");assertTrue(result.getBoolean("ok"));assertTrue(target.isFile());
            assertTrue(target.length()>0);assertEquals(target.length(),result.getLong("bytes"));
            String hash=AndroidNativeBuilder.sha256(target);assertEquals(hash,result.getString("sha256"));
            assertEquals(new Prefs(context()).searchProxy()?"socks":"direct",result.getString("route"));
            assertEquals(400,request(port,token,args).getInt("http"));assertEquals(hash,AndroidNativeBuilder.sha256(target));
            assertEquals(0,glow.get());
        }finally{Files.deleteIfExists(target.toPath());}
    }
    private JSONObject request(int port,String token,JSONObject args) throws Exception {
        byte[] payload=new JSONObject().put("action","network_download").put("args",args).toString().getBytes(StandardCharsets.UTF_8);
        try(Socket socket=new Socket()){
            socket.connect(new InetSocketAddress("127.0.0.1",port),3000);socket.setSoTimeout(60000);
            OutputStream out=socket.getOutputStream();
            out.write(("POST /tool HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\nx-phone-use-token: "+token+"\r\nContent-Length: "+payload.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));out.write(payload);out.flush();
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
            while((n=socket.getInputStream().read(buffer))!=-1){if(bytes.size()+n>512000)throw new IOException("Response too large");bytes.write(buffer,0,n);}
            String response=bytes.toString("UTF-8");int split=response.indexOf("\r\n\r\n");assertTrue(split>0);
            return new JSONObject().put("http",Integer.parseInt(response.substring(0,response.indexOf("\r\n")).split(" ")[1])).put("body",new JSONObject(response.substring(split+4)));
        }
    }
}
