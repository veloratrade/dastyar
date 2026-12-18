package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.16: مسیرهایی که دستور شنیده‌شده را می‌خوردند یا به‌جای اجرا گفت‌وگو را می‌بستند. */
class DropPathsTest {
    /** قبلاً «ولوم» (با سه حرف اول «ولو») اسم حساب می‌شد و «ولوم رو زیاد کن» → «رو زیاد کن». */
    @Test fun stripWakeNoLongerEatsSimilarWords() {
        val p = "ولورا"
        assertEquals("ولوم رو زیاد کن", VoiceText.stripWake("ولوم رو زیاد کن", p))
        assertEquals("ولوم رو زیاد کن", VoiceText.stripWake("ولورا، ولوم رو زیاد کن", p))
        assertEquals("آهنگ بذار", VoiceText.stripWake("ولو را آهنگ بذار", p))
        assertEquals("زنگ بزن به مامان", VoiceText.stripWake("هی ولورا زنگ بزن به مامان", p))
        assertEquals("play music", VoiceText.stripWake("Velora, play music", "ولورا"))
        assertEquals("", VoiceText.stripWake("ولورا", p))
        assertEquals("لورا رو صدا کن", VoiceText.stripWake("لورا رو صدا کن", p))
    }

    @Test fun stopWordWithObjectIsACommand() {
        listOf("قطع کن آهنگو", "خاموش شو چراغ قوه", "بیخیال اون یه آهنگ بذار", "تموم کن ضبط رو").forEach {
            assertFalse(it, VoiceText.isStop(it))
            assertEquals(it, VoiceText.Turn.RUN, VoiceText.classifyTurn(it, pendingQuestion = false, taskInProgress = false))
        }
    }

    @Test fun realStopsStillStop() {
        listOf("بسه دیگه", "تمومش کن لطفا", "قطع کن", "مرسی کافیه", "کافیه مرسی", "دیگه کاری ندارم ممنون").forEach {
            assertTrue(it, VoiceText.isStop(it))
        }
    }

    @Test fun cancelWithNewRequestIsNotJustCancel() {
        assertEquals(VoiceText.Turn.RUN, VoiceText.classifyTurn("بیخیال، به مامان زنگ بزن", pendingQuestion = true, taskInProgress = true))
        assertEquals(VoiceText.Turn.CANCEL_PENDING, VoiceText.classifyTurn("نه بیخیال", pendingQuestion = true, taskInProgress = true))
        assertEquals(VoiceText.Turn.CANCEL_PENDING, VoiceText.classifyTurn("ولش کن دیگه", pendingQuestion = true, taskInProgress = true))
    }

    /** VAD: صحبت با افت هجا هر سه قاب — قبلاً (۶ قاب بلند پشت‌سرهم) هرگز شروع صحبت حساب نمی‌شد. */
    @Test fun choppySpeechOnsetDetected() {
        val g = VadGate(prior = 120.0)
        val o = SpeechOnset()
        val frames = List(10) { 120.0 } + (0 until 30).map { if (it % 3 == 2) 150.0 else 2000.0 }
        var newHit = false; var oldRun = 0; var oldHit = false
        for (f in frames) {
            val loud = g.feed(f, false)
            if (o.feed(loud)) newHit = true
            if (loud) { oldRun += 20; if (oldRun >= 120) oldHit = true } else oldRun = 0
        }
        assertTrue(newHit)
        assertFalse(oldHit)
    }

    @Test fun onsetIgnoresSparseClicks() {
        val o = SpeechOnset()
        var hit = false
        repeat(200) { i -> if (o.feed(i % 4 == 0)) hit = true }   // یک قاب بلند از هر چهار قاب (تق‌تق)
        assertFalse(hit)
    }

    @Test fun shortWordNaIsHeard() {
        // «نه» ≈ ۱۸۰ میلی‌ثانیه با یک افت وسطش
        val o = SpeechOnset()
        val loud = listOf(false, false, true, true, false, true, true, true, true, false, false)
        assertTrue(loud.map { o.feed(it) }.any { it })
    }
}
