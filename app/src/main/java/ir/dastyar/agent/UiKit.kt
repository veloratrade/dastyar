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

/** ابزارهای طراحی (تم تیره، فونت وزیرمتن، راست‌به‌چپ). */
object UiKit {
    const val BG = "#0B1120"
    const val SURFACE = "#131C2E"
    const val SURFACE2 = "#1B2740"
    const val STROKE = "#26344F"
    const val PRIMARY = "#14B8A6"
    const val PRIMARY2 = "#06B6D4"
    const val TEXT = "#E2E8F0"
    const val MUTED = "#94A3B8"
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
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null)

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

    fun section(ctx: Context, title: String) = text(ctx, title, 13f, MUTED, true).apply {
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
        setTextColor(c("#04201D"))
        background = ripple(gradient(ctx, 16, PRIMARY, PRIMARY2))
        setPadding(dp(ctx, 18), dp(ctx, 14), dp(ctx, 18), dp(ctx, 14))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 12) }
        setOnClickListener { onClick() }
    }

    fun secondaryButton(ctx: Context, t: String, onClick: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 14f; typeface = font(ctx); gravity = Gravity.CENTER
        setTextColor(c(TEXT))
        background = ripple(rounded(SURFACE2, 14, ctx, STROKE))
        setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 8) }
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

    fun pill(ctx: Context, t: String, ok: Boolean) = text(ctx, t, 12f, if (ok) "#04201D" else TEXT, true).apply {
        background = rounded(if (ok) SUCCESS else SURFACE2, 12, ctx, if (ok) null else STROKE)
        setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
    }
}
