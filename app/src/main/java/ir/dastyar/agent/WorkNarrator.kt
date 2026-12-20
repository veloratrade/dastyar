package ir.dastyar.agent

/**
 * «بگو داری چه کار می‌کنی»: گزارش کوتاه صوتی وسط کار (منطق خالص، با تست واحد).
 *  - اگر تا حدود ۱ ثانیه جوابی نیامد: یک «یه لحظه، دارم فکر می‌کنم…» (فقط یک بار در هر کار).
 *  - بعد فقط در تغییرهای معنادار (باز کردن اپ، جست‌وجو، نوشتن، فرستادن…)، حداکثر یکی در هر [minGapMs]، هرگز همان جمله پشت‌سرهم.
 *  - کار یک‌قدمی (اقدام + finish در یک نوبت) گزارش نمی‌شود؛ بعد از شروع جواب نهایی هم هیچ گزارشی گفته نمی‌شود.
 * فقط با صدا (همان صدای Live)؛ روی صفحه چیزی اضافه نمی‌شود.
 */
class WorkNarrator(private val minGapMs: Long = 4500, private val ackAfterMs: Long = 1000) {
    private var taskStart = 0L
    private var lastAt = 0L
    private var last: String? = null
    private var acked = false
    private var finalStarted = false

    fun newTask(now: Long) { taskStart = now; lastAt = 0L; last = null; acked = false; finalStarted = false }

    /** جواب نهایی (finish/ask_user/پاسخ) شروع شد: دیگر هیچ گزارشی. */
    fun finalStarted() { finalStarted = true }
    /** ۲.۳۲.۹: جواب نهایی شروع شده (صدای انتظار دیگر نه) */
    val isFinal: Boolean get() = finalStarted

    /** «یه لحظه…» الان گفته شود؟ (فقط یک بار، فقط اگر هنوز جوابی نیامده و چیز دیگری گفته نشده) */
    fun ackDue(now: Long, waitingSince: Long): Boolean {
        if (acked || finalStarted || last != null) return false
        if (now - waitingSince < ackAfterMs) return false
        acked = true; last = ACK; lastAt = now
        return true
    }

    /** جمله‌ی گزارش [phrase] الان گفته شود؟ (فاصله‌ی کمینه، بی‌تکرار، نه بعد از جواب نهایی) */
    fun shouldSay(phrase: String?, now: Long, singleStep: Boolean = false): Boolean {
        if (phrase.isNullOrBlank() || finalStarted || singleStep) return false
        if (phrase == last) return false
        if (lastAt > 0 && now - lastAt < minGapMs) return false
        last = phrase; lastAt = now
        return true
    }

    /** مدل خودش با say چیزی گفت: همان حساب می‌شود (پشتش گزارش دیگری نمی‌آید). */
    fun noteSaid(text: String, now: Long) { last = text; lastAt = now; acked = true }

    companion object {
        /** ۲.۳۲.۹ §10: فقط «یه لحظه» (صاحب پروژه: «دارم فکر می‌کنم» هرگز) — همان WaitSpeech.ACK_SPOKEN */
        const val ACK = WaitSpeech.ACK_SPOKEN

        /**
         * ۲.۲۵.۳: مسیر سریع (یک فراخوانی و بلافاصله جواب محلی/سؤال) گزارش «دارم آهنگ رو پیدا می‌کنم» ندارد. لاگ ۲.۲۵.۲: «speak: 30 chars»
         * و ۱۲۰–۳۵۰ میلی‌ثانیه بعد «speak: 72 chars» (سؤال آهنگ) یا جواب نهایی: گزارش نیمه‌کاره قطع می‌شد، اتصال گرمِ Live را
         * مصرف می‌کرد و جواب اصلی با اتصال تازه ~۱٫۷ ثانیه دیرتر شروع می‌شد (turn→first audio 6.8–7.4s).
         */
        fun narrateStep(quick: Boolean): Boolean = !quick

        /** جمله‌ی محاوره‌ای برای یک اقدام؛ null یعنی ارزش گفتن ندارد (تپ/اسکرول معمولی، خواندن، صبر…). */
        fun phraseFor(tool: String, args: org.json.JSONObject, appLabel: (String) -> String? = { null }): String? = when (tool) {
            "open_app" -> args.optString("name").takeIf { it.isNotBlank() }?.let { n -> "دارَم ${appLabel(n) ?: n} رو باز می‌کُنَم." }
            "play_media" -> "دارَم آهَنگ رو پِیدا می‌کُنَم."
            "find_file", "pick_file" -> "دارَم فایل رو پِیدا می‌کُنَم."
            "read_page" -> "دارَم صَفحه رو می‌خونَم."
            "send_message" -> "دارَم پَیام رو آماده می‌کُنَم."
            "share_file" -> "دارَم فایل رو آماده‌ی فِرِستادَن می‌کُنَم."
            "open_url" -> "دارَم جُستِجو می‌کُنَم."
            "type_text" -> {
                val d = FaText.norm(args.optString("description"))
                when {
                    args.optString("risk") == "send_message" || d.contains("پیام") -> "دارَم پَیام رو می‌نِویسَم."
                    args.optBoolean("submit") || d.contains("جستجو") || d.contains("جست") || d.contains("search") -> "دارَم جُستِجو می‌کُنَم."
                    else -> "دارَم می‌نِویسَم."
                }
            }
            "tap", "tap_xy" -> if (args.optString("risk") == "send_message") "دارَم می‌فِرِستَم." else null
            else -> null
        }
    }
}

/**
 * ۲.۲۵: زمان‌سنجی «یه لحظه…» (منطق خالص، با تست): از تصمیم مسیر (route) تا شروع واقعی صدای محلی.
 * هدف: کمتر از ~۳۰۰ میلی‌ثانیه بعد از route (قدم اول با تأخیر [FIRST_STEP_DELAY_MS] شروع می‌شود).
 */
object AckTiming {
    const val FIRST_STEP_DELAY_MS = 100L
    @Volatile var routeAt = 0L

    /**
     * ۲.۲۵.۱: شروع قدمِ همین کار. لاگ ۲.۲۵ (۱۲:۵۸:۵۵) «27226ms after route decision» نشان می‌داد: ack در قدم ۲، بعد از تأیید
     * صوتی و ۹ ثانیه انتظار شروع تماس، گفته شد و زمان از route ِ قدم ۱ حساب شده بود. حالا از شروع همان قدم هم گزارش می‌شود.
     */
    @Volatile var stepAt = 0L
    @Volatile var step = 0

    fun markRoute(now: Long = System.currentTimeMillis()) { routeAt = now; stepAt = 0L; step = 0 }

    fun markStep(n: Int, now: Long = System.currentTimeMillis()) { step = n; stepAt = now }

    fun sinceRoute(now: Long): Long = if (routeAt > 0 && now >= routeAt && now - routeAt < 120_000) now - routeAt else -1

    fun startedLine(now: Long, requestedAt: Long): String {
        val r = sinceRoute(now)
        val s = if (stepAt > 0 && now >= stepAt && now - stepAt < 120_000) now - stepAt else -1
        return "latency: ack local first audio ${now - requestedAt}ms after request" +
            (if (s >= 0) ", ${s}ms after step $step started" else "") + (if (r >= 0) ", ${r}ms after route decision" else "")
    }
}
