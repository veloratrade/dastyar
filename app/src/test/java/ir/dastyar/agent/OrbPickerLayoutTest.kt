package ir.dastyar.agent

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ۲.۳۲.۱۵ §75 + پیشنهاد ۵ تأییدشده‌ی ۲.۳۲.۱۴: تست چیدمان واقعی (Robolectric، گرافیک LEGACY، همیشه اجرا می‌شود):
 *  - «گوی ولورا»: هر حلقه‌ی انتخاب مربع (= دایره‌ی واقعی) و هم‌مرکز با گوی/رنگ؛ همه‌ی خانه‌های یک ردیف هم‌پهنا؛ همه‌ی ردیف‌ها از یک لبه
 *    شروع می‌شوند؛ همه‌ی گوی‌ها یک اندازه؛ پیش‌نمایش زیر سربرگ بریده نمی‌شود.
 *  - خانه (VeloraSpec.RECTS): دکمه‌های سربرگ قرینه و هم‌اندازه، چهار میان‌بر هم‌اندازه با حاشیه‌ی برابر از دو لبه و فاصله‌های برابر (±۱ پیکسل طرح).
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
class OrbPickerLayoutTest {
    private val W = 1080; private val H = 2400

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also {
        it.setTheme(R.style.Theme_Dastyar); it.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun layout(root: View) {
        root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, W, H)
    }

    private fun all(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v); if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out
    }

    private fun picker(a: Activity, orb: String = "smoke", tint: String = OrbTint.ORIGINAL): OrbPicker.Handle {
        val noop = object : OrbPicker.Callbacks { override fun pickOrb(id: String) {}; override fun pickTint(id: String) {}; override fun close() {} }
        val h = OrbPicker.build(a, orb, tint, noop) { _, _ -> null }
        a.setContentView(h.root, ViewGroup.LayoutParams(W, H))
        layout(h.root)
        return h
    }

    @Test fun ringsAreTrueCirclesAndConcentric() {
        val a = activity()
        val h = picker(a)
        val tiles = all(h.root).filterIsInstance<OrbPicker.CircleTile>()
        assertEquals(OrbCatalog.ALL.size + OrbTint.ALL.size, tiles.size)
        for (t in tiles) {
            assertEquals("square frame ⇒ circle", t.width, t.height)
            val (cx, cy, r) = t.ringGeometry()
            assertEquals(t.width / 2f, cx, 0.01f); assertEquals(t.height / 2f, cy, 0.01f)
            assertTrue("ring inside its frame", r + OrbPickerSpec.RING_STROKE_DP * a.resources.displayMetrics.density <= t.width / 2f + 0.5f)
            // the orb/swatch and the ring share the centre: the tile is centred in its cell
            val cell = t.parent as View
            val left = t.left + t.width / 2f
            assertEquals("centred in its cell", cell.width / 2f, left, 1.5f)
        }
        // one size for every orb thumbnail
        val orbSizes = tiles.filter { it.fill == null && !it.sweep }.map { it.width }.toSet()
        assertEquals(1, orbSizes.size)
    }

    @Test fun rowsShareOneGridAndThePreviewIsNotClipped() {
        val a = activity()
        val h = picker(a)
        val cells = all(h.root).filterIsInstance<OrbPicker.CircleTile>().map { it.parent as View }
        assertEquals("equal cell width", 1, cells.map { it.width }.toSet().size)
        // every row starts at the same edge (RTL: the right edge of its first cell)
        val rows = cells.map { it.parent as ViewGroup }.distinct()
        assertEquals(1, rows.map { (it.getChildAt(0)).right }.toSet().size)
        // the preview orb sits fully below the header
        val preview = all(h.root).first { it is VeloraOrb }
        val loc = IntArray(2); preview.getLocationInWindow(loc)
        val header = (h.root as ViewGroup).getChildAt(0)
        val hl = IntArray(2); header.getLocationInWindow(hl)
        assertTrue("preview below header", loc[1] >= hl[1] + header.height)
    }

    @Test fun homeHeaderAndShortcutsAreSymmetric() {
        val r = VeloraSpec.RECTS
        val w = VeloraSpec.MOCK_W
        val s = r.getValue("vl_btn_settings"); val c = r.getValue("vl_btn_chat")
        assertEquals(s.x0, w - c.x1, 1f)
        assertEquals(s.x1 - s.x0, c.x1 - c.x0, 0.01f); assertEquals(s.y0, c.y0, 0.01f); assertEquals(s.y1, c.y1, 0.01f)
        val sc = listOf("vl_sc_msg", "vl_sc_alarm", "vl_sc_music", "vl_sc_call").map { r.getValue(it) }.sortedBy { it.x0 }
        assertEquals(1, sc.map { it.x1 - it.x0 }.toSet().size)
        assertEquals(sc.first().x0, w - sc.last().x1, 1f)
        val gaps = sc.zipWithNext { p, q -> q.x0 - p.x1 }
        assertTrue("equal gaps $gaps", gaps.max() - gaps.min() <= 1f)
        val rl = r.getValue("vl_rule_l"); val rr = r.getValue("vl_rule_r")
        assertEquals(rl.x1 - rl.x0, rr.x1 - rr.x0, 0.01f)
    }
}
