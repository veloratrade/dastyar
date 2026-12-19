package ir.dastyar.agent

/**
 * ۲.۲۵.۱: تشخیص «کاربر وسط حرف ولورا شروع به صحبت کرد» با قاعده‌ی پنجره‌ای (منطق خالص، با تست واحد).
 *
 * لاگ ۲.۲۵ (Samsung SM-A266B): روی VOICE_COMMUNICATION (AEC + NS گوشی) صدای کاربر وسط TTS تقریباً کامل حذف می‌شد
 * (AEC گوشی در «دوطرفه حرف زدن» صدای نزدیک را هم می‌بُرد): «candidate onset rms=762 run=60ms» و ۱۰۰ میلی‌ثانیه بعد
 * «cancel rms=117»؛ شرط «۲۰۰ میلی‌ثانیه‌ی پیوسته» هرگز برآورده نشد. حالا:
 *  - میکروفون گفت‌وگوی هم‌زمان VOICE_RECOGNITION (یا MIC) بدون AEC/NS گوشی است و پژواک را NLMS خودمان با PCM همان TTS
 *    کم می‌کند ([BargeMic]). این کلاس روی «ته‌مانده»ی بعد از NLMS کار می‌کند؛
 *  - آستانه نسبت به پژواک باقی‌مانده: thr = max(minAbs, noiseK×کف نویز, echoK×پژواک پیش‌بینی‌شده) که پژواک پیش‌بینی‌شده
 *    = (نسبت ته‌مانده ÷ مرجع، صدک ۸۵ قاب‌های بی‌حرف) × مرجع همین لحظه؛
 *  - به‌جای «پیوسته»: دست‌کم [needVoicedMs] قاب صدادار در [windowMs] اخیر (با [hangoverMs] مهلت پیش از لغو)؛
 *  - محافظ خودبیداری: قاب صدادار باید (۱) ZCR گفتاری داشته باشد (ضربه/خش پهن‌باند و هوم رد) و (۲) وقتی NLMS فعال است،
 *    نسبت ته‌مانده ÷ خام بالاتر از همان نسبتِ پژواکِ تنها باشد (پژواک خودِ ولورا را NLMS کم می‌کند، صدای کاربر را نه)؛
 *  - [refWarmFrames] قاب اول هر پخش فقط یاد گرفته می‌شود (NLMS هنوز همگرا نشده) و تصمیمی گرفته نمی‌شود.
 */
