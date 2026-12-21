package ir.dastyar.agent

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * ۲.۲۹.۳: تست کلیک هر عنصر لمس‌پذیر روی همان کلاس‌های صفحه که برنامه نشان می‌دهد (VeloraMainScreen، VeloraChatScreen،
 * PersonalizePage) با کال‌بک‌های ضبط‌کننده و لمس واقعی: `root.dispatchTouchEvent(DOWN/UP)` در مرکز مستطیل سراسری هر عنصر،
 * تا ترتیب لایه‌ها (محتوا ← اُرب/پرده ← نوار ورودی) هم آزموده شود. گرافیک LEGACY (روی aarch64 و CI هر دو اجرا می‌شود).
 * MainActivity خودش اجرا نمی‌شود (Prefs = Keystore)؛ نگاشت کال‌بک ← کار در V2293Test (OrbTap/MusicTap/ShortcutAsk…) آزموده است.
 */
@RunWith(RobolectricTestRunner::class)
// Conscrypt بومی روی aarch64 (sandbox) نیست؛ این تست شبکه/TLS ندارد
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
class ClickTargetsTest {
    private val W = 1080; private val H = 2400

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also {
        it.setTheme(R.style.Theme_Dastyar); it.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun attach(a: Activity, root: View) {
        a.setContentView(root, ViewGroup.LayoutParams(W, H))
        layout(root)
        ShadowLooper.idleMainLooper()
        layout(root)
    }

    private fun layout(root: View) {
        root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, W, H)
    }

    /** مرکز [v] در مختصات [root] (جمع جای والدها) */
    private fun center(root: View, v: View, fx: Float = 0.5f, fy: Float = 0.5f): Pair<Float, Float> {
        var x = v.width * fx; var y = v.height * fy
        var cur: View = v
        while (cur !== root) {
            x += cur.left + cur.translationX - (cur.parent as View).scrollX
            y += cur.top + cur.translationY - (cur.parent as View).scrollY
            cur = cur.parent as View
        }
        return x to y
    }

