package ir.hamyar.assistant;

/**
 * Lightweight pure-Java DSP for the offline wake-word engine:
 * 16 kHz PCM -> MFCC (12 cepstral coefficients, c1..c12), DTW matching,
 * speaker voice vectors and energy based segment trimming.
 *
 * No Android or third-party dependencies, so it is fully unit-testable on a desktop JVM.
 */
public final class AudioDsp {

    public static final int SAMPLE_RATE = 16000;
    public static final int FRAME_LEN = 400;      // 25 ms
    public static final int HOP = 160;            // 10 ms
    public static final int FFT_SIZE = 512;
    public static final int NUM_MEL = 26;
    public static final int NUM_MFCC = 13;
    public static final int NUM_CEPS = 12;        // c1..c12 (c0 / loudness is dropped)
    public static final int VOICE_DIMS = NUM_CEPS * 3; // mean + std + delta-mean

    private static final double[] HAMMING = new double[FRAME_LEN];
    private static final double[][] MEL_WEIGHTS = new double[NUM_MEL][FFT_SIZE / 2 + 1];
    private static final double[][] DCT = new double[NUM_MFCC][NUM_MEL];

    static {
        for (int i = 0; i < FRAME_LEN; i++) {
            HAMMING[i] = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / (FRAME_LEN - 1));
        }
        double fMin = 80.0;
        double fMax = 7600.0;
        double melMin = hzToMel(fMin);
        double melMax = hzToMel(fMax);
        double[] centers = new double[NUM_MEL + 2];
        for (int i = 0; i < centers.length; i++) {
            centers[i] = melToHz(melMin + (melMax - melMin) * i / (centers.length - 1));
        }
        for (int m = 0; m < NUM_MEL; m++) {
            double left = centers[m];
            double center = centers[m + 1];
            double right = centers[m + 2];
            for (int k = 1; k <= FFT_SIZE / 2; k++) {
                double f = (double) k * SAMPLE_RATE / FFT_SIZE;
                if (f > left && f < right) {
                    double w = (f <= center) ? (f - left) / (center - left) : (right - f) / (right - center);
                    MEL_WEIGHTS[m][k] = w;
                }
            }
        }
        for (int i = 0; i < NUM_MFCC; i++) {
            double norm = (i == 0) ? Math.sqrt(1.0 / NUM_MEL) : Math.sqrt(2.0 / NUM_MEL);
            for (int j = 0; j < NUM_MEL; j++) {
                DCT[i][j] = norm * Math.cos(Math.PI * i * (j + 0.5) / NUM_MEL);
            }
        }
    }

    private AudioDsp() {
    }

    private static double hzToMel(double hz) {
        return 2595.0 * Math.log10(1.0 + hz / 700.0);
    }

    private static double melToHz(double mel) {
        return 700.0 * (Math.pow(10.0, mel / 2595.0) - 1.0);
    }

    /**
     * Extracts MFCC frames (c1..c12) from pcm[startSample, endSample).
     * Returns an array of frames; each frame has NUM_CEPS floats.
     */
    public static float[][] extractMfcc(short[] pcm, int startSample, int endSample) {
        if (pcm == null) {
            return new float[0][];
        }
        int start = Math.max(0, Math.min(pcm.length, startSample));
        int end = Math.max(start, Math.min(pcm.length, endSample));
        int len = end - start;
        if (len < FRAME_LEN) {
            return new float[0][];
        }
        int count = 1 + (len - FRAME_LEN) / HOP;
        float[][] out = new float[count][NUM_CEPS];
        double[] re = new double[FFT_SIZE];
        double[] im = new double[FFT_SIZE];
        double[] power = new double[FFT_SIZE / 2 + 1];
        double[] logMel = new double[NUM_MEL];
        double[] cep = new double[NUM_MFCC];
        for (int f = 0; f < count; f++) {
            int offset = start + f * HOP;
            // Clear FFT buffers
            for (int i = 0; i < FFT_SIZE; i++) {
                re[i] = 0.0;
                im[i] = 0.0;
            }
            // Pre-emphasis + Hamming window
            for (int n = 0; n < FRAME_LEN; n++) {
                int idx = offset + n;
                double cur = pcm[idx];
                double prev = (idx > 0) ? pcm[idx - 1] : 0.0;
                double x = (cur - 0.97 * prev) * HAMMING[n];
                re[n] = x;
            }
            fft(re, im);
            for (int k = 0; k <= FFT_SIZE / 2; k++) {
                power[k] = re[k] * re[k] + im[k] * im[k];
            }
            for (int m = 0; m < NUM_MEL; m++) {
                double e = 0.0;
                double[] weights = MEL_WEIGHTS[m];
                for (int k = 1; k <= FFT_SIZE / 2; k++) {
                    if (weights[k] != 0.0) {
                        e += weights[k] * power[k];
                    }
                }
                logMel[m] = Math.log(Math.max(e, 1e-9));
            }
            for (int i = 0; i < NUM_MFCC; i++) {
                double sum = 0.0;
                double[] row = DCT[i];
                for (int m = 0; m < NUM_MEL; m++) {
                    sum += row[m] * logMel[m];
                }
                cep[i] = sum;
            }
            float[] frame = out[f];
            for (int i = 1; i < NUM_MFCC; i++) {
                frame[i - 1] = (float) cep[i];
            }
        }
        return out;
    }

    /** In-place iterative radix-2 FFT (size must be a power of two). */
    public static void fft(double[] re, double[] im) {
        int n = re.length;
        int j = 0;
        for (int i = 1; i < n; i++) {
            int bit = n >> 1;
            while ((j & bit) != 0) {
                j ^= bit;
                bit >>= 1;
            }
            j ^= bit;
            if (i < j) {
                double tr = re[i];
                re[i] = re[j];
                re[j] = tr;
                double ti = im[i];
                im[i] = im[j];
                im[j] = ti;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2.0 * Math.PI / len;
            double wLenRe = Math.cos(ang);
            double wLenIm = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double wRe = 1.0;
                double wIm = 0.0;
                int half = len >> 1;
                for (int k = 0; k < half; k++) {
                    int u = i + k;
                    int v = u + half;
                    double vr = re[v] * wRe - im[v] * wIm;
                    double vi = re[v] * wIm + im[v] * wRe;
                    re[v] = re[u] - vr;
                    im[v] = im[u] - vi;
                    re[u] += vr;
                    im[u] += vi;
                    double nextRe = wRe * wLenRe - wIm * wLenIm;
                    wIm = wRe * wLenIm + wIm * wLenRe;
                    wRe = nextRe;
                }
            }
        }
    }

    /** Euclidean distance between two MFCC frames. */
    public static float frameDistance(float[] a, float[] b) {
        float sum = 0f;
        for (int i = 0; i < a.length; i++) {
            float d = a[i] - b[i];
            sum += d * d;
        }
        return (float) Math.sqrt(sum);
    }

    /** RMS distance between two same-sized vectors (used for speaker voice vectors). */
    public static float vecDistance(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0) {
            return 999f;
        }
        double sum = 0.0;
        for (int i = 0; i < a.length; i++) {
            double d = a[i] - b[i];
            sum += d * d;
        }
        return (float) Math.sqrt(sum / a.length);
    }

    /** Result of matching a template against a longer frame sequence. */
    public static class DtwResult {
        public float distance = Float.MAX_VALUE; // normalized by template frame count
        public int startFrame = 0;
        public int endFrame = 0;
    }

    /**
     * Subsequence DTW: finds the best contiguous match of `template` inside `seq`.
     * The template may start and end anywhere in seq.
     */
    public static DtwResult dtwSubsequence(float[][] template, float[][] seq) {
        DtwResult res = new DtwResult();
        if (template == null || seq == null) {
            return res;
        }
        int n = template.length;
        int m = seq.length;
        if (n == 0 || m == 0) {
            return res;
        }
        final float inf = Float.MAX_VALUE / 4f;
        float[][] dp = new float[n + 1][m + 1];
        for (int j = 0; j <= m; j++) {
            dp[0][j] = 0f; // can start at any position in seq
        }
        for (int i = 1; i <= n; i++) {
            dp[i][0] = inf;
        }
        for (int i = 1; i <= n; i++) {
            float[] prevRow = dp[i - 1];
            float[] row = dp[i];
            float[] t = template[i - 1];
            for (int j = 1; j <= m; j++) {
                float cost = frameDistance(t, seq[j - 1]);
                float best = prevRow[j - 1];
                if (prevRow[j] < best) {
                    best = prevRow[j];
                }
                if (row[j - 1] < best) {
                    best = row[j - 1];
                }
                row[j] = cost + best;
            }
        }
        int bestJ = 1;
        float bestVal = dp[n][1];
        for (int j = 2; j <= m; j++) {
            if (dp[n][j] < bestVal) {
                bestVal = dp[n][j];
                bestJ = j;
            }
        }
        res.distance = bestVal / n;
        res.endFrame = Math.max(0, Math.min(m - 1, bestJ - 1));
        // Backtrack to find where the match started in seq.
        int i = n;
        int j = bestJ;
        int start = bestJ - 1;
        int guard = 0;
        while (i > 0 && guard++ < n + m + 5) {
            start = Math.max(0, j - 1);
            float diag = (i >= 1 && j >= 1) ? dp[i - 1][j - 1] : inf;
            float up = (i >= 1) ? dp[i - 1][j] : inf;
            float left = (j >= 1) ? dp[i][j - 1] : inf;
            if (diag <= up && diag <= left) {
                i--;
                j--;
            } else if (up <= left) {
                i--;
            } else {
                j--;
            }
        }
        if (start < 0) {
            start = 0;
        }
        if (start > res.endFrame) {
            start = res.endFrame;
        }
        res.startFrame = start;
        return res;
    }

    /**
     * Speaker-ish voice vector from frames [from, toExclusive): mean(c1..c12),
     * standard deviation(c1..c12), mean(delta c1..c12) => 36 floats.
     */
    public static float[] voiceVector(float[][] seq, int from, int toExclusive) {
        if (seq == null || seq.length == 0) {
            return null;
        }
        int start = Math.max(0, from);
        int end = Math.min(seq.length, toExclusive);
        if (end <= start) {
            return null;
        }
        int dims = seq[0].length;
        int n = end - start;
        double[] mean = new double[dims];
        double[] sq = new double[dims];
        double[] delta = new double[dims];
        for (int t = start; t < end; t++) {
            float[] cur = seq[t];
            float[] prev = (t > 0) ? seq[t - 1] : cur;
            float[] next = (t + 1 < seq.length) ? seq[t + 1] : cur;
            for (int d = 0; d < dims; d++) {
                double v = cur[d];
                mean[d] += v;
                sq[d] += v * v;
                delta[d] += (next[d] - prev[d]) * 0.5;
            }
        }
        float[] out = new float[dims * 3];
        for (int d = 0; d < dims; d++) {
            double mu = mean[d] / n;
            double var = Math.max(0.0, sq[d] / n - mu * mu);
            out[d] = (float) mu;
            out[dims + d] = (float) Math.sqrt(var);
            out[2 * dims + d] = (float) (delta[d] / n);
        }
        return out;
    }

    /** RMS amplitude of pcm[start, start+len). */
    public static double rms(short[] pcm, int start, int len) {
        if (pcm == null || len <= 0) {
            return 0.0;
        }
        int s = Math.max(0, start);
        int e = Math.min(pcm.length, start + len);
        if (e <= s) {
            return 0.0;
        }
        double sum = 0.0;
        for (int i = s; i < e; i++) {
            double v = pcm[i];
            sum += v * v;
        }
        return Math.sqrt(sum / (e - s));
    }

    /**
     * Trims leading/trailing silence using a 10 ms energy envelope.
     * Returns {startSample, endSample} (end exclusive); start >= end means "no speech".
     */
    public static int[] trimSpeech(short[] pcm, int start, int endExclusive) {
        if (pcm == null) {
            return new int[]{0, 0};
        }
        int s = Math.max(0, start);
        int e = Math.min(pcm.length, endExclusive);
        int energyHop = HOP;
        if (e - s < energyHop * 4) {
            return new int[]{0, 0};
        }
        int frames = (e - s) / energyHop;
        double[] rmsVals = new double[frames];
        double peak = 0.0;
        for (int f = 0; f < frames; f++) {
            double r = rms(pcm, s + f * energyHop, energyHop);
            rmsVals[f] = r;
            if (r > peak) {
                peak = r;
            }
        }
        if (peak < 220.0) {
            return new int[]{0, 0};
        }
        double th = Math.max(260.0, peak * 0.10);
        int first = -1;
        int last = -1;
        for (int f = 0; f < frames; f++) {
            if (rmsVals[f] >= th) {
                if (first < 0) {
                    first = f;
                }
                last = f;
            }
        }
        if (first < 0) {
            return new int[]{0, 0};
        }
        int margin = (int) (0.07 * SAMPLE_RATE);
        int outStart = Math.max(s, s + first * energyHop - margin);
        int outEnd = Math.min(e, s + (last + 1) * energyHop + margin);
        return new int[]{outStart, outEnd};
    }
}
