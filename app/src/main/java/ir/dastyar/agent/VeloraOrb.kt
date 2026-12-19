package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * گوی داخل اپ: آرت‌ورک گوی انتخاب‌شده در تنظیمات (۲.۲۶، OrbArt؛ پیش‌فرض دود طلایی، با رنگ ردیف رنگ).
 * حالت‌ها (۲.۲۶ #5، OrbMotion): آرام = حرکت آرام و نور کم؛ گوش دادن = روشن‌تر و هلال نورانی لبه (با صدای میکروفون)؛
 * فکر کردن = چرخش و ذره‌ها؛ حرف زدن = تپش هم‌زمان با بلندی صدای TTS (OutputLevel).
 * [orbId] = null یعنی همیشه گوی تنظیمات؛ پیش‌نمایش تنظیمات و فهرست گوی‌ها شناسه‌ی ثابت می‌دهند.
 */
class VeloraOrb(context: Context) : View(context) {
    var orbId: String? = null
        set(v) { field = v; art = null; invalidate() }
    private var art: Bitmap? = null
    private var artTint = OrbTint.ORIGINAL
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF()
    private val arc = RectF()
    private var artId = ""
    /** فقط وقتی گوی یا رنگ همین نما عوض شده دوباره خوانده می‌شود (قبلاً هر تغییر هر ۱۹ کاشی را از نو پردازش می‌کرد) */
    private val onArtChanged: () -> Unit = {
        post {
            val id = orbId ?: OrbArt.currentId()
            if (id != artId || OrbArt.tintOf(id) != artTint) { art = null; invalidate() }
        }
    }

    /** قدیمی (میله‌های صدا)؛ از ۲.۲۶ حالت‌ها با نور، هلال لبه، ذره و تپش نشان داده می‌شوند. */
    var bars = true
    /** false = تصویر ثابت (کاشی‌های فهرست انتخاب، بدون مصرف باتری) */
    var animate = true
    /** بیدارباش روشن است: در حالت آرام کمی روشن‌تر */
    var ambient = false
        set(v) { field = v; invalidate() }

    var mode = OrbView.Mode.IDLE
        set(value) { field = value; invalidate() }
    var level = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }

    private val t0 = SystemClock.uptimeMillis()
    private var micS = 0f
    private var speakS = 0f
    private var still = true
    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        still = UiKit.reducedMotion(context) || !animate
        if (isVisible && !still) {
            if (!ticker.isStarted) ticker.start()
        } else ticker.cancel()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); OrbArt.listeners.add(onArtChanged) }

    override fun onDetachedFromWindow() { ticker.cancel(); OrbArt.listeners.remove(onArtChanged); super.onDetachedFromWindow() }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { art = null }

    private fun artBitmap(): Bitmap? {
        art?.let { return it }
        val s = minOf(width, height)
        if (s <= 0) return null
        val id = orbId ?: OrbArt.currentId()
        artTint = OrbArt.tintOf(id); artId = id
        return OrbArt.bitmap(context, id, s, artTint).also { art = it }
    }

    private val errFilter = android.graphics.LightingColorFilter(0xFFFF6A6A.toInt(), 0)
    private val goldL = Color.parseColor("#F5D27A")

    private fun withAlpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    override fun onDraw(canvas: Canvas) {
        val b = artBitmap()
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val out = if (mode == OrbView.Mode.SPEAKING) OutputLevel.current() else -1f
        if (out >= 0f) speakS = OrbMotion.smooth(speakS, out)
        micS = OrbMotion.smooth(micS, level)
        val f = OrbMotion.frame(mode, t, micS, if (out < 0f) -1f else speakS, still, ambient)
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f; val cy = height / 2f
        // جا برای هاله، هلال و ذره‌ها
        val r = size / 2f * 0.86f
        val edge = r * 0.80f   // لبه‌ی خود گوی در تصویرها
        val accent = when {
            mode == OrbView.Mode.ERROR -> Color.parseColor("#EF4444")
            else -> OrbTint.byId(artTint).rgb?.let { 0xFF000000.toInt() or it } ?: goldL
        }

        // هاله
        if (f.halo > 0.01f) {
            val gr = r * 1.16f
            glow.shader = RadialGradient(cx, cy, gr, intArrayOf(withAlpha(accent, 0.42f * f.halo), withAlpha(accent, 0.12f * f.halo), Color.TRANSPARENT),
                floatArrayOf(edge / gr * 0.85f, edge / gr * 1.1f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, gr, glow)
            glow.shader = null
        }

        // خود گوی
        if (b != null) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(f.scale, f.scale)
            canvas.rotate(f.rotation)
            dst.set(-r, -r, r, r)
            artPaint.colorFilter = if (mode == OrbView.Mode.ERROR) errFilter else null
            artPaint.alpha = (255 * f.brightness).toInt().coerceIn(0, 255)
            canvas.drawBitmap(b, null, dst, artPaint)
            canvas.restore()
        }

        val e = edge * f.scale
        // هلال نورانی لبه (گوش دادن)
        if (f.rim > 0.01f) {
            arc.set(cx - e, cy - e, cx + e, cy + e)
            val n = 18; val sweep = 160f
            for (pass in 0 until 3) {
                rimPaint.strokeWidth = e * floatArrayOf(0.11f, 0.055f, 0.022f)[pass]
                val pa = floatArrayOf(0.14f, 0.32f, 0.95f)[pass]
                for (i in 0 until n) {
                    val q = sin(PI.toFloat() * (i + 0.5f) / n)
                    rimPaint.color = withAlpha(if (pass == 2) Color.WHITE.let { blend(accent, it, 0.35f) } else accent, pa * f.rim * q)
                    canvas.drawArc(arc, f.rimAngle - sweep / 2 + i * sweep / n, sweep / n + 0.6f, false, rimPaint)
                }
            }
        }

        // ذره‌ها (فکر کردن)
        if (f.particles > 0) {
            val orbit = e * 1.12f
            for (i in 0 until f.particles) {
                val th = f.particlePhase + i * (2 * PI.toFloat() / f.particles) + 0.3f * sin(t * 2f + i)
                val pr = r * (0.022f + 0.012f * sin(t * 4f + i))
                dot.color = withAlpha(if (i % 2 == 0) accent else goldL, 0.85f)
                canvas.drawCircle(cx + orbit * cos(th), cy + orbit * sin(th), pr, dot)
            }
        }
    }

    private fun blend(a: Int, b: Int, k: Float): Int {
        fun ch(x: Int, s: Int) = (((x shr s) and 0xFF) * (1 - k) + ((b shr s) and 0xFF) * k).toInt()
        return (0xFF shl 24) or (ch(a, 16) shl 16) or (ch(a, 8) shl 8) or ch(a, 0)
    }
}
