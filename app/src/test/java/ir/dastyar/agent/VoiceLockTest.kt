package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * صدای یکدست: موتور گفتار Live است و تنها پشتیبان، صدای آفلاین گوشی.
 * در یک گفت‌وگو موتور فقط یک‌بار پایین می‌رود و برنمی‌گردد؛ گفت‌وگوی بعد دوباره از Live.
 */
class VoiceLockTest {
    private var t = 0L
    private fun lock() = VoiceLock(now = { t }, cooldownMs = 180_000)

    @Test fun primaryWhenNothingFailed() {
        val l = lock(); l.begin()
        repeat(20) { assertEquals("live", l.current("live")) }
    }

    @Test fun chainIsLiveThenSystemOnly() {
        assertEquals("system", VoiceLock.next("live"))
        assertNull(VoiceLock.next("system"))
        // موتورهای حذف‌شده دیگر زنجیره‌ای ندارند (به صدای گوشی، نه به گوینده‌ی دیگر)
        assertNull(VoiceLock.next("edge"))
        assertNull(VoiceLock.next("gemini"))
    }

    @Test fun speechEngineIsAlwaysLive_migration() {
        listOf("edge", "gemini", "live", "system", "", null).forEach { assertEquals("live", VoiceLock.speechEngine(it)) }
    }

    @Test fun liveFailureLocksSystemForWholeSession_evenHoursLater() {
        val l = lock(); l.begin()
        assertEquals("system", l.failed("live"))
        t += 3 * 3600_000L
        repeat(10) { assertEquals("system", l.current("live")) }
    }

    @Test fun neverGoesBackUpward_noAlternation() {
        val l = lock(); l.begin()
        l.failed("live")
        // یک شکست «دیرهنگام» Live (جمله‌ی قبلی که دیر خطا داد) چیزی را عوض نمی‌کند
        assertEquals("system", l.failed("live"))
        val seq = (1..10).map { l.current("live") }
        assertTrue(seq.all { it == "system" })
    }

    @Test fun nestedTaskInsideConversationKeepsLock() {
        val l = lock()
        assertTrue(l.begin())        // گفت‌وگو
        assertFalse(l.begin())       // کار داخل گفت‌وگو
        l.failed("live")
        assertFalse(l.end())         // پایان کار: هنوز داخل گفت‌وگو
        assertTrue(l.inSession)
        t += 10 * 60_000
        assertEquals("system", l.current("live"))
        assertTrue(l.end())
        assertFalse(l.inSession)
    }

    /** گفت‌وگوی بعدی (حتی یک دقیقه بعد) دوباره با Live شروع می‌شود؛ صدای گوشی فقط آخرین چاره‌ی همان گفت‌وگو بود. */
    @Test fun nextConversationRetriesLive() {
        val l = lock(); l.begin(); l.failed("live"); l.end()
        t += 60_000
        l.begin()
        assertEquals("live", l.current("live"))
        l.end()
    }

    @Test fun outsideSessionCooldownOnly() {
        val l = lock()
        assertEquals("system", l.failed("live"))
        assertEquals("system", l.current("live"))
        t += 181_000
        assertEquals("live", l.current("live"))
    }

    @Test fun nothingBelowSystem() { assertNull(VoiceLock.next("system")) }

    @Test fun unbalancedEndIsHarmless() { val l = lock(); assertFalse(l.end()); assertFalse(l.inSession) }
}
