package ir.dastyar.agent

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * 2.32.41 §134 — emulator-only proof that the universal hands act on a real screen (ci/emulator/hands_e2e.sh).
 *
 * A test screen (touch pad that records every pointer, a SeekBar, an editor-like timeline strip under a fixed playhead with a clock
 * «00:03.0 / 00:20.0», a text field, a line that appears late) and a scripted run of the SAME model tools through ActionExecutor.execute
 * (tap_xy, count, hold_ms, long_press hold_ms, swipe path + holds, pinch scale and rotate, set_value on the SeekBar and on the timeline,
 * wait until_text, type_text), plus find_beats' decoder on a synthetic 120 BPM click track and the knowledge file round trip.
 * Each check logs «HANDS_CHECK <name> PASS|FAIL <detail>» to logcat tag VeloraHands, then «HANDS_CHECK DONE pass=N fail=M».
 *
 * Off everywhere except an emulator with `adb shell setprop debug.velora.hands 1` (debug.* props are settable only by the shell): on a
 * phone the activity closes at once and [active] stays false, so ScreenReader keeps ignoring Velora's own windows.
 */
object HandsProbe {
    @Volatile var active = false
    const val TAG = "VeloraHands"
    fun enabled(): Boolean = ProblemReporter.isEmulator() && prop("debug.velora.hands") == "1"
    private fun prop(k: String): String = try {
        @Suppress("PrivateApi") val c = Class.forName("android.os.SystemProperties")
        c.getMethod("get", String::class.java).invoke(null, k) as? String ?: ""
    } catch (_: Throwable) { "" }
}

class HandsProbeActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var pad: PadView
    private lateinit var seek: SeekBar
    private lateinit var strip: HorizontalScrollView
    private lateinit var clock: TextView
    private lateinit var edit: EditText
    private lateinit var late: TextView
    private var pps = 100f
    private var started = false
    private var pass = 0
    private var fail = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!HandsProbe.enabled()) { finish(); return }
        HandsProbe.active = true
        val d = resources.displayMetrics.density
        pps = 60 * d   // 60 dp of strip per second, like a zoomed-out editor timeline
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        clock = TextView(this).apply { text = "00:00.00 / 00:20.00"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.BLACK) }
        strip = object : HorizontalScrollView(this) {
            override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) { super.onScrollChanged(l, t, oldl, oldt); clock.text = clockText(l / pps) }
            // 2.32.43: every finger stroke on the timeline strip is traced (what arrived vs what set_value asked, API 30 timeline failure)
            private var downX = 0f; private var lastX = 0f; private var downAt = 0L; private var moves = 0; private var scroll0 = 0
            override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = ev.x; lastX = ev.x; downAt = ev.eventTime; moves = 0; scroll0 = scrollX }
                    android.view.MotionEvent.ACTION_MOVE -> { moves += ev.historySize + 1; lastX = ev.x }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        val up = ev.x; val s0 = scroll0; val atUp = scrollX; val dur = ev.eventTime - downAt; val n = moves
                        val kind = if (ev.actionMasked == android.view.MotionEvent.ACTION_UP) "up" else "cancel"
                        postDelayed({ Log.i(HandsProbe.TAG, "HANDS_TRACE strip finger ${(up - downX).toInt()}px ($kind after ${dur}ms, $n moves, last move x=${lastX.toInt()}) " +
                            "scroll $s0→$atUp at up→$scrollX after 700ms (Δ${scrollX - s0}px, fling ${scrollX - atUp}px)") }, 700)
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            contentDescription = "probe-strip"; isHorizontalScrollBarEnabled = false
            val w = resources.displayMetrics.widthPixels
            // a plain View measured with UNSPECIFIED width takes its minimum width, not LayoutParams (run 51455229365: the strip had nothing
            // to scroll, the clock stayed 00:00 and set_value said honestly «did not move»)
            addView(View(this@HandsProbeActivity).apply { setBackgroundColor(Color.rgb(40, 160, 200)); minimumWidth = (20 * pps).toInt() + w },
                ViewGroup.LayoutParams((20 * pps).toInt() + w, (90 * d).toInt()))
        }
        seek = SeekBar(this).apply { max = 100; progress = 10; contentDescription = "probe-seek" }
        edit = EditText(this).apply { hint = "probe-edit"; contentDescription = "probe-edit" }
        late = TextView(this).apply { text = ""; setTextColor(Color.BLACK) }
        pad = PadView(this).apply { contentDescription = "probe-pad"; setBackgroundColor(Color.rgb(235, 235, 235)) }
        root.addView(clock, LinearLayout.LayoutParams(-1, -2))
        root.addView(strip, LinearLayout.LayoutParams(-1, -2))
        root.addView(seek, LinearLayout.LayoutParams(-1, (48 * d).toInt()))
        root.addView(edit, LinearLayout.LayoutParams(-1, -2))
        root.addView(late, LinearLayout.LayoutParams(-1, -2))
        root.addView(pad, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun clockText(t: Float): String {
        val s = t.coerceAtLeast(0f)
        // two decimals: the check compares the real scroll position with ±0.06 s, so the clock must not round to 0.1 s
        return String.format(java.util.Locale.US, "%02d:%05.2f / 00:20.00", (s / 60).toInt(), s % 60)
    }

    override fun onResume() {
        super.onResume()
        if (!HandsProbe.enabled() || started) return
        started = true
        scope.launch { delay(2500); runAll() }
    }

    override fun onDestroy() { HandsProbe.active = false; scope.cancel(); super.onDestroy() }

    private fun log(name: String, ok: Boolean, detail: String) {
        if (ok) pass++ else fail++
        Log.i(HandsProbe.TAG, "HANDS_CHECK $name ${if (ok) "PASS" else "FAIL"} $detail")
    }

    private suspend fun svcOrNull(): AgentService? { repeat(20) { AgentService.instance?.let { return it }; delay(500) }; return null }

    private suspend fun exec(svc: AgentService, name: String, args: JSONObject): String {
        pad.rec.reset()
        val state = svc.readScreen()
        val r = try { svc.actions.execute(FunctionCall(null, name, args.put("description", "probe $name").put("risk", "none")), state) } catch (e: Exception) { "EXC ${e.javaClass.simpleName}: ${e.message}" }
        delay(400)
        return r
    }

    private suspend fun idx(svc: AgentService, label: String): Int = svc.readScreen().elements.firstOrNull { it.label.contains(label) }?.index ?: -1

    /** pad point (fractions of the pad) → model 0–1000 coordinates */
    private fun mx(fx: Float): Int { val l = IntArray(2); pad.getLocationOnScreen(l); val w = AgentService.instance?.screenSize()?.first ?: resources.displayMetrics.widthPixels; return ((l[0] + pad.width * fx) * 1000 / w).toInt() }
    private fun my(fy: Float): Int { val l = IntArray(2); pad.getLocationOnScreen(l); val h = AgentService.instance?.screenSize()?.second ?: resources.displayMetrics.heightPixels; return ((l[1] + pad.height * fy) * 1000 / h).toInt() }

    private suspend fun runAll() {
        val svc = svcOrNull()
        if (svc == null) { Log.i(HandsProbe.TAG, "HANDS_CHECK DONE pass=0 fail=1 (accessibility service not bound)"); return }
        Log.i(HandsProbe.TAG, "HANDS_CHECK START sdk=${android.os.Build.VERSION.SDK_INT} screen=${svc.screenSize()} maxStroke=${android.accessibilityservice.GestureDescription.getMaxStrokeCount()} maxMs=${android.accessibilityservice.GestureDescription.getMaxGestureDuration()}")
        val padIdx = idx(svc, "probe-pad")
        log("screen-read", padIdx >= 0 && idx(svc, "probe-seek") >= 0 && idx(svc, "probe-strip") >= 0, "pad=$padIdx elements=${svc.readScreen().elements.size}")
        val r = pad.rec

        var res = exec(svc, "tap_xy", JSONObject().put("x", mx(0.5f)).put("y", my(0.5f)))
        log("tap", r.downs == 1 && r.ups == 1 && r.longest in 1..400, "downs=${r.downs} ups=${r.ups} press=${r.longest}ms «$res»")

        res = exec(svc, "tap_xy", JSONObject().put("x", mx(0.5f)).put("y", my(0.5f)).put("count", 2))
        log("double-tap", r.downs == 2 && r.ups == 2, "downs=${r.downs} ups=${r.ups} «$res»")

        res = exec(svc, "tap_xy", JSONObject().put("x", mx(0.3f)).put("y", my(0.3f)).put("hold_ms", 1200))
        log("press-hold-1200", r.downs == 1 && r.longest in 1050..1700, "press=${r.longest}ms «$res»")

        res = exec(svc, "long_press", JSONObject().put("index", padIdx).put("hold_ms", 900))
        log("long_press-hold-900", r.downs == 1 && r.longest in 780..1400, "press=${r.longest}ms «$res»")

        // L-shaped path with a hold at the start and the end: one finger down the whole time, through the corner
        val path = JSONArray().put(mx(0.15f)).put(my(0.15f)).put(mx(0.15f)).put(my(0.85f)).put(mx(0.85f)).put(my(0.85f))
        res = exec(svc, "swipe", JSONObject().put("path", path).put("speed", "slow").put("hold_start_ms", 500).put("hold_end_ms", 300))
        val corner = PointF(pad.screenX(0.15f), pad.screenY(0.85f))
        val near = r.path.minOfOrNull { hypot((it.x - corner.x).toDouble(), (it.y - corner.y).toDouble()) } ?: 1e9
        log("drag-path-holds", r.downs == 1 && r.ups == 1 && r.maxPointers == 1 && near < 40 && r.longest >= 800 && r.holdStart >= 400 && r.holdEnd >= 200,
            "downs=${r.downs} press=${r.longest}ms holdStart=${r.holdStart}ms holdEnd=${r.holdEnd}ms corner=${near.toInt()}px points=${r.path.size} «$res»")

        res = exec(svc, "pinch", JSONObject().put("index", padIdx).put("scale", 2.0).put("span", 250))
        log("pinch-spread", r.maxPointers == 2 && r.span0 > 0 && r.span1 / r.span0 in 1.6..2.4, "pointers=${r.maxPointers} span ${r.span0.toInt()}→${r.span1.toInt()} «$res»")

        res = exec(svc, "pinch", JSONObject().put("index", padIdx).put("scale", 0.5).put("span", 500))
        log("pinch-close", r.maxPointers == 2 && r.span0 > 0 && r.span1 / r.span0 in 0.35..0.65, "span ${r.span0.toInt()}→${r.span1.toInt()} «$res»")

        res = exec(svc, "pinch", JSONObject().put("index", padIdx).put("scale", 1.0).put("rotate_deg", 90).put("span", 400))
        log("rotate-90", r.maxPointers == 2 && abs(r.rotation - 90) <= 15, "rotation=${r.rotation.toInt()}° «$res»")

        val seekIdx = idx(svc, "probe-seek")
        res = exec(svc, "set_value", JSONObject().put("index", seekIdx).put("target", "73%"))
        log("set_value-seekbar-73%", seek.progress == 73 && res.startsWith(HandsActions.HANDS_OK), "progress=${seek.progress} «$res»")
        res = exec(svc, "set_value", JSONObject().put("index", seekIdx).put("target", "25"))
        log("set_value-seekbar-25", seek.progress == 25, "progress=${seek.progress} «$res»")

        strip.scrollTo((3 * pps).toInt(), 0); delay(400)
        Log.i(HandsProbe.TAG, "HANDS_CHECK timeline-setup scrollX=${strip.scrollX} child=${strip.getChildAt(0).width} clock=«${clock.text}»")
        val stripIdx = idx(svc, "probe-strip")
        val t0 = System.currentTimeMillis()
        res = exec(svc, "set_value", JSONObject().put("index", stripIdx).put("target", "0:12.5").put("kind", "timeline"))
        val tNow = strip.scrollX / pps
        log("set_value-timeline-12.5s", abs(tNow - 12.5f) <= 0.06f && res.startsWith(HandsActions.HANDS_OK), "at=${"%.2f".format(java.util.Locale.US, tNow)}s in ${System.currentTimeMillis() - t0}ms «$res»")
        // the second time the remembered calibration is used (no calibration drag)
        val t1 = System.currentTimeMillis()
        res = exec(svc, "set_value", JSONObject().put("index", stripIdx).put("target", "0:04.0").put("kind", "timeline"))
        val tNow2 = strip.scrollX / pps
        log("set_value-timeline-4s-remembered", abs(tNow2 - 4f) <= 0.06f, "at=${"%.2f".format(java.util.Locale.US, tNow2)}s in ${System.currentTimeMillis() - t1}ms «$res»")

        late.postDelayed({ late.text = "PROBE-READY" }, 1500)
        res = exec(svc, "wait", JSONObject().put("seconds", 6).put("until_text", "PROBE-READY"))
        log("wait-until-text", res.startsWith(HandsActions.HANDS_OK), "«$res»")

        res = exec(svc, "type_text", JSONObject().put("index", idx(svc, "probe-edit")).put("text", "hands ok"))
        log("type_text", edit.text.toString() == "hands ok", "field=«${edit.text}» «$res»")

        // find_beats decoder + tracker on a synthetic 120 BPM click track (WAV through MediaExtractor/MediaCodec)
        val beats = withContext(Dispatchers.Default) {
            try {
                val f = java.io.File(cacheDir, "probe_clicks.wav"); f.writeBytes(clickWav(120.0, 12.0, 44100))
                val pcm = BeatDecode.decode(this@HandsProbeActivity, Uri.fromFile(f))
                pcm?.let { BeatFind.find(it.samples, it.rate) }
            } catch (e: Exception) { null }
        }
        log("find_beats-120bpm", beats != null && abs(beats.bpm - 120) <= 3 && beats.beats.size >= 18, beats?.let { "bpm=${"%.1f".format(java.util.Locale.US, it.bpm)} beats=${it.beats.size} first=${it.beats.take(3)}" } ?: "decode/track failed")

        // knowledge file round trip on a fake package (learn, privacy refusal, wrong → dropped after two, forget)
        val pkg = "ci.probe.app"
        val a = AppKnowledgeHub.learn(this, pkg, AppKnowledge.Kind.RECIPE, "export", "Export top right, then wait for Saved", emptyList())
        val refused = AppKnowledgeHub.learn(this, pkg, AppKnowledge.Kind.RECIPE, "call", "dial 0912 345 6789", emptyList())
        val shown = AppKnowledgeHub.show(this, pkg)
        AppKnowledgeHub.wrong(this, pkg, null, "export", null, emptyList()); AppKnowledgeHub.wrong(this, pkg, null, "export", null, emptyList())
        val afterWrong = AppKnowledgeHub.show(this, pkg)
        AppKnowledgeHub.forget(this, pkg, null)
        log("knowledge-store", a.outcome == AppKnowledge.Outcome.ADDED && refused.outcome == AppKnowledge.Outcome.REFUSED && shown.contains("export") && !afterWrong.contains("export"),
            "learn=${a.outcome} refused=${refused.outcome}(${refused.why}) dropped=${!afterWrong.contains("export")}")

        Log.i(HandsProbe.TAG, "HANDS_CHECK DONE pass=$pass fail=$fail")
        HandsProbe.active = false
    }

    /** 16-bit mono WAV of 10 ms clicks at [bpm] for [seconds]. */
    private fun clickWav(bpm: Double, seconds: Double, rate: Int): ByteArray {
        val n = (seconds * rate).toInt()
        val pcm = ShortArray(n)
        val every = (60.0 / bpm * rate).toInt()
        var i = (0.25 * rate).toInt()
        while (i < n) { for (k in 0 until (0.01 * rate).toInt()) if (i + k < n) pcm[i + k] = ((if (k % 8 < 4) 1 else -1) * 20000 * (1 - k / (0.01 * rate))).toInt().toShort(); i += every }
        val bb = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(n * 2)
        for (s in pcm) bb.putShort(s)
        return bb.array()
    }
}

