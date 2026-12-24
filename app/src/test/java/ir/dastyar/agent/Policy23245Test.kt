package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.45 §143: the cloud STT input is the owner's part of the §109 kept range only (OwnerTrack.sttSpan, table tests). */
class Policy23245Test {
    private val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
    private fun src(name: String) = java.io.File(root, name).readText()

    /** "1500:0.54O 2000:0.67O/3000 ..." → marks (optional "/level" = the window's p75 RMS; none = unknown) */
    private fun marks(s: String): List<OwnerTrack.Mark> = s.trim().split(Regex("\\s+")).map { t ->
        val (e, rl) = t.split(':')
        val r = rl.substringBefore('/')
        val lvl = if ('/' in rl) rl.substringAfter('/').toDouble() else Double.NaN
        val seg = when (r.last()) { 'O' -> OwnerTrack.Seg.OWNER; 'A' -> OwnerTrack.Seg.ABSENT; else -> OwnerTrack.Seg.UNSURE }
        OwnerTrack.Mark(e.toLong(), r.dropLast(1).toDouble(), seg, lvl)
    }

    /** 16 kHz pcm from (untilMs, constant amplitude) parts: a 20 ms frame's RMS = its amplitude */
    private fun pcm(vararg parts: Pair<Long, Int>): ShortArray {
        val out = ArrayList<Short>(); var t = 0L
        for ((until, a) in parts) { while (t < until) { repeat(16) { out.add(a.toShort()) }; t++ } }
        return out.toShortArray()
    }

