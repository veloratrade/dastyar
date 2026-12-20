package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ۲.۳۲.۵: رفع‌های لاگ گوشی ۲.۳۲.۴، بازبینی ریشه‌ای قابلیت‌های موجود و شکاف‌های مشخصات شخصیت/صدا
 * (docs/specs/device-2.32.4-fixes.md، docs/specs/personality-voice-spec.md).
 */
class Device2325Test {

    // ───── ۱. اسم + دستور در یک نفس: پیش‌صدا تا شروع اسم/جمله
    @Test fun inlinePreRoll_keepsTheWholeCommandStart() {
        val fed = 60L * 1600   // ۶۰۰۰ میلی‌ثانیه در بافر (لاگ ۱۵:۵۷:۵۰: «pre-roll 1500ms of 6000ms»)
        val nameStart = fed - (5.8 * 16000).toLong()   // اسم ۲۰۰ میلی‌ثانیه بعد از شروع بافر
        // تا ۲.۳۲.۴: حاشیه‌ی ۳۰۰ میلی‌ثانیه جا نمی‌شد ⇒ null ⇒ برش انرژی ۱۵۰۰ میلی‌ثانیه
        assertNull(WakeLead.keepFromName(nameStart, fed, 60, 15))
        assertEquals(60, WakeLead.keepFromNameInline(nameStart, fed, 60))
        // اسم ۳ ثانیه پیش: بلندتر از برش انرژی هم مجاز است
        assertEquals(33, WakeLead.keepFromNameInline(fed - 48000, fed, 60))
        // زمان‌ها نمی‌خوانند (اسم پیش از بافر)
        assertNull(WakeLead.keepFromNameInline(fed - 70L * 16000, fed, 60))
        // برش انرژی: مکث ۸۰۰ میلی‌ثانیه‌ای وسط جمله دیگر جمله را نصف نمی‌کند
        val levels = List(20) { 900.0 } + List(8) { 40.0 } + List(30) { 900.0 }
        assertEquals(35, WakeLead.keepFrames(levels, 50.0, false))
        assertEquals(58, WakeLead.keepFramesInline(levels, 50.0, 35))
    }

    @Test fun wakeVerify_tailOnlyTranscriptIsNotAccepted() {
        val transcript = "اینا تایپ کرده بود و چه کاری انجام داد این دستور اجرا نکرد یه دستور دیگه اجرا کرد یعنی اشتباه دستورات اجرا میکنه"
        val vosk = "اهنگ رو قطع کن برو توی تلگرام درحالیکه اینو تایپ کرده و چه کاری انجام داد این دستور اجرا نکردی دستور دیگه اجرا کردیم یعنی اشتباه دستورات اجرا میکنم"
        assertEquals(WakeVerify.Decision.MISSING_START, WakeVerify.decideWithVosk(false, transcript, vosk))
        assertFalse(WakeVerify.coversStart(transcript, vosk))
        // رونویسی کامل اول دستور را دارد
        val full = "آهنگ رو قطع کن برو توی تلگرام درحالیکه اینو تایپ کرده و چه کاری انجام داد"
        assertTrue(WakeVerify.coversStart(full, vosk))
        assertEquals(WakeVerify.Decision.ACCEPT, WakeVerify.decideWithVosk(false, full, vosk))
        // رفتار قبلی برای دستور کوتاه
        assertEquals(WakeVerify.Decision.ACCEPT, WakeVerify.decideWithVosk(false, "آهنگ بذار", "آهنگ بذار"))
        assertEquals(WakeVerify.Decision.ASK_AGAIN, WakeVerify.decideWithVosk(false, "", "آهنگ بزار"))
        // بازیابی: رونویسی دوباره ← فرمان سریع بی‌خطر ← سؤال کوتاه
        assertEquals(WakeVerify.Recover.USE_RETRANSCRIPT, WakeVerify.recover(full, vosk, false))
        assertEquals(WakeVerify.Recover.LOCAL_FAST_INTENT, WakeVerify.recover(null, vosk, true))
        assertEquals(WakeVerify.Recover.ASK, WakeVerify.recover(transcript, vosk, false))
        assertTrue(WakeVerify.ASK_SHOWN.endsWith("."))   // ۲.۳۲.۷ (SelfLine R2): درخواست تکرار، نه سؤال بله/نه
    }

