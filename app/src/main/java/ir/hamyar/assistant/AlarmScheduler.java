package ir.hamyar.assistant;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Schedules Hamyar-owned alarms/timers with AlarmManager so they can be listed, cancelled and snoozed. */
public final class AlarmScheduler {

    public static final String ACTION_ALARM = "ir.hamyar.assistant.action.ALARM_FIRED";
    public static final String EXTRA_ID = "alarm_id";

    private AlarmScheduler() {
    }

    private static PendingIntent pendingIntent(Context context, long id) {
        Intent i = new Intent(context.getApplicationContext(), AlarmReceiver.class);
        i.setAction(ACTION_ALARM);
        i.putExtra(EXTRA_ID, id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context.getApplicationContext(), (int) (id & 0x7fffffff), i, flags);
    }

    public static boolean schedule(Context context, ChatStore.AlarmItem alarm) {
        if (context == null || alarm == null) {
            return false;
        }
        try {
            Context ctx = context.getApplicationContext();
            AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return false;
            }
            PendingIntent pi = pendingIntent(ctx, alarm.id);
            am.cancel(pi);
            long when = Math.max(alarm.triggerAt, System.currentTimeMillis() + 1000L);
            if ("alarm".equals(alarm.kind)) {
                Intent show = new Intent(ctx, MainActivity.class);
                show.setAction(Intent.ACTION_ASSIST);
                show.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                int f = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) {
                    f |= PendingIntent.FLAG_IMMUTABLE;
                }
                PendingIntent showPi = PendingIntent.getActivity(ctx, 30, show, f);
                try {
                    am.setAlarmClock(new AlarmManager.AlarmClockInfo(when, showPi), pi);
                    return true;
                } catch (Exception ignored) {
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= 23) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, when, pi);
                }
            } catch (Exception e) {
                try {
                    am.set(AlarmManager.RTC_WAKEUP, when, pi);
                } catch (Exception e2) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void cancel(Context context, long id) {
        if (context == null) {
            return;
        }
        try {
            AlarmManager am = (AlarmManager) context.getApplicationContext()
                    .getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.cancel(pendingIntent(context, id));
            }
        } catch (Exception ignored) {
        }
    }

    public static void rescheduleAll(Context context) {
        if (context == null) {
            return;
        }
        ChatStore cs = null;
        try {
            cs = new ChatStore(context);
            for (ChatStore.AlarmItem a : cs.listAlarms(true)) {
                if (a.triggerAt > System.currentTimeMillis()) {
                    schedule(context, a);
                } else {
                    cs.setAlarmActive(a.id, false);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cs != null) {
                try {
                    cs.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
