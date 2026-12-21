package ir.dastyar.agent

/**
 * ۲.۳۲.۱۵ — رفع‌های اولین آزمون گوشی ۲.۳۲.۱۴ (SM-A266B، ۲۰۲۶-۱۲-۲۱ ۱۲:۳۲–۱۲:۳۸) و تصمیم‌های صاحب پروژه (۱۲:۳۹–۱۲:۴۴).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §62–§75). منطق خالص با تست جدولی `Policy23215Test`.
 * شواهد: docs/specs/evidence/device-2.32.14-full-diag.txt («diag N»).
 */

private fun letters(s: String): String = s.replace('ي', 'ی').replace('ك', 'ک').replace('آ', 'ا').replace('أ', 'ا').replace('إ', 'ا')
    .replace("ۀ", "ه").replace(Regex("[\\u064B-\\u0652\\u0670\\u0654\\u0640]"), "")
    .filter { it.isLetterOrDigit() }

// ───────────────────────────────── §62 every text to every TTS engine passes the one sanitizer at the engine's own door

/**
 * diag 28/46/55/179 نشان می‌دادند «بَله، بِفَرمایید.» و «بِه سمانه؟» با اِعراب «فرستاده شد». بررسی کد: این خط‌ها متن خامِ منبع را در گزارش
 * می‌نوشتند؛ متنی که به Live رسید پاک بود (diag 26: expected «بله، بفرمایید.» = همان متن ارسالی). ولی پاک‌سازی به این بستگی داشت که هر
 * فراخواننده‌ی LiveTts.speak خودش Expressive.LIVE را صدا بزند. قانون: خودِ در هر موتور (LiveTts.speak، Speaker.speakSystemAndWait) متن را
 * با [SpokenText.normalize] پاک می‌کند (تکرارش بی‌اثر است) و گزارش‌ها همان شکل گفتاری را می‌نویسند.
 */
object SpokenSink {
    fun engineText(text: String): String = SpokenText.normalize(text)
    fun logText(text: String, max: Int = 80): String = SpokenText.normalize(text).take(max)
}

// ───────────────────────────────── §63 a Live transcript that is a prefix of the line, with audio long enough for the whole line, is not «not read»

/**
 * diag 43–60, 143: «صدات رو درست نشناختم، یه بار دیگه بگو.» با ۱۶۱۷۶۰ بایت (۳٫۴ ثانیه) صدا «only 38%» خوانده شد چون رونوشت خروجی Live فقط
 * «صدات رو درست» بود؛ همان جمله بار بعد با ۱۷۴۷۲۰ بایت (۳٫۶ ثانیه) کامل ذخیره شد (diag 49–50). یعنی صدا کامل بود و رونوشت عقب ماند.
 * قانون: رونوشتی که ابتدای دقیق همان متن است و طول صدا برای کل متن کافی و نه بیش از حد است ⇒ UNKNOWN (نه DEVIATED). جمله‌ی دیگر
 * («من حرفی برای گفتن ندارم…»، diag 26) یا جمله‌ی قبلی (diag 362) پیشوند نیست ⇒ همچنان DEVIATED.
 */
object TranscriptLag {
    const val MIN_MS_PER_LETTER = 55L
    const val MAX_MS_PER_LETTER = 230L
    const val MIN_HEARD_LETTERS = 3

    fun isLag(expected: String, heard: String?, audioMs: Long): Boolean {
        if (heard.isNullOrBlank() || audioMs <= 0) return false
        val e = letters(expected); val h = letters(heard)
        if (h.length < MIN_HEARD_LETTERS || h.length >= e.length || !e.startsWith(h)) return false
        return audioMs >= e.length * MIN_MS_PER_LETTER && audioMs <= e.length * MAX_MS_PER_LETTER
    }
}

// ───────────────────────────────── §64 a Live connection speaks one line only

/**
 * diag 324–362: جمله‌ی «شکارم‌نیان رو توی مخاطب‌ها پیدا نکردم…» روی اتصال آماده گفته شد، تمیز تمام شد و همان اتصال برای جمله‌ی بعد نگه داشته شد
 * (LiveTts: reusable ⇒ spare = conn). جمله‌ی بعد «نفهمیدم، دوباره بگو.» روی همان اتصال (diag 357 «ready in 1ms (prewarmed)») فرستاده شد و Live
 * جمله‌ی قبلی را دوباره گفت (diag 362). جلسه‌ی Live تاریخچه‌ی نوبت‌ها را نگه می‌دارد؛ متن تازه دنباله‌ی گفت‌وگوی قبلی خوانده می‌شود.
 * قانون: هر اتصال فقط یک جمله می‌گوید؛ اتصال آماده‌ی بعدی همیشه تازه است (بی تاریخچه).
 */
