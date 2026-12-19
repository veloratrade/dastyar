package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import androidx.core.content.res.ResourcesCompat
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** ۲.۲۹.۲: اجزای مشترک صفحه‌ی اصلی، گفت‌وگو و شخصی‌سازی (همان شکل‌های compose.py / fit.py). */
object VeloraType {
    private var medium: Typeface? = null
    private var bold: Typeface? = null
    fun medium(ctx: Context): Typeface = medium ?: (try { ResourcesCompat.getFont(ctx, R.font.vazirmatn_medium) } catch (_: Exception) { null } ?: Typeface.DEFAULT).also { medium = it }
    fun bold(ctx: Context): Typeface = bold ?: (try { ResourcesCompat.getFont(ctx, R.font.vazirmatn_bold) } catch (_: Exception) { null } ?: Typeface.DEFAULT_BOLD).also { bold = it }
    fun of(ctx: Context, isBold: Boolean) = if (isBold) bold(ctx) else medium(ctx)
}

/**
 * چیدمان با مختصات ماکاپ: هر فرزند MLp دارد (نوار fit و مستطیل به mock)؛ جای واقعی از [fit] خوانده می‌شود.
 * [bands] = null یعنی فرزندان مختصات پیکسلی مستقیم دارند (MLp.px).
 */
open class MockLayer(ctx: Context, val fit: () -> VeloraSpec.Fit?) : ViewGroup(ctx) {
    class MLp(val band: String?, val x0: Float, val y0: Float, val x1: Float, val y1: Float) : LayoutParams(0, 0)

    fun add(v: View, band: String, r: VeloraSpec.R) = add(v, band, r.x0, r.y0, r.x1, r.y1)
    fun add(v: View, band: String, x0: Float, y0: Float, x1: Float, y1: Float): View { addView(v, MLp(band, x0, y0, x1, y1)); return v }
    /** پیکسل مستقیم (برای چیزهایی که خودمان در onLayout حساب می‌کنیم) */
    fun addPx(v: View): View { addView(v, MLp(null, 0f, 0f, 0f, 0f)); return v }

    fun rectOf(lp: MLp, f: VeloraSpec.Fit): Rect {
        val l = f.x(lp.x0); val r = f.x(lp.x1)
        val t = f.y(lp.band!!, lp.y0); val b = f.y(lp.band, lp.y1)
        return Rect(l.roundToInt(), t.roundToInt(), r.roundToInt(), b.roundToInt())
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
        setMeasuredDimension(w, h)
        val f = fit() ?: return
        for (i in 0 until childCount) {
            val c = getChildAt(i); val lp = c.layoutParams as? MLp ?: continue
            if (lp.band == null) { measurePx(c); continue }
            val r = rectOf(lp, f)
            c.measure(MeasureSpec.makeMeasureSpec(max(0, r.width()), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(0, r.height()), MeasureSpec.EXACTLY))
        }
    }

    open fun measurePx(c: View) { c.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST)) }
    open fun layoutPx(c: View) { c.layout(0, 0, c.measuredWidth, c.measuredHeight) }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val f = fit() ?: return
        for (i in 0 until childCount) {
            val c = getChildAt(i); val lp = c.layoutParams as? MLp ?: continue
            if (lp.band == null) { layoutPx(c); continue }
            val rr = rectOf(lp, f)
            c.layout(rr.left, rr.top, rr.left + c.measuredWidth, rr.top + c.measuredHeight)
        }
    }

    override fun generateDefaultLayoutParams() = MLp(null, 0f, 0f, 0f, 0f)
    override fun checkLayoutParams(p: LayoutParams?) = p is MLp
}

/** تصویر بی‌حاشیه (هنر vl_* با رنگ اصلی) که کل قابش را پر می‌کند. */
class ArtView(ctx: Context, var bitmap: Bitmap?) : View(ctx) {
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun set(b: Bitmap?) { bitmap = b; invalidate() }
    override fun onDraw(c: Canvas) { val b = bitmap ?: return; dst.set(0f, 0f, width.toFloat(), height.toFloat()); c.drawBitmap(b, null, dst, p) }
}

