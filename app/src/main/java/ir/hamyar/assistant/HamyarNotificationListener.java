package ir.hamyar.assistant;

import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Optional user-granted notification access. Keeps a small in-memory list of recent notifications
 * so the assistant can read them aloud or send a quick reply when the user asks.
 */
public class HamyarNotificationListener extends NotificationListenerService {

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        NotificationCenter.setConnected(true);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        NotificationCenter.setConnected(false);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        NotificationCenter.onPosted(this, sbn);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        NotificationCenter.onRemoved(sbn);
    }

    @Override
    public void onDestroy() {
        NotificationCenter.setConnected(false);
        super.onDestroy();
    }
}
