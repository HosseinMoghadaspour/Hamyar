package ir.hamyar.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.util.Calendar;
import java.util.List;

/**
 * Lightweight foreground watcher for user-defined routines.
 *
 * Triggers:
 *  - time: HH:MM (once per day)
 *  - battery_below / battery_above: percent threshold
 *  - charging: when the phone starts charging
 *  - wifi_connected / wifi_disconnected
 *
 * When a routine is due it opens the assistant dialog (over the lock screen) with the
 * routine's prompt and the model executes all steps by itself.
 */
public class RoutineService extends Service {

    private static final String CHANNEL_ID = "hamyar_routines";
    private static final int NOTIF_ID = 1005;
    private static final long CHECK_INTERVAL_MS = 30000L;
    private static final long COOLDOWN_MS = 15L * 60L * 1000L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean checking = false;
    private boolean firstCheck = true;
    private boolean lastScreenOn = false;
    private boolean lastHeadset = false;
    private boolean lastCallRinging = false;
    private String lastForegroundPackage = "";

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!checking) {
                return;
            }
            try {
                checkRoutines();
            } catch (Throwable ignored) {
            }
            main.postDelayed(this, CHECK_INTERVAL_MS);
        }
    };

    public static void startIfNeeded(Context context) {
        if (context == null) {
            return;
        }
        try {
            ChatStore cs = new ChatStore(context);
            int count;
            try {
                count = cs.countRoutines();
            } finally {
                cs.close();
            }
            if (count <= 0) {
                stop(context);
                return;
            }
            Intent i = new Intent(context.getApplicationContext(), RoutineService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                context.getApplicationContext().startForegroundService(i);
            } else {
                context.getApplicationContext().startService(i);
            }
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            context.getApplicationContext().stopService(
                    new Intent(context.getApplicationContext(), RoutineService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        showNotification();
        checking = true;
        main.post(tick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!checking) {
            checking = true;
            main.post(tick);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        checking = false;
        main.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void showNotification() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                        getString(R.string.routines_channel_name), NotificationManager.IMPORTANCE_LOW);
                ch.setDescription(getString(R.string.routines_channel_desc));
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setAction(Intent.ACTION_ASSIST);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            piFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 14, open, piFlags);
        b.setSmallIcon(R.drawable.ic_stat_assistant)
                .setContentTitle(getString(R.string.routines_notification_title))
                .setContentText(getString(R.string.routines_notification_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false);
        startForeground(NOTIF_ID, b.build());
    }

    private void checkRoutines() {
        ChatStore cs = null;
        List<ChatStore.Routine> routines;
        try {
            cs = new ChatStore(this);
            routines = cs.listRoutines();
        } catch (Exception e) {
            return;
        } finally {
            // listRoutines returns a detached list; close the helper after reading.
            if (cs != null) {
                try {
                    cs.close();
                } catch (Exception ignored) {
                }
            }
        }
        boolean anyEnabled = false;
        for (ChatStore.Routine r : routines) {
            if (r.enabled) {
                anyEnabled = true;
                break;
            }
        }
        if (!anyEnabled) {
            stopSelf();
            return;
        }

        long now = System.currentTimeMillis();
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int minute = cal.get(Calendar.MINUTE);
        boolean charging = isCharging();
        int battery = batteryPercent();
        boolean wifi = isWifiConnected();
        boolean screenOn = SystemControls.isScreenInteractive(this);
        boolean headset = isHeadsetConnected();
        boolean callRinging = isCallRinging();
        String fgPkg = AssistantAccessibilityService.getForegroundPackage();

        for (ChatStore.Routine r : routines) {
            if (!r.enabled) {
                continue;
            }
            boolean due = false;
            String type = r.triggerType == null ? "" : r.triggerType.toLowerCase();
            String value = r.triggerValue == null ? "" : TextUtil.normalizeDigits(r.triggerValue).trim();
            if ("time".equals(type)) {
                String[] parts = value.split(":");
                if (parts.length >= 2) {
                    try {
                        int th = Integer.parseInt(parts[0].trim());
                        int tm = Integer.parseInt(parts[1].trim());
                        if (th == hour && tm == minute && !ranToday(r.lastRun, now)) {
                            due = true;
                        }
                    } catch (Exception ignored) {
                    }
                }
            } else if ("battery_below".equals(type)) {
                int threshold = parseInt(value, 20);
                if (battery >= 0 && battery <= threshold && now - r.lastRun > COOLDOWN_MS) {
                    due = true;
                }
            } else if ("battery_above".equals(type)) {
                int threshold = parseInt(value, 80);
                if (battery >= 0 && battery >= threshold && now - r.lastRun > COOLDOWN_MS) {
                    due = true;
                }
            } else if ("charging".equals(type)) {
                if (charging && now - r.lastRun > COOLDOWN_MS) {
                    due = true;
                }
            } else if ("wifi_connected".equals(type)) {
                if (wifi && now - r.lastRun > COOLDOWN_MS) {
                    due = true;
                }
            } else if ("wifi_disconnected".equals(type)) {
                if (!wifi && now - r.lastRun > COOLDOWN_MS) {
                    due = true;
                }
            } else if ("screen_on".equals(type)) {
                if (!firstCheck && screenOn && !lastScreenOn && now - r.lastRun > 30000L) {
                    due = true;
                }
            } else if ("screen_off".equals(type)) {
                if (!firstCheck && !screenOn && lastScreenOn && now - r.lastRun > 30000L) {
                    due = true;
                }
            } else if ("headset_connected".equals(type)) {
                if (!firstCheck && headset && !lastHeadset && now - r.lastRun > 30000L) {
                    due = true;
                }
            } else if ("incoming_call".equals(type)) {
                if (!firstCheck && callRinging && !lastCallRinging && now - r.lastRun > 30000L) {
                    due = true;
                }
            } else if ("app_opened".equals(type)) {
                if (!firstCheck && fgPkg != null && !fgPkg.isEmpty()
                        && !fgPkg.equals(lastForegroundPackage)
                        && matchesApp(fgPkg, r.triggerValue)
                        && now - r.lastRun > 30000L) {
                    due = true;
                }
            }
            if (due) {
                markRun(r.id, now);
                launchRoutine(r);
            }
        }
        lastScreenOn = screenOn;
        lastHeadset = headset;
        lastCallRinging = callRinging;
        lastForegroundPackage = fgPkg == null ? "" : fgPkg;
        firstCheck = false;
    }

    private boolean matchesApp(String pkg, String query) {
        if (query == null || query.trim().isEmpty()) {
            return false;
        }
        String q = TextUtil.normalizeFa(query);
        if (TextUtil.normalizeFa(pkg).contains(q) || pkg.toLowerCase().contains(query.trim().toLowerCase())) {
            return true;
        }
        try {
            CharSequence label = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(pkg, 0));
            if (label != null) {
                String nl = TextUtil.normalizeFa(label.toString());
                if (nl.contains(q) || q.contains(nl)) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean isHeadsetConnected() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return false;
            }
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                for (android.media.AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                    int t = d.getType();
                    if (t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                            || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            || t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                        return true;
                    }
                }
                return false;
            }
            return am.isWiredHeadsetOn();
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isCallRinging() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            return am != null && am.getMode() == AudioManager.MODE_RINGTONE;
        } catch (Exception e) {
            return false;
        }
    }

    private void markRun(long id, long when) {
        ChatStore cs = null;
        try {
            cs = new ChatStore(this);
            cs.markRoutineRun(id, when);
        } catch (Exception ignored) {
        } finally {
            if (cs != null) {
                try {
                    cs.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void launchRoutine(ChatStore.Routine r) {
        try {
            Intent open = new Intent(this, WakeDialogActivity.class);
            open.setAction(WakeDialogActivity.ACTION_ROUTINE);
            open.putExtra(MorningRoutine.EXTRA_PROMPT, r.prompt);
            open.putExtra(WakeDialogActivity.EXTRA_ROUTINE_LABEL, "⏰ روتین: " + r.name);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(open);
        } catch (Exception ignored) {
        }
    }

    private static boolean ranToday(long lastRun, long now) {
        if (lastRun <= 0) {
            return false;
        }
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(lastRun);
        Calendar b = Calendar.getInstance();
        b.setTimeInMillis(now);
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    private boolean isCharging() {
        try {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery == null) {
                return false;
            }
            int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            return status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
        } catch (Exception e) {
            return false;
        }
    }

    private int batteryPercent() {
        try {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (battery == null) {
                return -1;
            }
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level < 0 || scale <= 0) {
                return -1;
            }
            return Math.round(level * 100f / scale);
        } catch (Exception e) {
            return -1;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean isWifiConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
            return info != null && info.isConnected() && info.getType() == ConnectivityManager.TYPE_WIFI;
        } catch (Exception e) {
            return false;
        }
    }
}
