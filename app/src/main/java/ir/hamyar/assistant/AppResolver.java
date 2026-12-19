package ir.hamyar.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.Telephony;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves Persian/English app names to installed apps and launches them. */
public final class AppResolver {

    private static List<Entry> cachedApps;

    private static final Map<String, String[]> ALIASES = new LinkedHashMap<>();
    private static final Map<String, String[]> ALIASES_NORM = new LinkedHashMap<>();

    static {
        ALIASES.put("واتساپ", new String[]{"com.whatsapp", "whatsapp", "واتساپ"});
        ALIASES.put("واتس اپ", new String[]{"com.whatsapp", "whatsapp", "واتساپ"});
        ALIASES.put("واتس", new String[]{"com.whatsapp", "whatsapp", "واتساپ"});
        ALIASES.put("whatsapp", new String[]{"com.whatsapp", "whatsapp"});
        ALIASES.put("تلگرام", new String[]{"org.telegram.messenger", "telegram", "تلگرام"});
        ALIASES.put("telegram", new String[]{"org.telegram.messenger", "telegram"});
        ALIASES.put("اینستاگرام", new String[]{"com.instagram.android", "instagram", "اینستاگرام"});
        ALIASES.put("اینستا", new String[]{"com.instagram.android", "instagram", "اینستاگرام"});
        ALIASES.put("instagram", new String[]{"com.instagram.android", "instagram"});
        ALIASES.put("دوربین", new String[]{"com.sec.android.app.camera", "camera", "دوربین", "special:camera"});
        ALIASES.put("camera", new String[]{"com.sec.android.app.camera", "camera", "دوربین", "special:camera"});
        ALIASES.put("گالری", new String[]{"com.sec.android.gallery3d", "gallery", "گالری"});
        ALIASES.put("gallery", new String[]{"com.sec.android.gallery3d", "gallery", "گالری"});
        ALIASES.put("تنظیمات", new String[]{"special:settings", "com.android.settings", "settings", "تنظیمات"});
        ALIASES.put("settings", new String[]{"special:settings", "com.android.settings", "settings"});
        ALIASES.put("تماس", new String[]{"special:dialer", "dialer", "phone", "تلفن"});
        ALIASES.put("تلفن", new String[]{"special:dialer", "dialer", "phone"});
        ALIASES.put("phone", new String[]{"special:dialer", "dialer", "phone"});
        ALIASES.put("dialer", new String[]{"special:dialer"});
        ALIASES.put("پیامک", new String[]{"special:sms", "messaging", "messages", "پیامک"});
        ALIASES.put("پیام", new String[]{"special:sms", "messaging", "messages"});
        ALIASES.put("sms", new String[]{"special:sms"});
        ALIASES.put("messages", new String[]{"special:sms", "messaging", "messages"});
        ALIASES.put("مرورگر", new String[]{"browser", "مرورگر", "com.android.chrome"});
        ALIASES.put("browser", new String[]{"browser", "مرورگر"});
        ALIASES.put("کروم", new String[]{"com.android.chrome", "chrome", "کروم"});
        ALIASES.put("chrome", new String[]{"com.android.chrome", "chrome"});
        ALIASES.put("ماشین حساب", new String[]{"calculator", "ماشین حساب"});
        ALIASES.put("ماشین‌حساب", new String[]{"calculator", "ماشین حساب"});
        ALIASES.put("calculator", new String[]{"calculator"});
        ALIASES.put("تقویم", new String[]{"calendar", "تقویم"});
        ALIASES.put("calendar", new String[]{"calendar", "تقویم"});
        ALIASES.put("ساعت", new String[]{"clock", "ساعت", "com.sec.android.app.clockpackage"});
        ALIASES.put("clock", new String[]{"clock", "com.sec.android.app.clockpackage"});
        ALIASES.put("موسیقی", new String[]{"music", "موسیقی", "com.sec.android.app.music"});
        ALIASES.put("music", new String[]{"music", "com.sec.android.app.music"});
        ALIASES.put("فروشگاه", new String[]{"com.android.vending", "play store", "فروشگاه"});
        ALIASES.put("گوگل پلی", new String[]{"com.android.vending", "play store"});
        ALIASES.put("play store", new String[]{"com.android.vending", "play store"});
        ALIASES.put("یوتیوب", new String[]{"com.google.android.youtube", "youtube", "یوتیوب"});
        ALIASES.put("youtube", new String[]{"com.google.android.youtube", "youtube"});
        ALIASES.put("ایمیل", new String[]{"gmail", "ایمیل", "email"});
        ALIASES.put("جیمیل", new String[]{"gmail", "جیمیل"});
        ALIASES.put("gmail", new String[]{"gmail"});
        ALIASES.put("نقشه", new String[]{"maps", "نقشه", "com.google.android.apps.maps"});
        ALIASES.put("maps", new String[]{"maps"});
        ALIASES.put("مدیر فایل", new String[]{"myfiles", "files", "فایل"});
        ALIASES.put("فایل", new String[]{"myfiles", "files", "فایل"});
        ALIASES.put("files", new String[]{"myfiles", "files"});
        ALIASES.put("مخاطبین", new String[]{"contacts", "مخاطبین"});
        ALIASES.put("contacts", new String[]{"contacts"});

        // Normalized lookup table so ZWNJ / Arabic letters / spacing don't break alias matching.
        for (Map.Entry<String, String[]> e : ALIASES.entrySet()) {
            String key = TextUtil.normalizeFa(e.getKey());
            if (!ALIASES_NORM.containsKey(key)) {
                ALIASES_NORM.put(key, e.getValue());
            }
        }
        ALIASES_NORM.put("ماشینحساب", new String[]{"calculator", "ماشین حساب", "ماشینحساب"});
        ALIASES_NORM.put("واتساپ", new String[]{"com.whatsapp", "whatsapp", "واتساپ"});
    }

