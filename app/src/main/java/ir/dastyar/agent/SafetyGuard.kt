package ir.dastyar.agent

/**
 * لایه‌ی دوم امنیت: حتی اگر مدل risk را «none» بگذارد، این‌جا متن دکمه و نام اپ بررسی می‌شود
 * تا قبل از پرداخت، ارسال پیام، تماس، اشتراک فایل، تنظیمات امنیتی، حذف یا نصب حتماً از کاربر تأیید گرفته شود.
 * (منطق خالص، با تست واحد)
 */
object SafetyGuard {
    enum class Risk(val fa: String) {
        NONE(""), PAYMENT("پرداخت / خرید"), SEND_MESSAGE("فرستادن پیام"), DELETE("حذف"), INSTALL("نصب / حذف نصب"),
        CALL("تماس تلفنی"), SHARE_FILE("اشتراک‌گذاری فایل یا محتوا"), SETTINGS_SECURITY("تنظیمات امنیتی / مجوزها")
    }

    // «اشتراک» تنها حذف شد چون «اشتراک‌گذاری» را پرداخت حساب می‌کرد؛ فقط ترکیب‌های پولی آن ماندند
    private val payment = listOf(
        "پرداخت", "خرید", "بپرداز", "ثبت سفارش", "تکمیل سفارش", "تسویه", "شارژ کن", "انتقال وجه", "کارت به کارت",
        "خرید اشتراک", "تمدید اشتراک", "فعال سازی اشتراک",
        "انتقال", "واریز", "برداشت وجه",
        "pay", "payment", "purchase", "buy", "checkout", "check out", "place order", "place your order", "complete order", "confirm order",
        "transfer", "confirm payment", "order now", "subscribe now", "start subscription", "start free trial"
    )
    private val send = listOf(
        "ارسال", "بفرست", "فرستادن", "ارسال پیام", "پست کن", "انتشار", "منتشر", "توییت", "بازنشر",
        "send", "publish", "tweet", "submit", "repost", "retweet", "reshare"
    )
    /** «Post/پست» فقط در اپ‌های پیام‌رسان/اجتماعی ارسال است (در فروشگاه یا خبرخوان یعنی «نوشته/آگهی»). */
    private val socialPost = listOf("post", "پست")
    private val socialPkgs = listOf("reddit", "facebook", "katana", "threads", "tumblr", "mastodon", "bluesky", "pinterest", "tiktok", "musically", "vk", "quora")

    /**
     * اسم صفحه/بخش‌هایی که واژه‌ی خطر دارند ولی خودشان اقدام نیستند (باز کردن سبد خرید، صفحه‌ی روش پرداخت، برداشتن فیلتر…).
     * پیش از تطبیق از متن برداشته می‌شوند؛ دکمه‌ی واقعی (پرداخت، ثبت سفارش، ارسال) هنوز تأیید می‌خواهد.
     */
    private val benign = listOf(
        "سبد خرید", "سبد خریدم", "روش پرداخت", "روش های پرداخت", "روشهای پرداخت", "شیوه پرداخت", "تاریخچه خرید", "تاریخچه پرداخت", "تاریخچه سفارش",
        "سوابق خرید", "سوابق پرداخت", "خریدهای من", "خرید های من", "ارسال رایگان", "هزینه ارسال", "زمان ارسال", "روش ارسال", "شیوه ارسال", "نحوه ارسال",
        "حذف فیلتر", "حذف فیلترها", "حذف همه فیلترها", "پاک کردن فیلتر", "پاک کردن فیلترها", "پاک کردن جستجو", "پاک کردن جست و جو", "حذف جستجو", "حذف متن جستجو",
        "shopping cart", "my cart", "view cart", "go to cart", "payment methods", "payment method", "purchase history", "order history", "payment history",
        "free shipping", "free delivery", "shipping cost", "clear search", "clear filter", "clear filters", "remove filter", "remove filters", "clear all filters",
        "remove ads", "subscriptions"
    )
    private fun stripBenign(text: String): String {
        var t = " " + norm(text) + " "
        for (b in benign.sortedByDescending { it.length }) {
            val nb = norm(b)
            t = if (nb.all { it.code < 128 }) Regex("(^|[^a-z])" + Regex.escape(nb) + "(?=$|[^a-z])").replace(t, "$1 ") else t.replace(nb, " ")
        }
        return t.replace(Regex("\\s+"), " ").trim()
    }
    fun isSocialApp(pkg: String) = isMessagingApp(pkg) || socialPkgs.any { pkg.lowercase().contains(it) }
    private val delete = listOf(
        "حذف", "پاک کن", "پاک‌کردن", "پاک کردن", "سطل زباله", "دور انداختن", "بازنشانی",
        "delete", "remove", "erase", "trash", "clear data", "clear storage", "reset", "discard", "wipe"
    )
    private val install = listOf("نصب", "حذف نصب", "install", "uninstall", "update all")
    private val call = listOf(
        "برقراری تماس", "تماس صوتی", "تماس تصویری", "زنگ بزن", "تماس بگیر", "شماره گیری",
        "call", "dial", "voice call", "video call", "call_button", "dial_button", "callbutton"
    )
    private val callExact = setOf("تماس", "call")
    private val callExclude = listOf("call log", "calls", "تماس ها", "سابقه تماس", "تاریخچه تماس", "مخاطبین")
    private val share = listOf("اشتراک گذاری", "اشتراک‌گذاری", "هم رسانی", "share", "share file", "send file", "ارسال فایل")
    private val securitySettings = listOf(
        "قفل صفحه", "اثر انگشت", "تشخیص چهره", "رمز عبور", "گذرواژه", "الگو", "مدیر دستگاه", "برنامه های سرپرست دستگاه", "دسترس پذیری",
        "منابع ناشناس", "نصب برنامه های ناشناس", "گزینه های برنامه نویس", "اشکال زدایی usb", "دسترسی به همه فایل ها", "مجوز", "اجازه دادن", "اجازه دهید",
        "screen lock", "fingerprint", "face unlock", "password", "pin", "pattern", "device admin", "accessibility", "unknown sources",
        "install unknown apps", "developer options", "usb debugging", "all files access", "permission", "allow", "smart lock", "find my device", "vpn", "encryption"
    )
    private val messagingPkgs = listOf(
        "whatsapp", "telegram", "org.thunderdog", "messaging", "mms", "sms", "instagram", "eitaa", "rubika",
        "bale", "nasim", "soroush", "gap", "signal", "messenger", "twitter", "x.android", "gm", "email", "outlook", "skype", "viber", "discord", "slack",
        "orca", "tencent.mm", "jp.naver.line", "snapchat", "threema", "com.google.android.apps.dynamite", "teams", "linkedin"
    )
    private val securityPkgs = listOf("settings", "permissioncontroller", "securitycenter", "packageinstaller", "systemui", "biometric", "devicepolicy", "lockscreen")

