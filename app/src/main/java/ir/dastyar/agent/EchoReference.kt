package ir.dastyar.agent

import android.media.AudioRecord
import android.media.AudioTimestamp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * تبدیل نرخ نمونه به ۱۶ کیلوهرتز با فیلتر sinc پنجره‌دار (پایین‌گذر ۷٫۲ کیلوهرتز) تا مرجع AEC همان طیفی را داشته باشد
 * که میکروفونِ ۱۶ کیلوهرتزی می‌شنود (بدون تاخوردگی بسامدهای بالای آهنگ). منطق خالص، نگاشت دقیق:
 * خروجی k متناظر با موقعیت k·inRate/16000 ورودی است (بی‌فاز).
 */
class Resampler16k(val inRate: Int) {
    private val pass = inRate == OUT
    /** بسامد قطع نسبت به نرخ ورودی (چرخه در نمونه) */
    private val cf = 0.45 * min(inRate, OUT).toDouble() / inRate
    /** نیم‌پهنای هسته (نمونه‌ی ورودی) */
    private val half = if (pass) 0 else (ZERO_CROSSINGS / (2 * cf)).toInt() + 1
    private val table: DoubleArray
    private var buf = DoubleArray(4096)
    private var bufStart = 0L     // اندیس مطلق اولین نمونه‌ی buf
    private var bufLen = 0
    private var outIdx = 0L       // اندیس خروجی بعدی

    init {
        val n = half * SUB + 1
        table = DoubleArray(n)
        for (i in 0 until n) {
            val m = i.toDouble() / SUB
            val x = 2 * cf * m
            val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
            val w = 0.5 + 0.5 * cos(PI * m / half)   // هنینگ
            table[i] = 2 * cf * sinc * w
        }
    }

    private fun h(m: Double): Double {
        val a = kotlin.math.abs(m) * SUB
        val i = a.toInt()
        if (i >= table.size - 1) return 0.0
        val f = a - i
        return table[i] * (1 - f) + table[i + 1] * f
    }

    /** [n] نمونه‌ی تک‌کاناله‌ی ورودی؛ خروجی‌های آماده به [emit] (در آرایه‌ی [out]) و تعدادشان برگردانده می‌شود. */
    fun process(input: DoubleArray, n: Int, out: DoubleArray): Int {
        if (pass) { val c = min(n, out.size); System.arraycopy(input, 0, out, 0, c); outIdx += c; return c }
        if (bufLen + n > buf.size) buf = buf.copyOf(max(buf.size * 2, bufLen + n + 1024))
        System.arraycopy(input, 0, buf, bufLen, n)
        bufLen += n
        val end = bufStart + bufLen   // اولین اندیس ناموجود
        var produced = 0
        while (produced < out.size) {
            // موقعیت دقیق: outIdx·inRate/16000
            val num = outIdx * inRate
            val center = num / OUT
            val frac = (num % OUT).toDouble() / OUT
            if (center + half + 1 >= end) break
            var s = 0.0
            val lo = max(center - half, bufStart)
            val hi = center + half + 1
            var j = lo
            while (j <= hi) {
                s += buf[(j - bufStart).toInt()] * h((center + frac) - j)
                j++
            }
            out[produced++] = s
            outIdx++
        }
        // دور ریختن نمونه‌هایی که دیگر لازم نیستند
        val keepFrom = (outIdx * inRate) / OUT - half - 2
        val drop = (keepFrom - bufStart).toInt().coerceIn(0, bufLen)
        if (drop > 0) {
            System.arraycopy(buf, drop, buf, 0, bufLen - drop)
            bufLen -= drop; bufStart += drop
        }
        return produced
    }

    companion object {
        const val OUT = 16000
        private const val ZERO_CROSSINGS = 8
        private const val SUB = 128
    }
}

/**
 * مرجع پخش پخش‌کننده‌ی داخلی برای حذف پژواک: PCM واقعیِ رفته به بلندگو، تک‌کاناله و ۱۶ کیلوهرتز، با اندیس پیوسته،
 * و نگاشت زمان به اندیس با مُهر زمانی AudioTrack (getTimestamp؛ اگر نبود موقعیت پخش). هر AudioTrack تازه یک «دوره» است.
 */
