package ir.dastyar.agent

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.43 §141: which stage-1 wake hits may act before the cloud name check (table tests + the recorded Vosk corpus). */
class Policy23243Test {

    private fun inp(final: Boolean = true, guess: Int = 0, form: WakeTrust.Form? = WakeTrust.Form.SPLIT, before: Int = 0,
                    playback: Boolean = false, quiet: Long? = null, forced: Boolean = false) =
        WakeTrust.In(final, guess, form, before, playback, quiet, forced)

    @Test fun trustTable() {
        data class Row(val name: String, val i: WakeTrust.In, val trusted: Boolean)
        val rows = listOf(
            Row("quiet room, «و لورا» alone, guess #1", inp(), true),
            Row("single-token name", inp(form = WakeTrust.Form.SINGLE, quiet = 4000), true),
            Row("quiet for exactly 1500 ms", inp(quiet = 1500), true),
            Row("partial result", inp(final = false, guess = -1), false),
            Row("energy-forced final", inp(forced = true), false),
            Row("name in guess #2", inp(guess = 1), false),
            Row("fuzzy / variant match", inp(guess = -1), false),
            Row("playback", inp(playback = true), false),
            Row("«ولی و را» = everyday words", inp(form = WakeTrust.Form.SPLIT_EVERYDAY), false),
            Row("a word before the name", inp(before = 1), false),
            Row("speech 600 ms before", inp(quiet = 600), false),
            Row("no match", inp(form = null), false),
        )
        for (r in rows) assertEquals(r.name, r.trusted, WakeTrust.decide(r.i).trusted)
    }

    @Test fun formTable() {
        assertEquals(null, WakeTrust.form(emptyList()))
        assertEquals(WakeTrust.Form.SINGLE, WakeTrust.form(listOf("ولورا")))
        assertEquals(WakeTrust.Form.SPLIT, WakeTrust.form(listOf("و", "لورا")))
        assertEquals(WakeTrust.Form.SPLIT_EVERYDAY, WakeTrust.form(listOf("ولی", "و", "را")))
    }

    @Test fun nameSpanAndIndex() {
        assertEquals(1 to 2, WakeMatcher.nameSpan("داد و لورا رفت", WakeMatcher.DEFAULT_PHRASE))
        assertEquals(listOf("ولی", "و", "را"), WakeMatcher.nameTokens("ولی و را ندیده‌ام", WakeMatcher.DEFAULT_PHRASE))
        assertEquals(null, WakeMatcher.nameSpan("ولی او را ندیدم", WakeMatcher.DEFAULT_PHRASE))
        val alts = listOf("ولی او را ندیده‌ام" to 100.0, "ولی و را ندیده‌ام" to 99.5)
        assertEquals(1, WakeMatcher.spotIndex(alts, WakeMatcher.DEFAULT_PHRASE, 60))
        assertEquals(-1, WakeMatcher.spotIndex(listOf("امروز هوا سرده" to 100.0), WakeMatcher.DEFAULT_PHRASE, 100))
    }

    @Test fun quietBeforeTable() {
        assertEquals(null, WakeTrust.quietBefore(10_000, 800, 0))
        assertEquals(2200L, WakeTrust.quietBefore(10_000, 800, 7_000))
        assertEquals(0L, WakeTrust.quietBefore(10_000, 800, 9_900))
    }

    @Test fun cloudSimilarTable() {
        assertFalse(WakeTrust.cloudHeardSimilar(null, "ولورا ساعت چنده"))
        assertTrue(WakeTrust.cloudHeardSimilar("similar word (ولی) instead of the name", "ولی او را ندیدم"))
        assertTrue(WakeTrust.cloudHeardSimilar("split (name written as several words)", "و لورا رفت"))
        assertFalse(WakeTrust.cloudHeardSimilar("split (name written as several words)", "ول ورا ساعت"))
        assertFalse(WakeTrust.cloudHeardSimilar("name absent from transcript", "امروز هوا سرده"))
    }

    @Test fun wakeLineHasNoWords() {
        val i = inp(guess = 1, before = 2, quiet = 300)
        val l = WakeTrust.line(i, WakeTrust.decide(i), 7, 100, "lock-on")
        assertTrue(l, l.startsWith("WAKE untrusted"))
        assertFalse(l, l.contains("لورا") || l.contains("ولی"))
    }

