package ir.dastyar.agent

/**
 * 2.32.29 — §118 GoalGate (docs/specs/policy-rules.md §118, table test Policy23229Test).
 *
 * A request is a goal, not a step (§116 said it only in the prompt). This is the code side: the goals are read from the user's own
 * words, and a successful end of the task needs evidence for every goal that was asked for — opening a page or an app is never
 * evidence for a download, a playback, a send or a save. One decision point: [decide].
 *
 *  - DOWNLOAD ⇒ a VERIFIED FileRef from download_file/await_download in this task (2.32.35 §122: the file exists, is complete and is
 *    not a web page), or — for a browser download — a file whose modification time is inside this task, seen by find_file.
 *  - PLAY     ⇒ playback verified (play_media / play_file «[تأییدشده]» — 2.32.37 §123 — or AudioManager says music is playing now).
 *    A download alone is not playback.
 *  - SEND     ⇒ an action that can send (send_message, share_file, schedule_task, or a tap/typing in the messenger); the on-screen
 *    evidence of the send itself is still FinishGate's job.
 *  - SAVE     ⇒ an action that can save (remember, schedule_task, a tap/typing, a screenshot, a new file).
 *  - OPEN_ONLY («فقط صفحه رو باز کن») ⇒ nothing more is required.
 * Negation («دانلودش نکن»، «فعلاً پخشش نکن»، «ارسال نکن») removes a goal; combined goals («دانلود کن و پخشش کن») add up.
 */
object GoalGate {
    /** 2.32.47 §146: EDIT = a video edit order; done only with a saved video that is not the source again ([EditCheck.output]) */
    /** 2.32.48 §147 e: ARTIFACT = the one general media check — a media-producing request needs a new file ([ArtifactCheck]) */
    enum class Goal { DOWNLOAD, PLAY, SEND, SAVE, OPEN_ONLY, EDIT, ARTIFACT }

    data class Goals(val wanted: Set<Goal>, val negated: Set<Goal>, val artifact: ArtifactCheck.Need? = null) {
        /** Goals a successful finish must have evidence for. OPEN_ONLY requires nothing beyond the opening. */
        val required: Set<Goal> get() = if (Goal.OPEN_ONLY in wanted) emptySet() else wanted - negated - Goal.OPEN_ONLY
    }

    val NONE = Goals(emptySet(), emptySet())

    /** Action goals (everything but OPEN_ONLY). */
    private val ACTION = setOf(Goal.DOWNLOAD, Goal.PLAY, Goal.SEND, Goal.SAVE, Goal.EDIT, Goal.ARTIFACT)

    // ───── reading the request (normalized text: TurnIntent.norm — no ZWNJ, آ ⇒ ا, punctuation ⇒ space)
    /** «و» joins two orders in one sentence («دانلودش کن و پخشش نکن»): each side keeps its own negation. */
    private val andSplit = Regex(" و ")
    private val dlTok = Regex("^(دانلود|download)(ش|شو|شون|شونو)?(کن|بکن|کنی|کنید|کنین|کنم|کنه)?$")
    private val saveTok = Regex("^(ذخیره|ذخیرش|ذخیرهش|ذخیرهاش|سیو|save)(ش|شو)?(کن|بکن|کنی|کنید|کنین|کنم)?$")
    private val sendTok = Regex("^((ب|می)?فرست(م|ی|ه|ین|ید|یم|ن|ند)?(ش|شو|شون|شونو)?|ارسال|ارسالش|ارسالشو|send|share|شیرش|شیرشو)$")
    /** The word after a goal word that makes it a past/state («فایلی که دانلود کردم»، «فایل ذخیره شده») — not an order. */
    private val pastNext = setOf("شد", "شده", "شدن", "شدند", "شدست", "شدهی", "کرده", "کردم", "کردی", "کرد", "کردیم", "کردید", "کردین", "کردن", "کردهام", "کردهای", "کردهاید")
    /** The word before «دانلود» that makes it a place, not an order («صفحه‌ی دانلود»، «لینک دانلودش»، «پوشه‌ی دانلود»). */
    private val placePrev = setOf("صفحه", "صفحهی", "لینک", "لینکه", "سایت", "دکمه", "دکمهی", "پوشه", "پوشهی", "فولدر", "بخش", "قسمت", "منو", "منوی",
        "مدیر", "تاریخچه", "لیست", "فهرست", "سرعت", "حجم", "سابقه")
    private val onlyTok = setOf("فقط", "صرفا", "only", "just")
    /** «پیام بده»، «پیامک بزن»: a send order without the verb «فرستادن». */
    private val msgNoun = setOf("پیام", "پیامک", "مسیج", "پیامی")
    private val msgVerb = setOf("بده", "بدی", "بدین", "بدید", "بزن", "بزنی", "بدم")
    /** A reminder/future note («یادم بنداز فایل رو دانلود کنم»): the goal words are the reminder's content, not this task's goals. */
    private val reminder = Regex("(یادم (بنداز|بندازی|بندازین|بیار|بیاری|باشه)|یاداوری|یادت (باشه|بمونه)|ریمایندر)")
    /** A how/why question about the goal («چطوری آهنگ دانلود کنم؟») asks for an answer, not for the action. */
    private val wh = Regex("(^| )(چطوری|چطور|چگونه|چجوری|چه جوری|چرا|کجا|کجاست|چی|چیه|چیست|ایا|how|why|what|where)( |$)")
    private val shareWords = setOf("اشتراک", "شیر", "share")

