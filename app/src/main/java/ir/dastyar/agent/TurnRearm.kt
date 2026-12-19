package ir.dastyar.agent

/**
 * تشخیص پایان پخش صدای دستیار تا میکروفون نوبت بعد به‌موقع باز شود (منطق خالص، با تست واحد).
 *
 * AudioTrack در حالت STREAM پخش را فقط وقتی (دوباره) شروع می‌کند که داده‌ی صف به یک «حداقل وابسته به دستگاه» برسد
 * (مستند AudioTrack.play). پس جواب خیلی کوتاه یا دنباله‌ی آخر بعد از underrun ممکن است هرگز پخش نشود و
 * playbackHeadPosition به کل قاب‌ها نرسد؛ در آن صورت isSpeaking روشن می‌ماند و میکروفون باز نمی‌شود.
 *
 * راه‌حل: بعد از آخرین تکه، سکوت به اندازه‌ی بافر نوشته می‌شود (و در اندروید ۱۲+ آستانه‌ی شروع ۱۰۰ میلی‌ثانیه است)
 * تا همه‌ی صدای واقعی پخش شود؛ پایان پخش با [PlaybackWait] (رسیدن به آخر، یا ثابت ماندن موقعیت، یا مهلتِ طول واقعی صدا) سنجیده
 * می‌شود؛ و اگر باز هم «در حال گفتن» بیش از حد طول بکشد، [SpeakWatchdog] آن را می‌شکند و میکروفون دوباره باز می‌شود.
 */
class PlaybackWait(
    private val totalFrames: Long,
    private val rate: Int,
    private val startMs: Long,
    headAtStart: Long = 0,
    private val stallMs: Long = 700,
    marginMs: Long = 1500
) {
    private var lastHead = headAtStart
    private var lastMoveAt = startMs
    private val deadline = startMs + ((totalFrames - headAtStart).coerceAtLeast(0) * 1000 / rate.coerceAtLeast(1)) + marginMs

    /** true یعنی پخش تمام است (یا گیر کرده و نباید بیشتر منتظر ماند). */
    fun done(nowMs: Long, head: Long): Boolean {
        if (head >= totalFrames) return true
        if (head != lastHead) { lastHead = head; lastMoveAt = nowMs }
        else if (head > 0 && nowMs - lastMoveAt >= stallMs) return true
        return nowMs >= deadline
    }
}

/** سقف زمانی «در حال گفتن» برای یک جمله: زنجیره‌ی کامل Live → Edge → گوشی به‌علاوه‌ی زمان خواندن. */
object SpeakWatchdog {
    fun deadlineMs(startMs: Long, chars: Int): Long = startMs + 20_000L + chars.coerceIn(0, 600) * 150L
    fun overdue(nowMs: Long, deadline: Long, speaking: Boolean) = speaking && nowMs > deadline
}

/**
 * سطح نویزی که از یک نوبت به نوبت بعد منتقل می‌شود (پیش‌فرض کالیبراسیون).
 * اگر کاربر چند نوبت پشت‌سرهم روی ته‌صدای دستیار حرف بزند، نویز اندازه‌گیری‌شده بالا می‌رود؛ بدون سقف، آستانه از صدای کاربر بالاتر می‌رود.
 * قاعده: پایین آمدن آزاد، بالا رفتن حداکثر ۲۵٪ در هر نوبت و سقف مطلق [MAX].
 */
object NoisePrior {
    const val MAX = 500.0
    fun next(prev: Double, measured: Double): Double {
        if (measured <= 0) return prev
        val up = if (prev > 0) minOf(measured, prev * 1.25) else measured
        return up.coerceAtMost(MAX)
    }
}
