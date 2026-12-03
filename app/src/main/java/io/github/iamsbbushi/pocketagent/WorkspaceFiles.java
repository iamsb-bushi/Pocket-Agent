package io.github.iamsbbushi.pocketagent;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** App-owned workspace. SAF imports never follow links or overwrite runtime metadata. */
final class WorkspaceFiles {
    static final long MAX_FILE = 64L * 1024 * 1024;
    private final File root;
    WorkspaceFiles(File root) throws IOException {
        this.root = root.getCanonicalFile();
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建工作区");
    }
    File root() { return root; }
    File resolve(String name) throws IOException {
        if (name == null || name.isBlank() || name.indexOf('\0') >= 0 || name.contains("\\")) throw new IOException("文件路径无效");
        if (name.startsWith("/") || new File(name).isAbsolute()) throw new IOException("请使用工作区相对路径");
        for (String part : name.split("/"))
            if (part.equals("..") || part.equals(".opencode") || part.equals("opencode.jsonc") || part.equals("AGENTS.md"))
                throw new IOException("不能访问运行时配置或越过工作区");
        File candidate = new File(root, name);
        File cursor = candidate;
        while (cursor != null && !cursor.equals(root)) {
            if (Files.isSymbolicLink(cursor.toPath())) throw new IOException("不允许符号链接文件");
            cursor = cursor.getParentFile();
        }
        if (!candidate.getCanonicalPath().startsWith(root.getPath() + File.separator)) throw new IOException("路径超出工作区");
        return candidate;
    }
    void importFile(String name, InputStream input) throws IOException {
        File target = resolve(name);
        if (target.exists()) throw new IOException("文件已存在，请换一个名称");
        if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs()) throw new IOException("无法创建文件目录");
        File next = new File(target.getParentFile(), ".import-" + java.util.UUID.randomUUID());
        try {
            try (OutputStream output = Files.newOutputStream(next.toPath())) {
                byte[] buffer = new byte[8192]; long total = 0; int n;
                while ((n = input.read(buffer)) >= 0) {
                    total += n; if (total > MAX_FILE) throw new IOException("单个导入文件不能超过 64 MB");
                    output.write(buffer, 0, n);
                }
            }
            Files.move(next.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(next.toPath()); }
    }
    void writeNew(String name, String content) throws IOException {
        importFile(name, new java.io.ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8)));
    }
    String read(String name) throws IOException {
        File path = resolve(name);
        if (!path.isFile() || path.length() > 256 * 1024) throw new IOException("仅预览不超过 256 KB 的文本文件");
        return new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8);
    }
    List<String> list() throws IOException {
        List<String> files = new ArrayList<>(); scan(root, files, 0);
        files.sort(Comparator.naturalOrder()); return files;
    }
    private void scan(File folder, List<String> result, int depth) throws IOException {
        if (depth > 12 || result.size() >= 2000) throw new IOException("工作区超过 2000 个文件或 12 层目录，未静默截断");
        File[] entries = folder.listFiles(); if (entries == null) return;
        for (File entry : entries) {
            if (entry.getName().equals(".opencode") || entry.getName().equals(".git") || entry.getName().startsWith(".import-")
                    || entry.getName().equals("node_modules")) continue;
            String relative = root.toPath().relativize(entry.toPath()).toString().replace(File.separatorChar, '/');
            if (relative.equals("AGENTS.md") || relative.equals("opencode.jsonc")) continue;
            if (Files.isSymbolicLink(entry.toPath())) continue;
            if (Files.isDirectory(entry.toPath(), LinkOption.NOFOLLOW_LINKS)) scan(entry, result, depth + 1);
            else if (entry.isFile()) result.add(relative);
            if (result.size() > 2000) throw new IOException("工作区文件过多，未静默截断");
        }
    }
    void exportZip(OutputStream output) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            long total = 0;
            for (String name : list()) {
                File file = resolve(name); total += file.length();
                if (file.length() > MAX_FILE || total > 128L * 1024 * 1024) throw new IOException("导出大小超限");
                zip.putNextEntry(new ZipEntry(name)); Files.copy(file.toPath(), zip); zip.closeEntry();
            }
        }
    }
}
