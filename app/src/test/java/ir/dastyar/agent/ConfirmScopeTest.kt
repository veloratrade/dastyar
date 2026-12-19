package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmScopeTest {
    private val tg = "org.telegram.messenger"
    @Test fun approvalCoversOnlySameDraft() {
        val s = ConfirmScope(); s.newTask(1)
        s.approve(ConfirmScope.Key(Risk.SEND_MESSAGE, tg, ConfirmScope.draftTarget("فردا میام")))
        assertFalse(s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, tg, ConfirmScope.draftTarget("پول رو بفرست"))))
        assertTrue(s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, tg, ConfirmScope.draftTarget("فردا  میام"))))
        // یک تلاش دوباره‌ی همان ارسال در همان کار دوباره نمی‌پرسد (حداکثر ۲ بار)، بعدش دوباره می‌پرسد
        assertTrue("retry", s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, tg, ConfirmScope.draftTarget("فردا میام"))))
        assertFalse("max uses", s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, tg, ConfirmScope.draftTarget("فردا میام"))))
    }
    @Test fun otherAppOrRiskNotCovered() {
        val s = ConfirmScope(); s.newTask(1)
        val k = ConfirmScope.Key(Risk.SEND_MESSAGE, tg, ConfirmScope.draftTarget("x"))
        s.approve(k)
        assertFalse(s.consume(k.copy(pkg = "com.whatsapp")))
        assertFalse(s.consume(k.copy(risk = Risk.PAYMENT)))
    }
    @Test fun newTaskClears() {
        val s = ConfirmScope(); s.newTask(1)
        val k = ConfirmScope.Key(Risk.CALL, "dialer", "el:call")
        s.approve(k); s.newTask(2)
        assertFalse(s.consume(k))
    }
}
