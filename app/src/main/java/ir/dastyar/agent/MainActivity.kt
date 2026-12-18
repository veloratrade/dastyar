package ir.dastyar.agent

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity(), AgentService.Listener {

    private lateinit var prefs: Prefs
    private lateinit var voice: VoiceInput
    private lateinit var input: EditText
    private lateinit var a11yStatus: TextView
    private lateinit var overlayStatus: TextView
    private lateinit var micStatus: TextView
    private lateinit var keyStatus: TextView
    private lateinit var replyText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        voice = VoiceInput(this, prefs)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL

        val c = this
        val root = UiKit.column(c, 18).apply { setBackgroundColor(Color.parseColor("#F8FAFC")) }

        // سرتیتر
        val header = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(UiKit.title(c, "🤖 دستیار", 24f).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(UiKit.button(c, "⚙ تنظیمات", "#334155") {
            startActivity(Intent(c, SettingsActivity::class.java))
        }.apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT) })
        root.addView(header)
        root.addView(UiKit.body(c, "گوشی‌ات را با صدا یا متن کنترل کن. دستیار صفحه را می‌بیند و خودش تپ و تایپ می‌کند."))

        // دستور
        val cmd = UiKit.card(c)
        cmd.addView(UiKit.title(c, "چه کاری انجام بدهم؟", 16f))
        input = EditText(c).apply {
            hint = "مثلاً: تلگرام را باز کن و به علی بنویس «دیر می‌رسم»"
            minLines = 2; maxLines = 5
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.TOP or Gravity.START
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        cmd.addView(input)
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(UiKit.button(c, "▶ اجرا") { runCommand(input.text.toString()) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = UiKit.dp(c, 6) }
        })
        row.addView(UiKit.button(c, "🎙 بگو", "#F59E0B") { listen() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        cmd.addView(row)
        cmd.addView(UiKit.button(c, "⏹ توقف", "#DC2626") { AgentService.instance?.stopAgent("متوقف شد.") })
        root.addView(cmd)

        // پاسخ
        val replyCard = UiKit.card(c)
        replyCard.addView(UiKit.title(c, "آخرین پاسخ", 16f))
        replyText = UiKit.body(c, prefs.lastReply.ifBlank { "—" }).apply { setTextIsSelectable(true) }
        replyCard.addView(replyText)
        root.addView(replyCard)

        // راه‌اندازی
        val setup = UiKit.card(c)
        setup.addView(UiKit.title(c, "راه‌اندازی", 16f))
        a11yStatus = UiKit.body(c, "")
        setup.addView(a11yStatus)
        setup.addView(UiKit.button(c, "۱) فعال‌کردن دسترس‌پذیری") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(c, "«دستیار» را پیدا و روشن کنید", Toast.LENGTH_LONG).show()
        })
        setup.addView(UiKit.body(c, "اگر کلید روشن‌کردن خاکستری بود («تنظیم محدودشده»)، دکمه‌ی زیر را بزنید، از منوی ⋮ بالای صفحه «اجازه‌دادن به تنظیمات محدودشده» را انتخاب کنید و دوباره امتحان کنید.").apply { textSize = 12f })
        setup.addView(UiKit.button(c, "اطلاعات برنامه (رفع محدودیت)", "#64748B") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        overlayStatus = UiKit.body(c, "")
        setup.addView(overlayStatus)
        setup.addView(UiKit.button(c, "۲) مجوز نمایش روی برنامه‌ها") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        micStatus = UiKit.body(c, "")
        setup.addView(micStatus)
        setup.addView(UiKit.button(c, "۳) اجازه‌ی میکروفون") { askMic() })
        keyStatus = UiKit.body(c, "")
        setup.addView(keyStatus)
        setup.addView(UiKit.button(c, "۴) وارد کردن کلید Gemini") { startActivity(Intent(c, SettingsActivity::class.java)) })
        root.addView(setup)

        root.addView(UiKit.body(c, "امنیت: قبل از پرداخت، فرستادن پیام، حذف یا نصب از شما تأیید گرفته می‌شود و فیلدهای رمز هرگز خوانده نمی‌شوند.").apply {
            textSize = 12f; setPadding(0, UiKit.dp(c, 12), 0, 0)
        })

        setContentView(ScrollView(c).apply { addView(root); isFillViewport = true })
    }

    override fun onResume() {
        super.onResume()
        AgentService.listeners.add(this)
        refreshStatus()
        replyText.text = prefs.lastReply.ifBlank { "—" }
    }

    override fun onPause() {
        super.onPause()
        AgentService.listeners.remove(this)
        voice.cancel()
    }

    private fun isA11yEnabled(): Boolean {
        if (AgentService.instance != null) return true
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(this, AgentService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun refreshStatus() {
        a11yStatus.text = if (isA11yEnabled()) "✅ دسترس‌پذیری روشن است" else "❌ دسترس‌پذیری خاموش است"
        overlayStatus.text = if (Settings.canDrawOverlays(this)) "✅ نمایش روی برنامه‌ها مجاز است" else "⚪ نمایش روی برنامه‌ها (اختیاری؛ حباب با دسترس‌پذیری هم کار می‌کند)"
        micStatus.text = if (hasMic()) "✅ میکروفون مجاز است" else "❌ میکروفون مجاز نیست"
        keyStatus.text = if (prefs.apiKey.isNotBlank()) "✅ کلید API ذخیره شده — مدل: ${prefs.model}" else "❌ کلید API وارد نشده"
    }

    private fun askMic() {
        if (!hasMic()) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 7)
        else Toast.makeText(this, "میکروفون از قبل مجاز است", Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun listen() {
        if (!hasMic()) { askMic(); return }
        input.setText("")
        input.hint = "بگویید…"
        voice.listen(
            onPartial = { input.hint = it; if (it != "بگویید…" && it != "در حال تشخیص…") input.setText(it) },
            onResult = { text -> input.setText(text); runCommand(text) },
            onError = { input.hint = it; Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
        )
    }

    private fun runCommand(text: String) {
        val t = text.trim()
        if (t.isEmpty()) { Toast.makeText(this, "اول بنویسید یا بگویید چه کنم", Toast.LENGTH_SHORT).show(); return }
        if (prefs.apiKey.isBlank()) {
            Toast.makeText(this, "اول کلید Gemini را در تنظیمات وارد کنید", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, SettingsActivity::class.java)); return
        }
        val svc = AgentService.instance
        if (svc == null) {
            Toast.makeText(this, "اول دسترس‌پذیری «دستیار» را روشن کنید", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        svc.startTask(t)
        input.setText("")
        // اپ کنار می‌رود تا دستیار صفحه‌ی قبلی را ببیند
        moveTaskToBack(true)
    }

    override fun onServiceStateChanged(connected: Boolean) { runOnUiThread { refreshStatus() } }
    override fun onReply(text: String) { runOnUiThread { replyText.text = text } }
}
