package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.CompoundButton
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private fun alpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

/**
 * دکمه‌ی طلایی قرصی: گرادیان ۱۱۵ درجه (روشن → طلایی ۷۸٪ → روشن)، سایه‌ی گرم و برق ملایمی که هر ۶ ثانیه یک بار از رویش می‌گذرد.
 * با «حذف انیمیشن‌ها» برق نمی‌گذرد.
 */
class GoldButton(context: Context) : AppCompatTextView(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clip = Path()
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 6000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; if (phase > 0.6f) invalidate() }
    }

    init { setWillNotDraw(false) }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        rect.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset(); clip.addRoundRect(rect, h / 2f, h / 2f, Path.Direction.CW)
        // ۱۱۵ درجه در CSS ≈ از بالا-چپ به پایین-راست، کمی افقی
        fill.shader = LinearGradient(0f, 0f, w.toFloat(), h * 0.47f, intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.PRIMARY2)),
            floatArrayOf(0f, 0.78f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!UiKit.reducedMotion(context)) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(rect, height / 2f, height / 2f, fill)
        // لبه‌ی روشن بالا (inset 0 1px #fff5)
        shine.shader = null; shine.color = alpha(Color.WHITE, 0.33f); shine.style = Paint.Style.STROKE; shine.strokeWidth = resources.displayMetrics.density
        canvas.save(); canvas.clipRect(0f, 0f, width.toFloat(), height * 0.5f)
        canvas.drawRoundRect(rect.left + 1, rect.top + 1, rect.right - 1, rect.bottom - 1, height / 2f, height / 2f, shine)
        canvas.restore()
        shine.style = Paint.Style.FILL
        if (phase in 0.65f..0.92f) {
            val p = (phase - 0.65f) / 0.27f
            val bw = width * 0.3f
            val x = -0.5f * width + p * 1.8f * width
            canvas.save(); canvas.clipPath(clip)
            canvas.skew(-0.4f, 0f)
            shine.shader = LinearGradient(x, 0f, x + bw, 0f, intArrayOf(Color.TRANSPARENT, alpha(Color.WHITE, 0.4f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            canvas.drawRect(x, 0f, x + bw + height, height.toFloat(), shine)
            canvas.restore()
        }
        super.onDraw(canvas)
    }
}

/**
 * کلید روشن/خاموش برند: مسیر ۴۰×۲۳ (خاموش خاکستری گرم، روشن گرادیان طلایی) و دایره‌ی ۱۷dp که نرم جابه‌جا می‌شود.
 * همان رفتار CompoundButton (isChecked، شنونده، TalkBack به‌عنوان Switch).
 */
class GoldSwitch(context: Context) : CompoundButton(context) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var pos = 0f
    private var posAnim: ValueAnimator? = null

    init {
        buttonDrawable = null; background = null; text = null
        isClickable = true; isFocusable = true
        val d = resources.displayMetrics.density
        minimumWidth = (52 * d).toInt(); minimumHeight = (48 * d).toInt()
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Switch::class.java.name

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension((52 * d).toInt(), (48 * d).toInt())
    }

    override fun setChecked(checked: Boolean) {
        val changed = checked != isChecked
        super.setChecked(checked)
        val target = if (checked) 1f else 0f
        posAnim?.cancel()
        if (!changed || !isAttachedToWindow || UiKit.reducedMotion(context)) { pos = target; invalidate(); return }
        posAnim = ValueAnimator.ofFloat(pos, target).apply {
            duration = 320; interpolator = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val tw = 40 * d; val th = 23 * d
        val left = (width - tw) / 2f; val top = (height - th) / 2f
        r.set(left, top, left + tw, top + th)
        val on = pos
        track.shader = null; track.color = UiKit.c("#58534B")
        if (on < 1f) canvas.drawRoundRect(r, th / 2, th / 2, track)
        if (on > 0f) {
            track.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.PRIMARY2)), floatArrayOf(0f, 0.78f, 1f), Shader.TileMode.CLAMP)
            track.alpha = (255 * on).toInt()
            canvas.drawRoundRect(r, th / 2, th / 2, track)
            track.alpha = 255
        }
        val kr = 8.5f * d
        val cx = left + 5 * d + kr + on * (17 * d)
        knob.color = blend(UiKit.c(UiKit.TEXT), UiKit.c(UiKit.BG_DEEP), on)
        canvas.drawCircle(cx, height / 2f, kr, knob)
        if (!isEnabled) { track.shader = null; track.color = alpha(Color.BLACK, 0.4f); canvas.drawRoundRect(r, th / 2, th / 2, track) }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        return Color.rgb(r, g, bl)
    }
}

/**
 * هاله‌ی دور گوی خانه: حلقه‌ی خط‌چین و حلقه‌ی نازک که آرام در دو جهت می‌چرخند، دو قوس مخروطی طلایی و ذره‌های معلق.
 * [speed] در حالت فکر کردن بالا می‌رود؛ [dim] برای حالت «آماده» (کم‌رنگ و ایستا).
 */
