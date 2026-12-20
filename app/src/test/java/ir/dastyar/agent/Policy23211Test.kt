package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ir.dastyar.agent.calls.CallBridge

/** ۲.۳۲.۱۱: قانون‌های §18–§25 (لاگ‌های گوشی ۲.۳۲.۱۰) — جدول قانون × ورودی */
class Policy23211Test {

    // ───── §18 ToolOutcome
    @Test fun toolOutcomeTable() {
        data class R(val result: String, val kind: ToolOutcome.Kind, val line: String?)
        val rows = listOf(
            // لاگ ۲۳:۴۸:۰۱
            R("SIM_UNANSWERED: سیم‌کارت معلوم نشد؛ زنگ نزدم. به کاربر کوتاه بگو «زنگ نزدم؛ بگو با سیم یک یا دو.»", ToolOutcome.Kind.FAILED, "زنگ نزدم؛ بگو با سیم یک یا دو."),
            R("SIM_NOT_FOUND: سیم‌کارتی که کاربر گفت روی گوشی پیدا نشد.", ToolOutcome.Kind.FAILED, null),
            R(OwnerGate.SENSITIVE_DENIED, ToolOutcome.Kind.FAILED, null),
            R(OwnerGate.SENSITIVE_CANCELLED, ToolOutcome.Kind.FAILED, "باشه."),
            R(LockTier.LOCKED_RESULT, ToolOutcome.Kind.FAILED, null),
            R("NOT_FOUND: مخاطبی شبیه «زمان» پیدا نشد.", ToolOutcome.Kind.FAILED, null),
            R("NOT_PLAYING: پخش نشد", ToolOutcome.Kind.FAILED, null),
            R("خطا: صفحه‌ی تماس باز نشد.", ToolOutcome.Kind.FAILED, null),
            R("اجرا نشد؛ صفحه عوض شده، دوباره نگاه کن.", ToolOutcome.Kind.FAILED, null),
            R("آهنگ «x» روی خود گوشی پیدا نشد", ToolOutcome.Kind.FAILED, null),
            R(ActionExecutorTexts.REJECTED, ToolOutcome.Kind.REJECTED, null),
            R("${FinishGate.VERIFIED} در حال پخش", ToolOutcome.Kind.SUCCESS, "در حال پخش"),
            R(CallText.afterPlace("سمانه، موبایل", "LINE_OFFHOOK", ""), ToolOutcome.Kind.SUCCESS, "در حال شماره‌گیری با سمانه، موبایل؛ تماس برقرار است (off-hook)."),
            R("انجام شد (pause).", ToolOutcome.Kind.SUCCESS, null),
            R("گفته شد.", ToolOutcome.Kind.SUCCESS, null),
            // «با ask_user بگو» جمله‌ی کاربر نیست
            R("NEED_PERMISSION: اجازه داده نشد. با ask_user کوتاه بگو «برای پیدا کردن فایل باید اجازه بدی»", ToolOutcome.Kind.FAILED, null),
        )
        for (r in rows) {
            val o = ToolOutcome.of(r.result)
            assertEquals(r.result, r.kind, o.kind)
            assertEquals(r.result, r.line, o.line)
        }
    }

    @Test fun quickRouteNeverSaysDoneOnFailure() {
        val h = setOf("send_message", "camera")
        val sim = "SIM_UNANSWERED: سیم‌کارت معلوم نشد؛ زنگ نزدم. به کاربر کوتاه بگو «زنگ نزدم؛ بگو با سیم یک یا دو.»"
        assertEquals(QuickTurn.Next.REPLY_FAILED, QuickTurn.next(listOf("place_call" to sim), h))
        assertEquals("زنگ نزدم؛ بگو با سیم یک یا دو.", QuickTurn.failedLine(listOf("place_call" to sim)))
        // هر کد ناموفق دیگر: هرگز REPLY_LOCAL («انجام شد.»)
        for (r in listOf(OwnerGate.SENSITIVE_DENIED, LockTier.LOCKED_RESULT, "SIM_NOT_FOUND: x", "SIM_UNKNOWN: x", "GUEST_DENIED: x", "SUSPECT: x", "PAST: x", "NEED_TIME: x"))
            assertTrue(r, QuickTurn.next(listOf("place_call" to r), h) != QuickTurn.Next.REPLY_LOCAL)
        assertEquals(QuickTurn.Next.REPLY_FAILED, QuickTurn.next(listOf("place_call" to OwnerGate.SENSITIVE_CANCELLED), h))
        assertEquals(QuickTurn.Next.REPLY_LOCAL, QuickTurn.next(listOf("play_media" to "${FinishGate.VERIFIED} پخش شد"), h))
    }