/**
 * متن با جای‌گذاری «جوهر» مثل compose.text: نقطه‌ی لنگر (راست/چپ/وسط قاب) و مرکز عمودی جوهر روی مرکز قاب.
 * چندخطی (big): خط‌ها وسط‌چین با فاصله‌ی ثابت lineh.
 */
class InkText(ctx: Context, val spec: VeloraSpec.T, private val sizePx: () -> Float, private val lineHPx: () -> Float = { 0f }, private val maxWPx: () -> Float = { 0f }) : View(ctx) {
    var text: CharSequence = ""; set(v) { if (field != v) { field = v; contentDescription = v; invalidate() } }
    var color: Int = spec.color; set(v) { field = v; invalidate() }
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = VeloraType.of(ctx, spec.bold) }
    private val bounds = Rect()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    private fun fitWidth(t: CharSequence, maxW: Float): CharSequence {
        if (maxW <= 0f || Layout.getDesiredWidth(t, paint) <= maxW) return t
        var s = t.toString()
        while (s.length >= 4 && Layout.getDesiredWidth(s, paint) > maxW) s = s.dropLast(2).trimEnd() + "…"
        return s
    }

    private fun single(t: CharSequence, maxW: Float): StaticLayout {
        val tt = fitWidth(t, maxW)
        val w = ceil(Layout.getDesiredWidth(tt, paint)).toInt() + 2
        return StaticLayout.Builder.obtain(tt, 0, tt.length, paint, max(1, w)).setIncludePad(false)
            .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_RTL).setMaxLines(1).build()
    }

    override fun onDraw(c: Canvas) {
        if (text.isEmpty()) return
        paint.textSize = sizePx(); paint.color = color
        if (spec.glow > 0f) paint.setShadowLayer(spec.glow * 2.2f * (sizePx() / spec.size), 0f, 0f, (color and 0x00FFFFFF) or (0x8C shl 24)) else paint.clearShadowLayer()
        val s = text.toString()
        paint.getTextBounds(s, 0, s.length, bounds)
        val inkMid = (bounds.top + bounds.bottom) / 2f
        val maxW = maxWPx()
        if (spec.maxLines > 1) {
            val w = max(1, maxW.toInt())
            val sl = StaticLayout.Builder.obtain(text, 0, text.length, paint, w).setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_RTL).setIncludePad(false).build()
            val n = min(sl.lineCount, spec.maxLines); val lh = lineHPx()
            for (i in 0 until n) {
                var seg: CharSequence = text.subSequence(sl.getLineStart(i), sl.getLineEnd(i))
                if (i == n - 1 && sl.lineCount > n) seg = fitWidth(text.subSequence(sl.getLineStart(i), text.length).toString().trim() + "…", maxW)
                val one = single(seg.toString().trim(), maxW)
                val cy = height / 2f + (i - (n - 1) / 2f) * lh
                val lw = one.getLineWidth(0)
                c.save(); c.translate((width - lw) / 2f - one.getLineLeft(0), cy - inkMid - one.getLineBaseline(0))
                one.draw(c); c.restore()
            }
            return
        }
        val l = single(text, maxW)
        val lw = l.getLineWidth(0)
        // لبه‌ی چپ خطِ واقعی درون StaticLayout
        val lineLeft = l.getLineLeft(0)
        val x = when (spec.anchor) {
            VeloraSpec.Anchor.RIGHT -> width - lw
            VeloraSpec.Anchor.LEFT -> 0f
            VeloraSpec.Anchor.CENTER -> (width - lw) / 2f
        } - lineLeft
        c.save(); c.translate(x, height / 2f - inkMid - l.getLineBaseline(0)); l.draw(c); c.restore()
    }
}

