package ir.dastyar.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ۲.۲۹.۲: عددهای VeloraSpec همان design/mockup-slicer/layout.json و fit.json و design/personalize/personalize.json باشند
 * (پیش‌نمایش‌ها و برنامه از یک منبع)، حل‌کننده‌ی fit همان رفتار fit.py را داشته باشد و رنگ اصلی درست جابه‌جا شود.
 */
class VeloraSpecTest {
    private fun repo() = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }
    private fun json(p: String) = JSONObject(repo().resolve(p).readText())
    private val eps = 1e-3f

    @Test fun layoutJsonMatches() {
        val main = json("design/mockup-slicer/layout.json").getJSONObject("main")
        val rects = main.getJSONObject("rects")
        VeloraSpec.RECTS.forEach { (k, r) ->
            val a = rects.getJSONArray(k)
            assertEquals(k, a.getDouble(0).toFloat(), r.x0, eps); assertEquals(k, a.getDouble(1).toFloat(), r.y0, eps)
            assertEquals(k, a.getDouble(2).toFloat(), r.x1, eps); assertEquals(k, a.getDouble(3).toFloat(), r.y1, eps)
        }
        val text = main.getJSONObject("text")
        VeloraSpec.TEXT.filterKeys { it != "title_fa" }.forEach { (k, t) ->
            val j = text.getJSONObject(k)
            assertEquals(k, j.getDouble("size").toFloat(), t.size, eps)
            assertEquals(k, j.getDouble("x").toFloat(), t.x, eps)
            assertEquals(k, j.getDouble("cy").toFloat(), t.cy, eps)
            assertEquals(k, j.getString("weight") == "bold", t.bold)
            assertEquals(k, j.optDouble("maxw", 0.0).toFloat(), t.maxw, eps)
            val c = j.getJSONArray("color"); assertEquals(k, (0xFF shl 24) or (c.getInt(0) shl 16) or (c.getInt(1) shl 8) or c.getInt(2), t.color)
        }
        val mic = main.getJSONObject("mic")
        assertEquals(mic.getDouble("cx").toFloat(), VeloraSpec.MIC_CX, eps); assertEquals(mic.getDouble("d").toFloat(), VeloraSpec.MIC_D, eps)
        val chat = json("design/mockup-slicer/layout.json").getJSONObject("chat")
        assertEquals(chat.getDouble("font").toFloat(), VeloraSpec.Chat.FONT, eps)
        assertEquals(chat.getDouble("avatar").toFloat(), VeloraSpec.Chat.AVATAR, eps)
        assertEquals(chat.getDouble("cap_w").toFloat(), VeloraSpec.Chat.CAP_W, eps)
        assertEquals(chat.getDouble("list_top").toFloat(), VeloraSpec.Chat.LIST_TOP, eps)
    }

    @Test fun fitJsonMatches() {
        val f = json("design/mockup-slicer/fit.json")
        val m = f.getJSONObject("main")
        assertEquals(m.getDouble("s_max").toFloat(), VeloraSpec.S_MAX, eps)
        assertEquals(m.getDouble("s_min").toFloat(), VeloraSpec.S_MIN, eps)
        val bands = m.getJSONArray("bands")
        assertEquals(bands.length(), VeloraSpec.BANDS.size)
        for (i in 0 until bands.length()) {
            val b = bands.getJSONArray(i)
            assertEquals(b.getString(0), VeloraSpec.BANDS[i].name)
            assertEquals(b.getDouble(1).toFloat(), VeloraSpec.BANDS[i].y0, eps); assertEquals(b.getDouble(2).toFloat(), VeloraSpec.BANDS[i].y1, eps)
        }
        val gaps = m.getJSONArray("gaps")
        for (i in 0 until gaps.length()) {
            assertEquals(gaps.getJSONObject(i).getDouble("min").toFloat(), VeloraSpec.GAPS[i].min, eps)
            assertEquals(gaps.getJSONObject(i).getDouble("w").toFloat(), VeloraSpec.GAPS[i].w, eps)
        }
        val o = f.getJSONObject("orb")
        assertEquals(o.getDouble("listen_d_frac_w").toFloat(), VeloraSpec.ORB_LISTEN_D_FRAC_W, eps)
        assertEquals(o.getDouble("scrim").toFloat(), VeloraSpec.ORB_SCRIM, eps)
        assertEquals(o.getJSONObject("transition").getLong("enter_ms"), VeloraSpec.ORB_ENTER_MS)
        assertEquals(o.getJSONObject("transition").getLong("exit_ms"), VeloraSpec.ORB_EXIT_MS)
    }

    @Test fun personalizeJsonMatches() {
        val p = json("design/personalize/personalize.json")
        val acc = p.getJSONObject("accents")
        VeloraLook.Accent.values().forEach { a ->
            val j = acc.getJSONObject(a.id)
            assertEquals(a.id, j.getString("label"), a.label)
            assertEquals(a.id, j.getDouble("hue").toFloat(), a.hue, eps)
            assertEquals(a.id, j.getDouble("sat_mul").toFloat(), a.satMul, eps)
            assertEquals(a.id, j.getDouble("val_mul").toFloat(), a.valMul, eps)
        }
        val presets = p.getJSONObject("chat_bg").getJSONObject("presets")
        assertEquals(presets.length(), VeloraLook.PRESETS.size)
        VeloraLook.PRESETS.forEach { assertEquals(it.id, presets.getJSONObject(it.id).getString("label"), it.label) }
        val d = p.getJSONObject("defaults")
        val look = VeloraLook.Look()
        assertEquals(d.getInt("blur_pct"), look.blurPct); assertEquals(d.getInt("dim_pct"), look.dimPct); assertEquals(d.getInt("bubble_pct"), look.bubblePct)
    }

    @Test fun tallPhoneKeepsMockupSize() {
        // 1080×2400، ۴۲۰dpi، نوار وضعیت ۲۴dp + ناوبری سه‌دکمه‌ای ۴۸dp: اندازه‌ی ماکاپ (s = ۱) و بدون سرریز
        val d = 2.625f
        val f = VeloraSpec.solve(1080, 2400, (24 * d).toInt(), (48 * d).toInt(), d)
        assertEquals(1.0f, f.s, eps)
        assertTrue("overflow ${f.overflow}", f.overflow <= 0.5f)
        assertTrue(f.slack > 0f)
    }

    @Test fun smallPhoneShrinksButNeverScrolls() {
        for ((h, d) in listOf(2160 to 3.0f, 1920 to 3.0f, 2340 to 2.8125f)) {
            val f = VeloraSpec.solve(1080, h, (24 * d).toInt(), (48 * d).toInt(), d)
            assertTrue("s=${f.s} for h=$h", f.s in 0.75f..1.0f)
            if (f.sFit >= VeloraSpec.S_MIN) assertTrue("overflow ${f.overflow} at h=$h", f.overflow <= 0.5f)
        }
        // 1080×2160 @480dpi باید کوچک شود (s < ۱)
        val f = VeloraSpec.solve(1080, 2160, 72, 144, 3f)
        assertTrue(f.s < 1f)
    }

    @Test fun bandsAreOrdered() {
        val f = VeloraSpec.solve(1080, 2400, 63, 126, 2.625f)
        var last = -1f
        VeloraSpec.BANDS.forEach { b -> val y = f.bandY.getValue(b.name); assertTrue(y > last); last = y + b.h * f.us }
        assertEquals(63f + 4 * 2.625f, f.bandY.getValue("header"), 0.01f)
    }

    @Test fun goldAccentIsIdentity() {
        val g = (0xFF shl 24) or (240 shl 16) or (196 shl 8) or 92
        assertEquals(g, VeloraLook.recolorPixel(g, VeloraLook.Accent.GOLD))
    }

    @Test fun accentsMoveGoldButKeepCreamAndGreen() {
        val gold = (0xFF shl 24) or (240 shl 16) or (196 shl 8) or 92
        val cream = (0xFF shl 24) or (244 shl 16) or (240 shl 8) or 232
        val green = (0xFF shl 24) or (46 shl 16) or (227 shl 8) or 76
        for (a in VeloraLook.Accent.values().filter { it != VeloraLook.Accent.GOLD }) {
            assertTrue(a.id, VeloraLook.recolorPixel(gold, a) != gold)
            assertEquals(a.id, cream, VeloraLook.recolorPixel(cream, a))
            assertEquals(a.id, green, VeloraLook.recolorPixel(green, a))
        }
        // یاقوتی آبی است، زمردی سبز
        val s = VeloraLook.recolorPixel(gold, VeloraLook.Accent.SAPPHIRE)
        assertTrue((s and 255) > ((s shr 16) and 255))
        val e = VeloraLook.recolorPixel(gold, VeloraLook.Accent.EMERALD)
        assertTrue(((e shr 8) and 255) > ((e shr 16) and 255))
        // آلفا دست نمی‌خورد
        val half = (0x80 shl 24) or (240 shl 16) or (196 shl 8) or 92
        assertEquals(0x80, VeloraLook.recolorPixel(half, VeloraLook.Accent.ROSE) ushr 24)
    }
}
