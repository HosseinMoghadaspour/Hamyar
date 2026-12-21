package ir.hamyar.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

/** Writes a timestamped backup file and keeps the newest 7 automatic backups. */
public class BackupReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        try {
            BackupScheduler.reschedule(app);
            final AppPrefs prefs = AppPrefs.get(app);
            if (!prefs.isAutoBackupEnabled()) {
                return;
            }
            final PendingResult pending = goAsync();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String json = BackupHelper.exportJson(app);
                        File dir = app.getExternalFilesDir("backups");
                        if (dir == null) {
                            dir = new File(app.getFilesDir(), "backups");
                        }
                        //noinspection ResultOfMethodCallIgnored
                        dir.mkdirs();
                        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
                        File out = new File(dir, "hamyar-backup-" + stamp + ".json");
                        FileOutputStream fos = new FileOutputStream(out);
                        try {
                            fos.write(json.getBytes("UTF-8"));
                            fos.flush();
                        } finally {
                            fos.close();
                        }
                        prefs.setLastBackup(System.currentTimeMillis(), out.getAbsolutePath());
                        prune(dir);
                    } catch (Exception ignored) {
                    } finally {
                        try {
                            pending.finish();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }, "hamyar-backup").start();
        } catch (Exception ignored) {
        }
    }

    private static void prune(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null || files.length <= 7) {
                return;
            }
            Arrays.sort(files, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(b.lastModified(), a.lastModified());
                }
            });
            for (int i = 7; i < files.length; i++) {
                //noinspection ResultOfMethodCallIgnored
                files[i].delete();
            }
        } catch (Exception ignored) {
        }
    }
}
