package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dialog-style assistant shown when the «همیار» wake word is detected (including over the lock
 * screen with the display turned on). It draws a glowing border around the screen + the Hamyar
 * logo while listening, shows the recognized speech and the answer as an on-screen dialog, and
 * reads the answer aloud. The conversation is saved to the same chat history as MainActivity.
 */
public class WakeDialogActivity extends Activity implements ToolExecutor.Listener {

    /** Fired by MorningBriefingReceiver to run a routine prompt in the dialog. */
    public static final String ACTION_ROUTINE = "ir.hamyar.assistant.action.ROUTINE_PROMPT";
    /** Optional title shown in the dialog for a routine (e.g. «⏰ روتین: ...»). */
    public static final String EXTRA_ROUTINE_LABEL = "routine_label";

    private static final int STATE_IDLE = 0;
    private static final int STATE_LISTENING = 1;
    private static final int STATE_TRANSCRIBING = 2;
    private static final int STATE_THINKING = 3;
    private static final int STATE_SPEAKING = 4;

    private static final int MAX_TOOL_ROUNDS = 80;
    private static final int HISTORY_LIMIT = 30;
    private static final int HISTORY_CONTENT_LIMIT = 6000;
    private static final long AUTO_CLOSE_MS = 30000L;
    private static volatile boolean visible = false;

