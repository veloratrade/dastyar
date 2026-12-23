package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class Policy23220Test {
    private val W = "سارا"   // a user-configured name: the rules never hardcode the app's default name
    private val D = WakeMatcher.DEFAULT_PHRASE

    /** §103: the text §102 judges is the script-rule result; with it §102 needs no second opinion when Vosk agrees */
    @Test fun scriptRuleBeforeSecondOpinion() {
        data class Row(val name: String, val cloud: String, val alt: String?, val phrase: String, val others: List<String>,
                       val wantText: String, val wantSecond: Boolean)
        val rows = listOf(
            // run 50910691295 API 30 (default name): Latin «touch and go» → the Persian Vosk text; it agrees with Vosk after the name
            Row("latin cloud, persian vosk", "Velora, touch and go", "ولورا ساعت چنده", D, listOf("ساعت چنده"), "ولورا ساعت چنده", false),
            // same with a user's own name
            Row("latin cloud, own name", "$W touch and go", "$W ساعت چنده", W, listOf("ساعت چنده"), "$W ساعت چنده", false),
            // no Latin: unchanged, §102 still asks a second model when nothing agrees (run 50896822417 «صبح‌بخیر» vs «ساعت چنده»)
            Row("persian cloud, disagreeing vosk", "$W، صبح‌بخیر.", "$W ساعت چنده", W, listOf("ساعت چنده"), "$W، صبح‌بخیر.", true),
            // Latin but no Persian alternative: unchanged (the re-ask path handles it)
            Row("latin cloud, no alternative", "touch and go", null, W, emptyList(), "touch and go", false),
        )
        for (r in rows) {
            val t = SttScriptFirst.textForSecondOpinion(r.cloud, r.alt)
            assertEquals(r.name, r.wantText, t)
            assertEquals(r.name + " (second opinion)", r.wantSecond, SttSecondOpinion.needed(t, r.others, r.phrase))
        }
    }

    /** §104: words after the name, also when the recogniser split the name into tokens */
    @Test fun wordsAfterSplitName() {
        data class Row(val name: String, val vosk: String, val phrase: String, val want: List<String>, val more: Boolean)
        val rows = listOf(
            Row("default name split «و لورا» (run 50911991676)", "و لورا تا چنده", D, listOf("تا", "چنده"), true),
            Row("default name whole", "ولورا ساعت چنده", D, listOf("ساعت", "چنده"), true),
            Row("default name split, nothing after", "و لورا", D, emptyList(), false),
            Row("own name split «سا را»", "سا را برو بعدی", W, listOf("برو", "بعدی"), true),
            Row("own name repeated (2.32.6 log)", "بودی سارا سارا داده بود دعای اجبار دروغ", W, listOf("داده", "بود", "دعای", "اجبار", "دروغ"), true),
            Row("own name + filler only", "سارا جان", W, emptyList(), false),
            Row("no name", "ساعت چنده", W, emptyList(), false),
        )
        for (r in rows) {
            assertEquals(r.name, r.want, NameTail.words(r.vosk, r.phrase))
            assertEquals(r.name + " (had more)", r.more, NameOnly.voskHadMore(r.vosk, r.phrase))
            // one locator: textAfterWake agrees with the tail (before filler filtering)
            val after = WakeMatcher.textAfterWake(r.vosk, r.phrase)
            if (r.want.isNotEmpty()) assertEquals(r.name + " (textAfterWake)", r.want.joinToString(" "), after)
        }
    }
}
