package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** All configuration in one scrollable screen: provider, models, voice, permissions, bubble. */
public class SettingsActivity extends Activity {

    private interface BackupPasswordCallback {
        void onPasswordReady(String password);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private static final String[] PRESET_IDS = {
            AppPrefs.PRESET_AVALAI, AppPrefs.PRESET_GAPGPT, AppPrefs.PRESET_OPENROUTER,
            AppPrefs.PRESET_OPENAI, AppPrefs.PRESET_OPENCODE, AppPrefs.PRESET_OPENCODE_GO,
            AppPrefs.PRESET_CUSTOM
    };

    private AppPrefs prefs;
    private String selectedPreset = AppPrefs.PRESET_AVALAI;
    private boolean uiBroken = false;

    private EditText baseUrl;
    private EditText apiKey;
    private EditText chatModel;
    private EditText sttModel;
    private EditText sttHints;
    private EditText ttsModel;
    private EditText ttsVoice;
    private EditText ttsLang;
    private CheckBox showKey;
    private Switch ttsEnabled;
    private Switch continuousMode;
    private Switch autoStop;
    private Switch confirmCalls;
    private Switch confirmSms;
    private Switch webSearch;
    private Switch bubbleEnabled;
    private Switch autonomyMode;
    private Switch backgroundAssistant;
    private Switch drivingMode;
    private Switch guestMode;
    private Switch translationMode;
    private Switch privateMode;
    private Switch proactiveAlerts;
    private Switch autoReplyDriving;
    private Switch bigFont;
    private Switch lightTheme;
    private Switch wakeLowPower;
    private EditText tokenBudget;
    private EditText voicePin;
    private EditText appLockPin;
    private EditText haUrl;
    private EditText haToken;
    private TextView wakeStats;
    private Switch autoBackupEnabled;
    private TextView autoBackupTime;
    private TextView backupStatus;
    private int autoBackupHour = 3;
    private int autoBackupMinute = 0;
    private TextView backupBtn;
    private TextView restoreBtn;
    private TextView saveBackupBtn;
    private TextView backupPasswordBtn;
    private TextView backupPasswordStatus;
    private String pendingBackupPassword = "";
    private static final int REQ_RESTORE = 7301;
    private static final int REQ_SCREEN_CAPTURE = 7302;
    private static final int REQ_SAVE_BACKUP = 7303;
    private TextView[] styleViews;
    private String selectedStyle = "casual";
    private static final String[] STYLE_VALUES = {"casual", "formal", "short"};
    private TextView clearMemoryBtn;
    private TextView profilesStatus;
    private TextView addFamilyVoiceBtn;
    private TextView addChildVoiceBtn;
    private TextView clearProfilesBtn;
    private TextView exportChatBtn;
    private TextView usageStatus;
    private TextView resetUsageBtn;

    // Wake word card
    private EditText wakeWord;
    private Switch wakeEnabled;
    private Switch wakeOwnerOnly;
    private Switch wakeCue;
    private Switch wakeAutoStart;
    private SeekBar wakeSensitivity;
    private SeekBar speakerThreshold;
    private TextView wakeModelStatus;
    private TextView wakeSensitivityValue;
    private TextView speakerThresholdValue;
    private TextView batteryOptStatus;
    private TextView batteryOptBtn;

    // Morning briefing / notifications / memory
    private Switch morningEnabled;
    private TextView morningTime;
    private EditText morningCity;
    private TextView notifStatus;
    private TextView openNotifAccessBtn;
    private TextView memoryStatus;
    private int morningHour = 8;
    private int morningMinute = 0;
    private static final int REQ_WAKE_MIC = 7104;
    private static final int REQ_VOICE_SETUP = 7201;

    private TextView testBtn;
    private TextView testResult;
    private TextView permStatus;
    private TextView grantPermsBtn;
    private TextView openWizardBtn;
    private TextView openAppSettingsBtn;
    private TextView accessStatus;
    private TextView openAccessibilityBtn;
    private TextView openDefaultAssistantBtn;
    private TextView overlayGrantBtn;
    private TextView screenCaptureStatus;
    private TextView screenCaptureBtn;
    private TextView deviceAdminStatus;
    private TextView deviceAdminBtn;
    private TextView writeSettingsStatus;
    private TextView writeSettingsBtn;
    private TextView dndAccessStatus;
    private TextView dndAccessBtn;
    private TextView saveBtn;
    private TextView saveTopBtn;
    private ScrollView settingsScroll;
    private TextView[] settingsNavViews;

    private TextView[] presetViews;
    private TextView[] reasoningViews;
    private String selectedReasoning = "medium";
    private static final String[] REASONING_VALUES = {"low", "medium", "high"};

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Ui.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Step 1: inflate the screen. If this fails, show the original stack trace and stop
        // (so onResume doesn't overwrite it with a secondary NullPointerException).
        try {
            Ui.setupWindow(this);
            setContentView(R.layout.activity_settings);
        } catch (Throwable t) {
            uiBroken = true;
            CrashReport.showErrorScreen(this, t, "SettingsActivity.onCreate (inflate)");
            return;
        }
        // Step 2: fonts are optional eye-candy; FontHelper already swallows all errors.
        FontHelper.apply(findViewById(R.id.rootView));
        Ui.applyTheme(findViewById(R.id.rootView));

        // Step 3: bind views and load settings.
        try {
            prefs = AppPrefs.get(this);
            bindViews();
            bindSettingsNavigation();
            initPresets();
            initReasoningChips();
            initStyleChips();
            loadValues();
            bindListeners();
            refreshStatusViews();
        } catch (Throwable t) {
            uiBroken = true;
            CrashReport.showErrorScreen(this, t, "SettingsActivity.onCreate (init)");
        }
    }

