package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Streaming, no-overwrite workspace downloads. No shell, model call, install or execution. */
final class NetworkDownloads implements AutoCloseable {
    interface Connections { HttpURLConnection open(URL url,Proxy proxy) throws IOException; }
    interface Publisher { void publish(File complete,File target) throws Exception; }
    private final Publisher publisher;
    private final WorkspaceFiles workspace;
    private final BooleanSupplier enabled;
    private final Connections connections;
    private final Set<HttpURLConnection> active=ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService timers=Executors.newSingleThreadScheduledExecutor();
    private final Semaphore slots=new Semaphore(2);
    private final Object commit=new Object();
    private volatile boolean closed;
    NetworkDownloads(WorkspaceFiles workspace,BooleanSupplier enabled) {
        this(workspace,enabled,(url,proxy)->(HttpURLConnection)url.openConnection(proxy));
    }
    NetworkDownloads(WorkspaceFiles workspace,BooleanSupplier enabled,Connections connections) {
        this(workspace,enabled,connections,(complete,target)->Files.createLink(target.toPath(),complete.toPath()));
    }
    NetworkDownloads(WorkspaceFiles workspace,BooleanSupplier enabled,Connections connections,Publisher publisher) {
        this.workspace=workspace;this.enabled=enabled;this.connections=connections;this.publisher=publisher;
    }
    JSONObject download(JSONObject args,Proxy route) throws Exception {
        check(Long.MAX_VALUE);
        String name=args.getString("filePath");
        if(name.length()>500||name.endsWith("/"))throw new IOException("请提供不超过 500 字符的工作区相对文件路径");
        for(String segment:name.split("/"))if(".git".equals(segment))throw new IOException("不能写入 Git 元数据");
        File target=workspace.resolve(name);
        if(target.exists())throw new IOException("文件已存在，请换一个名称；下载不会覆盖旧文件");
        long maximum=args.has("max_bytes")?args.getLong("max_bytes"):WorkspaceFiles.MAX_FILE;
        int seconds=args.has("timeout_sec")?args.getInt("timeout_sec"):120;
        if(maximum<1||maximum>WorkspaceFiles.MAX_FILE)throw new IOException("下载大小上限必须在 1 字节至 64 MiB 之间");
        if(seconds<2||seconds>180)throw new IOException("下载总超时必须在 2 至 180 秒之间");
        String expectedHash=args.optString("sha256").toLowerCase(Locale.ROOT);
        if(!expectedHash.isEmpty()&&!expectedHash.matches("[0-9a-f]{64}"))throw new IOException("SHA256 必须为 64 位十六进制");
        URL url=checkedUrl(args.getString("url"));
        if(!slots.tryAcquire())throw new IOException("最多同时下载两个文件，请等待当前下载完成");
        long started=System.nanoTime(),deadline=started+TimeUnit.SECONDS.toNanos(seconds);
        File temporary=null;
        try {
            for(int redirects=0;;redirects++) {
                check(deadline);HttpURLConnection connection=connections.open(url,route);active.add(connection);
                java.util.concurrent.ScheduledFuture<?> watchdog=null;
                try {
                    check(deadline);
                    watchdog=timers.schedule(connection::disconnect,Math.max(1,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
                    int remaining=(int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime()));
                    connection.setConnectTimeout(Math.min(15000,remaining));connection.setReadTimeout(Math.min(15000,remaining));
                    connection.setInstanceFollowRedirects(false);connection.setUseCaches(false);
                    connection.setRequestProperty("Accept-Encoding","identity");
                    connection.setRequestProperty("User-Agent","OpenCode-Phone/2.9.2 file-download");
                    int status=connection.getResponseCode();check(deadline);
                    if(status==301||status==302||status==303||status==307||status==308) {
                        if(redirects>=5)throw new IOException("下载重定向超过 5 次");
                        String location=connection.getHeaderField("Location");
                        if(location==null||location.isBlank())throw new IOException("重定向缺少 Location");
                        URL next=checkedUrl(new URL(url,location).toString());
                        if("https".equalsIgnoreCase(url.getProtocol())&&"http".equalsIgnoreCase(next.getProtocol()))
                            throw new IOException("拒绝 HTTPS 下载降级到 HTTP");
                        url=next;continue;
                    }
                    if(status!=200)throw new IOException("下载服务器返回 HTTP "+status+"，未保存文件");
                    long declared=connection.getContentLengthLong();
                    if(declared>maximum)throw new IOException("文件超过本次下载大小上限");
                    if(!target.getParentFile().isDirectory()&&!target.getParentFile().mkdirs())throw new IOException("无法创建下载目录");
                    workspace.resolve(name); // Recheck ancestors after the potentially slow request.
                    temporary=File.createTempFile(".import-download-",".part",target.getParentFile());
                    MessageDigest hash=MessageDigest.getInstance("SHA-256");long bytes=0;
                    try(InputStream input=connection.getInputStream();FileOutputStream output=new FileOutputStream(temporary)) {
                        byte[] buffer=new byte[32768];int count;
                        while(true) {
                            check(deadline);count=input.read(buffer);check(deadline);if(count<0)break;if(count==0)continue;
                            bytes+=count;if(bytes>maximum)throw new IOException("实际下载内容超过大小上限");
                            output.write(buffer,0,count);hash.update(buffer,0,count);
                        }
                        output.getFD().sync();
                    }
                    if(declared>=0&&declared!=bytes)throw new IOException("下载内容不完整，未保存文件");
                    StringBuilder digest=new StringBuilder();for(byte value:hash.digest())digest.append(String.format(Locale.ROOT,"%02x",value&255));
                    String actual=digest.toString();
                    if(!expectedHash.isEmpty()&&!expectedHash.equals(actual))throw new IOException("下载文件 SHA256 校验失败，未保存文件");
                    JSONObject result=new JSONObject().put("ok",true).put("filePath",name).put("absolute_path",target.getAbsolutePath())
                            .put("bytes",bytes).put("sha256",actual).put("content_type",connection.getContentType()==null?"":connection.getContentType())
                            .put("final_url",url.toString()).put("route",route.type()==Proxy.Type.DIRECT?"direct":"socks")
                            .put("redirects",redirects).put("duration_ms",TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started));
                    workspace.resolve(name);
                    // Android uses renameat2(RENAME_NOREPLACE); JVM fixtures use no-replace links.
                    // Neither publisher silently replaces a racing writer.
                    synchronized(commit){check(deadline);publisher.publish(temporary,target);}
                    try { Files.deleteIfExists(temporary.toPath());temporary=null; }
                    catch(IOException cleanup){result.put("cleanup_warning","文件已保存，但临时链接清理失败");temporary=null;}
                    return result;
                } finally {
                    if(watchdog!=null)watchdog.cancel(false);active.remove(connection);connection.disconnect();
                }
            }
        } finally {
            try { if(temporary!=null)Files.deleteIfExists(temporary.toPath()); }
            finally { slots.release(); }
        }
    }
    private void check(long deadline) throws IOException {
        if(closed||Thread.currentThread().isInterrupted())throw new IOException("下载已停止");
        if(!enabled.getAsBoolean())throw new IOException("联网下载已关闭或任务已结束");
        if(System.nanoTime()>=deadline)throw new java.net.SocketTimeoutException("下载超过总超时");
    }
    static URL checkedUrl(String value) throws IOException {
        if(value==null||value.length()>8192||java.util.regex.Pattern.compile("[\\x00-\\x20\\x7f]").matcher(value).find())throw new IOException("下载 URL 无效");
        URL url=new URL(value);
        if(!("https".equalsIgnoreCase(url.getProtocol())||"http".equalsIgnoreCase(url.getProtocol()))
                ||url.getHost().isEmpty()||url.getUserInfo()!=null)throw new IOException("仅支持不含内嵌账号密码的 HTTP(S) 下载 URL");
        return url;
    }
    @Override public void close(){synchronized(commit){closed=true;}for(HttpURLConnection connection:active)connection.disconnect();timers.shutdownNow();}
}
