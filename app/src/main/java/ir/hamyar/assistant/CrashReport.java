package ir.hamyar.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Lightweight crash diagnostics: saves the last uncaught exception (device info + stack trace)
 * and can show a readable, copyable error screen instead of silently closing the app.
 */
public final class CrashReport {

    private static final String LAST_CRASH = "last_crash.txt";

    private CrashReport() {
    }

    public static void install(final Context appContext) {
        final Context ctx = appContext.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    save(ctx, e, t);
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(t, e);
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid());
                    System.exit(1);
                }
            }
        });
    }

    public static String deviceInfo(Context c) {
        String version = "";
        try {
            version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        return Build.MANUFACTURER + " " + Build.MODEL + " | Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ") | Hamyar " + version;
    }

    public static String format(Context c, Throwable e, Thread t) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        pw.println("زمان: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
        pw.println("دستگاه: " + deviceInfo(c));
        if (t != null) {
            pw.println("ترد: " + t.getName());
        }
        pw.println("---");
        if (e != null) {
            e.printStackTrace(pw);
        } else {
            pw.println("(بدون جزئیات)");
        }
        pw.flush();
        return sw.toString();
    }

    public static void save(Context c, Throwable e, Thread t) {
        String text = format(c, e, t);
        try {
            FileOutputStream fos = new FileOutputStream(new File(c.getFilesDir(), LAST_CRASH));
            try {
                fos.write(text.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } finally {
                fos.close();
            }
        } catch (Exception ignored) {
        }
        try {
            File ext = c.getExternalFilesDir(null);
            if (ext != null) {
                File f = new File(ext, "Hamyar-crash.txt");
                FileOutputStream fos = new FileOutputStream(f);
                try {
                    fos.write(text.getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                } finally {
                    fos.close();
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static String readLast(Context c) {
        try {
            File f = new File(c.getFilesDir(), LAST_CRASH);
            if (!f.exists() || f.length() == 0) {
                return "";
            }
            FileInputStream fis = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                fis.close();
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static void clearLast(Context c) {
        try {
            //noinspection ResultOfMethodCallIgnored
            new File(c.getFilesDir(), LAST_CRASH).delete();
        } catch (Exception ignored) {
        }
    }

    /** Replaces the activity content with a readable, selectable stack trace instead of crashing. */
    public static void showErrorScreen(final Activity a, Throwable e, String where) {
        save(a, e, Thread.currentThread());
        final String report = "خطا در: " + where + "\n\n" + format(a, e, Thread.currentThread());
        try {
            int pad = Math.round(16 * a.getResources().getDisplayMetrics().density);
            LinearLayout root = new LinearLayout(a);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(0xFF0B1020);
            root.setPadding(pad, pad, pad, pad);

            TextView title = new TextView(a);
            title.setText("⚠️ متأسفانه خطایی رخ داد");
            title.setTextColor(0xFFF4F6FF);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            root.addView(title);

            TextView hint = new TextView(a);
            hint.setText("متن زیر را کپی یا اسکرین‌شات بگیر و برای توسعه‌دهنده بفرست:");
            hint.setTextColor(0xFF94A3C4);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            root.addView(hint);

            Button copy = new Button(a);
            copy.setText("کپی متن خطا");
            copy.setAllCaps(false);
            copy.setOnClickListener(new android.view.View.OnClickListener() {
                @Override
                public void onClick(android.view.View v) {
                    try {
                        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Hamyar crash", report));
                            Toast.makeText(a, "کپی شد", Toast.LENGTH_SHORT).show();
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
            root.addView(copy);

            TextView tv = new TextView(a);
            tv.setText(report);
            tv.setTextIsSelectable(true);
            tv.setTextColor(0xFFF4F6FF);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setPadding(0, pad / 2, 0, 0);

            ScrollView sv = new ScrollView(a);
            sv.addView(tv, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            root.addView(sv, lp);
            a.setContentView(root);
        } catch (Throwable ignored) {
        }
    }

    /** Shows the last saved crash (if any) once in the main screen, with a copy button. */
    public static void showLastCrashDialog(final Activity a) {
        final String report = readLast(a);
        if (TextUtils.isEmpty(report)) {
            return;
        }
        clearLast(a);
        try {
            AlertDialog d = new AlertDialog.Builder(a)
                    .setTitle("گزارش خطای قبلی")
                    .setMessage(report)
                    .setPositiveButton("کپی و بستن", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            try {
                                ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText("Hamyar crash", report));
                                    Toast.makeText(a, "کپی شد", Toast.LENGTH_SHORT).show();
                                }
                            } catch (Exception ignored) {
                            }
                        }
                    })
                    .setNegativeButton("بستن", null)
                    .create();
            d.show();
        } catch (Exception ignored) {
        }
    }
}
