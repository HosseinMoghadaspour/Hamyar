package ir.hamyar.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** Exports/imports routines, macros, memories, notes and user preferences as a JSON backup. */
public final class BackupHelper {

    private BackupHelper() {
    }

    public static String exportJson(Context context) throws Exception {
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
                memories.put(new JSONObject().put("content", m.content).put("category", m.category));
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
            prefs.put("autonomy_mode", p.isAutonomyMode());
            prefs.put("background_assistant", p.isBackgroundAssistantEnabled());
            prefs.put("translation_mode", p.isTranslationMode());
            prefs.put("proactive_alerts", p.isProactiveAlerts());
            prefs.put("auto_reply_driving", p.isAutoReplyDriving());
            prefs.put("big_font", p.isBigFont());
            prefs.put("confirm_calls", p.isConfirmCalls());
            prefs.put("confirm_sms", p.isConfirmSms());
            prefs.put("web_search", p.isWebSearchEnabled());
            prefs.put("tts_enabled", p.isTtsEnabled());
            prefs.put("continuous", p.isContinuous());
            prefs.put("token_budget", p.getTokenBudget());
            prefs.put("wake_word", p.getWakeWord());
            prefs.put("wake_owner_only", p.isWakeOwnerOnly());
            prefs.put("morning_enabled", p.isMorningEnabled());
            prefs.put("morning_hour", p.getMorningHour());
            prefs.put("morning_minute", p.getMorningMinute());
            prefs.put("morning_city", p.getMorningCity());
            root.put("prefs", prefs);
            return root.toString(2);
        } finally {
            cs.close();
        }
    }

    public static boolean importJson(Context context, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        if (!root.has("version") && !root.has("prefs") && !root.has("routines")) {
            return false;
        }
        ChatStore cs = new ChatStore(context);
        try {
            JSONArray routines = root.optJSONArray("routines");
            if (routines != null) {
                for (int i = 0; i < routines.length(); i++) {
                    JSONObject o = routines.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    cs.addRoutine(o.optString("name"), o.optString("trigger_type", "time"),
                            o.optString("trigger_value", ""), o.optString("prompt"),
                            o.optBoolean("enabled", true));
                }
            }
            JSONArray macros = root.optJSONArray("macros");
            if (macros != null) {
                for (int i = 0; i < macros.length(); i++) {
                    JSONObject o = macros.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    String stepsJson = o.optString("steps_json", "");
                    if (!stepsJson.trim().isEmpty()) {
                        cs.saveRecordedMacro(o.optString("name"), stepsJson, o.optString("steps", ""));
                    } else {
                        cs.saveMacro(o.optString("name"), o.optString("steps", ""));
                    }
                }
            }
            JSONArray memories = root.optJSONArray("memories");
            if (memories != null) {
                for (int i = 0; i < memories.length(); i++) {
                    JSONObject o = memories.optJSONObject(i);
                    if (o != null) {
                        cs.saveMemory(o.optString("content"), o.optString("category", "general"));
                    }
                }
            }
            JSONArray notes = root.optJSONArray("notes");
            if (notes != null) {
                for (int i = 0; i < notes.length(); i++) {
                    JSONObject o = notes.optJSONObject(i);
                    if (o != null && !o.optString("text").trim().isEmpty()) {
                        cs.addNote(o.optString("text"));
                    }
                }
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
            p.setAutonomyMode(prefs.optBoolean("autonomy_mode", p.isAutonomyMode()));
            p.setBackgroundAssistantEnabled(prefs.optBoolean("background_assistant", p.isBackgroundAssistantEnabled()));
            p.setTranslationMode(prefs.optBoolean("translation_mode", p.isTranslationMode()));
            p.setProactiveAlerts(prefs.optBoolean("proactive_alerts", p.isProactiveAlerts()));
            p.setAutoReplyDriving(prefs.optBoolean("auto_reply_driving", p.isAutoReplyDriving()));
            p.setBigFont(prefs.optBoolean("big_font", p.isBigFont()));
            p.setConfirmCalls(prefs.optBoolean("confirm_calls", p.isConfirmCalls()));
            p.setConfirmSms(prefs.optBoolean("confirm_sms", p.isConfirmSms()));
            p.setWebSearchEnabled(prefs.optBoolean("web_search", p.isWebSearchEnabled()));
            p.setTtsEnabled(prefs.optBoolean("tts_enabled", p.isTtsEnabled()));
            p.setContinuous(prefs.optBoolean("continuous", p.isContinuous()));
            p.setTokenBudget(prefs.optInt("token_budget", p.getTokenBudget()));
            if (prefs.has("wake_word")) {
                p.setWakeWord(prefs.optString("wake_word", p.getWakeWord()));
            }
            p.setWakeOwnerOnly(prefs.optBoolean("wake_owner_only", p.isWakeOwnerOnly()));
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
