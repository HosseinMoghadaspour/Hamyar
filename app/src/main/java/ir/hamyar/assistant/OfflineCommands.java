package ir.hamyar.assistant;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline/local command handler for common deterministic requests.
 * Runs without internet or API key: time, date, flashlight, volume, open app, alarm,
 * timer, screen control, Wi-Fi, Bluetooth, DND, notes, calls, SMS and battery status.
 */
public final class OfflineCommands {

    private static final Pattern TIME_PATTERN = Pattern.compile("(\\d{1,2})\\s*[:：]\\s*(\\d{1,2})");
    private static final Pattern NUMBER_PATTERN = Pattern.compile("(\\d+)");

    private OfflineCommands() {
    }

    @SuppressWarnings("deprecation")
    public static boolean isOnline(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception e) {
            return false;
        }
    }

    /** Returns a natural Persian reply if handled locally, otherwise null. */
    public static String tryHandle(Context context, ToolExecutor executor, AppPrefs prefs, String raw) {
        if (raw == null || executor == null) {
            return null;
        }
        String original = raw.trim();
        if (original.isEmpty()) {
            return null;
        }
        String norm = TextUtil.normalizeFa(original).replace('\u200c', ' ').trim();
        norm = fixSttErrors(norm);
        String digits = TextUtil.normalizeDigits(norm);

        // Time / date / identity / battery
        if (looksLikeTimeQuestion(norm)) {
            return "الان ساعت " + TextUtil.timeFa(System.currentTimeMillis()) + " است.";
        }
        if (norm.contains("امروز") && (norm.contains("چندم") || norm.contains("چندمه")
                || norm.contains("تاریخ") || norm.contains("چه روز"))) {
            return "امروز " + TextUtil.jalaliLongFa(System.currentTimeMillis()) + " است.";
        }
        if (norm.contains("باتری") && (norm.contains("چقدر") || norm.contains("چند")
                || norm.contains("درصد") || norm.contains("وضعیت"))) {
            return "باتری الان " + Ui.batterySummary(context) + " است.";
        }
        if (norm.contains("اسمت چیه") || norm.contains("کی هستی") || norm.equals("تو کی هستی")) {
            return "من همیار هستم، دستیار صوتی گوشیت. الان بدون اینترنت هم دستورهای ساده‌ات را انجام می‌دهم.";
        }

        // Scenes
        if (containsAny(norm, "حالت خواب", "بخواب", "خوابم میاد", "خوابم می‌آید")) {
            return reply(executor, "run_scene", arg("scene", "sleep"), "حالت خواب فعال شد.");
        }
        if (containsAny(norm, "حالت صبح", "صبح بخیر")) {
            return reply(executor, "run_scene", arg("scene", "morning"), "حالت صبح فعال شد.");
        }
        if (containsAny(norm, "حالت کار", "حالت کاری")) {
            return reply(executor, "run_scene", arg("scene", "work"), "حالت کار فعال شد.");
        }
        if (containsAny(norm, "حالت سینما")) {
            return reply(executor, "run_scene", arg("scene", "cinema"), "حالت سینما فعال شد.");
        }
        if (containsAny(norm, "حالت رانندگی", "حالت رانندگی")) {
            return reply(executor, "run_scene", arg("scene", "driving"), "حالت رانندگی فعال شد.");
        }

        // Flashlight
        if (norm.contains("چراغ قوه") || norm.contains("چراغ قوه") || norm.contains("فلاش")) {
            if (containsAny(norm, "خاموش", "ببند", "خفه")) {
                return reply(executor, "toggle_flashlight", arg("on", false),
                        "چراغ‌قوه خاموش شد.");
            }
            if (containsAny(norm, "روشن", "باز", "بزن")) {
                return reply(executor, "toggle_flashlight", arg("on", true),
                        "چراغ‌قوه روشن شد.");
            }
        }

        // Volume
        if (norm.contains("صدا") && (norm.contains("کم") || norm.contains("زیاد") || norm.contains("بیشتر")
                || norm.contains("کمتر") || norm.contains("درصد") || norm.contains("بی صدا") || norm.contains("ساکت")
                || norm.contains("حداکثر") || norm.contains("بلند"))) {
            int level = parseVolume(norm, digits);
            if (level >= 0) {
                JSONObject vargs = arg("level", level);
                put(vargs, "stream", "media");
                return reply(executor, "set_volume", vargs,
                        "صدا روی " + TextUtil.toPersianDigits(String.valueOf(level)) + " درصد تنظیم شد.");
            }
        }

        // Screen on/off/lock
        if (norm.contains("صفحه") || norm.contains("گوشی")) {
            if (containsAny(norm, "خاموش کن", "خاموشش کن", "قفل کن", "ببند")) {
                return reply(executor, "screen_control", arg("on", false),
                        "صفحه خاموش و قفل شد.");
            }
            if (containsAny(norm, "روشن کن", "روشنش کن", "بیدار کن")) {
                return reply(executor, "screen_control", arg("on", true),
                        "صفحه روشن شد.");
            }
        }

        // Wi-Fi
        if (norm.contains("وای فای") || norm.contains("وایفای") || norm.contains("wifi")) {
            if (containsAny(norm, "خاموش", "قطع", "ببند")) {
                return reply(executor, "toggle_wifi", arg("on", false), "وای‌فای خاموش شد.");
            }
            if (containsAny(norm, "روشن", "باز", "وصل")) {
                return reply(executor, "toggle_wifi", arg("on", true), "وای‌فای روشن شد.");
            }
        }

        // Bluetooth
        if (norm.contains("بلوتوث")) {
            if (containsAny(norm, "خاموش", "ببند")) {
                return reply(executor, "toggle_bluetooth", arg("on", false), "بلوتوث خاموش شد.");
            }
            if (containsAny(norm, "روشن", "باز")) {
                return reply(executor, "toggle_bluetooth", arg("on", true), "بلوتوث روشن شد.");
            }
        }

        // Do Not Disturb
        if (norm.contains("مزاحم نشوید") || norm.contains("مزاحم نشو") || norm.contains("do not disturb")) {
            if (containsAny(norm, "خاموش", "باز", "ببند")) {
                return reply(executor, "set_dnd", arg("mode", "off"), "حالت مزاحم نشوید خاموش شد.");
            }
            if (containsAny(norm, "روشن", "فعال", "بزن")) {
                return reply(executor, "set_dnd", arg("mode", "silent"), "حالت مزاحم نشوید روشن شد.");
            }
        }

        // Notes
        if (startsWithAny(norm, "یادداشت کن", "یادداشت کن که", "یادم باشه", "یادم باشد", "به خاطر بسپار")) {
            String text = stripPrefix(original, "یادداشت کن", "یادداشت کن که", "یادم باشه", "یادم باشد", "به خاطر بسپار");
            if (!text.isEmpty()) {
                return reply(executor, "add_note", arg("text", text),
                        "یادداشت ذخیره شد.");
            }
        }
        if (norm.contains("یادداشت") && containsAny(norm, "چیه", "چی هست", "نشون", "بگو", "لیست")) {
            return reply(executor, "list_notes", new JSONObject(), "یادداشت‌ها را گفتم.");
        }

        // Alarm
        if (norm.contains("زنگ") || norm.contains("آلارم") || norm.contains("الارم")) {
            int[] hm = parseTime(norm, digits);
            if (hm != null) {
                JSONObject args = arg("hour", hm[0]);
                put(args, "minute", hm[1]);
                put(args, "label", "آلارم همیار");
                return reply(executor, "set_alarm", args,
                        "زنگ برای ساعت " + TextUtil.toPersianDigits(TextUtil.pad2(hm[0]) + ":" + TextUtil.pad2(hm[1])) + " تنظیم شد.");
            }
        }

        // Timer
        if (norm.contains("تایمر")) {
            int seconds = parseDurationSeconds(norm, digits);
            if (seconds > 0) {
                JSONObject args = arg("seconds", seconds);
                put(args, "label", "تایمر همیار");
                return reply(executor, "set_timer", args, "تایمر تنظیم شد.");
            }
        }

        // Call
        if (norm.contains("زنگ بزن") || norm.contains("تماس بگیر") || norm.contains("تماس بزن")) {
            String name = extractContact(norm);
            if (!name.isEmpty()) {
                JSONObject args = arg("name", name);
                put(args, "confirmed", true);
                return reply(executor, "call_contact", args, "در حال تماس با " + name + ".");
            }
        }

        // SMS
        if (norm.contains("پیامک بده") || norm.contains("اس ام اس بده")) {
            int idx = norm.contains("پیامک بده") ? norm.indexOf("پیامک بده") : norm.indexOf("اس ام اس بده");
            String left = norm.substring(0, idx).trim();
            String msg = norm.substring(idx + (norm.contains("پیامک بده") ? "پیامک بده".length() : "اس ام اس بده".length())).trim();
            left = stripPrefix(left, "به", "برای");
            msg = msg.replaceFirst("^[:：\\s]+", "").trim();
            // Use the original text for the message body so punctuation/emoji stay intact where possible.
            int origIdx = original.indexOf("پیامک بده");
            if (origIdx < 0) {
                origIdx = original.indexOf("اس ام اس بده");
            }
            if (origIdx >= 0) {
                String origMsg = original.substring(origIdx + (original.contains("پیامک بده") ? "پیامک بده".length() : "اس ام اس بده".length()));
                origMsg = origMsg.replaceFirst("^[:：\\s]+", "").trim();
                if (!origMsg.isEmpty()) {
                    msg = origMsg;
                }
            }
            if (!left.isEmpty() && !msg.isEmpty()) {
                JSONObject args = arg("recipient", left);
                put(args, "message", msg);
                put(args, "confirmed", true);
                return reply(executor, "send_sms", args, "پیامک برای " + left + " فرستاده شد.");
            }
        }

        // Open app (last, so "برنامه X رو باز کن" doesn't collide with other commands)
        if (norm.contains("باز کن") || norm.contains("بازکن") || norm.contains("اجرا کن")) {
            String app = extractAppName(norm);
            if (!app.isEmpty() && !containsAny(app, "صفحه", "وای فای", "بلوتوث", "چراغ", "پیامک")) {
                JSONObject args = arg("app_name", app);
                return reply(executor, "open_app", args, "برنامه‌ی «" + app + "» باز شد.");
            }
        }
        return null;
    }

    /** Fixes common Persian speech-to-text mistakes for offline commands. */
    private static String fixSttErrors(String s) {
        String t = s == null ? "" : s;
        t = t.replace("چراق", "چراغ")
                .replace("چراغقوه", "چراغ قوه")
                .replace("چراغوه", "چراغ قوه")
                .replace("چراغ قوه", "چراغ قوه")
                .replace("بلوتوس", "بلوتوث")
                .replace("بلوتوث", "بلوتوث")
                .replace("وایفای", "وای فای")
                .replace("وای فای", "وای فای")
                .replace("وای فای", "وای فای")
                .replace("پیام ک", "پیامک")
                .replace("اس ام اس", "پیامک")
                .replace("اسمس", "پیامک")
                .replace("تیمیر", "تایمر")
                .replace("تایمر", "تایمر")
                .replace("یاد داشت", "یادداشت")
                .replace("صفه", "صفحه")
                .replace("خامش", "خاموش")
                .replace("روشَن", "روشن")
                .replace("روشن", "روشن")
                .replace("گوشی", "گوشی")
                .replace("ساعت", "ساعت")
                .replace("زنگ", "زنگ")
                .replace("آلارم", "آلارم")
                .replace("مزاحم نشوید", "مزاحم نشوید")
                .replace("مزاحم نشو", "مزاحم نشو");
        return t;
    }

    private static JSONObject arg(String key, Object value) {
        JSONObject o = new JSONObject();
        put(o, key, value);
        return o;
    }

    private static void put(JSONObject o, String key, Object value) {
        try {
            o.put(key, value);
        } catch (Exception ignored) {
        }
    }

    private static boolean looksLikeTimeQuestion(String norm) {
        if (norm.contains("ساعت") && (norm.contains("چند") || norm.contains("چنده") || norm.contains("چند است")
                || norm.contains("چیست") || norm.equals("ساعت") || norm.contains("ساعت الان"))) {
            return !norm.contains("زنگ") && !norm.contains("آلارم") && !norm.contains("الارم") && !norm.contains("تنظیم");
        }
        return false;
    }

    private static boolean containsAny(String s, String... parts) {
        for (String p : parts) {
            if (s.contains(p)) {
                return true;
            }
        }
        return false;
    }

    private static boolean startsWithAny(String s, String... prefixes) {
        for (String p : prefixes) {
            if (s.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private static String stripPrefix(String text, String... prefixes) {
        String t = text == null ? "" : text.trim();
        for (String p : prefixes) {
            if (t.startsWith(p)) {
                return t.substring(p.length()).trim();
            }
        }
        return t;
    }

    private static String reply(ToolExecutor executor, String tool, JSONObject args, String okMessage) {
        try {
            String raw = executor.execute(tool, args);
            JSONObject o = new JSONObject(raw);
            if (o.optBoolean("success", false)) {
                return okMessage;
            }
            String msg = o.optString("message", "");
            if (msg != null && !msg.isEmpty()) {
                return msg;
            }
            String err = o.optString("error", "");
            if ("accessibility_not_enabled".equals(err)) {
                return "برای این کار سرویس دسترسی کامل باید فعال باشد.";
            }
            return "انجام این کار ممکن نشد.";
        } catch (Exception e) {
            return "انجام این کار ممکن نشد.";
        }
    }

    private static int parseVolume(String norm, String digits) {
        if (norm.contains("بی صدا") || norm.contains("ساکت") || norm.contains("قطع صدا")) {
            return 0;
        }
        Matcher m = NUMBER_PATTERN.matcher(digits);
        if (m.find()) {
            try {
                int v = Integer.parseInt(m.group(1));
                if (v >= 0 && v <= 100) {
                    return v;
                }
            } catch (Exception ignored) {
            }
        }
        if (norm.contains("حداکثر") || norm.contains("کامل")) {
            return 100;
        }
        if (norm.contains("کمتر") || norm.contains("کم")) {
            return 30;
        }
        if (norm.contains("بیشتر") || norm.contains("زیاد") || norm.contains("بلند")) {
            return 80;
        }
        return -1;
    }

    private static int[] parseTime(String norm, String digits) {
        Matcher m = TIME_PATTERN.matcher(digits);
        if (m.find()) {
            try {
                int h = Integer.parseInt(m.group(1));
                int min = Integer.parseInt(m.group(2));
                if (h >= 0 && h <= 23 && min >= 0 && min <= 59) {
                    return new int[]{h, min};
                }
            } catch (Exception ignored) {
            }
        }
        // "ساعت ۷" or "ساعت 7"
        Matcher n = NUMBER_PATTERN.matcher(digits);
        if (norm.contains("ساعت") && n.find()) {
            try {
                int h = Integer.parseInt(n.group(1));
                if (h >= 0 && h <= 23) {
                    return new int[]{h, 0};
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static int parseDurationSeconds(String norm, String digits) {
        Matcher m = NUMBER_PATTERN.matcher(digits);
        if (!m.find()) {
            return -1;
        }
        int n;
        try {
            n = Integer.parseInt(m.group(1));
        } catch (Exception e) {
            return -1;
        }
        if (norm.contains("ساعت")) {
            return n * 3600;
        }
        if (norm.contains("دقیقه")) {
            return n * 60;
        }
        if (norm.contains("ثانیه")) {
            return n;
        }
        return n * 60;
    }

    private static String extractContact(String norm) {
        String s = norm;
        s = s.replace("زنگ بزن", " ").replace("تماس بگیر", " ").replace("تماس بزن", " ");
        s = s.replaceFirst("^(لطفا|لطفاً)?\\s*", "");
        s = stripPrefix(s, "به", "با");
        s = s.replace(" رو ", " ").replace(" را ", " ").trim();
        s = s.replaceFirst("\\s+", " ");
        return s.trim();
    }

    private static String extractAppName(String norm) {
        String s = norm;
        if (s.contains("برو")) {
            s = s.substring(s.indexOf("برو") + 3).trim();
        }
        s = stripPrefix(s, "لطفا", "لطفاً", "برنامه", "اپ", "نرم افزار", "نرم‌افزار");
        s = s.replace("باز کن", " ").replace("بازکن", " ").replace("اجرا کن", " ").trim();
        s = s.replace(" رو ", " ").replace(" را ", " ").trim();
        s = s.replaceFirst("^(به|توی|تو|داخل)\\s+", "").trim();
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }
}