    /**
     * The recorded Vosk corpus (app/src/test/resources/wake_corpus.json, made offline with the app's model vosk-model-small-fa-0.42,
     * maxAlternatives 7, from synthetic piper voices: 10 TV/talk sentences × 3 voices, 20 similar-word sentences × 3, a 2-minute TV
     * monologue, the CI music and مداحی, the similar words and the TV also under music; 12 real wakes «ولورا …» × with/without music).
     * Replayed through the app's stage 1 (WakeMatcher.spotIndex / partial check), §141 WakeTrust and the second stage on the words that
     * were said (what the cloud would hear): no negative may end in a greeting or an action, at sensitivity 60 and 100.
     */
    @Test fun recordedCorpusNegativesNeverWakeAndPositivesStillWake() {
        val text = javaClass.classLoader!!.getResource("wake_corpus.json")!!.readText()
        val arr = JSONArray(text)
        for (sens in listOf(60, 100)) {
            var negHits = 0; var negTrusted = 0; var posHit = 0; var posOk = 0; var pos = 0; var neg = 0
            val bad = ArrayList<String>()
            for (k in 0 until arr.length()) {
                val e = arr.getJSONObject(k)
                val playback = e.getBoolean("playback")
                val isPos = e.getString("kind") == "pos"
                val said = e.getString("said")
                if (isPos) pos++ else neg++
                val s = WakeArm.sensitivity(sens, playback)
                var prevWords = false
                var outcome = "none"
                val evs = e.getJSONArray("events")
                for (j in 0 until evs.length()) {
                    val ev = evs.getJSONObject(j)
                    var trustIn: WakeTrust.In? = null
                    var guessText = ""
                    if (ev.has("final")) {
                        val fa = ev.getJSONArray("final")
                        val alts = (0 until fa.length()).map { fa.getJSONArray(it).getString(0) to fa.getJSONArray(it).getDouble(1) }
                            .let { l -> if (l.all { it.first.isBlank() }) emptyList() else l }
                        if (alts.isEmpty()) continue
                        val gi = WakeMatcher.spotIndex(alts, WakeMatcher.DEFAULT_PHRASE, s)
                        if (gi >= 0) {
                            guessText = alts[gi].first
                            // the corpus clips are continuous speech (pauses ≤ 0.65 s): words in an earlier final are < 1.5 s before
                            trustIn = WakeTrust.In(true, gi, WakeTrust.form(WakeMatcher.nameTokens(guessText, WakeMatcher.DEFAULT_PHRASE)),
                                WakeMatcher.nameSpan(guessText, WakeMatcher.DEFAULT_PHRASE)?.first ?: 0, playback, if (prevWords) 0L else null)
                        }
                        prevWords = prevWords || alts.any { it.first.isNotBlank() }
                    } else if (playback) {
                        val p = ev.getString("partial")
                        if (WakeMatcher.containsJoined(p, WakeMatcher.spotTargets(WakeMatcher.DEFAULT_PHRASE))) {
                            guessText = p
                            trustIn = WakeTrust.In(false, -1, WakeTrust.form(WakeMatcher.nameTokens(p, WakeMatcher.DEFAULT_PHRASE)), 0, true, null)
                        }
                    }
                    val ti = trustIn ?: continue
                    // first hit decides (the listener stops at a hit)
                    val strong = WakeTrust.decide(ti).trusted
                    val why = WakeMatcher.verifyReason(said, WakeMatcher.DEFAULT_PHRASE)
                    outcome = if (why == null) "wake" else {
                        val strongNow = strong && !WakeTrust.cloudHeardSimilar(why, said)
                        val voskAfter = WakeMatcher.textAfterWake(guessText, WakeMatcher.DEFAULT_PHRASE).orEmpty()
                        val wv = if (!strongNow) WakeVerify.Decision.REJECT else WakeVerify.decideWithVosk(false, said, voskAfter)
                        when (wv) {
                            WakeVerify.Decision.REJECT -> if (GreetFlow.afterReject(said, strongNow) == GreetFlow.Step.CLOSE_QUIET) "quiet" else "greeting"
                            WakeVerify.Decision.ASK_AGAIN -> "greeting"
                            else -> "action"
                        }
                    }
                    if (isPos) posHit++ else { negHits++; if (strong) negTrusted++ }
                    break
                }
                if (isPos && outcome == "wake") posOk++
                if (!isPos && (outcome == "wake" || outcome == "greeting" || outcome == "action")) bad.add("${e.getString("clip")} → $outcome")
            }
            println("§141 corpus sens=$sens: negatives $neg, stage-1 hits $negHits (trusted $negTrusted), greeting/action 0 required, got ${bad.size}; positives $pos, stage-1 hits $posHit, woke $posOk")
            assertTrue("sens=$sens negatives that would greet/act: $bad", bad.isEmpty())
            // every positive that stage 1 hears still wakes (the cloud transcript has the name)
            assertEquals("sens=$sens positives heard by stage 1 must all wake", posHit, posOk)
        }
    }
}