    // ───── ۲. بیدارباش بی دستور: هرگز بی‌صدا
    @Test fun emptyWakeCommand_greetsLikeBareName() {
        assertEquals(WakeEmpty.Step.GREET_THEN_LISTEN, WakeEmpty.step(true, true, null))
        assertEquals(WakeEmpty.Step.GREET_THEN_LISTEN, WakeEmpty.step(true, false, " "))
        assertEquals(WakeEmpty.Step.CONTINUE, WakeEmpty.step(true, false, "آهنگ بذار"))
        assertEquals(WakeEmpty.Step.CONTINUE, WakeEmpty.step(false, true, null))
        assertTrue(SessionTrace.silentEnd(fromWake = true, turns = 1, greeted = false, spoke = false, quietEnd = false))
        assertFalse(SessionTrace.silentEnd(true, 1, greeted = true, spoke = false, quietEnd = false))
        assertFalse(SessionTrace.silentEnd(true, 1, false, false, quietEnd = true))
        assertTrue(SessionTrace.strayCancel(jobActive = true, sessionActive = true))
        assertFalse(SessionTrace.strayCancel(jobActive = false, sessionActive = true))
        val st = arrayOf(StackTraceElement("ir.dastyar.agent.AgentService", "endVoiceSession", "AgentService.kt", 1),
            StackTraceElement("ir.dastyar.agent.MainActivity", "onClick", "MainActivity.kt", 120))
        assertEquals("MainActivity.onClick:120", SessionTrace.caller(st))
    }

    // ───── ۳. آهنگ خود ولورا با پژواک خودش مکث نمی‌شود
    @Test fun ownEcho_doesNotPauseOwnMusic() {
        assertFalse(OwnEchoPause.aecReady(delayLocked = true, warm = false, erleDb = 4.0))   // لاگ: ERLE ≈ 4 dB
        assertTrue(OwnEchoPause.aecReady(true, false, 6.5))
        assertFalse(OwnEchoPause.aecReady(false, true, 10.0))
        assertTrue(OwnEchoPause.aecReady(true, true, Double.NaN))
        // لاگ ۱۵:۵۴:۵۱: پژواک ۳۱۶۰ با آستانه‌ی ۱۱۱۸ (۲٫۸ برابر) دیگر شروع حرف نیست
        assertFalse(AecWarmup.onsetAllowed(3160.0, 1118.0, ownPlayback = true, aecConverged = false))
        assertTrue(AecWarmup.onsetAllowed(3500.0, 1118.0, ownPlayback = true, aecConverged = false))
        assertTrue(OwnEchoPause.voicedEvidence(true, 0.1, 900.0, 1000.0))
        assertFalse(OwnEchoPause.voicedEvidence(true, 0.1, 300.0, 1000.0))   // AEC بیشترش را برداشت = پژواک
        assertFalse(OwnEchoPause.voicedEvidence(true, 0.5, 900.0, 1000.0))   // خش/سنج
        assertFalse(OwnEchoPause.voicedEvidence(false, 0.1, 900.0, 1000.0))
        val g = OwnEchoPause.Gate()
        repeat(15) { assertFalse(g.feed(true, 20)) }   // ۳۰۰ میلی‌ثانیه (همان مقدار لاگ) کافی نیست
        repeat(4) { assertFalse(g.feed(true, 20)) }
        assertTrue(g.feed(true, 20))
        assertFalse(g.feed(true, 20))                  // فقط یک بار
    }

