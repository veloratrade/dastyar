package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ۲.۳۲.۴: رفع‌های لاگ گوشی ۲.۳۲.۳ (SM-A266B، اندروید ۱۷) و سلام زمینه‌ای از حافظه (docs/specs/device-2.32.3-fixes.md).
 */
class Device2324Test {

    // ───── ۱. رونویسی اول بعد از بیکاری: درخواست دوم زود و همیشه
    @Test fun stt_coldStartHedgesEarly_andAlwaysHasASecondRequest() {
        val l = SttLatency()
        // ۲.۳۲.۶: شروع سرد بی هیچ نمونه = پیش‌فرض ۲٫۵ ثانیه (لاگ ۲.۳۲.۵: ۱٫۵ ثانیه ⇒ ۴ درخواست دوم در یک دقیقه)؛ ۱٫۵ فقط بعد از بی‌جوابی (Device2326Test)
        assertEquals(SttLatency.SEED_STT_MS, SttPolicy.hedgeAfter(l, "gemini-3.5-flash-lite", 2360))
        assertEquals(SttLatency.SEED_STT_MS, SttPolicy.hedgeAfter(l, "m", 200))
        // با نمونه‌ی کافی: همان رفتار تطبیقی ۲.۳۲.۲
        repeat(3) { l.record("m", 1200) }
        assertEquals(l.hedgeMs("m", SttPolicy.hedgeMs(2360)), SttPolicy.hedgeAfter(l, "m", 2360))
        // فقط یک مدل در دسترس: همان مدل دوباره (روی اتصال تازه)، تا مسیر خطا بی درخواست دوم نماند
        assertEquals(listOf("a", "a"), SttPolicy.hedgePlan(listOf("a")))
        assertEquals(listOf("a", "b"), SttPolicy.hedgePlan(listOf("a", "b", "c")))
        assertTrue(SttPolicy.hedgePlan(emptyList()).isEmpty())
    }

    // ───── ۵. خط‌های «hit→…» فقط برای همان بیدارباش
    @Test fun timing_hitLinesStopAfterFirstCommand() {
        var t = 1_000L
        val st = StageTiming { t }
        st.hit()
        t += 300; assertNotNull(st.feedback("beep"))
        // دستور اول شنیده شد (لاگ ۲.۳۲.۳: بعدش «hit→listening 15600ms» و «hit→greeting audio 23854ms»)
        st.commandHeard()
        t += 15_000; assertNull(st.listening())
        t += 8_000; assertNull(st.greetingAudio())
        // بیدارباش تازه: دوباره
        st.hit(); t += 200; assertEquals("timing: hit→greeting audio 200ms", st.greetingAudio())
        t += 1200; assertEquals("timing: hit→listening 1400ms", st.listening())
    }

    @Test fun timing_bareNameWakeStillMeasuresGreeting() {
        // بیدارباش روی آهنگ که رونویسی‌اش فقط اسم بود: سلام بعد از stt هنوز اندازه گرفته می‌شود (۱۵:۰۵:۰۱ «3982ms» درست بود)
        var t = 5_000L
        val st = StageTiming { t }
        st.hit(); t += 2500; st.captureEnded(900); t += 1400; assertNotNull(st.sttDone())
        t += 80; assertEquals("timing: hit→greeting audio 3980ms", st.greetingAudio())
    }

    // ───── ۴. شروع حرف روی آهنگ خود ولورا تا AEC آماده نیست
    @Test fun aecWarmup_holdsOnsetOnMusicEcho() {
        // لاگ ۱۵:۰۴:۴۶: rms=194 با آستانه‌ی ۱۵۰، ERLE=0، تأخیر قفل‌نشده → شروع حرف نیست
        assertFalse(AecWarmup.onsetAllowed(194.0, 150.0, ownPlayback = true, aecConverged = false))
        // حرف واقعی نزدیک گوشی (۶۰۰–۱۱۰۰ در همین لاگ) پذیرفته است
        assertTrue(AecWarmup.onsetAllowed(607.0, 150.0, ownPlayback = true, aecConverged = false))
        // AEC آماده یا بی‌آهنگ: آستانه‌ی معمول
        assertTrue(AecWarmup.onsetAllowed(194.0, 150.0, ownPlayback = true, aecConverged = true))
        assertTrue(AecWarmup.onsetAllowed(194.0, 150.0, ownPlayback = false, aecConverged = false))
    }