    private static final Set<String> FILLERS = new HashSet<>(Arrays.asList(
            "برنامه", "اپ", "اپلیکیشن", "رو", "را", "باز", "کن", "بازش", "بازکن", "لطفا",
            "یه", "یک", "من", "میخوام", "بازکنم", "کنم", "بازشود", "کردن", "بازکردن",
            "کنی", "بازکنی", "و", "هم", "برام", "لطفاً"
    ));

    private AppResolver() {
    }

    public static class Entry {
        public String pkg;
        public String label;
        public String normLabel;
    }

    public static class OpenResult {
        public boolean ok;
        public boolean ambiguous;
        public String message;
        public final List<String> candidates = new ArrayList<>();
        public String openedLabel;
    }

    private static class Match {
        String special;
        Entry entry;
        String label;
        List<String> candidates;
    }

    private static synchronized List<Entry> loadApps(Context context) {
        if (cachedApps != null) {
            return cachedApps;
        }
        List<Entry> list = new ArrayList<>();
        try {
            PackageManager pm = context.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            if (ris != null) {
                for (ResolveInfo ri : ris) {
                    if (ri.activityInfo == null || ri.activityInfo.packageName == null) {
                        continue;
                    }
                    Entry e = new Entry();
                    e.pkg = ri.activityInfo.packageName;
                    CharSequence cs = ri.loadLabel(pm);
                    e.label = cs == null ? e.pkg : cs.toString().trim();
                    e.normLabel = TextUtil.normalizeFa(e.label);
                    list.add(e);
                }
            }
        } catch (Exception ignored) {
        }
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        cachedApps = list;
        return list;
    }

