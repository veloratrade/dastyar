package ir.dastyar.agent

/**
 * ۲.۳۲.۱۹ — درستی پیش از سرعت (صاحب پروژه، ۲۰۲۶-۱۲-۲۲: «تأخیر مهم نیست، صبر می‌کنم؛ نسخه‌ی بی‌خطا مهم است»).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §100). منطق خالص با تست جدولی `Policy23219Test`.
 */

// ───────────────────────────────── §100 the cloud transcript is the turn's text; live/on-device text is only a fallback

/**
 * run 50882550865 API 30 (eos): برای کلیپ «ساعت چنده؟» رونویسی زنده‌ی نهایی «تا چندی» بود؛ §95 (LiveFirst) آن را «نهایی و امن» دانست
 * (بی عدد/اسم/لاتین)، همان را متن نوبت کرد و رونویسی ابری را لغو کرد ⇒ جواب به جمله‌ای که گفته نشده بود. صدا کامل بود (voiced 1020ms).
 *
 * قانون (یک نقطه‌ی تصمیم، [decide]): رونویسی ابری هرگز به خاطر متن دیگری (متن زنده، تشخیص روی گوشی) لغو نمی‌شود؛ تا تمام شدنش صبر
 * می‌شود. ابری موفق شد ⇒ متن ابری متن نوبت است (اگر با متن زنده فرق داشت هم ابری؛ خالی هم یعنی «چیزی شنیده نشد»).
 * فقط اگر ابری شکست خورد، متن جایگزین (اول زنده، بعد روی گوشی) پذیرفته می‌شود به شرط: نهایی، بیرون از نوبت تأیید اسم، صدای ناآلوده،
 * بی حرف لاتین، بی اسم/عدد/دستور دقیق (همان مرزهای §95) و نه کوتاه (≥ [MIN_WORDS] کلمه بعد از حذف اسم). فقط‌اسم همان «بله؟» است
 * (چیزی اجرا نمی‌شود). در غیر این صورت هیچ متنی ⇒ مسیر خطای رونویسی (صادقانه «نشنیدم»؛ §18).
 */
object CloudWins {
    enum class D { WAIT_CLOUD, USE_CLOUD, USE_LIVE, USE_ON_DEVICE, NONE }

    /** متن جایگزین: [final] برای متن زنده یعنی نتیجه‌ی نهایی بعد از پایان صدا؛ [confident] برای روی گوشی همان SttPolicy.acceptOnDevice */
    data class Alt(val text: String?, val final: Boolean, val confident: Boolean = true)

    /** «ساعت چنده؟» دو کلمه است؛ متن جایگزینِ دو کلمه‌ای بی تأیید ابری پذیرفته نمی‌شود (همان خطای «تا چندی») */
    const val MIN_WORDS = 3

    private val space = Regex("\\s+")

    fun words(t: String): Int = t.trim().split(space).count { it.any(Char::isLetterOrDigit) }

    fun decide(
        cloudDone: Boolean, cloudOk: Boolean, cloudText: String?,
        live: Alt?, onDevice: Alt?,
        verifyWake: Boolean, contaminated: Boolean, wake: String = "",
    ): Pair<D, String> {
        if (!cloudDone) return D.WAIT_CLOUD to "cloud transcription still running; never cancelled for another text"
        if (cloudOk) {
            val c = cloudText?.trim().orEmpty()
            val l = live?.text?.trim().orEmpty()
            return D.USE_CLOUD to when {
                c.isBlank() -> "cloud heard nothing"
                l.isBlank() -> "cloud"
                same(c, l) -> "cloud = live"
                else -> "cloud differs from live → cloud wins"
            }
        }
        val lw = altOk(live, verifyWake, contaminated, wake)
        if (lw == null) return D.USE_LIVE to "cloud failed → final safe live text"
        val ow = altOk(onDevice, verifyWake, contaminated, wake)
        if (ow == null) return D.USE_ON_DEVICE to "cloud failed → safe on-device text"
        return D.NONE to "cloud failed; live: $lw; on-device: $ow"
    }

    /** null = قابل قبول؛ در غیر این صورت دلیل رد */
    private fun altOk(a: Alt?, verifyWake: Boolean, contaminated: Boolean, wake: String): String? {
        if (a == null) return "none"
        if (!a.confident) return "low confidence"
        val (d, why) = LiveFirst.decide(a.text, a.final, verifyWake, contaminated, wake)
        if (d != LiveFirst.D.USE_LIVE) return why
        if (why == "name only") return null
        val t = a.text?.trim().orEmpty()
        val body = if (wake.isBlank()) t else try { NameOnly.stripAll(t, wake).trim() } catch (_: Throwable) { t }
        return if (words(body) < MIN_WORDS) "short (${words(body)} words) without a cloud transcript" else null
    }

    private fun same(a: String, b: String): Boolean {
        fun n(s: String) = VoiceText.normFa(s).filter { it.isLetterOrDigit() }
        return n(a) == n(b)
    }
}
