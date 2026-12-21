package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test
import ir.dastyar.agent.CloudWins.D

class Policy23219Test {
    private data class Row(
        val name: String,
        val cloudDone: Boolean, val cloudOk: Boolean, val cloud: String?,
        val live: CloudWins.Alt?, val onDevice: CloudWins.Alt?,
        val verifyWake: Boolean, val dirty: Boolean,
        val want: CloudWins.D,
    )

    private val W = "سارا"   // any user-configured name (never the app's default name hardcoded in the rule)
    private fun live(t: String?, final: Boolean = true) = CloudWins.Alt(t, final)
    private fun dev(t: String?, confident: Boolean = true) = CloudWins.Alt(t, true, confident)

    /** §100 table: (cloud state, live text, on-device text, wake check, contaminated) → whose text is the turn's text */
    @Test fun cloudWinsTable() {
        val rows = listOf(
            // run 50882550865 API 30: live final «تا چندی» for «ساعت چنده؟» — cloud must not be cancelled
            Row("short wrong live, cloud pending", false, false, null, live("تا چندی"), null, false, false, D.WAIT_CLOUD),
            Row("long safe live, cloud pending", false, false, null, live("امروز هوای تهران چطوره به نظرت"), null, false, false, D.WAIT_CLOUD),
            Row("name only live, cloud pending", false, false, null, live(W), null, false, false, D.WAIT_CLOUD),
            Row("on-device confident, cloud pending", false, false, null, null, dev("امروز هوا چطوره"), false, false, D.WAIT_CLOUD),
            Row("cloud differs from live → cloud", true, true, "ساعت چنده؟", live("تا چندی"), null, false, false, D.USE_CLOUD),
            Row("cloud equals live", true, true, "ساعت چنده؟", live("ساعت چنده"), null, false, false, D.USE_CLOUD),
            Row("cloud empty, live has text → cloud (empty)", true, true, "", live("امروز هوای تهران چطوره"), null, false, false, D.USE_CLOUD),
            Row("cloud ok, no live", true, true, "یه آهنگ بذار", null, null, false, false, D.USE_CLOUD),
            Row("cloud ok on a wake turn", true, true, "$W ساعت چنده", null, null, true, false, D.USE_CLOUD),
            // cloud failed: fallback only when final, safe and not short
            Row("cloud failed, short live (2 words)", true, false, null, live("تا چندی"), null, false, false, D.NONE),
            Row("cloud failed, short live «ساعت چنده»", true, false, null, live("ساعت چنده"), null, false, false, D.NONE),
            Row("cloud failed, 3-word safe live", true, false, null, live("امروز هوا چطوره"), null, false, false, D.USE_LIVE),
            Row("cloud failed, live not final", true, false, null, live("امروز هوا چطوره", final = false), null, false, false, D.NONE),
            Row("cloud failed, live needs exact names", true, false, null, live("به مامان زنگ بزن لطفا"), null, false, false, D.NONE),
            Row("cloud failed, live has a digit", true, false, null, live("ساعت ۷ بیدارم کن لطفا"), null, false, false, D.NONE),
            Row("cloud failed, live has latin", true, false, null, live("اپ youtube رو باز کن"), null, false, false, D.NONE),
            Row("cloud failed, contaminated audio", true, false, null, live("امروز هوا چطوره"), null, false, true, D.NONE),
            Row("cloud failed, wake check turn", true, false, null, live("$W امروز هوا چطوره"), null, true, false, D.NONE),
            Row("cloud failed, name only live → «بله؟»", true, false, null, live(W), null, false, false, D.USE_LIVE),
            Row("cloud failed, name + 2 words is short", true, false, null, live("$W ساعت چنده"), null, false, false, D.NONE),
            Row("cloud failed, no live, confident on-device", true, false, null, null, dev("امروز هوا چطوره"), false, false, D.USE_ON_DEVICE),
            Row("cloud failed, short live, long on-device", true, false, null, live("تا چندی"), dev("امروز هوا چطوره"), false, false, D.USE_ON_DEVICE),
            Row("cloud failed, unsure on-device", true, false, null, null, dev("امروز هوا چطوره", confident = false), false, false, D.NONE),
            Row("cloud failed, short on-device", true, false, null, null, dev("تا چندی"), false, false, D.NONE),
            Row("cloud failed, nothing else", true, false, null, null, null, false, false, D.NONE),
            Row("cloud failed, blank live", true, false, null, live(""), null, false, false, D.NONE),
        )
        for (r in rows) {
            val (d, why) = CloudWins.decide(r.cloudDone, r.cloudOk, r.cloud, r.live, r.onDevice, r.verifyWake, r.dirty, W)
            assertEquals("${r.name} ($why)", r.want, d)
        }
    }

    @Test fun differenceIsNamed() {
        assertEquals("cloud differs from live → cloud wins",
            CloudWins.decide(true, true, "ساعت چنده؟", CloudWins.Alt("تا چندی", true), null, false, false, W).second)
        assertEquals("cloud = live", CloudWins.decide(true, true, "ساعت چنده؟", CloudWins.Alt("ساعت چنده", true), null, false, false, W).second)
    }

    @Test fun wordCount() {
        val rows = listOf("" to 0, "تا چندی" to 2, " ساعت  چنده ؟ " to 2, "می‌خوام بدونم ساعت چنده" to 4, "؟ !" to 0)
        for ((t, n) in rows) assertEquals(t, n, CloudWins.words(t))
    }
}
