package ir.hamyar.assistant;

/** Detects local conversation-control commands such as «چت رو ببند» or «خداحافظ». */
public final class ConversationCommands {

    private ConversationCommands() {
    }

    public static boolean isCloseCommand(String raw) {
        if (raw == null) {
            return false;
        }
        String norm = TextUtil.normalizeFa(raw).replace('\u200c', ' ').trim();
        norm = norm.replaceAll("[.!؟?،,؛;]+", " ").replaceAll("\\s+", " ").trim();
        if (norm.isEmpty() || norm.length() > 60) {
            return false;
        }
        String[] strong = {
                "چت رو ببند", "چت را ببند", "چت رو بستن", "بستن چت", "چت رو ببندش",
                "گفتگو رو ببند", "گفتگو را ببند", "گفتگو رو بستن",
                "دیالوگ رو ببند", "دیالوگ را ببند", "پنجره رو ببند", "پنجره را ببند",
                "برنامه رو ببند", "برنامه را ببند", "همیار رو ببند", "همیار را ببند",
                "خداحافظ", "خداحافظی", "فعلا", "فعلاً", "بای بای", "بای",
                "خاموش شو", "ساکت شو", "توقف", "دیگه ادامه نده", "ادامه نده",
                "کافیه", "کافی است", "کافی هست", "بسه", "بس کن", "بستن",
                "ببندش", "ببند", "تمام", "تموم", "تمومه", "دیگه بس"
        };
        for (String p : strong) {
            if (norm.equals(p)) {
                return true;
            }
        }
        // Short phrases containing an explicit close target.
        if (norm.length() <= 35) {
            boolean hasClose = norm.contains("ببند") || norm.contains("بستن") || norm.contains("بسته شود")
                    || norm.contains("خداحافظ") || norm.contains("ادامه نده");
            boolean hasTarget = norm.contains("چت") || norm.contains("گفتگو") || norm.contains("دیالوگ")
                    || norm.contains("پنجره") || norm.contains("برنامه") || norm.contains("همیار")
                    || norm.contains("صفحه") || norm.contains("مکالمه");
            if (hasClose && hasTarget) {
                return true;
            }
        }
        return false;
    }
}
