package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۷.۱ — اصلاحات از روی گزارش ۲.۲۷.۰ (SM-A266B، ۱۶:۲۴ تا ۱۷:۲۱). */
class V2271Test {
    // ─── صدای Live: قفل شکست سخت بین گفت‌وگوها (۱۶:۴۷:۲۵ → ۱۶:۴۷:۳۴ دوباره ۶ تلاش 403)
    private var t = 1_000L
    private fun lock() = VoiceLock(now = { t }, cooldownMs = 180_000)

    @Test fun hardFailureSurvivesNextConversationForOneMinute() {
        val l = lock()
        l.begin(); assertEquals("system", l.failed("live", VoiceLock.HARD_FAIL_MS)); l.end()
        t += 9_000
        l.begin()
        assertTrue(l.hardLocked)
        assertEquals("system", l.current("live"))
        l.end()
        t += VoiceLock.HARD_FAIL_MS
        l.begin()
        assertFalse(l.hardLocked)
        assertEquals("live", l.current("live"))
        l.end()
    }

    @Test fun slowFailureStillRetriesLiveNextConversation() {
        val l = lock()
        l.begin(); l.failed("live"); l.end()
        t += 9_000
        l.begin(); assertEquals("live", l.current("live")); l.end()
    }

    @Test fun hardFailureInsideConversationLocksUntilItsEnd() {
        val l = lock()
        l.begin(); l.failed("live", VoiceLock.HARD_FAIL_MS)
        t += 10 * 60_000
        assertEquals("system", l.current("live"))
        l.end()
    }

    @Test fun resetClearsHardLock() {
        val l = lock(); l.failed("live", VoiceLock.HARD_FAIL_MS); l.reset()
        l.begin(); assertEquals("live", l.current("live")); l.end()
    }

    @Test fun liveErrorClasses() {
        assertTrue(LiveModels.isAuth("403 Expected HTTP 101 response but was '403 Forbidden'"))
        assertTrue(LiveModels.isAuth("401 Unauthorized"))
        assertFalse(LiveModels.isAuth("setup timeout"))
        assertFalse(LiveModels.isAuth("received 1403 bytes"))
        assertTrue(LiveModels.isNoNetwork(" Unable to resolve host \"generativelanguage.googleapis.com\": No address associated with hostname"))
        assertFalse(LiveModels.isNoNetwork("setup timeout"))
        assertTrue(LiveModels.hardFailure(noNetwork = true, authFails = 0, tried = 1))
        assertTrue(LiveModels.hardFailure(false, 3, 3))
        assertFalse(LiveModels.hardFailure(false, 2, 3))   // یک مدل کند بود، نه 403
        assertFalse(LiveModels.hardFailure(false, 0, 0))
    }

    // ─── سقف رونویسی (stt 46270ms، 54888ms)
    @Test fun sttDeadline() {
        assertEquals(9_000L + 1_500L, SttPolicy.deadlineMs(3_000))
        assertEquals(15_000L, SttPolicy.deadlineMs(30_000))
        assertEquals(9_000L, SttPolicy.deadlineMs(-5))
        assertTrue(SttPolicy.deadlineMs(4_500) < 46_270)
    }

    // ─── barge-in وسط آهنگ خود ولورا: مرجع آهنگ
    @Test fun bargeRefCombine() {
        assertEquals(-1.0, BargeRef.combine(-1.0, -1.0), 0.0)
        assertEquals(5000.0, BargeRef.combine(-1.0, 5000.0), 0.0)
        assertEquals(7000.0, BargeRef.combine(7000.0, 5000.0), 0.0)
    }

    @Test fun musicReferenceLevelNow() {
        val ref = PlaybackEchoRef()
        val ep = ref.newEpoch(16000)
        val s = DoubleArray(16000) { if (it % 2 == 0) 3000.0 else -3000.0 }
        ref.append(ep, s, s.size, 1.0)
        ref.setPlaying(true)
        val t0 = System.nanoTime()
        ref.timestamp(ep, 0L, t0, true)
        assertEquals(3000.0, ref.levelNow(t0 + 500_000_000L), 1.0)
        // پخش متوقف: نامعلوم
        ref.setPlaying(false, t0 + 600_000_000L)
        assertEquals(-1.0, ref.levelNow(t0 + 650_000_000L), 0.0)
    }

