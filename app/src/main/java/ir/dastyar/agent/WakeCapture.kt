package ir.dastyar.agent

/**
 * پایان ضبطِ بعد از بیدارباش (منطق خالص، با تست واحد).
 *
 * کاربرها معمولاً بعد از بوق بیدارباش مکث می‌کنند؛ اگر ضبط با اولین سکوت تمام شود، دستور گم یا نیمه‌کاره ضبط می‌شود.
 *
 * اگر اسم تنها گفته شده، تا [graceMs] منتظر شروع دستور می‌ماند (صدای بوق [ignoreMs] اول حساب نمی‌شود)؛
 * وقتی دستور شروع شد، با [endSilenceMs] سکوت تمام می‌شود. اگر دستور در همان نفس گفته شده بود، زود تمام می‌شود.
 */
class WakeCapture(
    thr: Double,
    private val commandInline: Boolean,
    private val graceMs: Int = 3500,
    private val endSilenceMs: Int = 1200,
    private val ignoreMs: Int = 400,
    private val maxMs: Int = 15000,
    /**
     * وسط موزیک: بعد از آرام شدن آهنگ، کف صدا از [calFromMs] تا [calToMs] دوباره اندازه گرفته می‌شود
     * (کمترین سطح این بازه × ۱٫۸) تا صدای کاربر روی آهنگِ آرام‌شده سکوت حساب نشود. آستانه فقط پایین می‌آید. ۰ یعنی خاموش.
     */
    private val calFromMs: Int = 0,
    private val calToMs: Int = 0,
    private val minThr: Double = 300.0,
    /**
     * ۲.۲۴: پایان تطبیقی ([WakeEos]): دستور کوتاه («بعدی»، ۴ نویسه) با سکوت کوتاه‌تر تمام می‌شود، دستور بلند مثل قبل؛
     * [endSilenceMs] سقف است. در ۲.۲۳ دستور ۴ نویسه‌ای ۵٫۶ ثانیه ضبط شد.
     */
    private val adaptive: Boolean = false,
    private val music: Boolean = false,
    private val learnedPause: Int = 0
) {
    var thr: Double = thr
        private set
    private var calMin = Double.MAX_VALUE
    var capMs = 0
        private set
    private var silence = 0
    private var loudRun = 0
    /** بعد از اسم، صحبت تازه (دستور) شروع شد؟ */
    var commandStarted = commandInline
        private set
    /** میلی‌ثانیه‌های بلند (حرف) بعد از شروع دستور */
    var voicedMs = 0
        private set

    /** سکوت لازم برای پایان، همین حالا */
    fun endSilenceNow(): Int = if (!adaptive) endSilenceMs else WakeEos.endSilence(voicedMs, commandInline, music, learnedPause, endSilenceMs)

    /** یک قاب (به طول frameMs) را می‌خورد؛ true یعنی ضبط تمام است. */
    fun feed(level: Double, frameMs: Int = 100): Boolean {
        capMs += frameMs
        if (calToMs > 0 && capMs > calFromMs && capMs <= calToMs) {
            calMin = minOf(calMin, level)
            if (capMs + frameMs > calToMs) thr = maxOf(minThr, minOf(thr, calMin * 1.8))
        }
        val loud = level > thr
        if (loud) silence = 0 else silence += frameMs
        if (loud && commandStarted) voicedMs += frameMs
        if (!commandStarted && capMs > ignoreMs) {
            loudRun = if (loud) loudRun + frameMs else 0
            if (loudRun >= 200) commandStarted = true
        }
        if (capMs >= maxMs) return true
        val end = endSilenceNow()
        return if (commandStarted) silence >= end && capMs >= end
        else capMs >= graceMs
    }

    companion object {
        /**
         * WakeCapture مناسب لحظه‌ی بیدار شدن. [preNoise] سطح صدای ۳ ثانیه‌ی پیش از اسم (روی موزیک = صدای آهنگ).
         * روی موزیک: آستانه‌ی اولیه ۰٫۹ × موزیک (آهنگ همان لحظه آرام می‌شود)، کالیبراسیون دوباره بعد از آرام شدن،
         * سکوت پایان ۱٫۵ ثانیه و مهلت شروع دستور ۵ ثانیه.
         */
        fun forWake(preNoise: Double, commandInline: Boolean, music: Boolean, learnedPause: Int = EndOfSpeech.learnedPause): WakeCapture =
            if (!music) WakeCapture(maxOf(preNoise * 2.5, 300.0), commandInline, adaptive = true, learnedPause = learnedPause)
            else WakeCapture(maxOf(preNoise * 0.9, 300.0), commandInline, graceMs = 5000, endSilenceMs = 1500, calFromMs = 100, calToMs = 500,
                adaptive = true, music = true, learnedPause = learnedPause)
    }
}

