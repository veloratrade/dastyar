package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

private typealias V8 = SpeakerVerify.Verdict
private typealias W8 = OwnerGate.Who

/**
 * ۲.۳۲.۸: رفع‌های لاگ گوشی ۲.۳۲.۷ (SM-A266B، ۱۹:۲۰–۱۹:۲۳) — همه جدولی (قانون × ورودی). docs/specs/device-2.32.7-fixes.md.
 */
class Policy2328Test {

    // ───────────── قانون ۱ (OwnerGate): ردیف‌های تازه + موارد لاگ
    private val acc = 0.45; private val rej = 0.33   // همان آستانه‌های صاحب گوشی در لاگ (accept=0.45 reject=0.33)

    private data class G(
        val name: String, val v: V8, val s: Double, val frames: Int, val expect: W8,
        val newSession: Boolean = true, val prev: W8? = null, val verified: Boolean = false, val retried: Boolean = false,
        val dirty: Boolean = false, val ownOnly: Boolean = false, val other: Boolean = false, val name0: Boolean = false,
        val mixed: Boolean = false, val duringTask: Boolean = false,
    )

    private fun run(g: G) = OwnerGate.decide(OwnerGate.Input(true, g.v, g.s, g.frames, acc, rej, newSession = g.newSession, sessionSpeaker = g.prev,
        contaminated = g.dirty, unreliableAudio = g.other, duringTask = g.duringTask, sessionVerified = g.verified, retried = g.retried,
        ownPlaybackOnly = g.ownOnly, wakeNameVerified = g.name0, mixedSpeakers = g.mixed))

    private val table = listOf(
        // لاگ ۱۹:۲۰:۴۵ «حسین بخیر»: ۳۴ قاب، 0.16، صدای آرام (−41 dBFS) — کوتاه و زیر مرز رد: یک بار «کامل‌تر بگو» (درست؛ تغییری نمی‌کند)
        G("A 19:20:45 short quiet first command", V8.UNSURE, 0.16, 34, W8.REPEAT),
        G("A 19:20:45 even after a verified wake name (below reject)", V8.UNSURE, 0.16, 34, W8.REPEAT, name0 = true),
        // لاگ ۱۹:۲۱:۲۹ «آهنگ بذار»: ۱۰۸ قاب تمیز، 0.14 — با رفع B نوبت پژواک دیگر «دوباره بگو» را مصرف نمی‌کند ⇒ REPEAT به‌جای IGNORE بی‌صدا
        G("A 19:21:29 clean 0.14 after B fix (not retried)", V8.REJECTED, 0.14, 108, W8.REPEAT, newSession = false, prev = W8.OWNER, verified = true),
        G("A 19:21:29 as in 2.32.7 (retry burnt by self-echo)", V8.REJECTED, 0.14, 108, W8.IGNORE, newSession = false, prev = W8.OWNER, verified = true, retried = true),
        // لاگ ۱۹:۲۲:۲۸ «سارا بزن آهنگ بعدی»: VERIFIED 0.50، ۱۴۹ قاب، پخش مکث بود ⇒ صدای تمیز ⇒ صاحب گوشی (حتی بعد از یک «دوباره بگو»)
        G("C 19:22:28 verified clean (player paused)", V8.VERIFIED, 0.50, 149, W8.OWNER, newSession = false, prev = W8.OWNER, verified = true, retried = true),
        G("C 19:22:28 as in 2.32.7 (session flag made it dirty)", V8.VERIFIED, 0.50, 149, W8.IGNORE, newSession = false, prev = W8.OWNER, verified = true, retried = true, other = true),
        // آهنگ خود ولورا در صدا: فقط «پذیرش» (کل صدا) قبول است؛ کمتر ⇒ همان DIRTY (هرگز رد بی‌صدا)
        G("own playback, whole clip verified", V8.VERIFIED, 0.50, 120, W8.OWNER, newSession = false, prev = W8.OWNER, verified = true, dirty = true, ownOnly = true),
        G("own playback, whole clip verified, new session", V8.VERIFIED, 0.47, 90, W8.OWNER, dirty = true, ownOnly = true),
        G("own playback, below accept", V8.UNSURE, 0.40, 120, W8.REPEAT, newSession = false, prev = W8.OWNER, verified = true, dirty = true, ownOnly = true),
        G("own playback, low score is never 'other voice'", V8.REJECTED, 0.05, 400, W8.REPEAT, newSession = false, prev = W8.OWNER, verified = true, dirty = true, ownOnly = true),
        G("own playback during task, below accept", V8.UNSURE, 0.40, 120, W8.IGNORE, newSession = false, prev = W8.OWNER, verified = true, dirty = true, ownOnly = true, duringTask = true),
        G("barge-in over Velora's voice verified ≠ own playback", V8.VERIFIED, 0.60, 150, W8.REPEAT, dirty = true),
        G("other app playback verified (no reference)", V8.VERIFIED, 0.60, 150, W8.REPEAT, other = true),
        G("own playback + other app", V8.VERIFIED, 0.60, 150, W8.REPEAT, dirty = true, ownOnly = true, other = true),
        // اسمِ تأییدشده‌ی همین بیدارباش (جدا سنجیده) ⇒ دستور کوتاهِ اول ≥ مرز رد پذیرفته؛ نامطمئنِ بلند هنوز نه
        G("short command after verified wake name", V8.UNSURE, 0.36, 45, W8.OWNER, name0 = true),
        G("short command after verified name, below reject", V8.UNSURE, 0.25, 45, W8.REPEAT, name0 = true),
        G("short command, name not verified", V8.UNSURE, 0.36, 45, W8.REPEAT),
        G("unsure long command after verified name stays unsure", V8.UNSURE, 0.40, 150, W8.REPEAT, name0 = true),
        G("clear other after verified name", V8.REJECTED, 0.10, 250, W8.IGNORE, name0 = true),
        G("verified name does not apply mid-session", V8.UNSURE, 0.36, 45, W8.REPEAT, newSession = false, prev = W8.OWNER, name0 = true),
        // صدای بلندِ «رد» که دو نیمه‌اش هم‌صدا نیستند (لاگ ۱۹:۲۲:۴۴: 0.30، ۴۷۵ قاب، ۸٫۵ ثانیه): نه بی‌صدا، یک بار «دوباره بگو»
        G("19:22:44 long reject, halves disagree", V8.REJECTED, 0.30, 475, W8.REPEAT, mixed = true),
        G("19:22:44 long reject, halves agree", V8.REJECTED, 0.30, 475, W8.IGNORE),
        G("mixed after retry", V8.REJECTED, 0.30, 475, W8.IGNORE, mixed = true, retried = true),
    )

