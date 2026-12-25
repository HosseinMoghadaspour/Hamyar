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

/** Writes encrypted timestamped backups and keeps the newest seven automatic backups. */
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
            // Never create a plaintext automatic backup. The passphrase is stored encrypted
            // in SharedPreferences using the device's Android Keystore key.
            final String password = prefs.getBackupPassword();
            if (password == null || password.length() < 12) {
                return;
            }

            final PendingResult pending = goAsync();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        String json = BackupHelper.exportEncrypted(app, password);
                        File dir = app.getExternalFilesDir("backups");
                        if (dir == null) {
                            dir = new File(app.getFilesDir(), "backups");
                        }
                        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
                            throw new IllegalStateException("Could not create backup directory");
                        }

                        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
                                .format(new Date());
                        File temp = File.createTempFile("hamyar-backup-", ".tmp", dir);
                        try {
                            FileOutputStream fos = new FileOutputStream(temp);
                            try {
                                fos.write(json.getBytes("UTF-8"));
                                fos.flush();
                                fos.getFD().sync();
                            } finally {
                                fos.close();
                            }

                            File out = new File(dir, "hamyar-backup-" + stamp + ".hbk");
                            if (out.exists() || !temp.renameTo(out)) {
                                throw new IllegalStateException("Could not finalize backup file");
                            }
                            prefs.setLastBackup(System.currentTimeMillis(), out.getAbsolutePath());
                            prune(dir);
                        } finally {
                            if (temp.exists()) {
                                //noinspection ResultOfMethodCallIgnored
                                temp.delete();
                            }
                        }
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
            if (files == null) {
                return;
            }

            // Remove legacy plaintext auto-backups only after a new encrypted file exists.
            for (File file : files) {
                String name = file.getName();
                if (file.isFile() && name.startsWith("hamyar-backup-") && name.endsWith(".json")) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                }
            }

            File[] encrypted = dir.listFiles(new java.io.FilenameFilter() {
                @Override
                public boolean accept(File directory, String name) {
                    return name.startsWith("hamyar-backup-") && name.endsWith(".hbk");
                }
            });
            if (encrypted == null || encrypted.length <= 7) {
                return;
            }
            Arrays.sort(encrypted, new Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return Long.compare(b.lastModified(), a.lastModified());
                }
            });
            for (int i = 7; i < encrypted.length; i++) {
                //noinspection ResultOfMethodCallIgnored
                encrypted[i].delete();
            }
        } catch (Exception ignored) {
        }
    }
}
