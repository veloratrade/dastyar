package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** رد صدای خود ولورا روی بلندگو، پایان تطبیقی صحبت، و بریدن جواب در موقعیت پخش. */
class TurnTakingTest {
    private val rnd = Random(7)

    /** صدای ولورا: پاکت گفتار (هجاها) با RMS بین ۵۰۰ و ۶۰۰۰ */
    private fun ttsEnvelope(i: Int): Double = 500 + 5500 * kotlin.math.abs(kotlin.math.sin(i / 3.0)) * (0.6 + 0.4 * rnd.nextDouble())

    @Test fun ownVoiceOnSpeakerIsRejected() {
        val g = OwnVoiceGate()
        var events = 0
        for (i in 0 until 500) {   // ۱۰ ثانیه صدای خود ولورا که با ضریب ۰٫۵ به میکروفون برمی‌گردد
            val ref = ttsEnvelope(i)
            val mic = 0.5 * ref + 150 * rnd.nextDouble()
            if (g.feed(mic, ref) == OwnVoiceGate.Event.CONFIRMED) events++
        }
        assertEquals(0, events)
    }

    @Test fun loudEchoSpikeAloneDoesNotConfirm() {
        val g = OwnVoiceGate()
        repeat(100) { i -> g.feed(0.5 * ttsEnvelope(i) + 100, ttsEnvelope(i)) }
        // پژواک ناگهان بلندتر (ولی هم‌گام با مرجع) — هنوز صدای خود ولوراست
        var confirmed = false
        repeat(50) { i -> val ref = 6000.0; if (g.feed(0.9 * ref, ref) == OwnVoiceGate.Event.CONFIRMED) confirmed = true }
        assertFalse(confirmed)
    }

    @Test fun userSpeechOverPlaybackIsConfirmedAfterOnset() {
        val g = OwnVoiceGate()
        repeat(100) { i -> g.feed(0.5 * ttsEnvelope(i) + 100, ttsEnvelope(i)) }
        val seen = mutableListOf<OwnVoiceGate.Event>()
        var confirmAt = -1
        for (k in 0 until 40) {
            val ref = ttsEnvelope(100 + k)
            val e = g.feed(0.5 * ref + 9000, ref)   // کاربر بلند حرف می‌زند
            if (e != OwnVoiceGate.Event.NONE) seen.add(e)
            if (e == OwnVoiceGate.Event.CONFIRMED) { confirmAt = k; break }
        }
        assertEquals(OwnVoiceGate.Event.ONSET, seen.first())
        assertEquals(OwnVoiceGate.Event.CONFIRMED, seen.last())
        // حدود ۳۰۰ میلی‌ثانیه (۱۵ قاب ۲۰ میلی‌ثانیه‌ای)
        assertTrue("confirm at $confirmAt", confirmAt in 12..18)
    }

    @Test fun shortCoughDucksThenRestores() {
        val g = OwnVoiceGate()
        repeat(100) { i -> g.feed(0.5 * ttsEnvelope(i) + 100, ttsEnvelope(i)) }
        val seen = mutableListOf<OwnVoiceGate.Event>()
        repeat(7) { seen.add(g.feed(12000.0, 1000.0)) }              // سرفه‌ی ۱۴۰ میلی‌ثانیه‌ای
        repeat(10) { i -> seen.add(g.feed(0.5 * ttsEnvelope(i), ttsEnvelope(i))) }
        assertTrue(seen.contains(OwnVoiceGate.Event.ONSET))
        assertTrue(seen.contains(OwnVoiceGate.Event.CANCEL))
        assertFalse(seen.contains(OwnVoiceGate.Event.CONFIRMED))
    }

    @Test fun unknownReferenceIsStricter() {
        val g = OwnVoiceGate()
        repeat(30) { g.feed(400.0, -1.0) }
        assertTrue(g.threshold(-1.0) > g.threshold(0.0))
    }

    @Test fun endOfSpeechAdaptive() {
        // جمله‌ی کوتاه: ۶۰۰ میلی‌ثانیه مکث وسط حرف قطع نمی‌کند، ۹۰۰ تمام می‌کند
        val e = EndOfSpeech()
        repeat(40) { assertFalse(e.feed(true)) }                    // ۸۰۰ms حرف
        repeat(30) { assertFalse(e.feed(false)) }                   // ۶۰۰ms مکث
        repeat(30) { assertFalse(e.feed(true)) }                    // ادامه
        var endAt = -1
        for (k in 0 until 100) if (e.feed(false)) { endAt = k * 20 + 20; break }
        // کاربر یک بار ۶۰۰ms مکث کرد و ادامه داد → صبر ≥ ۸۵۰
        assertTrue("end at $endAt", endAt in 850..900)

        // جمله‌ی روان و بلند بدون مکث: ۲.۳۲.۲ حدود ۶۰۰ (قبلاً ۷۵۰)
        val f = EndOfSpeech()
        repeat(100) { f.feed(true) }
        var end2 = -1
        for (k in 0 until 100) if (f.feed(false)) { end2 = k * 20 + 20; break }
        assertEquals(600, end2)

        // کسی که مکث‌های بلند (۱۱۰۰ms) می‌کند: سقف ۱۲۰۰ (۲.۳۲.۲؛ قبلاً ۱۴۰۰)
        val g = EndOfSpeech()
        repeat(40) { g.feed(true) }; repeat(55) { g.feed(false) }; repeat(10) { g.feed(true) }
        assertEquals(1200, g.needed())
        val h = EndOfSpeech(prior = 2000)
        assertEquals(1200, h.needed())
    }

    @Test fun learnedPauseCarriesToNextTurn() {
        EndOfSpeech.resetLearned()
        EndOfSpeech.learn(800)
        assertEquals(800, EndOfSpeech.learnedPause)
        assertEquals(1050, EndOfSpeech(prior = EndOfSpeech.learnedPause).needed())
        EndOfSpeech.resetLearned()
    }

    @Test fun interruptionTruncatesAtPlaybackPosition() {
        val reply = "فردا هوا آفتابیه و دما بیست درجه‌ست ولی عصر باد میاد."
        val (s, u) = Interruption.split(reply, 0.5)
        assertTrue(reply.startsWith(s))
        assertEquals(reply, (s + " " + u).trim())
        // فقط کلمه‌ی کامل در بخش گفته‌شده
        assertTrue(s.split(' ').all { w -> reply.split(' ').contains(w) })
        assertEquals(reply to "", Interruption.split(reply, 1.0))
        assertEquals("" to reply, Interruption.split(reply, 0.0))
        // کسر از موقعیت پخش
        assertEquals(0.5, Interruption.fraction(1000, 2000, reply), 1e-9)
        assertEquals(1.0, Interruption.fraction(2500, 2000, reply), 1e-9)
        assertTrue(Interruption.fraction(500, -1, reply) in 0.0..1.0)
        val hint = Interruption.hint(s, u)
        assertTrue(hint.contains(s) && hint.contains(u.take(10)))
        assertTrue(hint.contains("تکرار نکن"))
        val hist = Interruption.historyText(s, u)
        assertTrue(hist.startsWith(s) && hist.contains("قطع کرد"))
        assertEquals(reply, Interruption.historyText(reply, ""))
    }
}
