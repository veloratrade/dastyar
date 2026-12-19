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
    companion object {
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
         * ۲.۲۵.۲: مسیر سریع (۱ تا ۴ کلمه) اگر تا این زمان جواب نداد، همان درخواست دوباره هم‌زمان فرستاده می‌شود و اولین جواب
         * استفاده می‌شود (لاگ ۲.۲۵.۱: ۴٫۹ و ۵٫۵ ثانیه برای مدل سریع؛ معمولاً ~۰٫۹ ثانیه).
         */
        const val QUICK_HEDGE_MS = 2500L

        @Volatile private var lastPrewarm = 0L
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
                SHARED_HTTP.newCall(req).enqueue(object : Callback {
                    override fun onResponse(call: Call, response: Response) { try { response.close() } catch (_: Throwable) {} }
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

    @Synchronized private fun exhaustedToday(): Set<String> {
        val day = try { ModelQuota.exhausted(kv.get(ModelQuota.K_EXHAUSTED), today()) } catch (_: Exception) { emptySet() }
        val cool = try { ModelQuota.cooling(kv.get(ModelQuota.K_COOLDOWN), System.currentTimeMillis()) } catch (_: Exception) { emptySet() }
        return day + cool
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

    @Synchronized private fun countCall(model: String) {
        try { kv.put(ModelQuota.K_USAGE, ModelQuota.addUsage(kv.get(ModelQuota.K_USAGE), today(), model)) } catch (_: Exception) {}
    }

    /** اولین مدل در دسترس امروز از زنجیره‌ی [primary] */
    private fun pick(primary: String): String? = ModelQuota.available(ModelQuota.quickChain(primary), exhaustedToday()).firstOrNull()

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
        val models = ModelQuota.available(chain, exhaustedToday())
        var quotaHit = models.size < chain.size
        // مدل اصلی کنار گذاشته شده: دلیلش در گزارش صدا (قبلاً بی‌صدا روی مدل lite می‌رفت)
        chain.firstOrNull()?.takeIf { it !in models }?.let { logThinking("model: $it not used (${skipWhy[it] ?: "unavailable today"}) → ${models.firstOrNull() ?: "none"}") }
        for ((i, m) in models.withIndex()) {
            if (i > 0) logThinking("fallback: using $m after ${models[i - 1]} (${skipWhy[models[i - 1]] ?: "failed"})")
            // امضای فکر مدل دیگر برای این مدل معتبر نیست
            val c = if (i > 0) JSONArray(contents.toString()).also { ModelHistory.forOtherModel(it) } else contents
            val outcome = if (quick && i == 0) hedged(m) { generateOn(systemInstruction, c, tools, m, think, maxOutputTokens, fallback = false) }
                else generateOn(systemInstruction, c, tools, m, think, maxOutputTokens, fallback = i > 0)
            when (val r = outcome) {
                is Outcome.Ok -> { lastModel = m; return r.turn }
                Outcome.Quota -> quotaHit = true
                Outcome.Unavailable -> {}
            }
        }
        if (quotaHit) throw GeminiException(ModelQuota.TODAY_TEXT, quotaToday = true)
        throw GeminiException("سرور Gemini شلوغ است. کمی بعد امتحان کنید.")
    }

    /** اولین جواب موفق از یک یا (بعد از [QUICK_HEDGE_MS]) دو درخواست هم‌زمان */
    private suspend fun hedged(model: String, call: suspend () -> Outcome): Outcome = coroutineScope {
        val a = async { call() }
        val early = withTimeoutOrNull(QUICK_HEDGE_MS) { a.await() }
        if (early != null) return@coroutineScope early
        logThinking("quick: no answer from $model after ${QUICK_HEDGE_MS}ms → hedged second request")
        val b = async { call() }
        val first = kotlinx.coroutines.selects.select<Pair<Int, Outcome>> { a.onAwait { 0 to it }; b.onAwait { 1 to it } }
        val result = if (first.second is Outcome.Ok) first.second else (if (first.first == 0) b else a).await()
        a.cancel(); b.cancel()
        result
    }

    private fun logThinking(msg: String) { try { DastyarApp.app.speaker.log(msg) } catch (_: Throwable) {} }

    private sealed class Outcome {
        class Ok(val turn: ModelTurn) : Outcome()
        /** سهمیه‌ی این مدل تمام شد */
        object Quota : Outcome()
        /** خطای سرور، بی‌پاسخی یا مدل جایگزینی که وجود ندارد */
        object Unavailable : Outcome()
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
        think: ThinkingPolicy.Want, maxOutputTokens: Int?, fallback: Boolean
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
                            if (attempt <= 1) { delay(2500L); return@use null }
                            skipWhy[model] = "429/minute"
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
        val plan = SttPolicy.plan(ModelQuota.available(ModelQuota.quickChain(prefs.quickModel), exhaustedToday()))
        if (plan.isEmpty()) throw GeminiException("تشخیص گفتار: ${ModelQuota.TODAY_TEXT}", quotaToday = true)
        val done = CompletableDeferred<String>()
        val primaryFailed = CompletableDeferred<Unit>()
        val failures = java.util.concurrent.atomic.AtomicInteger()
        coroutineScope {
            val jobs = plan.mapIndexed { i, m ->
                launch {
                    if (i > 0) {
                        withTimeoutOrNull(SttPolicy.HEDGE_MS) { primaryFailed.await() }
                        if (done.isCompleted) return@launch
                    }
                    try {
                        val t = transcribeWith(key, m, audio, prompt, structured)
                        if (done.complete(t)) lastSttPath = "gemini:$m" + if (i > 0) "+hedge" else ""
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        if (i == 0) primaryFailed.complete(Unit)
                        if (failures.incrementAndGet() >= plan.size) done.completeExceptionally(e)
                    }
                }
            }
            // ۲.۲۷.۱: سقف کل رونویسی. لاگ ۲.۲۷.۰: «stt 46270ms» (۱۷:۰۶:۳۹) و «stt 54888ms» (۱۷:۲۰:۰۱) — هر دو درخواست (اصلی و
            // پشتیبان) روی شبکه گیر کردند و فقط callTimeout شصت‌ثانیه‌ای OkHttp آن‌ها را بست؛ کاربر یک دقیقه بی‌جواب ماند
            // (۱۷:۰۸:۲۷ و ۱۷:۱۵:۴۱ نوبت بی‌هیچ رونویسی رها شد). حالا بعد از SttPolicy.deadlineMs خطای «پاسخی نیامد» → مسیر خطای گفتار.
            val limit = SttPolicy.deadlineMs((wav.size - 44).coerceAtLeast(0) / 32L)
            try {
                withTimeoutOrNull(limit) { done.await() } ?: throw GeminiException("تشخیص گفتار: پاسخی در ${limit / 1000} ثانیه نیامد (اتصال کند)")
            } finally { jobs.forEach { it.cancel() } }
        }
    }

    /** یک درخواست رونویسی روی [model] با زنجیره‌ی فکرِ کمینه؛ یک تلاش دوباره برای قطعی لحظه‌ای. */
    private suspend fun transcribeWith(key: String, model: String, audio: String, prompt: String, structured: Boolean = false): String {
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
                val out = http.newCall(req).await().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (ModelQuota.isQuotaError(resp.code, text)) skip(model, resp.code, text, false, "stt ${resp.code}")
                    if (ThinkingPolicy.isThinkingError(resp.code, text) && idx < chain.size) { idx++; return@use null }
                    if ((resp.code == 429 || resp.code >= 500) && attempt < 2) { delay(600); return@use null }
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
        val model = pick(prefs.quickModel) ?: return@withContext null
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
                    if (ModelQuota.isQuotaError(resp.code, raw)) skip(model, resp.code, raw, false, "quick ${resp.code}")
                    if (ThinkingPolicy.isThinkingError(resp.code, raw) && idx < chain.size) { idx++; null }
                    else if (!resp.isSuccessful) return@withContext null
                    else { rememberIndex(model, want, idx); answerText(raw) }
                }?.let { return@withContext it }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return@withContext null }
        }
        null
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