    @Test fun gate_2328RuleTable() { for (g in table) assertEquals(g.name, g.expect, run(g).who) }

    @Test fun gate_unsureIsStillNeverAnActionOwner() {
        // تضمین ۲.۳۲.۷ با ورودی‌های تازه: هیچ نامطمئن/رد/آلوده‌ای (جز VERIFIED روی آهنگ خود ولورا) بی گفت‌وگوی تأییدشده OWNER نیست؛
        // اسمِ تأییدشده فقط «کوتاهِ ≥ مرز رد» را می‌پذیرد، هرگز ≥ ۸۰ قاب نامطمئن را
        for (v in listOf(V8.UNSURE, V8.REJECTED)) for (s in listOf(Double.NaN, 0.05, 0.25, 0.32, 0.35, 0.44)) for (f in listOf(0, 40, 79, 80, 150, 199, 250, 500))
            for (dirty in listOf(false, true)) for (own in listOf(false, true)) for (name0 in listOf(false, true)) for (mixed in listOf(false, true)) {
                val d = run(G("x", v, s, f, W8.IGNORE, dirty = dirty, ownOnly = own, name0 = name0, mixed = mixed))
                val shortAfterName = name0 && !dirty && f < SpeakerVerify.MIN_FRAMES && !s.isNaN() && s >= rej
                assertEquals("$v $s $f dirty=$dirty own=$own name=$name0 mixed=$mixed", shortAfterName, d.who == W8.OWNER)
            }
    }

