package ir.dastyar.agent

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * ۲.۳۲.۱۸ §98 (PersonalizePage.requestRebuild): کرش «شخصی‌سازی» روی شبیه‌ساز (run 50823868427 و 50834188818، API 34، هر دو بار درست بعد از لمس
 * لغزنده‌ی «تیرگی شیشه‌ی حباب‌ها»): NullPointerException در FrameLayout.onMeasure (فرزند null) زیر PersonalizePage. لمس واقعی DOWN/UP روی
 * لغزنده‌ها و بعد measure/layout؛ صفحه نباید در میانه‌ی پخش لمس یا اندازه‌گیری بازسازی شود.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
class PersonalizeRebuildTest {
    private val W = 1080; private val H = 2400

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also {
        it.setTheme(R.style.Theme_Dastyar); it.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun layout(root: View) {
        root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, W, H)
    }

    private fun center(root: View, v: View, fx: Float): Pair<Float, Float> {
        var x = v.width * fx; var y = v.height * 0.5f
        var cur: View = v
        while (cur !== root) {
            x += cur.left + cur.translationX - (cur.parent as View).scrollX
            y += cur.top + cur.translationY - (cur.parent as View).scrollY
            cur = cur.parent as View
        }
        return x to y
    }

    private fun press(root: View, v: View, fx: Float = 0.5f) {
        val (x, y) = center(root, v, fx)
        val t = SystemClock.uptimeMillis()
        root.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        root.dispatchTouchEvent(MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0))
        // the next frame: the system measures and lays the page out again (where the emulator crashed)
        layout(root)
        ShadowLooper.idleMainLooper()
        layout(root)
    }

    private fun find(v: View, pred: (String) -> Boolean): View? {
        if (v.contentDescription?.toString()?.let(pred) == true) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private fun noNullChildren(v: View, path: String = "root") {
        if (v is ViewGroup) for (i in 0 until v.childCount) {
            val c = v.getChildAt(i)
            assertNotNull("$path[$i] is null (childCount ${v.childCount})", c)
            noNullChildren(c, "$path[$i]")
        }
    }

    /** table: every slider, at several positions, then a measure/layout pass — no crash, the value is saved, the tree is whole */
    @Test fun slidersRebuildOutsideTheTouchAndMeasurePasses() {
        val rows = listOf(
            "تیرگی شیشه‌ی حباب‌ها" to 0.2f,
            "تیرگی شیشه‌ی حباب‌ها" to 0.8f,
            "تیرگی شیشه‌ی حباب‌ها" to 0.5f,
        )
        val a = activity()
        var saved: VeloraLook.Look? = null
        val page = PersonalizePage(a, VeloraLook.Look(), object : PersonalizePage.Host {
            override fun back() {}; override fun pickPhoto() {}
            override fun saved(l: VeloraLook.Look) { saved = l }
        })
        a.setContentView(page.root, ViewGroup.LayoutParams(W, H))
        page.setInsetsForTest(63, 126); layout(page.root); ShadowLooper.idleMainLooper(); layout(page.root)
        for ((label, fx) in rows) {
            val s = find(page.root) { it.startsWith(label) }
            assertNotNull("slider «$label» missing", s)
            press(page.root, s!!, fx)
            noNullChildren(page.root)
            assertTrue("«$label» at $fx not saved: $saved", saved != null)
            val again = find(page.root) { it.startsWith(label) }
            assertNotNull("«$label» gone after the rebuild", again)
        }
        val pct = saved!!.bubblePct
        assertTrue("bubble opacity in range: $pct", pct in 40..100)
        // the visible slider shows the saved value after the rebuild
        assertEquals("تیرگی شیشه‌ی حباب‌ها ${FaDigits.toFa(pct.toString())}٪", find(page.root) { it.startsWith("تیرگی شیشه‌ی حباب‌ها") }!!.contentDescription.toString())
    }

    /** a tile (onClick → update) followed by a measure pass */
    @Test fun tileThenMeasure() {
        val a = activity()
        var saved: VeloraLook.Look? = null
        val page = PersonalizePage(a, VeloraLook.Look(), object : PersonalizePage.Host {
            override fun back() {}; override fun pickPhoto() {}
            override fun saved(l: VeloraLook.Look) { saved = l }
        })
        a.setContentView(page.root, ViewGroup.LayoutParams(W, H))
        page.setInsetsForTest(63, 126); layout(page.root); ShadowLooper.idleMainLooper(); layout(page.root)
        val t = find(page.root) { it.startsWith("پس‌زمینه: نیمه‌شب") }!!
        press(page.root, t)
        noNullChildren(page.root)
        assertTrue(saved?.chatBg != "default")
    }
}
