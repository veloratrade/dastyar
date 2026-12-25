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
        // ۲.۳۰.۲: ثبت خطا اولین کار است (قبلاً بعد از CallMonitor و زمان‌بندی نصب می‌شد؛ کرش در همان‌ها ثبت نمی‌شد)
        installCrashHandler()
        // ۲.۳۲.۴۰ §131: گزارش خودکار مشکلات (فقط بیلد ریلیز با توکن؛ در هر پردازش؛ ارسال بعداً با WorkManager)
        try { ProblemReporter.install(this) } catch (_: Throwable) {}
        // آگاهی از تماس: هر جا میکروفون لازم شد، از قبل بداند تماسی در جریان است یا نه
        try { CallMonitor.start(this) } catch (_: Throwable) {}
        // نسخه‌ی تازه: مدل‌هایی که نسخه‌ی قبل کنار گذاشته بود دوباره امتحان می‌شوند
        try { ModelQuota.resetOnUpgrade(prefs.memKV(), BuildConfig.VERSION_CODE) } catch (_: Throwable) {}
        // ۲.۲۸: کارهای زمان‌بندی‌شده: بعد از مرگ فرایند / force-stop / به‌روزرسانی، اجرای یتیم بسته و آلارم‌ها دوباره ثبت می‌شوند
        try { ir.dastyar.agent.schedule.run.ScheduleBootstrap.onAppStart(this) } catch (_: Throwable) {}
        // 2.32.47 §146 e: mute survives a restart only when the owner chose so
        try { MicMuteControl.onAppStart(this) } catch (_: Throwable) {}
    }

    private fun device() = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})"
    private fun version() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    /** هر کرش (هر رشته) با stack trace کامل در filesDir/crashes (CrashLog) و last_crash.txt، بعد رفتار عادی اندروید */
    private fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val now = System.currentTimeMillis()
                CrashLog.record(filesDir, now, true, CrashLog.format(now, true, "thread ${t.name}", version(), device(), android.util.Log.getStackTraceString(e)))
            } catch (_: Throwable) {}
            // ۲.۳۲.۴۰ §131: همان کرش یک فایل محلی کوچک و پاک‌شده برای گزارش خودکار (بی شبکه؛ ارسال در اجرای بعدی)
            try { ProblemReporter.onCrash(t, e) } catch (_: Throwable) {}
            prev?.uncaughtException(t, e)
        }
    }

    /**
     * ۲.۳۰.۲: خطای بی‌پاسخِ یک کوروتین (AgentService/Speaker) دیگر کل اپ را نمی‌بندد: در «گزارش خطا» با برچسب «recovered»
     * و در «عیب‌یابی صدا» ثبت می‌شود (finally ها وضعیت گفت‌وگو/کار را خودشان پاک می‌کنند).
     */
    fun recordRecovered(where: String, e: Throwable) {
        try { AudioDiag.log("crash", "recovered in $where: ${e.javaClass.simpleName} ${e.message?.take(120)}") } catch (_: Throwable) {}
        try {
            val now = System.currentTimeMillis()
            CrashLog.record(filesDir, now, false, CrashLog.format(now, false, where, version(), device(), android.util.Log.getStackTraceString(e)))
        } catch (_: Throwable) {}
        Reporter.nonFatal("recovered", e)
    }

    fun lastCrash(): String? = CrashLog.list(filesDir).takeIf { it.isNotEmpty() }?.let { CrashLog.report(it) }
        ?: java.io.File(filesDir, CrashLog.LEGACY).takeIf { it.exists() }?.readText()
    fun clearCrash() { CrashLog.clear(filesDir) }

    companion object {
        lateinit var app: DastyarApp
            private set

        /** ۲.۳۰.۲: CoroutineExceptionHandler مشترک برای scopeهای بلندعمر سرویس‌ها (منطق ثبت در [recordRecovered]) */
        fun safeHandler(where: String) = kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
            try { app.recordRecovered(where, e) } catch (_: Throwable) {}
        }
    }
}
