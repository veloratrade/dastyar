package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ActionLogTest {
    @Test fun noTypedTextOrScreenTextIsStored() {
        val secret = "رمزم 1234 و پیام خصوصی"
        val outcome = ActionLog.outcomeOf("متن «$secret» در فیلد نوشته شد")
        val l = ActionLog.line(1L, "type_text", "org.telegram.messenger", SafetyGuard.Risk.NONE, outcome)
        assertFalse(l.contains("1234")); assertFalse(l.contains("پیام")); assertFalse(l.contains("رمز"))
        assertEquals("1|type_text|org.telegram.messenger|NONE|ok", l)
    }
    @Test fun sanitizesInjectedFields() {
        val l = ActionLog.line(2L, "tap|evil\nx", "pkg «hello»", SafetyGuard.Risk.SEND_MESSAGE, "ok")
        assertFalse(l.contains("\n")); assertFalse(l.contains("hello»"))
    }
    @Test fun capped() {
        var s = ""; repeat(ActionLog.MAX + 20) { s = ActionLog.append(s, "l$it") }
        assertEquals(ActionLog.MAX, s.split('\n').size)
    }
    @Test fun outcomes() {
        assertEquals("rejected", ActionLog.outcomeOf(ActionExecutorTexts.REJECTED))
        assertEquals("verified", ActionLog.outcomeOf("${FinishGate.VERIFIED} x"))
        assertEquals("error", ActionLog.outcomeOf("خطا: x"))
    }
}
