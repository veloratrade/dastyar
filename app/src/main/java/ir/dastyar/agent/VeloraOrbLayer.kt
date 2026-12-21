package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * ۲.۲۹.۲: اُرب = خودِ نشان سربرگ (نسخه‌ی B). در حالت عادی فقط نشان را سر جایش در سربرگ می‌کشد؛ با بیدار شدن (میکروفون،
 * دکمه، کلمه‌ی بیدارباش) همان نشان به وسط صفحه می‌آید و بزرگ می‌شود: هاله‌ی طلایی که نفس می‌کشد، قوس روشنِ چرخان،
 * «گوش می‌دم…» و متن شنیده‌شده؛ پشتش محو و تیره (۳۶۰ms ورود / ۳۲۰ms خروج، FastOutSlowIn، برگشت‌پذیر از هر نقطه).
 * عددها: design/mockup-slicer/fit.json → orb.
 */
class VeloraOrbLayer(ctx: Context, private val fit: () -> VeloraSpec.Fit?, var emblem: Bitmap) : View(ctx) {
    enum class Mode { LISTENING, THINKING, SPEAKING }

    var mode = Mode.LISTENING; set(v) { field = v; invalidate() }
    var level = 0f; set(v) { field = field * 0.6f + v.coerceIn(0f, 1f) * 0.4f }
    var status = "گوش می‌دم…"; set(v) { field = v; invalidate() }
    var statusColor = Color.rgb(46, 227, 76); set(v) { field = v; invalidate() }
    var dotColor = Color.rgb(54, 207, 77)
    var partial = ""; set(v) { field = v; invalidate() }
    /** رنگ هاله و قوس (رنگ اصلی) */
    var haloColor = Color.rgb(255, 190, 70)
    var arcColor = Color.rgb(255, 238, 180)
    var onProgress: ((Float) -> Unit)? = null
    /** عکس محوشده‌ی محتوای پشت (یک‌چهارم اندازه) */
    var backdrop: Bitmap? = null
    /**
     * ۲.۲۹.۳: گوی انتخابی کاربر (تنظیمات ← صدا و گوی). null = نشان ولورا (پیش‌فرض، رفتار دقیق ۲.۲۹.۲).
     * در سربرگ همیشه نشان است؛ هنگام بزرگ شدن نشان به این گوی cross-fade می‌شود (k ∈ [CF0, CF1]) و برگشت برعکس.
     */
    var chosen: Bitmap? = null; set(v) { field = v; invalidate() }
    var onOrbTap: (() -> Unit)? = null
    var onScrimTap: (() -> Unit)? = null

    /** 0 = نشان در سربرگ، 1 = اُرب بزرگ وسط صفحه */
    var t = 0f; private set
    private var anim: ValueAnimator? = null
    private val ease = PathInterpolator(0.4f, 0f, 0.2f, 1f)
    private val reduced get() = UiKit.reducedMotion(context)
    private val start = System.nanoTime()
    /** برای نمای ثابت (تست): زمان ثابت */
    var frozenMs: Long? = null

    private val bp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    val isOut get() = t > 0f || (anim?.isRunning == true && target == 1f)
    private var target = 0f

    fun show(out: Boolean, animate: Boolean = true) {
        val to = if (out) 1f else 0f
        if (to == target && (anim?.isRunning == true || t == to)) return
        target = to
        anim?.cancel()
        if (!animate || reduced || !isAttachedToWindow) { setT(to); return }
        val dur = ((if (out) VeloraSpec.ORB_ENTER_MS else VeloraSpec.ORB_EXIT_MS) * kotlin.math.abs(to - t)).toLong().coerceAtLeast(1)
        // خطی روی پیشرفت؛ نرمی FastOutSlowIn در lerp اعمال می‌شود تا برگشت از وسط پرش نداشته باشد
        anim = ValueAnimator.ofFloat(t, to).apply {
            duration = dur; interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { setT(it.animatedValue as Float) }
            start()
        }
    }

    /** برای نمای ثابت در تست */
    fun setProgressForTest(v: Float) { target = v; setT(v) }

    private fun setT(v: Float) { t = v; onProgress?.invoke(e()); invalidate() }
    /** پیشرفت نرم‌شده */
    fun e() = ease.getInterpolation(t.coerceIn(0f, 1f))

