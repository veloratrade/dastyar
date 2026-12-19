package ir.dastyar.agent

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.provider.AlarmClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 2.26 (#7): صفحه‌ی خانه به سبک آیفون — کارت‌های شیشه‌ی مات با گوشه‌ی گرد، ابزارک‌ها (ساعت، هوا، زنگ بعدی، آهنگ در حال پخش)،
 * میان‌برها (تماس، آهنگ، زنگ، پیام) و نوار شناور پایین (تایپ + میکروفون طلایی). راست‌به‌چپ کامل و ارقام فارسی.
 */
object IosHome {
    fun dp(ctx: Context, v: Int) = UiKit.dp(ctx, v)

    /** شیشه‌ی مات: سفید نیمه‌شفاف با گرادیان و لبه‌ی روشن (پشتش زمینه‌ی محو در اندروید ۱۲+) */
    fun glass(ctx: Context, radius: Int = 26, strong: Boolean = false) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(UiKit.c(if (strong) "#33FFFFFF" else "#24FFFFFF"), UiKit.c(if (strong) "#1AFFFFFF" else "#0EFFFFFF"))
    ).apply { cornerRadius = dp(ctx, radius).toFloat(); setStroke(dp(ctx, 1), UiKit.c("#2EFFFFFF")) }

    /** زمینه‌ی صفحه: مشکی برند با نور نرم طلایی/سرمه‌ای که در اندروید ۱۲+ با RenderEffect محو (frosted) می‌شود. */
    fun backdrop(ctx: Context): View = object : View(ctx) {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            if (Build.VERSION.SDK_INT >= 31) setRenderEffect(android.graphics.RenderEffect.createBlurEffect(60f, 60f, android.graphics.Shader.TileMode.CLAMP))
        }
        override fun onDraw(c: android.graphics.Canvas) {
            c.drawColor(UiKit.c("#0A0A0C"))
            fun blob(x: Float, y: Float, r: Float, col: String) {
                p.shader = android.graphics.RadialGradient(x, y, r, intArrayOf(UiKit.c(col), Color.TRANSPARENT), null, android.graphics.Shader.TileMode.CLAMP)
                c.drawCircle(x, y, r, p)
            }
            blob(width * 0.5f, height * 0.16f, width * 0.75f, "#3A2E1A08")
            blob(width * 0.5f, height * 0.16f, width * 0.55f, "#40F5D27A")
            blob(width * 0.1f, height * 0.75f, width * 0.7f, "#3316233D")
            blob(width * 0.95f, height * 0.95f, width * 0.6f, "#2A16233D")
            p.shader = null
        }
    }

    class Widgets(
        val root: LinearLayout,
        val clockTime: TextView, val clockDate: TextView,
        val weatherTemp: TextView, val weatherLabel: TextView, val weatherIcon: TextView,
        val alarmText: TextView,
        val musicTitle: TextView, val musicBtn: ImageView, val musicCard: View
    )

    private fun cardTitle(ctx: Context, icon: Int, t: String) = UiKit.row(ctx).apply {
        addView(UiKit.icon(ctx, icon, 16, UiKit.PRIMARY2).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 6) })
        addView(UiKit.text(ctx, t, 12f, UiKit.MUTED))
    }

    private fun card(ctx: Context): LinearLayout = UiKit.column(ctx, 14).apply {
        background = UiKit.ripple(glass(ctx))
        minimumHeight = dp(ctx, 104)
        isClickable = true; isFocusable = true
    }

    /** شبکه‌ی ۲×۲ ابزارک‌ها + ردیف میان‌برها. */
    fun widgets(ctx: Context, onWeather: () -> Unit, onWeatherLong: () -> Unit, onAlarm: () -> Unit, onMusic: () -> Unit,
                onMusicToggle: () -> Unit, onShortcut: (HomeWidgets.Shortcut) -> Unit): Widgets {
        val root = UiKit.column(ctx).apply { setPadding(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), 0) }
        fun pair(a: View, b: View) = UiKit.row(ctx).apply {
            gravity = Gravity.TOP
            addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(ctx, 6) })
            addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(ctx, 6) })
        }
        // ساعت
        val clockTime = UiKit.text(ctx, "", 30f, UiKit.TEXT, true).apply { includeFontPadding = false }
        val clockDate = UiKit.text(ctx, "", 12f, UiKit.MUTED).apply { maxLines = 1 }
        val clock = card(ctx).apply {
            addView(cardTitle(ctx, R.drawable.ic_info, "ساعت"))
            addView(clockTime.apply { setPadding(0, dp(ctx, 8), 0, 0) }); addView(clockDate)
            isClickable = false
        }
        // هوا
        val wIcon = UiKit.text(ctx, "", 22f)
        val wTemp = UiKit.text(ctx, "—", 28f, UiKit.TEXT, true).apply { includeFontPadding = false }
        val wLabel = UiKit.text(ctx, "", 12f, UiKit.MUTED).apply { maxLines = 1 }
        val weather = card(ctx).apply {
            addView(cardTitle(ctx, R.drawable.ic_sparkle, "هوا"))
            addView(UiKit.row(ctx).apply {
                setPadding(0, dp(ctx, 6), 0, 0)
                addView(wTemp, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); addView(wIcon)
            })
            addView(wLabel)
            contentDescription = "هوا؛ برای پرسیدن از ولورا بزنید، برای تغییر شهر نگه دارید"
            setOnClickListener { onWeather() }
            setOnLongClickListener { onWeatherLong(); true }
        }
        root.addView(pair(clock, weather))
        // زنگ بعدی
        val alarmText = UiKit.text(ctx, "", 17f, UiKit.TEXT, true).apply { maxLines = 1; setPadding(0, dp(ctx, 10), 0, 0) }
        val alarm = card(ctx).apply {
            addView(cardTitle(ctx, R.drawable.ic_alarm, "زنگ بعدی")); addView(alarmText)
            contentDescription = "زنگ بعدی"
            setOnClickListener { onAlarm() }
        }
        // آهنگ در حال پخش
        val musicTitle = UiKit.text(ctx, "", 14f, UiKit.TEXT, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val musicBtn = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_music)
            imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.ON_PRIMARY))
            val p = dp(ctx, 8); setPadding(p, p, p, p)
            background = UiKit.ripple(GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.GOLD_DARK))).apply { shape = GradientDrawable.OVAL })
            contentDescription = "پخش / توقف"
            isClickable = true
            setOnClickListener { onMusicToggle() }
        }
        val music = card(ctx).apply {
            addView(cardTitle(ctx, R.drawable.ic_music, "در حال پخش"))
            addView(UiKit.row(ctx).apply {
                setPadding(0, dp(ctx, 8), 0, 0)
                addView(musicTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(musicBtn, LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38)).apply { marginStart = dp(ctx, 6) })
            })
            contentDescription = "آهنگ در حال پخش"
            setOnClickListener { onMusic() }
        }
        root.addView(pair(alarm, music).apply { (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(ctx, 12) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 12) })
        // میان‌برها
        val sc = UiKit.row(ctx).apply { gravity = Gravity.CENTER; setPadding(0, dp(ctx, 18), 0, dp(ctx, 4)) }
        HomeWidgets.Shortcut.values().forEach { s ->
            val icon = when (s) {
                HomeWidgets.Shortcut.CALL -> R.drawable.ic_phone
                HomeWidgets.Shortcut.MUSIC -> R.drawable.ic_music
                HomeWidgets.Shortcut.ALARM -> R.drawable.ic_alarm
                HomeWidgets.Shortcut.MESSAGE -> R.drawable.ic_chat
            }
            sc.addView(UiKit.column(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true; isFocusable = true; contentDescription = s.fa
                addView(ImageView(ctx).apply {
                    setImageResource(icon); imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
                    val p = dp(ctx, 15); setPadding(p, p, p, p)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL; colors = intArrayOf(UiKit.c("#2BFFFFFF"), UiKit.c("#12FFFFFF"))
                        setStroke(dp(ctx, 1), UiKit.c("#2EFFFFFF"))
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(ctx, 56), dp(ctx, 56)))
                addView(UiKit.text(ctx, s.fa, 12f, UiKit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(ctx, 6), 0, 0) })
                setOnClickListener { onShortcut(s) }
                UiKit.pressScale(this, 0.92f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(sc, LinearLayout.LayoutParams(-1, -2))
        return Widgets(root, clockTime, clockDate, wTemp, wLabel, wIcon, alarmText, musicTitle, musicBtn, music)
    }

    /** «شنبه ۲۸ آذر» با تقویم خورشیدی (ICU، اندروید ۷+) */
    fun persianDate(nowMs: Long): String = try {
        val f = android.icu.text.SimpleDateFormat("EEEE d MMMM", android.icu.util.ULocale("fa_IR@calendar=persian"))
        FaDigits.toFa(f.format(java.util.Date(nowMs)))
    } catch (_: Throwable) { "" }

    fun refreshClock(ctx: Context, w: Widgets) {
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        w.clockTime.text = HomeWidgets.clock(cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
        w.clockDate.text = persianDate(now)
        val next = try { ctx.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime } catch (_: Throwable) { null }
        w.alarmText.text = HomeWidgets.alarmLabel(now, next)
        w.alarmText.setTextColor(UiKit.c(if (next == null) UiKit.MUTED else UiKit.TEXT))
    }

    fun nowPlaying(ctx: Context): HomeWidgets.NowPlaying? {
        val am = ctx.getSystemService(AudioManager::class.java)
        return HomeWidgets.nowPlaying(LocalPlayer.active, LocalPlayer.title, LocalPlayer.isPlaying(), am?.isMusicActive == true)
    }

    fun refreshMusic(ctx: Context, w: Widgets) {
        val np = nowPlaying(ctx)
        w.musicTitle.text = np?.title ?: "چیزی پخش نمی‌شود"
        w.musicTitle.setTextColor(UiKit.c(if (np == null) UiKit.MUTED else UiKit.TEXT))
        w.musicBtn.setImageResource(if (np?.playing == true) R.drawable.ic_stop else R.drawable.ic_music)
        w.musicBtn.contentDescription = if (np?.playing == true) "توقف پخش" else "پخش آهنگ"
    }

    /** پخش/توقف: پخش‌کننده‌ی خود ولورا مستقیم؛ اپ دیگر با کلید رسانه (بدون اجازه‌ی اضافه). */
    fun toggleMusic(ctx: Context): Boolean {
        val np = nowPlaying(ctx) ?: return false
        if (np.own) { if (np.playing) LocalPlayer.pause() else LocalPlayer.resume(); return true }
        val am = ctx.getSystemService(AudioManager::class.java) ?: return false
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        return true
    }

    fun openAlarms(ctx: Context) {
        try { ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    fun showWeather(w: Widgets, wx: HomeWidgets.Weather?, city: String) {
        if (wx == null) { w.weatherTemp.text = "—"; w.weatherIcon.text = ""; w.weatherLabel.text = city; return }
        w.weatherTemp.text = wx.tempFa; w.weatherIcon.text = wx.icon
        w.weatherLabel.text = "${wx.label} · $city"
    }

    private val http by lazy { okhttp3.OkHttpClient.Builder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build() }

    private fun get(url: String): String? = try {
        http.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (_: Exception) { null }

    /** هوای شهر از Open-Meteo (کش ۳۰ دقیقه در Prefs). */
    suspend fun weather(prefs: Prefs, force: Boolean = false): HomeWidgets.Weather? = withContext(Dispatchers.IO) {
        val city = prefs.weatherCity
        val now = System.currentTimeMillis()
        if (!force && prefs.weatherCacheCity == city && now - prefs.weatherCacheAt < HomeWidgets.WEATHER_TTL_MS)
            HomeWidgets.parseCurrent(prefs.weatherCacheJson)?.let { return@withContext it }
        val geo = get(HomeWidgets.geocodeUrl(city))?.let { HomeWidgets.parseGeocode(it) } ?: return@withContext HomeWidgets.parseCurrent(prefs.weatherCacheJson).takeIf { prefs.weatherCacheCity == city }
        val json = get(HomeWidgets.forecastUrl(geo.first, geo.second)) ?: return@withContext null
        val wx = HomeWidgets.parseCurrent(json)
        if (wx != null) { prefs.weatherCacheJson = json; prefs.weatherCacheAt = now; prefs.weatherCacheCity = city }
        wx
    }

    /** نوار شناور پایین: کپسول شیشه‌ای با فیلد تایپ و میکروفون طلایی. */
    fun goldMic(ctx: Context) = ImageView(ctx).apply {
        setImageResource(R.drawable.ic_mic)
        imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.ON_PRIMARY))
        val p = dp(ctx, 12); setPadding(p, p, p, p)
        background = UiKit.ripple(GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(UiKit.c(UiKit.PRIMARY2), UiKit.c(UiKit.PRIMARY), UiKit.c(UiKit.GOLD_DARK))).apply { shape = GradientDrawable.OVAL })
        elevation = dp(ctx, 4).toFloat()
        contentDescription = "صحبت با ولورا"
        isClickable = true
        UiKit.pressScale(this, 0.9f)
    }

}
