package ir.hamyar.assistant;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.Vibrator;

import java.util.List;

/**
 * Always-on offline wake word listener for «همیار».
 *
 * - Foreground service + partial wake lock so it keeps listening while the screen is off/locked.
 * - Completely offline: MFCC templates + DTW word matching + speaker verification.
 * - Automatically releases the microphone whenever the assistant UI / VoiceSetup / a phone call
 *   is using audio, and reopens it afterwards.
 */
public class WakeWordService extends Service {

    public static final String ACTION_STOP = "ir.hamyar.assistant.action.STOP_WAKE";
    private static final String CHANNEL_ID = "hamyar_wake";
    private static final int NOTIF_ID = 1002;

    private static volatile boolean active = false;
    private static volatile boolean uiActive = false;
    private static volatile long triggeredAt = 0L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread thread;
    private volatile boolean running = false;
    private AudioRecord record;
    private PowerManager.WakeLock wakeLock;
    private ToneGenerator tone;
    private Vibrator vibrator;
    private WakeModel model;
    private long loadedStamp = -1L;
    private int loadedVersion = -1;
    private long startedAtElapsed = 0L;

    public static boolean isRunning() {
        return active;
    }

    /** Called by activities whenever they need the microphone (recording / speaking / testing). */
    public static void setUiActive(boolean value) {
        uiActive = value;
    }

    public static void start(Context context) {
        try {
            AppPrefs prefs = AppPrefs.get(context);
            if (!prefs.isWakeEnabled() || !WakeModelStore.exists(context)) {
                return;
            }
            if (!Ui.has(context, Manifest.permission.RECORD_AUDIO)) {
                return;
            }
            Intent i = new Intent(context, WakeWordService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(i);
            } else {
                context.startService(i);
            }
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, WakeWordService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        active = true;
        startedAtElapsed = SystemClock.elapsedRealtime();
        // Always call startForeground promptly (required for startForegroundService on Android 8+).
        startForeground(NOTIF_ID, buildNotification());

        AppPrefs prefs = AppPrefs.get(this);
        if (!prefs.isWakeEnabled() || !WakeModelStore.exists(this)) {
            active = false;
            stopSelf();
            return;
        }

        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Hamyar:WakeWord");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Exception ignored) {
        }
        try {
            tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 75);
        } catch (Exception ignored) {
        }
        try {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        } catch (Exception ignored) {
        }

