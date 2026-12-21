package ir.hamyar.assistant;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Three view types: user bubble, assistant bubble, centered event pill. */
public class ChatAdapter extends BaseAdapter {

    private static final int TYPE_USER = 0;
    private static final int TYPE_ASSISTANT = 1;
    private static final int TYPE_EVENT = 2;

    private final LayoutInflater inflater;
    private final Context context;
    private final ArrayList<Message> items = new ArrayList<>();

    public ChatAdapter(Context context) {
        this.context = context.getApplicationContext();
        this.inflater = LayoutInflater.from(context);
    }

    public void setItems(List<Message> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    public void add(Message m) {
        items.add(m);
        notifyDataSetChanged();
    }

    public void remove(Message m) {
        if (items.remove(m)) {
            notifyDataSetChanged();
        }
    }

    public void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    public List<Message> items() {
        return items;
    }

    public int countNonEvent() {
        int n = 0;
        for (Message m : items) {
            if (!Message.ROLE_EVENT.equals(m.role)) {
                n++;
            }
        }
        return n;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public Message getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public int getViewTypeCount() {
        return 3;
    }

    @Override
    public int getItemViewType(int position) {
        String role = items.get(position).role;
        if (Message.ROLE_USER.equals(role)) {
            return TYPE_USER;
        }
        if (Message.ROLE_ASSISTANT.equals(role)) {
            return TYPE_ASSISTANT;
        }
        return TYPE_EVENT;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Message m = items.get(position);
        int type = getItemViewType(position);
        View v = convertView;
        Holder h;
        if (v == null) {
            int layout;
            if (type == TYPE_USER) {
                layout = R.layout.item_user;
            } else if (type == TYPE_ASSISTANT) {
                layout = R.layout.item_assistant;
            } else {
                layout = R.layout.item_event;
            }
            v = inflater.inflate(layout, parent, false);
            FontHelper.apply(v);
            Ui.applyTheme(v);
            h = new Holder();
            h.text = (TextView) v.findViewById(R.id.msgText);
            h.time = (TextView) v.findViewById(R.id.msgTime);
            v.setTag(h);
        } else {
            h = (Holder) v.getTag();
        }

        if (type == TYPE_EVENT) {
            h.text.setText(m.content);
            if ("error".equals(m.kind)) {
                h.text.setTextColor(Ui.themedColor(context, 0xFFFF9AA2));
            } else {
                h.text.setTextColor(Ui.themedColor(context, 0xFF94A3C4));
            }
            return v;
        }

        String text = m.content == null ? "" : m.content;
        if (m.streaming) {
            if (text.isEmpty()) {
                text = "…";
            } else {
                text = text + " ▍";
            }
            h.time.setVisibility(View.GONE);
        } else {
            h.time.setVisibility(View.VISIBLE);
            h.time.setText(TextUtil.timeFa(m.createdAt));
        }
        h.text.setText(text);
        return v;
    }

    private static class Holder {
        TextView text;
        TextView time;
    }
}
