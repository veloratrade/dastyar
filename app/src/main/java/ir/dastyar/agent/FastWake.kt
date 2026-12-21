package ir.dastyar.agent

/*
 * ۲.۳۲.۲ — بیدار شدن فوری و قفل صدای امن (منطق خالص، با تست: FastWake2322Test).
 *
 * گزارش گوشی (SM-A266B، ۲.۳۲.۱): از گفتن «سارا» تا اولین صدا ۵٫۹–۷٫۵ ثانیه. مسیر سریالی بود: اسم ← ۱٫۶–۳٫۱ ثانیه انتظار برای
 * دستور (صدای بوق/نویز ۲۰۰–۳۰۰ میلی‌ثانیه «شروع دستور» حساب می‌شد، پس nameOnly=false) ← رونویسی ابری اسم (۱٫۸–۴٫۶ ثانیه)
 * ← مرحله‌ی ۲ ← سلام از Live (۰٫۷ ثانیه تا اولین صدا، ۲–۲٫۸ ثانیه تا پایان). حالا:
 *  - [FastWake]: نتیجه‌ی نهایی Vosk فقط خود اسم است و اسم بهترین حدس است (مرحله‌ی ۱ مطمئن) و چیزی پخش نمی‌شود → همان لحظه سلامِ
 *    ذخیره‌شده (PCM محلی) و بعد گوش دادن؛ بی انتظار برای دستور، بی رونویسی ابری اسم.
 *  - [StageTiming]: زمان هر مرحله در «عیب‌یابی صدا».
 *  - [SttLatency]: مدل رونویسیِ سریع‌تر اول (میانگین نمایی زمان هر مدل) و درخواست دوم فقط بعد از زمانی که واقعاً کند حساب می‌شود.
 *  - [ClipAudit]: کدام بخش صدای یک نوبت برای بردار صدا «تمیز» است (نه صدای خود ولورا، نه آهنگ).
 */

/**
 * ۲.۳۲.۳: یک تصمیم برای هر بیدارباش — یا سنجش صدای پس‌زمینه یا حلقه‌ی ضبط بعد از مهلتش، هرگز هر دو.
 * تا ۲.۳۲.۲ اگر سنجش بیش از ۲ ثانیه طول می‌کشید (بار اول CAM++)، حلقه بی بوق/گوی/مکث آهنگ گفت‌وگو را شروع می‌کرد و بعد سنجشِ دیررس
 * وسط گفت‌وگو بوق می‌زد و گوی «گوش می‌دم» را نشان می‌داد (یا hitIgnored کهنه بیدارباش بعدی را می‌انداخت).
 */
class HitCheckToken {
    private val done = java.util.concurrent.atomic.AtomicBoolean(false)
    /** true فقط برای اولین صدازننده */
    fun claim(): Boolean = done.compareAndSet(false, true)
}

/** تصمیم لحظه‌ی بیدارباش: سلام فوری یا صبر برای دستور. */
object FastWake {
    enum class Path { BARE_NOW, CAPTURE }

    /**
     * [final] نتیجه‌ی نهایی Vosk بود (کاربر بعد از اسم مکث کرد)، [strong] اسم در بهترین حدس، [nameOnlyUtt] در همان نتیجه کلمه‌ای بعد
     * از اسم نبود، [playback] چیزی پخش می‌شد (روی آهنگ مرحله‌ی ۱ کمتر قابل اعتماد است؛ مسیر قبلی با تأیید ابری)، [forced] نتیجه‌ی
     * نهاییِ تحمیلی (بخش‌بندی انرژی روی پخش).
     */
    fun decide(final: Boolean, strong: Boolean, nameOnlyUtt: Boolean, playback: Boolean, forced: Boolean = false): Path =
        if (final && strong && nameOnlyUtt && !playback && !forced) Path.BARE_NOW else Path.CAPTURE

    /**
     * بعد از ضبطِ پس از اسم: «فقط اسم» بود؟ تا ۲.۳۲.۱ فقط [captureNameOnly] (پایان با مهلت و بی شروع دستور)؛ لاگ ۲.۳۲.۱ نشان داد
     * ۲۰۰–۳۰۰ میلی‌ثانیه صدای بلند (پژواک بوق، ته آهنگ) «شروع دستور» حساب می‌شد و هر بار مسیر کند (رونویسی سریالی) انتخاب می‌شد.
     * حالا اگر Vosk بعد از اسم هیچ کلمه‌ای نشنید و صدای بلند کمتر از [NAME_ONLY_MAX_VOICED_MS] بود هم «فقط اسم» است.
     */
    fun nameOnlyAfterCapture(captureNameOnly: Boolean, inline: Boolean, wordsAfter: Boolean, voicedMs: Int, startedByWords: Boolean): Boolean {
        if (inline || wordsAfter || startedByWords) return false
        return captureNameOnly || voicedMs < NAME_ONLY_MAX_VOICED_MS
    }

