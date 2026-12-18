package ir.dastyar.agent

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * حباب شناور روی صفحه (پنجره‌ی Accessibility Overlay): هر قدم را نشان می‌دهد و دکمه‌ی توقف همیشه هست.
 * در حالت بیکار یک دکمه‌ی کوچک میکروفون است.
 */
class Overlay(private val service: AgentService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var stepText: TextView
    private lateinit var btnRow: LinearLayout
    private lateinit var confirmRow: LinearLayout
    private lateinit var btnStop: Button
    private lateinit var btnMic: Button
    private lateinit var btnKeyboard: Button
    private lateinit var btnClose: Button
    private var confirmDeferred: CompletableDeferred<Boolean>? = null
    private var expanded = false

    private fun ui(block: () -> Unit) = service.runOnMain { if (root != null) block() }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()

    private fun pill(text: String, color: Int, onClick: () -> Unit) = Button(service).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 14f
        isAllCaps = false
        minHeight = 0; minimumHeight = 0; minWidth = 0; minimumWidth = 0
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = GradientDrawable().apply { setColor(color); cornerRadius = dp(14).toFloat() }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(4); marginEnd = dp(4)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attach() = service.runOnMain {
        if (root != null) return@runOnMain
        val r = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.bubble_bg)
            elevation = dp(8).toFloat()
        }
        title = TextView(service).apply {
            setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            text = "🎙 دستیار"
        }
        stepText = TextView(service).apply { setTextColor(Color.parseColor("#FBBF24")); textSize = 12f; visibility = View.GONE }
        status = TextView(service).apply {
            setTextColor(Color.parseColor("#E5E7EB")); textSize = 14f; maxLines = 6
            visibility = View.GONE
        }
        btnRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0); visibility = View.GONE }
        btnStop = pill("⏹ توقف", Color.parseColor("#DC2626")) { service.stopAgent("متوقف شد.") }
        btnMic = pill("🎙", Color.parseColor("#0F766E")) { service.startVoiceCommand() }
        btnKeyboard = pill("⌨", Color.parseColor("#334155")) { openApp() }
        btnClose = pill("✕", Color.parseColor("#475569")) { collapse() }
        btnRow.addView(btnStop); btnRow.addView(btnMic); btnRow.addView(btnKeyboard); btnRow.addView(btnClose)

        confirmRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0); visibility = View.GONE }
        confirmRow.addView(pill("✅ انجام بده", Color.parseColor("#16A34A")) { confirmDeferred?.complete(true) })
        confirmRow.addView(pill("❌ نه", Color.parseColor("#DC2626")) { confirmDeferred?.complete(false) })

        r.addView(title); r.addView(stepText); r.addView(status); r.addView(confirmRow); r.addView(btnRow)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12); y = dp(90)
        }

        // کشیدن حباب + تپ روی عنوان
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        title.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; startX = params.x; startY = params.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX; val dy = ev.rawY - downY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) { params.x = (startX + dx).toInt(); params.y = (startY + dy).toInt(); try { wm.updateViewLayout(root, params) } catch (_: Exception) {} }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) { if (expanded || service.isRunning) expand() else service.startVoiceCommand() }
                    true
                }
                else -> false
            }
        }
        title.setOnLongClickListener { openApp(); true }

        root = r
        try { wm.addView(r, params) } catch (_: Exception) { root = null }
    }

    fun detach() = service.runOnMain {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null
    }

    private fun openApp() {
        service.startActivity(Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun expand() {
        expanded = true
        status.visibility = View.VISIBLE
        btnRow.visibility = View.VISIBLE
        btnStop.visibility = if (service.isRunning) View.VISIBLE else View.GONE
    }

    fun collapse() = ui {
        if (service.isRunning) return@ui
        expanded = false
        title.text = "🎙 دستیار"
        status.visibility = View.GONE; stepText.visibility = View.GONE
        btnRow.visibility = View.GONE; confirmRow.visibility = View.GONE
        service.speaker.stop()
    }

    fun showRunning(request: String) {
        attach()
        ui {
        expand()
        title.text = "🤖 ${request.take(60)}"
        stepText.visibility = View.VISIBLE
        status.text = "شروع…"
        btnStop.visibility = View.VISIBLE
        btnMic.visibility = View.GONE
        }
    }

    fun setStep(step: Int, max: Int) = ui { stepText.text = "قدم $step از $max" }
    fun setStatus(text: String) = ui { status.visibility = View.VISIBLE; status.text = text }

    fun showListening(text: String) {
        attach()
        ui {
        expand()
        title.text = "🎙 در حال شنیدن"
        status.text = text
        btnStop.visibility = View.GONE
        }
    }

    fun showDone(message: String, success: Boolean) = ui {
        expand()
        title.text = if (success) "✅ تمام شد" else "⚠️ تمام شد"
        stepText.visibility = View.GONE
        status.text = message
        btnStop.visibility = View.GONE
        btnMic.visibility = View.VISIBLE
        confirmRow.visibility = View.GONE
    }

    fun showQuestion(q: String) = ui {
        expand()
        title.text = "❓ سؤال"
        stepText.visibility = View.GONE
        status.text = "$q\n(با 🎙 یا ⌨ جواب بدهید)"
        btnStop.visibility = View.GONE
        btnMic.visibility = View.VISIBLE
    }

    fun showError(msg: String) {
        attach()
        ui {
        expand()
        title.text = "⚠️ خطا"
        stepText.visibility = View.GONE
        status.text = msg
        btnStop.visibility = View.GONE
        btnMic.visibility = View.VISIBLE
        confirmRow.visibility = View.GONE
        }
    }

    /** تأیید کاربر برای اقدام حساس؛ بعد از ۹۰ ثانیه بی‌پاسخ = رد. */
    suspend fun askConfirmation(text: String): Boolean {
        val d = CompletableDeferred<Boolean>()
        confirmDeferred = d
        ui {
            expand()
            status.text = text
            confirmRow.visibility = View.VISIBLE
        }
        setTouchable(true)
        service.speaker.speak(if (service.prefs.language.startsWith("fa")) "تَأییدْ می‌کُنید؟" else "Do you confirm?")
        val result = withTimeoutOrNull(90_000) { d.await() } ?: false
        confirmDeferred = null
        ui { confirmRow.visibility = View.GONE }
        return result
    }

    fun cancelConfirmation() { confirmDeferred?.complete(false) }

    /** هنگام اجرای حرکت‌ها، حباب لمس‌ها را رد می‌کند تا جلوی تپ را نگیرد. */
    fun setTouchable(touchable: Boolean) = ui {
        val r = root ?: return@ui
        params.flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(r, params) } catch (_: Exception) {}
    }

    /** برای اسکرین‌شات تمیز، حباب لحظه‌ای مخفی می‌شود. */
    fun setVisible(visible: Boolean) = ui { root?.visibility = if (visible) View.VISIBLE else View.INVISIBLE }
}
