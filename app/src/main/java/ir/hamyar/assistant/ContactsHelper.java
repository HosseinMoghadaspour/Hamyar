package ir.hamyar.assistant;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.provider.ContactsContract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Persian-aware contact search over the phone's contact list. */
public final class ContactsHelper {

    public static class Contact {
        public String name;
        public String number;
        public int score;
        public boolean mobile;
        public String normName;
    }

    private ContactsHelper() {
    }

    public static List<Contact> find(Context context, String query) {
        List<Contact> out = new ArrayList<>();
        String q = TextUtil.normalizeFa(query);
        if (q.isEmpty()) {
            return out;
        }
        String[] qTokens = q.split(" ");
        // Query plus English alias variants for Persian relation words (مامان -> mom/mother/...).
        List<String> variants = Phonetic.expandQuery(q);
        Map<String, Contact> byNumber = new LinkedHashMap<>();
        Cursor c = null;
        try {
            ContentResolver cr = context.getContentResolver();
            c = cr.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER,
                            ContactsContract.CommonDataKinds.Phone.TYPE
                    }, null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC");
            if (c == null) {
                return out;
            }
            while (c.moveToNext()) {
                String name = c.getString(0);
                String number = c.getString(1);
                int type = c.getInt(2);
                if (name == null || number == null || number.trim().isEmpty()) {
                    continue;
                }
                String normName = TextUtil.normalizeFa(name);
                int score = scoreName(normName, q, qTokens);
                // Bilingual + phonetic matching: works whether the contact is stored in English
                // (Ali, Mom, Mohammad...) or Persian, and tolerates similar-but-not-exact names.
                for (String variant : variants) {
                    int s2 = Phonetic.queryNameScore(variant, normName);
                    if (s2 > score) {
                        score = s2;
                    }
                }
                if (score <= 0) {
                    continue;
                }
                String phone = TextUtil.normalizePhone(number);
                if (phone.isEmpty()) {
                    continue;
                }
                boolean mobile = type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        || phone.startsWith("09") || phone.startsWith("+989") || phone.startsWith("989");
                Contact contact = new Contact();
                contact.name = name.trim();
                contact.number = phone;
                contact.score = score;
                contact.mobile = mobile;
                contact.normName = normName;
                Contact existing = byNumber.get(phone);
                if (existing == null || contact.score > existing.score
                        || (contact.score == existing.score && contact.mobile && !existing.mobile)) {
                    byNumber.put(phone, contact);
                }
            }
        } catch (SecurityException ignored) {
            return new ArrayList<>();
        } catch (Exception ignored) {
            return new ArrayList<>();
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
        }
        out.addAll(byNumber.values());
        Collections.sort(out, new Comparator<Contact>() {
            @Override
            public int compare(Contact a, Contact b) {
                if (a.score != b.score) {
                    return b.score - a.score;
                }
                if (a.mobile != b.mobile) {
                    return a.mobile ? -1 : 1;
                }
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        if (out.size() > 12) {
            return new ArrayList<>(out.subList(0, 12));
        }
        return out;
    }

    private static int scoreName(String normName, String q, String[] qTokens) {
        if (normName.isEmpty()) {
            return 0;
        }
        if (normName.equals(q)) {
            return 110;
        }
        if (normName.startsWith(q)) {
            return 98;
        }
        String[] nameTokens = normName.split(" ");
        if (qTokens.length == 1) {
            for (String t : nameTokens) {
                if (t.equals(q)) {
                    return 94;
                }
            }
            if (q.length() >= 3) {
                for (String t : nameTokens) {
                    if (t.startsWith(q)) {
                        return 90;
                    }
                }
            }
            if (q.length() >= 2 && normName.contains(q)) {
                return 82;
            }
            return 0;
        }
        // Multi-word query: every query token should match a name token (exact or prefix).
        boolean allExact = true;
        boolean allPrefix = true;
        for (String qt : qTokens) {
            if (qt.length() < 1) {
                continue;
            }
            boolean exact = false;
            boolean prefix = false;
            for (String nt : nameTokens) {
                if (nt.equals(qt)) {
                    exact = true;
                    prefix = true;
                    break;
                }
                if (nt.startsWith(qt)) {
                    prefix = true;
                }
            }
            if (!exact) {
                allExact = false;
            }
            if (!prefix) {
                allPrefix = false;
            }
        }
        if (allExact) {
            return 92;
        }
        if (allPrefix) {
            return 84;
        }
        if (normName.contains(q)) {
            return 80;
        }
        return 0;
    }

    /**
     * Returns the single best contact if only one distinct name is plausible,
     * otherwise returns null (caller should ask the user which contact is meant).
     */
    public static Contact pickUnambiguousBest(List<Contact> matches) {
        if (matches == null || matches.isEmpty()) {
            return null;
        }
        int bestScore = matches.get(0).score;
        Set<String> distinctNames = new LinkedHashSet<>();
        Contact best = null;
        for (Contact c : matches) {
            if (c.score >= bestScore - 6) {
                if (distinctNames.add(c.normName)) {
                    if (best == null) {
                        best = c;
                    }
                }
            }
        }
        if (distinctNames.size() == 1) {
            // First item is the highest-scored, mobile-preferred number for this name.
            return matches.get(0);
        }
        return null;
    }

    /** Distinct candidate names (with one preferred number each) for disambiguation. */
    public static List<Contact> plausibleCandidates(List<Contact> matches) {
        List<Contact> out = new ArrayList<>();
        if (matches == null || matches.isEmpty()) {
            return out;
        }
        int bestScore = matches.get(0).score;
        Set<String> seen = new LinkedHashSet<>();
        for (Contact c : matches) {
            if (c.score >= bestScore - 6 && seen.add(c.normName)) {
                out.add(c);
            }
        }
        return out;
    }
}
