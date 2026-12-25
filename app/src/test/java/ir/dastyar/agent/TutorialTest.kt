package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.46 §145: a tutorial becomes one learned WORKFLOW of the app (§136) and is replayed step by step against the screen. */
class TutorialTest {
    private val answer = """Here are the steps:
```json
{"app":"CapCut","goal":"افکت روی ضرب","steps":[
 {"do":"tap","target":"New project"},
 {"do":"choose","target":"Videos","value":"3 clips"},
 {"do":"tap","target":"Audio"},
 {"do":"tap","target":"Extract"},
 {"do":"set_value","target":"timeline","value":"0:01.5"},
 {"do":"tap","target":"Split"},
 {"do":"tap","target":"Effects","value":"Halo Blur"},
 {"do":"zoom","target":"Filters","value":"Tropical Hues"},
 {"do":"wait","target":"","value":"export done"},
 {"do":"tap","target":"call me 0912 345 6789"},
 {"do":"tap","target":"","value":""}
]}
```"""

    @Test fun sourceKinds() {
        assertEquals(Tutorial.Source.YOUTUBE, Tutorial.sourceOf("https://www.youtube.com/watch?v=abc"))
        assertEquals(Tutorial.Source.YOUTUBE, Tutorial.sourceOf("https://youtu.be/abc"))
        assertEquals(Tutorial.Source.YOUTUBE, Tutorial.sourceOf("https://youtube.com/shorts/abc"))
        assertEquals(Tutorial.Source.WEB, Tutorial.sourceOf("https://example.com/capcut-beat-sync-guide"))
        assertEquals(Tutorial.Source.FILE, Tutorial.sourceOf("f12"))
        assertEquals(Tutorial.Source.PAGE, Tutorial.sourceOf("page"))
        assertEquals(Tutorial.Source.PAGE, Tutorial.sourceOf(""))
        assertNull(Tutorial.sourceOf("capcut tutorial"))
    }

    @Test fun pageTextWithoutMarkup() {
        val t = Tutorial.htmlText("<html><head><title>x</title><script>var a=1;</script></head><body><h1>Beat sync</h1><p>Tap <b>Audio</b> &amp; then Extract</p><style>p{}</style><li>Split</li></body></html>")
        assertTrue(t.contains("Beat sync")); assertTrue(t.contains("Tap Audio & then Extract")); assertTrue(t.contains("Split"))
        assertFalse(t.contains("var a")); assertFalse(t.contains("<")); assertFalse(t.contains("p{}"))
        assertEquals(10, Tutorial.htmlText("<p>" + "a".repeat(50) + "</p>", 10).length)
    }

    @Test fun promptAsksForUiStepsOnly() {
        val p = Tutorial.prompt("CapCut", "beat edit")
        assertTrue(p.contains("CapCut") && p.contains("JSON") && p.contains("never names"))
    }

    @Test fun parseIsLenientAndClean() {
        val l = Tutorial.parse(answer)!!
        assertEquals("CapCut", l.app); assertEquals("افکت روی ضرب", l.goal)
        assertEquals(9, l.steps.size)                                       // the phone-number step and the empty step are gone
        assertEquals("other", l.steps[7].act)                               // unknown act ⇒ other
        assertEquals(Tutorial.Step("set_value", "timeline", "0:01.5"), l.steps[4])
        assertTrue(l.steps.none { AppKnowledge.Privacy.longestDigitRun(it.target + it.value) >= 5 })
        assertNull(Tutorial.parse("no json here"))
        assertNull(Tutorial.parse("{\"steps\":[]}"))
        assertNull(Tutorial.parse(null))
        assertNull(Tutorial.clean(Tutorial.Step("tap", "mail me a@b.c")))
        assertEquals(Tutorial.Step("tap", "Share", ""), Tutorial.clean(Tutorial.Step("tap", "Share", "https://x.y/z")))
        val many = "{\"steps\":[" + (1..40).joinToString(",") { "{\"do\":\"tap\",\"target\":\"B$it\"}" } + "]}"
        assertEquals(Tutorial.MAX_STEPS, Tutorial.parse(many)!!.steps.size)
    }

    @Test fun storedFormRoundTripsAndFits() {
        val l = Tutorial.parse(answer)!!
        val text = Tutorial.format(l.steps)
        assertTrue(text.length <= AppKnowledge.MAX_WORKFLOW)
        assertEquals(l.steps, Tutorial.stored(text))
        val long = (1..20).map { Tutorial.Step("tap", "A very long button label $it", "value number $it here") }
        val t2 = Tutorial.format(long)
        assertTrue(t2.length <= AppKnowledge.MAX_WORKFLOW)
        assertEquals(long.take(Tutorial.stored(t2).size), Tutorial.stored(t2))   // cut at a whole step, never mid-step
    }

