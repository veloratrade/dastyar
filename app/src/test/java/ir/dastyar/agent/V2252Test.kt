package ir.dastyar.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.tanh

/** ۲.۲۵.۲: لاگ دستگاه ۲.۲۵.۱ (SM-A266B): AEC/barge-in، تصمیم وسط کار، تأخیر، پیش‌صدای بیدارباش، آهنگ، سقف ضبط قطع. */
class V2252Test {
    private val fs = 16000

    // ─── سیگنال‌های مصنوعی: صدای ولورا (زن، ~۲۱۰ هرتز) از بلندگوی کوچک (بی‌بم، غیرخطی) و صدای کاربر (مرد، ~۱۱۵ هرتز)
    private fun talker(n: Int, f0base: Double, amp: Double, seed: Long, spans: List<Pair<Double, Double>>? = null, tilt: Double = 0.0): DoubleArray {
        val rnd = Random(seed); val out = DoubleArray(n); var p = 0.0; var form = 0.0
        for (t in 0 until n) {
            val ts = t.toDouble() / fs
            if (spans != null && spans.none { ts >= it.first && ts < it.second }) continue
            if (spans == null && (ts % 2.2) > 1.9) continue
            val syl = ts % 0.24
            if (syl > 0.19) continue
            if (t % 3840 == 0) form = rnd.nextDouble()
            val f0 = f0base * (1 + 0.08 * sin(2 * PI * 2.5 * ts))
            p += 2 * PI * f0 / fs
            var v = 0.0
            val f1 = 500 + 400 * form; val f2 = 1500 + 800 * form
            for (h in 1..30) {
                val fh = h * f0; if (fh > 7000) break
                val g = exp(-((fh - f1) * (fh - f1)) / (2 * 150.0 * 150)) + 0.6 * exp(-((fh - f2) * (fh - f2)) / (2 * 250.0 * 250)) + 0.05 + tilt / h
                v += sin(h * p) * g
            }
            out[t] = (v + 0.05 * rnd.nextGaussian()) * amp * sin(PI * syl / 0.19)
        }
        return out
    }

    private fun hp(x: DoubleArray, fc: Double): DoubleArray {
        val rc = 1 / (2 * PI * fc); val dt = 1.0 / fs; val a = rc / (rc + dt); val y = DoubleArray(x.size)
        for (i in 1 until x.size) y[i] = a * (y[i - 1] + x[i] - x[i - 1]); return y
    }

    /** بلندگوی گوشی: بالاگذر ۴ مرتبه‌ای ۴۰۰ هرتز + اشباع نرم */
    private fun phoneSpeaker(x: DoubleArray, drive: Double = 0.8): DoubleArray =
        hp(hp(hp(hp(x, 400.0), 400.0), 400.0), 400.0).map { 30000 * tanh(it * drive / 30000) }.toDoubleArray()

    private fun room(x: DoubleArray, delay: Int, gain: Double = 1.3, seed: Long = 7): DoubleArray {
        val rnd = Random(seed); val len = delay + 2400; val ir = DoubleArray(len)
        for (i in delay until len) ir[i] = rnd.nextGaussian() * exp(-(i - delay) / 400.0) * 0.25
        ir[delay] = 0.9
        val y = DoubleArray(x.size)
        for (t in x.indices) { var s = 0.0; val m = minOf(t, len - 1); for (i in delay..m) s += ir[i] * x[t - i]; y[t] = s * gain }
        return y
    }

    private class FakeRef(val far: DoubleArray, val t0: Long) : EchoRefSource {
        override fun refIndexAt(nanos: Long): Long = (nanos - t0) / 62_500L
        override fun read(index: Long, dst: DoubleArray, n: Int) { for (i in 0 until n) { val k = index + i; dst[i] = if (k >= 0 && k < far.size) far[k.toInt()] else 0.0 } }
    }

    private fun runStream(s: AecStream, mic: DoubleArray, t0: Long, onChunk: (Int) -> Unit = {}): DoubleArray {
        val out = DoubleArray(mic.size); val chunk = ShortArray(320)
        var i = 0
        while (i + 320 <= mic.size) {
            for (k in 0 until 320) chunk[k] = mic[i + k].coerceIn(-32768.0, 32767.0).toInt().toShort()
            s.process(chunk, 320, t0 + i * 62_500L)
            for (k in 0 until 320) out[i + k] = chunk[k].toDouble()
            onChunk(i); i += 320
        }
        return out
    }

