package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.SearchManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.telephony.SmsManager;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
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

    private void emit(String text, String kind) {
        if (listener != null) {
            listener.onEvent(text, kind);
        }
    }

    public String execute(String name, JSONObject args) {
        if (args == null) {
            args = new JSONObject();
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
            }
            return error("unknown_tool", "ابزار ناشناخته: " + name);
        } catch (Throwable t) {
            return error("tool_error", "اجرای ابزار «" + name + "» ممکن نشد: "
                    + (t.getMessage() == null ? t.getClass().getSimpleName() : TextUtil.truncate(t.getMessage(), 120)));
        }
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
            case "sound":
                action = Settings.ACTION_SOUND_SETTINGS;
                label = "صدا";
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
            Intent i = new Intent(action);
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
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR, hour);
            i.putExtra(AlarmClock.EXTRA_MINUTES, minute);
            i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            String hhmm = TextUtil.toPersianDigits(TextUtil.pad2(hour) + ":" + TextUtil.pad2(minute));
            emit("⏰ زنگ برای ساعت " + hhmm + " تنظیم شد", "info");
            return ok().put("success", true).put("time", hhmm).toString();
        } catch (Exception e) {
            return error("alarm_failed", "برنامه‌ی ساعت/آلارم روی گوشی پیدا نشد.");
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
            Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
            i.putExtra(AlarmClock.EXTRA_LENGTH, seconds);
            i.putExtra(AlarmClock.EXTRA_MESSAGE, label);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            emit("⏱️ تایمر " + durationFa(seconds) + " تنظیم شد", "info");
            return ok().put("success", true).toString();
        } catch (Exception e) {
            return error("timer_failed", "برنامه‌ی ساعت/تایمر روی گوشی پیدا نشد.");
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
        for (Message m : msgs) {
            chat.put(new JSONObject()
                    .put("role", m.role)
                    .put("text", TextUtil.truncate(m.content, 400))
                    .put("date", TextUtil.jalaliDateFa(m.createdAt) + " " + TextUtil.timeFa(m.createdAt)));
        }
        String qNorm = TextUtil.normalizeFa(query);
        JSONArray notes = new JSONArray();
        for (ChatStore.Note n : notesStore.listNotes(50)) {
            if (TextUtil.normalizeFa(n.text).contains(qNorm)) {
                notes.put(new JSONObject().put("text", n.text).put("date", TextUtil.jalaliDateFa(n.createdAt)));
            }
        }
        JSONArray memories = new JSONArray();
        for (ChatStore.Memory m : notesStore.listMemories(80)) {
            if (TextUtil.normalizeFa(m.content).contains(qNorm)) {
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
    // Helpers
    // ------------------------------------------------------------------

    /** Null-safe string arg: JSON null / explicit null never turns into the literal "null". */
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
        requestPermission(permission);
        JSONObject o = new JSONObject();
        try {
            o.put("error", "permission_required");
            o.put("permission", Ui.permissionLabel(ctx, permission));
            o.put("message", "دسترسی «" + Ui.permissionLabel(ctx, permission) + "» فعال نیست"
                    + (why == null || why.isEmpty() ? "" : " (" + why + ")")
                    + ". کاربر باید آن را فعال کند.");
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
                if (!Ui.has(a, permission)) {
                    try {
                        a.requestPermissions(new String[]{permission}, Ui.REQ_DYNAMIC_PERMISSION);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }
}
