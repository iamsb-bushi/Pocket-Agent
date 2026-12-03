package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;

/** Read-only projection of the pinned V2 database; never changes native history. */
final class NativeContextStore {
    record Snapshot(ContextUsage usage, String nativeModel, boolean reverted, boolean compacted,
                    boolean knownSession, long window) {}

    static Snapshot read(Context context, String session, String selectedModel) throws Exception {
        long window = window(context, selectedModel);
        if (session == null || session.isBlank()) return new Snapshot(null, "", false, false, false, window);
        validateSession(session);
        File dbFile = database(context);
        if (!dbFile.isFile()) return new Snapshot(null, "", false, false, false, window);
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
            String model = "", boundary = null; boolean reverted = false;
            try (Cursor row = db.rawQuery("SELECT model,revert FROM session_v2 WHERE id=?", new String[]{session})) {
                if (!row.moveToFirst()) return new Snapshot(null, "", false, false, false, window);
                if (!row.isNull(0)) model = modelId(new JSONObject(row.getString(0)));
                if (!row.isNull(1) && !row.getString(1).isBlank() && !"null".equals(row.getString(1))) {
                    reverted = true;
                    boundary = new JSONObject(row.getString(1)).optString("messageID", "");
                    if (boundary.isBlank()) return new Snapshot(null, model, true, false, true, window);
                }
            }
            long end = Long.MAX_VALUE;
            if (boundary != null) {
                try (Cursor row = db.rawQuery("SELECT seq FROM session_message WHERE session_id=? AND id=?",
                        new String[]{session, boundary})) {
                    if (!row.moveToFirst()) return new Snapshot(null, model, true, false, true, window);
                    end = row.getLong(0);
                }
            }
            try (Cursor rows = db.rawQuery("SELECT type,data FROM session_message WHERE session_id=? AND seq<? "
                    + "AND type IN ('assistant','compaction') ORDER BY seq DESC LIMIT 256",
                    new String[]{session, Long.toString(end)})) {
                while (rows.moveToNext()) {
                    JSONObject data = new JSONObject(rows.getString(1));
                    if ("compaction".equals(rows.getString(0))) {
                        // OpenCode's UI deliberately has no usage after compaction until another step reports it.
                        if ("completed".equals(data.optString("status")))
                            return new Snapshot(null, model, reverted, true, true, window);
                    } else {
                        ContextUsage usage = ContextUsage.fromAssistant(data, window, false);
                        if (usage != null) return new Snapshot(usage, model, reverted, false, true, window);
                    }
                }
            }
            return new Snapshot(null, model, reverted, false, true, window);
        }
    }

    static JSONObject compactionResult(Context context, String session, String messageId) throws Exception {
        validateSession(session);
        if (messageId == null || !messageId.matches("msg_[A-Za-z0-9]{8,80}")) throw new IOException("压缩任务标识无效");
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(database(context).getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
             Cursor row = db.rawQuery("SELECT data FROM session_message WHERE session_id=? AND id=? AND type='compaction'",
                     new String[]{session, messageId})) {
            return row.moveToFirst() ? new JSONObject(row.getString(0)) : null;
        }
    }

    static File database(Context context) {
        return new File(context.getFilesDir(), "embedded-opencode/home/.local/share/opencode/opencode-phone-v2.db");
    }

    static String modelId(JSONObject model) {
        String id = model.optString("id", ""), provider = model.optString("providerID", "");
        if (id.isBlank() || provider.isBlank()) return "";
        return "opencode".equals(provider) ? id : provider + "/" + id;
    }

    static long window(Context context, String selectedModel) {
        return DeepSeekProvider.isDeepSeek(selectedModel) ? DeepSeekProvider.CONTEXT_WINDOW : 0;
    }

    static void validateSession(String session) throws IOException {
        if (session == null || !session.matches("ses_[A-Za-z0-9]{8,80}")) throw new IOException("原生会话标识无效");
    }
}
