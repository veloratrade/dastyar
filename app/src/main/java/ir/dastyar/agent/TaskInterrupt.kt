package ir.dastyar.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * ۲.۲۴: حرف کاربر وسط اجرای کار (مثل حالت صوتی ChatGPT) — منطق خالص، با تست.
 *
 * ولورا فوراً ساکت می‌شود و گوش می‌دهد، ولی کار در جریان را کورکورانه لغو نمی‌کند. از روی حرف کاربر و زمینه‌ی گفت‌وگو
 * یکی از چهار تصمیم گرفته می‌شود:
 *   MODIFY  اصلاح/تغییر همان کار («نه، اون یکی آهنگ»، «به علی نه، به رضا بفرست») → کار در مرز امن متوقف و با اصلاح دوباره اجرا می‌شود
 *   CANCEL  لغو صریح («ولش کن»، «نه نمی‌خوام»، «بس کن»، «کنسل») → کار در مرز امن متوقف می‌شود
 *   ENQUEUE درخواست تازه و جدا («یه تلگرام رو هم نگاه کن») → کار جاری تمام می‌شود (آهنگ پخش می‌شود)، بعد این یکی؛ صف FIFO، هیچ درخواستی دور ریخته نمی‌شود
 *   ANSWER  سؤال/گپی که کار روی صفحه لازم ندارد → جوابش گفته می‌شود و کار ادامه دارد
 * اول یک پیش‌بررسی سریع روی گوشی (کلمه‌های لغوِ آشکار، «هم/بعدش/بعد»)، بعد مسیریاب Gemini با شرح کار جاری + صف + حرف تازه.
 * خطای مدل (یا جواب نامعلوم) همیشه ENQUEUE است: هرگز به‌طور پیش‌فرض لغو نمی‌شود.
 */
object TaskInterrupt {

    enum class Decision { MODIFY, CANCEL, ENQUEUE, ANSWER }

    /** source: local (پیش‌بررسی)، llm، fallback (خطای مدل/جواب نامعتبر) */
    data class Verdict(val decision: Decision, val source: String, val reply: String = "", val cancelAll: Boolean = false)

    /**
     * سقف زمان تصمیم مدل؛ بیشتر از این، صف (کار جاری بی‌وقفه ادامه دارد).
     * ۲.۲۵.۲: ۴۰۰۰ → ۱۲۰۰ (لاگ ۲.۲۵.۱: تصمیم مدل ۲٫۳ تا ۵٫۷ ثانیه طول کشید و کاربر منتظر ماند)؛ حالت‌های آشکار محلی‌اند ([localDecide]).
     */
    const val LLM_TIMEOUT_MS = 1200L

    // ─── پیش‌بررسی روی گوشی
    private val cancelPhrases = listOf(
        "ولش کن", "ولش", "ول کن", "بیخیال", "بیخیالش", "بیخیالش شو", "بیخیال شو", "نمیخوام", "نمیخواد", "نمیخوامش", "لازم نیست",
        "بس کن", "بسه", "کنسل", "کنسلش کن", "کنسل کن", "لغو", "لغو کن", "لغوش کن", "متوقف کن", "متوقفش کن", "دست نگه دار", "نکن", "انجام نده",
        "stop", "cancel", "never mind", "forget it"
    ).map { VoiceText.normFa(it) }.sortedByDescending { it.length }
    /** کلمه‌هایی که کنار لغو معنی را عوض نمی‌کنند («نه نمی‌خوام»، «ولش کن دیگه»، «همه رو کنسل کن») */
    private val cancelFillers = setOf("نه", "دیگه", "لطفا", "اصلا", "ولورا", "velora", "خب", "پس", "فعلا", "اونو", "اون", "اینو", "این", "کار", "رو", "همه", "همشو", "همه‌شو", "همه رو", "همرو", "no", "please")
        .map { VoiceText.normFa(it) }.toSet()
    private val allWords = setOf("همه", "همشو", "همرو", "همه‌شو", "همه‌رو", "all").map { VoiceText.normFa(it) }.toSet()
    /** نشانه‌های اصلاح همان کار؛ با این‌ها «هم/بعد» درخواست تازه حساب نمی‌شود و تصمیم با مدل است */
    private val correctionCues = listOf("اون یکی", "این یکی", "به جای", "بجای", "عوضش", "اشتباه", "منظورم", "نه به", "نه اون", "نه این", "غلط", "درستش")
        .map { VoiceText.normFa(it) }
    /** نشانه‌های افزودنیِ «کار بعدی» */
    private val additiveCues = listOf("بعدش", "بعد از اون", "بعد از این", "بعدشم", "در ضمن", "ضمنا", "یه کار دیگه", "یه چیز دیگه", "after that", "also")
        .map { VoiceText.normFa(it) }

