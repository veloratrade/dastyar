package ir.dastyar.agent

/**
 * ۲.۳۲.۱۴ — رفع‌های اولین آزمون گوشی ۲.۳۲.۱۳ (SM-A266B، ۲۰۲۶-۱۲-۲۱ ۱۱:۲۹–۱۱:۳۲) و درخواست‌های صاحب پروژه (۱۱:۳۳–۱۱:۴۶).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §45–§61). منطق خالص، بی اندروید و بی وابستگی به کلاس‌های دیگر اپ،
 * با تست جدولی `Policy23214Test`. شواهد: docs/specs/evidence/device-2.32.13-full-diag.txt (شماره‌ی خط‌ها «diag N»).
 */

private fun normFa(s: String): String = s.replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ')
    .replace(Regex("[\\u064B-\\u0652\\u0670]"), "").replace(Regex("\\s+"), " ").trim()

// ───────────────────────────────── §45 a tool's honest-failure guard applies only when the turn asked for that tool

/**
 * diag 66–79: «چیکار می‌تونی انجام بدی؟» → مسیر سریع → مدل در فهرست توانایی‌ها نوشت که «سر وقت زنگ می‌زنم/یادت می‌ندازم» →
 * `ClaimGuard` آن را «ادعای زمان‌بندی بی نتیجه‌ی ابزار» خواند و به‌جای جواب گفت «زمان‌بندی نشد؛ متوجه نشدم دقیقاً کِی و به کی…».
 * قانون: نگهبان ادعای یک ابزار فقط وقتی کار می‌کند که خود نوبت کاربر همان کار را خواسته باشد؛ سؤال کلی/توانایی جواب واقعی می‌گیرد.
 */
object ClaimScope {
    enum class Kind { CALL, SCHEDULE }

    private val scheduleAsk = Regex("(یاد ?م ?(بنداز|بیار|باشه)|یادآوری|زمان ?بندی|برنامه ?ریزی|سر ?ساعت|ساعت\\s*[0-9۰-۹]|ساعت\\s+(یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|یازده|دوازده)|فردا|پس ?فردا|امشب|بعدا|دقیقه ی? دیگه|ساعت دیگه|هر روز|هر شب|هر هفته)")
    private val callAsk = Regex("(زنگ|تماس|شماره ?گیری|بگیر\\s|بگیرش)")

    /** خود درخواست کاربر یک کار زمان‌دار/یادآوری خواسته؟ */
    fun asksSchedule(request: String): Boolean = scheduleAsk.containsMatchIn(normFa(request))
    fun asksCall(request: String): Boolean = callAsk.containsMatchIn(" " + normFa(request) + " ")

    /** تنها نقطه‌ی تصمیم: نگهبان ادعای [kind] روی این نوبت اعمال می‌شود؟ */
    fun applies(kind: Kind, request: String): Boolean = when (kind) {
        Kind.CALL -> asksCall(request)
        Kind.SCHEDULE -> asksCall(request) || asksSchedule(request)
    }
}

// ───────────────────────────────── §46 a tap during a conversation never ends it

/**
 * diag 93–110: لمس پرده‌ی پشت اُرب (۱۱:۳۰:۳۵.۶۳۴ «orb touch backdrop … → dock») از §30 عمداً به دکمه‌ی زیرش هم می‌رسید؛ زیر پرده
 * دکمه‌ی میان‌بر «زنگ» بود ⇒ `startVoiceAsk` ⇒ `endVoiceSession(userStopped=true)` و گفت‌وگوی تازه با «برای چه ساعتی زنگ بذارم؟»
 * (۲۹ نویسه، diag 110). ۱۱:۳۰:۳۳ همین مسیر با میان‌بر «پیام» (۳۴ نویسه، diag 102) وقتی اُرب در سربرگ بود.
 * قانون: وقتی گفت‌وگو/کار باز است، لمس کوتاه هرجای صفحه فقط اُرب را به سربرگ می‌برد؛ پرده لمس را مصرف می‌کند (به دکمه‌ی زیرش نمی‌رسد)
 * و دکمه‌ی میان‌بر وسط کار در جریان یا وسط حرف ولورا گفت‌وگو را نمی‌بندد. توقف فقط لمس طولانی یا «قطع کن».
 */
object ScreenTap {
    enum class D { PASS, DOCK, IGNORE, NEW_ASK }

    /** لمس پرده‌ی بیرون اُرب. [orbOut] اُرب وسط صفحه است. */
    fun backdrop(sessionOrTask: Boolean, orbOut: Boolean, palmOrMulti: Boolean): D = when {
        !orbOut -> D.PASS
        palmOrMulti -> D.IGNORE
        sessionOrTask -> D.DOCK
        else -> D.IGNORE
    }

