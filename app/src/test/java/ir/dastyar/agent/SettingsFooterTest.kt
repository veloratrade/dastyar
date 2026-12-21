package ir.dastyar.agent

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ۲.۳۲.۱۷ §97 (FooterPlace): پانویس نسخه («ولورا ۲.۳۲.۱۷، نسخه‌ی شخصی») و پانویس بخش‌ها هرگز روی کارت‌ها نمی‌افتند — در هر اندازه‌ی صفحه
 * و اندازه‌ی قلم، با و بی اسکرول. (گرافیک LEGACY؛ روی aarch64 هم اجرا می‌شود؛ رندر واقعی: ScreenRenderTest.settingsSmallScreens در CI.)
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
class SettingsFooterTest {
    private val noop = object : SettingsActions {
        override fun back() {}; override fun openSection(id: String) {}; override fun item(id: String) {}
        override fun set(id: String, value: Any) {}; override fun review() {}
    }
    private val drawerCb = object : VeloraDrawerView.Callbacks {
        override fun newChat() {}; override fun home() {}; override fun personalize() {}; override fun memory() {}
        override fun scheduled() {}; override fun actionLog() {}; override fun settings() {}; override fun about() {}; override fun close() {}
    }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also { it.setTheme(R.style.Theme_Dastyar) }

    /** کشیدن در اندازه‌ی صفحه‌ی همین پیکربندی؛ بازگشت: (فاصله‌ی بالای پانویس تا پایین محتوا به dp، طول اسکرول) */
    private fun check(v: SettingsCanvasView, name: String) {
        val a = v.context
        val dm = a.resources.displayMetrics
        val w = dm.widthPixels; val h = dm.heightPixels; val d = dm.density
        v.insetTop = (24 * d).toInt(); v.insetBottom = (48 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        v.draw(Canvas(Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)))
        val gapDp = (v.footerRect.top - v.contentBottomPx) / d
        assertTrue("$name: footer text overlaps content (gap ${"%.1f".format(gapDp)}dp, ${w}x$h fontScale=${a.resources.configuration.fontScale})", gapDp >= 6f)
        // پانویس داخل محدوده‌ی قابل دیدن (بی اسکرول) یا محدوده‌ی اسکرول است، نه زیر نوار ناوبری
        val scrollEnd = maxOf(h.toFloat(), v.contentHeightForTest)
        assertTrue("$name: footer below the reachable area", v.footerRect.bottom <= scrollEnd - v.insetBottom + 1f)
    }

    private fun allPages(a: Activity, tag: String) {
        val env = SettingsEnv.SAMPLE.copy(versionName = "2.32.17", versionCode = 107)
        check(SettingsHomeView(a, env, noop, footerText = "ولورا ۲.۳۲.۱۷، نسخه‌ی شخصی"), "$tag home")
        for (q in listOf("ص", "صدا", "a")) check(SettingsHomeView(a, env, noop, footerText = "ولورا ۲.۳۲.۱۷، نسخه‌ی شخصی").also { it.query = q }, "$tag search «$q»")
        for (s in SettingsCatalog.SECTIONS) check(SettingsSectionView(a, s, env, noop), "$tag section ${s.id}")
        for (need in listOf(0, 3)) check(VeloraDrawerView(a, need, "2.32.17", drawerCb), "$tag drawer need=$need")
    }

    @Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
    @Test fun ciSize() = allPages(activity(), "411x914")

    @Config(sdk = [34], qualifiers = "w411dp-h780dp-night-420dpi", application = android.app.Application::class)
    @Test fun samsungLargeDisplaySize() = allPages(activity(), "411x780")

    @Config(sdk = [34], qualifiers = "w360dp-h640dp-night-xxhdpi", application = android.app.Application::class)
    @Test fun smallPhone() = allPages(activity(), "360x640")

    @Config(sdk = [34], qualifiers = "w320dp-h568dp-night-xhdpi", application = android.app.Application::class)
    @Test fun tinyPhone() = allPages(activity(), "320x568")

    @Config(sdk = [34], qualifiers = "w360dp-h640dp-night-xxhdpi", application = android.app.Application::class)
    @Test fun smallPhoneLargeFonts() {
        for (fs in listOf(0.85f, 1.0f, 1.15f, 1.3f, 2.0f)) {
            RuntimeEnvironment.setFontScale(fs)
            allPages(activity(), "360x640 font×$fs")
        }
        RuntimeEnvironment.setFontScale(1.0f)
    }

    @Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
    @Test fun fittingPageKeepsTheApprovedFooterSpot() {
        // ۴۱۱×۹۱۴ (اندازه‌ی رندرهای تأییدشده): پانویس همان جای ثابت ته صفحه است (ظاهر تأییدشده عوض نمی‌شود)
        val a = activity()
        val v = SettingsSectionView(a, SettingsCatalog.section("info"), SettingsEnv.SAMPLE, noop)
        check(v, "info fixed")
        val d = a.resources.displayMetrics.density
        val fixedY = a.resources.displayMetrics.heightPixels - v.insetBottom - 14 * d
        assertTrue("footer moved on a page that fits", kotlin.math.abs(v.footerRect.centerY() - fixedY) < 12 * d)
        assertTrue(v.contentHeightForTest == 0f)
    }
}
