package ir.dastyar.agent.calls

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import ir.dastyar.agent.UiKit

/** صفحه‌ی تماس هوشمند: رونویسی زنده، وضعیت، و دو دکمه‌ی یک‌لمسی. صدا ذخیره نمی‌شود. */
class CallAgentActivity : AppCompatActivity(), SmartCall.Ui {
    private lateinit var status: android.widget.TextView
    private lateinit var lines: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var buttons: LinearLayout
    private var shown = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true) }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG_DEEP)) }
        root.addView(UiKit.text(this, "تماس هوشمند · ${SmartCall.contact}", 20f, isBold = true))
        root.addView(UiKit.text(this, "ولورا خودش را دستیار هوش مصنوعی معرفی می‌کند. صدای تماس ضبط و ذخیره نمی‌شود.", 12f, UiKit.MUTED))
        status = UiKit.text(this, SmartCall.status, 14f, UiKit.PRIMARY).apply { setPadding(0, UiKit.dp(this@CallAgentActivity, 10), 0, UiKit.dp(this@CallAgentActivity, 6)) }
        root.addView(status)
        lines = UiKit.column(this)
        scroll = ScrollView(this).apply { addView(lines); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) }
        root.addView(scroll)
        buttons = UiKit.column(this)
        buttons.addView(UiKit.primaryButton(this, "خودم ادامه می‌دم") { SmartCall.takeOver(this) })
        buttons.addView(UiKit.secondaryButton(this, "قطع تماس") { SmartCall.stopCall(this) })
        root.addView(buttons)
        root.addView(UiKit.secondaryButton(this, "بستن این صفحه") { finish() })
        setContentView(root)
    }

    override fun onStart() { super.onStart(); SmartCall.addUi(this); onUpdate() }
    override fun onStop() { SmartCall.removeUi(this); super.onStop() }
    override fun onDestroy() { if (isFinishing) SmartCall.clearTranscript(); super.onDestroy() }

    override fun onUpdate() {
        runOnUiThread {
            status.text = SmartCall.finalSummary?.let { "${SmartCall.status}\nنتیجه: $it" } ?: SmartCall.status
            buttons.visibility = if (SmartCall.active) View.VISIBLE else View.GONE
            val t = SmartCall.transcript()
            if (t.size < shown) { lines.removeAllViews(); shown = 0 }
            // آخرین خط ممکن است هنوز در حال کامل شدن باشد
            if (shown > 0 && lines.childCount > 0) { lines.removeViewAt(lines.childCount - 1); shown-- }
            for (i in shown until t.size) {
                val l = t[i]
                lines.addView(UiKit.text(this, (if (l.fromVelora) "ولورا: " else "${SmartCall.contact}: ") + l.text, 15f, if (l.fromVelora) UiKit.PRIMARY2 else UiKit.TEXT).apply {
                    gravity = if (l.fromVelora) Gravity.START else Gravity.END
                    background = UiKit.rounded(if (l.fromVelora) UiKit.SURFACE2 else UiKit.SURFACE, 14, this@CallAgentActivity, UiKit.STROKE)
                    val pd = UiKit.dp(this@CallAgentActivity, 10); setPadding(pd, pd, pd, pd)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, pd / 2, 0, pd / 2) }
                })
            }
            shown = t.size
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }
}
