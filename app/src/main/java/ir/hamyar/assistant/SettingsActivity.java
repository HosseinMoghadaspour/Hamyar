package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** All configuration in one scrollable screen: provider, models, voice, permissions, bubble. */
public class SettingsActivity extends Activity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private static final String[] PRESET_IDS = {
            AppPrefs.PRESET_AVALAI, AppPrefs.PRESET_GAPGPT, AppPrefs.PRESET_OPENROUTER,
            AppPrefs.PRESET_OPENAI, AppPrefs.PRESET_CUSTOM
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
    private TextView openAppSettingsBtn;
    private TextView accessStatus;
    private TextView openAccessibilityBtn;
    private TextView openDefaultAssistantBtn;
    private TextView overlayGrantBtn;
    private TextView saveBtn;
    private TextView saveTopBtn;

    private TextView[] presetViews;
    private TextView[] reasoningViews;
    private String selectedReasoning = "medium";
    private static final String[] REASONING_VALUES = {"low", "medium", "high"};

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

        // Step 3: bind views and load settings.
        try {
            prefs = AppPrefs.get(this);
            bindViews();
            initPresets();
            initReasoningChips();
            loadValues();
            bindListeners();
            refreshStatusViews();
        } catch (Throwable t) {
            uiBroken = true;
            CrashReport.showErrorScreen(this, t, "SettingsActivity.onCreate (init)");
        }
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
        openAppSettingsBtn = (TextView) findViewById(R.id.openAppSettingsBtn);
        accessStatus = (TextView) findViewById(R.id.accessStatus);
        openAccessibilityBtn = (TextView) findViewById(R.id.openAccessibilityBtn);
        openDefaultAssistantBtn = (TextView) findViewById(R.id.openDefaultAssistantBtn);
        overlayGrantBtn = (TextView) findViewById(R.id.overlayGrantBtn);
        saveBtn = (TextView) findViewById(R.id.saveBtn);
        saveTopBtn = (TextView) findViewById(R.id.saveTopBtn);
    }

    private void initPresets() {
        int[] ids = {R.id.presetAvalai, R.id.presetGapgpt, R.id.presetOpenrouter,
                R.id.presetOpenai, R.id.presetCustom};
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
            // Returning from enrollment: reflect the real wake state and fresh model status.
            wakeEnabled.setChecked(prefs.isWakeEnabled());
            refreshStatusViews();
        }
    }

    private void refreshStatusViews() {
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

        // Long-term memory count
        int memories = countMemories();
        if (memories > 0) {
            memoryStatus.setText(getString(R.string.settings_memory_value,
                    TextUtil.toPersianDigits(String.valueOf(memories))));
            memoryStatus.setTextColor(0xFF34D399);
        } else {
            memoryStatus.setText(R.string.settings_memory_empty);
            memoryStatus.setTextColor(0xFF94A3C4);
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

        prefs.setBaseUrl(url);
        prefs.setApiKey(key);
        prefs.setChatModel(textOrDefault(chatModel, AppPrefs.DEFAULT_CHAT_MODEL));
        prefs.setSttModel(textOrDefault(sttModel, AppPrefs.DEFAULT_STT_MODEL));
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
