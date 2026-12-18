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
 * صحنه‌ی وسط صفحه (2.15).
 *  - بیدار شدن: گوی به شکل «V» طلایی لوگو با فنر (overshoot) از صفر به وسط صفحه می‌آید، حلقه‌ی نور طلایی محو-به-واضح باز می‌شود،
 *    ذره‌های طلایی پخش می‌شوند و V به گوی تبدیل می‌شود (حدود ۶۰۰ میلی‌ثانیه؛ لرزش و صدای بیدار شدن همان لحظه پخش می‌شوند).
 *    پشت گوی صفحه کمی تاریک (و در اندروید ۱۲+ با blur پنجره کمی محو) می‌شود.
 *  - گوش دادن: نفس کشیدن و موج‌های هم‌زمان با بلندی صدای میکروفون؛ فکر کردن: حلقه و ذره‌های چرخان؛ حرف زدن: تپش با صدای در حال پخش.
 *  - کار در اپ‌ها: گوی کوچک می‌شود و به سمت کارت پایین کنار می‌رود و تاریکی پشت صفحه برداشته می‌شود تا صفحه‌ی در حال کار پوشیده نشود.
 *  - تپ روی گوی: تیک لرزشی + تبدیل به V ← فشرده شدن ← فرو رفتن با موج حلقه و محو شدن (حدود ۴۰۰ میلی‌ثانیه)؛ گفت‌وگو همان لحظه بسته می‌شود.
 *
 * لمس: پنجره‌ی تاریکی و پنجره‌ی جلوه‌ها FLAG_NOT_TOUCHABLE هستند و هر لمسی از آن‌ها عبور می‌کند؛ فقط پنجره‌ی کوچکِ خود گوی لمس می‌شود.
 * «حذف انیمیشن‌ها» در تنظیمات اندروید (ANIMATOR_DURATION_SCALE = 0): همه‌چیز فوری، بدون حرکت.
 */
