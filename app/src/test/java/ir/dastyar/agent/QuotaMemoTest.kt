package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۴ — یادداشت روزانه‌ی «سهمیه تمام شد» تا مدل تمام‌شده تا نیمه‌شب PT دوباره امتحان نشود */
class QuotaMemoTest {
    private val day = "2026-12-18"

    @Test fun secondQuotaHitSameDayMeansExhausted() {
        val (j1, n1) = ModelQuota.noteQuotaHit(null, "gemini-4-helium", day)
        assertEquals(1, n1); assertFalse(ModelQuota.exhaustedAfterHits(n1))
        val (j2, n2) = ModelQuota.noteQuotaHit(j1, "gemini-4-helium", day)
        assertEquals(2, n2); assertTrue(ModelQuota.exhaustedAfterHits(n2))
        // مدل دیگر جدا شمرده می‌شود
        assertEquals(1, ModelQuota.noteQuotaHit(j2, "gemini-3.5-flash-lite", day).second)
    }

    @Test fun hitsResetOnNewPacificDay() {
        val (j, _) = ModelQuota.noteQuotaHit(ModelQuota.noteQuotaHit(null, "m", day).first, "m", day)
        assertEquals(1, ModelQuota.noteQuotaHit(j, "m", "2026-12-19").second)
    }

    @Test fun exhaustedMemoSkipsModelUntilReset() {
        val memo = ModelQuota.markExhausted(null, "gemini-4-helium", day)
        val chain = ModelQuota.taskChain("gemini-4-helium")
        assertEquals("gemini-3.5-flash-lite", ModelQuota.available(chain, ModelQuota.exhausted(memo, day)).first())
        // روز بعد (PT) دوباره اول همان مدل
        assertEquals("gemini-4-helium", ModelQuota.available(chain, ModelQuota.exhausted(memo, "2026-12-19")).first())
    }

    @Test fun dailyMarkersRecognized() {
        assertEquals(ModelQuota.Skip.DAY, ModelQuota.skipFor(429, "Quota exceeded: requests per day limit", false)!!.first)
        assertEquals(ModelQuota.Skip.DAY, ModelQuota.skipFor(429, "daily limit reached", false)!!.first)
        assertEquals(ModelQuota.Skip.COOLDOWN, ModelQuota.skipFor(429, "RESOURCE_EXHAUSTED", false)!!.first)
        assertTrue(ModelQuota.isPerMinute("GenerateRequestsPerMinutePerProjectPerModel"))
    }

    @Test fun pacificDayBoundary() {
        // 2026-12-19 07:59 UTC = 23:59 PST روز ۱۸؛ 08:00 UTC = روز ۱۹
        assertEquals("2026-12-18", ModelQuota.pacificDay(java.time.Instant.parse("2026-12-19T07:59:00Z").toEpochMilli()))
        assertEquals("2026-12-19", ModelQuota.pacificDay(java.time.Instant.parse("2026-12-19T08:00:00Z").toEpochMilli()))
    }
}
