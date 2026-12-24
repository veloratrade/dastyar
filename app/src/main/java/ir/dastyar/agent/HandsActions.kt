package ir.dastyar.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 2.32.41 §134/§135/§138 — the phone side of the universal hands: runs [GesturePlan] plans with dispatchGesture (the ONE dispatcher;
 * ActionExecutor's taps, swipes and scrolls go through it too), the set_value closed loop and wait-until. App-agnostic: nothing here
 * knows CapCut, InShot or any package.
 */
class HandsActions(private val service: AgentService) {
    companion object {
        /**
         * A hand step that read its own result back (value within tolerance, text seen). Deliberately NOT FinishGate.VERIFIED: one exact
         * slider move is not the user's goal, so it never lets a finish pass without on-screen evidence (FinishGate / GoalGate unchanged).
         */
        const val HANDS_OK = "OK:"
    }

    private fun pathOf(points: List<GesturePlan.Pt>) = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (p in points.drop(1)) lineTo(p.x, p.y)
    }

    private suspend fun dispatch(g: GestureDescription): Boolean = suspendCancellableCoroutine { cont ->
        val ok = try {
            service.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(d: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }, null)
        } catch (e: Exception) { Reporter.nonFatal("hands.dispatch", e); false }
        if (!ok && cont.isActive) cont.resume(false)
    }

    /** Runs every phase in order; a continued finger stays down between phases (continueStroke). The orb never takes the touch. */
    suspend fun run(plan: GesturePlan.Plan): Boolean {
        if (plan.phases.isEmpty()) return false
        service.overlay.setTouchable(false)
        delay(60)
        try {
            var prev: List<GestureDescription.StrokeDescription> = emptyList()
            for (ph in plan.phases) {
                val b = GestureDescription.Builder()
                val cur = ph.strokes.mapIndexed { i, s ->
                    val dur = s.durMs.coerceAtLeast(1)
                    val p = prev.getOrNull(i)
                    val sd = if (s.continues && p != null) p.continueStroke(pathOf(s.points), s.startMs, dur, s.willContinue)
                        else GestureDescription.StrokeDescription(pathOf(s.points), s.startMs, dur, s.willContinue)
                    b.addStroke(sd); sd
                }
                if (!dispatch(b.build())) return false
                prev = cur
            }
            return true
        } catch (e: Exception) {
            Reporter.nonFatal("hands.run", e); return false
        } finally { service.overlay.setTouchable(true) }
    }

    private suspend fun labels(): List<String> = service.readScreen().elements.map { it.label }

    // ---------------------------------------------------------------- set_value (§135)

    private fun rangeOf(n: AccessibilityNodeInfo?): AccessibilityNodeInfo.RangeInfo? = try { n?.rangeInfo } catch (_: Exception) { null }

    private fun fmt(v: Double) = String.format(java.util.Locale.US, if (abs(v - Math.rint(v)) < 1e-9) "%.0f" else "%.2f", v)

    /**
     * set_value: [e] (a slider/seekbar/timeline element) or the track [x1,y1]→[x2,y2] in px; [rawTarget] «35%», «0.4», «7», «0:07.5».
     * [kind] auto | slider | timeline. Returns «[تأییدشده] …» only when the value read back is within tolerance.
     */
    suspend fun setValue(e: UiElement?, track: Pair<GesturePlan.Pt, GesturePlan.Pt>?, rawTarget: String, kind: String, pkg: String, screenW: Int, screenH: Int): String {
        val target = SliderMath.parseTarget(rawTarget) ?: return "خطا: مقدار هدف «$rawTarget» خوانا نیست (مثل «۳۵٪»، «0.4»، «7» یا «0:07.5» بده)."
        val box: Rect = e?.bounds ?: track?.let { (a, b) -> Rect(minOf(a.x, b.x).toInt(), (a.y - 20).toInt(), maxOf(a.x, b.x).toInt(), (a.y + 20).toInt()) }
            ?: return "خطا: index المان (اسلایدر/تایم‌لاین) یا x1,y1,x2,y2 مسیرش را بده."
        val ri = rangeOf(e?.node)
        val wantTimeline = kind == "timeline" || (kind != "slider" && ri == null && (rawTarget.contains(':') || TimeText.read(labels()) != null && target is SliderMath.Target.Value))
        return when {
            ri != null && kind != "timeline" -> setRange(e!!, ri, target, box)
            wantTimeline -> timeline(box, target, pkg)
            else -> sliderDrag(box, target)
        }
    }

    /** RangeInfo slider: exact ACTION_SET_PROGRESS, read back; if the app ignores it, the drag loop with the RangeInfo as the reader. */
    private suspend fun setRange(e: UiElement, ri: AccessibilityNodeInfo.RangeInfo, target: SliderMath.Target, box: Rect): String {
        val min = ri.min.toDouble(); val max = ri.max.toDouble()
        val want = SliderMath.value(target, min, max)
        val integer = ri.type == AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT
        val tol = SliderMath.tolerance(min, max, integer)
        val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, want.toFloat()) }
        val acted = try { e.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args) } catch (_: Exception) { false }
        service.waitForUiIdle(150, 800, needEvent = false)
        e.node.refresh()
        val now = rangeOf(e.node)?.current?.toDouble()
        AudioDiag.log("hands", "set_value range ${fmt(min)}..${fmt(max)} want ${fmt(want)} set_progress=$acted → ${now?.let { fmt(it) } ?: "?"}")
        if (now != null && abs(now - want) <= tol) return "${HANDS_OK} مقدار روی ${fmt(now)} گذاشته شد (بازه ${fmt(min)} تا ${fmt(max)})."
        // drag loop, the node's own RangeInfo as the reader
        val frac = SliderMath.fraction(target, min, max)
        return dragLoop(box, frac) { e.node.refresh(); rangeOf(e.node)?.current?.toDouble()?.let { ((it - min) / (max - min).takeIf { d -> d != 0.0 }!!) } }
            .let { (f, tries) ->
                val v = f?.let { min + it * (max - min) }
                if (v != null && abs(v - want) <= tol) "${HANDS_OK} مقدار با کشیدن روی ${fmt(v)} گذاشته شد ($tries تلاش)."
                else "مقدار دقیق نشد: الان ${v?.let { fmt(it) } ?: "نامعلوم"}، هدف ${fmt(want)} ($tries تلاش). صفحه را ببین."
            }
    }

    /** Press at the target point, a 1-px nudge, hold, lift: almost every slider jumps to a touch-down point. Loop with [read] (0..1). */
    private suspend fun dragLoop(box: Rect, frac0: Double, read: () -> Double?): Pair<Double?, Int> {
        val y = box.exactCenterY()
        val pad = SliderMath.pad(box.width().toFloat(), box.height().toFloat())
        var rtl = false
        var f = frac0
        var last: Double? = read()
        var tries = 0
        while (tries < TimelineMath.MAX_TRIES) {
            tries++
            val x = SliderMath.xFor(f, box.left.toFloat(), box.right.toFloat(), pad, rtl)
            run(GesturePlan.drag(listOf(GesturePlan.Pt(x, y), GesturePlan.Pt(x + 1, y)), durationMs = 120, holdStartMs = 120, holdEndMs = 120))
            service.waitForUiIdle(150, 800, needEvent = false)
            val now = read() ?: return null to tries
            if (abs(now - frac0) <= 0.01) return now to tries
            if (last != null && SliderMath.wrongWay(last, now, frac0) && !rtl) { rtl = true; last = now; continue }
            f = (f + (frac0 - now)).coerceIn(0.0, 1.0)
            last = now
        }
        return last to tries
    }

    /** Slider with no RangeInfo: one press at the target fraction; verified only if a value can be read (it usually cannot). */
    private suspend fun sliderDrag(box: Rect, target: SliderMath.Target): String {
        val frac = when (target) { is SliderMath.Target.Fraction -> target.f; is SliderMath.Target.Value -> return "UNREADABLE: این اسلایدر بازه‌ی خوانا ندارد؛ هدف را درصدی بده (مثل «۴۰٪») یا اگر تایم‌لاین است kind=timeline." }
        val pad = SliderMath.pad(box.width().toFloat(), box.height().toFloat())
        val x = SliderMath.xFor(frac, box.left.toFloat(), box.right.toFloat(), pad)
        val ok = run(GesturePlan.drag(listOf(GesturePlan.Pt(x, box.exactCenterY()), GesturePlan.Pt(x + 1, box.exactCenterY())), durationMs = 120, holdStartMs = 120, holdEndMs = 120))
        AudioDiag.log("hands", "set_value slider (no range) → x=${x.toInt()} ok=$ok")
        return if (ok) "UNVERIFIED: روی ${(frac * 100).toInt()}٪ مسیر اسلایدر (x=${x.toInt()}) فشار و رها شد؛ مقدار خوانا نیست، روی اسکرین‌شات بررسی کن."
        else "خطا: لمس اسلایدر انجام نشد."
    }

    /** Timeline under a fixed playhead: read clock → (remembered or measured) seconds per px → drags with a hold at the end → loop. */
    private suspend fun timeline(box: Rect, target: SliderMath.Target, pkg: String): String {
        val y = box.exactCenterY()
        val left = box.left.toFloat(); val right = box.right.toFloat()
        val readNow = labels()
        val (cur0, total) = TimeText.read(readNow) ?: return "UNREADABLE: زمان نشانگر (مثل «00:03 / 00:14») روی صفحه خوانا نیست؛ با اسکرین‌شات زمان را ببین و با swipe آهسته و hold_end_ms جابه‌جا کن."
        val hasFraction = readNow.any { l -> l.contains('.') && TimeText.read(listOf(l)) != null }
        val tol = TimelineMath.tolerance(hasFraction)
        val want = when (target) { is SliderMath.Target.Value -> target.v; is SliderMath.Target.Fraction -> (total ?: return "خطا: کل مدت معلوم نیست؛ زمان را با ثانیه بده.") * target.f }
            .let { if (total != null) it.coerceIn(0.0, total) else it.coerceAtLeast(0.0) }
        if (abs(cur0 - want) <= tol) return "${HANDS_OK} نشانگر همین الان روی ${fmt(cur0)} ث است."
        val maxDrag = TimelineMath.maxDrag(left, right)
        suspend fun drag(dx: Float): Boolean {
            val x0 = TimelineMath.startX(dx, left, right)
            // hold at both ends: no tap at the start, no fling at the end; slow for the small corrections
            val speed = if (abs(dx) > 100f) GesturePlan.Speed.NORMAL else GesturePlan.Speed.SLOW
            return run(GesturePlan.drag(listOf(GesturePlan.Pt(x0, y), GesturePlan.Pt(x0 + dx, y)), speed = speed, holdStartMs = 80, holdEndMs = 200))
                .also { service.waitForUiIdle(250, 1200, needEvent = false) }
        }
        val known = AppKnowledgeHub.calibration(service, pkg, "timeline")
        var m = TimelineMath.Model(known?.let { TimelineMath.parseCalibration(it) } ?: 0.0, known?.let { TimelineMath.parseBias(it) } ?: 0f)
        var cur = cur0
        var drags = 0
        var lostClock = false
        // 2.32.43 §135: the clock is read only once it has settled (the same value twice, ≤ 1.5 s) — a read taken while the strip or the
        // editor's clock is still updating gave the model a wrong (finger px, Δt) pair; every move is logged with what was read
        suspend fun settledClock(): Double? {
            val reads = ArrayList<Double?>()
            val t0 = System.currentTimeMillis()
            while (true) {
                reads.add(TimeText.read(labels())?.first)
                val st = TimelineMath.settled(reads)
                if (st.done || System.currentTimeMillis() - t0 >= TimelineMath.SETTLE_MAX_MS) return st.value
                delay(TimelineMath.SETTLE_STEP_MS)
            }
        }
        suspend fun move(f: Float): Boolean {
            drags++
            if (!drag(f)) return false
            val c = settledClock()
            if (c == null) { lostClock = true; return false }
            val before = cur
            m = TimelineMath.observe(m, f, cur, c); cur = c
            AudioDiag.log("hands", "timeline move $drags: finger ${f.roundToInt()}px clock ${fmt(before)} → ${fmt(c)} (want ${fmt(want)}) → ${TimelineMath.calibrationText(m.spp, m.bias)}")
            return true
        }
        if (m.spp == 0.0) {
            val dx = TimelineMath.calibrationDx(right - left, null, cur, want)
            if (!move(dx)) return if (lostClock) "UNREADABLE: بعد از کشیدن زمان خوانده نشد." else "خطا: کشیدن تایم‌لاین انجام نشد."
            if (m.spp == 0.0) return "تایم‌لاین با کشیدن روی y=${y.toInt()} جابه‌جا نشد (زمان ${fmt(cur)} ماند). المان درست تایم‌لاین را بده یا اول یک کلیپ را از حالت انتخاب درآور."
        }
        while (abs(cur - want) > tol && drags < TimelineMath.MAX_DRAGS) {
            val f = TimelineMath.fingerFor(m, want - cur)
            if (f == 0f) break
            if (!move(f.coerceIn(-maxDrag, maxDrag))) return if (lostClock) "UNREADABLE: بعد از کشیدن زمان خوانده نشد." else "خطا: کشیدن تایم‌لاین انجام نشد."
        }
        AppKnowledgeHub.learn(service, pkg, AppKnowledge.Kind.CALIBRATION, "timeline", TimelineMath.calibrationText(m.spp, m.bias), emptyList(), source = "auto")
        AudioDiag.log("hands", "set_value timeline want ${fmt(want)} → ${fmt(cur)} (tol ${fmt(tol)}, ${TimelineMath.calibrationText(m.spp, m.bias)}, $drags drags)")
        return if (abs(cur - want) <= tol) "${HANDS_OK} نشانگر تایم‌لاین روی ${fmt(cur)} ث رفت (هدف ${fmt(want)}، $drags کشیدن)."
        else "نشانگر به ${fmt(cur)} ث رسید، هدف ${fmt(want)} ($drags کشیدن، دقیق‌تر نشد). صفحه را ببین؛ شاید زوم تایم‌لاین را کمتر کنی (pinch)."
    }

    // ---------------------------------------------------------------- wait (§138)

    private fun norm(s: String) = s.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", "").replace(" ", "")

    /** wait: [untilText] appears / [untilGone] disappears (polled ≈ 300 ms), or [settled] = quiet screen; capped at [seconds]. Honest elapsed time. */
    suspend fun waitFor(seconds: Int, untilText: String, untilGone: String, settled: Boolean): String {
        val t0 = System.currentTimeMillis()
        if (untilText.isBlank() && untilGone.isBlank()) {
            val capMs = seconds.coerceIn(1, 10) * 1000L
            val quiet = if (settled) service.waitForUiIdle(700, capMs, needEvent = false) else service.waitForUiIdle(600, capMs, needEvent = true)
            val ms = System.currentTimeMillis() - t0
            return if (settled) (if (quiet) "صفحه بعد از ${ms} ms آرام شد." else "صفحه تا ${ms} ms آرام نشد (هنوز تغییر می‌کند).") else "صبر کردم."
        }
        val capMs = seconds.coerceIn(1, 30) * 1000L
        val want = norm(untilText); val gone = norm(untilGone)
        while (System.currentTimeMillis() - t0 < capMs) {
            val all = norm(labels().joinToString("\n"))
            val ok = (want.isEmpty() || all.contains(want)) && (gone.isEmpty() || !all.contains(gone))
            if (ok) return "${HANDS_OK} بعد از ${System.currentTimeMillis() - t0} ms دیده شد: ${if (want.isNotEmpty()) "«$untilText» آمد" else ""}${if (want.isNotEmpty() && gone.isNotEmpty()) " و " else ""}${if (gone.isNotEmpty()) "«$untilGone» رفت" else ""}."
            delay(300)
        }
        return "تا ${capMs / 1000} ث ${if (want.isNotEmpty()) "«$untilText» دیده نشد" else "«$untilGone» نرفت"}."
    }
}
