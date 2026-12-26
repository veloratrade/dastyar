package ir.dastyar.agent

import ir.dastyar.agent.GoalGate.Goal.ARTIFACT
import ir.dastyar.agent.GoalGate.Goal.DOWNLOAD
import ir.dastyar.agent.GoalGate.Goal.OPEN_ONLY
import ir.dastyar.agent.GoalGate.Goal.PLAY
import ir.dastyar.agent.GoalGate.Goal.SAVE
import ir.dastyar.agent.GoalGate.Goal.SEND
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** 2.32.29 §118: GoalGate — goals from the request (negation, combined goals) and goal evidence at finish. */
class Policy23229Test {
    private val tz: TimeZone = TimeZone.getTimeZone("Asia/Tehran")
    private val V = FinishGate.VERIFIED

    @Test fun goalTable() {
        data class R(val text: String, val wanted: Set<GoalGate.Goal>, val negated: Set<GoalGate.Goal> = emptySet())
        listOf(
            // master prompt examples
            R("آهنگ شادمهر رو دانلود کن.", setOf(DOWNLOAD)),
            R("آهنگ شادمهر رو دانلود کن و پخشش کن.", setOf(DOWNLOAD, PLAY)),
            R("این آهنگ رو دانلود کن و پخشش کن", setOf(DOWNLOAD, PLAY)),
            R("دانلودش نکن، فقط صفحه رو باز کن.", setOf(OPEN_ONLY), setOf(DOWNLOAD)),
            R("دانلودش کن ولی فعلاً پخشش نکن.", setOf(DOWNLOAD), setOf(PLAY)),
            R("دانلودش کن و پخشش نکن", setOf(DOWNLOAD), setOf(PLAY)),
            R("فقط پیام رو آماده کن، ارسال نکن.", emptySet(), setOf(SEND)),
            R("این فایل رو پیدا کن و برای من بازش کن.", emptySet()),
            R("این عکس رو ذخیره کن و بعد بفرست.", setOf(SAVE, SEND, ARTIFACT)),   // 2.32.48 §147 e: saving an image needs a new image file
            R("عکس آخر رو باز کن و برای دوستم بفرست.", setOf(SEND)),
            // phone 2026-12-23 10:55 (§115/§116)
            R("آهنگ دانلود کن", setOf(DOWNLOAD)),
            R("دانلود آهنگ خداحافظ از عرفان طهماسبی", setOf(DOWNLOAD)),
            R("می‌شه این ویدیو رو برام دانلودش کنی؟", setOf(DOWNLOAD)),
            R("آهنگ رو پخش کن", setOf(PLAY)),
            R("یه آهنگ از شادمهر بذار", setOf(PLAY)),
            R("download this song and play it", setOf(DOWNLOAD, PLAY)),
            R("به علی پیام بده که دیر میام", setOf(SEND)),
            R("نفرستش", emptySet(), setOf(SEND)),
            // rejection cases: goal words that are not orders
            R("آهنگ دانلودی رو پخش کن", setOf(PLAY)),
            R("فایلی که دیروز دانلود کردم رو باز کن", emptySet()),
            R("آهنگ دانلود شده رو پخش کن", setOf(PLAY)),
            R("لینک دانلودش رو برام بفرست", setOf(SEND)),
            R("پوشه دانلود رو باز کن", emptySet()),
            R("فقط صفحه دانلودش رو باز کن", setOf(OPEN_ONLY)),
            R("سایت دیجی‌کالا رو باز کن", emptySet()),
            R("این عکسو به اشتراک بذار", setOf(SEND)),
            R("فایل ذخیره شده رو نشونم بده", emptySet()),
            R("ساعت نه زنگ بزن به نرگس", emptySet()),
            R("فردا یادم بنداز آهنگ رو دانلود کنم", emptySet()),
            R("لازم نیست دانلودش کنی", emptySet(), setOf(DOWNLOAD)),
            R("چطوری آهنگ دانلود کنم؟", emptySet()),
            R("چرا دانلود نمیشه؟", emptySet()),
            R("", emptySet()),
        ).forEach { r ->
            val g = GoalGate.of(r.text)
            assertEquals("wanted «${r.text}»", r.wanted, g.wanted)
            assertEquals("negated «${r.text}»", r.negated, g.negated)
        }
    }

