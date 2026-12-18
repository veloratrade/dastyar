package ir.dastyar.agent

/**
 * گزارش اقدام‌ها بدون محتوا: فقط زمان، نام ابزار، بسته‌ی اپ، دسته‌ی ریسک و نتیجه.
 * هیچ متن تایپ‌شده، متن صفحه، برچسب المان یا پیامی ذخیره نمی‌شود. ذخیره داخل Prefs رمزگذاری‌شده است.
 * (قالب‌بندی خالص با تست واحد)
 */
object ActionLog {
    const val MAX = 300
    private val safe = Regex("[^A-Za-z0-9._-]")

    fun clean(s: String, max: Int = 60) = safe.replace(s, "").take(max)

    /** نتیجه‌ی ابزار فقط به یک دسته تبدیل می‌شود؛ خود متن نتیجه هرگز ذخیره نمی‌شود. */
    fun outcomeOf(result: String): String = when {
        result.startsWith("REJECTED") -> "rejected"
        result.startsWith("STALE") || result.contains("صفحه عوض شد") && result.startsWith("اجرا نشد") -> "stale"
        result.startsWith("رد شد") -> "refused"
        result.startsWith("خطا") || result.startsWith("NOT_") -> "error"
        result.startsWith("NEED_") -> "need_permission"
        result.startsWith("AMBIGUOUS") || result.startsWith("MULTIPLE") -> "ambiguous"
        result.contains(FinishGate.VERIFIED) -> "verified"
        else -> "ok"
    }

    fun line(timeMs: Long, tool: String, pkg: String, risk: SafetyGuard.Risk, outcome: String): String =
        listOf(timeMs.toString(), clean(tool, 30), clean(pkg), risk.name, clean(outcome, 20)).joinToString("|")

    fun append(existing: String, newLine: String): String {
        val lines = existing.split('\n').filter { it.isNotBlank() } + newLine
        return lines.takeLast(MAX).joinToString("\n")
    }
}