    /** دکمه‌ی میان‌بر (تماس/آهنگ/زنگ/پیام). [taskRunning] کاری در جریان، [speaking] ولورا حرف می‌زند. */
    fun shortcut(sessionActive: Boolean, taskRunning: Boolean, speaking: Boolean): D = when {
        taskRunning || speaking -> D.DOCK
        else -> D.NEW_ASK
    }

    /** آیا هر لمس معمولی (کوتاه، یک انگشت) گفت‌وگو را می‌بندد؟ هرگز — برای تست جدولی */
    fun ends(d: D): Boolean = false
}

// ───────────────────────────────── §47 a pending shortcut question never swallows a different full command

/**
 * diag 192: «به سمانه پیام بده.» وقتی سؤال میان‌بر «زنگ» (diag 110) هنوز باز بود (نوبت‌های میانی REPEAT و اسم‌تنها آن را مصرف
 * نکرده بودند) ⇒ «shortcut ALARM answer → …». قانون (§31 AnswerKind برای میان‌بر): جوابی که خودش دستور کامل از نوع دیگری است
 * درخواست تازه است و سؤال کهنه دور ریخته می‌شود.
 */
object ShortcutAnswer {
    enum class Kind { CALL, MUSIC, ALARM, MESSAGE }
    enum class D { APPLY, NEW_REQUEST }

    private val msg = Regex("(پیام|پیغام|مسیج|مسج|پیامک|اس ?ام ?اس)\\s*(بده|بدی|بفرست|بزن|بنویس|بذار)")
    private val call = Regex("(زنگ|تماس)\\s*(بزن|بگیر|بگیری|بزنی)(?!\\s*(بذار|بزار))")
    private val alarm = Regex("(زنگ|آلارم|الارم|هشدار|تایمر)\\s*(بذار|بزار|بنداز|تنظیم کن)|بیدارم کن|تایمر")
    private val music = Regex("(آهنگ|اهنگ|موزیک|موسیقی)\\b|پخش کن|بخون")

    /** نوع دستور کامل این جمله (null = فقط مقدار/جواب) */
    fun kindOf(text: String): Kind? {
        val t = normFa(text)
        return when {
            msg.containsMatchIn(t) && Regex("(^|\\s)(به|برای|واسه)\\s+\\S").containsMatchIn(t) -> Kind.MESSAGE
            alarm.containsMatchIn(t) -> Kind.ALARM
            call.containsMatchIn(t) && Regex("(^|\\s)(به|با)\\s+\\S").containsMatchIn(t) -> Kind.CALL
            music.containsMatchIn(t) && t.split(' ').size >= 2 -> Kind.MUSIC
            else -> null
        }
    }

    /** تنها نقطه‌ی تصمیم */
    fun decide(asked: Kind, answer: String): D {
        val k = kindOf(answer) ?: return D.APPLY
        return if (k == asked) D.APPLY else D.NEW_REQUEST
    }
}

// ───────────────────────────────── §48 the answer to «به X چی بنویسم؟» is the message body

/**
 * diag 188–275: «به سمانه پیام بده» → مدل پرسید «به سمانه چی بنویسم؟» (diag 210) → «سلام خوبی» (diag 235) → کار «ادامه» یافت، تلگرام باز شد،
 * «سمانه» جست‌وجو شد، [3] لمس شد و مدل دوباره پرسید «به سمانه چی بنویسم؟» (diag 275)؛ پیام هرگز فرستاده نشد. جواب به‌عنوان «پاسخ کاربر»
 * به مدل رفت و مدل (flash-lite بعد از سه 503) آن را گم کرد.
 * قانون: سؤال متن پیام (محلی یا مدل) + درخواست پیامِ بی‌متن ⇒ جواب همان لحظه متن پیام می‌شود و درخواست کامل («به سمانه پیام بده که سلام خوبی»)
 * کار تازه است؛ مدل دیگر چیزی برای «به خاطر سپردن» ندارد. پیام‌رسان: مستقیم با §28 (مخاطب قطعی + صدای کافی ⇒ بی «بفرستم؟»).
 */
object MessageBody {
    data class Req(val app: String?, val recipient: String, val body: String?)

    private val apps = linkedMapOf("تلگرام" to "تلگرام", "telegram" to "تلگرام", "واتساپ" to "واتساپ", "واتس اپ" to "واتساپ", "whatsapp" to "واتساپ",
        "ایتا" to "ایتا", "روبیکا" to "روبیکا", "پیامک" to "پیامک", "اس ام اس" to "پیامک", "sms" to "پیامک")
    private val verb = Regex("(پیام|پیغام|مسیج|مسج|پیامک|اس ام اس)\\s*(بده|بدی|بدید|بفرست|بفرستی|بزن|بنویس|بذار)")
    private val toWho = Regex("(?:^|\\s)(?:به|برای|واسه)\\s+([^\\s،,.!؟?]+(?:\\s+(?:جان|خانم|آقا|جون))?)")
    private val bodyMark = Regex("(?:\\sکه\\s|\\sبگو\\s|\\sبنویس\\s|[:«\"])(.+)$")
    private val bodyQ = Regex("^(?:(?:تو|توی|در)\\s+\\S+\\s+)?(?:به|برای)\\s+(.+?)\\s+(?:چی|چه)\\s+(?:بنویسم|بگم|بفرستم|پیام بدم)\\s*[؟?]?$")
    private val notWho = setOf("کی", "چی", "اون", "این", "یه", "یک")