/**
 * 2.32.45 hands-e2e drag-path-holds: the end dwell was «time since the last step > 1.5 px», so §135's intentional end-hold wiggle (1 px back
 * and forth every ≈ 16 ms, interpolated by the injector) read as motion (runs on 2.32.44: holdEnd 4 ms / 36 ms with a 300 ms hold). The end
 * hold is now measured as displacement from the end point: the time from the first sample of the last unbroken run of samples within
 * [END_TOL_PX] of the UP point to the UP. Pure (table test Policy23245Test).
 */
object PadHold {
    const val END_TOL_PX = 2.0

    /** [t]/[x]/[y] = the samples of one stroke (DOWN and MOVEs, in order); the UP at [upT] ([upX], [upY]). 0 when the finger never settled. */
    fun endHold(t: LongArray, x: DoubleArray, y: DoubleArray, upT: Long, upX: Double, upY: Double, tol: Double = END_TOL_PX): Long {
        val n = minOf(t.size, x.size, y.size)
        var arrive = upT
        for (i in n - 1 downTo 0) {
            if (Math.hypot(x[i] - upX, y[i] - upY) > tol) break
            arrive = t[i]
        }
        return (upT - arrive).coerceAtLeast(0L)
    }
}

/** Records what really reached the screen: downs/ups, longest press, holds at start/end, the first finger's path, two-finger span and rotation. */
class PadView(ctx: Context) : View(ctx) {
    class Rec {
        var downs = 0; var ups = 0; var maxPointers = 0; var longest = 0L; var pressStart = 0L
        var holdStart = 0L; var holdEnd = 0L; var firstMoveAt = 0L; var lastMoveAt = 0L; var lastX = Float.NaN; var lastY = Float.NaN
        val path = ArrayList<PointF>()
        /** event time of each [path] point (2.32.45: the end hold is measured from the end point, [PadHold]) */
        val pathT = ArrayList<Long>()
        var span0 = -1f; var span1 = -1f; var rotation = 0.0; private var prevAng = Double.NaN
        fun reset() { downs = 0; ups = 0; maxPointers = 0; longest = 0; pressStart = 0; holdStart = 0; holdEnd = 0; firstMoveAt = 0; lastMoveAt = 0; lastX = Float.NaN; lastY = Float.NaN; path.clear(); pathT.clear(); span0 = -1f; span1 = -1f; rotation = 0.0; prevAng = Double.NaN }
        fun two(e: MotionEvent) {
            // getRawX(int) is API 29+; the difference of two pointers is the same in view coordinates
            val dx = (e.getX(1) - e.getX(0)).toDouble(); val dy = (e.getY(1) - e.getY(0)).toDouble()
            val span = hypot(dx, dy).toFloat()
            if (span0 < 0) span0 = span
            span1 = span
            val ang = Math.toDegrees(atan2(dy, dx))
            if (!prevAng.isNaN()) { var dA = ang - prevAng; while (dA > 180) dA -= 360; while (dA < -180) dA += 360; rotation += dA }
            prevAng = ang
        }
    }
    val rec = Rec()
    private val paint = Paint().apply { color = Color.RED; strokeWidth = 4f }

