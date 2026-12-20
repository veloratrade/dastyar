package ir.dastyar.agent

import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * ۲.۳۲.۱۰ §12 — شبیه‌سازی حلقه‌بسته‌ی «حرف آرام روی آهنگ خود ولورا» برای سنجش (skills/tools/playback_wake_sim/).
 * فقط وقتی VELORA_SIM_DIR تنظیم شده اجرا می‌شود (CI آن را رد می‌کند). هر خط jobs.txt:
 *   id music.wav speech.wav|- speechDb before|after mono|stereo
 * مسیر پژواک: بهره‌ی پخش‌کننده (آرام با تأخیر واقعی ۵۰ ms و شیب ۱۰ ms) → غیرخطی بلندگو (tanh) → پاسخ ضربه‌ی اتاق (یک یا دو بلندگو)
 * → میکروفون (+ صدای نزدیک + نویز)؛ مرجع AEC = (L+R)/2 × بهره با [GainTimeline] (تأخیر فرضی ۶۰ ms، شیب ۳۰ ms) — همان کد اپ.
 * خواندن ۱۶۰۰ نمونه‌ای مثل حلقه‌ی بیدارباش؛ خروجی AEC (همان چیزی که Vosk می‌شنود) در out/<id>.raw.
 */
class PlaybackWakeSim {
    private fun readWav(f: File): Pair<Int, ShortArray> {
        val b = f.readBytes(); val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val ch = bb.getShort(22).toInt()
        var p = 12; var dataOff = 44; var dataLen = b.size - 44
        while (p + 8 <= b.size) { val id = String(b, p, 4); val len = bb.getInt(p + 4); if (id == "data") { dataOff = p + 8; dataLen = minOf(len, b.size - dataOff); break }; p += 8 + len }
        val n = dataLen / 2; val s = ShortArray(n); for (i in 0 until n) s[i] = bb.getShort(dataOff + 2 * i)
        return ch to s
    }

    private fun rir(seed: Long, len: Int = 1600, direct: Int = 48, t60: Double = 0.20): DoubleArray {
        val r = java.util.Random(seed); val h = DoubleArray(len)
        h[direct] = 1.0
        for (k in direct + 1 until len) h[k] = r.nextGaussian() * 0.03 * exp(-6.9 * (k - direct) / (t60 * 16000))
        return h
    }

    private class Src(val ref: DoubleArray) : EchoRefSource {
        val gains = GainTimeline()
        override fun refIndexAt(nanos: Long): Long = nanos / 62_500L
        override fun read(index: Long, dst: DoubleArray, n: Int) { for (i in 0 until n) { val k = index + i; dst[i] = if (k in 0 until ref.size) ref[k.toInt()] * gains.at(k) else 0.0 } }
    }

