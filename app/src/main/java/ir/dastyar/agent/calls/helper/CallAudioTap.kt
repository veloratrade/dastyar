package ir.dastyar.agent.calls.helper

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * گرفتن صدای طرف مقابل و فرستادن صدای ولورا به داخل تماس سلولی، با SystemApiهای اندروید ۱۳+ در AudioManager:
 *   isPstnCallAudioInterceptable()، getCallDownlinkExtractionAudioRecord(AudioFormat)، getCallUplinkInjectionAudioTrack(AudioFormat)
 * (مجوز CALL_AUDIO_INTERCEPTION که کاربر shell دارد). چون این متدها در SDK عمومی نیستند با reflection صدا زده می‌شوند.
 *
 * مالکیت (همان الگوی TrackWriter): AudioTrack فقط مال یک ترد نویسنده است، با write غیرمسدود؛ ترد دیگر هرگز وسط write آن را آزاد نمی‌کند.
 */
class CallAudioTap(private val ctx: Context?, private val onDown: (ByteArray) -> Unit, private val onEvent: (JSONObject) -> Unit) {
    @Volatile private var running = false
    private var reader: Thread? = null
    private var writer: Thread? = null
    private val upQueue = LinkedBlockingDeque<ByteArray>()
    @Volatile private var flushReq = false
    @Volatile private var upBytesQueued = 0

    private fun am(): AudioManager = (ctx ?: throw IllegalStateException("no shell context")).getSystemService(AudioManager::class.java)

    private fun fmt(rate: Int, out: Boolean) = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
        .setChannelMask(if (out) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_IN_MONO).build()

    /** نرخ‌های (پایین‌دست، بالادست) که واقعاً باز شدند. */
    @Synchronized
    fun start(preferred: Int): Pair<Int, Int> {
        stop()
        val a = am()
        if (interceptable(ctx) == false) throw IllegalStateException("not_interceptable")
        var rec: AudioRecord? = null; var trk: AudioTrack? = null; var rateDown = 0; var rateUp = 0
        var lastErr: Throwable? = null
        for (r in listOf(preferred, 16000, 8000).distinct()) {
            if (rec == null) try {
                rec = AudioManager::class.java.getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat::class.java).invoke(a, fmt(r, false)) as AudioRecord
                rateDown = r
            } catch (t: Throwable) { lastErr = t.cause ?: t }
            if (trk == null) try {
                trk = AudioManager::class.java.getMethod("getCallUplinkInjectionAudioTrack", AudioFormat::class.java).invoke(a, fmt(r, true)) as AudioTrack
                rateUp = r
            } catch (t: Throwable) { lastErr = t.cause ?: t }
        }
        if (rec == null || trk == null) {
            try { rec?.release() } catch (_: Exception) {}; try { trk?.release() } catch (_: Exception) {}
            throw IllegalStateException("open_failed: ${lastErr?.toString()?.take(200)}")
        }
        running = true
        val recF = rec; val trkF = trk
        reader = Thread {
            val frame = rateDown / 50 * 2 // ۲۰ میلی‌ثانیه
            val buf = ByteArray(frame)
            try {
                recF.startRecording()
                while (running) {
                    val n = recF.read(buf, 0, buf.size)
                    if (n < 0) { onEvent(JSONObject().put("event", "down_error").put("code", n)); break }
                    if (n > 0) onDown(buf.copyOf(n))
                }
            } catch (t: Throwable) { onEvent(JSONObject().put("event", "down_error").put("error", t.toString().take(200))) }
            finally { try { recF.stop() } catch (_: Exception) {}; try { recF.release() } catch (_: Exception) {} }
        }.apply { name = "tap-down"; start() }
        writer = Thread {
            try {
                trkF.play()
                while (running) {
                    if (flushReq) { flushReq = false; upQueue.clear(); upBytesQueued = 0; try { trkF.pause(); trkF.flush(); trkF.play() } catch (_: Exception) {} }
                    val c = upQueue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                    upBytesQueued -= c.size
                    var p = 0; var idle = 0
                    while (p < c.size && running && !flushReq) {
                        val n = trkF.write(c, p, c.size - p, AudioTrack.WRITE_NON_BLOCKING)
                        if (n < 0) { onEvent(JSONObject().put("event", "up_error").put("code", n)); running = false; break }
                        if (n == 0) { Thread.sleep(5); idle += 5; if (idle > 3000) break } else { p += n; idle = 0 }
                    }
                }
            } catch (t: Throwable) { onEvent(JSONObject().put("event", "up_error").put("error", t.toString().take(200))) }
            finally { try { trkF.stop() } catch (_: Exception) {}; try { trkF.release() } catch (_: Exception) {} }
        }.apply { name = "tap-up"; start() }
        return rateDown to rateUp
    }

    fun inject(pcm: ByteArray) {
        if (!running) return
        // بیشتر از حدود ۴ ثانیه صف نشود (اگر تماس گیر کرد، صدای کهنه پخش نشود)
        if (upBytesQueued > 4 * 32000) return
        upBytesQueued += pcm.size
        upQueue.offer(pcm)
    }

    fun flushUp() { flushReq = true }

    fun setMicMute(on: Boolean) { try { am().isMicrophoneMute = on } catch (_: Throwable) {} }

    @Synchronized
    fun stop() {
        if (!running && reader == null) return
        running = false
        try { reader?.join(800) } catch (_: Exception) {}
        try { writer?.join(800) } catch (_: Exception) {}
        reader = null; writer = null; upQueue.clear(); upBytesQueued = 0
        setMicMute(false)
    }

    companion object {
        fun interceptable(ctx: Context?): Boolean? {
            return try {
                val a = ctx?.getSystemService(AudioManager::class.java) ?: return null
                AudioManager::class.java.getMethod("isPstnCallAudioInterceptable").invoke(a) as Boolean
            } catch (_: Throwable) { null }
        }
    }
}
