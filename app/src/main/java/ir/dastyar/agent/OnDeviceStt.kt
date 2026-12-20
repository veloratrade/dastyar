package ir.dastyar.agent

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** قواعد انتخاب مسیر رونویسی (منطق خالص، با تست). */
object SttPolicy {
    /** اگر مدل اول تا این زمان جواب نداد، مدل دوم هم‌زمان امتحان می‌شود */
    const val HEDGE_MS = 3500L
    /** کمترین زمان پیش از درخواست دوم */
    const val HEDGE_MIN_MS = 2200L

    /**
     * ۲.۳۲.۱: زمان درخواست دوم به طول صدا بسته است. رونویسی عادی روی این گوشی ≈ ۱٫۲–۱٫۸ ثانیه برای ۱–۴ ثانیه صدا؛ با ۳٫۵ ثانیه‌ی ثابت،
     * مدل اولِ گیرکرده یک جمله‌ی ۱٫۴ ثانیه‌ای را ۴٫۷ ثانیه معطل می‌کرد (لاگ ۱۳:۳۰:۵۰). حالا ۲٫۲ ثانیه + یک‌چهارم طول صدا تا ۳٫۵ ثانیه.
     */
    fun hedgeMs(audioMs: Long): Long = (1800L + audioMs.coerceAtLeast(0) / 4).coerceIn(HEDGE_MIN_MS, HEDGE_MS)

    /**
     * ۲.۲۷.۱: سقف کل رونویسی Gemini (اصلی + پشتیبان) برای [audioMs] صدا: ۹ ثانیه + نصف طول صدا، حداکثر ۱۵ ثانیه.
     * (رونویسی عادی روی این گوشی ۱٫۲ تا ۳٫۳ ثانیه است؛ بیشتر از این یعنی اتصال گیر کرده، نه صدای طولانی.)
     */
    fun deadlineMs(audioMs: Long): Long = (9000L + audioMs.coerceAtLeast(0) / 2).coerceAtMost(15_000L)
    const val MAX_TOKENS = 400
    /** پایان گفتار برای تشخیص روی گوشی */
    const val SILENCE_COMPLETE_MS = 700
    const val SILENCE_POSSIBLE_MS = 500
    /** حداقل اطمینان برای پذیرفتن متن تشخیص روی گوشی (‎-1 = گوشی عددی نداد) */
    const val MIN_CONFIDENCE = 0.55f

    /** مدل اول + حداکثر یک مدل پشتیبان برای ارسال هم‌زمان */
    fun plan(available: List<String>): List<String> = available.take(2)

    /**
     * ۲.۳۲.۴: درخواست دومِ رونویسی همیشه وجود دارد. لاگ ۲.۳۲.۳ (۱۵:۰۳:۲۱–۳۳): رونویسی اول بعد از روشن شدن گوشی ۱۰ ثانیه بی‌جواب ماند
     * و خطا داد. وقتی فقط یک مدل در دسترس است، همان مدل یک بار دیگر روی اتصال تازه فرستاده می‌شود.
     */
    fun hedgePlan(available: List<String>): List<String> = when {
        available.isEmpty() -> emptyList()
        available.size == 1 -> listOf(available[0], available[0])
        else -> available.take(2)
    }

    /** زمان درخواست دوم در شروع سرد (هنوز هیچ نمونه‌ی زمانی از مدل اول نیست) */
    const val COLD_HEDGE_MS = 1500L

    /**
     * ۲.۳۲.۴: زمان درخواست دوم. در شروع سرد (کمتر از [SttLatency.MIN_SAMPLES] نمونه) زودتر، ۱٫۵ ثانیه: اولین اتصال بعد از بیکاری
     * ممکن است مرده باشد و درخواست دوم (روی اتصال تازه) تنها راه جواب گرفتن است.
     */
    fun hedgeAfter(lat: SttLatency, primary: String, audioMs: Long, now: Long = System.currentTimeMillis()): Long {
        val byAudio = hedgeMs(audioMs)
        // ۲.۳۲.۵: زود فقط در شروع سرد واقعی (هیچ نمونه‌ای، حتی ذخیره‌شده) یا تا ۱۰ دقیقه بعد از یک بی‌جوابی؛ وگرنه از زمان‌های واقعی اخیر
        // ۲.۳۲.۶: زود (۱٫۵ ثانیه) فقط تا ۱۰ دقیقه بعد از یک بی‌جوابی واقعی؛ بی هیچ نمونه (بعد از نصب) پیش‌فرض ۲٫۵ ثانیه؛ از اولین نمونه تطبیقی
        return when (hedgeReason(lat, primary, now)) {
            "after-timeout" -> minOf(COLD_HEDGE_MS, byAudio)
            "seeded" -> maxOf(SttLatency.SEED_STT_MS, byAudio).coerceAtMost(SttLatency.HEDGE_MAX_MS)
            else -> lat.hedgeMs(primary, byAudio, audioMs)
        }
    }

