package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ۲.۳۲.۱۷ §90–§97: جدول قانون × ورودی. شواهد: docs/specs/evidence/device-2.32.16-log.txt («line N»).
 */
private typealias BgV = BackgroundClose.Voice

class Policy23217Test {

    // §90 — background closes only when the window's voice is clearly not the owner
    @Test fun backgroundCloseVoiceTable() {
        data class R(val score: Double, val ms: Long, val reject: Double, val avail: Boolean, val v: BgV)
        listOf(
            R(0.67, 3000, 0.33, true, BgV.OWNER_LIKE),    // line 33/45: owner's own continuous speech
            R(0.33, 3000, 0.33, true, BgV.OWNER_LIKE),    // exactly at reject → not «other»
            R(0.20, 3000, 0.33, true, BgV.OTHER),         // song / TV
            R(-0.05, 3000, 0.33, true, BgV.OTHER),
            R(0.10, 1500, 0.33, true, BgV.UNKNOWN),       // window too short to trust
            R(Double.NaN, 3000, 0.33, true, BgV.UNKNOWN), // no vector
            R(0.10, 3000, Double.NaN, true, BgV.UNKNOWN),
            R(0.10, 3000, 0.33, false, BgV.UNKNOWN),      // lock off / engine missing
        ).forEach { assertEquals(it.toString(), it.v, BackgroundClose.voice(it.score, it.ms, it.reject, it.avail)) }
    }

    @Test fun backgroundCloseDecisionTable() {
        data class R(val level: Boolean, val v: BgV, val d: BackgroundClose.D)
        listOf(
            R(true, BgV.OTHER, BackgroundClose.D.CLOSE),
            R(true, BgV.OWNER_LIKE, BackgroundClose.D.KEEP_LISTENING),   // line 33 must not close
            R(true, BgV.UNKNOWN, BackgroundClose.D.KEEP_LISTENING),      // never close on a guess
            R(false, BgV.OTHER, BackgroundClose.D.KEEP_LISTENING),
            R(false, BgV.OWNER_LIKE, BackgroundClose.D.KEEP_LISTENING),
            R(false, BgV.UNKNOWN, BackgroundClose.D.KEEP_LISTENING),
        ).forEach { assertEquals(it.toString(), it.d, BackgroundClose.decide(it.level, it.v)) }
    }

    // §91 — Velora's own speech inside a capture
    @Test fun ttsOverlapTable() {
        val end = 100_000L
        data class R(val pcmMs: Long, val spans: List<Pair<Long, Long>>, val want: Long)
        listOf(
            R(2020, emptyList(), 0),                                   // no TTS
            R(2020, listOf(90_000L to 97_000L), 0),                    // ended before the capture
            R(2020, listOf(98_500L to 99_300L), 1320),                 // question spoken in the middle (line 16–17 shape)
            R(2020, listOf(98_000L to 0L), 2020),                      // still speaking at the end → whole
            R(2020, listOf(97_000L to 98_500L), 520),                  // started before, ended inside
            R(2020, listOf(98_100L to 98_300L, 99_000L to 99_500L), 1520), // last span wins
            R(0, listOf(98_000L to 99_000L), 0),
        ).forEach { assertEquals(it.toString(), it.want, TtsOverlap.cleanFromMs(it.pcmMs, end, it.spans)) }
    }

    @Test fun clipAuditScoresOnlyAfterOwnSpeech() {
        val total = 2020 * 32
        val c = ClipAudit.forTurn(total, bargeIn = false, ownAudioMs = 0, otherAudio = false, ownSpeechUntilMs = 1320)
        assertFalse(c.whole); assertTrue(c.partial)
        assertEquals((1320 + ClipAudit.MARGIN_MS) * 32, c.cleanFromBytes)
        assertFalse("TTS is not «own music only»", c.ownPlaybackOnly)
        // speaking until the end → whole clip contaminated (never «other voice»)
        assertTrue(ClipAudit.forTurn(total, false, 0, false, 2020).whole)
        // unchanged paths
        assertEquals(ClipAudit.CLEAN, ClipAudit.forTurn(total, false, 0, false, 0))
        assertTrue(ClipAudit.forTurn(total, true, 0, false, 500).whole)
        assertTrue(ClipAudit.forTurn(total, false, 300, false).ownPlaybackOnly)
    }

