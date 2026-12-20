package ir.dastyar.agent

/*
 * ۲.۳۲.۵: رفع‌های لاگ گوشی ۲.۳۲.۴ (SM-A266B، اندروید ۱۷، ۲۰۲۶-۱۲-۲۰ ۱۵:۵۴–۱۶:۰۱). منطق خالص و بی‌وابستگی به ارائه‌دهنده.
 * جزئیات و فرضیه‌ها: docs/specs/device-2.32.4-fixes.md. تست: Device2325Test.
 */

/** ۲.۳۲.۵ (#۲): نوبت بیدارباش بی دستور (رونویسی خالی/خطا/لغو) مثل «اسم تنها» رفتار می‌کند. */
object WakeEmpty {
    enum class Step { GREET_THEN_LISTEN, CONTINUE }

    /**
     * [wakeTurn] نوبت اول بیدارباش، [sttFailed] رونویسی نشد (خطا، مهلت، لغو سرگردان)، [commandText] متن بعد از اسم (null = هنوز
     * معلوم نیست). نوبت بیدارباشی که دستور ندارد هرگز بی‌صدا بسته نمی‌شود: «جانم؟» ذخیره‌شده + ۸ ثانیه گوش دادن.
     */
    fun step(wakeTurn: Boolean, sttFailed: Boolean, commandText: String?): Step = when {
        !wakeTurn -> Step.CONTINUE
        sttFailed -> Step.GREET_THEN_LISTEN
        commandText != null && commandText.isBlank() -> Step.GREET_THEN_LISTEN
        else -> Step.CONTINUE
    }
}

/** ۲.۳۲.۵: ردگیری بستن گفت‌وگو (لاگ ۱۵:۵۸:۵۵ هیچ خطی برای بسته شدن نداشت). */
object SessionTrace {
    @Volatile var lastEndCall: String = "no endVoiceSession call"

    /** گفت‌وگوی بیدارباش بی هیچ جواب/سلام گفتاری و بی «پایان بی‌صدای» عمدی تمام شد؟ */
    fun silentEnd(fromWake: Boolean, turns: Int, greeted: Boolean, spoke: Boolean, quietEnd: Boolean): Boolean =
        fromWake && !greeted && !spoke && !quietEnd && turns <= 1

    /** CancellationException وقتی خود گفت‌وگو هنوز فعال است = سرگردان (نه لغو واقعی) */
    fun strayCancel(jobActive: Boolean, sessionActive: Boolean): Boolean = jobActive && sessionActive

    /** اولین قاب پشته بیرون از خود SessionTrace/endVoiceSession (کلاس.تابع:خط) */
    fun caller(stack: Array<StackTraceElement>): String =
        stack.firstOrNull { it.methodName != "endVoiceSession" && it.methodName != "endVoiceSession\$default" && !it.className.endsWith("SessionTrace") && !it.methodName.startsWith("caller") }
            ?.let { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" } ?: "?"
}

/**
 * ۲.۳۲.۵ (#۳): آهنگ خود ولورا با پژواک خودش مکث نمی‌شود. لاگ ۲.۳۲.۴ (۱۵:۵۴:۵۱، ۱۵:۵۵:۳۷): نوبت پیگیری روی آهنگ با snr ۵٫۳/۶٫۱،
 * ERLE ≈ ۴ dB، فقط ۳۰۰ میلی‌ثانیه «بلند»، رونویسی خالی — آهنگ ~۴ ثانیه مکث شد. حالا:
 *  - AEC برای «شروع حرف» آماده است فقط وقتی تأخیر قفل شده و (فیلتر گرم یا ERLE ≥ [READY_ERLE_DB]) — ۳ dB کافی نبود؛
 *  - پیش از آن، شروع حرف ≥ [AecWarmup.FACTOR] برابر آستانه (۳ به‌جای ۲٫۵)؛
 *  - مکث آهنگ فقط بعد از شواهد گفتار: دست‌کم [PAUSE_VOICED_MS] قاب بلندِ «واکه‌دار» (zcr در بازه‌ی گفتار و سهم نزدیک‌گوینده)
 *    بعد از شروع؛ اگر ضبط پیش از آن تمام شد آهنگ هرگز مکث نمی‌کند.
 */
object OwnEchoPause {
    const val READY_ERLE_DB = 6.0
    const val PAUSE_VOICED_MS = 400
    /** zcr قاب ۲۰ میلی‌ثانیه‌ای گفتار واکه‌دار (۱۶ کیلوهرتز): پایین‌تر = هوم/ضربه‌ی بم، بالاتر = خش/سنج */
    const val ZCR_MIN = 0.015
    const val ZCR_MAX = 0.28
    /** سهم صدای بعد از AEC به صدای خام: پژواکِ خالص با AEC کم می‌شود؛ حرف نزدیک تقریباً دست نمی‌خورد */
    const val NEAR_RATIO = 0.55

    fun aecReady(delayLocked: Boolean, warm: Boolean, erleDb: Double): Boolean =
        delayLocked && (warm || (!erleDb.isNaN() && erleDb >= READY_ERLE_DB))

    /** یک قاب شواهد گفتار است؟ ([residual] بعد از AEC، [raw] پیش از آن) */
    fun voicedEvidence(loud: Boolean, zcr: Double, residual: Double, raw: Double): Boolean =
        loud && zcr in ZCR_MIN..ZCR_MAX && (raw <= 1.0 || residual / raw >= NEAR_RATIO)

