package ir.hamyar.assistant;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Single place for all user settings (stored locally in SharedPreferences).
 */
public final class AppPrefs {

    public static final String PRESET_AVALAI = "avalai";
    public static final String PRESET_GAPGPT = "gapgpt";
    public static final String PRESET_OPENROUTER = "openrouter";
    public static final String PRESET_OPENAI = "openai";
    public static final String PRESET_OPENCODE = "opencode";
    public static final String PRESET_OPENCODE_GO = "opencode-go";
    public static final String PRESET_CUSTOM = "custom";

    public static final String BASE_AVALAI = "https://api.avalai.ir/v1";
    public static final String BASE_GAPGPT = "https://api.gapgpt.app/v1";
    public static final String BASE_OPENROUTER = "https://openrouter.ai/api/v1";
    public static final String BASE_OPENAI = "https://api.openai.com/v1";
    // OpenCode Console (pay-as-you-go) and OpenCode Go OpenAI-compatible gateways.
    public static final String BASE_OPENCODE = "https://opencode.ai/inference/openai/v1";
    public static final String BASE_OPENCODE_GO = "https://opencode.ai/inference/go/openai/v1";

    public static final String DEFAULT_CHAT_MODEL = "gpt-6-luna";
    public static final String DEFAULT_STT_MODEL = "gpt-4o-transcribe";
    public static final String DEFAULT_TTS_MODEL = "gemini-3.8-flash-tts";
    public static final String DEFAULT_TTS_VOICE = "Kore";
    public static final String DEFAULT_TTS_LANG = "fa-IR";
    public static final String OPENCODE_CHAT_MODEL = "deepseek-v4.1-flash";
    public static final String OPENCODE_STT_MODEL = "gpt-transcribe";
    public static final String OPENCODE_TTS_MODEL = "gemini-3.8-flash-tts";

    private static final String FILE = "hamyar_prefs";

    private static final String K_BASE_URL = "base_url";
    private static final String K_API_KEY = "api_key";
    private static final String K_CHAT_MODEL = "chat_model";
    private static final String K_STT_MODEL = "stt_model";
    private static final String K_TTS_MODEL = "tts_model";
    private static final String K_TTS_VOICE = "tts_voice";
    private static final String K_TTS_LANG = "tts_lang";
    private static final String K_TTS_ENABLED = "tts_enabled";
    private static final String K_CONTINUOUS = "continuous_mode";
    private static final String K_AUTOSTOP = "auto_stop";
    private static final String K_CONFIRM_CALLS = "confirm_calls";
    private static final String K_CONFIRM_SMS = "confirm_sms";
    private static final String K_WEB_SEARCH = "web_search";
    private static final String K_BUBBLE = "bubble_enabled";
    private static final String K_SETUP_SEEN = "setup_seen";

    // Offline wake word («همیار») + speaker verification
    private static final String K_WAKE_ENABLED = "wake_enabled";
    private static final String K_WAKE_OWNER_ONLY = "wake_owner_only";
    private static final String K_WAKE_SENSITIVITY = "wake_sensitivity";
    private static final String K_SPEAKER_THRESHOLD = "speaker_threshold";
    private static final String K_WAKE_CUE = "wake_cue";
    private static final String K_WAKE_AUTOSTART = "wake_autostart";
    private static final String K_WAKE_MODEL_VERSION = "wake_model_version";
    private static final String K_REASONING_EFFORT = "reasoning_effort";
    private static final String K_STT_HINTS = "stt_hints";
    private static final String K_WAKE_WORD = "wake_word";
    private static final String K_WAKE_MODEL_WORD = "wake_model_word";
    private static final String K_MIGRATION_V15 = "migration_v15_autonomy";
    private static final String K_MIGRATION_V23 = "migration_v23_safe_action_confirmations";
    private static final String K_MIGRATION_V241 = "migration_v241_opencode_deepseek";
    private static final String K_BACKGROUND_ASSISTANT = "background_assistant";
    private static final String K_AUTONOMY_MODE = "autonomy_mode";
    private static final String K_RESPONSE_STYLE = "response_style";
    private static final String K_DRIVING_MODE = "driving_mode";
    private static final String K_GUEST_MODE = "guest_mode";
    private static final String K_TRANSLATION_MODE = "translation_mode";
    private static final String K_PROACTIVE_ALERTS = "proactive_alerts";
    private static final String K_AUTO_REPLY_DRIVING = "auto_reply_driving";
    private static final String K_BIG_FONT = "big_font";
    private static final String K_TOKEN_BUDGET = "token_budget";
    private static final String K_ACTIVE_VOICE_NAME = "active_voice_name";
    private static final String K_ACTIVE_VOICE_ROLE = "active_voice_role";
    private static final String K_VOICE_PIN = "voice_pin";
    private static final String K_HA_URL = "ha_url";
    private static final String K_HA_TOKEN = "ha_token";
    private static final String K_PRIVATE_MODE = "private_mode";
    private static final String K_LIGHT_THEME = "light_theme";
    private static final String K_APP_LOCK_PIN = "app_lock_pin";
    private static final String K_ACTIVE_CHAT_ID = "active_chat_id";
    private static final String K_WAKE_LOW_POWER = "wake_low_power";
    private static final String K_WAKE_LISTEN_SECONDS = "wake_listen_seconds";
    private static final String K_WAKE_TRIGGERS = "wake_triggers";
    private static final String K_RESPONSE_TOTAL_MS = "response_total_ms";
    private static final String K_RESPONSE_COUNT = "response_count";
    private static final String K_AUTO_BACKUP_ENABLED = "auto_backup_enabled";
    private static final String K_AUTO_BACKUP_HOUR = "auto_backup_hour";
    private static final String K_AUTO_BACKUP_MINUTE = "auto_backup_minute";
    private static final String K_LAST_BACKUP_AT = "last_backup_at";
    private static final String K_LAST_BACKUP_PATH = "last_backup_path";
    private static final String K_BACKUP_PASSWORD = "backup_password";
    private static final String K_USAGE_REQUESTS = "usage_requests";
    private static final String K_USAGE_CHARS = "usage_chars";
    private static final String K_MORNING_ENABLED = "morning_enabled";
    private static final String K_MORNING_HOUR = "morning_hour";
    private static final String K_MORNING_MINUTE = "morning_minute";
    private static final String K_MORNING_CITY = "morning_city";
    private static final String K_OPENCODE_SESSION_SALT = "opencode_session_salt";