open class PlaybackEchoRef : EchoRefSource {
    private companion object { const val SIZE = 1 shl 16 }      // ~۴ ثانیه
    private val ring = DoubleArray(SIZE)
    @Volatile var written = 0L
        private set
    private var epoch = 0
    private var epochBase = 0L
    private var epochRate = 44100
    @Volatile private var tsEpoch = -1
    @Volatile private var tsFrame = 0L
    @Volatile private var tsNanos = 0L
    @Volatile private var playing = false
    @Volatile private var lastWrite = 0L
    /** مُهر زمانی واقعی AudioTrack در دسترس بود (نه تخمین از موقعیت پخش) */
    @Volatile var precise = false
        private set

    /** شروع AudioTrack تازه با نرخ [outRate]؛ شماره‌ی دوره را برمی‌گرداند. */
    @Synchronized fun newEpoch(outRate: Int): Int {
        // ۲.۲۵.۳: نمونه‌های دوره‌ی قبل که بعد از توقف هرگز پخش نشدند «مرده»‌اند (مرجع صفر)
        if (stopAt < written) { deadFrom = stopAt; deadTo = written }
        stopAt = Long.MAX_VALUE
        epoch++
        epochBase = written
        epochRate = outRate
        tsEpoch = -1
        return epoch
    }

    /**
     * ۲.۲۵.۳: از این اندیس به بعد (تا شروع دوره‌ی تازه) هیچ‌وقت پخش نشد: صدای قطع‌شده (barge-in، halt) یا «یه لحظه…»یی که
     * یک‌جا در مرجع نوشته شده بود. لاگ ۲.۲۵.۲ (۱۵:۱۵:۵۰): بعد از قطع «یه لحظه…»، AEC همان PCMِ پخش‌نشده را مرجع می‌خواند،
     * GCC روی حرف کاربر × مرجع بی‌ربط «قفل» شد (۱۰۸٫۹ms) و همین تأخیر غلط ۳۰ دقیقه در حافظه ماند (ERLE=۰ در همه‌ی ضبط‌های بعد).
     */
    @Volatile private var stopAt = Long.MAX_VALUE
    @Volatile private var deadFrom = 0L
    @Volatile private var deadTo = 0L

    /** ۲.۲۵.۳: سوگیری نگاشت تخمینی (موقعیت پخش) نسبت به مُهر دقیق، فریم خروجی؛ از اولین مُهر دقیق هر دوره یاد گرفته می‌شود */
    @Volatile var looseBiasFrames = 0L
        private set
    @Volatile private var haveBias = false
    @Volatile private var tsBiasUsed = 0L

    override val mappingPrecise: Boolean get() = precise
    override val mappingEpoch: Int get() = epoch

    /** نمونه‌های مرجع ۱۶ کیلوهرتز (به ترتیب، از ابتدای دوره پیوسته) */
    @Synchronized fun append(ep: Int, samples: DoubleArray, n: Int, gain: Double) {
        if (ep != epoch) return
        for (i in 0 until n) {
            ring[((written + i) and (SIZE - 1).toLong()).toInt()] = samples[i] * gain
        }
        written += n
        lastWrite = System.nanoTime()
    }

    private var looseLate = 0

