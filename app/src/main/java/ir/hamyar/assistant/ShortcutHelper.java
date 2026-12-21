package ir.hamyar.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/** Publishes routines and macros as dynamic launcher shortcuts (long-press app icon). */
public final class ShortcutHelper {

    private ShortcutHelper() {
    }

    public static void refresh(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 25) {
            return;
        }
        try {
            Context app = context.getApplicationContext();
            ShortcutManager sm = (ShortcutManager) app.getSystemService(Context.SHORTCUT_SERVICE);
            if (sm == null) {
                return;
            }
            int max = Math.max(1, Math.min(4, sm.getMaxShortcutCountPerActivity()));
            List<ShortcutInfo> shortcuts = new ArrayList<>();
            ChatStore cs = new ChatStore(app);
            try {
                for (ChatStore.Routine r : cs.listRoutines()) {
                    if (!r.enabled || shortcuts.size() >= max) {
                        continue;
                    }
                    if ("location".equals(r.triggerType)) {
                        continue;
                    }
                    String label = r.name == null || r.name.trim().isEmpty() ? "روتین" : r.name.trim();
                    Intent i = new Intent(app, CommandReceiver.class);
                    i.setAction(CommandReceiver.ACTION_RUN);
                    i.putExtra(CommandReceiver.EXTRA_COMMAND, r.prompt);
                    shortcuts.add(new ShortcutInfo.Builder(app, "routine_" + r.id)
                            .setShortLabel(TextUtil.truncate(label, 25))
                            .setLongLabel("همیار — روتین " + TextUtil.truncate(label, 40))
                            .setIcon(Icon.createWithResource(app, R.drawable.ic_stat_assistant))
                            .setIntent(i)
                            .build());
                }
                for (ChatStore.Macro m : cs.listMacros(50)) {
                    if (shortcuts.size() >= max) {
                        break;
                    }
                    String label = m.name == null || m.name.trim().isEmpty() ? "ماکرو" : m.name.trim();
                    Intent i = new Intent(app, CommandReceiver.class);
                    i.setAction(CommandReceiver.ACTION_RUN);
                    i.putExtra(CommandReceiver.EXTRA_COMMAND, "ماکرو «" + label + "» رو اجرا کن");
                    shortcuts.add(new ShortcutInfo.Builder(app, "macro_" + m.id)
                            .setShortLabel(TextUtil.truncate(label, 25))
                            .setLongLabel("همیار — ماکرو " + TextUtil.truncate(label, 40))
                            .setIcon(Icon.createWithResource(app, R.drawable.ic_stat_assistant))
                            .setIntent(i)
                            .build());
                }
            } finally {
                cs.close();
            }
            sm.setDynamicShortcuts(shortcuts);
        } catch (Exception ignored) {
        }
    }
}
