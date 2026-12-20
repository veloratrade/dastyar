package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۰: متن زنده‌ی زیر اُرب (فقط نمایش) */
class LiveTranscriptTest {
    @Test fun interimThenFinal() {
        val t = TranscriptText()
        assertTrue(t.isEmpty)
        t.onInterim("یه آهنگ"); assertEquals("یه آهنگ", t.display())
        t.onInterim("یه آهنگ آروم"); assertEquals("یه آهنگ آروم", t.display())
        t.onFinal("یه آهنگ آروم بذار"); assertEquals("یه آهنگ آروم بذار", t.display())
        t.onInterim("از"); assertEquals("یه آهنگ آروم بذار از", t.display())
    }

    @Test fun longTextShowsTheNewestWords() {
        val t = TranscriptText(maxChars = 20)
        t.onFinal("به مامانم زنگ بزن و بگو که امشب دیرتر میام خونه")
        val d = t.display()
        assertTrue(d, d.startsWith("…")); assertTrue(d.endsWith("خونه")); assertTrue(d.length <= 21)
    }

    @Test fun wireSetupAndParse() {
        val s = LiveTranscribeWire.setup(LiveTranscribeWire.MODEL, "fa-IR", listOf("ولورا", "سمانه")).getJSONObject("setup")
        assertEquals("models/gemini-3.5-transcribe-live", s.getString("model"))
        assertEquals("TEXT", s.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertEquals("fa-IR", s.getJSONObject("inputAudioTranscription").getJSONArray("languageCodes").getString(0))
        assertEquals(2, s.getJSONObject("inputAudioTranscription").getJSONArray("customVocabulary").length())
        assertEquals(LiveTranscribeWire.Msg.Ready, LiveTranscribeWire.parse("{\"setupComplete\":{}}"))
        assertEquals(LiveTranscribeWire.Msg.Interim("سلام"), LiveTranscribeWire.parse("{\"serverContent\":{\"interimInputTranscription\":{\"text\":\"سلام\"}}}"))
        assertEquals(LiveTranscribeWire.Msg.Final("سلام خوبی"), LiveTranscribeWire.parse("{\"serverContent\":{\"inputTranscription\":{\"text\":\"سلام خوبی\"}}}"))
        assertTrue(LiveTranscribeWire.parse("{\"error\":{\"message\":\"quota\"}}") is LiveTranscribeWire.Msg.Error)
        assertEquals(LiveTranscribeWire.Msg.Other, LiveTranscribeWire.parse("not json"))
        assertTrue(LiveTranscribeWire.audio(ByteArray(4)).contains("audio/pcm;rate=16000"))
    }
}
