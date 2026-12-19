package ir.dastyar.agent

/**
 * وضعیت‌های خالص رابط کاربری (بدون اندروید، با تست واحد): گام‌های راه‌اندازی، فهرست بررسی تنظیمات،
 * کارت‌های نتیجه‌ی ابزار در گفت‌وگو و متن وضعیت گوی خانه.
 */

/** چهار گام راه‌اندازی، به همان ترتیبی که در شروع و تنظیمات نشان داده می‌شوند. */
enum class SetupStep(val title: String, val sub: String, val ok: String) {
    ACCESSIBILITY("دسترس‌پذیری", "ولورا صفحه را می‌بیند و به‌جای شما تپ و تایپ می‌کند؛ فیلد رمز هرگز خوانده نمی‌شود.", "روشن"),
    OVERLAY("نمایش روی برنامه‌ها", "گوی شناور هنگام کار و باز کردن صفحه‌ی تماس از پس‌زمینه.", "مجاز"),
    MICROPHONE("میکروفون", "برای شنیدن «ولورا» و فرمان‌های صوتی فارسی.", "مجاز"),
    GEMINI_KEY("کلید Gemini", "کلید رایگان را از aistudio.google.com/apikey بگیرید و این‌جا بچسبانید.", "وصل")
}

object SetupChecklist {
    val steps = SetupStep.values().toList()

    fun doneCount(done: Set<SetupStep>): Int = steps.count { it in done }

    /** «۳ از ۴ گام ✓» */
    fun label(done: Set<SetupStep>): String {
        val n = doneCount(done)
        return "${FaDigits.toFa(n)} از ${FaDigits.toFa(steps.size)} گام" + if (n == steps.size) " ✓" else ""
    }

    fun fraction(done: Set<SetupStep>): Float = doneCount(done).toFloat() / steps.size
}

/**
 * گام‌به‌گام شروع: گام فعلی، «ادامه» (گام بعدیِ انجام‌نشده) و «فعلاً رد شو» (گام بعدی، حتی اگر این یکی انجام نشده).
 * وقتی همه‌ی گام‌ها دیده یا انجام شد، [finished].
 */
class OnboardingFlow(start: Int = 0) {
    var index: Int = start.coerceIn(0, SetupChecklist.steps.size)
        private set
    val finished: Boolean get() = index >= SetupChecklist.steps.size
    val current: SetupStep? get() = SetupChecklist.steps.getOrNull(index)

    /** حالت هر گام برای نشانگر: انجام‌شده، فعلی، یا در انتظار */
    enum class Mark { DONE, CURRENT, PENDING }

    fun mark(step: SetupStep, done: Set<SetupStep>): Mark = when {
        step in done -> Mark.DONE
        step == current -> Mark.CURRENT
        else -> Mark.PENDING
    }

    /** اولین گام انجام‌نشده از این‌جا به بعد (گام‌های انجام‌شده خودشان رد می‌شوند). */
    fun advance(done: Set<SetupStep>) {
        index++
        while (!finished && current in done) index++
    }

    fun skip() { if (!finished) index++ }

    fun back(): Boolean { if (index == 0) return false; index--; return true }

    /** شروع از اولین گام انجام‌نشده (بازگشت از تنظیمات یا بعد از برگشتن از صفحه‌ی اجازه) */
    fun resume(done: Set<SetupStep>) {
        index = SetupChecklist.steps.indexOfFirst { it !in done }.let { if (it < 0) SetupChecklist.steps.size else it }
    }

    fun primaryLabel(done: Set<SetupStep>): String = when {
        finished -> "شروع گفت‌وگو"
        current in done -> "ادامه"
        else -> actionLabel(current!!)
    }

    companion object {
        fun actionLabel(s: SetupStep): String = when (s) {
            SetupStep.ACCESSIBILITY -> "روشن کردن دسترس‌پذیری"
            SetupStep.OVERLAY -> "اجازه‌ی نمایش روی برنامه‌ها"
            SetupStep.MICROPHONE -> "اجازه‌ی میکروفون"
            SetupStep.GEMINI_KEY -> "بررسی کلید و ادامه"
        }
    }
}

/**
 * کارت‌های «✓ انجام شد — …» زیر جواب ولورا، از گزارش اقدام‌ها (فقط نام ابزار، اپ و نتیجه؛ بدون محتوا).
 * هر اقدام موفق به اولین جواب ولورا بعد از آن نسبت داده می‌شود، به شرطی که بعد از پیام قبلی کاربر بوده باشد.
 */
