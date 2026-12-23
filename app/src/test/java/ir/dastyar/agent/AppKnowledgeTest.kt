package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.41 §136: app knowledge — merge / correct / outcome / version / evict / privacy / file — table tests. */
class AppKnowledgeTest {
    private val K = AppKnowledge
    private val cap = "com.lemon.lvoverseas"
    private fun learn(s: AppKnowledge.Store, key: String, text: String, day: Int = 100, vc: Long = 10, kind: AppKnowledge.Kind = AppKnowledge.Kind.RECIPE, user: List<String> = emptyList()) =
        K.learn(s, cap, "CapCut", "12.$vc", vc, kind, key, text, day, user)

    @Test fun mergeTable() {
        var s = AppKnowledge.Store()
        data class Step(val key: String, val text: String, val want: AppKnowledge.Outcome, val entries: Int)
        listOf(
            Step("export", "Export top right, then wait for Saved", AppKnowledge.Outcome.ADDED, 1),
            Step("Export ", "Export top right,  then wait for Saved", AppKnowledge.Outcome.CONFIRMED, 1),   // same key/text after normalising
            Step("add music", "Audio → Sounds → search → +", AppKnowledge.Outcome.ADDED, 2),
            Step("export", "Export button moved: tap the arrow, then Export", AppKnowledge.Outcome.CORRECTED, 2),
            Step("", "x", AppKnowledge.Outcome.REFUSED, 2),
        ).forEach { st ->
            val r = learn(s, st.key, st.text)
            assertEquals(st.toString(), st.want, r.outcome)
            s = r.store
            assertEquals(st.toString(), st.entries, s.apps[cap]?.entries?.size ?: 0)
        }
        assertEquals("Export button moved: tap the arrow, then Export", s.apps[cap]!!.entries.first { it.key == "export" }.text)
    }

    @Test fun correctionResetsCountsAndOutcomeCounts() {
        var s = learn(AppKnowledge.Store(), "export", "old way").store
        s = K.outcome(s, cap, setOf("recipe:export"), true, 101)
        s = K.outcome(s, cap, setOf("recipe:export"), true, 102)
        assertEquals(2, s.apps[cap]!!.entries[0].ok)
        s = learn(s, "export", "new way", day = 103).store
        val e = s.apps[cap]!!.entries[0]
        assertEquals(0, e.ok); assertEquals(0, e.fail); assertEquals("new way", e.text); assertEquals(100, e.firstDay); assertEquals(103, e.lastDay)
    }

    @Test fun wrongKnowledgeIsDropped() {
        data class C(val oks: Int, val fails: Int, val kept: Boolean)
        listOf(C(0, 1, true), C(0, 2, false), C(3, 2, true), C(1, 2, false), C(2, 3, false)).forEach { c ->
            var s = learn(AppKnowledge.Store(), "export", "way").store
            repeat(c.oks) { s = K.outcome(s, cap, setOf("recipe:export"), true, 101) }
            repeat(c.fails) { s = K.wrong(s, cap, null, "export", null, 102).store }
            assertEquals(c.toString(), c.kept, s.apps[cap]!!.entries.any { it.key == "export" })
        }
        // wrong with a fix replaces the text (counts reset), an unknown key is refused
        var s = learn(AppKnowledge.Store(), "export", "way").store
        s = K.wrong(s, cap, AppKnowledge.Kind.RECIPE, "export", "better way", 103).store
        assertEquals("better way", s.apps[cap]!!.entries[0].text)
        assertEquals(AppKnowledge.Outcome.REFUSED, K.wrong(s, cap, null, "nope", null, 103).outcome)
        assertEquals(AppKnowledge.Outcome.REFUSED, K.wrong(s, "other.pkg", null, "export", null, 103).outcome)
    }

    @Test fun failedTaskCountsAgainstWhatItLearned() {
        var s = learn(AppKnowledge.Store(), "export", "way").store
        s = learn(s, "music", "Audio → Sounds").store
        s = K.outcome(s, cap, setOf("recipe:export"), false, 101)
        val e = s.apps[cap]!!.entries.associateBy { it.key }
        assertEquals(1, e["export"]!!.fail); assertEquals(0, e["music"]!!.fail)
        assertEquals(s, K.outcome(s, cap, emptySet(), true, 101))
        assertEquals(s, K.outcome(s, "unknown.pkg", setOf("recipe:export"), true, 101))
    }

    @Test fun versionChangeKeepsKnowledgeButMarksIt() {
        var s = learn(AppKnowledge.Store(), "export", "way", vc = 10).store
        s = K.seen(s, cap, "CapCut", "13.0", 11, 120)
        val (block, shown) = K.block(s, cap, 120)
        assertTrue(block, block.contains("نسخه‌ی قبلی"))
        assertEquals(listOf("recipe:export"), shown)
        assertTrue(K.score(s.apps[cap]!!.entries[0], 120, 11) < K.score(s.apps[cap]!!.entries[0], 120, 10))
        // a verified task on the new version confirms it there
        s = K.outcome(s, cap, setOf("recipe:export"), true, 121)
        assertFalse(K.block(s, cap, 121).first.contains("نسخه‌ی قبلی"))
        // seen() of an app never learned adds nothing
        assertEquals(s, K.seen(s, "new.pkg", "X", "1", 1, 121))
    }