    public static List<String> launchableLabels(Context context) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Entry e : loadApps(context)) {
            if (e.label != null && !e.label.isEmpty() && seen.add(e.normLabel)) {
                out.add(e.label);
            }
        }
        if (out.size() > 90) {
            return new ArrayList<>(out.subList(0, 90));
        }
        return out;
    }

    private static String cleanQuery(String appName) {
        String raw = TextUtil.normalizeFa(appName);
        if (raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String token : raw.split(" ")) {
            if (token.isEmpty() || FILLERS.contains(token)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(token);
        }
        return sb.length() > 0 ? sb.toString() : raw;
    }

    private static int scoreLabel(String label, String q) {
        if (label.isEmpty() || q.isEmpty()) {
            return 0;
        }
        if (label.equals(q)) {
            return 100;
        }
        if (q.startsWith(label) && label.length() >= 3) {
            return 74;
        }
        if (label.startsWith(q)) {
            return 88;
        }
        if (label.contains(q) && q.length() >= 2) {
            return 72;
        }
        boolean allTokens = true;
        for (String t : q.split(" ")) {
            if (t.length() < 2 || !label.contains(t)) {
                allTokens = false;
                break;
            }
        }
        if (allTokens) {
            return 68;
        }
        return 0;
    }

    private static Match resolve(Context context, String appName) {
        String raw = TextUtil.normalizeFa(appName);
        String q = cleanQuery(appName);
        if (raw.isEmpty()) {
            return null;
        }
        List<Entry> apps = loadApps(context);
        Match m = new Match();

        // 1) Alias lookup (also handles special intents like dialer / sms / settings).
        String[] candidatesAlias = {raw, q};
        for (String key : candidatesAlias) {
            if (key.isEmpty()) {
                continue;
            }
            String[] hints = ALIASES_NORM.get(key);
            if (hints != null) {
                for (String hint : hints) {
                    if (hint.startsWith("special:")) {
                        m.special = hint.substring("special:".length());
                        return m;
                    }
                }
                for (String hint : hints) {
                    String hn = TextUtil.normalizeFa(hint);
                    for (Entry e : apps) {
                        if (e.pkg.equalsIgnoreCase(hint) || e.normLabel.equals(hn) || e.normLabel.contains(hn)) {
                            m.entry = e;
                            m.label = e.label;
                            return m;
                        }
                    }
                }
            }
        }

        // 2) Fuzzy match against installed app labels.
        int best = 0;
        List<Entry> top = new ArrayList<>();
        for (Entry e : apps) {
            int s = scoreLabel(e.normLabel, q);
            if (s > 0) {
                String qCompact = q.replace(" ", "");
                if (s < 70 && qCompact.length() >= 4 && e.pkg.toLowerCase().contains(qCompact)) {
                    s = 62;
                }
                if (s > best) {
                    best = s;
                    top.clear();
                    top.add(e);
                } else if (s == best) {
                    top.add(e);
                }
            }
        }
        if (best < 55 || top.isEmpty()) {
            return null;
        }
        // Keep distinct labels among the best matches.
        List<Entry> distinct = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Entry e : top) {
            if (seen.add(e.pkg)) {
                distinct.add(e);
            }
        }
        if (distinct.size() == 1) {
            m.entry = distinct.get(0);
            m.label = m.entry.label;
            return m;
        }
        m.candidates = new ArrayList<>();
        for (Entry e : distinct) {
            m.candidates.add(e.label);
        }
        return m;
    }

    public static OpenResult openApp(Context context, String appName) {
        OpenResult res = new OpenResult();
        if (appName == null || appName.trim().isEmpty()) {
            res.message = "نام برنامه مشخص نیست.";
            return res;
        }
        Match m;
        try {
            m = resolve(context, appName);
        } catch (Exception e) {
            m = null;
        }
        if (m == null) {
            res.message = "برنامه‌ای با نام «" + appName.trim() + "» پیدا نشد.";
            return res;
        }
        if (m.candidates != null && !m.candidates.isEmpty()) {
            res.ambiguous = true;
            res.candidates.addAll(m.candidates);
            res.message = "چند برنامه پیدا شد؛ کدام را باز کنم؟";
            return res;
        }
        Intent intent = null;
        String opened = m.label;
        try {
            if (m.special != null) {
                if ("dialer".equals(m.special)) {
                    intent = new Intent(Intent.ACTION_DIAL);
                    opened = "تلفن";
                } else if ("sms".equals(m.special)) {
                    String pkg = Telephony.Sms.getDefaultSmsPackage(context);
                    if (pkg != null) {
                        intent = context.getPackageManager().getLaunchIntentForPackage(pkg);
                    }
                    if (intent == null) {
                        intent = new Intent(Intent.ACTION_MAIN);
                        intent.addCategory(Intent.CATEGORY_APP_MESSAGING);
                    }
                    opened = "پیامک";
                } else if ("settings".equals(m.special)) {
                    intent = new Intent(Settings.ACTION_SETTINGS);
                    opened = "تنظیمات";
                } else if ("camera".equals(m.special)) {
                    intent = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                    opened = "دوربین";
                }
            } else if (m.entry != null) {
                intent = context.getPackageManager().getLaunchIntentForPackage(m.entry.pkg);
                if (intent == null && m.entry.normLabel.contains(TextUtil.normalizeFa("دوربین"))) {
                    intent = new Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA);
                }
            }
            if (intent == null) {
                res.message = "برنامه «" + (m.label == null ? appName : m.label) + "» قابل اجرا نیست.";
                return res;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            res.ok = true;
            res.openedLabel = opened == null ? appName : opened;
            res.message = "برنامه «" + res.openedLabel + "» باز شد.";
            return res;
        } catch (Exception e) {
            res.ok = false;
            res.message = "باز کردن برنامه ممکن نشد: " + (TextUtil.normalizeFa(appName));
            return res;
        }
    }
}
