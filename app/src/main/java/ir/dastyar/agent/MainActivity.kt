package ir.dastyar.agent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * 2.21: خانه = گوی زنده + متن لحظه‌ای + چیپ‌های هوشمند؛ کارت‌های اقدام قدم‌به‌قدم و کارت تأیید داخل صفحه.
 * گفت‌وگوها با کشیدن به بالا (یا دستگیره‌ی پایین)؛ تنظیمات از آیکون بالا.
 */
class MainActivity : AppCompatActivity(), AgentService.Listener {

    private val app get() = DastyarApp.app
    private val prefs get() = app.prefs
    private lateinit var voice: VoiceInput
    private fun dp(v: Int) = UiKit.dp(this, v)
    private val reduced get() = UiKit.reducedMotion(this)

    // ───── گفت‌وگوها
    private lateinit var chatPage: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var voiceBtn: GoldVoiceButton
    private lateinit var sendBtn: android.widget.ImageView
    private lateinit var micBtn: MicButton
    private lateinit var chatWave: LuxeHome.Wave
    private var renderedCount = 0
    private var liveRow: LinearLayout? = null
    private var liveText: TextView? = null

    // ───── خانه
    private lateinit var homePage: LinearLayout
    private lateinit var homeScroll: ScrollView
    private lateinit var a11yBanner: View
    private lateinit var settingsBtn: View
    private lateinit var stopBtn: View
    private lateinit var orbBox: FrameLayout
    private lateinit var homeOrb: VeloraOrb
    private lateinit var miniHeader: LinearLayout
    private lateinit var miniOrb: VeloraOrb
    private lateinit var miniSub: TextView
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var youText: TextView
    private lateinit var replyText: TextView
    /** ۲.۲۹.۱: ردیف زیرنویس طلایی (خط ـ نتیجه‌ی کار ـ خط) و موج زنده‌ی نوار پایین */
    private lateinit var replyRow: View
    private lateinit var homeWave: LuxeHome.Wave
    private lateinit var cardsBox: LinearLayout
    private lateinit var chipsBox: LinearLayout
    private lateinit var handle: LinearLayout
    private lateinit var widgets: IosHome.Widgets
    private lateinit var edgeGlow: EdgeGlowView
    private lateinit var sheetLayer: FrameLayout
    private var sheetFor: Long = -1L
    private lateinit var liveCard: LinearLayout
    private lateinit var liveStatus: TextView
    private lateinit var endVoiceBtn: View
    private lateinit var homeInput: EditText
    private lateinit var homeMic: View
    private lateinit var homeSend: View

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
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val frame = FrameLayout(this).apply { setBackgroundColor(UiKit.c("#0A0A0C")) }
        // ۲.۲۶ (#7): زمینه‌ی نرم و محو پشت کارت‌های شیشه‌ای
        // ۲.۲۹.۱: مشکی با موج‌های نور طلایی بالا و پایین (طرح تازه‌ی صفحه‌ی اصلی)
        frame.addView(LuxeHome.Backdrop(this), FrameLayout.LayoutParams(-1, -1))
        homePage = buildHome()
        chatPage = buildChat()
        frame.addView(homePage, FrameLayout.LayoutParams(-1, -1))
        frame.addView(chatPage, FrameLayout.LayoutParams(-1, -1))
        // ۲.۲۶ (#8): نور طلایی لبه‌ی صفحه هنگام گوش دادن + کارت تأیید پایین صفحه
        edgeGlow = EdgeGlowView(this)
        frame.addView(edgeGlow, FrameLayout.LayoutParams(-1, -1))
        sheetLayer = FrameLayout(this).apply { visibility = View.GONE }
        frame.addView(sheetLayer, FrameLayout.LayoutParams(-1, -1))
        setContentView(frame)
        showPage(savedInstanceState?.getInt("page") ?: intent.getIntExtra("velora_tab", 0).coerceIn(0, 1), animate = false)
        renderMessages()
        renderHome()
        if (!Perms.mic(this)) ActivityCompat.requestPermissions(this, Perms.runtime, 3)
        if (intent?.getBooleanExtra("voice", false) == true) homeOrb.post { startVoice() }
    }

    // ───────────── ساخت صفحه‌ها

    private fun buildHome(): LinearLayout {
        val ctx = this
        val root = UiKit.column(this)
        // ۲.۲۹.۱: نوار بالا — لوگوی تازه‌ی VELORA وسط؛ تنظیمات و گفت‌وگوها گرد با حلقه‌ی طلایی در چپ؛ (لوگوی کوچک و «ولورا»ی بالا-راست حذف شد)
        fun goldRound(res: Int, desc: String, onClick: () -> Unit) = UiKit.iconButton(this, res, desc, filled = false, tint = UiKit.PRIMARY2, onClick = onClick).apply {
            background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            val pp = dp(14); setPadding(pp, pp, pp, pp)
        }
        val top = FrameLayout(this).apply { setPadding(dp(14), dp(10), dp(14), 0) }
        val logoH = dp(if (resources.configuration.screenHeightDp < 640) 92 else 112)
        top.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.velora_logo); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "ولورا؛ برای شروع گفت‌وگوی صوتی بزنید"
            isClickable = true; setOnClickListener { orbTapped() }
        }, FrameLayout.LayoutParams(logoH, logoH, Gravity.CENTER_HORIZONTAL))
        val topLeft = UiKit.row(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val topEnd = FrameLayout(this)
        settingsBtn = goldRound(R.drawable.ic_settings, "تنظیمات") { openSettings() }
        stopBtn = goldRound(R.drawable.ic_close, "توقف کار") { stopTask() }.apply { visibility = View.GONE }
        topEnd.addView(settingsBtn, FrameLayout.LayoutParams(dp(52), dp(52)))
        topEnd.addView(stopBtn, FrameLayout.LayoutParams(dp(52), dp(52)))
        topLeft.addView(topEnd, LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(8) })
        topLeft.addView(goldRound(R.drawable.ic_chat, "گفت‌وگوها") { showPage(1) }, LinearLayout.LayoutParams(dp(52), dp(52)))
        top.addView(topLeft, FrameLayout.LayoutParams(-2, -2, Gravity.LEFT or Gravity.TOP))
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        a11yBanner = UiKit.row(this).apply {
            background = UiKit.ripple(UiKit.rounded("#2A2213", 16, ctx, "#66D4AF37"))
            setPadding(dp(14), dp(12), dp(14), dp(12)); minimumHeight = dp(48)
            addView(UiKit.icon(ctx, R.drawable.ic_warning, 20, UiKit.PRIMARY).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10) })
            addView(UiKit.text(ctx, "کنترل صفحه خاموش است؛ برای فعال‌سازی بزنید", 13f).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            isClickable = true; setOnClickListener { Perms.openA11y(ctx) }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(6), dp(14), 0) }
        }
        root.addView(a11yBanner)

        val body = UiKit.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, 0, 0, dp(16)) }
        // گوی بزرگ (حدود یک‌سوم صفحه) با هاله‌ی طلایی
        val edge = dp((resources.configuration.screenHeightDp * .30f).toInt().coerceIn(180, 300))
        orbBox = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, edge + dp(16)); visibility = View.GONE }
        orbBox.addView(View(this).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT; gradientRadius = edge * .5f
                colors = intArrayOf(UiKit.c("#33D4AF37"), UiKit.c("#00D4AF37"))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(edge, edge, Gravity.CENTER))
        homeOrb = VeloraOrb(this).apply {
            contentDescription = "گوی ولورا؛ برای شروع یا توقف گفت‌وگوی صوتی بزنید"
            isClickable = true; isFocusable = true
            setOnClickListener { orbTapped() }
        }
        orbBox.addView(homeOrb, FrameLayout.LayoutParams(edge, edge, Gravity.CENTER))
        body.addView(orbBox)

        // سرصفحه‌ی کار: گوی کوچک + «دارم انجامش می‌دم»
        miniHeader = UiKit.row(this).apply {
            setPadding(dp(22), dp(10), dp(22), dp(6)); visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        miniOrb = VeloraOrb(this).apply { mode = OrbView.Mode.THINKING; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        miniHeader.addView(miniOrb, LinearLayout.LayoutParams(dp(62), dp(62)).apply { marginEnd = dp(12) })
        val mcol = UiKit.column(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        mcol.addView(UiKit.text(this, "دارم انجامش می‌دم", 16f, UiKit.TEXT, true))
        miniSub = UiKit.text(this, "", 13f, UiKit.MUTED)
        mcol.addView(miniSub)
        miniHeader.addView(mcol)
        body.addView(miniHeader)

        // خط وضعیت با نقطه‌ی سبز
        val st = UiKit.row(this).apply {
            gravity = Gravity.CENTER; setPadding(dp(16), dp(6), dp(16), dp(6))
            background = UiKit.rounded("#99100E0A", 20, ctx, "#33D4AF37")
        }
        statusDot = View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) } }
        statusText = UiKit.text(this, "", 16f, UiKit.SUCCESS, true)
        st.addView(statusDot); st.addView(statusText)
        body.addView(FrameLayout(this).apply { addView(st, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER)) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // متن لحظه‌ای: حرف کاربر درشت، جواب ولورا طلایی زیرش
        // ۲.۲۹.۱: آخرین جواب ولورا درشت و سفید؛ زیرنویس طلایی نتیجه‌ی آخرین کار بین دو خط باریک طلایی
        youText = UiKit.text(this, "", if (resources.configuration.screenWidthDp < 360) 19f else 23f, UiKit.TEXT).apply {
            typeface = android.graphics.Typeface.create(UiKit.font(ctx), android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER; setPadding(dp(24), dp(14), dp(24), 0); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.15f)
        }
        replyText = UiKit.text(this, "", 15f, UiKit.PRIMARY2).apply { gravity = Gravity.CENTER; setPadding(dp(10), 0, dp(10), 0); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        // ۲.۲۶ (#8): متن زنده‌ی گفت‌وگو روی کارت شیشه‌ای + دکمه‌ی ✕ پایان گفت‌وگو
        liveCard = UiKit.column(this).apply { setPadding(0, dp(6), 0, dp(14)) }
        liveStatus = UiKit.text(this, "", 12f, UiKit.PRIMARY2).apply { gravity = Gravity.CENTER; visibility = View.GONE; setPadding(dp(20), dp(8), dp(20), 0) }
        liveCard.addView(liveStatus, LinearLayout.LayoutParams(-1, -2))
        liveCard.addView(youText, LinearLayout.LayoutParams(-1, -2))
        replyRow = UiKit.row(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0)
            addView(LuxeHome.rule(ctx, toStart = false), LinearLayout.LayoutParams(0, dp(8), 1f))
            addView(replyText, LinearLayout.LayoutParams(-2, -2))
            addView(LuxeHome.rule(ctx, toStart = true), LinearLayout.LayoutParams(0, dp(8), 1f))
        }
        liveCard.addView(replyRow, LinearLayout.LayoutParams(-1, -2))
        body.addView(liveCard, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(6), dp(16), 0) })
        endVoiceBtn = UiKit.iconButton(this, R.drawable.ic_close, "پایان گفت‌وگو", tint = UiKit.TEXT) {
            AgentService.instance?.endVoiceSession(userStopped = true); setStatus("idle"); renderTranscript()
        }.apply { background = UiKit.ripple(IosHome.glass(ctx, 24)); visibility = View.GONE }
        body.addView(FrameLayout(this).apply { addView(endVoiceBtn, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER)) },
            LinearLayout.LayoutParams(-1, dp(60)))

        cardsBox = UiKit.column(this).apply { setPadding(dp(16), dp(6), dp(16), 0) }
        body.addView(cardsBox, LinearLayout.LayoutParams(-1, -2))
        // ۲.۲۶ (#7): ابزارک‌ها (ساعت، هوا، زنگ بعدی، آهنگ) و میان‌برها روی کارت‌های شیشه‌ای
        widgets = IosHome.widgets(this,
            onWeather = { runTask("هوای الان ${prefs.weatherCity} چطوره؟") },
            onWeatherLong = { askWeatherCity() },
            onAlarm = { IosHome.openAlarms(this) },
            onMusic = { if (IosHome.nowPlaying(this) == null) runTask(HomeWidgets.shortcutRequest(HomeWidgets.Shortcut.MUSIC)) },
            onMusicToggle = { if (!IosHome.toggleMusic(this)) runTask(HomeWidgets.shortcutRequest(HomeWidgets.Shortcut.MUSIC)); homeScroll.postDelayed({ IosHome.refreshMusic(this, widgets) }, 400) },
            onShortcut = { sc -> shortcut(sc) })
        chipsBox = widgets.root
        body.addView(chipsBox, LinearLayout.LayoutParams(-1, -2))

        homeScroll = ScrollView(this).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = false
            addView(body)
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        root.addView(homeScroll)

        // ۲.۲۶ (#7): نوار شناور پایین — کپسول شیشه‌ای: تایپ + میکروفون طلایی (کشیدن به بالا هنوز گفت‌وگوها را باز می‌کند)
        handle = UiKit.row(this).apply {
            background = LuxeHome.GlassCard(ctx, 34f, strong = true)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(6), dp(16), dp(20)) }
        }
        homeInput = EditText(this).apply {
            hint = "از ولورا بپرسید…"; textSize = 15f; typeface = UiKit.font(ctx)
            setTextColor(UiKit.c(UiKit.TEXT)); setHintTextColor(UiKit.c(UiKit.MUTED))
            background = null; maxLines = 3; minHeight = dp(46)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            imeOptions = EditorInfo.IME_ACTION_SEND
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { updateHomeAction() }
            })
            setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { sendHome(); true } else false }
        }
        handle.addView(homeInput)
        // ۲.۲۹.۱: موج زنده‌ی طلایی (هنگام گوش دادن با سطح صدا می‌تپد)
        homeWave = LuxeHome.Wave(this)
        handle.addView(homeWave, LinearLayout.LayoutParams(dp(80), dp(40)).apply { marginEnd = dp(8) })
        // میکروفون توخالی: شیشه‌ی تیره + حلقه‌ی طلایی درخشان + آیکون خطی طلایی (هنگام گوش دادن فقط هاله می‌تپد)
        homeMic = IosHome.goldMic(this).apply { background = LuxeHome.roundButtonBg(ctx); imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2)); setLayerType(View.LAYER_TYPE_SOFTWARE, null); val pp = dp(19); setPadding(pp, pp, pp, pp); setOnClickListener { startVoice() } }
        homeSend = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_send); imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
            val pp = dp(19); setPadding(pp, pp, pp, pp)
            background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            contentDescription = "ارسال"; isClickable = true; visibility = View.GONE
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); sendHome() }
        }
        handle.addView(FrameLayout(this).apply {
            addView(homeMic, FrameLayout.LayoutParams(dp(64), dp(64)))
            addView(homeSend, FrameLayout.LayoutParams(dp(64), dp(64)))
        }, LinearLayout.LayoutParams(dp(64), dp(64)))
        root.addView(handle)
        return root
    }

    private fun buildChat(): LinearLayout {
        val ctx = this
        // ۲.۲۹.۱: مشکی + تصویر خطی طلایی نیم‌رخ (کم‌رنگ، بالا-راست) و ذره‌های نور
        val root = UiKit.column(this).apply { background = LuxeHome.ChatBackdrop(ctx); visibility = View.GONE; isClickable = true }
        fun goldRound(res: Int, desc: String, onClick: () -> Unit) = UiKit.iconButton(this, res, desc, filled = false, tint = UiKit.PRIMARY2, onClick = onClick).apply {
            background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            val pp = dp(13); setPadding(pp, pp, pp, pp)
        }
        // نوار بالا: ≡ (خانه / گفت‌وگوی جدید) چپ، تنظیمات راست، لوگوی VELORA وسط
        val top = FrameLayout(this).apply { setPadding(dp(14), dp(10), dp(14), dp(4)) }
        top.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.velora_logo); scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = "برگشت به خانه"; isClickable = true; setOnClickListener { showPage(0) }
        }, FrameLayout.LayoutParams(dp(92), dp(92), Gravity.CENTER_HORIZONTAL))
        lateinit var menuBtn: View
        menuBtn = goldRound(R.drawable.ic_menu, "منو") {
            android.widget.PopupMenu(ctx, menuBtn).apply {
                menu.add(0, 1, 0, "خانه"); menu.add(0, 2, 1, "گفت‌وگوی جدید")
                setOnMenuItemClickListener { when (it.itemId) { 1 -> showPage(0); 2 -> if (app.chat.messages.isNotEmpty()) confirmNewChat() }; true }
            }.show()
        }
        top.addView(menuBtn, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.LEFT or Gravity.TOP))
        top.addView(goldRound(R.drawable.ic_settings, "تنظیمات") { openSettings() }, FrameLayout.LayoutParams(dp(50), dp(50), Gravity.RIGHT or Gravity.TOP))
        root.addView(top, LinearLayout.LayoutParams(-1, -2))

        list = UiKit.column(this).apply { setPadding(dp(12), dp(4), dp(12), dp(16)) }
        scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(list); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        root.addView(scroll)

        // ۲.۲۹.۱: نوار نوشتن شیشه‌ای — (راست) ارسال طلایی | متن | موج زنده | میکروفون توخالی بزرگ (چپ)
        // میکروفون: لمس = دیکته در همین کادر؛ نگه داشتن = گفت‌وگوی صوتی. خالی بودن کادر: دکمه‌ی لوگو (گفت‌وگوی صوتی) جای ارسال.
        val composer = UiKit.row(this).apply {
            background = LuxeHome.GlassCard(ctx, 34f, strong = true)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(4), dp(12), dp(16)) }
        }
        val actionBox = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(4) } }
        voiceBtn = GoldVoiceButton(this).apply { contentDescription = "گفت‌وگوی صوتی"; setOnClickListener { showPage(0); startVoice() } }
        actionBox.addView(voiceBtn, FrameLayout.LayoutParams(dp(52), dp(52)))
        sendBtn = android.widget.ImageView(this).apply {
            setImageResource(R.drawable.ic_send); imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
            val pp = dp(13); setPadding(pp, pp, pp, pp)
            background = UiKit.ripple(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(android.graphics.Color.TRANSPARENT) })
            contentDescription = "ارسال"; isClickable = true; visibility = View.GONE
            UiKit.pressScale(this, 0.9f)
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); send() }
        }
        actionBox.addView(sendBtn, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER))
        composer.addView(actionBox)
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
        chatWave = LuxeHome.Wave(this)
        composer.addView(chatWave, LinearLayout.LayoutParams(dp(64), dp(36)).apply { marginEnd = dp(6) })
        micBtn = MicButton(this).apply {
            background = LuxeHome.roundButtonBg(ctx); setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
            setOnClickListener { dictate() }
            setOnLongClickListener { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); showPage(0); startVoice(); true }
        }
        composer.addView(micBtn)
        root.addView(composer)
        updateAction()
        return root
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
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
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
                // کارت تأیید باز است: کشیدن صفحه را عوض نمی‌کند (دکمه‌ها زیر انگشت می‌مانند)
                if (::sheetLayer.isInitialized && sheetLayer.visibility == View.VISIBLE) return super.dispatchTouchEvent(ev)
                val dy = ev.rawY - downY; val dx = ev.rawX - downX
                val quick = ev.eventTime - downT < 700
                if (quick && kotlin.math.abs(dy) > dp(90) && kotlin.math.abs(dx) < kotlin.math.abs(dy) * 0.7f) {
                    if (page == 0 && dy < 0 && ::homeScroll.isInitialized && !homeScroll.canScrollVertically(1)) { showPage(1); return super.dispatchTouchEvent(ev) }
                    if (page == 1 && dy > 0 && ::scroll.isInitialized && !scroll.canScrollVertically(-1)) { showPage(0); return super.dispatchTouchEvent(ev) }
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
        AgentService.listeners.add(this)
        app.chat.addListener(chatListener)
        app.speaker.speakingListeners.add(speakListener)
        a11yBanner.visibility = if (Perms.a11y(this)) View.GONE else View.VISIBLE
        val svc = AgentService.instance
        running = svc?.isRunning == true
        if (!running && board.active != null) board.finish(success = true, now = System.currentTimeMillis())
        prompt = svc?.overlay?.pendingPrompt()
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
        super.onPause()
        if (!::homePage.isInitialized) return
        AgentService.listeners.remove(this)
        app.chat.removeListener(chatListener)
        app.speaker.speakingListeners.remove(speakListener)
        voice.cancel()
        homePage.removeCallbacks(widgetTick)
        // تأیید هنوز باز است و کاربر از صفحه بیرون رفت: دکمه‌ها روی کارت شناور
        if (prompt != null) AgentService.instance?.overlay?.surfaceConfirmation()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (page == 1) showPage(0) else super.onBackPressed() }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
        @Suppress("DEPRECATION") overridePendingTransition(if (reduced) 0 else R.anim.screen_enter, if (reduced) 0 else R.anim.screen_hold)
    }

    // ───────────── خانه: وضعیت، متن، کارت‌ها، چیپ‌ها

    private fun renderHome() {
        if (!::homePage.isInitialized) return
        val busy = running || prompt != null
        orbBox.visibility = View.GONE   // ۲.۲۹.۱: لوگوی بالا جای گوی بزرگ (لمسش همان کار را می‌کند)
        miniHeader.visibility = if (busy) View.VISIBLE else View.GONE
        settingsBtn.visibility = if (running) View.GONE else View.VISIBLE
        stopBtn.visibility = if (running) View.VISIBLE else View.GONE
        miniSub.text = board.active?.let { board.subtitle(it) } ?: if (prompt != null) TaskBoard.WAITING_CONFIRM else "یه لحظه…"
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
        val (label, color) = when {
            state == "listening" -> "دارم گوش می‌دم…" to UiKit.SUCCESS
            state == "thinking" || (running && state != "speaking" && state != "error") -> "دارم فکر می‌کنم…" to UiKit.PRIMARY2
            state == "speaking" -> "دارم صحبت می‌کنم…" to UiKit.PRIMARY2
            state == "error" -> "مشکلی پیش اومد" to UiKit.DANGER
            else -> "آماده‌ام" to UiKit.SUCCESS
        }
        statusText.text = label
        statusText.setTextColor(UiKit.c(color))
        statusDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(UiKit.c(color)) }
        statusDot.elevation = dp(2).toFloat()
        val m = when (state) {
            "listening" -> OrbView.Mode.LISTENING
            "speaking" -> OrbView.Mode.SPEAKING
            "thinking" -> OrbView.Mode.THINKING
            "error" -> OrbView.Mode.ERROR
            else -> if (running) OrbView.Mode.THINKING else OrbView.Mode.IDLE
        }
        homeOrb.mode = m
        homeOrb.ambient = prefs.wakeEnabled
        if (::edgeGlow.isInitialized) edgeGlow.set(state, homeOrb.level)
        if (::homeWave.isInitialized) homeWave.active = state == "listening" || state == "speaking"
        miniOrb.mode = if (m == OrbView.Mode.IDLE) OrbView.Mode.THINKING else m
    }

    /** آخرین حرف کاربر (در ۱۰ دقیقه‌ی اخیر) و جواب ولورا بعد از آن. */
    private fun renderTranscript() {
        if (!::youText.isInitialized) return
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
        // ۲.۲۹.۱ (طرح تازه): درشت و سفید = آخرین جواب ولورا (هنگام گوش دادن: همان چیزی که شنیده می‌شود)؛
        // زیرنویس طلایی = نتیجه‌ی آخرین کار (کارت انجام‌شده‌ی ۳۰ دقیقه‌ی اخیر)، وگرنه راهنمای شروع
        val big = when {
            liveHeard.isNotBlank() -> liveHeard
            reply.isNotBlank() -> reply
            you.isNotBlank() -> you
            else -> ""
        }
        if (big.isBlank()) {
            youText.text = if (voiceState == "listening") "بگو، گوش می‌دم" else "چی کار کنم برات؟"
            youText.setTextColor(UiKit.c("#8C8371"))
        } else {
            youText.text = big.take(160)
            youText.setTextColor(UiKit.c(UiKit.TEXT))
        }
        val lastDone = board.finished.filter { now - it.finishedAt < 30 * 60_000 }.maxByOrNull { it.finishedAt }
        replyText.text = when {
            lastDone != null -> if (lastDone.success) "${lastDone.title.trimEnd('.', '،')} انجام شد." else "${lastDone.title.trimEnd('.', '،')} انجام نشد."
            big.isBlank() -> if (prefs.wakeEnabled) "بگو «${prefs.wakePhrase.ifBlank { "ولورا" }}» یا روی میکروفون بزن" else "برای شروع، روی میکروفون بزن"
            else -> ""
        }
        replyText.setTextColor(UiKit.c(UiKit.PRIMARY2))
        replyRow.visibility = if (replyText.text.isNullOrBlank()) View.GONE else View.VISIBLE
        // گفت‌وگوی صوتی: کارت شیشه‌ای متن زنده (وضعیت + حرف کاربر + جواب) و ✕
        val session = AgentService.instance?.sessionActive == true
        val live = session || voiceState == "listening" || voiceState == "speaking"
        liveCard.background = if (live) IosHome.glass(this, 24) else null
        liveStatus.visibility = if (live && liveStatusText.isNotBlank()) View.VISIBLE else View.GONE
        liveStatus.text = liveStatusText
        endVoiceBtn.visibility = if (session) View.VISIBLE else View.GONE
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

    private fun riskIcon(r: SafetyGuard.Risk): Int = when (r) {
        SafetyGuard.Risk.SEND_MESSAGE, SafetyGuard.Risk.SHARE_FILE -> R.drawable.ic_chat
        SafetyGuard.Risk.CALL -> R.drawable.ic_phone
        SafetyGuard.Risk.SETTINGS_SECURITY -> R.drawable.ic_shield
        else -> R.drawable.ic_warning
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
        val steps = if (c.steps.isEmpty() || c.thinking) c.steps + TaskBoard.Step("دارم فکر می‌کنم…", TaskBoard.StepState.RUNNING) else c.steps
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
                setOnClickListener { stopTask() }
            })
        })
        return card
    }

    /** ۲.۲۶ (#8): کارت تأیید پایین صفحه (bottom sheet) با مخاطب/پیش‌نمایش و دکمه‌های تأیید (طلایی)، ویرایش، لغو. */
    private fun renderSheet() {
        val p = prompt
        if (p == null) { hideSheet(); return }
        if (sheetFor == p.id && sheetLayer.visibility == View.VISIBLE) return
        sheetFor = p.id
        sheetLayer.removeAllViews()
        val dim = View(this).apply { setBackgroundColor(UiKit.c("#99000000")); isClickable = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        sheetLayer.addView(dim, FrameLayout.LayoutParams(-1, -1))
        val sheet = confirmSheet(p)
        sheetLayer.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        sheetLayer.visibility = View.VISIBLE
        if (!reduced) {
            dim.alpha = 0f; dim.animate().alpha(1f).setDuration(220).start()
            sheet.translationY = dp(420).toFloat()
            sheet.animate().translationY(0f).setDuration(380).setInterpolator(android.view.animation.OvershootInterpolator(0.8f)).start()
        }
        sheet.announceForAccessibility(p.title.ifBlank { "تأیید لازم است" })
    }

    private fun hideSheet() {
        if (!::sheetLayer.isInitialized || sheetLayer.visibility != View.VISIBLE) return
        sheetFor = -1L
        val sheet = sheetLayer.getChildAt(1)
        if (reduced || sheet == null) { sheetLayer.visibility = View.GONE; sheetLayer.removeAllViews(); return }
        sheetLayer.getChildAt(0)?.animate()?.alpha(0f)?.setDuration(200)?.start()
        sheet.animate().translationY(sheet.height.toFloat().coerceAtLeast(dp(300).toFloat())).setDuration(240)
            .withEndAction { if (sheetFor == -1L) { sheetLayer.visibility = View.GONE; sheetLayer.removeAllViews() } }.start()
    }

    private fun confirmSheet(p: ConfirmPrompt): View {
        val ctx = this
        val card = UiKit.column(this).apply {
            background = GradientDrawable().apply {
                setColor(UiKit.c("#F2141318"))
                val r = dp(30).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), UiKit.c("#2EFFFFFF"))
            }
            elevation = dp(16).toFloat()
            setPadding(dp(20), dp(10), dp(20), dp(22))
            isClickable = true
        }
        card.addView(View(this).apply { background = UiKit.rounded("#55FFFFFF", 2, ctx) },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14) })
        val title = p.title.ifBlank { p.risk.fa.ifBlank { "تأیید لازم است" } }
        // مخاطب (آواتار حرف اول) یا آیکون اقدام
        val contact = if (p.risk == SafetyGuard.Risk.SEND_MESSAGE || p.risk == SafetyGuard.Risk.CALL) ConfirmSheet.contactOf(title) else null
        val head = UiKit.row(this)
        if (contact != null) head.addView(UiKit.text(this, ConfirmSheet.initial(contact), 20f, UiKit.ON_PRIMARY, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.GOLD_DARK))).apply { shape = GradientDrawable.OVAL }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(12) })
        else head.addView(UiKit.tile(this, riskIcon(p.risk), 46).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12) })
        val hc = UiKit.column(this).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        hc.addView(UiKit.text(this, contact ?: title, 17f, UiKit.TEXT, true).apply { maxLines = 2 })
        hc.addView(UiKit.text(this, if (contact != null) title else p.risk.fa, 12f, UiKit.MUTED).apply { maxLines = 2; visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE })
        head.addView(hc)
        card.addView(head)
        if (p.detail.isNotBlank()) card.addView(UiKit.text(this, p.detail.take(400), 15f).apply {
            background = IosHome.glass(ctx, 18)
            setPadding(dp(14), dp(12), dp(14), dp(12)); setLineSpacing(0f, 1.4f); maxLines = 8
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }
        })
        var answered = false
        fun answer(ok: Boolean, edit: Boolean = false) {
            if (answered) return
            answered = true
            val done = AgentService.instance?.overlay?.answerConfirmation(p.id, ok) == true
            if (!done) Toast.makeText(this, "این تأیید دیگه معتبر نیست", Toast.LENGTH_SHORT).show()
            if (ok) homeOrb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val request = board.active?.request.orEmpty()
            prompt = null; board.waitingConfirm(false); renderHome()
            if (edit) {
                val t = ConfirmSheet.editPrefill(p.risk, p.detail, request)
                if (t.isNotBlank()) {
                    homeInput.setText(t); homeInput.setSelection(if (t.endsWith("»")) t.length - 1 else t.length); homeInput.requestFocus()
                    getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(homeInput, 0)
                }
            }
        }
        val labels = ConfirmSheet.buttons(p.risk).let { if (ConfirmLabels.isSchedule(p.title)) listOf(ConfirmLabels.SCHEDULE) + it.drop(1) else it }
        card.addView(UiKit.primaryButton(this, labels[0]) { answer(true) }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) }
        })
        val row = UiKit.row(this).apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) } }
        row.addView(UiKit.secondaryButton(this, labels[1]) { answer(false, edit = true) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8); topMargin = dp(8) }
        })
        row.addView(UiKit.secondaryButton(this, labels[2]) { answer(false) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = dp(8) }
        })
        card.addView(row)
        card.addView(UiKit.text(this, if (ConfirmLabels.isSchedule(p.title)) "بدون تأیید تو هیچ تماسی زمان‌بندی نمی‌شه" else ConfirmLabels.footer(p.risk), 11f, "#8C8577").apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        return card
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

    /** ۲.۲۶ (#7): ابزارک‌ها و میان‌برها فقط وقتی کاری در جریان نیست. */
    private fun renderChips() {
        if (running || prompt != null) { chipsBox.visibility = View.GONE; return }
        chipsBox.visibility = View.VISIBLE
        IosHome.refreshClock(this, widgets)
        IosHome.refreshMusic(this, widgets)
    }

    private val widgetTick = object : Runnable {
        override fun run() {
            if (!::widgets.isInitialized) return
            IosHome.refreshClock(this@MainActivity, widgets)
            IosHome.refreshMusic(this@MainActivity, widgets)
            homePage.postDelayed(this, 15_000L)
        }
    }

    private fun loadWeather(force: Boolean = false) {
        val city = prefs.weatherCity
        IosHome.showWeather(widgets, HomeWidgets.parseCurrent(prefs.weatherCacheJson).takeIf { prefs.weatherCacheCity == city }, city)
        lifecycleScope.launch { IosHome.showWeather(widgets, IosHome.weather(prefs, force), city) }
    }

    private fun askWeatherCity() {
        val f = UiKit.input(this, "مثلاً: شیراز", prefs.weatherCity)
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("شهر برای هوا").setView(f)
            .setPositiveButton("ذخیره") { _, _ -> prefs.weatherCity = f.text.toString(); loadWeather(force = true) }
            .setNegativeButton("لغو", null).show()
    }

    /** میان‌برها: آهنگ مستقیم؛ تماس / زنگ / پیام جمله‌ی نیمه‌کاره در نوار پایین (یا با صدا بگو). */
    private fun shortcut(s: HomeWidgets.Shortcut) {
        if (HomeWidgets.shortcutRunsDirectly(s)) { runTask(HomeWidgets.shortcutRequest(s)); return }
        val t = HomeWidgets.shortcutRequest(s)
        homeInput.setText(t); homeInput.setSelection(HomeWidgets.shortcutCursor(s).coerceIn(0, t.length))
        homeInput.requestFocus()
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(homeInput, 0)
    }

    private fun updateHomeAction() {
        if (!::homeSend.isInitialized) return
        val empty = homeInput.text.isNullOrBlank()
        homeSend.visibility = if (empty) View.GONE else View.VISIBLE
        homeMic.visibility = if (empty) View.VISIBLE else View.GONE
    }

    private fun sendHome() {
        val t = homeInput.text.toString().trim()
        if (t.isEmpty()) return
        if (!runTask(t)) return
        homeInput.setText("")
        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(homeInput.windowToken, 0)
    }

    // ───────────── گفت‌وگوها

    /** خالی: دکمه‌ی طلایی گفت‌وگوی صوتی؛ با متن: دکمه‌ی ارسال (جابه‌جایی نرم). */
    private fun updateAction() {
        if (!::sendBtn.isInitialized) return
        val empty = input.text.isNullOrBlank()
        val show = if (empty) voiceBtn else sendBtn
        val hide = if (empty) sendBtn else voiceBtn
        if (show.visibility == View.VISIBLE && hide.visibility != View.VISIBLE) return
        hide.visibility = View.GONE
        show.visibility = View.VISIBLE
        if (!reduced) {
            show.scaleX = 0.6f; show.scaleY = 0.6f; show.alpha = 0f
            show.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).setInterpolator(android.view.animation.OvershootInterpolator(2f)).start()
        }
    }

    private fun renderMessages() {
        if (!::list.isInitialized) return
        list.removeAllViews(); liveRow = null; list.gravity = Gravity.TOP or Gravity.START
        val msgs = app.chat.messages
        if (msgs.isEmpty()) { renderedCount = 0; renderEmpty(); return }
        val fresh = renderedCount
        msgs.forEachIndexed { i, m -> addBubble(m, animate = (fresh > 0 && i >= fresh) || (fresh == 0 && msgs.size == 1)) }
        renderedCount = msgs.size
        if (AgentService.instance?.isRunning == true) showLive("در حال کار…")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderEmpty() {
        list.gravity = Gravity.CENTER
        list.addView(UiKit.logoBadge(this, 54))
        list.addView(UiKit.text(this, "چطور می‌تونم کمکت کنم؟", 20f, isBold = true).apply { setPadding(0, dp(12), 0, 0) })
        list.addView(UiKit.text(this, "پیام بنویس یا روی دکمه‌ی صدا بزن", 14f, UiKit.MUTED))
    }

    /** ۲.۲۹.۱: حباب شیشه‌ای با لبه‌ی طلایی؛ کاربر چپ با آواتار طلایی، ولورا راست با نشان تازه و دکمه‌های کپی/پخش طلایی */
    private fun addBubble(m: ChatMessage, animate: Boolean = false) {
        val ctx = this
        val maxW = (resources.displayMetrics.widthPixels * 0.72).toInt()
        if (m.role == "user") {
            val tv = UiKit.text(this, m.text, 15f).apply {
                background = LuxeHome.bubble(ctx, user = true)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                maxWidth = maxW
                setTextIsSelectable(true)
            }
            // RTL: اولین فرزند راست‌ترین است ⇒ ردیف با gravity=END، حباب بعد آواتار (آواتار در لبه‌ی چپ)
            val r = UiKit.row(this).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, dp(12), 0, 0) }
            r.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            r.addView(LuxeHome.userAvatar(ctx, 38), LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) })
            list.addView(r, LinearLayout.LayoutParams(-1, -2))
            if (animate) UiKit.fadeInUp(r)
        } else {
            val r = UiKit.row(this).apply { gravity = Gravity.TOP; setPadding(0, dp(12), 0, 0) }
            r.addView(UiKit.logoBadge(this, 38).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8) })
            val col = UiKit.column(this).apply {
                background = LuxeHome.bubble(ctx, user = false)
                setPadding(dp(14), dp(10), dp(10), dp(2))
            }
            val result = Regex("^(?:✓\\s*)?انجام شد(?:[.،:! —–-]+|$)").find(m.text.trimStart())
            if (result != null) col.addView(UiKit.text(ctx, "✓ انجام شد", 14f, UiKit.PRIMARY2, true))
            val body = if (result != null) m.text.trimStart().drop(result.value.length) else m.text
            if (body.isNotBlank()) col.addView(UiKit.text(this, body, 15f).apply { setTextIsSelectable(true); maxWidth = maxW })
            val tools = UiKit.row(this).apply { gravity = Gravity.START }
            fun tool(res: Int, desc: String, onClick: () -> Unit) = UiKit.iconButton(this, res, desc, filled = false, tint = UiKit.PRIMARY2, onClick = onClick).apply {
                val pp = dp(9); setPadding(pp, pp, pp, pp); layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            }
            tools.addView(tool(R.drawable.ic_copy, "کپی متن") {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("velora", m.text))
                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
            })
            tools.addView(tool(R.drawable.ic_volume, "خواندن با صدا") { app.speaker.speak(m.text) })
            col.addView(tools)
            r.addView(col, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            list.addView(r, LinearLayout.LayoutParams(-1, -2))
            if (animate) UiKit.fadeInUp(r)
        }
    }

    private fun showLive(text: String) {
        if (!::list.isInitialized) return
        if (liveRow == null) {
            liveRow = UiKit.row(this).apply { setPadding(0, dp(14), 0, 0) }
            liveRow!!.addView(VeloraOrb(this).apply { mode = OrbView.Mode.THINKING; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
                LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })
            liveText = UiKit.text(this, text, 14f, UiKit.MUTED)
            liveRow!!.addView(liveText)
            list.addView(liveRow)
        }
        liveText?.text = text
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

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
        if (svc == null) {
            Toast.makeText(this, "اول «کنترل صفحه» (دسترس‌پذیری) را روشن کنید", Toast.LENGTH_LONG).show()
            Perms.openA11y(this); return false
        }
        liveHeard = ""
        svc.startTask(t, fromApp = true)
        showLive("در حال فکر کردن…")
        return true
    }

    private fun stopTask() {
        AgentService.instance?.stopAgent("متوقف شد.")
        prompt = null
        homeOrb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        renderHome()
    }

    private var dictating: kotlinx.coroutines.Job? = null

    /** دیکته‌ی متن: تا وقتی حرف می‌زنی ضبط می‌کند و بعد با Gemini به متن تبدیل می‌شود */
    private fun dictate() {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        if (dictating?.isActive == true) { dictating?.cancel(); input.hint = "از ولورا بپرسید…"; micBtn.recording = false; chatWave.active = false; return }
        WakeWordService.pause()
        input.hint = "گوش می‌دم…"
        micBtn.recording = true; chatWave.active = true
        micBtn.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        dictating = lifecycleScope.launch {
            try {
                val r = AudioCapture.record(waitForSpeechMs = 8000, onLevel = { lv -> runOnUiThread { micBtn.level = lv; chatWave.push(lv) } })
                micBtn.recording = false; chatWave.active = false
                micBtn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (r == null) { input.hint = "چیزی نشنیدم"; return@launch }
                input.hint = "دارم می‌نویسم…"
                val t = GeminiClient(prefs).transcribe(AudioCapture.wav(r.pcm))
                if (t.isNotBlank()) { input.setText(t); input.setSelection(t.length); input.hint = "از ولورا بپرسید…" }
                else { input.hint = TurnFallback.DIDNT_GET; Toast.makeText(this@MainActivity, TurnFallback.DIDNT_GET, Toast.LENGTH_SHORT).show() }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                input.hint = "از ولورا بپرسید…"
                Toast.makeText(this@MainActivity, e.message ?: "خطا", Toast.LENGTH_SHORT).show()
            } finally {
                micBtn.recording = false; chatWave.active = false
                // فوکوسی که ضبط برای مکث اپ دیگر گرفت (۲.۲۴) پس داده شود
                if (AgentService.instance?.sessionActive != true) try { MediaFocus.release(this@MainActivity) } catch (_: Exception) {}
                WakeWordService.resume(this@MainActivity)
            }
        }
    }

    /** گفت‌وگوی صوتی همین‌جا روی گوی خانه. */
    private fun startVoice() {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 3); return }
        if (prefs.apiKey.isBlank()) { startActivity(Intent(this, SettingsActivity::class.java)); return }
        val svc = AgentService.instance
        if (svc == null) {
            Toast.makeText(this, "اول «کنترل صفحه» (دسترس‌پذیری) را روشن کنید", Toast.LENGTH_LONG).show()
            Perms.openA11y(this); return
        }
        liveHeard = ""
        setStatus("listening")
        renderTranscript()
        if (!reduced) {
            homeOrb.scaleX = 0.9f; homeOrb.scaleY = 0.9f
            homeOrb.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).start()
        }
        if (!svc.sessionActive) svc.startVoiceSession()
    }

    /** تپ روی گوی: حرف می‌زند ← قطع؛ گوش می‌دهد ← پایان گفت‌وگو؛ بیکار ← شروع. */
    private fun orbTapped() {
        val svc = AgentService.instance
        when {
            app.speaker.isSpeaking -> app.speaker.stop()
            svc != null && svc.sessionActive && voiceState == "listening" -> svc.endVoiceSession(userStopped = true)
            svc == null || !svc.sessionActive -> startVoice()
        }
    }

    private fun confirmNewChat() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("گفت‌وگوی جدید")
            .setMessage("تاریخچه‌ی گفت‌وگو پاک شود؟ ولورا هم این گفت‌وگو را فراموش می‌کند؛ چیزهایی که در «حافظه ولورا» ذخیره شده (تنظیمات) می‌مانند.")
            .setPositiveButton("پاک کن") { _, _ -> app.chat.clear(); app.memory.clearConversation(); board.clearFinished(); renderHome() }
            .setNegativeButton("نه", null)
            .show()
    }

    // ───────────── رویدادهای سرویس

    override fun onServiceStateChanged(connected: Boolean) { runOnUiThread { a11yBanner.visibility = if (connected) View.GONE else View.VISIBLE } }

    override fun onTaskStart(request: String) {
        runOnUiThread { liveHeard = ""; lastSuccess = true; board.start(request, System.currentTimeMillis()); running = true; renderHome() }
    }

    override fun onStep(text: String) {
        runOnUiThread {
            showLive(text)
            val before = board.active
            board.step(StepLabels.clean(text))
            if (board.active != before) { miniSub.text = board.active?.let { board.subtitle(it) } ?: ""; renderCards() }
        }
    }

    override fun onAction(tool: String, desc: String, result: String, app: String) {
        runOnUiThread { board.action(tool, desc, result, app); miniSub.text = board.active?.let { board.subtitle(it) } ?: ""; renderCards() }
    }

    override fun onConfirm(prompt: ConfirmPrompt?) {
        runOnUiThread {
            this.prompt = prompt
            board.waitingConfirm(prompt != null)
            if (prompt != null) { showPage(0); homeOrb.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
            renderHome()
        }
    }

    override fun onRunning(running: Boolean) {
        runOnUiThread {
            this.running = running
            if (!running) {
                liveRow?.let { list.removeView(it) }; liveRow = null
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

    override fun onLevel(level: Float) { runOnUiThread { if (::homeWave.isInitialized) homeWave.push(level); homeOrb.level = level; edgeGlow.set(voiceState, level); if (miniHeader.visibility == View.VISIBLE) miniOrb.level = level } }

    override fun onVoiceState(state: String, text: String) {
        runOnUiThread {
            // متن نوبت «فکر کردن» همان حرف کاربر است (به‌جز جمله‌های وضعیت که با … تمام می‌شوند)
            if (state == "thinking" && text.isNotBlank() && !text.trim().endsWith("…")) { liveHeard = text.trim(); }
            if (state == "listening") liveHeard = ""
            liveStatusText = if (text.trim().endsWith("…") && state != "speaking") text.trim() else if (state == "idle") "" else liveStatusText
            setStatus(state)
            renderTranscript()
        }
    }
}
