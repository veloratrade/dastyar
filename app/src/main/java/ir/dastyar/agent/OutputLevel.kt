package ir.dastyar.agent

/**
 * سطح صدای خروجیِ دستیار برای گوی (2.15): گوی هنگام حرف زدن با «همان صدایی که الان از بلندگو پخش می‌شود» می‌تپد.
 * PCM هر تکه قبل از نوشتن در AudioTrack به قاب‌های ۲۰ میلی‌ثانیه‌ای تبدیل و سطحش ذخیره می‌شود؛ گوی با موقعیت
 * واقعی پخش (playbackHeadPosition یا currentPosition) سطح همان لحظه را می‌خواند، پس تپش با صدا هم‌زمان است.
 * وقتی PCM در دست نیست (MP3 مایکروسافت یا موتور گوشی) ‎-1 برمی‌گرداند و گوی تپش نرمِ خودش را دارد.
 */
object OutputLevel {
    private val levels = ArrayList<Float>()
    @Volatile private var frameSamples = 480
    @Volatile private var head: (() -> Long)? = null   // موقعیت پخش به «نمونه»
    @Volatile private var active = false

    /** شروع یک پخش تازه با نرخ نمونه‌ی rate؛ headSamples موقعیت پخش فعلی را به نمونه برمی‌گرداند. */
    @Synchronized fun begin(rate: Int, headSamples: () -> Long) {
        levels.clear(); frameSamples = (rate / 50).coerceAtLeast(1); head = headSamples; active = true
    }

    /** PCM شانزده‌بیتی (little-endian) که همین الان در صف پخش گذاشته شد. */
    @Synchronized fun push(pcm: ByteArray, off: Int = 0, len: Int = pcm.size - off) {
        if (!active) return
        var i = off
        val end = off + len - 1
        val fs = frameSamples
        while (i < end) {
            var sum = 0.0; var n = 0
            while (n < fs && i < end) {
                val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
                sum += v * v; n++; i += 2
            }
            if (n > 0) levels.add(level(kotlin.math.sqrt(sum / n)))
        }
    }

    @Synchronized fun end() { active = false; head = null; levels.clear() }

    /** سطح ۰ تا ۱ در همین لحظه‌ی پخش، یا ‎-1 اگر نامعلوم. */
    fun current(): Float {
        val h = head ?: return -1f
        val pos = try { h() } catch (_: Exception) { return -1f }
        synchronized(this) {
            if (!active || levels.isEmpty()) return -1f
            val idx = (pos / frameSamples).toInt()
            return if (idx in levels.indices) levels[idx] else 0f
        }
    }

    /** RMS به ۰..۱ با مقیاس لگاریتمی (گفتار عادی ≈ ۰٫۴ تا ۰٫۸). */
    fun level(rms: Double): Float {
        if (rms < 60.0) return 0f
        val db = 20 * kotlin.math.log10(rms / 32768.0)   // ‎-55 dB … 0 dB
        return ((db + 55) / 45).toFloat().coerceIn(0f, 1f)
    }
}
