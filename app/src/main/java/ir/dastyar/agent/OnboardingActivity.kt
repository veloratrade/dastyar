package ir.dastyar.agent

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * شروع سریع: چهار گام (دسترس‌پذیری، نمایش روی برنامه‌ها، میکروفون، کلید Gemini) با نشانگر پیشرفت،
 * «فعلاً رد شو» و برگشت از تنظیمات. فقط بار اول خودکار باز می‌شود.
 */
class OnboardingActivity : AppCompatActivity() {
    private val prefs get() = DastyarApp.app.prefs
    private lateinit var stepsBox: LinearLayout
    private lateinit var primary: TextView
    private lateinit var skip: TextView
    private lateinit var meterFill: View
    private lateinit var meterTrack: FrameLayout
    private val flow = OnboardingFlow()
    private var fromSettings = false
    private var keyResult: TextView? = null
    private var keyField: android.widget.EditText? = null
    private var baseField: android.widget.EditText? = null
    private var checking = false

    private fun done(): Set<SetupStep> = buildSet {
        if (Perms.a11y(this@OnboardingActivity)) add(SetupStep.ACCESSIBILITY)
        if (Perms.overlay(this@OnboardingActivity)) add(SetupStep.OVERLAY)
        if (Perms.mic(this@OnboardingActivity)) add(SetupStep.MICROPHONE)
        if (prefs.apiKey.isNotBlank()) add(SetupStep.GEMINI_KEY)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fromSettings = intent?.getBooleanExtra(EXTRA_FROM_SETTINGS, false) == true
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        window.statusBarColor = UiKit.c(UiKit.BG_DEEP)
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }
        flow.resume(done())
        savedInstanceState?.getInt("step", -1)?.takeIf { it >= 0 }?.let { s -> while (flow.index < s && !flow.finished) flow.skip() }

