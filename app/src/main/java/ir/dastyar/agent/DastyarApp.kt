package ir.dastyar.agent

import android.app.Application

/** نمونه‌های مشترک بین اپ و سرویس‌ها. */
class DastyarApp : Application() {
    val prefs by lazy { Prefs(this) }
    val speaker by lazy { Speaker(this, prefs) }
    val chat by lazy { ChatStore(prefs) }
    /** حافظه‌ی گفت‌وگو، زمینه و واقعیت‌های بلندمدت (Memory.kt) */
    val memory by lazy { MemoryStore(prefs.memKV()) }

    override fun onCreate() {
        super.onCreate()
        app = this
        // آگاهی از تماس: هر جا میکروفون لازم شد، از قبل بداند تماسی در جریان است یا نه
        try { CallMonitor.start(this) } catch (_: Throwable) {}
        // نسخه‌ی تازه: مدل‌هایی که نسخه‌ی قبل کنار گذاشته بود دوباره امتحان می‌شوند
        try { ModelQuota.resetOnUpgrade(prefs.memKV(), BuildConfig.VERSION_CODE) } catch (_: Throwable) {}
        // ۲.۲۸: کارهای زمان‌بندی‌شده: بعد از مرگ فرایند / force-stop / به‌روزرسانی، اجرای یتیم بسته و آلارم‌ها دوباره ثبت می‌شوند
        try { ir.dastyar.agent.schedule.run.ScheduleBootstrap.onAppStart(this) } catch (_: Throwable) {}
        // ثبت آخرین خطای برنامه برای عیب‌یابی (در تنظیمات نمایش داده می‌شود)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                java.io.File(filesDir, "last_crash.txt").writeText(
                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) +
                        " [${t.name}]\n" + android.util.Log.getStackTraceString(e).take(6000))
            } catch (_: Exception) {}
            prev?.uncaughtException(t, e)
        }
    }

    fun lastCrash(): String? = java.io.File(filesDir, "last_crash.txt").takeIf { it.exists() }?.readText()
    fun clearCrash() { java.io.File(filesDir, "last_crash.txt").delete() }

    companion object {
        lateinit var app: DastyarApp
            private set
    }
}