class OrbStage(private val ctx: Context, private val raiseCard: () -> Unit, private val onTap: () -> Unit) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private val orbSize get() = dp(132)
    private val fxSize get() = dp(300)
    /** کمی بالاتر از وسط تا با کارت و ✕ پایین صفحه هم‌پوشانی نداشته باشد. */
    private val yOffset get() = -dp(48)

    private var scrim: View? = null
    private var orbRoot: FrameLayout? = null
    private var fx: StageFx? = null
    lateinit var orb: OrbView
        private set
    var visible = false
        private set
    private var exiting = false
    private var loop: ValueAnimator? = null
    private var running: Animator? = null

    private fun reducedMotion(): Boolean = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) { false }

    private fun lp(size: Int, touchable: Boolean) = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or (if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.CENTER; y = yOffset }

    /** تاریکی تمام‌صفحه پشت گوی؛ هیچ لمسی نمی‌گیرد. اندروید ۱۲+ و اگر گوشی اجازه دهد: blur پنجره‌های پشت. */
    private fun addScrim() {
        if (scrim != null) return
        val v = View(ctx).apply { setBackgroundColor(Color.BLACK); alpha = 0f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        if (Build.VERSION.SDK_INT >= 31) try {
            if (wm.isCrossWindowBlurEnabled) { p.flags = p.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND; p.blurBehindRadius = dp(10) }
        } catch (_: Throwable) {}
        try { wm.addView(v, p); scrim = v } catch (_: Exception) {}
    }

    private fun removeScrim(animated: Boolean) {
        val v = scrim ?: return
        scrim = null
        if (!animated || reducedMotion()) { try { wm.removeView(v) } catch (_: Exception) {}; return }
        v.animate().alpha(0f).setDuration(220).withEndAction { try { wm.removeView(v) } catch (_: Exception) {} }.start()
    }

    private fun build(): Boolean {
        if (orbRoot != null) return true
        return try {
            addScrim()
            val f = StageFx(ctx).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
            wm.addView(f, lp(fxSize, touchable = false))
            fx = f
            val r = FrameLayout(ctx)
            orb = OrbView(ctx).apply {
                brand = true
                contentDescription = "ولورا؛ برای بستن گفت‌وگو بزنید"
                isClickable = true
                setOnClickListener { if (!exiting) exit() }
            }
            r.addView(orb, FrameLayout.LayoutParams(orbSize, orbSize))
            wm.addView(r, lp(orbSize, touchable = true))
            orbRoot = r
            // کارت پایین (متن و ✕) باید بالای تاریکی بماند
            raiseCard()
            true
        } catch (_: Exception) { removeWindows(); false }
    }

    private fun removeWindows() {
        loop?.cancel(); loop = null
        running?.cancel(); running = null
        orbRoot?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        fx?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        removeScrim(animated = false)
        orbRoot = null; fx = null; visible = false; exiting = false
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
        if (visible) { orb.mode = OrbView.Mode.LISTENING; if (scrim == null) { addScrim(); raiseCard(); scrim?.alpha = 0.45f }; return }
        if (!build()) return
        visible = true
        orb.mode = OrbView.Mode.LISTENING
        val o = orbRoot!!; val f = fx!!; val sc = scrim
        if (reducedMotion()) {
            o.scaleX = 1f; o.scaleY = 1f; o.alpha = 1f; o.translationY = 0f; orb.vMorph = 0f
            f.enter = 1f; f.burst = 0f; f.ripple = 0f; f.alpha = 1f
            sc?.alpha = 0.45f
            startLoop()
            return
        }
        o.scaleX = 0f; o.scaleY = 0f; o.alpha = 0f; o.translationY = 0f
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
                o.alpha = (ms / 140f).coerceAtMost(1f)
                f.enter = dec.getInterpolation((ms / 520f).coerceAtMost(1f))
                sc?.alpha = 0.45f * (ms / 300f).coerceAtMost(1f)
                if (burst) {
                    f.burst = (ms / 560f).coerceAtMost(0.999f)
                    // «V» لوگو تا ۴۰۰ms، بعد نرم به گوی تبدیل می‌شود
                    orb.vMorph = if (ms < 400f) 1f else 1f - dec.getInterpolation(((ms - 400f) / 220f).coerceAtMost(1f))
                }
                f.invalidate()
            }
        }) { orb.vMorph = 0f; f.burst = 0f; startLoop() }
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
                val p = v.animatedValue as Float
                val b = (sin(p * 2 * Math.PI) * 0.5 + 0.5).toFloat()
                val s = if (orb.mode == OrbView.Mode.LISTENING) 1f + 0.035f * b else 1f
                o.scaleX = s; o.scaleY = s
                val lv = when (orb.mode) {
                    OrbView.Mode.LISTENING -> orb.level
                    OrbView.Mode.SPEAKING -> OutputLevel.current().coerceAtLeast(0f)
                    else -> 0f
                }
                fx?.let { it.breath = b; it.tick(lv, orb.mode == OrbView.Mode.THINKING); it.invalidate() }
            }
            start()
        }
    }

    /** خروج با تپ: تیک لرزشی + «V» ← فشرده شدن ← فرو رفتن با موج حلقه و محو شدن. گفت‌وگو همان لحظه بسته می‌شود تا صدای پایان هم‌زمان باشد. */
    fun exit() {
        if (exiting) return
        if (!visible) { onTap(); return }
        exiting = true
        loop?.cancel(); loop = null
        Sounds.tick(ctx)
        onTap()
        val o = orbRoot; val f = fx; val sc = scrim
        if (o == null || f == null || reducedMotion()) { removeWindows(); return }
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
                val p = ms / 420f
                f.ripple = ((ms - 150f) / 270f).coerceIn(0f, 1f); f.enter = 1f - p; f.burst = 0f
                f.alpha = 1f - p * p
                sc?.alpha = 0.45f * (1f - p)
                f.invalidate()
            }
        }) { removeWindows() }
    }

    /** ولورا شروع به کار در اپ‌ها کرد: تاریکی برداشته شود، گوی کوچک شود و به سمت کارت پایین کنار برود. */
    fun dock() {
        if (!visible || exiting) return
        loop?.cancel(); loop = null
        removeScrim(animated = true)
        val o = orbRoot; val f = fx
        if (o == null || f == null || reducedMotion()) { removeWindows(); return }
        exiting = true
        val dy = ctx.resources.displayMetrics.heightPixels / 2f
        val acc = AccelerateInterpolator(1.4f)
        orb.mode = OrbView.Mode.WORKING
        play(ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320; interpolator = LinearInterpolator()
            addUpdateListener { v ->
                val q = acc.getInterpolation(v.animatedValue as Float)
                o.scaleX = 1f - 0.7f * q; o.scaleY = 1f - 0.7f * q
                o.translationY = dy * q; o.alpha = 1f - q
                f.alpha = 1f - q; f.invalidate()
            }
        }) { removeWindows() }
    }

    /** بستن آرام (پایان گفت‌وگو از جای دیگر). */
    fun hide() {
        if (!visible || exiting) return
        val o = orbRoot; val f = fx; val sc = scrim
        if (o == null || f == null || reducedMotion()) { removeWindows(); return }
        exiting = true
        loop?.cancel(); loop = null
        play(ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 240
            addUpdateListener { v -> val a = v.animatedValue as Float; o.alpha = a; f.alpha = a; sc?.alpha = 0.45f * a; o.scaleX = 0.8f + 0.2f * a; o.scaleY = 0.8f + 0.2f * a }
        }) { removeWindows() }
    }

    fun setMode(m: OrbView.Mode) { if (visible && !exiting && orbRoot != null) orb.mode = m }
    fun setLevel(l: Float) { if (visible && orbRoot != null) orb.level = l }

    /** برای اسکرین‌شات: گوی و جلوه‌ها موقتاً نامرئی؛ تاریکی کلاً برداشته می‌شود (ولورا در حال دیدن/کار روی صفحه است). */
    fun setShown(show: Boolean) {
        if (!show) removeScrim(animated = false)
        orbRoot?.visibility = if (show) View.VISIBLE else View.INVISIBLE
        fx?.visibility = if (show) View.VISIBLE else View.INVISIBLE
    }

    fun destroy() = removeWindows()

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
