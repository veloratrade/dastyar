package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BargeInTest {
    private fun run(d: BargeInDetector, rms: Double, frames: Int): Boolean { var hit = false; repeat(frames) { if (d.feed(rms)) hit = true }; return hit }

    @Test fun echoOfAssistantAloneNeverTriggers() {
        val d = BargeInDetector()
        // پژواک ثابت و نوسانی صدای دستیار تا ۵ ثانیه
        var hit = false
        for (i in 0 until 250) if (d.feed(600.0 + 300.0 * kotlin.math.sin(i / 3.0))) hit = true
        assertFalse(hit)
    }

    @Test fun realSpeechAboveEchoTriggersAfterAbout350ms() {
        val d = BargeInDetector()
        assertFalse(run(d, 500.0, 40))       // کالیبراسیون + پژواک
        assertFalse(run(d, 4000.0, 17))      // ۳۴۰ میلی‌ثانیه هنوز نه
        assertTrue(d.feed(4000.0))           // ۳۶۰ میلی‌ثانیه: بله
    }

    @Test fun shortKnockOrCoughIsIgnored() {
        val d = BargeInDetector()
        run(d, 500.0, 40)
        assertFalse(run(d, 8000.0, 8))       // ۱۶۰ میلی‌ثانیه
        assertFalse(run(d, 500.0, 5))
        assertFalse(run(d, 8000.0, 8))
        assertEquals(160, d.runMs)
    }

    @Test fun oneDipInsideSpeechIsForgiven() {
        val d = BargeInDetector()
        run(d, 500.0, 40)
        run(d, 4000.0, 10); d.feed(600.0); assertTrue(run(d, 4000.0, 8))
    }

    @Test fun nothingDuringCalibration() {
        val d = BargeInDetector()
        assertFalse(run(d, 9000.0, 15))
    }

    @Test fun outputLevelScale() {
        assertEquals(0f, OutputLevel.level(10.0), 0.0001f)
        assertTrue(OutputLevel.level(3000.0) in 0.3f..0.9f)
        assertEquals(1f, OutputLevel.level(32767.0), 0.01f)
    }
}
