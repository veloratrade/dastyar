package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VadGateTest {
    /** شبیه‌سازی گیرنده: مثل AudioCapture، ۱۲۰ میلی‌ثانیه قاب بلند پشت‌سرهم یعنی شروع صحبت */
    private fun detects(gate: VadGate, frames: List<Double>): Boolean {
        var run = 0
        for (f in frames) {
            if (gate.feed(f, speaking = false)) { run += 20; if (run >= 120) return true } else run = 0
        }
        return false
    }

    /** صحبت با افت‌وخیز هجاها: قاب‌های بلند و گاهی مکث کوتاه */
    private fun speech(ms: Int, level: Double = 2500.0): List<Double> =
        (0 until ms / 20).map { i -> if (i % 10 == 9) 150.0 else level + (i % 3) * 300 }

    @Test fun quietRoomThenSpeech() {
        val g = VadGate()
        assertTrue(detects(g, List(25) { 120.0 } + speech(1500)))
    }

    @Test fun speakingRightAwayIsStillHeard_noPrior() {
        // باگ اصلی: کاربر بلافاصله بعد از جواب دستیار حرف می‌زند؛ قبلاً صدای خودش «نویز» حساب می‌شد
        val g = VadGate()
        assertTrue(detects(g, List(3) { 120.0 } + speech(2500)))
    }

    @Test fun speakingFromFirstFrameWithPrior() {
        val g = VadGate(prior = 130.0)
        assertTrue(detects(g, speech(1500)))
    }

    @Test fun ttsTailDuringCalibrationIsForgotten() {
        // ته‌صدای بلندگو/بلوتوث در ۳۰۰ میلی‌ثانیه‌ی اول، بعد سکوت کوتاه، بعد دستور
        val tail = List(12) { 1800.0 - it * 100 }
        val g = VadGate()
        assertTrue(detects(g, tail + List(20) { 110.0 } + speech(1500)))
    }

    @Test fun oldMeanCalibrationWouldMissIt() {
        // مستند کردن رفتار قبلی: میانگین قاب‌های اول = صدای کاربر → آستانه ۲٫۶ برابر صدا
        val frames = List(3) { 120.0 } + speech(2500)
        var noise = 0.0; var n = 0; var run = 0; var heard = false
        for (rms in frames) {
            if (n < 15) { noise = (noise * n + rms) / (n + 1); n++ }
            val loud = rms > maxOf(noise * 2.6, 320.0)
            if (loud) { run += 20; if (run >= 120) { heard = true; break } } else { run = 0; noise = noise * 0.98 + rms * 0.02 }
        }
        assertFalse(heard)
    }

    @Test fun steadyNoiseIsNotSpeech() {
        val g = VadGate()
        assertFalse(detects(g, List(400) { 200.0 + (it % 5) * 20 }))
    }

    @Test fun louderRoomThanPriorAdaptsWithoutFalseTrigger() {
        // نوبت قبل اتاق ساکت بود، حالا نویز (مثلاً کولر) بلندتر است ولی هنوز زیر آستانه
        val g = VadGate(prior = 100.0)
        assertFalse(detects(g, List(300) { 400.0 }))
    }

    @Test fun silencedMicIsCounted() {
        val g = VadGate()
        repeat(100) { g.feed(0.0, false) }
        assertEquals(2000, g.zeroMs)
        assertFalse(g.gotSignal)
        g.feed(150.0, false)
        assertEquals(0, g.zeroMs)
    }
}
