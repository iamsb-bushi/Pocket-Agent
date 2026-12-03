package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;

/** A persisted local file reference; no content URI or temporary grant is needed after import. */
final class ChatAttachment {
    final String id, name, path, mime, sha256;
    final long size;

    ChatAttachment(String id, String name, String path, String mime, long size, String sha256) {
        if (id == null || !id.matches("[a-zA-Z0-9-]{1,80}") || name == null || name.isBlank()
                || path == null || !path.startsWith("uploads/") || path.contains("..") || path.contains("\\")
                || size < 0 || size > AttachmentStore.MAX_FILE || sha256 == null || !sha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("附件元数据无效");
        this.id = id; this.name = name; this.path = path;
        this.mime = mime == null || mime.isBlank() ? "application/octet-stream" : mime;
        this.size = size; this.sha256 = sha256;
    }

    JSONObject toJson() throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("path", path)
                .put("mime", mime).put("size", size).put("sha256", sha256);
    }

    static ChatAttachment from(JSONObject value) throws Exception {
        return new ChatAttachment(value.getString("id"), value.getString("name"), value.getString("path"),
                value.optString("mime"), value.getLong("size"), value.getString("sha256"));
    }
}
