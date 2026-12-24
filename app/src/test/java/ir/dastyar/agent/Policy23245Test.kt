package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.45 §143: the cloud STT input is the owner's part of the §109 kept range only (OwnerTrack.sttSpan, table tests). */
class Policy23245Test {
    private val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
    private fun src(name: String) = java.io.File(root, name).readText()

    /** "1500:0.54O 2000:0.67O ..." → marks */
    private fun marks(s: String): List<OwnerTrack.Mark> = s.trim().split(Regex("\\s+")).map { t ->
        val (e, r) = t.split(':')
        val seg = when (r.last()) { 'O' -> OwnerTrack.Seg.OWNER; 'A' -> OwnerTrack.Seg.ABSENT; else -> OwnerTrack.Seg.UNSURE }
        OwnerTrack.Mark(e.toLong(), r.dropLast(1).toDouble(), seg)
    }

    @Test fun api30_owner_bg_lock1() {
        // run 51566923607 API 30 owner_bg_lock1 (SttDump): §109 kept 0–5500, the owner's speech ended at 3.69 s
        val m = marks("1500:0.54O 2000:0.67O 2500:0.49O 3000:0.24A 3500:0.38U 4000:0.35U 4500:0.47O 5000:0.48O 5500:0.44U 6000:0.12A 6500:0.06A 7000:0.02A")
        val keep = 0L to 5500L
        assertEquals(OwnerTrack.D.OWNER_ENDED, OwnerTrack.decide(m, false).d)
        assertEquals(keep, OwnerTrack.decide(m, false).let { it.keepFromMs to it.keepToMs })
        val s = OwnerTrack.sttSpan(m, keep)
        assertEquals(0L to 5300L, s)
        assertTrue("never cuts the owner's command (ended 3690 ms) nor the 300 ms pad", s.second >= 3690 + 300)
        assertTrue("trailing U window dropped from STT", s.second < keep.second)
        // a known later owner end only moves the end later
        assertEquals(0L to 5400L, OwnerTrack.sttSpan(m, keep, ownerEndMs = 5100))
        assertEquals(0L to 5300L, OwnerTrack.sttSpan(m, keep, ownerEndMs = 3690))
    }

    @Test fun table() {
        data class Row(val name: String, val marks: String, val keep: Pair<Long, Long>, val want: Pair<Long, Long>)
        val rows = listOf(
            // A/U stretch after the last owner window ⇒ end = last O end + 300
            Row("tail of others", "1500:0.60O 2000:0.62O 2500:0.30A 3000:0.36U 3500:0.31A 4000:0.38U", 0L to 4000L, 0L to 2300L),
            // the kept range ends on an owner window ⇒ nothing to trim
            Row("ends on owner", "1500:0.60O 2000:0.30A 2500:0.55O", 0L to 2500L, 0L to 2500L),
            // no owner window ⇒ unsure ⇒ whole keep
            Row("no owner", "1500:0.30A 2000:0.40U 2500:0.36U", 0L to 2500L, 0L to 2500L),
            // pad would reach the kept end ⇒ whole keep
            Row("pad reaches end", "1500:0.60O 2000:0.62O 2200:0.40U", 0L to 2200L, 0L to 2200L),
            // kept range starts later (others first): start untouched; the result must keep ≥ STT_MIN_MS
            Row("late start", "1500:0.20A 2000:0.20A 2500:0.25A 3000:0.60O 3500:0.62O 4000:0.40U 4500:0.38U", 1500L to 4500L, 1500L to 3800L),
            // too short after the cut ⇒ whole keep
            Row("too short", "1500:0.60O 2000:0.40U 2500:0.38U 3000:0.35U", 1000L to 3000L, 1000L to 3000L),
            // windows outside the kept range are ignored (the gone tail after 3000)
            Row("gone tail outside keep", "1500:0.60O 2000:0.61O 2500:0.40U 3000:0.39U 3500:0.10A 4000:0.08A 4500:0.05A", 0L to 3000L, 0L to 2300L),
            // unknown kept range ⇒ as given
            Row("bad keep", "1500:0.60O 2000:0.40U", 0L to -1L, 0L to -1L),
        )
        for (r in rows) assertEquals(r.name, r.want, OwnerTrack.sttSpan(marks(r.marks), r.keep))
    }

