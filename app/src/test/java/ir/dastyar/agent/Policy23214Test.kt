package ir.dastyar.agent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۲.۱۴ §45–§61: جدول قانون × ورودی. شواهد: docs/specs/evidence/device-2.32.13-full-diag.txt */
class Policy23214Test {

    // §45
    @Test fun claimGuardOnlyWhenTheTurnAskedForTheTool() {
        val rows = listOf(
            Triple("چیکار می‌تونی انجام بدی؟", ClaimScope.Kind.SCHEDULE, false),   // diag 66–79
            Triple("چیکار می‌تونی انجام بدی؟", ClaimScope.Kind.CALL, false),
            Triple("سلام خوبی", ClaimScope.Kind.SCHEDULE, false),
            Triple("آب و هوا چطوره", ClaimScope.Kind.CALL, false),
            Triple("ساعت هفت به مامان زنگ بزن", ClaimScope.Kind.SCHEDULE, true),
            Triple("فردا یادم بنداز", ClaimScope.Kind.SCHEDULE, true),
            Triple("به علی زنگ بزن", ClaimScope.Kind.CALL, true),
            Triple("به علی زنگ بزن", ClaimScope.Kind.SCHEDULE, true),
            Triple("ساعت ۸ زنگ بزن به سارا", ClaimScope.Kind.SCHEDULE, true),
            Triple("با مریم تماس بگیر", ClaimScope.Kind.CALL, true),
            Triple("یادآوری بذار برای جلسه", ClaimScope.Kind.SCHEDULE, true),
        )
        rows.forEach { (req, k, want) -> assertEquals("$req/$k", want, ClaimScope.applies(k, req)) }
    }

    // §46
    @Test fun aShortTapNeverEndsAConversation() {
        data class R(val active: Boolean, val out: Boolean, val palm: Boolean, val want: ScreenTap.D)
        listOf(
            R(true, true, false, ScreenTap.D.DOCK),      // diag 105: backdrop during session → dock, consumed
            R(true, true, true, ScreenTap.D.IGNORE),
            R(false, true, false, ScreenTap.D.IGNORE),
            R(true, false, false, ScreenTap.D.PASS),     // orb in header: the screen is normal
            R(false, false, false, ScreenTap.D.PASS),
        ).forEach { r -> assertEquals(r.toString(), r.want, ScreenTap.backdrop(r.active, r.out, r.palm)) }
        assertEquals(ScreenTap.D.DOCK, ScreenTap.shortcut(true, taskRunning = true, speaking = false))
        assertEquals(ScreenTap.D.DOCK, ScreenTap.shortcut(true, taskRunning = false, speaking = true))
        assertEquals(ScreenTap.D.NEW_ASK, ScreenTap.shortcut(true, taskRunning = false, speaking = false))
        assertEquals(ScreenTap.D.NEW_ASK, ScreenTap.shortcut(false, taskRunning = false, speaking = false))
        ScreenTap.D.values().forEach { assertFalse(ScreenTap.ends(it)) }
    }

    // §47
    @Test fun staleShortcutQuestionNeverSwallowsAnotherCommand() {
        val A = ShortcutAnswer.Kind.ALARM; val C = ShortcutAnswer.Kind.CALL; val M = ShortcutAnswer.Kind.MESSAGE; val U = ShortcutAnswer.Kind.MUSIC
        listOf(
            Triple(A, "به سمانه پیام بده.", ShortcutAnswer.D.NEW_REQUEST),  // diag 192
            Triple(A, "هفت و نیم", ShortcutAnswer.D.APPLY),
            Triple(A, "ساعت تایمر بذار", ShortcutAnswer.D.APPLY),
            Triple(A, "به علی زنگ بزن", ShortcutAnswer.D.NEW_REQUEST),
            Triple(C, "علی", ShortcutAnswer.D.APPLY),
            Triple(C, "به علی زنگ بزن", ShortcutAnswer.D.APPLY),
            Triple(C, "یه آهنگ شاد پخش کن", ShortcutAnswer.D.NEW_REQUEST),
            Triple(M, "به سمانه پیام بده", ShortcutAnswer.D.APPLY),
            Triple(M, "سمانه که دیر میام", ShortcutAnswer.D.APPLY),
            Triple(M, "ساعت هفت زنگ بذار", ShortcutAnswer.D.NEW_REQUEST),
            Triple(U, "یه آهنگ آروم", ShortcutAnswer.D.APPLY),
            Triple(U, "به مامان زنگ بزن", ShortcutAnswer.D.NEW_REQUEST),
        ).forEach { (k, t, want) -> assertEquals("$k «$t»", want, ShortcutAnswer.decide(k, t)) }
    }

