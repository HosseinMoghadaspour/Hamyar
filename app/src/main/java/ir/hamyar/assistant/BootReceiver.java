package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts the wake-word listener after the phone boots (if the user enabled auto-start). */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        try {
            AppPrefs prefs = AppPrefs.get(context);
            if (prefs.isWakeEnabled() && prefs.isWakeAutoStart() && WakeModelStore.exists(context)) {
                WakeWordService.start(context);
            }
            // Re-arm the daily morning briefing after reboot / app update.
            MorningRoutine.reschedule(context);
            // Restart user-defined routines (time / battery / Wi-Fi triggers).
            RoutineService.startIfNeeded(context);
            // Re-arm pending alarms/timers and location reminders.
            AlarmScheduler.rescheduleAll(context);
            LocationReminderManager.registerAll(context);
            BackupScheduler.reschedule(context);
        } catch (Exception ignored) {
        }
    }
}
