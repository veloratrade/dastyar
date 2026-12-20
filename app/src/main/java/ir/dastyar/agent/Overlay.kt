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

/** تأیید در انتظار برای کارت داخل اپ (یک‌بار مصرف؛ با شناسه تا جواب دیر به تأیید دیگری نخورد). */
data class ConfirmPrompt(val id: Long, val risk: SafetyGuard.Risk, val title: String, val detail: String, val text: String) {
    /** متن دکمه‌ی اصلی: «بفرست»، «زنگ بزن»… */
    val primary: String get() = if (ConfirmLabels.isSchedule(title)) ConfirmLabels.SCHEDULE else ConfirmLabels.primary(risk)
    val secondary: String get() = ConfirmLabels.secondary(risk)
}

/** برچسب دکمه‌های کارت تأیید (منطق خالص، با تست). */
object ConfirmLabels {
    fun primary(r: SafetyGuard.Risk): String = when (r) {
        SafetyGuard.Risk.SEND_MESSAGE, SafetyGuard.Risk.SHARE_FILE -> "بفرست"
        SafetyGuard.Risk.CALL -> "زنگ بزن"
        SafetyGuard.Risk.PAYMENT -> "پرداخت کن"
        SafetyGuard.Risk.DELETE -> "پاک کن"
        SafetyGuard.Risk.INSTALL -> "نصب کن"
        else -> "انجام بده"
    }
    /** ۲.۲۸: کارت «زمان‌بندی تماس»: دکمه «زمان‌بندی کن» (نه «زنگ بزن» که یعنی همین الان) */
    const val SCHEDULE = "زمان‌بندی کن"
    fun isSchedule(title: String) = title.startsWith("زمان‌بندی تماس")
    /** دکمه‌ی دوم همیشه یعنی «نه» (رد همین اقدام)؛ برای پیام «ویرایش» یعنی رد و بازنویسی متن. */
    fun secondary(r: SafetyGuard.Risk): String = if (r == SafetyGuard.Risk.SEND_MESSAGE) "ویرایش" else "نه"
    fun footer(r: SafetyGuard.Risk): String = when (r) {
        SafetyGuard.Risk.SEND_MESSAGE, SafetyGuard.Risk.SHARE_FILE -> "بدون تأیید تو هیچ پیامی فرستاده نمی‌شه"
        SafetyGuard.Risk.CALL -> "بدون تأیید تو هیچ تماسی گرفته نمی‌شه"
        else -> "بدون تأیید تو انجامش نمی‌دم"
    }
}

/**
 * کارت شناور: در حالت بیکار هیچ چیز روی صفحه نیست.
 * وقتی دستیار گوش می‌دهد، فکر می‌کند، کار می‌کند یا حرف می‌زند، یک حباب زیرنویس کوچک (فقط متن) از پایین بالا می‌آید.
 * گوی فقط یکی است (OrbStage): بزرگ وسط صفحه یا کوچک و کشیدنی.
 */
