package io.github.iamsbbushi.pocketagent;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Authoritative, atomic experience packages. Native SKILL.md files are derived, never the only copy. */
final class SkillStore {
    static final int MAX_SKILLS = 50, MAX_FILES = 128, MAX_MARKDOWN = 65536;
    static final long MAX_PACKAGE = 8L * 1024 * 1024, MAX_STORE = 16L * 1024 * 1024;
    private final JsonDiskFile disk;
    private final List<JSONObject> items = new ArrayList<>();

    SkillStore(File file) throws Exception {
        disk = new JsonDiskFile(file); JSONObject root = disk.read();
        if (root == null) return;
        if (root.optInt("version") != 1 || root.optJSONArray("skills") == null) throw new IOException("Skills 数据版本无效，未覆盖原文件");
        JSONArray skills = root.getJSONArray("skills");
        if (skills.length() > MAX_SKILLS) throw new IOException("Skills 条目超限");
        Set<String> names = new HashSet<>();
        for (int i = 0; i < skills.length(); i++) {
            JSONObject value = new JSONObject(skills.getJSONObject(i).toString()); validate(value);
            if (!names.add(value.getString("name"))) throw new IOException("重复 Skill 名称");
            items.add(value);
        }
    }
    synchronized JSONArray list(boolean enabledOnly) throws Exception {
        JSONArray result = new JSONArray();
        for (JSONObject item : items) if (!enabledOnly || item.optBoolean("enabled", true)) result.put(metadata(item));
        return result;
    }
    synchronized JSONObject snapshot() throws Exception { return new JSONObject().put("version", 1).put("skills", new JSONArray(items.toString())); }
    synchronized JSONObject get(String name) throws Exception {
        checkName(name);
        for (JSONObject item : items) if (name.equals(item.optString("name"))) return new JSONObject(item.toString());
        throw new IllegalArgumentException("Skill 不存在：" + name);
    }
    synchronized JSONObject read(String name, String path) throws Exception {
        JSONObject item = get(name); if (!item.optBoolean("enabled", true)) throw new IllegalStateException("Skill 已禁用");
        return preview(name, path);
    }
    synchronized JSONObject preview(String name, String path) throws Exception {
        JSONObject item = get(name);
        String file = path == null || path.isBlank() ? "SKILL.md" : path; checkPath(file);
        byte[] bytes;
        if ("SKILL.md".equals(file)) bytes = item.getString("markdown").getBytes(StandardCharsets.UTF_8);
        else {
            JSONObject files = item.getJSONObject("files"); if (!files.has(file)) throw new IllegalArgumentException("Skill 文件不存在");
            bytes = Base64.getDecoder().decode(files.getString(file));
        }
        if (bytes.length > MAX_MARKDOWN) throw new IOException("文件过大，模型读取上限 64 KB；请在 Skills 页导出完整包");
        String content = decodeText(bytes);
        return new JSONObject().put("skill", metadata(item)).put("path", file).put("content", content)
                .put("files", new JSONArray(sortedKeys(item.getJSONObject("files"))));
    }
    synchronized JSONObject install(JSONObject candidate, int expectedRevision, String origin, String source,
                                    String reason, JSONArray evidence) throws Exception {
        JSONObject next = new JSONObject(candidate.toString()); validate(next);
        if (reason.length() > 1000 || source.length() > 200) throw new IllegalArgumentException("Skill 来源信息过长");
        int index = -1;
        for (int i = 0; i < items.size(); i++) if (next.getString("name").equals(items.get(i).getString("name"))) index = i;
        JSONObject old = index < 0 ? null : items.get(index);
        if (old != null && expectedRevision != old.optInt("revision", 1)) throw new IOException("同名 Skill 已存在或版本已变化，须确认覆盖 / 重新读取 revision");
        if (old == null && expectedRevision > 0) throw new IOException("Skill 已删除，请重新读取列表");
        if (old == null && items.size() >= MAX_SKILLS) throw new IOException("Skills 已满（50 个），请先整理");
        long now = System.currentTimeMillis();
        next.put("revision", old == null ? 1 : old.optInt("revision", 1) + 1).put("created", old == null ? now : old.optLong("created"))
                .put("updated", now).put("origin", origin).put("source", source).put("reason", reason)
                .put("evidence", evidence == null ? new JSONArray() : new JSONArray(evidence.toString()))
                .put("enabled", old == null || old.optBoolean("enabled", true));
        if (index < 0) items.add(0, next); else items.set(index, next);
        try { save(); } catch (Exception error) { if (index < 0) items.remove(next); else items.set(index, old); throw error; }
        return metadata(next);
    }
    synchronized void setEnabled(String name, boolean enabled) throws Exception {
        for (int i = 0; i < items.size(); i++) if (name.equals(items.get(i).optString("name"))) {
            JSONObject old = items.get(i), next = new JSONObject(old.toString()).put("enabled", enabled)
                    .put("revision", old.optInt("revision", 1) + 1).put("updated", System.currentTimeMillis());
            items.set(i, next); try { save(); } catch (Exception e) { items.set(i, old); throw e; } return;
        }
        throw new IllegalArgumentException("Skill 不存在");
    }
    synchronized void delete(String name) throws Exception {
        for (int i = 0; i < items.size(); i++) if (name.equals(items.get(i).optString("name"))) {
            JSONObject old = items.remove(i); try { save(); } catch (Exception e) { items.add(i, old); throw e; } return;
        }
        throw new IllegalArgumentException("Skill 不存在");
    }
    synchronized void exportZip(String name, OutputStream output) throws Exception {
        JSONObject item = get(name);
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            put(zip, name + "/SKILL.md", item.getString("markdown").getBytes(StandardCharsets.UTF_8));
            JSONObject files = item.getJSONObject("files");
            for (String path : sortedKeys(files)) put(zip, name + "/" + path, Base64.getDecoder().decode(files.getString(path)));
        }
    }
    /** One SKILL.md per archive. Read in memory, so ZIP symlink bits can never create filesystem links. */
    static JSONObject previewImport(InputStream stream, String filename) throws Exception {
        byte[] raw = boundedRead(stream, MAX_PACKAGE);
        if (!(raw.length >= 4 && raw[0] == 'P' && raw[1] == 'K')) return fromMarkdown(decodeText(raw), new JSONObject());
        Map<String, byte[]> extracted = new LinkedHashMap<>(); String entrypoint = null; long total = 0; int count = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++count > MAX_FILES + 20) throw new IOException("Skill ZIP 条目过多");
                String path = entry.getName(); if (entry.isDirectory()) { checkPath(path.endsWith("/") ? path.substring(0, path.length()-1) : path); continue; }
                checkPath(path);
                byte[] bytes = boundedRead(zip, MAX_PACKAGE - total); total += bytes.length;
                if (extracted.put(path, bytes) != null) throw new IOException("ZIP 有重复路径");
                if (path.equals("SKILL.md") || path.endsWith("/SKILL.md")) {
                    if (entrypoint != null) throw new IOException("一次导入一个经验包，ZIP 中只能有一个 SKILL.md");
                    entrypoint = path;
                }
            }
        }
        if (entrypoint == null) throw new IOException("ZIP 缺少 SKILL.md");
        String base = entrypoint.substring(0, entrypoint.length()-"SKILL.md".length());
        JSONObject files = new JSONObject();
        for (Map.Entry<String, byte[]> entry : extracted.entrySet()) {
            if (entry.getKey().equals(entrypoint)) continue;
            if (!entry.getKey().startsWith(base)) throw new IOException("ZIP 文件不在同一经验包目录");
            String relative = entry.getKey().substring(base.length()); checkPath(relative);
            files.put(relative, Base64.getEncoder().encodeToString(entry.getValue()));
        }
        JSONObject result = fromMarkdown(decodeText(extracted.get(entrypoint)), files);
        if (!base.isEmpty()) {
            String[] segments = base.substring(0, base.length()-1).split("/");
            if (!segments[segments.length-1].equals(result.getString("name"))) throw new IOException("SKILL.md 的 name 须与经验包目录名一致");
        }
        validate(result); return result;
    }
    static JSONObject create(String name, String description, String body, JSONObject supportingText) throws Exception {
        checkName(name);
        if (body == null || body.isBlank()) throw new IllegalArgumentException("经验步骤不能为空");
        JSONObject files = new JSONObject();
        if (supportingText != null) for (String path : sortedKeys(supportingText)) {
            checkPath(path); if ("SKILL.md".equals(path)) throw new IllegalArgumentException("附属文件不能覆盖 SKILL.md");
            String content = supportingText.getString(path);
            if (content.getBytes(StandardCharsets.UTF_8).length > MAX_MARKDOWN) throw new IllegalArgumentException("模型附属文本文件最多 64 KB");
            files.put(path, Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        }
        return fromMarkdown("---\nname: " + JSONObject.quote(name) + "\ndescription: " + JSONObject.quote(description)
                + "\n---\n\n" + body.trim() + "\n", files);
    }
    static JSONObject fromMarkdown(String markdown, JSONObject files) throws Exception {
        String text = markdown.replace("\r\n", "\n"); if (text.startsWith("\uFEFF")) text = text.substring(1);
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX_MARKDOWN || !text.startsWith("---\n")) throw new IOException("SKILL.md 须有 YAML frontmatter，最多 64 KB");
        int end = text.indexOf("\n---\n", 4); if (end < 0) throw new IOException("SKILL.md frontmatter 未闭合");
        String[] lines = text.substring(4, end).split("\n"); Map<String, String> required = new HashMap<>();
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith(" ") || lines[i].startsWith("\t")) continue;
            int colon = lines[i].indexOf(':'); if (colon < 0) continue;
            String key = lines[i].substring(0, colon).trim(); if (!List.of("name", "description").contains(key)) continue;
            if (required.containsKey(key)) throw new IOException("frontmatter 重复字段：" + key);
            String value = lines[i].substring(colon+1).trim();
            if (List.of("|", ">", "|-", ">-", "|+", ">+").contains(value)) {
                boolean folded = value.startsWith(">"); StringBuilder block = new StringBuilder();
                while (i+1 < lines.length && (lines[i+1].startsWith(" ") || lines[i+1].isBlank())) {
                    String next = lines[++i].trim(); if (block.length() > 0) block.append(folded ? ' ' : '\n'); block.append(next);
                }
                value = block.toString();
            } else if (value.startsWith("\"")) {
                try { value = new JSONArray("[" + value + "]").getString(0); } catch (Exception e) { throw new IOException("双引号字段须为有效字符串", e); }
            } else if (value.startsWith("'") && value.endsWith("'")) value = value.substring(1, value.length()-1).replace("''", "'");
            else { int comment = value.indexOf(" #"); if (comment >= 0) value = value.substring(0, comment).trim(); }
            required.put(key, value.trim());
        }
        JSONObject result = new JSONObject().put("name", required.getOrDefault("name", ""))
                .put("description", required.getOrDefault("description", "")).put("markdown", text)
                .put("files", new JSONObject(files.toString())); validate(result); return result;
    }
    static void checkName(String name) {
        if (name == null || name.length() > 64 || !name.matches("[a-z0-9]+(-[a-z0-9]+)*"))
            throw new IllegalArgumentException("Skill 名称须为 1—64 个小写字母 / 数字 / 单连字符");
    }
    static void checkPath(String path) throws IOException {
        if (path == null || path.isEmpty() || path.length() > 240 || path.startsWith("/") || path.contains("\\") || path.contains(":")) throw new IOException("Skill 文件路径无效");
        for (String part : path.split("/", -1)) if (part.isEmpty() || part.equals(".") || part.equals("..") || part.chars().anyMatch(c -> c < 32)) throw new IOException("Skill 路径不能穿越目录");
    }
    private static void validate(JSONObject item) throws Exception {
        checkName(item.getString("name")); String desc = item.getString("description");
        if (desc.isBlank() || desc.length() > 1024) throw new IOException("Skill description 须为 1—1024 字");
        if (item.getString("markdown").getBytes(StandardCharsets.UTF_8).length > MAX_MARKDOWN) throw new IOException("SKILL.md 过大");
        JSONObject files = item.getJSONObject("files"); if (files.length() > MAX_FILES) throw new IOException("附属文件过多");
        long total = item.getString("markdown").getBytes(StandardCharsets.UTF_8).length;
        for (String path : sortedKeys(files)) { checkPath(path); if ("SKILL.md".equals(path)) throw new IOException("附属文件覆盖入口"); total += Base64.getDecoder().decode(files.getString(path)).length; }
        if (total > MAX_PACKAGE) throw new IOException("经验包解压后最多 8 MB");
    }
    private void save() throws Exception {
        JSONObject value = snapshot(); if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_STORE) throw new IOException("Skills 本地存储超过 16 MB"); disk.writeReplacingRecovery(value);
    }
    private static JSONObject metadata(JSONObject item) throws Exception {
        JSONObject result = new JSONObject(item.toString()); result.remove("markdown"); result.remove("files");
        result.put("files", new JSONArray(sortedKeys(item.getJSONObject("files")))); return result;
    }
    static List<String> sortedKeys(JSONObject value) { List<String> result = new ArrayList<>(); Iterator<String> keys=value.keys();while(keys.hasNext())result.add(keys.next());Collections.sort(result);return result; }
    private static byte[] boundedRead(InputStream stream, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int size;
        while ((size = stream.read(buffer)) != -1) { if (out.size() + (long)size > limit) throw new IOException("经验包大小超限"); out.write(buffer, 0, size); } return out.toByteArray();
    }
    private static String decodeText(byte[] raw) throws IOException {
        try { return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString(); }
        catch (CharacterCodingException e) { throw new IOException("文件不是 UTF-8 文本；二进制附属文件请导出查看", e); }
    }
    private static void put(ZipOutputStream zip, String path, byte[] bytes) throws IOException { zip.putNextEntry(new ZipEntry(path)); zip.write(bytes); zip.closeEntry(); }

    /** Sync only the files listed in our own manifest. Never recursively delete a user directory. */
    synchronized JSONArray syncNative(File root, boolean enabled) throws Exception {
        File base = root.getAbsoluteFile(); if (Files.isSymbolicLink(base.toPath())) throw new IOException("Skills 原生目录不能是符号链接");
        Files.createDirectories(base.toPath()); JsonDiskFile manifest = new JsonDiskFile(new File(base, ".phone-managed.json"));
        JSONObject old = manifest.read(); JSONObject prior = old == null ? new JSONObject() : old.getJSONObject("files");
        JSONObject next = new JSONObject(); JSONArray names = new JSONArray();
        JSONObject journal = new JSONObject(prior.toString());
        if (enabled) for (JSONObject item : items) if (item.optBoolean("enabled", true)) {
            String name = item.getString("name");
            if (!prior.has(name) && new File(base, name).exists()) throw new IOException("原生目录已有非本应用管理的同名 Skill：" + name);
            Set<String> paths = new LinkedHashSet<>();
            if (prior.has(name)) { JSONArray previous=prior.getJSONArray(name);for(int i=0;i<previous.length();i++)paths.add(previous.getString(i)); }
            paths.add("SKILL.md");paths.addAll(sortedKeys(item.getJSONObject("files")));journal.put(name,new JSONArray(paths));
        }
        // Record ownership before writing: a process crash cannot strand an unmanageable new folder.
        manifest.write(new JSONObject().put("version",1).put("files",journal));
        prior=journal;
        if (enabled) for (JSONObject item : items) if (item.optBoolean("enabled", true)) {
            String name = item.getString("name"); checkName(name); JSONObject files = item.getJSONObject("files");
            List<String> paths = new ArrayList<>(); paths.add("SKILL.md"); paths.addAll(sortedKeys(files)); names.put(name); next.put(name, new JSONArray(paths));
            for (String path : paths) {
                File target = nativePath(base, name, path); Files.createDirectories(target.getParentFile().toPath());
                byte[] bytes = "SKILL.md".equals(path) ? item.getString("markdown").getBytes(StandardCharsets.UTF_8) : Base64.getDecoder().decode(files.getString(path));
                if (target.isFile() && target.length()==bytes.length && Arrays.equals(Files.readAllBytes(target.toPath()),bytes)) continue;
                File pending = new File(target + ".phone-next");
                if (Files.isSymbolicLink(pending.toPath())) throw new IOException("Skills 临时路径不能是符号链接");
                try (FileOutputStream out = new FileOutputStream(pending)) { out.write(bytes); out.getFD().sync(); }
                Files.move(pending.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        for (String name : sortedKeys(prior)) {
            checkName(name); JSONArray paths = prior.getJSONArray(name); Set<String> kept = new HashSet<>();
            if (next.has(name)) { JSONArray keep = next.getJSONArray(name); for (int i=0;i<keep.length();i++) kept.add(keep.getString(i)); }
            for (int i = 0; i < paths.length(); i++) if (!kept.contains(paths.getString(i))) {
                File stale = nativePath(base, name, paths.getString(i)); Files.deleteIfExists(stale.toPath());
                for (File parent = stale.getParentFile(); parent != null && !parent.equals(base); parent = parent.getParentFile()) {
                    String[] children = parent.list(); if (children == null || children.length != 0) break; Files.deleteIfExists(parent.toPath());
                }
            }
        }
        manifest.write(new JSONObject().put("version", 1).put("files", next)); return names;
    }
    private static File nativePath(File root, String name, String relative) throws IOException {
        checkName(name); checkPath(relative); File target = new File(new File(root, name), relative);
        for (File current = target; current != null && !current.equals(root); current = current.getParentFile())
            if (Files.isSymbolicLink(current.toPath())) throw new IOException("Skills 原生路径不能包含符号链接");
        if (!target.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator)) throw new IOException("Skills 路径越界"); return target;
    }
}
