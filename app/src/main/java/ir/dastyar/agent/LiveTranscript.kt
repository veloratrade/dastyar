package ir.dastyar.agent

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * ۲.۳۰: متن زنده‌ی کلمه‌به‌کلمه زیر اُرب (همان جای «متن شنیده‌شده»ی طرح تأییدشده؛ هیچ عنصر تازه‌ای روی صفحه نیست).
 * فقط برای نمایش است: فهم و اجرای دستور همان مسیر قبلی (ضبط نوبت → رونویسی با زمینه) می‌ماند، پس اگر این مسیر قطع شد
 * یا کند بود چیزی خراب نمی‌شود. مستقل از ارائه‌دهنده: [LiveTranscriber]؛ پیاده‌سازی آزمایشی Gemini: [GeminiLiveTranscriber]
 * (مدل gemini-3.5-transcribe-live، خروجی TEXT، interimInputTranscription). OpenAI بعداً: همین واسط با Realtime transcription.
 */
interface LiveTranscriber {
    /** نشست تازه؛ null اگر الان ممکن نیست (کلید نیست، قطع موقت). [onText] روی ترد شبکه صدا زده می‌شود. */
    fun open(vocabulary: List<String>, onText: (String) -> Unit): Session?
    interface Session {
        /** PCM ۱۶ بیتی ۱۶ کیلوهرتز مونو (little-endian) */
        fun feed(pcm: ByteArray)
        /** پایان صحبت (نهایی شدن سریع‌تر) */
        fun end()
        fun close()
        /** ۲.۳۲.۹: کل متن همین ضبط (نه بریده‌ی ۶۴ نویسه‌ای نمایش) — §7 متن نهایی */
        fun fullText(): String = ""
        /** ۲.۳۲.۹: بعد از پایان صحبت، نتیجه‌ی نهایی رسیده است (نه فقط حدس لحظه‌ای) */
        fun finalAfterEnd(): Boolean = false
    }
}

/** جمع کردن تکه‌های نهایی و حدس لحظه‌ای به یک خط نمایش (منطق خالص، تست: LiveTranscriptTest) */
class TranscriptText(private val maxChars: Int = 64) {
    private val finals = StringBuilder()
    private var interim = ""

    fun onInterim(t: String) { interim = t.trim() }
    fun onFinal(t: String) {
        val s = t.trim(); if (s.isEmpty()) return
        if (finals.isNotEmpty()) finals.append(' ')
        finals.append(s); interim = ""
    }

    /** متن نمایش: آخرِ متن (اگر بلند است با «…» اول)، تا اُرب همیشه تازه‌ترین کلمه‌ها را نشان دهد */
    fun display(): String {
        val all = (finals.toString() + (if (interim.isNotEmpty()) (if (finals.isNotEmpty()) " " else "") + interim else "")).replace(Regex("\\s+"), " ").trim()
        if (all.length <= maxChars) return all
        val cut = all.substring(all.length - maxChars)
        val sp = cut.indexOf(' ')
        return "…" + (if (sp in 0..12) cut.substring(sp + 1) else cut)
    }
    val isEmpty get() = finals.isEmpty() && interim.isEmpty()
    /** ۲.۳۲.۹: کل متن (نهایی‌ها + حدس آخر)، بی بریدن */
    fun full(): String = (finals.toString() + (if (interim.isNotEmpty()) (if (finals.isNotEmpty()) " " else "") + interim else "")).replace(Regex("\\s+"), " ").trim()
}

/** قالب پیام‌های Live برای رونویسی (منطق خالص) */
object LiveTranscribeWire {
    const val MODEL = "gemini-3.5-transcribe-live"

    fun setup(model: String, language: String, vocabulary: List<String>): JSONObject = JSONObject().put("setup", JSONObject()
        .put("model", "models/$model")
        .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT")))
        .put("inputAudioTranscription", JSONObject()
            .put("languageCodes", JSONArray().apply { if (language.startsWith("fa")) put("fa-IR") else put("en-US") })
            .apply { if (vocabulary.isNotEmpty()) put("customVocabulary", JSONArray(vocabulary.take(100))) }))

