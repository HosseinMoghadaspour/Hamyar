package ir.hamyar.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Energy based speech segmenter for the wake-word listener. It buffers a short
 * pre-roll so the beginning of a word is never cut off, waits for ~550 ms of
 * silence to close a segment, and caps segments at 3.2 seconds.
 *
 * Pure Java (no Android imports) so it can be tested on a desktop JVM.
 */
public final class SpeechSegmenter {

    private static final int FRAME = 160;                 // 10 ms @ 16 kHz
    private static final int PRE_ROLL_SAMPLES = 4800;     // 300 ms
    private static final int MAX_SEGMENT_SAMPLES = 51200; // 3.2 s
    private static final int END_SILENCE_FRAMES = 55;     // 550 ms
    private static final int START_CONSECUTIVE = 2;       // 2 frames above threshold to start
    private static final int MIN_VOICED_FRAMES = 20;      // ignore clicks/shorter than ~200 ms

    private final short[] preRoll = new short[PRE_ROLL_SAMPLES];
    private int preRollPos = 0;
    private int preRollCount = 0;

    private final short[] pending = new short[FRAME];
    private int pendingCount = 0;

    private final short[] segBuf = new short[MAX_SEGMENT_SAMPLES];
    private int segLen = 0;

    private boolean active = false;
    private int consecutive = 0;
    private int silenceFrames = 0;
    private int voicedFrames = 0;
    private double noiseFloor = 250.0;

    public void reset() {
        preRollPos = 0;
        preRollCount = 0;
        pendingCount = 0;
        active = false;
        consecutive = 0;
        silenceFrames = 0;
        voicedFrames = 0;
        segLen = 0;
        noiseFloor = 250.0;
    }

    /**
     * Feeds audio samples and returns zero or more completed speech segments.
     */
    public List<short[]> feed(short[] samples, int count) {
        List<short[]> out = new ArrayList<>();
        if (samples == null || count <= 0) {
            return out;
        }
        int idx = 0;
        while (idx < count) {
            int need = FRAME - pendingCount;
            int take = Math.min(need, count - idx);
            System.arraycopy(samples, idx, pending, pendingCount, take);
            pendingCount += take;
            idx += take;
            if (pendingCount == FRAME) {
                pendingCount = 0;
                processFrame(pending, out);
            }
        }
        return out;
    }

    private void processFrame(short[] frame, List<short[]> out) {
        // Always keep the latest 300 ms in the pre-roll ring.
        for (int i = 0; i < FRAME; i++) {
            preRoll[preRollPos] = frame[i];
            preRollPos = (preRollPos + 1) % PRE_ROLL_SAMPLES;
            if (preRollCount < PRE_ROLL_SAMPLES) {
                preRollCount++;
            }
        }
        double r = AudioDsp.rms(frame, 0, FRAME);
        double threshold = Math.min(5000.0, Math.max(520.0, noiseFloor * 3.0));

        if (!active) {
            if (r > threshold) {
                consecutive++;
                if (consecutive >= START_CONSECUTIVE) {
                    active = true;
                    consecutive = 0;
                    silenceFrames = 0;
                    voicedFrames = 1;
                    segLen = copyPreRollToSegment();
                }
            } else {
                consecutive = 0;
                noiseFloor = Math.max(90.0, Math.min(1400.0, noiseFloor * 0.97 + r * 0.03));
            }
            return;
        }

        // Active speech: append this frame if there is room.
        if (segLen + FRAME <= MAX_SEGMENT_SAMPLES) {
            System.arraycopy(frame, 0, segBuf, segLen, FRAME);
            segLen += FRAME;
        }
        if (r > threshold * 0.6) {
            silenceFrames = 0;
            voicedFrames++;
        } else {
            silenceFrames++;
        }

        boolean full = segLen + FRAME > MAX_SEGMENT_SAMPLES;
        boolean silentEnd = silenceFrames >= END_SILENCE_FRAMES;
        if (full || silentEnd) {
            if (voicedFrames >= MIN_VOICED_FRAMES && segLen >= 4800) {
                short[] seg = new short[segLen];
                System.arraycopy(segBuf, 0, seg, 0, segLen);
                out.add(seg);
            }
            // Reset active state and pre-roll so the next segment starts clean.
            active = false;
            consecutive = 0;
            silenceFrames = 0;
            voicedFrames = 0;
            segLen = 0;
            preRollCount = 0;
            preRollPos = 0;
        }
    }

    private int copyPreRollToSegment() {
        int n = Math.min(preRollCount, segBuf.length);
        int start = (preRollPos - n + PRE_ROLL_SAMPLES) % PRE_ROLL_SAMPLES;
        for (int i = 0; i < n; i++) {
            segBuf[i] = preRoll[(start + i) % PRE_ROLL_SAMPLES];
        }
        return n;
    }
}
