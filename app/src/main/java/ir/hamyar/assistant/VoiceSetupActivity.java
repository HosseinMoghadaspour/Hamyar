package ir.hamyar.assistant;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Records 4 samples of the owner saying «همیار», trains the offline wake model
 * (templates + speaker voiceprint) and provides a live test screen with scores.
 */
public class VoiceSetupActivity extends Activity {

    private static final int REQUIRED_SAMPLES = 4;
    public static final String EXTRA_PROFILE_NAME = "profile_name";
    public static final String EXTRA_PROFILE_ROLE = "profile_role";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<float[][]> samples = new ArrayList<>();

    private AppPrefs prefs;
    private String wakeWord = AppPrefs.DEFAULT_WAKE_WORD;
    private String profileName = "";
    private String profileRole = "";
    private boolean profileMode = false;
    private TextView voiceTitle;
    private TextView voiceHelp;
    private ImageButton recordBtn;
    private View enrollPanel;
    private View readyPanel;
    private View testCard;
    private TextView statusBig;
    private TextView samplesDots;
    private TextView recordHint;
    private TextView enrollMsg;
    private TextView readyMsg;
    private TextView testBtn;
    private TextView testResult;
    private TextView testStatus;
    private TextView testDetail;
    private TextView testCounters;
    private WaveformView waveform;

    private boolean enrolling = false;
    private boolean recording = false;
    private boolean justTrained = false;
    private AudioRecorder recorder;
    private int sessionGen = 0;

