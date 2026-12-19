package ir.hamyar.assistant;

import java.util.ArrayList;
import java.util.List;

/**
 * Trained wake-word model: a few MFCC templates of the owner saying «همیار»,
 * a calibrated template-spread (baseDist) and the owner's speaker voice vector.
 * Pure Java so it can be unit-tested on a JVM.
 */
public final class WakeModel {

    public float[][][] templates = new float[0][][];
    public float[] voiceMean;
    public float voiceD0 = 0.2f;
    public float baseDist = 0.4f;
    public int sampleCount = 0;
    public long createdAt = 0L;

    public static WakeModel train(List<float[][]> sequences) {
        if (sequences == null || sequences.size() < 2) {
            throw new IllegalArgumentException("حداقل دو نمونه برای آموزش لازم است.");
        }
        WakeModel model = new WakeModel();
        model.sampleCount = sequences.size();
        model.createdAt = System.currentTimeMillis();
        model.templates = new float[sequences.size()][][];
        for (int i = 0; i < sequences.size(); i++) {
            model.templates[i] = sequences.get(i);
        }

        // Template spread: average pairwise DTW distance between the owner's own samples.
        double sum = 0.0;
        int pairs = 0;
        for (int i = 0; i < model.templates.length; i++) {
            for (int j = i + 1; j < model.templates.length; j++) {
                AudioDsp.DtwResult d1 = AudioDsp.dtwSubsequence(model.templates[i], model.templates[j]);
                AudioDsp.DtwResult d2 = AudioDsp.dtwSubsequence(model.templates[j], model.templates[i]);
                if (d1.distance < Float.MAX_VALUE / 2 && d2.distance < Float.MAX_VALUE / 2) {
                    sum += 0.5 * (d1.distance + d2.distance);
                    pairs++;
                }
            }
        }
        float spread = pairs > 0 ? (float) (sum / pairs) : 0.4f;
        model.baseDist = Math.max(0.25f, Math.min(3.0f, spread));

        // Speaker model: mean voice vector + typical within-speaker spread.
        List<float[]> vectors = new ArrayList<>();
        int dims = 0;
        for (float[][] seq : model.templates) {
            float[] v = AudioDsp.voiceVector(seq, 0, seq.length);
            if (v != null) {
                vectors.add(v);
                dims = v.length;
            }
        }
        if (!vectors.isEmpty() && dims > 0) {
            float[] mean = new float[dims];
            for (float[] v : vectors) {
                for (int d = 0; d < dims; d++) {
                    mean[d] += v[d];
                }
            }
            for (int d = 0; d < dims; d++) {
                mean[d] /= vectors.size();
            }
            double spreadSum = 0.0;
            for (float[] v : vectors) {
                spreadSum += AudioDsp.vecDistance(v, mean);
            }
            float d0 = vectors.size() > 1 ? (float) (spreadSum / vectors.size()) : 0.2f;
            model.voiceMean = mean;
            model.voiceD0 = Math.max(0.12f, Math.min(1.5f, d0));
        }
        return model;
    }

    public int totalFrames() {
        int n = 0;
        if (templates != null) {
            for (float[][] t : templates) {
                n += (t == null ? 0 : t.length);
            }
        }
        return n;
    }
}
