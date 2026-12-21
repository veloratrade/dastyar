package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ir.dastyar.agent.SafetyGuard.Risk as R
import ir.dastyar.agent.ConfirmPolicy.D as PD
import ir.dastyar.agent.ConfirmPolicy.Ask as PA
import ir.dastyar.agent.TurnNames.Hit as H

/** ۲.۳۲.۱۳ — جدول‌های §28 (بازنویسی) و §36–§44 (docs/specs/policy-rules.md). هر ردیف = (قانون × ورودی). */
class Policy23213Test {

    // ───── §28: every risk × target × params × channel × voice × answeredOnce — one decision point, max one question, identity-only for high risk
    @Test fun confirmPolicyFullTable() {
        val high = ConfirmPolicy.IDENTITY_ONLY
        assertEquals(setOf(R.PAYMENT, R.DELETE, R.INSTALL, R.SETTINGS_SECURITY), high)
        var rows = 0
        for (risk in R.values()) for (t in listOf(true, false)) for (p in listOf(true, false)) for (c in listOf(true, false))
            for (v in listOf(true, false)) for (a in listOf(true, false)) {
                val i = ConfirmPolicy.In(risk, t, p, c, v, answeredOnce = a)
                val certain = t && p && c && v
                val wantD = when { risk == R.NONE -> PD.RUN; a -> PD.RUN; certain -> PD.RUN; else -> PD.ASK_ONE }
                assertEquals("$risk t=$t p=$p c=$c v=$v answered=$a", wantD, ConfirmPolicy.decide(i))
                val wantAsk = if (wantD == PD.ASK_ONE) (if (risk in high) PA.IDENTITY else PA.COMBINED) else PA.NONE
                assertEquals("ask $risk t=$t v=$v a=$a", wantAsk, ConfirmPolicy.ask(i))
                rows++
            }
        assertEquals(R.values().size * 32, rows)
    }

    /** پرداخت/حذف/نصب/تنظیم امنیتی با هدف قطعی و صدای کافی ⇒ هیچ سؤالی (صاحب پروژه: «اگر هدف دقیق است، اصلاً سؤال نه») */
    @Test fun highRiskCertainTargetRunsWithoutQuestion() {
        for (r in ConfirmPolicy.IDENTITY_ONLY) assertEquals(r.name, PD.RUN, ConfirmPolicy.decide(ConfirmPolicy.In(r, targetCertain = true, voiceOk = true)))
    }

    /** «آره» به سؤال هویت ⇒ همان لحظه انجام، بی «حذفش کنم؟» (زنجیره‌ی سؤال در هیچ جریانی) */
    @Test fun noSecondQuestionAfterYes() {
        for (r in R.values().filter { ConfirmPolicy.remembersYes(it) }) {
            val scope = ConfirmScope(); scope.newTask(1)
            val before = ConfirmPolicy.In(r, targetCertain = false, voiceOk = false, answeredOnce = scope.answered(r))
            assertEquals(PD.ASK_ONE, ConfirmPolicy.decide(before))
            scope.markAnswered(r)   // کاربر به همان یک سؤال «آره» گفت
            val after = ConfirmPolicy.In(r, targetCertain = false, voiceOk = false, answeredOnce = scope.answered(r))
            assertEquals("second question for $r", PD.RUN, ConfirmPolicy.decide(after))
            scope.newTask(2)   // کار تازه: آن «آره» دیگر معتبر نیست
            assertFalse(scope.answered(r))
        }
        // تماس: هر تماس یک شماره‌گیری؛ «آره» به تماس دوم منتقل نمی‌شود
        val s = ConfirmScope(); s.newTask(1); s.markAnswered(R.CALL); assertFalse(s.answered(R.CALL))
    }

    @Test fun identityQuestionShape() {
        val (shown, spoken) = ConfirmPolicy.identityQuestion("Telegram")
        assertEquals("Telegram، همینه؟", shown)
        assertTrue(spoken.startsWith("Telegram، "))
        assertFalse(shown.contains("کنم؟"))
        assertEquals("همین، همینه؟", ConfirmPolicy.identityQuestion("  ").first)
    }