    // §48
    @Test fun answerToTheBodyQuestionIsTheMessageBody() {
        data class R(val q: String?, val task: String?, val ans: String, val cancel: Boolean, val other: Boolean, val want: String?)
        listOf(
            R("به سمانه چی بنویسم؟", "به سمانه پیام بده", "سلام خوبی", false, false, "به سمانه پیام بده که سلام خوبی"),   // diag 210–235
            R("به سمانه چی بنویسم؟", "به سمانه پیام بده.", "سلام، خوبی؟", false, false, "به سمانه پیام بده که سلام، خوبی؟"),
            R("تو تلگرام به علی چی بنویسم؟", "تو تلگرام به علی پیام بده", "دیر میام", false, false, "تو تلگرام به علی پیام بده که دیر میام"),
            R("به علی چی بگم؟", "به علی پیام بده", "فردا میام", false, false, "به علی پیام بده که فردا میام"),
            R("به سمانه چی بنویسم؟", "به سمانه پیام بده", "ولش کن", true, false, null),
            R("به سمانه چی بنویسم؟", "به سمانه پیام بده", "به مامان زنگ بزن", false, true, null),
            R("به سمانه چی بنویسم؟", "به سمانه پیام بده که سلام", "خوبی", false, false, null),   // body already there
            R("کدوم سمانه؟", "به سمانه پیام بده", "سمانه رضایی", false, false, null),               // not a body question
            R("به سمانه چی بنویسم؟", "آهنگ بذار", "سلام", false, false, null),
            R(null, "به سمانه پیام بده", "سلام", false, false, null),
            R("به مریم چی بنویسم؟", "به سمانه پیام بده", "سلام", false, false, null),               // different recipient
        ).forEach { r -> assertEquals(r.toString(), r.want, MessageBody.bind(r.q, r.task, r.ans, r.cancel, r.other)) }
        assertEquals(MessageBody.Req(null, "سمانه", null), MessageBody.parse("به سمانه پیام بده"))
        assertEquals(MessageBody.Req("تلگرام", "علی", "سلام"), MessageBody.parse("تو تلگرام به علی پیام بده که سلام"))
        assertNull(MessageBody.parse("به سمانه زنگ بزن"))
        assertNull(MessageBody.parse("پیام بده"))
    }

    // §49
    @Test fun modelChainStaggersAndCaps() {
        assertEquals(listOf("b", "a", "c"), ModelRace.order(listOf("a", "b", "c", "d"), setOf("d"), setOf("a", "c")))
        data class R(val i: Int, val el: Long, val prevFailed: Boolean, val fresh: Boolean, val freshRunning: Boolean, val want: Boolean)
        listOf(
            R(0, 0, false, true, false, true),
            R(1, 1000, false, true, true, false),
            R(1, 4000, false, true, true, true),         // staggered start
            R(1, 500, true, true, false, true),          // previous failed fast (503) → at once
            R(2, 9000, false, false, true, false),       // cooling model waits while a fresh one runs
            R(2, 9000, true, false, false, true),
            R(1, 15_000, true, true, false, false),      // step cap
        ).forEach { r -> assertEquals(r.toString(), r.want, ModelRace.shouldStart(r.i, r.el, r.prevFailed, r.fresh, r.freshRunning)) }
        assertTrue(ModelRace.giveUp(15_000, 1, 1)); assertTrue(ModelRace.giveUp(3000, 0, 0)); assertFalse(ModelRace.giveUp(3000, 1, 0))
        assertTrue(ModelRace.DOWN_SHOWN.endsWith("."))
    }

    // §50
    @Test fun spokenTextHasNoMarks() {
        listOf(
            "کارِ قَبلی نیمه‌کارِه موند؛ اِدامه بِدَم؟" to "کار قبلی نیمه‌کاره موند، ادامه بدم؟",   // diag 304
            "زمان‌بندی نشد؛ مثلاً بگو «ساعت هفت و نیم به مامانم زنگ بزن»." to "زمان‌بندی نشد، مثلن بگو ساعت هفت و نیم به مامانم زنگ بزن.",
            "باشه… یه لحظه" to "باشه، یه لحظه",
            "[تأییدشده] اپ «Telegram» باز شد." to "تأییدشده اپ Telegram باز شد.",
            "صفحه‌ٔ اول" to "صفحه‌\u200cی اول".replace("\u200c\u200c", "\u200c"),
            "حتماً" to "حتمن",
            "سلام (دوست من)!" to "سلام دوست من!",
            "یک/دو" to "یک دو",
            "جانم؟" to "جانم؟",
        ).forEach { (i, want) ->
            val got = SpokenText.normalize(i)
            assertEquals(i, want.replace("\u200c\u200c", "\u200c"), got.replace("\u200c\u200c", "\u200c"))
            assertTrue("$i → $got ${SpokenText.residue(got)}", SpokenText.residue(got).isEmpty())
        }
    }

