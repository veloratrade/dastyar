package ir.dastyar.agent

/**
 * قفل صدای یک گفت‌وگو (منطق خالص، با تست واحد).
 *
 * هدف: صدا در طول یک گفت‌وگو یکدست بماند؛ موتور گفتار جمله‌به‌جمله عوض نشود و تغییر تنظیمات وسط گفت‌وگو اثر نگذارد.
 *
 * قانون: در یک گفت‌وگو (یا یک کار) موتور فقط می‌تواند یک‌بار «پایین‌تر» برود (live → system) و هرگز برنمی‌گردد؛
 * تنظیمات صدا در شروع گفت‌وگو عکس گرفته می‌شود. بیرون از گفت‌وگو، بعد از شکست، چند دقیقه با پشتیبان می‌ماند.
 *
 * موتور اصلی Gemini Live است (با همان اسم صدای انتخابی کاربر). اگر Live در دسترس نباشد، فقط همان گفت‌وگو با صدای آفلاین گوشی
 * ادامه می‌یابد و گفت‌وگوی بعدی دوباره از Live شروع می‌شود.
 */
class VoiceLock(
    private val now: () -> Long = { System.currentTimeMillis() },
    val cooldownMs: Long = 3 * 60_000L
) {
    private var depth = 0
    var fallback: String? = null
        private set
    private var until = 0L
    /**
     * ۲.۲۷.۱: شکست «سخت» Live (403/401، نبودِ اینترنت/DNS) تا این زمان: گفت‌وگوی تازه هم مستقیم با صدای گوشی شروع می‌شود.
     * لاگ ۲.۲۷.۰ (۱۶:۴۷:۲۵ تا ۱۶:۴۸:۲۵): «voice locked to system (for 3 min)» ولی هر گفت‌وگوی تازه (۹ ثانیه بعد) قفل را پاک کرد و
     * دوباره ۶ تلاشِ 403 (~۵ ثانیه سکوت پیش از هر جواب) — چهار بار در یک دقیقه. شکست «کند» (setup timeout) همان رفتار قبلی را دارد.
     */
    private var hardUntil = 0L

    val inSession get() = depth > 0
    /** قفلِ شکستِ سخت هنوز برقرار است؟ (برای لاگ) */
    val hardLocked: Boolean @Synchronized get() = now() < hardUntil

    /** شروع گفت‌وگو/کار. true یعنی اولین سطح (عکس تنظیمات باید همین الان گرفته شود). */
    @Synchronized fun begin(): Boolean {
        depth++
        if (depth > 1) return false
        // هر گفت‌وگوی تازه دوباره با Live شروع می‌شود (صدای گوشی فقط آخرین چاره‌ی همان گفت‌وگو بود)،
        // مگر Live همین تازگی «سخت» شکست خورده باشد (403/بی‌اینترنت): تلاش دوباره تا [hardUntil] فقط سکوت اضافه است
        if (now() < hardUntil && fallback != null) { until = Long.MAX_VALUE; return true }
        fallback = null; until = 0L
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
    @Synchronized fun failed(engine: String, hardMs: Long = 0L): String? {
        val next = next(engine) ?: return null
        if (hardMs > 0) hardUntil = maxOf(hardUntil, now() + hardMs)
        // هرگز به موتور بالاتر برنمی‌گردد
        if (fallback != null && rank(fallback!!) >= rank(next)) return fallback
        fallback = next
        until = if (inSession) Long.MAX_VALUE else now() + cooldownMs
        return next
    }

    @Synchronized fun reset() { fallback = null; until = 0L; hardUntil = 0L }

    companion object {
        /** ۲.۲۷.۱: مدت قفل بعد از شکست سخت Live (کوتاه، تا روشن کردن VPN/اینترنت زود اثر کند) */
        const val HARD_FAIL_MS = 60_000L
        fun rank(e: String) = if (e == "live") 0 else 1
        fun next(e: String): String? = if (rank(e) == 0) "system" else null
        /** موتور گفتار: همیشه Live؛ «gemini» (Gemini TTS) و «edge» (حذف‌شده) و هر مقدار قدیمی به Live منتقل می‌شود. */
        fun speechEngine(@Suppress("UNUSED_PARAMETER") stored: String?): String = "live"
    }
}

/** عکس تنظیمات صدا در شروع گفت‌وگو؛ تا آخر گفت‌وگو عوض نمی‌شود. */
data class VoiceProfile(val engine: String, val ttsVoice: String, val language: String, val rate: Float)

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
