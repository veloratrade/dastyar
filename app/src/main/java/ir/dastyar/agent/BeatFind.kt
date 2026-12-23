package ir.dastyar.agent

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 2.32.41 §137 — music beats from any audio (docs/specs/policy-rules.md §137, test BeatFindTest).
 *
 * The «ear» for «cut on the beat»: the agent cannot hear the music, so find_beats decodes the file ([BeatDecode], MediaCodec — audio or the
 * audio track of a video) and this pure code returns the beat times. Spectral-flux onset envelope (512-point FFT, hop 256 at ≈ 11 kHz,
 * ≈ 23 ms), tempo by autocorrelation of the envelope with a log-normal prior around 120 BPM (60–200), beats by dynamic programming
 * (Ellis 2007: onset strength + a penalty for intervals away from the tempo). Strong beats = the loudest third, for «cut on the strong beats».
 * Honest: a confidence number (autocorrelation peak / mean) comes with the result; ambient music with no pulse gives few or wrong beats.
 */
object BeatFind {
    data class Result(val bpm: Double, val beats: List<Double>, val strong: List<Double>, val confidence: Double, val seconds: Double)

    const val FFT = 512
    const val HOP = 256
    const val MIN_BPM = 60.0
    const val MAX_BPM = 200.0
    const val PRIOR_BPM = 120.0
    const val TIGHTNESS = 100.0

    @Volatile private var tw: Triple<Int, DoubleArray, DoubleArray>? = null
    private fun twiddles(n: Int): Pair<DoubleArray, DoubleArray> {
        tw?.let { if (it.first == n) return it.second to it.third }
        val c = DoubleArray(n / 2) { cos(-2 * PI * it / n) }; val s = DoubleArray(n / 2) { sin(-2 * PI * it / n) }
        tw = Triple(n, c, s)
        return c to s
    }