    /** تصمیم آشکار بدون مدل؛ null یعنی به مدل سپرده شود. */
    fun precheck(text: String): Verdict? {
        val n = VoiceText.normFa(text)
        if (n.isEmpty()) return null
        val words = n.split(' ').filter { it.isNotBlank() }
        // ۲.۳۲.۷ قانون ۴ (CancelRule): فعل امری منفی («زنگ نزن»، «پیام نفرست»، «آهنگ نذار») یا «نمی‌خوام/لازم نیست» = لغو، محلی.
        // تا ۲.۳۲.۶ فقط «نکن» در فهرست بود؛ بقیه به مدل می‌رفت و با مهلت ۱٫۲ ثانیه‌ای (مدل ۲–۶ ثانیه) ENQUEUE می‌شد ⇒ کار جاری (مثلاً تماس) ادامه می‌یافت.
        if (CancelRule.decide(text, false) == CancelRule.Kind.CANCEL) return Verdict(Decision.CANCEL, "local", cancelAll = words.any { it in allWords })
        // لغو: یک عبارت لغو + فقط کلمه‌های بی‌اثر، جمله‌ی کوتاه («نه نمی‌خوام»، «ولش کن»، «بس کن دیگه»، «همه رو کنسل کن»)
        if (words.size <= 6) {
            var rest = " $n "
            var hit = false
            for (p in cancelPhrases) if (rest.contains(" $p ")) { rest = rest.replace(" $p ", " "); hit = true }
            val left = rest.split(' ').filter { it.isNotBlank() }
            if (hit && left.all { it in cancelFillers || WakeName.isName(it) }) return Verdict(Decision.CANCEL, "local", cancelAll = words.any { it in allWords })
        }
        if (correctionCues.any { (" $n ").contains(" $it ") } || words.firstOrNull() == "نه") return null
        // «هم» به‌عنوان کلمه («یه تلگرام رو هم نگاه کن»)، «بعدش/بعد …» یا «در ضمن»: درخواست تازه، بعد از کار جاری
        val additive = words.contains("هم") || words.contains("همم") || words.firstOrNull() == "بعد" ||
            additiveCues.any { (" $n ").contains(" $it ") }
        return if (additive) Verdict(Decision.ENQUEUE, "local") else null
    }

    // ─── مسیریاب مدل
    fun prompt(running: String, queue: List<String>, utterance: String, recent: String = ""): String = buildString {
        append("You are the turn router of a Persian Android voice assistant (Velora). The assistant is in the middle of a phone task and the user just spoke. ")
        append("Decide what the user's new utterance means for the RUNNING task. Answer with ONLY a JSON object: ")
        append("{\"action\":\"modify|cancel|enqueue|answer\",\"reply\":\"\",\"all\":false}\n")
        append("- modify: a correction or change of the running task itself (other song, other contact, other text, fix a detail). Example: «نه، اون یکی آهنگ»، «به علی نه، به رضا بفرست».\n")
        append("- cancel: the user explicitly wants the running task stopped («ولش کن»، «نه نمی‌خوام»، «بس کن»، «کنسل»). Set all=true only if they want every pending request dropped too.\n")
        append("- enqueue: a new, separate request that needs the phone/screen; it runs AFTER the running task finishes («یه تلگرام رو هم نگاه کن»، «بعدش به مامان زنگ بزن»).\n")
        append("- answer: a question or chat about something else that needs no screen action; put a short spoken Persian answer (max 2 sentences, colloquial) in reply.\n")
        append("Never choose cancel unless the user clearly asked to stop. If unsure between enqueue and modify, choose modify only when it clearly refers to the running task's target.\n")
        if (recent.isNotBlank()) append("Recent conversation:\n").append(recent.take(800)).append('\n')
        append("Running task: «").append(running.take(200)).append("»\n")
        append("Pending queue (FIFO): ").append(if (queue.isEmpty()) "(empty)" else queue.joinToString(" | ") { "«${it.take(80)}»" }).append('\n')
        append("New utterance: «").append(utterance.take(300)).append("»")
    }

