package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * گوی متحرک ولورا (2.15: رنگ‌های برند طلایی روی مشکی).
 * هر حالت حرکت خودش را دارد:
 *  - گوش دادن: نفس کشیدن + موج‌هایی که با بلندی صدای میکروفون تکان می‌خورند؛
 *  - فکر کردن: حلقه‌ی چرخان و ذره‌های طلایی که آرام دور گوی می‌چرخند؛
 *  - کار در اپ‌ها: گوی کوچک‌تر با درخشش پیشرفت (shimmer)؛
 *  - حرف زدن: تپش هم‌زمان با صدای واقعیِ در حال پخش (OutputLevel)؛
 * و هنگام بیدار شدن/خروج، برای لحظه‌ای به شکل «V» طلایی لوگو درمی‌آید (vMorph).
 */
class OrbView(context: Context) : View(context) {
    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING, WORKING, ERROR }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; updateAnim(); invalidate() }

    /** گوی بزرگ وسط صفحه: هاله‌ی پررنگ‌تر. */
    var brand = false

    /** گوی ثابت (مثلاً آواتار پیام‌ها) هرگز انیمیشن ندارد تا باتری مصرف نشود. */
    var static = false

    /** سطح صدای میکروفون ۰ تا ۱ برای حالت شنیدن */
    var level: Float = 0f
        set(v) { field = field * 0.6f + v.coerceIn(0f, 1f) * 0.4f; if (!anim.isRunning) invalidate() }

    /** ۰ = گوی، ۱ = نشان «V» طلایی (برای بیدار شدن و خروج) */
    var vMorph: Float = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    private var t = 0f
    private var speakLevel = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val wave = Path()
    private val vPath = Path()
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

    private fun col(h: String) = Color.parseColor(h)
    private val goldL = col("#F5D27A"); private val gold = col("#D4AF37"); private val goldD = col("#8A6A1F"); private val ink = col("#14110A")

    private fun colors(): IntArray = when (mode) {
        Mode.LISTENING -> intArrayOf(gold, goldL, goldD, ink, gold)
        Mode.THINKING -> intArrayOf(goldD, ink, gold, ink, goldD)
        Mode.SPEAKING -> intArrayOf(goldL, gold, col("#FFE9A8"), goldD, goldL)
        Mode.WORKING -> intArrayOf(gold, goldD, ink, goldL, gold)
        Mode.ERROR -> intArrayOf(col("#EF4444"), col("#F97316"), col("#7F1D1D"), col("#EF4444"))
        Mode.IDLE -> intArrayOf(col("#3A3122"), col("#5C4C2A"), col("#3A3122"), col("#3A3122"))
    }

    private fun withAlpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val half = min(width, height) / 2f
        val baseR = half * 0.72f * (if (mode == Mode.WORKING) 0.84f else 1f)
        if (mode == Mode.SPEAKING) {
            val out = OutputLevel.current()
            val target = if (out >= 0f) out else 0.35f + 0.25f * sin(t * 14f) + 0.15f * sin(t * 23f)
            speakLevel = speakLevel * 0.5f + target.coerceIn(0f, 1f) * 0.5f
        }
        val pulse = when (mode) {
            Mode.LISTENING -> 1f + level * 0.14f + 0.025f * sin(t * 5f)
            Mode.SPEAKING -> 0.96f + speakLevel * 0.14f
            Mode.THINKING -> 1f + 0.02f * sin(t * 3f)
            Mode.WORKING -> 1f + 0.015f * sin(t * 4f)
            else -> 1f
        }
        val morph = vMorph
        val r = baseR * pulse * (1f - 0.25f * morph)
        if (r < 1f) return
        val bodyA = 1f - 0.85f * morph

        // هاله‌ی گرم
        val glowR = (r * (1.35f + (if (mode == Mode.SPEAKING) speakLevel * 0.25f else 0f))).coerceAtMost(half)
        paint.shader = RadialGradient(cx, cy, glowR, intArrayOf(withAlpha(colors()[0], (if (brand) 0.45f else 0.33f) * bodyA), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, glowR, paint)

        // موج‌های صدای میکروفون (گوش دادن)
        if (mode == Mode.LISTENING && bodyA > 0.05f) {
            for (k in 0 until 3) {
                val amp = r * (0.03f + level * 0.16f) * (1f - k * 0.25f)
                val rr = (r * (1.06f + k * 0.1f)).coerceAtMost(half - ring.strokeWidth)
                wave.reset()
                var a = 0f
                while (a <= 360f) {
                    val th = a / 180f * PI.toFloat()
                    val d = rr + amp * sin(th * (3 + k) + t * (6f + k * 2f)) * sin(th * 2f - t * 3f)
                    val x = cx + d * cos(th); val y = cy + d * sin(th)
                    if (a == 0f) wave.moveTo(x, y) else wave.lineTo(x, y)
                    a += 6f
                }
                wave.close()
                ring.strokeWidth = r * 0.035f
                ring.color = withAlpha(if (k == 0) goldL else gold, (0.55f - k * 0.15f) * (0.4f + level) * bodyA)
                c.drawPath(wave, ring)
            }
        }

        // بدنه‌ی چرخان
        c.save()
        c.rotate((t * (if (mode == Mode.THINKING) 25f else 40f)) % 360f, cx, cy)
        paint.shader = SweepGradient(cx, cy, colors(), null)
        paint.alpha = (255 * bodyA).toInt()
        c.drawCircle(cx, cy, r, paint)
        c.restore()
        paint.alpha = 255
        // درخشش مرکز
        paint.shader = RadialGradient(cx - r * 0.25f, cy - r * 0.3f, r, intArrayOf(withAlpha(Color.WHITE, 0.4f * bodyA), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, paint)

        // درخشش پیشرفت (کار در اپ‌ها)
        if (mode == Mode.WORKING && bodyA > 0.05f) {
            val sx = cx - r + ((t * 0.9f) % 1f) * r * 2.6f - r * 0.3f
            paint.shader = LinearGradient(sx - r * 0.35f, cy - r, sx + r * 0.35f, cy + r,
                intArrayOf(Color.TRANSPARENT, withAlpha(goldL, 0.55f * bodyA), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, paint)
        }
        paint.shader = null

        // حلقه و ذره‌های فکر کردن
        if ((mode == Mode.THINKING || mode == Mode.WORKING) && bodyA > 0.05f) {
            val rr = (r * 1.14f).coerceAtMost(half * 0.97f)
            ring.strokeWidth = r * 0.055f
            ring.color = withAlpha(goldL, 0.75f * bodyA)
            val sweep = 70f + 50f * sin(t * 3f)
            c.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, (t * (if (mode == Mode.THINKING) 160f else 240f)) % 360f, sweep, false, ring)
            if (mode == Mode.THINKING) {
                val orbitR = (r * 1.26f).coerceAtMost(half * 0.95f)
                for (i in 0 until 6) {
                    val th = t * 1.4f + i * (2 * PI.toFloat() / 6) + 0.25f * sin(t * 2f + i)
                    val pr = r * (0.045f + 0.02f * sin(t * 4f + i))
                    paint.color = withAlpha(if (i % 2 == 0) goldL else gold, 0.9f * bodyA)
                    c.drawCircle(cx + orbitR * cos(th), cy + orbitR * sin(th), pr, paint)
                }
            }
        }

        // نشان «V» طلایی لوگو
        if (morph > 0.01f) drawV(c, cx, cy, baseR * (0.85f + 0.15f * morph), morph)
    }

    private fun drawV(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        vPath.reset()
        vPath.moveTo(cx - 0.74f * s, cy - 0.56f * s)
        vPath.lineTo(cx - 0.40f * s, cy - 0.56f * s)
        vPath.lineTo(cx, cy + 0.26f * s)
        vPath.lineTo(cx + 0.40f * s, cy - 0.56f * s)
        vPath.lineTo(cx + 0.74f * s, cy - 0.56f * s)
        vPath.lineTo(cx + 0.05f * s, cy + 0.70f * s)
        vPath.lineTo(cx - 0.05f * s, cy + 0.70f * s)
        vPath.close()
        paint.shader = RadialGradient(cx, cy, s * 1.1f, intArrayOf(withAlpha(gold, 0.35f * a), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, s * 1.1f, paint)
        paint.shader = LinearGradient(cx, cy - 0.6f * s, cx, cy + 0.7f * s, intArrayOf(goldL, gold, goldD), null, Shader.TileMode.CLAMP)
        paint.alpha = (255 * a).toInt()
        c.drawPath(vPath, paint)
        paint.alpha = 255
        paint.shader = null
    }

    companion object { const val TAU = (2 * PI).toFloat() }
}
