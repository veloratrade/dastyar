package ir.dastyar.agent

import kotlinx.coroutines.Dispatchers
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
class GeminiException(message: String, val retryable: Boolean = false) : Exception(message)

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
class GeminiClient(private val prefs: Prefs) {
    companion object {
        private val noThinkingConfig = mutableSetOf<String>()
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

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    private val json = "application/json; charset=utf-8".toMediaType()

    private fun base(): String {
        val b = prefs.baseUrl.trimEnd('/')
        // اگر کاربر خودش /v1beta را نوشته بود، تکرار نکن
        return if (b.endsWith("/v1beta") || b.endsWith("/v1")) b else "$b/v1beta"
    }

    suspend fun generate(
        systemInstruction: String,
        contents: JSONArray,
        tools: JSONArray
    ): ModelTurn = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) throw GeminiException("کلید API وارد نشده است. از تنظیمات واردش کنید.")

        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction))))
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", tools)))
            .put("toolConfig", JSONObject().put("functionCallingConfig", JSONObject().put("mode", "ANY")))
            .put("generationConfig", JSONObject().put("temperature", 0.2).apply {
                // «off» هم کمترین سطح صریح را می‌فرستد تا مدل با فکرِ پیش‌فرض خودش کار نکند
                if (!noThinkingConfig.contains(prefs.model))
                    put("thinkingConfig", JSONObject().put("thinkingLevel", thinkingLevelFor(prefs.thinking)))
            })

        val url = "${base()}/models/${prefs.model}:generateContent"
        var attempt = 0
        while (true) {
            attempt++
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(json))
                .build()
            try {
                http.newCall(req).await().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (resp.code == 429 || resp.code == 503) {
                        if (attempt <= 2) {
                            delay(2500L * attempt)
                            return@use null
                        }
                        throw GeminiException(
                            if (resp.code == 429) "سهمیه‌ی رایگان Gemini فعلاً تمام شده. کمی بعد دوباره امتحان کنید."
                            else "سرور Gemini شلوغ است. کمی بعد امتحان کنید."
                        )
                    }
                    if (resp.code == 400 && text.contains("thinking", ignoreCase = true) && !noThinkingConfig.contains(prefs.model)) {
                        // این مدل thinkingLevel را نمی‌پذیرد؛ بدون آن دوباره
                        noThinkingConfig.add(prefs.model)
                        body.getJSONObject("generationConfig").remove("thinkingConfig")
                        return@use null
                    }
                    if (!resp.isSuccessful) throw GeminiException("خطای ${resp.code}: ${errorMessage(text)}")
                    parse(text)
                }?.let { return@withContext it }
            } catch (e: GeminiException) {
                // پاسخ خالی یا فراخوانی خراب (MALFORMED_FUNCTION_CALL): یک بار دیگر
                if (e.retryable && attempt <= 2) { delay(400); continue }
                throw e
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
    suspend fun transcribe(wav: ByteArray, wakeWord: String? = null): String = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) throw GeminiException("کلید API وارد نشده است.")
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav")
                .put("data", android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP))))
            .put(JSONObject().put("text", "Transcribe exactly what is said, in its original language and script (usually colloquial Persian). " +
                "Output only the transcript, nothing else. If there is no clear speech, output an empty string." +
                (if (!wakeWord.isNullOrBlank()) " The assistant's name is «$wakeWord»" + (if (WakeMatcher.aliases(wakeWord).contains("Velora")) " (Velora)" else "") +
                    "; only if the speaker clearly says that exact name, write it exactly as «$wakeWord». Never insert it otherwise, and keep similar-sounding words or other names exactly as they were said." else ""))))))
            .put("generationConfig", JSONObject().put("temperature", 0))
        val model = if (prefs.model.contains("lite")) prefs.model else Prefs.LITE_MODEL
        // یک تلاش دوباره برای قطعی لحظه‌ای/شلوغی
        var attempt = 0
        while (true) {
            attempt++
            val req = Request.Builder()
                .url("${base()}/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(json))
                .build()
            try {
                http.newCall(req).await().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if ((resp.code == 429 || resp.code >= 500) && attempt < 2) { delay(800); return@use null }
                    if (!resp.isSuccessful) throw GeminiException("تشخیص گفتار: خطای ${resp.code}: ${errorMessage(text)}")
                    val parts = try { JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") } catch (_: Exception) { null }
                    val sb = StringBuilder()
                    if (parts != null) for (i in 0 until parts.length()) {
                        val p = parts.getJSONObject(i)
                        if (p.has("text") && !p.optBoolean("thought", false)) sb.append(p.getString("text"))
                    }
                    TurnFallback.cleanTranscript(sb.toString())
                }?.let { return@withContext it }
            } catch (e: IOException) {
                if (attempt < 2) { delay(600); continue }
                throw GeminiException("تشخیص گفتار: اتصال برقرار نشد (${e.message})")
            }
        }
        @Suppress("UNREACHABLE_CODE")
        ""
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
     * کمترین سطح فکر؛ اگر مدل thinkingConfig را نپذیرفت، یک بار بدون آن.
     */
    suspend fun quickText(prompt: String, maxTokens: Int = 256, temperature: Double = 0.0): String? = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) return@withContext null
        val model = if (prefs.model.contains("lite")) prefs.model else Prefs.LITE_MODEL
        fun body(thinking: Boolean) = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", temperature).put("maxOutputTokens", maxTokens).apply {
                if (thinking) put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
            })
        var thinking = !noThinkingConfig.contains(model)
        repeat(2) {
            val req = Request.Builder().url("${base()}/models/$model:generateContent").header("x-goog-api-key", key)
                .post(body(thinking).toString().toRequestBody(json)).build()
            try {
                http.newCall(req).await().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (resp.code == 400 && thinking && raw.contains("thinking", ignoreCase = true)) { noThinkingConfig.add(model); thinking = false; null }
                    else if (!resp.isSuccessful) return@withContext null
                    else answerText(raw)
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
