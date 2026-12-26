package ir.dastyar.agent

import kotlin.math.abs

/**
 * 2.32.47 §146 (docs/specs/policy-rules.md §146, table test Policy23247Test).
 *
 * Owner phone report 2026-12-25 22:34 (SM-A266B, 2.32.46): «I asked it to edit a video. It could not pick the video itself; I selected
 * it myself. The only thing it did was save the same video again.» and 22:36: Velora reacts to bystanders («صداتو نشناختم» while only
 * other people talk) + a microphone mute mode. Pure rules only (no Android types); callers: [ActionExecutor], [AgentRunner], [GoalGate],
 * [AgentService], [OwnerGate.wakeHitIgnored], [MicMuteControl].
 */

// ───────────────────────────────── §146 a–c: a video edit is done only when the edit exists

object EditCheck {
    private fun n(s: String) = FaDigits.toLatin(FaText.norm(s)).lowercase()

    private val editVerb = Regex("(ادیت|ادیتش|تدوین|تدوینش|ویرایش|ویرایشش|مونتاژ|مونتاژش|edit|cut|کات|میکس)")
    private val videoNoun = Regex("(ویدیو|ویدئو|ویدیوم|ویدئوم|فیلم|فیلمم|کلیپ|کلیپم|کلیپا|ریلز|reel|video|clip|استوری)")
    private val makeVideo = Regex("(ویدیو|ویدئو|کلیپ|ریلز|reel|video)\\S*\\s+(بساز|درست کن|بسازی|میسازی|میسازید)")
    private val question = Regex("(^| )(چطوری|چطور|چگونه|چجوری|چرا|how|why)( |$)")

    /** «این ویدیو رو ادیت کن», «کلیپامو تدوین کن», «یه ریلز بساز», «edit my video» — an order to edit a video (not a how-to question). */
    fun isEditRequest(text: String): Boolean {
        val t = n(text)
        if (t.isBlank() || question.containsMatchIn(t)) return false
        return (editVerb.containsMatchIn(t) && videoNoun.containsMatchIn(t)) || makeVideo.containsMatchIn(t) ||
            Regex("(ادیتش|تدوینش|مونتاژش) ?(کن|بکن)").containsMatchIn(t) ||
            // 2.32.48 §147 a: «یک ویدیو تبلیغاتی بساز» — the make verb anywhere, promo pieces («تیزر بساز») too
            MakeVideo.isMakeRequest(text)
    }

    // ── what a tapped control is (label = text or content description, any language the editor uses)
    private val exportRx = Regex("^(export|exporting|خروجی|خروجی گرفتن|اکسپورت|ذخیره|ذخیره ویدیو|ذخیره کن|save|save video|save to gallery|ذخیره در گالری|ساخت ویدیو|بساز)$")
    private val splitRx = Regex("(^|\\s)(split|تقسیم|برش|جدا کردن|cut|برش بزن)(\\s|$)")
    private val musicRx = Regex("(^|\\s)(audio|music|sounds?|add audio|add music|موسیقی|آهنگ|صدا|افزودن صدا|افزودن موسیقی|beat|beats)(\\s|$)")
    private val lookRx = Regex("(^|\\s)(filters?|effects?|فیلتر|فیلترها|افکت|افکت ها|افکتها|جلوه|جلوه ها)(\\s|$)")
    private val deleteRx = Regex("(^|\\s)(delete|حذف|پاک کردن|remove)(\\s|$)")
    /** 2.32.48 §147 b: the editor's text tool (headline / caption / end card) */
    private val textRx = Regex("(^|\\s)(text|add text|texts|متن|افزودن متن|نوشته|نوشتن|caption|captions|کپشن|زیرنویس|عنوان|title|titles|تایتل)(\\s|$)")
    fun isExport(label: String) = exportRx.matches(n(label).trim(' ', '.', '…'))
    fun isSplit(label: String) = splitRx.containsMatchIn(n(label))
    fun isMusic(label: String) = musicRx.containsMatchIn(n(label))
    fun isLook(label: String) = lookRx.containsMatchIn(n(label))
    fun isDelete(label: String) = deleteRx.containsMatchIn(n(label))
    fun isText(label: String) = textRx.containsMatchIn(n(label))

