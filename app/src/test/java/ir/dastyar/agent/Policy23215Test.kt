package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۲.۱۵ §62–§75: جدول قانون × ورودی. شواهد: docs/specs/evidence/device-2.32.14-full-diag.txt («diag N») */
class Policy23215Test {

    // §62
    @Test fun everyEngineTextIsSanitized() {
        listOf(
            "بَله، بِفَرمایید." to "بله، بفرمایید.",                     // diag 28
            "صِدات رو دُرُست نَشِناختَم؛ یه بار دیگه بگو." to "صدات رو درست نشناختم، یه بار دیگه بگو.", // diag 46
            "بِه سمانه؟" to "به سمانه؟",                                  // diag 179
            "پیامِ «ارسال پیامک» رو بِفرِستَم؟" to "پیام ارسال پیامک رو بفرستم؟", // diag 455
        ).forEach { (inp, want) ->
            assertEquals(inp, want, SpokenSink.engineText(inp))
            assertTrue(inp, SpokenText.residue(SpokenSink.engineText(inp)).isEmpty())
            assertEquals("idempotent $inp", SpokenSink.engineText(inp), SpokenSink.engineText(SpokenSink.engineText(inp)))
            assertEquals(SpokenSink.engineText(inp).take(80), SpokenSink.logText(inp))
        }
    }

    // §63
    @Test fun aPrefixTranscriptWithFullAudioIsNotDeviated() {
        data class R(val expected: String, val heard: String, val audioMs: Long, val lag: Boolean)
        listOf(
            R("صدات رو درست نشناختم، یه بار دیگه بگو.", "صدات رو درست", 161760 / 48L, true),          // diag 44
            R("صدات رو درست نشناختم، یه کم کامل‌تر بگو.", "صدات رو درست نشناختم", 186240 / 48L, true),  // diag 53
            R("جوراب توی خریدات هست؟ دقیقن چی می‌خوای؟", "جوراب توی خریدات", 182400 / 48L, true),        // diag 143
            R("بله، بفرمایید.", "من حرفی برای گفتن ندارم، شما فرمودید.", 173282 / 48L, false),             // diag 26: another sentence
            R("نفهمیدم، دوباره بگو.", "شکارم‌نیان روتوی مخاطب‌ها پیدا نکردم، به چه اسمی س", 247680 / 48L, false), // diag 362: stale sentence
            R("صدات رو درست نشناختم، یه بار دیگه بگو.", "صدات رو درست", 400L, false),                   // audio too short for the line
            R("صدات رو درست نشناختم، یه بار دیگه بگو.", "صدات رو درست", 30_000L, false),                // far too long: something else was said
            R("صدات رو درست نشناختم، یه بار دیگه بگو.", "صد", 3000L, false),                            // too little heard
            R("صدات رو درست نشناختم، یه بار دیگه بگو.", "صدات رو درست", -1L, false),                    // no audio length
        ).forEach { r -> assertEquals(r.toString(), r.lag, TranscriptLag.isLag(r.expected, r.heard, r.audioMs)) }
    }

    // §64
    @Test fun aLiveConnectionSpeaksOneLine() {
        for (uses in 0..3) assertFalse(LiveReuse.reusable(uses))
        assertTrue(LiveReuse.takeSpare(0))
        for (uses in 1..3) assertFalse(LiveReuse.takeSpare(uses))
    }

    // §65
    @Test fun parallelPlainTranscriptOfACall() {
        data class R(val primary: String, val plain: String?, val plainIsCall: Boolean, val live: String?, val want: CallVerify2.D)
        listOf(
            R("اینکه به سمانه زنگ بزن", "اینکه به سامانه زنگ بزن.", false, "اینکه به سمانه زنگ بزن.", CallVerify2.D.KEEP),           // diag 171
            R("شکارم نیان زنگ بزن", "چی کار می تونی انجام بدی؟", false, "چیکار می‌تونی انجام بدی؟", CallVerify2.D.USE_PLAIN),       // diag 307/316
            R("به علی زنگ بزن", "آهنگ بذار", false, null, CallVerify2.D.UNCERTAIN),
            R("به علی زنگ بزن", "آهنگ بذار", false, "به علی زنگ بزن", CallVerify2.D.UNCERTAIN),
            R("به علی زنگ بزن", null, false, null, CallVerify2.D.KEEP),
            R("به علی زنگ بزن", "به عالی زنگ بزن", true, null, CallVerify2.D.KEEP),
        ).forEach { r -> assertEquals(r.toString(), r.want, CallVerify2.decide(r.primary, r.plain, r.plainIsCall, r.live)) }
    }

