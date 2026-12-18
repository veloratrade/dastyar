package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTextTest {
    @Test fun yesNo_negativeWins() {
        listOf("انجام نده", "نه، نفرست", "آره، نه صبر کن", "نمی‌خوام", "نمیخوام", "نمي‌خوام", "فعلاً نه", "don't", "don’t").forEach {
            assertEquals(it, "no", VoiceText.yesNoVerdict(it))
        }
    }
    @Test fun yesNo_yes() {
        listOf("آره بفرست", "بفرستش", "اوهوم", "انجامش بده", "OK", "آره زنگ بزن").forEach { assertEquals(it, "yes", VoiceText.yesNoVerdict(it)) }
    }
    @Test fun yesNo_ambiguous() {
        // «برو» در جواب تأیید یعنی «انجامش بده»
        listOf("همون قبلی", "", "...").forEach { assertNull(it, VoiceText.yesNoVerdict(it)) }
    }
    @Test fun stopWords() {
        listOf("فعلاً", "فعلا", "that's all", "thats all", "مرسی", "بسه دیگه", "دیگه بسه").forEach { assertTrue(it, VoiceText.isStop(it)) }
        listOf("مرسی، آهنگ بعدی", "برو تلگرام", "این جمله‌ی خیلی بلندی است که کافیه داخلش هست").forEach { assertFalse(it, VoiceText.isStop(it)) }
    }
    @Test fun goodbye() {
        assertTrue(VoiceText.isGoodbye("خداحافظ")); assertTrue(VoiceText.isGoodbye("باشه خداحافظ")); assertFalse(VoiceText.isGoodbye("زنگ بزن به علی"))
    }
    @Test fun stripWake() {
        val p = "سلام دستیار"
        assertEquals("آهنگ بذار", VoiceText.stripWake("سلام دستیار آهنگ بذار", p))
        assertEquals("زنگ بزن", VoiceText.stripWake("هی سلام دستیار، زنگ بزن", p))
        assertEquals("", VoiceText.stripWake("سلام دستيار", p))
        assertEquals("آهنگ دستیار رو بذار", VoiceText.stripWake("آهنگ دستیار رو بذار", p))
    }
    /** «پیدا کرد ولی قبل از تماس خاموش شد»: جواب سؤال در انتظار هرگز گفت‌وگو را نمی‌بندد. */
    @Test fun pendingAnswerNeverEndsSession() {
        listOf("برو", "برو دیگه", "آره برو", "بزن", "آره زنگ بزن", "همینه", "مرسی").forEach {
            assertEquals(it, VoiceText.Turn.RUN, VoiceText.classifyTurn(it, pendingQuestion = true, taskInProgress = true))
        }
        assertEquals(VoiceText.Turn.CANCEL_PENDING, VoiceText.classifyTurn("ولش کن", true, true))
        assertEquals(VoiceText.Turn.CANCEL_PENDING, VoiceText.classifyTurn("بیخیال", true, true))
        assertEquals(VoiceText.Turn.END_SESSION, VoiceText.classifyTurn("خداحافظ", true, true))
    }
    @Test fun stopWithoutPending() {
        assertEquals(VoiceText.Turn.END_SESSION, VoiceText.classifyTurn("بسه", false, false))
        assertEquals(VoiceText.Turn.RUN_WITH_STOP_HINT, VoiceText.classifyTurn("کافیه", false, true))
        assertEquals(VoiceText.Turn.RUN, VoiceText.classifyTurn("به مامان زنگ بزن", false, false))
    }
}
