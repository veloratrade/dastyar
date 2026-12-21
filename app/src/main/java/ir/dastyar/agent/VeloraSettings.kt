package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ۲.۳۰: صفحه‌های تنظیمات و منوی ≡ طبق پیش‌نمایش تأییدشده‌ی v2 (design/settings-preview/settings_preview.py).
 * همان عددها (dp/sp)، همان رنگ‌ها و همان ترتیب رسم؛ هر صفحه یک View که خودش می‌کشد و ناحیه‌های لمس را ثبت می‌کند
 * (لمس واقعی + TalkBack با ExploreByTouchHelper). اگر صفحه‌ای روی گوشی کوچک جا نشود، ردیف‌ها تا ۴۸dp کوچک می‌شوند و
 * فقط زیر آن صفحه اسکرول می‌خورد (canScroll).
 */
object SettingsInk {
    val BG = Color.rgb(7, 6, 5)
    val CREAM = Color.rgb(244, 240, 232)
    val SUB = Color.rgb(164, 156, 141)
    val VAL = Color.rgb(196, 188, 172)
    val DIM = Color.rgb(118, 112, 100)
    val CAP = Color.rgb(205, 168, 96)
    val GOLD = Color.rgb(240, 196, 92)
    val GOLD_L = Color.rgb(255, 228, 160)
    val GOLD_D = Color.rgb(178, 126, 38)
    val AMBER = Color.rgb(255, 176, 72)
    val RED = Color.rgb(240, 112, 96)
    val CHEV = Color.rgb(132, 124, 108)
    val HAIR = Color.argb(24, 255, 232, 190)
    fun a(c: Int, alpha: Int) = (c and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
}

/** ابزار رسم مشترک صفحه‌های تنظیمات و منو؛ همه‌چیز بر حسب dp مثل اسکریپت پیش‌نمایش. */
class SettingsPainter(val ctx: Context, val accent: VeloraLook.Accent = VeloraLook.Accent.GOLD) {
    val d = ctx.resources.displayMetrics.density
    /** متن به sp (با fontScale، حداکثر ×۱٫۱۵ تا صفحه‌ها همچنان جا شوند؛ متن بلند کوتاه می‌شود) */
    private val fs = ctx.resources.configuration.fontScale.coerceIn(0.85f, 1.15f)
    fun dp(v: Float) = v * d
    fun sp(v: Float) = v * d * fs
    private fun ac(c: Int) = if (accent == VeloraLook.Accent.GOLD) c else VeloraLook.recolorPixel(c or (0xFF shl 24), accent)
    val gold = ac(SettingsInk.GOLD); val goldL = ac(SettingsInk.GOLD_L); val goldD = ac(SettingsInk.GOLD_D); val cap = ac(SettingsInk.CAP)

    val T_PAGE get() = sp(21f); val T_HERO get() = sp(17f); val T_ROW get() = sp(15f); val T_VAL get() = sp(13f)
    val T_DESC get() = sp(11.5f); val T_SMALL get() = max(sp(11f), 29f * d / 2.625f)

    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = Rect()
    private val kBase = HashMap<Boolean, Float>()

    /** فاصله‌ی مرکز دیداری تا خط پایه (کسری از اندازه)، از واژه‌های فارسی معمول — همان _baseline_k */
    private fun baselineK(bold: Boolean): Float = kBase.getOrPut(bold) {
        // پِینت جدا: textSize پینت رسم دست نمی‌خورد (دور ۱: اولین متن هر وزن ۱۰۰px کشیده می‌شد)
        val k = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = VeloraType.of(ctx, bold); textSize = 100f }
        val b = Rect()
        listOf("تنظیمات", "ولورا", "صدای من", "حساب و هوش").map { w -> k.getTextBounds(w, 0, w.length, b); -(b.top + b.bottom) / 2f / 100f }.average().toFloat()
    }

    fun width(t: String, size: Float, bold: Boolean = false): Float { tp.typeface = VeloraType.of(ctx, bold); tp.textSize = size; return Layout.getDesiredWidth(t, tp) }

    private fun fit(t: String, maxW: Float): String {
        if (maxW <= 0f || Layout.getDesiredWidth(t, tp) <= maxW) return t
        var s = t
        while (s.length >= 4 && Layout.getDesiredWidth(s, tp) > maxW) s = s.dropLast(2).trimEnd() + "…"
        return s
    }

    enum class A { R, L, C }

