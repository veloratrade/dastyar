package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۵: بله/نه، دروازه‌ی حرفِ روی پخش، منبع میکروفون کم‌صدا، VAD قطع حرف، زمان «یه لحظه» و لاگ مسیر. */
class TurnV225Test {

    @Test fun shortYesNoAnswersAreLocal() {
        for (y in listOf("بله", "بله.", "بله…", "بله!", "بلى", "\u200fبله", "\u200bآره", "آره؛", "آره.", "بلههه", "آرههه", "اوهوم", "چشم", "آها", "قبول", "باشه.", "اوکی!", "بعله"))
            assertEquals("«$y»", "yes", VoiceText.yesNoVerdict(y))
        for (n in listOf("نه", "نه.", "نه…", "نهههه", "خیر", "خیر.", "نوچ", "نه\u200cخیر", "نخیر", "نچ", "نه ممنون"))
            assertEquals("«$n»", "no", VoiceText.yesNoVerdict(n))
        // پرسشی کوتاه همچنان مبهم (به مدل)
        assertNull(VoiceText.yesNoVerdict("بله؟"))
        assertNull(VoiceText.yesNoVerdict("چی؟"))
        // «انجام نده» هرگز بله نیست
        assertEquals("no", VoiceText.yesNoVerdict("آره، انجام نده"))
        // «بفرمایید» با کشیدگی‌زدایی خراب نمی‌شود
        assertEquals("yes", VoiceText.yesNoVerdict("بفرمایید"))
    }

    @Test fun normalizationHandlesArabicLettersAndInvisibleMarks() {
        assertEquals("بلی", VoiceText.normFa("بلى"))
        assertEquals("آره", VoiceText.normFa("\u200fآره\u200e"))
        assertEquals("نه", VoiceText.normFa("«نه.»"))
        assertEquals("ردیفه", VoiceText.normFa("ردیـــفه"))
        assertEquals("U+0646 U+0647", VoiceText.codepoints("نه"))
    }

    @Test fun followUpOverMediaWhenAecNotConverged() {
        // لاگ ۱۲:۱۵:۵۷: snr=۰ (نامعلوم)، ERLE≈۰: درخواست واقعی دیگر رد نمی‌شود
        assertTrue(FollowUpPolicy.accept("ساعت چنده", playback = true, mediaCommand = false, songRequest = false, wakeSaid = false, snr = 0.0, erleDb = 0.0))
        assertTrue(FollowUpPolicy.accept("صداشو کم کن", true, false, false, false, snr = 4.0, erleDb = -10.1, rawSnr = 2.0))
        // ولی تکه‌ی شعر (بی فعل امری/پرسش) رد می‌شود
        assertFalse(FollowUpPolicy.accept("دلم برات تنگ شده عزیزم همیشه", true, false, false, false, snr = 0.0, erleDb = 0.0))
        // صدای خام هیچ تغییری نکرد (همان آهنگ): رد
        assertFalse(FollowUpPolicy.accept("صداشو کم کن", true, false, false, false, snr = 0.0, erleDb = 0.5, rawSnr = 1.05))
        // AEC همگرا: همان قاعده‌ی SNR قبلی
        assertFalse(FollowUpPolicy.accept("ساعت چنده", true, false, false, false, snr = 1.5, erleDb = 12.0))
        assertTrue(FollowUpPolicy.accept("ساعت چنده", true, false, false, false, snr = 6.0, erleDb = 12.0))
        assertTrue(FollowUpPolicy.reason("ساعت چنده", true, false, false, false, 0.0, 0.0, 0.0).startsWith("accept: aec not converged"))
        assertFalse(FollowUpPolicy.snrTrusted(0.0, Double.NaN))
        assertTrue(FollowUpPolicy.snrTrusted(3.0, Double.NaN))
        assertFalse(FollowUpPolicy.snrTrusted(5.0, 1.0))
    }

    @Test fun plausibleRequest() {
        assertTrue(FollowUpPolicy.plausibleRequest("یه آهنگ شاد بذار"))
        assertTrue(FollowUpPolicy.plausibleRequest("هوا چطوره؟"))
        assertTrue(FollowUpPolicy.plausibleRequest("قطعش کن"))
        assertFalse(FollowUpPolicy.plausibleRequest("تو رفتی و من موندم با یه دنیا خاطره"))
        assertFalse(FollowUpPolicy.plausibleRequest(""))
    }

    @Test fun endThresholdAfterOwnPlaybackPaused() {
        // آستانه‌ی آهنگ ۵۲۷۵ بود؛ بعد از مکث آستانه‌ی اتاق ساکت (نه بالاتر از ۰٫۳ × سطح شروع حرف)
        assertEquals(320.0, PausedPlaybackGate.threshold(100.0, 5655.0), 0.01)
        assertEquals(400.0, PausedPlaybackGate.threshold(0.0, 5000.0), 0.01)
        assertEquals(520.0, PausedPlaybackGate.threshold(200.0, 5000.0), 0.01)
        assertEquals(320.0, PausedPlaybackGate.threshold(300.0, 1000.0), 0.01)
    }

