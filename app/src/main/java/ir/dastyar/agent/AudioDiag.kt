package ir.dastyar.agent

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * گزارش «عیب‌یابی صدا»: حلقه‌ی رخدادهای ضبط/بیدارباش/نوبت (حداکثر [MAX] خط، فقط در حافظه) و وضعیت زنده.
 * هیچ صدایی ذخیره نمی‌شود؛ از متن‌ها فقط طول/خالی بودن ثبت می‌شود (متن آخرین رونویسی فقط روی صفحه دیده می‌شود، در فایل نه).
 */
object AudioDiag {
    const val MAX = 2000
    private val ring = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    // وضعیت زنده (صفحه‌ی عیب‌یابی هر ۲۰۰ میلی‌ثانیه می‌خواند)
    @Volatile var micRms = 0.0
    @Volatile var micAt = 0L
    @Volatile var micOwner = "—"
    @Volatile var micSource = "—"
    @Volatile var aecOn = false
    @Volatile var aecDelayMs = 0.0
    @Volatile var erleDb = 0.0
    @Volatile var vad = "—"
    @Volatile var lastWake = "—"
    /** فقط برای نمایش روی صفحه (در فایل گزارش نوشته نمی‌شود) */
    @Volatile var lastSttText = ""
    @Volatile var lastSttInfo = "—"

    fun mic(owner: String, rms: Double) { micOwner = owner; micRms = rms; micAt = System.currentTimeMillis() }

    fun log(tag: String, msg: String) {
        // SimpleDateFormat امن برای چند رشته نیست: داخل قفل
        synchronized(ring) {
            ring.addLast(fmt.format(Date()) + " [" + tag + "] " + DiagText.asciiNumbers(msg))
            while (ring.size > MAX) ring.removeFirst()
        }
        // ۲.۳۲.۱۸: آینه‌ی logcat فقط وقتی با adb روشن شده (آزمون شبیه‌ساز CI)؛ روی گوشی کاربر خاموش است (DiagLogcat)
        if (DiagLogcat.on()) try { android.util.Log.d(DiagLogcat.TAG, "[" + tag + "] " + DiagText.asciiNumbers(msg)) } catch (_: Throwable) {}
    }

    fun lines(): List<String> = synchronized(ring) { ring.toList() }

    fun stt(path: String, chars: Int, audioMs: Long, error: String?, text: String) {
        lastSttText = text
        lastSttInfo = if (error != null) "خطا: ${error.take(80)}" else if (chars == 0) "خالی (${audioMs}ms صدا)" else "$chars نویسه از ${audioMs}ms صدا ($path)"
        // ۲.۳۲.۶ (#۵): متن نهایی هر نوبت (۸۰ نویسه) تا لاگ بعدی نشان دهد چه شنیده شد
        log("stt", if (error != null) "error after ${audioMs}ms audio: ${error.take(120)}" else "path=$path chars=$chars audio=${audioMs}ms text=«${TurnText.clip(text)}»")
    }

    fun report(ctx: Context): String {
        val p = DastyarApp.app.prefs
        val head = buildString {
            append("Velora ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) — audio diagnostics\n")
            append("device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n")
            append("wake: enabled=${p.wakeEnabled} sensitivity=${p.wakeSensitivity} screenOff=${p.wakeScreenOff} ownAec=${p.ownAec} listenVolume=${p.playerListenVolume}%\n")
            append("platform effects: AEC=${try { android.media.audiofx.AcousticEchoCanceler.isAvailable() } catch (_: Throwable) { false }} " +
                "NS=${try { android.media.audiofx.NoiseSuppressor.isAvailable() } catch (_: Throwable) { false }}\n")
            append("now: mic=$micSource owner=$micOwner aec=$aecOn delay=${"%.1f".format(java.util.Locale.US, aecDelayMs)}ms ERLE=${"%.1f".format(java.util.Locale.US, erleDb)}dB vad=$vad lastWake=$lastWake lastStt=$lastSttInfo\n")
            // ۲.۲۷.۱: وضعیت تشخیص صدا در سرِ گزارش (چرا «speaker=OFF»)
            try {
                val vp = SpeakerVerify.decode(p.voiceprint)
                val cal = if (!vp.isEmpty) SpeakerVerify.calibrate(vp) else null
                fun f(x: Double) = "%.2f".format(java.util.Locale.US, x)
                append("security: ownerLock(speakerVerify)=${p.speakerVerify} enrolled=${!vp.isEmpty} engine=${vp.engine} v${vp.version}${if (vp.legacy) "(legacy: re-enroll)" else ""} samples=${vp.enrolled.size}+${vp.adapted.size} " +
                    "model=${SpeakerEmbedder.engineReady(ctx, vp.engine)} antiReplay=${p.antiReplay} lockStrict=${p.lockStrict}" +
                    (if (cal != null) " accept=${f(cal.accept)} reject=${f(cal.reject)} loo=${f(cal.mean)}±${f(cal.sd)}${if (SpeakerVerify.weak(vp)) " weak" else ""}" else "") +
                    (try { AgentService.instance?.security?.guest?.let { g -> " guest=${g.phase}${if (g.active()) " left=${g.remainingMs() / 1000}s" else ""}" } ?: "" } catch (_: Throwable) { "" }) + "\n")
            } catch (_: Throwable) {}
            append("player: active=${LocalPlayer.active} playing=${LocalPlayer.isPlaying()} engine=${LocalPlayer.engineName()} held=${LocalPlayer.heldForListening}\n")
            // ۲.۳۰.۲: کرش‌ها و خطاهای گرفته‌شده (CrashLog) و وضعیت سرویس دسترس‌پذیری
            try { append("accessibility: ${A11yCheck.describe(ctx)}\n") } catch (_: Throwable) {}
            try {
                val cr = CrashLog.list(ctx.filesDir)
                append("crashes: ${cr.size} (fatal ${cr.count { it.fatal }})\n")
                cr.firstOrNull()?.let { append("latest crash:\n").append(it.text.take(4000)).append("\n") }
            } catch (_: Throwable) {}
            append("----\n")
        }
        return head + lines().joinToString("\n") + "\n"
    }