class BargeVad(
    val minAbs: Double = 300.0,
    val echoK: Double = 1.6,
    val noiseK: Double = 3.0,
    val windowMs: Int = 360,
    val needVoicedMs: Int = 150,
    val onsetVoicedMs: Int = 60,
    val hangoverMs: Int = 240,
    private val frameMs: Int = 20,
    private val calFrames: Int = 10,
    private val refWarmFrames: Int = 15,
    val zcrMin: Double = 0.01,
    val zcrMax: Double = 0.35,
    val dtMargin: Double = 0.15,
    /** مرجع نامعلوم (موتور TTS گوشی بی‌PCM) روی بلندگو: آستانه ×۱٫۴ */
    private val strictWhenNoRef: Boolean = true
) {
    enum class Event { NONE, ONSET, CANCEL, CONFIRMED }

    /** یک قاب ۲۰ میلی‌ثانیه‌ای: [residual] RMS بعد از NLMS، [raw] RMS پیش از NLMS، [ref] RMS مرجع پخش (‎-1 نامعلوم) */
    data class Frame(val residual: Double, val raw: Double, val ref: Double, val zcr: Double, val aecActive: Boolean)

    private val noise = ArrayDeque<Double>()
    private val resRatios = ArrayDeque<Double>()
    private val dtRatios = ArrayDeque<Double>()
    private val unknownFloor = ArrayDeque<Double>()
    private val window = ArrayDeque<Boolean>()
    private val windowFrames = maxOf(1, windowMs / frameMs)
    private val needFrames = (needVoicedMs + frameMs - 1) / frameMs
    private val onsetFrames = maxOf(1, (onsetVoicedMs + frameMs - 1) / frameMs)
    private var frames = 0
    private var voicedInWindow = 0
    private var onset = false
    private var confirmed = false
    private var lastVoicedFrame = -1
    private var onsetFrame = -1

    /** چرا قاب آخر «صدادار» حساب نشد (برای لاگ): below / zcr / echo / warmup / cal / "" (صدادار بود) */
    var lastReject: String = ""
        private set

    /** میلی‌ثانیه‌های صدادار در پنجره‌ی اخیر */
    val voicedMs: Int get() = voicedInWindow * frameMs
    /** از شروع احتمالی (ONSET) تا الان */
    val sinceOnsetMs: Int get() = if (onsetFrame >= 0) (frames - onsetFrame) * frameMs else 0

    private fun pct(l: Collection<Double>, p: Double): Double = l.sorted().let { it[((it.size - 1) * p).toInt()] }

    /** نسبت ته‌مانده ÷ مرجع (صدک ۸۵)؛ تا ۱۰ نمونه یاد گرفته نشده، پیش‌فرض محافظه‌کار ۰٫۶ */
    fun coupling(): Double = if (resRatios.size < 10) 0.6 else pct(resRatios, 0.85)

    fun floor(): Double = if (noise.isEmpty()) 0.0 else pct(noise, 0.6)

    /** نسبت ته‌مانده ÷ خامِ پژواکِ تنها (صدک ۸۰)؛ ۱ یعنی NLMS هنوز چیزی کم نکرده */
    fun echoRatio(): Double = if (dtRatios.size < 10) 1.0 else pct(dtRatios, 0.8)

    fun echoEstimate(ref: Double): Double = when {
        ref < 0 -> if (unknownFloor.isEmpty()) 0.0 else pct(unknownFloor, 0.8)
        ref > REF_ACTIVE -> coupling() * ref
        else -> 0.0
    }

    fun threshold(ref: Double): Double {
        val base = maxOf(minAbs, noiseK * floor(), echoK * echoEstimate(ref))
        return if (ref < 0 && strictWhenNoRef) base * 1.4 else base
    }

    private fun learn(f: Frame) {
        when {
            f.ref < 0 -> push(unknownFloor, f.residual, 75)
            f.ref > REF_ACTIVE -> {
                push(resRatios, (f.residual / f.ref).coerceIn(0.0, 8.0), 75)
                if (f.aecActive && f.raw > 1.0) push(dtRatios, (f.residual / f.raw).coerceIn(0.0, 1.5), 75)
            }
            else -> push(noise, f.residual, 50)
        }
    }

    private fun push(q: ArrayDeque<Double>, v: Double, max: Int) { q.addLast(v); while (q.size > max) q.removeFirst() }

    /** صدادار بودن یک قاب (بدون یادگیری) */
    fun isVoiced(f: Frame): Boolean {
        if (f.residual <= threshold(f.ref)) { lastReject = "below"; return false }
        if (f.zcr < zcrMin || f.zcr > zcrMax) { lastReject = "zcr"; return false }
        if (f.aecActive && f.ref > REF_ACTIVE && f.raw > 1.0) {
            val ratio = f.residual / f.raw
            if (ratio < minOf(0.9, echoRatio() + dtMargin)) { lastReject = "echo"; return false }
        }
        lastReject = ""
        return true
    }

    fun feed(f: Frame): Event {
        if (confirmed) return Event.NONE
        frames++
        if (frames <= calFrames) { lastReject = "cal"; learn(f); return Event.NONE }
        // شروع هر پخش: NLMS و نسبت پژواک هنوز یاد گرفته نشده‌اند
        if (f.ref > REF_ACTIVE && resRatios.size < refWarmFrames && !onset) { lastReject = "warmup"; learn(f); return Event.NONE }
        val v = isVoiced(f)
        window.addLast(v); if (v) voicedInWindow++
        while (window.size > windowFrames) { if (window.removeFirst()) voicedInWindow-- }
        if (v) lastVoicedFrame = frames
        // قاب بلندی که فقط به‌خاطر ZCR رد شد (ضربه/خش) پژواک نیست: یاد گرفته نمی‌شود تا آستانه بی‌جا بالا نرود
        else if (!onset && lastReject != "zcr") learn(f)
        if (onset && !v && (frames - lastVoicedFrame) * frameMs >= hangoverMs) {
            onset = false; onsetFrame = -1
            window.clear(); voicedInWindow = 0
            return Event.CANCEL
        }
        if (voicedInWindow >= needFrames) { confirmed = true; return Event.CONFIRMED }
        if (!onset && voicedInWindow >= onsetFrames) {
            onset = true
            // شروع واقعی = اولین قاب صدادار در پنجره
            val firstIdx = window.indexOfFirst { it }
            onsetFrame = frames - (window.size - 1 - firstIdx)
            return Event.ONSET
        }
        return Event.NONE
    }

    companion object {
        /** مرجع پخش بالاتر از این یعنی ولورا همین حالا صدا پخش می‌کند */
        const val REF_ACTIVE = 150.0

        /** نرخ عبور از صفر (تعداد تغییر علامت ÷ نمونه‌ها) */
        fun zcr(buf: ShortArray, n: Int): Double {
            if (n < 2) return 0.0
            var c = 0
            for (i in 1 until n) if ((buf[i] >= 0) != (buf[i - 1] >= 0)) c++
            return c.toDouble() / (n - 1)
        }
    }
}