    @Test fun musicOnsetNoLongerConfirmedWithReference() {
        // ۱۶:۵۹:۳۱: rms آهنگ ۱۰۰۰۰–۱۴۰۰۰ بلافاصله بعد از شروع پخش؛ با مرجع آهنگ (≈۸۰۰۰) دیگر «حرف کاربر» تأیید نمی‌شود
        val vad = BargeVad(minAbs = 350.0)
        var confirmed = false
        repeat(10) { vad.feed(BargeVad.Frame(80.0, 80.0, -1.0, 0.1, false)) }       // کالیبراسیون، پیش از آهنگ
        for (i in 0 until 60) {
            val rms = 10000.0 + (i % 5) * 900
            val e = vad.feed(BargeVad.Frame(rms, rms, 8000.0, 0.17, true))
            if (e == BargeVad.Event.CONFIRMED) confirmed = true
        }
        assertFalse(confirmed)
        // بی‌مرجع (رفتار ۲.۲۷.۰): همان قاب‌ها تأیید می‌شدند
        val old = BargeVad(minAbs = 350.0)
        repeat(10) { old.feed(BargeVad.Frame(80.0, 80.0, -1.0, 0.1, false)) }
        var oldConfirmed = false
        for (i in 0 until 20) { if (old.feed(BargeVad.Frame(10000.0, 10000.0, -1.0, 0.17, false)) == BargeVad.Event.CONFIRMED) oldConfirmed = true }
        assertTrue(oldConfirmed)
    }

    @Test fun bargeRouteOverMusicWithoutWordsIsNoise() {
        assertTrue(DuringTaskGate.routeIsNoise(0, mediaAudible = true))
        assertFalse(DuringTaskGate.routeIsNoise(0, mediaAudible = false))
        assertFalse(DuringTaskGate.routeIsNoise(3, mediaAudible = true))
        assertFalse(DuringTaskGate.routeIsNoise(-1, mediaAudible = true))  // Vosk در دسترس نبود
    }

    // ─── صف از گفت‌وگوی قبل (۱۷:۰۷:۵۲ → ۱۷:۰۹:۵۶)
    @Test fun queueClearedAtNewConversation() {
        val q = RequestQueue<String>()
        q.add("آهنگ شاد بذار", now = 0L)
        assertEquals(1, QueuePolicy.onSessionStart(q))
        assertTrue(q.isEmpty)
        assertEquals(0, QueuePolicy.onSessionStart(q))
    }

    // ─── تشخیص صدا: نمایه‌ی ضعیف صاحب گوشی را رد نمی‌کند (۱۷:۰۸:۳۸، ۱۷:۰۹:۰۱)
    private fun profileWithPairwise(target: Double): SpeakerVerify.Profile {
        // ۴ بردار با شباهت دوبه‌دوی ≈ target: مؤلفه‌ی مشترک + مؤلفه‌ی جدا
        val dim = 64
        val a = kotlin.math.sqrt(target); val b = kotlin.math.sqrt(1 - target)
        val v = (0 until 4).map { k -> FloatArray(dim) { i -> ((if (i == 0) a else 0.0) + (if (i == k + 1) b else 0.0)).toFloat() } }
        return SpeakerVerify.Profile(v)
    }

