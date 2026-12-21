package ir.hamyar.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

/**
 * Persistent system overlay used while the assistant is working in other apps.
 *
 * - The glowing border stays around the physical screen edges for as long as a task is
 *   running (listening / thinking / speaking / tool loop), even when another app is in front.
 * - The compact dialog card re-appears whenever the assistant has a message to show, even if
 *   the user dismissed it earlier or the assistant activity is in the background.
 * - Runs as a foreground service so the conversation/tool loop is not killed when another
 *   app is opened. Requires the "Display over other apps" permission.
 */
public class AssistantOverlayService extends Service {

    private static final String CHANNEL_ID = "hamyar_overlay";
    private static final int NOTIF_ID = 1004;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static AssistantOverlayService instance;
    private static boolean started = false;

    // Latest UI state shared between activities and the overlay.
    private static boolean uiVisible = false;
    private static boolean ownBorder = false;
    private static boolean working = false;
    private static boolean dismissed = false;
    private static int borderMode = BorderGlowView.MODE_IDLE;
    private static String status = "";
    private static String userText = "";
    private static String answerText = "";
    private static String eventText = "";
    private static String hintText = "";

    private WindowManager windowManager;
    private BorderGlowView borderView;
    private View dialogRoot;
    private TextView overlayStatus;
    private TextView overlayUser;
    private TextView overlayAnswer;
    private TextView overlayEvent;
    private TextView overlayHint;
    private PowerManager.WakeLock wakeLock;

    private final Runnable stopRunnable = new Runnable() {
        @Override
        public void run() {
            if (instance != null && !working) {
                stopSelf();
            }
        }
    };

    // ------------------------------------------------------------------
    // Static bridge used by MainActivity / WakeDialogActivity
    // ------------------------------------------------------------------

    public static void start(Context context) {
        if (context == null || !Ui.canDrawOverlays(context)) {
            return;
        }
        synchronized (AssistantOverlayService.class) {
            if (instance != null || started) {
                return;
            }
            started = true;
        }
        try {
            Intent i = new Intent(context.getApplicationContext(), AssistantOverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                context.getApplicationContext().startForegroundService(i);
            } else {
                context.getApplicationContext().startService(i);
            }
        } catch (Exception e) {
            started = false;
        }
    }

