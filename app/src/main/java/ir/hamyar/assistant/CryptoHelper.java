package ir.hamyar.assistant;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES/GCM helpers backed by Android Keystore.
 * Credentials must use encryptStrict(); encrypt() retains legacy best-effort behavior
 * only for the existing local chat store and should not be used for secrets.
 */
public final class CryptoHelper {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "hamyar_api_key_v1";
    private static final String PREFIX = "enc1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static volatile SecretKey cachedKey;

    private CryptoHelper() {
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(PREFIX);
    }

    /**
     * Strict encryption for credentials: never returns plaintext on failure.
     * Callers must handle the exception and must not persist the original secret.
     */
    public static String encryptStrict(String plain) {
        if (plain == null || plain.isEmpty()) {
            return "";
        }
        if (isEncrypted(plain)) {
            return plain;
        }
        try {
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] ct = cipher.doFinal(plain.getBytes("UTF-8"));
            return PREFIX + Base64.encodeToString(iv, Base64.NO_WRAP)
                    + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException("Android Keystore encryption failed", e);
        }
    }

    /**
     * Best-effort encryption retained for legacy local chat data. Credentials must use
     * encryptStrict() and must never rely on this fallback behavior.
     */
    public static String encrypt(String plain) {
        try {
            return encryptStrict(plain);
        } catch (Throwable t) {
            return plain == null ? "" : plain;
        }
    }

    public static String decrypt(String stored) {
        if (stored == null || stored.isEmpty() || !isEncrypted(stored)) {
            return stored == null ? "" : stored;
        }
        try {
            String body = stored.substring(PREFIX.length());
            int sep = body.indexOf(':');
            if (sep <= 0) {
                return "";
            }
            byte[] iv = Base64.decode(body.substring(0, sep), Base64.NO_WRAP);
            byte[] ct = Base64.decode(body.substring(sep + 1), Base64.NO_WRAP);
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] pt = cipher.doFinal(ct);
            return new String(pt, "UTF-8");
        } catch (Throwable t) {
            // Never surface ciphertext as if it were the original private text.
            return "";
        }
    }

    private static SecretKey getOrCreateKey() throws Exception {
        SecretKey cached = cachedKey;
        if (cached != null) {
            return cached;
        }
        synchronized (CryptoHelper.class) {
            if (cachedKey != null) {
                return cachedKey;
            }
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            SecretKey key = null;
            if (ks.containsAlias(KEY_ALIAS)) {
                KeyStore.Entry entry = ks.getEntry(KEY_ALIAS, null);
                if (entry instanceof KeyStore.SecretKeyEntry) {
                    key = ((KeyStore.SecretKeyEntry) entry).getSecretKey();
                }
            }
            if (key == null) {
                KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
                KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build();
                kg.init(spec);
                key = kg.generateKey();
            }
            cachedKey = key;
            return key;
        }
    }
}
