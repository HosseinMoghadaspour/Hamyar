package ir.hamyar.assistant;

import org.json.JSONArray;
import org.json.JSONObject;

/** JSON schemas for every device tool exposed to the language model. */
public final class ToolSchemas {

    private ToolSchemas() {
    }

    public static JSONArray build() {
        JSONArray tools = new JSONArray();
        try {
            JSONObject openAppProps = new JSONObject()
                    .put("app_name", new JSONObject().put("type", "string")
                            .put("description", "نام برنامه به فارسی یا انگلیسی؛ مثلاً «واتساپ»، «تلگرام»، «تنظیمات»، «دوربین»."));
            tools.put(tool("open_app",
                    "یک برنامه‌ی نصب‌شده روی گوشی را باز می‌کند. اگر نام برنامه دقیق نیست، اول list_apps را صدا بزن.",
                    openAppProps, "app_name"));

            tools.put(tool("list_apps",
                    "فهرست نام برنامه‌های قابل اجرای نصب‌شده روی گوشی را برمی‌گرداند.",
                    new JSONObject()));

            JSONObject callProps = new JSONObject()
                    .put("name", new JSONObject().put("type", "string")
                            .put("description", "نام مخاطب (مثلاً «علی» یا «مامان») یا شماره تلفن."))
                    .put("confirmed", new JSONObject().put("type", "boolean")
                            .put("description", "اگر کاربر در همین درخواست صریحاً گفته «زنگ بزن» یا در پیام قبلی تماس را تأیید کرده true بگذار؛ در غیر این صورت false بگذار تا اول شماره را بپرسی و تأیید بگیری."));
            tools.put(tool("call_contact",
                    "با یک مخاطب یا شماره تماس تلفنی برقرار می‌کند. اگر confirmed=false باشد فقط مخاطب/شماره را پیدا می‌کند و برای تأیید برمی‌گرداند. هرگز بدون درخواست صریح کاربر تماس نگیر.",
                    callProps, "name", "confirmed"));

            JSONObject smsProps = new JSONObject()
                    .put("recipient", new JSONObject().put("type", "string")
                            .put("description", "نام مخاطب یا شماره تلفن گیرنده."))
                    .put("message", new JSONObject().put("type", "string")
                            .put("description", "متن کامل پیامک به فارسی، دقیقاً با همان منظور کاربر."))
                    .put("confirmed", new JSONObject().put("type", "boolean")
                            .put("description", "اگر کاربر ارسال پیامک را صریحاً خواسته یا تأیید کرده true بگذار؛ وگرنه false تا اول تأیید بگیری."));
            tools.put(tool("send_sms",
                    "پیامک ارسال می‌کند. با confirmed=false اول گیرنده و متن را برای تأیید برمی‌گرداند. تا وقتی کاربر تأیید نکرده پیامک نفرست.",
                    smsProps, "recipient", "message", "confirmed"));

            JSONObject searchProps = new JSONObject()
                    .put("query", new JSONObject().put("type", "string")
                            .put("description", "عبارت جستجوی فارسی و کوتاه با کلیدواژه‌های اصلی."))
                    .put("query_en", new JSONObject().put("type", "string")
                            .put("description", "معادل انگلیسیِ طبیعی و کوتاهِ همان درخواست برای بررسی منابع انگلیسی. اگر کاربر انگلیسی پرسیده، همین عبارت انگلیسی را بگذار."));
            tools.put(tool("web_search",
                    "جستجوی وب دو زبانه برای اطلاعات به‌روز: اخبار، قیمت‌ها، آب‌وهوا، نتایج ورزشی، ساعت کاری، پزشکی، فنی و هر چیز جدید یا نامطمئن. همیشه هر دو فیلد query (فارسی) و query_en (انگلیسی) را بفرست تا منابع فارسی و انگلیسی هر دو بررسی شوند؛ سپس پاسخ را بر اساس هر دو دسته نتیجه بنویس.",
                    searchProps, "query", "query_en"));

            tools.put(tool("open_url",
                    "یک نشانی اینترنتی را در مرورگر گوشی باز می‌کند.",
                    new JSONObject().put("url", new JSONObject().put("type", "string")
                            .put("description", "نشانی کامل با http یا https")),
                    "url"));

            JSONObject openSearchProps = new JSONObject()
                    .put("query", new JSONObject().put("type", "string")
                            .put("description", "عبارت جستجو، دقیقاً همان چیزی که باید در گوگل یا یوتیوب جستجو شود."))
                    .put("engine", enumProp("موتور جستجو: google (گوگل) یا youtube (یوتیوب).", "google", "youtube"));
            tools.put(tool("open_search",
                    "عبارت جستجو را مستقیم در مرورگر گوشی در گوگل یا یوتیوب باز می‌کند (بدون تایپ دستی). بعد از آن با read_screen و click_text/scroll_screen نتایج را باز کن و کار را تا رسیدن به نتیجه ادامه بده.",
                    openSearchProps, "query", "engine"));

            tools.put(tool("play_music",
                    "تلاش می‌کند آهنگ/موسیقی را با نام آهنگ یا خواننده از طریق برنامه‌ی موسیقی پیش‌فرض گوشی مستقیم پخش کند. اگر گوشی یا برنامه پشتیبانی نکرد خطا برمی‌گرداند؛ در آن صورت با open_search (یوتیوب/گوگل) و ابزارهای صفحه ادامه بده تا آهنگ واقعاً پخش شود.",
                    new JSONObject().put("query", new JSONObject().put("type", "string")
                            .put("description", "نام آهنگ، خواننده یا عبارت مورد نظر برای پخش")),
                    "query"));

            JSONObject settingsProps = new JSONObject().put("section", enumProp(
                    "بخش تنظیمات مورد نظر.",
                    "wifi", "bluetooth", "sound", "display", "battery", "location", "security", "accessibility", "apps", "settings"));
            tools.put(tool("open_settings",
                    "بخش مشخصی از تنظیمات گوشی را باز می‌کند.",
                    settingsProps, "section"));

            JSONObject alarmProps = new JSONObject()
                    .put("hour", new JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 23)
                            .put("description", "ساعت (۲۴ ساعته)"))
                    .put("minute", new JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 59)
                            .put("description", "دقیقه"))
                    .put("label", new JSONObject().put("type", "string")
                            .put("description", "برچسب زنگ، مثلاً «بیدارباش» یا خالی."));
            tools.put(tool("set_alarm", "زنگ هشدار (آلارم) برای ساعت مشخص تنظیم می‌کند.", alarmProps,
                    "hour", "minute", "label"));

