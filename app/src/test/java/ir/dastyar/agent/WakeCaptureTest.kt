package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeCaptureTest {
    /** قاب‌های ۱۰۰ میلی‌ثانیه‌ای؛ زمان پایان را (میلی‌ثانیه) برمی‌گرداند */
    private fun run(c: WakeCapture, frames: List<Double>): Int? {
        for (f in frames) if (c.feed(f, 100)) return c.capMs
        return null
    }
    private fun quiet(ms: Int) = List(ms / 100) { 100.0 }
    private fun talk(ms: Int) = List(ms / 100) { 2000.0 }

    /** باگ اصلی: «ولورا» … مکث ۲ ثانیه … «به مامان زنگ بزن» — قبلاً ضبط در ۱٫۲ ثانیه تمام می‌شد و دستور گم می‌شد */
    @Test fun nameOnlyThenPauseThenCommandIsCaptured() {
        val c = WakeCapture(thr = 400.0, commandInline = false)
        val end = run(c, quiet(2000) + talk(1500) + quiet(2000))
        assertTrue(c.commandStarted)
        assertEquals(2000 + 1500 + 1200, end)
    }

    @Test fun oldLogicWouldHaveStoppedBeforeCommand() {
        // مستند کردن رفتار 2.15: ۱٫۲ ثانیه سکوت بعد از اسم = پایان
        var silence = 0; var cap = 0; var endAt = -1
        for (f in quiet(2000) + talk(1500)) { cap += 100; if (f > 400) silence = 0 else silence += 100; if (silence >= 1200 && cap >= 1200) { endAt = cap; break } }
        assertEquals(1200, endAt)
    }

    @Test fun inlineCommandEndsQuicklyAsBefore() {
        val c = WakeCapture(thr = 400.0, commandInline = true)
        assertEquals(1200, run(c, quiet(3000)))
    }

    @Test fun nameOnlyNoCommandEndsAfterGrace() {
        val c = WakeCapture(thr = 400.0, commandInline = false, graceMs = 3500)
        assertEquals(3500, run(c, quiet(6000)))
        assertFalse(c.commandStarted)
    }

    @Test fun beepAtStartIsNotACommand() {
        val c = WakeCapture(thr = 400.0, commandInline = false)
        val end = run(c, talk(300) + quiet(5000))
        assertFalse(c.commandStarted)
        assertEquals(3500, end)
    }

    @Test fun capped() {
        val c = WakeCapture(thr = 400.0, commandInline = false)
        assertEquals(15000, run(c, talk(20000)))
    }

    @Test fun trailingWordsAfterWakeDetected() {
        assertTrue(WakeMatcher.hasWordsAfterWake(listOf("ولو را آهنگ بذار" to 1.0), "ولورا"))
        assertFalse(WakeMatcher.hasWordsAfterWake(listOf("ولو را" to 1.0), "ولورا"))
        assertFalse(WakeMatcher.hasWordsAfterWake(listOf("سلام ولورا" to 1.0), "ولورا"))
        assertTrue(WakeMatcher.hasWordsAfterWake(listOf("" to 2.0, "ولورا زنگ بزن" to 1.0), "ولورا"))
    }
}
