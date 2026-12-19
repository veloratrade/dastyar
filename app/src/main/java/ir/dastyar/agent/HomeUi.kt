package ir.dastyar.agent

/**
 * منطق خالص صفحه‌ی خانه‌ی 2.21 (بدون اندروید، با تست واحد):
 *  - [Suggestions]: چیپ‌های پیشنهاد بر اساس ساعت روز و کارهای اخیر کاربر،
 *  - [TaskBoard]: کارت‌های اقدام قدم‌به‌قدم (در حال اجرا، منتظر تأیید، تمام‌شده)،
 *  - [TimeAgo]: «۲ دقیقه پیش» با ارقام فارسی.
 */
enum class TaskKind { ALARM, MUSIC, MESSAGE, CALL, WIFI, APP, CAMERA, FILE, LIGHT, TASK }

object Suggestions {
    data class Chip(val kind: TaskKind, val label: String, val request: String)

    const val MAX = 4
    private const val MAX_RECENT = 2
    private const val LABEL_MAX = 24

    private val alarm = Chip(TaskKind.ALARM, "زنگ صبح فردا", "فردا ساعت هفت صبح زنگ بذار")
    private val music = Chip(TaskKind.MUSIC, "یه آهنگ آروم", "یه آهنگ آروم از آهنگ‌های گوشی پخش کن")
    private val telegram = Chip(TaskKind.MESSAGE, "پیام‌های تازه‌ی تلگرام", "آخرین پیام تلگرامم رو بخون")
    private val wifi = Chip(TaskKind.WIFI, "خاموش کردن وای‌فای", "وای‌فای رو خاموش کن")
    private val timer = Chip(TaskKind.ALARM, "تایمر ده دقیقه", "یه تایمر ده دقیقه‌ای بذار")

    /** صبح (۵ تا ۱۱): زنگ؛ عصر و شب (۱۸ تا ۴): موزیک؛ ظهر و بعدازظهر: پیام‌ها. */
    fun timeChip(hour: Int): Chip = when (((hour % 24) + 24) % 24) {
        in 5..11 -> alarm
        in 12..17 -> telegram
        else -> music
    }

    private fun n(s: String) = FaText.norm(s).trim().trimEnd('.', '!', '؟', '?', '،')

    private val skip = Regex("^(سلام|درود|خوبی|چطوری|مرسی|ممنون|خداحافظ|بای|شب بخیر|صبح بخیر|باشه|اوکی|آره|اره|نه|بله|hi|hello|thanks)( |$)")

    /** دسته‌ی یک درخواست (برای آیکون چیپ و کارت). */
    fun kindOf(text: String): TaskKind {
        val t = n(text).lowercase()
        return when {
            Regex("آلارم|الارم|زنگ (بذار|بزار|صبح)|ساعت ?زنگ|بیدارم کن|تایمر|کوک").containsMatchIn(t) -> TaskKind.ALARM
            Regex("زنگ بزن|تماس|call").containsMatchIn(t) -> TaskKind.CALL
            Regex("آهنگ|اهنگ|موزیک|موسیقی|پخش|music|play").containsMatchIn(t) -> TaskKind.MUSIC
            Regex("پیام|پیامک|بفرست|تلگرام|واتساپ|ایتا|روبیکا|بله|message").containsMatchIn(t) -> TaskKind.MESSAGE
            Regex("وای ?فای|wifi|بلوتوث|اینترنت").containsMatchIn(t) -> TaskKind.WIFI
            Regex("چراغ ?قوه|فلش").containsMatchIn(t) -> TaskKind.LIGHT
            Regex("عکس|دوربین|فیلم بگیر").containsMatchIn(t) -> TaskKind.CAMERA
            Regex("فایل|pdf").containsMatchIn(t) -> TaskKind.FILE
            Regex("باز کن|اجرا کن|open").containsMatchIn(t) -> TaskKind.APP
            else -> TaskKind.TASK
        }
    }

    fun shorten(s: String, max: Int = LABEL_MAX): String {
        val t = s.trim().trimEnd('.', '!', '؟', '?', '،')
        return if (t.length <= max) t else t.take(max - 1).trimEnd() + "…"
    }

