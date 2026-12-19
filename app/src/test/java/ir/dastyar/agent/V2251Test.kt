package ir.dastyar.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.math.sqrt

/** ۲.۲۵.۱: قطع حرف با VAD پنجره‌ای، مسیر سریع محلی (تماس/«کدوم یوسف؟»/تایمر/آلارم/آهنگ)، مدل سبک، خط فارسی STT، تأیید محلی، ضبط بیدارباش. */
class V2251Test {

    @After fun resetName() { WakeName.phrase = WakeMatcher.DEFAULT_PHRASE }

    // ---------- ۱. قطع حرف (barge-in) ----------

    private val ref = 8000.0
    /** پژواک خام روی VOICE_RECOGNITION (بی AEC گوشی) و ته‌مانده‌ی بعد از NLMS (~۸ dB) */
    private fun echo(i: Int) = ref * 0.5 * (1.0 + 0.25 * sin(i / 3.0))
    private fun echoFrame(i: Int) = BargeVad.Frame(residual = echo(i) * 0.4, raw = echo(i), ref = ref, zcr = 0.08, aecActive = true)
    private fun userFrame(i: Int, u: Double) = echo(i).let { e -> BargeVad.Frame(sqrt((e * 0.4) * (e * 0.4) + u * u), sqrt(e * e + u * u), ref, 0.12, true) }

    private fun warm(v: BargeVad, frames: Int = 150) { repeat(frames) { i -> assertFalse("self-trigger at $i", v.feed(echoFrame(i)) == BargeVad.Event.CONFIRMED) } }

    @Test fun ownVoiceNeverTriggersOverLongTts() {
        val v = BargeVad()
        // ۲۰ ثانیه فقط صدای خود ولورا، با جهش‌های بلند گاه‌به‌گاه
        repeat(1000) { i ->
            val f = if (i % 37 == 0) echoFrame(i).copy(residual = echo(i) * 0.55, raw = echo(i) * 1.3) else echoFrame(i)
            assertFalse("self-trigger at frame $i", v.feed(f) == BargeVad.Event.CONFIRMED)
        }
    }

    @Test fun userSpeechCutsTtsWithin300ms() {
        val v = BargeVad()
        warm(v)
        var onsetAt = -1; var confirmedAt = -1
        for (k in 0 until 30) {
            when (v.feed(userFrame(150 + k, 3000.0))) {
                BargeVad.Event.ONSET -> if (onsetAt < 0) onsetAt = k * 20
                BargeVad.Event.CONFIRMED -> { confirmedAt = (k + 1) * 20; break }
                else -> {}
            }
        }
        assertTrue("onset at $onsetAt", onsetAt in 0..80)
        assertTrue("confirmed at $confirmedAt ms", confirmedAt in 140..300)
    }

    /** لاگ ۲.۲۵: حرف کاربر تکه‌تکه (هجاها) بود و «۲۰۰ میلی‌ثانیه‌ی پیوسته» هرگز برآورده نشد; قاعده‌ی پنجره‌ای آن را می‌پذیرد */
    @Test fun choppySyllablesConfirmWithWindowedRule() {
        val v = BargeVad()
        warm(v)
        var confirmedAt = -1
        // ۶۰ میلی‌ثانیه حرف، ۴۰ میلی‌ثانیه افت، تکرار
        for (k in 0 until 25) {
            val speaking = k % 5 < 3
            val f = if (speaking) userFrame(150 + k, 3000.0) else echoFrame(150 + k)
            if (v.feed(f) == BargeVad.Event.CONFIRMED) { confirmedAt = (k + 1) * 20; break }
        }
        assertTrue("confirmed at $confirmedAt ms", confirmedAt in 140..360)
        // همین الگو با OwnVoiceGate ِ ۲.۲۵ (۲۰۰ میلی‌ثانیه پیوسته) تأیید نمی‌شد
        val old = OwnVoiceGate(needMs = 200, onsetMs = 60, minAbs = 450.0, echoMargin = 2.2)
        repeat(150) { i -> old.feed(echoFrame(i).residual, ref) }
        var oldConfirmed = false
        for (k in 0 until 25) { val sp = k % 5 < 3; if (old.feed(if (sp) userFrame(150 + k, 3000.0).residual else echoFrame(150 + k).residual, ref) == OwnVoiceGate.Event.CONFIRMED) oldConfirmed = true }
        assertFalse(oldConfirmed)
    }

