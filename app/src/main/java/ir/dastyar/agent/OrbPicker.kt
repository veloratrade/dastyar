package ir.dastyar.agent

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * ۲.۳۲.۱۵ §75 — صفحه‌ی «گوی ولورا» (طراحی تازه، تأیید صاحب پروژه ۱۲:۴۰–۱۲:۴۵؛ عکس: docs/specs/evidence/orb-picker-2.32.14.jpg).
 * همه‌ی اندازه‌ها از [OrbPickerSpec] و اندازه‌ی دایره‌ی دیده‌شده‌ی گوی از [OrbArt.CIRCLE_FRAC] (همان عددی که ابزار norm.py می‌خواند).
 *  - برگه‌ی تمام‌قد، سربرگ خودش (بی سربرگ AlertDialog که پیش‌نمایش را می‌برید)، پیش‌نمایش بزرگ با هاله‌ی نرم و جای کافی؛
 *  - شبکه‌ی ۴ ستونه با پهنای برابر (بی ردیف افقی و بی بریدگی لبه)، برچسب وسطِ زیر هر گوی؛
 *  - حلقه‌ی انتخاب دایره‌ی واقعی هم‌مرکز (drawCircle روی همان مرکز)، با هاله‌ی طلایی، نشان تیک و بزرگ‌شدن نرم؛
 *  - رنگ‌ها دایره‌ی کامل با همان حلقه و تیک.
 * منطق انتخاب (OrbArt.select/setTint) پیش فراخواننده است؛ این‌جا فقط نما و رویدادها.
 */
object OrbPicker {
    interface Callbacks {
        fun pickOrb(id: String)
        fun pickTint(id: String)
        fun close()
    }

    class Handle(val root: View, val repaint: (orbId: String, tintId: String) -> Unit)

    private const val COLS = 4
    private val GOLD = Color.rgb(0xF5, 0xD2, 0x7A)
    private val GOLD_DEEP = Color.rgb(0xD4, 0xAF, 0x37)
    private val CREAM = Color.rgb(0xF3, 0xEE, 0xE2)
    private val MUTED = Color.rgb(0xA9, 0x9F, 0x8B)
    private val SHEET = Color.rgb(0x0C, 0x0B, 0x09)

