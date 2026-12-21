package ir.dastyar.agent

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * ۲.۲۹.۲: نمای واقعی صفحه‌ها — همان کلاس‌هایی که برنامه نشان می‌دهد (VeloraMainScreen، VeloraChatScreen، PersonalizePage)
 * با داده‌ی همان پیش‌نمایش‌های تأییدشده (fit.py → DATA / compose.CHAT_MSGS)، با گرافیک بومی Robolectric (فقط لینوکس x86_64).
 * فقط با VELORA_SHOT=1 اجرا می‌شود. صفحه: ۱۰۸۰×۲۴۰۰ با ۴۲۰dpi (۴۱۱×۹۱۴dp)، نوار وضعیت ۲۴dp و ناوبری سه‌دکمه‌ای ۴۸dp
 * (بدترین حالت؛ همان قاب پیش‌نمایش‌ها). خروجی در out/: main_screen.png، chat_screen.png، main_listening.png،
 * personalize.png، chat_rose.png.
 * MainActivity خودش اجرا نمی‌شود (Prefs با Android Keystore رمزگذاری است و Robolectric آن را ندارد)؛ MainActivity همین
 * کلاس‌ها را می‌سازد و فقط داده‌ی زنده و کلیک‌ها را وصل می‌کند.
 * محدودیت: RenderEffect (محو پشت اُرب، اندروید ۱۲+) فقط در رسم سخت‌افزاری اعمال می‌شود و در این نما نیست؛ پرده‌ی تیره هست.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-night-420dpi", application = android.app.Application::class)