    /** what this task's hands did in the editor (counted by [ActionExecutor] from the controls actually tapped) */
    data class Progress(
        val plannedPieces: Int, val planSeconds: Double, val sourceSeconds: Double,
        val musicPlanned: Boolean, val splits: Int = 0, val timelineSets: Int = 0, val deletes: Int = 0,
        val musicTaps: Int = 0, val lookTaps: Int = 0, val blockedExports: Int = 0,
        /** 2.32.48 §147 b: a promo plan puts text on the video (headline + call-to-action card) */
        val textPlanned: Boolean = false, val textTaps: Int = 0,
    )

    /** «00:15», «0:15.3», «1:02», «00:03 / 00:42» on screen → seconds; «a / b» ⇒ b is the project's total */
    private val timeRx = Regex("(?<!\\d)(\\d{1,2}):(\\d{2})(?:[.,](\\d))?(?!\\d)")
    fun times(text: String): List<Double> = timeRx.findAll(FaDigits.toLatin(text)).map { m ->
        m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt() + (m.groupValues[3].toIntOrNull() ?: 0) / 10.0
    }.toList()

    /** the project's total length read from the editor's screen (null = not readable) */
    fun screenTotal(texts: List<String>): Double? {
        for (t in texts) {
            val p = Regex("(\\d{1,2}:\\d{2}(?:[.,]\\d)?)\\s*/\\s*(\\d{1,2}:\\d{2}(?:[.,]\\d)?)").find(FaDigits.toLatin(t))
            if (p != null) return times(p.groupValues[2]).firstOrNull()
        }
        return null
    }

    /** The screen shows a project whose length differs from the source material by more than [LEN_TOL_S]. */
    const val LEN_TOL_S = 0.6
    fun lengthChanged(texts: List<String>, sourceSeconds: Double): Boolean? {
        val tot = screenTotal(texts) ?: return null
        if (sourceSeconds <= 0) return null
        return abs(tot - sourceSeconds) > LEN_TOL_S
    }

    data class Gate(val ok: Boolean, val missing: List<String>, val why: String)

    /**
     * §146 b — before Export/Save: the planned edit has to exist. Cuts: a plan of ≥ 2 pieces needs ≥ 1 Split (or the screen shows a
     * project length that differs from the source: the app's own trim/auto-cut did it). Music: planned ⇒ an audio/music control was used.
     * Effects/filter are not enforced (names differ per app; the model is told). Nothing planned (no plan) ⇒ not this gate's business.
     */
    fun beforeExport(p: Progress?, screenTexts: List<String>): Gate {
        if (p == null) return Gate(true, emptyList(), "no edit plan in this task")
        val miss = ArrayList<String>()
        val changed = lengthChanged(screenTexts, p.sourceSeconds)
        val cutsOk = p.plannedPieces < 2 || p.splits >= 1 || changed == true
        if (!cutsOk) miss.add("cuts")
        if (p.musicPlanned && p.musicTaps == 0) miss.add("music")
        if (p.textPlanned && p.textTaps == 0) miss.add("text")
        val why = "pieces=${p.plannedPieces} splits=${p.splits} timeline=${p.timelineSets} deletes=${p.deletes} music=${p.musicTaps}/${if (p.musicPlanned) "planned" else "-"} " +
            "look=${p.lookTaps} text=${p.textTaps}/${if (p.textPlanned) "planned" else "-"} screenTotal=${screenTotal(screenTexts)?.let { "%.1f".format(java.util.Locale.US, it) } ?: "?"} source=${"%.1f".format(java.util.Locale.US, p.sourceSeconds)}"
        return Gate(miss.isEmpty(), miss, why)
    }

    /** after a second blocked export the model must ask the user one short question instead of looping */
    const val MAX_BLOCKED_EXPORTS = 2

    fun blockedText(g: Gate, blockedBefore: Int): String {
        val what = g.missing.joinToString("، ") { when (it) { "cuts" -> "برش‌ها (set_value kind=timeline روی هر زمان برش، بعد Split)"; "music" -> "آهنگ (دکمه‌ی Audio/Music/Sounds خود اپ)"; "text" -> "متن (دکمه‌ی Text/متن خود اپ: تیتر اول و کارت دعوت آخر)"; else -> it } }
        return if (blockedBefore + 1 >= MAX_BLOCKED_EXPORTS)
            "BLOCKED_EXPORT: هنوز ویرایشی روی پروژه دیده نمی‌شود ($what انجام نشده)؛ خروجی گرفته نشد. دوباره امتحان نکن: با ask_user یک سؤال کوتاه بپرس " +
                "(«نتونستم برش‌ها رو توی این اپ بزنم؛ همین‌طوری ذخیره کنم یا یه اپ دیگه امتحان کنم؟») و هرگز نگو ویدیو ساخته شد."
        else "BLOCKED_EXPORT: خروجی نزدم چون برنامه‌ی تدوین هنوز روی پروژه انجام نشده: $what. اول همین قدم‌ها را با دست‌ها انجام بده، بعد دوباره Export. " +
            "اگر یک قدم در این اپ ممکن نیست، با ask_user یک سؤال کوتاه بپرس. ویدیوی دست‌نخورده را ذخیره نکن."
    }

