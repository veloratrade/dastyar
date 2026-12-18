package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk as R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** یکسان‌سازی متن، تطبیق مخاطب، خداحافظی، حذف اسم بیدارباش، مقایسه‌ی شماره و برچسب تماس. */
class ConfirmationAndContactsTest {

    // ---------- FaText: یکسان‌سازی مشترک ----------
    @Test fun faText_sharedNormaliser() {
        assertEquals("خرید", FaText.norm("خريـد"))
        assertEquals("علی رضا", FaText.norm("علي\u200cرضا"))
        assertEquals("علیرضا", FaText.normJoined("علي\u200cرضا"))
        assertEquals("+98912", FaText.stripBidi("\u200e+98912\u200f"))
        assertEquals(SafetyGuard.norm("ولـورا\u200eکمک"), FaText.norm("ولـورا\u200eکمک"))
    }

    // ---------- مخاطب با نیم‌فاصله ----------
    @Test fun zwnjContactMatchesJoinedSpeech() {
        val words = PhoneUtil.normName("علیرضا").split(' ')
        val contact = PhoneUtil.normName("علی\u200cرضا")
        assertTrue(words.all { contact.contains(it) })
        assertTrue(PhoneUtil.nameMatches("علی\u200cرضا رضایی", "علیرضا"))
    }
    @Test fun spacedContactMatchesJoinedSpeech() = assertTrue(PhoneUtil.nameMatches("علی رضا", "علیرضا"))
    @Test fun joinedContactMatchesSpacedSpeech() = assertTrue(PhoneUtil.nameMatches("علیرضا", "علی رضا"))
    @Test fun arabicYehAndTatweel() = assertTrue(PhoneUtil.nameMatches("علـي\u200cرضا", "علیرضا"))
    @Test fun differentNameNoMatch() {
        assertFalse(PhoneUtil.nameMatches("محمد رضا", "علیرضا"))
        assertFalse(PhoneUtil.nameMatches("علی", ""))
    }
    @Test fun likePatternAllowsGaps() {
        assertEquals("%ع%ل%ی%", PhoneUtil.likePattern("علی"))
        // الگو با نیم‌فاصله‌ی وسط اسم هم جور است (شبیه‌سازی LIKE)
        val re = Regex(PhoneUtil.likePattern("علیرضا").split('%').filter { it.isNotEmpty() }.joinToString(".*") { Regex.escape(it) })
        assertTrue(re.containsMatchIn("علی\u200cرضا"))
        assertEquals("%a%b%", PhoneUtil.likePattern("a%_b"))
    }

    // ---------- خداحافظ + دستور ----------
    @Test fun goodbyePlusCommandRuns() {
        assertNotEquals(VoiceText.Turn.END_SESSION, VoiceText.classifyTurn("خداحافظ ولی اول آهنگ رو قطع کن", false, false))
        assertFalse(VoiceText.isGoodbye("خداحافظ ولی اول آهنگ رو قطع کن"))
        assertFalse(VoiceText.isGoodbye("زنگ بزن به مامان و بگو خداحافظ"))
    }
    @Test fun plainGoodbyeStillEnds() {
        assertEquals(VoiceText.Turn.END_SESSION, VoiceText.classifyTurn("خداحافظ", false, false))
        assertEquals(VoiceText.Turn.END_SESSION, VoiceText.classifyTurn("مرسی خداحافظ", true, true))
        assertTrue(VoiceText.isGoodbye("باشه خداحافظ"))
        assertTrue(VoiceText.isGoodbye("خداحافظ دیگه"))
        assertTrue(VoiceText.isGoodbye("ok bye"))
    }

    // ---------- stripWake با کشیده ----------
    @Test fun stripWakeTatweel() = assertEquals("آهنگ بذار", VoiceText.stripWake("ولـورا آهنگ بذار", "ولورا"))
    @Test fun stripWakeBidiAndArabicYeh() {
        assertEquals("آهنگ بذار", VoiceText.stripWake("\u200fولورا، آهنگ بذار", "ولورا"))
        assertEquals("ساعت چنده", VoiceText.stripWake("سلام سارـا ساعت چنده", "سارا"))
    }
    @Test fun stripWakeStillKeepsVolume() = assertEquals("ولوم رو زیاد کن", VoiceText.stripWake("ولوم رو زیاد کن", "ولورا"))

    // ---------- PhoneUtil ----------
    @Test fun blankNumbersNotSame() {
        assertFalse(PhoneUtil.sameNumber("", ""))
        assertFalse(PhoneUtil.sameNumber("  ", "+"))
    }
    @Test fun shortCodes() {
        assertFalse(PhoneUtil.sameNumber("*123#", "123"))
        assertTrue(PhoneUtil.sameNumber("110", "۱۱۰"))
        assertFalse(PhoneUtil.sameNumber("110", "09121234110"))
    }
    @Test fun normalNumbersStillSame() {
        assertTrue(PhoneUtil.sameNumber("09121234567", "+98 912 123 4567"))
        assertTrue(PhoneUtil.sameNumber("9121234567", "00989121234567"))
        assertFalse(PhoneUtil.sameNumber("09121234567", "09121234568"))
    }
    @Test fun tenDigitMobile() {
        assertEquals("989121234567", PhoneUtil.international("9121234567"))
        assertEquals("9121234567", PhoneUtil.international("9121234567", defaultCountry = "1"))
        assertEquals("2188776655", PhoneUtil.international("2188776655"))
    }
    @Test fun bidiMarks() {
        assertTrue(PhoneUtil.looksLikeNumber("\u200e+98 912 123 4567\u200e"))
        assertTrue(PhoneUtil.looksLikeNumber("\u202a0912 123 4567\u202c"))
        assertEquals("+989121234567", PhoneUtil.clean("\u200e+98 912 123 4567"))
        assertFalse(PhoneUtil.looksLikeNumber("\u200eعلی"))
    }

    // ---------- «calls» در برچسب تماس ----------
    @Test fun callWithCallsWord() = assertEquals(R.CALL, SafetyGuard.detect("Call back (missed calls)", "com.android.dialer"))
    @Test fun exclusionsStillWork() {
        assertEquals(R.NONE, SafetyGuard.detect("Call log", "com.google.android.dialer"))
        assertEquals(R.NONE, SafetyGuard.detect("Recent calls", "com.google.android.dialer"))
        assertEquals(R.NONE, SafetyGuard.detect("مخاطبین", "com.google.android.dialer"))
        assertEquals(R.NONE, SafetyGuard.detect("تماس ها", "com.google.android.dialer"))
    }
    @Test fun persianCallWithContactsWord() = assertEquals(R.CALL, SafetyGuard.detect("تماس بگیر با مخاطبین", "com.android.dialer"))

    // ---------- نسل کار ----------
    @Test fun c_taskGeneration() {
        assertTrue(TaskGen.isCurrent(3, 3))
        assertFalse(TaskGen.isCurrent(2, 3))
    }
}
