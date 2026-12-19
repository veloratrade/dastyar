package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** حذف پژواک خالص کاتلین روی داده‌ی مصنوعی (پژواک تأخیردار مرجع + صحبت نزدیک). */
class EchoCancelTest {
    private val fs = 16000

    /** «موزیک» پهن‌باند: نُت‌های هارمونیک عوض‌شونده + نویز رنگی */
    private fun music(n: Int, seed: Long = 1): DoubleArray {
        val rnd = Random(seed)
        val out = DoubleArray(n)
        val ph = DoubleArray(5)
        var lp = 0.0
        for (t in 0 until n) {
            val note = (t / 4000) % 5
            var v = 0.0
            for (h in 0 until 5) { ph[h] += 2 * PI * 196.0 * (h + 1) * (1 + note * 0.12) / fs; v += sin(ph[h]) / (h + 1) }
            lp = 0.7 * lp + 0.3 * rnd.nextGaussian()
            out[t] = (v * 0.6 + lp * 1.2 + rnd.nextGaussian() * 0.3) * 2500
        }
        return out
    }

    /** صدای شبه‌گفتار (پالس هارمونیک با زیروبم و دامنه‌ی متغیر) در بازه‌های داده‌شده */
    private fun speech(n: Int, spans: List<Pair<Double, Double>>, amp: Double): DoubleArray {
        val out = DoubleArray(n)
        var p = 0.0
        for (t in 0 until n) {
            val ts = t.toDouble() / fs
            if (spans.none { ts >= it.first && ts < it.second }) continue
            val f0 = 140 + 30 * sin(2 * PI * 3 * ts)
            p += 2 * PI * f0 / fs
            var v = 0.0
            for (h in 1..15) v += sin(h * p) / h * (1 + 0.8 * sin(2 * PI * (h * f0) / 900))
            out[t] = v * amp * (0.6 + 0.4 * sin(2 * PI * 4 * ts))
        }
        return out
    }

    private fun room(far: DoubleArray, delay: Int, seed: Long = 7): DoubleArray {
        val rnd = Random(seed)
        val len = delay + 1500
        val ir = DoubleArray(len)
        for (i in delay until len) ir[i] = rnd.nextGaussian() * exp(-(i - delay) / 220.0) * 0.4
        ir[delay] = 0.9
        val echo = DoubleArray(far.size)
        for (t in far.indices) {
            var s = 0.0
            val m = minOf(t, len - 1)
            for (i in delay..m) s += ir[i] * far[t - i]
            echo[t] = s
        }
        return echo
    }

    private fun energy(x: DoubleArray, a: Double, b: Double): Double {
        var s = 0.0
        for (t in (a * fs).toInt() until (b * fs).toInt()) s += x[t] * x[t]
        return s
    }

    private fun runBlocks(aec: BlockAec, mic: DoubleArray, ref: DoubleArray): DoubleArray {
        val b = aec.block
        val out = DoubleArray(mic.size)
        val mb = DoubleArray(b); val rb = DoubleArray(b); val ob = DoubleArray(b)
        var i = 0
        while (i + b <= mic.size) {
            System.arraycopy(mic, i, mb, 0, b); System.arraycopy(ref, i, rb, 0, b)
            aec.process(mb, rb, ob)
            System.arraycopy(ob, 0, out, i, b)
            i += b
        }
        return out
    }

    @Test fun fftRoundTripAndKnownSpectrum() {
        val f = Fft(64)
        val re = DoubleArray(64) { sin(2 * PI * 4 * it / 64) }
        val im = DoubleArray(64)
        val orig = re.copyOf()
        f.forward(re, im)
        // سینوس با ۴ دور: قله در بسامد ۴ و ۶۰ با قدر n/2
        assertEquals(32.0, sqrt(re[4] * re[4] + im[4] * im[4]), 1e-9)
        assertEquals(32.0, sqrt(re[60] * re[60] + im[60] * im[60]), 1e-9)
        assertEquals(0.0, sqrt(re[5] * re[5] + im[5] * im[5]), 1e-9)
        f.inverse(re, im)
        for (i in 0 until 64) { assertEquals(orig[i], re[i], 1e-9); assertEquals(0.0, im[i], 1e-9) }
    }

