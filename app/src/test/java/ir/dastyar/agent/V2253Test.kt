package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin

/** ۲.۲۵.۳: لاگ دستگاه ۲.۲۵.۲ (SM-A266B، Android 17، ۱۴:۵۰–۱۵:۲۱). */
class V2253Test {
    private val fs = 16000

    // ─── سیگنال‌ها (مثل V2252Test): گفتار مصنوعی و طنین اتاق
    private fun talker(n: Int, f0: Double, amp: Double, seed: Long): DoubleArray {
        val rnd = Random(seed); val out = DoubleArray(n); var p = 0.0
        for (t in 0 until n) {
            val ts = t.toDouble() / fs
            if ((ts % 2.2) > 1.9) continue
            val syl = ts % 0.24
            if (syl > 0.19) continue
            p += 2 * PI * f0 * (1 + 0.08 * sin(2 * PI * 2.5 * ts)) / fs
            var v = 0.0
            for (h in 1..20) { if (h * f0 > 7000) break; v += sin(h * p) / h }
            out[t] = (v + 0.05 * rnd.nextGaussian()) * amp * sin(PI * syl / 0.19)
        }
        return out
    }

    private fun room(x: DoubleArray, delay: Int, seed: Long = 7): DoubleArray {
        val rnd = Random(seed); val len = delay + 1600; val ir = DoubleArray(len)
        for (i in delay until len) ir[i] = rnd.nextGaussian() * exp(-(i - delay) / 300.0) * 0.2
        ir[delay] = 0.9
        val y = DoubleArray(x.size)
        for (t in x.indices) { var s = 0.0; val m = minOf(t, len - 1); for (i in delay..m) s += ir[i] * x[t - i]; y[t] = s }
        return y
    }

    private fun erle(mic: DoubleArray, out: DoubleArray, from: Double, to: Double): Double {
        var me = 0.0; var oe = 0.0
        for (i in (from * fs).toInt() until minOf(mic.size, (to * fs).toInt())) { me += mic[i] * mic[i]; oe += out[i] * out[i] }
        return 10 * log10(me / (oe + 1))
    }

    private fun runStream(s: AecStream, mic: DoubleArray, t0: Long, onChunk: (Int) -> Unit = {}): DoubleArray {
        val out = DoubleArray(mic.size); val chunk = ShortArray(320)
        var i = 0
        while (i + 320 <= mic.size) {
            onChunk(i)
            for (k in 0 until 320) chunk[k] = mic[i + k].coerceIn(-32768.0, 32767.0).toInt().toShort()
            s.process(chunk, 320, t0 + i * 62_500L)
            for (k in 0 until 320) out[i + k] = chunk[k].toDouble()
            i += 320
        }
        return out
    }

    /** مرجع با نگاشت قابل تغییر: اول تخمینی و [bias] نمونه جلوتر از واقع، بعد دقیق */
    private class SwitchRef(val far: DoubleArray, val t0: Long) : EchoRefSource {
        var bias = 0L
        var precise = false
        override fun refIndexAt(nanos: Long): Long = (nanos - t0) / 62_500L + bias
        override fun read(index: Long, dst: DoubleArray, n: Int) { for (i in 0 until n) { val k = index + i; dst[i] = if (k >= 0 && k < far.size) far[k.toInt()] else 0.0 } }
        override val mappingPrecise: Boolean get() = precise
        override val mappingEpoch: Int get() = 1
    }

