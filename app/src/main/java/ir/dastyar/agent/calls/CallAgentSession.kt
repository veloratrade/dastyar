package ir.dastyar.agent.calls

import ir.dastyar.agent.Prefs
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * نشست دوطرفه‌ی Gemini Live برای تماس: صدای ۱۶ کیلوهرتز طرف مقابل می‌رود، صدای ۲۴ کیلوهرتز ولورا برمی‌گردد،
 * با رونویسی دو طرف و ابزارهای end_call / handoff_to_user. (LiveTts فقط متن‌به‌گفتار است و برای این کار نیست.)
 * الگوی قفل صدا (2.16): مدل و صدا یک بار در شروع انتخاب می‌شوند و تا آخر تماس عوض نمی‌شوند؛ اگر نشست افتاد، ولورا کنار می‌رود (نه مدل دیگر وسط تماس).
 */
class CallAgentSession(private val prefs: Prefs, private val log: (String) -> Unit) {
    interface Listener {
        fun onReady(model: String)
        fun onAudio(pcm24k: ByteArray)
        fun onInterrupted()
        fun onFarText(text: String)
        fun onVeloraText(text: String)
        fun onTurnComplete()
        fun onTool(id: String, name: String, args: JSONObject)
        fun onClosed(error: String?)
    }

    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).pingInterval(15, TimeUnit.SECONDS).build()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var closed = false

    private fun wsUrl(): String {
        val b = prefs.baseUrl.trimEnd('/').removeSuffix("/v1beta").removeSuffix("/v1")
        return b.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }

    private fun tools(): JSONArray {
        fun p(vararg kv: Pair<String, String>) = JSONObject().put("type", "OBJECT").put("properties",
            JSONObject().apply { kv.forEach { put(it.first, JSONObject().put("type", "STRING").put("description", it.second)) } })
        return JSONArray().put(JSONObject().put("functionDeclarations", JSONArray()
            .put(JSONObject().put("name", "end_call").put("description", "کار تمام شد: خداحافظی کردی؛ تماس قطع شود.").put("parameters", p("summary" to "خلاصه‌ی دقیق فارسی از نتیجه‌ی تماس")))
            .put(JSONObject().put("name", "handoff_to_user").put("description", "تماس به خود صاحب گوشی سپرده شود (طرف مقابل نخواست با AI حرف بزند، یا موضوع حساس/مالی است).")
                .put("parameters", p("reason" to "دلیل کوتاه فارسی", "summary" to "خلاصه‌ی تا این‌جا")))))
    }

    /** باز کردن نشست با اولین مدلی که setup را پذیرفت. */
    fun open(system: String, l: Listener) {
        val models = (listOf(prefs.liveModel) + Prefs.LIVE_FALLBACKS).distinct()
        tryModel(models, 0, system, l)
    }

    private fun tryModel(models: List<String>, i: Int, system: String, l: Listener) {
        if (closed) return
        if (i >= models.size) { l.onClosed("no live model accepted the session"); return }
        val model = models[i]
        val setup = JSONObject().put("setup", JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("temperature", 0.6)
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.ttsVoice)))
                    .put("languageCode", if (prefs.language.startsWith("fa")) "fa" else "en-US")))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("tools", tools())
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject()))
        var ready = false
        val req = Request.Builder().url(wsUrl()).header("x-goog-api-key", prefs.apiKey).build()
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup.toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())
            private fun handle(t: String) {
                val o = try { JSONObject(t) } catch (_: Exception) { return }
                if (o.has("setupComplete")) { ready = true; log("call live $model ready"); l.onReady(model); return }
                o.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { fc ->
                    for (k in 0 until fc.length()) { val c = fc.getJSONObject(k); l.onTool(c.optString("id"), c.optString("name"), c.optJSONObject("args") ?: JSONObject()) }
                }
                val sc = o.optJSONObject("serverContent") ?: return
                if (sc.optBoolean("interrupted")) l.onInterrupted()
                sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { l.onFarText(it) }
                sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { l.onVeloraText(it) }
                sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                    for (k in 0 until parts.length()) {
                        val d = parts.getJSONObject(k).optJSONObject("inlineData") ?: continue
                        if (d.optString("mimeType").startsWith("audio")) l.onAudio(Base64.getDecoder().decode(d.getString("data")))
                    }
                }
                if (sc.optBoolean("turnComplete")) l.onTurnComplete()
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (!ready && !closed) { tryModel(models, i + 1, system, l); return }
                if (!closed) l.onClosed(if (code == 1000) null else "close $code ${reason.take(120)}")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                log("call live $model failure ${response?.code} ${t.message?.take(120)}")
                if (!ready && !closed && response?.code !in setOf(400, 401, 403)) { tryModel(models, i + 1, system, l); return }
                if (!closed) l.onClosed("${response?.code ?: ""} ${t.message?.take(120)}")
            }
        })
    }

    fun sendAudio16k(pcm: ByteArray) {
        val m = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
            .put("data", Base64.getEncoder().encodeToString(pcm)).put("mimeType", "audio/pcm;rate=16000")))
        ws?.send(m.toString())
    }

    fun sendText(text: String) {
        ws?.send(JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true)).toString())
    }

    fun toolResponse(id: String, name: String) {
        ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray()
            .put(JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", "ok"))))).toString())
    }

    fun close() { closed = true; try { ws?.close(1000, null) } catch (_: Exception) {}; ws = null }
}