    /** ذخیره در Downloads/Velora-log.txt؛ Uri قابل‌اشتراک یا null */
    fun save(ctx: Context): Uri? {
        val text = report(ctx).toByteArray()
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val cr = ctx.contentResolver
                val coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                // نسخه‌ی قبلیِ خودمان پاک شود تا «Velora-log (1).txt» ساخته نشود
                try { cr.delete(coll, "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(FILE)) } catch (_: Throwable) {}
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, FILE)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = cr.insert(coll, v) ?: throw IllegalStateException("insert")
                cr.openOutputStream(uri, "w")?.use { it.write(text) } ?: throw IllegalStateException("open")
                v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING, 0)
                cr.update(uri, v, null, null)
                return uri
            } catch (_: Throwable) {}
        } else {
            try {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                val f = File(dir, FILE)
                f.writeBytes(text)
                return FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            } catch (_: Throwable) {}
        }
        // آخرین راه: پوشه‌ی موقت خود اپ (فقط برای اشتراک)
        return try {
            val f = File(ctx.cacheDir, FILE)
            f.writeBytes(text)
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        } catch (_: Throwable) { null }
    }

    fun shareIntent(uri: Uri): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Velora audio log").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        "ارسال گزارش ولورا"
    ).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    const val FILE = "Velora-log.txt"
}


/**
 * ۲.۲۷.۱: عددهای گزارش عیب‌یابی همیشه لاتین. لاگ ۲.۲۷.۰ با زبان فارسی گوشی: ‎"%.1f".format(x)‎ بدون Locale عددها را «۸٫۹dB»،
 * «۳۳٫۳ms» می‌نوشت و گزارش با ابزار خوانده/مقایسه نمی‌شد. متن داخل «…» (رونویسی‌ها، اسم آهنگ) دست نمی‌خورد.
 */
object DiagText {
    fun asciiNumbers(s: String): String {
        if (s.none { it in '۰'..'۹' || it in '٠'..'٩' || it == '٫' }) return s
        val sb = StringBuilder(s.length)
        var quote = 0
        for ((i, c) in s.withIndex()) {
            when {
                c == '«' -> { quote++; sb.append(c) }
                c == '»' -> { if (quote > 0) quote--; sb.append(c) }
                quote > 0 -> sb.append(c)
                c in '۰'..'۹' -> sb.append('0' + (c - '۰'))
                c in '٠'..'٩' -> sb.append('0' + (c - '٠'))
                c == '٫' && i > 0 && (s[i - 1] in '۰'..'۹' || s[i - 1] in '0'..'9') -> sb.append('.')
                c == '٬' && i > 0 && (s[i - 1] in '۰'..'۹') -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}

/**
 * ۲.۳۲.۱۸: خط‌های «عیب‌یابی صدا» در logcat — فقط برای آزمون شبیه‌ساز (CI) که باید رخدادهای ضبط/بیدارباش/نوبت را بخواند.
 * پیش‌فرض خاموش (نسخه‌ی release در logcat چیزی نمی‌نویسد)؛ فقط `adb shell setprop log.tag.VeloraDiag DEBUG` روشنش می‌کند
 * (ویژگی سیستمی که فقط adb/ریشه می‌تواند بگذارد؛ اپ دیگری نه). یک نقطه‌ی تصمیم: [decide].
 */
object DiagLogcat {
    const val TAG = "VeloraDiag"
    /** هر چند وقت یک بار ویژگی دوباره خوانده شود (ms) */
    const val RECHECK_MS = 2000L
    @Volatile private var cached = false
    @Volatile private var checkedAt = Long.MIN_VALUE / 2

    /** @param loggable نتیجه‌ی Log.isLoggable(TAG, DEBUG) (سطح پیش‌فرض INFO ⇒ false) */
    fun decide(loggable: Boolean): Boolean = loggable

    /** آیا باید دوباره ویژگی خوانده شود */
    fun due(now: Long, last: Long): Boolean = now - last >= RECHECK_MS || now < last

    fun on(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (due(now, checkedAt)) {
            cached = decide(try { android.util.Log.isLoggable(TAG, android.util.Log.DEBUG) } catch (_: Throwable) { false })
            checkedAt = now
        }
        return cached
    }
}
