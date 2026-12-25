package ir.hamyar.assistant;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Creates portable, password-protected backups of routines, macros, memories,
 * notes and selected non-security preferences. API keys, access tokens, PINs,
 * conversations and settings that weaken action confirmations are never exported.
 */
public final class BackupHelper {

    private static final String FORMAT = "hamyar-encrypted-backup";
    private static final int BACKUP_VERSION = 2;
    private static final String KDF = "PBKDF2-HMAC-SHA256-UTF8";
    private static final String LEGACY_KDF = "PBKDF2WithHmacSHA1";
    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int KDF_ITERATIONS = 160000;
    private static final int MIN_KDF_ITERATIONS = 100000;
    private static final int MAX_KDF_ITERATIONS = 500000;
    private static final int SALT_BYTES = 16;
    private static final int IV_BYTES = 12;
    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final int MAX_BACKUP_BYTES = 6 * 1024 * 1024;
    public static final int MAX_BACKUP_CHARS = 8 * 1024 * 1024;

    private BackupHelper() {
    }

    private static String exportJson(Context context) throws Exception {
        ChatStore cs = new ChatStore(context);
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("exported_at", System.currentTimeMillis());

            JSONArray routines = new JSONArray();
            for (ChatStore.Routine r : cs.listRoutines()) {
                routines.put(new JSONObject()
                        .put("name", r.name)
                        .put("trigger_type", r.triggerType)
                        .put("trigger_value", r.triggerValue)
                        .put("prompt", r.prompt)
                        .put("enabled", r.enabled));
            }
            root.put("routines", routines);

            JSONArray macros = new JSONArray();
            for (ChatStore.Macro m : cs.listMacros(200)) {
                macros.put(new JSONObject()
                        .put("name", m.name)
                        .put("steps", m.steps == null ? "" : m.steps)
                        .put("steps_json", m.stepsJson == null ? "" : m.stepsJson));
            }
            root.put("macros", macros);

            JSONArray memories = new JSONArray();
            for (ChatStore.Memory m : cs.listMemories(200)) {
                memories.put(new JSONObject()
                        .put("content", m.content)
                        .put("category", m.category));
            }
            root.put("memories", memories);

            JSONArray notes = new JSONArray();
            for (ChatStore.Note n : cs.listNotes(200)) {
                notes.put(new JSONObject().put("text", n.text));
            }
            root.put("notes", notes);

            AppPrefs p = AppPrefs.get(context);
            JSONObject prefs = new JSONObject();
            prefs.put("response_style", p.getResponseStyle());
            prefs.put("driving_mode", p.isDrivingMode());
            prefs.put("guest_mode", p.isGuestMode());
            prefs.put("translation_mode", p.isTranslationMode());
            prefs.put("proactive_alerts", p.isProactiveAlerts());
            prefs.put("big_font", p.isBigFont());
            prefs.put("web_search", p.isWebSearchEnabled());
            prefs.put("tts_enabled", p.isTtsEnabled());
            prefs.put("continuous", p.isContinuous());
            prefs.put("token_budget", p.getTokenBudget());
            prefs.put("morning_enabled", p.isMorningEnabled());
            prefs.put("morning_hour", p.getMorningHour());
            prefs.put("morning_minute", p.getMorningMinute());
            prefs.put("morning_city", p.getMorningCity());
            // Never export API credentials, Home Assistant tokens, PINs, wake identity,
            // call/SMS confirmation settings or autonomous execution controls.
            root.put("prefs", prefs);
            String json = root.toString(2);
            if (json.getBytes("UTF-8").length > MAX_BACKUP_BYTES) {
                throw new IllegalStateException("Backup data exceeds the supported size");
            }
            return json;
        } finally {
            cs.close();
        }
    }

    /** Encrypts a portable backup with a passphrase that can be used on another device. */
    public static String exportEncrypted(Context context, String password) throws Exception {
        requirePassword(password);
        byte[] plain = exportJson(context).getBytes("UTF-8");
        byte[] salt = new byte[SALT_BYTES];
        byte[] iv = new byte[IV_BYTES];
        new SecureRandom().nextBytes(salt);
        new SecureRandom().nextBytes(iv);

        byte[] encrypted = null;
        try {
            SecretKeySpec key = deriveKey(password, salt, KDF_ITERATIONS, KDF);
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad(KDF, KDF_ITERATIONS));
            encrypted = cipher.doFinal(plain);

            JSONObject envelope = new JSONObject();
            envelope.put("format", FORMAT);
            envelope.put("version", BACKUP_VERSION);
            envelope.put("kdf", KDF);
            envelope.put("iterations", KDF_ITERATIONS);
            envelope.put("cipher", CIPHER);
            envelope.put("salt", Base64.encodeToString(salt, Base64.NO_WRAP));
            envelope.put("iv", Base64.encodeToString(iv, Base64.NO_WRAP));
            envelope.put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP));
            String output = envelope.toString(2);
            if (output.length() > MAX_BACKUP_CHARS) {
                throw new IllegalStateException("Encrypted backup exceeds the supported size");
            }
            return output;
        } finally {
            Arrays.fill(plain, (byte) 0);
            Arrays.fill(salt, (byte) 0);
            Arrays.fill(iv, (byte) 0);
            if (encrypted != null) {
                Arrays.fill(encrypted, (byte) 0);
            }
        }
    }

    public static boolean isEncryptedBackup(String backup) {
        if (backup == null || backup.length() > MAX_BACKUP_CHARS) {
            return false;
        }
        try {
            return FORMAT.equals(new JSONObject(backup).optString("format", ""));
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Imports new encrypted backups and legacy v1 plaintext backups.
     * Legacy support is retained so users do not lose previously exported files.
     */
    public static boolean importBackup(Context context, String backup, String password) throws Exception {
        if (backup == null || backup.trim().isEmpty() || backup.length() > MAX_BACKUP_CHARS) {
            return false;
        }
        JSONObject root = new JSONObject(backup);
        if (FORMAT.equals(root.optString("format", ""))) {
            String plain = decryptEnvelope(root, password);
            try {
                return importJson(context, plain);
            } finally {
                // Java Strings cannot be wiped; avoid retaining the decrypted copy in fields.
                plain = "";
            }
        }
        return importJson(context, backup);
    }

    private static String decryptEnvelope(JSONObject envelope, String password) throws Exception {
        requirePassword(password);
        String kdf = envelope.optString("kdf", "");
        if (envelope.optInt("version", -1) != BACKUP_VERSION
                || (!KDF.equals(kdf) && !LEGACY_KDF.equals(kdf))
                || !CIPHER.equals(envelope.optString("cipher", ""))) {
            throw new IllegalArgumentException("Unsupported encrypted backup format");
        }
        int iterations = envelope.optInt("iterations", -1);
        if (iterations < MIN_KDF_ITERATIONS || iterations > MAX_KDF_ITERATIONS) {
            throw new IllegalArgumentException("Invalid backup key-derivation parameters");
        }

        byte[] salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP);
        byte[] iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP);
        byte[] encrypted = Base64.decode(envelope.getString("data"), Base64.NO_WRAP);
        if (salt.length != SALT_BYTES || iv.length != IV_BYTES
                || encrypted.length < 16 || encrypted.length > MAX_BACKUP_BYTES + 16) {
            throw new IllegalArgumentException("Invalid encrypted backup data");
        }

        byte[] plain = null;
        try {
            SecretKeySpec key = deriveKey(password, salt, iterations, kdf);
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(aad(kdf, iterations));
            plain = cipher.doFinal(encrypted);
            if (plain.length > MAX_BACKUP_BYTES) {
                throw new IllegalArgumentException("Backup data exceeds the supported size");
            }
            return new String(plain, "UTF-8");
        } finally {
            Arrays.fill(salt, (byte) 0);
            Arrays.fill(iv, (byte) 0);
            Arrays.fill(encrypted, (byte) 0);
            if (plain != null) {
                Arrays.fill(plain, (byte) 0);
            }
        }
    }

    private static SecretKeySpec deriveKey(String password, byte[] salt, int iterations, String kdf)
            throws Exception {
        if (KDF.equals(kdf)) {
            byte[] keyBytes = BackupKdf.derive(password, salt, iterations);
            try {
                return new SecretKeySpec(keyBytes, "AES");
            } finally {
                Arrays.fill(keyBytes, (byte) 0);
            }
        }
        if (LEGACY_KDF.equals(kdf)) {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            byte[] keyBytes = null;
            try {
                keyBytes = SecretKeyFactory.getInstance(LEGACY_KDF).generateSecret(spec).getEncoded();
                return new SecretKeySpec(keyBytes, "AES");
            } finally {
                spec.clearPassword();
                if (keyBytes != null) {
                    Arrays.fill(keyBytes, (byte) 0);
                }
            }
        }
        throw new IllegalArgumentException("Unsupported backup key derivation algorithm");
    }

    private static byte[] aad(String kdf, int iterations) throws Exception {
        return (FORMAT + "|" + BACKUP_VERSION + "|" + kdf + "|" + CIPHER + "|" + iterations)
                .getBytes("UTF-8");
    }

    private static void requirePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH || password.length() > 256) {
            throw new IllegalArgumentException("Backup password must contain at least 12 characters");
        }
    }

    private static boolean validArray(JSONObject root, String key, int maxItems, String[] fields)
            throws Exception {
        if (!root.has(key)) {
            return true;
        }
        Object raw = root.opt(key);
        if (!(raw instanceof JSONArray)) {
            return false;
        }
        JSONArray array = (JSONArray) raw;
        if (array.length() > maxItems) {
            return false;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) {
                return false;
            }
            for (String field : fields) {
                if (!item.has(field) || item.isNull(field)) {
                    continue;
                }
                Object value = item.opt(field);
                if (!(value instanceof String) || ((String) value).length() > 50000) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean validPayload(JSONObject root) throws Exception {
        if (root.optInt("version", -1) != 1) {
            return false;
        }
        boolean hasSections = root.has("routines") || root.has("macros")
                || root.has("memories") || root.has("notes") || root.has("prefs");
        if (!hasSections) {
            return false;
        }
        if (!validArray(root, "routines", 500,
                new String[]{"name", "trigger_type", "trigger_value", "prompt"})) {
            return false;
        }
        if (!validArray(root, "macros", 200, new String[]{"name", "steps", "steps_json"})) {
            return false;
        }
        if (!validArray(root, "memories", 200, new String[]{"content", "category"})) {
            return false;
        }
        if (!validArray(root, "notes", 200, new String[]{"text"})) {
            return false;
        }
        if (root.has("prefs") && !(root.opt("prefs") instanceof JSONObject)) {
            return false;
        }
        return true;
    }

    public static boolean importJson(Context context, String json) throws Exception {
        if (json == null || json.length() > MAX_BACKUP_CHARS) {
            return false;
        }
        JSONObject root = new JSONObject(json);
        if (!validPayload(root)) {
            return false;
        }

        ChatStore cs = new ChatStore(context);
        try {
            SQLiteDatabase db = cs.getWritableDatabase();
            db.beginTransaction();
            try {
                JSONArray routines = root.optJSONArray("routines");
                if (routines != null) {
                    for (int i = 0; i < routines.length(); i++) {
                        JSONObject o = routines.getJSONObject(i);
                        if (cs.addRoutine(o.optString("name"), o.optString("trigger_type", "time"),
                                o.optString("trigger_value", ""), o.optString("prompt", ""),
                                o.optBoolean("enabled", true)) < 0) {
                            throw new IllegalStateException("Could not import routine");
                        }
                    }
                }
                JSONArray macros = root.optJSONArray("macros");
                if (macros != null) {
                    for (int i = 0; i < macros.length(); i++) {
                        JSONObject o = macros.getJSONObject(i);
                        String stepsJson = o.optString("steps_json", "");
                        long id = !stepsJson.trim().isEmpty()
                                ? cs.saveRecordedMacro(o.optString("name"), stepsJson, o.optString("steps", ""))
                                : cs.saveMacro(o.optString("name"), o.optString("steps", ""));
                        if (id < 0) {
                            throw new IllegalStateException("Could not import macro");
                        }
                    }
                }
                JSONArray memories = root.optJSONArray("memories");
                if (memories != null) {
                    for (int i = 0; i < memories.length(); i++) {
                        JSONObject o = memories.getJSONObject(i);
                        if (cs.saveMemory(o.optString("content"), o.optString("category", "general")) < 0) {
                            throw new IllegalStateException("Could not import memory");
                        }
                    }
                }
                JSONArray notes = root.optJSONArray("notes");
                if (notes != null) {
                    for (int i = 0; i < notes.length(); i++) {
                        JSONObject o = notes.getJSONObject(i);
                        String text = o.optString("text", "");
                        if (!text.trim().isEmpty() && cs.addNote(text) < 0) {
                            throw new IllegalStateException("Could not import note");
                        }
                    }
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        } finally {
            cs.close();
        }

        JSONObject prefs = root.optJSONObject("prefs");
        if (prefs != null) {
            AppPrefs p = AppPrefs.get(context);
            p.setResponseStyle(prefs.optString("response_style", p.getResponseStyle()));
            p.setDrivingMode(prefs.optBoolean("driving_mode", p.isDrivingMode()));
            p.setGuestMode(prefs.optBoolean("guest_mode", p.isGuestMode()));
            p.setTranslationMode(prefs.optBoolean("translation_mode", p.isTranslationMode()));
            p.setProactiveAlerts(prefs.optBoolean("proactive_alerts", p.isProactiveAlerts()));
            p.setBigFont(prefs.optBoolean("big_font", p.isBigFont()));
            p.setWebSearchEnabled(prefs.optBoolean("web_search", p.isWebSearchEnabled()));
            p.setTtsEnabled(prefs.optBoolean("tts_enabled", p.isTtsEnabled()));
            p.setContinuous(prefs.optBoolean("continuous", p.isContinuous()));
            p.setTokenBudget(prefs.optInt("token_budget", p.getTokenBudget()));
            p.setMorningEnabled(prefs.optBoolean("morning_enabled", p.isMorningEnabled()));
            p.setMorningHour(prefs.optInt("morning_hour", p.getMorningHour()));
            p.setMorningMinute(prefs.optInt("morning_minute", p.getMorningMinute()));
            p.setMorningCity(prefs.optString("morning_city", p.getMorningCity()));
            MorningRoutine.reschedule(context);
        }
        try {
            RoutineService.startIfNeeded(context);
            LocationReminderManager.registerAll(context);
        } catch (Exception ignored) {
        }
        return true;
    }
}