    /** جواب مدل → تصمیم. هر چیز نامعتبر/خالی → ENQUEUE (fallback)؛ هرگز لغو پیش‌فرض. */
    fun parse(raw: String?): Verdict {
        if (raw.isNullOrBlank()) return Verdict(Decision.ENQUEUE, "fallback")
        val s = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = try { val a = s.indexOf('{'); val b = s.lastIndexOf('}'); if (a >= 0 && b > a) JSONObject(s.substring(a, b + 1)) else null } catch (_: Exception) { null }
        val action = (obj?.optString("action") ?: s).trim().lowercase()
        val d = when {
            action.startsWith("modify") -> Decision.MODIFY
            action.startsWith("cancel") -> Decision.CANCEL
            action.startsWith("answer") -> Decision.ANSWER
            action.startsWith("enqueue") -> Decision.ENQUEUE
            else -> return Verdict(Decision.ENQUEUE, "fallback")
        }
        val reply = obj?.optString("reply").orEmpty().trim()
        return Verdict(d, "llm", reply = if (d == Decision.ANSWER) reply else "", cancelAll = d == Decision.CANCEL && obj?.optBoolean("all") == true)
    }

    private val negations = setOf("نه", "نکن", "نزن", "نذار", "نزار", "نمیخوام", "نمیخواد", "نخواستم", "دیگه", "no", "not", "dont")
        .map { VoiceText.normFa(it) }.toSet()

    /**
     * ۲.۲۵.۲: تصمیم آشکار با زمینه‌ی کار جاری، بی‌مدل (منطق خالص):
     *  - کار جاری فقط یک سلام/«هستی؟» بود (جواب محلی دارد): هر درخواست تازه جای آن را می‌گیرد → MODIFY؛
     *  - کار جاری پخش یک آهنگ است و کاربر آهنگ دیگری خواست («آهنگ ابی رو بذار»)، بی نشانه‌ی اصلاح/نفی → MODIFY.
     * نشانه‌های اصلاح («نه، اون یکی…») و نفی همچنان با مدل‌اند. null یعنی به مدل سپرده شود.
     */
    fun localDecide(utterance: String, running: String): Verdict? {
        val n = VoiceText.normFa(utterance)
        if (n.isEmpty() || running.isBlank()) return null
        val words = n.split(' ').filter { it.isNotBlank() }
        if (correctionCues.any { (" $n ").contains(" $it ") }) return null
        if (words.any { it in negations || it.startsWith("نمی") }) return null
        if (LocalFacts.presence(running) != null) return Verdict(Decision.MODIFY, "local")
        if (MediaCommands.parseSong(running) != null && MediaCommands.parseSong(utterance) != null) return Verdict(Decision.MODIFY, "local")
        return null
    }

    /** پیش‌بررسی، بعد مدل (با سقف زمان). llm: متن خام جواب یا null در خطا. */
    suspend fun decide(utterance: String, running: String, queue: List<String>, recent: String = "",
                       timeoutMs: Long = LLM_TIMEOUT_MS, llm: suspend (String) -> String?): Verdict {
        precheck(utterance)?.let { return it }
        localDecide(utterance, running)?.let { return it }
        val raw = try { withTimeoutOrNull(timeoutMs) { llm(prompt(running, queue, utterance, recent)) } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        return parse(raw)
    }
}

/**
 * صف FIFO درخواست‌هایی که کاربر وسط کار گفت (thread-safe). هیچ درخواستی دور ریخته نمی‌شود؛ فقط لغو صریح «همه» صف را خالی می‌کند.
 * اصلاحِ کار جاری (MODIFY) جلوی صف می‌رود تا اول اجرا شود. درخواست‌های خیلی کهنه (بعد از ttl) فقط از گفت‌وگوی تازه کنار می‌روند.
 */
class RequestQueue<T>(private val ttlMs: Long = 10 * 60_000L) {
    private data class Item<T>(val value: T, val at: Long)
    private val items = ArrayDeque<Item<T>>()

