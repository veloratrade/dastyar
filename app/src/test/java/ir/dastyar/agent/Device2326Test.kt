package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ۲.۳۲.۶: رفع‌های لاگ‌های گوشی ۲.۳۲.۵ (docs/specs/device-2.32.5-fixes.md).
 */
class Device2326Test {

    // ───── ۱. «سارا سارا»: فقط اسم، نه درخواست یک‌کلمه‌ای به مدل
    @Test fun nameOnly_repeatedNameIsNeverAModelRequest() {
        val p = "سارا"
        // تا ۲.۳۲.۵ فقط اولین اسم برداشته می‌شد ⇒ «سارا» به مدل (لاگ ۱۷:۱۹:۴۲ «route: quick (short (1 words))»)
        assertEquals("سارا", VoiceText.stripWake("سارا سارا", p))
        assertEquals("", NameOnly.stripAll("سارا سارا", p))
        assertEquals("آهنگ بذار", NameOnly.stripAll("سارا سارا آهنگ بذار", p))
        assertTrue(NameOnly.isNameOnly("سارا سارا", p))
        assertTrue(NameOnly.isNameOnly("سارا جان", p))
        assertTrue(NameOnly.isNameOnly("ساره، سارا", p))
        assertFalse(NameOnly.isNameOnly("سارا اسکرین شات بگیر", p))
        assertFalse(NameOnly.isNameOnly("سارا سلام", p))          // «سلام» همان مسیر جواب حضور محلی
        assertFalse(NameOnly.isNameOnly("", p))
        // Vosk بعد از اسم حرف واقعی شنیده بود ⇒ یک بار رونویسی دوباره، بی زمینه
        val vosk = "بودی سارا سارا داده بود دعای اجبار دروغ"
        assertTrue(NameOnly.voskHadMore(vosk, p))
        assertEquals(listOf("داده", "بود", "دعای", "اجبار", "دروغ"), NameOnly.voskTailWords(vosk, p))
        assertFalse(NameOnly.voskHadMore("سارا", p))
        assertFalse(NameOnly.voskHadMore("سارا جان", p))
        assertEquals(NameOnly.Step.RETRANSCRIBE, NameOnly.step(true, null, p))
        assertEquals(NameOnly.Step.GREET, NameOnly.step(false, null, p))
        assertEquals(NameOnly.Step.GREET, NameOnly.step(true, "سارا سارا", p))
        assertEquals(NameOnly.Step.GREET, NameOnly.step(true, "", p))
        assertEquals(NameOnly.Step.USE_RETRANSCRIPT, NameOnly.step(true, "سارا سارا اسکرین شات بگیر", p))
    }

    // ───── ۲. اقدام از صدای آلوده / جمله‌ی حدسی ⇒ رونویسی بی‌زمینه، ناهم‌خوان ⇒ یک سؤال
    @Test fun actionSafety_contaminatedOrUncertainActionIsVerified() {
        // لاگ ۱۷:۱۹:۵۶: uncertain=آهنگ بذارم→آهنگ بذارم(0.90) — کل جمله حدسی
        val g = listOf(SttContext.Guess("آهنگ بذارم", "آهنگ بذارم", 0.90))
        assertTrue(ActionSafety.phraseUncertain("آهنگ بذارم", g))
        assertFalse(ActionSafety.phraseUncertain("به علی رضایی زنگ بزن لطفا", listOf(SttContext.Guess("رضائی", "رضایی", 0.7))))
        assertFalse(ActionSafety.phraseUncertain("آهنگ بذارم", emptyList()))
        assertTrue(ActionSafety.isAction("آهنگ بذارم"))
        assertTrue(ActionSafety.isAction("بعدی"))
        assertTrue(ActionSafety.isAction("اسکرین شات بگیر"))
        assertFalse(ActionSafety.isAction("هوا چطوره"))
        assertEquals(ActionSafety.Gate.VERIFY, ActionSafety.decide(isAction = true, contaminated = true, phraseUncertain = false))
        assertEquals(ActionSafety.Gate.VERIFY, ActionSafety.decide(isAction = true, contaminated = false, phraseUncertain = true))
        assertEquals(ActionSafety.Gate.RUN, ActionSafety.decide(isAction = false, contaminated = true, phraseUncertain = true))
        assertEquals(ActionSafety.Gate.RUN, ActionSafety.decide(isAction = true, contaminated = false, phraseUncertain = false))
        // رونویسی بی‌زمینه چیز دیگری شنید ⇒ سؤال درباره‌ی همان (نه اجرای آهنگ)
        val a = ActionSafety.afterVerify("آهنگ بذارم", "اسکرین شات بگیر")
        assertTrue(a is ActionSafety.After.Confirm)
        assertEquals("اسکرین شات بگیر؟", (a as ActionSafety.After.Confirm).question)
        assertEquals("اسکرین شات بگیر", a.text)
        assertEquals(ActionSafety.After.Run("آهنگ بذارم"), ActionSafety.afterVerify("آهنگ بذارم", "آهنگ بذارم."))
        assertEquals(ActionSafety.After.Run("بعدی"), ActionSafety.afterVerify("بعدی", "برو بعدی"))
        val noPlain = ActionSafety.afterVerify("آهنگ بذارم", null)
        assertEquals("آهنگ بذارم؟", (noPlain as ActionSafety.After.Confirm).question)
        // صدای آلوده: بی آهنگ‌های اخیر و بی نوبت‌های قبلی
        val turns = listOf(SttContext.Turn("user", "یه آهنگ بذار"), SttContext.Turn("assistant", "پخش شد"))
        val (t2, v2) = ActionSafety.contextFor(true, turns, listOf("سارا", "علی", "Day Night 05", "تلگرام"), listOf("Day Night 05"))
        assertTrue(t2.isEmpty())
        assertEquals(listOf("سارا", "علی", "تلگرام"), v2)
        assertEquals(turns, ActionSafety.contextFor(false, turns, listOf("x"), listOf("x")).first)
    }

