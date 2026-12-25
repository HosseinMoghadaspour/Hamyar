package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Step-by-step permission setup wizard: shows every required/special access with one-tap open buttons. */
public class PermissionWizardActivity extends Activity {

    private LinearLayout container;
    private int reqRuntime = 7401;
    private static final int REQ_ASSISTANT_ROLE = 7402;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Ui.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.setupWindow(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundResource(R.drawable.bg_app);
        scroll.setFillViewport(true);
        container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = Ui.dp(this, 16);
        container.setPadding(pad, pad, pad, pad);
        scroll.addView(container);
        setContentView(scroll);
        Ui.applyTheme(scroll);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppLockHelper.ensureUnlocked(this);
        buildUi();
    }

    private void buildUi() {
        if (container == null) {
            return;
        }
        container.removeAllViews();

        TextView title = new TextView(this);
        title.setText(R.string.wizard_title);
        title.setTextColor(0xFFF4F6FF);
        title.setTextSize(20);
        title.setGravity(Gravity.START);
        container.addView(title);

        TextView help = new TextView(this);
        help.setText(R.string.wizard_help);
        help.setTextColor(0xFF94A3C4);
        help.setTextSize(13);
        help.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 14));
        container.addView(help);

        // 1) Runtime permissions. SMS and call-log requests stay gated until
        // Android has actually assigned the Assistant role to this app.
        List<String> missing = Ui.missingPermissions(this);
        boolean restrictedBlocked = Ui.hasMissingAssistantRestrictedPermissions(this);
        String runtimeDetails = missing.isEmpty() ? ""
                : getString(R.string.wizard_runtime_missing, Ui.missingLabels(this, missing));
        if (restrictedBlocked) {
            if (!runtimeDetails.isEmpty()) {
                runtimeDetails += "\n";
            }
            runtimeDetails += getString(R.string.wizard_runtime_assistant_required);
        }
        addRow(getString(R.string.wizard_runtime), missing.isEmpty() && !restrictedBlocked,
                getString(R.string.wizard_runtime_on), runtimeDetails,
                getString(R.string.wizard_open_runtime), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!Ui.missingPermissions(PermissionWizardActivity.this).isEmpty()) {
                            Ui.requestMissingPermissions(PermissionWizardActivity.this, reqRuntime);
                        } else if (Ui.hasMissingAssistantRestrictedPermissions(PermissionWizardActivity.this)) {
                            Ui.requestDefaultAssistant(PermissionWizardActivity.this, REQ_ASSISTANT_ROLE);
                        }
                    }
                });

        // 2) Overlay
        addRow(getString(R.string.wizard_overlay), Ui.canDrawOverlays(this),
                getString(R.string.wizard_overlay_on), getString(R.string.wizard_overlay_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Ui.openOverlaySettings(PermissionWizardActivity.this);
                    }
                });

        // 3) Notification access
        addRow(getString(R.string.wizard_notif), Ui.isNotificationAccessEnabled(this),
                getString(R.string.wizard_notif_on), getString(R.string.wizard_notif_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Ui.openNotificationAccessSettings(PermissionWizardActivity.this);
                    }
                });

        // 4) Accessibility
        addRow(getString(R.string.wizard_a11y), Ui.isAccessibilityEnabled(this),
                getString(R.string.wizard_a11y_on), getString(R.string.wizard_a11y_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Ui.openAccessibilitySettings(PermissionWizardActivity.this);
                    }
                });

        // 5) Device admin (screen off)
        addRow(getString(R.string.wizard_admin), SystemControls.isDeviceAdminActive(this),
                getString(R.string.wizard_admin_on), getString(R.string.wizard_admin_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SystemControls.requestDeviceAdmin(PermissionWizardActivity.this);
                    }
                });

        // 6) Write settings
        addRow(getString(R.string.wizard_write), SystemControls.isWriteSettingsEnabled(this),
                getString(R.string.wizard_write_on), getString(R.string.wizard_write_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SystemControls.openWriteSettingsSettings(PermissionWizardActivity.this);
                    }
                });

        // 7) DND access
        addRow(getString(R.string.wizard_dnd), SystemControls.isDndAccessEnabled(this),
                getString(R.string.wizard_dnd_on), getString(R.string.wizard_dnd_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        SystemControls.openDndAccessSettings(PermissionWizardActivity.this);
                    }
                });

        // 8) Battery optimization
        boolean ignoring = false;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) {
        }
        addRow(getString(R.string.wizard_battery), ignoring,
                getString(R.string.wizard_battery_on), getString(R.string.wizard_battery_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:" + getPackageName()));
                            startActivity(i);
                        } catch (Exception e) {
                            Ui.openAppDetails(PermissionWizardActivity.this);
                        }
                    }
                });

        // 9) Default assistant
        addRow(getString(R.string.wizard_assistant), Ui.isDefaultAssistant(this),
                getString(R.string.wizard_assistant_on), getString(R.string.wizard_assistant_off),
                getString(R.string.wizard_open), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Ui.requestDefaultAssistant(PermissionWizardActivity.this, REQ_ASSISTANT_ROLE);
                    }
                });

        TextView close = new TextView(this);
        close.setText(R.string.cd_back);
        close.setTextColor(0xFFFFFFFF);
        close.setBackgroundResource(R.drawable.bg_button_primary);
        close.setGravity(Gravity.CENTER);
        close.setPadding(0, Ui.dp(this, 13), 0, Ui.dp(this, 13));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 12);
        container.addView(close, lp);
    }

    private void addRow(String title, boolean granted, String onText, String offText,
                        String buttonText, View.OnClickListener onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_card_inner);
        int p = Ui.dp(this, 14);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = Ui.dp(this, 12);
        container.addView(card, cardLp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(0xFFF4F6FF);
        t.setTextSize(15);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(t);

        TextView status = new TextView(this);
        status.setText(granted ? "✅ " + onText : offText);
        status.setTextColor(granted ? 0xFF34D399 : 0xFFFBBF24);
        status.setTextSize(13);
        status.setPadding(0, Ui.dp(this, 6), 0, 0);
        card.addView(status);

        if (!granted && onClick != null) {
            Button b = new Button(this);
            b.setText(buttonText);
            b.setAllCaps(false);
            b.setTextColor(Color.WHITE);
            b.setBackgroundResource(R.drawable.bg_button_ghost);
            b.setOnClickListener(onClick);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Ui.dp(this, 10);
            card.addView(b, blp);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ASSISTANT_ROLE) {
            buildUi();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        buildUi();
    }
}