object LiveReuse {
    fun reusable(usesSoFar: Int): Boolean = false
    fun takeSpare(usesSoFar: Int): Boolean = usesSoFar == 0
}

// ───────────────────────────────── §65 the parallel plain transcript of a call command

/**
 * diag 159–179: «اینکه به سمانه زنگ بزن» ⇒ مخاطب exact:1.00؛ رونویسی دوم «اینکه به سامانه زنگ بزن.» «تماس نیست» خوانده شد ⇒ «به سمانه؟».
 * diag 303–324: رونویسی با زمینه «شکارم نیان زنگ بزن»، ولی هم رونوشت زنده «چیکار می‌تونی انجام بدی؟» و هم رونویسی دوم «چی کار می تونی انجام
 * بدی؟» ⇒ تماس با «شکارم نیان» و سؤال مخاطب پیدا نشد. قانون (یک نقطه): رونویسی دوم همان دستور است (املای نزدیک) ⇒ قطعیت از قانون مخاطب؛
 * رونویسی دوم و رونوشت زنده با هم یک جمله‌ی دیگرند ⇒ همان جمله اجرا می‌شود (تماس نه)؛ وگرنه «تماس نیست» ⇒ مخاطب نامطمئن (یک سؤال).
 */
object CallVerify2 {
    enum class D { KEEP, UNCERTAIN, USE_PLAIN }

    fun decide(primary: String, plain: String?, plainIsCall: Boolean, live: String?): D = when {
        plain.isNullOrBlank() -> D.KEEP
        plainIsCall -> D.KEEP
        ShortVerify.agree(primary, plain) -> D.KEEP
        !live.isNullOrBlank() && ShortVerify.agree(plain, live) && !ShortVerify.agree(primary, live) -> D.USE_PLAIN
        else -> D.UNCERTAIN
    }
}

// ───────────────────────────────── §66 one spoken question, then silent listening for up to 30 s

/**
 * diag 179–229: «به سمانه؟» ⇒ تلاش ۱ «too short» ⇒ سؤال دوم گفته شد («صدات واضح نبود؛ آره یا نه؟»)، تلاش ۲ «آهنگ بذار» ⇒ مبهم، تلاش ۳ ⇒ رد.
 * قانون صاحب پروژه: حداکثر یک سؤال برای هر اقدام، بی زنجیره، سقف ۳۰ ثانیه. بعد از سؤال هیچ جمله‌ی دیگری گفته نمی‌شود؛ تا ۳۰ ثانیه
 * (از شروع گوش دادن) و حداکثر [MAX_LISTENS] ضبط بی‌صدا گوش داده می‌شود؛ بعد «نه/مبهم» صادقانه (همان پایان قبلی).
 */
object ConfirmListen {
    const val WINDOW_MS = 30_000L
    const val MAX_LISTENS = 4
    const val MAX_WAIT_MS = 9_000L
    const val MIN_WAIT_MS = 1_500L

    enum class Next { LISTEN, STOP }

    fun next(elapsedMs: Long, listens: Int): Next =
        if (listens >= MAX_LISTENS || WINDOW_MS - elapsedMs < MIN_WAIT_MS) Next.STOP else Next.LISTEN

    fun waitMs(elapsedMs: Long): Long = (WINDOW_MS - elapsedMs).coerceIn(0L, MAX_WAIT_MS)

    /** بعد از سؤال، چیزی دوباره گفته شود؟ هرگز. */
    fun speakAgain(): Boolean = false
}

// ───────────────────────────────── §67 the send tap uses the text Velora prepared when the field cannot be read

