package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.system.Os;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** APK-owned OpenCode and offline dependency bootstrap; never invokes Termux or a PC. */
final class RuntimeBootstrap {
    static final String VERSION = "2.2.6";
    // These pinned offline packages are schema helpers, not the running engine/plugin API.
    static final String BOOTSTRAP_VERSION = "1.18.34";
    private static final String ASSET = "opencode-bootstrap-" + BOOTSTRAP_VERSION + ".zip";
    private static final long MAX_UNPACKED = 128L * 1024 * 1024;

    static synchronized Paths prepare(Context context, String projectName) throws Exception {
        File libraryDir = new File(context.getApplicationInfo().nativeLibraryDir);
        File loader = new File(libraryDir, "libopencode_loader.so");
        File binary = new File(libraryDir, "libopencode.so");
        if (!loader.canExecute() || !binary.exists()) {
            throw new IOException("APK 未包含 ARM64 OpenCode 运行时");
        }
        File root = new File(context.getFilesDir(), "embedded-opencode");
        File home = new File(root, "home");
        File project = new File(root, projectName);
        File tmp = new File(root, "tmp");
        File bootstrap = new File(root, "bootstrap-" + BOOTSTRAP_VERSION);
        mkdir(new File(home, ".local/share"));
        mkdir(new File(home, ".local/share/opencode"));
        mkdir(new File(home, ".local/state"));
        mkdir(new File(home, ".cache"));
        mkdir(tmp);
        mkdir(project);
        install(context, bootstrap);
        linkDependencies(bootstrap, new File(home, ".config/opencode"));
        DeepSeekProvider.writeGlobalPolicy(home);
        linkDependencies(bootstrap, new File(project, ".opencode"));
        return new Paths(libraryDir, loader, binary, home, tmp, project);
    }

    private static void install(Context context, File destination) throws Exception {
        File marker = new File(destination, ".apk-bootstrap-ready");
        if (marker.isFile()
                && new File(destination, "node_modules/@opencode-ai/plugin/dist/tool.js").isFile()) return;
        mkdir(destination);
        String prefix = destination.getCanonicalPath() + File.separator;
        long total = 0;
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(context.getAssets().open(ASSET))) {
            ZipEntry entry;
            byte[] buffer = new byte[64 * 1024];
            while ((entry = zip.getNextEntry()) != null) {
                if (++count > 15000) throw new IOException("依赖归档条目过多");
                File target = new File(destination, entry.getName());
                if (!target.getCanonicalPath().startsWith(prefix)) {
                    throw new IOException("依赖归档路径无效");
                }
                if (entry.isDirectory()) mkdir(target);
                else {
                    mkdir(target.getParentFile());
                    try (FileOutputStream output = new FileOutputStream(target)) {
                        int read;
                        while ((read = zip.read(buffer)) >= 0) {
                            total += read;
                            if (total > MAX_UNPACKED) throw new IOException("依赖归档过大");
                            output.write(buffer, 0, read);
                        }
                    }
                }
                zip.closeEntry();
            }
        }
        writeText(marker, BOOTSTRAP_VERSION);
    }

    private static void linkDependencies(File bootstrap, File configDir) throws Exception {
        mkdir(configDir);
        File modules = new File(configDir, "node_modules");
        if (!modules.exists()) {
            Os.symlink(new File(bootstrap, "node_modules").getAbsolutePath(), modules.getAbsolutePath());
        }
        // Retain an already installed directory on upgrades. New installations share one
        // dependency tree between global config, chat, and Phone Use without npm downloads.
        for (String name : new String[]{"package.json", "package-lock.json"}) {
            Files.copy(new File(bootstrap, name).toPath(), new File(configDir, name).toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static ProcessBuilder builder(Paths paths, String model, String title, String proxyUrl) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(paths.loader.getAbsolutePath());
        command.add("--library-path");
        command.add(paths.libraryDir.getAbsolutePath());
        command.add(paths.binary.getAbsolutePath());
        command.add("run");
        // A missing explicit title keeps OpenCode's native title agent enabled.
        if (title != null) { command.add("--title"); command.add(title); }
        command.add("--format");
        command.add("json");
        command.add("--model");
        command.add(DeepSeekProvider.nativeModel(model));
        command.add("--auto");
        command.add("--thinking");
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(paths.project).redirectErrorStream(true);
        Map<String, String> env = builder.environment();
        // No inherited paid credential may enter an unrelated free-model process.
        env.remove("DEEPSEEK_API_KEY");
        env.put("HOME", paths.home.getAbsolutePath());
        env.put("XDG_DATA_HOME", new File(paths.home, ".local/share").getAbsolutePath());
        env.put("XDG_CACHE_HOME", new File(paths.home, ".cache").getAbsolutePath());
        env.put("XDG_CONFIG_HOME", new File(paths.home, ".config").getAbsolutePath());
        env.put("XDG_STATE_HOME", new File(paths.home, ".local/state").getAbsolutePath());
        env.put("TMPDIR", paths.tmp.getAbsolutePath());
        LinuxEnvironment.configure(paths, env);
        // Do not let V2 schema migration modify the V1 database needed for rollback.
        env.put("OPENCODE_DB", new File(paths.home, ".local/share/opencode/opencode-phone-v2.db").getAbsolutePath());
        env.put("PWD", paths.project.getAbsolutePath());
        env.put("LANG", "C.UTF-8");
        env.put("LC_ALL", "C.UTF-8");
        env.put("NO_COLOR", "1");
        env.put("OPENCODE_DISABLE_AUTOUPDATE", "1");
        env.put("OPENCODE_DISABLE_MODELS_FETCH", "1");
        env.put("OPENCODE_EXPERIMENTAL_DISABLE_FILEWATCHER", "1");
        env.put("OPENCODE_DISABLE_FFF", "1");
        // Keep OpenCode's own client identity and authentication defaults untouched.
        env.put("HTTPS_PROXY", proxyUrl);
        env.put("HTTP_PROXY", proxyUrl);
        env.put("https_proxy", proxyUrl);
        env.put("http_proxy", proxyUrl);
        env.put("NO_PROXY", "127.0.0.1,localhost");
        env.put("no_proxy", "127.0.0.1,localhost");
        return builder;
    }

    static Process start(ProcessBuilder builder) throws Exception {
        return start(builder, () -> false);
    }

    static Process start(ProcessBuilder builder, java.util.function.BooleanSupplier cancelled) throws Exception {
        // loader --library-path libraryDir binary; V2 must never try to spawn that loader as its CLI.
        return NativeV2Process.start(builder, 4, cancelled);
    }

    static void mkdir(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建目录：" + directory);
    }

    static void writeText(File file, String value) throws IOException {
        mkdir(file.getParentFile());
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
        }
    }

    static final class Paths {
        final File libraryDir, loader, binary, home, tmp, project;
        Paths(File libraryDir, File loader, File binary, File home, File tmp, File project) {
            this.libraryDir = libraryDir;
            this.loader = loader;
            this.binary = binary;
            this.home = home;
            this.tmp = tmp;
            this.project = project;
        }
    }
}