    // ─── ۱. مرجعِ پخش‌نشده بعد از توقف (۱۵:۱۵:۵۰ قفل غلط ۱۰۸٫۹ms روی PCMِ پخش‌نشده‌ی «یه لحظه…»)
    @Test fun referenceAfterStopIsSilentUntilPlaybackResumes() {
        val ref = PlaybackEchoRef()
        val ep = ref.newEpoch(16000)
        val pcm = DoubleArray(48000) { 1000.0 }   // ۳ ثانیه یک‌جا (مثل «یه لحظه…» در ۲.۲۵.۲)
        ref.append(ep, pcm, pcm.size, 1.0)
        ref.setPlaying(true)
        val t0 = 5_000_000_000L
        ref.timestamp(ep, 0, t0, true)
        // ۱ ثانیه پخش و بعد قطع (barge-in)
        ref.setPlaying(false, nowNanos = t0 + 1_000_000_000L)
        val dst = DoubleArray(256)
        ref.read(8000, dst, 256); assertTrue("played part stays", dst.all { it == 1000.0 })
        ref.read(20000, dst, 256); assertTrue("never-played part is silent", dst.all { it == 0.0 })
        // دوره‌ی تازه: بخش پخش‌نشده‌ی قبلی همچنان مرده، دوره‌ی تازه زنده
        val ep2 = ref.newEpoch(16000)
        ref.append(ep2, DoubleArray(1600) { 500.0 }, 1600, 1.0); ref.setPlaying(true)
        ref.read(20000, dst, 256); assertTrue(dst.all { it == 0.0 })
        ref.read(48000, dst, 256); assertTrue("new epoch audible", dst.all { it == 500.0 })
        // مکث و ادامه‌ی همان دوره (آهنگ): بعد از ادامه، باقی بافر دوباره مرجع است
        val m = PlaybackEchoRef(); val e = m.newEpoch(16000)
        m.append(e, DoubleArray(32000) { 700.0 }, 32000, 1.0); m.setPlaying(true); m.timestamp(e, 0, t0, true)
        m.setPlaying(false, nowNanos = t0 + 500_000_000L)
        m.read(16000, dst, 256); assertTrue(dst.all { it == 0.0 })
        m.setPlaying(true)
        m.read(16000, dst, 256); assertTrue(dst.all { it == 700.0 })
    }

    // ─── ۲. سوگیری نگاشت تخمینی یاد گرفته می‌شود (track=false → true وسط هر جمله‌ی Live)
    @Test fun looseMappingBiasIsLearnedFromFirstPreciseStamp() {
        val ref = PlaybackEchoRef()
        val rate = 24000
        val t0 = 10_000_000_000L
        // دوره ۱: موقعیت پخش ۲۴۰۰ فریم (۱۰۰ms) جلوتر از صدای واقعی
        val e1 = ref.newEpoch(rate)
        ref.timestamp(e1, 2400, t0, false)
        val t1 = t0 + 200_000_000L
        ref.timestamp(e1, 4800, t1, true)          // دقیق: در t1 فریم ۴۸۰۰ پخش می‌شود (تخمینی می‌گفت ۷۲۰۰)
        assertEquals(2400L, ref.looseBiasFrames)
        // دوره ۲: نگاشت تخمینی حالا با نگاشت دقیق یکی است
        val e2 = ref.newEpoch(rate)
        val t2 = t0 + 5_000_000_000L
        ref.timestamp(e2, 2400, t2, false)
        val looseIdx = ref.refIndexAt(t2 + 100_000_000L)
        ref.timestamp(e2, 2400, t2 + 100_000_000L, true)  // واقعی: ۱۰۰ms بعد فریم ۲۴۰۰
        val preciseIdx = ref.refIndexAt(t2 + 100_000_000L)
        assertTrue("loose $looseIdx vs precise $preciseIdx", kotlin.math.abs(looseIdx - preciseIdx) <= 16)
    }

    @Test fun mappingJumpPolicy() {
        assertTrue(ResyncPolicy.isMappingJump(sameEpoch = true, wasPrecise = false, isPrecise = true))
        assertTrue(ResyncPolicy.isMappingJump(sameEpoch = true, wasPrecise = false, isPrecise = false))
        assertFalse("underrun with precise stamps = real jump", ResyncPolicy.isMappingJump(sameEpoch = true, wasPrecise = true, isPrecise = true))
        assertFalse("new AudioTrack = real jump", ResyncPolicy.isMappingJump(sameEpoch = false, wasPrecise = false, isPrecise = true))
    }

    // ─── ۳. پرش نگاشت فیلتر را پاک نمی‌کند (resyncs=2–3، transfers=0، ERLE=۰ در ۲.۲۵.۲)
    @Test fun mappingJumpKeepsTheLearnedFilter() {
        val n = fs * 6
        val far = talker(n, 210.0, 9000.0, 1)
        val echo = room(far, 900)
        val rnd = Random(3)
        val mic = DoubleArray(n) { echo[it] + rnd.nextGaussian() * 30 }
        val t0 = 1_000_000_000L
        val ref = SwitchRef(far, t0).apply { bias = 400 }
        val s = AecStream(ref, suppress = false)
        val out = runStream(s, mic, t0) { i -> if (i >= 4 * fs) { ref.bias = 0; ref.precise = true } }
        val before = erle(mic, out, 3.0, 4.0)
        val after = erle(mic, out, 4.0, 4.4)
        // همان ۰٫۴ ثانیه با فیلتر از صفر (کاری که ۲.۲۵.۲ با aec.reset() می‌کرد)
        val cold = AecStream(SwitchRef(far, t0).apply { precise = true }, suppress = false)
        val tail = mic.copyOfRange(4 * fs, n)
        val coldOut = runStream(cold, tail, t0 + 4L * fs * 62_500L)
        val coldErle = erle(tail, coldOut, 0.0, 0.4)
        assertTrue("ERLE before the jump $before dB", before > 8.0)
        assertTrue("ERLE right after the jump $after dB vs cold restart $coldErle dB (before $before)", after > 6.0 && after > coldErle + 3.0)
        assertTrue(s.mappingShifts >= 1)
    }

