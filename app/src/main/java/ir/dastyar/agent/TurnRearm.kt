package ir.dastyar.agent

/**
 * 2.16 — «دستور اول را می‌شنود، دستور دوم را نه» (منطق خالص، با تست واحد).
 *
 * ریشه‌ی دقیق: بعد از جواب نوبت اول، حلقه‌ی گفت‌وگو (AgentService) تا وقتی speaker.isSpeaking=true است میکروفون را باز نمی‌کند.
 * صدای Live با AudioTrack در حالت STREAM پخش می‌شد و «تمام شدن» فقط وقتی پذیرفته می‌شد که playbackHeadPosition به تعداد کل
 * قاب‌های نوشته‌شده برسد (LiveTts.kt، 2.15 خط ۲۳۹؛ Speaker.playWithTrack حتی سقف زمانی نداشت). اما AudioTrack در حالت STREAM
 * پخش را فقط وقتی (دوباره) شروع می‌کند که داده‌ی صف به یک «حداقل وابسته به دستگاه» برسد (مستند رسمی AudioTrack.play: «playback will
 * not actually start playing until the data path is filled to a device-specific minimum level… Similarly… after the track underruns»؛
 * بافر این‌جا ۱ ثانیه بود):
 *  - جواب کوتاه‌تر از بافر («باشه»، «انجام شد») اصلاً شروع نمی‌شد یا دیر شروع می‌شد؛
 *  - وقتی تکه‌های Live از شبکه کندتر از پخش می‌رسیدند (underrun)، دنباله‌ی آخر (< ۱ ثانیه) دیگر پخش نمی‌شد.
 * در هر دو حالت playbackHeadPosition هرگز به کل قاب‌ها نمی‌رسید ← حلقه‌ی انتظار تا سقف ۳۰ ثانیه (به‌علاوه‌ی تا ۲۵ ثانیه انتظار
 * برای turnComplete) می‌چرخید و isSpeaking روشن می‌ماند. کاربر دستور دوم را همان ثانیه‌های بعد از جواب می‌گفت؛ میکروفون هنوز
 * باز نشده بود و چیزی ضبط نمی‌شد. وقتی بالاخره گوش می‌داد، کاربر دیگر حرفی نمی‌زد و بعد از ۹ ثانیه گفت‌وگو با صدای پایان بسته می‌شد.
 * نوبت اول این مشکل را نداشت چون قبلش هیچ صدایی پخش نشده بود. (اصلاحات VAD در 2.14.2 درست بودند ولی به این مسیر نمی‌رسیدند.)
 *
 * اصلاح: بعد از آخرین تکه، سکوت به اندازه‌ی بافر نوشته می‌شود (و در اندروید ۱۲+ آستانه‌ی شروع ۱۰۰ میلی‌ثانیه است)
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
 * ریشه‌ی «بعد از چند نوبت دیگر نمی‌شنود»: نویز نوبت قبل بی‌حد ذخیره می‌شد و کالیبراسیون نوبت بعد تا دو برابر آن بالا می‌رفت؛
 * اگر چند نوبت پشت‌سرهم کاربر بلافاصله (روی ته‌صدای دستیار) حرف می‌زد، نویز هر نوبت تا دو برابر می‌شد و آستانه از صدای کاربر بالاتر می‌رفت.
 * حالا: پایین آمدن آزاد، بالا رفتن حداکثر ۲۵٪ در هر نوبت و سقف مطلق [MAX].
 */
object NoisePrior {
    const val MAX = 500.0
    fun next(prev: Double, measured: Double): Double {
        if (measured <= 0) return prev
        val up = if (prev > 0) minOf(measured, prev * 1.25) else measured
        return up.coerceAtMost(MAX)
    }
}
