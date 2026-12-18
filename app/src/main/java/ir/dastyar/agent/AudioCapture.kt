package ir.dastyar.agent

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * ضبط با تشخیص پایان صحبت (VAD) — مثل حالت صوتی ChatGPT:
 * تا وقتی حرف می‌زنید ضبط ادامه دارد و مکث‌های کوتاه وسط جمله قطعش نمی‌کند؛
 * بعد از حدود ۱٫۵ ثانیه سکوت، پایان صحبت تشخیص داده می‌شود.
 */
object AudioCapture {
    const val RATE = 16000

    class Result(val pcm: ByteArray)

    /**
     * @param waitForSpeechMs اگر در این مدت کسی حرف نزد، null برمی‌گردد.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(
        waitForSpeechMs: Long = 7000,
        endSilenceMs: Long = 1500,
        maxMs: Long = 30000,
        onLevel: (Float) -> Unit = {},
        onSpeechStart: () -> Unit = {}
    ): Result? = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val frame = RATE / 50 // ۲۰ میلی‌ثانیه
        // اگر موزیک در حال پخش است، منبع «تماس» با حذف پژواک استفاده شود تا صدای آهنگ دستور حساب نشود
        val musicOn = try { DastyarApp.app.getSystemService(android.media.AudioManager::class.java).isMusicActive } catch (_: Exception) { false }
        val src = if (musicOn) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val rec = AudioRecord(src, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, frame * 2 * 10))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw Exception("میکروفون در دسترس نیست") }
        val ns = if (NoiseSuppressor.isAvailable()) try { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) { null } else null
        val aec = if (AcousticEchoCanceler.isAvailable()) try { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) { null } else null

        val out = ByteArrayOutputStream()
        val pre = ArrayDeque<ByteArray>() // ۳۰۰ میلی‌ثانیه قبل از شروع صحبت هم نگه داشته می‌شود
        val buf = ShortArray(frame)
        var noise = 0.0; var noiseFrames = 0
        var speaking = false
        var speechMs = 0L; var silenceMs = 0L; var elapsed = 0L
        try {
            rec.startRecording()
            while (isActive) {
                val n = rec.read(buf, 0, frame)
                if (n <= 0) continue
                elapsed += 20
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = sqrt(sum / n)
                val bytes = ByteArray(n * 2)
                for (i in 0 until n) { bytes[2 * i] = (buf[i].toInt() and 0xff).toByte(); bytes[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }

                // سطح نویز محیط در ۳۰۰ میلی‌ثانیه‌ی اول
                if (noiseFrames < 15) { noise = (noise * noiseFrames + rms) / (noiseFrames + 1); noiseFrames++ }
                val threshold = maxOf(noise * 2.6, 320.0)
                val loud = rms > threshold
                onLevel(((rms / (threshold * 3)).toFloat()).coerceIn(0f, 1f))

                if (!speaking) {
                    pre.addLast(bytes); if (pre.size > 15) pre.removeFirst()
                    if (loud) {
                        speechMs += 20
                        if (speechMs >= 120) { speaking = true; onSpeechStart(); pre.forEach { out.write(it) }; pre.clear() }
                    } else {
                        speechMs = 0
                        // به‌روزرسانی آرام نویز
                        noise = noise * 0.98 + rms * 0.02
                    }
                    if (elapsed > waitForSpeechMs) return@withContext null
                } else {
                    out.write(bytes)
                    if (loud) { silenceMs = 0; speechMs += 20 } else silenceMs += 20
                    // مکث‌های کوتاه وسط جمله قطع نمی‌کند؛ برای جمله‌های بلندتر صبر بیشتری می‌کند
                    val needed = if (speechMs > 4000) endSilenceMs + 300 else endSilenceMs
                    if (silenceMs >= needed) break
                    if (elapsed > maxMs) break
                }
            }
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release(); ns?.release(); aec?.release()
        }
        if (!speaking || out.size() < RATE / 2) null else Result(out.toByteArray())
    }

    fun wav(pcm: ByteArray, rate: Int = RATE): ByteArray {
        val o = ByteArrayOutputStream()
        fun i32(v: Int) { o.write(v and 0xff); o.write(v shr 8 and 0xff); o.write(v shr 16 and 0xff); o.write(v shr 24 and 0xff) }
        fun i16(v: Int) { o.write(v and 0xff); o.write(v shr 8 and 0xff) }
        o.write("RIFF".toByteArray()); i32(36 + pcm.size); o.write("WAVE".toByteArray())
        o.write("fmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        o.write("data".toByteArray()); i32(pcm.size); o.write(pcm)
        return o.toByteArray()
    }
}
