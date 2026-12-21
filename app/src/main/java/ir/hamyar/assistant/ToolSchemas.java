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
                    "wifi", "bluetooth", "data", "airplane", "sound", "dnd", "display", "battery",
                    "location", "security", "accessibility", "notification_access", "write_settings",
                    "apps", "settings"));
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
                    "وضعیت فعلی گوشی: باتری، ساعت و تاریخ شمسی، اینترنت، حجم صداها، فضای خالی حافظه، روشن/خاموش بودن صفحه، روشنایی، وای‌فای، بلوتوث، چرخش خودکار، حالت مزاحم نشوید و دسترسی‌های سیستمی.",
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

            JSONObject screenProps = new JSONObject()
                    .put("on", new JSONObject().put("type", "boolean")
                            .put("description", "true = روشن کردن صفحه، false = خاموش کردن و قفل کردن صفحه"));
            tools.put(tool("screen_control",
                    "صفحه‌ی گوشی را روشن یا خاموش/قفل می‌کند. برای «صفحه رو روشن کن» on=true و برای «صفحه رو خاموش کن / گوشی رو قفل کن» on=false بفرست. خاموش کردن صفحه نیاز به دسترسی «مدیر دستگاه» دارد (در اندروید ۹+ با دسترسی کامل هم می‌شود).",
                    screenProps, "on"));

            JSONObject brightnessProps = new JSONObject()
                    .put("level", new JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 100)
                            .put("description", "سطح روشنایی صفحه از ۰ (کم‌نور) تا ۱۰۰ (حداکثر)"))
                    .put("auto", new JSONObject().put("type", "boolean")
                            .put("description", "true = روشنایی خودکار، false = غیرخودکار؛ اختیاری"));
            tools.put(tool("set_brightness",
                    "روشنایی صفحه‌ی گوشی را تنظیم می‌کند (۰ تا ۱۰۰) یا حالت خودکار آن را روشن/خاموش می‌کند. نیاز به دسترسی «تغییر تنظیمات سیستم» دارد.",
                    brightnessProps));

            JSONObject timeoutProps = new JSONObject()
                    .put("seconds", new JSONObject().put("type", "integer").put("minimum", 5).put("maximum", 86400)
                            .put("description", "مدت زمان بی‌کاری تا خاموش شدن خودکار صفحه به ثانیه"));
            tools.put(tool("set_screen_timeout",
                    "زمان خاموش شدن خودکار صفحه پس از بی‌کاری را تنظیم می‌کند (۵ ثانیه تا ۲۴ ساعت). نیاز به دسترسی «تغییر تنظیمات سیستم» دارد.",
                    timeoutProps, "seconds"));

            tools.put(tool("set_auto_rotate",
                    "چرخش خودکار صفحه را روشن یا خاموش می‌کند. نیاز به دسترسی «تغییر تنظیمات سیستم» دارد.",
                    new JSONObject().put("on", new JSONObject().put("type", "boolean")
                            .put("description", "true برای روشن، false برای خاموش")),
                    "on"));

            tools.put(tool("toggle_wifi",
                    "وای‌فای گوشی را روشن یا خاموش می‌کند.",
                    new JSONObject().put("on", new JSONObject().put("type", "boolean")
                            .put("description", "true برای روشن کردن، false برای خاموش کردن")),
                    "on"));

            tools.put(tool("toggle_bluetooth",
                    "بلوتوث گوشی را روشن یا خاموش می‌کند.",
                    new JSONObject().put("on", new JSONObject().put("type", "boolean")
                            .put("description", "true برای روشن کردن، false برای خاموش کردن")),
                    "on"));

            JSONObject dndProps = new JSONObject().put("mode", enumProp(
                    "حالت مزاحم نشوید: off (خاموش)، silent (ساکت کامل)، priority (فقط اولویت‌دارها)، alarms (فقط زنگ‌ها).",
                    "off", "silent", "priority", "alarms"));
            tools.put(tool("set_dnd",
                    "حالت «مزاحم نشوید» (Do Not Disturb) را تنظیم می‌کند. نیاز به دسترسی «مزاحم نشوید» دارد.",
                    dndProps, "mode"));

            JSONObject routineProps = new JSONObject()
                    .put("name", new JSONObject().put("type", "string")
                            .put("description", "نام کوتاه روتین، مثلاً «گزارش صبح» یا «حالت خواب»"))
                    .put("trigger_type", enumProp("نوع تریگر روتین",
                            "time", "battery_below", "battery_above", "charging", "wifi_connected", "wifi_disconnected",
                            "screen_on", "screen_off", "headset_connected", "incoming_call", "app_opened", "sms_received"))
                    .put("trigger_value", new JSONObject().put("type", "string")
                            .put("description", "برای time ساعت HH:MM؛ برای battery_below/battery_above درصد؛ برای app_opened نام برنامه؛ برای sms_received نام فرستنده یا کلمه‌ی داخل پیامک (اختیاری)؛ برای بقیه خالی."))
                    .put("prompt", new JSONObject().put("type", "string")
                            .put("description", "کاری که همیار باید خودکار انجام دهد؛ کامل و روشن بنویس، مثلاً «اعلان‌های مهم را خلاصه کن و بگو هوا چطور است»."));
            tools.put(tool("add_routine",
                    "یک روتین خودکار می‌سازد که در زمان یا شرایط مشخص (ساعت روزانه، باتری کم/زیاد، وصل شارژر، وصل/قطع وای‌فای) خودش همیار را اجرا می‌کند و دستور را انجام می‌دهد. همیار بدون دخالت کاربر کار را انجام می‌دهد.",
                    routineProps, "name", "trigger_type", "trigger_value", "prompt"));

            tools.put(tool("list_routines", "فهرست روتین‌های خودکار ثبت‌شده را برمی‌گرداند.", new JSONObject()));

            tools.put(tool("remove_routine",
                    "یک روتین را با نام یا شماره‌اش حذف می‌کند.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام یا شماره‌ی روتین برای حذف")),
                    "name"));

            JSONObject saveMacroProps = new JSONObject()
                    .put("name", new JSONObject().put("type", "string").put("description", "نام ماکرو، مثلاً «صبح‌ها» یا «ارسال پیام به مامان»"))
                    .put("steps", new JSONObject().put("type", "string")
                            .put("description", "مراحل دقیق و کامل کاری که باید انجام شود (طبیعی و مرحله‌به‌مرحله بنویس)."));
            tools.put(tool("save_macro",
                    "یک ماکرو (مجموعه‌ی مراحل ذخیره‌شده) با نام مشخص ذخیره می‌کند تا بعداً با یک جمله اجرا شود.",
                    saveMacroProps, "name", "steps"));

            tools.put(tool("run_macro",
                    "ماکروی ذخیره‌شده را پیدا می‌کند و مراحلش را برمی‌گرداند تا همین حالا مرحله‌به‌مرحله اجرا شوند.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام ماکرو برای اجرا")),
                    "name"));

            tools.put(tool("list_macros", "فهرست ماکروهای ذخیره‌شده را برمی‌گرداند.", new JSONObject()));

            tools.put(tool("delete_macro",
                    "یک ماکرو را با نامش حذف می‌کند.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام ماکرو برای حذف")),
                    "name"));

            JSONObject readSmsProps = new JSONObject()
                    .put("count", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 30)
                            .put("description", "حداکثر تعداد پیامک‌های اخیر (پیش‌فرض ۱۰)"))
                    .put("sender", new JSONObject().put("type", "string")
                            .put("description", "نام یا شماره‌ی فرستنده برای فیلتر (اختیاری)"));
            tools.put(tool("read_sms",
                    "پیامک‌های اخیر صندوق ورودی را می‌خواند تا بتوانی خلاصه کنی یا جواب بدهی. نیاز به دسترسی «خواندن پیامک‌ها» دارد. فقط وقتی کاربر بخواهد از آن استفاده کن.",
                    readSmsProps));

            JSONObject updateEventProps = new JSONObject()
                    .put("title", new JSONObject().put("type", "string")
                            .put("description", "عنوان یا بخشی از عنوان رویداد موجود برای پیدا کردن آن"))
                    .put("new_title", new JSONObject().put("type", "string").put("description", "عنوان جدید (اختیاری)"))
                    .put("new_start", new JSONObject().put("type", "string")
                            .put("description", "زمان شروع جدید به شکل YYYY-MM-DD HH:MM (اختیاری)"))
                    .put("duration_minutes", new JSONObject().put("type", "integer").put("minimum", 5).put("maximum", 1440)
                            .put("description", "مدت جدید به دقیقه (اختیاری)"))
                    .put("location", new JSONObject().put("type", "string").put("description", "مکان جدید (اختیاری)"));
            tools.put(tool("update_calendar_event",
                    "یک رویداد موجود در تقویم را پیدا کرده و عنوان/زمان/مدت/مکان آن را ویرایش می‌کند. نیاز به دسترسی تقویم دارد.",
                    updateEventProps, "title"));

            tools.put(tool("delete_calendar_event",
                    "یک رویداد موجود در تقویم را بر اساس عنوان پیدا کرده و حذف می‌کند. نیاز به دسترسی تقویم دارد.",
                    new JSONObject().put("title", new JSONObject().put("type", "string")
                            .put("description", "عنوان یا بخشی از عنوان رویداد برای حذف")),
                    "title"));

            tools.put(tool("list_alarms_timers",
                    "فهرست آلارم‌ها و تایمرهای فعالی که همیار ساخته را با زمان باقی‌مانده برمی‌گرداند.",
                    new JSONObject()));

            tools.put(tool("cancel_alarm",
                    "یک آلارم یا تایمر را با نام/شماره لغو می‌کند. اگر نام خالی باشد نزدیک‌ترین مورد لغو می‌شود.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام، برچسب یا شماره‌ی آلارم/تایمر (اختیاری)")),
                    "name"));

            JSONObject snoozeProps = new JSONObject()
                    .put("name", new JSONObject().put("type", "string")
                            .put("description", "نام یا شماره‌ی آلارم/تایمر (اختیاری؛ خالی = آخرین مورد)"))
                    .put("minutes", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 120)
                            .put("description", "تعداد دقیقه‌ی تعویق (پیش‌فرض ۵)"));
            tools.put(tool("snooze_alarm",
                    "آلارم یا تایمر را برای چند دقیقه‌ی دیگر عقب می‌اندازد (Snooze) و زنگ فعلی را قطع می‌کند.",
                    snoozeProps));

            JSONObject locProps = new JSONObject()
                    .put("place", new JSONObject().put("type", "string")
                            .put("description", "نام مکان مثل «خانه»، «اداره»، «دانشگاه» یا «اینجا» برای موقعیت فعلی"))
                    .put("prompt", new JSONObject().put("type", "string")
                            .put("description", "کاری که هنگام رسیدن/نزدیک شدن به آن مکان باید انجام شود"))
                    .put("radius_m", new JSONObject().put("type", "integer").put("minimum", 50).put("maximum", 5000)
                            .put("description", "شعاع تشخیص به متر (پیش‌فرض ۱۵۰)"))
                    .put("latitude", new JSONObject().put("type", "number").put("description", "عرض جغرافیایی (اختیاری)"))
                    .put("longitude", new JSONObject().put("type", "number").put("description", "طول جغرافیایی (اختیاری)"))
                    .put("name", new JSONObject().put("type", "string").put("description", "نام یادآوری (اختیاری)"));
            tools.put(tool("add_location_reminder",
                    "یادآوری مکان‌محور می‌سازد: وقتی کاربر به آن مکان رسید یا نزدیکش شد، همیار خودش دیالوگ را باز می‌کند و دستور را انجام می‌دهد. نیاز به دسترسی موقعیت مکانی دارد.",
                    locProps, "place", "prompt"));

            tools.put(tool("list_location_reminders",
                    "فهرست یادآوری‌های مکان‌محور ثبت‌شده را برمی‌گرداند.", new JSONObject()));

            tools.put(tool("remove_location_reminder",
                    "یک یادآوری مکان‌محور را با نام/متن حذف می‌کند.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام یا بخشی از متن یادآوری مکان")),
                    "name"));

            JSONObject callLogProps = new JSONObject()
                    .put("count", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 30)
                            .put("description", "حداکثر تعداد تماس‌های اخیر (پیش‌فرض ۱۰)"))
                    .put("missed_only", new JSONObject().put("type", "boolean")
                            .put("description", "true = فقط تماس‌های از دست رفته"));
            tools.put(tool("read_call_log",
                    "تاریخچه‌ی تماس‌های اخیر (یا فقط تماس‌های از دست رفته) را می‌خواند. نیاز به دسترسی تاریخچه تماس‌ها دارد.",
                    callLogProps));

            tools.put(tool("call_action",
                    "روی تماس در حال اجرا عمل انجام می‌دهد: answer (پاسخ)، reject (رد)، hang_up (قطع)، speaker_on / speaker_off (بلندگو).",
                    new JSONObject().put("action", enumProp("عملیات تماس",
                            "answer", "reject", "hang_up", "speaker_on", "speaker_off")),
                    "action"));

            tools.put(tool("tap_xy",
                    "روی مختصات مشخص صفحه (پیکسل) لمس می‌کند. نیاز به دسترسی کامل دارد.",
                    new JSONObject().put("x", new JSONObject().put("type", "number").put("description", "مختصات افقی"))
                            .put("y", new JSONObject().put("type", "number").put("description", "مختصات عمودی")),
                    "x", "y"));

            tools.put(tool("long_press_xy",
                    "روی مختصات مشخص صفحه نگه می‌دارد (لمس طولانی). نیاز به دسترسی کامل دارد.",
                    new JSONObject().put("x", new JSONObject().put("type", "number").put("description", "مختصات افقی"))
                            .put("y", new JSONObject().put("type", "number").put("description", "مختصات عمودی")),
                    "x", "y"));

            JSONObject swipeProps = new JSONObject()
                    .put("x1", new JSONObject().put("type", "number").put("description", "مختصات افقی شروع"))
                    .put("y1", new JSONObject().put("type", "number").put("description", "مختصات عمودی شروع"))
                    .put("x2", new JSONObject().put("type", "number").put("description", "مختصات افقی پایان"))
                    .put("y2", new JSONObject().put("type", "number").put("description", "مختصات عمودی پایان"))
                    .put("duration_ms", new JSONObject().put("type", "integer").put("minimum", 80).put("maximum", 5000)
                            .put("description", "مدت کشیدن به میلی‌ثانیه (پیش‌فرض ۳۵۰)"));
            tools.put(tool("swipe",
                    "از یک نقطه به نقطه‌ی دیگر صفحه می‌کشد (Swipe). نیاز به دسترسی کامل دارد.",
                    swipeProps, "x1", "y1", "x2", "y2"));

            JSONObject waitProps = new JSONObject()
                    .put("text", new JSONObject().put("type", "string").put("description", "متنی که منتظر ظاهر شدنش هستی"))
                    .put("timeout_seconds", new JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 60)
                            .put("description", "حداکثر زمان انتظار به ثانیه (پیش‌فرض ۱۰)"));
            tools.put(tool("wait_for_text",
                    "تا ظاهر شدن یک متن روی صفحه‌ی فعلی صبر می‌کند (مناسب وقتی برنامه کند باز می‌شود یا صفحه در حال بارگذاری است). نیاز به دسترسی کامل دارد.",
                    waitProps, "text"));

            tools.put(tool("get_clipboard",
                    "متن فعلی کلیپ‌بورد گوشی را برمی‌گرداند.", new JSONObject()));

            tools.put(tool("set_clipboard",
                    "یک متن را در کلیپ‌بورد گوشی کپی می‌کند.",
                    new JSONObject().put("text", new JSONObject().put("type", "string").put("description", "متن برای کپی")),
                    "text"));

            tools.put(tool("start_macro_recording",
                    "ضبط واقعی یک ماکرو را شروع می‌کند: از این لحظه لمس‌ها، لمس‌های طولانی و تایپ‌های کاربر در برنامه‌ها ضبط می‌شوند تا با stop_macro_recording ذخیره شوند. نیاز به دسترسی کامل دارد.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام ماکرو، مثلاً «ارسال پیام به مامان»")),
                    "name"));

            tools.put(tool("stop_macro_recording",
                    "ضبط ماکرو را تمام و مراحل ضبط‌شده را با نام مشخص ذخیره می‌کند.",
                    new JSONObject().put("name", new JSONObject().put("type", "string")
                            .put("description", "نام ماکرو (اختیاری؛ همان نام شروع ضبط)"))));

            JSONObject cameraProps = new JSONObject().put("question", new JSONObject().put("type", "string")
                    .put("description", "سؤالی که درباره‌ی تصویر دوربین داری؛ مثلاً «این چیه؟» یا «این نوشته رو بخون»"));
            tools.put(tool("look_at_camera",
                    "با دوربین عقب گوشی یک عکس می‌گیرد و با مدل بینایی تحلیل می‌کند (تشخیص اشیا، خواندن متن، توضیح صحنه). نیاز به دسترسی دوربین و اینترنت دارد.",
                    cameraProps));

            JSONObject httpProps = new JSONObject()
                    .put("url", new JSONObject().put("type", "string")
                            .put("description", "نشانی کامل https برای درخواست"))
                    .put("method", enumProp("متد HTTP", "GET", "POST", "PUT"))
                    .put("body", new JSONObject().put("type", "string")
                            .put("description", "بدنه‌ی JSON برای POST/PUT (اختیاری)"));
            tools.put(tool("http_request",
                    "یک درخواست HTTPS ارسال می‌کند (وب‌هوک، Home Assistant، APIهای شخصی و اتوماسیون). فقط https مجاز است.",
                    httpProps, "url", "method"));

            tools.put(tool("list_recent_actions",
                    "گزارش کارهایی که همیار اخیراً انجام داده (ابزار، خلاصه‌ی ورودی، موفق/ناموفق) را برمی‌گرداند.",
                    new JSONObject().put("count", new JSONObject().put("type", "integer")
                            .put("minimum", 1).put("maximum", 50).put("description", "تعداد موارد اخیر (پیش‌فرض ۱۵)"))));

            tools.put(tool("save_journal",
                    "خلاصه یا ژورنال روز را ذخیره می‌کند (مثلاً خلاصه‌ی کارهای امروز، احساسات یا اتفاق‌های مهم).",
                    new JSONObject().put("content", new JSONObject().put("type", "string")
                            .put("description", "متن کامل ژورنال/خلاصه‌ی روز")),
                    "content"));

            tools.put(tool("list_journal",
                    "ژورنال‌ها/خلاصه‌های روزانه‌ی ذخیره‌شده را برمی‌گرداند.",
                    new JSONObject().put("count", new JSONObject().put("type", "integer")
                            .put("minimum", 1).put("maximum", 60).put("description", "تعداد روزهای اخیر (پیش‌فرض ۱۰)"))));

            tools.put(tool("run_scene",
                    "یک صحنه‌ی آماده را اجرا می‌کند: sleep (خواب: DND ساکت، نور کم، بدون چرخش، خاموشی سریع)، morning (صبح)، work (کار)، home (خانه)، driving (رانندگی)، cinema (سینما).",
                    new JSONObject().put("scene", enumProp("نام صحنه",
                            "sleep", "morning", "work", "home", "driving", "cinema")),
                    "scene"));

            tools.put(tool("look_at_screen",
                    "از صفحه‌ی فعلی گوشی اسکرین‌شات می‌گیرد و با مدل بینایی تحلیل می‌کند (خواندن متن صفحه، فهمیدن بازی/برنامه‌ای که عناصر آن قابل خواندن نیستند، پیدا کردن دکمه). نیاز به فعال بودن «دیدن تصویری صفحه» در تنظیمات دارد.",
                    new JSONObject().put("question", new JSONObject().put("type", "string")
                            .put("description", "سؤال یا کاری که روی تصویر صفحه می‌خواهی؛ مثلاً «این صفحه چیه؟» یا «دکمه‌ی تایید کجاست؟»"))));

            JSONObject addTaskProps = new JSONObject()
                    .put("title", new JSONObject().put("type", "string").put("description", "عنوان کار"))
                    .put("due", new JSONObject().put("type", "string")
                            .put("description", "زمان سررسید (اختیاری): YYYY-MM-DD HH:MM یا HH:MM؛ اگر بدهی یادآور آلارم هم ساخته می‌شود."))
                    .put("remind", new JSONObject().put("type", "boolean")
                            .put("description", "ساختن یادآور برای زمان سررسید (پیش‌فرض true)"));
            tools.put(tool("add_task",
                    "یک کار/تودو به فهرست کارها اضافه می‌کند و اگر زمان دارد یادآور هم می‌سازد.",
                    addTaskProps, "title"));

            tools.put(tool("list_tasks",
                    "فهرست کارهای انجام‌نشده (یا همه با include_done=true) را برمی‌گرداند.",
                    new JSONObject().put("include_done", new JSONObject().put("type", "boolean")
                            .put("description", "true = کارهای انجام‌شده هم نمایش داده شوند"))));

            tools.put(tool("complete_task",
                    "یک کار را با عنوان یا شماره‌اش تیک «انجام شد» می‌زند و یادآور مربوطه را لغو می‌کند.",
                    new JSONObject().put("title", new JSONObject().put("type", "string")
                            .put("description", "عنوان یا شماره‌ی کار")),
                    "title"));

            tools.put(tool("delete_task",
                    "یک کار را با عنوان یا شماره‌اش حذف می‌کند.",
                    new JSONObject().put("title", new JSONObject().put("type", "string")
                            .put("description", "عنوان یا شماره‌ی کار")),
                    "title"));

            JSONObject freeProps = new JSONObject()
                    .put("date", new JSONObject().put("type", "string")
                            .put("description", "تاریخ میلادی YYYY-MM-DD (خالی = امروز)"))
                    .put("duration_minutes", new JSONObject().put("type", "integer").put("minimum", 15).put("maximum", 480)
                            .put("description", "مدت زمان لازم به دقیقه (پیش‌فرض ۶۰)"))
                    .put("day_start", new JSONObject().put("type", "string").put("description", "ساعت شروع بازه (پیش‌فرض 09:00)"))
                    .put("day_end", new JSONObject().put("type", "string").put("description", "ساعت پایان بازه (پیش‌فرض 22:00)"));
            tools.put(tool("find_free_time",
                    "در تقویم بررسی می‌کند و چند زمان خالی مناسب برای قرار/جلسه پیشنهاد می‌دهد (تشخیص تداخل). نیاز به دسترسی تقویم دارد.",
                    freeProps));

            JSONObject haProps = new JSONObject()
                    .put("entity_id", new JSONObject().put("type", "string")
                            .put("description", "شناسه‌ی موجودیت Home Assistant مثل light.living_room یا switch.tv"))
                    .put("action", enumProp("عملیات", "turn_on", "turn_off", "toggle"));
            tools.put(tool("home_assistant",
                    "دستور به Home Assistant می‌فرستد (روشن/خاموش/تغییر وضعیت چراغ، پریز، صحنه و...). نیاز به تنظیم آدرس و توکن Home Assistant در تنظیمات همیار دارد.",
                    haProps, "entity_id", "action"));

            tools.put(tool("security_report",
                    "گزارش وضعیت دسترسی‌ها، حالت‌های امنیتی/خصوصی و مصرف تقریبی را برمی‌گرداند.",
                    new JSONObject()));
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
        try {
            if (!properties.has("voice_pin")) {
                properties.put("voice_pin", new JSONObject().put("type", "string")
                        .put("description", "رمز صوتی اختیاری؛ فقط اگر در تنظیمات رمز صوتی فعال است و کاربر آن را گفت، برای کارهای حساس بفرست."));
            }
        } catch (Exception ignored) {
        }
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
