package ir.dastyar.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * 2.21: خانه = گوی زنده + متن لحظه‌ای + چیپ‌های هوشمند؛ کارت‌های اقدام قدم‌به‌قدم و کارت تأیید داخل صفحه.
 * گفت‌وگوها با کشیدن به بالا (یا دکمه‌ی بالا)؛ تنظیمات از آیکون بالا.
 * ۲.۲۹.۲: هر دو صفحه از طرح تأییدشده (VeloraMainScreen / VeloraChatScreen، همان کلاس‌هایی که ScreenRenderTest می‌کشد)؛
 * اُرب = نشان سربرگ که هنگام گفت‌وگوی صوتی به وسط می‌آید؛ شخصی‌سازی (VeloraLook) روی هر دو صفحه.
 */
class MainActivity : AppCompatActivity(), AgentService.Listener {
    companion object { private const val REQ_HISTORY = 7316 }

    private val app get() = DastyarApp.app
    private val prefs get() = app.prefs
    private lateinit var voice: VoiceInput
    private fun dp(v: Int) = UiKit.dp(this, v)
    private val reduced get() = UiKit.reducedMotion(this)

    // ───── صفحه‌ها (۲.۲۹.۲)
    private lateinit var look: VeloraLook.Look
    private lateinit var main: VeloraMainScreen
    private lateinit var chat: VeloraChatScreen
    private lateinit var homePage: View
    private lateinit var chatPage: View
    /** لمس/لرزش‌ها روی ریشه‌ی خانه (جای گوی قدیمی) */
    private val homeOrb: View get() = main.root
    private val homeInput get() = main.input
    private val input get() = chat.input
    private lateinit var cardsBox: LinearLayout
    private lateinit var edgeGlow: EdgeGlowView
    private lateinit var sheetLayer: FrameLayout
    private var sheetFor: Long = -1L

    private var page = 0
    private var voiceState = "idle"
    private var running = false
    private var liveHeard = ""
    private val board = TaskBoard()
    private var prompt: ConfirmPrompt? = null
    private val shownCards = HashSet<String>()

