package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ir.dastyar.agent.SafetyGuard.Risk as R
import ir.dastyar.agent.OrbTouch.D as OD
import ir.dastyar.agent.AnswerKind.K as AK
import ir.dastyar.agent.TurnNames.Hit as H

/** ۲.۳۲.۱۲ — جدول‌های §28–§35 (docs/specs/policy-rules.md). هر ردیف = (قانون × ورودی). */
class Policy23212Test {
    // ───── §28 ConfirmPolicy: every confirming tool × target certainty × params × channel × voice tier
    @Test fun confirmPolicyTable() {
        data class Row(val risk: SafetyGuard.Risk, val target: Boolean, val params: Boolean, val channel: Boolean, val voice: Boolean, val want: ConfirmPolicy.D)
        val run = ConfirmPolicy.D.RUN; val ask = ConfirmPolicy.D.ASK_ONE
        val rows = mutableListOf<Row>()
        // تماس، پیام (پیامک و پیام‌رسان)، اشتراک: قطعی + صدای کافی ⇒ بی سؤال؛ هر مجهول ⇒ یک سؤال
        for (risk in listOf(R.CALL, R.SEND_MESSAGE, R.SHARE_FILE)) {
            for (t in listOf(true, false)) for (p in listOf(true, false)) for (c in listOf(true, false)) for (v in listOf(true, false))
                rows += Row(risk, t, p, c, v, if (t && p && c && v) run else ask)
        }
        // ۲.۳۲.۱۳: پرداخت/حذف/نصب/تنظیم امنیتی هم همان قانون کلی (ALWAYS_ASK برداشته شد) — جدول کامل در Policy23213Test
        for (risk in listOf(R.PAYMENT, R.DELETE, R.INSTALL, R.SETTINGS_SECURITY)) { rows += Row(risk, true, true, true, true, run); rows += Row(risk, false, true, true, true, ask) }
        // بی خطر: هرگز سؤال
        rows += Row(R.NONE, false, false, false, false, run)
        for (r in rows) assertEquals(r.toString(), r.want, ConfirmPolicy.decide(ConfirmPolicy.In(r.risk, r.target, r.params, r.channel, r.voice)))
    }

    @Test fun onlyChannelGapIsNotAConfirmation() {
        assertTrue(ConfirmPolicy.onlyChannel(ConfirmPolicy.In(R.CALL, true, channelKnown = false, voiceOk = true)))
        assertFalse(ConfirmPolicy.onlyChannel(ConfirmPolicy.In(R.CALL, false, channelKnown = false, voiceOk = true)))
        assertFalse(ConfirmPolicy.onlyChannel(ConfirmPolicy.In(R.CALL, true, channelKnown = false, voiceOk = false)))
    }

    /** §20 تماس همان §28 است (نگاشت به برنامه‌ی تماس) */
    @Test fun callConfirmGoesThroughConfirmPolicy() {
        val M = CallConfirm.Match.values()
        for (m in M) for (v in listOf(true, false)) for (sim in listOf(true, false)) {
            val plan = CallConfirm.decide(CallConfirm.In(m, v, sim))
            val certain = (m == CallConfirm.Match.EXACT || m == CallConfirm.Match.PICKED) && v
            val want = when { !certain && sim -> CallConfirm.Plan.CONFIRM_WITH_SIM; !certain -> CallConfirm.Plan.CONFIRM; sim -> CallConfirm.Plan.ASK_SIM; else -> CallConfirm.Plan.CALL_NOW }
            assertEquals("$m voice=$v sim=$sim", want, plan)
        }
    }

    /** §28 پیام در پیام‌رسان: کانال × قطعیت مخاطب × متن (لاگ ۲.۳۲.۱۱ خط ۲۳۷–۲۷۸ و ۳۵۰–۳۹۲: «سلام، خوبی؟» به سمانه در تلگرام سه بار پرسیده شد) */
    @Test fun messengerCertaintyTable() {
        data class Row(val requests: List<String>, val draft: String, val screen: String, val target: Boolean, val params: Boolean)
        val req = "تو تلگرام به سمانه پیام بده که سلام، خوبی؟"
        val rows = listOf(
            Row(listOf(req), "سلام، خوبی؟", "سمانه آخرین بازدید اخیراً پیام", true, true),
            Row(listOf("ادامه بده", req), "سلام خوبی", "سمانه", true, true),                    // کار ادامه‌داده‌شده
            Row(listOf(req), "سلام، خوبی؟", "مریم آخرین بازدید", false, true),                   // چت دیگری باز است
            Row(listOf(req), "سلام عزیزم امروز میای؟", "سمانه", true, false),                    // متن دیگری نوشته شده
            Row(listOf("به سمانه توی تلگرام پیام بده"), "سلام", "سمانه", false, false),            // متن را کاربر نگفته
            Row(listOf("تو واتساپ به علی پیام بده که دیر میام"), "دیر میام", "علی رضایی", true, true),
            Row(listOf("ادامه بده"), "سلام", "سمانه", false, false),
        )
        for (r in rows) {
            val o = MessageCertainty.of(r.requests, r.draft, r.screen)
            assertEquals("target $r", r.target, o.targetCertain)
            assertEquals("params $r", r.params, o.paramsCertain)
        }
        // تلفیق با صدا: قطعی + صدای کافی ⇒ بی «بفرستم؟»
        val o = MessageCertainty.of(listOf(req), "سلام، خوبی؟", "سمانه")
        assertEquals(ConfirmPolicy.D.RUN, ConfirmPolicy.decide(ConfirmPolicy.In(R.SEND_MESSAGE, o.targetCertain, o.paramsCertain, voiceOk = true)))
        assertEquals(ConfirmPolicy.D.ASK_ONE, ConfirmPolicy.decide(ConfirmPolicy.In(R.SEND_MESSAGE, o.targetCertain, o.paramsCertain, voiceOk = false)))
    }

