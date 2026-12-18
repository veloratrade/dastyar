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

/**
 * انتخاب شماره از بین چند مخاطب (منطق خالص، با تست واحد).
 * باگ 2.14: ردیف‌هایی که به کاربر نشان داده می‌شد از فهرست «بدون تکرار» (یکتا بر اساس ۱۰ رقم آخر) ساخته می‌شد،
 * ولی choice از فهرست «کامل» برداشته می‌شد؛ اگر یک شماره دو بار (با دو شکل یا زیر دو اسم) ذخیره شده بود،
 * «ردیف ۲» شماره‌ای غیر از ردیف ۲ نمایش‌داده‌شده بود. حالا نمایش و انتخاب هر دو از همین یک فهرست‌اند.
 */
object ContactPick {
    const val MAX_SHOWN = 6

    /** همان فهرستی که به کاربر نشان داده می‌شود (یکتا بر اساس شماره، حداکثر ۶ ردیف). */
    fun <T> shown(all: List<T>, number: (T) -> String): List<T> =
        all.distinctBy { PhoneUtil.international(number(it)).takeLast(10) }.take(MAX_SHOWN)

    /** ردیف شماره‌ی choice (از ۱) در همان فهرست نمایش‌داده‌شده؛ null اگر خارج از محدوده باشد. */
    fun <T> choose(all: List<T>, choice: Int, number: (T) -> String): T? {
        val s = shown(all, number)
        return if (choice in 1..s.size) s[choice - 1] else null
    }

    /** سه رقم آخر شماره برای این‌که کاربر بتواند شماره‌ها را از هم تشخیص دهد. */
    fun lastDigits(number: String, n: Int = 3): String = PhoneUtil.clean(number).filter { it.isDigit() }.takeLast(n)
}


/**
 * جمله‌های صادقانه‌ی وضعیت تماس (منطق خالص، با تست واحد).
 * فقط سه وضعیت گفته می‌شود: «در حال شماره‌گیری»، «تماس برقرار است (off-hook)» و «تماس تمام شد».
 * باز شدن صفحه‌ی شماره‌گیر یعنی «هنوز تماسی گرفته نشده». «جواب داد/اشغال بود/رد کرد» هرگز گفته نمی‌شود.
 */
object CallText {
    const val DIALING = "در حال شماره‌گیری"
    const val OFFHOOK = "تماس برقرار است (off-hook)"
    const val ENDED = "تماس تمام شد"

    /** @param evidence LINE_OFFHOOK / AUDIO_MODE / NONE (از CallMonitor.awaitDialing) */
    fun afterPlace(label: String, evidence: String, fgPackage: String): String = when (evidence) {
        "LINE_OFFHOOK" -> "${FinishGate.VERIFIED} $DIALING با $label؛ $OFFHOOK. یعنی تماس فرستاده شد، نه این‌که طرف جواب داده. " +
            "به کاربر فقط بگو «دارم به … زنگ می‌زنم»؛ هرگز نگو جواب داد، وصل شد، اشغال بود یا رد کرد."
        "AUDIO_MODE" -> "${FinishGate.VERIFIED} $DIALING با $label (گوشی به حالت تماس رفت). یعنی تماس فرستاده شد، نه این‌که طرف جواب داده. " +
            "به کاربر فقط بگو «دارم به … زنگ می‌زنم»؛ هرگز نگو جواب داد، وصل شد، اشغال بود یا رد کرد."
        else -> "NOT_CONFIRMED: تماس فرستاده شد ولی شروع تماس دیده نشد (اپ جلو: ${fgPackage.ifBlank { "نامعلوم" }}). " +
            "ممکن است صفحه‌ی انتخاب سیم‌کارت یا تأیید باز باشد؛ صفحه را ببین و اگر لازم بود از کاربر بخواه خودش تماس را بزند. نگو تماس برقرار شد."
    }

    fun dialerOnly(number: String) = "شماره‌گیر با شماره‌ی $number باز شد؛ هنوز تماسی گرفته نشده، چون اجازه‌ی تماس مستقیم نیست. " +
        "به کاربر بگو دکمه‌ی سبز تماس را خودش بزند. نگو «زنگ زدم» یا «تماس گرفتم»."

    fun ended(label: String, seconds: Long): String {
        val d = when {
            seconds < 0 -> ""
            seconds < 60 -> " (خط حدود ${seconds} ثانیه باز بود)"
            else -> " (خط حدود ${(seconds + 30) / 60} دقیقه باز بود)"
        }
        return "$ENDED: $label$d."
    }
}
