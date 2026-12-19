package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Bitmap
import android.graphics.RectF
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sin

/**
 * گوی داخل اپ: آرت‌ورک گوی انتخاب‌شده در تنظیمات (۲.۲۶، OrbArt؛ پیش‌فرض دود طلایی) با میله‌های طلایی که با صدای واقعی
 * میکروفون (level) و صدای در حال پخش (OutputLevel) می‌تپند.
 * [orbId] = null یعنی همیشه گوی تنظیمات را نشان بده؛ پیش‌نمایش تنظیمات و فهرست گوی‌ها شناسه‌ی ثابت می‌دهند.
 */
class VeloraOrb(context: Context) : View(context) {
    var orbId: String? = null
        set(v) { field = v; art = null; invalidate() }
    private var art: Bitmap? = null
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dst = RectF()
    private val onArtChanged: () -> Unit = { post { art = null; invalidate() } }
    /** بدون میله‌ها (فهرست انتخاب گوی) */
    var bars = true
    /** false = تصویر ثابت (کاشی‌های فهرست انتخاب، بدون مصرف باتری) */
    var animate = true
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val envelope = floatArrayOf(.18f,.48f,.78f,.43f,1f,.64f,.32f,.52f,.2f)
    var mode = OrbView.Mode.IDLE
        set(value) { field = value; invalidate() }
    var level = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    private var phase = 0f
    private var still = true
    private val pulse = ValueAnimator.ofFloat(0f, 6.283185f).apply {
        duration = 4200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        still = UiKit.reducedMotion(context) || !animate
        if (isVisible && !still) {
            if (!pulse.isStarted) pulse.start()
        } else pulse.cancel()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); OrbArt.listeners.add(onArtChanged) }

    override fun onDetachedFromWindow() { pulse.cancel(); OrbArt.listeners.remove(onArtChanged); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { art = null }

    private fun artBitmap(): Bitmap? {
        art?.let { return it }
        val s = minOf(width, height)
        if (s <= 0) return null
        return OrbArt.bitmap(context, orbId ?: OrbArt.currentId(), s).also { art = it }
    }

    private val errFilter = android.graphics.LightingColorFilter(0xFFFF6A6A.toInt(), 0)

    /** سطح صدای خروجی (همان صدایی که پخش می‌شود)؛ ‎-1 یعنی نامعلوم */
    private var speakLevel = -1f

    override fun onDraw(canvas: Canvas) {
        if (mode == OrbView.Mode.SPEAKING) {
            val out = OutputLevel.current()
            speakLevel = if (out < 0f) -1f else if (speakLevel < 0f) out else speakLevel * .5f + out * .5f
        }
        val size = minOf(width,height).toFloat()
        canvas.translate(width / 2f, height / 2f)
        canvas.save()
        if (!still) {
            val scale = 1f + .018f * sin(phase)
            canvas.scale(scale, scale)
            canvas.rotate(if (mode == OrbView.Mode.THINKING) phase * 57.29578f else 4f * sin(phase))
        }
        artBitmap()?.let { b ->
            val r = size / 2f
            dst.set(-r, -r, r, r)
            artPaint.colorFilter = if (mode == OrbView.Mode.ERROR) errFilter else null
            canvas.drawBitmap(b, null, dst, artPaint)
        }
        canvas.restore()
        if (!bars) return
        paint.color = UiKit.c(if (mode == OrbView.Mode.ERROR) UiKit.DANGER else UiKit.PRIMARY2)
        paint.strokeWidth = size * .013f
        for (i in envelope.indices) {
            val x = size * .028f * (i - 4)
            val strength = if (still) 1f else when (mode) {
                OrbView.Mode.LISTENING -> .65f + level * .85f
                OrbView.Mode.SPEAKING -> speakLevel.let { out -> if (out >= 0f) .5f + out * (1.0f + .25f * sin(phase * 9 + i)) else 1f + .4f * sin(phase * 6 + i) }
                OrbView.Mode.THINKING -> .45f + .35f * sin(phase * 3 - i)
                else -> .9f + .12f * sin(phase * 2 + i)
            }
            val y = size * .083f * strength * envelope[i]
            canvas.drawLine(x, -y, x, y, paint)
        }
    }
}