    private fun erle(mic: DoubleArray, out: DoubleArray, a: Double, b: Double): Double {
        var me = 0.0; var oe = 0.0
        for (t in (a * fs).toInt() until (b * fs).toInt()) { me += mic[t] * mic[t]; oe += out[t + 512] * out[t + 512] }
        return 10 * log10(me / (oe + 1))
    }

    // ─── GeigelDtd
    @Test fun geigelFlagsNearEndAboveCoupledReference() {
        val d = GeigelDtd()
        repeat(60) { assertFalse(d.feed(3000.0, 10000.0)) }   // فقط پژواک: جفت‌شدگی ۰٫۳
        assertEquals(0.3, d.coupling(), 1e-9)
        assertTrue("user speech louder than the echo path allows", d.feed(9000.0, 10000.0))
        // مهلت: چند بلوک بعد هنوز هم‌صحبتی
        assertTrue(d.feed(3000.0, 10000.0))
        repeat(12) { d.feed(3000.0, 10000.0) }
        assertFalse(d.dt)
        // مرجع خاموش: هم‌صحبتی معنی ندارد
        assertFalse(d.feed(9000.0, 10.0))
    }

    // ─── DelayLock
    @Test fun delayLockIgnoresJitterAndNeedsAgreement() {
        val l = DelayLock()
        assertNull(l.feed(100))          // کمتر از ۲۰ میلی‌ثانیه: نادیده
        assertNull(l.feed(1200))         // یک تخمین تنها کافی نیست
        assertNull(l.feed(400))          // ناهمخوان
        assertNull(l.feed(1210))
        assertTrue(kotlin.math.abs((l.feed(1220) ?: -1) - 1215) <= 20)   // دو تخمین هم‌خوان آخر
        // بعد از قفل، جابه‌جایی تازه سه تخمین هم‌خوان می‌خواهد (لاگ: ۳۶ → ۱۱۲ → ۵۴ میلی‌ثانیه)
        assertNull(l.feed(900)); assertNull(l.feed(905))
        assertNotNull(l.feed(910))
        assertEquals(2, l.changes)
    }

    // ─── BlockAec: جابه‌جایی فیلتر به‌جای پاک کردن
    @Test fun shiftedFilterKeepsCancellingAfterRealignment() {
        val n = fs * 6
        val rnd = Random(4)
        val far = DoubleArray(n) { rnd.nextGaussian() * 3000 }
        val echo = room(far, 700, gain = 0.8)
        val aec = BlockAec(256, 16)
        val b = 256
        val mb = DoubleArray(b); val rb = DoubleArray(b); val ob = DoubleArray(b)
        fun run(from: Int, to: Int, refShift: Int, skip: Int = 4): Double {
            var me = 0.0; var oe = 0.0; var i = from
            while (i + b <= to) {
                for (k in 0 until b) { mb[k] = echo[i + k]; val j = i + k - refShift; rb[k] = if (j >= 0) far[j] else 0.0 }
                aec.process(mb, rb, ob)
                if (i > from + skip * b) for (k in 0 until b) { me += mb[k] * mb[k]; oe += ob[k] * ob[k] }
                i += b
            }
            return 10 * log10(me / (oe + 1))
        }
        val before = run(0, 3 * fs, 0)
        assertTrue("ERLE before the shift = $before dB", before > 10.0)
        // مرجع حالا ۵۱۲ نمونه (۲ بلوک) قدیمی‌تر داده می‌شود: پژواک ۲ بخش زودتر در فیلتر است
        aec.shiftPartitions(2)
        val after = run(3 * fs, 3 * fs + 40 * b, 512, skip = 16)
        assertTrue("ERLE right after the shift = $after dB (before $before)", after > before - 4.0)
        // جابه‌جایی دقیق کمتر از یک بلوک (اصلاح تأخیر GCC معمولاً مضرب ۲۵۶ نیست). بی جابه‌جایی همین‌جا ~۰ dB می‌شد.
        // مرجع ۳۰۰ نمونه تازه‌تر: پژواک ۳۰۰ نمونه دیرتر در فیلتر
        aec.shiftSamples(-300)
        val exact = run(3 * fs + 40 * b, 3 * fs + 80 * b, 212, skip = 16)
        assertTrue("ERLE after an exact 300-sample shift = $exact dB", exact > before - 4.0)
    }

