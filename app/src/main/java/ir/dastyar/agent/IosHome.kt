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
        val musicTitle: TextView, val musicBtn: ImageView, val musicCard: View,
        /** ۲.۲۹.۱: هنرهای زمینه‌ی کارت‌ها و خط دوم آهنگ */
        val weatherArt: LuxeHome.ArtView? = null, val musicArt: LuxeHome.ArtView? = null, val clockArt: LuxeHome.ArtView? = null,
        val musicSub: TextView? = null
    )

    /** ۲.۲۹.۱: عنوان کارت طلایی: آیکون + برچسب (در فارسی آیکون سمت راست) */
    private fun cardTitle(ctx: Context, icon: Int, t: String) = UiKit.row(ctx).apply {
        addView(UiKit.icon(ctx, icon, 20, UiKit.PRIMARY2).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(ctx, 8) })
        addView(UiKit.text(ctx, t, 14f, UiKit.PRIMARY2, true))
    }

    /** کارت: قاب با هاله (Glow) ← شیشه با لبه‌ی طلایی ← هنر زمینه ← محتوا */
    private class Card(val frame: android.widget.FrameLayout, val content: LinearLayout)

    private fun card(ctx: Context, art: LuxeHome.ArtView?): Card {
        val frame = android.widget.FrameLayout(ctx).apply {
            background = LuxeHome.Glow(ctx)
            setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
            isClickable = true; isFocusable = true
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        val inner = android.widget.FrameLayout(ctx).apply {
            background = LuxeHome.GlassCard(ctx)
            foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(UiKit.c("#33F5D27A")), null,
                GradientDrawable().apply { cornerRadius = dp(ctx, 22).toFloat(); setColor(Color.WHITE) })
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(ctx, 22).toFloat()) }
            }
            minimumHeight = dp(ctx, 118)
        }
        if (art != null) inner.addView(art, android.widget.FrameLayout.LayoutParams(-1, -1))
        val content = UiKit.column(ctx).apply { setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14)) }
        inner.addView(content, android.widget.FrameLayout.LayoutParams(-1, -1))
        frame.addView(inner, android.widget.FrameLayout.LayoutParams(-1, -1))
        UiKit.pressScale(frame, 0.97f)
        return Card(frame, content)
    }

    private fun spacer(ctx: Context) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }

    /** شبکه‌ی ۲×۲ ابزارک‌ها + ردیف میان‌برها. */
    fun widgets(ctx: Context, onWeather: () -> Unit, onWeatherLong: () -> Unit, onAlarm: () -> Unit, onMusic: () -> Unit,
                onMusicToggle: () -> Unit, onShortcut: (HomeWidgets.Shortcut) -> Unit): Widgets {
        val root = UiKit.column(ctx).apply { setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), 0) }
        val small = ctx.resources.configuration.screenWidthDp < 360
        val cardH = dp(ctx, if (small) 132 else 146)
        fun pair(a: View, b: View) = UiKit.row(ctx).apply {
            gravity = Gravity.TOP
            addView(a, LinearLayout.LayoutParams(0, cardH, 1f))
            addView(b, LinearLayout.LayoutParams(0, cardH, 1f))
        }
        val big = if (small) 30f else 36f
        // هوا (در فارسی سمت راست: اولین فرزند ردیف RTL)
        val wArt = LuxeHome.ArtView(ctx, LuxeHome.Art.WEATHER)
        val wIcon = UiKit.text(ctx, "", 1f).apply { visibility = View.GONE }
        val wTemp = UiKit.text(ctx, "—", big, UiKit.TEXT, true).apply { includeFontPadding = false }
        val wLabel = UiKit.text(ctx, "", 13f, UiKit.TEXT).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; alpha = .9f }
        val weather = card(ctx, wArt).apply {
            content.addView(cardTitle(ctx, R.drawable.ic_sun, "هوا"))
            content.addView(spacer(ctx)); content.addView(wTemp); content.addView(spacer(ctx)); content.addView(wLabel); content.addView(wIcon)
            frame.contentDescription = "هوا؛ برای پرسیدن از ولورا بزنید، برای تغییر شهر نگه دارید"
            frame.setOnClickListener { onWeather() }
            frame.setOnLongClickListener { onWeatherLong(); true }
        }
        // ساعت
        val cArt = LuxeHome.ArtView(ctx, LuxeHome.Art.CLOCK)
        val clockTime = UiKit.text(ctx, "", big + 2f, UiKit.TEXT, true).apply { includeFontPadding = false }
        val clockDate = UiKit.text(ctx, "", 13f, UiKit.TEXT).apply { maxLines = 1; alpha = .9f }
        val clock = card(ctx, cArt).apply {
            content.addView(cardTitle(ctx, R.drawable.ic_clock, "ساعت"))
            content.addView(spacer(ctx)); content.addView(clockTime); content.addView(spacer(ctx)); content.addView(clockDate)
            frame.isClickable = false
            frame.contentDescription = "ساعت"
        }
        root.addView(pair(weather.frame, clock.frame))
        // در حال پخش
        val mArt = LuxeHome.ArtView(ctx, LuxeHome.Art.MUSIC)
        val musicTitle = UiKit.text(ctx, "", 15f, UiKit.TEXT, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val musicSub = UiKit.text(ctx, "", 12f, UiKit.MUTED).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val musicBtn = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_music)
            imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.ON_PRIMARY))
            val p = dp(ctx, 10); setPadding(p, p, p, p)
            background = LuxeHome.goldDisc(ctx)
            contentDescription = "پخش / توقف"
            isClickable = true
            setOnClickListener { onMusicToggle() }
        }
        val music = card(ctx, mArt).apply {
            content.addView(cardTitle(ctx, R.drawable.ic_music, "در حال پخش"))
            content.addView(UiKit.row(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(ctx, 8), 0, 0)
                addView(UiKit.column(ctx).apply { addView(musicTitle); addView(musicSub) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(musicBtn, LinearLayout.LayoutParams(dp(ctx, 48), dp(ctx, 48)).apply { marginStart = dp(ctx, 6) })
            })
            frame.contentDescription = "آهنگ در حال پخش"
            frame.setOnClickListener { onMusic() }
        }
        // زنگ بعدی
        val aArt = LuxeHome.ArtView(ctx, LuxeHome.Art.ALARM)
        val alarmText = UiKit.text(ctx, "", if (small) 20f else 24f, UiKit.TEXT, true).apply { maxLines = 1; includeFontPadding = false }
        val alarm = card(ctx, aArt).apply {
            content.addView(cardTitle(ctx, R.drawable.ic_alarm, "زنگ بعدی"))
            content.addView(spacer(ctx)); content.addView(alarmText); content.addView(spacer(ctx)); content.addView(spacer(ctx))
            frame.contentDescription = "زنگ بعدی"
            frame.setOnClickListener { onAlarm() }
        }
        root.addView(pair(music.frame, alarm.frame), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 4) })
        // میان‌برها: تماس، آهنگ، زنگ، پیام (در فارسی از راست)
        val sc = UiKit.row(ctx).apply { gravity = Gravity.CENTER; setPadding(0, dp(ctx, 14), 0, dp(ctx, 4)) }
        HomeWidgets.Shortcut.values().forEach { s ->
            val icon = when (s) {
                HomeWidgets.Shortcut.CALL -> R.drawable.ic_phone
                HomeWidgets.Shortcut.MUSIC -> R.drawable.ic_music
                HomeWidgets.Shortcut.ALARM -> R.drawable.ic_alarm
                HomeWidgets.Shortcut.MESSAGE -> R.drawable.ic_chat
            }
            val size = if (small) 60 else 70
            sc.addView(UiKit.column(ctx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                isClickable = true; isFocusable = true; contentDescription = s.fa
                addView(ImageView(ctx).apply {
                    setImageResource(icon); imageTintList = ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY2))
                    val p = dp(ctx, if (small) 18 else 21); setPadding(p, p, p, p)
                    background = LuxeHome.roundButtonBg(ctx)
                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(ctx, size), dp(ctx, size)))
                addView(UiKit.text(ctx, s.fa, 14f, UiKit.PRIMARY2, true).apply { gravity = Gravity.CENTER; setPadding(0, dp(ctx, 4), 0, 0) })
                setOnClickListener { onShortcut(s) }
                UiKit.pressScale(this, 0.92f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(sc, LinearLayout.LayoutParams(-1, -2))
        return Widgets(root, clockTime, clockDate, wTemp, wLabel, wIcon, alarmText, musicTitle, musicBtn, music.frame, wArt, mArt, cArt, musicSub)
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
        w.alarmText.textSize = if (next == null) 15f else if (ctx.resources.configuration.screenWidthDp < 360) 20f else 24f
        w.clockArt?.invalidate()
    }

    fun nowPlaying(ctx: Context): HomeWidgets.NowPlaying? {
        val am = ctx.getSystemService(AudioManager::class.java)
        return HomeWidgets.nowPlaying(LocalPlayer.active, LocalPlayer.title, LocalPlayer.isPlaying(), am?.isMusicActive == true)
    }

    fun refreshMusic(ctx: Context, w: Widgets) {
        val np = nowPlaying(ctx)
        val full = np?.title ?: "چیزی پخش نمی‌شود"
        // «عنوان – خواننده» در دو خط (عنوان‌ها با TrackTitle از «???» پاک شده‌اند)
        w.musicTitle.text = full.substringBefore(" – ")
        w.musicSub?.let { it.text = if (np != null && full.contains(" – ")) full.substringAfter(" – ") else if (np == null) "برای پخش بزنید" else ""; it.visibility = if (it.text.isNullOrBlank()) View.GONE else View.VISIBLE }
        w.musicTitle.setTextColor(UiKit.c(if (np == null) UiKit.MUTED else UiKit.TEXT))
        w.musicArt?.playing = np?.playing == true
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

    /**
     * ۲.۲۹.۳: true = اپ ساعت باز شد. قبلاً خطا بی‌صدا بلعیده می‌شد؛ حالا اگر ACTION_SHOW_ALARMS گرفته نشد، اپ ساعت سامسونگ
     * (com.sec.android.app.clockpackage) یا ساعت گوگل امتحان می‌شود.
     */
    fun openAlarms(ctx: Context): Boolean {
        try { ctx.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (_: Exception) {}
        for (pkg in listOf("com.sec.android.app.clockpackage", "com.google.android.deskclock", "com.android.deskclock")) {
            val i = try { ctx.packageManager.getLaunchIntentForPackage(pkg) } catch (_: Exception) { null } ?: continue
            try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (_: Exception) {}
        }
        return false
    }

    /** ۲.۲۹.۳: کلید رسانه به آخرین جلسه‌ی رسانه (بی مجوز اضافه؛ پخش‌کننده‌ی مکث‌شده‌ی Spotify/YouTube Music… هم می‌گیرد) */
    fun mediaKey(ctx: Context, code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** ۲.۲۹.۳: باز کردن پخش‌کننده‌ی انتخابی کاربر (اگر نصب است) */
    fun openMusicApp(ctx: Context, pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val i = try { ctx.packageManager.getLaunchIntentForPackage(pkg) } catch (_: Exception) { null } ?: return false
        return try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
    }

    fun showWeather(w: Widgets, wx: HomeWidgets.Weather?, city: String) {
        if (wx == null) { w.weatherTemp.text = "—"; w.weatherIcon.text = ""; w.weatherLabel.text = city; w.weatherArt?.sky = LuxeHome.skyOf(null, null); return }
        w.weatherTemp.text = wx.tempFa; w.weatherIcon.text = wx.icon
        w.weatherLabel.text = "${wx.label} - $city"
        w.weatherArt?.sky = LuxeHome.skyOf(wx.code, wx.isDay)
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