        val root = UiKit.column(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(UiKit.c("#13110E"), UiKit.c("#090908"), UiKit.c("#100F0C")))
        }
        // نوار پیشرفت بالا
        meterTrack = FrameLayout(this).apply { background = UiKit.rounded("#88060605", 3, ctx, null) }
        meterFill = View(this).apply { background = UiKit.gradient(ctx, 3, UiKit.PRIMARY2, UiKit.PRIMARY, UiKit.PRIMARY2) }
        meterTrack.addView(meterFill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(meterTrack, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { setMargins(dp(22), dp(16), dp(22), 0) })

        val body = UiKit.column(this).apply { setPadding(dp(22), dp(18), dp(22), dp(8)) }
        val top = UiKit.row(this)
        top.addView(UiKit.text(this, "به ولورا", 18f, UiKit.PRIMARY2, true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        top.addView(UiKit.logoBadge(this, 38))
        body.addView(top)
        body.addView(UiKit.text(this, "خوش اومدی", UiKit.DISPLAY, UiKit.TEXT, true).apply { setLineSpacing(0f, 1.1f) })
        body.addView(UiKit.text(this, "فقط چهار گام تا اولین فرمان صوتی فاصله داری. هر وقت خواستی می‌تونی از تنظیمات برگردی و تغییرشون بدی.", UiKit.BODY, UiKit.MUTED).apply { setPadding(0, dp(4), 0, dp(14)) })
        stepsBox = UiKit.column(this)
        body.addView(stepsBox)
        root.addView(ScrollView(this).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = false
            addView(body)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        })

        val actions = UiKit.column(this).apply { setPadding(dp(22), dp(4), dp(22), dp(18)) }
        primary = UiKit.primaryButton(this, "ادامه") { onPrimary() }
        skip = UiKit.secondaryButton(this, "فعلاً رد شو") { onSkip() }
        actions.addView(primary); actions.addView(skip)
        root.addView(actions)
        setContentView(root)
        render(animate = true)
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("step", flow.index) }

    override fun onResume() {
        super.onResume()
        if (!::stepsBox.isInitialized) return
        // برگشت از صفحه‌ی اجازه: اگر گام فعلی انجام شد، خودکار گام بعد
        val d = done()
        if (!flow.finished && flow.current in d && flow.current != SetupStep.GEMINI_KEY) flow.advance(d)
        render()
    }

    private fun onPrimary() {
        val d = done()
        val cur = flow.current
        when {
            flow.finished -> complete()
            cur in d -> { flow.advance(d); render(animate = true) }
            cur == SetupStep.ACCESSIBILITY -> Perms.openA11y(this)
            cur == SetupStep.OVERLAY -> Perms.openOverlay(this)
            cur == SetupStep.MICROPHONE -> ActivityCompat.requestPermissions(this, Perms.runtime, 5)
            cur == SetupStep.GEMINI_KEY -> checkKey()
        }
    }

    private fun onSkip() {
        if (flow.finished) { flow.resume(emptySet()); render(animate = true); return }
        flow.skip(); render(animate = true)
    }

    private fun complete() {
        prefs.onboardingDone = true
        if (!fromSettings) startActivity(Intent(this, MainActivity::class.java))
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(R.anim.screen_enter, R.anim.screen_exit)
    }

    private fun checkKey() {
        if (checking) return
        keyField?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { prefs.apiKey = it }
        baseField?.let { prefs.baseUrl = it.text.toString() }
        if (prefs.apiKey.isBlank()) { keyResult?.text = "اول کلید را وارد کنید."; return }
        checking = true
        keyResult?.text = "در حال بررسی…"
        lifecycleScope.launch {
            try {
                val models = GeminiClient(prefs).listModels()
                if (!models.contains(prefs.model)) models.firstOrNull { it.contains("flash") && !it.contains("tts") && !it.contains("live") }?.let { prefs.model = it }
                flow.advance(done()); render(animate = true)
            } catch (e: Exception) {
                keyResult?.text = "خطا: ${e.message}\nاگر در ایران هستید VPN یا Base URL پراکسی بگذارید."
            } finally { checking = false }
        }
    }

    private fun render(animate: Boolean = false) {
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }
        val d = done()
        stepsBox.removeAllViews()
        keyResult = null; keyField = null; baseField = null
        SetupChecklist.steps.forEachIndexed { i, step ->
            val mark = flow.mark(step, d)
            val row = UiKit.row(this).apply { gravity = Gravity.TOP; setPadding(0, dp(6), 0, dp(6)) }
            // دایره‌ی شماره/تیک و خط اتصال
            val rail = UiKit.column(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
            val badge = TextView(this).apply {
                text = if (mark == OnboardingFlow.Mark.DONE) "✓" else FaDigits.toFa(i + 1)
                textSize = 15f; typeface = UiKit.bold(ctx); gravity = Gravity.CENTER
                val gold = mark != OnboardingFlow.Mark.PENDING
                setTextColor(UiKit.c(if (gold) UiKit.BG_DEEP else UiKit.PRIMARY2))
                background = if (gold) GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.PRIMARY2))).apply { shape = GradientDrawable.OVAL }
                    else GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(UiKit.c(UiKit.SURFACE)); setStroke(dp(1), UiKit.c(UiKit.STROKE)) }
                if (mark == OnboardingFlow.Mark.CURRENT) {
                    elevation = dp(10).toFloat()
                    if (android.os.Build.VERSION.SDK_INT >= 28) { outlineSpotShadowColor = UiKit.c(UiKit.PRIMARY); outlineAmbientShadowColor = UiKit.c(UiKit.PRIMARY) }
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            rail.addView(badge, LinearLayout.LayoutParams(dp(38), dp(38)))
            if (i < SetupChecklist.steps.lastIndex) rail.addView(View(this).apply { setBackgroundColor(UiKit.c(if (mark == OnboardingFlow.Mark.DONE) "#88D4AF37" else UiKit.STROKE)) },
                LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT).apply { topMargin = dp(4) })
            row.addView(rail, LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(14) })

            val col = UiKit.column(this).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            val titleRow = UiKit.row(this)
            titleRow.addView(UiKit.text(this, step.title, 17f, if (mark == OnboardingFlow.Mark.PENDING) UiKit.TEXT else UiKit.PRIMARY2, true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            if (mark == OnboardingFlow.Mark.DONE) titleRow.addView(UiKit.pill(this, "${step.ok} ✓", true))
            col.addView(titleRow)
            col.addView(UiKit.text(this, step.sub, 13f, UiKit.MUTED))
            if (mark == OnboardingFlow.Mark.CURRENT) col.addView(panel(step))
            row.addView(col)
            row.contentDescription = "گام ${i + 1} از ۴: ${step.title}، " + when (mark) { OnboardingFlow.Mark.DONE -> "انجام شد"; OnboardingFlow.Mark.CURRENT -> "گام فعلی"; else -> "در انتظار" }
            stepsBox.addView(row)
            if (animate) UiKit.fadeInUp(row, 40L * i)
        }
        if (flow.finished) {
            stepsBox.addView(UiKit.text(this, if (d.size == SetupChecklist.steps.size) "همه‌چیز آماده است. فقط بگو: «${prefs.wakePhrase.ifBlank { "ولورا" }}»" else "گام‌های رد شده را هر وقت خواستی از «تنظیمات» کامل کن.", 14f, UiKit.PRIMARY2).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0)
            })
        }
        primary.text = flow.primaryLabel(d)
        skip.text = if (flow.finished) "از نو" else "فعلاً رد شو"
        // نوار بالا: سهم گام‌های انجام‌شده
        val frac = SetupChecklist.fraction(d)
        meterTrack.post {
            meterFill.pivotX = meterTrack.width.toFloat()
            if (animate && !UiKit.reducedMotion(this)) meterFill.animate().scaleX(frac.coerceAtLeast(0.02f)).setDuration(500).start()
            else meterFill.scaleX = frac.coerceAtLeast(0.02f)
        }
    }

    /** جزئیات گام فعلی (زیر عنوانش) */
    private fun panel(step: SetupStep): View {
        val ctx = this
        val dp = { v: Int -> UiKit.dp(ctx, v) }
        val p = UiKit.column(this).apply { setPadding(0, dp(6), 0, dp(4)) }
        when (step) {
            SetupStep.ACCESSIBILITY -> {
                p.addView(UiKit.text(this, "اگر «ولورا» خاکستری بود: یک بار رویش بزنید و پیغام را ببندید، بعد از «اطلاعات برنامه» ← منوی ⋮ ← «اجازه دادن به تنظیمات محدودشده» و دوباره روشنش کنید.", 12f, UiKit.MUTED))
                p.addView(UiKit.secondaryButton(this, "اطلاعات برنامه") { Perms.openAppInfo(this) })
            }
            SetupStep.OVERLAY -> p.addView(UiKit.text(this, "در صفحه‌ی باز شده «ولورا» را روشن کنید و برگردید.", 12f, UiKit.MUTED))
            SetupStep.MICROPHONE -> p.addView(UiKit.text(this, "صدا فقط برای فهمیدن فرمان فرستاده می‌شود و هیچ صدایی ذخیره نمی‌شود.", 12f, UiKit.MUTED))
            SetupStep.GEMINI_KEY -> {
                val key = UiKit.input(this, if (prefs.apiKey.isNotBlank()) "•••• ذخیره شده" else "کلید API (AIza…)", ltr = true, password = true)
                keyField = key; p.addView(key)
                p.addView(UiKit.secondaryButton(this, "گرفتن کلید رایگان از AI Studio") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                })
                val base = UiKit.input(this, "Base URL پراکسی (اختیاری)", if (prefs.baseUrl == Prefs.DEFAULT_BASE_URL) "" else prefs.baseUrl, ltr = true)
                baseField = base; p.addView(base)
                keyResult = UiKit.text(this, "", 13f, UiKit.MUTED).apply { setPadding(0, dp(6), 0, 0) }
                p.addView(keyResult)
            }
        }
        return p
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val d = done()
        if (flow.current == SetupStep.MICROPHONE && SetupStep.MICROPHONE in d) flow.advance(d)
        render(animate = true)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (flow.back()) render(animate = true) else @Suppress("DEPRECATION") super.onBackPressed() }

    companion object {
        const val EXTRA_FROM_SETTINGS = "from_settings"
    }
}
