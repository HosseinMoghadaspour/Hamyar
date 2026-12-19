package ir.hamyar.assistant;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bilingual / phonetic matching helpers for phone data that may be stored in English while the
 * user speaks Persian (contacts, names) or vice-versa.
 *
 *  - Common Persian relation words expand to English aliases (مامان -> mom/mother/mama ...).
 *  - Persian names are converted to a consonant skeleton and compared with the Latin name's
 *    consonant skeleton (علی/Ali -> "l", حسین/Hossein -> "hsn", محمد/Mohammad -> "mhmd").
 *  - Small edit-distance tolerance makes similar-but-not-identical names match (ممد/Mohammad).
 *
 * Pure Java, unit-testable on a desktop JVM.
 */
public final class Phonetic {

    private static final Map<String, String[]> ALIAS_RAW = new LinkedHashMap<>();
    private static final Map<String, String[]> ALIASES = new LinkedHashMap<>();

    static {
        addAlias(new String[]{"مامان", "مامانم", "مامانی", "مامانجون", "مادر", "مادرم", "مادرجون"},
                "mom", "mother", "mama", "mommy", "mum", "ma");
        addAlias(new String[]{"بابا", "بابام", "بابایی", "باباجون", "پدر", "پدرم", "پدرجون"},
                "dad", "father", "papa", "daddy", "pa");
        addAlias(new String[]{"داداش", "داداشم", "داداشی", "برادر", "برادرم"},
                "brother", "bro", "bros");
        addAlias(new String[]{"خواهر", "خواهرم", "خواهری", "آبجی", "ابجی"},
                "sister", "sis");
        addAlias(new String[]{"پسر", "پسرم", "پسری"}, "son", "boy");
        addAlias(new String[]{"دختر", "دخترم", "دختری"}, "daughter", "girl");
        addAlias(new String[]{"زن", "زنم", "همسر", "همسرم", "جیگر"},
                "wife", "husband", "spouse", "partner", "darling", "honey", "love");
        addAlias(new String[]{"شوهر", "شوهرم"}, "husband");
        addAlias(new String[]{"نامزد", "نامزدم", "عشقم", "عشق"},
                "fiance", "fiancee", "love", "darling", "honey", "sweetheart");
        addAlias(new String[]{"مامان بزرگ", "مامانبزرگ", "مادربزرگ", "مادربزرگم", "مادر بزرگ"},
                "grandma", "grandmother", "nana", "granny");
        addAlias(new String[]{"بابا بزرگ", "بابابزرگ", "پدربزرگ", "پدربزرگم", "پدر بزرگ"},
                "grandpa", "grandfather", "granddad");
        addAlias(new String[]{"عمو", "عمویم", "عمویی", "دایی", "دایییم", "داییم", "داییی"},
                "uncle");
        addAlias(new String[]{"عمه", "عمهم", "عمه‌ام", "خاله", "خالهم", "خاله‌ام"},
                "aunt");
        addAlias(new String[]{"دوست", "دوستم", "دوستی", "رفیق", "رفیقم", "رفیقی"},
                "friend", "buddy", "pal", "mate");
        addAlias(new String[]{"همکار", "همکارم", "همکاری"}, "colleague", "coworker", "workmate");
        addAlias(new String[]{"رئیس", "رئیسم", "مدیر", "مدیرم"}, "boss", "manager", "chief");
        addAlias(new String[]{"دفتر", "دفترم", "محل کار", "محلکار", "شرکت", "کار"},
                "office", "work", "company");
        addAlias(new String[]{"خانه", "خونه", "خونم", "منزل"}, "home", "house");
        addAlias(new String[]{"دکتر", "دکترم"}, "doctor", "dr");
        addAlias(new String[]{"اورژانس"}, "emergency");
        addAlias(new String[]{"آتش نشانی", "آتشنشانی"}, "fire", "firestation", "firebrigade");
        addAlias(new String[]{"پلیس", "کلانتری"}, "police");
        addAlias(new String[]{"مدرسه", "مدرسه‌ام"}, "school");
        addAlias(new String[]{"دانشگاه", "دانشگام"}, "university", "college", "uni");
        addAlias(new String[]{"باشگاه", "باشگاهم", "باشگاهی"}, "gym", "club");
        addAlias(new String[]{"مکانیک", "مکانیکی"}, "mechanic", "garage");
        addAlias(new String[]{"آرایشگر", "آرایشگاهی", "سلمانی"}, "barber", "hairdresser", "salon");
        addAlias(new String[]{"نانوایی", "نانوایی"}, "bakery", "baker");
        addAlias(new String[]{"داروخانه"}, "pharmacy", "drugstore", "chemist");
        addAlias(new String[]{"بیمارستان"}, "hospital");
        addAlias(new String[]{"تعمیرگاه", "تعمیرکاری"}, "repair", "garage", "mechanic", "workshop");
        addAlias(new String[]{"آژانس", "تاکسی"}, "taxi", "cab");
    }