    /**
     * نگاشت «فریم پخش ↔ زمان». مُهر دقیق (getTimestamp) همان‌طور پذیرفته می‌شود. تخمین از موقعیت پخش پله‌ای و دیرتر از واقع است،
     * پس زودترین نگاشت نگه داشته می‌شود و فقط اگر چند بار پشت‌سرهم خیلی دیرتر بود (گیر کردن پخش) جابه‌جا می‌شود؛ وگرنه لرزش
     * چندمیلی‌ثانیه‌ای هر بار AEC را از نو هم‌تراز و فیلترش را پاک می‌کرد.
     */
    fun timestamp(ep: Int, frame: Long, nanos: Long, isPrecise: Boolean) {
        if (ep != epoch) return
        val rate = epochRate
        if (isPrecise || tsEpoch != ep || precise) {
            if (!isPrecise && precise && tsEpoch == ep) return   // مُهر دقیق داریم؛ تخمین لازم نیست
            // ۲.۲۵.۳: اولین مُهر دقیق بعد از نگاشت تخمینی همین دوره: فاصله‌ی دو نگاشت = سوگیری تخمین (تأخیر خروجی). لاگ ۲.۲۵.۲:
            // جمله‌های Live با track=false شروع و وسطشان track=true می‌شدند؛ پرش نگاشت (resyncs=2–3) هم‌ترازی را عوض می‌کرد.
            // سوگیری یاد گرفته‌شده از این به بعد از نگاشت تخمینی کم می‌شود تا دو نگاشت یکی باشند.
            if (isPrecise && tsEpoch == ep && !precise) {
                val looseAt = tsFrame + (nanos - tsNanos) * rate / 1_000_000_000L
                val raw = looseAt + tsBiasUsed - frame
                if (kotlin.math.abs(raw) < rate * 3L / 10) {
                    looseBiasFrames = if (haveBias) (looseBiasFrames * 3 + raw) / 4 else raw
                    haveBias = true
                }
            }
            val bias = if (isPrecise) 0L else looseBiasFrames
            tsFrame = frame - bias; tsBiasUsed = bias; tsNanos = nanos; tsEpoch = ep; precise = isPrecise; looseLate = 0
            return
        }
        val f = frame - tsBiasUsed
        val predicted = tsNanos + (f - tsFrame) * 1_000_000_000L / rate
        val d = nanos - predicted
        if (d < -1_000_000L) { tsFrame = f; tsNanos = nanos; looseLate = 0 }
        else if (d > 50_000_000L) { if (++looseLate >= 3) { tsFrame = f; tsNanos = nanos; looseLate = 0 } }
        else looseLate = 0
    }

    /**
     * مکث/توقف: مُهر زمانی قبلی دیگر معتبر نیست (تا مُهر تازه، نگاشت زمان نامعلوم است).
     * ۲.۲۵.۳: جای پخش در لحظه‌ی توقف نگه داشته می‌شود؛ مرجعِ بعد از آن (پخش‌نشده) تا ادامه‌ی پخش صفر خوانده می‌شود.
     */
    fun setPlaying(on: Boolean, nowNanos: Long = System.nanoTime()) {
        if (on) { stopAt = Long.MAX_VALUE; playing = true; return }
        val at = refIndexAt(nowNanos)
        synchronized(this) { stopAt = if (at in 0..written) at else written }
        playing = false
        tsEpoch = -1
    }

    /** پخش‌کننده‌ی داخلی همین حالا صدا به بلندگو می‌فرستد و مرجع تازه است */
    fun live(): Boolean {
        if (!playing) return false
        val now = System.nanoTime()
        if (now - lastWrite < 1_500_000_000L) return true
        // ۲.۲۵.۳: Live تکه‌ها را تندتر از پخش می‌فرستد؛ تا وقتی نوشته‌شده‌ها هنوز پخش می‌شوند مرجع زنده است
        val at = refIndexAt(now)
        return at in 0 until written
    }

    override fun refIndexAt(nanos: Long): Long {
        val ep: Int; val base: Long; val rate: Int
        synchronized(this) { ep = epoch; base = epochBase; rate = epochRate }
        if (tsEpoch != ep || tsNanos == 0L) return -1
        val outFrame = tsFrame + (nanos - tsNanos) * rate / 1_000_000_000L
        if (outFrame < 0) return -1
        return base + outFrame * Resampler16k.OUT / rate
    }

    /**
     * ۲.۲۷.۱: سطح مرجع «همین حالا» برای آستانه‌ی barge-in: بیشینه‌ی RMS قاب‌های ۲۰ میلی‌ثانیه‌ای در [backMs] اخیرِ پخش
     * (+ ۴۰ میلی‌ثانیه جلوتر)، به مقیاس PCM شانزده‌بیتی. ‎-1 یعنی پخشی نیست یا نگاشت زمان هنوز نامعلوم است.
     * لاگ ۲.۲۷.۰: وسط آهنگِ پخش‌کننده‌ی خود ولورا، barge-vad «ref=-1» می‌دید (OutputLevel فقط صدای TTS را می‌شناسد)، آستانه ۴۸۹ می‌ماند
     * و خودِ آهنگ (rms ۹۰۰۰ تا ۱۴۰۰۰) ۲۰۰ میلی‌ثانیه بعد از شروع هر جمله «حرف کاربر» حساب می‌شد (voice stopped at 2–9%).
     */
    fun levelNow(nanos: Long = System.nanoTime(), backMs: Int = 200): Double {
        if (!live()) return -1.0
        val idx = refIndexAt(nanos)
        if (idx < 0) return -1.0
        val frame = Resampler16k.OUT / 50
        val n = (backMs + 40) * Resampler16k.OUT / 1000
        val buf = DoubleArray(n)
        read(idx - backMs * Resampler16k.OUT / 1000, buf, n)
        var best = 0.0
        var i = 0
        while (i + frame <= n) {
            var sum = 0.0
            for (k in i until i + frame) sum += buf[k] * buf[k]
            best = maxOf(best, kotlin.math.sqrt(sum / frame))
            i += frame
        }
        return best
    }

