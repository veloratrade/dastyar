package ir.dastyar.agent

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * صحنه‌ی وسط صفحه.
 *  - بیدار شدن: لوگوی ولورا (velora_logo) با فنر (overshoot) از صفر به وسط صفحه می‌آید، حلقه‌ی نور طلایی محو-به-واضح باز می‌شود،
 *    ذره‌های طلایی پخش می‌شوند و V به گوی تبدیل می‌شود (حدود ۶۰۰ میلی‌ثانیه؛ لرزش و صدای بیدار شدن همان لحظه پخش می‌شوند).
 *    پشت گوی صفحه کمی تاریک (و در اندروید ۱۲+ با blur پنجره کمی محو) می‌شود.
 *  - گوش دادن: نفس کشیدن و موج‌های هم‌زمان با بلندی صدای میکروفون؛ فکر کردن: حلقه و ذره‌های چرخان؛ حرف زدن: تپش با صدای در حال پخش.
 *  - یک گوی واحد با دو اندازه: تپ روی گوی بزرگ ← کوچک شدن و رفتن به جای گوی کوچک (فنری، ~۳۶۰ms، هاله و تاریکی محو می‌شوند)؛
 *    تپ روی گوی کوچک ← برگشت به بزرگ. کار در اپ‌ها هم خودکار گوی را کوچک می‌کند (مگر کاربر خودش بزرگش کرده باشد).
 *  - گوی کوچک کشیدنی است: پرتاب و چسبیدن نرم به نزدیک‌ترین لبه‌ی چپ/راست داخل حاشیه‌ی امن؛ جایش در Prefs می‌ماند.
 *  - لمس طولانی (هر دو اندازه) = توقف کار: V ← فشرده شدن ← محو شدن.
 *
 * لمس: پنجره‌ی تاریکی و پنجره‌ی جلوه‌ها FLAG_NOT_TOUCHABLE هستند و هر لمسی از آن‌ها عبور می‌کند؛ فقط پنجره‌ی کوچکِ خود گوی لمس می‌شود.
 * «حذف انیمیشن‌ها» در تنظیمات اندروید (ANIMATOR_DURATION_SCALE = 0): همه‌چیز فوری، بدون حرکت.
 */
