package ir.dastyar.agent

/*
 * ۲.۳۲.۱۱ — قانون‌های تازه از لاگ‌های گوشی ۲.۳۲.۱۰ (۲۳:۴۳–۲۳:۴۸). هر قانون یک نقطه‌ی تصمیم؛ جدول در docs/specs/policy-rules.md §18–§25.
 *  §18 [ToolOutcome]   هر جمله‌ی نتیجه از کد واقعی نتیجه‌ی ابزار؛ نتیجه‌ی ناموفق هرگز «انجام شد» گفته نمی‌شود
 *  §19 [SimAnswer]     جواب «با کدوم سیم‌کارت؟» با رونویسی خراب هم فهمیده می‌شود؛ نامفهوم ⇒ یک بار دیگر می‌پرسد
 *  §20 [CallConfirm]   تماس صریحِ صاحب گوشیِ تأییدشده با مخاطب قطعی ⇒ بی «زنگ بزنم؟»؛ سؤال‌های لازم در یک جمله
 *  §21 [YesNoTurn]     هر سؤال بله/نهی ولورا ⇒ جواب با همان قانون تأیید §11 (نه دروازه‌ی نوبت)
 *  §22 [ClockWords]    زمان‌بندی محلی فقط با واژه‌ی زمانِ صریح؛ «نه،» اول جمله نشانه‌ی اصلاح است نه «ساعت نه»
 *      [PhoneticName]  اسم مخاطب خراب‌شده در رونویسی («زمان» ⇒ «سمانه») ⇒ نامزد مبهم (با یک سؤال)
 *  §23 [CommandClause] چند جمله در یک نوبت: فرمان پخش فقط از جمله‌ی آخر (هرگز اسم آهنگ از چند جمله)
 *  §24 [OwnPlaybackListen] آرام کردن دوباره‌ی آهنگ فقط با شاهد تازه و AEC قابل‌اعتماد (در Policy23210)
 *  §25 [WaitText]      هیچ متن «فکر می‌کنم» روی صفحه؛ انتظار فقط با انیمیشن اُرب
 */

// ───────────────────────────────── §18 tool outcome → spoken line

object ToolOutcome {
    enum class Kind { SUCCESS, FAILED, REJECTED }
    /** [line]: جمله‌ی صادقِ کاربر (اگر نتیجه خودش گفته «به کاربر بگو «…»»، یا متن تأییدشده) */
    data class Out(val kind: Kind, val line: String?)

    /** کد ماشینی اول نتیجه: «SIM_UNANSWERED: …»، «NOT_FOUND: …»، «OWNER_NOT_SURE: …»، «LOCKED: …» */
    private val code = Regex("^\\s*[A-Z][A-Z0-9_]{2,}(?:[:+\\s]|$)")
    private val faFailPrefix = listOf("خطا", "رد شد", "رد:", "اجرا نشد", "finish پذیرفته نشد")
    /** نفی صریح نتیجه در متن فارسی بی کد («آهنگ … پیدا نشد»، «زنگ نزدم») */
    private val faFailInside = Regex("(زنگ نزدم|نفرستادم|انجام نشد|پیدا نشد|پیدا نکردم|نتونستم|نتوانستم|باز نشد|اجازه\\S* داده نشد)")
    /** «به کاربر (کوتاه/فقط) بگو «…»» یا «فقط بگو «…»» — جمله‌ای که خود ابزار برای کاربر نوشته (نه «با ask_user بگو») */
    private val userLine = Regex("(?:به کاربر|فقط)\\s*(?:کوتاه\\s*|فقط\\s*)?بگو\\s*«([^»…]{2,90})»")
    /** متن تأییدشده تا پیش از توضیح برنامه («یعنی …»، «به کاربر …») */
    private val instr = Regex("\\s(?:یعنی|به کاربر|فقط بگو|حالا صفحه)\\s")
    const val FAILED_LINE = "انجام نشد."
    const val FAILED_SPOKEN = "اَنجام نَشُد."

    /** تنها نقطه‌ی تصمیم */
    fun of(result: String, rejected: String = ActionExecutorTexts.REJECTED): Out {
        val r = result.trim()
        if (r == rejected || r.startsWith("REJECTED")) return Out(Kind.REJECTED, null)
        if (r.startsWith(FinishGate.VERIFIED)) {
            val body = r.removePrefix(FinishGate.VERIFIED).trim()
            val cut = instr.find(" $body ")?.range?.first?.let { body.take(maxOf(0, it - 1)).trim() } ?: body
            return Out(Kind.SUCCESS, cut.trimEnd('،', ' ', '؛').ifBlank { null })
        }
        val failed = code.containsMatchIn(r) || faFailPrefix.any { r.startsWith(it) } || faFailInside.containsMatchIn(r)
        if (!failed) return Out(Kind.SUCCESS, null)
        return Out(Kind.FAILED, userLine.find(r)?.groupValues?.get(1)?.trim())
    }

