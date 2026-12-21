package ir.hamyar.assistant;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.widget.RemoteViews;

/** Home-screen widget: one tap opens Hamyar and starts listening. */
public class HamyarWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (context == null || appWidgetManager == null || appWidgetIds == null) {
            return;
        }
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_hamyar);
        Intent open = new Intent(context, MainActivity.class);
        open.setAction(Intent.ACTION_ASSIST);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(context, 21, open, flags);
        views.setOnClickPendingIntent(R.id.widgetRoot, pi);
        appWidgetManager.updateAppWidget(appWidgetIds, views);
    }

    /** Called after install/update so already-placed widgets pick up the click handler. */
    public static void refreshAll(Context context) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            ComponentName cn = new ComponentName(context, HamyarWidgetProvider.class);
            int[] ids = mgr.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                new HamyarWidgetProvider().onUpdate(context, mgr, ids);
            }
        } catch (Exception ignored) {
        }
    }
}