    private fun hasOrder(words: List<String>, rx: Regex, checkPlace: Boolean): Boolean = words.indices.any { i ->
        rx.matches(words[i]) && words.getOrNull(i + 1) !in pastNext && (!checkPlace || words.getOrNull(i - 1) !in placePrev)
    }

    private fun clauseGoals(c: String): Set<Goal> {
        val w = c.split(' ').filter { it.isNotBlank() }
        val out = LinkedHashSet<Goal>()
        if (hasOrder(w, dlTok, checkPlace = true)) out.add(Goal.DOWNLOAD)
        if (hasOrder(w, saveTok, checkPlace = false)) out.add(Goal.SAVE)
        if (hasOrder(w, sendTok, checkPlace = false) || w.indices.any { w[it] in msgNoun && w.getOrNull(it + 1) in msgVerb } || (w.any { it in shareWords } && w.any { it == "بذار" || it == "بزار" || it == "کن" || it == "بذارش" })) out.add(Goal.SEND)
        return out
    }

    /** PLAY is read by [TurnIntent] (one reading of play words for the whole app), kept only with a strong play word or a media noun,
     *  and never from a soft verb in a send/save clause («به اشتراک بذار»، «بذارش تو گروه»). */
    private fun clausePlay(c: String, others: Set<Goal>): TurnIntent.Read {
        val r = TurnIntent.of(c)
        val strong = TurnIntent.strongPlay(c) || TurnIntent.strongPlay(TurnIntent.positiveForm(c))
        val keep = strong || (TurnIntent.mentionsMedia(c) && others.none { it == Goal.SEND || it == Goal.SAVE })
        return if (keep) r else TurnIntent.Read(r.wanted - TurnIntent.I.PLAY, r.negated - TurnIntent.I.PLAY)
    }