    // §51
    @Test fun liveSentenceCompleteOnGenerationComplete() {
        assertTrue(LiveEnd.complete(152162, false, false, true))    // diag 303–306
        assertTrue(LiveEnd.complete(100, false, true, false))
        assertFalse(LiveEnd.complete(0, false, true, true))
        assertFalse(LiveEnd.complete(100, true, true, true))
        assertFalse(LiveEnd.complete(100, false, false, false))
        assertFalse(LiveEnd.transcriptFinal(false)); assertTrue(LiveEnd.transcriptFinal(true))
    }

    // §52
    @Test fun cachedLineSilenceIsTrimmed() {
        fun tone(ms: Int, amp: Int): ByteArray { val n = 24 * ms; val b = ByteArray(n * 2); for (i in 0 until n) { val v = (amp * Math.sin(i * 0.2)).toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }; return b }
        val pcm = tone(800, 0) + tone(500, 8000) + tone(1200, 0)
        val t = PcmTrim.trim(pcm)
        val ms = t.size / 48
        assertTrue("trimmed to $ms ms", ms in 500..(500 + PcmTrim.LEAD_MS + PcmTrim.TAIL_MS + 20))
        val silent = tone(300, 0); assertArrayEquals(silent, PcmTrim.trim(silent))
        val tight = tone(400, 8000); assertEquals(tight.size, PcmTrim.trim(tight).size)
        // wake prewarm table
        assertTrue(WakeEarly.prewarm(true, 2, false, false))
        assertFalse(WakeEarly.prewarm(true, 1, false, false))
        assertFalse(WakeEarly.prewarm(true, 3, true, false))
        assertFalse(WakeEarly.prewarm(true, 3, false, true))
        assertFalse(WakeEarly.prewarm(false, 5, false, false))
    }

    // §54
    @Test fun orbFollowsTheOwnersSpeech() {
        val C = OrbPlace.P.CENTER; val D = OrbPlace.P.DOCK
        listOf(
            Triple(D, OrbPlace.E.WAKE, C), Triple(C, OrbPlace.E.VELORA_SPEAKS, C), Triple(C, OrbPlace.E.VELORA_LISTENS, C),
            Triple(C, OrbPlace.E.SPEECH_ONSET, C), Triple(C, OrbPlace.E.SPEECH_END, D), Triple(D, OrbPlace.E.VELORA_SPEAKS, D),
            Triple(D, OrbPlace.E.VELORA_LISTENS, D), Triple(D, OrbPlace.E.SPEECH_ONSET, C), Triple(C, OrbPlace.E.TAP_DOCK, D),
            Triple(D, OrbPlace.E.TAP_EMBLEM, C), Triple(C, OrbPlace.E.IDLE, D),
        ).forEach { (cur, e, want) -> assertEquals("$cur $e", want, OrbPlace.next(cur, e)) }
        val on = "دارم گوش می‌دم…"
        assertEquals(OrbPlace.E.SPEECH_ONSET, OrbPlace.event("listening", "listening", on, on))
        assertEquals(OrbPlace.E.SPEECH_END, OrbPlace.event("listening", "thinking", "دارم می‌فهمم چی گفتی…", on))
        assertEquals(OrbPlace.E.VELORA_SPEAKS, OrbPlace.event("thinking", "speaking", "", on))
        assertEquals(OrbPlace.E.VELORA_LISTENS, OrbPlace.event("speaking", "listening", "", on))
        assertEquals(OrbPlace.E.IDLE, OrbPlace.event("speaking", "idle", "", on))
        // a whole turn: wake → greeting → listen → onset → end → reply → follow-up listen → onset
        var p = D
        listOf("WAKE" to C, "speaking" to C, "listening" to C, "onset" to C, "thinking" to D, "speaking" to D, "listening" to D, "onset" to C).forEach { (s, want) ->
            p = when (s) { "WAKE" -> OrbPlace.next(p, OrbPlace.E.WAKE); "onset" -> OrbPlace.next(p, OrbPlace.E.SPEECH_ONSET)
                "thinking" -> OrbPlace.next(p, OrbPlace.E.SPEECH_END); "speaking" -> OrbPlace.next(p, OrbPlace.E.VELORA_SPEAKS); else -> OrbPlace.next(p, OrbPlace.E.VELORA_LISTENS) }
            assertEquals(s, want, p)
        }
    }

