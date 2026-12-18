package ir.dastyar.agent.calls

/**
 * سیاست‌های خالص تماس هوشمند (با تست واحد): چه کسی حق قطع تماس دارد، تلاش دوباره‌ی Live داخل تماس،
 * تشخیص پایان تماس، و تا کی برای باز شدن صدای تماس صبر شود.
 */

/** چه کسی تماس را قطع می‌کند. ولورا خودش فقط با end_call پذیرفته‌شده یا دستور کاربر قطع می‌کند؛ خطاها هرگز. */
object HangupPolicy {
    enum class Initiator { USER, MODEL, REMOTE, ERROR, TIMEOUT }

    /**
     * end_call مدل فقط وقتی پذیرفته است که گفت‌وگو واقعاً شروع شده باشد: طرف مقابل حرف زده، ولورا خودش را معرفی کرده
     * و در فاز گفت‌وگوست. پیش از آن (بوق، پیغام اپراتور، قبل از معرفی) end_call به «سپردن تماس به کاربر» تبدیل می‌شود.
     */
    fun modelMayHangUp(phase: CallBridge.Phase, disclosed: Boolean, farLines: Int): Boolean =
        phase == CallBridge.Phase.CONVERSING && disclosed && farLines > 0

    /** آیا ولورا (با helper) خط را قطع کند؟ */
    fun mayHangUp(by: Initiator, modelAccepted: Boolean = false): Boolean = when (by) {
        Initiator.USER -> true
        Initiator.MODEL -> modelAccepted
        Initiator.REMOTE, Initiator.ERROR, Initiator.TIMEOUT -> false
    }
}

/**
 * تلاش برای راه‌اندازی Gemini Live داخل تماس: مدل‌ها به ترتیب و دوباره از اول، هر کدام با سقف [PER_MODEL_MS]،
 * تا سقف کل [TOTAL_MS]. شبکه‌ی ایران و پراکسی (Worker) setup را گاهی تا چند ثانیه کند می‌کند؛ سقف‌های ۲٫۵/۳ ثانیه‌ی گفتار این‌جا نیست.
 */
object LiveRetry {
    const val PER_MODEL_MS = 6000L
    const val TOTAL_MS = 15_000L
    const val MIN_ATTEMPT_MS = 1500L
    const val MAX_ATTEMPTS = 6
    /** مکث بین دو تلاش پشت‌سرهم */
    const val BACKOFF_MS = 300L
    /** دفعات وصل دوباره‌ی نشستی که وسط تماس افتاد */
    const val MAX_RECONNECTS = 3

    /** تلاش بعدی: (مدل، سقف setup) یا null یعنی دیگر تلاش نکن. */
    fun plan(models: List<String>, attempt: Int, elapsedMs: Long): Pair<String, Long>? {
        if (models.isEmpty() || attempt >= MAX_ATTEMPTS) return null
        val left = TOTAL_MS - elapsedMs
        if (left < MIN_ATTEMPT_MS) return null
        return models[attempt % models.size] to minOf(PER_MODEL_MS, left)
    }

    /** خطایی که با تلاش دوباره درست نمی‌شود (کلید نامعتبر، پراکسی هدر را رد کرد). */
    fun isFatal(httpCode: Int?, message: String?): Boolean =
        httpCode == 401 || httpCode == 403 || (message ?: "").contains("API key not valid", true) || (message ?: "").contains("PERMISSION_DENIED")

    /** متن کوتاه فارسی برای کاربر وقتی Live بالا نیامد */
    fun userText(lastError: String?): String {
        val e = lastError.orEmpty()
        return when {
            isFatal(null, e) || e.contains("401") || e.contains("403") -> "کلید Gemini یا پراکسی (Base URL) اتصال صوتی را رد کرد"
            e.contains("timeout", true) -> "اتصال صوتی Gemini در زمان مقرر برقرار نشد (اینترنت/پراکسی کند است)"
            e.isBlank() -> "اتصال صوتی Gemini برقرار نشد"
            else -> "اتصال صوتی Gemini برقرار نشد (${e.take(60)})"
        }
    }
}

/**
 * پایان تماس: وضعیت دقیق helper (اگر هست) معتبرتر از حالت صدای گوشی است. حالت صدا موقع باز شدن صدای تماس به‌دست helper
 * گاهی چند لحظه از IN_CALL بیرون می‌پرد؛ قبلاً سه نمونه‌ی پشت‌سرهم (۲ ثانیه) کافی بود تا ولورا تماس را «تمام‌شده» بداند و کنار برود.
 */
class CallEndTracker(private val noPreciseLimit: Int = 6, private val preciseLimit: Int = 2) {
    private var sawCall = false
    private var quiet = 0

    /**
     * precise: وضعیت دقیق helper (۰ بیکار، ۱ فعال، ۳ شماره‌گیری، ۴ زنگ، ۷/۸ قطع) یا null؛ monitorInCall: وضعیت خط/حالت صدای گوشی.
     * خروجی: تماس تمام شد؟ تا وقتی یکی از دو منبع می‌گوید تماس برقرار است، تمام‌شده حساب نمی‌شود.
     */
    fun onPoll(precise: Int?, monitorInCall: Boolean): Boolean {
        val preciseLive = precise != null && precise in 1..6
        if (preciseLive || monitorInCall) { sawCall = true; quiet = 0; return false }
        quiet++
        val preciseIdle = precise != null && (precise == 0 || precise == 7 || precise == 8)
        val need = if (preciseIdle) preciseLimit else noPreciseLimit
        // تماسی که هرگز شروع نشد (شماره‌گیری انجام نشد) هم بعد از مدتی تمام حساب می‌شود
        return (sawCall && quiet >= need) || quiet >= noPreciseLimit * 3
    }
}

/** باز کردن صدای تماس: تا کی دوباره امتحان شود. */
object AudioStartPolicy {
    /** حداکثر صبر تا جواب دادن طرف (زنگ خوردن طولانی) */
    const val MAX_RING_MS = 75_000L
    /** بعد از جواب دادن طرف، این‌قدر دیگر برای باز شدن صدا صبر می‌شود */
    const val AFTER_ANSWER_MS = 8_000L
    const val RETRY_MS = 500L
    /** دفعات باز کردن دوباره‌ی صدا بعد از خطای helper */
    const val MAX_RESTARTS = 2

    fun keepTrying(sinceDialMs: Long, answeredAgoMs: Long?): Boolean =
        if (answeredAgoMs != null) answeredAgoMs <= AFTER_ANSWER_MS else sinceDialMs <= MAX_RING_MS
}
