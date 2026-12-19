import ir.hamyar.assistant.AudioDsp;
import ir.hamyar.assistant.SpeechSegmenter;
import ir.hamyar.assistant.WakeDetector;
import ir.hamyar.assistant.WakeModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * JVM tests for the offline wake-word DSP pipeline using synthetic "word" signals.
 * (Synthetic audio cannot replace testing with a real voice on the phone, but it
 * verifies MFCC/DTW/segmenter/speaker-math behave sensibly and never produce NaN.)
 */
public class WakeDspTest {

    private static int checks = 0;

    private static void check(String name, boolean cond) {
        if (!cond) {
            throw new AssertionError("FAILED: " + name);
        }
        checks++;
    }

    /**
     * Synthesizes a short "word" with a time-varying f0 contour shaped by three formants.
     */
    private static short[] makeWord(double wordSec, double f0Start, double f0Mid, double f0End,
                                    double f1, double f2, double f3, double targetRms, long seed) {
        int pre = 4800;                    // 300 ms silence
        int post = 8800;                   // 550 ms silence
        int n = (int) (wordSec * AudioDsp.SAMPLE_RATE);
        double[] sig = new double[n];
        double phase = 0.0;
        for (int i = 0; i < n; i++) {
            double t = i / (double) n;
            double f0 = (t < 0.5) ? f0Start + (f0Mid - f0Start) * (t / 0.5)
                    : f0Mid + (f0End - f0Mid) * ((t - 0.5) / 0.5);
            phase += 2.0 * Math.PI * f0 / AudioDsp.SAMPLE_RATE;
            double env = Math.sin(Math.PI * t);
            env = env * env;
            double s = 0.0;
            for (int h = 1; h <= 30; h++) {
                double freq = f0 * h;
                if (freq > 7600) {
                    break;
                }
                double w = gauss(freq, f1, 260) + 0.65 * gauss(freq, f2, 360)
                        + 0.30 * gauss(freq, f3, 520) + 0.04;
                s += w * Math.sin(phase * h + h * 0.37);
            }
            sig[i] = s * env;
        }
        // normalize voiced part to targetRms
        double sum = 0.0;
        for (double v : sig) {
            sum += v * v;
        }
        double rms = Math.sqrt(sum / Math.max(1, n));
        double scale = targetRms / Math.max(1e-9, rms);
        short[] out = new short[pre + n + post];
        Random rnd = new Random(seed);
        for (int i = 0; i < out.length; i++) {
            double v = 0.0;
            if (i >= pre && i < pre + n) {
                v = sig[i - pre] * scale;
            }
            v += (rnd.nextDouble() - 0.5) * 18.0; // tiny room/mic noise floor
            int iv = (int) Math.round(v);
            if (iv > 32767) {
                iv = 32767;
            }
            if (iv < -32768) {
                iv = -32768;
            }
            out[i] = (short) iv;
        }
        return out;
    }

    private static double gauss(double x, double mu, double sigma) {
        double d = (x - mu) / sigma;
        return Math.exp(-0.5 * d * d);
    }

    private static float[][] makeTemplate(short[] pcm) {
        int[] trim = AudioDsp.trimSpeech(pcm, 0, pcm.length);
        check("trim finds speech", trim[1] - trim[0] > 4000);
        float[][] frames = AudioDsp.extractMfcc(pcm, trim[0], trim[1]);
        check("mfcc frames extracted", frames.length >= 25 && frames.length <= 190);
        for (float[] fr : frames) {
            for (float v : fr) {
                check("mfcc finite", !Float.isNaN(v) && !Float.isInfinite(v));
            }
        }
        return frames;
    }

    public static void main(String[] args) {
        // 1) Basic FFT: a pure cosine bin should concentrate energy in that bin.
        double[] re = new double[512];
        double[] im = new double[512];
        int bin = 20;
        for (int i = 0; i < 512; i++) {
            re[i] = Math.cos(2 * Math.PI * bin * i / 512.0);
        }
        AudioDsp.fft(re, im);
        double magBin = Math.hypot(re[bin], im[bin]);
        double magOther = Math.hypot(re[bin + 3], im[bin + 3]);
        check("fft peak at expected bin", magBin > 100.0 && magBin > magOther * 20);

        // 2) Owner samples (slight pronunciation jitter)
        double[] f0j = {0.97, 1.0, 1.03, 1.01};
        double[] dur = {0.68, 0.72, 0.70, 0.75};
        List<float[][]> seqs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            short[] w = makeWord(dur[i], 180 * f0j[i], 235 * f0j[i], 195 * f0j[i],
                    700, 1800, 2800, 3200, 100 + i);
            seqs.add(makeTemplate(w));
        }
        WakeModel model = WakeModel.train(seqs);
        System.out.println("model: baseDist=" + model.baseDist + " voiceD0=" + model.voiceD0
                + " frames=" + model.totalFrames());
        check("baseDist sane", model.baseDist >= 0.25f && model.baseDist < 3.0f);
        check("voiceD0 sane", model.voiceD0 >= 0.12f && model.voiceD0 <= 1.5f);
        check("templates count", model.templates.length == 4);
        check("voice mean dims", model.voiceMean != null && model.voiceMean.length == AudioDsp.VOICE_DIMS);