    @Test fun requiredGoals() {
        assertEquals(setOf(DOWNLOAD, PLAY), GoalGate.of("دانلود کن و پخشش کن").required)
        assertEquals(emptySet<GoalGate.Goal>(), GoalGate.of("دانلودش نکن، فقط صفحه رو باز کن").required)
        assertEquals(setOf(DOWNLOAD), GoalGate.of("دانلودش کن ولی فعلاً پخشش نکن").required)
        // an explicit «only open» next to an action goal does not hide the action goal
        assertTrue(DOWNLOAD in GoalGate.of("فقط بازش کن و دانلودش کن").required)
    }

    private val start = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).apply { timeZone = tz }.parse("2026-12-23 14:00:30")!!.time
    private val freshFind = "2 فایل پیدا شد (تازه‌ترین اول):\nf1: «Erfan - Khodahafez.mp3» — 2026-12-23 14:03، 8.1MB، پوشه: Download\nf2: «old.mp3» — 2026-11-02 09:10، 3.0MB، پوشه: Download"
    private val oldFind = "1 فایل پیدا شد (تازه‌ترین اول):\nf1: «old.mp3» — 2026-11-02 09:10، 3.0MB، پوشه: Download"
    private val recentListFresh = "فایلی با اسم «خداحافظ» پیدا نشد. تازه‌ترین فایل‌های:\nf4: «Erfan Tahmasbi - Khodahafez 320.mp3» — 2026-12-23 14:00، 8.1MB، پوشه: Download"
    private fun ev(vararg t: Pair<String, String>, playing: Boolean? = null) = GoalGate.Evidence(t.toList(), start, playing)

    @Test fun freshFile() {
        assertTrue(GoalGate.freshFile(freshFind, start, tz))
        assertFalse(GoalGate.freshFile(oldFind, start, tz))
        // Persian query vs Latin file name: the «recent files» list still shows the new download
        assertTrue(GoalGate.freshFile(recentListFresh, start, tz))
        assertFalse(GoalGate.freshFile("NOT_FOUND: هیچ فایلی در حافظه‌ی گوشی پیدا نشد.", start, tz))
    }

    @Test fun finishDecisionTable() {
        val dl = GoalGate.of("آهنگ خداحافظ رو دانلود کن")
        val dlPlay = GoalGate.of("آهنگ خداحافظ رو دانلود کن و پخشش کن")
        val dlNoPlay = GoalGate.of("دانلودش کن ولی فعلاً پخشش نکن")
        val openOnly = GoalGate.of("دانلودش نکن، فقط صفحه رو باز کن")
        val send = GoalGate.of("عکس آخر رو برای دوستم بفرست")
        val draft = GoalGate.of("فقط پیام رو آماده کن، ارسال نکن")
        val opened = "open_url" to "$V صفحه باز شد."
        val app = "open_app" to "$V «تلگرام» باز شد."
        data class R(val name: String, val goals: GoalGate.Goals, val ev: GoalGate.Evidence, val before: Int, val verdict: FinishGate.Verdict, val unmet: List<GoalGate.Goal> = emptyList())
        listOf(
            // phone 10:55: open_url + finish «صفحه باز شد» for a download — held, then honest
            R("download after only open_url → retry", dl, ev(opened), 0, FinishGate.Verdict.RETRY, listOf(DOWNLOAD)),
            R("download after only open_url, second time → downgrade", dl, ev(opened), 1, FinishGate.Verdict.DOWNGRADE, listOf(DOWNLOAD)),
            R("download after open_app only → retry", dl, ev(app), 0, FinishGate.Verdict.RETRY, listOf(DOWNLOAD)),
            R("download with an old file only → retry", dl, ev(opened, "find_file" to oldFind), 0, FinishGate.Verdict.RETRY, listOf(DOWNLOAD)),
            R("download with a fresh file → accept", dl, ev(opened, "tap" to "تپ انجام شد.", "find_file" to freshFind), 0, FinishGate.Verdict.ACCEPT),
            R("download+play, file but no playback → retry PLAY", dlPlay, ev(opened, "find_file" to freshFind), 0, FinishGate.Verdict.RETRY, listOf(PLAY)),
            R("download+play, file + verified play → accept", dlPlay, ev(opened, "find_file" to freshFind, "play_media" to "$V «Khodahafez» پخش شد (پخش با AudioManager تأیید شد)"), 0, FinishGate.Verdict.ACCEPT),
            R("download+play, play_media not verified → retry", dlPlay, ev("find_file" to freshFind, "play_media" to "NOT_PLAYING: پخش نشد"), 0, FinishGate.Verdict.RETRY, listOf(PLAY)),
            R("download+play, AudioManager playing now → accept", dlPlay, ev("find_file" to freshFind, "tap" to "تپ انجام شد.", playing = true), 0, FinishGate.Verdict.ACCEPT),
            R("download but not play: file is enough", dlNoPlay, ev(opened, "find_file" to freshFind), 0, FinishGate.Verdict.ACCEPT),
            R("only open, download refused: open is enough", openOnly, ev(opened), 0, FinishGate.Verdict.ACCEPT),
            R("send after only open_app → retry", send, ev(app), 0, FinishGate.Verdict.RETRY, listOf(SEND)),
            R("send after share_file → accept (screen evidence is FinishGate's)", send, ev("find_file" to oldFind, "share_file" to "اشتراک انجام شد؛ حالا ارسال را بزن."), 0, FinishGate.Verdict.ACCEPT),
            R("send refused, draft only → accept", draft, ev(app, "type_text" to "نوشته شد."), 0, FinishGate.Verdict.ACCEPT),
            R("volume change is not playback", GoalGate.of("آهنگ رو پخش کن"), ev("media_control" to "$V صدا تنظیم شد."), 0, FinishGate.Verdict.RETRY, listOf(PLAY)),
            R("media_control status playing → accept", GoalGate.of("آهنگ رو پخش کن"), ev("media_control" to "$V موزیک الان واقعاً در حال پخش است."), 0, FinishGate.Verdict.ACCEPT),
            R("scheduled future task satisfies its own goal words", GoalGate.of("فردا ساعت ۸ این فایل رو برای علی بفرست"), ev("schedule_task" to "$V زمان‌بندی شد."), 0, FinishGate.Verdict.ACCEPT),
            R("no goals → accept", GoalGate.of("سایت دیجی‌کالا رو باز کن"), ev(opened), 0, FinishGate.Verdict.ACCEPT),
        ).forEach { r ->
            val d = GoalGate.decide(r.goals, r.ev, claimedSuccess = true, rejectedBefore = r.before, tz = tz)
            assertEquals(r.name, r.verdict, d.verdict)
            assertEquals(r.name, r.unmet, d.unmet)
        }
        // success=false is always honest: never held
        assertEquals(FinishGate.Verdict.ACCEPT, GoalGate.decide(dl, ev(opened), claimedSuccess = false, rejectedBefore = 0, tz = tz).verdict)
    }

    @Test fun honestTextNeverClaimsSuccess() {
        val dl = GoalGate.of("آهنگ رو دانلود کن")
        val dlPlay = GoalGate.of("دانلود کن و پخشش کن")
        val opened = "open_url" to "$V صفحه باز شد."
        assertEquals("صفحه رو باز کردم ولی دانلود انجام نشد؛ فایل تازه‌ای توی گوشی ندیدم.",
            GoalGate.honest(listOf(DOWNLOAD), dl, GoalGate.Evidence(listOf(opened), start), tz))
        assertEquals("فایل دانلود شد ولی پخش انجام نشد.",
            GoalGate.honest(listOf(PLAY), dlPlay, GoalGate.Evidence(listOf(opened, "find_file" to freshFind), start), tz))
        assertEquals("دانلود و پخش انجام نشد؛ فایل تازه‌ای توی گوشی ندیدم.",
            GoalGate.honest(listOf(DOWNLOAD, PLAY), dlPlay, GoalGate.Evidence(emptyList(), start), tz))
        for (t in listOf(GoalGate.honest(listOf(DOWNLOAD), dl, GoalGate.Evidence(listOf(opened), start), tz))) {
            assertFalse(t, t.contains("دانلود شد"))
            assertFalse(t, t.contains("ولورا"))     // no hardcoded assistant name
        }
    }

    @Test fun feedbackAndNote() {
        val g = GoalGate.of("دانلودش کن ولی فعلاً پخشش نکن")
        val fb = GoalGate.feedback(g, listOf(DOWNLOAD))
        assertTrue(fb, fb.startsWith("finish پذیرفته نشد"))      // ToolOutcome reads it as a failed result (never «done»)
        assertTrue(fb, fb.contains("find_file"))
        assertTrue(fb, fb.contains("پخش"))                         // the refused goal is named
        assertFalse(ToolOutcome.success(fb))
        assertTrue(GoalGate.note(g).contains("§118"))
        assertEquals("", GoalGate.note(GoalGate.of("سایت دیجی‌کالا رو باز کن")))
    }

    @Test fun questionText() {
        assertTrue(GoalGate.isQuestion("کدوم آهنگ رو دانلود کنم؟"))
        assertTrue(GoalGate.isQuestion("which one?"))
        assertFalse(GoalGate.isQuestion("دانلود شد."))
    }

    /** 2.32.30: the download recipe orders play_media only when playback was asked for (same reading as GoalGate PLAY) */
    @Test fun downloadRulePlaysOnlyWhenAsked() {
        val r = Tools.DOWNLOAD_RULE
        assertFalse(r, r.contains("برای آهنگ، همان فایل را play_media کن"))
        assertTrue(r, r.contains("فقط اگر کاربر پخش هم خواسته"))
        assertTrue(r, r.contains("اگر فقط دانلود خواسته (یا گفته پخش نکن) پخش نکن"))
        assertTrue(r, r.contains("find_file (days=1)"))
        // the two example requests in the rule read as the rule says
        assertEquals(setOf(DOWNLOAD, PLAY), GoalGate.of("دانلود کن و پخشش کن").required)
        assertEquals(setOf(DOWNLOAD), GoalGate.of("دانلودش کن ولی پخشش نکن").required)
    }

    /** 2.32.33 §120: one step budget — the user's setting up to 25 for enforced action goals, the old 15 otherwise */
    @Test fun stepBudget() {
        data class R(val setting: Int, val text: String, val want: Int)
        listOf(
            R(25, "آهنگ خداحافظ رو دانلود کن و پخشش کن", 25),
            R(25, "عکس آخر رو برای دوستم بفرست", 25),
            R(25, "سایت دیجی‌کالا رو باز کن", 15),
            R(25, "هوای تهران چطوره؟", 15),
            R(10, "آهنگ رو دانلود کن", 10),        // a lower setting always wins
            R(40, "آهنگ رو دانلود کن", 25),        // never above the slider's top
            R(0, "آهنگ رو دانلود کن", 1),
            R(25, "دانلودش نکن، فقط صفحه رو باز کن", 15),
        ).forEach { assertEquals(it.text, it.want, StepBudget.of(it.setting, GoalGate.of(it.text))) }
        assertEquals(15, StepBudget.BASE_CAP)
    }

    @Test fun quickReplyHeld() {
        val dl = GoalGate.of("آهنگ رو دانلود کن")
        assertTrue(GoalGate.holdsQuickReply(dl, GoalGate.Evidence(listOf("open_url" to "$V صفحه باز شد."), start)))
        assertFalse(GoalGate.holdsQuickReply(GoalGate.of("آهنگ رو پخش کن"), GoalGate.Evidence(listOf("play_media" to "$V پخش شد (پخش با AudioManager تأیید شد)"), start)))
    }
}