    const val NAME_ONLY_MAX_VOICED_MS = 400

    enum class Step { ORB, BEEP, GREETING_LOCAL, LISTEN, WAIT_FOR_COMMAND, CLOUD_STT_WAKE_CLIP, CLOUD_NAME_CHECK, SPEAKER_CHECK }

    /** ترتیب کارها بعد از بیدارباش: [serial] پشت هم (کاربر منتظر است)، [parallel] هم‌زمان و بی‌انتظار */
    data class Plan(val serial: List<Step>, val parallel: List<Step>)

    /**
     * [path] از [decide]، [greetingCached] صدای دست‌کم یک سلام روی گوشی هست، [nameOnly] بعد از ضبط معلوم شد فقط اسم بود (مسیر CAPTURE)،
     * [strong] مرحله‌ی ۱ مطمئن، [lockOn] قفل صدای صاحب گوشی.
     */
    fun plan(path: Path, greetingCached: Boolean, nameOnly: Boolean, strong: Boolean, lockOn: Boolean): Plan = when {
        path == Path.BARE_NOW -> Plan(
            listOfNotNull(Step.ORB, if (beepOnBare(greetingCached)) Step.BEEP else null, if (greetingCached) Step.GREETING_LOCAL else null, Step.LISTEN),
            emptyList())  // اسم تنها: بی رونویسی ابری، بی سنجش صدا (کوتاه است؛ نوبت دستور سنجیده می‌شود)
        nameOnly -> Plan(
            listOfNotNull(Step.ORB, Step.BEEP, Step.WAIT_FOR_COMMAND, if (greetingCached) Step.GREETING_LOCAL else null, Step.LISTEN),
            if (strong) emptyList() else listOf(Step.CLOUD_NAME_CHECK))
        else -> Plan(
            listOf(Step.ORB, Step.BEEP, Step.WAIT_FOR_COMMAND, Step.CLOUD_STT_WAKE_CLIP),
            if (lockOn) listOf(Step.SPEAKER_CHECK) else emptyList())
    }

    /** مسیر سریع: بوق فقط وقتی سلام ذخیره‌شده‌ای نیست (سلام خودش بازخورد فوری است؛ بوق + سلام پشت هم کند و شلوغ است) */
    fun beepOnBare(anyGreetingCached: Boolean): Boolean = !anyGreetingCached
}

/**
 * زمان مرحله‌ها از لحظه‌ی بیدارباش و از پایان حرف کاربر. یک نمونه برای هر گفت‌وگو/نوبت؛ ساعت تزریقی برای تست.
 * خط‌ها با برچسب «timing:» در «عیب‌یابی صدا».
 */
class StageTiming(private val now: () -> Long = { System.currentTimeMillis() }) {
    @Volatile var hitAt = 0L; private set
    @Volatile private var feedbackLogged = false
    @Volatile private var greetLogged = false
    @Volatile private var listenLogged = false
    @Volatile var speechEndAt = 0L; private set
    @Volatile var sttDoneAt = 0L; private set
    @Volatile private var endSilenceMs = 0L

    fun hit() { hitAt = now(); feedbackLogged = false; greetLogged = false; listenLogged = false; wakeListenMs = -1L }

    // ۲.۳۲.۱۵ §69 (TurnStages): یک خط برای هر نوبت با همه‌ی مرحله‌ها
    @Volatile private var wakeListenMs = -1L
    @Volatile private var speechMs = -1L
    @Volatile private var modelMs = 0L
    @Volatile private var modelSteps = 0
    fun speech(ms: Long) { speechMs = ms }
    @Volatile private var pendingStages: String? = null
    /** خط «turn stages» نوبتی که همین الان اولین صدایش پخش شد (یک بار) */
    fun takeStages(): String? = pendingStages.also { pendingStages = null }
    fun model(ms: Long) { modelMs += ms.coerceAtLeast(0); modelSteps++ }

