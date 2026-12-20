package ir.dastyar.agent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * ۲.۲۹.۲: صفحه‌ی اصلی ولورا مطابق ترکیب تأییدشده (design/mockup-slicer/preview/fit/main_fit_*.png).
 * همه‌ی هنرها برش‌های شفاف vl_* از ماکاپ‌اند؛ جای هر چیز از fit.json/layout.json (VeloraSpec) و حل‌کننده‌ی fit:
 * در گوشی‌های بلند اندازه‌ی ماکاپ، در صفحه‌های کوچک‌تر کوچک‌تر (تا ۰٫۷۵)، هرگز اسکرول. هم MainActivity و هم
 * ScreenRenderTest همین کلاس را می‌سازند.
 */
class VeloraMainScreen(val ctx: Context, val look: VeloraLook.Look = VeloraLook.load(ctx), val cb: Callbacks = Callbacks()) {
    open class Callbacks {
        open fun settings() {}
        open fun chat() {}
        open fun stop() {}
        open fun emblem() {}
        open fun orbTap() {}
        open fun scrimTap() {}
        /** ۲.۳۲.۱۲ §30: لمس اُرب (inOrb) یا پرده‌ی پشتش؛ تصمیم با OrbTouch.decide */
        open fun orbGesture(downMs: Long, pointers: Int, touchMajorDp: Float, size: Float, inOrb: Boolean) {}
        open fun weather() {}
        open fun weatherLong() {}
        open fun music() {}
        open fun musicToggle() {}
        open fun alarm() {}
        open fun shortcut(s: HomeWidgets.Shortcut) {}
        open fun mic() {}
        open fun send() {}
        open fun a11y() {}
        /** ۲.۲۹.۳: لمس جای خالی کپسول (موج/لبه‌ها) — صفحه خودش کادر متن را فوکوس می‌کند */
        open fun capsule() {}
    }

    private val accent = look.accent
    private fun art(res: Int) = VeloraLook.art(ctx, res, accent)
    val accentColor = VeloraLook.color(accent)
    val density = ctx.resources.displayMetrics.density
    private val sd = ctx.resources.displayMetrics.scaledDensity

    var fit: VeloraSpec.Fit? = null; private set

