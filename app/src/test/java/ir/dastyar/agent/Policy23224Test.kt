package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.32.24 §113: STT context when §109 found other voices in the capture */
class Policy23224Test {
    private val turns = listOf(SttContext.Turn("user", "امروز می‌خواستم درباره برنامه سفر آخر هفته با تو صحبت کنم"), SttContext.Turn("assistant", "باشه"))
    private val vocab = listOf("تلگرام", "Day Night 05", "سارا")
    private val songs = listOf("Day Night 05")

    @Test fun contextForOtherVoices() {
        data class R(val name: String, val contaminated: Boolean, val other: Boolean, val wantTurns: Int, val wantVocab: List<String>)
        listOf(
            R("clean clip → turns and vocabulary", false, false, 2, vocab),
            R("run 51147826301: other voices (§109 cut) → no previous turns, vocabulary kept", false, true, 0, vocab),
            R("Velora's own voice (contaminated) → no turns, no recent songs", true, false, 0, listOf("تلگرام", "سارا")),
            R("both → the contaminated rule (stricter)", true, true, 0, listOf("تلگرام", "سارا")),
        ).forEach {
            val (t, v) = ActionSafety.contextFor(it.contaminated, turns, vocab, songs, it.other)
            assertEquals(it.name + " (turns)", it.wantTurns, t.size)
            assertEquals(it.name + " (vocab)", it.wantVocab, v)
        }
    }
}