            JSONObject timerProps = new JSONObject()
                    .put("seconds", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 86400)
                            .put("description", "مدت زمان تایمر به ثانیه"))
                    .put("label", new JSONObject().put("type", "string").put("description", "برچسب تایمر یا خالی."));
            tools.put(tool("set_timer", "تایمر شمارش معکوس تنظیم می‌کند.", timerProps, "seconds", "label"));

            tools.put(tool("get_device_status",
                    "وضعیت فعلی گوشی: باتری، ساعت و تاریخ شمسی، اتصال اینترنت، حجم صداها و فضای خالی حافظه.",
                    new JSONObject()));

            JSONObject volumeProps = new JSONObject()
                    .put("level", new JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 100)
                            .put("description", "سطح صدا از ۰ (بی‌صدا) تا ۱۰۰ (حداکثر)"))
                    .put("stream", enumProp("نوع صدا: media (رسانه)، ring (زنگ تماس)، alarm (آلارم).", "media", "ring", "alarm"));
            tools.put(tool("set_volume", "سطح صدای گوشی را تنظیم می‌کند.", volumeProps, "level", "stream"));

            tools.put(tool("media_control",
                    "پخش‌کننده‌ی موسیقی/ویدیوی فعال را کنترل می‌کند: play_pause (پخش/توقف)، next (بعدی)، previous (قبلی).",
                    new JSONObject().put("action", enumProp("فرمان مورد نظر.", "play_pause", "next", "previous")),
                    "action"));

            tools.put(tool("toggle_flashlight",
                    "چراغ‌قوه (فلاش دوربین) را روشن یا خاموش می‌کند.",
                    new JSONObject().put("on", new JSONObject().put("type", "boolean").put("description", "true برای روشن، false برای خاموش")),
                    "on"));

            tools.put(tool("read_screen",
                    "متن و عناصر قابل مشاهده‌ی صفحه‌ی فعلی گوشی را برمی‌گرداند تا بتوانی با برنامه‌ها کار کنی. فقط وقتی سرویس دسترسی کامل فعال است کار می‌کند.",
                    new JSONObject()));

            tools.put(tool("click_text",
                    "روی عنصری از صفحه که متن یا توضیح داده‌شده را دارد کلیک می‌کند. متن را دقیقاً همان‌طور که در خواندن صفحه آمده بفرست.",
                    new JSONObject().put("text", new JSONObject().put("type", "string").put("description", "متن یا توضیح عنصر روی صفحه")),
                    "text"));

            tools.put(tool("type_text",
                    "در فیلد متنی فعال (یا اولین فیلد متنی) صفحه متن وارد می‌کند. فارسی پشتیبانی می‌شود.",
                    new JSONObject().put("text", new JSONObject().put("type", "string").put("description", "متنی که باید تایپ شود")),
                    "text"));

            tools.put(tool("scroll_screen",
                    "صفحه‌ی فعلی را به بالا یا پایین اسکرول می‌کند.",
                    new JSONObject().put("direction", enumProp("جهت اسکرول", "up", "down")),
                    "direction"));

            tools.put(tool("press_key",
                    "دکمه‌های سیستمی گوشی را می‌زند: back (بازگشت)، home (خانه)، recents (برنامه‌های اخیر)، notifications (نوار اعلان‌ها).",
                    new JSONObject().put("key", enumProp("کلید سیستمی", "back", "home", "recents", "notifications")),
                    "key"));

            tools.put(tool("add_note",
                    "یک یادداشت کوتاه را در گوشی ذخیره می‌کند (لیست خرید، کارها، ایده، شماره، قرار و...). وقتی کاربر گفت «یادداشت کن»، «یادم باشه» یا «به خاطر بسپار» از این ابزار استفاده کن و متن را کامل و مرتب بنویس.",
                    new JSONObject().put("text", new JSONObject().put("type", "string")
                            .put("description", "متن کامل یادداشت به فارسی")),
                    "text"));

            tools.put(tool("list_notes",
                    "یادداشت‌های ذخیره‌شده روی گوشی را برمی‌گرداند.",
                    new JSONObject()));

            JSONObject clearNotesProps = new JSONObject().put("confirmed", new JSONObject().put("type", "boolean")
                    .put("description", "اول false بفرست تا تعداد یادداشت‌ها را بپرسی و تأیید بگیری؛ فقط بعد از تأیید کاربر true بفرست."));
            tools.put(tool("clear_notes",
                    "همه‌ی یادداشت‌های ذخیره‌شده را پاک می‌کند. بدون تأیید کاربر پاک نکن.",
                    clearNotesProps, "confirmed"));

            JSONObject saveMemoryProps = new JSONObject()
                    .put("fact", new JSONObject().put("type", "string")
                            .put("description", "یک واقعیت کوتاه و پایدار درباره‌ی کاربر (مثلاً «اسم کاربر رضاست»، «مامانش مریم است»، «قهوه تلخ دوست دارد»)."))
                    .put("category", new JSONObject().put("type", "string")
                            .put("description", "دسته‌بندی کوتاه: identity، family، preference، routine، work، other"));
            tools.put(tool("save_memory",
                    "یک اطلاعات مهم و پایدار درباره‌ی کاربر را در حافظه‌ی بلندمدت ذخیره می‌کند تا بعداً یادت بماند. وقتی کاربر نامش، اعضای خانواده، علاقه‌ها، شغل، عادت‌ها یا ترجیحاتش را گفت، بی‌سروصدا و بدون پرسیدن تأیید ذخیره کن.",
                    saveMemoryProps, "fact", "category"));

            tools.put(tool("list_memories", "حافظه‌ی بلندمدت (اطلاعات ذخیره‌شده درباره‌ی کاربر) را نشان می‌دهد.", new JSONObject()));

            tools.put(tool("forget_memory",
                    "موارد حافظه‌ی بلندمدت را که متن یا موضوعشان شامل عبارت داده‌شده است پاک می‌کند.",
                    new JSONObject().put("query", new JSONObject().put("type", "string")
                            .put("description", "بخشی از متن یا موضوع حافظه‌ای که باید پاک شود")),
                    "query"));

            tools.put(tool("clear_memories",
                    "همه‌ی حافظه‌ی بلندمدت را پاک می‌کند. اول با confirmed=false بپرس و بعد از تأیید کاربر با confirmed=true پاک کن.",
                    new JSONObject().put("confirmed", new JSONObject().put("type", "boolean")
                            .put("description", "false برای پرسیدن تأیید، true بعد از تأیید کاربر")),
                    "confirmed"));

            tools.put(tool("search_history",
                    "در تاریخچه‌ی گفتگوها، یادداشت‌ها و حافظه‌ی بلندمدت جستجو می‌کند؛ مناسب وقتی کاربر می‌پرسد «چی گفتم درباره‌ی...» یا «قبلاً چیزی درباره‌ی ... ذخیره کردم؟».",
                    new JSONObject().put("query", new JSONObject().put("type", "string")
                            .put("description", "عبارت یا موضوع جستجو")),
                    "query"));

            tools.put(tool("read_notifications",
                    "اعلان‌های اخیر گوشی را می‌خواند (برنامه، عنوان، متن، ساعت و اینکه قابل پاسخ سریع هستند یا نه). فقط وقتی کاربر بخواهد اعلان‌هایش را بخوانی یا خلاصه کنی استفاده کن. نیاز به دسترسی «خواندن اعلان‌ها» دارد.",
                    new JSONObject().put("count", new JSONObject().put("type", "integer")
                            .put("minimum", 1).put("maximum", 15)
                            .put("description", "حداکثر تعداد اعلان‌های اخیر (پیش‌فرض ۸)")),
                    "count"));

            JSONObject replyNotifProps = new JSONObject()
                    .put("target", new JSONObject().put("type", "string")
                            .put("description", "نام برنامه یا فرستنده/عنوان اعلان؛ مثلاً whatsapp، تلگرام، «علی». اگر خالی بگذاری، جدیدترین اعلان قابل پاسخ انتخاب می‌شود."))
                    .put("message", new JSONObject().put("type", "string")
                            .put("description", "متن پاسخ که باید در پیام ارسال شود"));
            tools.put(tool("reply_notification",
                    "با قابلیت «پاسخ سریع» اندروید به یک اعلان پاسخ می‌دهد (مثلاً جواب دادن به پیام واتساپ/تلگرام از روی نوار اعلان). اول read_notifications را ببین؛ فقط وقتی کاربر صریحاً خواسته پاسخ بده. نیاز به دسترسی خواندن اعلان‌ها دارد.",
                    replyNotifProps, "target", "message"));

            tools.put(tool("list_calendar_events",
                    "رویدادهای تقویم گوشی را برای امروز، فردا یا هفته‌ی پیش‌رو برمی‌گرداند. نیاز به دسترسی تقویم دارد.",
                    new JSONObject().put("range", enumProp("بازه‌ی زمانی", "today", "tomorrow", "week")),
                    "range"));

            JSONObject addEventProps = new JSONObject()
                    .put("title", new JSONObject().put("type", "string").put("description", "عنوان رویداد"))
                    .put("start", new JSONObject().put("type", "string")
                            .put("description", "زمان شروع به وقت محلی و قالب YYYY-MM-DD HH:MM (۲۴ ساعته). با توجه به تاریخ امروز و ساعت فعلی که در اختیارت است حساب کن."))
                    .put("duration_minutes", new JSONObject().put("type", "integer").put("minimum", 5).put("maximum", 1440)
                            .put("description", "مدت رویداد به دقیقه (پیش‌فرض ۶۰)"))
                    .put("location", new JSONObject().put("type", "string").put("description", "مکان رویداد (اختیاری)"));
            tools.put(tool("add_calendar_event",
                    "یک رویداد جدید در تقویم گوشی ثبت می‌کند (با یادآور ۱۰ دقیقه قبل). زمان شروع را دقیق به شکل YYYY-MM-DD HH:MM بده. نیاز به دسترسی تقویم دارد.",
                    addEventProps, "title", "start", "duration_minutes", "location"));
        } catch (Exception e) {
            throw new RuntimeException("Failed to build tool schemas", e);
        }
        return tools;
    }

    private static JSONObject tool(String name, String description, JSONObject properties, String... required) throws Exception {
        JSONObject fn = new JSONObject();
        fn.put("name", name);
        fn.put("description", description);
        JSONObject params = new JSONObject();
        params.put("type", "object");
        params.put("properties", properties);
        JSONArray req = new JSONArray();
        for (String r : required) {
            req.put(r);
        }
        params.put("required", req);
        params.put("additionalProperties", false);
        fn.put("parameters", params);
        JSONObject t = new JSONObject();
        t.put("type", "function");
        t.put("function", fn);
        return t;
    }

    private static JSONObject enumProp(String description, String... values) throws Exception {
        JSONArray arr = new JSONArray();
        for (String v : values) {
            arr.put(v);
        }
        return new JSONObject().put("type", "string").put("description", description).put("enum", arr);
    }
}
