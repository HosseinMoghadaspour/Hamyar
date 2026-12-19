package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.Window;

import java.util.ArrayList;
import java.util.List;

/** UI and permission helpers shared by the activities. */
public final class Ui {

    public static final int REQ_PERMISSIONS = 7101;
    public static final int REQ_DYNAMIC_PERMISSION = 7102;
    public static final int REQ_SETTINGS_PERMISSIONS = 7103;

    public static final String[] REQUIRED_PERMISSIONS = {
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS,
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
    };

    private Ui() {
    }

    public static void setupWindow(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        decor.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        FontHelper.init(activity);
        Window w = activity.getWindow();
        w.setStatusBarColor(0xFF0B1020);
        w.setNavigationBarColor(0xFF0B1020);
    }

    public static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    public static boolean has(Context c, String permission) {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    public static List<String> missingPermissions(Context c) {
        List<String> missing = new ArrayList<>();
        for (String p : REQUIRED_PERMISSIONS) {
            if (!has(c, p)) {
                missing.add(p);
            }
        }
        return missing;
    }

    public static String permissionLabel(Context c, String permission) {
        if (Manifest.permission.RECORD_AUDIO.equals(permission)) {
            return c.getString(R.string.perm_mic);
        }
        if (Manifest.permission.READ_CONTACTS.equals(permission)) {
            return c.getString(R.string.perm_contacts);
        }
        if (Manifest.permission.CALL_PHONE.equals(permission)) {
            return c.getString(R.string.perm_call);
        }
        if (Manifest.permission.SEND_SMS.equals(permission)) {
            return c.getString(R.string.perm_sms);
        }
        if (Manifest.permission.CAMERA.equals(permission)) {
            return c.getString(R.string.perm_camera);
        }
        if (Manifest.permission.READ_CALENDAR.equals(permission)) {
            return c.getString(R.string.perm_calendar_read);
        }
        if (Manifest.permission.WRITE_CALENDAR.equals(permission)) {
            return c.getString(R.string.perm_calendar_write);
        }
        return permission;
    }

    public static String missingLabels(Context c, List<String> permissions) {
        List<String> labels = new ArrayList<>();
        for (String p : permissions) {
            labels.add(permissionLabel(c, p));
        }
        return TextUtils.join("، ", labels);
    }

    /** Requests all currently missing runtime permissions. Returns true if a request was launched. */
    public static boolean requestMissingPermissions(Activity activity, int requestCode) {
        List<String> missing = missingPermissions(activity);
        if (missing.isEmpty()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            activity.requestPermissions(missing.toArray(new String[0]), requestCode);
        }
        return true;
    }

    public static boolean isAccessibilityEnabled(Context c) {
        try {
            if (AssistantAccessibilityService.isConnected()) {
                return true;
            }
            String enabled = Settings.Secure.getString(c.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) {
                return false;
            }
            String full = c.getPackageName() + "/" + AssistantAccessibilityService.class.getName();
            String shortName = c.getPackageName() + "/.AssistantAccessibilityService";
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabled);
            while (splitter.hasNext()) {
                String item = splitter.next();
                if (item.equalsIgnoreCase(full) || item.equalsIgnoreCase(shortName)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** Whether the user granted "Notification access" to Hamyar's notification listener. */
    public static boolean isNotificationAccessEnabled(Context c) {
        try {
            if (NotificationCenter.isListenerConnected()) {
                return true;
            }
            String enabled = Settings.Secure.getString(c.getContentResolver(),
                    "enabled_notification_listeners");
            if (enabled == null) {
                return false;
            }
            String full = c.getPackageName() + "/" + HamyarNotificationListener.class.getName();
            String shortName = c.getPackageName() + "/.HamyarNotificationListener";
            TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
            splitter.setString(enabled);
            while (splitter.hasNext()) {
                String item = splitter.next();
                if (item.equalsIgnoreCase(full) || item.equalsIgnoreCase(shortName)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static void openNotificationAccessSettings(Context c) {
        startSafely(c,
                new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                new Intent(Settings.ACTION_SETTINGS));
    }

    public static boolean canDrawOverlays(Context c) {
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        try {
            return Settings.canDrawOverlays(c);
        } catch (Exception e) {
            return false;
        }
    }

    public static void openAccessibilitySettings(Context c) {
        startSafely(c, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), new Intent(Settings.ACTION_SETTINGS));
    }

    public static void openOverlaySettings(Context c) {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName()));
        startSafely(c, i, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + c.getPackageName())));
    }

    public static void openAppDetails(Context c) {
        startSafely(c, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + c.getPackageName())), new Intent(Settings.ACTION_SETTINGS));
    }

    public static void openDefaultAssistantSettings(Context c) {
        Intent voiceInput = new Intent("com.android.settings.VOICE_INPUT_SETTINGS");
        if (voiceInput.resolveActivity(c.getPackageManager()) != null) {
            startSafely(c, voiceInput, new Intent(Settings.ACTION_SETTINGS));
        } else {
            startSafely(c, new Intent(Settings.ACTION_SETTINGS), null);
        }
    }

    private static void startSafely(Context c, Intent primary, Intent fallback) {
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

    public static String batterySummary(Context c) {
        try {
            Intent battery = c.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery == null) {
                return "نامشخص";
            }
            int level = battery.getIntExtra("level", -1);
            int scale = battery.getIntExtra("scale", 100);
            int status = battery.getIntExtra("status", 0);
            int pct = (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
            boolean charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING
                    || status == android.os.BatteryManager.BATTERY_STATUS_FULL;
            return (pct >= 0 ? TextUtil.toPersianDigits(String.valueOf(pct)) + "٪" : "نامشخص")
                    + (charging ? " (در حال شارژ)" : "");
        } catch (Exception e) {
            return "نامشخص";
        }
    }
}