    @Test fun workflowIsStoredInAppKnowledge() {
        val text = Tutorial.format(Tutorial.parse(answer)!!.steps)
        val r = AppKnowledge.learn(AppKnowledge.Store(), "com.lemon.lvoverseas", "CapCut", "12.0", 120, AppKnowledge.Kind.WORKFLOW, "افکت روی ضرب", text, 100,
            listOf("از این آموزش یاد بگیر https://youtu.be/abc"), source = "tutorial")
        assertEquals(AppKnowledge.Outcome.ADDED, r.outcome)
        val e = r.store.apps["com.lemon.lvoverseas"]!!.entries.single()
        assertEquals(AppKnowledge.Kind.WORKFLOW, e.kind); assertEquals(text, e.text); assertEquals("tutorial", e.source)
        // a long tutorial keeps up to MAX_WORKFLOW chars in one entry (a recipe is cut at MAX_TEXT)
        val long = Tutorial.format((1..20).map { Tutorial.Step("tap", "Button label $it", "option $it") })
        assertTrue(long.length > AppKnowledge.MAX_TEXT)
        val rl = AppKnowledge.learn(AppKnowledge.Store(), "com.x.editor", "X", "1", 1, AppKnowledge.Kind.WORKFLOW, "long", long, 100, source = "tutorial")
        assertEquals(long, rl.store.apps["com.x.editor"]!!.entries.single().text)
        val rr = AppKnowledge.learn(AppKnowledge.Store(), "com.x.editor", "X", "1", 1, AppKnowledge.Kind.RECIPE, "long", long, 100)
        assertEquals(AppKnowledge.MAX_TEXT, rr.store.apps["com.x.editor"]!!.entries.single().text.length)
        // survives the file and shows in the prompt block for the app
        val back = AppKnowledge.fromJson(AppKnowledge.toJson(r.store))
        assertEquals(text, back.apps["com.lemon.lvoverseas"]!!.entries.single().text)
        val (block, shown) = AppKnowledge.block(back, "com.lemon.lvoverseas", 100)
        assertTrue(block.contains("روال آموخته") && shown.single() == "workflow:افکت روی ضرب")
        // a replayed workflow that failed twice is dropped like any wrong knowledge
        var s = back
        repeat(2) { s = AppKnowledge.outcome(s, "com.lemon.lvoverseas", listOf("workflow:افکت روی ضرب"), false, 101) }
        assertTrue(s.apps["com.lemon.lvoverseas"]!!.entries.isEmpty())
        assertEquals(AppKnowledge.Kind.WORKFLOW, AppKnowledge.Kind.of("workflow"))
    }

    @Test fun stepsMatchTheScreen() {
        val labels = listOf("Edit", "Audio", "Text", "Effects", "Filters", "Split", "Export 1080p", "New project")
        assertEquals(7, Tutorial.match(Tutorial.Step("tap", "New project"), labels))
        assertEquals(1, Tutorial.match(Tutorial.Step("tap", "audio"), labels))
        assertEquals(6, Tutorial.match(Tutorial.Step("tap", "Export"), labels))
        assertEquals(3, Tutorial.match(Tutorial.Step("tap", "Effect"), labels))
        assertEquals(-1, Tutorial.match(Tutorial.Step("tap", "Extract"), labels))
        assertEquals(-2, Tutorial.match(Tutorial.Step("wait", "", "export done"), labels))
        assertEquals(0, Tutorial.match(Tutorial.Step("tap", "ویرایش"), listOf("ویرایش", "ویرایش متن")))
    }

    @Test fun replayTextAndTheOneQuestion() {
        val steps = listOf(Tutorial.Step("tap", "Audio"), Tutorial.Step("tap", "Extract"), Tutorial.Step("wait", "", "done"))
        val labels = listOf("Edit", "Audio")
        val s1 = Tutorial.stepText("g", steps, 1, labels) { it + 10 }
        assertTrue(s1.contains("مرحله‌ی 1 از 3") && s1.contains("[11]") && s1.contains("n=2"))
        val s2 = Tutorial.stepText("g", steps, 2, labels) { it + 10 }
        assertTrue(s2.startsWith("NOT_ON_SCREEN") && s2.contains("ask_user") && s2.contains(Tutorial.question(steps[1])))
        assertTrue(Tutorial.question(steps[1]).contains("«Extract»"))
        assertTrue(Tutorial.stepText("g", steps, 3, labels) { it }.contains("n=4"))
        assertTrue(Tutorial.stepText("g", steps, 4, labels) { it }.startsWith("DONE"))
        assertNotNull(CapabilityRegistry.get("app_memory")!!.inputs.containsAll(listOf("source", "goal", "n")).takeIf { it })
    }
}
