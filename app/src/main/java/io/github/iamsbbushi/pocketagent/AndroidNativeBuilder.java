package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import com.android.tools.r8.CompilationMode;
import com.android.tools.r8.D8;
import com.android.tools.r8.D8Command;
import com.android.tools.r8.OutputMode;
import org.eclipse.jdt.internal.compiler.batch.Main;
import org.json.JSONArray;
import org.json.JSONObject;
import javax.security.auth.x500.X500Principal;
import java.io.*;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.zip.*;

/** Runs in a separate app process. Compiles Java/resources; never runs project Gradle/code. */
final class AndroidNativeBuilder {
    static final long MAX_APK_BYTES = 128L*1024*1024;
    private final Context context;
    private final ShellCommandRunner runner = new ShellCommandRunner(Process::destroyForcibly);
    private volatile boolean cancelled;
    private final JSONObject timings = new JSONObject();
    private final BoundedWriter log = new BoundedWriter();
    private String stage = "prepare";

    AndroidNativeBuilder(Context context) { this.context = context.getApplicationContext(); }
    void cancel() { cancelled = true; runner.cancelAll(); }
    private void check() throws InterruptedException { if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException("本地编译已停止"); }

    JSONObject build(String projectPath) throws Exception {
        long start = SystemClock.elapsedRealtime();
        WorkspaceFiles workspace = AppStorage.workspace(context);
        JSONObject info = AndroidProject.inspect(workspace, projectPath);
        File project = workspace.resolve(projectPath);
        String id = UUID.randomUUID().toString();
        File temporary = new File(context.getCacheDir(), "android-build/" + id);
        RuntimeBootstrap.mkdir(temporary);
        String artifactPath = projectPath + "/build/opencode-" + id + ".apk";
        File artifact = workspace.resolve(artifactPath);
        try {
            check(); File platform = platform();
            List<String> sourceNames = AndroidProject.files(workspace, projectPath + "/app/src/main/java", ".java");
            if (sourceNames.isEmpty()) throw new IOException("工程没有 Java 源文件");
            if (!AndroidProject.files(workspace, projectPath + "/app/src/main", ".kt").isEmpty()) throw new IOException("当前手机编译器只支持 Java 8，不支持 Kotlin / Compose");
            long sourceBytes = 0; for (String name : sourceNames) sourceBytes += workspace.resolve(name).length();
            if (sourceBytes > 4 * 1024 * 1024) throw new IOException("Java 源文件总量不能超过 4 MB");
            stage="dependencies";long time=SystemClock.elapsedRealtime();
            JSONObject config=new JSONObject(workspace.read(projectPath+"/android-project.json"));
            List<String> abis=AndroidLibraries.abis(config);
            AndroidLibraries libraries=AndroidLibraries.prepare(workspace,projectPath,temporary,abis);
            timings.put(stage,SystemClock.elapsedRealtime()-time);check();
            stage="manifest_merge";time=SystemClock.elapsedRealtime();
            Map<String,Object> placeholders=new HashMap<>();JSONObject supplied=config.optJSONObject("manifest_placeholders");
            if(supplied!=null)for(Iterator<String> keys=supplied.keys();keys.hasNext();){String key=keys.next();
                Object value=supplied.get(key);if(!(value instanceof String||value instanceof Number||value instanceof Boolean))throw new IOException("Manifest placeholder 必须为字符串 / 数字 / 布尔值");placeholders.put(key,value);
            }
            File manifest=AndroidManifestMerge.merge(workspace.resolve(projectPath+"/app/src/main/AndroidManifest.xml"),libraries.manifests,
                    new File(temporary,"AndroidManifest.xml"),info.getString("package"),info.getInt("min_sdk"),info.getInt("target_sdk"),placeholders,log);
            timings.put(stage,SystemClock.elapsedRealtime()-time);check();
            File classes = new File(temporary, "classes"), generated = new File(temporary, "generated"), dex = new File(temporary, "dex");
            RuntimeBootstrap.mkdir(classes); RuntimeBootstrap.mkdir(generated); RuntimeBootstrap.mkdir(dex);
            File compiledRes = new File(temporary, "resources.zip"), resourcesApk = new File(temporary, "resources.ap_");
            stage = "aapt2_compile"; time = SystemClock.elapsedRealtime();
            // Resolve every resource first, so the native tool cannot follow an uploaded symlink.
            AndroidProject.files(workspace, projectPath + "/app/src/main/res", "");
            command("libandroid_aapt2.so", project, "compile", "--dir", workspace.resolve(projectPath + "/app/src/main/res").getAbsolutePath(), "-o", compiledRes.getAbsolutePath());
            List<File> resourceZips=new ArrayList<>();
            for(int i=0;i<libraries.resources.size();i++){
                File zip=new File(temporary,"library-res-"+i+".zip");command("libandroid_aapt2.so",project,"compile","--dir",libraries.resources.get(i).getAbsolutePath(),"-o",zip.getAbsolutePath());resourceZips.add(zip);check();
            }
            timings.put(stage, SystemClock.elapsedRealtime() - time); check();
            stage = "aapt2_link"; time = SystemClock.elapsedRealtime();
            List<String> link=new ArrayList<>(List.of("link","-I",platform.getAbsolutePath(),"--manifest",manifest.getAbsolutePath(),
                    "--java",generated.getAbsolutePath(),"--min-sdk-version",String.valueOf(info.getInt("min_sdk")),"--target-sdk-version",String.valueOf(info.getInt("target_sdk")),
                    "--auto-add-overlay","-o",resourcesApk.getAbsolutePath()));
            if(!libraries.packages.isEmpty()){link.add("--extra-packages");link.add(String.join(":",libraries.packages));}
            for(File zip:resourceZips){link.add("-R");link.add(zip.getAbsolutePath());}link.add("-R");link.add(compiledRes.getAbsolutePath());
            command("libandroid_aapt2.so",project,link.toArray(new String[0]));
            timings.put(stage, SystemClock.elapsedRealtime() - time); check();
            stage = "java_compile"; time = SystemClock.elapsedRealtime();
            List<String> arguments = new ArrayList<>(List.of("-1.8", "-proc:none", "-encoding", "UTF-8", "-bootclasspath", platform.getAbsolutePath(), "-d", classes.getAbsolutePath()));
            if (!libraries.jars.isEmpty()) {
                List<String> paths = new ArrayList<>(); for (File file : libraries.jars) paths.add(file.getAbsolutePath());
                arguments.add("-classpath"); arguments.add(String.join(File.pathSeparator, paths));
            }
            for (String name : sourceNames) arguments.add(workspace.resolve(name).getAbsolutePath());
            try (java.util.stream.Stream<Path> paths = Files.walk(generated.toPath())) {
                paths.filter(p -> p.toString().endsWith(".java")).sorted().forEach(p -> arguments.add(p.toString()));
            }
            PrintWriter output = new PrintWriter(log);
            if (!new Main(output, output, false).compile(arguments.toArray(new String[0]))) throw new IOException("Java 编译失败，见诊断");
            output.flush(); timings.put(stage, SystemClock.elapsedRealtime() - time); check();
            stage = "d8"; time = SystemClock.elapsedRealtime();
            D8Command.Builder d8 = D8Command.builder(new com.android.tools.r8.DiagnosticsHandler(){
                @Override public void error(com.android.tools.r8.Diagnostic message){try{log.write("D8 error: "+message.getDiagnosticMessage()+"\n");}catch(IOException ignored){}}
                @Override public void warning(com.android.tools.r8.Diagnostic message){try{log.write("D8 warning: "+message.getDiagnosticMessage()+"\n");}catch(IOException ignored){}}
            }).setMinApiLevel(info.getInt("min_sdk"))
                    .setMode(CompilationMode.DEBUG).setOutput(dex.toPath(), OutputMode.DexIndexed).addLibraryFiles(platform.toPath());
            try (java.util.stream.Stream<Path> paths = Files.walk(classes.toPath())) {
                List<Path> files = paths.filter(p -> p.toString().endsWith(".class")).sorted().collect(java.util.stream.Collectors.toList());
                d8.addProgramFiles(files);
            }
            for (File jar : libraries.jars) d8.addProgramFiles(jar.toPath());
            D8.run(d8.build()); timings.put(stage, SystemClock.elapsedRealtime() - time); check();
            stage = "package"; time = SystemClock.elapsedRealtime();
            File unsigned = new File(temporary, "unsigned.apk");
            packageApk(libraries, resourcesApk, dex, unsigned);
            timings.put(stage, SystemClock.elapsedRealtime() - time); check();
            stage = "zipalign"; time = SystemClock.elapsedRealtime();
            File aligned = new File(temporary, "aligned.apk");
            command("libandroid_zipalign.so", temporary, "-p", "-f", "4", unsigned.getAbsolutePath(), aligned.getAbsolutePath());
            timings.put(stage, SystemClock.elapsedRealtime() - time); check();
            stage = "sign"; time = SystemClock.elapsedRealtime();
            File signed = new File(temporary, "signed.apk");
            ApkSigner.SignerConfig signer = signingKey();
            new ApkSigner.Builder(List.of(signer)).setInputApk(aligned).setOutputApk(signed)
                    .setMinSdkVersion(info.getInt("min_sdk")).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(false).setV4SigningEnabled(false).build().sign();
            ApkVerifier.Result signature = new ApkVerifier.Builder(signed).setMinCheckedPlatformVersion(info.getInt("min_sdk")).build().verify();
            if (!signature.isVerified() || !signature.isVerifiedUsingV2Scheme()) throw new IOException("APK v2 签名自检失败：" + signature.getErrors());
            android.content.pm.PackageInfo parsed = context.getPackageManager().getPackageArchiveInfo(signed.getAbsolutePath(), 0);
            if (parsed == null || !info.getString("package").equals(parsed.packageName)) throw new IOException("APK Manifest / 包名自检失败");
            if (signed.length() > MAX_APK_BYTES) throw new IOException("本地 APK 超过当前 128 MB 限制");
            RuntimeBootstrap.mkdir(artifact.getParentFile());
            Files.move(signed.toPath(), artifact.toPath(), StandardCopyOption.ATOMIC_MOVE);
            timings.put(stage, SystemClock.elapsedRealtime() - time);
            JSONObject result = info.put("built", true).put("apk", artifactPath).put("apk_bytes", artifact.length())
                    .put("sha256", sha256(artifact)).put("signature_v2_verified", true).put("manifest_verified", true)
                    .put("uid", android.os.Process.myUid()).put("total_ms", SystemClock.elapsedRealtime() - start).put("timing_ms", timings)
                    .put("log", log.toString()).put("remote_build", false).put("uses_termux", false).put("uses_jdk", false)
                    .put("dependencies",libraries.inputs).put("aar_count",libraries.manifests.size()).put("dependency_jars",libraries.jars.size())
                    .put("abis",new JSONArray(abis)).put("jni_libraries",libraries.nativeInfo)
                    .put("native_packaging","STORED + zipalign -p (4KB); ELF 16KB compatibility is reported, not assumed")
                    .put("manifest_merger","Google 31.2.2").put("tflite_assets_stored",true);
            RuntimeBootstrap.writeText(workspace.resolve(artifactPath + ".build.json"), result.toString(2));
            return result;
        } catch (Throwable failure) {
            failure.printStackTrace(new PrintWriter(log));
            return new JSONObject().put("ok", false).put("built", false).put("stage", stage)
                    .put("error", failure.getMessage() == null ? failure.toString() : failure.getMessage()).put("log", log.toString())
                    .put("timing_ms", timings).put("total_ms", SystemClock.elapsedRealtime() - start);
        } finally {
            runner.cancelAll();
            deleteCache(context, temporary);
        }
    }

