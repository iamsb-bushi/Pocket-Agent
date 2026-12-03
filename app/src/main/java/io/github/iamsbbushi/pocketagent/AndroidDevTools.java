package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONObject;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Shared production tools used by the local UI and the original OpenCode plugin. */
final class AndroidDevTools implements AutoCloseable {
    private final Context context;
    private volatile AndroidBuildClient client;
    private final java.util.Set<AndroidReverseClient> reverse=java.util.concurrent.ConcurrentHashMap.newKeySet();
    AndroidDevTools(Context context) { this.context=context.getApplicationContext(); }
    JSONObject status() throws Exception {
        JSONObject toolchain;
        try(InputStream input=context.getAssets().open("android-build/toolchain.json")){
            java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;
            while((n=input.read(buffer))>=0){if(bytes.size()+n>64000)throw new java.io.IOException("工具链元数据过大");bytes.write(buffer,0,n);}
            toolchain=new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8));
        }
        return new JSONObject().put("ok",true).put("local_native_build",true).put("compile_sdk",AndroidProject.COMPILE_SDK).put("java_source",8)
                .put("toolchain",toolchain).put("uses_termux",false).put("uses_pc",false).put("uses_jdk",false)
                .put("signing","per-install AndroidKeyStore debug key, APK v2")
                .put("builder_version","2.7.0").put("local_aar",true).put("jni_packaging",true).put("offline_dependency_packs",AndroidDependencyPacks.summary(context))
                .put("limits","Java source 4 MB; 96 AAR/JAR, up to 64 MB each; extraction 512 MB total; assets 64 MB each / 128 MB total; APK 128 MB; 180 second timeout")
                .put("unsupported","Kotlin source / Compose / Gradle execution / arbitrary Maven resolution / NDK compilation / annotation processors");
    }
    JSONObject execute(String action, JSONObject args) throws Exception {
        if ("android_reverse_status".equals(action)) return AndroidReverseEngine.status();
        if (AndroidReverseEngine.isAction(action)) {
            AndroidReverseClient job=new AndroidReverseClient(context);reverse.add(job);
            try{return job.execute(action,args);}finally{job.close();reverse.remove(job);}
        }
        return switch(action) {
            case "android_status" -> status();
            case "android_create_project" -> AndroidProject.create(AppStorage.workspace(context),args.getString("project"),args.getString("package_name"),args.getString("app_name"));
            case "android_inspect_project" -> AndroidProject.inspect(AppStorage.workspace(context),args.getString("project"));
            case "android_install_dependencies" -> AndroidDependencyPacks.install(context,AppStorage.workspace(context),args.getString("project"),args.getString("preset"));
            case "android_build" -> {
                AndroidBuildClient build=new AndroidBuildClient(context);client=build;
                try { yield build.build(args.getString("project")); }
                finally { build.close();if(client==build)client=null; }
            }
            default -> throw new IllegalArgumentException("未知 Android 开发工具");
        };
    }
    @Override public void close(){for(AndroidReverseClient r:reverse)r.close();AndroidBuildClient active=client;if(active!=null)active.close();}
}
