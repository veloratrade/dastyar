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

    suspend fun download(ctx: Context, phrase: String, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val n = name(phrase)
        val url = "https://alphacephei.com/vosk/models/$n.zip"
        val http = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
        val tmp = File(ctx.cacheDir, "$n.zip")
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw Exception("دانلود مدل ناموفق بود (${r.code})")
            val body = r.body ?: throw Exception("پاسخ خالی")
            val total = body.contentLength().coerceAtLeast(1)
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L; var last = -1
                    while (true) {
                        val k = input.read(buf); if (k < 0) break
                        out.write(buf, 0, k); read += k
                        val p = (read * 90 / total).toInt()
                        if (p != last) { last = p; progress(p) }
                    }
                }
            }
        }
        val base = File(ctx.filesDir, "vosk"); base.mkdirs()
        ZipInputStream(tmp.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val f = File(base, e.name)
                if (!f.canonicalPath.startsWith(base.canonicalPath)) continue
                if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { zin.copyTo(it) } }
            }
        }
        tmp.delete()
        progress(100)
    }
}