    // ───── §29 voice-only confirmation: never waits on a tap
    @Test fun voiceConfirmTable() {
        data class Row(val ans: Boolean?, val attempt: Int, val want: VoiceConfirm.D)
        val rows = listOf(
            Row(true, 1, VoiceConfirm.D.YES), Row(false, 1, VoiceConfirm.D.NO),
            Row(null, 1, VoiceConfirm.D.LISTEN_AGAIN), Row(null, VoiceConfirm.ATTEMPTS, VoiceConfirm.D.GIVE_UP),
            Row(true, VoiceConfirm.ATTEMPTS, VoiceConfirm.D.YES), Row(null, VoiceConfirm.ATTEMPTS + 1, VoiceConfirm.D.GIVE_UP),
        )
        for (r in rows) assertEquals(r.toString(), r.want, VoiceConfirm.decide(r.ans, r.attempt))
        assertTrue("bounded wait (no 90 s tap wait)", VoiceConfirm.MAX_WAIT_MS <= 30_000L)
    }

    /** §29: هیچ دکمه/کارت تأیید دستی در کد اصلی نمانده */
    @Test fun noManualConfirmationInProductionCode() {
        val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).firstOrNull { it.isDirectory } ?: return
        val overlay = java.io.File(root, "Overlay.kt").readText()
        assertFalse("confirm chips removed", overlay.contains("chip(\"انجام بده\""))
        assertFalse("no surfaced confirm card", overlay.contains("fun surfaceConfirmation"))
        assertFalse("no in-app confirm answer", overlay.contains("fun answerConfirmation"))
        assertFalse("no service confirm notification", overlay.contains("service.notifyConfirm(prompt)"))
        assertFalse("no 'press the button' line", overlay.contains("دُکمه رو بِزَن"))
        val main = java.io.File(root, "MainActivity.kt").readText()
        assertFalse("confirm bottom sheet removed", main.contains("fun confirmSheet("))
    }

    // ───── §30 orb touch: duration × state × touch size × pointers
    @Test fun orbTouchTable() {
        data class Row(val ms: Long, val ptr: Int, val major: Float, val size: Float, val active: Boolean, val out: Boolean, val want: OrbTouch.D)
        val rows = mutableListOf<Row>()
        for (active in listOf(true, false)) for (out in listOf(true, false)) for (ms in listOf(60L, 300L, 549L, 550L, 900L)) {
            val want = when { !active && !out -> OD.START; ms >= OrbTouch.LONG_MS -> OD.STOP; else -> OD.DOCK }
            rows += Row(ms, 1, 10f, 0.1f, active, out, want)
            rows += Row(ms, 2, 10f, 0.1f, active, out, OD.IGNORE)          // دو انگشت
            rows += Row(ms, 1, 70f, 0.15f, active, out, want)              // نوک انگشت پهن (~۱۱ میلی‌متر) لمس عادی است
            rows += Row(ms, 1, 160f, 0.1f, active, out, OD.IGNORE)         // کف دست (قطر بزرگ)
            rows += Row(ms, 1, 10f, 0.6f, active, out, OD.IGNORE)          // سطح بزرگ
        }
        for (r in rows) assertEquals(r.toString(), r.want, OrbTouch.decide(OrbTouch.In(r.ms, r.ptr, r.major, r.size, r.active, r.out)))
        // لمس کوتاه هنگام حرف/کار هرگز توقف نیست
        assertEquals(OD.DOCK, OrbTouch.decide(OrbTouch.In(120, 1, 8f, 0.05f, sessionOrTask = true, orbOut = true)))
        assertTrue(OrbTouch.LONG_MS in 500L..600L)
    }

    // ───── §31 a full command is never a «yes»
    @Test fun answerKindTable() {
        data class Row(val verdict: String?, val cmd: Boolean, val same: Boolean, val want: AnswerKind.K)
        val rows = listOf(
            Row("yes", true, false, AK.NEW_REQUEST),     // «به سمانه زنگ بزن» به «ادامه بدم؟» (لاگ خط ۴۶۸–۴۷۷)
            Row("yes", true, true, AK.YES),              // «آره زنگ بزن» به «زنگ بزنم؟»
            Row("yes", false, false, AK.YES),            // «آره»
            Row("no", true, false, AK.NO),               // «نه، آهنگ نذار»
            Row(null, true, false, AK.NEW_REQUEST),
            Row(null, false, false, AK.OTHER),
        )
        for (r in rows) assertEquals(r.toString(), r.want, AnswerKind.decide(r.verdict, r.cmd, r.same))
    }

    // ───── §32 voice evidence lives in one conversation
    @Test fun sessionEvidenceTable() {
        data class Row(val at: Long, val sess: Long, val cur: Long, val now: Long, val want: Boolean)
        val rows = listOf(
            Row(1_000, 3, 3, 30_000, true),
            Row(1_000, 2, 3, 30_000, false),            // گفت‌وگوی قبلی (لاگ خط ۱۰۷ → ۱۸۳)
            Row(1_000, 3, 3, 200_000, false),           // کهنه
            Row(5_000, 3, 3, 1_000, false),             // ساعت عقب
        )
        for (r in rows) assertEquals(r.toString(), r.want, SessionEvidence.usable(r.at, r.sess, r.cur, r.now, 120_000L))
    }

    // ───── §33 the asking model answers its own question
    @Test fun continueModelTable() {
        assertTrue(ContinueModel.light(askedInQuick = true, askedLight = false))   // لاگ خط ۱۲۶ → ۱۸۲ (helium ۶٫۲ ثانیه)
        assertTrue(ContinueModel.light(askedInQuick = false, askedLight = true))
        assertFalse(ContinueModel.light(askedInQuick = false, askedLight = false))
    }

    // ───── §34 contact from every transcript of the same turn
    @Test fun turnNamesTable() {
        data class Row(val p: TurnNames.Cand, val alts: List<TurnNames.Cand>, val who: String, val certain: Boolean)
        val rows = listOf(
            Row(TurnNames.Cand("بسام همونه", H.NONE), listOf(TurnNames.Cand("سمانه", H.STRONG, "k1")), "سمانه", false),   // لاگ خط ۱۰۵–۱۲۶
            Row(TurnNames.Cand("سمانه", H.STRONG, "k1"), listOf(TurnNames.Cand("سامان", H.STRONG, "k2")), "سمانه", true),
            Row(TurnNames.Cand("سمانه", H.WEAK, "k1"), emptyList(), "سمانه", false),
            Row(TurnNames.Cand("بسام", H.NONE), listOf(TurnNames.Cand("سمانه", H.STRONG, "k1"), TurnNames.Cand("سامان", H.STRONG, "k2")), "بسام", false),
            Row(TurnNames.Cand("بسام", H.NONE), listOf(TurnNames.Cand("سمانه", H.STRONG, "k1"), TurnNames.Cand("سمانه جان", H.STRONG, "k1")), "سمانه", false),
            Row(TurnNames.Cand("بسام", H.NONE), listOf(TurnNames.Cand("ونه", H.NONE)), "بسام", false),
        )
        for (r in rows) {
            val p = TurnNames.pick(r.p, r.alts)
            assertEquals(r.toString(), r.who, p.who); assertEquals(r.toString(), r.certain, p.certain)
        }
    }

    // ───── §35 contact cache
    @Test fun contactCacheTable() {
        data class Row(val built: Long, val now: Long, val changed: Long, val want: Boolean)
        val rows = listOf(
            Row(1_000, 5_000, 0, true), Row(0, 5_000, 0, false), Row(1_000, 5_000, 2_000, false),
            Row(1_000, 1_000 + ContactCache.TTL_MS + 1, 0, false), Row(1_000, 500, 0, false),
        )
        for (r in rows) assertEquals(r.toString(), r.want, ContactCache.fresh(r.built, r.now, r.changed))
    }

    // ───── latency marks: the user's thinking silence is not Velora's latency (لاگ خط ۳۹ و ۶۳)
    @Test fun latencyMarkTable() {
        data class Row(val cur: String, val inc: String, val want: Boolean)
        val rows = listOf(Row("wake", "turn", true), Row("", "wake", true), Row("turn", "wake", true), Row("", "turn", true), Row("wake", "wake", true))
        for (r in rows) assertEquals(r.toString(), r.want, LatencyMark.replaces(r.cur, r.inc))
    }

    // ───── unfinished task text survives «ادامه بده» (لاگ خط ۴۲۸ → ۴۴۸/۴۷۷)
    @Test fun pendingTextTable() {
        val prev = "تو تلگرام به سمانه پیام بده که سلام، خوبی؟"
        data class Row(val u: String, val p: String?, val want: String)
        val rows = listOf(Row("ادامه بده", prev, prev), Row("ادامه", prev, prev), Row("به علی زنگ بزن", prev, "به علی زنگ بزن"), Row("ادامه بده", null, "ادامه بده"))
        for (r in rows) assertEquals(r.toString(), r.want, PendingText.keep(r.u, r.p))
    }
}
