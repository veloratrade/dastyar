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
        // تشخیص: ویژگی‌های EditText و رسم جداگانه‌اش (رنگ متن در نما تیره دیده شد)
        val e = m.input
        val info = StringBuilder()
        fun dump(tag: String, x: android.widget.EditText) {
            info.append("$tag text='${x.text}' size=${x.textSize} color=${Integer.toHexString(x.currentTextColor)} hint=${Integer.toHexString(x.currentHintTextColor)} ")
            info.append("shadowR=${x.shadowRadius} shadowC=${Integer.toHexString(x.shadowColor)} alpha=${x.alpha} enabled=${x.isEnabled} w=${x.width} h=${x.height} ")
            info.append("layoutW=${x.layout?.width} lines=${x.layout?.lineCount} lineLeft=${x.layout?.getLineLeft(0)} lineRight=${x.layout?.getLineRight(0)} scrollX=${x.scrollX} scrollY=${x.scrollY} ")
            info.append("hFade=${x.isHorizontalFadingEdgeEnabled} vFade=${x.isVerticalFadingEdgeEnabled} gravity=${x.gravity} layer=${x.layerType} bg=${x.background} fg=${x.foreground} paintAlpha=${x.paint.alpha} paintColor=${Integer.toHexString(x.paint.color)}\n")
        }
        dump("main", e)
        val solo = Bitmap.createBitmap(e.width.coerceAtLeast(1), e.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(solo).also { it.drawColor(Color.BLACK); e.draw(it) }
        out("diag_main_input.png").outputStream().use { solo.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val plain = android.widget.EditText(a).apply { setText("سلام دنیا"); setTextColor(Color.WHITE); textSize = 20f; background = null }
        plain.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY)); plain.layout(0, 0, 600, 120)
        dump("plain", plain)
        val pb = Bitmap.createBitmap(600, 120, Bitmap.Config.ARGB_8888); Canvas(pb).also { it.drawColor(Color.BLACK); plain.draw(it) }
        out("diag_plain_input.png").outputStream().use { pb.compress(Bitmap.CompressFormat.PNG, 100, it) }
        out("diag_input.txt").writeText(info.toString())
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
}