    @Test fun confirmGateOnOverlapIsAskAgainNotIgnore() {
        // line 20: «other voice (below reject on 91 clean frames)»: the same numbers marked contaminated (§91) ask again instead
        val i = ConfirmGate.In(true, false, true, SpeakerVerify.Verdict.REJECTED, 0.20, 91, 0.33, contaminated = true, lowRisk = true)
        assertEquals(ConfirmGate.D.ASK_AGAIN, ConfirmGate.decide(i).first)
        assertEquals(ConfirmGate.D.IGNORE, ConfirmGate.decide(i.copy(contaminated = false)).first)
    }

    // §92
    @Test fun answerIgnoredNeverSilent() {
        assertEquals(AnswerIgnored.D.LISTEN_AGAIN, AnswerIgnored.decide(0))
        assertEquals(AnswerIgnored.D.SAY_NOT_DONE, AnswerIgnored.decide(1))
        assertEquals(AnswerIgnored.D.SAY_NOT_DONE, AnswerIgnored.decide(5))
        assertTrue(ConfirmGate.GIVE_UP_SHOWN.contains("انجامش ندادم"))
    }

    // §93 — Persian play requests (line 16)
    @Test fun playIntentTable() {
        val play = listOf(
            "یه مداحی از محمود کریمی برام بذار",
            "یه مداحی بزن",
            "نوحه بزن",
            "یه نوحه از حاج منصور برام پخش کن",
            "روضه بذار",
            "آهنگ شاد برام پلی کن",
            "آهنگ شاد برام پلی‌کن",
            "یه آهنگ از شادمهر برام می ذاری؟",
            "میشه یه آهنگ از ابی برام میذاری",
            "یه آهنگ بذارین",
            "آهنگای معین رو بذار",
            "مداحیای کریمی رو پخش کن",
            "یه ترانه برام بخون",
            "می‌خوام آهنگ همایون شجریان گوش بدم",
            "می‌خوام آهنگ جدید رو بشنوم",
            "تلاوت قرآن بذار",
            "پلی لیست ورزشم رو اجرا کن",
            "ولورا لطفاً یه آهنگ آروم از محسن چاوشی برام بذار ممنون",   // 11 words
            "یه موزیک بزار",
            "آهنگ بعدی رو نذار، همینو دوباره بذار",
        )
        for (t in play) assertTrue("PLAY expected: $t", TurnIntent.I.PLAY in TurnIntent.of(t).wanted)
        val notPlay = listOf(
            "به علی زنگ بزن",
            "برو خونه",
            "تو خونه چراغو خاموش کن",
            "ساعت هفت آلارم بذار",
            "پیام علی رو بخون",
            "ترکی حرف بزن",
            "آهنگ نذار",
            "یه چیزی بگو",
            "گوش کن ببین چی میگم",
            "قرار فردا رو یادم بنداز",
        )
        for (t in notPlay) assertFalse("not PLAY: $t", TurnIntent.I.PLAY in TurnIntent.of(t).wanted)
        assertTrue(TurnIntent.I.PLAY in TurnIntent.of("آهنگ نذار").negated)
    }

    @Test fun playMediaAgreesWithPersianPlayRequests() {
        val args = org.json.JSONObject().put("query", "مداحی محمود کریمی")
        for (t in listOf("یه مداحی از محمود کریمی برام بزن", "ولورا لطفاً یه مداحی از محمود کریمی برام پخش کن ممنون", "یه آهنگ برام می ذاری"))
            assertEquals(t, ActionAgreement.Verdict.Agree, ActionAgreement.decide(t, null, "play_media", args))
        assertTrue(ActionAgreement.decide("به علی زنگ بزن", null, "play_media", args) is ActionAgreement.Verdict.Mismatch)
    }

    // §94
    @Test fun quickHedgeTable() {
        data class R(val p75: Long?, val at: Long)
        listOf(R(null, 1400), R(500, 1200), R(1000, 1200), R(1585, 1785), R(1800, 2000), R(7000, 2000))
            .forEach { assertEquals(it.toString(), it.at, QuickHedge.at(it.p75)) }
        val chain = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-4-helium")
        assertEquals("gemini-3.1-flash-lite", QuickHedge.second(chain, chain[0], emptySet()))
        assertEquals("gemini-4-helium", QuickHedge.second(chain, chain[0], setOf("gemini-3.1-flash-lite")))
        assertNull(QuickHedge.second(chain, chain[0], setOf("gemini-3.1-flash-lite", "gemini-4-helium")))
        assertNull(QuickHedge.second(listOf("a"), "a", emptySet()))
    }