    /** Called from onResume (visible=true) and onPause (visible=false) of the activities. */
    public static void setUiVisible(final Context context, final boolean visible, final boolean hasOwnBorder) {
        uiVisible = visible;
        ownBorder = hasOwnBorder;
        if (!visible && working && context != null) {
            start(context);
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (instance != null) {
                    instance.render();
                }
            }
        });
    }

    public static void update(final Context context, final int mode, final String statusText,
                              final String user, final String answer, final String event,
                              final String hint, final boolean isWorking) {
        borderMode = mode;
        status = statusText == null ? "" : statusText;
        userText = user == null ? "" : user;
        answerText = answer == null ? "" : answer;
        eventText = event == null ? "" : event;
        hintText = hint == null ? "" : hint;
        working = isWorking;
        if (isWorking && context != null) {
            start(context);
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (instance != null) {
                    instance.render();
                }
            }
        });
    }

    /** Called whenever the assistant has a new message/answer/error to say: dialog comes back. */
    public static void notifyMessage(final Context context) {
        dismissed = false;
        if (context != null) {
            start(context);
        }
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (instance != null) {
                    instance.render();
                }
            }
        });
    }

    public static void dismissDialog() {
        dismissed = true;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (instance != null) {
                    instance.render();
                }
            }
        });
    }

    /** Immediately hides the border/dialog and stops the overlay service (used by «چت رو ببند»). */
    public static void dismissAllAndStop(final Context context) {
        working = false;
        dismissed = true;
        borderMode = BorderGlowView.MODE_IDLE;
        status = "";
        userText = "";
        answerText = "";
        eventText = "";
        hintText = "";
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (instance != null) {
                    instance.render();
                    try {
                        instance.stopSelf();
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Service lifecycle
    // ------------------------------------------------------------------

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        showNotification();
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.FULL_WAKE_LOCK
                        | PowerManager.ACQUIRE_CAUSES_WAKEUP
                        | PowerManager.ON_AFTER_RELEASE, "Hamyar:OverlayWork");
                wakeLock.setReferenceCounted(false);
            }
        } catch (Exception ignored) {
        }
        if (!Ui.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        addOverlayWindows();
        render();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        render();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        MAIN.removeCallbacks(stopRunnable);
        releaseWakeLock();
        if (windowManager != null) {
            if (borderView != null) {
                try {
                    windowManager.removeView(borderView);
                } catch (Exception ignored) {
                }
            }
            if (dialogRoot != null) {
                try {
                    windowManager.removeView(dialogRoot);
                } catch (Exception ignored) {
                }
            }
        }
        borderView = null;
        dialogRoot = null;
        windowManager = null;
        if (instance == this) {
            instance = null;
        }
        started = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------
    // Overlay windows
    // ------------------------------------------------------------------

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void addOverlayWindows() {
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (windowManager == null) {
            stopSelf();
            return;
        }
        try {
            borderView = new BorderGlowView(this);
            WindowManager.LayoutParams bp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            bp.gravity = Gravity.TOP | Gravity.START;
            borderView.setVisibility(View.GONE);
            windowManager.addView(borderView, bp);
        } catch (Exception e) {
            borderView = null;
        }

        try {
            dialogRoot = LayoutInflater.from(this).inflate(R.layout.overlay_dialog, null);
            overlayStatus = (TextView) dialogRoot.findViewById(R.id.overlayStatus);
            overlayUser = (TextView) dialogRoot.findViewById(R.id.overlayUserText);
            overlayAnswer = (TextView) dialogRoot.findViewById(R.id.overlayAnswerText);
            overlayEvent = (TextView) dialogRoot.findViewById(R.id.overlayEventText);
            overlayHint = (TextView) dialogRoot.findViewById(R.id.overlayHint);

            ImageButton closeBtn = (ImageButton) dialogRoot.findViewById(R.id.overlayCloseBtn);
            closeBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismissDialog();
                }
            });
            ImageButton micBtn = (ImageButton) dialogRoot.findViewById(R.id.overlayMicBtn);
            micBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openWakeDialog();
                }
            });

            WindowManager.LayoutParams dp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            dp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            dp.y = Ui.dp(this, 36);
            dialogRoot.setVisibility(View.GONE);
            windowManager.addView(dialogRoot, dp);
        } catch (Exception e) {
            dialogRoot = null;
        }

        if (borderView == null && dialogRoot == null) {
            stopSelf();
        }
    }

    private void openWakeDialog() {
        try {
            Intent wake = new Intent(this, WakeDialogActivity.class);
            wake.setAction(MainActivity.ACTION_WAKE);
            wake.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(wake);
        } catch (Exception ignored) {
        }
    }

    private void render() {
        if (instance != this) {
            return;
        }
        boolean showBorder = (working || borderMode != BorderGlowView.MODE_IDLE)
                && !(uiVisible && ownBorder);
        boolean showDialog = !uiVisible && !dismissed
                && (working || !answerText.isEmpty() || !eventText.isEmpty() || !userText.isEmpty());

        if (borderView != null) {
            borderView.setMode(borderMode);
            borderView.setVisibility(showBorder ? View.VISIBLE : View.GONE);
        }
        if (dialogRoot != null) {
            if (overlayStatus != null) {
                overlayStatus.setText(status.isEmpty() ? getString(R.string.status_idle) : status);
                overlayStatus.setTextColor(statusColor(borderMode));
            }
            setText(overlayUser, userText);
            setText(overlayAnswer, answerText);
            setText(overlayEvent, eventText);
            if (overlayHint != null) {
                overlayHint.setText(hintText);
            }
            dialogRoot.setVisibility(showDialog ? View.VISIBLE : View.GONE);
        }

        updateWakeLock();
        MAIN.removeCallbacks(stopRunnable);
        if (!working) {
            MAIN.postDelayed(stopRunnable, 25000L);
        }
    }

    private static int statusColor(int mode) {
        switch (mode) {
            case BorderGlowView.MODE_LISTENING:
                return 0xFF9B8CFF;
            case BorderGlowView.MODE_THINKING:
                return 0xFF22D3EE;
            case BorderGlowView.MODE_SPEAKING:
                return 0xFF34D399;
            case BorderGlowView.MODE_ERROR:
                return 0xFFFF9AA2;
            default:
                return 0xFF94A3C4;
        }
    }

    private static void setText(TextView view, String value) {
        if (view == null) {
            return;
        }
        if (value == null || value.isEmpty()) {
            view.setVisibility(View.GONE);
        } else {
            view.setText(value);
            view.setVisibility(View.VISIBLE);
        }
    }

    @SuppressWarnings("deprecation")
    private void updateWakeLock() {
        try {
            if (wakeLock == null) {
                return;
            }
            if (working) {
                if (!wakeLock.isHeld()) {
                    wakeLock.acquire(10 * 60 * 1000L);
                }
            } else if (wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Foreground notification
    // ------------------------------------------------------------------

    private void showNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.overlay_channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.overlay_channel_desc));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
        }
        PendingIntent pi = buildOpenIntent();
        b.setSmallIcon(R.drawable.ic_stat_assistant)
                .setContentTitle(getString(R.string.overlay_notification_title))
                .setContentText(getString(R.string.overlay_notification_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        startForeground(NOTIF_ID, b.build());
    }

    private PendingIntent buildOpenIntent() {
        Intent open = new Intent(this, MainActivity.class);
        open.setAction(Intent.ACTION_ASSIST);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(this, 12, open, flags);
    }
}
