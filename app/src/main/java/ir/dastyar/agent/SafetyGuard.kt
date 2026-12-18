package ir.dastyar.agent

/**
 * لایه‌ی دوم امنیت: حتی اگر مدل risk را «none» بگذارد، این‌جا متن دکمه و نام اپ بررسی می‌شود
 * تا قبل از پرداخت، ارسال پیام، حذف یا نصب حتماً از کاربر تأیید گرفته شود.
 */
object SafetyGuard {
    enum class Risk(val fa: String) {
        NONE(""), PAYMENT("پرداخت / خرید"), SEND_MESSAGE("فرستادن پیام"), DELETE("حذف"), INSTALL("نصب / حذف نصب")
    }

    private val payment = listOf(
        "پرداخت", "خرید", "بپرداز", "ثبت سفارش", "تکمیل سفارش", "تسویه", "شارژ کن", "انتقال وجه", "کارت به کارت", "اشتراک",
        "pay", "purchase", "buy", "checkout", "check out", "place order", "subscribe", "transfer", "confirm payment", "order now"
    )
    private val send = listOf(
        "ارسال", "بفرست", "فرستادن", "ارسال پیام", "پست کن", "انتشار", "منتشر", "توییت",
        "send", "post", "publish", "tweet", "submit"
    )
    private val delete = listOf(
        "حذف", "پاک کن", "پاک‌کردن", "پاک کردن", "سطل زباله", "دور انداختن", "بازنشانی",
        "delete", "remove", "erase", "trash", "clear data", "clear storage", "reset", "discard", "wipe"
    )
    private val install = listOf(
        "نصب", "حذف نصب", "install", "uninstall", "update all"
    )
    private val messagingPkgs = listOf(
        "whatsapp", "telegram", "org.thunderdog", "messaging", "mms", "sms", "instagram", "eitaa", "rubika",
        "bale", "soroush", "gap", "signal", "messenger", "twitter", "x.android", "gm", "email", "outlook", "skype", "viber", "discord", "slack"
    )

    private fun norm(s: String) = s.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", " ")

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
        else -> Risk.NONE
    }

    /** ریسک را از روی متن/شناسه‌ی المان هدف و نام اپ حدس می‌زند. */
    fun detect(targetText: String, packageName: String, isSubmitInMessaging: Boolean = false): Risk {
        if (targetText.isNotBlank()) {
            if (matches(targetText, install) && (packageName.contains("vending") || packageName.contains("bazaar") || packageName.contains("myket") || packageName.contains("packageinstaller") || packageName.contains("settings"))) return Risk.INSTALL
            if (matches(targetText, payment)) return Risk.PAYMENT
            if (matches(targetText, delete)) return Risk.DELETE
            if (matches(targetText, send)) return Risk.SEND_MESSAGE
            if (matches(targetText, install)) return Risk.INSTALL
        }
        if (packageName.contains("packageinstaller")) return Risk.INSTALL
        if (isSubmitInMessaging && messagingPkgs.any { packageName.lowercase().contains(it) }) return Risk.SEND_MESSAGE
        return Risk.NONE
    }

    fun isMessagingApp(pkg: String) = messagingPkgs.any { pkg.lowercase().contains(it) }
}
