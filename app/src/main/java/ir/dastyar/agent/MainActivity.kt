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

/** صفحه‌ی گفت‌وگو، شبیه ChatGPT. */
class MainActivity : AppCompatActivity(), AgentService.Listener {

    private val app get() = DastyarApp.app
    private val prefs get() = app.prefs
    private lateinit var voice: VoiceInput
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var actionBtn: TextView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var a11yBanner: View
    private var liveRow: LinearLayout? = null
    private var liveText: TextView? = null

    // حالت صوتی
    private lateinit var voiceLayer: FrameLayout
    private lateinit var bigOrb: OrbView
    private lateinit var voiceStatus: TextView
    private var voiceMode = false

    private val chatListener: () -> Unit = { runOnUiThread { renderMessages() } }
    private val speakListener: (Boolean) -> Unit = { s ->
        runOnUiThread {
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

        // ───── نوار بالا
        val top = UiKit.row(this).apply { setPadding(dp(14), dp(14), dp(14), dp(8)) }
        top.addView(iconButton("⚙") { startActivity(Intent(ctx, SettingsActivity::class.java)) })
        val titleCol = UiKit.column(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(UiKit.text(this, "دستیار", 18f, isBold = true).apply { gravity = Gravity.CENTER })
        val st = UiKit.row(this).apply { gravity = Gravity.CENTER }
        statusDot = View(this).apply {
            background = UiKit.rounded(UiKit.SUCCESS, 4, ctx)
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
        }
        statusText = UiKit.text(this, "آماده", 11f, UiKit.MUTED)
        st.addView(statusDot); st.addView(statusText)
        titleCol.addView(st)
        top.addView(titleCol)
        top.addView(iconButton("✎") { confirmNewChat() })
        root.addView(top)

        a11yBanner = UiKit.secondaryButton(this, "⚠️ کنترل صفحه خاموش است — برای فعال‌سازی بزنید") { Perms.openA11y(this) }.apply {
            (layoutParams as LinearLayout.LayoutParams).apply { marginStart = dp(14); marginEnd = dp(14) }
        }
        root.addView(a11yBanner)

        // ───── پیام‌ها
        list = UiKit.column(this).apply { setPadding(dp(16), dp(8), dp(16), dp(16)) }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(list)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(scroll)

        // ───── نوار نوشتن
        val composer = UiKit.row(this).apply {
            background = UiKit.rounded(UiKit.SURFACE2, 28, ctx, UiKit.STROKE)
            setPadding(dp(8), dp(6), dp(14), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(12), dp(4), dp(12), dp(14))
            }
        }
        input = EditText(this).apply {
            hint = "از دستیار بپرسید…"; textSize = 15f; typeface = UiKit.font(ctx)
            setTextColor(UiKit.c(UiKit.TEXT)); setHintTextColor(UiKit.c(UiKit.MUTED))
            background = null; maxLines = 5; minHeight = dp(44)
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
        composer.addView(iconButton("🎙", small = true) { dictate() })
        actionBtn = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 18f; typeface = UiKit.bold(ctx)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginStart = dp(4) }
            setOnClickListener { if (input.text.isNullOrBlank()) openVoiceMode() else send() }
        }
        composer.addView(actionBtn)
        root.addView(composer)
        updateAction()

        // ───── لایه‌ی حالت صوتی
        voiceLayer = FrameLayout(this).apply { setBackgroundColor(UiKit.c("#F5060A14")); visibility = View.GONE; isClickable = true }
        bigOrb = OrbView(this).apply { setOnClickListener { voiceListen() } }
        voiceLayer.addView(bigOrb, FrameLayout.LayoutParams(dp(260), dp(260), Gravity.CENTER))
        voiceStatus = UiKit.text(this, "", 16f, UiKit.TEXT).apply { gravity = Gravity.CENTER; setPadding(dp(30), 0, dp(30), 0) }
        voiceLayer.addView(voiceStatus, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { topMargin = dp(210) })
        val close = iconButton("✕") { closeVoiceMode() }
        voiceLayer.addView(close, FrameLayout.LayoutParams(dp(54), dp(54), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(48) })
        frame.addView(voiceLayer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        setContentView(frame)
        renderMessages()
        if (!Perms.mic(this)) ActivityCompat.requestPermissions(this, Perms.runtime, 3)
        if (intent?.getBooleanExtra("voice", false) == true) openVoiceMode()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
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

    private fun iconButton(icon: String, small: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = icon; textSize = if (small) 18f else 20f; gravity = Gravity.CENTER
        setTextColor(UiKit.c(UiKit.TEXT))
        background = UiKit.ripple(android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(if (small) Color.TRANSPARENT else UiKit.c(UiKit.SURFACE))
        })
        val s = UiKit.dp(context, if (small) 40 else 44)
        layoutParams = LinearLayout.LayoutParams(s, s)
        setOnClickListener { onClick() }
    }

    private fun updateAction() {
        val empty = input.text.isNullOrBlank()
        actionBtn.text = if (empty) "〰" else "↑"
        actionBtn.setTextColor(UiKit.c(if (empty) "#04201D" else "#0B1120"))
        actionBtn.background = if (empty) UiKit.gradient(this, 21, UiKit.PRIMARY, UiKit.PRIMARY2)
        else android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Color.WHITE) }
    }

    private fun renderMessages() {
        if (!::list.isInitialized) return
        list.removeAllViews(); liveRow = null
        val msgs = app.chat.messages
        if (msgs.isEmpty()) { renderEmpty(); return }
        msgs.forEach { addBubble(it) }
        if (AgentService.instance?.isRunning == true) showLive("در حال کار…")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderEmpty() {
        val ctx = this
        val box = UiKit.column(this).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 50), 0, 0) }
        box.addView(OrbView(this).apply { static = true; mode = OrbView.Mode.LISTENING }, LinearLayout.LayoutParams(UiKit.dp(ctx, 96), UiKit.dp(ctx, 96)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        box.addView(UiKit.text(this, "چه کمکی از دستم برمی‌آید؟", 22f, isBold = true).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 18), 0, UiKit.dp(ctx, 22)) })
        val ideas = listOf(
            "⏰" to "فردا ساعت هفت صبح زنگ بذار",
            "💬" to "آخرین پیام تلگرامم رو بخون",
            "🎵" to "تو یوتیوب یه آهنگ آرام پخش کن",
            "📶" to "وای‌فای رو خاموش کن"
        )
        ideas.chunked(2).forEach { pair ->
            val r = UiKit.row(this)
            pair.forEach { (e, t) ->
                r.addView(UiKit.column(this, 14).apply {
                    background = UiKit.ripple(UiKit.rounded(UiKit.SURFACE, 18, ctx, UiKit.STROKE))
                    addView(UiKit.text(ctx, e, 18f))
                    addView(UiKit.text(ctx, t, 13f, UiKit.MUTED))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4)) }
                    setOnClickListener { input.setText(t); send() }
                })
            }
            box.addView(r)
        }
        list.addView(box)
    }

    private fun addBubble(m: ChatMessage) {
        val ctx = this
        if (m.role == "user") {
            val tv = UiKit.text(this, m.text, 15f).apply {
                background = UiKit.rounded(UiKit.SURFACE2, 20, ctx)
                setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 10))
                maxWidth = (resources.displayMetrics.widthPixels * 0.78).toInt()
            }
            list.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END; topMargin = UiKit.dp(ctx, 14)
            })
        } else {
            val r = UiKit.row(this).apply { gravity = Gravity.TOP; setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
            r.addView(OrbView(this).apply { static = true; mode = OrbView.Mode.SPEAKING }, LinearLayout.LayoutParams(UiKit.dp(ctx, 28), UiKit.dp(ctx, 28)).apply { marginEnd = UiKit.dp(ctx, 10) })
            val col = UiKit.column(this).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            col.addView(UiKit.text(this, m.text, 15f).apply {
                setTextIsSelectable(true)
            })
            val tools = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 4), 0, 0) }
            tools.addView(UiKit.text(this, "🔊", 14f, UiKit.MUTED).apply {
                setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 10), UiKit.dp(ctx, 4))
                setOnClickListener { app.speaker.speak(m.text) }
            })
            tools.addView(UiKit.text(this, "⧉", 14f, UiKit.MUTED).apply {
                setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4))
                setOnClickListener {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("dastyar", m.text))
                    Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
                }
            })
            col.addView(tools)
            r.addView(col)
            list.addView(r)
        }
    }

    private fun showLive(text: String) {
        if (liveRow == null) {
            val ctx = this
            liveRow = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
            liveRow!!.addView(OrbView(this).apply { mode = OrbView.Mode.THINKING }, LinearLayout.LayoutParams(UiKit.dp(ctx, 28), UiKit.dp(ctx, 28)).apply { marginEnd = UiKit.dp(ctx, 10) })
            liveText = UiKit.text(this, text, 14f, UiKit.MUTED)
            liveRow!!.addView(liveText)
            list.addView(liveRow)
        }
        liveText?.text = text
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setRunning(r: Boolean) {
        statusDot.background = UiKit.rounded(if (r) "#F59E0B" else UiKit.SUCCESS, 4, this)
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
        if (dictating?.isActive == true) { dictating?.cancel(); input.hint = "از دستیار بپرسید…"; return }
        WakeWordService.pause()
        input.hint = "گوش می‌دم…"
        dictating = lifecycleScope.launch {
            try {
                val r = AudioCapture.record(waitForSpeechMs = 8000)
                if (r == null) { input.hint = "چیزی نشنیدم"; return@launch }
                input.hint = "دارم می‌نویسم…"
                val t = GeminiClient(prefs).transcribe(AudioCapture.wav(r.pcm))
                if (t.isNotBlank()) { input.setText(t); input.setSelection(t.length) }
                input.hint = "از دستیار بپرسید…"
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                input.hint = "از دستیار بپرسید…"
                Toast.makeText(this@MainActivity, e.message ?: "خطا", Toast.LENGTH_SHORT).show()
            } finally { WakeWordService.resume(this@MainActivity) }
        }
    }

    private fun openVoiceMode() {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        if (prefs.apiKey.isBlank()) { startActivity(Intent(this, SettingsActivity::class.java)); return }
        val svc = AgentService.instance
        if (svc == null) {
            Toast.makeText(this, "اول «کنترل صفحه» (دسترس‌پذیری) را روشن کنید", Toast.LENGTH_LONG).show()
            Perms.openA11y(this); return
        }
        voiceMode = true
        voiceLayer.visibility = View.VISIBLE
        voiceLayer.alpha = 0f; voiceLayer.animate().alpha(1f).setDuration(220).start()
        if (!svc.sessionActive) svc.startVoiceSession()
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
        voiceLayer.animate().alpha(0f).setDuration(180).withEndAction { voiceLayer.visibility = View.GONE }.start()
    }

    private fun confirmNewChat() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("گفت‌وگوی جدید")
            .setMessage("تاریخچه پاک شود؟")
            .setPositiveButton("پاک کن") { _, _ -> app.chat.clear() }
            .setNegativeButton("نه", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (voiceMode) closeVoiceMode() else super.onBackPressed() }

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
                voiceLayer.animate().alpha(0f).setDuration(220).withEndAction { voiceLayer.visibility = View.GONE }.start()
            } else voiceStatus.text = text
        }
    }
}