    // Also used by the reverse worker: same validated SDK, no duplicate extraction logic.
    File platform() throws Exception {
        JSONObject manifest;
        try (InputStream input = context.getAssets().open("android-build/toolchain.json")) { manifest = new JSONObject(new String(readBounded(input,64000), StandardCharsets.UTF_8)); }
        String expected = manifest.getJSONObject("files").getJSONObject("android-api34.jar").getString("sha256");
        File folder = new File(context.getFilesDir(), "android-development/api34"); RuntimeBootstrap.mkdir(folder);
        File target = new File(folder, "android.jar"), marker = new File(folder, "sha256.txt");
        if (target.isFile() && marker.isFile() && new String(Files.readAllBytes(marker.toPath()),StandardCharsets.UTF_8).equals(expected) && target.length() == manifest.getJSONObject("files").getJSONObject("android-api34.jar").getLong("bytes")) return target;
        File next = new File(folder, "android.jar.next");
        try (InputStream input = context.getAssets().open("android-build/android-api34.jar")) { Files.copy(input, next.toPath(), StandardCopyOption.REPLACE_EXISTING); }
        if (!sha256(next).equals(expected)) throw new IOException("内置 Android API 校验失败");
        Files.move(next.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        RuntimeBootstrap.writeText(marker, expected); return target;
    }

    private void command(String executable, File cwd, String... args) throws Exception {
        check(); List<String> command = new ArrayList<>(); command.add(new File(context.getApplicationInfo().nativeLibraryDir, executable).getAbsolutePath());
        command.addAll(Arrays.asList(args)); ProcessBuilder builder = new ProcessBuilder(command).directory(cwd);
        for (String key : List.of("HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy", "ALL_PROXY", "all_proxy")) builder.environment().remove(key);
        JSONObject result = runner.run(builder, 60000, 64000); log.write(result.optString("output"));
        if (!result.optBoolean("ok")) throw new IOException(executable + " 失败：exit=" + result.optInt("exit_code") + " timeout=" + result.optBoolean("timed_out") + " " + result.optString("output"));
    }

    private void packageApk(AndroidLibraries libraries, File resources, File dex, File output) throws Exception {
        Set<String> names = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output)); ZipFile source = new ZipFile(resources)) {
            Enumeration<? extends ZipEntry> entries = source.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement(); if (entry.isDirectory()) continue;
                if (!names.add(entry.getName())) throw new IOException("资源 APK 重复条目");
                try (InputStream input = source.getInputStream(entry)) { putZip(zip, entry.getName(), readBounded(input,16*1024*1024), entry.getMethod() == ZipEntry.STORED); }
            }
            File[] files = dex.listFiles(); if (files == null || files.length == 0) throw new IOException("D8 没有输出 DEX");
            for (File file : files) if (file.getName().matches("classes(?:[0-9]+)?\\.dex")) {
                if (!names.add(file.getName())) throw new IOException("重复 DEX");
                putZip(zip, file.getName(), Files.readAllBytes(file.toPath()), false);
            }
            for(Map<String,File> group:List.of(libraries.javaResources,libraries.assets,libraries.natives))for(Map.Entry<String,File> entry:group.entrySet()){
                check();String name=entry.getKey();if(!names.add(name))throw new IOException("APK 文件条目冲突: "+name);
                putFile(zip,name,entry.getValue(),name.startsWith("lib/")||name.endsWith(".tflite")||name.endsWith(".lite"));
            }
        }
    }

    private static void putFile(ZipOutputStream zip,String name,File file,boolean stored) throws IOException {
        ZipEntry entry=new ZipEntry(name);
        if(stored){CRC32 crc=new CRC32();try(InputStream input=Files.newInputStream(file.toPath())){byte[] b=new byte[65536];int n;while((n=input.read(b))!=-1)crc.update(b,0,n);}entry.setMethod(ZipEntry.STORED);entry.setSize(file.length());entry.setCompressedSize(file.length());entry.setCrc(crc.getValue());}
        zip.putNextEntry(entry);Files.copy(file.toPath(),zip);zip.closeEntry();
    }

    private static void putZip(ZipOutputStream zip, String name, byte[] bytes, boolean stored) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        if (stored) { CRC32 crc = new CRC32(); crc.update(bytes); entry.setMethod(ZipEntry.STORED); entry.setSize(bytes.length); entry.setCompressedSize(bytes.length); entry.setCrc(crc.getValue()); }
        zip.putNextEntry(entry); zip.write(bytes); zip.closeEntry();
    }

    private static byte[] readBounded(InputStream input,int maximum) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buffer=new byte[16384];int n;
        while((n=input.read(buffer))>=0){if(bytes.size()+n>maximum)throw new IOException("构建文件超出内存读取边界");bytes.write(buffer,0,n);}
        return bytes.toByteArray();
    }

    private static ApkSigner.SignerConfig signingKey() throws Exception {
        String alias = "opencode-phone-android-debug-v1";
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null);
        if (!keys.containsAlias(alias)) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(new X500Principal("CN=OpenCode Phone Local Debug"))
                    .setCertificateSerialNumber(BigInteger.ONE).setCertificateNotBefore(new Date(0))
                    .setCertificateNotAfter(new Date(4102444800000L)).build());
            generator.generateKeyPair();
        }
        PrivateKey key = (PrivateKey) keys.getKey(alias, null); X509Certificate certificate = (X509Certificate) keys.getCertificate(alias);
        return new ApkSigner.SignerConfig.Builder("phone-local", key, List.of(certificate)).build();
    }

    static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256"); try (InputStream input = Files.newInputStream(file.toPath())) { byte[] buffer = new byte[65536]; int n; while ((n=input.read(buffer))>=0) digest.update(buffer,0,n); }
        StringBuilder value = new StringBuilder(); for (byte b : digest.digest()) value.append(String.format(Locale.ROOT,"%02x",b & 255)); return value.toString();
    }

    static void deleteCache(Context context, File directory) throws Exception {
        String prefix = new File(context.getCacheDir(), "android-build").getCanonicalPath() + File.separator;
        if (!directory.getCanonicalPath().startsWith(prefix)) throw new IOException("拒绝清理非构建缓存路径");
        if (!directory.exists()) return;
        try (java.util.stream.Stream<Path> files = Files.walk(directory.toPath())) {
            for (Path file : files.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList())) Files.deleteIfExists(file);
        }
    }

    private static final class BoundedWriter extends Writer {
        private final StringBuilder value = new StringBuilder();
        @Override public synchronized void write(char[] c, int offset, int count) { int n = Math.max(0,Math.min(count,64000-value.length())); value.append(c,offset,n); }
        @Override public void flush() {} @Override public void close() {}
        @Override public synchronized String toString() { return value.toString(); }
    }
}
