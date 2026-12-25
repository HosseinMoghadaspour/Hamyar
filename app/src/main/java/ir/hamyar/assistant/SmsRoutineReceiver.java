package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/** Triggers sms_received routines when a new SMS arrives. */
public class SmsRoutineReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null
                || !Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())
                || !Ui.has(context, android.Manifest.permission.RECEIVE_SMS)) {
            return;
        }
        try {
            SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (msgs == null || msgs.length == 0) {
                return;
            }
            String sender = msgs[0].getDisplayOriginatingAddress();
            if (sender == null) {
                sender = "";
            }
            StringBuilder body = new StringBuilder();
            for (SmsMessage m : msgs) {
                if (m != null && m.getMessageBody() != null) {
                    body.append(m.getMessageBody());
                }
            }
            String text = body.toString();
            String senderNorm = TextUtil.normalizeFa(sender);
            String bodyNorm = TextUtil.normalizeFa(text);

            ChatStore cs = new ChatStore(context);
            try {
                for (ChatStore.Routine r : cs.listRoutines()) {
                    if (!r.enabled || !"sms_received".equals(r.triggerType)) {
                        continue;
                    }
                    String filter = TextUtil.normalizeFa(r.triggerValue == null ? "" : r.triggerValue).trim();
                    if (!filter.isEmpty() && !senderNorm.contains(filter) && !bodyNorm.contains(filter)) {
                        continue;
                    }
                    long now = System.currentTimeMillis();
                    if (now - r.lastRun < 20000L) {
                        continue;
                    }
                    cs.markRoutineRun(r.id, now);
                    Intent open = new Intent(context, WakeDialogActivity.class);
                    open.setAction(WakeDialogActivity.ACTION_ROUTINE);
                    open.putExtra(MorningRoutine.EXTRA_PROMPT, r.prompt
                            + "\n\nپیامک جدید از " + sender + ": " + TextUtil.truncate(text, 400));
                    open.putExtra(WakeDialogActivity.EXTRA_ROUTINE_LABEL,
                            "📩 پیامک از " + TextUtil.truncate(sender, 25));
                    open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    context.startActivity(open);
                }
            } finally {
                cs.close();
            }
        } catch (Exception ignored) {
        }
    }
}