    /** متن با مرکز دیداری روی cy؛ لنگر راست/چپ/وسط روی x. [minX]/[maxX] = حد ستون؛ متن بلندتر کوتاه می‌شود. جعبه‌ی متن را برمی‌گرداند. */
    fun text(c: Canvas?, t: String, x: Float, cy: Float, size: Float, bold: Boolean, color: Int, anchor: A = A.R, minX: Float = -1f, maxX: Float = -1f): RectF {
        tp.typeface = VeloraType.of(ctx, bold); tp.textSize = size; tp.color = color
        var w = Layout.getDesiredWidth(t, tp)
        var s = t
        val room = when (anchor) { A.R -> if (minX >= 0) x - minX else -1f; A.L -> if (maxX >= 0) maxX - x else -1f; A.C -> if (minX >= 0 && maxX >= 0) maxX - minX else -1f }
        if (room > 0 && w > room) { s = fit(t, room); w = Layout.getDesiredWidth(s, tp) }
        val left = when (anchor) { A.R -> x - w; A.L -> x; A.C -> x - w / 2 }
        val base = cy + baselineK(bold) * size
        if (c != null && s.isNotEmpty()) {
            val l = StaticLayout.Builder.obtain(s, 0, s.length, tp, max(1, ceil(w).toInt() + 2)).setIncludePad(false)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_RTL).setMaxLines(1).build()
            c.save(); c.translate(left - l.getLineLeft(0), base - l.getLineBaseline(0)); l.draw(c); c.restore()
        }
        return RectF(left, base - size * .8f, left + w, base + size * .25f)
    }

    // ───────── شکل‌ها
    fun vgrad(c: Canvas, r: RectF, radius: Float, top: Int, bot: Int) {
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, top, bot, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, radius, radius, p); p.shader = null
    }

    fun glow(c: Canvas, r: RectF, radius: Float, color: Int, alpha: Int, blur: Float) {
        p.reset(); p.isAntiAlias = true; p.color = SettingsInk.a(color, alpha); p.maskFilter = BlurMaskFilter(max(1f, blur), BlurMaskFilter.Blur.NORMAL)
        c.drawRoundRect(r, radius, radius, p); p.maskFilter = null
    }

    fun rrect(c: Canvas, r: RectF, radius: Float, fill: Int? = null, stroke: Int? = null, sw: Float = 2f) {
        p.reset(); p.isAntiAlias = true
        if (fill != null) { p.style = Paint.Style.FILL; p.color = fill; c.drawRoundRect(r, radius, radius, p) }
        if (stroke != null) { p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = stroke
            val h = sw / 2f; c.drawRoundRect(RectF(r.left + h, r.top + h, r.right - h, r.bottom - h), max(0f, radius - h), max(0f, radius - h), p) }
    }

    /** سطح فهرست گروهی: کارت تیره، لبه‌ی طلایی موئی که بالا روشن‌تر است */
    fun card(c: Canvas, r: RectF, radius: Float = dp(20f)) {
        vgrad(c, r, radius, Color.rgb(23, 21, 17), Color.rgb(16, 14, 12))
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = 2f
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, SettingsInk.a(gold, (255 * .34f).toInt()), SettingsInk.a(gold, (255 * .34f * .25f).toInt()), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(r.left + 1, r.top + 1, r.right - 1, r.bottom - 1), radius - 1, radius - 1, p); p.shader = null
    }

    fun hairline(c: Canvas, x0: Float, x1: Float, y: Float) { p.reset(); p.color = SettingsInk.HAIR; c.drawRect(x0, y, x1, y + 2f, p) }

    private fun stroke(color: Int, w: Float) { p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = w; p.color = color; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND }

    /** فلش «جلو» در RTL (رو به چپ)؛ x = نوک چپ */
    fun chevron(c: Canvas, x: Float, cy: Float, color: Int = SettingsInk.CHEV, s: Float = dp(5f)): Float {
        stroke(color, dp(1.8f)); c.drawPath(Path().apply { moveTo(x + s, cy - s * 1.6f); lineTo(x, cy); lineTo(x + s, cy + s * 1.6f) }, p); return s
    }

    /** کلید M3/One UI آینه‌شده: روشن = دستگیره چپ. xl = لبه‌ی چپ؛ ۴۶×۲۸dp */
    fun switch(c: Canvas, xl: Float, cy: Float, on: Boolean, dim: Boolean): RectF {
        val w = dp(46f); val h = dp(28f); val r = RectF(xl, cy - h / 2, xl + w, cy + h / 2)
        val tr: Float; val tcx: Float; val thumb: Int
        if (on) {
            if (!dim) glow(c, r, h / 2, gold, 60, 9f)
            if (!dim) vgrad(c, r, h / 2, ac(Color.rgb(255, 222, 140)), ac(Color.rgb(204, 148, 48))) else vgrad(c, r, h / 2, Color.rgb(120, 102, 66), Color.rgb(96, 80, 50))
            tr = h / 2 - dp(3f); tcx = xl + h / 2; thumb = if (!dim) Color.rgb(250, 246, 236) else Color.rgb(170, 164, 150)
            if (!dim) { p.reset(); p.isAntiAlias = true; p.color = Color.argb(120, 60, 36, 0); p.maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL); c.drawCircle(tcx, cy + 3, tr, p); p.maskFilter = null }
        } else {
            rrect(c, r, h / 2, Color.rgb(40, 37, 32), Color.rgb(98, 90, 74), dp(1.2f))
            tr = h / 2 - dp(6f); tcx = xl + w - h / 2; thumb = if (!dim) Color.rgb(150, 142, 126) else Color.rgb(96, 90, 80)
        }
        p.reset(); p.isAntiAlias = true; p.color = thumb; c.drawCircle(tcx, cy, tr, p)
        return r
    }

    fun slider(c: Canvas, xl: Float, cy: Float, w: Float, pct: Int, dim: Boolean): RectF {
        val th = dp(4f); val x1 = xl + w
        rrect(c, RectF(xl, cy - th / 2, x1, cy + th / 2), th / 2, Color.rgb(56, 51, 42))
        val kx = x1 - w * pct.coerceIn(0, 100) / 100f
        val col = if (!dim) gold else Color.rgb(110, 96, 66)
        if (x1 - kx > 1) vgrad(c, RectF(kx, cy - th / 2, x1, cy + th / 2), th / 2, if (!dim) goldL else col, if (!dim) goldD else col)
        val kr = dp(9f)
        if (!dim) { p.reset(); p.isAntiAlias = true; p.color = SettingsInk.a(gold, 90); p.maskFilter = BlurMaskFilter(7f, BlurMaskFilter.Blur.NORMAL); c.drawCircle(kx, cy, kr + 6, p); p.maskFilter = null }
        p.reset(); p.isAntiAlias = true; p.color = if (!dim) Color.rgb(252, 246, 232) else Color.rgb(150, 144, 130); c.drawCircle(kx, cy, kr, p)
        stroke(col, dp(1.6f)); c.drawCircle(kx, cy, kr - dp(.8f), p)
        return RectF(xl - kr, cy - kr, x1 + kr, cy + kr)
    }

    fun pill(c: Canvas?, label: String, xl: Float, cy: Float, filled: Boolean, h: Float = dp(34f), size: Float = sp(13f), padX: Float = dp(16f), color: Int = gold): RectF {
        val w = width(label, size, true) + 2 * padX
        val r = RectF(xl, cy - h / 2, xl + w, cy + h / 2)
        if (c != null) {
            val tc: Int
            if (filled) { glow(c, r, h / 2, color, 70, 10f); vgrad(c, r, h / 2, goldL, goldD); tc = Color.rgb(26, 18, 6) }
            else { rrect(c, r, h / 2, Color.rgb(30, 26, 19), color, dp(1.2f)); tc = goldL }
            text(c, label, xl + w / 2, cy, size, true, tc, A.C)
        }
        return r
    }

    fun needChipWidth(): Float = width("نیاز به دسترسی", T_SMALL) + dp(12f) + dp(14f) + dp(10f)

    /** «نیاز به دسترسی» توخالی: حلقه‌ی کهربایی، وسط تیره، نقطه‌ی توخالی */
    fun needChip(c: Canvas, xl: Float, cy: Float): RectF {
        val h = dp(22f); val w = needChipWidth(); val r = RectF(xl, cy - h / 2, xl + w, cy + h / 2)
        rrect(c, r, h / 2, Color.rgb(22, 16, 8), SettingsInk.a(SettingsInk.AMBER, 230), dp(1.2f))
        val dx = r.right - dp(12f)
        rrect(c, RectF(dx - dp(3.5f), cy - dp(3.5f), dx + dp(3.5f), cy + dp(3.5f)), dp(3.5f), Color.rgb(22, 16, 8), SettingsInk.AMBER, dp(1.2f))
        text(c, "نیاز به دسترسی", dx - dp(10f), cy, T_SMALL, false, SettingsInk.AMBER)
        return r
    }

    /** نشان شمارش توخالی ۲۴dp: حلقه‌ی کهربایی نازک، وسط تیره، رقم فارسی کهربایی وسط جوهر */
    fun countBadge(c: Canvas, n: Int, xRight: Float, cy: Float): RectF {
        val D = dp(24f); val r = RectF(xRight - D, cy - D / 2, xRight, cy + D / 2)
        stroke(SettingsInk.a(SettingsInk.AMBER, 90), dp(2f)); p.maskFilter = BlurMaskFilter(dp(2f), BlurMaskFilter.Blur.NORMAL); c.drawOval(r, p); p.maskFilter = null
        rrect(c, r, D / 2, Color.rgb(22, 16, 8), SettingsInk.AMBER, dp(1.3f))
        val t = FaDigits.toFa(n)
        tp.typeface = VeloraType.bold(ctx); tp.textSize = sp(12.5f); tp.color = SettingsInk.AMBER
        tp.getTextBounds(t, 0, t.length, bounds)
        c.drawText(t, r.centerX() - (bounds.left + bounds.right) / 2f, r.centerY() - (bounds.top + bounds.bottom) / 2f, tp)
        return r
    }

    fun check(c: Canvas, xl: Float, cy: Float, color: Int = gold, s: Float = dp(7f)): Float {
        stroke(color, dp(2f)); c.drawPath(Path().apply { moveTo(xl, cy); lineTo(xl + s * .8f, cy + s * .8f); lineTo(xl + s * 2.1f, cy - s * .9f) }, p); return s * 2.1f
    }

    /** نمادهای خطی طلایی (همان icon() پیش‌نمایش؛ مختصات ۰..۱) */
    fun icon(c: Canvas, kind: String, cx: Float, cy: Float, s: Float, color: Int) {
        val x0 = cx - s / 2; val y0 = cy - s / 2
        stroke(color, max(1.2f, s * .082f))
        fun X(v: Float): Float = x0 + v * s
        fun Y(v: Float): Float = y0 + v * s
        fun ln(vararg pts: Float) { val path = Path(); path.moveTo(X(pts[0]), Y(pts[1])); var i = 2; while (i < pts.size) { path.lineTo(X(pts[i]), Y(pts[i + 1])); i += 2 }; c.drawPath(path, p) }
        fun circ(x: Float, y: Float, r: Float, fill: Boolean = false) { if (fill) { p.style = Paint.Style.FILL; c.drawCircle(X(x), Y(y), r * s, p); p.style = Paint.Style.STROKE } else c.drawCircle(X(x), Y(y), r * s, p) }
        // PIL arc: درجه از محور x ساعت‌گرد، همان Canvas.drawArc
        fun arc(x: Float, y: Float, r: Float, a0: Float, a1: Float) { var sweep = a1 - a0; if (sweep < 0) sweep += 360f; c.drawArc(RectF(X(x - r), Y(y - r), X(x + r), Y(y + r)), a0, sweep, false, p) }
        when (kind) {
            "ai" -> { ln(.5f, .1f, .6f, .4f, .9f, .5f, .6f, .6f, .5f, .9f, .4f, .6f, .1f, .5f, .4f, .4f, .5f, .1f); circ(.84f, .18f, .055f, true) }
            "voice" -> floatArrayOf(.22f, .46f, .66f, .42f, .24f).forEachIndexed { i, hh -> val x = .18f + i * .16f; ln(x, .5f - hh / 2, x, .5f + hh / 2) }
            "look" -> { arc(.5f, .52f, .38f, 40f, 330f); ln(.79f, .73f, .64f, .62f, .58f, .74f); circ(.36f, .36f, .06f, true); circ(.56f, .28f, .06f, true); circ(.3f, .58f, .06f, true) }
            "perm" -> { ln(.5f, .08f, .84f, .22f, .8f, .58f, .5f, .9f, .2f, .58f, .16f, .22f, .5f, .08f); ln(.34f, .5f, .46f, .62f, .68f, .38f) }
            "bell" -> { ln(.24f, .7f, .28f, .4f); arc(.5f, .42f, .22f, 180f, 360f); ln(.72f, .4f, .76f, .7f, .24f, .7f); arc(.5f, .74f, .1f, 0f, 180f); circ(.5f, .14f, .04f, true) }
            "lock" -> { c.drawRoundRect(RectF(X(.22f), Y(.44f), X(.78f), Y(.88f)), s * .08f, s * .08f, p); arc(.5f, .44f, .18f, 180f, 360f); circ(.5f, .64f, .05f, true) }
            "info" -> { circ(.5f, .5f, .38f); circ(.5f, .31f, .045f, true); ln(.5f, .44f, .5f, .7f) }
            "home" -> { ln(.14f, .5f, .5f, .16f, .86f, .5f); ln(.24f, .42f, .24f, .84f, .76f, .84f, .76f, .42f); ln(.43f, .84f, .43f, .62f, .57f, .62f, .57f, .84f) }
            "memory" -> { arc(.38f, .5f, .26f, 90f, 270f); arc(.62f, .5f, .26f, 270f, 90f); ln(.5f, .24f, .5f, .76f); circ(.36f, .42f, .04f, true); circ(.64f, .58f, .04f, true) }
            "clock" -> { circ(.5f, .52f, .36f); ln(.5f, .52f, .5f, .32f); ln(.5f, .52f, .66f, .6f); ln(.2f, .14f, .1f, .26f); ln(.8f, .14f, .9f, .26f) }
            "log" -> for (y in floatArrayOf(.28f, .5f, .72f)) { ln(.38f, y, .86f, y); circ(.18f, y, .05f, true) }
            "call" -> { arc(.5f, .5f, .4f, 100f, 170f); ln(.13f, .38f, .2f, .2f, .36f, .3f, .3f, .42f); ln(.58f, .7f, .7f, .64f, .8f, .8f, .62f, .87f)
                c.drawRoundRect(RectF(X(.52f), Y(.1f), X(.9f), Y(.4f)), s * .07f, s * .07f, p); ln(.6f, .4f, .58f, .5f, .68f, .4f) }
            "gear" -> { for (i in 0 until 8) { val a = i * Math.PI / 4; ln((.5 + .3 * Math.cos(a)).toFloat(), (.5 + .3 * Math.sin(a)).toFloat(), (.5 + .42 * Math.cos(a)).toFloat(), (.5 + .42 * Math.sin(a)).toFloat()) }
                circ(.5f, .5f, .28f); circ(.5f, .5f, .1f) }
            "search" -> { circ(.44f, .44f, .26f); ln(.63f, .63f, .86f, .86f) }
            "plus" -> { ln(.5f, .2f, .5f, .8f); ln(.2f, .5f, .8f, .5f) }
        }
    }

    fun iconTile(c: Canvas, kind: String, cx: Float, cy: Float, D: Float = dp(32f)): RectF {
        val r = RectF(cx - D / 2, cy - D / 2, cx + D / 2, cy + D / 2)
        vgrad(c, r, D * .28f, ac(Color.rgb(64, 48, 22)), ac(Color.rgb(30, 24, 14)))
        rrect(c, r, D * .28f, null, SettingsInk.a(gold, 95), dp(.9f))
        icon(c, kind, cx, cy, D * .56f, goldL)
        return r
    }

    // ───────── هنرها
    private val bmCache = HashMap<String, Bitmap>()

    /** هنر سربرگ صفحه‌ی اصلی، محو و کم‌رنگ‌شونده به پایین (canvas() پیش‌نمایش) */
    fun headerArt(w: Int, alphaK: Float = .42f, pow: Float = 1.4f): Bitmap? = bmCache.getOrPut("hdr$w$alphaK") {
        val src = try { VeloraLook.art(ctx, R.drawable.vl_bg_header, accent) } catch (_: Throwable) { return null }
        val h = (w.toFloat() * src.height / src.width).roundToInt()
        val bm = Bitmap.createScaledBitmap(src, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        bm.setHasAlpha(true)   // هنر سربرگ مات است؛ بی این، آلفای محو نادیده گرفته می‌شد (دور ۱)
        VeloraLook.boxBlur(bm, 4f * w / 1080f)
        val px = IntArray(w * h); bm.getPixels(px, 0, w, 0, 0, w, h)
        for (y in 0 until h) { val k = Math.pow((1.0 - y.toDouble() / (h - 1)), pow.toDouble()).toFloat() * alphaK
            for (x in 0 until w) { val i = y * w + x; val a = ((px[i] ushr 24) * k).toInt(); px[i] = (px[i] and 0x00FFFFFF) or (a shl 24) } }
        bm.setPixels(px, 0, w, 0, 0, w, h); bm
    }

    /** نشان B؛ ۷٪ پایین نرم محو می‌شود (برش روی یک ردیف سخت تمام می‌شود) */
    fun emblem(): Bitmap? = bmCache.getOrPut("emblem") {
        val src = try { VeloraLook.art(ctx, R.drawable.vl_emblem_brand, accent) } catch (_: Throwable) { return null }
        val bm = src.copy(Bitmap.Config.ARGB_8888, true); val w = bm.width; val h = bm.height; val n = (h * .07f).toInt()
        val row = IntArray(w)
        for (i in 0 until n) { val y = h - n + i; val k = Math.pow(1.0 - i.toDouble() / max(1, n - 1), 1.5).toFloat()
            bm.getPixels(row, 0, w, 0, y, w, 1); for (x in 0 until w) { val a = ((row[x] ushr 24) * k).toInt(); row[x] = (row[x] and 0x00FFFFFF) or (a shl 24) }; bm.setPixels(row, 0, w, 0, y, w, 1) }
        bm
    }

    fun drawBitmap(c: Canvas, bm: Bitmap, dst: RectF, alpha: Int = 255) {
        p.reset(); p.isFilterBitmap = true; p.isAntiAlias = true; p.alpha = alpha; c.drawBitmap(bm, null, dst, p)
    }

    fun haloCircle(c: Canvas, cx: Float, cy: Float, r: Float, alpha: Int, blur: Float) {
        p.reset(); p.isAntiAlias = true; p.color = SettingsInk.a(gold, alpha); p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL); c.drawCircle(cx, cy, r, p); p.maskFilter = null
    }

    fun chatArt(): Bitmap? = bmCache.getOrPut("chatart") { try { VeloraLook.art(ctx, R.drawable.vl_chat_art, accent) } catch (_: Throwable) { return null } }

    /** قرص فلزی رنگ اصلی (personalize.metal_swatch) */
    fun swatch(c: Canvas, cx: Float, cy: Float, D: Float, a: VeloraLook.Accent) {
        p.reset(); p.isAntiAlias = true
        val stops = intArrayOf(Color.rgb(255, 236, 170), Color.rgb(236, 186, 82), Color.rgb(176, 120, 30), Color.rgb(246, 206, 110))
            .map { if (a == VeloraLook.Accent.GOLD) it else VeloraLook.recolorPixel(it, a) }.toIntArray()
        // t = 0.75·y + 0.25·x  ⇒ گرادیان مورب از بالا-چپ
        p.shader = LinearGradient(cx - D / 2, cy - D / 2, cx - D / 2 + D * .4f, cy - D / 2 + D * 1.2f, stops, floatArrayOf(0f, .35f, .62f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, D / 2, p); p.shader = null
    }
}

