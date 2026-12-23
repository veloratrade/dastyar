package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ۲.۲۹.۲: صفحه‌ی گفت‌وگو مطابق ترکیب تأییدشده (chat_fit_*.png): هنر نیم‌رخ طلایی (یا پس‌زمینه‌ی شخصی‌سازی)، سربرگ با نشان B و
 * VELORA، حباب‌های شیشه‌ای نُه‌برشی vl_pill با آواتار حلقه‌ی طلایی، فهرست چسبیده به پایین که زیر سربرگ محو می‌شود، و نوار نوشتن
 * همیشه پیدا بالای نوار ناوبری. عددها به پیکسل پهنای ۱۰۸۰ (VeloraSpec.Chat) × k = پهنای صفحه / ۱۰۸۰.
 */
class VeloraChatScreen(
    val ctx: Context, val look: VeloraLook.Look = VeloraLook.load(ctx), val cb: Callbacks = Callbacks(),
    /** پیش‌نمایش شخصی‌سازی: بی‌سربرگ؛ زمینه طوری کشیده می‌شود که انگار پایینِ یک صفحه‌ی کامل به بلندی [previewFullH] است */
    private val preview: Boolean = false, private val previewFullH: Int = 0
) {
    open class Callbacks {
        open fun menu(anchor: View) {}
        open fun settings() {}
        open fun home() {}
        open fun mic() {}
        open fun micLong() {}
        open fun send() {}
        open fun copy(text: String) {}
        open fun speak(text: String) {}
    }

    private val accent = look.accent
    private fun art(res: Int) = VeloraLook.art(ctx, res, accent)
    val accentColor = VeloraLook.color(accent)
    private val density = ctx.resources.displayMetrics.density
    private val C = VeloraSpec.Chat
    private val S = VeloraSpec.S
    private var k = 1f
    private fun px(v: Float) = v * k

    private val pill = art(R.drawable.vl_pill)
    private val ring = art(R.drawable.vl_ring)
    private val emblemA = art(R.drawable.vl_emblem)
    private val emblemB = art(R.drawable.vl_emblem_brand)
    private val wordmark = art(R.drawable.vl_wordmark)
    private val capBmp = art(R.drawable.vl_capsule)
    private val bubbleAlpha = (255 * look.bubblePct / 100f).roundToInt()
    private val cream = Color.rgb(244, 240, 232)

    // ───────── میزبان
    inner class Host : FrameLayout(ctx) {
        var insetTop = 0; var insetBottom = 0; var ime = 0
        val T get() = if (preview) 0f else max(0f, insetTop - px(C.HEADER_PULL_UP))
        init {
            setOnApplyWindowInsetsListener { _, ins ->
                val c = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(ins)
                val bars = c.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                val imeB = c.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
                if (bars.top != insetTop || bars.bottom != insetBottom || imeB != ime) { insetTop = bars.top; insetBottom = bars.bottom; ime = imeB; requestLayout() }
                ins
            }
        }
        val bottomInset get() = max(insetBottom, ime)
        val capW get() = capBmp.width * (C.CAP_W / (816 * S)) * k
        val capH get() = capBmp.height * (C.CAP_W / (816 * S)) * k
        val capTop get() = height - bottomInset - px(C.CAP_BOTTOM) - capH
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
            k = w / 1080f
            setMeasuredDimension(w, h)
            scroll.setFadingEdgeLength(px(C.LIST_FADE).roundToInt())
            bg.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            val listTop = if (preview) 0 else (T + px(C.LIST_TOP - C.LIST_FADE)).roundToInt().coerceAtLeast(0)
            val listBot = (h - bottomInset - px(C.CAP_BOTTOM) - capH - px(C.LIST_GAP_ABOVE_COMPOSER)).roundToInt()
            scroll.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(0, listBot - listTop), MeasureSpec.EXACTLY))
            header.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(1, (T + px(330f)).roundToInt()), MeasureSpec.EXACTLY))
            composer.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(capH.roundToInt(), MeasureSpec.EXACTLY))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            bg.layout(0, 0, width, height)
            val listTop = if (preview) 0 else (T + px(C.LIST_TOP - C.LIST_FADE)).roundToInt().coerceAtLeast(0)
            scroll.layout(0, listTop, width, listTop + scroll.measuredHeight)
            header.layout(0, 0, width, header.measuredHeight)
            val ct = capTop.roundToInt()
            composer.layout(0, ct, width, ct + composer.measuredHeight)
        }
    }

    val root = Host()

    // ───────── زمینه
    private val bg = object : View(ctx) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG)
        private var cache: Bitmap? = null
        private var cacheKey = ""
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(c: Canvas) {
            val w = width; val h = height
            val fullH = if (preview && previewFullH > 0) previewFullH else h
            val shift = if (preview) -(fullH - h).toFloat() else 0f
            c.drawColor(Color.rgb(3, 3, 3))
            c.save(); c.translate(0f, shift)
            when (look.chatBg) {
                "default" -> {
                    val a = art(R.drawable.vl_chat_art)
                    val y = root.T
                    c.drawBitmap(a, null, RectF(0f, y, w.toFloat(), y + a.height * w.toFloat() / a.width), p)
                }
                "photo" -> {
                    val key = "photo:${look.photoPath}:${look.blurPct}:${look.dimPct}:$w:$fullH"
                    if (cacheKey != key) { cacheKey = key; cache = look.photoPath?.let { VeloraLook.photoBitmap(it, w, fullH, look.blurPct, look.dimPct, density) } }
                    cache?.let { c.drawBitmap(it, 0f, 0f, p) }
                }
                else -> {
                    val pr = VeloraLook.PRESETS.firstOrNull { it.id == look.chatBg }
                    val key = "preset:${look.chatBg}:$w:$fullH"
                    if (pr != null && cacheKey != key) { cacheKey = key; cache = VeloraLook.presetBitmap(pr, w, fullH) }
                    cache?.let { c.drawBitmap(it, 0f, 0f, p) }
                }
            }
            c.restore()
        }
    }

    // ───────── سربرگ: نشان B، VELORA و ≡ (۲.۳۲.۱۴: بی چرخ‌دنده)
    private val header = object : FrameLayout(ctx) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        val menuHit = View(ctx).apply { contentDescription = "منو"; isClickable = true; isFocusable = true }
        val homeHit = View(ctx).apply { contentDescription = "برگشت به خانه"; isClickable = true; isFocusable = true }
        init {
            setWillNotDraw(false); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
            // ۲.۳۲.۱۴ (صاحب پروژه، ۱۱:۳۸): چرخ‌دنده‌ی سربرگ گفت‌وگو برداشته شد؛ تنظیمات و شخصی‌سازی از منوی ≡
            addView(menuHit); addView(homeHit)
            menuHit.setOnClickListener { cb.menu(menuHit) }; homeHit.setOnClickListener { cb.home() }
            visibility = if (preview) View.GONE else View.VISIBLE
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val T = root.T; val ic = px(C.ICON); val pad = px(20f)
            fun lay(v: View, x: Float, y: Float, s: Float) = v.layout((x - pad).roundToInt(), (y - pad).roundToInt(), (x + s + pad).roundToInt(), (y + s + pad).roundToInt())
            lay(menuHit, px(C.MENU_X), T + px(C.ICON_Y), ic)
            val ed = px(C.EMBLEM_D * C.EMBLEM_B_OVER_A)
            homeHit.layout((width / 2f - ed / 2).roundToInt(), (T + px(C.EMBLEM_CY) - ed / 2).roundToInt(), (width / 2f + ed / 2).roundToInt(), (T + px(C.WORDMARK_CY + 30)).roundToInt())
        }
        override fun onDraw(c: Canvas) {
            val T = root.T; val w = width.toFloat()
            val ew = px(C.EMBLEM_D * C.EMBLEM_B_OVER_A); val eh = ew * emblemB.height / emblemB.width
            c.drawBitmap(emblemB, null, RectF(w / 2 - ew / 2, T + px(C.EMBLEM_CY) - eh / 2, w / 2 + ew / 2, T + px(C.EMBLEM_CY) + eh / 2), p)
            val ww = px(C.WORDMARK_W); val wh = ww * wordmark.height / wordmark.width
            c.drawBitmap(wordmark, null, RectF(w / 2 - ww / 2, T + px(C.WORDMARK_CY) - wh / 2, w / 2 + ww / 2, T + px(C.WORDMARK_CY) + wh / 2), p)
            // ≡ با هاله‌ی نرم
            val ic = px(C.ICON); val mx = px(C.MENU_X); val my = T + px(C.ICON_Y)
            glow.shader = RadialGradient(mx + ic / 2, my + ic / 2, ic * .8f, intArrayOf((accentColor and 0xFFFFFF) or (0x40 shl 24), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(mx + ic / 2, my + ic / 2, ic * .8f, glow)
            VeloraIcons.draw(c, VeloraIcons.Kind.MENU, mx, my, ic, accentColor)
        }
    }

    // ───────── فهرست پیام‌ها (چسبیده به پایین، محو زیر سربرگ)
    val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
    val scroll = ScrollView(ctx).apply {
        isFillViewport = true; isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalFadingEdgeEnabled = true
        addView(list, FrameLayout.LayoutParams(-1, -2))
    }
    private var liveRow: View? = null
    private var liveText: AppCompatTextView? = null

    /** متن پیام: عرض «تنگ» = پهن‌ترین خط (مثل compose)، نه maxWidth */
    private inner class MsgText : AppCompatTextView(ctx) {
        init {
            typeface = VeloraType.medium(ctx); setTextColor(cream); includeFontPadding = false
            textDirection = View.TEXT_DIRECTION_ANY_RTL; gravity = Gravity.START or Gravity.TOP
            setTextIsSelectable(!preview)
        }
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            super.onMeasure(wSpec, hSpec)
            val l = layout ?: return
            var mw = 0f
            for (i in 0 until l.lineCount) mw = max(mw, l.getLineWidth(i))
            val w = (mw + 0.999f).toInt() + compoundPaddingLeft + compoundPaddingRight
            if (w < measuredWidth) super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), hSpec)
        }
    }

    /** یک ردیف: حباب نُه‌برشی + بدنه‌ی شیشه با شفافیت شخصی‌سازی + آواتار حلقه‌ی طلایی (+ کپی/بلندگو برای ولورا) */
    /** ۲.۲۹.۳: اندازه‌ی ناحیه‌ی لمس ابزار حباب (کپی/بلندگو): دست‌کم ۴۸dp */
    private fun toolHit(ic: Float) = maxOf(ic + px(20f), 48f * ctx.resources.displayMetrics.density)

    private inner class Row(val user: Boolean, val msg: String) : ViewGroup(ctx) {
        val tv = MsgText().apply { text = msg }
        val copyHit = View(ctx).apply { contentDescription = "کپی متن"; isClickable = true; setOnClickListener { cb.copy(msg) } }
        val speakHit = View(ctx).apply { contentDescription = "خواندن با صدا"; isClickable = true; setOnClickListener { cb.speak(msg) } }
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val body = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
        private var bx = 0f; private var bw = 0f; private var bh = 0f; private var lines = 1
        init {
            setWillNotDraw(false); clipChildren = false
            addView(tv)
            if (!user) { addView(copyHit); addView(speakHit) }
        }
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(C.FONT))
            androidx.core.widget.TextViewCompat.setLineHeight(tv, px(C.LINEH).roundToInt().coerceAtLeast(1))
            tv.maxWidth = px(C.MAXW).roundToInt()
            tv.measure(MeasureSpec.makeMeasureSpec(px(C.MAXW).roundToInt(), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            lines = max(1, tv.lineCount)
            val toolsH = if (user) 0f else px(C.TOOLS_H)
            bh = px(C.PAD_V) * 2 + px(C.LINEH) * lines + toolsH
            bw = tv.measuredWidth + px(C.PAD_H) * 2
            if (!user) bw = max(bw, px(C.TOOLS_W))
            val av = px(C.AVATAR)
            bx = if (user) px(C.SIDE) + av + px(C.GAP) else w - px(C.SIDE) - av - px(C.GAP) - bw
            val ic = px(C.TOOL_ICON)
            val hs = toolHit(ic).roundToInt()
            copyHit.measure(MeasureSpec.makeMeasureSpec(hs, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hs, MeasureSpec.EXACTLY))
            speakHit.measure(MeasureSpec.makeMeasureSpec(hs, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hs, MeasureSpec.EXACTLY))
            setMeasuredDimension(w, (max(bh, px(C.ROW_MIN)) + px(C.PILL_GLOW_Y)).roundToInt())
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val y = px(C.PILL_GLOW_Y) / 2
            val tr = bx + bw - px(C.PAD_H)
            // متن: هر خط ۶۰ پیکسل با مرکز جوهر روی مرکز خط (compose: cy = y + pad_v + lineh·(i+½))
            val top = (y + px(C.PAD_V)).roundToInt()
            tv.layout((tr - tv.measuredWidth).roundToInt(), top, tr.roundToInt(), top + tv.measuredHeight)
            if (!user) {
                val ty = y + px(C.PAD_V) + px(C.LINEH) * lines + px(8f)
                val ic = px(C.TOOL_ICON)
                val cx0 = bx + px(C.PAD_H); val sx = cx0 + ic + px(22f)
                // ۲.۲۹.۳: ناحیه‌ی لمس هر کدام ≥ ۴۸dp (فقط ناحیه، آیکون‌ها همان‌جا): کپی رو به بیرون، بلندگو رو به داخل، مرز وسط دو آیکون
                val hs = toolHit(ic); val cyI = ty + ic / 2
                val cCopy = cx0 + ic / 2; val cSpeak = sx + px(22f) + ic / 2; val mid = (cCopy + cSpeak) / 2
                val cl = minOf(cCopy - hs / 2, mid - hs); val sl = maxOf(cSpeak - hs / 2, mid)
                copyHit.layout(cl.roundToInt(), (cyI - hs / 2).roundToInt(), (cl + hs).roundToInt().coerceAtMost(mid.roundToInt()).coerceAtLeast((cl + 1).roundToInt()), (cyI + hs / 2).roundToInt())
                speakHit.layout(sl.roundToInt(), (cyI - hs / 2).roundToInt(), (sl + hs).roundToInt(), (cyI + hs / 2).roundToInt())
            }
        }
        override fun dispatchDraw(c: Canvas) {
            val y = px(C.PILL_GLOW_Y) / 2
            val rad = min(bh / 2, px(C.RADIUS))
            body.color = Color.argb(bubbleAlpha, 26, 21, 15)
            c.drawRoundRect(RectF(bx + 3, y + 3, bx + bw - 3, y + bh - 3), rad, rad, body)
            sheen.shader = LinearGradient(0f, y + 5, 0f, y + bh * .5f, Color.argb(16, 255, 236, 190), Color.argb(4, 255, 236, 190), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(bx + 6, y + 5, bx + bw - 6, y + bh * .5f), rad - 4, rad - 4, sheen)
            NinePill.draw(c, pill, bx - px(C.PILL_GLOW), y - px(C.PILL_GLOW_Y), bw + 2 * px(C.PILL_GLOW), bh + 2 * px(C.PILL_GLOW_Y), C.PILL_SCALE * k, p)
            // آواتار
            val av = px(C.AVATAR)
            val ax = if (user) px(C.SIDE) else width - px(C.SIDE) - av
            val acy = y + if (user) min(bh, px(C.ROW_MIN)) / 2 else px(C.ROW_MIN) / 2
            val kk = av / 134f / S
            val rw = ring.width * kk; val rh = ring.height * kk
            val ox = 76f * S * kk; val oy = 78f * S * kk
            c.drawBitmap(ring, null, RectF(ax + av / 2 - ox, acy - oy, ax + av / 2 - ox + rw, acy - oy + rh), p)
            if (user) { val g = av * .58f; VeloraIcons.draw(c, VeloraIcons.Kind.PERSON, ax + av / 2 - g / 2, acy - g / 2, g, VeloraLook.color(accent, Color.rgb(236, 190, 96))) }
            else {
                val ew = emblemA.width * (av * .78f / 146f); val eh = emblemA.height * (av * .78f / 146f)
                c.drawBitmap(emblemA, null, RectF(ax + av / 2 - ew / 2, acy - eh / 2, ax + av / 2 + ew / 2, acy + eh / 2), p)
                val ty = y + px(C.PAD_V) + px(C.LINEH) * lines + px(8f)
                val ic = px(C.TOOL_ICON)
                VeloraIcons.draw(c, VeloraIcons.Kind.COPY, bx + px(C.PAD_H), ty, ic, accentColor)
                val sx = bx + px(C.PAD_H) + ic + px(22f)
                body.color = VeloraLook.color(accent, Color.rgb(120, 96, 50)); body.strokeWidth = max(1f, px(2f))
                c.drawLine(sx, ty + px(6f), sx, ty + ic - px(6f), body)
                VeloraIcons.draw(c, VeloraIcons.Kind.VOLUME, sx + px(22f), ty, ic, accentColor)
            }
            super.dispatchDraw(c)
        }
    }

    fun setMessages(msgs: List<ChatMessage>) {
        list.removeAllViews(); liveRow = null
        if (msgs.isEmpty()) {
            list.addView(AppCompatTextView(ctx).apply {
                text = "چطور می‌تونم کمکت کنم؟\nپیام بنویس یا روی میکروفون بزن"; gravity = Gravity.CENTER; setTextColor(Color.rgb(169, 159, 139))
                typeface = VeloraType.medium(ctx); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(C.FONT) * .9f); setLineSpacing(0f, 1.3f)
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(40f).roundToInt() })
            return
        }
        msgs.forEach { addRow(it.role == "user", it.text) }
    }

    private fun addRow(user: Boolean, t: String) {
        list.addView(Row(user, t), LinearLayout.LayoutParams(-1, -2).apply { topMargin = (px(C.ROW_GAP) - px(C.PILL_GLOW_Y)).roundToInt().coerceAtLeast(0) })
    }

    fun showLive(text: String) {
        if (liveRow == null) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(px(C.SIDE).roundToInt(), px(20f).roundToInt(), px(C.SIDE).roundToInt(), 0) }
            row.addView(TypingDots(ctx))
            liveText = AppCompatTextView(ctx).apply { typeface = VeloraType.medium(ctx); setTextColor(Color.rgb(169, 159, 139)); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(34f)); setPadding(px(16f).roundToInt(), 0, 0, 0) }
            row.addView(liveText)
            list.addView(row, LinearLayout.LayoutParams(-1, -2)); liveRow = row
        }
        liveText?.text = text
        scrollToEnd()
    }
    fun hideLive() { liveRow?.let { list.removeView(it) }; liveRow = null }
    fun scrollToEnd() { scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } }

    /** ۲.۳۲.۱۶ §86: پیام [index] را با واژه‌های [q] پررنگ نشان می‌دهد و به آن می‌رود (جست‌وجو داخل گفت‌وگو). */
    fun highlightMessage(index: Int, q: String): Boolean {
        clearHighlights()
        val rows = (0 until list.childCount).map { list.getChildAt(it) }.filterIsInstance<Row>()
        val row = rows.getOrNull(index) ?: return false
        val sp = android.text.SpannableString(row.msg)
        FaSearch.ranges(row.msg, q).forEach { r ->
            sp.setSpan(android.text.style.BackgroundColorSpan(Color.argb(150, 243, 202, 93)), r.first, r.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(android.text.style.ForegroundColorSpan(Color.rgb(20, 14, 4)), r.first, r.last + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        row.tv.text = sp
        // ۲.۳۲.۱۶: ردیف‌ها تازه ساخته شده‌اند (renderMessages)؛ جای ردیف فقط بعد از چیدمان معتبر است
        fun go() = scroll.post { scroll.smoothScrollTo(0, (row.top - scroll.height / 3).coerceAtLeast(0)) }
        if (row.isLaidOut && !row.isLayoutRequested) go() else row.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, l0: Int, t0: Int, r0: Int, b0: Int) { v.removeOnLayoutChangeListener(this); go() }
        })
        return true
    }

    fun clearHighlights() {
        (0 until list.childCount).map { list.getChildAt(it) }.filterIsInstance<Row>().forEach { it.tv.text = it.msg }
    }

    // ───────── نوار نوشتن: کپسول، میکروفون توخالی، موج، متن، ارسال
    val wave = WaveBars(ctx, floatArrayOf(.12f, .3f, .5f, .7f, .4f, .85f, 1.0f, .65f, .9f, .5f, .35f, .2f, .1f), { 4.6f * S * k }, { 11f * S * k }).apply {
        colorTop = VeloraLook.color(accent, Color.rgb(255, 226, 140)); colorBottom = VeloraLook.color(accent, Color.rgb(206, 142, 32))
    }
    val mic = RingButton(ctx, ring, art(R.drawable.vl_glyph_mic), .87f).apply {
        ringFrac = C.MIC_D / (C.MIC_D + 24f)
        iconColor = accentColor; contentDescription = "دیکته (نگه دارید: گفت‌وگوی صوتی)"
        setOnClickListener { cb.mic() }; setOnLongClickListener { cb.micLong(); true }
        UiKit.pressScale(this, 0.92f)
    }
    val sendBtn = object : View(ctx) {
        val g = Paint(Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "ارسال"; isClickable = true; isFocusable = true; setOnClickListener { cb.send() } }
        override fun onDraw(c: Canvas) {
            val s = px(C.SEND); val x = (width - s) / 2f; val y = (height - s) / 2f
            g.shader = RadialGradient(width / 2f, height / 2f, s * .7f, intArrayOf((accentColor and 0xFFFFFF) or (0x38 shl 24), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawCircle(width / 2f, height / 2f, s * .7f, g)
            VeloraIcons.draw(c, VeloraIcons.Kind.SEND, x, y, s, accentColor)
        }
    }
    val input = EditText(ctx).apply {
        hint = "از ولورا بپرسید..."; typeface = VeloraType.medium(ctx)
        setTextColor(cream); setHintTextColor(Color.rgb(150, 146, 140))
        background = null; setPadding(0, 0, 0, 0); includeFontPadding = false
        maxLines = 3
        gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        imeOptions = EditorInfo.IME_ACTION_SEND; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        // بعد از inputType (که تک‌خطی و اسکرول افقی را برمی‌گرداند): شکستن خط، با همان دکمه‌ی «ارسال» کیبورد
        setHorizontallyScrolling(false); isHorizontalFadingEdgeEnabled = false; maxLines = 3
        setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { cb.send(); true } else false }
        isEnabled = !preview; isFocusable = !preview
    }

    /** راهنمای جوهری (مثل compose): medium ۴۱، خاکستری گرم، راست‌چین تا ۳۰ پیکسل پیش از پیکان ارسال */
    val hintText = InkText(ctx, VeloraSpec.T(false, C.FONT, Color.rgb(150, 146, 140), VeloraSpec.Anchor.RIGHT, 0f, 0f), { px(C.FONT) }).apply {
        text = "از ولورا بپرسید..."; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    init {
        input.setHintTextColor(Color.TRANSPARENT)
        input.setTextColor(android.content.res.ColorStateList.valueOf(cream))
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { hintText.visibility = if (s.isNullOrEmpty()) View.VISIBLE else View.INVISIBLE }
        })
    }

    private val composer = object : ViewGroup(ctx) {
        private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 8, 7, 6) }
        init { setWillNotDraw(false); addView(mic); addView(wave); addView(hintText); addView(input); addView(sendBtn) }
        private val kk get() = C.CAP_W / (816 * S) * k
        private val cx0 get() = width / 2f - root.capW / 2
        private val ccy get() = (1533 - 1440) * S * kk
        private val mcx get() = cx0 + (123 - 24) * S * kk
        private val sx get() = cx0 + root.capW - (24 + 80) * S * kk - px(C.SEND) / 2 + px(10f)
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(wSpec), MeasureSpec.getSize(hSpec))
            val md = px(C.MIC_D + 24f).roundToInt()
            mic.measure(MeasureSpec.makeMeasureSpec(md, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(md, MeasureSpec.EXACTLY))
            val ww = ((12 * 11f + 4.6f) * S * k).roundToInt()
            wave.measure(MeasureSpec.makeMeasureSpec(ww, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(px(100f).roundToInt(), MeasureSpec.EXACTLY))
            val s = (px(C.SEND) * 1.6f).roundToInt()
            sendBtn.measure(MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(s, MeasureSpec.EXACTLY))
            input.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(C.FONT))
            val il = mcx + px(C.MIC_D) / 2 + px(30f) + ww + px(16f)
            val ir = sx - px(20f)
            input.measure(MeasureSpec.makeMeasureSpec(max(1, (ir - il).roundToInt()), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(px(130f).roundToInt(), MeasureSpec.EXACTLY))
            hintText.measure(MeasureSpec.makeMeasureSpec(max(1, (sx - px(30f) - il).roundToInt()), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(px(130f).roundToInt(), MeasureSpec.EXACTLY))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val cy = ccy
            mic.layout((mcx - mic.measuredWidth / 2f).roundToInt(), (cy - mic.measuredHeight / 2f).roundToInt(), (mcx + mic.measuredWidth / 2f).roundToInt(), (cy + mic.measuredHeight / 2f).roundToInt())
            val wl = (mcx + px(C.MIC_D) / 2 + px(30f)).roundToInt()
            wave.layout(wl, (cy - wave.measuredHeight / 2f).roundToInt(), wl + wave.measuredWidth, (cy + wave.measuredHeight / 2f).roundToInt())
            val scx = sx + px(C.SEND) / 2
            sendBtn.layout((scx - sendBtn.measuredWidth / 2f).roundToInt(), (cy - sendBtn.measuredHeight / 2f).roundToInt(), (scx + sendBtn.measuredWidth / 2f).roundToInt(), (cy + sendBtn.measuredHeight / 2f).roundToInt())
            val il = wl + wave.measuredWidth + px(16f).roundToInt()
            input.layout(il, (cy - input.measuredHeight / 2f).roundToInt(), il + input.measuredWidth, (cy + input.measuredHeight / 2f).roundToInt())
            hintText.layout(il, (cy - hintText.measuredHeight / 2f).roundToInt(), il + hintText.measuredWidth, (cy + hintText.measuredHeight / 2f).roundToInt())
        }
        override fun onDraw(c: Canvas) {
            val ih = 154 * S * kk
            c.drawRoundRect(RectF(cx0 + 20 * S * kk, 16 * S * kk, cx0 + root.capW - 20 * S * kk, 16 * S * kk + ih), ih / 2, ih / 2, body)
            c.drawBitmap(capBmp, null, RectF(cx0, 0f, cx0 + root.capW, root.capH), p)
        }
    }

    init {
        root.addView(bg); root.addView(scroll); root.addView(composer); root.addView(header)
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Color.rgb(3, 3, 3))
        if (!preview) root.post { root.requestApplyInsets() }
    }

    companion object {
        /** چرخ‌دنده‌ی طلایی دکمه‌ی تنظیمات صفحه‌ی اصلی، بی‌حلقه (compose.gear_from_button) */
        fun gearFromButton(b: Bitmap): Bitmap {
            val w = b.width; val h = b.height
            val out = Bitmap.createBitmap((w * .5f).toInt(), (h * .5f).toInt(), Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.translate(-w * .25f, -h * .25f)
            c.clipPath(Path().apply { addOval(RectF(w * .27f, h * .27f, w * .73f, h * .73f), Path.Direction.CW) })
            c.drawBitmap(b, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            return out
        }
    }
}