    // ─── AecStream: شروع گرم + هم‌صحبتی
    @Test fun warmStartConvergesFasterInTheNextShortCapture() {
        AecMemory.clear()
        val n = fs * 3
        val far = talker(n, 210.0, 9000.0, 1)
        val echo = room(phoneSpeaker(far), 900)
        val rnd = Random(3)
        val mic = DoubleArray(n) { echo[it] + rnd.nextGaussian() * 40 }
        val t0 = 1_000_000_000L
        val cold = AecStream(FakeRef(far, t0), memKey = "test:tts")
        val o1 = runStream(cold, mic, t0)
        val coldEarly = erle(mic, o1, 0.2, 0.8)
        cold.save()
        assertNotNull("far=${cold.farBlocks} erle=${cold.erleDb} dt=${cold.aec.frozenBlocks}", AecMemory.get("test:tts"))
        val warm = AecStream(FakeRef(far, t0), memKey = "test:tts")
        assertTrue("cold erle=${cold.erleDb} early=$coldEarly", warm.warm)
        val o2 = runStream(warm, mic, t0)
        val warmEarly = erle(mic, o2, 0.2, 0.8)
        assertTrue("warm $warmEarly dB vs cold $coldEarly dB in the first 0.8 s", warmEarly > coldEarly + 5.0)
        AecMemory.clear()
    }

    @Test fun doubleTalkFreezesAdaptation() {
        val n = fs * 5
        val far = talker(n, 210.0, 9000.0, 1)
        val echo = room(phoneSpeaker(far), 600)
        val near = talker(n, 115.0, 9000.0, 9, listOf(3.0 to 4.0), tilt = 0.5)
        val mic = DoubleArray(n) { echo[it] + near[it] }
        val t0 = 1_000_000_000L
        val s = AecStream(FakeRef(far, t0))
        runStream(s, mic, t0)
        assertTrue("frozen ${s.aec.frozenBlocks}", s.aec.frozenBlocks > 10)
    }

    // ─── NearEndDetector: صدای کاربر بالای پژواکِ غیرخطی
    @Test fun nearEndDetectorFindsUserOverNonlinearEcho() {
        val n = fs * 4
        val far = talker(n, 210.0, 9000.0, 1)
        val echo = room(phoneSpeaker(far), 512)
        val near = talker(n, 115.0, 6000.0, 9, listOf(2.6 to 3.6), tilt = 0.5)
        val rnd = Random(3)
        val mic = DoubleArray(n) { (echo[it] + near[it] + rnd.nextGaussian() * 60).coerceIn(-32768.0, 32767.0) }
        val det = NearEndDetector(256)
        val mb = DoubleArray(256); val rb = DoubleArray(256)
        var hit = 0; var nearTot = 0; var fp = 0; var echoTot = 0
        var i = 0
        while (i + 256 <= n) {
            System.arraycopy(mic, i, mb, 0, 256)
            for (k in 0 until 256) rb[k] = far[i + k]   // مرجع ۲ بلوک پیش از رسیدن پژواکش
            det.process(mb, rb, 2)
            val isNear = (0 until 256).sumOf { near[i + it] * near[i + it] } / 256 > 1e6
            if (isNear) { nearTot++; if (det.near) hit++ } else if (det.refActive) { echoTot++; if (det.near) fp++ }
            i += 256
        }
        assertTrue("detected $hit/$nearTot", hit >= nearTot * 0.5)
        assertTrue("false $fp/$echoTot", fp <= echoTot * 0.15)
        assertNotNull(det.couplingSnapshot())
    }

    // ─── BargeVad: حالت ویژگی وقتی ERLE کم است
    @Test fun lowErleUsesFeaturesAndConfirmsUserOverEcho() {
        val vad = BargeVad(minAbs = 350.0)
        // کالیبراسیون و یادگیری: پژواک بلند بی‌حرف (ته‌مانده = خام، ERLE ≈ ۰)
        repeat(40) { vad.feed(BargeVad.Frame(9000.0, 9000.0, 10000.0, 0.15, true, 0.2, false)) }
        // آستانه‌ی انرژی بالاست (لاگ: thr ۵۰۰۰-۱۰۰۰۰) ولی ویژگی‌ها صدای کاربر را می‌بینند
        assertTrue(vad.threshold(10000.0) > 5000.0)
        var ev = BargeVad.Event.NONE
        for (k in 0 until 10) { ev = vad.feed(BargeVad.Frame(6000.0, 9000.0, 10000.0, 0.12, true, 0.2, true)); if (ev == BargeVad.Event.CONFIRMED) break }
        assertEquals(BargeVad.Event.CONFIRMED, ev)
        assertEquals(BargeVad.Mode.FEATURE, vad.lastMode)
    }