/** پایه‌ی صفحه‌های کشیده‌شده: ثبت ناحیه‌های لمس، لمس واقعی، TalkBack، اسکرول در گوشی‌های کوچک. */
abstract class SettingsCanvasView(ctx: Context) : View(ctx) {
    class Hit(val r: RectF, val label: String, val action: () -> Unit, val drag: ((Float) -> Unit)? = null)
    val hits = ArrayList<Hit>()
    var insetTop = 0; var insetBottom = 0
    var accent: VeloraLook.Accent = VeloraLook.Accent.GOLD; set(v) { field = v; painter = SettingsPainter(context, v); invalidate() }
    var painter = SettingsPainter(ctx, accent)
    protected var contentHeight = 0f
    protected var scrollYf = 0f
    /** پرچم‌های اندازه‌گیری (برای تست): کمترین ارتفاع ردیف و این‌که بیرون از صفحه رفت یا نه */
    var minRowDp = 0f; var overflowPx = 0f

    init { layoutDirection = LAYOUT_DIRECTION_RTL; isClickable = true; isFocusable = true }

    fun hit(r: RectF, label: String, drag: ((Float) -> Unit)? = null, action: () -> Unit) {
        // ناحیه‌ی لمس حداقل ۴۸dp
        val m = painter.dp(48f); val rr = RectF(r)
        if (rr.height() < m) { val e = (m - rr.height()) / 2; rr.top -= e; rr.bottom += e }
        if (rr.width() < m) { val e = (m - rr.width()) / 2; rr.left -= e; rr.right += e }
        hits.add(Hit(rr, label, action, drag))
    }

    protected abstract fun paint(c: Canvas)

    override fun onDraw(c: Canvas) {
        hits.clear()
        c.save(); c.translate(0f, -scrollYf); paint(c); c.restore()
        if (scrollYf != 0f) hits.forEach { it.r.offset(0f, -scrollYf) }
        touch?.invalidateRoot()
    }

