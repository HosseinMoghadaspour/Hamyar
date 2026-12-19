import ir.hamyar.assistant.TextUtil;

import java.util.List;

/** Tiny JVM test harness for the pure-Java helpers in TextUtil. */
public class TextUtilTest {

    private static int passed = 0;

    private static void eq(String name, Object actual, Object expected) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            passed++;
        } else {
            throw new AssertionError(name + " -> expected [" + expected + "] but was [" + actual + "]");
        }
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
        } else {
            throw new AssertionError(name + " -> condition failed");
        }
    }

    public static void main(String[] args) {
        // Persian normalization
        eq("normalize arabic yeh/kaf", TextUtil.normalizeFa("كتاب علي"), "کتاب علی");
        eq("normalize diacritics", TextUtil.normalizeFa("عَلَی"), "علی");
        eq("normalize zwnj", TextUtil.normalizeFa("می‌روم"), "میروم");
        eq("normalize digits", TextUtil.normalizeFa("برنامه ۲"), "برنامه 2");
        eq("normalize alef", TextUtil.normalizeFa("آبان"), "ابان");

        // Digits and phones
        eq("toPersianDigits", TextUtil.toPersianDigits("1405/09/27"), "۱۴۰۵/۰۹/۲۷");
        eq("normalizeDigits", TextUtil.normalizeDigits("۰۹۱۲۳۴۵"), "0912345");
        check("isPhoneNumber persian", TextUtil.isPhoneNumber("۰۹۱۲ ۳۴۵ ۶۷۸۹"));
        check("isPhoneNumber +98", TextUtil.isPhoneNumber("+98 912 345 6789"));
        check("isPhoneNumber rejects name", !TextUtil.isPhoneNumber("علی"));
        eq("normalizePhone", TextUtil.normalizePhone("۰۹۱۲-۳۴۵-۶۷۸۹"), "09123456789");

        // Jalali conversions (known dates)
        int[] j1 = TextUtil.gregorianToJalali(2026, 12, 18);
        eq("jalali 2026-12-18 y", j1[0], 1405);
        eq("jalali 2026-12-18 m", j1[1], 9);
        eq("jalali 2026-12-18 d", j1[2], 27);
        int[] j2 = TextUtil.gregorianToJalali(2024, 3, 20);
        eq("jalali 2024-03-20", j2[0] + "/" + j2[1] + "/" + j2[2], "1403/1/1");
        int[] j3 = TextUtil.gregorianToJalali(2025, 3, 21);
        eq("jalali 2025-03-21", j3[0] + "/" + j3[1] + "/" + j3[2], "1404/1/1");
        int[] j4 = TextUtil.gregorianToJalali(2026, 3, 21);
        eq("jalali 2026-03-21", j4[0] + "/" + j4[1] + "/" + j4[2], "1405/1/1");
        eq("jalaliDateFa", TextUtil.jalaliDateFa(1797504000000L).length() > 0, true); // just non-empty for a fixed instant

        // Speech cleanup
        String cleaned = TextUtil.speechClean("**سلام** دوست من 😊 [اینجا](https://example.com)\n- خط اول\n```code```");
        check("speech no markdown stars", !cleaned.contains("*"));
        check("speech no emoji", !cleaned.contains("😊"));
        check("speech no url markup", !cleaned.contains("http"));
        check("speech keeps words", cleaned.contains("سلام") && cleaned.contains("اینجا") && cleaned.contains("خط اول"));
        check("speech no code block", !cleaned.contains("code"));
        eq("speech empty", TextUtil.speechClean("😊😊"), "");

        // Chunking
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            longText.append("این یک جمله‌ی آزمایشی برای تقسیم متن است. ");
        }
        List<String> chunks = TextUtil.splitForSpeech(longText.toString(), 200);
        check("chunks count > 1", chunks.size() > 1);
        int totalChars = 0;
        for (String c : chunks) {
            check("chunk <= 200", c.length() <= 200);
            check("chunk not empty", c.length() > 0);
            totalChars += c.length();
        }
        check("chunks preserve content", totalChars > 1800);

        // Truncate with surrogate safety
        eq("truncate short", TextUtil.truncate("سلام", 10), "سلام");
        check("truncate ellipsis", TextUtil.truncate("سلام دنیا", 5).endsWith("…"));

        System.out.println("ALL TEXTUTIL TESTS PASSED (" + passed + " checks)");
    }
}