    public static boolean isVisible() {
        return visible;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private AppPrefs prefs;
    private ChatStore store;
    private TtsSpeaker tts;
    private ToolExecutor toolExecutor;
    private JSONArray toolsCache;

    private BorderGlowView borderGlow;
    private WaveformView waveform;
    private TextView statusText;
    private TextView userText;
    private TextView answerText;
    private TextView eventText;
    private TextView hintText;
    private ImageButton micBtn;

    private AudioRecorder recorder;
    private OfflineSpeechHelper offlineSpeech;
    private boolean offlineVoiceMode = false;
    private Runnable pendingRecorderStart;
    private int state = STATE_IDLE;
    private volatile int sessionGen = 0;
    private boolean resumed = false;
    private boolean destroyed = false;
    private boolean pendingWakeStart = false;
    private String pendingRoutinePrompt = null;
    private String pendingRoutineLabel = null;
    private boolean routineTurn = false;
    private long turnStartedAt = 0L;

    private final StringBuilder streamBuf = new StringBuilder();
    private boolean streamUpdateScheduled = false;

    private final Runnable streamUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            streamUpdateScheduled = false;
            if (answerText != null && !destroyed) {
                answerText.setText(streamBuf.length() > 0 ? streamBuf.toString()
                        : getString(R.string.wake_dialog_thinking_placeholder));
                syncOverlay();
            }
        }
    };

    private final Runnable autoCloseRunnable = new Runnable() {
        @Override
        public void run() {
            if (!destroyed && state == STATE_IDLE) {
                finish();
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
        prefs = AppPrefs.get(this);
        if (getIntent() != null) {
            if (MainActivity.ACTION_WAKE.equals(getIntent().getAction())) {
                pendingWakeStart = true;
            } else if (ACTION_ROUTINE.equals(getIntent().getAction())) {
                pendingRoutinePrompt = getIntent().getStringExtra(MorningRoutine.EXTRA_PROMPT);
                pendingRoutineLabel = getIntent().getStringExtra(EXTRA_ROUTINE_LABEL);
            }
        }
        showOverLockScreen();
        setupTranslucentWindow();
        AssistantOverlayService.start(this);
        AssistantOverlayService.update(this, BorderGlowView.MODE_IDLE, "", "", "", "", "", false);
        setContentView(R.layout.activity_wake_dialog);
        FontHelper.apply(findViewById(R.id.wakeRoot));

        borderGlow = (BorderGlowView) findViewById(R.id.borderGlow);
        waveform = (WaveformView) findViewById(R.id.dialogWaveform);
        statusText = (TextView) findViewById(R.id.dialogStatus);
        userText = (TextView) findViewById(R.id.dialogUserText);
        answerText = (TextView) findViewById(R.id.dialogAnswerText);
        eventText = (TextView) findViewById(R.id.dialogEventText);
        hintText = (TextView) findViewById(R.id.dialogHint);
        micBtn = (ImageButton) findViewById(R.id.dialogMicBtn);

        store = new ChatStore(this);
        tts = new TtsSpeaker(this);
        toolExecutor = new ToolExecutor(this, prefs, this);
        toolsCache = ToolSchemas.build();

        answerText.setText(R.string.wake_dialog_hello);

        final View card = findViewById(R.id.wakeCard);
        card.setClickable(true);
        findViewById(R.id.wakeCloseBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDialog();
            }
        });
        micBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onMicClick();
            }
        });
        findViewById(R.id.wakeRoot).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeDialog();
            }
        });

        applyStateUi();
    }

    @SuppressWarnings("deprecation")
    private void showOverLockScreen() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            }
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                    | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD);
        } catch (Exception ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void setupTranslucentWindow() {
        try {
            Window w = getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            w.setStatusBarColor(0x00000000);
            w.setNavigationBarColor(0x00000000);
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null) {
            return;
        }
        if (ACTION_ROUTINE.equals(intent.getAction())) {
            showOverLockScreen();
            cancelAutoClose();
            pendingWakeStart = false;
            pendingRoutinePrompt = intent.getStringExtra(MorningRoutine.EXTRA_PROMPT);
            pendingRoutineLabel = intent.getStringExtra(EXTRA_ROUTINE_LABEL);
            if (resumed) {
                startPendingRoutine();
            }
            return;
        }
        if (MainActivity.ACTION_WAKE.equals(intent.getAction())) {
            showOverLockScreen();
            cancelAutoClose();
            pendingWakeStart = true;
            pendingRoutinePrompt = null;
            pendingRoutineLabel = null;
            if (resumed) {
                pendingWakeStart = false;
                if (state == STATE_IDLE) {
                    beginListeningSoon(140);
                } else if (state == STATE_SPEAKING) {
                    tts.stop();
                    sessionGen++;
                    state = STATE_IDLE;
                    applyStateUi();
                    beginListeningSoon(140);
                }
            }
        }
    }

    private void startPendingRoutine() {
        if (pendingRoutinePrompt == null || destroyed || !resumed) {
            return;
        }
        String prompt = pendingRoutinePrompt;
        String label = pendingRoutineLabel;
        pendingRoutinePrompt = null;
        pendingRoutineLabel = null;
        if (state == STATE_SPEAKING) {
            tts.stop();
            sessionGen++;
            state = STATE_IDLE;
            applyStateUi();
        }
        if (state != STATE_IDLE) {
            return;
        }
        if (label == null || label.trim().isEmpty()) {
            label = getString(R.string.morning_label);
        }
        startRoutine(prompt, label);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        visible = true;
        AssistantOverlayService.setUiVisible(this, true, true);
        if (pendingRoutinePrompt != null) {
            startPendingRoutine();
            return;
        }
        if (pendingWakeStart) {
            pendingWakeStart = false;
            if (prefs.getApiKey().isEmpty()) {
                showError(getString(R.string.wake_dialog_no_key), 20000L);
            } else {
                beginListeningSoon(280);
            }
        } else if (state == STATE_IDLE) {
            applyStateUi();
            if (userText.getVisibility() == View.VISIBLE || eventText.getVisibility() == View.VISIBLE) {
                scheduleAutoClose(AUTO_CLOSE_MS);
            }
        } else {
            applyStateUi();
        }
        syncOverlay();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        visible = false;
        AssistantOverlayService.setUiVisible(this, false, true);
        if (!prefs.isBackgroundAssistantEnabled()) {
            cancelAutoClose();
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
        }
        // Keep the wake-word listener paused while the assistant is still working in the background.
        WakeWordService.setUiActive(state != STATE_IDLE);
        syncOverlay();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        resumed = false;
        visible = false;
        sessionGen++;
        cancelAutoClose();
        if (pendingRecorderStart != null) {
            main.removeCallbacks(pendingRecorderStart);
            pendingRecorderStart = null;
        }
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

    // ------------------------------------------------------------------
    // UI helpers
    // ------------------------------------------------------------------

    private void applyStateUi() {
        int statusRes;
        int statusColor;
        int hintRes;
        int borderMode;
        int micBg;
        int micIcon;
        float micAlpha = 1f;

        switch (state) {
            case STATE_LISTENING:
                statusRes = R.string.status_listening;
                statusColor = 0xFF9B8CFF;
                hintRes = R.string.wake_dialog_hint_listening;
                borderMode = BorderGlowView.MODE_LISTENING;
                micBg = R.drawable.bg_mic_recording;
                micIcon = R.drawable.ic_stop;
                break;
            case STATE_TRANSCRIBING:
                statusRes = R.string.status_transcribing;
                statusColor = 0xFF22D3EE;
                hintRes = R.string.wake_dialog_hint_transcribing;
                borderMode = BorderGlowView.MODE_THINKING;
                micBg = R.drawable.bg_mic_idle;
                micIcon = R.drawable.ic_mic;
                micAlpha = 0.45f;
                break;
            case STATE_THINKING:
                statusRes = R.string.status_thinking;
                statusColor = 0xFF22D3EE;
                hintRes = R.string.wake_dialog_hint_thinking;
                borderMode = BorderGlowView.MODE_THINKING;
                micBg = R.drawable.bg_mic_idle;
                micIcon = R.drawable.ic_mic;
                micAlpha = 0.45f;
                break;
            case STATE_SPEAKING:
                statusRes = R.string.status_speaking;
                statusColor = 0xFF34D399;
                hintRes = R.string.wake_dialog_hint_speaking;
                borderMode = BorderGlowView.MODE_SPEAKING;
                micBg = R.drawable.bg_mic_speaking;
                micIcon = R.drawable.ic_mic;
                break;
            default:
                statusRes = R.string.status_idle;
                statusColor = 0xFF94A3C4;
                hintRes = R.string.wake_dialog_hint_idle;
                borderMode = BorderGlowView.MODE_IDLE;
                micBg = R.drawable.bg_mic_idle;
                micIcon = R.drawable.ic_mic;
                break;
        }
        statusText.setText(statusRes);
        statusText.setTextColor(statusColor);
        if (state == STATE_IDLE) {
            hintText.setText(getString(R.string.wake_dialog_hint_idle, prefs.getWakeWord()));
        } else {
            hintText.setText(hintRes);
        }
        borderGlow.setMode(borderMode);
        micBtn.setBackgroundResource(micBg);
        micBtn.setImageResource(micIcon);
        micBtn.setAlpha(micAlpha);
        if (state == STATE_LISTENING) {
            waveform.setVisibility(View.VISIBLE);
        } else {
            waveform.setVisibility(View.GONE);
            waveform.setLevel(0);
        }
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

    /** Mirrors the current dialog/border state to the system overlay so it survives app switches. */
    private void syncOverlay() {
        if (destroyed) {
            return;
        }
        int mode = currentBorderMode();
        boolean working = state != STATE_IDLE;
        String st = statusText == null ? "" : statusText.getText().toString();
        String usr = userText != null && userText.getVisibility() == View.VISIBLE
                ? userText.getText().toString() : "";
        String ans = answerText == null ? "" : answerText.getText().toString();
        String ev = eventText != null && eventText.getVisibility() == View.VISIBLE
                ? eventText.getText().toString() : "";
        String hint = hintText == null ? "" : hintText.getText().toString();
        AssistantOverlayService.update(this, mode, st, usr, ans, ev, hint, working);
    }

    private void showEvent(String text, String kind) {
        if (eventText == null || destroyed) {
            return;
        }
        eventText.setText(text);
        eventText.setTextColor("error".equals(kind) ? 0xFFFF9AA2 : 0xFF9B8CFF);
        eventText.setVisibility(View.VISIBLE);
        try {
            store.insert(Message.event(text, kind == null ? "info" : kind));
        } catch (Exception ignored) {
        }
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();
    }

    private void showError(String message, long autoCloseMs) {
        if (destroyed) {
            return;
        }
        streamBuf.setLength(0);
        answerText.setText("⚠️ " + message);
        answerText.setTextColor(0xFFFF9AA2);
        state = STATE_IDLE;
        applyStateUi();
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();
        if (autoCloseMs > 0) {
            scheduleAutoClose(autoCloseMs);
        }
    }

    private void scheduleAutoClose(long delayMs) {
        main.removeCallbacks(autoCloseRunnable);
        if (delayMs > 0) {
            main.postDelayed(autoCloseRunnable, delayMs);
        }
    }

    private void cancelAutoClose() {
        main.removeCallbacks(autoCloseRunnable);
    }

    private void closeFromCommand() {
        cancelAutoClose();
        sessionGen++;
        state = STATE_IDLE;
        if (pendingRecorderStart != null) {
            main.removeCallbacks(pendingRecorderStart);
            pendingRecorderStart = null;
        }
        if (tts != null) {
            tts.stop();
        }
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
        cancelOfflineSpeech();
        main.removeCallbacksAndMessages(null);
        AssistantOverlayService.dismissAllAndStop(this);
        finish();
    }

    private void closeDialog() {
        closeFromCommand();
    }

    @Override
    public void onBackPressed() {
        closeDialog();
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
                if (pendingRecorderStart != null) {
                    main.removeCallbacks(pendingRecorderStart);
                    pendingRecorderStart = null;
                }
                cancelOfflineSpeech();
                sessionGen++;
                state = STATE_IDLE;
                applyStateUi();
                scheduleAutoClose(AUTO_CLOSE_MS);
            }
            return;
        }
        if (state == STATE_TRANSCRIBING || state == STATE_THINKING) {
            return;
        }
        if (state == STATE_SPEAKING) {
            tts.stop();
        }
        cancelAutoClose();
        beginListeningSession();
    }

    private void beginListeningSoon(final long delayMs) {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!destroyed && state == STATE_IDLE) {
                    beginListeningSession();
                }
            }
        }, delayMs);
    }

    private void beginListeningSession() {
        if (destroyed) {
            return;
        }
        cancelAutoClose();
        if (prefs.getApiKey().isEmpty()) {
            showError(getString(R.string.wake_dialog_no_key), 20000L);
            return;
        }
        if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            showError(getString(R.string.wake_dialog_no_mic), 20000L);
            return;
        }
        tts.stop();
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
        final int gen = ++sessionGen;
        state = STATE_LISTENING;
        applyStateUi(); // tells WakeWordService to release the mic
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
                if (!OfflineCommands.isOnline(WakeDialogActivity.this) || prefs.getApiKey().isEmpty()) {
                    startOfflineVoiceForGen(gen);
                    return;
                }
                startRecorderForGen(gen);
            }
        };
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
                            showError("چیزی نشنیدم. دوباره امتحان کن.", 12000L);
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
                        showError(message, 15000L);
                    }
                });
            }
        });
        if (!started) {
            offlineVoiceMode = false;
            offlineSpeech = null;
            showError("تشخیص گفتار آفلاین روی این گوشی در دسترس نیست؛ متن دستور را بنویس یا اینترنت را وصل کن.", 15000L);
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
                recorder = null;
                if (state == STATE_LISTENING) {
                    state = STATE_IDLE;
                    applyStateUi();
                }
                showError(message, 15000L);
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
                        if (destroyed || gen != sessionGen || state != STATE_TRANSCRIBING) {
                            return;
                        }
                        if (err != null) {
                            showError(err, 15000L);
                            return;
                        }
                        if (text == null || text.trim().isEmpty()) {
                            showError("چیزی نشنیدم. دوباره امتحان کن.", 12000L);
                            return;
                        }
                        startTurn(text.trim(), gen);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------
    // Conversation turn (streaming + tool loop)
    // ------------------------------------------------------------------

    private void startRoutine(final String prompt, final String label) {
        if (destroyed) {
            return;
        }
        if (prefs.getApiKey().isEmpty()) {
            showError(getString(R.string.wake_dialog_no_key), 20000L);
            return;
        }
        cancelAutoClose();
        final int gen = ++sessionGen;
        routineTurn = true;
        userText.setText(label == null || label.trim().isEmpty()
                ? getString(R.string.morning_label) : label);
        userText.setVisibility(View.VISIBLE);
        streamBuf.setLength(0);
        answerText.setTextColor(0xFFF4F6FF);
        answerText.setText(R.string.wake_dialog_thinking_placeholder);
        eventText.setVisibility(View.GONE);
        try {
            store.insert(Message.user(userText.getText().toString()));
        } catch (Exception ignored) {
        }
        state = STATE_THINKING;
        applyStateUi();
        turnStartedAt = System.currentTimeMillis();
        AssistantOverlayService.notifyMessage(this);
        final String routinePrompt = prompt;
        io.execute(new Runnable() {
            @Override
            public void run() {
                runTurn(gen, routinePrompt, null);
            }
        });
    }

    private void startTurn(final String text, final int gen) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        if (ConversationCommands.isCloseCommand(text)) {
            closeFromCommand();
            return;
        }
        routineTurn = false;
        cancelAutoClose();
        userText.setText(getString(R.string.wake_dialog_user_prefix, text));
        userText.setVisibility(View.VISIBLE);
        streamBuf.setLength(0);
        answerText.setTextColor(0xFFF4F6FF);
        answerText.setText(R.string.wake_dialog_thinking_placeholder);
        eventText.setVisibility(View.GONE);
        try {
            store.insert(Message.user(text));
        } catch (Exception ignored) {
        }
        state = STATE_THINKING;
        applyStateUi();
        turnStartedAt = System.currentTimeMillis();
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();
        io.execute(new Runnable() {
            @Override
            public void run() {
                runTurn(gen, null, text);
            }
        });
    }

    private void runTurn(final int gen, final String extraUserPrompt, final String userText) {
        try {
            if (userText != null && ConversationCommands.isCloseCommand(userText)) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        closeFromCommand();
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
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject()
                    .put("role", "system")
                    .put("content", SystemPrompt.buildFor(getApplicationContext(), prefs, store)));
            List<Message> history = store.modelHistory(HISTORY_LIMIT);
            for (Message m : history) {
                String content = m.content == null ? "" : m.content;
                if (content.length() > HISTORY_CONTENT_LIMIT) {
                    content = TextUtil.truncate(content, HISTORY_CONTENT_LIMIT);
                }
                messages.put(new JSONObject().put("role", m.role).put("content", content));
            }
            if (extraUserPrompt != null && !extraUserPrompt.trim().isEmpty()) {
                messages.put(new JSONObject().put("role", "user").put("content", extraUserPrompt));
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
                                main.removeCallbacks(streamUpdateRunnable);
                                streamUpdateScheduled = false;
                                streamBuf.setLength(0);
                                answerText.setText(R.string.wake_dialog_thinking_placeholder);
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
                        String result;
                        if (argsStr.isEmpty()) {
                            result = toolExecutor.execute(tc.name, new JSONObject());
                        } else {
                            try {
                                result = toolExecutor.execute(tc.name, new JSONObject(argsStr));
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

    private void onStreamDelta(final int gen, final String piece) {
        if (destroyed || gen != sessionGen || state != STATE_THINKING) {
            return;
        }
        streamBuf.append(piece);
        if (!streamUpdateScheduled) {
            streamUpdateScheduled = true;
            main.postDelayed(streamUpdateRunnable, 70);
        }
    }

    private void finishTurnWithText(final int gen, final String text) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        main.removeCallbacks(streamUpdateRunnable);
        streamUpdateScheduled = false;
        answerText.setTextColor(0xFFF4F6FF);
        answerText.setText(text);
        try {
            store.insert(Message.assistant(-1, text, System.currentTimeMillis()));
        } catch (Exception ignored) {
        }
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
            afterAnswer(gen);
        }
    }

    private void finishTurnError(final int gen, final String message) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        main.removeCallbacks(streamUpdateRunnable);
        streamUpdateScheduled = false;
        streamBuf.setLength(0);
        answerText.setText("⚠️ " + message);
        answerText.setTextColor(0xFFFF9AA2);
        try {
            store.insert(Message.event("⚠️ " + message, "error"));
        } catch (Exception ignored) {
        }
        state = STATE_IDLE;
        applyStateUi();
        AssistantOverlayService.notifyMessage(this);
        syncOverlay();
        scheduleAutoClose(20000L);
    }

    private void speakReply(final String text, final int gen) {
        if (!prefs.isTtsEnabled()) {
            state = STATE_IDLE;
            applyStateUi();
            afterAnswer(gen);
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
                        afterAnswer(gen);
                    }

                    @Override
                    public void onNotice(String message) {
                        if (!destroyed) {
                            showEvent(message, "info");
                        }
                    }
                });
    }

    private void afterAnswer(final int gen) {
        if (destroyed || gen != sessionGen) {
            return;
        }
        if (routineTurn) {
            routineTurn = false;
            scheduleAutoClose(AUTO_CLOSE_MS);
            return;
        }
        if (prefs.isContinuous()) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (destroyed || state != STATE_IDLE || gen != sessionGen) {
                        return;
                    }
                    if (prefs.isContinuous()) {
                        beginListeningSession();
                    }
                }
            }, 550);
        } else {
            scheduleAutoClose(AUTO_CLOSE_MS);
        }
    }

    @Override
    public void onEvent(final String text, final String kind) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (destroyed || state != STATE_THINKING) {
                    return;
                }
                showEvent(text, kind == null ? "info" : kind);
            }
        });
    }
}