    @Test fun finishClaimAfterFailedActionUsesToolOutcome() {
        val sim = "SIM_UNANSWERED: زنگ نزدم. به کاربر کوتاه بگو «زنگ نزدم؛ بگو با سیم یک یا دو.»"
        assertEquals(Triple("زنگ نزدم؛ بگو با سیم یک یا دو.", null, false), ToolOutcome.finish(true, "انجام شد.", "", sim))
        // پیام صادق مدل می‌ماند (فقط success=false)
        assertEquals(Triple("نتونستم آهنگ رو پیدا کنم.", null, false), ToolOutcome.finish(true, "نتونستم آهنگ رو پیدا کنم.", "", "NOT_FOUND: x"))
        assertEquals(ToolOutcome.FAILED_LINE, ToolOutcome.finish(true, "تموم شد", "", "خطا: x")!!.first)
        assertNull(ToolOutcome.finish(true, "پخش شد", "", "${FinishGate.VERIFIED} پخش"))
        assertNull(ToolOutcome.finish(false, "نشد", "", "خطا: x"))
    }

    // ───── §19 SimAnswer
    @Test fun simAnswerTable() {
        val c = listOf("ایرانسل", "همراه اول")
        val slot = { n: Int -> SimAnswer.R.Pick(SimChoice.Ref.Slot(n)) }
        val rows = listOf(
            "یک کارته دو زنگ بزنم." to slot(2),        // لاگ ۲۳:۴۸:۰۱
            "سیستم کارت هو دو." to slot(2),            // لاگ ۲۳:۴۸:۳۶
            "سیم‌کارت دو" to slot(2),
            "سیم کارت یک" to slot(1),
            "دو" to slot(2), "۲" to slot(2), "دومی" to slot(2), "دوو" to slot(2), "همون دومی" to slot(2),
            "اولی" to slot(1), "یکی" to slot(1), "با خط اول بگیر" to slot(1),
            "آره سیم دو" to slot(2), "آره با دو" to slot(2),
            "ایرانسل" to SimAnswer.R.Pick(SimChoice.Ref.Carrier("ایرانسل")),
            "ایرانسله" to SimAnswer.R.Pick(SimChoice.Ref.Carrier("ایرانسل")),
            "ایرانسیل" to SimAnswer.R.Pick(SimChoice.Ref.Carrier("ایرانسل")),
            "با همراهم" to SimAnswer.R.Pick(SimChoice.Ref.Carrier("همراه اول")),
            "یک یا دو" to SimAnswer.R.Unclear,
            "زنگ بزن" to SimAnswer.R.Unclear,
            "آره" to SimAnswer.R.Unclear,
            "نه" to SimAnswer.R.Cancel,
            "ولش کن" to SimAnswer.R.Cancel,
        )
        for ((t, want) in rows) assertEquals(t, want, SimAnswer.decide(t, c))
    }