    @Synchronized override fun read(index: Long, dst: DoubleArray, n: Int) {
        val oldest = written - SIZE
        val stop = stopAt; val df = deadFrom; val dt = deadTo
        for (i in 0 until n) {
            val k = index + i
            val dead = k >= stop || (k >= df && k < dt)
            dst[i] = if (!dead && k >= 0 && k >= oldest && k < written) ring[(k and (SIZE - 1).toLong()).toInt()] * gains.at(k) else 0.0
        }
    }

    /**
     * ۲.۳۲.۱۰ §12: بهره‌ی «آرام هنگام حرف کاربر» روی خواندن مرجع، از اندیسی که بلندگو با آن بهره پخش می‌کند (نه هنگام رمزگشایی
     * که ~۲۰۰ ms جلوتر از بلندگوست). setVolume پخش‌کننده همین حالا روی ترکیب اعمال می‌شود و بعد از تأخیر خروجی به بلندگو می‌رسد.
     */
    val gains = GainTimeline()
    fun gainChange(gain: Double, nowNanos: Long = System.nanoTime(), latencyMs: Int = GainTimeline.OUT_LATENCY_MS) {
        val at = refIndexAt(nowNanos)
        val idx = if (at >= 0) at + latencyMs * Resampler16k.OUT / 1000 else written
        synchronized(this) { gains.set(idx, gain) }
    }
}

/** ۲.۲۷.۱: مرجع barge-in = بلندترِ صدای TTS و آهنگ پخش‌کننده‌ی خود ولورا (هر دو از یک بلندگو)؛ ‎-1 اگر هیچ‌کدام معلوم نیست */
object BargeRef {
    fun combine(tts: Double, music: Double): Double = if (tts < 0 && music < 0) -1.0 else maxOf(tts, music)
}

/** ۲.۳۲.۱۰ §12: بهره‌ی مرجع بر حسب اندیس نمونه (چند تغییر آخر، هر کدام با شیب کوتاه) — منطق خالص، با تست */
class GainTimeline(private val rampSamples: Int = RAMP) {
    private val idx = LongArray(8); private val from = DoubleArray(8); private val to = DoubleArray(8); private var n = 0
    var current = 1.0; private set
    fun set(at: Long, g: Double) {
        if (g == current) return
        val start = gainAtEnd()
        if (n == idx.size) { System.arraycopy(idx, 1, idx, 0, n - 1); System.arraycopy(from, 1, from, 0, n - 1); System.arraycopy(to, 1, to, 0, n - 1); n-- }
        idx[n] = at; from[n] = start; to[n] = g; n++
        current = g
    }
    private fun gainAtEnd() = if (n == 0) 1.0 else to[n - 1]
    fun at(k: Long): Double {
        var g = if (n == 0) 1.0 else from[0]
        for (e in 0 until n) {
            if (k < idx[e]) break
            val d = k - idx[e]
            g = if (d >= rampSamples) to[e] else from[e] + (to[e] - from[e]) * d / rampSamples
        }
        return g
    }
    companion object {
        /** شیب ۳۰ ms */
        const val RAMP = 480
        /** تأخیر ترکیب‌کننده تا بلندگو (تخمین؛ فیلتر AEC خطای کوچک را جذب می‌کند و یادگیری در این فاصله متوقف است) */
        const val OUT_LATENCY_MS = 60
    }
}

/** مرجع پخش‌کننده‌ی داخلی ولورا (آهنگ) */
object EchoReference : PlaybackEchoRef()

/**
 * ۲.۲۴: مرجع صدای خود ولورا (TTS، PCM ۲۴ کیلوهرتز که به AudioTrack می‌رود) برای گفت‌وگوی هم‌زمان: میکروفون وسط حرف ولورا باز
 * است و پژواک صدای خودش با همان NLMS (AecStream) کم می‌شود تا فقط حرف کاربر صدای ولورا را قطع کند.
 */
