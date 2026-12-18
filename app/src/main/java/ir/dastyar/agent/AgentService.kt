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

    /** کار فعلی از داخل اپ (تایپ) شروع شده؟ برای نشان دادن دکمه‌های تأیید. */
    @Volatile var currentFromApp = false
        private set

    private suspend fun runTask(request: String, fromApp: Boolean, hint: String = "") {
        currentFromApp = fromApp
        DastyarApp.app.chat.add("user", request)
        // تا آخر کار میکروفون در دسترس بماند (برای تأیید صوتی وقتی دستیار داخل اپ دیگری است)
        val holdMic = !sessionActive && !WakeWordService.isRunning
        if (holdMic) MicHoldService.start(this)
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
    private val stopWords = listOf("بسه", "کافیه", "تمومه", "تموم شد", "تموم کن", "تمومش کن", "خداحافظ", "خدافظ", "خدانگهدار", "ممنون کافیه", "مرسی کافیه", "مرسی", "ممنون", "فعلا",
        "قطع کن", "قطعش کن", "قطع شو", "برو", "برو دیگه", "برو بیرون", "خاموش شو", "خاموش", "ساکت شو", "ساکت", "ولش کن", "بیخیال", "کنسل", "دیگه کاری ندارم", "کاری ندارم", "نمی‌خوام", "نمیخوام",
        "stop", "bye", "goodbye", "that's all", "cancel")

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
        if (!WakeWordService.isRunning) MicHoldService.start(this)
        mediaStarted = false
        runner.clearPending()
        takeFocus()
        sessionJob = scope.launch {
            var turns = 0
            var lastActive = System.currentTimeMillis()
            val idleLimit = 120_000L   // دو دقیقه بدون حرف کاربر → پایان خودکار
            try {
                while (sessionActive) {
                    // صبر تا حرف دستیار تمام شود (و کمی بعدش تا صدای خودش ضبط نشود)
                    if (speaker.isSpeaking) { while (speaker.isSpeaking) delay(100); delay(350) }
                    if (!sessionActive) break
                    setVoice("listening", if (turns == 0 && fromWake) "بفرمایید…" else "گوش می‌دم…")
                    speaker.prewarm()
                    val pre = if (turns == 0) firstPcm else null
                    val remaining = idleLimit - (System.currentTimeMillis() - lastActive)
                    if (pre == null && remaining <= 0) break
                    if (turns == 0 && pre == null && wakeMs > 0) delay(wakeMs + 80L)
                    if (!sessionActive) break
                    val heard = if (pre != null) AudioCapture.Result(pre) else try {
                        AudioCapture.record(
                            // پنجره‌ی هر نوبت کوتاه است تا صدای تلویزیون یا آدم‌های دیگر دستور حساب نشود؛ idleLimit فقط سقف کل گفت‌وگوست
                            waitForSpeechMs = minOf(9000L, remaining).coerceAtLeast(3000L),
                            onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } },
                            onSpeechStart = { runOnMain { setVoice("listening", "دارم گوش می‌دم…") } }
                        )
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        setVoice("error", "میکروفون در دسترس نیست: ${e.message}")
                        delay(1500); null
                    }
                    if (heard == null) break // سکوت: پایان گفت‌وگو
                    setVoice("thinking", "دارم می‌فهمم چی گفتی…")
                    val rawText = try { gemini.transcribe(AudioCapture.wav(heard.pcm)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        setVoice("error", e.message ?: "خطای تشخیص گفتار"); delay(1500); ""
                    }
                    var text = rawText
                    if (pre != null) {
                        // اسم دستیار را از اول جمله بردار؛ اگر چیزی نماند، فقط صدا زده بود
                        text = stripWake(text)
                        if (text.isBlank()) { turns++; firstHeardOnlyName = true; continue }
                    }
                    if (text.isBlank()) { turns++; continue }
                    lastActive = System.currentTimeMillis()
                    setVoice("thinking", text)
                    var hint = ""
                    if (isStop(text)) {
                        // «کافیه/تموم کن» وقتی همین الان کاری روی گوشی در جریان است (مثلاً ضبط صدا) دستورِ همان کار است،
                        // نه پایان گفت‌وگو؛ وگرنه ضبط بدون ذخیره رها می‌شد. فقط خداحافظی صریح فوراً می‌بندد.
                        val taskInProgress = System.currentTimeMillis() - runner.lastPhoneActionAt < 5 * 60_000
                        if (!taskInProgress || isGoodbye(text)) {
                            speaker.speak("باشه، هر وقت کار داشتی صدام کن.")
                            while (speaker.isSpeaking) delay(100)
                            break
                        }
                        hint = "(یادداشت برنامه: کاربر این را درباره‌ی کاری که روی گوشی در جریان است گفته. اگر کاری مثل ضبط صدا/فیلم در جریان است، " +
                            "آن را درست متوقف کن و حتماً ذخیره کن (Save/Done/✓/ذخیره، هرگز Cancel/Discard/Back)، نتیجه را روی صفحه ببین و بعد finish با end_conversation=true. " +
                            "اگر کاری در جریان نیست، فقط یک خداحافظی کوتاه و finish با end_conversation=true.)"
                    }
                    mediaStarted = false
                    runTask(text, inApp(), hint)
                    while (speaker.isSpeaking) delay(100)
                    lastActive = System.currentTimeMillis()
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
                val verdict = yesNoVerdict(t) ?: gemini.classifyYesNo(question, t)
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

    /**
     * جواب بله/نه از روی کلمه‌ها؛ null یعنی مبهم (به مدل سپرده می‌شود).
     * «نه» و هر فعل منفی (نده، نکن، نفرست، نمی‌خوام…) همیشه اول بررسی می‌شود، پس «انجام نده» هرگز «بله» نیست.
     */
    internal fun yesNoVerdict(heard: String): String? {
        val n = normFa(heard)
        val words = n.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        val no = setOf("نه", "نخیر", "نچ", "اصلا", "هرگز", "ولش", "بیخیال", "کنسل", "صبر", "وایسا", "دست نگه دار", "no", "nope", "cancel", "stop", "dont", "don't", "not")
        val negVerb = Regex("^(نکن|نده|نفرست|نزن|نخر|نپرداز|نریز|نکنید|ندید|نفرستید|نفرستش|نکنش|ندش|نزنش|نمی.*|نمیخوا.*|نمیخوام|نخواستم|نخوام|نمیشه|نباشه|نذار|نگذار|نرو)$")
        if (words.any { it in no || negVerb.matches(it) } || n.contains("دست نگه دار")) return "no"
        val yes = setOf("آره", "اره", "آرره", "بله", "آری", "باشه", "بفرست", "بفرستش", "همینه", "درسته", "اوکی", "حتما", "اوهوم", "بزن", "بکن", "بده", "انجامش بده", "yes", "ok", "okay", "sure", "yeah", "yep")
        if (words.any { it in yes } || n.contains("انجام بده") || n.contains("انجامش بده")) return "yes"
        return null
    }

    /** یکسان‌سازی: ي/ك عربی، اعراب، نیم‌فاصله و آپوستروف حذف یا یکی می‌شوند. */
    private fun normFa(t: String) = t.replace('ي', 'ی').replace('ك', 'ک').replace("أ", "ا").replace("إ", "ا")
        .replace(Regex("[\\u064B-\\u065F\\u0670'’`]"), "")
        .replace("\u200c", "")
        .replace(Regex("[\\p{Punct}،؟!.«»]"), " ")
        .replace(Regex("\\s+"), " ").trim().lowercase()

    @Volatile private var firstHeardOnlyName = false

    /** «سارا، آهنگ فلان رو پخش کن» → «آهنگ فلان رو پخش کن» */
    private fun stripWake(t: String): String {
        val phrase = prefs.wakePhrase.trim()
        if (phrase.isEmpty()) return t
        fun n(x: String) = x.replace('ي', 'ی').replace('ك', 'ک').replace("آ", "ا").replace(Regex("[\\u064B-\\u065F\\u200c\\p{Punct}،؟!.]"), "").lowercase()
        val pw = phrase.split(Regex("\\s+")).map { n(it) }.filter { it.isNotEmpty() }
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        val fillers = setOf("سلام", "هی", "اهای", "ای", "خب", "hey", "hi", "ok", "okay")
        while (words.isNotEmpty() && n(words[0]) in fillers) words.removeAt(0)
        // اولین جایی (در ۴ کلمه‌ی اول) که اسم آمده
        for (start in 0 until minOf(4, words.size)) {
            val cand = words.drop(start).take(pw.size).map { n(it) }
            if (cand.size == pw.size && cand.zip(pw).all { (a, b) -> a == b || (a.length >= 3 && (a.startsWith(b.take(3)) || b.startsWith(a.take(3)))) }) {
                return words.drop(start + pw.size).joinToString(" ").trim().trimStart('،', ',', '.', '!')
            }
        }
        return t
    }

    private fun isGoodbye(t: String): Boolean {
        val n = normFa(t)
        return listOf("خداحافظ", "خدافظ", "خدانگهدار", "bye", "goodbye").any { n == it || n.startsWith("$it ") || n.endsWith(" $it") }
    }

    private fun isStop(t: String): Boolean {
        // اعراب (فعلاً ← فعلا)، آپوستروف (that's ← thats) و نیم‌فاصله از هر دو طرف حذف می‌شوند
        val n = normFa(t)
        val exactOnly = setOf("برو", "مرسی", "ممنون", "خاموش", "ساکت", "کنسل", "فعلا", "نمیخوام", "cancel", "stop").map { normFa(it) }.toSet()
        if (n.length > 25) return false
        return stopWords.map { normFa(it) }.distinct().any { w ->
            n == w || n == "$w دیگه" || n == "دیگه $w" ||
                (w !in exactOnly && (n.startsWith("$w ") || n.endsWith(" $w")))
        }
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
