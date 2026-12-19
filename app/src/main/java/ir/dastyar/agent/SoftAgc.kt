package ir.dastyar.agent

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * ۲.۲۹.۳: بهره‌ی نرم‌افزاری پیش از ارسال صدا برای رونویسی (منطق خالص، با تست).
 *
 * ریشه‌ی «میکروفون ضعیف می‌شنود»: روی VOICE_RECOGNITION (بی AGC گوشی) صدای ۱–۲ متری اغلب RMS ~۱۰۰–۴۰۰ (≈ −۴۰ dBFS) دارد و
 * همین صوت کم‌دامنه به مدل می‌رسید. این‌جا یک بهره‌ی ثابت برای کل جمله حساب می‌شود (نه قاب‌به‌قاب، تا نویز مکث‌ها «پمپ» نشود):
 *  - فقط قاب‌های صدادار (بلندتر از کف نویز × [VOICED_OVER_FLOOR]) میانگین RMS را می‌سازند؛
 *  - هدف ≈ −۲۰ dBFS ([TARGET_DBFS])، سقف بهره +۱۸ dB (×۸ [MAX_GAIN_DB])، هرگز کم کردن (بهره ≥ ۱)؛
 *  - محدودکننده‌ی نرم بالای −۱ dBFS ([LIMIT_DBFS]) تا قله‌ها بریده (clip) نشوند.
 * VAD روی سیگنال پیش از بهره می‌ماند (آستانه‌ی نسبی به کف نویز: [VadGate.relative]).
 */
object SoftAgc {
    const val TARGET_DBFS = -20.0
    const val MAX_GAIN_DB = 18.0
    const val LIMIT_DBFS = -1.0
    const val FRAME = 320            // ۲۰ میلی‌ثانیه در ۱۶ کیلوهرتز
    const val VOICED_OVER_FLOOR = 2.0
    /** زیر این RMS (≈ −۶۰ dBFS) قاب صدادار حساب نمی‌شود حتی اگر کف صفر باشد */
    const val MIN_VOICED_RMS = 33.0

    fun dbfs(rms: Double): Double = if (rms <= 0) -120.0 else 20 * log10(rms / 32768.0)
    fun fromDb(db: Double): Double = Math.pow(10.0, db / 20.0)

    /** RMS هر قاب ۲۰ میلی‌ثانیه‌ای */
    fun frameRms(s: ShortArray): DoubleArray {
        val n = s.size / FRAME
        return DoubleArray(n) { f ->
            var sum = 0.0
            for (i in f * FRAME until (f + 1) * FRAME) sum += s[i].toDouble() * s[i]
            sqrt(sum / FRAME)
        }
    }

    /** میانگین RMS قاب‌های صدادار (۰ = صدایی نیست) */
    fun voicedRms(s: ShortArray): Double {
        val r = frameRms(s)
        if (r.isEmpty()) return 0.0
        val sorted = r.sorted()
        val floor = sorted[sorted.size / 10]
        val p90 = sorted[(sorted.size * 9) / 10]
        // کف × ۲، ولی هرگز بالاتر از نصف قاب‌های بلند (کل کلیپ صحبت پیوسته است ← کف ≈ صحبت)
        val thr = maxOf(minOf(floor * VOICED_OVER_FLOOR, p90 / 2), MIN_VOICED_RMS)
        var sum = 0.0; var n = 0
        for (v in r) if (v > thr) { sum += v * v; n++ }
        return if (n == 0) 0.0 else sqrt(sum / n)
    }

    /** بهره‌ی خطی (۱ … ×۸) برای رساندن صدای صدادار به هدف */
    fun gainFor(voicedRms: Double): Double {
        if (voicedRms <= 0) return 1.0
        val want = fromDb(TARGET_DBFS) * 32768.0 / voicedRms
        return want.coerceIn(1.0, fromDb(MAX_GAIN_DB))
    }

    /** محدودکننده‌ی نرم: زیر آستانه خطی، بالای آن با tanh به سمت ۰ dBFS (هرگز بیشتر از ۳۲۷۶۷) */
    fun limit(x: Double): Double {
        val t = fromDb(LIMIT_DBFS) * 32767.0
        val a = abs(x)
        if (a <= t) return x
        val head = 32767.0 - t
        val y = t + head * tanh((a - t) / head)
        return if (x < 0) -y else y
    }

    class Result(val pcm: ShortArray, val gainDb: Double, val inDbfs: Double, val outDbfs: Double)

    fun process(s: ShortArray): Result {
        val v = voicedRms(s)
        val g = gainFor(v)
        if (g <= 1.0001) return Result(s, 0.0, dbfs(v), dbfs(v))
        val out = ShortArray(s.size) { i -> limit(s[i] * g).toInt().coerceIn(-32768, 32767).toShort() }
        return Result(out, 20 * log10(g), dbfs(v), dbfs(voicedRms(out)))
    }

    /** PCM16 little-endian ← → ShortArray */
    fun toShorts(b: ByteArray): ShortArray = ShortArray(b.size / 2) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() }
    fun toBytes(s: ShortArray): ByteArray = ByteArray(s.size * 2).also { o -> for (i in s.indices) { o[2 * i] = (s[i].toInt() and 0xff).toByte(); o[2 * i + 1] = (s[i].toInt() shr 8).toByte() } }

    fun processBytes(pcm: ByteArray): Pair<ByteArray, Result> {
        val r = process(toShorts(pcm))
        return (if (r.gainDb == 0.0) pcm else toBytes(r.pcm)) to r
    }
}