    /** ۲.۳۲.۱۲: شروع گفت‌وگو ⇒ پایان حرفِ گفت‌وگوی قبلی کنار می‌رود (لاگ ۲.۳۲.۱۱ خط ۲۹۳: «end-of-speech→first audio 10928ms» برای پیشنهاد ادامه، از نوبت خط ۲۶۴) */
    fun newSession() { speechEndAt = 0L; sttDoneAt = 0L; endSilenceMs = 0L }

    /**
     * ۲.۳۲.۴: اولین دستور واقعیِ این بیدارباش شنیده شد ⇒ خط‌های «hit→…» برای این بیدارباش تمام است. لاگ ۲.۳۲.۳: «hit→listening 15600ms»
     * (۱۵:۰۴:۲۸) و «hit→greeting audio 23854ms» (۱۵:۰۴:۳۷، اسمِ دوباره وسط گفت‌وگو) از بیدارباشِ ۱۵:۰۴:۱۳ حساب شده بودند.
     */
    fun commandHeard() { feedbackLogged = true; greetLogged = true; listenLogged = true }
    private fun since(t: Long) = if (t <= 0L) -1L else now() - t

    /** بوق/گوی/سلام: اولین بازخورد (یک بار برای هر بیدارباش) */
    fun feedback(what: String): String? { if (hitAt == 0L || feedbackLogged) return null; feedbackLogged = true; return "timing: hit→feedback ${since(hitAt)}ms ($what)" }
    /** ۲.۳۲.۱۶ §80 (GreetTiming): سلامِ اسمِ دوباره وسط گفت‌وگو از پایان همان حرف؛ فقط سلامِ خود بیدارباش از لحظه‌ی بیدارباش */
    fun greetingAudio(midConversation: Boolean = false): String? {
        if (midConversation && speechEndAt > 0L) return GreetTiming.line(hitAt, speechEndAt, now())
        if (hitAt == 0L || greetLogged) return null; greetLogged = true; return GreetTiming.line(hitAt, 0L, now())
    }
    fun listening(): String? { if (hitAt == 0L || listenLogged) return null; listenLogged = true; wakeListenMs = since(hitAt); return "timing: hit→listening ${wakeListenMs}ms" }

    /** ضبط با [silenceMs] سکوت تمام شد: پایان واقعی حرف [silenceMs] پیش از حالا بود */
    fun captureEnded(silenceMs: Long) { modelMs = 0L; modelSteps = 0; endSilenceMs = silenceMs.coerceAtLeast(0); speechEndAt = now() - endSilenceMs; sttDoneAt = 0L }
    fun sttDone(): String? {
        if (speechEndAt == 0L) return null
        sttDoneAt = now()
        return "timing: end-of-speech→stt ${sttDoneAt - speechEndAt}ms (end-of-speech wait ${endSilenceMs}ms)"
    }
    /** اولین صدای جواب */
    fun firstAudio(): String? {
        if (speechEndAt == 0L) return null
        val t = now()
        val line = "timing: end-of-speech→first audio ${t - speechEndAt}ms${if (sttDoneAt > 0) " (stt→first audio ${t - sttDoneAt}ms)" else ""}"
        val stages = TurnStages.line(wakeListenMs, speechMs, if (sttDoneAt > 0) sttDoneAt - speechEndAt else -1L, if (modelSteps > 0) modelMs else -1L, modelSteps, t - speechEndAt)
        speechEndAt = 0L; sttDoneAt = 0L; wakeListenMs = -1L; speechMs = -1L; modelMs = 0L; modelSteps = 0
        pendingStages = stages
        return line
    }

    companion object {
        /** یک نمونه برای کل اپ (WakeWordService و AgentService و Speaker) */
        val app = StageTiming()
    }
}

/**
 * ۲.۳۲.۲: زمان رونویسی هر مدل (میانگین نمایی). لاگ ۲.۳۲.۱: مدل اول گاهی ۲٫۵–۴ ثانیه، و درخواست دوم ۲٫۲ ثانیه بعد فرستاده می‌شد
 * (۵ نوبت از ۸ «+hedge» با ۳٫۳–۴٫۶ ثانیه). حالا مدلی که اخیراً سریع‌تر بوده اول می‌رود، و درخواست دوم بعد از ۱٫۴ برابر زمان معمول
 * همان مدل (۱٫۶ تا ۳٫۵ ثانیه): برای مدلی که معمولاً ۱٫۲ ثانیه است زودتر، برای مدلی که همیشه ۲٫۵ است دیرتر (دو برابر کردن بی‌فایده نیست).
 */
