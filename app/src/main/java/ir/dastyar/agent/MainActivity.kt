package ir.dastyar.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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

/**
 * صفحه‌ی اصلی با دو بخش و نوار پایین «خانه / گفت‌وگو / تنظیمات»:
 *  - خانه: گوی زنده‌ی ولورا، وضعیت گفت‌وگوی صوتی و چیپ‌های پیشنهاد؛
 *  - گفت‌وگو: حباب‌ها، کارت‌های «✓ انجام شد» و نوار نوشتن/صدا.
 */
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
    private lateinit var a11yBanner: View
    private var liveRow: LinearLayout? = null
    private var liveText: TextView? = null

    // بخش‌ها و نوار پایین
    private lateinit var homePage: View
    private lateinit var chatPage: View
    private val navItems = mutableListOf<Pair<TextView, android.widget.ImageView>>()
    private var tab = TAB_HOME

    // خانه
    private lateinit var homeOrb: OrbView
    private lateinit var halo: OrbHalo
    private lateinit var eq: EqBars
    private lateinit var homeTitle: TextView
    private lateinit var homeHint: TextView
    private lateinit var homeBadge: TextView
    private lateinit var chatBadge: TextView
    private lateinit var endVoice: TextView
    private var voiceMode = false
    private var voiceState = "idle"
    private var voiceText = ""
    private var running = false
    private var lastStep: String? = null

    private val chatListener: () -> Unit = { runOnUiThread { renderMessages() } }
    private val speakListener: (Boolean) -> Unit = { s ->
        runOnUiThread { if (voiceMode && voiceState != "thinking") { voiceState = if (s) "speaking" else "listening"; renderHome() } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!prefs.onboardingDone) {
            startActivity(Intent(this, OnboardingActivity::class.java)); finish(); return
        }
        voice = VoiceInput(this, prefs)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        window.statusBarColor = UiKit.c(UiKit.BG_DEEP)
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }

        val root = UiKit.column(this).apply { setBackgroundColor(UiKit.c(UiKit.BG_DEEP)) }

        a11yBanner = UiKit.row(this).apply {
            background = UiKit.ripple(UiKit.rounded("#2A2213", 16, ctx, "#66D4AF37"))
            setPadding(dp(14), dp(12), dp(14), dp(12)); minimumHeight = dp(48)
            addView(UiKit.icon(ctx, R.drawable.ic_warning, 20, UiKit.PRIMARY).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10) })
            addView(UiKit.text(ctx, "کنترل صفحه خاموش است؛ برای فعال‌سازی بزنید", 13f).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            isClickable = true; setOnClickListener { Perms.openA11y(ctx) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(14), dp(10), dp(14), 0) }
        }
        root.addView(a11yBanner)

        val pages = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f) }
        homePage = buildHome()
        chatPage = buildChat()
        pages.addView(homePage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        pages.addView(chatPage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(pages)
        root.addView(buildNav())

        setContentView(root)
        tab = savedInstanceState?.getInt("tab", TAB_HOME) ?: TAB_HOME
        showTab(tab, animate = false)
        renderMessages()
        renderHome()
        if (!Perms.mic(this)) ActivityCompat.requestPermissions(this, Perms.runtime, 3)
        if (intent?.getBooleanExtra("voice", false) == true) openVoiceMode()
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("tab", tab) }

    // ───── خانه

    private fun buildHome(): View {
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }
        val page = FrameLayout(this).apply {
            // هاله‌ی گرم پشت گوی (radial-gradient #271c09 در ۴۲٪)
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(UiKit.c("#271C09"), UiKit.c("#00080807"))
                gradientRadius = resources.displayMetrics.widthPixels * 0.62f
                setGradientCenter(0.5f, 0.4f)
            }
        }
        val col = UiKit.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(18), dp(10), dp(18), dp(12)) }
        page.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val top = UiKit.row(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)) }
        top.addView(UiKit.text(this, "ولورا", UiKit.HEADING, UiKit.PRIMARY2, true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        homeBadge = UiKit.liveBadge(this, "آماده", on = false)
        top.addView(homeBadge)
        top.addView(UiKit.iconButton(this, R.drawable.ic_settings, "تنظیمات", filled = false, tint = UiKit.PRIMARY2) { openSettings() }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4) })
        col.addView(top)

        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        val size = minOf((resources.displayMetrics.widthPixels - dp(36)), dp(340))
        val stage = FrameLayout(this)
        halo = OrbHalo(this)
        stage.addView(halo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        homeOrb = OrbView(this).apply {
            brand = true; luxe = true
            contentDescription = "گوی ولورا؛ برای شروع گفت‌وگوی صوتی یا قطع صدا بزنید"
            isClickable = true; isFocusable = true
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); if (voiceMode) voiceListen() else openVoiceMode(this) }
        }
        UiKit.pressScale(homeOrb, 0.96f)
        val orbSize = (size * 0.86f).toInt()
        stage.addView(homeOrb, FrameLayout.LayoutParams(orbSize, orbSize, Gravity.CENTER))
        col.addView(stage, LinearLayout.LayoutParams(size, size))

        eq = EqBars(this)
        col.addView(eq, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(4) })
        homeTitle = UiKit.text(this, "", 20f, UiKit.TEXT, true).apply {
            gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        col.addView(homeTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        homeHint = UiKit.text(this, "", 14f, UiKit.MUTED).apply { gravity = Gravity.CENTER; maxLines = 2 }
        col.addView(homeHint, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        endVoice = UiKit.secondaryButton(this, "پایان گفت‌وگو") { closeVoiceMode() }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10); gravity = Gravity.CENTER_HORIZONTAL }
        }
        col.addView(endVoice)
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        val chips = UiKit.row(this).apply { gravity = Gravity.CENTER }
        listOf(
            Triple(R.drawable.ic_alarm, "زنگ بذار", "یه زنگ بذار برای ساعت "),
            Triple(R.drawable.ic_music, "آهنگ", "یه آهنگ از آهنگ‌های گوشی پخش کن"),
            Triple(R.drawable.ic_phone, "تماس", "به  زنگ بزن")
        ).forEachIndexed { i, (ic, label, prompt) ->
            val chip = UiKit.chip(this, ic, label) { startFromChip(prompt) }
            chips.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4); marginEnd = dp(4) })
            UiKit.fadeInUp(chip, 160L + 60L * i)
        }
        col.addView(chips)
        return page
    }

    /** چیپ: متن آماده در گفت‌وگو، مکان‌نما سر جای خالی و صفحه‌کلید باز. */
    private fun startFromChip(prompt: String) {
        showTab(TAB_CHAT)
        input.setText(prompt)
        val gap = prompt.indexOf("  ")
        input.setSelection(if (gap >= 0) gap + 1 else prompt.length)
        input.requestFocus()
        input.post { getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun renderHome() {
        if (!::homeOrb.isInitialized) return
        val v = HomeStatus.of(if (voiceMode) voiceState else "idle", running, lastStep, prefs.wakeEnabled, prefs.wakePhrase, voiceText)
        homeTitle.text = v.title
        homeHint.text = v.hint
        homeOrb.ambient = v.orb == HomeStatus.Orb.AMBIENT
        homeOrb.mode = when (v.orb) {
            HomeStatus.Orb.LISTENING -> OrbView.Mode.LISTENING
            HomeStatus.Orb.THINKING -> OrbView.Mode.THINKING
            HomeStatus.Orb.SPEAKING -> OrbView.Mode.SPEAKING
            HomeStatus.Orb.WORKING -> OrbView.Mode.WORKING
            HomeStatus.Orb.ERROR -> OrbView.Mode.ERROR
            HomeStatus.Orb.AMBIENT, HomeStatus.Orb.IDLE -> OrbView.Mode.IDLE
        }
        halo.speed = if (v.orb == HomeStatus.Orb.THINKING || v.orb == HomeStatus.Orb.WORKING) 7f else if (v.orb == HomeStatus.Orb.SPEAKING) 2.5f else 1f
        halo.dim = v.orb == HomeStatus.Orb.IDLE
        eq.active = v.eq
        endVoice.visibility = if (voiceMode) View.VISIBLE else View.GONE
        val live = voiceMode || running
        listOf(homeBadge, chatBadge).forEach { b ->
            val fresh = UiKit.liveBadge(this, if (live) "حالت زنده" else "آماده", live)
            b.text = fresh.text; b.background = fresh.background; b.setTextColor(fresh.currentTextColor)
        }
    }

    // ───── گفت‌وگو

    private fun buildChat(): View {
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }
        val page = UiKit.column(this).apply { setBackgroundColor(UiKit.c(UiKit.BG_DEEP)) }
        val top = UiKit.row(this).apply { setPadding(dp(18), dp(8), dp(8), dp(4)); minimumHeight = dp(56) }
        top.addView(UiKit.text(this, "گفت‌وگو", UiKit.HEADING, UiKit.TEXT, true).apply { (this as View).layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10) } })
        chatBadge = UiKit.liveBadge(this, "آماده", on = false)
        top.addView(chatBadge)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(UiKit.iconButton(this, R.drawable.ic_edit, "گفت‌وگوی جدید", filled = false, tint = UiKit.PRIMARY2) { confirmNewChat() })
        page.addView(top)
        page.addView(View(this).apply { setBackgroundColor(UiKit.c("#16F5D27A")); layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1) })

        list = UiKit.column(this).apply { setPadding(dp(16), dp(6), dp(16), dp(16)) }
        scroll = ScrollView(this).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = false
            addView(list)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        page.addView(scroll)

        // نوار نوشتن: دکمه‌ی طلایی صدا | متن | دیکته | ارسال
        val composer = UiKit.row(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(30).toFloat(); setColor(UiKit.c(UiKit.GLASS)); setStroke(dp(1), UiKit.c(UiKit.GLASS_LINE)) }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(12), dp(6), dp(12), dp(10)) }
        }
        voiceBtn = GoldVoiceButton(this).apply { setOnClickListener { openVoiceMode(this) } }
        composer.addView(voiceBtn, LinearLayout.LayoutParams(dp(50), dp(50)))
        input = EditText(this).apply {
            hint = "پیامت رو بنویس…"; textSize = UiKit.BODY; typeface = UiKit.font(ctx)
            setTextColor(UiKit.c(UiKit.TEXT)); setHintTextColor(UiKit.c(UiKit.MUTED))
            background = null; maxLines = 5; minHeight = dp(48)
            setPadding(dp(10), dp(8), dp(10), dp(8))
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
        micBtn = MicButton(this).apply { layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)); setOnClickListener { dictate() } }
        composer.addView(micBtn)
        sendBtn = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_send); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.BG_DEEP))
            val pp = dp(12); setPadding(pp, pp, pp, pp)
            background = UiKit.ripple(GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.PRIMARY2))).apply { shape = GradientDrawable.OVAL })
            contentDescription = "ارسال"; isClickable = true; visibility = View.GONE
            UiKit.pressScale(this, 0.9f)
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); send() }
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(2) }
        }
        composer.addView(sendBtn)
        page.addView(composer)
        return page
    }

    private fun buildNav(): View {
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }
        val nav = UiKit.row(this).apply {
            setBackgroundColor(UiKit.c("#F20A0A0A"))
            setPadding(dp(8), dp(4), dp(8), dp(6))
        }
        val wrap = UiKit.column(this)
        wrap.addView(View(this).apply { setBackgroundColor(UiKit.c("#16F5D27A")) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        wrap.addView(nav)
        listOf(Triple(R.drawable.ic_home, "خانه", TAB_HOME), Triple(R.drawable.ic_chat, "گفت‌وگو", TAB_CHAT), Triple(R.drawable.ic_settings, "تنظیمات", TAB_SETTINGS)).forEach { (ic, label, id) ->
            val item = UiKit.column(this).apply {
                gravity = Gravity.CENTER; minimumHeight = dp(56)
                isClickable = true; isFocusable = true; contentDescription = label
                background = UiKit.ripple(GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(android.graphics.Color.TRANSPARENT) })
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); if (id == TAB_SETTINGS) openSettings() else showTab(id) }
            }
            val icon = UiKit.icon(this, ic, 22, UiKit.MUTED)
            val text = UiKit.text(this, label, 12f, UiKit.MUTED, true).apply { gravity = Gravity.CENTER }
            item.addView(icon.apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL })
            item.addView(text)
            nav.addView(item)
            navItems.add(text to icon)
        }
        return wrap
    }

    private fun showTab(id: Int, animate: Boolean = true) {
        tab = id
        val show = if (id == TAB_CHAT) chatPage else homePage
        val hide = if (id == TAB_CHAT) homePage else chatPage
        hide.visibility = View.GONE
        if (show.visibility != View.VISIBLE) {
            show.visibility = View.VISIBLE
            if (animate && !UiKit.reducedMotion(this)) { show.alpha = 0f; show.animate().alpha(1f).setDuration(220).start() }
        }
        navItems.forEachIndexed { i, (t, ic) ->
            val sel = i == id
            t.setTextColor(UiKit.c(if (sel) UiKit.PRIMARY2 else UiKit.MUTED))
            ic.imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(if (sel) UiKit.PRIMARY2 else UiKit.MUTED))
        }
        if (id == TAB_CHAT) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        else getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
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
        // اگر گفت‌وگوی صوتی وقتی بیرون بودی تمام شده، حالت صوتی هم بسته شود
        if (voiceMode && AgentService.instance?.sessionActive != true) { voiceMode = false; voiceState = "idle" }
        renderHome()
    }

    override fun onPause() {
        super.onPause()
        if (!::list.isInitialized) return
        AgentService.listeners.remove(this)
        app.chat.removeListener(chatListener)
        app.speaker.speakingListeners.remove(speakListener)
        voice.cancel()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
        @Suppress("DEPRECATION") overridePendingTransition(R.anim.screen_enter, R.anim.screen_hold)
    }

    /** خالی: فقط دیکته؛ با متن: دکمه‌ی ارسال (جابه‌جایی نرم). */
    private fun updateAction() {
        val empty = input.text.isNullOrBlank()
        val show = if (empty) micBtn else sendBtn
        val hide = if (empty) sendBtn else micBtn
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
        list.removeAllViews(); liveRow = null
        val msgs = app.chat.messages
        if (msgs.isEmpty()) { renderedCount = 0; renderEmpty(); return }
        val cards = try { ToolCards.assign(msgs.map { it.role to it.time }, ToolCards.parse(prefs.actionLog)) } catch (_: Exception) { emptyMap() }
        // فقط پیام‌های تازه با حرکت وارد می‌شوند
        val fresh = renderedCount
        msgs.forEachIndexed { i, m ->
            val anim = (fresh > 0 && i >= fresh) || (fresh == 0 && msgs.size == 1)
            addBubble(m, anim)
            cards[i]?.forEach { addResultCard(it, anim) }
        }
        renderedCount = msgs.size
        if (AgentService.instance?.isRunning == true) showLive(lastStep ?: "در حال کار…")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderEmpty() {
        val ctx = this
        val box = UiKit.column(this).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 28), 0, 0) }
        val hero = GoldVoiceButton(this).apply { setOnClickListener { openVoiceMode(this) } }
        box.addView(hero, LinearLayout.LayoutParams(UiKit.dp(ctx, 104), UiKit.dp(ctx, 104)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        box.addView(UiKit.text(this, "سلام! امروز چه کاری برات انجام بدم؟", UiKit.HEADING, isBold = true).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 16), 0, UiKit.dp(ctx, 4)) })
        box.addView(UiKit.text(this, "روی نشان طلایی بزن و حرف بزن، یا بنویس.", 14f, UiKit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, UiKit.dp(ctx, 20)) })
        val ideas = listOf(
            R.drawable.ic_alarm to "فردا ساعت هفت صبح زنگ بذار",
            R.drawable.ic_chat to "آخرین پیام تلگرامم رو بخون",
            R.drawable.ic_music to "یه آهنگ آروم از آهنگ‌های گوشی پخش کن",
            R.drawable.ic_phone to "به مامان زنگ بزن و بپرس شام چی داریم"
        )
        var k = 0
        ideas.chunked(2).forEach { pair ->
            val r = UiKit.row(this)
            pair.forEach { (ic, t) ->
                val cardView = UiKit.column(this, 14).apply {
                    background = UiKit.ripple(GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(UiKit.c("#8C1F1B14"), UiKit.c("#8015130F"))).apply {
                        cornerRadius = UiKit.dp(ctx, 20).toFloat(); setStroke(UiKit.dp(ctx, 1), UiKit.c(UiKit.STROKE))
                    })
                    minimumHeight = UiKit.dp(ctx, 100)
                    addView(UiKit.tile(ctx, ic))
                    addView(UiKit.text(ctx, t, 13f, UiKit.TEXT).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(UiKit.dp(ctx, 5), UiKit.dp(ctx, 5), UiKit.dp(ctx, 5), UiKit.dp(ctx, 5)) }
                    isClickable = true; contentDescription = t
                    UiKit.pressScale(this, 0.97f)
                    setOnClickListener { input.setText(t); send() }
                }
                r.addView(cardView)
                UiKit.fadeInUp(cardView, 80L + 50L * k++)
            }
            box.addView(r)
        }
        list.addView(box)
        UiKit.fadeInUp(hero)
    }

    /** آواتار کوچک ولورا: کره‌ی طلایی ۲۴dp با هاله */
    private fun avatar(): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(UiKit.c("#FFFACB"), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.GOLD_DARK))
            gradientRadius = UiKit.dp(this@MainActivity, 18).toFloat(); setGradientCenter(0.3f, 0.3f)
        }
        elevation = UiKit.dp(this@MainActivity, 3).toFloat()
        if (android.os.Build.VERSION.SDK_INT >= 28) { outlineSpotShadowColor = UiKit.c(UiKit.PRIMARY); outlineAmbientShadowColor = UiKit.c(UiKit.PRIMARY) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 24), UiKit.dp(this@MainActivity, 24)).apply { marginEnd = UiKit.dp(this@MainActivity, 8); topMargin = UiKit.dp(this@MainActivity, 4) }
    }

    private fun addBubble(m: ChatMessage, animate: Boolean = false) {
        val ctx = this
        val maxW = (resources.displayMetrics.widthPixels * 0.78).toInt()
        if (m.role == "user") {
            val tv = UiKit.text(this, m.text, UiKit.BODY, UiKit.PRIMARY2).apply {
                background = GradientDrawable().apply { cornerRadius = UiKit.dp(ctx, 16).toFloat(); setColor(UiKit.c("#1CD4AF37")); setStroke(UiKit.dp(ctx, 1), UiKit.c("#40D4AF37")) }
                setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 14), UiKit.dp(ctx, 10))
                maxWidth = maxW
                setTextIsSelectable(true)
            }
            list.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END; topMargin = UiKit.dp(ctx, 14)
            })
            if (animate) UiKit.fadeInUp(tv)
        } else {
            val r = UiKit.row(this).apply { gravity = Gravity.TOP; setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
            r.addView(avatar())
            val col = UiKit.column(this).apply {
                background = GradientDrawable().apply { cornerRadius = UiKit.dp(ctx, 16).toFloat(); setColor(UiKit.c(UiKit.GLASS)); setStroke(UiKit.dp(ctx, 1), UiKit.c(UiKit.GLASS_LINE)) }
                setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 10), UiKit.dp(ctx, 6), 0)
            }
            col.addView(UiKit.text(this, m.text, UiKit.BODY).apply { setTextIsSelectable(true); maxWidth = maxW })
            val tools = UiKit.row(this).apply { gravity = Gravity.END }
            tools.addView(UiKit.iconButton(this, R.drawable.ic_volume, "خواندن با صدا", filled = false, tint = UiKit.MUTED) { app.speaker.speak(m.text) }.apply { layoutParams = LinearLayout.LayoutParams(UiKit.dp(ctx, 40), UiKit.dp(ctx, 40)) })
            tools.addView(UiKit.iconButton(this, R.drawable.ic_copy, "کپی متن", filled = false, tint = UiKit.MUTED) {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("velora", m.text))
                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
            }.apply { layoutParams = LinearLayout.LayoutParams(UiKit.dp(ctx, 40), UiKit.dp(ctx, 40)) })
            col.addView(tools)
            r.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            list.addView(r)
            if (animate) UiKit.fadeInUp(r)
        }
    }

    /** کارت نتیجه‌ی ابزار: «✓ انجام شد — زنگ ساعت» و نام فنی کوچک زیرش */
    private fun addResultCard(card: ToolCards.Card, animate: Boolean) {
        val ctx = this
        val box = UiKit.column(this).apply {
            background = GradientDrawable().apply { cornerRadius = UiKit.dp(ctx, 16).toFloat(); setColor(UiKit.c("#0922C55E")); setStroke(UiKit.dp(ctx, 1), UiKit.c("#3322C55E")) }
            setPadding(UiKit.dp(ctx, 13), UiKit.dp(ctx, 9), UiKit.dp(ctx, 13), UiKit.dp(ctx, 9))
            contentDescription = "انجام شد: ${card.title}"
        }
        box.addView(UiKit.text(this, "✓ انجام شد — ${card.title}", 13f, UiKit.SUCCESS, true))
        box.addView(UiKit.text(this, card.detail, 11f, UiKit.MUTED).apply {
            typeface = android.graphics.Typeface.MONOSPACE; textDirection = View.TEXT_DIRECTION_LTR; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        })
        list.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = UiKit.dp(ctx, 32); topMargin = UiKit.dp(ctx, 8)
        })
        if (animate) UiKit.fadeInUp(box, 120)
    }

    private fun showLive(text: String) {
        if (liveRow == null) {
            val ctx = this
            liveRow = UiKit.row(this).apply { gravity = Gravity.TOP; setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
            liveRow!!.addView(avatar())
            val bubble = UiKit.row(this).apply {
                background = GradientDrawable().apply { cornerRadius = UiKit.dp(ctx, 16).toFloat(); setColor(UiKit.c(UiKit.GLASS)); setStroke(UiKit.dp(ctx, 1), UiKit.c(UiKit.GLASS_LINE)) }
                setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 8), UiKit.dp(ctx, 12), UiKit.dp(ctx, 8))
            }
            bubble.addView(TypingDots(this))
            liveText = UiKit.text(this, text, 13f, UiKit.MUTED).apply { setPadding(UiKit.dp(ctx, 8), 0, 0, 0); maxLines = 2 }
            bubble.addView(liveText)
            liveRow!!.addView(bubble)
            list.addView(liveRow)
        }
        liveText?.text = text
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setRunning(r: Boolean) {
        running = r
        if (!r) { liveRow?.let { list.removeView(it) }; liveRow = null; lastStep = null }
        renderHome()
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
        val idleHint = "پیامت رو بنویس…"
        if (dictating?.isActive == true) { dictating?.cancel(); input.hint = idleHint; micBtn.recording = false; return }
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
                if (t.isNotBlank()) { input.setText(t); input.setSelection(t.length); input.hint = idleHint }
                else { input.hint = TurnFallback.DIDNT_GET; Toast.makeText(this@MainActivity, TurnFallback.DIDNT_GET, Toast.LENGTH_SHORT).show() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                input.hint = idleHint
                Toast.makeText(this@MainActivity, e.message ?: "خطا", Toast.LENGTH_SHORT).show()
            } finally { micBtn.recording = false; WakeWordService.resume(this@MainActivity) }
        }
    }

    /** گفت‌وگوی صوتی روی گوی خانه (از هر جای اپ) */
    private fun openVoiceMode(from: View? = null) {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        if (prefs.apiKey.isBlank()) { startActivity(Intent(this, SettingsActivity::class.java)); return }
        val svc = AgentService.instance
        if (svc == null) {
            Toast.makeText(this, "اول «کنترل صفحه» (دسترس‌پذیری) را روشن کنید", Toast.LENGTH_LONG).show()
            Perms.openA11y(this); return
        }
        if (tab != TAB_HOME) showTab(TAB_HOME)
        voiceMode = true; voiceState = "listening"; voiceText = ""
        renderHome()
        if (!UiKit.reducedMotion(this) && from !== homeOrb) {
            homeOrb.scaleX = 0.6f; homeOrb.scaleY = 0.6f; homeOrb.alpha = 0.4f
            homeOrb.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(480).setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).withLayer().start()
        }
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
        voiceMode = false; voiceState = "idle"
        AgentService.instance?.endVoiceSession(userStopped = true)
        renderHome()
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
    override fun onBackPressed() {
        when {
            voiceMode -> closeVoiceMode()
            tab == TAB_CHAT -> showTab(TAB_HOME)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ───── رویدادهای سرویس
    override fun onServiceStateChanged(connected: Boolean) { runOnUiThread { a11yBanner.visibility = if (connected) View.GONE else View.VISIBLE } }
    override fun onStep(text: String) { runOnUiThread { lastStep = text; showLive(text); if (voiceMode) { voiceState = "thinking"; voiceText = text }; renderHome() } }
    override fun onRunning(running: Boolean) { runOnUiThread { setRunning(running) } }
    override fun onReply(text: String) { runOnUiThread { if (voiceMode) { voiceText = text; renderHome() } } }
    override fun onLevel(level: Float) { runOnUiThread { if (voiceMode) { homeOrb.level = level; eq.level = level } } }
    override fun onVoiceState(state: String, text: String) {
        runOnUiThread {
            if (state == "idle") {
                // گفت‌وگو خودش بسته شد (خداحافظی یا سکوت)
                voiceMode = false; voiceState = "idle"
            } else {
                if (!voiceMode && state == "listening") voiceMode = true
                voiceState = state; voiceText = text
            }
            renderHome()
        }
    }

    companion object {
        const val TAB_HOME = 0
        const val TAB_CHAT = 1
        const val TAB_SETTINGS = 2
    }
}