    /** درخواست فرستادن پیام (با یا بی اسم پیام‌رسان) */
    fun parse(request: String): Req? {
        val t = " " + normFa(request).lowercase() + " "
        if (!verb.containsMatchIn(t)) return null
        val app = apps.entries.firstOrNull { (k, _) -> t.contains(" $k ") }?.value
        val stripped = if (app != null) t.replace(Regex("(?:تو|توی|در|با)\\s+${Regex.escape(apps.entries.first { it.value == app }.key)}"), " ") else t
        val who = toWho.find(stripped)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() && it !in notWho } ?: return null
        val afterVerb = verb.find(stripped)?.let { stripped.substring(it.range.last + 1) } ?: ""
        val body = bodyMark.find(" $afterVerb")?.groupValues?.get(1)?.trim()?.trim('»', '"', '«', '.')?.takeIf { it.isNotBlank() }
        return Req(app, who, body)
    }

    /** «به سمانه چی بنویسم؟» ⇒ «سمانه»؛ وگرنه null */
    fun bodyQuestionRecipient(question: String): String? = bodyQ.find(normFa(question))?.groupValues?.get(1)?.trim()

    fun question(recipient: String): Pair<String, String> = "به $recipient چی بنویسم؟" to "به $recipient چی بنویسم؟"

    fun compose(r: Req, body: String): String =
        (if (r.app != null) "تو ${r.app} " else "") + "به ${r.recipient} پیام بده که ${body.trim().trimEnd('.', '،')}"

    /**
     * تنها نقطه‌ی تصمیم: [question] سؤال باز (محلی یا ask_user مدل)، [taskRequest] درخواست اصلی همین کار، [answer] جواب کاربر.
     * [answerIsCancel] «نه/ولش کن»، [answerIsOtherCommand] جواب خودش دستور کامل دیگری است. خروجی: درخواست کامل، یا null (قاعده اعمال نمی‌شود).
     */
    fun bind(question: String?, taskRequest: String?, answer: String, answerIsCancel: Boolean, answerIsOtherCommand: Boolean): String? {
        if (question == null || taskRequest == null || answer.isBlank() || answerIsCancel || answerIsOtherCommand) return null
        val qWho = bodyQuestionRecipient(question) ?: return null
        val r = parse(taskRequest) ?: return null
        if (r.body != null) return null
        if (normFa(qWho) != normFa(r.recipient) && !normFa(r.recipient).startsWith(normFa(qWho)) && !normFa(qWho).startsWith(normFa(r.recipient))) return null
        return compose(r, answer)
    }
}

// ───────────────────────────────── §49 model chain under 5xx: stagger, cap, honest line

/**
 * diag 203–268: helium 503 (۱۱:۳۱:۱۷)، 3.5-flash-lite 503 (۱۹)، بعد گام ۳: 3.1 ۶٫۵ ثانیه تا 503 (۳۸.۶→۴۵.۱)، helium که در خنک‌شدن بود
 * دوباره ۳٫۳ ثانیه تا 503، و 3.5 بعد از ۱۱٫۹ ثانیه ⇒ «turn→first audio 32693ms» (diag 281). قانون: مدل‌های زنجیره پلکانی شروع می‌شوند
 * (اگر مدل فعلی تا [STAGGER_MS] جواب نداد، بعدی هم‌زمان)، اولین جواب درست برنده است، کل گام سقف [STEP_CAP_MS] دارد و مدل در خنک‌شدن 5xx
 * فقط وقتی امتحان می‌شود که مدل تازه‌ای نمانده باشد. همه از کار افتاده ⇒ یک جمله‌ی کوتاه و صادق ([DOWN_SHOWN]).
 */
object ModelRace {
    const val STAGGER_MS = 4000L
    const val STEP_CAP_MS = 15_000L
    const val DOWN_SHOWN = "الان سرور جواب نمی‌ده؛ چند دقیقه دیگه دوباره بگو."

    /** ترتیب امتحان: تازه‌ها، بعد خنک‌شده‌ها (بی تمام‌شده‌های امروز) */
    fun order(chain: List<String>, dayOut: Set<String>, cooling: Set<String>): List<String> {
        val notDay = chain.filter { it !in dayOut }
        return notDay.filter { it !in cooling } + notDay.filter { it in cooling }
    }