class SttLatency(private val alpha: Double = 0.35) {
    private val ewma = HashMap<String, Double>()
    private val count = HashMap<String, Int>()
    /** ۲.۳۲.۵: آخرین [AdaptiveHedge.WINDOW] نمونه‌ی (زمان، طول صدا) هر مدل، برای صدک ۷۵ */
    private val window = HashMap<String, ArrayDeque<Pair<Long, Long>>>()
    /** ۲.۳۲.۵: آخرین مهلت/بی‌جوابی (درخواست دوم تا ۱۰ دقیقه زود) */
    @Volatile var lastTimeoutAt = 0L
        private set
    /** آخرین جواب موفق (هر مدل) — برای خالی کردن استخر اتصال بعد از بیکاری طولانی */
    @Volatile var lastOkAt = 0L
        private set
    /** تغییر کرد (برای ذخیره) */
    @Volatile var dirty = false

    @Synchronized fun record(model: String, ms: Long, audioMs: Long = 0L) {
        if (ms <= 0) return
        val old = ewma[model]
        ewma[model] = if (old == null) ms.toDouble() else old * (1 - alpha) + ms * alpha
        count[model] = (count[model] ?: 0) + 1
        val w = window.getOrPut(model) { ArrayDeque() }
        w.addLast(ms to audioMs.coerceAtLeast(0)); while (w.size > AdaptiveHedge.WINDOW) w.removeFirst()
        lastOkAt = System.currentTimeMillis()
        dirty = true
    }

    /** مدل کند ولی نه شکست‌خورده: درخواست دومی که دیرتر رسید هم زمانِ «حداقل» را ثبت می‌کند */
    @Synchronized fun recordLoss(model: String, atLeastMs: Long, audioMs: Long = 0L) {
        val old = ewma[model] ?: return record(model, atLeastMs, audioMs)
        if (atLeastMs > old) record(model, atLeastMs, audioMs)
    }

    @Synchronized fun markTimeout(now: Long = System.currentTimeMillis()) { lastTimeoutAt = now }
    fun recentTimeout(now: Long = System.currentTimeMillis()): Boolean = lastTimeoutAt > 0 && now - lastTimeoutAt < AdaptiveHedge.AFTER_TIMEOUT_MS

    @Synchronized fun samples(model: String): Int = count[model] ?: 0

    /** ۲.۳۲.۱۷ §94: صدک ۷۵ زمان‌های اخیر این مدل (null = نمونه نیست) */
    @Synchronized fun p75(model: String): Long? {
        val w = window[model]?.map { it.first }?.sorted().orEmpty()
        return if (w.isEmpty()) null else w[((w.size * 3) / 4).coerceAtMost(w.size - 1)]
    }

    @Synchronized fun typical(model: String): Double? = if ((count[model] ?: 0) >= MIN_SAMPLES) ewma[model] else null

    /** ترتیب [plan]: سریع‌تر اول، فقط وقتی هر دو دست‌کم [MIN_SAMPLES] نمونه دارند و تفاوت معنادار است */
    @Synchronized fun order(plan: List<String>): List<String> {
        if (plan.size < 2) return plan
        val a = typical(plan[0]); val b = typical(plan[1])
        if (a == null || b == null) return plan
        return if (b < a * 0.8) listOf(plan[1], plan[0]) + plan.drop(2) else plan
    }

    /**
     * زمان درخواست دوم برای [primary]؛ [fallback] وقتی نمونه کم است. ۲.۳۲.۵: صدک ۷۵ زمان‌های اخیر همان مدل (با طول صدا) × ۱٫۴،
     * بین [min] و [max] (۲ تا ۴٫۲ ثانیه برای رونویسی). تا ۲.۳۲.۴: ۱٫۴ × میانگین نمایی، کف ۱٫۶.
     */
    @Synchronized fun hedgeMs(primary: String, fallback: Long, audioMs: Long = 0L, min: Long = HEDGE_MIN_MS, max: Long = HEDGE_MAX_MS): Long {
        // ۲.۳۲.۶: از اولین نمونه (نه سومین): لاگ ۲.۳۲.۵ بعد از نصب ۴ درخواست دوم رونویسی در یک دقیقه (مدل اول هر بار «باخت» و فقط یک نمونه می‌گرفت)
        if ((count[primary] ?: 0) < HEDGE_MIN_SAMPLES) return fallback
        val w = window[primary]?.toList().orEmpty()
        if (w.isEmpty()) return ((ewma[primary] ?: return fallback) * AdaptiveHedge.MARGIN).toLong().coerceIn(min, max)
        // نمونه‌های بی طول صدا (مسیر سریع) با طول همین درخواست هم‌وزن‌اند
        val samples = w.map { (ms, a) -> ms to (if (a > 0) a else audioMs) }
        return AdaptiveHedge.hedgeMs(samples, audioMs, min, max, fallback)
    }

