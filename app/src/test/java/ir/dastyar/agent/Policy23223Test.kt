package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.32.23 (vc113): §109–§112 table tests (docs/specs/policy-rules.md). Window scores replay the phone log of 2026-12-22 20:16–20:18 and
 *  the synthetic CAM++ evidence (/workspace/work/ev/track.py, numbers in the §109 comment). */
class Policy23223Test {
    private val W = WakeMatcher.DEFAULT_PHRASE  // never a literal assistant name
    private val ACC = 0.45; private val REJ = 0.33  // the phone profile's bars (diag: accept=0.45 reject=0.33)

    /** owner windows at level [LOUD], the rest at [QUIET] (−9.5 dB, as the CI clip's other voice) unless [level] is given */
    private val LOUD = 2400.0; private val QUIET = 800.0
    private fun marks(startEndMs: Long, vararg scores: Double): List<OwnerTrack.Mark> =
        scores.mapIndexed { i, s -> OwnerTrack.Mark(startEndMs + i * OwnerTrack.HOP_MS, s, OwnerTrack.classify(s, ACC, REJ)!!, if (s >= ACC) LOUD else QUIET) }
    private fun leveled(vararg w: Triple<Long, Double, Double>): List<OwnerTrack.Mark> =
        w.map { (t, s, l) -> OwnerTrack.Mark(t, s, OwnerTrack.classify(s, ACC, REJ)!!, l) }

    /** §109: one window → OWNER / UNSURE / ABSENT */
    @Test fun ownerTrackClassify() {
        data class R(val name: String, val score: Double, val want: OwnerTrack.Seg?)
        listOf(
            R("phone owner command 0.49", 0.49, OwnerTrack.Seg.OWNER),
            R("exactly accept", 0.45, OwnerTrack.Seg.OWNER),
            R("between bars (§101 unsure)", 0.37, OwnerTrack.Seg.UNSURE),
            R("exactly reject is not «absent»", 0.33, OwnerTrack.Seg.UNSURE),
            R("phone background window 0.11", 0.11, OwnerTrack.Seg.ABSENT),
            R("CI مداحی whole window 0.32", 0.32, OwnerTrack.Seg.ABSENT),
            R("no vector", Double.NaN, null),
        ).forEach { assertEquals(it.name, it.want, OwnerTrack.classify(it.score, ACC, REJ)) }
    }

    /** §109: when the next window is scored */
    @Test fun ownerTrackDue() {
        data class R(val name: String, val audioMs: Long, val lastEnd: Long, val busy: Boolean, val want: Boolean)
        listOf(
            R("less audio than one window", 1400, -1, false, false),
            R("first full window", 1500, -1, false, true),
            R("hop not reached", 1900, 1500, false, false),
            R("hop reached", 2000, 1500, false, true),
            R("previous window still being scored", 2600, 1500, true, false),
        ).forEach { assertEquals(it.name, it.want, OwnerTrack.due(it.audioMs, it.lastEnd, it.busy)) }
    }