object TtsEchoReference : PlaybackEchoRef()

/**
 * نوشتن PCM یک پخش TTS در [TtsEchoReference]: هر AudioTrack تازه یک دوره، تبدیل به ۱۶ کیلوهرتز و نگاشت زمان با مُهر AudioTrack.
 * از رشته‌ی پخش صدا زده می‌شود.
 */
class TtsRefFeeder(private val rate: Int = 24000, private val ref: PlaybackEchoRef = TtsEchoReference) {
    private var epoch = -1
    private var rs: Resampler16k? = null
    private var inBuf = DoubleArray(4096)
    private var outBuf = DoubleArray(4096)
    private val ts = AudioTimestamp()
    private var lastTs = 0L
    @Volatile var track: android.media.AudioTrack? = null
        private set

    fun begin(t: android.media.AudioTrack) {
        track = t
        epoch = ref.newEpoch(rate)
        rs = Resampler16k(rate)
        lastTs = 0L
    }

    /** PCM شانزده‌بیتی little-endian که همین الان به AudioTrack داده می‌شود */
    fun push(pcm: ByteArray, off: Int = 0, len: Int = pcm.size - off) {
        val r = rs ?: return
        val n = len / 2
        if (n <= 0) return
        if (inBuf.size < n) inBuf = DoubleArray(n)
        if (outBuf.size < n) outBuf = DoubleArray(n)
        for (i in 0 until n) inBuf[i] = ((pcm[off + 2 * i + 1].toInt() shl 8) or (pcm[off + 2 * i].toInt() and 0xff)).toShort().toDouble()
        val got = r.process(inBuf, n, outBuf)
        ref.append(epoch, outBuf, got, 1.0)
        ref.setPlaying(true)
        tick()
    }

    /** مُهر زمانی پخش (حداکثر هر ۱۰۰ میلی‌ثانیه) */
    fun tick() {
        val t = track ?: return
        val now = System.nanoTime()
        if (now - lastTs < 100_000_000L) return
        lastTs = now
        val ok = try { t.getTimestamp(ts) } catch (_: Throwable) { false }
        if (ok && ts.nanoTime > 0) ref.timestamp(epoch, ts.framePosition, ts.nanoTime, true)
        else ref.timestamp(epoch, try { t.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: Throwable) { 0L }, now, false)
    }

    fun end() { ref.setPlaying(false); track = null; rs = null }
}

/** زمان ضبط هر نمونه‌ی میکروفون (System.nanoTime) با AudioRecord.getTimestamp؛ اگر نبود، زمان برگشت read. */
class MicClock(private val rec: AudioRecord) {
    private var frames = 0L
    private val ts = AudioTimestamp()
    private var lastPoll = 0L
    private var anchorFrame = 0L
    private var anchorNanos = 0L
    var precise = false
        private set

    /** بعد از هر read با [n] نمونه: زمان ضبط نمونه‌ی اول همین read */
    fun afterRead(n: Int): Long {
        val now = System.nanoTime()
        val first = frames
        frames += n
        if (now - lastPoll > 500_000_000L) {
            lastPoll = now
            val ok = try { rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS } catch (_: Throwable) { false }
            if (ok && ts.nanoTime > 0) { anchorFrame = ts.framePosition; anchorNanos = ts.nanoTime; precise = true }
        }
        if (precise) return anchorNanos + (first - anchorFrame) * 62_500L
        // بدون مُهر زمانی: زمان برگشت read دیرتر از ضبط واقعی و لرزان است؛ زودترین نگاشت پیوسته نگه داشته می‌شود
        val measured = now - n * 62_500L
        if (looseAnchor == 0L) { looseAnchor = measured; looseFrame = first; return measured }
        val predicted = looseAnchor + (first - looseFrame) * 62_500L
        val d = measured - predicted
        if (d < -1_000_000L || d > 80_000_000L) { looseAnchor = measured; looseFrame = first; return measured }
        return predicted
    }
    private var looseAnchor = 0L
    private var looseFrame = 0L
}

/**
 * AEC روی یک ضبط میکروفون (بیدارباش، نوبت گفت‌وگو یا barge-in) وقتی پخش‌کننده‌ی داخلی ولورا از بلندگو پخش می‌کند.
 * هزینه فقط وقتی پخش داخلی هست؛ وضعیت برای صفحه‌ی «عیب‌یابی صدا» منتشر می‌شود.
 */
