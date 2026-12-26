package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main chat screen + voice pipeline + tool-calling loop.
 *
 * State machine (all mutated on the main thread):
 * IDLE -> LISTENING -> TRANSCRIBING -> THINKING -> SPEAKING -> IDLE
 * Text input jumps straight to THINKING.
 */
public class MainActivity extends Activity implements ToolExecutor.Listener {

    /** Fired by WakeWordService (and the floating bubble) to open over the lock screen and listen. */
    public static final String ACTION_WAKE = "ir.hamyar.assistant.action.WAKE_WORD";

    private static final int STATE_IDLE = 0;
    private static final int STATE_LISTENING = 1;
    private static final int STATE_TRANSCRIBING = 2;
    private static final int STATE_THINKING = 3;
    private static final int STATE_SPEAKING = 4;

    private static final int MAX_TOOL_ROUNDS = 30;
    private static final int HISTORY_LIMIT = 30;
    private static final int HISTORY_CONTENT_LIMIT = 6000;
    private static final int NOTES_IN_PROMPT = 8;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private AppPrefs prefs;
    private ChatStore store;
    private ChatAdapter adapter;
    private TtsSpeaker tts;
    private ToolExecutor toolExecutor;
    private JSONArray toolsCache;

    private ListView chatList;
    private View emptyState;
    private TextView statusText;
    private TextView banner;
    private TextView hintText;
    private TextView input;
    private ImageButton micBtn;
    private ImageButton sendBtn;
    private WaveformView waveform;

    private AudioRecorder recorder;
    private OfflineSpeechHelper offlineSpeech;
    private boolean offlineVoiceMode = false;
    private Runnable pendingRecorderStart;
    private int state = STATE_IDLE;
    private volatile int sessionGen = 0;
    private boolean resumed = false;
    private boolean destroyed = false;
    private boolean assistPending = false;
    private String overlayUser = "";
    private String overlayAnswer = "";
    private String overlayEvent = "";
    private boolean appliedLightTheme = false;
    private long turnStartedAt = 0L;

    private Message streamingMsg;
    private boolean streamNotifyScheduled = false;

