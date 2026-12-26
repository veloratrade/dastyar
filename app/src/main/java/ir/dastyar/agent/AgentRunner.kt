package ir.dastyar.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * حلقه‌ی ایجنت: درخواست ← فهرست المان‌ها (+ اسکرین‌شات در صورت نیاز) ← Gemini ← یک اقدام ← تکرار.
 * برای سرعت: فکرِ کم، اسکرین‌شات فقط وقتی لازم است، و تاریخچه‌ی کوتاه.
 */
class AgentRunner(private val service: AgentService, private val prefs: Prefs) {

    private val gemini = GeminiClient(prefs)
    /** جمله‌ای که در همین کار با say گفته شده، با finish/ask_user دوباره گفته نمی‌شود (SpeechDedupe.kt) */
    private val spoken = SpeechDedupe()
    private var pending: JSONArray? = null
    private var pendingCall: FunctionCall? = null
    private var pendingAt = 0L
    /** تعداد پیام‌های «تاریخچه + درخواست» اول contents که trimmed() هرگز نمی‌بُرد */
    private var pendingHead = 1
    /** کارهای پس‌زمینه‌ی حافظه (استخراج واقعیت‌ها، خلاصه) */
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob())
    /** «یه لحظه…» در مسیر کار بی‌معطلی (صدای آماده‌ی محلی، Speaker.speakAck)، نه بعد از ۱ ثانیه انتظار مدل */
    // ۲.۲۵.۱: مهلت ack باید ≤ تأخیر قدم اول باشد؛ با ۲۰۰ در برابر ۱۰۰ «یه لحظه…» در قدم اول هرگز گفته نمی‌شد
    private val narrator = WorkNarrator(ackAfterMs = AckTiming.FIRST_STEP_DELAY_MS)

    /** اگر درخواست فقط «باز کردن یک برنامه» است، اسم برنامه را برمی‌گرداند. */
    private fun openAppTarget(req: String): String? {
        val t = req.trim().trimEnd('.', '!', '؟', '?').replace("\u200c", " ")
        val patterns = listOf(
            Regex("^(?:لطفا\\s+)?(?:برنامه(?:ی)?|اپ(?:لیکیشن)?|اپلیکیشن)?\\s*(.{2,30}?)\\s*(?:رو|را|و)?\\s*(?:باز|اجرا)\\s*(?:کن|بکن|کن ببینم)$"),
            Regex("^(?:برو|بریم)\\s+(?:تو|توی|داخل)\\s+(?:برنامه(?:ی)?\\s+|اپ\\s+)?(.{2,30})$"),
            Regex("^(?:open|launch|start)\\s+(.{2,30})$", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(t) ?: continue
            val name = m.groupValues[1].trim()
            if (name.split(Regex("\\s+")).size <= 3 && !name.contains("و ") ) return name
        }
        return null
    }

    /** آخرین باری که ایجنت روی گوشی کاری کرد (تپ، تایپ، باز کردن اپ…). برای فهمیدن این‌که «کافیه/تموم کن» به یک کار در جریان مربوط است. */
    @Volatile var lastPhoneActionAt = 0L
        private set

    /** دستیار سؤالی پرسیده (ask_user) و منتظر جواب است؟ */
    val hasPendingQuestion: Boolean get() = (pending != null && pendingCall != null && System.currentTimeMillis() - pendingAt < PENDING_MS) || localPickValid() || localMissingValid() || songOfferValid() || schedPendingValid() || taskPendingValid() ||
        (bodyAsk?.let { System.currentTimeMillis() - it.third < 120_000L } == true)

    /** ۲.۲۵.۱: «کدوم یوسف؟» محلی (بی‌مدل): جواب نوبت بعد همین‌جا انتخاب می‌شود */
    private data class LocalPick(val call: CallIntent.Call, val rows: List<ContactChoice.Row>, val request: String, val at: Long)
    private var localPick: LocalPick? = null
    /** ۲.۳۲.۱۳ §38: «… رو توی مخاطب‌ها پیدا نکردم؛ به چه اسمی سیو شده؟» محلی پرسیده شد؛ جواب همان تماس را دوباره می‌زند */
    private data class LocalMissing(val call: CallIntent.Call, val request: String, val at: Long)
    private var localMissing: LocalMissing? = null
    private fun localMissingValid() = localMissing?.let { System.currentTimeMillis() - it.at < QuestionApproval.CALL_APPROVAL_MS } == true
    private fun localPickValid() = localPick?.let { System.currentTimeMillis() - it.at < QuestionApproval.CALL_APPROVAL_MS } == true
    /** ۲.۲۵.۲: «این آهنگ روی گوشیت نیست؛ از یوتیوب موزیک پخشش کنم؟» محلی؛ جواب نوبت بعد همین‌جا */
    private var songOffer: SongOffer.Offer? = null
    private fun songOfferValid() = songOffer?.let { System.currentTimeMillis() - it.at < SongOffer.WAIT_MS } == true
    /** ۲.۲۸: تماسِ زمان‌دار منتظر جواب یک سؤال («فردا ساعت چند؟»، «۷ صبح یا ۷ شب؟»، «کدوم سارا؟») */
    private data class SchedPending(val call: CallIntent.Call, val found: ir.dastyar.agent.schedule.TimeExprFa.Found,
                                    val at: ir.dastyar.agent.schedule.TimeExprFa.Result.At?, val rows: List<ContactChoice.Row>,
                                    val request: String, val asked: ir.dastyar.agent.schedule.TimeExprFa.AskKind?, val time: Long, val needWho: Boolean = false)
    private var schedPending: SchedPending? = null
    /** ۲.۲۹: کار غیرتماسی منتظر جواب «کِی؟/ساعت چند؟» */
    private data class TaskPending(val spec: ir.dastyar.agent.schedule.run.ScheduleActions.TaskSpec, val found: ir.dastyar.agent.schedule.TimeExprFa.Found,
                                   val request: String, val asked: ir.dastyar.agent.schedule.TimeExprFa.AskKind?, val time: Long)
    private var taskPending: TaskPending? = null
    private fun taskPendingValid() = taskPending?.let { System.currentTimeMillis() - it.time < QuestionApproval.CALL_APPROVAL_MS } == true
    private fun schedPendingValid() = schedPending?.let { System.currentTimeMillis() - it.time < QuestionApproval.CALL_APPROVAL_MS } == true
    /** سؤال در انتظارِ «کار سبک» بود (جوابش هم با مدل سریع) */
    private var pendingLight = false

    /** اقدام‌هایی که صفحه را عوض می‌کنند؛ finish هم‌نوبت با این‌ها پذیرفته نمی‌شود تا نتیجه اول دیده شود. */
    private val screenChanging = setOf("tap", "long_press", "tap_xy", "swipe", "type_text", "scroll", "pinch", "set_value")
    /** اقدام‌هایی که فقط می‌خوانند و مدرک پایان لازم ندارند */
    private val readOnly = setOf("read_page", "say", "wait", "find_file", "remember", "forget", "find_beats", "app_memory", "edit_plan")
    /** tools after which the rest of the model's batch is not run (the next choice needs this result); 2.32.35 §122: + download_file, await_download; 2.32.37 §123: + play_file */
    private val batchEnders = setOf("open_app", "global_action", "wait", "play_media", "open_url", "camera", "share_file", "place_call", "smart_call",
        "send_message", "pick_file", "download_file", "await_download", "play_file")
    /** ابزارهای یک‌قدمی Intent: بعدشان finish هم‌نوبت مجاز است (نتیجه‌شان با resolve/بررسی خودِ ابزار تأیید می‌شود) */
    /** ۲.۳۲.۹ §8: درخواستی که کار فعلی (و سؤال در انتظارش) با آن شروع شد */
    @Volatile private var taskRequest: String = ""
    private val oneStep = setOf("play_media", "media_control", "open_url", "camera", "global_action", "open_app", "place_call", "smart_call", "remember", "forget", "set_alarm", "flashlight")
    /** در مسیر سریع، بعد از این ابزارها کار با دیدن صفحه ادامه پیدا می‌کند (دکمه‌ی ارسال، شاتر…) */
    private val quickHandoff = setOf("send_message", "camera")

    /** گفت‌وگوی تازه: سؤال نیمه‌کاره‌ی قبلی فراموش شود تا دستور جدید با کار قدیمی قاطی نشود. */
    fun clearPending() { bodyAsk = null; pending = null; pendingCall = null; localPick = null; localMissing = null; pendingLight = false; songOffer = null; schedPending = null; taskPending = null }

    companion object {
        /** جواب سؤال ولورا تا ۱۰ دقیقه (و در گفت‌وگوی صوتی بعدی) هنوز جواب همان سؤال است */
        const val PENDING_MS = 10 * 60_000L
        /** سقف خروجی مسیر سریع */
        const val QUICK_MAX_TOKENS = 512
        /** سقف قدم‌های کار (هر قدم یک فراخوانی API) برای کار بی هدف اجرایی؛ ۲.۳۲.۳۳ §120: تصمیم بودجه فقط در [StepBudget.of] */
        const val MAX_TASK_STEPS = StepBudget.BASE_CAP
        /** پیام‌های آخر تاریخچه‌ی کار و سقف متن مشاهده‌های قدیمی */
        const val HISTORY_TAIL = 6
        const val OLD_OBS_CHARS = 300
    }

    private fun log(tool: String, pkg: String, res: String, args: JSONObject? = null, desc: String = "") {
        service.noteTool(tool, args, desc, res)
        try {
            val p = DastyarApp.app.prefs
            p.actionLog = ActionLog.append(p.actionLog, ActionLog.line(System.currentTimeMillis(), tool, pkg, service.actions.lastRisk, ActionLog.outcomeOf(res)))
        } catch (_: Exception) {}
    }

    private var taskSeq = 0L

    /** حافظه‌ی پایدار (Memory.kt) */
    private val mem get() = DastyarApp.app.memory

    /** نسل اجرای run؛ finally اجرای قدیمی نباید نوبت حافظه‌ی اجرای تازه را ببندد */
    private val runGen = java.util.concurrent.atomic.AtomicLong()

    private val CALL_REROUTE = "(plain-not-call)"

    suspend fun run(request: String, fromApp: Boolean, hint: String = "") {
        val myGen = runGen.incrementAndGet()
        // ۲.۳۲: درخواست مهمان (قفل صدای صاحب گوشی): حافظه‌ی صاحب گوشی نه خوانده و نه نوشته می‌شود
        val memOn = prefs.memoryEnabled && !service.security.current.guest
        if (memOn) mem.beginTurn(request)
        try {
            // ۲.۳۲.۱۴ §48 (MessageBody): جواب «به X چی بنویسم؟» (محلی یا ask_user مدل) همان متن پیام است ⇒ درخواست کامل، کار تازه
            val bound = bindBody(request)
            // ۲.۳۲.۱۰ §15 (MessageSlots): گیرنده/متن پیام پیش از باز کردن اپ پرسیده می‌شود
            val req = if (bound != null) bound else slotGate(request, memOn) ?: return
            runInner(req, fromApp, hint, memOn)
            if (memOn) afterTurn(req)
        } finally {
            // کار وسطش قطع شد (گفت‌وگو بسته شد، خطای شبکه، اپ بسته شد…): به‌عنوان کار نیمه‌کاره ثبت می‌شود تا دفعه‌ی بعد ادامه‌اش پیشنهاد شود
            if (memOn && TaskGen.isCurrent(myGen, runGen.get()) && mem.turnOpen) try { mem.endTurn("(کار وسطش قطع شد)", interrupted = true) } catch (_: Exception) {}
        }
    }

    /**
     * بعد از هر نوبت، بیرون از مسیر جواب: (۱) اگر حرف کاربر نشانه‌ی یک واقعیت پایدار داشت، با مدل سبک استخراج و در حافظه‌ی
     * بلندمدت ذخیره می‌شود (تنظیمات › حافظه ولورا برای دیدن/پاک کردن)؛ (۲) اگر خط‌های قدیمی زیاد شد، خلاصه‌ی ۵ خطی ساخته می‌شود.
     */
    private fun afterTurn(request: String) {
        val m = mem
        val natural = prefs.naturalTalk
        // ۲.۳۲.۴: فقط نوبت تمیزِ صاحب گوشی سبک و حافظه‌ی خودکار را تغییر می‌دهد (نه مهمان، نه صدای آلوده/نامطمئن)
        val sec = service.security.current
        val owner = StyleMirror.mayLearn(sec.guest, sec.typed, sec.speaker, !service.security.lastClean, sec.replay != VoiceTrust.Replay.NONE)
        if (natural && owner) try { m.observeStyle(request) } catch (_: Exception) {}
        // ۲.۳۰: اصلاح صریح («نه، اسمش سمانه‌ست»، «دیگه گیاه‌خوار نیستم») هم استخراج می‌شود تا نسخه‌ی قدیمی «قدیمی» علامت بخورد
        // ۲.۳۲.۴: یادگیری تدریجی (LearnCues): حرف درباره‌ی خودش/آدم‌هایش/ترجیح‌ها/کلمه‌های تازه، با سقف زمانی
        val now = System.currentTimeMillis()
        val lk = LearnCues.kind(request, natural)
        val learn = owner && LearnCues.allow(lk, m.lastLearnAt, now) && (lk != LearnCues.Kind.CORRECTION || m.facts.items.isNotEmpty())
        if (learn && lk != LearnCues.Kind.EXPLICIT) m.lastLearnAt = now
        val extract = learn || (FactCues.shouldExtract(request) && !sec.guest)
        val summarize = try { m.needsSummary() } catch (_: Exception) { false }
        if (!extract && !summarize) return
        val reply = try { m.history.turns.lastOrNull()?.assistant.orEmpty() } catch (_: Exception) { "" }
        bg.launch {
            try {
                if (extract) gemini.quickText(if (natural) FactCues.promptTyped(request, reply, m.facts.items.filter { it.kind != FactKind.OUTDATED }.map { it.text }) + (if (lk == LearnCues.Kind.VOCAB || lk == LearnCues.Kind.SELF) LearnCues.VOCAB_RULE else "") else FactCues.prompt(request, reply), maxTokens = 260)?.let { t ->
                    val added = if (natural) m.addTypedFacts(FactCues.parseTyped(t)) else m.addAutoFacts(FactCues.parse(t))
                    if (added.isNotEmpty()) service.speaker.log("memory: auto-saved ${added.size} fact(s)")
                }
                if (summarize) gemini.quickText(m.summaryPrompt(), maxTokens = 300)?.let { m.applySummary(it) }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {}
        }
    }

    /** ثبت ابزار در حافظه */
    private fun memTool(memOn: Boolean, call: FunctionCall, res: String) { if (memOn) try { mem.onTool(call.name, call.args, res) } catch (_: Exception) {} }
    private fun memEnd(memOn: Boolean, text: String, success: Boolean = true, asked: Boolean = false, args: JSONObject? = null) {
        // 2.32.41 §136: app knowledge learned in this task gets ✓/✗ from the task's real outcome (no personal data — independent of the memory switch)
        try { AppKnowledgeHub.taskEnd(service, success, asked) } catch (_: Exception) {}
        if (!memOn) return
        try { args?.let { mem.onModelContext(it) }; mem.endTurn(text, success = success, askedQuestion = asked) } catch (_: Exception) {}
    }

    private suspend fun runInner(request: String, fromApp: Boolean, hint: String, memOn: Boolean) {
        // ۲.۲۸.۱: هر نوبتی که فعل تماس دارد یک خط [schedule] parse (فقط شناسه‌ی الگو و تصمیم؛ نه اسم، نه شماره)
        // ۲.۲۹: کار زمان‌دارِ غیرتماسی (پیامک/یادآور/آلارمِ روز دیگر/وای‌فای/هوا). یادآور و پیام ممکن است «زنگ» داشته باشند
        // («یادم بنداز فردا به علی زنگ بزنم»، «… پیام بده که بهم زنگ بزنه»): آن‌ها تماس زمان‌بندی‌شده نیستند.
        val taskIntent = try { ir.dastyar.agent.schedule.TaskIntentFa.analyze(request, java.time.LocalDateTime.now()) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        taskIntent?.let { AudioDiag.log("schedule", "task-intent kind=${it.kind} result=${it.result.javaClass.simpleName}") }
        val taskOwnsTurn = taskIntent != null && taskIntent.kind in setOf(ir.dastyar.agent.schedule.TaskIntentFa.Kind.REMINDER,
            ir.dastyar.agent.schedule.TaskIntentFa.Kind.SMS, ir.dastyar.agent.schedule.TaskIntentFa.Kind.MESSENGER)
        val ana: ir.dastyar.agent.schedule.ScheduleIntent.Analysis? = if (!taskOwnsTurn && CallNorm.mentionsCall(request)) try {
            ir.dastyar.agent.schedule.ScheduleIntent.analyze(request, java.time.LocalDateTime.now(),
                SimChoice.KNOWN_CARRIERS + (SimProbe.list(service)?.map { it.carrier }?.filter { it.isNotBlank() }.orEmpty()))
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } else null
        // ۲.۳۰.۲: عکس فوری از سؤال باز (clearSession از رشته‌ی دیگر بین این خط و ساختن contents، `pending!!` را NPE می‌کرد)
        val pendingSnap = pending; val pendingCallSnap = pendingCall
        val pendingQ = pendingSnap != null && pendingCallSnap != null && System.currentTimeMillis() - pendingAt < PENDING_MS
        ana?.let { AudioDiag.log("schedule", it.logLine() + (if (pendingQ) " pendingQuestion=true" else "") + (if (it.sim != null) " simInRequest=true" else "")) }
        // لاگ ۲.۲۸.۰: دستور کامل تماس وقتی مدل سؤالی پرسیده بود («continuing task») اصلاً به مسیر محلی نمی‌رسید
        val freshCall = ana != null && (ana.parsed != null || ana.immediate != null)
        if (pendingQ && freshCall) { AudioDiag.log("schedule", "pending model question dropped: turn is a complete call command"); pending = null; pendingCall = null }
        val continuing = pendingQ && !freshCall
        // چند نوبت آخر به‌صورت پیام‌های واقعی user/model ، نه فقط متنی ته دستورالعمل سیستم
        // hark-fixes: حافظه‌ی خاموش ⇒ چند نوبت تازه‌ی همین گفت‌وگو (ChatHistory)؛ قبلاً هیچ تاریخچه‌ای نمی‌رفت و دنباله‌ها گم می‌شد
        // ۲.۳۲.۱۶ §88 (ReopenedContext): گفت‌وگوی بازشده از تاریخچه ⇒ نوبت‌های همان گفت‌وگو (بی مرز سنی)، مثل ادامه‌ی چت در ChatGPT
        val reopened = !continuing && try { DastyarApp.app.chat.reopened() } catch (_: Exception) { false }
        val recent = ReopenedContext.pick(continuing, memOn, reopened,
            memRecent = { try { mem.recentTurns() } catch (_: Exception) { emptyList() } },
            chatRecent = { anyAge -> try { ChatHistory.pairs(DastyarApp.app.chat.messages, System.currentTimeMillis(), request,
                maxAgeMs = if (anyAge) Long.MAX_VALUE else ChatHistory.MAX_AGE_MS) } catch (_: Exception) { emptyList() } })
        // تاریخچه‌ی پایدار + زمینه + واقعیت‌های کاربر (با بودجه‌ی توکن)؛ نوبت‌هایی که جدا رفته‌اند این‌جا تکرار نمی‌شوند
        val memory = if (memOn) mem.systemBlock(skipRecent = if (continuing) MemoryStore.RECENT_TURNS else recent.size, includeStyle = prefs.naturalTalk) else ""
        val coref = if (memOn) mem.resolve(request) else null
        // ۲.۳۰: «همون پروژه قبلی»، «مثل دفعه قبل»، «یادت هست چی تصمیم گرفتیم؟» ← نوبت‌های قبلی/حافظه، یا «حدس نزن، یک سؤال»
        val pastNote = if (memOn && prefs.naturalTalk && !continuing && PastReference.detect(request)) try {
            val now = System.currentTimeMillis()
            "\n" + PastReference.note(PastReference.find(request, mem.history.turns.toList(), mem.facts.items.filter { it.kind != FactKind.OUTDATED }.map { it.text }, mem.sessionSummary, now), now)
        } catch (_: Exception) { "" } else ""
        // ۲.۳۲.۱۴ §56: اشاره به گذشته ⇒ گفت‌وگوهای بسته‌شده (بایگانی «گفت‌وگوی جدید») هم خوانده می‌شود (حداکثر ChatArchive.NOTE_CHARS)
        val archiveNote = if (memOn && !continuing && PastReference.detect(request)) try {
            ChatArchive.note(ChatArchive.search(request, DastyarApp.app.chat.archived())).let { if (it.isBlank()) "" else "\n$it" }
        } catch (_: Exception) { "" } else ""
        val corefNote = (coref?.let { "\n(${it.hint})" } ?: "") + pastNote + archiveNote
        val contents: JSONArray = if (continuing) pendingSnap!! else JSONArray().also { c ->
            recent.forEach { (u, a) ->
                c.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", u))))
                c.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", a))))
            }
        }
        val head = if (continuing) pendingHead else recent.size * 2 + 1
        // «آره» به سؤال خود مدل درباره‌ی یک اقدام حساس = تأیید همان اقدام (برنامه دوباره نمی‌پرسد)
        if (continuing) pendingCall?.takeIf { it.name == "ask_user" }?.let { q ->
            val risk = QuestionApproval.riskOf(q.args.optString("confirm_risk"), q.args.optString("question"))
            if (risk != SafetyGuard.Risk.NONE && VoiceText.yesNoVerdict(request) == "yes" && QuestionApproval.stillValid(risk, pendingAt, System.currentTimeMillis()))
                service.actions.approveFromQuestion(risk, q.args.optString("confirm_target"))
        }
        // درخواست تازه: هیچ تأییدی از کار قبلی به این کار منتقل نمی‌شود (جواب سؤال همان کار را ادامه می‌دهد)
        if (!continuing) { service.actions.newTask(++taskSeq, request); phoneActions = false; finishRejects = 0; spoken.newTask(); tried = TriedLog(); goalsNewTask() }
        narrator.newTask(System.currentTimeMillis())
        var lastShotFp: Int? = null

        val system = Tools.systemPrompt(prefs, memory)
        var lastCalls: List<Pair<FunctionCall, String>> =
            if (continuing) listOf(pendingCallSnap!! to "پاسخ کاربر: $request\n(اگر این پاسخ ربطی به سؤالت ندارد، آن را یک درخواست جدید حساب کن و کار قبلی را ول کن.)" + (if (hint.isNotBlank()) "\n$hint" else "") + corefNote) else emptyList()
        var lastResult = if (continuing) "پاسخ کاربر: $request" else ""
        // متن کامل درخواست (بدون بریدن) همیشه اول همین نوبت به مدل می‌رسد
        var firstUserText = if (continuing) "" else "درخواست کاربر: $request" + (if (hint.isNotBlank()) "\n$hint" else "") + corefNote
        pending = null; pendingCall = null
        var prevSnap: ScreenSnap? = null
        val narrate = prefs.narrateWork && prefs.speakReplies

        if (!fromApp) service.overlay.showRunning(request)
        val turnStart = System.currentTimeMillis()
        // ۲.۳۲.۹ §10: وضعیت صدای انتظارِ همین نوبت (یک بوق، حداکثر یک «یه لحظه»)
        val waitPhoneTask = WaitSpeech.isPhoneTask(request)
        var waitToneDone = false; var waitAckDone = false
        // ۲.۳۲.۹ §8: سؤالی که این جواب ادامه‌اش است (ask_user مدل)
        val pendingQuestionSnap: String? = pendingCallSnap?.takeIf { it.name == "ask_user" }?.args?.optString("question")?.takeIf { it.isNotBlank() }
        val pendingRequestSnap: String? = if (continuing) taskRequest else null
        if (!continuing) taskRequest = request
        // ۲.۳۲.۲۹ §118 (GoalGate): هدف‌ها از متن خود کاربر
        firstUserText += goalsRead(continuing, pendingRequestSnap, request)
        // ۲.۳۲.۳۳ §120 (StepBudget): تنظیم کاربر (تا ۲۵) برای کار دارای هدف اجرایی؛ بقیه مثل قبل تا ۱۵
        val maxSteps = StepBudget.of(prefs.maxSteps, taskGoals)
        val agreementTask = service.takeAgreementTask()
        // ۲.۳۲.۱۲ §28: متن‌های خود کاربر برای قطعیت پیام/اشتراک (کار ادامه‌داده‌شده، جواب سؤال همین کار)
        service.actions.noteTaskText(agreementTask)
        if (continuing) { service.actions.noteTaskText(request); service.actions.noteTaskText(pendingRequestSnap) }

        // ۲.۳۰: اصلاح تلفظ («ولورا رو وِلورا بخون») بی فراخوانی مدل؛ در واژه‌نامه‌ی تلفظ ذخیره می‌شود (فقط متن گفتاری عوض می‌شود)
        if (!continuing && prefs.naturalTalk && !service.security.current.guest) PronunciationLearn.parse(request)?.let { (w, sp) ->
            val d = PronunciationDict.decode(prefs.pronunciationDict); d.put(w, sp); prefs.pronunciationDict = d.encode()
            AudioDiag.log("speech", "pronunciation rule saved (${d.user.size} rules)")
            val (text, spk) = PronunciationLearn.reply(w, sp)
            narrator.finalStarted(); memEnd(memOn, text); service.onReply(text, spk); return
        }
        // ۲.۲۵.۲: «هستی؟»، «سلام»، «صدامو داری؟»: جواب محلی، بی هیچ فراخوانی مدل
        if (!continuing) LocalFacts.presence(request, prefs.naturalTalk, (Math.random() * 1000).toInt())?.let { (text, sp) ->
            narrator.finalStarted()
            service.speaker.log("latency: local presence ${System.currentTimeMillis() - turnStart}ms (no model call)")
            memEnd(memOn, text)
            service.onReply(text, sp)
            return
        }
        // ۲.۳۲.۱۱ §27 (Identity): «اسمت چیه؟» ⇒ اسم بیدارباش؛ «اسم من چیه؟» ⇒ اسم صاحب گوشی از حافظه (نامعلوم ⇒ یک بار می‌پرسد؛ جواب به مدل با بلوک هویت)
        if (!continuing) Identity.question(request)?.let { q ->
            val owner = Identity.ownerName()
            if (q == Identity.Q.MY_NAME || owner != null) {
                val t = Identity.answer(q, prefs.wakePhrase, owner)
                narrator.finalStarted(); memEnd(memOn, t)
                service.speaker.log("route: local identity (${q.name.lowercase()}) (no model call)")
                service.onReply(t, t)
                return
            }
        }
        // ساعت، تاریخ، باتری: بدون هیچ فراخوانی مدل
        if (!continuing) LocalFacts.kind(request)?.let { k ->
            localAnswer(k)?.let { (text, sp) ->
                narrator.finalStarted()
                service.speaker.log("latency: local ${k.name.lowercase()} ${System.currentTimeMillis() - turnStart}ms (no model call)")
                memEnd(memOn, text)
                service.onReply(text, sp)
                return
            }
        }

        // «فلان برنامه رو باز کن» بدون فکر کردن مستقیم باز می‌شود؛ فقط اگر اپ قطعی پیدا شد و واقعاً جلو آمد
        if (!continuing) openAppTarget(request)?.let { target ->
            val r = service.actions.openApp(target, "")
            noteTaskTool("open_app", r)
            log("open_app", service.foregroundPackage() ?: "", r)
            memTool(memOn, FunctionCall(null, "open_app", JSONObject().put("name", target)), r)
            if (r.startsWith(FinishGate.VERIFIED)) {
                narrator.finalStarted()
                val name = r.substringAfter("«").substringBefore("»")
                val (said, sp) = Vary.app.pick("opened", Vary.openedApp(name), prefs.naturalTalk, (Math.random() * 1000).toInt())
                memEnd(memOn, said)
                service.onReply(said, sp)
                return
            }
            // مبهم یا پیدا نشد: مدل از کاربر می‌پرسد (نتیجه در اولین قدم به مدل داده می‌شود)
            firstUserText += "\n(نتیجه‌ی تلاش برنامه برای باز کردن «$target»: $r)"
        }

        // ۲.۲۵.۱: جواب «کدوم یوسف؟» محلی
        val pick = localPick
        localPick = null
        if (!continuing && pick != null && System.currentTimeMillis() - pick.at < QuestionApproval.CALL_APPROVAL_MS) {
            val p = ContactChoice.pick(request, pick.rows)
            service.speaker.log("route: local contact pick → ${when (p) { is ContactChoice.Pick.Index -> "row ${p.index} (${p.why})"; ContactChoice.Pick.Cancel -> "cancel"; else -> "unclear → quick model" }} (no model call)")
            when (p) {
                is ContactChoice.Pick.Cancel -> {
                    narrator.finalStarted(); memEnd(memOn, "باشه، زنگ نزدم.", success = false)
                    service.onReply("باشه، زنگ نزدم.", "باشه، زَنگ نَزَدَم.", success = false); return
                }
                is ContactChoice.Pick.Index -> {
                    // انتخاب کاربر از فهرستِ «کدوم؟» همان یک تأیید تماس است (مثل choice در place_call)
                    service.actions.calls.newTask(pick.request)
                    service.actions.approveFromQuestion(SafetyGuard.Risk.CALL, null)
                    val call = FunctionCall(null, pick.call.tool, JSONObject().put("who", pick.call.who).put("choice", p.index).apply { if (pick.call.smart) put("goal", pick.call.goal) })
                    service.notifyStep(if (pick.call.smart) "آماده‌سازی تماس هوشمند…" else "آماده‌سازی تماس…")
                    val r = try { service.actions.execute(call, quickState()) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
                    log(call.name, service.foregroundPackage() ?: "", r)
                    memTool(memOn, call, r)
                    CallIntent.reply(pick.call, r, ActionExecutor.REJECTED)?.let { rep ->
                        narrator.finalStarted(); memEnd(memOn, rep.text, success = rep.success)
                        service.onReply(rep.text, rep.speech, speak = rep.speak, success = rep.success); return
                    }
                    firstUserText += "\n(برنامه همین الان ${call.name} را با who=«${pick.call.who}» و choice=${p.index} اجرا کرد؛ نتیجه: $r)"
                }
                else -> {
                    service.actions.calls.newTask(pick.request)
                    firstUserText += "\n" + ContactChoice.hint(pick.request, pick.rows, pick.call.tool)
                }
            }
        }

        // ۲.۳۲.۱۳ §38: جواب «به چه اسمی سیو شده؟» محلی — اسم/شماره ⇒ همان تماس با اسم تازه؛ «نه» ⇒ لغو؛ دستور دیگر ⇒ نوبت عادی
        val miss = localMissing?.takeIf { localMissingValid() }
        localMissing = null
        if (!continuing && miss != null) {
            val cancel = CancelRule.decide(request, pendingQuestion = true) == CancelRule.Kind.CANCEL || VoiceText.yesNoVerdict(request) == "no"
            val parsed = CallIntent.parse(request)?.who
            val a = MissingContact.answer(request, parsed, cancel, command = parsed == null && ActionSafety.isAction(request))
            service.speaker.log("route: local contact-not-found answer → ${a.javaClass.simpleName.lowercase()} (no model call)")
            when (a) {
                is MissingContact.A.Cancel -> {
                    narrator.finalStarted(); memEnd(memOn, "باشه، زنگ نزدم.", success = false)
                    service.onReply("باشه، زنگ نزدم.", "باشه، زَنگ نَزَدَم.", success = false); return
                }
                is MissingContact.A.Name -> {
                    val ci = miss.call.copy(who = a.who)
                    service.actions.calls.newTask(miss.request)
                    val call = FunctionCall(null, ci.tool, JSONObject().put("who", ci.who).apply { if (ci.smart) put("goal", ci.goal) })
                    service.notifyStep(if (ci.smart) "آماده‌سازی تماس هوشمند…" else "آماده‌سازی تماس…")
                    val r = try { service.actions.execute(call, quickState()) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
                    log(call.name, service.foregroundPackage() ?: "", r)
                    memTool(memOn, call, r)
                    CallIntent.reply(ci, r, ActionExecutor.REJECTED)?.let { rep ->
                        narrator.finalStarted(); memEnd(memOn, rep.text, success = rep.success)
                        service.onReply(rep.text, rep.speech, speak = rep.speak, success = rep.success); return
                    }
                    val rows = ContactChoice.parseRows(r)
                    if (rows.size >= 2 || (rows.size == 1 && ContactChoice.isCandidates(r))) {
                        val (q, qs) = ContactChoice.question(ci.who, rows, ContactChoice.isCandidates(r))
                        localPick = LocalPick(ci, rows, miss.request, System.currentTimeMillis())
                        narrator.finalStarted(); memEnd(memOn, q, asked = true); service.onReply(q, qs); return
                    }
                    firstUserText += "\n(کاربر گفت مخاطب «${miss.call.who}» در گوشی «${a.who}» ذخیره شده؛ برنامه ${call.name} را با who=«${a.who}» زد؛ نتیجه: $r)"
                }
                else -> {}
            }
        }

        // ۲.۲۵.۲: جواب «از یوتیوب موزیک پخشش کنم؟» محلی
        val offer = songOffer?.takeIf { songOfferValid() }
        songOffer = null
        if (!continuing && offer != null) {
            val a = SongOffer.answer(request, offer)
            service.speaker.log("route: local song offer answer → ${when (a) { is SongOffer.Answer.App -> a.label; SongOffer.Answer.No -> "no"; else -> "unclear → normal turn" }} (no model call)")
            when (a) {
                is SongOffer.Answer.No -> {
                    narrator.finalStarted(); memEnd(memOn, "باشه، پخشش نکردم.", success = false)
                    service.onReply("باشه، پخشش نکردم.", "باشه، پَخشِش نَکَردَم.", success = false); return
                }
                is SongOffer.Answer.App -> {
                    val call = FunctionCall(null, "play_media", JSONObject().put("query", offer.query).put("app", a.label).put("kind", "music").put("description", "پخش «${offer.query}» از ${a.label}"))
                    service.notifyStep("پخش «${offer.query}» از ${a.label}…")
                    val r = try { service.actions.execute(call, quickState()) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
                    log(call.name, service.foregroundPackage() ?: "", r)
                    memTool(memOn, call, r)
                    if (r.startsWith(FinishGate.VERIFIED)) {
                        val t = "«${offer.query}» رو از ${a.label} پخش کردم."
                        narrator.finalStarted(); memEnd(memOn, t)
                        service.onReply(t, "«${offer.query}» رو اَز ${a.label} پَخش کَردَم."); return
                    }
                    firstUserText += "\n(کاربر گفت آهنگ «${offer.query}» را از ${a.label} پخش کن؛ برنامه همین الان play_media را با app=«${a.label}» زد؛ نتیجه: $r)"
                }
                else -> {}
            }
        }

        // ۲.۲۹: «سیم X رو برای سعید یادم بمونه؟» → «آره» (حافظه‌ی سیمِ هر مخاطب؛ فقط با تأیید صریح)
        service.actions.sched.contactSimOffer?.let { o ->
            service.actions.sched.contactSimOffer = null
            if (System.currentTimeMillis() - o.time < 2 * 60_000L && !freshCall) {
                when (VoiceText.yesNoVerdict(request)) {
                    "yes" -> { schedReply(memOn, service.actions.sched.acceptContactSim(o), "باشه، یادَم می‌مونه."); return }
                    "no" -> { schedReply(memOn, "باشه، فقط برای همین یک بار.", "باشه."); return }
                }
            }
        }
        // ۲.۲۹: جواب «ساعت چند؟/کِی؟» برای کار غیرتماسی
        val tp = taskPending?.takeIf { taskPendingValid() }
        taskPending = null
        if (!continuing && tp != null && !freshCall) {
            val now = java.time.LocalDateTime.now()
            val fu = try { ir.dastyar.agent.schedule.ScheduleIntent.followUp(tp.found, request, now) } catch (_: Exception) { null }
            if (fu != null) {
                if (fu.second is ir.dastyar.agent.schedule.TimeExprFa.Result.Ask && (fu.second as ir.dastyar.agent.schedule.TimeExprFa.Result.Ask).kind == tp.asked) {
                    schedReply(memOn, "متوجه نشدم کِی؛ کامل بگو، مثلاً «فردا ساعت ۹ صبح».", null, success = false); return
                }
                val (done, note) = runTask(tp.spec, fu.first, fu.second, tp.request, memOn)
                if (done) return
                note?.let { firstUserText += "\n$it" }
            }
        }
        // ۲.۲۹: «جمعه به سعید پیام بده که …»، «سه روز دیگه یادم بنداز …»، «هر شب ۱۱ وای‌فای رو خاموش کن» → موتور زمان‌بندی (بی‌مدل)
        // آلارم: فقط وقتی اپ ساعت نمی‌تواند (روز دیگر بیش از ۲۴ ساعت، ماهانه، …)؛ پایین‌تر در localAlarmLater
        if (!continuing && pick == null && taskIntent != null && taskIntent.kind != ir.dastyar.agent.schedule.TaskIntentFa.Kind.ALARM &&
            taskIntent.result !is ir.dastyar.agent.schedule.TimeExprFa.Result.None) {
            service.speaker.log("route: local task ${taskIntent.kind} (${taskIntent.result.javaClass.simpleName}) (no model call)")
            val spec = ir.dastyar.agent.schedule.run.ScheduleActions.TaskSpec(taskIntent.kind.op, taskIntent.who, taskIntent.text, intervalRaised = taskIntent.found.intervalRaised)
            val (done, note) = runTask(spec, taskIntent.found, taskIntent.result, request, memOn)
            if (done) return
            note?.let { firstUserText += "\n$it" }
        }
        // ۲.۲۸.۱: «این سیم رو یادم بمونه؟» → «آره»
        service.actions.sched.rememberOffer?.let { (sim, at) ->
            service.actions.sched.rememberOffer = null
            if (System.currentTimeMillis() - at < 2 * 60_000L && !freshCall) {
                when (VoiceText.yesNoVerdict(request)) {
                    "yes" -> { prefs.callSim = SimChoice.encode(sim); AudioDiag.log("schedule", "sim remembered slot${sim.slot}")
                        schedReply(memOn, "باشه، از این به بعد تماس‌های ولورا با ${sim.label()} زده می‌شه (از تنظیمات عوض می‌شه).", "باشه، اَز این بِه بَعد با سیمِ ${LocalFacts.words(sim.slot)} زَنگ می‌زَنَم."); return }
                    "no" -> { schedReply(memOn, "باشه، فقط برای همین تماس.", "باشه."); return }
                }
            }
        }
        // ۲.۲۸.۱: جواب «با کدوم سیم‌کارت؟» («سیم‌کارت دو»، «دومی»، «۲»، «با خط دوم بگیر»، «همون ایرانسله»، «آره همون») — محلی، حتی اگر مدل پرسیده بود
        if (service.actions.sched.pendingSimValid() && !freshCall) {
            val ps = service.actions.sched.pendingSim!!
            val r = try { service.actions.sched.answerSim(request) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
            if (r != null) {
                pending = null; pendingCall = null
                if (schedResult(ps.call, null, ps.at, r, ps.source, memOn)) return
                firstUserText += "\n(برنامه سیم‌کارت را از جواب کاربر گرفت و schedule_task را زد؛ نتیجه: $r)"
            } else if (SimChoice.parseAnswer(request) == null && !continuing) service.actions.sched.pendingSim = null
        }
        // ۲.۲۸: جواب سؤالِ زمان‌بندی تماس (ساعت؟ / صبح یا شب؟ / کدوم سارا؟) — محلی، بی‌مدل
        val sched = schedPending?.takeIf { schedPendingValid() }
        schedPending = null
        if (!continuing && pick == null && sched != null) {
            val (done, note) = schedFollowUp(sched, request, memOn)
            if (done) return
            note?.let { firstUserText += "\n$it" }
        }
        // ۲.۲۸: «فردا ساعت ۷ به سارا زنگ بزن» → زمان‌بندی (هرگز تماس فوری)؛ پیش از localFast و localCall
        if (!continuing && pick == null && sched == null) ana?.parsed?.let { p ->
            service.speaker.log("route: local schedule (${p.result.javaClass.simpleName}) (no model call)")
            val (done, note) = runSchedule(p.call, p.found, p.result, 0, request, memOn, ana.sim)
            if (done) return
            note?.let { firstUserText += "\n$it" }
        }
        if (!continuing && pick == null) localAlarmLater(request)?.let { (text, sp) ->
            // ۲.۲۹: اپ ساعت نمی‌تواند ⇒ آلارم خود ولورا (setAlarmClock + صفحه‌ی آلارم)؛ فقط اگر آن هم نشد، جواب صادقانه‌ی قبلی
            val ti = taskIntent?.takeIf { it.kind == ir.dastyar.agent.schedule.TaskIntentFa.Kind.ALARM && it.result !is ir.dastyar.agent.schedule.TimeExprFa.Result.None }
            if (ti != null) {
                service.speaker.log("route: local alarm beyond clock-app limits → engine alarm (no model call)")
                val (done, _) = runTask(ir.dastyar.agent.schedule.run.ScheduleActions.TaskSpec(ir.dastyar.agent.schedule.OpType.ALARM, "", ti.text), ti.found, ti.result, request, memOn)
                if (done) return
            }
            service.speaker.log("route: local alarm beyond 24h → honest reply (no model call)")
            narrator.finalStarted(); memEnd(memOn, text, success = false)
            service.onReply(text, sp, success = false); return
        }
        // ۲.۲۵.۱: تایمر/آلارم/«یه آهنگ بذار» بی‌مدل
        if (!continuing && pick == null) localFast(request)?.let { (call, done) ->
            // ۲.۳۲.۱۴ §61: رونویسی دوم موازی پیش از اقدام
            if (plainMismatch(request, memOn)) return
            service.speaker.log("route: local ${call.name} (fast intent, no model call)")
            AudioDiag.log("turn", "route local ${call.name} (fast intent) text=«${TurnText.clip(request)}»")
            val r = try { service.actions.execute(call, quickState()) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
            noteTaskTool(call.name, r)
            log(call.name, service.foregroundPackage() ?: "", r)
            memTool(memOn, call, r)
            if (r.startsWith(FinishGate.VERIFIED)) {
                val (text, sp, speak) = done(r)
                narrator.finalStarted(); memEnd(memOn, text)
                service.onReply(text, sp, speak = speak); return
            }
            firstUserText += "\n(برنامه همین الان ${call.name} را اجرا کرد؛ نتیجه: $r)"
        }

        // hark-fixes: دنباله‌ی تماس قبلی («با سیم‌کارت دو تماس بگیر»، «با ایرانسل بگیرش»، «دوباره زنگ بزن») — همان مخاطب، بی‌مدل.
        // قبلاً این جمله مخاطب نداشت (decision=none:no-callee) و به مدل می‌رسید که مخاطب قبلی را نمی‌دانست.
        if (pick == null && !freshCall && !service.actions.sched.pendingSimValid()) service.actions.comm.lastTarget?.takeIf { CallFollowUp.valid(it.at) }?.let { last ->
            val fu = CallFollowUp.parse(request, SimProbe.list(service)?.map { it.carrier }?.filter { it.isNotBlank() }.orEmpty()) ?: return@let
            val simRef = (fu as? CallFollowUp.Kind.WithSim)?.ref
            service.speaker.log("route: local call follow-up (${if (simRef != null) "sim=" + simRef.javaClass.simpleName else "redial"}) (no model call)")
            pending = null; pendingCall = null
            service.actions.calls.newTask(request)
            service.notifyStep("آماده‌سازی تماس…")
            val call = FunctionCall(null, "place_call", JSONObject().put("who", last.name).apply { if (simRef != null) put("sim", request) })
            val r = try { service.actions.redial(last, simRef) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
            log(call.name, service.foregroundPackage() ?: "", r)
            memTool(memOn, call, r)
            val rep = when {
                r.startsWith(CommActions.SIM_NOT_FOUND) -> CallIntent.Reply("این سیم‌کارت رو روی گوشی پیدا نکردم؛ " + r.substringAfter("سیم‌های فعال: ").substringBefore(". زنگ") + " فعاله. با کدوم بگیرم؟", null, success = false)
                r.startsWith(CommActions.SIM_UNKNOWN) -> CallIntent.Reply("برای انتخاب سیم‌کارت اجازه‌ی «وضعیت تلفن» لازمه؛ زنگ نزدم.", null, success = false)
                else -> CallIntent.reply(CallIntent.Call(last.name, ""), r, ActionExecutor.REJECTED)
            }
            if (rep != null) {
                narrator.finalStarted()
                memEnd(memOn, rep.text, success = rep.success, asked = r.startsWith(CommActions.SIM_NOT_FOUND))
                service.onReply(rep.text, rep.speech, speak = rep.speak, success = rep.success)
                return
            }
            firstUserText += "\n(این جمله دنباله‌ی تماس قبلی با «${last.name}» بود؛ برنامه همین الان place_call را زد؛ نتیجه: $r)"
        }

        // تماس: انتخاب ابزار بدون مدل («زنگ بزن به … و بپرس …» → smart_call، «به … زنگ بزن» → place_call)
        if (!continuing && pick == null) (ana?.immediate?.let { it to Offer("") } ?: localCall(request))?.let { (ci0, offered) ->
            // ۲.۳۲.۱۲ §34 (TurnNames): اسم مخاطب از همه‌ی رونویسی‌های همین نوبت؛ اسم رونویسی اجرا به مخاطبی نرسید ⇒ رونویسی دیگر (نامطمئن)
            var ci = ci0
            // ۲.۳۲.۱۳ §42: رونویسی دوم (اگر موازی رفت) هم‌زمان با یافتن مخاطب؛ «تماس نیست» ⇒ مخاطب نامطمئن (یک سؤال §28)
            val plainJob = service.turnPlainLater.also { service.turnPlainLater = null }
            val primProbe = if (plainJob != null) try { service.actions.comm.probe(ci0.who) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } else null
            val plain = plainJob?.let { j -> try { kotlinx.coroutines.withTimeoutOrNull(CallVerify.AWAIT_MS) { j.await() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
            if (plainJob != null) {
                val plainCall = plain?.let { CallIntent.parse(it) }
                // ۲.۳۲.۱۵ §65 (CallVerify2): رونویسی دوم با املای نزدیک همان دستور است (diag 171)؛ رونویسی دوم + رونوشت زنده با هم جمله‌ی دیگری‌اند ⇒ همان (diag 316)
                val liveShown = service.turnAlternates.firstOrNull { it.isNotBlank() && it != plain }
                val v = CallVerify2.decide(request, plain, plainCall != null, liveShown)
                AudioDiag.log("call", "parallel plain transcript «${TurnText.clip(plain ?: "—")}» → ${if (plain == null) "none (contact rule decides)" else if (plainCall != null) "call too" else when (v) {
                    CallVerify2.D.KEEP -> "same command (near spelling) → contact rule decides"; CallVerify2.D.USE_PLAIN -> "not a call; live transcript agrees → that sentence instead of a call"
                    CallVerify2.D.UNCERTAIN -> "not a call → contact uncertain (one question)" }} (§65)")
                if (v == CallVerify2.D.USE_PLAIN && plain != null && !hint.contains(CALL_REROUTE)) { runInner(plain, fromApp, "$hint $CALL_REROUTE".trim(), memOn); return }
                if (v == CallVerify2.D.UNCERTAIN) service.actions.comm.nextUncertain = true
                plain?.takeIf { it.isNotBlank() }?.let { service.turnAlternates = (service.turnAlternates + it).distinct() }
            }
            fun whoOf(t: String) = CallIntent.parse(t)?.who
            val alts = service.turnAlternates.mapNotNull { whoOf(it) }.filter { FaText.norm(it) != FaText.norm(ci0.who) }.distinct()
            // ۲.۳۲.۱۳ §39: حدس‌های Vosk همین صدا، منبع سوم (فقط وقتی دو منبع اول مخاطبی ندادند)
            val voskWho = service.turnVoskAlts.mapNotNull { whoOf(it) }.filter { FaText.norm(it) != FaText.norm(ci0.who) }.distinct()
            if (alts.isNotEmpty() || voskWho.isNotEmpty()) try {
                val prim = primProbe ?: service.actions.comm.probe(ci0.who)
                val altC = if (prim.hit == TurnNames.Hit.NONE) alts.map { service.actions.comm.probe(it) } else emptyList()
                val voskC = if (prim.hit == TurnNames.Hit.NONE && altC.none { it.hit != TurnNames.Hit.NONE }) voskWho.map { service.actions.comm.probe(it) } else emptyList()
                val pk = TurnNames.pick(prim, altC, voskC)
                AudioDiag.log("call", "turn names: primary=${prim.hit.name.lowercase()} alternates=${alts.size} vosk=${voskWho.size} → ${if (pk.who != ci0.who) "other transcript" else "primary"} (${pk.why})")
                if (pk.who != ci0.who) { ci = ci0.copy(who = pk.who); service.actions.comm.nextUncertain = true }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            if (offered.prevRequest.isNotEmpty()) {
                // «آره» به پیشنهاد تماسِ جواب قبلی: همان یک تأیید تماس است و درخواست اصلی، دستور تماسِ این کار
                service.actions.calls.newTask(offered.prevRequest)
                service.actions.approveFromQuestion(SafetyGuard.Risk.CALL, null)
            }
            val call = FunctionCall(null, ci.tool, JSONObject().put("who", ci.who).apply { if (ci.smart) put("goal", ci.goal)
                when (val sr = ana?.sim) { is SimChoice.Ref.Slot -> put("sim", "سیم ${sr.n}"); is SimChoice.Ref.Carrier -> put("sim", sr.name); else -> {} } })
            service.speaker.log("route: local ${ci.tool}${if (offered.prevRequest.isNotEmpty()) " (after offer)" else ""} (no model call)")
            service.notifyStep(if (ci.smart) "آماده‌سازی تماس هوشمند…" else "آماده‌سازی تماس…")
            val r = try { service.actions.execute(call, quickState()) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
            log(call.name, service.foregroundPackage() ?: "", r)
            memTool(memOn, call, r)
            CallIntent.reply(ci, r, ActionExecutor.REJECTED)?.let { rep ->
                narrator.finalStarted()
                memEnd(memOn, rep.text, success = rep.success)
                service.onReply(rep.text, rep.speech, speak = rep.speak, success = rep.success)
                return
            }
            // ۲.۲۵.۱: چند مخاطب/شماره: «کدوم یوسف؟» همین‌جا، بی‌مدل (لاگ ۲.۲۵: ۹ ثانیه مدل سنگین فقط برای همین سؤال)
            val rows = ContactChoice.parseRows(r)
            if (rows.size >= 2 || (rows.size == 1 && ContactChoice.isCandidates(r))) {
                val (q, qs) = ContactChoice.question(ci.who, rows, ContactChoice.isCandidates(r))
                localPick = LocalPick(ci, rows, request, System.currentTimeMillis())
                service.speaker.log("route: local contact question (${rows.size} matches, no model call)")
                narrator.finalStarted()
                memEnd(memOn, q, asked = true)
                service.onReply(q, qs)
                return
            }
            // ۲.۳۲.۱۳ §38 (MissingContact): پیدا نشد ⇒ همان سؤال محلی و بی مدل (لاگ ۲.۳۲.۱۱ خط ۱۱۸–۱۲۶: ۱٫۲ ثانیه مدل فقط برای این سؤال)
            if (r.startsWith("NOT_FOUND") && !PhoneUtil.looksLikeNumber(ci.who)) {
                val (q, qs) = MissingContact.question(ci.who)
                localMissing = LocalMissing(ci, request, System.currentTimeMillis())
                service.speaker.log("route: local contact-not-found question (no model call)")
                narrator.finalStarted()
                memEnd(memOn, q, asked = true)
                service.onReply(q, qs)
                return
            }
            // پیدا نشد، …: نتیجه به مدل داده می‌شود تا بپرسد (ابزار تماس دوباره بی‌دستور زده نمی‌شود)
            firstUserText += "\n(برنامه همین الان ${call.name} را با who=«${ci.who}»${if (ci.smart) " و goal=«${ci.goal}»" else ""} اجرا کرد؛ نتیجه: $r)"
        }

        // سریع: بدون صفحه، مدل سبک، بدون فکر. کار: حلقه‌ی کامل روی صفحه با فکر low.
        var mode = if (continuing) RequestRoute.Mode.TASK else RequestRoute.classify(request)
        val aboutScreen = !continuing && RequestRoute.aboutScreen(request)
        var firstTaskLook = true
        // ۲.۲۵.۱: کار سبک (سؤالِ ساده‌ی بعد از قدم سریع، یا جواب همان سؤال) با مدل سریع؛ مدل سنگین فقط برای کار روی صفحه
        var light = continuing && pendingLight
        if (light) firstTaskLook = false
        pendingLight = false
        val quickSystem by lazy { Tools.quickPrompt(prefs, memory) }
        AckTiming.markRoute()
        service.speaker.log("route: ${mode.name.lowercase()} (${if (continuing) "continuing task" else RequestRoute.why(request)})${if (light) " light → ${prefs.quickModel}" else ""}")
        AudioDiag.log("turn", "route ${mode.name.lowercase()} (${if (continuing) "continuing task" else RequestRoute.why(request)}) text=«${TurnText.clip(request)}»")
        // جواب نهایی روی اتصال Live گرم گفته شود (نه setup تازه بعد از فکر مدل)
        if (mode == RequestRoute.Mode.TASK) service.speaker.prewarm()

        var lockChecked = false
        for (step in 1..maxSteps) {
            service.overlay.setStep(step, maxSteps)
            val quick = mode == RequestRoute.Mode.QUICK
            // ۲.۳۲.۱۰ §14 (LockedPath): کار روی صفحه پشت قفل ⇒ یک بار «اول قفل گوشی رو باز کن» و ادامه بعد از باز شدن
            if (!quick && !lockChecked) {
                lockChecked = true
                val locked = UnlockGate.locked(service)
                if (LockedPath.decide(LockedPath.Need.SCREEN, locked, false) == LockedPath.D.ASK_UNLOCK) {
                    service.speaker.log("lock: screen task while locked → asking to unlock once")
                    AudioDiag.log("security", "locked path: screen task «${TurnText.clip(request)}» → ${LockedPath.UNLOCK_TEXT}")
                    service.notifyStep(LockedPath.UNLOCK_TEXT)
                    service.speaker.speak(LockedPath.UNLOCK_SPOKEN)
                    val ok = UnlockGate.request(service)
                    AudioDiag.log("security", "locked path: ${if (ok) "unlocked → continuing" else "still locked → stopped"}")
                    if (!ok && LockedPath.decide(LockedPath.Need.SCREEN, UnlockGate.locked(service), true) == LockedPath.D.REFUSE) {
                        narrator.finalStarted(); memEnd(memOn, LockedPath.REFUSE_TEXT, success = false)
                        service.onReply(LockedPath.REFUSE_TEXT, success = false); return
                    }
                }
            }
            val stepStart = contents.length()
            val stepUserText = firstUserText

            AckTiming.markStep(step)
            val tRead = System.currentTimeMillis()
            var state = if (quick) quickState() else service.readScreen()
            // تپ زده شد ولی صفحه هنوز همان است (لیست از شبکه دیر پر می‌شود): یک بار دیگر کمی صبر و دوباره خواندن
            if (!quick && prevSnap != null && lastCalls.any { it.first.name in setOf("tap", "tap_xy", "long_press") } && state.snap.fingerprint() == prevSnap!!.fingerprint()) {
                service.waitForUiIdle(400, 1200, needEvent = true)
                state = service.readScreen()
            }
            val inOwnApp = !quick && state.packageName == service.packageName
            // اسکرین‌شات فقط بعد از اقدامی که صفحه را عوض کرده یا بعد از خطا؛ قدم اول فقط وقتی کار درباره‌ی خود صفحه است
            val fp = state.snap.fingerprint()
            val acted = lastCalls.any { it.first.name !in readOnly && it.first.name != "escalate" }
            val needShot = !quick && ShotPolicy.needInTask(prefs.sendScreenshot, state.hasPasswordField, inOwnApp, fp, lastShotFp,
                lastResult.startsWith("خطا") || lastResult.startsWith("STALE"), acted, firstTaskLook, aboutScreen)
            if (!quick) firstTaskLook = false
            val shot = if (needShot) service.captureScreenshotBase64(ShotPolicy.MAX_W, ShotPolicy.QUALITY) else null
            if (shot != null) lastShotFp = fp
            val readMs = System.currentTimeMillis() - tRead

            val parts = JSONArray()
            lastCalls.forEach { (lc, res) ->
                val fr = JSONObject().put("name", lc.name).put("response", JSONObject().put("result", res))
                lc.id?.let { fr.put("id", it) }
                parts.put(JSONObject().put("functionResponse", fr))
            }
            val obs = StringBuilder()
            if (firstUserText.isNotEmpty()) { obs.append(firstUserText).append("\n\n"); firstUserText = "" }
            obs.append(StepLabels.modelHeader(step, maxSteps))
            // خلاصه‌ی تغییر صفحه نسبت به قدم قبل (ScreenDiff)
            if (quick) {
                obs.append("(صفحه فرستاده نشده؛ اگر لازم است escalate بزن.)")
            } else {
                if (prevSnap != null && lastCalls.any { it.first.name !in readOnly }) obs.append("نتیجه‌ی اقدام قبلی روی صفحه: ").append(ScreenDiff.summarize(prevSnap, state.snap)).append('\n')
                prevSnap = state.snap
                if (inOwnApp) obs.append("کاربر الان داخل اپ ولورا (صفحه‌ی گفت‌وگو) است. اگر کار به گوشی نیاز دارد open_app یا global_action(home) بزن؛ اگر فقط سؤال یا گپ است، مستقیم finish کن.\n")
                else obs.append(state.description).append(appNotes(state))
            }
            if (state.hasPasswordField) obs.append("\n(فیلد رمز روی صفحه است؛ اسکرین‌شات فرستاده نشد.)")
            if (step > 1) tried.block().takeIf { it.isNotBlank() }?.let { obs.append("\n\n").append(it) }
            parts.put(JSONObject().put("text", obs.toString()))
            if (shot != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", shot)))
            contents.put(JSONObject().put("role", "user").put("parts", parts))

            // ۲.۳۲.۱۱ §25 (WaitText): متن «در حال فکر» روی صفحه نیست؛ انتظار = انیمیشن اُرب
            service.overlay.setStatus(WaitText.THINKING)
            service.notifyStep(WaitText.THINKING)
            val t0 = System.currentTimeMillis()
            val ticker = kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext).launch {
                // ۲.۳۲.۹ §10 (WaitSpeech): هرگز «دارم فکر می‌کنم»؛ یک بوق نرم (اُرب در حال کار است) و فقط برای کار روی گوشی بعد از ۴ ثانیه یک «یه لحظه»
                // در کل همین نوبت (نه هر قدم). تنها جای تصمیم صدای انتظار.
                var lastStatus = 0L
                while (true) {
                    delay(200)
                    val now = System.currentTimeMillis()
                    val blocked = !narrate || narrator.isFinal || service.speaker.isSpeaking || service.duplexMuted || service.inPhoneCall() || service.actions.calls.hasDialed
                    when (WaitSpeech.decide(now - turnStart, waitPhoneTask, waitToneDone, waitAckDone, blocked)) {
                        WaitSpeech.Act.TONE -> { waitToneDone = true; Sounds.waitTone(service) }
                        WaitSpeech.Act.ACK -> { waitAckDone = true; waitToneDone = true; service.speaker.speakAck() }
                        WaitSpeech.Act.NONE -> {}
                    }
                    if (now - lastStatus < 1000) continue
                    lastStatus = now
                    val sec = (System.currentTimeMillis() - t0) / 1000
                    val msg = WaitText.tick(sec)
                    if (msg.isNotEmpty()) { service.overlay.setStatus(msg); service.notifyStep(msg) }
                }
            }
            val model = ModelRoute.model(quick, light, prefs.quickModel, prefs.model)
            val turn = try {
                if (quick) gemini.generate(quickSystem, trimmed(contents, head), Tools.quickDeclarations, model, ThinkingPolicy.Want.MINIMAL, QUICK_MAX_TOKENS, quick = true)
                else if (light) gemini.generate(system, trimmed(contents, head), Tools.declarations, model, ThinkingPolicy.Want.MINIMAL)
                else gemini.generate(system, trimmed(contents, head), Tools.declarations, model, ThinkingPolicy.taskWant(prefs.thinking))
            } catch (e: GeminiException) {
                // ۲.۳۲.۱۴ §49: هیچ مدلی جواب نداد (5xx/بی‌پاسخی) ⇒ یک جمله‌ی کوتاه و صادق
                if (e.message == ModelRace.DOWN_SHOWN) {
                    // ۲.۳۲.۱۵ §70 (ModelDown): جمله‌ی آخر درخواست خودش دستور محلی است ⇒ همان، بی مدل (فقط گام اول، یک بار)
                    val clause = CommandClause.of(request)
                    if (step == 1 && ModelDown.rerun(request, clause, hint, localFast(clause) != null || localCall(clause) != null)) {
                        service.speaker.log("route: models down (5xx) → local command from the last clause (§70)")
                        runInner(clause, fromApp, "$hint ${ModelDown.MARK}".trim(), memOn); return
                    }
                    narrator.finalStarted(); memEnd(memOn, ModelRace.DOWN_SHOWN, success = false)
                    service.onReply(ModelRace.DOWN_SHOWN, ModelRace.DOWN_SHOWN, success = false); return
                }
                if (!e.quotaToday) throw e
                // همه‌ی مدل‌های زنجیره امروز تمام شده‌اند: یک جمله‌ی کوتاه
                narrator.finalStarted()
                memEnd(memOn, ModelQuota.TODAY_TEXT, success = false)
                service.onReply(ModelQuota.TODAY_TEXT, ModelQuota.TODAY_SPEECH, success = false)
                return
            } finally { ticker.cancel() }
            StageTiming.app.model(System.currentTimeMillis() - t0)
            service.speaker.log("latency: step $step ${mode.name.lowercase()}${if (light) "(light)" else ""} ${gemini.lastModel.ifBlank { model }} model=${System.currentTimeMillis() - t0}ms screen=${readMs}ms${if (shot != null) " +shot" else ""} total=${System.currentTimeMillis() - turnStart}ms")
            contents.put(turn.rawContent)

            val calls = turn.calls
            if (light && !ModelRoute.staysLight(calls.map { it.name })) {
                light = false
                service.speaker.log("route: light → full task model (${calls.joinToString(",") { it.name }})")
            }
            // مسیر سریع ولی مدل صفحه می‌خواهد: همین نوبت، بی‌سؤال، با صفحه و ابزارهای کامل ادامه
            if (quick && calls.any { it.name == "escalate" || it.name !in Tools.QUICK_TOOLS }) {
                service.speaker.log("route: quick → task (${calls.joinToString(",") { it.name }}: model asked for the screen)")
                AckTiming.markRoute()
                while (contents.length() > stepStart) contents.remove(contents.length() - 1)
                firstUserText = stepUserText
                mode = RequestRoute.Mode.TASK
                ModelHistory.forOtherModel(contents)
                continue
            }
            val singleStep = calls.any { it.name == "finish" || it.name == "ask_user" }
            // §118: جواب متنی بی ابزار بعد از کار روی گوشی هم ادعای پایان است (مگر سؤال باشد)
            val goalFb = if (calls.isEmpty()) goalTextOnly(turn.text, memOn, request) else null
            if (goalFb != null) {
                if (goalFb.isEmpty()) return
                firstUserText = goalFb; lastCalls = emptyList(); lastResult = ""
                continue
            }
            if (calls.isEmpty()) {
                narrator.finalStarted()
                // پاسخ بی‌ابزار و بی‌متن: پیام روشن به‌جای خطای کلی
                if (turn.text.isBlank()) { TurnFallback.log(TurnFallback.Drop.MODEL_EMPTY); memEnd(memOn, TurnFallback.MODEL_EMPTY, success = false); service.onReply(TurnFallback.MODEL_EMPTY, TurnFallback.MODEL_EMPTY_SPOKEN, success = false) }
                else if (unbackedClaim(turn.text, turnStart, memOn)) {}
                else { memEnd(memOn, turn.text); service.onReply(turn.text) }
                return
            }

            val results = mutableListOf<Pair<FunctionCall, String>>()
            var stopBatch = false
            var lastName = ""
            var changedScreen = false
            // محافظ گره‌ی کهنه: بعد از هر اقدام تغییردهنده در همین نوبت، اقدام‌های بعدی اعتبارسنجی می‌شوند
            var screenTouched = false
            val snapBefore = state.snap.fingerprint()
            for ((i, call) in calls.withIndex()) {
                if (i >= 3) stopBatch = true
                // بعد از یک اقدام یک‌قدمیِ موفق (پخش آهنگ، باز کردن لینک، دوربین…) اجازه‌ی finish در همان نوبت (از دروازه‌ی مدرک هم رد می‌شود)
                val quickFinish = stopBatch && call.name == "finish" && lastName in oneStep &&
                    results.lastOrNull()?.second?.let { !it.startsWith("خطا") && !it.startsWith("رد") && it != ActionExecutor.REJECTED && !it.startsWith("NOT_") && !it.startsWith("STALE") } == true
                if (stopBatch && !quickFinish) { results.add(call to "اجرا نشد؛ صفحه عوض شده، دوباره نگاه کن."); continue }
                // ادعای «انجام شد/ذخیره شد» بدون دیدن نتیجه پذیرفته نمی‌شود: بعد از تپ/تایپ/کشیدن اول صفحه‌ی تازه خوانده شود
                if (call.name == "finish" && changedScreen) {
                    results.add(call to "finish پذیرفته نشد: همین الان روی صفحه کاری کردی و نتیجه‌اش را ندیده‌ای. صفحه‌ی تازه را ببین؛ فقط اگر نشانه‌ی انجام شدن (فایل ذخیره‌شده، پیام «ذخیره شد/Saved»، پیام فرستاده‌شده…) روی صفحه هست finish کن، وگرنه ادامه بده (مثلاً دکمه‌ی ذخیره/Save/Done را بزن) یا بپرس.")
                    stopBatch = true
                    continue
                }
                if (call.name == "finish" || call.name == "ask_user") {
                    narrator.finalStarted()
                    // اگر هنوز جمله‌ی say در حال پخش است، تمام شود
                    var w = 0
                    while (service.speaker.isSpeaking && w < 80) { delay(100); w++ }
                }
                when (call.name) {
                    "finish" -> {
                        val claimed = call.args.optBoolean("success", true)
                        val evidence = call.args.optString("evidence")
                        val recent = lastCalls.map { it.second } + results.map { it.second }
                        val lastAct = (results.filter { it.first.name != "say" }.lastOrNull() ?: lastCalls.filter { it.first.name != "say" }.lastOrNull())?.second ?: ""
                        val verdict = FinishGate.check(claimed, evidence, state.description, recent, phoneActions, finishRejects, lastAct.startsWith(FinishGate.VERIFIED))
                        // ۲.۳۲.۲۹ §118 (GoalGate): پایان موفق فقط با شاهدِ هر هدفی که کاربر خواسته؛ باز کردن صفحه/اپ دانلود، پخش یا ارسال نیست.
                        // بار اول: به مدل گفته می‌شود چه مانده؛ بار دوم: جواب صادق «انجام نشد» (هرگز ادعای موفقیت)
                        val goalStep = goalFinish(call, claimed, results, memOn, request)
                        if (goalStep == 2) return
                        if (goalStep == 1) { stopBatch = true; continue }
                        // موزیک: «در حال پخش» فقط با isMusicActive()==true
                        val musicTried = service.actions.music.lastVerified != null
                        if (claimed && musicTried && service.actions.music.lastVerified != true && !service.actions.music.waitPlaying(1500)) {
                            if (finishRejects == 0) {
                                finishRejects++
                                results.add(call to "finish پذیرفته نشد: موزیک الان واقعاً پخش نمی‌شود (AudioManager.isMusicActive=false). دکمه‌ی پخش یا اولین آهنگ را بزن و media_control(status) بزن؛ اگر نشد صادقانه با success=false بگو نتونستی پخش کنی.")
                                stopBatch = true; continue
                            }
                            memEnd(memOn, "نتونستم پخش رو شروع کنم.", success = false, args = call.args)
                            service.onReply("نتونستم پخش رو شروع کنم؛ اپ باز شد ولی آهنگی پخش نمی‌شه.", "نَتونِستَم پَخش رو شُروع کُنَم؛ اَپ باز شُد وَلی آهَنگی پَخش نِمی‌شه.", success = false)
                            return
                        }
                        when (verdict) {
                            FinishGate.Verdict.RETRY -> {
                                finishRejects++
                                results.add(call to "finish پذیرفته نشد: برای success=true باید evidence بدهی، یعنی متن یا المانی که همین الان روی صفحه (یا در نتیجه‌ی تأییدشده‌ی ابزار) موفقیت را نشان می‌دهد، مثلاً متن پیام فرستاده‌شده در چت، «ذخیره شد»، اسم فایل پیوست‌شده. اگر چنین نشانه‌ای نیست، بیشتر بررسی کن یا success=false بگذار.")
                                stopBatch = true; continue
                            }
                            FinishGate.Verdict.DOWNGRADE -> {
                                if (call.args.optBoolean("end_conversation", false)) service.requestSessionEnd()
                                memEnd(memOn, "مطمئن نیستم کامل انجام شده باشه.", success = false, args = call.args)
                                service.onReply("مطمئن نیستم کامل انجام شده باشه؛ نشونه‌ش رو روی صفحه ندیدم. یه نگاه بنداز.",
                                    "مُطمَئِن نیستَم کامِل اَنجام شُدِه باشه؛ نِشونه‌ش رو رویِ صَفحه نَدیدَم. یه نِگاه بِنداز.", success = false)
                                return
                            }
                            FinishGate.Verdict.ACCEPT -> {}
                        }
                        if (call.args.optBoolean("end_conversation", false)) service.requestSessionEnd()
                        // ۲.۳۲.۱۱ §18: آخرین اقدام واقعی ناموفق بود ولی مدل success=true گفت ⇒ جمله و موفقیت از نتیجه‌ی ابزار
                        ToolOutcome.finish(claimed, StepLabels.clean(call.args.optString("message")), call.args.optString("speech"), lastAct.takeIf { it.isNotBlank() })?.let { (t, sp, ok) ->
                            AudioDiag.log("turn", "finish claimed success after a failed action → «${TurnText.clip(t)}» (success=$ok)")
                            memEnd(memOn, t, success = ok, args = call.args)
                            service.onReply(t.trim(), sp, success = ok, userText = request)
                            return
                        }
                        val msg = StepLabels.clean(call.args.optString("message")).ifBlank { "انجام شد." }
                        if (unbackedClaim(msg + " " + call.args.optString("speech"), turnStart, memOn)) return
                        val sp = call.args.optString("speech")
                        // همان جمله‌ای که say همین الان گفت دوباره گفته نشود (فقط نوشته می‌شود)
                        val repeat = spoken.alreadySaid(sp.ifBlank { msg }) || spoken.alreadySaid(msg)
                        if (repeat) service.speaker.log("finish: same as say → not spoken twice")
                        memEnd(memOn, msg, success = claimed, args = call.args)
                        // ۲.۳۲.۸ قانون ۵ (QuickSpeech): جواب گفتاری مسیر سریع کوتاه؛ متن کامل همان‌طور نوشته/نمایش داده می‌شود
                        val spQ = if (quick) QuickSpeech.fit(sp.ifBlank { msg }).also { f -> f.why?.let { AudioDiag.log("turn", "quick speech shortened ($it): «${TurnText.clip(f.text)}»") } }.text else sp
                        service.onReply(msg, spQ, speak = !repeat, success = claimed, tone = Tone.of(call.args.optString("tone")), userText = request)
                        return
                    }
                    "ask_user" -> {
                        pending = contents; pendingCall = call; pendingAt = System.currentTimeMillis(); pendingHead = head
                        // ۲.۳۲.۱۲ §33 (ContinueModel): سؤالِ مدل سبک (مسیر سریع یا light) با همان مدل سبک جواب می‌گیرد
                        pendingLight = ContinueModel.light(askedInQuick = quick, askedLight = light)
                        val q = StepLabels.clean(call.args.optString("question"))
                        val qs = call.args.optString("speech")
                        val repeat = spoken.alreadySaid(qs.ifBlank { q }) || spoken.alreadySaid(q)
                        memEnd(memOn, q, asked = true, args = call.args)
                        service.onReply(q, qs, speak = !repeat, tone = Tone.of(call.args.optString("tone")) ?: Tone.CURIOUS, userText = request)
                        return
                    }
                }
                val desc = StepLabels.clean(if (call.name == "say") call.args.optString("text") else call.args.optString("description").ifBlank { call.name })
                service.overlay.setStatus(desc)
                service.notifyStep(desc)
                // گزارش صوتی کوتاه (فقط صدا) در تغییرهای معنادار، با فاصله و بی‌تکرار (WorkNarrator)
                // ۲.۳۲.۹ §10: گزارش میانه‌ی کار گفته نمی‌شود (WaitSpeech.narration ⇒ null)؛ فقط روی صفحه/اعلان
                if (narrate && WorkNarrator.narrateStep(quick) && call.name != "say" && !service.speaker.isSpeaking && !service.inPhoneCall()) {
                    val phrase = WaitSpeech.narration(WorkNarrator.phraseFor(call.name, call.args))
                    if (!service.duplexMuted && narrator.shouldSay(phrase, System.currentTimeMillis(), singleStep)) service.speaker.speak(phrase!!)
                }
                // ۲.۳۲.۱۴ §61: اولین اقدام واقعی این کار ⇒ رونویسی دوم موازی (اگر رفته) پیش از آن
                if (call.name !in setOf("say", "finish", "ask_user", "escalate", "wait") && plainMismatch(request, memOn)) return
                // ۲.۳۲.۹ §8 (ActionAgreement): اقدام باید از متن نهایی همین نوبت درآمدنی باشد؛ وگرنه هیچ اجرایی و یک سؤال
                val agree = ActionAgreement.decide(request, service.lastQuestion(), call.name, call.args,
                    task = listOfNotNull(if (continuing) pendingQuestionSnap else null, if (continuing) pendingRequestSnap else null, agreementTask).joinToString(" ").ifBlank { null })
                if (agree is ActionAgreement.Verdict.Mismatch) {
                    AudioDiag.log("action", "agreement: ${call.name}(${call.args.optString("action").ifBlank { call.args.optString("query").take(30) }}) vs «${TurnText.clip(request)}» → NOT executed (${agree.why}); ask «${agree.question}»")
                    service.speaker.log("action: ${call.name} not executed — does not match the transcript (${agree.why}); asked once")
                    narrator.finalStarted(); memEnd(memOn, agree.question, success = false)
                    service.askAgreement(agree.question, agree.spoken, agree.canonical)
                    return
                }
                // اگر اقدام قبلی همین نوبت صفحه را واقعاً عوض کرده، اقدام‌های بعدی (که روی صفحه‌ی قدیمی انتخاب شده‌اند) اجرا نمی‌شوند
                if (screenTouched && call.name in screenChanging) {
                    val now = service.readScreen()
                    if (now.packageName != state.packageName || (now.snap.fingerprint() != snapBefore && call.name != "tap" && call.name != "long_press")) {
                        results.add(call to ActionExecutorTexts.STALE); stopBatch = true; continue
                    }
                }
                // say تکراری در همین کار (مدل گاهی هر نوبت همان جمله را می‌فرستد) دوباره گفته نمی‌شود
                if (call.name == "say") {
                    val st = call.args.optString("text")
                    if (spoken.alreadySaid(st)) { results.add(call to "گفته شد."); continue }
                    spoken.noteSaid(st)
                    narrator.noteSaid(st, System.currentTimeMillis())
                }
                val res = try {
                    // ۲.۲۴: لمس/تایپ وسط کار قطع نمی‌شود؛ لغو/اصلاحِ کاربر بعد از همین قدم (مرز امن) اعمال می‌شود
                    StepGuard.run(call.name) { service.actions.execute(call, state, afterChange = screenTouched) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "خطا: ${e.message}"
                }
                results.add(call to res)
                noteTaskTool(call.name, res)
                if (call.name != "say") tried.add(call.name, targetOf(call, state), res)
                log(call.name, state.packageName, res, call.args, desc)
                memTool(memOn, call, res)
                if (call.name == "say") continue
                if (call.name !in readOnly) { lastPhoneActionAt = System.currentTimeMillis(); phoneActions = true }
                if (call.name in screenChanging || (call.name == "global_action" && call.args.optString("action") == "back")) { changedScreen = true; screenTouched = true }
                lastName = call.name
                // فقط type_text + تپ ارسال با هم؛ بعد از هر تپ/کشیدن/اسکرول، اول صفحه‌ی تازه دیده شود
                if (call.name in screenChanging && call.name != "type_text") stopBatch = true
                if (res.startsWith("خطا") || res.startsWith("رد") || res.startsWith("STALE") || res.startsWith("NEED_") || res.startsWith("AMBIGUOUS") || res.startsWith("MULTIPLE") || res == ActionExecutor.REJECTED ||
                    call.name in batchEnders) stopBatch = true
                else if (calls.size > 1 && call.name in screenChanging) service.waitForUiIdle(200, 1200, needEvent = false)
            }
            // اگر مدل چند تابع فرستاد ولی بعضی اجرا نشدند (بعد از finish و ...)، برایشان هم پاسخ بده
            lastCalls = results
            lastResult = results.lastOrNull()?.second ?: ""
            // ۲.۲۵.۲: آهنگ روی گوشی نیست: یک سؤال کوتاه محلی (نه مدل سنگین با لمس روی صفحه)
            results.firstOrNull { SongOffer.isLocalNotFound(it.first.name, it.second) }?.let { (c, r) ->
                val q = SongOffer.queryOf(r) ?: ArtistNames.normalize(c.args.optString("query"))
                val pkgs = SongOffer.PREFERRED.filter { service.apps.installed(it) }.take(2)
                val labels = pkgs.associateBy { service.apps.label(it) }
                val (t, sp) = SongOffer.question(q, labels.keys.toList())
                service.speaker.log("route: local song not found → ${if (labels.isEmpty()) "no online app installed" else "asking (${labels.keys.joinToString("/")})"} (no model call)")
                narrator.finalStarted()
                if (labels.isEmpty()) { memEnd(memOn, t, success = false); service.onReply(t, sp, success = false); return }
                songOffer = SongOffer.Offer(q, labels.keys.toList(), System.currentTimeMillis())
                memEnd(memOn, t, asked = true)
                service.onReply(t, sp)
                return
            }
            // مسیر سریع دقیقاً یک فراخوانی است: یا جواب محلی و پایان، یا رفتن به مسیر کار (QuickTurn)
            // §118: جواب محلی مسیر سریع وقتی هدفی هنوز شاهد ندارد ⇒ ادامه در مسیر کار (quickNext)
            if (quick) when (quickNext(results)) {
                QuickTurn.Next.REPLY_LOCAL -> {
                    narrator.finalStarted()
                    val last = results.last().second
                    // ۲.۳۲.۱۱ §18: تماس موفق ⇒ همان جمله‌ی تماس («دارم به X زنگ می‌زنم.»)؛ نه متن توضیحی برنامه
                    val lastCall = results.last().first
                    if (lastCall.name == "place_call" || lastCall.name == "smart_call") {
                        CallIntent.reply(CallIntent.Call(service.actions.comm.lastTarget?.name ?: lastCall.args.optString("who"), lastCall.args.optString("goal")), last, ActionExecutor.REJECTED)?.let { rep ->
                            memEnd(memOn, rep.text, success = rep.success)
                            service.onReply(rep.text, rep.speech, speak = rep.speak, success = rep.success)
                            return
                        }
                    }
                    val msg = if (last.startsWith(FinishGate.VERIFIED)) ToolOutcome.of(last).line ?: "انجام شد." else "انجام شد."
                    memEnd(memOn, msg)
                    // ۲.۳۲.۹ (ActionReply): پخش تأییدشده بی گفتار، بقیه کوتاه (QuickSpeech)
                    val spA = ActionReply.spoken(results.last().first.name, last.startsWith(FinishGate.VERIFIED), msg)
                    service.onReply(msg, if (msg == "انجام شد.") "اَنجام شُد." else spA, speak = spA != null)
                    return
                }
                QuickTurn.Next.REPLY_FAILED -> {
                    // ۲.۳۲.۱۱ §18: نتیجه‌ی ناموفق با جمله‌ی خودش (لاگ ۲۳:۴۸:۰۱: SIM_UNANSWERED ⇒ «انجام شد.»)
                    narrator.finalStarted()
                    val line = QuickTurn.failedLine(results.map { it.first.name to it.second })
                    AudioDiag.log("turn", "tool outcome FAILED → «${TurnText.clip(line)}» (no model call)")
                    memEnd(memOn, line, success = false)
                    service.onReply(line, if (line == ToolOutcome.FAILED_LINE) ToolOutcome.FAILED_SPOKEN else null, success = false)
                    return
                }
                QuickTurn.Next.REJECTED -> {
                    // کاربر تأیید را رد کرد (پیامش همان‌جا گفته شده)
                    narrator.finalStarted()
                    memEnd(memOn, "انجام نشد.", success = false)
                    service.onReply("انجام نشد.", speak = false, success = false)
                    return
                }
                QuickTurn.Next.CALL_FALLBACK -> {
                    narrator.finalStarted()
                    val (msg, sp) = QuickTurn.fallbackReply(results.first { it.second.startsWith("SMART_CALL_UNAVAILABLE") }.second)
                    memEnd(memOn, msg, success = false)
                    service.onReply(msg, sp, success = false)
                    return
                }
                QuickTurn.Next.CALL_BLOCKED -> {
                    narrator.finalStarted()
                    val msg = if (results.any { it.second.startsWith(CallGuard.ALREADY_CALLED) }) "تماس همین الان گرفته شده؛ دوباره زنگ نمی‌زنم." else "دستور تماسی نشنیدم؛ زنگ نزدم."
                    memEnd(memOn, msg, success = false)
                    service.onReply(msg, success = false)
                    return
                }
                QuickTurn.Next.CALL_SENT -> {
                    narrator.finalStarted()
                    val rep = CallIntent.reply(CallIntent.Call("", ""), "NOT_CONFIRMED", ActionExecutor.REJECTED)!!
                    memEnd(memOn, rep.text, success = false)
                    service.onReply(rep.text, rep.speech, success = false)
                    return
                }
                QuickTurn.Next.TASK -> {
                    val why = results.firstOrNull { it.first.name in quickHandoff }?.first?.name ?: results.lastOrNull()?.second?.substringBefore(':')?.take(40) ?: "?"
                    // ۲.۲۵: کدام ابزار و چه نتیجه‌ای کار را به مسیر صفحه برد (عیب‌یابی «چرا اپ موزیک باز شد»)
                    // ۲.۲۵.۱: نتیجه فقط یک سؤال/انتخاب لازم دارد (MULTIPLE، NOT_FOUND…): همان مدل سریع، بی اسکرین‌شات
                    light = ModelRoute.lightFollowUp(results.map { it.first.name to it.second }, quickHandoff)
                    if (light) firstTaskLook = false
                    service.speaker.log("route: quick → task (follow-up: $why)${if (light) " light → ${prefs.quickModel}" else ""} ${RouteLog.detail(results.map { it.first.name to it.second })}")
                    AckTiming.markRoute()
                    mode = RequestRoute.Mode.TASK
                    ModelHistory.forOtherModel(contents)
                }
            }
            // به‌جای تأخیر ثابت: صبر تا رویداد تغییر پنجره/محتوا و آرام شدن رابط (با سقف)
            // صبر تا آرام شدن صفحه (رویداد + سکوت، با سقف ۲٫۵-۳ ثانیه) تا مدل نیمه‌ی صفحه را نبیند (Settle)
            if (lastName.isNotEmpty()) Settle.after(lastName).let { (q, cap, ev) -> service.waitForUiIdle(q, cap, needEvent = ev) }
        }
        narrator.finalStarted()
        memEnd(memOn, StepLabels.maxReached.first, success = false)
        service.onReply(StepLabels.maxReached.first, StepLabels.maxReached.second, success = false)
    }

    private data class Offer(val prevRequest: String)

    private class SlotPending(val slots: MessageSlots.Slots, val ask: MessageSlots.Ask, val at: Long)
    @Volatile private var slotPending: SlotPending? = null

    /** §61: رونویسی دوم موازی با متن اجرا ناهم‌خوان ⇒ یک سؤال و true (هیچ اقدامی) */
    private suspend fun plainMismatch(request: String, memOn: Boolean): Boolean {
        if (service.turnPlainLater == null) return false
        val q = service.plainCheck(request) ?: return false
        narrator.finalStarted(); memEnd(memOn, q.second, success = false)
        service.askAgreement(q.second, q.second, q.first)
        return true
    }

    /** §48: سؤال متن پیامِ باز (محلی [bodyAsk] یا ask_user مدل) + درخواست پیامِ بی‌متن ⇒ درخواست کامل؛ وگرنه null */
    @Volatile private var bodyAsk: Triple<String, String, Long>? = null
    private fun bindBody(answer: String): String? {
        val now = System.currentTimeMillis()
        val local = bodyAsk?.takeIf { now - it.third < 120_000L }
        bodyAsk = null
        val modelQ = pendingCall?.takeIf { it.name == "ask_user" && now - pendingAt < PENDING_MS }?.args?.optString("question")?.takeIf { it.isNotBlank() }
        val q = local?.first ?: modelQ ?: return null
        val task = local?.second ?: taskRequest
        val cancel = CancelRule.decide(answer, pendingQuestion = true) == CancelRule.Kind.CANCEL
        val other = MessageBody.parse(answer) != null || CallIntent.parse(answer) != null || ActionSafety.isAction(answer)
        val full = MessageBody.bind(q, task, answer, cancel, other) ?: return null
        AudioDiag.log("turn", "message body bound (§48): «${TurnText.clip(answer)}» → «${TurnText.clip(full)}» (${if (local != null) "local" else "model"} question)")
        if (local == null) clearPending()
        return full
    }

    /** null = سؤال پرسیده شد (یا لغو شد) و این نوبت تمام است؛ وگرنه درخواست (کامل‌شده) */
    private fun slotGate(request: String, memOn: Boolean): String? {
        val now = System.currentTimeMillis()
        slotPending?.let { sp ->
            slotPending = null
            if (now - sp.at < 120_000L && CallNorm.mentionsCall(request).not() && MessageSlots.parse(request) == null) {
                if (CancelRule.decide(request, pendingQuestion = true) == CancelRule.Kind.CANCEL) { schedReply(memOn, "باشه.", null, success = false); return null }
                val full = MessageSlots.complete(sp.slots, sp.ask, request)
                AudioDiag.log("turn", "message slot ${sp.ask.name.lowercase()} answered → «${TurnText.clip(full)}»")
                return if (askSlotIfMissing(full, memOn) == SLOT_ASKED) null else full
            }
        }
        return if (askSlotIfMissing(request, memOn) == SLOT_ASKED) null else request
    }
    private val SLOT_ASKED = "\u0000asked"

    /** §48: «به سمانه پیام بده» (بی اسم پیام‌رسان، بی متن) ⇒ همین‌جا «به سمانه چی بنویسم؟»، بی مدل و پیش از باز کردن اپ */
    private fun askBodyIfMissing(request: String, memOn: Boolean): String? {
        val r = MessageBody.parse(request) ?: return null
        if (r.body != null) return null
        val timed = try { ir.dastyar.agent.schedule.TaskIntentFa.analyze(request, java.time.LocalDateTime.now())?.let { it.result !is ir.dastyar.agent.schedule.TimeExprFa.Result.None } ?: false } catch (_: Exception) { false }
        if (timed) return null
        val (q, sp) = MessageBody.question(r.recipient)
        bodyAsk = Triple(q, request, System.currentTimeMillis())
        service.speaker.log("route: local message body question (no text yet, app not opened)")
        schedReply(memOn, q, sp, asked = true)
        return SLOT_ASKED
    }

    /** پیام ناقص ⇒ یک سؤال و [SLOT_ASKED]؛ کامل یا غیرپیام ⇒ null */
    private fun askSlotIfMissing(request: String, memOn: Boolean): String? {
        val sl = MessageSlots.parse(request) ?: return askBodyIfMissing(request, memOn)
        val timed = try { ir.dastyar.agent.schedule.TaskIntentFa.analyze(request, java.time.LocalDateTime.now())?.let { it.result !is ir.dastyar.agent.schedule.TimeExprFa.Result.None } ?: false } catch (_: Exception) { false }
        if (timed) return null
        val miss = MessageSlots.missing(sl)
        if (miss == MessageSlots.Ask.NONE) return null
        val (q, sp) = MessageSlots.question(sl, miss)
        slotPending = SlotPending(sl, miss, System.currentTimeMillis())
        service.speaker.log("route: local message slot question (${miss.name.lowercase()} missing, app not opened yet)")
        schedReply(memOn, q, sp, asked = true)
        return SLOT_ASKED
    }

    /**
     * ۲.۲۸.۱: مدل گفت «زنگ می‌زنم/زمان‌بندی کردم» ولی نتیجه‌ی تأییدشده‌ی ابزار نیست → شکست؛ اول مسیر محلی روی درخواست اصلی،
     * وگرنه جواب صادقانه. true = جواب داده شد (ادعای مدل گفته نشد).
     */
    private suspend fun unbackedClaim(text: String, turnStart: Long, memOn: Boolean): Boolean {
        val kind = ClaimGuard.unbacked(text, service.actions.calls.hasDialed, service.actions.sched.lastCreatedAt >= turnStart) ?: return false
        val req = service.actions.calls.request.ifBlank { service.currentRequest }
        // ۲.۳۲.۱۴ §45 (ClaimScope): نگهبان فقط وقتی خود نوبت همان کار را خواسته (diag 66–79: سؤال توانایی ⇒ «زمان‌بندی نشد»)
        val turnReq = listOf(taskRequest, service.currentRequest).firstOrNull { !it.isNullOrBlank() }.orEmpty()
        if (!ClaimScope.applies(if (kind == ClaimGuard.Kind.SCHEDULE) ClaimScope.Kind.SCHEDULE else ClaimScope.Kind.CALL, turnReq)) {
            AudioDiag.log("schedule", "model mentioned ${kind.name.lowercase()} but the turn did not ask for it → reply kept (§45)")
            return false
        }
        val a = try { ir.dastyar.agent.schedule.ScheduleIntent.analyze(req, java.time.LocalDateTime.now()) } catch (_: Exception) { null }
        AudioDiag.log("schedule", "model claimed ${kind.name.lowercase()} without a tool result → ${if (a?.parsed != null) "local schedule" else if (a?.immediate != null) "local call" else "honest failure"} (${a?.logLine() ?: "no parse"})")
        a?.parsed?.let { p -> val (done, _) = runSchedule(p.call, p.found, p.result, 0, req, memOn, a.sim); if (done) return true }
        a?.immediate?.let { ci ->
            val call = FunctionCall(null, ci.tool, JSONObject().put("who", ci.who).apply { if (ci.smart) put("goal", ci.goal) })
            val r = try { service.actions.execute(call, quickState()) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
            log(call.name, service.foregroundPackage() ?: "", r)
            CallIntent.reply(ci, r, ActionExecutor.REJECTED)?.let { rep -> narrator.finalStarted(); memEnd(memOn, rep.text, success = rep.success); service.onReply(rep.text, rep.speech, speak = rep.speak, success = rep.success); return true }
        }
        val t = if (kind == ClaimGuard.Kind.SCHEDULE) "زمان‌بندی نشد؛ متوجه نشدم دقیقاً کِی و به کی. مثلاً بگو «ساعت هفت و نیم به مامانم زنگ بزن»."
            else "زنگ نزدم؛ متوجه نشدم به کی. مثلاً بگو «به مامانم زنگ بزن»."
        narrator.finalStarted(); memEnd(memOn, t, success = false)
        service.onReply(t, if (kind == ClaimGuard.Kind.SCHEDULE) "زَمان‌بَندی نَشُد؛ دوباره بِگو کِی و بِه کی زَنگ بِزَنَم." else "زَنگ نَزَدَم؛ دوباره بِگو بِه کی.", success = false)
        return true
    }

    private fun schedReply(memOn: Boolean, text: String, speech: String?, success: Boolean = true, asked: Boolean = false) {
        narrator.finalStarted()
        memEnd(memOn, text, success = success, asked = asked)
        service.onReply(text, speech, success = success)
    }

    /**
     * ۲.۲۸: زمان‌بندی تماس از مسیر محلی. (پاسخ داده شد؟، یادداشت برای مدل)
     * دروازه‌ی قفل همان place_call است (مخاطب ⇒ CONTACT_CALL، شماره‌ی خام ⇒ UNLOCK)؛ کارت تأیید همیشه نشان داده می‌شود.
     */
    private suspend fun runSchedule(call: CallIntent.Call, found: ir.dastyar.agent.schedule.TimeExprFa.Found, res: ir.dastyar.agent.schedule.TimeExprFa.Result,
                                    choice: Int, request: String, memOn: Boolean, simRef: SimChoice.Ref? = null): Pair<Boolean, String?> {
        when (res) {
            is ir.dastyar.agent.schedule.TimeExprFa.Result.Ask -> {
                schedPending = SchedPending(call, found, null, emptyList(), request, res.kind, System.currentTimeMillis())
                schedReply(memOn, res.question, res.speech, asked = true); return true to null
            }
            is ir.dastyar.agent.schedule.TimeExprFa.Result.Past -> {
                schedPending = SchedPending(call, found, null, emptyList(), request, ir.dastyar.agent.schedule.TimeExprFa.AskKind.NEED_TIME, System.currentTimeMillis())
                schedReply(memOn, "این ساعت امروز گذشته؛ برای کِی زمان‌بندی کنم؟", "این ساعَت اِمروز گُذَشته؛ بَرایِ کِی بِذارَم؟", asked = true); return true to null
            }
            ir.dastyar.agent.schedule.TimeExprFa.Result.None -> return false to null
            is ir.dastyar.agent.schedule.TimeExprFa.Result.At -> {
                service.security.gate("schedule_task", JSONObject().put("who", call.who))?.let { g ->
                    CallIntent.reply(call, g, ActionExecutor.REJECTED)?.let { rep -> schedReply(memOn, rep.text.replace("این تماس", "زمان‌بندی این تماس"), rep.speech, success = false); return true to null }
                }
                service.notifyStep("زمان‌بندی تماس…")
                val actor = if (service.currentFromApp) ir.dastyar.agent.schedule.Actor.USER_TYPED else ir.dastyar.agent.schedule.Actor.USER_VOICE
                val r = try { service.actions.sched.schedule(call, res, choice, actor, request, simRef) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
                return if (schedResult(call, found, res, r, request, memOn)) true to null
                    else false to "(برنامه برای «${call.who}» schedule_task را امتحان کرد؛ نتیجه: $r — تماس فوری نزن.)"
            }
        }
    }

    /** ۲.۲۹: زمان‌بندی کار غیرتماسی از مسیر محلی. (پاسخ داده شد؟، یادداشت برای مدل) */
    private suspend fun runTask(spec: ir.dastyar.agent.schedule.run.ScheduleActions.TaskSpec, found: ir.dastyar.agent.schedule.TimeExprFa.Found,
                                res: ir.dastyar.agent.schedule.TimeExprFa.Result, request: String, memOn: Boolean): Pair<Boolean, String?> {
        when (res) {
            is ir.dastyar.agent.schedule.TimeExprFa.Result.Ask -> {
                taskPending = TaskPending(spec, found, request, res.kind, System.currentTimeMillis())
                schedReply(memOn, res.question, res.speech, asked = true); return true to null
            }
            is ir.dastyar.agent.schedule.TimeExprFa.Result.Past -> {
                taskPending = TaskPending(spec, found, request, ir.dastyar.agent.schedule.TimeExprFa.AskKind.NEED_TIME, System.currentTimeMillis())
                schedReply(memOn, "این ساعت امروز گذشته؛ برای کِی بذارم؟", "این ساعَت اِمروز گُذَشته؛ بَرایِ کِی بِذارَم؟", asked = true); return true to null
            }
            ir.dastyar.agent.schedule.TimeExprFa.Result.None -> return false to null
            is ir.dastyar.agent.schedule.TimeExprFa.Result.At -> {
                if (spec.op.hasContact) service.security.gate("schedule_task", JSONObject().put("who", spec.who))?.let { g ->
                    schedReply(memOn, "برای زمان‌بندی پیام، اول قفل گوشی را باز کن.", null, success = false); AudioDiag.log("schedule", "task gate: ${g.take(30)}"); return true to null
                }
                service.notifyStep("زمان‌بندی ${spec.op.fa}…")
                val actor = if (service.currentFromApp) ir.dastyar.agent.schedule.Actor.USER_TYPED else ir.dastyar.agent.schedule.Actor.USER_VOICE
                val simRef = CallNorm.normalize(request).sim
                val r = try { service.actions.sched.scheduleTask(spec, res, 0, actor, request, simRef) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
                val fc = FunctionCall(null, "schedule_task", JSONObject().put("op", spec.op.name.lowercase()).put("who", spec.who).put("when", res.at.toString()))
                log("schedule_task", service.foregroundPackage() ?: "", r)
                memTool(memOn, fc, r)
                val sa = ir.dastyar.agent.schedule.run.ScheduleActions
                AudioDiag.log("schedule", "local task result=${r.substringBefore(':').substringBefore(' ').take(24)}")
                when {
                    r.startsWith(FinishGate.VERIFIED) -> schedReply(memOn, service.actions.sched.replyOf(r), service.actions.sched.lastSpeech)
                    r == ActionExecutor.REJECTED -> schedReply(memOn, "باشه، زمان‌بندی نکردم.", "باشه، نَذاشتَم.", success = false)
                    r.startsWith(sa.NEED_SIM) -> {
                        val q = r.removePrefix(sa.NEED_SIM + ":").substringBefore(" — ").trim()
                        schedReply(memOn, q, service.actions.sched.pendingSim?.let { SimChoice.question(it.sims, it.suggested).second } ?: q, asked = true)
                    }
                    r.startsWith(sa.FAILED_SAVE) -> schedReply(memOn, "زمان‌بندی نشد: کار ذخیره یا آلارمش ثبت نشد. دوباره بگو تا دوباره امتحان کنم.", "زَمان‌بَندی نَشُد؛ دوباره بِگو.", success = false)
                    r.startsWith("NEED_PERMISSION") -> schedReply(memOn, r.substringAfter(": ").substringBefore(". صادقانه"), null, success = false)
                    r.startsWith("NEED_TEXT") -> {
                        taskPending = null
                        return false to "(برنامه برای «${spec.who}» پیامک زمان‌دار را امتحان کرد ولی متن پیام معلوم نبود؛ با ask_user بپرس چه بنویسد و بعد schedule_task را با op=sms، text و time_text بزن.)"
                    }
                    r.startsWith("PAST") || r.startsWith("TOO_FAR") -> schedReply(memOn, "این زمان رو نمی‌تونم بذارم (گذشته، همین الان، یا بیش از یک سال بعده). کِی؟", null, success = false)
                    else -> return false to "(برنامه برای این کار زمان‌دار schedule_task با op=${spec.op.name.lowercase()} را امتحان کرد؛ نتیجه: $r — اگر MULTIPLE/NOT_FOUND است با ask_user بپرس و schedule_task را با choice/who دوباره بزن؛ همین الان پیام نفرست.)"
                }
                return true to null
            }
        }
    }

    /** ۲.۲۸.۱: نتیجه‌ی ScheduleActions.schedule → جواب محلی. true = جواب داده شد. «زمان‌بندی کردم» فقط با VERIFIED (ذخیره + آلارم + بازخوانی) */
    private suspend fun schedResult(call: CallIntent.Call, found: ir.dastyar.agent.schedule.TimeExprFa.Found?, res: ir.dastyar.agent.schedule.TimeExprFa.Result.At,
                                    r: String, request: String, memOn: Boolean): Boolean {
        val fc = FunctionCall(null, "schedule_task", JSONObject().put("who", call.who).put("when", res.at.toString()))
        log("schedule_task", service.foregroundPackage() ?: "", r)
        memTool(memOn, fc, r)
        val rows = ContactChoice.parseRows(r)
        val cand = ContactChoice.isCandidates(r)
        val sa = ir.dastyar.agent.schedule.run.ScheduleActions
        AudioDiag.log("schedule", "local result=${r.substringBefore(':').substringBefore(' ').take(24)}${if (rows.isNotEmpty()) " rows=${rows.size}${if (cand) " candidates" else ""}" else ""}")
        when {
            r.startsWith(FinishGate.VERIFIED) -> { schedReply(memOn, service.actions.sched.replyOf(r), service.actions.sched.lastSpeech) }
            r == ActionExecutor.REJECTED -> schedReply(memOn, "باشه، زمان‌بندی نکردم.", "باشه، نَذاشتَم.", success = false)
            r.startsWith(sa.NEED_SIM) -> {
                val q = r.removePrefix(sa.NEED_SIM + ":").substringBefore(" — ").trim()
                val ps = service.actions.sched.pendingSim
                val sp = ps?.let { SimChoice.question(it.sims, it.suggested).second } ?: q
                schedReply(memOn, q, sp, asked = true)
            }
            r.startsWith(sa.FAILED_SAVE) -> schedReply(memOn, "زمان‌بندی نشد: کار ذخیره یا آلارمش ثبت نشد. دوباره بگو تا دوباره امتحان کنم.", "زَمان‌بَندی نَشُد؛ دوباره بِگو.", success = false)
            rows.size >= 2 || (rows.size == 1 && cand) -> {
                val (q, qs) = ContactChoice.question(call.who, rows, cand)
                schedPending = SchedPending(call, found ?: ir.dastyar.agent.schedule.TimeExprFa.Found(), res, rows, request, null, System.currentTimeMillis())
                schedReply(memOn, q, qs, asked = true)
            }
            r.startsWith("NOT_FOUND") -> {
                // ۲.۲۸.۱: «اسم دقیق را بگو» نه؛ جواب نوبت بعد (هر شکلی از اسم) همان مخاطب حساب می‌شود
                schedPending = SchedPending(call, found ?: ir.dastyar.agent.schedule.TimeExprFa.Found(), res, emptyList(), request, null, System.currentTimeMillis(), needWho = true)
                schedReply(memOn, "«${call.who}» رو توی مخاطب‌ها پیدا نکردم؛ به چه اسمی ذخیره‌ش کردی؟", "تویِ مُخاطَب‌ها پِیداش نَکَردَم؛ بِه چه اِسمی ذَخیره‌ش کَردی؟", asked = true)
            }
            r.startsWith("NEED_PERMISSION") -> schedReply(memOn, "برای زمان‌بندی تماس، اجازه‌ی مخاطبین لازمه.", "بَرایِ زَمان‌بَندیِ تَماس، اِجازه‌یِ مُخاطَبین لازِمه.", success = false)
            r.startsWith("PAST") || r.startsWith("TOO_FAR") -> schedReply(memOn, "این زمان رو نمی‌تونم بذارم (گذشته، همین الان، یا بیش از یک سال بعده). کِی زنگ بزنم؟", null, success = false)
            else -> return false
        }
        return true
    }

    /** جواب نوبت بعد به سؤال زمان‌بندی؛ اگر ربطی نداشت (دستور تازه)، (false, null) و نوبت عادی ادامه می‌دهد */
    private suspend fun schedFollowUp(sp: SchedPending, request: String, memOn: Boolean): Pair<Boolean, String?> {
        val now = java.time.LocalDateTime.now()
        if (sp.rows.isNotEmpty() && sp.at != null) {
            return when (val p = ContactChoice.pick(request, sp.rows)) {
                is ContactChoice.Pick.Cancel -> { schedReply(memOn, "باشه، زمان‌بندی نکردم.", "باشه، نَذاشتَم.", success = false); true to null }
                is ContactChoice.Pick.Index -> runSchedule(sp.call, sp.found, sp.at, p.index, sp.request, memOn, CallNorm.normalize(sp.request).sim)
                else -> false to null
            }
        }
        // ۲.۲۸.۱: مخاطب پیدا نشده بود: جواب (هر شکلی از اسم) همان مخاطب است
        if (sp.needWho && sp.at != null) {
            val who = CallNorm.normalize(request).text.removePrefix("به ").removeSuffix(" زنگ بزن").trim()
            if (who.isBlank() || Regex("^(ولش کن|بیخیال|لغو|کنسل|نه)").containsMatchIn(FaText.norm(who))) { schedReply(memOn, "باشه، زمان‌بندی نکردم.", "باشه، نَذاشتَم.", success = false); return true to null }
            if (who.split(' ').size > 4) return false to null
            return runSchedule(sp.call.copy(who = who), sp.found, sp.at, 0, sp.request, memOn)
        }
        // ۲.۲۸.۱: «نه بابا ساعت هشت» = اصلاح زمان، نه لغو؛ لغو فقط وقتی جواب زمانی ندارد
        val fu = ir.dastyar.agent.schedule.ScheduleIntent.followUp(sp.found, request, now)
        if (fu == null && (VoiceText.yesNoVerdict(request) == "no" || Regex("^(ولش کن|بیخیال|لغو|کنسل)").containsMatchIn(FaText.norm(request)))) {
            schedReply(memOn, "باشه، زمان‌بندی نکردم.", "باشه، نَذاشتَم.", success = false); return true to null
        }
        val (f, res) = fu ?: return false to null
        if (res is ir.dastyar.agent.schedule.TimeExprFa.Result.Ask && res.kind == sp.asked) {
            schedReply(memOn, "متوجه نشدم کِی؛ کامل بگو، مثلاً «فردا ساعت ۷ عصر به ${sp.call.who} زنگ بزن».", null, success = false); return true to null
        }
        return runSchedule(sp.call, f, res, 0, sp.request, memOn)
    }

    /** ۲.۲۵.۱: تایمر/آلارم/«یه آهنگ بذار»: (فراخوانی ابزار، سازنده‌ی جواب (متن، گفتار، با صدا؟)) */
    /** ۲.۲۸: «سه روز دیگه ساعت ۹ آلارم بذار»: اپ ساعت تاریخ نمی‌گیرد → جواب صادقانه (متن، گفتار) */
    private fun localAlarmLater(request: String): Pair<String, String>? =
        (FastIntent.parse(request, now = java.time.LocalDateTime.now()) as? FastIntent.Intent.AlarmLater)?.let { FastIntent.alarmLaterReply(it) }

    private fun localFast(request: String): Pair<FunctionCall, (String) -> Triple<String, String?, Boolean>>? {
        val now = java.time.LocalDateTime.now()
        return when (val fi = FastIntent.parse(request, now.hour, now.minute, now)) {
            is FastIntent.Intent.Timer -> FunctionCall(null, "set_alarm", JSONObject().put("kind", "timer").put("seconds", fi.seconds).put("description", "تایمر")) to
                { _: String -> FastIntent.timerReply(fi.seconds).let { Triple(it.first, it.second, true) } }
            is FastIntent.Intent.Alarm -> FunctionCall(null, "set_alarm", JSONObject().put("kind", "alarm").put("hour", fi.hour).put("minute", fi.minute).put("description", "آلارم")
                .apply { if (fi.days.isNotEmpty()) put("days", JSONArray(fi.days)) }) to
                { _: String -> FastIntent.alarmReply(fi.hour, fi.minute, fi.days).let { Triple(it.first, it.second, true) } }
            // ۲.۲۸: جواب صادقانه جدا (localAlarmLater)؛ این‌جا هرگز آلارمِ روز اشتباه گذاشته نمی‌شود
            is FastIntent.Intent.AlarmLater -> null
            // آهنگ: روی خود آهنگ حرف زده نمی‌شود (مثل پخش محلیِ وسط موزیک)
            FastIntent.Intent.PlayAny -> FunctionCall(null, "play_media", JSONObject().put("query", "").put("kind", "music").put("description", "پخش آهنگ")) to
                { _: String -> Triple(LocalPlayer.title.takeIf { it.isNotBlank() }?.let { "پخش «$it»" } ?: "پخش شد.", null, false) }
            // ۲.۳۲.۶: اسکرین‌شات بی مدل (لاگ ۲.۳۲.۵: «اسکرین‌شات بگیر» به مدل و در نهایت آهنگ رسید)
            FastIntent.Intent.Screenshot -> FunctionCall(null, "global_action", JSONObject().put("action", "screenshot").put("description", "اسکرین‌شات")) to
                { _: String -> Triple("اسکرین‌شات گرفتم و توی گالری ذخیره شد.", "اسکرین‌شات گرفتم.", true) }
            null -> null
        }
    }

    /** دستور تماس محلی: خودِ درخواست، یا «آره» به پیشنهاد تماسی که جواب قبلی داده بود. */
    private fun localCall(request: String): Pair<CallIntent.Call, Offer>? {
        CallIntent.parse(request)?.let { return it to Offer("") }
        val msgs = try { DastyarApp.app.chat.messages } catch (_: Exception) { return null }
        // پیام آخر همین درخواست است؛ قبلش جواب ولورا و قبل‌تر درخواست کاربر
        val tail = msgs.takeLast(3)
        if (tail.size < 3 || tail[0].role != "user" || tail[1].role == "user") return null
        val ci = CallIntent.afterOffer(tail[0].text, tail[1].text, request, System.currentTimeMillis() - tail[1].time) ?: return null
        return ci to Offer(tail[0].text)
    }

    /** وضعیت خالی صفحه برای مسیر سریع (صفحه خوانده نمی‌شود) */
    private fun quickState(): ScreenState {
        val (w, h) = service.screenSize()
        return ScreenState(service.foregroundPackage() ?: "", emptyList(), "", false, w, h)
    }

    /** جواب محلی (متن، صدا) */
    private fun localAnswer(k: LocalFacts.Kind): Pair<String, String>? {
        val c = java.util.Calendar.getInstance()
        return when (k) {
            LocalFacts.Kind.TIME -> LocalFacts.time(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE))
            LocalFacts.Kind.DATE -> LocalFacts.date(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.DAY_OF_WEEK))
            LocalFacts.Kind.BATTERY -> service.batteryStatus()?.let { (p, ch) -> LocalFacts.battery(p, ch) }
        }
    }

    private var phoneActions = false
    private var finishRejects = 0
    // ۲.۳۲.۲۹ §118 (GoalGate): هدف‌های کار فعلی، ابزارهای اجراشده‌ی همین کار (نام، نتیجه) و شروع کار — شاهد پایان موفق.
    // همه‌ی منطق در همین تابع‌های کوچک است (نه داخل runInner: آن متد بزرگ است و هر try/catch یا synchronized تازه در آن،
    // کامپایلر Kotlin را در تبدیل coroutine به StackOverflowError می‌برد — اجرای 51322664627).
    @Volatile private var taskGoals: GoalGate.Goals = GoalGate.NONE
    private val taskTools = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    private var taskStartedAt = 0L
    private var goalRejects = 0

    /** کار تازه: هدف‌ها، ابزارها و شمارنده پاک می‌شوند */
    private fun goalsNewTask() { goalRejects = 0; taskTools.clear(); taskStartedAt = System.currentTimeMillis(); AppKnowledgeHub.newTask() }

    /** 2.32.41 §136: what earlier runs learned about the app on screen — every step while it is on screen, bounded (outside runInner: §118 note). */
    private fun appNotes(state: ScreenState): String = try {
        AppKnowledgeHub.block(service, state.packageName).let { if (it.isBlank()) "" else "\n\n$it" }
    } catch (_: Exception) { "" }

    /** هدف‌ها از متن خود کاربر (درخواست اول + جواب سؤال همان کار)؛ خروجی: یادداشت برای اولین نگاه مدل («» = چیزی نیست یا ادامه‌ی کار) */
    private fun goalsRead(continuing: Boolean, taskText: String?, request: String): String {
        taskGoals = try { GoalGate.of(if (continuing) listOfNotNull(taskText, request).joinToString("\n") else request) } catch (_: Exception) { GoalGate.NONE }
        if (taskGoals.wanted.isNotEmpty() || taskGoals.negated.isNotEmpty())
            AudioDiag.log("turn", "goals (§118): wanted=${taskGoals.wanted.joinToString("+") { it.name }.ifBlank { "-" }} refused=${taskGoals.negated.joinToString("+") { it.name }.ifBlank { "-" }}")
        if (continuing) return ""
        return GoalGate.note(taskGoals).let { if (it.isBlank()) "" else "\n$it" }
    }

    private fun noteTaskTool(name: String, res: String) { if (name != "say") taskTools.add(name to res) }

    /** §118: تصمیم GoalGate برای یک ادعای موفقیت (پخش فقط وقتی لازم است با AudioManager سنجیده می‌شود) */
    private suspend fun goalDecision(claimed: Boolean, claimText: String = ""): Pair<GoalGate.Decision, GoalGate.Evidence> {
        var ev = GoalGate.Evidence(taskTools.toList(), taskStartedAt)
        // 2.32.48 §147 c: «ویدیو رو ساختم» needs the EDIT evidence even when the request's words did not give the EDIT goal
        val taskGoals = if (claimed) GoalGate.withClaim(this.taskGoals, claimText, goalRequestText()).also {
            if (it !== this.taskGoals) AudioDiag.log("turn", "goal gate (§147): reply claims a made video → EDIT evidence required")
        } else this.taskGoals
        if (claimed && GoalGate.Goal.DOWNLOAD in taskGoals.required && !GoalGate.satisfied(GoalGate.Goal.DOWNLOAD, ev)) ev = goalBrowserLook(ev)
        if (claimed && GoalGate.Goal.PLAY in taskGoals.required && !GoalGate.satisfied(GoalGate.Goal.PLAY, ev))
            ev = ev.copy(playingNow = try { service.actions.music.waitPlaying(1500) } catch (e: CancellationException) { throw e } catch (_: Exception) { false })
        if (claimed && GoalGate.Goal.EDIT in taskGoals.required) ev = goalEditLook(ev)
        if (claimed && GoalGate.Goal.ARTIFACT in taskGoals.required && GoalGate.Goal.EDIT !in taskGoals.required && !ArtifactCheck.proven(ev.tools, taskGoals.artifact?.kind))
            ev = goalArtifactLook(ev, taskGoals.artifact?.kind ?: ArtifactCheck.Kind.VIDEO)
        val d = GoalGate.decide(taskGoals, ev, claimed, goalRejects)
        // 2.32.48 §147 e: a success claim for a media-producing request without ARTIFACT_NEW ⇒ blocked + one claim_blocked report per task
        if (d.verdict != FinishGate.Verdict.ACCEPT && goalRejects == 0 && d.unmet.any { it == GoalGate.Goal.ARTIFACT || it == GoalGate.Goal.EDIT })
            Reporter.problem(ArtifactCheck.REPORT_TAG, "unmet ${d.unmet.joinToString("+") { it.name }} kind=${taskGoals.artifact?.kind?.name ?: "-"} verb=${taskGoals.artifact?.verb?.name ?: "-"} " +
                "evidence=${ev.tools.lastOrNull { it.first == ArtifactCheck.TOOL || it.first == GoalGate.EDIT_TOOL }?.second?.substringBefore(':')?.take(24) ?: "none"}")
        if (d.verdict != FinishGate.Verdict.ACCEPT) AudioDiag.log("turn", "goal gate (§118): required=${taskGoals.required.joinToString("+") { it.name }} unmet=${d.unmet.joinToString("+") { it.name }} → ${d.verdict}")
        if (d.verdict == FinishGate.Verdict.DOWNGRADE) Reporter.problem("goalgate", "unmet ${d.unmet.joinToString("+") { it.name }}")
        return d to ev
    }

    /**
     * 2.32.39 §127: before a finish is held for a missing DOWNLOAD, the app itself looks for this task's browser download (Download
     * folder, added after the task began, complete and checked) — the honest «فایل تازه‌ای توی گوشی ندیدم» is then true. Its answer is
     * recorded as an await_download result (GoalGate evidence only when it is «[تأییدشده]»).
     */
    private suspend fun goalBrowserLook(ev: GoalGate.Evidence): GoalGate.Evidence {
        val r = try { service.actions.downloads.probe(taskStartedAt, service.actions.files.taskId) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ?: return ev
        AudioDiag.log("turn", "goal gate (§127): app looked for this task's browser download → ${r.take(90)}")
        noteTaskTool("await_download", r)
        return ev.copy(tools = taskTools.toList())
    }

    /**
     * 2.32.47 §146 c: before a video-edit success is judged, the app itself looks at the newest video saved since the task began and
     * compares it with the edit's source clips (length, size, sha256). «[تأییدشده]» only for a new video that is not the source again.
     */
    private suspend fun goalEditLook(ev: GoalGate.Evidence): GoalGate.Evidence {
        val r = try { service.actions.editOutputProbe(taskStartedAt) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ?: "${EditCheck.Out.UNKNOWN.name}: output check failed"
        AudioDiag.log("turn", "goal gate (§146): app looked at the saved video → ${r.take(120)}")
        if (!r.startsWith(FinishGate.VERIFIED)) Reporter.problem("edit", "output ${r.substringBefore(':').take(20)}")
        noteTaskTool(GoalGate.EDIT_TOOL, r)
        return ev.copy(tools = taskTools.toList())
    }

    /** 2.32.48 §147 e: the app's own look for a new file of the requested kind (ARTIFACT_NEW / _SAME / _NONE / _UNKNOWN) */
    private suspend fun goalArtifactLook(ev: GoalGate.Evidence, kind: ArtifactCheck.Kind): GoalGate.Evidence {
        val r = try { service.actions.artifactProbe(kind.store, taskStartedAt) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            ?: ArtifactCheck.evidence(ArtifactCheck.Out.ARTIFACT_UNKNOWN, "probe failed")
        AudioDiag.log("turn", "goal gate (§147): app looked for a new ${kind.store} → ${r.take(120)}")
        noteTaskTool(ArtifactCheck.TOOL, r)
        return ev.copy(tools = taskTools.toList())
    }

    /** finish مدل: 0 = پذیرفته؛ 1 = نگه داشته شد و متن کم‌بود به [results] اضافه شد؛ 2 = جواب صادق داده شد (نوبت تمام) */
    /** 2.32.48 §147: the task's own words (first request + the answers that continue it) for the claim check and the honest reply */
    private fun goalRequestText(): String = listOfNotNull(taskRequest, service.currentRequest).filter { it.isNotBlank() }.distinct().joinToString("\n")

    private suspend fun goalFinish(call: FunctionCall, claimed: Boolean, results: MutableList<Pair<FunctionCall, String>>, memOn: Boolean, request: String): Int {
        val claimText = call.args.optString("message") + " " + call.args.optString("speech")
        val (goal, ev) = goalDecision(claimed, claimText)
        val taskGoals = if (claimed) GoalGate.withClaim(this.taskGoals, claimText, goalRequestText()) else this.taskGoals
        return when (goal.verdict) {
            FinishGate.Verdict.ACCEPT -> 0
            FinishGate.Verdict.RETRY -> { goalRejects++; results.add(call to GoalGate.feedback(taskGoals, goal.unmet)); 1 }
            FinishGate.Verdict.DOWNGRADE -> {
                if (call.args.optBoolean("end_conversation", false)) service.requestSessionEnd()
                val t = GoalGate.honest(goal.unmet, taskGoals, ev, request = goalRequestText())
                memEnd(memOn, t, success = false, args = call.args)
                service.onReply(t, success = false, userText = request)
                2
            }
        }
    }

    /** جواب متنی بی ابزار بعد از کار روی گوشی: null = پذیرفته؛ «» = جواب صادق داده شد؛ وگرنه متن کم‌بود برای قدم بعد */
    private suspend fun goalTextOnly(text: String, memOn: Boolean, request: String): String? {
        if (text.isBlank() || GoalGate.isQuestion(text)) return null
        val taskGoals = GoalGate.withClaim(this.taskGoals, text, goalRequestText())
        // 2.32.48 §147 c: a text-only «ساختم» counts as a claim even with no phone action (QUICK path / chat answer)
        // only a reply that really claims a made/saved file is checked when nothing was done on the phone (an honest «نمی‌تونم…» passes)
        if (!phoneActions && (ArtifactCheck.claimedKind(text) == null && !MakeVideo.claimsMadeVideo(text, goalRequestText()))) return null
        val (goal, ev) = goalDecision(true, text)
        return when (goal.verdict) {
            FinishGate.Verdict.ACCEPT -> null
            FinishGate.Verdict.RETRY -> { goalRejects++; GoalGate.feedback(taskGoals, goal.unmet).replaceFirst("finish پذیرفته نشد", "جوابت پذیرفته نشد") }
            FinishGate.Verdict.DOWNGRADE -> {
                narrator.finalStarted()
                val t = GoalGate.honest(goal.unmet, taskGoals, ev, request = goalRequestText())
                memEnd(memOn, t, success = false)
                service.onReply(t, success = false, userText = request)
                ""
            }
        }
    }

    /** مسیر سریع: جواب محلی («صفحه باز شد») وقتی هدفی هنوز شاهد ندارد ⇒ ادامه در مسیر کار */
    private fun quickNext(results: List<Pair<FunctionCall, String>>): QuickTurn.Next {
        val n = QuickTurn.next(results.map { it.first.name to it.second }, quickHandoff)
        if (n != QuickTurn.Next.REPLY_LOCAL || !GoalGate.holdsQuickReply(taskGoals, GoalGate.Evidence(taskTools.toList(), taskStartedAt))) return n
        AudioDiag.log("turn", "goal gate (§118): quick reply held — ${taskGoals.required.joinToString("+") { it.name }} not done yet → task")
        return QuickTurn.Next.TASK
    }
    /** «آنچه در همین کار امتحان شده» */
    private var tried = TriedLog()

    private fun targetOf(call: FunctionCall, state: ScreenState): String {
        val a = call.args
        val idx = a.optInt("index", -1)
        val el = state.elements.getOrNull(idx)?.label?.takeIf { it.isNotBlank() }
        return listOfNotNull(if (idx >= 0) "[$idx]" else null, el, a.optString("name").takeIf { it.isNotBlank() }, a.optString("text").takeIf { it.isNotBlank() },
            a.optString("action").takeIf { it.isNotBlank() }, a.optString("direction").takeIf { it.isNotBlank() }).joinToString(" ")
    }

    /**
     * [head] پیام اول (تاریخچه‌ی واقعی + درخواست کاربر) هرگز بریده نمی‌شود؛ بعد [HISTORY_TAIL] پیام آخر؛ متن مشاهده‌های قدیمی [OLD_OBS_CHARS] نویسه.
     */
    private fun trimmed(all: JSONArray, head: Int = 1): JSONArray {
        val list = (0 until all.length()).map { all.getJSONObject(it) }
        val h = head.coerceIn(1, list.size)
        val keep = if (list.size <= h + HISTORY_TAIL) list else {
            var tail = list.takeLast(HISTORY_TAIL)
            if (tail.first().optString("role") != "model") tail = tail.drop(1)
            list.take(h) + tail
        }
        val protect = h - 1
        val out = JSONArray()
        keep.forEachIndexed { i, c ->
            if (i == keep.lastIndex || c.optString("role") != "user" || i < protect) { out.put(c); return@forEachIndexed }
            val parts = c.optJSONArray("parts") ?: JSONArray()
            val np = JSONArray()
            for (j in 0 until parts.length()) {
                val p = parts.getJSONObject(j)
                if (p.has("inlineData")) continue
                if (p.has("text") && i != protect) {
                    val t = p.getString("text")
                    np.put(JSONObject().put("text", if (t.length > OLD_OBS_CHARS) t.take(OLD_OBS_CHARS) + "\n…(خلاصه شد)" else t))
                } else np.put(p)
            }
            out.put(JSONObject().put("role", "user").put("parts", np))
        }
        return out
    }

    fun clearSession() { pending = null; pendingCall = null }
}

/** سؤال مدل (ask_user) اجازه‌ی کدام اقدام حساس را می‌گیرد؟ (منطق خالص، با تست) */
object QuestionApproval {
    /** «آره» به سؤالِ تماس فقط تا این مدت بعد از پرسیدن اجازه‌ی تماس است (نه جمله‌ای که دقیقه‌ها بعد با بیدارباش اشتباهی شنیده شد). */
    const val CALL_APPROVAL_MS = 2 * 60_000L

    fun stillValid(risk: SafetyGuard.Risk, askedAt: Long, now: Long): Boolean =
        risk != SafetyGuard.Risk.CALL || now - askedAt in 0..CALL_APPROVAL_MS

    fun riskOf(confirmRisk: String?, question: String): SafetyGuard.Risk {
        val r = SafetyGuard.parseModelRisk(confirmRisk)
        if (r != SafetyGuard.Risk.NONE) return r
        // مدل confirm_risk نگذاشت ولی سؤالش خودش اجازه‌ی فرستادن/زنگ زدن است («بفرستم؟»، «زنگ بزنم؟»)
        val n = FaText.norm(question)
        return when {
            Regex("(بفرستم|بفرستمش|ارسال کنم|send it|send)").containsMatchIn(n) -> SafetyGuard.Risk.SEND_MESSAGE
            Regex("(زنگ بزنم|تماس بگیرم|call)").containsMatchIn(n) -> SafetyGuard.Risk.CALL
            else -> SafetyGuard.Risk.NONE
        }
    }
}
