package ir.hamyar.assistant;

/** One row in the chat list (user message, assistant reply, or small event/status pill). */
public class Message {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_EVENT = "event";

    public long id;
    public String role;
    public String content;
    public String kind; // "info", "error" for events; not important for bubbles
    public long createdAt;
    public boolean streaming;

    public Message(long id, String role, String content, String kind, long createdAt) {
        this.id = id;
        this.role = role;
        this.content = content == null ? "" : content;
        this.kind = kind == null ? "info" : kind;
        this.createdAt = createdAt;
    }

    public static Message user(String text) {
        return new Message(-1, ROLE_USER, text, "info", System.currentTimeMillis());
    }

    public static Message assistant(long id, String text, long createdAt) {
        return new Message(id, ROLE_ASSISTANT, text, "info", createdAt);
    }

    public static Message event(String text, String kind) {
        return new Message(-1, ROLE_EVENT, text, kind, System.currentTimeMillis());
    }

    public static Message streamingAssistant() {
        Message m = new Message(-1, ROLE_ASSISTANT, "", "info", System.currentTimeMillis());
        m.streaming = true;
        return m;
    }
}
