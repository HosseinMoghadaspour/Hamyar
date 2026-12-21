package ir.hamyar.assistant;

import android.content.Context;
import android.content.Intent;

import java.util.HashSet;
import java.util.Set;

/**
 * Proactive behavior on incoming notifications:
 *  - auto-reply while driving mode is on (if enabled),
 *  - announce important notifications through the assistant dialog (if enabled).
 */
public final class ProactiveCenter {

    private static final long ANNOUNCE_COOLDOWN_MS = 60000L;
    private static final Set<String> AUTO_REPLIED = new HashSet<>();
    private static long lastAnnounceAt = 0L;

    private ProactiveCenter() {
    }

    public static void onNotification(Context context, NotificationCenter.Item item) {
        if (context == null || item == null) {
            return;
        }
        try {
            AppPrefs prefs = AppPrefs.get(context);
            if (prefs.isGuestMode()) {
                return;
            }
            if (prefs.isDrivingMode() && prefs.isAutoReplyDriving() && item.hasReply) {
                synchronized (AUTO_REPLIED) {
                    if (!AUTO_REPLIED.contains(item.key)) {
                        if (AUTO_REPLIED.size() > 200) {
                            AUTO_REPLIED.clear();
                        }
                        AUTO_REPLIED.add(item.key);
                        NotificationCenter.sendReply(context, item,
                                "الان رانندگی می‌کنم، بعداً جواب می‌دهم.");
                    }
                }
                return;
            }
            if (!prefs.isProactiveAlerts() || WakeDialogActivity.isVisible()) {
                return;
            }
            long now = System.currentTimeMillis();
            if (now - lastAnnounceAt < ANNOUNCE_COOLDOWN_MS) {
                return;
            }
            if (!isImportant(item)) {
                return;
            }
            lastAnnounceAt = now;
            String prompt = "یک اعلان جدید از «" + item.appLabel + "» رسیده است. "
                    + (item.title.isEmpty() ? "" : "عنوان: " + item.title + ". ")
                    + (item.text.isEmpty() ? "" : "متن: " + TextUtil.truncate(item.text, 300) + ". ")
                    + "آن را کوتاه و واضح برای کاربر بخوان و بگو چه کاری لازم است"
                    + (item.hasReply ? "؛ اگر پیام قابل پاسخ است، یک پاسخ کوتاه پیشنهاد بده." : ".");
            Intent open = new Intent(context, WakeDialogActivity.class);
            open.setAction(WakeDialogActivity.ACTION_ROUTINE);
            open.putExtra(MorningRoutine.EXTRA_PROMPT, prompt);
            open.putExtra(WakeDialogActivity.EXTRA_ROUTINE_LABEL,
                    "🔔 اعلان مهم: " + TextUtil.truncate(item.appLabel, 30));
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(open);
        } catch (Exception ignored) {
        }
    }

    private static boolean isImportant(NotificationCenter.Item item) {
        if (item.hasReply) {
            return true;
        }
        String all = TextUtil.normalizeFa((item.appLabel == null ? "" : item.appLabel) + " "
                + (item.title == null ? "" : item.title) + " "
                + (item.text == null ? "" : item.text));
        String[] keys = {"فوری", "مهم", "اضطراری", "تماس", "از دست رفته", "کد تایید", "کد ورود",
                "پرداخت", "لغو", "یادآوری", "امروز", "فردا", "قبض", "بانک", "missed", "urgent", "otp"};
        for (String k : keys) {
            if (all.contains(k)) {
                return true;
            }
        }
        return false;
    }
}