    @Test fun shortBurstOnsetThenCancel() {
        val v = BargeVad()
        warm(v)
        val evs = ArrayList<BargeVad.Event>()
        repeat(4) { k -> evs.add(v.feed(userFrame(150 + k, 3000.0))) }
        repeat(20) { k -> evs.add(v.feed(echoFrame(154 + k))) }
        assertTrue(evs.contains(BargeVad.Event.ONSET))
        assertTrue(evs.contains(BargeVad.Event.CANCEL))
        assertFalse(evs.contains(BargeVad.Event.CONFIRMED))
    }

    @Test fun tapAndHumRejectedByZcr() {
        val v = BargeVad()
        warm(v)
        // ضربه/خش پهن‌باند (ZCR بالا) و هوم (ZCR خیلی پایین) با انرژی بالا
        repeat(20) { k -> assertFalse(v.feed(userFrame(150 + k, 6000.0).copy(zcr = 0.6)) == BargeVad.Event.CONFIRMED) }
        assertEquals("zcr", v.lastReject)
        repeat(20) { k -> assertFalse(v.feed(userFrame(170 + k, 6000.0).copy(zcr = 0.002)) == BargeVad.Event.CONFIRMED) }
    }

    @Test fun echoLikeFrameRejectedByDoubleTalkRatio() {
        val v = BargeVad()
        warm(v)
        // پخش ناگهان بلند (ته‌مانده از آستانه بالاتر) ولی NLMS همان نسبت پژواک را کم کرده: خودِ ولوراست
        val rejects = HashSet<String>()
        repeat(30) { k ->
            val e = ref * 2.5
            assertFalse(v.feed(BargeVad.Frame(e * 0.4, e, ref, 0.1, true)) == BargeVad.Event.CONFIRMED)
            rejects.add(v.lastReject)
        }
        // اول با نسبت دوطرفه رد می‌شود، بعد آستانه خودش با پژواک تازه بالا می‌رود
        assertTrue(rejects.toString(), "echo" in rejects)
    }

    @Test fun noDecisionWhileNlmsWarmsUpAtTtsStart() {
        val v = BargeVad()
        // میکروفون وسط کار باز بود (بی پخش)، بعد TTS شروع شد: قاب‌های اول پخش فقط یاد گرفته می‌شوند
        repeat(30) { v.feed(BargeVad.Frame(40.0, 40.0, -0.5, 0.1, false).copy(ref = 0.0)) }
        repeat(10) { k -> assertEquals(BargeVad.Event.NONE, v.feed(userFrame(k, 8000.0))) }
        assertEquals("warmup", v.lastReject)
    }

    @Test fun thresholdFollowsResidualEcho() {
        val v = BargeVad()
        warm(v)
        val t = v.threshold(ref)
        assertTrue("thr=$t", t > v.minAbs && t > ref * 0.2 * v.echoK * 0.8)
        assertEquals(v.minAbs, v.threshold(0.0), 0.01)
    }

    @Test fun bargeMicPrefersRecognitionWithOwnAec() {
        val p = BargeMic.plan(onSpeaker = true, haveRef = true, ownAec = true)
        assertEquals(BargeMic.VOICE_RECOGNITION, p.sources.first())
        assertFalse(p.platformEffects)
        assertTrue(p.effectsFor(BargeMic.VOICE_COMMUNICATION))
        assertFalse(p.effectsFor(BargeMic.VOICE_RECOGNITION))
        val noRef = BargeMic.plan(onSpeaker = true, haveRef = false, ownAec = true)
        assertEquals(listOf(BargeMic.VOICE_COMMUNICATION), noRef.sources)
        assertTrue(noRef.platformEffects)
        assertEquals(BargeMic.VOICE_COMMUNICATION, BargeMic.plan(true, true, ownAec = false).sources.first())
        assertEquals(BargeMic.VOICE_RECOGNITION, BargeMic.plan(onSpeaker = false, haveRef = false, ownAec = false).sources.first())
    }

