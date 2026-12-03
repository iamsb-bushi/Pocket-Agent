package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Stores a DeepSeek API key as plaintext in app-private preferences, as chosen by the user.
 * Older encrypted records are migrated on load. This class never logs credential material.
 *
 * <p>The public constructor uses the one production preference file and Keystore alias. The
 * package-private constructor is only for isolated tests that supply their own file and alias.
 * Requires Android API 26 or newer.
 */
public final class DeepSeekCredentialStore {
    private static final String PRODUCTION_PREFERENCES = "deepseek_credentials";
    private static final String PRODUCTION_KEY_ALIAS = "io.github.iamsbbushi.pocketagent.deepseek.api-key.v1";
    private static final String PREFERENCE_CIPHERTEXT = "api_key_ciphertext_v1";
    private static final String PREFERENCE_PLAINTEXT = "api_key_plaintext_v2";
    private static final String VALUE_PREFIX = "v1:";
    private static final String KEYSTORE_PROVIDER = "AndroidKeyStore";
    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_NONCE_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final byte[] ASSOCIATED_DATA =
            "io.github.iamsbbushi.pocketagent:deepseek-api-key:v1".getBytes(StandardCharsets.UTF_8);
    private static final Object KEYSTORE_LOCK = new Object();

    private final Context appContext;
    private final String preferencesName;
    private final String keyAlias;

    /** Creates the production credential store using its fixed private preferences and alias. */
    public DeepSeekCredentialStore(Context context) {
        this(context, PRODUCTION_PREFERENCES, PRODUCTION_KEY_ALIAS);
    }

    /** Test-only injection point. Tests must pass unique preference and Keystore names. */
    DeepSeekCredentialStore(Context context, String preferencesName, String keyAlias) {
        Objects.requireNonNull(context, "context");
        if (preferencesName == null || preferencesName.trim().isEmpty()) {
            throw new IllegalArgumentException("preferencesName must not be empty");
        }
        if (keyAlias == null || keyAlias.trim().isEmpty()) {
            throw new IllegalArgumentException("keyAlias must not be empty");
        }
        Context applicationContext = context.getApplicationContext();
        this.appContext = applicationContext != null ? applicationContext : context;
        this.preferencesName = preferencesName;
        this.keyAlias = keyAlias;
    }

    /**
     * Returns whether a plaintext or legacy encrypted credential record exists.
     *
     * @throws CredentialStoreException if the private preferences cannot be read reliably
     */
    public boolean hasKey() throws CredentialStoreException {
        return readValue(PREFERENCE_PLAINTEXT) != null || readValue(PREFERENCE_CIPHERTEXT) != null;
    }

    /**
     * Saves a non-empty API key as plaintext in app-private preferences.
     *
     * @throws IllegalArgumentException if apiKey is null or blank
     * @throws CredentialStoreException if private persistence fails
     */
    public void save(String apiKey) throws CredentialStoreException {
        if (apiKey == null || !apiKey.matches("[\\x21-\\x7e]{1,512}")) {
            throw new IllegalArgumentException("Invalid API Key format");
        }

        synchronized (KEYSTORE_LOCK) {
            try {
                boolean committed = preferences().edit()
                        .putString(PREFERENCE_PLAINTEXT, apiKey)
                        .remove(PREFERENCE_CIPHERTEXT)
                        .commit();
                if (!committed) {
                    throw new CredentialStoreException("Unable to persist credential.");
                }
            } catch (CredentialStoreException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new CredentialStoreException("Unable to persist credential.", e);
            }
        }
    }

    /**
     * Returns the saved API key, migrating an older encrypted record when necessary.
     *
     * @throws CredentialStoreException if the ciphertext is malformed or cannot be decrypted
     */
    public String load() throws CredentialStoreException {
        synchronized (KEYSTORE_LOCK) {
            String plain = readValue(PREFERENCE_PLAINTEXT);
            if (plain != null) return plain;
            String encoded = readValue(PREFERENCE_CIPHERTEXT);
            if (encoded == null) return null;
            String migrated = decrypt(encoded);
            save(migrated);
            return migrated;
        }
    }