        running = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "hamyar-wake");
        thread.start();
    }

    private PendingIntent openAppIntent() {
        Intent open = new Intent(this, MainActivity.class);
        open.setAction(Intent.ACTION_ASSIST);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(this, 10, open, flags);
    }

    private Notification buildNotification() {
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent stopPi = PendingIntent.getService(this, 11,
                new Intent(this, WakeWordService.class).setAction(ACTION_STOP), piFlags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.wake_channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.wake_channel_desc));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
        }
        b.setSmallIcon(R.drawable.ic_stat_assistant)
                .setContentTitle(getString(R.string.wake_notification_title))
                .setContentText(getString(R.string.wake_notification_text, AppPrefs.get(this).getWakeWord()))
                .setContentIntent(openAppIntent())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .addAction(R.drawable.ic_stop, getString(R.string.wake_notification_stop), stopPi);
        return b.build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            AppPrefs.get(this).setWakeEnabled(false);
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private void loop() {
        final AppPrefs prefs = AppPrefs.get(getApplicationContext());
        final SpeechSegmenter segmenter = new SpeechSegmenter();
        final short[] buf = new short[320]; // 20 ms chunks => fast mic hand-off to the UI
        while (running) {
            try {
                if (!prefs.isWakeEnabled() || !Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
                    stopSelf();
                    break;
                }
                boolean paused = uiActive || isCallActive()
                        || (System.currentTimeMillis() - triggeredAt) < 4500L;
                if (paused) {
                    releaseRecorder();
                    segmenter.reset();
                    sleepQuietly(90);
                    continue;
                }

                // Reload the model if it was updated/replaced on disk.
                long stamp = WakeModelStore.lastModified(getApplicationContext());
                int version = prefs.getWakeModelVersion();
                if (model == null || stamp != loadedStamp || version != loadedVersion) {
                    WakeModel loaded = WakeModelStore.load(getApplicationContext());
                    if (loaded != null) {
                        model = loaded;
                        loadedStamp = stamp;
                        loadedVersion = version;
                        segmenter.reset();
                    } else {
                        long elapsed = SystemClock.elapsedRealtime() - startedAtElapsed;
                        if (!WakeModelStore.exists(getApplicationContext()) && elapsed > 1500L) {
                            stopSelf();
                            break;
                        }
                        sleepQuietly(250);
                        continue;
                    }
                }

                if (record == null) {
                    record = createRecorder();
                    if (record == null) {
                        sleepQuietly(500);
                        continue;
                    }
                    try {
                        record.startRecording();
                    } catch (Exception e) {
                        releaseRecorder();
                        sleepQuietly(500);
                        continue;
                    }
                    if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                        releaseRecorder();
                        sleepQuietly(500);
                        continue;
                    }
                    segmenter.reset();
                }

                int n = record.read(buf, 0, buf.length);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_DEAD_OBJECT
                            || n == AudioRecord.ERROR_BAD_VALUE) {
                        releaseRecorder();
                    }
                    sleepQuietly(40);
                    continue;
                }

                List<short[]> segments = segmenter.feed(buf, n);
                for (short[] seg : segments) {
                    if (!running || uiActive || !prefs.isWakeEnabled()) {
                        break;
                    }
                    WakeModel m = model;
                    if (m == null) {
                        break;
                    }
                    WakeDetector.Result res = WakeDetector.evaluate(m, seg,
                            prefs.getWakeSensitivity(),
                            prefs.getSpeakerThreshold(),
                            prefs.isWakeOwnerOnly());
                    if (res.accepted) {
                        handleWake(prefs);
                        releaseRecorder();
                        segmenter.reset();
                        break;
                    }
                }
            } catch (Throwable t) {
                releaseRecorder();
                sleepQuietly(300);
            }
        }
        releaseRecorder();
    }

    private boolean isCallActive() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return false;
            }
            int mode = am.getMode();
            return mode == AudioManager.MODE_IN_CALL
                    || mode == AudioManager.MODE_IN_COMMUNICATION
                    || mode == AudioManager.MODE_RINGTONE;
        } catch (Exception e) {
            return false;
        }
    }

    private void handleWake(final AppPrefs prefs) {
        triggeredAt = System.currentTimeMillis();
        final boolean cue = prefs.isWakeCueEnabled();
        main.post(new Runnable() {
            @Override
            public void run() {
                if (cue) {
                    try {
                        if (tone != null) {
                            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 130);
                        }
                    } catch (Exception ignored) {
                    }
                    try {
                        if (vibrator != null && vibrator.hasVibrator()) {
                            vibrator.vibrate(70);
                        }
                    } catch (Exception ignored) {
                    }
                }
                try {
                    Intent wake = new Intent(WakeWordService.this, WakeDialogActivity.class);
                    wake.setAction(MainActivity.ACTION_WAKE);
                    wake.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    startActivity(wake);
                } catch (Exception ignored) {
                }
            }
        });
    }

    @SuppressLint("MissingPermission")
    private AudioRecord createRecorder() {
        try {
            int min = AudioRecord.getMinBufferSize(AudioDsp.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) {
                min = 4096;
            }
            int bufSize = Math.max(min, 8192);
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    AudioDsp.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            r.release();
        } catch (Exception ignored) {
        }
        try {
            int min = AudioRecord.getMinBufferSize(AudioDsp.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(min > 0 ? min : 4096, 8192);
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.MIC,
                    AudioDsp.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            r.release();
        } catch (Exception ignored) {
        }
        return null;
    }

    private void releaseRecorder() {
        AudioRecord r = record;
        record = null;
        if (r != null) {
            try {
                r.stop();
            } catch (Exception ignored) {
            }
            try {
                r.release();
            } catch (Exception ignored) {
            }
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        active = false;
        releaseRecorder();
        if (thread != null) {
            try {
                thread.join(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            thread = null;
        }
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
        wakeLock = null;
        try {
            if (tone != null) {
                tone.release();
            }
        } catch (Exception ignored) {
        }
        tone = null;
        vibrator = null;
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
