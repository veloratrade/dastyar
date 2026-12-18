package ir.dastyar.agent

/**
 * تشخیص «کاربر وسط حرف دستیار شروع به صحبت کرد» (barge-in) روی قاب‌های ۲۰ میلی‌ثانیه‌ای (منطق خالص، با تست واحد).
 *
 * میکروفون با منبع VOICE_COMMUNICATION و حذف پژواک (AEC) باز است، ولی ته‌مانده‌ی صدای خود دستیار (پژواک) همیشه کامل حذف نمی‌شود.
 * پس:
 *  - ۳۰۰ میلی‌ثانیه‌ی اول فقط «کف پژواک» اندازه گرفته می‌شود و هیچ تصمیمی گرفته نمی‌شود؛
 *  - کف پژواک از صدک ۶۰ قاب‌های غیرِبلندِ ۱ ثانیه‌ی اخیر به‌روز می‌شود (با بلند و آرام شدن صدای دستیار جابه‌جا می‌شود)؛
 *  - آستانه = بیشترِ (کف × factor) و یک کف مطلق؛
 *  - فقط حرفِ پیوسته‌ی دست‌کم needMs (پیش‌فرض ۳۵۰ میلی‌ثانیه) با حداکثر یک قاب افت پذیرفته می‌شود؛ ضربه و سرفه‌ی کوتاه نه.
 */
class BargeInDetector(
    val factor: Double = 3.0,
    val minAbs: Double = 1100.0,
    private val calFrames: Int = 15,
    val needMs: Int = 350,
    private val frameMs: Int = 20,
    private val historyFrames: Int = 50
) {
    private val hist = ArrayDeque<Double>()
    private var frames = 0
    /** میلی‌ثانیه‌های پیوسته‌ی بلند تا الان */
    var runMs = 0
        private set
    private var gap = 0

    fun floor(): Double {
        if (hist.isEmpty()) return 0.0
        val s = hist.sorted()
        return s[((s.size - 1) * 0.6).toInt()]
    }

    fun threshold(): Double = maxOf(floor() * factor, minAbs)

    /** یک قاب (RMS) را می‌خورد؛ true یعنی صحبت کاربر تأیید شد. */
    fun feed(rms: Double): Boolean {
        frames++
        if (frames <= calFrames) { remember(rms); return false }
        if (rms > threshold()) {
            runMs += frameMs; gap = 0
        } else if (runMs > 0 && gap == 0) {
            gap = 1   // یک قاب افت وسط هجا بخشیده می‌شود
        } else {
            runMs = 0; gap = 0
            remember(rms)
        }
        return runMs >= needMs
    }

    private fun remember(rms: Double) {
        hist.addLast(rms); while (hist.size > historyFrames) hist.removeFirst()
    }
}
