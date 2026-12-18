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
    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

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
        job = scope.launch {
            setSpeaking(true)
            var ok = false
            if (prefs.ttsEngine == "gemini" && prefs.apiKey.isNotBlank()) {
                ok = try { speakGemini(t) } catch (_: Exception) { false }
            }
            if (!ok && isActive) speakSystemAndWait(t)
            setSpeaking(false)
            onDone?.invoke()
        }
    }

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

    /** Gemini TTS: متن اعراب‌دار → صدا (WAV یا PCM ۲۴ کیلوهرتز). */
    private suspend fun speakGemini(text: String): Boolean {
        val audio = withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
                .put("generationConfig", JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("voiceConfig",
                        JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.ttsVoice)))))
            val req = Request.Builder()
                .url("${base()}/models/${prefs.ttsModel}:generateContent")
                .header("x-goog-api-key", prefs.apiKey)
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                val root = JSONObject(r.body?.string().orEmpty())
                val parts = root.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: return@withContext null
                for (i in 0 until parts.length()) {
                    val d = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                    val bytes = Base64.decode(d.getString("data"), Base64.DEFAULT)
                    val mime = d.optString("mimeType")
                    val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                    return@withContext bytes to rate
                }
                null
            }
        } ?: return false
        playPcm(audio.first, audio.second)
        return true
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
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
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
