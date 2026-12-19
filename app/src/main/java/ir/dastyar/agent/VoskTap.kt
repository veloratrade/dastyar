package ir.dastyar.agent

import org.vosk.Model
import org.vosk.Recognizer

/**
 * ۲.۲۵.۲: مدل Vosk بیدارباش برای کارهای دیگر هم (کلمه‌های حرف کاربر بعد از قطع). مدل فقط وقتی بسته می‌شود که هیچ ضبطی از آن
 * استفاده نمی‌کند (بستن مدلِ در حال استفاده در کد بومی Vosk می‌ترکد).
 */
object VoskShare {
    private var model: Model? = null
    private var users = 0
    private var retired: Model? = null

    @Synchronized fun set(m: Model) { model = m }

    /** سرویس بیدارباش تمام شد: true یعنی همین حالا بستن مدل امن است؛ وگرنه آخرین کاربر می‌بندد */
    @Synchronized fun retire(m: Model?): Boolean {
        if (model === m) model = null
        if (users > 0 && m != null) { retired = m; return false }
        return true
    }

    @Synchronized fun acquire(): Model? { val m = model ?: return null; users++; return m }

    @Synchronized fun release() {
        if (users > 0) users--
        if (users == 0) retired?.let { r -> retired = null; try { r.close() } catch (_: Throwable) {} }
    }
}

/** شمارش کلمه‌های Vosk روی یک ضبط (فقط بعد از تأیید حرف کاربر). null اگر مدل بارگذاری نشده است. */
class VoskTap private constructor(private val rec: Recognizer) {
    private val finals = ArrayList<String>()
    private var partialWords = 0
    private var frames = 0
    private var closed = false

    companion object {
        fun open(): VoskTap? {
            val m = VoskShare.acquire() ?: return null
            return try { VoskTap(Recognizer(m, 16000f)) } catch (_: Throwable) { VoskShare.release(); null }
        }
    }

    fun feed(buf: ShortArray, n: Int) {
        if (closed || n <= 0) return
        try {
            if (rec.acceptWaveForm(buf, n)) {
                WakeMatcher.parseAlternatives(rec.result).firstOrNull()?.first?.takeIf { it.isNotBlank() }?.let { finals.add(it) }
                partialWords = 0
            } else if (++frames % 5 == 0) {
                partialWords = WakeMatcher.parsePartial(rec.partialResult).split(' ').count { it.isNotBlank() }
            }
        } catch (_: Throwable) {}
    }

    fun feed(bytes: ByteArray) {
        val n = bytes.size / 2
        val s = ShortArray(n) { ((bytes[2 * it + 1].toInt() shl 8) or (bytes[2 * it].toInt() and 0xff)).toShort() }
        feed(s, n)
    }

    /** کلمه‌های نهایی + ناتمام تا الان */
    fun words(): Int = finals.sumOf { f -> f.split(' ').count { it.isNotBlank() } } + partialWords

    /** پایان: متن کامل Vosk (برای لاگ) و آزاد کردن تشخیص‌گر */
    fun close(): String {
        if (closed) return finals.joinToString(" ")
        closed = true
        try { WakeMatcher.parseAlternatives(rec.finalResult).firstOrNull()?.first?.takeIf { it.isNotBlank() }?.let { finals.add(it) } } catch (_: Throwable) {}
        try { rec.close() } catch (_: Throwable) {}
        VoskShare.release()
        return finals.joinToString(" ")
    }
}