class OrbStage(
    private val ctx: Context,
    private val prefs: Prefs,
    private val raiseCard: () -> Unit,
    /** گوی بیکار است (نه گفت‌وگو، نه کار): تپ = «صحبت با ولورا» (موزیک آرام و گوش دادن) */
    private val idle: () -> Boolean = { false },
    private val onTalk: () -> Unit = {},
    private val onStop: () -> Unit
) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private val orbSize get() = dp(132)
    private val miniSize get() = dp(60)
    private val fxSize get() = dp(300)
    private val edgeMargin get() = dp(8)
    /** 2.21: گوی از پایین بالا می‌آید و بالای حباب زیرنویس (کارت پایین) می‌نشیند. */
    private val bottomLift get() = dp(250)
    /** فاصله‌ی بالا آمدن گوی هنگام ورود */
    private val rise get() = dp(220)

    private var scrim: View? = null
    private var orbRoot: FrameLayout? = null
    private var fx: StageFx? = null
    private var orbLp: WindowManager.LayoutParams? = null
    private var fxLp: WindowManager.LayoutParams? = null
    lateinit var orb: OrbView
        private set
    var visible = false
        private set
    /** اندازه‌ی فعلی گوی */
    var size = OrbGesture.Size.BIG
        private set
    /** کاربر خودش گوی را بزرگ کرده: کار در اپ‌ها دوباره خودکار کوچکش نمی‌کند */
    private var pinnedBig = false
    private var exiting = false
    private var loop: ValueAnimator? = null
    private var running: Animator? = null

    private fun reducedMotion(): Boolean = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) { false }

    private fun screen(): Pair<Int, Int> = try {
        if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else android.util.DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
    } catch (_: Exception) { ctx.resources.displayMetrics.let { it.widthPixels to it.heightPixels } }

    /** حاشیه‌ی امن: چپ، بالا، راست، پایین */
    private fun insets(): IntArray = try {
        if (Build.VERSION.SDK_INT >= 30) wm.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            .let { intArrayOf(it.left, it.top, it.right, it.bottom) }
        else intArrayOf(0, dp(24), 0, dp(48))
    } catch (_: Exception) { intArrayOf(0, dp(24), 0, dp(48)) }

    private fun bigCenter(): Pair<Float, Float> {
        val (w, h) = screen(); val ins = insets()
        return w / 2f to (h - ins[3] - bottomLift).toFloat().coerceAtLeast(h * 0.35f)
    }

    /** مرکز گوی کوچک از جای ذخیره‌شده (پیش‌فرض: لبه‌ی راست، بالای کارت پایین) */
    private fun miniCenter(): Pair<Float, Float> {
        val (w, h) = screen(); val ins = insets()
        val x = OrbGesture.edgeX(prefs.orbMiniSide == 0, w, miniSize, ins[0], ins[2], edgeMargin)
        val y = OrbGesture.clampY(prefs.orbMiniY.takeIf { it >= 0 } ?: (h - dp(230)), miniSize, h, ins[1], ins[3], edgeMargin)
        return x + miniSize / 2f to y + miniSize / 2f
    }

    private fun lp(size: Int, touchable: Boolean, cx: Float, cy: Float) = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START; x = (cx - size / 2f).toInt(); y = (cy - size / 2f).toInt() }

    /** جابه‌جایی/تغییر اندازه‌ی پنجره‌ی گوی با مرکز (cx, cy) */
    private fun placeOrb(size: Int, cx: Float, cy: Float) {
        val r = orbRoot ?: return; val p = orbLp ?: return
        p.width = size; p.height = size
        p.x = (cx - size / 2f).toInt(); p.y = (cy - size / 2f).toInt()
        try { wm.updateViewLayout(r, p) } catch (_: Exception) {}
    }

    private fun setOrbViewSize(size: Int) {
        if (!::orb.isInitialized) return
        orb.layoutParams = FrameLayout.LayoutParams(size, size)
    }

    /** تاریکی تمام‌صفحه پشت گوی؛ هیچ لمسی نمی‌گیرد. اندروید ۱۲+ و اگر گوشی اجازه دهد: blur پنجره‌های پشت. */
    private fun addScrim() {
        if (scrim != null) return
        // تاریکی نرم فقط پایین صفحه (بالای صفحه و اپ زیرش دیده می‌ماند)
        val v = FrameLayout(ctx).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.parseColor("#99000000"), Color.parseColor("#E6000000")))
            alpha = 0f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        // ۲.۲۶ (#8): نور طلایی لبه‌ی صفحه هنگام گوش دادن (روی هر برنامه‌ای)
        val g = EdgeGlowView(ctx)
        v.addView(g, FrameLayout.LayoutParams(-1, -1))
        edge = g
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        try { wm.addView(v, p); scrim = v } catch (_: Exception) {}
    }

    private var edge: EdgeGlowView? = null

    private fun glowState(): String = if (!::orb.isInitialized) "idle" else when (orb.mode) {
        OrbView.Mode.LISTENING -> "listening"
        OrbView.Mode.THINKING -> "thinking"
        else -> "idle"
    }

    private fun removeScrim(animated: Boolean) {
        val v = scrim ?: return
        scrim = null; edge = null
        if (!animated || reducedMotion()) { try { wm.removeView(v) } catch (_: Exception) {}; return }
        v.animate().alpha(0f).setDuration(220).withEndAction { try { wm.removeView(v) } catch (_: Exception) {} }.start()
    }

    /** پنجره‌ها: جلوه‌ها در وسط، گوی در [startSize] با مرکز (cx, cy). big = با تاریکی. */
    private fun build(big: Boolean, startSize: Int, cx: Float, cy: Float): Boolean {
        if (orbRoot != null) return true
        return try {
            if (big) addScrim()
            val (bx, by) = bigCenter()
            val f = StageFx(ctx).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            if (!big) { f.alpha = 0f; f.visibility = View.INVISIBLE }
            val fp = lp(fxSize, touchable = false, cx = bx, cy = by)
            wm.addView(f, fp)
            fx = f; fxLp = fp
            val r = FrameLayout(ctx)
            orb = OrbView(ctx).apply {
                brand = true
                contentDescription = "ولورا؛ تپ برای کوچک/بزرگ کردن، لمس طولانی برای توقف"
                isClickable = true; isLongClickable = true
                setOnClickListener { toggle() }
                setOnLongClickListener { if (!exiting) exit(); true }
                setOnTouchListener(OrbTouch())
            }
            r.addView(orb, FrameLayout.LayoutParams(startSize, startSize))
            val op = lp(startSize, touchable = true, cx = cx, cy = cy)
            wm.addView(r, op)
            orbRoot = r; orbLp = op
            // حباب زیرنویس پایین باید بالای تاریکی بماند
            raiseCard()
            true
        } catch (_: Exception) { removeWindows(); false }
    }

    /** ترتیب پنجره‌ها: تاریکی ← جلوه‌ها ← گوی ← کارت */
    private fun restack() {
        listOfNotNull(fx to fxLp, orbRoot to orbLp).forEach { (v, p) ->
            if (v != null && p != null) try { wm.removeViewImmediate(v); wm.addView(v, p) } catch (_: Exception) {}
        }
        raiseCard()
    }

    private fun removeWindows() {
        loop?.cancel(); loop = null
        running?.cancel(); running = null
        orbRoot?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        fx?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        removeScrim(animated = false)
        orbRoot = null; fx = null; orbLp = null; fxLp = null
        visible = false; exiting = false; pinnedBig = false; size = OrbGesture.Size.BIG
    }

    private fun play(a: ValueAnimator, end: () -> Unit = {}) {
        running?.cancel()
        val views = listOfNotNull(orbRoot, fx)
        views.forEach { it.setLayerType(View.LAYER_TYPE_HARDWARE, null) }
        a.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                views.forEach { it.setLayerType(View.LAYER_TYPE_NONE, null) }
                if (running === a) running = null
                if (!cancelled) end()
            }
        })
        running = a
        a.start()
    }

    /** ورود به وسط صفحه. burst = بیدار شدن تازه (V + ذره‌ها)؛ بدون آن فقط ورود نرم (نوبت بعدی گفت‌وگو). */
    fun enter(burst: Boolean) {
        if (exiting) return
        pinnedBig = false
        if (visible && size == OrbGesture.Size.MINI) { orb.mode = OrbView.Mode.LISTENING; expand(); return }
        if (visible) { orb.mode = OrbView.Mode.LISTENING; if (scrim == null) { addScrim(); restack(); scrim?.alpha = SCRIM_A }; return }
        val (bx, by) = bigCenter()
        if (!build(big = true, startSize = orbSize, cx = bx, cy = by)) return
        visible = true; size = OrbGesture.Size.BIG
        orb.mode = OrbView.Mode.LISTENING
        val o = orbRoot!!; val f = fx!!; val sc = scrim
        if (reducedMotion()) {
            o.scaleX = 1f; o.scaleY = 1f; o.alpha = 1f; o.translationY = 0f; orb.vMorph = 0f
            f.enter = 1f; f.burst = 0f; f.ripple = 0f; f.alpha = 1f
            sc?.alpha = SCRIM_A
            startLoop()
            return
        }
        o.scaleX = 0.35f; o.scaleY = 0.35f; o.alpha = 0f; o.translationY = 0f
        placeOrb(orbSize, bx, by + rise)
        orb.vMorph = if (burst) 1f else 0f
        f.enter = 0f; f.burst = 0f; f.ripple = 0f; f.alpha = 1f; f.seed = System.nanoTime()
        val spring = OvershootInterpolator(2.2f)
        val dec = DecelerateInterpolator(1.6f)
        val total = if (burst) 620L else 420L
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = total; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                val ms = (v.animatedValue as Float) * total
                val s = spring.getInterpolation((ms / 440f).coerceAtMost(1f))
                o.scaleX = s; o.scaleY = s
                // از پایین صفحه بالا می‌آید
                placeOrb(orbSize, bx, by + rise * (1f - dec.getInterpolation((ms / 460f).coerceAtMost(1f))))
                o.alpha = (ms / 140f).coerceAtMost(1f)
                f.enter = dec.getInterpolation((ms / 520f).coerceAtMost(1f))
                sc?.alpha = SCRIM_A * (ms / 300f).coerceAtMost(1f)
                if (burst) {
                    f.burst = (ms / 560f).coerceAtMost(0.999f)
                    // لوگوی ولورا تا ۴۰۰ms، بعد نرم به گوی تبدیل می‌شود
                    orb.vMorph = if (ms < 400f) 1f else 1f - dec.getInterpolation(((ms - 400f) / 220f).coerceAtMost(1f))
                }
                f.invalidate()
            }
        }) { placeOrb(orbSize, bx, by); orb.vMorph = 0f; f.burst = 0f; startLoop() }
    }

    /** گوی کوچک بدون گذر از حالت بزرگ (کار تایپی، جواب، سؤال) */
    fun showMini(mode: OrbView.Mode) {
        if (visible || exiting) { setMode(mode); return }
        val (mx, my) = miniCenter()
        if (!build(big = false, startSize = miniSize, cx = mx, cy = my)) return
        visible = true; size = OrbGesture.Size.MINI
        orb.mode = mode
        val o = orbRoot!!
        if (reducedMotion()) { o.scaleX = 1f; o.scaleY = 1f; o.alpha = 1f; startLoop(); return }
        o.scaleX = 0f; o.scaleY = 0f; o.alpha = 0f
        val spring = OvershootInterpolator(1.6f)
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 300; interpolator = LinearInterpolator()
            addUpdateListener { v -> val q = v.animatedValue as Float; val s = spring.getInterpolation(q); o.scaleX = s; o.scaleY = s; o.alpha = (q * 3f).coerceAtMost(1f) }
        }) { startLoop() }
    }

    /** تپ: بزرگ ↔ کوچک */
    fun toggle() {
        if (!visible || exiting) return
        if (idle()) { onTalk(); return }
        if (OrbGesture.toggle(size) == OrbGesture.Size.MINI) collapse() else { pinnedBig = true; expand() }
    }

    private fun lerp(a: Float, b: Float, q: Float) = a + (b - a) * q

    /** بزرگ ← کوچک: کوچک شدن و رفتن به جای گوی کوچک؛ هاله و تاریکی محو می‌شوند. */
    private fun collapse() {
        if (!visible || exiting || size == OrbGesture.Size.MINI) return
        val o = orbRoot ?: return; val f = fx ?: return
        loop?.cancel(); loop = null
        size = OrbGesture.Size.MINI
        removeScrim(animated = true)
        val (bx, by) = bigCenter(); val (mx, my) = miniCenter()
        val ratio = miniSize.toFloat() / orbSize
        fun done() {
            o.scaleX = 1f; o.scaleY = 1f; o.alpha = 1f
            setOrbViewSize(miniSize); placeOrb(miniSize, mx, my)
            f.alpha = 0f; f.visibility = View.INVISIBLE
            startLoop()
        }
        if (reducedMotion()) { done(); return }
        val spring = OvershootInterpolator(1.4f)
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MORPH_MS; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                val p = v.animatedValue as Float
                val q = spring.getInterpolation(p)
                placeOrb(orbSize, lerp(bx, mx, q), lerp(by, my, q))
                val s = lerp(1f, ratio, q); o.scaleX = s; o.scaleY = s
                f.alpha = (1f - p * 1.6f).coerceAtLeast(0f); f.invalidate()
            }
        }) { done() }
    }

    /** کوچک ← بزرگ: رشد و برگشت به وسط؛ هاله و تاریکی برمی‌گردند. */
    private fun expand() {
        if (!visible || exiting || size == OrbGesture.Size.BIG) return
        val o = orbRoot ?: return; val f = fx ?: return
        loop?.cancel(); loop = null
        size = OrbGesture.Size.BIG
        val (bx, by) = bigCenter()
        val p0 = orbLp
        val mx = (p0?.x ?: 0) + miniSize / 2f; val my = (p0?.y ?: 0) + miniSize / 2f
        val ratio = miniSize.toFloat() / orbSize
        addScrim()
        setOrbViewSize(orbSize)
        o.scaleX = ratio; o.scaleY = ratio
        placeOrb(orbSize, mx, my)
        restack()
        f.visibility = View.VISIBLE; f.enter = 1f; f.burst = 0f; f.ripple = 0f
        val sc = scrim
        fun done() { o.scaleX = 1f; o.scaleY = 1f; placeOrb(orbSize, bx, by); f.alpha = 1f; sc?.alpha = SCRIM_A; startLoop() }
        if (reducedMotion()) { done(); return }
        f.alpha = 0f; sc?.alpha = 0f
        val spring = OvershootInterpolator(1.4f)
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MORPH_MS; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                val p = v.animatedValue as Float
                val q = spring.getInterpolation(p)
                placeOrb(orbSize, lerp(mx, bx, q), lerp(my, by, q))
                val s = lerp(ratio, 1f, q); o.scaleX = s; o.scaleY = s
                f.alpha = p; sc?.alpha = SCRIM_A * p; f.invalidate()
            }
        }) { done() }
    }

    /** حلقه‌ی دائمی تا وقتی گوی دیده می‌شود: نفس کشیدن (گوش دادن) و موج‌های صدا در جلوه‌ها. */
    private fun startLoop() {
        loop?.cancel()
        if (reducedMotion() || !visible) return
        val o = orbRoot ?: return
        loop = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                if (running != null) return@addUpdateListener
                edge?.set(glowState(), orb.level)
                val p = v.animatedValue as Float
                val b = (sin(p * 2 * Math.PI) * 0.5 + 0.5).toFloat()
                val s = if (orb.mode == OrbView.Mode.LISTENING) 1f + 0.035f * b else 1f
                o.scaleX = s; o.scaleY = s
                val lv = when (orb.mode) {
                    OrbView.Mode.LISTENING -> orb.level
                    OrbView.Mode.SPEAKING -> OutputLevel.current().coerceAtLeast(0f)
                    else -> 0f
                }
                if (size == OrbGesture.Size.BIG) fx?.let { it.breath = b; it.tick(lv, orb.mode == OrbView.Mode.THINKING); it.invalidate() }
            }
            start()
        }
    }

    /** لمس طولانی = توقف: تیک لرزشی + لوگوی ولورا ← فشرده شدن ← فرو رفتن با موج حلقه و محو شدن. */
    fun exit() {
        if (exiting) return
        if (!visible) { onStop(); return }
        exiting = true
        loop?.cancel(); loop = null
        Sounds.tick(ctx)
        onStop()
        val o = orbRoot; val f = fx; val sc = scrim
        if (o == null || f == null || reducedMotion()) { removeWindows(); return }
        val big = size == OrbGesture.Size.BIG
        val acc = AccelerateInterpolator(1.8f)
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                val ms = (v.animatedValue as Float) * 420f
                orb.vMorph = (ms / 110f).coerceAtMost(1f)
                when {
                    ms < 110f -> { o.scaleX = 1f; o.scaleY = 1f }
                    ms < 190f -> { val q = (ms - 110f) / 80f; o.scaleX = 1f + 0.14f * q; o.scaleY = 1f - 0.16f * q }
                    else -> {
                        val q = acc.getInterpolation(((ms - 190f) / 230f).coerceAtMost(1f))
                        o.scaleX = 1.14f * (1f - q); o.scaleY = 0.84f * (1f - q); o.alpha = 1f - q
                    }
                }
                if (big) {
                    val p = ms / 420f
                    f.ripple = ((ms - 150f) / 270f).coerceIn(0f, 1f); f.enter = 1f - p; f.burst = 0f
                    f.alpha = 1f - p * p
                    sc?.alpha = SCRIM_A * (1f - p)
                    f.invalidate()
                }
            }
        }) { removeWindows() }
    }

    /** کار در اپ‌ها شروع شد: تاریکی برداشته و گوی کوچک می‌شود (اگر کاربر خودش بزرگش نکرده باشد). */
    fun dock() {
        if (!visible || exiting || pinnedBig) return
        orb.mode = OrbView.Mode.WORKING
        collapse()
    }

    /** بستن آرام (پایان گفت‌وگو از جای دیگر). */
    fun hide() {
        if (!visible || exiting) return
        val o = orbRoot; val f = fx; val sc = scrim
        if (o == null || f == null || reducedMotion()) { removeWindows(); return }
        exiting = true
        loop?.cancel(); loop = null
        val fxOn = size == OrbGesture.Size.BIG
        play(ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 240
            addUpdateListener { v -> val a = v.animatedValue as Float; o.alpha = a; if (fxOn) f.alpha = a; sc?.alpha = SCRIM_A * a; o.scaleX = 0.8f + 0.2f * a; o.scaleY = 0.8f + 0.2f * a }
        }) { removeWindows() }
    }

    fun setMode(m: OrbView.Mode) { if (visible && !exiting && orbRoot != null) { orb.mode = m; edge?.set(glowState(), orb.level) } }
    fun setLevel(l: Float) { if (visible && orbRoot != null) { orb.level = l; edge?.set(glowState(), l) } }

    /** برای اسکرین‌شات: گوی و جلوه‌ها موقتاً نامرئی؛ تاریکی کلاً برداشته می‌شود (ولورا در حال دیدن/کار روی صفحه است). */
    fun setShown(show: Boolean) {
        if (!show) removeScrim(animated = false)
        orbRoot?.visibility = if (show) View.VISIBLE else View.INVISIBLE
        fx?.visibility = if (show && size == OrbGesture.Size.BIG) View.VISIBLE else View.INVISIBLE
    }

    fun destroy() = removeWindows()

    /** چسبیدن نرم گوی کوچک به لبه (با پرتاب) و ذخیره‌ی جا */
    private fun snapToEdge(vx: Float, vy: Float) {
        val p = orbLp ?: return
        val (w, h) = screen(); val ins = insets()
        val left = OrbGesture.snapLeft(p.x + miniSize / 2f, vx, w)
        val tx = OrbGesture.edgeX(left, w, miniSize, ins[0], ins[2], edgeMargin)
        val ty = OrbGesture.flingY(p.y, vy, miniSize, h, ins[1], ins[3], edgeMargin)
        prefs.orbMiniSide = if (left) 0 else 1
        prefs.orbMiniY = ty
        val sx = p.x; val sy = p.y
        if (reducedMotion()) { placeOrb(miniSize, tx + miniSize / 2f, ty + miniSize / 2f); return }
        val spring = OvershootInterpolator(0.9f)
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                val q = spring.getInterpolation(v.animatedValue as Float)
                placeOrb(miniSize, lerp(sx.toFloat(), tx.toFloat(), q) + miniSize / 2f, lerp(sy.toFloat(), ty.toFloat(), q) + miniSize / 2f)
            }
        })
    }

    /** تپ / کشیدن / لمس طولانی با touch slop؛ بعد از کشیدن هیچ تپی ثبت نمی‌شود. */
    private inner class OrbTouch : View.OnTouchListener {
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        private var downX = 0f; private var downY = 0f
        private var startX = 0; private var startY = 0
        private var moved = false; private var longFired = false
        private var vt: VelocityTracker? = null
        private var target: View? = null
        private val longPress = Runnable { if (!moved) { longFired = true; target?.performLongClick() } }

        private fun track(e: MotionEvent) {
            val c = MotionEvent.obtain(e); c.setLocation(e.rawX, e.rawY); vt?.addMovement(c); c.recycle()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (exiting) return true
            val mini = size == OrbGesture.Size.MINI
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (running != null && mini) running?.cancel()
                    downX = e.rawX; downY = e.rawY
                    startX = orbLp?.x ?: 0; startY = orbLp?.y ?: 0
                    moved = false; longFired = false; target = v
                    vt?.recycle(); vt = VelocityTracker.obtain(); track(e)
                    v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    track(e)
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!moved && !longFired && OrbGesture.beyondSlop(dx, dy, slop)) { moved = true; v.removeCallbacks(longPress) }
                    if (moved && mini && !longFired) {
                        val p = orbLp
                        if (p != null) placeOrb(miniSize, startX + dx + miniSize / 2f, startY + dy + miniSize / 2f)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    track(e)
                    v.removeCallbacks(longPress)
                    when (OrbGesture.decide(moved, longFired, mini)) {
                        OrbGesture.Action.TAP -> v.performClick()
                        OrbGesture.Action.DRAG -> {
                            vt?.computeCurrentVelocity(1000)
                            snapToEdge(vt?.xVelocity ?: 0f, vt?.yVelocity ?: 0f)
                        }
                        else -> {}
                    }
                    vt?.recycle(); vt = null
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(longPress)
                    if (moved && mini) snapToEdge(0f, 0f)
                    vt?.recycle(); vt = null
                }
            }
            return true
        }
    }

    companion object {
        /** مدت تبدیل بزرگ ↔ کوچک */
        const val MORPH_MS = 360L
        /** شفافیت لایه‌ی تاریکی (گرادیان پایین صفحه) */
        const val SCRIM_A = 1f
    }

    /** جلوه‌ها: هاله و حلقه‌ی طلایی، ذره‌ها، موج‌های صدا و موج خروج. هیچ لمسی نمی‌گیرد. */
    private class StageFx(context: Context) : View(context) {
        var enter = 0f; var burst = 0f; var ripple = 0f; var breath = 0f; var seed = 1L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val gold = Color.parseColor("#D4AF37")
        private val goldLight = Color.parseColor("#F5D27A")
        /** موج‌های صدا: (زمان شروع، قدرت) */
        private val waves = ArrayDeque<Pair<Long, Float>>()
        private var lastWave = 0L
        private var thinking = false

        private fun withAlpha(c: Int, a: Float) = (c and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

        /** سطح صدا (میکروفون یا خروجی): موج تازه وقتی صدا بلند است. */
        fun tick(level: Float, thinking: Boolean) {
            this.thinking = thinking
            val now = android.os.SystemClock.uptimeMillis()
            if (level > 0.3f && now - lastWave > 200) { waves.addLast(now to level); lastWave = now }
            while (waves.isNotEmpty() && now - waves.first().first > 1100) waves.removeFirst()
        }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val maxR = min(width, height) / 2f
            val orbR = maxR * 0.317f   // شعاع گوی رسم‌شده (۱۳۲dp × ۰٫۷۲ ÷ ۲) نسبت به نیم‌پهنای ۳۰۰dp
            // هاله‌ی نرم (محو به واضح، مثل blur-in)
            if (enter > 0f) {
                val gr = orbR * (1.05f + 0.55f * enter + 0.06f * breath)
                p.shader = RadialGradient(cx, cy, gr, intArrayOf(withAlpha(gold, 0.32f * enter), withAlpha(gold, 0.10f * enter), Color.TRANSPARENT),
                    floatArrayOf(0.45f, 0.75f, 1f), Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, gr, p); p.shader = null
                // حلقه‌ی نور: از پهن و کم‌رنگ به نازک و واضح
                val rr = orbR * (0.9f + 0.32f * enter + 0.04f * breath)
                stroke.strokeWidth = orbR * (0.22f - 0.17f * enter)
                stroke.color = withAlpha(goldLight, (0.15f + 0.55f * enter) * (if (thinking) 0.5f else 1f))
                c.drawCircle(cx, cy, rr, stroke)
            }
            // موج‌های صدا
            val now = android.os.SystemClock.uptimeMillis()
            for ((t0, s) in waves) {
                val q = ((now - t0) / 1100f).coerceIn(0f, 1f)
                stroke.strokeWidth = orbR * 0.05f * (1f - q)
                stroke.color = withAlpha(goldLight, 0.6f * s * (1f - q) * enter.coerceAtLeast(0.3f))
                c.drawCircle(cx, cy, orbR * (1.1f + 1.6f * q), stroke)
            }
            // ذره‌های طلایی
            if (burst in 0.01f..0.999f) {
                val rnd = java.util.Random(seed)
                val n = 22
                for (i in 0 until n) {
                    val ang = (i.toFloat() / n) * 6.2832f + rnd.nextFloat() * 0.5f
                    val speed = 0.55f + rnd.nextFloat() * 0.45f
                    val e = 1f - (1f - burst) * (1f - burst)
                    val d = orbR * 0.8f + (maxR - orbR * 0.8f) * e * speed
                    val size = (1.6f + rnd.nextFloat() * 2.4f) * resources.displayMetrics.density * (1f - burst * 0.5f)
                    p.color = withAlpha(if (i % 3 == 0) goldLight else gold, (1f - burst) * 0.95f)
                    c.drawCircle(cx + cos(ang) * d, cy + sin(ang) * d, size, p)
                }
            }
            // موج خروج
            if (ripple > 0f) {
                val rr = orbR * (0.8f + 1.6f * ripple)
                stroke.strokeWidth = orbR * 0.09f * (1f - ripple)
                stroke.color = withAlpha(goldLight, 0.85f * (1f - ripple))
                c.drawCircle(cx, cy, rr, stroke)
            }
        }
    }
}