    /** شمارنده‌ی یک نوبت: true وقتی باید همین حالا آهنگ مکث شود (یک بار) */
    class Gate(private val needMs: Int = PAUSE_VOICED_MS) {
        var evidenceMs = 0; private set
        var fired = false; private set
        fun feed(evidence: Boolean, frameMs: Int): Boolean {
            if (fired) return false
            if (evidence) evidenceMs += frameMs
            if (evidenceMs >= needMs) { fired = true; return true }
            return false
        }
    }
}

/**
 * ۲.۳۲.۵ (#۴): زمان درخواست دوم (hedge) از زمان‌های واقعیِ اخیر همان مدل، با در نظر گرفتن طول صدا. لاگ ۲.۳۲.۴: درخواست دوم در ۱٫۵
 * ثانیه تقریباً در هر نوبت (مدل اول ۲–۳ ثانیه جواب می‌داد) ⇒ دو برابر فراخوانی (۱۱۹ فراخوانی Gemini در روز). علت: زمان‌ها فقط در
 * حافظه‌ی برنامه بود (هر بار باز شدن برنامه = «شروع سرد»)، و کف ۱٫۵ ثانیه برای شروع سرد.
 */
object AdaptiveHedge {
    /** چند میلی‌ثانیه به ازای هر ثانیه صدا (لاگ: ۲ ثانیه ≈ ۲٫۴ ثانیه، ۱۲٫۶ ثانیه ≈ ۴ ثانیه) */
    const val MS_PER_AUDIO_S = 150.0
    const val MARGIN = 1.4
    const val WINDOW = 12
    /** بعد از یک مهلت/قطعی: تا این مدت درخواست دوم زود (اتصال مشکوک) */
    const val AFTER_TIMEOUT_MS = 10 * 60_000L
    /** بیکاری بیش از عمر اتصال‌های استخر: پیش از درخواست، استخر خالی شود (اتصال تازه، بی درخواست اضافه) */
    const val IDLE_EVICT_MS = 4 * 60_000L + 30_000L

    /** صدک ۷۵ */
    fun p75(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        return s[(kotlin.math.ceil(0.75 * s.size).toInt() - 1).coerceIn(0, s.size - 1)]
    }

    /** زمان مورد انتظار برای [audioMs] از نمونه‌های (زمان، طول صدا) */
    fun expected(samples: List<Pair<Long, Long>>, audioMs: Long): Double? {
        val norm = samples.map { (ms, a) -> ms - MS_PER_AUDIO_S * a / 1000.0 }
        val base = p75(norm) ?: return null
        return (base + MS_PER_AUDIO_S * audioMs.coerceAtLeast(0) / 1000.0).coerceAtLeast(300.0)
    }

    fun hedgeMs(samples: List<Pair<Long, Long>>, audioMs: Long, min: Long, max: Long, fallback: Long): Long {
        val e = expected(samples, audioMs) ?: return fallback
        return (e * MARGIN).toLong().coerceIn(min, max)
    }

    fun shouldEvictPool(lastOkAt: Long, now: Long): Boolean = lastOkAt > 0 && now - lastOkAt > IDLE_EVICT_MS
}

/** ۲.۳۲.۵ (#۵a): ساختن صدای سلام‌ها در پس‌زمینه وقتی بیدارباش/گفت‌وگو شروع شد. */
object PrefetchDefer {
    enum class Next { CONTINUE, DEFER }

    /**
     * [completed] صدای این جمله کامل رسید، [idleNow] هنوز بیکار است (بی بیدارباش، گفت‌وگو، کار، حرف). اتصال وسط ساختن قطع شد چون
     * بیدارباش/گفت‌وگو شروع شد ⇒ ادامه نده، بعداً دوباره (قطعیِ بی‌دلیل ⇒ جمله‌ی بعد).
     */
    fun next(completed: Boolean, idleNow: Boolean): Next = if (!idleNow) Next.DEFER else Next.CONTINUE

    const val RETRY_MS = 30_000L
}

/**
 * ۲.۳۲.۵ (#۵b): جواب به سلامی که سؤال بود. لاگ ۱۵:۵۶:۴۱: سلام «بله؟ باز کاری با سارا داری؟» و بعد «ببین گوش بده» → verdict=yes
 * (چون «بده» در فهرست «آره»هاست). حرفی که خودش درخواست است جواب بله/نه نیست.
 */
object GreetAnswer {
    private val pure = setOf("آره", "اره", "بله", "بعله", "آری", "باشه", "حتما", "اوکی", "اوکیه", "اکی", "چشم", "حله", "اوهوم", "آها", "اها", "آهان", "اهان",
        "نه", "نخیر", "خیر", "نچ", "نوچ", "لطفا", "دیگه", "جان", "جون", "عزیزم", "مرسی", "ممنون", "بذار", "بزار", "بذارش", "بزارش", "پخش", "کن", "بکن", "همینو", "همون",
        "yes", "no", "ok", "okay", "sure", "yeah", "nope", "حالا", "نمی‌خوام", "نمیخوام", "نه‌خیر", "ولش", "بیخیال", "فعلا", "خوبه", "عالیه", "آرره", "اکیه")

    /** verdict فقط وقتی کل حرف یک جواب کوتاه است؛ وگرنه null (درخواست تازه، مسیر عادی) */
    fun verdict(text: String): String? {
        val words = VoiceText.normFa(text).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 4) return null
        val pureN = pure.map { VoiceText.normFa(it) }.toSet()
        if (words.any { it !in pureN }) return null
        return VoiceText.yesNoVerdict(text)
    }
}

/** ۲.۳۲.۵: کلید صدای ذخیره‌شده‌ی جمله‌ی کوتاه = متن + شکل گفتاری نهایی (عوض شدن تلفظ ⇒ فایل تازه) */
object QuickKey {
    fun of(text: String, spokenForm: String): Int = if (spokenForm == text) text.hashCode() else (text + "\u0001" + spokenForm).hashCode()
}
