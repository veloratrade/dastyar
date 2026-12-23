package ir.dastyar.agent

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/**
 * 2.32.41 §137: decode the audio of a file (audio, or the audio track of a video) to mono PCM at ≈ 11 kHz for [BeatFind].
 * MediaExtractor + MediaCodec only (no new library); at most [maxSeconds] from [fromS]; 16-bit or float PCM output; stereo → mono;
 * decimation by an integer factor with a box low-pass (enough for an onset envelope, not for listening).
 */
object BeatDecode {
    const val TARGET_RATE = 11025

    data class Pcm(val samples: FloatArray, val rate: Int)

    fun decode(ctx: Context, uri: Uri, fromS: Double = 0.0, maxSeconds: Double = 180.0): Pcm? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, uri, null)
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (fromS > 0) ex.seekTo((fromS * 1_000_000).toLong(), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val c = MediaCodec.createDecoderByType(mime); codec = c
            c.configure(fmt, null, null, 0); c.start()
            var factor = (rate / TARGET_RATE).coerceAtLeast(1)
            var floatPcm = false
            val out = FloatArrayBuilder()
            var acc = 0.0; var accN = 0
            val limit = (maxSeconds * rate).toLong()
            var taken = 0L
            val info = MediaCodec.BufferInfo()
            var inDone = false; var outDone = false
            val t0 = System.currentTimeMillis()
            while (!outDone && System.currentTimeMillis() - t0 < 30_000) {
                if (!inDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = c.getInputBuffer(ii)!!
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) { c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                        else { c.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 10_000)
                when {
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = c.outputFormat
                        rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        floatPcm = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        factor = (rate / TARGET_RATE).coerceAtLeast(1)
                    }
                    oi >= 0 -> {
                        val buf = c.getOutputBuffer(oi)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val ch = channels.coerceAtLeast(1)
                        if (floatPcm) {
                            val fb = buf.asFloatBuffer()
                            while (fb.remaining() >= ch && taken < limit) { var s = 0f; repeat(ch) { s += fb.get() }; taken++; acc += s / ch; if (++accN == factor) { out.add((acc / accN).toFloat()); acc = 0.0; accN = 0 } }
                        } else {
                            val sb = buf.asShortBuffer()
                            while (sb.remaining() >= ch && taken < limit) { var s = 0; repeat(ch) { s += sb.get() }; taken++; acc += s / ch / 32768.0; if (++accN == factor) { out.add((acc / accN).toFloat()); acc = 0.0; accN = 0 } }
                        }
                        c.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || taken >= limit) outDone = true
                    }
                }
            }
            return if (out.size == 0) null else Pcm(out.toArray(), rate / factor)
        } catch (e: Exception) {
            Reporter.nonFatal("hands.beat_decode", e)
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { ex.release() } catch (_: Exception) {}
        }
    }

    private class FloatArrayBuilder {
        private var a = FloatArray(1 shl 16); var size = 0; private set
        fun add(v: Float) { if (size == a.size) a = a.copyOf(a.size * 2); a[size++] = v }
        fun toArray(): FloatArray = a.copyOf(size)
    }
}
