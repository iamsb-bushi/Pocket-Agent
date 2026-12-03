package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.ContextWrapper;
import android.database.sqlite.SQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.util.UUID;
import static org.junit.Assert.*;

/** Synthetic private database only: never reads or changes the user's actual sessions. */
@RunWith(AndroidJUnit4.class)
public class NativeContextStoreDeviceTest {
    @Test public void latestUsageStopsAtCompactionAndHonorsRevertBoundary() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File root = new File(target.getCacheDir(), "context-fixture-" + UUID.randomUUID());
        assertTrue(root.mkdirs());
        Context context = new ContextWrapper(target) { @Override public File getFilesDir() { return root; } };
        File file = NativeContextStore.database(context);
        assertTrue(file.getParentFile().mkdirs());
        String session = "ses_1234567890abcdef", msg = "msg_1234567890abcdef", compact = "msg_abcdef1234567890";
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null)) {
            db.execSQL("CREATE TABLE session_v2 (id TEXT PRIMARY KEY, model TEXT, revert TEXT)");
            db.execSQL("CREATE TABLE session_message (id TEXT PRIMARY KEY, session_id TEXT, type TEXT, seq INTEGER, data TEXT)");
            db.execSQL("INSERT INTO session_v2 VALUES (?,?,NULL)", new Object[]{session, "{\"id\":\"fixture\",\"providerID\":\"opencode\"}"});
            String usage = "{\"model\":{\"id\":\"fixture\"},\"tokens\":{\"input\":10,\"output\":2,\"reasoning\":1,\"cache\":{\"read\":20,\"write\":3}}}";
            db.execSQL("INSERT INTO session_message VALUES (?,?,?,?,?)", new Object[]{msg, session, "assistant", 1, usage});
            NativeContextStore.Snapshot first = NativeContextStore.read(context, session, "fixture");
            assertEquals("fixture", first.nativeModel()); assertNotNull(first.usage()); assertEquals(36, first.usage().used);
            db.execSQL("INSERT INTO session_message VALUES (?,?,?,?,?)", new Object[]{compact, session, "compaction", 2, "{\"status\":\"completed\"}"});
            NativeContextStore.Snapshot after = NativeContextStore.read(context, session, "fixture");
            assertTrue(after.compacted()); assertNull(after.usage());
            assertEquals("completed", NativeContextStore.compactionResult(context, session, compact).getString("status"));
            String latest = "msg_0123456789abcdef";
            db.execSQL("INSERT INTO session_message VALUES (?,?,?,?,?)", new Object[]{latest, session, "assistant", 3, usage});
            assertNotNull(NativeContextStore.read(context, session, "fixture").usage());
            db.execSQL("UPDATE session_v2 SET revert=? WHERE id=?", new Object[]{new JSONObject().put("messageID", latest).toString(), session});
            NativeContextStore.Snapshot reverted = NativeContextStore.read(context, session, "fixture");
            assertTrue(reverted.reverted()); assertTrue(reverted.compacted()); assertNull(reverted.usage());
        }
    }
}
