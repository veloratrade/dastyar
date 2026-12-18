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
        "pay", "purchase", "buy", "checkout", "check out", "place order", "subscribe", "transfer", "confirm payment", "order now"
    )
    private val send = listOf(
        "ارسال", "بفرست", "فرستادن", "ارسال پیام", "پست کن", "انتشار", "منتشر", "توییت", "بازنشر",
        "send", "post", "publish", "tweet", "submit", "repost", "retweet", "reshare"
    )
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
        "bale", "nasim", "soroush", "gap", "signal", "messenger", "twitter", "x.android", "gm", "email", "outlook", "skype", "viber", "discord", "slack"
    )
    private val securityPkgs = listOf("settings", "permissioncontroller", "securitycenter", "packageinstaller", "systemui", "biometric", "devicepolicy", "lockscreen")

    fun norm(s: String) = s.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", " ").replace(Regex("\\s+"), " ").trim()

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
        val t = norm(text)
        if (callExclude.any { t.contains(norm(it)) }) return false
        if (t in callExact) return true
        return matches(text, call)
    }

    fun isSecurityPackage(pkg: String) = securityPkgs.any { pkg.lowercase().contains(it) }

    /** ریسک را از روی متن/شناسه‌ی المان هدف و نام اپ حدس می‌زند. */
    fun detect(targetText: String, packageName: String, isSubmitInMessaging: Boolean = false): Risk {
        if (targetText.isNotBlank()) {
            if (matches(targetText, install) && (packageName.contains("vending") || packageName.contains("bazaar") || packageName.contains("myket") || packageName.contains("packageinstaller") || packageName.contains("settings"))) return Risk.INSTALL
            if (matches(targetText, payment)) return Risk.PAYMENT
            if (matches(targetText, delete)) return Risk.DELETE
            if (isSecurityPackage(packageName) && matches(targetText, securitySettings)) return Risk.SETTINGS_SECURITY
            if (isCall(targetText)) return Risk.CALL
            if (matches(targetText, share)) return Risk.SHARE_FILE
            if (matches(targetText, send)) return Risk.SEND_MESSAGE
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
     */
    fun isListRow(label: String, role: String, className: String?, viewId: String?): Boolean {
        if (label.length <= 30) return false
        if (role == "Button" || (className ?: "").contains("Button")) return false
        val tokens = (viewId ?: "").substringAfter(":id/").lowercase().split(Regex("[^a-z0-9]+|(?<=[a-z])(?=[0-9])")).filter { it.isNotEmpty() }
        val risky = setOf("send", "pay", "payment", "buy", "checkout", "submit", "post", "call", "dial", "dialer", "share", "delete", "remove", "install", "confirm", "order", "purchase")
        return tokens.none { it in risky }
    }
}
