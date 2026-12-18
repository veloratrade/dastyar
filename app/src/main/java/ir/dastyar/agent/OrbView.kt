package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** گوی متحرک (شبیه حالت صوتی ChatGPT). */
class OrbView(context: Context) : View(context) {
    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING, WORKING, ERROR }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; updateAnim(); invalidate() }

    /** گوی ثابت (مثلاً آواتار پیام‌ها) هرگز انیمیشن ندارد تا باتری مصرف نشود. */
    var static = false

    /** سطح صدا ۰ تا ۱ برای حالت شنیدن */
    var level: Float = 0f
        set(v) { field = field * 0.6f + v.coerceIn(0f, 1f) * 0.4f }

    private var t = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = (t + 0.016f) % 1000f; invalidate() }
    }

    private var visibleNow = false

    /** انیمیشن فقط وقتی دیده می‌شود و فعال است. */
    private fun updateAnim() {
        val run = visibleNow && !static && mode != Mode.IDLE && isAttachedToWindow
        if (run && !anim.isStarted) anim.start()
        if (!run && anim.isStarted) anim.cancel()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleNow = isVisible; updateAnim()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); updateAnim() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    private fun colors(): IntArray = when (mode) {
        Mode.LISTENING -> intArrayOf(Color.parseColor("#22D3EE"), Color.parseColor("#14B8A6"), Color.parseColor("#6366F1"), Color.parseColor("#22D3EE"))
        Mode.THINKING -> intArrayOf(Color.parseColor("#A78BFA"), Color.parseColor("#6366F1"), Color.parseColor("#22D3EE"), Color.parseColor("#A78BFA"))
        Mode.SPEAKING -> intArrayOf(Color.parseColor("#2DD4BF"), Color.parseColor("#34D399"), Color.parseColor("#22D3EE"), Color.parseColor("#2DD4BF"))
        Mode.WORKING -> intArrayOf(Color.parseColor("#F59E0B"), Color.parseColor("#14B8A6"), Color.parseColor("#06B6D4"), Color.parseColor("#F59E0B"))
        Mode.ERROR -> intArrayOf(Color.parseColor("#EF4444"), Color.parseColor("#F97316"), Color.parseColor("#EF4444"), Color.parseColor("#EF4444"))
        Mode.IDLE -> intArrayOf(Color.parseColor("#334155"), Color.parseColor("#475569"), Color.parseColor("#334155"), Color.parseColor("#334155"))
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val baseR = min(width, height) / 2f * 0.72f
        val pulse = when (mode) {
            Mode.LISTENING -> 1f + level * 0.22f + 0.02f * sin(t * 6f)
            Mode.SPEAKING -> 1f + 0.06f * sin(t * 14f) + 0.03f * sin(t * 23f)
            Mode.THINKING, Mode.WORKING -> 1f + 0.03f * sin(t * 4f)
            else -> 1f
        }
        val r = baseR * pulse
        if (r < 1f) return
        // هاله
        paint.shader = RadialGradient(cx, cy, r * 1.35f, intArrayOf(colors()[0] and 0x55FFFFFF, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 1.35f, paint)
        // بدنه‌ی چرخان
        c.save()
        c.rotate((t * 40f) % 360f, cx, cy)
        paint.shader = SweepGradient(cx, cy, colors(), null)
        c.drawCircle(cx, cy, r, paint)
        c.restore()
        // درخشش مرکز
        paint.shader = RadialGradient(cx - r * 0.25f, cy - r * 0.3f, r, intArrayOf(0x66FFFFFF, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, paint)
        // حلقه‌ی فکر کردن
        if (mode == Mode.THINKING || mode == Mode.WORKING) {
            ring.strokeWidth = r * 0.06f
            ring.color = Color.WHITE; ring.alpha = 160
            val sweep = 70f + 50f * sin(t * 3f)
            c.drawArc(cx - r * 1.12f, cy - r * 1.12f, cx + r * 1.12f, cy + r * 1.12f, (t * 220f) % 360f, sweep, false, ring)
        }
        paint.shader = null
    }

    companion object { const val TAU = (2 * PI).toFloat() }
}
