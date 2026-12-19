package ir.hamyar.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/** Schedules the daily "صبح‌بخیر" morning briefing that opens the wake dialog and reads a summary. */
public final class MorningRoutine {

    public static final String ACTION_MORNING = "ir.hamyar.assistant.action.MORNING_BRIEFING";
    public static final String EXTRA_PROMPT = "routine_prompt";

    private MorningRoutine() {
    }

    public static void reschedule(Context context) {
        try {
            Context ctx = context.getApplicationContext();
            AppPrefs prefs = AppPrefs.get(ctx);
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            Intent i = new Intent(ctx, MorningBriefingReceiver.class);
            i.setAction(ACTION_MORNING);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 3001, i, flags);
            am.cancel(pi);
            if (!prefs.isMorningEnabled()) {
                return;
            }
            Calendar next = Calendar.getInstance();
            next.set(Calendar.HOUR_OF_DAY, prefs.getMorningHour());
            next.set(Calendar.MINUTE, prefs.getMorningMinute());
            next.set(Calendar.SECOND, 0);
            next.set(Calendar.MILLISECOND, 0);
            if (next.getTimeInMillis() <= System.currentTimeMillis()) {
                next.add(Calendar.DAY_OF_YEAR, 1);
            }
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
            } catch (Exception e) {
                try {
                    am.set(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static String buildPrompt(Context context) {
        AppPrefs prefs = AppPrefs.get(context);
        String city = prefs.getMorningCity();
        return "بریفینگ صبحگاهی: امروز را کوتاه و کاربردی برای من جمع‌بندی کن. تاریخ و ساعت را بگو، "
                + "رویدادهای امروز تقویم را با list_calendar_events بخوان، اگر دسترسی اعلان فعال است اعلان‌های مهم اخیر را با read_notifications خلاصه کن، "
                + "وضعیت باتری را از اطلاعات بالا بگو و هوای امروز " + city
                + " را با web_search دو زبانه (فارسی و انگلیسی) بررسی کن. "
                + "در پایان ۳ تا ۵ جمله‌ی کوتاه و شنیدنی بگو؛ اگر ابزاری خطای دسترسی داد بدون سؤال اضافه از بقیه‌ی اطلاعات ادامه بده.";
    }
}