    @Test fun nlmsConvergesAboveFifteenDbAndKeepsNearEnd() {
        val n = fs * 10
        val far = music(n)
        val echo = room(far, 300)
        val near = speech(n, listOf(5.0 to 6.5), 9000.0)
        val rnd = Random(3)
        val mic = DoubleArray(n) { echo[it] + near[it] + rnd.nextGaussian() * 10 }
        val out = runBlocks(BlockAec(256, 16), mic, far)

        // بعد از همگرایی (فقط آهنگ): ERLE > 15 dB
        val erle = 10 * log10(energy(mic, 3.0, 5.0) / energy(out, 3.0, 5.0))
        assertTrue("ERLE after convergence = $erle dB", erle > 15.0)
        // هم‌صحبتی: صحبت نزدیک حفظ شود (خطا نسبت به صحبت نزدیک خیلی کمتر از پژواک ورودی)
        val nearE = energy(near, 5.0, 6.5)
        var diff = 0.0; var dot = 0.0; var oo = 0.0
        for (t in (5.0 * fs).toInt() until (6.5 * fs).toInt()) {
            val d = out[t] - near[t]; diff += d * d; dot += out[t] * near[t]; oo += out[t] * out[t]
        }
        val inSer = 10 * log10(nearE / energy(echo, 5.0, 6.5))
        val outSdr = 10 * log10(nearE / diff)
        assertTrue("double-talk SDR $outSdr dB vs input $inSer dB", outSdr > inSer + 10)
        assertTrue("near-end correlation", dot / sqrt(oo * nearE) > 0.85)
        // بعد از هم‌صحبتی فیلتر منحرف نشده است
        val erleAfter = 10 * log10(energy(mic, 7.0, 10.0) / energy(out, 7.0, 10.0))
        assertTrue("ERLE after double talk = $erleAfter dB", erleAfter > 15.0)
    }

    @Test fun suppressorAddsReductionWithoutKillingSpeech() {
        val n = fs * 8
        val far = music(n, 5)
        val echo = room(far, 200)
        val near = speech(n, listOf(5.0 to 6.0), 9000.0)
        val mic = DoubleArray(n) { echo[it] + near[it] }
        val aec = BlockAec(256, 16)
        val res = EchoSuppressor(256)
        val b = 256
        val lin = DoubleArray(n); val out = DoubleArray(n)
        val mb = DoubleArray(b); val rb = DoubleArray(b); val ob = DoubleArray(b); val rr = DoubleArray(b)
        var i = 0
        while (i + b <= n) {
            System.arraycopy(mic, i, mb, 0, b); System.arraycopy(far, i, rb, 0, b)
            aec.process(mb, rb, ob); System.arraycopy(ob, 0, lin, i, b)
            res.process(ob, aec.echoOut, aec.leak, rr)
            if (i >= b) System.arraycopy(rr, 0, out, i - b, b)   // یک بلوک تأخیر
            i += b
        }
        val linE = 10 * log10(energy(mic, 3.0, 5.0) / energy(lin, 3.0, 5.0))
        val resE = 10 * log10(energy(mic, 3.0, 5.0) / energy(out, 3.0, 5.0))
        assertTrue("suppressor $resE vs linear $linE", resE > linE + 3)
        // صحبت: بیشتر انرژی‌اش می‌ماند
        assertTrue(energy(out, 5.0, 6.0) > 0.3 * energy(near, 5.0, 6.0))
    }

    @Test fun delayEstimatorFindsLag() {
        val n = 16384
        val rnd = Random(11)
        val ref = DoubleArray(n) { rnd.nextGaussian() * 3000 }
        for (lag in listOf(0, 37, 1234, 3999, -300)) {
            val mic = DoubleArray(n) { t -> val s = t - lag; (if (s in 0 until n) ref[s] * 0.3 else 0.0) + rnd.nextGaussian() * 300 }
            val d = DelayEstimator(window = 8192, maxLag = 4800, minLag = -1600)
            assertEquals("lag $lag", lag, d.estimate(mic, ref))
        }
        // روی «موزیک» (هارمونیک و هم‌بسته) هم با PHAT
        val m = music(n, 9)
        val echo = room(m, 0)
        val mic = DoubleArray(n) { t -> val s = t - 900; (if (s >= 0) echo[s] else 0.0) + rnd.nextGaussian() * 100 }
        val est = DelayEstimator().estimate(mic, m)
        assertNotNull(est)
        // قله ممکن است روی یکی از بازتاب‌های نزدیک اتاق باشد
        assertTrue("music lag $est", abs(est!! - 900) <= 32)
    }

    @Test fun delayEstimatorRefusesSilenceAndNoise() {
        val rnd = Random(2)
        val d = DelayEstimator()
        assertNull(d.estimate(DoubleArray(16384) { rnd.nextGaussian() * 500 }, DoubleArray(16384)))
        assertNull(d.estimate(DoubleArray(16384) { rnd.nextGaussian() * 500 }, DoubleArray(16384) { rnd.nextGaussian() * 500 }))
    }

    /** مرجع ساختگی: مُهرهای زمانی [timestampError] نمونه زودتر از واقعیت را پیش‌بینی می‌کنند */
    private class FakeRef(val far: DoubleArray, val t0: Long) : EchoRefSource {
        override fun refIndexAt(nanos: Long): Long = (nanos - t0) / 62_500L
        override fun read(index: Long, dst: DoubleArray, n: Int) {
            for (i in 0 until n) { val k = index + i; dst[i] = if (k >= 0 && k < far.size) far[k.toInt()] else 0.0 }
        }
    }

