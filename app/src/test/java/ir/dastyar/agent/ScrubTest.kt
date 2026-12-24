package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sign

/** 2.32.41 §135: slider / timeline target math and the closed scrub loop — table tests. */
class ScrubTest {

    @Test fun timeParseTable() {
        listOf(
            "7" to 7.0, "7.5" to 7.5, "0:07" to 7.0, "00:07.25" to 7.25, "1:02:03" to 3723.0, "۰۰:۱۲٫۵" to 12.5, "12s" to 12.0, " 3 " to 3.0,
        ).forEach { (s, want) -> assertEquals(s, want, TimeText.parse(s)!!, 1e-9) }
        listOf("", "abc", "1:", ":5", "1:75", "1.2.3", "00:07:61", "1:2:3:4").forEach { assertNull(it, TimeText.parse(it)) }
        assertTrue(TimeText.isClock("00:03")); assertFalse(TimeText.isClock("3")); assertFalse(TimeText.isClock("Export"))
    }

    @Test fun clockReadTable() {
        data class C(val labels: List<String>, val cur: Double?, val total: Double?)
        listOf(
            C(listOf("Export", "00:03 / 00:14", "AI UHD"), 3.0, 14.0),            // CapCut convention
            C(listOf("0:07.2", "Split"), 7.2, null),                             // a bare clock
            C(listOf("۰۰:۰۵ / ۰۰:۲۰"), 5.0, 20.0),                               // Persian digits
            C(listOf("1/2", "page 3 / 9"), null, null),                          // fractions that are not clocks
            C(listOf("00:20 / 00:14", "00:04"), 4.0, null),                      // current > total is not a clock pair
            C(listOf("Save", "Done"), null, null),
        ).forEach { c ->
            val r = TimeText.read(c.labels)
            if (c.cur == null) assertNull("$c", r) else { assertEquals("$c", c.cur, r!!.first, 1e-9); assertEquals("$c", c.total, r.second) }
        }
    }

    @Test fun sliderTargetTable() {
        data class C(val raw: String, val min: Double, val max: Double, val frac: Double, val value: Double)
        listOf(
            C("35%", 0.0, 100.0, 0.35, 35.0), C("۳۵٪", 0.0, 200.0, 0.35, 70.0), C("25", 0.0, 100.0, 0.25, 25.0),
            C("150%", 0.0, 10.0, 1.0, 10.0), C("-4", 0.0, 10.0, 0.0, 0.0), C("0:07.5", 0.0, 15.0, 0.5, 7.5), C("0.4", 0.0, 1.0, 0.4, 0.4),
        ).forEach { c ->
            val t = SliderMath.parseTarget(c.raw)!!
            assertEquals("${c.raw} frac", c.frac, SliderMath.fraction(t, c.min, c.max), 1e-9)
            assertEquals("${c.raw} value", c.value, SliderMath.value(t, c.min, c.max), 1e-9)
        }
        assertNull(SliderMath.parseTarget("loud"))
    }

    @Test fun thumbXTable() {
        // track 100..1100, pad 20 → usable 120..1080
        listOf(Triple(0.0, false, 120f), Triple(1.0, false, 1080f), Triple(0.5, false, 600f), Triple(0.25, true, 840f), Triple(2.0, false, 1080f))
            .forEach { (f, rtl, want) -> assertEquals("$f rtl=$rtl", want, SliderMath.xFor(f, 100f, 1100f, 20f, rtl), 0.01f) }
        assertEquals(8f, SliderMath.pad(1000f, 4f), 0.01f); assertEquals(30f, SliderMath.pad(1000f, 60f), 0.01f); assertEquals(10f, SliderMath.pad(100f, 60f), 0.01f)
        assertEquals(1.0, SliderMath.tolerance(0.0, 100.0, true), 1e-9); assertEquals(0.5, SliderMath.tolerance(0.0, 10.0, true), 1e-9)
        assertTrue(SliderMath.wrongWay(50.0, 40.0, 70.0)); assertFalse(SliderMath.wrongWay(50.0, 60.0, 70.0)); assertFalse(SliderMath.wrongWay(50.0, 50.0, 70.0))
    }

    @Test fun calibrationTextRoundTrip() {
        val t = TimelineMath.calibrationText(-0.006349, 21.4f)
        assertEquals(-0.006349, TimelineMath.parseCalibration(t)!!, 1e-9)
        assertEquals(21f, TimelineMath.parseBias(t), 0.01f)
        assertNull(TimelineMath.parseCalibration("spp=0;b=3")); assertNull(TimelineMath.parseCalibration("x"))
        assertEquals(0f, TimelineMath.parseBias("spp=0.1"), 0.01f)
    }

    /**
     * A simulated editor timeline: finger px → strip px minus the touch slop (ScrollView eats [slop] px at the start of each drag), clock =
     * strip px × [spp]; a finger move ≤ slop does nothing. The loop (calibration drag, fingerFor, observe) must land within tolerance.
     */
    private class Strip(val spp: Double, val slop: Float, var t: Double, val total: Double = 20.0) {
        fun drag(f: Float) { val c = if (abs(f) <= slop) 0f else f - sign(f) * slop; t = (t + c * spp).coerceIn(0.0, total) }
    }

