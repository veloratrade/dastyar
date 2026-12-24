package ir.dastyar.agent

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * ضبط با تشخیص پایان صحبت (VAD):
 * تا وقتی حرف می‌زنید ضبط ادامه دارد و مکث‌های کوتاه وسط جمله قطعش نمی‌کند؛
 * بعد از حدود ۱٫۵ ثانیه سکوت، پایان صحبت تشخیص داده می‌شود.
 */
object AudioCapture {
    const val RATE = 16000

    /** ۲.۳۰: قاب‌های صحبتِ نوبت (از شروع صحبت، همراه ۳۰۰ms پیش از آن) برای متن زنده‌ی زیر اُرب؛ فقط در ضبط نوبت عادی */
    @Volatile var frameTap: ((ByteArray) -> Unit)? = null
    private fun tap(b: ByteArray) { try { frameTap?.invoke(b) } catch (_: Throwable) {} }

    /** @param voicedMs میلی‌ثانیه‌های «بلند» (صحبت) در ضبط؛ برای تشخیص «صحبت واقعی ولی رونویسی خالی» از نویز */
    /** @param snr میانگین بلندی قاب‌های صحبت نسبت به کف نویز (روی موزیک: صدای آهنگ)؛ ۰ = نامعلوم. برای FollowUpPolicy */
    /**
     * ۲.۲۵: [erleDb] حذف پژواک خود ولورا در پایان ضبط (NaN = AEC خودمان روشن نبود)؛ [rawSnr] نسبت صدای خامِ (پیش از AEC)
     * قاب‌های شروع حرف به کف خامِ پیش از آن (۰ = نامعلوم). FollowUpPolicy وقتی AEC همگرا نشده به این‌ها تکیه می‌کند.
     */
    class Result(val pcm: ByteArray, val voicedMs: Long = 0L, val snr: Double = 0.0, val erleDb: Double = Double.NaN, val rawSnr: Double = 0.0,
                 /** ۲.۲۵.۲: کلمه‌های Vosk در حرف ضبط‌شده بعد از قطع (‎-1 = Vosk در دسترس نبود) و متنش (فقط لاگ) */
                 val voskWords: Int = -1, val voskText: String = "") {
        /** ۲.۲۵.۳: جمله‌ای که ولورا لحظه‌ی قطع می‌گفت (برای رد «پژواک خودش» در رونویسی؛ SelfEcho) */
        @Volatile var spokenAtBarge: String = ""
        /** ۲.۲۹.۱: چند میلی‌ثانیه از جوابِ ولورا لحظه‌ی قطع واقعاً پخش شده بود (‎-1 = قطع وسط جواب نبود) — BargeContinuation */
        @Volatile var heardMsAtBarge: Long = -1L
        /** ۲.۳۲.۲: میلی‌ثانیه‌های اولِ این صدا که پخش‌کننده‌ی ولورا هنوز صدا داشت (برای سنجش صدای صاحب گوشی کنار گذاشته می‌شود؛ ClipAudit) */
        @Volatile var ownAudioMs: Long = 0L
        /** 2.32.24 §113: §109 cut this capture to the owner's part — other voices were in it (the kept part can still hold them under the owner) */
        @Volatile var otherVoices: Boolean = false
        /** 2.32.45 §143: the STT input when it is narrower than [pcm] (the owner's part only); null = [pcm]. The voice check always uses [pcm]. */
        @Volatile var sttPcm: ByteArray? = null
        val forStt: ByteArray get() = sttPcm ?: pcm
        /** ۲.۳۲.۲: سکوت پایانی که ضبط برای تشخیص پایان حرف منتظر ماند (StageTiming) */
        @Volatile var endSilenceMs: Long = 0L
        /** ۲.۳۲.۸: پخش اپ دیگری (بی مرجع) در همین ضبط شنیدنی بود */
        @Volatile var otherAudio: Boolean = false
        /** ۲.۳۲.۱۶ §83 (BackgroundAudio): ضبط با صدای پیوسته‌ی پس‌زمینه (آهنگ/صدای دیگر) زود بسته شد؛ رونویسی و سنجش صدا نمی‌شود */
        @Volatile var background: Boolean = false
        /** ۲.۳۲.۱۷ §90: سنجش صدای پنجره‌ی پس‌زمینه (برای لاگ کوتاه) */
        @Volatile var backgroundWhy: String = ""
        /** ۲.۳۲.۱۷ §91: میلی‌ثانیه‌ای از ابتدای این صدا که بعدش صدای خود ولورا (TTS) نیست؛ ۰ = هم‌پوشانی نبود */
        @Volatile var ownSpeechUntilMs: Long = 0L
        /** ۲.۳۲.۲: هم‌زمان با گفتن ولورا ضبط شد (حرف وسط جواب) */
        val bargeIn get() = heardMsAtBarge >= 0 || spokenAtBarge.isNotBlank()
    }

    /** میکروفون باز است ولی اندروید فقط صفر می‌دهد (مثلاً اپ در پس‌زمینه اجازه‌ی میکروفون را از دست داده). */
    class MicSilencedException : Exception("میکروفون بی‌صدا شده است")

    /** سطح نویز آخرین ضبط (برای نوبت بعدی همان گفت‌وگو) */
    @Volatile var lastNoise = 0.0
        private set
    @Volatile private var lastNoiseAt = 0L
    private const val PRIOR_TTL_MS = 3 * 60_000L
    private const val SILENCED_MS = 2000
    /** میکروفون گفت‌وگوی هم‌زمان/barge-in همین حالا باز است (ضبط دیگر باید صبر کند تا بسته شود) */
    @Volatile var bargeOpen = false
        private set

    /** صبر تا میکروفون barge-in بسته شود (حلقه‌اش هر ۲۰ میلی‌ثانیه شرط را می‌سنجد) */
    suspend fun awaitBargeClosed(maxMs: Long) {
        var w = 0L
        while (bargeOpen && w < maxMs) { kotlinx.coroutines.delay(20); w += 20 }
    }

    @Volatile private var bargeOpenFailLoggedAt = 0L

    /**
     * ۲.۳۲.۱۷ §90 (BackgroundClose): سنجش صدای صاحب گوشی روی پنجره‌ی «شاید پس‌زمینه» (کل پنجره)؛ AgentService تنظیمش می‌کند.
     * null = سنجش در دسترس نیست ⇒ ضبط بسته نمی‌شود.
     */
    @Volatile var backgroundProbe: ((ByteArray) -> Pair<BackgroundClose.Voice, String>)? = null

    /** ۲.۳۲.۲۳ §109 (OwnerTrack): سنجش پنجره‌های کوتاه با صدای ثبت‌شده؛ null یا نتیجه‌ی null = قفل خاموش/CAM++ نیست ⇒ رفتار قبلی */
    @Volatile var ownerScorer: (() -> OwnerTrack.Scorer?)? = null

    /** آخرین باری که صدای خود ولورا تمام شد (Speaker) */
    @Volatile var ownPlaybackEndedAt = 0L

    /** نتیجه‌ی یک تلاش ضبط با یک منبع */
    private class Attempt(val result: Result?, val dead: Boolean, val low: Boolean = false, val lowP90: Double = 0.0)

