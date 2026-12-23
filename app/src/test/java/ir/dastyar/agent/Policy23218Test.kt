package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Policy23218Test {
    /** §99 table: (turn running, already replied) → decision */
    @Test fun serviceLossTable() {
        val rows = listOf(
            Triple(true, false, ServiceLoss.D.HONEST_LINE),   // run 50834188818 API 30: cut mid model step
            Triple(true, true, ServiceLoss.D.NONE),           // reply already shown, only speaking/returning was cut
            Triple(false, false, ServiceLoss.D.NONE),         // idle service unbound (uiautomator, settings toggle)
            Triple(false, true, ServiceLoss.D.NONE),
        )
        for ((active, replied, want) in rows) assertEquals("active=$active replied=$replied", want, ServiceLoss.decide(active, replied))
    }

    @Test fun serviceLossTextIsHonestAndNameless() {
        val t = ServiceLoss.TEXT
        assertTrue(t.contains("دوباره"))
        assertFalse("no hardcoded assistant name", t.contains("ولورا") || t.contains(WakeMatcher.DEFAULT_PHRASE))
        assertFalse("never «thinking» narration (§10)", t.contains("فکر"))
    }
}
