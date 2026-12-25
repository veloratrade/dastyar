package ir.dastyar.agent

import android.annotation.SuppressLint

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import kotlin.concurrent.thread

/**
 * گوش دادن آفلاین برای کلمه‌ی بیدارباش.
 * - فقط از داخل اپ (پیش‌زمینه) شروع می‌شود؛ اندروید اجازه‌ی میکروفون پس‌زمینه را جور دیگری نمی‌دهد.
 * - به‌طور پیش‌فرض وقتی صفحه خاموش است گوش نمی‌دهد تا باتری مصرف نشود.
 * - یک Recognizer برای همیشه ساخته و دوباره استفاده می‌شود (بدون نشت حافظه).
 */
class WakeWordService : Service() {

    private var model: Model? = null
    private var rec: Recognizer? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var phraseNorm = ""
    private var listening = false
    private var lastTrigger = 0L
    private var loading = false
    private var lastArm: WakeArm.Decision? = null
    private fun wlog(m: String) { try { DastyarApp.app.speaker.log(m) } catch (_: Throwable) {} }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> if (!prefs.wakeScreenOff) pauseListening()
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> resumeListening()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = DastyarApp.app.prefs
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(screenReceiver, f)
        CallMonitor.start(this)
        CallMonitor.addListener(callListener)
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    /**
     * نگهبان: هر چند ثانیه اگر سرویس روشن است ولی حلقه‌ی گوش دادن نیست و دلیلی برای خاموش ماندن نیست (گفت‌وگو، تماس، صفحه‌ی خاموش)،
     * دوباره گوش می‌دهد. هر مسیری که فراموش کند بیدارباش را برگرداند (مثلاً بعد از پخش موزیک) دیگر ولورا را کر نمی‌گذارد.
     */
    @Volatile private var destroyed = false
    private val watchdog = object : Runnable {
        override fun run() {
            if (running != null && rec != null && !listening && !loading) resumeListening()
            if (!destroyed) main.postDelayed(this, WATCHDOG_MS)
        }
    }

