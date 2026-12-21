package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Fires when the phone enters/exits a location reminder's radius. */
public class LocationReminderReceiver extends BroadcastReceiver {

    private static final long COOLDOWN_MS = 10L * 60L * 1000L;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        try {
            long id = intent.getLongExtra(LocationReminderManager.EXTRA_ROUTINE_ID, -1L);
            if (id < 0) {
                return;
            }
            ChatStore cs = new ChatStore(context);
            ChatStore.Routine routine;
            try {
                routine = cs.findRoutineById(id);
                if (routine == null || !routine.enabled) {
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - routine.lastRun < COOLDOWN_MS) {
                    return;
                }
                cs.markRoutineRun(id, now);
            } finally {
                cs.close();
            }
            Intent open = new Intent(context, WakeDialogActivity.class);
            open.setAction(WakeDialogActivity.ACTION_ROUTINE);
            open.putExtra(MorningRoutine.EXTRA_PROMPT, routine.prompt);
            open.putExtra(WakeDialogActivity.EXTRA_ROUTINE_LABEL, "📍 یادآوری مکان: " + routine.name);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(open);
        } catch (Exception ignored) {
        }
    }
}