    fun success(result: String): Boolean = of(result).kind == Kind.SUCCESS

    /** جمله‌ی نفیِ صادق در پیام مدل («نتونستم…»، «زنگ نزدم…») */
    private val honestNeg = Regex("(نشد|نزدم|نتونستم|نتوانستم|نکردم|نفرستادم|پیدا نکردم|نیست|نبود|نمی ?شه|نمی ?تونم)")

    /**
     * finish مدل بعد از یک اقدام: اگر آخرین اقدام واقعی ناموفق بود ولی مدل success=true گفت، جمله و موفقیت از نتیجه‌ی ابزار می‌آید.
     * خروجی: (متن، گفتار یا null = همان متن، success)
     */
    fun finish(claimed: Boolean, message: String, speech: String, lastActionResult: String?): Triple<String, String?, Boolean>? {
        if (!claimed || lastActionResult.isNullOrBlank()) return null
        val o = of(lastActionResult)
        if (o.kind == Kind.SUCCESS) return null
        if (honestNeg.containsMatchIn(FaText.norm("$message $speech"))) return Triple(message.ifBlank { FAILED_LINE }, speech.ifBlank { null }, false)
        val line = o.line ?: if (o.kind == Kind.REJECTED) "باشه، انجامش ندادم." else FAILED_LINE
        return Triple(line, if (line == FAILED_LINE) FAILED_SPOKEN else null, false)
    }
}

// ───────────────────────────────── §19 SIM answer

object SimAnswer {
    sealed class R {
        data class Pick(val ref: SimChoice.Ref) : R()
        object Cancel : R()
        /** هر دو عدد یا هیچ نشانه‌ای ⇒ یک بار دیگر بپرس */
        object Unclear : R()
    }

    private val one = setOf("یک", "یکم", "اول", "اولی", "اولیه", "1", "یکی", "یه")
    private val two = setOf("دو", "دوم", "دومی", "دومیه", "2", "دویی", "دوتا")
    private val carriersFa = listOf("ایرانسل" to "ایرانسل", "همراه" to "همراه اول", "رایتل" to "رایتل", "شاتل" to "شاتل", "mtn" to "ایرانسل", "mci" to "همراه اول",
        "irancell" to "ایرانسل", "hamrah" to "همراه اول", "rightel" to "رایتل")

    private fun norm(t: String): List<String> = FaDigits.toLatin(FaText.norm(t)).lowercase().replace('\u200c', ' ')
        .replace(Regex("[؟?!،,.؛:«»\"]"), " ").replace("سیمکارت", "سیم کارت").split(' ').filter { it.isNotBlank() }

    /** ۱ / ۲ / null برای یک واژه (پسوندهای گفتاری «ه/و/م» هم: «دوو»، «دومه»، «اوله») */
    private fun num(w: String): Int? {
        for (c in listOf(w, w.dropLast(1))) { if (c.isEmpty()) continue; if (c in one) return 1; if (c in two) return 2 }
        return null
    }

    /** واژه‌ی سیم: «سیم»، «سیمم»، «کارت»، «کارته»، «کارتو»، «خط»، «خطم»، «اسلات»، «sim» (STT: «سیستم کارت»، «یک کارته») */
    private fun simNoun(w: String): Boolean = w.startsWith("سیم") || w.contains("کارت") || w == "خط" || w == "خطم" || w == "خطه" || w == "اسلات" || w == "sim"

    private fun carrierOf(w: String, device: List<String>): String? {
        for ((k, v) in carriersFa) {
            if (w == k || w.startsWith(k)) return v
            if (k.length >= 5 && w.length >= 4 && ContactMatch.lev(w.take(k.length), k) <= 1) return v
        }
        for (d in device) {
            val dn = FaText.norm(d).lowercase().split(' ').firstOrNull().orEmpty()
            if (dn.length >= 3 && (w == dn || w.startsWith(dn))) return d
        }
        return null
    }

