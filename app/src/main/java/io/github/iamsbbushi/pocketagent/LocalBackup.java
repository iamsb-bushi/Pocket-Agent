package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import org.json.JSONObject;
import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Explicit offline export, never uploads app data or bundles dependency caches. */
final class LocalBackup {
    static void export(Context context, OutputStream output) throws Exception {
        Prefs prefs = new Prefs(context);
        if (PhoneAgentService.isRunning())
            throw new IllegalStateException("请先停止当前任务");
        if (!prefs.flush()) throw new java.io.IOException("无法刷新本地配置");
        ChatStore store = ChatStore.get(context); store.save();
        if (!store.storageError.isEmpty()) throw new java.io.IOException(store.storageError);
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            put(zip, "manifest.json", new JSONObject().put("format", "opencode-phone-backup").put("version", 1)
                    .put("runtime", RuntimeBootstrap.VERSION).put("created", System.currentTimeMillis()).toString().getBytes(StandardCharsets.UTF_8));
            for (String path : new String[]{"conversations.json", "memory.json", "skills.json", "embedded-opencode/home/.local/share/opencode/opencode.db",
                    "embedded-opencode/home/.local/share/opencode/opencode.db-wal", "embedded-opencode/home/.local/share/opencode/opencode.db-shm"}) {
                File file = new File(context.getFilesDir(), path);
                if (file.isFile()) { zip.putNextEntry(new ZipEntry("data/" + path)); Files.copy(file.toPath(), zip); zip.closeEntry(); }
            }
            File preferences = new File(context.getApplicationInfo().dataDir, "shared_prefs/opencode_free_settings.xml");
            if (preferences.isFile()) { zip.putNextEntry(new ZipEntry("shared_prefs/opencode_free_settings.xml")); Files.copy(preferences.toPath(), zip); zip.closeEntry(); }
            WorkspaceFiles workspace = AppStorage.workspace(context); long total = 0;
            for (String path : workspace.list()) {
                File file = workspace.resolve(path); total += file.length();
                if (file.length() > WorkspaceFiles.MAX_FILE || total > 128L * 1024 * 1024) throw new java.io.IOException("工作区备份大小超限");
                zip.putNextEntry(new ZipEntry("workspace/" + path)); Files.copy(file.toPath(), zip); zip.closeEntry();
            }
        }
    }
    private static void put(ZipOutputStream zip, String path, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(path)); zip.write(bytes); zip.closeEntry();
    }
}