    @Test fun lowSignalSourceIsDetectedIn500ms() {
        val d = LowSignalDetector()
        repeat(24) { assertEquals(LowSignalDetector.Verdict.PENDING, d.feed(3.0, 20)) }
        assertEquals(LowSignalDetector.Verdict.LOW, d.feed(9.0, 20))
        val ok = LowSignalDetector()
        var v = LowSignalDetector.Verdict.PENDING
        repeat(25) { v = ok.feed(60.0, 20) }
        assertEquals(LowSignalDetector.Verdict.OK, v)
    }

    @Test fun pausedOtherAppPrefersVoiceRecognition() {
        MicPolicy.resetMemory()
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.forTurn(otherAudible = true, otherPausedByUs = true).first())
        assertEquals(MicPolicy.VOICE_COMMUNICATION, MicPolicy.forTurn(otherAudible = true).first())
        val p = TurnAudio.plan(ownPlaying = false, ownRefLive = false, otherAudible = true, maxMs = 30_000, otherPausedByUs = true)
        assertEquals(listOf(MicPolicy.VOICE_RECOGNITION, MicPolicy.MIC, MicPolicy.VOICE_COMMUNICATION), p.sources)
        assertTrue(p.playbackSafeEnd)
    }

    @Test fun duplexGateFloorFollowsResidualEcho() {
        assertEquals(450.0, DuplexPolicy.gate(haveRef = true, onSpeaker = true, platformAec = true).minAbs, 0.0)
        assertEquals(900.0, DuplexPolicy.gate(haveRef = false, onSpeaker = true, platformAec = true).minAbs, 0.0)
        // صدای ۷۰۰ (بعد از AEC) با مرجع آرام: با کف ۴۵۰ تأیید می‌شود، با کف قدیمی ۹۰۰ هرگز
        fun confirms(minAbs: Double): Boolean {
            val g = OwnVoiceGate(needMs = 200, onsetMs = 60, minAbs = minAbs, echoMargin = 2.2, strictWhenNoRef = true)
            repeat(12) { g.feed(50.0, 100.0) }
            var c = false
            repeat(20) { if (g.feed(700.0, 100.0) == OwnVoiceGate.Event.CONFIRMED) c = true }
            return c
        }
        assertTrue(confirms(450.0))
        assertFalse(confirms(900.0))
        // پژواک باقی‌مانده‌ی بلند (مرجع ۳۰۰۰ با جفت‌شدگی آموخته‌ی ۰٫۳) آستانه را بالا می‌برد: صدای خود ولورا قطع نمی‌کند
        val g = OwnVoiceGate(needMs = 200, onsetMs = 60, minAbs = 450.0, echoMargin = 2.2, strictWhenNoRef = true)
        repeat(12) { g.feed(900.0, 3000.0) }
        var echoConfirmed = false
        repeat(40) { if (g.feed(1000.0, 3000.0) == OwnVoiceGate.Event.CONFIRMED) echoConfirmed = true }
        assertFalse(echoConfirmed)
        assertTrue(g.threshold(3000.0) > 1000.0)
    }

    @Test fun bargeStatsLines() {
        val s = BargeStats(everyFrames = 50)
        var lines = 0
        for (i in 1..120) if (s.feed(if (i == 70) 1200.0 else 300.0, 800.0, 1000.0)) lines++
        assertEquals(2, lines)
        assertTrue(s.window(0.31, 120.0, 4.2).contains("mic p50=300"))
        s.onsets++
        assertTrue(s.summary(), s.summary().contains("maxMic/thr=1.20") && s.summary().contains("onsets=1"))
    }

    @Test fun ackTimingFromRoute() {
        AckTiming.markRoute(10_000)
        assertEquals(300L, AckTiming.sinceRoute(10_300))
        val line = AckTiming.startedLine(10_300, 10_200)
        assertTrue(line, line.contains("100ms after request") && line.contains("300ms after route"))
        assertEquals(-1L, AckTiming.sinceRoute(9_000))
        assertTrue(AckTiming.FIRST_STEP_DELAY_MS <= 150)
    }

    @Test fun routeLogsSayWhy() {
        assertTrue(RequestRoute.why("آهنگ بعدی").startsWith("device command"))
        assertTrue(RequestRoute.why("تو تلگرام به علی پیام بده").startsWith("message/in-app"))
        val d = RouteLog.detail(listOf("play_media" to "NOT_FOUND: آهنگ «x» روی خود گوشی پیدا نشد.\nبپرس"))
        assertTrue(d, d.startsWith("[play_media → NOT_FOUND") && !d.contains("\n"))
    }

    @Test fun musicPlayerOpenRedirectsToOwnPlayer() {
        assertTrue(MusicGuard.redirectOpenApp(true, "یه آهنگ شاد بذار", null))
        assertTrue(MusicGuard.redirectOpenApp(true, "آره", null))
        assertFalse(MusicGuard.redirectOpenApp(true, "سامسونگ موزیک رو باز کن", null))
        assertFalse(MusicGuard.redirectOpenApp(true, "یه آهنگ شاد بذار", "یه آهنگ شاد بذار"))
        assertFalse(MusicGuard.redirectOpenApp(false, "یه آهنگ شاد بذار", null))
        assertTrue(MusicGuard.nudge("Samsung Music").startsWith(MusicGuard.PREFIX))
        // در مسیر سریع «NOT_…» موفقیت حساب نمی‌شود (به مسیر کار می‌رود، نه «انجام شد»)
        assertEquals(QuickTurn.Next.TASK, QuickTurn.next(listOf("open_app" to MusicGuard.nudge("x")), emptySet()))
    }
}