/**
 * diag 434–495: send_message متن «ویکیمیایی» را در پیام‌نگار آماده کرد و تأیید تپ ارسالِ همان متن را از پیش داد؛ فیلد متن خوانده نشد
 * (draftOf ⇒ null) ⇒ کلید تپ draft:"" شد و با draft:«ویکیمیایی» جور نشد ⇒ «پیامِ «ارسال پیامک» رو بفرستم؟» (برچسب دکمه به‌جای متن).
 * قانون: متن تپ ارسال = متن خوانده‌شده‌ی فیلد؛ اگر خوانده نشد = متنی که خود ولورا در همین اپ آماده کرد؛ وگرنه خالی. برچسب دکمه هرگز متن پیام نیست.
 */
object SendDraft {
    fun text(readFromField: String?, preparedInSameApp: String?): String? =
        readFromField?.takeIf { it.isNotBlank() } ?: preparedInSameApp?.takeIf { it.isNotBlank() }
}

// ───────────────────────────────── §68 prerendered lines: no endless retries

/**
 * diag 17–64: ۸ جمله در شروع ساخته شد (نام فایل‌های تازه‌ی ۲.۳۲.۱۴)؛ یکی دو دور شکست خورد و بعد از گفت‌وگو دوباره ساخته شد (diag 252–256).
 * قانون: جمله‌ای که در این اجرای برنامه [MAX_ROUNDS] دور ذخیره نشد، تا [COOL_MS] دوباره ساخته نمی‌شود (همان جمله زنده با Live گفته می‌شود).
 * نام فایل‌های ذخیره در ۲.۳۲.۱۵ عوض نمی‌شود ⇒ بعد از نصب هیچ ساخت دوباره‌ای نیست.
 */
object PrerenderBudget {
    const val MAX_ROUNDS = 2
    const val COOL_MS = 6 * 60 * 60_000L
    fun shouldTry(failedRounds: Int, lastFailAt: Long, now: Long): Boolean = failedRounds < MAX_ROUNDS || now - lastFailAt >= COOL_MS
}

// ───────────────────────────────── §69 one line per turn with every stage (approved proposal 2 of 2.32.14)

object TurnStages {
    /** -1 = آن مرحله در این نوبت نبود */
    fun line(wakeToListenMs: Long, speechMs: Long, sttMs: Long, modelMs: Long, modelSteps: Int, toFirstAudioMs: Long): String {
        fun v(x: Long) = if (x < 0) "—" else "${x}ms"
        return "turn stages: wake→listen ${v(wakeToListenMs)} · speech ${v(speechMs)} · end→stt ${v(sttMs)} · model ${v(modelMs)}" +
            (if (modelSteps > 0) " ($modelSteps step${if (modelSteps > 1) "s" else ""})" else "") + " · end→first audio ${v(toFirstAudioMs)}"
    }
}

// ───────────────────────────────── §70 all models down (5xx): the last clause may still be a local command (approved proposal 3)

/**
 * ساده‌ها (تایمر، زنگ، آهنگ، پیام) پیش از هر مدلی محلی اجرا می‌شوند (diag 317، 400). مدل فقط وقتی صدا زده می‌شود که درخواست کامل محلی فهمیده
 * نشد؛ اگر آن‌وقت همه‌ی مدل‌ها ۵xx دادند و جمله‌ی آخر درخواست ([CommandClause]) خودش یک دستور محلی است ⇒ همان جمله محلی اجرا می‌شود
 * (فقط یک بار، با نشانه‌ی [MARK]). وگرنه همان جمله‌ی صادق «الان سرور جواب نمی‌ده…».
 */
object ModelDown {
    const val MARK = "(model-down-local)"
    fun rerun(request: String, clause: String, hint: String, clauseIsLocal: Boolean): Boolean =
        !hint.contains(MARK) && clauseIsLocal && clause.isNotBlank() && clause.trim() != request.trim()
}

// ───────────────────────────────── §71 low-tier command on a too-short voice (owner decision 12:44)

/**
 * 2.32.13 diag 128–133 (تصمیم باز ۲.۳۲.۱۴، تأیید صاحب پروژه ۱۲:۴۴): تایمر/هشدار (سطح پایین) با صدای کوتاه که رد نشده (UNSURE، امتیازی زیر مرز رد
 * ندارد) ⇒ اجرا، بی «یه بار دیگه بگو». امتیاز رد (REJECTED) ⇒ همان درخواست تکرار. فقط سطح پایین؛ تماس/پیام/حساس دست نمی‌خورد.
 */