    // ───────────── ClipAudit: آلودگی فقط از همین ضبط (یک نقطه)
    @Test fun clipAudit_perTurnTable() {
        data class C(val barge: Boolean, val ownMs: Long, val other: Boolean, val whole: Boolean, val partial: Boolean, val ownOnly: Boolean)
        val total = 3080 * 32
        for (c in listOf(
            C(false, 0, false, false, false, false),   // ۱۹:۲۲:۲۸: پخش مکث بود ⇒ تمیز
            C(true, 0, false, true, false, false),     // حرف وسط صدای ولورا
            C(false, 720, false, false, true, true),   // ۱۹:۲۲:۰۸: آهنگ خود ولورا در ۷۲۰ میلی‌ثانیه‌ی اول
            C(false, 3080, false, true, false, true),  // آهنگ خود ولورا تا آخر
            C(false, 0, true, true, false, false),     // اپ دیگر بی مرجع
        )) {
            val a = ClipAudit.forTurn(total, c.barge, c.ownMs, c.other)
            assertEquals(c.toString(), c.whole, a.whole); assertEquals(c.toString(), c.partial, a.partial); assertEquals(c.toString(), c.ownOnly, a.ownPlaybackOnly)
        }
        assertEquals(ClipAudit.CLEAN, ClipAudit.forTurn(total, false, 0, false))
    }

    // ───────────── قانون پژواک خود ولورا (SelfEcho) — پیش از دروازه
    /** جواب ۱۹:۲۰:۵۹ (لاگ فقط ۸۰ نویسه‌ی اول را دارد؛ ادامه‌اش بازسازی است، از رونویسی ۱۹:۲۱:۱۶) */
    private val reply1920 = "من می‌تونم کارهایی مثل تماس گرفتن، پیام دادن، پخش آهنگ، تنظیم آلارم و تایمر، گرفتن اسکرین‌شات و باز کردن برنامه‌ها رو برات انجام بدم."
    private val echo1921 = "و در آخر چک کردن آهنگ، تنظیم آلارم و تایمر، گرفتن اسکرین‌شات و باز کردن برنامه ها رو برات انجام بدم"

    @Test fun selfEcho_table() {
        data class E(val t: String, val spoken: String, val last: String, val echo: Boolean)
        for (e in listOf(
            E(echo1921, reply1920, reply1920, true),                         // لاگ ۱۹:۲۱:۱۶ (۸۰٪ قبلی نمی‌شناخت)
            E(echo1921, "", reply1920, true),                                // فقط آخرین جواب
            E("یه لحظه دارم فکر می‌کنم", "یه لحظه، دارم فکر می‌کنم…", "", true),
            E("یه لحظه", "یه لحظه، دارم فکر می‌کنم…", "", false),              // کاربر واقعاً «یه لحظه» می‌گوید
            E("نه صبر کن به مامان زنگ بزن", "یه لحظه، دارم فکر می‌کنم…", "", false),
            E("نه فقط آلارم رو تنظیم کن", reply1920, reply1920, false),        // اصلاح کوتاه کاربر با کلمه‌های جواب
            E("آهنگ بذار", reply1920, reply1920, false),
            E("یه آهنگ شاد از گوشی پخش کن لطفا برام سریع", reply1920, reply1920, false), // جمله‌ی بلند کاربر
            E("چه کار دیگه‌ای می‌تونی بکنی", reply1920, reply1920, false),
        )) assertEquals(e.t, e.echo, SelfEcho.isEcho(e.t, e.spoken, e.last))
    }

    // ───────────── DuplexMachine: حالت لحظه‌ی تصمیم (لاگ ۱۹:۲۱:۰۴)
    @Test fun duplex_stopsTtsThatStartedAfterTheMicOpened() {
        val m = DuplexMachine()
        m.taskRunning(true); m.assistantSpeaking(false)                       // میکروفون «وسط کار» باز شد
        assertEquals(DuplexMachine.Effect.DUCK, m.onset(1000, speakingNow = true))   // جواب ۳ ثانیه بعد شروع شد
        assertEquals(DuplexMachine.Effect.STOP_TTS, m.confirmed(1300, speakingNow = true))
        assertTrue(m.cutSpeech)
        val q = DuplexMachine(); q.taskRunning(true)
        assertEquals(DuplexMachine.Effect.NONE, q.confirmed(1300, speakingNow = false))   // واقعاً ساکت: فقط گوش دادن وسط کار
        // رفتار قدیمی (حالت کهنه) دیگر ممکن نیست: بی آرگومان همان حالت ذخیره‌شده
        val o = DuplexMachine(); o.assistantSpeaking(true)
        assertEquals(DuplexMachine.Effect.STOP_TTS, o.confirmed(10))
    }

