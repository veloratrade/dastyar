package ir.dastyar.agent

/**
 * قفل صدای یک گفت‌وگو (منطق خالص، با تست واحد) — 2.16: «صدای یکدست».
 *
 * ریشه‌های پریدن صدا که در 2.15 هنوز مانده بود:
 *  1) Speaker: اگر Edge شکست می‌خورد و گوشی صدای فارسی نداشت، پشتیبانِ «گوشی» قفل نمی‌شد؛ جمله‌ی بعد دوباره Edge و
 *     جمله‌ی بعدتر گوشی ← صدا جمله‌به‌جمله بین Edge و موتور گوشی رفت‌وبرگشت می‌کرد.
 *  2) تنظیمات صدا (اسم صدا، موتور، سرعت) در هر جمله از نو خوانده می‌شد؛ هر تغییری وسط گفت‌وگو (یا مهاجرت پیش‌فرض) صدا را عوض می‌کرد.
 *  3) کار تایپی/تأییدها بیرون از «گفت‌وگو» بودند؛ قفل فقط ۳ دقیقه بود و وسط کارِ طولانی صدا برمی‌گشت.
 *
 * قانون: در یک گفت‌وگو (یا یک کار) موتور فقط می‌تواند یک‌بار «پایین‌تر» برود (live/gemini → edge → system) و هرگز برنمی‌گردد؛
 * تنظیمات صدا در شروع گفت‌وگو عکس گرفته می‌شود. بیرون از گفت‌وگو، بعد از شکست، چند دقیقه با پشتیبان می‌ماند.
 */
class VoiceLock(
    private val now: () -> Long = { System.currentTimeMillis() },
    val cooldownMs: Long = 3 * 60_000L
) {
    private var depth = 0
    var fallback: String? = null
        private set
    private var until = 0L

    val inSession get() = depth > 0

    /** شروع گفت‌وگو/کار. true یعنی اولین سطح (عکس تنظیمات باید همین الان گرفته شود). */
    @Synchronized fun begin(): Boolean {
        depth++
        if (depth > 1) return false
        // شکست همین چند دقیقه پیش: این گفت‌وگو از اول با پشتیبان می‌رود (نه وسطش)
        if (fallback != null && now() < until) until = Long.MAX_VALUE else { fallback = null; until = 0L }
        return true
    }

    /** پایان. true یعنی آخرین سطح بسته شد. */
    @Synchronized fun end(): Boolean {
        if (depth == 0) return false
        depth--
        if (depth > 0) return false
        if (fallback != null) until = now() + cooldownMs
        return true
    }

    /** موتوری که الان باید حرف بزند. */
    @Synchronized fun current(primary: String): String {
        val fb = fallback
        if (fb != null && now() < until && rank(fb) > rank(primary)) return fb
        fallback = null; until = 0L
        return primary
    }

    /** موتور [engine] شکست خورد: پشتیبانِ بعدی قفل می‌شود (وسط گفت‌وگو تا آخرش). موتور بعدی را برمی‌گرداند. */
    @Synchronized fun failed(engine: String): String? {
        val next = next(engine) ?: return null
        // هرگز به موتور بالاتر برنمی‌گردد
        if (fallback != null && rank(fallback!!) >= rank(next)) return fallback
        fallback = next
        until = if (inSession) Long.MAX_VALUE else now() + cooldownMs
        return next
    }

    @Synchronized fun reset() { fallback = null; until = 0L }

    companion object {
        fun rank(e: String) = when (e) { "live", "gemini" -> 0; "edge" -> 1; else -> 2 }
        fun next(e: String): String? = when (rank(e)) { 0 -> "edge"; 1 -> "system"; else -> null }
    }
}

/** عکس تنظیمات صدا در شروع گفت‌وگو؛ تا آخر گفت‌وگو عوض نمی‌شود. */
data class VoiceProfile(val engine: String, val ttsVoice: String, val edgeVoice: String, val language: String, val rate: Float, val ttsModel: String)

/**
 * انتخاب یک صدای ثابت از موتور TTS گوشی (منطق خالص، با تست واحد).
 * فقط صداهای آفلاین (بدون نیاز به اینترنت): صدای «شبکه‌ای» موتور گوگل بسته به اینترنت جمله‌به‌جمله با صدای آفلاین عوض می‌شود.
 * ترتیب: زبان درست ← جنسیت خواسته‌شده ← کیفیت بیشتر ← اسم (تا انتخاب همیشه یکی باشد).
 */
object SystemVoicePick {
    data class V(val name: String, val lang: String, val network: Boolean, val quality: Int, val features: Set<String> = emptySet(), val notInstalled: Boolean = false)

    fun isFemaleTag(v: V): Boolean { val f = (v.name + " " + v.features.joinToString(" ")).lowercase(); return f.contains("female") || f.contains("-f-") || Regex("(^|[^a-z])f\\d").containsMatchIn(f) }
    fun isMaleTag(v: V): Boolean { val f = (v.name + " " + v.features.joinToString(" ")).lowercase().replace("female", ""); return f.contains("male") || f.contains("-m-") || Regex("(^|[^a-z])m\\d").containsMatchIn(f) }

    fun choose(voices: List<V>, lang: String, female: Boolean): V? {
        val c = voices.filter { it.lang == lang && !it.network && !it.notInstalled }
        if (c.isEmpty()) return null
        return c.sortedWith(compareByDescending<V> { if (female) isFemaleTag(it) else isMaleTag(it) }
            .thenByDescending { it.quality }.thenBy { it.name }).first()
    }
}
