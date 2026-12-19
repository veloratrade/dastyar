package ir.dastyar.agent.calls.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptRetryTest {
    @Test fun givesUpAfterTwentyConsecutiveFails() {
        assertFalse(AcceptRetry.giveUp(1))
        assertFalse(AcceptRetry.giveUp(19))
        assertTrue(AcceptRetry.giveUp(20))
    }
    @Test fun backoffIsShortAndBounded() {
        assertEquals(50L, AcceptRetry.backoffMs(0))
        assertEquals(50L, AcceptRetry.backoffMs(1))
        assertEquals(500L, AcceptRetry.backoffMs(10))
        assertEquals(1000L, AcceptRetry.backoffMs(100))
        // مجموع مکث تا رها کردن زیر ۱۲ ثانیه
        assertTrue((1 until AcceptRetry.MAX_FAILS).sumOf { AcceptRetry.backoffMs(it) } < 12_000)
    }
}
