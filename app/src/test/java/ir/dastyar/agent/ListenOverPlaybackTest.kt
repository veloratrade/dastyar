package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/** ۲.۲۳: گوش دادن وسط آهنگ پخش‌کننده‌ی خود ولورا (مکث/ادامه، میکروفون مرده، VAD با پخش مکث‌شده، تبدیل نرخ مرجع) */
class ListenOverPlaybackTest {

    // ───── مکث/ادامه‌ی پخش‌کننده‌ی ولورا (AssistantHold)
    @Test fun holdThenResumeWhenTurnEnds() {
        val h = AssistantHold()
        assertTrue(h.hold(playing = true))      // مکث همین حالا
        assertTrue(h.held)
        assertFalse(h.hold(playing = false))    // دوباره نه
        assertTrue(h.release())                 // پایان گفت‌وگو → ادامه
        assertFalse(h.held)
        assertFalse(h.release())
    }

    @Test fun explicitCommandCancelsAutoResume() {
        // «قطع کن» / «بعدی» / آهنگ تازه وسط گفت‌وگو: پخش را خود فرمان تعیین کرده، نباید خودکار ادامه بدهد
        val h = AssistantHold()
        h.hold(true)
        h.userAction()
        assertFalse(h.release())
    }

    @Test fun nothingPlayingNothingToResume() {
        val h = AssistantHold()
        assertFalse(h.hold(playing = false))
        assertFalse(h.release())
    }

    // ───── میکروفون مرده (فقط صفر)
    @Test fun silentCaptureDetectedAfterOneSecond() {
        val d = SilentCaptureDetector()
        repeat(49) { assertEquals(SilentCaptureDetector.Verdict.PENDING, d.feed(0.0, 20)) }
        assertEquals(SilentCaptureDetector.Verdict.DEAD, d.feed(0.0, 20))
        // تقریباً صفر هم مرده است
        val n = SilentCaptureDetector()
        var v = SilentCaptureDetector.Verdict.PENDING
        repeat(50) { v = n.feed(2.5, 20) }
        assertEquals(SilentCaptureDetector.Verdict.DEAD, v)
    }

    @Test fun quietRoomIsAlive() {
        val d = SilentCaptureDetector()
        var v = SilentCaptureDetector.Verdict.PENDING
        repeat(10) { v = d.feed(12.0, 20) }   // اتاق ساکت با VOICE_RECOGNITION
        assertEquals(SilentCaptureDetector.Verdict.ALIVE, v)
        // یک تق تنها میکروفون را «زنده» نمی‌کند
        val c = SilentCaptureDetector()
        c.feed(900.0, 20)
        repeat(49) { v = c.feed(0.0, 20) }
        assertEquals(SilentCaptureDetector.Verdict.DEAD, v)
    }

    // ───── تصمیم‌های ضبط نوبت
    @Test fun pausedOwnPlayerMeansNormalCapture() {
        MicPolicy.resetMemory()
        val p = TurnAudio.plan(ownPlaying = false, ownRefLive = false, otherAudible = false, maxMs = 30_000)
        assertEquals(MicPolicy.VOICE_RECOGNITION, p.sources.first())
        assertTrue(p.trustPrior)
        assertFalse(p.playbackSafeEnd)
        assertFalse(p.ownAec)
        assertEquals(30_000L, p.maxMs)
    }

    @Test fun audiblePlaybackGetsSafeEndAndNoPriorCap() {
        val o = TurnAudio.plan(ownPlaying = true, ownRefLive = true, otherAudible = false, maxMs = 30_000)
        assertTrue(o.ownAec)
        assertEquals(MicPolicy.VOICE_RECOGNITION, o.sources.first())
        assertFalse(o.trustPrior)
        assertTrue(o.playbackSafeEnd)
        assertEquals(TurnAudio.PLAYBACK_MAX_MS, o.maxMs)
        val x = TurnAudio.plan(ownPlaying = false, ownRefLive = false, otherAudible = true, maxMs = 30_000)
        assertFalse(x.ownAec)
        assertEquals(MicPolicy.VOICE_COMMUNICATION, x.sources.first())
        assertFalse(x.trustPrior)
    }