    @Test fun riskTargetTable() {
        data class Row(val req: String, val screen: String, val certain: Boolean)
        val rows = listOf(
            Row("تلگرام رو حذف کن", "تلگرام نسخه ۱۲ حذف نصب باز کردن", true),
            Row("تلگرام رو حذف کن", "Telegram Uninstall Open", false),          // اسم روی صفحه به خط دیگر ⇒ یک سؤال هویت
            Row("اسنپ رو نصب کن", "اسنپ درخواست خودرو نصب", true),
            Row("اسنپ رو نصب کن", "اسنپ فود نصب", true),
            Row("برنامه رو حذف کن", "تلگرام حذف نصب", false),                   // مفعول ندارد ⇒ نامطمئن
            Row("قبض برق رو پرداخت کن", "قبض برق مبلغ ۲۰۰ هزار پرداخت", true),
            Row("قبض برق رو پرداخت کن", "قبض گاز پرداخت", false),
        )
        for (r in rows) assertEquals(r.toString(), r.certain, RiskTarget.certain(listOf(r.req), r.screen))
        assertEquals("Telegram", RiskTarget.name("حذف نصب برنامه‌ی Telegram", "حذف نصب"))
        assertEquals("حذف نصب", RiskTarget.name("", "حذف نصب"))
    }

    // ───── §36 card-to-card
    @Test fun cardTransferDecisionTable() {
        data class Row(val nameNow: String?, val seen: String?, val commit: Boolean, val back: Boolean, val card: Boolean, val want: CardTransfer.D)
        val rows = listOf(
            Row(null, null, false, false, false, CardTransfer.D.RUN),              // منوی «کارت به کارت»، فرم
            Row(null, null, false, false, true, CardTransfer.D.RUN),               // «ادامه/استعلام» روی فرم پرشده ⇒ صفحه‌ی اسم
            Row("علی رضایی", null, false, false, true, CardTransfer.D.NAME_CHECK), // اسم دیده شد ⇒ تنها سؤال
            Row("علی رضایی", "علی رضایی", true, false, true, CardTransfer.D.NAME_CHECK),
            Row(null, "علی رضایی", true, false, false, CardTransfer.D.NAME_CHECK), // اسم پیش‌تر دیده شد، دکمه‌ی انتقال
            Row(null, null, true, false, true, CardTransfer.D.REFUSE),             // دکمه‌ی انتقال بی هیچ اسمی ⇒ زده نمی‌شود
            Row(null, null, true, false, false, CardTransfer.D.RUN),               // کاشی «انتقال وجه» در صفحه‌ی اصلی
            Row("علی رضایی", null, false, true, true, CardTransfer.D.RUN),         // بازگشت/ویرایش هرگز سؤال نیست
        )
        for (r in rows) assertEquals(r.toString(), r.want, CardTransfer.decide(CardTransfer.In(r.nameNow, r.seen, r.commit, r.back, r.card)))
    }

    @Test fun cardTransferThroughConfirmPolicy() {
        val t = CardTransfer.In("علی رضایی", null, commit = true, backOrEdit = false, cardFilled = true)
        val i = ConfirmPolicy.In(R.PAYMENT, targetCertain = true, voiceOk = true, transfer = t)
        assertEquals(PD.NAME_CHECK, ConfirmPolicy.decide(i))            // حتی با درخواست قطعی و صدای کافی: یک بررسی اسم
        assertEquals(PA.NAME_CHECK, ConfirmPolicy.ask(i))
        assertEquals(PD.RUN, ConfirmPolicy.decide(i.copy(answeredOnce = true)))   // «آره» ⇒ دکمه‌های بعدی همان انتقال بی سؤال
        assertEquals(PD.REFUSE, ConfirmPolicy.decide(i.copy(transfer = CardTransfer.In(null, null, true, false, true))))
        // دکمه‌ی «تایید» بی واژه‌ی پرداخت (risk=NONE) در کار انتقال هم سنجیده می‌شود
        assertEquals(PD.NAME_CHECK, ConfirmPolicy.decide(ConfirmPolicy.In(R.NONE, true, voiceOk = true, transfer = t)))
    }

    @Test fun holderNameTable() {
        data class Row(val labels: List<String>, val want: String?)
        val rows = listOf(
            Row(listOf("کارت مقصد", "6037-9911-2345-6789", "نام دارنده کارت", "علی رضایی", "مبلغ", "۵۰۰٬۰۰۰ ریال", "تایید"), "علی رضایی"),
            Row(listOf("دارنده‌ی کارت: مریم احمدی", "ادامه"), "مریم احمدی"),
            Row(listOf("صاحب کارت مقصد", "سمانه کریمی"), "سمانه کریمی"),
            Row(listOf("انتقال به نام زهرا محمدی", "تایید"), "زهرا محمدی"),
            Row(listOf("Card holder: ALI REZAEI", "Confirm"), "ALI REZAEI"),
            Row(listOf("نام دارنده کارت", "۵۰۰٬۰۰۰ ریال"), null),             // بعد از برچسب، اسم نیست
            Row(listOf("کارت به کارت", "شماره کارت مقصد", "مبلغ", "ادامه"), null),
            Row(listOf("نام گیرنده: رضا", "تایید"), "رضا"),
        )
        for (r in rows) assertEquals(r.labels.toString(), r.want, CardTransfer.holderName(r.labels))
    }

