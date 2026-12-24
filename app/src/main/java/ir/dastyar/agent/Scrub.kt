package ir.dastyar.agent

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 2.32.41 §135 — precise slider / timeline scrubbing to a target value or time (docs/specs/policy-rules.md §135, test ScrubTest).
 *
 * One closed loop for every app: read the current value → move → read again → correct, until within tolerance or [MAX_TRIES]. Never
 * «done» from the gesture alone: the result is VERIFIED only when the value read back is within tolerance; otherwise the honest reading.
 *  - A slider whose node exposes RangeInfo is set exactly with ACTION_SET_PROGRESS (no gesture) and read back.
 *  - A slider without RangeInfo but with its value as text: a slow drag on the track to the target fraction (pad at both ends), then the
 *    loop. The direction (LTR/RTL) is not guessed: a move the wrong way flips it once.
 *  - A timeline (a strip that scrolls under a fixed playhead, as in video editors): the playhead time is read from the screen
 *    («00:03 / 00:14», «0:07.5»); one small calibration drag measures seconds per pixel and its sign; then drags of
 *    (target − current) / secondsPerPixel with a hold at the end (no fling). The calibration is remembered per app + version (§136) and
 *    re-checked by the loop every time (zoom changes it).
 */
object TimeText {
    private fun digits(s: String): String = buildString {
        for (ch in s) append(when (ch) { in '۰'..'۹' -> '0' + (ch - '۰'); in '٠'..'٩' -> '0' + (ch - '٠'); '٫', '،' -> '.'; else -> ch })
    }

    /** «7», «7.5», «0:07», «00:07.25», «1:02:03», «۰۰:۰۷» → seconds; null if it is not a time/number. «00:07:15» with a last part ≥ 60 is not taken. */
    fun parse(raw: String): Double? {
        val s = digits(raw.trim()).removeSuffix("s").removeSuffix("ث").trim()
        if (s.isEmpty()) return null
        // a negative plain number (exposure −2, balance −30); clocks are never negative
        if (s.startsWith('-') && !s.contains(':')) return parse(s.substring(1))?.let { -it }
        val parts = s.split(':')
        if (parts.size > 3 || parts.any { it.isEmpty() }) return null
        val nums = parts.map { p -> if (p.all { it.isDigit() || it == '.' } && p.count { it == '.' } <= 1 && p != ".") p.toDoubleOrNull() else null }
        if (nums.any { it == null }) return null
        val n = nums.map { it!! }
        if (n.size > 1 && n.drop(1).any { it >= 60.0 }) return null
        return n.fold(0.0) { acc, v -> acc * 60 + v }
    }

    /** True for a label that is just a clock time token («00:03», «0:07.5»), not a plain number. */
    fun isClock(raw: String): Boolean = digits(raw.trim()).contains(':') && parse(raw) != null

    /**
     * The playhead time from on-screen labels: «a / b» (current / total, the video-editor convention) wins; else the first label that is
     * only a clock token. Returns (current, total or null).
     */
    fun read(labels: List<String>): Pair<Double, Double?>? {
        for (l in labels) {
            val d = digits(l)
            val slash = d.indexOf('/')
            if (slash > 0) {
                val a = parse(d.substring(0, slash)); val b = parse(d.substring(slash + 1))
                if (a != null && b != null && isClock(d.substring(0, slash)) && b >= a) return a to b
            }
        }
        for (l in labels) if (isClock(l)) return parse(l)!! to null
        return null
    }
}

object SliderMath {
    /** The model's target: «35%» / «۳۵٪» = percent of the range; «0.35» with [fractionIfUnit] = fraction; otherwise a value or a time. */
    sealed class Target {
        data class Fraction(val f: Double) : Target()
        data class Value(val v: Double) : Target()
    }

    fun parseTarget(raw: String): Target? {
        val t = raw.trim()
        if (t.endsWith("%") || t.endsWith("٪")) {
            val v = TimeText.parse(t.dropLast(1)) ?: return null
            return Target.Fraction((v / 100.0).coerceIn(0.0, 1.0))
        }
        return TimeText.parse(t)?.let { Target.Value(it) }
    }