    // ───── §20 CallConfirm
    @Test fun callConfirmTable() {
        data class R(val m: CallConfirm.Match, val voice: Boolean, val sim: Boolean, val want: CallConfirm.Plan)
        val rows = listOf(
            R(CallConfirm.Match.EXACT, true, false, CallConfirm.Plan.CALL_NOW),           // «همی الان بهش زنگ بزن» (لاگ ۲۳:۴۷:۳۷) — دیگر «زنگ بزنم؟» نه
            R(CallConfirm.Match.EXACT, true, true, CallConfirm.Plan.ASK_SIM),             // «با سیم یک یا دو؟»
            R(CallConfirm.Match.PICKED, true, false, CallConfirm.Plan.CALL_NOW),          // «علی کار یا علی دایی؟» ⇒ انتخاب همان تأیید است
            R(CallConfirm.Match.FUZZY, true, true, CallConfirm.Plan.CONFIRM_WITH_SIM),    // «به زمان زنگ بزن» ⇒ «به سمانه، با سیم یک یا دو؟»
            R(CallConfirm.Match.FUZZY, true, false, CallConfirm.Plan.CONFIRM),            // «به سمانه؟»
            R(CallConfirm.Match.NUMBER, true, false, CallConfirm.Plan.CONFIRM),           // شماره‌ی تازه: یک تأیید
            R(CallConfirm.Match.EXACT, false, false, CallConfirm.Plan.CONFIRM),           // صدا زیر مرز / قفل خاموش / مهمان
        )
        for (r in rows) assertEquals(r.toString(), r.want, CallConfirm.decide(CallConfirm.In(r.m, r.voice, r.sim)))
        assertEquals("بِه سمانه؟", CallConfirm.contactQuestion("سمانه"))
    }

    @Test fun oneCombinedQuestion() {
        val sims = listOf(SimChoice.Sim(1, 1, "ایرانسل", "c", "a"), SimChoice.Sim(2, 2, "همراه اول", "c", "b"))
        val (t, sp) = CallConfirm.combinedQuestion("سمانه، موبایل", "سمانه", sims)
        assertEquals("به سمانه، موبایل زنگ بزنم؟ با سیم ۱ (ایرانسل) یا ۲ (همراه اول)", t)
        assertTrue(sp, sp.endsWith("؟") && sp.contains("سمانه"))
        assertTrue(CallConfirm.simQuestion(sims).second.length < 25)
    }

    // ───── §21 YesNoTurn + ConfirmGate low-risk row
    @Test fun yesNoTurnUsesConfirmRule() {
        assertTrue(YesNoTurn.applies(true, "آره"))
        assertTrue(YesNoTurn.applies(true, "آره بذار"))
        assertFalse(YesNoTurn.applies(false, "آره"))
        assertFalse(YesNoTurn.applies(true, "آهنگ قبلی رو بذار"))
        assertTrue(YesNoTurn.lowRisk("آهنگ‌های گوشی رو بذارم؟"))
        assertFalse(YesNoTurn.lowRisk("به سمانه زنگ بزنم؟"))
        assertFalse(YesNoTurn.lowRisk("پیام رو بفرستم؟"))
        assertFalse(YesNoTurn.lowRisk(null))
        fun d(v: SpeakerVerify.Verdict, score: Double, frames: Int, low: Boolean, sv: Boolean = true, cont: Boolean = false) =
            ConfirmGate.decide(ConfirmGate.In(true, false, sv, v, score, frames, 0.33, cont, lowRisk = low)).first
        // لاگ ۲۳:۴۴:۱۷: «آره» score=0.30 frames=27 در کار صاحب گوشیِ تأییدشده، سؤال پخش ⇒ پذیرفته
        assertEquals(ConfirmGate.D.ACCEPT, d(SpeakerVerify.Verdict.UNSURE, 0.30, 27, low = true))
        assertEquals(ConfirmGate.D.ASK_AGAIN, d(SpeakerVerify.Verdict.UNSURE, 0.30, 27, low = false))     // تماس: یک بار «آره یا نه؟»
        assertEquals(ConfirmGate.D.ASK_AGAIN, d(SpeakerVerify.Verdict.UNSURE, 0.30, 27, low = true, sv = false))
        assertEquals(ConfirmGate.D.ASK_AGAIN, d(SpeakerVerify.Verdict.UNSURE, 0.30, 27, low = true, cont = true))
        assertEquals(ConfirmGate.D.IGNORE, d(SpeakerVerify.Verdict.REJECTED, 0.10, 120, low = true))        // آشکارا صدای دیگر
        assertEquals(ConfirmGate.D.ACCEPT, d(SpeakerVerify.Verdict.VERIFIED, 0.60, 40, low = false))
    }

