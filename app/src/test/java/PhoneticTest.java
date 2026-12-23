import ir.hamyar.assistant.Phonetic;
import ir.hamyar.assistant.TextUtil;

import java.util.List;

/** JVM tests for bilingual/fuzzy name matching (Persian speech vs English-stored contacts). */
public class PhoneticTest {

    private static int checks = 0;

    private static void check(String name, boolean cond) {
        if (!cond) {
            throw new AssertionError("FAILED: " + name);
        }
        checks++;
    }

    private static String n(String s) {
        return TextUtil.normalizeFa(s);
    }

    public static void main(String[] args) {
        // Persian name <-> English stored name (phonetic skeleton)
        String[][] pairs = {
                {"علی", "Ali"}, {"حسین", "Hossein"}, {"حسین", "Hussein"}, {"حسن", "Hassan"},
                {"محمد", "Mohammad"}, {"محمد", "Muhammad"}, {"سارا", "Sara"}, {"سارا", "Sarah"},
                {"رضا", "Reza"}, {"زهرا", "Zahra"}, {"مریم", "Maryam"}, {"فاطمه", "Fatemeh"},
                {"فاطمه", "Fatima"}, {"امیر", "Amir"}, {"مهدی", "Mehdi"}, {"نوید", "Navid"},
                {"امید", "Omid"}, {"یوسف", "Yousef"}, {"خسرو", "Khosrow"}, {"کوروش", "Kourosh"},
                {"نرگس", "Narges"}, {"پریسا", "Parisa"}, {"شیرین", "Shirin"}, {"یاسمن", "Yasaman"}
        };
        for (String[] p : pairs) {
            int score = Phonetic.queryNameScore(n(p[0]), n(p[1]));
            check("cross-script match " + p[0] + " <-> " + p[1] + " (score=" + score + ")", score >= 84);
            // and the reverse direction
            int rev = Phonetic.queryNameScore(n(p[1]), n(p[0]));
            check("reverse match " + p[1] + " <-> " + p[0] + " (score=" + rev + ")", rev >= 84);
        }

        // Similar but not identical spelling (accent / colloquial shortening)
        int fuzzy = Phonetic.queryNameScore(n("ممد"), n("Mohammad"));
        check("fuzzy ممد ~ Mohammad (score=" + fuzzy + ")", fuzzy >= 74);
        int fuzzy2 = Phonetic.queryNameScore(n("علی"), n("Ali Reza"));
        check("علی inside Ali Reza (score=" + fuzzy2 + ")", fuzzy2 >= 84);

        // Relation aliases: Persian relation word -> English contact names
        String[] momAliases = Phonetic.expandQuery(n("مامان")).toArray(new String[0]);
        boolean hasMom = false, hasMother = false;
        for (String a : momAliases) {
            if (a.equals("mom")) hasMom = true;
            if (a.equals("mother")) hasMother = true;
        }
        check("مامان expands to mom", hasMom);
        check("مامان expands to mother", hasMother);
        check("مامان matches Mom", Phonetic.queryNameScore(n("mom"), n("Mom")) >= 100);
        check("مامان matches Mother via alias", Phonetic.queryNameScore(n("mother"), n("Mother")) >= 100);
        check("مامان matches Mami via alias", Phonetic.queryNameScore(n("mama"), n("Mami")) >= 74);
        check("بابا expands to dad", Phonetic.expandQuery(n("بابا")).contains("dad"));
        check("به مامان expands to mom", Phonetic.expandQuery(n("به مامان")).contains("mom"));
        check("داداش expands to brother", Phonetic.expandQuery(n("داداش")).contains("brother"));
        check("خاله expands to aunt", Phonetic.expandQuery(n("خاله")).contains("aunt"));

        // Multi-word names
        int multi = Phonetic.queryNameScore(n("محمد رضا"), n("Mohammad Reza"));
        check("multi-word محمد رضا ~ Mohammad Reza (score=" + multi + ")", multi >= 84);
        int multiFa = Phonetic.queryNameScore(n("علی رضایی"), n("Ali Rezaei"));
        check("multi-word علی رضایی ~ Ali Rezaei (score=" + multiFa + ")", multiFa >= 84);

        // Unrelated names must not match strongly
        int neg = Phonetic.queryNameScore(n("علی"), n("Sara"));
        check("unrelated علی vs Sara low (score=" + neg + ")", neg < 74);

        // Unchanged direct matches still work
        check("direct Persian", Phonetic.queryNameScore(n("علی"), n("علی")) >= 100);
        check("direct English", Phonetic.queryNameScore(n("Ali"), n("Ali")) >= 100);

        System.out.println("ALL PHONETIC TESTS PASSED (" + checks + " checks)");
    }
}