object ShortVoiceLow {
    enum class Voice { VERIFIED, UNSURE, REJECTED }
    fun run(voice: Voice, lowTierCommand: Boolean, scoreBelowReject: Boolean): Boolean =
        lowTierCommand && voice == Voice.UNSURE && !scoreBelowReject

    private val timer = Regex("(تایمر|زنگ ?ساعت|آلارم|الارم|هشدار|ساعت ?زنگ ?دار|بیدارم کن|بیدار ?کن)")
    fun isLowTier(text: String): Boolean = timer.containsMatchIn(text.replace('\u200c', ' '))
}

// ───────────────────────────────── §72 no «ادامه بدم؟» after a deliberate long-press stop (owner decision 12:44)

object ContinueOffer {
    enum class Stop { LONG_PRESS, SPOKEN_STOP, OTHER }
    fun offer(lastStop: Stop, hasUnfinished: Boolean): Boolean = hasUnfinished && lastStop == Stop.OTHER
    /** منشأ توقف (StopTrace) ⇒ نوع؛ لمس طولانی اُرب (شناور یا داخل اپ) = توقف عمدی */
    fun kind(source: String): Stop = when {
        source.contains("long-press") || source.contains("long press") || source.contains("longpress") -> Stop.LONG_PRESS
        source.contains("spoken") || source.contains("voice stop") -> Stop.SPOKEN_STOP
        else -> Stop.OTHER
    }
}

// ───────────────────────────────── §73 «اعراب‌گذاری کامل» removed (owner decision 12:44)

object RemovedPrefs {
    /** کلیدهایی که دیگر هیچ اثری ندارند و در اولین اجرا پاک می‌شوند */
    val KEYS = listOf("diacritics")
    /** برای تست: کلید تنظیمات برداشته‌شده */
    const val SETTING_ID = "voice.dia"
}

// ───────────────────────────────── §74 a shortcut tap while Velora only listens docks the orb (owner decision 12:44)

object ShortcutWhileListening {
    enum class D { DOCK, NEW_ASK }
    fun decide(sessionActive: Boolean, listening: Boolean, working: Boolean, speaking: Boolean): D =
        if (working || speaking || (sessionActive && listening)) D.DOCK else D.NEW_ASK
}

// ───────────────────────────────── §75 orb picker geometry: one source (owner UI fix 12:40–12:44)

/**
 * عکس صاحب پروژه (docs/specs/evidence/orb-picker-2.32.14.jpg): حلقه‌ی انتخاب «اصلی» بیضی افقی بود (قاب حلقه پهنای ستون = پهنای برچسب
 * داشت نه مربع)، گوی‌ها اندازه‌ی متفاوت، ردیف هلال تورفته، برچسب‌ها جابه‌جا و پیش‌نمایش زیر سربرگ بریده. قانون: همه‌ی اندازه‌ها از همین‌جا؛
 * قاب حلقه مربع و هم‌مرکز با گوی/رنگ؛ پهنای هر خانه ثابت؛ دید لبه‌ی چپ در همه‌ی ردیف‌ها برابر.
 */
object OrbPickerSpec {
    const val THUMB_DP = 56
    const val SWATCH_DP = 30
    const val RING_GAP_DP = 4
    const val RING_STROKE_DP = 2
    const val TILE_W_DP = 84
    const val SWATCH_TILE_W_DP = 64
    const val ROW_START_DP = 0
    const val PREVIEW_DP = 150
    const val PREVIEW_TOP_DP = 20
    const val PREVIEW_BOX_DP = PREVIEW_DP + PREVIEW_TOP_DP + 12

    /** اندازه‌ی قاب حلقه (مربع) برای [innerDp] */
    fun ringBox(innerDp: Int): Int = innerDp + 2 * (RING_GAP_DP + RING_STROKE_DP)

    /** تعداد خانه‌هایی که پیش از دید لبه کامل دیده می‌شوند و پهنای دید (dp) — برابر در همه‌ی ردیف‌ها */
    fun peek(rowWidthDp: Int, tileDp: Int = TILE_W_DP): Pair<Int, Int> {
        val full = ((rowWidthDp - ROW_START_DP) / tileDp).coerceAtLeast(1)
        return full to (rowWidthDp - ROW_START_DP - full * tileDp)
    }

