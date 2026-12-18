package ir.dastyar.agent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat

/** ابزارهای طراحی (2.15: تم پیش‌فرض برند ولورا = مشکی + طلایی، فونت وزیرمتن، راست‌به‌چپ). */
object UiKit {
    const val BG = "#0A0A0A"
    const val SURFACE = "#15130F"
    const val SURFACE2 = "#1F1B14"
    const val STROKE = "#3A3122"
    const val PRIMARY = "#D4AF37"
    const val PRIMARY2 = "#F5D27A"
    const val TEXT = "#F3EEE2"
    const val MUTED = "#A99F8B"
    /** گرادیان طلایی برند: روشن → طلایی → تیره */
    const val GOLD_DARK = "#8A6A1F"
    /** رنگ متن روی دکمه‌ی طلایی */
    const val ON_PRIMARY = "#1A1405"
    const val DANGER = "#EF4444"
    const val SUCCESS = "#22C55E"

    fun c(hex: String) = Color.parseColor(hex)
    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    fun font(ctx: Context): Typeface? = ResourcesCompat.getFont(ctx, R.font.vazirmatn)
    fun bold(ctx: Context): Typeface = Typeface.create(font(ctx), Typeface.BOLD)

    fun rounded(color: String, radius: Int, ctx: Context, stroke: String? = null) = GradientDrawable().apply {
        setColor(c(color)); cornerRadius = dp(ctx, radius).toFloat()
        if (stroke != null) setStroke(dp(ctx, 1), c(stroke))
    }

    fun gradient(ctx: Context, radius: Int, vararg colors: String) = GradientDrawable(
        GradientDrawable.Orientation.TR_BL, colors.map { c(it) }.toIntArray()
    ).apply { cornerRadius = dp(ctx, radius).toFloat() }

    fun ripple(content: android.graphics.drawable.Drawable) =
        RippleDrawable(ColorStateList.valueOf(0x44D4AF37), content, null)