    // ─── ۴. تأخیرِ غلطِ حافظه رد می‌شود و دوباره ذخیره نمی‌شود («delay 108.9ms from the last capture», ERLE=0.0dB × ۱۰)
    @Test fun wrongWarmDelayIsDroppedAndNotSavedAgain() {
        AecMemory.clear()
        AecMemory.put("t:tts", AecMemory.State(filter = null, correction = 1742, coupling = null, erleDb = 0.0, at = System.currentTimeMillis()))
        val n = fs * 3
        val far = talker(n, 210.0, 9000.0, 1)
        val echo = room(far, 900)
        val rnd = Random(4)
        val mic = DoubleArray(n) { echo[it] + rnd.nextGaussian() * 30 }
        val t0 = 1_000_000_000L
        val s = AecStream(SwitchRef(far, t0).apply { precise = true }, memKey = "t:tts", suppress = false)
        assertEquals(1742, s.correction)
        val out = runStream(s, mic, t0)
        assertTrue("dropped=${s.warmDelayDrops} locks=${s.delayLocks} corr=${s.correction}", s.correction != 1742)
        assertTrue("ERLE at the end ${erle(mic, out, 2.0, 3.0)} dB", erle(mic, out, 2.0, 3.0) > 6.0)
        s.save()
        assertNotEquals(1742, AecMemory.get("t:tts")?.correction)
        AecMemory.clear()
    }

    @Test fun correctionIsKeptOnlyWhenItWorked() {
        assertEquals(500, AecMemory.keepCorrection(500, 6.0, false, 100, false, 0))
        assertEquals(500, AecMemory.keepCorrection(500, 1.0, true, 100, false, 0))
        assertEquals(0, AecMemory.keepCorrection(1742, 0.0, false, 100, false, 1742))
        assertEquals(0, AecMemory.keepCorrection(0, 0.5, false, 100, true, 1742))
        // پژواک کم دیده شد: همان قبلی
        assertEquals(300, AecMemory.keepCorrection(800, 0.2, false, 10, false, 300))
    }

    // ─── ۵. ضبط قطع وسط حرف بریده نمی‌شود (voiced=1320ms در ۱۱۸۰ms)
    @Test fun interruptCaptureWaitsForSilenceNotOnlyForVoskWords() {
        val e = InterruptEnd(true)
        var ms = 0
        // دو کلمه تا ۴۸۰ms، بعد حرف (بی کلمه‌ی تازه‌ی Vosk) ادامه دارد تا ۱۶۰۰ms؛ ۲.۲۵.۲ در ۱۱۸۰ms می‌برید
        while (!e.feed(20, false, voiced = ms < 1600)) { ms += 20; if (ms == 480) e.words(2) }
        assertTrue("ended at ${e.ms}: ${e.reason}", e.ms >= 1600 + InterruptEnd.QUIET_MS - 20)
        assertTrue(e.reason.startsWith("700ms after the last vosk word"))
        // انرژی هرگز سکوت نمی‌شود (موزیک): سقف بی کلمه‌ی تازه
        val m = InterruptEnd(true)
        var k = 0
        while (!m.feed(20, false, voiced = true)) { k += 20; if (k == 400) m.words(1) }
        assertEquals(400 + InterruptEnd.WORD_IDLE_MAX_MS, m.ms)
    }