    /** مدل [index] چه زمانی (از شروع گام) شروع شود اگر قبلی‌ها هنوز در جریان‌اند */
    fun startAt(index: Int): Long = index * STAGGER_MS

    /** مدل [index] شروع شود؟ [elapsed] زمان گذشته، [allPrevFailed] همه‌ی قبلی‌ها شکست خوردند (پس بی‌معطلی)، [fresh] مدل خنک‌شده نیست، [anyFreshLeft] */
    fun shouldStart(index: Int, elapsed: Long, allPrevFailed: Boolean, fresh: Boolean, anyFreshRunning: Boolean): Boolean = when {
        elapsed >= STEP_CAP_MS -> false
        index == 0 -> true
        allPrevFailed -> true
        !fresh && anyFreshRunning -> false
        else -> elapsed >= startAt(index)
    }

    fun giveUp(elapsed: Long, running: Int, left: Int): Boolean = elapsed >= STEP_CAP_MS || (running == 0 && left == 0)
}

// ───────────────────────────────── §50 one spoken-text form for every TTS path

/**
 * صاحب پروژه (۱۱:۳۳): «نشانه‌هایی که براش گذاشتی رو می‌خونه». در ۲.۳۰.۱ اِعراب برای Live عمداً نگه داشته شد (Diacritics.Mode.KEEP) و
 * جمله‌های ثابت با دست اِعراب‌گذاری شده‌اند («کارِ قَبلی نیمه‌کارِه موند؛ اِدامه بِدَم؟» — کسره روی «ه»ی بی‌صدا، diag 304)؛ «؛»، «…»، ««»»
 * هم می‌ماند. ۲.۳۲.۴ (SpeechGuard) فقط تگ/یادداشت/شکلک را برمی‌داشت. قانون: هر متنی که به هر موتور گفتار می‌رسد (Live، صدای گوشی،
 * صدای ازپیش‌ساخته) از این یک تابع می‌گذرد: بی اِعراب، بی گیومه/کروشه/پرانتز، «؛ … :» به «،»، و بررسی کلمه‌به‌کلمه با همین متن.
 */
object SpokenText {
    private val harakat = Regex("[\\u064B-\\u0652\\u0670\\u0654\\u0655\\u0640]")
    private val quotes = Regex("[«»\"“”„‘’'`]")
    private val brackets = Regex("[\\[\\]{}()（）<>⟨⟩]")
    private val pauseMarks = Regex("\\s*(?:؛|;|…|\\.\\.\\.|:|–|—)\\s*")
    private val slash = Regex("\\s*/\\s*")
    private val multiComma = Regex("(?:\\s*،\\s*){2,}")

    /** اِعراب برداشته (تنوین «اً» ⇒ «ن»، «هٔ/ۀ» ⇒ «ه‌ی») */
    fun stripMarks(s: String): String {
        var t = s.replace("ۀ", "ه\u200cی").replace("ه\u200c\u0654", "ه\u200cی").replace("ه\u0654", "ه\u200cی")
        t = Regex("([\\p{L}]+?)ا?\\u064B(?![\\p{L}])").replace(t) { m -> m.groupValues[1].replace(harakat, "") + "ن" }
        return t.replace(harakat, "")
    }

    /** تنها نقطه‌ی تصمیم متن گفتاری */
    fun normalize(text: String): String {
        var t = stripMarks(text)
        t = quotes.replace(t, "")
        t = brackets.replace(t, " ")
        t = pauseMarks.replace(t, "، ")
        t = slash.replace(t, " ")
        t = multiComma.replace(t, "، ")
        t = t.replace(Regex("[ \\t\\u00a0]+"), " ").replace(Regex(" +([،,.!?؟])"), "$1").trim().trim('،', ' ')
        return t
    }

    /** چیزی که نباید خوانده شود هنوز در متن هست؟ (برای تست‌ها) */
    fun residue(s: String): List<String> = buildList {
        if (harakat.containsMatchIn(s)) add("diacritic")
        if (quotes.containsMatchIn(s)) add("quote")
        if (brackets.containsMatchIn(s)) add("bracket")
        if (Regex("[؛;…:]").containsMatchIn(s)) add("pause mark")
    }
}

// ───────────────────────────────── §51 a Live sentence is complete when its generation completed

