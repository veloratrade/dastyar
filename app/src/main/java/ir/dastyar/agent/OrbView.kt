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
 * گوی متحرک ولورا (رنگ‌های برند طلایی روی مشکی).
 * هر حالت حرکت خودش را دارد:
 *  - گوش دادن: نفس کشیدن + موج‌هایی که با بلندی صدای میکروفون تکان می‌خورند؛
 *  - فکر کردن: حلقه‌ی چرخان و ذره‌های طلایی که آرام دور گوی می‌چرخند؛
 *  - کار در اپ‌ها: گوی کوچک‌تر با درخشش پیشرفت (shimmer)؛
 *  - حرف زدن: تپش هم‌زمان با صدای واقعیِ در حال پخش (OutputLevel)؛
 * و هنگام بیدار شدن/خروج، برای لحظه‌ای لوگوی تازه‌ی ولورا (velora_logo، گرد) با گوی cross-fade می‌شود (vMorph).
 */
class OrbView(context: Context) : View(context) {
    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING, WORKING, ERROR }

    var mode: Mode = Mode.IDLE
        set(v) { field = v; updateAnim(); invalidate() }

    /** گوی بزرگ وسط صفحه: هاله‌ی پررنگ‌تر. */
    var brand = false

    /**
     * گوی «لوکس» صفحه‌ی خانه: کره‌ی طلایی شفاف با رشته‌های نور (همان زبان طراحی ویترین ولورا).
     * فقط گوی داخل اپ این را روشن می‌کند؛ گوی شناور روی برنامه‌ها همان طراحی قبلی را دارد.
     */
    var luxe = false
        set(v) { field = v; invalidate() }

    /** حالت آرام (بیدارباش روشن، منتظر «ولورا»): گوی در IDLE هم آهسته نفس می‌کشد. */
    var ambient = false
        set(v) { field = v; updateAnim(); invalidate() }

    /** گوی ثابت (مثلاً آواتار پیام‌ها) هرگز انیمیشن ندارد تا باتری مصرف نشود. */
    var static = false

    /** سطح صدای میکروفون ۰ تا ۱ برای حالت شنیدن */
    var level: Float = 0f
        set(v) { field = field * 0.6f + v.coerceIn(0f, 1f) * 0.4f; if (!anim.isRunning) invalidate() }

    /** ۰ = گوی، ۱ = لوگوی ولورا (velora_logo) برای بیدار شدن و خروج */
    var vMorph: Float = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    private var t = 0f
    private var speakLevel = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val wave = Path()
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 4000; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
        addUpdateListener { t = (t + 0.016f) % 1000f; invalidate() }
    }

    private var visibleNow = false

    /** انیمیشن فقط وقتی دیده می‌شود و فعال است. */
    private fun updateAnim() {
        val run = visibleNow && !static && (mode != Mode.IDLE || ambient) && isAttachedToWindow && !(luxe && UiKit.reducedMotion(context))
        if (run && !anim.isStarted) anim.start()
        if (!run && anim.isStarted) anim.cancel()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        visibleNow = isVisible; updateAnim()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); OrbArt.listeners.add(onArtChanged); updateAnim() }
    override fun onDetachedFromWindow() { anim.cancel(); OrbArt.listeners.remove(onArtChanged); super.onDetachedFromWindow() }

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
            else -> if (ambient) 1f + 0.0175f * (1f - cos(t * 1.57f)) else 1f
        }
        val morph = vMorph
        val r = baseR * pulse * (1f - 0.25f * morph)
        if (r < 1f) return
        val bodyA = 1f - 0.85f * morph

        if (luxe) drawLuxe(c, cx, cy, r, half, bodyA) else drawArt(c, cx, cy, r, half, bodyA)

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

        // لوگوی ولورا (velora_logo) هنگام بیدار شدن/خروج
        if (morph > 0.01f) drawLogo(c, cx, cy, baseR * (0.85f + 0.15f * morph), morph)
    }

    // ───── ۲.۲۶ (#3): آرت‌ورک گوی انتخاب‌شده در تنظیمات (OrbArt) برای همه‌ی گوی‌ها، از جمله گوی شناور بیدارباش
    private var artBmp: android.graphics.Bitmap? = null
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artDst = android.graphics.RectF()
    private val onArtChanged: () -> Unit = { post { artBmp = null; invalidate() } }
    private val errFilter = android.graphics.LightingColorFilter(0xFFFF6A6A.toInt(), 0)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); artBmp = null }

    /** گوی در تصویرهای ۱۰۲۴ حدود ۸۰٪ پهنا را می‌گیرد؛ طوری قرار می‌گیرد که لبه‌ی گوی روی شعاع r بنشیند. */
    private fun drawArt(c: Canvas, cx: Float, cy: Float, r: Float, half: Float, bodyA: Float) {
        val ah = (r / 0.80f).coerceAtMost(half * 1.15f)
        val b = artBmp ?: OrbArt.bitmap(context, OrbArt.currentId(), (ah * 2).toInt())?.also { artBmp = it } ?: return
        c.save()
        c.translate(cx, cy)
        val spin = when (mode) {
            Mode.THINKING -> (t * 60f) % 360f
            Mode.WORKING -> (t * 90f) % 360f
            Mode.IDLE -> if (ambient) 4f * sin(t * 1.2f) else 0f
            else -> 4f * sin(t * 1.5f)
        }
        c.rotate(spin)
        artDst.set(-ah, -ah, ah, ah)
        artPaint.colorFilter = if (mode == Mode.ERROR) errFilter else null
        // ۲.۲۶ (#5): نور هر حالت از OrbMotion (آرام = نور کم، گوش دادن = روشن، حرف زدن = با بلندی صدا)
        val f = OrbMotion.frame(mode, t, level, speakLevel, static, ambient || brand)
        artPaint.alpha = (255 * bodyA * f.brightness).toInt().coerceIn(0, 255)
        c.drawBitmap(b, null, artDst, artPaint)
        c.restore()
        // هلال نورانی لبه هنگام گوش دادن
        if (f.rim > 0.01f && bodyA > 0.05f) {
            val e = r * 1.0f
            rimArc.set(cx - e, cy - e, cx + e, cy + e)
            val n = 16; val sweep = 160f
            for (pass in 0 until 3) {
                ring.strokeWidth = e * floatArrayOf(0.11f, 0.055f, 0.022f)[pass]
                val pa = floatArrayOf(0.14f, 0.32f, 0.95f)[pass]
                for (i in 0 until n) {
                    val q = sin(PI.toFloat() * (i + 0.5f) / n)
                    ring.color = withAlpha(if (pass == 2) col("#FFF3C9") else goldL, pa * f.rim * q * bodyA)
                    c.drawArc(rimArc, f.rimAngle - sweep / 2 + i * sweep / n, sweep / n + 0.6f, false, ring)
                }
            }
        }
    }
    private val rimArc = android.graphics.RectF()

    // ───── گوی لوکس
    private var sphere: android.graphics.Bitmap? = null
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dimFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply {
        setSaturation(0.55f); postConcat(android.graphics.ColorMatrix().apply { setScale(0.68f, 0.68f, 0.68f, 1f) })
    })
    private val dst = android.graphics.RectF()

    /** کره با گرادیان شعاعی، رشته‌های نور (screen) و ذره‌های ریز؛ یک بار برای هر اندازه ساخته می‌شود. */
    private fun sphereFor(r: Int): android.graphics.Bitmap {
        sphere?.let { if (it.width == r * 2) return it }
        val size = (r * 2).coerceAtLeast(2)
        val b = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val k = Canvas(b)
        val s = size.toFloat()
        val clip = Path().apply { addCircle(s / 2, s / 2, s / 2, Path.Direction.CW) }
        k.clipPath(clip)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(s * 0.3f, s * 0.18f, s * 0.95f, intArrayOf(col("#FFF9CC"), col("#F7D475"), col("#D79523"), col("#925206"), col("#512703"), col("#FFBD30")),
            floatArrayOf(0f, 0.24f, 0.48f, 0.69f, 0.86f, 1f), Shader.TileMode.CLAMP)
        k.drawRect(0f, 0f, s, s, p)
        p.shader = null
        p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SCREEN)
        p.style = Paint.Style.STROKE
        val rnd = java.util.Random(7)
        val path = Path()
        val sc = s / 500f
        for (n in 0 until 300) {
            val a = n / 300f
            path.reset(); path.moveTo(-5 * sc, (150 + a * 325) * sc)
            path.cubicTo(150 * sc, (580 - a * 440) * sc, 360 * sc, (390 + a * 100) * sc, 510 * sc, (85 + 235 * a) * sc)
            p.color = Color.argb((255 * (0.025f + rnd.nextFloat() * 0.14f)).toInt(), 255, 184, 51)
            p.strokeWidth = (rnd.nextFloat() * 1.7f * sc).coerceAtLeast(0.4f)
            k.drawPath(path, p)
        }
        p.strokeWidth = sc
        for (n in 0 until 80) {
            k.save(); k.rotate(30f + n * 0.17f, 250 * sc, 242 * sc)
            p.color = Color.argb(12, 255, 208, 92)
            k.drawOval(250 * sc - (175 + n * 0.57f) * sc, 242 * sc - (248 - n * 0.16f) * sc, 250 * sc + (175 + n * 0.57f) * sc, 242 * sc + (248 - n * 0.16f) * sc, p)
            k.restore()
        }
        p.style = Paint.Style.FILL
        for (i in 0 until (2400 * sc * sc).toInt().coerceIn(400, 6000)) {
            val x = rnd.nextFloat() * s; val y = rnd.nextFloat() * s
            val rr = (Math.pow(rnd.nextDouble(), 6.0).toFloat() * 1.6f + 0.18f) * sc * 1.4f
            p.color = Color.argb((255 * rnd.nextFloat() * 0.8f).toInt(), 255, 227, 140)
            k.drawRect(x, y, x + rr, y + rr, p)
        }
        sphere?.recycle()
        sphere = b
        return b
    }

    private fun drawLuxe(c: Canvas, cx: Float, cy: Float, r: Float, half: Float, bodyA: Float) {
        val idleDim = mode == Mode.IDLE && !ambient
        // هاله‌ی بیرونی (0 0 32px #ffa60066، 0 0 85px #d4af3740)
        val glowR = (r * 1.6f).coerceAtMost(half)
        val boost = if (mode == Mode.SPEAKING) speakLevel * 0.25f else if (mode == Mode.LISTENING) level * 0.2f else 0f
        paint.shader = RadialGradient(cx, cy, glowR, intArrayOf(withAlpha(col("#FFA600"), (0.42f + boost) * bodyA * (if (idleDim) 0.4f else 1f)), withAlpha(gold, 0.22f * bodyA), Color.TRANSPARENT),
            floatArrayOf(r / glowR * 0.92f, (r / glowR + 1f) / 2f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, glowR, paint)
        paint.shader = null
        val bmp = sphereFor((min(width, height) * 0.5f * 0.72f).toInt().coerceAtLeast(8))
        dst.set(cx - r, cy - r, cx + r, cy + r)
        bmpPaint.alpha = (255 * bodyA).toInt()
        bmpPaint.colorFilter = if (idleDim) dimFilter else null
        c.save()
        c.rotate(if (static) 0f else (t * (if (mode == Mode.THINKING || mode == Mode.WORKING) 30f else 4f)) % 360f, cx, cy)
        c.drawBitmap(bmp, null, dst, bmpPaint)
        c.restore()
        // برق بالای کره و لبه‌ی روشن داخلی (inset 0 0 4px 2px #fff5c4)
        paint.shader = RadialGradient(cx - r * 0.36f, cy - r * 0.68f, r * 0.75f, intArrayOf(withAlpha(col("#FFF9CB"), 0.47f * bodyA), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, paint)
        paint.shader = RadialGradient(cx, cy, r, intArrayOf(Color.TRANSPARENT, withAlpha(col("#FFDF75"), 0.35f * bodyA), withAlpha(col("#FFF5C4"), 0.7f * bodyA)),
            floatArrayOf(0.82f, 0.95f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, paint)
        if (mode == Mode.ERROR) { paint.shader = null; paint.color = withAlpha(col("#EF4444"), 0.45f * bodyA); c.drawCircle(cx, cy, r, paint) }
        paint.shader = null
    }

    // ───── لوگوی تازه‌ی ولورا (velora_logo) در دایره، هنگام بیدار شدن و خروج؛ با گوی cross-fade می‌شود (نشان قدیمی «V» دیگر کشیده نمی‌شود)
    private val logo: android.graphics.drawable.Drawable? = try { context.getDrawable(R.drawable.velora_mark)?.mutate() } catch (_: Throwable) { null }
    private val clip = Path()

    private fun drawLogo(c: Canvas, cx: Float, cy: Float, s: Float, a: Float) {
        val d = logo ?: return
        val rr = s * 0.78f
        // هاله‌ی طلایی نرم پشت لوگو
        paint.shader = RadialGradient(cx, cy, s * 1.1f, intArrayOf(withAlpha(gold, 0.30f * a), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, s * 1.1f, paint)
        paint.shader = null
        c.save()
        clip.reset(); clip.addCircle(cx, cy, rr, Path.Direction.CW)
        c.clipPath(clip)
        d.setBounds((cx - rr).toInt(), (cy - rr).toInt(), (cx + rr).toInt(), (cy + rr).toInt())
        d.alpha = (255 * a).toInt().coerceIn(0, 255)
        d.draw(c)
        c.restore()
        // حاشیه‌ی طلایی کم‌رنگ (مثل UiKit.logoBadge)
        ring.strokeWidth = rr * 0.04f
        ring.color = withAlpha(goldL, 0.55f * a)
        c.drawCircle(cx, cy, rr, ring)
    }

    companion object { const val TAU = (2 * PI).toFloat() }
}