class Overlay(private val service: AgentService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: FrameLayout? = null
    private lateinit var card: LinearLayout
    /** حالت گوی؛ به گوی واحد (OrbStage) هم فرستاده می‌شود */
    private var orbMode: OrbView.Mode = OrbView.Mode.IDLE
        set(v) { field = v; stageOrNull()?.setMode(v) }
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var confirmRow: LinearLayout
    private lateinit var hint: TextView
    private var confirmId = 0L
    @Volatile private var currentPrompt: ConfirmPrompt? = null
    private lateinit var params: WindowManager.LayoutParams
    private var confirmDeferred: CompletableDeferred<Boolean>? = null
    private var shown = false
    private val hideRunnable = Runnable { hideNow() }

    /** گوی واحد (OrbStage): تپ = بزرگ ↔ کوچک (وقتی بیکار است: صحبت با ولورا)، لمس طولانی = توقف. */
    private val stage by lazy {
        OrbStage(service, service.prefs, raiseCard = { raiseCard() },
            idle = { !service.sessionActive && !service.isRunning },
            onTalk = { service.talkNow() }) { service.stopAgent("متوقف شد.", "floating orb long-press"); hideNow(force = true) }
    }
    private var stageMade = false
    private fun stageOrNull(): OrbStage? = if (stageMade) stage else null

    /** پنجره‌ی کارت را بالای تاریکی صحنه بیاور تا متن واضح و دکمه‌های تأیید قابل لمس بمانند. */
    private fun raiseCard() {
        val r = root ?: return
        try { wm.removeViewImmediate(r); wm.addView(r, params) } catch (_: Exception) {}
    }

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
            setPadding(dp(16), dp(12), dp(16), dp(12))
            // حباب زیرنویس زیر گوی: متن لحظه‌ای + یک خط وضعیت
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E615130F")); cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#3A3122"))
            }
            elevation = dp(12).toFloat()
        }
        val row = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        title = TextView(service).apply { textSize = 16f; typeface = Typeface.create(font, Typeface.BOLD); setTextColor(Color.parseColor("#F3EEE2")); maxLines = 3; gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_ANY_RTL }
        status = TextView(service).apply { textSize = 12f; typeface = font; setTextColor(Color.parseColor("#A99F8B")); maxLines = 3; gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0); textDirection = View.TEXT_DIRECTION_ANY_RTL }
        texts.addView(title); texts.addView(status)
        // دکمه‌ی ✕ زیر گوی برداشته شد (فقط حباب زیرنویس می‌ماند)؛ توقف: لمس طولانی گوی، «پایان گفت‌وگو» در اعلان، یا «بسه/تمومش کن»
        row.addView(texts)
        confirmRow = LinearLayout(service).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0); visibility = View.GONE }
        // تأیید با صداست؛ اگر صدایی شنیده نشد یا کار از داخل اپ (تایپ) بود، این دو دکمه هم ظاهر می‌شوند
        confirmRow.addView(chip("انجام بده", "#D4AF37", "#1A1405") { confirmDeferred?.complete(true) })
        confirmRow.addView(chip("نه", "#2A251C") { confirmDeferred?.complete(false) })
        card.addView(row); card.addView(confirmRow)
        val col = LinearLayout(service).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        hint = TextView(service).apply {
            text = "لمس طولانی گوی = توقف"; textSize = 12f; typeface = font; setTextColor(Color.parseColor("#A99F8B")); gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0); setShadowLayer(dp(4).toFloat(), 0f, 0f, Color.BLACK)
        }
        col.addView(hint)
        r.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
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
        r.setPadding(dp(28), 0, dp(28), 0)
        root = r
        try { wm.addView(r, params) } catch (_: Exception) { root = null }
    }

    /** لرزش کوتاه (شروع/پایان گوش دادن، انجام شد)؛ تنظیم لرزش سیستم رعایت می‌شود. */
    private fun haptic(done: Boolean = false) {
        if (!::card.isInitialized) return
        val k = if (done && android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.VIRTUAL_KEY
        try { card.performHapticFeedback(k) } catch (_: Exception) {}
    }

    /** متن کاربر در گیومه؛ متن‌های وضعیت («دارم می‌فهمم…») همان‌طور. */
    private fun quoted(t: String): String { val x = t.trim(); return if (x.isEmpty() || x.endsWith("…") || x.startsWith("«")) x else "«${x.take(90)}»" }

    fun attach() { /* تنبل: اولین بار که لازم شود ساخته می‌شود */ }

    fun detach() = service.runOnMain {
        stageOrNull()?.destroy()
        root?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        root = null; shown = false
    }

    private fun showCard() {
        val r = root ?: return
        // گوی واحد: اگر بزرگ نیست، کوچک کنار کارت
        stageMade = true
        stage.showMini(orbMode)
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
        stageOrNull()?.hide()
        card.animate().translationY(dp(140).toFloat()).alpha(0f).setDuration(260).withEndAction {
            r.visibility = View.GONE; shown = false; orbMode = OrbView.Mode.IDLE
        }.start()
    }

    fun hideAfter(ms: Long) = ui { root?.removeCallbacks(hideRunnable); root?.postDelayed(hideRunnable, ms) }

    /**
     * ۲.۲۹.۳: کاربر وسط گفت‌وگو/کار به صفحه‌ی اصلی برگشت: گوی شناور فوراً کنار می‌رود (نشان سربرگ اُرب می‌شود).
     * برخلاف [hideNow] منتظر پایان کار نمی‌ماند و تأیید باز را رد نمی‌کند (کارت تأیید داخل اپ همان را جواب می‌دهد).
     */
    fun hideForApp() = ui {
        val r = root ?: return@ui
        r.removeCallbacks(hideRunnable)
        if (!shown) return@ui
        stageOrNull()?.hide()
        card.animate().translationY(dp(140).toFloat()).alpha(0f).setDuration(200).withEndAction {
            r.visibility = View.GONE; shown = false; orbMode = OrbView.Mode.IDLE
        }.start()
    }

    private fun busyMode() = orbMode == OrbView.Mode.THINKING || orbMode == OrbView.Mode.WORKING

    private fun syncStop() { /* دکمه‌ی ✕ دیگر نمایش داده نمی‌شود؛ لمس طولانی گوی متوقف می‌کند */ }

    fun showListening(text: String) = ui {
        val fresh = !shown
        // گوی بزرگ وسط صفحه: بیدار شدن تازه با لوگوی ولورا و ذره‌ها؛ نوبت بعدی گفت‌وگو فقط ورود نرم (از کوچک: بزرگ شدن)
        stageMade = true
        stage.enter(burst = fresh)
        orbMode = OrbView.Mode.LISTENING
        showCard()
        if (fresh) haptic()
        title.text = "دارم گوش می‌دم…"; status.text = text
        hint.visibility = View.VISIBLE
    }

    fun setLevel(level: Float) = service.runOnMain { stageOrNull()?.setLevel(level) }

    fun showRunning(request: String) = ui {
        orbMode = OrbView.Mode.THINKING; showCard()
        title.text = quoted(request); status.text = WaitText.THINKING  // ۲.۳۲.۱۱ §25
        syncStop()
    }

    /** دیگر «قدم N» نشان داده نمی‌شود؛ عنوان همان درخواست کاربر می‌ماند (showRunning). */
    @Suppress("UNUSED_PARAMETER") fun setStep(step: Int, max: Int) {}

    fun setStatus(text: String) = ui {
        status.text = text
        if (service.isRunning) orbMode = if (text.contains("فکر") || text == WaitText.THINKING) OrbView.Mode.THINKING else OrbView.Mode.WORKING  // ۲.۳۲.۱۱ §25: متن خالی = فکر
        // در حال کار روی اپ‌ها: گوی کوچک می‌شود و تاریکی برداشته می‌شود
        if (orbMode == OrbView.Mode.WORKING) stageOrNull()?.dock()
        syncStop()
    }

    fun showSpeaking(text: String) = ui {
        orbMode = OrbView.Mode.SPEAKING; showCard()
        title.text = "ولورا"; status.text = text
    }

    fun showDone(message: String, success: Boolean) = ui {
        orbMode = if (success) OrbView.Mode.SPEAKING else OrbView.Mode.ERROR
        showCard()
        title.text = if (success) "✓ انجام شد" else "نشد"
        status.text = message
        if (success) haptic(done = true)
        confirmRow.visibility = View.GONE
        root?.postDelayed(hideRunnable, 6000)
    }

    fun showQuestion(q: String) = ui {
        orbMode = OrbView.Mode.SPEAKING; showCard()
        title.text = "یک سؤال"; status.text = q
    }

    fun showError(msg: String) = ui {
        orbMode = OrbView.Mode.ERROR; showCard()
        title.text = "خطا"; status.text = msg
        confirmRow.visibility = View.GONE
        root?.postDelayed(hideRunnable, 5000)
    }

    /** تأیید کاربر برای اقدام حساس؛ ۹۰ ثانیه بی‌پاسخ = رد. */
    /** @param ownerOnly ۲.۳۲: فقط جواب صوتی صاحب گوشی پذیرفته است (کار حساسِ مهمان) */
    suspend fun askConfirmation(text: String, spoken: String? = null, risk: SafetyGuard.Risk = SafetyGuard.Risk.NONE, desc: String = "", detail: String = "", ownerOnly: Boolean = false): Boolean {
        val d = CompletableDeferred<Boolean>()
        confirmDeferred = d
        val prompt = ConfirmPrompt(++confirmId, risk, desc.ifBlank { text.lineSequence().drop(1).firstOrNull().orEmpty() }, detail, text)
        currentPrompt = prompt
        // صفحه‌ی ولورا جلوست: کارت تأیید داخل اپ (همان تأیید یک‌بارمصرف؛ کارت شناور تکراری نشان داده نمی‌شود)
        val inAppCard = service.confirmInApp()
        service.notifyConfirm(prompt)
        val fa = service.prefs.language.startsWith("fa")
        val question = spoken ?: if (fa) "اینو اَنجام بِدَم؟" else "Should I go ahead?"
        val fromApp = service.currentFromApp
        // گوی و صدا؛ اگر کار از داخل اپ (تایپ) بود، دکمه‌ها از همان اول هم هستند
        if (!inAppCard) {
            ui {
                orbMode = OrbView.Mode.LISTENING; showCard()
                // دکمه‌های آره/نه از همان اول (نه بعد از سه بار پرسیدن با صدا)
                title.text = "تأیید لازم است"
                status.text = text
                confirmRow.visibility = View.VISIBLE
            }
            setTouchable(true)
        }
        DastyarApp.app.speaker.speak(question)
        val voiceJob = service.listenYesNo(question, ownerOnly) { ans ->
            if (d.isCompleted) return@listenYesNo
            if (ans != null) d.complete(ans)
            else {
                // صدایی نشنیدم (جای شلوغ، وسط تماس، میکروفون در دسترس نیست): دکمه‌ها را نشان بده و منتظر بمان
                if (!service.confirmInApp()) ui {
                    title.text = "تأیید لازم است"; status.text = text
                    confirmRow.visibility = View.VISIBLE
                }
                setTouchable(true)
                // ۲.۳۲.۹: «نشنیدم» فقط وقتی واقعاً چیزی ضبط نشد؛ صدای نامطمئن ⇒ همان علت (دوم‌شخص)
                if (fa) DastyarApp.app.speaker.speak(if (service.confirmVoiceUnsure) ConfirmGate.GIVE_UP_SPOKEN else "جَوابی نَشنیدَم؛ دُکمه رو بِزَن.")
            }
        }
        val got = withTimeoutOrNull(90_000) { d.await() }
        val result = got ?: false
        d.complete(false)   // اگر هنوز باز است، ببند تا پاسخ دیرِ گوش دادن کاری نکند
        voiceJob.cancel()
        confirmDeferred = null
        currentPrompt = null
        service.notifyConfirm(null)
        ui { confirmRow.visibility = View.GONE; title.text = ""; status.text = "" }
        if (!result && fa) DastyarApp.app.speaker.speak(if (got == null) "جَوابی نَگِرِفتَم، فِعلاً اَنجامِش نَدادَم. هَر وَقت خواستی بِگو." else "باشه، اَنجامِش نِمی‌دَم.")
        return result
    }

    fun cancelConfirmation() { confirmDeferred?.complete(false) }

    /** تأییدی که الان منتظر جواب است (برای کارت داخل اپ وقتی صفحه دوباره باز می‌شود). */
    fun pendingPrompt(): ConfirmPrompt? = if (confirmDeferred?.isActive == true) currentPrompt else null

    /** کاربر از صفحه‌ی ولورا بیرون رفت ولی تأیید هنوز باز است: دکمه‌ها روی کارت شناور هم بیایند. */
    fun surfaceConfirmation() {
        val p = pendingPrompt() ?: return
        ui {
            orbMode = OrbView.Mode.LISTENING; showCard()
            title.text = "تأیید لازم است"; status.text = p.text
            confirmRow.visibility = View.VISIBLE
        }
        setTouchable(true)
    }

    /** جواب کارت تأیید داخل اپ؛ فقط برای همان تأییدی که نشان داده شده (شناسه)، یک بار. */
    fun answerConfirmation(id: Long, ok: Boolean): Boolean {
        if (currentPrompt?.id != id) return false
        return confirmDeferred?.complete(ok) == true
    }

    fun setTouchable(touchable: Boolean) = service.runOnMain {
        val r = root ?: return@runOnMain
        params.flags = if (touchable) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(r, params) } catch (_: Exception) {}
    }

    fun setVisible(visible: Boolean) = service.runOnMain { root?.alpha = if (visible) 1f else 0f; stageOrNull()?.setShown(visible) }
}
