package ir.dastyar.agent

/**
 * قواعد تماس در یک کار (منطق خالص، با تست واحد):
 *  - فقط وقتی کاربر واقعاً دستور تماس داده (در درخواست همین کار یا جواب همین الانش) تماسی گرفته می‌شود.
 *  - در هر کار حداکثر یک بار شماره گرفته می‌شود؛ تلاش دوباره‌ی مدل (بعد از نتیجه‌ی ناموفق/مبهم) دوباره شماره نمی‌گیرد.
 *  - تأیید تماس یک‌بارمصرف است (ConfirmScope.leftoverUses).
 */
class CallGuard {
    private var dialed = false
    var dialedLabel: String = ""
        private set
    private var taskRequest: String = ""

    /** کار تازه: درخواست اصلی همین کار (جواب‌های بعدی به سؤال‌های همین کار، این را عوض نمی‌کنند). */
    fun newTask(request: String) { dialed = false; dialedLabel = ""; taskRequest = request }

    /** تماس در این کار مجاز است؟ null یعنی بله؛ وگرنه نتیجه‌ای که به مدل برمی‌گردد (بی‌تماس و بی‌سؤال). */
    fun check(currentRequest: String): String? {
        if (dialed) return ALREADY_CALLED + ": در همین کار یک بار به $dialedLabel زنگ زده شده؛ دوباره شماره گرفته نمی‌شود. " +
            "به کاربر فقط همان نتیجه‌ی تماس قبلی را بگو و کار را تمام کن."
        // ۲.۲۸.۱: گفتار روزمره هم دستور صریح است («مامانمو بگیر»، «شماره‌ی مامانو بگیر»)
        if (!CallNorm.mentionsCall(taskRequest) && !CallNorm.mentionsCall(currentRequest))
            return NO_CALL_COMMAND + ": کاربر دستور تماس نداده؛ تماسی گرفته نشد. اگر واقعاً تماس می‌خواهد، از او بپرس."
        return null
    }

    fun onDialed(label: String) { dialed = true; dialedLabel = label }
    /** ۲.۲۸: درخواست اصلی همین کار (schedule_task فقط وقتی خود کاربر دستور تماس + زمان داده) */
    val request get() = taskRequest
    val hasDialed get() = dialed

    companion object {
        const val ALREADY_CALLED = "ALREADY_CALLED"
        const val NO_CALL_COMMAND = "NO_CALL_COMMAND"

        private val callVerb = Regex(
            "(زنگ|تماس|شماره(\\s?\\S{0,3})?\\s*(رو|را)?\\s*بگیر|بگیرش|call|dial|phone|ring)",
            RegexOption.IGNORE_CASE
        )

        /** متن کاربر دستور صریح تماس دارد؟ (زنگ بزن، تماس بگیر، شماره‌ش رو بگیر، call …) */
        fun explicitCommand(text: String): Boolean = text.isNotBlank() && callVerb.containsMatchIn(FaText.norm(text))
    }
}
