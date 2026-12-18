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
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import kotlin.concurrent.thread

/**
 * گوش دادن آفلاین برای کلمه‌ی بیدارباش.
 * - فقط از داخل اپ (پیش‌زمینه) شروع می‌شود؛ اندروید اجازه‌ی میکروفون پس‌زمینه را جور دیگری نمی‌دهد.
 * - به‌طور پیش‌فرض وقتی صفحه خاموش است گوش نمی‌دهد تا باتری مصرف نشود.
 * - یک Recognizer برای همیشه ساخته و دوباره استفاده می‌شود (بدون نشت حافظه).
 */
class WakeWordService : Service(), RecognitionListener {

    private var model: Model? = null
    private var rec: Recognizer? = null
    private var speech: SpeechService? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var phraseNorm = ""
    private var listening = false
    private var lastTrigger = 0L
    private var loading = false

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
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "گوش دادن دستیار", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false); setSound(null, null)
            })
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("دستیار آماده است")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true).setSilent(true)
            .setContentIntent(open)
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
                main.post {
                    loading = false
                    if (running == null) { r.close(); m.close(); return@post }
                    model = m; rec = r
                    resumeListening()
                }
            } catch (e: Throwable) {
                main.post { loading = false; notifyText("مدل بیدارباش بارگذاری نشد؛ از تنظیمات دوباره فعال کنید."); stopEverything() }
            }
        }
    }

    private fun screenOn() = getSystemService(PowerManager::class.java).isInteractive

    private fun resumeListening() {
        val r = rec ?: return
        if (running == null || listening) return
        if (!prefs.wakeScreenOff && !screenOn()) return
        val agent = AgentService.instance
        if (agent != null && (agent.voiceSessionActive || agent.isRunning)) return
        if (DastyarApp.app.speaker.isSpeaking) { main.postDelayed({ resumeListening() }, 800); return }
        try {
            r.reset()
            startLoop(r)
            listening = true
        } catch (_: Throwable) {
            listening = false
            main.postDelayed({ resumeListening() }, 4000)
        }
    }

    // حلقه‌ی ضبط خودمان با حذف پژواک (AEC): صدای آهنگی که خود گوشی پخش می‌کند از میکروفون کم می‌شود
    // تا «سارا» گفتن وسط موزیک هم شنیده شود.
    @Volatile private var loopRun = false
    private var loopThread: Thread? = null

    @SuppressLint("MissingPermission")
    private fun startLoop(r: Recognizer) {
        stopLoop()
        loopRun = true
        loopThread = thread(name = "wake-loop") {
            var rec: android.media.AudioRecord? = null
            var aec: android.media.audiofx.AcousticEchoCanceler? = null
            var ns: android.media.audiofx.NoiseSuppressor? = null
            try {
                val min = android.media.AudioRecord.getMinBufferSize(16000, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                rec = android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000,
                    android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400))
                if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) throw IllegalStateException("mic")
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) aec = android.media.audiofx.AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) ns = android.media.audiofx.NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
                rec.startRecording()
                val buf = ShortArray(1600) // ۱۰۰ میلی‌ثانیه
                // «سارا، آهنگ فلان رو پخش کن» در یک نفس: صدای قبل و بعد از اسم نگه داشته می‌شود و یک‌جا فرستاده می‌شود
                val ring = ArrayDeque<ByteArray>()
                val rms = ArrayDeque<Double>()
                var capturing = false
                val cap = java.io.ByteArrayOutputStream()
                var silence = 0; var voiced = 0; var capMs = 0; var thr = 350.0
                while (loopRun) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) { Thread.sleep(20); continue }
                    val bytes = ByteArray(n * 2)
                    var sum = 0.0
                    for (i in 0 until n) { val v = buf[i].toInt(); sum += v.toDouble() * v; bytes[2 * i] = (v and 0xff).toByte(); bytes[2 * i + 1] = (v shr 8).toByte() }
                    val level = kotlin.math.sqrt(sum / n)
                    if (!capturing) {
                        ring.addLast(bytes); if (ring.size > 30) ring.removeFirst()
                        rms.addLast(level); if (rms.size > 30) rms.removeFirst()
                        val hit = if (r.acceptWaveForm(buf, n)) wakeIn(r.result, "text") else wakeIn(r.partialResult, "partial")
                        if (hit) {
                            capturing = true
                            ring.forEach { cap.write(it) }; ring.clear()
                            val noise = rms.sorted().let { it[it.size / 4] }
                            thr = maxOf(noise * 2.5, 300.0)
                            silence = 0; voiced = 0; capMs = 0
                            main.post { onWakeStart() }
                        }
                    } else {
                        cap.write(bytes); capMs += 100
                        if (level > thr) { voiced += 100; silence = 0 } else silence += 100
                        // بعد از اسم اگر حرفی نزد (۱٫۲ ثانیه سکوت) یا حرفش تمام شد، تمام
                        if ((silence >= 1200 && capMs >= 1200) || capMs >= 15000) {
                            val pcm = cap.toByteArray()
                            loopRun = false
                            main.post { onWakeDone(pcm) }
                            break
                        }
                    }
                }
            } catch (_: Throwable) {
                if (loopRun) main.post { listening = false; main.postDelayed({ resumeListening() }, 4000) }
            } finally {
                try { rec?.stop() } catch (_: Throwable) {}
                try { aec?.release(); ns?.release(); rec?.release() } catch (_: Throwable) {}
            }
        }
    }

    private fun stopLoop() {
        loopRun = false
        val t = loopThread; loopThread = null
        try { t?.join(600) } catch (_: Throwable) {}
    }

    private fun pauseListening() {
        listening = false
        stopLoop()
        val s = speech; speech = null
        try { s?.stop(); s?.shutdown() } catch (_: Throwable) {}
    }

    private fun notifyText(t: String) {
        try { getSystemService(NotificationManager::class.java).notify(ID, buildNotification(t)) } catch (_: Exception) {}
    }

    // ───── تشخیص

    private fun norm(s: String) = s.lowercase()
        .replace('ي', 'ی').replace('ك', 'ک').replace('ة', 'ه').replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
        .replace(Regex("[\\u064B-\\u065F\\u0670\\u200c\\s\\p{Punct}]"), "")

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return 1.0 - dp[b.length].toDouble() / maxOf(a.length, b.length)
    }

    private fun matches(heard: String): Boolean {
        val h = norm(heard)
        if (h.isEmpty() || phraseNorm.isEmpty()) return false
        if (h.contains(phraseNorm)) return true
        val threshold = 0.9 - prefs.wakeSensitivity / 100.0 * 0.3   // ۰٫۶ تا ۰٫۹
        val l = phraseNorm.length
        for (len in maxOf(1, l - 2)..(l + 2)) {
            var i = 0
            while (i + len <= h.length) {
                if (similarity(h.substring(i, i + len), phraseNorm) >= threshold) return true
                i++
            }
        }
        return false
    }

    private fun wakeIn(json: String?, key: String): Boolean {
        if (!listening || json == null) return false
        val text = try { JSONObject(json).optString(key) } catch (_: Exception) { "" }
        if (text.isBlank()) return false
        return matches(text) && System.currentTimeMillis() - lastTrigger > 2500
    }

    private fun onWakeStart() {
        lastTrigger = System.currentTimeMillis()
        beep()
        AgentService.instance?.overlay?.showListening("")
    }

    private fun onWakeDone(pcm: ByteArray) {
        listening = false
        loopThread = null
        val agent = AgentService.instance
        if (agent == null) {
            notifyText("«کنترل صفحه» خاموش است؛ برای روشن کردن بزنید.")
            main.postDelayed({ resumeListening() }, 5000)
            return
        }
        agent.startVoiceSession(fromWake = true, firstPcm = pcm)
        main.postDelayed({ if (!agent.voiceSessionActive && !agent.isRunning) resumeListening() }, 15000)
    }

    private fun check(json: String?, key: String) {
        if (!listening || json == null) return
        val text = try { JSONObject(json).optString(key) } catch (_: Exception) { "" }
        if (text.isBlank()) return
        if (matches(text) && System.currentTimeMillis() - lastTrigger > 2500) {
            lastTrigger = System.currentTimeMillis()
            main.post { trigger() }
        }
    }

    private fun beep() = Sounds.wake(this)

    private fun trigger() {
        pauseListening()
        beep()
        val agent = AgentService.instance
        if (agent == null) {
            notifyText("«کنترل صفحه» خاموش است؛ برای روشن کردن بزنید.")
            main.postDelayed({ resumeListening() }, 5000)
        } else {
            main.postDelayed({ agent.startVoiceCommand(fromWake = true) }, 650)
            // اگر به هر دلیلی جلسه‌ی صوتی شروع نشد، بعد از مدتی دوباره گوش بده
            main.postDelayed({ if (!agent.voiceSessionActive && !agent.isRunning) resumeListening() }, 15000)
        }
    }

    override fun onPartialResult(hypothesis: String?) = check(hypothesis, "partial")
    override fun onResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onFinalResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onError(exception: Exception?) { main.post { pauseListening(); main.postDelayed({ resumeListening() }, 3000) } }
    override fun onTimeout() { main.post { pauseListening(); resumeListening() } }

    override fun onDestroy() {
        running = null
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        pauseListening()
        try { rec?.close() } catch (_: Throwable) {}
        try { model?.close() } catch (_: Throwable) {}
        rec = null; model = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "wake"
        private const val ID = 7001
        private const val ACTION_STOP = "stop"
        @Volatile private var running: WakeWordService? = null
        val isRunning get() = running != null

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

        fun restart(ctx: Context) {
            val s = running
            if (s == null) { start(ctx); return }
            // کلمه یا مدل عوض شده: کامل از نو
            s.main.post { s.stopEverything(); Handler(Looper.getMainLooper()).postDelayed({ start(ctx) }, 700) }
        }
    }
}
