package ir.dastyar.agent.calls

/** تبدیل نرخ نمونه‌برداری PCM شانزده‌بیتی تک‌کاناله، با حفظ فاز بین تکه‌ها (خطی؛ برای صدای تلفنی کافی است). */
class Resampler(val inRate: Int, val outRate: Int) {
    private var pos = 0.0          // موقعیت نمونه‌ی خروجی بعدی در محور ورودی (نسبت به ابتدای تکه‌ی فعلی)
    private var last: Short = 0    // آخرین نمونه‌ی تکه‌ی قبل
    private var hasLast = false

    fun process(pcm: ByteArray): ByteArray {
        val n = pcm.size / 2
        if (n == 0) return ByteArray(0)
        if (inRate == outRate) return pcm.copyOf(n * 2)
        fun s(i: Int): Int = if (i < 0) last.toInt() else ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)).toShort().toInt()
        val step = inRate.toDouble() / outRate
        val out = java.io.ByteArrayOutputStream(((n / step) + 4).toInt() * 2)
        var p = if (hasLast) pos else 0.0
        // p در بازه‌ی [-1, n-1]؛ نمونه‌ی i-1=-1 یعنی آخرین نمونه‌ی تکه‌ی قبل
        while (p <= n - 1) {
            val i0 = kotlin.math.floor(p).toInt()
            val frac = p - i0
            val a = s(i0); val b = s(minOf(i0 + 1, n - 1))
            val v = (a + (b - a) * frac).toInt().coerceIn(-32768, 32767)
            out.write(v and 0xff); out.write((v shr 8) and 0xff)
            p += step
        }
        pos = p - n
        last = s(n - 1).toShort(); hasLast = true
        return out.toByteArray()
    }
}

/** شکستن جریان PCM به قاب‌های هم‌اندازه (مثلاً ۱۰۰ میلی‌ثانیه برای فرستادن به Gemini). */
class FrameChunker(private val frameBytes: Int) {
    private val buf = java.io.ByteArrayOutputStream()
    fun push(b: ByteArray): List<ByteArray> {
        buf.write(b)
        if (buf.size() < frameBytes) return emptyList()
        val all = buf.toByteArray(); buf.reset()
        val out = ArrayList<ByteArray>()
        var o = 0
        while (all.size - o >= frameBytes) { out.add(all.copyOfRange(o, o + frameBytes)); o += frameBytes }
        if (o < all.size) buf.write(all, o, all.size - o)
        return out
    }
    fun flush(): ByteArray = buf.toByteArray().also { buf.reset() }
}

object PcmLevel {
    /** RMS نرمال‌شده‌ی ۰ تا ۱. */
    fun rms(pcm: ByteArray): Double {
        val n = pcm.size / 2
        if (n == 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) { val v = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)).toShort().toDouble(); sum += v * v }
        return kotlin.math.sqrt(sum / n) / 32768.0
    }
}

/**
 * خواندن «وضعیت دقیق تماس» از خروجی dumpsys telephony.registry (فقط برای فهمیدن این‌که طرف واقعاً جواب داد).
 * قالب در نسخه‌های اندروید فرق دارد؛ اگر پیدا نشد null برمی‌گردد و پل از نشانه‌ی جایگزین استفاده می‌کند.
 * PRECISE_CALL_STATE: 0=IDLE، 1=ACTIVE، 2=HOLDING، 3=DIALING، 4=ALERTING، 7=DISCONNECTED، 8=DISCONNECTING
 */
object PreciseCallParser {
    private val patterns = listOf(
        Regex("Foreground call state:\\s*(-?\\d+)"),
        Regex("mForegroundCallState=(-?\\d+)"),
        Regex("foregroundCallState=(-?\\d+)", RegexOption.IGNORE_CASE)
    )

    /** بیشترین «پیشرفت» بین همه‌ی سیم‌کارت‌ها: اگر یکی ACTIVE است همان. */
    fun foregroundState(dump: String): Int? {
        val states = patterns.flatMap { p -> p.findAll(dump).map { it.groupValues[1].toInt() }.toList() }
        if (states.isEmpty()) return null
        return when {
            1 in states -> 1
            4 in states -> 4
            3 in states -> 3
            else -> states.firstOrNull { it != 0 && it != -1 } ?: 0
        }
    }
}
