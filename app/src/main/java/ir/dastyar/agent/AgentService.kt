package ir.dastyar.agent

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** سرویس دسترس‌پذیری: چشم و دستِ دستیار. */
class AgentService : AccessibilityService() {

    lateinit var prefs: Prefs
    lateinit var overlay: Overlay
    lateinit var actions: ActionExecutor
    private lateinit var runner: AgentRunner
    private lateinit var voice: VoiceInput
    val speaker get() = DastyarApp.app.speaker

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    @Volatile private var taskRunning = false
    val isRunning get() = taskRunning || job?.isActive == true
    @Volatile var voiceSessionActive = false
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = DastyarApp.app.prefs
        overlay = Overlay(this)
        actions = ActionExecutor(this)
        runner = AgentRunner(this, prefs)
        voice = VoiceInput(this, prefs)
        instance = this
        listeners.toList().forEach { it.onServiceStateChanged(true) }
        // میان‌بر دسترس‌پذیری (مثلاً نگه داشتن هم‌زمان دو دکمه‌ی صدا): بدون میکروفون همیشه‌روشن صدا زده می‌شود
        if (android.os.Build.VERSION.SDK_INT >= 26) try {
            accessibilityButtonController.registerAccessibilityButtonCallback(object : android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: android.accessibilityservice.AccessibilityButtonController) {
                    if (sessionActive) endVoiceSession(userStopped = true) else startVoiceSession(fromWake = false)
                }
            })
        } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        listeners.toList().forEach { it.onServiceStateChanged(false) }
        job?.cancel()
        scope.cancel()
        if (::voice.isInitialized) voice.cancel()
        if (::overlay.isInitialized) overlay.detach()
        super.onDestroy()
    }

    fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** شروع یک کار جدید. fromApp = از داخل صفحه‌ی گفت‌وگو */
    fun startTask(request: String, fromApp: Boolean = false) {
        if (request.isBlank()) return
        job?.cancel()
        speaker.stop()
        job = scope.launch { runTask(request, fromApp) }
    }

    private suspend fun runTask(request: String, fromApp: Boolean) {
        DastyarApp.app.chat.add("user", request)
        // تا آخر کار میکروفون در دسترس بماند (برای تأیید صوتی وقتی دستیار داخل اپ دیگری است)
        val holdMic = !sessionActive && !WakeWordService.isRunning
        if (holdMic) MicHoldService.start(this)
        taskRunning = true
        notifyRunning(true)
        try {
            runner.run(request, fromApp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "خطای ناشناخته"
            if (!inApp()) overlay.showError(msg)
            onReply("⚠️ $msg", speak = false)
        } finally {
            if (holdMic && !sessionActive) MicHoldService.stop(this)
            taskRunning = false
            notifyRunning(false)
            if (!sessionActive && !speaker.isSpeaking) WakeWordService.resume(this)
        }
    }

    fun inApp() = try { rootInActiveWindow?.packageName?.toString() == packageName } catch (_: Exception) { false }

    fun stopAgent(reason: String) {
        overlay.cancelConfirmation()
        if (isRunning) {
            job?.cancel()
            runner.clearSession()
            onReply(reason, speak = false)
        }
        speaker.stop()
        voice.cancel()
        endVoiceSession(userStopped = true)
    }

    // ───────────── گفت‌وگوی صوتی پیوسته (مثل حالت صوتی ChatGPT)

    @Volatile var sessionActive = false
        private set
    private var sessionJob: Job? = null
    private val gemini by lazy { GeminiClient(prefs) }
    private val stopWords = listOf("بسه", "کافیه", "تمومه", "تموم شد", "خداحافظ", "خدافظ", "ممنون کافیه", "مرسی کافیه", "فعلا", "قطع کن", "قطعش کن", "دیگه کاری ندارم", "stop", "bye", "goodbye", "that's all")

    /** از دکمه‌ی صوتی یا کلمه‌ی بیدارباش */
    fun startVoiceCommand(fromWake: Boolean = false) = runOnMain { startVoiceSession(fromWake) }

    fun startVoiceSession(fromWake: Boolean = false) {
        if (sessionActive) return
        sessionActive = true
        endAfterReply = false
        voiceSessionActive = true
        speaker.stop()
        WakeWordService.pause()
        if (!fromWake) Sounds.wake(this)
        if (!WakeWordService.isRunning) MicHoldService.start(this)
        mediaStarted = false
        takeFocus()
        sessionJob = scope.launch {
            var turns = 0
            try {
                while (sessionActive) {
                    // صبر تا حرف دستیار تمام شود (و کمی بعدش تا صدای خودش ضبط نشود)
                    if (speaker.isSpeaking) { while (speaker.isSpeaking) delay(100); delay(350) }
                    if (!sessionActive) break
                    setVoice("listening", if (turns == 0 && fromWake) "بفرمایید…" else "گوش می‌دم…")
                    speaker.prewarm()
                    val heard = try {
                        AudioCapture.record(
                            waitForSpeechMs = if (turns == 0) 8000 else 9000,
                            onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } },
                            onSpeechStart = { runOnMain { setVoice("listening", "دارم گوش می‌دم…") } }
                        )
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        setVoice("error", "میکروفون در دسترس نیست: ${e.message}")
                        delay(1500); null
                    }
                    if (heard == null) break // سکوت: پایان گفت‌وگو
                    setVoice("thinking", "دارم می‌فهمم چی گفتی…")
                    val text = try { gemini.transcribe(AudioCapture.wav(heard.pcm)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        setVoice("error", e.message ?: "خطای تشخیص گفتار"); delay(1500); ""
                    }
                    if (text.isBlank()) { turns++; continue }
                    setVoice("thinking", text)
                    if (isStop(text)) {
                        speaker.speak("باشه، هر وقت کار داشتی صدام کن.")
                        while (speaker.isSpeaking) delay(100)
                        break
                    }
                    mediaStarted = false
                    runTask(text, inApp())
                    turns++
                    if (endAfterReply) { while (speaker.isSpeaking) delay(100); break }
                    if (mediaStarted) {
                        // موزیک شروع شد: گفت‌وگو را بی‌سروصدا ببند؛ برای دستور بعدی دوباره صدا بزن
                        while (speaker.isSpeaking) delay(100)
                        quietEnd = true
                        break
                    }
                }
            } finally {
                finishSession()
            }
        }
    }

    @Volatile private var endAfterReply = false
    /** در این نوبت آهنگ/ویدیو پخش شد: گفت‌وگو بی‌صدا بسته می‌شود تا موزیک قطع نشود و میکروفون موزیک را دستور حساب نکند. */
    @Volatile var mediaStarted = false

    // ───── فوکوس صدا: وقتی صدایت می‌کنم، موزیکِ در حال پخش موقتاً می‌ایستد و بعد ادامه پیدا می‌کند (مثل دستیار گوگل)
    private val focusAttrs by lazy { android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build() }
    private val focusReq by lazy { android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(focusAttrs).setOnAudioFocusChangeListener { }.build() }
    private var hasFocus = false
    private fun takeFocus() { try { if (!hasFocus) hasFocus = getSystemService(android.media.AudioManager::class.java).requestAudioFocus(focusReq) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED } catch (_: Exception) {} }
    private fun releaseFocus() { try { if (hasFocus) getSystemService(android.media.AudioManager::class.java).abandonAudioFocusRequest(focusReq) } catch (_: Exception) {}; hasFocus = false }
    /** مدل تشخیص داد کاربر خداحافظی کرده: بعد از گفتن جواب، گفت‌وگو بسته می‌شود */
    fun requestSessionEnd() { if (sessionActive) endAfterReply = true }

    /** گوش دادن به «آره/نه» برای تأیید صوتی */
    fun listenYesNo(onAnswer: (Boolean) -> Unit): Job = scope.launch {
        WakeWordService.pause()
        coroutineContext[Job]?.invokeOnCompletion { if (!sessionActive) WakeWordService.resume(this@AgentService) }
        while (speaker.isSpeaking) delay(100)
        repeat(3) {
            val r = try { AudioCapture.record(waitForSpeechMs = 12000, endSilenceMs = 900, onLevel = { lv -> runOnMain { overlay.setLevel(lv) } }) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } ?: return@launch
            val t = try { gemini.transcribe(AudioCapture.wav(r.pcm)) } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
            val n = t.replace(Regex("[\\p{Punct}،؟!.]"), " ").lowercase()
            val no = listOf("نه", "نخیر", "نکن", "نفرست", "ولش کن", "بیخیال", "کنسل", "no", "cancel", "don't")
            val yes = listOf("آره", "اره", "بله", "آری", "باشه", "بفرست", "انجام بده", "اوکی", "حتما", "همینه", "درسته", "برو", "yes", "ok", "okay", "sure", "yeah")
            val words = n.split(Regex("\\s+"))
            when {
                no.any { n.contains(it) && (it.contains(" ") || it in words) } -> { onAnswer(false); return@launch }
                yes.any { n.contains(it) && (it.contains(" ") || it in words) } -> { onAnswer(true); return@launch }
            }
        }
    }

    private fun isStop(t: String): Boolean {
        val n = t.replace(Regex("[\\p{Punct}،؟!.]"), "").trim().lowercase()
        return n.length <= 20 && stopWords.any { n == it || n.startsWith("$it ") || n.endsWith(" $it") }
    }

    private fun setVoice(state: String, text: String) = runOnMain {
        if (!inApp()) when (state) {
            "listening" -> overlay.showListening(text)
            "thinking" -> overlay.showRunning(text)
            "error" -> overlay.showError(text)
        }
        listeners.toList().forEach { it.onVoiceState(state, text) }
    }

    @Volatile private var quietEnd = false
    private fun finishSession() {
        if ((sessionActive || voiceSessionActive) && !quietEnd) Sounds.end(this)
        quietEnd = false
        releaseFocus()
        sessionActive = false
        voiceSessionActive = false
        sessionJob = null
        MicHoldService.stop(this)
        overlay.hideAfter(800)
        listeners.toList().forEach { it.onVoiceState("idle", "") }
        WakeWordService.resume(this)
    }

    /** پایان گفت‌وگو (✕، «پایان گفت‌وگو» در اعلان یا بستن حالت صوتی). */
    fun endVoiceSession(userStopped: Boolean = false) {
        if (sessionActive) {
            sessionActive = false
            sessionJob?.cancel()
            if (userStopped) speaker.stop()
        } else {
            voiceSessionActive = false
            WakeWordService.resume(this)
        }
    }

    /** پاسخ نهایی: در گفت‌وگو ذخیره، روی گوی نمایش و با صدا خوانده می‌شود. */
    fun onReply(text: String, speech: String? = null, speak: Boolean = true, success: Boolean = true) {
        DastyarApp.app.chat.add("assistant", text)
        runOnMain { listeners.toList().forEach { it.onReply(text) } }
        val inApp = inApp()
        if (speak && prefs.speakReplies) {
            if (!inApp) overlay.showSpeaking(text)
            listeners.toList().forEach { it.onVoiceState("speaking", text) }
            speaker.speak(speech?.ifBlank { text } ?: text) {
                if (!sessionActive) { overlay.hideAfter(1200); endVoiceSession() }
            }
        } else {
            if (!inApp) overlay.showDone(text, success) else overlay.hideAfter(0)
            if (!sessionActive) endVoiceSession()
        }
    }

    fun notifyStep(text: String) = runOnMain { listeners.toList().forEach { it.onStep(text) } }
    private fun notifyRunning(r: Boolean) = runOnMain { listeners.toList().forEach { it.onRunning(r) } }

    fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
    }

    fun readScreen(): ScreenState {
        val (w, h) = screenSize()
        return ScreenReader.read(this, w, h)
    }

    /** اسکرین‌شات (اندروید ۱۱+)، کوچک‌شده برای سرعت. */
    suspend fun captureScreenshotBase64(maxW: Int = 560, quality: Int = 50): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        overlay.setVisible(false)
        delay(60)
        val bmp: Bitmap? = try {
            suspendCancellableCoroutine { cont ->
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
                        if (cont.isActive) cont.resume(soft)
                    }
                    override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
                })
            }
        } catch (_: Exception) { null } finally { overlay.setVisible(true) }
        bmp ?: return null
        return withContext(Dispatchers.Default) {
            val scaled = if (bmp.width > maxW) Bitmap.createScaledBitmap(bmp, maxW, bmp.height * maxW / bmp.width, true) else bmp
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }

    interface Listener {
        fun onServiceStateChanged(connected: Boolean) {}
        fun onStep(text: String) {}
        fun onRunning(running: Boolean) {}
        fun onReply(text: String) {}
        /** وضعیت گفت‌وگوی صوتی: listening / thinking / speaking / error / idle */
        fun onVoiceState(state: String, text: String) {}
        fun onLevel(level: Float) {}
    }

    companion object {
        @Volatile var instance: AgentService? = null
            private set
        val listeners = mutableSetOf<Listener>()
    }
}
