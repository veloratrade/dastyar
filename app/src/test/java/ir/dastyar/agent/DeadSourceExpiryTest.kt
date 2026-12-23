package ir.dastyar.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class DeadSourceExpiryTest {
    private val VR = MicPolicy.VOICE_RECOGNITION
    private val MIC = MicPolicy.MIC
    private val VC = MicPolicy.VOICE_COMMUNICATION
    private val TTL = DeadSourceExpiry.TTL_MS

    @After fun reset() {
        MicPolicy.resetMemory()
        MicPolicy.clock = { android.os.SystemClock.elapsedRealtime() }
        MicPolicy.expiryLog = { }
    }

    /** §108: the one decision point */
    @Test fun expiredTable() {
        data class Row(val name: String, val marked: Long, val now: Long, val want: Boolean)
        val rows = listOf(
            Row("just marked", 1_000, 1_000, false),
            Row("one ms before ttl", 0, TTL - 1, false),
            Row("exactly ttl", 0, TTL, true),
            Row("run 51079657034 API 30: marked at 176 s, used at 1653 s", 176_000, 1_653_000, true),
            Row("same conversation (30 s later)", 1_653_000, 1_683_000, false),
            Row("clock went backwards", 5_000, 4_000, true),
        )
        for (r in rows) assertEquals(r.name, r.want, DeadSourceExpiry.expired(r.marked, r.now))
    }

    /** §108 through MicPolicy: an expired mark is dropped, logged once, and the source is back in its rule order */
    @Test fun orderAndLogTable() {
        data class Row(val name: String, val marks: List<Pair<Int, Long>>, val now: Long, val wantOrder: List<Int>, val wantDead: List<Int>, val wantLogs: Int)
        val base = listOf(VR, MIC, VC)
        val rows = listOf(
            Row("fresh marks keep the §107 reorder", listOf(VR to 0L, MIC to 0L), 60_000, listOf(VC, VR, MIC), listOf(VR, MIC), 0),
            Row("both expired → rule order, two log lines", listOf(VR to 0L, MIC to 0L), TTL, base, emptyList(), 2),
            Row("one expired, one fresh", listOf(VR to 0L, MIC to TTL - 1_000), TTL + 1, listOf(VR, VC, MIC), listOf(MIC), 1),
            Row("re-mark refreshes the time", listOf(VR to 0L, VR to TTL - 10), TTL + 5, listOf(MIC, VC, VR), listOf(VR), 0),
            Row("nothing marked", emptyList(), 10, base, emptyList(), 0),
        )
        for (r in rows) {
            MicPolicy.resetMemory()
            val logs = ArrayList<String>()
            MicPolicy.expiryLog = { logs.add(it) }
            for ((src, at) in r.marks) { MicPolicy.clock = { at }; MicPolicy.markDead(src) }
            MicPolicy.clock = { r.now }
            assertEquals(r.name, r.wantOrder, MicPolicy.ordered(base))
            assertEquals(r.name, r.wantDead, MicPolicy.deadList())
            assertEquals(r.name, r.wantLogs, logs.size)
            for (l in logs) assertEquals(r.name, true, l.startsWith("dead-source mark expired (§108): "))
        }
    }

    @Test fun lineTable() {
        data class Row(val src: String, val age: Long, val want: String)
        val rows = listOf(
            Row("MIC", 1_477_000, "dead-source mark expired (§108): MIC after 1477s (ttl 300s) → back in its rule order, will be retried"),
            Row("VOICE_RECOGNITION", 300_000, "dead-source mark expired (§108): VOICE_RECOGNITION after 300s (ttl 300s) → back in its rule order, will be retried"),
        )
        for (r in rows) assertEquals(r.src, r.want, DeadSourceExpiry.line(r.src, r.age))
    }
}