    // ── §146 c — the saved file is not the source again
    data class Media(val durationMs: Long, val size: Long, val sha256: String? = null, val name: String = "")

    enum class Out { EDITED, SAME_AS_SOURCE, NO_OUTPUT, UNKNOWN }

    /** a duration this close to a source (or the sum of the sources) is «the same length» */
    const val SAME_DUR_MS = 250L
    /** the plan asked for a length at least this far from the source ⇒ the same length means the edit is missing */
    const val PLAN_DIFF_S = 1.0

    fun output(out: Media?, sources: List<Media>, planSeconds: Double): Pair<Out, String> {
        if (out == null) return Out.NO_OUTPUT to "no new video saved since the task began"
        if (sources.isEmpty()) return Out.UNKNOWN to "no source to compare"
        sources.firstOrNull { it.sha256 != null && it.sha256 == out.sha256 }?.let { return Out.SAME_AS_SOURCE to "same bytes as the source (sha256)" }
        if (sources.any { it.size > 0 && it.size == out.size && abs(it.durationMs - out.durationMs) <= SAME_DUR_MS }) return Out.SAME_AS_SOURCE to "same size and length as the source"
        val total = sources.sumOf { it.durationMs }
        val refs = (sources.map { it.durationMs } + total).distinct()
        val sameLen = out.durationMs > 0 && refs.any { abs(it - out.durationMs) <= SAME_DUR_MS }
        val planFar = planSeconds > 0 && refs.all { abs(it / 1000.0 - planSeconds) >= PLAN_DIFF_S }
        if (sameLen && planFar) return Out.SAME_AS_SOURCE to "length ${out.durationMs} ms = the source, the plan was ${"%.1f".format(java.util.Locale.US, planSeconds)} s"
        return Out.EDITED to "new video ${out.durationMs} ms (sources ${sources.joinToString("+") { it.durationMs.toString() }} ms, plan ${"%.1f".format(java.util.Locale.US, planSeconds)} s)"
    }

    /** the finish evidence line ([GoalGate] EDIT): «[تأییدشده] …» only for [Out.EDITED] */
    fun evidence(o: Out, why: String): String = if (o == Out.EDITED) "${FinishGate.VERIFIED} ویدیوی ویرایش‌شده ذخیره شد ($why)" else "${o.name}: $why"

    const val NOT_EDITED_HONEST = "ویدیو رو ویرایش نکردم؛ فقط همون ویدیوی قبلی دوباره ذخیره شد."
    const val NO_OUTPUT_HONEST = "ویدیوی ویرایش‌شده‌ای ذخیره نشد."

    /** appended to every edit_plan answer: how the clips get in without the user, and what the app checks */
    const val IMPORT_AND_GATE = "import: کلیپ‌ها را خودت وارد کن، از کاربر نخواه انتخاب کند: share_file با همین شناسه‌ها (مثل f1,f2) و app = ویرایشگر (اسمی که کاربر گفت، وگرنه ویرایشگر نصب‌شده مثل CapCut یا InShot). " +
        "اگر اپ نپذیرفت: دکمه‌ی New project / + / Import خود اپ → در انتخابگر، تازه‌ترین ویدیو (اول فهرست، با همان طول) را بزن. " +
        "check: برنامه Export/Save را تا برش‌ها (Split) و آهنگ زده نشده‌اند نمی‌زند (BLOCKED_EXPORT) و بعد از ذخیره فایل تازه را با ویدیوی اصلی می‌سنجد؛ همان ویدیو دوباره ⇒ «ساخته شد» پذیرفته نمی‌شود."

    // ── §146 a — picking the clips without the user
    /** how far back edit_plan looks for «the newest videos» when the user named none: 3 days, then 30, then any age */
    val RECENT_DAYS = listOf(3, 30, 0)
}

