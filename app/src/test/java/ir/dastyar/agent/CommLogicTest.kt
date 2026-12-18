package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommLogicTest {
    data class N(val name: String, val number: String)

    // باگ 2.14: یک شماره دو بار (۰۹۱۲… و ‎+۹۸۹۱۲…) ذخیره شده؛ ردیف ۲ نمایش‌داده‌شده «علی کار» است،
    // ولی list[1] همان شماره‌ی اول بود.
    private val all = listOf(N("علی رضایی", "09121234567"), N("علی رضایی", "+98 912 123 4567"), N("علی کار", "02188776655"), N("علی بابا", "09350001122"))

    @Test fun choiceUsesTheSameRowsThatWereShown() {
        val shown = ContactPick.shown(all) { it.number }
        assertEquals(listOf("09121234567", "02188776655", "09350001122"), shown.map { it.number })
        assertEquals("02188776655", ContactPick.choose(all, 2) { it.number }?.number)
        assertEquals("09350001122", ContactPick.choose(all, 3) { it.number }?.number)
        assertNull(ContactPick.choose(all, 4) { it.number })
        assertNull(ContactPick.choose(all, 0) { it.number })
    }

    @Test fun shownIsCappedAtSix() {
        val many = (1..9).map { N("سارا $it", "0912000000$it") }
        assertEquals(6, ContactPick.shown(many) { it.number }.size)
        assertNull(ContactPick.choose(many, 7) { it.number })
    }

    @Test fun lastDigits() {
        assertEquals("567", ContactPick.lastDigits("+98 912 123 4567"))
        assertEquals("567", ContactPick.lastDigits("۰۹۱۲۱۲۳۴۵۶۷"))
    }

    @Test fun callStatusNeverClaimsAnswered() {
        val all = listOf(CallText.afterPlace("علی", "LINE_OFFHOOK", "com.android.dialer"), CallText.afterPlace("علی", "AUDIO_MODE", ""),
            CallText.afterPlace("علی", "NONE", "com.x"), CallText.dialerOnly("0912"), CallText.ended("علی", 75))
        for (t in all) {
            // جمله‌های ادعایی فقط به شکل «نگو …» مجازند
            val claims = listOf("جواب داد", "وصل شد", "اشغال بود", "رد کرد")
            for (c in claims) if (t.contains(c)) assertTrue(t, t.contains("نگو"))
        }
        assertTrue(CallText.afterPlace("علی", "LINE_OFFHOOK", "").contains(CallText.DIALING))
        assertTrue(CallText.afterPlace("علی", "LINE_OFFHOOK", "").contains(CallText.OFFHOOK))
        assertTrue(CallText.afterPlace("علی", "AUDIO_MODE", "").startsWith(FinishGate.VERIFIED))
        // بدون نشانه‌ی واقعی شروع تماس، تأییدشده نیست
        assertFalse(CallText.afterPlace("علی", "NONE", "com.android.contacts").contains(FinishGate.VERIFIED))
        // شماره‌گیر باز شد ≠ تماس گرفته شد
        assertFalse(CallText.dialerOnly("0912").contains(FinishGate.VERIFIED))
        assertTrue(CallText.dialerOnly("0912").contains("هنوز تماسی گرفته نشده"))
    }

    @Test fun endedText() {
        assertEquals("تماس تمام شد: علی.", CallText.ended("علی", -1))
        assertEquals("تماس تمام شد: علی (خط حدود 40 ثانیه باز بود).", CallText.ended("علی", 40))
        assertEquals("تماس تمام شد: علی (خط حدود 2 دقیقه باز بود).", CallText.ended("علی", 100))
    }
}