    // ───── §22 ClockWords / correction / phonetic names
    @Test fun clockNeedsExplicitTimeWords() {
        assertFalse(ClockWords.explicitBareClock("نه"))
        assertFalse(ClockWords.explicitBareClock("یه"))
        assertTrue(ClockWords.explicitBareClock("7"))
        assertTrue(ClockWords.explicitBareClock("هفت و نیم"))
        assertTrue(ClockWords.explicitBareClock("هشت شب"))
        // لاگ ۲۳:۴۷:۱۸: «نه، به زمان زنگ بزن» ⇒ «فردا ساعت ۹ صبح یا ۹ شب؟»
        val n = CallNorm.normalize("نه، به زمان زنگ بزن.")
        assertFalse(n.pats.toString(), n.pats.contains("bare-clock"))
        assertEquals("به زمان زنگ بزن", n.text)
        assertEquals("زمان", CallIntent.parse("نه، به زمان زنگ بزن.")?.who)
        // ساعت واقعی همچنان
        assertTrue(CallNorm.normalize("هفت و نیم به مامانم زنگ بزن").pats.contains("bare-clock"))
        assertTrue(CallNorm.normalize("نه و نیم به مامانم زنگ بزن").pats.contains("bare-clock"))
        assertEquals("ساعت هشت", CallNorm.normalize("نه، ساعت هشت").text.let { if (it.startsWith("نه")) "x" else it })
    }

    @Test fun phoneticContactName() {
        assertTrue(PhoneticName.same("زمان", "سمانه"))
        assertTrue(PhoneticName.same("ثمانه", "سمانه"))
        assertFalse(PhoneticName.same("سارا", "مریم"))
        assertFalse(PhoneticName.same("علی", "الی"))   // کلید کوتاه
        val cs = listOf(ContactMatch.Contact("سمانه", "k1"), ContactMatch.Contact("مریم", "k2"), ContactMatch.Contact("سامان", "k3"))
        val r = ContactMatch.rank("زمان", cs)
        assertEquals(ContactMatch.Kind.CANDIDATES, r.kind)                 // هرگز STRONG ⇒ همیشه یک سؤال
        assertEquals("سمانه", r.best!!.c.name)
        assertEquals(ContactMatch.Kind.STRONG, ContactMatch.rank("سمانه", cs).kind)
    }