/** ۲.۳۲.۱۱ §24: یک خط لاگ آرام/کامل یک بار (چند ضبط هم‌زمان یک خط را دو بار می‌نوشتند) */
object DuckLog {
    private var last = ""; private var lastAt = 0L
    private val at = HashMap<String, Long>()
    @Synchronized fun once(line: String, windowMs: Long = 300): Boolean {
        val now = System.currentTimeMillis()
        if (line == last && now - lastAt < windowMs) return false
        last = line; lastAt = now; return true
    }
    @Synchronized fun every(key: String, ms: Long): Boolean {
        val now = System.currentTimeMillis()
        if (now - (at[key] ?: 0L) < ms) return false
        at[key] = now; return true
    }
}

class OwnAecTap(rec: AudioRecord, private val tag: String, private val ref: PlaybackEchoRef = EchoReference, variant: String = "") {
    private val clock = MicClock(rec)
    /** ۲.۲۵.۲: فیلتر، تأخیر و جفت‌شدگی بین ضبط‌ها می‌ماند (هر مرجع و بلندی جدا؛ [AecMemory]) */
    private val memKey = AecKeys.key("$tag:${if (ref === TtsEchoReference) "tts" else "music"}$variant")
    private val stream = AecStream(ref, memKey = memKey, features = tag.startsWith("barge"))
    private var lastReport = 0L
    private var lastCorr = 0
    private var lastNear = 0
    var used = false
        private set
    /** ۲.۳۲.۱۰ §12: آرام کردن پیش‌دستانه‌ی آهنگ خود ولورا وقتی صدای کاربر روی آن بالا می‌آید (فقط مرجع آهنگ، نه TTS) */
    /** 2.32.39 §126: only a conversation turn capture may duck the own player before a word is recognized (never the wake listener) */
    private val listen: OwnPlaybackListen.Controller? = if (ref === EchoReference && OwnMusicDuckScope.allowed(tag)) OwnPlaybackListen.Controller() else null
    private var duckLogAt = 0L

    init {
        listen?.let { c ->
            stream.blockTap = { out, r ->
                val g = c.onBlock(out, r, ref.live(), stream.erleDb)
                if (c.ducked) LocalPlayer.listenKeep()
                if (g != null) {
                    stream.holdAdaptation(12)
                    LocalPlayer.listenDuck(g, tag)
                    // ۲.۳۲.۱۱ §24: فقط تغییر حالت لاگ می‌شود، و یک خط یکسان یک بار (لاگ ۲۳:۴۸:۴۶.۶۶۲ دو خط یکسان)
                    val line = "own music ${if (g < 1.0) "ducked −15dB (near-end voice +${"%.1f".format(c.det.lastExcessDb)}dB over the echo baseline)" else "back to full (${c.lastReason.name.lowercase()})"} ERLE≈${"%.1f".format(stream.erleDb)}dB"
                    if (DuckLog.once("$tag|$line")) AudioDiag.log(tag, line)
                } else if (c.lastReason == OwnPlaybackListen.Reason.FALSE_LATCH && DuckLog.every("$tag|latch", 60_000)) {
                    AudioDiag.log(tag, "own music: no more proactive ducks in this capture (§117: ${c.falseDucks} ducks ran out with no wake)")
                } else if (c.lastReason == OwnPlaybackListen.Reason.AEC_UNTRUSTED && DuckLog.every("$tag|untrusted", 5000)) {
                    AudioDiag.log(tag, "own music not ducked: near-end evidence while AEC is not cancelling (ERLE≈${"%.1f".format(stream.erleDb)}dB < ${OwnPlaybackListen.MIN_ERLE_DB}dB)")
                }
            }
        }
    }

    /** ۲.۳۲.۱۰: پایان این ضبط: آهنگ اگر به‌خاطر همین ضبط آرام شده بود برگردد */
    fun releaseDuck() { if (listen?.ducked == true) LocalPlayer.listenDuck(1.0, tag) }