/**
 * diag 302–306: «Live did not read verbatim (only 50%)… heard «کارِ قبلی نیمه‌کاره»» و «not cached (incomplete audio)» — ولی ۱۵۲۱۶۲ بایت
 * (۳٫۲ ثانیه در ۲۴ کیلوهرتز) برای کل جمله کافی است. علت (فرضیه‌ی قوی، از کد): `done` با `generationComplete` بسته می‌شد و
 * `lastComplete` فقط `turnComplete` را می‌پذیرفت؛ رونوشت خروجی بین این دو می‌رسد ⇒ نیمه‌ی رونوشت و «ناقص». قانون: بعد از
 * generationComplete تا [TURN_GRACE_MS] برای turnComplete صبر؛ جمله‌ی کامل = صدا + بی خطا + (turnComplete یا generationComplete)؛ رونوشتی
 * که turnComplete نداشت برای بررسی کلمه‌به‌کلمه «نامعلوم» است، نه «ناهم‌خوان».
 */
object LiveEnd {
    const val TURN_GRACE_MS = 1500L
    fun complete(playedBytes: Int, error: Boolean, sawTurnComplete: Boolean, sawGenerationComplete: Boolean): Boolean =
        playedBytes > 0 && !error && (sawTurnComplete || sawGenerationComplete)
    fun transcriptFinal(sawTurnComplete: Boolean): Boolean = sawTurnComplete
    /** صدای ازپیش‌ساخته: یک بار دوباره وقتی ناقص بود */
    const val PRERENDER_RETRIES = 1
}

// ───────────────────────────────── §52 waking fast: trimmed cached lines, early prewarm on a stable partial

/**
 * diag 18–33: بیدارباش فقط با نتیجه‌ی نهایی Vosk (۱۱:۲۹:۵۸.۶۳۱)؛ hit→orb ۳۶ms (diag 22)، hit→greeting audio ۵۹۱ms (diag 30)، پخش «جانم؟» ذخیره‌شده
 * ۲٫۳ ثانیه (۵۹.۲۳۲→۰۱.۵۶۳، diag 30–31) در حالی که «بله؟» ۱٫۲ ثانیه است (diag 51) ⇒ صدای ذخیره‌شده سکوت ابتدا/انتها دارد؛ hit→listening ۳۰۵۱ms (diag 33).
 * قانون: (۱) هر صدای ذخیره‌شده پیش از ذخیره و پیش از پخش سکوت ابتدا/انتهایش بریده می‌شود ([PcmTrim])؛ (۲) نتیجه‌ی ناتمام پایدار Vosk که آخرین
 * کلمه‌اش اسم است ([WakeEarly]) فقط اتصال‌ها را گرم می‌کند (بی بوق/اُرب/سلام ⇒ بیدارباش کاذب تازه‌ای دیده یا شنیده نمی‌شود)؛ تصمیم بیدار شدن همان نتیجه‌ی نهایی
 * و مرحله‌ی ۲ می‌ماند.
 */
object PcmTrim {
    const val THRESHOLD_DBFS = -45.0
    const val LEAD_MS = 40
    const val TAIL_MS = 150
    const val WINDOW_MS = 10

    /** PCM ۱۶ بیتی little-endian تک‌کاناله */
    fun trim(pcm: ByteArray, sampleRate: Int = 24000): ByteArray {
        val n = pcm.size / 2
        if (n == 0) return pcm
        val win = (sampleRate * WINDOW_MS / 1000).coerceAtLeast(1)
        val thr = 32768.0 * Math.pow(10.0, THRESHOLD_DBFS / 20.0)
        fun rmsAt(w: Int): Double {
            var s = 0.0; var c = 0
            val a = w * win; val b = minOf(n, a + win)
            for (i in a until b) { val v = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toShort().toDouble(); s += v * v; c++ }
            return if (c == 0) 0.0 else Math.sqrt(s / c)
        }
        val wins = (n + win - 1) / win
        var first = -1; var last = -1
        for (w in 0 until wins) if (rmsAt(w) >= thr) { if (first < 0) first = w; last = w }
        if (first < 0) return pcm
        val startS = maxOf(0, first * win - sampleRate * LEAD_MS / 1000)
        val endS = minOf(n, (last + 1) * win + sampleRate * TAIL_MS / 1000)
        if (startS == 0 && endS == n) return pcm
        return pcm.copyOfRange(startS * 2, endS * 2)
    }
}

object WakeEarly {
    const val STABLE_CHECKS = 2

    /**
     * [partialEndsWithName] آخرین کلمه‌ی نتیجه‌ی ناتمام اسم بیدارباش است؛ [stableCount] چند بار پشت‌سرهم همین بود؛ [playback] پخش؛
     * [alreadyWarmed] در همین جمله گرم شد. خروجی: فقط گرم کردن (هیچ بازخورد دیدنی/شنیدنی).
     */
    fun prewarm(partialEndsWithName: Boolean, stableCount: Int, playback: Boolean, alreadyWarmed: Boolean): Boolean =
        partialEndsWithName && stableCount >= STABLE_CHECKS && !playback && !alreadyWarmed
}

// ───────────────────────────────── §54 orb position follows the owner's speech

