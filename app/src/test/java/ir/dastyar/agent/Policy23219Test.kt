package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test
import ir.dastyar.agent.CloudWins.D

private typealias Bv19 = BackgroundClose.Voice
private typealias Bn19 = BackgroundRecheck.D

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

    /** §101 table: window score → voice class (reject 0.33, accept 0.45 as in run 50896822417) */
    @Test fun backgroundRecheckVoiceTable() {
        data class R(val score: Double, val ms: Long, val avail: Boolean, val want: BackgroundClose.Voice)
        listOf(
            R(0.17, 3000, true, Bv19.OTHER),        // music_lock1
            R(0.329, 3000, true, Bv19.OTHER),
            R(0.33, 3000, true, Bv19.UNSURE),       // madahi_lock1 first window: was «owner_like» and never checked again
            R(0.44, 3000, true, Bv19.UNSURE),
            R(0.45, 3000, true, Bv19.OWNER_LIKE),
            R(0.85, 3000, true, Bv19.OWNER_LIKE),   // owner's own continuous speech
            R(0.10, 1500, true, Bv19.UNKNOWN),      // window too short
            R(0.10, 3000, false, Bv19.UNKNOWN),     // engine missing
            R(Double.NaN, 3000, true, Bv19.UNKNOWN),
        ).forEach { assertEquals(it.toString(), it.want, BackgroundRecheck.voice(it.score, it.ms, 0.33, 0.45, it.avail)) }
    }

    /** §101 table: (voice, checks done) → next step */
    @Test fun backgroundRecheckNextTable() {
        listOf(
            Triple(Bv19.OTHER, 1, Bn19.CLOSE),
            Triple(Bv19.OTHER, 5, Bn19.CLOSE),
            Triple(Bv19.UNSURE, 1, Bn19.CHECK_AGAIN),
            Triple(Bv19.UNSURE, BackgroundRecheck.MAX_CHECKS - 1, Bn19.CHECK_AGAIN),
            Triple(Bv19.UNSURE, BackgroundRecheck.MAX_CHECKS, Bn19.STOP_CHECKING),   // bounded: never closes on «unsure» alone
            Triple(Bv19.OWNER_LIKE, 1, Bn19.STOP_CHECKING),
            Triple(Bv19.UNKNOWN, 1, Bn19.STOP_CHECKING),                             // never close on a guess (§90)
        ).forEach { (v, n, want) -> assertEquals("$v/$n", want, BackgroundRecheck.next(v, n)) }
    }

    /** §102 table: (cloud, independent texts) → second opinion needed? */
    @Test fun secondOpinionNeededTable() {
        data class R(val name: String, val cloud: String, val others: List<String>, val want: Boolean)
        listOf(
            R("run 50896822417 wake: cloud «صبح‌بخیر», vosk «ساعت چنده»", "$W، صبح‌بخیر.", listOf("ساعت چنده"), true),
            R("cloud = vosk", "$W، ساعت چنده؟", listOf("ساعت چنده"), false),
            R("cloud ≈ live (one letter)", "ساعت چنده؟", listOf("ساعت چند"), false),
            R("cloud differs from live «تا چندی»", "ساعت چنده؟", listOf("تا چندی"), true),
            R("one independent agrees, one not", "ساعت چنده؟", listOf("تا چندی", "ساعت چنده"), false),
            R("no independent text", "ساعت چنده؟", emptyList(), false),
            R("independent too short", "ساعت چنده؟", listOf("تا"), false),
            R("cloud is only the name (name-only rules decide)", W, listOf("ساعت چنده"), false),
        ).forEach { assertEquals(it.name, it.want, SttSecondOpinion.needed(it.cloud, it.others, W)) }
    }

    /** §102 table: (first, second, independent) → whose text */
    @Test fun secondOpinionChooseTable() {
        val K = SttSecondOpinion.D.KEEP_FIRST; val U = SttSecondOpinion.D.USE_SECOND; val A = SttSecondOpinion.D.ASK_AGAIN
        data class R(val name: String, val first: String, val second: String?, val others: List<String>, val want: SttSecondOpinion.D)
        listOf(
            R("second agrees with vosk → second", "$W، صبح‌بخیر.", "$W، ساعت چنده؟", listOf("ساعت چنده"), U),
            R("second agrees with first → first", "$W، صبح‌بخیر.", "$W صبح بخیر", listOf("ساعت چنده"), K),
            R("three different texts → ask again", "$W، صبح‌بخیر.", "$W، شب بخیر", listOf("ساعت چنده"), A),
            R("second empty → ask again", "$W، صبح‌بخیر.", "", listOf("ساعت چنده"), A),
            R("no second model → first (§100)", "$W، صبح‌بخیر.", null, listOf("ساعت چنده"), K),
            R("live «تا چندی», second confirms cloud", "ساعت چنده؟", "ساعت چنده", listOf("تا چندی"), K),
        ).forEach { assertEquals(it.name, it.want, SttSecondOpinion.choose(it.first, it.second, it.others, W).first) }
    }

    @Test fun secondOpinionModelAndSimilarity() {
        assertEquals("b", SttSecondOpinion.pickModel(listOf("a", "b", "c"), "a"))
        assertEquals("a", SttSecondOpinion.pickModel(listOf("a", "b"), "x"))
        assertEquals(null, SttSecondOpinion.pickModel(listOf("a"), "a"))
        assertEquals(1.0, SttSecondOpinion.similarity("ساعتچنده", "ساعتچنده"), 1e-9)
        assertEquals(0.0, SttSecondOpinion.similarity("", "ساعت"), 1e-9)
        assertEquals("ساعتچنده", SttSecondOpinion.key("$W، ساعت چنده؟", W))
    }

    @Test fun askAgainLineIsHonestAndNameless() {
        val (shown, spoken) = TurnFallback.forError(SttSecondOpinion.ERROR, stt = true)
        assertEquals("مطمئن نشدم چی گفتی؛ دوباره بگو.", shown)
        assertEquals(true, Diacritics.problems(spoken).isEmpty())
        assertEquals(false, shown.contains(WakeMatcher.DEFAULT_PHRASE))
    }
}