    /** In-place radix-2 FFT magnitudes of [x] (length power of two) — small and dependency-free. */
    fun magnitudes(x: DoubleArray): DoubleArray {
        val n = x.size
        val re = x.copyOf(); val im = DoubleArray(n)
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        val (tc, ts) = twiddles(n)
        var len = 2
        while (len <= n) {
            val stride = n / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val wr = tc[k * stride]; val wi = ts[k * stride]
                val ur = re[i + k]; val ui = im[i + k]
                val vr = re[i + k + len / 2] * wr - im[i + k + len / 2] * wi
                val vi = re[i + k + len / 2] * wi + im[i + k + len / 2] * wr
                re[i + k] = ur + vr; im[i + k] = ui + vi
                re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
            }
            len = len shl 1
        }
        return DoubleArray(n / 2) { sqrt(re[it] * re[it] + im[it] * im[it]) }
    }

    /** Upper edge of the «kick/bass» band (Hz): beats live there; hats and claps on the off-beats live higher. */
    const val LOW_HZ = 250.0
    const val LOW_WEIGHT = 0.6

    /**
     * Onset strength per hop: positive log-spectral flux of the low band (≤ [LOW_HZ]) and of the full band, each detrended and normalized,
     * mixed [LOW_WEIGHT] : 1 − [LOW_WEIGHT]. Full-band flux alone locks onto off-beat hi-hats (they light up many more bins than a kick).
     */
    fun onsetEnvelope(samples: FloatArray, rate: Int = 11025): DoubleArray {
        if (samples.size < FFT * 2) return DoubleArray(0)
        val win = DoubleArray(FFT) { 0.5 - 0.5 * cos(2 * PI * it / FFT) }
        val frames = (samples.size - FFT) / HOP + 1
        val lowBins = (LOW_HZ / (rate.toDouble() / FFT)).toInt().coerceIn(2, FFT / 2)
        var prev: DoubleArray? = null
        val full = DoubleArray(frames); val low = DoubleArray(frames)
        val buf = DoubleArray(FFT)
        for (f in 0 until frames) {
            val o = f * HOP
            for (i in 0 until FFT) buf[i] = samples[o + i] * win[i]
            val mag = magnitudes(buf); for (k in mag.indices) mag[k] = ln(1 + 100 * mag[k])
            val p = prev
            if (p != null) {
                var s = 0.0; var sl = 0.0
                for (k in 1 until mag.size) { val d = mag[k] - p[k]; if (d > 0) { s += d; if (k <= lowBins) sl += d } }
                full[f] = s; low[f] = sl
            }
            prev = mag
        }
        val a = detrend(low); val b = detrend(full)
        return DoubleArray(frames) { LOW_WEIGHT * a[it] + (1 - LOW_WEIGHT) * b[it] }.let { e -> val m = e.maxOrNull() ?: 0.0; if (m > 0) DoubleArray(e.size) { e[it] / m } else e }
    }

    /** Remove the slow trend (moving mean of ≈ 0.5 s) so loudness changes are not beats; normalized to max 1. */
    private fun detrend(env: DoubleArray): DoubleArray {
        val w = 11
        val out = DoubleArray(env.size)
        for (i in env.indices) {
            var s = 0.0; var c = 0
            for (k in max(0, i - w)..minOf(env.size - 1, i + w)) { s += env[k]; c++ }
            out[i] = (env[i] - s / c).coerceAtLeast(0.0)
        }
        val m = out.maxOrNull() ?: 0.0
        if (m > 0) for (i in out.indices) out[i] /= m
        return out
    }

    /** Best beat period in hops (and confidence) from the envelope's autocorrelation with a tempo prior. */
    fun tempo(env: DoubleArray, hopS: Double): Pair<Double, Double>? {
        if (env.size < 32) return null
        val minLag = max(1, (60.0 / MAX_BPM / hopS).roundToInt())
        val maxLag = minOf(env.size / 2, (60.0 / MIN_BPM / hopS).roundToInt())
        if (maxLag <= minLag) return null
        val ac = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) { var s = 0.0; for (i in lag until env.size) s += env[i] * env[i - lag]; ac[lag] = s / (env.size - lag) }
        var best = -1; var bestScore = 0.0
        for (lag in minLag..maxLag) {
            val bpm = 60.0 / (lag * hopS)
            val prior = exp(-0.5 * (ln(bpm / PRIOR_BPM) / ln(2.0) / 0.9).let { it * it })
            val sc = ac[lag] * prior
            if (sc > bestScore) { bestScore = sc; best = lag }
        }
        if (best < 0) return null
        // parabolic refinement for a fractional period
        val l = best.toDouble().let { b ->
            if (best - 1 >= minLag && best + 1 <= maxLag) {
                val a = ac[best - 1]; val c = ac[best + 1]; val bb = ac[best]
                val den = a - 2 * bb + c
                if (abs(den) > 1e-12) b + 0.5 * (a - c) / den else b
            } else b
        }
        val mean = (minLag..maxLag).map { ac[it] }.average().coerceAtLeast(1e-12)
        return l to ac[best] / mean
    }

    /** Dynamic-programming beat tracker on [env] with period [period] hops → beat frame indices. */
    fun track(env: DoubleArray, period: Double): List<Int> {
        val n = env.size
        if (n == 0 || period < 1) return emptyList()
        val score = DoubleArray(n); val back = IntArray(n) { -1 }
        for (t in 0 until n) {
            var bestPrev = -1; var bestVal = 0.0
            val lo = max(0, (t - 2 * period).roundToInt()); val hi = t - (period / 2).roundToInt()
            for (p in lo..hi) {
                if (p < 0 || p >= t) continue
                val r = ln((t - p) / period)
                val v = score[p] - TIGHTNESS * r * r
                if (bestPrev < 0 || v > bestVal) { bestVal = v; bestPrev = p }
            }
            score[t] = env[t] + if (bestPrev >= 0) bestVal.coerceAtLeast(0.0) else 0.0
            back[t] = if (bestPrev >= 0 && bestVal > 0) bestPrev else -1
        }
        var t = (max(0, n - period.roundToInt())  until n).maxByOrNull { score[it] } ?: return emptyList()
        val beats = ArrayList<Int>()
        while (t >= 0) { beats.add(t); t = back[t] }
        return beats.reversed()
    }

    /** Beats of mono [samples] at [rate] Hz. */
    fun find(samples: FloatArray, rate: Int): Result? {
        val hopS = HOP.toDouble() / rate
        val env = onsetEnvelope(samples, rate)
        val (period, conf) = tempo(env, hopS) ?: return null
        val frames = track(env, period)
        // the onset sits half a window after the hop start
        val offset = FFT / 2.0 / rate
        val beats = frames.map { it * hopS + offset }.filter { it >= 0 }
        val strengths = frames.map { env[it] }
        val cut = strengths.sortedDescending().getOrNull((strengths.size / 3).coerceAtLeast(0)) ?: 0.0
        val strong = frames.indices.filter { strengths[it] >= cut && strengths[it] > 0 }.map { beats[it] }
        return Result(60.0 / (period * hopS), beats, strong, conf, samples.size.toDouble() / rate)
    }

    /** Text for the model: tempo, beat times (s, 2 decimals) within [fromS, toS], at most [max]. */
    fun text(r: Result, fromS: Double, toS: Double, max: Int): String {
        val beats = r.beats.filter { it in fromS..toS }.take(max)
        val strong = r.strong.filter { it in fromS..toS }.take(max)
        fun f(v: Double) = String.format(java.util.Locale.US, "%.2f", v)
        return "تمپو ≈ ${r.bpm.roundToInt()} BPM (اطمینان ${f(r.confidence)}؛ زیر ۱٫۵ یعنی ضرب روشنی نیست)، طول ${f(r.seconds)} ث. " +
            "ضرب‌ها (ثانیه): ${beats.joinToString(", ") { f(it) }}. ضرب‌های قوی: ${strong.joinToString(", ") { f(it) }}."
    }
}
