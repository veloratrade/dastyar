package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ۲.۲۹.۲: «شخصی‌سازی» (تنظیمات ← شخصی‌سازی؛ و از چرخ‌دنده‌ی گفت‌وگو). design/personalize/SPEC.md:
 * پیش‌نمایش زنده‌ی گفت‌وگو بالای صفحه، پس‌زمینه (پیش‌فرض / ۶ رنگ / عکس من با محو و تیرگی)، رنگ اصلی (۵ رنگ فلزی، روی هر دو صفحه)،
 * تیرگی شیشه‌ی حباب‌ها، بازگشت به پیش‌فرض (با «برگردان» ۴ ثانیه‌ای). هر تغییر فوراً ذخیره و در پیش‌نمایش دیده می‌شود.
 */
class PersonalizeActivity : AppCompatActivity() {
    private lateinit var page: PersonalizePage
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@registerForActivityResult
        Thread {
            val path = VeloraLook.importPhoto(this, uri)
            runOnUiThread {
                if (path == null) android.widget.Toast.makeText(this, "این عکس باز نشد", android.widget.Toast.LENGTH_SHORT).show()
                else page.update(page.look.copy(chatBg = "photo", photoPath = path))
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_Dastyar)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        page = PersonalizePage(this, VeloraLook.load(this), object : PersonalizePage.Host {
            override fun back() = finish()
            override fun pickPhoto() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            override fun saved(l: VeloraLook.Look) { VeloraLook.save(this@PersonalizeActivity, l) }
        })
        setContentView(page.root)
    }
}

/** خود صفحه (جدا از Activity تا ScreenRenderTest هم همین را بسازد). عددها از personalize.py، به پیکسل پهنای ۱۰۸۰ × k. */
class PersonalizePage(val ctx: Context, initial: VeloraLook.Look, val host: Host) {
    interface Host { fun back(); fun pickPhoto(); fun saved(l: VeloraLook.Look) }

    var look = initial; private set
    private val density = ctx.resources.displayMetrics.density
    private val cream = Color.rgb(244, 240, 232)
    private val sub = Color.rgb(170, 162, 146)
    private var acc = VeloraLook.color(look.accent)
    private var k = ctx.resources.displayMetrics.widthPixels / 1080f
    private fun px(v: Float) = (v * k)
    private fun pxi(v: Float) = (v * k).roundToInt()

