package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۲.۱۶ §77–§82: جدول قانون × ورودی. شواهد: docs/specs/evidence/device-2.32.15-app-log.txt («line N») */
class Policy23216Test {

    // §77 table
    @Test fun holdBridgeTable() {
        data class R(val strong: Boolean, val aboveHold: Boolean, val since: Int, val loud: Boolean)
        listOf(
            R(true, true, 0, true),
            R(true, false, 0, true),
            R(false, true, 20, true),       // soft syllable tail right after speech
            R(false, true, 600, true),
            R(false, true, 620, false),     // noise long after the last real speech frame
            R(false, true, 5000, false),
            R(false, false, 20, false),
        ).forEach { assertEquals(it.toString(), it.loud, HoldBridge.loud(it.strong, it.aboveHold, it.since)) }
    }

    /** One capture run with the same pieces and order as AudioCapture.captureWith; [bridge] = false reproduces 2.32.15. */
    private class Run(val audioMs: Int, val voicedMs: Int, val mask: BooleanArray, val ended: Boolean)

    private fun capture(rms: DoubleArray, bridge: Boolean, maxMs: Int = 10_000): Run {
        val gate = VadGate(prior = 0.0, relative = true, hold = true)
        val onset = SpeechOnset()
        val eos = EndOfSpeech(prior = 0)
        var speaking = false; var elapsed = 0; var voiced = 0; var audio = 0
        val mask = ArrayList<Boolean>()
        val preStrong = ArrayDeque<Boolean>()
        for (r in rms) {
            elapsed += 20
            val loudNew = gate.feed(r, speaking)
            val strong = gate.lastStrong
            val loud = if (bridge || !speaking) loudNew else strong || CaptureHold.loud(r, gate.noise, gate.threshold(), true)
            if (!speaking) {
                preStrong.addLast(strong); if (preStrong.size > 15) preStrong.removeFirst()
                if (onset.feed(loud)) {
                    speaking = true; voiced = 20 * preStrong.count { it }; eos.feed(true, 100)
                    mask.addAll(preStrong); audio = preStrong.size * 20; preStrong.clear()
                }
            } else {
                audio += 20; mask.add(strong); if (strong) voiced += 20
                if (eos.feed(loud, 20)) return Run(audio, voiced, mask.toBooleanArray(), true)
                if (elapsed > maxMs) return Run(audio, voiced, mask.toBooleanArray(), false)
            }
        }
        return Run(audio, voiced, mask.toBooleanArray(), false)
    }

    /** 1 s room noise, 0.6 s speech, then 8 s noise whose frames sometimes rise ~1.9× (fan, rustle) — line 23/30 shape */
    private fun longNoiseClip(seed: Long): DoubleArray {
        val rnd = java.util.Random(seed)
        val noise = 60.0
        val out = ArrayList<Double>()
        repeat(50) { out.add(noise * (0.85 + 0.3 * rnd.nextDouble())) }
        repeat(30) { out.add(420.0 * (0.8 + 0.4 * rnd.nextDouble())) }
        repeat(400) { i -> out.add(if (i % 12 == 5) noise * 1.9 else noise * (0.85 + 0.3 * rnd.nextDouble())) }
        return out.toDoubleArray()
    }

    // §77 regression: long noise after little speech no longer keeps the capture open
    @Test fun longNoiseCaptureWithLittleSpeechEnds() {
        listOf(1L, 2L, 3L, 4L, 5L).forEach { seed ->
            val clip = longNoiseClip(seed)
            val old = capture(clip, bridge = false)
            val now = capture(clip, bridge = true)
            assertTrue("seed $seed: 2.32.15 behaviour reproduced (${old.audioMs}ms)", old.audioMs >= 7000)
            assertTrue("seed $seed: ended by silence", now.ended)
            assertTrue("seed $seed: capture ends soon after the speech (${now.audioMs}ms)", now.audioMs in 600..2800)
            // §78: voiced = only the real speech frames, both before and after the fix
            assertTrue("seed $seed voiced ${now.voicedMs}", now.voicedMs in 500..700)
            assertEquals(now.voicedMs / 20, now.mask.count { it })
            assertEquals(old.voicedMs / 20, old.mask.count { it })
        }
    }