    @Test fun cardTransferWordsTable() {
        for (t in listOf("به علی کارت به کارت کن پونصد تومن", "۵۰ تومن کارت‌به‌کارت کن به مریم", "به حساب سمانه پول بریز", "صد هزار تومن واریز کن به رضا"))
            assertTrue(t, CardTransfer.isTask(listOf(t)))
        for (t in listOf("به علی زنگ بزن", "کارت ویزیت علی رو بفرست", "آهنگ بذار")) assertFalse(t, CardTransfer.isTask(listOf(t)))
        for (l in listOf("تایید", "تأیید و انتقال", "ادامه", "انتقال وجه", "پرداخت", "Confirm")) assertTrue(l, CardTransfer.commitLabel(l))
        for (l in listOf("بازگشت", "ویرایش", "انصراف", "Cancel")) { assertTrue(l, CardTransfer.backLabel(l)); assertFalse(l, CardTransfer.commitLabel(l)) }
        assertTrue(CardTransfer.finalLabel("انتقال وجه")); assertTrue(CardTransfer.finalLabel("پرداخت"))
        assertFalse(CardTransfer.finalLabel("ادامه")); assertFalse(CardTransfer.finalLabel("تایید")); assertFalse(CardTransfer.finalLabel("استعلام"))
        assertTrue(CardTransfer.cardFilled(listOf("6037 9911 2345 6789")))
        assertTrue(CardTransfer.cardFilled(listOf("۶۰۳۷-۹۹۱۱-۲۳۴۵-۶۷۸۹")))
        assertFalse(CardTransfer.cardFilled(listOf("6037-99**-****-6789")))   // کارت مبدأ ستاره‌دار
        assertFalse(CardTransfer.cardFilled(listOf("مبلغ 500000")))
    }

    @Test fun cardTransferQuestionIsSecondPersonAndNamesTheHolder() {
        val (shown, spoken) = CardTransfer.question("علی رضایی")
        assertEquals("علی رضایی، همینه؟ برای ایشون کارت به کارت کنم؟", shown)
        assertTrue(spoken.startsWith("علی رضایی، "))
        assertFalse(PersonCheck.wrongPerson(shown))
        assertEquals(30_000L, CardTransfer.WAIT_MS)
        assertEquals(VoiceConfirm.MAX_WAIT_MS, CardTransfer.WAIT_MS)
        assertEquals(ToolOutcome.Kind.FAILED, ToolOutcome.of(CardTransfer.REFUSE_RESULT).kind)
        assertEquals(CardTransfer.REFUSE_LINE, ToolOutcome.of(CardTransfer.REFUSE_RESULT).line)
    }

    // ───── §37 yes/no answer evidence (log 2.32.11 lines 354, 365, 391)
    @Test fun confirmEvidenceTable() {
        data class Row(val turn: Boolean, val session: Boolean, val guest: Boolean, val want: Boolean)
        val rows = listOf(Row(true, false, false, true), Row(false, true, false, true), Row(false, false, false, false),
            Row(true, true, true, false), Row(false, true, true, false))
        for (r in rows) assertEquals(r.toString(), r.want, ConfirmEvidence.sessionVerified(r.turn, r.session, r.guest))
        // خط ۳۶۵: 0.42 ≥ رد 0.33 با شواهد همین گفت‌وگو ⇒ پذیرفته؛ خط ۳۸۹ (0.17، ۶۶ قاب) هنوز پذیرفته نیست
        val ok = ConfirmGate.decide(ConfirmGate.In(true, false, ConfirmEvidence.sessionVerified(false, true, false), SpeakerVerify.Verdict.UNSURE, 0.42, 46, 0.33))
        assertEquals(ConfirmGate.D.ACCEPT, ok.first)
        val low = ConfirmGate.decide(ConfirmGate.In(true, false, true, SpeakerVerify.Verdict.UNSURE, 0.17, 66, 0.33))
        assertEquals(ConfirmGate.D.ASK_AGAIN, low.first)
        // صدای آشکارا دیگری هنوز نادیده (امنیت کم نشد)
        val other = ConfirmGate.decide(ConfirmGate.In(true, false, true, SpeakerVerify.Verdict.UNSURE, 0.10, 200, 0.33))
        assertEquals(ConfirmGate.D.IGNORE, other.first)
    }

