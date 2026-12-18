package ir.dastyar.agent

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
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
 * صدای انسانی با Gemini Live (مدل‌های صوتی بومی). در طرح رایگان سقف روزانه ندارد
 * و صدا تکه‌تکه می‌رسد و همان لحظه پخش می‌شود.
 */
class LiveTts(private val prefs: Prefs, private val log: (String) -> Unit) {
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).pingInterval(10, TimeUnit.SECONDS).build()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var track: AudioTrack? = null
    private var goodModel: String? = null

    private fun wsUrl(): String {
        val b = prefs.baseUrl.trimEnd('/').removeSuffix("/v1beta").removeSuffix("/v1")
        val host = b.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        return "$host/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${prefs.apiKey}"
    }

    private fun style(): String = if (prefs.language.startsWith("fa"))
        "تو فقط صدای یک آدم واقعی هستی، نه دستیار. هر متنی که کاربر می‌فرستد را دقیقاً همان‌طور، کلمه‌به‌کلمه و بدون اضافه یا کم کردن، " +
        "با لحن گرم، خودمونی و طبیعیِ " + (if (Prefs.isFemale(prefs.ttsVoice)) "یک دخترِ جوانِ تهرانی" else "یک پسرِ جوانِ تهرانی") +
        " که با دوستش حرف می‌زند بلند بخوان. جواب نده، توضیح نده، فقط همان متن را بگو."
    else "You are only a human voice. Read the user's text aloud exactly, word for word, warm, casual and natural, like a friend talking. Never answer or add anything."

    fun stop() {
        try { ws?.cancel() } catch (_: Exception) {}
        ws = null
        try { track?.pause(); track?.flush(); track?.release() } catch (_: Exception) {}
        track = null
    }

    suspend fun speak(text: String): Boolean {
        val models = listOfNotNull(goodModel, prefs.liveModel, "gemini-3.8-live", "gemini-4-live", "gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-latest").distinct()
        for (m in models) {
            val r = try { speakWith(m, text) } catch (e: kotlinx.coroutines.CancellationException) { stop(); throw e } catch (e: Exception) { log("live $m error: ${e.message?.take(160)}"); -1 }
            if (r > 0) { goodModel = m; return true }
            if (r == 0) return false   // وصل شد ولی صدایی نیامد: مدل دیگر هم احتمالاً همین است
        }
        return false
    }

    /** خروجی: تعداد بایت صدای پخش‌شده، یا ‎-1 اگر مدل در دسترس نبود. */
    private suspend fun speakWith(model: String, text: String): Int {
        val t0 = System.currentTimeMillis()
        val chunks = Channel<ByteArray>(Channel.UNLIMITED)
        var setupError: String? = null
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()

        val setup = JSONObject().put("setup", JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.ttsVoice)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", style())))))
        val turn = JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true))

        fun handle(msg: String) {
            val o = try { JSONObject(msg) } catch (_: Exception) { return }
            if (o.has("setupComplete")) { ws?.send(turn.toString()); return }
            o.optJSONObject("error")?.let { setupError = it.optString("message"); done.complete(Unit); return }
            val sc = o.optJSONObject("serverContent") ?: return
            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null) for (i in 0 until parts.length()) {
                val d = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                if (d.optString("mimeType").startsWith("audio")) chunks.trySend(android.util.Base64.decode(d.getString("data"), android.util.Base64.DEFAULT))
            }
            if (sc.optBoolean("turnComplete") || sc.optBoolean("generationComplete")) done.complete(Unit)
        }

        val socket = http.newWebSocket(Request.Builder().url(wsUrl()).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup.toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (code != 1000 && !done.isCompleted) setupError = "close $code $reason"
                done.complete(Unit)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                setupError = "${response?.code ?: ""} ${t.message}"; done.complete(Unit)
            }
        })
        ws = socket

        // پخش هم‌زمان با رسیدن تکه‌ها
        var played = 0
        kotlinx.coroutines.coroutineScope {
            val player = launch(kotlinx.coroutines.Dispatchers.IO) {
                var t: AudioTrack? = null
                for (c in chunks) {
                    if (t == null) {
                        log("live $model first audio in ${System.currentTimeMillis() - t0}ms")
                        val min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        t = AudioTrack.Builder()
                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                            .setBufferSizeInBytes(maxOf(min * 4, 48000)).setTransferMode(AudioTrack.MODE_STREAM).build()
                        track = t; t.play()
                    }
                    var p = 0
                    while (p < c.size) { val n = t.write(c, p, c.size - p); if (n <= 0) break; p += n }
                    played += c.size
                }
                // صبر تا آخرین تکه پخش شود
                t?.let { tr ->
                    val frames = played / 2
                    var waited = 0
                    while (tr.playState == AudioTrack.PLAYSTATE_PLAYING && tr.playbackHeadPosition < frames && waited < 30000) { kotlinx.coroutines.delay(40); waited += 40 }
                    try { tr.stop(); tr.release() } catch (_: Exception) {}
                    if (track === tr) track = null
                }
            }
            try { withTimeout(25_000) { done.await() } } catch (_: Exception) { setupError = setupError ?: "timeout" }
            chunks.close()
            player.join()
        }
        try { socket.close(1000, null) } catch (_: Exception) {}
        if (ws === socket) ws = null
        log("live $model voice=${prefs.ttsVoice} → $played bytes in ${System.currentTimeMillis() - t0}ms ${setupError ?: ""}")
        if (played == 0 && setupError != null) throw Exception(setupError)
        return played
    }
}
