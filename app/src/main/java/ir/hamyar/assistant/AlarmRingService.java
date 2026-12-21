package ir.hamyar.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Vibrator;

/** Plays the alarm ringtone + vibration for up to 30 seconds when an alarm/timer fires. */
public class AlarmRingService extends Service {

    public static final String EXTRA_LABEL = "label";
    public static final String EXTRA_TIMER = "timer";
    public static final String ACTION_STOP = "ir.hamyar.assistant.action.STOP_RING";

    private static final String CHANNEL_ID = "hamyar_alarm_ring";
    private static final int NOTIF_ID = 1006;

    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private Vibrator vibrator;

    private final Runnable autoStop = new Runnable() {
        @Override
        public void run() {
            stopSelf();
        }
    };

    public static void stop(Context context) {
        try {
            context.getApplicationContext().stopService(
                    new Intent(context.getApplicationContext(), AlarmRingService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NOTIF_ID, buildNotification(""));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String label = intent == null ? "" : intent.getStringExtra(EXTRA_LABEL);
        boolean timer = intent != null && intent.getBooleanExtra(EXTRA_TIMER, false);
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(label));
            }
        } catch (Exception ignored) {
        }
        playRingtone();
        vibrate(timer);
        main.removeCallbacks(autoStop);
        main.postDelayed(autoStop, 30000L);
        return START_NOT_STICKY;
    }

    private Notification buildNotification(String label) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.alarm_channel_name), NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription(getString(R.string.alarm_channel_desc));
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_HIGH);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent stopPi = PendingIntent.getService(this, 31,
                new Intent(this, AlarmRingService.class).setAction(ACTION_STOP), flags);
        String title = label == null || label.isEmpty()
                ? getString(R.string.alarm_notification_title)
                : getString(R.string.alarm_notification_title_label, label);
        b.setSmallIcon(R.drawable.ic_stat_assistant)
                .setContentTitle(title)
                .setContentText(getString(R.string.alarm_notification_text))
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(R.drawable.ic_stop, getString(R.string.alarm_notification_stop), stopPi);
        return b.build();
    }

    private void playRingtone() {
        try {
            if (player != null) {
                return;
            }
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) {
                uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            }
            if (uri == null) {
                return;
            }
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(this, uri);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception ignored) {
        }
    }

    private void vibrate(boolean timer) {
        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator != null && vibrator.hasVibrator()) {
                long[] pattern = timer ? new long[]{0, 400, 250, 400} : new long[]{0, 700, 400, 700, 400, 900};
                vibrator.vibrate(pattern, 0);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(autoStop);
        try {
            if (player != null) {
                if (player.isPlaying()) {
                    player.stop();
                }
                player.release();
            }
        } catch (Exception ignored) {
        }
        player = null;
        try {
            if (vibrator != null) {
                vibrator.cancel();
            }
        } catch (Exception ignored) {
        }
        vibrator = null;
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