    /** ذخیره (JSON کوچک: فقط زمان‌ها، بی متن و بی صدا) */
    @Synchronized fun dump(): String {
        val o = org.json.JSONObject()
        for ((m, w) in window) {
            val a = org.json.JSONArray()
            w.forEach { (ms, au) -> a.put(org.json.JSONArray().put(ms).put(au)) }
            o.put(m, a)
        }
        dirty = false
        return o.toString()
    }

    @Synchronized fun load(json: String?) {
        if (json.isNullOrBlank()) return
        try {
            val o = org.json.JSONObject(json)
            for (m in o.keys()) {
                val a = o.optJSONArray(m) ?: continue
                for (i in 0 until a.length()) {
                    val p = a.optJSONArray(i) ?: continue
                    val ms = p.optLong(0); val au = p.optLong(1)
                    if (ms > 0 && ms < 60_000) {
                        val old = ewma[m]
                        ewma[m] = if (old == null) ms.toDouble() else old * (1 - alpha) + ms * alpha
                        count[m] = (count[m] ?: 0) + 1
                        val w = window.getOrPut(m) { ArrayDeque() }
                        w.addLast(ms to au); while (w.size > AdaptiveHedge.WINDOW) w.removeFirst()
                    }
                }
            }
        } catch (_: Exception) {}
    }

    companion object {
        const val MIN_SAMPLES = 3
        /** ۲.۳۲.۶: زمان درخواست دوم از همین تعداد نمونه (ترتیب مدل‌ها هنوز [MIN_SAMPLES]) */
        const val HEDGE_MIN_SAMPLES = 1
        /** ۲.۳۲.۶: بی هیچ نمونه (اولین اجرا بعد از نصب) و بی بی‌جوابیِ اخیر: پیش‌فرض معقول به‌جای ۱٫۵ / ۲٫۵ ثانیه */
        const val SEED_STT_MS = 2500L
        const val QUICK_SEED_MS = 3500L
        const val HEDGE_MIN_MS = 2000L
        const val HEDGE_MAX_MS = 4200L
        /** مسیر سریع (جواب مدل): کف ۲٫۵ و سقف ۶ ثانیه */
        const val QUICK_MIN_MS = 2500L
        const val QUICK_MAX_MS = 6000L
        val stt = SttLatency()
        /** مدل مسیر سریع (جواب) */
        val quick = SttLatency()
    }
}

/**
 * ۲.۳۲.۲: کدام بخش صدای یک نوبت برای سنجش صدای صاحب گوشی قابل اعتماد است؟
 * لاگ ۲.۳۲.۱: همه‌ی «رد»های صاحب گوشی روی صدای آلوده بودند: حرف وسط جواب ولورا (۸٫۴ ثانیه که صدای خود ولورا در آن بود، 0.08)،
 * اسم روی آهنگ (پیش‌صدا از بافر بیدارباش با آهنگ، 0.06–0.16)، و دستور اول بعد از سلام که با صدای اسمِ روی آهنگ یکی شده بود (0.09).
 * بردار صدا آن‌جا بیشتر مال آهنگ/ولورا بود. حالا آن بخش‌ها اصلاً سنجیده نمی‌شوند.
 */
object ClipAudit {
    /** [cleanFromBytes]: از این بایت به بعد تمیز است؛ [whole]: کل صدا آلوده است */
    data class Clip(val cleanFromBytes: Int, val whole: Boolean, val why: String,
                    /** ۲.۳۲.۸: آلودگی فقط آهنگِ پخش‌کننده‌ی خود ولوراست (مرجع پخش دارد؛ OwnerGate.Input.ownPlaybackOnly) */
                    val ownPlaybackOnly: Boolean = false) {
        val partial get() = !whole && cleanFromBytes > 0
    }

    val CLEAN = Clip(0, false, "")

