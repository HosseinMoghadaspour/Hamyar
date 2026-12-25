package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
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
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.CAMERA,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
    };

    private Ui() {
    }

    /** Applies the optional large-font setting to an activity's base context. */
    public static Context wrap(Context base) {
        try {
            AppPrefs prefs = AppPrefs.get(base);
            if (prefs.isBigFont()) {
                Configuration config = new Configuration(base.getResources().getConfiguration());
                config.fontScale = Math.max(config.fontScale, 1.25f);
                return base.createConfigurationContext(config);
            }
        } catch (Exception ignored) {
        }
        return base;
    }

    public static void setupWindow(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        decor.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        FontHelper.init(activity);
        Window w = activity.getWindow();
        boolean light = false;
        try {
            light = AppPrefs.get(activity).isLightTheme();
        } catch (Exception ignored) {
        }
        if (light) {
            w.setStatusBarColor(0xFFF5F7FB);
            w.setNavigationBarColor(0xFFF5F7FB);
            int flags = decor.getSystemUiVisibility();
            if (Build.VERSION.SDK_INT >= 23) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        } else {
            w.setStatusBarColor(0xFF0B1020);
            w.setNavigationBarColor(0xFF0B1020);
        }
    }

    /** Applies the optional light theme by re-coloring the view tree at runtime. */
    public static void applyTheme(View root) {
        if (root == null) {
            return;
        }
        boolean light = false;
        try {
            light = AppPrefs.get(root.getContext()).isLightTheme();
        } catch (Exception ignored) {
        }
        if (!light) {
            return;
        }
        try {
            root.setBackgroundColor(0xFFF5F7FB);
            tintTree(root, true);
        } catch (Exception ignored) {
        }
    }

    public static int themedColor(Context c, int color) {
        try {
            if (AppPrefs.get(c).isLightTheme()) {
                return mapTextColor(color);
            }
        } catch (Exception ignored) {
        }
        return color;
    }

    private static int mapTextColor(int color) {
        int a = android.graphics.Color.alpha(color);
        int r = android.graphics.Color.red(color);
        int g = android.graphics.Color.green(color);
        int b = android.graphics.Color.blue(color);
        if (a < 20) {
            return color;
        }
        // Common dark-theme text colors.
        if (r > 235 && g > 240 && b > 245) {
            if (r > 250 && g > 250 && b > 250) {
                return 0xFFFFFFFF; // pure white stays (accent buttons)
            }
            return 0xFF1A2233; // #F4F6FF
        }
        if (r >= 190 && r <= 235 && g >= 200 && g <= 235 && b >= 225) {
            return 0xFF2B3550; // #DCE4FF / #C9D2EA
        }
        if (Math.abs(r - 0x94) < 20 && Math.abs(g - 0xA3) < 20 && Math.abs(b - 0xC4) < 20) {
            return 0xFF5A647A;
        }
        if (Math.abs(r - 0x6B) < 20 && Math.abs(g - 0x7A) < 20 && Math.abs(b - 0x9B) < 20) {
            return 0xFF7A8499;
        }
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(color, hsv);
        if (hsv[1] < 0.35f && hsv[2] > 0.6f) {
            return 0xFF2B3550;
        }
        return color;
    }

    private static boolean containsWhiteText(View v) {
        if (v instanceof android.widget.TextView) {
            int c = ((android.widget.TextView) v).getCurrentTextColor();
            if (c == 0xFFFFFFFF) {
                return true;
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child instanceof android.widget.TextView
                        && ((android.widget.TextView) child).getCurrentTextColor() == 0xFFFFFFFF) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void tintTree(View v, boolean isRoot) {
        if (v == null) {
            return;
        }
        android.graphics.drawable.Drawable bg = v.getBackground();
        boolean keepAccent = v instanceof android.widget.TextView && containsWhiteText(v);
        if (v instanceof android.widget.TextView) {
            android.widget.TextView tv = (android.widget.TextView) v;
            int original = tv.getCurrentTextColor();
            if (original == 0xFFFFFFFF || original == 0xFFFFFFFF) {
                // keep white text on accent backgrounds
            } else {
                tv.setTextColor(mapTextColor(original));
            }
            if (tv instanceof android.widget.EditText) {
                tv.setHintTextColor(0xFF7A8499);
            }
        }
        if (v instanceof android.widget.ImageView) {
            try {
                android.widget.ImageView iv = (android.widget.ImageView) v;
                android.content.res.ColorStateList tint = iv.getImageTintList();
                if (tint != null) {
                    int c = tint.getDefaultColor();
                    if (c == 0xFFC9D2EA || c == 0xFFDCE4FF || c == 0xFFF4F6FF || c == 0xFFFFFFFF) {
                        iv.setImageTintList(android.content.res.ColorStateList.valueOf(0xFF2B3550));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (bg != null && !isRoot && !(v instanceof android.widget.ImageView)) {
            boolean accentChild = !(v instanceof android.widget.TextView) && containsWhiteText(v);
            if (!keepAccent && !accentChild) {
                try {
                    int fill = v instanceof android.widget.ImageButton ? 0xFFE8ECF5 : 0xFFFFFFFF;
                    bg.mutate().setColorFilter(new android.graphics.PorterDuffColorFilter(
                            fill, android.graphics.PorterDuff.Mode.SRC_ATOP));
                } catch (Exception ignored) {
                }
            }
        } else if (bg != null && !isRoot && v instanceof android.widget.ImageButton) {
            try {
                bg.mutate().setColorFilter(new android.graphics.PorterDuffColorFilter(
                        0xFFE8ECF5, android.graphics.PorterDuff.Mode.SRC_ATOP));
            } catch (Exception ignored) {
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                tintTree(g.getChildAt(i), false);
            }
        }
    }

    public static int dp(Context c, float value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    public static boolean has(Context c, String permission) {
        if (c == null) {
            return false;
        }
        // Losing the Assistant role immediately disables use of restricted data,
        // even if Android still reports that the old runtime grant is present.
        if (requiresDefaultAssistantRole(permission) && !isDefaultAssistant(c)) {
            return false;
        }
        if (Build.VERSION.SDK_INT < 23) {
            return true;
        }
        return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Google Play restricts SMS and call-log permissions to apps actively acting
     * as the default SMS, Phone, or Assistant handler. Hamyar only declares the
     * Assistant capability, so these requests stay blocked until that role is held.
     */
    public static boolean requiresDefaultAssistantRole(String permission) {
        return RestrictedPermissionPolicy.requiresAssistantRole(permission);
    }

    public static boolean canRequestPermission(Context context, String permission) {
        return RestrictedPermissionPolicy.canRequest(permission, isDefaultAssistant(context));
    }

    /** Android 12+ Bluetooth runtime permission is enforced when the app targets API 31+. */
    public static boolean requiresBluetoothConnectPermission(Context context) {
        return context != null
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && context.getApplicationInfo().targetSdkVersion >= Build.VERSION_CODES.S;
    }

    public static boolean hasMissingAssistantRestrictedPermissions(Context context) {
        if (context == null || isDefaultAssistant(context)) {
            return false;
        }
        for (String permission : REQUIRED_PERMISSIONS) {
            if (requiresDefaultAssistantRole(permission) && !has(context, permission)) {
                return true;
            }
        }
        return false;
    }

    public static List<String> missingPermissions(Context c) {
        List<String> missing = new ArrayList<>();
        for (String p : REQUIRED_PERMISSIONS) {
            if (!has(c, p) && canRequestPermission(c, p)) {
                missing.add(p);
            }
        }
        if (requiresBluetoothConnectPermission(c)
                && !has(c, Manifest.permission.BLUETOOTH_CONNECT)) {
            missing.add(Manifest.permission.BLUETOOTH_CONNECT);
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
        if (Manifest.permission.READ_SMS.equals(permission)) {
            return c.getString(R.string.perm_read_sms);
        }
        if (Manifest.permission.RECEIVE_SMS.equals(permission)) {
            return c.getString(R.string.perm_receive_sms);
        }
        if (Manifest.permission.READ_CALL_LOG.equals(permission)) {
            return c.getString(R.string.perm_call_log);
        }
        if (Manifest.permission.ANSWER_PHONE_CALLS.equals(permission)) {
            return c.getString(R.string.perm_answer_calls);
        }
        if (Manifest.permission.BLUETOOTH_CONNECT.equals(permission)) {
            return c.getString(R.string.perm_bluetooth);
        }
        if (Manifest.permission.ACCESS_FINE_LOCATION.equals(permission)
                || Manifest.permission.ACCESS_COARSE_LOCATION.equals(permission)) {
            return c.getString(R.string.perm_location);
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

    /** Requests all currently eligible runtime permissions; restricted permissions are role-gated. */
    public static boolean requestMissingPermissions(Activity activity, int requestCode) {
        if (activity == null) {
            return false;
        }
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

    /** Returns whether Hamyar is selected as the system's assistant. */
    public static boolean isDefaultAssistant(Context c) {
        if (c == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                RoleManager roles = (RoleManager) c.getSystemService(Context.ROLE_SERVICE);
                if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    return roles.isRoleHeld(RoleManager.ROLE_ASSISTANT);
                }
            } catch (Exception ignored) {
            }
        }
        try {
            String component = Settings.Secure.getString(c.getContentResolver(), "assistant");
            if (component == null || component.trim().isEmpty()) {
                component = Settings.Secure.getString(c.getContentResolver(), "voice_interaction_service");
            }
            ComponentName selected = ComponentName.unflattenFromString(component);
            return selected != null && c.getPackageName().equals(selected.getPackageName());
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Requests the Assistant role directly on Android 10+, with a legacy settings fallback. */
    public static boolean requestDefaultAssistant(Activity activity, int requestCode) {
        if (activity == null || isDefaultAssistant(activity)) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                RoleManager roles = (RoleManager) activity.getSystemService(Context.ROLE_SERVICE);
                if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    activity.startActivityForResult(
                            roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), requestCode);
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        openDefaultAssistantSettings(activity);
        return true;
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