    /** [buf] در جا پاک می‌شود اگر پخش داخلی هست (یا این ضبط قبلاً با AEC شروع شده تا خروجی پیوسته بماند). */
    fun process(buf: ShortArray, n: Int) {
        val t = clock.afterRead(n)
        if (!used && !(ref.live() && enabled())) return
        if (!used) { used = true; AudioDiag.log(tag, "own AEC on (timestamps: track=${ref.precise}, mic=${clock.precise}${if (stream.warm) ", warm start: filter + delay ${"%.1f".format(stream.delayMs)}ms from the last capture" else if (stream.correction != 0) ", delay ${"%.1f".format(stream.delayMs)}ms from the last capture" else ""})") }
        stream.process(buf, n, t)
        val now = System.currentTimeMillis()
        if (ref === EchoReference) AudioDiag.aecOn = ref.live()
        if (now - lastReport > 1000) {
            lastReport = now
            AudioDiag.aecDelayMs = stream.delayMs
            AudioDiag.erleDb = stream.erleDb
            if (stream.correction != lastCorr) {
                AudioDiag.log(tag, "AEC delay locked at ${"%.1f".format(stream.delayMs)} ms (GCC locks=${stream.delayLocks}, track timestamps=${ref.precise}; filter shifted, not reset)")
                lastCorr = stream.correction
            }
        }
    }

    private fun enabled(): Boolean = try { DastyarApp.app.prefs.ownAec } catch (_: Throwable) { true }

    /** ERLE هموارشده‌ی همین ضبط (dB) */
    val erleDb: Double get() = stream.erleDb

    /** ۲.۳۲.۴: حذف پژواک آماده است (تأخیر قفل شده، فیلتر گرم از ضبط قبل، یا ERLE دست‌کم ۳ دسی‌بل) */
    val converged: Boolean get() = used && (stream.warm || stream.correction != 0 || stream.erleDb >= AecWarmup.CONVERGED_ERLE_DB)

    /** ۲.۳۲.۵: آماده برای «شروع حرف» روی آهنگ خود ولورا: تأخیر قفل‌شده و (فیلتر گرم یا ERLE ≥ ۶ dB) — ۳ dB در لاگ ۲.۳۲.۴ کافی نبود */
    val onsetReady: Boolean get() = used && OwnEchoPause.aecReady(stream.correction != 0, stream.warm, stream.erleDb)

    /**
     * ۲.۲۵.۲: حکم ویژگی‌های طیفی/زیروبم برای خواندن آخر: true اگر در بلوک‌های همین خواندن صدای کاربر بالای پژواک دیده شد؛
     * null وقتی AEC روشن نیست یا تشخیص‌گر هنوز جفت‌شدگی را یاد نگرفته.
     */
    fun nearEndNow(): Boolean? {
        if (!used || !stream.nearEnd.ready || !tag.startsWith("barge")) return null
        val c = stream.nearBlocks
        val hit = c > lastNear
        lastNear = c
        return hit
    }

    /** ۲.۳۲.۸: تأخیر پژواک در همین ضبط اندازه گرفته شد (برای لاگ؛ پیش از آن تشخیص صدای کاربر با پنجره‌ی پهن) */
    val delayKnown: Boolean get() = used && stream.delayKnown

    /** هم‌صحبتی (Geigel) همین حالا */
    val doubleTalk: Boolean get() = stream.doubleTalk

    /** پایان ضبط: وضعیت برای ضبط بعدی ذخیره شود */
    fun finish() { releaseDuck(); if (used) try { stream.save() } catch (_: Throwable) {} }

    fun summary(): String = if (!used) "off" else "ERLE≈${"%.1f".format(stream.erleDb)}dB delay=${"%.1f".format(stream.delayMs)}ms track=${ref.precise} resyncs=${stream.resyncs} transfers=${stream.aec.transfers}" +
        " dtFrozen=${stream.aec.frozenBlocks}blk warm=${stream.warm}" +
        (if (stream.divergenceResets > 0 || stream.passthroughBlocks > 0) " diverged=${stream.passthroughBlocks}blk resets=${stream.divergenceResets}" else "") +
        (if (stream.warmResets > 0) " warmResets=${stream.warmResets}" else "")
}

/** ۲.۲۵.۲: کلید حافظه‌ی AEC: مرجع + بلندی فعلی (مسیر پژواک با بلندی عوض می‌شود) */
object AecKeys {
    fun key(kind: String): String {
        val vol = try {
            val am = DastyarApp.app.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
        } catch (_: Throwable) { -1 }
        return "$kind:$vol"
    }
}