    // ───── ۴. زمان درخواست دوم از زمان‌های واقعی
    @Test fun hedge_adaptsToMeasuredLatencyAndPersists() {
        val l = SttLatency()
        listOf(2400L to 2000L, 2685L to 2100L, 2431L to 1220L, 2913L to 1920L).forEach { (ms, a) -> l.record("m", ms, a) }
        val h = SttPolicy.hedgeAfter(l, "m", 2000)
        assertTrue("hedge $h", h in 2800L..SttLatency.HEDGE_MAX_MS)   // تا ۲.۳۲.۴: ۱٫۵ ثانیه در هر نوبت
        assertEquals(SttLatency.HEDGE_MAX_MS, SttPolicy.hedgeAfter(l, "m", 12600))
        // بعد از یک بی‌جوابی: زود
        val now = System.currentTimeMillis(); l.markTimeout(now)
        assertEquals(SttPolicy.COLD_HEDGE_MS, SttPolicy.hedgeAfter(l, "m", 2000, now + 1000))
        assertNotEquals(SttPolicy.COLD_HEDGE_MS, SttPolicy.hedgeAfter(l, "m", 2000, now + AdaptiveHedge.AFTER_TIMEOUT_MS + 1))
        // ذخیره و بازخوانی (برنامه دوباره باز شد ⇒ شروع سرد نیست)
        val q = SttLatency(); q.load(l.dump())
        assertNotNull(q.typical("m"))
        assertEquals(SttPolicy.hedgeAfter(l, "m", 2000, now + AdaptiveHedge.AFTER_TIMEOUT_MS + 1), SttPolicy.hedgeAfter(q, "m", 2000))
        q.load("{not json"); q.load(null)
        // مسیر سریع: مدل ۳–۴ ثانیه‌ای دیگر در ۲٫۵ ثانیه درخواست دوم نمی‌گیرد
        val k = SttLatency(); listOf(3000L, 3000L, 3000L, 4010L).forEach { k.record("q", it) }
        assertTrue(k.hedgeMs("q", 2500L, 0L, SttLatency.QUICK_MIN_MS, SttLatency.QUICK_MAX_MS) >= 4000L)
        assertTrue(AdaptiveHedge.shouldEvictPool(now - 5 * 60_000L, now))
        assertFalse(AdaptiveHedge.shouldEvictPool(now - 60_000L, now))
        assertFalse(AdaptiveHedge.shouldEvictPool(0L, now))
        assertEquals(3.0, AdaptiveHedge.p75(listOf(1.0, 2.0, 3.0, 4.0))!!, 0.0)
    }

    // ───── ۵. پیش‌ساخت سلام، سلامِ سؤالی
    @Test fun prefetch_defersWhenAWakeStarts() {
        assertEquals(PrefetchDefer.Next.DEFER, PrefetchDefer.next(completed = false, idleNow = false))
        assertEquals(PrefetchDefer.Next.CONTINUE, PrefetchDefer.next(completed = false, idleNow = true))
        assertEquals(QuickKey.of("جانم؟", "جانم؟"), "جانم؟".hashCode())
        assertNotEquals(QuickKey.of("ولورا", "وِلورا"), QuickKey.of("ولورا", "وَلورا"))   // اصلاح تلفظ ⇒ فایل تازه
    }

    @Test fun greetingAnswer_commandIsNotAYes() {
        // لاگ ۱۵:۵۶:۴۱: «ببین گوش بده» → verdict=yes (به‌خاطر «بده»)
        assertEquals("yes", VoiceText.yesNoVerdict("ببین گوش بده"))
        assertNull(GreetAnswer.verdict("ببین گوش بده"))
        assertNull(GreetAnswer.verdict("آهنگ بعدی رو بذار"))
        assertEquals("yes", GreetAnswer.verdict("آره"))
        assertEquals("yes", GreetAnswer.verdict("آره بذارش"))
        assertEquals("no", GreetAnswer.verdict("نه"))
        val now = 10_000_000_000L
        val c = ContextGreeting.raw(ContextGreeting.Ctx(now, 15, person = "مریم", personAt = now - 60_000))
        val p = c.first { it.kind == ContextGreeting.Kind.PERSON }
        assertFalse(p.asks); assertFalse(p.shown.contains("؟ ") && p.shown.endsWith("؟"))
        // اسم خود دستیار هرگز «شخص» سلام نیست (لاگ: «باز کاری با سارا داری؟»)
        val s = ContextGreeting.raw(ContextGreeting.Ctx(now, 15, person = "سارا", personAt = now - 60_000, wakeName = "سارا"))
        assertTrue(s.none { it.kind == ContextGreeting.Kind.PERSON })
        assertTrue(ContextGreeting.isAssistant("ولورا", ""))
    }

    // ───── بازبینی ریشه‌ای
    @Test fun audit_correctionCueNoLongerFiresOnWordsEndingInNe() {
        assertFalse(CorrectionCue.detect("برو خونه بعد زنگ بزن"))
        assertFalse(CorrectionCue.detect("اون می‌تونه فردا بیاد"))
        assertFalse(CorrectionCue.detect("نه"))
        assertFalse(CorrectionCue.detect("نه مرسی"))
        assertTrue(CorrectionCue.detect("نه، اسمش سمانه‌ست"))
        assertTrue(CorrectionCue.detect("من دیگه گیاه‌خوار نیستم"))
        assertEquals(LearnCues.Kind.NONE, LearnCues.kind("برو خونه بعد زنگ بزن", natural = true))
        assertEquals(LearnCues.Kind.NONE, LearnCues.kind("نه", natural = true))
    }

