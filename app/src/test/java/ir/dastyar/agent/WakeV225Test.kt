package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۵: ضبط دستور بعد از بیدارباش (برش پیش‌ضبط، پایان زودِ دستورِ همان نفس، «فقط اسم») و تأیید مرحله‌ی دوم. */
class WakeV225Test {
    private fun lv(vararg parts: Pair<Int, Double>): List<Double> = parts.flatMap { (n, v) -> List(n) { v } }

    @Test fun preRollKeepsOnlyTheWakeUtterance() {
        // ۱۰ ثانیه سکوت، اسم (۶۰۰ میلی‌ثانیه)، ۵۰۰ میلی‌ثانیه سکوت پایانی Vosk: نه ۱۵ ثانیه، فقط حدود ۱٫۶ ثانیه
        val k = WakeLead.keepFrames(lv(100 to 50.0, 6 to 1200.0, 5 to 60.0), noise = 50.0, music = false)
        assertEquals(16, k)
    }

    @Test fun preRollDropsEarlierUnrelatedSpeech() {
        // حرف قبلی (۳ ثانیه)، ۲ ثانیه سکوت، بعد اسم: حرف قبلی به رونویسی نمی‌رود
        val k = WakeLead.keepFrames(lv(30 to 900.0, 20 to 40.0, 6 to 1100.0, 5 to 40.0), noise = 40.0, music = false)
        assertEquals(16, k)
    }

    @Test fun preRollKeepsNameAndCommandWithShortPauses() {
        // «ولورا … آهنگ بذار» با مکث ۴۰۰ میلی‌ثانیه‌ای وسطش: یک بخش
        val k = WakeLead.keepFrames(lv(40 to 50.0, 10 to 1000.0, 4 to 60.0, 10 to 900.0, 3 to 50.0), noise = 50.0, music = false)
        assertEquals(27 + WakeLead.PAD_FRAMES, k)
    }

    @Test fun preRollBounds() {
        assertEquals(33, WakeLead.keepFrames(lv(150 to 3000.0), 2500.0, music = true))
        assertEquals(WakeLead.MIN_FRAMES, WakeLead.keepFrames(lv(100 to 30.0), 30.0, music = false))
        assertEquals(WakeLead.MAX_FRAMES, WakeLead.keepFrames(lv(10 to 30.0, 120 to 2000.0), 30.0, music = false))
        assertEquals(8, WakeLead.keepFrames(lv(8 to 2000.0), 30.0, music = false))
        assertEquals(0, WakeLead.keepFrames(emptyList(), 30.0, music = false))
    }

    @Test fun rmsOfLittleEndianFrame() {
        val f = ByteArray(3200)
        for (i in 0 until 1600) { val v = if (i % 2 == 0) 1000 else -1000; f[2 * i] = (v and 0xff).toByte(); f[2 * i + 1] = (v shr 8).toByte() }
        assertEquals(1000.0, WakeLead.rms(f), 0.01)
    }

    @Test fun inlineCommandAfterFinalHitEndsFast() {
        assertEquals(450, WakeEos.endSilence(0, commandInline = true, music = false, learnedPause = 0, capMs = 1200, finalHit = true))
        assertEquals(750, WakeEos.endSilence(0, commandInline = true, music = true, learnedPause = 0, capMs = 1500, finalHit = true))
        // مکث‌های بلندِ قبلی این پایان را از ۷۰۰ بیشتر نمی‌کند
        assertEquals(700, WakeEos.endSilence(0, commandInline = true, music = false, learnedPause = 1200, capMs = 1200, finalHit = true))
        // بدون نتیجه‌ی نهایی: ۲.۳۲.۲ → ۶۰۰ (قبلاً ۷۰۰)
        assertEquals(600, WakeEos.endSilence(0, commandInline = true, music = false, learnedPause = 0, capMs = 1200))
    }

    @Test fun wakeBeepIsNotCountedAsSpeechAfterFinalHit() {
        val wc = WakeCapture.forWake(100.0, commandInline = true, music = false, learnedPause = 0, finalHit = true)
        var done = false
        // بوق ۴۰۰ میلی‌ثانیه (بلند) و بعد سکوت
        for (i in 0 until 40) { done = wc.feed(if (i < 4) 6000.0 else 80.0, 100); if (done) break }
        assertTrue(done)
        assertEquals(0, wc.voicedMs)
        assertTrue("ended after ${wc.capMs}ms", wc.capMs <= 900)
        assertEquals("silence", wc.endReason)
        assertFalse(wc.nameOnly)
    }

    @Test fun shortInlineCommandEndsUnderOneSecondAfterSpeech() {
        // «ولورا بعدی»: Vosk جزئی (نه نهایی)، کاربر هنوز ۳۰۰ میلی‌ثانیه حرف می‌زند
        val wc = WakeCapture.forWake(100.0, commandInline = true, music = false, learnedPause = 0)
        var t = 0
        while (!wc.feed(if (t < 300) 2000.0 else 80.0, 100)) t += 100
        val afterSpeech = wc.capMs - 300
        assertTrue("ended ${afterSpeech}ms after speech", afterSpeech in 600..900)   // ۲.۳۲.۲: ۶۰۰
    }

    @Test fun nameOnlyEndsWithGrace() {
        val wc = WakeCapture.forWake(100.0, commandInline = false, music = false, learnedPause = 0)
        while (!wc.feed(80.0, 100)) {}
        assertEquals("grace", wc.endReason)
        assertTrue(wc.nameOnly)
        assertEquals(3500, wc.capMs)
        // دستور بعد از اسم شروع شد: nameOnly نیست
        val c2 = WakeCapture.forWake(100.0, commandInline = false, music = false, learnedPause = 0)
        var t = 0
        while (!c2.feed(if (t in 600..1200) 2000.0 else 80.0, 100)) t += 100
        assertEquals("silence", c2.endReason)
        assertFalse(c2.nameOnly)
    }

    @Test fun secondStageReasons() {
        assertNull(WakeMatcher.verifyReason("ولورا آهنگ بذار", "ولورا"))
        assertNull(WakeMatcher.verifyReason("«ولورا»، آهنگ بعدی", "ولورا"))
        assertNull(WakeMatcher.verifyReason("Velora play music", "ولورا"))
        // ۲.۲۵: پسوند خطابی و املای غیرواژه‌ی Vosk به‌صورت یک کلمه
        assertNull(WakeMatcher.verifyReason("ولوراجان آهنگ بذار", "ولورا"))
        assertNull(WakeMatcher.verifyReason("ولورای عزیز ساعت چنده", "ولورا"))
        assertNull(WakeMatcher.verifyReason("ولیورا صداشو کم کن", "ولورا"))
        assertTrue(WakeMatcher.verifyTranscript("ولوراجان آهنگ بذار", "ولورا"))
        // همچنان رد
        assertTrue(WakeMatcher.verifyReason("و لورا هم اومد", "ولورا")!!.startsWith("split"))
        assertTrue(WakeMatcher.verifyReason("لورا کجاست", "ولورا")!!.startsWith("similar"))
        assertTrue(WakeMatcher.verifyReason("فلورا آهنگ بذار", "ولورا")!!.startsWith("similar"))
        assertEquals("name absent from transcript", WakeMatcher.verifyReason("آهنگ بذار", "ولورا"))
        assertEquals("empty transcript", WakeMatcher.verifyReason("  ", "ولورا"))
        assertNotNull(WakeMatcher.verifyReason("ولوراها اومدن", "ولورا"))
        assertFalse(WakeMatcher.verifyTranscript("لورا کجاست", "ولورا"))
    }
}
