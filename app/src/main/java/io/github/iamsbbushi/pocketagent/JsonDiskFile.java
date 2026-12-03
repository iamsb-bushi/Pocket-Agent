package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** UTF-8, fsync + atomic replace, with a validated last-good recovery copy. */
final class JsonDiskFile {
    private final File file, backup;
    JsonDiskFile(File file) { this.file = file; backup = new File(file + ".bak"); }

    synchronized JSONObject read() throws IOException {
        if (!file.exists() && !backup.exists()) return null;
        try { return parse(file); }
        catch (Exception primary) {
            try { return parse(backup); }
            catch (Exception secondary) { throw new IOException("本地数据损坏，原文件已保留：" + file.getName(), primary); }
        }
    }

    private static JSONObject parse(File path) throws Exception {
        if (!path.isFile() || path.length() > 32L * 1024 * 1024) throw new IOException("JSON 文件无效或过大");
        return new JSONObject(new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8));
    }

    synchronized void write(JSONObject value) throws IOException {
        byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 32L * 1024 * 1024) throw new IOException("本地 JSON 超过 32 MB，请先备份整理历史");
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法创建数据目录");
        File next = new File(file + ".next");
        try (FileOutputStream output = new FileOutputStream(next)) {
            output.write(bytes);
            output.getFD().sync();
        }
        // A damaged primary must never replace the last good backup.
        try { parse(file); Files.copy(file.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING); }
        catch (Exception ignored) { /* first write or recovering primary */ }
        try { Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
            Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        if (!backup.exists()) Files.copy(file.toPath(), backup.toPath());
    }
    /** Memory/Skills deletion must not resurrect an older secret from the recovery copy. */
    synchronized void writeReplacingRecovery(JSONObject value) throws IOException {
        write(value);
        File pending = new File(backup + ".next");
        try {
            try (FileOutputStream output = new FileOutputStream(pending)) {
                output.write(value.toString().getBytes(StandardCharsets.UTF_8)); output.getFD().sync();
            }
            Files.move(pending.toPath(), backup.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException error) {
            // Primary is already committed. A missing recovery is safer than restoring deleted data.
            Files.deleteIfExists(backup.toPath()); Files.deleteIfExists(pending.toPath());
        }
    }
}
