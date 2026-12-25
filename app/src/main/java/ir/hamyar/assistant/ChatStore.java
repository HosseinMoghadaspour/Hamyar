package ir.hamyar.assistant;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Local SQLite store. Sensitive text columns are encrypted with Android Keystore (AES/GCM);
 * existing plaintext rows remain readable and migrate lazily. Supports multiple chats.
 */
public class ChatStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "hamyar.db";
    private static final int DB_VERSION = 8;
    private static final int MAX_ROWS = 400;

    public static class Note {
        public long id;
        public String text;
        public long createdAt;
    }

    public static class Memory {
        public long id;
        public String content;
        public String category;
        public long createdAt;
    }

    public static class Routine {
        public long id;
        public String name;
        public String triggerType;
        public String triggerValue;
        public String prompt;
        public boolean enabled;
        public long lastRun;
        public long createdAt;
    }

    public static class Macro {
        public long id;
        public String name;
        public String steps;
        public String stepsJson;
        public long createdAt;
    }

    public static class AlarmItem {
        public long id;
        public String kind;
        public String label;
        public long triggerAt;
        public boolean active;
        public long createdAt;
    }

    public static class ActionItem {
        public long id;
        public String tool;
        public String args;
        public boolean success;
        public String result;
        public long createdAt;
    }

    public static class JournalItem {
        public long id;
        public String content;
        public long createdAt;
    }

    public static class TaskItem {
        public long id;
        public String title;
        public long dueAt;
        public boolean done;
        public long createdAt;
    }

    public static class ChatItem {
        public long id;
        public String title;
        public long updatedAt;
        public boolean pinned;
        public int messageCount;
    }

    private final Context appContext;

    public ChatStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
        this.appContext = context.getApplicationContext();
    }

    private static String enc(String s) {
        // Database content contains private conversation data. Never fall back to plaintext.
        return CryptoHelper.encryptStrict(s == null ? "" : s);
    }

    private static String dec(String s) {
        return CryptoHelper.decrypt(s == null ? "" : s);
    }

    /**
     * Migrate old plaintext text columns gradually whenever the database is opened.
     * Each row is updated only after encryption succeeds, so a temporary Keystore
     * problem never replaces or destroys the existing plaintext value.
     */
    @Override
    public void onOpen(SQLiteDatabase db) {
        super.onOpen(db);
        if (db == null || db.isReadOnly()) {
            return;
        }
        migrateLegacyText(db);
    }

    private static void migrateLegacyText(SQLiteDatabase db) {
        final String[][] columns = {
                {"chats", "title"},
                {"messages", "content"},
                {"notes", "text"},
                {"memories", "content"},
                {"memories", "category"},
                {"routines", "name"},
                {"routines", "trigger_value"},
                {"routines", "prompt"},
                {"macros", "name"},
                {"macros", "steps"},
                {"macros", "steps_json"},
                {"alarms", "label"},
                {"actions", "args"},
                {"actions", "result"},
                {"journal", "content"},
                {"tasks", "title"}
        };

        for (String[] column : columns) {
            Cursor cursor = null;
            ArrayList<Long> ids = new ArrayList<>();
            ArrayList<String> values = new ArrayList<>();
            try {
                cursor = db.query(column[0], new String[]{"_id", column[1]},
                        column[1] + " IS NOT NULL AND " + column[1] + " != ''",
                        null, null, null, "_id ASC");
                while (cursor.moveToNext()) {
                    String value = cursor.getString(1);
                    if (value != null && !value.isEmpty() && !CryptoHelper.isEncrypted(value)) {
                        ids.add(cursor.getLong(0));
                        values.add(value);
                    }
                }
            } catch (Exception ignored) {
                if (cursor != null) {
                    cursor.close();
                }
                continue;
            } finally {
                if (cursor != null && !cursor.isClosed()) {
                    cursor.close();
                }
            }

            for (int i = 0; i < ids.size(); i++) {
                try {
                    String encrypted = CryptoHelper.encryptStrict(values.get(i));
                    if (!CryptoHelper.isEncrypted(encrypted)) {
                        break;
                    }
                    ContentValues cv = new ContentValues();
                    cv.put(column[1], encrypted);
                    db.update(column[0], cv, "_id = ?",
                            new String[]{String.valueOf(ids.get(i))});
                } catch (Exception ignored) {
                    // Retry remaining plaintext rows on the next database open.
                    break;
                }
            }
        }
    }

    private long activeChatId() {
        try {
            return AppPrefs.get(appContext).getActiveChatId();
        } catch (Exception e) {
            return 1L;
        }
    }

    // ------------------------------------------------------------------
    // Schema
    // ------------------------------------------------------------------

    @Override
    public void onCreate(SQLiteDatabase db) {
        createChatsTable(db);
        db.execSQL("CREATE TABLE messages ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "chat_id INTEGER NOT NULL DEFAULT 1, "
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
        createAutomationTables(db);
        ensureDefaultChat(db);
    }

    private static void createChatsTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS chats ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "title TEXT NOT NULL, "
                + "pinned INTEGER NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL)");
    }

    private static void ensureDefaultChat(SQLiteDatabase db) {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT COUNT(*) FROM chats", null);
            if (c.moveToFirst() && c.getInt(0) == 0) {
                ContentValues cv = new ContentValues();
                cv.put("title", enc("گفتگوی اصلی"));
                cv.put("pinned", 0);
                long now = System.currentTimeMillis();
                cv.put("created_at", now);
                cv.put("updated_at", now);
                db.insert("chats", null, cv);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
    }

    private static void createAutomationTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS routines ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT NOT NULL, "
                + "trigger_type TEXT NOT NULL, "
                + "trigger_value TEXT NOT NULL DEFAULT '', "
                + "prompt TEXT NOT NULL, "
                + "enabled INTEGER NOT NULL DEFAULT 1, "
                + "last_run INTEGER NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS macros ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT NOT NULL, "
                + "steps TEXT NOT NULL, "
                + "steps_json TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL)");
        createAlarmTable(db);
        createLogTables(db);
    }

    private static void createLogTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS actions ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "tool TEXT NOT NULL, "
                + "args TEXT NOT NULL DEFAULT '', "
                + "success INTEGER NOT NULL DEFAULT 0, "
                + "result TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS journal ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "content TEXT NOT NULL, "
                + "created_at INTEGER NOT NULL)");
        createTaskTable(db);
    }

    private static void createTaskTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tasks ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "title TEXT NOT NULL, "
                + "due_at INTEGER NOT NULL DEFAULT 0, "
                + "done INTEGER NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL)");
    }

    private static void createAlarmTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS alarms ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "kind TEXT NOT NULL, "
                + "label TEXT NOT NULL DEFAULT '', "
                + "trigger_at INTEGER NOT NULL, "
                + "active INTEGER NOT NULL DEFAULT 1, "
                + "created_at INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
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
        if (oldVersion < 4) {
            createAutomationTables(db);
        }
        if (oldVersion < 5) {
            createAlarmTable(db);
            if (oldVersion >= 4) {
                try {
                    db.execSQL("ALTER TABLE macros ADD COLUMN steps_json TEXT NOT NULL DEFAULT ''");
                } catch (Exception ignored) {
                }
            }
        }
        if (oldVersion < 6) {
            createLogTables(db);
        }
        if (oldVersion < 7) {
            createTaskTable(db);
        }
        if (oldVersion < 8) {
            createChatsTable(db);
            ensureDefaultChat(db);
            try {
                db.execSQL("ALTER TABLE messages ADD COLUMN chat_id INTEGER NOT NULL DEFAULT 1");
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Chats & messages
    // ------------------------------------------------------------------

    public synchronized List<ChatItem> listChats() {
        List<ChatItem> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(
                    "SELECT c._id, c.title, c.updated_at, c.pinned, "
                            + "(SELECT COUNT(*) FROM messages m WHERE m.chat_id = c._id) "
                            + "FROM chats c ORDER BY c.pinned DESC, c.updated_at DESC", null);
            while (c.moveToNext()) {
                ChatItem ci = new ChatItem();
                ci.id = c.getLong(0);
                ci.title = dec(c.getString(1));
                ci.updatedAt = c.getLong(2);
                ci.pinned = c.getInt(3) != 0;
                ci.messageCount = c.getInt(4);
                out.add(ci);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized long createChat(String title) {
        try {
            String t = title == null || title.trim().isEmpty() ? "گفتگوی جدید" : title.trim();
            ContentValues cv = new ContentValues();
            cv.put("title", enc(TextUtil.truncate(t, 60)));
            cv.put("pinned", 0);
            long now = System.currentTimeMillis();
            cv.put("created_at", now);
            cv.put("updated_at", now);
            return getWritableDatabase().insert("chats", null, cv);
        } catch (Exception e) {
            return -1;
        }
    }

    public synchronized long ensureActiveChat() {
        long active = activeChatId();
        boolean exists = false;
        long firstId = -1;
        for (ChatItem c : listChats()) {
            if (firstId < 0) {
                firstId = c.id;
            }
            if (c.id == active) {
                exists = true;
            }
        }
        if (!exists) {
            if (firstId > 0) {
                AppPrefs.get(appContext).setActiveChatId(firstId);
                return firstId;
            }
            long id = createChat("گفتگوی اصلی");
            if (id > 0) {
                AppPrefs.get(appContext).setActiveChatId(id);
            }
            return id;
        }
        return active;
    }

    public synchronized void renameChat(long id, String title) {
        try {
            String t = title == null || title.trim().isEmpty() ? "گفتگو" : title.trim();
            ContentValues cv = new ContentValues();
            cv.put("title", enc(TextUtil.truncate(t, 60)));
            cv.put("updated_at", System.currentTimeMillis());
            getWritableDatabase().update("chats", cv, "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
        }
    }

    public synchronized void setChatPinned(long id, boolean pinned) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("pinned", pinned ? 1 : 0);
            getWritableDatabase().update("chats", cv, "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
        }
    }

    public synchronized void deleteChat(long id) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.delete("messages", "chat_id = ?", new String[]{String.valueOf(id)});
            db.delete("chats", "_id = ?", new String[]{String.valueOf(id)});
            ensureDefaultChat(db);
        } catch (Exception ignored) {
        }
    }

    public synchronized long insert(Message m) {
        if (m == null) {
            return -1;
        }
        try {
            SQLiteDatabase db = getWritableDatabase();
            long chatId = activeChatId();
            ContentValues cv = new ContentValues();
            cv.put("chat_id", chatId);
            cv.put("role", m.role);
            cv.put("content", enc(m.content));
            cv.put("kind", m.kind == null ? "info" : m.kind);
            cv.put("created_at", m.createdAt);
            long id = db.insert("messages", null, cv);
            m.id = id;
            if (id > 0) {
                trim(db, chatId);
                touchChat(db, chatId, m);
            }
            return id;
        } catch (Exception e) {
            m.id = -1;
            return -1;
        }
    }

    private void touchChat(SQLiteDatabase db, long chatId, Message m) {
        try {
            String currentTitle = null;
            Cursor c = db.query("chats", new String[]{"title"}, "_id = ?",
                    new String[]{String.valueOf(chatId)}, null, null, null, "1");
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        currentTitle = dec(c.getString(0));
                    }
                } finally {
                    c.close();
                }
            }
            ContentValues cv = new ContentValues();
            cv.put("updated_at", m.createdAt > 0 ? m.createdAt : System.currentTimeMillis());
            if (Message.ROLE_USER.equals(m.role) && currentTitle != null
                    && ("گفتگوی جدید".equals(currentTitle) || "گفتگوی اصلی".equals(currentTitle) || currentTitle.isEmpty())) {
                cv.put("title", enc(TextUtil.truncate(m.content == null ? "گفتگو" : m.content, 40)));
            }
            db.update("chats", cv, "_id = ?", new String[]{String.valueOf(chatId)});
        } catch (Exception ignored) {
        }
    }

    private void trim(SQLiteDatabase db, long chatId) {
        try {
            db.execSQL("DELETE FROM messages WHERE chat_id = " + chatId + " AND _id NOT IN "
                    + "(SELECT _id FROM messages WHERE chat_id = " + chatId + " ORDER BY _id DESC LIMIT " + MAX_ROWS + ")");
        } catch (Exception ignored) {
        }
    }

    public synchronized List<Message> all() {
        List<Message> out = new ArrayList<>();
        long chatId = activeChatId();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("messages",
                    new String[]{"_id", "role", "content", "kind", "created_at"},
                    "chat_id = ?", new String[]{String.valueOf(chatId)},
                    null, null, "_id ASC");
            while (c.moveToNext()) {
                out.add(new Message(c.getLong(0), c.getString(1), dec(c.getString(2)),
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

    /** Last N messages of the active chat, oldest first (faster startup on old phones). */
    public synchronized List<Message> recent(int limit) {
        List<Message> out = new ArrayList<>();
        long chatId = activeChatId();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("messages",
                    new String[]{"_id", "role", "content", "kind", "created_at"},
                    "chat_id = ?", new String[]{String.valueOf(chatId)},
                    null, null, "_id DESC", String.valueOf(Math.max(1, limit)));
            while (c.moveToNext()) {
                out.add(0, new Message(c.getLong(0), c.getString(1), dec(c.getString(2)),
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

    /** Last N user/assistant messages of the active chat (events excluded), oldest first. */
    public synchronized List<Message> modelHistory(int limit) {
        List<Message> out = new ArrayList<>();
        long chatId = activeChatId();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("messages",
                    new String[]{"_id", "role", "content", "kind", "created_at"},
                    "chat_id = ? AND role IN (?, ?)",
                    new String[]{String.valueOf(chatId), Message.ROLE_USER, Message.ROLE_ASSISTANT},
                    null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                out.add(0, new Message(c.getLong(0), c.getString(1), dec(c.getString(2)),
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
            getWritableDatabase().delete("messages", "chat_id = ?",
                    new String[]{String.valueOf(activeChatId())});
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Notes
    // ------------------------------------------------------------------

    public synchronized long addNote(String text) {
        ContentValues cv = new ContentValues();
        cv.put("text", enc(text));
        cv.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("notes", null, cv);
    }

    public synchronized List<Note> listNotes(int limit) {
        List<Note> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("notes", new String[]{"_id", "text", "created_at"},
                    null, null, null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                Note n = new Note();
                n.id = c.getLong(0);
                n.text = dec(c.getString(1));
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
    // Long-term memories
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
        try {
            for (Memory m : listMemories(80)) {
                if (text.equals(m.content)) {
                    ContentValues cv = new ContentValues();
                    cv.put("category", enc(cat));
                    cv.put("updated_at", now);
                    db.update("memories", cv, "_id = ?", new String[]{String.valueOf(m.id)});
                    return m.id;
                }
            }
        } catch (Exception ignored) {
        }
        ContentValues cv = new ContentValues();
        cv.put("content", enc(text));
        cv.put("category", enc(cat));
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
                m.content = dec(c.getString(1));
                m.category = dec(c.getString(2));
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

    public synchronized int forgetMemories(String query) {
        String q = TextUtil.normalizeFa(query == null ? "" : query).trim();
        if (q.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        try {
            SQLiteDatabase db = getWritableDatabase();
            for (Memory m : listMemories(200)) {
                String hay = TextUtil.normalizeFa((m.content == null ? "" : m.content) + " "
                        + (m.category == null ? "" : m.category));
                if (hay.contains(q)) {
                    deleted += db.delete("memories", "_id = ?", new String[]{String.valueOf(m.id)});
                }
            }
        } catch (Exception ignored) {
        }
        return deleted;
    }

    public synchronized int clearMemories() {
        try {
            return getWritableDatabase().delete("memories", null, null);
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // History search (decrypts and filters in Java)
    // ------------------------------------------------------------------

    public synchronized List<Message> searchMessages(String query, int limit) {
        List<Message> out = new ArrayList<>();
        String q = TextUtil.normalizeFa(query == null ? "" : query).trim();
        if (q.isEmpty()) {
            return out;
        }
        for (Message m : all()) {
            if (!Message.ROLE_USER.equals(m.role) && !Message.ROLE_ASSISTANT.equals(m.role)) {
                continue;
            }
            if (TextUtil.normalizeFa(m.content == null ? "" : m.content).contains(q)) {
                out.add(m);
            }
        }
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    public synchronized List<Message> searchMessagesTokens(List<String> tokens, int limit) {
        List<Message> out = new ArrayList<>();
        if (tokens == null || tokens.isEmpty()) {
            return out;
        }
        for (Message m : all()) {
            if (!Message.ROLE_USER.equals(m.role) && !Message.ROLE_ASSISTANT.equals(m.role)) {
                continue;
            }
            String content = TextUtil.normalizeFa(m.content == null ? "" : m.content);
            for (String t : tokens) {
                if (content.contains(t)) {
                    out.add(m);
                    break;
                }
            }
        }
        while (out.size() > limit) {
            out.remove(0);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Routines
    // ------------------------------------------------------------------

    public synchronized long addRoutine(String name, String triggerType, String triggerValue,
                                        String prompt, boolean enabled) {
        ContentValues cv = new ContentValues();
        cv.put("name", enc(TextUtil.truncate(name == null ? "" : name.trim(), 80)));
        cv.put("trigger_type", triggerType == null ? "time" : triggerType.trim());
        cv.put("trigger_value", enc(triggerValue == null ? "" : triggerValue.trim()));
        cv.put("prompt", enc(prompt == null ? "" : prompt.trim()));
        cv.put("enabled", enabled ? 1 : 0);
        cv.put("last_run", 0);
        cv.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("routines", null, cv);
    }

    public synchronized List<Routine> listRoutines() {
        List<Routine> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("routines",
                    new String[]{"_id", "name", "trigger_type", "trigger_value", "prompt",
                            "enabled", "last_run", "created_at"},
                    null, null, null, null, "_id ASC");
            while (c.moveToNext()) {
                Routine r = new Routine();
                r.id = c.getLong(0);
                r.name = dec(c.getString(1));
                r.triggerType = c.getString(2);
                r.triggerValue = dec(c.getString(3));
                r.prompt = dec(c.getString(4));
                r.enabled = c.getInt(5) != 0;
                r.lastRun = c.getLong(6);
                r.createdAt = c.getLong(7);
                out.add(r);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized Routine findRoutineById(long id) {
        for (Routine r : listRoutines()) {
            if (r.id == id) {
                return r;
            }
        }
        return null;
    }

    public synchronized int countRoutines() {
        Cursor c = null;
        try {
            c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM routines WHERE enabled = 1 AND trigger_type != 'location'", null);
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

    public synchronized int removeRoutine(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return 0;
        }
        try {
            long asId = Long.parseLong(TextUtil.normalizeDigits(q));
            return getWritableDatabase().delete("routines", "_id = ?", new String[]{String.valueOf(asId)});
        } catch (Exception ignored) {
        }
        String qn = TextUtil.normalizeFa(q);
        int deleted = 0;
        try {
            SQLiteDatabase db = getWritableDatabase();
            for (Routine r : listRoutines()) {
                String hay = TextUtil.normalizeFa((r.name == null ? "" : r.name) + " "
                        + (r.prompt == null ? "" : r.prompt) + " " + (r.triggerValue == null ? "" : r.triggerValue));
                if (hay.contains(qn)) {
                    deleted += db.delete("routines", "_id = ?", new String[]{String.valueOf(r.id)});
                }
            }
        } catch (Exception ignored) {
        }
        return deleted;
    }

    public synchronized void markRoutineRun(long id, long when) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("last_run", when);
            getWritableDatabase().update("routines", cv, "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------
    // Macros
    // ------------------------------------------------------------------

    public synchronized long saveMacro(String name, String steps) {
        return saveMacroInternal(name, steps, "");
    }

    public synchronized long saveRecordedMacro(String name, String stepsJson, String summary) {
        return saveMacroInternal(name, summary, stepsJson);
    }

    private long saveMacroInternal(String name, String steps, String stepsJson) {
        String n = name == null ? "" : name.trim();
        String s = steps == null ? "" : steps.trim();
        if (n.isEmpty() || (s.isEmpty() && (stepsJson == null || stepsJson.trim().isEmpty()))) {
            return -1;
        }
        n = TextUtil.truncate(n, 80);
        SQLiteDatabase db = getWritableDatabase();
        try {
            for (Macro m : listMacros(200)) {
                if (n.equals(m.name)) {
                    ContentValues cv = new ContentValues();
                    cv.put("steps", enc(s));
                    cv.put("steps_json", enc(stepsJson == null ? "" : stepsJson));
                    cv.put("created_at", System.currentTimeMillis());
                    db.update("macros", cv, "_id = ?", new String[]{String.valueOf(m.id)});
                    return m.id;
                }
            }
        } catch (Exception ignored) {
        }
        ContentValues cv = new ContentValues();
        cv.put("name", enc(n));
        cv.put("steps", enc(s));
        cv.put("steps_json", enc(stepsJson == null ? "" : stepsJson));
        cv.put("created_at", System.currentTimeMillis());
        return db.insert("macros", null, cv);
    }

    public synchronized List<Macro> listMacros(int limit) {
        List<Macro> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("macros",
                    new String[]{"_id", "name", "steps", "created_at", "steps_json"},
                    null, null, null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                Macro m = new Macro();
                m.id = c.getLong(0);
                m.name = dec(c.getString(1));
                m.steps = dec(c.getString(2));
                m.createdAt = c.getLong(3);
                m.stepsJson = dec(c.getString(4));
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

    public synchronized Macro findMacro(String query) {
        String q = TextUtil.normalizeFa(query == null ? "" : query);
        if (q.isEmpty()) {
            return null;
        }
        Macro best = null;
        int bestScore = 0;
        for (Macro m : listMacros(100)) {
            String n = TextUtil.normalizeFa(m.name);
            int score = 0;
            if (n.equals(q)) {
                score = 100;
            } else if (n.contains(q) || q.contains(n)) {
                score = 85;
            } else if (Phonetic.queryNameScore(q, n) >= 70) {
                score = 72;
            }
            if (score > bestScore) {
                bestScore = score;
                best = m;
            }
        }
        return bestScore >= 70 ? best : null;
    }

    public synchronized int deleteMacro(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            return 0;
        }
        try {
            long asId = Long.parseLong(TextUtil.normalizeDigits(q));
            return getWritableDatabase().delete("macros", "_id = ?", new String[]{String.valueOf(asId)});
        } catch (Exception ignored) {
        }
        String qn = TextUtil.normalizeFa(q);
        int deleted = 0;
        try {
            SQLiteDatabase db = getWritableDatabase();
            for (Macro m : listMacros(500)) {
                if (TextUtil.normalizeFa(m.name).contains(qn)) {
                    deleted += db.delete("macros", "_id = ?", new String[]{String.valueOf(m.id)});
                }
            }
        } catch (Exception ignored) {
        }
        return deleted;
    }

    // ------------------------------------------------------------------
    // Alarms & timers
    // ------------------------------------------------------------------

    public synchronized long addAlarm(String kind, String label, long triggerAt) {
        ContentValues cv = new ContentValues();
        cv.put("kind", kind == null ? "alarm" : kind);
        cv.put("label", enc(TextUtil.truncate(label == null ? "" : label.trim(), 100)));
        cv.put("trigger_at", triggerAt);
        cv.put("active", 1);
        cv.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("alarms", null, cv);
    }

    public synchronized List<AlarmItem> listAlarms(boolean activeOnly) {
        List<AlarmItem> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("alarms",
                    new String[]{"_id", "kind", "label", "trigger_at", "active", "created_at"},
                    activeOnly ? "active = 1" : null, null, null, null, "trigger_at ASC");
            while (c.moveToNext()) {
                AlarmItem a = new AlarmItem();
                a.id = c.getLong(0);
                a.kind = c.getString(1);
                a.label = dec(c.getString(2));
                a.triggerAt = c.getLong(3);
                a.active = c.getInt(4) != 0;
                a.createdAt = c.getLong(5);
                out.add(a);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized AlarmItem getAlarm(long id) {
        Cursor c = null;
        try {
            c = getReadableDatabase().query("alarms",
                    new String[]{"_id", "kind", "label", "trigger_at", "active", "created_at"},
                    "_id = ?", new String[]{String.valueOf(id)}, null, null, null, "1");
            if (c.moveToFirst()) {
                AlarmItem a = new AlarmItem();
                a.id = c.getLong(0);
                a.kind = c.getString(1);
                a.label = dec(c.getString(2));
                a.triggerAt = c.getLong(3);
                a.active = c.getInt(4) != 0;
                a.createdAt = c.getLong(5);
                return a;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    public synchronized void setAlarmActive(long id, boolean active) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("active", active ? 1 : 0);
            getWritableDatabase().update("alarms", cv, "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
        }
    }

    public synchronized void updateAlarmTime(long id, long triggerAt) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("trigger_at", triggerAt);
            cv.put("active", 1);
            getWritableDatabase().update("alarms", cv, "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
        }
    }

    public synchronized int deleteAlarm(long id) {
        try {
            return getWritableDatabase().delete("alarms", "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // Action log & journal
    // ------------------------------------------------------------------

    public synchronized void addAction(String tool, String argsSummary, boolean success, String resultSummary) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("tool", tool == null ? "" : tool);
            cv.put("args", enc(TextUtil.truncate(argsSummary == null ? "" : argsSummary, 300)));
            cv.put("success", success ? 1 : 0);
            cv.put("result", enc(TextUtil.truncate(resultSummary == null ? "" : resultSummary, 400)));
            cv.put("created_at", System.currentTimeMillis());
            SQLiteDatabase db = getWritableDatabase();
            db.insert("actions", null, cv);
            db.execSQL("DELETE FROM actions WHERE _id NOT IN "
                    + "(SELECT _id FROM actions ORDER BY _id DESC LIMIT 600)");
        } catch (Exception ignored) {
        }
    }

    public synchronized List<ActionItem> listActions(int limit) {
        List<ActionItem> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("actions",
                    new String[]{"_id", "tool", "args", "success", "result", "created_at"},
                    null, null, null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                ActionItem a = new ActionItem();
                a.id = c.getLong(0);
                a.tool = c.getString(1);
                a.args = dec(c.getString(2));
                a.success = c.getInt(3) != 0;
                a.result = dec(c.getString(4));
                a.createdAt = c.getLong(5);
                out.add(a);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized long addJournal(String content) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("content", enc(content == null ? "" : content.trim()));
            cv.put("created_at", System.currentTimeMillis());
            return getWritableDatabase().insert("journal", null, cv);
        } catch (Exception e) {
            return -1;
        }
    }

    public synchronized List<JournalItem> listJournal(int limit) {
        List<JournalItem> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("journal",
                    new String[]{"_id", "content", "created_at"},
                    null, null, null, null, "_id DESC", String.valueOf(limit));
            while (c.moveToNext()) {
                JournalItem j = new JournalItem();
                j.id = c.getLong(0);
                j.content = dec(c.getString(1));
                j.createdAt = c.getLong(2);
                out.add(j);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Tasks
    // ------------------------------------------------------------------

    public synchronized long addTask(String title, long dueAt) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("title", enc(TextUtil.truncate(title == null ? "" : title.trim(), 200)));
            cv.put("due_at", Math.max(0L, dueAt));
            cv.put("done", 0);
            cv.put("created_at", System.currentTimeMillis());
            return getWritableDatabase().insert("tasks", null, cv);
        } catch (Exception e) {
            return -1;
        }
    }

    public synchronized List<TaskItem> listTasks(boolean includeDone) {
        List<TaskItem> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = getReadableDatabase().query("tasks",
                    new String[]{"_id", "title", "due_at", "done", "created_at"},
                    includeDone ? null : "done = 0", null, null, null,
                    "done ASC, due_at ASC, _id DESC");
            while (c.moveToNext()) {
                TaskItem t = new TaskItem();
                t.id = c.getLong(0);
                t.title = dec(c.getString(1));
                t.dueAt = c.getLong(2);
                t.done = c.getInt(3) != 0;
                t.createdAt = c.getLong(4);
                out.add(t);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return out;
    }

    public synchronized int setTaskDone(long id, boolean done) {
        try {
            ContentValues cv = new ContentValues();
            cv.put("done", done ? 1 : 0);
            return getWritableDatabase().update("tasks", cv, "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception e) {
            return 0;
        }
    }

    public synchronized int deleteTask(long id) {
        try {
            return getWritableDatabase().delete("tasks", "_id = ?", new String[]{String.valueOf(id)});
        } catch (Exception e) {
            return 0;
        }
    }
}
