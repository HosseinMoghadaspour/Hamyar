package ir.hamyar.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Persists the trained wake-word model in the app's private files directory. */
public final class WakeModelStore {

    private static final String FILE_NAME = "wake_model.json";

    private WakeModelStore() {
    }

    public static File file(Context context) {
        return fileFor(context, FILE_NAME);
    }

    public static File fileFor(Context context, String fileName) {
        return new File(context.getApplicationContext().getFilesDir(), fileName);
    }

    public static boolean exists(Context context) {
        return existsNamed(context, FILE_NAME);
    }

    public static boolean existsNamed(Context context, String fileName) {
        File f = fileFor(context, fileName);
        return f.exists() && f.length() > 20;
    }

    public static long lastModified(Context context) {
        File f = file(context);
        return f.exists() ? f.lastModified() : 0L;
    }

    public static void delete(Context context) {
        //noinspection ResultOfMethodCallIgnored
        file(context).delete();
    }

    public static void save(Context context, WakeModel model) throws Exception {
        saveNamed(context, FILE_NAME, model);
    }

    public static void saveNamed(Context context, String fileName, WakeModel model) throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("sampleCount", model.sampleCount);
        root.put("createdAt", model.createdAt);
        root.put("baseDist", model.baseDist);
        root.put("voiceD0", model.voiceD0);

        JSONArray templates = new JSONArray();
        for (float[][] t : model.templates) {
            JSONObject to = new JSONObject();
            to.put("frames", t.length);
            JSONArray data = new JSONArray();
            for (float[] frame : t) {
                for (float v : frame) {
                    data.put((double) v);
                }
            }
            to.put("data", data);
            templates.put(to);
        }
        root.put("templates", templates);

        JSONArray voice = new JSONArray();
        if (model.voiceMean != null) {
            for (float v : model.voiceMean) {
                voice.put((double) v);
            }
        }
        root.put("voiceMean", voice);

        File target = fileFor(context, fileName);
        File tmp = new File(target.getParentFile(), fileName + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            fos.flush();
        } finally {
            fos.close();
        }
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (!tmp.renameTo(target)) {
            throw new java.io.IOException("ذخیره‌ی مدل بیدارباش ممکن نشد.");
        }
    }

    public static WakeModel load(Context context) {
        return loadNamed(context, FILE_NAME);
    }

    public static WakeModel loadNamed(Context context, String fileName) {
        if (!existsNamed(context, fileName)) {
            return null;
        }
        try {
            File modelFile = fileFor(context, fileName);
            byte[] buf = new byte[(int) modelFile.length()];
            java.io.FileInputStream fis = new java.io.FileInputStream(modelFile);
            try {
                int off = 0;
                while (off < buf.length) {
                    int n = fis.read(buf, off, buf.length - off);
                    if (n < 0) {
                        break;
                    }
                    off += n;
                }
            } finally {
                fis.close();
            }
            JSONObject root = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            WakeModel model = new WakeModel();
            model.sampleCount = root.optInt("sampleCount", 0);
            model.createdAt = root.optLong("createdAt", 0L);
            model.baseDist = (float) root.optDouble("baseDist", 0.4);
            model.voiceD0 = (float) root.optDouble("voiceD0", 0.2);

            JSONArray templates = root.optJSONArray("templates");
            if (templates == null || templates.length() == 0) {
                return null;
            }
            model.templates = new float[templates.length()][][];
            for (int i = 0; i < templates.length(); i++) {
                JSONObject to = templates.optJSONObject(i);
                if (to == null) {
                    return null;
                }
                int frames = to.optInt("frames", 0);
                JSONArray data = to.optJSONArray("data");
                if (frames <= 0 || data == null || data.length() != frames * AudioDsp.NUM_CEPS) {
                    return null;
                }
                float[][] seq = new float[frames][AudioDsp.NUM_CEPS];
                for (int f = 0; f < frames; f++) {
                    for (int c = 0; c < AudioDsp.NUM_CEPS; c++) {
                        seq[f][c] = (float) data.optDouble(f * AudioDsp.NUM_CEPS + c, 0.0);
                    }
                }
                model.templates[i] = seq;
            }

            JSONArray voice = root.optJSONArray("voiceMean");
            if (voice == null || voice.length() != AudioDsp.VOICE_DIMS) {
                return null;
            }
            model.voiceMean = new float[AudioDsp.VOICE_DIMS];
            for (int i = 0; i < model.voiceMean.length; i++) {
                model.voiceMean[i] = (float) voice.optDouble(i, 0.0);
            }
            return model;
        } catch (Exception e) {
            return null;
        }
    }
}
