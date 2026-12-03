package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import static org.junit.Assert.*;

/** Uses randomized storage names and fake keys, never the user's credential. */
@RunWith(AndroidJUnit4.class)
public final class DeepSeekCredentialStoreInstrumentedTest {
    @Test public void storesDisplaysReplacesAndClearsPlaintextFixture() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String name="deepseek_plain_test_"+UUID.randomUUID(), alias="test.deepseek."+UUID.randomUUID();
        String first="fixture-first-"+UUID.randomUUID(), second="fixture-second-"+UUID.randomUUID();
        DeepSeekCredentialStore store=new DeepSeekCredentialStore(context,name,alias);
        try {
            assertFalse(store.hasKey());assertNull(store.load());
            store.save(first);assertEquals(first,store.load());
            File xml=new File(context.getApplicationInfo().dataDir,"shared_prefs/"+name+".xml");
            assertTrue(new String(Files.readAllBytes(xml.toPath()),StandardCharsets.UTF_8).contains(first));
            store.save(second);assertEquals(second,store.load());
            assertTrue(new String(Files.readAllBytes(xml.toPath()),StandardCharsets.UTF_8).contains(second));
            store.clear();assertFalse(store.hasKey());assertNull(store.load());
        } finally { try { store.clear(); } finally { context.deleteSharedPreferences(name); deleteAlias(alias); } }
    }

    @Test public void migratesLegacyEncryptedRecordWithoutLosingItsValue() throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String name="deepseek_migration_test_"+UUID.randomUUID(),alias="test.deepseek."+UUID.randomUUID();
        String fixture="fixture-legacy-"+UUID.randomUUID();
        DeepSeekCredentialStore store=new DeepSeekCredentialStore(context,name,alias);
        try {
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,generator.generateKey());
            cipher.updateAAD("io.github.iamsbbushi.pocketagent:deepseek-api-key:v1".getBytes(StandardCharsets.UTF_8));
            byte[] encrypted=cipher.doFinal(fixture.getBytes(StandardCharsets.UTF_8));
            byte[] payload=ByteBuffer.allocate(cipher.getIV().length+encrypted.length).put(cipher.getIV()).put(encrypted).array();
            assertTrue(context.getSharedPreferences(name,Context.MODE_PRIVATE).edit()
                    .putString("api_key_ciphertext_v1","v1:"+Base64.encodeToString(payload,Base64.NO_WRAP)).commit());
            assertTrue(store.hasKey());assertEquals(fixture,store.load());assertEquals(fixture,store.load());
            assertEquals(fixture,context.getSharedPreferences(name,Context.MODE_PRIVATE).getString("api_key_plaintext_v2",null));
            assertFalse(context.getSharedPreferences(name,Context.MODE_PRIVATE).contains("api_key_ciphertext_v1"));
            // Preserve the old key for a deliberate rollback of an encrypted backup; it is no longer used for new saves.
            KeyStore keys=KeyStore.getInstance("AndroidKeyStore");keys.load(null);assertTrue(keys.containsAlias(alias));
        } finally { try { store.clear(); } finally { context.deleteSharedPreferences(name); deleteAlias(alias); } }
    }

    private static void deleteAlias(String alias) throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");keys.load(null);if(keys.containsAlias(alias))keys.deleteEntry(alias);
    }
}
