package ir.dastyar.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** @param retryable پاسخ خالی/خراب (مثلاً MALFORMED_FUNCTION_CALL) که با یک تلاش دوباره معمولاً درست می‌شود */
class GeminiException(message: String, val retryable: Boolean = false, val quotaToday: Boolean = false) : Exception(message)

data class FunctionCall(val id: String?, val name: String, val args: JSONObject)

data class ModelTurn(
    /** محتوای خام مدل (برای برگرداندن thoughtSignature ها دست‌نخورده) */
    val rawContent: JSONObject,
    val call: FunctionCall?,
    val text: String,
    /** همه‌ی فراخوانی‌های این نوبت (مدل می‌تواند چند اقدام پشت‌سرهم بفرستد) */
    val calls: List<FunctionCall> = listOfNotNull(call)
)

/**
 * کلاینت REST برای Gemini. Base URL قابل تغییر است تا بشود از پراکسی استفاده کرد:
 *   {baseUrl}/v1beta/models/{model}:generateContent
 */
class GeminiClient(private val prefs: Prefs) : ContextTranscriber {
    init {
        // ۲.۳۲.۵: زمان‌های ذخیره‌شده یک بار در هر اجرای برنامه
        if (!latencyLoaded) {
            latencyLoaded = true
            try { prefs.latencyState.takeIf { it.isNotBlank() }?.let { org.json.JSONObject(it).let { o -> SttLatency.stt.load(o.optString("stt")); SttLatency.quick.load(o.optString("quick")) } } } catch (_: Throwable) {}
        }
    }