    @Test fun zcrOfSignals() {
        val n = 320
        val tone = ShortArray(n) { (3000 * sin(2 * Math.PI * 200 * it / 16000.0)).toInt().toShort() }
        val alt = ShortArray(n) { if (it % 2 == 0) 3000 else -3000 }
        assertTrue(BargeVad.zcr(tone, n) in 0.01..0.05)
        assertTrue(BargeVad.zcr(alt, n) > 0.9)
    }

    // ---------- ۲. مسیر سریع ----------

    @Test fun callParsesVerbFirstWithoutPreposition() {
        assertEquals("یوسف", CallIntent.parse("زنگ بزن یوسف")!!.who)
        assertEquals("place_call", CallIntent.parse("زنگ بزن یوسف")!!.tool)
        assertEquals("یوسف", CallIntent.parse("یوسف رو زنگ بزن")!!.who)
        assertEquals("مامان", CallIntent.parse("مامان زنگ بزن")!!.who)
        assertEquals("علی رضایی", CallIntent.parse("تماس بگیر علی رضایی")!!.who)
        val g = CallIntent.parse("زنگ بزن یوسف بپرس کی میاد")!!
        assertEquals("یوسف", g.who); assertTrue(g.smart)
    }

    @Test fun callUsesConfiguredWakeName() {
        WakeName.phrase = "سارا"
        assertEquals("یوسف", CallIntent.parse("سارا زنگ بزن یوسف")!!.who)
        assertEquals("یوسف", CallIntent.parse("سارا، به یوسف زنگ بزن")!!.who)
        assertEquals("مامان", CallIntent.parse("ولورا به مامان زنگ بزن")!!.who)
    }

    @Test fun callNegativesStayWithModel() {
        assertNull(CallIntent.parse("یه زنگ بزن"))
        assertNull(CallIntent.parse("دوباره زنگ بزن"))
        assertNull(CallIntent.parse("زنگ بزن بهش"))
        assertNull(CallIntent.parse("زنگ بزن ببین چی شد"))
        assertNull(CallIntent.parse("آهنگ زنگ بزن"))
        assertNull(CallIntent.parse("زنگ بزنیم تا"))
        assertNull(CallIntent.parse("به علی بگو زنگ بزنه"))
    }

    private val multiple = "MULTIPLE: چند شماره/مخاطب پیدا شد:\n" +
        "1. یوسف (موبایل، آخرش 419) +98 922 248 0419\n" +
        "2. یوسف (دیگر، آخرش 731) 021 8877 6731\n" +
        "3. یوسف رضایی (موبایل، آخرش 105) 0912 000 0105\n" +
        "\nبا ask_user کوتاه بپرس کدام"

    @Test fun contactRowsParsedFromMultiple() {
        val rows = ContactChoice.parseRows(multiple)
        assertEquals(3, rows.size)
        assertEquals(ContactChoice.Row(1, "یوسف", "موبایل", "419", "+98 922 248 0419"), rows[0])
        assertEquals("یوسف رضایی", rows[2].name)
        assertTrue(ContactChoice.parseRows("NOT_FOUND: …").isEmpty())
    }

    @Test fun contactQuestionIsShortAndLocal() {
        val rows = ContactChoice.parseRows(multiple)
        val (text, speech) = ContactChoice.question("یوسف", rows)
        assertTrue(text, text.startsWith("کدوم یوسف؟"))
        assertTrue(text, text.contains("۴۱۹") && text.contains("یوسف رضایی"))
        assertTrue(speech, speech.contains("چهار یک نه") && speech.endsWith("؟"))
        // دو مخاطب هم‌نام: «کدوم شماره‌ی یوسف؟»
        val same = rows.take(2)
        assertTrue(ContactChoice.question("یوسف", same).first.startsWith("کدوم شماره‌ی یوسف؟"))
    }