    /** شروع تماس: میکروفون فوراً رها شود. پایان تماس: دوباره گوش بده (اگر گفت‌وگویی در جریان نیست). */
    private val callListener: (Boolean) -> Unit = { inCall ->
        main.post {
            if (!prefs.callAwareMic) return@post
            if (inCall) pauseListening() else resumeListening()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // هر شروعی باید فوراً startForeground بزند، وگرنه اندروید اپ را می‌بندد
        val micOk = goForeground()
        if (intent?.action == ACTION_STOP) {
            prefs.wakeEnabled = false
            stopEverything(); return START_NOT_STICKY
        }
        if (!micOk || !prefs.wakeEnabled || !WakeModel.isReady(this, prefs.wakePhrase)) {
            stopEverything(); return START_NOT_STICKY
        }
        running = this
        val newPhrase = norm(prefs.wakePhrase)
        if (model == null) { phraseNorm = newPhrase; loadModel() }
        else { phraseNorm = newPhrase; resumeListening() }
        return START_NOT_STICKY
    }

    private fun stopEverything() {
        running = null
        pauseListening()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "گوش دادن ولورا", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false); setSound(null, null)
            })
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val muted = prefs.micMuted
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif_velora)
            .setContentTitle(if (muted) MicMute.NOTIF_TITLE else "ولورا آماده است")
            .setContentText(if (muted) MicMute.NOTIF_TEXT else text)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true).setSilent(true)
            .setContentIntent(open)
            .apply {
                if (muted) addAction(0, MicMute.ACTION_ON, MicMuteControl.pending(this@WakeWordService, false))
                else {
                    addAction(0, "صحبت با ولورا", PendingIntent.getActivity(this@WakeWordService, 2, VoiceLaunchActivity.talkIntent(this@WakeWordService), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    addAction(0, MicMute.ACTION_OFF, MicMuteControl.pending(this@WakeWordService, true))
                }
            }
            .addAction(0, "خاموش کردن", stop)
            .build()
    }

    /** true یعنی اجازه‌ی میکروفون پس‌زمینه گرفته شد. */
    private fun goForeground(): Boolean {
        val n = buildNotification("بگویید «${prefs.wakePhrase}»")
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            try {
                if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                else startForeground(ID, n)
                return true
            } catch (_: Exception) {}
        }
        // بدون میکروفون: فقط برای اینکه اپ کرش نکند، بعد خودمان را می‌بندیم
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
        } catch (_: Exception) {}
        return false
    }

    private fun loadModel() {
        if (loading) return
        loading = true
        val dir = WakeModel.dir(this, prefs.wakePhrase)
        thread(name = "vosk-load") {
            try {
                val m = Model(dir.absolutePath)
                val r = Recognizer(m, 16000f)
                // چند حدس برتر هر جمله (n-best) برای تطبیق دقیق؛ «ولورا» در واژگان مدل نیست و به چند شکل نوشته می‌شود
                try { r.setMaxAlternatives(7) } catch (_: Throwable) {}
                // ۲.۲۵.۲: زمان کلمه‌ها (شروع اسم) برای بریدن پیش‌صدای فرمان (WakeLead.nameStartSec)
                try { r.setWords(true) } catch (_: Throwable) {}
                main.post {
                    loading = false
                    if (running == null) { r.close(); m.close(); return@post }
                    model = m; rec = r
                    VoskShare.set(m)
                    voskFed = 0L; voskSinceReset = 0L; voskSinceFinal = 0L
                    resumeListening()
                }
            } catch (e: Throwable) {
                Reporter.nonFatal("wake.model", e)
                main.post { loading = false; notifyText("مدل بیدارباش بارگذاری نشد؛ از تنظیمات دوباره فعال کنید."); stopEverything() }
            }
        }
    }

    private fun screenOn() = getSystemService(PowerManager::class.java).isInteractive

    /** 2.32.47 §146 e: the muted notification is already shown (the 5 s watchdog does not redraw it) */
    private var mutedShown = false

    private fun resumeListening() {
        hitInProgress = false
        // 2.32.47 §146 e: mute mode — the mic stays released, the notification says so
        if (!MicMute.micAllowed(prefs.micMuted)) {
            if (listening || lastArm != null) { lastArm = null; AudioDiag.log("wake", "not listening: microphone muted by the owner (§146)") }
            if (listening) pauseListening()
            if (!mutedShown) { mutedShown = true; notifyText(MicMute.NOTIF_TEXT) }
            return
        }
        mutedShown = false
        val r = rec ?: return
        // ۲.۲۷.۱: صفحه‌ی ثبت صدا باز است (EnrollGuard): جمله‌های ثبت با اسم بیدارباش‌اند و نباید گفت‌وگو شروع کنند
        if (EnrollGuard.active()) { if (lastArm != null) { lastArm = null; AudioDiag.log("wake", "not listening: voice enrollment in progress") }; return }
        val agent = AgentService.instance
        // تصمیم در WakeArm (با تست): پخش موزیک هرگز مانع گوش دادن نیست
        val d = WakeArm.decide(WakeArm.State(
            serviceRunning = running != null, alreadyListening = listening, screenOn = screenOn(), listenScreenOff = prefs.wakeScreenOff,
            inCall = CallMonitor.inCall(), callAware = prefs.callAwareMic,
            sessionOrTask = agent != null && (agent.voiceSessionActive || agent.isRunning),
            assistantSpeaking = DastyarApp.app.speaker.isSpeaking, musicActive = MediaFocus.musicActive(this)))
        if (d != lastArm) { lastArm = d; if (d != WakeArm.Decision.LISTEN || listening) DastyarApp.app.speaker.log("wake: arm=$d (inCall=${CallMonitor.inCall()}, session=${agent?.voiceSessionActive == true}, task=${agent?.isRunning == true})") }
        when (d) {
            WakeArm.Decision.SKIP -> return
            WakeArm.Decision.RETRY_SOON -> { main.postDelayed({ resumeListening() }, 800); return }
            WakeArm.Decision.LISTEN -> {}
        }
        try {
            r.reset()
            voskSinceReset = 0L; voskSinceFinal = 0L
            startLoop(r)
            listening = true
        } catch (_: Throwable) {
            listening = false
            main.postDelayed({ resumeListening() }, 4000)
        }
    }

    // حلقه‌ی ضبط خودمان با حذف پژواک (AEC): صدای آهنگی که خود گوشی پخش می‌کند از میکروفون کم می‌شود
    // تا «ولورا» گفتن وسط موزیک هم شنیده شود.
    @Volatile private var loopRun = false
    private var loopThread: Thread? = null

    @SuppressLint("MissingPermission")
    private fun startLoop(r: Recognizer) {
        stopLoop()
        loopRun = true
        loopThread = thread(name = "wake-loop") {
            var mic: MicSession? = null
            var owning = false
            try {
                val min = android.media.AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                // OwnCapture پیش از شروع ضبط، تا تغییر حالت صدایی که خود همین ضبط می‌سازد «تماس» حساب نشود (AudioModePolicy)
                OwnCapture.begin()
                owning = true
                // پخش‌کننده‌ی ولورا از بلندگو پخش می‌کند: AEC خودمان با مرجع دقیق؛ منبع خطی (VOICE_RECOGNITION) بدون AGC/NS.
                // وگرنه VOICE_COMMUNICATION + AEC/NS/AGC گوشی (MicPolicy). منبعی که فقط صفر بدهد، بعد از ۱ ثانیه با بعدی عوض می‌شود.
                val ownMode = prefs.ownAec && EchoReference.live()
                // ۲.۲۹.۳: VOICE_RECOGNITION اول (میدان باز، بی سرکوب صدای دور)؛ VOICE_COMMUNICATION فقط وقتی اپ دیگری شنیده می‌شود
                val otherAudible = !ownMode && !LocalPlayer.isPlaying() && try { MediaFocus.playbackActive(this@WakeWordService) } catch (_: Throwable) { false }
                val sources = MicPolicy.wakeSources(ownMode, otherAudible)
                val buf = ShortArray(1600) // ۱۰۰ میلی‌ثانیه
                var opened: MicSession? = null
                var aec: OwnAecTap? = null
                for (src in sources) {
                    if (!loopRun) break
                    // ۲.۲۹.۳: NS/AGC گوشی فقط روی VOICE_COMMUNICATION (روی VOICE_RECOGNITION صدای دور را «نویز» حساب می‌کرد)
                    val effects = MicPolicy.wakeEffects(src)
                    val m = MicSession.open(listOf(src), 16000, maxOf(min, 6400), agc = effects, ns = effects) ?: continue
                    micOpen = true
                    m.rec.startRecording()
                    m.logActive("wake")
                    // ۱ ثانیه‌ی اول: آیا این منبع واقعاً صدا می‌دهد؟
                    val det = SilentCaptureDetector()
                    val first = ArrayList<ShortArray>()
                    var v = SilentCaptureDetector.Verdict.PENDING
                    while (loopRun && v == SilentCaptureDetector.Verdict.PENDING) {
                        val n = m.rec.read(buf, 0, buf.size)
                        if (n <= 0) { Thread.sleep(20); v = det.feed(0.0, 20); continue }
                        var sum = 0.0
                        for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
                        v = det.feed(kotlin.math.sqrt(sum / n), n * 1000 / 16000)
                        first.add(buf.copyOf(n))
                    }
                    if (v == SilentCaptureDetector.Verdict.DEAD) {
                        MicPolicy.markDead(src)
                        AudioDiag.log("wake", "${MicPolicy.name(src)} delivered only silence for 1s (peak rms ${"%.1f".format(det.peak)}) → next source")
                        m.release(); micOpen = false
                        continue
                    }
                    MicPolicy.markWorking(src)
                    opened = m
                    aec = OwnAecTap(m.rec, "wake")
                    // صدای همان ۱ ثانیه از دست نرود
                    pendingFirst = first
                    break
                }
                mic = opened ?: throw IllegalStateException("mic")
                val rec = mic.rec
                val micSrc = mic.source
                val tap = aec!!
                AudioDiag.micSource = mic.describe()
                wlog("wake: listening (${mic.describe()}, playback=${MediaFocus.playbackActive(this@WakeWordService)}, ownAec=$ownMode)")
                AudioDiag.log("wake", "listening ${mic.describe()} ownAec=$ownMode")
                // ۲.۳۲.۲: مدل CAM++ از پیش (اولین سنجش لحظه‌ی بیدارباش در ۲.۳۲.۱: ۱۴۱۶ میلی‌ثانیه)
                try { if (AgentService.instance?.security?.lockOn() == true) thread(name = "spk-warm") { SherpaSpeaker.warm(this@WakeWordService) } } catch (_: Throwable) {}
                // «ولورا، آهنگ فلان رو پخش کن» در یک نفس: صدای همین جمله (از پایان جمله‌ی قبلی) نگه داشته می‌شود و یک‌جا فرستاده می‌شود.
                // تشخیص فقط روی «نتیجه‌ی نهایی» هر جمله است (نه حدس‌های ناتمام که مدام عوض می‌شوند).
                val utter = ArrayDeque<ByteArray>()      // قاب‌های جمله‌ی فعلی (حداکثر ۱۵ ثانیه)
                val lead = ArrayDeque<ByteArray>()       // ۳۰۰ میلی‌ثانیه‌ی پیش از شروع جمله
                val recent = ArrayDeque<ShortArray>()    // ثانیه‌ی آخر (برای دادن دوباره به تشخیص‌گر بعد از شروع از نو)
                val rms = ArrayDeque<Double>()
                // ۲.۳۲.۶: کف نویز بلندمدت (۱۵ ثانیه) برای آستانه‌ی ضبط دستور (WakeLevel.noiseFloor)
                val longRms = ArrayDeque<Double>()
                // ۲.۳۲.۶: سطح صدای هر جمله‌ی Vosk (لاگ نشنیدن) و بهره‌ی ملایم برای صدای آرام (WakeLevel)
                val seg = WakeLevel.Segment()
                val recentVoiced = ArrayDeque<Double>()
                var voskGainDb = 0.0
                val gainBuf = ShortArray(buf.size)
                var capturing = false
                val cap = java.io.ByteArrayOutputStream()
                var wc: WakeCapture? = null
                var frame = 0
                // ۲.۳۲.۱۴ §52 (WakeEarly): نتیجه‌ی ناتمام پایدار که با اسم تمام می‌شود ⇒ فقط گرم کردن اتصال‌ها (بی بازخورد)
                var earlyStable = 0
                var earlyWarmed = false
                var music = false
                var silentFrames = 0
                var utterFrames = 0
                var modeMismatch = 0
                var wakeText = ""          // متن Vosk جمله‌ای که اسم در آن بود
                var wakeMusic = false
                var preRollMs = 0; var preRollAvailMs = 0; var preRollWhy = ""
                val afterFinals = ArrayList<String>()
                // ۲.۳۲.۱۳ §39: حدس‌های Vosk هر بخش (جمله‌ی اسم، بخش‌های نهایی بعدش، ته) برای اسم مخاطب (منبع سوم)
                var wakeAltTexts: List<String> = emptyList()
                val afterAlts = ArrayList<List<String>>()
                var hitFinal = false; var hitInline = false; var hitStrong = false
                var hitPreRollBytes = 0
                var hitFullPre: ByteArray? = null
                // ۲.۲۴: روی پخش اپ دیگر (بی‌مرجع پژواک) بخش‌بندی با انرژی (PlaybackWakeGate)
                var pgate: PlaybackWakeGate? = null
                val firstFrames = pendingFirst; pendingFirst = null
                var fi = 0
                while (loopRun) {
                    val n: Int
                    if (firstFrames != null && fi < firstFrames.size) {
                        val f = firstFrames[fi++]; System.arraycopy(f, 0, buf, 0, f.size); n = f.size
                    } else n = rec.read(buf, 0, buf.size)
                    if (n <= 0) { Thread.sleep(20); continue }
                    // حذف پژواک پخش‌کننده‌ی خود ولورا (فقط وقتی پخش می‌کند؛ وگرنه بی‌هزینه)
                    tap.process(buf, n)
                    val bytes = ByteArray(n * 2)
                    var sum = 0.0
                    for (i in 0 until n) { val v = buf[i].toInt(); sum += v.toDouble() * v; bytes[2 * i] = (v and 0xff).toByte(); bytes[2 * i + 1] = (v shr 8).toByte() }
                    val level = kotlin.math.sqrt(sum / n)
                    AudioDiag.mic("wake", level)
                    frame++
                    // هر ثانیه بررسی پخش (موزیک ولورا یا صدای هر اپی مثل ویدیوی اینستاگرام؛ روی پخش پیوسته Vosk نتیجه‌ی نهایی نمی‌دهد؛ WakeArm)
                    if (frame % 10 == 1) {
                        val m = MediaFocus.playbackActive(this@WakeWordService)
                        if (m != music) wlog("wake: playback ${if (m) "started" else "stopped"} (stage-1 sensitivity ${WakeArm.sensitivity(prefs.wakeSensitivity, m)})")
                        music = m; playbackNow = m
                        AudioDiag.aecOn = EchoReference.live() && tap.used
                        // پخش‌کننده‌ی ولورا شروع/تمام شد: میکروفون با منبع مناسب دوباره باز شود (نه وسط ضبط دستور)
                        val want = prefs.ownAec && EchoReference.live()
                        // ۲.۳۲.۱۰ §12 (WakeReopen): فقط وقتی منبع/جلوه‌ها واقعاً عوض می‌شوند؛ AEC خود ولورا روی همین ضبط با مرجع زنده خودش روشن می‌شود
                        // (لاگ ۲.۳۲.۹ ۲۲:۱۴:۱۲→۱۳، ۲۲:۱۵:۲۰→۲۱، ۲۲:۱۷:۲۰→۲۱: همان VOICE_RECOGNITION دوباره باز شد، ~۱ ثانیه کر)
                        val otherNow = !want && !LocalPlayer.isPlaying() && m
                        val wantSrc = MicPolicy.wakeSources(want, otherNow).first()
                        val differs = WakeReopen.needed(micSrc, wantSrc, MicPolicy.wakeEffects(micSrc), MicPolicy.wakeEffects(wantSrc), capturing)
                        modeMismatch = if (want != ownMode && differs) modeMismatch + 1 else 0
                        if (want != ownMode && !differs && !capturing && modeMismatch == 0 && frame % 50 == 1) AudioDiag.log("wake", "own player ${if (want) "started" else "stopped"} → same source ${MicPolicy.name(micSrc)}, mic kept open (AEC follows the live reference)")
                        if (modeMismatch >= 2) {
                            AudioDiag.log("wake", "own player ${if (want) "started" else "stopped"} → reopening mic (ownAec=$want)")
                            main.post { listening = false; resumeListening() }
                            loopRun = false
                            break
                        }
                    }
                    // سکوت مطلق: میکروفون واقعاً صدایی نمی‌دهد (اندروید ضبط را بی‌صدا کرده یا میکروفون دست اپ دیگری است)
                    if (WakeArm.isDigitalSilence(level) && !tap.used) {
                        silentFrames++
                        if (silentFrames == WakeArm.SILENT_FRAMES_LIMIT) {
                            wlog("wake: mic delivers digital silence for ${silentFrames / 10}s (capture silenced?) → reopening")
                            AudioDiag.log("wake", "digital silence for ${silentFrames / 10}s → reopening")
                            main.post { listening = false; main.postDelayed({ resumeListening() }, 1500) }
                            break
                        }
                    } else silentFrames = 0
                    if (!capturing) {
                        utter.addLast(bytes); if (utter.size > 150) { lead.addLast(utter.removeFirst()); if (lead.size > 3) lead.removeFirst() }
                        recent.addLast(buf.copyOf(n)); if (recent.size > WakeArm.REFEED_FRAMES) recent.removeFirst()
                        utterFrames++
                        rms.addLast(level); if (rms.size > 30) rms.removeFirst()
                        longRms.addLast(level); if (longRms.size > 150) longRms.removeFirst()
                        seg.feed(buf, n)
                        // پخش بی‌مرجع (اپ دیگر، یا پخش‌کننده‌ی خودمان بدون AEC زنده): Vosk جمله را نمی‌بندد؛ با انرژی بخش‌بندی می‌شود
                        val unreferenced = music && !(tap.used && EchoReference.live())
                        if (unreferenced && pgate == null) { pgate = PlaybackWakeGate(); AudioDiag.log("wake", "other playback without echo reference → energy-gated segmentation (limitation: no AEC for other apps)") }
                        else if (!unreferenced && pgate != null) pgate = null
                        val gev = pgate?.feed(level) ?: PlaybackWakeGate.Event.NONE
                        if (gev == PlaybackWakeGate.Event.ONSET) {
                            // بخش تازه: تشخیص‌گر از نو، با ۳۰۰ میلی‌ثانیه‌ی پیش از شروع
                            try { r.reset() } catch (_: Throwable) {}
                            voskSinceReset = 0L; voskSinceFinal = 0L
                            for (f in recent.toList().dropLast(1).takeLast(3)) try { r.acceptWaveForm(f, f.size); voskFed += f.size; voskSinceReset += f.size; voskSinceFinal += f.size } catch (_: Throwable) {}
                            AudioDiag.log("wake", "energy onset over playback (level=${level.toInt()} floor=${pgate?.floor()?.toInt()}) → fresh segment")
                        }
                        var final = r.acceptWaveForm(if (voskGainDb > 0.05) WakeLevel.apply(buf, n, voskGainDb, gainBuf) else buf, n)
                        voskFed += n; voskSinceReset += n; voskSinceFinal += n
                        val fedAtFrame = voskFed; val sinceResetAtFrame = voskSinceReset; val sinceFinalAtFrame = voskSinceFinal
                        if (final) voskSinceFinal = 0L
                        var json: String? = null
                        var hit = false
                        var forced = false
                        if (!final && gev == PlaybackWakeGate.Event.END) {
                            // پایان بخش: نتیجه‌ی نهایی به زور (finalResult تشخیص‌گر را هم از نو می‌کند)
                            json = try { r.finalResult } catch (_: Throwable) { null }
                            if (json != null) { final = true; forced = true }
                        }
                        if (final) {
                            if (!forced) json = r.result
                            hit = wakeIn(json)
                            val altsF = WakeMatcher.parseAlternatives(json)
                            AudioDiag.lastWake = WakeMatcher.describeScore(altsF, prefs.wakePhrase)
                            // ۲.۳۲.۶: هر جمله‌ی دارای کلمه (نه فقط هر پنجمی) با سطح صدا؛ نشنیدن اسم با ۵ حدس اول Vosk
                            val words = altsF.any { it.first.isNotBlank() }
                            val segLevel = seg.describe(voskGainDb)
                            if (hit || forced || words || frame % 5 == 0) AudioDiag.log("wake", "final${if (forced) " (energy-gated)" else ""}: ${AudioDiag.lastWake}${if (music) " (playback)" else ""}${if (tap.used) " aec ERLE≈${"%.0f".format(AudioDiag.erleDb)}dB" else ""}" +
                                (if (words) " [$segLevel]" else "") + (if (!hit && words) " guesses ${WakeLevel.guesses(altsF)}" else ""))
                            // 2.32.43 §141: when words were last recognised that were NOT the name (a call starts after a pause; TV does not)
                            if (words && !hit) lastWordsAt = System.currentTimeMillis()
                            if (words) {
                                recentVoiced.addLast(seg.voicedDbfs()); if (recentVoiced.size > 8) recentVoiced.removeFirst()
                                val g = WakeLevel.gainDb(recentVoiced.toList())
                                if (kotlin.math.abs(g - voskGainDb) >= 1.0) { AudioDiag.log("wake", "vosk input gain ${"%.1f".format(voskGainDb)} → ${"%.1f".format(g)}dB (median voiced level of recent sentences; quiet speech only, limiter on)"); voskGainDb = g }
                            }
                            seg.reset()
                        }
                        else if (WakeArm.checkPartial(music, frame)) {
                            val p = WakeMatcher.parsePartial(r.partialResult)
                            if (p.isNotBlank()) { json = org.json.JSONObject().put("text", p).toString(); hit = wakeIn(json) }
                        }
                        else if (!music && !earlyWarmed && frame % 2 == 0) {
                            val p = try { WakeMatcher.parsePartial(r.partialResult) } catch (_: Throwable) { "" }
                            val last = p.trim().split(' ').lastOrNull().orEmpty()
                            val endsName = last.isNotBlank() && WakeMatcher.containsJoined(last, WakeMatcher.spotTargets(prefs.wakePhrase))
                            earlyStable = if (endsName) earlyStable + 1 else 0
                            if (WakeEarly.prewarm(endsName, earlyStable, music, earlyWarmed)) {
                                earlyWarmed = true
                                AudioDiag.log("wake", "stable partial ends with the name → connections prewarmed only (no beep/orb; the final result still decides) (§52)")
                                try { DastyarApp.app.speaker.prewarm() } catch (_: Throwable) {}
                                try { GeminiClient.prewarm(DastyarApp.app.prefs) } catch (_: Throwable) {}
                            }
                        }
                        if (final) { earlyStable = 0; earlyWarmed = false }
                        if (hit) {
                            capturing = true
                            hitInProgress = true
                            // پخش‌کننده‌ی ولورا همین لحظه کامل مکث می‌کند تا دستور بعد از اسم شنیده شود
                            val paused = LocalPlayer.holdForListening()
                            wlog("wake: hit (${if (final) "final" else "partial"})${if (music) " under playback" else ""}${if (paused) "; Velora player paused" else ""}")
                            AudioDiag.log("wake", "HIT (${if (final) "final" else "partial"}) music=$music ownPaused=$paused ${tap.summary()}")
                            // روی موزیک فقط چند ثانیه‌ی آخر (اسم)، تا متن آهنگ رونویسی نشود
                            val noiseShort = rms.sorted().let { it[it.size / 4] }
                            // ۲.۳۲.۶: صدک ۲۵ سه ثانیه‌ی آخر وقتی کاربر یک‌سره حرف زده خودش «حرف» است (لاگ ۱۷:۱۹:۳۶ thr=1016) → کمینه با کف بلندمدت
                            val noise = WakeLevel.noiseFloor(noiseShort, if (longRms.size >= 50) longRms.sorted()[longRms.size / 10] else null)
                            if (noise < noiseShort * 0.8) AudioDiag.log("wake", "command threshold from the long-term floor ${noise.toInt()} (last 3s p25 ${noiseShort.toInt()} was speech)")
                            // ۲.۲۵: فقط همان جمله‌ی اسم (نه تا ۱۵ ثانیه‌ی پیش از آن) همراه دستور فرستاده می‌شود (WakeLead)
                            val all = lead.toList() + utter.toList()
                            // ۲.۲۵.۱: اسم تنها در جمله‌ی نهایی → فقط خود اسم (نه ۲٫۴ ثانیه)
                            val altsHit = WakeMatcher.parseAlternatives(json)
                            val nameOnlyUtt = final && !WakeMatcher.hasWordsAfterWake(altsHit, prefs.wakePhrase)
                            val keepN = if (nameOnlyUtt) WakeLead.keepFramesTight(all.map { WakeLead.rms(it) }, noise, music, true)
                                else WakeLead.keepFrames(all.map { WakeLead.rms(it) }, noise, music, WakeArm.leadFrames(true) + 3)
                            // ۲.۲۵.۲: با زمان کلمه‌های Vosk فقط از ~۳۰۰ میلی‌ثانیه پیش از شروع اسم (فقط کوتاه‌تر می‌شود)
                            val nameSec = if (final) WakeLead.nameStartSec(json, prefs.wakePhrase) else null
                            // ۲.۳۲.۵: اسم + دستور در همان نفس: پیش‌صدا تا شروع اسم/جمله، نه برش کوتاه انرژی (لاگ ۱۵:۵۷:۵۰: ۱۵۰۰ از ۶۰۰۰)
                            val inlineHit = !music && WakeMatcher.hasWordsAfterWake(altsHit, prefs.wakePhrase)
                            val byName = nameSec?.let { sec ->
                                val st = (sec * 16000).toLong()
                                if (inlineHit) WakeLead.keepFromNameInline(st, fedAtFrame, all.size) ?: WakeLead.keepFromNameInline(st, sinceResetAtFrame, all.size)
                                    ?: WakeLead.keepFromNameInline(st, sinceFinalAtFrame, all.size)
                                else WakeLead.keepFromName(st, fedAtFrame, all.size, keepN) ?: WakeLead.keepFromName(st, sinceResetAtFrame, all.size, keepN)
                                    ?: WakeLead.keepFromName(st, sinceFinalAtFrame, all.size, keepN)
                            }
                            val inlineCut = if (byName == null && inlineHit) WakeLead.keepFramesInline(all.map { WakeLead.rms(it) }, noise, keepN) else null
                            val keepFinal = byName ?: inlineCut ?: keepN
                            all.takeLast(keepFinal).forEach { cap.write(it) }
                            // ۲.۳۲.۵: کل پیش‌صدای موجود هم نگه داشته می‌شود تا اگر رونویسی اول دستور را نداشت یک بار کامل رونویسی شود (WakeVerify.MISSING_START)
                            hitFullPre = if (inlineHit && all.size > keepFinal) java.io.ByteArrayOutputStream().also { o -> all.forEach { o.write(it) } }.toByteArray() else null
                            preRollMs = keepFinal * 100; preRollAvailMs = all.size * 100
                            preRollWhy = (if (byName != null) "vosk name start ${"%.2f".format(nameSec)}s, was ${keepN * 100}ms" else if (inlineCut != null) "${if (nameSec != null) "vosk times did not match, " else ""}inline: cut at utterance start (was ${keepN * 100}ms)" else if (nameSec != null) "vosk times did not match, energy cut" else "energy cut") + if (inlineHit) ", inline" else ""
                            
                            hitFinal = final
                            val alts = WakeMatcher.parseAlternatives(json)
                            // ۲.۳۲.۱: اسم در «بهترین» حدس نتیجه‌ی نهایی Vosk بود (مرحله‌ی ۱ مطمئن) → رد مرحله‌ی ۲ دیگر بی‌صدا بسته نمی‌شود (BareWake)
                            hitStrong = WakeMatcher.strongHit(final, alts, prefs.wakePhrase)
                            // 2.32.43 §141 (WakeTrust): «confident» only when the hit cannot be everyday speech; every wake logs why it fired
                            try {
                                val sensNow = WakeArm.sensitivity(prefs.wakeSensitivity, music)
                                val gi = if (final) WakeMatcher.spotIndex(alts, prefs.wakePhrase, sensNow) else -1
                                val gtxt = if (gi >= 0) alts[gi].first else (if (final) alts.firstOrNull()?.first.orEmpty() else WakeMatcher.parsePartial(r.partialResult))
                                val trustIn = WakeTrust.In(final, gi, WakeTrust.form(WakeMatcher.nameTokens(gtxt, prefs.wakePhrase)),
                                    WakeMatcher.nameSpan(gtxt, prefs.wakePhrase)?.first ?: 0, music,
                                    WakeTrust.quietBefore(System.currentTimeMillis(), utterFrames * 100L, lastWordsAt), forced)
                                val trust = WakeTrust.decide(trustIn)
                                hitStrong = hitStrong && trust.trusted
                                hitTrustWhy = trust.why
                                val lockOn = try { AgentService.instance?.security?.lockOn() == true } catch (_: Throwable) { false }
                                val wl = WakeTrust.line(trustIn, trust, alts.size, sensNow, if (lockOn) "lock-on" else "lock-off")
                                AudioDiag.log("wake", wl)
                                wlog("wake: $wl")
                            } catch (_: Throwable) { hitStrong = false; hitTrustWhy = "trust check failed" }
                            hitVariant = lastSpotVariant && !hitStrong
                            wakeText = alts.firstOrNull { WakeMatcher.containsJoined(it.first, WakeMatcher.spotTargets(prefs.wakePhrase)) }?.first ?: alts.firstOrNull()?.first ?: ""
                            wakeAltTexts = listOf(wakeText) + alts.map { it.first }.filter { it.isNotBlank() && it != wakeText }
                            // اگر فقط اسم گفته شده، چند ثانیه منتظر دستور می‌ماند (WakeCapture)
                            val inline = WakeMatcher.hasWordsAfterWake(alts, prefs.wakePhrase)
                            // روی موزیک آستانه بعد از مکث/آرام شدن آهنگ دوباره اندازه گرفته می‌شود (WakeCapture.forWake)
                            wc = WakeCapture.forWake(noise, inline, music, finalHit = final)
                            hitInline = inline
                            wakeMusic = music
                            // بعد از اسم، تشخیص‌گر ادامه‌ی جمله را هم می‌نویسد (برای فرمان‌های پخش آفلاین)
                            if (!final) { try { r.reset() } catch (_: Throwable) {}; voskSinceReset = 0L; voskSinceFinal = 0L }
                            afterFinals.clear(); afterAlts.clear()
                            StageTiming.app.hit()
                            hitPreRollBytes = cap.size()
                            // ۲.۳۲.۲: اسم تنها با نتیجه‌ی نهایی مطمئن (بهترین حدس، بی کلمه‌ی بعدش، بی پخش): همین حالا سلام و گوش دادن —
                            // نه ۱٫۶–۳ ثانیه انتظار برای دستور، نه رونویسی ابری اسم (FastWake). قفل صدا اسم تنها را رد نمی‌کند (کوتاه است).
                            if (FastWake.decide(final, hitStrong, nameOnlyUtt && !inline, music, forced) == FastWake.Path.BARE_NOW) {
                                val pcmBare = cap.toByteArray()
                                val vt = wakeText
                                AudioDiag.log("wake", "bare name (vosk final, name is guess #1, nothing after it) → greeting now; no wait for a command, no cloud name check (${pcmBare.size / 32}ms)")
                                loopRun = false
                                main.post { onWakeStart(false, bare = true); onWakeDone(pcmBare, vt, false, nameOnly = true, strong = true, fast = true) }
                                break
                            }
                            // ۲.۳۲: قفل صدای صاحب گوشی — پیش از بوق و گوی، صدای لحظه‌ی بیدارباش سنجیده می‌شود (روی رشته‌ی جدا؛
                            // حلقه همچنان دستور را ضبط می‌کند). صدای آشکارا دیگر: بی‌صدا نادیده و حلقه از نو.
                            val sec = try { AgentService.instance?.security } catch (_: Throwable) { null }
                            if (sec != null && sec.lockOn()) {
                                val hitPcm = cap.toByteArray()
                                val m0 = music
                                val s0 = hitStrong
                                hitIgnored = false; hitCheckPending = true
                                val token = HitCheckToken(); hitToken = token; hitMusic = m0
                                Thread {
                                    // ۲.۳۲.۲: روی پخش، بافر بیدارباش آهنگ دارد → هرگز «صدای دیگر» (لاگ ۲.۳۲.۱: صاحب گوشی 0.06–0.15 → بی‌بوق نادیده)
                                    val ign = try { sec.wakeHitIgnored(hitPcm, contaminated = m0) } catch (_: Throwable) { false }
                                    // ۲.۳۲.۳: اگر حلقه بعد از مهلت خودش تصمیم گرفته، نتیجه‌ی دیررس دور ریخته می‌شود (نه بوق وسط گفت‌وگو، نه hitIgnored کهنه)
                                    if (token.claim()) { if (ign) hitIgnored = true else main.post { onWakeStart(m0, silent = !WakeConfirm.feedbackAtHit(s0), afterOwnerCheck = true) }; hitCheckPending = false }
                                    else AudioDiag.log("owner-lock", "wake hit check finished after the capture moved on → result dropped (ignored=$ign)")
                                }.apply { name = "wake-owner-check" }.start()
                            } else { val s1 = hitStrong; main.post { onWakeStart(music, silent = !WakeConfirm.feedbackAtHit(s1)) } }
                        } else if (final) {
                            // جمله تمام شد و کلمه در آن نبود: جمله‌ی بعد از نو
                            lead.clear(); repeat(minOf(3, utter.size)) { lead.addLast(utter.removeLast()) }; lead.reverse(); utter.clear()
                            utterFrames = 0
                        } else if (pgate?.segmenting != true && WakeArm.shouldResetUtterance(music, utterFrames, aecClean = tap.used && EchoReference.live())) {
                            // روی موزیک پیوسته جمله هیچ‌وقت تمام نمی‌شود: از نو، و ثانیه‌ی آخر دوباره به تشخیص‌گر
                            // (قبلاً فقط ۳۰۰ میلی‌ثانیه نگه داشته می‌شد و اسمی که روی مرز بود گم می‌شد)
                            try { r.reset() } catch (_: Throwable) {}
                            voskSinceReset = 0L; voskSinceFinal = 0L
                            for (f in recent) try { r.acceptWaveForm(f, f.size); voskFed += f.size; voskSinceReset += f.size; voskSinceFinal += f.size } catch (_: Throwable) {}
                            lead.clear(); repeat(minOf(3, utter.size)) { lead.addLast(utter.removeLast()) }; lead.reverse(); utter.clear()
                            utterFrames = recent.size
                        }
                    } else {
                        if (hitIgnored) {
                            // ۲.۳۲: صدای دیگری اسم را گفت → بی‌صدا، بدون بوق؛ آهنگی که برای شنیدن مکث شده بود ادامه می‌یابد
                            hitIgnored = false
                            AudioDiag.log("wake", "hit ignored by owner-lock → listening again")
                            main.post { listening = false; MediaFocus.release(this@WakeWordService); resumeListening() }
                            loopRun = false
                            break
                        }
                        cap.write(bytes)
                        // ۲.۲۵.۱: کلمه‌های تازه‌ی Vosk بعد از اسم = حرف (حتی وقتی انرژی روی VOICE_COMMUNICATION + NS زیر آستانه است)
                        val fin = try { r.acceptWaveForm(buf, n) } catch (_: Throwable) { false }
                        voskFed += n; voskSinceReset += n; voskSinceFinal += n
                        if (fin) voskSinceFinal = 0L
                        if (fin) { try {
                            val fa = WakeMatcher.parseAlternatives(r.result)
                            fa.firstOrNull()?.first?.takeIf { it.isNotBlank() }?.let { afterFinals.add(it); afterAlts.add(fa.map { a -> a.first }) }
                        } catch (_: Throwable) {} }
                        val partialWords = if (fin) 0 else try { WakeMatcher.parsePartial(r.partialResult).split(' ').count { it.isNotBlank() } } catch (_: Throwable) { 0 }
                        wc?.words(afterFinals.sumOf { it.split(' ').count { w -> w.isNotBlank() } } + partialWords)
                        // بعد از اسم: اگر دستور در همان نفس بود یا بعد از بوق شروع شد، با ۱٫۲ ثانیه سکوت تمام؛ اگر حرفی نزد، بعد از مهلت
                        if (wc?.feed(level, (n * 1000 / 16000).coerceAtLeast(1)) != false) {
                            val pcm = cap.toByteArray()
                            val tailAlts = try { WakeMatcher.parseAlternatives(r.finalResult) } catch (_: Throwable) { emptyList() }
                            val tail = tailAlts.firstOrNull()?.first.orEmpty()
                            val nbest = try { VoskNbest.texts(listOf(wakeAltTexts) + afterAlts + listOf(tailAlts.map { it.first })) } catch (_: Throwable) { emptyList() }
                            val after = (afterFinals + tail).filter { it.isNotBlank() }.joinToString(" ")
                            val voskText = (wakeText + " " + after).trim()
                            loopRun = false
                            val wm = wakeMusic
                            val w = wc
                            // فقط اسم (نه حرفی بعدش، نه کلمه‌ای در همان نفس): نوبت دستور بی‌معطلِ رونویسی شروع می‌شود (AgentService)
                            // ۲.۳۲.۲: پژواک بوق/ته آهنگ (۲۰۰–۳۰۰ میلی‌ثانیه) دیگر «شروع دستور» نیست وقتی Vosk بعد از اسم کلمه‌ای نشنید (FastWake)
                            val nameOnly = w != null && FastWake.nameOnlyAfterCapture(w.nameOnly, hitInline, after.isNotBlank(), w.voicedMs, w.startedByWords)
                            val clip = ClipAudit.forWake(pcm.size, hitPreRollBytes, wakeMusic)
                            AudioDiag.log("wake", "command capture done: ${pcm.size / 32}ms (pre-roll ${preRollMs}ms of ${preRollAvailMs}ms [$preRollWhy], after hit ${w?.capMs ?: 0}ms) " +
                                "end=${w?.endReason} endSilence=${w?.endSilenceNow()}ms voiced=${w?.voicedMs}ms thr=${w?.thr?.toInt()} final=$hitFinal inline=$hitInline " +
                                "nameOnly=$nameOnly strong=$hitStrong, inline words after name=${after.isNotBlank()}${if (w?.startedByWords == true) " (command detected by vosk words, last word at ${w.lastWordAt}ms)" else ""}")
                            // ۲.۳۲: نتیجه‌ی سنجش لحظه‌ی بیدارباش هنوز نیامده؟ (دستور کوتاه) تا ۲ ثانیه صبر
                            var waited = 0
                            while (hitCheckPending && waited < 2000) { Thread.sleep(20); waited += 20 }
                            // ۲.۳۲.۳: سنجش هنوز تمام نشده: حلقه تصمیم می‌گیرد (نامطمئن ≠ رد) و بازخورد بیدارباش (بوق، گوی، مکث آهنگ) را خودش می‌دهد
                            val pendingTok = hitToken
                            if (hitCheckPending && pendingTok != null && pendingTok.claim()) {
                                hitCheckPending = false
                                AudioDiag.log("owner-lock", "wake hit check not ready after ${waited}ms → treated as unsure (not ignored); wake feedback now")
                                val m1 = hitMusic
                                val s1 = hitStrong
                                main.post { onWakeStart(m1, silent = !WakeConfirm.feedbackAtHit(s1)) }
                            }
                            hitToken = null
                            if (hitIgnored) {
                                hitIgnored = false
                                AudioDiag.log("wake", "hit ignored by owner-lock (command already captured, dropped) → listening again")
                                main.post { listening = false; MediaFocus.release(this@WakeWordService); resumeListening() }
                                break
                            }
                            val strong = hitStrong
                            StageTiming.app.captureEnded(if (w?.endReason == "silence") w.endSilenceNow().toLong() else 0L)
                            if (clip.whole || clip.partial) AudioDiag.log("wake", "wake clip under playback: voice check uses only audio after the pause (${clip.cleanFromBytes / 32}ms of ${pcm.size / 32}ms skipped)")
                            val fullPre = hitFullPre
                            val fullPcm = if (fullPre != null && !nameOnly && pcm.size >= hitPreRollBytes) fullPre + pcm.copyOfRange(hitPreRollBytes, pcm.size) else null
                            val variant = hitVariant
                            main.post { onWakeDone(pcm, voskText, wm, nameOnly, strong, clip = clip, fullPcm = fullPcm, variant = variant, voskNbest = nbest) }
                            break
                        }
                    }
                }
            } catch (e: Throwable) {
                wlog("wake: capture error ${e.javaClass.simpleName} ${e.message?.take(60) ?: ""} → retry in 4s")
                AudioDiag.log("wake", "capture error ${e.javaClass.simpleName} ${e.message?.take(60) ?: ""}")
                Reporter.nonFatal("audio.wake", e)
                if (loopRun) main.post { listening = false; main.postDelayed({ resumeListening() }, 4000) }
            } finally {
                try { mic?.release() } catch (_: Throwable) {}
                micOpen = false
                if (owning) OwnCapture.end()
            }
        }
    }

    /** 2.32.43 §141: last time a final result had words that were not the name; why the last hit was (not) trusted */
    @Volatile private var lastWordsAt = 0L
    @Volatile private var hitTrustWhy = ""

    /** ۲.۲۵.۲: نمونه‌های داده‌شده به Vosk (ساعت زمان کلمه‌ها؛ کل عمر تشخیص‌گر و از آخرین reset) */
    @Volatile private var voskFed = 0L
    @Volatile private var voskSinceReset = 0L
    @Volatile private var voskSinceFinal = 0L

    /** ۲.۳۲: سنجش صدای لحظه‌ی بیدارباش (قفل صدای صاحب گوشی) در جریان / نتیجه: نادیده */
    @Volatile private var hitCheckPending = false
    @Volatile private var hitIgnored = false
    /** ۲.۳۲.۳: یک تصمیم برای هر بیدارباش ([HitCheckToken]) و حالت پخش همان لحظه */
    @Volatile private var hitToken: HitCheckToken? = null
    @Volatile private var hitMusic = false

    /** صدای ۱ ثانیه‌ی آزمایش منبع (به حلقه داده می‌شود تا از دست نرود) */
    @Volatile private var pendingFirst: List<ShortArray>? = null

    private fun stopLoop() {
        loopRun = false
        val t = loopThread; loopThread = null
        try { t?.join(600) } catch (_: Throwable) {}
    }

    private fun pauseListening() {
        listening = false
        stopLoop()
    }

    private fun notifyText(t: String) {
        try { getSystemService(NotificationManager::class.java).notify(ID, buildNotification(t)) } catch (_: Exception) {}
    }

    // ───── تشخیص (دقیق؛ WakeMatcher)

    private fun norm(s: String) = WakeMatcher.tokens(s).joinToString(" ")

    /** نتیجه‌ی نهایی یک جمله از Vosk: آیا کلمه‌ی بیدارباش به‌صورت کلمه(های) کامل در یکی از حدس‌های برتر هست؟ */
    @Volatile private var playbackNow = false
    /** ۲.۳۲.۱۰ (بازبینی e): آخرین تطبیق مرحله‌ی ۱ فقط «شکل اول‌پوشیده‌ی اسم» روی آهنگ خود ولورا بود ⇒ سنجش ابری اسم واقعاً تصمیم می‌گیرد */
    @Volatile private var lastSpotVariant = false
    @Volatile private var hitVariant = false

    private fun wakeIn(json: String?): Boolean {
        if (!listening || json == null) return false
        if (prefs.callAwareMic && CallMonitor.inCall()) return false
        val alts = WakeMatcher.parseAlternatives(json)
        if (alts.isEmpty()) return false
        val sens = WakeArm.sensitivity(prefs.wakeSensitivity, playbackNow)
        // ۲.۳۲.۶: اسم دلخواه با واکه‌ی آخر دیگر («ساره») فقط وقتی رونویسی ابری بعدش اسم را تأیید می‌کند (هرگز «مطمئن» نیست)
        val ok = WakeMatcher.spot(alts, prefs.wakePhrase, sens) ||
            (prefs.wakeVerify && WakeMatcher.spotFuzzy(alts, prefs.wakePhrase, sens).also { if (it) AudioDiag.log("wake", "stage-1 name-key match (other final vowel) → weak hit, cloud check decides") })
        // ۲.۳۲.۱۰ §12: روی آهنگ خود ولورا (AEC زنده) شکل‌های اول‌پوشیده‌ی اسم = بیدارباش ضعیف؛ مرحله‌ی ۲ تصمیم می‌گیرد
        val weakPlayback = !ok && prefs.wakeVerify && playbackNow && EchoReference.live() && WakeMatcher.spotPlayback(alts, prefs.wakePhrase, sens)
        if (weakPlayback) AudioDiag.log("wake", "stage-1 playback variant «${alts.firstOrNull()?.first?.take(30)}» over own music → weak hit, cloud name check decides")
        lastSpotVariant = weakPlayback
        return (ok || weakPlayback) && System.currentTimeMillis() - lastTrigger > 2500
    }

    /** [silent] ۲.۳۲.۱۱ §26 (WakeConfirm): بیدارباش ضعیف — بی بوق و بی گوی تا سنجش ابری اسم را تأیید کند (فقط مکث پخش برای شنیدن دستور) */
    private fun onWakeStart(music: Boolean = false, bare: Boolean = false, silent: Boolean = false, afterOwnerCheck: Boolean = false) {
        lastTrigger = System.currentTimeMillis()
        // ۲.۲۷ (#12): خود گوشی همین حالا گفتار از بلندگو پخش می‌کند؟ (پیش از آن‌که پخش‌ها برای گوش دادن مکث کنند)
        if (prefs.antiReplay) WakeEvidence.noteWake(this) else WakeEvidence.deviceSpeechAt = 0L
        // وسط پخش (موزیک یا ویدیوی هر اپی)، صدا «آرام» می‌شود تا دستور بعد از اسم شنیده شود (بعد از گفت‌وگو برمی‌گردد)؛
        // اگر آرام کردن ممکن نشد، پخش موقتاً مکث می‌کند
        // وسط پخش: پخش‌کننده‌ی ولورا (همین الان در حلقه مکث شد) / اپ‌های دیگر با فوکوس موقت مکث می‌کنند تا دستور شنیده شود
        if (music || LocalPlayer.heldForListening) wlog("wake under playback: ${MediaFocus.hold(this)}")
        SpeechLatency.mark("wake")
        // اتصال صدای Live همین حالا گرم شود تا جواب بی‌معطلی گفته شود
        try { DastyarApp.app.speaker.prewarm() } catch (_: Exception) {}
        // ۲.۲۵.۲: اتصال HTTP مدل هم (رونویسی و مسیر سریع بی ساخت اتصال تازه)
        try { GeminiClient.prewarm(DastyarApp.app.prefs) } catch (_: Throwable) {}
        // ۲.۳۲.۲: اسم تنها با سلام ذخیره‌شده: سلام خودش بازخورد فوری است (بوق + سلام پشت هم کند و شلوغ)
        val cached = bare && try { DastyarApp.app.speaker.anyQuickCached(WakeGreeting.ALL.map { it.spoken }) } catch (_: Throwable) { false }
        if (silent) {
            AudioDiag.log("wake", "weak hit (stage-1 not confident) → no beep/orb until the cloud transcript confirms the name")
            StageTiming.app.feedback("silent (weak hit, waiting for the name check)")?.let { wlog(it) }
            return
        }
        if (!bare || FastWake.beepOnBare(cached)) beep()
        // ۲.۲۹.۳: فقط وقتی صفحه‌ی اصلی جلو نیست گوی شناور؛ داخل اپ نشان سربرگ اُرب می‌شود (یک گوی برای هر بیدار شدن)
        val svc = AgentService.instance
        if (svc != null && svc.showOverlay()) svc.overlay.showListening("")
        else AgentService.listeners.toList().forEach { try { it.onWake() } catch (_: Throwable) {} }
        // ۲.۳۲.۱۶ §82 (FeedbackLabel): با قفل صدا بوق بعد از سنجش صدای لحظه‌ی بیدارباش است (علت ~۵۰۰ms)
        StageTiming.app.feedback(FeedbackLabel.of(bare, cached, afterOwnerCheck))?.let { wlog(it) }
    }

    private fun onWakeDone(pcm: ByteArray, voskText: String = "", music: Boolean = false, nameOnly: Boolean = false, strong: Boolean = false,
                           fast: Boolean = false, clip: ClipAudit.Clip = ClipAudit.CLEAN, fullPcm: ByteArray? = null, variant: Boolean = false,
                           voskNbest: List<String> = emptyList()) {
        hitInProgress = false
        listening = false
        loopThread = null
        val agent = AgentService.instance
        if (agent == null) {
            MediaFocus.release(this)
            val st = A11yCheck.state(this)
            A11yCheck.logIfChanged(this, st)
            notifyText(if (st == A11yCheck.State.ENABLED_NOT_RUNNING) "«کنترل صفحه» روشن است ولی اجرا نمی‌شود؛ در دسترس‌پذیری یک بار خاموش و روشنش کنید."
                else "«کنترل صفحه» خاموش است؛ برای روشن کردن بزنید.")
            main.postDelayed({ resumeListening() }, 5000)
            return
        }
        val started = agent.startVoiceSession(fromWake = true, firstPcm = pcm, firstVosk = voskText, wakeMusic = music, wakeNameOnly = nameOnly, wakeStrong = strong,
            wakeFast = fast, wakeClip = clip, wakeFullPcm = fullPcm, wakeVariant = variant, wakeVoskNbest = voskNbest)
        if (!started) {
            // گفت‌وگو شروع نشد (مثلاً تماس واقعی یا گفت‌وگوی دیگری باز است): موزیک برگردد و بیدارباش فوراً دوباره گوش بدهد،
            // نه این‌که ۱۵ ثانیه کر بماند
            wlog("wake: session not started → re-arm now")
            if (!agent.voiceSessionActive) MediaFocus.release(this)
            main.postDelayed({ resumeListening() }, 800)
            return
        }
        main.postDelayed({ if (!agent.voiceSessionActive && !agent.isRunning) resumeListening() }, 15000)
    }

    private fun beep() = Sounds.wake(this)

    override fun onDestroy() {
        running = null
        destroyed = true
        main.removeCallbacks(watchdog)
        CallMonitor.removeListener(callListener)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        pauseListening()
        try { rec?.close() } catch (_: Throwable) {}
        // ۲.۲۵.۲: مدل ممکن است همین حالا در ضبط حرف کاربر (VoskTap) استفاده شود؛ آن‌وقت آخرین کاربر می‌بندد
        if (VoskShare.retire(model)) try { model?.close() } catch (_: Throwable) {}
        rec = null; model = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "wake"
        private const val ID = 7001
        private const val ACTION_STOP = "stop"
        private const val WATCHDOG_MS = 5000L
        @Volatile private var running: WakeWordService? = null
        val isRunning get() = running != null

        /** ۲.۳۲.۵: بیدارباش خورده و دستور در حال ضبط است (هنوز گفت‌وگو شروع نشده): ساختن صدای سلام‌ها در پس‌زمینه صبر کند */
        @Volatile var hitInProgress = false

        /** میکروفون حلقه‌ی بیدارباش الان باز است؟ */
        @Volatile var micOpen = false
            private set

        /** صبر (حداکثر [maxMs]) تا حلقه‌ی بیدارباش میکروفون را رها کند؛ پیش از ضبط نوبت گفت‌وگو */
        suspend fun awaitMicReleased(maxMs: Long) {
            var w = 0L
            while (micOpen && w < maxMs) { kotlinx.coroutines.delay(20); w += 20 }
            if (micOpen) AudioDiag.log("turn", "wake loop still holds the mic after ${maxMs}ms")
        }

        /** فقط وقتی اپ روی صفحه است صدا زده شود. */
        fun start(ctx: Context) {
            val p = DastyarApp.app.prefs
            if (!p.wakeEnabled || !WakeModel.isReady(ctx, p.wakePhrase)) return
            if (running != null) { running?.let { s -> s.main.post { s.phraseNorm = s.norm(p.wakePhrase); s.resumeListening() } }; return }
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java)) } catch (_: Exception) {}
        }

        fun stop(ctx: Context) { running?.let { s -> s.main.post { s.stopEverything() } } ?: ctx.stopService(Intent(ctx, WakeWordService::class.java)) }

        fun resume(ctx: Context) { running?.let { s -> s.main.postDelayed({ s.resumeListening() }, 600) } }

        fun pause() { running?.let { s -> s.main.post { s.pauseListening() } } }

        /** 2.32.47 §146 e: mute changed — stop or resume listening and redraw the notification */
        fun muteChanged() { running?.let { s -> s.main.post { s.mutedShown = false; if (s.prefs.micMuted) s.resumeListening() else { s.notifyText("بگویید «${s.prefs.wakePhrase}»"); s.resumeListening() } } } }

        fun restart(ctx: Context) {
            val s = running
            if (s == null) { start(ctx); return }
            // کلمه یا مدل عوض شده: کامل از نو
            s.main.post { s.stopEverything(); Handler(Looper.getMainLooper()).postDelayed({ start(ctx) }, 700) }
        }
    }
}
