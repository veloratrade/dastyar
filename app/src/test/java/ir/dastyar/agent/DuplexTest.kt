package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias E = DuplexMachine.Effect
private typealias S = DuplexMachine.State

/** ۲.۲۴ — گفت‌وگوی هم‌زمان: speaking → حرف کاربر → قطع TTS → ضبط → مسیر */
class DuplexTest {

    @Test fun interruptWhileSpeakingStopsTtsAndRoutes() {
        val m = DuplexMachine()
        m.assistantSpeaking(true)
        assertEquals(S.SPEAKING, m.state)
        assertEquals(E.DUCK, m.onset(1000))
        assertEquals(S.USER_ONSET, m.state)
        assertEquals(E.STOP_TTS, m.confirmed(1220))
        assertEquals(S.INTERRUPTED, m.state)
        assertEquals(220L, m.cutLatencyMs())
        assertTrue(m.cutLatencyMs() in 150..300)
        assertEquals(E.ROUTE, m.captured(voicedMs = 900, taskActive = false))
        assertEquals(S.CAPTURED, m.state)
    }

    @Test fun interruptDuringTaskCancelsTaskAndRoutesNewUtterance() {
        val m = DuplexMachine()
        m.taskRunning(true)
        assertEquals(S.WORKING, m.state)
        // بدون TTS: آرام کردن صدا لازم نیست
        assertEquals(E.NONE, m.onset(0))
        assertEquals(E.NONE, m.confirmed(250))
        assertEquals(E.CANCEL_TASK_AND_ROUTE, m.captured(voicedMs = 1200, taskActive = true))
    }

    @Test fun narrationDuringTaskIsCutAndTaskCancelled() {
        val m = DuplexMachine()
        m.taskRunning(true); m.assistantSpeaking(true)
        assertEquals(E.DUCK, m.onset(0))
        assertEquals(E.STOP_TTS, m.confirmed(200))
        assertEquals(E.CANCEL_TASK_AND_ROUTE, m.captured(voicedMs = 600, taskActive = true))
    }

    @Test fun coughCancelsOnsetAndRestoresVoice() {
        val m = DuplexMachine()
        m.assistantSpeaking(true)
        assertEquals(E.DUCK, m.onset(0))
        assertEquals(E.UNDUCK, m.cancelOnset())
        assertEquals(S.SPEAKING, m.state)
    }

    @Test fun tooShortCaptureIsDropped() {
        val m = DuplexMachine()
        m.taskRunning(true)
        m.onset(0); m.confirmed(250)
        // وسط کار بی‌صدا، ۳۰۰ میلی‌ثانیه برای لغو کار کافی نیست
        assertEquals(E.DROP, m.captured(voicedMs = 300, taskActive = true))
        assertEquals(S.WORKING, m.state)
        val n = DuplexMachine()
        n.assistantSpeaking(true); n.onset(0); n.confirmed(200)
        assertEquals(E.ROUTE, n.captured(voicedMs = DuplexPolicy.MIN_VOICED_SPEAKING_MS, taskActive = false))
    }

    @Test fun eventsOutOfOrderAreIgnored() {
        val m = DuplexMachine()
        assertEquals(E.NONE, m.onset(0))          // ولورا ساکت و کاری نیست
        assertEquals(E.NONE, m.captured(1000, false))
        m.assistantSpeaking(true); m.onset(0); m.confirmed(100)
        assertEquals(E.NONE, m.confirmed(200))    // تأیید دوباره
        m.reset()
        assertEquals(S.IDLE, m.state)
    }

    @Test fun policyDefaultsAndToggle() {
        assertTrue(DuplexPolicy.enabled(fullDuplex = true, bargeIn = "on", headphones = false))
        assertFalse(DuplexPolicy.enabled(fullDuplex = false, bargeIn = "on", headphones = true))
        assertFalse(DuplexPolicy.enabled(fullDuplex = true, bargeIn = "off", headphones = true))
        assertTrue(DuplexPolicy.enabled(fullDuplex = true, bargeIn = "auto", headphones = true))
        assertFalse(DuplexPolicy.enabled(fullDuplex = true, bargeIn = "auto", headphones = false))
    }