/** میله‌های موج طلایی با سر گرد و گرادیان عمودی (compose.wave_bars)؛ با سطح صدا زنده می‌شود. */
class WaveBars(ctx: Context, private val base: FloatArray, private val barPx: () -> Float, private val gapPx: () -> Float) : View(ctx) {
    var colorTop = Color.rgb(255, 226, 140); var colorBottom = Color.rgb(206, 142, 32)
    var active = false; set(v) { field = v; if (!v) { for (i in hist.indices) hist[i] = 0f }; invalidate() }
    private val hist = FloatArray(base.size)
    private var phase = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun push(level: Float) { System.arraycopy(hist, 1, hist, 0, hist.size - 1); hist[hist.size - 1] = level.coerceIn(0f, 1f); phase += 0.6f; invalidate() }
    override fun onDraw(c: Canvas) {
        val bar = barPx(); val gap = gapPx(); val cy = height / 2f; val h = height.toFloat()
        var x = 0f
        for (i in base.indices) {
            val lv = if (active) (0.25f + 0.75f * max(hist[i], 0.15f)) * (0.85f + 0.15f * kotlin.math.sin(phase + i)) else 1f
            val hh = max(bar, base[i] * h * lv)
            r.set(x, cy - hh / 2, x + bar, cy + hh / 2)
            p.shader = LinearGradient(0f, r.top, 0f, r.bottom, colorTop, colorBottom, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, bar / 2, bar / 2, p)
            x += gap
        }
    }
}

/** شکل‌های برداری کوچک compose.py (کپی، بلندگو، ارسال، منو، آدمک) به رنگ اصلی. */
object VeloraIcons {
    enum class Kind { COPY, VOLUME, SEND, MENU, PERSON, CLOSE }
    fun draw(c: Canvas, kind: Kind, x: Float, y: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val s = size
        when (kind) {
            Kind.COPY -> { p.strokeWidth = max(2f, s / 11f)
                c.drawRoundRect(RectF(x + s * .32f, y + s * .12f, x + s * .9f, y + s * .7f), s * .1f, s * .1f, p)
                c.drawRoundRect(RectF(x + s * .1f, y + s * .32f, x + s * .68f, y + s * .9f), s * .1f, s * .1f, p) }
            Kind.VOLUME -> { p.strokeWidth = max(2f, s / 11f)
                val path = Path().apply { moveTo(x + s * .1f, y + s * .38f); lineTo(x + s * .28f, y + s * .38f); lineTo(x + s * .5f, y + s * .18f); lineTo(x + s * .5f, y + s * .82f); lineTo(x + s * .28f, y + s * .62f); lineTo(x + s * .1f, y + s * .62f); close() }
                c.drawPath(path, p)
                c.drawArc(RectF(x + s * .45f, y + s * .28f, x + s * .75f, y + s * .72f), -50f, 100f, false, p)
                c.drawArc(RectF(x + s * .45f, y + s * .12f, x + s * .95f, y + s * .88f), -50f, 100f, false, p) }
            Kind.SEND -> { p.strokeWidth = max(3f, s / 10f)
                // پیکان رو به راست؛ در فارسی (RTL) ارسال رو به چپ است: هنگام رسم آینه می‌شود
                val path = Path().apply { moveTo(x + s * .12f, y + s * .15f); lineTo(x + s * .9f, y + s * .5f); lineTo(x + s * .12f, y + s * .85f); lineTo(x + s * .26f, y + s * .5f); close() }
                c.drawPath(path, p); c.drawLine(x + s * .26f, y + s * .5f, x + s * .58f, y + s * .5f, p) }
            Kind.MENU -> { p.strokeWidth = max(3f, s / 9f); p.strokeCap = Paint.Cap.BUTT
                for (yy in floatArrayOf(.25f, .5f, .75f)) c.drawLine(x + s * .1f, y + s * yy, x + s * .9f, y + s * yy, p) }
            Kind.PERSON -> { p.style = Paint.Style.FILL
                val r = s * .2f; c.drawOval(RectF(x + s / 2 - r, y + s * .16f, x + s / 2 + r, y + s * .16f + 2 * r), p)
                c.drawArc(RectF(x + s * .14f, y + s * .58f, x + s * .86f, y + s * 1.15f), 180f, 180f, false, p) }
            Kind.CLOSE -> { p.strokeWidth = max(3f, s / 9f)
                c.drawLine(x + s * .22f, y + s * .22f, x + s * .78f, y + s * .78f, p); c.drawLine(x + s * .78f, y + s * .22f, x + s * .22f, y + s * .78f, p) }
        }
    }
}