    private Phonetic() {
    }

    private static void addAlias(String[] persianKeys, String... english) {
        for (String key : persianKeys) {
            ALIAS_RAW.put(TextUtil.normalizeFa(key), english);
        }
    }

    private static void ensureNormalized() {
        if (!ALIASES.isEmpty()) {
            return;
        }
        synchronized (ALIASES) {
            if (!ALIASES.isEmpty()) {
                return;
            }
            for (Map.Entry<String, String[]> e : ALIAS_RAW.entrySet()) {
                if (!ALIASES.containsKey(e.getKey())) {
                    ALIASES.put(e.getKey(), e.getValue());
                }
            }
        }
    }

    public static boolean containsPersian(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x0600 && c <= 0x06FF) || (c >= 0xFB50 && c <= 0xFDFF) || (c >= 0xFE70 && c <= 0xFEFF)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the normalized query plus English alias variants for common Persian relation words.
     */
    public static List<String> expandQuery(String normalizedQuery) {
        ensureNormalized();
        List<String> out = new ArrayList<>();
        if (normalizedQuery == null || normalizedQuery.isEmpty()) {
            return out;
        }
        out.add(normalizedQuery);
        String[] aliases = ALIASES.get(normalizedQuery);
        if (aliases != null) {
            for (String a : aliases) {
                String na = TextUtil.normalizeFa(a);
                if (!na.isEmpty() && !out.contains(na)) {
                    out.add(na);
                }
            }
        }
        // Multi-word query: also try replacing a relation token ("مامان من" / "به مامان").
        String[] tokens = normalizedQuery.split(" ");
        if (tokens.length > 1) {
            for (int i = 0; i < tokens.length; i++) {
                String[] tokenAliases = ALIASES.get(tokens[i]);
                if (tokenAliases == null) {
                    continue;
                }
                for (String a : tokenAliases) {
                    String na = TextUtil.normalizeFa(a);
                    if (!na.isEmpty() && !out.contains(na)) {
                        // e.g. "به مامان" or "مامان من" should also match a contact named "Mom".
                        out.add(na);
                    }
                    StringBuilder sb = new StringBuilder();
                    for (int j = 0; j < tokens.length; j++) {
                        if (j > 0) {
                            sb.append(' ');
                        }
                        sb.append(j == i ? a : tokens[j]);
                    }
                    String v = TextUtil.normalizeFa(sb.toString());
                    if (!v.isEmpty() && !out.contains(v)) {
                        out.add(v);
                    }
                }
            }
        }
        return out;
    }

    /**
     * Score how well a normalized query variant matches a normalized contact/app name.
     * Both strings are already normalized with TextUtil.normalizeFa (lowercase, spaces between tokens).
     */
    public static int queryNameScore(String queryVariant, String normName) {
        if (queryVariant == null || normName == null || queryVariant.isEmpty() || normName.isEmpty()) {
            return 0;
        }
        String[] qTok = queryVariant.split(" ");
        String[] nTok = normName.split(" ");
        if (qTok.length == 0 || nTok.length == 0) {
            return 0;
        }
        // Candidate name tokens plus the joined form (handles "AliReza" vs "Ali Reza").
        List<String> candidates = new ArrayList<>();
        for (String t : nTok) {
            if (!t.isEmpty()) {
                candidates.add(t);
            }
        }
        String joined = normName.replace(" ", "");
        if (!joined.isEmpty() && !candidates.contains(joined)) {
            candidates.add(joined);
        }
        if (qTok.length == 1) {
            int bestRaw = 0;
            for (String c : candidates) {
                bestRaw = Math.max(bestRaw, tokenScore(qTok[0], c));
            }
            return mapRawScore(bestRaw);
        }
        // Multi-token query: every query token should match some name token.
        int sum = 0;
        int matched = 0;
        for (String qt : qTok) {
            if (qt.isEmpty()) {
                continue;
            }
            int bestRaw = 0;
            for (String c : candidates) {
                bestRaw = Math.max(bestRaw, tokenScore(qt, c));
            }
            if (bestRaw == 0) {
                return 0;
            }
            sum += mapRawScore(bestRaw);
            matched++;
        }
        if (matched == 0) {
            return 0;
        }
        return (int) Math.round((sum / (double) matched) * 0.95);
    }