    /** تنها نقطه‌ی تصمیم. [device]: اسم اپراتورهای خود گوشی (SubscriptionManager) */
    fun decide(text: String, device: List<String> = emptyList()): R {
        val w = norm(text)
        if (w.isEmpty()) return R.Unclear
        // جواب کامل قدیمی (همه‌ی واژه‌ها مربوط به سیم) اول
        // («آره همون» = پیشنهاد سؤال؛ این‌جا پیشنهادی نیست ⇒ نامفهوم و یک بار دیگر)
        SimPhrase.answer(text, device)?.let { if (it != SimChoice.Ref.Suggested) return R.Pick(it) }
        val nums = w.mapIndexedNotNull { i, t -> num(t)?.let { i to it } }
        // ۱) عددی که درست بعد از آخرین «واژه‌ی سیم» آمده (تا دو واژه بعد): «یک کارته دو»، «سیستم کارت هو دو»
        val lastNoun = w.indices.lastOrNull { simNoun(w[it]) }
        if (lastNoun != null) nums.firstOrNull { (i, _) -> i in (lastNoun + 1)..(lastNoun + 2) }?.let { return R.Pick(SimChoice.Ref.Slot(it.second)) }
        // لغو بی عدد
        if (nums.isEmpty() && (VoiceText.isCancel(text) || VoiceText.yesNoVerdict(text) == "no")) return R.Cancel
        // ۲) فقط یک عدد (یا یک نوع عدد) در کل جواب؛ «یه» وقتی عدد دیگری هم هست حرف تعریف است
        val strong = nums.filter { (i, _) -> w[i] != "یه" }
        val kinds = (strong.ifEmpty { nums }).map { it.second }.toSet()
        val carrier = w.mapNotNull { carrierOf(it, device) }.toSet()
        if (kinds.size == 1 && carrier.isEmpty()) return R.Pick(SimChoice.Ref.Slot(kinds.first()))
        // ۳) فقط اسم اپراتور
        if (kinds.isEmpty() && carrier.size == 1) return R.Pick(SimChoice.Ref.Carrier(carrier.first()))
        if (kinds.size == 1 && carrier.size == 1) return R.Pick(SimChoice.Ref.Slot(kinds.first()))
        return R.Unclear
    }

    /** سؤال دوم کوتاه */
    const val AGAIN_SHOWN = "سیم یک یا دو؟"
    const val AGAIN_SPOKEN = "سیمِ یِک یا دو؟"
}

// ───────────────────────────────── §20 call confirmation

object CallConfirm {
    enum class Match { EXACT, FUZZY, NUMBER, PICKED }
    enum class Plan { CALL_NOW, ASK_SIM, CONFIRM, CONFIRM_WITH_SIM }
    /**
     * قانون تأییدشده‌ی صاحب پروژه (۲۰۲۶-۱۲-۲۱): تماس مستقیم وقتی (۱) مخاطب دقیقاً یکی است (اسم، یا «بهش» = آخرین نفر)، (۲) سیم معلوم است
     * (گفته‌شده / سیم آخر همین مخاطب / پیش‌فرض گوشی / یادگرفته)، (۳) صدا ≥ مرز حساس. وگرنه فقط یک سؤال برای همان مجهول‌ها.
     * شماره‌ی تازه‌ی بیرون از مخاطب‌ها = کار برگشت‌ناپذیر ⇒ یک تأیید.
     */
    data class In(val match: Match, val voiceOk: Boolean, val simNeeded: Boolean)

    /** تنها نقطه‌ی تصمیم */
    fun decide(i: In): Plan {
        val confirm = i.match == Match.FUZZY || i.match == Match.NUMBER || !i.voiceOk
        return when {
            confirm && i.simNeeded -> Plan.CONFIRM_WITH_SIM
            confirm -> Plan.CONFIRM
            i.simNeeded -> Plan.ASK_SIM
            else -> Plan.CALL_NOW
        }
    }

    /** یک سؤال برای تأیید + سیم: «به سمانه زنگ بزنم؟ با سیم ۱ (ایرانسل) یا ۲ (همراه اول)» / «به سمانه، با سیم یک یا دو؟» */
    fun combinedQuestion(name: String, spokenName: String, sims: List<SimChoice.Sim>): Pair<String, String> {
        fun p(s: SimChoice.Sim) = "${FaDigits.toFa(s.slot)}${if (s.carrier.isNotBlank()) " (${s.carrier})" else ""}"
        return "به $name زنگ بزنم؟ با سیم ${sims.joinToString(" یا ") { p(it) }}" to
            "بِه $spokenName، با سیمِ ${sims.joinToString(" یا ") { LocalFacts.words(it.slot) }}؟"
    }

    /** فقط مخاطب مبهم (یک نامزد): «به سمانه؟» — جواب کوتاه «آره» کافی است */
    fun contactQuestion(spokenName: String): String = "بِه $spokenName؟"

    /** فقط سیم: متن با اپراتورها، گفتار کوتاه (لاگ ۲۳:۴۷:۵۱: جمله‌ی ۴۷ نویسه‌ای ۵٫۶ ثانیه طول کشید) */
    fun simQuestion(sims: List<SimChoice.Sim>): Pair<String, String> {
        fun p(s: SimChoice.Sim) = "${FaDigits.toFa(s.slot)}${if (s.carrier.isNotBlank()) " (${s.carrier})" else ""}"
        return "با کدوم سیم‌کارت؟ ${sims.joinToString(" یا ") { p(it) }}" to "با سیمِ ${sims.joinToString(" یا ") { LocalFacts.words(it.slot) }}؟"
    }
}