    fun screenX(f: Float): Float { val l = IntArray(2); getLocationOnScreen(l); return l[0] + width * f }
    fun screenY(f: Float): Float { val l = IntArray(2); getLocationOnScreen(l); return l[1] + height * f }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = rec
        r.maxPointers = maxOf(r.maxPointers, e.pointerCount)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { r.downs++; r.pressStart = e.eventTime; r.path.add(PointF(e.rawX, e.rawY)); r.pathT.add(e.eventTime); r.lastX = e.rawX; r.lastY = e.rawY; r.firstMoveAt = 0; r.lastMoveAt = 0 }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount >= 2) r.two(e)
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount >= 2) r.two(e)
                val moved = hypot((e.rawX - r.lastX).toDouble(), (e.rawY - r.lastY).toDouble()) > 1.5
                if (moved) { if (r.firstMoveAt == 0L) r.firstMoveAt = e.eventTime; r.lastMoveAt = e.eventTime; r.lastX = e.rawX; r.lastY = e.rawY }
                r.path.add(PointF(e.rawX, e.rawY)); r.pathT.add(e.eventTime)
            }
            MotionEvent.ACTION_UP -> {
                r.ups++; val press = e.eventTime - r.pressStart; r.longest = maxOf(r.longest, press)
                if (r.firstMoveAt > 0) {
                    r.holdStart = r.firstMoveAt - r.pressStart
                    // 2.32.45: the end hold = time the finger stayed within PadHold.END_TOL_PX of the UP point (§135's 1 px / 16 ms wiggle is a hold)
                    r.holdEnd = PadHold.endHold(r.pathT.toLongArray(), DoubleArray(r.path.size) { r.path[it].x.toDouble() }, DoubleArray(r.path.size) { r.path[it].y.toDouble() },
                        e.eventTime, e.rawX.toDouble(), e.rawY.toDouble())
                }
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) { super.onDraw(c); val l = IntArray(2); getLocationOnScreen(l); for (p in rec.path) c.drawCircle(p.x - l[0], p.y - l[1], 3f, paint) }
}
