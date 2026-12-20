package ir.dastyar.agent

import java.io.File

/**
 * ۲.۳۰.۲: گزارش خطاهای برنامه روی خود گوشی (منطق فایل، با تست CrashLogTest).
 *  - هر کرش (رشته‌ی اصلی یا هر رشته) یک فایل `crashes/crash-<ms>.txt` با نسخه، دستگاه، رشته و stack trace کامل؛ ۵ تای آخر نگه داشته می‌شود.
 *  - خطاهایی که بی بسته شدن اپ گرفته شدند (CoroutineExceptionHandler) با برچسب «recovered» در همان‌جا.
 *  - «عیب‌یابی صدا» آخرین‌ها را نشان می‌دهد و «کپی/ارسال گزارش خطا» دارد؛ گزارش صدا هم بخش crashes دارد.
 * `last_crash.txt` (تنظیمات › درباره › گزارش خطا) هم مثل قبل نوشته می‌شود.
 */
object CrashLog {
    const val DIR = "crashes"
    const val KEEP = 5
    const val LEGACY = "last_crash.txt"

    data class Entry(val at: Long, val fatal: Boolean, val text: String)

    fun format(at: Long, fatal: Boolean, where: String, version: String, device: String, stack: String): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(at)) +
            " ${if (fatal) "CRASH" else "recovered"} [$where]\nVelora $version · $device\n" + stack.take(12_000)

    fun record(filesDir: File, at: Long, fatal: Boolean, text: String) {
        try {
            val d = File(filesDir, DIR).apply { mkdirs() }
            File(d, "crash-$at-${if (fatal) "f" else "r"}.txt").writeText(text)
            d.listFiles { f -> f.name.startsWith("crash-") }?.sortedByDescending { it.name }?.drop(KEEP)?.forEach { it.delete() }
            if (fatal) File(filesDir, LEGACY).writeText(text)
        } catch (_: Throwable) {}
    }

    fun list(filesDir: File): List<Entry> = try {
        File(filesDir, DIR).listFiles { f -> f.name.startsWith("crash-") }.orEmpty()
            .mapNotNull { f ->
                val parts = f.name.removePrefix("crash-").removeSuffix(".txt").split('-')
                val at = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                Entry(at, parts.getOrNull(1) != "r", try { f.readText() } catch (_: Throwable) { "" })
            }
            .sortedByDescending { it.at }
    } catch (_: Throwable) { emptyList() }

    fun clear(filesDir: File) {
        try { File(filesDir, DIR).deleteRecursively(); File(filesDir, LEGACY).delete() } catch (_: Throwable) {}
    }

    /** متن کامل برای کپی/ارسال (جدیدترین اول) */
    fun report(entries: List<Entry>): String =
        if (entries.isEmpty()) "No crashes recorded." else entries.joinToString("\n\n──────────\n\n") { it.text }

    /** یک خط خلاصه برای «عیب‌یابی صدا»: نوع خطا و اولین خط کد خود ولورا */
    fun summary(e: Entry): String {
        val lines = e.text.lines()
        val ex = lines.firstOrNull { it.contains("Exception") || it.contains("Error") }?.trim()?.take(140) ?: lines.getOrNull(2)?.take(140) ?: ""
        val at = lines.firstOrNull { it.trim().startsWith("at ir.dastyar") }?.trim()?.removePrefix("at ")?.take(120)
        return ex + (at?.let { "\n← $it" } ?: "")
    }
}
