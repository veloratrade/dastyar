package ir.dastyar.agent

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
 * گوش دادن دائمی و آفلاین برای کلمه‌ی بیدارباش.
 * اندروید برای میکروفون پس‌زمینه یک اعلان کوچک الزامی می‌کند (بی‌صدا و کم‌اهمیت).
 */
class WakeWordService : Service(), RecognitionListener {

    private var model: Model? = null
    private var speech: SpeechService? = null
    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private var phraseNorm = ""
    private var paused = false
    private var lastTrigger = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = DastyarApp.app.prefs
        running = this
        LibVosk.setLogLevel(LogLevel.WARNINGS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.wakeEnabled = false
                stopSelf(); return START_NOT_STICKY
            }
            ACTION_RESUME -> { resumeListening(); return START_STICKY }
        }
        if (!goForeground()) { stopSelf(); return START_NOT_STICKY }
        phraseNorm = norm(prefs.wakePhrase)
        if (model == null) loadModelAndListen() else resumeListening()
        return START_STICKY
    }

    private fun goForeground(): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "گوش دادن دستیار", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false); setSound(null, null)
            })
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("دستیار آماده است")
            .setContentText("بگویید «${prefs.wakePhrase}»")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true).setSilent(true)
            .setContentIntent(open)
            .addAction(0, "خاموش کردن", stop)
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(ID, n)
            true
        } catch (_: Exception) { false }
    }

    private fun loadModelAndListen() {
        val dir = WakeModel.dir(this, prefs.wakePhrase)
        if (!WakeModel.isReady(this, prefs.wakePhrase)) { stopSelf(); return }
        thread {
            try {
                model = Model(dir.absolutePath)
                main.post { resumeListening() }
            } catch (_: Exception) { main.post { stopSelf() } }
        }
    }

    private fun resumeListening() {
        val m = model ?: return
        val agent = AgentService.instance
        if (agent != null && (agent.voiceSessionActive || agent.isRunning)) return
        if (DastyarApp.app.speaker.isSpeaking) { main.postDelayed({ resumeListening() }, 800); return }
        try {
            speech?.shutdown()
            val rec = Recognizer(m, 16000f)
            speech = SpeechService(rec, 16000f).also { it.startListening(this) }
            paused = false
        } catch (_: Exception) {
            main.postDelayed({ resumeListening() }, 3000)
        }
    }

    private fun pauseListening() {
        paused = true
        try { speech?.stop(); speech?.shutdown() } catch (_: Exception) {}
        speech = null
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
        val threshold = 0.9 - prefs.wakeSensitivity / 100.0 * 0.3   // ۰.۶ تا ۰.۹
        val L = phraseNorm.length
        for (len in maxOf(1, L - 2)..(L + 2)) {
            var i = 0
            while (i + len <= h.length) {
                if (similarity(h.substring(i, i + len), phraseNorm) >= threshold) return true
                i++
            }
        }
        return false
    }

    private fun check(json: String?, key: String) {
        if (paused || json == null) return
        val text = try { JSONObject(json).optString(key) } catch (_: Exception) { "" }
        if (text.isBlank()) return
        if (matches(text) && System.currentTimeMillis() - lastTrigger > 2500) {
            lastTrigger = System.currentTimeMillis()
            trigger()
        }
    }

    private fun trigger() {
        pauseListening()
        try { ToneGenerator(AudioManager.STREAM_MUSIC, 70).startTone(ToneGenerator.TONE_PROP_BEEP, 120) } catch (_: Exception) {}
        val agent = AgentService.instance
        if (agent == null) {
            // دسترس‌پذیری خاموش است: اپ را باز کن
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("voice", true))
            main.postDelayed({ resumeListening() }, 8000)
        } else {
            main.postDelayed({ agent.startVoiceCommand(fromWake = true) }, 250)
        }
    }

    override fun onPartialResult(hypothesis: String?) = check(hypothesis, "partial")
    override fun onResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onFinalResult(hypothesis: String?) = check(hypothesis, "text")
    override fun onError(exception: Exception?) { main.postDelayed({ resumeListening() }, 2000) }
    override fun onTimeout() { resumeListening() }

    override fun onDestroy() {
        running = null
        pauseListening()
        model?.close(); model = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "wake"
        private const val ID = 7001
        private const val ACTION_STOP = "stop"
        private const val ACTION_RESUME = "resume"
        @Volatile private var running: WakeWordService? = null
        val isRunning get() = running != null

        fun start(ctx: Context) {
            val p = DastyarApp.app.prefs
            if (!p.wakeEnabled || !WakeModel.isReady(ctx, p.wakePhrase)) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java)) } catch (_: Exception) {}
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WakeWordService::class.java)) }

        /** بعد از پایان گفت‌وگوی صوتی */
        fun resume(ctx: Context) {
            val s = running ?: return
            s.main.postDelayed({ s.resumeListening() }, 600)
        }

        /** وقتی کاربر دکمه‌ی میکروفون را زد، موقتاً میکروفون را آزاد کن */
        fun pause() { running?.let { s -> s.main.post { s.pauseListening() } } }

        fun restart(ctx: Context) { stop(ctx); Handler(Looper.getMainLooper()).postDelayed({ start(ctx) }, 500) }
    }
}
