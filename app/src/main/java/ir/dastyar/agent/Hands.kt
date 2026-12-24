package ir.dastyar.agent

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * 2.32.41 §134 — universal hands: ONE gesture planner for every app (docs/specs/policy-rules.md §134, test HandsTest).
 *
 * Owner 2026-12-24: «the agent has the brain, it lacks the tools; no per-app tools». Every touch the model can ask for — tap, double tap,
 * long press of any length, drag/swipe along any path with a chosen speed and a hold at the start (pick up) and/or the end (no fling),
 * two-finger pinch/rotate — is turned here, as pure data, into the phases AccessibilityService.dispatchGesture runs ([HandsActions]).
 * One decision point per question: coordinates ([px]), timing ([moveMs]), limits ([MAX_TOTAL_MS], [MAX_POINTS], finger gap).
 *
 * A phase is one dispatchGesture call. A drag with holds is three phases joined by StrokeDescription.continueStroke (API 26+, the app's
 * minSdk), so the finger never lifts between «hold», «move» and «hold»; a hold cannot be written into one path because Android spreads a
 * stroke's duration evenly over its length.
 */
object GesturePlan {
    data class Pt(val x: Float, val y: Float)
    /** One finger in one phase. [continues] = continues the same finger from the previous phase; [willContinue] = the finger stays down. */
    data class Stroke(val points: List<Pt>, val startMs: Long, val durMs: Long, val willContinue: Boolean = false, val continues: Boolean = false)
    data class Phase(val strokes: List<Stroke>)
    data class Plan(val phases: List<Phase>, val note: String = "") {
        val totalMs: Long get() = phases.sumOf { p -> p.strokes.maxOf { it.startMs + it.durMs } }
    }

    enum class Speed(val pxPerMs: Float) { SLOW(0.45f), NORMAL(1.4f), FAST(3.5f) }

    /** dispatchGesture refuses anything over getMaxGestureDuration (60 s); stay under it with margin. */
    const val MAX_TOTAL_MS = 55_000L
    const val MAX_HOLD_MS = 10_000L
    const val MAX_POINTS = 40
    const val TAP_MS = 60L
    const val LONG_PRESS_MS = 800L
    const val MULTI_TAP_GAP_MS = 90L
    const val MIN_MOVE_MS = 60L
    const val MAX_MOVE_MS = 20_000L
    /** Two fingers closer than this merge into one touch on most panels. */
    const val MIN_FINGER_GAP_PX = 48f
    const val PINCH_STEPS = 16

    /** 0–1000 model scale → screen pixels, kept 1 px inside the screen (a stroke on the very edge is cancelled on some devices). */
    fun px(v: Int, size: Int): Float = (v.coerceIn(0, 1000) * size / 1000f).coerceIn(1f, (size - 2).coerceAtLeast(1).toFloat())
    fun clampPt(p: Pt, w: Int, h: Int) = Pt(p.x.coerceIn(1f, (w - 2).coerceAtLeast(1).toFloat()), p.y.coerceIn(1f, (h - 2).coerceAtLeast(1).toFloat()))