    /** ریشه‌ی ۲.۲۲: نویز اتاق ساکت از نوبت قبل سقف کالیبراسیون بود، پس آهنگ «صحبت» حساب می‌شد و ضبط تمام نمی‌شد */
    @Test fun quietPriorTurnsMusicIntoSpeechOnlyWhenTrusted() {
        val music = 1500.0
        val trusted = VadGate(prior = 100.0)
        var loudTrusted = 0
        repeat(50) { if (trusted.feed(music * (0.8 + 0.4 * ((it % 5) / 4.0)), false)) loudTrusted++ }
        assertTrue("with a quiet-room prior the song itself crosses the threshold", loudTrusted > 25)
        val untrusted = VadGate(prior = 0.0)
        var loud = 0
        repeat(50) { if (untrusted.feed(music * (0.8 + 0.4 * ((it % 5) / 4.0)), false)) loud++ }
        assertEquals(0, loud)
    }

    @Test fun speechEndsOverAudiblePlayback() {
        val e = PlaybackSpeechEnd()
        // گوینده (۴۰۰۰) روی آهنگ (۱۲۰۰ که همیشه «بلند» است)
        var ended = false
        repeat(50) { ended = ended || e.feed(4000.0, true, 20) }
        assertFalse(ended)
        var ms = 0
        while (!ended && ms < 5000) { ended = e.feed(1200.0, true, 20); ms += 20 }
        assertTrue(ended)
        assertTrue("ended after $ms ms", ms in 1000..1400)
    }

    @Test fun utteranceResetIsLaterWhenEchoIsCancelled() {
        assertTrue(WakeArm.shouldResetUtterance(true, 80))
        assertFalse(WakeArm.shouldResetUtterance(true, 80, aecClean = true))
        assertTrue(WakeArm.shouldResetUtterance(true, 150, aecClean = true))
        assertFalse(WakeArm.shouldResetUtterance(false, 500, aecClean = false))
        assertTrue(WakeArm.REFEED_FRAMES >= 5)
    }

    // ───── تبدیل نرخ مرجع به ۱۶ کیلوهرتز
    private fun resample(rate: Int, freq: Double, secs: Double): DoubleArray {
        val r = Resampler16k(rate)
        val n = (rate * secs).toInt()
        val out = ArrayList<Double>()
        val buf = DoubleArray(4096)
        var i = 0
        while (i < n) {
            val take = minOf(1000, n - i)
            val chunk = DoubleArray(take) { 10000 * sin(2 * PI * freq * (i + it) / rate) }
            val got = r.process(chunk, take, buf)
            for (k in 0 until got) out.add(buf[k])
            i += take
        }
        return out.toDoubleArray()
    }

    private fun rms(x: DoubleArray, from: Int, to: Int): Double { var s = 0.0; for (i in from until to) s += x[i] * x[i]; return sqrt(s / (to - from)) }

    @Test fun resamplerKeepsInBandAndRemovesAboveNyquist() {
        for (rate in listOf(44100, 48000, 22050)) {
            val out = resample(rate, 1000.0, 1.0)
            assertTrue("count ${out.size} at $rate", out.size in 15900..16000)
            // دامنه‌ی سینوس ۱۰۰۰۰ → RMS ≈ ۷۰۷۱
            assertEquals(7071.0, rms(out, 2000, 14000), 150.0)
            // بسامد درست: صفرگذرها حدود ۲۰۰۰ در ثانیه
            var zc = 0
            for (k in 2001 until 14000) if ((out[k - 1] < 0) != (out[k] < 0)) zc++
            assertEquals(1500.0, zc.toDouble(), 10.0)   // ۱۲۰۰۰ نمونه = ۰٫۷۵ ثانیه
        }
        // ۱۲ کیلوهرتز (بالای نایکوئیست ۱۶ کیلوهرتز) نباید به باند پایین تا بخورد
        val hi = resample(44100, 12000.0, 1.0)
        assertTrue(rms(hi, 2000, 14000) < 300.0)
        // ۱۶ کیلوهرتز: بدون تغییر
        val same = resample(16000, 1000.0, 0.5)
        assertEquals(8000, same.size)
    }

    @Test fun resamplerOutputIsAlignedInTime() {
        // پالس در ثانیه‌ی ۰٫۵ ورودی ۴۴۱۰۰ → پالس در نمونه‌ی ۸۰۰۰ خروجی
        val r = Resampler16k(44100)
        val inp = DoubleArray(44100); inp[22050] = 30000.0
        val out = DoubleArray(20000)
        val got = r.process(inp, inp.size, out)
        var best = 0
        for (k in 0 until got) if (out[k] > out[best]) best = k
        assertTrue("peak at $best", kotlin.math.abs(best - 8000) <= 1)
    }
}