    /** اندازه‌ی کشیدن تصویر گوی تا دایره‌ی دیده‌شده‌اش [THUMB_DP] شود ([circleFrac] = OrbArt.CIRCLE_FRAC؛ نشان ولورا تمام قاب است ⇒ ۱) */
    fun artSize(thumbDp: Int, circleFrac: Float): Float = thumbDp / circleFrac.coerceIn(0.3f, 1f)
}

// ───────────────────────────────── §76 hearing: hysteresis, short-utterance hangover, one more window for a tiny capture, NS by room noise

/**
 * صاحب پروژه ۱۲:۴۴: «صدای منو تشخیص نمی‌ده؛ توی شنیدن صدا ضعیفه». شواهد: diag 343–344 (noise=83 thr=217، شروع با rms=263، ۲۴۰ms گفتار،
 * پایان ۱۱۸۰ms، رونویسی خالی diag 351)، diag 367–376 (۳۶۰ms گفتار، رونوشت زنده «مده»، رونویسی خالی)، app-log-2 خط 98 (frames=0).
 * علت (از کد): همان آستانه‌ی شروع (نویز × ۲٫۶ ≈ ۸ dB) برای «هنوز حرف می‌زند» هم به کار می‌رفت ⇒ هجاهای آرام بعد از شروع «سکوت» حساب
 * می‌شدند و بعد از ۷۰۰ms ضبط بسته می‌شد. قانون‌ها (یک نقطه‌ی تصمیم هر کدام):
 *  - [CaptureHold]: بعد از شروع حرف، آستانه‌ی «هنوز حرف» پایین‌تر (نویز × ۱٫۶ ≈ ۴ dB)، شروع همان سخت‌گیری قبلی؛
 *  - [Hangover]: تا ۱ ثانیه گفتار، پایان فقط بعد از ۱ ثانیه سکوت (حرف کوتاهِ نیمه‌کاره بریده نشود)؛ بقیه همان ۷۰۰/۶۰۰ و یادگیری مکث؛
 *  - [ShortCapture]: ضبطی با کمتر از ۳۰۰ms گفتار یک پنجره‌ی دیگر (۱٫۵ ثانیه) گوش می‌دهد و اگر حرفی آمد به همان چسبیده می‌شود؛
 *  - [NsChoice]: کاهش نویز گوشی فقط وقتی کف نویز نوبت قبل بالاست (اتاق ساکت ⇒ NS خاموش تا صدای آرام سرکوب نشود؛ فرضیه، با لاگ سنجیده می‌شود).
 * امنیت صدا دست نمی‌خورد: همان صدا با همان دروازه سنجیده می‌شود.
 */
object CaptureHold {
    const val HOLD_FACTOR = 1.6
    const val HOLD_MIN = 100.0
    fun holdThreshold(noise: Double, onsetThreshold: Double): Double = minOf(onsetThreshold, maxOf(noise * HOLD_FACTOR, HOLD_MIN))
    fun loud(rms: Double, noise: Double, onsetThreshold: Double, speaking: Boolean): Boolean =
        if (speaking) rms > holdThreshold(noise, onsetThreshold) else rms > onsetThreshold
}

object Hangover {
    const val SHORT_SPEECH_MS = 1000
    const val SHORT_HANGOVER_MS = 1000
    /** حداقل سکوت لازم پیش از پایان، پیش از یادگیری مکث‌ها */
    fun base(speechMs: Int, shortMs: Int, flowingMs: Int): Int = when {
        speechMs < SHORT_SPEECH_MS -> maxOf(SHORT_HANGOVER_MS, shortMs)
        speechMs < 1500 -> shortMs
        else -> flowingMs
    }
}

object ShortCapture {
    const val MIN_VOICED_MS = 300L
    const val EXTRA_WAIT_MS = 1500L
    fun extend(voicedMs: Long, alreadyExtended: Boolean, ownPlaying: Boolean): Boolean = !alreadyExtended && !ownPlaying && voicedMs in 1 until MIN_VOICED_MS
}

object NsChoice {
    /** rms کف نویز (۱۶ بیتی) که زیرش اتاق ساکت است (≈ −۴۹ dBFS) */
    const val QUIET_FLOOR = 120.0
    fun ns(effects: Boolean, priorNoise: Double): Boolean = effects && (priorNoise <= 0.0 || priorNoise >= QUIET_FLOOR)
}
