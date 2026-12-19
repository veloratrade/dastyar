package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۴ — جوابی که با سؤال بله/نه تمام می‌شود از مسیر تأیید می‌رود */
class ReplyQuestionTest {
    @Test fun confirmationQuestionsAreYesNo() {
        assertTrue(ReplyQuestion.isYesNo("پیام «سلام، دیر می‌رسم» آماده است. برای مامان بفرستم؟"))
        assertTrue(ReplyQuestion.isYesNo("این آهنگ روی گوشیت نیست؛ از یوتیوب موزیک پخشش کنم؟"))
        assertTrue(ReplyQuestion.isYesNo("می‌خوای یادآور هم برات بذارم؟"))
        assertTrue(ReplyQuestion.isYesNo("آیا مطمئنی که همه رو پاک کنم?"))
        assertTrue(ReplyQuestion.isYesNo("به علی رضایی زنگ بزنم؟"))
        assertTrue(ReplyQuestion.isYesNo("ساعت هفت صبح باشه؟"))
    }

    @Test fun openQuestionsAndStatementsAreNot() {
        assertFalse(ReplyQuestion.isYesNo("چی کار کنم؟"))
        assertFalse(ReplyQuestion.isYesNo("به کدوم علی زنگ بزنم؟"))
        assertFalse(ReplyQuestion.isYesNo("علی رضایی یا علی محمدی؟"))
        assertFalse(ReplyQuestion.isYesNo("پیام فرستاده شد."))
        assertFalse(ReplyQuestion.isYesNo("ساعت چنده؟ ساعت نه و ده دقیقه‌ست."))
        assertFalse(ReplyQuestion.isYesNo(""))
    }

    @Test fun lastSentenceOnly() {
        assertEquals("بفرستم؟", ReplyQuestion.lastSentence("پیامت آماده‌ست. بفرستم؟"))
        assertTrue(ReplyQuestion.isYesNo("چی گفتی رو نوشتم. بفرستمش؟"))
    }

    @Test fun answerHintCarriesVerdict() {
        assertTrue(ReplyQuestion.hint("بفرستم؟", "yes").contains("بله"))
        assertTrue(ReplyQuestion.hint("بفرستم؟", "no").contains("نه"))
        assertTrue(ReplyQuestion.hint("بفرستم؟", null).contains("بفرستم؟"))
    }

    /** «نه» در جواب سؤال پایان گفت‌وگو نیست؛ «برو» هم اجراست */
    @Test fun answerIsNotTreatedAsStop() {
        assertEquals(VoiceText.Turn.RUN, VoiceText.classifyTurn("برو", pendingQuestion = true, taskInProgress = false))
        assertEquals(VoiceText.Turn.RUN, VoiceText.classifyTurn("بله لطفاً", pendingQuestion = true, taskInProgress = false))
    }

    @Test fun yesFormsAccepted() {
        for (y in listOf("بزنگ", "بزنید", "بله لطفاً", "بله لطفا", "آره لطفاً", "بله، لطفاً بزنید")) assertEquals(y, "yes", VoiceText.yesNoVerdict(y))
        assertEquals("no", VoiceText.yesNoVerdict("نه لطفاً"))
        assertEquals("no", VoiceText.yesNoVerdict("نزنید"))
    }
}