    /** Removes both the plaintext credential and any legacy encrypted copy. */
    public void clear() throws CredentialStoreException {
        synchronized (KEYSTORE_LOCK) {
            try {
                boolean committed = preferences().edit().remove(PREFERENCE_PLAINTEXT).remove(PREFERENCE_CIPHERTEXT).commit();
                if (!committed) {
                    throw new CredentialStoreException("Unable to remove encrypted credential.");
                }
                KeyStore keyStore = keyStore();
                if (keyStore.containsAlias(keyAlias)) keyStore.deleteEntry(keyAlias);
            } catch (CredentialStoreException e) {
                throw e;
            } catch (Exception e) {
                throw new CredentialStoreException("Unable to clear credential encryption data.", e);
            }
        }
    }

    private SharedPreferences preferences() {
        return appContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE);
    }

    private String readValue(String name) throws CredentialStoreException {
        try {
            Object value = preferences().getAll().get(name);
            if (value == null) return null;
            if (!(value instanceof String)) {
                throw new CredentialStoreException("Stored credential data has an invalid type.");
            }
            return (String) value;
        } catch (CredentialStoreException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new CredentialStoreException("Unable to read encrypted credential.", e);
        }
    }

    private String decrypt(String encoded) throws CredentialStoreException {
        if (!encoded.startsWith(VALUE_PREFIX)) {
            throw new CredentialStoreException("Stored credential uses an unsupported format.");
        }

        byte[] payload;
        try {
            payload = Base64.decode(encoded.substring(VALUE_PREFIX.length()), Base64.NO_WRAP);
        } catch (IllegalArgumentException e) {
            throw new CredentialStoreException("Stored credential ciphertext is malformed.", e);
        }
        if (payload.length <= GCM_NONCE_BYTES) {
            java.util.Arrays.fill(payload, (byte) 0);
            throw new CredentialStoreException("Stored credential ciphertext is incomplete.");
        }

        byte[] plaintext = null;
        try {
            SecretKey secretKey = getSecretKey();
            if (secretKey == null) {
                throw new CredentialStoreException("Credential encryption key is missing from Android Keystore.");
            }
            byte[] nonce = new byte[GCM_NONCE_BYTES];
            byte[] ciphertext = new byte[payload.length - GCM_NONCE_BYTES];
            System.arraycopy(payload, 0, nonce, 0, nonce.length);
            System.arraycopy(payload, nonce.length, ciphertext, 0, ciphertext.length);

            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_BITS, nonce));
            cipher.updateAAD(ASSOCIATED_DATA);
            plaintext = cipher.doFinal(ciphertext);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (CredentialStoreException e) {
            throw e;
        } catch (Exception e) {
            throw new CredentialStoreException("Unable to decrypt credential with Android Keystore.", e);
        } finally {
            java.util.Arrays.fill(payload, (byte) 0);
            if (plaintext != null) java.util.Arrays.fill(plaintext, (byte) 0);
        }
    }

    private SecretKey getSecretKey() throws CredentialStoreException {
        try {
            KeyStore keyStore = keyStore();
            if (!keyStore.containsAlias(keyAlias)) return null;
            Key existing = keyStore.getKey(keyAlias, null);
            if (existing instanceof SecretKey) return (SecretKey) existing;
            throw new CredentialStoreException("Android Keystore alias is not an AES secret key.");
        } catch (CredentialStoreException e) {
            throw e;
        } catch (Exception e) {
            throw new CredentialStoreException("Unable to access Android Keystore credential key.", e);
        }
    }

    private static KeyStore keyStore() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER);
        keyStore.load(null);
        return keyStore;
    }

    /** Checked, non-secret-bearing failure reported by credential storage operations. */
    public static final class CredentialStoreException extends Exception {
        private static final long serialVersionUID = 1L;

        public CredentialStoreException(String message) {
            super(message);
        }

        public CredentialStoreException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
