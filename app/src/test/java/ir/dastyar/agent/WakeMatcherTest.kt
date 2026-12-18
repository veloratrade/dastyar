package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * بیدارباش دقیق (2.15). مثال‌های مرحله‌ی ۱ حدس‌های واقعی Vosk (مدل کوچک فارسی ۰٫۴۲) برای صدای ساختگی (Edge TTS) هستند.
 */
class WakeMatcherTest {
    private val p = WakeMatcher.DEFAULT_PHRASE

    // ───── مرحله‌ی ۲: متن دقیق
    @Test fun verifyAcceptsExactWordAloneOrInSentence() {
        assertTrue(WakeMatcher.verifyTranscript("ولورا", p))
        assertTrue(WakeMatcher.verifyTranscript("ولورا، آهنگ بذار", p))
        assertTrue(WakeMatcher.verifyTranscript("سلام ولورا", p))
        assertTrue(WakeMatcher.verifyTranscript("میشه ولورا بهم بگی هوا چطوره؟", p))
        assertTrue(WakeMatcher.verifyTranscript("هی ولورا! به مامان زنگ بزن", p))
        assertTrue(WakeMatcher.verifyTranscript("«ولورا» جان یه پیام بفرست", p))
    }

    @Test fun verifyNormalisesDiacriticsZwnjAndArabicLetters() {
        assertTrue(WakeMatcher.verifyTranscript("وِلورا ساعت چنده", p))
        assertTrue(WakeMatcher.verifyTranscript("ول\u200cورا ساعت چنده", p))
        assertTrue(WakeMatcher.verifyTranscript("Velora, play some music", p))
        assertTrue(WakeMatcher.verifyTranscript("VELORA", p))
        // کلمه‌ی دلخواه کاربر با ی/ک عربی
        assertTrue(WakeMatcher.verifyTranscript("كيانا آهنگ بذار", "کیانا"))
        assertTrue(WakeMatcher.verifyTranscript("کیانا آهنگ بذار", "كيانا"))
    }

    @Test fun verifyRejectsNearSoundAndPartialWords() {
        listOf("فلورا", "لورا", "و لورا هم اومد", "بلورا", "ولوراها", "ولور", "ولی او را دیدم", "سلام دوستان",
            "دیروز رفتم بازار و میوه خریدم", "ولی راستش رو بخوای خسته‌ام", "ول کن بابا", "والا نمی‌دونم", "ولوله‌ای به پا شد",
            "کلارا اسم دخترشه", "دستیار", "Valora", "velorah").forEach {
            assertFalse(it, WakeMatcher.verifyTranscript(it, p))
        }
        assertFalse(WakeMatcher.verifyTranscript("", p))
    }

    @Test fun multiWordCustomPhraseNeedsAllWordsInOrder() {
        val old = WakeMatcher.OLD_DEFAULT_PHRASE
        assertTrue(WakeMatcher.verifyTranscript("سلام دستیار آهنگ بذار", old))
        assertFalse(WakeMatcher.verifyTranscript("سلام دوستان", old))
        assertFalse(WakeMatcher.verifyTranscript("دستیار", old))
        assertFalse(WakeMatcher.verifyTranscript("دستیار سلام", old))
    }

    // ───── مرحله‌ی ۱: حدس‌های Vosk
    private fun a(vararg x: Pair<String, Double>) = x.toList()

    @Test fun spotFindsVeloraSplitIntoWholeWords() {
        assertTrue(WakeMatcher.spot(a("لورا" to 179.497, "و لورا" to 179.365), p, 60))
        assertTrue(WakeMatcher.spot(a("لورا" to 180.98, "ولوو را" to 180.79, "ولو را" to 180.66), p, 60))
        assertTrue(WakeMatcher.spot(a("سلام ولو را" to 200.0), p, 60))
        assertTrue(WakeMatcher.spot(a("هی ول و را به مامان زنگ بزن" to 300.0), p, 60))
    }

    @Test fun spotRejectsNormalTalkAndNearSoundWords() {
        listOf("فلورا", "لورا", "سلام دوستان", "دیروز رفتم بازار میوه خریدم", "ول\u200cکن بابا", "والا نمیدونم",
            "ولی راستش رو بخوای خسته\u200cام", "بلوری", "گلوله\u200cای به پا شد", "دستیار", "کلارا اسم دخترشه", "ولی او را دید",
            "ولایت", "وارد شو", "این برا کسی نیست").forEach {
            assertFalse(it, WakeMatcher.spot(a(it to 190.0), p, 60))
        }
    }

    @Test fun spotNeverMatchesAcrossPartsOfWords() {
        // قبلاً فاصله‌ها حذف می‌شد و «...و» + «لورا...» از وسط کلمه‌ها هم می‌خورد
        assertFalse(WakeMatcher.spot(a("برو لوراهم" to 190.0), p, 100))
        assertFalse(WakeMatcher.spot(a("ولوراها" to 190.0), p, 100))
        assertFalse(WakeMatcher.spot(a("خوب و لورای" to 190.0), p, 100))
    }

    @Test fun sensitivityOnlyWidensHowManyGuessesAreChecked() {
        val alts = a("لورا" to 181.775, "ولی او را" to 181.70, "فلورا" to 181.6, "بلو را" to 181.4, "ولی و را" to 181.3, "ولو را" to 180.9)
        assertFalse(WakeMatcher.spot(alts, p, 0))     // ۲ حدس برتر
        assertTrue(WakeMatcher.spot(alts, p, 60))     // ۵ حدس
        // حدسی که امتیازش خیلی پایین‌تر است حساب نمی‌شود
        assertFalse(WakeMatcher.spot(a("لورا" to 200.0, "ولو را" to 190.0), p, 100))
    }

    @Test fun customPhraseIsExactOnly() {
        assertTrue(WakeMatcher.spot(a("کیانا آهنگ بذار" to 1.0), "کیانا", 60))
        assertFalse(WakeMatcher.spot(a("کیان آهنگ بذار" to 1.0), "کیانا", 100))
        assertFalse(WakeMatcher.spot(a("ولو را" to 1.0), "کیانا", 100))
    }

    @Test fun parsesVoskNBestJson() {
        val j = """{"alternatives":[{"confidence":181.77,"text":"لورا"},{"confidence":181.7,"text":"ولو را"},{"confidence":10.0,"text":""}]}"""
        val alts = WakeMatcher.parseAlternatives(j)
        assertEquals(3, alts.size)
        assertEquals("ولو را", alts[1].first)
        assertEquals(181.77, alts[0].second, 0.001)
        assertTrue(WakeMatcher.parseAlternatives("""{"alternatives":[{"confidence":1.0,"text":""}]}""").isEmpty())
        assertEquals(listOf("سلام" to 0.0), WakeMatcher.parseAlternatives("""{"text":"سلام"}"""))
        assertTrue(WakeMatcher.parseAlternatives("not json").isEmpty())
    }

    @Test fun aliasesForStrippingTheName() {
        assertTrue(WakeMatcher.aliases(p).contains("Velora"))
        assertEquals(listOf("کیانا"), WakeMatcher.aliases("کیانا"))
    }
}
