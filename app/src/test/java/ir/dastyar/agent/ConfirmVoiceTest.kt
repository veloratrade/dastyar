package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** تأیید صوتی (۲.۲۳): جواب‌های کوتاه و مؤدبانه، پذیرش تشخیص روی گوشی، تلاش دوباره‌ی میکروفون */
class ConfirmVoiceTest {
    @Test fun commonPersianAnswers() {
        for (t in listOf("آره", "آره.", "بله", "باشه", "زنگ بزن", "آره زنگ بزن", "بزنگ", "آره بزنگ", "بزنید", "زنگ بزنید", "بفرستید", "بله لطفا",
            "تماس بگیر", "تماس بگیرید", "انجام بدید", "بعله", "اره بفرست", "Yes"))
            assertEquals(t, "yes", VoiceText.yesNoVerdict(t))
        for (t in listOf("نه", "نه نزن", "نزن", "زنگ نزن", "نفرست", "نه ممنون", "بیخیال", "کنسل"))
            assertEquals(t, "no", VoiceText.yesNoVerdict(t))
        // «بله؟» پرسشی تأیید نیست
        assertNull(VoiceText.yesNoVerdict("بله؟"))
    }

    @Test fun onDeviceSingleWordAnswerIsAccepted() {
        // قبلاً فقط Gemini رونویسی می‌کرد؛ «آره» تک‌کلمه‌ای روی گوشی هم کافی است
        assertTrue(ConfirmAsk.acceptLocal("آره"))
        assertTrue(ConfirmAsk.acceptLocal("نه"))
        assertTrue(ConfirmAsk.acceptLocal("بزنگ"))
        assertFalse(ConfirmAsk.acceptLocal(""))
        assertFalse(ConfirmAsk.acceptLocal("امروز هوا چطوره"))
    }

    @Test fun repromptOnceThenButtons() {
        assertEquals(2, ConfirmAsk.VOICE_ATTEMPTS)
        assertTrue(ConfirmAsk.reprompt(0, heardSomething = true) != null)
        assertNull(ConfirmAsk.reprompt(1, heardSomething = true))
        assertTrue(ConfirmAsk.MIC_RETRIES >= 1)
    }
}