    public static final String DEFAULT_WAKE_WORD = "همیار";

    private static AppPrefs instance;

    private final SharedPreferences sp;

    private AppPrefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
        // v1.5: the user asked for fewer confirmation questions -> calls/SMS go through directly
        // once the contact is found. Applied once to existing installs; the switches in Settings
        // can still re-enable confirmations later.
        if (!sp.getBoolean(K_MIGRATION_V15, false)) {
            sp.edit()
                    .putBoolean(K_CONFIRM_CALLS, false)
                    .putBoolean(K_CONFIRM_SMS, false)
                    .putBoolean(K_MIGRATION_V15, true)
                    .apply();
        }
        // v2.3: make confirmation the safe default for calls and SMS.
        // This one-time migration also updates existing installations that previously
        // had the v1.5 no-confirmation default. Users can still change either switch later.
        if (!sp.getBoolean(K_MIGRATION_V23, false)) {
            sp.edit()
                    .putBoolean(K_CONFIRM_CALLS, true)
                    .putBoolean(K_CONFIRM_SMS, true)
                    .putBoolean(K_MIGRATION_V23, true)
                    .apply();
        }
        // v2.4.1: move the OpenCode preset's previous default chat model to DeepSeek V4.1 Flash 1214.
        if (!sp.getBoolean(K_MIGRATION_V241, false)) {
            boolean openCode = isOpenCodePreset(presetForBaseUrl(sp.getString(K_BASE_URL, "")));
            if (openCode && DEFAULT_CHAT_MODEL.equals(sp.getString(K_CHAT_MODEL, DEFAULT_CHAT_MODEL))) {
                sp.edit()
                        .putString(K_CHAT_MODEL, OPENCODE_CHAT_MODEL)
                        .putBoolean(K_MIGRATION_V241, true)
                        .apply();
            } else {
                sp.edit().putBoolean(K_MIGRATION_V241, true).apply();
            }
        }
        // v1.8/v2.3: migrate a legacy plaintext API key using strict encryption.
        // If encryption fails, remove the plaintext value rather than preserving an exposed secret.
        try {
            String rawKey = sp.getString(K_API_KEY, "");
            if (rawKey != null && !rawKey.isEmpty() && !CryptoHelper.isEncrypted(rawKey)) {
                String encrypted = CryptoHelper.encryptStrict(rawKey);
                if (CryptoHelper.isEncrypted(encrypted)) {
                    sp.edit().putString(K_API_KEY, encrypted).apply();
                } else {
                    sp.edit().remove(K_API_KEY).apply();
                }
            }
        } catch (Exception ignored) {
            sp.edit().remove(K_API_KEY).apply();
        }