    @Test fun privacyTable() {
        val user = listOf("به علی بگو فردا ساعت هشت میام دنبالت جلوی دانشگاه")
        data class C(val kind: AppKnowledge.Kind, val text: String, val refused: Boolean)
        listOf(
            C(AppKnowledge.Kind.RECIPE, "Export top right, then wait for Saved", false),
            C(AppKnowledge.Kind.RECIPE, "the clock reads 00:03 / 00:14 at the playhead", false),   // short digit runs are UI, not data
            C(AppKnowledge.Kind.RECIPE, "send to ali@example.com", true),
            C(AppKnowledge.Kind.RECIPE, "mention @someone in the caption", true),
            C(AppKnowledge.Kind.RECIPE, "open https://example.com/user/123/profile", true),
            C(AppKnowledge.Kind.RECIPE, "settings at https://example.com", false),
            C(AppKnowledge.Kind.RECIPE, "dial 0912 345 6789", true),
            C(AppKnowledge.Kind.RECIPE, "card ۶۰۳۷۹۹۷۵۹۱", true),
            C(AppKnowledge.Kind.RECIPE, "type فردا ساعت هشت میام دنبالت then send", true),           // the user's own words
            C(AppKnowledge.Kind.RECIPE, "در چت، فیلد پیام پایین است و ارسال سمت راست", false),
            C(AppKnowledge.Kind.CALIBRATION, "spp=-0.006349;b=21", false),
            C(AppKnowledge.Kind.CALIBRATION, "hello", true),
        ).forEach { c -> assertEquals(c.toString(), c.refused, AppKnowledge.Privacy.refuse(c.kind, "k", c.text, user) != null) }
        assertEquals(11, AppKnowledge.Privacy.longestDigitRun("0912 345 6789")); assertEquals(2, AppKnowledge.Privacy.longestDigitRun("00:03 / 00:14"))
        // a refused entry is never stored
        assertEquals(AppKnowledge.Outcome.REFUSED, learn(AppKnowledge.Store(), "x", "dial 0912 345 6789").outcome)
    }

    @Test fun boundsAndEviction() {
        var s = AppKnowledge.Store()
        // more than MAX_ENTRIES for one app: the lowest score goes
        for (i in 0 until AppKnowledge.MAX_ENTRIES + 10) s = learn(s, "k$i", "step $i of the editor", day = 100 + i).store
        assertEquals(AppKnowledge.MAX_ENTRIES, s.apps[cap]!!.entries.size)
        assertFalse("oldest evicted", s.apps[cap]!!.entries.any { it.key == "k0" })
        // more than MAX_APPS apps: the app unused longest goes
        for (i in 0 until AppKnowledge.MAX_APPS + 3) s = K.learn(s, "app.n$i", "A$i", "1", 1, AppKnowledge.Kind.SCREEN, "home", "home screen", 200 + i).store
        assertEquals(AppKnowledge.MAX_APPS, s.apps.size)
        assertTrue(K.toJson(s).length <= AppKnowledge.MAX_BYTES)
        // texts and keys are capped
        val long = learn(AppKnowledge.Store(), "k".repeat(200), "word ".repeat(200)).store.apps[cap]!!.entries[0]
        assertEquals(AppKnowledge.MAX_KEY, long.key.length); assertTrue(long.text.length <= AppKnowledge.MAX_TEXT)
    }

    @Test fun byteCapEvictsLowestScoreFirst() {
        var s = AppKnowledge.Store()
        // 40 apps × 48 entries × ~240 chars ≈ 460 KB raw — far over the cap
        for (a in 0 until 12) for (i in 0 until 30) s = K.learn(s, "app.p$a", "A", "1", 1, AppKnowledge.Kind.RECIPE, "k$i", "x".repeat(200) + " $i", 300 + a).store
        assertTrue(K.toJson(s).length <= AppKnowledge.MAX_BYTES)
    }

    @Test fun blockIsBoundedAndOrderedByScore() {
        var s = AppKnowledge.Store()
        for (i in 0 until 30) s = learn(s, "k$i", "a reasonably long recipe text for step number $i of the export flow").store
        s = K.outcome(s, cap, setOf("recipe:k29"), true, 101)
        val (b, shown) = K.block(s, cap, 101)
        assertTrue(b.length <= AppKnowledge.BLOCK_CHARS)
        assertEquals("recipe:k29", shown.first())
        assertEquals("" to emptyList<String>(), K.block(s, "none.pkg", 101))
        assertTrue(K.show(s, null, 101).contains("CapCut"))
        assertTrue(K.show(AppKnowledge.Store(), null, 101).isNotBlank())
    }

    @Test fun forgetTable() {
        var s = learn(AppKnowledge.Store(), "export", "way").store
        s = learn(s, "music", "Audio").store
        assertEquals(1, K.forget(s, cap, "export").apps[cap]!!.entries.size)
        assertNull(K.forget(s, cap, null).apps[cap])
        assertTrue(K.forget(s, null, null).apps.isEmpty())
    }

    @Test fun jsonRoundTripAndBrokenFile() {
        var s = learn(AppKnowledge.Store(), "export", "Export → Saved").store
        s = K.learn(s, cap, "CapCut", "12.10", 10, AppKnowledge.Kind.CALIBRATION, "timeline", "spp=-0.0125;b=20", 100, source = "auto").store
        assertEquals(s, K.fromJson(K.toJson(s)))
        assertTrue(K.fromJson("{broken").apps.isEmpty()); assertTrue(K.fromJson(null).apps.isEmpty())
        assertEquals(1, K.fromJson("""{"v":1,"apps":{"a.b":{"label":"x","vc":1,"e":[{"k":"nope","key":"k","t":"t"},{"k":"recipe","key":"k","t":"t"}]}}}""").apps["a.b"]!!.entries.size)
        val dir = java.nio.file.Files.createTempDirectory("ak").toFile()
        val f = AppKnowledgeFile(java.io.File(dir, "app_knowledge.json"))
        assertTrue(f.load().apps.isEmpty())
        assertTrue(f.save(s)); assertEquals(s, f.load())
        assertFalse(java.io.File(dir, "app_knowledge.json.tmp").exists())
    }
}