/**
 * صاحب پروژه (۱۱:۳۳): «وقتی صداش می‌کنی یا حرف می‌زنی، گوی میاد وسط؛ ساکت شدی، میره سر جاش؛ دوباره صداش کنی یا حرف بزنی، میاد وسط».
 * تنها نقطه‌ی تصمیم جای اُرب داخل اپ. «ساکت شد» = پایان ضبط نوبت (end-of-speech؛ سرویس همان لحظه وضعیت «thinking» می‌فرستد) — فرضیه از
 * خواست صاحب پروژه: حرف/کار ولورا بعد از آن در جای نشان ادامه دارد. لمس کوتاه ⇒ نشان (§30)؛ لمس نشان سربرگ ⇒ وسط.
 */
object OrbPlace {
    enum class P { CENTER, DOCK }
    enum class E { WAKE, SPEECH_ONSET, SPEECH_END, VELORA_SPEAKS, VELORA_LISTENS, TAP_DOCK, TAP_EMBLEM, IDLE }

    fun next(cur: P, e: E): P = when (e) {
        E.WAKE, E.SPEECH_ONSET, E.TAP_EMBLEM -> P.CENTER
        E.SPEECH_END, E.TAP_DOCK, E.IDLE -> P.DOCK
        E.VELORA_SPEAKS, E.VELORA_LISTENS -> cur
    }

    /** رویداد از وضعیت سرویس (setVoice) */
    fun event(prevState: String, state: String, text: String, onsetText: String): E = when {
        state == "idle" || state == "error" -> E.IDLE
        state == "listening" && text.trim() == onsetText -> E.SPEECH_ONSET
        state == "thinking" && prevState == "listening" -> E.SPEECH_END
        state == "speaking" -> E.VELORA_SPEAKS
        state == "listening" -> E.VELORA_LISTENS
        else -> E.VELORA_SPEAKS
    }
}

// ───────────────────────────────── §55 one place owns the status text of each state

/**
 * صاحب پروژه (۱۱:۳۶): هم‌زمان «دارم گوش می‌دم» و زیرش «گوش می‌دم». علت: `orb.status` = «گوش می‌دم…» و خط زیرش `orb.partial` = متن
 * وضعیت سرویس («دارم گوش می‌دم…»، «دارم می‌فهمم چی گفتی…») چون با status برابر نبود (MainActivity.renderTranscript).
 * قانون: متن وضعیت هر حالت فقط یک جا: اُرب وسط ⇒ زیر اُرب، اُرب در سربرگ ⇒ خط وضعیت سربرگ. خط دوم زیر اُرب فقط حرف شنیده‌شده‌ی کاربر یا سؤال
 * ولوراست، هرگز متن وضعیت. فکر کردن متن ندارد (§25).
 */
object StatusText {
    data class View(val orbStatus: String, val orbSecond: String, val header: String)

    fun label(state: String): String = when (state) {
        "listening" -> "دارم گوش می‌دم…"
        "thinking" -> ""
        "speaking" -> "دارم صحبت می‌کنم…"
        "error" -> "مشکلی پیش اومد"
        else -> "آماده‌ام"
    }

    /** خط دوم: حرف کاربر، یا سؤال ولورا (با ؟)؛ متن وضعیتِ «…» هرگز */
    fun second(heard: String, serviceText: String): String = when {
        heard.isNotBlank() -> heard.trim()
        serviceText.trim().endsWith("؟") -> serviceText.trim()
        else -> ""
    }

    /** تنها نقطه‌ی تصمیم */
    fun view(state: String, orbOut: Boolean, heard: String, serviceText: String): View {
        val l = label(state)
        return if (orbOut) View(l, second(heard, serviceText).takeIf { it != l }.orEmpty(), "")
        else View("", "", l)
    }

    /** متن‌های وضعیتی که هم‌زمان دیده می‌شوند (برای تست) */
    fun visibleStatuses(v: View): List<String> = listOf(v.orbStatus, v.header).filter { it.isNotBlank() } +
        listOf(v.orbSecond).filter { it.isNotBlank() && it.endsWith("…") }
}

// ───────────────────────────────── §56 a new chat keeps memory; earlier chats stay readable

/**
 * صاحب پروژه (۱۱:۳۷). امروز «گفت‌وگوی جدید» (MainActivity.confirmNewChat): `ChatStore.clear()` همه‌ی پیام‌ها را پاک می‌کرد و
 * `MemoryStore.clearConversation()` تاریخچه‌ی نوبت‌ها، خلاصه‌ها، زمینه و سبک حرف زدن را؛ فقط «واقعیت‌ها» می‌ماند.
 * قانون: گفت‌وگوی جدید = رشته‌ی دیدنی تازه؛ پیام‌های قبلی بایگانی (حداکثر [MAX_THREADS] رشته × [MAX_MSGS] پیام)، حافظه‌ی بلندمدت و تاریخچه‌ی
 * نوبت‌ها می‌ماند؛ فقط «چند نوبت آخر» که مثل پیام واقعی به مدل می‌رود از شروع رشته‌ی تازه است. جست‌وجو در بایگانی با [search] برای جمله‌هایی که
 * به گذشته اشاره می‌کنند (PastReference)، با سقف [NOTE_CHARS]. شواهد صدا (§32) جداست و همان‌طور پاک می‌شود.
 */
