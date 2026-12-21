package ir.dastyar.agent

/**
 * دامنه‌ی تأیید: هر «آره» فقط همان اقدام، روی همان اپ و همان هدف (یا همان متن پیش‌نویس) را پوشش می‌دهد
 * و با شروع کار تازه پاک می‌شود. دیگر هیچ تأییدی ۴۵ ثانیه برای ریسک‌های هم‌نوع باقی نمی‌ماند.
 *
 * «یک چیز را چند بار می‌پرسد»:
 *  - هدف المان دیگر جای دقیق (مختصات) ندارد: همان دکمه‌ی «ارسال» که کیبورد جابه‌جایش کرد همان هدف است (برچسب یکسان‌سازی‌شده + شناسه).
 *  - متن پیش‌نویس یکسان‌سازی می‌شود (نقطه، علامت، ایموجی، نیم‌فاصله و فاصله‌ها)؛ «فردا میام.» = «فردا میام».
 *  - هر تأیید در همان کار تا [MAX_USES] بار معتبر است (تلاش دوباره بعد از خطای لحظه‌ای دوباره نمی‌پرسد).
 *  - «نه»ی کاربر هم برای همان کار یادش می‌ماند: همان اقدام دوباره پرسیده نمی‌شود.
 *  - تأیید «عمومی» ([ANY]) از جواب «آره» به سؤال خود مدل می‌آید (ask_user با confirm_risk)؛ فقط برای همان ریسک و یک بار.
 */
class ConfirmScope {
    data class Key(val risk: SafetyGuard.Risk, val pkg: String, val target: String)

    private class Token(val task: Long, val key: Key, var uses: Int)
    private val tokens = mutableListOf<Token>()
    private val rejected = mutableListOf<Pair<Long, Key>>()
    private var task = 0L

    /** شروع یک کار تازه (درخواست جدید کاربر): همه‌ی تأییدها و ردهای قبلی باطل می‌شوند. */
    fun newTask(id: Long) { task = id; tokens.clear(); rejected.clear(); synchronized(answered) { answered.clear() } }

    /**
     * ۲.۳۲.۱۳ §28 (حداکثر یک سؤال برای هر اقدام): خطرهایی که کاربر در همین کار به سؤالشان «آره» گفت. سؤال دوم برای همان اقدام پرسیده نمی‌شود
     * (ConfirmPolicy.In.answeredOnce). تماس جدا: هر تماس یک شماره‌گیری ([ConfirmPolicy.remembersYes]).
     */
    private val answered = HashSet<SafetyGuard.Risk>()
    fun markAnswered(risk: SafetyGuard.Risk) { if (ConfirmPolicy.remembersYes(risk)) synchronized(answered) { answered.add(risk) } }
    fun answered(risk: SafetyGuard.Risk): Boolean = ConfirmPolicy.remembersYes(risk) && synchronized(answered) { risk in answered }

    fun approve(key: Key, uses: Int = MAX_USES) {
        rejected.removeAll { it.first == task && matches(key, it.second) }
        tokens.add(Token(task, key, uses))
    }

    /** کاربر همین اقدام را رد کرد: در همین کار دوباره پرسیده نمی‌شود. */
    fun reject(key: Key) { rejected.add(task to key) }

    fun isRejected(key: Key): Boolean = rejected.any { it.first == task && it.second.risk == key.risk && it.second.target == key.target && (it.second.pkg == key.pkg) }

    /** اگر همین (ریسک، اپ، هدف) در همین کار تأیید شده باشد، یک بار از سهمیه‌اش مصرف می‌کند. */
    fun consume(key: Key): Boolean {
        val t = tokens.firstOrNull { it.task == task && it.uses > 0 && matches(it.key, key) } ?: return false
        t.uses--
        if (t.uses <= 0) tokens.remove(t)
        return true
    }

    fun pendingCount() = tokens.size

    companion object {
        const val MAX_USES = 2
        const val ANY = "*"
        /** پیشوند هدف‌هایی که فقط با پرسیدن همان لحظه تأیید می‌شوند */
        const val NEVER_PREAPPROVED = "ask!"

        /**
         * سهمیه‌ی باقی‌مانده بعد از «آره»: تماس هیچ (هر تماس یک تأیید و یک شماره‌گیری؛ تلاش دوباره‌ی مدل بی‌سؤال دوباره زنگ نمی‌زند)،
         * بقیه یک بار دیگر (تلاش دوباره بعد از خطای لحظه‌ای).
         */
        fun leftoverUses(risk: SafetyGuard.Risk): Int = if (risk == SafetyGuard.Risk.CALL) 0 else MAX_USES - 1

        private fun matches(token: Key, key: Key): Boolean {
            if (token.risk != key.risk) return false
            if (token.pkg != ANY && token.pkg != key.pkg) return false
            // پیشنهاد تماس عادی به‌جای تماس هوشمند همیشه جداگانه پرسیده می‌شود (هیچ «آره»ی قبلی آن را نمی‌پوشاند)
            if (key.target.startsWith(NEVER_PREAPPROVED)) return token.target == key.target
            if (token.target == ANY || token.target == key.target) return true
            // تأیید از سؤال مدل با هدف مشخص («q:…»): هر هدفی که آن متن را دارد (برچسب دکمه یا متن پیام)
            if (token.target.startsWith("q:")) {
                val q = token.target.removePrefix("q:")
                val body = key.target.substringAfter(':')
                return q.length >= 2 && (body.contains(q) || (body.length >= 2 && q.contains(body.substringBefore('|'))))
            }
            return false
        }

        /** یکسان‌سازی متن پیام/برچسب: حروف عربی، اعراب، نیم‌فاصله، علامت‌ها، ایموجی و فاصله‌ها. */
        fun normDraft(s: String?): String = FaText.normJoined(s ?: "")
            .replace(Regex("[\\p{P}\\p{S}«»،؛؟]"), " ")
            .replace(Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\uFE0F\\u200D]"), " ")
            .replace("\u200c", "").replace(Regex("\\s+"), " ").trim().lowercase()

        /** کلید هدف برای ارسال: خودِ متن پیام (پس تأیید پیام A، پیام B را تأیید نمی‌کند). */
        fun draftTarget(draft: String?) = "draft:" + normDraft(draft)

        /** کلید هدف برای یک المان: برچسب یکسان‌سازی‌شده و شناسه (بدون مختصات؛ جابه‌جا شدن دکمه همان هدف است). */
        fun elementTarget(label: String, viewId: String?) = "el:" + normDraft(label) + "|" + (viewId ?: "")

        @Deprecated("2.18: مختصات دیگر بخشی از هدف نیست", ReplaceWith("elementTarget(label, viewId)"))
        fun elementTarget(label: String, viewId: String?, l: Int, t: Int, r: Int, b: Int) = elementTarget(label, viewId)

        /** هدف تأیید از سؤال مدل (ask_user + confirm_target)؛ خالی یعنی هر هدفی از همان ریسک. */
        fun questionTarget(target: String?): String = normDraft(target).let { if (it.isBlank()) ANY else "q:$it" }
    }
}
