package ir.hamyar.assistant;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Optional "full access" service. It lets the assistant read the visible screen,
 * click elements, type text, scroll and press system keys. Nothing happens unless
 * the user enables this service AND the assistant calls one of the static methods.
 */
public class AssistantAccessibilityService extends AccessibilityService {

    private static final int MAX_NODES = 260;
    private static final int MAX_DEPTH = 18;
    private static final int MAX_SCREEN_CHARS = 4200;

    private static volatile AssistantAccessibilityService instance;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    // Real macro recording state (main thread only)
    private static volatile boolean recording = false;
    private static volatile String recordingName = "";
    private static volatile String foregroundPackage = "";
    private static final List<JSONObject> recordedSteps = new ArrayList<>();
    private static String lastTypeKey = "";
    private static long lastTypeAt = 0L;

    public static boolean isConnected() {
        return instance != null;
    }

    public static String getForegroundPackage() {
        return foregroundPackage;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) {
            instance = null;
        }
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }
        try {
            if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                CharSequence p = event.getPackageName();
                if (p != null) {
                    String pkg = p.toString();
                    if (!pkg.equals(getPackageName())) {
                        foregroundPackage = pkg;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        if (!recording) {
            return;
        }
        try {
            int type = event.getEventType();
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs == null ? "" : pkgCs.toString();
            if (pkg.equals(getPackageName())) {
                return;
            }
            if (type == AccessibilityEvent.TYPE_VIEW_CLICKED
                    || type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED) {
                AccessibilityNodeInfo src = event.getSource();
                if (src == null) {
                    return;
                }
                String text = nodeText(src, true).trim();
                String viewId = src.getViewIdResourceName();
                Rect r = new Rect();
                src.getBoundsInScreen(r);
                JSONObject step = new JSONObject();
                step.put("action", type == AccessibilityEvent.TYPE_VIEW_CLICKED ? "click" : "long_click");
                step.put("text", TextUtil.truncate(text, 120));
                step.put("view_id", viewId == null ? "" : viewId);
                step.put("x", r.centerX());
                step.put("y", r.centerY());
                addRecordedStep(step);
                lastTypeKey = "";
            } else if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
                AccessibilityNodeInfo src = event.getSource();
                if (src == null || !src.isEditable()) {
                    return;
                }
                List<CharSequence> texts = event.getText();
                StringBuilder sb = new StringBuilder();
                if (texts != null) {
                    for (CharSequence cs : texts) {
                        if (cs != null) {
                            sb.append(cs);
                        }
                    }
                }
                String text = sb.toString();
                if (text.isEmpty()) {
                    return;
                }
                String viewId = src.getViewIdResourceName();
                String key = pkg + "|" + (viewId == null ? "" : viewId);
                long now = System.currentTimeMillis();
                if (!recordedSteps.isEmpty() && key.equals(lastTypeKey) && now - lastTypeAt < 3500L) {
                    JSONObject last = recordedSteps.get(recordedSteps.size() - 1);
                    if ("type".equals(last.optString("action"))) {
                        last.put("text", TextUtil.truncate(text, 500));
                        lastTypeAt = now;
                        return;
                    }
                }
                Rect r = new Rect();
                src.getBoundsInScreen(r);
                JSONObject step = new JSONObject();
                step.put("action", "type");
                step.put("text", TextUtil.truncate(text, 500));
                step.put("view_id", viewId == null ? "" : viewId);
                step.put("x", r.centerX());
                step.put("y", r.centerY());
                addRecordedStep(step);
                lastTypeKey = key;
                lastTypeAt = now;
            }
        } catch (Exception ignored) {
        }
    }

    private static void addRecordedStep(JSONObject step) {
        synchronized (recordedSteps) {
            if (recordedSteps.size() >= 80) {
                return;
            }
            recordedSteps.add(step);
        }
    }

    @Override
    public void onInterrupt() {
    }

    // ------------------------------------------------------------------
    // Public static API used by ToolExecutor (safe from any thread)
    // ------------------------------------------------------------------

    public static JSONObject readScreen() {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doReadScreen();
            }
        });
    }

    public static JSONObject clickText(final String text) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doClickText(text);
            }
        });
    }

    public static JSONObject typeText(final String text) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doTypeText(text);
            }
        });
    }

    public static JSONObject scrollScreen(final String direction) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doScroll(direction);
            }
        });
    }

    public static JSONObject pressKey(final String key) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doPressKey(key);
            }
        });
    }

    /** Android 9+ only: lock and turn off the screen through the accessibility global action. */
    public static JSONObject lockScreen() {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doLockScreen();
            }
        });
    }

    public static JSONObject tap(final float x, final float y) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doGesture(x, y, x, y, 60L, "لمس");
            }
        });
    }

    public static JSONObject longPress(final float x, final float y) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doGesture(x, y, x, y, 700L, "نگه داشتن");
            }
        });
    }

    public static JSONObject swipe(final float x1, final float y1, final float x2, final float y2,
                                   final int durationMs) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doGesture(x1, y1, x2, y2, Math.max(80, durationMs), "کشیدن");
            }
        });
    }

    public static JSONObject startRecording(final String name) {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doStartRecording(name);
            }
        });
    }

    public static JSONObject stopRecording() {
        return runOnMain(new Callable<JSONObject>() {
            @Override
            public JSONObject call() {
                return instance.doStopRecording();
            }
        });
    }

    private static JSONObject runOnMain(final Callable<JSONObject> task) {
        final AssistantAccessibilityService svc = instance;
        if (svc == null) {
            return error("accessibility_not_enabled",
                    "سرویس دسترسی کامل فعال نیست. کاربر باید آن را از تنظیمات > دسترسی‌ها روشن کند.");
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try {
                return task.call();
            } catch (Throwable t) {
                return error("accessibility_error", "خطا در سرویس دسترسی: " + t.getClass().getSimpleName());
            }
        }
        final JSONObject[] holder = new JSONObject[1];
        final CountDownLatch latch = new CountDownLatch(1);
        boolean posted = svc.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    holder[0] = task.call();
                } catch (Throwable t) {
                    holder[0] = error("accessibility_error", "خطا در سرویس دسترسی: " + t.getClass().getSimpleName());
                } finally {
                    latch.countDown();
                }
            }
        });
        if (!posted) {
            return error("accessibility_error", "سرویس دسترسی آماده نیست.");
        }
        try {
            if (!latch.await(6, TimeUnit.SECONDS)) {
                return error("accessibility_timeout", "سرویس دسترسی پاسخ نداد. دوباره امتحان کن.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("accessibility_error", "درخواست قطع شد.");
        }
        return holder[0] != null ? holder[0] : error("accessibility_error", "پاسخی دریافت نشد.");
    }

    // ------------------------------------------------------------------
    // Implementations (always called on the main thread)
    // ------------------------------------------------------------------

    private JSONObject doReadScreen() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                return error("no_window", "صفحه‌ی فعالی پیدا نشد. مطمئن شو یک برنامه باز است.");
            }
            StringBuilder sb = new StringBuilder();
            String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
            String appLabel = appLabel(pkg);
            sb.append("برنامه فعلی: ").append(appLabel);
            if (!pkg.isEmpty()) {
                sb.append(" (").append(pkg).append(")");
            }
            sb.append("\n");

            List<AccessibilityNodeInfo> nodes = collectNodes(root);
            int lines = 0;
            for (AccessibilityNodeInfo node : nodes) {
                String line = describeNode(node);
                if (line == null) {
                    continue;
                }
                if (sb.length() + line.length() + 1 > MAX_SCREEN_CHARS) {
                    sb.append("… (ادامه‌ی صفحه به دلیل حجم زیاد نمایش داده نشد)\n");
                    break;
                }
                sb.append(line).append("\n");
                lines++;
            }
            if (lines == 0) {
                sb.append("(عنصر قابل خواندنی روی صفحه پیدا نشد)\n");
            }
            JSONObject out = new JSONObject();
            out.put("success", true);
            out.put("app", appLabel);
            out.put("screen", sb.toString().trim());
            return out;
        } catch (Throwable t) {
            return error("accessibility_error", "خواندن صفحه ممکن نشد: " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doClickText(String query) {
        if (query == null || query.trim().isEmpty()) {
            return error("bad_args", "متن عنصر برای کلیک مشخص نیست.");
        }
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                return error("no_window", "صفحه‌ی فعالی پیدا نشد.");
            }
            String q = TextUtil.normalizeFa(query);
            List<AccessibilityNodeInfo> nodes = collectNodes(root);
            AccessibilityNodeInfo best = null;
            String bestText = "";
            int bestScore = 0;
            for (AccessibilityNodeInfo node : nodes) {
                String t = nodeText(node, false);
                if (t.isEmpty()) {
                    continue;
                }
                String nt = TextUtil.normalizeFa(t);
                if (nt.isEmpty()) {
                    continue;
                }
                int score = 0;
                if (nt.equals(q)) {
                    score = 100;
                } else if (nt.startsWith(q)) {
                    score = 86;
                } else if (nt.contains(q)) {
                    score = 76;
                } else if (q.contains(nt) && nt.length() >= 3) {
                    score = 70;
                }
                if (score > bestScore) {
                    bestScore = score;
                    best = node;
                    bestText = t;
                }
            }
            if (best == null) {
                return error("not_found", "عنصری با متن «" + TextUtil.truncate(query, 40)
                        + "» روی صفحه پیدا نشد. اول read_screen را صدا بزن.");
            }
            boolean clicked = clickNodeOrParent(best);
            if (!clicked) {
                return error("click_failed", "کلیک روی «" + TextUtil.truncate(bestText, 40) + "» ممکن نشد.");
            }
            JSONObject out = new JSONObject();
            out.put("success", true);
            out.put("clicked", TextUtil.truncate(bestText, 80));
            out.put("message", "روی «" + TextUtil.truncate(bestText, 60) + "» کلیک شد.");
            return out;
        } catch (Throwable t) {
            return error("accessibility_error", "کلیک ممکن نشد: " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doTypeText(String text) {
        if (text == null) {
            text = "";
        }
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                return error("no_window", "صفحه‌ی فعالی پیدا نشد.");
            }
            List<AccessibilityNodeInfo> nodes = collectNodes(root);
            AccessibilityNodeInfo target = null;
            AccessibilityNodeInfo firstEditable = null;
            for (AccessibilityNodeInfo node : nodes) {
                if (node.isEditable() && node.isEnabled()) {
                    if (firstEditable == null) {
                        firstEditable = node;
                    }
                    if (node.isFocused()) {
                        target = node;
                        break;
                    }
                }
            }
            if (target == null) {
                target = firstEditable;
            }
            if (target == null) {
                return error("not_found", "فیلد متنی روی صفحه پیدا نشد. اول روی کادر متن کلیک کن.");
            }
            // Focus + set text (works with Persian and most apps).
            try {
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            } catch (Exception ignored) {
            }
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean ok = false;
            try {
                ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            } catch (Exception ignored) {
            }
            if (!ok) {
                clickNodeOrParent(target);
                try {
                    ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                } catch (Exception ignored) {
                }
            }
            if (!ok) {
                return error("type_failed", "تایپ متن در این فیلد ممکن نشد. شاید برنامه اجازه نمی‌دهد.");
            }
            JSONObject out = new JSONObject();
            out.put("success", true);
            out.put("message", "متن وارد شد.");
            return out;
        } catch (Throwable t) {
            return error("accessibility_error", "تایپ متن ممکن نشد: " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doScroll(String direction) {
        boolean down = !"up".equalsIgnoreCase(direction);
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                List<AccessibilityNodeInfo> nodes = collectNodes(root);
                for (AccessibilityNodeInfo node : nodes) {
                    if (node.isScrollable() && node.isEnabled()) {
                        boolean ok = node.performAction(down
                                ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                                : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                        if (ok) {
                            JSONObject out = new JSONObject();
                            out.put("success", true);
                            out.put("message", down ? "صفحه به پایین اسکرول شد." : "صفحه به بالا اسکرول شد.");
                            return out;
                        }
                    }
                }
            }
            // Gesture fallback (API 24+)
            if (Build.VERSION.SDK_INT >= 24) {
                DisplayMetrics dm = getResources().getDisplayMetrics();
                float cx = dm.widthPixels / 2f;
                float startY = down ? dm.heightPixels * 0.72f : dm.heightPixels * 0.28f;
                float endY = down ? dm.heightPixels * 0.28f : dm.heightPixels * 0.72f;
                Path path = new Path();
                path.moveTo(cx, startY);
                path.lineTo(cx, endY);
                GestureDescription gesture = new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(path, 0, 300))
                        .build();
                boolean ok = dispatchGesture(gesture, null, null);
                if (ok) {
                    JSONObject out = new JSONObject();
                    out.put("success", true);
                    out.put("message", down ? "صفحه به پایین کشیده شد." : "صفحه به بالا کشیده شد.");
                    return out;
                }
            }
            return error("scroll_failed", "اسکرول کردن صفحه ممکن نشد.");
        } catch (Throwable t) {
            return error("accessibility_error", "اسکرول ممکن نشد: " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doPressKey(String key) {
        if (key == null) {
            return error("bad_args", "کلید مشخص نیست.");
        }
        try {
            int action;
            String label;
            if ("back".equalsIgnoreCase(key)) {
                action = GLOBAL_ACTION_BACK;
                label = "بازگشت";
            } else if ("home".equalsIgnoreCase(key)) {
                action = GLOBAL_ACTION_HOME;
                label = "خانه";
            } else if ("recents".equalsIgnoreCase(key)) {
                action = GLOBAL_ACTION_RECENTS;
                label = "برنامه‌های اخیر";
            } else if ("notifications".equalsIgnoreCase(key)) {
                action = GLOBAL_ACTION_NOTIFICATIONS;
                label = "نوار اعلان‌ها";
            } else {
                return error("bad_args", "کلید ناشناخته: " + key);
            }
            boolean ok = performGlobalAction(action);
            if (!ok) {
                return error("key_failed", "زدن دکمه‌ی «" + label + "» ممکن نشد.");
            }
            JSONObject out = new JSONObject();
            out.put("success", true);
            out.put("message", "دکمه‌ی «" + label + "» زده شد.");
            return out;
        } catch (Throwable t) {
            return error("accessibility_error", "خطا در زدن کلید: " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doLockScreen() {
        if (Build.VERSION.SDK_INT < 28) {
            return error("lock_unsupported",
                    "خاموش کردن صفحه از طریق دسترسی کامل در اندروید ۸ ممکن نیست؛ دسترسی «مدیر دستگاه» لازم است.");
        }
        try {
            boolean ok = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            if (!ok) {
                return error("lock_failed", "قفل کردن صفحه ممکن نشد.");
            }
            JSONObject out = new JSONObject();
            out.put("success", true);
            out.put("message", "صفحه خاموش و قفل شد.");
            return out;
        } catch (Throwable t) {
            return error("accessibility_error", "قفل کردن صفحه ممکن نشد: " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doGesture(float x1, float y1, float x2, float y2, long durationMs, String label) {
        if (Build.VERSION.SDK_INT < 24) {
            return error("gesture_unsupported", "لمس و کشیدن صفحه در این نسخه‌ی اندروید ممکن نیست.");
        }
        try {
            Path path = new Path();
            path.moveTo(x1, y1);
            if (x1 != x2 || y1 != y2) {
                path.lineTo(x2, y2);
            }
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, 0, Math.max(30L, durationMs));
            GestureDescription gesture = new GestureDescription.Builder().addStroke(stroke).build();
            boolean ok = dispatchGesture(gesture, null, null);
            if (!ok) {
                return error("gesture_failed", label + " روی صفحه ممکن نشد.");
            }
            JSONObject out = new JSONObject();
            out.put("success", true);
            out.put("message", label + " انجام شد.");
            return out;
        } catch (Throwable t) {
            return error("accessibility_error", "خطا در " + label + ": " + t.getClass().getSimpleName());
        }
    }

    private JSONObject doStartRecording(String name) {
        synchronized (recordedSteps) {
            recordedSteps.clear();
        }
        recordingName = name == null ? "" : name.trim();
        lastTypeKey = "";
        lastTypeAt = 0L;
        recording = true;
        JSONObject out = new JSONObject();
        try {
            out.put("success", true);
            out.put("message", "ضبط ماکرو شروع شد. حالا در برنامه‌ها کارها را انجام بده و بعد بگو ضبط تمام شد.");
        } catch (Exception ignored) {
        }
        return out;
    }

    private JSONObject doStopRecording() {
        recording = false;
        JSONArray arr = new JSONArray();
        synchronized (recordedSteps) {
            for (JSONObject s : recordedSteps) {
                arr.put(s);
            }
            recordedSteps.clear();
        }
        lastTypeKey = "";
        JSONObject out = new JSONObject();
        try {
            out.put("success", true);
            out.put("name", recordingName);
            out.put("count", arr.length());
            out.put("steps", arr);
        } catch (Exception ignored) {
        }
        recordingName = "";
        return out;
    }

    // ------------------------------------------------------------------
    // Node helpers
    // ------------------------------------------------------------------

    private List<AccessibilityNodeInfo> collectNodes(AccessibilityNodeInfo root) {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        ArrayDeque<NodeDepth> queue = new ArrayDeque<>();
        queue.add(new NodeDepth(root, 0));
        int visited = 0;
        while (!queue.isEmpty() && visited < MAX_NODES) {
            NodeDepth nd = queue.poll();
            AccessibilityNodeInfo node = nd.node;
            visited++;
            out.add(node);
            if (nd.depth >= MAX_DEPTH) {
                continue;
            }
            int count;
            try {
                count = node.getChildCount();
            } catch (Exception e) {
                count = 0;
            }
            for (int i = 0; i < count && queue.size() + visited < MAX_NODES * 2; i++) {
                try {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) {
                        queue.add(new NodeDepth(child, nd.depth + 1));
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return out;
    }

    private static class NodeDepth {
        final AccessibilityNodeInfo node;
        final int depth;

        NodeDepth(AccessibilityNodeInfo node, int depth) {
            this.node = node;
            this.depth = depth;
        }
    }

    private String nodeText(AccessibilityNodeInfo node, boolean includeHint) {
        StringBuilder sb = new StringBuilder();
        try {
            if (node.getText() != null) {
                String t = node.getText().toString().trim();
                if (!t.isEmpty()) {
                    sb.append(t);
                }
            }
        } catch (Exception ignored) {
        }
        try {
            if (node.getContentDescription() != null) {
                String d = node.getContentDescription().toString().trim();
                if (!d.isEmpty() && sb.indexOf(d) < 0) {
                    if (sb.length() > 0) {
                        sb.append(" | ");
                    }
                    sb.append(d);
                }
            }
        } catch (Exception ignored) {
        }
        if (sb.length() == 0 && includeHint && Build.VERSION.SDK_INT >= 26) {
            try {
                CharSequence hint = node.getHintText();
                if (hint != null && hint.length() > 0) {
                    sb.append(hint.toString().trim());
                }
            } catch (Exception ignored) {
            }
        }
        return sb.toString();
    }

    private String describeNode(AccessibilityNodeInfo node) {
        String text = TextUtil.truncate(nodeText(node, true), 150);
        boolean editable = node.isEditable();
        boolean clickable = node.isClickable();
        boolean scrollable = node.isScrollable();
        boolean checkable = node.isCheckable();
        boolean checked = node.isChecked();
        boolean focused = node.isFocused();
        if (text.isEmpty() && !editable && !clickable && !scrollable) {
            return null;
        }
        if (text.isEmpty() && clickable && !editable) {
            // Clickable containers without labels are usually noise.
            return null;
        }
        StringBuilder flags = new StringBuilder();
        if (clickable) {
            flags.append("قابل‌کلیک");
        }
        if (editable) {
            if (flags.length() > 0) {
                flags.append("، ");
            }
            flags.append("قابل‌ویرایش");
        }
        if (scrollable) {
            if (flags.length() > 0) {
                flags.append("، ");
            }
            flags.append("قابل‌اسکرول");
        }
        if (checkable) {
            if (flags.length() > 0) {
                flags.append("، ");
            }
            flags.append(checked ? "انتخاب‌شده" : "انتخاب‌نشده");
        }
        if (focused) {
            if (flags.length() > 0) {
                flags.append("، ");
            }
            flags.append("فوکوس‌شده");
        }
        StringBuilder line = new StringBuilder("- ");
        if (text.isEmpty()) {
            line.append("[فیلد متنی خالی]");
        } else {
            line.append("«").append(text).append("»");
        }
        if (flags.length() > 0) {
            line.append(" [").append(flags).append("]");
        }
        return line.toString();
    }

    private boolean clickNodeOrParent(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo current = node;
        for (int i = 0; i < 8 && current != null; i++) {
            try {
                if (current.isClickable() || i == 0) {
                    if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return true;
                    }
                }
            } catch (Exception ignored) {
            }
            try {
                current = current.getParent();
            } catch (Exception e) {
                current = null;
            }
        }
        return false;
    }

    private String appLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return "نامشخص";
        }
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            return label == null ? pkg : label.toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    private static JSONObject error(String code, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("error", code);
            o.put("message", message);
            if ("accessibility_not_enabled".equals(code)) {
                o.put("accessibility_not_enabled", true);
            }
        } catch (Exception ignored) {
        }
        return o;
    }
}
