package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.38 §124: other voices in the capture (§109 cut) ⇒ both STT prompts transcribe only the main speaker; otherwise prompts unchanged. */
class Policy23238Test {
    private val turns = listOf(SttContext.Turn("user", "ساعت چنده؟"), SttContext.Turn("assistant", "ساعت دو و دوازده دقیقه‌ست."))
    private val vocab = listOf("تلگرام", "علی")

    /** The one decision point, as a table. */
    @Test fun ruleTable() {
        data class R(val otherVoices: Boolean, val rule: String)
        listOf(R(false, ""), R(true, MainSpeaker.RULE)).forEach { assertEquals(it.toString(), it.rule, MainSpeaker.rule(it.otherVoices)) }
        val r = MainSpeaker.RULE
        assertTrue(r.contains("ONLY the main speaker"))
        assertTrue(r.contains("Never write the background voices' words"))
        assertTrue(r.contains("never mix words of different speakers"))
        assertTrue("a prompt rule, never Persian user-facing text", r.none { it in '\u0600'..'\u06FF' })
    }

    /** The context prompt: the rule appears only with other voices; everything else stays word for word. */
    @Test fun contextPromptTable() {
        data class C(val name: String, val req: SttContext.Request)
        listOf(
            C("owner_bg: §109 cut, §113 no turns, vocabulary kept", SttContext.Request(emptyList(), null, vocab, null)),
            C("wake turn with the name", SttContext.Request(emptyList(), null, vocab, "ولورا")),
            C("pending question", SttContext.Request(turns, "به کدوم علی زنگ بزنم؟", vocab, null)),
            C("bare", SttContext.Request()),
        ).forEach { c ->
            val plain = SttContext.buildPrompt(c.req, " RULE.")
            val other = SttContext.buildPrompt(c.req.copy(otherVoices = true), " RULE.")
            assertFalse(c.name, plain.contains(MainSpeaker.RULE))
            assertTrue(c.name, other.contains(MainSpeaker.RULE))
            assertEquals(c.name, plain, other.replace(MainSpeaker.RULE, ""))
            // the rule sits in the instruction part, before the JSON contract and the data
            assertTrue(c.name, other.indexOf(MainSpeaker.RULE) < other.indexOf("Return ONLY JSON"))
        }
        assertFalse(SttContext.Request().otherVoices)
    }

    /** Wiring: the §109 flag reaches both STT requests (context prompt and §102 second opinion). */
    @Test fun wiring() {
        val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
        val svc = java.io.File(root, "AgentService.kt").readText()
        assertTrue(svc.contains("SttContext.Request(turns, if (contaminated) null else pendingQuestion, vocab, wake, otherVoices = otherVoices)"))
        assertTrue(svc.contains("stt.path, heard.otherVoices)"))
        assertTrue(svc.contains("main speaker only (§124)"))
        val gc = java.io.File(root, "GeminiClient.kt").readText()
        assertTrue(gc.contains("firstPath: String, otherVoices: Boolean = false"))
        assertTrue(gc.contains("MainSpeaker.rule(otherVoices)"))
    }
}
