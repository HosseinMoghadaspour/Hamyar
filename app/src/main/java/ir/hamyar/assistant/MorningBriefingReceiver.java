package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Alarm receiver: opens the wake dialog with a morning-briefing prompt and schedules tomorrow. */
public class MorningBriefingReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        try {
            AppPrefs prefs = AppPrefs.get(context);
            // Schedule the next day's alarm first (also covers reboots / time changes).
            MorningRoutine.reschedule(context);
            if (!prefs.isMorningEnabled()) {
                return;
            }
            Intent open = new Intent(context, WakeDialogActivity.class);
            open.setAction(WakeDialogActivity.ACTION_ROUTINE);
            open.putExtra(MorningRoutine.EXTRA_PROMPT, MorningRoutine.buildPrompt(context));
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(open);
        } catch (Exception ignored) {
        }
    }
}
