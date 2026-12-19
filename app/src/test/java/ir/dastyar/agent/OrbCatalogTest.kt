package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۶ (#3) / ۲.۲۹.۳: ۲۰ گوی (نشان ولورا + ۱۹)، سه گروه، پیش‌فرض نشان ولورا، و شفاف‌سازی زمینه‌ی مشکی. */
class OrbCatalogTest {
    @Test fun twentyOrbsInThreeGroups() {
        assertEquals(20, OrbCatalog.ALL.size)
        assertEquals(20, OrbCatalog.ALL.map { it.id }.toSet().size)
        assertEquals(8, OrbCatalog.inGroup(OrbCatalog.Group.SIGNATURE).size)
        assertEquals("emblem", OrbCatalog.inGroup(OrbCatalog.Group.SIGNATURE).first().id)
        assertEquals(6, OrbCatalog.inGroup(OrbCatalog.Group.SILK).size)
        assertEquals(6, OrbCatalog.inGroup(OrbCatalog.Group.CRESCENT).size)
    }

    @Test fun defaultIsVeloraEmblem() {
        assertEquals("emblem", OrbCatalog.DEFAULT)
        assertEquals("نشان ولورا", OrbCatalog.byId(null).fa)
        assertEquals("emblem", OrbCatalog.normalize("nope"))
        assertEquals("emblem", OrbCatalog.normalize(""))
        // کسی که قبلاً دود طلایی را انتخاب کرده همان را نگه می‌دارد
        assertEquals("smoke", OrbCatalog.normalize("smoke"))
        assertEquals("silk_aqua", OrbCatalog.normalize(" silk_aqua "))
    }

    @Test fun resourceNamesMatchAssetFiles() {
        OrbCatalog.ALL.filter { it.id != "emblem" }.forEach { assertTrue(it.resName, it.resName.matches(Regex("velora_orb_[a-z_]+"))) }
        assertEquals("vl_emblem_brand", OrbCatalog.byId("emblem").resName)
        assertEquals("velora_orb_smoke", OrbCatalog.byId("smoke").resName)
    }

    @Test fun blackBecomesTransparentAndColorSurvivesOnBlack() {
        val w = 21; val h = 21
        val px = IntArray(w * h) { 0xFF000000.toInt() }
        val center = 10 * w + 10
        px[center] = 0xFF804020.toInt()
        OrbPixels.process(px, w, h)
        assertEquals(0, px[0])                         // گوشه: مشکی + بیرون از دایره
        assertEquals(0, px[1 * w + 10])               // زمینه‌ی مشکی داخل دایره: شفاف
        val a = px[center] ushr 24
        val r = (px[center] shr 16) and 0xFF
        // روی مشکی: آلفا × رنگ ≈ رنگ اصلی
        assertTrue(a in 120..128)
        assertTrue((r * a / 255f).toInt() in 0x7C..0x84)
    }
}
