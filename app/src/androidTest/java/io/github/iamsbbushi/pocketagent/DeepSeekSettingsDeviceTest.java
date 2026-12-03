package io.github.iamsbbushi.pocketagent;

import android.app.AlertDialog;
import android.content.Context;
import android.os.SystemClock;
import android.text.method.PasswordTransformationMethod;
import android.widget.CheckBox;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

/** Inspects a fake credential in an isolated preferences file only. */
@RunWith(AndroidJUnit4.class)
public final class DeepSeekSettingsDeviceTest {
    @Test public void savedKeyCanBeShownAndHidden() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String name="deepseek_ui_fixture_"+UUID.randomUUID(),alias="test.deepseek."+UUID.randomUUID();
        String fixture="fixture-ui-key-"+UUID.randomUUID();
        DeepSeekCredentialStore store=new DeepSeekCredentialStore(context,name,alias);store.save(fixture);
        AtomicReference<AlertDialog> dialog=new AtomicReference<>();
        try(ActivityScenario<MainActivity> scenario=ActivityReady.launch()) {
            scenario.onActivity(activity->dialog.set(DeepSeekSettings.show(activity,store)));
            AtomicBoolean loaded=new AtomicBoolean();long until=SystemClock.uptimeMillis()+6000;
            do {
                scenario.onActivity(activity->{
                    EditText input=dialog.get().getWindow().getDecorView().findViewWithTag("deepseek-api-key");
                    loaded.set(input!=null&&input.isEnabled()&&fixture.contentEquals(input.getText()));
                });
                if(!loaded.get())Thread.sleep(50);
            }while(!loaded.get()&&SystemClock.uptimeMillis()<until);
            assertTrue("Fixture did not load",loaded.get());
            scenario.onActivity(activity->{
                EditText input=dialog.get().getWindow().getDecorView().findViewWithTag("deepseek-api-key");
                CheckBox reveal=dialog.get().getWindow().getDecorView().findViewWithTag("deepseek-reveal-key");
                assertTrue(reveal.isChecked());assertNull(input.getTransformationMethod());
                reveal.performClick();assertFalse(reveal.isChecked());assertTrue(input.getTransformationMethod() instanceof PasswordTransformationMethod);
                reveal.performClick();assertTrue(reveal.isChecked());assertNull(input.getTransformationMethod());
                assertEquals(fixture,input.getText().toString());dialog.get().dismiss();
            });
        } finally {store.clear();context.deleteSharedPreferences(name);}
    }
}
