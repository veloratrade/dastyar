package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ۲.۳۰.۱: باگ گوشی — ولورا یادداشت لحن را بلند می‌خواند («با لحن گرم و صمیمی گفته شود»).
 * لایه‌ی دفاعی StageDirections روی هر خروجی مدل که به صدا یا صفحه می‌رود.
 */
class StageDirectionsTest {
    private fun s(x: String) = StageDirections.strip(x)

    @Test fun theExactPhrasesTheUserHeard() {
        assertEquals("سلام! چطوری؟", s("با لحن گرم و صمیمی گفته شود: سلام! چطوری؟"))
        assertEquals("سلام! چطوری؟", s("سلام! چطوری؟ با لحن گرم و صمیمی گفته شود."))
        assertEquals("سلام! چطوری؟", s("(با لحن گرم و صمیمی گفته شود) سلام! چطوری؟"))
        assertEquals("باشه، گذاشتمش.", s("⟦گرم و صمیمی، با لبخند ملایم⟧ باشه، گذاشتمش."))
        assertEquals("باشه، گذاشتمش.", s("⟦سرگرم و خندان؛ اول یک خنده‌ی کوتاه، آرام و واقعی (صدای خنده، نه گفتن کلمه‌ی خنده)، بعد جمله با لبخند⟧ باشه، گذاشتمش."))
        assertEquals("خبر خوبیه!", s("با لحنی شاد و پرانرژی بگو: خبر خوبیه!"))
    }

    @Test fun persianBracketedAndLabelled() {
        val cases = mapOf(
            "(با خنده) آره دیگه، همینه." to "آره دیگه، همینه.",
            "آره دیگه (می‌خندد)" to "آره دیگه",
            "[لحن: گرم] فردا ساعت هفت بیدارت می‌کنم." to "فردا ساعت هفت بیدارت می‌کنم.",
            "(لحن آرام و همدل) متأسفم که اینو می‌شنوم." to "متأسفم که اینو می‌شنوم.",
            "*لبخند می‌زند* حتماً." to "حتماً.",
            "**با هیجان** قبول شدی!" to "قبول شدی!",
            "لحن: جدی و آرام. لطفاً کمربندتو ببند." to "لطفاً کمربندتو ببند.",
            "با لبخند: سلام عزیزم" to "سلام عزیزم",
            "(مکث کوتاه) خب، پیداش کردم." to "خب، پیداش کردم.",
            "（با تعجب） واقعاً؟" to "واقعاً؟",
            "پیام رو فرستادم [با لحن اطمینان‌بخش]." to "پیام رو فرستادم.",
            "<آه می‌کشد> باشه." to "باشه.",
        )
        for ((i, o) in cases) assertEquals(i, o, s(i))
    }

    @Test fun englishDirections() {
        val cases = mapOf(
            "(warmly) Sure, done." to "Sure, done.",
            "[laughs] That's a good one!" to "That's a good one!",
            "*smiles* Okay." to "Okay.",
            "Okay (chuckles), here it is." to "Okay, here it is.",
            "[tone: cheerful] Great news!" to "Great news!",
            "Warmly: hello there." to "hello there.",
            "<sigh> Fine." to "Fine.",
            "(in a soft voice) Good night." to "Good night.",
            "(pause) Next." to "Next.",
        )
        for ((i, o) in cases) assertEquals(i, o, s(i))
    }

    @Test fun realContentIsNeverTouched() {
        val keep = listOf(
            "ساعت ۷ (صبح) زنگ بزنم؟",
            "علی رضایی (همکار) زنگ زد.",
            "فایل report(2).pdf رو فرستادم.",
            "قیمتش ۲۰ دلاره (با مالیات ۲۲).",
            "پیام رو با لحن رسمی بنویسم؟",
            "آهنگ «گرم» از کیهان کلهر رو پخش کنم؟",
            "(1) اول برو تنظیمات.",
            "[1] منبع",
            "این گرم‌ترین روز ساله.",
            "باشه، ساعت هفت و نیم گذاشتم.",
            "صدای زنگ رو بلند کردم.",
            "کلمه‌ی *مهم* رو پررنگ کن",
            "a * b = c",
        )
        for (k in keep) assertEquals(k, k, s(k))
        assertTrue(StageDirections.find("باشه، ساعت هفت.").isEmpty())
    }

    @Test fun laughRequestIsDetected() {
        val r = StageDirections.clean("(با خنده) چه باحال!")
        assertEquals("چه باحال!", r.text); assertTrue(r.laughed)
        assertFalse(StageDirections.clean("(آرام) باشه.").laughed)
        assertTrue(StageDirections.clean("[laughs] ok").laughed)
    }

    @Test fun onlyDirectionGivesEmpty() {
        assertEquals("", s("(با لحن گرم و صمیمی)"))
        assertEquals("", s("⟦گرم⟧"))
    }

    @Test fun transcriptLeaksAreReported() {
        // رونوشت صدای Live پرانتز ندارد: «با لحن گرم و صمیمی گفته شود» باید پیدا شود
        val leaks = StageDirections.spokenLeaks("با لحن گرم و صمیمی گفته شود سلام چطوری", "سلام چطوری")
        assertTrue(leaks.toString(), leaks.isNotEmpty())
        assertTrue(StageDirections.spokenLeaks("سلام چطوری", "سلام چطوری").isEmpty())
        // اگر خودِ متن فرستاده «لحن» داشت (کاربر درباره‌ی لحن پرسیده)، نشت نیست
        assertTrue(StageDirections.spokenLeaks("لحن پیام رسمیه", "لحن پیام رسمیه").isEmpty())
        assertTrue(StageDirections.spokenLeaks("(laughs) okay", "okay").isNotEmpty())
    }

    @Test fun chatStoreNeverShowsDirections() {
        // متن نمایش هم از همان پاک‌کن می‌گذرد (ChatStore.add و AgentService.onReply)
        assertEquals("سلام، خوش اومدی.", s("سلام، خوش اومدی. (با لحن گرم و صمیمی گفته شود)"))
        assertEquals("سلام، خوش اومدی.", s("سلام، خوش اومدی.\nلحن: گرم و صمیمی."))
    }
}