class OrbHalo(context: Context) : View(context) {
    var speed = 1f
    var dim = false
        set(v) { field = v; invalidate() }
    private var t = 0f
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rnd = java.util.Random(89)
    private val dust = List(42) { i -> floatArrayOf(i * 2.4f, 0.36f + rnd.nextFloat() * 0.15f, rnd.nextFloat() + 0.25f, i * 0.31f) }
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t += 0.016f * speed; invalidate() }
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!UiKit.reducedMotion(context)) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isAttachedToWindow && !UiKit.reducedMotion(context)) { if (!anim.isStarted) anim.start() } else anim.cancel()
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val half = min(width, height) / 2f
        val d = resources.displayMetrics.density
        val a = if (dim) 0.45f else 1f
        val tt = if (dim) 0f else t
        dash.strokeWidth = d; dash.color = alpha(UiKit.c(UiKit.PRIMARY), 0.38f * a)
        dash.pathEffect = DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f)
        c.save(); c.rotate(tt * 6f, cx, cy); c.drawCircle(cx, cy, half * 0.92f, dash); c.restore()
        dash.pathEffect = null; dash.color = alpha(UiKit.c(UiKit.PRIMARY), 0.25f * a)
        c.drawCircle(cx, cy, half * 0.8f, dash)
        // قوس‌های مخروطی (conic-gradient)
        for ((inset, rot) in listOf(0.98f to tt * 25.7f, 0.72f to -tt * 45f)) {
            val rr = half * inset
            ring.strokeWidth = 1.6f * d
            ring.shader = SweepGradient(cx, cy, intArrayOf(Color.TRANSPARENT, alpha(UiKit.c(UiKit.PRIMARY2), 0.56f * a), Color.TRANSPARENT, Color.TRANSPARENT, alpha(UiKit.c(UiKit.PRIMARY), 0.66f * a), Color.TRANSPARENT),
                floatArrayOf(0.04f, 0.15f, 0.27f, 0.53f, 0.64f, 0.75f))
            c.save(); c.rotate(rot, cx, cy); c.drawCircle(cx, cy, rr, ring); c.restore()
        }
        ring.shader = null
        // ذره‌ها
        for (p in dust) {
            val th = p[0]; val rr = p[1] * half * 2f * 0.98f
            val ph = (tt * 0.25f + p[3]) % 2f
            val f = if (ph < 1f) ph else 2f - ph
            val x = cx + cos(th) * rr + f * 5 * d
            val y = cy + sin(th) * rr - f * 11 * d
            val s = 1.5f * d * p[2]
            dot.color = alpha(UiKit.c(UiKit.PRIMARY), 0.25f * a * (1f - 0.8f * f))
            c.drawCircle(x, y, s * 2.6f, dot)
            dot.color = alpha(UiKit.c(UiKit.PRIMARY2), a * (1f - 0.8f * f))
            c.drawCircle(x, y, s, dot)
        }
    }
}

/** میله‌های موج زیر گوی (۱۵ میله)؛ با بلندی صدا بزرگ‌تر می‌شوند. خاموش = میله‌های کوتاه ثابت. */
class EqBars(context: Context) : View(context) {
    var active = false
        set(v) { field = v; if (v && !UiKit.reducedMotion(context)) anim.start() else { anim.cancel(); invalidate() } }
    var level = 0f
    private val heights = floatArrayOf(5f, 10f, 16f, 24f, 13f, 28f, 38f, 23f, 34f, 17f, 28f, 20f, 10f, 15f, 6f)
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 720; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t += 0.016f; invalidate() }
    }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val gap = 7 * d
        val start = width / 2f - gap * (heights.size - 1) / 2f
        p.strokeWidth = 3 * d; p.color = UiKit.c(UiKit.PRIMARY2)
        for (i in heights.indices) {
            val h = if (!active) 3 * d else {
                val wave = 0.24f + 0.76f * (0.5f + 0.5f * sin(t * 8.7f + i * 2.0f))
                heights[i] * d * wave * (0.7f + 0.6f * level)
            }
            val x = start + i * gap
            c.drawLine(x, height / 2f - h / 2, x, height / 2f + h / 2, p)
        }
    }
}

/** سه نقطه‌ی «در حال نوشتن…» در حباب ولورا. */
class TypingDots(context: Context) : View(context) {
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = UiKit.c(UiKit.PRIMARY2) }
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!UiKit.reducedMotion(context)) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) { val d = resources.displayMetrics.density; setMeasuredDimension((34 * d).toInt(), (18 * d).toInt()) }
    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        for (i in 0 until 3) {
            val ph = (t + i * 0.3f) % 1f
            val f = if (ph < 0.5f) ph * 2 else 2 - ph * 2
            p.alpha = (255 * (1f - 0.8f * f)).toInt()
            c.drawCircle(6 * d + i * 11 * d, height / 2f - f * 4 * d, 2.5f * d, p)
        }
    }
}