    @Test fun lowErleEchoOnlyNeverConfirmsEvenWhenLoud() {
        val vad = BargeVad(minAbs = 350.0)
        repeat(40) { vad.feed(BargeVad.Frame(9000.0, 9000.0, 10000.0, 0.15, true, -1.0, false)) }
        repeat(100) { assertTrue(vad.feed(BargeVad.Frame(15000.0, 15000.0, 10000.0, 0.2, true, -1.0, false)) != BargeVad.Event.CONFIRMED) }
        assertEquals("feature", vad.lastReject)
    }

    @Test fun goodErleKeepsEnergyModeAndUnknownFeatureFallsBack() {
        val vad = BargeVad(minAbs = 350.0)
        val f = BargeVad.Frame(500.0, 5000.0, 10000.0, 0.15, true, 12.0, true)
        assertEquals(BargeVad.Mode.ENERGY, vad.modeFor(f))
        assertEquals(BargeVad.Mode.ENERGY, vad.modeFor(f.copy(erleDb = 1.0, nearEnd = null)))
        assertEquals(BargeVad.Mode.FEATURE, vad.modeFor(f.copy(erleDb = 1.0)))
        assertEquals(BargeVad.Mode.FEATURE, vad.modeFor(f.copy(erleDb = Double.NaN)))
        // بی مرجع (ref=-1): همان قاعده‌ی انرژی
        assertEquals(BargeVad.Mode.ENERGY, vad.modeFor(f.copy(ref = -1.0, erleDb = 0.0)))
    }

    // ─── AecArbiter
    @Test fun arbiterMeasuresBothThenPicksTheBetterErle() {
        val a = AecArbiter()
        assertEquals(AecArbiter.Mode.OWN, a.choose(true, false))
        assertEquals(AecArbiter.Mode.OWN, a.choose(false, true))
        assertEquals(AecArbiter.Mode.OWN, a.choose(true, true))
        // ضبط کوتاه حساب نمی‌شود
        assertTrue(a.report(AecArbiter.Mode.OWN, 0.6, 0.5, 10).isNaN())
        a.report(AecArbiter.Mode.OWN, 0.6, 0.5, 100); a.report(AecArbiter.Mode.OWN, 0.6, 0.0, 100)
        assertEquals(AecArbiter.Mode.PLATFORM, a.choose(true, true))
        // AEC گوشی جفت‌شدگی ورودی را ۴ برابر کم کرد (۱۲ dB) و NLMS ۱ dB دیگر
        assertEquals(13.0, a.report(AecArbiter.Mode.PLATFORM, 0.15, 1.0, 100), 0.1)
        a.report(AecArbiter.Mode.PLATFORM, 0.15, 1.0, 100)
        assertEquals(AecArbiter.Mode.PLATFORM, a.choose(true, true))
        // برتری کمتر از ۳ dB: NLMS خودمان
        val b = AecArbiter()
        b.report(AecArbiter.Mode.OWN, 0.6, 2.0, 100); b.report(AecArbiter.Mode.OWN, 0.6, 2.0, 100)
        b.report(AecArbiter.Mode.PLATFORM, 0.5, 1.0, 100); b.report(AecArbiter.Mode.PLATFORM, 0.5, 1.0, 100)
        assertEquals(AecArbiter.Mode.OWN, b.choose(true, true))
    }

    // ─── InterruptEnd (لاگ: interrupt routed as next turn (21860ms voiced))
    @Test fun interruptCaptureEndsAfterLastVoskWordOrCap() {
        val e = InterruptEnd(true)
        var ms = 0; var done = false
        while (!done) { ms += 20; if (ms in 200..1500) e.words(ms / 400); done = e.feed(20, false) }
        assertTrue("ended at ${e.ms}ms: ${e.reason}", e.ms in 1880..1920)   // آخرین کلمه‌ی تازه در ۱۲۰۰
        // موزیک بعد از قطع (انرژی هرگز سکوت نمی‌شود) بی کلمه: ۳ ثانیه
        val m = InterruptEnd(true); while (!m.feed(20, false)) {}
        assertEquals(InterruptEnd.NO_WORDS_MS, m.ms)
        // کلمه‌ها پشت‌سرهم: سقف ۸ ثانیه
        val c = InterruptEnd(true); var k = 0; while (!c.feed(20, false)) { c.words(++k) }
        assertEquals(8000, c.ms)
        // بی Vosk: پایان انرژیِ قبلی + سقف
        val v = InterruptEnd(false); var t = 0; while (!v.feed(20, t >= 1000)) { t += 20 }
        assertEquals("silence", v.reason)
        val w = InterruptEnd(false); while (!w.feed(20, false)) {}
        assertEquals(8000, w.ms)
    }

