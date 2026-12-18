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
    private val minThr: Double = 300.0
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

    /** یک قاب (به طول frameMs) را می‌خورد؛ true یعنی ضبط تمام است. */
    fun feed(level: Double, frameMs: Int = 100): Boolean {
        capMs += frameMs
        if (calToMs > 0 && capMs > calFromMs && capMs <= calToMs) {
            calMin = minOf(calMin, level)
            if (capMs + frameMs > calToMs) thr = maxOf(minThr, minOf(thr, calMin * 1.8))
        }
        val loud = level > thr
        if (loud) silence = 0 else silence += frameMs
        if (!commandStarted && capMs > ignoreMs) {
            loudRun = if (loud) loudRun + frameMs else 0
            if (loudRun >= 200) commandStarted = true
        }
        if (capMs >= maxMs) return true
        return if (commandStarted) silence >= endSilenceMs && capMs >= endSilenceMs
        else capMs >= graceMs
    }

    companion object {
        /**
         * WakeCapture مناسب لحظه‌ی بیدار شدن. [preNoise] سطح صدای ۳ ثانیه‌ی پیش از اسم (روی موزیک = صدای آهنگ).
         * روی موزیک: آستانه‌ی اولیه ۰٫۹ × موزیک (آهنگ همان لحظه آرام می‌شود)، کالیبراسیون دوباره بعد از آرام شدن،
         * سکوت پایان ۱٫۵ ثانیه و مهلت شروع دستور ۵ ثانیه.
         */
        fun forWake(preNoise: Double, commandInline: Boolean, music: Boolean): WakeCapture =
            if (!music) WakeCapture(maxOf(preNoise * 2.5, 300.0), commandInline)
            else WakeCapture(maxOf(preNoise * 0.9, 300.0), commandInline, graceMs = 5000, endSilenceMs = 1500, calFromMs = 100, calToMs = 500)
    }
}