    @Test fun run() {
        val dir = System.getenv("VELORA_SIM_DIR") ?: return
        val out = File(dir, "out").apply { mkdirs() }
        val summary = StringBuilder()
        for (line in File(dir, "jobs.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val (id, musicF, speechF, dbS, mode, spk) = line.trim().split(Regex("\\s+")).let { Six(it[0], it[1], it[2], it[3], it[4], it[5]) }
            val (ch, m) = readWav(File(dir, musicF))
            val n = m.size / ch
            val L = DoubleArray(n) { m[it * ch] / 32768.0 }; val R = DoubleArray(n) { m[it * ch + (ch - 1)] / 32768.0 }
            val sp = if (speechF == "-") DoubleArray(n) else readWav(File(dir, speechF)).second.let { s -> DoubleArray(n) { if (it < s.size) s[it] / 32768.0 else 0.0 } }
            val spGain = Math.pow(10.0, (dbS.toDouble() + 20.0) / 20.0)   // speech wav is normalised to −20 dBFS active level
            val after = mode.startsWith("after"); val stereo = spk == "stereo"; val linear = mode.endsWith("lin"); val rawMic = mode == "raw"
            val hL = rir(11); val hR = rir(23, direct = 70)
            val ref = DoubleArray(n) { (L[it] + R[it]) * 0.5 * 32768.0 }
            val src = Src(ref)
            val aec = AecStream(src, suppress = !linear, memKey = null, features = false)
            val ctl = if (after) OwnPlaybackListen.Controller(clock = { 0L }) else null
            var simMs = 0L
            val ctl2: OwnPlaybackListen.Controller? = OwnPlaybackListen.Controller(clock = { simMs })
            var pendingGain: Double? = null
            val blockTrace = StringBuilder(); var blk = 0L
            aec.blockTap = { o, r -> val g = ctl2?.onBlock(o, r, true); if (after && g != null) pendingGain = g; blk++; blockTrace.append(blk * 16).append(' ').append("%.2f".format(java.util.Locale.US, ctl2!!.det.lastExcessDb)).append(' ').append(if (ctl2.ducked) 1 else 0).append(' ').append("%.1f".format(java.util.Locale.US, ctl2.det.lastEo)).append(' ').append("%.1f".format(java.util.Locale.US, ctl2.det.lastEr)).append('\n') }
            // speaker gain timeline (true): changes take effect 50 ms after the decision, 10 ms ramp
            val trueG = GainTimeline(rampSamples = 160)
            // echo generation buffers
            val spkL = DoubleArray(n); val spkR = DoubleArray(n)
            val echo = DoubleArray(n)
            val drive = 3.2; val echoScale = 1.0
            val hiddenLat = 320  // 20 ms that the timestamps do not know
            val noiseR = java.util.Random(5)
            val outPcm = ShortArray(n)
            var ducks = 0; var duckedSamples = 0L
            var erleSum = 0.0; var erleN = 0
            val chunk = 1600
            var pos = 0
            val trace = StringBuilder()
            // echo level calibration: raw echo RMS ≈ −18 dBFS at full gain
            val cal = run {
                var e = 0.0; var c = 0
                for (k in 0 until minOf(n, 16000 * 10)) { val x = (L[k] + R[k]) * 0.5; e += x * x; c++ }
                0.126 / sqrt(e / c + 1e-12) / sqrt(hL.sumOf { it * it })
            }
            while (pos + chunk <= n) {
                // speaker output for this chunk (gain known from earlier decisions)
                for (k in pos until pos + chunk) {
                    val g = trueG.at(k.toLong())
                    val a = L[k] * g; val b = R[k] * g
                    spkL[k] = tanh(drive * a * 1.6) / (drive * 1.6) ; spkR[k] = tanh(drive * b * 1.6) / (drive * 1.6)
                }
                val mic = ShortArray(chunk)
                for (k in pos until pos + chunk) {
                    var e = 0.0
                    val kk = k - hiddenLat
                    if (stereo) {
                        for (j in hL.indices step 1) { val i = kk - j; if (i < 0) break; if (hL[j] != 0.0) e += hL[j] * spkL[i] }
                        for (j in hR.indices) { val i = kk - j; if (i < 0) break; if (hR[j] != 0.0) e += hR[j] * spkR[i] }
                        e *= 0.5
                    } else {
                        for (j in hL.indices) { val i = kk - j; if (i < 0) break; if (hL[j] != 0.0) e += hL[j] * (spkL[i] + spkR[i]) * 0.5 }
                    }
                    echo[k] = e * cal * echoScale
                    val v = (echo[k] + sp[k] * spGain + noiseR.nextGaussian() * 0.0005) * 32768.0
                    mic[k - pos] = v.coerceIn(-32768.0, 32767.0).toInt().toShort()
                }
                val rawCopy = mic.copyOf()
                aec.process(mic, chunk, pos.toLong() * 62_500L + 1)
                for (k in 0 until chunk) outPcm[pos + k] = if (rawMic) rawCopy[k] else mic[k]
                if (aec.erleDb != 0.0) { erleSum += aec.erleDb; erleN++ }
                simMs = (pos + chunk) * 1000L / 16000
                pendingGain?.let { g ->
                    pendingGain = null
                    val now = (pos + chunk).toLong()
                    trueG.set(now + 800, g)               // real: mixer → speaker 50 ms
                    src.gains.set(now + 960, g)          // app's guess: 60 ms (GainTimeline.OUT_LATENCY_MS)
                    aec.holdAdaptation(12)
                    if (g < 1.0) ducks++
                }
                if (trueG.current < 1.0) duckedSamples += chunk
                if (ctl2 != null) trace.append("${"%.1f".format(pos / 16000.0)} ex=${"%.1f".format(ctl2.det.lastExcessDb)} hits=${ctl2.det.hits} learned=${ctl2.det.learned} ducked=${ctl2.ducked} reason=${ctl2.lastReason} ${ctl2.det.debug()} gT=${"%.2f".format(trueG.current)}\n")
                pos += chunk
            }
            val bb = ByteBuffer.allocate(outPcm.size * 2).order(ByteOrder.LITTLE_ENDIAN); outPcm.forEach { bb.putShort(it) }
            File(out, "$id.raw").writeBytes(bb.array())
            if (trace.isNotEmpty()) File(out, "$id.trace").writeText(trace.toString())
            File(out, "$id.blk").writeText(blockTrace.toString())
            val ln = "$id ducks=$ducks duckedSec=${"%.1f".format(duckedSamples / 16000.0)} erle=${"%.1f".format(if (erleN > 0) erleSum / erleN else 0.0)} sec=${"%.0f".format(n / 16000.0)}"
            summary.append(ln).append('\n'); println(ln)
            if (ctl != null) Unit
        }
        File(out, "summary.txt").appendText(summary.toString())
    }

    private data class Six(val a: String, val b: String, val c: String, val d: String, val e: String, val f: String)
}
