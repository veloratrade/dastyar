package ir.dastyar.agent

/**
 * دروازه‌ی پایان مبتنی بر مدرک (منطق خالص، با تست واحد):
 * finish با success=true فقط وقتی پذیرفته می‌شود که «مدرک» (متنی که موفقیت را نشان می‌دهد) روی صفحه‌ی آخر
 * یا در نتیجه‌ی تأییدشده‌ی آخرین ابزار باشد. اگر نبود، یک بار به مدل برمی‌گردد و بار دوم «مطمئن نیستم» گفته می‌شود.
 *
 * 2.32.29 §118: این دروازه «آیا آخرین قدم واقعاً انجام شد» را می‌سنجد، نه «آیا هدف کاربر برآورده شد». پیش از آن [GoalGate.decide]
 * (Policy23229.kt) در AgentRunner اجرا می‌شود: open_url/open_app «[تأییدشده]» برای هدف دانلود/پخش/ارسال/ذخیره کافی نیست.
 */
object FinishGate {
    const val VERIFIED = "[تأییدشده]"

    enum class Verdict { ACCEPT, RETRY, DOWNGRADE }

    fun norm(s: String) = s.replace('ي', 'ی').replace('ك', 'ک').replace("\u200c", " ")
        .replace(Regex("[\\u064B-\\u065F\\u0670«»\"'.,،!؟?:]"), " ")
        .replace(Regex("\\s+"), " ").trim().lowercase()

    fun evidenceFound(evidence: String, haystacks: List<String>): Boolean {
        val e = norm(evidence)
        if (e.length < 2) return false
        val hs = haystacks.map { norm(it) }
        if (hs.any { it.contains(e) }) return true
        val words = e.split(' ').filter { it.length > 1 }
        if (words.isEmpty()) return false
        val all = hs.joinToString(" ")
        val hit = words.count { all.contains(it) }
        return hit * 10 >= words.size * 7
    }

    /**
     * @param phoneActions آیا در این کار روی گوشی اقدامی انجام شده (اگر فقط گپ/سؤال بود، مدرک لازم نیست)
     * @param recentResults نتیجه‌ی ابزارهای قدم قبل و همین قدم
     * @param rejectedBefore چند بار قبلاً finish بدون مدرک رد شده
     * @param lastActionVerified نتیجه‌ی آخرین اقدام با [VERIFIED] شروع می‌شود
     */
    fun check(success: Boolean, evidence: String, screenText: String, recentResults: List<String>, phoneActions: Boolean, rejectedBefore: Int,
              lastActionVerified: Boolean = false): Verdict {
        if (!success || !phoneActions) return Verdict.ACCEPT
        // آخرین اقدام خودش نتیجه را با API تأیید کرده (اپ جلو آمد، موزیک واقعاً پخش شد، تماس برقرار شد…)
        if (lastActionVerified) return Verdict.ACCEPT
        if (evidence.isNotBlank() && evidenceFound(evidence, listOf(screenText) + recentResults)) return Verdict.ACCEPT
        return if (rejectedBefore == 0) Verdict.RETRY else Verdict.DOWNGRADE
    }
}
