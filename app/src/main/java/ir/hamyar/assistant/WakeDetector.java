package ir.hamyar.assistant;

/**
 * Evaluates a recorded speech segment against a trained WakeModel:
 * 1) DTW match against the owner's «همیار» templates (word match)
 * 2) voice-vector similarity against the owner's voice model (speaker match)
 * Both must pass for a wake event when owner-only mode is enabled.
 */
public final class WakeDetector {

    private WakeDetector() {
    }

    public static class Result {
        public boolean wordMatched = false;
        public boolean accepted = false;
        public float distance = 0f;
        public float wordScore = 0f;     // 0..100
        public float speakerScore = 0f;  // 0..100
        public String reason = "";       // ok | word | speaker | too_short | no_model
    }

    /** Maps the 1..10 sensitivity slider to the DTW threshold multiplier (strict .. loose). */
    public static float sensitivityToFactor(int sensitivity) {
        int s = Math.max(1, Math.min(10, sensitivity));
        return 1.35f + (s - 1) * (2.80f - 1.35f) / 9f;
    }

    public static Result evaluate(WakeModel model, short[] segment, int sensitivity,
                                  float speakerThresholdPercent, boolean ownerOnly) {
        Result r = new Result();
        if (model == null || model.templates == null || model.templates.length == 0
                || model.voiceMean == null || segment == null) {
            r.reason = "no_model";
            return r;
        }
        int[] trim = AudioDsp.trimSpeech(segment, 0, segment.length);
        if (trim[1] - trim[0] < AudioDsp.FRAME_LEN * 2) {
            r.reason = "too_short";
            return r;
        }
        float[][] seq = AudioDsp.extractMfcc(segment, trim[0], trim[1]);
        if (seq.length < 12) {
            r.reason = "too_short";
            return r;
        }

        float bestDist = Float.MAX_VALUE;
        int bestStart = 0;
        int bestEnd = seq.length - 1;
        for (float[][] template : model.templates) {
            if (template == null || template.length == 0) {
                continue;
            }
            AudioDsp.DtwResult dr = AudioDsp.dtwSubsequence(template, seq);
            if (dr.distance < bestDist) {
                bestDist = dr.distance;
                bestStart = dr.startFrame;
                bestEnd = dr.endFrame;
            }
        }
        if (bestDist == Float.MAX_VALUE) {
            r.reason = "no_model";
            return r;
        }

        r.distance = bestDist;
        float base = Math.max(0.05f, model.baseDist);
        float threshold = base * sensitivityToFactor(sensitivity);
        r.wordMatched = bestDist <= threshold;

        double wordRatio = bestDist / base;
        double wScore = 100.0 * Math.exp(-0.7 * Math.max(0.0, wordRatio - 1.0));
        r.wordScore = (float) Math.max(0.0, Math.min(100.0, wScore));

        // Speaker verification on the DTW-matched part of the segment.
        int sf = Math.max(0, bestStart);
        int se = Math.min(seq.length, bestEnd + 1);
        if (se - sf < 12) {
            sf = 0;
            se = seq.length;
        }
        float[] voiceVec = AudioDsp.voiceVector(seq, sf, se);
        if (voiceVec != null && model.voiceMean != null && model.voiceMean.length == voiceVec.length) {
            float d = AudioDsp.vecDistance(voiceVec, model.voiceMean);
            double ratio = d / Math.max(0.10f, model.voiceD0);
            double sScore = 100.0 * Math.exp(-0.65 * Math.max(0.0, ratio - 1.0));
            r.speakerScore = (float) Math.max(0.0, Math.min(100.0, sScore));
        } else {
            r.speakerScore = 0f;
        }

        boolean speakerOk = !ownerOnly || r.speakerScore >= speakerThresholdPercent;
        r.accepted = r.wordMatched && speakerOk;
        if (r.accepted) {
            r.reason = "ok";
        } else if (!r.wordMatched) {
            r.reason = "word";
        } else {
            r.reason = "speaker";
        }
        return r;
    }
}
