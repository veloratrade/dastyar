package ir.dastyar.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class GeminiException(message: String) : Exception(message)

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
    companion object { private val noThinkingConfig = mutableSetOf<String>() }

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
                if (prefs.thinking != "off" && !noThinkingConfig.contains(prefs.model))
                    put("thinkingConfig", JSONObject().put("thinkingLevel", prefs.thinking))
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
                http.newCall(req).execute().use { resp ->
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
            } catch (e: IOException) {
                if (attempt <= 1) { delay(1000); continue }
                throw GeminiException("اتصال به Gemini برقرار نشد (${e.message}). اگر در ایران هستید Base URL پراکسی یا VPN را بررسی کنید.")
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw GeminiException("unreachable")
    }

    private fun errorMessage(text: String): String = try {
        JSONObject(text).optJSONObject("error")?.optString("message") ?: text.take(300)
    } catch (_: Exception) { text.take(300) }

    private fun parse(text: String): ModelTurn {
        val root = JSONObject(text)
        val cands = root.optJSONArray("candidates")
        if (cands == null || cands.length() == 0) {
            val block = root.optJSONObject("promptFeedback")?.optString("blockReason")
            throw GeminiException("پاسخی از مدل نیامد${if (!block.isNullOrEmpty()) " ($block)" else ""}.")
        }
        val content = cands.getJSONObject(0).optJSONObject("content")
            ?: throw GeminiException("پاسخ مدل خالی بود (${cands.getJSONObject(0).optString("finishReason")}).")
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
        val model = if (prefs.model.contains("lite")) prefs.model else "gemini-3.1-flash-lite"
        val req = Request.Builder()
            .url("${base()}/models/$model:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw GeminiException("تشخیص گفتار: خطای ${resp.code}: ${errorMessage(text)}")
            val parts = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.has("text") && !p.optBoolean("thought", false)) sb.append(p.getString("text"))
            }
            sb.toString().trim().trim('"', '«', '»')
        }
    }

    /** پاسخ کاربر به یک سؤال تأیید: yes / no / unclear (برای جواب‌های طبیعی مثل «همینه»، «اوهوم»، «بفرست بره»). */
    suspend fun classifyYesNo(question: String, answer: String): String = withContext(Dispatchers.IO) {
        val key = prefs.apiKey
        if (key.isBlank()) return@withContext "unclear"
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text",
            "Assistant asked (Persian): \"$question\"\nUser replied: \"$answer\"\n" +
            "Does the user agree/confirm? Answer with exactly one word: yes, no, or unclear.")))))
            .put("generationConfig", JSONObject().put("temperature", 0).put("maxOutputTokens", 5))
        val model = if (prefs.model.contains("lite")) prefs.model else "gemini-3.1-flash-lite"
        val req = Request.Builder().url("${base()}/models/$model:generateContent").header("x-goog-api-key", key)
            .post(body.toString().toRequestBody(json)).build()
        try {
            http.newCall(req).execute().use { resp ->
                val t = resp.body?.string().orEmpty().lowercase()
                when { !resp.isSuccessful -> "unclear"; t.contains("\"yes") -> "yes"; t.contains("\"no") -> "no"; else -> "unclear" }
            }
        } catch (_: Exception) { "unclear" }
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
}