    // §76 still holds: a soft continuation right after loud speech is kept, a mid-sentence pause < hangover does not end it
    @Test fun softTailAndShortPauseStillHeld() {
        val rnd = java.util.Random(7)
        val clip = ArrayList<Double>()
        repeat(50) { clip.add(60.0 * (0.9 + 0.2 * rnd.nextDouble())) }
        repeat(30) { clip.add(400.0) }
        repeat(15) { clip.add(120.0) }            // soft tail (above hold, below onset) within the bridge
        repeat(20) { clip.add(60.0) }             // 400 ms pause
        repeat(30) { clip.add(400.0) }
        repeat(100) { clip.add(60.0 * (0.9 + 0.2 * rnd.nextDouble())) }
        val r = capture(clip.toDoubleArray(), bridge = true)
        assertTrue(r.ended)
        assertTrue("both words in one capture (${r.audioMs}ms)", r.audioMs >= 2000)
        assertEquals("only the 60 loud frames are voiced (tail and pause are not)", 1200, r.voicedMs)
    }

    // §77 quiet floor: the lowered hold only in a quiet room (diag 68 noise 1000, diag 84 noise 233, diag 351 noise 60)
    @Test fun holdOnlyInQuietRoom() {
        listOf(60.0 to true, 199.0 to true, 233.0 to false, 1000.0 to false).forEach { (n, ok) -> assertEquals("noise $n", ok, HoldBridge.holdAllowed(n)) }
    }

    // §78
    @Test fun voicedCountsOnlyStrongFrames() {
        assertEquals(20L, VoicedCount.add(0L, true))
        assertEquals(0L, VoicedCount.add(0L, false))
    }

    // §83 table: sustained background audio vs speech
    private fun bgRun(rms: List<Double>, noise: Double): Int {
        val b = BackgroundAudio()
        rms.forEachIndexed { i, r -> if (b.feed(r, noise)) return i }
        return -1
    }

    @Test fun backgroundAudioDetected() {
        val rnd = java.util.Random(3)
        // diag 68–70: noise 1000, music 2500–4000 for 7.7 s ⇒ closed after the 3 s window
        val music = List(385) { 2500.0 + 1500.0 * (0.5 + 0.5 * kotlin.math.sin(it / 7.0)) * (0.9 + 0.2 * rnd.nextDouble()) }
        val at = bgRun(music, 1000.0)
        assertTrue("music closed at frame $at", at in 149..160)
        // diag 84: softer background, noise 233, level 450–700
        val soft = List(400) { 450.0 + 250.0 * rnd.nextDouble() }
        assertTrue(bgRun(soft, 233.0) in 149..160)
        // owner speech in a quiet room: syllables with dips to the floor ⇒ never background
        val speech = List(400) { i -> when ((i / 4) % 5) { 0, 1, 2 -> 1800.0 * (0.8 + 0.4 * rnd.nextDouble()); 3 -> 300.0; else -> 70.0 } }
        assertEquals(-1, bgRun(speech, 60.0))
        // owner speech over moderate room noise (pauses between words) ⇒ never background
        val words = List(400) { i -> if ((i / 25) % 2 == 0) 2500.0 * (0.6 + 0.6 * rnd.nextDouble()) else 400.0 * (0.9 + 0.2 * rnd.nextDouble()) }
        assertEquals(-1, bgRun(words, 400.0))
        // too short to judge
        assertEquals(-1, bgRun(music.take(140), 1000.0))
    }

    @Test fun backgroundLineOncePerSession() {
        assertEquals(BackgroundLine.D.SAY_AND_LISTEN, BackgroundLine.decide(1))
        assertEquals(BackgroundLine.D.CLOSE, BackgroundLine.decide(2))
        assertEquals(BackgroundLine.D.CLOSE, BackgroundLine.decide(3))
        assertTrue(SelfLine.ok(BackgroundLine.SHOWN, SelfLine.Purpose.FALLBACK))
        assertEquals(SpokenSink.engineText(BackgroundLine.SHOWN), SpokenSink.engineText(BackgroundLine.SPOKEN))
    }

    // §84
    @Test fun vocabularyWarmedWhenStale() {
        assertTrue(VocabWarm.needed(0L, 1_000_000L))
        assertTrue(VocabWarm.needed(1_000_000L - 24 * 60_000L, 1_000_000L))   // diag 355: 24 min idle
        assertFalse(VocabWarm.needed(1_000_000L - 60_000L, 1_000_000L))
        assertTrue(VocabWarm.needed(1_000_000L - 280_000L, 1_000_000L))
    }

    // §79
    @Test fun midConversationNameIsShortOnly() {
        val all = WakeGreeting.ALL.map { it.id }.toSet()
        assertEquals(all, MidName.allowed(false, all))
        val mid = MidName.allowed(true, all)
        assertEquals(WakeGreeting.SHORT.map { it.id }.toSet(), mid)
        assertFalse(mid.contains(WakeGreeting.HELLO_ID))
        repeat(20) { rnd ->
            val l = WakeGreeting.pick(-1, 0L, 10_000_000L, rnd, mid)!!
            assertFalse(l.shown, l.shown.startsWith("سلام"))
        }
        assertTrue(MidName.allowed(true, setOf(2, 5)).isEmpty())  // no short line cached → no greeting audio (listens)
    }

