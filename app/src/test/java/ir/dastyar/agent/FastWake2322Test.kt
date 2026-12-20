package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ۲.۳۲.۲: بیدار شدن فوری (FastWake، StageTiming، SttLatency) و قفل صدای امن (ClipAudit، OwnerGate با صدای آلوده، تطبیق از
 * نوبت‌های تمیز). عددها از گزارش گوشی SM-A266B روی ۲.۳۲.۱ (۱۴:۰۰–۱۴:۰۳).
 */
class FastWake2322Test {
    private val acc = 0.45
    private val rej = 0.33

    // ───── مسیر سریع بیدارباش
    @Test fun bareName_cleanFinalStrong_greetsNow() {
        // ۱۴:۰۱:۱۹ «final: name in guess #1/1» بی پخش → همین حالا سلام، بی انتظار برای دستور و بی رونویسی ابری اسم
        assertEquals(FastWake.Path.BARE_NOW, FastWake.decide(final = true, strong = true, nameOnlyUtt = true, playback = false))
        // دستور در همان نفس، حدس دوم، ناتمام، روی پخش، یا نتیجه‌ی تحمیلی: مسیر قبلی
        assertEquals(FastWake.Path.CAPTURE, FastWake.decide(true, true, false, false))
        assertEquals(FastWake.Path.CAPTURE, FastWake.decide(true, false, true, false))
        assertEquals(FastWake.Path.CAPTURE, FastWake.decide(false, true, true, false))
        assertEquals(FastWake.Path.CAPTURE, FastWake.decide(true, true, true, playback = true))
        assertEquals(FastWake.Path.CAPTURE, FastWake.decide(true, true, true, false, forced = true))
    }

    @Test fun nameOnly_beepEchoIsNotACommand() {
        // لاگ ۲.۳۲.۱: voiced=200–300ms (پژواک بوق/ته آهنگ) بی هیچ کلمه‌ی Vosk → «فقط اسم» (قبلاً مسیر کند سریالی)
        assertTrue(FastWake.nameOnlyAfterCapture(captureNameOnly = false, inline = false, wordsAfter = false, voicedMs = 300, startedByWords = false))
        assertTrue(FastWake.nameOnlyAfterCapture(false, false, false, 200, false))
        assertTrue(FastWake.nameOnlyAfterCapture(true, false, false, 0, false))
        // دستور واقعی: کلمه‌های Vosk یا صدای بلند کافی
        assertFalse(FastWake.nameOnlyAfterCapture(false, false, true, 300, false))
        assertFalse(FastWake.nameOnlyAfterCapture(false, false, false, 300, true))
        assertFalse(FastWake.nameOnlyAfterCapture(false, false, false, 1200, false))
        assertFalse(FastWake.nameOnlyAfterCapture(true, true, false, 0, false))
    }

    @Test fun plan_bareNameIsSerialFeedbackThenListen_noCloud() {
        val p = FastWake.plan(FastWake.Path.BARE_NOW, greetingCached = true, nameOnly = true, strong = true, lockOn = true)
        assertEquals(listOf(FastWake.Step.ORB, FastWake.Step.GREETING_LOCAL, FastWake.Step.LISTEN), p.serial)
        assertTrue(p.parallel.isEmpty())
        assertFalse(FastWake.Step.CLOUD_STT_WAKE_CLIP in p.serial)
        // هنوز هیچ سلامی ذخیره نیست: بوق و فوراً گوش دادن (نه انتظار برای Live)
        val q = FastWake.plan(FastWake.Path.BARE_NOW, false, true, true, true)
        assertEquals(listOf(FastWake.Step.ORB, FastWake.Step.BEEP, FastWake.Step.LISTEN), q.serial)
        // اسم + دستور: رونویسی پشت هم (لازم است)، سنجش صدا هم‌زمان
        val r = FastWake.plan(FastWake.Path.CAPTURE, true, nameOnly = false, strong = true, lockOn = true)
        assertTrue(FastWake.Step.SPEAKER_CHECK in r.parallel)
        assertFalse(FastWake.Step.SPEAKER_CHECK in r.serial)
        // فقط اسم با مرحله‌ی ۱ نامطمئن: بررسی ابری اسم هم‌زمان با گوش دادن، نه پیش از آن
        val n = FastWake.plan(FastWake.Path.CAPTURE, true, nameOnly = true, strong = false, lockOn = true)
        assertEquals(listOf(FastWake.Step.CLOUD_NAME_CHECK), n.parallel)
        assertFalse(FastWake.Step.CLOUD_NAME_CHECK in n.serial)
        assertTrue(FastWake.plan(FastWake.Path.CAPTURE, true, true, strong = true, lockOn = true).parallel.isEmpty())
        assertFalse(FastWake.beepOnBare(true)); assertTrue(FastWake.beepOnBare(false))
    }

