package ir.dastyar.agent

import ir.dastyar.agent.FinishGate.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

class FinishGateTest {
    @Test fun chatOnlyNeedsNoEvidence() { assertEquals(Verdict.ACCEPT, FinishGate.check(true, "", "", emptyList(), phoneActions = false, rejectedBefore = 0)) }
    @Test fun failureAlwaysAccepted() { assertEquals(Verdict.ACCEPT, FinishGate.check(false, "", "", emptyList(), true, 0)) }
    @Test fun evidenceOnScreen() { assertEquals(Verdict.ACCEPT, FinishGate.check(true, "فردا میام", "[3] Text «فردا میام» {}\n[4] «12:30 ✓✓»", emptyList(), true, 0)) }
    @Test fun noEvidenceRetryThenDowngrade() {
        assertEquals(Verdict.RETRY, FinishGate.check(true, "", "screen", listOf("تپ روی [3] انجام شد."), true, 0))
        assertEquals(Verdict.DOWNGRADE, FinishGate.check(true, "پیام فرستاده شد", "screen", listOf("تپ"), true, 1))
    }
    @Test fun verifiedToolResult() { assertEquals(Verdict.ACCEPT, FinishGate.check(true, "", "", listOf("${FinishGate.VERIFIED} موزیک در حال پخش است."), true, 0, lastActionVerified = true)) }
    @Test fun oldVerifiedDoesNotCoverNewClaim() { assertEquals(Verdict.RETRY, FinishGate.check(true, "", "chat", listOf("${FinishGate.VERIFIED} اپ باز شد", "تپ انجام شد"), true, 0, lastActionVerified = false)) }
    @Test fun playingClaimWithoutVerification() {
        // باگ موزیک: «اپ موزیک باز شد» مدرک پخش نیست
        assertEquals(Verdict.RETRY, FinishGate.check(true, "در حال پخش", "Samsung Music", listOf("NOT_PLAYING: پخش شروع نشد"), true, 0))
    }
}
