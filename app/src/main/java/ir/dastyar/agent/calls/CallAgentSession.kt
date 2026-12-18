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
 * اگر نشست وسط تماس افتاد، SmartCall با همان دستورالعمل و خلاصه‌ی گفت‌وگو دوباره وصل می‌شود (CallBridge.resumePrompt)؛ فقط اگر نشد، ولورا کنار می‌رود و تماس دست کاربر می‌ماند.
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
        /** نشست آماده‌ای که وسط کار بسته شد */
        fun onClosed(error: String?)
        /** هیچ تلاشی در سقف زمان آماده نشد */
        fun onSetupFailed(error: String)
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

    /** نشست setup شده و آماده است؟ */
    @Volatile var ready = false
        private set
    @Volatile var model: String = ""
        private set
    /** متن‌هایی که پیش از آماده شدن نشست رسیدند (مثلاً «طرف جواب داد، معرفی کن»)؛ بعد از setupComplete فرستاده می‌شوند. */
    private val pendingTexts = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "velora-call-live").apply { isDaemon = true } }

    /**
     * باز کردن نشست: مدل‌ها به ترتیب (gemini-4-live اول) و دوباره از اول، هر تلاش با سقف setup، تا سقف کل (LiveRetry).
     * قبلاً setup هیچ سقفی نداشت (نشست نیمه‌باز تا ابد منتظر می‌ماند) و اولین شکستِ کامل نشست، ولورا را از تماس بیرون می‌برد.
     */
    fun open(system: String, l: Listener) {
        val models = (listOf(prefs.liveModel) + Prefs.LIVE_FALLBACKS).distinct()
        attempt(models, 0, System.currentTimeMillis(), system, l, null)
    }

    private fun later(ms: Long, r: () -> Unit) {
        try { timer.schedule({ try { r() } catch (_: Exception) {} }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {}
    }

    private fun attempt(models: List<String>, n: Int, t0: Long, system: String, l: Listener, lastError: String?) {
        if (closed) return
        val plan = LiveRetry.plan(models, n, System.currentTimeMillis() - t0)
        if (plan == null) {
            log("live setup gave up after $n attempt(s) in ${System.currentTimeMillis() - t0}ms: ${lastError ?: "-"}")
            l.onSetupFailed(lastError ?: "no live model accepted the session")
            return
        }
        val (m, timeoutMs) = plan
        val setup = JSONObject().put("setup", JSONObject()
            .put("model", "models/$m")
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
        val settled = java.util.concurrent.atomic.AtomicBoolean(false)
        val tA = System.currentTimeMillis()
        var mine = false
        fun next(err: String, fatal: Boolean) {
            if (!settled.compareAndSet(false, true)) return
            log("live $m setup failed in ${System.currentTimeMillis() - tA}ms (try ${n + 1}): ${err.take(140)}")
            if (closed) return
            if (fatal) { l.onSetupFailed(err); return }
            later(LiveRetry.BACKOFF_MS) { attempt(models, n + 1, t0, system, l, err) }
        }
        log("live $m setup start (try ${n + 1}, limit ${timeoutMs}ms)")
        val req = Request.Builder().url(wsUrl()).header("x-goog-api-key", prefs.apiKey).build()
        val socket = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup.toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(webSocket, bytes.utf8())
            private fun handle(w: WebSocket, t: String) {
                val o = try { JSONObject(t) } catch (_: Exception) { return }
                if (o.has("setupComplete")) {
                    if (!settled.compareAndSet(false, true) || closed) { w.cancel(); return }
                    mine = true; ws = w; model = m; ready = true
                    log("live $m ready in ${System.currentTimeMillis() - tA}ms (total ${System.currentTimeMillis() - t0}ms)")
                    while (true) { val p = pendingTexts.poll() ?: break; sendTextNow(p) }
                    l.onReady(m); return
                }
                if (!mine) return
                if (o.has("goAway")) log("live $m goAway ${o.optJSONObject("goAway")?.optString("timeLeft")}")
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
                if (!mine) { next("close $code ${reason.take(100)}", LiveRetry.isFatal(null, reason)); return }
                ready = false
                if (!closed) l.onClosed(if (code == 1000) "closed by server (1000 ${reason.take(80)})" else "close $code ${reason.take(120)}")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val err = "${response?.code ?: ""} ${t.message?.take(120)}".trim()
                if (!mine) { next(err, LiveRetry.isFatal(response?.code, t.message)); return }
                ready = false
                log("live $m dropped: $err")
                if (!closed) l.onClosed(err)
            }
        })
        later(timeoutMs) { if (!settled.get()) { try { socket.cancel() } catch (_: Exception) {}; next("setup timeout ${timeoutMs}ms", false) } }
    }

    fun sendAudio16k(pcm: ByteArray) {
        if (!ready) return
        val m = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
            .put("data", Base64.getEncoder().encodeToString(pcm)).put("mimeType", "audio/pcm;rate=16000")))
        ws?.send(m.toString())
    }

    /** پیش از آماده شدن نشست در صف می‌ماند (قبلاً گم می‌شد و ولورا بعد از «الو» ساکت می‌ماند). */
    fun sendText(text: String) {
        if (!ready) { pendingTexts.add(text); log("live prompt queued until ready"); return }
        sendTextNow(text)
    }

    private fun sendTextNow(text: String) {
        ws?.send(JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true)).toString())
    }

    fun toolResponse(id: String, name: String) {
        ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray()
            .put(JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", "ok"))))).toString())
    }

    fun close() {
        closed = true; ready = false
        try { ws?.close(1000, null) } catch (_: Exception) {}; ws = null
        try { timer.shutdownNow() } catch (_: Exception) {}
    }
}