        // 3) Same owner saying the word again (new jitter/duration/gain) -> accepted
        short[] ownerNew = makeWord(0.71, 183, 240, 198, 700, 1800, 2800, 2600, 777);
        WakeDetector.Result ok = WakeDetector.evaluate(model, ownerNew, 5, 55f, true);
        System.out.println("owner: accepted=" + ok.accepted + " word=" + ok.wordMatched
                + " wordScore=" + ok.wordScore + " speaker=" + ok.speakerScore
                + " dist=" + ok.distance + " reason=" + ok.reason);
        check("owner wake accepted", ok.accepted);
        check("owner word matched", ok.wordMatched);
        check("owner speaker score high", ok.speakerScore >= 55f);

        // 4) A different word (different timing + formants) -> not accepted
        short[] otherWord = makeWord(1.05, 140, 170, 130, 420, 1050, 2250, 3200, 202);
        WakeDetector.Result bad = WakeDetector.evaluate(model, otherWord, 5, 55f, true);
        System.out.println("otherWord: accepted=" + bad.accepted + " word=" + bad.wordMatched
                + " wordScore=" + bad.wordScore + " speaker=" + bad.speakerScore + " reason=" + bad.reason);
        check("different word rejected", !bad.accepted && !bad.wordMatched);

        // 5) Another "speaker" with a different timbre saying the same contour:
        //    whether rejected by word or speaker, it must not be accepted, and the
        //    owner's similarity must be strictly higher than the other speaker's.
        short[] otherSpeaker = makeWord(0.71, 180, 230, 190, 470, 1250, 2350, 2600, 303);
        WakeDetector.Result os = WakeDetector.evaluate(model, otherSpeaker, 5, 55f, true);
        System.out.println("otherSpeaker: accepted=" + os.accepted + " word=" + os.wordMatched
                + " wordScore=" + os.wordScore + " speaker=" + os.speakerScore + " reason=" + os.reason);
        check("other speaker rejected with owner-only", !os.accepted);
        check("owner voice scores higher than other speaker", ok.speakerScore > os.speakerScore);

        // 6) With owner-only OFF, a matching word with clean timing should pass word check.
        WakeDetector.Result noOwner = WakeDetector.evaluate(model, ownerNew, 5, 99.9f, false);
        check("owner-only off accepts word match", noOwner.accepted || !noOwner.wordMatched);

        // 7) Silence / very short clip -> rejected, no crash
        short[] silence = new short[16000];
        WakeDetector.Result sil = WakeDetector.evaluate(model, silence, 5, 55f, true);
        check("silence rejected", !sil.accepted);
        check("silence reason too_short", "too_short".equals(sil.reason));

        // 8) Sensitivity mapping is monotonic and in range
        float f1 = WakeDetector.sensitivityToFactor(1);
        float f5 = WakeDetector.sensitivityToFactor(5);
        float f10 = WakeDetector.sensitivityToFactor(10);
        check("sensitivity mapping", f1 < f5 && f5 < f10 && f1 >= 1.3f && f10 <= 2.85f);

        // 9) Speech segmenter: silence+word+silence yields exactly one segment
        SpeechSegmenter seg = new SpeechSegmenter();
        List<short[]> got = new ArrayList<>();
        // 300ms of quiet noise then the synthetic word (includes its own trailing 550ms silence)
        short[] noisy = new short[4800 + ownerNew.length];
        Random r = new Random(5);
        for (int i = 0; i < 4800; i++) {
            noisy[i] = (short) ((r.nextDouble() - 0.5) * 60);
        }
        System.arraycopy(ownerNew, 0, noisy, 4800, ownerNew.length);
        // pad another 600ms of quiet
        short[] pad = new short[9600];
        for (int i = 0; i < pad.length; i++) {
            pad[i] = (short) ((r.nextDouble() - 0.5) * 60);
        }
        short[] all = new short[noisy.length + pad.length];
        System.arraycopy(noisy, 0, all, 0, noisy.length);
        System.arraycopy(pad, 0, all, noisy.length, pad.length);
        for (int off = 0; off < all.length; off += 320) {
            int n = Math.min(320, all.length - off);
            short[] chunk = new short[n];
            System.arraycopy(all, off, chunk, 0, n);
            got.addAll(seg.feed(chunk, n));
        }
        System.out.println("segmenter emitted " + got.size() + " segment(s)"
                + (got.isEmpty() ? "" : " len=" + got.get(0).length));
        check("segmenter emits one segment", got.size() == 1);
        check("segment length plausible", got.get(0).length >= 9000 && got.get(0).length <= 51200);
        WakeDetector.Result segRes = WakeDetector.evaluate(model, got.get(0), 5, 55f, true);
        System.out.println("segment wake: accepted=" + segRes.accepted + " wordScore=" + segRes.wordScore
                + " speaker=" + segRes.speakerScore);
        check("segmented owner wake accepted", segRes.accepted);

        // 10) Pure noise should never emit a segment
        SpeechSegmenter seg2 = new SpeechSegmenter();
        Random r2 = new Random(9);
        int total = 0;
        for (int k = 0; k < 50; k++) {
            short[] chunk = new short[320];
            for (int i = 0; i < chunk.length; i++) {
                chunk[i] = (short) ((r2.nextDouble() - 0.5) * 500); // RMS ~ 144 < threshold
            }
            total += seg2.feed(chunk, chunk.length).size();
        }
        check("noise does not trigger segmenter", total == 0);

        System.out.println("ALL WAKE DSP TESTS PASSED (" + checks + " checks)");
    }
}