    // ۲.۳۲: آستانه‌ها از امتیاز «یکی‌بیرون» نمونه‌ها (نه شباهت دوبه‌دو با کف ۰٫۴۵ که خودِ صاحب گوشی را رد می‌کرد)
    @Test fun weakLegacyProfileIsFlaggedAndThresholdsComeFromItsOwnSpread() {
        val p = SpeakerVerify.Profile(profileWithPairwise(0.41).enrolled, version = 1)
        assertEquals(0.41, SpeakerVerify.pairwise(p.enrolled).average(), 1e-3)
        assertTrue(p.legacy)                 // نمایه‌ی ۴ نمونه‌ای ۲.۲۷–۲.۳۱ ⇒ «ثبت دوباره» پیشنهاد می‌شود
        assertTrue(SpeakerVerify.weak(p))
        val c = SpeakerVerify.calibrate(p)
        // هر نمونه نسبت به سه تای دیگر: 0.7×cos(مرکز) + 0.3×max = 0.7×0.526 + 0.3×0.41
        assertEquals(0.7 * 1.23 / kotlin.math.sqrt(9 * 0.41 + 3 * 0.59) + 0.3 * 0.41, c.mean, 1e-3)
        assertEquals((c.mean - SpeakerVerify.ACCEPT_K * SpeakerVerify.SD_FLOOR).coerceIn(p.params.acceptMin, p.params.acceptMax), c.accept, 1e-9)
        assertEquals(c.accept - p.params.rejectMargin, c.reject, 1e-9)
        assertTrue("old 0.45 floor sat above the owner's own spread", c.accept < 0.45)
        assertEquals(SpeakerVerify.Verdict.VERIFIED, SpeakerVerify.decide(c.accept + 0.01, 129, p))
        assertEquals(SpeakerVerify.Verdict.UNSURE, SpeakerVerify.decide(c.accept - 0.05, 129, p))
        assertEquals(SpeakerVerify.Verdict.REJECTED, SpeakerVerify.decide(0.10, 200, p))
    }

    @Test fun strongV2ProfileIsNotWeak() {
        val v = profileWithPairwise(0.75).enrolled
        val p = SpeakerVerify.Profile(v + v.map { x -> x.copyOf() }, engine = SpkEngines.CAMPP)
        assertFalse(p.legacy)
        assertFalse(SpeakerVerify.weak(p))
        val acc = SpeakerVerify.acceptThreshold(p)
        assertEquals(maxOf(acc - p.params.rejectMargin, p.params.rejectFloor), SpeakerVerify.rejectThreshold(p), 1e-9)
    }

    @Test fun offReasons() {
        assertEquals("no voiceprint enrolled", SpeakerVerify.offReason(switchOn = false, enrolled = false, modelReady = false))
        assertEquals("switch off", SpeakerVerify.offReason(false, true, true))
        assertEquals("speaker model not downloaded", SpeakerVerify.offReason(true, true, false))
        assertEquals(null, SpeakerVerify.offReason(true, true, true))
    }

    @Test fun enrollGuardExpires() {
        EnrollGuard.begin(now = 1_000L)
        assertTrue(EnrollGuard.active(now = 2_000L))
        assertFalse(EnrollGuard.active(now = 1_000L + EnrollGuard.MAX_MS + 1))
        EnrollGuard.end()
        assertFalse(EnrollGuard.active(now = 2_000L))
    }

    // ─── مرحله‌ی دوم بیدارباش با متن Vosk (۱۷:۰۹:۲۱، ۱۷:۰۹:۳۳)
    @Test fun secondStageUsesVoskCommand() {
        assertEquals(WakeVerify.Decision.ACCEPT, WakeVerify.decideWithVosk(false, "آهنگ بذار", "آهنگ بذار"))
        assertEquals(WakeVerify.Decision.ASK_AGAIN, WakeVerify.decideWithVosk(false, "", "آهنگ بزار"))
        assertEquals(WakeVerify.Decision.REJECT, WakeVerify.decideWithVosk(false, "۱", ""))
        assertEquals(WakeVerify.Decision.REJECT, WakeVerify.decideWithVosk(false, "بارون میاد امروز", "آهنگ بذار"))
        assertEquals(WakeVerify.Decision.REJECT, WakeVerify.decideWithVosk(false, "سلام", "سلام"))   // یک کلمه کافی نیست
        // موزیک: همان قاعده‌ی قبلی
        assertEquals(WakeVerify.Decision.ACCEPT, WakeVerify.decideWithVosk(true, "صدا آهنگو قطعش کن", ""))
    }

    // ─── عددهای لاتین در گزارش
    @Test fun diagNumbersAscii() {
        assertEquals("delay=33.3ms ERLE=8.9dB", DiagText.asciiNumbers("delay=۳۳٫۳ms ERLE=۸٫۹dB"))
        assertEquals("ERLE=-5.4dB text=«۱»", DiagText.asciiNumbers("ERLE=-۵٫۴dB text=«۱»"))
        assertEquals("plain 12.5", DiagText.asciiNumbers("plain 12.5"))
    }
}