    /** Fraction of the range a target means ([min]..[max] known). */
    fun fraction(t: Target, min: Double, max: Double): Double = when (t) {
        is Target.Fraction -> t.f
        is Target.Value -> if (max > min) ((t.v - min) / (max - min)).coerceIn(0.0, 1.0) else 0.0
    }

    /** Value a target means on [min]..[max]. */
    fun value(t: Target, min: Double, max: Double): Double = when (t) {
        is Target.Fraction -> min + (max - min) * t.f
        is Target.Value -> t.v.coerceIn(minOf(min, max), maxOf(min, max))
    }

    /** Thumb x for a fraction on a track [left, right] with [pad] px of thumb room at each end; [rtl] mirrors it. */
    fun xFor(f: Double, left: Float, right: Float, pad: Float, rtl: Boolean = false): Float {
        val a = left + pad; val b = right - pad
        val ff = f.coerceIn(0.0, 1.0).let { if (rtl) 1 - it else it }
        return if (b <= a) (left + right) / 2 else (a + (b - a) * ff).toFloat()
    }

    /** Thumb padding: half the track height, at least 8 px, at most 10 % of the width. */
    fun pad(width: Float, height: Float): Float = (height / 2).coerceIn(8f, (width * 0.10f).coerceAtLeast(8f))

    /** Tolerance: 1 % of the range, but never finer than one step of an integer range. */
    fun tolerance(min: Double, max: Double, integer: Boolean): Double = maxOf(abs(max - min) * 0.01, if (integer) 0.5 else 0.0)

    /** After a move from [before] toward [target] the value went to [after]: did it go the wrong way? (then the track is mirrored) */
    fun wrongWay(before: Double, after: Double, target: Double): Boolean =
        abs(after - before) > 1e-9 && (target - before) * (after - before) < 0
}

object TimelineMath {
    const val MAX_TRIES = 5
    /** Timeline: one calibration + corrections; each drag ≈ 1–1.5 s (slow move, holds, settle, read). */
    const val MAX_DRAGS = 8
    /** One video frame at 30 fps: finer than an editor's split can land anyway. */
    const val TIME_TOLERANCE_S = 1.0 / 30
    /** Seconds the editor's clock shows per digit: a «00:07» clock (no fraction) can only be trusted to ±0.5 s. */
    fun tolerance(clockHasFraction: Boolean): Double = if (clockHasFraction) maxOf(TIME_TOLERANCE_S, 0.05) else 0.5

    /** Seconds per pixel (signed: the change of time for a finger move of +1 px to the right) from one calibration drag. */
    fun secondsPerPx(dxPx: Float, t0: Double, t1: Double): Double? =
        if (abs(dxPx) < 1f || abs(t1 - t0) < 1e-6) null else (t1 - t0) / dxPx

    /**
     * The scrub model: a finger move of f px moves the strip by f − sign(f)·b px (b = the touch slop the view eats before it starts to
     * scroll, standard ScrollView/HorizontalScrollView behaviour; 0 for many custom timelines), and the clock by spp per strip px.
     * [obs] = every (finger px, Δt) of this run; fitted by least squares on [f, −sign(f)] when two moves of different size exist.
     */
    data class Model(val spp: Double, val bias: Float = 0f, val obs: List<Pair<Float, Double>> = emptyList())

    const val MAX_BIAS_PX = 80f

    /** Finger px that should move the clock by [dt] seconds. 0 when the model says nothing (spp 0). */
    fun fingerFor(m: Model, dt: Double): Float {
        if (m.spp == 0.0) return 0f
        val c = (dt / m.spp).toFloat()
        if (abs(c) < 0.5f) return 0f
        return c + kotlin.math.sign(c) * m.bias
    }