object ToolCards {
    data class Entry(val time: Long, val tool: String, val pkg: String, val outcome: String)
    data class Card(val title: String, val detail: String)

    private val labels = mapOf(
        "set_alarm" to "زنگ ساعت / تایمر", "flashlight" to "چراغ‌قوه", "play_media" to "پخش آهنگ", "media_control" to "کنترل پخش",
        "open_app" to "باز کردن برنامه", "open_url" to "باز کردن لینک", "camera" to "دوربین", "place_call" to "تماس",
        "smart_call" to "تماس هوشمند", "send_message" to "آماده‌سازی پیام", "share_file" to "اشتراک فایل", "remember" to "ذخیره در حافظه",
        "forget" to "پاک کردن از حافظه", "find_file" to "پیدا کردن فایل", "global_action" to "دکمه‌ی سیستم", "type_text" to "نوشتن متن"
    )
    const val MAX_PER_REPLY = 3
    /** جواب ممکن است کمی بعد از ثبت اقدام در گفت‌وگو بیاید */
    const val SLACK_MS = 2_000L

    fun parse(log: String): List<Entry> = log.split('\n').mapNotNull { l ->
        val p = l.split('|')
        if (p.size < 5) null else p[0].toLongOrNull()?.let { Entry(it, p[1], p[2], p[4]) }
    }

    fun cardOf(e: Entry): Card? {
        if (e.outcome != "ok" && e.outcome != "verified") return null
        val title = labels[e.tool] ?: return null
        return Card(title, if (e.pkg.isBlank()) e.tool else "${e.tool} · ${e.pkg}")
    }

    /** @return نگاشت اندیس پیام ولورا → کارت‌های آن نوبت (به ترتیب زمان، بی‌تکرار) */
    fun assign(messages: List<Pair<String, Long>>, entries: List<Entry>): Map<Int, List<Card>> {
        val out = mutableMapOf<Int, List<Card>>()
        val used = BooleanArray(entries.size)
        var lastUser = Long.MIN_VALUE
        messages.forEachIndexed { i, (role, time) ->
            if (role == "user") { lastUser = time; return@forEachIndexed }
            val cards = mutableListOf<Card>()
            entries.forEachIndexed { k, e ->
                if (!used[k] && e.time > lastUser && e.time <= time + SLACK_MS) {
                    used[k] = true
                    cardOf(e)?.let { c -> if (cards.none { it.title == c.title }) cards.add(c) }
                }
            }
            if (cards.isNotEmpty()) out[i] = cards.take(MAX_PER_REPLY)
        }
        return out
    }
}

/** متن و حالت گوی صفحه‌ی خانه از وضعیت گفت‌وگوی صوتی و کار جاری. */
object HomeStatus {
    enum class Orb { AMBIENT, LISTENING, THINKING, SPEAKING, WORKING, ERROR, IDLE }
    data class View(val title: String, val hint: String, val orb: Orb, val eq: Boolean)

    /**
     * @param voice وضعیت گفت‌وگوی صوتی (listening / thinking / speaking / error / idle)
     * @param step متن قدم کار جاری (اگر کاری در حال اجراست)
     */
    fun of(voice: String, running: Boolean, step: String?, wakeOn: Boolean, wakePhrase: String, voiceText: String = ""): View = when {
        voice == "listening" -> View("گوش می‌دم…", "حرفت رو بگو؛ برای توقف روی گوی بزن", Orb.LISTENING, true)
        voice == "thinking" -> View("دارم فکر می‌کنم…", voiceText.ifBlank { "یه لحظه صبر کن" }, Orb.THINKING, false)
        voice == "speaking" -> View("دارم جواب می‌دم…", "برای توقف، روی گوی بزن", Orb.SPEAKING, true)
        voice == "error" -> View("مشکلی پیش اومد", voiceText.ifBlank { "دوباره روی گوی بزن" }, Orb.ERROR, false)
        running -> View("دارم انجامش می‌دم…", step?.ifBlank { null } ?: "یه لحظه صبر کن", Orb.WORKING, false)
        wakeOn -> View("گوش می‌دم…", "بگو: «${wakePhrase.ifBlank { "ولورا" }}»", Orb.AMBIENT, false)
        else -> View("آماده‌ام", "برای شروع، روی گوی بزن", Orb.IDLE, false)
    }
}
