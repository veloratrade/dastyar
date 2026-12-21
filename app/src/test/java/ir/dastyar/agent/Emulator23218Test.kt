package ir.dastyar.agent

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ۲.۳۲.۱۸ (آزمون شبیه‌ساز CI): ۱) آینه‌ی logcat «عیب‌یابی صدا» پیش‌فرض خاموش است و فقط با ویژگی adb روشن می‌شود (DiagLogcat)؛
 * ۲) پانویس نسخه‌ی تنظیمات/منوی ≡ یک گره‌ی دسترس‌پذیری (متن، لمس‌نشدنی) با همان جای رسم‌شده است تا uiautomator روی شبیه‌ساز
 * فاصله‌اش را با کارت‌ها بسنجد (§97). ظاهر عوض نمی‌شود.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
class Emulator23218Test {
    @Test fun diagLogcatIsOffUnlessAdbTurnsItOn() {
        assertFalse(DiagLogcat.decide(false))
        assertTrue(DiagLogcat.decide(true))
        // Robolectric: هیچ ویژگی log.tag ⇒ خاموش
        assertFalse(DiagLogcat.on())
    }

    @Test fun diagLogcatRechecksThePropertyPeriodically() {
        assertFalse(DiagLogcat.due(1500, 0))
        assertTrue(DiagLogcat.due(2000, 0))
        assertTrue(DiagLogcat.due(5, 10)) // ساعت عقب رفت (نباید هرگز گیر کند)
    }

    private val noop = object : SettingsActions {
        override fun back() {}; override fun openSection(id: String) {}; override fun item(id: String) {}
        override fun set(id: String, value: Any) {}; override fun review() {}
    }
    private val drawerCb = object : VeloraDrawerView.Callbacks {
        override fun newChat() {}; override fun home() {}; override fun personalize() {}; override fun memory() {}
        override fun scheduled() {}; override fun actionLog() {}; override fun settings() {}; override fun about() {}; override fun close() {}
    }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also { it.setTheme(R.style.Theme_Dastyar) }

    private fun lay(v: SettingsCanvasView, toEnd: Boolean) {
        val dm = v.context.resources.displayMetrics; val d = dm.density
        v.insetTop = (24 * d).toInt(); v.insetBottom = (48 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, dm.widthPixels, dm.heightPixels)
        v.draw(Canvas(Bitmap.createBitmap(dm.widthPixels, dm.heightPixels, Bitmap.Config.ARGB_8888)))
        if (toEnd) { v.scrollToEndForTest(); v.draw(Canvas(Bitmap.createBitmap(dm.widthPixels, dm.heightPixels, Bitmap.Config.ARGB_8888))) }
    }

    /** گره‌ی پانویس: متن همان خط، لمس‌نشدنی، جای رسم‌شده در مختصات صفحه، زیر همه‌ی ردیف‌های لمسی */
    private fun footerNode(v: SettingsCanvasView, name: String) {
        // پروفایدر خود اندروید (همان که uiautomator می‌خواند)؛ نسخه‌ی Compat پیچیده‌شده‌ی ViewCompat null برمی‌گرداند
        val p = v.accessibilityNodeProvider
        assertNotNull("$name: no accessibility provider", p)
        val id = v.hits.size
        val n = p!!.createAccessibilityNodeInfo(id)
        assertNotNull("$name: footer node missing", n)
        assertEquals(name, v.footerLabel, n!!.text?.toString())
        assertFalse("$name: footer must not be clickable", n.isClickable)
        val b = Rect(); @Suppress("DEPRECATION") n.getBoundsInParent(b)
        val d = v.context.resources.displayMetrics.density
        val rowsBottom = v.hits.filter { it.r.height() < v.height * 0.4f }.maxOf { it.r.bottom }
        // ناحیه‌ی لمس ردیف تا ۴۸dp بزرگ می‌شود؛ ردیف‌ها خودشان بلندترند، پس لبه‌ی پایین ناحیه = لبه‌ی کارت
        assertTrue("$name: footer node top ${b.top} above the last row bottom $rowsBottom", b.top >= rowsBottom - 1f)
        assertTrue("$name: footer node outside the screen (${b.top}..${b.bottom} of ${v.height})", b.top >= 0 && b.bottom <= v.height + 1)
        assertTrue("$name: footer node height ${b.height() / d}dp", b.height() / d in 6f..60f)
    }

    @Config(sdk = [34], qualifiers = "w360dp-h640dp-night-xxhdpi", application = android.app.Application::class)
    @Test fun footerIsAnAccessibleTextNodeBelowTheRowsSmallPhone() {
        val a = activity()
        val env = SettingsEnv.SAMPLE.copy(versionName = "2.32.18", versionCode = 108)
        SettingsHomeView(a, env, noop, footerText = "ولورا ۲.۳۲.۱۸، نسخه‌ی شخصی").also { lay(it, true); footerNode(it, "home end") }
        for (s in SettingsCatalog.SECTIONS) SettingsSectionView(a, s, env, noop).also { lay(it, true); footerNode(it, "section ${s.id} end") }
        VeloraDrawerView(a, 3, "2.32.18", drawerCb).also { it.open = 1f; lay(it, true); footerNode(it, "drawer end") }
    }

    @Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
    @Test fun footerNodeOnTheApprovedSize() {
        val a = activity()
        val env = SettingsEnv.SAMPLE.copy(versionName = "2.32.18", versionCode = 108)
        SettingsHomeView(a, env, noop, footerText = "ولورا ۲.۳۲.۱۸، نسخه‌ی شخصی").also { lay(it, false); footerNode(it, "home") }
        VeloraDrawerView(a, 0, "2.32.18", drawerCb).also { it.open = 1f; lay(it, false); footerNode(it, "drawer") }
    }
}
