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
    /** فهرست اپ‌ها و نقش‌های سیستمی برای open_app (انتخاب قطعی پکیج) */
    val apps by lazy { AppResolver(this, prefs) }
    /** متن درخواست فعلی کاربر (برای تشخیص «موزیک خود گوشی» در برابر آنلاین) */
    @Volatile var currentRequest: String = ""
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

    // ───── UiIdleWaiter: به‌جای تأخیرهای ثابت، منتظر رویدادهای دسترس‌پذیری (تغییر پنجره/محتوا) می‌مانیم
    @Volatile private var lastEventAt = 0L
    private val eventCount = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var lastWindowPkg: String? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return   // تغییرات گوی خودمان حساب نشود
        lastEventAt = android.os.SystemClock.uptimeMillis()
        eventCount.incrementAndGet()
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) lastWindowPkg = pkg
    }

    /**
     * صبر تا رابط آرام شود: quietMs بدون رویداد تازه. اگر needEvent، اول باید دست‌کم یک رویداد بیاید (یعنی اقدام اثری گذاشته).
     * سقف timeoutMs. true یعنی صفحه آرام شد.
     */
    suspend fun waitForUiIdle(quietMs: Long, timeoutMs: Long, needEvent: Boolean): Boolean {
        val t0 = android.os.SystemClock.uptimeMillis()
        val c0 = eventCount.get()
        while (true) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - t0 >= timeoutMs) return false
            val gotEvent = eventCount.get() > c0
            val ref = if (gotEvent) lastEventAt else t0
            if ((!needEvent || gotEvent) && now - ref >= quietMs) return true
            delay(40)
        }
    }

    /** اپی که الان جلوی صفحه است (گوی خودمان حساب نمی‌شود). */
    fun foregroundPackage(): String? = try {
        val r = rootInActiveWindow?.packageName?.toString()
        if (r != null && r != packageName) r
        else windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstNotNullOfOrNull { w -> w.root?.packageName?.toString()?.takeIf { it != packageName } } ?: lastWindowPkg
    } catch (_: Exception) { lastWindowPkg }

    suspend fun waitForForeground(pkg: String, timeoutMs: Long): Boolean {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            if (foregroundPackage() == pkg || lastWindowPkg == pkg) { waitForUiIdle(250, 1200, needEvent = false); return true }
            delay(150)
        }
        return foregroundPackage() == pkg
    }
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

    /** کار فعلی از داخل اپ (تایپ) شروع شده؟ برای نشان دادن دکمه‌های تأیید. */
    @Volatile var currentFromApp = false
        private set

    private suspend fun runTask(request: String, fromApp: Boolean, hint: String = "") {
        currentFromApp = fromApp
        DastyarApp.app.chat.add("user", request)
        // تا آخر کار میکروفون در دسترس بماند (برای تأیید صوتی وقتی دستیار داخل اپ دیگری است)
        val holdMic = !sessionActive && !WakeWordService.isRunning
        if (holdMic) startMicHold()
        currentRequest = request
        taskRunning = true
        notifyRunning(true)
        try {
            runner.run(request, fromApp, hint)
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
            if (!sessionActive && !speaker.isSpeaking) resumeWakeWhenFree()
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
    /** از دکمه‌ی صوتی یا کلمه‌ی بیدارباش */
    fun startVoiceCommand(fromWake: Boolean = false) = runOnMain { startVoiceSession(fromWake) }

    fun startVoiceSession(fromWake: Boolean = false, firstPcm: ByteArray? = null) {
        if (sessionActive) return
        sessionActive = true
        endAfterReply = false
        voiceSessionActive = true
        speaker.stop()
        speaker.beginSession()
        WakeWordService.pause()
        // طول صدای بیدار شدن: ضبط بعد از تمام شدنش شروع می‌شود تا کالیبراسیون نویز خراب نشود
        val wakeMs = if (!fromWake) Sounds.wake(this) else 0
        if (!WakeWordService.isRunning) startMicHold()
        mediaStarted = false
        callPlaced = false
        // سؤالی که در گفت‌وگوی قبل بی‌جواب ماند (کاربر دیر جواب داد) نگه داشته می‌شود؛ بقیه‌ی کارهای نیمه‌کاره فراموش می‌شوند
        if (!keepPendingOnce) runner.clearPending()
        keepPendingOnce = false
        takeFocus()
        sessionJob = scope.launch {
            var turns = 0
            var lastActive = System.currentTimeMillis()
            var reprompts = 0
            var micRetries = 0
            val idleLimit = 120_000L   // دو دقیقه بدون حرف کاربر → پایان خودکار
            try {
                while (sessionActive) {
                    // صبر تا حرف دستیار تمام شود (و کمی بعدش تا صدای خودش ضبط نشود)
                    if (speaker.isSpeaking) { while (speaker.isSpeaking) delay(100); delay(350) }
                    if (!sessionActive) break
                    setVoice("listening", if (turns == 0 && fromWake) "بفرمایید…" else "گوش می‌دم…")
                    speaker.prewarm()
                    val pre = if (turns == 0) firstPcm else null
                    val pendingQ = runner.hasPendingQuestion
                    val remaining = idleLimit - (System.currentTimeMillis() - lastActive)
                    if (pre == null && remaining <= 0 && !pendingQ) break
                    if (turns == 0 && pre == null && wakeMs > 0) delay(wakeMs + 80L)
                    if (!sessionActive) break
                    val heard = if (pre != null) AudioCapture.Result(pre) else try {
                        AudioCapture.record(
                            // پنجره‌ی هر نوبت کوتاه است تا صدای تلویزیون یا آدم‌های دیگر دستور حساب نشود؛
                            // ولی وقتی دستیار سؤالی پرسیده (مثلاً «همین علی‌ه؟») و منتظر جواب است، تا ۲۰ ثانیه صبر می‌کند
                            waitForSpeechMs = if (pendingQ) 20_000L else minOf(9000L, remaining).coerceAtLeast(3000L),
                            onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } },
                            onSpeechStart = { runOnMain { setVoice("listening", "دارم گوش می‌دم…") } }
                        )
                    } catch (e: CancellationException) { throw e } catch (e: AudioCapture.MicSilencedException) {
                        // اندروید میکروفونِ پس‌زمینه را بی‌صدا کرده (بعد از رفتن دستیار به اپ دیگر): یک بار دوباره نگهش دار و باز گوش بده
                        if (inPhoneCall()) { quietEnd = true; null }
                        else if (micRetries < 1) { micRetries++; startMicHold(); delay(1500); continue }
                        else { setVoice("error", "میکروفون در پس‌زمینه بی‌صدا شده؛ از دکمه‌ها استفاده کن یا دوباره صدام کن."); delay(1500); null }
                    } catch (e: Exception) {
                        // میکروفون را تماس تلفنی گرفته: گفت‌وگو بی‌سروصدا تمام شود (این خطا نیست)
                        if (inPhoneCall()) { quietEnd = true; null }
                        else { setVoice("error", "میکروفون در دسترس نیست: ${e.message}"); delay(1500); null }
                    }
                    if (heard == null) {
                        if (inPhoneCall()) { quietEnd = true; break }
                        // سؤال بی‌جواب مانده: یک بار دیگر یادآوری کن، بعد بی‌آن‌که سؤال فراموش شود ببند
                        if (pendingQ && reprompts < 1) { reprompts++; speaker.speak("مُنتَظِرِ جَوابِتَم."); continue }
                        if (pendingQ) { keepPendingOnce = true; speaker.speak("باشه، هَر وَقت خواستی صِدام کُن؛ اَدامه‌ش می‌دیم."); while (speaker.isSpeaking) delay(100) }
                        break // سکوت: پایان گفت‌وگو
                    }
                    reprompts = 0
                    micRetries = 0
                    setVoice("thinking", "دارم می‌فهمم چی گفتی…")
                    val rawText = try { gemini.transcribe(AudioCapture.wav(heard.pcm)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        setVoice("error", e.message ?: "خطای تشخیص گفتار"); delay(1500); ""
                    }
                    // اسم دستیار را از اول جمله بردار (کاربرها برای دستور دوم هم اغلب اول اسم را می‌گویند)؛
                    // اگر چیزی نماند، فقط صدا زده بود: همان‌جا گوش بده، نه این‌که «سارا» را دستور حساب کنی
                    val text0 = if (prefs.wakePhrase.isNotBlank()) VoiceText.stripWake(rawText, prefs.wakePhrase) else rawText
                    if (rawText.isNotBlank() && text0.isBlank()) { turns++; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue }
                    var text = text0
                    if (text.isBlank()) { turns++; continue }
                    lastActive = System.currentTimeMillis()
                    setVoice("thinking", text)
                    var hint = ""
                    val taskInProgress = System.currentTimeMillis() - runner.lastPhoneActionAt < 5 * 60_000
                    // «برو»، «بزن»، «آره برو دیگه» در جواب سؤال دستیار یعنی «انجامش بده»، نه «خاموش شو» (ریشه‌ی باگ قطع شدن قبل از تماس/ارسال)
                    when (VoiceText.classifyTurn(text, runner.hasPendingQuestion, taskInProgress)) {
                        VoiceText.Turn.END_SESSION -> {
                            speaker.speak("باشه، هر وقت کار داشتی صدام کن.")
                            while (speaker.isSpeaking) delay(100)
                            break
                        }
                        VoiceText.Turn.CANCEL_PENDING -> {
                            runner.clearPending()
                            DastyarApp.app.chat.add("user", text)
                            onReply("باشه، بیخیالش شدم.", "باشه، بیخیالِش شُدَم.")
                            while (speaker.isSpeaking) delay(100)
                            turns++; continue
                        }
                        VoiceText.Turn.RUN_WITH_STOP_HINT -> {
                            // «کافیه/تموم کن» وقتی همین الان کاری روی گوشی در جریان است (مثلاً ضبط صدا) دستورِ همان کار است،
                            // نه پایان گفت‌وگو؛ وگرنه ضبط بدون ذخیره رها می‌شد.
                            hint = "(یادداشت برنامه: کاربر این را درباره‌ی کاری که روی گوشی در جریان است گفته. اگر کاری مثل ضبط صدا/فیلم در جریان است، " +
                                "آن را درست متوقف کن و حتماً ذخیره کن (Save/Done/✓/ذخیره، هرگز Cancel/Discard/Back)، نتیجه را روی صفحه ببین و بعد finish با end_conversation=true. " +
                                "اگر کاری در جریان نیست، فقط یک خداحافظی کوتاه و finish با end_conversation=true.)"
                        }
                        VoiceText.Turn.RUN -> {}
                    }
                    mediaStarted = false
                    runTask(text, inApp(), hint)
                    while (speaker.isSpeaking) delay(100)
                    lastActive = System.currentTimeMillis()
                    turns++
                    if (callPlaced) {
                        // تماس شروع شد: میکروفون مال تماس است؛ گفت‌وگو بی‌صدا بسته شود (خاموش شدنِ ناگهانی نیست)
                        quietEnd = true
                        break
                    }
                    if (endAfterReply) { while (speaker.isSpeaking) delay(100); break }
                    if (mediaStarted) {
                        // موزیک واقعاً پخش شد (isMusicActive تأیید کرد): گفت‌وگو را بی‌سروصدا ببند؛ برای دستور بعدی دوباره صدا بزن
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
    /** در این نوبت آهنگ/ویدیو واقعاً پخش شد (فقط وقتی isMusicActive تأیید کند): گفت‌وگو بی‌صدا بسته می‌شود. */
    @Volatile var mediaStarted = false
    /** تماس تلفنی شروع شد: میکروفون آزاد شده و گفت‌وگو بی‌صدا بسته می‌شود؛ پاسخ با صدا خوانده نمی‌شود. */
    @Volatile var callPlaced = false
        private set

    fun inPhoneCall(): Boolean = try {
        val m = getSystemService(android.media.AudioManager::class.java).mode
        m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION || m == android.media.AudioManager.MODE_RINGTONE
    } catch (_: Exception) { false }

    /** قبل از شروع تماس: صبر تا حرف دستیار تمام شود، بعد میکروفون، فوکوس صدا و کلمه‌ی بیدارباش آزاد شوند. */
    suspend fun prepareForCall() {
        callPlaced = true
        var w = 0
        while (speaker.isSpeaking && w < 40) { delay(100); w++ }
        speaker.stop()
        MicHoldService.stop(this)
        releaseFocus()
        WakeWordService.pause()
    }

    fun callFailed() { callPlaced = false }

    /** کلمه‌ی بیدارباش فقط وقتی تماسی در جریان نیست دوباره گوش بدهد. */
    private fun resumeWakeWhenFree() {
        if (!inPhoneCall()) { WakeWordService.resume(this); return }
        main.postDelayed({ if (!sessionActive) resumeWakeWhenFree() }, 5000)
    }

    /**
     * نگه داشتن میکروفون در طول گفت‌وگو. اندروید ۱۴ شروع سرویس پیش‌زمینه‌ی میکروفون از پس‌زمینه را رد می‌کند
     * («can not have microphone access»)؛ در این صورت یک اکتیویتی شفاف لحظه‌ای سرویس را از پیش‌زمینه شروع می‌کند،
     * و اگر آن هم نشد، گفت‌وگو ادامه پیدا می‌کند و دکمه‌های تأیید جای صدا را می‌گیرند.
     */
    private fun startMicHold() {
        MicHoldService.start(this)
        if (Build.VERSION.SDK_INT < 34) return
        scope.launch {
            delay(700)
            if (MicHoldService.held || !(sessionActive || taskRunning)) return@launch
            HelperActivity.holdMicFromForeground(this@AgentService)
            delay(1200)
            if (!MicHoldService.held && (sessionActive || taskRunning))
                runOnMain { overlay.setStatus("میکروفون در پس‌زمینه محدود است؛ اگر صدایت را نشنیدم از دکمه‌ها استفاده کن.") }
        }
    }

    // ───── فوکوس صدا: وقتی صدایت می‌کنم، موزیکِ در حال پخش موقتاً می‌ایستد و بعد ادامه پیدا می‌کند (مثل دستیار گوگل)
    private val focusAttrs by lazy { android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANT).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build() }
    private val focusReq by lazy { android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(focusAttrs).setOnAudioFocusChangeListener { }.build() }
    private var hasFocus = false
    private fun takeFocus() { try { if (!hasFocus) hasFocus = getSystemService(android.media.AudioManager::class.java).requestAudioFocus(focusReq) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED } catch (_: Exception) {} }
    private fun releaseFocus() { try { if (hasFocus) getSystemService(android.media.AudioManager::class.java).abandonAudioFocusRequest(focusReq) } catch (_: Exception) {}; hasFocus = false }
    /** مدل تشخیص داد کاربر خداحافظی کرده: بعد از گفتن جواب، گفت‌وگو بسته می‌شود */
    fun requestSessionEnd() { if (sessionActive) endAfterReply = true }

    /** گوش دادن به جواب تأیید، مثل یک گفت‌وگوی معمولی. null یعنی جوابی شنیده نشد. */
    fun listenYesNo(question: String, onAnswer: (Boolean?) -> Unit): Job = scope.launch {
        WakeWordService.pause()
        coroutineContext[Job]?.invokeOnCompletion { if (!sessionActive) WakeWordService.resume(this@AgentService) }
        var answered = false
        try {
            repeat(3) { attempt ->
                while (speaker.isSpeaking) delay(100)
                delay(250)
                val r = try {
                    AudioCapture.record(waitForSpeechMs = 9000, endSilenceMs = 1000, onLevel = { lv -> runOnMain { overlay.setLevel(lv) } })
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (r == null) {
                    if (attempt < 2) speaker.speak(if (attempt == 0) "مُنتَظِرِ جَوابِتَم." else "نَشنیدَم، دوبارِه بِگو.")
                    return@repeat
                }
                val t = try { gemini.transcribe(AudioCapture.wav(r.pcm)) } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
                if (t.isBlank()) { if (attempt < 2) speaker.speak("نَشنیدَم، دوبارِه بِگو."); return@repeat }
                runOnMain { setVoice("thinking", t) }
                val verdict = VoiceText.yesNoVerdict(t) ?: gemini.classifyYesNo(question, t)
                when (verdict) {
                    "yes" -> { answered = true; onAnswer(true); return@launch }
                    "no" -> { answered = true; onAnswer(false); return@launch }
                    else -> if (attempt < 2) speaker.speak("مُتِوَجِّه نَشُدَم. $question")
                }
            }
        } finally {
            if (!answered) onAnswer(null)
        }
    }

    @Volatile private var firstHeardOnlyName = false
    @Volatile private var keepPendingOnce = false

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
        val chimed = (sessionActive || voiceSessionActive) && !quietEnd
        if (chimed) Sounds.end(this)
        quietEnd = false
        // صدا تا آخر همین گفت‌وگو ثابت بود؛ اتصال آماده‌ی Live هم بسته شود تا در پس‌زمینه باز نماند
        speaker.endSession()
        // بگذار صدای پایان تمام شود، بعد موزیک برگردد
        if (chimed) android.os.Handler(mainLooper).postDelayed({
            if (!sessionActive && !voiceSessionActive) releaseFocus()
        }, 750) else releaseFocus()
        sessionActive = false
        voiceSessionActive = false
        sessionJob = null
        MicHoldService.stop(this)
        overlay.hideAfter(800)
        listeners.toList().forEach { it.onVoiceState("idle", "") }
        resumeWakeWhenFree()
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
        // وسط تماس تلفنی چیزی با صدا خوانده نمی‌شود (روی صدای تماس نیفتد)
        val doSpeak = speak && !(callPlaced && inPhoneCall())
        DastyarApp.app.chat.add("assistant", text)
        runOnMain { listeners.toList().forEach { it.onReply(text) } }
        val inApp = inApp()
        if (doSpeak && prefs.speakReplies) {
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

    /** خواندن صفحه روی ترد پس‌زمینه (هر getChild یک IPC است؛ روی ترد اصلی گوی و رابط گیر می‌کردند). */
    suspend fun readScreen(): ScreenState = withContext(Dispatchers.Default) {
        val (w, h) = screenSize()
        ScreenReader.read(this@AgentService, w, h)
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
