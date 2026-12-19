package ir.hamyar.assistant;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Tiny SQLite store for chat history. */
public class ChatStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "hamyar.db";
    private static final int DB_VERSION = 3;
    private static final int MAX_ROWS = 400;

    /** A short voice note saved by the assistant ("یادداشت کن..."). */
    public static class Note {
        public long id;
        public String text;
        public long createdAt;
    }

    /** A long-term memory/fact the assistant keeps about the user. */
    public static class Memory {
        public long id;
        public String content;
        public String category;
        public long createdAt;
    }

    public ChatStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE messages ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "role TEXT NOT NULL, "
                + "content TEXT NOT NULL, "
                + "kind TEXT NOT NULL DEFAULT 'info', "
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS notes ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "text TEXT NOT NULL, "
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS memories ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "content TEXT NOT NULL, "
                + "category TEXT NOT NULL DEFAULT 'general', "
                + "created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Never drop chat history on upgrade; only add new tables.
        if (oldVersion < 2) {
            db.execSQL("CREATE TABLE IF NOT EXISTS notes ("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "text TEXT NOT NULL, "
                    + "created_at INTEGER NOT NULL)");
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE TABLE IF NOT EXISTS memories ("
                    + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "content TEXT NOT NULL, "
                    + "category TEXT NOT NULL DEFAULT 'general', "
                    + "created_at INTEGER NOT NULL, "
                    + "updated_at INTEGER NOT NULL)");
        }
    }

    public synchronized long insert(Message m) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put("role", m.role);
        cv.put("content", m.content);
        cv.put("kind", m.kind == null ? "info" : m.kind);
        cv.put("created_at", m.createdAt);
        long id = db.insert("messages", null, cv);
        m.id = id;
        trim(db);
        return id;
    }

    private void trim(SQLiteDatabase db) {
        try {
            db.execSQL("DELETE FROM messages WHERE _id NOT IN "
                    + "(SELECT _id FROM messages ORDER BY _id DESC LIMIT " + MAX_ROWS + ")");
        } catch (Exception ignored) {
        }
    }

    public synchronized List<Message> all() {
        List<Message> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = null;
        try {
            c = db.query("messages", new String[]{"_id", "role", "content", "kind", "created_at"},
                    null, null, null, null, "_id ASC");
            while (c.moveToNext()) {
                out.add(new Message(c.getLong(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getLong(4)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    /** Last N user/assistant messages (events excluded), oldest first. */
    public synchronized List<Message> modelHistory(int limit) {
        List<Message> out = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = null;
        try {
            c = db.query("messages", new String[]{"_id", "role", "content", "kind", "created_at"},
                    "role IN (?, ?)", new String[]{Message.ROLE_USER, Message.ROLE_ASSISTANT},
                    null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                out.add(0, new Message(c.getLong(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getLong(4)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized void clear() {
        try {
            getWritableDatabase().delete("messages", null, null);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Voice notes (used by the add_note / list_notes / clear_notes tools)
    // ------------------------------------------------------------------

    public synchronized long addNote(String text) {
        ContentValues cv = new ContentValues();
        cv.put("text", text);
        cv.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("notes", null, cv);
    }

    /** Returns the most recent notes (up to limit), oldest first. */
    public synchronized List<Note> listNotes(int limit) {
        List<Note> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("notes", new String[]{"_id", "text", "created_at"},
                    null, null, null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                Note n = new Note();
                n.id = c.getLong(0);
                n.text = c.getString(1);
                n.createdAt = c.getLong(2);
                out.add(0, n);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized int countNotes() {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM notes", null);
            if (c.moveToFirst()) {
                return c.getInt(0);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return 0;
    }

    public synchronized int clearNotes() {
        try {
            return getWritableDatabase().delete("notes", null, null);
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // Long-term memories ("اسم من رضاست"، "مامانم مریمه"، علاقه‌ها و ترجیحات)
    // ------------------------------------------------------------------

    public synchronized long saveMemory(String content, String category) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return -1;
        }
        if (text.length() > 300) {
            text = text.substring(0, 300).trim();
        }
        String cat = category == null || category.trim().isEmpty() ? "general" : category.trim();
        if (cat.length() > 30) {
            cat = cat.substring(0, 30);
        }
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        Cursor c = null;
        try {
            c = db.query("memories", new String[]{"_id"}, "content = ?", new String[]{text}, null, null, null, "1");
            if (c.moveToFirst()) {
                long id = c.getLong(0);
                ContentValues cv = new ContentValues();
                cv.put("category", cat);
                cv.put("updated_at", now);
                db.update("memories", cv, "_id = ?", new String[]{String.valueOf(id)});
                return id;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        ContentValues cv = new ContentValues();
        cv.put("content", text);
        cv.put("category", cat);
        cv.put("created_at", now);
        cv.put("updated_at", now);
        long id = db.insert("memories", null, cv);
        trimMemories(db);
        return id;
    }

    private void trimMemories(SQLiteDatabase db) {
        try {
            db.execSQL("DELETE FROM memories WHERE _id NOT IN "
                    + "(SELECT _id FROM memories ORDER BY updated_at DESC LIMIT 80)");
        } catch (Exception ignored) {
        }
    }

    /** Most recently updated memories first. */
    public synchronized List<Memory> listMemories(int limit) {
        List<Memory> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("memories",
                    new String[]{"_id", "content", "category", "created_at"},
                    null, null, null, null, "updated_at DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                Memory m = new Memory();
                m.id = c.getLong(0);
                m.content = c.getString(1);
                m.category = c.getString(2);
                m.createdAt = c.getLong(3);
                out.add(m);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized int countMemories() {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM memories", null);
            if (c.moveToFirst()) {
                return c.getInt(0);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return 0;
    }

    /** Deletes memories whose content/category contains the given text. Returns deleted count. */
    public synchronized int forgetMemories(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return 0;
        }
        try {
            String like = "%" + q + "%";
            return getWritableDatabase().delete("memories", "content LIKE ? OR category LIKE ?", new String[]{like, like});
        } catch (Exception e) {
            return 0;
        }
    }

    public synchronized int clearMemories() {
        try {
            return getWritableDatabase().delete("memories", null, null);
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // History search ("چی گفتم درباره‌ی ...")
    // ------------------------------------------------------------------

    public synchronized List<Message> searchMessages(String query, int limit) {
        List<Message> out = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return out;
        }
        Cursor c = null;
        try {
            String like = "%" + q + "%";
            c = getReadableDatabase().query("messages",
                    new String[]{"_id", "role", "content", "kind", "created_at"},
                    "role IN (?, ?) AND content LIKE ?",
                    new String[]{Message.ROLE_USER, Message.ROLE_ASSISTANT, like},
                    null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                out.add(0, new Message(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }
}
