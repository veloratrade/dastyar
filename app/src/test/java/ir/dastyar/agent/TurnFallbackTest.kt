package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnFallbackTest {
    @Test fun nonSpeechTranscriptsAreEmpty() {
        listOf("", "  ", "\"\"", "«»", "...", "…", "[silence]", "(نامفهوم)", "<noise>", "Empty string.", "No speech", "سکوت", "نامفهوم").forEach {
            assertEquals(it, "", TurnFallback.cleanTranscript(it))
        }
    }

    @Test fun realSpeechKept() {
        assertEquals("آهنگ بذار", TurnFallback.cleanTranscript("«آهنگ بذار»"))
        assertEquals("نه", TurnFallback.cleanTranscript("نه"))
        assertEquals("ولورا (زنگ بزن)", TurnFallback.cleanTranscript("ولورا (زنگ بزن)"))
        assertEquals("10", TurnFallback.cleanTranscript("10"))
    }

    @Test fun errorLinesAreSpecific() {
        assertTrue(TurnFallback.forError("اتصال به Gemini برقرار نشد (timeout)").first.contains("اینترنت"))
        assertTrue(TurnFallback.forError("تشخیص گفتار: اتصال برقرار نشد (x)", stt = true).first.contains("بشنوم"))
        assertTrue(TurnFallback.forError("سهمیه‌ی رایگان Gemini فعلاً تمام شده.").first.contains("سهمیه"))
        assertTrue(TurnFallback.forError("تشخیص گفتار: خطای 429: RESOURCE_EXHAUSTED", stt = true).first.contains("سهمیه"))
        assertTrue(TurnFallback.forError("کلید API وارد نشده است.").first.contains("کلید"))
        assertTrue(TurnFallback.forError("سرور Gemini شلوغ است.").first.contains("شلوغ"))
        // هر خطای دیگر هم یک جمله‌ی گفتنی دارد (هرگز سکوت)
        val other = TurnFallback.forError("پاسخ مدل خالی بود (SAFETY).")
        assertTrue(other.first.isNotBlank() && other.second.isNotBlank())
        assertTrue(TurnFallback.forError(null).second.isNotBlank())
    }

    @Test fun repromptOnlyForRealSpeech() {
        assertFalse(TurnFallback.shouldSayDidntGet(120))   // تق/سرفه
        assertTrue(TurnFallback.shouldSayDidntGet(900))
    }

    @Test fun endsAfterThreeMisses() {
        assertFalse(TurnFallback.shouldEndAfter(2)); assertTrue(TurnFallback.shouldEndAfter(3))
    }
}
