package ir.dastyar.agent

/**
 * دامنه‌ی تأیید: هر «آره» فقط همان اقدام، روی همان اپ و همان هدف (یا همان متن پیش‌نویس) را پوشش می‌دهد،
 * یک بار مصرف است و با شروع کار تازه پاک می‌شود. دیگر هیچ تأییدی ۴۵ ثانیه برای ریسک‌های هم‌نوع باقی نمی‌ماند.
 */
class ConfirmScope {
    data class Key(val risk: SafetyGuard.Risk, val pkg: String, val target: String)

    private val tokens = mutableListOf<Pair<Long, Key>>()
    private var task = 0L

    /** شروع یک کار تازه (درخواست جدید کاربر): همه‌ی تأییدهای قبلی باطل می‌شوند. */
    fun newTask(id: Long) { task = id; tokens.clear() }

    fun approve(key: Key) { tokens.add(task to key) }

    /** اگر دقیقاً همین (ریسک، اپ، هدف) در همین کار تأیید شده باشد، یک بار مصرفش می‌کند. */
    fun consume(key: Key): Boolean {
        val i = tokens.indexOfFirst { it.first == task && it.second == key }
        if (i < 0) return false
        tokens.removeAt(i)
        return true
    }

    fun pendingCount() = tokens.size

    companion object {
        fun normDraft(s: String?): String = (s ?: "").replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", "")
            .replace(Regex("\\s+"), " ").trim().lowercase()

        /** کلید هدف برای ارسال: خودِ متن پیام (پس تأیید پیام A، پیام B را تأیید نمی‌کند). */
        fun draftTarget(draft: String?) = "draft:" + normDraft(draft)

        /** کلید هدف برای یک المان: برچسب، شناسه و جایش. */
        fun elementTarget(label: String, viewId: String?, l: Int, t: Int, r: Int, b: Int) = "el:" + normDraft(label) + "|" + (viewId ?: "") + "|$l,$t,$r,$b"
    }
}