    fun column(ctx: Context, pad: Int = 0) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        setPadding(dp(ctx, pad), dp(ctx, pad), dp(ctx, pad), dp(ctx, pad))
    }

    fun row(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    fun text(ctx: Context, t: String, size: Float = 14f, color: String = TEXT, isBold: Boolean = false) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(c(color))
        typeface = if (isBold) bold(ctx) else font(ctx)
        textDirection = View.TEXT_DIRECTION_ANY_RTL
        setLineSpacing(0f, 1.25f)
    }

    fun section(ctx: Context, title: String) = text(ctx, title, 13f, PRIMARY, true).apply {
        setPadding(dp(ctx, 6), dp(ctx, 22), dp(ctx, 6), dp(ctx, 8))
    }

    fun card(ctx: Context) = column(ctx, 16).apply {
        background = rounded(SURFACE, 20, ctx, STROKE)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(ctx, 10)
        }
    }

    fun primaryButton(ctx: Context, t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 15f; typeface = bold(ctx); gravity = Gravity.CENTER
        setTextColor(c(ON_PRIMARY))
        background = ripple(gradient(ctx, 16, PRIMARY2, PRIMARY, GOLD_DARK))
        setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 18), dp(ctx, 14))
        minHeight = dp(ctx, 52)
        elevation = dp(ctx, 3).toFloat()
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 12) }
        pressScale(this, 0.97f)
        setOnClickListener { onClick() }
    }

    fun secondaryButton(ctx: Context, t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 14f; typeface = font(ctx); gravity = Gravity.CENTER
        setTextColor(c(TEXT))
        background = ripple(rounded(SURFACE2, 14, ctx, STROKE))
        setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        minHeight = dp(ctx, 48)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 8) }
        pressScale(this, 0.97f)
        setOnClickListener { onClick() }
    }

    fun input(ctx: Context, hint: String, value: String = "", ltr: Boolean = false, password: Boolean = false) = EditText(ctx).apply {
        this.hint = hint; setText(value); textSize = 15f; typeface = font(ctx)
        setTextColor(c(TEXT)); setHintTextColor(c(MUTED))
        background = rounded(SURFACE2, 14, ctx, STROKE)
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        textDirection = if (ltr) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_ANY_RTL
        inputType = InputType.TYPE_CLASS_TEXT or (if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
        isSingleLine = true
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 8) }
    }

    /** ردیف تنظیمات با عنوان، توضیح و یک کنترل در کنار */
    fun settingRow(ctx: Context, title: String, sub: String?, trailing: View?, onClick: (() -> Unit)? = null): LinearLayout {
        val r = row(ctx).apply { setPadding(0, dp(ctx, 10), 0, dp(ctx, 10)) }
        val col = column(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        col.addView(text(ctx, title, 15f))
        if (sub != null) col.addView(text(ctx, sub, 12f, MUTED))
        r.addView(col)
        if (trailing != null) r.addView(trailing)
        if (onClick != null) { r.isClickable = true; r.setOnClickListener { onClick() } }
        return r
    }

    fun divider(ctx: Context) = View(ctx).apply {
        setBackgroundColor(c(STROKE))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
    }

    fun pill(ctx: Context, t: String, ok: Boolean) = text(ctx, t, 12f, if (ok) ON_PRIMARY else TEXT, true).apply {
        background = rounded(if (ok) PRIMARY else SURFACE2, 12, ctx, if (ok) null else STROKE)
        setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
    }

    // ───── 2.15: آیکون‌های خطی، حرکت و دسترس‌پذیری

    /** «حذف انیمیشن‌ها» در تنظیمات اندروید روشن است؟ */
    fun reducedMotion(ctx: Context): Boolean = try {
        android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) { false }

    fun icon(ctx: Context, res: Int, sizeDp: Int = 22, tint: String? = TEXT) = android.widget.ImageView(ctx).apply {
        setImageResource(res)
        if (tint != null) imageTintList = ColorStateList.valueOf(c(tint))
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** دکمه‌ی آیکونی گرد با ناحیه‌ی لمس ۴۸dp، موج لمسی و توضیح برای TalkBack. */
    fun iconButton(ctx: Context, res: Int, description: String, filled: Boolean = true, tint: String = TEXT, onClick: () -> Unit) =
        android.widget.ImageView(ctx).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(c(tint))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            val p = dp(ctx, 12); setPadding(p, p, p, p)
            contentDescription = description
            background = ripple(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (filled) c(SURFACE) else android.graphics.Color.TRANSPARENT); if (filled) setStroke(dp(ctx, 1), c(STROKE)) })
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 48), dp(ctx, 48))
            isClickable = true; isFocusable = true
            pressScale(this)
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); onClick() }
        }

    /** کوچک شدن نرم هنگام فشردن (بدون دست زدن به کلیک و دسترس‌پذیری). */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun pressScale(v: View, to: Float = 0.93f) {
        v.setOnTouchListener { view, e ->
            if (!reducedMotion(view.context)) when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> view.animate().scaleX(to).scaleY(to).setDuration(90).start()
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(android.view.animation.OvershootInterpolator(3f)).start()
            }
            false
        }
    }

    /** ورود نرم (محو + کمی بالا آمدن) برای حباب‌ها و کارت‌ها. */
    fun fadeInUp(v: View, delay: Long = 0) {
        if (reducedMotion(v.context)) return
        v.alpha = 0f; v.translationY = dp(v.context, 12).toFloat()
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
    }

    /** نشان «V» طلایی در دایره‌ی مشکی (لوگو / آواتار). */
    fun logoBadge(ctx: Context, sizeDp: Int) = android.widget.ImageView(ctx).apply {
        setImageResource(R.drawable.ic_v_mark)
        val p = dp(ctx, sizeDp) / 5; setPadding(p, p, p, p)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c("#120F08")); setStroke(dp(ctx, 1), c("#66D4AF37")) }
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** دکمه‌ی اصلی با آیکون (متن + آیکون خطی). */
    fun withIcon(tv: TextView, res: Int, tint: String) = tv.apply {
        val d = androidx.core.content.ContextCompat.getDrawable(context, res)?.mutate()
        d?.setTint(c(tint)); d?.setBounds(0, 0, dp(context, 18), dp(context, 18))
        setCompoundDrawablesRelative(d, null, null, null); compoundDrawablePadding = dp(context, 8)
    }
}
