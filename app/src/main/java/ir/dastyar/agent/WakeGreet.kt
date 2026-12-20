package ir.dastyar.agent

/*
 * ۲.۳۲.۱ — بیدار شدن مثل آدم (منطق خالص، با تست: WakeGreet2321Test).
 * گزارش گوشی (SM-A266B، ۲.۳۲.۰): بعد از گفتن فقط اسم («سارا») بوق/گوی می‌آمد و گفت‌وگو بی‌صدا بسته می‌شد. علت‌ها در کد:
 *  1) مرحله‌ی ۲ (رونویسی اسم) اسم دلخواه را با املای دیگر («ساره»، «Sara») نمی‌شناخت → «name absent from transcript» → بستن بی‌صدا؛
 *  2) با قفل صدای صاحب گوشی، نوبتِ بیدارباشی که فقط اسم بود («too short to verify») نادیده و گفت‌وگو بی‌صدا بسته می‌شد؛
 *  3) نوبت دستورِ بعد از اسم تنها (کوتاه، UNSURE) در «گفت‌وگوی تازه» نادیده و بسته می‌شد؛
 *  4) رونویسی خالیِ صدای اسم (Gemini چیزی ننوشت) هم «رد» حساب می‌شد.
 * حالا: اسم تنها → یک سلام کوتاه و متنوع («جانم؟»، «بله، بفرمایید.»…) و تا ~۸ ثانیه صبورانه گوش دادن؛ اگر دستور در همان نفس بود سلامی
 * گفته نمی‌شود. رد مرحله‌ی ۲ وقتی مرحله‌ی ۱ مطمئن بود یا متن فقط ۱–۲ کلمه بود، به‌جای بستن بی‌صدا «سلام و گوش دادن» است.
 */

/** جمله‌های سلام بعد از اسم تنها. */
object WakeGreeting {
    data class Line(val id: Int, val shown: String, val spoken: String)

    /** کوتاه (برای صدا زدن‌های پشت‌سرهم) */
    val SHORT = listOf(
        Line(0, "جانم؟", "جانَم؟"),
        Line(1, "بله؟", "بَله؟"),
    )
    /** گرم‌تر (بعد از مکث طولانی‌تر) */
    val WARM = listOf(
        Line(2, "بله، بفرمایید.", "بَله، بِفَرمایید."),
        Line(3, "جانم، بفرمایید.", "جانَم، بِفَرمایید."),
        Line(4, "در خدمتم.", "دَر خِدمَتَم."),
        // ۲.۳۲.۸: سلام ≤ ۲ کلمه (SelfLine.MAX_GREETING_WORDS)؛ قبلاً «سلام، چه کاری انجام بدم؟»
        Line(5, "سلام، بفرمایید.", "سَلام، بِفَرمایید."),
    )
    val ALL = SHORT + WARM
    const val HELLO_ID = 5

    /** کمتر از این فاصله از سلام قبلی: فقط جمله‌ی کوتاه */
    const val RECENT_MS = 60_000L
    /** «سلام…» فقط وقتی از سلام قبلی دست‌کم این‌قدر گذشته (پشت‌سرهم «سلام» گفتن آزاردهنده است) */
    const val HELLO_GAP_MS = 30 * 60_000L
    /** بعد از سلام، صبر برای شروع حرف کاربر */
    const val LISTEN_MS = 8000L

    /**
     * انتخاب جمله: هرگز همان جمله‌ی دفعه‌ی قبل؛ صدا زدن دوباره در کمتر از یک دقیقه → کوتاه؛ «سلام…» فقط بعد از نیم ساعت.
     * [rnd] هر عدد نامنفی (تصادفی در اپ، ثابت در تست).
     */
    fun pick(lastId: Int, lastAt: Long, now: Long, rnd: Int): Line {
        val gap = if (lastAt <= 0L) Long.MAX_VALUE else now - lastAt
        val pool = (if (gap < RECENT_MS) SHORT else ALL).filter { it.id != lastId && (it.id != HELLO_ID || gap >= HELLO_GAP_MS) }
            .ifEmpty { SHORT.filter { it.id != lastId } }
        return pool[Math.floorMod(rnd, pool.size)]
    }

    /**
     * ۲.۳۲.۲: فقط از میان جمله‌هایی که صدایشان روی گوشی ذخیره است ([available]، شناسه‌ها) — پخش محلی فوری. null اگر هیچ‌کدام.
     * همان قاعده‌ها (نه تکرار، کوتاه وقتی تازه صدا زده، «سلام» بعد از نیم ساعت)؛ اگر قاعده‌ها چیزی باقی نگذاشت، هر جمله‌ی ذخیره‌شده‌ی غیرتکراری.
     */
    fun pick(lastId: Int, lastAt: Long, now: Long, rnd: Int, available: Set<Int>): Line? {
        val cached = ALL.filter { it.id in available }
        if (cached.isEmpty()) return null
        val gap = if (lastAt <= 0L) Long.MAX_VALUE else now - lastAt
        val pool = cached.filter { (gap >= RECENT_MS || it in SHORT) && it.id != lastId && (it.id != HELLO_ID || gap >= HELLO_GAP_MS) }
            .ifEmpty { cached.filter { it.id != lastId && it.id != HELLO_ID } }
            .ifEmpty { cached }
        return pool[Math.floorMod(rnd, pool.size)]
    }
}