    /** §109: the decision over the windows so far */
    @Test fun ownerTrackDecide() {
        val C = OwnerTrack.D.CONTINUE; val E = OwnerTrack.D.OWNER_ENDED; val B = OwnerTrack.D.BACKGROUND
        data class R(val name: String, val m: List<OwnerTrack.Mark>, val level: Boolean, val want: OwnerTrack.D, val from: Long = 0, val to: Long = -1)
        listOf(
            // phone session 1 shape (20:16:26): owner command, then the room's voices for 12 s (energy EOS never fired)
            R("session 1: owner then 3 windows of other voices", marks(1500, 0.52, 0.55, 0.48, 0.21, 0.15, 0.12), false, E, 0, 2500),
            R("session 1: only 2 windows without the owner yet", marks(1500, 0.52, 0.55, 0.48, 0.21, 0.15), false, C),
            // phone session 2 shape (20:17:35): owner early, others later, §83 level flagged it; 2.32.22 threw it all away (0.11 on 3 s)
            R("session 2: level background but the owner was heard → owner ended, not background", marks(1500, 0.50, 0.47, 0.40, 0.11, 0.10, 0.12), true, E, 0, 2500),
            R("session 2: owner heard, others now, only 1 absent → keep listening (never «background»)", marks(1500, 0.50, 0.47, 0.40, 0.11), true, C),
            // synthetic evidence track.py g=0.35: owner command ends 3.91 s, windows end 1.8 … 5.3 s
            R("synthetic command + other voice −9 dB", listOf(1800 to 0.61, 2300 to 0.64, 2800 to 0.50, 3300 to 0.54, 3800 to 0.65, 4300 to 0.65, 4800 to 0.26, 5300 to 0.16, 5800 to 0.16)
                .map { (t, s) -> OwnerTrack.Mark(t.toLong(), s, OwnerTrack.classify(s, ACC, REJ)!!, if (s >= ACC) LOUD else QUIET) }, false, E, 0, 4300),
            // run 51118257801 API 34: owner still speaking (level unchanged) while the mixed windows scored «absent» → never cut (2.32.23 first push cut at 1.5 s)
            R("API 34 replay: absent scores but the owner's level → keep listening", leveled(Triple(1500L, 0.53, 2400.0), Triple(2000L, 0.18, 2300.0), Triple(2500L, 0.15, 2500.0), Triple(3000L, 0.10, 2350.0)), false, C),
            R("API 34 replay, then the level falls → owner ended, cut after the last loud window", leveled(Triple(1500L, 0.53, 2400.0), Triple(2000L, 0.18, 2300.0), Triple(2500L, 0.15, 2500.0), Triple(3000L, 0.10, 2350.0), Triple(3500L, 0.12, 1100.0)), false, E, 0, 3000),
            // run 51118257801 API 30 (PASS): 2500:0.30A 3000:0.29A 3500:0.15A 4000:0.50O 4500:0.48O 5000:0.28A 5500:0.25A 6000:0.27A
            R("API 30 replay", leveled(Triple(2500L, 0.30, 2300.0), Triple(3000L, 0.29, 2400.0), Triple(3500L, 0.15, 2300.0), Triple(4000L, 0.50, 2400.0), Triple(4500L, 0.48, 2200.0),
                Triple(5000L, 0.28, 1500.0), Triple(5500L, 0.25, 1000.0), Triple(6000L, 0.27, 800.0)), false, E, 0, 5000),
            R("levels unknown → never cut on a guess", leveled(Triple(1500L, 0.55, Double.NaN), Triple(2000L, 0.10, Double.NaN), Triple(2500L, 0.10, Double.NaN), Triple(3000L, 0.10, Double.NaN)), false, C),
            R("level only −5 dB (other voice as loud as −5 dB) → keep listening", leveled(Triple(1500L, 0.55, 2400.0), Triple(2000L, 0.10, 1400.0), Triple(2500L, 0.10, 1400.0), Triple(3000L, 0.10, 1400.0)), false, C),
            R("music, level background, never the owner", marks(1500, 0.15, 0.16, 0.14, 0.17, 0.13), true, B),
            R("مداحی with one unsure window", marks(1500, 0.21, 0.36, 0.30, 0.25, 0.20), true, B),
            R("same windows without the §83 level → keep listening", marks(1500, 0.21, 0.36, 0.30, 0.25, 0.20), false, C),
            R("owner only unsure (real short windows) → never background", marks(1500, 0.40, 0.38, 0.41, 0.36, 0.30), true, C),
            R("unsure outnumber absent → keep listening", marks(1500, 0.40, 0.38, 0.30, 0.25, 0.39), true, C),
            R("one absent window is not enough for background", marks(1500, 0.40, 0.20), true, C),
            R("owner pause of 2 windows then owner again", marks(1500, 0.55, 0.20, 0.18, 0.52), false, C),
            R("owner + other at −3 dB: longest absent run 2 (evidence) → keep", marks(1500, 0.47, 0.25, 0.30, 0.38, 0.49, 0.20, 0.31, 0.46), false, C),
            R("others first (4 absent), then the owner, then gone → owner part only", marks(1500, 0.10, 0.12, 0.15, 0.11, 0.50, 0.58, 0.55, 0.20, 0.12, 0.14), false, E, 2000, 4500),
            R("others first (2 absent) → kept from the start", marks(1500, 0.10, 0.12, 0.50, 0.58, 0.20, 0.12, 0.14), false, E, 0, 3000),
            R("no windows yet", emptyList(), true, C),
        ).forEach {
            val d = OwnerTrack.decide(it.m, it.level)
            assertEquals(it.name, it.want, d.d)
            if (it.want == E) { assertEquals(it.name + " (from)", it.from, d.keepFromMs); assertEquals(it.name + " (to)", it.to, d.keepToMs) }
        }
    }

    /** §109: window level (p75 of 20 ms frame RMS) and the owner-level drop */
    @Test fun ownerTrackLevel() {
        val tone = ShortArray(24000) { (1000 * Math.sin(it * 0.3)).toInt().toShort() }   // RMS ≈ 707
        val half = ShortArray(24000) { if (it < 12000) 0 else (1000 * Math.sin(it * 0.3)).toInt().toShort() }
        assertEquals("steady tone", 707.0, OwnerTrack.level(tone), 15.0)
        assertEquals("p75 of half silence, half tone", 707.0, OwnerTrack.level(half), 15.0)
        assertEquals("silence", 0.0, OwnerTrack.level(ShortArray(24000)), 0.0)
        assertEquals("too short", true, OwnerTrack.level(ShortArray(100)).isNaN())
        data class R(val name: String, val m: List<OwnerTrack.Mark>, val want: Boolean)
        listOf(
            R("−9.5 dB below the owner", marks(1500, 0.5, 0.2), true),
            R("exactly half", leveled(Triple(1500L, 0.5, 2000.0), Triple(2000L, 0.2, 1000.0)), true),
            R("just above half", leveled(Triple(1500L, 0.5, 2000.0), Triple(2000L, 0.2, 1001.0)), false),
            R("median of the owner windows", leveled(Triple(1500L, 0.5, 4000.0), Triple(2000L, 0.6, 2000.0), Triple(2500L, 0.6, 1000.0), Triple(3000L, 0.2, 1000.0)), true),
            R("no owner window", marks(1500, 0.2, 0.2), false),
        ).forEach { assertEquals(it.name, it.want, OwnerTrack.levelDropped(it.m)) }
    }