    // ───── §38 local contact-not-found question
    @Test fun missingContactAnswerTable() {
        data class Row(val text: String, val parsed: String?, val cancel: Boolean, val command: Boolean, val want: MissingContact.A)
        val rows = listOf(
            Row("سمانه", null, false, false, MissingContact.A.Name("سمانه")),
            Row("به اسم سمانه جون سیو شده", null, false, false, MissingContact.A.Name("سمانه جون")),
            Row("اسمش مامان", null, false, false, MissingContact.A.Name("مامان")),
            Row("به سمانه زنگ بزن", "سمانه", false, false, MissingContact.A.Name("سمانه")),
            Row("نه ولش کن", null, true, false, MissingContact.A.Cancel),
            Row("آهنگ بذار", null, false, true, MissingContact.A.NewRequest),
            Row("نمیدونم والا یادم نیست چی نوشتم اون موقع", null, false, false, MissingContact.A.Unclear),
            Row("09121234567", null, false, false, MissingContact.A.Name("09121234567")),
        )
        for (r in rows) assertEquals(r.text, r.want, MissingContact.answer(r.text, r.parsed, r.cancel, r.command))
        val (q, qs) = MissingContact.question("بسام همونه")
        assertTrue(q.contains("«بسام همونه»")); assertTrue(q.endsWith("؟")); assertFalse(PersonCheck.wrongPerson(q)); assertTrue(qs.endsWith("؟"))
    }

    // ───── §39 Vosk n-best
    @Test fun voskNbestTexts() {
        val t = VoskNbest.texts(listOf(listOf("سارا به سمانه زنگ بزن", "سارا بسام همونه زنگ بزن", "سارا به سمانه زنگ بزنم"), listOf("", "لطفا")))
        assertEquals("سارا به سمانه زنگ بزن", t.first())
        assertTrue(t.contains("سارا بسام همونه زنگ بزن"))
        assertTrue(t.contains("سارا به سمانه زنگ بزن لطفا"))
        assertTrue(t.size <= VoskNbest.MAX)
        assertEquals(t.distinct(), t)
        assertTrue(VoskNbest.texts(emptyList()).isEmpty())
        assertTrue(VoskNbest.texts(listOf(listOf("", " "))).isEmpty())
        val many = VoskNbest.texts(listOf((1..9).map { "a$it" }, (1..9).map { "b$it" }))
        assertEquals(VoskNbest.MAX, many.size)
    }

    @Test fun turnNamesWithVoskThirdSource() {
        data class Row(val prim: TurnNames.Cand, val alts: List<TurnNames.Cand>, val vosk: List<TurnNames.Cand>, val who: String, val certain: Boolean)
        val none = TurnNames.Cand("بسام همونه", H.NONE)
        val rows = listOf(
            Row(TurnNames.Cand("سمانه", H.STRONG, "k1"), emptyList(), listOf(TurnNames.Cand("سامان", H.STRONG, "k2")), "سمانه", true),   // اول رونویسی اجرا
            Row(none, listOf(TurnNames.Cand("سمانه", H.STRONG, "k1")), listOf(TurnNames.Cand("سامان", H.STRONG, "k2")), "سمانه", false), // زنده پیش از Vosk
            Row(none, emptyList(), listOf(TurnNames.Cand("سمانه", H.STRONG, "k1")), "سمانه", false),                                  // Vosk تنها منبع
            Row(none, listOf(TurnNames.Cand("x", H.NONE)), listOf(TurnNames.Cand("سمانه", H.WEAK, "k1"), TurnNames.Cand("سمان", H.WEAK, "k1")), "سمانه", false),
            Row(none, emptyList(), listOf(TurnNames.Cand("سمانه", H.STRONG, "k1"), TurnNames.Cand("سامان", H.WEAK, "k2")), "سمانه", false), // تنها قوی
            Row(none, emptyList(), listOf(TurnNames.Cand("سمانه", H.STRONG, "k1"), TurnNames.Cand("سامان", H.STRONG, "k2")), "بسام همونه", false), // دو مخاطب ⇒ هیچ
            Row(none, emptyList(), emptyList(), "بسام همونه", false),
        )
        for (r in rows) { val p = TurnNames.pick(r.prim, r.alts, r.vosk); assertEquals(r.toString(), r.who, p.who); assertEquals(r.toString(), r.certain, p.certain) }
    }

