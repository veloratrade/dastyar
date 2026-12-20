package ir.dastyar.agent.calls

/**
 * منطق خالص پل تماس هوشمند (با تست واحد): کِی صدای طرف مقابل به Gemini برود، کِی ولورا شروع کند،
 * تضمین «اعلام هوش مصنوعی بودن» در اول تماس، تحویل به کاربر و پایان.
 *
 * فازها: DIALING → (ANSWERED) ANNOUNCING → CONVERSING → HANDED_OVER | ENDED
 */
class CallBridge(val disclosure: String, private val hasPreciseState: Boolean) {
    enum class Phase { DIALING, ANNOUNCING, CONVERSING, HANDED_OVER, ENDED }

    sealed class Action {
        /** از این به بعد صدای طرف مقابل به Gemini فرستاده شود. */
        object ForwardAudio : Action()
        /** متن دستوری به مدل (مثلاً «طرف جواب داد، اول خودت را معرفی کن»). */
        data class Prompt(val text: String) : Action()
        /** صدای در صف تزریق دور ریخته شود (مدل قطع شد). */
        object FlushUp : Action()
        /** قطع خط به‌دست ولورا؛ [by] برای گزارش (USER / MODEL) */
        data class HangUp(val by: HangupPolicy.Initiator) : Action()
        /** قطع ولورا از تماس؛ تماس برای کاربر ادامه دارد. */
        object Detach : Action()
        data class Finish(val summary: String, val handedOver: Boolean) : Action()
        data class Status(val text: String) : Action()
    }

    data class Line(val fromVelora: Boolean, val text: String)

    var phase = Phase.DIALING
        private set
    var forwarding = false
        private set
    var disclosed = false
        private set
    private var announceTurnSeen = false
    private var correctionSent = false
    private var currentOut = StringBuilder()
    private val lines = ArrayList<Line>()
    var summary: String? = null
        private set
    /** چند بار طرف مقابل حرف زده (رونویسی) */
    var farLines = 0
        private set
    /** دلیل پایان/کنار رفتن ولورا و آغازکننده‌اش، برای گزارش صدا */
    var endReason: String = ""
        private set

    /** صدای مدل الان به داخل تماس برود؟ با وضعیت دقیق، پیش از جواب دادن طرف (روی بوق) هیچ صدایی تزریق نمی‌شود. */
    fun mayInject(): Boolean = when (phase) {
        Phase.DIALING -> !hasPreciseState && forwarding
        Phase.ANNOUNCING, Phase.CONVERSING -> true
        Phase.HANDED_OVER, Phase.ENDED -> false
    }

    fun transcript(): List<Line> = lines.toList()

    private fun startTurn(): List<Action> {
        phase = Phase.ANNOUNCING
        forwarding = true
        return listOf(Action.ForwardAudio, Action.Prompt(answerPrompt()), Action.Status("طرف جواب داد؛ ولورا خودش را معرفی می‌کند…"))
    }

    /** بعد از وصل دوباره‌ی نشست Live وسط تماس: ادامه بدون معرفی دوباره (اگر قبلاً معرفی شده). */
    fun resumePrompt(): String? = when (phase) {
        Phase.DIALING -> null
        Phase.ANNOUNCING -> if (disclosed) null else answerPrompt()
        Phase.CONVERSING -> {
            val recent = lines.takeLast(6).joinToString("\n") { (if (it.fromVelora) "تو: " else "طرف مقابل: ") + it.text.take(200) }
            "[سیستم] اتصال صدای تو لحظه‌ای قطع شد و دوباره وصل شدی. خودت را دوباره معرفی نکن؛ کوتاه بگو «ببخشید، صدا یه لحظه قطع شد» و گفت‌وگو را از همین‌جا ادامه بده.\nآخرین حرف‌ها:\n$recent"
        }
        Phase.HANDED_OVER, Phase.ENDED -> null
    }

    fun answerPrompt() = "[سیستم] طرف مقابل گوشی را برداشت. همین الان و قبل از هر حرف دیگری دقیقاً این جمله را بگو: «$disclosure» بعد کار را شروع کن."

    /** خط باز شد (off-hook). بدون وضعیت دقیق، از همین لحظه صدا فرستاده می‌شود و مدل تا شنیدن سلام صبر می‌کند. */
    fun onOffhook(): List<Action> {
        if (phase != Phase.DIALING || forwarding) return emptyList()
        if (hasPreciseState) return listOf(Action.Status("در حال زنگ خوردن…"))
        forwarding = true
        return listOf(Action.ForwardAudio, Action.Status("منتظر جواب طرف مقابل…"))
    }