    private static int mapRawScore(int raw) {
        if (raw >= 100) {
            return 104;
        }
        if (raw >= 96) {
            return 91;
        }
        if (raw >= 92) {
            return 86;
        }
        if (raw >= 88) {
            return 84;
        }
        if (raw >= 84) {
            return 82;
        }
        if (raw >= 82) {
            return 79;
        }
        if (raw >= 80) {
            return 78;
        }
        if (raw >= 76) {
            return 74;
        }
        return 0;
    }

    private static boolean isSubsequence(String shortStr, String longStr) {
        if (shortStr.length() > longStr.length()) {
            return false;
        }
        int i = 0;
        for (int j = 0; j < longStr.length() && i < shortStr.length(); j++) {
            if (shortStr.charAt(i) == longStr.charAt(j)) {
                i++;
            }
        }
        return i == shortStr.length();
    }

    /** Raw token similarity (0..100): direct text + cross-script phonetic skeletons. */
    public static int tokenScore(String q, String name) {
        if (q == null || name == null || q.isEmpty() || name.isEmpty()) {
            return 0;
        }
        if (q.equals(name)) {
            return 100;
        }
        if (name.startsWith(q) && q.length() >= 2) {
            return 92;
        }
        if (name.contains(q) && q.length() >= 3) {
            return 84;
        }
        if (q.contains(name) && name.length() >= 3) {
            return 80;
        }
        Set<String> qKeys = keys(q);
        Set<String> nKeys = keys(name);
        int best = 0;
        for (String a : qKeys) {
            if (a.isEmpty()) {
                continue;
            }
            for (String b : nKeys) {
                if (b.isEmpty()) {
                    continue;
                }
                if (a.equals(b)) {
                    best = Math.max(best, 96);
                    continue;
                }
                int minLen = Math.min(a.length(), b.length());
                int maxLen = Math.max(a.length(), b.length());
                if (minLen >= 2 && (a.startsWith(b) || b.startsWith(a))) {
                    best = Math.max(best, 88);
                    continue;
                }
                if (minLen >= 2 && minLen * 2 >= maxLen
                        && (isSubsequence(a, b) || isSubsequence(b, a))) {
                    // e.g. ممد ("md") is a shortened form of Mohammad ("mhmd").
                    best = Math.max(best, 78);
                    continue;
                }
                if (minLen >= 3) {
                    int ed = editDistance(a, b);
                    if (ed <= 1) {
                        best = Math.max(best, 82);
                    } else if (ed <= 2 && minLen >= 5) {
                        best = Math.max(best, 76);
                    }
                }
            }
        }
        return best;
    }