        // Home Assistant credentials use the same fail-closed migration policy.
        try {
            String rawToken = sp.getString(K_HA_TOKEN, "");
            if (rawToken != null && !rawToken.isEmpty() && !CryptoHelper.isEncrypted(rawToken)) {
                String encrypted = CryptoHelper.encryptStrict(rawToken);
                if (CryptoHelper.isEncrypted(encrypted)) {
                    sp.edit().putString(K_HA_TOKEN, encrypted).apply();
                } else {
                    sp.edit().remove(K_HA_TOKEN).apply();
                }
            }
        } catch (Exception ignored) {
            sp.edit().remove(K_HA_TOKEN).apply();
        }

        // v2.3: voice and app-lock PINs must never remain plaintext in preferences.
        migrateStrictSecret(K_VOICE_PIN);
        migrateStrictSecret(K_APP_LOCK_PIN);
    }

    private void migrateStrictSecret(String preferenceKey) {
        try {
            String raw = sp.getString(preferenceKey, "");
            if (raw == null || raw.isEmpty() || CryptoHelper.isEncrypted(raw)) {
                return;
            }
            String encrypted = CryptoHelper.encryptStrict(raw);
            if (CryptoHelper.isEncrypted(encrypted)) {
                sp.edit().putString(preferenceKey, encrypted).apply();
            } else {
                sp.edit().remove(preferenceKey).apply();
            }
        } catch (Exception ignored) {
            // Fail closed rather than retaining a plaintext authentication PIN.
            sp.edit().remove(preferenceKey).apply();
        }
    }

    public static synchronized AppPrefs get(Context context) {
        if (instance == null) {
            instance = new AppPrefs(context);
        }
        return instance;
    }

    public String getBaseUrl() {
        return sp.getString(K_BASE_URL, BASE_AVALAI);
    }

    public void setBaseUrl(String v) {
        sp.edit().putString(K_BASE_URL, clean(v)).apply();
    }

    public String getApiKey() {
        String stored = sp.getString(K_API_KEY, "");
        if (stored == null || stored.isEmpty() || !CryptoHelper.isEncrypted(stored)) {
            return "";
        }
        String decrypted = CryptoHelper.decrypt(stored);
        // decrypt() returns the ciphertext on authentication/key errors; never expose it as an API key.
        return CryptoHelper.isEncrypted(decrypted) ? "" : decrypted.trim();
    }

    public boolean setApiKey(String v) {
        String plain = v == null ? "" : v.trim();
        try {
            String encrypted = CryptoHelper.encryptStrict(plain);
            if (!plain.isEmpty() && !CryptoHelper.isEncrypted(encrypted)) {
                return false;
            }
            sp.edit().putString(K_API_KEY, encrypted).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String getChatModel() {
        return sp.getString(K_CHAT_MODEL, DEFAULT_CHAT_MODEL);
    }

    public void setChatModel(String v) {
        sp.edit().putString(K_CHAT_MODEL, clean(v)).apply();
    }

    public String getSttModel() {
        return sp.getString(K_STT_MODEL, DEFAULT_STT_MODEL);
    }

    public void setSttModel(String v) {
        sp.edit().putString(K_STT_MODEL, clean(v)).apply();
    }

    public String getTtsModel() {
        return sp.getString(K_TTS_MODEL, DEFAULT_TTS_MODEL);
    }

    public void setTtsModel(String v) {
        sp.edit().putString(K_TTS_MODEL, clean(v)).apply();
    }

    public String getTtsVoice() {
        return sp.getString(K_TTS_VOICE, DEFAULT_TTS_VOICE);
    }

    public void setTtsVoice(String v) {
        sp.edit().putString(K_TTS_VOICE, clean(v)).apply();
    }

    public String getTtsLang() {
        return sp.getString(K_TTS_LANG, DEFAULT_TTS_LANG);
    }

    public void setTtsLang(String v) {
        sp.edit().putString(K_TTS_LANG, clean(v)).apply();
    }

    public boolean isTtsEnabled() {
        return sp.getBoolean(K_TTS_ENABLED, true);
    }

    public void setTtsEnabled(boolean v) {
        sp.edit().putBoolean(K_TTS_ENABLED, v).apply();
    }

    public boolean isContinuous() {
        return sp.getBoolean(K_CONTINUOUS, false);
    }

    public void setContinuous(boolean v) {
        sp.edit().putBoolean(K_CONTINUOUS, v).apply();
    }

    public boolean isAutoStop() {
        return sp.getBoolean(K_AUTOSTOP, true);
    }

    public void setAutoStop(boolean v) {
        sp.edit().putBoolean(K_AUTOSTOP, v).apply();
    }

    public boolean isConfirmCalls() {
        return sp.getBoolean(K_CONFIRM_CALLS, true);
    }

    public void setConfirmCalls(boolean v) {
        sp.edit().putBoolean(K_CONFIRM_CALLS, v).apply();
    }

    public boolean isConfirmSms() {
        return sp.getBoolean(K_CONFIRM_SMS, true);
    }

    public void setConfirmSms(boolean v) {
        sp.edit().putBoolean(K_CONFIRM_SMS, v).apply();
    }

    public boolean isWebSearchEnabled() {
        return sp.getBoolean(K_WEB_SEARCH, true);
    }

    public void setWebSearchEnabled(boolean v) {
        sp.edit().putBoolean(K_WEB_SEARCH, v).apply();
    }

    public boolean isBubbleEnabled() {
        return sp.getBoolean(K_BUBBLE, false);
    }

    public void setBubbleEnabled(boolean v) {
        sp.edit().putBoolean(K_BUBBLE, v).apply();
    }

    public boolean isSetupSeen() {
        return sp.getBoolean(K_SETUP_SEEN, false);
    }

    public void setSetupSeen(boolean v) {
        sp.edit().putBoolean(K_SETUP_SEEN, v).apply();
    }

    // ---- Wake word settings ----

    public boolean isWakeEnabled() {
        return sp.getBoolean(K_WAKE_ENABLED, false);
    }

    public void setWakeEnabled(boolean v) {
        sp.edit().putBoolean(K_WAKE_ENABLED, v).apply();
    }

    public boolean isWakeOwnerOnly() {
        return sp.getBoolean(K_WAKE_OWNER_ONLY, true);
    }

    public void setWakeOwnerOnly(boolean v) {
        sp.edit().putBoolean(K_WAKE_OWNER_ONLY, v).apply();
    }

    /** 1 (strict) .. 10 (loose). */
    public int getWakeSensitivity() {
        return Math.max(1, Math.min(10, sp.getInt(K_WAKE_SENSITIVITY, 5)));
    }

    public void setWakeSensitivity(int v) {
        sp.edit().putInt(K_WAKE_SENSITIVITY, Math.max(1, Math.min(10, v))).apply();
    }

    /** Minimum speaker similarity percentage (20..90) when owner-only is enabled. */
    public int getSpeakerThreshold() {
        return Math.max(20, Math.min(90, sp.getInt(K_SPEAKER_THRESHOLD, 55)));
    }

    public void setSpeakerThreshold(int v) {
        sp.edit().putInt(K_SPEAKER_THRESHOLD, Math.max(20, Math.min(90, v))).apply();
    }

    public boolean isWakeCueEnabled() {
        return sp.getBoolean(K_WAKE_CUE, true);
    }

    public void setWakeCueEnabled(boolean v) {
        sp.edit().putBoolean(K_WAKE_CUE, v).apply();
    }

    public boolean isWakeAutoStart() {
        return sp.getBoolean(K_WAKE_AUTOSTART, true);
    }

    public void setWakeAutoStart(boolean v) {
        sp.edit().putBoolean(K_WAKE_AUTOSTART, v).apply();
    }

    /** Incremented whenever a new voice model is saved so the service reloads it reliably. */
    public int getWakeModelVersion() {
        return sp.getInt(K_WAKE_MODEL_VERSION, 0);
    }

    public void bumpWakeModelVersion() {
        sp.edit().putInt(K_WAKE_MODEL_VERSION, getWakeModelVersion() + 1).apply();
    }

    /**
     * Thinking level sent as OpenAI-compatible `reasoning_effort`:
     * "low" (fast), "medium" (balanced, default) or "high" (deep).
     */
    public String getReasoningEffort() {
        String v = sp.getString(K_REASONING_EFFORT, "medium");
        if (!"low".equals(v) && !"medium".equals(v) && !"high".equals(v)) {
            return "medium";
        }
        return v;
    }

    public void setReasoningEffort(String v) {
        if (!"low".equals(v) && !"medium".equals(v) && !"high".equals(v)) {
            v = "medium";
        }
        sp.edit().putString(K_REASONING_EFFORT, v).apply();
    }

    /** Optional extra words (names, slang, app names) to help speech-to-text with accent/names. */
    public String getSttHints() {
        return sp.getString(K_STT_HINTS, "");
    }

    public void setSttHints(String v) {
        String s = v == null ? "" : v.trim();
        if (s.length() > 300) {
            s = s.substring(0, 300);
        }
        sp.edit().putString(K_STT_HINTS, s).apply();
    }

    /** The word/phrase the user says to wake the assistant (default «همیار»). */
    public String getWakeWord() {
        String w = sp.getString(K_WAKE_WORD, DEFAULT_WAKE_WORD);
        w = w == null ? "" : w.trim();
        return w.isEmpty() ? DEFAULT_WAKE_WORD : w;
    }

    public void setWakeWord(String v) {
        String w = v == null ? "" : v.trim();
        if (w.isEmpty()) {
            w = DEFAULT_WAKE_WORD;
        }
        if (w.length() > 30) {
            w = w.substring(0, 30).trim();
        }
        sp.edit().putString(K_WAKE_WORD, w).apply();
    }

    /** The wake word that the currently saved voice model was trained for. */
    public String getWakeModelWord() {
        String w = sp.getString(K_WAKE_MODEL_WORD, DEFAULT_WAKE_WORD);
        w = w == null ? "" : w.trim();
        return w.isEmpty() ? DEFAULT_WAKE_WORD : w;
    }

    public void setWakeModelWord(String v) {
        String w = v == null ? "" : v.trim();
        if (w.isEmpty()) {
            w = DEFAULT_WAKE_WORD;
        }
        sp.edit().putString(K_WAKE_MODEL_WORD, w).apply();
    }

    // ---- Autonomy, background work, style & usage ----

    /** Keep working (and show the overlay border/dialog) when another app is opened. */
    public boolean isBackgroundAssistantEnabled() {
        return sp.getBoolean(K_BACKGROUND_ASSISTANT, true);
    }

    public void setBackgroundAssistantEnabled(boolean v) {
        sp.edit().putBoolean(K_BACKGROUND_ASSISTANT, v).apply();
    }

    /** Act first and ask as little as possible. */
    public boolean isAutonomyMode() {
        return sp.getBoolean(K_AUTONOMY_MODE, true);
    }

    public void setAutonomyMode(boolean v) {
        sp.edit().putBoolean(K_AUTONOMY_MODE, v).apply();
    }

    /** "casual" (default), "formal" or "short". */
    public String getResponseStyle() {
        String v = sp.getString(K_RESPONSE_STYLE, "casual");
        if (!"formal".equals(v) && !"short".equals(v)) {
            return "casual";
        }
        return v;
    }

    public void setResponseStyle(String v) {
        if (!"casual".equals(v) && !"formal".equals(v) && !"short".equals(v)) {
            v = "casual";
        }
        sp.edit().putString(K_RESPONSE_STYLE, v).apply();
    }

    public boolean isDrivingMode() {
        return sp.getBoolean(K_DRIVING_MODE, false);
    }

    public void setDrivingMode(boolean v) {
        sp.edit().putBoolean(K_DRIVING_MODE, v).apply();
    }

    /** Blocks calls, SMS, memory wipe and sensitive settings changes. */
    public boolean isGuestMode() {
        return sp.getBoolean(K_GUEST_MODE, false);
    }

    public void setGuestMode(boolean v) {
        sp.edit().putBoolean(K_GUEST_MODE, v).apply();
    }

    /** Live conversation translation mode (Persian <-> English). */
    public boolean isTranslationMode() {
        return sp.getBoolean(K_TRANSLATION_MODE, false);
    }

    public void setTranslationMode(boolean v) {
        sp.edit().putBoolean(K_TRANSLATION_MODE, v).apply();
    }

    /** Speak a short summary when an important notification arrives. */
    public boolean isProactiveAlerts() {
        return sp.getBoolean(K_PROACTIVE_ALERTS, false);
    }

    public void setProactiveAlerts(boolean v) {
        sp.edit().putBoolean(K_PROACTIVE_ALERTS, v).apply();
    }

    /** Auto-reply to messages while driving mode is on. */
    public boolean isAutoReplyDriving() {
        return sp.getBoolean(K_AUTO_REPLY_DRIVING, false);
    }

    public void setAutoReplyDriving(boolean v) {
        sp.edit().putBoolean(K_AUTO_REPLY_DRIVING, v).apply();
    }

    public boolean isBigFont() {
        return sp.getBoolean(K_BIG_FONT, false);
    }

    public void setBigFont(boolean v) {
        sp.edit().putBoolean(K_BIG_FONT, v).apply();
    }

    /** Approximate token budget; 0 means unlimited. */
    public int getTokenBudget() {
        return Math.max(0, sp.getInt(K_TOKEN_BUDGET, 0));
    }

    public void setTokenBudget(int v) {
        sp.edit().putInt(K_TOKEN_BUDGET, Math.max(0, v)).apply();
    }

    /** Name/role of the voice profile that last woke the assistant. */
    public String getActiveVoiceName() {
        return sp.getString(K_ACTIVE_VOICE_NAME, "");
    }

    public String getActiveVoiceRole() {
        String r = sp.getString(K_ACTIVE_VOICE_ROLE, "owner");
        return r == null || r.isEmpty() ? "owner" : r;
    }

    public void setActiveVoiceProfile(String name, String role) {
        sp.edit()
                .putString(K_ACTIVE_VOICE_NAME, name == null ? "" : name)
                .putString(K_ACTIVE_VOICE_ROLE, role == null || role.isEmpty() ? "owner" : role)
                .apply();
    }

    /** Optional voice PIN required before sensitive tools; empty means disabled. */
    public String getVoicePin() {
        String stored = sp.getString(K_VOICE_PIN, "");
        if (stored == null || stored.isEmpty() || !CryptoHelper.isEncrypted(stored)) {
            return "";
        }
        String decrypted = CryptoHelper.decrypt(stored);
        return CryptoHelper.isEncrypted(decrypted) ? "" : decrypted.trim();
    }

    public boolean setVoicePin(String v) {
        String pin = v == null ? "" : v.trim();
        try {
            String encrypted = CryptoHelper.encryptStrict(pin);
            if (!pin.isEmpty() && !CryptoHelper.isEncrypted(encrypted)) {
                return false;
            }
            sp.edit().putString(K_VOICE_PIN, encrypted).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String getHomeAssistantUrl() {
        return sp.getString(K_HA_URL, "").trim();
    }

    public void setHomeAssistantUrl(String v) {
        sp.edit().putString(K_HA_URL, v == null ? "" : v.trim()).apply();
    }

    public String getHomeAssistantToken() {
        String stored = sp.getString(K_HA_TOKEN, "");
        if (stored == null || stored.isEmpty() || !CryptoHelper.isEncrypted(stored)) {
            return "";
        }
        String decrypted = CryptoHelper.decrypt(stored);
        return CryptoHelper.isEncrypted(decrypted) ? "" : decrypted.trim();
    }

    public boolean setHomeAssistantToken(String v) {
        String plain = v == null ? "" : v.trim();
        try {
            String encrypted = CryptoHelper.encryptStrict(plain);
            if (!plain.isEmpty() && !CryptoHelper.isEncrypted(encrypted)) {
                return false;
            }
            sp.edit().putString(K_HA_TOKEN, encrypted).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Blocks notifications/SMS/call log/clipboard tools and asks the model not to touch private data. */
    public boolean isPrivateMode() {
        return sp.getBoolean(K_PRIVATE_MODE, false);
    }

    public void setPrivateMode(boolean v) {
        sp.edit().putBoolean(K_PRIVATE_MODE, v).apply();
    }

    public boolean isLightTheme() {
        return sp.getBoolean(K_LIGHT_THEME, false);
    }

    public void setLightTheme(boolean v) {
        sp.edit().putBoolean(K_LIGHT_THEME, v).apply();
    }

    /** App lock PIN (empty = disabled). Stored encrypted with Keystore. */
    public String getAppLockPin() {
        String stored = sp.getString(K_APP_LOCK_PIN, "");
        if (stored == null || stored.isEmpty() || !CryptoHelper.isEncrypted(stored)) {
            return "";
        }
        String decrypted = CryptoHelper.decrypt(stored);
        return CryptoHelper.isEncrypted(decrypted) ? "" : decrypted.trim();
    }

    public boolean setAppLockPin(String v) {
        String pin = v == null ? "" : v.trim();
        try {
            String encrypted = CryptoHelper.encryptStrict(pin);
            if (!pin.isEmpty() && !CryptoHelper.isEncrypted(encrypted)) {
                return false;
            }
            sp.edit().putString(K_APP_LOCK_PIN, encrypted).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isAppLockEnabled() {
        return !getAppLockPin().isEmpty();
    }

    public long getActiveChatId() {
        return sp.getLong(K_ACTIVE_CHAT_ID, 1L);
    }

    public void setActiveChatId(long id) {
        sp.edit().putLong(K_ACTIVE_CHAT_ID, Math.max(1L, id)).apply();
    }

    /**
     * Stable OpenCode session identifier for the current conversation. OpenCode Go rejects
     * requests without x-opencode-session, and Console uses it for prompt caching.
     */
    public String getOpenCodeSessionId() {
        String salt = sp.getString(K_OPENCODE_SESSION_SALT, "");
        if (salt == null || salt.isEmpty()) {
            salt = java.util.UUID.randomUUID().toString().replace("-", "");
            sp.edit().putString(K_OPENCODE_SESSION_SALT, salt).apply();
        }
        return "ses_hamyar_" + salt + "_" + getActiveChatId();
    }

    public boolean isWakeLowPower() {
        return sp.getBoolean(K_WAKE_LOW_POWER, false);
    }

    public void setWakeLowPower(boolean v) {
        sp.edit().putBoolean(K_WAKE_LOW_POWER, v).apply();
    }

    public long getWakeListenSeconds() {
        return sp.getLong(K_WAKE_LISTEN_SECONDS, 0L);
    }

    public void addWakeListenSeconds(long sec) {
        if (sec <= 0) {
            return;
        }
        sp.edit().putLong(K_WAKE_LISTEN_SECONDS, getWakeListenSeconds() + sec).apply();
    }

    public int getWakeTriggers() {
        return sp.getInt(K_WAKE_TRIGGERS, 0);
    }

    public void incrementWakeTriggers() {
        sp.edit().putInt(K_WAKE_TRIGGERS, getWakeTriggers() + 1).apply();
    }

    public void addResponseTime(long ms) {
        if (ms <= 0) {
            return;
        }
        sp.edit()
                .putLong(K_RESPONSE_TOTAL_MS, sp.getLong(K_RESPONSE_TOTAL_MS, 0L) + ms)
                .putInt(K_RESPONSE_COUNT, sp.getInt(K_RESPONSE_COUNT, 0) + 1)
                .apply();
    }

    public long getAverageResponseMs() {
        int count = sp.getInt(K_RESPONSE_COUNT, 0);
        if (count <= 0) {
            return 0L;
        }
        return sp.getLong(K_RESPONSE_TOTAL_MS, 0L) / count;
    }

    public boolean isAutoBackupEnabled() {
        return sp.getBoolean(K_AUTO_BACKUP_ENABLED, false);
    }

    public void setAutoBackupEnabled(boolean v) {
        sp.edit().putBoolean(K_AUTO_BACKUP_ENABLED, v).apply();
    }

    public int getAutoBackupHour() {
        return Math.max(0, Math.min(23, sp.getInt(K_AUTO_BACKUP_HOUR, 3)));
    }

    public void setAutoBackupHour(int v) {
        sp.edit().putInt(K_AUTO_BACKUP_HOUR, Math.max(0, Math.min(23, v))).apply();
    }

    public int getAutoBackupMinute() {
        return Math.max(0, Math.min(59, sp.getInt(K_AUTO_BACKUP_MINUTE, 0)));
    }

    public void setAutoBackupMinute(int v) {
        sp.edit().putInt(K_AUTO_BACKUP_MINUTE, Math.max(0, Math.min(59, v))).apply();
    }

    public long getLastBackupAt() {
        return sp.getLong(K_LAST_BACKUP_AT, 0L);
    }

    public String getLastBackupPath() {
        return sp.getString(K_LAST_BACKUP_PATH, "");
    }

    public void setLastBackup(long when, String path) {
        sp.edit()
                .putLong(K_LAST_BACKUP_AT, when)
                .putString(K_LAST_BACKUP_PATH, path == null ? "" : path)
                .apply();
    }

    /** Backup passphrases are kept only as Android-Keystore ciphertext on this device. */
    public String getBackupPassword() {
        String stored = sp.getString(K_BACKUP_PASSWORD, "");
        if (stored == null || stored.isEmpty() || !CryptoHelper.isEncrypted(stored)) {
            return "";
        }
        String plain = CryptoHelper.decrypt(stored);
        return CryptoHelper.isEncrypted(plain) ? "" : plain;
    }

    public boolean setBackupPassword(String value) {
        String plain = value == null ? "" : value;
        if (plain.isEmpty()) {
            sp.edit().remove(K_BACKUP_PASSWORD).apply();
            return true;
        }
        try {
            String encrypted = CryptoHelper.encryptStrict(plain);
            if (!CryptoHelper.isEncrypted(encrypted)) {
                return false;
            }
            sp.edit().putString(K_BACKUP_PASSWORD, encrypted).apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public int getUsageRequests() {
        return sp.getInt(K_USAGE_REQUESTS, 0);
    }

    public long getUsageChars() {
        return sp.getLong(K_USAGE_CHARS, 0L);
    }

    public void addUsage(int chars) {
        sp.edit()
                .putInt(K_USAGE_REQUESTS, getUsageRequests() + 1)
                .putLong(K_USAGE_CHARS, getUsageChars() + Math.max(0, chars))
                .apply();
    }

    public void resetUsage() {
        sp.edit().putInt(K_USAGE_REQUESTS, 0).putLong(K_USAGE_CHARS, 0L).apply();
    }

    // ---- Morning briefing routine ----

    public boolean isMorningEnabled() {
        return sp.getBoolean(K_MORNING_ENABLED, false);
    }

    public void setMorningEnabled(boolean v) {
        sp.edit().putBoolean(K_MORNING_ENABLED, v).apply();
    }

    public int getMorningHour() {
        return Math.max(0, Math.min(23, sp.getInt(K_MORNING_HOUR, 8)));
    }

    public void setMorningHour(int v) {
        sp.edit().putInt(K_MORNING_HOUR, Math.max(0, Math.min(23, v))).apply();
    }

    public int getMorningMinute() {
        return Math.max(0, Math.min(59, sp.getInt(K_MORNING_MINUTE, 0)));
    }

    public void setMorningMinute(int v) {
        sp.edit().putInt(K_MORNING_MINUTE, Math.max(0, Math.min(59, v))).apply();
    }

    public String getMorningCity() {
        String c = sp.getString(K_MORNING_CITY, "تهران");
        return c == null || c.trim().isEmpty() ? "تهران" : c.trim();
    }

    public void setMorningCity(String v) {
        String c = v == null ? "" : v.trim();
        if (c.isEmpty()) {
            c = "تهران";
        }
        if (c.length() > 40) {
            c = c.substring(0, 40).trim();
        }
        sp.edit().putString(K_MORNING_CITY, c).apply();
    }

    /** Applies a provider preset base URL. For AvalAI it also restores the recommended models. */
    public void applyPreset(String presetId) {
        if (PRESET_AVALAI.equals(presetId)) {
            sp.edit()
                    .putString(K_BASE_URL, BASE_AVALAI)
                    .putString(K_CHAT_MODEL, DEFAULT_CHAT_MODEL)
                    .putString(K_STT_MODEL, DEFAULT_STT_MODEL)
                    .putString(K_TTS_MODEL, DEFAULT_TTS_MODEL)
                    .putString(K_TTS_VOICE, DEFAULT_TTS_VOICE)
                    .putString(K_TTS_LANG, DEFAULT_TTS_LANG)
                    .apply();
        } else if (PRESET_GAPGPT.equals(presetId)) {
            sp.edit().putString(K_BASE_URL, BASE_GAPGPT).apply();
        } else if (PRESET_OPENROUTER.equals(presetId)) {
            sp.edit().putString(K_BASE_URL, BASE_OPENROUTER).apply();
        } else if (PRESET_OPENAI.equals(presetId)) {
            sp.edit().putString(K_BASE_URL, BASE_OPENAI).apply();
        } else if (PRESET_OPENCODE.equals(presetId) || PRESET_OPENCODE_GO.equals(presetId)) {
            sp.edit()
                    .putString(K_BASE_URL, baseUrlForPreset(presetId))
                    .putString(K_CHAT_MODEL, OPENCODE_CHAT_MODEL)
                    .putString(K_STT_MODEL, OPENCODE_STT_MODEL)
                    .putString(K_TTS_MODEL, OPENCODE_TTS_MODEL)
                    .putString(K_TTS_VOICE, DEFAULT_TTS_VOICE)
                    .putString(K_TTS_LANG, DEFAULT_TTS_LANG)
                    .apply();
        }
    }

    public static String presetForBaseUrl(String baseUrl) {
        String b = clean(baseUrl);
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        if (b.equalsIgnoreCase(BASE_AVALAI)) {
            return PRESET_AVALAI;
        }
        if (b.equalsIgnoreCase(BASE_GAPGPT)) {
            return PRESET_GAPGPT;
        }
        if (b.equalsIgnoreCase(BASE_OPENROUTER)) {
            return PRESET_OPENROUTER;
        }
        if (b.equalsIgnoreCase(BASE_OPENAI)) {
            return PRESET_OPENAI;
        }
        if (b.equalsIgnoreCase(BASE_OPENCODE) || b.equalsIgnoreCase("https://opencode.ai/zen/v1")) {
            return PRESET_OPENCODE;
        }
        if (b.equalsIgnoreCase(BASE_OPENCODE_GO) || b.equalsIgnoreCase("https://opencode.ai/zen/go/v1")) {
            return PRESET_OPENCODE_GO;
        }
        return PRESET_CUSTOM;
    }

    public static boolean isOpenCodePreset(String presetId) {
        return PRESET_OPENCODE.equals(presetId) || PRESET_OPENCODE_GO.equals(presetId);
    }

    public static String baseUrlForPreset(String presetId) {
        if (PRESET_AVALAI.equals(presetId)) {
            return BASE_AVALAI;
        }
        if (PRESET_GAPGPT.equals(presetId)) {
            return BASE_GAPGPT;
        }
        if (PRESET_OPENROUTER.equals(presetId)) {
            return BASE_OPENROUTER;
        }
        if (PRESET_OPENAI.equals(presetId)) {
            return BASE_OPENAI;
        }
        if (PRESET_OPENCODE.equals(presetId)) {
            return BASE_OPENCODE;
        }
        if (PRESET_OPENCODE_GO.equals(presetId)) {
            return BASE_OPENCODE_GO;
        }
        return "";
    }

    private static String clean(String v) {
        return v == null ? "" : v.trim();
    }
}