    private void bindSettingsNavigation() {
        settingsScroll = (ScrollView) findViewById(R.id.settingsScroll);
        final int[] navIds = {
                R.id.settingsNavApi,
                R.id.settingsNavVoice,
                R.id.settingsNavWake,
                R.id.settingsNavMorning,
                R.id.settingsNavMemory,
                R.id.settingsNavModes,
                R.id.settingsNavAccess,
                R.id.settingsNavAbout
        };
        final int[] sectionIds = {
                R.id.settingsCardApi,
                R.id.settingsCardVoice,
                R.id.settingsCardWake,
                R.id.settingsCardMorning,
                R.id.settingsCardMemory,
                R.id.settingsCardModes,
                R.id.settingsCardAccess,
                R.id.settingsCardAbout
        };
        settingsNavViews = new TextView[navIds.length];
        for (int i = 0; i < navIds.length; i++) {
            settingsNavViews[i] = (TextView) findViewById(navIds[i]);
            final int index = i;
            final int sectionId = sectionIds[i];
            if (settingsNavViews[i] != null) {
                settingsNavViews[i].setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        setSettingsNavigationSelection(index);
                        scrollToSettingsSection(sectionId);
                    }
                });
            }
        }
        setSettingsNavigationSelection(0);
    }

    private void setSettingsNavigationSelection(int selectedIndex) {
        if (settingsNavViews == null) {
            return;
        }
        for (int i = 0; i < settingsNavViews.length; i++) {
            TextView chip = settingsNavViews[i];
            if (chip == null) {
                continue;
            }
            boolean selected = i == selectedIndex;
            chip.setBackgroundResource(selected
                    ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            chip.setTextColor(getResources().getColor(
                    selected ? R.color.hamyar_white : R.color.hamyar_muted));
        }
    }

    private void scrollToSettingsSection(final int sectionId) {
        if (settingsScroll == null) {
            return;
        }
        final View target = findViewById(sectionId);
        if (target == null) {
            return;
        }
        settingsScroll.post(new Runnable() {
            @Override
            public void run() {
                int y = 0;
                View current = target;
                while (current != null && current != settingsScroll) {
                    y += current.getTop();
                    if (!(current.getParent() instanceof View)) {
                        break;
                    }
                    current = (View) current.getParent();
                }
                settingsScroll.smoothScrollTo(0, Math.max(0, y - Ui.dp(SettingsActivity.this, 8)));
            }
        });
    }

    private void bindViews() {
        baseUrl = (EditText) findViewById(R.id.baseUrl);
        apiKey = (EditText) findViewById(R.id.apiKey);
        chatModel = (EditText) findViewById(R.id.chatModel);
        sttModel = (EditText) findViewById(R.id.sttModel);
        sttHints = (EditText) findViewById(R.id.sttHints);
        ttsModel = (EditText) findViewById(R.id.ttsModel);
        ttsVoice = (EditText) findViewById(R.id.ttsVoice);
        ttsLang = (EditText) findViewById(R.id.ttsLang);
        showKey = (CheckBox) findViewById(R.id.showKey);
        ttsEnabled = (Switch) findViewById(R.id.ttsEnabled);
        continuousMode = (Switch) findViewById(R.id.continuousMode);
        autoStop = (Switch) findViewById(R.id.autoStop);
        confirmCalls = (Switch) findViewById(R.id.confirmCalls);
        confirmSms = (Switch) findViewById(R.id.confirmSms);
        webSearch = (Switch) findViewById(R.id.webSearch);
        bubbleEnabled = (Switch) findViewById(R.id.bubbleEnabled);
        autonomyMode = (Switch) findViewById(R.id.autonomyMode);
        backgroundAssistant = (Switch) findViewById(R.id.backgroundAssistant);
        drivingMode = (Switch) findViewById(R.id.drivingMode);
        guestMode = (Switch) findViewById(R.id.guestMode);
        translationMode = (Switch) findViewById(R.id.translationMode);
        privateMode = (Switch) findViewById(R.id.privateMode);
        proactiveAlerts = (Switch) findViewById(R.id.proactiveAlerts);
        autoReplyDriving = (Switch) findViewById(R.id.autoReplyDriving);
        bigFont = (Switch) findViewById(R.id.bigFont);
        lightTheme = (Switch) findViewById(R.id.lightTheme);
        wakeLowPower = (Switch) findViewById(R.id.wakeLowPower);
        wakeStats = (TextView) findViewById(R.id.wakeStats);
        tokenBudget = (EditText) findViewById(R.id.tokenBudget);
        voicePin = (EditText) findViewById(R.id.voicePin);
        appLockPin = (EditText) findViewById(R.id.appLockPin);
        haUrl = (EditText) findViewById(R.id.haUrl);
        haToken = (EditText) findViewById(R.id.haToken);
        backupBtn = (TextView) findViewById(R.id.backupBtn);
        restoreBtn = (TextView) findViewById(R.id.restoreBtn);
        saveBackupBtn = (TextView) findViewById(R.id.saveBackupBtn);
        backupPasswordBtn = (TextView) findViewById(R.id.backupPasswordBtn);
        backupPasswordStatus = (TextView) findViewById(R.id.backupPasswordStatus);
        autoBackupEnabled = (Switch) findViewById(R.id.autoBackupEnabled);
        autoBackupTime = (TextView) findViewById(R.id.autoBackupTime);
        backupStatus = (TextView) findViewById(R.id.backupStatus);
        clearMemoryBtn = (TextView) findViewById(R.id.clearMemoryBtn);
        profilesStatus = (TextView) findViewById(R.id.profilesStatus);
        addFamilyVoiceBtn = (TextView) findViewById(R.id.addFamilyVoiceBtn);
        addChildVoiceBtn = (TextView) findViewById(R.id.addChildVoiceBtn);
        clearProfilesBtn = (TextView) findViewById(R.id.clearProfilesBtn);
        exportChatBtn = (TextView) findViewById(R.id.exportChatBtn);
        usageStatus = (TextView) findViewById(R.id.usageStatus);
        resetUsageBtn = (TextView) findViewById(R.id.resetUsageBtn);

        wakeWord = (EditText) findViewById(R.id.wakeWord);
        wakeEnabled = (Switch) findViewById(R.id.wakeEnabled);
        wakeOwnerOnly = (Switch) findViewById(R.id.wakeOwnerOnly);
        wakeCue = (Switch) findViewById(R.id.wakeCue);
        wakeAutoStart = (Switch) findViewById(R.id.wakeAutoStart);
        wakeSensitivity = (SeekBar) findViewById(R.id.wakeSensitivity);
        speakerThreshold = (SeekBar) findViewById(R.id.speakerThreshold);
        wakeModelStatus = (TextView) findViewById(R.id.wakeModelStatus);
        wakeSensitivityValue = (TextView) findViewById(R.id.wakeSensitivityValue);
        speakerThresholdValue = (TextView) findViewById(R.id.speakerThresholdValue);
        batteryOptStatus = (TextView) findViewById(R.id.batteryOptStatus);
        batteryOptBtn = (TextView) findViewById(R.id.batteryOptBtn);

        morningEnabled = (Switch) findViewById(R.id.morningEnabled);
        morningTime = (TextView) findViewById(R.id.morningTime);
        morningCity = (EditText) findViewById(R.id.morningCity);
        notifStatus = (TextView) findViewById(R.id.notifStatus);
        openNotifAccessBtn = (TextView) findViewById(R.id.openNotifAccessBtn);
        memoryStatus = (TextView) findViewById(R.id.memoryStatus);

        testBtn = (TextView) findViewById(R.id.testBtn);
        testResult = (TextView) findViewById(R.id.testResult);
        permStatus = (TextView) findViewById(R.id.permStatus);
        grantPermsBtn = (TextView) findViewById(R.id.grantPermsBtn);
        openWizardBtn = (TextView) findViewById(R.id.openWizardBtn);
        openAppSettingsBtn = (TextView) findViewById(R.id.openAppSettingsBtn);
        accessStatus = (TextView) findViewById(R.id.accessStatus);
        openAccessibilityBtn = (TextView) findViewById(R.id.openAccessibilityBtn);
        openDefaultAssistantBtn = (TextView) findViewById(R.id.openDefaultAssistantBtn);
        overlayGrantBtn = (TextView) findViewById(R.id.overlayGrantBtn);
        screenCaptureStatus = (TextView) findViewById(R.id.screenCaptureStatus);
        screenCaptureBtn = (TextView) findViewById(R.id.screenCaptureBtn);
        deviceAdminStatus = (TextView) findViewById(R.id.deviceAdminStatus);
        deviceAdminBtn = (TextView) findViewById(R.id.deviceAdminBtn);
        writeSettingsStatus = (TextView) findViewById(R.id.writeSettingsStatus);
        writeSettingsBtn = (TextView) findViewById(R.id.writeSettingsBtn);
        dndAccessStatus = (TextView) findViewById(R.id.dndAccessStatus);
        dndAccessBtn = (TextView) findViewById(R.id.dndAccessBtn);
        saveBtn = (TextView) findViewById(R.id.saveBtn);
        saveTopBtn = (TextView) findViewById(R.id.saveTopBtn);
    }

    private void initPresets() {
        int[] ids = {R.id.presetAvalai, R.id.presetGapgpt, R.id.presetOpenrouter,
                R.id.presetOpenai, R.id.presetOpencode, R.id.presetOpencodeGo, R.id.presetCustom};
        presetViews = new TextView[ids.length];
        for (int i = 0; i < ids.length; i++) {
            presetViews[i] = (TextView) findViewById(ids[i]);
            final String presetId = PRESET_IDS[i];
            presetViews[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectPreset(presetId);
                }
            });
        }
        selectedPreset = AppPrefs.presetForBaseUrl(prefs.getBaseUrl());
        updatePresetChips();
    }

    private void selectPreset(String presetId) {
        selectedPreset = presetId;
        updatePresetChips();
        if (AppPrefs.PRESET_AVALAI.equals(presetId)) {
            baseUrl.setText(AppPrefs.BASE_AVALAI);
            chatModel.setText(AppPrefs.DEFAULT_CHAT_MODEL);
            sttModel.setText(AppPrefs.DEFAULT_STT_MODEL);
            ttsModel.setText(AppPrefs.DEFAULT_TTS_MODEL);
            ttsVoice.setText(AppPrefs.DEFAULT_TTS_VOICE);
            ttsLang.setText(AppPrefs.DEFAULT_TTS_LANG);
        } else if (AppPrefs.isOpenCodePreset(presetId)) {
            baseUrl.setText(AppPrefs.baseUrlForPreset(presetId));
            chatModel.setText(AppPrefs.OPENCODE_CHAT_MODEL);
            sttModel.setText(AppPrefs.OPENCODE_STT_MODEL);
            ttsModel.setText(AppPrefs.OPENCODE_TTS_MODEL);
            ttsVoice.setText(AppPrefs.DEFAULT_TTS_VOICE);
            ttsLang.setText(AppPrefs.DEFAULT_TTS_LANG);
        } else if (AppPrefs.PRESET_CUSTOM.equals(presetId)) {
            baseUrl.requestFocus();
            baseUrl.setSelection(baseUrl.getText().length());
        } else {
            String url = AppPrefs.baseUrlForPreset(presetId);
            if (!url.isEmpty()) {
                baseUrl.setText(url);
            }
        }
    }

    private void updatePresetChips() {
        for (int i = 0; i < PRESET_IDS.length; i++) {
            boolean selected = PRESET_IDS[i].equals(selectedPreset);
            presetViews[i].setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            presetViews[i].setTextColor(selected ? 0xFFFFFFFF : 0xFFDCE4FF);
        }
    }

    private void initReasoningChips() {
        int[] ids = {R.id.brainFast, R.id.brainBalanced, R.id.brainDeep};
        reasoningViews = new TextView[ids.length];
        for (int i = 0; i < ids.length; i++) {
            reasoningViews[i] = (TextView) findViewById(ids[i]);
            final String value = REASONING_VALUES[i];
            reasoningViews[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedReasoning = value;
                    updateReasoningChips();
                }
            });
        }
        selectedReasoning = prefs.getReasoningEffort();
        updateReasoningChips();
    }

    private void updateReasoningChips() {
        if (reasoningViews == null) {
            return;
        }
        for (int i = 0; i < REASONING_VALUES.length; i++) {
            boolean selected = REASONING_VALUES[i].equals(selectedReasoning);
            reasoningViews[i].setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            reasoningViews[i].setTextColor(selected ? 0xFFFFFFFF : 0xFFDCE4FF);
        }
    }

    private void initStyleChips() {
        int[] ids = {R.id.styleCasual, R.id.styleFormal, R.id.styleShort};
        styleViews = new TextView[ids.length];
        for (int i = 0; i < ids.length; i++) {
            styleViews[i] = (TextView) findViewById(ids[i]);
            final String value = STYLE_VALUES[i];
            styleViews[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedStyle = value;
                    updateStyleChips();
                }
            });
        }
        selectedStyle = prefs.getResponseStyle();
        updateStyleChips();
    }

    private void updateStyleChips() {
        if (styleViews == null) {
            return;
        }
        for (int i = 0; i < STYLE_VALUES.length; i++) {
            boolean selected = STYLE_VALUES[i].equals(selectedStyle);
            styleViews[i].setBackgroundResource(selected ? R.drawable.bg_chip_selected : R.drawable.bg_chip);
            styleViews[i].setTextColor(selected ? 0xFFFFFFFF : 0xFFDCE4FF);
        }
    }

    private void loadValues() {
        baseUrl.setText(prefs.getBaseUrl());
        apiKey.setText(prefs.getApiKey());
        chatModel.setText(prefs.getChatModel());
        sttModel.setText(prefs.getSttModel());
        sttHints.setText(prefs.getSttHints());
        ttsModel.setText(prefs.getTtsModel());
        ttsVoice.setText(prefs.getTtsVoice());
        ttsLang.setText(prefs.getTtsLang());
        ttsEnabled.setChecked(prefs.isTtsEnabled());
        continuousMode.setChecked(prefs.isContinuous());
        autoStop.setChecked(prefs.isAutoStop());
        confirmCalls.setChecked(prefs.isConfirmCalls());
        confirmSms.setChecked(prefs.isConfirmSms());
        webSearch.setChecked(prefs.isWebSearchEnabled());
        bubbleEnabled.setChecked(prefs.isBubbleEnabled());
        autonomyMode.setChecked(prefs.isAutonomyMode());
        backgroundAssistant.setChecked(prefs.isBackgroundAssistantEnabled());
        drivingMode.setChecked(prefs.isDrivingMode());
        guestMode.setChecked(prefs.isGuestMode());
        translationMode.setChecked(prefs.isTranslationMode());
        privateMode.setChecked(prefs.isPrivateMode());
        proactiveAlerts.setChecked(prefs.isProactiveAlerts());
        autoReplyDriving.setChecked(prefs.isAutoReplyDriving());
        bigFont.setChecked(prefs.isBigFont());
        lightTheme.setChecked(prefs.isLightTheme());
        wakeLowPower.setChecked(prefs.isWakeLowPower());
        tokenBudget.setText(prefs.getTokenBudget() > 0
                ? String.valueOf(prefs.getTokenBudget()) : "");
        voicePin.setText(prefs.getVoicePin());
        appLockPin.setText(prefs.getAppLockPin());
        haUrl.setText(prefs.getHomeAssistantUrl());
        haToken.setText(prefs.getHomeAssistantToken());
        boolean hasBackupPassword = prefs.getBackupPassword().length() >= 12;
        autoBackupEnabled.setChecked(prefs.isAutoBackupEnabled() && hasBackupPassword);
        autoBackupEnabled.setEnabled(hasBackupPassword);
        updateBackupPasswordStatus();
        autoBackupHour = prefs.getAutoBackupHour();
        autoBackupMinute = prefs.getAutoBackupMinute();
        updateAutoBackupTimeLabel();
        selectedStyle = prefs.getResponseStyle();
        updateStyleChips();
        showKey.setChecked(false);

        wakeWord.setText(prefs.getWakeWord());
        wakeEnabled.setChecked(prefs.isWakeEnabled());
        wakeOwnerOnly.setChecked(prefs.isWakeOwnerOnly());
        wakeCue.setChecked(prefs.isWakeCueEnabled());
        wakeAutoStart.setChecked(prefs.isWakeAutoStart());
        wakeSensitivity.setProgress(prefs.getWakeSensitivity() - 1);
        speakerThreshold.setProgress(prefs.getSpeakerThreshold() - 20);
        updateWakeSliders();
        selectedReasoning = prefs.getReasoningEffort();
        updateReasoningChips();

        morningEnabled.setChecked(prefs.isMorningEnabled());
        morningHour = prefs.getMorningHour();
        morningMinute = prefs.getMorningMinute();
        morningCity.setText(prefs.getMorningCity());
        updateMorningTimeLabel();
    }

    private void updateMorningTimeLabel() {
        String hhmm = TextUtil.toPersianDigits(TextUtil.pad2(morningHour) + ":" + TextUtil.pad2(morningMinute));
        morningTime.setText(getString(R.string.morning_time_value, hhmm));
    }

    private void updateAutoBackupTimeLabel() {
        if (autoBackupTime == null) {
            return;
        }
        String hhmm = TextUtil.toPersianDigits(TextUtil.pad2(autoBackupHour) + ":" + TextUtil.pad2(autoBackupMinute));
        autoBackupTime.setText(getString(R.string.auto_backup_time_value, hhmm));
    }

    private void updateWakeSliders() {
        int sens = wakeSensitivity.getProgress() + 1;
        int thr = speakerThreshold.getProgress() + 20;
        wakeSensitivityValue.setText(getString(R.string.wake_sensitivity_value,
                TextUtil.toPersianDigits(String.valueOf(sens))));
        speakerThresholdValue.setText(getString(R.string.wake_speaker_threshold_value,
                TextUtil.toPersianDigits(String.valueOf(thr))));
        boolean owner = wakeOwnerOnly.isChecked();
        speakerThreshold.setEnabled(owner);
        speakerThreshold.setAlpha(owner ? 1f : 0.4f);
        speakerThresholdValue.setAlpha(owner ? 1f : 0.4f);
    }

    private void bindListeners() {
        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveAll();
            }
        });
        saveTopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveAll();
            }
        });
        showKey.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (showKey.isChecked()) {
                    apiKey.setTransformationMethod(null);
                } else {
                    apiKey.setTransformationMethod(PasswordTransformationMethod.getInstance());
                }
                apiKey.setSelection(apiKey.getText().length());
            }
        });
        testBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runConnectionTest();
            }
        });
        grantPermsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean launched = Ui.requestMissingPermissions(SettingsActivity.this, Ui.REQ_SETTINGS_PERMISSIONS);
                if (!launched) {
                    toast(getString(R.string.toast_permissions_granted));
                }
            }
        });
        openAppSettingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.openAppDetails(SettingsActivity.this);
            }
        });
        openWizardBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SettingsActivity.this, PermissionWizardActivity.class));
            }
        });
        screenCaptureBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ScreenCaptureService.isActive()) {
                    ScreenCaptureService.stop(SettingsActivity.this);
                    refreshStatusViews();
                } else {
                    try {
                        android.media.projection.MediaProjectionManager mpm =
                                (android.media.projection.MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                        if (mpm != null) {
                            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_SCREEN_CAPTURE);
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        });
        openAccessibilityBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.openAccessibilitySettings(SettingsActivity.this);
            }
        });
        openDefaultAssistantBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.openDefaultAssistantSettings(SettingsActivity.this);
            }
        });
        overlayGrantBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.openOverlaySettings(SettingsActivity.this);
            }
        });
        deviceAdminBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean launched = SystemControls.requestDeviceAdmin(SettingsActivity.this);
                if (!launched && !SystemControls.isDeviceAdminActive(SettingsActivity.this)) {
                    Ui.openAppDetails(SettingsActivity.this);
                }
            }
        });
        writeSettingsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemControls.openWriteSettingsSettings(SettingsActivity.this);
            }
        });
        dndAccessBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SystemControls.openDndAccessSettings(SettingsActivity.this);
            }
        });
        clearMemoryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearMemory();
            }
        });
        exportChatBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportChat();
            }
        });
        resetUsageBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.resetUsage();
                refreshStatusViews();
                toast(getString(R.string.toast_saved));
            }
        });
        backupBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportBackup();
            }
        });
        restoreBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRestorePicker();
            }
        });
        backupPasswordBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBackupPasswordDialog(null);
            }
        });
        saveBackupBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestBackupPassword(new BackupPasswordCallback() {
                    @Override
                    public void onPasswordReady(String password) {
                        pendingBackupPassword = password;
                        try {
                            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("application/json");
                            i.putExtra(Intent.EXTRA_TITLE, "hamyar-backup.hbk");
                            startActivityForResult(i, REQ_SAVE_BACKUP);
                        } catch (Exception e) {
                            pendingBackupPassword = "";
                            toast(getString(R.string.settings_restore_failed));
                        }
                    }
                });
            }
        });
        autoBackupTime.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TimePickerDialog d = new TimePickerDialog(SettingsActivity.this,
                        new TimePickerDialog.OnTimeSetListener() {
                            @Override
                            public void onTimeSet(TimePicker view, int hourOfDay, int minute) {
                                autoBackupHour = hourOfDay;
                                autoBackupMinute = minute;
                                updateAutoBackupTimeLabel();
                            }
                        }, autoBackupHour, autoBackupMinute, true);
                d.show();
            }
        });
        addFamilyVoiceBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                promptProfileName("family");
            }
        });
        addChildVoiceBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                promptProfileName("child");
            }
        });
        clearProfilesBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                VoiceProfileStore.clear(SettingsActivity.this);
                prefs.bumpWakeModelVersion();
                toast(getString(R.string.voice_profile_cleared));
                refreshStatusViews();
            }
        });

        // ---- Wake word card listeners ----
        findViewById(R.id.openVoiceSetupBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivityForResult(new Intent(SettingsActivity.this, VoiceSetupActivity.class), REQ_VOICE_SETUP);
            }
        });
        wakeOwnerOnly.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                updateWakeSliders();
            }
        });
        wakeSensitivity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateWakeSliders();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        speakerThreshold.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateWakeSliders();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        wakeEnabled.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    String typed = wakeWord.getText().toString().trim();
                    if (typed.isEmpty()) {
                        typed = AppPrefs.DEFAULT_WAKE_WORD;
                    }
                    if (!hasModelForWord(typed)) {
                        toast(getString(R.string.wake_need_enroll_first));
                    }
                }
            }
        });
        batteryOptBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    Ui.openAppDetails(SettingsActivity.this);
                }
            }
        });
        morningTime.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TimePickerDialog d = new TimePickerDialog(SettingsActivity.this,
                        new TimePickerDialog.OnTimeSetListener() {
                            @Override
                            public void onTimeSet(TimePicker view, int hourOfDay, int minute) {
                                morningHour = hourOfDay;
                                morningMinute = minute;
                                updateMorningTimeLabel();
                            }
                        }, morningHour, morningMinute, true);
                d.show();
            }
        });
        openNotifAccessBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Ui.openNotificationAccessSettings(SettingsActivity.this);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (uiBroken) {
            return;
        }
        AppLockHelper.ensureUnlocked(this);
        try {
            refreshStatusViews();
        } catch (Throwable t) {
            uiBroken = true;
            CrashReport.showErrorScreen(this, t, "SettingsActivity.onResume");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (uiBroken || prefs == null) {
            return;
        }
        if (requestCode == REQ_VOICE_SETUP) {
            wakeEnabled.setChecked(prefs.isWakeEnabled());
            refreshStatusViews();
        } else if (requestCode == REQ_RESTORE && data != null && data.getData() != null) {
            restoreBackup(data.getData());
        } else if (requestCode == REQ_SCREEN_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                ScreenCaptureService.start(this, resultCode, data);
            }
            refreshStatusViews();
        } else if (requestCode == REQ_SAVE_BACKUP) {
            try {
                if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                    if (pendingBackupPassword.length() < 12) {
                        throw new IllegalStateException("Backup password is not available");
                    }
                    String payload = BackupHelper.exportEncrypted(this, pendingBackupPassword);
                    java.io.OutputStream os = getContentResolver().openOutputStream(data.getData());
                    if (os == null) {
                        throw new IllegalStateException("Could not open backup destination");
                    }
                    try {
                        os.write(payload.getBytes("UTF-8"));
                        os.flush();
                    } finally {
                        os.close();
                    }
                    toast(getString(R.string.settings_backup_done));
                }
            } catch (Exception e) {
                toast(getString(R.string.settings_restore_failed));
            } finally {
                pendingBackupPassword = "";
            }
        }
    }

    private void exportBackup() {
        requestBackupPassword(new BackupPasswordCallback() {
            @Override
            public void onPasswordReady(String password) {
                try {
                    String payload = BackupHelper.exportEncrypted(SettingsActivity.this, password);
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("application/json");
                    send.putExtra(Intent.EXTRA_SUBJECT, "پشتیبان رمزگذاری‌شده‌ی همیار");
                    send.putExtra(Intent.EXTRA_TEXT, payload);
                    startActivity(Intent.createChooser(send, getString(R.string.settings_backup)));
                } catch (Exception e) {
                    toast(getString(R.string.settings_restore_failed));
                }
            }
        });
    }

    private void requestBackupPassword(BackupPasswordCallback callback) {
        String password = prefs == null ? "" : prefs.getBackupPassword();
        if (password.length() >= 12) {
            callback.onPasswordReady(password);
        } else {
            showBackupPasswordDialog(callback);
        }
    }

    private void showBackupPasswordDialog(final BackupPasswordCallback callback) {
        final EditText password = new EditText(this);
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setTransformationMethod(PasswordTransformationMethod.getInstance());
        password.setHint(R.string.settings_backup_password_hint);

        final EditText repeat = new EditText(this);
        repeat.setSingleLine(true);
        repeat.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        repeat.setTransformationMethod(PasswordTransformationMethod.getInstance());
        repeat.setHint(R.string.settings_backup_password_repeat_hint);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * getResources().getDisplayMetrics().density + 0.5f);
        content.setPadding(padding, padding / 2, padding, 0);
        content.addView(password, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        content.addView(repeat, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings_backup_password_title)
                .setMessage(R.string.settings_backup_password_help)
                .setView(content)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String first = password.getText().toString();
                        String second = repeat.getText().toString();
                        if (first.length() < 12 || first.length() > 256) {
                            toast(getString(R.string.settings_backup_password_too_short));
                            return;
                        }
                        if (!first.equals(second)) {
                            toast(getString(R.string.settings_backup_password_mismatch));
                            return;
                        }
                        if (!prefs.setBackupPassword(first)) {
                            toast(getString(R.string.settings_backup_password_save_failed));
                            return;
                        }
                        updateBackupPasswordStatus();
                        autoBackupEnabled.setChecked(prefs.isAutoBackupEnabled());
                        BackupScheduler.reschedule(SettingsActivity.this);
                        dialog.dismiss();
                        toast(getString(R.string.settings_backup_password_saved));
                        if (callback != null) {
                            callback.onPasswordReady(first);
                        }
                    }
                });
            }
        });
        dialog.show();
    }

    private void showRestorePasswordDialog(final String payload) {
        final EditText password = new EditText(this);
        password.setSingleLine(true);
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setTransformationMethod(PasswordTransformationMethod.getInstance());
        password.setHint(R.string.settings_backup_restore_password_hint);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (20 * getResources().getDisplayMetrics().density + 0.5f);
        content.setPadding(padding, padding / 2, padding, 0);
        content.addView(password, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.settings_backup_restore_password_title)
                .setView(content)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String entered = password.getText().toString();
                        if (entered.length() < 12 || entered.length() > 256) {
                            toast(getString(R.string.settings_backup_password_too_short));
                            return;
                        }
                        try {
                            boolean ok = BackupHelper.importBackup(SettingsActivity.this, payload, entered);
                            if (!ok) {
                                toast(getString(R.string.settings_restore_failed));
                                return;
                            }
                            // Keep an already configured local passphrase; only adopt the
                            // imported file's passphrase on a device with no backup password yet.
                            boolean saved = prefs.getBackupPassword().length() >= 12
                                    || prefs.setBackupPassword(entered);
                            BackupScheduler.reschedule(SettingsActivity.this);
                            dialog.dismiss();
                            if (!saved) {
                                toast(getString(R.string.settings_backup_password_save_failed));
                            }
                            onBackupRestoreComplete();
                        } catch (Exception e) {
                            toast(getString(R.string.settings_backup_wrong_password));
                        }
                    }
                });
            }
        });
        dialog.show();
    }

    private void openRestorePicker() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_RESTORE);
        } catch (Exception e) {
            toast(getString(R.string.settings_restore_failed));
        }
    }

    private void restoreBackup(Uri uri) {
        String payload;
        java.io.InputStream in = null;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) {
                throw new IllegalStateException("Could not open backup file");
            }
            byte[] buffer = new byte[8192];
            int read;
            int total = 0;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > BackupHelper.MAX_BACKUP_CHARS) {
                    throw new IllegalArgumentException("Backup file is too large");
                }
                out.write(buffer, 0, read);
            }
            payload = out.toString("UTF-8");
        } catch (Exception e) {
            toast(getString(R.string.settings_restore_failed));
            return;
        } finally {
            try {
                if (in != null) {
                    in.close();
                }
            } catch (Exception ignored) {
            }
            try {
                out.close();
            } catch (Exception ignored) {
            }
        }

        if (BackupHelper.isEncryptedBackup(payload)) {
            showRestorePasswordDialog(payload);
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_backup_legacy_title)
                .setMessage(R.string.settings_backup_legacy_message)
                .setPositiveButton(R.string.settings_backup_legacy_import,
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                try {
                                    if (BackupHelper.importBackup(SettingsActivity.this, payload, "")) {
                                        onBackupRestoreComplete();
                                    } else {
                                        toast(getString(R.string.settings_restore_failed));
                                    }
                                } catch (Exception e) {
                                    toast(getString(R.string.settings_restore_failed));
                                }
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void onBackupRestoreComplete() {
        toast(getString(R.string.settings_restore_done));
        loadValues();
        refreshStatusViews();
    }

    private void updateBackupPasswordStatus() {
        if (prefs == null) {
            return;
        }
        boolean configured = prefs.getBackupPassword().length() >= 12;
        if (backupPasswordStatus != null) {
            backupPasswordStatus.setText(configured
                    ? R.string.settings_backup_password_status_set
                    : R.string.settings_backup_password_status_missing);
            backupPasswordStatus.setTextColor(configured ? 0xFF34D399 : 0xFFFBBF24);
        }
        if (autoBackupEnabled != null) {
            autoBackupEnabled.setEnabled(configured);
            if (!configured) {
                autoBackupEnabled.setChecked(false);
            }
        }
    }

    private void refreshStatusViews() {
        // Family voice profiles
        if (profilesStatus != null) {
            List<VoiceProfileStore.Profile> profiles = VoiceProfileStore.list(this);
            if (profiles.isEmpty()) {
                profilesStatus.setText(R.string.voice_profiles_none);
                profilesStatus.setTextColor(0xFF94A3C4);
                clearProfilesBtn.setVisibility(View.GONE);
            } else {
                StringBuilder sb = new StringBuilder();
                for (VoiceProfileStore.Profile p : profiles) {
                    if (sb.length() > 0) {
                        sb.append("، ");
                    }
                    sb.append(p.name).append(" (")
                            .append("child".equals(p.role) ? "کودک" : "خانواده").append(")");
                }
                profilesStatus.setText(getString(R.string.voice_profiles_status, sb.toString()));
                profilesStatus.setTextColor(0xFF34D399);
                clearProfilesBtn.setVisibility(View.VISIBLE);
            }
        }
        List<String> missing = Ui.missingPermissions(this);
        if (missing.isEmpty()) {
            permStatus.setText(R.string.settings_permissions_all);
            permStatus.setTextColor(0xFF34D399);
            grantPermsBtn.setVisibility(View.GONE);
        } else {
            permStatus.setText(getString(R.string.settings_permissions_missing, Ui.missingLabels(this, missing)));
            permStatus.setTextColor(0xFFFBBF24);
            grantPermsBtn.setVisibility(View.VISIBLE);
        }

        if (Ui.isAccessibilityEnabled(this)) {
            accessStatus.setText(R.string.settings_accessibility_on);
            accessStatus.setTextColor(0xFF34D399);
        } else {
            accessStatus.setText(R.string.settings_accessibility_off);
            accessStatus.setTextColor(0xFF94A3C4);
        }

        overlayGrantBtn.setVisibility(Ui.canDrawOverlays(this) ? View.GONE : View.VISIBLE);

        boolean screenCapture = ScreenCaptureService.isActive();
        screenCaptureStatus.setText(screenCapture
                ? R.string.settings_screen_capture_on : R.string.settings_screen_capture_off);
        screenCaptureStatus.setTextColor(screenCapture ? 0xFF34D399 : 0xFFFBBF24);
        screenCaptureBtn.setText(screenCapture
                ? R.string.settings_screen_capture_disable : R.string.settings_screen_capture_enable);

        // Full system control special accesses
        if (SystemControls.isDeviceAdminActive(this)) {
            deviceAdminStatus.setText(R.string.settings_device_admin_on);
            deviceAdminStatus.setTextColor(0xFF34D399);
            deviceAdminBtn.setVisibility(View.GONE);
        } else {
            deviceAdminStatus.setText(R.string.settings_device_admin_off);
            deviceAdminStatus.setTextColor(0xFFFBBF24);
            deviceAdminBtn.setVisibility(View.VISIBLE);
        }
        if (SystemControls.isWriteSettingsEnabled(this)) {
            writeSettingsStatus.setText(R.string.settings_write_settings_on);
            writeSettingsStatus.setTextColor(0xFF34D399);
            writeSettingsBtn.setVisibility(View.GONE);
        } else {
            writeSettingsStatus.setText(R.string.settings_write_settings_off);
            writeSettingsStatus.setTextColor(0xFFFBBF24);
            writeSettingsBtn.setVisibility(View.VISIBLE);
        }
        if (SystemControls.isDndAccessEnabled(this)) {
            dndAccessStatus.setText(R.string.settings_dnd_access_on);
            dndAccessStatus.setTextColor(0xFF34D399);
            dndAccessBtn.setVisibility(View.GONE);
        } else {
            dndAccessStatus.setText(R.string.settings_dnd_access_off);
            dndAccessStatus.setTextColor(0xFFFBBF24);
            dndAccessBtn.setVisibility(View.VISIBLE);
        }

        if (wakeStats != null) {
            long minutes = prefs.getWakeListenSeconds() / 60L;
            wakeStats.setText(getString(R.string.wake_stats_fmt,
                    TextUtil.toPersianDigits(String.valueOf(minutes)),
                    TextUtil.toPersianDigits(String.valueOf(prefs.getWakeTriggers()))));
        }
        // Wake word model status (custom wake word aware)
        String currentWord = prefs.getWakeWord();
        String modelWord = prefs.getWakeModelWord();
        WakeModel model = WakeModelStore.load(this);
        if (model != null && currentWord.equals(modelWord)) {
            wakeModelStatus.setText(getString(R.string.wake_model_status_ready, currentWord,
                    TextUtil.toPersianDigits(String.valueOf(Math.max(1, model.sampleCount)))));
            wakeModelStatus.setTextColor(0xFF34D399);
        } else if (model != null) {
            wakeModelStatus.setText(getString(R.string.wake_model_status_needs_retrain, modelWord, currentWord));
            wakeModelStatus.setTextColor(0xFFFBBF24);
        } else {
            wakeModelStatus.setText(getString(R.string.wake_model_status_none, currentWord));
            wakeModelStatus.setTextColor(0xFFFBBF24);
        }

        // Notification access status
        if (Ui.isNotificationAccessEnabled(this)) {
            notifStatus.setText(R.string.settings_notifications_on);
            notifStatus.setTextColor(0xFF34D399);
            openNotifAccessBtn.setVisibility(View.GONE);
        } else {
            notifStatus.setText(R.string.settings_notifications_off);
            notifStatus.setTextColor(0xFFFBBF24);
            openNotifAccessBtn.setVisibility(View.VISIBLE);
        }

        // Long-term memory count + a short preview of the newest items
        int memories = countMemories();
        if (memories > 0) {
            String extra = topMemoriesPreview();
            memoryStatus.setText(getString(R.string.settings_memory_value,
                    TextUtil.toPersianDigits(String.valueOf(memories))) + (extra.isEmpty() ? "" : "\n" + extra));
            memoryStatus.setTextColor(0xFF34D399);
        } else {
            memoryStatus.setText(R.string.settings_memory_empty);
            memoryStatus.setTextColor(0xFF94A3C4);
        }
        clearMemoryBtn.setVisibility(memories > 0 ? View.VISIBLE : View.GONE);

        if (usageStatus != null) {
            long tokens = prefs.getUsageChars() / 4;
            String usage = getString(R.string.settings_usage_fmt,
                    TextUtil.toPersianDigits(String.valueOf(prefs.getUsageRequests())),
                    TextUtil.toPersianDigits(String.valueOf(tokens)));
            long avg = prefs.getAverageResponseMs();
            if (avg > 0) {
                usage = usage + "\n" + getString(R.string.settings_avg_response_fmt,
                        TextUtil.toPersianDigits(String.valueOf(avg)));
            }
            usageStatus.setText(usage);
        }
        updateBackupPasswordStatus();
        if (backupStatus != null) {
            long last = prefs.getLastBackupAt();
            if (last > 0) {
                backupStatus.setText(getString(R.string.auto_backup_status_fmt,
                        TextUtil.jalaliDateFa(last) + " " + TextUtil.timeFa(last),
                        prefs.getLastBackupPath()));
                backupStatus.setTextColor(0xFF34D399);
            } else {
                backupStatus.setText(R.string.auto_backup_status_none);
                backupStatus.setTextColor(0xFF94A3C4);
            }
        }

        // Battery optimization exemption status
        boolean ignoring = false;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) {
        }
        if (ignoring) {
            batteryOptStatus.setText(R.string.wake_battery_status_ok);
            batteryOptStatus.setTextColor(0xFF34D399);
            batteryOptBtn.setVisibility(View.GONE);
        } else {
            batteryOptStatus.setText(R.string.wake_battery_status_need);
            batteryOptStatus.setTextColor(0xFFFBBF24);
            batteryOptBtn.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshStatusViews();
        if (requestCode == REQ_WAKE_MIC) {
            if (Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
                prefs.setWakeEnabled(true);
                WakeWordService.start(this);
                toast(getString(R.string.toast_saved));
                setResult(RESULT_OK);
                finish();
            } else {
                prefs.setWakeEnabled(false);
                wakeEnabled.setChecked(false);
                toast(getString(R.string.toast_no_mic_permission));
            }
            return;
        }
        if (requestCode == Ui.REQ_SETTINGS_PERMISSIONS) {
            if (Ui.missingPermissions(this).isEmpty()) {
                toast(getString(R.string.toast_permissions_granted));
            } else {
                toast(getString(R.string.toast_permissions_denied));
            }
        }
    }

    private void runConnectionTest() {
        final String url = baseUrl.getText().toString().trim();
        final String key = apiKey.getText().toString().trim();
        if (url.isEmpty()) {
            toast(getString(R.string.toast_need_base_url));
            return;
        }
        if (key.isEmpty()) {
            toast(getString(R.string.toast_need_api_key));
            return;
        }
        testBtn.setEnabled(false);
        testBtn.setText(R.string.settings_testing);
        testResult.setVisibility(View.GONE);
        io.execute(new Runnable() {
            @Override
            public void run() {
                final String result = AiClient.testConnection(url, key);
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        testBtn.setEnabled(true);
                        testBtn.setText(R.string.settings_test);
                        testResult.setVisibility(View.VISIBLE);
                        testResult.setText(result);
                        testResult.setTextColor(result.startsWith("✅") ? 0xFF34D399 : 0xFFFF9AA2);
                    }
                });
            }
        });
    }

    private static String textOrDefault(EditText field, String def) {
        String s = field.getText().toString().trim();
        return s.isEmpty() ? def : s;
    }

    private boolean hasModelForWord(String word) {
        return WakeModelStore.exists(this) && WakeModelStore.load(this) != null
                && word != null && word.equals(prefs.getWakeModelWord());
    }

    private int countMemories() {
        ChatStore cs = null;
        try {
            cs = new ChatStore(this);
            return cs.countMemories();
        } catch (Exception e) {
            return 0;
        } finally {
            if (cs != null) {
                try {
                    cs.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private String topMemoriesPreview() {
        ChatStore cs = null;
        try {
            cs = new ChatStore(this);
            List<ChatStore.Memory> list = cs.listMemories(3);
            StringBuilder sb = new StringBuilder();
            for (ChatStore.Memory m : list) {
                if (sb.length() > 0) {
                    sb.append("\n");
                }
                sb.append("• ").append(TextUtil.truncate(m.content, 70));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        } finally {
            if (cs != null) {
                try {
                    cs.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void promptProfileName(final String role) {
        final EditText input = new EditText(this);
        input.setHint(R.string.voice_profile_name_hint);
        input.setSingleLine(true);
        input.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.voice_profile_name_title)
                .setView(input)
                .setPositiveButton(R.string.voice_profile_name_ok,
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface dialog, int which) {
                                String name = input.getText().toString().trim();
                                if (name.isEmpty()) {
                                    name = "child".equals(role) ? "کودک" : "عضو خانواده";
                                }
                                Intent i = new Intent(SettingsActivity.this, VoiceSetupActivity.class);
                                i.putExtra(VoiceSetupActivity.EXTRA_PROFILE_NAME, name);
                                i.putExtra(VoiceSetupActivity.EXTRA_PROFILE_ROLE, role);
                                startActivityForResult(i, REQ_VOICE_SETUP);
                            }
                        })
                .setNegativeButton(R.string.voice_profile_name_cancel, null)
                .show();
    }

    private void confirmClearMemory() {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.settings_clear_memory)
                .setMessage(R.string.settings_clear_memory_confirm)
                .setPositiveButton(R.string.settings_clear_memory_yes, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        ChatStore cs = null;
                        try {
                            cs = new ChatStore(SettingsActivity.this);
                            cs.clearMemories();
                            toast(getString(R.string.settings_clear_memory_done));
                        } catch (Exception ignored) {
                        } finally {
                            if (cs != null) {
                                try {
                                    cs.close();
                                } catch (Exception ignored) {
                                }
                            }
                        }
                        refreshStatusViews();
                    }
                })
                .setNegativeButton(R.string.settings_clear_memory_no, null)
                .show();
    }

    private void exportChat() {
        ChatStore cs = null;
        try {
            cs = new ChatStore(this);
            List<Message> all = cs.all();
            if (all.isEmpty()) {
                toast(getString(R.string.settings_export_empty));
                return;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("گفتگوهای همیار\n\n");
            for (Message m : all) {
                String who;
                if (Message.ROLE_USER.equals(m.role)) {
                    who = "شما";
                } else if (Message.ROLE_ASSISTANT.equals(m.role)) {
                    who = "همیار";
                } else {
                    who = "رویداد";
                }
                sb.append(who).append(" (").append(TextUtil.jalaliDateFa(m.createdAt))
                        .append(" ").append(TextUtil.timeFa(m.createdAt)).append("):\n")
                        .append(m.content == null ? "" : m.content).append("\n\n");
            }
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "گفتگوهای همیار");
            send.putExtra(Intent.EXTRA_TEXT, sb.toString());
            startActivity(Intent.createChooser(send, getString(R.string.settings_export_chat)));
        } catch (Exception e) {
            toast(getString(R.string.settings_export_empty));
        } finally {
            if (cs != null) {
                try {
                    cs.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void saveAll() {
        String url = baseUrl.getText().toString().trim();
        String key = apiKey.getText().toString().trim();
        if (url.isEmpty()) {
            toast(getString(R.string.toast_need_base_url));
            baseUrl.requestFocus();
            return;
        }
        if (key.isEmpty()) {
            toast(getString(R.string.toast_need_api_key));
            apiKey.requestFocus();
            return;
        }
        url = AiClient.normalizeBaseUrl(url);
        baseUrl.setText(url);

        if (!prefs.setApiKey(key)) {
            toast("رمزگذاری امن کلید API ممکن نشد. تنظیمات Keystore گوشی را بررسی کن و دوباره تلاش کن.");
            return;
        }
        if (!prefs.setHomeAssistantToken(haToken.getText().toString().trim())) {
            toast("رمزگذاری امن توکن Home Assistant ممکن نشد. تنظیمات Keystore گوشی را بررسی کن.");
            return;
        }
        if (!prefs.setVoicePin(TextUtil.normalizeDigits(voicePin.getText().toString().trim()))) {
            toast("ذخیره‌ی امن رمز صوتی ممکن نشد. تنظیمات Keystore گوشی را بررسی کن.");
            return;
        }
        if (!prefs.setAppLockPin(TextUtil.normalizeDigits(appLockPin.getText().toString().trim()))) {
            toast("ذخیره‌ی امن رمز قفل برنامه ممکن نشد. تنظیمات Keystore گوشی را بررسی کن.");
            return;
        }
        String preset = AppPrefs.presetForBaseUrl(url);
        String chatDefault = AppPrefs.isOpenCodePreset(preset)
                ? AppPrefs.OPENCODE_CHAT_MODEL : AppPrefs.DEFAULT_CHAT_MODEL;
        String sttDefault = AppPrefs.isOpenCodePreset(preset)
                ? AppPrefs.OPENCODE_STT_MODEL : AppPrefs.DEFAULT_STT_MODEL;
        prefs.setBaseUrl(url);
        prefs.setChatModel(textOrDefault(chatModel, chatDefault));
        prefs.setSttModel(textOrDefault(sttModel, sttDefault));
        prefs.setSttHints(sttHints.getText().toString());
        prefs.setTtsModel(textOrDefault(ttsModel, AppPrefs.DEFAULT_TTS_MODEL));
        prefs.setTtsVoice(textOrDefault(ttsVoice, AppPrefs.DEFAULT_TTS_VOICE));
        prefs.setTtsLang(textOrDefault(ttsLang, AppPrefs.DEFAULT_TTS_LANG));
        prefs.setTtsEnabled(ttsEnabled.isChecked());
        prefs.setContinuous(continuousMode.isChecked());
        prefs.setAutoStop(autoStop.isChecked());
        prefs.setConfirmCalls(confirmCalls.isChecked());
        prefs.setConfirmSms(confirmSms.isChecked());
        prefs.setWebSearchEnabled(webSearch.isChecked());
        prefs.setReasoningEffort(selectedReasoning);
        prefs.setAutonomyMode(autonomyMode.isChecked());
        prefs.setBackgroundAssistantEnabled(backgroundAssistant.isChecked());
        prefs.setResponseStyle(selectedStyle);
        prefs.setDrivingMode(drivingMode.isChecked());
        prefs.setGuestMode(guestMode.isChecked());
        prefs.setTranslationMode(translationMode.isChecked());
        prefs.setPrivateMode(privateMode.isChecked());
        prefs.setProactiveAlerts(proactiveAlerts.isChecked());
        prefs.setAutoReplyDriving(autoReplyDriving.isChecked());
        prefs.setBigFont(bigFont.isChecked());
        prefs.setLightTheme(lightTheme.isChecked());
        prefs.setWakeLowPower(wakeLowPower.isChecked());
        try {
            String tb = tokenBudget.getText().toString().trim();
            prefs.setTokenBudget(tb.isEmpty() ? 0 : Integer.parseInt(TextUtil.normalizeDigits(tb)));
        } catch (Exception ignored) {
            prefs.setTokenBudget(0);
        }
        prefs.setHomeAssistantUrl(haUrl.getText().toString().trim());

        boolean autoBackupReady = prefs.getBackupPassword().length() >= 12;
        prefs.setAutoBackupEnabled(autoBackupEnabled.isChecked() && autoBackupReady);
        prefs.setAutoBackupHour(autoBackupHour);
        prefs.setAutoBackupMinute(autoBackupMinute);
        BackupScheduler.reschedule(this);
        prefs.setMorningEnabled(morningEnabled.isChecked());
        prefs.setMorningHour(morningHour);
        prefs.setMorningMinute(morningMinute);
        prefs.setMorningCity(textOrDefault(morningCity, "تهران"));
        MorningRoutine.reschedule(this);
        prefs.setSetupSeen(true);

        // Wake word settings
        String newWakeWord = wakeWord.getText().toString().trim();
        if (newWakeWord.isEmpty()) {
            newWakeWord = AppPrefs.DEFAULT_WAKE_WORD;
        }
        if (newWakeWord.length() > 30) {
            newWakeWord = newWakeWord.substring(0, 30).trim();
        }
        prefs.setWakeWord(newWakeWord);
        wakeWord.setText(newWakeWord);
        prefs.setWakeOwnerOnly(wakeOwnerOnly.isChecked());
        prefs.setWakeSensitivity(wakeSensitivity.getProgress() + 1);
        prefs.setSpeakerThreshold(speakerThreshold.getProgress() + 20);
        prefs.setWakeCueEnabled(wakeCue.isChecked());
        prefs.setWakeAutoStart(wakeAutoStart.isChecked());
        boolean wakeWanted = wakeEnabled.isChecked();
        boolean hasModel = WakeModelStore.exists(this) && WakeModelStore.load(this) != null;
        boolean modelMatchesWord = hasModel && newWakeWord.equals(prefs.getWakeModelWord());

        boolean bubble = bubbleEnabled.isChecked();
        prefs.setBubbleEnabled(bubble);
        if (bubble) {
            if (!Ui.canDrawOverlays(this)) {
                toast(getString(R.string.toast_overlay_needed));
                Ui.openOverlaySettings(this);
            } else if (!FloatingBubbleService.isRunning()) {
                FloatingBubbleService.start(this);
            }
        } else {
            FloatingBubbleService.stop(this);
        }

        // Apply wake word state
        if (hasModel && !modelMatchesWord) {
            // The wake word changed: the old voice model is for the old word, so re-enrollment is required.
            prefs.setWakeEnabled(false);
            WakeWordService.stop(this);
            wakeEnabled.setChecked(false);
            toast(getString(R.string.wake_retrain_toast, newWakeWord));
            startActivity(new Intent(SettingsActivity.this, VoiceSetupActivity.class));
            setResult(RESULT_OK);
            finish();
            return;
        }
        if (!wakeWanted) {
            prefs.setWakeEnabled(false);
            WakeWordService.stop(this);
        } else if (!hasModel) {
            prefs.setWakeEnabled(false);
            wakeEnabled.setChecked(false);
            toast(getString(R.string.wake_need_enroll_first));
            startActivity(new Intent(SettingsActivity.this, VoiceSetupActivity.class));
            setResult(RESULT_OK);
            finish();
            return;
        } else if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            prefs.setWakeEnabled(true);
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_WAKE_MIC);
            return;
        } else {
            prefs.setWakeEnabled(true);
            WakeWordService.start(this);
        }

        toast(getString(R.string.toast_saved));
        setResult(RESULT_OK);
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    private void toast(String text) {
        try {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }
}