    private final Runnable streamNotifyRunnable = new Runnable() {
        @Override
        public void run() {
            streamNotifyScheduled = false;
            if (streamingMsg != null && adapter != null) {
                adapter.notifyDataSetChanged();
                scrollToBottom(false);
            }
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Ui.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String startAction = getIntent() == null ? null : getIntent().getAction();
        if (ACTION_WAKE.equals(startAction)) {
            showOverLockScreen();
        }
        Ui.setupWindow(this);
        setContentView(R.layout.activity_main);
        FontHelper.apply(findViewById(R.id.root));

        prefs = AppPrefs.get(this);
        Ui.applyTheme(findViewById(R.id.root));
        appliedLightTheme = prefs.isLightTheme();
        store = new ChatStore(this);
        store.ensureActiveChat();
        adapter = new ChatAdapter(this);
        tts = new TtsSpeaker(this);
        toolExecutor = new ToolExecutor(this, prefs, this);
        toolsCache = ToolSchemas.build();

        chatList = (ListView) findViewById(R.id.chatList);
        emptyState = findViewById(R.id.emptyState);
        statusText = (TextView) findViewById(R.id.statusText);
        banner = (TextView) findViewById(R.id.banner);
        hintText = (TextView) findViewById(R.id.hintText);
        input = (EditText) findViewById(R.id.input);
        micBtn = (ImageButton) findViewById(R.id.micBtn);
        sendBtn = (ImageButton) findViewById(R.id.sendBtn);
        waveform = (WaveformView) findViewById(R.id.waveform);

        chatList.setAdapter(adapter);

        bindListeners();
        loadHistory();
        applyStateUi();

        if (Intent.ACTION_ASSIST.equals(startAction) || ACTION_WAKE.equals(startAction)) {
            assistPending = true;
        }
        if (!prefs.isSetupSeen() && prefs.getApiKey().isEmpty()) {
            showWelcomeDialog();
        }
        CrashReport.showLastCrashDialog(this);
    }

    /** Allows the activity to appear over the keyguard (lock screen) and turn the screen on. */
    @SuppressWarnings("deprecation")
    private void showOverLockScreen() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            }
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | android.view.WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        } catch (Exception ignored) {
        }
    }

    /** When opened from the floating bubble or the system assistant gesture, start listening right away. */
    private void maybeStartFromAssist() {
        if (!assistPending || destroyed || !resumed) {
            return;
        }
        if (state == STATE_LISTENING || state == STATE_THINKING || state == STATE_TRANSCRIBING) {
            assistPending = false;
            return;
        }
        assistPending = false;
        if (prefs.getApiKey().isEmpty() || !Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            refreshBanner();
            return;
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (destroyed || !resumed) {
                    return;
                }
                if (state == STATE_SPEAKING) {
                    tts.stop();
                }
                if (state == STATE_IDLE || state == STATE_SPEAKING) {
                    beginListeningSession();
                }
            }
        }, 350);
    }

    private void bindListeners() {
        micBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onMicClick();
            }
        });
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendFromInput();
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    sendFromInput();
                    return true;
                }
                return false;
            }
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                sendBtn.setAlpha(s != null && s.toString().trim().length() > 0 ? 1f : 0.45f);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        sendBtn.setAlpha(0.45f);

        findViewById(R.id.settingsBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        findViewById(R.id.chatsBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showChatManagerDialog();
            }
        });
        findViewById(R.id.newChatBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                createNewChat();
            }
        });
        findViewById(R.id.newChatBtn).setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                confirmNewChat();
                return true;
            }
        });

        int[] chips = {R.id.chip1, R.id.chip2, R.id.chip3, R.id.chip4};
        for (int id : chips) {
            final TextView chip = (TextView) findViewById(id);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sendSuggestion(chip.getText().toString());
                }
            });
        }
    }

    private void loadHistory() {
        List<Message> history = store.recent(160);
        adapter.setItems(history);
        updateEmptyState();
        scrollToBottom(false);
    }

    private void showWelcomeDialog() {
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.welcome_title)
                .setMessage(R.string.welcome_message)
                .setPositiveButton(R.string.welcome_settings, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        prefs.setSetupSeen(true);
                        startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                    }
                })
                .setNegativeButton(R.string.welcome_later, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        prefs.setSetupSeen(true);
                    }
                })
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                FontHelper.apply(dialog.getWindow().getDecorView());
            }
        });
        dialog.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface d) {
                prefs.setSetupSeen(true);
            }
        });
        try {
            dialog.show();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (Intent.ACTION_ASSIST.equals(action) || ACTION_WAKE.equals(action)) {
            if (ACTION_WAKE.equals(action)) {
                showOverLockScreen();
            }
            assistPending = true;
            maybeStartFromAssist();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        try {
            if (prefs != null && prefs.isLightTheme() != appliedLightTheme) {
                recreate();
                return;
            }
        } catch (Exception ignored) {
        }
        AppLockHelper.ensureUnlocked(this);
        AssistantOverlayService.setUiVisible(this, true, false);
        refreshBanner();
        try {
            RoutineService.startIfNeeded(this);
            HamyarWidgetProvider.refreshAll(this);
            ShortcutHelper.refresh(this);
        } catch (Exception ignored) {
        }
        if (prefs.isBubbleEnabled() && Ui.canDrawOverlays(this) && !FloatingBubbleService.isRunning()) {
            FloatingBubbleService.start(this);
        }
        // Pick up conversations that were saved by the wake-word dialog while we were away.
        if (state == STATE_IDLE && !destroyed) {
            loadHistory();
        }
        // Re-sync UI and mic ownership with the wake-word service.
        applyStateUi();
        maybeStartFromAssist();
        syncOverlay();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        AssistantOverlayService.setUiVisible(this, false, false);
        if (!prefs.isBackgroundAssistantEnabled()) {
            if (pendingRecorderStart != null) {
                main.removeCallbacks(pendingRecorderStart);
                pendingRecorderStart = null;
            }
            if (state == STATE_LISTENING || state == STATE_TRANSCRIBING || state == STATE_SPEAKING) {
                sessionGen++;
                if (recorder != null) {
                    recorder.cancel();
                    recorder = null;
                }
                cancelOfflineSpeech();
                if (state == STATE_SPEAKING) {
                    tts.stop();
                }
                state = STATE_IDLE;
                applyStateUi();
            }
            // Let the wake-word listener use the microphone again while we are in the background.
            WakeWordService.setUiActive(false);
        } else {
            WakeWordService.setUiActive(state != STATE_IDLE);
        }
        syncOverlay();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        resumed = false;
        sessionGen++;
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
        cancelOfflineSpeech();
        if (tts != null) {
            tts.shutdown();
        }
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (toolExecutor != null) {
            toolExecutor.close();
        }
        if (store != null) {
            store.close();
        }
        AssistantOverlayService.update(this, BorderGlowView.MODE_IDLE, "", "", "", "", "", false);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshBanner();
        if (requestCode == Ui.REQ_PERMISSIONS) {
            if (Ui.missingPermissions(this).isEmpty()) {
                toast(getString(R.string.toast_permissions_granted));
            } else {
                toast(getString(R.string.toast_permissions_denied));
            }
        }
    }

    // ------------------------------------------------------------------
    // Banner & state UI
    // ------------------------------------------------------------------

    private void refreshBanner() {
        if (prefs.getApiKey().isEmpty()) {
            banner.setText(R.string.banner_no_key);
            banner.setVisibility(View.VISIBLE);
            banner.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                }
            });
            return;
        }
        final List<String> missing = Ui.missingPermissions(this);
        if (!missing.isEmpty()) {
            banner.setText(getString(R.string.banner_missing_perms, Ui.missingLabels(this, missing)));
            banner.setVisibility(View.VISIBLE);
            banner.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Ui.requestMissingPermissions(MainActivity.this, Ui.REQ_PERMISSIONS);
                }
            });
        } else {
            banner.setVisibility(View.GONE);
            banner.setOnClickListener(null);
        }
    }

    private void applyStateUi() {
        int statusRes;
        int statusColor;
        int hintRes;
        int micBg;
        int micIcon;
        float micAlpha = 1f;

        switch (state) {
            case STATE_LISTENING:
                statusRes = R.string.status_listening;
                statusColor = 0xFF9B8CFF;
                hintRes = R.string.hint_listening;
                micBg = R.drawable.bg_mic_recording;
                micIcon = R.drawable.ic_stop;
                break;
            case STATE_TRANSCRIBING:
                statusRes = R.string.status_transcribing;
                statusColor = 0xFF9B8CFF;
                hintRes = R.string.hint_transcribing;
                micBg = R.drawable.bg_mic_idle;
                micIcon = R.drawable.ic_mic;
                micAlpha = 0.45f;
                break;
            case STATE_THINKING:
                statusRes = R.string.status_thinking;
                statusColor = 0xFF9B8CFF;
                hintRes = R.string.hint_thinking;
                micBg = R.drawable.bg_mic_idle;
                micIcon = R.drawable.ic_mic;
                micAlpha = 0.45f;
                break;
            case STATE_SPEAKING:
                statusRes = R.string.status_speaking;
                statusColor = 0xFF22D3EE;
                hintRes = R.string.hint_speaking;
                micBg = R.drawable.bg_mic_speaking;
                micIcon = R.drawable.ic_mic;
                break;
            default:
                statusRes = R.string.status_idle;
                statusColor = 0xFF94A3C4;
                hintRes = R.string.hint_idle;
                micBg = R.drawable.bg_mic_idle;
                micIcon = R.drawable.ic_mic;
                break;
        }
        statusText.setText(statusRes);
        statusText.setTextColor(statusColor);
        hintText.setText(hintRes);
        micBtn.setBackgroundResource(micBg);
        micBtn.setImageResource(micIcon);
        micBtn.setAlpha(micAlpha);
        if (state == STATE_LISTENING) {
            waveform.setVisibility(View.VISIBLE);
        } else {
            waveform.setVisibility(View.GONE);
            waveform.setLevel(0);
        }
        // The wake-word service releases the mic while we are recording/thinking/speaking,
        // and takes it back when the chat screen is idle and in the background.
        WakeWordService.setUiActive(state != STATE_IDLE);
        syncOverlay();
    }

    private int currentBorderMode() {
        switch (state) {
            case STATE_LISTENING:
                return BorderGlowView.MODE_LISTENING;
            case STATE_TRANSCRIBING:
            case STATE_THINKING:
                return BorderGlowView.MODE_THINKING;
            case STATE_SPEAKING:
                return BorderGlowView.MODE_SPEAKING;
            default:
                return BorderGlowView.MODE_IDLE;
        }
    }

    private void syncOverlay() {
        if (destroyed || statusText == null) {
            return;
        }
        boolean working = state != STATE_IDLE;
        if (working) {
            AssistantOverlayService.start(this);
        }
        String st = statusText.getText() == null ? "" : statusText.getText().toString();
        String hint = hintText == null || hintText.getText() == null ? "" : hintText.getText().toString();
        AssistantOverlayService.update(this, currentBorderMode(), st, overlayUser,
                overlayAnswer, overlayEvent, hint, working);
    }

    private void updateEmptyState() {
        emptyState.setVisibility(adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void scrollToBottom(boolean smooth) {
        final int pos = adapter.getCount() - 1;
        if (pos < 0) {
            return;
        }
        chatList.post(new Runnable() {
            @Override
            public void run() {
                if (pos >= adapter.getCount()) {
                    return;
                }
                if (smooth) {
                    chatList.smoothScrollToPosition(pos);
                } else {
                    chatList.setSelection(pos);
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // Voice input
    // ------------------------------------------------------------------

    private void onMicClick() {
        if (state == STATE_LISTENING) {
            if (recorder != null) {
                recorder.stop();
            } else if (offlineVoiceMode && offlineSpeech != null) {
                offlineSpeech.stop();
            } else {
                // Recorder is still waiting for the wake-word service to release the mic.
                if (pendingRecorderStart != null) {
                    main.removeCallbacks(pendingRecorderStart);
                    pendingRecorderStart = null;
                }
                cancelOfflineSpeech();
                sessionGen++;
                state = STATE_IDLE;
                applyStateUi();
            }
            return;
        }
        if (state == STATE_TRANSCRIBING || state == STATE_THINKING) {
            toast(getString(R.string.toast_wait));
            return;
        }
        if (prefs.getApiKey().isEmpty()) {
            toast(getString(R.string.toast_need_api_key));
            startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            return;
        }
        if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            toast(getString(R.string.toast_no_mic_permission));
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, Ui.REQ_DYNAMIC_PERMISSION);
            }
            return;
        }
        if (state == STATE_SPEAKING) {
            tts.stop();
        }
        input.clearFocus();
        hideKeyboard();
        beginListeningSession();
    }

    private void beginListeningSession() {
        if (destroyed) {
            return;
        }
        if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            state = STATE_IDLE;
            applyStateUi();
            toast(getString(R.string.toast_no_mic_permission));
            return;
        }
        tts.stop();
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
        final int gen = ++sessionGen;
        state = STATE_LISTENING;
        applyStateUi(); // tells WakeWordService to release the microphone
        waveform.setLevel(0);
        if (pendingRecorderStart != null) {
            main.removeCallbacks(pendingRecorderStart);
        }
        pendingRecorderStart = new Runnable() {
            @Override
            public void run() {
                pendingRecorderStart = null;
                if (gen != sessionGen || destroyed || state != STATE_LISTENING) {
                    return;
                }
                if (!OfflineCommands.isOnline(MainActivity.this) || prefs.getApiKey().isEmpty()) {
                    startOfflineVoiceForGen(gen);
                    return;
                }
                startRecorderForGen(gen);
            }
        };
        // Small hand-off delay so the wake service can close its AudioRecord first.
        main.postDelayed(pendingRecorderStart, 90);
    }

    private void startOfflineVoiceForGen(final int gen) {
        if (gen != sessionGen || destroyed || state != STATE_LISTENING) {
            return;
        }
        offlineVoiceMode = true;
        offlineSpeech = new OfflineSpeechHelper(this);
        boolean started = offlineSpeech.start(new OfflineSpeechHelper.Listener() {
            @Override
            public void onPartial(String text) {
            }

            @Override
            public void onResult(final String text) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || gen != sessionGen) {
                            return;
                        }
                        offlineVoiceMode = false;
                        offlineSpeech = null;
                        if (text == null || text.trim().isEmpty()) {
                            state = STATE_IDLE;
                            applyStateUi();
                            addEvent("⚠️ چیزی نشنیدم. دوباره امتحان کن.", "error");
                        } else {
                            startTurn(text.trim(), gen);
                        }
                    }
                });
            }

            @Override
            public void onError(final String message) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || gen != sessionGen) {
                            return;
                        }
                        offlineVoiceMode = false;
                        offlineSpeech = null;
                        if (state == STATE_LISTENING) {
                            state = STATE_IDLE;
                            applyStateUi();
                        }
                        addEvent("⚠️ " + message, "error");
                    }
                });
            }
        });
        if (!started) {
            offlineVoiceMode = false;
            offlineSpeech = null;
            state = STATE_IDLE;
            applyStateUi();
            addEvent("⚠️ تشخیص گفتار آفلاین روی این گوشی در دسترس نیست؛ متن دستور را بنویس یا اینترنت را وصل کن.", "error");
        }
    }

    private void cancelOfflineSpeech() {
        offlineVoiceMode = false;
        if (offlineSpeech != null) {
            offlineSpeech.cancel();
            offlineSpeech = null;
        }
    }

    private void startRecorderForGen(final int gen) {
        if (gen != sessionGen || destroyed || state != STATE_LISTENING) {
            return;
        }
        recorder = new AudioRecorder(this, prefs.isAutoStop(), new AudioRecorder.Listener() {
            @Override
            public void onAmplitude(int level) {
                if (gen == sessionGen && state == STATE_LISTENING) {
                    waveform.setLevel(level);
                }
            }

            @Override
            public void onFinished(File wav, long durationMs) {
                if (gen != sessionGen || destroyed) {
                    //noinspection ResultOfMethodCallIgnored
                    wav.delete();
                    return;
                }
                onRecordingFinished(wav, gen);
            }

            @Override
            public void onError(String message) {
                if (gen != sessionGen || destroyed) {
                    return;
                }
                if (state == STATE_LISTENING) {
                    state = STATE_IDLE;
                    applyStateUi();
                }
                addEvent("⚠️ " + message, "error");
            }
        });
        boolean started = recorder.start();
        if (!started) {
            state = STATE_IDLE;
            applyStateUi();
        }
    }

    private void onRecordingFinished(File wav, final int gen) {
        if (gen != sessionGen || destroyed || state != STATE_LISTENING) {
            //noinspection ResultOfMethodCallIgnored
            wav.delete();
            return;
        }
        recorder = null;
        state = STATE_TRANSCRIBING;
        applyStateUi();
        final String baseUrl = prefs.getBaseUrl();
        final String apiKey = prefs.getApiKey();
        final String sttModel = prefs.getSttModel();
        final String sttHints = prefs.getSttHints();
        io.execute(new Runnable() {
            @Override
            public void run() {
                String transcript = null;
                String error = null;
                try {
                    transcript = AiClient.transcribe(baseUrl, apiKey, sttModel, wav, sttHints);
                } catch (AiClient.ApiException e) {
                    error = e.getMessage();
                } catch (Exception e) {
                    error = "خطا در تبدیل صدا به متن.";
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    wav.delete();
                }
                final String text = transcript;
                final String err = error;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || gen != sessionGen) {
                            return;
                        }
                        if (state != STATE_TRANSCRIBING) {
                            return;
                        }
                        if (err != null) {
                            state = STATE_IDLE;
                            applyStateUi();
                            addEvent("⚠️ " + err, "error");
                            return;
                        }
                        if (text == null || text.trim().isEmpty()) {
                            state = STATE_IDLE;
                            applyStateUi();
                            addEvent("⚠️ چیزی نشنیدم. دوباره امتحان کن.", "error");
                            return;
                        }
                        startTurn(text.trim(), gen);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Text input & turns
    // ------------------------------------------------------------------

    private void sendSuggestion(String text) {
        if (state == STATE_TRANSCRIBING || state == STATE_THINKING) {
            toast(getString(R.string.toast_wait));
            return;
        }
        if (state == STATE_LISTENING) {
            if (recorder != null) {
                recorder.cancel();
                recorder = null;
            }
            cancelOfflineSpeech();
            sessionGen++;
            state = STATE_IDLE;
            applyStateUi();
        } else if (state == STATE_SPEAKING) {
            tts.stop();
            sessionGen++;
            state = STATE_IDLE;
            applyStateUi();
        }
        int gen = ++sessionGen;
        startTurn(text, gen);
    }

    private void sendFromInput() {
        if (state == STATE_TRANSCRIBING || state == STATE_THINKING) {
            toast(getString(R.string.toast_wait));
            return;
        }
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        input.setText("");
        input.clearFocus();
        hideKeyboard();
        if (state == STATE_LISTENING) {
            if (recorder != null) {
                recorder.cancel();
                recorder = null;
            }
            cancelOfflineSpeech();
            sessionGen++;
            state = STATE_IDLE;
            applyStateUi();
        } else if (state == STATE_SPEAKING) {
            tts.stop();
            sessionGen++;
            state = STATE_IDLE;
            applyStateUi();
        }
        int gen = ++sessionGen;
        startTurn(text, gen);
    }

    private void startTurn(final String text, final int gen) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        if (toolExecutor != null) {
            toolExecutor.onUserMessage(text);
        }
        if (ConversationCommands.isCloseCommand(text)) {
            closeChatFromCommand();
            return;
        }
        removeStreamingBubble();
        Message userMsg = Message.user(text);
        store.insert(userMsg);
        adapter.add(userMsg);
        updateEmptyState();
        scrollToBottom(true);
        overlayUser = text;
        overlayAnswer = "";
        overlayEvent = "";
        turnStartedAt = System.currentTimeMillis();
        state = STATE_THINKING;
        applyStateUi();
        AssistantOverlayService.start(this);
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();
        io.execute(new Runnable() {
            @Override
            public void run() {
                runTurn(gen, text);
            }
        });
    }

    private void runTurn(final int gen, final String userText) {
        try {
            if (userText != null && ConversationCommands.isCloseCommand(userText)) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        closeChatFromCommand();
                    }
                });
                return;
            }
            if (userText != null) {
                boolean online = OfflineCommands.isOnline(getApplicationContext());
                boolean hasKey = !prefs.getApiKey().isEmpty();
                if (!online || !hasKey) {
                    final String local = OfflineCommands.tryHandle(getApplicationContext(), toolExecutor, prefs, userText);
                    if (local != null) {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                finishTurnWithText(gen, local);
                            }
                        });
                        return;
                    }
                    if (!online) {
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                finishTurnError(gen, "اینترنت قطع است و این دستور را هم نتوانستم آفلاین انجام دهم. دستورهای ساده مثل ساعت، چراغ‌قوه، باز کردن برنامه، زنگ و تایمر آفلاین کار می‌کنند.");
                            }
                        });
                        return;
                    }
                }
            }
            final int budget = prefs.getTokenBudget();
            if (budget > 0 && (prefs.getUsageChars() / 4) >= budget) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishTurnError(gen, "سقف تقریبی مصرف توکن (" + TextUtil.toPersianDigits(String.valueOf(budget))
                                + ") پر شده است. برای ادامه، آمار مصرف را در تنظیمات صفر کن یا سقف را بیشتر کن. دستورهای آفلاین همچنان کار می‌کنند.");
                    }
                });
                return;
            }
            List<Message> history = store.modelHistory(HISTORY_LIMIT);
            JSONArray messages = new JSONArray();
            // System prompt + long-term memories + recent notes (via SystemPrompt.buildFor).
            messages.put(new JSONObject()
                    .put("role", "system")
                    .put("content", SystemPrompt.buildFor(getApplicationContext(), prefs, store)));
            for (Message m : history) {
                String content = m.content == null ? "" : m.content;
                if (content.length() > HISTORY_CONTENT_LIMIT) {
                    content = TextUtil.truncate(content, HISTORY_CONTENT_LIMIT);
                }
                messages.put(new JSONObject().put("role", m.role).put("content", content));
            }

            for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
                if (destroyed || gen != sessionGen) {
                    return;
                }
                AiClient.ChatResult res = AiClient.streamChat(
                        prefs.getBaseUrl(), prefs.getApiKey(), prefs.getChatModel(),
                        messages, toolsCache, prefs.getReasoningEffort(),
                        prefs.getOpenCodeSessionId(),
                        new AiClient.StreamListener() {
                            @Override
                            public void onDelta(final String piece) {
                                main.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        onStreamDelta(gen, piece);
                                    }
                                });
                            }
                        });
                prefs.addUsage((res.content == null ? 0 : res.content.length()) + 200);

                if (!res.toolCalls.isEmpty()) {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen == sessionGen && !destroyed) {
                                removeStreamingBubble();
                            }
                        }
                    });

                    JSONObject assistantMsg = new JSONObject();
                    assistantMsg.put("role", "assistant");
                    if (res.content == null || res.content.isEmpty()) {
                        assistantMsg.put("content", JSONObject.NULL);
                    } else {
                        assistantMsg.put("content", res.content);
                    }
                    JSONArray tcArr = new JSONArray();
                    for (AiClient.ToolCall tc : res.toolCalls) {
                        JSONObject fn = new JSONObject();
                        fn.put("name", tc.name);
                        fn.put("arguments", tc.arguments == null || tc.arguments.trim().isEmpty() ? "{}" : tc.arguments);
                        tcArr.put(new JSONObject().put("id", tc.id).put("type", "function").put("function", fn));
                    }
                    assistantMsg.put("tool_calls", tcArr);
                    messages.put(assistantMsg);

                    for (AiClient.ToolCall tc : res.toolCalls) {
                        if (destroyed || gen != sessionGen) {
                            return;
                        }
                        String argsStr = tc.arguments == null ? "" : tc.arguments.trim();
                        JSONObject parsedArgs;
                        String result;
                        if (argsStr.isEmpty()) {
                            parsedArgs = new JSONObject();
                            result = toolExecutor.execute(tc.name, parsedArgs);
                        } else {
                            try {
                                parsedArgs = new JSONObject(argsStr);
                                result = toolExecutor.execute(tc.name, parsedArgs);
                            } catch (Exception e) {
                                result = "{\"error\":\"bad_arguments\",\"message\":\"آرگومان‌های ابزار نامعتبر بود.\"}";
                            }
                        }
                        messages.put(new JSONObject()
                                .put("role", "tool")
                                .put("tool_call_id", tc.id)
                                .put("content", result));
                        sleepQuietly(settleDelayMs(tc.name));
                    }
                    continue;
                }

                String finalText = res.content == null ? "" : res.content.trim();
                if (finalText.isEmpty()) {
                    throw new AiClient.ApiException("پاسخ خالی از مدل دریافت شد.");
                }
                final String text = finalText;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishTurnWithText(gen, text);
                    }
                });
                return;
            }
            main.post(new Runnable() {
                @Override
                public void run() {
                    finishTurnError(gen, "برای جلوگیری از حلقه‌ی بی‌پایان متوقف شدم؛ لطفاً بگو کجای کار هستی تا ادامه بدم.");
                }
            });
        } catch (final AiClient.ApiException e) {
            final String local = userText == null ? null
                    : OfflineCommands.tryHandle(getApplicationContext(), toolExecutor, prefs, userText);
            if (local != null) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishTurnWithText(gen, local);
                    }
                });
                return;
            }
            main.post(new Runnable() {
                @Override
                public void run() {
                    finishTurnError(gen, e.getMessage());
                }
            });
        } catch (Throwable t) {
            final String msg = t.getMessage() == null ? t.getClass().getSimpleName() : TextUtil.truncate(t.getMessage(), 150);
            main.post(new Runnable() {
                @Override
                public void run() {
                    finishTurnError(gen, "خطای غیرمنتظره: " + msg);
                }
            });
        }
    }

    private static int settleDelayMs(String toolName) {
        if (toolName == null) {
            return 0;
        }
        if ("click_text".equals(toolName) || "type_text".equals(toolName)
                || "scroll_screen".equals(toolName) || "press_key".equals(toolName)) {
            return 750;
        }
        if ("open_app".equals(toolName) || "open_settings".equals(toolName) || "open_url".equals(toolName)) {
            // Old phones like the J5 Prime can take a couple of seconds to cold-start an app.
            return 1300;
        }
        return 0;
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------
    // Streaming bubbles & end of turn
    // ------------------------------------------------------------------

    private void onStreamDelta(final int gen, final String piece) {
        if (destroyed || gen != sessionGen || state != STATE_THINKING) {
            return;
        }
        if (streamingMsg == null) {
            streamingMsg = Message.streamingAssistant();
            adapter.add(streamingMsg);
            scrollToBottom(true);
        }
        streamingMsg.content = streamingMsg.content + piece;
        overlayAnswer = streamingMsg.content;
        if (!streamNotifyScheduled) {
            streamNotifyScheduled = true;
            main.postDelayed(streamNotifyRunnable, 70);
        }
    }

    private void removeStreamingBubble() {
        main.removeCallbacks(streamNotifyRunnable);
        streamNotifyScheduled = false;
        if (streamingMsg != null) {
            adapter.remove(streamingMsg);
            streamingMsg = null;
        }
    }

    private void finishTurnWithText(final int gen, final String text) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        main.removeCallbacks(streamNotifyRunnable);
        streamNotifyScheduled = false;
        long now = System.currentTimeMillis();
        if (streamingMsg != null) {
            Message finalMsg = streamingMsg;
            finalMsg.content = text;
            finalMsg.streaming = false;
            finalMsg.createdAt = now;
            store.insert(finalMsg);
            streamingMsg = null;
            adapter.notifyDataSetChanged();
        } else {
            Message finalMsg = Message.assistant(-1, text, now);
            store.insert(finalMsg);
            adapter.add(finalMsg);
        }
        updateEmptyState();
        scrollToBottom(true);
        overlayAnswer = text;
        if (turnStartedAt > 0) {
            prefs.addResponseTime(System.currentTimeMillis() - turnStartedAt);
            turnStartedAt = 0L;
        }
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();

        if (prefs.isTtsEnabled()) {
            state = STATE_SPEAKING;
            applyStateUi();
            speakReply(text, gen);
        } else {
            state = STATE_IDLE;
            applyStateUi();
            maybeContinue(gen);
        }
    }

    private void finishTurnError(final int gen, final String message) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        removeStreamingBubble();
        overlayAnswer = "⚠️ " + message;
        AssistantOverlayService.notifyMessage(this);
        state = STATE_IDLE;
        applyStateUi();
        addEvent("⚠️ " + message, "error");
        syncOverlay();
    }

    private void speakReply(final String text, final int gen) {
        if (!prefs.isTtsEnabled()) {
            state = STATE_IDLE;
            applyStateUi();
            maybeContinue(gen);
            return;
        }
        state = STATE_SPEAKING;
        applyStateUi();
        String speakLang = prefs.isTranslationMode()
                ? TtsSpeaker.detectLang(text, prefs.getTtsLang()) : prefs.getTtsLang();
        tts.speak(text, prefs.getBaseUrl(), prefs.getApiKey(), prefs.getTtsModel(),
                prefs.getTtsVoice(), speakLang, new TtsSpeaker.Callback() {
                    @Override
                    public void onDone() {
                        if (destroyed || gen != sessionGen) {
                            return;
                        }
                        if (state == STATE_SPEAKING) {
                            state = STATE_IDLE;
                            applyStateUi();
                        }
                        maybeContinue(gen);
                    }

                    @Override
                    public void onNotice(String message) {
                        if (destroyed) {
                            return;
                        }
                        addEvent(message, "info");
                    }
                });
    }

    private void maybeContinue(final int gen) {
        if (destroyed || !prefs.isContinuous()) {
            return;
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (destroyed || !prefs.isContinuous()) {
                    return;
                }
                if (gen != sessionGen || state != STATE_IDLE) {
                    return;
                }
                beginListeningSession();
            }
        }, 450);
    }

    // ------------------------------------------------------------------
    // Events from tools (called from background thread)
    // ------------------------------------------------------------------

    @Override
    public void onEvent(final String text, final String kind) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed) {
                    return;
                }
                // Ignore late events from a cancelled turn / new chat.
                if (state != STATE_THINKING) {
                    return;
                }
                addEvent(text, kind == null ? "info" : kind);
            }
        });
    }

    private void addEvent(String text, String kind) {
        Message ev = Message.event(text, kind);
        store.insert(ev);
        adapter.add(ev);
        updateEmptyState();
        scrollToBottom(true);
        overlayEvent = text;
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();
    }

    private void confirmNewChat() {
        if (adapter.getCount() == 0) {
            toast(getString(R.string.new_chat_empty));
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.new_chat_title)
                .setMessage(R.string.new_chat_message)
                .setPositiveButton(R.string.new_chat_yes, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        clearChat();
                    }
                })
                .setNegativeButton(R.string.new_chat_no, null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                FontHelper.apply(dialog.getWindow().getDecorView());
            }
        });
        dialog.show();
    }

    private void cancelActiveSession() {
        sessionGen++;
        if (tts != null) {
            tts.stop();
        }
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
        cancelOfflineSpeech();
        main.removeCallbacks(streamNotifyRunnable);
        streamNotifyScheduled = false;
        streamingMsg = null;
        state = STATE_IDLE;
        applyStateUi();
    }

    private void closeChatFromCommand() {
        cancelActiveSession();
        AssistantOverlayService.dismissAllAndStop(this);
        if (prefs != null) {
            // Do not auto-continue after an explicit close command.
            try {
                tts.stop();
            } catch (Exception ignored) {
            }
        }
        finish();
    }

    private void createNewChat() {
        cancelActiveSession();
        long id = store.createChat(getString(R.string.new_chat_title));
        if (id > 0) {
            prefs.setActiveChatId(id);
        }
        loadHistory();
        updateEmptyState();
        toast(getString(R.string.chats_created));
    }

    private void openChat(long id) {
        if (id == prefs.getActiveChatId()) {
            return;
        }
        cancelActiveSession();
        prefs.setActiveChatId(id);
        loadHistory();
        updateEmptyState();
    }

    private void showChatManagerDialog() {
        final List<ChatStore.ChatItem> chats = store.listChats();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = Ui.dp(this, 14);
        box.setPadding(pad, Ui.dp(this, 6), pad, pad);

        final TextView countLabel = new TextView(this);
        countLabel.setTextColor(Ui.themedColor(this, 0xFF94A3C4));
        countLabel.setTextSize(12);
        countLabel.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 8));
        box.addView(countLabel);

        final EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(Ui.themedColor(this, 0xFFF4F6FF));
        search.setHintTextColor(Ui.themedColor(this, 0xFF8491AD));
        search.setHint(R.string.chats_search_hint);
        search.setBackgroundResource(R.drawable.bg_input);
        search.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        box.addView(search, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final LinearLayout rowsBox = new LinearLayout(this);
        rowsBox.setOrientation(LinearLayout.VERTICAL);
        rowsBox.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(rowsBox);
        box.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 420)));

        final java.util.ArrayList<View> chatRows = new java.util.ArrayList<>();
        final TextView emptyResults = new TextView(this);
        emptyResults.setText(R.string.chats_search_empty);
        emptyResults.setTextColor(Ui.themedColor(this, 0xFF94A3C4));
        emptyResults.setTextSize(13);
        emptyResults.setGravity(android.view.Gravity.CENTER);
        emptyResults.setPadding(Ui.dp(this, 16), Ui.dp(this, 28), Ui.dp(this, 16), Ui.dp(this, 28));
        emptyResults.setVisibility(View.GONE);

        long active = prefs.getActiveChatId();
        for (final ChatStore.ChatItem c : chats) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            row.setBackgroundResource(R.drawable.bg_card);
            row.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
            row.setTag(c.title);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowParams.bottomMargin = Ui.dp(this, 8);
            rowsBox.addView(row, rowParams);

            LinearLayout details = new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            details.setPadding(Ui.dp(this, 8), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
            LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            details.setLayoutParams(detailsParams);

            TextView title = new TextView(this);
            title.setText((c.id == active ? "●  " : "") + (c.pinned ? "📌  " : "") + c.title);
            title.setTextColor(Ui.themedColor(this,
                    c.id == active ? 0xFFB7A9FF : 0xFFF4F6FF));
            title.setTextSize(14);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            details.addView(title);

            TextView meta = new TextView(this);
            String messageCount = c.messageCount == 0 ? getString(R.string.chats_empty)
                    : TextUtil.toPersianDigits(String.valueOf(c.messageCount)) + " پیام";
            meta.setText(messageCount + "  ·  " + TextUtil.timeFa(c.updatedAt));
            meta.setTextColor(Ui.themedColor(this, 0xFF94A3C4));
            meta.setTextSize(11);
            meta.setPadding(0, Ui.dp(this, 4), 0, 0);
            details.addView(meta);

            details.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openChat(c.id);
                    if (chatDialog != null) {
                        chatDialog.dismiss();
                    }
                }
            });
            row.addView(details);

            TextView pin = new TextView(this);
            pin.setText(c.pinned ? "📍" : "📌");
            pin.setTextSize(17);
            pin.setGravity(android.view.Gravity.CENTER);
            pin.setContentDescription(c.pinned ? getString(R.string.chats_unpinned)
                    : getString(R.string.chats_pinned));
            pin.setPadding(Ui.dp(this, 7), Ui.dp(this, 9), Ui.dp(this, 7), Ui.dp(this, 9));
            pin.setBackgroundResource(R.drawable.bg_icon_button);
            pin.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    store.setChatPinned(c.id, !c.pinned);
                    toast(getString(c.pinned ? R.string.chats_unpinned : R.string.chats_pinned));
                    refreshChatDialog();
                }
            });
            row.addView(pin);

            TextView rename = new TextView(this);
            rename.setText("✏️");
            rename.setTextSize(16);
            rename.setGravity(android.view.Gravity.CENTER);
            rename.setContentDescription(getString(R.string.chats_rename));
            rename.setPadding(Ui.dp(this, 7), Ui.dp(this, 9), Ui.dp(this, 7), Ui.dp(this, 9));
            rename.setBackgroundResource(R.drawable.bg_icon_button);
            rename.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showRenameChatDialog(c);
                }
            });
            row.addView(rename);

            TextView del = new TextView(this);
            del.setText("🗑️");
            del.setTextSize(16);
            del.setGravity(android.view.Gravity.CENTER);
            del.setContentDescription(getString(R.string.chats_delete_title));
            del.setPadding(Ui.dp(this, 7), Ui.dp(this, 9), Ui.dp(this, 7), Ui.dp(this, 9));
            del.setBackgroundResource(R.drawable.bg_icon_button);
            del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDeleteChat(c);
                }
            });
            row.addView(del);

            chatRows.add(row);
        }
        rowsBox.addView(emptyResults);

        updateChatSearchState(search.getText().toString(), chatRows, emptyResults, countLabel, chats.size());
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateChatSearchState(s == null ? "" : s.toString(),
                        chatRows, emptyResults, countLabel, chats.size());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        chatDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.chats_title)
                .setView(box)
                .setPositiveButton(R.string.chats_new, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        createNewChat();
                    }
                })
                .setNegativeButton(R.string.chats_close, null)
                .show();
        FontHelper.apply(chatDialog.getWindow().getDecorView());
    }

    private void updateChatSearchState(String query, List<View> rows, TextView empty,
                                       TextView countLabel, int totalCount) {
        String normalized = TextUtil.normalizeFa(query == null ? "" : query).toLowerCase();
        int visible = 0;
        for (View row : rows) {
            Object value = row.getTag();
            String title = TextUtil.normalizeFa(value == null ? "" : String.valueOf(value))
                    .toLowerCase();
            boolean matches = normalized.isEmpty() || title.contains(normalized);
            row.setVisibility(matches ? View.VISIBLE : View.GONE);
            if (matches) {
                visible++;
            }
        }
        empty.setVisibility(visible == 0 ? View.VISIBLE : View.GONE);
        countLabel.setText(getString(R.string.chats_search_count,
                TextUtil.toPersianDigits(String.valueOf(visible)),
                TextUtil.toPersianDigits(String.valueOf(totalCount))));
    }

    private AlertDialog chatDialog;

    private void refreshChatDialog() {
        if (chatDialog != null) {
            try {
                chatDialog.dismiss();
            } catch (Exception ignored) {
            }
            chatDialog = null;
        }
        showChatManagerDialog();
    }

    private void showRenameChatDialog(final ChatStore.ChatItem c) {
        final EditText input = new EditText(this);
        input.setText(c.title);
        input.setSingleLine(true);
        input.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        new AlertDialog.Builder(this)
                .setTitle(R.string.chats_rename)
                .setView(input)
                .setPositiveButton(R.string.settings_save, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        store.renameChat(c.id, input.getText().toString().trim());
                        refreshChatDialog();
                    }
                })
                .setNegativeButton(R.string.chats_close, null)
                .show();
    }

    private void confirmDeleteChat(final ChatStore.ChatItem c) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.chats_delete_title)
                .setMessage(getString(R.string.chats_delete_confirm, c.title))
                .setPositiveButton(R.string.chats_delete_yes, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        boolean wasActive = prefs.getActiveChatId() == c.id;
                        store.deleteChat(c.id);
                        if (wasActive) {
                            cancelActiveSession();
                            store.ensureActiveChat();
                            loadHistory();
                            updateEmptyState();
                        }
                        refreshChatDialog();
                    }
                })
                .setNegativeButton(R.string.chats_delete_no, null)
                .show();
    }

    private void clearChat() {
        cancelActiveSession();
        store.clear();
        adapter.clear();
        updateEmptyState();
        toast(getString(R.string.new_chat_done));
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    private void toast(String text) {
        try {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }
}
