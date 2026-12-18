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
    lateinit var speaker: Speaker
    lateinit var actions: ActionExecutor
    private lateinit var runner: AgentRunner
    private lateinit var voice: VoiceInput

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    val isRunning get() = job?.isActive == true

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = Prefs(this)
        overlay = Overlay(this)
        speaker = Speaker(this, prefs)
        actions = ActionExecutor(this)
        runner = AgentRunner(this, prefs)
        voice = VoiceInput(this, prefs)
        instance = this
        overlay.attach()
        listeners.forEach { it.onServiceStateChanged(true) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { stopAgent("قطع شد.") }

    override fun onDestroy() {
        instance = null
        listeners.forEach { it.onServiceStateChanged(false) }
        job?.cancel()
        scope.cancel()
        if (::voice.isInitialized) voice.cancel()
        if (::overlay.isInitialized) overlay.detach()
        if (::speaker.isInitialized) speaker.shutdown()
        super.onDestroy()
    }

    fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** شروع یک کار جدید (از اپ یا از فرمان صوتی). */
    fun startTask(request: String) {
        if (request.isBlank()) return
        job?.cancel()
        speaker.stop()
        listeners.forEach { it.onStatus("در حال انجام: $request") }
        job = scope.launch {
            try {
                runner.run(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message ?: "خطای ناشناخته"
                overlay.showError(msg)
                onReply("خطا: $msg")
            }
        }
    }

    fun stopAgent(reason: String) {
        overlay.cancelConfirmation()
        if (job?.isActive == true) {
            job?.cancel()
            runner.clearSession()
            overlay.showDone(reason, false)
            onReply(reason)
        }
        speaker.stop()
        voice.cancel()
    }

    fun startVoiceCommand() = runOnMain {
        if (isRunning) return@runOnMain
        speaker.stop()
        overlay.showListening("بگویید…")
        voice.listen(
            onPartial = { overlay.setStatus(it) },
            onResult = { text -> startTask(text) },
            onError = { overlay.showError(it) }
        )
    }

    fun onReply(text: String) = runOnMain { listeners.forEach { it.onReply(text) } }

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

    /** اسکرین‌شات با takeScreenshot (اندروید ۱۱+). کوچک و JPEG می‌شود تا سهمیه کمتر مصرف شود. */
    suspend fun captureScreenshotBase64(): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        overlay.setVisible(false)
        delay(120)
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
            val maxW = 720
            val scaled = if (bmp.width > maxW) Bitmap.createScaledBitmap(bmp, maxW, bmp.height * maxW / bmp.width, true) else bmp
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 60, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }
    }

    interface Listener {
        fun onServiceStateChanged(connected: Boolean) {}
        fun onStatus(text: String) {}
        fun onReply(text: String) {}
    }

    companion object {
        @Volatile var instance: AgentService? = null
            private set
        val listeners = mutableSetOf<Listener>()
    }
}
