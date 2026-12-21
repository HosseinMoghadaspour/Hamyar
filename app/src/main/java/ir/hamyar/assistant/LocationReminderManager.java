package ir.hamyar.assistant;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.location.LocationManager;
import android.os.Build;

/** Registers/unregisters location-based reminders as Android proximity alerts. */
public final class LocationReminderManager {

    public static final String ACTION_LOCATION = "ir.hamyar.assistant.action.LOCATION_REMINDER";
    public static final String EXTRA_ROUTINE_ID = "routine_id";

    private LocationReminderManager() {
    }

    public static PendingIntent pendingIntent(Context context, long id) {
        Intent i = new Intent(context.getApplicationContext(), LocationReminderReceiver.class);
        i.setAction(ACTION_LOCATION);
        i.putExtra(EXTRA_ROUTINE_ID, id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(context.getApplicationContext(),
                (int) (200000 + (id & 0x7fffffff)), i, flags);
    }

    public static boolean register(Context context, ChatStore.Routine routine) {
        if (context == null || routine == null || !"location".equals(routine.triggerType)) {
            return false;
        }
        if (!Ui.has(context, Manifest.permission.ACCESS_FINE_LOCATION)
                && !Ui.has(context, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            return false;
        }
        try {
            String[] parts = (routine.triggerValue == null ? "" : routine.triggerValue).split(",");
            if (parts.length < 3) {
                return false;
            }
            double lat = Double.parseDouble(parts[0].trim());
            double lon = Double.parseDouble(parts[1].trim());
            float radius = Math.max(50f, Float.parseFloat(parts[2].trim()));
            LocationManager lm = (LocationManager) context.getApplicationContext()
                    .getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) {
                return false;
            }
            lm.addProximityAlert(lat, lon, radius, -1L, pendingIntent(context, routine.id));
            return true;
        } catch (SecurityException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    public static void unregister(Context context, long id) {
        if (context == null) {
            return;
        }
        try {
            LocationManager lm = (LocationManager) context.getApplicationContext()
                    .getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                lm.removeProximityAlert(pendingIntent(context, id));
            }
        } catch (Exception ignored) {
        }
    }

    public static void registerAll(Context context) {
        if (context == null) {
            return;
        }
        ChatStore cs = null;
        try {
            cs = new ChatStore(context);
            for (ChatStore.Routine r : cs.listRoutines()) {
                if (r.enabled && "location".equals(r.triggerType)) {
                    register(context, r);
                }
            }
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
}
