package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Receives an alarm/timer, rings, and opens the assistant dialog to announce it. */
public class AlarmReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        try {
            long id = intent.getLongExtra(AlarmScheduler.EXTRA_ID, -1L);
            if (id < 0) {
                return;
            }
            ChatStore cs = new ChatStore(context);
            ChatStore.AlarmItem alarm;
            try {
                alarm = cs.getAlarm(id);
                if (alarm != null) {
                    cs.setAlarmActive(id, false);
                }
            } finally {
                cs.close();
            }
            if (alarm == null) {
                return;
            }
            boolean timer = "timer".equals(alarm.kind);
            String label = alarm.label == null || alarm.label.trim().isEmpty()
                    ? (timer ? "تایمر" : "آلارم") : alarm.label.trim();

            try {
                Intent ring = new Intent(context, AlarmRingService.class);
                ring.putExtra(AlarmRingService.EXTRA_LABEL, label);
                ring.putExtra(AlarmRingService.EXTRA_TIMER, timer);
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(ring);
                } else {
                    context.startService(ring);
                }
            } catch (Exception ignored) {
            }

            try {
                Intent open = new Intent(context, WakeDialogActivity.class);
                open.setAction(WakeDialogActivity.ACTION_ROUTINE);
                open.putExtra(MorningRoutine.EXTRA_PROMPT,
                        "به کاربر اعلام کن که " + (timer ? "تایمر" : "آلارم") + " «" + label
                                + "» فعال شده است. کوتاه، واضح و با صدای بلند بگو که زمانش رسیده؛ اگر تایمر است بگو تمام شد.");
                open.putExtra(WakeDialogActivity.EXTRA_ROUTINE_LABEL,
                        (timer ? "⏱ تایمر: " : "⏰ آلارم: ") + label);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                context.startActivity(open);
            } catch (Exception ignored) {
            }
        } catch (Exception ignored) {
        }
    }
}