/**
 * ۲.۲۵.۱: منبع میکروفون گفت‌وگوی هم‌زمان (منطق خالص، با تست).
 * با مرجع PCM و AEC خودمان: VOICE_RECOGNITION → MIC (بدون AEC/NS گوشی، که صدای کاربر را در دوطرفه حرف زدن می‌بُرد)،
 * و فقط اگر باز نشدند VOICE_COMMUNICATION با AEC+NS. بدون مرجع روی بلندگو همان VOICE_COMMUNICATION قبلی.
 * با هدفون پژواکی نیست: VOICE_RECOGNITION بدون جلوه.
 */
object BargeMic {
    const val VOICE_RECOGNITION = 6
    const val MIC = 1
    const val VOICE_COMMUNICATION = 7

    data class Plan(val sources: List<Int>, val platformEffects: Boolean, val why: String) {
        /** جلوه‌های گوشی (AEC/NS) برای منبعی که واقعاً باز شد: فقط روی VOICE_COMMUNICATION یا وقتی طرح می‌خواهد */
        fun effectsFor(source: Int): Boolean = platformEffects || source == VOICE_COMMUNICATION
    }

    fun plan(onSpeaker: Boolean, haveRef: Boolean, ownAec: Boolean): Plan = when {
        !onSpeaker -> Plan(listOf(VOICE_RECOGNITION, MIC, VOICE_COMMUNICATION), false, "headphones: no echo path")
        haveRef && ownAec -> Plan(listOf(VOICE_RECOGNITION, MIC, VOICE_COMMUNICATION), false, "PCM reference + own NLMS AEC; platform AEC/NS off (it suppresses near-end in double talk)")
        else -> Plan(listOf(VOICE_COMMUNICATION), true, if (!haveRef) "no PCM reference → platform AEC" else "own AEC off in settings → platform AEC")
    }

    /** کمینه‌ی مطلق آستانه برای منبع: VOICE_COMMUNICATION با NS خیلی آرام‌تر است */
    fun minAbs(source: Int, onSpeaker: Boolean): Double = when {
        !onSpeaker -> 250.0
        source == VOICE_COMMUNICATION -> 250.0
        else -> 350.0
    }

    fun name(source: Int): String = when (source) { VOICE_RECOGNITION -> "VOICE_RECOGNITION"; MIC -> "MIC"; VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"; else -> "src$source" }
}
