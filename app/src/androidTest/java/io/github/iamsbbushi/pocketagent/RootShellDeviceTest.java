package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.UUID;
import static org.junit.Assert.*;

/** Explicit device acceptance: only id / wm size, no settings changes or UI actions. */
@RunWith(AndroidJUnit4.class)
public final class RootShellDeviceTest {
    @Test public void rootBackendRunsOnlyReadOnlyProbeAndPreservesRotation() throws Exception {
        Context base=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String testPrefs="root_test_"+UUID.randomUUID();
        Context isolated=new ContextWrapper(base){
            @Override public Context getApplicationContext(){return this;}
            @Override public SharedPreferences getSharedPreferences(String name,int mode){
                return "opencode_free_settings".equals(name) ? base.getSharedPreferences(testPrefs,mode) : base.getSharedPreferences(name,mode);
            }
        };
        int auto=Settings.System.getInt(base.getContentResolver(),Settings.System.ACCELEROMETER_ROTATION,-1);
        int rotation=Settings.System.getInt(base.getContentResolver(),Settings.System.USER_ROTATION,-1);
        try {
            new Prefs(isolated).setPhoneBackend("root");
            JSONObject probe=new RootShell().probe();
            assertTrue("su did not return UID 0: "+probe,probe.optBoolean("ok"));
            assertEquals(0,probe.getInt("uid"));
            try(PhoneController controller=new PhoneController(isolated)){
                JSONObject caps=controller.execute("capabilities",new JSONObject());
                assertTrue(caps.getBoolean("root_selected"));assertTrue(caps.getBoolean("root_verified"));
                JSONObject result=controller.execute("shell",new JSONObject().put("command","id -u; wm size").put("timeout_ms",10000));
                assertTrue("Root command failed: "+result,result.getBoolean("ok"));
                assertEquals("root",result.getString("backend"));assertEquals(0,result.getInt("uid"));
                assertTrue(result.getString("output").startsWith("0\n"));
                assertTrue(result.getString("output").contains("size"));
            }
            assertEquals(auto,Settings.System.getInt(base.getContentResolver(),Settings.System.ACCELEROMETER_ROTATION,-1));
            assertEquals(rotation,Settings.System.getInt(base.getContentResolver(),Settings.System.USER_ROTATION,-1));
            Bundle status=new Bundle();status.putString("stream","ROOT_BACKEND_UID0_READONLY_PASS rotation_unchanged=true\n");
            InstrumentationRegistry.getInstrumentation().sendStatus(2,status);
        } finally { RootShell.forgetAuthorization();base.deleteSharedPreferences(testPrefs); }
    }
}
