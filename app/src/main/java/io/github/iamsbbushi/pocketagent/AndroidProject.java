package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Deterministic native Java project scaffold. No uploaded Gradle scripts are executed. */
final class AndroidProject {
    static final String FORMAT = "opencode-android-java";
    static final int COMPILE_SDK = 34;

    static JSONObject create(WorkspaceFiles workspace, String path, String packageName, String appName) throws Exception {
        if (packageName == null || !packageName.matches("[a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*){2,}"))
            throw new IllegalArgumentException("包名示例：com.example.myapp，只使用小写字母、数字、下划线");
        for (String part : packageName.split("\\."))
            if (List.of("class", "package", "public", "private", "protected", "return", "new", "null", "true", "false", "int", "void", "if", "else", "try", "catch", "finally", "for", "while", "switch", "case", "default", "import", "static", "extends", "implements", "interface", "enum", "this", "super").contains(part))
                throw new IllegalArgumentException("包名不能包含 Java 保留字");
        if (appName == null || appName.isBlank() || appName.length() > 80) throw new IllegalArgumentException("应用名称须为 1—80 字");
        File directory = workspace.resolve(path);
        if (directory.exists()) throw new IOException("项目目录已存在，不覆盖已有工程");
        if (!directory.mkdirs()) throw new IOException("无法创建项目目录");
        try {
            JSONObject config = new JSONObject().put("format", FORMAT).put("version", 1).put("package", packageName)
                    .put("name", appName).put("min_sdk", 26).put("target_sdk", 34).put("java_source", 8);
            workspace.writeNew(path + "/android-project.json", config.toString(2));
            workspace.writeNew(path + "/app/src/main/AndroidManifest.xml", """
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="%s" android:versionCode="1" android:versionName="1.0">
                      <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="34" />
                      <application android:label="@string/app_name" android:theme="@android:style/Theme.Material.Light.NoActionBar" android:allowBackup="false">
                        <activity android:name=".MainActivity" android:screenOrientation="portrait" android:exported="true">
                          <intent-filter><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
                        </activity>
                      </application>
                    </manifest>
                    """.replace("%s",packageName));
            workspace.writeNew(path + "/app/src/main/res/values/strings.xml", "<resources><string name=\"app_name\">" + xml(appName) + "</string></resources>");
            workspace.writeNew(path + "/app/src/main/res/layout/activity_main.xml", """
                    <LinearLayout xmlns:android="http://schemas.android.com/apk/res/android" android:layout_width="match_parent" android:layout_height="match_parent" android:orientation="vertical" android:gravity="center" android:padding="24dp">
                      <TextView android:id="@+id/status" android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="手机本地编译的原生 App" android:textSize="22sp" />
                      <Button android:id="@+id/count" android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="点我计数" />
                    </LinearLayout>
                    """);
            workspace.writeNew(path + "/app/src/main/java/" + packageName.replace('.', '/') + "/MainActivity.java", """
                    package %s;
                    import android.app.Activity;
                    import android.os.Bundle;
                    import android.view.View;
                    import android.widget.TextView;
                    public class MainActivity extends Activity {
                      private int count;
                      @Override public void onCreate(Bundle saved) {
                        super.onCreate(saved); setContentView(R.layout.activity_main);
                        final TextView status = (TextView) findViewById(R.id.status);
                        findViewById(R.id.count).setOnClickListener(new View.OnClickListener() {
                          public void onClick(View view) { status.setText("原生计数：" + (++count)); }
                        });
                      }
                    }
                    """.replace("%s",packageName));
            workspace.writeNew(path + "/settings.gradle.kts", "pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }\n"
                    + "dependencyResolutionManagement { repositories { google(); mavenCentral() } }\nrootProject.name = \"PhoneNativeApp\"\ninclude(\":app\")\n");
            workspace.writeNew(path + "/build.gradle.kts", "plugins { id(\"com.android.application\") version \"9.4.1\" apply false }\n");
            workspace.writeNew(path + "/gradle.properties", "android.useAndroidX=true\nkotlin.stdlib.default.dependency=false\n");
            workspace.writeNew(path + "/app/build.gradle.kts", "plugins { id(\"com.android.application\") }\nandroid { namespace = \"" + packageName + "\"; compileSdk = 34\n"
                    + "defaultConfig { applicationId = \"" + packageName + "\"; minSdk = 26; targetSdk = 34; versionCode = 1; versionName = \"1.0\" }\n"
                    + "compileOptions { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }\n}\n"
                    + "dependencies { implementation(fileTree(\"libs\") { include(\"*.jar\", \"*.aar\") }) }\n");
            workspace.writeNew(path + "/README.md", "# " + appName + "\n\n原生 Android Java 8 / View 工程。手机调用 android_build(project=\"" + path + "\") 编译 APK。\n"
                    + "内置 ECJ + API34 stubs + AAPT2 + D8 + zipalign + APK v2 签名，无需 JDK、Termux、电脑或联网。\n"
                    + "本地编译不运行 Gradle 脚本、不下载 Maven；支持 app/libs/*.jar / *.aar 及 app/src/main/jniLibs/<ABI>/*.so。\n"
                    + "可调用 android_install_dependencies(project, preset=\"camerax\" 或 \"tensorflow-lite\") 安装固定离线传递依赖。\n"
                    + "Java 源码为 Java8；可使用预编译 Kotlin 依赖，但不编译 Kotlin / Compose / C/C++ 源码。\n"
                    + "Gradle 文件用于导出到电脑继续开发（Gradle9.8/JDK17+），不是手机编译器的配置来源。\n");
            return inspect(workspace, path).put("created", true);
        } catch (Exception error) {
            // Keep partial source for diagnosis; never recursively erase the user's directory.
            throw new IOException("工程创建未完整完成；已写入文件保留：" + error.getMessage(), error);
        }
    }