    fun build(ctx: Context, selected: String, tint: String, cb: Callbacks, bitmapOf: (String, Int) -> Bitmap? = { id, px -> OrbArt.bitmap(ctx, id, px, OrbTint.ORIGINAL) }): Handle {
        fun dp(v: Number) = v.toFloat() * ctx.resources.displayMetrics.density
        fun dpi(v: Number) = dp(v).toInt()
        val tiles = ArrayList<Pair<String, CircleTile>>()
        val swatches = ArrayList<Pair<String, CircleTile>>()

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(SHEET)
        }
        // ───── سربرگ: عنوان راست، «بستن» چپ (بی سربرگ دیالوگ)
        val bar = FrameLayout(ctx).apply { setPadding(dpi(20), dpi(14), dpi(20), dpi(10)) }
        bar.addView(text(ctx, "گوی ولورا", 20f, CREAM, true), FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.RIGHT))
        bar.addView(text(ctx, "بستن", 15f, GOLD, true).apply {
            setPadding(dpi(14), dpi(8), dpi(14), dpi(8)); isClickable = true; isFocusable = true
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(18); setStroke(dpi(1), Color.argb(110, 0xF5, 0xD2, 0x7A)) }
            setOnClickListener { cb.close() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.LEFT))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        root.addView(View(ctx).apply { setBackgroundColor(Color.argb(60, 0xF5, 0xD2, 0x7A)) }, LinearLayout.LayoutParams(-1, dpi(1)))

        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setPadding(dpi(20), 0, dpi(20), dpi(28)) }

        // ───── پیش‌نمایش: گوی بزرگ با هاله، جای کافی بالا و پایین (عکس صاحب پروژه: بالای گوی بریده می‌شد)
        val preview = VeloraOrb(ctx).apply { orbId = selected; bars = false; mode = OrbView.Mode.IDLE; contentDescription = "پیش‌نمایش گوی" }
        val hero = FrameLayout(ctx).apply { background = HaloDrawable(dp(OrbPickerSpec.PREVIEW_DP) * 0.62f) }
        hero.addView(preview, FrameLayout.LayoutParams(dpi(OrbPickerSpec.PREVIEW_DP), dpi(OrbPickerSpec.PREVIEW_DP), Gravity.CENTER))
        body.addView(hero, LinearLayout.LayoutParams(-1, dpi(OrbPickerSpec.PREVIEW_BOX_DP + 24)).apply { topMargin = dpi(OrbPickerSpec.PREVIEW_TOP_DP) })
        val name = text(ctx, OrbCatalog.byId(selected).fa, 18f, GOLD, true).apply { gravity = Gravity.CENTER }
        body.addView(name, LinearLayout.LayoutParams(-1, -2))
        val group = text(ctx, OrbCatalog.byId(selected).group.fa, 12f, MUTED, false).apply { gravity = Gravity.CENTER; setPadding(0, dpi(2), 0, dpi(6)) }
        body.addView(group, LinearLayout.LayoutParams(-1, -2))

        fun section(title: String) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dpi(22), 0, dpi(10)) }
            row.addView(text(ctx, title, 14f, CREAM, true))
            row.addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT,
                intArrayOf(Color.argb(120, 0xF5, 0xD2, 0x7A), Color.argb(0, 0xF5, 0xD2, 0x7A))) }, LinearLayout.LayoutParams(0, dpi(1), 1f).apply { marginStart = dpi(12) })
            body.addView(row, LinearLayout.LayoutParams(-1, -2))
        }

        fun grid(items: List<Triple<String, String, CircleTile>>, onTap: (String) -> Unit) {
            var row: LinearLayout? = null
            items.forEachIndexed { i, (id, label, tile) ->
                if (i % COLS == 0) { row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }; body.addView(row, LinearLayout.LayoutParams(-1, -2)) }
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dpi(6), 0, dpi(8))
                    isClickable = true; isFocusable = true; contentDescription = label
                    addView(tile, LinearLayout.LayoutParams(tile.viewPx, tile.viewPx))
                    addView(text(ctx, label, 11.5f, MUTED, false).apply {
                        gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(dpi(2), dpi(6), dpi(2), 0); tag = "label"
                    }, LinearLayout.LayoutParams(-1, -2))
                    setOnClickListener { onTap(id) }
                }
                row!!.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            // ردیف آخر ناقص: خانه‌های خالی هم‌وزن تا ستون‌ها هم‌تراز بمانند
            val rest = (COLS - items.size % COLS) % COLS
            repeat(rest) { row?.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f)) }
        }

        for (g in OrbCatalog.Group.values()) {
            section(g.fa)
            grid(OrbCatalog.inGroup(g).map { o ->
                val frac = if (o.followsAccent) OrbArt.EMBLEM_CIRCLE_FRAC else OrbArt.CIRCLE_FRAC
                val artPx = OrbPickerSpec.artSize(OrbPickerSpec.THUMB_DP, frac)
                val t = CircleTile(ctx, OrbPickerSpec.THUMB_DP).apply { art = bitmapOf(o.id, dpi(artPx) + 8); artDp = artPx }
                tiles.add(o.id to t)
                Triple(o.id, o.fa, t)
            }) { cb.pickOrb(it) }
        }
        section("رنگ گوی")
        val tintNote = text(ctx, "رنگ نشان ولورا همان «رنگ اصلی» در شخصی‌سازی است.", 12f, MUTED, false).apply { gravity = Gravity.CENTER; setPadding(0, dpi(4), 0, dpi(4)) }
        body.addView(tintNote, LinearLayout.LayoutParams(-1, -2))
        val tintStart = body.childCount
        grid(OrbTint.ALL.map { t ->
            val c = CircleTile(ctx, OrbPickerSpec.SWATCH_DP + 8).apply {
                fill = t.rgb?.let { 0xFF000000.toInt() or it }
                sweep = t.rgb == null
            }
            swatches.add(t.id to c)
            Triple(t.id, t.fa, c)
        }) { cb.pickTint(it) }
        val tintRows = (tintStart until body.childCount).map { body.getChildAt(it) }

        root.addView(ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val repaint: (String, String) -> Unit = { orbId, tintId ->
            preview.orbId = orbId
            name.text = OrbCatalog.byId(orbId).fa
            group.text = OrbCatalog.byId(orbId).group.fa
            tiles.forEach { (id, t) -> t.setSelectedAnimated(id == orbId); (t.parent as? View)?.let { cell -> cell.isSelected = id == orbId; (cell.findViewWithTag<TextView>("label"))?.setTextColor(if (id == orbId) GOLD else MUTED) } }
            val emblem = OrbCatalog.byId(orbId).followsAccent
            tintRows.forEach { it.visibility = if (emblem) View.GONE else View.VISIBLE }
            tintNote.visibility = if (emblem) View.VISIBLE else View.GONE
            swatches.forEach { (id, t) -> t.setSelectedAnimated(id == tintId); (t.parent as? View)?.let { cell -> cell.isSelected = id == tintId; (cell.findViewWithTag<TextView>("label"))?.setTextColor(if (id == tintId) GOLD else MUTED) } }
        }
        repaint(selected, tint)
        return Handle(root, repaint)
    }

    private fun text(ctx: Context, t: String, sp: Float, color: Int, bold: Boolean) = TextView(ctx).apply {
        text = t; textSize = sp; setTextColor(color); typeface = VeloraType.of(ctx, bold); includeFontPadding = false
    }

    /** هاله‌ی نرم طلایی پشت پیش‌نمایش */
    private class HaloDrawable(private val r: Float) : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val b = bounds; val cx = b.exactCenterX(); val cy = b.exactCenterY()
            p.shader = RadialGradient(cx, cy, r * 1.6f, intArrayOf(Color.argb(70, 0xF5, 0xD2, 0x7A), Color.argb(18, 0xD4, 0xAF, 0x37), Color.argb(0, 0, 0, 0)), floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r * 1.6f, p)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * یک خانه‌ی دایره‌ای: قاب مربع [boxPx] = داخل + ۲×(فاصله + خط) ⇒ حلقه همیشه دایره‌ی واقعی هم‌مرکز با گوی/رنگ است.
     */
    class CircleTile(ctx: Context, innerDp: Int) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        val innerPx = (innerDp * d)
        val boxPx = (OrbPickerSpec.ringBox(innerDp) * d).toInt()
        /** قاب نما: حلقه + جای هاله (هاله بریده نمی‌شود) */
        val viewPx = boxPx + (6 * d).toInt()
        var art: Bitmap? = null
        var artDp = innerDp.toFloat()
        var fill: Int? = null
        var sweep = false
        private var sel = false
        private var k = 0f
        private var anim: ValueAnimator? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val clip = Path()

        fun setSelectedAnimated(s: Boolean) {
            if (s == sel && anim == null) { k = if (s) 1f else 0f; invalidate(); return }
            sel = s
            anim?.cancel()
            anim = ValueAnimator.ofFloat(k, if (s) 1f else 0f).apply {
                duration = 220; addUpdateListener { k = it.animatedValue as Float; invalidate() }
                addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { anim = null } })
                start()
            }
        }
        /** برای تست/نمای ثابت: بی پویانمایی */
        fun setSelectedNow(s: Boolean) { anim?.cancel(); anim = null; sel = s; k = if (s) 1f else 0f; invalidate() }

        /** مرکز و شعاع حلقه (برای تست هم‌مرکزی) */
        fun ringGeometry(): Triple<Float, Float, Float> {
            val cx = width / 2f; val cy = height / 2f
            return Triple(cx, cy, innerPx / 2f + OrbPickerSpec.RING_GAP_DP * d + OrbPickerSpec.RING_STROKE_DP * d / 2f)
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val r = innerPx / 2f
            val s = 1f + 0.06f * k
            c.save(); c.scale(s, s, cx, cy)
            // بستر تیره‌ی دایره (همه‌ی گوی‌ها یک اندازه)
            p.shader = null; p.style = Paint.Style.FILL
            if (fill == null && !sweep) {
                p.color = Color.rgb(16, 14, 11); c.drawCircle(cx, cy, r, p)
                art?.let { bm ->
                    val a = artDp * d
                    clip.reset(); clip.addCircle(cx, cy, r, Path.Direction.CW)
                    c.save(); c.clipPath(clip)
                    c.drawBitmap(bm, null, RectF(cx - a / 2, cy - a / 2, cx + a / 2, cy + a / 2), p)
                    c.restore()
                }
                p.style = Paint.Style.STROKE; p.strokeWidth = d * .8f; p.color = Color.argb(90, 0xA9, 0x9F, 0x8B); c.drawCircle(cx, cy, r, p)
            } else {
                if (sweep) p.shader = android.graphics.SweepGradient(cx, cy, intArrayOf(Color.rgb(0xF5, 0xD2, 0x7A), Color.rgb(0xA7, 0x8B, 0xFA), Color.rgb(0x3F, 0xD8, 0xC8), Color.rgb(0xF5, 0xD2, 0x7A)), null)
                else p.color = fill!!
                c.drawCircle(cx, cy, r, p); p.shader = null
                p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = Color.argb(60, 255, 255, 255); c.drawCircle(cx, cy, r, p)
            }
            c.restore()
            if (k > 0f) {
                val ringR = ringGeometry().third
                // هاله‌ی نرم
                p.style = Paint.Style.STROKE; p.shader = null
                p.strokeWidth = OrbPickerSpec.RING_STROKE_DP * d * 2f; p.color = Color.argb((50 * k).toInt(), 0xF5, 0xD2, 0x7A)
                c.drawCircle(cx, cy, ringR, p)
                // حلقه‌ی دقیق
                p.strokeWidth = OrbPickerSpec.RING_STROKE_DP * d
                p.shader = LinearGradient(cx - ringR, cy - ringR, cx + ringR, cy + ringR, GOLD, GOLD_DEEP, Shader.TileMode.CLAMP)
                p.alpha = (255 * k).toInt(); c.drawCircle(cx, cy, ringR, p); p.shader = null; p.alpha = 255
                // نشان تیک (پایین چپ، روی حلقه)
                val br = maxOf(7f * d, r * .26f)
                val bx = cx - ringR * .707f; val by = cy + ringR * .707f
                p.style = Paint.Style.FILL; p.color = GOLD; p.alpha = (255 * k).toInt(); c.drawCircle(bx, by, br, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1.6f * d, br * .26f); p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = Color.rgb(26, 20, 5); p.alpha = (255 * k).toInt()
                c.drawPath(Path().apply { moveTo(bx - br * .45f, by + br * .02f); lineTo(bx - br * .1f, by + br * .36f); lineTo(bx + br * .48f, by - br * .34f) }, p)
                p.alpha = 255
            }
        }
    }
}
