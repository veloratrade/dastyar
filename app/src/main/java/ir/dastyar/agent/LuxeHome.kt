package ir.dastyar.agent

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * ۲.۲۹.۱: صفحه‌ی اصلی «مشکی و طلایی» (طرح کاربر، ۲۰۲۶-۱۲-۱۹). همه‌ی هنرها با Canvas و بر پایه‌ی dp کشیده می‌شوند،
 * پس در هر تراکم صفحه تیزند (بی PNG کش‌آمده): موج‌های نور طلایی بالا و پایین، کارت شیشه‌ای با لبه و هاله‌ی طلایی،
 * و زمینه‌ی تصویری هر کارت (آسمان شب/روز/باران، صفحه‌ی ساعت عقربه‌ای، صفحه‌ی گرامافون و اکولایزر، زنگ و موج) با شفافیت کم
 * تا متن روی آن خوانا بماند.
 */
object LuxeHome {
    private const val G1 = "#FFF6DC8C"   // طلایی روشن
    private const val G2 = "#FFD4AF37"   // طلایی برند
    private const val G3 = "#FF8A6A1F"   // طلایی تیره

    fun dpf(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density

    // ───────── زمینه‌ی صفحه: مشکی با موج‌های نور طلایی بالا و پایین
    class Backdrop(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; setLayerType(LAYER_TYPE_SOFTWARE, null) }

        private fun glowStroke(c: Canvas, path: Path, w: Float, alphaMul: Float, x0: Float, x1: Float) {
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            val g = LinearGradient(x0, 0f, x1, 0f, intArrayOf(Color.TRANSPARENT, UiKit.c(G2), UiKit.c(G1), UiKit.c(G2), Color.TRANSPARENT),
                floatArrayOf(0f, .25f, .55f, .8f, 1f), Shader.TileMode.CLAMP)
            p.shader = g
            // هاله: خط پهن محو
            p.maskFilter = BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL); p.strokeWidth = w * 4; p.alpha = (70 * alphaMul).toInt()
            c.drawPath(path, p)
            p.maskFilter = null; p.strokeWidth = w; p.alpha = (230 * alphaMul).toInt()
            c.drawPath(path, p)
            p.shader = null; p.alpha = 255
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            c.drawColor(UiKit.c("#050505"))
            // نور گرم بالا و پایین
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(w * .5f, h * .05f, w * .9f, intArrayOf(UiKit.c("#2E3A2A10"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h * .45f, p)
            p.shader = RadialGradient(w * .5f, h * 1.02f, w * .95f, intArrayOf(UiKit.c("#40453210"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, h * .55f, w, h, p)
            p.shader = null
            // موج بالا: زیر نوار لوگو، از چپ به راست کمی خمیده
            val top = 128 * d
            glowStroke(c, Path().apply { moveTo(-20 * d, top - 24 * d); cubicTo(w * .25f, top + 18 * d, w * .7f, top + 10 * d, w + 20 * d, top - 34 * d) }, 1.6f * d, 1f, 0f, w)
            glowStroke(c, Path().apply { moveTo(-20 * d, top - 8 * d); cubicTo(w * .3f, top + 26 * d, w * .65f, top + 20 * d, w + 20 * d, top - 18 * d) }, .9f * d, .55f, 0f, w)
            // موج‌های پایین (پشت نوار ورودی)
            val b = h - 40 * d
            glowStroke(c, Path().apply { moveTo(-20 * d, b - 30 * d); cubicTo(w * .3f, b + 30 * d, w * .55f, b - 70 * d, w + 20 * d, b + 6 * d) }, 2f * d, 1f, 0f, w)
            glowStroke(c, Path().apply { moveTo(-20 * d, b + 4 * d); cubicTo(w * .35f, b + 46 * d, w * .6f, b - 40 * d, w + 20 * d, b + 30 * d) }, 1.1f * d, .6f, 0f, w)
            glowStroke(c, Path().apply { moveTo(-20 * d, b + 28 * d); cubicTo(w * .4f, b + 58 * d, w * .7f, b - 10 * d, w + 20 * d, b + 44 * d) }, .7f * d, .4f, 0f, w)
            // ذره‌های نور
            p.style = Paint.Style.FILL
            val rnd = java.util.Random(7)
            repeat(26) {
                val x = rnd.nextFloat() * w; val y = b - 50 * d + rnd.nextFloat() * 90 * d
                p.color = UiKit.c(G1); p.alpha = 40 + rnd.nextInt(120)
                c.drawCircle(x, y, (0.6f + rnd.nextFloat()) * d, p)
            }
            p.alpha = 255
        }
    }

    // ───────── کارت شیشه‌ای با لبه‌ی طلایی و هاله‌ی نرم
    class GlassCard(private val ctx: Context, private val radiusDp: Float = 22f, private val strong: Boolean = false) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        override fun draw(c: Canvas) {
            val b = bounds; val inset = 1.2f * d
            val r = RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            val rad = radiusDp * d
            // بدنه: شیشه‌ی تیره‌ی گرم
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(UiKit.c("#E6161310"), UiKit.c("#F00B0A08"), UiKit.c("#E6110F0B")), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, rad, rad, p)
            // برق شیشه در نیمه‌ی بالا
            p.shader = LinearGradient(0f, r.top, 0f, r.top + r.height() * .55f, intArrayOf(UiKit.c("#1FFFF3D0"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, rad, rad, p)
            // لبه‌ی طلایی (روشن‌تر بالا، کم‌رنگ پایین) + هاله‌ی بیرونی کم
            p.style = Paint.Style.STROKE
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom,
                intArrayOf(UiKit.c(if (strong) "#E6F6DC8C" else "#B3F6DC8C"), UiKit.c("#66D4AF37"), UiKit.c("#33D4AF37"), UiKit.c("#99D4AF37")),
                floatArrayOf(0f, .35f, .7f, 1f), Shader.TileMode.CLAMP)
            p.strokeWidth = 1.1f * d
            c.drawRoundRect(r, rad, rad, p)
            p.shader = LinearGradient(r.left, r.top, r.right, r.top, intArrayOf(Color.TRANSPARENT, UiKit.c("#CCFFF0B8"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            p.strokeWidth = 1.4f * d
            c.drawLine(r.left + rad, r.top, r.right - rad, r.top, p)
            p.shader = null
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** هاله‌ی طلایی زیر کارت (بیرون از لبه) — به‌عنوان زمینه‌ی قاب دربرگیرنده */
    class Glow(ctx: Context, private val radiusDp: Float = 22f, private val padDp: Float = 6f) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        override fun draw(c: Canvas) {
            val b = bounds; val pad = padDp * d
            val r = RectF(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad)
            p.style = Paint.Style.STROKE; p.strokeWidth = 5 * d; p.color = UiKit.c("#40D4AF37")
            p.maskFilter = BlurMaskFilter(7 * d, BlurMaskFilter.Blur.NORMAL)
            c.drawRoundRect(r, radiusDp * d, radiusDp * d, p)
            p.maskFilter = null
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    // ───────── هنر زمینه‌ی کارت‌ها
    enum class Art { WEATHER, CLOCK, MUSIC, ALARM }
    enum class Sky { NIGHT_CLEAR, NIGHT_CLOUDY, DAY_CLEAR, DAY_CLOUDY, RAIN, SNOW }

    fun skyOf(code: Int?, isDay: Boolean?): Sky {
        val day = isDay ?: run { val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY); h in 6..17 }
        return when (code) {
            null, 0 -> if (day) Sky.DAY_CLEAR else Sky.NIGHT_CLEAR
            1, 2, 3, 45, 48 -> if (day) Sky.DAY_CLOUDY else Sky.NIGHT_CLOUDY
            in 51..67, in 80..82, 95, 96, 99 -> Sky.RAIN
            in 71..77, 85, 86 -> Sky.SNOW
            else -> if (day) Sky.DAY_CLEAR else Sky.NIGHT_CLEAR
        }
    }

    /**
     * زمینه‌ی تصویری یک کارت. سمت «انتها»ی کارت (چپ در فارسی) جای هنر است؛ متن در سمت شروع.
     * [playing]/[level] برای اکولایزر کارت پخش (تپیدن نرم وقتی آهنگ پخش می‌شود).
     */
    class ArtView(ctx: Context, val art: Art) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        var sky: Sky = Sky.NIGHT_CLEAR; set(v) { field = v; invalidate() }
        var playing = false; set(v) { field = v; invalidate() }
        private var phase = 0f
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; setLayerType(LAYER_TYPE_SOFTWARE, null) }

        private val rtl get() = layoutDirection == LAYOUT_DIRECTION_RTL
        /** x از سمت «انتها» (چپ در RTL) */
        private fun ex(fromEnd: Float) = if (rtl) fromEnd else width - fromEnd

        override fun onDraw(c: Canvas) {
            when (art) {
                Art.WEATHER -> weather(c)
                Art.CLOCK -> clock(c)
                Art.MUSIC -> music(c)
                Art.ALARM -> alarm(c)
            }
            if (art == Art.MUSIC && playing) { phase += 0.12f; postInvalidateDelayed(60) }
        }

        private fun gold(x0: Float, y0: Float, x1: Float, y1: Float, a: Int = 255) =
            LinearGradient(x0, y0, x1, y1, intArrayOf(UiKit.c(G1), UiKit.c(G2), UiKit.c(G3)), null, Shader.TileMode.CLAMP).also { p.alpha = a }

        private fun cloud(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
            p.style = Paint.Style.FILL; p.shader = null; p.color = color
            p.maskFilter = BlurMaskFilter(4 * d, BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(cx - s * .55f, cy, s * .42f, p); c.drawCircle(cx, cy - s * .2f, s * .55f, p)
            c.drawCircle(cx + s * .6f, cy + s * .02f, s * .4f, p); c.drawRoundRect(RectF(cx - s, cy, cx + s, cy + s * .35f), s * .2f, s * .2f, p)
            p.maskFilter = null
        }

        private fun weather(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val night = sky == Sky.NIGHT_CLEAR || sky == Sky.NIGHT_CLOUDY
            // آسمان
            p.style = Paint.Style.FILL
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(UiKit.c(if (night) "#3A0B1226" else if (sky == Sky.RAIN) "#331A1F26" else "#2A3A2A10"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p); p.shader = null
            if (night) {
                val rnd = java.util.Random(11)
                repeat(22) {
                    val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h * .7f
                    p.color = UiKit.c("#FFF6E7B0"); p.alpha = 50 + rnd.nextInt(110)
                    c.drawCircle(x, y, (.5f + rnd.nextFloat() * .9f) * d, p)
                }
                // ستاره‌ی چهارپر کوچک
                star(c, ex(w * .18f + 0f) - 0f, h * .2f, 5 * d, 170)
                p.alpha = 255
            }
            val cx = ex(w * .26f); val cy = h * .46f; val r = min(w, h) * .2f
            when (sky) {
                Sky.NIGHT_CLEAR, Sky.NIGHT_CLOUDY -> {
                    // هاله و هلال ماه
                    p.shader = RadialGradient(cx, cy, r * 2.6f, intArrayOf(UiKit.c("#55D4AF37"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
                    c.drawCircle(cx, cy, r * 2.6f, p)
                    val moon = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
                    val cut = Path().apply { addCircle(cx + r * (if (rtl) .55f else -.55f), cy - r * .35f, r * .92f, Path.Direction.CW) }
                    moon.op(cut, Path.Op.DIFFERENCE)
                    p.shader = gold(cx - r, cy - r, cx + r, cy + r); p.alpha = 235
                    c.drawPath(moon, p); p.shader = null; p.alpha = 255
                    cloud(c, ex(w * .2f), h * .86f, w * .2f, UiKit.c("#5A2A2A30"))
                    if (sky == Sky.NIGHT_CLOUDY) cloud(c, ex(w * .42f), h * .62f, w * .16f, UiKit.c("#663A3A44"))
                }
                Sky.DAY_CLEAR, Sky.DAY_CLOUDY -> {
                    p.shader = RadialGradient(cx, cy, r * 2.8f, intArrayOf(UiKit.c("#66F5D27A"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
                    c.drawCircle(cx, cy, r * 2.8f, p)
                    p.shader = gold(cx - r, cy - r, cx + r, cy + r); c.drawCircle(cx, cy, r * .8f, p)
                    p.style = Paint.Style.STROKE; p.strokeWidth = 1.6f * d; p.strokeCap = Paint.Cap.ROUND
                    for (i in 0 until 10) {
                        val a = i * PI / 5
                        c.drawLine(cx + cos(a).toFloat() * r * 1.1f, cy + sin(a).toFloat() * r * 1.1f, cx + cos(a).toFloat() * r * 1.45f, cy + sin(a).toFloat() * r * 1.45f, p)
                    }
                    p.style = Paint.Style.FILL; p.shader = null; p.alpha = 255
                    if (sky == Sky.DAY_CLOUDY) cloud(c, ex(w * .34f), h * .62f, w * .18f, UiKit.c("#8A4A4636"))
                    cloud(c, ex(w * .18f), h * .88f, w * .2f, UiKit.c("#4A3A3628"))
                }
                Sky.RAIN, Sky.SNOW -> {
                    cloud(c, cx, cy - r * .2f, r * 1.5f, UiKit.c("#994A4A52"))
                    p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 1.3f * d
                    p.shader = gold(cx, cy, cx, h, 200)
                    for (i in -3..3) {
                        val x = cx + i * r * .45f; val y = cy + r * .55f + (i and 1) * r * .25f
                        if (sky == Sky.RAIN) c.drawLine(x, y, x - r * .18f, y + r * .5f, p) else c.drawCircle(x, y + r * .25f, 1.6f * d, p)
                    }
                    p.shader = null; p.style = Paint.Style.FILL; p.alpha = 255
                }
            }
        }

        private fun star(c: Canvas, x: Float, y: Float, s: Float, a: Int) {
            p.style = Paint.Style.FILL; p.shader = null; p.color = UiKit.c(G1); p.alpha = a
            val path = Path().apply {
                moveTo(x, y - s); quadTo(x + s * .15f, y - s * .15f, x + s, y); quadTo(x + s * .15f, y + s * .15f, x, y + s)
                quadTo(x - s * .15f, y + s * .15f, x - s, y); quadTo(x - s * .15f, y - s * .15f, x, y - s); close()
            }
            c.drawPath(path, p); p.alpha = 255
        }

        private fun clock(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val r = h * .52f; val cx = ex(r * .7f); val cy = h * .58f
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(cx, cy, r, intArrayOf(UiKit.c("#22D4AF37"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p); p.shader = null
            p.style = Paint.Style.STROKE; p.color = UiKit.c("#D4AF37")
            p.alpha = 70; p.strokeWidth = 1.2f * d; c.drawCircle(cx, cy, r * .92f, p)
            p.alpha = 35; p.strokeWidth = .8f * d; c.drawCircle(cx, cy, r * .84f, p)
            for (i in 0 until 60) {
                val a = i * PI / 30 - PI / 2
                val long = i % 5 == 0
                p.alpha = if (long) 90 else 40; p.strokeWidth = (if (long) 1.6f else .8f) * d
                val r0 = r * (if (long) .72f else .78f); val r1 = r * .82f
                c.drawLine(cx + cos(a).toFloat() * r0, cy + sin(a).toFloat() * r0, cx + cos(a).toFloat() * r1, cy + sin(a).toFloat() * r1, p)
            }
            val cal = java.util.Calendar.getInstance()
            val mi = cal.get(java.util.Calendar.MINUTE); val hr = cal.get(java.util.Calendar.HOUR) + mi / 60f
            p.strokeCap = Paint.Cap.ROUND
            fun hand(angle: Double, len: Float, wd: Float, a: Int) { p.alpha = a; p.strokeWidth = wd * d; c.drawLine(cx, cy, cx + cos(angle).toFloat() * len, cy + sin(angle).toFloat() * len, p) }
            hand(hr / 12.0 * 2 * PI - PI / 2, r * .42f, 2.4f, 110)
            hand(mi / 60.0 * 2 * PI - PI / 2, r * .62f, 1.6f, 110)
            p.style = Paint.Style.FILL; p.alpha = 140; c.drawCircle(cx, cy, 2.2f * d, p); p.alpha = 255
        }

        private fun music(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // صفحه‌ی گرامافون نیمه‌پنهان در لبه‌ی انتها
            val r = h * .5f; val cx = ex(-r * .15f); val cy = h * .42f
            p.style = Paint.Style.STROKE; p.color = UiKit.c("#D4AF37")
            for (i in 0 until 9) { p.alpha = 18 + (i % 3) * 10; p.strokeWidth = .8f * d; c.drawCircle(cx, cy, r * (.35f + i * .075f), p) }
            p.style = Paint.Style.FILL; p.alpha = 40; c.drawCircle(cx, cy, r * .22f, p); p.alpha = 255
            // اکولایزر/موج طلایی پایین
            val n = 34; val base = h - 14 * d; val gap = w / (n + 2)
            p.shader = gold(0f, base - 18 * d, 0f, base, 255); p.strokeCap = Paint.Cap.ROUND; p.style = Paint.Style.STROKE; p.strokeWidth = 1.8f * d
            for (i in 0 until n) {
                val x = gap * (i + 1.5f)
                val env = sin(PI * i / (n - 1)).toFloat()
                val wob = if (playing) (.55f + .45f * sin(phase * 2.2f + i * .8f)) else .35f
                val amp = (2 + 14 * env * env * wob) * d
                p.alpha = (60 + 150 * env).toInt()
                c.drawLine(x, base - amp, x, base + amp * .25f, p)
            }
            p.shader = null; p.alpha = 255; p.style = Paint.Style.FILL
        }

        private fun alarm(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // موج نرم طلایی پایین
            p.style = Paint.Style.FILL
            val wave = Path().apply { moveTo(0f, h); lineTo(0f, h * .82f); cubicTo(w * .3f, h * .7f, w * .6f, h * .98f, w, h * .76f); lineTo(w, h); close() }
            p.shader = LinearGradient(0f, h * .7f, 0f, h, intArrayOf(UiKit.c("#33D4AF37"), UiKit.c("#08D4AF37")), null, Shader.TileMode.CLAMP)
            c.drawPath(wave, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d
            p.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(Color.TRANSPARENT, UiKit.c("#CCF6DC8C"), UiKit.c("#66D4AF37")), null, Shader.TileMode.CLAMP)
            c.drawPath(Path().apply { moveTo(0f, h * .82f); cubicTo(w * .3f, h * .7f, w * .6f, h * .98f, w, h * .76f) }, p)
            p.shader = null
            // زنگ طلایی
            val s = h * .26f; val cx = ex(s * 1.35f); val cy = h * .5f
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(cx, cy, s * 2.2f, intArrayOf(UiKit.c("#40D4AF37"), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, s * 2.2f, p)
            val bell = Path().apply {
                moveTo(cx - s * .9f, cy + s * .55f)
                cubicTo(cx - s * .7f, cy + s * .3f, cx - s * .72f, cy - s * .1f, cx - s * .68f, cy - s * .35f)
                cubicTo(cx - s * .6f, cy - s * .85f, cx + s * .6f, cy - s * .85f, cx + s * .68f, cy - s * .35f)
                cubicTo(cx + s * .72f, cy - s * .1f, cx + s * .7f, cy + s * .3f, cx + s * .9f, cy + s * .55f); close()
            }
            p.shader = gold(cx - s, cy - s, cx + s, cy + s, 210); c.drawPath(bell, p)
            c.drawRoundRect(RectF(cx - s, cy + s * .55f, cx + s, cy + s * .72f), s * .1f, s * .1f, p)
            c.drawCircle(cx, cy + s * .86f, s * .16f, p)
            c.drawCircle(cx, cy - s * .86f, s * .1f, p)
            p.shader = null; p.alpha = 255
        }
    }

    // ───────── موج زنده‌ی میکروفون (نوار پایین)
    class Wave(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE }
        private val d = ctx.resources.displayMetrics.density
        private val hist = FloatArray(18) { .15f }
        var active = false; set(v) { field = v; invalidate() }
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        fun push(level: Float) { System.arraycopy(hist, 1, hist, 0, hist.size - 1); hist[hist.size - 1] = level.coerceIn(0f, 1f); invalidate() }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val n = hist.size; val gap = w / n
            p.strokeWidth = 2.2f * d
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(UiKit.c(G1), UiKit.c(G2), UiKit.c(G3)), null, Shader.TileMode.CLAMP)
            for (i in 0 until n) {
                val env = sin(PI * (i + .5) / n).toFloat()
                val lv = if (active) max(.12f, hist[i]) else .18f + .1f * env
                val amp = (h * .45f) * lv * (.4f + .6f * env)
                p.alpha = if (active) 255 else 150
                val x = gap * (i + .5f)
                c.drawLine(x, h / 2 - amp, x, h / 2 + amp, p)
            }
            p.shader = null; p.alpha = 255
        }
    }

    /** دکمه‌ی گرد میان‌بر: درون تیره با برق، حلقه‌ی طلایی و هاله */
    fun roundButtonBg(ctx: Context): Drawable = object : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        override fun draw(c: Canvas) {
            val b = bounds; val cx = b.exactCenterX(); val cy = b.exactCenterY(); val r = min(b.width(), b.height()) / 2f - 4 * d
            p.style = Paint.Style.STROKE; p.strokeWidth = 4 * d; p.color = UiKit.c("#40D4AF37"); p.maskFilter = BlurMaskFilter(5 * d, BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(cx, cy, r, p); p.maskFilter = null
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(cx, cy - r * .4f, r * 1.3f, intArrayOf(UiKit.c("#FF2A2418"), UiKit.c("#FF0C0B09")), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.3f * d
            p.shader = LinearGradient(cx, cy - r, cx, cy + r, intArrayOf(UiKit.c(G1), UiKit.c(G2), UiKit.c(G3)), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p); p.shader = null
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** دکمه‌ی طلایی پر (میکروفون) */
    fun goldDisc(ctx: Context): Drawable = object : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val d = ctx.resources.displayMetrics.density
        override fun draw(c: Canvas) {
            val b = bounds; val cx = b.exactCenterX(); val cy = b.exactCenterY(); val r = min(b.width(), b.height()) / 2f - 3 * d
            p.style = Paint.Style.FILL; p.color = UiKit.c("#66D4AF37"); p.maskFilter = BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(cx, cy, r, p); p.maskFilter = null
            p.shader = RadialGradient(cx - r * .3f, cy - r * .4f, r * 1.6f, intArrayOf(UiKit.c(G1), UiKit.c(G2), UiKit.c(G3)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p); p.shader = null
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** خط باریک طلایی که از وسط به دو سو محو می‌شود (دو طرف زیرنویس) */
    fun rule(ctx: Context, toStart: Boolean): View = object : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val y = height / 2f
            p.strokeWidth = dpf(context, 1f)
            val (a, b) = if (toStart) Color.TRANSPARENT to UiKit.c("#CCD4AF37") else UiKit.c("#CCD4AF37") to Color.TRANSPARENT
            p.shader = LinearGradient(0f, y, w, y, a, b, Shader.TileMode.CLAMP)
            c.drawLine(0f, y, w, y, p)
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    /**
     * ۲.۲۹.۱: زمینه‌ی صفحه‌ی گفت‌وگو: مشکی، تصویر خطی طلایی نیم‌رخ با موهای روان (velora_chat_art، هم‌سبک نشان تازه) کم‌رنگ
     * در بالا-راست، و ذره‌های نور طلایی. شفافیت کم تا حباب‌ها خوانا بمانند.
     */
    class ChatBackdrop(private val ctx: Context, private val artAlpha: Int = 80) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val art: android.graphics.Bitmap? = try {
            android.graphics.BitmapFactory.decodeResource(ctx.resources, R.drawable.velora_chat_art)
        } catch (_: Throwable) { null }
        override fun draw(c: Canvas) {
            val b = bounds; val w = b.width().toFloat(); val h = b.height().toFloat(); val d = ctx.resources.displayMetrics.density
            c.drawColor(UiKit.c("#050505"))
            art?.let { bm ->
                val tw = w * .92f; val th = tw * bm.height / bm.width
                val rtl = ctx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
                val left = if (rtl) w - tw + w * .14f else -w * .06f
                p.alpha = artAlpha
                c.drawBitmap(bm, null, RectF(left, -h * .02f, left + tw, -h * .02f + th), p)
                p.alpha = 255
            }
            // سایه‌ی پایین تا نوار ورودی روی مشکی بنشیند
            p.shader = LinearGradient(0f, h * .6f, 0f, h, intArrayOf(Color.TRANSPARENT, UiKit.c("#E6050505")), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, h * .6f, w, h, p); p.shader = null
            val rnd = java.util.Random(23)
            repeat(40) {
                p.color = UiKit.c(G1); p.alpha = 30 + rnd.nextInt(90)
                c.drawCircle(rnd.nextFloat() * w, rnd.nextFloat() * h * .75f, (.5f + rnd.nextFloat()) * d, p)
            }
            p.alpha = 255
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
    }

    /** حباب شیشه‌ای گفت‌وگو: تیره، لبه‌ی باریک طلایی؛ گوشه‌ی سمت آواتار تیزتر */
    fun bubble(ctx: Context, user: Boolean): Drawable = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(UiKit.c(if (user) "#E61B1711" else "#E6141210"), UiKit.c("#E60B0A08"))).apply {
        val d = ctx.resources.displayMetrics.density
        val r = 18 * d; val s = 6 * d
        // ترتیب: بالا-چپ، بالا-راست، پایین-راست، پایین-چپ (مستقل از RTL): کاربر در چپ، ولورا در راست
        cornerRadii = if (user) floatArrayOf(s, s, r, r, r, r, r, r) else floatArrayOf(r, r, s, s, r, r, r, r)
        setStroke((1 * d).toInt().coerceAtLeast(1), UiKit.c(if (user) "#80D4AF37" else "#B3D4AF37"))
    }

    /** آواتار گرد کاربر: حلقه‌ی طلایی و آیکون خطی آدمک */
    fun userAvatar(ctx: Context, sizeDp: Int): android.widget.ImageView = android.widget.ImageView(ctx).apply {
        setImageResource(R.drawable.ic_person)
        imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c("#F5D27A"))
        val pad = (sizeDp * .22f * ctx.resources.displayMetrics.density).toInt(); setPadding(pad, pad, pad, pad)
        background = roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