    static JSONObject inspect(WorkspaceFiles workspace, String path) throws Exception {
        File project = workspace.resolve(path);
        if (!project.isDirectory()) throw new IOException("找不到项目目录");
        JSONObject config = new JSONObject(workspace.read(path + "/android-project.json"));
        if (!FORMAT.equals(config.optString("format")) || config.optInt("version") != 1) throw new IOException("需要 OpenCode 原生 Java 工程格式");
        int min = config.optInt("min_sdk", 26), target = config.optInt("target_sdk", 34);
        if (min < 26 || target < min || target > COMPILE_SDK) throw new IOException("SDK 范围必须为 26 ≤ min ≤ target ≤ 34");
        List<String> java = files(workspace, path + "/app/src/main/java", ".java");
        return new JSONObject().put("ok", true).put("project", path).put("package", config.getString("package"))
                .put("name", config.getString("name")).put("compile_sdk", COMPILE_SDK).put("min_sdk", min).put("target_sdk", target)
                .put("java_sources", java.size()).put("java_source", 8).put("native", true)
                .put("local_build", "ECJ / AAPT2 / D8 / zipalign / APK v2 signing")
                .put("builder_version","2.7.0").put("local_aar",true).put("jni_packaging",true).put("abis",new org.json.JSONArray(AndroidLibraries.abis(config)))
                .put("unsupported", "Kotlin source, Compose, Gradle execution, arbitrary Maven resolution, NDK compilation, annotation processors");
    }

    static List<String> files(WorkspaceFiles workspace, String path, String suffix) throws Exception {
        List<String> result = new ArrayList<>(); File directory = workspace.resolve(path);
        if (!directory.exists()) return result;
        scan(workspace, directory, suffix, result, 0); return result;
    }

    private static void scan(WorkspaceFiles workspace, File directory, String suffix, List<String> result, int depth) throws Exception {
        if (depth > 12 || result.size() > 1000) throw new IOException("工程目录 / 文件数量超限");
        File[] children = directory.listFiles(); if (children == null) return;
        for (File child : children) {
            String relative = workspace.root().toPath().relativize(child.toPath()).toString().replace(File.separatorChar, '/');
            workspace.resolve(relative); // Reject symbolic links, including links to files inside the workspace.
            if (child.isDirectory()) scan(workspace, child, suffix, result, depth + 1);
            else if (child.isFile() && (suffix.isEmpty() || child.getName().endsWith(suffix))) {
                if (result.size() >= 1000) throw new IOException("工程文件数量超限");
                result.add(relative);
            }
        }
        result.sort(String::compareTo);
    }

    private static String xml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }
}
