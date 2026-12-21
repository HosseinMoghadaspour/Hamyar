package ir.hamyar.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Optional screen-capture helper. The user grants MediaProjection once from Settings; the
 * service keeps the projection alive (with a foreground notification) so tools like
 * look_at_screen can take a screenshot without asking every time. Can be stopped anytime.
 */
public class ScreenCaptureService extends Service {

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String ACTION_STOP = "ir.hamyar.assistant.action.STOP_SCREEN_CAPTURE";

    private static final String CHANNEL_ID = "hamyar_screen";
    private static final int NOTIF_ID = 1007;

    private static volatile ScreenCaptureService instance;

    private MediaProjection projection;
    private HandlerThread thread;
    private Handler handler;
    private int width = 720;
    private int height = 1280;
    private int density = 320;
    private ImageReader reader;
    private VirtualDisplay virtualDisplay;

    public static boolean isActive() {
        ScreenCaptureService s = instance;
        return s != null && s.projection != null;
    }

    public static void start(Context context, int resultCode, Intent data) {
        if (context == null || data == null) {
            return;
        }
        try {
            Intent i = new Intent(context.getApplicationContext(), ScreenCaptureService.class);
            i.putExtra(EXTRA_RESULT_CODE, resultCode);
            i.putExtra(EXTRA_RESULT_DATA, data);
            if (Build.VERSION.SDK_INT >= 26) {
                context.getApplicationContext().startForegroundService(i);
            } else {
                context.getApplicationContext().startService(i);
            }
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        if (context == null) {
            return;
        }
        try {
            context.getApplicationContext().stopService(
                    new Intent(context.getApplicationContext(), ScreenCaptureService.class));
        } catch (Exception ignored) {
        }
    }

    /** Takes one screenshot and returns the saved JPEG file. Must be called from a background thread. */
    public static File captureJpeg(Context context) throws Exception {
        ScreenCaptureService s = instance;
        if (s == null || s.projection == null) {
            throw new IllegalStateException("screen capture not active");
        }
        return s.capture();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        thread = new HandlerThread("hamyar-screen");
        thread.start();
        handler = new Handler(thread.getLooper());
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            DisplayMetrics dm = new DisplayMetrics();
            if (wm != null && wm.getDefaultDisplay() != null) {
                wm.getDefaultDisplay().getRealMetrics(dm);
                width = Math.max(1, dm.widthPixels);
                height = Math.max(1, dm.heightPixels);
                density = Math.max(120, dm.densityDpi);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (projection == null && intent != null && intent.hasExtra(EXTRA_RESULT_DATA)) {
            int code = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent data = null;
            try {
                data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            } catch (Exception ignored) {
            }
            if (data == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
            startForeground(NOTIF_ID, buildNotification());
            try {
                MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
                if (mpm == null) {
                    stopSelf();
                    return START_NOT_STICKY;
                }
                projection = mpm.getMediaProjection(code, data);
                if (projection == null) {
                    stopSelf();
                    return START_NOT_STICKY;
                }
                projection.registerCallback(new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        stopSelf();
                    }
                }, handler);
            } catch (Exception e) {
                stopSelf();
                return START_NOT_STICKY;
            }
        } else if (projection == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.screen_channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.screen_channel_desc));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent stopPi = PendingIntent.getService(this, 40,
                new Intent(this, ScreenCaptureService.class).setAction(ACTION_STOP), flags);
        Intent open = new Intent(this, SettingsActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(this, 41, open, flags);
        b.setSmallIcon(R.drawable.ic_stat_assistant)
                .setContentTitle(getString(R.string.screen_notification_title))
                .setContentText(getString(R.string.screen_notification_text))
                .setContentIntent(openPi)
                .setOngoing(true)
                .setShowWhen(false)
                .addAction(R.drawable.ic_stop, getString(R.string.screen_notification_stop), stopPi);
        return b.build();
    }

    private File capture() throws Exception {
        synchronized (this) {
            if (projection == null) {
                throw new Exception("projection closed");
            }
            closeReader();
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
            final CountDownLatch latch = new CountDownLatch(1);
            final Image[] captured = new Image[1];
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader ir) {
                    try {
                        Image img = ir.acquireLatestImage();
                        if (img != null) {
                            captured[0] = img;
                        }
                    } catch (Exception ignored) {
                    } finally {
                        latch.countDown();
                    }
                }
            }, handler);
            try {
                virtualDisplay = projection.createVirtualDisplay("hamyar-screen",
                        width, height, density,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        reader.getSurface(), null, handler);
                boolean done = latch.await(6, TimeUnit.SECONDS);
                if (!done || captured[0] == null) {
                    throw new Exception("screenshot timeout");
                }
                Image img = captured[0];
                Bitmap bmp = imageToBitmap(img, width, height);
                try {
                    img.close();
                } catch (Exception ignored) {
                }
                if (bmp == null) {
                    throw new Exception("screenshot decode failed");
                }
                File out = new File(getCacheDir(), "vision_screen.jpg");
                FileOutputStream fos = new FileOutputStream(out);
                try {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos);
                    fos.flush();
                } finally {
                    fos.close();
                }
                bmp.recycle();
                return out;
            } finally {
                if (virtualDisplay != null) {
                    try {
                        virtualDisplay.release();
                    } catch (Exception ignored) {
                    }
                    virtualDisplay = null;
                }
                closeReader();
            }
        }
    }

    private static Bitmap imageToBitmap(Image image, int width, int height) {
        try {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * width;
            int paddedWidth = width + Math.max(0, rowPadding / Math.max(1, pixelStride));
            Bitmap bmp = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(buffer);
            if (paddedWidth != width) {
                Bitmap cropped = Bitmap.createBitmap(bmp, 0, 0, width, height);
                bmp.recycle();
                return cropped;
            }
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private void closeReader() {
        if (reader != null) {
            try {
                reader.close();
            } catch (Exception ignored) {
            }
            reader = null;
        }
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        closeReader();
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        if (projection != null) {
            try {
                projection.stop();
            } catch (Exception ignored) {
            }
            projection = null;
        }
        if (thread != null) {
            try {
                thread.quitSafely();
            } catch (Exception ignored) {
            }
            thread = null;
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