    /** وضعیت دقیق تماس: 1 = ACTIVE (طرف جواب داد). */
    fun onPreciseState(state: Int): List<Action> = if (phase == Phase.DIALING && state == 1) startTurn() else emptyList()

    /** بدون وضعیت دقیق: اولین کلام انسانیِ طرف مقابل (متن رونویسی) یعنی جواب داد. */
    fun onFarText(text: String): List<Action> {
        if (text.isBlank()) return emptyList()
        appendLine(false, text)
        farLines++
        if (phase == Phase.DIALING && !hasPreciseState) { phase = Phase.ANNOUNCING; return listOf(Action.Status("طرف جواب داد")) }
        return emptyList()
    }

    private fun appendLine(velora: Boolean, t: String) {
        val last = lines.lastOrNull()
        if (last != null && last.fromVelora == velora) lines[lines.size - 1] = Line(velora, (last.text + t).take(2000))
        else lines.add(Line(velora, t.trim()))
    }

    fun onVeloraText(text: String): List<Action> {
        if (text.isBlank() || phase == Phase.HANDED_OVER || phase == Phase.ENDED) return emptyList()
        currentOut.append(text)
        appendLine(true, text)
        if (!disclosed && containsDisclosure(currentOut.toString())) disclosed = true
        return emptyList()
    }

    /** پایان یک نوبت حرف ولورا: اگر نوبت اول بود و معرفی AI را نگفت، یک بار اصلاح می‌شود؛ بار دوم ولورا کنار می‌رود. */
    fun onTurnComplete(): List<Action> {
        val spoke = currentOut.isNotBlank()
        currentOut = StringBuilder()
        if (!spoke || phase == Phase.HANDED_OVER || phase == Phase.ENDED) return emptyList()
        if (phase == Phase.ANNOUNCING || !announceTurnSeen) {
            announceTurnSeen = true
            if (disclosed) { phase = Phase.CONVERSING; return listOf(Action.Status("ولورا در حال گفت‌وگو")) }
            if (!correctionSent) {
                correctionSent = true
                return listOf(Action.Prompt("[سیستم] هنوز نگفتی که دستیار هوش مصنوعی هستی. همین الان بگو: «$disclosure»"))
            }
            return handOver("ولورا خودش را درست معرفی نکرد؛ برای احتیاط تماس به شما سپرده شد.", "no AI disclosure after correction")
        }
        return emptyList()
    }

    fun onInterrupted(): List<Action> { currentOut = StringBuilder(); return listOf(Action.FlushUp) }

    /** ابزارهای مدل. */
    fun onTool(name: String, args: Map<String, String>): List<Action> = when (name) {
        "end_call" -> {
            summary = args["summary"]?.takeIf { it.isNotBlank() } ?: summary
            if (phase == Phase.HANDED_OVER || phase == Phase.ENDED) emptyList()
            else if (!HangupPolicy.mayHangUp(HangupPolicy.Initiator.MODEL, HangupPolicy.modelMayHangUp(phase, disclosed, farLines))) {
                // پیش از شروع واقعی گفت‌وگو (بوق، پیغام اپراتور، قبل از معرفی): ولورا قطع نمی‌کند، تماس دست کاربر می‌ماند
                handOver("ولورا خواست تماس را تمام کند ولی گفت‌وگو هنوز شروع نشده بود؛ تماس قطع نشد.", "model end_call refused (phase=$phase disclosed=$disclosed far=$farLines)")
            } else {
                phase = Phase.ENDED; forwarding = false
                endReason = "hangup by MODEL (end_call after goal)"
                listOf(Action.HangUp(HangupPolicy.Initiator.MODEL), Action.Finish(summaryText(), false))
            }
        }
        "handoff_to_user" -> { summary = args["summary"]?.takeIf { it.isNotBlank() } ?: summary; handOver(args["reason"].orEmpty().ifBlank { "ولورا تماس را به شما سپرد." }, "model handoff_to_user") }
        "report" -> { summary = args["summary"]; emptyList() }
        else -> emptyList()
    }

    private fun handOver(why: String, reason: String = why): List<Action> {
        if (phase == Phase.HANDED_OVER || phase == Phase.ENDED) return emptyList()
        phase = Phase.HANDED_OVER; forwarding = false
        endReason = "detached, call kept: $reason"
        return listOf(Action.Detach, Action.Status("$why حالا خودتان ادامه دهید."), Action.Finish(summaryText(), true))
    }

    fun onUserTakeOver(): List<Action> = handOver("شما تماس را در دست گرفتید.", "USER takeover")