    /** The goals of one request (and of the answer that continues it, when given together). */
    fun of(text: String): Goals {
        if (text.isBlank()) return NONE
        val n = TurnIntent.norm(text)
        if (reminder.containsMatchIn(n) || wh.containsMatchIn(n)) return NONE
        val wanted = LinkedHashSet<Goal>(); val neg = LinkedHashSet<Goal>()
        var openOnly = false
        for (c0 in TurnIntent.clausesOf(text)) for (c in (" $c0 ").split(andSplit).map { it.trim() }.filter { it.isNotBlank() }) {
            val negated = TurnIntent.negatedClause(c)
            val g = clauseGoals(if (negated) TurnIntent.positiveForm(c) else c)
            if (negated) neg.addAll(g) else wanted.addAll(g)
            val p = clausePlay(c, g)
            if (TurnIntent.I.PLAY in p.wanted) wanted.add(Goal.PLAY)
            if (TurnIntent.I.PLAY in p.negated) neg.add(Goal.PLAY)
            // «فقط صفحه رو باز کن»: an explicit «only» with an open order (not «فقط دانلودش کن», which is a download)
            val words = c.split(' ')
            if (!negated && g.isEmpty() && words.any { it in onlyTok } && TurnIntent.I.OPEN in TurnIntent.of(words.filterNot { dlTok.matches(it) }.joinToString(" ")).wanted) openOnly = true
        }
        // A goal both asked for and refused in one request: the refusal wins (never do what the user said not to).
        wanted.removeAll(neg)
        // OPEN_ONLY only when nothing else is asked for (a contradiction keeps the action goals, which are then checked).
        // 2.32.47 §146: a video edit order — «ذخیره» inside it is the edit's own last step, the edit itself is what is checked
        if (EditCheck.isEditRequest(text) && Goal.EDIT !in neg) {
            wanted.add(Goal.EDIT); wanted.remove(Goal.SAVE); wanted.remove(Goal.SEND)
            // 2.32.48 §147: «ویدیو» in a make/edit order is the material, not something to play («… بساز و پخشش کن» keeps PLAY)
            if (!TurnIntent.strongPlay(n)) wanted.remove(Goal.PLAY)
        }
        // 2.32.48 §147 e: make/create/edit/save a video, image or audio ⇒ a verified new file of that kind before any success wording
        val need = ArtifactCheck.need(text)
        if (need != null && Goal.SAVE !in neg && Goal.EDIT !in neg) wanted.add(Goal.ARTIFACT)
        if (openOnly && wanted.none { it in ACTION }) wanted.add(Goal.OPEN_ONLY)
        return Goals(wanted, neg, if (Goal.ARTIFACT in wanted) need else null)
    }

    /**
     * 2.32.48 §147 c: a reply that says a video was made/edited («ویدیو رو ساختم»، «کلیپ آماده شد» for a make request) needs the EDIT
     * evidence even when the request's words did not give the EDIT goal — the claim itself is checked. A refused EDIT stays refused.
     */
    fun withClaim(goals: Goals, reply: String, request: String = ""): Goals {
        if (Goal.ARTIFACT in goals.wanted || Goal.EDIT in goals.wanted || Goal.EDIT in goals.negated || Goal.OPEN_ONLY in goals.wanted) return goals
        val kind = ArtifactCheck.claimedKind(reply) ?: (if (MakeVideo.claimsMadeVideo(reply, request)) ArtifactCheck.Kind.VIDEO else null) ?: return goals
        return Goals(goals.wanted + Goal.ARTIFACT, goals.negated, ArtifactCheck.Need(kind, ArtifactCheck.Verb.MAKE))
    }

    // ───── evidence (what this task's tools actually returned)
    /** (tool, result) of this task, in order; [taskStartMs] when the task began; [playingNow] AudioManager says music plays now (null = not asked). */
    data class Evidence(val tools: List<Pair<String, String>>, val taskStartMs: Long, val playingNow: Boolean? = null)

    /** find_file lists files as «f3: «name» — 2026-12-23 14:05، 4.1MB، پوشه: Download» (FileActions.fmt, default time zone). */
    private val fileLine = Regex("f\\d+: «.*?» — (\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2})")
    /** Minute precision in the listing + clock skew: a file modified up to this long before the task start still counts. */
    const val FRESH_SLACK_MS = 60_000L