    /** درخواست‌های اخیر کاربر که ارزش تکرار دارند (تازه‌ترین اول، بی‌تکرار). */
    fun recentActions(userRequests: List<String>, max: Int = MAX_RECENT): List<Chip> {
        val out = ArrayList<Chip>()
        val seen = HashSet<String>()
        for (r in userRequests.asReversed()) {
            val t = r.trim()
            val key = n(t)
            if (t.length !in 4..60 || key.isEmpty() || skip.containsMatchIn(key) || !seen.add(key)) continue
            val k = kindOf(t)
            if (k == TaskKind.TASK && t.split(Regex("\\s+")).size > 8) continue   // گپ و سؤال‌های بلند، نه کار
            if (t.endsWith("؟") || t.endsWith("?")) continue
            out.add(Chip(k, shorten(t), t))
            if (out.size >= max) break
        }
        return out
    }

    /** ۴ چیپ: چیپ ساعت روز، دو کار اخیر، و پیش‌فرض‌ها برای پر کردن. */
    fun pick(hour: Int, userRequests: List<String>, max: Int = MAX): List<Chip> {
        val out = ArrayList<Chip>()
        fun add(c: Chip) { if (out.size < max && out.none { n(it.request) == n(c.request) || it.label == c.label }) out.add(c) }
        add(timeChip(hour))
        recentActions(userRequests).forEach { add(it) }
        listOf(music, alarm, telegram, wifi, timer).forEach { add(it) }
        return out
    }
}

object TimeAgo {
    fun fa(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 45 -> "همین الان"
            s < 3600 -> "${FaDigits.toFa(((s + 30) / 60).toInt().coerceAtLeast(1))} دقیقه پیش"
            s < 86_400 -> "${FaDigits.toFa((s / 3600).toInt())} ساعت پیش"
            else -> "${FaDigits.toFa((s / 86_400).toInt())} روز پیش"
        }
    }
}

/**
 * کارت‌های اقدام: هر درخواست یک کارت با فهرست قدم‌ها (✓ انجام‌شده / در حال اجرا / در انتظار / ناموفق) و نوار پیشرفت.
 * قدم‌ها از توضیح کوتاه هر اقدام (onStep) و نتیجه‌ی ابزار (onAction) ساخته می‌شوند؛ تیک‌های «در حال فکر کردن…» قدم نیستند.
 */
class TaskBoard(private val keepDone: Int = 3) {
    enum class StepState { DONE, RUNNING, PENDING, FAILED }
    data class Step(val label: String, val state: StepState)
    data class Card(
        val id: Long, val request: String, val kind: TaskKind, val title: String, val app: String,
        val steps: List<Step>, val thinking: Boolean, val done: Boolean, val success: Boolean, val finishedAt: Long
    )

    var active: Card? = null
        private set
    private val doneCards = ArrayList<Card>()
    val finished: List<Card> get() = doneCards.toList()
    private var seq = 0L

    companion object {
        const val MAX_STEPS = 6
        const val WAITING_CONFIRM = "منتظر تأیید تو"
        private val toolKinds = mapOf(
            "set_alarm" to TaskKind.ALARM, "play_media" to TaskKind.MUSIC, "media_control" to TaskKind.MUSIC,
            "send_message" to TaskKind.MESSAGE, "place_call" to TaskKind.CALL, "smart_call" to TaskKind.CALL,
            "open_app" to TaskKind.APP, "camera" to TaskKind.CAMERA, "share_file" to TaskKind.FILE, "find_file" to TaskKind.FILE,
            "flashlight" to TaskKind.LIGHT
        )
        private val kindTitles = mapOf(
            TaskKind.ALARM to "تنظیم زنگ", TaskKind.MUSIC to "پخش آهنگ", TaskKind.MESSAGE to "فرستادن پیام", TaskKind.CALL to "تماس",
            TaskKind.CAMERA to "دوربین", TaskKind.FILE to "فایل", TaskKind.LIGHT to "چراغ‌قوه", TaskKind.WIFI to "وای‌فای"
        )

        /** «در حال فکر کردن… ۳ ثانیه» و «اینترنت کند است…» قدم واقعی نیستند. */
        fun isTick(label: String): Boolean = label.isBlank() || label.startsWith("در حال فکر") || label.startsWith("اینترنت کند") || label.startsWith("دارم فکر")

        fun isFailure(result: String): Boolean = result.startsWith("خطا") || result.startsWith("رد") || result.startsWith("NOT_") ||
            result.startsWith("REJECTED") || result.startsWith("STALE") || result.startsWith("اجرا نشد")

        fun titleFor(kind: TaskKind, request: String): String = kindTitles[kind] ?: Suggestions.shorten(request, 30).ifBlank { "انجام کار" }
    }