    // ───── §40 orb hint
    @Test fun orbHintTable() {
        for (g in OrbTouch.D.values()) {
            assertEquals(g == OrbTouch.D.DOCK, OrbHint.decide(false, g))
            assertFalse(OrbHint.decide(true, g))   // یک بار برای همیشه
        }
        assertTrue(OrbHint.sayNow(true, 1, false, false))
        assertFalse(OrbHint.sayNow(true, 0, false, false))   // نه پیش از اولین دستور
        assertFalse(OrbHint.sayNow(true, 2, true, false))    // صدای کاربر منتظر است
        assertFalse(OrbHint.sayNow(true, 2, false, true))
        assertFalse(OrbHint.sayNow(false, 2, false, false))
        assertFalse(PersonCheck.wrongPerson(OrbHint.SHOWN))
    }

    // ───── §41 one answer from every reading (log 2.32.12 lines 31–47)
    @Test fun oneAnswerTable() {
        assertEquals(2, OneAnswer.pick(null, listOf(2, null)))
        assertEquals(1, OneAnswer.pick(1, listOf(2)))          // رونویسی اصلی روشن ⇒ همان
        assertNull(OneAnswer.pick(null, listOf(1, 2)))          // متفاوت ⇒ نامفهوم
        assertEquals(2, OneAnswer.pick(null, listOf(2, 2)))
        assertNull(OneAnswer.pick<Int>(null, listOf(null, null)))
        // گفتار ناقص ابری + Vosk «دو» ⇒ سیم ۲ بی سؤال دوباره
        val sims = listOf("ایرانسل", "همراه اول")
        val readings = listOf("سیستم کارته", "سیم کارت دو")
        fun slot(t: String) = ((SimAnswer.decide(t, sims) as? SimAnswer.R.Pick)?.ref as? SimChoice.Ref.Slot)?.n
        assertEquals(2, OneAnswer.pick(slot(readings[0]), readings.drop(1).map { slot(it) }))
    }

    // ───── §42 / §43
    @Test fun callVerifyAndHedgePool() {
        assertEquals(CallVerify.Mode.PARALLEL, CallVerify.mode(isCall = true, contaminated = false))
        assertEquals(CallVerify.Mode.BLOCKING, CallVerify.mode(isCall = true, contaminated = true))
        assertEquals(CallVerify.Mode.BLOCKING, CallVerify.mode(isCall = false, contaminated = false))
        assertTrue(CallVerify.uncertain(plainArrived = true, plainIsCall = false))
        assertFalse(CallVerify.uncertain(plainArrived = true, plainIsCall = true))
        assertFalse(CallVerify.uncertain(plainArrived = false, plainIsCall = false))
        assertTrue(HedgePool.KEEP_ALIVE_S * 1000 > 31_000)   // خط ۸۱: ۳۱ ثانیه بعد از گرم کردن
        assertTrue(HedgePool.prewarmAtCapture(true)); assertFalse(HedgePool.prewarmAtCapture(false))
    }

    // ───── Verbatim: joined words are not "not read" (log 2.32.12 line 95)
    @Test fun verbatimJoinedWords() {
        assertEquals(VerbatimCheck.Result.OK, VerbatimCheck.check("منظورت چیه؟ چه کاری انجام بدم؟", "منظورت چیه؟ چهکاری انجام بدم؟").result)
        assertEquals(VerbatimCheck.Result.OK, VerbatimCheck.check("چهکاری انجام بدم؟", "چه کاری انجام بدم؟").result)
        assertEquals(VerbatimCheck.Result.DEVIATED, VerbatimCheck.check("منظورت چیه؟ چه کاری انجام بدم؟", "سلام خوبی امروز").result)
    }

    // ───── offer audio prefetched under the same key it is spoken with
    @Test fun offerSpokenIsStable() {
        val o = Continuity.offerSpoken()
        val again = SelfLine.vet(Continuity.OFFER_SHOWN, o, SelfLine.Purpose.CONFIRM)?.second ?: o
        assertEquals(o, again)
    }

    // ───── no "press the button" anywhere spoken (§29)
    @Test fun noButtonInstructionInConfirmLines() {
        for (l in listOf(ConfirmGate.GIVE_UP_SHOWN, ConfirmGate.GIVE_UP_SPOKEN, VoiceConfirm.GIVE_UP_TEXT, CardTransfer.GIVE_UP_SHOWN, CardTransfer.NO_SHOWN))
            assertFalse(l, l.contains("دکمه") || l.contains("دُکمه"))
    }
}
