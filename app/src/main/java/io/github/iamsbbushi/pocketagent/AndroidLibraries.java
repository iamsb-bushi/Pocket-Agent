package io.github.iamsbbushi.pocketagent;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;

/** Local AAR/JAR/JNI inputs. Never executes a dependency, Gradle script or processor. */
final class AndroidLibraries {
    static final long MAX_INPUT = 64L*1024*1024, MAX_EXPANDED = 512L*1024*1024;
    static final int MAX_LIBRARIES = 96;
    static final Set<String> ABIS = Set.of("arm64-v8a","armeabi-v7a","x86","x86_64");
    final List<File> jars = new ArrayList<>(), manifests = new ArrayList<>(), resources = new ArrayList<>();
    final Set<String> packages = new LinkedHashSet<>();
    final Map<String,File> assets = new LinkedHashMap<>(), natives = new LinkedHashMap<>(), javaResources = new LinkedHashMap<>();
    final JSONArray inputs = new JSONArray(), nativeInfo = new JSONArray();
    private final File temporary;
    private long expanded;
    private int fileCount, sequence;
    private final Set<String> classes = new HashSet<>();
    private AndroidLibraries(File temporary) { this.temporary=temporary; }

    static List<String> abis(JSONObject config) throws Exception {
        JSONArray values=config.optJSONArray("abis"); if(values==null)return List.of("arm64-v8a");
        if(values.length()==0||values.length()>4)throw new IOException("abis 必须选 1—4 个 Android ABI");
        List<String> result=new ArrayList<>();
        for(int i=0;i<values.length();i++){String abi=values.getString(i);if(!ABIS.contains(abi)||result.contains(abi))throw new IOException("未知或重复的 ABI: "+abi);result.add(abi);}
        return result;
    }
    static AndroidLibraries prepare(WorkspaceFiles workspace,String project,File temporary,List<String> abis) throws Exception {
        AndroidLibraries result=new AndroidLibraries(temporary);
        List<String> libs=AndroidProject.files(workspace,project+"/app/libs","");
        for(String path:libs)if(path.endsWith(".aar")||path.endsWith(".jar")){
            if(result.inputs.length()>=MAX_LIBRARIES)throw new IOException("AAR/JAR 数量不能超过 "+MAX_LIBRARIES);
            File file=workspace.resolve(path);if(file.length()>MAX_INPUT)throw new IOException("依赖单文件超过 64 MB: "+path);
            result.inputs.put(new JSONObject().put("file",path).put("bytes",file.length()).put("sha256",digest(file)));
            if(path.endsWith(".aar"))result.aar(file,abis);else result.jar(file);
        }
        for(String path:AndroidProject.files(workspace,project+"/app/src/main/jniLibs","")){
            String relative=path.substring((project+"/app/src/main/jniLibs/").length());result.localNative(workspace.resolve(path),relative,abis);
        }
        for(String path:libs)if(path.endsWith(".so"))result.localNative(workspace.resolve(path),path.substring((project+"/app/libs/").length()),abis);
        // App assets intentionally override library assets, as in an Android application build.
        for(String path:AndroidProject.files(workspace,project+"/app/src/main/assets","")){
            File file=workspace.resolve(path);result.assets.put("assets/"+path.substring((project+"/app/src/main/assets/").length()),file);
        }
        long total=0;for(File file:result.assets.values()){total+=file.length();if(file.length()>64L*1024*1024||total>128L*1024*1024)throw new IOException("assets 单文件限 64 MB、合计限 128 MB");}
        return result;
    }
    private void aar(File input,List<String> abis) throws Exception {
        File directory=new File(temporary,"aar-"+(sequence++));if(!directory.mkdirs())throw new IOException("无法创建 AAR 缓存");
        Set<String> names=new HashSet<>();List<File> classJars=new ArrayList<>();
        try(ZipFile zip=new ZipFile(input)){
            Enumeration<? extends ZipEntry> entries=zip.entries();int count=0;
            while(entries.hasMoreElements()){
                ZipEntry entry=entries.nextElement();String name=entry.getName();safeEntry(name);
                if(!names.add(name)||++count>10000)throw new IOException("AAR 重复条目或条目数量超限: "+input.getName());
                if(entry.isDirectory())continue;
                boolean jni=name.startsWith("jni/")&&name.endsWith(".so");
                if(jni){String relative=name.substring(4);validateNativePath(relative);if(!abis.contains(relative.split("/")[0]))continue;}
                boolean selected=name.equals("AndroidManifest.xml")||name.equals("classes.jar")||name.startsWith("res/")||name.startsWith("assets/")||jni
                        ||name.matches("libs/[^/]+\\.jar")||name.equals("META-INF/com/android/build/gradle/aar-metadata.properties");
                if(!selected)continue;
                File target=new File(directory,name);target.getParentFile().mkdirs();
                try(InputStream stream=zip.getInputStream(entry)){copy(stream,target);}
                if(name.equals("AndroidManifest.xml")){
                    org.w3c.dom.Element manifest=parseXml(target).getDocumentElement();String pkg=manifest.getAttribute("package");
                    if(!pkg.matches("[a-zA-Z_$][\\w$]*(?:\\.[a-zA-Z_$][\\w$]*)+"))throw new IOException("AAR Manifest 缺少有效 package: "+input.getName());
                    packages.add(pkg);manifests.add(target);
                }else if(name.equals("classes.jar")||name.startsWith("libs/"))classJars.add(target);
                else if(name.startsWith("assets/"))unique(assets,name,target);
                else if(jni)nativeFile(target,name.substring(4));
                else if(name.endsWith("aar-metadata.properties")){
                    Properties properties=new Properties();try(InputStream stream=Files.newInputStream(target.toPath())){properties.load(stream);}
                    int sdk=Integer.parseInt(properties.getProperty("minCompileSdk","1"));
                    if(sdk>AndroidProject.COMPILE_SDK)throw new IOException(input.getName()+" 需要 compileSdk "+sdk+"，当前为 "+AndroidProject.COMPILE_SDK);
                }
            }
        }
        if(!names.contains("AndroidManifest.xml"))throw new IOException("不是有效 AAR，缺少 AndroidManifest.xml: "+input.getName());
        File res=new File(directory,"res");if(res.isDirectory())resources.add(res);
        for(File jar:classJars)jar(jar);
    }
    private void jar(File input) throws Exception {
        File output=new File(temporary,"classpath-"+(sequence++)+".jar");int count=0;
        Set<String> names=new HashSet<>();
        try(ZipFile source=new ZipFile(input);ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(output.toPath()))){
            Enumeration<? extends ZipEntry> entries=source.entries();
            while(entries.hasMoreElements()){
                ZipEntry entry=entries.nextElement();String name=entry.getName();safeEntry(name);
                if(!names.add(name)||++count>50000)throw new IOException("JAR 重复条目或条目数量超限: "+input.getName());
                if(entry.isDirectory()||name.equals("module-info.class")||name.startsWith("META-INF/versions/"))continue;
                if(name.endsWith(".class")){
                    if(!classes.add(name))throw new IOException("重复 Java class: "+name+"，检查冲突依赖版本");
                    zip.putNextEntry(new ZipEntry(name));try(InputStream stream=source.getInputStream(entry)){copy(stream,zip);}zip.closeEntry();
                }else if(!name.startsWith("META-INF/")||name.startsWith("META-INF/services/")){
                    File target=new File(temporary,"jar-resource-"+(sequence++));try(InputStream stream=source.getInputStream(entry)){copy(stream,target);}
                    if(name.startsWith("META-INF/services/")&&javaResources.containsKey(name)){
                        LinkedHashSet<String> lines=new LinkedHashSet<>(Files.readAllLines(javaResources.get(name).toPath(),StandardCharsets.UTF_8));
                        lines.addAll(Files.readAllLines(target.toPath(),StandardCharsets.UTF_8));Files.write(target.toPath(),String.join("\n",lines).getBytes(StandardCharsets.UTF_8));javaResources.put(name,target);
                    }else unique(javaResources,name,target);
                }
            }
        }
        jars.add(output);
    }
    private void localNative(File file,String relative,List<String> abis) throws Exception {
        if(!relative.endsWith(".so"))return;validateNativePath(relative);
        if(abis.contains(relative.split("/")[0]))nativeFile(file,relative);
    }
    private void nativeFile(File file,String relative) throws Exception {
        String abi=relative.split("/")[0];int alignment=elfAlignment(file,abi);
        String name="lib/"+relative;
        if(!natives.containsKey(name))nativeInfo.put(new JSONObject().put("entry",name).put("bytes",file.length()).put("sha256",digest(file)).put("min_load_alignment",alignment).put("elf_16kb_compatible",alignment>=16384));
        unique(natives,name,file);
    }
    static void validateNativePath(String relative) throws IOException {
        String[] pieces=relative.split("/",-1);
        if(pieces.length!=2||!ABIS.contains(pieces[0])||!pieces[1].matches("lib[a-zA-Z0-9_.+-]+\\.so"))throw new IOException("JNI 路径应为 <ABI>/libname.so: "+relative);
    }
    static int elfAlignment(File file,String abi) throws IOException {
        if(file.length()>MAX_INPUT)throw new IOException("单个 native 库超过 64 MB");
        try(RandomAccessFile input=new RandomAccessFile(file,"r")){
            byte[] raw=new byte[64];input.readFully(raw);ByteBuffer h=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
            int bits=(abi.equals("arm64-v8a")||abi.equals("x86_64"))?2:1;
            int machine=switch(abi){case "arm64-v8a"->183;case "armeabi-v7a"->40;case "x86"->3;default->62;};
            if(h.getInt(0)!=0x464c457f||raw[4]!=bits||raw[5]!=1||h.getShort(16)!=3||Short.toUnsignedInt(h.getShort(18))!=machine)throw new IOException("JNI 不是对应 ABI 的 Android ELF shared library: "+abi+"/"+file.getName());
            long offset=bits==2?h.getLong(32):Integer.toUnsignedLong(h.getInt(28));int size=Short.toUnsignedInt(h.getShort(bits==2?54:42)),count=Short.toUnsignedInt(h.getShort(bits==2?56:44));
            if(count==0||count>1024||size<(bits==2?56:32)||offset<0||offset+(long)size*count>file.length())throw new IOException("无效 ELF program headers");
            long minimum=Long.MAX_VALUE;
            for(int i=0;i<count;i++){input.seek(offset+(long)i*size);byte[] ph=new byte[bits==2?56:32];input.readFully(ph);ByteBuffer p=ByteBuffer.wrap(ph).order(ByteOrder.LITTLE_ENDIAN);if(p.getInt(0)==1)minimum=Math.min(minimum,bits==2?p.getLong(48):Integer.toUnsignedLong(p.getInt(28)));}
            if(minimum<4096||minimum==Long.MAX_VALUE)throw new IOException("ELF LOAD 对齐不足或没有 LOAD segment");return(int)Math.min(minimum,Integer.MAX_VALUE);
        }
    }
    static org.w3c.dom.Document parseXml(File file) throws Exception {
        if(file.length()>2L*1024*1024)throw new IOException("Manifest 超过 2 MB");
        // Android's DOM implementation doesn't implement every Xerces feature.
        // Reject DTDs before parsing, including UTF-16/32 ASCII markup with NULs.
        String markup=new String(Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8).replace("\0","");
        if(markup.toUpperCase(Locale.ROOT).contains("<!DOCTYPE"))throw new IOException("Manifest 不允许 DOCTYPE / 外部实体");
        DocumentBuilderFactory factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder().parse(file);
    }
    static void safeEntry(String name) throws IOException {
        if(name.isEmpty()||name.startsWith("/")||name.contains("//")||name.contains("\\")||name.indexOf('\0')>=0||name.indexOf(':')>=0)throw new IOException("依赖 ZIP 条目路径无效");
        for(String part:name.split("/"))if(part.equals("..")||part.equals("."))throw new IOException("依赖 ZIP 路径逃逸");
    }
    private void copy(InputStream input,File output) throws Exception {try(OutputStream out=Files.newOutputStream(output.toPath())){copy(input,out);}}
    private void copy(InputStream input,OutputStream output) throws Exception {
        if(++fileCount>100000)throw new IOException("依赖解包文件数量超限");
        byte[] buffer=new byte[65536];long size=0;int n;
        while((n=input.read(buffer))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedException("依赖处理已停止");size+=n;expanded+=n;if(size>MAX_INPUT||expanded>MAX_EXPANDED)throw new IOException("依赖解包超过 64 MB 单文件 / 512 MB 合计");output.write(buffer,0,n);}
    }
    private static void unique(Map<String,File> files,String name,File file) throws Exception {
        File old=files.get(name);if(old!=null&&!digest(old).equals(digest(file)))throw new IOException("依赖文件冲突: "+name+"，不能静默选择不同的 native 库或资源");files.put(name,file);
    }
    private static String digest(File file) throws Exception {
        java.security.MessageDigest digest=java.security.MessageDigest.getInstance("SHA-256");try(InputStream input=Files.newInputStream(file.toPath())){byte[] b=new byte[65536];int n;while((n=input.read(b))!=-1)digest.update(b,0,n);}
        StringBuilder out=new StringBuilder();for(byte b:digest.digest())out.append(String.format(Locale.ROOT,"%02x",b&255));return out.toString();
    }
}