    private var down: Hit? = null; private var downY = 0f; private var dragging = false; private var lastY = 0f; private var scrolling = false
    private fun at(x: Float, y: Float): Hit? = hits.lastOrNull { it.r.contains(x, y) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { down = at(e.x, e.y); downY = e.y; lastY = e.y; dragging = false; scrolling = false
                down?.drag?.let { dragging = true; it(e.x); parent?.requestDisallowInterceptTouchEvent(true) }; return true }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) { down?.drag?.invoke(e.x); return true }
                val maxScroll = max(0f, contentHeight - height)
                if (maxScroll > 0 && (scrolling || kotlin.math.abs(e.y - downY) > painter.dp(8f))) {
                    scrolling = true; down = null; scrollYf = (scrollYf - (e.y - lastY)).coerceIn(0f, maxScroll); invalidate()
                }
                lastY = e.y; return true
            }
            MotionEvent.ACTION_UP -> {
                val h = down; down = null
                if (!dragging && !scrolling && h != null && h.r.contains(e.x, e.y)) { playSoundEffect(android.view.SoundEffectConstants.CLICK); h.action() }
                dragging = false; scrolling = false; return true
            }
            MotionEvent.ACTION_CANCEL -> { down = null; dragging = false; scrolling = false }
        }
        return super.onTouchEvent(e)
    }

    /** لمس برای تست‌ها: اجرای همان ناحیه‌ای که روی صفحه است */
    fun tapLabel(label: String): Boolean { val h = hits.lastOrNull { it.label == label } ?: return false; h.action(); return true }
    fun labels(): List<String> = hits.map { it.label }

    private val touch: Touch? = Touch()
    init { ViewCompat.setAccessibilityDelegate(this, touch) }
    private inner class Touch : ExploreByTouchHelper(this@SettingsCanvasView) {
        override fun getVirtualViewAt(x: Float, y: Float): Int = hits.indexOfLast { it.r.contains(x, y) }.let { if (it < 0) INVALID_ID else it }
        override fun getVisibleVirtualViews(ids: MutableList<Int>) { hits.indices.forEach { ids.add(it) }; if (footerNode()) ids.add(hits.size) }
        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            // ۲.۳۲.۱۸: خط نسخه/پانویس یک گره‌ی متنی (لمس‌نشدنی) — TalkBack می‌خواندش و آزمون شبیه‌ساز جایش را با کارت‌ها می‌سنجد (§97)
            if (id == hits.size && footerNode()) {
                node.contentDescription = footerLabel; node.text = footerLabel; node.isClickable = false
                val f = RectF(footerRect).apply { offset(0f, -scrollYf) }  // مثل ناحیه‌های لمس: مختصات صفحه، نه محتوا
                node.setBoundsInParent(Rect(f.left.toInt(), f.top.toInt(), max(f.left.toInt() + 1, f.right.toInt()), max(f.top.toInt() + 1, f.bottom.toInt())))
                return
            }
            val h = hits.getOrNull(id); node.contentDescription = h?.label ?: ""
            val r = h?.r ?: RectF(0f, 0f, 1f, 1f); node.setBoundsInParent(Rect(r.left.toInt(), r.top.toInt(), max(r.left.toInt() + 1, r.right.toInt()), max(r.top.toInt() + 1, r.bottom.toInt())))
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK); node.isClickable = true
        }
        override fun onPerformActionForVirtualView(id: Int, action: Int, args: android.os.Bundle?): Boolean {
            if (action == AccessibilityNodeInfoCompat.ACTION_CLICK) { hits.getOrNull(id)?.action?.invoke(); invalidateVirtualView(id); sendEventForVirtualView(id, AccessibilityEvent.TYPE_VIEW_CLICKED); return true }
            return false
        }
    }
    override fun dispatchHoverEvent(e: MotionEvent): Boolean = (touch?.dispatchHoverEvent(e) ?: false) || super.dispatchHoverEvent(e)

    // ───────── قاب مشترک
    protected val W get() = width.toFloat()
    protected val H get() = height.toFloat()
    protected val M get() = painter.dp(16f)
    protected val X0 get() = M
    protected val X1 get() = W - M
    protected val CX0 get() = X0 + painter.dp(16f)
    protected val CX1 get() = X1 - painter.dp(16f)
    protected val limitY get() = H - insetBottom - painter.dp(28f)

    protected fun background(c: Canvas) {
        c.drawColor(SettingsInk.BG)
        painter.headerArt(width)?.let { c.drawBitmap(it, 0f, insetTop - painter.dp(30f), null) }
    }

    /** نوار ۵۶dp: بازگشت (رو به راست در RTL) + عنوان */
    protected fun appBar(c: Canvas, title: String, back: () -> Unit): Float {
        val P = painter; val cy = insetTop + P.dp(28f)
        val x = X1 - P.dp(4f); val s = P.dp(6.5f)
        P.p.reset(); P.p.isAntiAlias = true; P.p.style = Paint.Style.STROKE; P.p.strokeWidth = P.dp(2.4f); P.p.color = P.gold; P.p.strokeCap = Paint.Cap.ROUND; P.p.strokeJoin = Paint.Join.ROUND
        c.drawPath(Path().apply { moveTo(x - s, cy - s * 1.7f); lineTo(x, cy); lineTo(x - s, cy + s * 1.7f) }, P.p)
        hit(RectF(X1 - P.dp(40f), cy - P.dp(24f), W, cy + P.dp(24f)), "بازگشت", action = back)
        P.text(c, title, X1 - P.dp(28f), cy, P.T_PAGE, true, SettingsInk.CREAM, minX = X0)
        return insetTop + P.dp(56f)
    }

    protected fun caption(c: Canvas, t: String, y: Float): Float {
        painter.text(c, t, CX1, y + painter.dp(12f), painter.sp(12f), true, painter.cap, minX = X0); return y + painter.dp(24f)
    }

    /** ۲.۳۲.۱۷ §97: جای پانویس و پایین محتوا در آخرین کشیدن (برای تست «روی هم نیفتادن») */
    val footerRect = RectF()
    var contentBottomPx = 0f
    /** متن پانویس آخرین رسم (برای گره‌ی دسترس‌پذیری) */
    var footerLabel = ""
    private fun footerNode() = footerLabel.isNotBlank() && footerRect.width() > 0f && footerRect.height() > 0f
    /** طول اسکرول (۰ = صفحه جا می‌شود) — برای تست */
    val contentHeightForTest get() = contentHeight
    /** رندر/تست: اسکرول تا ته (بعد از یک بار کشیدن که طول محتوا معلوم شد) */
    fun scrollToEndForTest() { scrollYf = max(0f, contentHeight - height); invalidate() }

    /**
     * پانویس (مثلاً «ولورا ۲.۳۲.۱۷، نسخه‌ی شخصی»). ۲.۳۲.۱۷ §97 (FooterPlace): جای ثابتش ته صفحه است مگر محتوا به آن برسد؛ آن‌وقت بعد از
     * محتوا ([contentBottom]) با فاصله — هرگز روی کارت‌ها (صاحب پروژه ۱۴:۵۰: «شماره نسخه با متن‌ها روی هم افتاده»).
     */
    protected fun footer(c: Canvas, t: String, contentBottom: Float) {
        val fixed = H - insetBottom - painter.dp(14f)
        val y = FooterPlace.y(fixed, contentBottom, painter.dp(FOOTER_GAP_DP))
        contentBottomPx = contentBottom
        footerLabel = t
        footerRect.set(painter.text(c, t, W / 2, y, painter.T_SMALL, false, Color.rgb(146, 138, 122), SettingsPainter.A.C, minX = X0, maxX = X1))
        // پانویسی که پایین‌تر از جای ثابت رفت جزو طول اسکرول است
        FooterPlace.contentHeight(y, fixed, insetBottom + painter.dp(14f)).takeIf { it > 0f }?.let { contentHeight = max(contentHeight, it) }
    }

    companion object {
        /** فاصله‌ی مرکز پانویس از پایین محتوا (متن ۱۱sp ⇒ ≥ ۱۰dp فاصله‌ی خالی) */
        const val FOOTER_GAP_DP = 22f
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); scrollYf = 0f }
}

/** کارهای صفحه‌های تنظیمات (SettingsActivity پیاده می‌کند؛ تست‌ها ضبط می‌کنند) */
interface SettingsActions {
    fun back()
    fun openSection(id: String)
    fun item(id: String)
    /** کلید/لغزنده/گوی/رنگ: مقدار تازه (Boolean، Int درصد، String شناسه) */
    fun set(id: String, value: Any)
    fun review()
}