    companion object {
        @Volatile private var latencyLoaded = false
        /**
         * ۲.۲۵.۲: یک کلاینت (و یک استخر اتصال) برای همه‌ی GeminiClient ها، با اتصال‌های زنده‌ی ۵ دقیقه‌ای؛
         * گرم کردن اتصال ([prewarm]) در لحظه‌ی بیدارباش TLS/اتصال را پیش از رونویسی و مسیر سریع آماده می‌کند.
         * (لاگ ۲.۲۵.۱: مدل سریع برای «هستی؟» ۵٫۵ ثانیه.)
         */
        val SHARED_HTTP: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .connectionPool(okhttp3.ConnectionPool(5, 5, TimeUnit.MINUTES))
            .build()

        /**
         * ۲.۳۲.۴: کلاینت درخواست دوم (hedge) با استخر اتصال جدا. با HTTP/2 هر دو درخواست رونویسی روی همان یک اتصالِ استخر مشترک
         * می‌رفتند؛ اگر آن اتصال بعد از بیکاری/روشن شدن گوشی مرده بود هر دو گیر می‌کردند (لاگ ۲.۳۲.۳، ۱۵:۰۳:۲۱: ۱۰ ثانیه، خطا).
         */
        val FRESH_HTTP: OkHttpClient = SHARED_HTTP.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            // ۲.۳۲.۱۳ §43 (HedgePool): استخر جدا می‌ماند ولی گرم (۳۰ ثانیه ⇒ ۵ دقیقه). لاگ ۲.۳۲.۱۲ خط ۸۱–۸۲: درخواست دوم ۳۱ ثانیه بعد از گرم کردن ⇒ ۳٫۹ ثانیه
            .connectionPool(okhttp3.ConnectionPool(2, HedgePool.KEEP_ALIVE_S, TimeUnit.SECONDS))
            .build()

        /** اتصال‌های استخر مشترک دور ریخته می‌شوند (بعد از رونویسیِ بی‌جواب) تا نوبت بعد اتصال تازه بگیرد */
        fun dropStaleConnections() { try { SHARED_HTTP.connectionPool.evictAll() } catch (_: Throwable) {} }

        /**
         * ۲.۲۵.۲: مسیر سریع (۱ تا ۴ کلمه) اگر تا این زمان جواب نداد، همان درخواست دوباره هم‌زمان فرستاده می‌شود و اولین جواب
         * استفاده می‌شود (لاگ ۲.۲۵.۱: ۴٫۹ و ۵٫۵ ثانیه برای مدل سریع؛ معمولاً ~۰٫۹ ثانیه).
         */
        const val QUICK_HEDGE_MS = 2500L

        @Volatile private var lastPrewarm = 0L
        /** ۲.۳۲.۸: آخرین گرم کردن موفق استخر اصلی (اتصال زنده) */
        @Volatile var lastPrewarmOkAt = 0L
            private set
        /** حداقل فاصله‌ی دو گرم کردن */
        const val PREWARM_EVERY_MS = 20_000L

        /** گرم کردن اتصال به سرور مدل (درخواست سبک فهرست مدل‌ها، بی‌انتظار). هرگز استثنا نمی‌دهد. */
        fun prewarm(prefs: Prefs, now: Long = System.currentTimeMillis()) {
            if (now - lastPrewarm < PREWARM_EVERY_MS) return
            val key = prefs.apiKey
            if (key.isBlank()) return
            lastPrewarm = now
            try {
                val b = prefs.baseUrl.trimEnd('/').let { if (it.endsWith("/v1beta") || it.endsWith("/v1")) it else "$it/v1beta" }
                val req = Request.Builder().url("$b/models?pageSize=1").header("x-goog-api-key", key).get().build()
                // ۲.۳۲.۸: هر دو استخر (اصلی و درخواست دوم) گرم می‌شوند؛ پاسخ موفق یعنی اتصال تازه است و پیش از رونویسی دور ریخته نمی‌شود
                // (تا ۲.۳۲.۷ بعد از بیکاری بیش از ۴٫۵ دقیقه، رونویسی اول همان اتصالِ تازه‌ی گرم‌شده در لحظه‌ی بیدارباش را evict می‌کرد)
                for (c in listOf(SHARED_HTTP, FRESH_HTTP)) c.newCall(req).enqueue(object : Callback {
                    override fun onResponse(call: Call, response: Response) { if (c === SHARED_HTTP) lastPrewarmOkAt = System.currentTimeMillis(); try { response.close() } catch (_: Throwable) {} }
                    override fun onFailure(call: Call, e: IOException) {}
                })
            } catch (_: Throwable) {}
        }

        /** کش حافظه‌ای شماره‌ی thinkingConfig پذیرفته‌شده (کنار Prefs، برای نخواندن مکرر) */
        private val accepted = java.util.concurrent.ConcurrentHashMap<String, Int>()
        /** «off» در تنظیمات یعنی کمترین سطح فکر، نه «هیچ تنظیمی» (که مدل را به پیش‌فرض نامعلوم خودش می‌سپرد). */
        fun thinkingLevelFor(pref: String): String = if (pref.isBlank() || pref == "off") "minimal" else pref

        /** متن پاسخ (بدون بخش‌های thought) از JSON خام generateContent. */
        fun answerText(raw: String): String = try {
            val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("text") && !p.optBoolean("thought", false)) sb.append(p.getString("text"))
            }
            sb.toString().trim()
        } catch (_: Exception) { "" }

        /** جواب مدل به بله/نه: فقط کلمه‌ی اول متن پاسخ (نه contains روی کل JSON). */
        fun parseYesNo(text: String): String {
            val w = text.trim().lowercase().trim('"', '\'', '.', ' ', '`').split(Regex("\\s+")).firstOrNull().orEmpty().trim('"', '.', ',')
            return when (w) { "yes" -> "yes"; "no" -> "no"; else -> "unclear" }
        }
    }

    private val http = SHARED_HTTP

    private val json = "application/json; charset=utf-8".toMediaType()

    private fun base(): String {
        val b = prefs.baseUrl.trimEnd('/')
        // اگر کاربر خودش /v1beta را نوشته بود، تکرار نکن
        return if (b.endsWith("/v1beta") || b.endsWith("/v1")) b else "$b/v1beta"
    }

    private val kv by lazy { prefs.memKV() }
    private fun today() = ModelQuota.pacificDay(System.currentTimeMillis())

    @Synchronized private fun dayOut(): Set<String> = try { ModelQuota.exhausted(kv.get(ModelQuota.K_EXHAUSTED), today()) } catch (_: Exception) { emptySet() }
    @Synchronized private fun coolingNow(): Set<String> = try { ModelQuota.cooling(kv.get(ModelQuota.K_COOLDOWN), System.currentTimeMillis()) } catch (_: Exception) { emptySet() }

    /** ۲.۳۰.۲: مدل‌های این درخواست (ModelQuota.usable): خنک‌شده‌های کوتاه آخر صف، نه حذف؛ تمام‌شده‌های امروز حذف. */
    private fun usable(chain: List<String>): List<String> = ModelQuota.usable(chain, dayOut(), coolingNow())

    /** ۲.۳۰.۲: 429 دقیقه‌ای ⇒ همین مدل چند ثانیه (retryDelay سرور) کنار می‌رود و درخواست بی‌معطلی سراغ مدل بعدی زنجیره می‌رود. */
    private fun minuteQuota(model: String, body: String, why: String) {
        val ms = ModelQuota.minuteCooldownMs(body)
        val now = System.currentTimeMillis()
        try { synchronized(this) { kv.put(ModelQuota.K_COOLDOWN, ModelQuota.markCooldown(kv.get(ModelQuota.K_COOLDOWN), model, now + ms, now)) } } catch (_: Exception) {}
        skipWhy[model] = "$why, cooldown ${ms / 1000}s"
        logThinking("model: $model 429/minute ($why) → next model; this one rests ${ms / 1000}s")
    }

    /** خطای نهایی وقتی هیچ مدلی از [chain] جواب نداد (ModelQuota.allOut) */
    private fun allOutError(chain: List<String>, anyQuota: Boolean, last: GeminiException?, prefix: String = ""): GeminiException =
        when (ModelQuota.allOut(chain, dayOut(), anyQuota)) {
            ModelQuota.AllOut.DAY -> GeminiException(prefix + ModelQuota.TODAY_TEXT, quotaToday = true)
            ModelQuota.AllOut.MINUTE -> GeminiException(prefix + ModelQuota.MINUTE_TEXT)
            // ۲.۳۲.۱۴ §49: همه از کار افتاده (5xx/بی‌پاسخی) ⇒ یک جمله‌ی کوتاه و صادق، نه متن خطای فنی
            ModelQuota.AllOut.BUSY -> (if (last == null || last.message.orEmpty().startsWith("خطای 5")) GeminiException(prefix + ModelRace.DOWN_SHOWN) else last)
                // 2.32.40 §131: every model of the chain failed (5xx / no answer) — a non-fatal report (stack of this call, cause = last error)
                .also { Reporter.nonFatal("model.chain", it) }
        }

    /** چرا هر مدل کنار رفته (برای گزارش صدا؛ فقط در حافظه) */
    private val skipWhy = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Synchronized private fun markCooldown(model: String, ms: Long, why: String) {
        val now = System.currentTimeMillis()
        try { kv.put(ModelQuota.K_COOLDOWN, ModelQuota.markCooldown(kv.get(ModelQuota.K_COOLDOWN), model, now + ms, now)) } catch (_: Exception) {}
        skipWhy[model] = "$why, cooldown ${ms / 60_000} min"
        logThinking("model: $model skipped for ${ms / 60_000} min ($why; not for the day)")
    }

    /** خطای 429 روزانه/404 تا نیمه‌شب؛ بی‌پاسخی و 5xx فقط چند دقیقه (ModelQuota.skipFor) */
    private fun skip(model: String, code: Int, body: String, timeout: Boolean, why: String) {
        when (ModelQuota.skipFor(code, body, timeout)?.first) {
            ModelQuota.Skip.DAY -> { skipWhy[model] = "$why, until PT midnight"; markExhausted(model, why) }
            ModelQuota.Skip.COOLDOWN -> {
                // ۲.۲۴: دومین 429 (غیردقیقه‌ای) امروز = سهمیه‌ی روزانه تمام شد؛ تا نیمه‌شب PT دوباره امتحان نمی‌شود
                val hits = if (!timeout && ModelQuota.isQuotaError(code, body)) noteQuotaHit(model) else 0
                if (ModelQuota.exhaustedAfterHits(hits)) { skipWhy[model] = "$why x$hits today, until PT midnight"; markExhausted(model, "$why x$hits today → daily quota memo") }
                // 2.32.39 §130: the n-th 5xx of this model today rests it longer (5 → 15 → 45 min); still last in the chain, never dropped
                else if (!timeout && code >= 500) { val n = note5xx(model); markCooldown(model, ServerBusyBackoff.cooldownMs(n), if (n > 1) "$why x$n today" else why) }
                else markCooldown(model, ModelQuota.skipFor(code, body, timeout)!!.second, why)
            }
            null -> {}
        }
    }

    @Synchronized private fun markExhausted(model: String, why: String = "429/day") {
        try { kv.put(ModelQuota.K_EXHAUSTED, ModelQuota.markExhausted(kv.get(ModelQuota.K_EXHAUSTED), model, today())) } catch (_: Exception) {}
        logThinking("model: $model unavailable until PT midnight ($why; quota memo for PT day ${today()}, not retried until reset)")
    }

    @Synchronized private fun noteQuotaHit(model: String): Int = try {
        val (j, n) = ModelQuota.noteQuotaHit(kv.get(ModelQuota.K_QUOTA_HITS), model, today())
        kv.put(ModelQuota.K_QUOTA_HITS, j); n
    } catch (_: Exception) { 0 }

    /** 2.32.39 §130: count of 5xx answers of [model] in this PT day (same store format as the 429 memo) */
    @Synchronized private fun note5xx(model: String): Int = try {
        val (j, n) = ModelQuota.noteQuotaHit(kv.get(ServerBusyBackoff.K_5XX_HITS), model, today())
        kv.put(ServerBusyBackoff.K_5XX_HITS, j); n
    } catch (_: Exception) { 1 }

    @Synchronized private fun countCall(model: String) {
        try { kv.put(ModelQuota.K_USAGE, ModelQuota.addUsage(kv.get(ModelQuota.K_USAGE), today(), model)) } catch (_: Exception) {}
    }


    private fun acceptedIndex(model: String, want: ThinkingPolicy.Want): Int {
        val k = ThinkingPolicy.cacheKey(model, want)
        return accepted[k] ?: (try { prefs.thinkingAccepted(k) } catch (_: Exception) { 0 }).also { accepted[k] = it }
    }

    private fun rememberIndex(model: String, want: ThinkingPolicy.Want, index: Int) {
        val k = ThinkingPolicy.cacheKey(model, want)
        if (accepted[k] == index) return
        accepted[k] = index
        try { prefs.setThinkingAccepted(k, index) } catch (_: Exception) {}
    }

    /**
     * thinkingConfig بعدی در زنجیره، یا null وقتی زنجیره تمام شد (آن وقت درخواست بدون تنظیم فرستاده و در گزارش ثبت می‌شود).
     */
    private fun thinkingAt(chain: List<JSONObject>, index: Int): JSONObject? = chain.getOrNull(index)?.let { JSONObject(it.toString()) }

    /**
     * @param model مدل این درخواست (مسیر سریع: مدل سبک)
     * @param think سطح فکر صریح؛ هرگز بی‌تنظیم نمی‌ماند مگر همه‌ی گزینه‌های زنجیره رد شوند
     * @param maxOutputTokens سقف خروجی (مسیر سریع ~۵۱۲)
     */
    suspend fun generate(
        systemInstruction: String,
        contents: JSONArray,
        tools: JSONArray,
        model: String = prefs.model,
        think: ThinkingPolicy.Want = if (prefs.thinking.isBlank() || prefs.thinking == "off") ThinkingPolicy.Want.MINIMAL else ThinkingPolicy.taskWant(prefs.thinking),
        maxOutputTokens: Int? = null,
        quick: Boolean = false
    ): ModelTurn {
        if (prefs.apiKey.isBlank()) throw GeminiException("کلید API وارد نشده است. از تنظیمات واردش کنید.")
        // 429 روزانه، 5xx یا بی‌پاسخی: مدل بعدی زنجیره تا نیمه‌شب PT
        val chain = if (quick) ModelQuota.quickChain(model) else ModelQuota.taskChain(model)
        val models = usable(chain)
        var quotaHit = false
        var lastErr: GeminiException? = null
        // مدل اصلی کنار گذاشته شده: دلیلش در گزارش صدا (قبلاً بی‌صدا روی مدل lite می‌رفت)
        chain.firstOrNull()?.takeIf { it != models.firstOrNull() }?.let { logThinking("model: $it not used first (${skipWhy[it] ?: "unavailable today"}) → ${models.firstOrNull() ?: "none"}") }
        // ۲.۳۲.۱۴ §49 (ModelRace): گام کار — زنجیره‌ی پلکانی با سقف کل؛ مدل خنک‌شده فقط وقتی مدل تازه‌ای در جریان نیست
        if (!quick && models.size > 1) return race(chain, models, coolingNow(), systemInstruction, contents, tools, think, maxOutputTokens)
        // ۲.۳۲.۱۷ §94 (QuickHedge): مسیر سریع — درخواست دوم زود و به مدل دیگر (line 10–15: همان مدل بعد از ۲٫۸ ثانیه، 503، کل ۷ ثانیه)
        val second = if (quick && models.size > 1) QuickHedge.second(models, models[0], coolingNow()) else null
        if (quick && second != null) {
            val qr = quickRace(models[0], second, models.last(), systemInstruction, contents, tools, think, maxOutputTokens)
            if (qr.turn != null) return qr.turn
            if (qr.quota) quotaHit = true
            if (qr.err != null) lastErr = qr.err
            for (m in models.filter { it != models[0] && it != second }) {
                logThinking("fallback: using $m after $second (${skipWhy[second] ?: lastErr?.message?.take(60) ?: "failed"})")
                val c = JSONArray(contents.toString()).also { ModelHistory.forOtherModel(it) }
                val o = try { generateOn(systemInstruction, c, tools, m, think, maxOutputTokens, fallback = true, last = m == models.last()) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: GeminiException) { Outcome.Failed(e) }
                when (o) {
                    is Outcome.Ok -> { lastModel = m; return o.turn }
                    Outcome.Quota -> quotaHit = true
                    Outcome.Unavailable -> {}
                    is Outcome.Failed -> { lastErr = o.e; skipWhy[m] = "error: ${o.e.message?.take(60)}" }
                }
            }
            throw allOutError(chain, quotaHit, lastErr)
        }
        for ((i, m) in models.withIndex()) {
            if (i > 0) logThinking("fallback: using $m after ${models[i - 1]} (${skipWhy[models[i - 1]] ?: lastErr?.message?.take(60) ?: "failed"})")
            // امضای فکر مدل دیگر برای این مدل معتبر نیست
            val c = if (i > 0) JSONArray(contents.toString()).also { ModelHistory.forOtherModel(it) } else contents
            val last = i == models.lastIndex
            // ۲.۳۰.۲: خطای غیرسهمیه‌ای یک مدل (۴۰۰/۴۰۳، دو بار قطع اتصال، پاسخ خراب) قبلاً کل زنجیره را رها می‌کرد؛ حالا مدل بعدی
            val outcome = try {
                if (quick && i == 0) hedged(m) { generateOn(systemInstruction, c, tools, m, think, maxOutputTokens, fallback = false, last = last) }
                else generateOn(systemInstruction, c, tools, m, think, maxOutputTokens, fallback = i > 0, last = last)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: GeminiException) { Outcome.Failed(e) }
            when (val r = outcome) {
                is Outcome.Ok -> { lastModel = m; return r.turn }
                Outcome.Quota -> quotaHit = true
                Outcome.Unavailable -> {}
                is Outcome.Failed -> { lastErr = r.e; skipWhy[m] = "error: ${r.e.message?.take(60)}" }
            }
        }
        throw allOutError(chain, quotaHit, lastErr)
    }

    /**
     * ۲.۳۲.۱۴ §49: diag 251–268 — گام ۳ کار ۲۲٫۵ ثانیه (3.1 ۶٫۵ ثانیه تا 503، helium خنک‌شده ۳٫۳ ثانیه تا 503، بعد 3.5). حالا مدل بعدی اگر
     * قبلی تا [ModelRace.STAGGER_MS] جواب نداد هم‌زمان شروع می‌شود (شکست زود ⇒ بی‌معطلی)، اولین جواب درست برنده و بقیه لغو، کل گام ≤ [ModelRace.STEP_CAP_MS].
     */
    private suspend fun race(chain: List<String>, models: List<String>, cooling: Set<String>, systemInstruction: String, contents: JSONArray, tools: JSONArray,
                             think: ThinkingPolicy.Want, maxOutputTokens: Int?): ModelTurn = coroutineScope {
        val t0 = System.currentTimeMillis()
        val results = kotlinx.coroutines.channels.Channel<Pair<Int, Outcome>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val jobs = ArrayList<kotlinx.coroutines.Job>()
        val done = HashSet<Int>()
        var started = 0
        var quotaHit = false
        var lastErr: GeminiException? = null
        fun start(i: Int) {
            val m = models[i]
            if (i > 0) logThinking("fallback: starting $m at +${System.currentTimeMillis() - t0}ms (${skipWhy[models[i - 1]] ?: if ((i - 1) in done) "failed" else "no answer yet"})")
            val c = if (i > 0) JSONArray(contents.toString()).also { ModelHistory.forOtherModel(it) } else contents
            jobs.add(launch {
                val o = try { generateOn(systemInstruction, c, tools, m, think, maxOutputTokens, fallback = i > 0, last = i == models.lastIndex) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: GeminiException) { Outcome.Failed(e) }
                results.trySend(i to o)
            })
            started++
        }
        try {
            start(0)
            while (true) {
                val elapsed = System.currentTimeMillis() - t0
                val running = started - done.size
                if (started < models.size) {
                    val anyFreshRunning = (0 until started).any { it !in done && models[it] !in cooling }
                    if (ModelRace.shouldStart(started, elapsed, running == 0, models[started] !in cooling, anyFreshRunning)) { start(started); continue }
                }
                if (ModelRace.giveUp(elapsed, running, models.size - started)) {
                    if (running > 0) logThinking("model step cap ${ModelRace.STEP_CAP_MS}ms reached → giving up (${running} still running)")
                    break
                }
                // مدل بعدی خنک‌شده است و مدل تازه‌ای هنوز در جریان ⇒ تا رسیدن یک جواب (یا سقف) صبر، نه چرخش ۵۰ میلی‌ثانیه‌ای
                val blockedByFresh = started < models.size && models[started] in cooling && (0 until started).any { it !in done && models[it] !in cooling }
                val nextAt = if (started < models.size && !blockedByFresh) ModelRace.startAt(started) else ModelRace.STEP_CAP_MS
                val wait = (minOf(nextAt, ModelRace.STEP_CAP_MS) - elapsed).coerceAtLeast(50L)
                val r = withTimeoutOrNull(wait) { results.receive() } ?: continue
                done.add(r.first)
                when (val o = r.second) {
                    is Outcome.Ok -> { lastModel = models[r.first]; return@coroutineScope o.turn }
                    Outcome.Quota -> quotaHit = true
                    Outcome.Unavailable -> {}
                    is Outcome.Failed -> { lastErr = o.e; skipWhy[models[r.first]] = "error: ${o.e.message?.take(60)}" }
                }
            }
            throw allOutError(chain, quotaHit, lastErr)
        } finally { jobs.forEach { it.cancel() } }
    }

    private class QuickRace(val turn: ModelTurn?, val quota: Boolean, val err: GeminiException?)

    /**
     * ۲.۳۲.۱۷ §94: مدل اول؛ اگر تا [QuickHedge.at] جواب نداد یا زود شکست خورد، [second] هم‌زمان. اولین جواب درست برنده و دیگری لغو.
     */
    private suspend fun quickRace(primary: String, second: String, lastOfChain: String, systemInstruction: String, contents: JSONArray, tools: JSONArray,
                                  think: ThinkingPolicy.Want, maxOutputTokens: Int?): QuickRace = coroutineScope {
        val t0 = System.currentTimeMillis()
        val names = listOf(primary, second)
        val startedAt = LongArray(2)
        val results = kotlinx.coroutines.channels.Channel<Pair<Int, Outcome>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val jobs = ArrayList<kotlinx.coroutines.Job>()
        fun start(i: Int) {
            startedAt[i] = System.currentTimeMillis()
            val c = if (i > 0) JSONArray(contents.toString()).also { ModelHistory.forOtherModel(it) } else contents
            jobs.add(launch {
                val o = try { generateOn(systemInstruction, c, tools, names[i], think, maxOutputTokens, fallback = i > 0, last = names[i] == lastOfChain) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: GeminiException) { Outcome.Failed(e) }
                results.trySend(i to o)
            })
        }
        val hedgeAt = QuickHedge.at(SttLatency.quick.p75(primary))
        var started = 1; var done = 0
        var quota = false; var err: GeminiException? = null
        try {
            start(0)
            while (true) {
                val elapsed = System.currentTimeMillis() - t0
                if (elapsed >= ModelRace.STEP_CAP_MS) { logThinking("quick: step cap ${ModelRace.STEP_CAP_MS}ms reached → giving up"); break }
                val wait = (if (started < 2) hedgeAt - elapsed else ModelRace.STEP_CAP_MS - elapsed).coerceAtLeast(1L)
                val r = withTimeoutOrNull(wait) { results.receive() }
                if (r == null) {
                    if (started < 2) { logThinking("quick: no answer from $primary after ${System.currentTimeMillis() - t0}ms → hedged on $second (§94)"); start(1); started = 2 }
                    continue
                }
                done++
                when (val o = r.second) {
                    is Outcome.Ok -> {
                        val ms = System.currentTimeMillis() - startedAt[r.first]
                        SttLatency.quick.record(names[r.first], ms)
                        if (r.first == 1) SttLatency.quick.recordLoss(primary, System.currentTimeMillis() - t0)
                        lastModel = names[r.first]
                        persistLatency()
                        return@coroutineScope QuickRace(o.turn, quota, err)
                    }
                    Outcome.Quota -> quota = true
                    Outcome.Unavailable -> {}
                    is Outcome.Failed -> { err = o.e; skipWhy[names[r.first]] = "error: ${o.e.message?.take(60)}" }
                }
                if (started < 2) { logThinking("quick: $primary failed after ${System.currentTimeMillis() - t0}ms (${skipWhy[primary] ?: "unavailable"}) → $second now (§94)"); start(1); started = 2; continue }
                if (done >= started) break
            }
            QuickRace(null, quota, err)
        } finally { jobs.forEach { it.cancel() } }
    }

    /** اولین جواب موفق از یک یا (بعد از [QUICK_HEDGE_MS]) دو درخواست هم‌زمان */
    private suspend fun hedged(model: String, call: suspend () -> Outcome): Outcome = coroutineScope {
        // خطای هر درخواست به Outcome.Failed تبدیل می‌شود تا شکست یکی، دیگری (یا مدل بعدی) را از بین نبرد
        suspend fun safe(): Outcome = try { call() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: GeminiException) { Outcome.Failed(e) }
        val t0 = System.currentTimeMillis()
        val a = async { safe().also { if (it is Outcome.Ok) SttLatency.quick.record(model, System.currentTimeMillis() - t0) } }
        // ۲.۳۲.۲: درخواست دوم به همان مدل بعد از ۱٫۴ برابر زمان معمولش (۲٫۵ تا ۳٫۵ ثانیه)؛ مدلی که همیشه ۳ ثانیه است با ۲٫۵ ثانیه‌ی ثابت
        // در هر نوبت دو برابر هزینه داشت بی‌آن‌که زودتر جواب بدهد (لاگ ۲.۳۲.۱: «hedged» و کل ۳٫۴ ثانیه)
        // ۲.۳۲.۵: صدک ۷۵ زمان‌های اخیر همین مدل × ۱٫۴ (۲٫۵ تا ۶ ثانیه)؛ لاگ ۲.۳۲.۴: مدل ۳–۴ ثانیه، درخواست دوم در ۲٫۵ ثانیه هر بار
        val hedgeAt = if (SttLatency.quick.recentTimeout()) QUICK_HEDGE_MS
            else SttLatency.quick.hedgeMs(model, SttLatency.QUICK_SEED_MS, 0L, SttLatency.QUICK_MIN_MS, SttLatency.QUICK_MAX_MS)
        val early = withTimeoutOrNull(hedgeAt) { a.await() }
        if (early != null) return@coroutineScope early
        // 429 همین مدل در این فاصله: درخواست دوم به همان مدل فقط سهمیه را بیشتر می‌سوزاند
        if (model in coolingNow()) return@coroutineScope a.await()
        logThinking("quick: no answer from $model after ${hedgeAt}ms → hedged second request")
        val b = async { safe() }
        val first = kotlinx.coroutines.selects.select<Pair<Int, Outcome>> { a.onAwait { 0 to it }; b.onAwait { 1 to it } }
        val result = if (first.second is Outcome.Ok) first.second else (if (first.first == 0) b else a).await()
        // درخواست دوم برد: مدل اول دست‌کم این‌قدر طول کشید (تا دفعه‌ی بعد درخواست دوم دیرتر برود)
        if (first.first == 1 && first.second is Outcome.Ok) SttLatency.quick.recordLoss(model, System.currentTimeMillis() - t0)
        a.cancel(); b.cancel()
        persistLatency()
        result
    }

    private fun logThinking(msg: String) { try { DastyarApp.app.speaker.log(msg) } catch (_: Throwable) {} }

    private sealed class Outcome {
        class Ok(val turn: ModelTurn) : Outcome()
        /** سهمیه‌ی این مدل تمام شد */
        object Quota : Outcome()
        /** خطای سرور، بی‌پاسخی یا مدل جایگزینی که وجود ندارد */
        object Unavailable : Outcome()
        /** ۲.۳۰.۲: خطای دیگر این مدل (۴۰۰/۴۰۳/اتصال/پاسخ خراب) — مدل بعدی زنجیره امتحان می‌شود */
        class Failed(val e: GeminiException) : Outcome()
    }

    /** آخرین مدلی که جواب داد (برای گزارش) */
    @Volatile var lastModel: String = ""
        private set

    /** کلاینت درخواست‌های مدل با سقف [ModelQuota.TIMEOUT_S] ثانیه */
    private val modelHttp by lazy {
        http.newBuilder().readTimeout(ModelQuota.TIMEOUT_S, TimeUnit.SECONDS).callTimeout(ModelQuota.TIMEOUT_S, TimeUnit.SECONDS).build()
    }

    private suspend fun generateOn(
        systemInstruction: String, contents: JSONArray, tools: JSONArray, model: String,
        think: ThinkingPolicy.Want, maxOutputTokens: Int?, fallback: Boolean, last: Boolean = true
    ): Outcome = withContext(Dispatchers.IO) {
        val key = prefs.apiKey

        val chain = ThinkingPolicy.chain(model, think)
        var thinkIdx = acceptedIndex(model, think).coerceIn(0, chain.size)
        val gen = JSONObject().put("temperature", 0.2)
        if (maxOutputTokens != null) gen.put("maxOutputTokens", maxOutputTokens)
        fun applyThinking() {
            gen.remove("thinkingConfig")
            thinkingAt(chain, thinkIdx)?.let { gen.put("thinkingConfig", it) }
        }
        applyThinking()
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            .put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "ANY")))
            .put("generationConfig", gen)

        val url = "${base()}/models/$model:generateContent"
        var attempt = 0
        while (true) {
            attempt++
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(json))
                .build()
            countCall(model)
            try {
                modelHttp.newCall(req).await().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (ModelQuota.isQuotaError(resp.code, text)) {
                        if (ModelQuota.isPerMinute(text)) {
                            // ۲.۳۰.۲: مدل بعدی هست ⇒ بی‌معطلی سراغش (قبلاً ۲٫۵ ثانیه صبر و دوباره همین مدل)؛ فقط آخرین مدل یک بار صبر می‌کند
                            if (last && attempt <= 1) { skipWhy[model] = "429/minute"; delay(2500L); return@use null }
                            minuteQuota(model, text, "429/minute")
                            return@withContext Outcome.Quota
                        }
                        skip(model, resp.code, text, false, if (ModelQuota.isPerDay(text)) "429/day" else "429")
                        return@withContext Outcome.Quota
                    }
                    if (resp.code == 404) {
                        skip(model, 404, text, false, "404 model not found")
                        return@withContext Outcome.Unavailable
                    }
                    if (resp.code >= 500) {
                        skip(model, resp.code, text, false, "http ${resp.code}")
                        return@withContext Outcome.Unavailable
                    }
                    if (ThinkingPolicy.isThinkingError(resp.code, text) && thinkIdx < chain.size) {
                        // این مدل این شکل thinkingConfig را نمی‌پذیرد: گزینه‌ی بعدی زنجیره (minimal → low → …)
                        logThinking("$model rejected thinkingConfig ${thinkingAt(chain, thinkIdx)} (${errorMessage(text).take(80)})")
                        thinkIdx++
                        if (thinkIdx >= chain.size) logThinking("$model rejected all thinking configs (${think.name}); using model default")
                        applyThinking()
                        attempt--
                        return@use null
                    }
                    if (ThinkingPolicy.maybeConfigError(resp.code, text, gen.has("thinkingConfig")) && thinkIdx < chain.size) {
                        // ۴۰۰ کلی با thinkingConfig: یک بار بی‌تنظیم فکر (مدل کنار نمی‌رود)
                        logThinking("$model 400 with thinkingConfig (${errorMessage(text).take(80)}) → retry without it")
                        thinkIdx = chain.size
                        applyThinking()
                        attempt--
                        return@use null
                    }
                    if (!resp.isSuccessful) throw GeminiException("خطای ${resp.code}: ${errorMessage(text)}")
                    rememberIndex(model, think, thinkIdx)
                    parse(text)
                }?.let { return@withContext Outcome.Ok(it) }
            } catch (e: GeminiException) {
                // پاسخ خالی یا فراخوانی خراب (MALFORMED_FUNCTION_CALL): یک بار دیگر
                if (e.retryable && attempt <= 2) { delay(400); continue }
                throw e
            } catch (e: java.io.InterruptedIOException) {
                // بی‌پاسخی بیش از سقف: فقط چند دقیقه کنار می‌رود (نه تا نیمه‌شب)
                skip(model, 0, "", true, "timeout ${ModelQuota.TIMEOUT_S}s")
                return@withContext Outcome.Unavailable
            } catch (e: IOException) {
                if (attempt <= 1) { delay(1000); continue }
                throw GeminiException("اتصال به Gemini برقرار نشد (${e.message}). اگر در ایران هستید Base URL پراکسی یا VPN را بررسی کنید.")
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw GeminiException("unreachable")
    }

    /** پایان‌هایی که با تلاش دوباره معمولاً درست می‌شوند (نه SAFETY/RECITATION که همیشه همان‌اند). */
    private fun isRetryableFinish(f: String) = f.isEmpty() || f == "MALFORMED_FUNCTION_CALL" || f == "OTHER" || f == "STOP" || f == "UNEXPECTED_TOOL_CALL"

    private fun errorMessage(text: String): String = try {
        JSONObject(text).optJSONObject("error")?.optString("message") ?: text.take(300)
    } catch (_: Exception) { text.take(300) }

    private fun parse(text: String): ModelTurn {
        val root = JSONObject(text)
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val block = root.optJSONObject("promptFeedback")?.optString("blockReason")
            throw GeminiException("پاسخی از مدل نیامد${if (!block.isNullOrEmpty()) " ($block)" else ""}.", retryable = block.isNullOrEmpty())
        }
        val finish = cands.getJSONObject(0).optString("finishReason")
        val content = cands.getJSONObject(0).optJSONObject("content")
            ?: throw GeminiException("پاسخ مدل خالی بود ($finish).", retryable = isRetryableFinish(finish))
        if ((content.optJSONArray("parts")?.length() ?: 0) == 0 && isRetryableFinish(finish))
            throw GeminiException("پاسخ مدل خالی بود ($finish).", retryable = true)
        if (!content.has("role")) content.put("role", "model")
        val parts = content.optJSONArray("parts") ?: JSONArray()
        val calls = mutableListOf<FunctionCall>()
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            p.optJSONObject("functionCall")?.let { fc ->
                calls.add(FunctionCall(
                    fc.optString("id").ifEmpty { null },
                    fc.getString("name"),
                    fc.optJSONObject("args") ?: JSONObject()
                ))
            }
            if (p.has("text") && !p.optBoolean("thought", false)) sb.append(p.getString("text"))
        }
        return ModelTurn(content, calls.firstOrNull(), sb.toString().trim(), calls)
    }

    /** تبدیل صدا به متن با Gemini (سریع و دقیق برای فارسی). */
    /** @param wakeWord اسم دستیار/کلمه‌ی بیدارباش تا اگر واقعاً گفته شد درست نوشته شود (برای تأیید دوم بیدارباش). */
    /** مسیر آخرین رونویسی برای گزارش صدا (مثلاً «gemini:gemini-3.5-flash-lite» یا «gemini:…+hedge») */
    @Volatile var lastSttPath: String = ""
        private set

    /**
     * رونویسی گفتار با کمترین سطح فکر (روی مدل‌های فکرکننده، فکر پیش‌فرض رونویسی ۴-۵ ثانیه‌ای را به ۸-۱۲ ثانیه می‌رساند).
     * اگر مدل اول تا [SttPolicy.HEDGE_MS] جواب نداد یا خطا داد، همان صدا هم‌زمان به مدل بعدی زنجیره فرستاده می‌شود و اولین جواب برنده است.
     */
    suspend fun transcribe(wav: ByteArray, wakeWord: String? = null): String = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) throw GeminiException("کلید API وارد نشده است.")
        val prompt = "Transcribe exactly what is said, in its original language and script (usually colloquial Persian). " +
            "Output only the transcript, nothing else. If there is no clear speech, output an empty string." + SttScript.PROMPT_RULE +
            (if (!wakeWord.isNullOrBlank()) " The assistant's name is «$wakeWord»" + (if (WakeMatcher.aliases(wakeWord).contains("Velora")) " (Velora)" else "") +
                "; only if the speaker clearly says that exact name, write it exactly as «$wakeWord». Never insert it otherwise, and keep similar-sounding words or other names exactly as they were said." else "")
        transcribeHedged(key, wav, prompt, structured = false)
    }

    /**
     * ۲.۳۲.۱۹ §102 (SttSecondOpinion): نظر دوم روی مدلی غیر از مدلِ رونویسی اول ([firstPath] = lastSttPath، «gemini:<مدل>…»)، با پرامپت
     * سادهٔ بی‌زمینه (مستقل از رونویسی با زمینه) و فقط یک درخواست. null = مدل دیگری نیست، یا خطا/مهلت.
     */
    suspend fun transcribeSecond(wav: ByteArray, wakeWord: String?, firstPath: String, otherVoices: Boolean = false): String? = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) return@withContext null
        val first = firstPath.removePrefix("gemini:").substringBefore('+').trim()
        val m = SttSecondOpinion.pickModel(usable(ModelQuota.quickChain(prefs.quickModel)), first) ?: return@withContext null
        val prompt = "Transcribe exactly what is said, in its original language and script (usually colloquial Persian). " +
            "Output only the transcript, nothing else. If there is no clear speech, output an empty string." + SttScript.PROMPT_RULE +
            (if (!wakeWord.isNullOrBlank()) " The assistant's name is «$wakeWord»; only if the speaker clearly says that exact name, write it exactly as «$wakeWord». Never insert it otherwise." else "") +
            MainSpeaker.rule(otherVoices)
        val audio = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)
        val limit = SttPolicy.deadlineMs((wav.size - 44).coerceAtLeast(0) / 32L)
        try { withTimeoutOrNull(limit) { TurnFallback.cleanTranscript(transcribeWith(key, m, audio, prompt, false, FRESH_HTTP)) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    }

    /**
     * ۲.۲۹.۳: رونویسی با زمینه (درز ارائه‌دهنده: [ContextTranscriber]). پرامپت و خواندن JSON در [SttContext] است و به
     * Gemini وابسته نیست؛ این‌جا فقط فرستادن صوت + متن و گرفتن JSON (responseMimeType). JSON نامعتبر ← همان متن، بی پرسش تأیید.
     */
    override suspend fun transcribeInContext(wav: ByteArray, req: SttContext.Request): SttContext.Result = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) throw GeminiException("کلید API وارد نشده است.")
        val raw = transcribeHedged(key, wav, SttContext.buildPrompt(req, SttScript.PROMPT_RULE), structured = true)
        val r = SttContext.parse(raw) ?: SttContext.fallback(TurnFallback.cleanTranscript(raw))
        r.copy(text = TurnFallback.cleanTranscript(r.text))
    }

    /** همان مسیر رونویسی (مدل اصلی + پشتیبان هم‌زمان، سقف زمانی کل) برای هر دو نوع پرامپت */
    private suspend fun transcribeHedged(key: String, wav: ByteArray, prompt: String, structured: Boolean): String = coroutineScope {
        val audio = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP)
        val chain = ModelQuota.quickChain(prefs.quickModel)
        val usableModels = usable(chain)
        // ۲.۳۲.۲: مدلی که اخیراً سریع‌تر رونویسی کرده اول (SttLatency)
        val plan = SttLatency.stt.order(SttPolicy.hedgePlan(usableModels))
        if (plan.isEmpty()) throw GeminiException("تشخیص گفتار: ${ModelQuota.TODAY_TEXT}", quotaToday = true)
        // ۲.۳۰.۲: مدل سوم زنجیره فقط وقتی هر دو مدل اول شکست خوردند (قبلاً با دو 429 رونویسی شکست می‌خورد و flash-lite-latest هرگز امتحان نمی‌شد)
        val backup = SttPolicy.backup(usableModels)
        val all = plan + backup
        val done = CompletableDeferred<String>()
        val primaryFailed = CompletableDeferred<Unit>()
        val planFailed = CompletableDeferred<Unit>()
        val failures = java.util.concurrent.atomic.AtomicInteger()
        // ۲.۳۲.۲: درخواست دوم بعد از ۱٫۴ برابر زمان معمول همان مدل (نه ۲٫۲ ثانیه‌ی ثابت برای همه)
        // ۲.۳۲.۴: در شروع سرد زودتر (SttPolicy.hedgeAfter) و روی اتصال تازه (FRESH_HTTP)
        val audioMs = (wav.size - 44).coerceAtLeast(0) / 32L
        val hedgeAfter = SttPolicy.hedgeAfter(SttLatency.stt, plan[0], audioMs)
        // ۲.۳۲.۵: بعد از بیکاری بیش از عمر اتصال‌ها، استخر از اول خالی (اتصال تازه برای درخواست اول، بی درخواست دوم زودهنگام)
        if (AdaptiveHedge.shouldEvictPool(maxOf(SttLatency.stt.lastOkAt, SttLatency.quick.lastOkAt, lastPrewarmOkAt), System.currentTimeMillis())) {
            dropStaleConnections(); logThinking("stt: idle > ${AdaptiveHedge.IDLE_EVICT_MS / 1000}s → fresh connection for the first request")
        }
        try { AudioDiag.log("stt", "hedge after ${hedgeAfter}ms (${SttPolicy.hedgeReason(SttLatency.stt, plan[0])}, ${SttLatency.stt.samples(plan[0])} samples of ${plan[0]}, ${audioMs}ms audio)") } catch (_: Throwable) {}
        val tStart = System.currentTimeMillis()
        coroutineScope {
            val jobs = all.mapIndexed { i, m ->
                launch {
                    if (i >= plan.size) {
                        planFailed.await()
                        if (done.isCompleted) return@launch
                        logThinking("stt: ${plan.joinToString("+")} failed → backup $m")
                    } else if (i > 0) {
                        withTimeoutOrNull(hedgeAfter) { primaryFailed.await() }
                        if (done.isCompleted) return@launch
                        logThinking("stt: no answer from ${plan[0]} after ${System.currentTimeMillis() - tStart}ms → second request $m (fresh connection)")
                    }
                    try {
                        val t0 = System.currentTimeMillis()
                        val t = transcribeWith(key, m, audio, prompt, structured, client = if (i > 0) FRESH_HTTP else http)
                        SttLatency.stt.record(m, System.currentTimeMillis() - t0, audioMs)
                        if (done.complete(t)) {
                            lastSttPath = "gemini:$m" + if (i > 0) "+hedge(${hedgeAfter}ms)" else ""
                            // درخواست دوم برد: مدل اول دست‌کم تا الان طول کشید (زمانش برای انتخاب بعدی)
                            if (i > 0) SttLatency.stt.recordLoss(plan[0], System.currentTimeMillis() - tStart, audioMs)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        if (i == 0) primaryFailed.complete(Unit)
                        val n = failures.incrementAndGet()
                        if (n >= plan.size) planFailed.complete(Unit)
                        if (n >= all.size) done.completeExceptionally(if (e is GeminiException && e.message?.contains("429") == true) allOutError(chain, true, e, "تشخیص گفتار: ") else e)
                    }
                }
            }
            // ۲.۲۷.۱: سقف کل رونویسی. لاگ ۲.۲۷.۰: «stt 46270ms» (۱۷:۰۶:۳۹) و «stt 54888ms» (۱۷:۲۰:۰۱) — هر دو درخواست (اصلی و
            // پشتیبان) روی شبکه گیر کردند و فقط callTimeout شصت‌ثانیه‌ای OkHttp آن‌ها را بست؛ کاربر یک دقیقه بی‌جواب ماند
            // (۱۷:۰۸:۲۷ و ۱۷:۱۵:۴۱ نوبت بی‌هیچ رونویسی رها شد). حالا بعد از SttPolicy.deadlineMs خطای «پاسخی نیامد» → مسیر خطای گفتار.
            val limit = SttPolicy.deadlineMs((wav.size - 44).coerceAtLeast(0) / 32L)
            try {
                withTimeoutOrNull(limit) { done.await() } ?: run {
                    dropStaleConnections()
                    SttLatency.stt.markTimeout()
                    throw GeminiException("تشخیص گفتار: پاسخی در ${limit / 1000} ثانیه نیامد (اتصال کند)")
                }
            } finally { jobs.forEach { it.cancel() }; persistLatency() }
        }
    }

    /** ۲.۳۲.۵: زمان‌های رونویسی/جواب بعد از بسته شدن برنامه هم بمانند (وگرنه هر باز شدن = «شروع سرد» و درخواست دوم در ۱٫۵ ثانیه) */
    private fun persistLatency() {
        if (!SttLatency.stt.dirty && !SttLatency.quick.dirty) return
        try { prefs.latencyState = org.json.JSONObject().put("stt", SttLatency.stt.dump()).put("quick", SttLatency.quick.dump()).toString() } catch (_: Throwable) {}
    }

    /** یک درخواست رونویسی روی [model] با زنجیره‌ی فکرِ کمینه؛ یک تلاش دوباره برای قطعی لحظه‌ای. */
    private suspend fun transcribeWith(key: String, model: String, audio: String, prompt: String, structured: Boolean = false, client: OkHttpClient = http): String {
        val want = ThinkingPolicy.Want.MINIMAL
        val chain = ThinkingPolicy.chain(model, want)
        var idx = acceptedIndex(model, want).coerceIn(0, chain.size)
        var attempt = 0
        while (true) {
            attempt++
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", audio)))
                .put(JSONObject().put("text", prompt)))))
                .put("generationConfig", JSONObject().put("temperature", 0).put("maxOutputTokens", if (structured) SttPolicy.MAX_TOKENS + 256 else SttPolicy.MAX_TOKENS).apply {
                    thinkingAt(chain, idx)?.let { put("thinkingConfig", it) }
                    if (structured) put("responseMimeType", "application/json")
                })
            val req = Request.Builder()
                .url("${base()}/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(json))
                .build()
            countCall(model)
            try {
                val out = client.newCall(req).await().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (ModelQuota.isQuotaError(resp.code, text)) {
                        // ۲.۳۰.۲: 429 ⇒ همین مدل دوباره امتحان نمی‌شود (هم‌زمان مدل پشتیبان رونویسی را می‌گیرد)
                        if (ModelQuota.isPerMinute(text)) minuteQuota(model, text, "stt 429/minute") else skip(model, resp.code, text, false, "stt ${resp.code}")
                        throw GeminiException("تشخیص گفتار: خطای 429 روی $model")
                    }
                    if (ThinkingPolicy.isThinkingError(resp.code, text) && idx < chain.size) { idx++; return@use null }
                    if (resp.code >= 500 && attempt < 2) { delay(600); return@use null }
                    if (!resp.isSuccessful) throw GeminiException("تشخیص گفتار: خطای ${resp.code}: ${errorMessage(text)}")
                    rememberIndex(model, want, idx)
                    val parts = try { JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") } catch (_: Exception) { null }
                    val sb = StringBuilder()
                    if (parts != null) for (i in 0 until parts.length()) {
                        val p = parts.getJSONObject(i)
                        if (p.has("text") && !p.optBoolean("thought", false)) sb.append(p.getString("text"))
                    }
                    if (structured) sb.toString() else TurnFallback.cleanTranscript(sb.toString())
                }
                if (out != null) return out
                if (attempt > chain.size + 2) throw GeminiException("تشخیص گفتار: پاسخی نیامد")
            } catch (e: IOException) {
                if (attempt < 2) { delay(400); continue }
                throw GeminiException("تشخیص گفتار: اتصال برقرار نشد (${e.message})")
            }
        }
    }

    /**
     * پاسخ کاربر به یک سؤال تأیید: yes / no / unclear (برای جواب‌های طبیعی مثل «همینه»، «اوهوم»، «بفرست بره»).
     * ۶۴ توکن و کمترین سطح فکر، چون روی مدل‌های فکرکننده توکن‌های فکر از همین سقف کم می‌شوند.
     */
    suspend fun classifyYesNo(question: String, answer: String): String = withContext(Dispatchers.IO) {
        val t = quickText("Assistant asked (Persian): \"$question\"\nUser replied: \"$answer\"\n" +
            "Does the user agree/confirm? Answer with exactly one word: yes, no, or unclear.", maxTokens = 64)
        if (t == null) "unclear" else parseYesNo(t)
    }

    /**
     * فراخوانی کوچک و ارزان با مدل lite (بله/نه، استخراج واقعیت‌ها، خلاصه‌ی گفت‌وگو). null یعنی خطا.
     * کمترین سطح فکر با زنجیره‌ی ThinkingPolicy (minimal → low → …).
     */
    suspend fun quickText(prompt: String, maxTokens: Int = 256, temperature: Double = 0.0, timeoutMs: Long = 0L): String? =
        if (timeoutMs > 0) withTimeoutOrNull(timeoutMs) { quickTextRaw(prompt, maxTokens, temperature) } else quickTextRaw(prompt, maxTokens, temperature)

    private suspend fun quickTextRaw(prompt: String, maxTokens: Int, temperature: Double): String? = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) return@withContext null
        // ۲.۳۰.۲: 429 روی مدل اول ⇒ مدل بعدی زنجیره (قبلاً null ⇒ تأیید «آره/نه» unclear و پرسش دوباره)
        for (model in usable(ModelQuota.quickChain(prefs.quickModel))) {
            when (val r = quickTextOn(key, model, prompt, maxTokens, temperature)) {
                QuickResult.Quota -> continue
                is QuickResult.Text -> return@withContext r.text
                QuickResult.Fail -> return@withContext null
            }
        }
        null
    }

    private sealed class QuickResult {
        class Text(val text: String) : QuickResult()
        object Quota : QuickResult()
        object Fail : QuickResult()
    }

    private suspend fun quickTextOn(key: String, model: String, prompt: String, maxTokens: Int, temperature: Double): QuickResult {
        val want = ThinkingPolicy.Want.MINIMAL
        val chain = ThinkingPolicy.chain(model, want)
        var idx = acceptedIndex(model, want).coerceIn(0, chain.size)
        fun body() = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", temperature).put("maxOutputTokens", maxTokens).apply {
                thinkingAt(chain, idx)?.let { put("thinkingConfig", it) }
            })
        repeat(chain.size + 1) {
            val req = Request.Builder().url("${base()}/models/$model:generateContent").header("x-goog-api-key", key)
                .post(body().toString().toRequestBody(json)).build()
            countCall(model)
            try {
                http.newCall(req).await().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (ModelQuota.isQuotaError(resp.code, raw)) {
                        if (ModelQuota.isPerMinute(raw)) minuteQuota(model, raw, "quick 429/minute") else skip(model, resp.code, raw, false, "quick ${resp.code}")
                        return QuickResult.Quota
                    }
                    if (ThinkingPolicy.isThinkingError(resp.code, raw) && idx < chain.size) { idx++; null }
                    else if (!resp.isSuccessful) return if (resp.code >= 500) QuickResult.Quota else QuickResult.Fail
                    else { rememberIndex(model, want, idx); answerText(raw) }
                }?.let { return QuickResult.Text(it) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return QuickResult.Fail }
        }
        return QuickResult.Fail
    }

    /**
     * 2.32.46 §145: one call with a media part (a YouTube link as fileData, a video as inlineData, or nothing for text) + [prompt]: the
     * model watches/reads a tutorial once and returns its steps. Lite chain like [quickText]; longer timeouts (a video takes a while).
     * null = no key / every model failed.
     */
    suspend fun mediaText(prompt: String, media: JSONObject?, maxTokens: Int = 2048, timeoutMs: Long = 150_000L): String? = withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.IO) {
            val key = prefs.apiKey
            if (key.isBlank()) return@withContext null
            val parts = JSONArray().apply { if (media != null) put(media); put(JSONObject().put("text", prompt)) }
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", JSONObject().put("temperature", 0.0).put("maxOutputTokens", maxTokens)).toString()
            val client = http.newBuilder().readTimeout(140, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).callTimeout(150, TimeUnit.SECONDS).build()
            for (model in usable(ModelQuota.quickChain(prefs.quickModel))) {
                val req = Request.Builder().url("${base()}/models/$model:generateContent").header("x-goog-api-key", key).post(body.toRequestBody(json)).build()
                countCall(model)
                try {
                    client.newCall(req).await().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (ModelQuota.isQuotaError(resp.code, raw) || resp.code >= 500) { skip(model, resp.code, raw, false, "media ${resp.code}"); null }
                        else if (!resp.isSuccessful) { logThinking("media: http ${resp.code} on $model"); null }
                        else answerText(raw)
                    }?.let { if (it.isNotBlank()) return@withContext it }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {}
            }
            null
        }
    }

    /** فهرست مدل‌هایی که generateContent دارند، برای دکمه‌ی «تست اتصال». */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) throw GeminiException("اول کلید API را وارد کنید.")
        val req = Request.Builder().url("${base()}/models?pageSize=200").header("x-goog-api-key", key).get().build()
        try {
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw GeminiException("خطای ${resp.code}: ${errorMessage(text)}")
                val arr = JSONObject(text).optJSONArray("models") ?: JSONArray()
                (0 until arr.length()).map { arr.getJSONObject(it) }
                    .filter { m ->
                        val methods = m.optJSONArray("supportedGenerationMethods")
                        methods == null || (0 until methods.length()).any { methods.getString(it) == "generateContent" }
                    }
                    .map { it.getString("name").removePrefix("models/") }
                    .filter { it.startsWith("gemini") }
            }
        } catch (e: IOException) {
            throw GeminiException("اتصال برقرار نشد: ${e.message}")
        }
    }

    /**
     * execute() قابل لغو نیست: بعد از ✕ یا درخواست تازه، فراخوانی قبلی تا ۶۰ ثانیه ادامه می‌یافت.
     * این نسخه با لغو coroutine خود درخواست HTTP را هم لغو می‌کند.
     */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { c ->
        c.invokeOnCancellation { try { cancel() } catch (_: Throwable) {} }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                c.resume(response) { response.close() }
            }
            override fun onFailure(call: Call, e: IOException) {
                if (!c.isCancelled) c.resumeWithException(e)
            }
        })
    }
}