    @Test fun greetingPick_onlyCachedLines() {
        assertNull(WakeGreeting.pick(-1, 0L, 1_000_000L, 3, emptySet()))
        val only = WakeGreeting.pick(-1, 0L, 1_000_000L, 7, setOf(0))!!
        assertEquals(0, only.id)
        // قبلی ۰ بود و تنها همان ذخیره است: باز هم همان (سکوت بدتر از تکرار است)
        assertEquals(0, WakeGreeting.pick(0, 999_000L, 1_000_000L, 1, setOf(0))!!.id)
        // چند جمله‌ی ذخیره: هرگز تکرار پشت‌سرهم
        repeat(20) { r -> assertTrue(WakeGreeting.pick(2, 1L, 10_000_000L, r, setOf(1, 2, 3))!!.id != 2) }
        // صدا زدن دوباره زیر یک دقیقه: جمله‌ی کوتاه اگر ذخیره است
        repeat(10) { r -> assertTrue(WakeGreeting.pick(2, 990_000L, 1_000_000L, r, setOf(0, 1, 2, 3))!!.id in setOf(0, 1)) }
    }

    // ───── زمان‌سنجی مرحله‌ها
    @Test fun stageTiming_linesFromFakeClock() {
        var t = 1000L
        val st = StageTiming { t }
        assertNull(st.feedback("beep"))                    // پیش از بیدارباش چیزی ثبت نمی‌شود
        st.hit()
        t += 120; assertEquals("timing: hit→feedback 120ms (beep)", st.feedback("beep"))
        assertNull(st.feedback("again"))
        t += 90; assertEquals("timing: hit→greeting audio 210ms", st.greetingAudio())
        t += 1200; assertEquals("timing: hit→listening 1410ms", st.listening())
        assertNull(st.listening())
        t += 3000; st.captureEnded(600)                    // پایان واقعی حرف ۶۰۰ میلی‌ثانیه پیش از پایان ضبط
        t += 1500; assertEquals("timing: end-of-speech→stt 2100ms (end-of-speech wait 600ms)", st.sttDone())
        t += 700; assertEquals("timing: end-of-speech→first audio 2800ms (stt→first audio 700ms)", st.firstAudio())
        assertNull(st.firstAudio())
    }

