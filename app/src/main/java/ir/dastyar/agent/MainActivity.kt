package ir.dastyar.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** صفحه‌ی گفت‌وگو. */
class MainActivity : AppCompatActivity(), AgentService.Listener {

    private val app get() = DastyarApp.app
    private val prefs get() = app.prefs
    private lateinit var voice: VoiceInput
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var voiceBtn: GoldVoiceButton
    private lateinit var sendBtn: android.widget.ImageView
    private lateinit var micBtn: MicButton
    private var renderedCount = 0
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var a11yBanner: View
    private var liveRow: LinearLayout? = null
    private var liveText: TextView? = null

    // حالت صوتی
    private lateinit var voiceLayer: FrameLayout
    private lateinit var bigOrb: VeloraOrb
    private lateinit var homeOrb: VeloraOrb
    private lateinit var selectPage: (Int) -> Unit
    private var page = 0
    private lateinit var voiceStatus: TextView
    private var voiceMode = false

    private val chatListener: () -> Unit = { runOnUiThread { renderMessages() } }
    private val speakListener: (Boolean) -> Unit = { s ->
        runOnUiThread {
            homeOrb.mode = if (s) OrbView.Mode.SPEAKING else OrbView.Mode.IDLE
            if (voiceMode) {
                bigOrb.mode = if (s) OrbView.Mode.SPEAKING else OrbView.Mode.IDLE

            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!prefs.onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java)); finish(); return
        }
        voice = VoiceInput(this, prefs)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }

        val frame = FrameLayout(this).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }
        val root = UiKit.column(this)
        frame.addView(root)

        // ───── نوار بالا: تنظیمات | لوگو + ولورا + وضعیت | گفت‌وگوی جدید
        val top = UiKit.row(this).apply { setPadding(dp(10), dp(10), dp(10), dp(6)) }
        top.addView(UiKit.iconButton(this, R.drawable.ic_settings, "تنظیمات") { openSettings() })
        val titleRow = UiKit.row(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleRow.addView(UiKit.logoBadge(this, 34).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10) })
        val titleCol = UiKit.column(this)
        titleCol.addView(UiKit.text(this, "ولورا", 18f, isBold = true))
        val st = UiKit.row(this)
        statusDot = View(this).apply {
            background = UiKit.rounded(UiKit.PRIMARY2, 4, ctx)
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
        }
        statusText = UiKit.text(this, "آماده", 11f, UiKit.MUTED)
        st.addView(statusDot); st.addView(statusText)
        titleCol.addView(st)
        titleRow.addView(titleCol)
        top.addView(titleRow)
        top.addView(UiKit.iconButton(this, R.drawable.ic_edit, "گفت‌وگوی جدید") { selectPage(1); if (app.chat.messages.isNotEmpty()) confirmNewChat() })
        root.addView(top)
        root.addView(View(this).apply { setBackgroundColor(UiKit.c("#1FD4AF37")); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1) })

        a11yBanner = UiKit.row(this).apply {
            background = UiKit.ripple(UiKit.rounded("#2A2213", 16, ctx, "#66D4AF37"))
            setPadding(dp(14), dp(12), dp(14), dp(12)); minimumHeight = dp(48)
            addView(UiKit.icon(ctx, R.drawable.ic_warning, 20, UiKit.PRIMARY).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10) })
            addView(UiKit.text(ctx, "کنترل صفحه خاموش است؛ برای فعال‌سازی بزنید", 13f).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            isClickable = true; setOnClickListener { Perms.openA11y(ctx) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(14), dp(10), dp(14), 0) }
        }
        root.addView(a11yBanner)

        // ───── پیام‌ها
        list = UiKit.column(this).apply { setPadding(dp(16), dp(8), dp(16), dp(16)) }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(list)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val home = ScrollView(this).apply {
            isFillViewport = true
            addView(homeContent())
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        root.addView(home)
        root.addView(scroll)

        // ───── نوار نوشتن: متن | میکروفون دیکته | (خالی: دکمه‌ی طلایی حالت صوتی / متن: ارسال)
        val composer = UiKit.row(this).apply {
            background = UiKit.rounded(UiKit.SURFACE, 28, ctx, UiKit.STROKE)
            elevation = dp(4).toFloat()
            setPadding(dp(16), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(12), dp(4), dp(12), dp(14))
            }
        }
        input = EditText(this).apply {
            hint = "از ولورا بپرسید…"; textSize = 15f; typeface = UiKit.font(ctx)
            setTextColor(UiKit.c(UiKit.TEXT)); setHintTextColor(UiKit.c(UiKit.MUTED))
            background = null; maxLines = 5; minHeight = dp(48)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            imeOptions = EditorInfo.IME_ACTION_SEND
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { updateAction() }
            })
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
        }
        composer.addView(input)
        micBtn = MicButton(this).apply { layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)); setOnClickListener { dictate() } }
        composer.addView(micBtn)
        val actionBox = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginStart = dp(2) } }
        voiceBtn = GoldVoiceButton(this).apply { setOnClickListener { openVoiceMode(this) } }
        actionBox.addView(voiceBtn, FrameLayout.LayoutParams(dp(52), dp(52)))
        sendBtn = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_send); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.ON_PRIMARY))
            val pp = dp(14); setPadding(pp, pp, pp, pp)
            background = UiKit.ripple(android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.GOLD_DARK))).apply { shape = android.graphics.drawable.GradientDrawable.OVAL })
            contentDescription = "ارسال"; isClickable = true; visibility = View.GONE
            UiKit.pressScale(this, 0.9f)
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); send() }
        }
        actionBox.addView(sendBtn, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
        composer.addView(actionBox)
        root.addView(composer)
        val dockHost = UiKit.column(this)
        root.addView(dockHost)
        selectPage = { index ->
            if (index == 2) openSettings() else {
                page = index
                home.visibility = if (index == 0) View.VISIBLE else View.GONE
                scroll.visibility = if (index == 1) View.VISIBLE else View.GONE
                composer.visibility = scroll.visibility
                if (index == 0) {
                    input.clearFocus()
                    getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
                } else scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                dockHost.removeAllViews()
                dockHost.addView(UiKit.dock(ctx, index) { selectPage(it) })
                UiKit.fadeInUp(if (index == 0) home else scroll)
            }
        }
        selectPage(savedInstanceState?.getInt("page") ?: intent.getIntExtra("velora_tab", 0).coerceIn(0,1))
        updateAction()

        // ───── لایه‌ی حالت صوتی (با باز شدن دایره‌ای از دکمه‌ی طلایی)
        voiceLayer = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(UiKit.c("#FA0A0907"), UiKit.c("#FA16120A"), UiKit.c("#FA0A0907")))
            visibility = View.GONE; isClickable = true
        }
        bigOrb = VeloraOrb(this).apply {
            contentDescription = "گوی ولورا؛ برای قطع صدا یا شروع دوباره بزنید"; isClickable = true
            setOnClickListener { voiceListen() }
        }
        voiceLayer.addView(bigOrb, FrameLayout.LayoutParams(dp(300), dp(300), Gravity.CENTER).apply { bottomMargin = dp(60) })
        voiceStatus = UiKit.text(this, "", 16f, UiKit.TEXT).apply { gravity = Gravity.CENTER; setPadding(dp(30), 0, dp(30), 0) }
        voiceLayer.addView(voiceStatus, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { topMargin = dp(270) })
        val close = UiKit.iconButton(this, R.drawable.ic_close, "بستن حالت صوتی") { closeVoiceMode() }
        voiceLayer.addView(close, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(48) })
        frame.addView(voiceLayer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        setContentView(frame)
        renderMessages()
        if (!Perms.mic(this)) ActivityCompat.requestPermissions(this, Perms.runtime, 3)
        if (intent?.getBooleanExtra("voice", false) == true) openVoiceMode()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (::selectPage.isInitialized && intent?.hasExtra("velora_tab") == true) selectPage(intent.getIntExtra("velora_tab", 0).coerceIn(0,1))
        if (intent?.getBooleanExtra("voice", false) == true) openVoiceMode()
    }

    override fun onResume() {
        super.onResume()
        if (!::list.isInitialized) return
        AgentService.listeners.add(this)
        app.chat.addListener(chatListener)
        app.speaker.speakingListeners.add(speakListener)
        a11yBanner.visibility = if (Perms.a11y(this)) View.GONE else View.VISIBLE
        setRunning(AgentService.instance?.isRunning == true)
        if (prefs.wakeEnabled) WakeWordService.start(this)
        renderMessages()
        // اگر گفت‌وگوی صوتی وقتی بیرون بودی تمام شده، صفحه‌ی صوتی هم بسته شود
        if (voiceMode && AgentService.instance?.sessionActive != true) {
            voiceMode = false; voiceLayer.visibility = View.GONE
        }
    }

    override fun onPause() {
        super.onPause()
        if (!::list.isInitialized) return
        AgentService.listeners.remove(this)
        app.chat.removeListener(chatListener)
        app.speaker.speakingListeners.remove(speakListener)
        voice.cancel()
    }

    // ───── اجزا

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
        @Suppress("DEPRECATION") overridePendingTransition(if (UiKit.reducedMotion(this)) 0 else R.anim.screen_enter, if (UiKit.reducedMotion(this)) 0 else R.anim.screen_hold)
    }

    /** خالی: دکمه‌ی طلایی حالت صوتی؛ با متن: دکمه‌ی ارسال (جابه‌جایی نرم). */
    private fun updateAction() {
        val empty = input.text.isNullOrBlank()
        val show = if (empty) voiceBtn else sendBtn
        val hide = if (empty) sendBtn else voiceBtn
        if (show.visibility == View.VISIBLE && hide.visibility != View.VISIBLE) return
        hide.visibility = View.GONE
        show.visibility = View.VISIBLE
        if (!UiKit.reducedMotion(this)) {
            show.scaleX = 0.6f; show.scaleY = 0.6f; show.alpha = 0f
            show.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        }
    }

    private fun renderMessages() {
        if (!::list.isInitialized) return
        list.removeAllViews(); liveRow = null; list.gravity = Gravity.TOP or Gravity.START
        val msgs = app.chat.messages
        if (msgs.isEmpty()) { renderedCount = 0; renderEmpty(); return }
        // فقط پیام‌های تازه با حرکت وارد می‌شوند
        val fresh = renderedCount
        msgs.forEachIndexed { i, m -> addBubble(m, animate = (fresh > 0 && i >= fresh) || (fresh == 0 && msgs.size == 1)) }
        renderedCount = msgs.size
        if (AgentService.instance?.isRunning == true) showLive("در حال کار…")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderEmpty() {
        list.gravity = Gravity.CENTER
        list.addView(UiKit.logoBadge(this, 54))
        list.addView(UiKit.text(this, "چطور می‌تونم کمکت کنم؟", 20f, isBold = true))
        list.addView(UiKit.text(this, "پیام بنویس یا روی دکمهٔ صدا بزن", 14f, UiKit.MUTED))
    }

    private fun homeContent(): LinearLayout {
        val ctx = this
        val dp = { n: Int -> UiKit.dp(ctx, n) }
        val box = UiKit.column(ctx, 12).apply { gravity = Gravity.CENTER }
        homeOrb = VeloraOrb(ctx).apply {
            contentDescription = "شروع گفت‌وگوی صوتی با ولورا"
            setOnClickListener { openVoiceMode(this) }
        }
        val edge = dp((resources.configuration.screenHeightDp * .41f).toInt().coerceIn(210, 350))
        box.addView(homeOrb, LinearLayout.LayoutParams(edge, edge))
        box.addView(UiKit.text(ctx, "بگو: ولورا", 32f, UiKit.PRIMARY2, true))
        box.addView(UiKit.text(ctx, "برای شروع گفت‌وگو روی گوی بزن", 15f, UiKit.MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(22))
        })
        val ideas = listOf(
            R.drawable.ic_alarm to "فردا ساعت هفت صبح زنگ بذار",
            R.drawable.ic_chat to "آخرین پیام تلگرامم رو بخون",
            R.drawable.ic_music to "یه آهنگ آروم از آهنگ‌های گوشی پخش کن",
            R.drawable.ic_wifi to "وای‌فای رو خاموش کن"
        )
        var k = 0
        ideas.chunked(2).forEach { pair ->
            val r = UiKit.row(this)
            pair.forEach { (ic, t) ->
                val cardView = UiKit.row(ctx).apply {
                    setPadding(dp(10),dp(8),dp(10),dp(8))
                    background = UiKit.ripple(UiKit.rounded(UiKit.SURFACE, 18, ctx, UiKit.STROKE))
                    minimumHeight = dp(62)
                    addView(UiKit.icon(ctx, ic, 22, UiKit.PRIMARY))
                    addView(UiKit.text(ctx, t, 13f, UiKit.TEXT).apply { setPadding(0, 0, dp(8), 0) })
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(UiKit.dp(ctx, 5), UiKit.dp(ctx, 5), UiKit.dp(ctx, 5), UiKit.dp(ctx, 5)) }
                    isClickable = true; contentDescription = t
                    UiKit.pressScale(this, 0.97f)
                    setOnClickListener { selectPage(1); input.setText(t); send() }
                }
                r.addView(cardView)
                UiKit.fadeInUp(cardView, 80L + 50L * k++)
            }
            box.addView(r)
        }
        return box
    }

    private fun addBubble(m: ChatMessage, animate: Boolean = false) {
        val ctx = this
        if (m.role == "user") {
            val tv = UiKit.text(this, m.text, 15f).apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(UiKit.c("#2E2512"), UiKit.c("#221C10"))).apply {
                    val r = UiKit.dp(ctx, 20).toFloat(); val s = UiKit.dp(ctx, 6).toFloat()
                    // گوشه‌ی سمت گوینده تیزتر (راست‌به‌چپ: کاربر در سمت چپ صفحه)
                    cornerRadii = floatArrayOf(r, r, r, r, r, r, s, s)
                    setStroke(UiKit.dp(ctx, 1), UiKit.c("#55D4AF37"))
                }
                setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 10))
                maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
                setTextIsSelectable(true)
            }
            list.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END; topMargin = UiKit.dp(ctx, 14)
            })
            if (animate) UiKit.fadeInUp(tv)
        } else {
            val r = UiKit.row(this).apply { gravity = Gravity.TOP; setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
            r.addView(UiKit.logoBadge(this, 30).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = UiKit.dp(ctx, 10) })
            val col = UiKit.column(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                background = UiKit.rounded(UiKit.SURFACE, 18, ctx, UiKit.STROKE)
                setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 6), UiKit.dp(ctx, 2))
            }
            val result = Regex("^(?:✓\\s*)?انجام شد(?:[.،:! —–-]+|$)").find(m.text.trimStart())
            if (result != null) {
                col.background = UiKit.rounded("#211B0E", 18, ctx, "#76602A")
                col.addView(UiKit.text(ctx, "✓ انجام شد", 14f, UiKit.PRIMARY2, true))
            }
            val body = if (result != null) m.text.trimStart().drop(result.value.length) else m.text
            if (body.isNotBlank()) col.addView(UiKit.text(this, body, 15f).apply { setTextIsSelectable(true) })
            val tools = UiKit.row(this).apply { gravity = Gravity.END }
            tools.addView(UiKit.iconButton(this, R.drawable.ic_volume, "خواندن با صدا", filled = false, tint = UiKit.MUTED) { app.speaker.speak(m.text) })
            tools.addView(UiKit.iconButton(this, R.drawable.ic_copy, "کپی متن", filled = false, tint = UiKit.MUTED) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("velora", m.text))
                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
            })
            col.addView(tools)
            r.addView(col)
            list.addView(r)
            if (animate) UiKit.fadeInUp(r)
        }
    }

    private fun showLive(text: String) {
        if (liveRow == null) {
            val ctx = this
            liveRow = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
            liveRow!!.addView(OrbView(this).apply { static = UiKit.reducedMotion(ctx); mode = OrbView.Mode.THINKING }, LinearLayout.LayoutParams(UiKit.dp(ctx, 30), UiKit.dp(ctx, 30)).apply { marginEnd = UiKit.dp(ctx, 10) })
            liveText = UiKit.text(this, text, 14f, UiKit.MUTED)
            liveRow!!.addView(liveText)
            list.addView(liveRow)
        }
        liveText?.text = text
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setRunning(r: Boolean) {
        homeOrb.mode = if (r) OrbView.Mode.THINKING else OrbView.Mode.IDLE
        statusDot.background = UiKit.rounded(if (r) UiKit.PRIMARY else UiKit.PRIMARY2, 4, this)
        statusText.text = if (r) "در حال کار" else "آماده"
        if (!r) { liveRow?.let { list.removeView(it) }; liveRow = null }
    }

    // ───── اقدام‌ها

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        runTask(t)
    }

    private fun runTask(t: String) {
        if (prefs.apiKey.isBlank()) {
            Toast.makeText(this, "اول کلید Gemini را در تنظیمات وارد کنید", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SettingsActivity::class.java)); return
        }
        val svc = AgentService.instance
        if (svc == null) {
            Toast.makeText(this, "اول «کنترل صفحه» (دسترس‌پذیری) را روشن کنید", Toast.LENGTH_LONG).show()
            Perms.openA11y(this); return
        }
        svc.startTask(t, fromApp = true)
        showLive("در حال فکر کردن…")
    }

    private var dictating: kotlinx.coroutines.Job? = null

    /** دیکته‌ی متن: تا وقتی حرف می‌زنی ضبط می‌کند و بعد با Gemini به متن تبدیل می‌شود */
    private fun dictate() {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        if (dictating?.isActive == true) { dictating?.cancel(); input.hint = "از ولورا بپرسید…"; micBtn.recording = false; return }
        WakeWordService.pause()
        input.hint = "گوش می‌دم…"
        micBtn.recording = true
        dictating = lifecycleScope.launch {
            try {
                val r = AudioCapture.record(waitForSpeechMs = 8000, onLevel = { lv -> runOnUiThread { micBtn.level = lv } })
                micBtn.recording = false
                micBtn.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                if (r == null) { input.hint = "چیزی نشنیدم"; return@launch }
                input.hint = "دارم می‌نویسم…"
                val t = GeminiClient(prefs).transcribe(AudioCapture.wav(r.pcm))
                if (t.isNotBlank()) { input.setText(t); input.setSelection(t.length); input.hint = "از ولورا بپرسید…" }
                else { input.hint = TurnFallback.DIDNT_GET; Toast.makeText(this@MainActivity, TurnFallback.DIDNT_GET, Toast.LENGTH_SHORT).show() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                input.hint = "از ولورا بپرسید…"
                Toast.makeText(this@MainActivity, e.message ?: "خطا", Toast.LENGTH_SHORT).show()
            } finally { micBtn.recording = false; WakeWordService.resume(this@MainActivity) }
        }
    }

    private fun openVoiceMode(from: View? = null) {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        if (prefs.apiKey.isBlank()) { startActivity(Intent(this, SettingsActivity::class.java)); return }
        val svc = AgentService.instance
        if (svc == null) {
            Toast.makeText(this, "اول «کنترل صفحه» (دسترس‌پذیری) را روشن کنید", Toast.LENGTH_LONG).show()
            Perms.openA11y(this); return
        }
        voiceMode = true
        revealVoiceLayer(from)
        if (!svc.sessionActive) svc.startVoiceSession()
    }

    /** باز شدن دایره‌ای از دکمه‌ی طلایی و ورود فنری گوی؛ با «حذف انیمیشن‌ها» فوری. */
    private fun revealVoiceLayer(from: View?) {
        voiceLayer.visibility = View.VISIBLE
        bigOrb.mode = OrbView.Mode.LISTENING
        if (UiKit.reducedMotion(this)) { voiceLayer.alpha = 1f; bigOrb.scaleX = 1f; bigOrb.scaleY = 1f; return }
        voiceLayer.alpha = 1f
        voiceLayer.post {
            val loc = IntArray(2); val base = IntArray(2)
            voiceLayer.getLocationInWindow(base)
            val cx: Int; val cy: Int
            if (from != null && from.isAttachedToWindow) { from.getLocationInWindow(loc); cx = loc[0] - base[0] + from.width / 2; cy = loc[1] - base[1] + from.height / 2 }
            else { cx = voiceLayer.width / 2; cy = voiceLayer.height / 2 }
            val end = kotlin.math.hypot(voiceLayer.width.toDouble(), voiceLayer.height.toDouble()).toFloat()
            try { android.view.ViewAnimationUtils.createCircularReveal(voiceLayer, cx, cy, 0f, end).setDuration(420).start() } catch (_: Exception) {}
            bigOrb.scaleX = 0.2f; bigOrb.scaleY = 0.2f; bigOrb.alpha = 0f
            bigOrb.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(120).setDuration(520)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.8f)).withLayer().start()
        }
    }

    /** تپ روی گوی: اگر حرف می‌زند قطعش کن، اگر گفت‌وگو تمام شده دوباره شروع کن */
    private fun voiceListen() {
        val svc = AgentService.instance ?: return
        when {
            app.speaker.isSpeaking -> app.speaker.stop()
            !svc.sessionActive -> svc.startVoiceSession()
        }
    }

    private fun closeVoiceMode() {
        voiceMode = false
        AgentService.instance?.endVoiceSession(userStopped = true)
        hideVoiceLayer()
    }

    /** خروج: گوی فرو می‌رود و لایه محو می‌شود. */
    private fun hideVoiceLayer() {
        if (UiKit.reducedMotion(this)) { voiceLayer.visibility = View.GONE; return }
        bigOrb.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).setDuration(260).setInterpolator(android.view.animation.AccelerateInterpolator(1.6f)).withLayer().start()
        voiceLayer.animate().alpha(0f).setStartDelay(120).setDuration(220).withEndAction { voiceLayer.visibility = View.GONE; voiceLayer.alpha = 1f; bigOrb.alpha = 1f; bigOrb.scaleX = 1f; bigOrb.scaleY = 1f }.start()
    }

    private fun confirmNewChat() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("گفت‌وگوی جدید")
            .setMessage("تاریخچه‌ی گفت‌وگو پاک شود؟ ولورا هم این گفت‌وگو را فراموش می‌کند؛ چیزهایی که در «حافظه ولورا» ذخیره شده (تنظیمات) می‌مانند.")
            .setPositiveButton("پاک کن") { _, _ -> app.chat.clear(); app.memory.clearConversation() }
            .setNegativeButton("نه", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (voiceMode) closeVoiceMode() else if (page == 1) selectPage(0) else super.onBackPressed() }

    // ───── رویدادهای سرویس
    override fun onServiceStateChanged(connected: Boolean) { runOnUiThread { a11yBanner.visibility = if (connected) View.GONE else View.VISIBLE } }
    override fun onStep(text: String) { runOnUiThread { showLive(text); if (voiceMode) { voiceStatus.text = text; bigOrb.mode = OrbView.Mode.THINKING } } }
    override fun onRunning(running: Boolean) { runOnUiThread { setRunning(running) } }
    override fun onReply(text: String) { runOnUiThread { if (voiceMode) voiceStatus.text = text } }
    override fun onLevel(level: Float) { runOnUiThread { if (voiceMode) bigOrb.level = level } }
    override fun onVoiceState(state: String, text: String) {
        runOnUiThread {
            if (!voiceMode) return@runOnUiThread
            bigOrb.mode = when (state) {
                "listening" -> OrbView.Mode.LISTENING
                "thinking" -> OrbView.Mode.THINKING
                "speaking" -> OrbView.Mode.SPEAKING
                "error" -> OrbView.Mode.ERROR
                else -> OrbView.Mode.IDLE
            }
            if (state == "idle") {
                // گفت‌وگو خودش بسته شد (خداحافظی یا سکوت)
                voiceMode = false
                hideVoiceLayer()
            } else voiceStatus.text = text
        }
    }
}
