package ir.dastyar.agent

/** شماره تلفن و نام مخاطب (منطق خالص، با تست واحد). */
object PhoneUtil {
    fun asciiDigits(s: String): String = buildString {
        for (c in s) append(when (c) { in '۰'..'۹' -> '0' + (c - '۰'); in '٠'..'٩' -> '0' + (c - '٠'); else -> c })
    }

    /** فقط رقم‌ها و + اول. */
    fun clean(number: String): String {
        val a = FaText.stripBidi(asciiDigits(number)).trim()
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
            // موبایل ایرانی بدون صفر اول (۹۱۲…، ۱۰ رقم)
            defaultCountry == "98" && c.startsWith("9") && c.length == 10 -> defaultCountry + c
            else -> c
        }
    }

    fun looksLikeNumber(s: String) = clean(s).count { it.isDigit() } >= 4 && FaText.stripBidi(asciiDigits(s)).trim().all { it.isDigit() || it in "+-() " }

    /** همان یکسان‌سازی مشترک (FaText)؛ نیم‌فاصله حذف می‌شود تا «علی‌رضا» و «علیرضا» یکی باشند. */
    fun normName(s: String) = FaText.normJoined(s)

    /** اسم مخاطب شامل همه‌ی کلمه‌های درخواست است؟ («علی رضا» ↔ «علیرضا» ↔ «علی‌رضا» هر سه به هم می‌خورند) */
    fun nameMatches(contactName: String, query: String): Boolean {
        val words = normName(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        val c = normName(contactName); val joined = c.replace(" ", "")
        return words.all { c.contains(it) || joined.contains(it) }
    }

    /** الگوی LIKE که بین حرف‌ها هر چیزی (نیم‌فاصله، فاصله، کشیده) را می‌پذیرد؛ فیلتر دقیق بعداً با nameMatches. */
    fun likePattern(word: String): String = "%" + word.filter { it != '%' && it != '_' }.toList().joinToString("%") + "%"

    /** همان شماره با شکل‌های متفاوت (۰۹… و +۹۸۹…) یکی حساب شود. */
    fun sameNumber(a: String, b: String): Boolean {
        val ia = international(a); val ib = international(b)
        if (ia.isEmpty() || ib.isEmpty()) return false
        // کدهای کوتاه (*123#، 110…): فقط عین هم، با * و #
        if (ia.length < 7 || ib.length < 7) {
            fun raw(x: String) = FaText.stripBidi(asciiDigits(x)).filter { it.isDigit() || it in "*#+" }
            return raw(a) == raw(b)
        }
        return ia.takeLast(10) == ib.takeLast(10)
    }
}

/**
 * انتخاب شماره از بین چند مخاطب (منطق خالص، با تست واحد).
 * نمایش و انتخاب هر دو از یک فهرست بدون تکرار (یکتا بر اساس ۱۰ رقم آخر) انجام می‌شوند تا «ردیف N» همیشه
 * همان ردیف نمایش‌داده‌شده باشد، حتی اگر یک شماره دو بار (با دو شکل یا زیر دو اسم) ذخیره شده باشد.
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
            "سیم‌کارت با EXTRA_PHONE_ACCOUNT_HANDLE انتخاب شده بود. place_call را دوباره نزن و صفحه‌ی شماره‌گیر را نبند/لغو نکن؛ فقط کوتاه بگو شماره گرفته شد ولی شروع تماس هنوز دیده نشد. نگو تماس برقرار شد."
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
