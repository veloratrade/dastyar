package ir.dastyar.agent

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * «عیب‌یابی صدا»: سطح زنده‌ی میکروفون، منبع ضبط، حذف پژواک (روشن/خاموش، تأخیر، میزان کاهش)، وضعیت تشخیص صحبت،
 * آخرین امتیاز بیدارباش و نتیجه‌ی آخرین رونویسی؛ و «ذخیره گزارش» (Downloads/Velora-log.txt + اشتراک).
 */
class AudioDiagActivity : AppCompatActivity() {
    private val h = Handler(Looper.getMainLooper())
    private val rows = LinkedHashMap<String, TextView>()
    private lateinit var meter: View
    private lateinit var meterBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        val prefs = DastyarApp.app.prefs
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }
        val top = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6)) }
        top.addView(UiKit.iconButton(this, R.drawable.ic_back, "بازگشت") { finish() })
        top.addView(UiKit.text(this, "عیب‌یابی صدا", 22f, isBold = true).apply {
            setPadding(UiKit.dp(ctx, 10), 0, 0, 0); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        root.addView(top)
        root.addView(UiKit.text(this, "وقتی ولورا گوش می‌دهد (بیدارباش یا گفت‌وگو)، این‌جا زنده نشان داده می‌شود. اگر ولورا وسط آهنگ صدایت را نشنید، " +
            "همان لحظه امتحان کن و بعد «ذخیره گزارش» را بزن و فایل را بفرست. صدایی ذخیره نمی‌شود.", 13f, UiKit.MUTED))

        val live = UiKit.card(this)
        live.addView(UiKit.text(this, "سطح میکروفون", 13f, UiKit.MUTED))
        meterBox = LinearLayout(this).apply {
            background = UiKit.rounded(UiKit.SURFACE2, 8, ctx, UiKit.STROKE)
            layoutParams = LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 14)).apply { topMargin = UiKit.dp(ctx, 6) }
        }
        meter = View(this).apply { background = UiKit.rounded(UiKit.PRIMARY, 8, ctx); layoutParams = LinearLayout.LayoutParams(0, -1) }
        meterBox.addView(meter)
        live.addView(meterBox)
        for ((k, label) in listOf(
            "rms" to "RMS میکروفون", "owner" to "چه کسی گوش می‌دهد", "src" to "منبع ضبط", "aec" to "حذف پژواک ولورا",
            "delay" to "تأخیر پژواک (بعد از هم‌ترازی)", "erle" to "کاهش پژواک", "vad" to "تشخیص صحبت", "wake" to "آخرین بیدارباش",
            "stt" to "آخرین رونویسی", "player" to "پخش‌کننده‌ی ولورا"
        )) {
            val r = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 8), 0, 0) }
            r.addView(UiKit.text(this, label, 13f, UiKit.MUTED).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
            val v = UiKit.text(this, "—", 13f).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1.4f) }
            r.addView(v); rows[k] = v
            live.addView(r)
        }
        root.addView(live)

        val set = UiKit.card(this)
        val sw = MaterialSwitch(this).apply { isChecked = prefs.ownAec; setOnCheckedChangeListener { _, b -> prefs.ownAec = b; AudioDiag.log("settings", "ownAec=$b") } }
        set.addView(UiKit.settingRow(this, "حذف پژواک آهنگ‌های ولورا", "بیدارباش وسط آهنگی که خود ولورا از بلندگو پخش می‌کند", sw))
        set.addView(UiKit.divider(this))
        val swP = MaterialSwitch(this).apply { isChecked = prefs.platformAecBarge; setOnCheckedChangeListener { _, b -> prefs.platformAecBarge = b; AudioDiag.log("settings", "platformAecBarge=$b") } }
        set.addView(UiKit.settingRow(this, "حذف پژواک گوشی هنگام قطع حرف", "خودکار: هر کدام (حذف پژواک گوشی یا ولورا) که پژواک را بیشتر کم کند", swP))
        set.addView(UiKit.divider(this))
        val volLabel = UiKit.text(this, "", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 10), 0, 0) }
        fun paintVol() { volLabel.text = "بلندی آهنگ‌های ولورا وقتی بیدارباش روشن است: ${prefs.playerListenVolume}٪" + if (prefs.playerListenVolume == 100) " (بدون تغییر)" else "" }
        paintVol()
        set.addView(volLabel)
        set.addView(SeekBar(this).apply {
            max = 50; progress = prefs.playerListenVolume - 50
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) { prefs.playerListenVolume = 50 + p; paintVol() } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { AudioDiag.log("settings", "playerListenVolume=${prefs.playerListenVolume}"); LocalPlayer.refreshVolume() }
            })
        })
        root.addView(set)

        // ۲.۳۰.۲: خطاهای ثبت‌شده (کرش یا خطای گرفته‌شده) با stack trace کامل؛ همان الگوی متن/دکمه‌های همین صفحه
        val crashes = CrashLog.list(filesDir)
        if (crashes.isNotEmpty()) {
            val fatal = crashes.count { it.fatal }
            root.addView(UiKit.text(ctx, "خطاهای ثبت‌شده: ${FaDigits.toFa(crashes.size)} (${FaDigits.toFa(fatal)} بسته شدن برنامه)\nآخرین: " +
                CrashLog.summary(crashes.first()), 12f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 12), 0, 0); textDirection = android.view.View.TEXT_DIRECTION_LTR })
            root.addView(UiKit.secondaryButton(this, "کپی گزارش خطا") {
                getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("velora-crash", CrashLog.report(CrashLog.list(filesDir))))
                Toast.makeText(ctx, "گزارش خطا کپی شد", Toast.LENGTH_SHORT).show()
            })
            root.addView(UiKit.secondaryButton(this, "ارسال گزارش خطا") {
                try {
                    startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_SUBJECT, "Velora crash report").putExtra(android.content.Intent.EXTRA_TEXT, CrashLog.report(CrashLog.list(filesDir)).take(90_000)), "ارسال گزارش خطا"))
                } catch (_: Exception) { Toast.makeText(ctx, "اپی برای ارسال پیدا نشد", Toast.LENGTH_SHORT).show() }
            })
        }

        root.addView(UiKit.primaryButton(this, "ذخیره گزارش") {
            val uri = AudioDiag.save(ctx)
            if (uri == null) { Toast.makeText(ctx, "ذخیره نشد", Toast.LENGTH_SHORT).show(); return@primaryButton }
            Toast.makeText(ctx, "در Downloads/${AudioDiag.FILE} ذخیره شد", Toast.LENGTH_SHORT).show()
            try { startActivity(AudioDiag.shareIntent(uri)) } catch (_: Exception) {}
        })
        root.addView(UiKit.secondaryButton(this, "کپی گزارش") {
            getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("velora", AudioDiag.report(ctx)))
            Toast.makeText(ctx, "کپی شد", Toast.LENGTH_SHORT).show()
        })

        val content = ScrollView(this).apply { addView(root) }
        setContentView(content)
    }

    private val tick = object : Runnable {
        override fun run() { paint(); h.postDelayed(this, 200) }
    }

    override fun onResume() { super.onResume(); h.post(tick) }
    override fun onPause() { h.removeCallbacks(tick); super.onPause() }

    private fun paint() {
        val fresh = System.currentTimeMillis() - AudioDiag.micAt < 1000
        val rms = if (fresh) AudioDiag.micRms else 0.0
        // نوار لگاریتمی: ۱۰ تا ۱۰۰۰۰
        val frac = if (rms <= 10) 0f else (kotlin.math.log10(rms) - 1).toFloat().div(3f).coerceIn(0f, 1f)
        meter.layoutParams = (meter.layoutParams as LinearLayout.LayoutParams).apply { width = (meterBox.width * frac).toInt() }
        meter.requestLayout()
        rows["rms"]?.text = if (fresh) "%.0f".format(rms) else "میکروفون باز نیست"
        rows["owner"]?.text = if (fresh) when (AudioDiag.micOwner) { "wake" -> "بیدارباش"; "turn" -> "گفت‌وگو"; else -> AudioDiag.micOwner } else "—"
        rows["src"]?.text = AudioDiag.micSource
        rows["aec"]?.text = if (AudioDiag.aecOn) "روشن" else if (EchoReference.live()) "آماده" else "خاموش (پخش داخلی نیست)"
        rows["delay"]?.text = if (AudioDiag.aecOn) "%.1f ms".format(AudioDiag.aecDelayMs) else "—"
        rows["erle"]?.text = if (AudioDiag.aecOn) "%.1f dB".format(AudioDiag.erleDb) else "—"
        rows["vad"]?.text = when (AudioDiag.vad) { "waiting" -> "منتظر صحبت"; "speech" -> "در حال صحبت"; else -> "—" }
        rows["wake"]?.text = AudioDiag.lastWake
        rows["stt"]?.text = AudioDiag.lastSttInfo + if (AudioDiag.lastSttText.isNotBlank()) "\n«${AudioDiag.lastSttText.take(80)}»" else ""
        rows["player"]?.text = if (!LocalPlayer.active) "خاموش" else (if (LocalPlayer.isPlaying()) "در حال پخش" else if (LocalPlayer.heldForListening) "مکث برای گوش دادن" else "مکث") + " · " + LocalPlayer.engineName()
    }
}
