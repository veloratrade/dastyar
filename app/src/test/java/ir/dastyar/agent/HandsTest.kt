package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** 2.32.41 §134 / §139: universal gesture planning (pure) — table tests. */
class HandsTest {
    private val w = 1080; private val h = 2400
    private fun pt(x: Float, y: Float) = GesturePlan.Pt(x, y)

    @Test fun modelScaleToPixelsIsClampedInsideTheScreen() {
        listOf(Triple(0, w, 1f), Triple(1000, w, (w - 2).toFloat()), Triple(500, w, 540f), Triple(-50, h, 1f), Triple(2000, h, (h - 2).toFloat()), Triple(250, h, 600f))
            .forEach { (v, size, want) -> assertEquals("px($v,$size)", want, GesturePlan.px(v, size), 0.01f) }
    }

    @Test fun pathOfDropsOddTailAndDuplicatesAndCaps() {
        assertEquals(2, GesturePlan.pathOf(listOf(100, 100, 100, 100, 900, 900, 7), w, h).size)   // duplicate + odd tail
        assertEquals(GesturePlan.MAX_POINTS, GesturePlan.pathOf(List(200) { it * 5 }, w, h).size)
        assertTrue(GesturePlan.pathOf(listOf(10), w, h).isEmpty())
    }

    @Test fun tapTable() {
        data class C(val count: Int, val hold: Long, val strokes: Int, val dur: Long, val secondStart: Long?)
        listOf(
            C(1, 0, 1, GesturePlan.TAP_MS, null),
            C(2, 0, 2, GesturePlan.TAP_MS, GesturePlan.TAP_MS + GesturePlan.MULTI_TAP_GAP_MS),
            C(3, 0, 3, GesturePlan.TAP_MS, GesturePlan.TAP_MS + GesturePlan.MULTI_TAP_GAP_MS),
            C(9, 0, 3, GesturePlan.TAP_MS, GesturePlan.TAP_MS + GesturePlan.MULTI_TAP_GAP_MS),   // capped at 3
            C(1, 1200, 1, 1200, null),
            C(1, 99_000, 1, GesturePlan.MAX_HOLD_MS, null),
        ).forEach { c ->
            val p = GesturePlan.tap(pt(10f, 10f), c.count, c.hold)
            assertEquals(1, p.phases.size)
            val s = p.phases[0].strokes
            assertEquals("$c strokes", c.strokes, s.size)
            assertEquals("$c dur", c.dur, s[0].durMs)
            c.secondStart?.let { assertEquals("$c start", it, s[1].startMs) }
            assertTrue(s.all { it.points.size == 1 && !it.willContinue })
        }
    }

    @Test fun dragWithHoldsIsOneFingerThatNeverLifts() {
        val pts = listOf(pt(100f, 100f), pt(100f, 900f), pt(900f, 900f))
        val p = GesturePlan.drag(pts, speed = GesturePlan.Speed.SLOW, holdStartMs = 500, holdEndMs = 300)
        assertEquals(3, p.phases.size)
        val (hold, move, end) = p.phases.map { it.strokes.single() }
        // the hold wiggles 1 px every injector sample up to its end (the injector emits events only on a whole-pixel change)
        assertTrue(hold.willContinue && !hold.continues && hold.points[0] == pts.first() && hold.durMs == 500L)
        assertEquals(34, hold.points.size) // ceil(500/16) = 32 legs → 33 (odd) → 34 points
        assertTrue(hold.points.zipWithNext().all { (u, v) -> hypot((v.x - u.x).toDouble(), (v.y - u.y).toDouble()) == 1.0 })
        assertEquals(pt(100f, 101f), hold.points.last()) // 1 px toward (100,900), on the main axis
        assertTrue(move.continues && move.willContinue && move.points.drop(1) == pts.drop(1) && move.points[0] == hold.points.last())
        // §135 (2.32.44): the end hold is a still finger the injector keeps reporting (1 px legs back toward the path), never a single silent point
        assertTrue(end.continues && !end.willContinue && end.points.first() == pts.last() && end.durMs == 300L)
        assertTrue(end.points.size >= 300 / GesturePlan.INJECT_SAMPLE_MS.toInt() && end.points.all { abs(it.x - pts.last().x) + abs(it.y - pts.last().y) <= 1f })
        // slow speed: 1600 px at 0.45 px/ms ≈ 3556 ms
        assertEquals(3556.0, move.durMs.toDouble(), 2.0)
        // fractional start: snapped to whole pixels (the injector rounds), so every leg really changes the rounded position
        val w = GesturePlan.holdWiggle(pt(100.6f, 200.4f), pt(50f, 199f), 80)
        assertEquals(listOf(pt(101f, 200f), pt(100f, 200f), pt(101f, 200f), pt(100f, 200f), pt(101f, 200f), pt(100f, 200f)), w) // ceil(80/16) = 5 legs
        // each continued phase starts where the previous ended (continueStroke requirement)
        assertEquals(hold.points.last(), move.points.first()); assertEquals(move.points.last(), end.points.first())
    }

    @Test fun dragTimingTable() {
        data class C(val len: Float, val dur: Long?, val speed: GesturePlan.Speed?, val want: Long)
        listOf(
            C(1000f, null, null, 714),                       // normal 1.4 px/ms
            C(1000f, null, GesturePlan.Speed.FAST, 286),
            C(1000f, 2000, GesturePlan.Speed.FAST, 2000),    // explicit duration wins
            C(5f, null, null, GesturePlan.MIN_MOVE_MS),
            C(100_000f, null, GesturePlan.Speed.SLOW, GesturePlan.MAX_MOVE_MS),
        ).forEach { c -> assertEquals("$c", c.want, GesturePlan.moveMs(c.len, c.dur, c.speed)) }
    }