    // §80
    @Test fun greetingTimingFromThisTurn() {
        assertEquals("timing: hit→greeting audio 521ms", GreetTiming.line(1000L, 0L, 1521L))                 // line 69
        assertEquals("timing: end-of-speech→greeting audio 1200ms", GreetTiming.line(1000L, 12_000L, 13_200L)) // diag 62 case
        assertNull(GreetTiming.line(0L, 0L, 5L))
        // through StageTiming: only the mid-conversation greeting uses the turn's end of speech
        var t = 5_000L
        val st = StageTiming { t }
        st.hit(); t += 6000; st.captureEnded(1000); t += 3000
        assertEquals("timing: end-of-speech→greeting audio 4000ms", st.greetingAudio(midConversation = true))
    }

    // §81
    @Test fun nothingHeardTable() {
        data class R(val opened: Boolean, val media: Boolean, val call: Boolean, val mic: Boolean, val q: Boolean, val d: NothingHeard.D)
        listOf(
            R(true, false, false, false, false, NothingHeard.D.SAY),     // line 68–75
            R(false, false, false, false, false, NothingHeard.D.QUIET),
            R(true, true, false, false, false, NothingHeard.D.QUIET),
            R(true, false, true, false, false, NothingHeard.D.QUIET),
            R(true, false, false, true, false, NothingHeard.D.QUIET),
            R(true, false, false, false, true, NothingHeard.D.QUIET),
        ).forEach { assertEquals(it.toString(), it.d, NothingHeard.decide(it.opened, it.media, it.call, it.mic, it.q)) }
        assertTrue(SelfLine.ok(NothingHeard.SHOWN, SelfLine.Purpose.FALLBACK))
        assertEquals(NothingHeard.SHOWN, SpokenSink.engineText(NothingHeard.SPOKEN))
    }

    // §82
    @Test fun feedbackLabel() {
        assertEquals("orb, cached greeting next", FeedbackLabel.of(true, true, false))
        assertEquals("beep + orb, after the owner voice check", FeedbackLabel.of(false, false, true))
        assertEquals("beep + orb", FeedbackLabel.of(false, false, false))
    }

    // §87
    @Test fun repeatOncePerConversation() {
        data class R(val askedLast: Boolean, val said: Int, val retried: Boolean)
        listOf(
            R(false, 0, false),   // first unsure turn → «دوباره بگو»
            R(true, 1, true),     // right after it → ignore
            R(false, 1, true),    // diag 88: after an IGNORE the next unsure turn was asked again → now ignored
            R(false, 2, true),
        ).forEach { assertEquals(it.toString(), it.retried, RepeatOnce.retried(it.askedLast, it.said)) }
        assertEquals(1, RepeatOnce.MAX_PER_SESSION)
    }

    // §88
    @Test fun reopenedChatContext() {
        data class R(val continuing: Boolean, val memOn: Boolean, val reopened: Boolean, val src: ReopenedContext.Src)
        listOf(
            R(true, true, true, ReopenedContext.Src.NONE),
            R(false, true, true, ReopenedContext.Src.CHAT_ANY_AGE),
            R(false, false, true, ReopenedContext.Src.CHAT_ANY_AGE),
            R(false, true, false, ReopenedContext.Src.MEMORY),
            R(false, false, false, ReopenedContext.Src.CHAT_RECENT),
        ).forEach { assertEquals(it.toString(), it.src, ReopenedContext.source(it.continuing, it.memOn, it.reopened)) }
        // a reopened chat from yesterday still gives its last pairs (no 20-minute limit)
        val day = 86_400_000L; val now = 10 * day
        val msgs = listOf(ChatMessage("user", "قیمت دلار چنده؟", now - day), ChatMessage("assistant", "حدود ...", now - day + 1000), ChatMessage("user", "و یورو؟", now))
        val any = ReopenedContext.pick(false, true, true, { emptyList() }, { anyAge -> ChatHistory.pairs(msgs, now, "و یورو؟", maxAgeMs = if (anyAge) Long.MAX_VALUE else ChatHistory.MAX_AGE_MS) })
        assertEquals(listOf("قیمت دلار چنده؟" to "حدود ..."), any)
        val recent = ReopenedContext.pick(false, false, false, { emptyList() }, { anyAge -> ChatHistory.pairs(msgs, now, "و یورو؟", maxAgeMs = if (anyAge) Long.MAX_VALUE else ChatHistory.MAX_AGE_MS) })
        assertTrue(recent.isEmpty())
    }
}
