package ir.dastyar.agent

/**
 * سطح صدای خروجیِ دستیار برای گوی (2.15): گوی هنگام حرف زدن با «همان صدایی که الان از بلندگو پخش می‌شود» می‌تپد.
 * PCM هر تکه قبل از نوشتن در AudioTrack به قاب‌های ۲۰ میلی‌ثانیه‌ای تبدیل و سطحش ذخیره می‌شود؛ گوی با موقعیت
 * واقعی پخش (playbackHeadPosition یا currentPosition) سطح همان لحظه را می‌خواند، پس تپش با صدا هم‌زمان است.
 * وقتی PCM در دست نیست (MP3 مایکروسافت یا موتور گوشی) ‎-1 برمی‌گرداند و گوی تپش نرمِ خودش را دارد.
 */
object OutputLevel {
    private val levels = ArrayList<Float>()
    /** 2.17: RMS خطی هر قاب (مرجع پخش برای رد صدای خود ولورا در barge-in) */
    private val rmsList = ArrayList<Double>()
    @Volatile private var rate = 24000
    @Volatile private var frameSamples = 480
    @Volatile private var head: (() -> Long)? = null   // موقعیت پخش به «نمونه»
    @Volatile private var active = false

    /** شروع یک پخش تازه با نرخ نمونه‌ی rate؛ headSamples موقعیت پخش فعلی را به نمونه برمی‌گرداند. */
    @Synchronized fun begin(rate: Int, headSamples: () -> Long) {
        levels.clear(); rmsList.clear(); this.rate = rate.coerceAtLeast(1); frameSamples = (rate / 50).coerceAtLeast(1); head = headSamples; active = true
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
            if (n > 0) { val r = kotlin.math.sqrt(sum / n); levels.add(level(r)); rmsList.add(r) }
        }
    }

    @Synchronized fun end() { active = false; head = null; levels.clear(); rmsList.clear() }

    private fun pos(): Long? = try { head?.invoke() } catch (_: Exception) { null }

    /**
     * 2.17: RMS پخشِ «همین حالا» برای مقایسه با میکروفون؛ بیشینه‌ی چند قاب اخیر (تأخیر خروجی/اتاق ~۱۰۰ تا ۲۰۰ میلی‌ثانیه). ‎-1 یعنی نامعلوم.
     */
    fun refRms(backFrames: Int = 10, aheadFrames: Int = 2): Double {
        val p = pos() ?: return -1.0
        synchronized(this) {
            if (!active || rmsList.isEmpty()) return -1.0
            val idx = (p / frameSamples).toInt()
            var m = 0.0
            for (i in (idx - backFrames)..(idx + aheadFrames)) if (i in rmsList.indices) m = maxOf(m, rmsList[i])
            return m
        }
    }

    /** میلی‌ثانیه‌ی پخش‌شده از جمله‌ی فعلی، یا ‎-1 */
    fun playedMs(): Long { val p = pos() ?: return -1; return if (active) p * 1000 / rate else -1 }

    /** میلی‌ثانیه‌ی صدایی که تا الان برای پخش رسیده (کل جمله، وقتی همه رسیده باشد) */
    @Synchronized fun pushedMs(): Long = if (active) rmsList.size * 20L else -1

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
