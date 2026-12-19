package ir.dastyar.agent

import android.app.Activity
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * ۲.۲۹.۱: نمای صفحه‌ی اصلی و گفت‌وگو از اجزای واقعی برنامه (LuxeHome، IosHome.widgets، UiKit) با داده‌ی نمونه، با گرافیک بومی Robolectric.
 * فقط با VELORA_SHOT=1 اجرا می‌شود (در CI رد می‌شود). خروجی: out/main_screen.png و out/chat_screen.png.
 * توجه: خود MainActivity اجرا نمی‌شود (Prefs با Android Keystore رمزگذاری است و Robolectric آن را ندارد)؛ ترکیب همان سازنده‌های buildHome/buildChat است.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi", application = android.app.Application::class)
class ScreenRenderTest {
    private fun out(name: String) = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it.parentFile!! else it }.resolve("out/$name").also { it.parentFile!!.mkdirs() }

    private fun shoot(root: View, name: String) {
        val w = 1080; val h = 2340
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(android.graphics.Canvas(bm))
        out(name).outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun activity(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also {
        it.setTheme(R.style.Theme_Dastyar); it.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    @Test fun mainScreen() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val a = activity(); val ctx = a
        fun dp(v: Int) = UiKit.dp(ctx, v)
        val frame = FrameLayout(ctx).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL }
        frame.addView(LuxeHome.Backdrop(ctx), FrameLayout.LayoutParams(-1, -1))
        val root = UiKit.column(ctx)
        fun goldRound(res: Int) = ImageView(ctx).apply {
            setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
            background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null); val p = dp(14); setPadding(p, p, p, p)
        }
        val top = FrameLayout(ctx).apply { setPadding(dp(14), dp(10), dp(14), 0) }
        top.addView(ImageView(ctx).apply { setImageResource(R.drawable.velora_logo); scaleType = ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(dp(112), dp(112), Gravity.CENTER_HORIZONTAL))
        val tl = UiKit.row(ctx).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        tl.addView(goldRound(R.drawable.ic_settings), LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(8) })
        tl.addView(goldRound(R.drawable.ic_chat), LinearLayout.LayoutParams(dp(52), dp(52)))
        top.addView(tl, FrameLayout.LayoutParams(-2, -2, Gravity.LEFT or Gravity.TOP))
        root.addView(top)
        val body = UiKit.column(ctx).apply { gravity = Gravity.CENTER_HORIZONTAL }
        val st = UiKit.row(ctx).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(6), dp(16), dp(6)); background = UiKit.rounded("#99100E0A", 20, ctx, "#33D4AF37") }
        st.addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(UiKit.c(UiKit.SUCCESS)) } }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) })
        st.addView(UiKit.text(ctx, "آماده‌ام", 16f, UiKit.SUCCESS, true))
        body.addView(FrameLayout(ctx).apply { addView(st, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        body.addView(UiKit.text(ctx, "اسکرین‌شات گرفتم و توی گالری ذخیره شد.", 23f, UiKit.TEXT, true).apply { gravity = Gravity.CENTER; setPadding(dp(24), dp(14), dp(24), 0) }, LinearLayout.LayoutParams(-1, -2))
        body.addView(UiKit.row(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(12), dp(16), 0)
            addView(LuxeHome.rule(ctx, false), LinearLayout.LayoutParams(0, dp(8), 1f))
            addView(UiKit.text(ctx, "اسکرین‌شات انجام شد.", 15f, UiKit.PRIMARY2).apply { setPadding(dp(10), 0, dp(10), 0) })
            addView(LuxeHome.rule(ctx, true), LinearLayout.LayoutParams(0, dp(8), 1f))
        }, LinearLayout.LayoutParams(-1, -2))
        val w = IosHome.widgets(ctx, {}, {}, {}, {}, {}, {})
        w.clockTime.text = HomeWidgets.clock(21, 56); w.clockDate.text = "شنبه ۲۸ آذر"
        IosHome.showWeather(w, HomeWidgets.Weather(5, 0, false), "تهران")
        w.alarmText.text = "فردا ۷:۰۰"
        w.musicTitle.text = "Day Night 05"; w.musicSub?.text = "آهنگ رقص"; w.musicArt?.playing = false
        body.addView(w.root, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = UiKit.row(ctx).apply { background = LuxeHome.GlassCard(ctx, 34f, true); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(6), dp(6), dp(6)) }
        bar.addView(UiKit.text(ctx, "از ولورا بپرسید…", 15f, UiKit.MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(LuxeHome.Wave(ctx), LinearLayout.LayoutParams(dp(80), dp(40)).apply { marginEnd = dp(8) })
        bar.addView(goldRound(R.drawable.ic_mic).apply { val p = dp(19); setPadding(p, p, p, p) }, LinearLayout.LayoutParams(dp(64), dp(64)))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(6), dp(16), dp(20)) })
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))
        shoot(frame, "main_screen.png")
    }

    @Test fun chatScreen() {
        assumeTrue(System.getenv("VELORA_SHOT") == "1")
        val ctx = activity()
        fun dp(v: Int) = UiKit.dp(ctx, v)
        val root = UiKit.column(ctx).apply { background = LuxeHome.ChatBackdrop(ctx); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun goldRound(res: Int) = ImageView(ctx).apply {
            setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
            background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null); val p = dp(13); setPadding(p, p, p, p)
        }
        val top = FrameLayout(ctx).apply { setPadding(dp(14), dp(10), dp(14), dp(4)) }
        top.addView(ImageView(ctx).apply { setImageResource(R.drawable.velora_logo); scaleType = ImageView.ScaleType.FIT_CENTER }, FrameLayout.LayoutParams(dp(92), dp(92), Gravity.CENTER_HORIZONTAL))
        top.addView(goldRound(R.drawable.ic_menu), FrameLayout.LayoutParams(dp(50), dp(50), Gravity.LEFT or Gravity.TOP))
        top.addView(goldRound(R.drawable.ic_settings), FrameLayout.LayoutParams(dp(50), dp(50), Gravity.RIGHT or Gravity.TOP))
        root.addView(top)
        val list = UiKit.column(ctx).apply { setPadding(dp(12), dp(4), dp(12), dp(16)) }
        val maxW = (1080 * 0.72).toInt()
        fun user(t: String) {
            val r = UiKit.row(ctx).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
            r.addView(UiKit.text(ctx, t, 15f).apply { background = LuxeHome.bubble(ctx, true); setPadding(dp(14), dp(10), dp(14), dp(10)); maxWidth = maxW })
            r.addView(LuxeHome.userAvatar(ctx, 38), LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) })
            list.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        fun bot(t: String) {
            val r = UiKit.row(ctx).apply { gravity = Gravity.TOP; setPadding(0, dp(12), 0, 0) }
            r.addView(UiKit.logoBadge(ctx, 38).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) })
            val col = UiKit.column(ctx).apply { background = LuxeHome.bubble(ctx, false); setPadding(dp(14), dp(10), dp(10), dp(2)) }
            col.addView(UiKit.text(ctx, t, 15f).apply { maxWidth = maxW })
            val tools = UiKit.row(ctx)
            listOf(R.drawable.ic_copy, R.drawable.ic_volume).forEach { res ->
                tools.addView(ImageView(ctx).apply { setImageResource(res); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2)); val p = dp(9); setPadding(p, p, p, p) }, LinearLayout.LayoutParams(dp(38), dp(38)))
            }
            col.addView(tools)
            r.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            list.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        user("هوا چطوره؟"); bot("الان تهران صاف است و ۵ درجه."); user("برام آهنگ بذار")
        bot("آهنگ «Day Night 05» داره پخش می‌شه."); user("یه اسکرین‌شات بگیر"); bot("اسکرین‌شات گرفتم و ذخیره شد.")
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val bar = UiKit.row(ctx).apply { background = LuxeHome.GlassCard(ctx, 34f, true); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        bar.addView(ImageView(ctx).apply { setImageResource(R.drawable.ic_send); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2)); val p = dp(13); setPadding(p, p, p, p) }, LinearLayout.LayoutParams(dp(52), dp(52)))
        bar.addView(UiKit.text(ctx, "از ولورا بپرسید…", 15f, UiKit.MUTED), LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(LuxeHome.Wave(ctx), LinearLayout.LayoutParams(dp(64), dp(36)).apply { marginEnd = dp(6) })
        bar.addView(MicButton(ctx).apply { background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null) }, LinearLayout.LayoutParams(dp(60), dp(60)))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(16)) })
        shoot(root, "chat_screen.png")
    }
}
