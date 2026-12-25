package ir.dastyar.agent

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ۲.۳۰: تنظیمات طبق پیش‌نمایش تأییدشده‌ی v2 — صفحه‌ی اصلی (کارت وضعیت، جستجو، ۸ بخش) و یک صفحه برای هر بخش.
 * همه‌ی وضعیت‌ها واقعی‌اند (Prefs، مجوزها، دسترس‌پذیری، جفت‌سازی تماس هوشمند، کارهای فعال). ویرایش مقدارها با گفت‌وگوهای
 * کوتاه اندروید (همان منطق ۲.۲۹.۳). Intent extra "section" (مثلاً "info") مستقیم همان بخش را باز می‌کند.
 */
class SettingsActivity : AppCompatActivity(), SettingsActions {
    private val prefs get() = DastyarApp.app.prefs
    private lateinit var frame: FrameLayout
    private lateinit var home: SettingsHomeView
    private lateinit var search: EditText
    private var page: SettingsSectionView? = null
    private var insetTop = 0; private var insetBottom = 0
    private var activeTasks = 0
    private var look = VeloraLook.Look()

    companion object { const val EXTRA_SECTION = "section" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        look = VeloraLook.load(this)
        frame = FrameLayout(this).apply { setBackgroundColor(SettingsInk.BG) }
        home = SettingsHomeView(this, env(), this, footerText = "ولورا ${FaDigits.toFa(BuildConfig.VERSION_NAME)}، نسخه‌ی شخصی").apply { accent = look.accent }
        frame.addView(home, FrameLayout.LayoutParams(-1, -1))
        // کادر جستجوی واقعی روی همان جای کشیده‌شده؛ متن راهنما را خود صفحه می‌کشد (مثل InkText)
        search = EditText(this).apply {
            background = null; setPadding(0, 0, 0, 0); textSize = 13f; typeface = VeloraType.medium(context)
            setTextColor(SettingsInk.CREAM); setHintTextColor(Color.TRANSPARENT); hint = "جستجو در تنظیمات"
            textDirection = View.TEXT_DIRECTION_RTL; gravity = Gravity.CENTER_VERTICAL or Gravity.END
            inputType = android.text.InputType.TYPE_CLASS_TEXT; setHorizontallyScrolling(false); maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { home.query = s?.toString().orEmpty() }
            })
        }
        frame.addView(search, FrameLayout.LayoutParams(1, 1))
        home.onSearchRect = { r -> search.post { search.layoutParams = FrameLayout.LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() } } }
        frame.setOnApplyWindowInsetsListener { _, ins ->
            val b = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(ins).getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            insetTop = b.top; insetBottom = b.bottom
            home.insetTop = b.top; home.insetBottom = b.bottom; home.invalidate()
            page?.let { it.insetTop = b.top; it.insetBottom = b.bottom; it.invalidate() }
            ins
        }
        setContentView(frame)
        intent.getStringExtra(EXTRA_SECTION)?.let { openSection(it) }
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) { override fun handleOnBackPressed() = back() })
    }

    override fun onResume() {
        super.onResume()
        look = VeloraLook.load(this)
        refresh()
        lifecycleScope.launch {
            activeTasks = try { withContext(Dispatchers.IO) { ir.dastyar.agent.schedule.run.Schedule.repo(this@SettingsActivity).active().size } } catch (_: Throwable) { 0 }
            refresh()
        }
    }

    // ───────── وضعیت واقعی
    private fun env(): SettingsEnv = SettingsEnvReader.read(this, look, activeTasks)

    private fun orbList(): List<Pair<String, android.graphics.Bitmap?>> {
        val sel = prefs.orbStyle
        val curated = listOf(OrbCatalog.EMBLEM, "crescent_glass", "smoke", "crystal", "cres_liquidgold", "silk_champagne", "nightsky")
        val ids = (listOf(sel) + curated + OrbCatalog.ALL.map { it.id }).distinct().take(8)
        val px = (48 * resources.displayMetrics.density).toInt()
        return ids.map { it to OrbArt.bitmap(this, it, px) }
    }

    private fun refresh() {
        val e = env()
        home.env = e; home.accent = look.accent; home.invalidate()
        page?.let { it.env = e; if (it.section.id == "voice") it.orbs = orbList(); it.accent = look.accent; it.invalidate() }
    }

    // ───────── ناوبری
    override fun openSection(id: String) {
        val sid = id.substringBefore('#'); val hl = id.substringAfter('#', "").ifEmpty { null }
        hideKeyboard()
        page?.let { frame.removeView(it) }
        val v = SettingsSectionView(this, SettingsCatalog.section(sid), env(), this).apply {
            accent = look.accent; insetTop = this@SettingsActivity.insetTop; insetBottom = this@SettingsActivity.insetBottom; highlight = hl
            if (sid == "voice") orbs = orbList()
        }
        page = v
        frame.addView(v, FrameLayout.LayoutParams(-1, -1))
        if (!UiKit.reducedMotion(this)) { v.alpha = 0f; v.translationX = -resources.displayMetrics.density * 24; v.animate().alpha(1f).translationX(0f).setDuration(220).start() }
        if (hl != null) v.postDelayed({ if (page === v) { v.highlight = null; v.invalidate() } }, 1600)
    }

    override fun back() {
        val p = page
        when {
            p != null -> { page = null; frame.removeView(p); refresh() }
            search.text.isNotEmpty() -> { search.setText(""); hideKeyboard() }
            else -> finish()
        }
    }

    override fun review() { SettingsState.firstNeed(env())?.let { openSection(it) } }

    private fun hideKeyboard() { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(search.windowToken, 0); search.clearFocus() }

    // ───────── کلیدها، لغزنده‌ها، انتخاب گوی و رنگ
    override fun set(id: String, value: Any) {
        val b = value as? Boolean ?: false
        when (id) {
            "ai.bg" -> prefs.backgroundTasks = b
            "ai.shot" -> prefs.sendScreenshot = b
            "ai.narrate" -> prefs.narrateWork = b
            "ai.natural" -> { prefs.naturalTalk = b; AudioDiag.log("settings", "naturalTalk=$b") }
            "info.turns" -> { prefs.logTurnText = b; AudioDiag.log("settings", "logTurnText=$b") }
            "voice.speak" -> prefs.speakReplies = b
            "voice.wake" -> toggleWake(b)
            "voice.off" -> prefs.wakeScreenOff = b
            "voice.mute" -> { MicMuteControl.set(this, b, "settings"); refresh() }
            "voice.mutekeep" -> { prefs.micMuteKeep = b; AudioDiag.log("settings", "micMuteKeep=$b") }
            "voice.verify" -> prefs.wakeVerify = b
            "voice.sound" -> { prefs.wakeVibrate = b; prefs.wakeSound = if (b) (if (prefs.wakeSound == "none") Earcon.SIGNATURE else prefs.wakeSound) else "none"; if (b) Sounds.wake(this, prefs.wakeSound) }
            "voice.duplex" -> { prefs.fullDuplex = b; AudioDiag.log("settings", "fullDuplex=$b") }
            "voice.sens" -> prefs.wakeSensitivity = (value as Int)
            "voice.orb" -> { OrbArt.select(value as String) }
            "look.bubble" -> saveLook(look.copy(bubblePct = (value as Int).coerceIn(40, 100)))
            "look.accent" -> { val a = VeloraLook.Accent.of(value as String); saveLook(look.copy(accent = a)); Thread { try { VeloraLook.warm(applicationContext, a) } catch (_: Throwable) {} }.start() }
            "call.mic" -> prefs.callAwareMic = b
            "bell.done" -> { prefs.taskDoneSound = b; if (b) Sounds.done(this) }
            "lock.speaker" -> {
                if (b && SpeakerVerify.decode(prefs.voiceprint).isEmpty) { startActivity(Intent(this, VoiceEnrollActivity::class.java)) }
                else { prefs.speakerVerify = b; AudioDiag.log("settings", "speakerVerify=$b") }
            }
            "lock.replay" -> { prefs.antiReplay = b; if (!b) ReplayStore.clear(this); AudioDiag.log("settings", "antiReplay=$b") }
            "lock.strict" -> { prefs.lockStrict = b; AudioDiag.log("settings", "lockStrict=$b") }
            "lock.mem" -> prefs.memoryEnabled = b
        }
        refresh()
    }

    private fun saveLook(l: VeloraLook.Look) { look = l; VeloraLook.save(this, l); VeloraLook.clearMemory() }

    // ───────── موارد با گفت‌وگو / صفحه‌ی دیگر
    override fun item(id: String) {
        val ctrl = SettingsState.ctrl(id, env())
        when (id) {
            "ai.key" -> editText("کلید Gemini", "کلید API (فقط روی همین گوشی، رمزگذاری‌شده)", "", ltr = true, password = true) { t -> if (t.isNotBlank()) prefs.apiKey = t.trim() }
            "ai.model" -> pickModel("مدل اصلی", Prefs.SUGGESTED_MODELS, prefs.model) { prefs.model = it }
            "ai.quick" -> pickModel("مدل پاسخ سریع", Prefs.SUGGESTED_QUICK_MODELS, prefs.quickModel) { prefs.quickModel = it }
            "ai.speed" -> choose("سرعت پاسخ", listOf("off", "low", "medium", "high"), prefs.thinking, SettingsState::speedLabel) { prefs.thinking = it }
            "ai.proxy" -> editText("پراکسی (Base URL)", "خالی = مستقیم", if (prefs.baseUrl == Prefs.DEFAULT_BASE_URL) "" else prefs.baseUrl, ltr = true) { prefs.baseUrl = it.trim() }
            "ai.test" -> testConnection()
            "ai.steps" -> slider("حداکثر اقدام برای هر کار", 1, 25, prefs.maxSteps) { prefs.maxSteps = it }
            "voice.orb" -> orbDialog()
            "voice.voice" -> pickVoice()
            "voice.wake" -> if (ctrl == Ctrl.Need) ActivityCompat.requestPermissions(this, Perms.runtime, 4) else toggleWake(!prefs.wakeEnabled)
            "voice.phrase" -> editText("کلمه‌ی بیدارباش", "مثلاً: ولورا", prefs.wakePhrase) { t -> prefs.wakePhrase = t.trim(); if (prefs.wakeEnabled) enableWake {} }
            "voice.sens" -> slider("حساسیت بیدارباش", 0, 100, prefs.wakeSensitivity) { prefs.wakeSensitivity = it }
            "voice.sound" -> choose("صدای بیدار شدن", Sounds.WAKE.map { it.first }, prefs.wakeSound, { k -> Sounds.WAKE.firstOrNull { it.first == k }?.second ?: k }) { prefs.wakeSound = it; Sounds.wake(this, it) }
            "voice.barge" -> choose("قطع حرف ولورا با صحبت شما", listOf("on", "auto", "off"), prefs.bargeIn, SettingsState::bargeLabel) { prefs.bargeIn = it }
            "look.bg", "look.photo" -> startActivity(Intent(this, PersonalizeActivity::class.java))
            "look.bubble" -> slider("شیشه‌ی حباب‌ها", 40, 100, look.bubblePct) { saveLook(look.copy(bubblePct = it)) }
            "look.accent" -> startActivity(Intent(this, PersonalizeActivity::class.java))
            "look.city" -> editText("شهر هوا", "مثلاً: شیراز", prefs.weatherCity) { prefs.weatherCity = it }
            "look.reset" -> { val old = look; saveLook(VeloraLook.Look())
                try { com.google.android.material.snackbar.Snackbar.make(frame, "ظاهر به پیش‌فرض برگشت", 5000).setAction("برگردان") { saveLook(old); refresh() }.show() } catch (_: Throwable) {} }
            // ۲.۳۰.۲: راهنمای درست (روشن ولی اجرا نمی‌شود / خاموش + تنظیمات محدودشده) به‌جای باز کردن بی‌توضیح
            "perm.a11y" -> if (ctrl is Ctrl.Ok) Perms.openA11y(this) else A11yCheck.guide(this)
            "perm.restricted" -> { if (ctrl !is Ctrl.Ok) Toast.makeText(this, "اطلاعات برنامه › ⋮ (بالا) › «اجازه دادن به تنظیمات محدودشده»؛ بعد دسترس‌پذیری › ولورا را روشن کنید.", Toast.LENGTH_LONG).show(); Perms.openAppInfo(this) }
            "perm.overlay" -> UiKit.overlaySettings(this)
            "perm.mic", "bell.notif" -> if (ctrl is Ctrl.Ok) Perms.openAppInfo(this) else ActivityCompat.requestPermissions(this, Perms.runtime, 4)
            "perm.files" -> if (android.os.Build.VERSION.SDK_INT >= 30) try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            else ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE), 5)
            "perm.comm" -> {
                val audioPerm = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
                if (ctrl is Ctrl.Ok) Perms.openAppInfo(this) else ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.CALL_PHONE, audioPerm), 6)
            }
            "perm.phone" -> if (ctrl is Ctrl.Ok) Perms.openAppInfo(this) else ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.READ_PHONE_STATE), 7)
            "call.smart" -> startActivity(Intent(this, ir.dastyar.agent.calls.CallSetupActivity::class.java))
            "call.alias" -> SettingsDialogs.aliases(this) { refresh() }
            "call.sim" -> { val cur = SimChoice.decode(prefs.callSim)
                AlertDialog.Builder(this).setTitle("سیم‌کارت تماس ولورا")
                    .setMessage(if (cur == null) "تنظیم نشده؛ وقتی گوشی «هر بار بپرس» است، ولورا اولین بار می‌پرسد." else "سیم ${FaDigits.toFa(cur.third)}. پاک شود تا دوباره بپرسد؟")
                    .setPositiveButton(if (cur == null) "باشه" else "پاک کن") { _, _ -> if (cur != null) { prefs.callSim = ""; refresh() } }
                    .setNegativeButton("بستن", null).show() }
            "bell.tasks" -> startActivity(Intent(this, ir.dastyar.agent.schedule.ui.ScheduledTasksActivity::class.java))
            "bell.exact" -> if (android.os.Build.VERSION.SDK_INT >= 31) try {
                startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            } catch (_: Exception) { Perms.openAppInfo(this) }
            "lock.enroll" -> startActivity(Intent(this, VoiceEnrollActivity::class.java))
            "lock.memview" -> SettingsDialogs.memory(this) { refresh() }
            "lock.memclear" -> SettingsDialogs.clearMemory(this) { refresh() }
            "lock.log" -> SettingsDialogs.actionLog(this)
            "info.version" -> Toast.makeText(this, "ولورا ${FaDigits.toFa(BuildConfig.VERSION_NAME)} (vc${BuildConfig.VERSION_CODE})", Toast.LENGTH_SHORT).show()
            "info.diag" -> startActivity(Intent(this, AudioDiagActivity::class.java))
            "info.copy" -> { copy("tts", DastyarApp.app.speaker.diagnostics()); Toast.makeText(this, "گزارش صدا کپی شد", Toast.LENGTH_SHORT).show() }
            "info.crash" -> DastyarApp.app.lastCrash()?.let { crash ->
                AlertDialog.Builder(this).setTitle("گزارش خطا").setMessage("آخرین خطای برنامه ثبت شده. کپی کنید و بفرستید.")
                    .setPositiveButton("کپی") { _, _ -> copy("crash", crash); Toast.makeText(this, "کپی شد", Toast.LENGTH_SHORT).show() }
                    .setNeutralButton("پاک کردن") { _, _ -> DastyarApp.app.clearCrash(); refresh() }
                    .setNegativeButton("بستن", null).show()
            } ?: Toast.makeText(this, "خطایی ثبت نشده", Toast.LENGTH_SHORT).show()
            else -> if (ctrl is Ctrl.Sw) set(id, !ctrl.on)
        }
    }

    private fun copy(label: String, text: String) =
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(label, text))

    // ───────── گفت‌وگوهای کوچک
    private fun editText(title: String, hint: String, cur: String, ltr: Boolean = false, password: Boolean = false, save: (String) -> Unit) {
        val f = UiKit.input(this, hint, cur, ltr = ltr, password = password)
        AlertDialog.Builder(this).setTitle(title).setView(FrameLayout(this).apply { setPadding(UiKit.dp(context, 20), UiKit.dp(context, 8), UiKit.dp(context, 20), 0); addView(f) })
            .setPositiveButton("ذخیره") { _, _ -> save(f.text.toString()); refresh() }
            .setNegativeButton("لغو", null).show()
    }

    private fun choose(title: String, keys: List<String>, cur: String, label: (String) -> String, pick: (String) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(keys.map(label).toTypedArray(), keys.indexOf(cur)) { d, i -> pick(keys[i]); refresh(); d.dismiss() }
            .setNegativeButton("بستن", null).show()
    }

    private fun pickModel(title: String, list: List<String>, cur: String, pick: (String) -> Unit) {
        val items = (list + "نام دیگر…").toTypedArray()
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(items.mapIndexed { i, m -> if (i < list.size) Prefs.modelLabel(m) else m }.toTypedArray(), list.indexOf(cur)) { d, i ->
                d.dismiss()
                if (i < list.size) { pick(list[i]); refresh() } else editText(title, "gemini-…", cur, ltr = true) { t -> if (t.isNotBlank()) pick(t.trim()) }
            }.setNegativeButton("بستن", null).show()
    }

    private fun slider(title: String, min: Int, max: Int, cur: Int, save: (Int) -> Unit) {
        val label = UiKit.text(this, FaDigits.toFa(cur), 15f, UiKit.PRIMARY2, true).apply { gravity = Gravity.CENTER }
        val sb = SeekBar(this).apply { this.max = max - min; progress = cur - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) { label.text = FaDigits.toFa(p + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            }) }
        val box = UiKit.column(this).apply { setPadding(UiKit.dp(context, 20), UiKit.dp(context, 8), UiKit.dp(context, 20), 0); addView(label); addView(sb) }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("ذخیره") { _, _ -> save(sb.progress + min); refresh() }.setNegativeButton("لغو", null).show()
    }

    private fun pickVoice() {
        val all = Prefs.VOICES_FEMALE.map { it.first to "زن · ${it.second}" } + Prefs.VOICES_MALE.map { it.first to "مرد · ${it.second}" }
        AlertDialog.Builder(this).setTitle("گوینده‌ی ولورا (در همه‌ی گفت‌وگوها ثابت می‌ماند)")
            .setSingleChoiceItems(all.map { it.second }.toTypedArray(), all.indexOfFirst { it.first == prefs.ttsVoice }) { _, i ->
                prefs.ttsVoice = all[i].first; DastyarApp.app.speaker.resetEngine(); testVoice(); refresh()
            }
            .setPositiveButton("تست صدا") { _, _ -> testVoice() }
            .setNegativeButton("بستن", null).show()
    }

    private fun testConnection() {
        Toast.makeText(this, "در حال تست…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val msg = try {
                val ms = GeminiClient(prefs).listModels()
                "اتصال برقرار است (${FaDigits.toFa(ms.size)} مدل)" + if (!ms.contains(prefs.model)) "\nمدل «${prefs.model}» در فهرست نیست" else ""
            } catch (e: Exception) { "خطا: ${e.message}" }
            AlertDialog.Builder(this@SettingsActivity).setTitle("تست اتصال").setMessage(msg).setPositiveButton("باشه", null).show()
        }
    }

    private fun toggleWake(on: Boolean) {
        if (!on) { prefs.wakeEnabled = false; WakeWordService.stop(this); refresh(); return }
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 4); return }
        enableWake { refresh() }
    }

    /** ۲.۳۲.۱۵ §75: برگه‌ی تمام‌قد تازه‌ی «گوی ولورا» (OrbPicker)؛ منطق انتخاب همان OrbArt.select/setTint */
    private fun orbDialog() {
        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        var h: OrbPicker.Handle? = null
        h = OrbPicker.build(this, prefs.orbStyle, prefs.orbTint(prefs.orbStyle), object : OrbPicker.Callbacks {
            override fun pickOrb(id: String) { OrbArt.select(id); h?.repaint?.invoke(id, prefs.orbTint(id)) }
            override fun pickTint(id: String) { OrbArt.setTint(prefs.orbStyle, id); h?.repaint?.invoke(prefs.orbStyle, id) }
            override fun close() { dlg.dismiss() }
        })
        dlg.setContentView(h!!.root)
        dlg.setOnDismissListener { refresh() }
        dlg.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); refresh()
        CallMonitor.refreshTelephony()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION") overridePendingTransition(if (UiKit.reducedMotion(this)) 0 else R.anim.screen_hold, if (UiKit.reducedMotion(this)) 0 else R.anim.screen_exit)
    }

    private fun testVoice() {
        val sp = DastyarApp.app.speaker
        sp.resetEngine()
        val s = if (prefs.language.startsWith("fa")) "سَلام! مَن وِلورا هَستَم. هَر کاری داشتی، بِگو." else "Hi! I'm Velora."
        sp.preview(s) { Toast.makeText(this, "صدا پخش شد. اگر نشنیدی، «کپی گزارش صدا» را بزن و بفرست.", Toast.LENGTH_LONG).show() }
    }

    private fun enableWake(done: (Boolean) -> Unit) {
        val p = prefs.wakePhrase
        if (WakeModel.isReady(this, p)) { prefs.wakeEnabled = true; WakeWordService.restart(this); done(true); return }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY)) }
        val dlg = AlertDialog.Builder(this).setTitle("دانلود مدل بیدارباش")
            .setMessage("حدود ${FaDigits.toFa(WakeModel.sizeMb(p))} مگابایت، فقط یک بار")
            .setView(FrameLayout(this).apply { setPadding(UiKit.dp(context, 20), 0, UiKit.dp(context, 20), 0); addView(bar) }).setCancelable(false).show()
        lifecycleScope.launch {
            try {
                WakeModel.download(this@SettingsActivity, p) { v -> runOnUiThread { bar.progress = v } }
                prefs.wakeEnabled = true; WakeWordService.restart(this@SettingsActivity); dlg.dismiss(); done(true)
            } catch (e: Exception) { dlg.dismiss(); Toast.makeText(this@SettingsActivity, "خطا: ${e.message}", Toast.LENGTH_LONG).show(); done(false) }
        }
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

}