    // §55
    @Test fun eachStateShowsExactlyOneStatus() {
        val svcTexts = listOf("دارم گوش می‌دم…", "گوش می‌دم…", "دارم می‌فهمم چی گفتی…", "", "برای چه ساعتی زنگ بذارم؟")
        for (state in listOf("listening", "thinking", "speaking", "error", "idle")) for (out in listOf(true, false)) for (svc in svcTexts) for (heard in listOf("", "به سمانه پیام بده")) {
            val v = StatusText.view(state, out, heard, svc)
            val vis = StatusText.visibleStatuses(v)
            assertTrue("$state out=$out svc=«$svc» → $vis", vis.size <= 1)
            if (state != "thinking") assertEquals("$state out=$out", 1, vis.size)
            assertFalse(v.orbSecond.endsWith("…"))
        }
        assertEquals("برای چه ساعتی زنگ بذارم؟", StatusText.view("listening", true, "", "برای چه ساعتی زنگ بذارم؟").orbSecond)
        assertEquals("", StatusText.label("thinking"))
    }

    // §56
    @Test fun newChatKeepsMemoryAndArchives() {
        val now = 1_000_000L
        val cur = listOf(ChatArchive.Msg("user", "رستوران مورد علاقه‌ام شاندیزه", now - 10), ChatArchive.Msg("assistant", "باشه", now - 5))
        val a = ChatArchive.archive(emptyList(), cur, now)
        assertEquals(1, a.size)
        assertEquals(a, ChatArchive.archive(a, emptyList(), now))
        var many = emptyList<ChatArchive.Thread>(); repeat(ChatArchive.MAX_THREADS + 10) { many = ChatArchive.archive(many, cur, now + it) }
        assertEquals(ChatArchive.MAX_THREADS, many.size)
        val hits = ChatArchive.search("یادته رستوران مورد علاقه‌ام چی بود؟", a)
        assertEquals("رستوران مورد علاقه‌ام شاندیزه", hits.first().text)
        assertTrue(ChatArchive.note(hits).length <= ChatArchive.NOTE_CHARS + 60)
        assertTrue(ChatArchive.search("هوا", a).isEmpty())
        mapOf(ChatArchive.Part.VISIBLE_THREAD to true, ChatArchive.Part.RECENT_CONTEXT to true, ChatArchive.Part.COREF_CONTEXT to true,
            ChatArchive.Part.HISTORY to false, ChatArchive.Part.SUMMARY to false, ChatArchive.Part.STYLE to false, ChatArchive.Part.FACTS to false,
            ChatArchive.Part.ARCHIVE to false, ChatArchive.Part.VOICE_EVIDENCE to false).forEach { (p, w) -> assertEquals(p.name, w, ChatArchive.clearedOnNewChat(p)) }
    }

    // §58, §60, §61
    @Test fun turnLogBankLabelsShortVerify() {
        assertNull(TurnLog.line(false, "user", "سلام"))
        assertEquals("turn user: «سلام»", TurnLog.line(true, "user", "سلام"))
        assertTrue(TurnLog.line(true, "user", "ا".repeat(100))!!.contains("…"))
        listOf("نام صاحب کارت: علی رضایی" to "علی رضایی", "متعلق به مریم احمدی" to "مریم احمدی", "نام دارنده کارت" to "", "به نام سارا محمدی" to "سارا محمدی",
            "انتقال به رضا کریمی" to "رضا کریمی", "مبلغ" to null, "دارنده کارت مقصد:" to "").forEach { (l, w) -> assertEquals(l, w, BankLabels.after(l)) }
        listOf(Triple("آهنگ بعدی رو بذار", "آهنگ بعدی را بزار", true), Triple("به سمانه زنگ بزن", "به سمانه زنگ بزن.", true),
            Triple("تایمر ده دقیقه بذار", "تایمر ده دقیقه بزار", true), Triple("آهنگ شاد بذار", "به علی زنگ بزن", false),
            Triple("اسکرین شات بگیر", "اسکرین‌شات بگیر", true), Triple("صدا رو کم کن", "صدا رو زیاد کن", false))
            .forEach { (a, b, w) -> assertEquals("$a | $b", w, ShortVerify.agree(a, b)) }
        data class R(val a: Boolean, val c: Boolean, val u: Boolean, val w: Int, val want: ShortVerify.Mode)
        listOf(R(false, false, false, 3, ShortVerify.Mode.RUN), R(true, true, false, 3, ShortVerify.Mode.BLOCKING), R(true, false, false, 3, ShortVerify.Mode.PARALLEL),
            R(true, false, true, 12, ShortVerify.Mode.PARALLEL), R(true, false, false, 12, ShortVerify.Mode.RUN)).forEach { r -> assertEquals(r.toString(), r.want, ShortVerify.mode(r.a, r.c, r.u, r.w)) }
    }
}