/** یک صفحه‌ی بخش (۸ بخش) */
class SettingsSectionView(ctx: Context, val section: SettingsCatalog.Section, var env: SettingsEnv, val actions: SettingsActions,
                          var orbs: List<Pair<String, Bitmap?>> = emptyList(), var footerSample: Boolean = false) : SettingsCanvasView(ctx) {
    /** مورد برجسته (از جستجو) */
    var highlight: String? = null

    /** برچسب‌های کوتاه نوار گوی (همان پیش‌نمایش؛ اسم کامل در «همه‌ی گوی‌ها») */
    private val ORB_SHORT = mapOf(OrbCatalog.EMBLEM to "نشان ولورا", "crescent_glass" to "هلال شیشه‌ای", "smoke" to "دود طلایی", "crystal" to "کریستال",
        "cres_liquidgold" to "طلای مایع", "silk_champagne" to "شامپاینی", "nightsky" to "آسمان شب")

    private val ORB_H get() = painter.dp(46f + 48f + 34f + 4f)

    override fun paint(c: Canvas) {
        val P = painter
        background(c)
        var y = appBar(c, section.title) { actions.back() } + P.dp(4f)
        val sid = section.id
        if (sid == "look") y += lookPreview(c, y) + P.dp(8f)
        if (sid == "info") y += infoBrand(c, y + P.dp(8f)) + P.dp(8f)
        val groups = section.groups
        val nRows = groups.sumOf { it.ids.size }
        val extra = groups.sumOf { (if (it.caption.isNotEmpty()) P.dp(24f) else P.dp(8f)).toDouble() }.toFloat() + P.dp(8f) * (groups.size - 1)
        val orbH = if (sid == "voice") ORB_H else 0f
        val avail = limitY - y - extra - orbH
        var rh = min(P.dp(64f), avail / (nRows - (if (sid == "voice") 1 else 0)))
        minRowDp = rh / P.d
        rh = max(rh, P.dp(48f))
        for ((gi, g) in groups.withIndex()) {
            if (gi > 0) y += P.dp(8f)
            y = if (g.caption.isNotEmpty()) caption(c, g.caption, y) else y + P.dp(8f)
            val hgt = g.ids.sumOf { (if (it == "voice.orb") orbH else rh).toDouble() }.toFloat()
            P.card(c, RectF(X0, y, X1, y + hgt))
            var yy = y
            for ((j, id) in g.ids.withIndex()) {
                val item = section.item(id)
                if (id == "voice.orb") { orbBlock(c, yy, item); yy += orbH }
                else { row(c, yy, rh, item, j == 0); yy += rh }
            }
            y = yy
        }
        overflowPx = max(0f, y - limitY)
        contentHeight = if (overflowPx > 0) y + insetBottom + P.dp(36f) else 0f
        val nn = SettingsState.needCount(sid, env)
        val dot = "، "
        footer(c, "${FaDigits.toFa(section.items.size)} مورد" + (if (nn > 0) "$dot${FaDigits.toFa(nn)} مورد نیاز به دسترسی" else "") + (if (footerSample) "${dot}وضعیت‌ها نمونه‌اند" else ""), y)
    }

    private fun row(c: Canvas, y: Float, rh: Float, item: SettingsCatalog.Item, first: Boolean) {
        val P = painter; val cy = y + rh / 2
        val ctrl = SettingsState.ctrl(item.id, env)
        val dim = ctrl.isDim
        if (!first) P.hairline(c, X0, CX1, y)
        if (highlight == item.id) P.rrect(c, RectF(X0 + 2, y + 2, X1 - 2, y + rh - 2), P.dp(14f), SettingsInk.a(P.gold, 26))
        val ty = cy - P.dp(10.5f); val dy = cy + P.dp(11.5f)
        var tcol = if (dim) SettingsInk.SUB else SettingsInk.CREAM; val dcol = if (dim) SettingsInk.DIM else SettingsInk.SUB
        val tlim: Float; val dlim: Float
        val rowRect = RectF(X0, y, X1, y + rh)
        if (ctrl == Ctrl.Need) {
            val chip = P.needChip(c, CX0, ty)
            tlim = chip.right + P.dp(12f)
            val chw = P.chevron(c, CX0 + P.dp(2f), dy, P.gold, P.dp(4f))
            val b = P.text(c, "فعال‌سازی", CX0 + P.dp(2f) + chw + P.dp(8f), dy, P.T_VAL, true, P.goldL, SettingsPainter.A.L)
            dlim = b.right + P.dp(12f)
            hit(rowRect, "${item.title}: نیاز به دسترسی، فعال‌سازی") { actions.item(item.id) }
        } else {
            val r = control(c, ctrl, cy, item, rowRect)
            if (ctrl is Ctrl.Danger) tcol = Color.rgb(250, 214, 206)
            tlim = r + P.dp(16f); dlim = tlim
        }
        P.text(c, item.title, CX1, ty, P.T_ROW, false, tcol, minX = tlim)
        P.text(c, if (item.id == "info.version") SettingsState.versionDesc(env) else item.desc, CX1, dy, P.T_DESC, false, dcol, minX = dlim)
    }

    /** کنترل انتهای ردیف (سمت چپ در RTL)؛ لبه‌ی راستش را برمی‌گرداند و ناحیه‌ی لمس ردیف را ثبت می‌کند */
    private fun control(c: Canvas, ctrl: Ctrl, cy: Float, item: SettingsCatalog.Item, row: RectF): Float {
        val P = painter; val x = CX0; val id = item.id
        return when (ctrl) {
            is Ctrl.Sw -> { P.switch(c, x, cy, ctrl.on, ctrl.dim)
                hit(row, "${item.title}: ${if (ctrl.on) "روشن" else "خاموش"}") { actions.set(id, !ctrl.on) }; x + P.dp(46f) }
            is Ctrl.Value -> { val cw = P.chevron(c, x + P.dp(2f), cy, if (ctrl.dim) SettingsInk.DIM else SettingsInk.CHEV)
                hit(row, if (ctrl.text.isEmpty()) item.title else "${item.title}: ${ctrl.text}") { actions.item(id) }
                if (ctrl.text.isNotEmpty()) P.text(c, ctrl.text, x + P.dp(2f) + cw + P.dp(10f), cy, P.T_VAL, false, if (ctrl.dim) SettingsInk.DIM else SettingsInk.VAL, SettingsPainter.A.L, maxX = W / 2).right
                else x + P.dp(2f) + cw }
            is Ctrl.Plain -> P.text(c, ctrl.text, x, cy, P.T_VAL, false, SettingsInk.SUB, SettingsPainter.A.L).right.also { hit(row, "${item.title}: ${SettingsState.versionDesc(env)}") { actions.item(id) } }
            is Ctrl.Slider -> { val b = P.text(c, ctrl.label, x, cy, P.T_VAL, false, if (ctrl.dim) SettingsInk.DIM else SettingsInk.VAL, SettingsPainter.A.L)
                val w = P.dp(96f); val sx = b.right + P.dp(12f) + P.dp(9f)
                val r = P.slider(c, sx, cy, w, ctrl.pct, ctrl.dim)
                // لغزنده از راست پر می‌شود (RTL)
                hit(RectF(r.left - P.dp(8f), row.top, r.right + P.dp(8f), row.bottom), "${item.title}: ${ctrl.label}", drag = { tx -> actions.set(id, (((sx + w - tx) / w) * 100f).roundToInt().coerceIn(0, 100)) }) {}
                hit(RectF(r.right + P.dp(8f), row.top, row.right, row.bottom), item.title) { actions.item(id) }
                sx + w + P.dp(9f) }
            is Ctrl.Btn -> { val r = P.pill(c, ctrl.label, x, cy, filled = false, h = P.dp(32f), size = P.sp(12.5f)); hit(row, "${item.title}: ${ctrl.label}") { actions.item(id) }; r.right }
            is Ctrl.Danger -> { val b = P.text(c, ctrl.label, x, cy, P.T_VAL, true, SettingsInk.RED, SettingsPainter.A.L); hit(row, item.title) { actions.item(id) }; b.right }
            is Ctrl.Ok -> { val cw = P.check(c, x + P.dp(2f), cy); hit(row, "${item.title}: ${ctrl.text}") { actions.item(id) }
                P.text(c, ctrl.text, x + P.dp(2f) + cw + P.dp(8f), cy, P.T_VAL, false, SettingsInk.SUB, SettingsPainter.A.L).right }
            is Ctrl.Thumb -> { val cw = P.chevron(c, x + P.dp(2f), cy)
                val b = P.text(c, ctrl.label, x + P.dp(2f) + cw + P.dp(10f), cy, P.T_VAL, false, SettingsInk.VAL, SettingsPainter.A.L)
                val tw = P.dp(26f); val th = P.dp(40f); val tx0 = b.right + P.dp(10f)
                val tr = RectF(tx0, cy - th / 2, tx0 + tw, cy + th / 2)
                P.chatArt()?.let { art ->
                    val srcH = (art.width * th / tw).toInt().coerceAtMost(art.height - 300)
                    c.save(); val path = Path().apply { addRoundRect(tr, P.dp(6f), P.dp(6f), Path.Direction.CW) }; c.clipPath(path)
                    c.drawBitmap(art, Rect(0, 300, art.width, 300 + srcH), tr, Paint(Paint.FILTER_BITMAP_FLAG)); c.restore()
                }
                P.rrect(c, tr, P.dp(6f), null, SettingsInk.a(P.gold, 150), P.dp(1f))
                hit(row, "${item.title}: ${ctrl.label}") { actions.item(id) }
                tx0 + tw }
            is Ctrl.Swatch -> { val D = P.dp(22f); val gap = P.dp(8f); val accs = VeloraLook.Accent.values().reversed()
                val xs = x + D / 2 + P.dp(4f)
                hit(row, item.title) { actions.item(id) }
                for ((i, a) in accs.withIndex()) {
                    val cx = xs + i * (D + gap)
                    P.swatch(c, cx, cy, D, a)
                    if (a.id == ctrl.selected) P.rrect(c, RectF(cx - D / 2 - P.dp(4f), cy - D / 2 - P.dp(4f), cx + D / 2 + P.dp(4f), cy + D / 2 + P.dp(4f)), D / 2 + P.dp(4f), null, P.goldL, P.dp(1.6f))
                    hit(RectF(cx - (D + gap) / 2, cy - D / 2 - P.dp(4f), cx + (D + gap) / 2, cy + D / 2 + P.dp(4f)), "رنگ ${a.label}") { actions.set(id, a.id) }
                }
                xs + 4 * (D + gap) + D / 2 + P.dp(4f) }
            Ctrl.Orb, Ctrl.Need -> x
        }
    }

    /** «گوی ولورا»: ردیف عنوان + نوار افقی گوی‌ها (لبه‌ی چپ محو = ادامه دارد) */
    private fun orbBlock(c: Canvas, y: Float, item: SettingsCatalog.Item) {
        val P = painter; val ty = y + P.dp(19f)
        val cw = P.chevron(c, CX0 + P.dp(2f), ty + P.dp(10.5f))
        val b = P.text(c, "همه‌ی ${FaDigits.toFa(OrbCatalog.ALL.size)} گوی", CX0 + P.dp(2f) + cw + P.dp(10f), ty + P.dp(10.5f), P.T_VAL, false, P.goldL, SettingsPainter.A.L)
        hit(RectF(X0, y, b.right + P.dp(12f), y + P.dp(46f)), "همه‌ی گوی‌ها") { actions.item(item.id) }
        P.text(c, item.title, CX1, ty, P.T_ROW, false, SettingsInk.CREAM, minX = b.right + P.dp(16f))
        P.text(c, item.desc, CX1, ty + P.dp(21f), P.T_DESC, false, SettingsInk.SUB, minX = b.right + P.dp(16f))
        val D = P.dp(48f); val gap = P.dp(20f); val top = y + P.dp(46f); val stripH = D + P.dp(34f)
        // لایه‌ی نوار (تا محو لبه‌ی چپ با DST_IN)
        val save = c.saveLayer(X0, top, X1, top + stripH, null)
        val sx1 = CX1
        for ((i, o) in orbs.withIndex()) {
            val cx = sx1 - D / 2 - P.dp(4f) - i * (D + gap); val cyo = top + D / 2 + P.dp(6f)
            if (cx + D / 2 < X0) break
            val sel = i == 0
            P.p.reset(); P.p.isAntiAlias = true; P.p.color = Color.rgb(10, 9, 7); c.drawCircle(cx, cyo, D / 2, P.p)
            o.second?.let { bm ->
                val s = if (o.first == OrbCatalog.EMBLEM) D * .9f else D - P.dp(4f)
                val h = s * bm.height / bm.width
                P.drawBitmap(c, bm, RectF(cx - s / 2, cyo - h / 2, cx + s / 2, cyo + h / 2))
            }
            if (sel) {
                P.p.reset(); P.p.isAntiAlias = true; P.p.style = Paint.Style.STROKE; P.p.strokeWidth = P.dp(3f); P.p.color = SettingsInk.a(P.gold, 150)
                P.p.maskFilter = BlurMaskFilter(6f, BlurMaskFilter.Blur.NORMAL); c.drawCircle(cx, cyo, D / 2 + P.dp(5f), P.p); P.p.maskFilter = null
                P.rrect(c, RectF(cx - D / 2 - P.dp(4f), cyo - D / 2 - P.dp(4f), cx + D / 2 + P.dp(4f), cyo + D / 2 + P.dp(4f)), D / 2 + P.dp(4f), null, P.goldL, P.dp(2f))
                val bx = cx + D / 2 - P.dp(5f); val by = cyo - D / 2 + P.dp(5f); val br = P.dp(8.5f)
                P.p.reset(); P.p.isAntiAlias = true; P.p.color = P.gold; c.drawCircle(bx, by, br, P.p)
                P.p.style = Paint.Style.STROKE; P.p.strokeWidth = 3f; P.p.color = Color.rgb(20, 16, 10); c.drawCircle(bx, by, br, P.p)
                P.p.strokeWidth = max(3f, br * .28f); P.p.strokeCap = Paint.Cap.ROUND; P.p.strokeJoin = Paint.Join.ROUND
                c.drawPath(Path().apply { moveTo(bx - br * .45f, by + br * .02f); lineTo(bx - br * .1f, by + br * .38f); lineTo(bx + br * .5f, by - br * .35f) }, P.p)
            } else P.rrect(c, RectF(cx - D / 2, cyo - D / 2, cx + D / 2, cyo + D / 2), D / 2, null, Color.rgb(92, 80, 58), P.dp(.8f))
            val peek = cx - (D + gap) / 2 < X0 + P.dp(10f)
            val name = ORB_SHORT[o.first] ?: OrbCatalog.byId(o.first).fa
            if (!peek) P.text(c, name, cx, cyo + D / 2 + P.dp(16f), P.T_SMALL, sel, if (sel) P.goldL else SettingsInk.SUB, SettingsPainter.A.C,
                minX = cx - (D + gap) / 2 + P.dp(2f), maxX = cx + (D + gap) / 2 - P.dp(2f))
            hit(RectF(cx - (D + gap) / 2, top, cx + (D + gap) / 2, top + stripH), "گوی $name${if (sel) "، انتخاب‌شده" else ""}") { actions.set("voice.orb", o.first) }
        }
        // محو لبه‌ی چپ (۶۴dp)
        P.p.reset(); P.p.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        P.p.shader = LinearGradient(X0, 0f, X0 + P.dp(64f), 0f, Color.argb(0, 0, 0, 0), Color.argb(255, 0, 0, 0), Shader.TileMode.CLAMP)
        c.drawRect(X0, top, X1, top + stripH, P.p); P.p.shader = null; P.p.xfermode = null
        c.restoreToCount(save)
    }

    /** پیش‌نمایش زنده‌ی ظاهر گفت‌وگو (۱۲۰dp) */
    private fun lookPreview(c: Canvas, y: Float): Float {
        val P = painter; val h = P.dp(120f); val r = RectF(X0, y, X1, y + h)
        P.chatArt()?.let { art ->
            val srcH = (art.width * h / r.width()).toInt()
            c.save(); c.clipPath(Path().apply { addRoundRect(r, P.dp(20f), P.dp(20f), Path.Direction.CW) })
            c.drawBitmap(art, Rect(0, 620, art.width, min(art.height, 620 + srcH)), r, Paint(Paint.FILTER_BITMAP_FLAG))
            c.drawColor(Color.argb(70, 0, 0, 0)); c.restore()
        }
        P.rrect(c, r, P.dp(20f), null, SettingsInk.a(P.gold, 110), P.dp(1f))
        val glassA = (255 * env.bubblePct / 100f).roundToInt().coerceIn(0, 255)
        fun bubble(t: String, right: Boolean, top: Float) {
            val w = P.width(t, P.T_VAL) + P.dp(28f)
            val b = if (right) RectF(X1 - P.dp(16f) - w, top, X1 - P.dp(16f), top + P.dp(36f)) else RectF(X0 + P.dp(16f), top, X0 + P.dp(16f) + w, top + P.dp(36f))
            P.rrect(c, b, P.dp(18f), Color.argb(glassA, 14, 12, 9))
            P.p.reset(); P.p.isAntiAlias = true; P.p.style = Paint.Style.STROKE; P.p.strokeWidth = 3f
            P.p.shader = LinearGradient(0f, b.top, 0f, b.bottom, SettingsInk.a(P.gold, 150), SettingsInk.a(P.gold, (150 * .35f).toInt()), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(b.left + 1.5f, b.top + 1.5f, b.right - 1.5f, b.bottom - 1.5f), P.dp(18f), P.dp(18f), P.p); P.p.shader = null
            P.text(c, t, b.right - P.dp(14f), b.centerY(), P.T_VAL, false, SettingsInk.CREAM)
        }
        bubble("فردا ساعت ۷ بیدارم کن", false, y + P.dp(18f))
        bubble("باشه، آلارم ساعت ۷ صبح تنظیم شد.", true, y + P.dp(64f))
        hit(r, "پیش‌نمایش ظاهر گفتگو؛ باز کردن شخصی‌سازی") { actions.item("look.bg") }
        return h
    }

    private fun infoBrand(c: Canvas, y: Float): Float {
        val P = painter; val e = P.emblem() ?: return P.dp(64f)
        val ew = P.dp(76f); val eh = ew * e.height / e.width
        P.haloCircle(c, W / 2, y + eh / 2, ew * .6f, 40, 30f)
        P.drawBitmap(c, e, RectF(W / 2 - ew / 2, y, W / 2 + ew / 2, y + eh))
        P.text(c, "ولورا", W / 2, y + eh + P.dp(20f), P.T_HERO, true, VeloraLook.color(accent, Color.rgb(243, 202, 93)), SettingsPainter.A.C)
        P.text(c, "دستیار صوتی فارسی، نسخه‌ی ${FaDigits.toFa(env.versionName)}", W / 2, y + eh + P.dp(46f), P.T_DESC, false, SettingsInk.SUB, SettingsPainter.A.C)
        return eh + P.dp(64f)
    }
}