    // §66
    @Test fun oneQuestionThenSilentListeningFor30s() {
        assertFalse(ConfirmListen.speakAgain())
        data class R(val elapsed: Long, val listens: Int, val want: ConfirmListen.Next)
        listOf(
            R(0, 0, ConfirmListen.Next.LISTEN),
            R(5_800, 1, ConfirmListen.Next.LISTEN),     // diag 195: too short → listen again, nothing spoken
            R(11_500, 2, ConfirmListen.Next.LISTEN),    // diag 214: unclear → listen again
            R(20_000, 3, ConfirmListen.Next.LISTEN),
            R(20_000, 4, ConfirmListen.Next.STOP),
            R(29_000, 1, ConfirmListen.Next.STOP),
            R(31_000, 0, ConfirmListen.Next.STOP),
        ).forEach { r -> assertEquals(r.toString(), r.want, ConfirmListen.next(r.elapsed, r.listens)) }
        assertEquals(9_000L, ConfirmListen.waitMs(0))
        assertEquals(4_000L, ConfirmListen.waitMs(26_000))
        assertEquals(0L, ConfirmListen.waitMs(40_000))
    }

    // §67
    @Test fun theSendTapUsesThePreparedText() {
        assertEquals("ویکیمیایی", SendDraft.text(null, "ویکیمیایی"))      // diag 455: field unreadable
        assertEquals("ویکیمیایی", SendDraft.text("  ", "ویکیمیایی"))
        assertEquals("سلام", SendDraft.text("سلام", "ویکیمیایی"))           // the field wins when readable
        assertEquals(null, SendDraft.text(null, null))
        assertEquals(ConfirmScope.draftTarget("ویکیمیایی"), ConfirmScope.draftTarget(SendDraft.text(null, "ویکیمیایی")))
    }

    // §68
    @Test fun prerenderBudget() {
        val h = 3600_000L
        assertTrue(PrerenderBudget.shouldTry(0, 0, 1000))
        assertTrue(PrerenderBudget.shouldTry(1, 1000, 2000))
        assertFalse(PrerenderBudget.shouldTry(2, 1000, 2000))
        assertFalse(PrerenderBudget.shouldTry(2, 0, 5 * h))
        assertTrue(PrerenderBudget.shouldTry(2, 0, 6 * h))
    }

    // §69
    @Test fun turnStagesLine() {
        assertEquals("turn stages: wake→listen 2204ms · speech 4080ms · end→stt 2861ms · model 1592ms (1 step) · end→first audio 7320ms",
            TurnStages.line(2204, 4080, 2861, 1592, 1, 7320))
        assertEquals("turn stages: wake→listen — · speech 1560ms · end→stt 2067ms · model — · end→first audio 4106ms",
            TurnStages.line(-1, 1560, 2067, -1, 0, 4106))
        assertTrue(TurnStages.line(-1, 1, 1, 9000, 3, 1).contains("(3 steps)"))
    }

    // §70
    @Test fun modelsDownRunsTheLocalLastClause() {
        data class R(val req: String, val clause: String, val hint: String, val local: Boolean, val want: Boolean)
        listOf(
            R("خب یه سوال داشتم. یه تایمر ده دقیقه بذار", "یه تایمر ده دقیقه بذار", "", true, true),
            R("یه تایمر ده دقیقه بذار", "یه تایمر ده دقیقه بذار", "", true, false),          // same text: already tried locally
            R("خب یه سوال داشتم. بگو هوا چطوره", "بگو هوا چطوره", "", false, false),
            R("خب یه سوال داشتم. یه تایمر بذار", "یه تایمر بذار", ModelDown.MARK, true, false), // once only
        ).forEach { r -> assertEquals(r.toString(), r.want, ModelDown.rerun(r.req, r.clause, r.hint, r.local)) }
    }

    // §71
    @Test fun lowTierCommandOnShortUnsureVoice() {
        data class R(val v: ShortVoiceLow.Voice, val text: String, val belowReject: Boolean, val want: Boolean)
        listOf(
            R(ShortVoiceLow.Voice.UNSURE, "ساعت تایمر بذار", false, true),            // 2.32.13 diag 128–133
            R(ShortVoiceLow.Voice.UNSURE, "یه آلارم برای هفت", false, true),
            R(ShortVoiceLow.Voice.REJECTED, "ساعت تایمر بذار", true, false),          // a reject score still asks to repeat
            R(ShortVoiceLow.Voice.UNSURE, "ساعت تایمر بذار", true, false),
            R(ShortVoiceLow.Voice.UNSURE, "به سمانه زنگ بزن", false, false),          // not low tier
            R(ShortVoiceLow.Voice.UNSURE, "پیام بده به علی", false, false),
        ).forEach { r -> assertEquals(r.toString(), r.want, ShortVoiceLow.run(r.v, ShortVoiceLow.isLowTier(r.text), r.belowReject)) }
    }