    @Test fun screenshot_isALocalOneStepCommand() {
        listOf("اسکرین‌شات بگیر", "اسکرین شات بگیر", "یه اسکرین شات بگیر", "اسکرینشات بگیر", "از صفحه عکس بگیر", "عکس از صفحه بگیر",
            "ولورا اسکرین شات بگیر", "screenshot بگیر", "اسکرین شات").forEach { assertTrue(it, ScreenshotIntent.matches(it)) }
        listOf("اسکرین رکورد بگیر", "اسکرین شات‌ها رو نشون بده", "آهنگ بذارم", "عکس بگیر", "اسکرین شات رو برای علی بفرست").forEach { assertFalse(it, ScreenshotIntent.matches(it)) }
        assertEquals(FastIntent.Intent.Screenshot, FastIntent.parse("اسکرین‌شات بگیر"))
        assertEquals(FastIntent.Intent.Screenshot, FastIntent.parse("عکس از صفحه بگیر"))
        assertTrue(RequestRoute.isDeviceCommand("عکس از صفحه بگیر"))
        assertEquals(RequestRoute.Mode.QUICK, RequestRoute.classify("اسکرین‌شات بگیر"))
    }

    // ───── ۳. حرف وسط کار با صدای «رد» روی صدای تمیز اجرا نمی‌شود
    @Test fun ownerGate_rejectedDuringTaskIsNotExecuted() {
        fun d(duringTask: Boolean, contaminated: Boolean = false, score: Double = 0.24, frames: Int = 118) = OwnerGate.decide(OwnerGate.Input(
            lockOn = true, verdict = SpeakerVerify.Verdict.REJECTED, ownerScore = score, frames = frames, accept = 0.45, reject = 0.33,
            newSession = false, sessionSpeaker = OwnerGate.Who.OWNER, contaminated = contaminated, duringTask = duringTask))
        // لاگ ۱۷:۲۰:۰۲: score=0.24 frames=118 «owner session: not clearly another voice» ⇒ صف ⇒ اجرا
        assertEquals(OwnerGate.Who.IGNORE, d(true).who)
        assertTrue(d(true).reason.contains("during task"))
        // نوبت اصلی گفت‌وگو: همان سیاست امن ۲.۳۲.۲ (امتیاز جمله‌ی کوتاه قابل اتکا نیست)
        assertEquals(OwnerGate.Who.OWNER, d(false).who)
        // صدای آلوده (حرف روی صدای ولورا) هرگز «صدای دیگر» نیست
        assertEquals(OwnerGate.Who.OWNER, d(true, contaminated = true).who)
        // گفتار خیلی کوتاه (زیر حداقل سنجش) هم رد نمی‌شود
        assertEquals(OwnerGate.Who.OWNER, d(true, frames = 40).who)
        assertEquals(OwnerGate.Who.OWNER, d(true, score = 0.40).who)
    }