/** بعد از بیدار شدن: سلام و گوش دادن، اجرای دستور، یا بستن بی‌صدا. */
object GreetFlow {
    enum class Step { GREET_THEN_LISTEN, RUN_COMMAND, CLOSE_QUIET, KEEP_LISTENING }

    /** متن تا این تعداد کلمه بدون اسم = اسمی که بد نوشته شده («ساره»، «Sara»، «بله»)، نه جمله‌ی تلویزیون */
    const val NEAR_NAME_MAX_WORDS = 2
    /** در گفت‌وگویی که با سلام شروع شد، تا این تعداد نوبتِ «نامطمئن» (نه صدای آشکارا دیگر) نادیده و گوش دادن ادامه */
    const val MAX_UNSURE_AFTER_GREETING = 2

    /**
     * نوبت بیدارباش رونویسی شد. [nameOk]: مرحله‌ی ۲ اسم را پیدا کرد (یا لازم نبود)؛ [afterName]: متن بعد از برداشتن اسم؛
     * [strong]: مرحله‌ی ۱ (Vosk) اسم را در بهترین حدس نتیجه‌ی نهایی داشت.
     */
    fun onWakeTurn(nameOk: Boolean, transcript: String, afterName: String, strong: Boolean): Step {
        if (!nameOk) return afterReject(transcript, strong)
        return if (WakeMatcher.tokens(afterName).isEmpty()) Step.GREET_THEN_LISTEN else Step.RUN_COMMAND
    }

    /**
     * مرحله‌ی ۲ اسم را در متن پیدا نکرد. قبلاً همیشه بستن بی‌صدا. حالا: متن خالی یا ۱–۲ کلمه (اسمِ بد نوشته‌شده) یا مرحله‌ی ۱ مطمئن →
     * سلام و گوش دادن (متنِ بی‌اسم اجرا نمی‌شود)؛ فقط جمله‌ی بلندِ بی‌اسم با مرحله‌ی ۱ نامطمئن (مثلاً تلویزیون) بی‌صدا بسته می‌شود.
     */
    fun afterReject(transcript: String, strong: Boolean): Step {
        // ۲.۳۲.۱۱ §26 (WakeConfirm، صاحب پروژه): اسم تأیید نشد ⇒ فقط مرحله‌ی ۱ مطمئن سلام می‌گیرد؛ ضعیف ⇒ بی‌صدا (قبلاً ۱–۲ کلمه‌ی بی‌اسم هم سلام می‌گرفت)
        return if (WakeConfirm.decide(strong, cloudHasName = false) == WakeConfirm.D.GREET_OR_RUN) Step.GREET_THEN_LISTEN else Step.CLOSE_QUIET
    }

    /**
     * «فقط اسم» (نوبت دستور هم‌زمان شروع شده و سلام گفته شده): نتیجه‌ی رونویسیِ صدای اسم دیرتر می‌رسد. رد فقط وقتی متن بلند و بی‌اسم
     * است و مرحله‌ی ۱ هم مطمئن نبود؛ وگرنه (متن خالی، ۱–۲ کلمه، اسم با املای دیگر) پذیرفته — قبلاً دستورِ بعدی کاربر را دور می‌ریخت.
     */
    fun nameOnlyRejects(transcript: String?, reason: String?, strong: Boolean): Boolean =
        WakeConfirm.decide(strong, if (transcript == null) null else reason == null) == WakeConfirm.D.SILENT

    /**
     * نوبتِ اولِ گفت‌وگو را قفل صدا نادیده گرفت. در گفت‌وگویی که با سلام شروع شد و صدا «آشکارا دیگری» نبود، گوش دادن ادامه دارد
     * (صاحب گوشی می‌تواند کامل‌تر بگوید)؛ وگرنه بی‌صدا بسته می‌شود (مثل ۲.۳۲.۰).
     */
    fun onFirstTurnIgnored(greeted: Boolean, otherVoice: Boolean, ignoredSoFar: Int): Step =
        if (greeted && !otherVoice && ignoredSoFar < MAX_UNSURE_AFTER_GREETING) Step.KEEP_LISTENING else Step.CLOSE_QUIET
}