    /** ۲.۳۲.۶: چرا این زمان (برای لاگ): after-timeout / seeded / adaptive */
    fun hedgeReason(lat: SttLatency, primary: String, now: Long = System.currentTimeMillis()): String = when {
        lat.recentTimeout(now) -> "after-timeout"
        lat.samples(primary) < SttLatency.HEDGE_MIN_SAMPLES -> "seeded"
        else -> "adaptive"
    }

    /** ۲.۳۰.۲: مدل پشتیبان سوم، فقط وقتی هر دو مدل [plan] شکست خوردند (مثلاً هر دو 429) */
    fun backup(available: List<String>): List<String> = available.drop(2).take(1)

    /** متن تشخیص روی گوشی قابل اعتماد است؟ */
    fun acceptOnDevice(text: String?, confidence: Float): Boolean {
        val t = text?.trim().orEmpty()
        if (t.length < 2) return false
        return confidence < 0f && t.split(' ').size >= 2 || confidence >= MIN_CONFIDENCE
    }
}

/**
 * تشخیص گفتار فارسی روی خود گوشی (اندروید ۱۳+ و فقط اگر بسته‌ی fa-IR نصب باشد).
 * همان صدای ضبط‌شده با EXTRA_AUDIO_SOURCE داده می‌شود؛ میکروفون دوباره باز نمی‌شود.
 * هم‌زمان با Gemini اجرا می‌شود و اگر زودتر و با اطمینان کافی جواب داد، همان استفاده می‌شود.
 */
object OnDeviceStt {
    private const val LANG = "fa-IR"
    @Volatile private var supported: Boolean? = null
    private val main = Handler(Looper.getMainLooper())

    val ready: Boolean get() = supported == true

    /** یک بار در شروع سرویس: آیا تشخیص روی گوشی با زبان فارسی نصب است؟ */
    fun probe(ctx: Context) {
        if (supported != null) return
        if (Build.VERSION.SDK_INT < 33) { supported = false; return }
        main.post { try { probe33(ctx.applicationContext) } catch (_: Throwable) { supported = false } }
    }

    @RequiresApi(33)
    private fun probe33(ctx: Context) {
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) { supported = false; return }
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        r.checkRecognitionSupport(intent(null), ctx.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(s: RecognitionSupport) {
                supported = s.installedOnDeviceLanguages.any { it.startsWith("fa", ignoreCase = true) }
                try { r.destroy() } catch (_: Throwable) {}
            }
            override fun onError(error: Int) { supported = false; try { r.destroy() } catch (_: Throwable) {} }
        })
    }

    private fun intent(source: ParcelFileDescriptor?) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANG)
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SttPolicy.SILENCE_COMPLETE_MS)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, SttPolicy.SILENCE_POSSIBLE_MS)
        if (source != null && Build.VERSION.SDK_INT >= 33) {
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, AudioCapture.RATE)
        }
    }

    /** (متن، اطمینان) یا null. هرگز استثنا نمی‌دهد. */
    suspend fun transcribe(ctx: Context, pcm: ByteArray, timeoutMs: Long): Pair<String, Float>? {
        if (!ready || Build.VERSION.SDK_INT < 33) return null
        return try { withTimeoutOrNull(timeoutMs) { run33(ctx.applicationContext, pcm) } } catch (_: Throwable) { null }
    }

    @RequiresApi(33)
    private suspend fun run33(ctx: Context, pcm: ByteArray): Pair<String, Float>? {
        val out = CompletableDeferred<Pair<String, Float>?>()
        val pipe = ParcelFileDescriptor.createPipe()
        var rec: SpeechRecognizer? = null
        try {
            withContext(Dispatchers.Main) {
                val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                rec = r
                r.setRecognitionListener(object : RecognitionListener {
                    override fun onResults(b: Bundle?) {
                        val texts = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val conf = b?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull() ?: -1f
                        out.complete(texts?.firstOrNull()?.let { it to conf })
                    }
                    override fun onError(error: Int) { out.complete(null) }
                    override fun onReadyForSpeech(p: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(b: Bundle?) {}
                    override fun onEvent(t: Int, b: Bundle?) {}
                })
                r.startListening(intent(pipe[0]))
            }
            // صدای ضبط‌شده (۱۶ کیلوهرتز، ۱۶ بیتی، تک‌کاناله) + کمی سکوت برای پایان گفتار، بعد بستن لوله
            // نوشتن بیرون از این کوروتین: اگر تشخیص‌دهنده نخواند، بستن لوله در finally نوشتن را آزاد می‌کند
            kotlinx.coroutines.CoroutineScope(Dispatchers.IO).let { io ->
                io.launch {
                    try {
                        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { os ->
                            os.write(pcm); os.write(ByteArray(AudioCapture.RATE * 2 * (SttPolicy.SILENCE_COMPLETE_MS + 300) / 1000))
                        }
                    } catch (_: Exception) {}
                }
            }
            return out.await()
        } finally {
            try { pipe[0].close() } catch (_: Exception) {}
            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) { try { rec?.destroy() } catch (_: Throwable) {} }
        }
    }
}