    /** یکسان‌سازی: ي/ى/ك/ۀ/أ عربی، کشیده (ـ)، اعراب و نویسه‌های جهت حذف یا یکی می‌شوند؛ نیم‌فاصله فاصله می‌شود. */
    fun norm(s: String) = FaText.norm(s)

    private fun matches(text: String, words: List<String>): Boolean {
        val t = norm(text)
        return words.any { w ->
            val nw = norm(w)
            if (nw.all { it.code < 128 }) Regex("(^|[^a-z])" + Regex.escape(nw) + "($|[^a-z])").containsMatchIn(t)
            else t.contains(nw)
        }
    }

    fun parseModelRisk(s: String?): Risk = when (s?.lowercase()) {
        "payment" -> Risk.PAYMENT
        "send_message" -> Risk.SEND_MESSAGE
        "delete" -> Risk.DELETE
        "install" -> Risk.INSTALL
        "call" -> Risk.CALL
        "share", "share_file" -> Risk.SHARE_FILE
        "security_settings", "settings_security" -> Risk.SETTINGS_SECURITY
        else -> Risk.NONE
    }

    private fun isCall(text: String): Boolean {
        // «calls»/«مخاطبین»… فقط خودشان کنار گذاشته می‌شوند، نه کل برچسب: «Call back (missed calls)» هنوز تماس است
        var t = norm(text)
        for (x in callExclude) {
            val nx = norm(x)
            t = if (nx.all { it.code < 128 }) Regex("(^|[^a-z])" + Regex.escape(nx) + "(?=$|[^a-z])").replace(t, "$1 ") else t.replace(nx, " ")
        }
        t = t.replace(Regex("\\s+"), " ").trim()
        if (t in callExact) return true
        return matches(t, call)
    }

    fun isSecurityPackage(pkg: String) = securityPkgs.any { pkg.lowercase().contains(it) }

    /** ریسک را از روی متن/شناسه‌ی المان هدف و نام اپ حدس می‌زند. */
    fun detect(targetText0: String, packageName: String, isSubmitInMessaging: Boolean = false): Risk {
        val targetText = if (targetText0.isBlank()) targetText0 else stripBenign(targetText0)
        if (targetText.isNotBlank()) {
            if (matches(targetText, install) && (packageName.contains("vending") || packageName.contains("bazaar") || packageName.contains("myket") || packageName.contains("packageinstaller") || packageName.contains("settings"))) return Risk.INSTALL
            if (matches(targetText, payment)) return Risk.PAYMENT
            if (matches(targetText, delete)) return Risk.DELETE
            if (isSecurityPackage(packageName) && matches(targetText, securitySettings)) return Risk.SETTINGS_SECURITY
            if (isCall(targetText)) return Risk.CALL
            if (matches(targetText, share)) return Risk.SHARE_FILE
            if (matches(targetText, send)) return Risk.SEND_MESSAGE
            if (matches(targetText, socialPost) && isSocialApp(packageName)) return Risk.SEND_MESSAGE
            if (matches(targetText, install)) return Risk.INSTALL
        }
        if (packageName.contains("packageinstaller")) return Risk.INSTALL
        if (isSubmitInMessaging && messagingPkgs.any { packageName.lowercase().contains(it) }) return Risk.SEND_MESSAGE
        return Risk.NONE
    }