    private fun now() = frozenMs ?: ((System.nanoTime() - start) / 1_000_000)

    private class Geo(val cx: Float, val cy: Float, val d: Float)
    private fun rest(f: VeloraSpec.Fit) = Geo(f.x(VeloraSpec.EMBLEM_CX), f.y("header", VeloraSpec.EMBLEM_CY), VeloraSpec.EMBLEM_W * f.us)
    private fun listen(f: VeloraSpec.Fit): Geo {
        val zone = f.inputTop - f.top
        val d = min(VeloraSpec.ORB_LISTEN_D_FRAC_W * f.w, VeloraSpec.ORB_LISTEN_D_FRAC_ZONE * zone)
        return Geo(f.w / 2f, f.top + zone * VeloraSpec.ORB_LISTEN_CY_FRAC, d)
    }
    private fun geo(f: VeloraSpec.Fit): Geo {
        val a = rest(f); val b = listen(f); val k = e()
        return Geo(a.cx + (b.cx - a.cx) * k, a.cy + (b.cy - a.cy) * k, a.d + (b.d - a.d) * k)
    }

    private fun alpha(c: Int, a: Float) = (c and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    override fun onDraw(c: Canvas) {
        val f = fit() ?: return
        val k = e()
        val g = geo(f)
        val r = g.d / 2f
        val ms = now()
        if (k > 0f) {
            backdrop?.let { b ->
                bp.alpha = (255 * k).toInt()
                c.save(); c.clipRect(0f, 0f, width.toFloat(), f.inputTop)
                c.drawBitmap(b, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), bp)
                c.restore(); bp.alpha = 255
            }
            // پرده‌ی تیره روی همه‌چیز بالای نوار ورودی (۶۰ پیکسل آخر محو)
            val bottom = f.inputTop - 10f
            p.shader = LinearGradient(0f, bottom - 60f, 0f, bottom, alpha(Color.BLACK, VeloraSpec.ORB_SCRIM * k), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(0f, bottom - 60f, width.toFloat(), bottom, p)
            p.shader = null; p.color = alpha(Color.BLACK, VeloraSpec.ORB_SCRIM * k)
            c.drawRect(0f, 0f, width.toFloat(), bottom - 60f, p)
            // هاله: نفس کشیدن ۱۶۰۰ms، با بلندی صدا
            val breath = if (reduced || mode == Mode.THINKING) .5f else (0.5f + 0.5f * sin(2 * PI * ms / VeloraSpec.HALO_BREATH_MS).toFloat())
            val lv = if (mode == Mode.THINKING) 0f else level
            val hs = 0.96f + 0.10f * breath + 0.06f * lv
            val ha = (0.35f + 0.40f * breath + 0.25f * lv).coerceAtMost(1f) * k
            val outer = r * 1.39f * hs
            p.shader = RadialGradient(g.cx, g.cy, outer, intArrayOf(alpha(haloColor, 0f), alpha(haloColor, 0f), alpha(haloColor, 0.85f * ha), alpha(haloColor, 0.32f * ha), alpha(haloColor, 0f)),
                floatArrayOf(0f, (r * .86f) / outer, (r * 1.0f) / outer, (r * 1.14f) / outer, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(g.cx, g.cy, outer, p); p.shader = null
            // دیسک شیشه‌ی تیره پشت نشان
            p.shader = RadialGradient(g.cx, g.cy, r * .99f, intArrayOf(alpha(Color.rgb(6, 5, 4), .92f * k), alpha(Color.rgb(6, 5, 4), .92f * k), alpha(Color.rgb(6, 5, 4), 0f)), floatArrayOf(0f, .9f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(g.cx, g.cy, r * .99f, p); p.shader = null
        }
        // خودِ نشان (نسخه‌ی B)؛ با گوی انتخابی دیگر، نشان در میانه‌ی بزرگ شدن به آن گوی محو می‌شود
        val cf = crossFade(k, chosen != null)
        val ew = g.d; val eh = ew * emblem.height / emblem.width
        if (cf < 1f) {
            bp.alpha = (255 * (1f - cf)).toInt()
            c.drawBitmap(emblem, null, RectF(g.cx - ew / 2, g.cy - eh / 2, g.cx + ew / 2, g.cy + eh / 2), bp)
            bp.alpha = 255
        }
        chosen?.let { o -> if (cf > 0f) {
            bp.alpha = (255 * cf).toInt()
            c.drawBitmap(o, null, RectF(g.cx - r, g.cy - r, g.cx + r, g.cy + r), bp)
            bp.alpha = 255
        } }
        if (k <= 0f) return
        // قوس روشن (دنباله‌دار) روی لبه، ۲۴۰۰ms در هر دور (فکر کردن: ۱۲۰۰ms)
        val turn = if (mode == Mode.THINKING) VeloraSpec.ARC_TURN_THINKING_MS else VeloraSpec.ARC_TURN_MS
        val rot = if (reduced) -120f else (ms % turn) * 360f / turn - 120f
        val rr = r * VeloraSpec.ORB_ARC_R_FRAC
        val sw = max(6f, r * .045f)
        val oval = RectF(g.cx - rr, g.cy - rr, g.cx + rr, g.cy + rr)
        val sweep = VeloraSpec.ARC_SWEEP_DEG
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        val sg = SweepGradient(g.cx, g.cy, intArrayOf(alpha(arcColor, 0f), alpha(arcColor, 0.08f * k), alpha(arcColor, .98f * k), alpha(arcColor, 0f)), floatArrayOf(0f, 0.02f, sweep / 360f, 1f))
        val m = android.graphics.Matrix(); m.setRotate(rot, g.cx, g.cy); sg.setLocalMatrix(m)
        p.shader = sg
        p.strokeWidth = sw * 3.2f; p.alpha = 80; c.drawArc(oval, rot, sweep, false, p)
        p.alpha = 255; p.strokeWidth = sw; c.drawArc(oval, rot, sweep, false, p)
        p.shader = null; p.style = Paint.Style.FILL
        // وضعیت زیر اُرب: نقطه‌ی سبز + «گوش می‌دم…» (در ۱۶۰ms آخر ورود ظاهر می‌شود)
        val sa = ((t * VeloraSpec.ORB_ENTER_MS - (VeloraSpec.ORB_ENTER_MS - 160)) / 160f).coerceIn(0f, 1f)
        if (sa > 0f) {
            tp.typeface = VeloraType.bold(context); tp.textSize = VeloraSpec.ORB_STATUS_SIZE * f.us; tp.color = alpha(statusColor, sa)
            val st = status
            val tw = tp.measureText(st)
            val ty = g.cy + r + VeloraSpec.ORB_STATUS_GAP * f.us
            val dot = VeloraSpec.ORB_STATUS_DOT * f.us; val gap = dot * 1.6f
            val xText = g.cx - (tw + gap + dot * 2) / 2
            val fm = tp.fontMetrics
            drawRtl(c, st, xText, ty - (fm.ascent + fm.descent) / 2)
            val dcx = xText + tw + gap + dot
            p.shader = RadialGradient(dcx, ty, dot * 2.4f, intArrayOf(alpha(dotColor, .5f * sa), alpha(dotColor, 0f)), null, Shader.TileMode.CLAMP)
            c.drawCircle(dcx, ty, dot * 2.4f, p); p.shader = null
            p.color = alpha(dotColor, sa); c.drawCircle(dcx, ty, dot, p)
            if (partial.isNotBlank()) {
                tp.typeface = VeloraType.medium(context); tp.textSize = VeloraSpec.ORB_PARTIAL_SIZE * f.us; tp.color = alpha(Color.rgb(230, 222, 200), sa * 220 / 255f)
                val pt = TextUtils.ellipsize(partial, tp, width * .86f, TextUtils.TruncateAt.START).toString()
                val pw = tp.measureText(pt)
                val pfm = tp.fontMetrics
                drawRtl(c, pt, g.cx - pw / 2, ty + dot * 5 - (pfm.ascent + pfm.descent) / 2)
            }
        }
        if (!reduced && frozenMs == null && isShown) postInvalidateOnAnimation()
    }

    companion object {
        const val CF0 = 0.35f; const val CF1 = 0.75f
        /** سهم گوی انتخابی در پیشرفت نرم‌شده‌ی [k] (۰ = فقط نشان) */
        fun crossFade(k: Float, hasChosen: Boolean): Float {
            if (!hasChosen) return 0f
            val x = ((k - CF0) / (CF1 - CF0)).coerceIn(0f, 1f)
            return x * x * (3 - 2 * x)
        }
    }

    private fun drawRtl(c: Canvas, s: String, left: Float, baseline: Float) {
        val l = android.text.StaticLayout.Builder.obtain(s, 0, s.length, tp, max(1, tp.measureText(s).toInt() + 2))
            .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL).setIncludePad(false).setMaxLines(1).build()
        c.save(); c.translate(left - l.getLineLeft(0), baseline - l.getLineBaseline(0)); l.draw(c); c.restore()
    }

    private var downIn = false
    private var downAt = 0L
    private var maxPointers = 1
    private var maxMajorDp = 0f
    private var maxSize = 0f
    private var longFired = false
    private val longPress = Runnable {
        if (!downIn || longFired) return@Runnable
        longFired = true
        onOrbGesture?.invoke(System.currentTimeMillis() - downAt, maxPointers, maxMajorDp, maxSize)
    }
    /**
     * ۲.۳۲.۱۲ §30 (OrbTouch): لمس اُرب با مدت، تعداد انگشت و اندازه‌ی سطح لمس؛ تصمیم فقط در [OrbTouch.decide] (MainActivity).
     * لمس طولانی همان لحظه‌ی رسیدن به [OrbTouch.LONG_MS] (انگشت هنوز روی اُرب) گزارش می‌شود؛ لمس کوتاه با بلند شدن انگشت.
     */
    var onOrbGesture: ((downMs: Long, pointers: Int, touchMajorDp: Float, size: Float) -> Unit)? = null

    private fun noteTouch(ev: MotionEvent) {
        maxPointers = maxOf(maxPointers, ev.pointerCount)
        val dpx = resources.displayMetrics.density.coerceAtLeast(0.5f)
        for (i in 0 until ev.pointerCount) { maxMajorDp = maxOf(maxMajorDp, ev.getTouchMajor(i) / dpx); maxSize = maxOf(maxSize, ev.getSize(i)) }
    }

    /**
     * ۲.۲۹.۳: لمس بیرون دایره بلعیده نمی‌شد و به دکمه‌ی زیر پرده می‌رسید (۲.۳۲.۱۴ §46: دیگر نمی‌رسد). ۲.۳۲.۱۲ §30: لمس بیرون دایره دیگر گفت‌وگو را نمی‌بندد
     * (لاگ ۲.۳۲.۱۱: پنج بار «endVoiceSession … scrimTap» با لمس ناخواسته)؛ فقط اُرب را به جای نشان برمی‌گرداند (کار ادامه دارد).
     */
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val f = fit() ?: return false
        if (t <= 0f && target == 0f) return false   // نشان سربرگ: لمس به دکمه‌ی دسترس‌پذیر زیرش می‌رسد
        if (ev.y >= f.inputTop) return false          // نوار ورودی زنده می‌ماند
        val g = geo(f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downIn = hypot(ev.x - g.cx, ev.y - g.cy) <= g.d / 2f
                downAt = System.currentTimeMillis(); maxPointers = 1; maxMajorDp = 0f; maxSize = 0f; longFired = false
                noteTouch(ev)
                if (!downIn) {
                    // پرده: لمس کوتاه = برگشت اُرب (بی توقف)؛ کف دست نادیده
                    onScrimGesture?.invoke(maxPointers, maxMajorDp, maxSize)
                    // ۲.۳۲.۱۴ §46 (ScreenTap): وقتی اُرب وسط است، لمس پرده به دکمه‌ی زیرش نمی‌رسد (diag 105–106: میان‌بر «زنگ» زیر پرده گفت‌وگو را بست)
                    return ScreenTap.backdrop(sessionOrTask = true, orbOut = true, palmOrMulti = false) != ScreenTap.D.PASS
                }
                removeCallbacks(longPress); postDelayed(longPress, OrbTouch.LONG_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> noteTouch(ev)
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (downIn && !longFired) { onOrbGesture?.invoke(System.currentTimeMillis() - downAt, maxPointers, maxMajorDp, maxSize); performClick() }
                downIn = false
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); downIn = false }
        }
        return true
    }
    /** ۲.۳۲.۱۲ §30: لمس پرده‌ی پشت اُرب (بیرون دایره) */
    var onScrimGesture: ((pointers: Int, touchMajorDp: Float, size: Float) -> Unit)? = null
    override fun performClick(): Boolean { super.performClick(); return true }
}