    fun length(points: List<Pt>): Float = points.zipWithNext().sumOf { (a, b) -> hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()) }.toFloat()

    /** Move time: explicit [durationMs] wins; else path length / speed. Always in [MIN_MOVE_MS, MAX_MOVE_MS]. */
    fun moveMs(lengthPx: Float, durationMs: Long?, speed: Speed?): Long =
        (durationMs?.takeIf { it > 0 } ?: (lengthPx / (speed ?: Speed.NORMAL).pxPerMs).roundToLong()).coerceIn(MIN_MOVE_MS, MAX_MOVE_MS)

    /** Flat [x1,y1,x2,y2,…] (0–1000) → points; odd tail dropped; consecutive duplicates removed; at most [MAX_POINTS]. */
    fun pathOf(flat: List<Int>, w: Int, h: Int): List<Pt> {
        val out = ArrayList<Pt>()
        var i = 0
        while (i + 1 < flat.size && out.size < MAX_POINTS) {
            val p = Pt(px(flat[i], w), px(flat[i + 1], h))
            if (out.lastOrNull() != p) out.add(p)
            i += 2
        }
        return out
    }

    /** Tap / double tap / long press at one point. count 1–3; hold 0 = tap, else the press lasts [holdMs] (long press ≥ 500). */
    fun tap(p: Pt, count: Int = 1, holdMs: Long = 0): Plan {
        val n = count.coerceIn(1, 3)
        val dur = if (holdMs > 0) holdMs.coerceIn(TAP_MS, MAX_HOLD_MS) else TAP_MS
        val strokes = (0 until n).map { i -> Stroke(listOf(p), i * (dur + MULTI_TAP_GAP_MS), dur) }
        return Plan(listOf(Phase(strokes)))
    }

    /**
     * Drag along [points] (≥ 2). [holdStartMs] > 0: press and hold first (pick up an item, start a timeline drag without a tap), then move;
     * [holdEndMs] > 0: stay on the last point before lifting (no fling — a list or timeline stops exactly where the finger stopped).
     */
    fun drag(points: List<Pt>, durationMs: Long? = null, speed: Speed? = null, holdStartMs: Long = 0, holdEndMs: Long = 0): Plan {
        require(points.size >= 2) { "drag needs at least two points" }
        val hs = holdStartMs.coerceIn(0, MAX_HOLD_MS)
        val he = holdEndMs.coerceIn(0, MAX_HOLD_MS)
        var move = moveMs(length(points), durationMs, speed)
        // total under the platform limit: the move gives way first, holds keep what the model asked for
        if (hs + move + he > MAX_TOTAL_MS) move = (MAX_TOTAL_MS - hs - he).coerceAtLeast(MIN_MOVE_MS)
        val phases = ArrayList<Phase>()
        var movePts = points
        if (hs > 0) {
            // The injector (MotionEventInjector, AOSP) rounds every sampled position to whole pixels and emits an event only when that
            // position changes; a stroke that continues ends at its LAST event. So a still hold ended at once (run 51455229365: 500 ms →
            // 31 ms) and a 1 px creep ended where its rounded position flipped (run 51465736903 API 30: 500 ms → 183 ms). The hold now
            // wiggles 1 px back and forth every sample (≈ 16 ms, far under any touch slop), so an event lands up to the hold's end.
            val hold = holdWiggle(points[0], points[1], hs)
            phases.add(Phase(listOf(Stroke(hold, 0, hs, willContinue = true))))
            movePts = listOf(hold.last()) + points.drop(1)
        }
        val endHold = if (he > 0) holdWiggle(points.last(), points[points.size - 2], he) else null
        // continueStroke needs the next phase to start exactly where this one ends: the end hold starts on the whole-pixel end point
        if (endHold != null) movePts = movePts.dropLast(1) + endHold.first()
        phases.add(Phase(listOf(Stroke(movePts, 0, move, willContinue = he > 0, continues = hs > 0))))
        // 2.32.44 §135: the end hold wiggles too. A still end point gives the injector nothing to emit, so the platform's VelocityTracker
        // (API ≤ 32 judges the velocity from the last MOVE events, not from the UP's time) saw the move's full speed at the UP: every
        // timeline drag on API 30 flung the strip ≈ 170 px further after a 200 ms «hold» (run 51549762376 HANDS_TRACE: finger 150 px →
        // strip 300 px, 8 drags oscillating ±1.9 s around 12.5 s). With 1 px legs every sample the last 100 ms read as a still finger.
        if (endHold != null) phases.add(Phase(listOf(Stroke(endHold, 0, he, continues = true))))
        return Plan(phases)
    }

    /**
     * Two-finger pinch/rotate around [c]. [startSpan] = distance between the fingers at the start (px), [scale] > 1 spreads (zoom in),
     * < 1 pinches (zoom out); [rotateDeg] turns both fingers (positive = clockwise on screen). Fingers stay on screen and never closer than
     * [MIN_FINGER_GAP_PX]; the spans actually used are in the note so the result can say what really happened.
     */
    fun pinch(c: Pt, startSpan: Float, scale: Float, rotateDeg: Float, durationMs: Long, w: Int, h: Int, startAngleDeg: Float = 0f): Plan {
        val s0 = startSpan.coerceAtLeast(MIN_FINGER_GAP_PX)
        // the largest radius that keeps both fingers on screen around c
        val maxR = minOf(c.x - 1, w - 2 - c.x, c.y - 1, h - 2 - c.y).coerceAtLeast(MIN_FINGER_GAP_PX / 2)
        val r0 = (s0 / 2).coerceAtMost(maxR)
        val r1 = (r0 * scale.coerceIn(0.05f, 20f)).coerceIn(MIN_FINGER_GAP_PX / 2, maxR)
        val a0 = startAngleDeg * PI / 180
        val turn = rotateDeg.coerceIn(-720f, 720f) * PI / 180
        val steps = if (abs(rotateDeg) >= 1f) PINCH_STEPS else 1
        fun finger(sign: Int): List<Pt> = (0..steps).map { i ->
            val t = i.toDouble() / steps
            val r = r0 + (r1 - r0) * t
            val a = a0 + turn * t
            clampPt(Pt((c.x + sign * r * cos(a)).toFloat(), (c.y + sign * r * sin(a)).toFloat()), w, h)
        }
        val dur = durationMs.coerceIn(MIN_MOVE_MS * 2, MAX_MOVE_MS)
        val a = finger(+1); val b = finger(-1)
        return Plan(listOf(Phase(listOf(Stroke(a, 0, dur), Stroke(b, 0, dur)))),
            note = "span ${(2 * r0).toInt()}→${(2 * r1).toInt()} px, rotate ${rotateDeg.toInt()}°")
    }

    /** The injector's sampling step (MotionEventInjector / GestureDescription, 16 ms). */
    const val INJECT_SAMPLE_MS = 16L

    /**
     * A still finger the injector keeps pressing for [holdMs]: whole-pixel point P (the injector rounds), then P↔C (C = 1 px toward [b] on
     * the main axis) once per sample, an odd number of legs so it ends on C and the last event falls within one sample of the end.
     */
    fun holdWiggle(a: Pt, b: Pt, holdMs: Long): List<Pt> {
        val p = Pt(Math.round(a.x).toFloat(), Math.round(a.y).toFloat())
        val dx = b.x - a.x; val dy = b.y - a.y
        val c = if (abs(dx) >= abs(dy)) Pt(p.x + (if (dx < 0) -1f else 1f), p.y) else Pt(p.x, p.y + (if (dy < 0) -1f else 1f))
        var legs = ((holdMs + INJECT_SAMPLE_MS - 1) / INJECT_SAMPLE_MS).toInt().coerceAtLeast(1)
        if (legs % 2 == 0) legs++
        return (0..legs).map { if (it % 2 == 0) p else c }
    }

    /** Every finger position of the plan (for SafetyGuard: what lies under the touch). */
    fun touchedPoints(plan: Plan): List<Pt> = plan.phases.flatMap { ph -> ph.strokes.flatMap { it.points } }
}
