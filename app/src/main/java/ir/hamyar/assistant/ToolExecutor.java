package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.app.SearchManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.PersistableBundle;
import android.os.StatFs;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.CallLog;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.Telephony;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Executes every tool call requested by the model. Network / device work runs on the
 * caller's background thread; UI events and permission requests are posted to main.
 */
public class ToolExecutor {

    public interface Listener {
        void onEvent(String text, String kind);
    }

    private final Context ctx;
    private final WeakReference<Activity> activityRef;
    private final AppPrefs prefs;
    private final Listener listener;
    private final ChatStore notesStore;
    private final Handler main = new Handler(Looper.getMainLooper());

    // One-turn, in-memory approval. A model-supplied confirmed=true is never sufficient
    // without an explicit affirmative user message after the approval prompt.
    private static final long APPROVAL_TIMEOUT_MS = 120000L;
    private String pendingApprovalAction = "";
    private String pendingApprovalSignature = "";
    private long pendingApprovalAt = 0L;
    private boolean pendingApprovalGranted = false;

    public ToolExecutor(Activity activity, AppPrefs prefs, Listener listener) {
        this.ctx = activity.getApplicationContext();
        this.activityRef = new WeakReference<>(activity);
        this.prefs = prefs;
        this.listener = listener;
        this.notesStore = new ChatStore(ctx);
    }

    public void close() {
        try {
            notesStore.close();
        } catch (Exception ignored) {
        }
    }

    /** Called for every new user turn so an approval is tied to an explicit follow-up. */
    public synchronized void onUserMessage(String text) {
        if (pendingApprovalAction.isEmpty()) {
            return;
        }
        if (System.currentTimeMillis() - pendingApprovalAt > APPROVAL_TIMEOUT_MS) {
            clearPendingApproval();
            return;
        }
        if (isAffirmativeConfirmation(text)) {
            pendingApprovalGranted = true;
        } else {
            // Any other new user message cancels the outstanding approval request.
            clearPendingApproval();
        }
    }

    private static boolean isAffirmativeConfirmation(String text) {
        String normalized = TextUtil.normalizeFa(text == null ? "" : text)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[،,.!؟?؛:]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return "بله".equals(normalized)
                || "اره".equals(normalized)
                || "حتما".equals(normalized)
                || "باشه".equals(normalized)
                || "اوکی".equals(normalized)
                || "اوکیه".equals(normalized)
                || "تایید".equals(normalized)
                || "تایید میکنم".equals(normalized)
                || "بله بفرست".equals(normalized)
                || "بله ارسال کن".equals(normalized)
                || "حتما بفرست".equals(normalized)
                || "انجام بده".equals(normalized)
                || "انجامش بده".equals(normalized)
                || "بفرست".equals(normalized)
                || "ارسال کن".equals(normalized)
                || "زنگ بزن".equals(normalized)
                || "تماس بگیر".equals(normalized)
                || "yes".equals(normalized)
                || "ok".equals(normalized);
    }

    private void clearPendingApproval() {
        pendingApprovalAction = "";
        pendingApprovalSignature = "";
        pendingApprovalAt = 0L;
        pendingApprovalGranted = false;
    }



    private void emit(String text, String kind) {
        if (listener != null) {
            listener.onEvent(text, kind);
        }
    }

