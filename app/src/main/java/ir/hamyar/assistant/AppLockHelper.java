package ir.hamyar.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** Optional app lock: PIN + fingerprint (if available). Unlocked for the current app session. */
public final class AppLockHelper {

    private static boolean unlocked = false;
    private static AlertDialog dialog;
    private static CancellationSignal cancelSignal;

    private AppLockHelper() {
    }

    public static void lock() {
        unlocked = false;
    }

    public static void ensureUnlocked(final Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        try {
            if (unlocked) {
                return;
            }
            final AppPrefs prefs = AppPrefs.get(activity);
            if (!prefs.isAppLockEnabled()) {
                unlocked = true;
                return;
            }
            if (dialog != null && dialog.isShowing()) {
                return;
            }
            final String expected = prefs.getAppLockPin();
            LinearLayout box = new LinearLayout(activity);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            int pad = Ui.dp(activity, 18);
            box.setPadding(pad, Ui.dp(activity, 8), pad, pad);

            TextView msg = new TextView(activity);
            msg.setText(R.string.lock_message);
            msg.setTextColor(0xFF94A3C4);
            msg.setTextSize(13);
            box.addView(msg);

            final EditText pinInput = new EditText(activity);
            pinInput.setHint(R.string.lock_pin_hint);
            pinInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            pinInput.setSingleLine(true);
            pinInput.setPadding(Ui.dp(activity, 14), Ui.dp(activity, 12), Ui.dp(activity, 14), Ui.dp(activity, 12));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ilp.topMargin = Ui.dp(activity, 10);
            box.addView(pinInput, ilp);

            final FingerprintManager fm = getFingerprintManager(activity);
            final boolean fpAvailable = fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints();
            if (fpAvailable) {
                TextView fpBtn = new TextView(activity);
                fpBtn.setText(R.string.lock_fingerprint);
                fpBtn.setTextColor(0xFF9B8CFF);
                fpBtn.setTextSize(14);
                fpBtn.setGravity(Gravity.CENTER);
                fpBtn.setPadding(0, Ui.dp(activity, 12), 0, Ui.dp(activity, 4));
                box.addView(fpBtn);
                fpBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startFingerprint(activity, fm);
                    }
                });
            }

            final AlertDialog d = new AlertDialog.Builder(activity)
                    .setTitle(R.string.lock_title)
                    .setView(box)
                    .setCancelable(false)
                    .setPositiveButton(R.string.lock_open, null)
                    .setNegativeButton(R.string.lock_exit, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dlg, int which) {
                            activity.finishAffinity();
                        }
                    })
                    .create();
            d.setOnShowListener(new DialogInterface.OnShowListener() {
                @Override
                public void onShow(DialogInterface dlg) {
                    FontHelper.apply(d.getWindow().getDecorView());
                    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            String entered = TextUtil.normalizeDigits(pinInput.getText().toString().trim());
                            if (entered.equals(TextUtil.normalizeDigits(expected))) {
                                unlock();
                            } else {
                                pinInput.setText("");
                                Toast.makeText(activity, R.string.lock_wrong, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                    if (fpAvailable) {
                        startFingerprint(activity, fm);
                    }
                }
            });
            d.setOnDismissListener(new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface dlg) {
                    if (dialog == d) {
                        dialog = null;
                    }
                    try {
                        if (cancelSignal != null) {
                            cancelSignal.cancel();
                            cancelSignal = null;
                        }
                    } catch (Exception ignored) {
                    }
                }
            });
            dialog = d;
            d.show();
        } catch (Exception ignored) {
        }
    }

    private static FingerprintManager getFingerprintManager(Context context) {
        if (Build.VERSION.SDK_INT < 23) {
            return null;
        }
        try {
            if (!Ui.has(context, android.Manifest.permission.USE_FINGERPRINT)) {
                return null;
            }
            return (FingerprintManager) context.getSystemService(Context.FINGERPRINT_SERVICE);
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static void startFingerprint(final Activity activity, FingerprintManager fm) {
        if (fm == null || Build.VERSION.SDK_INT < 23) {
            return;
        }
        try {
            if (cancelSignal != null) {
                cancelSignal.cancel();
            }
            cancelSignal = new CancellationSignal();
            fm.authenticate(null, cancelSignal, 0, new FingerprintManager.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(FingerprintManager.AuthenticationResult result) {
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            unlock();
                        }
                    });
                }

                @Override
                public void onAuthenticationError(int errorCode, CharSequence errString) {
                }

                @Override
                public void onAuthenticationFailed() {
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (Exception ignored) {
        }
    }

    private static void unlock() {
        unlocked = true;
        try {
            if (cancelSignal != null) {
                cancelSignal.cancel();
                cancelSignal = null;
            }
        } catch (Exception ignored) {
        }
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Exception ignored) {
        }
        dialog = null;
    }
}
