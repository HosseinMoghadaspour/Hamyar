package ir.hamyar.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * Small draggable floating bubble that stays above other apps and opens the assistant on tap.
 * Runs as a foreground service with a low-priority notification (required since Android 8).
 */
public class FloatingBubbleService extends Service {

    private static final String CHANNEL_ID = "hamyar_bubble";
    private static final int NOTIF_ID = 1001;
    private static final int BUBBLE_DP = 56;

    private static volatile boolean active = false;

    private WindowManager windowManager;
    private View bubbleView;
    private WindowManager.LayoutParams params;
    private int bubbleSizePx;

    public static boolean isRunning() {
        return active;
    }

    public static void start(Context context) {
        try {
            Intent i = new Intent(context, FloatingBubbleService.class);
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
            context.stopService(new Intent(context, FloatingBubbleService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        active = true;
        bubbleSizePx = Ui.dp(this, BUBBLE_DP);
        showNotification();
        if (!Ui.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        addBubble();
    }

    private void showNotification() {
        PendingIntent pi = buildOpenIntent(this);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.bubble_channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.bubble_channel_desc));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        b.setSmallIcon(R.drawable.ic_stat_assistant)
                .setContentTitle(getString(R.string.bubble_notification_title))
                .setContentText(getString(R.string.bubble_notification_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false);
        startForeground(NOTIF_ID, b.build());
    }

    private PendingIntent buildOpenIntent(Context context) {
        Intent open = new Intent(context, MainActivity.class);
        open.setAction(Intent.ACTION_ASSIST);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(context, 0, open, flags);
    }

    private void addBubble() {
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (windowManager == null) {
            stopSelf();
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int screenH = dm.heightPixels;

        FrameLayout root = new FrameLayout(this);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_spark);
        int pad = Ui.dp(this, 15);
        icon.setPadding(pad, pad, pad, pad);
        root.addView(icon, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.setBackgroundResource(R.drawable.bg_bubble);
        root.setElevation(Ui.dp(this, 8));

        params = new WindowManager.LayoutParams();
        params.width = bubbleSizePx;
        params.height = bubbleSizePx;
        params.type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        params.format = PixelFormat.TRANSLUCENT;
        // LEFT (not START) so x is always measured from the physical left edge, even on RTL devices.
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = Math.max(0, screenW - bubbleSizePx - Ui.dp(this, 10));
        params.y = Math.max(0, (int) (screenH * 0.42f));

        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        root.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startX;
            private int startY;
            private long downTime;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = params.x;
                        startY = params.y;
                        downTime = System.currentTimeMillis();
                        moved = false;
                        v.setAlpha(0.72f);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = Math.round(event.getRawX() - downRawX);
                        int dy = Math.round(event.getRawY() - downRawY);
                        if (!moved && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            moved = true;
                        }
                        if (moved) {
                            DisplayMetrics m = getResources().getDisplayMetrics();
                            params.x = clamp(startX + dx, 0, Math.max(0, m.widthPixels - bubbleSizePx));
                            params.y = clamp(startY + dy, 0, Math.max(0, m.heightPixels - bubbleSizePx));
                            try {
                                windowManager.updateViewLayout(v, params);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        v.setAlpha(1f);
                        if (!moved) {
                            long held = System.currentTimeMillis() - downTime;
                            if (held >= 600) {
                                openSettings();
                            } else {
                                openAssistant();
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setAlpha(1f);
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            windowManager.addView(root, params);
            bubbleView = root;
        } catch (Exception e) {
            stopSelf();
        }
    }

    private void openAssistant() {
        try {
            Intent open = new Intent(this, MainActivity.class);
            open.setAction(Intent.ACTION_ASSIST);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(open);
        } catch (Exception ignored) {
        }
    }

    private void openSettings() {
        try {
            Intent open = new Intent(this, SettingsActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(open);
        } catch (Exception ignored) {
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (bubbleView != null && params != null && windowManager != null) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            params.x = clamp(params.x, 0, Math.max(0, dm.widthPixels - bubbleSizePx));
            params.y = clamp(params.y, 0, Math.max(0, dm.heightPixels - bubbleSizePx));
            try {
                windowManager.updateViewLayout(bubbleView, params);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Ui.canDrawOverlays(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        active = false;
        if (bubbleView != null && windowManager != null) {
            try {
                windowManager.removeView(bubbleView);
            } catch (Exception ignored) {
            }
        }
        bubbleView = null;
        windowManager = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