object SettingsEnvReader {
    /** وضعیت واقعی گوشی برای تنظیمات و منوی ≡ */
    fun read(ctx: android.content.Context, look: VeloraLook.Look, activeTasks: Int): SettingsEnv {
        val p = DastyarApp.app.prefs
        val audioPerm = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
        val files = if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager() else HelperActivity.has(ctx, android.Manifest.permission.READ_EXTERNAL_STORAGE)
        val exact = if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(android.app.AlarmManager::class.java)?.canScheduleExactAlarms() ?: true else true
        val a11y = Perms.a11y(ctx)
        return SettingsEnv(
            hasKey = p.apiKey.isNotBlank(), model = p.model, quickModel = p.quickModel, thinking = p.thinking,
            proxy = if (p.baseUrl == Prefs.DEFAULT_BASE_URL) "" else p.baseUrl,
            turnLog = p.logTurnText, micMuted = p.micMuted, micMuteKeep = p.micMuteKeep,
            backgroundTasks = p.backgroundTasks, screenshot = p.sendScreenshot, narrate = p.narrateWork, maxSteps = p.maxSteps, natural = p.naturalTalk,
            orbId = p.orbStyle, speak = p.speakReplies, femaleVoice = Prefs.isFemale(p.ttsVoice), diacritics = p.diacritics,
            wakeOn = p.wakeEnabled, wakePhrase = p.wakePhrase, wakeScreenOff = p.wakeScreenOff, wakeSens = p.wakeSensitivity, wakeVerify = p.wakeVerify,
            wakeFeedback = p.wakeSound != "none" || p.wakeVibrate, duplex = p.fullDuplex, bargeIn = p.bargeIn,
            chatBg = look.chatBg, accent = look.accent.id, bubblePct = look.bubblePct, city = p.weatherCity,
            a11y = a11y, overlay = android.provider.Settings.canDrawOverlays(ctx), micNotif = Perms.mic(ctx) && Perms.notif(ctx),
            files = files, comm = HelperActivity.has(ctx, android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.CALL_PHONE, audioPerm),
            phoneState = HelperActivity.has(ctx, android.Manifest.permission.READ_PHONE_STATE),
            // ۲.۳۰.۲: «تنظیم محدودشده» با AppOps خوانده می‌شود؛ اگر معلوم نبود، روشن بودن دسترس‌پذیری نشانه‌ی رفع شدنش است
            restrictedOk = A11yCheck.restrictedSettingsBlocked(ctx)?.not() ?: (a11y || A11yCheck.enabled(ctx)),
            smartCallReady = try { ir.dastyar.agent.calls.CallPrefs.get(ctx).paired } catch (_: Throwable) { false },
            aliases = ContactAliases.decode(p.contactAliases).size, sim = SimChoice.decode(p.callSim)?.third, callMic = p.callAwareMic,
            activeTasks = activeTasks, exactAlarm = exact, doneSound = p.taskDoneSound, notif = Perms.notif(ctx),
            voiceprint = !SpeakerVerify.decode(p.voiceprint).isEmpty, speakerVerify = p.speakerVerify, antiReplay = p.antiReplay, lockStrict = p.lockStrict,
            memory = p.memoryEnabled, memItems = DastyarApp.app.memory.facts.items.size,
            versionName = BuildConfig.VERSION_NAME, versionCode = BuildConfig.VERSION_CODE, crash = DastyarApp.app.lastCrash() != null,
        )
    }
}