    /**
     * @param waitForSpeechMs اگر در این مدت کسی حرف نزد، null برمی‌گردد.
     *
     * ۲.۲۳: پخش‌کننده‌ی ولورا موقع گوش دادن مکث است (MediaFocus.hold)، پس تصمیم‌ها با «پخش واقعاً شنیدنی» گرفته می‌شوند
     * نه «فوکوس گرفته شده» ([TurnAudio]): منبع VOICE_RECOGNITION و VAD معمولی. اگر منبعی فقط صفر داد (میکروفون مرده)
     * بعد از ~۱ ثانیه منبع بعدی امتحان می‌شود ([SilentCaptureDetector]). همه‌ی رخدادها در «عیب‌یابی صدا» ([AudioDiag]).
     */
    @SuppressLint("MissingPermission")
    suspend fun record(
        waitForSpeechMs: Long = 7000,
        /** ‎-1 = پایان تطبیقی (EndOfSpeech، ۷۰۰ تا ۹۰۰ میلی‌ثانیه و بیشتر برای کسی که وسط جمله مکث می‌کند) */
        endSilenceMs: Long = -1,
        maxMs: Long = 30000,
        onLevel: (Float) -> Unit = {},
        onSpeechStart: () -> Unit = {}
    ): Result? = withContext(Dispatchers.IO) {
        // حلقه‌ی بیدارباش باید میکروفون را واقعاً رها کرده باشد (دو ضبط هم‌زمان روی بعضی گوشی‌ها یکی را بی‌صدا می‌کند)
        WakeWordService.awaitMicReleased(900)
        awaitBargeClosed(600)
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val frame = RATE / 50 // ۲۰ میلی‌ثانیه
        val ownPlaying = LocalPlayer.isPlaying()
        // ۲.۲۴: پخش اپ دیگر پیش از ضبط تشخیص داده می‌شود (سهم صدای خود ولورا کم می‌شود) و اول فوکوس موقت گرفته و کمی صبر می‌شود
        // تا آن اپ مکث/آرام شود؛ بعد میکروفون باز می‌شود (MediaFocus.prepareCapture)
        val otherAudible = !ownPlaying && try { MediaFocus.prepareCapture(DastyarApp.app, "turn") } catch (_: Throwable) { false }
        // ۲.۲۵: اپ دیگر را همین گفت‌وگو مکث کرده (فوکوس موقت): VOICE_RECOGNITION اول (MicPolicy.forTurn)
        val otherPausedByUs = otherAudible && MediaFocus.state == ListenHold.State.OTHER_PAUSED
        val plan = TurnAudio.plan(ownPlaying, EchoReference.live() && DastyarApp.app.prefs.ownAec, otherAudible, maxMs, otherPausedByUs)
        AudioDiag.log("turn", "capture start ownPlaying=$ownPlaying otherAudible=$otherAudible held=${MediaFocus.state} " +
            "sources=${plan.sources.joinToString("/") { MicPolicy.name(it) }} aec=${plan.ownAec} wait=${waitForSpeechMs}ms max=${plan.maxMs}ms")
        // ۲.۳۲.۲۲ §107 (فقط لاگ): ترتیب منبع با ورودی‌هایش — ترتیب قانون و حافظه‌ی منبع مرده
        try { AudioDiag.log("turn", SourceOrderLog.line(MicPolicy.baseForTurn(otherAudible && !ownPlaying, otherPausedByUs), MicPolicy.deadList(), plan.sources)) } catch (_: Throwable) {}
        // OwnCapture پیش از باز کردن میکروفون: تغییر حالت صدایی که همین ضبط می‌سازد «تماس» حساب نشود
        OwnCapture.begin()
        try {
            var idx = 0
            while (idx < plan.sources.size) {
                val src = plan.sources[idx]
                // ۲.۳۲.۱۷ §96 (CaptureProfile): یک نمایه برای همه‌ی نوبت‌ها — AEC گوشی (جز وقتی AEC خود ولورا کار می‌کند)، NS و AGC گوشی خاموش
                // (line 30 ns=true در برابر ns=false بقیه؛ §76 NsChoice کنار رفت). بلندی با بهره‌ی نرم‌افزاری پیش از رونویسی (SoftAgc / StreamGain).
                val fx = CaptureProfile.forTurn(src == MicPolicy.VOICE_COMMUNICATION, plan.ownAec)
                // میکروفون گاهی چند صد میلی‌ثانیه هنوز دست اپ دیگری است؛ یک بار دیگر صبر و تلاش
                val mic = MicSession.open(listOf(src), RATE, maxOf(minBuf, frame * 2 * 10), agc = fx.agc, ns = fx.ns, aec = fx.aec)
                    ?: run { kotlinx.coroutines.delay(400); MicSession.open(listOf(src), RATE, maxOf(minBuf, frame * 2 * 10), agc = fx.agc, ns = fx.ns, aec = fx.aec) }
                if (mic == null) { AudioDiag.log("turn", "${MicPolicy.name(src)} would not open"); idx++; continue }
                AudioDiag.micSource = mic.describe()
                try { DastyarApp.app.speaker.log("capture: ${mic.describe()} ownPlaying=$ownPlaying otherAudible=$otherAudible") } catch (_: Throwable) {}
                // ۲.۲۵: VOICE_COMMUNICATION (پردازش سنگین گوشی) که کفش نزدیک صفر است (نه صفر دیجیتال) رها می‌شود، فقط وقتی منبع دیگری مانده.
                // منبع در فهرست «مرده» نمی‌رود (حلقه‌ی بیدارباش روی پخش اپ‌های دیگر همچنان VOICE_COMMUNICATION را اول می‌خواهد).
                val lowCheck = src == MicPolicy.VOICE_COMMUNICATION && idx < plan.sources.size - 1
                val a = try { captureWith(mic, plan, waitForSpeechMs, endSilenceMs, onLevel, onSpeechStart, lowCheck, ownPlaying) } finally { mic.release() }
                if (a.low) {
                    AudioDiag.log("turn", "${MicPolicy.name(src)} near-silent within 500ms (p90 rms=${"%.1f".format(a.lowP90)}) → trying next source")
                    idx++; continue
                }
                if (a.dead) {
                    MicPolicy.markDead(src)
                    AudioDiag.log("turn", "${MicPolicy.name(src)} delivered only silence for 1s → trying next source")
                    idx++; continue
                }
                MicPolicy.markWorking(src)
                // ۲.۳۲.۸: صدای اپ دیگری (بی مرجع پژواک) در همین ضبط شنیدنی ماند (مکثش نکردیم) ⇒ برای سنجش صدا آلوده (ClipAudit)
                a.result?.otherAudio = otherAudible && !otherPausedByUs
                // ۲.۳۲.۱۵ §76 (ShortCapture): کمتر از ۳۰۰ms گفتار ⇒ یک پنجره‌ی دیگر؛ حرف تازه به همین ضبط چسبیده می‌شود
                val r0 = a.result
                if (r0 != null && !r0.background && endSilenceMs < 0 && ShortCapture.extend(r0.voicedMs, false, ownPlaying)) {
                    AudioDiag.log("turn", "only ${r0.voicedMs}ms voiced → listening ${ShortCapture.EXTRA_WAIT_MS}ms more before transcription (§76)")
                    val mic2 = MicSession.open(listOf(src), RATE, maxOf(minBuf, frame * 2 * 10), agc = fx.agc, ns = fx.ns, aec = fx.aec)
                    val b = if (mic2 == null) null else try { captureWith(mic2, plan, ShortCapture.EXTRA_WAIT_MS, endSilenceMs, onLevel, {}, false, ownPlaying) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } finally { mic2.release() }
                    val r1 = b?.result
                    if (r1 != null) {
                        AudioDiag.log("turn", "more speech after the short capture: +${r1.voicedMs}ms voiced (§76)")
                        return@withContext Result(r0.pcm + r1.pcm, r0.voicedMs + r1.voicedMs, maxOf(r0.snr, r1.snr), r0.erleDb, maxOf(r0.rawSnr, r1.rawSnr)).also {
                            it.ownAudioMs = r0.ownAudioMs; it.endSilenceMs = r1.endSilenceMs; it.otherAudio = r0.otherAudio
                            it.background = r1.background
                        }
                    }
                    AudioDiag.log("turn", "nothing more → the short capture is used as is (§76)")
                }
                return@withContext a.result
            }
            AudioDiag.log("turn", "no microphone source delivered audio")
            throw MicSilencedException()
        } finally {
            OwnCapture.end()
            AudioDiag.vad = "—"
        }
    }

