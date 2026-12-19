package ir.hamyar.assistant;

import android.Manifest;
import android.app.Activity;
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

    private static final int STATE_IDLE = 0;
    private static final int STATE_LISTENING = 1;
    private static final int STATE_TRANSCRIBING = 2;
    private static final int STATE_THINKING = 3;
    private static final int STATE_SPEAKING = 4;

    private static final int MAX_TOOL_ROUNDS = 80;
    private static final int HISTORY_LIMIT = 30;
    private static final int HISTORY_CONTENT_LIMIT = 6000;
    private static final long AUTO_CLOSE_MS = 30000L;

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
    private Runnable pendingRecorderStart;
    private int state = STATE_IDLE;
    private volatile int sessionGen = 0;
    private boolean resumed = false;
    private boolean destroyed = false;
    private boolean pendingWakeStart = false;
    private String pendingRoutinePrompt = null;
    private boolean routineTurn = false;

    private final StringBuilder streamBuf = new StringBuilder();
    private boolean streamUpdateScheduled = false;

    private final Runnable streamUpdateRunnable = new Runnable() {
        @Override
        public void run() {
            streamUpdateScheduled = false;
            if (answerText != null && !destroyed) {
                answerText.setText(streamBuf.length() > 0 ? streamBuf.toString()
                        : getString(R.string.wake_dialog_thinking_placeholder));
            }
        }
    };

    private final Runnable autoCloseRunnable = new Runnable() {
        @Override
        public void run() {
            if (!destroyed && resumed && state == STATE_IDLE) {
                finish();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = AppPrefs.get(this);
        if (getIntent() != null) {
            if (MainActivity.ACTION_WAKE.equals(getIntent().getAction())) {
                pendingWakeStart = true;
            } else if (ACTION_ROUTINE.equals(getIntent().getAction())) {
                pendingRoutinePrompt = getIntent().getStringExtra(MorningRoutine.EXTRA_PROMPT);
            }
        }
        showOverLockScreen();
        setupTranslucentWindow();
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
        pendingRoutinePrompt = null;
        if (state == STATE_SPEAKING) {
            tts.stop();
            sessionGen++;
            state = STATE_IDLE;
            applyStateUi();
        }
        if (state != STATE_IDLE) {
            return;
        }
        startRoutine(prompt);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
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
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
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
            if (state == STATE_SPEAKING) {
                tts.stop();
            }
            state = STATE_IDLE;
            applyStateUi();
        }
        WakeWordService.setUiActive(false);
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        resumed = false;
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
        WakeWordService.setUiActive(resumed && state != STATE_IDLE);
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

    private void closeDialog() {
        cancelAutoClose();
        sessionGen++;
        state = STATE_IDLE;
        if (tts != null) {
            tts.stop();
        }
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
        finish();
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
            } else {
                if (pendingRecorderStart != null) {
                    main.removeCallbacks(pendingRecorderStart);
                    pendingRecorderStart = null;
                }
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
                if (!destroyed && resumed && state == STATE_IDLE) {
                    beginListeningSession();
                }
            }
        }, delayMs);
    }

    private void beginListeningSession() {
        if (!resumed || destroyed) {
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
                if (gen != sessionGen || destroyed || !resumed || state != STATE_LISTENING) {
                    return;
                }
                startRecorderForGen(gen);
            }
        };
        main.postDelayed(pendingRecorderStart, 90);
    }

    private void startRecorderForGen(final int gen) {
        if (gen != sessionGen || destroyed || !resumed || state != STATE_LISTENING) {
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

    private void startRoutine(final String prompt) {
        if (destroyed || !resumed) {
            return;
        }
        if (prefs.getApiKey().isEmpty()) {
            showError(getString(R.string.wake_dialog_no_key), 20000L);
            return;
        }
        cancelAutoClose();
        final int gen = ++sessionGen;
        routineTurn = true;
        userText.setText(R.string.morning_label);
        userText.setVisibility(View.VISIBLE);
        streamBuf.setLength(0);
        answerText.setTextColor(0xFFF4F6FF);
        answerText.setText(R.string.wake_dialog_thinking_placeholder);
        eventText.setVisibility(View.GONE);
        try {
            store.insert(Message.user("بریفینگ صبحگاهی"));
        } catch (Exception ignored) {
        }
        state = STATE_THINKING;
        applyStateUi();
        final String routinePrompt = prompt;
        io.execute(new Runnable() {
            @Override
            public void run() {
                runTurn(gen, routinePrompt);
            }
        });
    }

    private void startTurn(final String text, final int gen) {
        if (destroyed || gen != sessionGen) {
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
        io.execute(new Runnable() {
            @Override
            public void run() {
                runTurn(gen, null);
            }
        });
    }

    private void runTurn(final int gen, final String extraUserPrompt) {
        try {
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
        if (prefs.isTtsEnabled() && resumed) {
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
        scheduleAutoClose(20000L);
    }

    private void speakReply(final String text, final int gen) {
        if (!resumed || !prefs.isTtsEnabled()) {
            state = STATE_IDLE;
            applyStateUi();
            afterAnswer(gen);
            return;
        }
        state = STATE_SPEAKING;
        applyStateUi();
        tts.speak(text, prefs.getBaseUrl(), prefs.getApiKey(), prefs.getTtsModel(),
                prefs.getTtsVoice(), prefs.getTtsLang(), new TtsSpeaker.Callback() {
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
        if (resumed && prefs.isContinuous()) {
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (destroyed || !resumed || state != STATE_IDLE || gen != sessionGen) {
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