// ───────────────────────────────── §21 yes/no answers to any question Velora asked

object YesNoTurn {
    /** سؤال درباره‌ی کار حساس؟ (تماس، پیام، اشتراک، حذف، پرداخت، نصب) — وگرنه کم‌خطر (پخش، باز کردن، …) */
    private val sensitive = Regex("(زنگ|تماس|بفرست|پیام|اشتراک|پاک|حذف|پرداخت|بخر|نصب|share|send|call|delete|pay)", RegexOption.IGNORE_CASE)

    fun lowRisk(question: String?): Boolean = question != null && !sensitive.containsMatchIn(FaText.norm(question))

    /** این نوبت جواب بله/نه به سؤال خود ولوراست؟ [asked]: ولورا همین حالا سؤال پرسید (سؤال بله/نه، تأیید رونویسی، پیشنهاد) */
    fun applies(asked: Boolean, transcript: String): Boolean = asked && VoiceText.yesNoVerdict(transcript) != null && transcript.trim().split(Regex("\\s+")).size <= 3
}

// ───────────────────────────────── §22 explicit clock words, correction «نه،», phonetic contact names

object ClockWords {
    private val qualifiers = setOf("و", "نیم", "ربع", "دقیقه", "صبح", "ظهر", "بعدازظهر", "عصر", "غروب", "شب")

    /** ساعتِ اول جمله بی «ساعت» فقط با رقم یا با واژه‌ی زمان («هفت و نیم»، «هشت شب»)؛ «نه به …» ساعت نیست */
    fun explicitBareClock(head: String): Boolean {
        val w = head.trim().split(' ').filter { it.isNotBlank() }
        return w.any { t -> t.any { it.isDigit() } } || w.drop(1).any { it in qualifiers }
    }

    /** «نه، به سمانه زنگ بزن» ⇒ «به سمانه زنگ بزن»: «نه» اول جمله + بعدش واژه‌ی زمان نیست ⇒ نشانه‌ی اصلاح */
    fun stripCorrection(s: String): String? {
        val w = s.split(' ')
        if (w.size < 3 || w[0] != "نه" || w[1] in qualifiers) return null
        return w.drop(1).joinToString(" ")
    }
}

object PhoneticName {
    /** کلاس‌های صدایی که STT فارسی با هم قاطی می‌کند (س/ز/ص/ث/ذ/ض/ظ، ت/ط، ه/ح، ق/غ، ا/آ/ع) و «ه» آخر */
    fun key(s: String): String {
        val b = ContactMatch.base(s).replace(" ", "")
        val m = buildString { for (ch in b) append(when (ch) {
            'ز', 'ذ', 'ض', 'ظ', 'ص', 'ث' -> 'س'; 'ط' -> 'ت'; 'ح' -> 'ه'; 'غ' -> 'ق'; 'آ', 'ع', 'ء', 'أ', 'إ' -> 'ا'; 'ي' -> 'ی'; 'ك' -> 'ک'; else -> ch }) }
        return m.trimEnd('ه').trimEnd('ا', 'ی').ifEmpty { m }
    }

    /** دو اسم یک‌صدا (کلید ≥ ۳ حرف) */
    fun same(a: String, b: String): Boolean { val ka = key(a); return ka.length >= 3 && ka == key(b) }
}

// ───────────────────────────────── §23 command clause

object CommandClause {
    /** «.» فقط بعد از حرف فارسی مرز جمله است («Dr. Dre» نه) */
    private val split = Regex("[؟?!؛]+|(?<=[\\u0600-\\u06FF])\\.(?=\\s|$)")

    /** چند جمله: فرمان فقط از جمله‌ی آخر (جمله‌های قبلی دست‌کم دو واژه؛ «Dr. Dre» جمله نیست) */
    fun of(text: String): String {
        val parts = text.split(split).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size < 2) return text
        val before = parts.dropLast(1).sumOf { p -> p.split(' ').count { it.isNotBlank() } }
        return if (before >= 2) parts.last() else text
    }
}

// ───────────────────────────────── §25 waiting text

object WaitText {
    /** متن وضعیت «در حال فکر/کار» روی صفحه: خالی (فقط انیمیشن اُرب). صاحب پروژه، ۲.۳۲.۱۰: «فکر می‌کنم» دو بار روی صفحه */
    const val THINKING = ""
    /** «اینترنت کند است… N ثانیه» بعد از ۱۵ ثانیه وضعیت واقعی است (نه پرکننده) */
    fun tick(sec: Long): String = if (sec < 15) THINKING else "اینترنت کند است… $sec ثانیه"
}
