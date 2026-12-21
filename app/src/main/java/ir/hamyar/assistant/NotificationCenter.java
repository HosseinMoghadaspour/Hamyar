package ir.hamyar.assistant;

import android.app.Notification;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * In-memory ring buffer of recent notifications (max 30) collected by HamyarNotificationListener.
 * Only active notifications are kept; nothing is written to disk. The assistant reads them only
 * when the user explicitly asks via the read_notifications / reply_notification tools.
 */
public final class NotificationCenter {

    public static class Item {
        public String packageName = "";
        public String appLabel = "";
        public String title = "";
        public String text = "";
        public String key = "";
        public int id = 0;
        public long postedAt = 0L;
        public boolean hasReply = false;
        public StatusBarNotification sbn;
    }

    private static final int MAX_ITEMS = 30;
    private static final List<Item> ITEMS = Collections.synchronizedList(new ArrayList<Item>());
    private static volatile boolean connected = false;

    private NotificationCenter() {
    }

    public static boolean isListenerConnected() {
        return connected;
    }

    static void setConnected(boolean value) {
        connected = value;
        if (!value) {
            ITEMS.clear();
        }
    }

    static void onPosted(Context context, StatusBarNotification sbn) {
        if (context == null || sbn == null || sbn.getNotification() == null) {
            return;
        }
        try {
            Context app = context.getApplicationContext();
            String pkg = sbn.getPackageName() == null ? "" : sbn.getPackageName();
            if (pkg.equals(app.getPackageName())) {
                return;
            }
            Notification n = sbn.getNotification();
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
                return;
            }
            Bundle extras = n.extras;
            if (extras == null) {
                return;
            }
            String title = charSeq(extras.getCharSequence(Notification.EXTRA_TITLE));
            String text = charSeq(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
            if (text.isEmpty()) {
                text = charSeq(extras.getCharSequence(Notification.EXTRA_TEXT));
            }
            if (text.isEmpty()) {
                CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
                if (lines != null) {
                    StringBuilder sb = new StringBuilder();
                    for (CharSequence line : lines) {
                        if (line == null) {
                            continue;
                        }
                        if (sb.length() > 0) {
                            sb.append("\n");
                        }
                        sb.append(line);
                    }
                    text = sb.toString();
                }
            }
            if (text.trim().isEmpty() && title.trim().isEmpty()) {
                return;
            }
            // Skip pure ongoing/service noise unless it can be replied to (e.g. music player).
            boolean hasReply = hasReplyAction(n);
            if (!hasReply && (n.flags & Notification.FLAG_ONGOING_EVENT) != 0) {
                return;
            }
            Item item = new Item();
            item.packageName = pkg;
            item.appLabel = appLabel(app, pkg);
            item.title = TextUtil.truncate(title.trim(), 120);
            item.text = TextUtil.truncate(text.trim(), 600);
            item.key = sbn.getKey() == null ? (pkg + "|" + item.title + "|" + item.text) : sbn.getKey();
            item.id = sbn.getId();
            item.postedAt = sbn.getPostTime();
            item.hasReply = hasReply;
            item.sbn = sbn;
            synchronized (ITEMS) {
                Iterator<Item> it = ITEMS.iterator();
                while (it.hasNext()) {
                    Item old = it.next();
                    if (item.key.equals(old.key)) {
                        it.remove();
                    }
                }
                ITEMS.add(0, item);
                while (ITEMS.size() > MAX_ITEMS) {
                    ITEMS.remove(ITEMS.size() - 1);
                }
            }
            ProactiveCenter.onNotification(app, item);
        } catch (Exception ignored) {
        }
    }

    static void onRemoved(StatusBarNotification sbn) {
        if (sbn == null) {
            return;
        }
        try {
            String key = sbn.getKey();
            synchronized (ITEMS) {
                Iterator<Item> it = ITEMS.iterator();
                while (it.hasNext()) {
                    Item item = it.next();
                    if ((key != null && key.equals(item.key))
                            || (key == null && sbn.getPackageName() != null
                            && sbn.getPackageName().equals(item.packageName) && sbn.getId() == item.id)) {
                        it.remove();
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Snapshot of recent notifications, newest first. */
    public static List<Item> recent(int max) {
        List<Item> out = new ArrayList<>();
        synchronized (ITEMS) {
            for (int i = 0; i < ITEMS.size() && i < max; i++) {
                out.add(ITEMS.get(i));
            }
        }
        return out;
    }

    public static Item findReplyTarget(String target, boolean onlyReplyable) {
        String q = TextUtil.normalizeFa(target == null ? "" : target);
        Item best = null;
        int bestScore = 0;
        synchronized (ITEMS) {
            for (Item item : ITEMS) {
                if (onlyReplyable && !item.hasReply) {
                    continue;
                }
                if (q.isEmpty()) {
                    return item;
                }
                String appNorm = TextUtil.normalizeFa(item.appLabel + " " + item.packageName);
                String titleNorm = TextUtil.normalizeFa(item.title);
                String textNorm = TextUtil.normalizeFa(TextUtil.truncate(item.text, 200));
                int score = 0;
                if (appNorm.contains(q) || titleNorm.contains(q) || textNorm.contains(q)) {
                    score = 100;
                } else {
                    score = Math.max(Phonetic.queryNameScore(q, appNorm), Phonetic.queryNameScore(q, titleNorm));
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = item;
                }
            }
        }
        return bestScore >= 70 ? best : null;
    }

    /** Sends a direct reply using the notification's RemoteInput action (Android 7+). */
    public static boolean sendReply(Context context, Item item, String message) {
        if (context == null || item == null || item.sbn == null || message == null) {
            return false;
        }
        try {
            Notification n = item.sbn.getNotification();
            if (n == null || n.actions == null) {
                return false;
            }
            for (Notification.Action action : n.actions) {
                if (action == null || action.actionIntent == null) {
                    continue;
                }
                RemoteInput[] inputs = action.getRemoteInputs();
                if (inputs == null || inputs.length == 0) {
                    continue;
                }
                Intent intent = new Intent();
                Bundle results = new Bundle();
                for (RemoteInput input : inputs) {
                    if (input != null && input.getResultKey() != null) {
                        results.putCharSequence(input.getResultKey(), message);
                    }
                }
                RemoteInput.addResultsToIntent(inputs, intent, results);
                action.actionIntent.send(context, 0, intent);
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean hasReplyAction(Notification n) {
        try {
            if (n == null || n.actions == null) {
                return false;
            }
            for (Notification.Action action : n.actions) {
                if (action == null || action.actionIntent == null) {
                    continue;
                }
                RemoteInput[] inputs = action.getRemoteInputs();
                if (inputs != null && inputs.length > 0) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static String appLabel(Context context, String pkg) {
        try {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            return label == null ? pkg : label.toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    private static String charSeq(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }
}