    fun audio(pcm: ByteArray): String = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
        .put("data", java.util.Base64.getEncoder().encodeToString(pcm)).put("mimeType", "audio/pcm;rate=16000"))).toString()

    const val STREAM_END = "{\"realtimeInput\":{\"audioStreamEnd\":true}}"

    sealed class Msg {
        object Ready : Msg()
        data class Interim(val text: String) : Msg()
        data class Final(val text: String) : Msg()
        data class Error(val message: String) : Msg()
        object Other : Msg()
    }

    fun parse(text: String): Msg {
        val o = try { JSONObject(text) } catch (_: Exception) { return Msg.Other }
        if (o.has("setupComplete")) return Msg.Ready
        o.optJSONObject("error")?.let { return Msg.Error(it.optString("message")) }
        val sc = o.optJSONObject("serverContent") ?: return Msg.Other
        sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { return Msg.Final(it) }
        sc.optJSONObject("interimInputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let { return Msg.Interim(it) }
        return Msg.Other
    }
}

/**
 * پیاده‌سازی Gemini (فقط آزمایش). صوت تا آماده شدن اتصال در صف می‌ماند (حداکثر ~۲ ثانیه). اگر setup رد شد (مدل نیست، ۴۰۳،
 * سهمیه) تا [COOLDOWN_MS] دوباره امتحان نمی‌شود تا هر نوبت هزینه‌ی اتصالِ شکست‌خورده نداشته باشد.
 */
class GeminiLiveTranscriber(private val prefs: Prefs, private val log: (String) -> Unit) : LiveTranscriber {
    companion object { const val COOLDOWN_MS = 10 * 60_000L; const val MAX_QUEUE = 100 }
    private val http = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).pingInterval(10, TimeUnit.SECONDS).build()
    @Volatile private var failedAt = 0L

    private fun wsUrl(): String {
        val b = prefs.baseUrl.trimEnd('/').removeSuffix("/v1beta").removeSuffix("/v1")
        return b.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }

    override fun open(vocabulary: List<String>, onText: (String) -> Unit): LiveTranscriber.Session? {
        if (prefs.apiKey.isBlank()) return null
        if (System.currentTimeMillis() - failedAt < COOLDOWN_MS) return null
        val text = TranscriptText()
        val queue = ArrayDeque<ByteArray>()
        val t0 = System.currentTimeMillis()
        var ready = false; var closed = false; var ended = false
        val finalAfterEnd = java.util.concurrent.atomic.AtomicBoolean(false)
        val lock = Any()
        lateinit var ws: WebSocket
        fun flush() { while (queue.isNotEmpty()) ws.send(LiveTranscribeWire.audio(queue.removeFirst())) }
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(LiveTranscribeWire.setup(LiveTranscribeWire.MODEL, prefs.language, vocabulary).toString()) }
            override fun onMessage(webSocket: WebSocket, t: String) = handle(t)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())
            fun handle(t: String) {
                when (val m = LiveTranscribeWire.parse(t)) {
                    LiveTranscribeWire.Msg.Ready -> synchronized(lock) { ready = true; log("live transcript ready in ${System.currentTimeMillis() - t0}ms"); flush(); if (ended) ws.send(LiveTranscribeWire.STREAM_END) }
                    is LiveTranscribeWire.Msg.Interim -> { synchronized(text) { text.onInterim(m.text) }; onText(text.display()) }
                    is LiveTranscribeWire.Msg.Final -> { synchronized(text) { text.onFinal(m.text) }; if (ended) finalAfterEnd.set(true); onText(text.display()) }
                    is LiveTranscribeWire.Msg.Error -> { failedAt = System.currentTimeMillis(); log("live transcript error: ${m.message.take(120)}") }
                    else -> {}
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closed) { failedAt = System.currentTimeMillis(); log("live transcript failed (${response?.code ?: ""} ${t.message?.take(80)}) → off for ${COOLDOWN_MS / 60_000} min") }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed && code != 1000) { failedAt = System.currentTimeMillis(); log("live transcript closed $code ${reason.take(80)}") }
            }
        }
        ws = http.newWebSocket(Request.Builder().url(wsUrl()).header("x-goog-api-key", prefs.apiKey).build(), listener)
        return object : LiveTranscriber.Session {
            override fun feed(pcm: ByteArray) = synchronized(lock) {
                if (closed) return@synchronized
                if (ready) ws.send(LiveTranscribeWire.audio(pcm)) else { queue.addLast(pcm); while (queue.size > MAX_QUEUE) queue.removeFirst() }
            }
            override fun end() = synchronized(lock) { ended = true; if (ready && !closed) ws.send(LiveTranscribeWire.STREAM_END) }
            override fun close() { synchronized(lock) { closed = true }; try { ws.close(1000, null) } catch (_: Exception) {} }
            override fun fullText(): String = synchronized(text) { text.full() }
            override fun finalAfterEnd(): Boolean = finalAfterEnd.get()
        }
    }
}
