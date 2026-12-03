package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import brut.androlib.ApkBuilder;
import brut.androlib.ApkDecoder;
import brut.androlib.Config;
import brut.directory.ExtFile;
import com.android.tools.smali.baksmali.Baksmali;
import com.android.tools.smali.baksmali.BaksmaliOptions;
import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.MultiDexContainer;
import com.android.tools.smali.smali.Smali;
import com.android.tools.smali.smali.SmaliOptions;
import jadx.api.JadxArgs;
import jadx.api.JadxDecompiler;
import jadx.plugins.input.dex.DexInputPlugin;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipFile;

/** Real upstream libraries, run only in :androidreverse, never on the chat/UI thread. */
final class AndroidReverseEngine {
    static final long MAX_INPUT=128L*1024*1024, MAX_EXPANDED=512L*1024*1024;
    private final Context context;
    private final WorkspaceFiles workspace;
    AndroidReverseEngine(Context context,WorkspaceFiles workspace){this.context=context;this.workspace=workspace;}
    static boolean isAction(String action){return List.of("android_jadx","android_baksmali","android_smali","android_apktool_decode","android_apktool_build").contains(action);}
    static JSONObject status() throws Exception {
        return new JSONObject().put("ok",true).put("local",true).put("uses_termux",false).put("uses_pc",false)
                .put("jadx","1.5.1").put("jadx_runtime_label",JadxDecompiler.getVersion()).put("jadx_min_api",34).put("smali_baksmali","3.0.9").put("smali_output_api",28).put("apktool_build_framework_sdk",34).put("apktool",brut.androlib.ApktoolProperties.getVersion())
                .put("actions",new JSONArray(List.of("android_jadx","android_baksmali","android_smali","android_apktool_decode","android_apktool_build")))
                .put("limits","128 MiB input; 512 MiB expanded; 20000 entries; 180s worker timeout; 2 threads; no overwrite")
                .put("notes","JADX emits Java-like source (not guaranteed recompilable); Apktool build emits UNSIGNED APK. These local tools do not register a REA MCP server.");
    }
    JSONObject execute(String action,JSONObject args) throws Exception {
        if(!isAction(action))throw new IllegalArgumentException("未知本地逆向工具");
        long started=System.nanoTime();
        File input=workspace.resolve(args.getString("input")),output=workspace.resolve(args.getString("output"));
        if(output.exists())throw new IOException("输出已存在，不覆盖："+args.getString("output"));
        if(!input.exists())throw new IOException("输入不存在");
        boolean directory=action.equals("android_smali")||action.equals("android_apktool_build");
        if(input.isDirectory()!=directory)throw new IOException(directory?"此操作需要输入目录":"此操作需要 APK / DEX 文件");
        checkTree(input,MAX_INPUT);
        if(!directory && input.length()>MAX_INPUT)throw new IOException("输入超过 128 MiB");
        if(!directory){try(java.io.InputStream stream=Files.newInputStream(input.toPath())){if(stream.read()==0x50 && stream.read()==0x4b)checkZip(input);}}
        if(directory && output.getCanonicalPath().startsWith(input.getCanonicalPath()+File.separator))throw new IOException("输出不能位于输入目录内");
        RuntimeBootstrap.mkdir(output.getParentFile());
        File job=new File(output.getParentFile(),".reverse-"+UUID.randomUUID());RuntimeBootstrap.mkdir(job);
        File result=new File(job,"result");
        JSONObject report=new JSONObject().put("worker_pid",android.os.Process.myPid()).put("offline",true).put("action",action).put("input",args.getString("input")).put("output",args.getString("output"));
        try {
            if(action.equals("android_jadx")){
                if(android.os.Build.VERSION.SDK_INT<34)throw new IOException("本版 JADX 适配要求 Android 14 / API34 及以上，其他工具请分别查看回执");
                JadxArgs options=new JadxArgs();options.setInputFile(input);options.setOutDir(result);options.setSkipResources(true);options.setThreadsCount(2);
                options.setPluginLoader(new jadx.api.plugins.loader.JadxPluginLoader(){
                    public java.util.List<jadx.api.plugins.JadxPlugin> load(){return java.util.Collections.singletonList(new DexInputPlugin());}
                    public void close(){}
                });
                try(JadxDecompiler jadx=new JadxDecompiler(options)){
                    jadx.load();int classes=jadx.getClasses().size();if(classes==0)throw new IOException("JADX 未加载到 DEX 类");
                    jadx.saveSources();int errors=jadx.getErrorsCount();report.put("classes",classes).put("decompilation_errors",errors).put("partial",errors>0)
                            .put("resources_decoded",false).put("note","资源解码请使用 android_apktool_decode；Java 输出不保证可重编译");
                }
            }else if(action.equals("android_smali")){
                SmaliOptions options=new SmaliOptions();options.jobs=2;options.apiLevel=28;options.outputDexFile=result.getAbsolutePath();
                if(!Smali.assemble(options,input.getAbsolutePath()))throw new IOException("Smali 汇编失败，未发布 DEX");
                if(DexFileFactory.loadDexFile(result,Opcodes.getDefault()).getClasses().isEmpty())throw new IOException("汇编 DEX 不含类");
                report.put("output_api",28);
            }else if(action.equals("android_baksmali")){
                MultiDexContainer<?> dex=DexFileFactory.loadDexContainer(input,Opcodes.getDefault());JSONArray names=new JSONArray();int i=0;
                for(String entry:dex.getDexEntryNames()){
                    MultiDexContainer.DexEntry<?> item=dex.getEntry(entry);if(item==null)throw new IOException("无法读取 DEX 条目");
                    File folder=new File(result,i++==0?"smali":"smali_classes"+i);BaksmaliOptions options=new BaksmaliOptions();options.apiLevel=35;
                    if(!Baksmali.disassembleDexFile(item.getDexFile(),folder,2,options))throw new IOException("Baksmali 反汇编失败");names.put(entry);
                }
                if(i==0)throw new IOException("输入不含 DEX");report.put("dex_entries",names);
            }else{
                Config config=new Config();config.setJobs(2);config.setFrameworkDirectory(new File(job,"framework").getAbsolutePath());
                if(action.equals("android_apktool_decode"))new ApkDecoder(new ExtFile(input),config).decode(result);
                else{
                    File copy=new File(job,"decoded");copyTree(input,copy);
                    // The installed ARM64 aapt2 accepts the existing verified SDK34
                    // table, not Apktool's newer compact framework table (device probe).
                    // Publicize using upstream Framework.install, never rewrite app IDs.
                    new brut.androlib.res.Framework(config).install(new AndroidNativeBuilder(context).platform());
                    report.put("framework_sdk",34);
                    config.setAaptBinary(new InstalledExecutable(new File(context.getApplicationInfo().nativeLibraryDir,"libandroid_aapt2.so")));
                    config.setCopyOriginalFiles(false);new ApkBuilder(new ExtFile(copy),config).build(result);
                    checkZip(result);try(ZipFile zip=new ZipFile(result)){if(zip.getEntry("AndroidManifest.xml")==null)throw new IOException("重建 APK 缺少 Manifest");}report.put("signed",false).put("note","Apktool 输出未签名，不能直接安装；原输入目录不变");
                }
            }
            if(!result.exists())throw new IOException("工具没有产生输出");
            long[] size=checkTree(result,MAX_EXPANDED);report.put("files",size[1]).put("bytes",size[0]);
            if(size[1]==0)throw new IOException("工具输出为空");
            new AndroidDownloadPublish(context).publish(result,output);
            return report.put("ok",true).put("duration_ms",(System.nanoTime()-started)/1000000);
        }finally{deleteJob(job);}
    }
    // Apktool unconditionally chmods a user-specified aapt. APK-installed native
    // libraries are already executable but intentionally not chmod-able by the app.
    // Accept the requested state only if access(X_OK) actually succeeds; never copy
    // an executable into writable app data or alter installed library permissions.
    private static final class InstalledExecutable extends File {
        InstalledExecutable(File path){super(path.getAbsolutePath());}
        @Override public boolean setExecutable(boolean executable){return executable && canExecute();}
        @Override public boolean setExecutable(boolean executable,boolean ownerOnly){return executable && canExecute();}
    }
    static void checkZip(File input) throws Exception {
        try(ZipFile zip=new ZipFile(input)){
            long size=0;int count=0;java.util.Set<String> names=new java.util.HashSet<>();
            for(java.util.Enumeration<? extends java.util.zip.ZipEntry> it=zip.entries();it.hasMoreElements();){
                java.util.zip.ZipEntry entry=it.nextElement();String name=entry.getName();
                if(++count>20000||name.startsWith("/")||name.contains("\\")||name.indexOf('\0')>=0)throw new IOException("APK ZIP 路径 / 条目数无效");
                for(String part:name.split("/"))if(part.equals("..")||part.equals("."))throw new IOException("APK ZIP 路径穿越");
                if(!names.add(name))throw new IOException("APK ZIP 重复条目");
                if(entry.getSize()<0 || (size+=entry.getSize())>MAX_EXPANDED)throw new IOException("APK 解压大小超限");
            }
        }
    }
    static long[] checkTree(File input,long limit) throws Exception {
        long bytes=0,count=0,files=0;
        try(java.util.stream.Stream<Path> paths=Files.walk(input.toPath())){
            for(java.util.Iterator<Path> it=paths.iterator();it.hasNext();){Path path=it.next();
                if(++count>20000||Files.isSymbolicLink(path))throw new IOException("输入 / 输出含链接或过多条目");
                if(!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS)){
                    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("不支持特殊文件");
                    files++;bytes+=Files.size(path);if(bytes>limit)throw new IOException("输入 / 输出大小超限");
                }
            }
        }
        return new long[]{bytes,files};
    }
    private static void copyTree(File input,File out) throws Exception {
        try(java.util.stream.Stream<Path> paths=Files.walk(input.toPath())){
            for(java.util.Iterator<Path> it=paths.iterator();it.hasNext();){Path p=it.next();File to=new File(out,input.toPath().relativize(p).toString());
                if(Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS))RuntimeBootstrap.mkdir(to);else Files.copy(p,to.toPath());
            }
        }
    }
    private static void deleteJob(File job) throws Exception {
        try(java.util.stream.Stream<Path> paths=Files.walk(job.toPath())){for(Path p:paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new))Files.deleteIfExists(p);}
    }
}