    private fun loop(strip: Strip, want: Double, tol: Double, width: Float, start: TimelineMath.Model? = null): Pair<Double, Int> {
        var m = start ?: TimelineMath.Model(0.0)
        var drags = 0
        val maxDrag = TimelineMath.maxDrag(0f, width)
        fun move(f: Float) { drags++; val t0 = strip.t; strip.drag(f); m = TimelineMath.observe(m, f, t0, strip.t) }
        if (m.spp == 0.0) move(TimelineMath.calibrationDx(width, null, strip.t, want))
        while (abs(strip.t - want) > tol && drags < TimelineMath.MAX_DRAGS) {
            val f = TimelineMath.fingerFor(m, want - strip.t)
            if (f == 0f) break
            move(f.coerceIn(-maxDrag, maxDrag))
        }
        return strip.t to drags
    }

    @Test fun scrubLoopConvergesTable() {
        data class C(val spp: Double, val slop: Float, val t0: Double, val want: Double, val tol: Double)
        listOf(
            C(-1 / 157.5, 21f, 3.0, 12.5, 0.05),     // the emulator probe: 60 dp/s at 2.625 density, LTR (finger left = later), 8 dp slop
            C(-1 / 157.5, 21f, 12.5, 4.0, 0.05),     // back to an earlier time
            C(1 / 80.0, 0f, 10.0, 2.25, 0.05),       // RTL-like strip with no slop (custom timeline)
            C(-1 / 400.0, 30f, 0.0, 1.0, 1.0 / 30),  // zoomed in: one frame tolerance
            C(-1 / 40.0, 16f, 0.0, 14.0, 0.5),       // zoomed out, clock without fraction (±0.5 s)
        ).forEach { c ->
            val s = Strip(c.spp, c.slop, c.t0)
            val (at, drags) = loop(s, c.want, c.tol, 1080f)
            assertTrue("$c → at $at in $drags drags", abs(at - c.want) <= c.tol)
            assertTrue("$c drags $drags", drags <= TimelineMath.MAX_DRAGS)
        }
    }

    @Test fun rememberedCalibrationSkipsTheCalibrationDrag() {
        val s = Strip(-1 / 157.5, 21f, 12.5)
        val (at, drags) = loop(s, 4.0, 0.05, 1080f, TimelineMath.Model(-1 / 157.5, 21f))
        assertTrue("at $at", abs(at - 4.0) <= 0.05)
        assertTrue("drags $drags", drags <= 3)
        // a remembered calibration from another zoom (or the wrong sign) is corrected by what the moves show
        val s2 = Strip(-1 / 157.5, 21f, 3.0)
        val (at2, _) = loop(s2, 9.0, 0.05, 1080f, TimelineMath.Model(1 / 50.0, 0f))
        assertTrue("stale calibration corrected: at $at2", abs(at2 - 9.0) <= 0.05)
    }

    @Test fun nothingMovedRaisesTheSlop() {
        val m = TimelineMath.observe(TimelineMath.Model(-0.01, 5f), -12f, 3.0, 3.0)
        assertEquals(16f, m.bias, 0.01f)
        assertEquals(0f, TimelineMath.fingerFor(TimelineMath.Model(0.0), 3.0), 0f)
        assertEquals(TimelineMath.MAX_BIAS_PX, TimelineMath.observe(TimelineMath.Model(-0.01, 70f), 200f, 1.0, 1.0).bias, 0.01f)
    }

    @Test fun dragGeometry() {
        assertEquals(907.2f, TimelineMath.maxDrag(0f, 1080f), 0.1f)
        assertEquals(1080f - 86.4f, TimelineMath.startX(-300f, 0f, 1080f), 0.1f)
        assertEquals(86.4f, TimelineMath.startX(300f, 0f, 1080f), 0.1f)
        assertEquals(-270f, TimelineMath.calibrationDx(1080f, null, 3.0, 12.5), 0.01f)
        assertEquals(0.5, TimelineMath.tolerance(false), 1e-9); assertEquals(0.05, TimelineMath.tolerance(true), 1e-9)
    }

    /** 2.32.43: the clock is taken only once two consecutive reads agree */
    @Test fun clockSettleTable() {
        data class Row(val name: String, val reads: List<Double?>, val done: Boolean, val value: Double?)
        val rows = listOf(
            Row("one read: not yet", listOf(3.0), false, 3.0),
            Row("two equal", listOf(3.0, 3.0), true, 3.0),
            Row("still moving", listOf(3.0, 4.2), false, 4.2),
            Row("moving then settled", listOf(3.0, 4.2, 4.5, 4.5), true, 4.5),
            Row("within 1 ms", listOf(4.5, 4.5004), true, 4.5004),
            Row("clock lost once", listOf(4.5, null), false, 4.5),
            Row("no clock twice", listOf(null, null), true, null),
        )
        for (r in rows) {
            val st = TimelineMath.settled(r.reads)
            assertEquals(r.name, r.done, st.done)
            assertEquals(r.name, r.value, st.value)
        }
    }
}
