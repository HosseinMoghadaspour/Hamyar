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
    public static final String PRESET_CUSTOM = "custom";

    public static final String BASE_AVALAI = "https://api.avalai.ir/v1";
    public static final String BASE_GAPGPT = "https://api.gapgpt.app/v1";
    public static final String BASE_OPENROUTER = "https://openrouter.ai/api/v1";
    public static final String BASE_OPENAI = "https://api.openai.com/v1";

    public static final String DEFAULT_CHAT_MODEL = "gpt-6-luna";
    public static final String DEFAULT_STT_MODEL = "gpt-4o-transcribe";
    public static final String DEFAULT_TTS_MODEL = "gemini-3.8-flash-tts";
    public static final String DEFAULT_TTS_VOICE = "Kore";
    public static final String DEFAULT_TTS_LANG = "fa-IR";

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
    private static final String K_MORNING_ENABLED = "morning_enabled";
    private static final String K_MORNING_HOUR = "morning_hour";
    private static final String K_MORNING_MINUTE = "morning_minute";
    private static final String K_MORNING_CITY = "morning_city";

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
        return sp.getString(K_API_KEY, "").trim();
    }

    public void setApiKey(String v) {
        sp.edit().putString(K_API_KEY, v == null ? "" : v.trim()).apply();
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
        return sp.getBoolean(K_CONFIRM_CALLS, false);
    }

    public void setConfirmCalls(boolean v) {
        sp.edit().putBoolean(K_CONFIRM_CALLS, v).apply();
    }

    public boolean isConfirmSms() {
        return sp.getBoolean(K_CONFIRM_SMS, false);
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
        return PRESET_CUSTOM;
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
        return "";
    }

    private static String clean(String v) {
        return v == null ? "" : v.trim();
    }
}