    private suspend fun captureWith(
        mic: MicSession, plan: TurnAudio.Plan, waitForSpeechMs: Long, endSilenceMs: Long,
        onLevel: (Float) -> Unit, onSpeechStart: () -> Unit, lowCheck: Boolean = false, ownPlayingAtStart: Boolean = false
    ): Attempt = coroutineScope {
        val rec = mic.rec
        val frame = RATE / 50
        val out = ByteArrayOutputStream()
        val pre = ArrayDeque<ByteArray>() // ۳۰۰ میلی‌ثانیه قبل از شروع صحبت هم نگه داشته می‌شود
        // ۲.۳۲.۱۶ §78: «قاب گفتار» = قاب قوی (بالای آستانه‌ی شروع)؛ voicedMs فقط این‌ها
        val preStrong = ArrayDeque<Boolean>()
        // ۲.۳۲.۱۶ §83: صدای پیوسته‌ی پس‌زمینه (آهنگ، تلویزیون) بعد از شروع «حرف»
        val bg = BackgroundAudio()
        var background = false
        // ۲.۳۲.۱۷ §90: سطح «شاید پس‌زمینه» فقط با سنجش صدای همان پنجره ضبط را می‌بندد
        val bgResult = java.util.concurrent.atomic.AtomicReference<Pair<BackgroundClose.Voice, String>?>(null)
        var bgProbing = false; var bgProbeAt = 0L; var bgCleared = false; var bgLevelWhy = ""; var bgWhy = ""
        // ۲.۳۲.۱۹ §101 (BackgroundRecheck): سنجش «نامطمئن» (بین مرز رد و پذیرش) دوباره روی پنجره‌ی ۳ ثانیه‌ای تازه
        var bgChecks = 0; var bgNextAt = 0L
        // ۲.۳۲.۲۳ §109 (OwnerTrack): با قفل روشن (CAM++) هر ۵۰۰ms آخرین ۱٫۵ ثانیه سنجیده می‌شود؛ صاحب گوشی شنیده شد و دیگر نیست ⇒ پایان ضبط
        // (صداهای اطراف ضبط را باز نگه نمی‌دارند) و فقط بخش صاحب گوشی به رونویسی می‌رود. روی پخش خود ولورا خاموش (صدای آلوده، مثل §90).
        val track = if (ownPlayingAtStart) null else try { ownerScorer?.invoke() } catch (_: Throwable) { null }
        // 2.32.39 §129: the live subtitle shows only words the owner track has scored as the owner's part
        OwnerTrackFeed.begin(track != null, System.currentTimeMillis())
        val marks = ArrayList<OwnerTrack.Mark>()
        val markQueue = java.util.concurrent.ConcurrentLinkedQueue<OwnerTrack.Mark>()
        val trackBusy = java.util.concurrent.atomic.AtomicBoolean(false)
        var trackAskedEnd = -1L
        var ownerKeep: Pair<Long, Long>? = null
        if (track != null) AudioDiag.log("turn", "owner track on (§109): ${OwnerTrack.SEG_MS}ms windows every ${OwnerTrack.HOP_MS}ms, accept=${"%.2f".format(java.util.Locale.US, track.accept)} reject=${"%.2f".format(java.util.Locale.US, track.reject)}")
        val buf = ShortArray(frame)
        // سطح نویز نوبت قبل (اگر تازه است) تا کالیبراسیون با صدای خود کاربر یا ته‌صدای دستیار خراب نشود؛
        // ولی وقتی هنوز پخشی شنیده می‌شود، نویز اتاقِ ساکت سقف کالیبراسیون نیست (وگرنه آهنگ «صحبت» حساب می‌شد)
        val now0 = System.currentTimeMillis()
        val prior = if (plan.trustPrior && now0 - lastNoiseAt < PRIOR_TTL_MS) lastNoise else 0.0
        val gate = VadGate(prior = prior, relative = true, hold = true)
        val dead = SilentCaptureDetector()
        val aec = if (plan.ownAec) OwnAecTap(rec, "turn") else null
        val playbackEnd = if (plan.playbackSafeEnd) PlaybackSpeechEnd() else null
        var speaking = false
        var speechMs = 0L; var silenceMs = 0L; var elapsed = 0L; var voicedMs = 0L
        val onset = SpeechOnset()
        val eos = if (endSilenceMs < 0) EndOfSpeech(prior = EndOfSpeech.learnedPause) else null
        var readErrors = 0
        var voicedSum = 0.0; var voicedN = 0
        var endReason = "timeout"
        // ۲.۲۵: منبع کم‌صدا (کف نزدیک صفر) در ۵۰۰ میلی‌ثانیه‌ی اول
        val low = if (lowCheck) LowSignalDetector() else null
        // ۲.۲۵: SNR از قاب‌های بلندِ پنجره‌ی شروع هم (قبلاً فقط بعد از شروع؛ حرف کوتاه snr=۰ «نامعلوم» می‌گرفت)
        val onsetLoud = ArrayDeque<Double>()
        // صدای خام (پیش از AEC): کف پیش از شروع و قاب‌های شروع حرف
        val rawPre = ArrayDeque<Double>()
        val rawOnset = ArrayDeque<Double>()
        var rawSnr = 0.0
        var onsetRms = 0.0
        // پخش‌کننده‌ی ولورا وسط حرف کاربر مکث کرد: پایان حرف با آستانه‌ی اتاق ساکت (PausedPlaybackGate)
        var pausedThr = 0.0
        // ۲.۳۲.۲: تا کجای صدای ضبط‌شده پخش‌کننده‌ی ولورا هنوز صدا داشت (بایت)
        var ownUntil = 0
        var warmHeldLogged = false
        // ۲.۳۲.۵: مکث آهنگ خود ولورا بعد از شواهد کافی گفتار
        var pauseGate: OwnEchoPause.Gate? = null
        AudioDiag.vad = "waiting"
        try {
            rec.startRecording()
            mic.logActive("turn")
            while (isActive) {
                val n = rec.read(buf, 0, frame)
                if (n <= 0) {
                    // خطای خواندن: elapsed جلو می‌رود تا حلقه بی‌پایان نشود
                    if (n < 0 && ++readErrors >= 25) throw Exception("میکروفون قطع شد ($n)")
                    elapsed += 20
                    if (dead.feed(0.0, 20) == SilentCaptureDetector.Verdict.DEAD && !speaking) return@coroutineScope Attempt(null, true)
                    if (!speaking && elapsed > waitForSpeechMs) { AudioDiag.log("turn", "no speech within ${waitForSpeechMs}ms"); return@coroutineScope Attempt(null, false) }
                    kotlinx.coroutines.delay(20)
                    continue
                }
                readErrors = 0
                elapsed += 20
                // میکروفون مرده با سیگنال خام سنجیده می‌شود (قبل از AEC)
                var raw = 0.0
                for (i in 0 until n) raw += buf[i].toDouble() * buf[i]
                val rawRms = sqrt(raw / n)
                if (!speaking && dead.feed(rawRms, 20) == SilentCaptureDetector.Verdict.DEAD) return@coroutineScope Attempt(null, true)
                if (!speaking && low?.feed(rawRms, 20) == LowSignalDetector.Verdict.LOW) return@coroutineScope Attempt(null, false, low = true, lowP90 = low?.p90 ?: 0.0)
                if (!speaking) { rawOnset.addLast(rawRms); if (rawOnset.size > 10) rawPre.addLast(rawOnset.removeFirst()); if (rawPre.size > 50) rawPre.removeFirst() }
                aec?.process(buf, n)
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = sqrt(sum / n)
                AudioDiag.mic("turn", rms)
                val bytes = ByteArray(n * 2)
                for (i in 0 until n) { bytes[2 * i] = (buf[i].toInt() and 0xff).toByte(); bytes[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }

                val gateLoud = gate.feed(rms, speaking)
                // بعد از مکث پخش وسط حرف: آستانه‌ی اتاق ساکت (نه آستانه‌ی آهنگ)
                val loud = if (pausedThr > 0) rms > pausedThr else gateLoud
                onLevel(((rms / ((if (pausedThr > 0) pausedThr else gate.threshold()) * 3)).toFloat()).coerceIn(0f, 1f))
                if (!speaking) { if (gateLoud) onsetLoud.addLast(rms) else onsetLoud.addLast(-1.0); if (onsetLoud.size > 10) onsetLoud.removeFirst() }

                if (!speaking) {
                    // اندروید میکروفون را بی‌صدا کرده (فقط صفر می‌رسد): به گفت‌وگو خبر بده تا دوباره نگهش دارد
                    if (gate.zeroMs >= SILENCED_MS) throw MicSilencedException()
                    pre.addLast(bytes); preStrong.addLast(gate.lastStrong && n == frame); if (pre.size > 15) { pre.removeFirst(); preStrong.removeFirst() }
                    // پنجره‌ای (۵ قاب بلند از ۱۰ قاب اخیر)، نه ۶ قاب پشت‌سرهم که با افت هجاها مدام صفر می‌شد
                    // ۲.۳۲.۴: روی آهنگ خود ولورا تا حذف پژواک آماده نشده، فقط صدای آشکارا بلندتر از آهنگ شروع حرف است
                    // (لاگ ۲.۳۲.۳، ۱۵:۰۴:۴۶: ۶۴۰ میلی‌ثانیه بعد از شروع ضبط، ERLE=0 و تأخیر قفل‌نشده؛ ته آهنگ «شروع حرف» شد، آهنگ مکث کرد و رونویسی خالی بود)
                    val warmPlayback = ownPlayingAtStart && aec != null && LocalPlayer.isPlaying()
                    val onsetOk = loud && AecWarmup.onsetAllowed(rms, gate.threshold(), warmPlayback, aec?.onsetReady == true)
                    if (loud && !onsetOk && !warmHeldLogged) { warmHeldLogged = true; AudioDiag.log("turn", "onset held: own AEC not converged yet (rms=${rms.toInt()} < ${(gate.threshold() * AecWarmup.FACTOR).toInt()}) — music echo, not speech") }
                    if (onset.feed(onsetOk)) {
                        speaking = true; speechMs = 100; voicedMs = 20L * preStrong.count { it }; eos?.feed(true, 100)
                        // ۲.۳۲.۵: روی آهنگ خود ولورا، مکث فقط بعد از شواهد گفتار (OwnEchoPause)، نه با اولین قاب بلند
                        if (ownPlayingAtStart && LocalPlayer.isPlaying()) pauseGate = OwnEchoPause.Gate() else onSpeechStart()
                        pre.forEach { out.write(it); tap(it) }; pre.clear()
                        preStrong.clear()
                        if (ownPlayingAtStart && LocalPlayer.isPlaying()) ownUntil = out.size()
                        for (v in onsetLoud) if (v > 0) { voicedSum += v; voicedN++ }
                        onsetRms = onsetLoud.filter { it > 0 }.let { if (it.isEmpty()) rms else it.average() }
                        val rawFloor = if (rawPre.size >= 5) rawPre.sorted()[rawPre.size / 4] else 0.0
                        val rawOn = rawOnset.sorted().let { if (it.isEmpty()) 0.0 else it[(it.size * 3) / 4] }
                        rawSnr = if (rawFloor > 1.0) rawOn / rawFloor else 0.0
                        AudioDiag.vad = "speech"
                        AudioDiag.log("turn", "speech onset at ${elapsed}ms (noise=${gate.noise.toInt()} thr=${gate.threshold().toInt()} rms=${rms.toInt()} prior=${prior.toInt()})")
                    }
                    if (elapsed > waitForSpeechMs) { AudioDiag.log("turn", "no speech within ${waitForSpeechMs}ms (noise=${gate.noise.toInt()} thr=${gate.threshold().toInt()} peak=${dead.peak.toInt()})"); return@coroutineScope Attempt(null, false) }
                } else {
                    out.write(bytes); tap(bytes)
                    val strongNow = (if (pausedThr > 0) rms > pausedThr else gate.lastStrong) && n == frame
                    if (ownPlayingAtStart && LocalPlayer.isPlaying()) ownUntil = out.size()
                    // ۲.۲۵: پخش‌کننده‌ی ولورا برای شنیدن همین حرف مکث کرد → کف صدا دیگر آهنگ نیست
                    if (pausedThr == 0.0 && ownPlayingAtStart && plan.playbackSafeEnd && elapsed % 100 == 0L && !LocalPlayer.isPlaying()) {
                        val pn = if (System.currentTimeMillis() - lastNoiseAt < PRIOR_TTL_MS) lastNoise else 0.0
                        pausedThr = PausedPlaybackGate.threshold(pn, onsetRms)
                        AudioDiag.log("turn", "own playback paused mid-speech → end-of-speech threshold ${pausedThr.toInt()} (was ${gate.threshold().toInt()}, onset rms=${onsetRms.toInt()})")
                    }
                    val loudNow = if (pausedThr > 0) rms > pausedThr else loud
                    pauseGate?.let { pg ->
                        if (!pg.fired && pg.feed(OwnEchoPause.voicedEvidence(loudNow, BargeVad.zcr(buf, n), rms, rawRms), 20)) {
                            AudioDiag.log("turn", "speech evidence ${pg.evidenceMs}ms over own playback → pausing it now")
                            onSpeechStart()
                        }
                    }
                    // SNR فقط با قاب‌های پیش از مکث پخش (نسبت به کف آهنگ معنی دارد)
                    // ۲.۳۲.۱۶ §78: voicedMs فقط قاب‌های قوی (همان «قاب گفتار» سنجش صدا)؛ قاب پل (§77) ضبط را باز نگه می‌دارد ولی گفتار شمرده نمی‌شود
                    voicedMs = VoicedCount.add(voicedMs, strongNow)
                    if (loudNow) { silenceMs = 0; speechMs += 20; if (pausedThr == 0.0) { voicedSum += rms; voicedN++ } } else silenceMs += 20
                    // روی پخشی که هنوز شنیده می‌شود: پایان با افت سطح نسبت به گوینده هم
                    if (pausedThr == 0.0 && playbackEnd != null && playbackEnd.feed(rms, loudNow, 20)) { endReason = "level drop over playback"; break }
                    // مکث‌های کوتاه وسط جمله قطع نمی‌کند؛ پایان تطبیقی (EndOfSpeech)
                    if (track != null) {
                        // §109: سطح «شاید پس‌زمینه» (§83) فقط ورودی تصمیم پنجره‌ها است؛ سنجش کل پنجره‌ی ۳ ثانیه‌ای (§90/§101) کنار می‌رود
                        val levelBg = pausedThr == 0.0 && bg.feed(rms, gate.noise)
                        val audioMs = out.size() / 32L
                        if (OwnerTrack.due(audioMs, trackAskedEnd, trackBusy.get())) {
                            trackAskedEnd = audioMs
                            val all = out.toByteArray()
                            val win = ReplayGuard.pcm16(all.copyOfRange(maxOf(0, all.size - OwnerTrack.SEG_MS * 32), all.size))
                            // 2.32.44 §142: the voice is scored on the last SEG_MS of SOUND, not of capture time — a transport gap (§140) is not
                            // audio, so on a source that inserts them a capture-time window held only ≈ 1.1 s of speech (see OwnerTrack.window).
                            // The window's level (the «gone» test and the kept range) stays the capture-time window's, as before.
                            val voiceWin = OwnerTrack.window(ReplayGuard.pcm16(all.copyOfRange(maxOf(0, all.size - OwnerTrack.LOOKBACK_MS * 32), all.size)))
                            val endMs = audioMs
                            trackBusy.set(true)
                            Thread {
                                val sc = try { track.score(voiceWin) } catch (_: Throwable) { Double.NaN }
                                OwnerTrack.classify(sc, track.accept, track.reject)?.let { markQueue.add(OwnerTrack.Mark(endMs, sc, it, OwnerTrack.level(win))) }
                                trackBusy.set(false)
                            }.apply { name = "owner-track" }.start()
                        }
                        var fresh = false
                        while (true) { val m = markQueue.poll() ?: break; marks.add(m); fresh = true }
                        if (fresh) {
                            OwnerTrackFeed.publish(marks.toList())
                            val td = OwnerTrack.decide(marks, levelBg)
                            if (td.d == OwnerTrack.D.OWNER_ENDED) {
                                ownerKeep = td.keepFromMs to td.keepToMs
                                endReason = "owner finished (§109: ${td.why}; kept ${td.keepFromMs}–${td.keepToMs}ms)"
                                AudioDiag.log("turn", "owner track windows: ${OwnerTrack.trail(marks)}")
                                break
                            }
                            if (td.d == OwnerTrack.D.BACKGROUND) {
                                bgWhy = "other (owner track §109: ${td.why})"
                                background = true; endReason = "background audio (${bg.why()}; voice: $bgWhy)"
                                AudioDiag.log("turn", "owner track windows: ${OwnerTrack.trail(marks)}")
                                break
                            }
                        }
                    }
                    val bgLevel = track == null && pausedThr == 0.0 && !ownPlayingAtStart && !bgCleared && bg.feed(rms, gate.noise)
                    if (bgLevel && !bgProbing && elapsed >= bgNextAt) {
                        bgLevelWhy = bg.why()
                        val probe = backgroundProbe
                        if (probe == null) {
                            bgCleared = true; bgWhy = "no voice check available → kept listening"
                            AudioDiag.log("turn", "background-like level ($bgLevelWhy) but no voice check available → keep listening (§90)")
                        } else {
                            val all = out.toByteArray()
                            val win = all.copyOfRange(maxOf(0, all.size - BackgroundAudio.WINDOW_MS * 32), all.size)
                            bgProbing = true; bgProbeAt = elapsed; bgResult.set(null)
                            Thread { bgResult.set(try { probe(win) } catch (t: Throwable) { BackgroundClose.Voice.UNKNOWN to "check failed (${t.javaClass.simpleName})" }) }.apply { name = "bg-voice-check" }.start()
                        }
                    }
                    if (bgProbing) {
                        val r = bgResult.get()
                        if (r != null || elapsed - bgProbeAt > BackgroundClose.PROBE_TIMEOUT_MS) {
                            bgProbing = false
                            val v = r?.first ?: BackgroundClose.Voice.UNKNOWN
                            bgWhy = "${v.name.lowercase()} (${r?.second ?: "voice check not ready in ${BackgroundClose.PROBE_TIMEOUT_MS}ms"})"
                            bgChecks++
                            when (BackgroundRecheck.next(v, bgChecks)) {
                                BackgroundRecheck.D.CLOSE -> { background = true; endReason = "background audio ($bgLevelWhy; voice: $bgWhy)"; break }
                                BackgroundRecheck.D.CHECK_AGAIN -> {
                                    bgNextAt = bgProbeAt + BackgroundAudio.WINDOW_MS
                                    AudioDiag.log("turn", "background-like level ($bgLevelWhy) but voice check is unsure: $bgWhy → keep listening, check again on the next ${BackgroundAudio.WINDOW_MS}ms window (check $bgChecks of ${BackgroundRecheck.MAX_CHECKS}, §101)")
                                }
                                BackgroundRecheck.D.STOP_CHECKING -> {
                                    bgCleared = true
                                    AudioDiag.log("turn", "background-like level ($bgLevelWhy) but voice check says $bgWhy → keep listening, not checked again in this capture (§90/§101)")
                                }
                            }
                        }
                    }
                    if (eos != null) { if (eos.feed(loudNow, 20)) { EndOfSpeech.learn(eos.longestResumedPause); endReason = "silence"; break } }
                    else {
                        val needed = if (speechMs > 4000) endSilenceMs + 300 else endSilenceMs
                        if (silenceMs >= needed) { endReason = "silence"; break }
                    }
                    if (elapsed > plan.maxMs) { endReason = "max ${plan.maxMs}ms"; break }
                }
            }
            // hark-fixes: حلقه با لغو (دکمه‌ی کارت تأیید، پایان گفت‌وگو) تمام شد، نه با پایان انتظار؛ لاگ قبلاً «timeout» بعد از ۱ تا ۳ ثانیه می‌نوشت
            if (!isActive && endReason == "timeout") endReason = "cancelled"
        } finally {
            // نویز برای نوبت بعد، با سقف رشد (NoisePrior)؛ نویزِ روی پخش برای نوبت بعد (بی‌موزیک) ذخیره نمی‌شود
            if (plan.trustPrior && gate.calibrated && gate.floor > 0 && gate.floor < 3000) {
                val prev = if (now0 - lastNoiseAt < PRIOR_TTL_MS) lastNoise else 0.0
                lastNoise = NoisePrior.next(prev, gate.floor); lastNoiseAt = System.currentTimeMillis()
            }
            AudioDiag.vad = "—"
        }
        pauseGate?.takeIf { !it.fired }?.let { AudioDiag.log("turn", "own playback NOT paused: only ${it.evidenceMs}ms speech evidence (< ${OwnEchoPause.PAUSE_VOICED_MS}ms) — likely its own echo") }
        val snr = if (voicedN > 0 && gate.floor > 0) (voicedSum / voicedN) / gate.floor else 0.0
        val erle = if (aec != null && aec.used) aec.erleDb else Double.NaN
        AudioDiag.log("turn", "capture end: $endReason, ${out.size() / 32}ms audio, voiced=${voicedMs}ms snr=${"%.1f".format(snr)} rawSnr=${"%.1f".format(rawSnr)}" +
            "${if (pausedThr > 0) " pausedThr=${pausedThr.toInt()}" else ""}${if (aec != null) " aec=" + aec.summary() else ""}")
        val endWait = if (endReason == "silence") silenceMs.coerceAtLeast(eos?.silenceMs?.toLong() ?: 0L) else 0L
        if (track != null && ownerKeep == null && !background && marks.isNotEmpty()) AudioDiag.log("turn", "owner track windows: ${OwnerTrack.trail(marks)}")
        // §109: فقط بخش صاحب گوشی (پایان آخرین پنجره‌ای که بی صاحب گوشی نبود) به رونویسی و سنجش صدا می‌رود
        val pcmAll = out.toByteArray()
        val pcmOut = ownerKeep?.let { (a, z) ->
            val from = (a * 32).toInt().coerceIn(0, pcmAll.size) and 1.inv()
            val to = (z * 32).toInt().coerceIn(from, pcmAll.size) and 1.inv()
            pcmAll.copyOfRange(from, to)
        } ?: pcmAll
        if (ownerKeep != null) { voicedMs = minOf(voicedMs, pcmOut.size / 32L); AudioDiag.log("turn", "owner part only (§109): ${pcmAll.size / 32}ms → ${pcmOut.size / 32}ms to STT and the voice check") }
        // 2.32.45 §143: STT hears only the owner's part of the kept range — the A/U windows after the owner's last OWNER window (and the quiet tail after
        // the owner's last loud frame, 0.35 × owner level + 300 ms) are dropped
        // from the STT audio (OwnerTrack.sttSpan); the voice check keeps pcmOut as before. Unsure ⇒ null (STT gets pcmOut).
        val sttOut: ByteArray? = ownerKeep?.let { k ->
            val (a, z) = OwnerTrack.sttSpan(marks, k, pcm = ReplayGuard.pcm16(pcmAll))
            if (a == k.first && z == k.second) null else {
                val from = (a * 32).toInt().coerceIn(0, pcmAll.size) and 1.inv()
                val to = (z * 32).toInt().coerceIn(from, pcmAll.size) and 1.inv()
                pcmAll.copyOfRange(from, to).also { AudioDiag.log("turn", "STT input = owner's audio only (§143): kept ${k.first}–${k.second}ms → STT $a–${z}ms (voice check keeps ${k.first}–${k.second}ms)") }
            }
        }
        // 2.32.43 (owner 2026-12-24, §109 on API 30): emulator CI only (SttDump gate: emulator kernel AND debug.velora.sttdump=1) — what this
        // capture really heard (all), what went on (kept) and every CAM++ input of the owner track, with the windows' marks. No-op on a phone.
        try {
            if (SttDump.on()) SttDump.saveFiles(DastyarApp.app, "turn", mapOf("all.wav" to wav(pcmAll), "kept.wav" to wav(pcmOut)) + (sttOut?.let { mapOf("sttspan.wav" to wav(it)) } ?: emptyMap()),
                "capture end: $endReason\nall=${pcmAll.size / 32}ms kept=${pcmOut.size / 32}ms keep=${ownerKeep?.let { "${it.first}-${it.second}" } ?: "whole"} " +
                    "speaking=$speaking voiced=${voicedMs}ms track=${track != null}\nmarks: ${OwnerTrack.trail(marks)}\n" +
                    "window = the last ${OwnerTrack.SEG_MS}ms of sound (all.wav without §140 gaps, §142) ending at each mark (ms); CAM++ inputs in cam.txt (kind whole = owner-track window " +
                    "after §140, voiced = SpeechSpan.voiced turn/enrol check)\n", withCams = true)
        } catch (_: Throwable) {}
        Attempt(if (!speaking || pcmOut.size < RATE / 2) null else Result(pcmOut, voicedMs, snr, erle, rawSnr).also {
            it.ownAudioMs = ownUntil / 32L; it.endSilenceMs = endWait; it.backgroundWhy = bgWhy
            it.background = background
            it.otherVoices = ownerKeep != null
            it.sttPcm = sttOut
            if (ownUntil > 0) AudioDiag.log("turn", "own playback audible in the first ${ownUntil / 32}ms of this turn (excluded from the voice check)")
        }, false)
    }

    /**
     * Barge-in: وقتی دستیار حرف می‌زند، با VOICE_COMMUNICATION + حذف پژواک گوش می‌دهد.
     * اگر صحبت کاربر تأیید شد، onBargeIn صدا زده می‌شود (صدای دستیار فوراً قطع می‌شود) و همین ضبط تا پایان حرف کاربر ادامه پیدا می‌کند.
     * null یعنی دستیار حرفش را تمام کرد و کسی وسطش حرف نزد (یا AEC/میکروفون در دسترس نبود).
     * @param needAec اگر true و گوشی AEC نداشته باشد، اصلاً گوش نمی‌دهد (روی بلندگو بدون AEC امن نیست).
     */
    @SuppressLint("MissingPermission")
    suspend fun bargeIn(
        stillSpeaking: () -> Boolean,
        onBargeIn: () -> Unit,
        needAec: Boolean,
        endSilenceMs: Long = 1300,
        maxMs: Long = 30000,
        onLevel: (Float) -> Unit = {},
        /** شروع احتمالی حرف کاربر (صدای ولورا فوراً آرام شود) / لغو آن (صدا برگردد) */
        onOnset: () -> Unit = {},
        onCancel: () -> Unit = {},
        /** RMS پخشِ همین لحظه‌ی ولورا (مرجع رد صدای خودش)، ‎-1 نامعلوم */
        playbackRef: () -> Double = { -1.0 },
        /** ۲.۲۴ گفت‌وگوی هم‌زمان: پارامترهای VAD (null = همان رفتار قدیمی barge-in بعد از جواب) */
        gate: DuplexPolicy.Gate? = null,
        /** ۲.۲۵.۱: برای انتخاب منبع گفت‌وگوی هم‌زمان ([BargeMic]) */
        onSpeaker: Boolean = true,
        haveRef: Boolean = false
    ): Result? {
        if (gate != null) return duplexListen(stillSpeaking, onBargeIn, needAec, maxMs, onLevel, onOnset, onCancel, playbackRef, gate, onSpeaker, haveRef)
        return legacyBargeIn(stillSpeaking, onBargeIn, needAec, endSilenceMs, maxMs, onLevel, onOnset, onCancel, playbackRef)
    }

    @SuppressLint("MissingPermission")
    private suspend fun legacyBargeIn(
        stillSpeaking: () -> Boolean, onBargeIn: () -> Unit, needAec: Boolean, endSilenceMs: Long, maxMs: Long,
        onLevel: (Float) -> Unit, onOnset: () -> Unit, onCancel: () -> Unit, playbackRef: () -> Double
    ): Result? = withContext(Dispatchers.IO) {
        val gate: DuplexPolicy.Gate? = null
        // روی بلندگو بدون AEC فقط وقتی مرجع پخش (PCM) در دست است گوش می‌دهیم
        if (needAec && !AcousticEchoCanceler.isAvailable() && playbackRef() < 0) return@withContext null
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val frame = RATE / 50
        // ۲.۳۱: سازنده‌ی AudioRecord ممکن است پرتاب کند (اجازه‌ی میکروفون گرفته شده، بافر نامعتبر) — مسیر پشتیبان نباید سرویس را بکشد
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, frame * 2 * 10))
        } catch (e: Throwable) {
            AudioDiag.log("barge", "VOICE_COMMUNICATION open threw ${e.javaClass.simpleName} → no barge-in this time"); null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            // ۲.۲۵: قبلاً بی‌صدا null می‌داد و حلقه‌ی گفت‌وگوی هم‌زمان هر ۶۰ میلی‌ثانیه دوباره امتحان می‌کرد (هیچ ردی در لاگ نبود)
            val now = System.currentTimeMillis()
            if (now - bargeOpenFailLoggedAt > 5000) { bargeOpenFailLoggedAt = now; AudioDiag.log("barge-vad", "VOICE_COMMUNICATION would not open (mic busy?) → no barge-in this time") }
            return@withContext null
        }
        val aec = if (AcousticEchoCanceler.isAvailable()) try { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) { null } else null
        if (needAec && aec == null && playbackRef() < 0) { rec.release(); return@withContext null }
        val ns = if (NoiseSuppressor.isAvailable()) try { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) { null } else null
        // رد صدای خود ولورا با مرجع پخش (OwnVoiceGate)؛ روی بلندگو حاشیه‌ی بیشتر
        val det = if (gate != null) OwnVoiceGate(needMs = gate.needMs, onsetMs = gate.onsetMs, minAbs = gate.minAbs, echoMargin = gate.echoMargin, strictWhenNoRef = gate.strictWhenNoRef)
            else OwnVoiceGate(echoMargin = if (needAec) (if (aec != null) 2.2 else 3.0) else 1.5, strictWhenNoRef = needAec)
        val eos = EndOfSpeech(prior = EndOfSpeech.learnedPause)
        val pre = ArrayDeque<ByteArray>()   // ۴۰۰ میلی‌ثانیه‌ی قبل از تأیید (شروع حرف کاربر)
        val out = ByteArrayOutputStream()
        val buf = ShortArray(frame)
        var triggered = false
        var silenceMs = 0L; var afterMs = 0L; var readErrors = 0
        // بعد از قطع صدای دستیار، پایان حرف با سطح نویز نوبت قبل سنجیده می‌شود
        val endThr = if (lastNoise > 0 && System.currentTimeMillis() - lastNoiseAt < PRIOR_TTL_MS) maxOf(lastNoise * 2.6, 320.0) else 500.0
        val ownAec = OwnAecTap(rec, "barge")
        // ۲.۲۴: پژواک صدای خود ولورا با PCM همان TTS (NLMS)، علاوه بر AEC گوشی
        val ttsAec = OwnAecTap(rec, "barge-tts", TtsEchoReference)
        var voiced = 0L
        // ۲.۲۵: آمار و رخدادهای VAD (هر ۲ ثانیه یک خط، حداکثر ۳۰ رخداد در هر باز شدن)
        val stats = BargeStats()
        var events = 0
        val tag = if (gate != null) "barge-vad" else "barge"
        val endWhy = "assistant stopped speaking"
        AudioDiag.log(tag, "listening (VOICE_COMMUNICATION aec=${aec != null} ns=${ns != null}) needMs=${det.needMs} onsetMs=${det.onsetMs} minAbs=${det.minAbs.toInt()} " +
            "margin=${"%.1f".format(gate?.echoMargin ?: 0.0)} strictNoRef=${gate?.strictWhenNoRef}")
        OwnCapture.begin()
        bargeOpen = true
        try {
            try { rec.startRecording() } catch (e: IllegalStateException) { AudioDiag.log(tag, "startRecording failed (mic busy?) → no barge-in this time"); return@withContext null }
            while (isActive) {
                if (!triggered && !stillSpeaking()) { AudioDiag.log(tag, "end: $endWhy, ${stats.summary()}"); return@withContext null }
                val n = rec.read(buf, 0, frame)
                if (n <= 0) {
                    // مثل record(): خطای خواندن هم زمان را جلو می‌برد تا حلقه بی‌پایان نشود
                    if (n < 0 && ++readErrors >= 25) break
                    if (triggered) { afterMs += 20; if (afterMs > maxMs) break }
                    kotlinx.coroutines.delay(20)
                    continue
                }
                readErrors = 0
                // اگر پخش‌کننده‌ی ولورا هم‌زمان از بلندگو پخش می‌کند، پژواکش با مرجع دقیق کم می‌شود
                ownAec.process(buf, n)
                ttsAec.process(buf, n)
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = sqrt(sum / n)
                val bytes = ByteArray(n * 2)
                for (i in 0 until n) { bytes[2 * i] = (buf[i].toInt() and 0xff).toByte(); bytes[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }
                if (!triggered) {
                    pre.addLast(bytes); if (pre.size > 20) pre.removeFirst()
                    val ref = playbackRef()
                    val thrNow = det.threshold(ref)
                    val erleNow = if (ttsAec.used) ttsAec.erleDb else if (ownAec.used) ownAec.erleDb else null
                    if (stats.feed(rms, ref, thrNow)) AudioDiag.log(tag, "stats ${stats.window(det.coupling(), det.floor(), erleNow)}")
                    val ev = if (selfHold(ref)) OwnVoiceGate.Event.NONE else det.feed(rms, ref)
                    if (ev != OwnVoiceGate.Event.NONE && events++ < 30)
                        AudioDiag.log(tag, "candidate ${ev.name.lowercase()} rms=${rms.toInt()} thr=${thrNow.toInt()} ref=${ref.toInt()} run=${det.runMs}ms" +
                            " coupling=${"%.2f".format(det.coupling())}${if (erleNow != null) " ERLE=${"%.1f".format(erleNow)}dB" else ""}")
                    when (ev) {
                        OwnVoiceGate.Event.ONSET -> { stats.onsets++; onOnset() }
                        OwnVoiceGate.Event.CANCEL -> { stats.cancels++; onCancel() }
                        OwnVoiceGate.Event.CONFIRMED -> {
                            triggered = true
                            onBargeIn()
                            pre.forEach { out.write(it) }; pre.clear()
                            eos.feed(true, det.runMs)
                            voiced = det.runMs.toLong()
                            AudioDiag.log(tag, "decision: barge-in confirmed after ${det.runMs}ms (${stats.summary()})${if (ttsAec.used) " TTS AEC ${ttsAec.summary()}" else ""}")
                        }
                        OwnVoiceGate.Event.NONE -> {}
                    }
                } else {
                    out.write(bytes); afterMs += 20
                    onLevel(((rms / (endThr * 3)).toFloat()).coerceIn(0f, 1f))
                    if (rms > endThr) { silenceMs = 0; voiced += 20 } else silenceMs += 20
                    if (eos.feed(rms > endThr, 20) && afterMs >= 600) { EndOfSpeech.learn(eos.longestResumedPause); break }
                    if (afterMs > maxMs) break
                }
            }
        } finally {
            bargeOpen = false
            OwnCapture.end()
            try { rec.stop() } catch (_: Exception) {}
            rec.release(); ns?.release(); aec?.release()
        }
        if (!triggered || out.size() < RATE / 2) null else Result(out.toByteArray(), voiced)
    }

    /**
     * ۲.۲۵.۱ گفت‌وگوی هم‌زمان: منبع از [BargeMic] (با مرجع PCM: VOICE_RECOGNITION/MIC بدون AEC/NS گوشی + NLMS خودمان)،
     * تشخیص با قاعده‌ی پنجره‌ای [BargeVad] روی ته‌مانده‌ی بعد از NLMS. همه‌ی تصمیم‌ها در «عیب‌یابی صدا» (barge-vad).
     * Gemini Live این‌جا فقط TTS است (متن → صدا، بی‌میکروفون)، پس VAD/وقفه‌ی خود Live در دسترس نیست؛ فرستادن میکروفون خام
     * به Live پژواک ولورا را هم به آن می‌داد.
     */
    @SuppressLint("MissingPermission")
    private suspend fun duplexListen(
        stillSpeaking: () -> Boolean, onBargeIn: () -> Unit, needAec: Boolean, maxMs: Long,
        onLevel: (Float) -> Unit, onOnset: () -> Unit, onCancel: () -> Unit, playbackRef: () -> Double,
        gate: DuplexPolicy.Gate, onSpeaker: Boolean, haveRef: Boolean
    ): Result? = withContext(Dispatchers.IO) {
        var heldLogged = false
        val ownAecPref = try { DastyarApp.app.prefs.ownAec } catch (_: Throwable) { true }
        val plan = BargeMic.plan(onSpeaker, haveRef, ownAecPref)
        if (plan.platformEffects && needAec && !AcousticEchoCanceler.isAvailable() && playbackRef() < 0) return@withContext null
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val frame = RATE / 50
        // منبع‌هایی که روی این گوشی فقط صفر دادند ته صف (MicPolicy)؛ جلوه‌ها بعد از باز شدن، بسته به منبع
        val session = MicSession.open(MicPolicy.ordered(plan.sources), RATE, maxOf(minBuf, frame * 2 * 10), agc = false, ns = false, aec = false)
        if (session == null) {
            val now = System.currentTimeMillis()
            if (now - bargeOpenFailLoggedAt > 5000) { bargeOpenFailLoggedAt = now; AudioDiag.log("barge-vad", "no barge mic would open (${plan.sources.joinToString("/") { BargeMic.name(it) }}; mic busy?) → no barge-in this time") }
            return@withContext null
        }
        val rec = session.rec
        val src = session.source
        val fx = plan.effectsFor(src)
        // ۲.۲۵.۲: AEC گوشی روی همین منبع بی‌جلوه (VOICE_RECOGNITION/MIC) به‌عنوان گزینه؛ AecArbiter با ERLE مؤثر انتخاب می‌کند
        val arbiterOn = !fx && haveRef && onSpeaker && ownAecPref
        val arb = if (arbiterOn) AecArbiter.shared.choose(platformAecPref(), AcousticEchoCanceler.isAvailable()) else AecArbiter.Mode.OWN
        val aec = if ((fx || arb == AecArbiter.Mode.PLATFORM) && AcousticEchoCanceler.isAvailable()) try { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) { null } else null
        val arbMode = if (arb == AecArbiter.Mode.PLATFORM && aec == null) AecArbiter.Mode.OWN else arb
        val ns = if (fx && NoiseSuppressor.isAvailable()) try { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } } catch (_: Exception) { null } else null
        if (fx && needAec && aec == null && playbackRef() < 0) { session.release(); return@withContext null }
        val vad = BargeVad(minAbs = BargeMic.minAbs(src, onSpeaker), strictWhenNoRef = gate.strictWhenNoRef)
        val eos = EndOfSpeech(prior = EndOfSpeech.learnedPause)
        val pre = ArrayDeque<ByteArray>()
        val out = ByteArrayOutputStream()
        val buf = ShortArray(frame)
        var triggered = false
        var afterMs = 0L; var readErrors = 0; var zeroFrames = 0
        val endThr = if (lastNoise > 0 && System.currentTimeMillis() - lastNoiseAt < PRIOR_TTL_MS) maxOf(lastNoise * 2.6, 320.0) else 500.0
        // حافظه‌ی AEC جدا برای هر حالت (مسیر پژواک با AEC گوشی فرق دارد)
        val variant = if (arbMode == AecArbiter.Mode.PLATFORM) ":platform" else ""
        val ownAec = OwnAecTap(rec, "barge", variant = variant)
        val ttsAec = OwnAecTap(rec, "barge-tts", TtsEchoReference, variant = variant)
        var voiced = 0L
        val stats = BargeStats()
        var events = 0
        var onsetAt = 0L
        var vosk: VoskTap? = null
        var voskText = ""
        var iend: InterruptEnd? = null
        var featureFrames = 0; var energyFrames = 0
        val tag = "barge-vad"
        AudioDiag.log(tag, "listening (${BargeMic.name(src)} aec=${aec != null} ns=${ns != null} ownNLMS=${ownAecPref}) rule=${vad.needVoicedMs}ms voiced in ${vad.windowMs}ms " +
            "onset=${vad.onsetVoicedMs}ms hangover=${vad.hangoverMs}ms minAbs=${vad.minAbs.toInt()} echoK=${"%.1f".format(vad.echoK)} — ${plan.why}; gemini-live VAD n/a (TTS-only session)" +
            (if (arbiterOn) "; AEC mode=${arbMode.name.lowercase()} (${AecArbiter.shared.why})" else ""))
        OwnCapture.begin()
        bargeOpen = true
        try {
            rec.startRecording()
            while (isActive) {
                if (!triggered && !stillSpeaking()) { AudioDiag.log(tag, "end: assistant stopped speaking, ${stats.summary()}"); return@withContext null }
                val n = rec.read(buf, 0, frame)
                if (n <= 0) {
                    if (n < 0 && ++readErrors >= 25) break
                    if (triggered) { afterMs += 20; if (afterMs > maxMs) break }
                    kotlinx.coroutines.delay(20)
                    continue
                }
                readErrors = 0
                var rawSum = 0.0
                for (i in 0 until n) rawSum += buf[i].toDouble() * buf[i]
                val raw = sqrt(rawSum / n)
                // منبعی که فقط صفر می‌دهد (اندروید بی‌صدایش کرده): دفعه‌ی بعد منبع دیگر
                if (raw < 1.0) { if (++zeroFrames == 50 && src != BargeMic.VOICE_COMMUNICATION) { MicPolicy.markDead(src); AudioDiag.log(tag, "${BargeMic.name(src)} gives digital silence → next source next time"); break } } else zeroFrames = 0
                ownAec.process(buf, n)
                ttsAec.process(buf, n)
                var sum = 0.0
                for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                val rms = sqrt(sum / n)
                val bytes = ByteArray(n * 2)
                for (i in 0 until n) { bytes[2 * i] = (buf[i].toInt() and 0xff).toByte(); bytes[2 * i + 1] = (buf[i].toInt() shr 8).toByte() }
                if (!triggered) {
                    pre.addLast(bytes); if (pre.size > 20) pre.removeFirst()
                    val ref = playbackRef()
                    val thrNow = vad.threshold(ref)
                    val erleNow = if (ttsAec.used) ttsAec.erleDb else if (ownAec.used) ownAec.erleDb else null
                    if (stats.feed(rms, ref, thrNow)) AudioDiag.log(tag, "stats ${stats.window(vad.coupling(), vad.floor(), erleNow)} raw=${raw.toInt()} echoRatio=${"%.2f".format(vad.echoRatio())}")
                    // ۲.۲۵.۲: ERLE و حکم ویژگی‌های طیفی/زیروبم در هر قاب (BargeVad با ERLE کم به حالت FEATURE می‌رود)
                    val near = if (ttsAec.used) ttsAec.nearEndNow() else if (ownAec.used) ownAec.nearEndNow() else null
                    val f = BargeVad.Frame(rms, raw, ref, BargeVad.zcr(buf, n), ttsAec.used || ownAec.used, erleNow ?: Double.NaN, near)
                    // ۲.۳۲.۶ (A): صدای خود ولورا که در مرجع نیست (امضای «پایان کار») یا ۸۰۰ میلی‌ثانیه‌ی اول حرفش بی مرجع زنده: شروع حرف پذیرفته نمی‌شود
                    val held = selfHold(ref)
                    if (held && !heldLogged) { heldLogged = true; AudioDiag.log(tag, "onset hold: Velora's own sound (earcon ${Sounds.ownSoundUntil.let { u -> if (u <= 0L) "none" else "until +${u - System.currentTimeMillis()}ms" }}, ref=${ref.toInt()}, speaking ${try { System.currentTimeMillis() - DastyarApp.app.speaker.speakStartedAt } catch (_: Throwable) { -1 }}ms) → no barge-in yet") }
                    val ev = if (held) BargeVad.Event.NONE else vad.feed(f)
                    if (ref > BargeVad.REF_ACTIVE) { if (vad.lastMode == BargeVad.Mode.FEATURE) featureFrames++ else energyFrames++ }
                    if (ev != BargeVad.Event.NONE && events++ < 30)
                        AudioDiag.log(tag, "candidate ${ev.name.lowercase()} rms=${rms.toInt()} raw=${raw.toInt()} thr=${thrNow.toInt()} ref=${ref.toInt()} voiced=${vad.voicedMs}ms/${vad.windowMs}ms " +
                            "zcr=${"%.2f".format(f.zcr)} coupling=${"%.2f".format(vad.coupling())}${if (erleNow != null) " ERLE=${"%.1f".format(erleNow)}dB" else ""} mode=${vad.lastMode.name.lowercase()}" +
                            (if (near != null) " nearEnd=$near aligned=${if (ttsAec.used) ttsAec.delayKnown else ownAec.delayKnown}" else "") +
                            (if (ev == BargeVad.Event.CANCEL) " (no voiced frame for ${vad.hangoverMs}ms; last reject=${vad.lastReject})" else ""))
                    when (ev) {
                        BargeVad.Event.ONSET -> { stats.onsets++; onsetAt = System.currentTimeMillis() - vad.sinceOnsetMs; onOnset() }
                        BargeVad.Event.CANCEL -> { stats.cancels++; onCancel() }
                        BargeVad.Event.CONFIRMED -> {
                            triggered = true
                            onBargeIn()
                            // ۲.۲۵.۲: کلمه‌های Vosk از همین لحظه (با پیش‌صدای ۴۰۰ میلی‌ثانیه‌ای) برای پایان ضبط و «حرف واقعی یا نویز»
                            vosk = VoskTap.open()
                            pre.forEach { out.write(it); vosk?.feed(it) }; pre.clear()
                            iend = InterruptEnd(vosk != null, minOf(maxMs, InterruptEnd.MAX_MS.toLong()).toInt())
                            eos.feed(true, vad.voicedMs)
                            voiced = vad.voicedMs.toLong()
                            val lat = if (onsetAt > 0) System.currentTimeMillis() - onsetAt else -1
                            AudioDiag.log(tag, "decision: barge-in confirmed (${vad.voicedMs}ms voiced within ${vad.windowMs}ms, ${lat}ms after speech onset) on ${BargeMic.name(src)} " +
                                "mode=${vad.lastMode.name.lowercase()} ERLE=${if (erleNow != null) "%.1f".format(erleNow) + "dB" else "—"}${if (arbiterOn) " aec=${arbMode.name.lowercase()}" else ""} " +
                                "(${stats.summary()})${if (ttsAec.used) " TTS AEC ${ttsAec.summary()}" else ""}")
                        }
                        BargeVad.Event.NONE -> {}
                    }
                } else {
                    out.write(bytes); afterMs += 20
                    onLevel(((rms / (endThr * 3)).toFloat()).coerceIn(0f, 1f))
                    if (rms > endThr) voiced += 20
                    vosk?.let { v -> v.feed(buf, n); iend?.words(v.words()) }
                    val energyEnd = eos.feed(rms > endThr, 20) && afterMs >= 600
                    // ۲.۲۵.۲: پایان با سکوتِ کلمه‌های Vosk (۷۰۰ میلی‌ثانیه) یا سقف ۸ ثانیه (InterruptEnd)
                    if (iend?.feed(20, energyEnd, voiced = rms > endThr) == true) {
                        if (iend?.reason == "silence") EndOfSpeech.learn(eos.longestResumedPause)
                        AudioDiag.log(tag, "interrupt capture end: ${iend?.reason} after ${afterMs}ms (vosk words=${if (vosk != null) iend?.words else "n/a"}, voiced=${voiced}ms)")
                        break
                    }
                    if (afterMs > maxMs) break
                }
            }
        } finally {
            bargeOpen = false
            OwnCapture.end()
            ttsAec.finish(); ownAec.finish()
            ns?.release(); aec?.release()
            session.release()
            voskText = vosk?.close() ?: ""
            // ۲.۲۵.۲: ERLE مؤثر این ضبط برای انتخاب AEC (فقط وقتی صدای ولورا با مرجع PCM پخش شد)
            if (arbiterOn && ttsAec.used) {
                val eff = AecArbiter.shared.report(arbMode, vad.rawCoupling(), ttsAec.erleDb, vad.echoFrames)
                if (!eff.isNaN()) AudioDiag.log(tag, "AEC ${arbMode.name.lowercase()}: effective ERLE ${"%.1f".format(eff)}dB (NLMS ${"%.1f".format(ttsAec.erleDb)}dB, input coupling ${"%.2f".format(vad.rawCoupling())}, " +
                    "echo frames=${vad.echoFrames}, decided by feature=${featureFrames} energy=${energyFrames} frames)")
            }
        }
        // کلمه‌های نهایی یا (اگر Vosk آخر کار حذفشان کرد) بیشترین کلمه‌های ناتمامی که وسط ضبط دید
        val voskWords = if (vosk == null) -1 else maxOf(voskText.split(' ').count { it.isNotBlank() }, iend?.words ?: 0)
        if (!triggered || out.size() < RATE / 2) null else Result(out.toByteArray(), voiced, voskWords = voskWords, voskText = voskText)
    }

    /** ۲.۳۲.۶ (A): [SelfSoundHold] با وضعیت فعلی صدای ولورا */
    private fun selfHold(ref: Double): Boolean = try {
        val sp = DastyarApp.app.speaker
        SelfSoundHold.hold(System.currentTimeMillis(), Sounds.ownSoundUntil, sp.isSpeaking, sp.speakStartedAt, ref)
    } catch (_: Throwable) { false }

    private fun platformAecPref(): Boolean = try { DastyarApp.app.prefs.platformAecBarge } catch (_: Throwable) { true }

    /**
     * ۲.۲۹.۳: صدای فرستادنی برای رونویسی: بهره‌ی نرم‌افزاری تا ≈ −۲۰ dBFS (سقف +۱۸ dB) با محدودکننده ([SoftAgc]).
     * امنیت صدا (VoiceSecurityHub) و Vosk همان PCM خام را می‌گیرند.
     */
    fun wavForStt(pcm0: ByteArray, rate: Int = RATE, log: Boolean = true): ByteArray {
        // ۲.۳۲.۱: سکوت بلند اول/آخر ضبط‌های بلند فرستاده نمی‌شود (SttTrim؛ حاشیه‌ی نیم‌ثانیه‌ای دو طرف گفتار)
        val pcm = try {
            val sh = ShortArray(pcm0.size / 2) { ((pcm0[2 * it].toInt() and 0xff) or (pcm0[2 * it + 1].toInt() shl 8)).toShort() }
            SttTrim.bounds(sh)?.let { b ->
                if (log) AudioDiag.log("stt", "trimmed silence: ${pcm0.size / 32}ms → ${(b.last - b.first + 1) / 16}ms")
                pcm0.copyOfRange(b.first * 2, (b.last + 1) * 2)
            } ?: pcm0
        } catch (_: Throwable) { pcm0 }
        // 2.32.42 §140: transport dropouts (3–40 ms of exact digital zeros) are taken out of the STT audio; none ⇒ the same bytes
        val clean = try {
            DigitalGap.stripBytes(pcm).also { if (log && it !== pcm) AudioDiag.log("stt", "transport gaps removed (§140): ${pcm.size / 32}ms → ${it.size / 32}ms") }
        } catch (_: Throwable) { pcm }
        val (out, r) = SoftAgc.processBytes(clean)
        if (log && r.gainDb > 0.5) try { AudioDiag.log("gain", "stt gain +${"%.1f".format(r.gainDb)}dB (voiced ${"%.1f".format(r.inDbfs)} → ${"%.1f".format(r.outDbfs)} dBFS)") } catch (_: Throwable) {}
        val w = wav(out, rate)
        // 2.32.43: emulator CI only — the exact bytes sent to the cloud STT (every request, not only the wake turn's); no-op on a phone
        if (log) try { if (SttDump.on()) SttDump.saveFiles(DastyarApp.app, "stt", mapOf("sent.wav" to w), "cloud STT input: in=${pcm0.size / 32}ms trimmed=${pcm.size / 32}ms gaps-removed=${clean.size / 32}ms gain=${"%.1f".format(java.util.Locale.US, r.gainDb)}dB\n") } catch (_: Throwable) {}
        return w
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


/** ضبط‌های در جریانِ خود ولورا (بیدارباش، نوبت گفت‌وگو، barge-in) برای AudioModePolicy */
object OwnCapture {
    private var count = 0
    /** شروع ضبط در جریان (۰ = ضبطی باز نیست) */
    @Volatile var since = 0L
        private set
    /** شروع «زنجیره»ی ضبط‌ها: ضبط تازه‌ای که کمتر از HANDOFF_MS بعد از قبلی شروع شود ادامه‌ی همان است */
    @Volatile var chainStart = 0L
        private set
    @Volatile var endedAt = 0L
        private set
    val active get() = since > 0
    @Synchronized fun begin() {
        if (count++ == 0) {
            val now = System.currentTimeMillis()
            if (chainStart == 0L || endedAt == 0L || now - endedAt > AudioModePolicy.HANDOFF_MS) chainStart = now
            since = now
        }
    }
    @Synchronized fun end() { if (count > 0 && --count == 0) { since = 0L; endedAt = System.currentTimeMillis() } }
}

/** باز کردن میکروفون با بهترین منبع و جلوه‌های موجود (حذف پژواک، حذف نویز، کنترل بهره). */
class MicSession private constructor(
    val rec: AudioRecord, val source: Int,
    private val aec: AcousticEchoCanceler?, private val ns: NoiseSuppressor?, private val agc: android.media.audiofx.AutomaticGainControl?
) {
    val aecOn get() = try { aec?.enabled == true } catch (_: Throwable) { false }
    val nsOn get() = try { ns?.enabled == true } catch (_: Throwable) { false }
    val agcOn get() = try { agc?.enabled == true } catch (_: Throwable) { false }

    fun describe() = "${MicPolicy.name(source)} aec=$aecOn ns=$nsOn agc=$agcOn"

    /** ۲.۲۹.۳: میکروفون(های) فیزیکی فعال پس از startRecording در «عیب‌یابی صدا» (کدام میکروفون: بالا/پایین/پشت) */
    fun logActive(tag: String) = MicField.logActive(rec, tag, describe())

    fun release() {
        try { rec.stop() } catch (_: Throwable) {}
        try { aec?.release() } catch (_: Throwable) {}
        try { ns?.release() } catch (_: Throwable) {}
        try { agc?.release() } catch (_: Throwable) {}
        try { rec.release() } catch (_: Throwable) {}
    }

    companion object {
        /** منبع‌ها به ترتیب (MicPolicy) امتحان می‌شوند؛ null یعنی هیچ‌کدام باز نشد. */
        @SuppressLint("MissingPermission")
        fun open(sources: List<Int>, rate: Int, bufBytes: Int, agc: Boolean = true, ns: Boolean = true, aec: Boolean = true): MicSession? {
            for (src in sources) {
                val r = try { AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes) } catch (_: Throwable) { null } ?: continue
                if (r.state != AudioRecord.STATE_INITIALIZED) { try { r.release() } catch (_: Throwable) {}; continue }
                // ۲.۲۹.۳: میدان باز (همه‌جهته) به‌جای میکروفون نزدیک‌گوشی، هر جا گوشی پشتیبانی کند (API 29+)
                MicField.widen(r)
                val id = r.audioSessionId
                val a = if (aec && AcousticEchoCanceler.isAvailable()) try { AcousticEchoCanceler.create(id)?.apply { enabled = true } } catch (_: Throwable) { null } else null
                val n = if (ns && NoiseSuppressor.isAvailable()) try { NoiseSuppressor.create(id)?.apply { enabled = true } } catch (_: Throwable) { null } else null
                val g = if (agc && android.media.audiofx.AutomaticGainControl.isAvailable()) try { android.media.audiofx.AutomaticGainControl.create(id)?.apply { enabled = true } } catch (_: Throwable) { null } else null
                return MicSession(r, src, a, n, g)
            }
            return null
        }
    }
}