    // ───── §23 CommandClause
    @Test fun commandFromLastClause() {
        // لاگ ۲۳:۴۶:۲۱
        assertEquals(MediaCommands.Cmd.PREVIOUS, MediaCommands.parse("متوجه شدی چیکار کنی؟ آهنگ قبلی رو بذار."))
        assertNull(MediaCommands.parseSong("متوجه شدی چیکار کنی؟ آهنگ قبلی رو بذار."))
        assertEquals("شادمهر", MediaCommands.parseSong("خیلی خسته‌ام. یه آهنگ از شادمهر بذار"))
        assertEquals("آهنگ Dr. Dre رو پخش کن", CommandClause.of("آهنگ Dr. Dre رو پخش کن"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("آهنگ بعدی"))
    }

    // ───── §7 quote + §8 polite request
    @Test fun clarificationQuotesShownTextAndPoliteRequestIsPlay() {
        assertEquals("منظورت «پخش کن» بود؟", FinalTranscript.question("پخش کن."))
        assertTrue(TurnIntent.of("می‌تونی برام آهنگ بذاری؟").wanted.contains(TurnIntent.I.PLAY))
        assertTrue(TurnIntent.of("آهنگ نذاری").negated.contains(TurnIntent.I.PLAY) || !TurnIntent.of("آهنگ نذاری").wanted.contains(TurnIntent.I.PLAY))
    }

    // ───── §24 duck re-arm
    @Test fun duckRearmTable() {
        val D = OwnPlaybackListen.DUCK_GAIN
        data class R(val i: OwnPlaybackListen.In, val gain: Double, val why: OwnPlaybackListen.Reason)
        val rows = listOf(
            R(OwnPlaybackListen.In(true, true, 6, false, 0, sinceReleaseMs = 3), 1.0, OwnPlaybackListen.Reason.REARM),    // لاگ ۲۳:۴۶:۴۱.۰۳۷→.۰۴۰
            R(OwnPlaybackListen.In(true, true, 6, false, 0, sinceReleaseMs = 1499), 1.0, OwnPlaybackListen.Reason.REARM),
            R(OwnPlaybackListen.In(true, true, 6, false, 0, sinceReleaseMs = 1500, erleDb = 3.0), D, OwnPlaybackListen.Reason.VOICE),
            R(OwnPlaybackListen.In(true, true, 6, false, 0, erleDb = -2.0), 1.0, OwnPlaybackListen.Reason.AEC_UNTRUSTED),  // ERLE≈−۲ dB
            R(OwnPlaybackListen.In(true, true, 6, false, 0, erleDb = 0.0), D, OwnPlaybackListen.Reason.VOICE),
            R(OwnPlaybackListen.In(true, true, 2, false, 0, erleDb = -2.0), 1.0, OwnPlaybackListen.Reason.IDLE),
            R(OwnPlaybackListen.In(true, true, 0, true, 1000, erleDb = -5.0), D, OwnPlaybackListen.Reason.HOLD),
        )
        for (r in rows) { val o = OwnPlaybackListen.decide(r.i); assertEquals(r.toString(), r.gain, o.gain, 1e-9); assertEquals(r.toString(), r.why, o.reason) }
    }

    // ───── §25 WaitText
    @Test fun noThinkingTextOnScreen() {
        assertEquals("", WaitText.THINKING)
        assertEquals("", WaitText.tick(3))
        assertTrue(WaitText.tick(16).startsWith("اینترنت کند"))
        assertEquals("", HomeStatus.of("thinking", false, null, true, "ولورا").title)
        val src = java.io.File("src/main/java/ir/dastyar/agent").walk().filter { it.isFile && it.name.endsWith(".kt") }
        for (f in src) f.readLines().forEachIndexed { i, l ->
            val code = l.substringBefore("//").trim()
            if (code.startsWith("*") || code.startsWith("/*")) return@forEachIndexed
            for (bad in listOf("\"دارم فکر می‌کنم…\"", "\"در حال فکر کردن…\"", "\"در حال فکر کردن… "))
                assertFalse("${f.name}:${i + 1} $l", code.contains(bad))
        }
    }

    // ───── §26 WakeConfirm
    @Test fun wakeConfirmTable() {
        data class R(val strong: Boolean, val cloud: Boolean?, val off: Boolean, val want: WakeConfirm.D)
        val rows = listOf(
            R(true, null, false, WakeConfirm.D.GREET_OR_RUN),
            R(true, false, false, WakeConfirm.D.GREET_OR_RUN),
            R(false, true, false, WakeConfirm.D.GREET_OR_RUN),
            R(false, false, false, WakeConfirm.D.SILENT),      // لاگ ۲.۳۲.۱۰ ۰۰:۰۵:۴۸: آهنگ اپ دیگر، partial ضعیف ⇒ بی سلام
            R(false, null, false, WakeConfirm.D.SILENT),       // رونویسی نیامد ⇒ ضعیف بی‌صدا
            R(false, false, true, WakeConfirm.D.GREET_OR_RUN), // سنجش دوم خاموش (رفتار قبلی)
        )
        for (r in rows) assertEquals(r.toString(), r.want, WakeConfirm.decide(r.strong, r.cloud, r.off))
        assertTrue(WakeConfirm.feedbackAtHit(true)); assertFalse(WakeConfirm.feedbackAtHit(false))
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.afterReject("بیدارم", strong = false))
        assertEquals(GreetFlow.Step.GREET_THEN_LISTEN, GreetFlow.afterReject("بیدارم", strong = true))
        assertTrue(GreetFlow.nameOnlyRejects(null, null, strong = false))
        assertFalse(GreetFlow.nameOnlyRejects("x", null, strong = false))
        assertFalse(GreetFlow.nameOnlyRejects("x y z w", "no name", strong = true))
    }