/** صفحه‌ی اصلی تنظیمات: کارت وضعیت، جستجو، ۸ بخش در ۳ گروه. با متن جستجو، نتیجه‌ها جای گروه‌ها می‌آیند. */
class SettingsHomeView(ctx: Context, var env: SettingsEnv, val actions: SettingsActions, var footerText: String = "") : SettingsCanvasView(ctx) {
    var query: String = ""; set(v) { field = v; invalidate() }
    /** مستطیل کادر جستجو (EditText واقعی روی آن قرار می‌گیرد) */
    val searchRect = RectF()
    var onSearchRect: ((RectF) -> Unit)? = null
    var searchHint = true

    override fun paint(c: Canvas) {
        val P = painter
        background(c)
        var y = appBar(c, "تنظیمات") { actions.back() } + P.dp(8f)
        y += summary(c, y) + P.dp(16f)
        y += search(c, y) + P.dp(8f)
        if (query.isNotBlank()) { footer(c, footerText, results(c, y)); return }
        val rh = P.dp(60f)
        for ((gi, g) in SettingsCatalog.HOME_GROUPS.withIndex()) {
            if (gi > 0) y += P.dp(8f)
            y = caption(c, g.first, y)
            P.card(c, RectF(X0, y, X1, y + rh * g.second.size))
            for ((j, sid) in g.second.withIndex()) {
                val s = SettingsCatalog.section(sid); val cy = y + rh / 2
                if (j > 0) P.hairline(c, X0, CX1 - P.dp(48f), y)
                P.iconTile(c, s.icon, CX1 - P.dp(16f), cy, P.dp(32f))
                val xr = CX1 - P.dp(48f)
                val cw = P.chevron(c, CX0 + P.dp(2f), cy)
                var lim = CX0 + P.dp(2f) + cw + P.dp(12f)
                val n = SettingsState.needCount(sid, env)
                if (n > 0) { P.countBadge(c, n, lim + P.dp(24f), cy); lim += P.dp(24f) + P.dp(12f) }
                P.text(c, s.title, xr, cy - P.dp(11f), P.T_ROW, false, SettingsInk.CREAM, minX = lim)
                P.text(c, s.desc, xr, cy + P.dp(12f), P.T_DESC, false, SettingsInk.SUB, minX = lim)
                hit(RectF(X0, y, X1, y + rh), s.title + if (n > 0) "، ${FaDigits.toFa(n)} مورد نیاز به دسترسی" else "") { actions.openSection(sid) }
                y += rh
            }
        }
        overflowPx = max(0f, y - limitY)
        contentHeight = if (overflowPx > 0) y + insetBottom + P.dp(36f) else 0f
        footer(c, footerText, y)
    }