    // ───────── میزبان: محاسبه‌ی fit از اندازه و insetها
    inner class Host : FrameLayout(ctx) {
        var insetTop = 0; var insetBottom = 0; var ime = 0
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
            if (w > 0 && h > 0) fit = VeloraSpec.solve(w, h, insetTop, insetBottom, density)
            fit?.let { f -> val s = f.text(VeloraSpec.TEXT.getValue("hint").size, sd); if (kotlin.math.abs(input.textSize - s) > 0.5f) input.setTextSize(TypedValue.COMPLEX_UNIT_PX, s) }
            super.onMeasure(wSpec, hSpec)
        }
        init {
            setOnApplyWindowInsetsListener { _, ins ->
                val c = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(ins)
                val bars = c.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
                val imeB = c.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom
                if (bars.top != insetTop || bars.bottom != insetBottom) { insetTop = bars.top; insetBottom = bars.bottom; requestLayout() }
                ime = imeB
                inputLayer.translationY = -max(0, imeB - insetBottom).toFloat()
                ins
            }
        }
    }

    val root = Host()
    private val fitFn: () -> VeloraSpec.Fit? = { fit }

    // ───────── زمینه: نوار سربرگ + میانه‌ی محو (لایه‌ی محتوا) و موج پایین (لایه‌ی ورودی)
    private val bgHeader = art(R.drawable.vl_bg_header)
    private val bgMid = art(R.drawable.vl_bg_mid)
    private val bgSwoosh = art(R.drawable.vl_bg_swoosh)
    private val bp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    val content = object : MockLayer(ctx, fitFn) {
        init { setWillNotDraw(false) }
        override fun onDraw(c: Canvas) {
            val f = this@VeloraMainScreen.fit ?: return
            val w = width.toFloat(); val us = f.us
            c.drawColor(Color.rgb(3, 3, 3))
            val hy = f.y("header", 0f)
            if (hy > 0) c.drawBitmap(bgHeader, Rect(0, 0, bgHeader.width, 12), RectF(0f, 0f, w, hy + 2), bp)
            val midTop = hy + VeloraSpec.BG_HEADER_END * us
            val swTop = f.y("input", VeloraSpec.BG_SWOOSH_START)
            c.drawBitmap(bgMid, null, RectF(0f, midTop - 20, w, max(midTop + 1, swTop + 20)), bp)
            val e = hy + VeloraSpec.BG_HEADER_END * us
            val sc = c.saveLayer(0f, hy, w, e, null)
            c.drawBitmap(bgHeader, null, RectF(0f, hy, w, e), bp)
            fade.shader = LinearGradient(0f, e - 40, 0f, e, Color.BLACK, Color.TRANSPARENT, Shader.TileMode.CLAMP)
            c.drawRect(0f, e - 40, w, e, fade)
            c.restoreToCount(sc)
        }
    }

    val inputLayer = object : MockLayer(ctx, fitFn) {
        init { setWillNotDraw(false) }
        private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 8, 7, 6) }
        override fun onDraw(c: Canvas) {
            val f = this@VeloraMainScreen.fit ?: return
            val w = width.toFloat(); val us = f.us
            val swTop = f.y("input", VeloraSpec.BG_SWOOSH_START)
            val swH = max((VeloraSpec.MOCK_H - VeloraSpec.BG_SWOOSH_START) * us, root.height - swTop)
            val sc = c.saveLayer(0f, swTop, w, swTop + swH, null)
            c.drawBitmap(bgSwoosh, null, RectF(0f, swTop, w, swTop + swH), bp)
            fade.shader = LinearGradient(0f, swTop, 0f, swTop + 50, Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP)
            c.drawRect(0f, swTop, w, swTop + 50, fade)
            c.restoreToCount(sc)
            // بدنه‌ی شیشه‌ای کپسول (زیر vl_capsule)
            val x0 = f.x(VeloraSpec.CAP_X + 20); val x1 = f.x(VeloraSpec.CAP_X + capW - 20)
            val y0 = f.y("input", VeloraSpec.CAP_Y + 16); val y1 = f.y("input", VeloraSpec.CAP_Y + 16 + 154)
            c.drawRoundRect(RectF(x0, y0, x1, y1), (y1 - y0) / 2, (y1 - y0) / 2, body)
        }
    }

    private val emblemBmp = art(R.drawable.vl_emblem_brand)
    val orb = VeloraOrbLayer(ctx, fitFn, emblemBmp).apply {
        haloColor = VeloraLook.color(accent, Color.rgb(255, 190, 70)); arcColor = VeloraLook.color(accent, Color.rgb(255, 238, 180))
    }

    private val capBmp = art(R.drawable.vl_capsule)
    private val capW = capBmp.width / VeloraSpec.S
    private val capH = capBmp.height / VeloraSpec.S

    private fun txt(key: String) = VeloraSpec.TEXT.getValue(key)
    private fun inkText(key: String) = txt(key).let { t -> InkText(ctx, t, { fit?.text(t.size, sd) ?: t.size }, { (fit?.us ?: 1f) * t.lineh }, { (fit?.us ?: 1f) * t.maxw }) }

    /** مستطیل یک متن به mock: لنگر روی x، مرکز جوهر روی cy */
    private fun textRect(t: VeloraSpec.T): VeloraSpec.R {
        val w = if (t.maxw > 0) t.maxw + 12 else 520f
        val h = (if (t.maxLines > 1) t.lineh * t.maxLines else 0f) + t.size * 2.6f
        val x0 = when (t.anchor) { VeloraSpec.Anchor.RIGHT -> t.x - w; VeloraSpec.Anchor.LEFT -> t.x; VeloraSpec.Anchor.CENTER -> t.x - w / 2 }
        return VeloraSpec.R(x0, t.cy - h / 2, x0 + w, t.cy + h / 2)
    }

    private fun artAt(layer: MockLayer, band: String, res: Int, name: String): ArtView {
        val v = ArtView(ctx, art(res)); layer.add(v, band, VeloraSpec.RECTS.getValue(name)); return v
    }
    private fun clickable(v: View, desc: String, onClick: () -> Unit, scale: Boolean = true) = v.apply {
        isClickable = true; isFocusable = true; contentDescription = desc
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setOnClickListener { onClick() }
        if (scale) UiKit.pressScale(this, 0.95f)
    }

    // ───────── سربرگ
    val settingsBtn = clickable(artAt(content, "header", R.drawable.vl_btn_settings, "vl_btn_settings"), "تنظیمات", { cb.settings() })
    val stopBtn = RingButton(ctx, art(R.drawable.vl_ring), null, 0f).apply {
        ringFrac = 0.82f; icon = VeloraIcons.Kind.CLOSE; iconColor = accentColor; visibility = View.GONE
        contentDescription = "توقف کار"; setOnClickListener { cb.stop() }
        content.add(this, "header", VeloraSpec.RECTS.getValue("vl_btn_settings"))
    }
    val chatBtn = clickable(artAt(content, "header", R.drawable.vl_btn_chat, "vl_btn_chat"), "گفت‌وگوها", { cb.chat() })
    init {
        val (x, y, w, h) = VeloraSpec.WORDMARK_PX.map { it / VeloraSpec.S }
        content.add(ArtView(ctx, art(R.drawable.vl_wordmark)), "header", x, y, x + w, y + h)
        val t = txt("title_fa")
        content.add(inkText("title_fa").apply { text = "ولورا"; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, "header", textRect(t))
        // دکمه‌ی دسترس‌پذیر روی جای نشان (خود نشان را لایه‌ی اُرب می‌کشد)
        val ew = VeloraSpec.EMBLEM_W; val eh = ew * emblemBmp.height / emblemBmp.width
        content.add(View(ctx).also { clickable(it, "ولورا؛ برای گفت‌وگوی صوتی بزنید", { cb.emblem() }, scale = false) }, "header",
            VeloraSpec.EMBLEM_CX - ew / 2, VeloraSpec.EMBLEM_CY - eh / 2, VeloraSpec.EMBLEM_CX + ew / 2, VeloraSpec.EMBLEM_CY + eh / 2)
    }

    // ───────── وضعیت
    inner class StatusDot : View(ctx) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        var color = VeloraSpec.DOT_COLOR; set(v) { field = v; invalidate() }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = VeloraSpec.DOT_R * (fit?.us ?: 1f)
            val us = fit?.us ?: 1f
            p.color = (color and 0xFFFFFF) or (120 shl 24)
            p.maskFilter = android.graphics.BlurMaskFilter(5f * VeloraSpec.S * us, android.graphics.BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(cx, cy, r + 4 * us, p); p.maskFilter = null
            p.color = color; c.drawCircle(cx, cy, r, p)
        }
    }
    val statusDot = StatusDot().also { it.setLayerType(View.LAYER_TYPE_SOFTWARE, null); content.add(it, "status", VeloraSpec.DOT_CX - 28, VeloraSpec.DOT_CY - 28, VeloraSpec.DOT_CX + 28, VeloraSpec.DOT_CY + 28) }
    val statusText = inkText("status").also { it.text = "آماده‌ام"; content.add(it, "status", textRect(txt("status"))) }

    // ───────── متن بزرگ و زیرنویس طلایی میان دو خط
    val bigText = inkText("big").also { content.add(it, "answer", textRect(txt("big"))) }
    val ruleL = artAt(content, "result", R.drawable.vl_rule_l, "vl_rule_l")
    val ruleR = artAt(content, "result", R.drawable.vl_rule_r, "vl_rule_r")
    val subText = inkText("sub").also { it.color = accentColor.let { a -> if (accent == VeloraLook.Accent.GOLD) txt("sub").color else a }; content.add(it, "result", textRect(txt("sub"))) }
    /** «کنترل صفحه خاموش است» به‌جای زیرنویس (فقط وقتی دسترس‌پذیری خاموش است) */
    val a11yBanner = TextView(ctx).apply {
        text = "⚠  کنترل صفحه خاموش است؛ برای فعال‌سازی بزنید"; gravity = Gravity.CENTER
        typeface = VeloraType.medium(ctx); setTextColor(UiKit.c(UiKit.TEXT)); visibility = View.GONE
        background = UiKit.rounded("#CC1A150C", 20, ctx, "#80D4AF37")
        setOnClickListener { cb.a11y() }
        content.add(this, "result", 60f, 512f, 827f, 580f)
    }

    // ───────── کارت‌ها
    val weatherCard = clickable(artAt(content, "cards", R.drawable.vl_card_weather, "vl_card_weather"), "هوا؛ برای پرسیدن از ولورا بزنید، برای تغییر شهر نگه دارید", { cb.weather() }).apply {
        setOnLongClickListener { cb.weatherLong(); true }
    }
    val clockCard = artAt(content, "cards", R.drawable.vl_card_clock, "vl_card_clock").apply { contentDescription = "ساعت"; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES }
    val musicCard = clickable(artAt(content, "cards", R.drawable.vl_card_music, "vl_card_music"), "آهنگ در حال پخش", { cb.music() })
    val alarmCard = clickable(artAt(content, "cards", R.drawable.vl_card_alarm, "vl_card_alarm"), "زنگ بعدی", { cb.alarm() })
    val wxArt = artAt(content, "cards", R.drawable.vl_wx_moon, "vl_wx_moon")
    val playDisc = clickable(artAt(content, "cards", R.drawable.vl_play_disc, "vl_play_disc"), "پخش / توقف", { cb.musicToggle() })
    val temp = inkText("temp").also { content.add(it, "cards", textRect(txt("temp"))) }
    val wlabel = inkText("wlabel").also { content.add(it, "cards", textRect(txt("wlabel"))) }
    val time = inkText("time").also { content.add(it, "cards", textRect(txt("time"))) }
    val date = inkText("date").also { content.add(it, "cards", textRect(txt("date"))) }
    val title = inkText("title").also { content.add(it, "cards", textRect(txt("title"))) }
    val artist = inkText("artist").also { content.add(it, "cards", textRect(txt("artist"))) }
    val alarm = inkText("alarm").also { content.add(it, "cards", textRect(txt("alarm"))) }
    private val cardViews: List<View> get() = listOf(weatherCard, clockCard, musicCard, alarmCard, wxArt, playDisc, temp, wlabel, time, date, title, artist, alarm)
    /** هنگام کار: کارت اقدام (مراحل، پیشرفت، توقف) جای چهار کارت */
    val taskBox = android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; visibility = View.GONE; content.add(this, "cards", 14f, 600f, 873f, 1196f) }

    // ───────── میان‌برها
    init {
        listOf(HomeWidgets.Shortcut.MESSAGE to "vl_sc_msg", HomeWidgets.Shortcut.ALARM to "vl_sc_alarm",
            HomeWidgets.Shortcut.MUSIC to "vl_sc_music", HomeWidgets.Shortcut.CALL to "vl_sc_call").forEach { (s, name) ->
            val res = ctx.resources.getIdentifier(name, "drawable", ctx.packageName)
            val lres = ctx.resources.getIdentifier(name + "_label", "drawable", ctx.packageName)
            val icon = clickable(artAt(content, "buttons", res, name), s.fa, { cb.shortcut(s) })
            artAt(content, "buttons", lres, name + "_label").apply { isClickable = true; setOnClickListener { icon.performClick() } }
        }
    }

    // ───────── نوار ورودی: کپسول، میکروفون توخالی، موج زنده، متن
    /** ۲.۲۹.۳: کل کپسول لمس‌پذیر (قبلاً فقط کادر متن x=۴۰۰…۷۹۰؛ موج و لبه‌ها «مرده» بودند). میکروفون و کادر متن رویش‌اند. */
    val capsule = ArtView(ctx, capBmp).apply {
        isClickable = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { focusInput(); cb.capsule() }
        inputLayer.add(this, "input", VeloraSpec.CAP_X, VeloraSpec.CAP_Y, VeloraSpec.CAP_X + capW, VeloraSpec.CAP_Y + capH)
    }
    val wave = WaveBars(ctx, VeloraSpec.WAVE_HEIGHTS, { VeloraSpec.WAVE_BAR * (fit?.us ?: 1f) }, { VeloraSpec.WAVE_GAP * (fit?.us ?: 1f) }).apply {
        colorTop = VeloraLook.color(accent, Color.rgb(255, 226, 140)); colorBottom = VeloraLook.color(accent, Color.rgb(206, 142, 32))
        val r = VeloraSpec.WAVE_RECT
        inputLayer.add(this, "input", r.x0, r.y0, r.x0 + (VeloraSpec.WAVE_HEIGHTS.size - 1) * VeloraSpec.WAVE_GAP + VeloraSpec.WAVE_BAR, r.y1)
    }
    val mic = RingButton(ctx, art(R.drawable.vl_ring), art(R.drawable.vl_glyph_mic), VeloraSpec.MIC_GLYPH / VeloraSpec.MIC_D).apply {
        iconColor = accentColor; contentDescription = "صحبت با ولورا"
        setOnClickListener { if (icon == VeloraIcons.Kind.SEND) cb.send() else cb.mic() }
        UiKit.pressScale(this, 0.92f)
        val ext = 12f
        ringFrac = VeloraSpec.MIC_D / (VeloraSpec.MIC_D + 2 * ext)
        inputLayer.add(this, "input", VeloraSpec.MIC_CX - VeloraSpec.MIC_D / 2 - ext, VeloraSpec.MIC_CY - VeloraSpec.MIC_D / 2 - ext, VeloraSpec.MIC_CX + VeloraSpec.MIC_D / 2 + ext, VeloraSpec.MIC_CY + VeloraSpec.MIC_D / 2 + ext)
    }
    val input = EditText(ctx).apply {
        val t = txt("hint")
        hint = "از ولورا بپرسید..."; typeface = VeloraType.bold(ctx)
        setTextColor(UiKit.c(UiKit.TEXT)); setHintTextColor(t.color)
        background = null; setPadding(0, 0, 0, 0); includeFontPadding = false
        maxLines = 2
        gravity = Gravity.CENTER_VERTICAL or Gravity.RIGHT
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        imeOptions = EditorInfo.IME_ACTION_SEND; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES
        // بعد از inputType (که تک‌خطی و اسکرول افقی را برمی‌گرداند): شکستن خط، با همان دکمه‌ی «ارسال» کیبورد
        setHorizontallyScrolling(false); isHorizontalFadingEdgeEnabled = false; maxLines = 2
        setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { cb.send(); true } else false }
        inputLayer.add(this, "input", 400f, 1488f, t.x + 4, 1584f)
    }
    /**
     * راهنمای «از ولورا بپرسید...» با همان جای‌گذاری جوهری compose (hint خودِ EditText در نمای CI تیره و بالا کشیده می‌شد)؛
     * با تایپ پنهان می‌شود. hint خود EditText برای TalkBack می‌ماند اما بی‌رنگ است.
     */
    val hintText = inkText("hint").also { it.text = "از ولورا بپرسید..."; it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; inputLayer.add(it, "input", textRect(txt("hint"))) }
    init {
        input.setHintTextColor(Color.TRANSPARENT)
        input.setTextColor(android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.TEXT)))
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { hintText.visibility = if (s.isNullOrEmpty()) View.VISIBLE else View.INVISIBLE }
        })
    }

    // ───────── ترتیب لایه‌ها: محتوا (محو می‌شود) ← اُرب و پرده ← نوار ورودی (همیشه زنده)
    init {
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        root.addView(orb, FrameLayout.LayoutParams(-1, -1))
        root.addView(inputLayer, FrameLayout.LayoutParams(-1, -1))
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        orb.onOrbTap = { cb.orbTap() }; orb.onScrimTap = { cb.scrimTap() }
        // ۲.۳۲.۱۲ §30: لمس اُرب/پرده با مدت و اندازه (OrbTouch)
        orb.onOrbGesture = { ms, ptr, major, size -> cb.orbGesture(ms, ptr, major, size, inOrb = true) }
        orb.onScrimGesture = { ptr, major, size -> cb.orbGesture(0L, ptr, major, size, inOrb = false) }
        orb.onProgress = { k ->
            // وضعیت سربرگ در ۱۲۰ms اول محو می‌شود؛ پشت اُرب: عکسِ محوشده‌ی محتوا (۱۲dp) زیر پرده‌ی تیره‌ی ۷۲٪
            val a = (1f - orb.t * VeloraSpec.ORB_ENTER_MS / 120f).coerceIn(0f, 1f)
            statusDot.alpha = a; statusText.alpha = a
            if (k > 0f && orb.backdrop == null) orb.backdrop = blurredSnapshot()
            if (k <= 0f) orb.backdrop = null
            content.importantForAccessibility = if (k > 0.5f) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
        root.post { root.requestApplyInsets() }
        inputText(false)
    }

    /**
     * پشت اُرب: محتوا (بی وضعیت سربرگ، که زیر اُرب می‌رود) در یک‌چهارم اندازه کشیده و با Gaussian تقریبی (سیگما ۶dp) محو می‌شود.
     * همه‌ی نسخه‌های اندروید (RenderEffect فقط ۱۲+ است) و نمای CI یکسان؛ اُرب آن را با آلفای پیشرفت می‌کشد.
     */
    fun blurredSnapshot(): Bitmap? {
        val w = content.width; val h = content.height
        if (w <= 0 || h <= 0) return null
        val q = 4
        val bm = Bitmap.createBitmap(max(1, w / q), max(1, h / q), Bitmap.Config.ARGB_8888)
        val c = Canvas(bm); c.scale(1f / q, 1f / q)
        val sa = statusText.alpha; val da = statusDot.alpha
        statusText.alpha = 0f; statusDot.alpha = 0f
        content.draw(c)
        statusText.alpha = sa; statusDot.alpha = da
        VeloraLook.boxBlur(bm, VeloraSpec.ORB_BLUR_DP / 2f * density / q)
        return bm
    }

    // ───────── داده‌ها
    fun setStatus(label: String, color: Int) { statusText.text = label; statusText.color = color; statusDot.color = if (color == UiKit.c(UiKit.SUCCESS) || color == txt("status").color) VeloraSpec.DOT_COLOR else color }
    fun setBig(t: String, dim: Boolean) { bigText.text = t; bigText.color = if (dim) Color.rgb(140, 131, 113) else txt("big").color }
    fun setSub(t: String) {
        subText.text = t
        val show = t.isNotBlank() && a11yBanner.visibility != View.VISIBLE
        subText.visibility = if (show) View.VISIBLE else View.INVISIBLE
        ruleL.visibility = if (show) View.VISIBLE else View.INVISIBLE; ruleR.visibility = ruleL.visibility
    }
    /** ۲.۳۰.۲: [text] فقط متن بنر عوض می‌شود (خاموش / روشن ولی اجرا نمی‌شود)؛ ظاهر همان */
    fun showA11y(show: Boolean, text: String? = null) {
        if (text != null && a11yBanner.text.toString() != text) a11yBanner.text = text
        a11yBanner.visibility = if (show) View.VISIBLE else View.GONE
        a11yBanner.setTextSize(TypedValue.COMPLEX_UNIT_PX, fit?.text(24f, sd) ?: (13 * sd))
        setSub(subText.text.toString())
    }
    fun setWeather(tempFa: String, label: String, day: Boolean) {
        temp.text = tempFa; wlabel.text = label
        wxArt.set(art(if (day) R.drawable.vl_wx_sun else R.drawable.vl_wx_moon))
    }
    fun setClock(t: String, d: String) { time.text = t; date.text = d }
    fun setMusic(t: String, a: String, playing: Boolean, idle: Boolean) {
        title.text = t; artist.text = a
        title.color = if (idle) Color.rgb(169, 159, 139) else txt("title").color
        playDisc.contentDescription = if (playing) "توقف پخش" else "پخش آهنگ"
        playDisc.alpha = if (playing || idle) 1f else 0.85f
    }
    fun setAlarm(t: String, has: Boolean) { alarm.text = t; alarm.color = if (has) txt("alarm").color else Color.rgb(169, 159, 139) }
    fun setBusy(busy: Boolean) {
        cardViews.forEach { it.visibility = if (busy) View.INVISIBLE else View.VISIBLE }
        taskBox.visibility = if (busy) View.VISIBLE else View.GONE
    }
    fun setRunning(running: Boolean) {
        settingsBtn.visibility = if (running) View.INVISIBLE else View.VISIBLE
        stopBtn.visibility = if (running) View.VISIBLE else View.GONE
    }
    /** متن دارد ← دکمه‌ی ارسال داخل همان حلقه؛ خالی ← میکروفون */
    fun inputText(has: Boolean) {
        mic.icon = if (has) VeloraIcons.Kind.SEND else null
        mic.contentDescription = if (has) "ارسال" else "صحبت با ولورا"
    }
    fun focusInput() {
        input.requestFocus()
        try { ctx.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(input, 0) } catch (_: Throwable) {}
    }

    /** ۲.۲۹.۳: گوی انتخابی کاربر برای اُرب وسط (null = نشان ولورا) */
    fun setOrbArt(b: Bitmap?) { orb.chosen = b }

    fun refreshTextSize() { fit?.let { input.setTextSize(TypedValue.COMPLEX_UNIT_PX, it.text(txt("hint").size, sd)) } }

}