    // §72
    @Test fun noContinueOfferAfterADeliberateStop() {
        assertEquals(ContinueOffer.Stop.LONG_PRESS, ContinueOffer.kind("floating orb long-press"))       // diag 245
        assertEquals(ContinueOffer.Stop.LONG_PRESS, ContinueOffer.kind("orb long-press (session)"))
        assertEquals(ContinueOffer.Stop.OTHER, ContinueOffer.kind("main header stop button"))
        assertFalse(ContinueOffer.offer(ContinueOffer.Stop.LONG_PRESS, true))
        assertTrue(ContinueOffer.offer(ContinueOffer.Stop.OTHER, true))
        assertFalse(ContinueOffer.offer(ContinueOffer.Stop.OTHER, false))
    }

    // §73
    @Test fun diacriticsSettingRemoved() {
        assertTrue(RemovedPrefs.KEYS.contains("diacritics"))
        val ids = SettingsCatalog.SECTIONS.flatMap { s -> s.items.map { it.id } }
        assertFalse(ids.contains(RemovedPrefs.SETTING_ID))
    }

    // §74
    @Test fun shortcutTapWhileListeningDocks() {
        data class R(val session: Boolean, val listening: Boolean, val working: Boolean, val speaking: Boolean, val want: ShortcutWhileListening.D)
        listOf(
            R(true, true, false, false, ShortcutWhileListening.D.DOCK),
            R(true, false, true, false, ShortcutWhileListening.D.DOCK),
            R(true, false, false, true, ShortcutWhileListening.D.DOCK),
            R(false, false, true, false, ShortcutWhileListening.D.DOCK),
            R(false, false, false, false, ShortcutWhileListening.D.NEW_ASK),
        ).forEach { r -> assertEquals(r.toString(), r.want, ShortcutWhileListening.decide(r.session, r.listening, r.working, r.speaking)) }
    }

    // §75
    @Test fun orbPickerGeometryFromOneSource() {
        assertEquals(OrbPickerSpec.THUMB_DP + 12, OrbPickerSpec.ringBox(OrbPickerSpec.THUMB_DP))
        assertEquals(OrbPickerSpec.SWATCH_DP + 12, OrbPickerSpec.ringBox(OrbPickerSpec.SWATCH_DP))
        assertTrue(OrbPickerSpec.ringBox(OrbPickerSpec.THUMB_DP) <= OrbPickerSpec.TILE_W_DP)
        assertTrue(OrbPickerSpec.ringBox(OrbPickerSpec.SWATCH_DP) <= OrbPickerSpec.SWATCH_TILE_W_DP)
        assertEquals(OrbPickerSpec.THUMB_DP / 0.76f, OrbPickerSpec.artSize(OrbPickerSpec.THUMB_DP, 0.76f), 0.01f)
        assertEquals(OrbPickerSpec.THUMB_DP.toFloat(), OrbPickerSpec.artSize(OrbPickerSpec.THUMB_DP, 1f), 0.01f)
        // equal peek on every row: the same tile width and start ⇒ the same cut
        val (n1, p1) = OrbPickerSpec.peek(300); val (n2, p2) = OrbPickerSpec.peek(300)
        assertEquals(n1, n2); assertEquals(p1, p2)
    }

    // §76
    @Test fun hearing() {
        // diag 343: noise=83 thr=217 — a soft syllable rms 160 after onset is still speech (hold), not before onset
        assertTrue(CaptureHold.loud(160.0, 83.0, 217.0, speaking = true))
        assertFalse(CaptureHold.loud(160.0, 83.0, 217.0, speaking = false))
        assertFalse(CaptureHold.loud(90.0, 83.0, 217.0, speaking = true))
        assertEquals(217.0, CaptureHold.holdThreshold(200.0, 217.0), 0.01)      // never above the onset threshold
        // hangover: < 1 s of speech waits 1 s; longer unchanged
        assertEquals(1000, Hangover.base(240, 700, 600))     // diag 344
        assertEquals(1000, Hangover.base(360, 700, 600))     // diag 369
        assertEquals(700, Hangover.base(1200, 700, 600))
        assertEquals(600, Hangover.base(2000, 700, 600))
        val e = EndOfSpeech()
        repeat(12) { e.feed(true) }                          // 240 ms
        var endAt = -1
        for (k in 0 until 100) if (e.feed(false)) { endAt = k * 20 + 20; break }
        assertEquals(1000, endAt)
        // a tiny capture listens once more (turn captures only, never twice, never over own playback)
        assertTrue(ShortCapture.extend(240, false, false))
        assertFalse(ShortCapture.extend(240, true, false))
        assertFalse(ShortCapture.extend(240, false, true))
        assertFalse(ShortCapture.extend(500, false, false))
        assertFalse(ShortCapture.extend(0, false, false))
        // NS by room noise
        assertFalse(NsChoice.ns(true, 51.0))                 // diag 151: quiet room
        assertTrue(NsChoice.ns(true, 154.0))                 // diag 367
        assertTrue(NsChoice.ns(true, 0.0))                   // unknown ⇒ as before
        assertFalse(NsChoice.ns(false, 300.0))
    }
}