/**
 * ۲.۲۴: سکوت پایان دستور بعد از بیدارباش (منطق خالص، با تست).
 *  - دستور خیلی کوتاه (کمتر از ۷۰۰ میلی‌ثانیه حرف، مثل «بعدی»): ۷۵۰ میلی‌ثانیه؛
 *  - کوتاه (تا ۱٫۵ ثانیه): ۹۰۰؛ بلند: سقف (۱۲۰۰، روی موزیک ۱۵۰۰) تا وسط جمله قطع نشود؛
 *  - دستوری که در همان نفسِ اسم گفته شد و بعد از اسم دیگر حرفی نیامد: ۷۰۰؛
 *  - روی موزیک +۳۰۰ (سطح آهنگِ آرام‌شده نوسان دارد)؛
 *  - کسی که در نوبت‌های قبل مکث‌های بلند کرده (EndOfSpeech.learnedPause): دست‌کم مکث خودش + ۲۵۰.
 */
object WakeEos {
    fun endSilence(voicedMs: Int, commandInline: Boolean, music: Boolean, learnedPause: Int, capMs: Int): Int {
        val base = when {
            commandInline && voicedMs == 0 -> 700
            voicedMs < 700 -> 750
            voicedMs < 1500 -> 900
            else -> capMs
        } + (if (music) 300 else 0)
        val adapt = if (learnedPause > 0) learnedPause + 250 else 0
        return maxOf(base, adapt).coerceAtMost(capMs)
    }
}

/**
 * ۲.۲۴: بیدارباش روی پخش اپ دیگر (منطق خالص، با تست).
 *
 * وقتی اپ دیگری (اسپاتیفای، سامسونگ موزیک…) پخش می‌کند مرجع پژواک نداریم (AudioPlaybackCapture برای اپ‌های دیگر به اجازه‌ی
 * MediaProjection در هر نشست نیاز دارد و خیلی از اپ‌ها ضبطش را ممنوع کرده‌اند)، و Vosk روی موزیک پیوسته هیچ‌وقت «نتیجه‌ی نهایی»
 * نمی‌دهد («final: no result (playback)» در لاگ ۲.۲۳). راه محافظه‌کارانه: بخش‌بندی با انرژی. صدای نزدیکِ کاربر از کف صدای آهنگ
 * (میانه‌ی ۳ ثانیه‌ی اخیر) بلندتر است؛ شروع یک «بخش» (دست‌کم [onsetMs] بالای کف × [onsetRatio]) تشخیص‌گر را از نو شروع می‌کند
 * و پایانش (افت [endMs] یا سقف [maxSegMs]) نتیجه‌ی نهایی را به زور می‌گیرد. تطبیق اسم همان WakeMatcher است (سخت‌گیری تغییری نمی‌کند).
 */
class PlaybackWakeGate(
    private val onsetRatio: Double = 1.8,
    private val minAbs: Double = 400.0,
    private val onsetMs: Int = 300,
    private val endMs: Int = 500,
    private val maxSegMs: Int = 3000,
    private val historyFrames: Int = 30,
    private val calFrames: Int = 10,
    private val frameMs: Int = 100
) {
    enum class Event { NONE, ONSET, END }

    private val hist = ArrayDeque<Double>()
    private var loudRun = 0
    private var inSeg = false
    private var segMs = 0
    private var quiet = 0
    private var segThr = 0.0
    val segmenting get() = inSeg

    fun floor(): Double {
        if (hist.isEmpty()) return 0.0
        val s = hist.sorted()
        return s[s.size / 2]
    }

    fun threshold(): Double = maxOf(floor() * onsetRatio, minAbs)

    fun feed(level: Double): Event {
        if (!inSeg) {
            if (hist.size < calFrames) { remember(level); return Event.NONE }
            if (level > threshold()) loudRun += frameMs else { loudRun = 0; remember(level) }
            if (loudRun >= onsetMs) { inSeg = true; segMs = loudRun; quiet = 0; segThr = threshold(); return Event.ONSET }
            return Event.NONE
        }
        segMs += frameMs
        if (level > segThr) quiet = 0 else quiet += frameMs
        if (quiet >= endMs || segMs >= maxSegMs) { inSeg = false; loudRun = 0; return Event.END }
        return Event.NONE
    }

    private fun remember(level: Double) { hist.addLast(level); while (hist.size > historyFrames) hist.removeFirst() }
}
