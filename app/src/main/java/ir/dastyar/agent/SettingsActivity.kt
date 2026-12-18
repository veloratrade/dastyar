package ir.dastyar.agent

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

@Suppress("UseSwitchCompatOrMaterialCode")
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var keyInput: EditText
    private lateinit var modelInput: AutoCompleteTextView
    private lateinit var baseInput: EditText
    private lateinit var langGroup: RadioGroup
    private lateinit var swSpeak: Switch
    private lateinit var swDiacritics: Switch
    private lateinit var swSteps: Switch
    private lateinit var swShot: Switch
    private lateinit var stepsBar: SeekBar
    private lateinit var stepsLabel: TextView
    private lateinit var rateBar: SeekBar
    private lateinit var resultText: TextView
    private var speaker: Speaker? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val c = this
        val root = UiKit.column(c, 18).apply { setBackgroundColor(Color.parseColor("#F8FAFC")) }
        root.addView(UiKit.title(c, "⚙ تنظیمات", 22f))

        // Gemini
        val g = UiKit.card(c)
        g.addView(UiKit.title(c, "مغز: Gemini", 16f))
        g.addView(UiKit.body(c, "کلید API فقط روی همین گوشی و رمزگذاری‌شده ذخیره می‌شود."))
        keyInput = EditText(c).apply {
            hint = if (prefs.apiKey.isNotBlank()) "•••• ذخیره شده (برای تغییر، کلید جدید بنویسید)" else "کلید API (AIza…)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            textDirection = View.TEXT_DIRECTION_LTR
        }
        g.addView(keyInput)
        g.addView(UiKit.button(c, "گرفتن کلید رایگان از Google AI Studio", "#64748B") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        })
        g.addView(UiKit.body(c, "مدل (پیش‌فرض: ${Prefs.DEFAULT_MODEL})").apply { setPadding(0, UiKit.dp(c, 10), 0, 0) })
        modelInput = AutoCompleteTextView(c).apply {
            setText(prefs.model)
            threshold = 0
            textDirection = View.TEXT_DIRECTION_LTR
            setAdapter(ArrayAdapter(c, android.R.layout.simple_dropdown_item_1line, Prefs.SUGGESTED_MODELS))
            setOnClickListener { showDropDown() }
        }
        g.addView(modelInput)
        g.addView(UiKit.body(c, "Base URL (برای پراکسی؛ خالی = آدرس اصلی گوگل)").apply { setPadding(0, UiKit.dp(c, 10), 0, 0) })
        baseInput = EditText(c).apply {
            setText(if (prefs.baseUrl == Prefs.DEFAULT_BASE_URL) "" else prefs.baseUrl)
            hint = Prefs.DEFAULT_BASE_URL
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            textDirection = View.TEXT_DIRECTION_LTR
        }
        g.addView(baseInput)
        g.addView(UiKit.button(c, "تست اتصال و دریافت فهرست مدل‌ها", "#0EA5E9") { testConnection() })
        resultText = UiKit.body(c, "").apply { textSize = 12f; setTextIsSelectable(true) }
        g.addView(resultText)
        root.addView(g)

        // زبان و صدا
        val v = UiKit.card(c)
        v.addView(UiKit.title(c, "زبان و صدا", 16f))
        langGroup = RadioGroup(c).apply { orientation = RadioGroup.HORIZONTAL }
        val rFa = RadioButton(c).apply { text = "فارسی (fa-IR)"; id = View.generateViewId() }
        val rEn = RadioButton(c).apply { text = "English (en-US)"; id = View.generateViewId() }
        langGroup.addView(rFa); langGroup.addView(rEn)
        langGroup.check(if (prefs.language.startsWith("fa")) rFa.id else rEn.id)
        langGroup.tag = rFa.id
        v.addView(langGroup)
        swSpeak = Switch(c).apply { text = "خواندن پاسخ با صدا"; isChecked = prefs.speakReplies }
        swDiacritics = Switch(c).apply { text = "اعراب‌گذاری کامل برای تلفظ درست"; isChecked = prefs.diacritics }
        swSteps = Switch(c).apply { text = "خواندن هر قدم با صدا"; isChecked = prefs.speakSteps }
        v.addView(swSpeak); v.addView(swDiacritics); v.addView(swSteps)
        v.addView(UiKit.body(c, "سرعت گفتار").apply { setPadding(0, UiKit.dp(c, 8), 0, 0) })
        rateBar = SeekBar(c).apply { max = 100; progress = ((prefs.speechRate - 0.5f) * 100).toInt().coerceIn(0, 100) }
        v.addView(rateBar)
        v.addView(UiKit.button(c, "🔊 تست صدا", "#F59E0B") { testVoice() })
        v.addView(UiKit.body(c, "اگر صدای فارسی نیامد: تنظیمات گوشی ← دسترس‌پذیری ← خروجی تبدیل متن به گفتار، موتور Google را انتخاب و زبان فارسی را دانلود کنید.").apply { textSize = 12f })
        root.addView(v)

        // ایجنت
        val a = UiKit.card(c)
        a.addView(UiKit.title(c, "ایجنت", 16f))
        swShot = Switch(c).apply { text = "فرستادن اسکرین‌شات به مدل (دقیق‌تر، مصرف بیشتر)"; isChecked = prefs.sendScreenshot }
        a.addView(swShot)
        stepsLabel = UiKit.body(c, "حداکثر قدم: ${prefs.maxSteps}")
        a.addView(stepsLabel)
        stepsBar = SeekBar(c).apply {
            max = 24; progress = prefs.maxSteps - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { stepsLabel.text = "حداکثر قدم: ${p + 1}" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        a.addView(stepsBar)
        root.addView(a)

        root.addView(UiKit.button(c, "💾 ذخیره") { save(); Toast.makeText(c, "ذخیره شد", Toast.LENGTH_SHORT).show(); finish() })

        setContentView(ScrollView(c).apply { addView(root) })
    }

    private fun save() {
        keyInput.text.toString().trim().takeIf { it.isNotEmpty() }?.let { prefs.apiKey = it }
        prefs.model = modelInput.text.toString()
        prefs.baseUrl = baseInput.text.toString()
        prefs.language = if (langGroup.checkedRadioButtonId == langGroup.tag as Int) "fa-IR" else "en-US"
        prefs.speakReplies = swSpeak.isChecked
        prefs.diacritics = swDiacritics.isChecked
        prefs.speakSteps = swSteps.isChecked
        prefs.sendScreenshot = swShot.isChecked
        prefs.maxSteps = stepsBar.progress + 1
        prefs.speechRate = 0.5f + rateBar.progress / 100f
        AgentService.instance?.speaker?.applyLanguage()
    }

    private fun testConnection() {
        save()
        resultText.text = "در حال تست…"
        lifecycleScope.launch {
            try {
                val models = GeminiClient(prefs).listModels()
                val flash = models.filter { it.contains("flash") }
                resultText.text = "✅ اتصال برقرار است. ${models.size} مدل در دسترس.\n" +
                    (if (models.contains(prefs.model)) "مدل انتخابی موجود است." else "⚠️ مدل «${prefs.model}» در فهرست نیست.") +
                    "\nمدل‌های Flash: " + flash.joinToString("، ")
                modelInput.setAdapter(ArrayAdapter(this@SettingsActivity, android.R.layout.simple_dropdown_item_1line,
                    (flash + models).distinct()))
            } catch (e: Exception) {
                resultText.text = "❌ ${e.message}"
            }
        }
    }

    private fun testVoice() {
        save()
        val sample = if (prefs.language.startsWith("fa"))
            "سَلام! مَن دَستیارِ شُما هَستَم. هَر کاری داشتید، بِگویید تا اَنجامَش بِدَهَم."
        else "Hi! I'm your assistant. Tell me what you need."
        val s = speaker ?: Speaker(this, prefs).also { speaker = it }
        s.applyLanguageSafe()
        s.speak(sample)
        if (!s.languageAvailable) Toast.makeText(this, "صدای این زبان روی گوشی نصب نیست", Toast.LENGTH_LONG).show()
    }

    private fun Speaker.applyLanguageSafe() = try { applyLanguage() } catch (_: Exception) {}

    override fun onDestroy() {
        speaker?.shutdown()
        super.onDestroy()
    }
}