    @Test fun contactAnswersPickedLocally() {
        val rows = ContactChoice.parseRows(multiple)
        fun idx(a: String) = (ContactChoice.pick(a, rows) as? ContactChoice.Pick.Index)?.index
        assertEquals(1, idx("اولی"))
        assertEquals(2, idx("دومی رو بگیر"))
        assertEquals(3, idx("آخری"))
        assertEquals(1, idx("همون که آخرش ۴۱۹ـه"))
        assertEquals(2, idx("731"))
        assertEquals(1, idx("چهار یک نه"))
        assertEquals(3, idx("رضایی"))
        assertEquals(2, idx("شماره ۲"))
        assertEquals(ContactChoice.Pick.Cancel, ContactChoice.pick("هیچکدوم", rows))
        assertEquals(ContactChoice.Pick.Cancel, ContactChoice.pick("نه", rows))
        assertEquals(ContactChoice.Pick.Unknown, ContactChoice.pick("نمی‌دونم والا", rows))
        // «موبایل» دو ردیف دارد: نامعلوم
        assertEquals(ContactChoice.Pick.Unknown, ContactChoice.pick("موبایلش", rows))
    }

    @Test fun faNumbers() {
        assertEquals(listOf("419"), FaNumber.numbers("چهارصد و نوزده"))
        assertEquals(listOf("419"), FaNumber.numbers("۴۱۹"))
        assertEquals(listOf("25"), FaNumber.numbers("بیست و پنج"))
        assertEquals("چهار یک نه", FaNumber.spokenDigits("419"))
    }

    @Test fun fastTimer() {
        assertEquals(FastIntent.Intent.Timer(300), FastIntent.parse("تایمر ۵ دقیقه"))
        assertEquals(FastIntent.Intent.Timer(600), FastIntent.parse("یه تایمر ده دقیقه‌ای بذار"))
        assertEquals(FastIntent.Intent.Timer(1800), FastIntent.parse("تایمر نیم ساعت"))
        assertEquals(FastIntent.Intent.Timer(5400), FastIntent.parse("تایمر یک ساعت و نیم بذار"))
        assertEquals(FastIntent.Intent.Timer(1500), FastIntent.parse("بیست و پنج دقیقه تایمر"))
        assertEquals(FastIntent.Intent.Timer(60), FastIntent.parse("تایمر یه دقیقه"))
        assertNull(FastIntent.parse("تایمر بذار"))
        assertEquals("تایمر ۵ دقیقه گذاشتم.", FastIntent.timerReply(300).first)
    }

    @Test fun fastAlarm() {
        assertEquals(FastIntent.Intent.Alarm(7, 0), FastIntent.parse("آلارم ساعت ۷ صبح بذار", 22, 0))
        assertEquals(FastIntent.Intent.Alarm(6, 30), FastIntent.parse("ساعت شش و نیم صبح بیدارم کن", 22, 0))
        assertEquals(FastIntent.Intent.Alarm(19, 0), FastIntent.parse("آلارم ساعت ۷ بذار", 13, 0))
        assertEquals(FastIntent.Intent.Alarm(7, 0), FastIntent.parse("آلارم ساعت ۷ بذار", 23, 0))
        assertEquals(FastIntent.Intent.Alarm(6, 30), FastIntent.parse("آلارم ۶:۳۰ صبح", 22, 0))
        assertEquals(FastIntent.Intent.Alarm(21, 15), FastIntent.parse("آلارم ساعت ۹ و ربع شب", 12, 0))
        assertEquals(FastIntent.Intent.Alarm(23, 0), FastIntent.parse("آلارم ساعت بیست و سه", 12, 0))
        assertNull(FastIntent.parse("آلارم بذار", 12, 0))
        assertNull(FastIntent.parse("ساعت چنده", 12, 0))
        assertTrue(FastIntent.alarmReply(7, 0).first.contains("۰۷:۰۰"))
    }