object ChatArchive {
    /** ۲.۳۲.۱۶ §85/§89: تاریخچه‌ی دیدنی مثل ChatGPT (۲۰ → ۱۰۰ گفت‌وگو؛ هر کدام حداکثر ۲۰۰ پیام متنی، همان سقف گفت‌وگوی جاری) */
    const val MAX_THREADS = 100
    const val MAX_MSGS = 200
    const val NOTE_CHARS = 700

    data class Msg(val role: String, val text: String, val time: Long)
    /** ۲.۳۲.۱۶ §85: [id] شناسه‌ی پایدار (زمان شروع)، [title] نام دلخواه کاربر (خالی = خودکار) */
    data class Thread(val endedAt: Long, val msgs: List<Msg>, val id: Long = msgs.firstOrNull()?.time?.takeIf { it > 0 } ?: endedAt, val title: String = "")

    fun archive(threads: List<Thread>, current: List<Msg>, now: Long, id: Long = 0L, title: String = ""): List<Thread> {
        if (current.isEmpty()) return threads
        // ۲.۳۲.۱۶ §89: تاریخ گفت‌وگو = آخرین پیامش (نه لحظه‌ی بایگانی): باز کردن و بستن بی پیام تازه ترتیب فهرست را به هم نمی‌زند
        val end = current.maxOf { it.time }.takeIf { it in 1..now } ?: now
        val t0 = Thread(end, current.takeLast(MAX_MSGS)).let { if (id > 0L) it.copy(id = id) else it }.copy(title = title)
        // شناسه یکتا می‌ماند (باز کردن/حذف با شناسه)
        val ids = threads.map { it.id }.toSet()
        val t = if (t0.id !in ids) t0 else t0.copy(id = if (now !in ids) now else (ids.maxOrNull() ?: now) + 1)
        return (threads + t).sortedBy { it.endedAt }.takeLast(MAX_THREADS)
    }

    private val stop = setOf("که", "را", "رو", "به", "از", "با", "در", "این", "اون", "یه", "یک", "و", "هم", "من", "تو", "چی", "کی", "قبلی", "قبل", "دفعه", "یادته", "یادت", "هست", "گفتم", "گفتی", "بود", "چیه")
    private fun words(s: String) = normFa(s).lowercase().split(' ').filter { it.length > 1 && it !in stop }.toSet()

    /** پیام‌های بایگانی مرتبط با [query] (بیشترین کلمه‌ی مشترک، تازه‌تر اول) در قالب یک یادداشت کوتاه */
    fun search(query: String, threads: List<Thread>, max: Int = 4): List<Msg> {
        val q = words(query)
        if (q.isEmpty()) return emptyList()
        return threads.flatMap { it.msgs }.map { m -> m to words(m.text).intersect(q).size }
            .filter { it.second > 0 }.sortedWith(compareByDescending<Pair<Msg, Int>> { it.second }.thenByDescending { it.first.time })
            .take(max).map { it.first }.sortedBy { it.time }
    }

    fun note(hits: List<Msg>): String {
        if (hits.isEmpty()) return ""
        val body = hits.joinToString("\n") { (if (it.role == "user") "کاربر: " else "ولورا: ") + it.text.take(160) }
        return "(از گفت‌وگوهای قبلی که کاربر بسته بود:\n${body.take(NOTE_CHARS)})"
    }

    /** چه چیزی با «گفت‌وگوی جدید» پاک می‌شود — برای تست و گزارش */
    enum class Part { VISIBLE_THREAD, RECENT_CONTEXT, COREF_CONTEXT, HISTORY, SUMMARY, STYLE, FACTS, ARCHIVE, VOICE_EVIDENCE }
    fun clearedOnNewChat(p: Part): Boolean = p in setOf(Part.VISIBLE_THREAD, Part.RECENT_CONTEXT, Part.COREF_CONTEXT)
}

// ───────────────────────────────── §58 short app log: truncated transcript of each turn (setting, off by default)

/** پیشنهاد تأییدشده‌ی ۲.۳۲.۱۳: «گزارش کوتاه» با متن کوتاه‌شده‌ی هر نوبت، فقط با کلید «متن نوبت‌ها در گزارش کوتاه» (پیش‌فرض خاموش، حریم خصوصی). */
object TurnLog {
    const val MAX_CHARS = 40
    fun line(enabled: Boolean, who: String, text: String): String? {
        if (!enabled || text.isBlank()) return null
        val t = text.replace('\n', ' ').trim()
        return "turn $who: «${if (t.length > MAX_CHARS) t.take(MAX_CHARS) + "…" else t}»"
    }
}

