package ir.dastyar.agent

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {
    private val prefs get() = DastyarApp.app.prefs
    private lateinit var permsBox: LinearLayout
    private lateinit var setupBox: LinearLayout
    private lateinit var keyInput: android.widget.EditText
    private lateinit var aiCard: LinearLayout
    private lateinit var scrollView: ScrollView
    /** «تست اتصال» در همین صفحه موفق شد */
    private var keyTested = false
    private var lastSetupDone = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        window.statusBarColor = UiKit.c(UiKit.BG_DEEP)
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG_DEEP)) }

        val top = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6)) }
        top.addView(UiKit.iconButton(this, R.drawable.ic_back, "بازگشت") { finish() })
        top.addView(UiKit.text(this, "تنظیمات", UiKit.HEADING, isBold = true).apply { setPaddingRelative(UiKit.dp(ctx, 12), 0, 0, 0); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        top.addView(UiKit.logoBadge(this, 34))
        root.addView(top)

        // ───── راه‌اندازی (چهار گام) و دسترسی‌های بیشتر
        setupBox = UiKit.column(this)
        root.addView(setupBox)
        root.addView(UiKit.secondaryButton(this, "راهنمای راه‌اندازی") {
            startActivity(Intent(this, OnboardingActivity::class.java).putExtra(OnboardingActivity.EXTRA_FROM_SETTINGS, true))
        })
        root.addView(UiKit.section(this, "دسترسی‌های بیشتر"))
        permsBox = UiKit.card(this)
        root.addView(permsBox)

        // ───── هوش مصنوعی
        root.addView(UiKit.section(this, "هوش مصنوعی (Gemini)"))
        val ai = UiKit.card(this)
        val key = UiKit.input(this, if (prefs.apiKey.isNotBlank()) "•••• کلید ذخیره شده" else "کلید API", ltr = true, password = true)
        ai.addView(UiKit.text(this, "کلید API", 13f, UiKit.MUTED)); ai.addView(key)
        keyInput = key; aiCard = ai
        ai.addView(UiKit.text(this, "مدل", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
        val model = AutoCompleteTextView(this).apply {
            setText(prefs.model); threshold = 0; textSize = 15f; typeface = UiKit.font(ctx)
            setTextColor(UiKit.c(UiKit.TEXT)); background = UiKit.rounded(UiKit.SURFACE2, 14, ctx, UiKit.STROKE)
            setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 12))
            textDirection = View.TEXT_DIRECTION_LTR
            setAdapter(object : ArrayAdapter<String>(ctx, android.R.layout.simple_dropdown_item_1line, Prefs.SUGGESTED_MODELS) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    super.getView(position, convertView, parent).also { v -> (v as? TextView)?.text = Prefs.modelLabel(getItem(position).orEmpty()) }
            })
            setOnClickListener { showDropDown() }
        }
        ai.addView(model)
        ai.addView(UiKit.text(this, "مدل پاسخ سریع (گپ، سؤال، دستور یک‌قدمی)", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
        val quickModel = AutoCompleteTextView(this).apply {
            setText(prefs.quickModel); threshold = 0; textSize = 15f; typeface = UiKit.font(ctx)
            setTextColor(UiKit.c(UiKit.TEXT)); background = UiKit.rounded(UiKit.SURFACE2, 14, ctx, UiKit.STROKE)
            setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 12), UiKit.dp(ctx, 14), UiKit.dp(ctx, 12))
            textDirection = View.TEXT_DIRECTION_LTR
            setAdapter(ArrayAdapter(ctx, android.R.layout.simple_dropdown_item_1line, Prefs.SUGGESTED_QUICK_MODELS))
            setOnClickListener { showDropDown() }
        }
        ai.addView(quickModel)
        ai.addView(UiKit.text(this, "سرعت پاسخ", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
        val speedRow = UiKit.row(this)
        val speeds = listOf("off" to "خیلی سریع", "low" to "سریع", "medium" to "متعادل", "high" to "دقیق")
        val speedViews = mutableListOf<TextView>()
        fun paintSpeeds() = speedViews.forEachIndexed { i, v ->
            val sel = speeds[i].first == prefs.thinking
            v.background = if (sel) UiKit.gradient(ctx, 12, UiKit.PRIMARY2, UiKit.PRIMARY, UiKit.GOLD_DARK) else UiKit.rounded(UiKit.SURFACE2, 12, ctx, UiKit.STROKE)
            v.setTextColor(UiKit.c(if (sel) UiKit.ON_PRIMARY else UiKit.TEXT))
        }
        speeds.forEach { (k, label) ->
            val v = UiKit.text(this, label, 14f, isBold = true).apply {
                gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(UiKit.dp(ctx, 3), UiKit.dp(ctx, 6), UiKit.dp(ctx, 3), 0) }
                setOnClickListener { prefs.thinking = k; paintSpeeds() }
            }
            speedViews.add(v); speedRow.addView(v)
        }
        paintSpeeds()
        ai.addView(speedRow)
        val base = UiKit.input(this, "Base URL پراکسی (خالی = گوگل)", if (prefs.baseUrl == Prefs.DEFAULT_BASE_URL) "" else prefs.baseUrl, ltr = true)
        ai.addView(UiKit.text(this, "پراکسی", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) }); ai.addView(base)
        val result = UiKit.text(this, "", 12f, UiKit.MUTED)
        ai.addView(UiKit.secondaryButton(this, "تست اتصال") {
            saveAi(key.text.toString(), model.text.toString(), base.text.toString(), quickModel.text.toString())
            result.text = "در حال تست…"
            lifecycleScope.launch {
                result.text = try {
                    val ms = GeminiClient(prefs).listModels()
                    model.setAdapter(ArrayAdapter(ctx, android.R.layout.simple_dropdown_item_1line, ms.filter { !it.contains("tts") }))
                    ("اتصال برقرار است (${ms.size} مدل)").also { keyTested = true; renderSetup() } + if (!ms.contains(prefs.model)) "\n⚠️ مدل «${prefs.model}» در فهرست نیست" else ""
                } catch (e: Exception) { "خطا: ${e.message}" }
            }
        })
        ai.addView(result)
        root.addView(ai)

        // ───── صدا
        root.addView(UiKit.section(this, "صدا"))
        val vc = UiKit.card(this)
        val swSpeak = GoldSwitch(this).apply { isChecked = prefs.speakReplies; setOnCheckedChangeListener { _, b -> prefs.speakReplies = b } }
        vc.addView(UiKit.settingRow(this, "جواب صوتی", "پاسخ‌ها با صدا خوانده شوند", swSpeak))
        vc.addView(UiKit.divider(this))
        // صدای ولورا فقط Gemini Live (بدون سقف روزانه در طرح رایگان)؛ Gemini TTS و گوینده‌ی مایکروسافت حذف شدند.
        // اگر Live وصل نشد، همان گفت‌وگو با صدای آفلاین گوشی ادامه می‌یابد و گفت‌وگوی بعد دوباره Live.
        vc.addView(UiKit.text(this, "صدای انسانی Gemini Live (رایگان و بدون سقف روزانه)", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val swDia = GoldSwitch(this).apply { isChecked = prefs.diacritics; setOnCheckedChangeListener { _, b -> prefs.diacritics = b } }
        vc.addView(UiKit.divider(this))
        vc.addView(UiKit.settingRow(this, "اعراب‌گذاری کامل", "برای تلفظ دقیق کلمات", swDia))
        vc.addView(UiKit.divider(this))
        vc.addView(UiKit.text(this, "گوینده‌ی ولورا (در همه‌ی گفت‌وگوها ثابت می‌ماند)", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val voiceViews = mutableListOf<Pair<String, TextView>>()
        fun paintVoices() = voiceViews.forEach { (name, v) ->
            val sel = name == prefs.ttsVoice
            v.background = if (sel) UiKit.gradient(ctx, 14, UiKit.PRIMARY2, UiKit.PRIMARY, UiKit.GOLD_DARK) else UiKit.rounded(UiKit.SURFACE2, 14, ctx, UiKit.STROKE)
            v.setTextColor(UiKit.c(if (sel) UiKit.ON_PRIMARY else UiKit.TEXT))
        }
        for ((title, list) in listOf("صدای زن" to Prefs.VOICES_FEMALE, "صدای مرد" to Prefs.VOICES_MALE)) {
            vc.addView(UiKit.text(this, title, 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 8), 0, 0) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            list.forEach { (name, label) ->
                val v = UiKit.text(this, label, 13f, isBold = true).apply {
                    setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 8), UiKit.dp(ctx, 14), UiKit.dp(ctx, 8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(UiKit.dp(ctx, 3), UiKit.dp(ctx, 6), UiKit.dp(ctx, 3), 0) }
                    setOnClickListener { prefs.ttsVoice = name; paintVoices(); DastyarApp.app.speaker.resetEngine(); testVoice() }
                }
                voiceViews.add(name to v); row.addView(v)
            }
            vc.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }
        paintVoices()
        vc.addView(UiKit.withIcon(UiKit.secondaryButton(this, "تست صدا") { testVoice() }, R.drawable.ic_volume, UiKit.PRIMARY))
        root.addView(vc)

        // ───── بیدارباش
        root.addView(UiKit.section(this, "کلمه‌ی بیدارباش"))
        val wk = UiKit.card(this)
        val phrase = UiKit.input(this, "مثلاً: ولورا", prefs.wakePhrase)
        val dlBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = View.GONE
            progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY))
        }
        val wstatus = UiKit.text(this, "", 12f, UiKit.MUTED)
        val swWake = GoldSwitch(this).apply { isChecked = prefs.wakeEnabled }
        swWake.setOnCheckedChangeListener { _, b ->
            if (!b) { prefs.wakeEnabled = false; WakeWordService.stop(ctx); wstatus.text = "خاموش"; return@setOnCheckedChangeListener }
            prefs.wakePhrase = phrase.text.toString()
            if (!Perms.mic(ctx)) { ActivityCompat.requestPermissions(this, Perms.runtime, 4); swWake.isChecked = false; return@setOnCheckedChangeListener }
            enableWake(dlBar, wstatus) { ok -> if (!ok) swWake.isChecked = false }
        }
        wk.addView(UiKit.settingRow(this, "گوش دادن به کلمه‌ی بیدارباش", "آفلاین، بدون آیکون روی صفحه", swWake))
        val swOff = GoldSwitch(this).apply { isChecked = prefs.wakeScreenOff; setOnCheckedChangeListener { _, b -> prefs.wakeScreenOff = b } }
        wk.addView(UiKit.divider(this))
        wk.addView(UiKit.settingRow(this, "وقتی صفحه خاموش است هم گوش بده", "مصرف باتری بیشتر", swOff))
        wk.addView(UiKit.divider(this))
        wk.addView(UiKit.text(this, "صدای بیدار شدن", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val sndRow = UiKit.row(this)
        val sndViews = mutableListOf<Pair<String, TextView>>()
        fun paintSnd() = sndViews.forEach { (k, v) ->
            val sel = k == prefs.wakeSound
            v.background = if (sel) UiKit.gradient(ctx, 12, UiKit.PRIMARY2, UiKit.PRIMARY, UiKit.GOLD_DARK) else UiKit.rounded(UiKit.SURFACE2, 12, ctx, UiKit.STROKE)
            v.setTextColor(UiKit.c(if (sel) UiKit.ON_PRIMARY else UiKit.TEXT))
        }
        Sounds.WAKE.forEach { (k, label) ->
            val v = UiKit.text(this, label, 13f, isBold = true).apply {
                gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 9), 0, UiKit.dp(ctx, 9))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(UiKit.dp(ctx, 3), UiKit.dp(ctx, 6), UiKit.dp(ctx, 3), UiKit.dp(ctx, 6)) }
                setOnClickListener { prefs.wakeSound = k; paintSnd(); Sounds.wake(ctx, k) }
            }
            sndViews.add(k to v); sndRow.addView(v)
        }
        paintSnd()
        wk.addView(sndRow)
        val swVib = GoldSwitch(this).apply { isChecked = prefs.wakeVibrate; setOnCheckedChangeListener { _, b -> prefs.wakeVibrate = b } }
        wk.addView(UiKit.settingRow(this, "لرزش کوتاه موقع بیدار شدن", null, swVib))
        wk.addView(phrase)
        wk.addView(UiKit.secondaryButton(this, "ذخیره‌ی کلمه") {
            prefs.wakePhrase = phrase.text.toString()
            if (prefs.wakeEnabled) enableWake(dlBar, wstatus) {} else wstatus.text = "ذخیره شد"
        })
        wk.addView(UiKit.text(this, "حساسیت", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
        wk.addView(SeekBar(this).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY)); thumbTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
            max = 100; progress = prefs.wakeSensitivity
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { prefs.wakeSensitivity = p }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        wk.addView(UiKit.text(this, "بیشتر = حدس‌های بیشتری از تشخیص آفلاین بررسی می‌شود؛ تطبیق خودِ کلمه همیشه دقیق است.", 12f, UiKit.MUTED))
        val swVerify = GoldSwitch(this).apply { isChecked = prefs.wakeVerify; setOnCheckedChangeListener { _, b -> prefs.wakeVerify = b } }
        wk.addView(UiKit.divider(this))
        wk.addView(UiKit.settingRow(this, "تأیید دوم کلمه (آنلاین)", "اگر در متن دقیقِ صدا خودِ کلمه نبود، بی‌صدا بسته می‌شود؛ جلوی بیدار شدن بی‌جا را می‌گیرد", swVerify))
        wk.addView(dlBar); wk.addView(wstatus)
        wstatus.text = if (prefs.wakeEnabled) (if (WakeWordService.isRunning) "✓ در حال گوش دادن" else "روشن") else "خاموش"
        root.addView(wk)

        // ───── تماس و گفت‌وگو
        root.addView(UiKit.section(this, "تماس و گفت‌وگو"))
        val cl = UiKit.card(this)
        val swCall = GoldSwitch(this).apply { isChecked = prefs.callAwareMic; setOnCheckedChangeListener { _, b -> prefs.callAwareMic = b } }
        cl.addView(UiKit.settingRow(this, "میکروفون وسط تماس خاموش", "در تماس تلفنی یا اینترنتی، بیدارباش و گفت‌وگو میکروفون را رها می‌کنند و بعد از تماس برمی‌گردند", swCall))
        cl.addView(UiKit.divider(this))
        cl.addView(UiKit.text(this, "قطع حرف ولورا با صحبت شما", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val biRow = UiKit.row(this)
        val biViews = mutableListOf<Pair<String, TextView>>()
        fun paintBi() = biViews.forEach { (k, v) ->
            val sel = k == prefs.bargeIn
            v.background = if (sel) UiKit.gradient(ctx, 12, UiKit.PRIMARY2, UiKit.PRIMARY, UiKit.GOLD_DARK) else UiKit.rounded(UiKit.SURFACE2, 12, ctx, UiKit.STROKE)
            v.setTextColor(UiKit.c(if (sel) UiKit.ON_PRIMARY else UiKit.TEXT))
        }
        listOf("on" to "همیشه", "auto" to "فقط هدفون", "off" to "خاموش").forEach { (k, label) ->
            val v = UiKit.text(this, label, 13f, isBold = true).apply {
                gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 9), 0, UiKit.dp(ctx, 9))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(UiKit.dp(ctx, 3), UiKit.dp(ctx, 6), UiKit.dp(ctx, 3), UiKit.dp(ctx, 6)) }
                setOnClickListener { prefs.bargeIn = k; paintBi() }
            }
            biViews.add(k to v); biRow.addView(v)
        }
        paintBi()
        cl.addView(biRow)
        cl.addView(UiKit.text(this, "وقتی ولورا حرف می‌زند و شما شروع به صحبت کنید، صدایش فوراً آرام و بعد قطع می‌شود و حرف شما شنیده می‌شود. روی بلندگو هم کار می‌کند: صدای خود ولورا با حذف پژواک و مقایسه با صدای در حال پخش کنار گذاشته می‌شود. اگر روی گوشی شما بی‌جا قطع می‌شد، «فقط هدفون» را بزنید.", 12f, UiKit.MUTED))
        cl.addView(UiKit.divider(this))
        cl.addView(UiKit.settingRow(this, "تماس هوشمند (ولورا با مخاطب حرف می‌زند)", "جفت کردن یک‌باره با اشکال‌زدایی بی‌سیم و «روشن کردن» بعد از هر ری‌استارت", null, icon = R.drawable.ic_phone) {
            startActivity(Intent(this, ir.dastyar.agent.calls.CallSetupActivity::class.java))
        })
        root.addView(cl)

        // ───── ایجنت
        root.addView(UiKit.section(this, "ایجنت و امنیت"))
        val ag = UiKit.card(this)
        val swShot = GoldSwitch(this).apply { isChecked = prefs.sendScreenshot; setOnCheckedChangeListener { _, b -> prefs.sendScreenshot = b } }
        ag.addView(UiKit.settingRow(this, "اسکرین‌شات هوشمند", "وقتی صفحه عوض شد فرستاده می‌شود (فیلد رمز هرگز)", swShot))
        ag.addView(UiKit.divider(this))
        // به‌جای «گفتن هر اقدام»: گزارش کوتاه و طبیعی با صدا (یه لحظه…، دارم واتساپ رو باز می‌کنم…) با فاصله و بی‌تکرار (WorkNarrator)
        val swSteps = GoldSwitch(this).apply { isChecked = prefs.narrateWork; setOnCheckedChangeListener { _, b -> prefs.narrateWork = b } }
        ag.addView(UiKit.settingRow(this, "گزارش صوتی کارها", "وسط کار با صدا می‌گوید دارد چه می‌کند", swSteps))
        ag.addView(UiKit.divider(this))
        val stepsLabel = UiKit.text(this, "حداکثر اقدام برای هر کار: ${prefs.maxSteps}", 14f)
        ag.addView(stepsLabel.apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        ag.addView(SeekBar(this).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY)); thumbTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
            max = 24; progress = prefs.maxSteps - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { prefs.maxSteps = p + 1; stepsLabel.text = "حداکثر اقدام برای هر کار: ${p + 1}" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        ag.addView(UiKit.divider(this))
        // سیاست تأیید ثابت است (SafetyGuard): فقط نمایش، بدون کلید خاموش کردن
        ag.addView(UiKit.settingRow(this, "تأیید قبل از پرداخت، ارسال، حذف و نصب", "همیشه فعال؛ هر تماس فقط یک بار پرسیده می‌شود", UiKit.pill(this, "همیشه ✓", true), icon = R.drawable.ic_shield))
        root.addView(ag)

        // ───── حافظه ولورا
        root.addView(UiKit.section(this, "حافظه ولورا"))
        val mm = UiKit.card(this)
        val swMem = GoldSwitch(this).apply { isChecked = prefs.memoryEnabled; setOnCheckedChangeListener { _, b -> prefs.memoryEnabled = b } }
        mm.addView(UiKit.settingRow(this, "به خاطر سپردن گفت‌وگوها", "فقط متن، رمزگذاری‌شده روی همین گوشی؛ هیچ صدایی ذخیره نمی‌شود", swMem))
        mm.addView(UiKit.divider(this))
        memSummary = UiKit.text(this, "", 13f, UiKit.MUTED)
        mm.addView(UiKit.settingRow(this, "دیدن و ویرایش حافظه", null, null, icon = R.drawable.ic_brain) { showMemory() })
        mm.addView(memSummary.apply { setPadding(0, UiKit.dp(ctx, 4), 0, UiKit.dp(ctx, 4)) })
        mm.addView(UiKit.secondaryButton(this, "پاک کردن همه‌ی حافظه") {
            android.app.AlertDialog.Builder(this)
                .setTitle("پاک کردن همه‌ی حافظه؟")
                .setMessage("همه‌ی گفت‌وگوهای به‌یادمانده، زمینه (آخرین شخص، آهنگ، کار نیمه‌کاره) و چیزهایی که ولورا درباره‌ی شما ذخیره کرده پاک می‌شود. برگشت‌پذیر نیست.")
                .setPositiveButton("پاک کن") { _, _ -> DastyarApp.app.memory.clearAll(); renderMemSummary(); Toast.makeText(this, "حافظه پاک شد", Toast.LENGTH_SHORT).show() }
                .setNegativeButton("نه", null).show()
        })
        root.addView(mm)
        renderMemSummary()

        // ───── گزارش‌ها و عیب‌یابی
        root.addView(UiKit.section(this, "گزارش‌ها و عیب‌یابی"))
        val lg = UiKit.card(this)
        // گزارش اقدام‌ها: فقط زمان، ابزار، اپ، دسته‌ی ریسک و نتیجه؛ بدون هیچ متن تایپ‌شده یا متن صفحه
        lg.addView(UiKit.settingRow(this, "گزارش اقدام‌ها", "رمزگذاری‌شده و بدون محتوا (فقط نوع اقدام، اپ و نتیجه)", null, icon = R.drawable.ic_layers) { showActionLog() })
        lg.addView(UiKit.secondaryButton(this, "کپی گزارش صدا") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("tts", DastyarApp.app.speaker.diagnostics()))
            Toast.makeText(ctx, "گزارش صدا کپی شد", Toast.LENGTH_SHORT).show()
        })
        // ───── عیب‌یابی
        DastyarApp.app.lastCrash()?.let { crash ->
            val dbg = lg
            dbg.addView(UiKit.divider(this))
            dbg.addView(UiKit.text(this, "آخرین خطای برنامه ثبت شده. اگر مشکلی بود، کپی کنید و بفرستید.", 13f, UiKit.MUTED))
            dbg.addView(UiKit.secondaryButton(this, "کپی گزارش خطا") {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("crash", crash))
                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
            })
            dbg.addView(UiKit.secondaryButton(this, "پاک کردن گزارش خطا") { DastyarApp.app.clearCrash(); Toast.makeText(ctx, "پاک شد", Toast.LENGTH_SHORT).show() })
        }
        root.addView(lg)

        // ───── درباره و به‌روزرسانی
        root.addView(UiKit.section(this, "درباره و به‌روزرسانی"))
        val ab = UiKit.card(this)
        ab.addView(UiKit.settingRow(this, "ولورا ${BuildConfig.VERSION_NAME}", "کد نسخه ${BuildConfig.VERSION_CODE} · نسخه‌ی تازه روی همین نسخه نصب می‌شود و تنظیمات و کلید می‌مانند", null, icon = R.drawable.ic_info))
        root.addView(ab)

        root.addView(UiKit.primaryButton(this, "ذخیره") {
            saveAi(key.text.toString(), model.text.toString(), base.text.toString(), quickModel.text.toString())
            Toast.makeText(ctx, "ذخیره شد", Toast.LENGTH_SHORT).show(); finish()
        })
        root.addView(UiKit.text(this, "ولورا ${BuildConfig.VERSION_NAME}", 12f, UiKit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 16), 0, UiKit.dp(ctx, 24)) })

        scrollView = ScrollView(this).apply { setBackgroundColor(UiKit.c(UiKit.BG_DEEP)); isVerticalScrollBarEnabled = false; addView(root) }
        setContentView(scrollView)
        // کارت‌ها پشت سر هم نرم وارد می‌شوند
        for (i in 0 until root.childCount) UiKit.fadeInUp(root.getChildAt(i), minOf(i, 12) * 22L)
    }

    override fun onResume() { super.onResume(); renderSetup(); renderPerms() }

    private fun setupDone(): Set<SetupStep> = buildSet {
        if (Perms.a11y(this@SettingsActivity)) add(SetupStep.ACCESSIBILITY)
        if (Perms.overlay(this@SettingsActivity)) add(SetupStep.OVERLAY)
        if (Perms.mic(this@SettingsActivity)) add(SetupStep.MICROPHONE)
        if (prefs.apiKey.isNotBlank()) add(SetupStep.GEMINI_KEY)
    }

    /** کارت بالای تنظیمات: «راه‌اندازی ولورا — ۳ از ۴ گام» با نوار پیشرفت و وضعیت زنده‌ی هر گام. */
    private fun renderSetup() {
        val ctx = this
        val done = setupDone()
        setupBox.removeAllViews()
        val head = UiKit.column(this, 16).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR, intArrayOf(UiKit.c("#332812"), UiKit.c(UiKit.SURFACE2))).apply {
                cornerRadius = UiKit.dp(ctx, 18).toFloat(); setStroke(UiKit.dp(ctx, 1), UiKit.c("#55D4AF37"))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = UiKit.dp(ctx, 10) }
        }
        val r = UiKit.row(this)
        r.addView(UiKit.text(this, "راه‌اندازی ولورا", 16f, UiKit.PRIMARY2, true).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        r.addView(UiKit.text(this, SetupChecklist.label(done), 15f, UiKit.PRIMARY2, true))
        head.addView(r)
        val track = android.widget.FrameLayout(this).apply {
            background = UiKit.rounded("#88060605", 5, ctx)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 6)).apply { topMargin = UiKit.dp(ctx, 14) }
        }
        val fill = View(this).apply { background = UiKit.gradient(ctx, 5, UiKit.PRIMARY2, UiKit.PRIMARY, UiKit.PRIMARY2); pivotX = 0f }
        track.addView(fill, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        head.addView(track)
        val frac = SetupChecklist.fraction(done)
        // راست‌به‌چپ: نوار از سمت راست پر می‌شود
        track.post {
            fill.pivotX = track.width.toFloat()
            val from = if (lastSetupDone < 0 || UiKit.reducedMotion(ctx)) frac else lastSetupDone / SetupChecklist.steps.size.toFloat()
            fill.scaleX = from
            if (from != frac) fill.animate().scaleX(frac).setDuration(600).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
            lastSetupDone = SetupChecklist.doneCount(done)
        }
        head.contentDescription = "راه‌اندازی ولورا، ${SetupChecklist.label(done)}"
        setupBox.addView(head)

        val list = UiKit.card(this)
        SetupChecklist.steps.forEachIndexed { i, step ->
            if (i > 0) list.addView(UiKit.divider(this))
            val ok = step in done
            val sub = when (step) {
                SetupStep.GEMINI_KEY -> if (!ok) "هنوز وارد نشده" else if (keyTested) "ذخیره شده · تست اتصال موفق" else "ذخیره شده"
                SetupStep.ACCESSIBILITY -> if (ok) "ولورا صفحه را می‌بیند و اجرا می‌کند" else "برای کنترل صفحه لازم است"
                SetupStep.MICROPHONE -> if (ok) "اجازه‌ی ضبط صدا داده شده" else "برای فرمان صوتی و بیدارباش"
                SetupStep.OVERLAY -> if (ok) "گوی شناور هنگام انجام کار" else "اختیاری؛ برای گوی شناور و صفحه‌ی تماس"
            }
            val icon = when (step) { SetupStep.GEMINI_KEY -> R.drawable.ic_key; SetupStep.ACCESSIBILITY -> R.drawable.ic_access; SetupStep.MICROPHONE -> R.drawable.ic_mic; SetupStep.OVERLAY -> R.drawable.ic_layers }
            list.addView(UiKit.settingRow(this, step.title, sub, UiKit.pill(this, if (ok) "${step.ok} ✓" else "فعال‌سازی", ok), icon = icon) { if (!ok) fixStep(step) })
        }
        setupBox.addView(list)
    }

    private fun fixStep(step: SetupStep) {
        when (step) {
            SetupStep.ACCESSIBILITY -> Perms.openA11y(this)
            SetupStep.OVERLAY -> Perms.openOverlay(this)
            SetupStep.MICROPHONE -> ActivityCompat.requestPermissions(this, Perms.runtime, 4)
            SetupStep.GEMINI_KEY -> {
                scrollView.post { scrollView.smoothScrollTo(0, aiCard.top - UiKit.dp(this, 40)) }
                keyInput.requestFocus()
                getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(keyInput, 0)
            }
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(R.anim.screen_hold, R.anim.screen_exit)
    }

    private lateinit var memSummary: TextView

    private fun renderMemSummary() {
        val m = DastyarApp.app.memory
        memSummary.text = "${m.facts.items.size} مورد ذخیره‌شده · ${m.history.turns.size + m.history.summary.size} نوبت گفت‌وگو به یاد مانده"
    }

    /** فهرست چیزهایی که ولورا درباره‌ی کاربر به یاد دارد: حذف تکی، افزودن دستی، و دیدن زمینه‌ی فعلی. */
    private fun showMemory() {
        val m = DastyarApp.app.memory
        val facts = m.facts.items.toList()
        val items = (facts.map { "• " + it.text } + listOf("＋ افزودن چیز تازه", "زمینه‌ی فعلی و آخرین گفت‌وگوها…")).toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle(if (facts.isEmpty()) "حافظه ولورا (هنوز چیزی ذخیره نشده)" else "حافظه ولورا — برای حذف روی هر مورد بزنید")
            .setItems(items) { _, i ->
                when {
                    i < facts.size -> android.app.AlertDialog.Builder(this).setMessage("«${facts[i].text}» فراموش شود؟")
                        .setPositiveButton("فراموش کن") { _, _ -> m.removeFactAt(i); renderMemSummary(); showMemory() }
                        .setNegativeButton("نه") { _, _ -> showMemory() }.show()
                    i == facts.size -> {
                        val input = UiKit.input(this, "مثلاً: خواهرم اسمش ساراست")
                        android.app.AlertDialog.Builder(this).setTitle("افزودن به حافظه").setView(input)
                            .setPositiveButton("ذخیره") { _, _ ->
                                val r = m.addFact(input.text.toString())
                                Toast.makeText(this, if (r == UserFacts.AddResult.REJECTED_SENSITIVE) "رمز، کد و شماره‌ی کارت ذخیره نمی‌شود" else "ذخیره شد", Toast.LENGTH_SHORT).show()
                                renderMemSummary(); showMemory()
                            }.setNegativeButton("لغو", null).show()
                    }
                    else -> {
                        val txt = m.systemBlock().ifBlank { "هنوز چیزی به یاد نمانده." }
                        val tv = TextView(this).apply { text = txt; textSize = 12f; setTextIsSelectable(true); setPadding(UiKit.dp(context, 16), UiKit.dp(context, 8), UiKit.dp(context, 16), UiKit.dp(context, 8)) }
                        android.app.AlertDialog.Builder(this).setTitle("آنچه ولورا الان به یاد دارد")
                            .setView(ScrollView(this).apply { addView(tv) })
                            .setPositiveButton("بستن", null)
                            .setNegativeButton("فراموش کردن گفت‌وگوها") { _, _ -> m.clearConversation(); renderMemSummary() }.show()
                    }
                }
            }
            .setPositiveButton("بستن", null)
            .show()
    }

    private fun showActionLog() {
        val lines = prefs.actionLog.split('\n').filter { it.isNotBlank() }.takeLast(80).reversed()
        val df = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US)
        val text = if (lines.isEmpty()) "هنوز اقدامی ثبت نشده." else lines.joinToString("\n") { l ->
            val p = l.split('|')
            if (p.size < 5) l else "${df.format(java.util.Date(p[0].toLongOrNull() ?: 0))}  ${p[1]}  ${p[2]}  ${if (p[3] != "NONE") p[3] + "  " else ""}${p[4]}"
        }
        val tv = TextView(this).apply {
            this.text = text; textSize = 11f; setTextIsSelectable(true); textDirection = View.TEXT_DIRECTION_LTR
            setPadding(UiKit.dp(context, 16), UiKit.dp(context, 8), UiKit.dp(context, 16), UiKit.dp(context, 8))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("گزارش اقدام‌ها (${lines.size})")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("بستن", null)
            .setNegativeButton("پاک کردن گزارش") { _, _ -> prefs.actionLog = ""; Toast.makeText(this, "پاک شد", Toast.LENGTH_SHORT).show() }
            .show()
    }

    private fun renderPerms() {
        val ctx = this
        permsBox.removeAllViews()
        fun item(title: String, ok: Boolean, action: () -> Unit) {
            permsBox.addView(UiKit.settingRow(this, title, null, UiKit.pill(ctx, if (ok) "مجاز ✓" else "فعال‌سازی", ok)) { if (!ok) action() })
        }
        item("اعلان‌ها (وضعیت کار و بیدارباش)", Perms.notif(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 4) }
        permsBox.addView(UiKit.divider(this))
        // فایل‌ها: برای پیدا کردن و فرستادن PDF/اسناد (اندروید ۱۱+ فقط با «دسترسی به همه‌ی فایل‌ها»)
        val filesOk = if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager()
            else HelperActivity.has(this, android.Manifest.permission.READ_EXTERNAL_STORAGE)
        item("دسترسی به فایل‌ها (پیدا کردن و فرستادن فایل)", filesOk) {
            if (android.os.Build.VERSION.SDK_INT >= 30) try {
                startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:$packageName")))
            } catch (_: Exception) { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            else ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 5)
        }
        permsBox.addView(UiKit.divider(this))
        val audioPerm = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
        val commPerms = arrayOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.CALL_PHONE, audioPerm)
        item("مخاطبین، تماس و آهنگ‌های گوشی", HelperActivity.has(this, *commPerms)) { ActivityCompat.requestPermissions(this, commPerms, 6) }
        permsBox.addView(UiKit.divider(this))
        // اختیاری: فقط برای گزارش صادقانه‌ی «در حال شماره‌گیری / off-hook / تمام شد»
        item("وضعیت تماس (اختیاری)", HelperActivity.has(this, android.Manifest.permission.READ_PHONE_STATE)) {
            ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.READ_PHONE_STATE), 7)
        }
        permsBox.addView(UiKit.divider(this))
        permsBox.addView(UiKit.settingRow(this, "رفع «تنظیم محدودشده»", "اطلاعات برنامه ← ⋮ ← اجازه دادن", null) { Perms.openAppInfo(this) })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); renderPerms(); renderSetup()
        CallMonitor.refreshTelephony()
    }

    private fun saveAi(key: String, model: String, base: String, quick: String) {
        key.trim().takeIf { it.isNotEmpty() }?.let { prefs.apiKey = it }
        prefs.model = model; prefs.quickModel = quick; prefs.baseUrl = base
    }

    private fun testVoice() {
        val sp = DastyarApp.app.speaker
        sp.resetEngine()
        val s = if (prefs.language.startsWith("fa")) "سَلام! مَن وِلورا هَستَم. هَر کاری داشتی، بِگو." else "Hi! I'm Velora."
        sp.speak(s) {
            Toast.makeText(this, "صدا پخش شد. اگر نشنیدی، «کپی گزارش صدا» را بزن و بفرست.", Toast.LENGTH_LONG).show()
        }
    }

    private fun enableWake(progress: ProgressBar, status: TextView, done: (Boolean) -> Unit) {
        val p = prefs.wakePhrase
        if (WakeModel.isReady(this, p)) {
            prefs.wakeEnabled = true; WakeWordService.restart(this); status.text = "✓ در حال گوش دادن به «$p»"; done(true); return
        }
        progress.visibility = View.VISIBLE
        status.text = "دانلود مدل تشخیص (حدود ${WakeModel.sizeMb(p)} مگابایت، یک بار)…"
        lifecycleScope.launch {
            try {
                WakeModel.download(this@SettingsActivity, p) { v -> runOnUiThread { progress.progress = v } }
                prefs.wakeEnabled = true
                WakeWordService.restart(this@SettingsActivity)
                progress.visibility = View.GONE
                status.text = "✓ در حال گوش دادن به «$p»"
                done(true)
            } catch (e: Exception) {
                progress.visibility = View.GONE
                status.text = "خطا: ${e.message}"
                done(false)
            }
        }
    }
}