    @Test fun fastPlayAny() {
        WakeName.phrase = "سارا"
        assertEquals(FastIntent.Intent.PlayAny, FastIntent.parse("سارا آهنگ بذار"))
        assertEquals(FastIntent.Intent.PlayAny, FastIntent.parse("یه آهنگ پخش کن"))
        assertEquals(FastIntent.Intent.PlayAny, FastIntent.parse("موزیک بذار برام"))
        // آهنگ با اسم، و جمله‌های دیگر: نه
        assertNull(FastIntent.parse("آهنگ شادمهر رو بذار"))
        assertNull(FastIntent.parse("زنگ بذار"))
        assertNull(FastIntent.parse("آهنگ بعدی"))
    }

    @Test fun lightModelForSimpleFollowUps() {
        val handoff = setOf("send_message", "camera")
        assertTrue(ModelRoute.lightFollowUp(listOf("place_call" to multiple), handoff))
        assertTrue(ModelRoute.lightFollowUp(listOf("play_media" to "NOT_FOUND: آهنگ «x» روی خود گوشی پیدا نشد."), handoff))
        assertFalse(ModelRoute.lightFollowUp(listOf("send_message" to "NEED_X"), handoff))
        assertFalse(ModelRoute.lightFollowUp(listOf("open_app" to "خطا: باز نشد"), handoff))
        assertTrue(ModelRoute.staysLight(listOf("ask_user")))
        assertTrue(ModelRoute.staysLight(listOf("place_call", "finish")))
        assertFalse(ModelRoute.staysLight(listOf("tap")))
        assertEquals("lite", ModelRoute.model(quick = false, light = true, quickModel = "lite", taskModel = "helium"))
        assertEquals("helium", ModelRoute.model(quick = false, light = false, quickModel = "lite", taskModel = "helium"))
    }

    @Test fun ackFiresOnFirstStepAndReportsStep() {
        val n = WorkNarrator(ackAfterMs = AckTiming.FIRST_STEP_DELAY_MS)
        n.newTask(0)
        assertTrue(n.ackDue(AckTiming.FIRST_STEP_DELAY_MS, 0))
        AckTiming.markRoute(1_000)
        AckTiming.markStep(2, 20_000)
        val line = AckTiming.startedLine(20_100, 20_040)
        assertTrue(line, line.contains("100ms after step 2 started") && line.contains("19100ms after route"))
    }

    // ---------- ۴. خط فارسی ----------

    @Test fun latinTransliterationReplacedByVosk() {
        WakeName.phrase = "سارا"
        assertEquals(listOf("hang", "bizzar"), SttScript.strayLatin("سارا hang bizzar"))
        val (t, why) = SttScript.choose("سارا hang bizzar", "سارا آهنگ بذار")
        assertEquals("سارا آهنگ بذار", t); assertNotNull(why)
        // برند لاتین طبیعی است
        assertTrue(SttScript.strayLatin("یوتیوب رو باز کن YouTube").isEmpty())
        assertEquals("تلگرام Telegram رو باز کن", SttScript.choose("تلگرام Telegram رو باز کن", "تلگرام").first)
        // جایگزین فارسی نیست: همان، ولی دوباره پرسیدن لازم است
        assertEquals("سارا hang bizzar", SttScript.choose("سارا hang bizzar", "").first)
        assertTrue(SttScript.needsReask("hang bizzar"))
        assertTrue(SttScript.needsReask("سارا hang bizzar"))
        assertFalse(SttScript.needsReask("آهنگ شادمهر از Spotify"))
        assertTrue(SttScript.PROMPT_RULE.contains("Persian"))
    }

    // ---------- ۵. تأیید ----------