    // ───── رونویسی: مدل سریع‌تر اول، درخواست دوم به‌موقع
    @Test fun sttLatency_ordersByRecentSpeed_andHedgesAdaptively() {
        val l = SttLatency()
        val plan = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
        assertEquals(plan, l.order(plan))                                 // نمونه کم: همان ترتیب
        assertEquals(2200L, l.hedgeMs("gemini-3.5-flash-lite", 2200L))    // نمونه کم: همان پیش‌فرض
        listOf(1851L, 2575L, 3957L, 3324L).forEach { l.record("gemini-3.5-flash-lite", it) }
        listOf(1200L, 1350L, 1300L).forEach { l.record("gemini-3.1-flash-lite", it) }
        assertEquals(listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite"), l.order(plan))
        val h = l.hedgeMs("gemini-3.1-flash-lite", 2200L)
        assertTrue("hedge $h", h in SttLatency.HEDGE_MIN_MS..2000L)
        // تفاوت کم: ترتیب عوض نمی‌شود (بی رفت‌وبرگشت)
        val m = SttLatency(); repeat(3) { m.record("a", 1500); m.record("b", 1400) }
        assertEquals(listOf("a", "b"), m.order(listOf("a", "b")))
        // مدل همیشه‌کند: درخواست دوم دیرتر، تا سقف
        val k = SttLatency(); repeat(3) { k.record("slow", 3000) }
        assertEquals(SttLatency.HEDGE_MAX_MS, k.hedgeMs("slow", 2200L))
        k.recordLoss("slow", 5000); assertTrue(k.typical("slow")!! > 3000.0)
    }

    // ───── بخش تمیز صدا
    @Test fun clipAudit_excludesOwnAudio() {
        // ۱۴:۰۱:۴۹ حرف وسط جواب ولورا (۸۴۰۰ میلی‌ثانیه، صدای خود ولورا در آن) → اصلاً سنجیده نمی‌شود
        val b = ClipAudit.forTurn(8400 * 32, bargeIn = true, ownAudioMs = 0)
        assertTrue(b.whole)
        // پخش‌کننده‌ی ولورا ۶۰۰ میلی‌ثانیه‌ی اول صدا داشت → از ۹۰۰ میلی‌ثانیه به بعد
        val o = ClipAudit.forTurn(1500 * 32, false, 600)
        assertTrue(o.partial); assertEquals(900 * 32, o.cleanFromBytes)
        assertEquals(ClipAudit.CLEAN, ClipAudit.forTurn(2260 * 32, false, 0))
        // ۱۴:۰۳:۰۱ بیدارباش روی آهنگ: پیش‌صدای ۲۳۰۰ میلی‌ثانیه با آهنگ → از ۲۶۰۰ به بعد
        val w = ClipAudit.forWake(4400 * 32, 2300 * 32, playbackAtHit = true)
        assertTrue(w.partial); assertEquals(2600 * 32, w.cleanFromBytes)
        assertTrue(ClipAudit.forWake(2000 * 32, 2000 * 32, true).whole)
        assertEquals(ClipAudit.CLEAN, ClipAudit.forWake(4500 * 32, 1400 * 32, false))
        assertFalse(ClipAudit.joinName(nameClean = false))
        assertTrue(ClipAudit.joinName(nameClean = true))
    }

    // ───── سیاست امن قفل صدا (سناریوهای واقعی گزارش)
    private fun gate(v: SpeakerVerify.Verdict, s: Double, frames: Int, newSession: Boolean, prev: OwnerGate.Who?, contaminated: Boolean = false,
                     unreliable: Boolean = false) =
        OwnerGate.decide(OwnerGate.Input(true, v, s, frames, acc, rej, newSession = newSession, sessionSpeaker = prev, contaminated = contaminated, unreliableAudio = unreliable))

    @Test fun ownerNeverRejectedOnContaminatedAudio() {
        // ۱۴:۰۱:۵۷ حرف وسط TTS: REJECTED 0.08، ۴۲۴ قاب، وسط گفت‌وگوی صاحب گوشی → جواب داده می‌شود
        assertEquals(OwnerGate.Who.OWNER, gate(V_REJ, 0.08, 424, false, OwnerGate.Who.OWNER, contaminated = true).who)
        // ۱۴:۰۳:۱۷ دستور اول بعد از سلام روی آهنگ: REJECTED 0.09، ۴۳۶ قاب، گفت‌وگوی تازه → پذیرفته، تأیید با نوبت تمیز بعدی
        val d = gate(V_REJ, 0.09, 436, true, null, contaminated = true)
        assertEquals(OwnerGate.Who.OWNER, d.who); assertTrue(d.pending)
        // ۱۴:۰۳:۲۵ بیدارباش روی آهنگ 0.16، ۳۸۳ قاب
        assertTrue(gate(V_REJ, 0.16, 383, true, null, contaminated = true).answer)
        // روی پخش با AEC ضعیف (۲.۳۲.۱ unreliableAudio) هم همین
        assertTrue(gate(V_REJ, 0.05, 300, false, OwnerGate.Who.OWNER, unreliable = true).answer)
    }

    @Test fun shortCleanSessionStart_acceptedPending() {
        // ۱۴:۰۱:۱۵ اسم ۶۰ قاب 0.37 (قبلاً «too short to verify» → بی‌صدا نادیده)
        val a = gate(V_UNS, 0.37, 60, true, null)
        assertEquals(OwnerGate.Who.OWNER, a.who); assertTrue(a.pending)
        // ۱۴:۰۱:۲۱ اسم ۵۴ قاب 0.12؛ ۱۴:۰۰:۵۳ ۴۲ قاب 0.04
        assertTrue(gate(V_UNS, 0.12, 54, true, null).answer)
        assertTrue(gate(V_UNS, 0.04, 42, true, null).answer)
        // ۹۳ قاب 0.41 (نامطمئن، تمیز)
        assertTrue(gate(V_UNS, 0.41, 93, true, null).answer)
        // رد با گفتار کمتر از ۲ ثانیه: «آشکارا دیگر» نیست
        assertTrue(gate(V_REJ, 0.10, 150, true, null).answer)
        assertFalse(gate(V_VER, 0.52, 183, true, null).pending)
    }

    @Test fun clearlyOtherVoice_stillIgnored() {
        // صدای تمیز، ۲ ثانیه گفتار یا بیشتر، زیر مرز رد: هم شروع گفت‌وگو و هم وسط آن
        assertEquals(OwnerGate.Who.IGNORE, gate(V_REJ, 0.10, 250, true, null).who)
        assertEquals(OwnerGate.Who.IGNORE, gate(V_REJ, 0.10, 250, false, OwnerGate.Who.OWNER).who)
        assertEquals("other voice", gate(V_REJ, 0.20, OwnerGate.CLEAR_OTHER_FRAMES, false, OwnerGate.Who.OWNER).reason)
        // نوبت کوتاه وسط گفت‌وگو هیچ‌وقت
        assertEquals(OwnerGate.Who.OWNER, gate(V_UNS, 0.02, 45, false, OwnerGate.Who.OWNER).who)
        // ۳۰۰ قاب ولی نامطمئن (بالای مرز رد) وسط گفت‌وگو: پذیرفته (۲.۳۲.۱ نادیده بود)
        assertEquals(OwnerGate.Who.OWNER, gate(V_UNS, 0.36, 300, false, OwnerGate.Who.OWNER).who)
    }

    @Test fun wakeHit_neverIgnoredUnderPlaybackOrShort() {
        // ۱۴:۰۲:۵۱ / ۱۴:۰۲:۵۶ / ۱۴:۰۳:۳۳ روی آهنگ 0.12/0.06/0.15 → دیگر نادیده نمی‌شود
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.12, 50, rej, false, false, Double.NaN, contaminated = true))
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.06, 130, rej, false, false, Double.NaN, contaminated = true))
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.06, 400, rej, false, false, Double.NaN, contaminated = true))
        // تمیز ولی کمتر از ۲ ثانیه گفتار
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.05, 130, rej, false, false, Double.NaN))
        // تمیز، ۲ ثانیه گفتار، زیر مرز رد: صدای دیگری (مثل ۲.۳۲.۰)
        assertTrue(OwnerGate.wakeHitIgnored(true, 0.05, 250, rej, false, false, Double.NaN))
    }

    @Test fun confirm_shortYesOfOwnerAccepted() {
        assertTrue(OwnerGate.confirmAccepted(true, false, V_UNS, 0.04, 30, rej, Double.NaN))
        assertTrue(OwnerGate.confirmAccepted(true, false, V_REJ, 0.10, 120, rej, Double.NaN))
        assertFalse(OwnerGate.confirmAccepted(true, false, V_REJ, 0.10, 250, rej, Double.NaN))
        assertTrue(OwnerGate.confirmAccepted(true, false, V_REJ, 0.10, 250, rej, Double.NaN, contaminated = true))
    }

    // ───── تطبیق نمایه با نوبت‌های تمیزِ مسیر واقعی
    private fun unit(vararg x: Float): FloatArray { val n = kotlin.math.sqrt(x.sumOf { (it * it).toDouble() }).toFloat(); return FloatArray(x.size) { x[it] / n } }

    @Test fun adaptation_onlyFromCleanVerifiedTurns_andRuntimeCluster() {
        // ثبت: خوشه‌ی تنگ (LOO بالا) حول محور ۱؛ نوبت‌های واقعی کمی آن‌طرف‌تر (دامنه‌ی دیگر)
        val en = (0 until 8).map { k -> unit(1f, 0.05f * (k % 3), 0.04f * (k % 2), 0f) }
        val p = SpeakerVerify.Profile(en, engine = SpkEngines.CAMPP)
        val accept = SpeakerVerify.acceptThreshold(p)
        assertTrue(SpeakerVerify.shouldAdapt(accept + 0.06, 180, p, unlocked = true))
        assertFalse(SpeakerVerify.shouldAdapt(accept + 0.06, 180, p, unlocked = true, clean = false))   // آلوده: هرگز
        assertFalse(SpeakerVerify.shouldAdapt(accept + 0.06, 120, p, unlocked = true))                // گفتار کم
        assertFalse(SpeakerVerify.shouldAdapt(accept + 0.01, 180, p, unlocked = true))                // نزدیک مرز
        // خوشه‌ی «مسیر واقعی»: با ۳ نمونه‌ی تطبیقی، نوبت واقعی بعدی امتیاز بیشتری می‌گیرد (نه کمتر)
        val runtime = listOf(unit(0.6f, 0.1f, 0f, 0.79f), unit(0.62f, 0.05f, 0.02f, 0.78f), unit(0.58f, 0.08f, 0f, 0.8f))
        val probe = unit(0.6f, 0.07f, 0.01f, 0.79f)
        val before = SpeakerVerify.score(probe, p)
        val p2 = runtime.fold(p) { acc2, v -> SpeakerVerify.adapt(acc2, v) }
        val after = SpeakerVerify.score(probe, p2)
        assertTrue("before=$before after=$after", after > before + 0.1)
        // کمتر از ۳ نمونه: فقط امتیاز ترکیبی قبلی
        val p1 = SpeakerVerify.adapt(p, runtime[0])
        assertEquals(SpeakerVerify.fused(probe, p1.all), SpeakerVerify.score(probe, p1), 1e-9)
        assertTrue(SpeakerVerify.ADAPT_MAX >= 12)
        // نمایه‌ی تطبیقی ذخیره و خوانده می‌شود
        assertEquals(3, SpeakerVerify.decode(SpeakerVerify.encode(p2)).adapted.size)
    }

    // ───── فقط قاب‌های گفتار برای بردار صدا
    @Test fun speechSpan_voicedDropsSilenceAndGaps() {
        val sr = 16000
        fun tone(ms: Int, amp: Int) = ShortArray(sr * ms / 1000) { ((amp * kotlin.math.sin(it * 0.3))).toInt().toShort() }
        val pcm = tone(500, 20) + tone(400, 8000) + tone(1000, 20) + tone(600, 8000) + tone(500, 20)
        val v = SpeechSpan.voiced(pcm)
        assertTrue("frames ${v.frames}", v.frames in 95..105)
        // ۱ ثانیه سکوتِ بین دو تکه حذف شد (فقط حاشیه‌ی ۳ قاب دو طرف هر تکه)
        val ms = v.pcm.size * 1000 / sr
        assertTrue("kept $ms ms", ms in 1000..1200)
        val span = SpeechSpan.analyze(pcm)
        assertTrue((span.end - span.start) * 1000 / sr > 1900)   // روش قبلی کل بازه را نگه می‌داشت
        assertEquals(0, SpeechSpan.voiced(ShortArray(0)).frames)
        assertNotNull(SpeechSpan.voiced(tone(300, 20)))
    }

    private val V_REJ = SpeakerVerify.Verdict.REJECTED
    private val V_UNS = SpeakerVerify.Verdict.UNSURE
    private val V_VER = SpeakerVerify.Verdict.VERIFIED
}
