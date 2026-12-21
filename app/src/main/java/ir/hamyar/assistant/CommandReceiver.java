package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * External automation bridge (Tasker, Home Assistant, adb, etc.):
 *   adb shell am broadcast -a ir.hamyar.assistant.action.RUN_COMMAND --es command "صفحه رو روشن کن"
 * Also supports action TOGGLE_WAKE to turn the wake-word listener on/off.
 */
public class CommandReceiver extends BroadcastReceiver {

    public static final String ACTION_RUN = "ir.hamyar.assistant.action.RUN_COMMAND";
    public static final String ACTION_TOGGLE_WAKE = "ir.hamyar.assistant.action.TOGGLE_WAKE";
    public static final String EXTRA_COMMAND = "command";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        try {
            String action = intent.getAction();
            if (ACTION_TOGGLE_WAKE.equals(action)) {
                AppPrefs prefs = AppPrefs.get(context);
                if (WakeWordService.isRunning()) {
                    prefs.setWakeEnabled(false);
                    WakeWordService.stop(context);
                } else if (WakeModelStore.exists(context)) {
                    prefs.setWakeEnabled(true);
                    WakeWordService.start(context);
                }
                return;
            }
            if (!ACTION_RUN.equals(action)) {
                return;
            }
            String command = intent.getStringExtra(EXTRA_COMMAND);
            if (command == null || command.trim().isEmpty()) {
                command = intent.getStringExtra(Intent.EXTRA_TEXT);
            }
            if (command == null || command.trim().isEmpty()) {
                return;
            }
            Intent open = new Intent(context, WakeDialogActivity.class);
            open.setAction(WakeDialogActivity.ACTION_ROUTINE);
            open.putExtra(MorningRoutine.EXTRA_PROMPT, command.trim());
            open.putExtra(WakeDialogActivity.EXTRA_ROUTINE_LABEL, "🔗 فرمان خارجی");
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(open);
        } catch (Exception ignored) {
        }
    }
}
