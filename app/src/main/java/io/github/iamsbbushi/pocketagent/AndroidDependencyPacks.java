package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Offline pinned transitive dependencies. Installs only verified, non-executable inputs. */
final class AndroidDependencyPacks {
    static JSONObject summary(Context context) throws Exception {
        JSONObject packs=catalog(context).getJSONObject("presets"),result=new JSONObject();
        for(Iterator<String> names=packs.keys();names.hasNext();){String name=names.next();JSONObject pack=packs.getJSONObject(name);result.put(name,new JSONObject().put("artifact_count",pack.getJSONArray("artifacts").length()).put("bytes",pack.getLong("bytes")).put("version",name.equals("camerax")?"1.3.4":"2.16.1"));}
        return result;
    }
    static JSONObject catalog(Context context) throws Exception {
        try(InputStream stream=context.getAssets().open("android-deps/catalog.json")){
            ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
            while((n=stream.read(buffer))!=-1){if(out.size()+n>256000)throw new IOException("依赖目录元数据超限");out.write(buffer,0,n);}
            return new JSONObject(out.toString("UTF-8"));
        }
    }
    static JSONObject install(Context context,WorkspaceFiles workspace,String project,String preset) throws Exception {
        AndroidProject.inspect(workspace,project);
        JSONObject packs=catalog(context).getJSONObject("presets");if(!packs.has(preset))throw new IOException("离线依赖包只支持 camerax / tensorflow-lite");
        JSONObject pack=packs.getJSONObject(preset);File temporary=new File(context.getCacheDir(),"android-build/pack-"+UUID.randomUUID());temporary.mkdirs();
        List<File> staged=new ArrayList<>();List<String> targets=new ArrayList<>();
        try {
            File archive=new File(temporary,"pack.zip");
            try(InputStream input=context.getAssets().open("android-deps/"+pack.getString("asset"));OutputStream output=Files.newOutputStream(archive.toPath())){
                byte[] buffer=new byte[65536];long count=0;int n;
                while((n=input.read(buffer))!=-1){count+=n;if(count>pack.getLong("bytes"))throw new IOException("依赖包大小校验失败");output.write(buffer,0,n);}
            }
            if(archive.length()!=pack.getLong("bytes")||!AndroidNativeBuilder.sha256(archive).equals(pack.getString("sha256")))throw new IOException("依赖包 SHA256 校验失败");
            JSONArray artifacts=pack.getJSONArray("artifacts");
            try(ZipFile zip=new ZipFile(archive)){
                for(int i=0;i<artifacts.length();i++){
                    if(Thread.currentThread().isInterrupted())throw new InterruptedException("依赖安装已停止");
                    JSONObject info=artifacts.getJSONObject(i);String name=info.getString("file");
                    if(!name.matches("[A-Za-z0-9_.+-]+\\.(aar|jar)"))throw new IOException("依赖包文件名无效");
                    String path=project+"/app/libs/"+name;File destination=workspace.resolve(path);
                    // Preflight conflicts before changing the project; identical shared artifacts are reused.
                    if(destination.exists()){
                        if(!destination.isFile()||!AndroidNativeBuilder.sha256(destination).equals(info.getString("sha256")))throw new IOException("已有不同版本 / 内容的依赖文件，不覆盖: "+path);
                        continue;
                    }
                    ZipEntry entry=zip.getEntry("libs/"+name);if(entry==null||info.getLong("bytes")>WorkspaceFiles.MAX_FILE)throw new IOException("离线包缺少依赖或大小超限");
                    File file=new File(temporary,name);try(InputStream input=zip.getInputStream(entry);OutputStream output=Files.newOutputStream(file.toPath())){
                        byte[] buffer=new byte[65536];long count=0;int n;while((n=input.read(buffer))!=-1){count+=n;if(count>info.getLong("bytes"))throw new IOException("依赖解包超限");output.write(buffer,0,n);}
                    }
                    if(file.length()!=info.getLong("bytes")||!AndroidNativeBuilder.sha256(file).equals(info.getString("sha256")))throw new IOException("依赖 SHA256 校验失败: "+name);
                    staged.add(file);targets.add(path);
                }
            }
            // Each commit is atomic and never overwrites; interrupted commits can be resumed safely.
            for(int i=0;i<staged.size();i++)try(InputStream input=Files.newInputStream(staged.get(i).toPath())){workspace.importFile(targets.get(i),input);}
            JSONArray coordinates=new JSONArray();for(int i=0;i<artifacts.length();i++)coordinates.put(artifacts.getJSONObject(i).getString("coordinate"));
            return new JSONObject().put("ok",true).put("project",project).put("preset",preset).put("installed",staged.size()).put("artifact_count",artifacts.length()).put("coordinates",coordinates)
                    .put("offline",true).put("network_requests",0).put("note","同 SHA 依赖复用，不覆盖不同内容。第三方 AAR 仍须自备完整传递依赖；不执行 Gradle。");
        } finally {AndroidNativeBuilder.deleteCache(context,temporary);}
    }
}
