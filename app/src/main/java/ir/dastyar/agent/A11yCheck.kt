package ir.dastyar.agent

import android.content.Context
import android.os.Build
import android.provider.Settings

/**
 * ۲.۳۰.۲: وضعیت واقعی «کنترل صفحه» (سرویس دسترس‌پذیری ولورا).
 *
 * باگ ۲.۳۰.۱ روی گوشی: در تنظیمات اندروید «ولورا» روشن بود ولی اپ می‌گفت روشنش کن. علت ریشه‌ای دو تا بود:
 *  1. کرش‌های پشت‌سرهم ۲.۳۰.۱ (StageDirections روی ICU) فرایند را می‌کشت؛ اندروید سرویس دسترس‌پذیریِ کرش‌کرده را در فهرست
 *     «روشن» نگه می‌دارد ولی تا کاربر یک بار خاموش/روشنش نکند دوباره وصلش نمی‌کند (crashed service).
 *  2. دو نشانه‌ی متفاوت: بنر صفحه‌ی اصلی و تنظیمات فقط فهرست ENABLED_ACCESSIBILITY_SERVICES را می‌خواندند («روشن»)، ولی
 *     دکمه‌ی میکروفون AgentService.instance (یعنی «واقعاً وصل») را؛ پس پیام «روشنش کن» با صفحه‌ای که روشن نشان می‌داد.
 * حالا یک منبع: [state] = RUNNING / ENABLED_NOT_RUNNING (راهنمای «یک بار خاموش و روشن کن») / DISABLED (راهنمای «تنظیمات محدودشده»).
 */
object A11yCheck {
    enum class State { RUNNING, STARTING, ENABLED_NOT_RUNNING, DISABLED }

    /** چند ثانیه بعد از شروع فرایند، اندروید هنوز ممکن است سرویس را وصل نکرده باشد (مثلاً بلافاصله بعد از به‌روزرسانی) */
    const val STARTUP_GRACE_MS = 6_000L

    /**
     * آیا [pkg]/[cls] در مقدار ENABLED_ACCESSIBILITY_SERVICES هست؟ شکل کامل («pkg/pkg.Cls») و کوتاه («pkg/.Cls»)، فاصله‌ها،
     * بزرگ/کوچکی حروف و جداکننده‌های خالی پذیرفته می‌شود (منطق خالص، تست A11yCheckTest).
     */
    fun enabledIn(setting: String?, pkg: String, cls: String): Boolean {
        if (setting.isNullOrBlank()) return false
        return setting.split(':').any { raw ->
            val e = raw.trim()
            val slash = e.indexOf('/')
            if (slash <= 0) return@any false
            val p = e.substring(0, slash).trim()
            var c = e.substring(slash + 1).trim()
            if (c.startsWith(".")) c = p + c
            p.equals(pkg, ignoreCase = true) && c.equals(cls, ignoreCase = true)
        }
    }

    fun state(running: Boolean, enabled: Boolean, sinceProcessStartMs: Long): State = when {
        running -> State.RUNNING
        enabled && sinceProcessStartMs in 0 until STARTUP_GRACE_MS -> State.STARTING
        enabled -> State.ENABLED_NOT_RUNNING
        else -> State.DISABLED
    }

    /** ۲.۳۰.۲: اگر onServiceConnected شکست خورد، علتش (برای عیب‌یابی) */
    @Volatile var startupError: String? = null

    private fun sinceStart(): Long = if (Build.VERSION.SDK_INT >= 24)
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() else Long.MAX_VALUE

    fun enabled(ctx: Context): Boolean = try {
        enabledIn(Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), ctx.packageName, AgentService::class.java.name)
    } catch (_: Throwable) { false }

    fun state(ctx: Context): State = state(AgentService.instance != null, enabled(ctx), sinceStart())

    /**
     * اندروید ۱۳+ برای اپ نصب‌شده خارج از فروشگاه «تنظیم محدودشده» را می‌بندد تا کاربر از اطلاعات برنامه › ⋮ اجازه دهد.
     * true = بسته است، false = آزاد، null = معلوم نیست (op در این اندروید نیست).
     */
    fun restrictedSettingsBlocked(ctx: Context): Boolean? {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val ops = ctx.getSystemService(android.app.AppOpsManager::class.java) ?: return null
            when (ops.unsafeCheckOpNoThrow("android:access_restricted_settings", android.os.Process.myUid(), ctx.packageName)) {
                android.app.AppOpsManager.MODE_ALLOWED -> false
                android.app.AppOpsManager.MODE_IGNORED, android.app.AppOpsManager.MODE_ERRORED -> true
                else -> null
            }
        } catch (_: Throwable) { null }
    }

    /** متن کوتاه برای کاربر (Toast/بنر)؛ فقط متن، ظاهر همان قبلی */
    fun userText(s: State, sdk: Int = Build.VERSION.SDK_INT): String = when (s) {
        State.RUNNING -> ""
        State.STARTING -> "یک لحظه؛ «کنترل صفحه»ی ولورا در حال آماده شدن است."
        State.ENABLED_NOT_RUNNING -> "«کنترل صفحه»ی ولورا در تنظیمات روشن است ولی اجرا نمی‌شود (معمولاً بعد از به‌روزرسانی یا بسته شدن ناگهانی برنامه). " +
            "در «دسترس‌پذیری › ولورا» یک بار خاموش و دوباره روشنش کنید."
        State.DISABLED -> "اول «کنترل صفحه» (دسترس‌پذیری › ولورا) را روشن کنید." +
            if (sdk >= 33) " اگر «ولورا» خاکستری بود: اطلاعات برنامه › ⋮ (بالا) › «اجازه دادن به تنظیمات محدودشده»، بعد روشنش کنید." else ""
    }

    /** متن بنر صفحه‌ی اصلی (همان جای بنر قبلی) */
    fun bannerText(s: State): String = when (s) {
        State.ENABLED_NOT_RUNNING -> "⚠  کنترل صفحه گیر کرده؛ بزنید و یک بار خاموش و روشنش کنید"
        else -> "⚠  کنترل صفحه خاموش است؛ برای فعال‌سازی بزنید"
    }

    /** یک خط برای «عیب‌یابی صدا» */
    fun describe(ctx: Context): String {
        val st = state(ctx)
        val r = restrictedSettingsBlocked(ctx)
        return "state=$st enabledInSettings=${enabled(ctx)} bound=${AgentService.instance != null} restrictedSettings=${r ?: "unknown"}" +
            (startupError?.let { " startupError=$it" } ?: "")
    }

    @Volatile private var lastLogged: State? = null
    /** وضعیت غیرعادی یک بار در «عیب‌یابی صدا» ثبت می‌شود */
    fun logIfChanged(ctx: Context, s: State) {
        if (s == lastLogged) return
        lastLogged = s
        if (s != State.RUNNING) try { AudioDiag.log("a11y", describe(ctx)) } catch (_: Throwable) {}
    }

    /** راهنمای مناسب را نشان می‌دهد و صفحه‌ی درست را باز می‌کند. */
    fun guide(ctx: Context, s: State = state(ctx)) {
        logIfChanged(ctx, s)
        if (s == State.RUNNING) return
        try { android.widget.Toast.makeText(ctx, userText(s), android.widget.Toast.LENGTH_LONG).show() } catch (_: Throwable) {}
        if (s == State.STARTING) return
        try {
            if (s == State.DISABLED && restrictedSettingsBlocked(ctx) == true) Perms.openAppInfo(ctx) else Perms.openA11y(ctx)
        } catch (_: Throwable) { try { Perms.openAppInfo(ctx) } catch (_: Throwable) {} }
    }
}
