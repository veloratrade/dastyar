package ir.dastyar.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** مدل آفلاین Vosk برای تشخیص کلمه‌ی بیدارباش (یک بار دانلود می‌شود). */
object WakeModel {
    private const val FA = "vosk-model-small-fa-0.42"
    private const val EN = "vosk-model-small-en-us-0.15"

    fun isPersian(phrase: String) = phrase.any { it in '\u0600'..'\u06FF' }
    fun name(phrase: String) = if (isPersian(phrase)) FA else EN
    fun sizeMb(phrase: String) = if (isPersian(phrase)) 53 else 41

    fun dir(ctx: Context, phrase: String) = File(File(ctx.filesDir, "vosk"), name(phrase))
    fun isReady(ctx: Context, phrase: String) = File(dir(ctx, phrase), "conf/model.conf").exists() ||
        File(dir(ctx, phrase), "am").exists()

    suspend fun download(ctx: Context, phrase: String, progress: (Int) -> Unit) = downloadModel(ctx, name(phrase), progress)

    /** دانلود و باز کردن یک مدل Vosk به filesDir/vosk/[n] (۲.۲۷: مدل گوینده هم از همین راه) */
    suspend fun downloadModel(ctx: Context, n: String, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val url = "https://alphacephei.com/vosk/models/$n.zip"
        val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
        val tmp = File(ctx.cacheDir, "$n.zip")
        val base = File(ctx.filesDir, "vosk"); base.mkdirs()
        // ۲.۲۷: باز کردن در پوشه‌ی موقت و جابه‌جایی در آخر. قبلاً مستقیم در پوشه‌ی مدل باز می‌شد و isReady با اولین فایل‌ها
        // (conf/model.conf) «آماده» می‌گفت؛ قطع شدن دانلود/باز کردن وسط کار، مدل نیمه‌کاره‌ای می‌گذاشت که دیگر هیچ‌وقت دوباره دانلود نمی‌شد.
        val stage = File(base, ".stage-$n")
        try {
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw Exception("دانلود مدل ناموفق بود (${r.code})")
                val body = r.body ?: throw Exception("پاسخ خالی")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var read = 0L; var last = -1
                        while (true) {
                            val k = input.read(buf); if (k < 0) break
                            out.write(buf, 0, k); read += k
                            // اندازه‌ی نامعلوم (‎-1): پیشرفت گزارش نمی‌شود (قبلاً read*90/1 عددهای خیلی بزرگ می‌داد)
                            if (total > 0) { val p = (read * 90 / total).toInt().coerceIn(0, 90); if (p != last) { last = p; progress(p) } }
                        }
                    }
                }
            }
            stage.deleteRecursively(); stage.mkdirs()
            ZipInputStream(tmp.inputStream().buffered()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val f = File(stage, e.name)
                    // ۲.۲۷: مسیر بیرون از پوشه (zip slip): «vosk2/…» هم با startsWith(«vosk») رد نمی‌شد
                    if (!f.canonicalPath.startsWith(stage.canonicalPath + File.separator)) continue
                    if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { zin.copyTo(it) } }
                }
            }
            val unpacked = File(stage, n).takeIf { it.isDirectory } ?: stage
            val dest = File(base, n)
            dest.deleteRecursively()
            if (!unpacked.renameTo(dest)) { unpacked.copyRecursively(dest, overwrite = true) }
        } catch (e: Throwable) {
            if (e !is kotlinx.coroutines.CancellationException) Reporter.nonFatal("download.wake_model", e)
            throw e
        } finally {
            tmp.delete()
            stage.deleteRecursively()
        }
        progress(100)
    }
}