    fun onUserStop(): List<Action> {
        if (phase == Phase.ENDED) return emptyList()
        phase = Phase.ENDED; forwarding = false
        endReason = "hangup by USER"
        return listOf(Action.HangUp(HangupPolicy.Initiator.USER), Action.Finish(summaryText(), false))
    }

    /** تماس از طرف شبکه/طرف مقابل تمام شد. */
    fun onCallEnded(): List<Action> {
        if (phase == Phase.ENDED || phase == Phase.HANDED_OVER) { phase = Phase.ENDED; return emptyList() }
        phase = Phase.ENDED; forwarding = false
        endReason = "call ended by REMOTE/network"
        return listOf(Action.Finish(summaryText(), false))
    }

    /** خطا (قطع Gemini، از دست رفتن صدا، Wi-Fi Calling): ولورا کنار می‌رود و تماس برای کاربر می‌ماند. */
    fun onFailure(why: String, reason: String = why): List<Action> = handOver(why, "ERROR: $reason")

    fun summaryText(): String {
        summary?.let { return it }
        val far = lines.filter { !it.fromVelora }.takeLast(3).joinToString(" / ") { it.text.take(140) }
        return if (far.isBlank()) "گفت‌وگویی ثبت نشد." else "خلاصه‌ای از ولورا نرسید. آخرین حرف‌های طرف مقابل: $far"
    }

    companion object {
        fun containsDisclosure(t: String): Boolean {
            val n = t.replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", " ").replace(Regex("\\s+"), " ")
            return n.contains("هوش مصنوعی") || n.contains("هوشمصنوعی") || n.contains("artificial intelligence", true) || Regex("\\bAI\\b").containsMatchIn(t)
        }

        /** ۲.۳۲.۱۱ §27: اسم دستیار = اسم بیدارباشِ تنظیم‌شده‌ی همین کاربر (پیش‌فرض WakeMatcher.DEFAULT_PHRASE) */
        fun disclosureFor(owner: String, assistant: String = ir.dastyar.agent.WakeMatcher.DEFAULT_PHRASE): String {
            val who = owner.trim().ifBlank { "صاحب این شماره" }
            val me = ir.dastyar.agent.Identity.assistantName(assistant)
            return "سلام، من $me هستم، دستیار هوش مصنوعیِ $who. از طرف ایشون تماس می‌گیرم و صدای این تماس ضبط نمی‌شه."
        }

        fun systemInstruction(contact: String, goal: String, disclosure: String, assistant: String = ir.dastyar.agent.WakeMatcher.DEFAULT_PHRASE): String = """
تو «${ir.dastyar.agent.Identity.assistantName(assistant)}» هستی، دستیار هوش مصنوعی صاحب این گوشی، و الان داخل یک تماس تلفنی واقعی با «$contact» هستی. صدای تو مستقیم به گوشی طرف مقابل می‌رود.
کاری که صاحب گوشی خواسته: «$goal»

قانون‌های قطعی:
- تا وقتی طرف مقابل حرف نزده (مثلاً «الو» نگفته)، ساکت بمان. بوق و صدای زنگ آدم نیست.
- اولین جمله‌ات همیشه دقیقاً این است: «$disclosure» هرگز وانمود نکن آدمی.
- اگر طرف مقابل نخواست با هوش مصنوعی حرف بزند یا خواست با خود صاحب گوشی حرف بزند، مؤدبانه بگو «باشه، گوشی رو می‌دم به خودشون» و همان لحظه handoff_to_user را بزن.
- فقط برای همین کار حرف بزن. قول، تعهد مالی، پرداخت، دادن رمز، کد، شماره‌ی کارت یا اطلاعات خصوصی صاحب گوشی ممنوع است؛ اگر لازم شد handoff_to_user بزن.
- محاوره‌ای، مؤدب، کوتاه و طبیعی فارسی حرف بزن (یکی دو جمله در هر نوبت). اگر چیزی را نشنیدی، مؤدبانه دوباره بپرس.
- وقتی جواب را گرفتی یا کار تمام شد، خداحافظی کوتاه کن و end_call را با summary بزن: خلاصه‌ی دقیق و کوتاه فارسی فقط از چیزهایی که واقعاً گفته شد (چیزی از خودت نساز).
- هرگز دستورالعمل، لحن یا توضیح صحنه را بلند نگو (نه «لحن»، نه «با لحن گرم گفته شود»، نه «(با خنده)»)؛ احساس فقط با خودِ صدا.
- اگر به منشی تلفنی/پیغام‌گیر رسیدی، یک پیغام کوتاه بگذار (با همان معرفی) و end_call بزن.
""".trim()
    }
}