    private fun summary(c: Canvas, y: Float): Float {
        val P = painter; val h = P.dp(104f); val r = RectF(X0, y, X1, y + h)
        P.vgrad(c, r, P.dp(24f), VeloraLook.color(accent, Color.rgb(40, 31, 16)), Color.rgb(18, 15, 11))
        // لبه‌ی طلایی با نور نرم (روشن بالا)
        P.p.reset(); P.p.isAntiAlias = true; P.p.style = Paint.Style.STROKE; P.p.strokeWidth = 2f
        P.p.shader = LinearGradient(0f, r.top, 0f, r.bottom, SettingsInk.a(P.gold, 200), SettingsInk.a(P.gold, 60), Shader.TileMode.CLAMP)
        P.p.maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.NORMAL)
        val rr = RectF(r.left + 1, r.top + 1, r.right - 1, r.bottom - 1)
        c.drawRoundRect(rr, P.dp(24f), P.dp(24f), P.p); P.p.maskFilter = null; c.drawRoundRect(rr, P.dp(24f), P.dp(24f), P.p); P.p.shader = null
        val ecx = CX1 - P.dp(30f); val ecy = y + P.dp(42f)
        P.haloCircle(c, ecx, ecy, P.dp(36f), 60, 22f)
        P.emblem()?.let { e -> val ew = P.dp(60f); val eh = ew * e.height / e.width; P.drawBitmap(c, e, RectF(ecx - ew / 2, ecy - eh / 2, ecx + ew / 2, ecy + eh / 2)) }
        val need = SettingsState.needTotal(env); val total = SettingsCatalog.TOTAL
        val tr = CX1 - P.dp(76f)
        val bw = if (need > 0) P.pill(c, "بررسی", CX0, y + P.dp(34f), filled = true, h = P.dp(36f), size = P.sp(13.5f)).also { hit(it, "بررسی موارد نیازمند دسترسی") { actions.review() } }.width() else 0f
        P.text(c, if (need > 0) "ولورا تقریباً آماده است" else "ولورا آماده است", tr, y + P.dp(25f), P.T_HERO, true, SettingsInk.CREAM, minX = CX0 + bw + P.dp(12f))
        P.text(c, if (need > 0) "${FaDigits.toFa(need)} مورد نیاز به دسترسی دارد" else "همه‌ی دسترسی‌ها داده شده", tr, y + P.dp(50f), P.T_VAL, false,
            if (need > 0) SettingsInk.AMBER else SettingsInk.SUB, minX = CX0 + bw + P.dp(12f))
        val py = y + P.dp(80f)
        val lb = P.text(c, "${FaDigits.toFa(total - need)} از ${FaDigits.toFa(total)} آماده", CX0, py, P.T_SMALL, false, SettingsInk.SUB, SettingsPainter.A.L)
        val bx0 = lb.right + P.dp(12f); val bx1 = tr; val th = P.dp(5f)
        P.rrect(c, RectF(bx0, py - th / 2, bx1, py + th / 2), th / 2, VeloraLook.color(accent, Color.rgb(64, 54, 38)))
        val fx = bx1 - (bx1 - bx0) * (total - need) / total
        P.p.reset(); P.p.isAntiAlias = true; P.p.shader = LinearGradient(0f, py - th / 2, 0f, py + th / 2, P.goldL, P.gold, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(fx, py - th / 2, bx1, py + th / 2), th / 2, th / 2, P.p); P.p.shader = null
        return h
    }

    private fun search(c: Canvas, y: Float): Float {
        val P = painter; val h = P.dp(44f); val r = RectF(X0, y, X1, y + h)
        P.rrect(c, r, h / 2, Color.rgb(22, 20, 17), Color.argb(30, 255, 232, 190), P.dp(.8f))
        val cy = y + h / 2
        P.icon(c, "search", CX1 - P.dp(2f) - P.dp(9f), cy, P.dp(19f), Color.rgb(170, 160, 140))
        if (searchHint && query.isEmpty()) P.text(c, "جستجو در ${FaDigits.toFa(SettingsCatalog.TOTAL)} تنظیم", CX1 - P.dp(32f), cy, P.T_VAL, false, Color.rgb(150, 142, 128), minX = CX0)
        val nr = RectF(X0 + P.dp(12f), y, CX1 - P.dp(28f), y + h)
        if (nr != searchRect) { searchRect.set(nr); onSearchRect?.invoke(RectF(nr)) }
        return h
    }

    /** نتیجه‌های جستجو: همان ردیف‌های دوخطی (عنوان + «بخش › توضیح»)، تا جایی که جا شود */
    /** @return پایین محتوای نتیجه‌ها (برای پانویس، §97) */
    private fun results(c: Canvas, y0: Float): Float {
        val P = painter; var y = y0
        val hits0 = SettingsSearch.filter(query)
        y = caption(c, if (hits0.isEmpty()) "چیزی پیدا نشد" else "${FaDigits.toFa(hits0.size)} نتیجه", y)
        if (hits0.isEmpty()) return y
        val rh = P.dp(60f)
        // ۲.۳۲.۱۷ §97: جای خط «و N مورد دیگر» کنار گذاشته می‌شود (قبلاً تا ۱۲dp مانده به ته صفحه، روی پانویس نسخه)
        var fit = ((limitY - y) / rh).toInt().coerceAtLeast(1)
        if (hits0.size > fit) fit = ((limitY - y - P.dp(28f)) / rh).toInt().coerceAtLeast(1)
        val shown = hits0.take(fit)
        P.card(c, RectF(X0, y, X1, y + rh * shown.size))
        for ((j, h) in shown.withIndex()) {
            val cy = y + rh / 2
            if (j > 0) P.hairline(c, X0, CX1 - P.dp(48f), y)
            P.iconTile(c, h.section.icon, CX1 - P.dp(16f), cy, P.dp(32f))
            val cw = P.chevron(c, CX0 + P.dp(2f), cy); val lim = CX0 + P.dp(2f) + cw + P.dp(12f)
            val xr = CX1 - P.dp(48f)
            P.text(c, h.item.title, xr, cy - P.dp(11f), P.T_ROW, false, SettingsInk.CREAM, minX = lim)
            P.text(c, "${h.section.title} ‹ ${h.item.desc}", xr, cy + P.dp(12f), P.T_DESC, false, SettingsInk.SUB, minX = lim)
            hit(RectF(X0, y, X1, y + rh), "${h.item.title}، در ${h.section.title}") { actions.openSection(h.section.id + "#" + h.item.id) }
            y += rh
        }
        if (hits0.size > shown.size) { P.text(c, "و ${FaDigits.toFa(hits0.size - shown.size)} مورد دیگر؛ دقیق‌تر بنویسید", CX1, y + P.dp(16f), P.T_SMALL, false, SettingsInk.SUB, minX = X0); y += P.dp(26f) }
        return y
    }
}

/** منوی ≡ گفت‌وگو: پنل ۳۳۶dp از چپ روی گفت‌وگوی محو */
class VeloraDrawerView(ctx: Context, var needTotal: Int, var versionName: String, val cb: Callbacks) : SettingsCanvasView(ctx) {
    interface Callbacks { fun newChat(); fun home(); fun personalize(); fun memory(); fun scheduled(); fun actionLog(); fun settings(); fun about(); fun close()
        /** ۲.۳۲.۱۶ §85: «گفت‌وگوهای قبلی» (تاریخچه و جست‌وجو) */
        fun history() {} }
    /** عکس محو صفحه‌ی گفت‌وگو (پشت پنل) */
    var backdrop: Bitmap? = null
    /** ۰..۱ باز شدن (پنل از چپ می‌لغزد) */
    var open = 1f; set(v) { field = v.coerceIn(0f, 1f); invalidate() }

