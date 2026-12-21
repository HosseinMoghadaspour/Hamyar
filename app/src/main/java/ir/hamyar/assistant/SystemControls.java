package ir.hamyar.assistant;

import android.app.Activity;
import android.app.NotificationManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

/**
 * Helpers for the "full phone control" permissions and screen power.
 *
 * - Screen on: a short FULL_WAKE_LOCK with ACQUIRE_CAUSES_WAKEUP (works on Android 6-8,
 *   even when the phone is locked).
 * - Screen off / lock: DevicePolicyManager.lockNow() (works on Android 8 with device-admin).
 *   On Android 9+ the accessibility service can also use GLOBAL_ACTION_LOCK_SCREEN.
 * - Brightness / auto-rotate / screen timeout: Settings.System writes guarded by the
 *   special "Modify system settings" access (WRITE_SETTINGS).
 * - Do Not Disturb: NotificationManager policy access (ACCESS_NOTIFICATION_POLICY).
 */
public final class SystemControls {

    private SystemControls() {
    }

    // ------------------------------------------------------------------
    // Device admin (screen off / lock)
    // ------------------------------------------------------------------

    private static ComponentName adminComponent(Context c) {
        return new ComponentName(c.getApplicationContext(), HamyarDeviceAdminReceiver.class);
    }

    public static boolean isDeviceAdminActive(Context c) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isAdminActive(adminComponent(c));
        } catch (Exception e) {
            return false;
        }
    }

    /** Opens the system "activate device admin" confirmation screen. */
    public static boolean requestDeviceAdmin(Activity a) {
        if (a == null) {
            return false;
        }
        try {
            if (isDeviceAdminActive(a)) {
                return false;
            }
            Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
            i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent(a));
            i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    a.getString(R.string.device_admin_description));
            a.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean lockScreenWithAdmin(Context c) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = adminComponent(c);
            if (dpm == null || !dpm.isAdminActive(admin)) {
                return false;
            }
            dpm.lockNow();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Screen power
    // ------------------------------------------------------------------

    public static boolean isScreenInteractive(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isInteractive();
        } catch (Exception e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    public static boolean turnScreenOn(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            if (pm == null) {
                return false;
            }
            // FULL_WAKE_LOCK + ACQUIRE_CAUSES_WAKEUP is the supported way on Android 6-8 to
            // wake the display from a background service / voice command. It is released
            // automatically after the timeout; ON_AFTER_RELEASE keeps it on long enough for
            // the user to see the answer.
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.FULL_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
                    "Hamyar:ScreenOn");
            wl.setReferenceCounted(false);
            wl.acquire(10000L);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Special access: Modify system settings (WRITE_SETTINGS)
    // ------------------------------------------------------------------

    public static boolean isWriteSettingsEnabled(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                return Settings.System.canWrite(c);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void openWriteSettingsSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + c.getPackageName()));
            startSafely(c, i, new Intent(Settings.ACTION_SETTINGS));
        } catch (Exception e) {
            startSafely(c, new Intent(Settings.ACTION_SETTINGS), null);
        }
    }

    // ------------------------------------------------------------------
    // Special access: Do Not Disturb (notification policy)
    // ------------------------------------------------------------------

    public static boolean isDndAccessEnabled(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 23) {
                return true;
            }
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            return nm != null && nm.isNotificationPolicyAccessGranted();
        } catch (Exception e) {
            return false;
        }
    }

    public static void openDndAccessSettings(Context c) {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                startSafely(c, new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
                        new Intent(Settings.ACTION_SOUND_SETTINGS));
                return;
            } catch (Exception ignored) {
            }
        }
        startSafely(c, new Intent(Settings.ACTION_SOUND_SETTINGS), new Intent(Settings.ACTION_SETTINGS));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    public static void startSafely(Context c, Intent primary, Intent fallback) {
        try {
            primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(primary);
        } catch (Exception e) {
            if (fallback != null) {
                try {
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(fallback);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