    /** Consonant-skeleton keys of a normalized single token (handles Persian or Latin script). */
    public static Set<String> keys(String token) {
        Set<String> out = new LinkedHashSet<>();
        if (token == null || token.isEmpty()) {
            return out;
        }
        if (containsPersian(token)) {
            List<String> variants = new ArrayList<>();
            variants.add("");
            for (int i = 0; i < token.length(); i++) {
                char c = token.charAt(i);
                String[] opts = persianOptions(c, i == token.length() - 1);
                if (opts == null) {
                    continue;
                }
                List<String> next = new ArrayList<>();
                for (String base : variants) {
                    for (String o : opts) {
                        String merged = appendCollapsed(base, o);
                        if (!next.contains(merged)) {
                            next.add(merged);
                        }
                    }
                }
                if (next.size() > 16) {
                    next = new ArrayList<>(next.subList(0, 16));
                }
                variants = next;
            }
            for (String v : variants) {
                if (!v.isEmpty()) {
                    addWithEndVariants(out, v);
                }
            }
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < token.length(); ) {
                char c = token.charAt(i);
                char n = (i + 1 < token.length()) ? token.charAt(i + 1) : 0;
                String mapped = null;
                if (c == 'k' && n == 'h') {
                    mapped = "K";
                    i += 2;
                } else if (c == 'g' && n == 'h') {
                    mapped = "G";
                    i += 2;
                } else if (c == 's' && n == 'h') {
                    mapped = "S";
                    i += 2;
                } else if (c == 'c' && n == 'h') {
                    mapped = "C";
                    i += 2;
                } else if (c == 't' && n == 'h') {
                    mapped = "t";
                    i += 2;
                } else if (c == 'p' && n == 'h') {
                    mapped = "f";
                    i += 2;
                } else if (c == 'c' && n == 'k') {
                    mapped = "k";
                    i += 2;
                } else if (c == 'q') {
                    mapped = "G";
                    i++;
                } else if (c == 'x') {
                    mapped = "ks";
                    i++;
                } else {
                    i++;
                    if (c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y') {
                        continue;
                    }
                    if (c == 'w') {
                        mapped = "v";
                    } else if (c == 'c') {
                        mapped = "k";
                    } else if (Character.isLetterOrDigit(c)) {
                        mapped = String.valueOf(c);
                    }
                }
                if (mapped != null) {
                    sb.append(collapseTail(sb, mapped));
                }
            }
            if (sb.length() > 0) {
                addWithEndVariants(out, sb.toString());
            }
        }
        return out;
    }

    private static void addWithEndVariants(Set<String> out, String base) {
        out.add(base);
        if (base.length() >= 2 && base.endsWith("h")) {
            out.add(base.substring(0, base.length() - 1));
        }
        if (base.length() >= 2 && base.endsWith("v")) {
            out.add(base.substring(0, base.length() - 1));
        }
    }

    private static String collapseTail(StringBuilder sb, String mapped) {
        StringBuilder m = new StringBuilder();
        for (int i = 0; i < mapped.length(); i++) {
            char c = mapped.charAt(i);
            int totalLen = sb.length() + m.length();
            char prev = m.length() > 0 ? m.charAt(m.length() - 1) : (sb.length() > 0 ? sb.charAt(sb.length() - 1) : 0);
            if (totalLen > 0 && c == prev) {
                continue;
            }
            m.append(c);
        }
        return m.toString();
    }

    private static String appendCollapsed(String base, String add) {
        if (add == null || add.isEmpty()) {
            return base;
        }
        String m = collapseTail(new StringBuilder(base), add);
        return base + m;
    }

    private static String[] persianOptions(char c, boolean last) {
        switch (c) {
            case 'ا':
            case 'آ':
            case 'أ':
            case 'إ':
            case 'ٱ':
            case 'ع':
            case 'ء':
            case 'ی':
            case 'ي':
            case 'ى':
            case 'ئ':
                return new String[]{""};
            case 'و':
            case 'ؤ':
                return new String[]{"v", ""};
            case 'ب':
                return new String[]{"b"};
            case 'پ':
                return new String[]{"p"};
            case 'ت':
            case 'ط':
                return new String[]{"t"};
            case 'ث':
            case 'س':
            case 'ص':
                return new String[]{"s"};
            case 'ج':
                return new String[]{"j"};
            case 'چ':
                return new String[]{"C"};
            case 'ح':
            case 'ه':
            case 'ة':
                return new String[]{"h"};
            case 'خ':
                return new String[]{"K"};
            case 'د':
                return new String[]{"d"};
            case 'ذ':
            case 'ز':
            case 'ژ':
            case 'ض':
            case 'ظ':
                return new String[]{"z"};
            case 'ر':
                return new String[]{"r"};
            case 'ش':
                return new String[]{"S"};
            case 'غ':
            case 'ق':
                return new String[]{"G"};
            case 'ف':
                return new String[]{"f"};
            case 'ک':
            case 'ك':
                return new String[]{"k"};
            case 'گ':
                return new String[]{"g"};
            case 'ل':
                return new String[]{"l"};
            case 'م':
                return new String[]{"m"};
            case 'ن':
                return new String[]{"n"};
            default:
                // Latin/digit mixed token: fall back to its own Latin skeleton.
                if (c >= 'a' && c <= 'z') {
                    return new String[]{String.valueOf(c)};
                }
                return null;
        }
    }

    public static int editDistance(String a, String b) {
        int n = a.length();
        int m = b.length();
        if (Math.abs(n - m) > 2) {
            return 3;
        }
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[m];
    }
}