    @Test fun streamAlignsTimestampErrorAndCancels() {
        val n = fs * 12
        val far = music(n, 4)
        // پژواک واقعی ۹۰۰ نمونه (۵۶ میلی‌ثانیه) دیرتر از آن‌چه مُهرهای زمانی می‌گویند
        val echo = room(far, 900)
        val rnd = Random(5)
        val mic = DoubleArray(n) { echo[it] + rnd.nextGaussian() * 10 }
        val t0 = 1_000_000_000L
        val s = AecStream(FakeRef(far, t0), suppress = false)
        val out = DoubleArray(n)
        val chunk = ShortArray(1600)
        var i = 0
        while (i + 1600 <= n) {
            for (k in 0 until 1600) chunk[k] = mic[i + k].coerceIn(-32768.0, 32767.0).toInt().toShort()
            s.process(chunk, 1600, t0 + i * 62_500L)
            for (k in 0 until 1600) out[i + k] = chunk[k].toDouble()
            i += 1600
        }
        assertTrue("correction ${s.correction}", abs(s.correction - 900) <= 64)
        // خروجی ۲ بلوک (۵۱۲ نمونه) تأخیر دارد
        var me = 0.0; var oe = 0.0
        for (t in (9.0 * fs).toInt() until (11.5 * fs).toInt()) { me += mic[t] * mic[t]; oe += out[t + 512] * out[t + 512] }
        val erle = 10 * log10(me / oe)
        assertTrue("stream ERLE $erle dB", erle > 15.0)
        assertTrue(s.erleDb > 10.0)
    }

    @Test fun streamPassesThroughWithSilentReference() {
        val s = AecStream(FakeRef(DoubleArray(0), 0L))
        val pcm = ShortArray(1600) { (1000 * sin(2 * PI * 300 * it / fs)).toInt().toShort() }
        val copy = pcm.copyOf()
        repeat(3) { s.process(pcm, 1600, 0L); System.arraycopy(copy, 0, pcm, 0, 0) }
        // بدون مرجع، فیلتر چیزی کم نمی‌کند: انرژی خروجی تقریباً برابر ورودی
        val p2 = copy.copyOf(); s.process(p2, 1600, 0L)
        var a = 0.0; var b = 0.0
        for (k in 600 until 1600) { a += copy[k].toDouble() * copy[k]; b += p2[k].toDouble() * p2[k] }
        assertTrue(b > 0.8 * a && b < 1.2 * a)
    }

    /** ۲.۲۵: مسیر پژواک ناگهان عوض شد (فیلتر غلط): خروجی هرگز از خود میکروفون بلندتر نیست و فیلتر از نو شروع می‌کند. */
    @Test fun streamNeverAmplifiesWhenFilterDiverges() {
        val n = fs * 9
        val far = music(n, 3)
        val echo = room(far, 512)
        val rnd = Random(11)
        val split = 5 * fs
        val mic = DoubleArray(n) { t -> (if (t < split) echo[t] else -echo[t]) + rnd.nextGaussian() * 10 }
        val t0 = 1_000_000_000L
        val s = AecStream(FakeRef(far, t0), suppress = false)
        val out = DoubleArray(n)
        val chunk = ShortArray(1600)
        var i = 0
        while (i + 1600 <= n) {
            for (k in 0 until 1600) chunk[k] = mic[i + k].coerceIn(-32768.0, 32767.0).toInt().toShort()
            s.process(chunk, 1600, t0 + i * 62_500L)
            for (k in 0 until 1600) out[i + k] = chunk[k].toDouble()
            i += 1600
        }
        // پیش از تغییر حذف می‌کرد
        var me = 0.0; var oe = 0.0
        for (t in (4.0 * fs).toInt() until (4.9 * fs).toInt()) { me += mic[t] * mic[t]; oe += out[t + 512] * out[t + 512] }
        assertTrue("ERLE before change ${10 * log10(me / oe)}", 10 * log10(me / oe) > 6.0)
        // بعد از تغییر: هر پنجره‌ی ۱۰۰ میلی‌ثانیه‌ای حداکثر ~۱ dB بلندتر از میکروفون (بدون محافظ ~۶ dB)
        var w = split
        while (w + 1600 + 512 < n - 1600) {
            var a = 0.0; var b = 0.0
            for (t in w until w + 1600) { a += mic[t] * mic[t]; b += out[t + 512] * out[t + 512] }
            assertTrue("window ${w / 16}ms: out/mic ${b / a}", b <= a * 1.35)
            w += 1600
        }
        assertTrue(s.passthroughBlocks > 0)
        assertTrue(s.divergenceResets > 0)
    }
}