    private boolean testActive = false;
    private volatile boolean testRunning = false;
    private Thread testThread;
    private int testAttempts = 0;
    private int testAccepted = 0;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(Ui.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Ui.setupWindow(this);
        setContentView(R.layout.activity_voice_setup);
        FontHelper.apply(findViewById(R.id.rootView));
        Ui.applyTheme(findViewById(R.id.rootView));

        prefs = AppPrefs.get(this);
        wakeWord = prefs.getWakeWord();
        if (getIntent() != null) {
            String pn = getIntent().getStringExtra(EXTRA_PROFILE_NAME);
            String pr = getIntent().getStringExtra(EXTRA_PROFILE_ROLE);
            if (pn != null && !pn.trim().isEmpty()) {
                profileName = pn.trim();
                profileRole = pr == null ? "family" : pr;
                profileMode = true;
            }
        }
        voiceTitle = (TextView) findViewById(R.id.voiceTitle);
        voiceHelp = (TextView) findViewById(R.id.voiceHelp);
        voiceTitle.setText(getString(R.string.voice_setup_title_fmt, wakeWord)
                + (profileMode ? " — " + profileName : ""));
        voiceHelp.setText(getString(R.string.voice_setup_help_fmt, wakeWord));
        recordBtn = (ImageButton) findViewById(R.id.recordBtn);
        enrollPanel = findViewById(R.id.enrollPanel);
        readyPanel = findViewById(R.id.readyPanel);
        testCard = findViewById(R.id.testCard);
        statusBig = (TextView) findViewById(R.id.statusBig);
        samplesDots = (TextView) findViewById(R.id.samplesDots);
        recordHint = (TextView) findViewById(R.id.recordHint);
        enrollMsg = (TextView) findViewById(R.id.enrollMsg);
        readyMsg = (TextView) findViewById(R.id.readyMsg);
        testBtn = (TextView) findViewById(R.id.testBtn);
        testResult = (TextView) findViewById(R.id.testResult);
        testStatus = (TextView) findViewById(R.id.testStatus);
        testDetail = (TextView) findViewById(R.id.testDetail);
        testCounters = (TextView) findViewById(R.id.testCounters);
        waveform = (WaveformView) findViewById(R.id.recordWaveform);

        findViewById(R.id.backBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        recordBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRecordClick();
            }
        });
        testBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (testActive) {
                    stopTest();
                } else {
                    startTest();
                }
            }
        });
        findViewById(R.id.resetBtn).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onResetClick();
            }
        });

        boolean wordMatches = wakeWord.equals(prefs.getWakeModelWord());
        boolean hasModel = !profileMode && wordMatches && WakeModelStore.exists(this) && WakeModelStore.load(this) != null;
        enrolling = !hasModel;
        updateUi();

        if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, Ui.REQ_DYNAMIC_PERMISSION);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppLockHelper.ensureUnlocked(this);
        WakeWordService.setUiActive(true);
        updateUi();
    }

    @Override
    protected void onPause() {
        cancelEnrollmentRecording();
        stopTest();
        WakeWordService.setUiActive(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        cancelEnrollmentRecording();
        stopTest();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == Ui.REQ_DYNAMIC_PERMISSION) {
            if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
                showEnrollMsg(getString(R.string.voice_need_mic), 0xFFFBBF24);
                toast(getString(R.string.toast_no_mic_permission));
            }
            updateUi();
        }
    }

    // ------------------------------------------------------------------
    // UI state
    // ------------------------------------------------------------------

    private static String faNum(String ascii) {
        return TextUtil.toPersianDigits(ascii);
    }

    private void updateUi() {
        if (enrolling) {
            enrollPanel.setVisibility(View.VISIBLE);
            readyPanel.setVisibility(View.GONE);
            testCard.setVisibility(View.GONE);
            samplesDots.setText(dotsFor(samples.size()));
            if (samples.size() >= REQUIRED_SAMPLES) {
                statusBig.setText(R.string.voice_building_model);
            } else {
                statusBig.setText(getString(R.string.voice_sample_progress, faNum(String.valueOf(samples.size() + 1)),
                        faNum(String.valueOf(REQUIRED_SAMPLES))));
            }
            if (recording) {
                recordBtn.setBackgroundResource(R.drawable.bg_mic_recording);
                recordBtn.setImageResource(R.drawable.ic_stop);
                recordHint.setText(getString(R.string.voice_recording_hint_fmt, wakeWord));
                waveform.setVisibility(View.VISIBLE);
            } else {
                recordBtn.setBackgroundResource(R.drawable.bg_mic_idle);
                recordBtn.setImageResource(R.drawable.ic_mic);
                recordHint.setText(getString(R.string.voice_record_hint_fmt, wakeWord));
                waveform.setVisibility(View.INVISIBLE);
                waveform.setLevel(0);
            }
            recordBtn.setAlpha(Ui.has(this, Manifest.permission.RECORD_AUDIO) ? 1f : 0.45f);
        } else {
            enrollPanel.setVisibility(View.GONE);
            readyPanel.setVisibility(View.VISIBLE);
            readyMsg.setText(justTrained ? getString(R.string.voice_ready_just_trained_fmt, wakeWord)
                    : getString(R.string.voice_ready_msg));
            testBtn.setText(testActive ? R.string.voice_test_stop : R.string.voice_test_start);
            if (!testActive) {
                testCard.setVisibility(View.GONE);
            }
        }
    }

    private static String dotsFor(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < REQUIRED_SAMPLES; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(i < count ? '●' : '○');
        }
        return sb.toString();
    }

    private void showEnrollMsg(String text, int color) {
        enrollMsg.setText(text);
        enrollMsg.setTextColor(color);
        enrollMsg.setVisibility(View.VISIBLE);
    }

    private void hideEnrollMsg() {
        enrollMsg.setVisibility(View.GONE);
    }

    private void onResetClick() {
        stopTest();
        enrolling = true;
        justTrained = false;
        samples.clear();
        hideEnrollMsg();
        updateUi();
    }

    // ------------------------------------------------------------------
    // Enrollment
    // ------------------------------------------------------------------

    private void onRecordClick() {
        if (!enrolling) {
            return;
        }
        if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            toast(getString(R.string.toast_no_mic_permission));
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, Ui.REQ_DYNAMIC_PERMISSION);
            return;
        }
        if (recording) {
            if (recorder != null) {
                recorder.stop();
            }
            return;
        }
        if (samples.size() >= REQUIRED_SAMPLES) {
            return;
        }
        hideEnrollMsg();
        final int myGen = ++sessionGen;
        recording = true;
        updateUi();
        recorder = new AudioRecorder(this, true, 2300, 600, new AudioRecorder.Listener() {
            @Override
            public void onAmplitude(int level) {
                if (recording && myGen == sessionGen) {
                    waveform.setLevel(level);
                }
            }

            @Override
            public void onFinished(File wav, long durationMs) {
                if (myGen != sessionGen || !recording) {
                    //noinspection ResultOfMethodCallIgnored
                    wav.delete();
                    return;
                }
                recording = false;
                recorder = null;
                handleEnrollSample(wav);
            }

            @Override
            public void onError(String message) {
                if (myGen != sessionGen) {
                    return;
                }
                recording = false;
                recorder = null;
                showEnrollMsg("⚠️ " + message, 0xFFFBBF24);
                updateUi();
            }
        });
        boolean started = recorder.start();
        if (!started) {
            recording = false;
            recorder = null;
        }
        updateUi();
    }

    private void cancelEnrollmentRecording() {
        sessionGen++;
        recording = false;
        if (recorder != null) {
            recorder.cancel();
            recorder = null;
        }
    }

    private void handleEnrollSample(File wav) {
        short[] pcm;
        try {
            pcm = readWavSamples(wav);
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            wav.delete();
            showEnrollMsg(getString(R.string.voice_sample_read_error), 0xFFFF9AA2);
            updateUi();
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        wav.delete();

        int[] trim = AudioDsp.trimSpeech(pcm, 0, pcm.length);
        int len = trim[1] - trim[0];
        if (len < 4800) {
            showEnrollMsg(getString(R.string.voice_sample_too_short, wakeWord), 0xFFFBBF24);
            updateUi();
            return;
        }
        float[][] frames = AudioDsp.extractMfcc(pcm, trim[0], trim[1]);
        if (frames.length < 25) {
            showEnrollMsg(getString(R.string.voice_sample_too_short, wakeWord), 0xFFFBBF24);
            updateUi();
            return;
        }
        if (frames.length > 190) {
            showEnrollMsg(getString(R.string.voice_sample_too_long, wakeWord), 0xFFFBBF24);
            updateUi();
            return;
        }

        samples.add(frames);
        if (samples.size() < REQUIRED_SAMPLES) {
            double sec = len / (double) AudioDsp.SAMPLE_RATE;
            String secFa = faNum(String.format(Locale.US, "%.1f", sec));
            showEnrollMsg(getString(R.string.voice_sample_saved, faNum(String.valueOf(samples.size())), secFa), 0xFF34D399);
            updateUi();
            return;
        }

        // All samples captured: train and persist the model.
        try {
            statusBig.setText(R.string.voice_building_model);
            WakeModel model = WakeModel.train(samples);
            if (profileMode) {
                VoiceProfileStore.addProfile(this, profileName, profileRole, model, wakeWord);
                prefs.bumpWakeModelVersion();
                samples.clear();
                enrolling = false;
                justTrained = true;
                hideEnrollMsg();
                if (!WakeWordService.isRunning() && WakeModelStore.exists(this)) {
                    prefs.setWakeEnabled(true);
                    WakeWordService.start(this);
                }
                toast(getString(R.string.voice_profile_trained_toast, profileName, wakeWord));
                updateUi();
                return;
            }
            WakeModelStore.save(this, model);
            prefs.setWakeModelWord(wakeWord);
            prefs.bumpWakeModelVersion();
            samples.clear();
            enrolling = false;
            justTrained = true;
            hideEnrollMsg();
            prefs.setWakeEnabled(true);
            WakeWordService.start(this);
            toast(getString(R.string.voice_trained_toast, wakeWord));
            updateUi();
        } catch (Exception e) {
            samples.clear();
            enrolling = true;
            hideEnrollMsg();
            showEnrollMsg(getString(R.string.voice_train_error, e.getMessage() == null ? "" : e.getMessage()), 0xFFFF9AA2);
            updateUi();
        }
    }

    private static short[] readWavSamples(File wav) throws Exception {
        FileInputStream fis = new FileInputStream(wav);
        byte[] all;
        try {
            int size = (int) wav.length();
            all = new byte[size];
            int off = 0;
            while (off < size) {
                int n = fis.read(all, off, size - off);
                if (n < 0) {
                    break;
                }
                off += n;
            }
        } finally {
            fis.close();
        }
        if (all.length <= 44) {
            return new short[0];
        }
        int dataLen = all.length - 44;
        int n = dataLen / 2;
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            int lo = all[44 + i * 2] & 0xFF;
            int hi = all[44 + i * 2 + 1];
            out[i] = (short) ((hi << 8) | lo);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Live wake-word test
    // ------------------------------------------------------------------

    private void startTest() {
        if (testActive) {
            return;
        }
        if (!Ui.has(this, Manifest.permission.RECORD_AUDIO)) {
            toast(getString(R.string.toast_no_mic_permission));
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, Ui.REQ_DYNAMIC_PERMISSION);
            return;
        }
        final WakeModel model = WakeModelStore.load(this);
        if (model == null) {
            toast(getString(R.string.voice_need_training_first));
            return;
        }
        testAttempts = 0;
        testAccepted = 0;
        testActive = true;
        testRunning = true;
        testCard.setVisibility(View.VISIBLE);
        testStatus.setText(getString(R.string.voice_test_status_listening, wakeWord));
        testStatus.setTextColor(0xFF9B8CFF);
        testResult.setText("");
        testDetail.setText("");
        testCounters.setText("");
        testBtn.setText(R.string.voice_test_stop);
        testThread = new Thread(new Runnable() {
            @Override
            public void run() {
                testLoop(model);
            }
        }, "hamyar-wake-test");
        testThread.start();
    }

    private void stopTest() {
        testRunning = false;
        boolean wasActive = testActive;
        testActive = false;
        Thread t = testThread;
        testThread = null;
        if (t != null) {
            try {
                t.join(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (wasActive && testBtn != null) {
            testBtn.setText(R.string.voice_test_start);
            if (testCard != null) {
                testCard.setVisibility(View.GONE);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private AudioRecord createTestRecorder() {
        try {
            int min = AudioRecord.getMinBufferSize(AudioDsp.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(min > 0 ? min : 4096, 8192);
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    AudioDsp.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            r.release();
        } catch (Exception ignored) {
        }
        try {
            int min = AudioRecord.getMinBufferSize(AudioDsp.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(min > 0 ? min : 4096, 8192);
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.MIC,
                    AudioDsp.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            r.release();
        } catch (Exception ignored) {
        }
        return null;
    }

    private void testLoop(WakeModel model) {
        final AppPrefs p = AppPrefs.get(getApplicationContext());
        final SpeechSegmenter segmenter = new SpeechSegmenter();
        final short[] buf = new short[1600];
        AudioRecord rec = null;
        try {
            rec = createTestRecorder();
            if (rec == null) {
                postTestError(getString(R.string.voice_test_mic_error));
                return;
            }
            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                postTestError(getString(R.string.voice_test_mic_error));
                return;
            }
            while (testRunning) {
                int n = rec.read(buf, 0, buf.length);
                if (n <= 0) {
                    sleepQuietly(30);
                    continue;
                }
                List<short[]> segs = segmenter.feed(buf, n);
                for (short[] seg : segs) {
                    if (!testRunning) {
                        break;
                    }
                    final WakeDetector.Result res = WakeDetector.evaluate(model, seg,
                            p.getWakeSensitivity(), p.getSpeakerThreshold(), p.isWakeOwnerOnly());
                    if ("too_short".equals(res.reason) || "no_model".equals(res.reason)) {
                        continue;
                    }
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (testActive) {
                                showTestResult(res);
                            }
                        }
                    });
                }
            }
        } catch (Exception e) {
            postTestError(getString(R.string.voice_test_mic_error));
        } finally {
            if (rec != null) {
                try {
                    rec.stop();
                } catch (Exception ignored) {
                }
                try {
                    rec.release();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void postTestError(final String message) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (testActive) {
                    testStatus.setText("⚠️ " + message);
                    testStatus.setTextColor(0xFFFBBF24);
                    stopTest();
                    toast(message);
                }
            }
        });
    }

    private void showTestResult(WakeDetector.Result res) {
        testAttempts++;
        if (res.accepted) {
            testAccepted++;
        }
        if (res.accepted) {
            testStatus.setText(R.string.voice_test_accepted);
            testStatus.setTextColor(0xFF34D399);
        } else if (res.wordMatched) {
            testStatus.setText(R.string.voice_test_speaker_failed);
            testStatus.setTextColor(0xFFFBBF24);
        } else {
            testStatus.setText(getString(R.string.voice_test_word_failed, wakeWord));
            testStatus.setTextColor(0xFFFF9AA2);
        }
        int ws = Math.round(res.wordScore);
        int ss = Math.round(res.speakerScore);
        testResult.setText(getString(R.string.voice_test_scores, faNum(String.valueOf(ws)), faNum(String.valueOf(ss))));
        StringBuilder detail = new StringBuilder();
        detail.append(getString(R.string.voice_test_settings_summary,
                faNum(String.valueOf(prefs.getWakeSensitivity())),
                faNum(String.valueOf(prefs.getSpeakerThreshold()))));
        if (res.wordMatched && !res.accepted && prefs.isWakeOwnerOnly()) {
            detail.append("\n").append(getString(R.string.voice_test_speaker_tip));
        } else if (!res.wordMatched && ws >= 35) {
            detail.append("\n").append(getString(R.string.voice_test_sensitivity_tip));
        }
        testDetail.setText(detail.toString());
        testCounters.setText(getString(R.string.voice_test_counters,
                faNum(String.valueOf(testAttempts)), faNum(String.valueOf(testAccepted))));
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void toast(String text) {
        try {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }
}
