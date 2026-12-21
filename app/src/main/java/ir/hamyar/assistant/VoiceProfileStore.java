package ir.hamyar.assistant;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Stores additional family voice profiles (each with its own wake model and permission role). */
public final class VoiceProfileStore {

    public static class Profile {
        public long id;
        public String name = "";
        public String role = "family"; // "family" (full access) or "child" (restricted)
        public String file = "";
        public String wakeWord = "";
    }

    private static final String META_FILE = "voice_profiles.json";

    private VoiceProfileStore() {
    }

    private static File metaFile(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), META_FILE);
    }

    public static synchronized List<Profile> list(Context context) {
        List<Profile> out = new ArrayList<>();
        File f = metaFile(context);
        if (!f.exists()) {
            return out;
        }
        try {
            byte[] buf = new byte[(int) f.length()];
            FileInputStream fis = new FileInputStream(f);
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
            JSONArray arr = new JSONArray(new String(buf, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Profile p = new Profile();
                p.id = o.optLong("id", 0L);
                p.name = o.optString("name", "");
                p.role = o.optString("role", "family");
                p.file = o.optString("file", "");
                p.wakeWord = o.optString("wake_word", "");
                if (p.id > 0 && !p.file.isEmpty()) {
                    out.add(p);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveMeta(Context context, List<Profile> profiles) {
        try {
            JSONArray arr = new JSONArray();
            for (Profile p : profiles) {
                arr.put(new JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("role", p.role)
                        .put("file", p.file)
                        .put("wake_word", p.wakeWord));
            }
            File f = metaFile(context);
            File tmp = new File(f.getParentFile(), META_FILE + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } finally {
                fos.close();
            }
            if (f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(f);
        } catch (Exception ignored) {
        }
    }

    public static synchronized long addProfile(Context context, String name, String role,
                                               WakeModel model, String wakeWord) throws Exception {
        long id = System.currentTimeMillis();
        String file = "wake_profile_" + id + ".json";
        WakeModelStore.saveNamed(context, file, model);
        Profile p = new Profile();
        p.id = id;
        p.name = name == null || name.trim().isEmpty() ? "عضو خانواده" : name.trim();
        p.role = "child".equals(role) ? "child" : "family";
        p.file = file;
        p.wakeWord = wakeWord == null ? "" : wakeWord;
        List<Profile> list = list(context);
        list.add(p);
        saveMeta(context, list);
        return id;
    }

    public static synchronized void removeProfile(Context context, long id) {
        List<Profile> list = list(context);
        List<Profile> keep = new ArrayList<>();
        for (Profile p : list) {
            if (p.id == id) {
                try {
                    //noinspection ResultOfMethodCallIgnored
                    WakeModelStore.fileFor(context, p.file).delete();
                } catch (Exception ignored) {
                }
            } else {
                keep.add(p);
            }
        }
        saveMeta(context, keep);
    }

    public static synchronized void clear(Context context) {
        for (Profile p : list(context)) {
            try {
                //noinspection ResultOfMethodCallIgnored
                WakeModelStore.fileFor(context, p.file).delete();
            } catch (Exception ignored) {
            }
        }
        saveMeta(context, new ArrayList<Profile>());
    }
}