    @Test fun micOpenWhileSpeakingAndWorking() {
        val base = DuplexPolicy.Snapshot(sessionActive = true, assistantSpeaking = true, taskRunning = false)
        assertTrue(DuplexPolicy.shouldListen(base))
        assertTrue(DuplexPolicy.shouldListen(base.copy(assistantSpeaking = false, taskRunning = true)))
        assertFalse(DuplexPolicy.shouldListen(base.copy(assistantSpeaking = false)))
        assertFalse(DuplexPolicy.shouldListen(base.copy(sessionActive = false)))
        assertFalse(DuplexPolicy.shouldListen(base.copy(inCall = true)))
        assertFalse(DuplexPolicy.shouldListen(base.copy(callPlaced = true)))
        // تأیید بله/نه میکروفون را جدا لازم دارد
        assertFalse(DuplexPolicy.shouldListen(base.copy(exclusiveCapture = true)))
    }

    @Test fun unreferencedMusicKeepsMicClosedDuringSilentTask() {
        val working = DuplexPolicy.Snapshot(sessionActive = true, assistantSpeaking = false, taskRunning = true)
        assertFalse(DuplexPolicy.shouldListen(working.copy(otherPlayback = true)))
        assertFalse(DuplexPolicy.shouldListen(working.copy(ownPlayerPlaying = true, ownRefLive = false)))
        assertTrue(DuplexPolicy.shouldListen(working.copy(ownPlayerPlaying = true, ownRefLive = true)))
        assertFalse(DuplexPolicy.shouldListen(working.copy(mediaStarted = true)))
        // وقتی ولورا حرف می‌زند هنوز می‌شود قطعش کرد (مرجع TTS داریم)
        assertTrue(DuplexPolicy.shouldListen(working.copy(otherPlayback = true, assistantSpeaking = true)))
    }

    /** VAD با پارامترهای گفت‌وگوی هم‌زمان: پژواک صدای خود ولورا قطعش نمی‌کند، حرف کاربر در ~۲۰۰-۲۶۰ میلی‌ثانیه */
    @Test fun ownVoiceDoesNotTriggerButUserCutsWithin300ms() {
        val g = DuplexPolicy.gate(haveRef = true, onSpeaker = true, platformAec = true)
        assertEquals(200, g.needMs)
        val det = OwnVoiceGate(needMs = g.needMs, onsetMs = g.onsetMs, echoMargin = g.echoMargin, strictWhenNoRef = g.strictWhenNoRef)
        val ref = 4000.0
        // ۳ ثانیه فقط صدای خود ولورا (پژواک باقی‌مانده‌ی بعد از AEC با نوسان)
        repeat(150) { i ->
            val echo = ref * (0.35 + 0.1 * kotlin.math.sin(i / 3.0))
            assertFalse("self-trigger at frame $i", det.feed(echo, ref) == OwnVoiceGate.Event.CONFIRMED)
        }
        // کاربر حرف می‌زند (بلندتر از پژواک)
        var confirmedAt = -1
        for (k in 1..30) if (det.feed(ref * 0.4 + 6000.0, ref) == OwnVoiceGate.Event.CONFIRMED) { confirmedAt = k * 20; break }
        assertTrue("confirmed at $confirmedAt ms", confirmedAt in 180..300)
    }

    @Test fun stricterWithoutReferenceOnSpeaker() {
        val noRef = DuplexPolicy.gate(haveRef = false, onSpeaker = true, platformAec = false)
        val ref = DuplexPolicy.gate(haveRef = true, onSpeaker = true, platformAec = false)
        val phones = DuplexPolicy.gate(haveRef = false, onSpeaker = false, platformAec = false)
        assertTrue(noRef.needMs > ref.needMs)
        assertTrue(noRef.echoMargin >= ref.echoMargin)
        assertTrue(phones.needMs < ref.needMs)
        assertFalse(phones.strictWhenNoRef)
    }

    @Test fun interruptedTaskNoteMentionsRequest() {
        val n = DuplexNote.interruptedTask("به علی پیام بده")
        assertTrue(n.contains("به علی پیام بده"))
        assertTrue(n.contains("متوقف"))
    }
}