    /** §110: agreement of two texts of the same audio */
    @Test fun sttAgree() {
        data class R(val name: String, val a: String, val b: String, val want: Boolean)
        listOf(
            R("phone 20:17:57: live persian vs cloud latin app name", "تلگراممو باز کن.", "Telegram باز کن", true),
            R("latin app name both sides", "Telegram باز کن", "telegram رو باز کن", true),
            R("same command, same app, different wording", "تلگرام رو برام باز کن", "اپ تلگرام باز کن لطفا", true),
            R("same command, different apps", "تلگرام رو باز کن", "واتساپ رو باز کن", false),
            R("same command, no app named (search terms differ)", "گوگل کن هوای تهران", "گوگل کن قیمت دلار امروز", false),
            R("second model garbage vs live", "تلگرام موباز کو؟", "تلگراممو باز کن.", true),  // letters 0.85: §102 judges it only after §110 kept the first
            R("command vs no command", "صبح بخیر", "ساعت چنده", false),
            R("name only on one side", W, "ساعت چنده", false),
            R("empty", "", "ساعت چنده", false),
        ).forEach { assertEquals(it.name, it.want, SttAgree.agrees(it.a, it.b, W)) }
        assertEquals("canonical", "تلگرام باز کن", SttAgree.canonical("Telegram باز کن"))
        assertEquals("app inside a word", setOf("org.telegram.messenger"), SttAgree.apps("تلگراممو باز کن"))
        assertEquals("short app names only whole («بله» is also «yes»)", emptySet<String>(), SttAgree.apps("بلهههه"))
    }

    /** §110 inside §102: the phone's Telegram turn now runs the command */
    @Test fun secondOpinionTelegramReplay() {
        val live = "تلگراممو باز کن."; val cloud = "Telegram باز کن"; val second = "تلگرام موباز کو؟"
        assertEquals("no second opinion needed", false, SttSecondOpinion.needed(cloud, listOf(live), W))
        assertEquals("a second opinion can never replace two agreeing texts", SttSecondOpinion.D.KEEP_FIRST, SttSecondOpinion.choose(cloud, second, listOf(live), W).first)
        // §7 (FinalTranscript): shown and stt now carry the same intent → the STT text runs, no «منظورت … بود؟»
        assertEquals(FinalTranscript.Pick.STT, FinalTranscript.decide(live, true, cloud, W).pick)
        // unchanged §102 behaviour where no text agrees (run 50896822417)
        assertEquals(SttSecondOpinion.D.USE_SECOND, SttSecondOpinion.choose("$W، صبح‌بخیر.", "$W، ساعت چنده؟", listOf("ساعت چنده"), W).first)
    }

    /** §111: which windows of a mixed clip are the owner's */
    @Test fun mixedOwner() {
        data class R(val name: String, val s: List<Double>, val use: Boolean, val win: List<Int>)
        listOf(
            R("phone 20:18:20 shape: owner opens, others after (halves 0.37/0.17)", listOf(0.52, 0.47, 0.31, 0.12, 0.10, 0.20), true, listOf(0, 1)),
            R("owner in window 1", listOf(0.30, 0.50, 0.15), true, listOf(1)),
            R("owner only late (someone else opened the turn)", listOf(0.20, 0.10, 0.50, 0.55), false, listOf(2, 3)),
            R("no window reaches accept", listOf(0.37, 0.17, 0.40), false, emptyList()),
            R("no vectors", listOf(Double.NaN, Double.NaN), false, emptyList()),
            R("empty", emptyList(), false, emptyList()),
        ).forEach {
            val p = MixedOwner.decide(it.s, ACC)
            assertEquals(it.name, it.use, p.use); assertEquals(it.name + " (windows)", it.win, p.windows)
        }
    }

    /** §112: silence written after a short cached line so the stream track starts */
    @Test fun shortClipStart() {
        data class R(val name: String, val clip: Int, val buf: Int, val want: Int)
        listOf(
            R("CI «جانم؟» 19680 frames in a 24000-frame track", 19680 * 2, 48000, 8640),
            R("line longer than the buffer (79440 frames)", 79440 * 2, 48000, 0),
            R("exactly the buffer", 48000, 48000, 0),
            R("odd difference stays sample-aligned", 47001, 48000, 998),
            R("empty line", 0, 48000, 0),
            R("unknown buffer", 1000, 0, 0),
        ).forEach { assertEquals(it.name, it.want, ShortClipStart.padBytes(it.clip, it.buf)) }
    }
}