    /** Add one move (finger [f] px, clock [t0] → [t1]) and refit spp and the slop. */
    fun observe(m: Model, f: Float, t0: Double, t1: Double): Model {
        val dt = t1 - t0
        if (abs(f) < 1f) return m
        if (abs(dt) < 1e-6) {
            // nothing moved: the whole move was eaten (slop) — the slop is at least this move
            return m.copy(bias = maxOf(m.bias, abs(f) + 4f).coerceAtMost(MAX_BIAS_PX))
        }
        val obs = m.obs + (f to dt)
        // least squares dt = a·f + c·(−sign f), a = spp, c = spp·b
        var sff = 0.0; var sfg = 0.0; var sgg = 0.0; var sfy = 0.0; var sgy = 0.0
        for ((x, y) in obs) { val g = -kotlin.math.sign(x).toDouble(); sff += x * x; sfg += x * g; sgg += g * g; sfy += x * y; sgy += g * y }
        val det = sff * sgg - sfg * sfg
        if (obs.size >= 2 && abs(det) > 1e-6 * sff * sgg && obs.map { abs(it.first) }.let { (it.maxOrNull() ?: 0f) - (it.minOrNull() ?: 0f) } >= 8f) {
            val a = (sfy * sgg - sgy * sfg) / det
            val c = (sff * sgy - sfg * sfy) / det
            if (a != 0.0) {
                val b = (c / a).toFloat().coerceIn(0f, MAX_BIAS_PX)
                return Model(a, b, obs)
            }
        }
        // one usable move (or a degenerate fit): spp from this move with the current slop estimate
        val content = f - kotlin.math.sign(f) * m.bias
        val spp = if (abs(content) >= 1f) dt / content else dt / f
        return Model(spp, m.bias, obs)
    }

    /** 2.32.43: the clock is read until two consecutive reads agree (the view and the editor's clock have settled), at most [SETTLE_MAX_MS] */
    const val SETTLE_STEP_MS = 150L
    const val SETTLE_MAX_MS = 1500L
    data class Settle(val done: Boolean, val value: Double?)

    /** [reads] so far (null = no clock on screen): done with the value when the last two agree (±1 ms); else the last non-null read */
    fun settled(reads: List<Double?>): Settle {
        if (reads.size >= 2) {
            val a = reads[reads.size - 2]; val b = reads[reads.size - 1]
            if (a != null && b != null && abs(a - b) < 1e-3) return Settle(true, b)
            if (a == null && b == null) return Settle(true, null)
        }
        return Settle(false, reads.lastOrNull { it != null })
    }

    /** Finger dx (px) that should move the playhead from [cur] to [target] with [spp] seconds per pixel (no slop). */
    fun dxFor(cur: Double, target: Double, spp: Double): Float = if (spp == 0.0) 0f else ((target - cur) / spp).toFloat()

    /** Calibration drag: 1/4 of the strip, toward the target when the sign is known from memory, else to the left (later in LTR editors). */
    fun calibrationDx(stripWidth: Float, knownSpp: Double?, cur: Double, target: Double): Float {
        val mag = (stripWidth / 4).coerceAtLeast(24f)
        if (knownSpp != null && knownSpp != 0.0) return if ((target - cur) / knownSpp >= 0) mag else -mag
        return -mag
    }

    /** Max finger travel on a strip [left, right] (between the two start margins), so a piece never leaves the strip. */
    fun maxDrag(left: Float, right: Float): Float = ((right - left) - 2 * ((right - left) * 0.08f).coerceAtLeast(4f)).coerceAtLeast(0f)

    /** Start x of a drag of [dx] inside [left, right] so that the finger stays on the strip (start on the side opposite to the move). */
    fun startX(dx: Float, left: Float, right: Float): Float {
        val margin = ((right - left) * 0.08f).coerceAtLeast(4f)
        return if (dx < 0) right - margin else left + margin
    }

    /** Text for the knowledge layer (§136): «spp=-0.0125» rounded; parse back with [parseCalibration]. */
    fun calibrationText(spp: Double, bias: Float = 0f): String = "spp=" + ((spp * 1e6).roundToInt() / 1e6) + ";b=" + bias.roundToInt()
    fun parseCalibration(text: String): Double? = text.substringAfter("spp=", "").substringBefore(';').trim().toDoubleOrNull()?.takeIf { it != 0.0 }
    fun parseBias(text: String): Float = text.substringAfter(";b=", "").substringBefore(';').trim().toFloatOrNull()?.coerceIn(0f, MAX_BIAS_PX) ?: 0f
}