    val root = object : FrameLayout(ctx) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG)
        init { setWillNotDraw(false); setBackgroundColor(Color.rgb(4, 4, 4)) }
        override fun onMeasure(w: Int, h: Int) { val nk = MeasureSpec.getSize(w) / 1080f; if (nk > 0 && nk != k) { k = nk; requestRebuild() }; super.onMeasure(w, h) }
        override fun onDraw(c: Canvas) {
            // نور سربرگ صفحه‌ی اصلی (ردیف‌های ۰–۲۹۲ از ۵۶۰)، کم‌رنگ (۵۵٪) و محو به پایین، ۱۲۰ پیکسل بالاتر از نوار وضعیت
            val b = VeloraLook.art(ctx, R.drawable.vl_bg_header, look.accent)
            val top = insetTop - px(120f); val h = width * b.height.toFloat() / b.width
            val sc = c.saveLayerAlpha(0f, top, width.toFloat(), top + h, 140)
            c.drawBitmap(b, null, RectF(0f, top, width.toFloat(), top + h), p)
            val fade = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN); shader = LinearGradient(0f, top, 0f, top + h, Color.BLACK, Color.argb((255 * (1 - 292f / 560f)).toInt(), 0, 0, 0), Shader.TileMode.CLAMP) }
            c.drawRect(0f, top, width.toFloat(), top + h, fade)
            c.restoreToCount(sc)
        }
    }
    private var insetTop = 0; private var insetBottom = 0
    private val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
    private val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    /** جای‌گذاری مطلق مثل personalize.py: x در پیکسل ۱۰۸۰، y در همان دستگاه با نوار وضعیت ۶۳ پیکسلی پیش‌نمایش */
    private val abs = FrameLayout(ctx).apply { clipChildren = false; clipToPadding = false }
    private var preview: FrameLayout? = null

    init {
        scroll.addView(col)
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setOnApplyWindowInsetsListener { _, ins ->
            val c = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(ins)
            val b = c.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            if (b.top != insetTop || b.bottom != insetBottom) { insetTop = b.top; insetBottom = b.bottom; requestRebuild() }
            ins
        }
        rebuild()
    }

    fun setInsetsForTest(top: Int, bottom: Int) { insetTop = top; insetBottom = bottom; rebuild() }

    /** ناحیه‌ی لمس دکمه‌ی بازگشت (برای تست) */
    var backHit: View? = null; private set

    companion object { const val BACK_MIN_DP = 48f }

    fun update(l: VeloraLook.Look) {
        val accentChanged = l.accent != look.accent
        look = l; host.saved(l)
        if (accentChanged && l.accent != VeloraLook.Accent.GOLD) {
            // رنگ‌آمیزی هنرها یک بار (پس‌زمینه) و بعد بازسازی
            Thread { VeloraLook.warm(ctx, l.accent); root.post { acc = VeloraLook.color(look.accent); requestRebuild() } }.start()
        } else { acc = VeloraLook.color(look.accent); requestRebuild() }
    }

    /**
     * ۲.۳۲.۱۸ §98 — تنها راه بازسازی صفحه بعد از ساخت: یک بار، در نوبت بعدی حلقه‌ی اصلی (چند درخواست = یک بازسازی).
     * علت: لغزنده onSet → update → rebuild را درون پخش لمس خودش صدا می‌زد؛ abs.removeAllViews() وسط dispatchTouchEvent همان والد
     * درخت را خراب می‌کرد و اندازه‌گیری بعدی با NullPointerException در FrameLayout.onMeasure کرش می‌کرد (شبیه‌ساز API 34، دو اجرا؛
     * PersonalizeRebuildTest). بیرون از لمس/اندازه‌گیری/چیدمان هیچ تفاوتی در ظاهر ندارد.
     */
    private var rebuildPending = false
    fun requestRebuild() {
        if (rebuildPending) return
        rebuildPending = true
        root.post { rebuildPending = false; rebuild() }
    }

    private fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = t; setTextColor(color); typeface = VeloraType.of(ctx, bold); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size)); includeFontPadding = false
    }

    /** شیشه‌ی تیره با لبه‌ی رنگ اصلی (روشن بالا، کم‌رنگ پایین) — personalize.glass */
    private fun glass(radius: Float, fill: Int = Color.argb(215, 14, 12, 9), rimAlpha: Int = 170, sheen: Boolean = true) = object : android.graphics.drawable.Drawable() {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val b = RectF(bounds); val r = px(radius)
            p.style = Paint.Style.FILL; p.shader = null; p.color = fill; c.drawRoundRect(b, r, r, p)
            if (sheen) { p.shader = LinearGradient(0f, b.top, 0f, b.top + b.height() * .42f, Color.argb(14, 255, 236, 190), Color.argb(4, 255, 236, 190), Shader.TileMode.CLAMP); c.drawRoundRect(RectF(b.left + 4, b.top + 4, b.right - 4, b.top + b.height() * .42f), r - 4, r - 4, p) }
            p.style = Paint.Style.STROKE
            val a0 = (acc and 0xFFFFFF) or (rimAlpha shl 24); val a1 = (acc and 0xFFFFFF) or ((rimAlpha * .35f).toInt() shl 24)
            p.shader = LinearGradient(0f, b.top, 0f, b.bottom, a0, a1, Shader.TileMode.CLAMP)
            p.strokeWidth = px(9f); p.alpha = 50; c.drawRoundRect(b, r, r, p)
            p.strokeWidth = px(3f); p.alpha = 255; c.drawRoundRect(RectF(b.left + 1, b.top + 1, b.right - 1, b.bottom - 1), r, r, p)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun fa(n: Int) = FaDigits.toFa(n.toString())

    private fun X(v: Float) = (v * k).roundToInt()
    private fun Y(v: Float) = insetTop + ((v - 63f) * k).roundToInt()
    private fun place(v: View, x0: Float, y0: Float, x1: Float, y1: Float): View {
        abs.addView(v, FrameLayout.LayoutParams(X(x1) - X(x0), Y(y1) - Y(y0), Gravity.LEFT or Gravity.TOP).apply { leftMargin = X(x0); topMargin = Y(y0) })
        return v
    }
    private fun label(t: String, x: Float, cy: Float, size: Float, color: Int, bold: Boolean, anchor: VeloraSpec.Anchor = VeloraSpec.Anchor.RIGHT): InkText {
        val v = InkText(ctx, VeloraSpec.T(bold, size, color, anchor, 0f, 0f), { px(size) }).apply { text = t }
        val w = 760f; val h = size * 2.6f
        val x0 = when (anchor) { VeloraSpec.Anchor.RIGHT -> x - w; VeloraSpec.Anchor.LEFT -> x; VeloraSpec.Anchor.CENTER -> x - w / 2 }
        place(v, x0, cy - h / 2, x0 + w, cy + h / 2)
        return v
    }

    fun rebuild() {
        val sy = scroll.scrollY
        if (abs.parent == null) col.addView(abs, LinearLayout.LayoutParams(-1, -2))
        abs.removeAllViews()
        val W = (root.width.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels)
        val H = (root.height.takeIf { it > 0 } ?: ctx.resources.displayMetrics.heightPixels)
        val x0 = 48f; val x1 = 1080f - 48f
        // سربرگ: ‹ بازگشت (راست) + عنوان و زیرعنوان
        var y = 63f + 28f
        val cy = y + 50
        // ۲.۲۹.۳: ناحیه‌ی لمس بازگشت ≥ ۴۸dp (قبلاً ۸۰×۱۰۰ واحد ≈ ۳۰×۳۸dp)؛ ظاهر ‹ همان است (فقط ناحیه‌ی لمس بزرگ‌تر، تا لبه‌ی صفحه)
        val need = BACK_MIN_DP * density / k + 4f
        val hw = max(1080f - (x1 - 80), need); val hh = max(100f, need)
        backHit = place(View(ctx).apply { contentDescription = "بازگشت"; isClickable = true; isFocusable = true; setOnClickListener { host.back() } },
            1080f - hw, cy - hh / 2, 1080f, cy + hh / 2)
        place(object : View(ctx) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
            override fun onDraw(c: Canvas) {
                p.color = acc; p.strokeWidth = px(7f)
                val r = width - px(4f); val m = height / 2f
                c.drawPath(android.graphics.Path().apply { moveTo(r - px(24f), m - px(24f)); lineTo(r, m); lineTo(r - px(24f), m + px(24f)) }, p)
            }
        }, x1 - 80, cy - 50, x1, cy + 50)
        label("شخصی‌سازی", x1 - 60, cy, 56f, cream, true)
        label("ظاهر گفتگو و رنگ اصلی ولورا", x1 - 60, cy + 62, 30f, sub, false)
        y += 176
        // پیش‌نمایش زنده
        val ph = 520f
        val pvW = X(x1) - X(x0)
        val cropH = (X(ph) * W.toFloat() / pvW).roundToInt()
        val phPx = Y(y + ph) - Y(y)
        val pv = object : FrameLayout(ctx) {
            override fun onMeasure(w: Int, h: Int) {
                setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
                getChildAt(0)?.measure(MeasureSpec.makeMeasureSpec(W, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cropH, MeasureSpec.EXACTLY))
            }
            override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { getChildAt(0)?.layout(0, 0, W, cropH) }
            override fun onInterceptTouchEvent(ev: MotionEvent) = true
            override fun onTouchEvent(ev: MotionEvent) = true
        }.apply {
            clipToOutline = true; clipChildren = true
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, px(40f)) } }
            foreground = glass(40f, Color.TRANSPARENT, sheen = false)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val chat = VeloraChatScreen(ctx, look, preview = true, previewFullH = H - insetBottom - X(10f))
        chat.setMessages(listOf(ChatMessage("user", "برام آهنگ بذار."), ChatMessage("bot", "آهنگ «Day Night» داره پخش می‌شه.")))
        chat.root.pivotX = 0f; chat.root.pivotY = 0f
        chat.root.scaleX = pvW.toFloat() / W; chat.root.scaleY = pvW.toFloat() / W
        pv.addView(chat.root)
        preview = pv
        place(pv, x0, y, x1, y + ph)
        chat.scroll.post { chat.scroll.scrollTo(0, chat.list.height) }
        // چیپ «پیش‌نمایش زنده» روی لبه‌ی بالا
        val cw = 270f; val chip = floatArrayOf(540f - cw / 2, y - 30, 540f + cw / 2, y + 30)
        place(View(ctx).apply { background = glass(30f, Color.argb(200, 10, 9, 7), 200) }, chip[0], chip[1], chip[2], chip[3])
        place(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.rgb(54, 207, 77)) } }, chip[2] - 40, chip[1] + 22, chip[2] - 24, chip[1] + 38)
        label("پیش‌نمایش زنده", chip[2] - 52, (chip[1] + chip[3]) / 2, 28f, cream, false)
        y += ph + 40
        // پس‌زمینه‌ی گفتگو: ۴×۲ کاشی
        label("پس‌زمینه گفتگو", x1, y + 20, 40f, acc, true)
        y += 62
        val gap = 22f; val tw = (x1 - x0 - 3 * gap) / 4; val th = 232f
        val twPx = X(tw); val thPx = X(th)
        val items = ArrayList<Triple<String, String, () -> Bitmap?>>()
        items.add(Triple("default", "پیش‌فرض") { coverArt(VeloraLook.art(ctx, R.drawable.vl_chat_art, look.accent), twPx, thPx, 540, 1200) })
        VeloraLook.PRESETS.forEach { p -> items.add(Triple(p.id, p.label) { VeloraLook.presetBitmap(p, twPx, thPx) }) }
        items.add(Triple("photo", if (look.chatBg == "photo") "عکس من · تغییر" else "عکس من") {
            look.photoPath?.takeIf { java.io.File(it).exists() }?.let { path ->
                VeloraLook.photoBitmap(path, 540, 1200, look.blurPct, 0, density * 540f / W)?.let { coverArt(it, twPx, thPx, 540, 1200, plain = true) }
            }
        })
        items.forEachIndexed { i, (id, lbl, thumb) ->
            val r = i / 4; val c = i % 4
            val bx1 = x1 - c * (tw + gap); val by0 = y + r * (th + gap)
            place(Tile(id, lbl, thumb(), look.chatBg == id, id == "photo" && look.chatBg != "photo"), bx1 - tw, by0, bx1, by0 + th)
        }
        y += 2 * th + gap + 34
        // محو و تیرگی عکس (فقط با «عکس من»)
        val photoOn = look.chatBg == "photo"
        place(View(ctx).apply { background = glass(34f) }, x0, y, x1, y + 250)
        place(Slider("محو کردن عکس", look.blurPct, 0, 100, photoOn) { update(look.copy(blurPct = it)) }, x0 + 40, y + 40 - 26, x1 - 40, y + 40 - 26 + 107)
        place(Slider("تیرگی", look.dimPct, 0, 85, photoOn) { update(look.copy(dimPct = it)) }, x0 + 40, y + 150 - 26, x1 - 40, y + 150 - 26 + 107)
        y += 250 + 40
        // رنگ اصلی
        label("رنگ اصلی", x1, y + 20, 40f, acc, true)
        y += 66
        val slot = (x1 - x0) / 5
        VeloraLook.Accent.values().forEachIndexed { i, a ->
            val cx = x1 - slot * (i + .5f); val cyy = y + 52 + 4
            place(Swatch(a), cx - slot / 2, cyy - 52 - 16, cx + slot / 2, cyy - 52 - 16 + 190)
        }
        y += 104 + 90
        // تیرگی شیشه‌ی حباب‌ها
        place(View(ctx).apply { background = glass(34f) }, x0, y, x1, y + 140)
        place(Slider("تیرگی شیشه‌ی حباب‌ها", look.bubblePct, 40, 100, true) { update(look.copy(bubblePct = it)) }, x0 + 40, y + 38 - 26, x1 - 40, y + 38 - 26 + 107)
        y += 140 + 34
        // بازگشت به پیش‌فرض (با «برگردان» ۴ ثانیه‌ای)
        place(text("بازگشت به پیش‌فرض", 36f, acc, true).apply {
            gravity = Gravity.CENTER; background = glass(50f, Color.argb(200, 10, 9, 7), 220, false); isClickable = true; isFocusable = true
            setOnClickListener {
                val before = look
                update(VeloraLook.Look(photoPath = before.photoPath))
                try { com.google.android.material.snackbar.Snackbar.make(root, "ظاهر به پیش‌فرض برگشت", 4000).setAction("برگردان") { update(before) }.show() } catch (_: Exception) {}
            }
        }, x0 + 150, y, x1 - 150, y + 100)
        y += 100
        abs.minimumHeight = Y(y) + insetBottom + X(30f)
        col.setPadding(0, 0, 0, 0)
        root.invalidate()
        scroll.post { scroll.scrollTo(0, sy) }
    }

    private fun coverArt(src: Bitmap, w: Int, h: Int, vw: Int, vh: Int, plain: Boolean = false): Bitmap {
        // مثل personalize.default_art(540,1200): هنر پیش‌فرض روی بوم ۵۴۰×۱۲۰۰ و بعد cover در کاشی
        val canvasBm = if (plain) src else Bitmap.createBitmap(vw, vh, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply { drawColor(Color.rgb(3, 3, 3)); drawBitmap(src, null, RectF(0f, 0f, vw.toFloat(), vw.toFloat() * src.height / src.width), Paint(Paint.FILTER_BITMAP_FLAG)) }
        }
        val kk = max(w.toFloat() / vw, h.toFloat() / vh)
        val cw = (w / kk).roundToInt(); val ch = (h / kk).roundToInt()
        val x = (vw - cw) / 2; val y = (vh - ch) / 2
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(canvasBm, x, y, cw, ch), w, h, true)
    }

    private inner class Tile(val id: String, val label: String, val thumb: Bitmap?, val selected: Boolean, val plus: Boolean) : View(ctx) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = VeloraType.medium(ctx); color = cream }
        init {
            contentDescription = "پس‌زمینه: $label" + if (selected) " (انتخاب‌شده)" else ""
            isClickable = true; isFocusable = true
            setOnClickListener { if (id == "photo") host.pickPhoto() else update(look.copy(chatBg = id)) }
        }
        override fun onDraw(c: Canvas) {
            val r = px(26f); val b = RectF(0f, 0f, width.toFloat(), height.toFloat())
            c.save(); c.clipPath(android.graphics.Path().apply { addRoundRect(b, r, r, android.graphics.Path.Direction.CW) })
            c.drawColor(Color.rgb(10, 10, 10))
            thumb?.let { c.drawBitmap(it, null, b, p) }
            p.shader = LinearGradient(0f, height * .62f, 0f, height.toFloat(), Color.TRANSPARENT, Color.argb(200, 0, 0, 0), Shader.TileMode.CLAMP)
            c.drawRect(0f, height * .62f, width.toFloat(), height.toFloat(), p); p.shader = null
            c.restore()
            if (plus) {
                val cx = width / 2f; val cy = height * .40f; val rr = px(34f)
                p.style = Paint.Style.FILL; p.color = Color.argb(150, 0, 0, 0); c.drawCircle(cx, cy, rr, p)
                p.style = Paint.Style.STROKE; p.color = acc; p.strokeWidth = px(3f); c.drawCircle(cx, cy, rr, p)
                p.strokeWidth = px(5f); c.drawLine(cx - px(15f), cy, cx + px(15f), cy, p); c.drawLine(cx, cy - px(15f), cx, cy + px(15f), p)
                p.style = Paint.Style.FILL
            }
            tp.textSize = px(28f)
            val tw = tp.measureText(label)
            val l = android.text.StaticLayout.Builder.obtain(label, 0, label.length, tp, max(1, tw.toInt() + 2)).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL).setIncludePad(false).build()
            c.save(); c.translate((width - tw) / 2f - l.getLineLeft(0), height - px(30f) - l.height / 2f); l.draw(c); c.restore()
            p.style = Paint.Style.STROKE
            if (selected) {
                p.color = acc; p.strokeWidth = px(5f); c.drawRoundRect(RectF(px(2.5f), px(2.5f), width - px(2.5f), height - px(2.5f)), r, r, p)
                check(c, width - px(30f), px(30f), px(20f), acc)
            } else { p.color = Color.rgb(90, 78, 56); p.strokeWidth = px(2f); c.drawRoundRect(RectF(1f, 1f, width - 1f, height - 1f), r, r, p) }
            p.style = Paint.Style.FILL
        }
    }

    private fun check(c: Canvas, cx: Float, cy: Float, r: Float, col: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = col; c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.color = Color.rgb(20, 16, 10); p.strokeWidth = px(3f); c.drawCircle(cx, cy, r, p)
        p.strokeWidth = max(3f, r * .28f); p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        c.drawPath(android.graphics.Path().apply { moveTo(cx - r * .45f, cy + r * .02f); lineTo(cx - r * .1f, cy + r * .38f); lineTo(cx + r * .5f, cy - r * .35f) }, p)
    }

    /** دکمه‌ی رنگ فلزی (personalize.metal_swatch) با برچسب */
    private inner class Swatch(val a: VeloraLook.Accent) : View(ctx) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = VeloraType.medium(ctx) }
        init { contentDescription = "رنگ اصلی: ${a.label}" + if (look.accent == a) " (انتخاب‌شده)" else ""; isClickable = true; setOnClickListener { if (look.accent != a) update(look.copy(accent = a)) } }
        override fun onDraw(c: Canvas) {
            val d = px(104f); val cx = width / 2f; val cy = d / 2 + px(16f)
            val stops = intArrayOf(Color.rgb(255, 236, 170), Color.rgb(236, 186, 82), Color.rgb(176, 120, 30), Color.rgb(246, 206, 110)).map { VeloraLook.recolorPixel(it, a) }.toIntArray()
            p.shader = LinearGradient(cx - d * .12f, cy - d / 2, cx + d * .12f, cy + d / 2, stops, floatArrayOf(0f, .35f, .62f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, d / 2, p); p.shader = null
            if (look.accent == a) {
                val col = VeloraLook.color(a)
                p.style = Paint.Style.STROKE; p.color = (col and 0xFFFFFF) or (0x50 shl 24); p.strokeWidth = px(12f); c.drawCircle(cx, cy, d / 2 + px(12f), p)
                p.color = col; p.strokeWidth = px(5f); c.drawCircle(cx, cy, d / 2 + px(12f), p); p.style = Paint.Style.FILL
                check(c, cx, cy, px(22f), Color.rgb(255, 250, 236))
            }
            tp.textSize = px(29f); tp.color = if (look.accent == a) cream else sub
            val t = a.label; val tw = tp.measureText(t)
            val l = android.text.StaticLayout.Builder.obtain(t, 0, t.length, tp, max(1, tw.toInt() + 2)).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL).setIncludePad(false).build()
            c.save(); c.translate(cx - tw / 2 - l.getLineLeft(0), cy + d / 2 + px(38f) - l.height / 2f); l.draw(c); c.restore()
        }
    }

    /** نوار لغزنده‌ی راست‌به‌چپ: برچسب راست، مقدار چپ، پر شدن از راست (personalize.slider) */
    private inner class Slider(val label: String, var value: Int, val min: Int, val maxV: Int, val enabled: Boolean, val onSet: (Int) -> Unit) : View(ctx) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "$label ${fa(value)}٪"; isEnabled = enabled; isClickable = enabled }
        private fun frac() = (value - min).toFloat() / (maxV - min)
        override fun onDraw(c: Canvas) {
            val col = if (enabled) acc else Color.rgb(110, 104, 92)
            val txt = if (enabled) cream else Color.rgb(130, 126, 118)
            val cyText = px(26f); val ty = px(92f)
            fun line(t: String, x: Float, right: Boolean, size: Float, bold: Boolean, color: Int) {
                tp.typeface = VeloraType.of(ctx, bold); tp.textSize = px(size); tp.color = color
                val tw = tp.measureText(t)
                val l = android.text.StaticLayout.Builder.obtain(t, 0, t.length, tp, max(1, tw.toInt() + 2)).setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL).setIncludePad(false).build()
                c.save(); c.translate((if (right) x - tw else x) - l.getLineLeft(0), cyText - l.height / 2f); l.draw(c); c.restore()
            }
            line(label, width.toFloat(), true, 38f, false, txt)
            line(fa(value) + "٪", 0f, false, 36f, true, col)
            val th = px(10f)
            p.color = Color.rgb(58, 52, 42); c.drawRoundRect(RectF(0f, ty - th / 2, width.toFloat(), ty + th / 2), th / 2, th / 2, p)
            val kx = width - width * frac()
            p.color = col; c.drawRoundRect(RectF(kx, ty - th / 2, width.toFloat(), ty + th / 2), th / 2, th / 2, p)
            val kr = px(22f)
            if (enabled) { p.shader = RadialGradient(kx, ty, kr * 1.8f, intArrayOf((col and 0xFFFFFF) or (0x6E shl 24), Color.TRANSPARENT), null, Shader.TileMode.CLAMP); c.drawCircle(kx, ty, kr * 1.8f, p); p.shader = null }
            p.color = if (enabled) Color.rgb(255, 238, 190) else Color.rgb(140, 134, 120); c.drawCircle(kx, ty, kr, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = px(4f); p.color = col; c.drawCircle(kx, ty, kr, p); p.style = Paint.Style.FILL
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!enabled) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            val f = ((width - e.x) / width).coerceIn(0f, 1f)
            value = (min + f * (maxV - min)).roundToInt()
            contentDescription = "$label ${fa(value)}٪"
            invalidate()
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) onSet(value)
            return true
        }
    }
}