    @Test fun duringTaskNoiseWithoutVoskWordsIsIgnored() {
        assertTrue(DuringTaskGate.isNoise(0))
        assertFalse(DuringTaskGate.isNoise(2))
        assertFalse(DuringTaskGate.isNoise(-1))   // Vosk در دسترس نبود: مثل قبل
    }

    // ─── تصمیم محلی وسط کار و سقف مدل
    @Test fun obviousDuringTaskDecisionsAreLocalAndModelIsCapped() = runBlocking {
        assertTrue(TaskInterrupt.LLM_TIMEOUT_MS <= 1200L)
        val noLlm: suspend (String) -> String? = { throw AssertionError("should be local") }
        // کار جاری فقط «هستی؟» بود (لاگ: MODIFY با مدل در ۲۳۰۷ میلی‌ثانیه)
        val v = TaskInterrupt.decide("آهنگ متی نو رو پخش کن", "هستی؟", emptyList(), llm = noLlm)
        assertEquals(TaskInterrupt.Decision.MODIFY, v.decision); assertEquals("local", v.source)
        // آهنگ دیگر به‌جای آهنگ جاری
        val s = TaskInterrupt.decide("آهنگ ابی رو بذار", "آهنگ شادمهر رو پخش کن", emptyList(), llm = noLlm)
        assertEquals(TaskInterrupt.Decision.MODIFY, s.decision)
        // اصلاح و نفی همچنان با مدل
        assertNull(TaskInterrupt.localDecide("نه، اون یکی آهنگ", "آهنگ شادمهر رو پخش کن"))
        assertNull(TaskInterrupt.localDecide("نه اصلا نمی‌خوام دیگه آهنگ بذاری", "آهنگ شادمهر رو پخش کن"))
        assertNull(TaskInterrupt.localDecide("پیامامو بخون", "آهنگ شادمهر رو پخش کن"))
        // مدل کند: تصمیم پیش‌فرض صف، نه انتظار
        val t0 = System.currentTimeMillis()
        val slow = TaskInterrupt.decide("پیامامو بخون", "آهنگ شادمهر رو پخش کن", emptyList()) { kotlinx.coroutines.delay(5000); "{\"action\":\"modify\"}" }
        assertEquals(TaskInterrupt.Decision.ENQUEUE, slow.decision)
        assertTrue(System.currentTimeMillis() - t0 < 2500)
    }

    // ─── جواب محلی حضور/سلام
    @Test fun presenceAndGreetingAreAnsweredLocally() {
        for (t in listOf("هستی؟", "هستی", "ولورا هستی؟", "اونجایی؟", "هستی یا نه؟")) assertEquals(t, "بله، اینجام. بگو.", LocalFacts.presence(t)?.first)
        for (t in listOf("صدامو داری؟", "صدامو میشنوی؟", "صدام میاد؟")) assertEquals(t, "آره، صداتو دارم. بگو.", LocalFacts.presence(t)?.first)
        assertEquals("سلام! بگو چی کار کنم.", LocalFacts.presence("سلام")?.first)
        assertEquals("سلام، ممنون! بگو چی کار کنم.", LocalFacts.presence("سلام خوبی؟")?.first)
        assertEquals("بله، اینجام. بگو.", LocalFacts.presence("سلام، هستی؟")?.first)
        for (t in listOf("سلام به مامان زنگ بزن", "ساعت چنده", "هستی رو پیدا کن", "آهنگ هستی رو بذار", "")) assertNull(t, LocalFacts.presence(t))
        // تست قبلی: «سلام» در LocalFacts.kind نیست (کار جدا)
        assertNull(LocalFacts.kind("سلام"))
    }