    private fun tap(root: View, x: Float, y: Float, holdMs: Long = 0) {
        val t = SystemClock.uptimeMillis()
        root.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        if (holdMs > 0) ShadowLooper.idleMainLooper(holdMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.dispatchTouchEvent(MotionEvent.obtain(t, t + maxOf(holdMs, 50), MotionEvent.ACTION_UP, x, y, 0))
        ShadowLooper.idleMainLooper()
    }

    private fun tapView(root: View, v: View, holdMs: Long = 0, fx: Float = 0.5f, fy: Float = 0.5f) { val (x, y) = center(root, v, fx, fy); tap(root, x, y, holdMs) }

    private fun findByDesc(v: View, pred: (String) -> Boolean): View? {
        if (v.contentDescription?.toString()?.let(pred) == true) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findByDesc(v.getChildAt(i), pred)?.let { return it }
        return null
    }

    private class Rec : VeloraMainScreen.Callbacks() {
        val calls = ArrayList<String>()
        override fun settings() { calls += "settings" }
        override fun chat() { calls += "chat" }
        override fun stop() { calls += "stop" }
        override fun emblem() { calls += "emblem" }
        override fun orbTap() { calls += "orbTap" }
        override fun scrimTap() { calls += "scrimTap" }
        // ۲.۳۲.۱۲ §30: لمس اُرب/پرده با مدت و اندازه (تصمیم در OrbTouch)
        override fun orbGesture(downMs: Long, pointers: Int, touchMajorDp: Float, size: Float, inOrb: Boolean) { calls += if (inOrb) "orbGesture" else "scrimGesture" }
        override fun weather() { calls += "weather" }
        override fun weatherLong() { calls += "weatherLong" }
        override fun music() { calls += "music" }
        override fun musicToggle() { calls += "musicToggle" }
        override fun alarm() { calls += "alarm" }
        override fun shortcut(s: HomeWidgets.Shortcut) { calls += "shortcut:${s.name}" }
        override fun mic() { calls += "mic" }
        override fun send() { calls += "send" }
        override fun a11y() { calls += "a11y" }
        override fun capsule() { calls += "capsule" }
    }

    private fun main(a: Activity, cb: Rec): VeloraMainScreen {
        val m = VeloraMainScreen(a, VeloraLook.Look(), cb)
        m.root.insetTop = (24 * a.resources.displayMetrics.density).toInt(); m.root.insetBottom = (48 * a.resources.displayMetrics.density).toInt()
        m.setMusic("Day Night 05", "— ???", playing = true, idle = false)
        attach(a, m.root)
        return m
    }

    private fun once(cb: Rec, expected: String, block: () -> Unit) {
        cb.calls.clear(); block()
        assertEquals("tap should reach exactly «$expected»", listOf(expected), cb.calls)
    }

    @Test fun mainScreen_everyTargetReachesItsCallback_atRest() {
        val a = activity(); val cb = Rec(); val m = main(a, cb)
        val r = m.root
        once(cb, "settings") { tapView(r, m.settingsBtn) }
        once(cb, "chat") { tapView(r, m.chatBtn) }
        val emblemHit = findByDesc(r) { it.startsWith("ولورا؛") }!!
        once(cb, "emblem") { tapView(r, emblemHit) }
        once(cb, "weather") { tapView(r, m.weatherCard, fx = 0.3f, fy = 0.6f) }
        // ماه/خورشید روی کارت: لمس به کارت می‌رسد
        once(cb, "weather") { tapView(r, m.wxArt) }
        once(cb, "musicToggle") { tapView(r, m.playDisc) }
        // کارت آهنگ بیرون از دیسک (۲.۲۹.۲ هنگام پخش هیچ کاری نمی‌کرد؛ نگاشت در MusicTap)
        once(cb, "music") { tapView(r, m.musicCard, fx = 0.85f, fy = 0.2f) }
        once(cb, "alarm") { tapView(r, m.alarmCard, fx = 0.5f, fy = 0.25f) }
        for (s in HomeWidgets.Shortcut.values()) {
            val icon = findByDesc(r) { it == s.fa }!!
            once(cb, "shortcut:${s.name}") { tapView(r, icon) }
        }
        once(cb, "mic") { tapView(r, m.mic) }
        // جای خالی کپسول (موج) ← کادر متن فوکوس می‌گیرد
        once(cb, "capsule") { tapView(r, m.wave) }
        assertTrue("capsule tap focuses the input", m.input.hasFocus())
        // متن دارد ← همان حلقه ارسال است
        m.input.setText("سلام"); m.inputText(true)
        once(cb, "send") { tapView(r, m.mic) }
        once(cb, "send") { m.input.onEditorAction(EditorInfo.IME_ACTION_SEND) }
    }

    @Test fun mainScreen_weatherLongPress() {
        val a = activity(); val cb = Rec(); val m = main(a, cb)
        cb.calls.clear()
        tapView(m.root, m.weatherCard, holdMs = 800, fx = 0.3f, fy = 0.6f)
        assertTrue(cb.calls.toString(), cb.calls.contains("weatherLong"))
        assertTrue("long press must not also tap", !cb.calls.contains("weather"))
    }

    @Test fun mainScreen_stopAndA11yBanner() {
        val a = activity(); val cb = Rec(); val m = main(a, cb)
        m.setRunning(true); layout(m.root)
        once(cb, "stop") { tapView(m.root, m.stopBtn) }
        m.setRunning(false)
        m.showA11y(true); layout(m.root)
        once(cb, "a11y") { tapView(m.root, m.a11yBanner) }
    }

    /** ریشه‌ی «دکمه‌ها کار نمی‌کنند»: وقتی اُرب بیرون است، لمس روی دکمه به خود دکمه می‌رسد؛ ۲.۳۲.۱۲ §30: پرده فقط اُرب را برمی‌گرداند (گفت‌وگو بسته نمی‌شود). */
    /** ۲.۳۲.۱۴ §46 (ScreenTap): وقتی اُرب وسط است لمس پرده فقط اُرب را به سربرگ می‌برد و به دکمه‌ی زیرش نمی‌رسد (diag 105–110) */
    @Test fun orbOut_tapOnControlOnlyDocksOrb() {
        val a = activity(); val cb = Rec(); val m = main(a, cb)
        m.orb.setProgressForTest(1f)
        cb.calls.clear(); tapView(m.root, m.settingsBtn)
        assertEquals(listOf("scrimGesture"), cb.calls)
        cb.calls.clear(); tapView(m.root, m.chatBtn)
        assertEquals(listOf("scrimGesture"), cb.calls)
        val call = findByDesc(m.root) { it == HomeWidgets.Shortcut.CALL.fa }!!
        cb.calls.clear(); tapView(m.root, call)
        assertEquals(listOf("scrimGesture"), cb.calls)
        // روی خود اُرب: فقط یک لمس اُرب (مدت/اندازه به OrbTouch)
        val f = m.fit!!
        val cx = f.w / 2f; val cy = f.top + (f.inputTop - f.top) * VeloraSpec.ORB_LISTEN_CY_FRAC
        cb.calls.clear(); tap(m.root, cx, cy)
        assertEquals(listOf("orbGesture"), cb.calls)
        // نوار ورودی زنده می‌ماند
        once(cb, "mic") { tapView(m.root, m.mic) }
    }

    // ───────── گفت‌وگو
    private class ChatRec : VeloraChatScreen.Callbacks() {
        val calls = ArrayList<String>()
        override fun menu(anchor: View) { calls += "menu" }
        override fun settings() { calls += "settings" }
        override fun home() { calls += "home" }
        override fun mic() { calls += "mic" }
        override fun micLong() { calls += "micLong" }
        override fun send() { calls += "send" }
        override fun copy(text: String) { calls += "copy:$text" }
        override fun speak(text: String) { calls += "speak:$text" }
    }

    @Test fun chatScreen_everyTarget() {
        val a = activity(); val cb = ChatRec()
        val c = VeloraChatScreen(a, VeloraLook.Look(), cb)
        c.root.insetTop = 63; c.root.insetBottom = 126
        c.setMessages(listOf(ChatMessage("user", "برام آهنگ بذار."), ChatMessage("assistant", "آهنگ داره پخش می‌شه.")))
        attach(a, c.root)
        c.scroll.scrollTo(0, c.list.height); layout(c.root)
        val r = c.root
        fun one(exp: String, block: () -> Unit) { cb.calls.clear(); block(); assertEquals(listOf(exp), cb.calls) }
        one("menu") { tapView(r, findByDesc(r) { it == "منو" }!!) }
        // ۲.۳۲.۱۴ (صاحب پروژه): سربرگ گفت‌وگو چرخ‌دنده ندارد؛ تنظیمات از منوی ≡
        assertNull(findByDesc(r) { it == "تنظیمات" })
        one("home") { tapView(r, findByDesc(r) { it == "برگشت به خانه" }!!) }
        one("mic") { tapView(r, c.mic) }
        cb.calls.clear(); tapView(r, c.mic, holdMs = 800); assertTrue(cb.calls.toString(), cb.calls.contains("micLong"))
        one("send") { tapView(r, c.sendBtn) }
        one("send") { c.input.onEditorAction(EditorInfo.IME_ACTION_SEND) }
        val copy = findByDesc(r) { it == "کپی متن" }!!
        val speak = findByDesc(r) { it == "خواندن با صدا" }!!
        one("copy:آهنگ داره پخش می‌شه.") { tapView(r, copy) }
        one("speak:آهنگ داره پخش می‌شه.") { tapView(r, speak) }
        // ۲.۲۹.۳: ناحیه‌ی لمس کپی/بلندگو ≥ ۴۸dp و بی هم‌پوشانی
        val min = (48 * a.resources.displayMetrics.density).toInt() - 1
        assertTrue("copy hit ${copy.width}x${copy.height}", copy.width >= min && copy.height >= min)
        assertTrue("speak hit ${speak.width}x${speak.height}", speak.width >= min && speak.height >= min)
        assertTrue("hit areas must not overlap", copy.right <= speak.left || speak.right <= copy.left)
    }

    // ───────── شخصی‌سازی
    @Test fun personalize_backHitAreaAndTiles() {
        val a = activity()
        val calls = ArrayList<String>()
        var saved: VeloraLook.Look? = null
        val page = PersonalizePage(a, VeloraLook.Look(), object : PersonalizePage.Host {
            override fun back() { calls += "back" }
            override fun pickPhoto() { calls += "pick" }
            override fun saved(l: VeloraLook.Look) { saved = l }
        })
        attach(a, page.root)
        page.setInsetsForTest(63, 126); layout(page.root); ShadowLooper.idleMainLooper(); layout(page.root)
        val back = page.backHit!!
        val min = (PersonalizePage.BACK_MIN_DP * a.resources.displayMetrics.density).toInt()
        assertTrue("back hit ${back.width}x${back.height} < ${min}px", back.width >= min && back.height >= min)
        tapView(page.root, back); assertEquals(listOf("back"), calls)
        // لمس لبه‌ی بیرونی ناحیه (نه خود ‹) هم بازگشت است
        calls.clear(); tapView(page.root, back, fx = 0.95f, fy = 0.1f); assertEquals(listOf("back"), calls)
        val photo = findByDesc(page.root) { it.startsWith("پس‌زمینه: عکس من") }!!
        calls.clear(); tapView(page.root, photo); assertEquals(listOf("pick"), calls)
        val preset = findByDesc(page.root) { it.startsWith("پس‌زمینه:") && !it.contains("عکس من") && !it.contains("انتخاب‌شده") }!!
        tapView(page.root, preset)
        assertTrue("tile tap saves a new background: $saved", saved != null && saved!!.chatBg != "default")
    }
}