    private static JSONObject redactSensitiveArgs(JSONObject source, String actionName) {
        try {
            JSONObject safe = new JSONObject(source == null ? "{}" : source.toString());
            redactJsonObject(safe);
            redactActionPayload(safe, actionName);
            return safe;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String redactSensitiveResult(String source, String actionName) {
        if (source == null || source.isEmpty()) {
            return "";
        }
        try {
            JSONObject safe = new JSONObject(source);
            redactJsonObject(safe);
            redactActionPayload(safe, actionName);
            return safe.toString();
        } catch (Exception ignored) {
            return TextUtil.truncate(source, 500);
        }
    }

    /** Redact private payloads even when they are not credentials or tokens. */
    private static void redactActionPayload(JSONObject object, String actionName) throws Exception {
        if (object == null || actionName == null) {
            return;
        }
        if ("send_sms".equals(actionName) || "reply_notification".equals(actionName)) {
            redactField(object, "message");
        } else if ("http_request".equals(actionName)) {
            redactField(object, "body");
            redactField(object, "data");
        } else if ("type_text".equals(actionName) || "set_clipboard".equals(actionName)) {
            redactField(object, "text");
            redactField(object, "value");
        } else if ("add_note".equals(actionName) || "save_memory".equals(actionName)
                || "save_journal".equals(actionName)) {
            redactField(object, "text");
            redactField(object, "content");
        } else if ("add_task".equals(actionName)) {
            redactField(object, "title");
            redactField(object, "description");
        }
    }

    private static void redactField(JSONObject object, String key) throws Exception {
        if (object.has(key) && !object.isNull(key)) {
            object.put(key, "[PRIVATE CONTENT REDACTED]");
        }
    }

    private static void redactJsonObject(JSONObject object) throws Exception {
        List<String> keys = new ArrayList<>();
        java.util.Iterator<String> iterator = object.keys();
        while (iterator.hasNext()) {
            keys.add(iterator.next());
        }
        for (String key : keys) {
            if (isSensitiveLogKey(key)) {
                object.put(key, "[REDACTED]");
                continue;
            }
            Object value = object.opt(key);
            if (value instanceof JSONObject) {
                redactJsonObject((JSONObject) value);
            } else if (value instanceof JSONArray) {
                redactJsonArray((JSONArray) value);
            } else if (value instanceof String && "url".equalsIgnoreCase(key)) {
                object.put(key, redactUrlSecrets((String) value));
            }
        }
    }

    private static void redactJsonArray(JSONArray array) throws Exception {
        for (int i = 0; i < array.length(); i++) {
            Object value = array.opt(i);
            if (value instanceof JSONObject) {
                redactJsonObject((JSONObject) value);
            } else if (value instanceof JSONArray) {
                redactJsonArray((JSONArray) value);
            }
        }
    }

    private static boolean isSensitiveLogKey(String key) {
        String normalized = key == null ? "" : key.toLowerCase(Locale.ROOT).replace("-", "_");
        return normalized.equals("headers")
                || normalized.equals("authorization")
                || normalized.equals("voice_pin")
                || normalized.equals("pin")
                || normalized.equals("api_key")
                || normalized.equals("apikey")
                || normalized.equals("access_token")
                || normalized.equals("refresh_token")
                || normalized.equals("token")
                || normalized.equals("password")
                || normalized.equals("secret")
                || normalized.equals("cookie")
                || normalized.endsWith("_secret")
                || normalized.endsWith("_password");
    }

    private static String redactUrlSecrets(String url) {
        if (url == null || url.isEmpty()) {
            return url == null ? "" : url;
        }
        return url.replaceAll("(?i)(api[_-]?key|access[_-]?token|token|secret|password)=([^&]+)", "$1=[REDACTED]");
    }

    public String execute(String name, JSONObject args) {
        if (args == null) {
            args = new JSONObject();
        }
        String result = executeInternal(name, args);
        try {
            boolean success = false;
            try {
                JSONObject r = new JSONObject(result);
                success = r.optBoolean("success", false) || !r.has("error");
                if (r.has("error")) {
                    success = false;
                }
                if (r.optBoolean("needs_confirmation", false)) {
                    // A pending approval is not a completed device action.
                    success = false;
                }
            } catch (Exception ignored) {
            }
            notesStore.addAction(name, redactSensitiveArgs(args, name).toString(), success, redactSensitiveResult(result, name));
        } catch (Exception ignored) {
        }
        return result;
    }

    private String executeInternal(String name, JSONObject args) {
        if (args == null) {
            args = new JSONObject();
        }
        if (prefs.isGuestMode() || "child".equals(prefs.getActiveVoiceRole())) {
            if (isGuestBlocked(name)) {
                return error("guest_mode",
                        "حالت مهمان یا صدای کودک فعال است؛ این کار حساس («" + name + "») در این حالت انجام نمی‌شود. برای انجام آن از صدای مالک استفاده کن یا حالت مهمان را از تنظیمات خاموش کن.");
            }
        }
        if (prefs.isPrivateMode() && isPrivateBlocked(name)) {
            return error("private_mode",
                    "حالت خصوصی فعال است؛ دسترسی به اعلان‌ها، پیامک‌ها، تاریخچه تماس و کلیپ‌بورد در این حالت بسته است. برای این کار حالت خصوصی را از تنظیمات خاموش کن.");
        }
        String pin = prefs.getVoicePin();
        if (!pin.isEmpty() && isVoicePinProtected(name)) {
            String given = TextUtil.normalizeDigits(str(args, "voice_pin", "")).trim();
            if (!given.equals(TextUtil.normalizeDigits(pin))) {
                return error("voice_pin_required",
                        "این کار حساس است و رمز صوتی لازم دارد. اول رمز صوتی را از کاربر بپرس و بعد همان ابزار را با voice_pin بفرست.");
            }
        }
        String approvalResult = requireUserApproval(name, args);
        if (approvalResult != null) {
            return approvalResult;
        }
        try {
            if ("open_app".equals(name)) {
                return openApp(args);
            } else if ("list_apps".equals(name)) {
                return ok().put("apps", new JSONArray(AppResolver.launchableLabels(ctx))).toString();
            } else if ("call_contact".equals(name)) {
                return callContact(args);
            } else if ("send_sms".equals(name)) {
                return sendSms(args);
            } else if ("web_search".equals(name)) {
                return webSearch(args);
            } else if ("open_url".equals(name)) {
                return openUrl(args);
            } else if ("open_search".equals(name)) {
                return openSearch(args);
            } else if ("play_music".equals(name)) {
                return playMusic(args);
            } else if ("open_settings".equals(name)) {
                return openSettings(args);
            } else if ("set_alarm".equals(name)) {
                return setAlarm(args);
            } else if ("set_timer".equals(name)) {
                return setTimer(args);
            } else if ("get_device_status".equals(name)) {
                return deviceStatus();
            } else if ("set_volume".equals(name)) {
                return setVolume(args);
            } else if ("media_control".equals(name)) {
                return mediaControl(args);
            } else if ("toggle_flashlight".equals(name)) {
                return toggleFlashlight(args);
            } else if ("read_screen".equals(name)) {
                return AssistantAccessibilityService.readScreen().toString();
            } else if ("click_text".equals(name)) {
                return clickText(args);
            } else if ("type_text".equals(name)) {
                return typeText(args);
            } else if ("scroll_screen".equals(name)) {
                return scrollScreen(args);
            } else if ("press_key".equals(name)) {
                return pressKey(args);
            } else if ("add_note".equals(name)) {
                return addNote(args);
            } else if ("list_notes".equals(name)) {
                return listNotes();
            } else if ("clear_notes".equals(name)) {
                return clearNotes(args);
            } else if ("save_memory".equals(name)) {
                return saveMemory(args);
            } else if ("list_memories".equals(name)) {
                return listMemories();
            } else if ("forget_memory".equals(name)) {
                return forgetMemory(args);
            } else if ("clear_memories".equals(name)) {
                return clearMemories(args);
            } else if ("search_history".equals(name)) {
                return searchHistory(args);
            } else if ("read_notifications".equals(name)) {
                return readNotifications(args);
            } else if ("reply_notification".equals(name)) {
                return replyNotification(args);
            } else if ("list_calendar_events".equals(name)) {
                return listCalendarEvents(args);
            } else if ("add_calendar_event".equals(name)) {
                return addCalendarEvent(args);
            } else if ("screen_control".equals(name)) {
                return screenControl(args);
            } else if ("set_brightness".equals(name)) {
                return setBrightness(args);
            } else if ("set_screen_timeout".equals(name)) {
                return setScreenTimeout(args);
            } else if ("set_auto_rotate".equals(name)) {
                return setAutoRotate(args);
            } else if ("toggle_wifi".equals(name)) {
                return toggleWifi(args);
            } else if ("toggle_bluetooth".equals(name)) {
                return toggleBluetooth(args);
            } else if ("set_dnd".equals(name)) {
                return setDnd(args);
            } else if ("add_routine".equals(name)) {
                return addRoutine(args);
            } else if ("list_routines".equals(name)) {
                return listRoutines();
            } else if ("remove_routine".equals(name)) {
                return removeRoutine(args);
            } else if ("save_macro".equals(name)) {
                return saveMacro(args);
            } else if ("run_macro".equals(name)) {
                return runMacro(args);
            } else if ("list_macros".equals(name)) {
                return listMacros();
            } else if ("delete_macro".equals(name)) {
                return deleteMacro(args);
            } else if ("read_sms".equals(name)) {
                return readSms(args);
            } else if ("update_calendar_event".equals(name)) {
                return updateCalendarEvent(args);
            } else if ("delete_calendar_event".equals(name)) {
                return deleteCalendarEvent(args);
            } else if ("list_alarms_timers".equals(name)) {
                return listAlarmsTimers();
            } else if ("cancel_alarm".equals(name)) {
                return cancelAlarm(args);
            } else if ("snooze_alarm".equals(name)) {
                return snoozeAlarm(args);
            } else if ("add_location_reminder".equals(name)) {
                return addLocationReminder(args);
            } else if ("list_location_reminders".equals(name)) {
                return listLocationReminders();
            } else if ("remove_location_reminder".equals(name)) {
                return removeLocationReminder(args);
            } else if ("read_call_log".equals(name)) {
                return readCallLog(args);
            } else if ("call_action".equals(name)) {
                return callAction(args);
            } else if ("tap_xy".equals(name)) {
                return tapXy(args, false);
            } else if ("long_press_xy".equals(name)) {
                return tapXy(args, true);
            } else if ("swipe".equals(name)) {
                return swipe(args);
            } else if ("wait_for_text".equals(name)) {
                return waitForText(args);
            } else if ("get_clipboard".equals(name)) {
                return getClipboard();
            } else if ("set_clipboard".equals(name)) {
                return setClipboard(args);
            } else if ("start_macro_recording".equals(name)) {
                return startMacroRecording(args);
            } else if ("stop_macro_recording".equals(name)) {
                return stopMacroRecording(args);
            } else if ("look_at_camera".equals(name)) {
                return lookAtCamera(args);
            } else if ("http_request".equals(name)) {
                return httpRequest(args);
            } else if ("list_recent_actions".equals(name)) {
                return listRecentActions(args);
            } else if ("save_journal".equals(name)) {
                return saveJournal(args);
            } else if ("list_journal".equals(name)) {
                return listJournal(args);
            } else if ("run_scene".equals(name)) {
                return runScene(args);
            } else if ("look_at_screen".equals(name)) {
                return lookAtScreen(args);
            } else if ("add_task".equals(name)) {
                return addTask(args);
            } else if ("list_tasks".equals(name)) {
                return listTasks(args);
            } else if ("complete_task".equals(name)) {
                return completeTask(args);
            } else if ("delete_task".equals(name)) {
                return deleteTask(args);
            } else if ("find_free_time".equals(name)) {
                return findFreeTime(args);
            } else if ("home_assistant".equals(name)) {
                return homeAssistant(args);
            } else if ("security_report".equals(name)) {
                return securityReport();
            }
            return error("unknown_tool", "ابزار ناشناخته: " + name);
        } catch (Throwable t) {
            return error("tool_error", "اجرای ابزار «" + name + "» ممکن نشد: "
                    + (t.getMessage() == null ? t.getClass().getSimpleName() : TextUtil.truncate(t.getMessage(), 120)));
        }
    }

    private static boolean isPrivateBlocked(String name) {
        return "read_notifications".equals(name) || "reply_notification".equals(name)
                || "read_sms".equals(name) || "read_call_log".equals(name)
                || "get_clipboard".equals(name);
    }

    private static boolean isVoicePinProtected(String name) {
        return "call_contact".equals(name) || "send_sms".equals(name)
                || "clear_memories".equals(name) || "clear_notes".equals(name)
                || "delete_macro".equals(name) || "run_macro".equals(name) || "remove_routine".equals(name)
                || "remove_location_reminder".equals(name) || "cancel_alarm".equals(name)
                || "http_request".equals(name) || "open_settings".equals(name)
                || "screen_control".equals(name) || "toggle_wifi".equals(name)
                || "toggle_bluetooth".equals(name) || "set_dnd".equals(name)
                || "set_brightness".equals(name) || "delete_calendar_event".equals(name)
                || "update_calendar_event".equals(name);
    }

    private static boolean isGuestBlocked(String name) {
        return "call_contact".equals(name) || "send_sms".equals(name)
                || "read_sms".equals(name) || "clear_memories".equals(name)
                || "clear_notes".equals(name) || "open_settings".equals(name)
                || "screen_control".equals(name) || "set_brightness".equals(name)
                || "set_screen_timeout".equals(name) || "set_auto_rotate".equals(name)
                || "toggle_wifi".equals(name) || "toggle_bluetooth".equals(name)
                || "set_dnd".equals(name) || "update_calendar_event".equals(name)
                || "delete_calendar_event".equals(name) || "add_routine".equals(name)
                || "remove_routine".equals(name) || "http_request".equals(name)
                || "cancel_alarm".equals(name) || "snooze_alarm".equals(name)
                || "remove_location_reminder".equals(name) || "run_scene".equals(name);
    }

    // ------------------------------------------------------------------
    // App control
    // ------------------------------------------------------------------

    private String openApp(JSONObject args) throws Exception {
        String appName = str(args, "app_name", "").trim();
        if (appName.isEmpty()) {
            return error("bad_args", "نام برنامه مشخص نیست.");
        }
        AppResolver.OpenResult r = AppResolver.openApp(ctx, appName);
        if (r.ok) {
            emit("📱 " + r.message, "info");
            return ok().put("success", true).put("opened", r.openedLabel).toString();
        }
        if (r.ambiguous) {
            JSONArray arr = new JSONArray();
            for (String c : r.candidates) {
                arr.put(c);
            }
            return errorJson("ambiguous_app", r.message).put("ambiguous", true).put("candidates", arr).toString();
        }
        return error("app_not_found", r.message);
    }

    // ------------------------------------------------------------------
    // Calls & SMS (with confirmation flow)
    // ------------------------------------------------------------------

    private String callContact(JSONObject args) throws Exception {
        String name = str(args, "name", "").trim();
        boolean confirmed = args.optBoolean("confirmed", false) || !prefs.isConfirmCalls();
        if (name.isEmpty()) {
            return error("bad_args", "نام مخاطب یا شماره تلفن مشخص نیست.");
        }
        if (TextUtil.isPhoneNumber(name)) {
            String number = TextUtil.normalizePhone(name);
            if (!confirmed) {
                return confirmation("شماره " + TextUtil.toPersianDigits(number), number,
                        "به شماره " + TextUtil.toPersianDigits(number) + " زنگ بزنم؟", "call_contact",
                        "اگر کاربر تأیید کرد، call_contact را با name=\"" + number + "\" و confirmed=true صدا بزن.");
            }
            return placeCall(number, TextUtil.toPersianDigits(number));
        }
        if (!Ui.has(ctx, Manifest.permission.READ_CONTACTS)) {
            return permissionRequired(Manifest.permission.READ_CONTACTS, "برای پیدا کردن مخاطب");
        }
        List<ContactsHelper.Contact> matches = ContactsHelper.find(ctx, name);
        if (matches.isEmpty()) {
            return error("contact_not_found", "مخاطبی با نام «" + TextUtil.truncate(name, 40) + "» پیدا نشد.");
        }
        ContactsHelper.Contact best = ContactsHelper.pickUnambiguousBest(matches);
        if (best == null) {
            return ambiguousContacts(matches);
        }
        if (!confirmed) {
            return confirmation(best.name, best.number,
                    "به " + best.name + " (" + TextUtil.toPersianDigits(best.number) + ") زنگ بزنم؟", "call_contact",
                    "اگر کاربر تأیید کرد، call_contact را با name=\"" + best.name + "\" و confirmed=true صدا بزن.");
        }
        return placeCall(best.number, best.name);
    }

    private String ambiguousContacts(List<ContactsHelper.Contact> matches) throws Exception {
        List<ContactsHelper.Contact> cands = ContactsHelper.plausibleCandidates(matches);
        JSONArray arr = new JSONArray();
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < cands.size() && i < 5; i++) {
            ContactsHelper.Contact c = cands.get(i);
            arr.put(new JSONObject().put("name", c.name).put("number", TextUtil.toPersianDigits(c.number)));
            if (i > 0) {
                names.append("، ");
            }
            names.append(c.name);
        }
        return errorJson("ambiguous_contact", "چند مخاطب پیدا شد؛ کدام را منظورت است؟")
                .put("ambiguous", true)
                .put("candidates", arr)
                .put("question", "چند مخاطب پیدا شد: " + names + ". کدوم رو منظورت بود؟")
                .toString();
    }

    private String confirmation(String displayName, String number, String question, String tool,
                                String nextStep) throws Exception {
        return new JSONObject()
                .put("needs_confirmation", true)
                .put("name", displayName)
                .put("number", number)
                .put("question", question)
                .put("next_step", nextStep)
                .toString();
    }

    private boolean requiresExplicitConfirmation(String name) {
        return "call_contact".equals(name) && prefs.isConfirmCalls()
                || "send_sms".equals(name) && prefs.isConfirmSms()
                || "reply_notification".equals(name)
                || "update_calendar_event".equals(name)
                || "delete_calendar_event".equals(name)
                || "remove_routine".equals(name)
                || "delete_macro".equals(name)
                || "run_macro".equals(name)
                || "cancel_alarm".equals(name)
                || "remove_location_reminder".equals(name)
                || "delete_task".equals(name)
                || "clear_notes".equals(name)
                || "clear_memories".equals(name)
                || "http_request".equals(name);
    }

    private synchronized String requireUserApproval(String name, JSONObject args) {
        if (!requiresExplicitConfirmation(name)) {
            return null;
        }
        String signature = approvalSignature(name, args);
        boolean fresh = !pendingApprovalAction.isEmpty()
                && System.currentTimeMillis() - pendingApprovalAt <= APPROVAL_TIMEOUT_MS;
        boolean sameAction = fresh
                && pendingApprovalAction.equals(name)
                && pendingApprovalSignature.equals(signature);

        if (args.optBoolean("confirmed", false) && sameAction && pendingApprovalGranted) {
            clearPendingApproval();
            return null;
        }

        if (!sameAction) {
            pendingApprovalAction = name;
            pendingApprovalSignature = signature;
            pendingApprovalAt = System.currentTimeMillis();
            pendingApprovalGranted = false;
        }
        return explicitConfirmation(name, args);
    }

    private String approvalSignature(String name, JSONObject args) {
        List<String> keys = new ArrayList<>();
        java.util.Iterator<String> iterator = args.keys();
        while (iterator.hasNext()) {
            String key = iterator.next();
            if (!"confirmed".equals(key) && !"voice_pin".equals(key)) {
                keys.add(key);
            }
        }
        java.util.Collections.sort(keys);
        StringBuilder signature = new StringBuilder(name);
        for (String key : keys) {
            signature.append('\n').append(key).append('=').append(String.valueOf(args.opt(key)));
        }
        return signature.toString();
    }

    private String explicitConfirmation(String name, JSONObject args) {
        String target = args.optString("title", "").trim();
        if (target.isEmpty()) target = args.optString("name", "").trim();
        if (target.isEmpty()) target = args.optString("query", "").trim();
        if (target.isEmpty()) target = args.optString("target", "").trim();
        if (target.isEmpty()) target = args.optString("recipient", "").trim();
        if (target.isEmpty()) target = args.optString("url", "").trim();

        if ("call_contact".equals(name) || "send_sms".equals(name)) {
            String spokenRecipient = "call_contact".equals(name)
                    ? args.optString("name", "").trim()
                    : args.optString("recipient", "").trim();
            if (TextUtil.isPhoneNumber(spokenRecipient)) {
                target = "شماره " + TextUtil.toPersianDigits(TextUtil.normalizePhone(spokenRecipient));
            } else if (!spokenRecipient.isEmpty() && Ui.has(ctx, Manifest.permission.READ_CONTACTS)) {
                try {
                    List<ContactsHelper.Contact> matches = ContactsHelper.find(ctx, spokenRecipient);
                    ContactsHelper.Contact best = ContactsHelper.pickUnambiguousBest(matches);
                    if (best != null) {
                        target = best.name + " (" + TextUtil.toPersianDigits(best.number) + ")";
                    } else if (!matches.isEmpty()) {
                        StringBuilder candidates = new StringBuilder("چند مخاطب: ");
                        int shown = Math.min(3, matches.size());
                        for (int i = 0; i < shown; i++) {
                            if (i > 0) candidates.append("، ");
                            ContactsHelper.Contact candidate = matches.get(i);
                            candidates.append(candidate.name).append(" ")
                                    .append(TextUtil.toPersianDigits(candidate.number));
                        }
                        target = candidates.toString();
                    }
                } catch (Exception ignored) {
                }
            }
        }

        String label;
        if ("reply_notification".equals(name)) label = "این پاسخ را ارسال کنم";
        else if ("call_contact".equals(name)) label = "با این مخاطب تماس بگیرم";
        else if ("send_sms".equals(name)) label = "این پیامک را ارسال کنم";
        else if ("update_calendar_event".equals(name)) label = "این رویداد را ویرایش کنم";
        else if ("delete_calendar_event".equals(name)) label = "این رویداد را حذف کنم";
        else if ("remove_routine".equals(name)) label = "این روتین را حذف کنم";
        else if ("delete_macro".equals(name)) label = "این ماکرو را حذف کنم";
        else if ("run_macro".equals(name)) label = "این ماکرو را اجرا کنم";
        else if ("cancel_alarm".equals(name)) label = "این آلارم یا تایمر را لغو کنم";
        else if ("remove_location_reminder".equals(name)) label = "این یادآوری مکانی را حذف کنم";
        else if ("clear_notes".equals(name)) label = "همه‌ی یادداشت‌ها را پاک کنم";
        else if ("clear_memories".equals(name)) label = "کل حافظه‌ی ذخیره‌شده را پاک کنم";
        else if ("http_request".equals(name)) label = "این درخواست را به سرویس بیرونی ارسال کنم";
        else if ("delete_task".equals(name)) label = "این کار را حذف کنم";
        else label = "این عملیات را انجام دهم";

        StringBuilder question = new StringBuilder(label);
        if (!target.isEmpty()) question.append(" («").append(TextUtil.truncate(target, 70)).append("»)");
        if ("reply_notification".equals(name) || "send_sms".equals(name)) {
            String message = args.optString("message", "").trim();
            if (!message.isEmpty()) question.append(": «").append(TextUtil.truncate(message, 140)).append("»");
        } else if ("run_macro".equals(name)) {
            ChatStore.Macro macro = notesStore.findMacro(target);
            if (macro != null && macro.stepsJson != null && !macro.stepsJson.trim().isEmpty()) {
                try {
                    question.append(" (")
                            .append(TextUtil.toPersianDigits(String.valueOf(new JSONArray(macro.stepsJson).length())))
                            .append(" مرحله‌ی ضبط‌شده)");
                } catch (Exception ignored) {
                }
            }
        } else if ("http_request".equals(name)) {
            String method = args.optString("method", "GET").trim().toUpperCase(Locale.ROOT);
            question.append(" (").append(method).append(")");
            String url = args.optString("url", "").trim();
            if (!url.isEmpty()) question.append(" ").append(TextUtil.truncate(url, 120));
            String body = args.optString("body", args.optString("data", "")).trim();
            if (!body.isEmpty()) question.append(" — داده: «").append(TextUtil.truncate(body, 180)).append("»");
        } else if ("update_calendar_event".equals(name)) {
            try {
                JSONObject details = new JSONObject(args.toString());
                details.remove("confirmed");
                details.remove("voice_pin");
                question.append(" — تغییرات: ").append(TextUtil.truncate(details.toString(), 240));
            } catch (Exception ignored) {
            }
        }
        question.append("؟");
        try {
            return new JSONObject()
                    .put("needs_confirmation", true)
                    .put("question", question.toString())
                    .put("next_step", "فقط اگر کاربر در پیام بعدی صریحاً پاسخ مثبت داد، همین ابزار را با همان آرگومان‌ها و confirmed=true دوباره فراخوانی کن. درخواست اولیه یا سکوت، تأیید محسوب نمی‌شود.")
                    .toString();
        } catch (Exception e) {
            return error("confirmation_required", "برای ادامه‌ی این عملیات باید ابتدا از کاربر تأیید صریح بگیری.");
        }
    }

    private String placeCall(String number, String displayName) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.CALL_PHONE)) {
            return permissionRequired(Manifest.permission.CALL_PHONE, "برای برقراری تماس");
        }
        try {
            Intent call = new Intent(Intent.ACTION_CALL);
            call.setData(Uri.fromParts("tel", number, null));
            call.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(call);
            emit("📞 در حال تماس با " + displayName, "info");
            return ok().put("success", true).put("calling", displayName)
                    .put("number", TextUtil.toPersianDigits(number)).toString();
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.CALL_PHONE, "برای برقراری تماس");
        } catch (Exception e) {
            return error("call_failed", "تماس برقرار نشد. شاید گوشی سیم‌کارت یا برنامه‌ی تلفن ندارد.");
        }
    }

    private String sendSms(JSONObject args) throws Exception {
        String recipient = str(args, "recipient", "").trim();
        String message = str(args, "message", "").trim();
        boolean confirmed = args.optBoolean("confirmed", false) || !prefs.isConfirmSms();
        if (recipient.isEmpty()) {
            return error("bad_args", "گیرنده‌ی پیامک مشخص نیست.");
        }
        if (message.isEmpty()) {
            return error("bad_args", "متن پیامک خالی است.");
        }
        String number;
        String display;
        if (TextUtil.isPhoneNumber(recipient)) {
            number = TextUtil.normalizePhone(recipient);
            display = "شماره " + TextUtil.toPersianDigits(number);
        } else {
            if (!Ui.has(ctx, Manifest.permission.READ_CONTACTS)) {
                return permissionRequired(Manifest.permission.READ_CONTACTS, "برای پیدا کردن مخاطب");
            }
            List<ContactsHelper.Contact> matches = ContactsHelper.find(ctx, recipient);
            if (matches.isEmpty()) {
                return error("contact_not_found", "مخاطبی با نام «" + TextUtil.truncate(recipient, 40) + "» پیدا نشد.");
            }
            ContactsHelper.Contact best = ContactsHelper.pickUnambiguousBest(matches);
            if (best == null) {
                return ambiguousContacts(matches);
            }
            number = best.number;
            display = best.name + " (" + TextUtil.toPersianDigits(best.number) + ")";
        }
        if (!confirmed) {
            String question = "برای " + display + " این پیامک رو بفرستم؟ «" + TextUtil.truncate(message, 160) + "»";
            return confirmation(display, number, question, "send_sms",
                    "اگر کاربر تأیید کرد، send_sms را با همان recipient و message و confirmed=true صدا بزن.");
        }
        if (!Ui.has(ctx, Manifest.permission.SEND_SMS)) {
            return permissionRequired(Manifest.permission.SEND_SMS, "برای ارسال پیامک");
        }
        try {
            SmsManager sms = SmsManager.getDefault();
            ArrayList<String> parts = sms.divideMessage(message);
            sms.sendMultipartTextMessage(number, null, parts, null, null);
            emit("✉️ پیامک به " + display + " ارسال شد", "info");
            return ok().put("success", true).put("recipient", display).put("message", message).toString();
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.SEND_SMS, "برای ارسال پیامک");
        } catch (Exception e) {
            return error("sms_failed", "ارسال پیامک ممکن نشد. شاید سیم‌کارت یا اعتبار پیامک وجود ندارد.");
        }
    }

    // ------------------------------------------------------------------
    // Web, links, settings, alarms
    // ------------------------------------------------------------------

    /**
     * Bilingual web search: runs the Persian query and its English equivalent in parallel
     * (both via Serper) and returns a merged, de-duplicated result list tagged with lang=fa/en.
     */
    private String webSearch(JSONObject args) throws Exception {
        if (!prefs.isWebSearchEnabled()) {
            return error("web_search_disabled", "جستجوی وب در تنظیمات غیرفعال است.");
        }
        String qFa = str(args, "query", "").trim();
        String qEn = str(args, "query_en", "").trim();
        if (qFa.isEmpty() && qEn.isEmpty()) {
            return error("bad_args", "عبارت جستجو خالی است.");
        }
        if (qFa.isEmpty()) {
            qFa = qEn;
        }
        if (qEn.isEmpty()) {
            qEn = qFa;
        }
        final String queryFa = qFa;
        final String queryEn = qEn;
        final boolean doEn = !queryEn.equalsIgnoreCase(queryFa);
        final String base = prefs.getBaseUrl();
        final String key = prefs.getApiKey();
        emit("🔎 جستجوی دو زبانه (فارسی + انگلیسی): «" + TextUtil.truncate(queryFa, 42) + "»", "info");

        final String[] faRaw = new String[1];
        final String[] faErr = new String[1];
        final String[] enRaw = new String[1];
        final String[] enErr = new String[1];

        Thread enThread = null;
        if (doEn) {
            enThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        enRaw[0] = AiClient.webSearch(base, key, queryEn, "en");
                    } catch (Throwable t) {
                        enErr[0] = t.getMessage() == null ? "خطا در جستجوی انگلیسی" : t.getMessage();
                    }
                }
            }, "hamyar-search-en");
            enThread.start();
        }
        try {
            faRaw[0] = AiClient.webSearch(base, key, queryFa, "fa");
        } catch (Throwable t) {
            faErr[0] = t.getMessage() == null ? "خطا در جستجوی فارسی" : t.getMessage();
        }
        if (enThread != null) {
            try {
                enThread.join(30000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (enRaw[0] == null && enErr[0] == null) {
                enErr[0] = "زمان جستجوی انگلیسی تمام شد.";
            }
        }

        JSONArray merged = new JSONArray();
        Set<String> seen = new HashSet<>();
        int faCount = appendSearchResults(faRaw[0], merged, seen, "fa", 6);
        int enCount = doEn ? appendSearchResults(enRaw[0], merged, seen, "en", 6) : 0;

        if (merged.length() == 0) {
            String msg = faErr[0] != null ? faErr[0]
                    : (enErr[0] != null ? enErr[0] : "نتیجه‌ای پیدا نشد.");
            return error("web_search_failed", msg);
        }
        JSONObject out = ok();
        out.put("query_fa", queryFa);
        out.put("query_en", doEn ? queryEn : "");
        out.put("count_fa", faCount);
        out.put("count_en", enCount);
        out.put("results", merged);
        if (faErr[0] != null) {
            out.put("note_fa", "جستجوی فارسی خطا داد: " + faErr[0]);
        }
        if (doEn && enErr[0] != null) {
            out.put("note_en", "جستجوی انگلیسی خطا داد: " + enErr[0]);
        }
        return out.toString();
    }

    private static int appendSearchResults(String raw, JSONArray merged, Set<String> seen,
                                            String lang, int max) throws Exception {
        if (raw == null || merged == null) {
            return 0;
        }
        JSONArray results = new JSONObject(raw).optJSONArray("results");
        if (results == null) {
            return 0;
        }
        int added = 0;
        for (int i = 0; i < results.length() && added < max; i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null) {
                continue;
            }
            String url = r.optString("url", "");
            String title = r.optString("title", "");
            String snippet = r.optString("snippet", "");
            String dedupeKey = url.isEmpty() ? (title + "|" + snippet) : url;
            if (!seen.add(dedupeKey)) {
                continue;
            }
            JSONObject item = new JSONObject();
            item.put("title", title);
            item.put("url", url);
            item.put("snippet", snippet);
            item.put("lang", lang);
            String date = r.optString("date", "");
            if (!date.isEmpty()) {
                item.put("date", date);
            }
            merged.put(item);
            added++;
        }
        return added;
    }

    private String openUrl(JSONObject args) throws Exception {
        String url = str(args, "url", "").trim();
        if (url.isEmpty()) {
            return error("bad_args", "نشانی اینترنتی خالی است.");
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            if (url.contains("://")) {
                return error("bad_args", "فقط نشانی‌های http یا https مجاز هستند.");
            }
            url = "https://" + url;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            emit("🌐 لینک در مرورگر باز شد", "info");
            return ok().put("success", true).toString();
        } catch (Exception e) {
            return error("open_url_failed", "مرورگری برای باز کردن لینک پیدا نشد.");
        }
    }

    /** Opens a Google/YouTube search results page directly in the phone's browser. */
    private String openSearch(JSONObject args) throws Exception {
        String query = str(args, "query", "").trim();
        String engine = str(args, "engine", "google").trim().toLowerCase();
        if (query.isEmpty()) {
            return error("bad_args", "عبارت جستجو خالی است.");
        }
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");
            boolean youtube = "youtube".equals(engine);
            String url = youtube
                    ? "https://www.youtube.com/results?search_query=" + encoded
                    : "https://www.google.com/search?q=" + encoded;
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            emit("🌐 جستجوی " + (youtube ? "یوتیوب" : "گوگل") + ": «" + TextUtil.truncate(query, 45) + "»", "info");
            return ok().put("success", true).put("engine", youtube ? "youtube" : "google").put("url", url)
                    .put("note", "صفحه‌ی نتایج در مرورگر باز شد؛ حالا با read_screen صفحه را بخوان و مراحل را ادامه بده.").toString();
        } catch (Exception e) {
            return error("open_search_failed", "مرورگری برای باز کردن جستجو پیدا نشد.");
        }
    }

    /** Asks the phone's default music app to start playing a song/artist directly. */
    private String playMusic(JSONObject args) throws Exception {
        String query = str(args, "query", "").trim();
        if (query.isEmpty()) {
            return error("bad_args", "نام آهنگ یا خواننده مشخص نیست.");
        }
        try {
            Intent i = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
            i.putExtra(SearchManager.QUERY, query);
            i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(ctx.getPackageManager()) == null) {
                return error("play_music_unavailable",
                        "برنامه‌ی موسیقی گوشی از پخش مستقیم با نام پشتیبانی نمی‌کند؛ با open_search در یوتیوب یا گوگل جستجو کن و از طریق صفحه ادامه بده.");
            }
            ctx.startActivity(i);
            emit("🎵 درخواست پخش: «" + TextUtil.truncate(query, 45) + "»", "info");
            return ok().put("success", true).put("query", query)
                    .put("note", "درخواست پخش به برنامه‌ی موسیقی پیش‌فرض ارسال شد؛ اگر مطمئن نیستی پخش شده، با read_screen صفحه را بررسی کن.").toString();
        } catch (Exception e) {
            return error("play_music_failed", "پخش موسیقی ممکن نشد؛ با open_search و ابزارهای صفحه ادامه بده.");
        }
    }

    private String openSettings(JSONObject args) throws Exception {
        String section = str(args, "section", "settings").toLowerCase();
        String action;
        String label;
        switch (section) {
            case "wifi":
                action = Settings.ACTION_WIFI_SETTINGS;
                label = "وای‌فای";
                break;
            case "bluetooth":
                action = Settings.ACTION_BLUETOOTH_SETTINGS;
                label = "بلوتوث";
                break;
            case "data":
                action = Settings.ACTION_DATA_ROAMING_SETTINGS;
                label = "داده‌ی همراه";
                break;
            case "airplane":
                action = Settings.ACTION_AIRPLANE_MODE_SETTINGS;
                label = "حالت پرواز";
                break;
            case "sound":
                action = Settings.ACTION_SOUND_SETTINGS;
                label = "صدا";
                break;
            case "dnd":
                action = Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS;
                label = "دسترسی مزاحم نشوید";
                break;
            case "display":
                action = Settings.ACTION_DISPLAY_SETTINGS;
                label = "نمایش";
                break;
            case "battery":
                action = Settings.ACTION_BATTERY_SAVER_SETTINGS;
                label = "باتری";
                break;
            case "location":
                action = Settings.ACTION_LOCATION_SOURCE_SETTINGS;
                label = "موقعیت مکانی";
                break;
            case "security":
                action = Settings.ACTION_SECURITY_SETTINGS;
                label = "امنیت";
                break;
            case "accessibility":
                action = Settings.ACTION_ACCESSIBILITY_SETTINGS;
                label = "دسترسی‌ها";
                break;
            case "notification_access":
                action = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS;
                label = "دسترسی اعلان‌ها";
                break;
            case "write_settings":
                action = Settings.ACTION_MANAGE_WRITE_SETTINGS;
                label = "تغییر تنظیمات سیستم";
                break;
            case "apps":
                action = Settings.ACTION_APPLICATION_SETTINGS;
                label = "برنامه‌ها";
                break;
            default:
                action = Settings.ACTION_SETTINGS;
                label = "تنظیمات";
                break;
        }
        try {
            Intent i;
            if ("write_settings".equals(section)) {
                i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:" + ctx.getPackageName()));
            } else {
                i = new Intent(action);
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            emit("⚙️ بخش «" + label + "» در تنظیمات باز شد", "info");
            return ok().put("success", true).put("section", section).toString();
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Settings.ACTION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                emit("⚙️ تنظیمات باز شد", "info");
                return ok().put("success", true).put("section", "settings").toString();
            } catch (Exception e2) {
                return error("settings_failed", "باز کردن تنظیمات ممکن نشد.");
            }
        }
    }

    private String setAlarm(JSONObject args) throws Exception {
        int hour = args.optInt("hour", -1);
        int minute = args.optInt("minute", -1);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return error("bad_args", "ساعت یا دقیقه‌ی زنگ نامعتبر است.");
        }
        String label = str(args, "label", "").trim();
        if (label.isEmpty()) {
            label = "زنگ همیار";
        }
        try {
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, hour);
            cal.set(Calendar.MINUTE, minute);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            if (cal.getTimeInMillis() <= System.currentTimeMillis()) {
                cal.add(Calendar.DAY_OF_YEAR, 1);
            }
            long id = notesStore.addAlarm("alarm", label, cal.getTimeInMillis());
            if (id < 0) {
                return error("alarm_failed", "ذخیره‌ی زنگ ممکن نشد.");
            }
            ChatStore.AlarmItem a = new ChatStore.AlarmItem();
            a.id = id;
            a.kind = "alarm";
            a.label = label;
            a.triggerAt = cal.getTimeInMillis();
            a.active = true;
            AlarmScheduler.schedule(ctx, a);
            String hhmm = TextUtil.toPersianDigits(TextUtil.pad2(hour) + ":" + TextUtil.pad2(minute));
            emit("⏰ زنگ برای ساعت " + hhmm + " تنظیم شد", "info");
            return ok().put("success", true).put("id", id).put("time", hhmm)
                    .put("date", TextUtil.jalaliDateFa(cal.getTimeInMillis())).toString();
        } catch (Exception e) {
            return error("alarm_failed", "تنظیم زنگ ممکن نشد.");
        }
    }

    private String setTimer(JSONObject args) throws Exception {
        int seconds = args.optInt("seconds", -1);
        if (seconds < 1 || seconds > 86400) {
            return error("bad_args", "مدت تایمر باید بین ۱ ثانیه تا ۲۴ ساعت باشد.");
        }
        String label = str(args, "label", "").trim();
        if (label.isEmpty()) {
            label = "تایمر همیار";
        }
        try {
            long when = System.currentTimeMillis() + seconds * 1000L;
            long id = notesStore.addAlarm("timer", label, when);
            if (id < 0) {
                return error("timer_failed", "ذخیره‌ی تایمر ممکن نشد.");
            }
            ChatStore.AlarmItem a = new ChatStore.AlarmItem();
            a.id = id;
            a.kind = "timer";
            a.label = label;
            a.triggerAt = when;
            a.active = true;
            AlarmScheduler.schedule(ctx, a);
            emit("⏱️ تایمر " + durationFa(seconds) + " تنظیم شد", "info");
            return ok().put("success", true).put("id", id).put("seconds", seconds).toString();
        } catch (Exception e) {
            return error("timer_failed", "تنظیم تایمر ممکن نشد.");
        }
    }

    private static String durationFa(int seconds) {
        if (seconds < 60) {
            return TextUtil.toPersianDigits(String.valueOf(seconds)) + " ثانیه";
        }
        if (seconds % 60 == 0) {
            return TextUtil.toPersianDigits(String.valueOf(seconds / 60)) + " دقیقه";
        }
        return TextUtil.toPersianDigits(String.valueOf(seconds / 60)) + " دقیقه و "
                + TextUtil.toPersianDigits(String.valueOf(seconds % 60)) + " ثانیه";
    }

    // ------------------------------------------------------------------
    // Device status, volume, media, flashlight
    // ------------------------------------------------------------------

    private String deviceStatus() throws Exception {
        long now = System.currentTimeMillis();
        JSONObject out = ok();
        out.put("time", TextUtil.timeFa(now));
        out.put("jalali_date", TextUtil.jalaliLongFa(now));
        out.put("jalali_numeric", TextUtil.jalaliDateFa(now));
        out.put("battery", batteryJson());
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
            JSONObject net = new JSONObject();
            net.put("connected", info != null && info.isConnected());
            net.put("type", info == null ? "none" : String.valueOf(info.getTypeName()));
            out.put("network", net);
        } catch (Exception ignored) {
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                JSONObject vol = new JSONObject();
                vol.put("media", am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)));
                vol.put("ring", am.getStreamVolume(AudioManager.STREAM_RING) * 100 / Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_RING)));
                vol.put("alarm", am.getStreamVolume(AudioManager.STREAM_ALARM) * 100 / Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_ALARM)));
                out.put("volume_percent", vol);
            }
        } catch (Exception ignored) {
        }
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            long free = stat.getAvailableBytes();
            long total = stat.getTotalBytes();
            JSONObject storage = new JSONObject();
            storage.put("free_mb", free / (1024 * 1024));
            storage.put("total_mb", total / (1024 * 1024));
            out.put("storage", storage);
        } catch (Exception ignored) {
        }
        try {
            out.put("screen_on", SystemControls.isScreenInteractive(ctx));
        } catch (Exception ignored) {
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            JSONObject display = new JSONObject();
            int bright = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 0);
            display.put("brightness_percent", Math.max(0, Math.min(100, Math.round(bright * 100f / 255f))));
            display.put("auto_brightness", Settings.System.getInt(cr,
                    Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC);
            display.put("auto_rotate", Settings.System.getInt(cr,
                    Settings.System.ACCELEROMETER_ROTATION, 0) != 0);
            display.put("screen_timeout_seconds",
                    Settings.System.getInt(cr, Settings.System.SCREEN_OFF_TIMEOUT, 30000) / 1000);
            out.put("display", display);
        } catch (Exception ignored) {
        }
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                out.put("wifi_enabled", wm.isWifiEnabled());
                out.put("wifi_connected", wm.getConnectionInfo() != null
                        && wm.getConnectionInfo().getNetworkId() != -1);
            }
        } catch (Exception ignored) {
        }
        try {
            BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
            if (ba != null && (!Ui.requiresBluetoothConnectPermission(ctx)
                    || Ui.has(ctx, Manifest.permission.BLUETOOTH_CONNECT))) {
                out.put("bluetooth_enabled", ba.isEnabled());
            } else if (ba != null) {
                out.put("bluetooth_permission_required", true);
            }
        } catch (Exception ignored) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    int filter = nm.getCurrentInterruptionFilter();
                    String mode;
                    if (filter == NotificationManager.INTERRUPTION_FILTER_NONE) {
                        mode = "silent";
                    } else if (filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) {
                        mode = "priority";
                    } else if (filter == NotificationManager.INTERRUPTION_FILTER_ALARMS) {
                        mode = "alarms";
                    } else {
                        mode = "off";
                    }
                    out.put("dnd_mode", mode);
                }
            }
        } catch (Exception ignored) {
        }
        try {
            JSONObject access = new JSONObject();
            access.put("device_admin", SystemControls.isDeviceAdminActive(ctx));
            access.put("write_settings", SystemControls.isWriteSettingsEnabled(ctx));
            access.put("dnd_access", SystemControls.isDndAccessEnabled(ctx));
            access.put("accessibility", Ui.isAccessibilityEnabled(ctx));
            out.put("system_access", access);
        } catch (Exception ignored) {
        }
        return out.toString();
    }

    private JSONObject batteryJson() {
        JSONObject b = new JSONObject();
        try {
            Intent battery = ctx.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery != null) {
                int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
                int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
                boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                b.put("percent", pct);
                b.put("charging", charging);
            }
        } catch (Exception ignored) {
        }
        return b;
    }

    private String setVolume(JSONObject args) throws Exception {
        int level = args.optInt("level", -1);
        if (level < 0) {
            return error("bad_args", "سطح صدا مشخص نیست.");
        }
        level = Math.max(0, Math.min(100, level));
        String streamName = str(args, "stream", "media").toLowerCase();
        int stream;
        if ("ring".equals(streamName)) {
            stream = AudioManager.STREAM_RING;
        } else if ("alarm".equals(streamName)) {
            stream = AudioManager.STREAM_ALARM;
        } else {
            stream = AudioManager.STREAM_MUSIC;
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return error("volume_failed", "سرویس صدا در دسترس نیست.");
            }
            int max = am.getStreamMaxVolume(stream);
            int target = Math.round(max * level / 100f);
            am.setStreamVolume(stream, target, 0);
            emit("🔊 صدا روی " + TextUtil.toPersianDigits(String.valueOf(level)) + "٪ تنظیم شد", "info");
            return ok().put("success", true).put("level", level).toString();
        } catch (SecurityException e) {
            return error("volume_failed", "تغییر این نوع صدا نیاز به دسترسی «مزاحم نشوید» دارد. از تنظیمات گوشی امتحان کن.");
        } catch (Exception e) {
            return error("volume_failed", "تنظیم صدا ممکن نشد.");
        }
    }

    private String mediaControl(JSONObject args) throws Exception {
        String action = str(args, "action", "play_pause").toLowerCase();
        int keyCode;
        if ("next".equals(action)) {
            keyCode = KeyEvent.KEYCODE_MEDIA_NEXT;
        } else if ("previous".equals(action)) {
            keyCode = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        } else {
            keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        }
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return error("media_failed", "سرویس صدا در دسترس نیست.");
            }
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
            emit("⏯️ فرمان رسانه ارسال شد", "info");
            return ok().put("success", true).put("note", "اگر پخش‌کننده‌ای فعال باشد اعمال می‌شود.").toString();
        } catch (Exception e) {
            return error("media_failed", "ارسال فرمان رسانه ممکن نشد.");
        }
    }

    private String toggleFlashlight(JSONObject args) throws Exception {
        boolean on = args.optBoolean("on", true);
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) {
                return error("flashlight_failed", "دوربین در دسترس نیست.");
            }
            String flashId = null;
            for (String id : cm.getCameraIdList()) {
                Boolean hasFlash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (hasFlash != null && hasFlash) {
                    flashId = id;
                    break;
                }
            }
            if (flashId == null) {
                return error("flashlight_failed", "این گوشی چراغ‌قوه ندارد.");
            }
            cm.setTorchMode(flashId, on);
            emit(on ? "🔦 چراغ‌قوه روشن شد" : "🔦 چراغ‌قوه خاموش شد", "info");
            return ok().put("success", true).put("on", on).toString();
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.CAMERA, "برای روشن کردن چراغ‌قوه");
        } catch (Exception e) {
            return error("flashlight_failed", "تغییر چراغ‌قوه ممکن نشد. شاید برنامه‌ی دوربین باز است.");
        }
    }

    // ------------------------------------------------------------------
    // Accessibility / screen-control tools
    // ------------------------------------------------------------------

    private String clickText(JSONObject args) throws Exception {
        String text = str(args, "text", "").trim();
        if (text.isEmpty()) {
            return error("bad_args", "متن عنصر برای کلیک مشخص نیست.");
        }
        JSONObject r = AssistantAccessibilityService.clickText(text);
        if (r.optBoolean("success", false)) {
            emit("👆 کلیک روی «" + TextUtil.truncate(r.optString("clicked", text), 32) + "»", "info");
        }
        return r.toString();
    }

    private String typeText(JSONObject args) throws Exception {
        String text = str(args, "text", "");
        JSONObject r = AssistantAccessibilityService.typeText(text);
        if (r.optBoolean("success", false)) {
            emit("⌨️ متن وارد شد", "info");
        }
        return r.toString();
    }

    private String scrollScreen(JSONObject args) throws Exception {
        String dir = str(args, "direction", "down");
        JSONObject r = AssistantAccessibilityService.scrollScreen(dir);
        if (r.optBoolean("success", false)) {
            emit("↕️ صفحه اسکرول شد", "info");
        }
        return r.toString();
    }

    private String pressKey(JSONObject args) throws Exception {
        String key = str(args, "key", "");
        JSONObject r = AssistantAccessibilityService.pressKey(key);
        if (r.optBoolean("success", false)) {
            emit("🔘 " + r.optString("message", "کلید زده شد"), "info");
        }
        return r.toString();
    }

    // ------------------------------------------------------------------
    // Local voice notes ("یادداشت کن...")
    // ------------------------------------------------------------------

    private String addNote(JSONObject args) throws Exception {
        String text = str(args, "text", "").trim();
        if (text.isEmpty()) {
            return error("bad_args", "متن یادداشت خالی است.");
        }
        text = TextUtil.truncate(text, 500);
        long id = notesStore.addNote(text);
        emit("📝 یادداشت ذخیره شد", "info");
        return ok().put("success", true).put("id", id).put("text", text).toString();
    }

    private String listNotes() throws Exception {
        List<ChatStore.Note> notes = notesStore.listNotes(20);
        JSONArray arr = new JSONArray();
        for (ChatStore.Note n : notes) {
            arr.put(new JSONObject()
                    .put("id", n.id)
                    .put("text", n.text)
                    .put("date", TextUtil.jalaliDateFa(n.createdAt) + " " + TextUtil.timeFa(n.createdAt)));
        }
        JSONObject out = ok();
        out.put("count", notes.size());
        out.put("notes", arr);
        if (notes.isEmpty()) {
            out.put("message", "هیچ یادداشتی ذخیره نشده است.");
        }
        return out.toString();
    }

    private String clearNotes(JSONObject args) throws Exception {
        boolean confirmed = args.optBoolean("confirmed", false);
        int count = notesStore.countNotes();
        if (count == 0) {
            return ok().put("count", 0).put("message", "یادداشتی برای پاک کردن وجود ندارد.").toString();
        }
        if (!confirmed) {
            return new JSONObject()
                    .put("needs_confirmation", true)
                    .put("count", count)
                    .put("question", "همه‌ی " + TextUtil.toPersianDigits(String.valueOf(count)) + " یادداشت پاک بشن؟")
                    .put("next_step", "اگر کاربر تأیید کرد، clear_notes را با confirmed=true صدا بزن.")
                    .toString();
        }
        int deleted = notesStore.clearNotes();
        emit("🗑️ " + TextUtil.toPersianDigits(String.valueOf(deleted)) + " یادداشت پاک شد", "info");
        return ok().put("success", true).put("deleted", deleted).toString();
    }

    // ------------------------------------------------------------------
    // Long-term memory, history search, notifications, calendar
    // ------------------------------------------------------------------

    private String saveMemory(JSONObject args) throws Exception {
        String fact = str(args, "fact", "").trim();
        if (fact.isEmpty()) {
            return error("bad_args", "متن حافظه خالی است.");
        }
        String category = str(args, "category", "general").trim();
        long id = notesStore.saveMemory(fact, category);
        if (id < 0) {
            return error("memory_failed", "ذخیره‌ی حافظه ممکن نشد.");
        }
        emit("🧠 یادم موند: «" + TextUtil.truncate(fact, 48) + "»", "info");
        return ok().put("success", true).put("id", id).put("fact", fact).toString();
    }

    private String listMemories() throws Exception {
        List<ChatStore.Memory> list = notesStore.listMemories(60);
        JSONArray arr = new JSONArray();
        for (ChatStore.Memory m : list) {
            arr.put(new JSONObject().put("id", m.id).put("fact", m.content).put("category", m.category));
        }
        JSONObject out = ok();
        out.put("count", list.size());
        out.put("memories", arr);
        if (list.isEmpty()) {
            out.put("message", "هنوز چیزی در حافظه‌ی بلندمدت ذخیره نشده است.");
        }
        return out.toString();
    }

    private String forgetMemory(JSONObject args) throws Exception {
        String query = str(args, "query", "").trim();
        if (query.isEmpty()) {
            return error("bad_args", "مشخص کن کدام حافظه پاک شود (متن یا موضوع آن).");
        }
        int deleted = notesStore.forgetMemories(query);
        if (deleted == 0) {
            return error("memory_not_found", "حافظه‌ای با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        emit("🧠 " + TextUtil.toPersianDigits(String.valueOf(deleted)) + " مورد از حافظه پاک شد", "info");
        return ok().put("success", true).put("deleted", deleted).toString();
    }

    private String clearMemories(JSONObject args) throws Exception {
        boolean confirmed = args.optBoolean("confirmed", false);
        int count = notesStore.countMemories();
        if (count == 0) {
            return ok().put("count", 0).put("message", "حافظه‌ی بلندمدت خالی است.").toString();
        }
        if (!confirmed) {
            return new JSONObject()
                    .put("needs_confirmation", true)
                    .put("count", count)
                    .put("question", "همه‌ی " + TextUtil.toPersianDigits(String.valueOf(count)) + " مورد حافظه‌ی بلندمدت پاک بشه؟")
                    .put("next_step", "اگر کاربر تأیید کرد، clear_memories را با confirmed=true صدا بزن.")
                    .toString();
        }
        int deleted = notesStore.clearMemories();
        emit("🧠 حافظه‌ی بلندمدت پاک شد", "info");
        return ok().put("success", true).put("deleted", deleted).toString();
    }

    private String searchHistory(JSONObject args) throws Exception {
        String query = str(args, "query", "").trim();
        if (query.isEmpty()) {
            return error("bad_args", "عبارت جستجو در تاریخچه خالی است.");
        }
        JSONArray chat = new JSONArray();
        List<Message> msgs = notesStore.searchMessages(query, 8);
        if (msgs.isEmpty()) {
            msgs = notesStore.searchMessagesTokens(searchTokens(query), 8);
        }
        for (Message m : msgs) {
            chat.put(new JSONObject()
                    .put("role", m.role)
                    .put("text", TextUtil.truncate(m.content, 400))
                    .put("date", TextUtil.jalaliDateFa(m.createdAt) + " " + TextUtil.timeFa(m.createdAt)));
        }
        String qNorm = TextUtil.normalizeFa(query);
        List<String> tokens = searchTokens(query);
        JSONArray notes = new JSONArray();
        for (ChatStore.Note n : notesStore.listNotes(50)) {
            String nt = TextUtil.normalizeFa(n.text);
            if (nt.contains(qNorm) || matchesAnyToken(nt, tokens)) {
                notes.put(new JSONObject().put("text", n.text).put("date", TextUtil.jalaliDateFa(n.createdAt)));
            }
        }
        JSONArray memories = new JSONArray();
        for (ChatStore.Memory m : notesStore.listMemories(80)) {
            String mt = TextUtil.normalizeFa(m.content + " " + m.category);
            if (mt.contains(qNorm) || matchesAnyToken(mt, tokens)) {
                memories.put(new JSONObject().put("fact", m.content).put("category", m.category));
            }
        }
        JSONObject out = ok();
        out.put("query", query);
        out.put("chat_messages", chat);
        out.put("notes", notes);
        out.put("memories", memories);
        if (chat.length() == 0 && notes.length() == 0 && memories.length() == 0) {
            out.put("message", "چیزی درباره‌ی «" + TextUtil.truncate(query, 40) + "» در تاریخچه، یادداشت‌ها یا حافظه پیدا نشد.");
        }
        return out.toString();
    }

    private String notificationAccessError() throws Exception {
        return errorJson("permission_required",
                "دسترسی «خواندن اعلان‌ها» فعال نیست. کاربر باید از تنظیمات همیار > دسترسی‌ها > «دسترسی اعلان‌ها» یا تنظیمات اندروید > Notification access، همیار را روشن کند.")
                .put("permission", "notification_access").toString();
    }

    private String readNotifications(JSONObject args) throws Exception {
        if (!Ui.isNotificationAccessEnabled(ctx)) {
            return notificationAccessError();
        }
        int count = Math.max(1, Math.min(15, args.optInt("count", 8)));
        List<NotificationCenter.Item> list = NotificationCenter.recent(count);
        JSONArray arr = new JSONArray();
        for (NotificationCenter.Item item : list) {
            arr.put(new JSONObject()
                    .put("app", item.appLabel)
                    .put("title", item.title)
                    .put("text", item.text)
                    .put("time", TextUtil.timeFa(item.postedAt))
                    .put("can_reply", item.hasReply));
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("notifications", arr);
        if (arr.length() == 0) {
            out.put("message", "اعلان فعالی پیدا نشد. شاید کاربر اعلان‌ها را پاک کرده یا برنامه‌ای اعلان نداده است.");
        }
        return out.toString();
    }

    private String replyNotification(JSONObject args) throws Exception {
        if (!Ui.isNotificationAccessEnabled(ctx)) {
            return notificationAccessError();
        }
        String target = str(args, "target", "").trim();
        String message = str(args, "message", "").trim();
        if (message.isEmpty()) {
            return error("bad_args", "متن پاسخ خالی است.");
        }
        NotificationCenter.Item item = NotificationCenter.findReplyTarget(target, true);
        if (item == null) {
            NotificationCenter.Item any = NotificationCenter.findReplyTarget(target, false);
            if (any != null) {
                return error("reply_unavailable", "اعلان «" + any.appLabel + "» قابلیت پاسخ سریع ندارد؛ از دسترسی کامل استفاده کن یا برنامه را باز کن.");
            }
            return error("notification_not_found", "اعلان قابل‌پاسخی از «" + TextUtil.truncate(target, 40) + "» پیدا نشد. اول read_notifications را صدا بزن.");
        }
        boolean sent = NotificationCenter.sendReply(ctx, item, message);
        if (!sent) {
            return error("reply_failed", "ارسال پاسخ سریع ممکن نشد؛ شاید اعلان دیگر فعال نیست.");
        }
        emit("↩️ پاسخ سریع به " + item.appLabel + (item.title.isEmpty() ? "" : " — " + TextUtil.truncate(item.title, 30)) + " ارسال شد", "info");
        return ok().put("success", true).put("app", item.appLabel).put("to", item.title).put("message", message).toString();
    }

    private String listCalendarEvents(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.READ_CALENDAR)) {
            return permissionRequired(Manifest.permission.READ_CALENDAR, "برای خواندن تقویم");
        }
        String range = str(args, "range", "today").trim().toLowerCase();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long dayStart = cal.getTimeInMillis();
        long start;
        long end;
        String rangeFa;
        if ("tomorrow".equals(range)) {
            start = dayStart + 24L * 3600L * 1000L;
            end = start + 24L * 3600L * 1000L;
            rangeFa = "فردا";
        } else if ("week".equals(range)) {
            start = dayStart;
            end = dayStart + 7L * 24L * 3600L * 1000L;
            rangeFa = "هفته‌ی پیش‌رو";
        } else {
            start = dayStart;
            end = dayStart + 24L * 3600L * 1000L;
            rangeFa = "امروز";
        }
        JSONArray events = new JSONArray();
        Cursor c = null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            c = cr.query(CalendarContract.Events.CONTENT_URI,
                    new String[]{CalendarContract.Events._ID, CalendarContract.Events.TITLE,
                            CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
                            CalendarContract.Events.ALL_DAY, CalendarContract.Events.EVENT_LOCATION},
                    CalendarContract.Events.DELETED + " = 0 AND " + CalendarContract.Events.DTSTART + " >= ? AND "
                            + CalendarContract.Events.DTSTART + " <= ?",
                    new String[]{String.valueOf(start), String.valueOf(end)},
                    CalendarContract.Events.DTSTART + " ASC");
            if (c != null) {
                while (c.moveToNext() && events.length() < 30) {
                    long dtStart = c.getLong(2);
                    long dtEnd = c.isNull(3) ? dtStart : c.getLong(3);
                    boolean allDay = c.getInt(4) != 0;
                    String title = c.getString(1) == null ? "(بدون عنوان)" : c.getString(1);
                    String location = c.isNull(5) ? "" : c.getString(5);
                    String when = allDay
                            ? TextUtil.jalaliDateFa(dtStart) + " (تمام‌روز)"
                            : TextUtil.jalaliDateFa(dtStart) + " ساعت " + TextUtil.timeFa(dtStart) + " تا " + TextUtil.timeFa(dtEnd);
                    JSONObject ev = new JSONObject();
                    ev.put("title", title);
                    ev.put("when", when);
                    ev.put("all_day", allDay);
                    if (!location.isEmpty()) {
                        ev.put("location", location);
                    }
                    events.put(ev);
                }
            }
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.READ_CALENDAR, "برای خواندن تقویم");
        } catch (Exception e) {
            return error("calendar_failed", "خواندن تقویم ممکن نشد: " + TextUtil.truncate(String.valueOf(e.getMessage()), 80));
        } finally {
            if (c != null) {
                c.close();
            }
        }
        JSONObject out = ok();
        out.put("range", rangeFa);
        out.put("count", events.length());
        out.put("events", events);
        if (events.length() == 0) {
            out.put("message", "در تقویم برای " + rangeFa + " رویدادی ثبت نشده است.");
        }
        return out.toString();
    }

    private String addCalendarEvent(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.WRITE_CALENDAR) || !Ui.has(ctx, Manifest.permission.READ_CALENDAR)) {
            return permissionRequired(Ui.has(ctx, Manifest.permission.READ_CALENDAR)
                    ? Manifest.permission.WRITE_CALENDAR : Manifest.permission.READ_CALENDAR, "برای ثبت رویداد در تقویم");
        }
        String title = str(args, "title", "").trim();
        String startText = str(args, "start", "").trim().replace('T', ' ').replace('/', '-');
        if (startText.length() == 16) {
            startText = startText + ":00";
        }
        if (title.isEmpty() || startText.isEmpty()) {
            return error("bad_args", "عنوان رویداد و زمان شروع لازم است.");
        }
        Date date;
        try {
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            fmt.setLenient(false);
            date = fmt.parse(startText);
        } catch (Exception e) {
            return error("bad_args", "زمان شروع باید به شکل YYYY-MM-DD HH:MM باشد (مثلاً 2026-12-20 16:30).");
        }
        int duration = Math.max(5, Math.min(1440, args.optInt("duration_minutes", 60)));
        long startMs = date.getTime();
        long endMs = startMs + duration * 60000L;
        String location = str(args, "location", "").trim();
        Long calendarId = null;
        Cursor c = null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            c = cr.query(CalendarContract.Calendars.CONTENT_URI,
                    new String[]{CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                            CalendarContract.Calendars.VISIBLE},
                    CalendarContract.Calendars.VISIBLE + " = 1 AND " + CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL + " >= ?",
                    new String[]{String.valueOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR)}, null);
            if (c != null && c.moveToFirst()) {
                calendarId = c.getLong(0);
            }
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.WRITE_CALENDAR, "برای ثبت رویداد در تقویم");
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        if (calendarId == null) {
            return error("calendar_not_found", "تقویم قابل‌نوشتنی روی گوشی پیدا نشد. یک حساب تقویم اضافه کن یا از برنامه‌ی تقویم استفاده کن.");
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(CalendarContract.Events.CALENDAR_ID, calendarId);
            cv.put(CalendarContract.Events.TITLE, TextUtil.truncate(title, 150));
            cv.put(CalendarContract.Events.DTSTART, startMs);
            cv.put(CalendarContract.Events.DTEND, endMs);
            cv.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
            cv.put(CalendarContract.Events.ALL_DAY, 0);
            cv.put(CalendarContract.Events.HAS_ALARM, 1);
            if (!location.isEmpty()) {
                cv.put(CalendarContract.Events.EVENT_LOCATION, TextUtil.truncate(location, 120));
            }
            Uri uri = cr.insert(CalendarContract.Events.CONTENT_URI, cv);
            if (uri == null) {
                return error("calendar_failed", "ثبت رویداد در تقویم ممکن نشد.");
            }
            try {
                long eventId = Long.parseLong(uri.getLastPathSegment());
                ContentValues rem = new ContentValues();
                rem.put(CalendarContract.Reminders.EVENT_ID, eventId);
                rem.put(CalendarContract.Reminders.MINUTES, 10);
                rem.put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT);
                cr.insert(CalendarContract.Reminders.CONTENT_URI, rem);
            } catch (Exception ignored) {
            }
            String whenFa = TextUtil.jalaliDateFa(startMs) + " ساعت " + TextUtil.timeFa(startMs);
            emit("📅 رویداد «" + TextUtil.truncate(title, 40) + "» برای " + whenFa + " ثبت شد", "info");
            return ok().put("success", true).put("title", title).put("when", whenFa).toString();
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.WRITE_CALENDAR, "برای ثبت رویداد در تقویم");
        } catch (Exception e) {
            return error("calendar_failed", "ثبت رویداد ممکن نشد.");
        }
    }

    // ------------------------------------------------------------------
    // Full system control: screen power, brightness, radios, DND, rotation
    // ------------------------------------------------------------------

    private String screenControl(JSONObject args) throws Exception {
        boolean on = args.optBoolean("on", true);
        if (on) {
            boolean ok = SystemControls.turnScreenOn(ctx);
            if (!ok) {
                return error("screen_failed", "روشن کردن صفحه ممکن نشد.");
            }
            emit("💡 صفحه روشن شد", "info");
            return ok().put("success", true).put("screen_on", true).put("message", "صفحه روشن شد.").toString();
        }

        // Turning the screen off: on Android 9+ accessibility can do it; otherwise use device-admin.
        if (Build.VERSION.SDK_INT >= 28 && AssistantAccessibilityService.isConnected()) {
            JSONObject r = AssistantAccessibilityService.lockScreen();
            if (r.optBoolean("success", false)) {
                emit("🌙 صفحه خاموش و قفل شد", "info");
                return ok().put("success", true).put("screen_on", false)
                        .put("message", "صفحه خاموش و قفل شد.").toString();
            }
        }
        if (SystemControls.isDeviceAdminActive(ctx)) {
            boolean locked = SystemControls.lockScreenWithAdmin(ctx);
            if (locked) {
                emit("🌙 صفحه خاموش و قفل شد", "info");
                return ok().put("success", true).put("screen_on", false)
                        .put("message", "صفحه خاموش و قفل شد.").toString();
            }
            return error("screen_failed", "خاموش کردن صفحه ممکن نشد.");
        }
        return specialAccessRequired("device_admin", "مدیر دستگاه (خاموش کردن صفحه)",
                "برای خاموش کردن صفحه، دسترسی «مدیر دستگاه» لازم است. از تنظیمات همیار > دسترسی‌ها > «فعال‌سازی خاموش کردن صفحه» آن را روشن کن.");
    }

    private String setBrightness(JSONObject args) throws Exception {
        boolean hasLevel = args.has("level") && !args.isNull("level");
        boolean hasAuto = args.has("auto") && !args.isNull("auto");
        if (!hasLevel && !hasAuto) {
            return error("bad_args", "سطح روشنایی (۰ تا ۱۰۰) یا حالت خودکار را مشخص کن.");
        }
        if (!SystemControls.isWriteSettingsEnabled(ctx)) {
            return specialAccessRequired("write_settings", "تغییر تنظیمات سیستم",
                    "برای تنظیم روشنایی صفحه، اجازه‌ی «تغییر تنظیمات سیستم» لازم است. از تنظیمات همیار > دسترسی‌ها > «تنظیم روشنایی و چرخش خودکار» آن را فعال کن.");
        }
        try {
            ContentResolver cr = ctx.getContentResolver();
            JSONObject result = ok();
            if (hasAuto) {
                boolean auto = args.optBoolean("auto", false);
                boolean modeOk = Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                        auto ? Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                                : Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                if (!modeOk) {
                    return error("brightness_failed", "تغییر حالت خودکار روشنایی ممکن نشد.");
                }
                result.put("auto", auto);
            }
            if (hasLevel) {
                int level = args.optInt("level", -1);
                if (level < 0 || level > 100) {
                    return error("bad_args", "سطح روشنایی باید بین ۰ تا ۱۰۰ باشد.");
                }
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                int value = Math.round(level * 255f / 100f);
                boolean changed = Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, value);
                if (!changed) {
                    return error("brightness_failed", "تغییر روشنایی صفحه ممکن نشد.");
                }
                result.put("level", level);
                emit("🔆 روشنایی صفحه روی " + TextUtil.toPersianDigits(String.valueOf(level)) + "٪ تنظیم شد", "info");
            } else if (hasAuto) {
                emit(args.optBoolean("auto", false) ? "🔆 روشنایی خودکار روشن شد" : "🔆 روشنایی خودکار خاموش شد", "info");
            }
            return result.put("success", true).toString();
        } catch (SecurityException e) {
            return specialAccessRequired("write_settings", "تغییر تنظیمات سیستم",
                    "اجازه‌ی «تغییر تنظیمات سیستم» برای تنظیم روشنایی لازم است.");
        } catch (Exception e) {
            return error("brightness_failed", "تنظیم روشنایی ممکن نشد.");
        }
    }

    private String setScreenTimeout(JSONObject args) throws Exception {
        int seconds = args.optInt("seconds", -1);
        if (seconds < 5 || seconds > 86400) {
            return error("bad_args", "زمان خاموش شدن خودکار صفحه باید بین ۵ ثانیه تا ۲۴ ساعت باشد.");
        }
        if (!SystemControls.isWriteSettingsEnabled(ctx)) {
            return specialAccessRequired("write_settings", "تغییر تنظیمات سیستم",
                    "برای تغییر زمان خاموش شدن صفحه، اجازه‌ی «تغییر تنظیمات سیستم» لازم است. از تنظیمات همیار > دسترسی‌ها آن را فعال کن.");
        }
        try {
            boolean changed = Settings.System.putInt(ctx.getContentResolver(),
                    Settings.System.SCREEN_OFF_TIMEOUT, seconds * 1000);
            if (!changed) {
                return error("timeout_failed", "تغییر زمان خاموش شدن صفحه ممکن نشد.");
            }
            emit("⏲️ صفحه بعد از " + durationFa(seconds) + " سکوت خاموش می‌شود", "info");
            return ok().put("success", true).put("seconds", seconds).toString();
        } catch (SecurityException e) {
            return specialAccessRequired("write_settings", "تغییر تنظیمات سیستم",
                    "اجازه‌ی «تغییر تنظیمات سیستم» لازم است.");
        } catch (Exception e) {
            return error("timeout_failed", "تغییر زمان خاموش شدن صفحه ممکن نشد.");
        }
    }

    private String setAutoRotate(JSONObject args) throws Exception {
        boolean on = args.optBoolean("on", true);
        if (!SystemControls.isWriteSettingsEnabled(ctx)) {
            return specialAccessRequired("write_settings", "تغییر تنظیمات سیستم",
                    "برای روشن/خاموش کردن چرخش خودکار صفحه، اجازه‌ی «تغییر تنظیمات سیستم» لازم است. از تنظیمات همیار > دسترسی‌ها > «تنظیم روشنایی و چرخش خودکار» آن را فعال کن.");
        }
        try {
            boolean changed = Settings.System.putInt(ctx.getContentResolver(),
                    Settings.System.ACCELEROMETER_ROTATION, on ? 1 : 0);
            if (!changed) {
                return error("rotation_failed", "تغییر چرخش خودکار صفحه ممکن نشد.");
            }
            emit(on ? "🔄 چرخش خودکار صفحه روشن شد" : "🔄 چرخش خودکار صفحه خاموش شد", "info");
            return ok().put("success", true).put("auto_rotate", on).toString();
        } catch (SecurityException e) {
            return specialAccessRequired("write_settings", "تغییر تنظیمات سیستم",
                    "اجازه‌ی «تغییر تنظیمات سیستم» لازم است.");
        } catch (Exception e) {
            return error("rotation_failed", "تغییر چرخش خودکار صفحه ممکن نشد.");
        }
    }

    private String toggleWifi(JSONObject args) throws Exception {
        boolean on = args.optBoolean("on", true);
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) {
                return error("wifi_failed", "سرویس وای‌فای در دسترس نیست.");
            }
            boolean current = wm.isWifiEnabled();
            if (current != on) {
                boolean changed = wm.setWifiEnabled(on);
                if (!changed) {
                    return error("wifi_failed", "تغییر وضعیت وای‌فای ممکن نشد. در اندروید ۱۰ به بعد باید از تنظیمات گوشی انجام شود.");
                }
            }
            emit(on ? "📶 وای‌فای روشن شد" : "📶 وای‌فای خاموش شد", "info");
            return ok().put("success", true).put("on", on).toString();
        } catch (SecurityException e) {
            return error("permission_required", "دسترسی تغییر وضعیت وای‌فای فعال نیست.");
        } catch (Exception e) {
            return error("wifi_failed", "تغییر وضعیت وای‌فای ممکن نشد.");
        }
    }

    private String toggleBluetooth(JSONObject args) throws Exception {
        boolean on = args.optBoolean("on", true);
        try {
            BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
            if (ba == null) {
                return error("bluetooth_failed", "این گوشی بلوتوث ندارد.");
            }

            if (Ui.requiresBluetoothConnectPermission(ctx)
                    && !Ui.has(ctx, Manifest.permission.BLUETOOTH_CONNECT)) {
                return permissionRequired(Manifest.permission.BLUETOOTH_CONNECT, "برای بررسی وضعیت بلوتوث");
            }

            // Android 13+ no longer lets ordinary apps toggle the adapter directly
            // when targeting API 33+. Ask the system to enable it, or send the user
            // to Bluetooth Settings to disable it. Never report success before consent.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && ctx.getApplicationInfo().targetSdkVersion >= Build.VERSION_CODES.TIRAMISU) {
                Intent systemIntent = on
                        ? new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                        : new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
                systemIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (systemIntent.resolveActivity(ctx.getPackageManager()) == null) {
                    return error("bluetooth_failed", "صفحه‌ی کنترل بلوتوث در این گوشی در دسترس نیست.");
                }
                ctx.startActivity(systemIntent);
                JSONObject result = new JSONObject();
                result.put("success", false);
                result.put("requires_user_action", true);
                result.put("requested_on", on);
                result.put("message", on
                        ? "درخواست سیستمی روشن‌کردن بلوتوث باز شد؛ کاربر باید آن را تأیید کند."
                        : "تنظیمات بلوتوث باز شد؛ کاربر باید آن را خاموش کند.");
                emit("🔵 برای تغییر بلوتوث تأیید کاربر لازم است", "info");
                return result.toString();
            }

            if (on && !ba.isEnabled()) {
                boolean changed = ba.enable();
                if (!changed) {
                    return error("bluetooth_failed", "روشن کردن بلوتوث ممکن نشد. شاید باید از تنظیمات گوشی انجام شود.");
                }
            } else if (!on && ba.isEnabled()) {
                boolean changed = ba.disable();
                if (!changed) {
                    return error("bluetooth_failed", "خاموش کردن بلوتوث ممکن نشد. شاید باید از تنظیمات گوشی انجام شود.");
                }
            }
            emit(on ? "🔵 بلوتوث روشن شد" : "🔵 بلوتوث خاموش شد", "info");
            return ok().put("success", true).put("on", on).toString();
        } catch (SecurityException e) {
            return specialAccessRequired("bluetooth_permission", "بلوتوث",
                    "دسترسی بلوتوث فعال نیست؛ از تنظیمات برنامه آن را بده.");
        } catch (Exception e) {
            return error("bluetooth_failed", "تغییر وضعیت بلوتوث ممکن نشد.");
        }
    }

    private String setDnd(JSONObject args) throws Exception {
        if (Build.VERSION.SDK_INT < 23) {
            return error("dnd_failed", "حالت مزاحم نشوید در این نسخه‌ی اندروید قابل کنترل نیست.");
        }
        String mode = str(args, "mode", "off").trim().toLowerCase();
        int filter;
        String label;
        if ("off".equals(mode) || "all".equals(mode)) {
            filter = NotificationManager.INTERRUPTION_FILTER_ALL;
            label = "خاموش شد";
        } else if ("priority".equals(mode)) {
            filter = NotificationManager.INTERRUPTION_FILTER_PRIORITY;
            label = "روی «فقط اولویت‌دارها» تنظیم شد";
        } else if ("alarms".equals(mode)) {
            filter = NotificationManager.INTERRUPTION_FILTER_ALARMS;
            label = "روی «فقط زنگ‌ها» تنظیم شد";
        } else if ("silent".equals(mode) || "on".equals(mode) || "none".equals(mode) || "total".equals(mode)) {
            filter = NotificationManager.INTERRUPTION_FILTER_NONE;
            label = "روی «ساکت کامل» تنظیم شد";
        } else {
            return error("bad_args", "حالت مزاحم نشوید نامعتبر است. مقادیر: off، priority، alarms، silent.");
        }
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return error("dnd_failed", "سرویس اعلان‌ها در دسترس نیست.");
            }
            if (!nm.isNotificationPolicyAccessGranted()) {
                return specialAccessRequired("dnd_access", "دسترسی مزاحم نشوید (Do Not Disturb)",
                        "برای کنترل حالت مزاحم نشوید با صدا، دسترسی «دسترسی اعلان‌ها» را از تنظیمات همیار > دسترسی‌ها > «فعال‌سازی دسترسی مزاحم نشوید» روشن کن.");
            }
            nm.setInterruptionFilter(filter);
            emit("🔕 حالت مزاحم نشوید " + label, "info");
            return ok().put("success", true).put("mode", mode).toString();
        } catch (SecurityException e) {
            return specialAccessRequired("dnd_access", "دسترسی مزاحم نشوید (Do Not Disturb)",
                    "دسترسی مزاحم نشوید فعال نیست.");
        } catch (Exception e) {
            return error("dnd_failed", "تغییر حالت مزاحم نشوید ممکن نشد.");
        }
    }

    // ------------------------------------------------------------------
    // Routines, macros, SMS inbox, calendar edit/delete
    // ------------------------------------------------------------------

    private String addRoutine(JSONObject args) throws Exception {
        String name = str(args, "name", "").trim();
        String type = str(args, "trigger_type", "time").trim().toLowerCase();
        String value = TextUtil.normalizeDigits(str(args, "trigger_value", "")).trim();
        String prompt = str(args, "prompt", "").trim();
        if (prompt.isEmpty()) {
            return error("bad_args", "متن کاری که روتین باید انجام دهد (prompt) خالی است.");
        }
        if (name.isEmpty()) {
            name = TextUtil.truncate(prompt, 40);
        }
        if ("time".equals(type)) {
            String[] parts = value.split(":");
            if (parts.length < 2) {
                return error("bad_args", "زمان روتین باید به شکل HH:MM باشد (مثلاً 07:30).");
            }
            try {
                int h = Integer.parseInt(parts[0].trim());
                int m = Integer.parseInt(parts[1].trim());
                if (h < 0 || h > 23 || m < 0 || m > 59) {
                    return error("bad_args", "ساعت یا دقیقه‌ی روتین نامعتبر است.");
                }
                value = TextUtil.pad2(h) + ":" + TextUtil.pad2(m);
            } catch (Exception e) {
                return error("bad_args", "زمان روتین باید به شکل HH:MM باشد.");
            }
        } else if ("battery_below".equals(type) || "battery_above".equals(type)) {
            try {
                int pct = Integer.parseInt(value.trim());
                if (pct < 1 || pct > 100) {
                    return error("bad_args", "درصد باتری باید بین ۱ تا ۱۰۰ باشد.");
                }
                value = String.valueOf(pct);
            } catch (Exception e) {
                return error("bad_args", "درصد باتری برای روتین نامعتبر است.");
            }
        } else if ("charging".equals(type) || "wifi_connected".equals(type)
                || "wifi_disconnected".equals(type) || "screen_on".equals(type)
                || "screen_off".equals(type) || "headset_connected".equals(type)
                || "incoming_call".equals(type)) {
            value = "";
        } else if ("app_opened".equals(type) || "sms_received".equals(type)) {
            if (value.isEmpty() && "app_opened".equals(type)) {
                return error("bad_args", "برای تریگر app_opened نام برنامه را در trigger_value بنویس.");
            }
        } else {
            return error("bad_args", "نوع تریگر نامعتبر است. مقادیر: time، battery_below، battery_above، charging، wifi_connected، wifi_disconnected، screen_on، screen_off، headset_connected، incoming_call، app_opened، sms_received.");
        }
        long id = notesStore.addRoutine(name, type, value, prompt, true);
        if (id < 0) {
            return error("routine_failed", "ذخیره‌ی روتین ممکن نشد.");
        }
        RoutineService.startIfNeeded(ctx);
        ShortcutHelper.refresh(ctx);
        String triggerFa = routineTriggerFa(type, value);
        emit("⏰ روتین «" + TextUtil.truncate(name, 40) + "» ثبت شد (" + triggerFa + ")", "info");
        return ok().put("success", true).put("id", id).put("name", name)
                .put("trigger", triggerFa).put("prompt", prompt).toString();
    }

    private static String routineTriggerFa(String type, String value) {
        if ("time".equals(type)) {
            return "هر روز ساعت " + TextUtil.toPersianDigits(value);
        }
        if ("battery_below".equals(type)) {
            return "وقتی باتری زیر " + TextUtil.toPersianDigits(value) + "٪ شد";
        }
        if ("battery_above".equals(type)) {
            return "وقتی باتری بالای " + TextUtil.toPersianDigits(value) + "٪ شد";
        }
        if ("charging".equals(type)) {
            return "وقتی شارژر وصل شد";
        }
        if ("wifi_connected".equals(type)) {
            return "وقتی به وای‌فای وصل شد";
        }
        if ("wifi_disconnected".equals(type)) {
            return "وقتی وای‌فای قطع شد";
        }
        if ("screen_on".equals(type)) {
            return "وقتی صفحه روشن شد";
        }
        if ("screen_off".equals(type)) {
            return "وقتی صفحه خاموش شد";
        }
        if ("headset_connected".equals(type)) {
            return "وقتی هندزفری/بلوتوث وصل شد";
        }
        if ("incoming_call".equals(type)) {
            return "وقتی تماس ورودی آمد";
        }
        if ("app_opened".equals(type)) {
            return "وقتی برنامه‌ی «" + value + "» باز شد";
        }
        if ("sms_received".equals(type)) {
            return value.isEmpty() ? "وقتی پیامک جدید آمد" : "وقتی پیامک شامل «" + value + "» آمد";
        }
        return type;
    }

    private String listRoutines() throws Exception {
        List<ChatStore.Routine> list = notesStore.listRoutines();
        JSONArray arr = new JSONArray();
        for (ChatStore.Routine r : list) {
            JSONObject o = new JSONObject();
            o.put("id", r.id);
            o.put("name", r.name);
            o.put("trigger_type", r.triggerType);
            o.put("trigger_value", r.triggerValue);
            o.put("trigger", routineTriggerFa(r.triggerType, r.triggerValue));
            o.put("prompt", r.prompt);
            o.put("enabled", r.enabled);
            if (r.lastRun > 0) {
                o.put("last_run", TextUtil.jalaliDateFa(r.lastRun) + " " + TextUtil.timeFa(r.lastRun));
            }
            arr.put(o);
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("routines", arr);
        if (arr.length() == 0) {
            out.put("message", "هیچ روتینی ثبت نشده است.");
        }
        return out.toString();
    }

    private String removeRoutine(JSONObject args) throws Exception {
        String query = str(args, "name", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "نام یا شماره‌ی روتین برای حذف مشخص نیست.");
        }
        // Unregister any location proximity alerts before deleting the routine rows.
        try {
            long asId = Long.parseLong(TextUtil.normalizeDigits(query));
            for (ChatStore.Routine r : notesStore.listRoutines()) {
                if (r.id == asId && "location".equals(r.triggerType)) {
                    LocationReminderManager.unregister(ctx, r.id);
                }
            }
        } catch (Exception ignored) {
            String qn = TextUtil.normalizeFa(query);
            for (ChatStore.Routine r : notesStore.listRoutines()) {
                if ("location".equals(r.triggerType) && TextUtil.normalizeFa(r.name).contains(qn)) {
                    LocationReminderManager.unregister(ctx, r.id);
                }
            }
        }
        int deleted = notesStore.removeRoutine(query);
        if (deleted == 0) {
            return error("routine_not_found", "روتینی با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        RoutineService.startIfNeeded(ctx);
        ShortcutHelper.refresh(ctx);
        emit("🗑️ روتین حذف شد", "info");
        return ok().put("success", true).put("deleted", deleted).toString();
    }

    private String saveMacro(JSONObject args) throws Exception {
        String name = str(args, "name", "").trim();
        String steps = str(args, "steps", "").trim();
        if (name.isEmpty() || steps.isEmpty()) {
            return error("bad_args", "نام ماکرو و مراحل آن لازم است.");
        }
        long id = notesStore.saveMacro(name, steps);
        if (id < 0) {
            return error("macro_failed", "ذخیره‌ی ماکرو ممکن نشد.");
        }
        ShortcutHelper.refresh(ctx);
        emit("🎬 ماکرو «" + TextUtil.truncate(name, 40) + "» ذخیره شد", "info");
        return ok().put("success", true).put("id", id).put("name", name).toString();
    }

    private String runMacro(JSONObject args) throws Exception {
        String name = str(args, "name", "").trim();
        if (name.isEmpty()) {
            return error("bad_args", "نام ماکرو مشخص نیست.");
        }
        ChatStore.Macro m = notesStore.findMacro(name);
        if (m == null) {
            return error("macro_not_found", "ماکرویی با نام «" + TextUtil.truncate(name, 40) + "» پیدا نشد. اول list_macros را صدا بزن.");
        }
        if (m.stepsJson != null && !m.stepsJson.trim().isEmpty()) {
            // Real recorded macro: replay the captured accessibility steps directly.
            try {
                JSONArray steps = new JSONArray(m.stepsJson);
                int executed = 0;
                int failed = 0;
                for (int i = 0; i < steps.length(); i++) {
                    JSONObject step = steps.optJSONObject(i);
                    if (step == null) {
                        continue;
                    }
                    String action = step.optString("action", "");
                    String text = step.optString("text", "");
                    double x = step.optDouble("x", -1);
                    double y = step.optDouble("y", -1);
                    boolean ok = false;
                    if ("type".equals(action)) {
                        JSONObject r = AssistantAccessibilityService.typeText(text);
                        ok = r.optBoolean("success", false);
                        sleepQuietly(600);
                    } else if ("long_click".equals(action)) {
                        if (x >= 0 && y >= 0) {
                            JSONObject r = AssistantAccessibilityService.longPress((float) x, (float) y);
                            ok = r.optBoolean("success", false);
                        }
                        if (!ok && !text.isEmpty()) {
                            JSONObject r = AssistantAccessibilityService.clickText(text);
                            ok = r.optBoolean("success", false);
                        }
                        sleepQuietly(800);
                    } else {
                        if (!text.isEmpty()) {
                            JSONObject r = AssistantAccessibilityService.clickText(text);
                            ok = r.optBoolean("success", false);
                        }
                        if (!ok && x >= 0 && y >= 0) {
                            JSONObject r = AssistantAccessibilityService.tap((float) x, (float) y);
                            ok = r.optBoolean("success", false);
                        }
                        sleepQuietly(800);
                    }
                    if (ok) {
                        executed++;
                    } else {
                        failed++;
                    }
                }
                emit("🎬 ماکروی «" + m.name + "» اجرا شد (" + TextUtil.toPersianDigits(String.valueOf(executed)) + " مرحله)", "info");
                return ok().put("success", true).put("macro", m.name)
                        .put("recorded", true).put("executed", executed).put("failed", failed).toString();
            } catch (Exception e) {
                return error("macro_failed", "اجرای ماکروی ضبط‌شده ممکن نشد.");
            }
        }
        JSONObject out = ok();
        out.put("success", true);
        out.put("macro", m.name);
        out.put("steps", m.steps);
        out.put("instruction", "همین حالا این مراحل را کامل و مرحله‌به‌مرحله با ابزارهای گوشی اجرا کن و تا رسیدن به نتیجه ادامه بده: " + m.steps);
        return out.toString();
    }

    private String listMacros() throws Exception {
        List<ChatStore.Macro> list = notesStore.listMacros(50);
        JSONArray arr = new JSONArray();
        for (ChatStore.Macro m : list) {
            arr.put(new JSONObject().put("id", m.id).put("name", m.name).put("steps", m.steps));
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("macros", arr);
        if (arr.length() == 0) {
            out.put("message", "هیچ ماکرویی ذخیره نشده است.");
        }
        return out.toString();
    }

    private String deleteMacro(JSONObject args) throws Exception {
        String query = str(args, "name", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "نام ماکرو برای حذف مشخص نیست.");
        }
        int deleted = notesStore.deleteMacro(query);
        if (deleted == 0) {
            return error("macro_not_found", "ماکرویی با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        ShortcutHelper.refresh(ctx);
        emit("🗑️ ماکرو حذف شد", "info");
        return ok().put("success", true).put("deleted", deleted).toString();
    }

    private String readSms(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.READ_SMS)) {
            return permissionRequired(Manifest.permission.READ_SMS, "برای خواندن پیامک‌ها");
        }
        int count = Math.max(1, Math.min(30, args.optInt("count", 10)));
        String sender = str(args, "sender", "").trim();
        JSONArray arr = new JSONArray();
        Cursor c = null;
        try {
            Uri uri = Telephony.Sms.Inbox.CONTENT_URI;
            String[] projection = new String[]{
                    Telephony.Sms.Inbox._ID, Telephony.Sms.Inbox.ADDRESS,
                    Telephony.Sms.Inbox.BODY, Telephony.Sms.Inbox.DATE, Telephony.Sms.Inbox.READ};
            String selection = null;
            String[] selectionArgs = null;
            if (!sender.isEmpty()) {
                selection = Telephony.Sms.Inbox.ADDRESS + " LIKE ? OR " + Telephony.Sms.Inbox.BODY + " LIKE ?";
                selectionArgs = new String[]{"%" + sender + "%", "%" + sender + "%"};
            }
            c = ctx.getContentResolver().query(uri, projection, selection, selectionArgs,
                    Telephony.Sms.Inbox.DATE + " DESC");
            if (c != null) {
                while (c.moveToNext() && arr.length() < count) {
                    JSONObject o = new JSONObject();
                    o.put("from", c.getString(1) == null ? "" : c.getString(1));
                    o.put("text", TextUtil.truncate(c.getString(2) == null ? "" : c.getString(2), 600));
                    long date = c.getLong(3);
                    o.put("date", TextUtil.jalaliDateFa(date) + " " + TextUtil.timeFa(date));
                    o.put("read", c.getInt(4) != 0);
                    arr.put(o);
                }
            }
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.READ_SMS, "برای خواندن پیامک‌ها");
        } catch (Exception e) {
            return error("sms_read_failed", "خواندن پیامک‌ها ممکن نشد.");
        } finally {
            if (c != null) {
                c.close();
            }
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("messages", arr);
        if (arr.length() == 0) {
            out.put("message", "پیامکی پیدا نشد.");
        }
        return out.toString();
    }

    private JSONObject findCalendarEvent(String query) throws Exception {
        String q = TextUtil.normalizeFa(query);
        if (q.isEmpty()) {
            return null;
        }
        long now = System.currentTimeMillis();
        long from = now - 24L * 3600L * 1000L;
        long to = now + 180L * 24L * 3600L * 1000L;
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(CalendarContract.Events.CONTENT_URI,
                    new String[]{CalendarContract.Events._ID, CalendarContract.Events.TITLE,
                            CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
                            CalendarContract.Events.EVENT_LOCATION},
                    CalendarContract.Events.DELETED + " = 0 AND " + CalendarContract.Events.DTSTART + " >= ? AND "
                            + CalendarContract.Events.DTSTART + " <= ?",
                    new String[]{String.valueOf(from), String.valueOf(to)},
                    CalendarContract.Events.DTSTART + " ASC");
            if (c != null) {
                while (c.moveToNext()) {
                    String title = c.getString(1) == null ? "" : c.getString(1);
                    String nt = TextUtil.normalizeFa(title);
                    if (nt.contains(q) || q.contains(nt)) {
                        JSONObject o = new JSONObject();
                        o.put("id", c.getLong(0));
                        o.put("title", title);
                        o.put("start", c.getLong(2));
                        o.put("end", c.isNull(3) ? c.getLong(2) : c.getLong(3));
                        o.put("location", c.isNull(4) ? "" : c.getString(4));
                        return o;
                    }
                }
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    private String updateCalendarEvent(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.WRITE_CALENDAR) || !Ui.has(ctx, Manifest.permission.READ_CALENDAR)) {
            return permissionRequired(Ui.has(ctx, Manifest.permission.READ_CALENDAR)
                    ? Manifest.permission.WRITE_CALENDAR : Manifest.permission.READ_CALENDAR, "برای ویرایش رویداد تقویم");
        }
        String query = str(args, "title", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "عنوان یا بخشی از عنوان رویداد برای پیدا کردن آن لازم است.");
        }
        String newTitle = str(args, "new_title", "").trim();
        String newStart = str(args, "new_start", "").trim().replace('T', ' ').replace('/', '-');
        String newLocation = str(args, "location", "").trim();
        boolean hasDuration = args.has("duration_minutes") && !args.isNull("duration_minutes");
        int duration = hasDuration ? Math.max(5, Math.min(1440, args.optInt("duration_minutes", 60))) : 0;
        if (newTitle.isEmpty() && newStart.isEmpty() && newLocation.isEmpty() && !hasDuration) {
            return error("bad_args", "حداقل یک مورد برای تغییر مشخص کن: عنوان جدید، زمان جدید، مدت یا مکان.");
        }
        try {
            JSONObject ev = findCalendarEvent(query);
            if (ev == null) {
                return error("event_not_found", "رویدادی با عنوان «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
            }
            long id = ev.getLong("id");
            long oldStart = ev.getLong("start");
            long oldEnd = ev.getLong("end");
            ContentValues cv = new ContentValues();
            if (!newTitle.isEmpty()) {
                cv.put(CalendarContract.Events.TITLE, TextUtil.truncate(newTitle, 150));
            }
            if (!newLocation.isEmpty()) {
                cv.put(CalendarContract.Events.EVENT_LOCATION, TextUtil.truncate(newLocation, 120));
            }
            long startMs = oldStart;
            if (!newStart.isEmpty()) {
                if (newStart.length() == 16) {
                    newStart = newStart + ":00";
                }
                SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
                fmt.setLenient(false);
                Date date = fmt.parse(newStart);
                startMs = date.getTime();
                cv.put(CalendarContract.Events.DTSTART, startMs);
            }
            if (hasDuration || !newStart.isEmpty()) {
                long durMs = hasDuration ? duration * 60000L : Math.max(60000L, oldEnd - oldStart);
                cv.put(CalendarContract.Events.DTEND, startMs + durMs);
            }
            int updated = ctx.getContentResolver().update(CalendarContract.Events.CONTENT_URI, cv,
                    CalendarContract.Events._ID + " = ?", new String[]{String.valueOf(id)});
            if (updated <= 0) {
                return error("event_update_failed", "ویرایش رویداد ممکن نشد.");
            }
            String whenFa = TextUtil.jalaliDateFa(startMs) + " ساعت " + TextUtil.timeFa(startMs);
            emit("📅 رویداد «" + TextUtil.truncate(newTitle.isEmpty() ? ev.optString("title") : newTitle, 40) + "» ویرایش شد", "info");
            return ok().put("success", true).put("when", whenFa).toString();
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.WRITE_CALENDAR, "برای ویرایش رویداد تقویم");
        } catch (Exception e) {
            return error("event_update_failed", "ویرایش رویداد ممکن نشد: " + TextUtil.truncate(String.valueOf(e.getMessage()), 80));
        }
    }

    private String deleteCalendarEvent(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.WRITE_CALENDAR) || !Ui.has(ctx, Manifest.permission.READ_CALENDAR)) {
            return permissionRequired(Ui.has(ctx, Manifest.permission.READ_CALENDAR)
                    ? Manifest.permission.WRITE_CALENDAR : Manifest.permission.READ_CALENDAR, "برای حذف رویداد تقویم");
        }
        String query = str(args, "title", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "عنوان رویداد برای حذف مشخص نیست.");
        }
        try {
            JSONObject ev = findCalendarEvent(query);
            if (ev == null) {
                return error("event_not_found", "رویدادی با عنوان «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
            }
            int deleted = ctx.getContentResolver().delete(CalendarContract.Events.CONTENT_URI,
                    CalendarContract.Events._ID + " = ?", new String[]{String.valueOf(ev.getLong("id"))});
            if (deleted <= 0) {
                return error("event_delete_failed", "حذف رویداد ممکن نشد.");
            }
            emit("🗑️ رویداد «" + TextUtil.truncate(ev.optString("title"), 40) + "» حذف شد", "info");
            return ok().put("success", true).put("title", ev.optString("title")).toString();
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.WRITE_CALENDAR, "برای حذف رویداد تقویم");
        } catch (Exception e) {
            return error("event_delete_failed", "حذف رویداد ممکن نشد.");
        }
    }

    // ------------------------------------------------------------------
    // Alarms & timers management
    // ------------------------------------------------------------------

    private String listAlarmsTimers() throws Exception {
        List<ChatStore.AlarmItem> list = notesStore.listAlarms(true);
        JSONArray arr = new JSONArray();
        long now = System.currentTimeMillis();
        for (ChatStore.AlarmItem a : list) {
            JSONObject o = new JSONObject();
            o.put("id", a.id);
            o.put("kind", a.kind);
            o.put("label", a.label);
            o.put("date", TextUtil.jalaliDateFa(a.triggerAt));
            o.put("time", TextUtil.timeFa(a.triggerAt));
            long remaining = Math.max(0, a.triggerAt - now) / 1000L;
            o.put("remaining_seconds", remaining);
            o.put("remaining", durationFa((int) Math.min(Integer.MAX_VALUE, remaining)));
            arr.put(o);
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("alarms", arr);
        if (arr.length() == 0) {
            out.put("message", "هیچ آلارم یا تایمر فعالی وجود ندارد.");
        }
        return out.toString();
    }

    private List<ChatStore.AlarmItem> matchAlarms(String query, boolean activeOnly) {
        String q = TextUtil.normalizeFa(query == null ? "" : query);
        long asId = -1;
        try {
            asId = Long.parseLong(TextUtil.normalizeDigits(query == null ? "" : query).trim());
        } catch (Exception ignored) {
        }
        List<ChatStore.AlarmItem> matches = new ArrayList<>();
        for (ChatStore.AlarmItem a : notesStore.listAlarms(activeOnly)) {
            if (asId > 0 && a.id == asId) {
                matches.add(a);
                continue;
            }
            if (q.isEmpty()) {
                matches.add(a);
                continue;
            }
            String label = TextUtil.normalizeFa(a.label == null ? "" : a.label);
            String kindFa = "alarm".equals(a.kind) ? "آلارم زنگ" : "تایمر";
            if (label.contains(q) || q.contains(label) && !label.isEmpty()
                    || kindFa.contains(q) || ("alarm".equals(a.kind) && (q.contains("آلارم") || q.contains("زنگ")))
                    || ("timer".equals(a.kind) && (q.contains("تایمر") || q.contains("شمارش")))) {
                matches.add(a);
            }
        }
        return matches;
    }

    private String cancelAlarm(JSONObject args) throws Exception {
        String query = str(args, "name", str(args, "query", "")).trim();
        List<ChatStore.AlarmItem> all = notesStore.listAlarms(true);
        List<ChatStore.AlarmItem> matches = matchAlarms(query, true);
        if (query.isEmpty() && !all.isEmpty()) {
            matches = new ArrayList<>();
            matches.add(all.get(0));
        }
        if (matches.isEmpty()) {
            if (all.isEmpty()) {
                return error("alarm_not_found", "آلارم یا تایمر فعالی برای لغو وجود ندارد.");
            }
            return error("alarm_not_found", "آلارمی با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        int count = 0;
        for (ChatStore.AlarmItem a : matches) {
            AlarmScheduler.cancel(ctx, a.id);
            notesStore.deleteAlarm(a.id);
            count++;
        }
        AlarmRingService.stop(ctx);
        emit("🔕 " + TextUtil.toPersianDigits(String.valueOf(count)) + " آلارم/تایمر لغو شد", "info");
        return ok().put("success", true).put("cancelled", count).toString();
    }

    private String snoozeAlarm(JSONObject args) throws Exception {
        int minutes = Math.max(1, Math.min(120, args.optInt("minutes", 5)));
        String query = str(args, "name", str(args, "query", "")).trim();
        List<ChatStore.AlarmItem> all = notesStore.listAlarms(false);
        ChatStore.AlarmItem best = null;
        long bestScore = Long.MIN_VALUE;
        for (ChatStore.AlarmItem a : all) {
            boolean matches;
            if (query.isEmpty()) {
                matches = true;
            } else {
                long asId = -1;
                try {
                    asId = Long.parseLong(TextUtil.normalizeDigits(query).trim());
                } catch (Exception ignored) {
                }
                String label = TextUtil.normalizeFa(a.label == null ? "" : a.label);
                String qn = TextUtil.normalizeFa(query);
                matches = (asId > 0 && a.id == asId) || label.contains(qn)
                        || ("alarm".equals(a.kind) && (qn.contains("آلارم") || qn.contains("زنگ")))
                        || ("timer".equals(a.kind) && qn.contains("تایمر"));
            }
            if (!matches) {
                continue;
            }
            // Prefer a recently-fired (inactive) item, then the most recent trigger.
            long score = a.triggerAt + (a.active ? 0 : 1000000000000L);
            if (score > bestScore) {
                bestScore = score;
                best = a;
            }
        }
        if (best == null) {
            return error("alarm_not_found", "آلارم یا تایمری برای عقب انداختن پیدا نشد.");
        }
        long base = best.active && best.triggerAt > System.currentTimeMillis()
                ? best.triggerAt : System.currentTimeMillis();
        long newWhen = base + minutes * 60000L;
        notesStore.updateAlarmTime(best.id, newWhen);
        best.triggerAt = newWhen;
        best.active = true;
        AlarmScheduler.schedule(ctx, best);
        AlarmRingService.stop(ctx);
        emit("😴 آلارم " + TextUtil.toPersianDigits(String.valueOf(minutes)) + " دقیقه عقب انداخته شد", "info");
        return ok().put("success", true).put("id", best.id).put("minutes", minutes)
                .put("time", TextUtil.timeFa(newWhen)).toString();
    }

    // ------------------------------------------------------------------
    // Location reminders, call log and call actions
    // ------------------------------------------------------------------

    private String addLocationReminder(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
                && !Ui.has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            return permissionRequired(Manifest.permission.ACCESS_FINE_LOCATION, "برای یادآوری مکان‌محور");
        }
        String place = str(args, "place", "").trim();
        String prompt = str(args, "prompt", "").trim();
        if (prompt.isEmpty()) {
            return error("bad_args", "متن کاری که هنگام رسیدن به آن مکان باید انجام شود (prompt) خالی است.");
        }
        double lat;
        double lon;
        try {
            if (args.has("latitude") && args.has("longitude")) {
                lat = args.getDouble("latitude");
                lon = args.getDouble("longitude");
            } else {
                if (place.isEmpty()) {
                    return error("bad_args", "نام مکان یا مختصات (latitude/longitude) لازم است.");
                }
                double[] coords = geocodePlace(place);
                if (coords == null) {
                    return error("place_not_found", "مکان «" + TextUtil.truncate(place, 40)
                            + "» پیدا نشد. نام مکان واضح‌تری بگو یا مختصات بده.");
                }
                lat = coords[0];
                lon = coords[1];
            }
        } catch (Exception e) {
            return error("place_not_found", "مختصات مکان نامعتبر است.");
        }
        int radius = Math.max(50, Math.min(5000, args.optInt("radius_m", 150)));
        String name = str(args, "name", place.isEmpty() ? "یادآوری مکان" : place).trim();
        if (name.isEmpty()) {
            name = "یادآوری مکان";
        }
        String value = lat + "," + lon + "," + radius + "," + place.replace(",", " ");
        long id = notesStore.addRoutine(name, "location", value, prompt, true);
        if (id < 0) {
            return error("location_failed", "ذخیره‌ی یادآوری مکان ممکن نشد.");
        }
        ChatStore.Routine routine = notesStore.findRoutineById(id);
        boolean registered = LocationReminderManager.register(ctx, routine);
        String placeLabel = place.isEmpty() ? "مختصات انتخاب‌شده" : place;
        emit("📍 یادآوری مکان «" + TextUtil.truncate(name, 40) + "» ثبت شد (" + placeLabel + ")", "info");
        return ok().put("success", true).put("id", id).put("name", name)
                .put("place", placeLabel).put("radius_m", radius).put("registered", registered).toString();
    }

    private double[] geocodePlace(String place) {
        String norm = TextUtil.normalizeFa(place);
        if (norm.contains("اینجا") || norm.contains("همینجا") || norm.contains("موقعیت فعلی")
                || norm.contains("موقعیت من") || norm.contains("current location")) {
            try {
                LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
                if (lm != null) {
                    Location loc = null;
                    try {
                        loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                    } catch (Exception ignored) {
                    }
                    if (loc == null) {
                        try {
                            loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
                        } catch (Exception ignored) {
                        }
                    }
                    if (loc == null) {
                        try {
                            loc = lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER);
                        } catch (Exception ignored) {
                        }
                    }
                    if (loc != null) {
                        return new double[]{loc.getLatitude(), loc.getLongitude()};
                    }
                }
            } catch (Exception ignored) {
            }
        }
        try {
            if (!Geocoder.isPresent()) {
                return null;
            }
            List<Address> list = null;
            try {
                Geocoder g = new Geocoder(ctx, new Locale("fa", "IR"));
                list = g.getFromLocationName(place, 1);
            } catch (Exception ignored) {
            }
            if (list == null || list.isEmpty()) {
                try {
                    Geocoder g = new Geocoder(ctx, Locale.US);
                    list = g.getFromLocationName(place, 1);
                } catch (Exception ignored) {
                }
            }
            if (list != null && !list.isEmpty()) {
                Address a = list.get(0);
                if (a.hasLatitude() && a.hasLongitude()) {
                    return new double[]{a.getLatitude(), a.getLongitude()};
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private String listLocationReminders() throws Exception {
        JSONArray arr = new JSONArray();
        for (ChatStore.Routine r : notesStore.listRoutines()) {
            if (!"location".equals(r.triggerType)) {
                continue;
            }
            String[] parts = (r.triggerValue == null ? "" : r.triggerValue).split(",");
            JSONObject o = new JSONObject();
            o.put("id", r.id);
            o.put("name", r.name);
            o.put("place", parts.length >= 4 ? parts[3].trim() : "");
            o.put("radius_m", parts.length >= 3 ? parts[2].trim() : "");
            o.put("prompt", r.prompt);
            if (r.lastRun > 0) {
                o.put("last_run", TextUtil.jalaliDateFa(r.lastRun) + " " + TextUtil.timeFa(r.lastRun));
            }
            arr.put(o);
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("reminders", arr);
        if (arr.length() == 0) {
            out.put("message", "هیچ یادآوری مکان‌محوری ثبت نشده است.");
        }
        return out.toString();
    }

    private String removeLocationReminder(JSONObject args) throws Exception {
        String query = str(args, "name", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "نام یادآوری مکان برای حذف مشخص نیست.");
        }
        String qn = TextUtil.normalizeFa(query);
        long asId = -1;
        try {
            asId = Long.parseLong(TextUtil.normalizeDigits(query));
        } catch (Exception ignored) {
        }
        int deleted = 0;
        for (ChatStore.Routine r : notesStore.listRoutines()) {
            if (!"location".equals(r.triggerType)) {
                continue;
            }
            boolean match = (asId > 0 && r.id == asId)
                    || TextUtil.normalizeFa(r.name).contains(qn)
                    || TextUtil.normalizeFa(r.prompt).contains(qn)
                    || TextUtil.normalizeFa(r.triggerValue).contains(qn);
            if (match) {
                LocationReminderManager.unregister(ctx, r.id);
                notesStore.removeRoutine(String.valueOf(r.id));
                deleted++;
            }
        }
        if (deleted == 0) {
            return error("reminder_not_found", "یادآوری مکانی با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        emit("🗑️ یادآوری مکان حذف شد", "info");
        return ok().put("success", true).put("deleted", deleted).toString();
    }

    private String readCallLog(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.READ_CALL_LOG)) {
            return permissionRequired(Manifest.permission.READ_CALL_LOG, "برای خواندن تاریخچه تماس‌ها");
        }
        int count = Math.max(1, Math.min(30, args.optInt("count", 10)));
        boolean missedOnly = args.optBoolean("missed_only", false);
        JSONArray arr = new JSONArray();
        Cursor c = null;
        try {
            String[] projection = new String[]{
                    CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE,
                    CallLog.Calls.DATE, CallLog.Calls.DURATION};
            String selection = missedOnly ? CallLog.Calls.TYPE + " = ?" : null;
            String[] selectionArgs = missedOnly
                    ? new String[]{String.valueOf(CallLog.Calls.MISSED_TYPE)} : null;
            c = ctx.getContentResolver().query(CallLog.Calls.CONTENT_URI, projection,
                    selection, selectionArgs, CallLog.Calls.DATE + " DESC");
            if (c != null) {
                while (c.moveToNext() && arr.length() < count) {
                    JSONObject o = new JSONObject();
                    String number = c.getString(0) == null ? "" : c.getString(0);
                    String name = c.isNull(1) ? "" : c.getString(1);
                    int type = c.getInt(2);
                    long date = c.getLong(3);
                    long dur = c.getLong(4);
                    o.put("name", name);
                    o.put("number", number);
                    String typeFa;
                    if (type == CallLog.Calls.MISSED_TYPE) {
                        typeFa = "تماس از دست رفته";
                    } else if (type == CallLog.Calls.INCOMING_TYPE) {
                        typeFa = "تماس ورودی";
                    } else if (type == CallLog.Calls.OUTGOING_TYPE) {
                        typeFa = "تماس خروجی";
                    } else if (type == CallLog.Calls.REJECTED_TYPE) {
                        typeFa = "تماس ردشده";
                    } else {
                        typeFa = "تماس";
                    }
                    o.put("type", typeFa);
                    o.put("missed", type == CallLog.Calls.MISSED_TYPE);
                    o.put("date", TextUtil.jalaliDateFa(date) + " " + TextUtil.timeFa(date));
                    o.put("duration_seconds", dur);
                    arr.put(o);
                }
            }
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.READ_CALL_LOG, "برای خواندن تاریخچه تماس‌ها");
        } catch (Exception e) {
            return error("call_log_failed", "خواندن تاریخچه تماس‌ها ممکن نشد.");
        } finally {
            if (c != null) {
                c.close();
            }
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("calls", arr);
        if (arr.length() == 0) {
            out.put("message", missedOnly ? "تماس از دست رفته‌ای پیدا نشد." : "تماسی در تاریخچه پیدا نشد.");
        }
        return out.toString();
    }

    private String callAction(JSONObject args) throws Exception {
        String action = str(args, "action", "").trim().toLowerCase();
        if ("speaker_on".equals(action) || "speaker_off".equals(action)) {
            try {
                AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am == null) {
                    return error("call_action_failed", "سرویس صدا در دسترس نیست.");
                }
                boolean on = "speaker_on".equals(action);
                am.setSpeakerphoneOn(on);
                emit(on ? "🔊 بلندگو روشن شد" : "🔇 بلندگو خاموش شد", "info");
                return ok().put("success", true).put("speaker", on).toString();
            } catch (Exception e) {
                return error("call_action_failed", "تغییر بلندگو ممکن نشد.");
            }
        }
        if (!Ui.has(ctx, Manifest.permission.ANSWER_PHONE_CALLS)) {
            return permissionRequired(Manifest.permission.ANSWER_PHONE_CALLS, "برای پاسخ یا رد تماس");
        }
        try {
            TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                return error("call_action_failed", "سرویس تماس در دسترس نیست.");
            }
            if ("answer".equals(action)) {
                if (Build.VERSION.SDK_INT < 26) {
                    return error("call_action_failed", "پاسخ خودکار تماس در این نسخه‌ی اندروید ممکن نیست.");
                }
                tm.acceptRingingCall();
                emit("📞 تماس پاسخ داده شد", "info");
                return ok().put("success", true).put("action", "answer").toString();
            }
            if ("reject".equals(action) || "hang_up".equals(action)) {
                if (Build.VERSION.SDK_INT < 28) {
                    return error("call_action_failed", "رد یا قطع تماس در اندروید ۸ بدون دسترسی سیستمی ممکن نیست؛ خودت دکمه‌ی قرمز را بزن.");
                }
                boolean ok = tm.endCall();
                if (!ok) {
                    return error("call_action_failed", "تماس فعالی برای قطع کردن وجود ندارد.");
                }
                emit("📵 تماس قطع شد", "info");
                return ok().put("success", true).put("action", action).toString();
            }
            return error("bad_args", "عملیات تماس نامعتبر است. مقادیر: answer، reject، hang_up، speaker_on، speaker_off.");
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.ANSWER_PHONE_CALLS, "برای پاسخ یا رد تماس");
        } catch (Exception e) {
            return error("call_action_failed", "انجام عملیات تماس ممکن نشد.");
        }
    }

    // ------------------------------------------------------------------
    // Touch gestures, waiting, clipboard and real macro recording
    // ------------------------------------------------------------------

    private String tapXy(JSONObject args, boolean longPress) throws Exception {
        double x = args.optDouble("x", -1);
        double y = args.optDouble("y", -1);
        if (x < 0 || y < 0) {
            return error("bad_args", "مختصات x و y صفحه لازم است.");
        }
        JSONObject r = longPress
                ? AssistantAccessibilityService.longPress((float) x, (float) y)
                : AssistantAccessibilityService.tap((float) x, (float) y);
        if (r.optBoolean("success", false)) {
            emit(longPress ? "👆 نگه داشتن روی صفحه" : "👆 لمس صفحه", "info");
        }
        return r.toString();
    }

    private String swipe(JSONObject args) throws Exception {
        double x1 = args.optDouble("x1", -1);
        double y1 = args.optDouble("y1", -1);
        double x2 = args.optDouble("x2", -1);
        double y2 = args.optDouble("y2", -1);
        if (x1 < 0 || y1 < 0 || x2 < 0 || y2 < 0) {
            return error("bad_args", "مختصات شروع و پایان کشیدن (x1,y1,x2,y2) لازم است.");
        }
        int duration = Math.max(80, Math.min(5000, args.optInt("duration_ms", 350)));
        JSONObject r = AssistantAccessibilityService.swipe((float) x1, (float) y1,
                (float) x2, (float) y2, duration);
        if (r.optBoolean("success", false)) {
            emit("↔️ صفحه کشیده شد", "info");
        }
        return r.toString();
    }

    private String waitForText(JSONObject args) throws Exception {
        String text = str(args, "text", "").trim();
        if (text.isEmpty()) {
            return error("bad_args", "متنی که باید منتظر ظاهر شدنش باشی مشخص نیست.");
        }
        int timeout = Math.max(1, Math.min(60, args.optInt("timeout_seconds", 10)));
        String target = TextUtil.normalizeFa(text);
        long deadline = System.currentTimeMillis() + timeout * 1000L;
        while (System.currentTimeMillis() < deadline) {
            JSONObject r = AssistantAccessibilityService.readScreen();
            if (r.optBoolean("success", false)) {
                String screen = TextUtil.normalizeFa(r.optString("screen", ""));
                if (screen.contains(target)) {
                    return ok().put("success", true).put("found", true).put("text", text)
                            .put("message", "متن «" + TextUtil.truncate(text, 40) + "» روی صفحه ظاهر شد.").toString();
                }
            }
            sleepQuietly(450);
        }
        return error("timeout", "بعد از " + TextUtil.toPersianDigits(String.valueOf(timeout))
                + " ثانیه متن «" + TextUtil.truncate(text, 40) + "» روی صفحه ظاهر نشد.");
    }

    private String getClipboard() throws Exception {
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                    || cm.getPrimaryClip().getItemCount() == 0) {
                return error("clipboard_empty", "کلیپ‌بورد خالی است.");
            }
            ClipData.Item item = cm.getPrimaryClip().getItemAt(0);
            CharSequence cs = item.coerceToText(ctx);
            String text = cs == null ? "" : cs.toString();
            if (text.trim().isEmpty()) {
                return error("clipboard_empty", "کلیپ‌بورد متن قابل خواندنی ندارد.");
            }
            return ok().put("success", true).put("text", text).toString();
        } catch (Exception e) {
            return error("clipboard_failed", "خواندن کلیپ‌بورد ممکن نشد.");
        }
    }

    private String setClipboard(JSONObject args) throws Exception {
        String text = str(args, "text", "");
        if (text.isEmpty()) {
            return error("bad_args", "متن برای گذاشتن در کلیپ‌بورد خالی است.");
        }
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                return error("clipboard_failed", "کلیپ‌بورد در دسترس نیست.");
            }
            ClipData clip = ClipData.newPlainText("همیار", text);
            // Android 13+ displays clipboard previews. Mark assistant-copied content
            // as sensitive to prevent passwords, codes, and private text leaking there.
            if (Build.VERSION.SDK_INT >= 24) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                clip.getDescription().setExtras(extras);
            }
            cm.setPrimaryClip(clip);
            emit("📋 متن در کلیپ‌بورد کپی شد", "info");
            return ok().put("success", true).put("length", text.length()).toString();
        } catch (Exception e) {
            return error("clipboard_failed", "نوشتن در کلیپ‌بورد ممکن نشد.");
        }
    }

    private String startMacroRecording(JSONObject args) throws Exception {
        String name = str(args, "name", "").trim();
        if (name.isEmpty()) {
            name = "ماکرو " + TextUtil.timeFa(System.currentTimeMillis());
        }
        JSONObject r = AssistantAccessibilityService.startRecording(name);
        if (r.optBoolean("success", false)) {
            emit("⏺ ضبط ماکرو شروع شد؛ حالا کارها را در برنامه‌ها انجام بده", "info");
        }
        return r.toString();
    }

    private String stopMacroRecording(JSONObject args) throws Exception {
        JSONObject r = AssistantAccessibilityService.stopRecording();
        if (!r.optBoolean("success", false)) {
            return r.toString();
        }
        JSONArray steps = r.optJSONArray("steps");
        int count = steps == null ? 0 : steps.length();
        if (count == 0) {
            return error("macro_empty", "هیچ مرحله‌ای ضبط نشد. موقع ضبط باید در برنامه‌ها روی دکمه‌ها بزنی یا متن تایپ کنی.");
        }
        String name = str(args, "name", r.optString("name", "")).trim();
        if (name.isEmpty()) {
            name = "ماکرو " + TextUtil.timeFa(System.currentTimeMillis());
        }
        StringBuilder summary = new StringBuilder();
        for (int i = 0; i < count; i++) {
            JSONObject s = steps.optJSONObject(i);
            if (s == null) {
                continue;
            }
            if (summary.length() > 0) {
                summary.append(" ← ");
            }
            String action = s.optString("action", "");
            String text = s.optString("text", "");
            if ("type".equals(action)) {
                summary.append("تایپ «").append(TextUtil.truncate(text, 40)).append("»");
            } else if ("long_click".equals(action)) {
                summary.append("نگه داشتن «").append(TextUtil.truncate(text.isEmpty() ? "صفحه" : text, 30)).append("»");
            } else {
                summary.append("کلیک «").append(TextUtil.truncate(text.isEmpty() ? "صفحه" : text, 30)).append("»");
            }
        }
        long id = notesStore.saveRecordedMacro(name, steps.toString(), summary.toString());
        if (id < 0) {
            return error("macro_failed", "ذخیره‌ی ماکروی ضبط‌شده ممکن نشد.");
        }
        ShortcutHelper.refresh(ctx);
        emit("🎬 ماکروی «" + TextUtil.truncate(name, 40) + "» با " + TextUtil.toPersianDigits(String.valueOf(count)) + " مرحله ذخیره شد", "info");
        return ok().put("success", true).put("id", id).put("name", name)
                .put("count", count).put("summary", summary.toString()).toString();
    }

    private String lookAtCamera(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.CAMERA)) {
            return permissionRequired(Manifest.permission.CAMERA, "برای عکس گرفتن با دوربین");
        }
        if (prefs.getApiKey().isEmpty()) {
            return error("no_api_key", "برای تحلیل تصویر به اینترنت و کلید API نیاز است.");
        }
        String question = str(args, "question", "").trim();
        if (question.isEmpty()) {
            question = "این تصویر چیست؟ کوتاه و دقیق توضیح بده و اگر متن مهمی دارد بخوان.";
        }
        File photo = null;
        try {
            try {
                photo = CameraCapture.captureJpeg(ctx);
            } catch (SecurityException e) {
                return permissionRequired(Manifest.permission.CAMERA, "برای عکس گرفتن با دوربین");
            } catch (Exception e) {
                return error("camera_failed", "عکس گرفتن ممکن نشد: "
                        + TextUtil.truncate(String.valueOf(e.getMessage()), 80));
            }
            String dataUrl = VisionHelper.fileToDataUrl(photo, 1280);
            if (dataUrl == null) {
                return error("camera_failed", "خواندن عکس گرفته‌شده ممکن نشد.");
            }
            try {
                JSONArray messages = new JSONArray();
                String sys = SystemPrompt.buildFor(ctx, prefs, notesStore)
                        + "\nکاربر از دوربین گوشی عکس گرفته و می‌خواهد درباره‌اش توضیح بدهی. فارسی، دقیق، کاربردی و مناسب شنیدن پاسخ بده.";
                messages.put(new JSONObject().put("role", "system").put("content", sys));
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("type", "text").put("text", question));
                parts.put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", dataUrl)));
                JSONObject user = new JSONObject();
                user.put("role", "user");
                user.put("content", parts);
                messages.put(user);
                AiClient.ChatResult res = AiClient.streamChat(
                        prefs.getBaseUrl(), prefs.getApiKey(), prefs.getChatModel(),
                        messages, null, prefs.getReasoningEffort(),
                        prefs.getOpenCodeSessionId(), null);
                prefs.addUsage((res.content == null ? 0 : res.content.length()) + 200);
                String answer = res.content == null ? "" : res.content.trim();
                if (answer.isEmpty()) {
                    return error("vision_failed", "پاسخی از مدل بینایی دریافت نشد.");
                }
                emit("📷 عکس گرفتم و تحلیل کردم", "info");
                return ok().put("success", true).put("answer", answer)
                        .put("note", "این پاسخ را به کاربر بگو یا کوتاه خلاصه کن.").toString();
            } catch (Exception e) {
                return error("vision_failed", "تحلیل تصویر ممکن نشد: "
                        + TextUtil.truncate(String.valueOf(e.getMessage()), 100));
            }
        } finally {
            if (photo != null) {
                //noinspection ResultOfMethodCallIgnored
                photo.delete();
            }
        }
    }

    // ------------------------------------------------------------------
    // Generic HTTPS webhook / HTTP request (Tasker, Home Assistant, custom APIs)
    // ------------------------------------------------------------------

    private String httpRequest(JSONObject args) throws Exception {
        String url = str(args, "url", "").trim();
        String method = str(args, "method", "GET").trim().toUpperCase();
        String body = str(args, "body", "");
        if (url.isEmpty()) {
            return error("bad_args", "نشانی URL خالی است.");
        }
        if (!url.startsWith("https://")) {
            return error("bad_args", "فقط نشانی‌های https مجاز هستند.");
        }
        if (!"GET".equals(method) && !"POST".equals(method) && !"PUT".equals(method)) {
            return error("bad_args", "متد باید GET، POST یا PUT باشد.");
        }
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setUseCaches(false);
            conn.setRequestProperty("User-Agent", "Hamyar/1.8");
            if (!body.isEmpty() || "POST".equals(method) || "PUT".equals(method)) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] payload = body.getBytes("UTF-8");
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(payload);
                    os.flush();
                } finally {
                    os.close();
                }
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (in != null) {
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, "UTF-8"));
                String line;
                while ((line = reader.readLine()) != null && sb.length() < 4000) {
                    sb.append(line).append('\n');
                }
                reader.close();
                in.close();
            }
            String response = TextUtil.truncate(sb.toString().trim(), 1500);
            boolean ok = code >= 200 && code < 300;
            emit("🌐 درخواست وب " + method + " انجام شد (" + code + ")", "info");
            JSONObject out = ok ? ok() : errorJson("http_failed", "سرور با کد " + code + " پاسخ داد.");
            out.put("status", code);
            out.put("response", response);
            return out.toString();
        } catch (Exception e) {
            return error("http_failed", "درخواست وب ممکن نشد: " + TextUtil.truncate(String.valueOf(e.getMessage()), 100));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------
    // Action audit log & journal
    // ------------------------------------------------------------------

    private String listRecentActions(JSONObject args) throws Exception {
        int count = Math.max(1, Math.min(50, args.optInt("count", 15)));
        JSONArray arr = new JSONArray();
        for (ChatStore.ActionItem a : notesStore.listActions(count)) {
            arr.put(new JSONObject()
                    .put("tool", a.tool)
                    .put("args", a.args)
                    .put("success", a.success)
                    .put("result", a.result)
                    .put("time", TextUtil.jalaliDateFa(a.createdAt) + " " + TextUtil.timeFa(a.createdAt)));
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("actions", arr);
        if (arr.length() == 0) {
            out.put("message", "هنوز اقدامی ثبت نشده است.");
        }
        return out.toString();
    }

    private String saveJournal(JSONObject args) throws Exception {
        String content = str(args, "content", "").trim();
        if (content.isEmpty()) {
            return error("bad_args", "متن ژورنال/خلاصه‌ی روز خالی است.");
        }
        long id = notesStore.addJournal(TextUtil.truncate(content, 4000));
        if (id < 0) {
            return error("journal_failed", "ذخیره‌ی ژورنال ممکن نشد.");
        }
        emit("📔 خلاصه‌ی روز ذخیره شد", "info");
        return ok().put("success", true).put("id", id).toString();
    }

    private String listJournal(JSONObject args) throws Exception {
        int count = Math.max(1, Math.min(60, args.optInt("count", 10)));
        JSONArray arr = new JSONArray();
        for (ChatStore.JournalItem j : notesStore.listJournal(count)) {
            arr.put(new JSONObject()
                    .put("date", TextUtil.jalaliDateFa(j.createdAt))
                    .put("time", TextUtil.timeFa(j.createdAt))
                    .put("content", j.content));
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("entries", arr);
        if (arr.length() == 0) {
            out.put("message", "هنوز ژورنالی ذخیره نشده است.");
        }
        return out.toString();
    }

    private String runScene(JSONObject args) throws Exception {
        String scene = str(args, "scene", "sleep").trim().toLowerCase();
        JSONArray steps = new JSONArray();
        String sceneFa;
        if ("sleep".equals(scene) || "night".equals(scene) || "خواب".equals(scene)) {
            scene = "sleep";
            sceneFa = "حالت خواب";
            steps.put(step("set_dnd", arg("mode", "silent")));
            steps.put(step("set_brightness", arg2("level", 10, "auto", false)));
            steps.put(step("set_auto_rotate", arg("on", false)));
            steps.put(step("set_screen_timeout", arg("seconds", 30)));
        } else if ("morning".equals(scene) || "صبح".equals(scene)) {
            scene = "morning";
            sceneFa = "حالت صبح";
            steps.put(step("set_dnd", arg("mode", "off")));
            steps.put(step("set_brightness", arg2("level", 70, "auto", true)));
            steps.put(step("set_auto_rotate", arg("on", true)));
            steps.put(step("set_screen_timeout", arg("seconds", 60)));
        } else if ("work".equals(scene) || "کار".equals(scene)) {
            scene = "work";
            sceneFa = "حالت کار";
            steps.put(step("set_dnd", arg("mode", "priority")));
            steps.put(step("set_brightness", arg2("level", 60, "auto", false)));
            steps.put(step("set_auto_rotate", arg("on", true)));
        } else if ("home".equals(scene) || "خانه".equals(scene)) {
            scene = "home";
            sceneFa = "حالت خانه";
            steps.put(step("set_dnd", arg("mode", "off")));
            steps.put(step("set_brightness", arg2("level", 80, "auto", true)));
            steps.put(step("set_auto_rotate", arg("on", true)));
        } else if ("driving".equals(scene) || "رانندگی".equals(scene)) {
            scene = "driving";
            sceneFa = "حالت رانندگی";
            steps.put(step("set_dnd", arg("mode", "priority")));
            steps.put(step("set_brightness", arg2("level", 85, "auto", false)));
            steps.put(step("set_auto_rotate", arg("on", true)));
        } else if ("cinema".equals(scene) || "سینما".equals(scene)) {
            scene = "cinema";
            sceneFa = "حالت سینما";
            steps.put(step("set_dnd", arg("mode", "silent")));
            steps.put(step("set_brightness", arg2("level", 20, "auto", false)));
            steps.put(step("set_auto_rotate", arg("on", false)));
        } else {
            return error("bad_args", "صحنه نامعتبر است. مقادیر: sleep، morning، work، home، driving، cinema.");
        }
        int okCount = 0;
        int failCount = 0;
        for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st == null) {
                continue;
            }
            try {
                JSONObject subArgs = st.optJSONObject("args");
                if (subArgs == null) {
                    subArgs = new JSONObject();
                }
                if (args.has("voice_pin") && !subArgs.has("voice_pin")) {
                    subArgs.put("voice_pin", args.optString("voice_pin"));
                }
                JSONObject r = new JSONObject(execute(st.optString("tool"), subArgs));
                if (r.optBoolean("success", false)) {
                    okCount++;
                } else {
                    failCount++;
                }
            } catch (Exception e) {
                failCount++;
            }
        }
        emit("🎬 " + sceneFa + " اجرا شد", "info");
        return ok().put("success", true).put("scene", scene).put("label", sceneFa)
                .put("applied", okCount).put("failed", failCount).toString();
    }

    private JSONObject step(String tool, JSONObject args) throws Exception {
        return new JSONObject().put("tool", tool).put("args", args);
    }

    private static JSONObject arg(String key, Object value) {
        JSONObject o = new JSONObject();
        try {
            o.put(key, value);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static JSONObject arg2(String k1, Object v1, String k2, Object v2) {
        JSONObject o = arg(k1, v1);
        try {
            o.put(k2, v2);
        } catch (Exception ignored) {
        }
        return o;
    }

    private String lookAtScreen(JSONObject args) throws Exception {
        if (!ScreenCaptureService.isActive()) {
            return specialAccessRequired("screen_capture", "دیدن تصویری صفحه",
                    "برای دیدن تصویری صفحه، از تنظیمات همیار > دسترسی‌ها > «فعال‌سازی دیدن تصویری صفحه» یک بار اجازه‌ی ضبط صفحه را بده.");
        }
        if (prefs.getApiKey().isEmpty()) {
            return error("no_api_key", "برای تحلیل تصویر صفحه به اینترنت و کلید API نیاز است.");
        }
        String question = str(args, "question", "").trim();
        if (question.isEmpty()) {
            question = "این صفحه چه چیزی نشان می‌دهد؟ اگر متن یا دکمه‌ی مهمی دارد بخوان و بگو چه کاری می‌شود کرد.";
        }
        File shot = null;
        try {
            try {
                shot = ScreenCaptureService.captureJpeg(ctx);
            } catch (Exception e) {
                return error("screen_capture_failed", "گرفتن تصویر صفحه ممکن نشد: "
                        + TextUtil.truncate(String.valueOf(e.getMessage()), 80));
            }
            String dataUrl = VisionHelper.fileToDataUrl(shot, 1280);
            if (dataUrl == null) {
                return error("screen_capture_failed", "خواندن تصویر صفحه ممکن نشد.");
            }
            try {
                JSONArray messages = new JSONArray();
                String sys = SystemPrompt.buildFor(ctx, prefs, notesStore)
                        + "\nکاربر از صفحه‌ی گوشی اسکرین‌شات گرفته و می‌خواهد درباره‌اش توضیح بدهی. فارسی، دقیق، کاربردی و مناسب شنیدن پاسخ بده. اگر کاربر خواسته روی چیزی بزنی، مختصات تقریبی (x,y) را هم بگو تا با tap_xy استفاده شود.";
                messages.put(new JSONObject().put("role", "system").put("content", sys));
                JSONArray parts = new JSONArray();
                parts.put(new JSONObject().put("type", "text").put("text", question));
                parts.put(new JSONObject().put("type", "image_url")
                        .put("image_url", new JSONObject().put("url", dataUrl)));
                JSONObject user = new JSONObject();
                user.put("role", "user");
                user.put("content", parts);
                messages.put(user);
                AiClient.ChatResult res = AiClient.streamChat(
                        prefs.getBaseUrl(), prefs.getApiKey(), prefs.getChatModel(),
                        messages, null, prefs.getReasoningEffort(),
                        prefs.getOpenCodeSessionId(), null);
                prefs.addUsage((res.content == null ? 0 : res.content.length()) + 200);
                String answer = res.content == null ? "" : res.content.trim();
                if (answer.isEmpty()) {
                    return error("vision_failed", "پاسخی از مدل بینایی دریافت نشد.");
                }
                emit("🖼 صفحه را دیدم و تحلیل کردم", "info");
                return ok().put("success", true).put("answer", answer)
                        .put("note", "این پاسخ را به کاربر بگو یا کوتاه خلاصه کن.").toString();
            } catch (Exception e) {
                return error("vision_failed", "تحلیل تصویر صفحه ممکن نشد: "
                        + TextUtil.truncate(String.valueOf(e.getMessage()), 100));
            }
        } finally {
            if (shot != null) {
                //noinspection ResultOfMethodCallIgnored
                shot.delete();
            }
        }
    }

    // ------------------------------------------------------------------
    // Tasks / to-do list & free calendar slot finder
    // ------------------------------------------------------------------

    private long parseDueTime(String dueText) {
        String s = TextUtil.normalizeDigits(dueText == null ? "" : dueText).trim()
                .replace('T', ' ').replace('/', '-');
        if (s.isEmpty()) {
            return 0L;
        }
        try {
            if (s.matches("\\d{1,2}:\\d{1,2}")) {
                String[] p = s.split(":");
                int h = Integer.parseInt(p[0]);
                int m = Integer.parseInt(p[1]);
                Calendar c = Calendar.getInstance();
                c.set(Calendar.HOUR_OF_DAY, h);
                c.set(Calendar.MINUTE, m);
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                if (c.getTimeInMillis() <= System.currentTimeMillis()) {
                    c.add(Calendar.DAY_OF_YEAR, 1);
                }
                return c.getTimeInMillis();
            }
            if (s.length() == 16) {
                s = s + ":00";
            }
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
            fmt.setLenient(false);
            Date d = fmt.parse(s);
            return d == null ? 0L : d.getTime();
        } catch (Exception e) {
            return 0L;
        }
    }

    private String addTask(JSONObject args) throws Exception {
        String title = str(args, "title", "").trim();
        if (title.isEmpty()) {
            return error("bad_args", "عنوان کار خالی است.");
        }
        String dueText = str(args, "due", "").trim();
        long dueAt = parseDueTime(dueText);
        if (!dueText.isEmpty() && dueAt <= 0) {
            return error("bad_args", "زمان کار نامعتبر است. قالب: YYYY-MM-DD HH:MM یا HH:MM.");
        }
        long id = notesStore.addTask(title, dueAt);
        if (id < 0) {
            return error("task_failed", "ذخیره‌ی کار ممکن نشد.");
        }
        long alarmId = -1;
        if (dueAt > System.currentTimeMillis() && args.optBoolean("remind", true)) {
            String label = "کار: " + TextUtil.truncate(title, 60);
            alarmId = notesStore.addAlarm("alarm", label, dueAt);
            if (alarmId > 0) {
                ChatStore.AlarmItem a = new ChatStore.AlarmItem();
                a.id = alarmId;
                a.kind = "alarm";
                a.label = label;
                a.triggerAt = dueAt;
                a.active = true;
                AlarmScheduler.schedule(ctx, a);
            }
        }
        String whenFa = dueAt > 0 ? TextUtil.jalaliDateFa(dueAt) + " ساعت " + TextUtil.timeFa(dueAt) : "";
        emit("✅ کار «" + TextUtil.truncate(title, 40) + "» ثبت شد" + (whenFa.isEmpty() ? "" : " (" + whenFa + ")"), "info");
        JSONObject out = ok().put("success", true).put("id", id).put("title", title);
        if (dueAt > 0) {
            out.put("due", whenFa);
        }
        if (alarmId > 0) {
            out.put("alarm_id", alarmId);
        }
        return out.toString();
    }

    private String listTasks(JSONObject args) throws Exception {
        boolean includeDone = args.optBoolean("include_done", false);
        JSONArray arr = new JSONArray();
        long now = System.currentTimeMillis();
        for (ChatStore.TaskItem t : notesStore.listTasks(includeDone)) {
            JSONObject o = new JSONObject();
            o.put("id", t.id);
            o.put("title", t.title);
            o.put("done", t.done);
            if (t.dueAt > 0) {
                o.put("due", TextUtil.jalaliDateFa(t.dueAt) + " " + TextUtil.timeFa(t.dueAt));
                o.put("overdue", !t.done && t.dueAt < now);
            }
            arr.put(o);
        }
        JSONObject out = ok();
        out.put("count", arr.length());
        out.put("tasks", arr);
        if (arr.length() == 0) {
            out.put("message", includeDone ? "هیچ کاری ثبت نشده است." : "کار انجام‌نشده‌ای وجود ندارد.");
        }
        return out.toString();
    }

    private ChatStore.TaskItem findTask(String query) {
        String q = TextUtil.normalizeFa(query == null ? "" : query);
        if (q.isEmpty()) {
            return null;
        }
        long asId = -1;
        try {
            asId = Long.parseLong(TextUtil.normalizeDigits(query).trim());
        } catch (Exception ignored) {
        }
        ChatStore.TaskItem best = null;
        int bestScore = 0;
        for (ChatStore.TaskItem t : notesStore.listTasks(false)) {
            String title = TextUtil.normalizeFa(t.title);
            int score = 0;
            if (asId > 0 && t.id == asId) {
                score = 100;
            } else if (title.equals(q)) {
                score = 100;
            } else if (title.contains(q) || q.contains(title)) {
                score = 85;
            } else if (Phonetic.queryNameScore(q, title) >= 70) {
                score = 70;
            }
            if (score > bestScore) {
                bestScore = score;
                best = t;
            }
        }
        return best;
    }

    private String completeTask(JSONObject args) throws Exception {
        String query = str(args, "title", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "عنوان یا شماره‌ی کار برای تیک زدن مشخص نیست.");
        }
        ChatStore.TaskItem t = findTask(query);
        if (t == null) {
            return error("task_not_found", "کاری با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        notesStore.setTaskDone(t.id, true);
        // Cancel a matching pending task alarm if there is one.
        for (ChatStore.AlarmItem a : notesStore.listAlarms(true)) {
            if (a.label != null && a.label.startsWith("کار: ")
                    && TextUtil.normalizeFa(a.label).contains(TextUtil.normalizeFa(t.title))) {
                AlarmScheduler.cancel(ctx, a.id);
                notesStore.setAlarmActive(a.id, false);
            }
        }
        emit("✅ کار «" + TextUtil.truncate(t.title, 40) + "» انجام شد", "info");
        return ok().put("success", true).put("id", t.id).put("title", t.title).toString();
    }

    private String deleteTask(JSONObject args) throws Exception {
        String query = str(args, "title", str(args, "query", "")).trim();
        if (query.isEmpty()) {
            return error("bad_args", "عنوان یا شماره‌ی کار برای حذف مشخص نیست.");
        }
        ChatStore.TaskItem t = findTask(query);
        if (t == null) {
            return error("task_not_found", "کاری با «" + TextUtil.truncate(query, 40) + "» پیدا نشد.");
        }
        notesStore.deleteTask(t.id);
        emit("🗑️ کار «" + TextUtil.truncate(t.title, 40) + "» حذف شد", "info");
        return ok().put("success", true).put("title", t.title).toString();
    }

    private String findFreeTime(JSONObject args) throws Exception {
        if (!Ui.has(ctx, Manifest.permission.READ_CALENDAR)) {
            return permissionRequired(Manifest.permission.READ_CALENDAR, "برای بررسی تقویم و پیدا کردن زمان خالی");
        }
        int duration = Math.max(15, Math.min(480, args.optInt("duration_minutes", 60)));
        String dateText = str(args, "date", "").trim().replace('/', '-');
        Calendar day = Calendar.getInstance();
        if (!dateText.isEmpty()) {
            try {
                SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
                fmt.setLenient(false);
                Date d = fmt.parse(TextUtil.normalizeDigits(dateText));
                if (d != null) {
                    day.setTime(d);
                }
            } catch (Exception e) {
                return error("bad_args", "تاریخ نامعتبر است. قالب: YYYY-MM-DD");
            }
        }
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        long dayStart = day.getTimeInMillis();
        long dayEnd = dayStart + 24L * 3600L * 1000L;
        int startHour = 9;
        int endHour = 22;
        String[] ds = str(args, "day_start", "09:00").split(":");
        String[] de = str(args, "day_end", "22:00").split(":");
        try {
            startHour = Math.max(0, Math.min(23, Integer.parseInt(TextUtil.normalizeDigits(ds[0]).trim())));
            endHour = Math.max(1, Math.min(24, Integer.parseInt(TextUtil.normalizeDigits(de[0]).trim())));
        } catch (Exception ignored) {
        }
        long windowStart = Math.max(dayStart + startHour * 3600L * 1000L, System.currentTimeMillis() + 60000L);
        long windowEnd = dayStart + endHour * 3600L * 1000L;
        if (windowEnd <= windowStart) {
            return error("no_free_time", "برای این روز زمانی باقی نمانده است.");
        }
        List<long[]> busy = new ArrayList<>();
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(CalendarContract.Events.CONTENT_URI,
                    new String[]{CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND},
                    CalendarContract.Events.DELETED + " = 0 AND " + CalendarContract.Events.DTSTART + " < ? AND "
                            + CalendarContract.Events.DTEND + " > ?",
                    new String[]{String.valueOf(dayEnd), String.valueOf(dayStart)},
                    CalendarContract.Events.DTSTART + " ASC");
            if (c != null) {
                while (c.moveToNext()) {
                    long s = c.getLong(0);
                    long e = c.isNull(1) ? s + 3600000L : c.getLong(1);
                    busy.add(new long[]{Math.max(s, windowStart), Math.min(e, windowEnd)});
                }
            }
        } catch (SecurityException e) {
            return permissionRequired(Manifest.permission.READ_CALENDAR, "برای بررسی تقویم");
        } finally {
            if (c != null) {
                c.close();
            }
        }
        long need = duration * 60000L;
        JSONArray slots = new JSONArray();
        long cursor = windowStart;
        for (long[] b : busy) {
            if (b[1] <= b[0]) {
                continue;
            }
            if (b[0] - cursor >= need) {
                slots.put(slotJson(cursor, cursor + need, duration));
                if (slots.length() >= 3) {
                    break;
                }
            }
            if (b[1] > cursor) {
                cursor = b[1];
            }
        }
        if (slots.length() < 3 && windowEnd - cursor >= need) {
            slots.put(slotJson(cursor, cursor + need, duration));
        }
        JSONObject out = ok();
        out.put("date", TextUtil.jalaliDateFa(dayStart));
        out.put("duration_minutes", duration);
        out.put("slots", slots);
        if (slots.length() == 0) {
            out.put("message", "زمان خالی " + TextUtil.toPersianDigits(String.valueOf(duration))
                    + " دقیقه‌ای در این بازه پیدا نشد.");
        }
        return out.toString();
    }

    private JSONObject slotJson(long start, long end, int duration) throws Exception {
        return new JSONObject()
                .put("start", TextUtil.timeFa(start))
                .put("end", TextUtil.timeFa(end))
                .put("start_full", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(start)))
                .put("duration_minutes", duration);
    }

    private String homeAssistant(JSONObject args) throws Exception {
        String base = prefs.getHomeAssistantUrl();
        String token = prefs.getHomeAssistantToken();
        if (base.isEmpty() || token.isEmpty()) {
            return error("ha_not_configured", "آدرس و توکن Home Assistant در تنظیمات همیار وارد نشده است.");
        }
        String entityId = str(args, "entity_id", "").trim();
        String action = str(args, "action", "toggle").trim().toLowerCase();
        if (entityId.isEmpty() || !entityId.contains(".")) {
            return error("bad_args", "شناسه‌ی موجودیت (مثل light.living_room) لازم است.");
        }
        if (!"turn_on".equals(action) && !"turn_off".equals(action) && !"toggle".equals(action)) {
            return error("bad_args", "عملیات نامعتبر است. مقادیر: turn_on، turn_off، toggle.");
        }
        String domain = entityId.substring(0, entityId.indexOf('.'));
        String url = base;
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return error("ha_not_configured", "آدرس Home Assistant باید با http یا https شروع شود.");
        }
        url = url + "/api/services/" + domain + "/" + action;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            JSONObject body = new JSONObject().put("entity_id", entityId);
            byte[] payload = body.toString().getBytes("UTF-8");
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(payload);
                os.flush();
            } finally {
                os.close();
            }
            int code = conn.getResponseCode();
            boolean ok = code >= 200 && code < 300;
            emit("🏠 دستور Home Assistant برای " + entityId + " ارسال شد", "info");
            JSONObject out = ok ? ok() : errorJson("ha_failed", "Home Assistant با کد " + code + " پاسخ داد.");
            out.put("status", code);
            out.put("entity_id", entityId);
            out.put("action", action);
            return out.toString();
        } catch (Exception e) {
            return error("ha_failed", "ارتباط با Home Assistant ممکن نشد: "
                    + TextUtil.truncate(String.valueOf(e.getMessage()), 100));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String securityReport() throws Exception {
        JSONObject out = ok();
        List<String> missing = Ui.missingPermissions(ctx);
        out.put("missing_runtime_permissions", new JSONArray(missing));
        out.put("all_runtime_permissions", missing.isEmpty());
        JSONObject access = new JSONObject();
        access.put("accessibility", Ui.isAccessibilityEnabled(ctx));
        access.put("notification_access", Ui.isNotificationAccessEnabled(ctx));
        access.put("overlay", Ui.canDrawOverlays(ctx));
        access.put("device_admin", SystemControls.isDeviceAdminActive(ctx));
        access.put("write_settings", SystemControls.isWriteSettingsEnabled(ctx));
        access.put("dnd_access", SystemControls.isDndAccessEnabled(ctx));
        access.put("screen_capture", ScreenCaptureService.isActive());
        out.put("special_access", access);
        JSONObject modes = new JSONObject();
        modes.put("autonomy", prefs.isAutonomyMode());
        modes.put("background", prefs.isBackgroundAssistantEnabled());
        modes.put("driving", prefs.isDrivingMode());
        modes.put("guest", prefs.isGuestMode());
        modes.put("private_mode", prefs.isPrivateMode());
        modes.put("translation", prefs.isTranslationMode());
        modes.put("voice_pin_enabled", !prefs.getVoicePin().isEmpty());
        modes.put("proactive_alerts", prefs.isProactiveAlerts());
        modes.put("auto_reply_driving", prefs.isAutoReplyDriving());
        out.put("modes", modes);
        out.put("active_voice_profile", prefs.getActiveVoiceName());
        out.put("active_voice_role", prefs.getActiveVoiceRole());
        out.put("usage_requests", prefs.getUsageRequests());
        out.put("usage_tokens_approx", prefs.getUsageChars() / 4);
        out.put("token_budget", prefs.getTokenBudget());
        out.put("api_key_stored_encrypted", true);
        return out.toString();
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static void sleepQuietly(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Null-safe string arg: JSON null / explicit null never turns into the literal "null". */
    private static List<String> searchTokens(String query) {
        List<String> out = new ArrayList<>();
        String norm = TextUtil.normalizeFa(query == null ? "" : query);
        for (String t : norm.split("\\s+")) {
            String s = t.trim();
            if (s.length() >= 2 && !out.contains(s)) {
                out.add(s);
            }
        }
        return out;
    }

    private static boolean matchesAnyToken(String haystack, List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return false;
        }
        for (String t : tokens) {
            if (haystack.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private static String str(JSONObject o, String key, String def) {
        if (o == null || !o.has(key) || o.isNull(key)) {
            return def;
        }
        String v = o.optString(key, def);
        return v == null ? def : v;
    }

    private static String str(JSONObject o, String key) {
        return str(o, key, "");
    }

    private JSONObject ok() {
        try {
            return new JSONObject().put("success", true);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static JSONObject errorJson(String code, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("error", code);
            o.put("message", message);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String error(String code, String message) {
        return errorJson(code, message).toString();
    }

    private String permissionRequired(String permission, String why) {
        boolean roleRequired = Ui.requiresDefaultAssistantRole(permission)
                && !Ui.isDefaultAssistant(ctx);
        if (!roleRequired) {
            requestPermission(permission);
        }
        JSONObject o = new JSONObject();
        try {
            o.put("error", "permission_required");
            o.put("permission", Ui.permissionLabel(ctx, permission));
            if (roleRequired) {
                o.put("needs_default_assistant", true);
                o.put("message", "برای دسترسی به «" + Ui.permissionLabel(ctx, permission)
                        + "» ابتدا باید همیار را در تنظیمات اندروید به‌عنوان دستیار پیش‌فرض انتخاب کنی؛"
                        + " سپس از ویزارد مجوزها این دسترسی را فعال کن.");
            } else {
                o.put("message", "دسترسی «" + Ui.permissionLabel(ctx, permission) + "» فعال نیست"
                        + (why == null || why.isEmpty() ? "" : " (" + why + ")")
                        + ". کاربر باید آن را فعال کند.");
            }
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    /** Special-access (settings screen) permission error, never triggers a runtime dialog. */
    private String specialAccessRequired(String key, String label, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("error", "permission_required");
            o.put("permission", key);
            o.put("needs_settings_access", true);
            o.put("message", message);
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    private void requestPermission(final String permission) {
        final Activity a = activityRef.get();
        if (a == null) {
            return;
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (!Ui.has(a, permission) && Ui.canRequestPermission(a, permission)) {
                    try {
                        a.requestPermissions(new String[]{permission}, Ui.REQ_DYNAMIC_PERMISSION);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }
}