    // ─── پیش‌صدای بیدارباش با زمان کلمه‌های Vosk
    @Test fun wakePreRollStartsJustBeforeTheName() {
        val json = """{"alternatives":[{"confidence":120.0,"result":[{"start":101.20,"end":101.55,"word":"خب"},{"start":102.90,"end":103.35,"word":"سارا"},{"start":103.40,"end":103.90,"word":"هستی"}],"text":"خب سارا هستی"},{"confidence":100.0,"text":"خب سارا"}]}"""
        assertEquals(102.90, WakeLead.nameStartSec(json, "سارا")!!, 1e-9)
        assertNull(WakeLead.nameStartSec("""{"text":"سارا هستی"}""", "سارا"))
        assertNull(WakeLead.nameStartSec(json, "مریم"))
        // ولورا که Vosk دو تکه نوشت
        val v = """{"result":[{"start":5.0,"end":5.2,"word":"ول"},{"start":5.2,"end":5.6,"word":"ورا"}],"text":"ول ورا"}"""
        assertEquals(5.0, WakeLead.nameStartSec(v, "ولورا") ?: -1.0, 1e-9)
        // اسم ۱٫۲ ثانیه پیش از پایان قاب فعلی → ۱٫۵ ثانیه (۱۵ قاب)، نه ۲۲ قاب (۲۲۰۰ میلی‌ثانیه)
        val fed = (104.10 * 16000).toLong()
        assertEquals(15, WakeLead.keepFromName((102.90 * 16000).toLong(), fed, 51, 22))
        // فقط کوتاه‌تر می‌شود
        assertEquals(10, WakeLead.keepFromName((102.90 * 16000).toLong(), fed, 51, 10))
        // ساعت‌ها نمی‌خوانند (اسم بعد از «الان» یا دورتر از بافر)
        assertNull(WakeLead.keepFromName(fed + 100, fed, 51, 22))
        assertNull(WakeLead.keepFromName(0, fed, 51, 22))
        // کمینه
        assertEquals(WakeLead.MIN_NAME_FRAMES, WakeLead.keepFromName(fed - 1600, fed, 51, 22))
    }

    // ─── آهنگ: اسم خواننده و سؤال محلی
    @Test fun artistNamesAreJoinedAndGetLatinVariant() {
        assertEquals("شادمهر", ArtistNames.normalize("شاد مهر"))
        assertEquals("آهنگ شادمهر", ArtistNames.normalize("آهنگ شاد مهر"))
        assertEquals("شادمهر", ArtistNames.normalize("شادمهر"))
        assertEquals("بنیامین", ArtistNames.normalize("بنی امین"))
        assertEquals("متی نو", ArtistNames.normalize("متی نو"))
        assertTrue(ArtistNames.variants("شاد مهر").containsAll(listOf("شادمهر", "Shadmehr")))
        assertEquals(listOf("متی نو"), ArtistNames.variants("متی نو"))
    }

    @Test fun songNotFoundAsksOneShortQuestionAndReadsTheAnswer() {
        val r = "NOT_FOUND: آهنگ «شادمهر» روی خود گوشی پیدا نشد. یوتیوب/اسپاتیفای را خودسرانه باز نکن؛ ..."
        assertTrue(SongOffer.isLocalNotFound("play_media", r))
        assertFalse(SongOffer.isLocalNotFound("open_app", r))
        assertFalse(SongOffer.isLocalNotFound("play_media", "NOT_FOUND: پخش‌کننده‌ی موزیکی روی گوشی پیدا نشد"))
        assertEquals("شادمهر", SongOffer.queryOf(r))
        val apps = listOf("YouTube Music", "Spotify")
        val (q, sp) = SongOffer.question("شادمهر", apps)
        assertEquals("«شادمهر» روی گوشیت نیست؛ از YouTube Music پخشش کنم یا Spotify؟", q)
        assertTrue(sp.isNotBlank())
        assertTrue(SongOffer.question("شادمهر", emptyList()).first.contains("نصب نیست"))
        val o = SongOffer.Offer("شادمهر", apps, 0L)
        assertEquals(SongOffer.Answer.App("YouTube Music"), SongOffer.answer("آره", o))
        assertEquals(SongOffer.Answer.App("YouTube Music"), SongOffer.answer("از یوتیوب", o))
        assertEquals(SongOffer.Answer.App("Spotify"), SongOffer.answer("با اسپاتیفای", o))
        assertEquals(SongOffer.Answer.No, SongOffer.answer("نه", o))
        assertEquals(SongOffer.Answer.Unknown, SongOffer.answer("ساعت چنده", o))
    }
}
