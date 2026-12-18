package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * صدای دستیار.
 * پیش‌فرض: Gemini TTS (فارسی طبیعی، اعراب را رعایت می‌کند). اگر نشد، موتور TTS گوشی.
 */
class Speaker(context: Context, private val prefs: Prefs) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var track: AudioTrack? = null
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()

    /** وضعیت گفتن، برای انیمیشن گوی. */
    val speakingListeners = mutableSetOf<(Boolean) -> Unit>()
    @Volatile var isSpeaking = false
        private set

    private fun setSpeaking(v: Boolean) {
        if (isSpeaking == v) return
        isSpeaking = v
        scope.launch { speakingListeners.toList().forEach { it(v) } }
    }

    // ───── موتور گوشی
    private var sysReady = false
    var languageAvailable = true
        private set
    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        sysReady = status == TextToSpeech.SUCCESS
        if (sysReady) applyLanguage()
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { setSpeaking(true) }
            override fun onDone(id: String?) { setSpeaking(false) }
            @Deprecated("") override fun onError(id: String?) { setSpeaking(false) }
        })
    }

    fun applyLanguage() {
        if (!sysReady) return
        val loc = if (prefs.language.startsWith("fa")) Locale("fa", "IR") else Locale.US
        val r = tts.setLanguage(loc)
        languageAvailable = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        tts.setSpeechRate(prefs.speechRate)
    }

    private fun clean(text: String) = text.replace(Regex("[\\p{So}\\p{Cn}*_#`]"), " ").trim()

    /** متن را می‌خواند؛ onDone بعد از تمام شدن صدا صدا زده می‌شود. */
    fun speak(text: String, onDone: (() -> Unit)? = null) {
        stop()
        val t = clean(text)
        if (t.isBlank()) { onDone?.invoke(); return }
        // همین الان «در حال گفتن» شود تا کسی وسط حرف زدن گوش ندهد
        setSpeaking(true)
        job = scope.launch {
            var ok = false
            if (prefs.ttsEngine == "gemini" && prefs.apiKey.isNotBlank()) {
                ok = try { speakGemini(t) } catch (_: Exception) { false }
            }
            if (!ok && isActive) speakSystemAndWait(t)
            setSpeaking(false)
            onDone?.invoke()
        }.also { j -> j.invokeOnCompletion { if (job === j || job == null) isSpeaking = false } }
    }

    /** بعد از تغییر تنظیمات صدا دوباره امتحان شود */
    fun resetEngine() { good = null; failUntil = 0L }

    fun stop() {
        job?.cancel(); job = null
        try { track?.stop(); track?.release() } catch (_: Exception) {}
        track = null
        if (sysReady) tts.stop()
        setSpeaking(false)
    }

    fun shutdown() { stop(); tts.shutdown() }

    private suspend fun speakSystemAndWait(text: String) {
        if (!sysReady) return
        applyLanguage()
        val id = "d-${System.currentTimeMillis()}"
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        // صبر تا تمام شود
        kotlinx.coroutines.delay(300)
        while (tts.isSpeaking) kotlinx.coroutines.delay(150)
    }

    private fun base(): String {
        val b = prefs.baseUrl.trimEnd('/')
        return if (b.endsWith("/v1beta") || b.endsWith("/v1")) b else "$b/v1beta"
    }

    /** آخرین خطای صدای Gemini (برای نمایش در تنظیمات) */
    @Volatile var lastError: String? = null

    /** Gemini TTS: متن اعراب‌دار → صدا. چند مدل و دو شکل API امتحان می‌شود. */
    private var good: Pair<String, String>? = null
    private var failUntil = 0L

    private suspend fun speakGemini(text: String): Boolean {
        if (System.currentTimeMillis() < failUntil) return false
        val models = listOf(prefs.ttsModel, "gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts", "gemini-3.1-flash-tts-preview").distinct()
        val combos = (listOfNotNull(good) + models.flatMap { m -> listOf(m to "interactions", m to "generate") }).distinct().take(4)
        val started = System.currentTimeMillis()
        val audio = withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            for ((m, style) in combos) {
                // بیشتر از ۲۰ ثانیه منتظر صدا نماند؛ با صدای گوشی ادامه بده
                if (System.currentTimeMillis() - started > 20_000) break
                try {
                    val r = if (style == "generate") ttsGenerate(m, text) else ttsInteractions(m, text)
                    if (r != null) { lastError = null; good = m to style; return@withContext r }
                } catch (e: Exception) { errors.add("$m/$style: ${e.message}") }
            }
            lastError = errors.lastOrNull() ?: "پاسخ صوتی خالی بود"
            good = null
            failUntil = System.currentTimeMillis() + 5 * 60_000
            null
        } ?: return false
        playPcm(audio.first, audio.second)
        return true
    }

    private fun post(url: String, body: JSONObject): JSONObject {
        val req = Request.Builder().url(url)
            .header("x-goog-api-key", prefs.apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw Exception("HTTP ${r.code} ${txt.take(160)}")
            return JSONObject(txt)
        }
    }

    private fun ttsGenerate(model: String, text: String): Pair<ByteArray, Int>? {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.ttsVoice)))))
        return findAudio(post("${base()}/models/$model:generateContent", body))
    }

    /** لحن: محاوره‌ای و طبیعی، مثل یک آدم واقعی */
    private fun style() = if (prefs.language.startsWith("fa"))
        "casual, warm and natural conversational Tehrani Persian, relaxed pace, like chatting with a friend, not reading a book"
    else "casual, warm, natural and conversational, like chatting with a friend"

    private fun ttsInteractions(model: String, text: String): Pair<ByteArray, Int>? {
        val body = JSONObject()
            .put("model", model)
            .put("input", JSONArray().put(JSONObject().put("type", "user_input")
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)
                    .put("annotations", JSONArray().put(JSONObject().put("type", "speech_metadata").put("style", style())))))))
            .put("response_format", JSONObject().put("type", "audio").put("mime_type", "audio/l16").put("sample_rate", 24000))
            .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", prefs.ttsVoice))))
        return findAudio(post("${base()}/interactions", body))
    }

    /** دنبال اولین داده‌ی صوتی base64 در پاسخ می‌گردد (هر دو شکل API). */
    private fun findAudio(o: Any?): Pair<ByteArray, Int>? {
        when (o) {
            is JSONObject -> {
                val inline = o.optJSONObject("inlineData")
                if (inline != null && inline.has("data")) {
                    val mime = inline.optString("mimeType")
                    val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                    return Base64.decode(inline.getString("data"), Base64.DEFAULT) to rate
                }
                val type = o.optString("type")
                if (o.has("data") && (type.contains("audio") || o.optString("mime_type").startsWith("audio") || o.optString("mimeType").startsWith("audio"))) {
                    val rate = o.optInt("sample_rate", 24000)
                    return Base64.decode(o.getString("data"), Base64.DEFAULT) to rate
                }
                for (k in o.keys()) findAudio(o.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until o.length()) findAudio(o.opt(i))?.let { return it }
        }
        return null
    }

    private suspend fun playPcm(raw: ByteArray, defaultRate: Int) = withContext(Dispatchers.IO) {
        var data = raw
        var rate = defaultRate
        if (raw.size > 44 && String(raw, 0, 4) == "RIFF") {
            rate = ByteBuffer.wrap(raw, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
            // پیدا کردن تکه‌ی data
            var off = 12
            while (off + 8 < raw.size) {
                val id = String(raw, off, 4)
                val len = ByteBuffer.wrap(raw, off + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data") { data = raw.copyOfRange(off + 8, minOf(raw.size, off + 8 + len)); break }
                off += 8 + len
            }
        }
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        t.play()
        var pos = 0
        while (pos < data.size && isActive) {
            val n = t.write(data, pos, minOf(8192, data.size - pos))
            if (n <= 0) break
            pos += n
        }
        // صبر تا پخش تمام شود
        val totalFrames = data.size / 2
        while (isActive && t.playState == AudioTrack.PLAYSTATE_PLAYING && t.playbackHeadPosition < totalFrames) {
            kotlinx.coroutines.delay(50)
        }
        try { t.stop(); t.release() } catch (_: Exception) {}
        if (track === t) track = null
        Unit
    }
}
