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
import org.robolectric.annotation.Config

/**
 * ۲.۳۰.۲: صفحه‌های تنظیمات (۸ بخش + اصلی + جستجو) و منوی ≡ با چند وضعیت (نمونه، همه خاموش، همه روشن، متن‌های بلند، دسترس‌پذیری
 * خاموش) ساخته، کشیده و همه‌ی ناحیه‌های لمسشان زده/کشیده می‌شوند؛ هیچ‌کدام نباید استثنا بدهد. (گرافیک LEGACY؛ روی aarch64 هم اجرا می‌شود.)
 * ظاهر را عوض نمی‌کند؛ مقایسه‌ی پیکسلی همان ScreenRenderTest در CI است.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
class SettingsPagesTest {
    private val W = 1080; private val H = 2400

    private val calls = ArrayList<String>()
    private val actions = object : SettingsActions {
        override fun back() { calls.add("back") }
        override fun openSection(id: String) { calls.add("open:$id") }
        override fun item(id: String) { calls.add("item:$id") }
        override fun set(id: String, value: Any) { calls.add("set:$id=$value") }
        override fun review() { calls.add("review") }
    }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also { it.setTheme(R.style.Theme_Dastyar) }

    private fun envs(): List<SettingsEnv> {
        val s = SettingsEnv.SAMPLE
        return listOf(
            s,
            s.copy(hasKey = false, a11y = false, overlay = false, micNotif = false, files = false, comm = false, phoneState = false, restrictedOk = false,
                wakeOn = false, speak = false, natural = false, memory = false, memItems = 0, activeTasks = 0, sim = null, aliases = 0, exactAlarm = false,
                notif = false, crash = true, voiceprint = false, lockStrict = true, bargeIn = "off", thinking = "high", maxSteps = 1),
            s.copy(a11y = true, wakeOn = true, voiceprint = true, speakerVerify = true, lockStrict = true, smartCallReady = true, files = true,
                bubblePct = 40, wakeSens = 100, bargeIn = "auto", accent = "sapphire", chatBg = "photo"),
            s.copy(model = "gemini-" + "x".repeat(80), quickModel = "q".repeat(60), proxy = "https://" + "p".repeat(120) + ".example.com",
                wakePhrase = "یک اسم خیلی خیلی طولانی برای بیدارباش", city = "شهری با اسم بسیار طولانی در استان", memItems = 9999, activeTasks = 999,
                versionName = "2.30.2", versionCode = 89, bubblePct = 100, wakeSens = 0),
        )
    }

    private fun exercise(v: SettingsCanvasView) {
        v.insetTop = 63; v.insetBottom = 126
        v.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, W, H)
        val bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bm))
        assertTrue("no touch regions", v.hits.isNotEmpty())
        for (h in v.hits.toList()) {
            h.action()
            h.drag?.let { d -> d(h.r.left); d(h.r.centerX()); d(h.r.right); d(-50f); d(W + 50f) }
        }
        v.draw(Canvas(bm))   // دوباره، بعد از لمس‌ها
    }

    @Test fun allSettingsPagesBuildDrawAndTap() {
        val a = activity()
        for (env in envs()) {
            exercise(SettingsHomeView(a, env, actions, footerText = "ولورا ${env.versionName}"))
            for (s in SettingsCatalog.SECTIONS) exercise(SettingsSectionView(a, s, env, actions, orbs = emptyList(), footerSample = false))
        }
        assertTrue(calls.any { it.startsWith("open:") })
        assertTrue(calls.any { it.startsWith("set:") })
    }

    @Test fun searchNeverThrows() {
        val queries = listOf("", " ", "ص", "صدا", "صِدا", "ي", "ك", "‌", "wake", "WAKE", "Gemini", "۱۲", "12", "(", "[", "{", "*", "\\", ".*", "?", "لحن", "x".repeat(300))
        val a = activity()
        for (q in queries) {
            SettingsSearch.norm(q)
            SettingsSearch.filter(q)
            exercise(SettingsHomeView(a, SettingsEnv.SAMPLE, actions).also { it.query = q })
        }
    }

    @Test fun drawerBuildsDrawsAndTaps() {
        val a = activity()
        val seen = ArrayList<String>()
        for (need in listOf(0, 1, 9, 99)) {
            val d = VeloraDrawerView(a, need, "2.30.2", object : VeloraDrawerView.Callbacks {
                override fun newChat() { seen.add("new") }; override fun home() { seen.add("home") }; override fun personalize() { seen.add("p") }
                override fun memory() { seen.add("m") }; override fun scheduled() { seen.add("s") }; override fun actionLog() { seen.add("log") }
                override fun settings() { seen.add("set") }; override fun about() { seen.add("about") }; override fun close() { seen.add("close") }
            })
            for (o in listOf(0f, 0.5f, 1f)) { d.open = o; exercise(d) }
        }
        assertTrue(seen.containsAll(listOf("new", "set", "close")))
    }
}