// ───────────────────────────────── §146 d: bystanders get silence

object BystanderQuiet {
    /** «صدات رو نشناختم» at most once in this long, across conversations */
    const val REPEAT_GAP_MS = 90_000L

    /**
     * The turn was addressed to Velora: the wake turn itself (the name was heard in this very audio), the opening command of a
     * conversation the name or a button opened (no turn accepted yet, first command), or a transcript that starts with the wake name.
     * Every later turn of an open conversation that fails the owner check is someone else talking ⇒ silence.
     */
    fun addressed(wakeTurn: Boolean, openingTurn: Boolean, text: String, wakePhrase: String): Boolean {
        if (wakeTurn || openingTurn) return true
        val name = WakeMatcher.tokens(wakePhrase)
        val words = WakeMatcher.tokens(text)
        return name.isNotEmpty() && words.size >= name.size && words.take(name.size) == name
    }

    /** say «صدات رو درست نشناختم…» only for an addressed turn and not again within [REPEAT_GAP_MS] */
    fun mayRepeat(addressed: Boolean, nowMs: Long, lastRepeatAtMs: Long): Boolean = addressed && (lastRepeatAtMs <= 0L || nowMs - lastRepeatAtMs >= REPEAT_GAP_MS)

    /** the background-audio verdict came from the voice check: other people talking (owner track §109 / §101 probe «other …») */
    fun othersTalking(backgroundWhy: String): Boolean = backgroundWhy.trim().lowercase().startsWith("other")

    enum class Bg { SAY_AND_LISTEN, LISTEN_SILENT, CLOSE_SILENT, CLOSE }
    /** §83 background line, except when the voice check says it is other people: then no line at all (listen once more, then close quietly) */
    fun background(others: Boolean, timesThisSession: Int): Bg = when {
        others && timesThisSession <= 1 -> Bg.LISTEN_SILENT
        others -> Bg.CLOSE_SILENT
        timesThisSession <= 1 -> Bg.SAY_AND_LISTEN
        else -> Bg.CLOSE
    }

}

// ───────────────────────────────── §146 e: microphone mute mode

object MicMute {
    private fun n(s: String) = FaDigits.toLatin(FaText.norm(s)).lowercase()
    private val mic = Regex("(میکروفون|میکروفن|میکرفون|مایک|mic|microphone)")
    private val off = Regex("(خاموش|قطع|ببند|بستن|بند|mute|off)")
    private val neg = Regex("(خاموش نکن|قطع نکن|نبند|روشن)")

    /** «میکروفون رو خاموش کن», «مایکتو قطع کن», «mute the mic», «دیگه گوش نده» — a mute order (not «روشن کن», not «خاموش نکن») */
    fun isMuteCommand(text: String): Boolean {
        val t = n(text)
        if (neg.containsMatchIn(t)) return false
        if (mic.containsMatchIn(t) && off.containsMatchIn(t)) return true
        return Regex("(دیگه|دیگر|اصلا) (گوش نده|گوش نکن|نشنو)").containsMatchIn(t)
    }

    /** at process start: muted stays muted only when the owner chose «keep after restart» */
    fun onStart(muted: Boolean, keep: Boolean): Boolean = muted && keep

    /** while muted nothing opens the mic: no wake listening, no voice conversation (typing still works) */
    fun micAllowed(muted: Boolean): Boolean = !muted

    const val SHOWN_OFF = "میکروفون خاموش شد؛ دیگه گوش نمی‌دم. برای روشن کردن، از اعلان، کاشی تنظیمات سریع یا تنظیمات ولورا."
    const val SPOKEN_OFF = "میکروفون خاموش شد؛ دیگه گوش نمی‌دَم. بَرایِ روشَن کَردَن، از اِعلان یا کاشیِ تَنظیماتِ سَریع."
    const val REFUSED = "میکروفون ولورا خاموش است؛ از اعلان، کاشی تنظیمات سریع یا تنظیمات روشنش کن، یا تایپ کن."
    const val NOTIF_TITLE = "میکروفون ولورا خاموش است"
    const val NOTIF_TEXT = "ولورا اصلاً گوش نمی‌دهد"
    const val ACTION_ON = "روشن کردن میکروفون"
    const val ACTION_OFF = "خاموش کردن میکروفون"
}