    private val chatListener: () -> Unit = { runOnUiThread { renderMessages(); renderTranscript() } }
    private val speakListener: (Boolean) -> Unit = { s ->
        runOnUiThread {
            if (s && voiceState != "speaking" && AgentService.instance?.sessionActive != true) setStatus("speaking")
            else if (!s && voiceState == "speaking" && AgentService.instance?.sessionActive != true) setStatus(if (running) "thinking" else "idle")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // ۲.۲۶ (#6): پنجره‌ی شروع با نشان ولورا (Theme.Dastyar.Launch)؛ خود صفحه با تم عادی
        setTheme(R.style.Theme_Dastyar)
        super.onCreate(savedInstanceState)
        if (!prefs.onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java)); finish(); return
        }
        voice = VoiceInput(this, prefs)
        // ۲.۲۹.۲: لبه‌تا‌لبه؛ جای نوار وضعیت و ناوبری از WindowInsets (هرگز عدد ثابت)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        look = VeloraLook.load(this)
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.rgb(3, 3, 3)) }
        rootFrame = frame
        buildHome(); buildChat()
        frame.addView(homePage, FrameLayout.LayoutParams(-1, -1))
        frame.addView(chatPage, FrameLayout.LayoutParams(-1, -1))
        // ۲.۲۶ (#8): نور طلایی لبه‌ی صفحه هنگام گوش دادن + کارت تأیید پایین صفحه
        edgeGlow = EdgeGlowView(this)
        frame.addView(edgeGlow, FrameLayout.LayoutParams(-1, -1))
        sheetLayer = FrameLayout(this).apply { visibility = View.GONE }
        sheetLayer.setOnApplyWindowInsetsListener { v, ins ->
            val b = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(ins).getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, b.top, 0, b.bottom); ins
        }
        frame.addView(sheetLayer, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        showPage(savedInstanceState?.getInt("page") ?: intent.getIntExtra("velora_tab", 0).coerceIn(0, 1), animate = false)
        renderMessages()
        renderHome()
        if (!Perms.mic(this)) ActivityCompat.requestPermissions(this, Perms.runtime, 3)
        if (intent?.getBooleanExtra("voice", false) == true) homePage.post { startVoice() }
    }

    // ───────────── ساخت صفحه‌ها

    private fun buildHome() {
        main = VeloraMainScreen(this, look, object : VeloraMainScreen.Callbacks() {
            override fun settings() = openSettings()
            override fun chat() = showPage(1)
            override fun stop() = stopTask("main header stop button")
            override fun emblem() = orbTapped()
            override fun orbTap() = orbTapped()
            // ۲.۳۲.۱۲ §30: لمس پرده دیگر گفت‌وگو را نمی‌بندد (لاگ ۲.۳۲.۱۱: پنج بستن ناخواسته از scrimTap)؛ همه‌ی لمس‌ها از orbGesture
            override fun scrimTap() {}
            override fun orbGesture(downMs: Long, pointers: Int, touchMajorDp: Float, size: Float, inOrb: Boolean) = orbTouched(downMs, pointers, touchMajorDp, size, inOrb)
            override fun weather() { runTask("هوای الان ${prefs.weatherCity} چطوره؟") }
            override fun weatherLong() = askWeatherCity()
            // ۲.۲۹.۳: کارت آهنگ هنگام پخش هم کاری می‌کند؛ دیسک پخش‌کننده‌ی مکث‌شده‌ی اپ دیگر را ادامه می‌دهد (MusicTap)
            override fun music() = musicTap(card = true)
            override fun musicToggle() = musicTap(card = false)
            override fun alarm() { if (!IosHome.openAlarms(this@MainActivity)) Toast.makeText(this@MainActivity, "اپ ساعت باز نشد", Toast.LENGTH_SHORT).show() }
            override fun shortcut(s: HomeWidgets.Shortcut) = this@MainActivity.shortcut(s)
            override fun mic() = startVoice()
            override fun send() { performHaptic(); sendHome() }
            override fun a11y() = A11yCheck.guide(this@MainActivity)
        })
        homePage = main.root
        cardsBox = UiKit.column(this).apply { setPadding(0, 0, 0, dp(8)) }
        main.taskBox.addView(cardsBox, FrameLayout.LayoutParams(-1, -2))
        homeInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { updateHomeAction() }
        })
    }

    private fun performHaptic() { homeOrb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }

    private fun buildChat() {
        val ctx = this
        chat = VeloraChatScreen(this, look, object : VeloraChatScreen.Callbacks() {
            // ۲.۳۰: منوی ≡ طبق پیش‌نمایش تأییدشده‌ی v2 (پنل کشویی از چپ روی گفت‌وگوی محو)
            override fun menu(anchor: View) = openDrawer()
            // ۲.۲۹.۳ (تصمیم کاربر): چرخ‌دنده‌ی گفت‌وگو «شخصی‌سازی» را باز می‌کند؛ تنظیمات کامل از چرخ‌دنده‌ی صفحه‌ی اصلی
            override fun settings() = openPersonalize()
            override fun home() = showPage(0)
            // میکروفون: لمس = دیکته در همین کادر؛ نگه داشتن = گفت‌وگوی صوتی
            override fun mic() = dictate()
            override fun micLong() { chat.mic.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); showPage(0); startVoice() }
            override fun send() {
                if (input.text.isNullOrBlank()) {
                    input.requestFocus(); getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(input, 0); return
                }
                chat.mic.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); this@MainActivity.send()
            }
            override fun copy(text: String) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("velora", text))
                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
            }
            override fun speak(text: String) { app.speaker.speak(text) }
        })
        chatPage = chat.root.apply { visibility = View.GONE; isClickable = true }
    }

    // ───────────── صفحه‌ها و حرکت

    private fun showPage(index: Int, animate: Boolean = true) {
        page = index
        if (index == 1) {
            chatPage.visibility = View.VISIBLE
            renderMessages()
            if (animate && !reduced) {
                chatPage.translationY = homePage.height.coerceAtLeast(dp(400)).toFloat()
                chatPage.animate().translationY(0f).setDuration(340).setInterpolator(android.view.animation.OvershootInterpolator(0.6f)).start()
            } else chatPage.translationY = 0f
            chat.scrollToEnd()
        } else {
            input.clearFocus()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
            if (animate && !reduced && chatPage.visibility == View.VISIBLE) {
                chatPage.animate().translationY(chatPage.height.toFloat()).setDuration(260)
                    .setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
                    .withEndAction { chatPage.visibility = View.GONE; chatPage.translationY = 0f }.start()
            } else chatPage.visibility = View.GONE
        }
    }

    private var downY = 0f; private var downX = 0f; private var downT = 0L

    /** کشیدن به بالا در خانه ← گفت‌وگوها؛ کشیدن به پایین در بالای گفت‌وگوها ← خانه. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = ev.rawY; downX = ev.rawX; downT = ev.eventTime }
            MotionEvent.ACTION_UP -> {
                // کارت تأیید باز است یا اُرب بیرون است: کشیدن صفحه را عوض نمی‌کند
                if (::sheetLayer.isInitialized && sheetLayer.visibility == View.VISIBLE) return super.dispatchTouchEvent(ev)
                if (::main.isInitialized && main.orb.t > 0f) return super.dispatchTouchEvent(ev)
                val dy = ev.rawY - downY; val dx = ev.rawX - downX
                val quick = ev.eventTime - downT < 700
                if (quick && kotlin.math.abs(dy) > dp(90) && kotlin.math.abs(dx) < kotlin.math.abs(dy) * 0.7f) {
                    if (page == 0 && dy < 0 && (!main.taskBox.isShown || !main.taskBox.canScrollVertically(1))) { showPage(1); return super.dispatchTouchEvent(ev) }
                    if (page == 1 && dy > 0 && !chat.scroll.canScrollVertically(-1)) { showPage(0); return super.dispatchTouchEvent(ev) }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (!::homePage.isInitialized) return
        if (intent?.hasExtra("velora_tab") == true) showPage(intent.getIntExtra("velora_tab", 0).coerceIn(0, 1))
        if (intent?.getBooleanExtra("voice", false) == true) { showPage(0); startVoice() }
    }

    override fun onResume() {
        super.onResume()
        if (!::homePage.isInitialized) return
        // ۲.۲۹.۳: صفحه‌ی اصلی جلوست ← گوی شناور کنار می‌رود (اگر گفت‌وگو باز است، نشان سربرگ اُرب می‌شود)
        VeloraUi.setForeground(true)
        // شخصی‌سازی عوض شد: صفحه‌ها با ظاهر تازه ساخته شوند
        if (VeloraLook.load(this) != look) { recreate(); return }
        AgentService.listeners.add(this)
        app.chat.addListener(chatListener)
        app.speaker.speakingListeners.add(speakListener)
        refreshA11yBanner()
        val svc = AgentService.instance
        running = svc?.isRunning == true
        if (!running && board.active != null) board.finish(success = true, now = System.currentTimeMillis())
        prompt = svc?.overlay?.pendingPrompt()
        if (svc?.sessionActive != true) awaitingFollowUp = false
        loadOrbArt()
        voiceState = when {
            svc?.sessionActive == true -> voiceState.takeIf { it != "idle" } ?: "listening"
            running -> "thinking"
            else -> "idle"
        }
        if (prefs.wakeEnabled) WakeWordService.start(this)
        renderMessages()
        renderHome()
        homePage.removeCallbacks(widgetTick); homePage.post(widgetTick)
        loadWeather()
    }

    override fun onPause() {
        findBar?.dismiss()
        super.onPause()
        // ۲.۲۹.۳: کاربر بیرون رفت ← از این لحظه گوی شناور (دست‌به‌دست اگر گفت‌وگو باز است)
        VeloraUi.setForeground(false)
        if (!::homePage.isInitialized) return
        AgentService.listeners.remove(this)
        app.chat.removeListener(chatListener)
        app.speaker.speakingListeners.remove(speakListener)
        voice.cancel()
        homePage.removeCallbacks(widgetTick)
        // ۲.۳۲.۱۲ §29: تأیید دستی نیست (فقط صدا)؛ کارت شناور تأیید هم نیست
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (drawer != null) closeDrawer() else if (page == 1) showPage(0) else super.onBackPressed() }

    // ───────────── ۲.۳۰: منوی ≡ (VeloraDrawerView)
    private lateinit var rootFrame: FrameLayout
    private var drawer: VeloraDrawerView? = null

    private fun openDrawer() {
        if (drawer != null) return
        val src = chat.root
        // عکس محو گفت‌وگو پشت پنل (۱/۴ اندازه، همان boxBlur اُرب؛ RenderEffect در همه‌ی نسخه‌ها نیست)
        val bm = try {
            val w = (src.width / 4).coerceAtLeast(1); val h = (src.height / 4).coerceAtLeast(1)
            android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                val c = android.graphics.Canvas(b); c.scale(w.toFloat() / src.width, h.toFloat() / src.height); src.draw(c); VeloraLook.boxBlur(b, 2f)
            }
        } catch (_: Throwable) { null }
        val need = try { SettingsState.needTotal(SettingsEnvReader.read(this, look, 0)) } catch (_: Throwable) { 0 }
        val ins = androidx.core.view.ViewCompat.getRootWindowInsets(rootFrame)?.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        val v = VeloraDrawerView(this, need, BuildConfig.VERSION_NAME, object : VeloraDrawerView.Callbacks {
            override fun newChat() = closeDrawer { if (app.chat.messages.isNotEmpty()) confirmNewChat() else Toast.makeText(this@MainActivity, "گفت‌وگو همین حالا خالی است", Toast.LENGTH_SHORT).show() }
            override fun home() = closeDrawer { showPage(0) }
            override fun personalize() = closeDrawer { openPersonalize() }
            override fun memory() = closeDrawer { SettingsDialogs.memory(this@MainActivity) }
            override fun history() = closeDrawer { @Suppress("DEPRECATION") startActivityForResult(Intent(this@MainActivity, ChatHistoryActivity::class.java), REQ_HISTORY) }
            override fun scheduled() = closeDrawer { startActivity(Intent(this@MainActivity, ir.dastyar.agent.schedule.ui.ScheduledTasksActivity::class.java)) }
            override fun actionLog() = closeDrawer { SettingsDialogs.actionLog(this@MainActivity) }
            override fun settings() = closeDrawer { openSettings() }
            override fun about() = closeDrawer { startActivity(Intent(this@MainActivity, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_SECTION, "info")) }
            override fun close() = closeDrawer()
        }).apply {
            backdrop = bm; accent = look.accent; insetTop = ins?.top ?: 0; insetBottom = ins?.bottom ?: 0
            open = if (UiKit.reducedMotion(this@MainActivity)) 1f else 0f
        }
        drawer = v
        rootFrame.addView(v, FrameLayout.LayoutParams(-1, -1))
        if (v.open < 1f) android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = android.view.animation.DecelerateInterpolator(1.6f); addUpdateListener { v.open = it.animatedValue as Float }
        }.start()
    }

    private fun closeDrawer(then: () -> Unit = {}) {
        val v = drawer ?: return then()
        drawer = null
        if (UiKit.reducedMotion(this)) { rootFrame.removeView(v); then(); return }
        android.animation.ValueAnimator.ofFloat(v.open, 0f).apply {
            duration = 200; addUpdateListener { v.open = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { rootFrame.removeView(v) } })
        }.start()
        then()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
        @Suppress("DEPRECATION") overridePendingTransition(if (reduced) 0 else R.anim.screen_enter, if (reduced) 0 else R.anim.screen_hold)
    }

    private fun openPersonalize() { startActivity(Intent(this, PersonalizeActivity::class.java)) }

    // ───────────── خانه: وضعیت، متن، کارت‌ها، ابزارک‌ها

    private fun renderHome() {
        if (!::homePage.isInitialized) return
        main.setRunning(running)
        setStatus(voiceState, haptics = false)
        renderTranscript()
        renderCards()
        renderChips()
    }

    private fun setStatus(state: String, haptics: Boolean = true) {
        val was = voiceState
        voiceState = state
        if (haptics && state != was && !reduced) {
            if (state == "listening") homeOrb.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            else if (was == "listening") homeOrb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        val shownState = if (running && state != "speaking" && state != "error" && state != "listening") "thinking" else state
        val color = when (shownState) { "listening", "idle" -> UiKit.SUCCESS; "error" -> UiKit.DANGER; else -> UiKit.PRIMARY2 }
        // ۲.۳۲.۱۴ §54 (OrbPlace): جای اُرب فقط از حرف صاحب گوشی (صدا زدن/شروع حرف ⇒ وسط؛ پایان حرف ⇒ سربرگ)
        if (state == "idle" || state == "error") { awaitingFollowUp = false; orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.IDLE) }
        val out = orbPlace == OrbPlace.P.CENTER
        // ۲.۳۲.۱۴ §55 (StatusText): متن وضعیت هر حالت فقط یک جا (اُرب وسط ⇒ زیر اُرب؛ اُرب در سربرگ ⇒ خط وضعیت)
        // (سربرگ همان متن را دارد ولی هم‌زمان با بیرون آمدن اُرب محو می‌شود ⇒ هر لحظه یک متن؛ StatusText.view)
        main.setStatus(StatusText.label(shownState), if (color == UiKit.SUCCESS) VeloraSpec.TEXT.getValue("status").color else if (color == UiKit.PRIMARY2) main.accentColor else UiKit.c(color))
        main.orb.mode = when (state) { "speaking" -> VeloraOrbLayer.Mode.SPEAKING; "thinking" -> VeloraOrbLayer.Mode.THINKING; else -> VeloraOrbLayer.Mode.LISTENING }
        main.orb.status = StatusText.label(shownState)
        main.orb.statusColor = if (state == "listening" || state == "idle") VeloraSpec.TEXT.getValue("status").color else if (state == "error") UiKit.c(UiKit.DANGER) else main.accentColor
        main.orb.dotColor = if (state == "listening" || state == "idle") VeloraSpec.DOT_COLOR else main.orb.statusColor
        main.orb.show(out)
        if (::edgeGlow.isInitialized) edgeGlow.set(state, main.orb.level)
        main.wave.active = state == "listening" || state == "speaking"
    }

    /** آخرین حرف کاربر (در ۱۰ دقیقه‌ی اخیر) و جواب ولورا بعد از آن. */
    private fun renderTranscript() {
        if (!::main.isInitialized) return
        val msgs = app.chat.messages
        val now = System.currentTimeMillis()
        val lastUser = msgs.indexOfLast { it.role == "user" }
        val fresh = lastUser >= 0 && now - msgs[lastUser].time < 10 * 60_000
        val you = when {
            liveHeard.isNotBlank() -> liveHeard
            fresh -> msgs[lastUser].text
            else -> ""
        }
        val reply = if (fresh && liveHeard.isBlank()) msgs.drop(lastUser + 1).lastOrNull { it.role != "user" }?.text.orEmpty() else ""
        // درشت و سفید = آخرین جواب ولورا (هنگام گوش دادن: همان چیزی که شنیده می‌شود)؛
        // زیرنویس طلایی = نتیجه‌ی آخرین کار (یا مرحله‌ی کار در جریان)، وگرنه راهنمای شروع
        val big = when {
            liveHeard.isNotBlank() -> liveHeard
            reply.isNotBlank() -> reply
            you.isNotBlank() -> you
            else -> ""
        }
        if (big.isBlank()) main.setBig(if (voiceState == "listening") "بگو، گوش می‌دم" else "چی کار کنم برات؟", dim = true)
        else main.setBig(big.take(160), dim = false)
        val lastDone = board.finished.filter { now - it.finishedAt < 30 * 60_000 }.maxByOrNull { it.finishedAt }
        main.setSub(when {
            running && board.active != null -> board.subtitle(board.active!!)
            prompt != null -> TaskBoard.WAITING_CONFIRM
            lastDone != null -> if (lastDone.success) "${lastDone.title.trimEnd('.', '،')} انجام شد." else "${lastDone.title.trimEnd('.', '،')} انجام نشد."
            big.isBlank() -> if (prefs.wakeEnabled) "بگو «${prefs.wakePhrase.ifBlank { "ولورا" }}» یا روی میکروفون بزن" else "برای شروع، روی میکروفون بزن"
            else -> ""
        })
        // اُرب: متنی که شنیده شد (این نسخه صدا را بعد از پایان جمله به متن تبدیل می‌کند)، وگرنه وضعیت لحظه‌ای سرویس
        // ۲.۳۲.۱۴ §55: خط دوم زیر اُرب فقط حرف کاربر یا سؤال ولورا، هرگز متن وضعیت دوم («گوش می‌دم…» + «دارم گوش می‌دم…»)
        main.orb.partial = StatusText.second(liveHeard, liveStatusText).takeIf { it != main.orb.status }.orEmpty()
    }

    /** متن لحظه‌ای وضعیت از سرویس («دارم گوش می‌دم…»، «بفرمایید…») */
    private var liveStatusText = ""

    private fun kindIcon(k: TaskKind): Int = when (k) {
        TaskKind.ALARM -> R.drawable.ic_alarm
        TaskKind.MUSIC -> R.drawable.ic_music
        TaskKind.MESSAGE -> R.drawable.ic_chat
        TaskKind.CALL -> R.drawable.ic_phone
        TaskKind.WIFI -> R.drawable.ic_wifi
        TaskKind.APP -> R.drawable.ic_layers
        TaskKind.CAMERA -> R.drawable.ic_sparkle
        TaskKind.FILE -> R.drawable.ic_copy
        TaskKind.LIGHT -> R.drawable.ic_sparkle
        TaskKind.TASK -> R.drawable.ic_touch
    }

    private fun renderCards() {
        cardsBox.removeAllViews()
        renderSheet()
        board.active?.let { addCard("a${it.id}", activeCard(it)) }
        val now = System.currentTimeMillis()
        // ۲.۲۹.۱: بیکار، نتیجه‌ی آخرین کار در زیرنویس طلایی است؛ کارت‌های انجام‌شده فقط هنگام کار (همه در «گفت‌وگوها» هست)
        if (running) board.finished.filter { now - it.finishedAt < 30 * 60_000 }.take(3).forEach { addCard("d${it.id}", doneCard(it, now)) }
    }

    /** ورود فنری کارت تازه (با «حذف انیمیشن‌ها» بی‌حرکت). */
    private fun addCard(key: String, v: View) {
        cardsBox.addView(v)
        if (shownCards.add(key) && !reduced) {
            v.alpha = 0f; v.translationY = dp(28).toFloat(); v.scaleX = 0.96f; v.scaleY = 0.96f
            v.animate().alpha(if (key.startsWith("d")) 0.6f else 1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(420)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.3f)).start()
        } else if (key.startsWith("d")) v.alpha = 0.6f
    }

    private fun cardShell(): LinearLayout = UiKit.column(this, 16).apply {
        background = UiKit.rounded(UiKit.SURFACE, 22, this@MainActivity, UiKit.STROKE)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
    }

    private fun cardHeader(icon: Int, title: String, small: String): LinearLayout = UiKit.row(this).apply {
        addView(UiKit.tile(this@MainActivity, icon, 34).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10) })
        addView(UiKit.text(this@MainActivity, title, 15f, UiKit.TEXT, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (small.isNotBlank()) addView(UiKit.text(this@MainActivity, small, 12f, UiKit.MUTED).apply { maxLines = 1; setPadding(dp(8), 0, 0, 0) })
    }

    private fun stepRow(s: TaskBoard.Step): LinearLayout {
        val r = UiKit.row(this).apply { setPadding(0, dp(9), 0, 0) }
        val size = dp(20)
        val ind: View = when (s.state) {
            TaskBoard.StepState.RUNNING -> ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
                indeterminateTintList = ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2)); isIndeterminate = true
            }
            else -> TextView(this).apply {
                gravity = Gravity.CENTER; textSize = 11f; typeface = UiKit.bold(this@MainActivity)
                when (s.state) {
                    TaskBoard.StepState.DONE -> { text = "✓"; setTextColor(UiKit.c(UiKit.SUCCESS)); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(UiKit.c("#2222C55E")) } }
                    TaskBoard.StepState.FAILED -> { text = "✕"; setTextColor(UiKit.c(UiKit.DANGER)); background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(UiKit.c("#22EF4444")) } }
                    else -> { text = ""; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(dp(1), UiKit.c(UiKit.STROKE)) } }
                }
            }
        }
        r.addView(ind, LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(10) })
        r.addView(UiKit.text(this, s.label, 14f, if (s.state == TaskBoard.StepState.PENDING) UiKit.MUTED else UiKit.TEXT).apply {
            maxLines = 2; layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        return r
    }

    private fun activeCard(c: TaskBoard.Card): View {
        val card = cardShell()
        card.addView(cardHeader(kindIcon(c.kind), c.title, c.app))
        val steps = if (c.steps.isEmpty() || c.thinking) c.steps + TaskBoard.Step(WaitText.THINKING, TaskBoard.StepState.RUNNING) else c.steps
        steps.takeLast(TaskBoard.MAX_STEPS).forEach { card.addView(stepRow(it)) }
        // نوار پیشرفت طلایی
        val f = board.progress(c)
        val bar = LinearLayout(this).apply {
            background = UiKit.rounded(UiKit.SURFACE2, 2, this@MainActivity)
            layoutParams = LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(14) }
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            weightSum = 1f
        }
        bar.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT, intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.GOLD_DARK))).apply { cornerRadius = dp(2).toFloat() }
        }, LinearLayout.LayoutParams(0, -1, f))
        card.addView(bar)
        // توقف همیشه در دسترس
        card.addView(UiKit.row(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0)
            addView(UiKit.text(this@MainActivity, "توقف", 13f, UiKit.MUTED, true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8)); minHeight = dp(40); gravity = Gravity.CENTER
                background = UiKit.ripple(UiKit.rounded("#00000000", 14, this@MainActivity, UiKit.STROKE))
                contentDescription = "توقف کار"; isClickable = true
                setOnClickListener { stopTask("task card stop button") }
            })
        })
        return card
    }

    /** ۲.۳۲.۱۲ §29: کارت تأیید پایین صفحه برداشته شد (صاحب پروژه: تأیید فقط با صدا)؛ اگر لایه‌ای باز مانده بود بسته می‌شود */
    private fun renderSheet() { hideSheet() }

    private fun hideSheet() {
        if (!::sheetLayer.isInitialized || sheetLayer.visibility != View.VISIBLE) return
        sheetFor = -1L
        val sheet = sheetLayer.getChildAt(1)
        if (reduced || sheet == null) { sheetLayer.visibility = View.GONE; sheetLayer.removeAllViews(); return }
        sheetLayer.getChildAt(0)?.animate()?.alpha(0f)?.setDuration(200)?.start()
        sheet.animate().translationY(sheet.height.toFloat().coerceAtLeast(dp(300).toFloat())).setDuration(240)
            .withEndAction { if (sheetFor == -1L) { sheetLayer.visibility = View.GONE; sheetLayer.removeAllViews() } }.start()
    }

    private fun doneCard(c: TaskBoard.Card, now: Long): View {
        val card = cardShell().apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
        val row = UiKit.row(this)
        row.addView(TextView(this).apply {
            text = if (c.success) "✓" else "✕"; gravity = Gravity.CENTER; textSize = 14f
            setTextColor(UiKit.c(if (c.success) UiKit.SUCCESS else UiKit.DANGER))
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(UiKit.c(if (c.success) "#1A22C55E" else "#1AEF4444")) }
        }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })
        row.addView(UiKit.text(this, c.title + if (c.success) "" else " (نشد)", 15f, UiKit.TEXT, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(UiKit.text(this, TimeAgo.fa(now - c.finishedAt), 12f, UiKit.MUTED).apply { setPadding(dp(8), 0, 0, 0) })
        card.addView(row)
        card.contentDescription = c.title
        return card
    }

    /** ۲.۲۶ (#7) / ۲.۲۹.۲: ابزارک‌ها فقط وقتی کاری در جریان نیست؛ هنگام کار کارت اقدام جای چهار کارت. */
    private fun renderChips() {
        main.setBusy(running || prompt != null)
        if (running || prompt != null) return
        refreshClock(); refreshMusic()
    }

    private fun refreshClock() {
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        val next = try { getSystemService(android.app.AlarmManager::class.java)?.nextAlarmClock?.triggerTime } catch (_: Throwable) { null }
        main.setClock(HomeWidgets.clock(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE)), IosHome.persianDate(now))
        main.setAlarm(HomeWidgets.alarmLabel(now, next), next != null)
    }

    private fun refreshMusic() {
        val np = IosHome.nowPlaying(this)
        val full = np?.title ?: "چیزی پخش نمی‌شود"
        // «عنوان – خواننده» در دو خط (عنوان‌ها با TrackTitle از «???» پاک شده‌اند)
        val artist = if (np != null && full.contains(" – ")) "— " + full.substringAfter(" – ") else if (np == null) "برای پخش بزنید" else ""
        main.setMusic(full.substringBefore(" – "), artist, np?.playing == true, np == null)
    }

    private val widgetTick = object : Runnable {
        override fun run() {
            if (!::main.isInitialized) return
            if (!running && prompt == null) { refreshClock(); refreshMusic() }
            homePage.postDelayed(this, 15_000L)
        }
    }

    private fun showWeather(wx: HomeWidgets.Weather?, city: String) {
        if (wx == null) { main.setWeather("—", city, isDay(null)); return }
        main.setWeather(wx.tempFa, "${wx.label} - $city", isDay(wx.isDay))
    }

    private fun isDay(d: Boolean?) = d ?: java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) in 6..17

    private fun loadWeather(force: Boolean = false) {
        val city = prefs.weatherCity
        showWeather(HomeWidgets.parseCurrent(prefs.weatherCacheJson).takeIf { prefs.weatherCacheCity == city }, city)
        lifecycleScope.launch { showWeather(IosHome.weather(prefs, force), city) }
    }

    private fun askWeatherCity() {
        val f = UiKit.input(this, "مثلاً: شیراز", prefs.weatherCity)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("شهر برای هوا").setView(f)
            .setPositiveButton("ذخیره") { _, _ -> prefs.weatherCity = f.text.toString(); loadWeather(force = true) }
            .setNegativeButton("لغو", null).show()
    }

    /**
     * ۲.۲۹.۳ (تصمیم کاربر): میان‌برهای گرد (تماس / آهنگ / زنگ / پیام) همان لحظه گوش می‌دهند و ولورا یک سؤال کوتاه
     * می‌پرسد («به کی زنگ بزنم؟»)؛ جواب با الگوی همان میان‌بر درخواست کامل می‌شود (ShortcutAsk).
     */
    private fun shortcut(s: HomeWidgets.Shortcut) {
        // ۲.۳۲.۱۴ §46 (ScreenTap): وسط کار در جریان یا حرف ولورا، دکمه‌ی میان‌بر گفت‌وگو را نمی‌بندد؛ فقط اُرب به سربرگ می‌رود
        val svc0 = AgentService.instance
        // ۲.۳۲.۱۵ §74: وقتی ولورا فقط گوش می‌دهد هم لمس میان‌بر فقط اُرب را برمی‌گرداند (تصمیم صاحب پروژه ۱۲:۴۴)
        if (ShortcutWhileListening.decide(svc0?.sessionActive == true, svc0?.sessionActive == true, running, app.speaker.isSpeaking) == ShortcutWhileListening.D.DOCK) {
            AudioDiag.log("session", "shortcut ${s.name} tapped while a task runs / Velora speaks → orb docked, conversation kept (§46)")
            orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.TAP_DOCK); setStatus(voiceState, haptics = false)
            return
        }
        val ask = ShortcutAsk.of(s)
        val svc = readyForVoice() ?: return
        liveHeard = ""; awaitingFollowUp = false; orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.WAKE)
        liveStatusText = ask.question
        setStatus("listening")
        renderTranscript()
        svc.startVoiceAsk(ask)
    }

    /** ۲.۲۹.۳: کارت آهنگ / دیسک پخش (MusicTap) */
    private fun musicTap(card: Boolean) {
        val np = IosHome.nowPlaying(this)
        val own = np?.own == true
        val other = np != null && !own && np.playing
        val action = if (card) MusicTap.card(own, other) else MusicTap.disc(own, other)
        when (action) {
            MusicTap.Action.OWN_TOGGLE, MusicTap.Action.MEDIA_KEY_TOGGLE -> IosHome.toggleMusic(this)
            MusicTap.Action.MEDIA_KEY_PLAY_THEN_FALLBACK -> {
                // پخش‌کننده‌ی مکث‌شده‌ی اپ دیگر (آخرین جلسه‌ی رسانه) با کلید PLAY ادامه می‌دهد؛ اگر چیزی شروع نشد، «آهنگ بذار»
                IosHome.mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
                homePage.postDelayed({
                    if (IosHome.nowPlaying(this) == null) runTask(HomeWidgets.shortcutRequest(HomeWidgets.Shortcut.MUSIC))
                    refreshMusic()
                }, MusicTap.RESUME_CHECK_MS)
            }
            MusicTap.Action.OPEN_PLAYER -> if (!IosHome.openMusicApp(this, prefs.musicApp)) IosHome.toggleMusic(this)
            MusicTap.Action.ASK_MUSIC -> shortcut(HomeWidgets.Shortcut.MUSIC)
        }
        homePage.postDelayed({ refreshMusic() }, 400)
    }

    private fun updateHomeAction() { main.inputText(!homeInput.text.isNullOrBlank()) }

    private fun sendHome() {
        val t = homeInput.text.toString().trim()
        if (t.isEmpty()) return
        if (!runTask(t)) return
        homeInput.setText("")
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(homeInput.windowToken, 0)
    }

    // ───────────── گفت‌وگوها

    private var renderedCount = -1
    private fun renderMessages() {
        if (!::chat.isInitialized) return
        val msgs = app.chat.messages
        chat.setMessages(msgs)
        renderedCount = msgs.size
        if (AgentService.instance?.isRunning == true) chat.showLive("در حال کار…")
        chat.scrollToEnd()
    }

    private fun showLive(text: String) { if (::chat.isInitialized) chat.showLive(text) }

    // ───────────── اقدام‌ها

    private fun send() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        // متن فقط وقتی پاک می‌شود که کار واقعاً شروع شد (قبلاً بدون کلید/دسترس‌پذیری متن گم می‌شد)
        if (runTask(t)) input.setText("")
    }

    /** false = کار شروع نشد (کلید یا دسترس‌پذیری نیست)؛ متن تایپ‌شده پاک نمی‌شود. */
    private fun runTask(t: String): Boolean {
        if (prefs.apiKey.isBlank()) {
            Toast.makeText(this, "اول کلید Gemini را در تنظیمات وارد کنید", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SettingsActivity::class.java)); return false
        }
        val svc = AgentService.instance
        if (svc == null) { A11yCheck.guide(this); return false }
        liveHeard = ""
        svc.startTask(t, fromApp = true)
        showLive(WaitText.THINKING)
        return true
    }

    private fun stopTask(source: String) {
        AgentService.instance?.stopAgent("متوقف شد.", source)
        prompt = null
        homeOrb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        renderHome()
    }

    private var dictating: kotlinx.coroutines.Job? = null

    /** دیکته‌ی متن: تا وقتی حرف می‌زنی ضبط می‌کند و بعد با Gemini به متن تبدیل می‌شود */
    private fun dictate() {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        val hint = "از ولورا بپرسید..."
        if (dictating?.isActive == true) { dictating?.cancel(); input.hint = hint; chat.mic.glowing = false; chat.wave.active = false; return }
        WakeWordService.pause()
        input.hint = "گوش می‌دم…"
        chat.mic.glowing = true; chat.wave.active = true
        chat.mic.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        dictating = lifecycleScope.launch {
            try {
                val r = AudioCapture.record(waitForSpeechMs = 8000, onLevel = { lv -> runOnUiThread { chat.mic.level = lv; chat.wave.push(lv) } })
                chat.mic.glowing = false; chat.wave.active = false
                chat.mic.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (r == null) { input.hint = "چیزی نشنیدم"; return@launch }
                input.hint = "دارم می‌نویسم…"
                val t = GeminiClient(prefs).transcribe(AudioCapture.wavForStt(r.pcm))
                if (t.isNotBlank()) { input.setText(t); input.setSelection(t.length); input.hint = hint }
                else { input.hint = TurnFallback.DIDNT_GET; Toast.makeText(this@MainActivity, TurnFallback.DIDNT_GET, Toast.LENGTH_SHORT).show() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                input.hint = hint
                Toast.makeText(this@MainActivity, e.message ?: "خطا", Toast.LENGTH_SHORT).show()
            } finally {
                chat.mic.glowing = false; chat.wave.active = false
                // فوکوسی که ضبط برای مکث اپ دیگر گرفت (۲.۲۴) پس داده شود
                if (AgentService.instance?.sessionActive != true) try { MediaFocus.release(this@MainActivity) } catch (_: Exception) {}
                WakeWordService.resume(this@MainActivity)
            }
        }
    }

    /** گفت‌وگوی صوتی همین‌جا: نشان سربرگ به وسط صفحه می‌آید و اُرب می‌شود. */
    /** مجوز میکروفون، کلید و دسترس‌پذیری؛ null = آماده نیست (کاربر با Toast می‌داند چرا) */
    private fun readyForVoice(): AgentService? {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return null }
        if (prefs.apiKey.isBlank()) {
            // ۲.۲۹.۳: قبلاً بی‌صدا تنظیمات باز می‌شد
            Toast.makeText(this, "اول کلید Gemini را در تنظیمات وارد کنید", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SettingsActivity::class.java)); return null
        }
        val svc = AgentService.instance
        if (svc == null) {
            // ۲.۳۰.۲: پیام درست برای «روشن ولی اجرا نمی‌شود» (خاموش/روشن) و «خاموش» (با راهنمای تنظیمات محدودشده)
            A11yCheck.guide(this); return null
        }
        return svc
    }

    private fun startVoice() {
        val svc = readyForVoice() ?: return
        liveHeard = ""; awaitingFollowUp = false; orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.WAKE)
        setStatus("listening")
        renderTranscript()
        if (!svc.sessionActive && !svc.startVoiceSession()) {
            setStatus("idle")
            Toast.makeText(this, "الان نمی‌شه گوش بدم (وسط تماس یا ثبت صدا)", Toast.LENGTH_SHORT).show()
        }
    }

    /** تپ روی گوی (OrbTap): حرف می‌زند ← قطع؛ فکر می‌کند و کاری در جریان است ← توقف کار؛ گفت‌وگو باز ← پایان؛ بیکار ← شروع. */
    /** ۲.۳۲.۱۲ §30: کاربر اُرب را با لمس کوتاه به جای نشان فرستاد؛ گفت‌وگو/کار ادامه دارد (تا پایان گفت‌وگو یا شروع تازه) */
    private var orbPlace = OrbPlace.P.DOCK

    private fun orbTouched(downMs: Long, pointers: Int, touchMajorDp: Float, size: Float, inOrb: Boolean) {
        val svc = AgentService.instance
        val active = svc?.sessionActive == true || running || app.speaker.isSpeaking
        val d = OrbTouch.decide(OrbTouch.In(downMs, pointers, touchMajorDp, size, sessionOrTask = active, orbOut = main.orb.isOut))
        AudioDiag.log("session", "orb touch ${if (inOrb) "orb" else "backdrop"} ${downMs}ms pointers=$pointers major=${"%.0f".format(java.util.Locale.US, touchMajorDp)}dp size=${"%.2f".format(java.util.Locale.US, size)} active=$active → ${d.name.lowercase()}")
        when (d) {
            OrbTouch.D.IGNORE -> {}
            OrbTouch.D.DOCK -> {
                orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.TAP_DOCK); setStatus(voiceState, haptics = false)
                // ۲.۳۲.۱۳ §40: اولین لمس کوتاه ⇒ یک بار برای همیشه «لمس طولانی یعنی توقف.» (بین دو نوبت گفته می‌شود، نه وسط حرف)
                if (OrbHint.decide(app.prefs.orbHintSaid, d)) svc?.requestOrbHint()
            }
            OrbTouch.D.STOP -> {
                if (!inOrb) return
                homeOrb.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (app.speaker.isSpeaking) app.speaker.stop()
                orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.IDLE)
                if (running) stopTask("orb long-press") else { svc?.stopAgent("متوقف شد.", "orb long-press (session)"); setStatus("idle"); renderTranscript() }
            }
            OrbTouch.D.START -> if (inOrb) startVoice()
        }
    }

    private fun orbTapped() {
        // ۲.۳۲.۱۲ §30: نشان سربرگ وسط گفت‌وگو/کار (اُرب جمع‌شده) ⇒ اُرب برمی‌گردد پایین؛ هرگز توقف با لمس کوتاه
        val svcA = AgentService.instance
        if (orbPlace == OrbPlace.P.DOCK && (svcA?.sessionActive == true || running)) { orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.TAP_EMBLEM); setStatus(voiceState, haptics = false); return }
        val svc = AgentService.instance
        when (OrbTap.decide(app.speaker.isSpeaking, svc?.sessionActive == true, voiceState, running)) {
            OrbTap.Action.STOP_SPEAKING -> app.speaker.stop()
            OrbTap.Action.STOP_TASK -> stopTask("orb tap while a task is thinking")
            OrbTap.Action.END_SESSION -> { AudioDiag.log("session", "orb tap → end conversation (voice=$voiceState running=$running)"); svc?.endVoiceSession(userStopped = true); setStatus("idle"); renderTranscript() }
            OrbTap.Action.START -> startVoice()
        }
    }

    /** ۲.۲۹.۳: نوبت تمام شد و گفت‌وگو فقط منتظر حرف بعدی است (اُرب در سربرگ) */
    private var awaitingFollowUp = false

    /** گوی انتخابی کاربر برای اُرب وسط (نشان ولورا = null) */
    private var orbArtId: String? = null
    private fun loadOrbArt() {
        val id = OrbArt.currentId()
        if (id == orbArtId) return
        orbArtId = id
        val d = (resources.displayMetrics.widthPixels * VeloraSpec.ORB_LISTEN_D_FRAC_W).toInt()
        main.setOrbArt(OrbArt.centreOrb(this, d, id))
    }

    // ───────────── ۲.۳۲.۱۶ §85–§86: گفت‌وگوی بازشده از تاریخچه (و رفتن به پیام پیداشده)
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_HISTORY || resultCode != RESULT_OK || data == null) return
        if (data.getLongExtra(ChatHistoryActivity.EXTRA_ID, 0L) != ChatStore.CURRENT_ID) { app.memory.startThread(); board.clearFinished() }
        renderHome(); renderMessages(); showPage(1)
        val idx = data.getIntExtra(ChatHistoryActivity.EXTRA_MSG, -1)
        val q = data.getStringExtra(ChatHistoryActivity.EXTRA_QUERY).orEmpty()
        if (::chat.isInitialized && q.isNotBlank()) chat.root.post { findInChat(q, idx) }
    }

    private var findBar: android.widget.PopupWindow? = null

    /** ۲.۳۲.۱۶ §86: نوار جست‌وجوی داخل گفت‌وگو (↑ ↓ و «۳ از ۱۲»؛ × می‌بندد) */
    private fun findInChat(q: String, startIndex: Int) {
        findBar?.dismiss()
        val hits = FaSearch.inChat(q, app.chat.messages.map { it.text })
        if (hits.isEmpty()) return
        var pos = hits.indexOf(startIndex).takeIf { it >= 0 } ?: (hits.size - 1)
        val d = resources.displayMetrics.density
        val gold = android.graphics.Color.rgb(243, 202, 93)
        val counter = android.widget.TextView(this).apply { setTextColor(android.graphics.Color.rgb(240, 230, 210)); textSize = 14f; typeface = VeloraType.medium(this@MainActivity); setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0) }
        fun show() { counter.text = FaSearch.counter(pos, hits.size); chat.highlightMessage(hits[pos], q) }
        fun btn(t: String, desc: String, go: () -> Unit) = android.widget.TextView(this).apply {
            text = t; setTextColor(gold); textSize = 20f; contentDescription = desc; setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt()); setOnClickListener { go() }
        }
        val bar = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = android.graphics.drawable.GradientDrawable().apply { setColor(android.graphics.Color.rgb(22, 20, 16)); cornerRadius = 18 * d; setStroke((1 * d).toInt(), android.graphics.Color.argb(120, 243, 202, 93)) }
            addView(android.widget.TextView(this@MainActivity).apply { text = q; setTextColor(gold); textSize = 14f; maxWidth = (140 * d).toInt(); isSingleLine = true; setPadding((14 * d).toInt(), 0, 0, 0) })
            addView(counter)
            addView(btn("↑", "نتیجه‌ی قبلی") { pos = FaSearch.step(pos, hits.size, up = true); show() })
            addView(btn("↓", "نتیجه‌ی بعدی") { pos = FaSearch.step(pos, hits.size, up = false); show() })
            addView(btn("×", "بستن جست‌وجو") { findBar?.dismiss() })
        }
        val pw = android.widget.PopupWindow(bar, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, false)
        pw.setOnDismissListener { if (::chat.isInitialized) chat.clearHighlights(); findBar = null }
        findBar = pw
        pw.showAtLocation(chat.root, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL, 0, (96 * d).toInt())
        show()
    }

    private fun confirmNewChat() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("گفت‌وگوی جدید")
            .setMessage("گفت‌وگوی تازه شروع شود؟ این گفت‌وگو بایگانی می‌شود؛ ولورا حافظه و گفت‌وگوهای قبلی را فراموش نمی‌کند.")
            // ۲.۳۲.۱۴ §56: رشته‌ی تازه؛ حافظه و تاریخچه می‌مانند (قبلاً chat.clear + memory.clearConversation همه را پاک می‌کرد)
            .setPositiveButton("شروع کن") { _, _ -> app.chat.newThread(); app.memory.startThread(); board.clearFinished(); renderHome() }
            .setNegativeButton("نه", null)
            .show()
    }

    // ───────────── رویدادهای سرویس

    override fun onServiceStateChanged(connected: Boolean) { runOnUiThread { if (::main.isInitialized) refreshA11yBanner() } }

    /**
     * ۲.۳۰.۲: بنر «کنترل صفحه» از یک منبع (A11yCheck): خاموش، یا روشن ولی اجرا نمی‌شود (متن جدا). در چند ثانیه‌ی اول بعد از
     * شروع فرایند (اندروید هنوز سرویس را وصل می‌کند) بنر نشان داده نمی‌شود و یک بار دیگر بررسی می‌شود.
     */
    private fun refreshA11yBanner() {
        val st = A11yCheck.state(this)
        A11yCheck.logIfChanged(this, st)
        main.showA11y(st == A11yCheck.State.DISABLED || st == A11yCheck.State.ENABLED_NOT_RUNNING, A11yCheck.bannerText(st))
        if (st == A11yCheck.State.STARTING) homePage.postDelayed({ if (::main.isInitialized && !isFinishing) refreshA11yBanner() }, 2500)
    }

    override fun onTaskStart(request: String) {
        runOnUiThread { liveHeard = ""; lastSuccess = true; board.start(request, System.currentTimeMillis()); running = true; renderHome() }
    }

    override fun onStep(text: String) {
        runOnUiThread {
            showLive(text)
            val before = board.active
            board.step(StepLabels.clean(text))
            if (board.active != before) { renderCards(); renderTranscript() }
        }
    }

    override fun onAction(tool: String, desc: String, result: String, app: String) {
        runOnUiThread { board.action(tool, desc, result, app); renderCards(); renderTranscript() }
    }

    /** ۲.۳۲.۱۲ §29: تأیید دستی نیست؛ سرویس دیگر کارت تأیید نمی‌فرستد */
    override fun onConfirm(prompt: ConfirmPrompt?) {}

    override fun onRunning(running: Boolean) {
        runOnUiThread {
            this.running = running
            if (!running) {
                chat.hideLive()
                if (board.active != null) board.finish(success = lastSuccess, now = System.currentTimeMillis())
                if (voiceState == "thinking") setStatus("idle", haptics = false)
            }
            renderHome()
        }
    }

    private var lastSuccess = true

    override fun onTaskResult(text: String, success: Boolean) {
        runOnUiThread {
            lastSuccess = success
            if (success && board.active != null && !reduced) homeOrb.performHapticFeedback(
                if (android.os.Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    override fun onReply(text: String) { runOnUiThread { liveHeard = ""; renderTranscript() } }

    /** ۲.۳۰: متن زنده‌ی حرف کاربر زیر اُرب (همان جای «متن شنیده‌شده»؛ ظاهر بی‌تغییر) */
    override fun onPartialTranscript(text: String) { runOnUiThread { if (voiceState == "listening" && text.isNotBlank()) { liveHeard = text; renderTranscript() } } }

    /** ۲.۲۹.۳: بیدارباش داخل اپ ← نشان سربرگ همین لحظه اُرب می‌شود (گوی شناور نشان داده نمی‌شود) */
    override fun onWake() { runOnUiThread { liveHeard = ""; awaitingFollowUp = false; orbPlace = OrbPlace.next(orbPlace, OrbPlace.E.WAKE); setStatus("listening"); renderTranscript() } }

    override fun onLevel(level: Float) { runOnUiThread { main.wave.push(level); main.orb.level = level; edgeGlow.set(voiceState, level) } }

    override fun onVoiceState(state: String, text: String) {
        runOnUiThread {
            // متن نوبت «فکر کردن» همان حرف کاربر است (به‌جز جمله‌های وضعیت که با … تمام می‌شوند)
            if (state == "thinking" && text.isNotBlank() && !text.trim().endsWith("…")) { liveHeard = text.trim(); }
            if (state == "listening") liveHeard = ""
            liveStatusText = if ((text.trim().endsWith("…") || (state == "listening" && text.trim().endsWith("؟"))) && state != "speaking") text.trim() else if (state == "idle") "" else liveStatusText
            awaitingFollowUp = OrbPresence.awaiting(awaitingFollowUp, voiceState, state, text, fresh = false)
            orbPlace = OrbPlace.next(orbPlace, OrbPlace.event(voiceState, state, text, OrbPresence.SPEECH_ONSET_TEXT))
            setStatus(state)
            renderTranscript()
        }
    }
}