    // ───── A. ولورا صدای خودش را قطع نمی‌کند
    @Test fun selfSoundHold_earconAndUnreferencedStartDoNotBargeIn() {
        val t0 = 10_000L
        // لاگ ۱۷:۲۵:۰۵: speak در t0، صدای امضای «پایان کار» ۶۲۰ میلی‌ثانیه، شروع «حرف» در t0+247 با ref=-1
        assertTrue(SelfSoundHold.hold(t0 + 247, t0 + 620, true, t0, -1.0))
        assertTrue(SelfSoundHold.hold(t0 + 800, t0 + 620, true, t0, 5000.0))      // تا پایان صدای امضا + حاشیه
        // بی صدای امضا: ۸۰۰ میلی‌ثانیه‌ی اول حرف بی مرجع زنده
        assertTrue(SelfSoundHold.hold(t0 + 300, 0L, true, t0, -1.0))
        assertFalse(SelfSoundHold.hold(t0 + 900, 0L, true, t0, -1.0))
        // قطع واقعی با مرجع زنده (لاگ ۱۷:۱۹:۵۰، ref=2119، ۶۷٪) همچنان مجاز
        assertFalse(SelfSoundHold.hold(t0 + 300, 0L, true, t0, 2119.0))
        assertFalse(SelfSoundHold.hold(t0 + 300, 0L, false, 0L, -1.0))
        // پژواک خودش بود ⇒ جواب دوباره (۱۱٪ پخش شده ⇒ کل جواب)
        assertEquals("کل جواب", SelfSoundHold.replayText("کل جواب", "جواب", 0.11))
        assertEquals("بقیه", SelfSoundHold.replayText("اول و بقیه", "بقیه", 0.6))
        assertNull(SelfSoundHold.replayText("", "x", 0.1))
    }

    // ───── C. فهرست توانایی‌ها بعد از برداشت اشتباه
    @Test fun capabilityList_isReplacedByOneShortQuestion() {
        val reply = "ببخشید، اشتباه متوجه شدم. من می‌تونم کارهای زیادی انجام بدم، مثل پیام دادن و پخش آهنگ… هر چی لازم داری بگو تا انجام بدم."
        val fix = CapabilityGuard.replace(reply, "نه نه گوش بده منظورم این نبود", afterCorrection = true)
        assertNotNull(fix)
        assertTrue(fix!!.first.endsWith("؟"))
        assertTrue(WakeMatcher.tokens(fix.first).size <= 12)
        assertNull(CapabilityGuard.replace(reply, "چه کارهایی می‌تونی بکنی؟", afterCorrection = false))
        assertNull(CapabilityGuard.replace("آهنگ رو پخش کردم.", "آهنگ بذار", afterCorrection = false))
        assertTrue(RetractCue.detect("نه نه گوش بده منظورم این نبود"))
        val prompt = NaturalTalk.promptBlock()
        assertTrue(prompt.contains("فهرست توانایی"))
        assertTrue(RetractCue.HINT.contains("فهرست توانایی"))
    }

    // ───── wake: نشنیدن اسم — لاگ سطح صدا و حدس‌ها، املای دیگر اسم، بهره‌ی صدای آرام، کف نویز
    @Test fun wake_levelLogFuzzyNameGainAndNoiseFloor() {
        val p = "سارا"
        assertFalse(WakeMatcher.spot(listOf("ساره هستی" to 100.0), p, 100))       // مرحله‌ی ۱ دقیق مثل قبل
        assertTrue(WakeMatcher.spotFuzzy(listOf("ساره هستی" to 100.0), p, 100))
        assertTrue(WakeMatcher.spotFuzzy(listOf("آره" to 100.0, "ساری آهنگ بذار" to 99.5), p, 100))
        assertFalse(WakeMatcher.spotFuzzy(listOf("آره باشه" to 100.0), p, 100))
        assertFalse(WakeMatcher.spotFuzzy(listOf("ساراها اومدن" to 100.0), p, 100))
        assertFalse(WakeMatcher.spotFuzzy(listOf("ولوره" to 100.0), "ولورا", 100))   // پیش‌فرض سخت‌گیر
        assertFalse(WakeMatcher.strongHit(true, listOf("ساره هستی" to 100.0), p))    // هرگز «مطمئن»: رونویسی ابری تأیید می‌کند
        assertTrue(WakeMatcher.hasWordsAfterWake(listOf("ساره آهنگ بذار" to 1.0), p))
        assertEquals("اهنگ بذار", WakeMatcher.textAfterWake("ساره آهنگ بذار", p))
        // سطح جمله
        val seg = WakeLevel.Segment()
        val quiet = ShortArray(1600) { i -> (if (i % 2 == 0) 500 else -500).toShort() }   // ≈ −36 dBFS
        repeat(10) { seg.feed(quiet, quiet.size) }
        assertEquals(-36.3, seg.voicedDbfs(), 0.5)
        assertEquals(0.0, seg.clipPct(), 0.0)
        val loud = ShortArray(1600) { 32767 }
        seg.feed(loud, loud.size)
        assertTrue(seg.clipPct() > 5.0)
        assertTrue(seg.describe(6.0).contains("clipped"))
        // بهره فقط برای صدای آرام، سقف ۱۲ dB، با محدودکننده
        assertEquals(12.0, WakeLevel.gainDb(listOf(-36.0, -37.0, -35.0)), 0.01)
        assertEquals(0.0, WakeLevel.gainDb(listOf(-25.0, -24.0, -26.0)), 0.0)
        assertEquals(0.0, WakeLevel.gainDb(listOf(-40.0)), 0.0)
        val out = WakeLevel.apply(ShortArray(4) { 20000 }, 4, 12.0, ShortArray(4))
        assertTrue(out.all { it.toInt() in 20001..32767 })
        // کف نویز: صدک ۲۵ سه ثانیه‌ی حرف (۴۰۶ ⇒ thr 1016) در برابر کف بلندمدت
        assertEquals(60.0, WakeLevel.noiseFloor(406.0, 60.0), 0.0)
        assertEquals(100.0, WakeLevel.noiseFloor(100.0, null), 0.0)
        assertEquals(20.0, WakeLevel.noiseFloor(100.0, 3.0), 0.0)
        assertTrue(WakeLevel.guesses(listOf("سال ها" to 1.0, "ساله" to 0.9)).contains("«ساله»"))
    }

