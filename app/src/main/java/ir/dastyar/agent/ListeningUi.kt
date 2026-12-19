package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * 2.26 (#8): منطق خالص صفحه‌ی گوش دادن و کارت تأیید (با تست).
 *  - [EdgeGlow]: نور طلایی دور لبه‌ی صفحه (مثل Siri) هنگام گوش دادن، پررنگ‌تر با صدای کاربر؛
 *  - [ConfirmSheet]: کارت پایین صفحه با مخاطب/پیش‌نمایش و سه دکمه: تأیید (طلایی)، ویرایش، لغو.
 */
object EdgeGlow {
    /** شدت نور لبه ۰..۱ برای وضعیت صدا (listening/thinking/…) و بلندی میکروفون */
    fun target(state: String, level: Float): Float = when (state) {
        "listening" -> (0.55f + 0.45f * level.coerceIn(0f, 1f)).coerceAtMost(1f)
        "thinking" -> 0.25f
        else -> 0f
    }

    /** نرم شدن: روشن شدن سریع، خاموش شدن آرام‌تر */
    fun step(cur: Float, target: Float, dtMs: Long): Float {
        val k = if (target > cur) 0.012f else 0.005f
        val a = (1f - Math.exp((-k * dtMs).toDouble()).toFloat()).coerceIn(0f, 1f)
        return (cur + (target - cur) * a).coerceIn(0f, 1f)
    }
}

object ConfirmSheet {
    const val EDIT = "ویرایش"
    const val CANCEL = "لغو"

    /** سه دکمه به ترتیب: تأیید (متن خاص هر اقدام: «بفرست»، «زنگ بزن»…)، ویرایش، لغو */
    fun buttons(r: SafetyGuard.Risk): List<String> = listOf(ConfirmLabels.primary(r), EDIT, CANCEL)

    /** مخاطب از عنوان تأیید («فرستادن پیام به سارا در واتساپ» ← «سارا») */
    fun contactOf(title: String): String? {
        val m = Regex("(?:به|برای)\\s+([^\\s«»،,:]+(?:\\s+جان)?)").find(title) ?: return null
        return m.groupValues[1].takeIf { it.length in 2..24 && it !in setOf("شماره", "این", "اون", "همه") }
    }

    /** حرف اول آواتار مخاطب */
    fun initial(name: String?): String = name?.trim()?.firstOrNull()?.toString() ?: ""

    /** ویرایش: پیام ← متن پیام برای بازنویسی؛ بقیه ← همان درخواست تا کاربر اصلاحش کند. */
    fun editPrefill(r: SafetyGuard.Risk, detail: String, request: String): String = when {
        r == SafetyGuard.Risk.SEND_MESSAGE && detail.isNotBlank() -> "به‌جاش اینو بفرست: «$detail»"
        request.isNotBlank() -> request
        else -> detail
    }
}

/**
 * نور طلایی دور لبه‌ی صفحه هنگام گوش دادن (هیچ لمسی نمی‌گیرد). رنگ‌ها آرام دور لبه می‌چرخند؛ با صدای کاربر پررنگ‌تر.
 * «حذف انیمیشن‌ها»: نور ثابت، بدون چرخش.
 */
class EdgeGlowView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val m = Matrix()
    private var shader: SweepGradient? = null
    private var glow = 0f
    private var target = 0f
    private var last = SystemClock.uptimeMillis()
    private val t0 = SystemClock.uptimeMillis()
    private val reduced = UiKit.reducedMotion(context)
    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    init {
        isClickable = false; isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** وضعیت صدا و بلندی میکروفون */
    fun set(state: String, level: Float) {
        target = EdgeGlow.target(state, level)
        if (target > 0f && !ticker.isStarted && isAttachedToWindow) ticker.start()
        if (reduced) { glow = target; invalidate() }
    }

    override fun onDetachedFromWindow() { ticker.cancel(); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val gl = Color.parseColor("#F5D27A"); val g = Color.parseColor("#D4AF37"); val pe = Color.parseColor("#FFF3C9"); val d = Color.parseColor("#8A6A1F")
        shader = SweepGradient(w / 2f, h / 2f, intArrayOf(gl, pe, g, d, gl, pe, g, gl), null)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (!reduced) glow = EdgeGlow.step(glow, target, now - last)
        last = now
        if (glow < 0.01f) { if (target == 0f) ticker.cancel(); return }
        val s = shader ?: return
        if (!reduced) { m.setRotate(((now - t0) / 1000f * 40f) % 360f, width / 2f, height / 2f); s.setLocalMatrix(m) }
        p.shader = s
        val density = resources.displayMetrics.density
        val radius = 34f * density
        // چند لایه: پهن و کم‌رنگ ← باریک و روشن (هاله‌ی نرم بدون blur)
        val layers = floatArrayOf(26f, 16f, 9f, 4f)
        val alphas = floatArrayOf(0.10f, 0.18f, 0.32f, 0.85f)
        for (i in layers.indices) {
            val w = layers[i] * density
            p.strokeWidth = w
            p.alpha = (255 * alphas[i] * glow).toInt().coerceIn(0, 255)
            rect.set(w / 2 - 2 * density, w / 2 - 2 * density, width - w / 2 + 2 * density, height - w / 2 + 2 * density)
            c.drawRoundRect(rect, radius, radius, p)
        }
    }
}