    // ───── §27 Identity — هیچ اسم ثابتی؛ جدول با چند اسم بیدارباش (تک‌کلمه، پیش‌فرض، دوکلمه‌ای)
    private val wakeNames = listOf(WakeMatcher.DEFAULT_PHRASE, "مریم", "کیانا", "سلام دستیار")

    @Test fun identityFollowsConfiguredWakeName() {
        for (me in wakeNames) {
            assertEquals(me, Identity.assistantName(me))
            assertEquals("من $me هستم.", Identity.answer(Identity.Q.MY_NAME, me, null))
            val b = Identity.block(me, null)
            assertTrue(b, b.contains("اسم تو «$me» است"))
            assertTrue(b, b.contains("یک بار بپرس"))
            assertTrue(Identity.block(me, "یاسین").contains("«یاسین»"))
            assertTrue(Identity.isSelf(me, me))
            assertTrue(Identity.isSelf("«$me»", me))
            assertFalse(Identity.isSelf("علی", me))
            assertEquals("آهنگ بذار", Identity.stripName("$me آهنگ بذار", me))
            assertEquals("آهنگ بذار", Identity.stripName("$me، آهنگ بذار", me))
            assertEquals("به علی زنگ بزن", Identity.stripName("به علی زنگ بزن $me", me))
            assertEquals("به علی زنگ بزن", Identity.stripName("به علی زنگ بزن", me))
            assertTrue(CallBridge.disclosureFor("آقای جهان", me).contains("من $me هستم"))
            assertTrue(CallBridge.systemInstruction("رستوران", "x", "d", me).contains("تو «$me» هستی"))
        }
        // اسم پیش‌فرض فقط وقتی تنظیمات خالی است
        assertEquals(WakeMatcher.DEFAULT_PHRASE, Identity.assistantName("  "))
        // اسم یک کاربر برای کاربر دیگر «خود» نیست
        assertFalse(Identity.isSelf("مریم", "کیانا"))
        assertEquals("مریم آهنگ بذار", Identity.stripName("مریم آهنگ بذار", "کیانا"))
        assertEquals("آهنگ بذار", Identity.stripName("کیانا جان آهنگ بذار", "کیانا"))
        assertEquals("آهنگ بذار", Identity.stripName("کیاناجان آهنگ بذار", "کیانا"))
    }

    @Test fun identityQuestions() {
        assertEquals(Identity.Q.MY_NAME, Identity.question("اسمت چیه؟"))
        assertEquals(Identity.Q.OWNER_NAME, Identity.question("اسم من چیه؟"))
        assertNull(Identity.question("آهنگ بذار"))
        assertEquals("تو یاسین هستی.", Identity.answer(Identity.Q.OWNER_NAME, "مریم", "یاسین"))
        assertTrue(Identity.answer(Identity.Q.OWNER_NAME, "مریم", null).endsWith("؟"))
    }

    /** صاحب پروژه (۲۰۲۶-۱۲-۲۱): «سارا» فقط مثال بود؛ هیچ مسیر کد/پرامپت/متن ثابت اسم خاصی را اسم دستیار فرض نمی‌کند */
    @Test fun noHardcodedExampleWakeNameInProductionCode() {
        val src = java.io.File("src/main/java").walk().filter { it.isFile && it.name.endsWith(".kt") }
        for (f in src) f.readLines().forEachIndexed { i, l ->
            val code = l.substringBefore("//").trim()
            if (code.startsWith("*") || code.startsWith("/*")) return@forEachIndexed
            assertFalse("${f.name}:${i + 1} $l", code.contains("سارا"))
        }
    }
}
