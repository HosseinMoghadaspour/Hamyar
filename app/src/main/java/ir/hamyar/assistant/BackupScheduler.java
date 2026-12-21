package ir.hamyar.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/** Schedules a daily automatic backup of routines/macros/memories/notes/settings. */
public final class BackupScheduler {

    public static final String ACTION_BACKUP = "ir.hamyar.assistant.action.AUTO_BACKUP";

    private BackupScheduler() {
    }

    public static void reschedule(Context context) {
        try {
            Context ctx = context.getApplicationContext();
            AppPrefs prefs = AppPrefs.get(ctx);
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            Intent i = new Intent(ctx, BackupReceiver.class);
            i.setAction(ACTION_BACKUP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 3002, i, flags);
            am.cancel(pi);
            if (!prefs.isAutoBackupEnabled()) {
                return;
            }
            Calendar next = Calendar.getInstance();
            next.set(Calendar.HOUR_OF_DAY, prefs.getAutoBackupHour());
            next.set(Calendar.MINUTE, prefs.getAutoBackupMinute());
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
}