    fun start(request: String, now: Long = 0L) {
        active?.let { finishInto(it, success = false, now = now) }
        val k = Suggestions.kindOf(request)
        active = Card(++seq, request, k, titleFor(k, request), "", emptyList(), thinking = true, done = false, success = false, finishedAt = 0L)
    }

    private fun update(f: (Card) -> Card) { active?.let { active = f(it) } }

    /** توضیح قدم بعدی (قبل از اجرای اقدام). */
    fun step(label: String) {
        if (active == null) return
        if (isTick(label)) { update { it.copy(thinking = it.steps.none { s -> s.state == StepState.RUNNING }) }; return }
        update { c ->
            val last = c.steps.lastOrNull()
            if (last != null && last.label == label && last.state == StepState.RUNNING) c
            else c.copy(steps = (c.steps.filter { it.state != StepState.PENDING } + Step(label, StepState.RUNNING)).takeLast(MAX_STEPS), thinking = false)
        }
    }

    /** نتیجه‌ی یک ابزار: قدم در حال اجرا ✓ یا ✗ می‌شود؛ نوع کارت از اولین ابزار معنادار. */
    fun action(tool: String, label: String, result: String, appLabel: String = "") {
        if (active == null || tool == "say") return
        val ok = !isFailure(result)
        update { c ->
            val idx = c.steps.indexOfLast { it.state == StepState.RUNNING }
            val steps = if (idx >= 0) c.steps.toMutableList().also { it[idx] = Step(it[idx].label, if (ok) StepState.DONE else StepState.FAILED) }
                else if (label.isNotBlank() && !isTick(label)) (c.steps + Step(label, if (ok) StepState.DONE else StepState.FAILED)).takeLast(MAX_STEPS)
                else c.steps
            val tk = toolKinds[tool]
            val kind = if (c.kind == TaskKind.TASK && tk != null) tk else c.kind
            c.copy(steps = steps, kind = kind, title = if (kind != c.kind) titleFor(kind, c.request) else c.title,
                app = appLabel.ifBlank { c.app }, thinking = false)
        }
    }

    /** تأیید در انتظار: قدم «منتظر تأیید تو». */
    fun waitingConfirm(on: Boolean) {
        update { c ->
            val rest = c.steps.filter { !(it.state == StepState.PENDING && it.label == WAITING_CONFIRM) }
            c.copy(steps = if (on) (rest + Step(WAITING_CONFIRM, StepState.PENDING)).takeLast(MAX_STEPS) else rest)
        }
    }

    fun finish(success: Boolean, now: Long) { active?.let { finishInto(it, success, now) }; active = null }

    private fun finishInto(c: Card, success: Boolean, now: Long) {
        val steps = c.steps.map { if (it.state == StepState.RUNNING || it.state == StepState.PENDING) Step(it.label, if (success) StepState.DONE else StepState.FAILED) else it }
        doneCards.add(0, c.copy(steps = steps, done = true, success = success, thinking = false, finishedAt = now))
        while (doneCards.size > keepDone) doneCards.removeAt(doneCards.lastIndex)
    }

    fun clearFinished() = doneCards.clear()

    /** پیشرفت تقریبی ۰..۱: قدم‌های انجام‌شده نسبت به انجام‌شده + یک قدم پیش رو. */
    fun progress(c: Card): Float {
        if (c.done) return 1f
        val done = c.steps.count { it.state == StepState.DONE || it.state == StepState.FAILED }
        val open = c.steps.count { it.state == StepState.RUNNING || it.state == StepState.PENDING }
        val f = (done + 0.5f * open) / (done + open + 1f)
        return f.coerceIn(0.08f, 0.92f)
    }

    /** «سه قدم، تا این‌جا دو تا» برای سرصفحه‌ی گوی کوچک. */
    fun subtitle(c: Card): String {
        val done = c.steps.count { it.state == StepState.DONE }
        return when {
            c.steps.isEmpty() -> "یه لحظه…"
            done == 0 -> "قدم اول"
            else -> "${FaDigits.toFa(done)} قدم انجام شد"
        }
    }
}