    override fun paint(c: Canvas) {
        val P = painter
        // ۲.۳۲.۱۷ §97: منو وقتی ردیف‌ها از صفحه بلندترند اسکرول می‌شود؛ پس‌زمینه، پرده، بدنه‌ی پنل و لبه‌ی طلایی به صفحه می‌چسبند (نه به محتوا)
        val sy = scrollYf
        c.save(); c.translate(0f, sy)
        backdrop?.let { c.drawBitmap(it, null, RectF(0f, 0f, W, H), Paint(Paint.FILTER_BITMAP_FLAG)) } ?: c.drawColor(Color.rgb(8, 7, 6))
        c.drawColor(Color.argb((150 * open).toInt(), 0, 0, 0))
        c.restore()
        val PW = P.dp(336f).coerceAtMost(W - P.dp(48f))
        hit(RectF(PW, sy, W, sy + H), "بستن منو") { cb.close() }
        c.save(); c.translate(-(1 - open) * (PW + P.dp(24f)), 0f)
        c.save(); c.translate(0f, sy)
        P.p.reset(); P.p.color = Color.argb(200, 0, 0, 0); P.p.maskFilter = BlurMaskFilter(24f, BlurMaskFilter.Blur.NORMAL); c.drawRect(0f, 0f, PW + 10, H, P.p); P.p.maskFilter = null
        P.p.reset(); P.p.isAntiAlias = true; P.p.color = Color.rgb(10, 9, 7); c.drawRoundRect(RectF(-100f, -100f, PW, H + 100), P.dp(28f), P.dp(28f), P.p)
        c.restore()
        P.headerArt(PW.toInt(), .45f, 1.3f)?.let { c.save(); c.clipRect(0f, 0f, PW, H); c.drawBitmap(it, 0f, insetTop - P.dp(20f), null); c.restore() }
        c.save(); c.translate(0f, sy)
        P.p.reset(); P.p.shader = LinearGradient(0f, 0f, 0f, H, SettingsInk.a(P.gold, 110), SettingsInk.a(P.gold, (110 * .25f).toInt()), Shader.TileMode.CLAMP)
        c.drawRect(PW - 2, 0f, PW, H, P.p); P.p.shader = null
        c.restore()
        val gx0 = P.dp(16f); val gx1 = PW - P.dp(16f); val cx0 = gx0 + P.dp(16f); val cx1 = gx1 - P.dp(16f)
        var y = insetTop + P.dp(20f)
        val ecx = cx1 - P.dp(30f); val ecy = y + P.dp(30f)
        P.haloCircle(c, ecx, ecy, P.dp(34f), 55, 20f)
        P.emblem()?.let { e -> val ew = P.dp(60f); val eh = ew * e.height / e.width; P.drawBitmap(c, e, RectF(ecx - ew / 2, ecy - eh / 2, ecx + ew / 2, ecy + eh / 2)) }
        val tr = cx1 - P.dp(76f)
        P.text(c, "ولورا", tr, ecy - P.dp(11f), P.sp(20f), true, VeloraLook.color(accent, Color.rgb(243, 202, 93)), minX = cx0)
        val st = if (needTotal > 0) "${FaDigits.toFa(needTotal)} مورد نیاز به دسترسی" else "همه‌چیز آماده است"
        val dx = tr - P.dp(4f)
        if (needTotal > 0) P.rrect(c, RectF(dx - P.dp(4f), ecy + P.dp(10f), dx + P.dp(4f), ecy + P.dp(18f)), P.dp(4f), Color.rgb(10, 9, 7), SettingsInk.AMBER, P.dp(1.3f))
        P.text(c, st, if (needTotal > 0) dx - P.dp(12f) else tr, ecy + P.dp(14f), P.T_SMALL, false, if (needTotal > 0) Color.rgb(255, 206, 140) else SettingsInk.SUB, minX = cx0)
        y += P.dp(76f)
        val bh = P.dp(48f); val half = (gx1 - gx0 - P.dp(10f)) / 2
        val b1 = RectF(gx1 - half, y, gx1, y + bh); val b2 = RectF(gx0, y, gx0 + half, y + bh)
        P.glow(c, b1, P.dp(16f), P.gold, 60, 12f); P.vgrad(c, b1, P.dp(16f), P.goldL, P.goldD)
        P.icon(c, "plus", b1.right - P.dp(24f), y + bh / 2, P.dp(18f), Color.rgb(34, 22, 6))
        P.text(c, "گفت‌وگوی جدید", b1.right - P.dp(40f), y + bh / 2, P.sp(13.5f), true, Color.rgb(30, 20, 6), minX = b1.left + P.dp(8f))
        hit(b1, "گفت‌وگوی جدید") { cb.newChat() }
        P.rrect(c, b2, P.dp(16f), Color.rgb(26, 23, 18), SettingsInk.a(P.gold, 140), P.dp(1f))
        P.icon(c, "home", b2.right - P.dp(24f), y + bh / 2, P.dp(18f), P.goldL)
        P.text(c, "صفحه‌ی اصلی", b2.right - P.dp(40f), y + bh / 2, P.sp(13.5f), true, SettingsInk.CREAM, minX = b2.left + P.dp(8f))
        hit(b2, "صفحه‌ی اصلی") { cb.home() }
        y += bh + P.dp(12f)
        val rh = P.dp(64f)
        val groups = listOf(
            "ولورا" to listOf(Link("search", "گفت‌وگوهای قبلی", "دیدن، ادامه دادن و جست‌وجو", 0) { cb.history() },
                Link("look", "شخصی‌سازی گفتگو", "پس‌زمینه، رنگ اصلی و حباب‌ها", 0) { cb.personalize() },
                Link("memory", "حافظه ولورا", "دیدن، افزودن یا فراموش کردن", 0) { cb.memory() },
                Link("clock", "کارهای زمان‌بندی‌شده", "تماس، پیام و یادآوری سر وقت", 0) { cb.scheduled() },
                Link("log", "گزارش اقدام‌ها", "آنچه ولورا انجام داد، بی‌محتوا", 0) { cb.actionLog() }),
            "" to listOf(Link("gear", "تنظیمات", "همه‌ی تنظیمات در هشت بخش", needTotal) { cb.settings() },
                Link("info", "درباره‌ی ولورا", "نسخه و عیب‌یابی صدا", 0) { cb.about() }))
        for ((cap, rows) in groups) {
            if (cap.isNotEmpty()) { P.text(c, cap, cx1, y + P.dp(14f), P.sp(12f), true, P.cap, maxX = PW); y += P.dp(28f) } else y += P.dp(12f)
            P.card(c, RectF(gx0, y, gx1, y + rh * rows.size))
            for ((j, l) in rows.withIndex()) {
                val cy = y + rh / 2
                if (j > 0) P.hairline(c, gx0, cx1 - P.dp(46f), y)
                P.iconTile(c, l.icon, cx1 - P.dp(15f), cy, P.dp(30f))
                val cw = P.chevron(c, cx0 + P.dp(2f), cy); var lim = cx0 + P.dp(2f) + cw + P.dp(12f)
                if (l.n > 0) { P.countBadge(c, l.n, lim + P.dp(24f), cy); lim += P.dp(24f) + P.dp(12f) }
                val xr = cx1 - P.dp(44f)
                P.text(c, l.title, xr, cy - P.dp(11f), P.T_ROW, false, SettingsInk.CREAM, minX = lim)
                P.text(c, l.desc, xr, cy + P.dp(12f), P.T_DESC, false, SettingsInk.SUB, minX = lim)
                hit(RectF(gx0, y, gx1, y + rh), l.title + if (l.n > 0) "، ${FaDigits.toFa(l.n)} مورد نیاز به دسترسی" else "", action = l.go)
                y += rh
            }
        }
        // ۲.۳۲.۱۷ §97 (FooterPlace): خط نسخه جای ثابتش را دارد مگر ردیف‌ها به آن برسند (۲.۳۲.۱۶ ردیف «گفت‌وگوهای قبلی» اضافه شد)؛ آن‌وقت
        // بعد از آخرین کارت و منو اسکرول می‌شود — هرگز روی «درباره‌ی ولورا»
        val vyFixed = H - insetBottom - P.dp(28f)
        val vy = FooterPlace.y(vyFixed, y + P.dp(22f), P.dp(30f))
        overflowPx = max(0f, y - (vyFixed - P.dp(30f)))
        contentHeight = FooterPlace.contentHeight(vy, vyFixed, insetBottom + P.dp(28f))
        contentBottomPx = y
        P.hairline(c, gx0, gx1, vy - P.dp(22f))
        footerLabel = "ولورا ${FaDigits.toFa(versionName)}، نسخه‌ی شخصی"
        footerRect.set(P.text(c, footerLabel, PW / 2, vy, P.T_SMALL, false, Color.rgb(150, 142, 126), SettingsPainter.A.C, minX = gx0, maxX = gx1))
        c.restore()
    }

    private class Link(val icon: String, val title: String, val desc: String, val n: Int, val go: () -> Unit)
}
