package ir.dastyar.agent

import android.Manifest
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import kotlinx.coroutines.delay
import java.util.concurrent.CopyOnWriteArraySet

/**
 * آگاهی از تماس تلفنی:
 *  - حالت صدای گوشی (AudioManager.mode) بدون هیچ اجازه‌ای: اندروید ۱۲+ با شنونده، پایین‌تر با بررسی هر ۱ ثانیه.
 *  - وضعیت خط (TelephonyCallback / PhoneStateListener) فقط اگر کاربر اجازه‌ی اختیاری «وضعیت تلفن» را داده باشد.
 * وقتی تماسی (تلفنی یا VoIP مثل واتساپ) شروع می‌شود، بیدارباش و گفت‌وگوی صوتی میکروفون را رها می‌کنند و بعد از پایان تماس برمی‌گردند.
 *
 * صادق بودن: از این منابع فقط «شماره‌گیری / خط باز است (off-hook) / تمام شد» معلوم می‌شود.
 * «جواب داد»، «اشغال بود» یا «رد کرد» را فقط اپ تلفن پیش‌فرض می‌فهمد؛ ولورا هرگز این‌ها را ادعا نمی‌کند.
 */
object CallMonitor {
    enum class Line { UNKNOWN, IDLE, RINGING, OFFHOOK }

    @Volatile var line = Line.UNKNOWN
        private set
    /** شنونده‌ی وضعیت خط ثبت شده (یعنی اجازه‌ی وضعیت تلفن هست). */
    @Volatile var telephonyActive = false
        private set

    private var app: Context? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var started = false
    @Volatile private var lastInCall = false
    private val listeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

    /** تماسی که خود ولورا گرفته؛ برای گزارش صادقانه‌ی پایان آن. */
    private class Tracked(val label: String, val at: Long) { @Volatile var offhookAt = 0L; @Volatile var sawCall = false }
    @Volatile private var tracked: Tracked? = null
    /** وقتی تماسِ گرفته‌شده توسط ولورا تمام شد: (اسم، چند ثانیه خط باز بود یا ‎-1 اگر نامعلوم) */
    @Volatile var onTrackedEnded: ((String, Long) -> Unit)? = null

    fun addListener(l: (Boolean) -> Unit) { listeners.add(l) }
    fun removeListener(l: (Boolean) -> Unit) { listeners.remove(l) }

    fun start(ctx: Context) {
        if (started) return
        app = ctx.applicationContext
        started = true
        try { registerMode() } catch (_: Throwable) {}
        refreshTelephony()
        main.post { evaluate() }
    }

    private fun am(): AudioManager? = app?.getSystemService(AudioManager::class.java)

    /** حالت صدا: زنگ، تماس، تماس اینترنتی، غربالگری… (هر چیزی جز عادی). حالتی که ضبط خود ولورا روی موزیک ساخته تماس نیست. */
    fun audioModeInCall(): Boolean = try {
        val m = am()?.mode ?: AudioManager.MODE_NORMAL
        val now = System.currentTimeMillis()
        if (m != lastMode) {
            lastMode = m; modeChangedAt = now
            // تصمیم «کار خود ولوراست؟» همین لحظه‌ی تغییر گرفته می‌شود و تا تغییر بعدی می‌ماند (AudioModePolicy.attributeChange)
            ownMode = AudioModePolicy.attributeChange(m, now, OwnCapture.active, OwnCapture.chainStart, OwnCapture.endedAt, mediaPlaying())
            log("audio mode → $m (own capture ${if (OwnCapture.active) "${now - OwnCapture.since}ms" else "off"}, attributed to Velora=$ownMode)")
            ensurePoll()
        }
        val voice = AudioModePolicy.isCommunication(m) && voiceCallAudio()
        AudioModePolicy.isCall(m, ownMode, voice)
    } catch (_: Exception) { false }

    @Volatile private var lastMode = AudioManager.MODE_NORMAL
    @Volatile private var modeChangedAt = 0L
    @Volatile private var ownMode = false
    private fun log(m: String) { try { DastyarApp.app.speaker.log(m) } catch (_: Throwable) {} }

    private fun usages(): List<Int> = try {
        am()?.activePlaybackConfigurations?.map { it.audioAttributes.usage } ?: emptyList()
    } catch (_: Throwable) { emptyList() }

    /** صدای واقعی تماس (USAGE_VOICE_COMMUNICATION) الان پخش می‌شود؟ (صدای خود ولورا USAGE_MEDIA/ASSISTANT است) */
    private fun voiceCallAudio(): Boolean = PlaybackUsage.voiceCall(usages())

    /** موزیک/ویدیو در حال پخش (اپ دیگر یا پخش‌کننده‌ی داخلی ولورا) */
    private fun mediaPlaying(): Boolean = try { LocalPlayer.isPlaying() || am()?.isMusicActive == true || PlaybackUsage.media(usages()) } catch (_: Throwable) { false }

    private fun audioModeIsCall(): Boolean = try { am()?.mode == AudioManager.MODE_IN_CALL } catch (_: Exception) { false }

    fun inCall(): Boolean = line == Line.RINGING || line == Line.OFFHOOK || audioModeInCall()

    // ───── حالت صدا
    private val poll = object : Runnable {
        override fun run() { evaluate(); if (started) main.postDelayed(this, 1000) }
    }

    private fun registerMode() {
        val a = am() ?: return
        if (Build.VERSION.SDK_INT >= 31) a.addOnModeChangedListener(app!!.mainExecutor) { evaluate() }
        else { polling = true; main.postDelayed(poll, 1000) }
    }

