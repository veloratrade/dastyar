package ir.dastyar.agent

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * گوی شناور: در حالت بیکار هیچ چیز روی صفحه نیست.
 * وقتی دستیار گوش می‌دهد، فکر می‌کند، کار می‌کند یا حرف می‌زند، یک کارت کوچک با گوی از پایین بالا می‌آید.
 */
class Overlay(private val service: AgentService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: FrameLayout? = null
    private lateinit var card: LinearLayout
    private lateinit var orb: OrbView
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var stopBtn: TextView
    private lateinit var confirmRow: LinearLayout
    private lateinit var params: WindowManager.LayoutParams
    private var confirmDeferred: CompletableDeferred<Boolean>? = null
    private var shown = false
    private val hideRunnable = Runnable { hideNow() }

    private fun dp(v: Int) = (v * service.resources.displayMetrics.density).toInt()
    private val font by lazy { ResourcesCompat.getFont(service, R.font.vazirmatn) }

    private fun ui(block: () -> Unit) = service.runOnMain { ensure(); block() }

    private fun chip(text: String, bg: String, fg: String = "#FFFFFF", onClick: () -> Unit) = TextView(service).apply {
        this.text = text; textSize = 14f; typeface = font; setTextColor(Color.parseColor(fg)); gravity = Gravity.CENTER
        setPadding(dp(18), dp(9), dp(18), dp(9))
        background = GradientDrawable().apply { setColor(Color.parseColor(bg)); cornerRadius = dp(20).toFloat() }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4); marginEnd = dp(4) }
    }

    private fun ensure() {
        if (root != null) return
        val r = FrameLayout(service)
        card = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20B1120")); cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor("#3314B8A6"))
            }
            elevation = dp(12).toFloat()
        }
        val row = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        orb = OrbView(service).apply { layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)) }
        val texts = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        title = TextView(service).apply { textSize = 15f; typeface = Typeface.create(font, Typeface.BOLD); setTextColor(Color.parseColor("#E2E8F0")); maxLines = 1 }
        status = TextView(service).apply { textSize = 13f; typeface = font; setTextColor(Color.parseColor("#94A3B8")); maxLines = 3 }
        texts.addView(title); texts.addView(status)
        stopBtn = TextView(service).apply {
            text = "✕"; textSize = 16f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#33EF4444")) }
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            setOnClickListener { service.stopAgent("متوقف شد.") ; hideNow(force = true) }
            visibility = View.GONE
        }
        // ✕ فقط وقتی روی گوی بزنی ظاهر می‌شود (چند ثانیه)؛ برای بستن کافی است بگویی «بسه» یا «قطع شو»
        val hideStop = Runnable { stopBtn.visibility = View.GONE }
        orb.setOnClickListener {
            stopBtn.visibility = View.VISIBLE
            stopBtn.removeCallbacks(hideStop); stopBtn.postDelayed(hideStop, 4000)
        }
        row.addView(orb); row.addView(texts); row.addView(stopBtn)
        confirmRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0); visibility = View.GONE }
        // تأیید فقط با صداست؛ دکمه‌ای وجود ندارد
        card.addView(row); card.addView(confirmRow)
        r.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        r.visibility = View.GONE

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(28)
            horizontalMargin = 0f
        }
        r.setPadding(dp(16), 0, dp(16), 0)
        root = r
        try { wm.addView(r, params) } catch (_: Exception) { root = null }
    }

    fun attach() { /* تنبل: اولین بار که لازم شود ساخته می‌شود */ }

    fun detach() = service.runOnMain {
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null; shown = false
    }

    private fun showCard() {
        val r = root ?: return
        r.removeCallbacks(hideRunnable)
        if (!shown) {
            shown = true
            r.visibility = View.VISIBLE
            card.translationY = dp(140).toFloat(); card.alpha = 0f
            card.animate().translationY(0f).alpha(1f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }

    private fun hideNow(force: Boolean = false) {
        val r = root ?: return
        if (!shown) return
        if (!force && (service.isRunning || service.sessionActive || confirmDeferred != null)) {
            // هنوز کاری در جریان است؛ کمی بعد دوباره امتحان کن تا گوی هیچ‌وقت گیر نکند
            r.removeCallbacks(hideRunnable); r.postDelayed(hideRunnable, 3000); return
        }
        if (force) confirmDeferred?.complete(false)
        card.animate().translationY(dp(140).toFloat()).alpha(0f).setDuration(260).withEndAction {
            r.visibility = View.GONE; shown = false; orb.mode = OrbView.Mode.IDLE
        }.start()
    }

    fun hideAfter(ms: Long) = ui { root?.removeCallbacks(hideRunnable); root?.postDelayed(hideRunnable, ms) }

    fun showListening(text: String) = ui {
        showCard(); orb.mode = OrbView.Mode.LISTENING
        title.text = "گوش می‌دهم…"; status.text = text
    }

    fun setLevel(level: Float) = service.runOnMain { if (root != null) orb.level = level }

    fun showRunning(request: String) = ui {
        showCard(); orb.mode = OrbView.Mode.THINKING
        title.text = request.take(60); status.text = "در حال فکر کردن…"
    }

    fun setStep(step: Int, max: Int) = ui { title.text = "قدم $step" }

    fun setStatus(text: String) = ui {
        status.text = text
        if (service.isRunning) orb.mode = if (text.contains("فکر")) OrbView.Mode.THINKING else OrbView.Mode.WORKING
    }

    fun showSpeaking(text: String) = ui {
        showCard(); orb.mode = OrbView.Mode.SPEAKING
        title.text = "دستیار"; status.text = text
    }

    fun showDone(message: String, success: Boolean) = ui {
        showCard()
        orb.mode = if (success) OrbView.Mode.SPEAKING else OrbView.Mode.ERROR
        title.text = if (success) "انجام شد" else "نشد"
        status.text = message
        confirmRow.visibility = View.GONE
        root?.postDelayed(hideRunnable, 6000)
    }

    fun showQuestion(q: String) = ui {
        showCard(); orb.mode = OrbView.Mode.SPEAKING
        title.text = "یک سؤال"; status.text = q
    }

    fun showError(msg: String) = ui {
        showCard(); orb.mode = OrbView.Mode.ERROR
        title.text = "خطا"; status.text = msg
        confirmRow.visibility = View.GONE
        root?.postDelayed(hideRunnable, 5000)
    }

    /** تأیید کاربر برای اقدام حساس؛ ۹۰ ثانیه بی‌پاسخ = رد. */
    suspend fun askConfirmation(text: String, spoken: String? = null): Boolean {
        val d = CompletableDeferred<Boolean>()
        confirmDeferred = d
        val fa = service.prefs.language.startsWith("fa")
        val question = spoken ?: if (fa) "اینو اَنجام بِدَم؟" else "Should I go ahead?"
        // فقط گوی و صدا؛ بدون کادر و متن. دکمه‌ها فقط وقتی صدایی شنیده نشد ظاهر می‌شوند.
        ui {
            showCard(); orb.mode = OrbView.Mode.LISTENING
            title.text = ""; status.text = ""
            confirmRow.visibility = View.GONE
        }
        DastyarApp.app.speaker.speak(question)
        var heardNothing = false
        val voiceJob = service.listenYesNo(question) { ans ->
            if (ans == null) heardNothing = true
            d.complete(ans ?: false)
        }
        val result = withTimeoutOrNull(60_000) { d.await() } ?: false
        voiceJob.cancel()
        confirmDeferred = null
        ui { confirmRow.visibility = View.GONE; title.text = ""; status.text = "" }
        if (!result && fa) DastyarApp.app.speaker.speak(if (heardNothing) "جَوابی نَشنیدَم، فِعلاً اَنجامِش نَدادَم. هَر وَقت خواستی بِگو." else "باشه، اَنجامِش نِمی‌دَم.")
        return result
    }

    fun cancelConfirmation() { confirmDeferred?.complete(false) }

    fun setTouchable(touchable: Boolean) = service.runOnMain {
        val r = root ?: return@runOnMain
        params.flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(r, params) } catch (_: Exception) {}
    }

    fun setVisible(visible: Boolean) = service.runOnMain { root?.alpha = if (visible) 1f else 0f }
}