/**
 * دکمه‌ی میکروفون توخالی: حلقه‌ی طلایی vl_ring + نماد vl_glyph_mic (یا پیکان ارسال/✕). [d] قطر بیرونی حلقه در پیکسل.
 * حلقه‌ی vl_ring در برش ۱۸۵×۱۸۰ خودش مرکزی در (۷۶،۷۸)×S دارد و قطر ۱۳۴ mock (compose.ring).
 */
class RingButton(ctx: Context, var ring: Bitmap, var glyph: Bitmap?, private val glyphFrac: Float) : View(ctx) {
    var icon: VeloraIcons.Kind? = null; set(v) { field = v; invalidate() }
    var iconColor = Color.rgb(240, 196, 92)
    var level = 0f; set(v) { field = v; invalidate() }
    var glowing = false; set(v) { field = v; invalidate() }
    /** قطر حلقه نسبت به قاب (قاب کمی بزرگ‌تر است تا هدف لمس و هاله جا شود) */
    var ringFrac = 1f
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    init { isClickable = true; isFocusable = true }
    override fun onDraw(c: Canvas) {
        val d = min(width, height) * ringFrac; val cx = width / 2f; val cy = height / 2f
        if (glowing) {
            glow.shader = android.graphics.RadialGradient(cx, cy, d * .62f, intArrayOf((iconColor and 0xFFFFFF) or ((70 + (120 * level).toInt()) shl 24), Color.TRANSPARENT), floatArrayOf(.6f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, d * .62f, glow)
        }
        val k = d / (134f * VeloraSpec.S)
        val rw = ring.width * k; val rh = ring.height * k
        val ox = 76f * VeloraSpec.S * k; val oy = 78f * VeloraSpec.S * k
        c.drawBitmap(ring, null, RectF(cx - ox, cy - oy, cx - ox + rw, cy - oy + rh), p)
        val ic = icon
        if (ic != null) {
            val s = d * .42f
            c.save()
            VeloraIcons.draw(c, ic, cx - s / 2, cy - s / 2, s, iconColor); c.restore()
        } else glyph?.let { g ->
            val gs = d * glyphFrac; val kk = gs / max(g.width, g.height)
            val gw = g.width * kk; val gh = g.height * kk
            c.drawBitmap(g, null, RectF(cx - gw / 2, cy - gh / 2, cx + gw / 2, cy + gh / 2), p)
        }
    }
}

/** حباب نُه‌برشی vl_pill (compose.nine): گوشه‌ها ثابت، ستون و ردیف وسط کشیده. */
object NinePill {
    fun draw(c: Canvas, pill: Bitmap, l: Float, t: Float, w: Float, h: Float, scale: Float, paint: Paint) {
        val sw = pill.width * scale; val sh = pill.height * scale
        val cwSrc = (pill.width - 1) / 2; val chSrc = pill.height / 2
        val cw = cwSrc * scale; val ch = chSrc * scale
        val ww = max(w, 2 * cw + 2); val hh = max(h, sh)
        val xs = floatArrayOf(l, l + cw, l + ww - cw, l + ww)
        val ys = if (hh > sh) floatArrayOf(t, t + ch, t + hh - ch, t + hh) else floatArrayOf(t, t + sh / 2, t + sh / 2, t + sh)
        val sx = intArrayOf(0, cwSrc, cwSrc + 1, pill.width)
        val sy = if (hh > sh) intArrayOf(0, chSrc - 1, chSrc, pill.height) else intArrayOf(0, chSrc, chSrc, pill.height)
        for (i in 0..2) for (j in 0..2) {
            if (xs[i + 1] - xs[i] <= 0f || ys[j + 1] - ys[j] <= 0f || sx[i + 1] <= sx[i] || sy[j + 1] <= sy[j]) continue
            c.drawBitmap(pill, Rect(sx[i], sy[j], sx[i + 1], sy[j + 1]), RectF(xs[i], ys[j], xs[i + 1], ys[j + 1]), paint)
        }
    }
}
