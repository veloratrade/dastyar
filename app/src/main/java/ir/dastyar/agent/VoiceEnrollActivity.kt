package ir.dastyar.agent

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.vosk.Model

/**
 * ۲.۲۷ (#10): ثبت صدای صاحب گوشی. چهار جمله‌ی کوتاه (با اسم بیدارباش) ضبط می‌شود — دو تا با میکروفون بیدارباش و دو تا با
 * میکروفون گفت‌وگو تا صدا در هر دو مسیر شناخته شود — و از هر کدام بردار صدا (x-vector مدل گوینده‌ی Vosk) ساخته می‌شود.
 * فقط بردارها (عدد) در تنظیمات رمزگذاری‌شده‌ی گوشی می‌مانند؛ خود صدا ذخیره یا فرستاده نمی‌شود.
 */
class VoiceEnrollActivity : AppCompatActivity() {
    private val prefs get() = DastyarApp.app.prefs
    private lateinit var status: TextView
    private lateinit var prompt: TextView
    private lateinit var level: ProgressBar
    private lateinit var recordBtn: TextView
    private lateinit var testBtn: TextView
    private lateinit var clearBtn: TextView
    private val samples = ArrayList<FloatArray>()
    @Volatile private var busy = false
    private var wakePaused = false

    /**
     * ۲.۳۲: هشت جمله‌ی کمی بلندتر (۲ تا ۳ ثانیه)، در موقعیت‌های مختلف (نزدیک، گوشی روی میز، آرام، بلند) و با هر دو مسیر میکروفون
     * (مسیر بیدارباش و مسیر گفت‌وگو با پردازش گوشی) تا نمایه همان شرایط واقعی نوبت‌ها را بشناسد.
     */
    private fun phrases(): List<String> {
        val n = prefs.wakePhrase.ifBlank { WakeMatcher.DEFAULT_PHRASE }
        return listOf("«$n، امروز هوا چطوره و چی بپوشم؟»", "«$n، یه آهنگ آروم و شاد برام پخش کن»", "«$n، فردا ساعت هفت صبح بیدارم کن»",
            "«$n، به مامان زنگ بزن و بگو دیرتر میام»", "«$n، یه تایمر ده دقیقه‌ای برام بذار»", "«$n، آخرین پیام‌هام رو برام بخون»",
            "«$n، چراغ‌قوه‌ی گوشی رو روشن کن»", "«$n، صدای آهنگ رو یه کم کمتر کن»")
    }