/** ۲.۲۹.۳: ترجیح میکروفون همه‌جهته و ثبت میکروفون فعال (API 29+). */
object MicField {
    /** −۱ = زاویه‌ی باز (wide angle) در AudioRecord.setPreferredMicrophoneFieldDimension */
    const val WIDE = -1f
    @Volatile var lastActive: String = "—"
        private set

    fun widen(r: AudioRecord) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        try { r.setPreferredMicrophoneFieldDimension(WIDE) } catch (_: Throwable) {}
    }

    fun logActive(r: AudioRecord, tag: String, desc: String) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val mics = try { r.activeMicrophones } catch (_: Throwable) { null } ?: return
        lastActive = mics.joinToString("; ") { describe(it.location, it.position?.let { p -> Triple(p.x, p.y, p.z) }, it.directionality, it.description) }.ifBlank { "—" }
        try { AudioDiag.log(tag, "active mic: $lastActive ($desc)") } catch (_: Throwable) {}
    }

    /** متن کوتاه برای لاگ (منطق خالص) */
    fun describe(location: Int, pos: Triple<Float, Float, Float>?, dir: Int, desc: String?): String {
        val loc = when (location) { 1 -> "mainbody"; 2 -> "mainbody-movable"; 3 -> "peripheral"; else -> "unknown" }
        val d = when (dir) { 1 -> "omni"; 2 -> "bi-dir"; 3 -> "cardioid"; 4 -> "hyper-cardioid"; 5 -> "super-cardioid"; else -> "unknown-dir" }
        val p = pos?.takeIf { it.first > -3e38f }?.let { " pos=(%.3f,%.3f,%.3f)".format(it.first, it.second, it.third) } ?: ""
        return "${desc ?: "mic"} $loc $d$p"
    }
}


/**
 * ۲.۳۲.۴: شروع حرف روی آهنگ خود ولورا وقتی حذف پژواک هنوز آماده نیست (منطق خالص، با تست). آن موقع آستانه از روی صدای آهنگ
 * است و ته آهنگ از آن رد می‌شود؛ فقط صدایی [FACTOR] برابر آستانه (حرف نزدیک به گوشی ≈ ۴–۷ برابر) شروع حرف حساب می‌شود.
 */
object AecWarmup {
    /** ۲.۳۲.۵: ۲٫۵ → ۳ (لاگ ۲.۳۲.۴، ۱۵:۵۴:۵۱: پژواک rms=3160 با آستانه‌ی 1118 = ۲٫۸ برابر، «شروع حرف» شد) */
    const val FACTOR = 3.0
    const val CONVERGED_ERLE_DB = 3.0
    fun onsetAllowed(rms: Double, threshold: Double, ownPlayback: Boolean, aecConverged: Boolean): Boolean =
        !ownPlayback || aecConverged || rms >= threshold * FACTOR
}