    /**
     * اندروید ۱۲+ فقط با تغییر حالت خبر می‌دهد؛ ولی تا وقتی حالت عادی نیست باید هر ثانیه دوباره بررسی شود
     * (مثلاً صدای تماس اینترنتی کمی بعد از تغییر حالت شروع می‌شود، یا تماس تمام شد).
     */
    @Volatile private var polling = false
    private val modePoll = object : Runnable {
        override fun run() {
            evaluate()
            if (lastMode != AudioManager.MODE_NORMAL || lastInCall) main.postDelayed(this, 1000) else polling = false
        }
    }
    private fun ensurePoll() {
        if (polling) return
        polling = true
        main.postDelayed(modePoll, 1000)
    }

    // ───── وضعیت خط (اختیاری)
    private var cb31: Any? = null
    @Suppress("DEPRECATION") private var legacy: PhoneStateListener? = null

    /** بعد از گرفتن اجازه‌ی وضعیت تلفن دوباره صدا زده شود. */
    fun refreshTelephony() {
        val c = app ?: return
        if (telephonyActive) return
        val run = Runnable {
            try {
                val tm = c.getSystemService(TelephonyManager::class.java) ?: return@Runnable
                if (Build.VERSION.SDK_INT >= 31) {
                    if (!HelperActivity.has(c, Manifest.permission.READ_PHONE_STATE)) return@Runnable
                    val cb = CallStateCb31 { s -> onLineState(s) }
                    tm.registerTelephonyCallback(c.mainExecutor, cb)
                    cb31 = cb
                } else {
                    @Suppress("DEPRECATION")
                    val l = object : PhoneStateListener() {
                        @Deprecated("") override fun onCallStateChanged(state: Int, phoneNumber: String?) { onLineState(state) }
                    }
                    @Suppress("DEPRECATION") tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
                    legacy = l
                }
                telephonyActive = true
            } catch (_: Throwable) { telephonyActive = false }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    @RequiresApi(31)
    private class CallStateCb31(val f: (Int) -> Unit) : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) = f(state)
    }

    private fun onLineState(s: Int) {
        line = when (s) {
            TelephonyManager.CALL_STATE_IDLE -> Line.IDLE
            TelephonyManager.CALL_STATE_RINGING -> Line.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> Line.OFFHOOK
            else -> Line.UNKNOWN
        }
        if (line == Line.OFFHOOK) tracked?.let { t -> if (t.offhookAt == 0L) t.offhookAt = System.currentTimeMillis(); t.sawCall = true }
        evaluate()
    }

    // ───── تشخیص شروع/پایان (پایان با ۱٫۵ ثانیه تأخیر تا پرش‌های کوتاه حالت صدا حساب نشود)
    private val endCheck = Runnable {
        if (!inCall() && lastInCall) { lastInCall = false; fire(false); finishTracked() }
    }

    private fun evaluate() {
        val now = inCall()
        tracked?.let { t -> if (now && (audioModeIsCall() || line == Line.OFFHOOK)) { t.sawCall = true; if (t.offhookAt == 0L) t.offhookAt = System.currentTimeMillis() } }
        if (now) {
            main.removeCallbacks(endCheck)
            if (!lastInCall) { lastInCall = true; fire(true) }
        } else if (lastInCall) {
            main.removeCallbacks(endCheck); main.postDelayed(endCheck, 1500)
        } else {
            // تماسی که ولورا گرفت ولی هیچ‌وقت شروعش دیده نشد: بعد از ۲ دقیقه فراموش شود
            tracked?.let { t -> if (!t.sawCall && System.currentTimeMillis() - t.at > 120_000) tracked = null }
        }
    }

    private fun fire(inCall: Boolean) {
        log("call monitor: in call=$inCall (line=$line, mode=$lastMode)")
        listeners.forEach { l -> try { l(inCall) } catch (_: Throwable) {} }
    }

    private fun finishTracked() {
        val t = tracked ?: return
        if (!t.sawCall) return
        tracked = null
        val secs = if (t.offhookAt > 0) (System.currentTimeMillis() - t.offhookAt) / 1000 else -1L
        try { onTrackedEnded?.invoke(t.label, secs) } catch (_: Throwable) {}
    }

    /** ولورا همین الان تماسی فرستاد؛ پایانش گزارش شود. */
    fun trackOutgoing(label: String) { tracked = Tracked(label, System.currentTimeMillis()) }

    enum class Evidence { LINE_OFFHOOK, AUDIO_MODE, NONE }

    /**
     * تا timeoutMs صبر می‌کند تا نشانه‌ی واقعی شروع تماس دیده شود:
     * LINE_OFFHOOK = خط تلفن باز شد (با اجازه‌ی وضعیت تلفن)، AUDIO_MODE = حالت صدای گوشی «تماس» شد، NONE = هیچ نشانه‌ای.
     * هیچ‌کدام یعنی «طرف جواب داد» نیست.
     */
    suspend fun awaitDialing(timeoutMs: Long): Evidence {
        val t0 = System.currentTimeMillis()
        var sawMode = false
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            if (line == Line.OFFHOOK) return Evidence.LINE_OFFHOOK
            if (audioModeIsCall()) {
                sawMode = true
                // اگر شنونده‌ی خط هست، کمی صبر کن تا off-hook هم برسد
                if (!telephonyActive || System.currentTimeMillis() - t0 > 1500) return Evidence.AUDIO_MODE
            }
            delay(150)
        }
        return if (line == Line.OFFHOOK) Evidence.LINE_OFFHOOK else if (sawMode) Evidence.AUDIO_MODE else Evidence.NONE
    }
}