    @Test fun dragWithoutHoldsIsOnePhaseAndTotalStaysUnderThePlatformLimit() {
        val p = GesturePlan.drag(listOf(pt(0f, 0f), pt(10f, 0f)))
        assertEquals(1, p.phases.size); assertFalse(p.phases[0].strokes[0].willContinue); assertFalse(p.phases[0].strokes[0].continues)
        val long = GesturePlan.drag(listOf(pt(0f, 0f), pt(1000f, 0f)), durationMs = 50_000, holdStartMs = 10_000, holdEndMs = 10_000)
        assertTrue("total ${long.totalMs}", long.totalMs <= GesturePlan.MAX_TOTAL_MS)
    }

    private fun span(p: GesturePlan.Plan, i: Int): Float {
        val (a, b) = p.phases[0].strokes
        return hypot((a.points[i].x - b.points[i].x).toDouble(), (a.points[i].y - b.points[i].y).toDouble()).toFloat()
    }

    @Test fun pinchTable() {
        data class C(val c: GesturePlan.Pt, val span: Float, val scale: Float, val rot: Float, val wantRatio: Float, val tol: Float)
        listOf(
            C(pt(540f, 1200f), 300f, 2f, 0f, 2f, 0.01f),          // spread ×2
            C(pt(540f, 1200f), 600f, 0.5f, 0f, 0.5f, 0.01f),      // pinch ×0.5
            C(pt(540f, 1200f), 400f, 1f, 90f, 1f, 0.01f),         // rotate only
            C(pt(100f, 1200f), 300f, 4f, 0f, 1f, 0.01f),            // near the left edge: both radii capped at 99 px, fingers stay on screen
            C(pt(540f, 1200f), 60f, 0.1f, 0f, GesturePlan.MIN_FINGER_GAP_PX / 60f, 0.05f), // never closer than the finger gap
        ).forEach { c ->
            val p = GesturePlan.pinch(c.c, c.span, c.scale, c.rot, 400, w, h)
            val s0 = span(p, 0); val s1 = span(p, p.phases[0].strokes[0].points.lastIndex)
            assertEquals("$c ratio (s0=$s0 s1=$s1)", c.wantRatio, s1 / s0, c.tol + 0.02f)
            for (st in p.phases[0].strokes) for (q in st.points) assertTrue("$c on screen $q", q.x in 1f..(w - 2f) && q.y in 1f..(h - 2f))
            assertTrue("$c min gap", s1 >= GesturePlan.MIN_FINGER_GAP_PX - 0.5f)
        }
    }

    @Test fun rotationTurnsTheFingerAxis() {
        val p = GesturePlan.pinch(pt(540f, 1200f), 400f, 1f, 90f, 400, w, h)
        val a = p.phases[0].strokes[0].points
        // starts horizontal (angle 0) and ends vertical
        assertEquals(1200f, a.first().y, 0.5f); assertEquals(540f, a.last().x, 0.5f)
        assertEquals(GesturePlan.PINCH_STEPS + 1, a.size)
        assertTrue(GesturePlan.touchedPoints(p).size == 2 * (GesturePlan.PINCH_STEPS + 1))
    }

    @Test fun multiShareIdsAndMime() {
        assertEquals(listOf("f1", "f2", "f3"), FileShareMany.ids("f1, f2،f3 f1"))
        assertEquals(listOf("f7"), FileShareMany.ids(" f7 "))
        assertEquals(FileShareMany.MAX, FileShareMany.ids((1..50).joinToString(",") { "f$it" }).size)
        listOf(
            listOf("video/mp4", "video/mp4") to "video/mp4",
            listOf("video/mp4", "video/quicktime") to "video/*",
            listOf("image/jpeg", "video/mp4") to "*/*",
            listOf("audio/mpeg") to "audio/mpeg",
            listOf("", "video/mp4") to "*/*",
        ).forEach { (types, want) -> assertEquals("$types", want, FileShareMany.mime(types)) }
    }

    /** the tools the model sees and the code that runs them stay one set (no per-app tool slipped in) */
    @Test fun universalToolsAreDeclaredAndHandled() {
        val names = (0 until Tools.declarations.length()).map { Tools.declarations.getJSONObject(it).getString("name") }.toSet()
        for (t in listOf("pinch", "set_value", "find_beats", "app_memory")) assertTrue(t, t in names)
        assertFalse("no app-specific tool", names.any { it.contains("capcut") || it.contains("inshot") })
        val swipe = (0 until Tools.declarations.length()).map { Tools.declarations.getJSONObject(it) }.first { it.getString("name") == "swipe" }
        val req = swipe.getJSONObject("parameters").getJSONArray("required").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(listOf("description", "risk"), req)   // path / from_index→to_index / x1..y2 are alternatives
        assertTrue(Tools.HANDS_RULE.contains("set_value") && Tools.HANDS_RULE.contains("find_beats") && Tools.HANDS_RULE.contains("app_memory"))
        val tools = java.io.File(listOf("src/main/java/ir/dastyar/agent", "app/src/main/java/ir/dastyar/agent").first { java.io.File(it).isDirectory }, "Tools.kt").readText()
        assertTrue("task prompt carries the hands rule", tools.contains("\$DOWNLOAD_RULE\n\$HANDS_RULE"))
        assertFalse("hands are screen tools, not quick-route tools", Tools.QUICK_TOOLS.any { it in setOf("pinch", "set_value", "find_beats", "app_memory") })
    }
}
