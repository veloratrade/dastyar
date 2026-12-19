package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۶ (#4): ردیف رنگ گوی و ذخیره‌ی رنگ هر گوی. */
class OrbTintTest {
    @Test fun sevenColorsInIssueOrder() {
        assertEquals(listOf("اصلی", "طلایی Velora", "نقره‌ای", "رزگلد", "بنفش", "فیروزه‌ای", "آبی"), OrbTint.ALL.map { it.fa })
    }

    @Test fun originalHasNoMatrix() {
        assertNull(OrbTint.matrix("original"))
        assertNull(OrbTint.matrix(null))
        assertEquals(20, OrbTint.matrix("blue")!!.size)
    }

    @Test fun recolorKeepsBlackBlackAndMovesHue() {
        val px = IntArray(9) { 0xFF000000.toInt() }
        px[4] = 0xFFD4AF37.toInt()   // طلایی
        OrbPixels.process(px, 3, 3, OrbTint.matrix("blue"))
        assertEquals(0, px[0])
        val r = (px[4] shr 16) and 0xFF; val b = px[4] and 0xFF
        assertTrue("blue > red after blue tint ($r,$b)", b > r)
    }

    @Test fun perOrbMapRoundTrip() {
        var m = OrbTint.parse("")
        m = OrbTint.with(m, "smoke", "gold")
        m = OrbTint.with(m, "silk_pearl", "violet")
        val s = OrbTint.format(m)
        assertEquals("silk_pearl=violet;smoke=gold", s)
        assertEquals(m, OrbTint.parse(s))
        assertEquals("silk_pearl=violet", OrbTint.format(OrbTint.with(m, "smoke", "original")))
        // خراب یا ناشناخته نادیده گرفته می‌شود
        assertEquals(mapOf("smoke" to "gold"), OrbTint.parse("smoke=gold;bad;x=y;silk_aqua=pink"))
    }
}
