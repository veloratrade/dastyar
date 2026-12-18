package ir.dastyar.agent

import android.app.Application

/** نمونه‌های مشترک بین اپ و سرویس‌ها. */
class DastyarApp : Application() {
    val prefs by lazy { Prefs(this) }
    val speaker by lazy { Speaker(this, prefs) }
    val chat by lazy { ChatStore(prefs) }
    /** 2.17: حافظه‌ی گفت‌وگو، زمینه و واقعیت‌های بلندمدت (Memory.kt) */
    val memory by lazy { MemoryStore(prefs.memKV()) }

    override fun onCreate() {
        super.onCreate()
        app = this
        // آگاهی از تماس (2.15): هر جا میکروفون لازم شد، از قبل بداند تماسی در جریان است یا نه
        try { CallMonitor.start(this) } catch (_: Throwable) {}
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