    // ───── ۶. درخواست دوم: پیش‌فرض معقول بعد از نصب، تطبیقی از اولین نمونه، زود فقط بعد از بی‌جوابی
    @Test fun hedge_seededAfterInstall_adaptiveFromFirstSample() {
        val l = SttLatency()
        // لاگ ۲.۳۲.۵ (اولین اجرا بعد از نصب): «no answer … after 1503ms → second request» چهار بار در یک دقیقه
        assertEquals("seeded", SttPolicy.hedgeReason(l, "m"))
        assertEquals(SttLatency.SEED_STT_MS, SttPolicy.hedgeAfter(l, "m", 2100))
        assertTrue(SttPolicy.hedgeAfter(l, "m", 12000) in SttLatency.SEED_STT_MS..SttLatency.HEDGE_MAX_MS)
        // مدل اول یک بار «باخت» (۲۹۶۴ میلی‌ثانیه برای ۵۶۰۰ میلی‌ثانیه صدا): از همین نمونه تطبیقی، نه باز ۱٫۵ ثانیه
        l.recordLoss("m", 2964, 5600)
        assertEquals("adaptive", SttPolicy.hedgeReason(l, "m"))
        assertTrue(SttPolicy.hedgeAfter(l, "m", 2100) >= SttLatency.HEDGE_MIN_MS)
        // بی‌جوابی واقعی ⇒ ۱۰ دقیقه زود
        val now = System.currentTimeMillis(); l.markTimeout(now)
        assertEquals(SttPolicy.COLD_HEDGE_MS, SttPolicy.hedgeAfter(l, "m", 2100, now + 1000))
        // مسیر سریع بی نمونه: ۳٫۵ ثانیه (نه ۲٫۵)
        assertEquals(SttLatency.QUICK_SEED_MS, SttLatency().hedgeMs("q", SttLatency.QUICK_SEED_MS, 0L, SttLatency.QUICK_MIN_MS, SttLatency.QUICK_MAX_MS))
        val k = SttLatency(); k.record("q", 4100)
        assertTrue(k.hedgeMs("q", SttLatency.QUICK_SEED_MS, 0L, SttLatency.QUICK_MIN_MS, SttLatency.QUICK_MAX_MS) >= 5000L)
        // ذخیره ⇒ بعد از باز شدن دوباره هم تطبیقی
        val q = SttLatency(); q.load(l.dump())
        assertEquals(1, q.samples("m"))
    }

    // ───── B و ۵. ردپای «توقف» و متن هر نوبت
    @Test fun diagnostics_stopSourceAndTurnText() {
        val line = StopTrace.line("floating orb long-press", running = true, sessionActive = true, speaking = false, stage = "thinking", queued = 1, request = "اسکرین شات بگیر")
        assertTrue(line.contains("floating orb long-press"))
        assertTrue(line.contains("queue=1"))
        assertEquals(81, TurnText.clip("ا".repeat(200)).length)
        assertEquals("a b", TurnText.clip(" a\nb "))
    }
}
