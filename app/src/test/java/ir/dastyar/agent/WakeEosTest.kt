package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۴ — پایان سریع‌تر دستور کوتاه بعد از بیدارباش، بدون بریدن دستور بلند؛ و بیدارباش روی پخش اپ دیگر */
class WakeEosTest {
    private fun run(c: WakeCapture, frames: List<Double>): Int? {
        for (f in frames) if (c.feed(f, 100)) return c.capMs
        return null
    }
    private fun quiet(ms: Int) = List(ms / 100) { 100.0 }
    private fun talk(ms: Int) = List(ms / 100) { 2000.0 }

    @Test fun shortCommandEndsFaster() {
        val c = WakeCapture.forWake(160.0, commandInline = false, music = false, learnedPause = 0)
        // بوق، ۵۰۰ms مکث، «بعدی» (۵۰۰ms)، سکوت
        val end = run(c, quiet(500) + talk(500) + quiet(3000))!!
        assertEquals(500 + 500 + 600, end)   // ۲.۳۲.۲: ۶۰۰ (قبلاً ۷۵۰ → ۸۰۰)
        val old = WakeCapture(400.0, commandInline = false)
        assertEquals(500 + 500 + 1200, run(old, quiet(500) + talk(500) + quiet(3000)))
    }

    @Test fun longCommandKeepsFullSilence() {
        val c = WakeCapture.forWake(160.0, commandInline = false, music = false, learnedPause = 0)
        // جمله‌ی بلند با مکث ۱ ثانیه‌ای وسطش بعد از ۲ ثانیه حرف: قطع نمی‌شود
        val end = run(c, quiet(300) + talk(2000) + quiet(1000) + talk(800) + quiet(3000))!!
        assertEquals(300 + 2000 + 1000 + 800 + 1200, end)
    }

    @Test fun inlineCommandEndsQuickly() {
        val c = WakeCapture.forWake(160.0, commandInline = true, music = false, learnedPause = 0)
        assertEquals(600, run(c, quiet(3000)))
    }

    @Test fun policyValues() {
        // ۲.۳۲.۲: ۷۵۰/۹۰۰ → ۶۰۰/۷۰۰
        assertEquals(600, WakeEos.endSilence(400, false, false, 0, 1200))
        assertEquals(700, WakeEos.endSilence(1000, false, false, 0, 1200))
        assertEquals(1200, WakeEos.endSilence(2500, false, false, 0, 1200))
        assertEquals(900, WakeEos.endSilence(400, false, true, 0, 1500))
        // کسی که مکث بلند دارد: کمتر از مکث خودش + ۲۵۰ نه
        assertEquals(1150, WakeEos.endSilence(400, false, false, 900, 1200))
        assertEquals(1200, WakeEos.endSilence(400, false, false, 3000, 1200))
    }

    @Test fun energyGateSegmentsSpeechOverMusic() {
        val g = PlaybackWakeGate()
        // ۳ ثانیه موزیک یکنواخت (~۱۰۰۰)
        repeat(30) { assertEquals(PlaybackWakeGate.Event.NONE, g.feed(1000.0 + (it % 3) * 50)) }
        // کاربر نزدیک گوشی «ولورا» می‌گوید (۲۵۰۰)
        val evs = (List(8) { 2500.0 } + List(8) { 1000.0 }).map { g.feed(it) }
        assertEquals(PlaybackWakeGate.Event.ONSET, evs[2])
        assertTrue(evs.contains(PlaybackWakeGate.Event.END))
        assertEquals(1, evs.count { it == PlaybackWakeGate.Event.END })
    }

    @Test fun energyGateIgnoresMusicSwellAndShortHits() {
        val g = PlaybackWakeGate()
        repeat(30) { g.feed(1000.0) }
        // ضرب‌آهنگ کوتاه (۲۰۰ms) بخش نمی‌سازد
        assertEquals(listOf(PlaybackWakeGate.Event.NONE, PlaybackWakeGate.Event.NONE, PlaybackWakeGate.Event.NONE),
            listOf(2500.0, 2500.0, 1000.0).map { g.feed(it) })
        // بلند شدن تدریجی موزیک (زیر ۱٫۸ برابر) هم نه
        repeat(20) { assertEquals(PlaybackWakeGate.Event.NONE, g.feed(1500.0)) }
    }

    @Test fun energyGateSegmentIsCapped() {
        val g = PlaybackWakeGate(maxSegMs = 3000)
        repeat(30) { g.feed(500.0) }
        val evs = List(40) { g.feed(3000.0) }
        assertTrue(evs.contains(PlaybackWakeGate.Event.ONSET))
        assertTrue(evs.contains(PlaybackWakeGate.Event.END))
    }
}