    // §95
    @Test fun liveFirstTable() {
        data class R(val text: String?, val final: Boolean, val wake: Boolean, val dirty: Boolean, val d: LiveFirst.D)
        val U = LiveFirst.D.USE_LIVE; val W = LiveFirst.D.WAIT_STT
        listOf(
            R("آهنگ بعدی", true, false, false, U),
            R("هوای فردا چطوره", true, false, false, U),
            R("آره", true, false, false, U),
            R("بله", true, false, false, U),
            R("آهنگ بعدی", false, false, false, W),       // not final
            R("", true, false, false, W),
            R(null, true, false, false, W),
            R("آهنگ بعدی", true, true, false, W),         // wake name check turn
            R("آهنگ بعدی", true, false, true, W),         // contaminated
            R("به مریم زنگ بزن", true, false, false, W),   // contact name → context STT
            R("به علی پیام بده که دیرم میشه", true, false, false, W),
            R("ساعت ۷ بیدارم کن", true, false, false, W),  // digits
            R("play next song", true, false, false, W),    // latin
            R("کارت به کارت کن", true, false, false, W),
            R("این برنامه رو حذف کن", true, false, false, W),
        ).forEach { assertEquals(it.toString(), it.d, LiveFirst.decide(it.text, it.final, it.wake, it.dirty).first) }
        // name only mid-conversation (line 59–61) → live text; name + command follows the same table
        assertEquals(LiveFirst.D.USE_LIVE, LiveFirst.decide("نیکا", true, false, false, "نیکا").first)
        assertEquals(LiveFirst.D.USE_LIVE, LiveFirst.decide("نیکا آهنگ بعدی", true, false, false, "نیکا").first)
        assertEquals(LiveFirst.D.WAIT_STT, LiveFirst.decide("نیکا به مریم زنگ بزن", true, false, false, "نیکا").first)
    }

    // §96
    @Test fun captureProfileTable() {
        assertEquals(CaptureProfile.Fx(aec = true, ns = false, agc = false), CaptureProfile.forTurn(false, false))
        assertEquals(CaptureProfile.Fx(aec = true, ns = false, agc = false), CaptureProfile.forTurn(false, true))
        assertEquals(CaptureProfile.Fx(aec = true, ns = true, agc = true), CaptureProfile.forTurn(true, false))
    }

    @Test fun streamGainRaisesWeakSpeechAndNeverClips() {
        val g = StreamGain()
        val weak = ShortArray(320) { i -> (300 * kotlin.math.sin(i * 0.3)).toInt().toShort() }   // ≈ −44 dBFS
        var out = weak
        repeat(100) { out = g.process(weak) }
        val rms = kotlin.math.sqrt(out.sumOf { it.toDouble() * it } / out.size)
        assertTrue("gain ${g.currentDb}", g.currentDb > 15.0 && g.currentDb <= SoftAgc.MAX_GAIN_DB + 1e-9)
        assertTrue("rms $rms", rms > 1500)
        val loud = ShortArray(320) { i -> (30000 * kotlin.math.sin(i * 0.3)).toInt().toShort() }
        val o2 = g.process(loud)
        assertTrue(o2.all { it in -32768..32767 })
        // silence is not boosted
        val g2 = StreamGain(); repeat(50) { g2.process(ShortArray(320) { 5 }) }
        assertEquals(0.0, g2.currentDb, 1e-9)
        // byte round trip
        val b = ByteArray(640) { if (it % 2 == 0) 0x10 else 0x01 }
        assertEquals(640, StreamGain.bytes(StreamGain(), b).size)
    }

    // §97
    @Test fun footerPlaceTable() {
        data class R(val fixed: Float, val bottom: Float, val gap: Float, val y: Float, val ch: Float)
        listOf(
            R(2200f, 1800f, 58f, 2200f, 0f),     // fits: unchanged spot, no scroll
            R(2200f, 2142f, 58f, 2200f, 0f),     // just touches
            R(2200f, 2180f, 58f, 2238f, 2238f + 168f),   // overflow: after the content, scrollable
        ).forEach {
            val y = FooterPlace.y(it.fixed, it.bottom, it.gap)
            assertEquals(it.toString(), it.y, y, 0.01f)
            assertTrue(y - it.bottom >= it.gap - 0.01f)
            assertEquals(it.toString(), it.ch, FooterPlace.contentHeight(y, it.fixed, 168f), 0.01f)
        }
    }

    @Test fun newRegexesAreIcuSafe() {
        // LiveFirst / TurnIntent §93 patterns: braces escaped, no possessive tricks (icu_regex_check runs them on real ICU in CI too)
        LiveFirst.decide("آهنگ بعدی", true, false, false)
        TurnIntent.of("یه آهنگ برام می ذاری")
    }
}
