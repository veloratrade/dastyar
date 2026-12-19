package ir.dastyar.agent

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.launch

class SettingsActivity : AppCompatActivity() {
    private val prefs get() = DastyarApp.app.prefs
    private lateinit var permsBox: LinearLayout
    private var swSpeaker: MaterialSwitch? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }

        val top = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6)) }
        top.addView(UiKit.iconButton(this, R.drawable.ic_back, "بازگشت") { finish() })
        top.addView(UiKit.text(this, "تنظیمات", 22f, isBold = true).apply { setPadding(UiKit.dp(ctx, 10), 0, 0, 0); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        top.addView(UiKit.logoBadge(this, 34))
        root.addView(top)

        // ───── مجوزها (صفحه‌ی فعال‌سازی این‌جا منتقل شده)
        root.addView(UiKit.section(this, "راه‌اندازی و مجوزها"))
        permsBox = UiKit.card(this)
        root.addView(permsBox)

        // ───── ۲.۲۹.۲: شخصی‌سازی ظاهر (پس‌زمینه‌ی گفت‌وگو، رنگ اصلی، شیشه‌ی حباب‌ها)
        root.addView(UiKit.section(this, "ظاهر"))
        root.addView(UiKit.card(this).apply {
            addView(UiKit.settingRow(ctx, "شخصی‌سازی", "پس‌زمینه‌ی گفت‌وگو، رنگ اصلی (طلایی، رزگلد، پلاتینی، زمردی، یاقوتی) و تیرگی حباب‌ها", null, R.drawable.ic_sparkle) {
                startActivity(Intent(ctx, PersonalizeActivity::class.java))
            })
        })

        // ───── هوش مصنوعی
        root.addView(UiKit.section(this, "هوش مصنوعی (Gemini)"))
        val ai = UiKit.card(this)
        val key = UiKit.input(this, if (prefs.apiKey.isNotBlank()) "•••• کلید ذخیره شده" else "کلید API", ltr = true, password = true)
        ai.addView(UiKit.text(this, "کلید API", 13f, UiKit.MUTED)); ai.addView(key)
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
            v.background = if (sel) UiKit.gradient(ctx, 12, UiKit.PRIMARY2, UiKit.PRIMARY, "#C49D38") else UiKit.rounded(UiKit.SURFACE2, 12, ctx, UiKit.STROKE)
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
            renderPerms()
            result.text = "در حال تست…"
            lifecycleScope.launch {
                result.text = try {
                    val ms = GeminiClient(prefs).listModels()
                    model.setAdapter(ArrayAdapter(ctx, android.R.layout.simple_dropdown_item_1line, ms.filter { !it.contains("tts") }))
                    "اتصال برقرار است (${ms.size} مدل)" + if (!ms.contains(prefs.model)) "\n⚠️ مدل «${prefs.model}» در فهرست نیست" else ""
                } catch (e: Exception) { "خطا: ${e.message}" }
            }
        })
        ai.addView(result)
        root.addView(ai)

        // ───── صدا و گوی (۲.۲۹.۳): گوی ولورا (۲۰ گوی، پیش‌فرض نشان ولورا) همین‌جاست
        root.addView(UiKit.section(this, "صدا و گوی"))
        root.addView(buildOrbPicker())
        val vc = UiKit.card(this)
        val swSpeak = MaterialSwitch(this).apply { isChecked = prefs.speakReplies; setOnCheckedChangeListener { _, b -> prefs.speakReplies = b } }
        vc.addView(UiKit.settingRow(this, "جواب صوتی", "پاسخ‌ها با صدا خوانده شوند", swSpeak))
        vc.addView(UiKit.divider(this))
        // صدای ولورا فقط Gemini Live (بدون سقف روزانه در طرح رایگان)؛ Gemini TTS و گوینده‌ی مایکروسافت حذف شدند.
        // اگر Live وصل نشد، همان گفت‌وگو با صدای آفلاین گوشی ادامه می‌یابد و گفت‌وگوی بعد دوباره Live.
        vc.addView(UiKit.text(this, "صدای انسانی Gemini Live (رایگان و بدون سقف روزانه)", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val swDia = MaterialSwitch(this).apply { isChecked = prefs.diacritics; setOnCheckedChangeListener { _, b -> prefs.diacritics = b } }
        vc.addView(UiKit.divider(this))
        vc.addView(UiKit.settingRow(this, "اعراب‌گذاری کامل", "برای تلفظ دقیق کلمات", swDia))
        vc.addView(UiKit.divider(this))
        vc.addView(UiKit.text(this, "گوینده‌ی ولورا (در همه‌ی گفت‌وگوها ثابت می‌ماند)", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val voiceViews = mutableListOf<Pair<String, TextView>>()
        fun paintVoices() = voiceViews.forEach { (name, v) ->
            val sel = name == prefs.ttsVoice
            v.background = if (sel) UiKit.gradient(ctx, 14, UiKit.PRIMARY2, UiKit.PRIMARY, "#C49D38") else UiKit.rounded(UiKit.SURFACE2, 14, ctx, UiKit.STROKE)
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
        vc.addView(UiKit.secondaryButton(this, "کپی گزارش صدا") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("tts", DastyarApp.app.speaker.diagnostics()))
            Toast.makeText(ctx, "گزارش صدا کپی شد", Toast.LENGTH_SHORT).show()
        })
        vc.addView(UiKit.withIcon(UiKit.secondaryButton(this, "عیب‌یابی صدا") {
            startActivity(Intent(ctx, AudioDiagActivity::class.java))
        }, R.drawable.ic_mic, UiKit.PRIMARY))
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
        val swWake = MaterialSwitch(this).apply { isChecked = prefs.wakeEnabled }
        swWake.setOnCheckedChangeListener { _, b ->
            if (!b) { prefs.wakeEnabled = false; WakeWordService.stop(ctx); wstatus.text = "خاموش"; return@setOnCheckedChangeListener }
            prefs.wakePhrase = phrase.text.toString()
            if (!Perms.mic(ctx)) { ActivityCompat.requestPermissions(this, Perms.runtime, 4); swWake.isChecked = false; return@setOnCheckedChangeListener }
            enableWake(dlBar, wstatus) { ok -> if (!ok) swWake.isChecked = false }
        }
        wk.addView(UiKit.settingRow(this, "گوش دادن به کلمه‌ی بیدارباش", "آفلاین، بدون آیکون روی صفحه", swWake))
        val swOff = MaterialSwitch(this).apply { isChecked = prefs.wakeScreenOff; setOnCheckedChangeListener { _, b -> prefs.wakeScreenOff = b } }
        wk.addView(UiKit.divider(this))
        wk.addView(UiKit.settingRow(this, "وقتی صفحه خاموش است هم گوش بده", "مصرف باتری بیشتر", swOff))
        wk.addView(UiKit.divider(this))
        wk.addView(UiKit.text(this, "صدای بیدار شدن", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val sndRow = UiKit.row(this)
        val sndViews = mutableListOf<Pair<String, TextView>>()
        fun paintSnd() = sndViews.forEach { (k, v) ->
            val sel = k == prefs.wakeSound
            v.background = if (sel) UiKit.gradient(ctx, 12, UiKit.PRIMARY2, UiKit.PRIMARY, "#C49D38") else UiKit.rounded(UiKit.SURFACE2, 12, ctx, UiKit.STROKE)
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
        val swVib = MaterialSwitch(this).apply { isChecked = prefs.wakeVibrate; setOnCheckedChangeListener { _, b -> prefs.wakeVibrate = b } }
        wk.addView(UiKit.settingRow(this, "لرزش کوتاه موقع بیدار شدن", null, swVib))
        // ۲.۲۶ (#9): صدای امضای ولورا در پایان کار
        val swDone = MaterialSwitch(this).apply { isChecked = prefs.taskDoneSound; setOnCheckedChangeListener { _, b -> prefs.taskDoneSound = b; if (b) Sounds.done(ctx) } }
        wk.addView(UiKit.settingRow(this, "صدای امضا در پایان کار", "نت کوتاه ولورا وقتی کاری انجام شد", swDone))
        wk.addView(phrase)
        wk.addView(UiKit.secondaryButton(this, "ذخیره‌ی کلمه") {
            prefs.wakePhrase = phrase.text.toString()
            if (prefs.wakeEnabled) enableWake(dlBar, wstatus) {} else wstatus.text = "ذخیره شد"
        })
        wk.addView(UiKit.text(this, "حساسیت", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
        wk.addView(SeekBar(this).apply {
            max = 100; progress = prefs.wakeSensitivity
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { prefs.wakeSensitivity = p }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        wk.addView(UiKit.text(this, "بیشتر = حدس‌های بیشتری از تشخیص آفلاین بررسی می‌شود؛ تطبیق خودِ کلمه همیشه دقیق است.", 12f, UiKit.MUTED))
        val swVerify = MaterialSwitch(this).apply { isChecked = prefs.wakeVerify; setOnCheckedChangeListener { _, b -> prefs.wakeVerify = b } }
        wk.addView(UiKit.divider(this))
        wk.addView(UiKit.settingRow(this, "تأیید دوم کلمه (آنلاین)", "اگر در متن دقیقِ صدا خودِ کلمه نبود، بی‌صدا بسته می‌شود؛ جلوی بیدار شدن بی‌جا را می‌گیرد", swVerify))
        wk.addView(dlBar); wk.addView(wstatus)
        wstatus.text = if (prefs.wakeEnabled) (if (WakeWordService.isRunning) "✓ در حال گوش دادن" else "روشن") else "خاموش"
        root.addView(wk)

        // ───── ۲.۲۷: امنیت و تشخیص صدا (#10 #11 #12)
        root.addView(UiKit.section(this, "امنیت و تشخیص صدا"))
        val sec = UiKit.card(this)
        swSpeaker = MaterialSwitch(this).apply {
            isChecked = prefs.speakerVerify && !SpeakerVerify.decode(prefs.voiceprint).isEmpty
            setOnCheckedChangeListener { _, b ->
                if (b && SpeakerVerify.decode(prefs.voiceprint).isEmpty) { isChecked = false; startActivity(Intent(ctx, VoiceEnrollActivity::class.java)); return@setOnCheckedChangeListener }
                prefs.speakerVerify = b; AudioDiag.log("settings", "speakerVerify=$b")
            }
        }
        sec.addView(UiKit.settingRow(this, "فقط به صدای من جواب بده", "صدای شما یک بار ثبت می‌شود و ولورا به صدای دیگران جواب نمی‌دهد؛ آفلاین، روی همین گوشی", swSpeaker))
        sec.addView(UiKit.settingRow(this, "ثبت یا آزمایش صدای من", "چهار جمله‌ی کوتاه", null) { startActivity(Intent(ctx, VoiceEnrollActivity::class.java)) })
        sec.addView(UiKit.divider(this))
        val swReplay = MaterialSwitch(this).apply { isChecked = prefs.antiReplay; setOnCheckedChangeListener { _, b -> prefs.antiReplay = b; if (!b) ReplayStore.clear(ctx); AudioDiag.log("settings", "antiReplay=$b") } }
        sec.addView(UiKit.settingRow(this, "ضد پخش صدای ضبط‌شده", "پخش دوباره‌ی ضبطِ یک دستور قبلی شما اجرا نمی‌شود؛ وقتی خود گوشی گفتار پخش می‌کند فقط کارهای ساده انجام می‌شود", swReplay))
        sec.addView(UiKit.divider(this))
        val swLock = MaterialSwitch(this).apply { isChecked = prefs.lockStrict; setOnCheckedChangeListener { _, b -> prefs.lockStrict = b; AudioDiag.log("settings", "lockStrict=$b") } }
        sec.addView(UiKit.settingRow(this, "روی صفحه‌ی قفل هیچ کاری بی باز کردن قفل", "خاموش (پیش‌فرض): ساعت، تایمر، آلارم، آهنگ و تماس با مخاطب بدون باز کردن قفل؛ پیام، تماس با شماره‌ی ناشناس، پرداخت و هر کار روی صفحه فقط بعد از باز کردن قفل", swLock))
        root.addView(sec)

        // ───── تماس و گفت‌وگو
        root.addView(UiKit.section(this, "تماس و گفت‌وگو"))
        val cl = UiKit.card(this)
        val swCall = MaterialSwitch(this).apply { isChecked = prefs.callAwareMic; setOnCheckedChangeListener { _, b -> prefs.callAwareMic = b } }
        cl.addView(UiKit.settingRow(this, "میکروفون وسط تماس خاموش", "در تماس تلفنی یا اینترنتی، بیدارباش و گفت‌وگو میکروفون را رها می‌کنند و بعد از تماس برمی‌گردند", swCall))
        cl.addView(UiKit.divider(this))
        val swDuplex = MaterialSwitch(this).apply { isChecked = prefs.fullDuplex; setOnCheckedChangeListener { _, b -> prefs.fullDuplex = b; AudioDiag.log("settings", "fullDuplex=$b") } }
        cl.addView(UiKit.settingRow(this, "گفت‌وگوی هم‌زمان", "میکروفون وقتی ولورا حرف می‌زند یا کار می‌کند هم باز است؛ هر وقت حرف بزنید صدایش فوراً قطع می‌شود و گوش می‌دهد؛ وسط کار، اصلاح («نه، اون یکی») همان کار را درست می‌کند، «ولش کن» لغو می‌کند و درخواست تازه بعد از کار جاری انجام می‌شود", swDuplex))
        cl.addView(UiKit.divider(this))
        cl.addView(UiKit.text(this, "قطع حرف ولورا با صحبت شما", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        val biRow = UiKit.row(this)
        val biViews = mutableListOf<Pair<String, TextView>>()
        fun paintBi() = biViews.forEach { (k, v) ->
            val sel = k == prefs.bargeIn
            v.background = if (sel) UiKit.gradient(ctx, 12, UiKit.PRIMARY2, UiKit.PRIMARY, "#C49D38") else UiKit.rounded(UiKit.SURFACE2, 12, ctx, UiKit.STROKE)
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
        cl.addView(UiKit.settingRow(this, "تماس هوشمند (ولورا با مخاطب حرف می‌زند)", "جفت کردن یک‌باره با اشکال‌زدایی بی‌سیم و «روشن کردن» بعد از هر ری‌استارت", null) {
            startActivity(Intent(this, ir.dastyar.agent.calls.CallSetupActivity::class.java))
        })
        root.addView(cl)

        // ───── ایجنت
        root.addView(UiKit.section(this, "دستیار"))
        val ag = UiKit.card(this)
        val swBg = MaterialSwitch(this).apply { isChecked = prefs.backgroundTasks; setOnCheckedChangeListener { _, b -> prefs.backgroundTasks = b } }
        ag.addView(UiKit.settingRow(this, "اجرای کارها در پس‌زمینه", "آهنگ و زنگ بدون بیرون بردنت از برنامه‌ای که توشی؛ بعد از کار روی برنامه‌ی دیگر، برمی‌گردی همون‌جا", swBg))
        ag.addView(UiKit.divider(this))
        val swShot = MaterialSwitch(this).apply { isChecked = prefs.sendScreenshot; setOnCheckedChangeListener { _, b -> prefs.sendScreenshot = b } }
        ag.addView(UiKit.settingRow(this, "اسکرین‌شات هوشمند", "وقتی صفحه عوض شد فرستاده می‌شود (فیلد رمز هرگز)", swShot))
        ag.addView(UiKit.divider(this))
        // به‌جای «گفتن هر اقدام»: گزارش کوتاه و طبیعی با صدا (یه لحظه…، دارم واتساپ رو باز می‌کنم…) با فاصله و بی‌تکرار (WorkNarrator)
        val swSteps = MaterialSwitch(this).apply { isChecked = prefs.narrateWork; setOnCheckedChangeListener { _, b -> prefs.narrateWork = b } }
        ag.addView(UiKit.settingRow(this, "گزارش صوتی کارها", "وسط کار با صدا می‌گوید دارد چه می‌کند", swSteps))
        ag.addView(UiKit.divider(this))
        val stepsLabel = UiKit.text(this, "حداکثر اقدام برای هر کار: ${prefs.maxSteps}", 14f)
        ag.addView(stepsLabel.apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) })
        ag.addView(SeekBar(this).apply {
            max = 24; progress = prefs.maxSteps - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { prefs.maxSteps = p + 1; stepsLabel.text = "حداکثر اقدام برای هر کار: ${p + 1}" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        ag.addView(UiKit.divider(this))
        // گزارش اقدام‌ها: فقط زمان، ابزار، اپ، دسته‌ی ریسک و نتیجه؛ بدون هیچ متن تایپ‌شده یا متن صفحه
        ag.addView(UiKit.settingRow(this, "گزارش اقدام‌ها", "رمزگذاری‌شده و بدون محتوا (فقط نوع اقدام، اپ و نتیجه)", null) { showActionLog() })
        // ۲.۲۸: کارهای زمان‌بندی‌شده (تماس سر وقت)
        ag.addView(UiKit.settingRow(this, "کارهای زمان‌بندی‌شده", "تماس‌های زمان‌بندی‌شده، سابقه‌ی اجرا، لغو؛ و اجازه‌ی آلارم دقیق", null) {
            startActivity(android.content.Intent(this, ir.dastyar.agent.schedule.ui.ScheduledTasksActivity::class.java))
        })
        // ۲.۲۸.۱: اسم‌های یادگرفته‌ی مخاطب («مامانم» ⇒ مخاطب) و سیم‌کارت تماس ولورا
        ag.addView(UiKit.settingRow(this, "اسم‌های یادگرفته‌ی مخاطب", "مثلاً «مامانم» ⇒ مخاطبی که یک بار انتخاب کردی؛ ویرایش یا حذف", null) { showAliases() })
        ag.addView(UiKit.settingRow(this, "سیم‌کارت تماس ولورا", "وقتی گوشی «هر بار بپرس» است؛ لمس = برگشت به پیش‌فرض گوشی", null) {
            val cur = SimChoice.decode(prefs.callSim)
            android.app.AlertDialog.Builder(this).setTitle("سیم‌کارت تماس ولورا")
                .setMessage(if (cur == null) "تنظیم نشده (هر بار پرسیده می‌شود)." else "سیم ${FaDigits.toFa(cur.third)}. پاک شود؟")
                .setPositiveButton(if (cur == null) "باشه" else "پاک کن") { _, _ -> if (cur != null) prefs.callSim = "" }
                .setNegativeButton("بستن", null).show()
        })
        root.addView(ag)

        // ───── حافظه ولورا
        root.addView(UiKit.section(this, "حافظه ولورا"))
        val mm = UiKit.card(this)
        val swMem = MaterialSwitch(this).apply { isChecked = prefs.memoryEnabled; setOnCheckedChangeListener { _, b -> prefs.memoryEnabled = b } }
        mm.addView(UiKit.settingRow(this, "به خاطر سپردن گفت‌وگوها", "فقط متن، رمزگذاری‌شده روی همین گوشی؛ هیچ صدایی ذخیره نمی‌شود", swMem))
        mm.addView(UiKit.divider(this))
        memSummary = UiKit.text(this, "", 13f, UiKit.MUTED)
        mm.addView(UiKit.settingRow(this, "دیدن و ویرایش حافظه", null, null) { showMemory() })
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

        // ───── درباره‌ی ولورا
        root.addView(UiKit.section(this, "درباره‌ی ولورا"))
        val about = UiKit.card(this)
        // ۲.۲۶ (#6): سربرگ «درباره» با نشان تأییدشده و نوشته‌ی VELORA
        about.addView(android.widget.ImageView(this).apply {
            setImageResource(R.drawable.velora_logo)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            contentDescription = "نشان ولورا"
        }, LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 190)).apply { bottomMargin = UiKit.dp(ctx, 10) })
        about.addView(UiKit.text(ctx, "ولورا", 18f, UiKit.PRIMARY2, true).apply { gravity = Gravity.CENTER })
        about.addView(UiKit.text(ctx, "نسخه‌ی " + FaDigits.toFa(BuildConfig.VERSION_NAME) + " · ساخته‌ی تیم ولورا", 13f, UiKit.MUTED).apply { gravity = Gravity.CENTER })
        root.addView(about)

        // ───── عیب‌یابی
        DastyarApp.app.lastCrash()?.let { crash ->
            root.addView(UiKit.section(this, "عیب‌یابی"))
            val dbg = UiKit.card(this)
            dbg.addView(UiKit.text(this, "آخرین خطای برنامه ثبت شده. اگر مشکلی بود، کپی کنید و بفرستید.", 13f, UiKit.MUTED))
            dbg.addView(UiKit.secondaryButton(this, "کپی گزارش خطا") {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("crash", crash))
                Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
            })
            dbg.addView(UiKit.secondaryButton(this, "پاک کردن") { DastyarApp.app.clearCrash(); dbg.visibility = View.GONE })
            root.addView(dbg)
        }

        root.addView(UiKit.primaryButton(this, "ذخیره") {
            saveAi(key.text.toString(), model.text.toString(), base.text.toString(), quickModel.text.toString())
            Toast.makeText(ctx, "ذخیره شد", Toast.LENGTH_SHORT).show(); finish()
        })
        root.addView(UiKit.text(this, "ولورا ${BuildConfig.VERSION_NAME}", 12f, UiKit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, UiKit.dp(ctx, 16), 0, UiKit.dp(ctx, 24)) })

        val content = ScrollView(this).apply { addView(root) }
        val shell = UiKit.column(ctx)
        shell.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(shell)
        // کارت‌ها پشت سر هم نرم وارد می‌شوند
        for (i in 0 until root.childCount) UiKit.fadeInUp(root.getChildAt(i), minOf(i, 12) * 22L)
    }

    override fun onResume() {
        super.onResume(); renderPerms()
        // ۲.۲۷: بعد از برگشت از «ثبت صدای من»
        swSpeaker?.let { sw -> val on = prefs.speakerVerify && !SpeakerVerify.decode(prefs.voiceprint).isEmpty; if (sw.isChecked != on) sw.isChecked = on }
    }

    // ───── انتخاب گوی (#3)
    private lateinit var orbPreview: VeloraOrb
    private lateinit var orbName: TextView
    private val orbTiles = mutableListOf<Pair<String, View>>()

    private fun buildOrbPicker(): LinearLayout {
        val ctx = this
        val card = UiKit.card(this)
        val sel = prefs.orbStyle
        // پیش‌نمایش زنده: همان گوی، همان حرکت خانه
        orbPreview = VeloraOrb(this).apply {
            orbId = sel; bars = false; mode = OrbView.Mode.IDLE
            contentDescription = "پیش‌نمایش گوی"
        }
        card.addView(FrameLayout(this).apply {
            addView(orbPreview, FrameLayout.LayoutParams(UiKit.dp(ctx, 168), UiKit.dp(ctx, 168), Gravity.CENTER))
        }, LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 180)))
        orbName = UiKit.text(this, OrbCatalog.byId(sel).fa, 15f, UiKit.PRIMARY2, true).apply { gravity = Gravity.CENTER }
        card.addView(orbName, LinearLayout.LayoutParams(-1, -2))
        for (g in OrbCatalog.Group.values()) {
            card.addView(UiKit.text(this, g.fa, 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
            OrbCatalog.inGroup(g).forEach { o ->
                val tile = UiKit.column(this).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4))
                    isClickable = true; isFocusable = true
                    contentDescription = "گوی " + o.fa
                    val thumb = VeloraOrb(ctx).apply { orbId = o.id; bars = false; animate = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                    addView(FrameLayout(ctx).apply {
                        tag = "ring"
                        setPadding(UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3))
                        addView(thumb, FrameLayout.LayoutParams(UiKit.dp(ctx, 58), UiKit.dp(ctx, 58)))
                    })
                    addView(UiKit.text(ctx, o.fa, 11f, UiKit.MUTED).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, UiKit.dp(ctx, 4), 0, 0) },
                        LinearLayout.LayoutParams(UiKit.dp(ctx, 76), -2))
                    setOnClickListener { pickOrb(o.id) }
                }
                orbTiles.add(o.id to tile)
                row.addView(tile)
            }
            card.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }
        // ───── ردیف رنگ (#4): رنگ همین گوی، همان لحظه
        tintTitle = UiKit.text(this, "رنگ گوی", 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
        card.addView(tintTitle)
        // ۲.۲۹.۳: نشان ولورا رنگ خودش را از «رنگ اصلی» شخصی‌سازی می‌گیرد
        tintNote = UiKit.text(this, "رنگ نشان ولورا همان «رنگ اصلی» در شخصی‌سازی است.", 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 14), 0, 0) }
        card.addView(tintNote)
        val tints = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_RTL }
        OrbTint.ALL.forEach { t ->
            val sw = UiKit.column(this).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 6), UiKit.dp(ctx, 4), UiKit.dp(ctx, 2))
                isClickable = true; isFocusable = true
                contentDescription = "رنگ " + t.fa
                addView(FrameLayout(ctx).apply {
                    tag = "ring"
                    setPadding(UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3))
                    addView(View(ctx).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            shape = android.graphics.drawable.GradientDrawable.OVAL
                            if (t.rgb == null) { colors = intArrayOf(UiKit.c("#F5D27A"), UiKit.c("#A78BFA"), UiKit.c("#3FD8C8")); gradientType = android.graphics.drawable.GradientDrawable.SWEEP_GRADIENT }
                            else setColor(0xFF000000.toInt() or t.rgb)
                            setStroke(UiKit.dp(ctx, 1), UiKit.c("#33FFFFFF"))
                        }
                    }, FrameLayout.LayoutParams(UiKit.dp(ctx, 30), UiKit.dp(ctx, 30)))
                })
                addView(UiKit.text(ctx, t.fa, 10f, UiKit.MUTED).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, UiKit.dp(ctx, 3), 0, 0) },
                    LinearLayout.LayoutParams(UiKit.dp(ctx, 64), -2))
                setOnClickListener { OrbArt.setTint(prefs.orbStyle, t.id); paintTints() }
            }
            tintViews.add(t.id to sw)
            tints.addView(sw)
        }
        tintScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tints) }
        card.addView(tintScroll)
        paintOrbTiles()
        paintTints()
        return card
    }

    private val tintViews = mutableListOf<Pair<String, View>>()
    private var tintTitle: View? = null
    private var tintNote: View? = null
    private var tintScroll: View? = null

    private fun paintTints() {
        val emblem = OrbCatalog.byId(prefs.orbStyle).followsAccent
        tintTitle?.visibility = if (emblem) View.GONE else View.VISIBLE
        tintScroll?.visibility = if (emblem) View.GONE else View.VISIBLE
        tintNote?.visibility = if (emblem) View.VISIBLE else View.GONE
        val cur = prefs.orbTint(prefs.orbStyle)
        tintViews.forEach { (id, v) ->
            v.findViewWithTag<View>("ring").background = if (id == cur) android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(UiKit.dp(this@SettingsActivity, 2), UiKit.c(UiKit.PRIMARY2))
            } else null
            v.isSelected = id == cur
        }
    }

    private fun pickOrb(id: String) {
        OrbArt.select(id)
        orbPreview.orbId = id
        orbName.text = OrbCatalog.byId(id).fa
        // لحظه‌ای «گوش دادن» تا حرکت و نور گوی تازه دیده شود
        orbPreview.mode = OrbView.Mode.LISTENING
        orbPreview.removeCallbacks(previewIdle); orbPreview.postDelayed(previewIdle, 1400)
        paintOrbTiles()
        paintTints()
    }

    private val previewIdle = Runnable { if (::orbPreview.isInitialized) orbPreview.mode = OrbView.Mode.IDLE }

    private fun paintOrbTiles() {
        val sel = prefs.orbStyle
        orbTiles.forEach { (id, tile) ->
            val ring = tile.findViewWithTag<View>("ring")
            ring.background = if (id == sel) android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setStroke(UiKit.dp(this@SettingsActivity, 2), UiKit.c(UiKit.PRIMARY2))
            } else null
            tile.isSelected = id == sel
        }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(if (UiKit.reducedMotion(this)) 0 else R.anim.screen_hold, if (UiKit.reducedMotion(this)) 0 else R.anim.screen_exit)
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
        val overlay = android.provider.Settings.canDrawOverlays(this)
        val hasKey = prefs.apiKey.isNotBlank()
        val ready = listOf(Perms.a11y(this), overlay, Perms.mic(this) && Perms.notif(this), hasKey).count { it }
        permsBox.addView(UiKit.text(ctx, "${"۰۱۲۳۴"[ready]} از ۴ گام کامل شده", 15f, UiKit.PRIMARY2, true))
        permsBox.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 4; progress = ready
            progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY))
        })
        fun item(title: String, ok: Boolean, action: () -> Unit) {
            permsBox.addView(UiKit.settingRow(this, title, null, UiKit.pill(ctx, if (ok) "✓ فعال" else "فعال‌سازی", ok)) { if (!ok) action() })
        }
        item("کنترل صفحه (دسترس‌پذیری)", Perms.a11y(this)) { Perms.openA11y(this) }
        permsBox.addView(UiKit.divider(this))
        item("نمایش روی برنامه‌ها (اختیاری)", overlay) { UiKit.overlaySettings(ctx) }
        permsBox.addView(UiKit.divider(this))
        item("میکروفون و اعلان", Perms.mic(this) && Perms.notif(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 4) }
        permsBox.addView(UiKit.divider(this))
        permsBox.addView(UiKit.settingRow(ctx, "کلید Gemini", "در بخش هوش مصنوعی", UiKit.pill(ctx, if (hasKey) "✓ ذخیره شده" else "وارد نشده", hasKey)))
        permsBox.addView(UiKit.section(ctx, "سایر دسترسی‌ها"))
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
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); renderPerms()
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
        sp.preview(s) {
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

    /** ۲.۲۸.۱: فهرست اسم‌های یادگرفته؛ لمس = تغییر اسم یا حذف */
    private fun showAliases() {
        val list = ContactAliases.decode(prefs.contactAliases)
        if (list.isEmpty()) {
            android.app.AlertDialog.Builder(this).setTitle("اسم‌های یادگرفته").setMessage("هنوز چیزی یاد نگرفتم. وقتی بگی «به مامانم زنگ بزن» و از بین مخاطب‌ها یکی رو انتخاب کنی، این‌جا می‌آید.")
                .setPositiveButton("باشه", null).show(); return
        }
        val items = list.map { "«${it.key}» ⇒ ${it.label}" }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("اسم‌های یادگرفته").setItems(items) { _, i ->
            val a = list[i]
            val input = android.widget.EditText(this).apply { setText(a.key) }
            android.app.AlertDialog.Builder(this).setTitle("«${a.key}» ⇒ ${a.label}").setView(input)
                .setPositiveButton("ذخیره‌ی اسم") { _, _ -> val t = input.text.toString().trim(); if (t.isNotBlank()) prefs.contactAliases = ContactAliases.rename(prefs.contactAliases, a.key, t) }
                .setNeutralButton("حذف") { _, _ -> prefs.contactAliases = ContactAliases.remove(prefs.contactAliases, a.key) }
                .setNegativeButton("بستن", null).show()
        }.setNegativeButton("بستن", null).show()
    }
}