    /** راهنمای موقعیت هر جمله */
    private fun situation(i: Int): String = when (i) {
        0, 1 -> "گوشی در دست، فاصله‌ی معمول"
        2, 3 -> "گوشی در دست، کمی دورتر از دهان"
        4, 5 -> "گوشی روی میز، حدود یک قدم دورتر"
        6 -> "آرام‌تر، مثل وقتی کسی خوابیده"
        else -> "کمی بلندتر، مثل وقتی تلویزیون روشن است"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val ctx = this
        val root = UiKit.column(this, 16).apply { setBackgroundColor(UiKit.c(UiKit.BG)) }
        val top = UiKit.row(this).apply { setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6)) }
        top.addView(UiKit.iconButton(this, R.drawable.ic_back, "بازگشت") { finish() })
        top.addView(UiKit.text(this, "ثبت صدای من", 22f, isBold = true).apply { setPadding(UiKit.dp(ctx, 10), 0, 0, 0); layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        root.addView(top)
        val card = UiKit.card(this)
        card.addView(UiKit.text(this, "ولورا بعد از ثبت، فقط به صدای شما جواب می‌دهد. ${fa(SpeakerVerify.ENROLL_SAMPLES)} جمله را با صدای معمول خودتان بگویید؛ کنار هر جمله نوشته شده گوشی کجا باشد (نزدیک، روی میز، آرام، بلند) تا ولورا صدای شما را در همه‌ی این حالت‌ها بشناسد.\n" +
            "از صدا فقط یک «اثر صدا» (چند عدد) روی همین گوشی نگه داشته می‌شود؛ خود صدا ذخیره یا جایی فرستاده نمی‌شود.", 13f, UiKit.MUTED))
        prompt = UiKit.text(this, "", 18f, isBold = true).apply { setPadding(0, UiKit.dp(ctx, 16), 0, UiKit.dp(ctx, 6)) }
        card.addView(prompt)
        level = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(UiKit.c(UiKit.PRIMARY))
        }
        card.addView(level)
        status = UiKit.text(this, "", 13f, UiKit.MUTED).apply { setPadding(0, UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 8)) }
        card.addView(status)
        recordBtn = UiKit.primaryButton(this, "شروع ضبط") { onRecord() }
        card.addView(recordBtn)
        testBtn = UiKit.secondaryButton(this, "آزمایش: یک جمله بگویید") { onTest() }
        card.addView(testBtn)
        clearBtn = UiKit.secondaryButton(this, "پاک کردن صدای ثبت‌شده") {
            prefs.voiceprint = ""; prefs.speakerVerify = false; samples.clear()
            try { AgentService.instance?.security?.revokeGuest() } catch (_: Throwable) {}
            AudioDiag.log("security", "voiceprint cleared by the user")
            refresh("صدای ثبت‌شده پاک شد؛ «فقط به صدای من جواب بده» خاموش است.")
        }
        card.addView(clearBtn)
        root.addView(card)
        setContentView(ScrollView(this).apply { addView(root) })
        refresh(null)
    }

    private fun fa(x: Any): String = x.toString().map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")

    private fun enrolled() = !SpeakerVerify.decode(prefs.voiceprint).isEmpty

    private fun refresh(msg: String?) {
        val done = samples.size
        prompt.text = if (done < SpeakerVerify.ENROLL_SAMPLES) "جمله‌ی ${fa(done + 1)} از ${fa(SpeakerVerify.ENROLL_SAMPLES)} (${situation(done)}):\n${phrases()[done]}"
            else "ثبت کامل شد"
        recordBtn.text = if (done == 0) (if (enrolled()) "ثبت دوباره‌ی صدا" else "شروع ضبط") else "ضبط جمله‌ی بعد"
        recordBtn.visibility = if (done < SpeakerVerify.ENROLL_SAMPLES) View.VISIBLE else View.GONE
        testBtn.visibility = if (enrolled()) View.VISIBLE else View.GONE
        clearBtn.visibility = if (enrolled()) View.VISIBLE else View.GONE
        val p = SpeakerVerify.decode(prefs.voiceprint)
        status.text = msg ?: if (enrolled()) "✓ صدای شما ثبت شده است${if (prefs.speakerVerify) "" else " (فقط به صدای من جواب بده: خاموش)"}." +
            (if (p.legacy) "\nاین صدا با نسخه‌ی قدیمی (۴ جمله) ثبت شده؛ برای تشخیص بهتر «ثبت دوباره‌ی صدا» را بزنید." else if (SpeakerVerify.weak(p)) "\nکیفیت نمونه‌ها کم است؛ در جای آرام‌تر دوباره ثبت کنید." else "") +
            (if (!p.legacy && p.engine == SpkEngines.VOSK) "\n(موتور پشتیبان؛ تشخیص صدا روی این گوشی ضعیف‌تر است.)" else "")
            else if (prefs.voiceprint.isNotBlank()) "صدای قبلی با موتور دیگری ثبت شده؛ لطفاً دوباره ثبت کنید." else "هنوز صدایی ثبت نشده است."
    }

    /** ۲.۳۲: موتور این ثبت (CAM++ اگر روی این گوشی کار می‌کند، وگرنه Vosk)؛ با اولین نمونه ثابت می‌شود */
    private var engine: String = ""

    /** آماده‌سازی: اجازه‌ی میکروفون، مدل گوینده (دانلود یک‌باره)؛ برای Vosk مدل بیدارباش هم */
    private suspend fun ready(test: Boolean = false): Boolean {
        if (!Perms.mic(this)) { ActivityCompat.requestPermissions(this, Perms.runtime, 4); status.text = "اجازه‌ی میکروفون لازم است."; return false }
        val eng = if (test) SpeakerVerify.decode(prefs.voiceprint).engine else engine.ifBlank { SpeakerEmbedder.enrollEngine() }
        if (!test && samples.isEmpty()) engine = eng
        if (eng == SpkEngines.CAMPP) {
            if (!SherpaSpeaker.isReady(this)) {
                status.text = "دانلود مدل تشخیص صدا (حدود ${fa(SherpaSpeaker.SIZE_MB)} مگابایت، یک بار)…"
                try { SherpaSpeaker.download(this) { p -> runOnUiThread { level.progress = p } } }
                catch (e: Exception) { status.text = "دانلود مدل نشد (${e.message}). اینترنت را بررسی کنید و دوباره «ضبط» را بزنید."; AudioDiag.log("security", "CAM++ download failed: ${e.message}"); return false }
                level.progress = 0
            }
            return true
        }
        if (!WakeModel.isReady(this, prefs.wakePhrase)) { status.text = "اول «گوش دادن به کلمه‌ی بیدارباش» را در تنظیمات روشن کنید (مدل گفتار آفلاین لازم است)."; return false }
        if (!SpeakerModelFiles.isReady(this)) {
            status.text = "دانلود مدل تشخیص صدا (حدود ${fa(SpeakerModelFiles.SIZE_MB)} مگابایت، یک بار)…"
            try { SpeakerModelFiles.download(this) { p -> runOnUiThread { level.progress = p } } }
            catch (e: Exception) { status.text = "دانلود نشد: ${e.message}"; return false }
            level.progress = 0
        }
        return true
    }

    private fun pauseWake() { if (!wakePaused) { wakePaused = true; WakeWordService.pause() } }

    /** یک جمله: ضبط تا پایان حرف ([EnrollEndpoint]) */
    @android.annotation.SuppressLint("MissingPermission")
    private suspend fun record(sources: List<Int>, effects: Boolean = false): ShortArray? = withContext(Dispatchers.IO) {
        WakeWordService.awaitMicReleased(1500)
        val min = android.media.AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
        // ۲.۲۷.۱: بدون AGC، مثل ضبط نوبت‌ها (capture: … agc=false) تا اثر صدا در همان مسیر ساخته شود
        // ۲.۳۲.۲: مسیر گفت‌وگو دقیقاً مثل ضبط نوبت‌ها (لاگ: «capture: VOICE_RECOGNITION aec=true ns=true agc=false»)؛ تا ۲.۳۲.۱ این‌جا AGC هم روشن
        // می‌شد و نمونه‌ی ثبت با مسیر واقعی فرق داشت
        val mic = MicSession.open(sources, 16000, maxOf(min, 6400), agc = false, ns = effects) ?: return@withContext null
        // ۲.۲۷.۱: پیش از release (بعد از آن جلوه‌ها همیشه «false» خوانده می‌شدند: «enroll capture … aec=false ns=false»)
        val micDesc = mic.describe()
        val out = java.io.ByteArrayOutputStream()
        val ep = EnrollEndpoint()
        try {
            mic.rec.startRecording()
            val buf = ShortArray(1600)
            while (true) {
                val n = mic.rec.read(buf, 0, buf.size)
                if (n <= 0) { Thread.sleep(20); if (ep.feed(0.0, 20) == EnrollEndpoint.State.NO_SPEECH) break; continue }
                var sum = 0.0
                for (i in 0 until n) { val v = buf[i].toInt(); sum += v.toDouble() * v; out.write(v and 0xff); out.write(v shr 8 and 0xff) }
                val rms = kotlin.math.sqrt(sum / n)
                runOnUiThread { level.progress = (rms / 40).toInt().coerceIn(0, 100) }
                val st = ep.feed(rms, n * 1000 / 16000)
                if (st == EnrollEndpoint.State.DONE || st == EnrollEndpoint.State.NO_SPEECH) break
            }
        } finally { mic.release(); runOnUiThread { level.progress = 0 } }
        AudioDiag.log("security", "enroll capture $micDesc ${out.size() / 32}ms voiced=${ep.voicedMs}ms state=${ep.state}")
        if (ep.state != EnrollEndpoint.State.DONE) null else ReplayGuard.pcm16(out.toByteArray())
    }

    /** بردار صدا: CAM++، یا (Vosk) با مدل بیدارباش در حال اجرا، وگرنه همان مدل موقتاً بارگذاری می‌شود */
    private suspend fun embed(pcm: ShortArray, eng: String): SpeakerEmbedder.Emb = withContext(Dispatchers.Default) {
        if (eng == SpkEngines.CAMPP) return@withContext SherpaSpeaker.embed(this@VoiceEnrollActivity, pcm)
        val shared = SpeakerEmbedder.embedShared(this@VoiceEnrollActivity, pcm)
        if (shared.available) return@withContext shared
        val m = try { Model(WakeModel.dir(this@VoiceEnrollActivity, prefs.wakePhrase).absolutePath) } catch (_: Throwable) { null }
            ?: return@withContext SpeakerEmbedder.Emb(null, 0, false, 0)
        try { SpeakerEmbedder.embed(this@VoiceEnrollActivity, m, pcm) } finally { try { m.close() } catch (_: Throwable) {} }
    }

    private fun onRecord() {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                if (!ready()) return@launch
                pauseWake()
                val i = samples.size
                // ۲.۳۲: سه مسیر میکروفون به نوبت: مسیر بیدارباش (خام)، مسیر گفت‌وگو با پردازش گوشی (AGC/NS، مثل اغلب نوبت‌ها)، مسیر گفت‌وگو خام
                val (src, effects) = when (i % 3) { 0 -> MicPolicy.wakeSources(false) to false; 1 -> listOf(MicPolicy.VOICE_RECOGNITION, MicPolicy.MIC) to true; else -> listOf(MicPolicy.VOICE_RECOGNITION, MicPolicy.MIC) to false }
                status.text = "گوش می‌دم… ${phrases()[i]} را بگویید (${situation(i)})."
                val pcm = record(src, effects)
                if (pcm == null) { refresh("صدایی شنیده نشد؛ دوباره «ضبط» را بزنید و جمله را کامل بگویید."); return@launch }
                status.text = "در حال ساختن اثر صدا…"
                val e = embed(pcm, engine)
                val v = e.vector
                if (!e.available) { refresh("مدل تشخیص صدا بارگذاری نشد."); return@launch }
                if (v == null || e.frames < SpeakerVerify.ENROLL_MIN_FRAMES) {
                    AudioDiag.log("security", "enroll sample #${i + 1} too short: ${e.frames} speech frames (< ${SpeakerVerify.ENROLL_MIN_FRAMES})")
                    refresh("جمله خیلی کوتاه یا پرنویز بود؛ کامل و شمرده دوباره بگویید."); return@launch
                }
                AudioDiag.log("security", "enroll sample #${i + 1}: ${e.frames} speech frames, effects=$effects, ${e.ms}ms")
                // 2.32.43: emulator CI only (SttDump gate) — the enrolment audio and its CAM++ input, to reproduce the profile offline
                try { if (SttDump.on()) SttDump.saveFiles(this@VoiceEnrollActivity, "enroll${i + 1}", mapOf("raw.wav" to AudioCapture.wav(SttDump.pcmBytes(pcm))),
                    "enrol sample ${i + 1}: sources=${src.joinToString("/") { MicPolicy.name(it) }} effects=$effects frames=${e.frames}\n", withCams = true) } catch (_: Throwable) {}
                samples.add(v)
                if (samples.size < SpeakerVerify.ENROLL_SAMPLES) { refresh("✓ ثبت شد."); return@launch }
                val bad = SpeakerVerify.badEnrollSample(samples)
                if (bad != null) {
                    samples.removeAt(bad)
                    AudioDiag.log("security", "enroll sample #${bad + 1} inconsistent with the others → re-record")
                    refresh("جمله‌ی ${fa(bad + 1)} با بقیه جور نبود (نویز یا صدای دیگر)؛ یک جمله‌ی دیگر بگویید.")
                    return@launch
                }
                val p = SpeakerVerify.Profile(samples.toList(), engine = engine)
                prefs.voiceprint = SpeakerVerify.encode(p)
                prefs.speakerVerify = true
                try { if (SttDump.on()) SttDump.saveFiles(this@VoiceEnrollActivity, "voiceprint", mapOf("profile.txt" to prefs.voiceprint.toByteArray()), "enrolled profile (synthetic CI voice, emulator only)\n") } catch (_: Throwable) {}
                val pw = SpeakerVerify.pairwise(samples)
                val cal = SpeakerVerify.calibrate(p)
                fun f(x: Double) = "%.2f".format(java.util.Locale.US, x)
                AudioDiag.log("security", "voiceprint enrolled (v2, $engine): ${samples.size} samples, pairwise mean=${f(pw.average())} min=${f(pw.minOrNull() ?: 0.0)}, " +
                    "leave-one-out mean=${f(cal.mean)} sd=${f(cal.sd)} → accept ${f(cal.accept)} reject ${f(cal.reject)}")
                samples.clear()
                if (SpeakerVerify.weak(p)) AudioDiag.log("security", "voiceprint is weak (leave-one-out mean < ${p.params.weakLoo})")
                refresh(if (SpeakerVerify.weak(p)) "✓ صدای شما ثبت شد، ولی نمونه‌ها با هم خیلی شبیه نبودند (نویز یا فاصله). برای تشخیص بهتر، در جای آرام «ثبت دوباره» بزنید."
                    else "✓ صدای شما ثبت شد. از حالا ولورا فقط به صدای شما جواب می‌دهد. با «آزمایش» امتحان کنید (چند جمله‌ی کامل).")
            } finally { busy = false }
        }
    }

    private fun onTest() {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                if (!ready(test = true)) return@launch
                pauseWake()
                status.text = "گوش می‌دم… یک جمله بگویید."
                val pcm = record(MicPolicy.wakeSources(false)) ?: run { status.text = "صدایی شنیده نشد."; return@launch }
                val e = embed(pcm, SpeakerVerify.decode(prefs.voiceprint).engine)
                val v = e.vector ?: run { status.text = "جمله خیلی کوتاه بود."; return@launch }
                val p = SpeakerVerify.decode(prefs.voiceprint)
                val sc = SpeakerVerify.score(v, p)
                val d = SpeakerVerify.decide(sc, e.frames, p)
                val cal = SpeakerVerify.calibrate(p)
                AudioDiag.log("security", "voiceprint test: score=${"%.2f".format(java.util.Locale.US, sc)} frames=${e.frames} verdict=$d accept=${"%.2f".format(java.util.Locale.US, cal.accept)} reject=${"%.2f".format(java.util.Locale.US, cal.reject)}")
                status.text = "شباهت: ${fa("%.0f".format(java.util.Locale.US, sc * 100))}٪ (مرز پذیرش ${fa("%.0f".format(java.util.Locale.US, cal.accept * 100))}٪) — " + when (d) {
                    SpeakerVerify.Verdict.VERIFIED -> "✓ صدای شما شناخته شد"
                    SpeakerVerify.Verdict.UNSURE -> if (e.frames < SpeakerVerify.MIN_FRAMES) "جمله کوتاه بود؛ یک جمله‌ی کامل‌تر بگویید" else "نامطمئن (با «فقط به صدای من جواب بده» این جمله نادیده می‌ماند؛ اگر زیاد پیش می‌آید دوباره ثبت کنید)"
                    SpeakerVerify.Verdict.REJECTED -> "✗ صدای دیگری حساب شد (اگر خودتان بودید، صدا را دوباره ثبت کنید)"
                    else -> "—"
                }
            } finally { busy = false }
        }
    }

    override fun onStart() {
        super.onStart()
        // ۲.۲۷.۱: میکروفون فقط برای ثبت (EnrollGuard): گفت‌وگوی جاری بسته، بیدارباش تا بستن صفحه خاموش
        EnrollGuard.begin()
        try { AgentService.instance?.endVoiceSession(userStopped = true) } catch (_: Throwable) {}
        WakeWordService.pause()
        AudioDiag.log("security", "enroll screen open → wake word and voice sessions paused")
    }

    override fun onStop() {
        EnrollGuard.end()
        WakeWordService.resume(this)
        super.onStop()
    }

    override fun onDestroy() {
        if (wakePaused) WakeWordService.resume(this)
        super.onDestroy()
    }
}
