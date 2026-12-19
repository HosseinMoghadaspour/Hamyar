package ir.hamyar.assistant;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java text helpers: Persian normalization, digits, Jalali date, time formatting
 * and cleaning text for speech synthesis. Kept free of Android imports so it can be
 * unit-tested on a normal JVM.
 */
public final class TextUtil {

    private static final char[] PERSIAN_DIGITS = {'۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹'};

    private static final String[] JALALI_MONTHS = {
            "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
            "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    };

    private TextUtil() {
    }

    /** Normalizes Persian/Arabic text for fuzzy comparisons (app names, contacts, commands). */
    public static String normalizeFa(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case 'ي':
                case 'ى':
                case 'ئ':
                    c = 'ی';
                    break;
                case 'ك':
                    c = 'ک';
                    break;
                case 'ة':
                case 'ۀ':
                    c = 'ه';
                    break;
                case 'أ':
                case 'إ':
                case 'آ':
                case 'ٱ':
                    c = 'ا';
                    break;
                case 'ؤ':
                    c = 'و';
                    break;
                default:
                    break;
            }
            if (c >= 0x06F0 && c <= 0x06F9) {
                c = (char) ('0' + (c - 0x06F0));
            } else if (c >= 0x0660 && c <= 0x0669) {
                c = (char) ('0' + (c - 0x0660));
            }
            boolean drop = (c >= 0x064B && c <= 0x0652) || c == 0x0670 || c == 0x0640
                    || c == 0x200C || c == 0x200D || c == 0x200E || c == 0x200F || c == 0xFEFF;
            if (drop) {
                continue;
            }
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(' ');
            }
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    /** Converts Persian and Arabic-Indic digits to ASCII digits without changing other chars. */
    public static String normalizeDigits(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= 0x06F0 && c <= 0x06F9) {
                c = (char) ('0' + (c - 0x06F0));
            } else if (c >= 0x0660 && c <= 0x0669) {
                c = (char) ('0' + (c - 0x0660));
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public static String toPersianDigits(String input) {
        if (input == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(PERSIAN_DIGITS[c - '0']);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static boolean isPhoneNumber(String raw) {
        if (raw == null) {
            return false;
        }
        String s = normalizeDigits(raw).trim();
        s = s.replace(" ", "").replace("-", "").replace("(", "").replace(")", "").replace(".", "");
        if (s.startsWith("+")) {
            s = s.substring(1);
        }
        if (s.length() < 4 || s.length() > 15) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static String normalizePhone(String raw) {
        if (raw == null) {
            return "";
        }
        String s = normalizeDigits(raw).trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isDigit(c)) {
                sb.append(c);
            } else if (c == '+' && sb.length() == 0) {
                sb.append('+');
            }
        }
        return sb.toString();
    }

    public static String timeFa(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        return toPersianDigits(pad2(c.get(Calendar.HOUR_OF_DAY)) + ":" + pad2(c.get(Calendar.MINUTE)));
    }

    public static int[] toJalali(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        return gregorianToJalali(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /** Gregorian to Jalali (Solar Hijri) conversion, valid for 1900-2100. */
    public static int[] gregorianToJalali(int gy, int gm, int gd) {
        int[] gDaysInMonth = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
        int gy2 = (gm > 2) ? (gy + 1) : gy;
        int days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100)
                + ((gy2 + 399) / 400) + gd + gDaysInMonth[gm - 1];
        int jy = -1595 + (33 * (days / 12053));
        days %= 12053;
        jy += 4 * (days / 1461);
        days %= 1461;
        if (days > 365) {
            jy += (days - 1) / 365;
            days = (days - 1) % 365;
        }
        int jm;
        int jd;
        if (days < 186) {
            jm = 1 + (days / 31);
            jd = 1 + (days % 31);
        } else {
            jm = 7 + ((days - 186) / 30);
            jd = 1 + ((days - 186) % 30);
        }
        return new int[]{jy, jm, jd};
    }

    public static String jalaliDateFa(long millis) {
        int[] j = toJalali(millis);
        return toPersianDigits(j[0] + "/" + pad2(j[1]) + "/" + pad2(j[2]));
    }

    public static String jalaliLongFa(long millis) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(millis);
        int[] j = toJalali(millis);
        String weekday;
        switch (c.get(Calendar.DAY_OF_WEEK)) {
            case Calendar.SATURDAY:
                weekday = "شنبه";
                break;
            case Calendar.SUNDAY:
                weekday = "یکشنبه";
                break;
            case Calendar.MONDAY:
                weekday = "دوشنبه";
                break;
            case Calendar.TUESDAY:
                weekday = "سه‌شنبه";
                break;
            case Calendar.WEDNESDAY:
                weekday = "چهارشنبه";
                break;
            case Calendar.THURSDAY:
                weekday = "پنج‌شنبه";
                break;
            default:
                weekday = "جمعه";
                break;
        }
        String month = JALALI_MONTHS[Math.max(0, Math.min(11, j[1] - 1))];
        return weekday + " " + toPersianDigits(String.valueOf(j[2])) + " " + month + " " + toPersianDigits(String.valueOf(j[0]));
    }

    public static String pad2(int n) {
        return (n < 10 ? "0" : "") + n;
    }

    /**
     * Turns a model reply into plain spoken text: removes markdown, links, emojis and code
     * blocks, replaces newlines with sentence pauses and collapses whitespace.
     */
    public static String speechClean(String input) {
        if (input == null) {
            return "";
        }
        String s = input;
        s = s.replaceAll("```[\\s\\S]*?```", " ");
        s = s.replace("```", " ");
        s = s.replaceAll("!?\\[([^\\]]*)\\]\\(([^)]+)\\)", "$1");
        s = s.replaceAll("https?://\\S+", " لینک ");
        s = s.replaceAll("www\\.\\S+", " لینک ");
        s = s.replaceAll("(?m)^\\s*[-*•]\\s+", "");
        s = s.replaceAll("(?m)^\\s*#+\\s*", "");
        s = s.replaceAll("[*_`#>|~]", " ");
        s = s.replaceAll("(?m)^\\s*-{2,}\\s*$", " ");

        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            boolean symbol = (cp >= 0x1F000 && cp <= 0x1FAFF)
                    || (cp >= 0x2600 && cp <= 0x27BF)
                    || (cp >= 0x2B00 && cp <= 0x2BFF)
                    || (cp >= 0xFE00 && cp <= 0xFE0F)
                    || cp == 0x200D || cp == 0x20E3
                    || (cp >= 0x1F1E6 && cp <= 0x1F1FF);
            if (symbol) {
                out.append(' ');
            } else {
                out.appendCodePoint(cp);
            }
        }
        s = out.toString();
        s = s.replaceAll("\\r?\\n+", ". ");
        s = s.replaceAll("\\s+", " ");
        s = s.replaceAll("(\\.\\s*){2,}", ". ");
        s = s.replaceAll("^[\\s.،؛:]+", "");
        return s.trim();
    }

    public static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        if (s.length() <= max) {
            return s;
        }
        int end = Math.max(0, max - 1);
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end).trim() + "…";
    }

    public static String join(List<String> parts, String sep) {
        if (parts == null || parts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    /** Splits text into chunks of at most maxLen characters, preferring sentence boundaries. */
    public static List<String> splitForSpeech(String text, int maxLen) {
        List<String> chunks = new ArrayList<>();
        if (text == null) {
            return chunks;
        }
        String remaining = text.trim();
        while (!remaining.isEmpty()) {
            if (remaining.length() <= maxLen) {
                chunks.add(remaining);
                break;
            }
            int cut = -1;
            for (String sep : new String[]{". ", "؟ ", "! ", "؛ ", "، ", " "}) {
                int idx = remaining.lastIndexOf(sep, maxLen);
                if (idx > maxLen / 3) {
                    cut = idx + (sep.equals(" ") ? 0 : 1);
                    break;
                }
            }
            if (cut <= 0) {
                cut = maxLen;
            }
            chunks.add(remaining.substring(0, cut).trim());
            remaining = remaining.substring(cut).trim();
        }
        return chunks;
    }

    public static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