class ScreenRenderTest {
    private val W = 1080; private val H = 2400
    private fun root() = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }
    private fun out(name: String) = root().resolve("out/$name").also { it.parentFile!!.mkdirs() }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also {
        it.setTheme(R.style.Theme_Dastyar); it.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun density(a: Activity) = a.resources.displayMetrics.density
    private fun bars(a: Activity) = Pair((24 * density(a)).toInt(), (48 * density(a)).toInt())

    /** نوار وضعیت و ناوبری سه‌دکمه‌ای ساده (مثل fit.status_bar / nav_bar) تا با پیش‌نمایش‌ها هم‌قاب باشد */
    private fun systemBars(c: Canvas, a: Activity) {
        val (top, bot) = bars(a); val d = density(a)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.argb(70, 0, 0, 0); c.drawRect(0f, 0f, W.toFloat(), top.toFloat(), p)
        p.color = Color.argb(200, 0, 0, 0); c.drawRect(0f, (H - bot).toFloat(), W.toFloat(), H.toFloat(), p)
        p.color = Color.WHITE; p.textSize = 14 * d; p.typeface = VeloraType.medium(a)
        c.drawText("۲۱:۵۶", 16 * d, top / 2f + 5 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f * d; p.color = Color.rgb(225, 225, 225)
        val cy = H - bot / 2f
        c.drawPath(android.graphics.Path().apply { moveTo(W * .25f - 8 * d, cy); lineTo(W * .25f + 6 * d, cy - 8 * d); lineTo(W * .25f + 6 * d, cy + 8 * d); close() }, p)
        c.drawCircle(W * .5f, cy, 8 * d, p)
        c.drawRoundRect(RectF(W * .75f - 7 * d, cy - 7 * d, W * .75f + 7 * d, cy + 7 * d), 2 * d, 2 * d, p)
    }

    private fun shoot(a: Activity, root: View, name: String) {
        root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, W, H)
        // دور دوم: متن‌هایی که اندازه‌شان در اندازه‌گیری اول از fit تعیین شد
        root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, W, H)
        val bm = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        root.draw(c)
        systemBars(c, a)
        out(name).outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun main(a: Activity, look: VeloraLook.Look = VeloraLook.Look()): VeloraMainScreen {
        val m = VeloraMainScreen(a, look)
        val (top, bot) = bars(a)
        m.root.insetTop = top; m.root.insetBottom = bot
        m.setStatus("آماده‌ام", VeloraSpec.TEXT.getValue("status").color)
        m.setBig("هوای فردا تهران چطوره؟", dim = false)
        m.setSub("فردا آفتابی، حداکثر ۹ درجه.")
        m.setWeather("۵°", "صاف - تهران", day = false)
        m.setClock("۲۱:۵۶", "شنبه ۲۸ آذر")
        m.setMusic("Day Night 05", "— ??? @A_29_Dance", playing = false, idle = false)
        m.setAlarm("فردا ۷:۰۰", has = true)
        return m
    }

    @Test fun mainScreen() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        val m = main(a)
        shoot(a, m.root, "main_screen.png")
        val f = m.fit!!
        println("VELORA_FIT main s=${f.s} sFit=${f.sFit} slack=${f.slack} overflow=${f.overflow} bands=${f.bandY}")
        assert(f.overflow <= 0.5f) { "main screen overflows by ${f.overflow}px" }
    }

    /** متن تایپ‌شده در نوار ورودی (رنگ متن و دکمه‌ی ارسال داخل حلقه) */
    @Test fun mainTyping() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        val m = main(a)
        m.input.setText("برام آهنگ آروم بذار"); m.inputText(true)
        shoot(a, m.root, "main_typing.png")
        // متن باید داخل کادر چیده شده باشد (نه اسکرول افقی در عرض ۱۰۴۸۵۷۶ — اشکالی که در نمای دور ۳ دیده شد)
        assert((m.input.layout?.width ?: 0) <= m.input.width) { "input layout is horizontally scrolling: ${m.input.layout?.width}" }

    }

    @Test fun mainListening() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        val m = main(a)
        m.setStatus("دارم گوش می‌دم…", VeloraSpec.TEXT.getValue("status").color)
        m.orb.status = "گوش می‌دم…"; m.orb.partial = "یه آهنگ آروم بذار…"; m.orb.level = 0.85f
        m.orb.frozenMs = 0L   // قوس از −۱۲۰° تا −۱۰° مثل پیش‌نمایش
        m.wave.active = true
        floatArrayOf(.2f, .45f, .7f, .9f, .55f, 1.0f, .8f, .95f, .6f, .75f, .5f, .62f, .4f, .3f, .2f, .12f).forEach { m.wave.push(it) }
        // اول چیدمان (عکس محوِ پشت اُرب از محتوای چیده‌شده گرفته می‌شود)، بعد اُرب
        m.root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        m.root.layout(0, 0, W, H)
        m.orb.setProgressForTest(1f)
        shoot(a, m.root, "main_listening.png")
    }

    /** ۲.۲۹.۳: گوی انتخابی کاربر (دود طلایی) به‌جای نشان در اُرب وسط (cross-fade کامل در k=۱) */
    @Test fun mainListeningOrb() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        val m = main(a)
        m.setStatus("دارم گوش می‌دم…", VeloraSpec.TEXT.getValue("status").color)
        m.orb.status = "گوش می‌دم…"; m.orb.partial = "یه آهنگ آروم بذار…"; m.orb.level = 0.85f
        m.orb.frozenMs = 0L
        m.setOrbArt(OrbArt.bitmap(a, "smoke", (W * VeloraSpec.ORB_LISTEN_D_FRAC_W).toInt(), OrbTint.ORIGINAL))
        m.root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        m.root.layout(0, 0, W, H)
        m.orb.setProgressForTest(1f)
        shoot(a, m.root, "main_listening_orb.png")
    }

    @Test fun chatScreen() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        shoot(a, chat(a, VeloraLook.Look()).root, "chat_screen.png")
    }

    @Test fun chatRose() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        shoot(a, chat(a, VeloraLook.Look(accent = VeloraLook.Accent.ROSE)).root, "chat_rose.png")
    }

    private fun chat(a: Activity, look: VeloraLook.Look): VeloraChatScreen {
        val c = VeloraChatScreen(a, look)
        val (top, bot) = bars(a)
        c.root.insetTop = top; c.root.insetBottom = bot
        c.setMessages(listOf(
            "user" to "چقدر دهه؟", "user" to "سرچ کار کنین.", "user" to "صدا ضبط کن مکالمم تو گوگل‌رستو، ببینین، شو داخلش.",
            "user" to "برام آهنگ بذار.", "bot" to "پخش «Day Night 05 – ??? @A_z9_Danc»", "user" to "بگیر",
            "bot" to "آهنگ «Day Night» داره پخش می‌شه.", "user" to "اهنگ، بگیر، من یه لحظه تو را فکر می‌کنم.",
            "bot" to "اسکرین‌شات گرفتم و ذخیره شد."
        ).map { ChatMessage(it.first, it.second) })
        // فهرست چسبیده به پایین: ScrollView در نمای ثابت باید به ته برود
        c.root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        c.root.layout(0, 0, W, H)
        c.scroll.scrollTo(0, c.list.height)
        return c
    }

    @Test fun personalize() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        // عکس نمونه‌ی همان پیش‌نمایش (ساخته‌ی هوش مصنوعی)؛ در برنامه از Photo Picker کپی می‌شود
        val src = root().resolve("design/personalize/sample_user_photo.png")
        val photo = File(a.filesDir, "chat_bg.jpg")
        android.graphics.BitmapFactory.decodeFile(src.path)!!.compress(Bitmap.CompressFormat.JPEG, 90, photo.outputStream())
        val look = VeloraLook.Look(chatBg = "photo", photoPath = photo.path, blurPct = 40, dimPct = 55, bubblePct = 85)
        val page = PersonalizePage(a, look, object : PersonalizePage.Host { override fun back() {}; override fun pickPhoto() {}; override fun saved(l: VeloraLook.Look) {} })
        val (top, bot) = bars(a)
        page.root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        page.root.layout(0, 0, W, H)
        page.setInsetsForTest(top, bot)
        page.root.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY))
        page.root.layout(0, 0, W, H)
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        shoot(a, page.root, "personalize.png")
    }

    // ───────── ۲.۳۰: تنظیمات و منوی ≡ طبق پیش‌نمایش تأییدشده‌ی v2 (design/settings-preview/*.png) با همان داده‌ی نمونه
    private val noop = object : SettingsActions {
        override fun back() {}; override fun openSection(id: String) {}; override fun item(id: String) {}
        override fun set(id: String, value: Any) {}; override fun review() {}
    }
    /** همان نسخه‌ای که پیش‌نمایش‌ها نشان می‌دهند تا مقایسه‌ی پیکسلی معنا داشته باشد */
    private val sample = SettingsEnv.SAMPLE.copy(versionName = "2.29.3", versionCode = 86)

    private fun settingsPage(a: Activity, v: SettingsCanvasView, name: String) {
        val (top, bot) = bars(a)
        v.insetTop = top; v.insetBottom = bot
        shoot(a, v, name)
        println("VELORA_SETTINGS $name minRowDp=${v.minRowDp} overflow=${v.overflowPx} hits=${v.hits.size}")
        assert(v.overflowPx <= 0.5f) { "$name overflows by ${v.overflowPx}px" }
        assert(v.minRowDp >= 48f || v.minRowDp == 0f) { "$name rows ${v.minRowDp}dp < 48dp" }
    }

    @Test fun settingsMain() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        settingsPage(a, SettingsHomeView(a, sample, noop, footerText = "پیش‌نمایش پیشنهادی ۲.۲۹.۳، وضعیت‌ها نمونه‌اند"), "settings_main.png")
    }

    @Test fun settingsSections() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        val px = (48 * a.resources.displayMetrics.density).toInt()
        val orbs = listOf(OrbCatalog.EMBLEM, "crescent_glass", "smoke", "crystal", "cres_liquidgold", "silk_champagne", "nightsky")
            .map { it to OrbArt.bitmap(a, it, px, OrbTint.ORIGINAL) }
        for (s in SettingsCatalog.SECTIONS)
            settingsPage(a, SettingsSectionView(a, s, sample, noop, orbs = orbs, footerSample = true), "settings_${s.id}.png")
    }

    @Test fun drawerMenu() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        val c = chat(a, VeloraLook.Look())
        val bm = Bitmap.createBitmap(W / 4, H / 4, Bitmap.Config.ARGB_8888)
        Canvas(bm).apply { scale(.25f, .25f); c.root.draw(this) }
        VeloraLook.boxBlur(bm, 2f)
        val d = VeloraDrawerView(a, SettingsState.needTotal(sample), "2.29.3", object : VeloraDrawerView.Callbacks {
            override fun newChat() {}; override fun home() {}; override fun personalize() {}; override fun memory() {}
            override fun scheduled() {}; override fun actionLog() {}; override fun settings() {}; override fun about() {}; override fun close() {}
        }).apply { backdrop = bm }
        settingsPage(a, d, "drawer_menu.png")
    }

    // ───── ۲.۳۲.۱۷ §97: پانویس نسخه روی گوشی کوچک (۳۶۰×۶۴۰dp، ۱۰۸۰×۱۹۲۰) — بالای صفحه و ته اسکرول؛ هرگز روی کارت‌ها
    private fun shootAt(a: Activity, v: SettingsCanvasView, name: String, end: Boolean) {
        val dm = a.resources.displayMetrics; val w = dm.widthPixels; val h = dm.heightPixels; val d = dm.density
        v.insetTop = (24 * d).toInt(); v.insetBottom = (48 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bm))
        if (end) { v.scrollToEndForTest(); v.draw(Canvas(bm)) }
        out(name).outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val gap = (v.footerRect.top - v.contentBottomPx) / d
        println("VELORA_FOOTER $name gap=${"%.1f".format(gap)}dp contentHeight=${v.contentHeightForTest}")
        assert(gap >= 6f) { "$name: version footer overlaps content (gap ${gap}dp)" }
    }

    @Config(sdk = [34], qualifiers = "w360dp-h640dp-night-xxhdpi", application = android.app.Application::class)
    @Test fun settingsSmallScreens() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        // هنرِ رمزگشایی‌شده با چگالی دیگر (xxhdpi) در حافظه‌ی مشترک VeloraLook نماند تا رندرهای تأییدشده‌ی ۴۲۰dpi دست نخورند
        VeloraLook.clearMemory()
        val a = activity()
        val env = sample.copy(versionName = "2.32.17", versionCode = 107)
        shootAt(a, SettingsHomeView(a, env, noop, footerText = "ولورا ۲.۳۲.۱۷، نسخه‌ی شخصی"), "settings_main_small.png", end = false)
        shootAt(a, SettingsHomeView(a, env, noop, footerText = "ولورا ۲.۳۲.۱۷، نسخه‌ی شخصی"), "settings_main_small_end.png", end = true)
        shootAt(a, VeloraDrawerView(a, SettingsState.needTotal(env), "2.32.17", object : VeloraDrawerView.Callbacks {
            override fun newChat() {}; override fun home() {}; override fun personalize() {}; override fun memory() {}
            override fun scheduled() {}; override fun actionLog() {}; override fun settings() {}; override fun about() {}; override fun close() {}
        }), "drawer_menu_small_end.png", end = true)
        VeloraLook.clearMemory()
    }

    // ───── ۲.۳۲.۱۵ §75: «گوی ولورا» پیش و پس از طراحی تازه (پیش = بازسازی دقیق buildOrbPicker ۲.۳۲.۱۴ در AlertDialog)
    private fun legacyOrbPicker(a: Activity, sel: String): View {
        val ctx = a
        val card = UiKit.card(a)
        val prev = VeloraOrb(a).apply { orbId = sel; bars = false; mode = OrbView.Mode.IDLE }
        card.addView(android.widget.FrameLayout(a).apply { addView(prev, android.widget.FrameLayout.LayoutParams(UiKit.dp(ctx, 168), UiKit.dp(ctx, 168), android.view.Gravity.CENTER)) },
            android.widget.LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 180)))
        card.addView(UiKit.text(a, OrbCatalog.byId(sel).fa, 15f, UiKit.PRIMARY2, true).apply { gravity = android.view.Gravity.CENTER }, android.widget.LinearLayout.LayoutParams(-1, -2))
        fun ring(v: View, on: Boolean) { v.background = if (on) android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(UiKit.dp(ctx, 2), UiKit.c(UiKit.PRIMARY2)) } else null }
        for (g in OrbCatalog.Group.values()) {
            card.addView(UiKit.text(a, g.fa, 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
            val row = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
            OrbCatalog.inGroup(g).forEach { o ->
                row.addView(UiKit.column(a).apply {
                    gravity = android.view.Gravity.CENTER_HORIZONTAL; setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4))
                    val fr = android.widget.FrameLayout(ctx).apply { setPadding(UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3))
                        addView(VeloraOrb(ctx).apply { orbId = o.id; bars = false; animate = false }, android.widget.FrameLayout.LayoutParams(UiKit.dp(ctx, 58), UiKit.dp(ctx, 58))) }
                    ring(fr, o.id == sel); addView(fr)
                    addView(UiKit.text(ctx, o.fa, 11f, UiKit.MUTED).apply { gravity = android.view.Gravity.CENTER; maxLines = 1; setPadding(0, UiKit.dp(ctx, 4), 0, 0) }, android.widget.LinearLayout.LayoutParams(UiKit.dp(ctx, 76), -2))
                })
            }
            card.addView(android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }
        card.addView(UiKit.text(a, "رنگ گوی", 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 14), 0, 0) })
        val tints = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
        OrbTint.ALL.forEach { t ->
            tints.addView(UiKit.column(a).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL; setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), UiKit.dp(ctx, 4), UiKit.dp(ctx, 2))
                val fr = android.widget.FrameLayout(ctx).apply { setPadding(UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3))
                    addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL
                        if (t.rgb == null) { colors = intArrayOf(UiKit.c("#F5D27A"), UiKit.c("#A78BFA"), UiKit.c("#3FD8C8")); gradientType = android.graphics.drawable.GradientDrawable.SWEEP_GRADIENT } else setColor(0xFF000000.toInt() or t.rgb!!) } },
                        android.widget.FrameLayout.LayoutParams(UiKit.dp(ctx, 30), UiKit.dp(ctx, 30))) }
                ring(fr, t.id == OrbTint.ORIGINAL); addView(fr)
                addView(UiKit.text(ctx, t.fa, 10f, UiKit.MUTED).apply { gravity = android.view.Gravity.CENTER; maxLines = 1; setPadding(0, UiKit.dp(ctx, 3), 0, 0) }, android.widget.LinearLayout.LayoutParams(UiKit.dp(ctx, 64), -2))
            })
        }
        card.addView(android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(tints) })
        // قاب AlertDialog: سربرگ خاکستری «گوی ولورا»، دکمه‌ی «بستن» پایین
        return android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(android.graphics.Color.rgb(20, 18, 15)); setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 60), UiKit.dp(ctx, 24), UiKit.dp(ctx, 60))
            addView(android.widget.TextView(a).apply { text = "گوی ولورا"; textSize = 20f; setTextColor(android.graphics.Color.WHITE); setBackgroundColor(android.graphics.Color.rgb(70, 70, 70)); setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 20), UiKit.dp(ctx, 24), UiKit.dp(ctx, 16)); gravity = android.view.Gravity.RIGHT },
                android.widget.LinearLayout.LayoutParams(-1, -2))
            addView(android.widget.ScrollView(a).apply { addView(card) }, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
            addView(android.widget.TextView(a).apply { text = "بستن"; textSize = 15f; setTextColor(UiKit.c(UiKit.PRIMARY2)); setBackgroundColor(android.graphics.Color.rgb(70, 70, 70)); setPadding(UiKit.dp(ctx, 24), UiKit.dp(ctx, 18), UiKit.dp(ctx, 24), UiKit.dp(ctx, 18)) },
                android.widget.LinearLayout.LayoutParams(-1, -2))
        }
    }

    @Test fun orbPickerBeforeAfter() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity()
        shoot(a, legacyOrbPicker(a, "smoke"), "orb_picker_before.png")
        val noop = object : OrbPicker.Callbacks { override fun pickOrb(id: String) {}; override fun pickTint(id: String) {}; override fun close() {} }
        val h = OrbPicker.build(a, "smoke", OrbTint.ORIGINAL, noop)
        all(h.root).filterIsInstance<OrbPicker.CircleTile>().forEach { t -> t.setSelectedNow(t.isSelected || (t.parent as View).isSelected) }
        val (top, _) = bars(a)
        h.root.setPadding(0, top, 0, 0)
        shoot(a, h.root, "orb_picker_after.png")
        // نمای پایین برگه (رنگ‌ها)
        val sv = all(h.root).filterIsInstance<android.widget.ScrollView>().first()
        sv.scrollTo(0, 100000)
        shoot(a, h.root, "orb_picker_after_bottom.png")
    }

    private fun all(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v); if (v is android.view.ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out
    }
}