    fun freshFile(findResult: String, sinceMs: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Boolean {
        if (findResult.startsWith("NOT_FOUND") || findResult.startsWith("NEED_")) return false
        val df = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { timeZone = tz; isLenient = false }
        return fileLine.findAll(findResult).any { m ->
            val t = try { df.parse(m.groupValues[1])?.time } catch (_: Exception) { null } ?: return@any false
            t >= sinceMs - FRESH_SLACK_MS
        }
    }

    private val sendTools = setOf("send_message", "share_file", "schedule_task", "tap", "tap_xy", "long_press", "type_text")
    private val saveTools = setOf("remember", "schedule_task", "tap", "tap_xy", "long_press", "type_text")

    private fun ok(res: String) = ToolOutcome.success(res)

    /** 2.32.35 §122: download_file / await_download answer «[تأییدشده]» only for a checked file (DownloadPolicy.verify) */
    private val downloadTools = setOf("download_file", "await_download")
    /** 2.32.47 §146: the app's own look at the saved video (AgentRunner records it before a finish is judged) */
    const val EDIT_TOOL = "edit_output"

    /** A future task was registered (schedule_task «[تأییدشده]»): the goal words describe that task, which is not run now. */
    private fun scheduled(ev: Evidence) = ev.tools.any { (t, r) -> t == "schedule_task" && r.startsWith(FinishGate.VERIFIED) }

    fun satisfied(goal: Goal, ev: Evidence, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Boolean = scheduled(ev) || when (goal) {
        Goal.DOWNLOAD -> ev.tools.any { (t, r) -> (t in downloadTools && r.startsWith(FinishGate.VERIFIED)) || (t == "find_file" && freshFile(r, ev.taskStartMs, tz)) }
        Goal.PLAY -> ev.playingNow == true || ev.tools.any { (t, r) -> (t == "play_media" || t == "media_control" || t == "play_file") && r.startsWith(FinishGate.VERIFIED) && r.contains("پخش") }
        Goal.SEND -> ev.tools.any { (t, r) -> t in sendTools && ok(r) }
        Goal.SAVE -> ev.tools.any { (t, r) -> (t in saveTools && ok(r)) || (t == "global_action" && r.startsWith(FinishGate.VERIFIED) && r.contains("اسکرین")) ||
            (t == "find_file" && freshFile(r, ev.taskStartMs, tz)) }
        Goal.OPEN_ONLY -> true
        Goal.EDIT -> ev.tools.any { (t, r) -> t == EDIT_TOOL && r.startsWith(FinishGate.VERIFIED) }
        Goal.ARTIFACT -> ArtifactCheck.proven(ev.tools, null)
    }

    fun unmet(goals: Goals, ev: Evidence, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): List<Goal> =
        goals.required.filter { !satisfied(it, ev, tz) }

    data class Decision(val verdict: FinishGate.Verdict, val unmet: List<Goal>)

    /**
     * The only decision point. [claimedSuccess] the model's finish/answer says success; [rejectedBefore] how many times this task's
     * finish was already held by this gate. First miss ⇒ RETRY (the model is told what is missing), second ⇒ DOWNGRADE (honest reply).
     */
    fun decide(goals: Goals, ev: Evidence, claimedSuccess: Boolean, rejectedBefore: Int, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Decision {
        if (!claimedSuccess) return Decision(FinishGate.Verdict.ACCEPT, emptyList())
        val miss = unmet(goals, ev, tz)
        if (miss.isEmpty()) return Decision(FinishGate.Verdict.ACCEPT, emptyList())
        return Decision(if (rejectedBefore == 0) FinishGate.Verdict.RETRY else FinishGate.Verdict.DOWNGRADE, miss)
    }

    /** A text-only model answer that asks something («کدوم آهنگ؟») is a question, not a success claim. */
    fun isQuestion(text: String): Boolean = text.trim().trimEnd('.', '!', ' ', '…').let { it.endsWith("؟") || it.endsWith("?") }

    /** True when the quick route must not end on its local «done» line: a goal is still unmet after its single call. */
    fun holdsQuickReply(goals: Goals, ev: Evidence): Boolean = unmet(goals, ev).isNotEmpty()

    // ───── texts
    private fun fa(g: Goal) = when (g) { Goal.DOWNLOAD -> "دانلود"; Goal.PLAY -> "پخش"; Goal.SEND -> "ارسال"; Goal.SAVE -> "ذخیره"; Goal.OPEN_ONLY -> "باز کردن"; Goal.EDIT -> "ویرایش ویدیو"; Goal.ARTIFACT -> "فایل تازه" }

    /** What the model is told when its finish is held (first time). */
    fun feedback(goals: Goals, unmet: List<Goal>): String {
        val sb = StringBuilder("finish پذیرفته نشد: کاربر «${goals.required.joinToString(" و ") { fa(it) }}» خواسته و هنوز شاهدِ «${unmet.joinToString(" و ") { fa(it) }}» در همین کار نیست. ")
        sb.append("باز کردن صفحه یا اپ فقط یک قدم است. ")
        if (Goal.DOWNLOAD in unmet) sb.append("برای دانلود: لینک مستقیم فایل را پیدا کن و download_file بزن (IN_PROGRESS ⇒ await_download)؛ اگر فقط دکمه‌ی دانلود مرورگر هست، بزنش، تأیید کن، wait بزن و بعد find_file (kind مناسب، days=1) بزن. فقط نتیجه‌ی [تأییدشده] از download_file یا فایلی که زمانش در همین کار است دانلود حساب می‌شود. ")
        if (Goal.PLAY in unmet) sb.append("برای پخش: فایل دانلودشده یا پیداشده را با play_file و شناسه‌اش (مثل f7) پخش کن؛ آهنگ بی فایل را با play_media و اسم دقیقش. فقط نتیجه‌ی [تأییدشده] پخش حساب می‌شود. ")
        if (Goal.SEND in unmet) sb.append("برای ارسال: پیام/فایل را واقعاً بفرست (send_message/share_file یا دکمه‌ی ارسال) و نتیجه را روی صفحه ببین. ")
        if (Goal.SAVE in unmet) sb.append("برای ذخیره: دکمه‌ی ذخیره را بزن و نتیجه را ببین. ")
        if (Goal.EDIT in unmet) sb.append("برای ویرایش ویدیو: ویدیوی ذخیره‌شده‌ی تازه‌ای که با ویدیوی اصلی فرق کند دیده نشد (همان ویدیو دوباره ذخیره شده یا خروجی نیامده). برنامه‌ی edit_plan را واقعاً انجام بده (برش‌ها با set_value + Split، آهنگ، فیلتر)، بعد Export و wait تا ذخیره. اگر نمی‌شود، finish با success=false و صادقانه بگو. ")
        if (Goal.ARTIFACT in unmet) sb.append("برای ${goals.artifact?.kind?.fa ?: "فایل"}: برنامه فایل تازه‌ای از این نوع که با فایل‌های ورودی فرق کند در گوشی ندید (ARTIFACT_NEW). کار را واقعاً تا ذخیره‌ی فایل در گوشی انجام بده و wait بزن؛ اگر نمی‌شود، finish با success=false و صادقانه بگو؛ «ساختم/ذخیره شد» نگو. ")
        if (goals.negated.isNotEmpty()) sb.append("کاربر این‌ها را نخواسته، انجامشان نده: ${goals.negated.joinToString("، ") { fa(it) }}. ")
        sb.append("اگر ممکن نیست، finish با success=false و صادقانه بگو چه انجام نشد.")
        return sb.toString()
    }

    /** The honest reply when the gate holds the finish a second time — never a success claim. */
    fun honest(unmet: List<Goal>, goals: Goals, ev: Evidence, tz: java.util.TimeZone = java.util.TimeZone.getDefault(), request: String = ""): String {
        val done = goals.required.filter { it !in unmet && satisfied(it, ev, tz) }
        val opened = ev.tools.lastOrNull { (t, r) -> (t == "open_url" || t == "open_app") && r.startsWith(FinishGate.VERIFIED) }?.first
        val lead = when {
            Goal.DOWNLOAD in done -> "فایل دانلود شد"
            done.isNotEmpty() -> done.joinToString(" و ") { fa(it) } + " انجام شد"
            opened == "open_url" -> "صفحه رو باز کردم"
            opened == "open_app" -> "برنامه رو باز کردم"
            else -> null
        }
        val tail = if (Goal.DOWNLOAD in unmet) "؛ فایل تازه‌ای توی گوشی ندیدم." else "."
        if (Goal.EDIT in unmet) {
            val r = ev.tools.lastOrNull { it.first == EDIT_TOOL }?.second.orEmpty()
            // 2.32.48 §147 d: a MAKE request (or a «made it» claim) — what really happened + one question with Velora's own proposal
            if (request.isNotBlank() && (MakeVideo.isMakeRequest(request) || !EditCheck.isEditRequest(request)))
                return MakeVideo.honest(r, ev.tools.any { (t, res) -> t in MakeVideo.SAVING_TOOLS && ok(res) }, request)
            return if (r.startsWith(EditCheck.Out.SAME_AS_SOURCE.name)) EditCheck.NOT_EDITED_HONEST else EditCheck.NO_OUTPUT_HONEST
        }
        // 2.32.48 §147 e: no ARTIFACT_NEW ⇒ the success sentence is replaced (a make-video request keeps its own wording)
        if (Goal.ARTIFACT in unmet) {
            val need = goals.artifact ?: ArtifactCheck.Need(ArtifactCheck.Kind.VIDEO, ArtifactCheck.Verb.MAKE)
            val r = ev.tools.lastOrNull { it.first == ArtifactCheck.TOOL || it.first == EDIT_TOOL }?.second.orEmpty()
            if (need.kind == ArtifactCheck.Kind.VIDEO && MakeVideo.isMakeRequest(request))
                return MakeVideo.honest(r, ev.tools.any { (t, res) -> t in MakeVideo.SAVING_TOOLS && ok(res) }, request)
            return ArtifactCheck.honest(need, r)
        }
        return (lead?.let { "$it ولی " } ?: "") + unmet.joinToString(" و ") { fa(it) } + " انجام نشد" + tail
    }

    /** One line for the model's first look: which goals the app checks, and which the user refused. Empty when there is nothing to say. */
    fun note(goals: Goals): String {
        val parts = ArrayList<String>()
        if (Goal.OPEN_ONLY in goals.wanted) parts.add("کاربر فقط باز کردن خواسته؛ بعد از باز شدن finish کن و کار دیگری نکن")
        if (goals.required.isNotEmpty()) parts.add("برنامه پایان موفق را فقط با شاهدِ این هدف‌ها می‌پذیرد: " + goals.required.joinToString("، ") { g ->
            when (g) {
                Goal.DOWNLOAD -> "دانلود (نتیجه‌ی [تأییدشده] از download_file، یا فایل تازه‌ای که find_file در همین کار ببیند)"
                Goal.PLAY -> "پخش (پخش تأییدشده)"
                Goal.SEND -> "ارسال"
                Goal.SAVE -> "ذخیره"
                Goal.OPEN_ONLY -> "باز کردن"
                Goal.EDIT -> "ویرایش ویدیو (ویدیوی تازه‌ی ذخیره‌شده که همان ویدیوی اصلی نباشد؛ برنامه خودش می‌سنجد)"
                Goal.ARTIFACT -> "${goals.artifact?.kind?.fa ?: "فایل"} تازه در گوشی (ARTIFACT_NEW: فایل تازه‌ای غیر از ورودی‌ها؛ برنامه خودش می‌سنجد، بی آن «ساختم/ذخیره شد» پذیرفته نیست)"
            }
        })
        if (goals.negated.isNotEmpty()) parts.add("کاربر این‌ها را نخواسته، انجامشان نده: " + goals.negated.joinToString("، ") { fa(it) })
        return if (parts.isEmpty()) "" else "(هدف‌های درخواست §118: ${parts.joinToString("؛ ")}.)"
    }
}

/**
 * 2.32.33 — §120 StepBudget: the task's step budget, one decision point (AgentRunner used `prefs.maxSteps.coerceIn(1, 15)`, so the
 * settings slider (1–25, default 25, label «۲۵ قدم») had no effect above 15).
 *
 *  - A task with an action goal that GoalGate §118 enforces (DOWNLOAD/PLAY/SEND/SAVE) gets the user's setting, up to [SETTING_MAX] —
 *    those are the chains that need it (the download recipe alone is ≥ 9 model steps) and that §118 no longer lets end early.
 *  - Every other task keeps the old ceiling [BASE_CAP] (no cost/latency change for chat, open-an-app, settings…).
 * Loops stay bounded by the same guards as before: the ceiling itself, TriedLog («don't repeat»), FinishGate/GoalGate one retry then an
 * honest end, and the user's own setting (a lower setting always wins). Whether plain tasks should also honour > 15 is the owner's call.
 */
object StepBudget {
    /** the old MAX_TASK_STEPS — every task without an enforced action goal */
    const val BASE_CAP = 15
    /** the settings slider's top (Prefs.maxSteps coerceIn(1, 25)) — tasks with an enforced action goal */
    const val SETTING_MAX = 25

    fun of(userSetting: Int, goals: GoalGate.Goals): Int =
        userSetting.coerceIn(1, if (goals.required.isNotEmpty()) SETTING_MAX else BASE_CAP)
}
