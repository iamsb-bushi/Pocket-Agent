package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

/** One targeted launch, zero model tasks, no injected unlock and no rotation setting writes. */
@RunWith(AndroidJUnit4.class)
public final class PhoneLaunchRotationDeviceTest {
    @Test public void openAppPreservesExistingRotationLock() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertFalse("Do not interrupt a user task", PhoneAgentService.isRunning());
        assertTrue("Needs the user's already-authorized Shizuku", ShizukuShell.authorized());
        int beforeAuto = Settings.System.getInt(context.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, -1);
        int beforeRotation = Settings.System.getInt(context.getContentResolver(), Settings.System.USER_ROTATION, -1);
        assertEquals("Keep the existing user lock; do not silently alter test setup", 0, beforeAuto);
        long start = SystemClock.elapsedRealtime(); JSONObject launch;
        try (PhoneController controller = new PhoneController(context)) {
            launch = controller.execute("open_app", new JSONObject().put("package_or_name", "com.miui.calculator"));
            assertTrue(launch.toString(), launch.getBoolean("ok"));
            assertTrue(launch.getBoolean("launched"));
            assertEquals("com.miui.calculator", launch.getString("package"));
            assertEquals(beforeAuto, Settings.System.getInt(context.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, -1));
            assertEquals(beforeRotation, Settings.System.getInt(context.getContentResolver(), Settings.System.USER_ROTATION, -1));
        }
        JSONObject rotation = ShizukuShell.get(context).execute("wm user-rotation", 5000, 4096);
        assertEquals("lock " + beforeRotation, rotation.getString("output").trim());
        JSONObject foreground = ShizukuShell.get(context).execute(
                "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity' | head -5", 5000, 4096);
        assertTrue("Command success alone is not UI launch verification", foreground.getString("output").contains("com.miui.calculator"));
        JSONObject report = new JSONObject().put("verified", true).put("agent_tasks", 0).put("phone_tool_actions", 1)
                .put("before_auto", beforeAuto).put("after_auto", Settings.System.getInt(context.getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, -1))
                .put("before_user_rotation", beforeRotation).put("after_user_rotation", Settings.System.getInt(context.getContentResolver(), Settings.System.USER_ROTATION, -1))
                .put("effective_rotation", rotation.getString("output").trim()).put("foreground_verified", true)
                .put("command_ms", launch.getLong("duration_ms")).put("wall_ms", SystemClock.elapsedRealtime() - start)
                .put("test_settings_writes", 0).put("launch_output", launch.getString("output"));
        File output = new File(context.getFilesDir(), "rotation-launch-regression.json");
        try (FileOutputStream stream = new FileOutputStream(output)) { stream.write(report.toString(2).getBytes(StandardCharsets.UTF_8)); }
    }
}