    @Test fun confirmLocalFirst() {
        assertEquals("yes", ConfirmLocal.verdict("بله.")!!.verdict)
        assertEquals("yes", ConfirmLocal.verdict("آره")!!.verdict)
        assertEquals("yes", ConfirmLocal.verdict("bale")!!.verdict)
        assertEquals("yes", ConfirmLocal.verdict("Areh.")!!.verdict)
        assertEquals("no", ConfirmLocal.verdict("na")!!.verdict)
        // «بله؟» پرسشی: نه بله، نه مدل (دوباره پرسیده می‌شود)؛ متن روی گوشی هم جایش را نمی‌گیرد
        assertNull(ConfirmLocal.verdict("بله؟", alt = "بله"))
        assertTrue(ConfirmLocal.skipModel("بله؟"))
        assertFalse(ConfirmLocal.skipModel("همین کار رو بکن"))
        // متن Gemini نامفهوم، روی گوشی «آره»
        assertEquals("local:on-device", ConfirmLocal.verdict("hmm", alt = "آره")!!.source)
        val d = ConfirmLocal.describe("بله؟")
        assertTrue(d, d.contains("text=«بله؟»") && d.contains("norm=«بله»") && d.contains("U+061F"))
    }

    // ---------- ۳. ضبط بیدارباش ----------

    @Test fun wakeCaptureEndsOnVoskWordsWhenEnergyIsQuiet() {
        // لاگ ۲.۲۵: اسم با نتیجه‌ی نهایی، بعد «آهنگ بذار» زیر آستانه‌ی انرژی (VOICE_COMMUNICATION + NS)
        val c = WakeCapture.forWake(preNoise = 20.0, commandInline = false, music = false, learnedPause = 0, finalHit = true)
        var ms = 0
        var done = false
        while (!done && ms < 6000) {
            ms += 100
            // Vosk: کلمه‌ی اول در ۸۰۰، دوم در ۱۲۰۰ میلی‌ثانیه
            c.words(when { ms >= 1200 -> 2; ms >= 800 -> 1; else -> 0 })
            done = c.feed(120.0)
        }
        assertTrue("ended at $ms", done && ms <= 2000)
        assertEquals("words-idle", c.endReason)
        assertTrue(c.startedByWords)
        assertFalse(c.nameOnly)
    }

    @Test fun wakeCaptureEnergyPathUnchangedWithoutWords() {
        val c = WakeCapture(thr = 400.0, commandInline = false)
        var ms = 0
        var done = false
        while (!done && ms < 6000) { ms += 100; done = c.feed(100.0) }
        assertEquals("grace", c.endReason)
        assertTrue(c.nameOnly)
    }

    @Test fun tightPreRollForNameOnlyUtterance() {
        fun lv(vararg parts: Pair<Int, Double>): List<Double> = parts.flatMap { (n, v) -> List(n) { v } }
        // ۶ ثانیه سکوت، «سارا» (۶۰۰ میلی‌ثانیه)، ۵۰۰ میلی‌ثانیه سکوت تا نتیجه‌ی نهایی
        val k = WakeLead.keepFramesTight(lv(60 to 20.0, 6 to 400.0, 5 to 25.0), noise = 20.0, music = false, nameOnlyUtterance = true)
        assertEquals(13, k)
        assertTrue(k * 100 < 2400)
        // جمله با دستور: همان رفتار قبلی
        assertEquals(WakeLead.keepFrames(lv(60 to 20.0, 6 to 400.0, 5 to 25.0), 20.0, false),
            WakeLead.keepFramesTight(lv(60 to 20.0, 6 to 400.0, 5 to 25.0), 20.0, false, nameOnlyUtterance = false))
    }

    // ---------- ۶. اسم تنظیم‌شده ----------

    @Test fun configuredWakeNameIsFiller() {
        WakeName.phrase = "سارا"
        assertEquals("زنگ بزن یوسف", WakeName.stripLead("سارا، زنگ بزن یوسف"))
        assertEquals("ساراب رو باز کن", WakeName.stripLead("ساراب رو باز کن"))
        assertTrue(WakeName.isName("سارا") && WakeName.isName("ولورا"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("سارا بعدی"))
        assertEquals("شادمهر", MediaCommands.parseSong("سارا آهنگ شادمهر رو بذار"))
        assertTrue(VoiceText.isStop("بسه سارا"))
    }
}
