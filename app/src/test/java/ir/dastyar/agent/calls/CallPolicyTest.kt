package ir.dastyar.agent.calls

import org.junit.Assert.*
import org.junit.Test

class CallPolicyTest {
    private val disc = CallBridge.disclosureFor("آقای جهان")

    @Test fun onlyUserOrAcceptedModelHangsUp() {
        assertTrue(HangupPolicy.mayHangUp(HangupPolicy.Initiator.USER))
        assertTrue(HangupPolicy.mayHangUp(HangupPolicy.Initiator.MODEL, modelAccepted = true))
        assertFalse(HangupPolicy.mayHangUp(HangupPolicy.Initiator.MODEL, modelAccepted = false))
        for (i in listOf(HangupPolicy.Initiator.ERROR, HangupPolicy.Initiator.TIMEOUT, HangupPolicy.Initiator.REMOTE)) assertFalse(HangupPolicy.mayHangUp(i))
    }

    @Test fun earlyEndCallBecomesHandoverNotHangup() {
        // مدل روی بوق/پیغام اپراتور end_call زد: خط قطع نمی‌شود، تماس دست کاربر
        val b = CallBridge(disc, hasPreciseState = false); b.onOffhook()
        val a = b.onTool("end_call", mapOf("summary" to "x"))
        assertTrue(a.none { it is CallBridge.Action.HangUp })
        assertTrue(a.any { it is CallBridge.Action.Detach })
        assertEquals(CallBridge.Phase.HANDED_OVER, b.phase)
        assertTrue(b.endReason.contains("refused"))
    }

    @Test fun endCallAfterRealConversationHangsUp() {
        val b = CallBridge(disc, false); b.onOffhook(); b.onFarText("الو"); b.onVeloraText(disc); b.onTurnComplete()
        val a = b.onTool("end_call", mapOf("summary" to "جا دارند"))
        assertEquals(HangupPolicy.Initiator.MODEL, (a.first() as CallBridge.Action.HangUp).by)
        assertTrue(b.endReason.contains("MODEL"))
    }

    @Test fun errorsNeverHangUp() {
        val b = CallBridge(disc, true); b.onOffhook(); b.onPreciseState(1)
        val a = b.onFailure("قطع Gemini", "live dropped")
        assertTrue(a.none { it is CallBridge.Action.HangUp })
        assertTrue(a.any { it is CallBridge.Action.Finish && it.handedOver })
        assertTrue(b.endReason.startsWith("detached, call kept: ERROR"))
        assertEquals(HangupPolicy.Initiator.USER, (CallBridge(disc, true).onUserStop().first() as CallBridge.Action.HangUp).by)
    }

    @Test fun noInjectionOnRingbackWithPreciseState() {
        val b = CallBridge(disc, true); b.onOffhook()
        assertFalse(b.mayInject())
        b.onPreciseState(1)
        assertTrue(b.mayInject())
        b.onUserTakeOver()
        assertFalse(b.mayInject())
    }

    @Test fun resumeAfterReconnectDoesNotReintroduce() {
        val b = CallBridge(disc, true); b.onOffhook()
        assertNull(b.resumePrompt())
        b.onPreciseState(1)
        assertTrue(b.resumePrompt()!!.contains(disc))           // هنوز معرفی نکرده
        b.onFarText("الو"); b.onVeloraText(disc); b.onTurnComplete()
        val r = b.resumePrompt()!!
        assertFalse(r.contains("قبل از هر حرف دیگری")); assertTrue(r.contains("دوباره معرفی نکن")); assertTrue(r.contains("الو"))
    }

    @Test fun liveRetryPlan() {
        val m = listOf("gemini-4-live", "gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-latest")
        assertEquals("gemini-4-live" to LiveRetry.PER_MODEL_MS, LiveRetry.plan(m, 0, 0))
        assertEquals("gemini-3.1-flash-live-preview", LiveRetry.plan(m, 1, 6_000)!!.first)
        // زمان باقی‌مانده کمتر از سقف هر مدل: سقف کوتاه‌تر
        assertEquals(3_000L, LiveRetry.plan(m, 2, LiveRetry.TOTAL_MS - 3_000)!!.second)
        // دوباره از اول زنجیره
        assertEquals("gemini-4-live", LiveRetry.plan(m, 3, 9_000)?.first ?: "gemini-4-live")
        assertNull(LiveRetry.plan(m, 1, LiveRetry.TOTAL_MS - 500))
        assertNull(LiveRetry.plan(m, LiveRetry.MAX_ATTEMPTS, 0))
        assertTrue(LiveRetry.PER_MODEL_MS >= 6_000 && LiveRetry.TOTAL_MS >= 10_000)
        assertTrue(LiveRetry.isFatal(403, null)); assertFalse(LiveRetry.isFatal(null, "setup timeout"))
        assertTrue(LiveRetry.userText("setup timeout 6000ms").contains("زمان"))
    }

    @Test fun callEndNeedsBothSourcesQuiet() {
        // حالت صدا چند لحظه از IN_CALL پرید ولی helper می‌گوید ACTIVE: تمام نشده
        val t = CallEndTracker()
        assertFalse(t.onPoll(3, true))
        repeat(10) { assertFalse(t.onPoll(1, false)) }
        // helper می‌گوید قطع و خط هم آزاد: بعد از دو نمونه تمام
        assertFalse(t.onPoll(7, false)); assertTrue(t.onPoll(0, false))
        // بدون وضعیت دقیق: شش نمونه‌ی پشت‌سرهم لازم است
        val u = CallEndTracker()
        assertFalse(u.onPoll(null, true))
        repeat(5) { assertFalse(u.onPoll(null, false)) }
        assertTrue(u.onPoll(null, false))
        val v = CallEndTracker(); v.onPoll(null, true)
        repeat(3) { v.onPoll(null, false) }; v.onPoll(null, true)
        repeat(5) { assertFalse(v.onPoll(null, false)) }
    }

    @Test fun audioStartWaitsForAnswer() {
        assertTrue(AudioStartPolicy.keepTrying(30_000, null))          // هنوز زنگ می‌خورد
        assertFalse(AudioStartPolicy.keepTrying(AudioStartPolicy.MAX_RING_MS + 1, null))
        assertTrue(AudioStartPolicy.keepTrying(40_000, 3_000))
        assertFalse(AudioStartPolicy.keepTrying(40_000, AudioStartPolicy.AFTER_ANSWER_MS + 1))
    }
}