    // ───────────── NearEndDetector: پنجره‌ی پهن تا قفل تأخیر (لاگ: قفل ۱۲۸ میلی‌ثانیه، ۲ ثانیه بعد از قطع کاذب)
    private val fs = 16000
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

    /** پژواک [extra] نمونه دیرتر از جای مُهرهای زمانی؛ (FP روی پژواک تنها، کشف روی صدای کاربر) */
    private fun runDetector(extra: Int, aligned: Boolean, withNear: Boolean): Pair<Double, Double> {
        val n = fs * 5
        val far = talker(n, 210.0, 9000.0, 1)
        val echo = room(phoneSpeaker(far), 512 + extra)
        val near = if (withNear) talker(n, 115.0, 6000.0, 9, listOf(3.4 to 4.4), tilt = 0.5) else DoubleArray(n)
        val rnd = Random(3)
        val mic = DoubleArray(n) { (echo[it] + near[it] + rnd.nextGaussian() * 60).coerceIn(-32768.0, 32767.0) }
        val det = NearEndDetector(256)
        // جفت‌شدگی از ضبط‌های قبلی (همان مسیر واقعی: AecMemory) با پژواک هم‌تراز یاد گرفته شده
        val warm = NearEndDetector(256)
        val echoA = room(phoneSpeaker(far), 512)
        val mb = DoubleArray(256); val rb = DoubleArray(256)
        var i = 0
        while (i + 256 <= n) { for (k in 0 until 256) { mb[k] = echoA[i + k] + rnd.nextGaussian() * 60; rb[k] = far[i + k] }; warm.process(mb, rb, 2); i += 256 }
        det.loadCoupling(warm.couplingSnapshot()!!)
        var hit = 0; var nearTot = 0; var fp = 0; var echoTot = 0
        i = 0
        while (i + 256 <= n) {
            System.arraycopy(mic, i, mb, 0, 256)
            for (k in 0 until 256) rb[k] = far[i + k]
            det.process(mb, rb, 2, aligned)
            val isNear = (0 until 256).sumOf { near[i + it] * near[i + it] } / 256 > 1e6
            if (i >= fs / 2) { if (isNear) { nearTot++; if (det.near) hit++ } else if (det.refActive) { echoTot++; if (det.near) fp++ } }
            i += 256
        }
        return (fp.toDouble() / maxOf(1, echoTot)) to (if (nearTot == 0) Double.NaN else hit.toDouble() / nearTot)
    }

    @Test fun nearEnd_unknownDelayUsesWideWindow() {
        val extra = 2048 // ۱۲۸ میلی‌ثانیه (لاگ: «AEC delay locked at 128.1 ms»)
        val narrow = runDetector(extra, aligned = true, withNear = false).first
        val wide = runDetector(extra, aligned = false, withNear = false).first
        // پنجره‌ی باریک پژواکِ دیررس را صدای کاربر می‌بیند (علت قطع کاذب)؛ پنجره‌ی پهن نه
        assertTrue("narrow FP $narrow should be high", narrow > 0.25)
        assertTrue("wide FP $wide should be low", wide < 0.10)
        // صدای کاربر با پنجره‌ی پهن هنوز دیده می‌شود
        println("nearEnd @128ms: FP narrow=${"%.3f".format(narrow)} wide=${"%.3f".format(wide)}")
        val det = runDetector(extra, aligned = false, withNear = true).second
        println("nearEnd @128ms: near detected (wide)=${"%.3f".format(det)} aligned-narrow=${"%.3f".format(runDetector(0, aligned = true, withNear = true).second)}")
        assertTrue("near detected $det", det >= 0.35)
        // تأخیر هم‌تراز: پنجره‌ی پهن چیزی را خراب نمی‌کند
        assertTrue(runDetector(0, aligned = false, withNear = false).first < 0.10)
    }

