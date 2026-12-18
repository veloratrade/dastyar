package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.min
import kotlin.math.sin

private fun withAlpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
private val GOLD_L = Color.parseColor("#F5D27A")
private val GOLD = Color.parseColor("#D4AF37")
private val GOLD_D = Color.parseColor("#8A6A1F")
private val INK = Color.parseColor("#120F08")

/**
 * دکمه‌ی ورود به حالت صوتی (2.15): دیسک طلایی با نشان «V» مشکی، هاله‌ی گرمی که آرام نفس می‌کشد،
 * کوچک شدن هنگام فشار و موج طلایی. «حذف انیمیشن‌ها» = بدون نفس کشیدن.
 */
class GoldVoiceButton(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val v = Path()
    private var breath = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2400; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { breath = (sin(it.animatedValue as Float * 2 * Math.PI) * 0.5 + 0.5).toFloat(); invalidate() }
    }

    init {
        isClickable = true; isFocusable = true
        contentDescription = "حالت صوتی: صحبت با ولورا"
        background = RippleDrawable(ColorStateList.valueOf(0x55F5D27A), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        UiKit.pressScale(this, 0.9f)
    }

    override fun performClick(): Boolean { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); return super.performClick() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (!UiKit.reducedMotion(context)) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val half = min(width, height) / 2f
        val r = half * 0.74f
        // هاله
        val gr = half * (0.9f + 0.1f * breath)
        p.shader = RadialGradient(cx, cy, gr, intArrayOf(withAlpha(GOLD, 0.35f + 0.2f * breath), Color.TRANSPARENT), floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, gr, p)
        // دیسک طلایی
        p.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, intArrayOf(GOLD_L, GOLD, GOLD_D), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        // برق
        p.shader = RadialGradient(cx - r * 0.3f, cy - r * 0.4f, r, intArrayOf(withAlpha(Color.WHITE, 0.35f), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        p.shader = null
        // V
        val s = r * 0.62f
        v.reset()
        v.moveTo(cx - 0.78f * s, cy - 0.5f * s); v.lineTo(cx - 0.42f * s, cy - 0.5f * s); v.lineTo(cx, cy + 0.36f * s)
        v.lineTo(cx + 0.42f * s, cy - 0.5f * s); v.lineTo(cx + 0.78f * s, cy - 0.5f * s); v.lineTo(cx + 0.06f * s, cy + 0.78f * s)
        v.lineTo(cx - 0.06f * s, cy + 0.78f * s); v.close()
        p.color = INK
        c.drawPath(v, p)
    }
}

/**
 * دکمه‌ی میکروفون دیکته (2.15): میکروفون طلایی؛ هنگام ضبط به «توقف» (مربع گرد) تبدیل می‌شود، حلقه‌ای با بلندی صدا
 * بزرگ و کوچک می‌شود و چند میله‌ی موج دور آن تکان می‌خورند. لرزش کوتاه موقع فشار و رها کردن.
 */
class MicButton(context: Context) : View(context) {
    var recording = false
        set(v) {
            if (field == v) return
            field = v
            contentDescription = if (v) "توقف ضبط" else "دیکته با صدا"
            morphTo(if (v) 1f else 0f)
            if (v) loop.start() else loop.cancel()
        }
    /** بلندی صدای میکروفون ۰ تا ۱ */
    var level = 0f
        set(v) { field = field * 0.5f + v.coerceIn(0f, 1f) * 0.5f; invalidate() }

    private var morph = 0f
    private var t = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private var morphAnim: ValueAnimator? = null
    private val loop = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t += 0.05f; invalidate() }
    }

    init {
        isClickable = true; isFocusable = true
        contentDescription = "دیکته با صدا"
        background = RippleDrawable(ColorStateList.valueOf(0x44D4AF37), null, GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) })
        UiKit.pressScale(this, 0.9f)
    }

    override fun performClick(): Boolean {
        performHapticFeedback(if (recording) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.KEYBOARD_TAP)
        return super.performClick()
    }

    private fun morphTo(target: Float) {
        morphAnim?.cancel()
        if (UiKit.reducedMotion(context)) { morph = target; invalidate(); return }
        morphAnim = ValueAnimator.ofFloat(morph, target).apply {
            duration = 260; interpolator = android.view.animation.OvershootInterpolator(1.6f)
            addUpdateListener { morph = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { loop.cancel(); morphAnim?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val half = min(width, height) / 2f
        val m = morph.coerceIn(0f, 1.2f)
        val d = resources.displayMetrics.density
        // حلقه‌ی بلندی صدا و میله‌های موج (فقط هنگام ضبط)
        if (m > 0.01f) {
            val rr = half * (0.62f + 0.3f * level)
            st.strokeWidth = 2f * d
            st.color = withAlpha(GOLD_L, 0.35f + 0.5f * level)
            c.drawCircle(cx, cy, rr.coerceAtMost(half - st.strokeWidth), st)
            p.shader = LinearGradient(cx - half, cy - half, cx + half, cy + half, intArrayOf(GOLD_L, GOLD, GOLD_D), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, half * 0.5f * m.coerceAtMost(1f), p)
            p.shader = null
        }
        // میکروفون → مربع توقف
        if (m < 0.99f) {
            val a = 1f - m.coerceIn(0f, 1f)
            st.strokeWidth = 2f * d; st.color = withAlpha(GOLD, a)
            val w = half * 0.22f; val h = half * 0.34f
            rect.set(cx - w, cy - h - half * 0.12f, cx + w, cy + h - half * 0.12f)
            c.drawRoundRect(rect, w, w, st)
            rect.set(cx - half * 0.36f, cy - half * 0.36f, cx + half * 0.36f, cy + half * 0.3f)
            c.drawArc(rect, 20f, 140f, false, st)
            c.drawLine(cx, cy + half * 0.3f, cx, cy + half * 0.46f, st)
        }
        if (m > 0.01f) {
            val s = half * 0.17f * m.coerceAtMost(1f)
            p.color = INK
            rect.set(cx - s, cy - s, cx + s, cy + s)
            c.drawRoundRect(rect, s * 0.35f, s * 0.35f, p)
            // موج کوچک دو طرف
            st.color = withAlpha(GOLD, 0.8f * m.coerceAtMost(1f)); st.strokeWidth = 2f * d
            for (i in 0 until 3) {
                val hh = half * (0.08f + 0.2f * level * (0.6f + 0.4f * sin(t * 3f + i * 1.7f)))
                val x1 = cx - half * (0.66f + i * 0.1f); val x2 = cx + half * (0.66f + i * 0.1f)
                if (x1 > st.strokeWidth) c.drawLine(x1, cy - hh, x1, cy + hh, st)
                if (x2 < width - st.strokeWidth) c.drawLine(x2, cy - hh, x2, cy + hh, st)
            }
        }
    }
}
