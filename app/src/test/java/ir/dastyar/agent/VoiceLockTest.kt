package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.16 «صدای یکدست»: در یک گفت‌وگو موتور فقط یک‌بار پایین می‌رود و هرگز برنمی‌گردد. */
class VoiceLockTest {
    private var t = 0L
    private fun lock() = VoiceLock(now = { t }, cooldownMs = 180_000)

    @Test fun primaryWhenNothingFailed() {
        val l = lock(); l.begin()
        repeat(20) { assertEquals("live", l.current("live")) }
    }

    @Test fun liveFailureLocksEdgeForWholeSession_evenHoursLater() {
        val l = lock(); l.begin()
        assertEquals("edge", l.failed("live"))
        t += 3 * 3600_000L
        repeat(10) { assertEquals("edge", l.current("live")) }
    }

    /** ریشه‌ی باقی‌مانده: Edge شکست + گوشی بی‌فارسی ← قبلاً قفل نمی‌شد و جمله‌ها بین Edge و گوشی رفت‌وبرگشت می‌کردند. */
    @Test fun edgeFailureAlwaysLocksSystem_noAlternation() {
        val l = lock(); l.begin()
        l.failed("live")
        assertEquals("system", l.failed("edge"))
        val seq = (1..10).map { l.current("live") }
        assertTrue(seq.all { it == "system" })
    }

    @Test fun neverGoesBackUpward() {
        val l = lock(); l.begin()
        l.failed("live"); l.failed("edge")
        // یک شکست «دیرهنگام» Live (مثلاً جمله‌ی قبلی که دیر خطا داد) نباید دوباره Edge را قفل کند
        assertEquals("system", l.failed("live"))
        assertEquals("system", l.current("live"))
    }

    @Test fun nestedTaskInsideConversationKeepsLock() {
        val l = lock()
        assertTrue(l.begin())        // گفت‌وگو
        assertFalse(l.begin())       // کار داخل گفت‌وگو
        l.failed("live")
        assertFalse(l.end())         // پایان کار: هنوز داخل گفت‌وگو
        assertTrue(l.inSession)
        t += 10 * 60_000
        assertEquals("edge", l.current("live"))
        assertTrue(l.end())
        assertFalse(l.inSession)
    }

    @Test fun nextConversationStartsOnFallbackWithinCooldown_thenWholeSession() {
        val l = lock(); l.begin(); l.failed("live"); l.end()
        t += 60_000                  // یک دقیقه بعد گفت‌وگوی تازه
        l.begin()
        t += 30 * 60_000             // حتی اگر طول بکشد، وسطش به Live برنمی‌گردد
        assertEquals("edge", l.current("live"))
        l.end()
    }

    @Test fun afterCooldownNewConversationTriesPrimaryAgain() {
        val l = lock(); l.begin(); l.failed("live"); l.end()
        t += 4 * 60_000
        l.begin()
        assertEquals("live", l.current("live"))
    }

    @Test fun outsideSessionCooldownOnly() {
        val l = lock()
        assertEquals("edge", l.failed("live"))
        assertEquals("edge", l.current("live"))
        t += 181_000
        assertEquals("live", l.current("live"))
    }

    @Test fun userChoseEdge_liveFallbackIgnored() {
        val l = lock(); l.begin()
        assertEquals("edge", l.current("edge"))
        l.failed("edge")
        assertEquals("system", l.current("edge"))
    }

    @Test fun nothingBelowSystem() { assertNull(VoiceLock.next("system")) }

    @Test fun unbalancedEndIsHarmless() { val l = lock(); assertFalse(l.end()); assertFalse(l.inSession) }
}