    fun isMessagingApp(pkg: String) = messagingPkgs.any { pkg.lowercase().contains(it) }

    /**
     * آیا این المان یک ردیف فهرست است (مثل یک چت در تلگرام) که متن بلندش نباید تشخیص خودکار را فعال کند؟
     * فقط وقتی برچسب بلند است، المان دکمه نیست و شناسه‌اش نشانی از ارسال/پرداخت/تماس ندارد.
     * ردیفی که پیش‌نمایشش واژه‌ی خطر دارد («علی: پرداخت رو انجام دادم») باز هم ردیف است؛ فقط وقتی خودِ برچسب
     * با یک فعلِ اقدام شروع می‌شود (دکمه‌ی WebView «Pay 1,250,000 Rial now…»، «ارسال پیام به…»، «Delete all…») ردیف نیست.
     */
    fun isListRow(label: String, role: String, className: String?, viewId: String?): Boolean {
        if (label.length <= 30) return false
        if (role == "Button" || (className ?: "").contains("Button")) return false
        val tokens = (viewId ?: "").substringAfter(":id/").lowercase().split(Regex("[^a-z0-9]+|(?<=[a-z])(?=[0-9])")).filter { it.isNotEmpty() }
        val risky = setOf("send", "pay", "payment", "buy", "checkout", "submit", "post", "call", "dial", "dialer", "share", "delete", "remove", "install", "confirm", "order", "purchase")
        if (tokens.any { it in risky }) return false
        return !startsWithAction(label)
    }

    /** برچسب با خودِ فعل اقدام شروع می‌شود؟ (دو کلمه‌ی اول، بعد از برداشتن اسم صفحه‌های بی‌خطر) */
    fun startsWithAction(label: String): Boolean {
        val head = norm(label).split(' ').filter { it.isNotBlank() }.take(2).joinToString(" ")
        return head.isNotBlank() && detect(head, "") != Risk.NONE
    }

    private val searchHints = listOf("search", "جستجو", "جست و جو", "جست‌وجو", "url_bar", "omnibox", "address bar", "search or type",
        "دنبال", "کجا", "مقصد", "مبدا", "find", "where", "query", "location", "destination", "address", "نشانی", "آدرس")
    /** فیلدهایی که Enter در آن‌ها کسی را خبر نمی‌کند: ورود، ترجمه، ماشین‌حساب، عنوان یادداشت… */
    private val nonSendHints = listOf("phone number", "username", "email", "password", "login", "sign in", "enter text", "translate", "title", "amount", "مبلغ",
        "شماره", "نام کاربری", "ایمیل", "رمز", "ورود", "عنوان", "ترجمه", "calculator", "calc", "formula", "otp", "code", "کد")
    /** فیلدهای پیام/نظر/پاسخ: Enter در این‌ها واقعاً چیزی برای کسی می‌فرستد. */
    private val messageHints = listOf("message", "comment", "reply", "caption", "chat", "compose", "write a", "type a", "say something", "tweet", "post",
        "پیام", "نظر", "پاسخ", "کامنت", "بنویس", "دیدگاه", "توضیح", "messagebox", "msg", "input_message", "edit_message", "chat_input", "compose_text")

    /** فیلد جست‌وجو یا نوار نشانی مرورگر است؟ (زدن Enter در آن چیزی برای کسی نمی‌فرستد) */
    fun isSearchField(viewId: String?, hint: String?, label: String?): Boolean {
        val t = norm(listOf(viewId, hint, label).joinToString(" ") { it ?: "" })
        return searchHints.any { t.contains(norm(it)) }
    }

    private fun hintHas(viewId: String?, hint: String?, label: String?, words: List<String>): Boolean {
        val t = norm(listOf(viewId?.substringAfter(":id/")?.replace('_', ' '), viewId?.substringAfter(":id/"), hint, label).joinToString(" ") { it ?: "" })
        return words.any { w -> val nw = norm(w); if (nw.all { it.code < 128 }) Regex("(^|[^a-z])" + Regex.escape(nw)).containsMatchIn(t) else t.contains(nw) }
    }

    /**
     * ریسک type_text با submit=true.
     * Enter فقط وقتی «ارسال» است که فیلد پیام/نظر/پاسخ باشد، یا اپ پیام‌رسان باشد و فیلد ورود/جست‌وجو نباشد.
     * جست‌وجو، نشانی، مقصد سفر، ورود، ترجمه، ماشین‌حساب و عنوان یادداشت دیگر تأیید نمی‌خواهند.
     */
    fun submitRisk(packageName: String, viewId: String?, hint: String?, label: String?): Risk {
        if (packageName.contains("packageinstaller")) return Risk.INSTALL
        val isMsgField = hintHas(viewId, hint, label, messageHints)
        if (isSearchField(viewId, hint, label) && !isMsgField) return Risk.NONE
        if (isMsgField) return Risk.SEND_MESSAGE
        if (hintHas(viewId, hint, label, nonSendHints)) return Risk.NONE
        return if (isMessagingApp(packageName)) Risk.SEND_MESSAGE else Risk.NONE
    }
}