    @Test fun audit_styleAndMoodMatchWholeWords() {
        assertFalse(StyleMirror.hasWord(" سارا آهنگ بذار ", "را "))
        assertFalse(StyleMirror.hasWord(" چرا نمیاد ", "را "))
        assertFalse(StyleMirror.hasWord(" دوباره بخون ", "اره"))
        assertTrue(StyleMirror.hasWord(" آهنگ را پخش کن ", "را "))
        assertEquals(1.0, StyleMirror.features("سارا آهنگ بعدی رو بذار", "سارا")!!.colloquial, 0.0)
        assertEquals(UserMood.Mood.NONE, UserMood.detect("فوتبال ببینیم"))
        assertEquals(UserMood.Mood.NONE, UserMood.detect("وای‌فای رو روشن کن"))
        assertEquals(UserMood.Mood.NONE, UserMood.detect("وایسا یه لحظه"))
        assertEquals(UserMood.Mood.SAD, UserMood.detect("مامانم فوت کرد"))
        assertEquals(UserMood.Mood.HUMOR, UserMood.detect("خخخخ خیلی باحال بود"))
    }

    @Test fun audit_icuCrashOf1221IsFixed() {
        // لاگ ۱۲:۲۱:۲۸ (۲.۳۰.۱): «\{([^{}\n]{1,70})}» در StageDirections ⇒ ICU PatternSyntaxException
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }
        val src = File(root, "ir/dastyar/agent/SpeechClean.kt").readText()
        assertFalse(src.contains("{1,\$MAXC})}\")"))
        assertTrue(src.contains("{1,\$MAXC})\\\\}\")"))
        assertEquals("سلام", StageDirections.strip("{با لبخند} سلام").trim())
    }

    // ───── شخصیت و صدا (personality-voice-spec)
    @Test fun mood_newKinds() {
        assertEquals(UserMood.Mood.TIRED, UserMood.detect("خیلی خسته‌ام، فقط بگو ساعت چنده"))
        assertEquals(UserMood.Mood.ANXIETY, UserMood.detect("استرس دارم فردا امتحان دارم"))
        assertEquals(UserMood.Mood.FRUSTRATION, UserMood.detect("چند بار گفتم، کلافه شدم"))
        assertEquals(UserMood.Mood.CONFUSION, UserMood.detect("اصلا نمی‌فهمم یعنی چی"))
        assertEquals(UserMood.Mood.EXCITEMENT, UserMood.detect("وای خدا دارم میرم کنسرت، خیلی هیجان دارم"))
        assertEquals(UserMood.Mood.RELIEF, UserMood.detect("آخیش خیالم راحت شد"))
        assertEquals(UserMood.Mood.CURIOSITY, UserMood.detect("برام سواله این چطوری کار می‌کنه"))
        assertEquals(UserMood.Mood.DISAPPOINTMENT, UserMood.detect("حیف شد، توقع نداشتم"))
        assertEquals(UserMood.Mood.NONE, UserMood.detect("ساعت چنده"))
        // یک نشانه = حدس، نه قطعی
        assertEquals(UserMood.Confidence.LOW, UserMood.read("استرس دارم").confidence)
    }

    @Test fun mood_voiceCuesAreOnlyASoftSignal() {
        val base = VoiceBaseline(); repeat(5) { base.update(2.5, -28.0) }
        assertTrue(base.ready())
        val fastLoud = VoiceCues.cue(words = 12, voicedMs = 3000, dbfs = -22.0, base = base)!!
        assertTrue(fastLoud.fastLoud)
        assertEquals(UserMood.Mood.NONE, UserMood.read("ساعت چنده", fastLoud).mood)   // صدا به‌تنهایی هرگز
        val a = UserMood.read("لعنتی باز خراب شد", fastLoud)
        assertEquals(UserMood.Mood.ANGER, a.mood); assertEquals(UserMood.Confidence.HIGH, a.confidence); assertTrue(a.voiceSupported)
        val slowQuiet = VoiceCues.cue(4, 3000, -36.0, base)!!
        assertTrue(slowQuiet.slowQuiet)
        assertEquals(UserMood.Confidence.HIGH, UserMood.read("حال ندارم", slowQuiet).confidence)
        assertNull(VoiceCues.cue(2, 3000, -28.0, base))          // نوبت کوتاه
        assertNull(VoiceCues.cue(10, 3000, -28.0, VoiceBaseline()))   // پایه آماده نیست
        val b2 = VoiceBaseline.decode(base.encode()); assertEquals(base.n, b2.n); assertEquals(base.wps, b2.wps, 1e-9)
        // بلندی قاب‌های گفتار: سینوس با دامنه‌ی ۳۲۷۷ ≈ −۲۳ dBFS
        val pcm = ByteArray(32000)
        for (i in 0 until 16000) { val v = (3277 * Math.sin(2 * Math.PI * 200 * i / 16000.0)).toInt(); pcm[2 * i] = (v and 0xff).toByte(); pcm[2 * i + 1] = (v shr 8).toByte() }
        val d = VoiceCues.voicedDbfs(pcm)
        assertTrue("dbfs $d", d in -24.0..-22.0)
    }

    @Test fun tone_mapsMoodsAndLaughLevels() {
        assertEquals(Tone.GENTLE, ToneGuard().decide(null, "خیلی خسته‌ام"))
        assertEquals(Tone.REASSURING, ToneGuard().decide(null, "استرس دارم"))
        assertEquals(Tone.FIRM_CALM, ToneGuard().decide(Tone.AMUSED, "کلافه شدم از دستش"))
        assertEquals(Tone.EXCITED, ToneGuard().decide(null, "وای خدا خیلی هیجان دارم"))
        assertEquals(Tone.EXCITED, ToneGuard().decide(Tone.NEUTRAL, "خیلی هیجان دارم"))
        val g = ToneGuard()
        assertEquals(Tone.AMUSED, g.decide(Tone.AMUSED, "خخخخخخ خیلی باحال بود")); assertEquals(Laugh.ENTHUSIASTIC, g.lastLaugh)
        repeat(4) { g.decide(null, "ساعت چنده") }
        assertEquals(Tone.AMUSED, g.decide(Tone.AMUSED, "خخخخخ")); assertEquals(Laugh.FRIENDLY, g.lastLaugh)   // پرشور کمیاب است
        val g2 = ToneGuard(); g2.decide(Tone.AMUSED, "یه جوک بگو"); assertEquals(Laugh.CHUCKLE, g2.lastLaugh)
        val g3 = ToneGuard(); g3.decide(Tone.AMUSED, "ساعت چنده"); assertEquals(Laugh.SUBTLE, g3.lastLaugh)
        val g4 = ToneGuard(); assertEquals(Tone.GENTLE, g4.decide(Tone.AMUSED, "خیلی ناراحتم")); assertEquals(Laugh.NONE, g4.lastLaugh)
        // خنده‌ی پشت‌سرهم ⇒ فقط لبخند
        val g5 = ToneGuard(); g5.decide(Tone.AMUSED, "خخخ"); assertEquals(Tone.CHEERFUL, g5.decide(Tone.AMUSED, "خخخ")); assertEquals(Laugh.SUBTLE, g5.lastLaugh)
    }

    @Test fun moodHint_retract_andPromptRules() {
        val tired = MoodHint.note(UserMood.read("خیلی خسته‌ام"))!!
        assertTrue(tired.contains("کوتاه"))
        assertTrue(SpeechGuard.forSpeech(tired).text.isBlank())   // اگر مدل تکرارش کرد خوانده نمی‌شود
        assertNull(MoodHint.note(UserMood.read("ساعت چنده")))
        assertTrue(RetractCue.detect("نه نه گوش بده منظورم این نبود"))
        assertTrue(RetractCue.detect("اشتباه فهمیدی"))
        assertFalse(RetractCue.detect("نه نه"))
        assertFalse(RetractCue.detect("گوش بده"))
        val p = NaturalTalk.promptBlock()
        for (k in listOf("بله‌قربان‌گو", "مگر نتیجه‌ی ابزار", "منظورم این نبود", "سؤال ساده", "هوش مصنوعی")) assertTrue(k, p.contains(k))
        assertTrue(Expressive.LIVE_RULE.contains("چهار اندازه"))
        assertFalse(Expressive.LIVE_RULE.contains("⟦"))
        // آه/مکث فقط حالت گفتن است؛ اگر به شکل متن آمد خوانده نمی‌شود
        assertFalse(SpeechGuard.forSpeech("(مکث کوتاه) باشه، فهمیدم.").text.contains("مکث"))
        assertFalse(SpeechGuard.forSpeech("*sighs* okay").text.contains("sigh"))
        assertFalse(SpeechGuard.forSpeech("(نفس عمیق) متأسفم.").text.contains("نفس"))
    }
}