    // ───────────── قانون ۵: جواب گفتاری مسیر سریع
    @Test fun quickSpeech_table() {
        data class Q(val input: String, val expect: String, val changed: Boolean)
        for (q in listOf(
            Q("ساعت پنج و ده دقیقه‌ست.", "ساعت پنج و ده دقیقه‌ست.", false),
            Q(reply1920, "من می‌تونم کارهایی مثل تماس گرفتن، پیام دادن، پخش آهنگ ${QuickSpeech.LIST_TAIL}", true),   // لاگ ۱۹:۲۰:۵۹
            Q("آره، حتماً. فردا ساعت هشت بیدارت می‌کنم. راستی امشب هوا سرده و بارون میاد پس چتر یادت نره.",
                "آره، حتماً. فردا ساعت هشت بیدارت می‌کنم.", true),
            Q("این یه جمله‌ی خیلی خیلی طولانی بدون هیچ فهرستی است که از چهارده کلمه بیشتر دارد و باید همان بماند",
                "این یه جمله‌ی خیلی خیلی طولانی بدون هیچ فهرستی است که از چهارده کلمه بیشتر دارد و باید همان بماند", false),
            Q("", "", false),
        )) {
            val f = QuickSpeech.fit(q.input)
            assertEquals(q.input, q.expect, f.text); assertEquals(q.input, q.changed, f.why != null)
            assertTrue(f.text.split(Regex("\\s+")).size <= QuickSpeech.MAX_WORDS + 4 || !q.changed)
        }
    }

    // ───────────── SelfLine سلام ≤ ۲ کلمه (لاگ ۱۹:۲۰:۳۶: «جانم؟ عصرت بخیر، بگو.» ۳٫۱ ثانیه)
    @Test fun selfLine_greetingIsOnlyAVocative() {
        for ((line, ok) in listOf("جانم؟" to true, "بله؟" to true, "در خدمتم." to true, "جانم، بفرمایید." to true,
            "جانم؟ عصرت بخیر، بگو." to false, "سلام، چه کاری انجام بدم؟" to false))
            assertEquals(line, ok, SelfLine.ok(line, SelfLine.Purpose.GREETING))
        assertEquals(SelfLine.SAFE_GREETING, SelfLine.vet("جانم؟ عصرت بخیر، بگو.", "جانَم؟ عَصرِت بِخِیر، بِگو.", SelfLine.Purpose.GREETING)!!.first)
        // همه‌ی سلام‌های ثابتِ قابل انتخاب کوتاه‌اند یا کنار گذاشته می‌شوند
        assertTrue(WakeGreeting.ALL.count { SelfLine.ok(it.shown, SelfLine.Purpose.GREETING) } >= 3)
    }

    // ───────────── نوبتِ «فقط اسم» وسط گفت‌وگو از دروازه نمی‌گذرد (لاگ ۱۹:۲۲:۰۸)
    @Test fun nameOnlyTurnTable() {
        for ((t, only) in listOf("سارا" to true, "سارا سارا" to true, "سارا جان" to true, "سارا بزن آهنگ بعدی" to false, "آهنگ بعدی" to false))
            assertEquals(t, only, NameOnly.isNameOnly(t, "سارا"))
    }

    // ───────────── دو نیمه‌ی گفتار
    @Test fun speechSpan_halfSplit() {
        val pcm = ShortArray(16000 * 4)
        val rnd = Random(1)
        // گفتار در ۰٫۵–۱٫۵ و ۲٫۵–۳٫۵ ثانیه
        for (i in pcm.indices) { val t = i / 16000.0; val sp = (t in 0.5..1.5) || (t in 2.5..3.5); pcm[i] = ((if (sp) 8000 else 50) * rnd.nextGaussian()).toInt().coerceIn(-32000, 32000).toShort() }
        val mid = SpeechSpan.halfSplit(pcm) / 16000.0
        assertTrue("mid=$mid", mid in 1.4..2.6)
        assertEquals(0, SpeechSpan.halfSplit(ShortArray(0)))
    }
}