    // ─── ۶. پژواک خودِ ولورا که رونویسی شد
    @Test fun selfEchoTranscriptIsRecognised() {
        // ۲.۳۲.۹: «یه لحظه، دارم فکر می‌کنم…» دیگر گفته نمی‌شود (WaitSpeech)؛ قانون پژواک با همان جمله‌ی قدیمی سنجیده می‌شود
        val ack = "یه لَحظه، دارَم فِکر می‌کُنَم…"
        assertTrue(SelfEcho.isEcho("یه لحظه دارم فکر می‌کنم", ack))
        assertTrue(SelfEcho.isEcho("یه لحظه، دارم فکر میکنم.", ack))
        assertFalse("user really says wait", SelfEcho.isEcho("یه لحظه", ack))
        assertFalse(SelfEcho.isEcho("نه صبر کن به مامان زنگ بزن", ack))
        assertFalse(SelfEcho.isEcho("یه لحظه دارم فکر می‌کنم", ""))
        assertTrue(SelfEcho.isEcho("آهنگ رو از یوتیوب موزیک پخش کنم", "«شادمهر» روی گوشیت نیست؛ آهنگ رو از یوتیوب موزیک پخش کنم یا اسپاتیفای؟"))
    }

    // ─── ۷. پایان جمله‌ی خود ولورا «پخش اپ دیگر» نیست (۱۵:۰۲:۰۳)، و منبع تقریباً بی‌صدا رها می‌شود
    @Test fun ownSpeechTailIsNotOtherPlaybackAndNearSilentSourceIsLeft() {
        val now = 100_000L
        assertTrue(OtherPlayback.ownSpeakingNow(false, now - 34, now))
        assertFalse(OtherPlayback.ownSpeakingNow(false, now - 5000, now))
        assertTrue(OtherPlayback.ownSpeakingNow(true, 0, now))
        assertFalse(OtherPlayback.ownSpeakingNow(false, 0, now))
        val d = LowSignalDetector()
        var v = LowSignalDetector.Verdict.PENDING
        repeat(25) { v = d.feed(if (it % 5 == 0) 20.0 else 5.0, 20) }
        assertEquals(LowSignalDetector.Verdict.LOW, v)
    }

    // ─── ۸. مسیر سریع گزارش «دارم آهنگ رو پیدا می‌کنم» ندارد
    @Test fun quickPathIsNotNarrated() {
        assertFalse(WorkNarrator.narrateStep(quick = true))
        assertTrue(WorkNarrator.narrateStep(quick = false))
    }

    // ─── ۹. اسم دلخواه با املای هم‌آوا («name not in 7 guesses»)
    @Test fun customWakeNameAcceptsHomophoneSpellingOnly() {
        assertTrue(WakeMatcher.spot(listOf("صارا هستی" to 100.0), "سارا", 60))
        assertTrue(WakeMatcher.spot(listOf("ثا را سلام" to 100.0), "سارا", 60))
        assertTrue(WakeMatcher.spot(listOf("طاها آهنگ بذار" to 1.0), "تاها", 60))
        assertFalse(WakeMatcher.spot(listOf("ساره هستی" to 100.0), "سارا", 100))
        assertFalse(WakeMatcher.spot(listOf("صاراها اومدن" to 100.0), "سارا", 100))
        assertFalse(WakeMatcher.spot(listOf("کیان آهنگ بذار" to 1.0), "کیانا", 100))
        assertTrue(WakeMatcher.hasWordsAfterWake(listOf("صارا هستی" to 1.0), "سارا"))
        assertEquals("هستی", WakeMatcher.textAfterWake("صارا هستی", "سارا"))
        assertTrue(WakeMatcher.describeScore(listOf("ساره هستی" to 100.0), "سارا").contains("closest word distance 1"))
        assertTrue(WakeMatcher.describeScore(listOf("صارا" to 100.0), "سارا").startsWith("name in guess #1"))
    }

    // ─── ۱۰. «سارا 85 زنگ بزن» (Gemini) / «سارا به یاسین زنگ بزن» (Vosk)
    @Test fun digitCalleeIsReplacedByTheNameVoskHeard() {
        val old = WakeName.phrase
        try {
            WakeName.phrase = "سارا"
            assertEquals("سارا به یاسین زنگ بزن", SttScript.digitCallee("سارا 85 زنگ بزن.", "سارا به یاسین زنگ بزن"))
            assertEquals("سارا به یاسین زنگ بزن", SttScript.digitCallee("به ۸۵ زنگ بزن", "سارا به یاسین زنگ بزن"))
            assertNull("real phone number stays", SttScript.digitCallee("به 09121234567 زنگ بزن", "به یاسین زنگ بزن"))
            assertNull(SttScript.digitCallee("به یاسین زنگ بزن", "به یاسین زنگ بزن"))
            assertNull("no alternative", SttScript.digitCallee("سارا 85 زنگ بزن.", ""))
        } finally { WakeName.phrase = old }
    }

    @Test fun modelTimeoutIsShorter() {
        assertEquals(12L, ModelQuota.TIMEOUT_S)
    }
}