    /** حاشیه بعد از توقف پخش (ته صدا/پژواک اتاق) */
    const val MARGIN_MS = 300
    const val BYTES_PER_MS = 32

    /**
     * یک نوبت گفت‌وگو. [bargeIn]: هم‌زمان با گفتن ولورا ضبط شد (صدای خودش در آن است) → کلش؛ [ownAudioMs]: میلی‌ثانیه‌های اول که پخش‌کننده‌ی
     * ولورا هنوز صدا داشت → از بعدش.
     */
    fun forTurn(totalBytes: Int, bargeIn: Boolean, ownAudioMs: Long, otherAudio: Boolean = false,
                /** ۲.۳۲.۱۷ §91 (TtsOverlap): ولورا تا این میلی‌ثانیه‌ی ضبط حرف زد (۰ = نه) */
                ownSpeechUntilMs: Long = 0L): Clip = when {
        bargeIn -> Clip(totalBytes, true, "barge-in during Velora's own speech")
        // ۲.۳۲.۸: پخش اپ دیگری (بی مرجع) در همین ضبط: کل صدا آلوده. تا ۲.۳۲.۷ این را «unreliableAudio» از وضعیت کل گفت‌وگو (mediaFollowUp)
        // می‌گرفت، نه از همین ضبط: لاگ ۱۹:۲۲:۲۸ — پخش‌کننده مکث بود (ownPlaying=false) ولی امتیاز VERIFIED 0.50 «آلوده» شد
        otherAudio -> Clip(totalBytes, true, "other app's playback (no echo reference)")
        // ۲.۳۲.۱۷ §91: سؤال/جواب خود ولورا وسط این ضبط — فقط بعد از پایانش سنجیده می‌شود (هرگز «فقط آهنگ خودش»)
        ownSpeechUntilMs > 0 -> clip(totalBytes, (maxOf(ownSpeechUntilMs, ownAudioMs) + MARGIN_MS) * BYTES_PER_MS, "Velora's own speech until ${ownSpeechUntilMs}ms of this capture")
        ownAudioMs > 0 -> clip(totalBytes, (ownAudioMs + MARGIN_MS) * BYTES_PER_MS, "own playback in the first ${ownAudioMs}ms").copy(ownPlaybackOnly = true)
        else -> CLEAN
    }

    /** نوبت بیدارباش: پیش‌صدا ([preRollBytes]) از بافر بیدارباش زیر پخش ضبط شده و پخش در لحظه‌ی اسم مکث شد */
    fun forWake(totalBytes: Int, preRollBytes: Int, playbackAtHit: Boolean): Clip =
        if (!playbackAtHit) CLEAN else clip(totalBytes, preRollBytes.toLong() + MARGIN_MS * BYTES_PER_MS, "wake under playback (pre-roll has the music)")

    private fun clip(total: Int, from: Long, why: String): Clip {
        val f = (from / 2 * 2).coerceAtLeast(0)
        return if (f >= total) Clip(total, true, why) else Clip(f.toInt(), false, why)
    }

    /**
     * صدای اسم (بیدارباش با اسم تنها) کنار دستور بعدی برای گفتار بیشتر؛ فقط اگر صدای اسم تمیز بود. اسمِ روی آهنگ دیگر به دستور
     * چسبانده نمی‌شود (۱۴:۰۳:۱۲: ۴۴۰۰ میلی‌ثانیه اسم+آهنگ + ۲۹۶۰ میلی‌ثانیه دستور → 0.09).
     */
    fun joinName(nameClean: Boolean): Boolean = nameClean

    /**
     * ۲.۳۲.۳: اسم + دستور فقط وقتی هر دو تمیزند. تا ۲.۳۲.۲ صدای چسبیده همیشه CLEAN حساب می‌شد، حتی اگر خود دستور وسط سلام/جواب
     * ولورا (barge-in) یا روی پخش‌کننده‌ی ولورا گفته شده بود → صدای ولورا با ≥ ۲ ثانیه «تمیز» سنجیده می‌شد و می‌توانست «صدای دیگر» شود.
     */
    fun joinName(nameClean: Boolean, command: Clip): Boolean = nameClean && command == CLEAN

    /** کمترین قاب گفتارِ تمیز برای این‌که صدا «سنجیده» حساب شود (کمتر = آلوده/نامطمئن، نه رد) */
    const val MIN_CLEAN_FRAMES = 80
}