// ───────────────────────────────── §61 a parallel plain transcript for every short command

/**
 * پیشنهاد تأییدشده‌ی ۲.۳۲.۱۳ (۵): رونویسی دوم (بی زمینه) برای همه‌ی دستورهای کوتاه، موازی با مسیر؛ پیش از اولین اقدام سنجیده می‌شود و
 * ناهم‌خوانی ⇒ یک سؤال (`ActionSafety.afterVerify`). صدای آلوده ⇒ مثل قبل پشت‌سرهم (اول رونویسی دوم).
 */
object ShortVerify {
    enum class Mode { RUN, PARALLEL, BLOCKING }
    const val SHORT_WORDS = 6
    const val AWAIT_MS = 4000L

    private fun toks(t: String) = normFa(t).lowercase().replace(Regex("[.,،؛;:!?؟«»…\"']"), " ").replace('ذ', 'ز').replace('ث', 'س').replace('ص', 'س')
        .replace('ط', 'ت').replace('ح', 'ه').replace('غ', 'ق').replace('آ', 'ا').split(' ').filter { it.isNotBlank() && it !in setOf("رو", "را", "و", "یه", "لطفا") }
    private fun near(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 3 || b.length < 3 || kotlin.math.abs(a.length - b.length) > 1) return false
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i; for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        return d[a.length][b.length] <= 1
    }

    /** دو رونویسی همان دستورند؟ (املای محاوره‌ای «بذار/بزار»، یک حرف فرق در کلمه‌های ≥ ۳ حرف، «رو/را» بی‌اثر) — پیش از [ActionSafety.afterVerify] */
    fun agree(a: String, b: String): Boolean {
        val x = toks(a); val y = toks(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x.joinToString("") == y.joinToString("")) return true
        val matched = x.count { w -> y.any { near(w, it) } }
        return matched.toDouble() / maxOf(x.size, y.size) >= 0.75
    }

    fun mode(isAction: Boolean, contaminated: Boolean, phraseUncertain: Boolean, words: Int): Mode = when {
        !isAction -> Mode.RUN
        contaminated -> Mode.BLOCKING
        phraseUncertain || words in 1..SHORT_WORDS -> Mode.PARALLEL
        else -> Mode.RUN
    }
}

// ───────────────────────────────── §60 card-holder labels of common Iranian bank apps

/**
 * پیشنهاد تأییدشده‌ی ۲.۳۲.۱۳ (۴). برچسب‌های عمومی + برچسب‌های شناخته‌شده (بی عکس صفحه از گوشی صاحب پروژه — فرضیه تا دیده شود):
 * ملت/بله «نام دارنده کارت»، ملی/بام «نام صاحب کارت»، سامان «دارنده کارت مقصد»، آپ «انتقال به»/«متعلق به»، ۷۸۰ «به نام». خود استخراج اسم
 * همان `CardTransfer.holderName` است؛ این فقط جدول برچسب‌هاست (یک منبع).
 */
object BankLabels {
    val PREFIXES = listOf(
        "نام و نام خانوادگی دارنده کارت", "نام و نام خانوادگی صاحب کارت", "نام دارنده کارت مقصد", "نام صاحب کارت مقصد", "نام دارنده کارت", "نام صاحب کارت",
        "دارنده کارت مقصد", "صاحب کارت مقصد", "دارنده کارت", "صاحب کارت", "مالک کارت", "صاحب حساب", "دارنده حساب", "نام گیرنده", "گیرنده وجه", "گیرنده",
        "متعلق به", "انتقال به", "به نام")

    private val nameLead = Regex("^(?:به\\s+نام|بنام|نام)(?=[\\s:：]|$)(?:\\s+و\\s+نام\\s+خانوادگی)?\\s*[:：]?\\s*")

    /** «نام صاحب کارت: علی رضایی» یا «متعلق به علی رضایی» ⇒ «علی رضایی»؛ برچسب تنها ⇒ "" (اسم در برچسب بعدی)؛ وگرنه null */
    fun after(label: String): String? {
        val t = normFa(label).trimEnd('.', ' ')
        for (p in PREFIXES) {
            if (t == p || t == "$p:" || t == "$p :") return ""
            // «انتقال به نام زهرا محمدی»: «نام»/«به نام» پس از برچسب جزو برچسب است، نه اسم (Policy23213Test.holderNameTable)
            if (t.startsWith("$p ") || t.startsWith("$p:")) return nameLead.replace(t.removePrefix(p).trim().trimStart(':', '：').trim(), "").trim()
        }
        return null
    }
}
