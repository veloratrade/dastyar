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
    val isRunning get() = job?.isActive == true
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
        DastyarApp.app.chat.add("user", request)
        notifyRunning(true)
        job = scope.launch {
            try {
                runner.run(request, fromApp)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "خطای ناشناخته"
                overlay.showError(msg)
                onReply("⚠️ $msg", speak = false)
            } finally {
                notifyRunning(false)
                // اگر حرف نمی‌زند، کلمه‌ی بیدارباش دوباره گوش بدهد
                if (!speaker.isSpeaking) endVoiceSession()
            }
        }
    }

    fun stopAgent(reason: String) {
        overlay.cancelConfirmation()
        if (job?.isActive == true) {
            job?.cancel()
            runner.clearSession()
            onReply(reason, speak = false)
        }
        speaker.stop()
        voice.cancel()
        endVoiceSession()
    }

    /** فرمان صوتی: از دکمه یا کلمه‌ی بیدارباش. */
    fun startVoiceCommand(fromWake: Boolean = false) = runOnMain {
        if (isRunning) { stopAgent("متوقف شد."); return@runOnMain }
        speaker.stop()
        voiceSessionActive = true
        overlay.showListening(if (fromWake) "بفرمایید…" else "بگویید…")
        voice.listen(
            onPartial = { overlay.showListening(it) },
            onResult = { text -> startTask(text) },
            onError = { overlay.showError(it); endVoiceSession() },
            onLevel = { overlay.setLevel(it) }
        )
    }

    /** پایان گفت‌وگوی صوتی: کلمه‌ی بیدارباش دوباره گوش می‌دهد. */
    fun endVoiceSession() {
        voiceSessionActive = false
        WakeWordService.resume(this)
    }

    /** پاسخ نهایی: در گفت‌وگو ذخیره، روی گوی نمایش و با صدا خوانده می‌شود. */
    fun onReply(text: String, speech: String? = null, speak: Boolean = true, success: Boolean = true) {
        DastyarApp.app.chat.add("assistant", text)
        runOnMain { listeners.toList().forEach { it.onReply(text) } }
        val inApp = rootInActiveWindow?.packageName?.toString() == packageName
        if (speak && prefs.speakReplies) {
            if (!inApp) overlay.showSpeaking(text)
            speaker.speak(speech?.ifBlank { text } ?: text) {
                overlay.hideAfter(1200)
                endVoiceSession()
            }
        } else {
            if (!inApp) overlay.showDone(text, success) else overlay.hideAfter(0)
            endVoiceSession()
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
    }

    companion object {
        @Volatile var instance: AgentService? = null
            private set
        val listeners = mutableSetOf<Listener>()
    }
}
