package ir.dastyar.agent

import org.junit.Assert.*
import org.junit.Test

/** گام‌های راه‌اندازی، فهرست بررسی تنظیمات، کارت‌های نتیجه و وضعیت گوی خانه. */
class UiStateTest {
    private val all = SetupStep.values().toSet()

    @Test fun checklistLabel() {
        assertEquals("۰ از ۴ گام", SetupChecklist.label(emptySet()))
        assertEquals("۳ از ۴ گام", SetupChecklist.label(setOf(SetupStep.ACCESSIBILITY, SetupStep.MICROPHONE, SetupStep.GEMINI_KEY)))
        assertEquals("۴ از ۴ گام ✓", SetupChecklist.label(all))
        assertEquals(0.75f, SetupChecklist.fraction(setOf(SetupStep.ACCESSIBILITY, SetupStep.MICROPHONE, SetupStep.GEMINI_KEY)), 0.001f)
    }

    @Test fun onboardingOrderAndAdvance() {
        assertEquals(listOf(SetupStep.ACCESSIBILITY, SetupStep.OVERLAY, SetupStep.MICROPHONE, SetupStep.GEMINI_KEY), SetupChecklist.steps)
        val f = OnboardingFlow()
        assertEquals(SetupStep.ACCESSIBILITY, f.current)
        assertEquals(OnboardingFlow.actionLabel(SetupStep.ACCESSIBILITY), f.primaryLabel(emptySet()))
        // دسترس‌پذیری انجام شد؛ میکروفون از قبل داده شده بود → ادامه از نمایش روی برنامه‌ها، و بعد میکروفون خودکار رد می‌شود
        val d = setOf(SetupStep.ACCESSIBILITY, SetupStep.MICROPHONE)
        assertEquals("ادامه", f.primaryLabel(d))
        f.advance(d)
        assertEquals(SetupStep.OVERLAY, f.current)
        f.advance(d)
        assertEquals(SetupStep.GEMINI_KEY, f.current)
        f.advance(d + SetupStep.GEMINI_KEY)
        assertTrue(f.finished)
        assertEquals("شروع گفت‌وگو", f.primaryLabel(all))
    }

    @Test fun skipBackAndResume() {
        val f = OnboardingFlow()
        f.skip(); f.skip()
        assertEquals(SetupStep.MICROPHONE, f.current)
        assertTrue(f.back()); assertEquals(SetupStep.OVERLAY, f.current)
        f.resume(setOf(SetupStep.ACCESSIBILITY, SetupStep.OVERLAY))
        assertEquals(SetupStep.MICROPHONE, f.current)
        f.resume(all); assertTrue(f.finished)
        assertEquals(OnboardingFlow.Mark.DONE, f.mark(SetupStep.OVERLAY, all))
        val g = OnboardingFlow()
        assertEquals(OnboardingFlow.Mark.CURRENT, g.mark(SetupStep.ACCESSIBILITY, emptySet()))
        assertEquals(OnboardingFlow.Mark.PENDING, g.mark(SetupStep.GEMINI_KEY, emptySet()))
        assertFalse(g.back())
    }

    @Test fun toolCardsAttachToTheirReply() {
        val log = listOf(
            "1000|set_alarm|com.google.android.deskclock|NONE|verified",
            "1100|tap|com.whatever|NONE|ok",
            "1200|flashlight||NONE|error",
            "5000|play_media|com.sec.android.app.music|NONE|ok",
            "bad line"
        ).joinToString("\n")
        val entries = ToolCards.parse(log)
        assertEquals(4, entries.size)
        val msgs = listOf("user" to 900L, "assistant" to 1300L, "user" to 4900L, "assistant" to 5100L, "user" to 6000L, "assistant" to 6100L)
        val cards = ToolCards.assign(msgs, entries)
        assertEquals(listOf("زنگ ساعت / تایمر"), cards[1]!!.map { it.title })
        assertEquals("set_alarm · com.google.android.deskclock", cards[1]!!.first().detail)
        assertEquals(listOf("پخش آهنگ"), cards[3]!!.map { it.title })
        assertNull("no card without a successful action", cards[5])
    }

    @Test fun homeStatus() {
        assertEquals(HomeStatus.Orb.AMBIENT, HomeStatus.of("idle", false, null, true, "ولورا").orb)
        assertEquals("بگو: «ولورا»", HomeStatus.of("idle", false, null, true, "ولورا").hint)
        assertEquals("گوش می‌دم…", HomeStatus.of("idle", false, null, true, "ولورا").title)
        assertEquals(HomeStatus.Orb.IDLE, HomeStatus.of("idle", false, null, false, "ولورا").orb)
        assertTrue(HomeStatus.of("listening", false, null, false, "").eq)
        assertEquals(HomeStatus.Orb.WORKING, HomeStatus.of("idle", true, "باز کردن تلگرام", false, "").orb)
        assertEquals("باز کردن تلگرام", HomeStatus.of("idle", true, "باز کردن تلگرام", false, "").hint)
        assertEquals(HomeStatus.Orb.SPEAKING, HomeStatus.of("speaking", true, null, true, "").orb)
    }
}