/**
 * ۲.۳۲.۱: نمایه‌ی صدای ثبت‌شده با موتور فعلی جور است؟ تا ۲.۳۲.۰ نمایه‌ی ناسازگار بی‌صدا «باز» می‌ماند (UNAVAILABLE → جواب به همه)
 * یا «خالی» (موتور ناشناخته → قفل خاموش) و کاربر خبر نداشت.
 */
object ProfileHealth {
    enum class Status { OK, NOT_ENROLLED, LEGACY, ENGINE_UNAVAILABLE, MODEL_MISSING, UNKNOWN_ENGINE, DIM_MISMATCH }

    /** طول بردار هر موتور (CAM++ = ۱۹۲؛ x-vector Vosk = ۱۲۸) */
    const val CAMPP_DIM = 192
    const val VOSK_DIM = 128

    fun check(switchOn: Boolean, raw: String?, p: SpeakerVerify.Profile, libOk: Boolean, modelReady: Boolean): Status {
        if (!switchOn) return Status.OK
        if (raw.isNullOrBlank()) return Status.NOT_ENROLLED
        if (!SpkEngines.known(p.engine)) return Status.UNKNOWN_ENGINE
        if (p.isEmpty) return Status.DIM_MISMATCH
        val dim = p.enrolled.first().size
        if (p.engine == SpkEngines.CAMPP) {
            if (dim == VOSK_DIM) return Status.DIM_MISMATCH
            if (!libOk) return Status.ENGINE_UNAVAILABLE
            if (!modelReady) return Status.MODEL_MISSING
        } else {
            if (dim == CAMPP_DIM) return Status.DIM_MISMATCH
            if (!modelReady) return Status.MODEL_MISSING
        }
        return if (p.legacy) Status.LEGACY else Status.OK
    }

    /** باید با یک جمله‌ی روشن به ثبت دوباره دعوت شود؟ */
    fun needsReenroll(s: Status) = s != Status.OK

    const val SHOWN = "برای این‌که فقط به صدای خودت جواب بدم، صدات رو دوباره ثبت کن: تنظیمات ← حریم خصوصی و امنیت ← «ثبت یا آزمایش صدای من»."
    const val SPOKEN = "صِدات رو باید دوبارِه ثَبت کُنی؛ اَز تَنظیمات، قِسمَتِ حَریمِ خُصوصی."
    const val SHOWN_NOT_ENROLLED = "«فقط به صدای من جواب بده» روشنه ولی صدایی ثبت نشده؛ از تنظیمات ← حریم خصوصی و امنیت صدات رو ثبت کن."
    const val SPOKEN_NOT_ENROLLED = "هَنوز صِدات رو ثَبت نَکَردی؛ اَز تَنظیمات، قِسمَتِ حَریمِ خُصوصی ثَبتِش کُن."
    /** فاصله‌ی گفتن دوباره */
    const val SAY_EVERY_MS = 12 * 3600_000L

    fun text(s: Status): Pair<String, String> = if (s == Status.NOT_ENROLLED) SHOWN_NOT_ENROLLED to SPOKEN_NOT_ENROLLED else SHOWN to SPOKEN

    fun why(s: Status): String = when (s) {
        Status.OK -> "ok"
        Status.NOT_ENROLLED -> "switch on but nothing enrolled"
        Status.LEGACY -> "legacy 2.27–2.31 profile (weak)"
        Status.ENGINE_UNAVAILABLE -> "profile is CAM++ but the sherpa-onnx library does not load on this phone"
        Status.MODEL_MISSING -> "speaker model file missing (deleted or never downloaded)"
        Status.UNKNOWN_ENGINE -> "profile engine unknown to this version"
        Status.DIM_MISMATCH -> "profile vectors do not match the engine (dimension)"
    }
}

/** ۲.۳۲.۱: سکوتِ بلند اول/آخر ضبط پیش از فرستادن برای رونویسی برداشته می‌شود (صدای کمتر ← جواب زودتر). */
object SttTrim {
    /** فقط ضبط‌های دست‌کم این‌قدر بلند */
    const val MIN_AUDIO_MS = 4000L
    /** حاشیه‌ی نگه‌داشته‌شده دو طرف گفتار (قاب ۱۰ میلی‌ثانیه‌ای) */
    const val MARGIN_FRAMES = 50
    /** کمتر از این صرفه‌جویی: دست نمی‌خورد */
    const val MIN_SAVE_MS = 1000L

    /** بازه‌ی نگه‌داشتنی (نمونه‌ها)، یا null یعنی همه */
    fun bounds(pcm: ShortArray): IntRange? {
        if (pcm.size < MIN_AUDIO_MS * 16) return null
        val sp = SpeechSpan.analyze(pcm, MARGIN_FRAMES)
        if (sp.speechFrames < 20 || sp.end <= sp.start) return null
        val saved = sp.start + (pcm.size - sp.end)
        if (saved < MIN_SAVE_MS * 16) return null
        return sp.start until sp.end
    }
}
