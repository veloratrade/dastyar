package ir.dastyar.agent

/**
 * 2.16: پایان ضبطِ بعد از بیدارباش (منطق خالص، با تست واحد).
 *
 * ریشه‌ی «اسمش را می‌گم، بوق می‌زند، دستور را می‌گم ولی کاری نمی‌کند»: حلقه‌ی بیدارباش بعد از شناختن اسم فقط
 * ۱٫۲ ثانیه سکوت صبر می‌کرد. کاربرها معمولاً بعد از بوق مکث می‌کنند؛ ضبط با «فقط اسم» تمام می‌شد، بعد صدا برای
 * رونویسی فرستاده می‌شد (۱ تا ۳ ثانیه) و فقط بعد از آن دوباره گوش داده می‌شد. دستوری که در همین فاصله گفته می‌شد
 * یا کلاً گم می‌شد یا از وسط ضبط می‌شد (کالیبراسیون روی صدای خود کاربر) و مدل دستور ناقص می‌گرفت.
 *
 * حالا: اگر اسم تنها گفته شده، تا [graceMs] منتظر شروع دستور می‌ماند (صدای بوق [ignoreMs] اول حساب نمی‌شود)؛
 * وقتی دستور شروع شد، با [endSilenceMs] سکوت تمام می‌شود. اگر دستور در همان نفس گفته شده بود، مثل قبل زود تمام می‌شود.
 */
class WakeCapture(
    private val thr: Double,
    private val commandInline: Boolean,
    private val graceMs: Int = 3500,
    private val endSilenceMs: Int = 1200,
    private val ignoreMs: Int = 400,
    private val maxMs: Int = 15000
) {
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
}
