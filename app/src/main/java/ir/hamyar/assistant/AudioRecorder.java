package ir.hamyar.assistant;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * Records 16 kHz mono PCM16 audio, computes a simple RMS VU level, and stops
 * automatically after a short silence once the user has started speaking.
 */
public class AudioRecorder {

    public interface Listener {
        void onAmplitude(int level);

        void onFinished(File wav, long durationMs);

        void onError(String message);
    }

    public static final int SAMPLE_RATE = 16000;
    private static final int MIN_DURATION_MS = 350;

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean autoStop;
    private final int maxDurationMs;
    private final int endSilenceMs;

    private AudioRecord record;
    private Thread thread;
    private volatile boolean recording;
    private volatile boolean cancelled;
    private volatile boolean finished;
    private File outFile;

    public AudioRecorder(Context context, boolean autoStop, Listener listener) {
        // Wait for a full 2-second pause before auto-sending, so natural pauses mid-sentence
        // (taking a breath / thinking) never cut the user's message in half.
        this(context, autoStop, 45000, 2000, listener);
    }

    public AudioRecorder(Context context, boolean autoStop, int maxDurationMs, int endSilenceMs, Listener listener) {
        this.context = context.getApplicationContext();
        this.autoStop = autoStop;
        this.maxDurationMs = Math.max(1000, maxDurationMs);
        this.endSilenceMs = Math.max(300, endSilenceMs);
        this.listener = listener;
    }

    public boolean isRecording() {
        return recording;
    }

    @SuppressLint("MissingPermission")
    public boolean start() {
        outFile = new File(context.getCacheDir(), "voice_input.wav");
        recording = false;
        cancelled = false;
        finished = false;
        AudioRecord r = createRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION);
        if (r == null) {
            r = createRecord(MediaRecorder.AudioSource.MIC);
        }
        if (r == null) {
            final String msg = "میکروفون در دسترس نیست. شاید برنامه‌ی دیگری ازش استفاده می‌کنه.";
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onError(msg);
                }
            });
            return false;
        }
        record = r;
        try {
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                record.release();
                record = null;
                throw new IllegalStateException("not recording");
            }
        } catch (Exception e) {
            try {
                if (record != null) {
                    record.release();
                }
            } catch (Exception ignored) {
            }
            record = null;
            final String msg = "شروع ضبط صدا ممکن نشد. دوباره امتحان کن.";
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onError(msg);
                }
            });
            return false;
        }
        recording = true;
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                loop();
            }
        }, "hamyar-recorder");
        thread.start();
        return true;
    }

    @SuppressLint("MissingPermission")
    private AudioRecord createRecord(int source) {
        try {
            int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) {
                min = 4096;
            }
            int bufSize = Math.max(min, 8192);
            AudioRecord r = new AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                return r;
            }
            r.release();
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Requests a graceful stop; the audio captured so far will be processed. */
    public void stop() {
        recording = false;
    }

    /** Stops and discards the current recording without calling the listener. */
    public void cancel() {
        cancelled = true;
        recording = false;
    }

    private void loop() {
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        byte[] buf = new byte[3200]; // 100 ms of 16 kHz mono 16-bit
        long startMs = SystemClock.elapsedRealtime();
        long lastVoiceAt = startMs;
        long lastLevelAt = 0;
        double noiseFloor = 300;
        boolean speechStarted = false;

        try {
            while (recording) {
                int n = record.read(buf, 0, buf.length);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_DEAD_OBJECT) {
                        break;
                    }
                    continue;
                }
                pcm.write(buf, 0, n);

                long sum = 0;
                int samples = n / 2;
                for (int i = 0; i + 1 < n; i += 2) {
                    short v = (short) ((buf[i] & 0xFF) | (buf[i + 1] << 8));
                    sum += (long) v * v;
                }
                double rms = samples > 0 ? Math.sqrt((double) sum / samples) : 0;
                double threshold = Math.min(6000, Math.max(650, noiseFloor * 3.0));
                // Once the user has started talking, use a lower "still speaking" threshold so
                // soft syllables / breaths between words keep resetting the silence timer.
                double voiceThreshold = speechStarted ? Math.max(430, threshold * 0.5) : threshold;
                long now = SystemClock.elapsedRealtime();

                if (rms > voiceThreshold) {
                    speechStarted = true;
                    lastVoiceAt = now;
                } else if (!speechStarted) {
                    noiseFloor = Math.max(120, noiseFloor * 0.96 + rms * 0.04);
                }

                if (now - lastLevelAt >= 55) {
                    lastLevelAt = now;
                    int level = (int) Math.min(100, Math.round(100 * Math.sqrt(rms / 4500.0)));
                    final int lv = level;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!cancelled && !finished) {
                                listener.onAmplitude(lv);
                            }
                        }
                    });
                }

                if (now - startMs >= maxDurationMs) {
                    break;
                }
                if (autoStop && speechStarted && now - lastVoiceAt >= endSilenceMs) {
                    break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            recording = false;
            try {
                if (record != null) {
                    try {
                        record.stop();
                    } catch (Exception ignored) {
                    }
                    record.release();
                }
            } catch (Exception ignored) {
            }
            record = null;
            long duration = SystemClock.elapsedRealtime() - startMs;

            if (cancelled) {
                finished = true;
                if (outFile != null) {
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                }
                return;
            }
            if (finished) {
                return;
            }
            finished = true;

            byte[] data = pcm.toByteArray();
            if (data.length < 2000 || duration < MIN_DURATION_MS) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!cancelled) {
                            listener.onError("ضبط خیلی کوتاه بود. دوباره تلاش کن.");
                        }
                    }
                });
                return;
            }
            final File file = outFile;
            try {
                writeWav(file, data);
            } catch (Exception e) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!cancelled) {
                            listener.onError("ذخیره‌ی فایل صوتی ممکن نشد.");
                        }
                    }
                });
                return;
            }
            final long dur = duration;
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (cancelled) {
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                        return;
                    }
                    listener.onFinished(file, dur);
                }
            });
        }
    }

    private static void writeWav(File file, byte[] pcm) throws IOException {
        int dataLen = pcm.length;
        int byteRate = SAMPLE_RATE * 2;
        ByteArrayOutputStream header = new ByteArrayOutputStream(44);
        DataOutputStream d = new DataOutputStream(header);
        d.writeBytes("RIFF");
        writeIntLE(d, 36 + dataLen);
        d.writeBytes("WAVE");
        d.writeBytes("fmt ");
        writeIntLE(d, 16);
        writeShortLE(d, 1); // PCM
        writeShortLE(d, 1); // mono
        writeIntLE(d, SAMPLE_RATE);
        writeIntLE(d, byteRate);
        writeShortLE(d, 2); // block align
        writeShortLE(d, 16); // bits per sample
        d.writeBytes("data");
        writeIntLE(d, dataLen);
        d.flush();

        FileOutputStream fos = new FileOutputStream(file);
        try {
            fos.write(header.toByteArray());
            fos.write(pcm);
            fos.flush();
        } finally {
            fos.close();
        }
    }

    private static void writeIntLE(DataOutputStream d, int v) throws IOException {
        d.write(v & 0xFF);
        d.write((v >>> 8) & 0xFF);
        d.write((v >>> 16) & 0xFF);
        d.write((v >>> 24) & 0xFF);
    }

    private static void writeShortLE(DataOutputStream d, int v) throws IOException {
        d.write(v & 0xFF);
        d.write((v >>> 8) & 0xFF);
    }
}
