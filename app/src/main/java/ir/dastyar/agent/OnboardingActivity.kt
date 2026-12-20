package ir.dastyar.agent

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/** صفحه‌ی فعال‌سازی: فقط بار اول. بعد از تکمیل، همین موارد در تنظیمات هستند. */
class OnboardingActivity : AppCompatActivity() {
    private val prefs get() = DastyarApp.app.prefs
    private lateinit var body: LinearLayout
    private lateinit var dots: LinearLayout
    private var step = 0
    private val total = 4

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val root = UiKit.column(this, 22).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }
        dots = UiKit.row(this).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(context, 18), 0, UiKit.dp(context, 8)) }
        root.addView(dots)
        body = UiKit.column(this)
        root.addView(ScrollView(this).apply {
            isFillViewport = true
            addView(body)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        })
        setContentView(root)
        render()
    }

    override fun onResume() { super.onResume(); if (step in 1..3) render() }

    private fun renderDots() {
        dots.removeAllViews()
        dots.visibility = if (step in 1..4) View.VISIBLE else View.GONE
        dots.contentDescription = "گام $step از ۴"
        for (i in 0 until total) {
            dots.addView(View(this).apply {
                background = UiKit.rounded(if (i < step) UiKit.PRIMARY else UiKit.SURFACE2, 4, context)
                layoutParams = LinearLayout.LayoutParams(UiKit.dp(context, if (i + 1 == step) 52 else 30), UiKit.dp(context, 5)).apply {
                    marginStart = UiKit.dp(context, 3); marginEnd = UiKit.dp(context, 3)
                }
            })
        }
    }

    private fun header(icon: Int?, title: String, desc: String, orb: OrbView.Mode? = null) {
        if (orb != null) {
            body.addView(FrameLayout(this).apply {
                addView(OrbView(context).apply { static = UiKit.reducedMotion(context); mode = orb; brand = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
                    FrameLayout.LayoutParams(UiKit.dp(context, 170), UiKit.dp(context, 170), Gravity.CENTER))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(context, 210))
            })
        } else if (icon != null) {
            // آیکون خطی طلایی در دایره‌ی مشکی با هاله
            body.addView(FrameLayout(this).apply {
                addView(android.widget.ImageView(context).apply {
                    setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY))
                    val pd = UiKit.dp(context, 24); setPadding(pd, pd, pd, pd)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(UiKit.c("#16120A")); setStroke(UiKit.dp(context, 1), UiKit.c("#66D4AF37"))
                    }
                    elevation = UiKit.dp(context, 8).toFloat()
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, FrameLayout.LayoutParams(UiKit.dp(context, 88), UiKit.dp(context, 88), Gravity.CENTER))
                setPadding(0, UiKit.dp(context, 30), 0, UiKit.dp(context, 14))
            })
        }
        if (icon == null && orb == OrbView.Mode.SPEAKING) {
            // سرصفحه‌ی خوش‌آمد: لوگوی ولورا کنار نام
            body.addView(UiKit.row(this).apply {
                gravity = Gravity.CENTER
                addView(UiKit.logoBadge(context, 40).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = UiKit.dp(context, 10) })
                addView(UiKit.text(context, "ولورا", 20f, UiKit.PRIMARY2, true))
                setPadding(0, 0, 0, UiKit.dp(context, 10))
            })
        }
        body.addView(UiKit.text(this, title, 26f, UiKit.PRIMARY2, true).apply { gravity = Gravity.CENTER })
        body.addView(UiKit.text(this, desc, 15f, UiKit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(context, 8), 0, UiKit.dp(context, 18)) })
    }

    private fun spacer() = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, UiKit.dp(context, 12)) }

    private fun go(next: Int) { step = next; render(); for (i in 0 until body.childCount) UiKit.fadeInUp(body.getChildAt(i), minOf(i, 8) * 40L) }

    private fun render() {
        renderDots()
        body.removeAllViews()
        (body.parent as? ScrollView)?.scrollTo(0, 0)
        if (step in 1..4) body.addView(UiKit.text(this, "شروع سریع  •  گام ${"۰۱۲۳۴"[step]} از ۴", 14f, UiKit.PRIMARY2, true).apply { gravity = Gravity.CENTER })
        when (step) {
            0 -> {
                header(null, "سلام! من ولورا هستم", "با صدا یا متن بگو چه کار کنم؛ خودم صفحه را می‌بینم، تپ و تایپ می‌کنم و با صدای فارسی جواب می‌دهم.", OrbView.Mode.SPEAKING)
                body.addView(UiKit.primaryButton(this, "شروع سریع") { go(1) })
            }
            1 -> {
                val ok = Perms.a11y(this)
                val st = A11yCheck.state(this)
                header(R.drawable.ic_touch, "اجازه‌ی کنترل صفحه", "ولورا با «دسترس‌پذیری» صفحه را می‌بیند و تپ می‌کند. رمزها هرگز خوانده نمی‌شوند و قبل از پرداخت، ارسال پیام، حذف یا نصب از شما می‌پرسد." +
                    (if (!ok && android.os.Build.VERSION.SDK_INT >= 33) "\nاندروید ۱۳ به بعد، برای برنامه‌ی نصب‌شده خارج از فروشگاه: اول اطلاعات برنامه › ⋮ (بالا) › «اجازه دادن به تنظیمات محدودشده»، بعد دسترس‌پذیری › ولورا را روشن کنید." else ""))
                body.addView(UiKit.pill(this, if (ok) "✓ فعال است" else if (st == A11yCheck.State.ENABLED_NOT_RUNNING) "روشن است ولی اجرا نمی‌شود؛ یک بار خاموش و روشن کنید" else "هنوز فعال نشده", ok).apply { gravity = Gravity.CENTER })
                if (!ok) {
                    body.addView(UiKit.primaryButton(this, "باز کردن دسترس‌پذیری") { Perms.openA11y(this) })
                    val help = UiKit.card(this)
                    help.addView(UiKit.text(this, "اگر «ولورا» خاکستری بود:", 14f, isBold = true))
                    help.addView(UiKit.text(this, "۱. یک بار رویش بزنید و پیغام را ببندید.\n۲. دکمه‌ی پایین ← منوی ⋮ بالا ← «اجازه دادن به تنظیمات محدودشده».\n۳. برگردید و روشنش کنید.", 13f, UiKit.MUTED))
                    help.addView(UiKit.secondaryButton(this, "اطلاعات برنامه") { Perms.openAppInfo(this) })
                    body.addView(help)
                    body.addView(UiKit.secondaryButton(this, "بعداً") { go(2) })
                } else body.addView(UiKit.primaryButton(this, "ادامه") { go(2) })
            }
            2 -> {
                val ok = android.provider.Settings.canDrawOverlays(this)
                header(R.drawable.ic_touch, "نمایش روی برنامه‌ها", "این مجوز اختیاری است و به ولورا اجازه می‌دهد روی برنامه‌های دیگر نمایش داده شود.")
                if (!ok) body.addView(UiKit.primaryButton(this, "باز کردن تنظیمات نمایش") { UiKit.overlaySettings(this) })
                else body.addView(UiKit.pill(this, "✓ فعال است", true))
                body.addView(UiKit.secondaryButton(this, if (ok) "ادامه" else "فعلاً نه") { go(3) })
            }
            3 -> {
                val ok = Perms.mic(this) && Perms.notif(this)
                header(R.drawable.ic_mic, "میکروفون", "برای شنیدن فرمان‌ها و کلمه‌ی بیدارباش.")
                body.addView(UiKit.pill(this, if (ok) "✓ اجازه داده شد" else "هنوز اجازه نداده‌اید", ok).apply { gravity = Gravity.CENTER })
                if (!ok) body.addView(UiKit.primaryButton(this, "اجازه دادن") { ActivityCompat.requestPermissions(this, Perms.runtime, 5) })
                body.addView(if (ok) UiKit.primaryButton(this, "ادامه") { go(4) } else UiKit.secondaryButton(this, "بعداً") { go(4) })
            }
            4 -> {
                header(R.drawable.ic_key, "کلید Gemini", "ولورا برای فهمیدن و فکر کردن از مدل Gemini گوگل استفاده می‌کند که سهمیه‌ی رایگان دارد. کلید فقط روی همین گوشی و رمزگذاری‌شده ذخیره می‌شود.")
                val key = UiKit.input(this, if (prefs.apiKey.isNotBlank()) "•••• ذخیره شده" else "کلید API (AIza…)", ltr = true, password = true)
                body.addView(key)
                body.addView(UiKit.secondaryButton(this, "گرفتن کلید رایگان از AI Studio") {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                })
                val base = UiKit.input(this, "Base URL پراکسی (اختیاری)", if (prefs.baseUrl == Prefs.DEFAULT_BASE_URL) "" else prefs.baseUrl, ltr = true)
                body.addView(base)
                val result = UiKit.text(this, "", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(context, 8), 0, 0) }
                body.addView(result)
                val next = UiKit.primaryButton(this, "بررسی و ادامه") {}
                next.setOnClickListener {
                    key.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.apiKey = it }
                    prefs.baseUrl = base.text.toString()
                    if (prefs.apiKey.isBlank()) { result.text = "اول کلید را وارد کنید."; return@setOnClickListener }
                    result.text = "در حال بررسی…"
                    lifecycleScope.launch {
                        try {
                            val models = GeminiClient(prefs).listModels()
                            if (!models.contains(prefs.model)) models.firstOrNull { it.contains("flash") && !it.contains("tts") && !it.contains("live") }?.let { prefs.model = it }
                            go(5)
                        } catch (e: Exception) {
                            result.text = "خطا: ${e.message}\nاگر در ایران هستید VPN یا Base URL پراکسی بگذارید."
                        }
                    }
                }
                body.addView(next)
                body.addView(UiKit.secondaryButton(this, "بعداً") { go(5) })
            }
            5 -> {
                header(R.drawable.ic_sparkle, "کلمه‌ی بیدارباش", "هر وقت این کلمه را بگویید، ولورا خودش بیدار می‌شود؛ بدون آیکون روی صفحه. تشخیص آفلاین روی خود گوشی است.")
                val phrase = UiKit.input(this, "مثلاً: ولورا", prefs.wakePhrase)
                body.addView(phrase)
                val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100; visibility = View.GONE
                    progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY))
                }
                val status = UiKit.text(this, "", 13f, UiKit.MUTED)
                body.addView(spacer()); body.addView(progress); body.addView(status)
                body.addView(UiKit.primaryButton(this, "فعال کن") {
                    prefs.wakePhrase = phrase.text.toString()
                    if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 5); return@primaryButton }
                    enableWake(progress, status) { go(6) }
                })
                body.addView(UiKit.secondaryButton(this, "فعلاً نه") { go(6) })
            }
            else -> {
                header(null, "همه‌چیز آماده است", "از این به بعد این موارد را در «تنظیمات» پیدا می‌کنید.", OrbView.Mode.LISTENING)
                body.addView(UiKit.primaryButton(this, "بزن بریم") {
                    prefs.onboardingDone = true
                    startActivity(Intent(this, MainActivity::class.java))
                    finish()
                    @Suppress("DEPRECATION") overridePendingTransition(if (UiKit.reducedMotion(this)) 0 else R.anim.screen_enter, if (UiKit.reducedMotion(this)) 0 else R.anim.screen_exit)
                })
            }
        }
    }

    private fun enableWake(progress: ProgressBar, status: TextView, done: () -> Unit) {
        val p = prefs.wakePhrase
        if (WakeModel.isReady(this, p)) {
            prefs.wakeEnabled = true; WakeWordService.restart(this); done(); return
        }
        progress.visibility = View.VISIBLE
        status.text = "دانلود مدل تشخیص (حدود ${WakeModel.sizeMb(p)} مگابایت، فقط یک بار)…"
        lifecycleScope.launch {
            try {
                WakeModel.download(this@OnboardingActivity, p) { v -> runOnUiThread { progress.progress = v } }
                prefs.wakeEnabled = true
                WakeWordService.restart(this@OnboardingActivity)
                done()
            } catch (e: Exception) {
                status.text = "خطا: ${e.message}"
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (step == 3) render()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (step > 0) go(step - 1) else super.onBackPressed() }
}