    @Test fun api30_owner_bg_lock1() {
        // run 51566923607 API 30 owner_bg_lock1 (SttDump): §109 kept 0–5500, the owner's speech ended at 3.69 s
        // levels: §109 decide() needs them (no level ⇒ never «gone» ⇒ CONTINUE — the CI failure of run 51688285838); owner 3000, the
        // other voice inside the kept part 2500 (> 0.71 × 3000 = 2130 ⇒ not gone), the gone tail 100–300
        val m = marks("1500:0.54O/3000 2000:0.67O/3000 2500:0.49O/3000 3000:0.24A/2500 3500:0.38U/2500 4000:0.35U/2500 4500:0.47O/3000 5000:0.48O/3000 5500:0.44U/2500 6000:0.12A/300 6500:0.06A/200 7000:0.02A/100")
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

    // ───────── energy end rule (an3.py «E0.35/300»): end = min(window end, max(lastO − 1000, energyEnd + 300)); owner level 3000 ⇒ bar 1050

    @Test fun energy_api30_a30b() {
        // gemclips api30_a30b: keep 0–5500, last OWNER window 5000, owner end 4520 (capture time); window rule 5300
        val m = marks("1500:0.54O/3000 2000:0.67O/3000 2500:0.49O/3000 3000:0.24A/2500 3500:0.38U/2500 4000:0.35U/2500 4500:0.47O/3000 5000:0.48O/3000 5500:0.44U/2500 6000:0.12A/300 6500:0.06A/200 7000:0.02A/100")
        val keep = 0L to 5500L
        assertEquals(3000.0, OwnerTrack.ownerLevel(m), 0.0)
        // the other voice after the owner is quiet (800 < 1050): energyEnd 4520 ⇒ max(4000, 4820) = 4820 < 5300
        val quiet = pcm(4520L to 3000, 5500L to 800, 7000L to 100)
        assertEquals(4520L, OwnerTrack.energyEnd(quiet, keep, 3000.0))
        val s = OwnerTrack.sttSpan(m, keep, pcm = quiet)
        assertEquals(0L to 4820L, s)
        assertTrue("never before the owner's end 4520", s.second >= 4520)
        // the other voice is loud (1200 ≥ 1050, as in the real a30b): energyEnd 5500 ⇒ max(4000, 5800) = 5800 ⇒ the window end 5300 (offline 5300)
        val loud = pcm(4520L to 3000, 5500L to 1200, 7000L to 100)
        assertEquals(5500L, OwnerTrack.energyEnd(loud, keep, 3000.0))
        assertEquals(0L to 5300L, OwnerTrack.sttSpan(m, keep, pcm = loud))
        // a known later owner end still only moves the end later: window end max(5300, 5100 + 300) = 5400, energy 4820 ⇒ back to 5400
        assertEquals(0L to 5400L, OwnerTrack.sttSpan(m, keep, ownerEndMs = 5100, pcm = quiet))
    }

    @Test fun energy_overlap_loud_not_cut() {
        // gemclips s109_overlap_loud: keep 0–3500, last OWNER window 2500, owner end 2698; window rule 2800 (offline every rule 2800)
        val m = marks("1500:0.60O/3000 2000:0.62O/3000 2500:0.58O/3000 3000:0.40U/2500 3500:0.38U/2400 4000:0.10A/200 4500:0.08A/150 5000:0.05A/100")
        val keep = 0L to 3500L
        // other voice loud over the owner's end: energyEnd 3500 ⇒ max(1500, 3800) ⇒ 2800
        assertEquals(0L to 2800L, OwnerTrack.sttSpan(m, keep, pcm = pcm(2700L to 3000, 3500L to 2500, 5000L to 100)))
        // other voice quiet: energyEnd 2700 ⇒ max(1500, 3000) ⇒ 2800
        val s = OwnerTrack.sttSpan(m, keep, pcm = pcm(2700L to 3000, 3500L to 500, 5000L to 100))
        assertEquals(0L to 2800L, s)
        assertTrue("owner end 2698 kept", s.second >= 2698)
        // the floor lastO − 1000: loud only to 1200 ⇒ max(1500, 1500) = 1500
        assertEquals(0L to 1500L, OwnerTrack.sttSpan(m, keep, pcm = pcm(1200L to 3000, 5000L to 100)))
    }

    @Test fun energy_ends_on_owner_and_start_untouched() {
        // kept range ends on an OWNER window (window rule = whole keep): owner loud to 3100 ⇒ max(2500, 3400) = 3400 < 3500
        val m = marks("1500:0.60O/3000 2000:0.30A/2500 2500:0.55O/3000 3000:0.57O/3000 3500:0.56O/3000")
        assertEquals(0L to 3400L, OwnerTrack.sttSpan(m, 0L to 3500L, pcm = pcm(3100L to 3000, 4000L to 100)))
        // late start: keep 1500–4500, window rule 1500–3800; owner loud 1500–3600 ⇒ max(2500, 3900) = 3900 ⇒ 3800; the start stays 1500
        val late = marks("1500:0.20A/400 2000:0.20A/400 2500:0.25A/400 3000:0.60O/3000 3500:0.62O/3000 4000:0.40U/2500 4500:0.38U/2500")
        assertEquals(1500L to 3800L, OwnerTrack.sttSpan(late, 1500L to 4500L, pcm = pcm(1500L to 400, 3600L to 3000, 4500L to 500)))
        // …owner loud only 1500–2900 ⇒ max(2500, 3200) = 3200; start still 1500
        assertEquals(1500L to 3200L, OwnerTrack.sttSpan(late, 1500L to 4500L, pcm = pcm(1500L to 400, 2900L to 3000, 4500L to 500)))
    }

    @Test fun energy_fallbacks() {
        val m = marks("1500:0.60O/3000 2000:0.62O/3000 2500:0.30A/2500 3000:0.36U/2500 3500:0.31A/2500 4000:0.38U/2500")
        val keep = 0L to 4000L
        // no frame ≥ 0.35 × owner level ⇒ the window rule (2000 + 300)
        assertEquals(-1L, OwnerTrack.energyEnd(pcm(4000L to 500), keep, 3000.0))
        assertEquals(0L to 2300L, OwnerTrack.sttSpan(m, keep, pcm = pcm(4000L to 500)))
        // unknown owner level (no levels in the marks) ⇒ the window rule
        assertEquals(0L to 2300L, OwnerTrack.sttSpan(marks("1500:0.60O 2000:0.62O 2500:0.30A 3000:0.36U 3500:0.31A 4000:0.38U"), keep, pcm = pcm(4000L to 3000)))
        // no OWNER window ⇒ whole keep
        assertEquals(keep, OwnerTrack.sttSpan(marks("1500:0.30A/2500 2000:0.40U/2500 4000:0.38U/2500"), keep, pcm = pcm(4000L to 3000)))
        // result < 1 s ⇒ whole keep: keep 1000–4000, window rule 1000–2300, owner loud to 1100 ⇒ max(1000, 1400) = 1400, 400 ms < 1000
        assertEquals(1000L to 4000L, OwnerTrack.sttSpan(m, 1000L to 4000L, pcm = pcm(1100L to 3000, 4000L to 500)))
        // bad keep ⇒ as given
        assertEquals(0L to -1L, OwnerTrack.sttSpan(m, 0L to -1L, pcm = pcm(4000L to 3000)))
    }

    @Test fun empty_marks_keep_whole() {
        assertEquals(0L to 4000L, OwnerTrack.sttSpan(emptyList(), 0L to 4000L))
    }

    @Test fun wired_stt_only() {
        val ac = src("AudioCapture.kt")
        assertTrue(ac.contains("OwnerTrack.sttSpan(marks, k, pcm = ReplayGuard.pcm16(pcmAll))") && ac.contains("it.sttPcm = sttOut"))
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
