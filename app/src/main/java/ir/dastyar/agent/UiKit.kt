package ir.dastyar.agent

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** ابزارهای کوچک برای ساختن رابط راست‌به‌چپ بدون فایل layout. */
object UiKit {
    fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    fun column(c: Context, padding: Int = 16) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textDirection = View.TEXT_DIRECTION_RTL
        setPadding(dp(c, padding), dp(c, padding), dp(c, padding), dp(c, padding))
    }

    fun card(c: Context) = column(c, 14).apply {
        setBackgroundResource(R.drawable.card_bg)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(c, 12)
        }
    }

    fun title(c: Context, t: String, size: Float = 18f) = TextView(c).apply {
        text = t; textSize = size; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.parseColor("#0F172A"))
        textDirection = View.TEXT_DIRECTION_RTL
    }

    fun body(c: Context, t: String) = TextView(c).apply {
        text = t; textSize = 14f; setTextColor(Color.parseColor("#334155")); setLineSpacing(0f, 1.25f)
        textDirection = View.TEXT_DIRECTION_RTL
    }

    fun button(c: Context, t: String, color: String = "#0F766E", onClick: () -> Unit) = Button(c).apply {
        text = t; isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = dp(c, 12).toFloat() }
        setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(c, 8)
        }
        setOnClickListener { onClick() }
    }
}
