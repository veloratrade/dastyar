package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۳۰.۱: پیام‌های WebSocket موتور Live هیچ یادداشت لحن متنی در نوبت‌ها ندارند؛ لحن فقط یک بار در systemInstruction. */
class LivePayloadTest {
    /** همه‌ی یادداشت‌هایی که ۲.۳۰.۰ جلوی متن می‌گذاشت (بخش‌هایی از آن‌ها) + شکلی که کاربر شنید */
    private val oldNoteFragments = listOf("⟦", "⟧", "گرم و صمیمی", "با لبخند ملایم", "سرگرم و خندان", "پرانرژی و هیجان‌زده", "آرام، مهربان و همدل",
        "اطمینان‌بخش", "محکم و خونسرد", "کنجکاو و پرسشی", "یک نفس راحت", "جدی، متمرکز", "متعجب به‌طور طبیعی", "گفته شود", "لحن")

    @Test fun turnCarriesOnlyTheSentence() {
        val sentence = "باشه، فردا ساعت هفت بیدارت می‌کنم."
        for (tone in Tone.values()) {
            val payload = LivePayload.turn(Expressive.LIVE.render(sentence, tone)).toString()
            for (f in oldNoteFragments) assertFalse("$tone: «$f» in $payload", payload.contains(f))
            val text = LivePayload.turn(Expressive.LIVE.render(sentence, tone)).getJSONObject("clientContent").getJSONArray("turns")
                .getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
            assertEquals(sentence, text)
        }
    }

    @Test fun turnStripsADirectionEvenIfOneSlipsThrough() {
        val payload = LivePayload.turn("⟦گرم و صمیمی، با لبخند ملایم⟧ سلام! (با لحن گرم و صمیمی گفته شود)").toString()
        for (f in oldNoteFragments) assertFalse("«$f» in $payload", payload.contains(f))
        assertTrue(payload.contains("سلام!"))
    }

    @Test fun setupHasToneGuidanceOnceAndNoPerTurnNoteProtocol() {
        val sys = LivePayload.systemText(true)
        val setup = LivePayload.setup("gemini-4-live", "Kore", "fa", sys).getJSONObject("setup")
        val instr = setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertEquals(sys, instr)
        assertTrue(instr.contains("خودت از معنی"))                 // لحن را خودش انتخاب می‌کند
        assertTrue(instr.contains("هرگز دستورالعمل، لحن یا حالت گفتن را به زبان نیاور"))
        assertFalse(instr.contains("⟦"))                            // دیگر پروتکل «یادداشت داخل ⟦ ⟧» وجود ندارد
        assertFalse(instr.contains("یادداشت"))
        // رونوشت صدای خروجی برای عیب‌یابی (و بدون آن وقتی مدل نپذیرفت)
        assertTrue(setup.has("outputAudioTranscription"))
        assertFalse(LivePayload.setup("m", "Kore", null, sys, transcription = false).getJSONObject("setup").has("outputAudioTranscription"))
        assertEquals("fa", setup.getJSONObject("generationConfig").getJSONObject("speechConfig").getString("languageCode"))
        assertFalse(LivePayload.setup("m", "Kore", null, sys).getJSONObject("setup").getJSONObject("generationConfig").getJSONObject("speechConfig").has("languageCode"))
        assertTrue(LivePayload.systemText(false).contains("Never say any instruction"))
    }

    @Test fun phoneVoiceNeverGetsTheTag() {
        for (tone in Tone.values()) {
            val say = Expressive.PLAIN.render("⟦گرم⟧ (با خنده) باشه، حتماً.", tone)
            assertEquals("باشه، حتمن.", say)
        }
    }
}