    @Synchronized fun add(v: T, now: Long = System.currentTimeMillis()) { items.addLast(Item(v, now)) }
    @Synchronized fun addFirst(v: T, now: Long = System.currentTimeMillis()) { items.addFirst(Item(v, now)) }
    @Synchronized fun poll(): T? = items.removeFirstOrNull()?.value
    @Synchronized fun peek(): T? = items.firstOrNull()?.value
    @Synchronized fun snapshot(): List<T> = items.map { it.value }
    @Synchronized fun clear(): Int { val n = items.size; items.clear(); return n }
    @Synchronized fun dropStale(now: Long = System.currentTimeMillis()): Int { val n = items.size; items.removeAll { now - it.at > ttlMs }; return n - items.size }
    val size: Int get() = synchronized(this) { items.size }
    val isEmpty: Boolean get() = size == 0
}

/** ۲.۲۷.۱: صف درخواست‌های وسط کار فقط در همان گفت‌وگو معتبر است. */
object QueuePolicy {
    /** شروع گفت‌وگوی تازه: هرچه از گفت‌وگوی قبل مانده دور ریخته می‌شود؛ تعداد دورریخته را برمی‌گرداند */
    fun <T> onSessionStart(q: RequestQueue<T>): Int = q.clear()
}

/** یک درخواست در صف: متن (رونویسی‌شده) یا اگر رونویسی وسط کار نشد، خود صدا (بعداً در نوبت خودش رونویسی می‌شود). */
class QueuedTurn(val text: String?, val pcm: AudioCapture.Result? = null, val note: String = "") {
    fun label(): String = text ?: "(صدای ضبط‌شده)"
}

/** یادداشت‌های برنامه برای مدل وقتی حرف کاربر وسط کار تصمیمی گرفت. */
object DuplexNote {
    fun modified(request: String): String =
        "(یادداشت برنامه: کاربر وسط اجرای کار «${request.take(120)}» این اصلاح را گفت و آن کار در یک مرز امن متوقف شد. " +
            "همان کار را با این اصلاح از نو انجام بده (مثلاً آهنگ/مخاطب/متن درست)، نه یک کار بی‌ربط؛ اگر بخشی از کار قبلی روی صفحه مانده، از همان‌جا درستش کن.)"

    fun queued(previous: String): String =
        "(یادداشت برنامه: کاربر این را وسط اجرای کار قبلی «${previous.take(120)}» گفت؛ آن کار تمام شد و این درخواست بعدی در صف است. " +
            "حالا انجامش بده. آهنگ/پخشی که کار قبلی شروع کرده را قطع یا عوض نکن مگر کاربر خواسته باشد.)"

    fun enqueueAck(queueSize: Int): Pair<String, String> =
        if (queueSize <= 1) "باشه، بعدش انجامش می‌دم." to "باشه، بَعدِش اَنجامِش میدَم."
        else "باشه، اینم گذاشتم توی نوبت ($queueSize کار)." to "باشه، اینَم گُذاشتَم تو نوبَت."

    fun cancelAck(all: Boolean, dropped: Int): Pair<String, String> =
        if (all && dropped > 0) "باشه، همه رو متوقف کردم." to "باشه، هَمه رو مُتِوَقِّف کَردَم."
        else "باشه، متوقفش کردم." to "باشه، مُتِوَقِّفِش کَردَم."
}

/**
 * مرز امن قدم‌های صفحه: لمس/تایپ/کشیدن وسط کار قطع نمی‌شود (نیمه‌تایپ رها نشود). لغو/اصلاحی که وسط این قدم‌ها برسد،
 * بعد از تمام شدن همان قدم اعمال می‌شود (ensureActive درست بعد از قدم).
 */
object StepGuard {
    val ATOMIC = setOf("type_text", "tap", "long_press", "tap_xy", "swipe", "scroll", "pinch", "set_value")
    private val busy = java.util.concurrent.atomic.AtomicInteger()
    val busyNow: Boolean get() = busy.get() > 0

    suspend fun <T> run(name: String, block: suspend () -> T): T {
        if (name !in ATOMIC) return block()
        busy.incrementAndGet()
        val r = try { withContext(NonCancellable) { block() } } finally { busy.decrementAndGet() }
        currentCoroutineContext().ensureActive()
        return r
    }
}

/** ۲.۲۵.۲: حرفِ ضبط‌شده وسط کار واقعاً حرف کاربر است؟ (منطق خالص، با تست) */
object DuringTaskGate {
    /** Vosk در دسترس بود ([voskWords] ≥ ۰) و هیچ کلمه‌ای نشنید: نویز/موزیک، نه حرف (هیچ تصمیمی گرفته نمی‌شود) */
    fun isNoise(voskWords: Int): Boolean = voskWords == 0

    /** ۲.۲۷.۱: قطع صدای ولورا وسط پخش (آهنگ خود ولورا یا اپ دیگر) بی هیچ کلمه‌ای از Vosk: موزیک بود، نوبت بعد نمی‌شود */
    fun routeIsNoise(voskWords: Int, mediaAudible: Boolean): Boolean = mediaAudible && voskWords == 0
}