    // ───── ۶. نوبت کوتاه صاحب گوشی که قفل پذیرفت «رد» ثبت نمی‌شود
    @Test fun ownerSession_shortClipIsNotRecordedAsRejected() {
        val rej = VoiceTrust.Evidence(SpeakerVerify.Verdict.REJECTED, 0.31, 90)
        assertEquals(SpeakerVerify.Verdict.UNSURE, VoiceTrust.ownerSessionEvidence(rej, ownerAccepted = true).speaker)
        assertEquals(SpeakerVerify.Verdict.REJECTED, VoiceTrust.ownerSessionEvidence(rej, ownerAccepted = false).speaker)
        val ver = VoiceTrust.Evidence(SpeakerVerify.Verdict.VERIFIED, 0.5, 180)
        assertEquals(ver, VoiceTrust.ownerSessionEvidence(ver, ownerAccepted = true))
        // تماس با مخاطب روی قفل همچنان «تأییدشده» می‌خواهد
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.Tier.CONTACT_CALL, true, SpeakerVerify.Verdict.UNSURE))
        // آهنگ روی قفل با «قفل سخت» آزاد است
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.Tier.OPEN, true, SpeakerVerify.Verdict.UNSURE, strict = true, media = true))
    }

    // ───── ۲/۷. پخش‌کننده: گیر کردن پخش
    @Test fun stallCheck_detectsStuckPosition() {
        var v = StallCheck.feed(true, 1000, -1, 0, 10_000); assertFalse(v.stalled)
        v = StallCheck.feed(true, 2000, 1000, v.since, 11_000); assertFalse(v.stalled)          // جلو رفت
        v = StallCheck.feed(true, 2000, 2000, v.since, 12_000); assertFalse(v.stalled)
        v = StallCheck.feed(true, 2000, 2000, v.since, 13_600); assertTrue(v.stalled)            // ۲٫۶ ثانیه ثابت
        // مکث (برای گوش دادن/کاربر) گیر کردن نیست
        assertFalse(StallCheck.feed(false, 2000, 2000, 11_000, 20_000).stalled)
        assertEquals("LOSS", FocusNames.name(-1))
    }

    // ───── ۳. آهنگ روی گوشی: اسم خواننده (و ي/ك عربی)
    @Test fun artistVariants_includeLatinAndArabicLetters() {
        val v = ArtistNames.variants("بهرام")
        assertTrue(v.toString(), "Bahram" in v)
        assertTrue(ArtistNames.searchForms("آهنگ یگانه").any { it.contains('ي') })
        assertEquals(listOf("متی نو"), ArtistNames.variants("متی نو"))
        assertTrue(LockedMusic.onlineFellBackToLocal("Spotify", "X").contains("Spotify"))
        assertTrue(LockedMusic.foregroundNeedsUnlock("Spotify", localTried = true).startsWith("NOT_PLAYING"))
    }

    // ───── سلام زمینه‌ای از حافظه
    private val h = 3_600_000L
    private val now = 100 * 24 * h

    @Test fun contextGreeting_picksMostRelevantCachedLine() {
        val c = ContextGreeting.Ctx(now, hour = 9, lastTalkAt = now - 2 * h, name = "علی",
            song = "شادمهر", songAt = now - 3 * h, person = "مریم", personAt = now - 30 * 60_000L)
        val cands = ContextGreeting.candidates(c)
        assertEquals(ContextGreeting.Kind.SONG, cands.first().kind)
        assertTrue(cands.first().shown.contains("شادمهر"))
        assertTrue(cands.first().asks)
        assertTrue(cands.any { it.kind == ContextGreeting.Kind.PERSON && it.shown.contains("مریم") })
        assertTrue(cands.any { it.kind == ContextGreeting.Kind.NAME_TIME && it.shown.startsWith("صبح بخیر علی") })
        // همه ذخیره‌اند: آهنگ اول
        assertEquals(ContextGreeting.Kind.SONG, ContextGreeting.pick(cands, { true }, emptyList(), -1, 0)!!.kind)
        // صدای آهنگ هنوز ساخته نشده: شخص
        assertEquals(ContextGreeting.Kind.PERSON, ContextGreeting.pick(cands, { it.kind != ContextGreeting.Kind.SONG }, emptyList(), -1, 0)!!.kind)
        // پخش‌کننده همین حالا آهنگ دارد: پیشنهاد «دوباره بذارم؟» نه
        assertTrue(ContextGreeting.candidates(c.copy(playerActive = true)).none { it.kind == ContextGreeting.Kind.SONG })
        // بعد از ۶ ساعت بی‌حرفی: سلام بازگشت با اسم
        val back = ContextGreeting.candidates(ContextGreeting.Ctx(now, hour = 15, lastTalkAt = now - 20 * h, name = "علی"))
        assertTrue(back.first().kind == ContextGreeting.Kind.RETURN && back.first().shown.contains("علی"))
        // شب: نه «شب بخیر» (خداحافظی است)
        val night = ContextGreeting.candidates(ContextGreeting.Ctx(now, hour = 1, lastTalkAt = now - h))
        assertTrue(night.none { it.shown.contains("شب بخیر") })
        // همه کوتاه (یک جمله)
        for (x in cands + back + night) assertTrue(x.shown, x.shown.length <= 40)
    }

    @Test fun contextGreeting_noImmediateRepeats() {
        val c = ContextGreeting.Ctx(now, hour = 15, lastTalkAt = now - 2 * h, name = "علی")
        val cands = ContextGreeting.candidates(c)
        val recent = ArrayList<String>()
        var prev: String? = null
        for (i in 0 until 12) {
            val p = ContextGreeting.pick(cands, { true }, recent, 10 * 60_000L, i * 7) ?: break
            assertNotEquals(prev, p.key)
            assertFalse(p.key in recent.takeLast(ContextGreeting.NO_REPEAT))
            recent.add(p.key); prev = p.key
        }
        // صدا زدن پشت‌سرهم (کمتر از یک دقیقه): سلام عمومی کوتاه
        assertNull(ContextGreeting.pick(cands, { true }, emptyList(), 20_000L, 0))
    }

    @Test fun contextGreeting_fallsBackToGenericWhenNothingCached() {
        // بی‌اینترنت/هنوز ساخته نشده: هیچ جمله‌ی زمینه‌ای → null → WakeGreeting (عمومی ذخیره‌شده)
        val cands = ContextGreeting.candidates(ContextGreeting.Ctx(now, hour = 9, name = "علی", song = "x", songAt = now - h))
        assertNull(ContextGreeting.pick(cands, { false }, emptyList(), -1, 0))
        val generic = WakeGreeting.pick(-1, 0L, now, 3, setOf(0, 1, 2))
        assertNotNull(generic)
        // و همه‌ی سلام‌های عمومی همچنان کوتاه‌اند
        assertTrue(WakeGreeting.ALL.all { it.shown.length <= 30 })
        // شماره/لینک در سلام خوانده نمی‌شود
        val noNum = ContextGreeting.candidates(ContextGreeting.Ctx(now, hour = 9, person = "09121234567", personAt = now - 60_000L))
        assertTrue(noNum.none { it.kind == ContextGreeting.Kind.PERSON })
    }

    @Test fun contextGreeting_nameFromMemoryFacts() {
        assertEquals("علی", ContextGreeting.nameFrom(listOf("مامانش مریم است", "اسم کاربر علی است")))
        assertEquals("سارا", ContextGreeting.nameFrom(listOf("اسمم سارا‌ست")))
        assertEquals("رضا", ContextGreeting.nameFrom(listOf("منو رضا صدا کن")))
        assertNull(ContextGreeting.nameFrom(listOf("مامانم اسمش مریمه", "آهنگ شاد دوست دارد")))
        assertEquals("فاطمه", ContextGreeting.cleanName("فاطمه"))
        assertTrue(ContextGreeting.answerHint("دوباره «x» بذارم؟", "yes").contains("بله"))
    }

    // ───── جمله‌های ثابت محلی متنوع (فقط با گفت‌وگوی طبیعی)
    @Test fun vary_neverRepeatsLastAndKeepsOldBehaviourWhenOff() {
        val v = Vary()
        var prev: Pair<String, String>? = null
        for (i in 0 until 20) {
            val p = v.pick("here", Vary.HERE, true, i % 3)
            assertNotEquals(prev, p); prev = p
        }
        // خاموش: همیشه همان جمله‌ی قبلی (رفتار تا ۲.۳۲.۳)
        assertEquals("بله، اینجام. بگو.", LocalFacts.presence("هستی؟", natural = false, rnd = 2)?.first)
        val vv = Vary()
        val a = LocalFacts.presence("هستی؟", natural = true, rnd = 0, vary = vv)!!.first
        val b = LocalFacts.presence("هستی؟", natural = true, rnd = 0, vary = vv)!!.first
        assertNotEquals(a, b)
        assertEquals(3, Vary.openedApp("تلگرام").size)
        assertTrue(Vary.ACKS.first() == WorkNarrator.ACK)
    }
}
