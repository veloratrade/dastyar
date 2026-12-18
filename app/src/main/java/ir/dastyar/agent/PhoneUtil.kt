package ir.dastyar.agent

/** شماره تلفن و نام مخاطب (منطق خالص، با تست واحد). */
object PhoneUtil {
    fun asciiDigits(s: String): String = buildString {
        for (c in s) append(when (c) { in '۰'..'۹' -> '0' + (c - '۰'); in '٠'..'٩' -> '0' + (c - '٠'); else -> c })
    }

    /** فقط رقم‌ها و + اول. */
    fun clean(number: String): String {
        val a = asciiDigits(number).trim()
        val plus = a.startsWith("+")
        val d = a.filter { it.isDigit() }
        return if (plus) "+$d" else d
    }

    /** برای لینک واتساپ (بدون +). شماره‌ی ۱۱ رقمی که با ۰۹ شروع شود ایرانی فرض می‌شود. */
    fun international(number: String, defaultCountry: String = "98"): String {
        val c = clean(number)
        return when {
            c.startsWith("+") -> c.drop(1)
            c.startsWith("00") -> c.drop(2)
            c.startsWith("0") && c.length == 11 -> defaultCountry + c.drop(1)
            else -> c
        }
    }

    fun looksLikeNumber(s: String) = clean(s).count { it.isDigit() } >= 4 && asciiDigits(s).all { it.isDigit() || it in "+-() " }

    fun normName(s: String) = s.replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", " ").replace(Regex("[\\u064B-\\u065F]"), "")
        .replace(Regex("\\s+"), " ").trim().lowercase()

    /** همان شماره با شکل‌های متفاوت (۰۹… و +۹۸۹…) یکی حساب شود. */
    fun sameNumber(a: String, b: String) = international(a).takeLast(10) == international(b).takeLast(10)
}