    @Test fun empty_marks_keep_whole() {
        assertEquals(0L to 4000L, OwnerTrack.sttSpan(emptyList(), 0L to 4000L))
    }

    @Test fun wired_stt_only() {
        val ac = src("AudioCapture.kt")
        assertTrue(ac.contains("OwnerTrack.sttSpan(marks, k)") && ac.contains("it.sttPcm = sttOut"))
        // the voice check keeps the kept range: Result.pcm is still pcmOut
        assertTrue(ac.contains("Result(pcmOut, voicedMs"))
        val svc = src("AgentService.kt")
        assertTrue(svc.contains("sttInContext(heard.forStt,") && svc.contains("transcribeSecond(AudioCapture.wavForStt(heard.forStt)"))
    }

    // ───────── hands-e2e drag-path-holds: end dwell measured from the end point (PadHold)

    @Test fun end_hold_counts_wiggle_as_hold() {
        // a move along x to (500, 800), then §135's end-hold wiggle (GesturePlan.holdWiggle, 300 ms), then UP on its last point
        val end = GesturePlan.Pt(500f, 800f)
        val wig = GesturePlan.holdWiggle(end, GesturePlan.Pt(150f, 800f), 300)
        val t = ArrayList<Long>(); val x = ArrayList<Double>(); val y = ArrayList<Double>()
        var now = 1000L
        for (i in 0 until 40) { t.add(now); x.add(150.0 + i * 350.0 / 40); y.add(800.0); now += 16 }   // the move (≈ 8.75 px per sample)
        val arrive = now
        for (p in wig) { t.add(now); x.add(p.x.toDouble()); y.add(p.y.toDouble()); now += 16 }
        val up = now - 16
        val last = wig.last()
        val h = PadHold.endHold(t.toLongArray(), x.toDoubleArray(), y.toDoubleArray(), up, last.x.toDouble(), last.y.toDouble())
        assertTrue("wiggle counted as hold: $h ms", h >= 200)
        assertEquals(up - arrive, h)
        // the old rule (time since the last step > 1.5 px) on the same samples with the injector's half-pixel interpolation: ≈ 0
        val xi = x.toDoubleArray().also { a -> for (i in 40 until a.size) a[i] = if ((i - 40) % 2 == 0) end.x - 0.6 else end.x + 1.2 }
        var lastMove = t[0]; var lx = xi[0]
        for (i in 1 until t.size) if (Math.abs(xi[i] - lx) > 1.5) { lastMove = t[i]; lx = xi[i] }
        assertTrue("old rule read the wiggle as motion", up - lastMove < 200)
        assertTrue(PadHold.endHold(t.toLongArray(), xi, y.toDoubleArray(), up, xi.last(), 800.0) >= 200)
    }

    @Test fun end_hold_real_motion_is_not_hold() {
        // still moving 3 px per sample up to the UP ⇒ no hold; a hold of only 100 ms ⇒ 100
        val t = LongArray(30) { 1000L + it * 16 }; val x = DoubleArray(30) { 100.0 + it * 3 }; val y = DoubleArray(30) { 50.0 }
        assertEquals(0L, PadHold.endHold(t, x, y, t.last(), x.last(), 50.0))
        val t2 = LongArray(40) { 1000L + it * 10 }; val x2 = DoubleArray(40) { if (it < 30) 100.0 + it * 5 else 245.0 + (it % 2) }
        assertEquals(t2.last() - t2[29], PadHold.endHold(t2, x2, DoubleArray(40) { 0.0 }, t2.last(), x2.last(), 0.0))
        assertTrue(PadHold.endHold(t2, x2, DoubleArray(40) { 0.0 }, t2.last(), x2.last(), 0.0) < 200)
    }

    @Test fun drag_check_uses_end_point_hold() {
        val hp = src("HandsProbe.kt")
        assertTrue(hp.contains("r.holdEnd = PadHold.endHold(") && hp.contains("r.holdEnd >= 200"))
    }
}
