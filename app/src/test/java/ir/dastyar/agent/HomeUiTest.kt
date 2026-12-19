package ir.dastyar.agent

import org.junit.Assert.*
import org.junit.Test

/** 2.21: چیپ‌های هوشمند خانه، کارت‌های اقدام قدم‌به‌قدم، «… پیش» و برچسب‌های کارت تأیید. */
class HomeUiTest {

    @Test fun timeOfDayChip() {
        assertEquals(TaskKind.ALARM, Suggestions.timeChip(7).kind)
        assertEquals(TaskKind.MUSIC, Suggestions.timeChip(21).kind)
        assertEquals(TaskKind.MUSIC, Suggestions.timeChip(2).kind)
        assertEquals(TaskKind.MESSAGE, Suggestions.timeChip(14).kind)
        assertEquals(TaskKind.MUSIC, Suggestions.timeChip(-1).kind)
    }

    @Test fun pickFillsFourWithTimeChipFirst() {
        val morning = Suggestions.pick(8, emptyList())
        assertEquals(4, morning.size)
        assertEquals(TaskKind.ALARM, morning[0].kind)
        val night = Suggestions.pick(22, emptyList())
        assertEquals(TaskKind.MUSIC, night[0].kind)
        assertEquals(night.size, night.map { it.request }.distinct().size)
    }

    @Test fun recentActionsAreUsedNewestFirstWithoutChatter() {
        val reqs = listOf("سلام", "وای‌فای رو خاموش کن", "به مامان زنگ بزن", "ساعت چنده؟", "مرسی")
        val recent = Suggestions.recentActions(reqs)
        assertEquals(listOf(TaskKind.CALL, TaskKind.WIFI), recent.map { it.kind })
        assertEquals("به مامان زنگ بزن", recent[0].request)
        val chips = Suggestions.pick(22, reqs)
        assertEquals(4, chips.size)
        assertEquals(TaskKind.MUSIC, chips[0].kind)
        assertTrue(chips.any { it.request == "به مامان زنگ بزن" })
        // «وای‌فای رو خاموش کن» هم اخیر است و هم پیش‌فرض: فقط یک بار
        assertEquals(1, chips.count { it.kind == TaskKind.WIFI })
    }

    @Test fun kindAndShorten() {
        assertEquals(TaskKind.ALARM, Suggestions.kindOf("فردا ساعت هفت صبح زنگ بذار"))
        assertEquals(TaskKind.CALL, Suggestions.kindOf("به علی زنگ بزن"))
        assertEquals(TaskKind.MUSIC, Suggestions.kindOf("یه آهنگ از شادمهر پخش کن"))
        assertEquals(TaskKind.MESSAGE, Suggestions.kindOf("آخرین پیام تلگرامم رو بخون"))
        assertEquals(TaskKind.WIFI, Suggestions.kindOf("وای‌فای رو خاموش کن"))
        val s = Suggestions.shorten("یه آهنگ خیلی آروم و قدیمی از شادمهر عقیلی پخش کن", 20)
        assertTrue(s.endsWith("…")); assertTrue(s.length <= 20)
        assertEquals("زنگ بذار", Suggestions.shorten("زنگ بذار."))
    }

    @Test fun timeAgoPersian() {
        assertEquals("همین الان", TimeAgo.fa(10_000))
        assertEquals("۲ دقیقه پیش", TimeAgo.fa(120_000))
        assertEquals("۳ ساعت پیش", TimeAgo.fa(3 * 3_600_000L))
        assertEquals("۱ روز پیش", TimeAgo.fa(90_000_000L))
    }

    @Test fun boardStepsDoneRunningFailed() {
        val b = TaskBoard()
        b.start("فردا ساعت هفت زنگ بذار", 0)
        assertTrue(b.active!!.thinking)
        assertEquals("تنظیم زنگ", b.active!!.title)
        b.step("در حال فکر کردن… ۲ ثانیه")
        assertTrue(b.active!!.steps.isEmpty())
        b.step("باز کردن برنامه‌ی ساعت")
        assertEquals(TaskBoard.StepState.RUNNING, b.active!!.steps.last().state)
        assertFalse(b.active!!.thinking)
        b.action("open_app", "باز کردن برنامه‌ی ساعت", "[تأییدشده] باز شد", "ساعت")
        assertEquals(TaskBoard.StepState.DONE, b.active!!.steps.last().state)
        assertEquals("ساعت", b.active!!.app)
        b.step("زدن دکمه‌ی ذخیره")
        b.action("tap", "زدن دکمه‌ی ذخیره", "خطا: تپ انجام نشد.")
        assertEquals(TaskBoard.StepState.FAILED, b.active!!.steps.last().state)
        val p = b.progress(b.active!!)
        assertTrue(p > 0f && p < 1f)
        b.finish(success = true, now = 5_000)
        assertNull(b.active)
        assertEquals(1, b.finished.size)
        assertTrue(b.finished[0].done && b.finished[0].success)
        assertEquals(1f, b.progress(b.finished[0]), 0.001f)
    }

    @Test fun boardKindFromFirstToolAndConfirmStep() {
        val b = TaskBoard()
        b.start("به علی بگو ساعت هشت میام", 0)
        b.action("send_message", "آماده‌سازی پیام", "پیام آماده شد")
        assertEquals(TaskKind.MESSAGE, b.active!!.kind)
        assertEquals("فرستادن پیام", b.active!!.title)
        b.waitingConfirm(true)
        assertEquals(TaskBoard.WAITING_CONFIRM, b.active!!.steps.last().label)
        assertEquals(TaskBoard.StepState.PENDING, b.active!!.steps.last().state)
        b.waitingConfirm(false)
        assertTrue(b.active!!.steps.none { it.label == TaskBoard.WAITING_CONFIRM })
        b.action("say", "", "گفته شد.")
        assertEquals(1, b.active!!.steps.size)
    }

    @Test fun boardKeepsOnlyRecentFinishedAndStartFinishesPrevious() {
        val b = TaskBoard(keepDone = 2)
        b.start("یک", 0); b.start("دو", 1); b.start("سه", 2); b.finish(true, 3)
        assertEquals(2, b.finished.size)
        assertEquals("سه", b.finished[0].request)
        assertFalse(b.finished[1].success)   // «دو» با شروع «سه» نیمه‌کاره بسته شد
    }

    @Test fun confirmButtonLabels() {
        assertEquals("بفرست", ConfirmLabels.primary(SafetyGuard.Risk.SEND_MESSAGE))
        assertEquals("ویرایش", ConfirmLabels.secondary(SafetyGuard.Risk.SEND_MESSAGE))
        assertEquals("زنگ بزن", ConfirmLabels.primary(SafetyGuard.Risk.CALL))
        assertEquals("نه", ConfirmLabels.secondary(SafetyGuard.Risk.CALL))
        assertEquals("پرداخت کن", ConfirmLabels.primary(SafetyGuard.Risk.PAYMENT))
        assertEquals("پاک کن", ConfirmLabels.primary(SafetyGuard.Risk.DELETE))
        assertEquals("نصب کن", ConfirmLabels.primary(SafetyGuard.Risk.INSTALL))
    }
}
