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
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** سرویس دسترس‌پذیری: چشم و دستِ دستیار. */
class AgentService : AccessibilityService() {

    lateinit var prefs: Prefs
    lateinit var overlay: Overlay
    lateinit var actions: ActionExecutor
    /** فهرست اپ‌ها و نقش‌های سیستمی برای open_app (انتخاب قطعی پکیج) */
    val apps by lazy { AppResolver(this, prefs) }
    /** ۲.۲۷ (#10 #11 #12): صدای صاحب گوشی، سطوح قفل، ضد پخش دوباره */
    val security by lazy { VoiceSecurityHub(this).also { h -> h.onGuestEvent = { ev -> onGuestEvent(ev) }
        // ۲.۳۲.۱۷ §90 (BackgroundClose): ضبط با سطح «شاید پس‌زمینه» فقط با سنجش صدای همان پنجره بسته می‌شود
        AudioCapture.backgroundProbe = { pcm -> h.backgroundProbe(pcm) }
        // ۲.۳۲.۲۳ §109 (OwnerTrack): با قفل صدای روشن (CAM++) پایان ضبط با صدای خود صاحب گوشی، نه با انرژی صداهای اطراف
        AudioCapture.ownerScorer = { h.ownerScorer() } } }
    /** متن درخواست فعلی کاربر (برای تشخیص «موزیک خود گوشی» در برابر آنلاین) */
    @Volatile var currentRequest: String = ""
    private lateinit var runner: AgentRunner
    private lateinit var voice: VoiceInput
    val speaker get() = DastyarApp.app.speaker

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + DastyarApp.safeHandler("AgentService"))
    private var job: Job? = null
    /** شماره‌ی نسل کار؛ finally کار قدیمیِ لغوشده نباید میکروفون/وضعیت کار تازه را خراب کند */
    private val taskGen = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var taskRunning = false
    val isRunning get() = taskRunning || job?.isActive == true
    @Volatile var voiceSessionActive = false
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        // ۲.۳۰.۲: راه‌اندازی بی‌کرش. هسته (prefs، گوی، اجراکننده، دستیار، ورودی صدا) لازم است؛ اگر یکی شکست خورد، علتش در
        // «گزارش خطا»/«عیب‌یابی صدا» ثبت می‌شود و سرویس بی‌آن‌که فرایند را بکشد بالا می‌ماند (اندروید سرویسِ کرش‌کرده را تا خاموش/روشن
        // شدن دستی دوباره وصل نمی‌کند — همان «روشن است ولی اپ می‌گوید روشنش کن»). زیرسیستم‌های اختیاری هر کدام جدا محافظت می‌شوند.
        try {
            prefs = DastyarApp.app.prefs
            overlay = Overlay(this)
            actions = ActionExecutor(this)
            runner = AgentRunner(this, prefs)
            voice = VoiceInput(this, prefs)
        } catch (e: Throwable) {
            A11yCheck.startupError = "${e.javaClass.simpleName}: ${e.message?.take(120)}"
            try { DastyarApp.app.recordRecovered("AgentService.onServiceConnected (core)", e) } catch (_: Throwable) {}
            return
        }
        A11yCheck.startupError = null
        instance = this
        optional("on-device stt probe") { OnDeviceStt.probe(this) }
        optional("listeners") { listeners.toList().forEach { it.onServiceStateChanged(true) } }
        // آگاهی از تماس تلفنی (میکروفون وسط تماس رها می‌شود) و گزارش صادقانه‌ی پایان تماسی که ولورا گرفته
        optional("call monitor") {
            CallMonitor.start(this)
            CallMonitor.addListener(callListener)
            CallMonitor.onTrackedEnded = { label, secs -> runOnMain { onTrackedCallEnded(label, secs) } }
        }
        // ۲.۲۹.۳: دست‌به‌دست گوی وقتی کاربر وسط گفت‌وگو از صفحه‌ی اصلی بیرون می‌رود یا برمی‌گردد
        optional("ui listener") { VeloraUi.listeners.add(foregroundListener) }
        // میان‌بر دسترس‌پذیری (مثلاً نگه داشتن هم‌زمان دو دکمه‌ی صدا): بدون میکروفون همیشه‌روشن صدا زده می‌شود
        optional("a11y button") {
            accessibilityButtonController.registerAccessibilityButtonCallback(object : android.accessibilityservice.AccessibilityButtonController.AccessibilityButtonCallback() {
                override fun onClicked(controller: android.accessibilityservice.AccessibilityButtonController) {
                    if (sessionActive) endVoiceSession(userStopped = true) else startVoiceSession(fromWake = false)
                }
            })
        }
        optional("log") { AudioDiag.log("a11y", "service connected (${BuildConfig.VERSION_NAME})") }
        // ۲.۳۲.۲: صدای سلام‌ها از پیش (اولین «سارا» هم فوری جواب بگیرد)
        optional("greeting cache") { main.postDelayed({ prefetchGreetings() }, 15_000) }
    }

    /** ۲.۳۰.۲: زیرسیستم اختیاری؛ شکستش فقط ثبت می‌شود */
    private inline fun optional(what: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) { try { DastyarApp.app.recordRecovered("AgentService.onServiceConnected ($what)", e) } catch (_: Throwable) {} }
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

    /** درصد باتری و در حال شارژ بودن؛ null اگر خوانده نشد */
    fun batteryStatus(): Pair<Int, Boolean>? = try {
        val bm = getSystemService(android.os.BatteryManager::class.java)
        val p = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (p in 0..100) p to bm.isCharging else null
    } catch (_: Exception) { null }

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

    /** ۲.۳۲.۱۸ §99: شمار جواب‌ها در شروع نوبت جاری (‎-1 = نوبتی نیست)؛ فقط برای [ServiceLoss] در [onDestroy] */
    @Volatile private var turnRepliesBefore = -1

    override fun onDestroy() {
        instance = null
        // ۲.۳۲.۱۸ §99 (ServiceLoss): نوبتی که هنوز جوابی نداده با رفتن سرویس بی‌صدا گم نمی‌شود
        try {
            val active = job?.isActive == true
            val replied = turnRepliesBefore >= 0 && replyCount.get() > turnRepliesBefore
            if (ServiceLoss.decide(active, replied) == ServiceLoss.D.HONEST_LINE) {
                AudioDiag.log("turn", "service destroyed mid-turn (no reply yet) → honest line (§99)")
                AudioDiag.log("turn", "reply «${TurnText.clip(ServiceLoss.TEXT)}» (success=false)")
                DastyarApp.app.chat.add("assistant", ServiceLoss.TEXT)
                listeners.toList().forEach { it.onReply(ServiceLoss.TEXT); it.onTaskResult(ServiceLoss.TEXT, false) }
            }
        } catch (_: Throwable) {}
        CallMonitor.removeListener(callListener)
        CallMonitor.onTrackedEnded = null
        VeloraUi.listeners.remove(foregroundListener)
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
        // ۲.۲۷: تایپ داخل اپ = کاربر روی گوشیِ باز است (بررسی صدا لازم نیست؛ قفل همچنان لحظه‌ی اجرا سنجیده می‌شود)
        security.typed()
        job = scope.launch { runTask(request, fromApp) }
    }

    /** کار فعلی از داخل اپ (تایپ) شروع شده؟ برای نشان دادن دکمه‌های تأیید. */
    @Volatile var currentFromApp = false
        private set

    // ───── 2.32.39 §128: the user's line on screen = their live words when the line is this turn's (AI-corrected) transcript
    @Volatile private var turnLive: String? = null
    @Volatile private var turnSaid: MutableList<String> = java.util.concurrent.CopyOnWriteArrayList()

    /** Adds the user's line to the chat: the model reads [line]; the screen shows [ShownText.display] when it decides so. */
    private fun addUser(line: String) {
        val shown = try { ShownText.display(turnLive, turnSaid, line) } catch (_: Throwable) { null }
        DastyarApp.app.chat.add("user", line, shown)
    }

    private suspend fun runTask(request: String, fromApp: Boolean, hint: String = "") {
        val myGen = taskGen.incrementAndGet()
        currentFromApp = fromApp
        WakeName.phrase = prefs.wakePhrase.ifBlank { WakeMatcher.DEFAULT_PHRASE }
        if (fromApp) DastyarApp.app.chat.add("user", request) else addUser(request)
        // تا آخر کار میکروفون در دسترس بماند (برای تأیید صوتی وقتی دستیار داخل اپ دیگری است)
        val holdMic = !sessionActive && !WakeWordService.isRunning
        if (holdMic) startMicHold()
        currentRequest = request
        // اپی که کاربر الان در آن است؛ بعد از کار روی اپ دیگر به همین‌جا برمی‌گردد (اجرای کارها در پس‌زمینه)
        val origin = try { if (inApp()) packageName else foregroundPackage() } catch (_: Exception) { null }
        taskTools.clear(); lastTaskSuccess = false; videoPlayed = false
        // ۲.۲۷ (#11): گوشی قفل است (یا نوبت مشکوک به پخش صدای ضبط‌شده): مدل می‌داند فقط کارهای ساده بی‌باز کردن قفل انجام می‌شود
        security.beginTask()
        val secHint = security.hint()
        // ۲.۳۲.۴: «restricted» یعنی گوشی قفل است (آهنگ و کنترل پخش با «قفل سخت» هم آزاد است)، نه این‌که صدای صاحب گوشی رد شد
        if (secHint.isNotEmpty()) AudioDiag.log("security", "task starts restricted (locked=${security.locked()} strict=${prefs.lockStrict}: audio playback/media control stay allowed; ${security.current.describe()})")
        val taskHint = if (secHint.isEmpty()) hint else if (hint.isBlank()) secHint else "$hint\n$secHint"
        taskRunning = true
        notifyRunning(true)
        runOnMain { listeners.toList().forEach { it.onTaskStart(request) } }
        // یک کار (حتی تایپی یا با تأییدهای صوتی) یک «گفت‌وگو»ی صداست؛ صدا وسط کار عوض نمی‌شود
        speaker.beginSession()
        try {
            val repliesBefore = replyCount.get()
            turnRepliesBefore = repliesBefore
            runner.run(request, fromApp, taskHint)
            // ۲.۳۲.۱۰ §15 (TaskEnd): هیچ کاری بی‌صدا تمام نمی‌شود — نه جواب، نه سؤال، و کاربر هم قطع نکرد ⇒ یک خط صادقانه
            if (TaskGen.isCurrent(myGen, taskGen.get()) && replyCount.get() == repliesBefore) {
                val last = taskTools.toList().lastOrNull()?.substringBefore(':')
                val app = try { foregroundPackage()?.takeIf { it != packageName }?.let { apps.label(it) } } catch (_: Exception) { null }
                TaskEnd.decide(TaskEnd.State.ENDED_SILENT, last, app)?.let { line ->
                    AudioDiag.log("turn", "task ended without a reply or question (last tool=${last ?: "none"}, app=${app ?: "-"}) → honest line")
                    speaker.log("turn: task ended silently → «${line.text}»")
                    onReply(line.text, line.spoken, success = false)
                }
            }
            if (TaskGen.isCurrent(myGen, taskGen.get())) returnToOrigin(origin, request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // یک جمله‌ی کوتاه گفته می‌شود و متن کامل خطا روی صفحه/در گفت‌وگو می‌ماند.
            val msg = e.message ?: "خطای ناشناخته"
            TurnFallback.log(TurnFallback.Drop.TASK_ERROR, e.javaClass.simpleName)
            val line = TurnFallback.forError(msg)
            onReply("${line.first}\n(خطا: $msg)", line.second, success = false)
        } finally {
            speaker.endSession()
            // کار تازه‌ای بعد از این شروع شده؟ پس میکروفون، «در حال کار» و wake مال آن است، نه این کار قدیمی
            if (TaskGen.isCurrent(myGen, taskGen.get())) {
                if (holdMic && !sessionActive) MicHoldService.stop(this)
                taskRunning = false
                notifyRunning(false)
                if (!sessionActive && !speaker.isSpeaking) resumeWakeWhenFree()
            }
        }
    }

    // ───── اجرای کارها در پس‌زمینه: برگشت به اپ قبلی
    private val taskTools = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    @Volatile private var lastTaskSuccess = false
    @Volatile private var videoPlayed = false

    /** هر ابزاری که اجرا شد (از AgentRunner): برای تصمیم برگشت و کارت‌های اقدام. */
    fun noteTool(tool: String, args: org.json.JSONObject?, desc: String, result: String) {
        if (tool == "say") return
        // ۲.۳۲.۶ (#۵): هر ابزار/اقدامی که اجرا شد
        try { AudioDiag.log("action", "$tool${args?.let { a -> listOf("action", "query", "who", "name", "kind").mapNotNull { k -> a.optString(k).takeIf { it.isNotBlank() }?.let { "$k=${it.take(40)}" } }.joinToString(" ").let { if (it.isBlank()) "" else " ($it)" } } ?: ""} → ${TurnText.clip(result, 60)}") } catch (_: Throwable) {}
        taskTools.add(BackgroundPolicy.toolKey(tool, args?.optString("action")))
        if (tool == "play_media" && args?.optString("kind") == "video") videoPlayed = true
        val app = try { foregroundPackage()?.takeIf { it != packageName }?.let { apps.label(it) } ?: "" } catch (_: Exception) { "" }
        val label = desc.ifBlank { StepLabels.clean(args?.optString("description").orEmpty()) }
        runOnMain { listeners.toList().forEach { it.onAction(tool, label, result, app) } }
    }

    private fun launcherPackages(): Set<String> = try {
        @Suppress("DEPRECATION")
        packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()
    } catch (_: Exception) { emptySet() }

    /** کار تمام شد و ولورا مجبور شده بود اپ دیگری را جلو بیاورد: کاربر به همان اپی که بود برمی‌گردد. */
    private suspend fun returnToOrigin(origin: String?, request: String) {
        val current = if (inApp()) packageName else foregroundPackage()
        val decision = BackgroundPolicy.returnTo(prefs.backgroundTasks, origin, current, packageName, launcherPackages(),
            taskTools.toSet(), request, lastTaskSuccess, runner.hasPendingQuestion, callPlaced || inPhoneCall(), videoPlayed)
        if (decision == BackgroundPolicy.Return.NONE || origin == null) return
        speaker.log("background: return to ${decision.name.lowercase()} ($origin) from $current")
        delay(350)   // بگذار اپ مقصد کارش (ذخیره‌ی زنگ، شروع پخش) را تمام کند
        val ok = when (decision) {
            BackgroundPolicy.Return.HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            BackgroundPolicy.Return.OWN_APP -> try {
                startActivity(android.content.Intent(this, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)); true
            } catch (_: Exception) { false }
            BackgroundPolicy.Return.RELAUNCH -> try {
                val i = packageManager.getLaunchIntentForPackage(origin)
                if (i != null) { startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true } else performGlobalAction(GLOBAL_ACTION_BACK)
            } catch (_: Exception) { performGlobalAction(GLOBAL_ACTION_BACK) }
            BackgroundPolicy.Return.NONE -> false
        }
        if (!ok) speaker.log("background: return failed")
    }

    /** کارت تأیید داخل اپ: آیا صفحه‌ی ولورا الان جلوست و کسی گوش می‌دهد؟ */
    fun confirmInApp(): Boolean = inApp() && listeners.isNotEmpty()

    fun notifyConfirm(p: ConfirmPrompt?) = runOnMain { listeners.toList().forEach { it.onConfirm(p) } }

    fun inApp() = try { rootInActiveWindow?.packageName?.toString() == packageName } catch (_: Exception) { false }

    /**
     * ۲.۲۹.۳: گوی شناور فقط وقتی صفحه‌ی اصلی ولورا جلو نیست (MainActivity.onResume/onPause ← [VeloraUi]).
     * قبلاً بر پایه‌ی پنجره‌ی فعال دسترس‌پذیری بود (در گذارها اشتباه) و بیدارباش اصلاً شرط نداشت ← دو گوی.
     */
    fun showOverlay() = VeloraUi.showOverlay()

    /** آخرین وضعیت صوتی (برای دست‌به‌دست گوی) */
    @Volatile private var lastVoiceState = "idle"
    @Volatile private var lastVoiceText = ""

    private val foregroundListener: (Boolean) -> Unit = { fg ->
        runOnMain {
            if (!::overlay.isInitialized) return@runOnMain
            when (OverlayPolicy.handover(fg, sessionActive, isRunning, speaker.isSpeaking)) {
                OverlayPolicy.Handover.HIDE_OVERLAY -> overlay.hideForApp()
                OverlayPolicy.Handover.SHOW_OVERLAY -> when {
                    speaker.isSpeaking -> overlay.showSpeaking(lastReplyText)
                    lastVoiceState == "thinking" || (isRunning && lastVoiceState != "listening") -> overlay.showRunning(currentRequest.ifBlank { lastVoiceText })
                    else -> overlay.showListening(lastVoiceText)
                }
                OverlayPolicy.Handover.NONE -> {}
            }
        }
    }

    fun stopAgent(reason: String, source: String = "unknown") {
        // ۲.۳۲.۶ (B): هر «توقف» نام مسیر رابط کاربری‌اش را دارد (لاگ ۲.۳۲.۵: پنج بار «from AgentService.stopAgent:318» بی منشأ)
        try { AudioDiag.log("session", StopTrace.line(source, isRunning, sessionActive, speaker.isSpeaking, lastVoiceState, turnQueue.size, currentRequest)) } catch (_: Throwable) {}
        overlay.cancelConfirmation()
        if (isRunning) {
            job?.cancel()
            runner.clearSession()
            onReply(reason, speak = false)
        }
        speaker.stop()
        voice.cancel()
        // ۲.۳۲.۱۵ §72 (ContinueOffer، تصمیم صاحب پروژه ۱۲:۴۴): توقف عمدی با لمس طولانی ⇒ «ادامه بدم؟» بعدی پیشنهاد نمی‌شود
        if (ContinueOffer.kind(source) != ContinueOffer.Stop.OTHER && prefs.memoryEnabled) {
            try { DastyarApp.app.memory.dropPending(); AudioDiag.log("session", "deliberate stop ($source) → no «continue?» offer next time (§72)") } catch (_: Exception) {}
        }
        endVoiceSession(userStopped = true)
    }

    // ───────────── گفت‌وگوی صوتی پیوسته 

    @Volatile var sessionActive = false
        private set
    private var sessionJob: Job? = null
    private val gemini by lazy { GeminiClient(prefs) }
    /** از دکمه‌ی صوتی یا کلمه‌ی بیدارباش */
    fun startVoiceCommand(fromWake: Boolean = false) = runOnMain { startVoiceSession(fromWake) }

    /**
     * «صحبت با ولورا» از اعلان (پخش‌کننده/بیدارباش)، تپ روی گوی یا دستیار پیش‌فرض: اگر چیزی پخش می‌شود اول آرام می‌شود
     * (یا اگر نشد مکث موقت)، بعد گوش می‌دهد؛ بعد از گفت‌وگو صدا برمی‌گردد.
     */
    fun talkNow() = runOnMain {
        if (sessionActive) return@runOnMain
        val playback = MediaFocus.playbackActive(this) || LocalPlayer.heldForListening
        // پخش‌کننده‌ی ولورا کامل مکث می‌شود، اپ‌های دیگر با فوکوس موقت (ListenHold)
        if (playback) speaker.log("talk over media: ${MediaFocus.hold(this)}")
        if (!startVoiceSession(fromWake = false, wakeMusic = playback)) MediaFocus.release(this)
    }

    /** true یعنی گفت‌وگو شروع شد (یا از قبل باز بود). */
    fun startVoiceSession(fromWake: Boolean = false, firstPcm: ByteArray? = null, firstVosk: String = "", wakeMusic: Boolean = false, wakeNameOnly: Boolean = false,
                          ask: ShortcutAsk.Ask? = null, wakeStrong: Boolean = false, wakeFast: Boolean = false, wakeClip: ClipAudit.Clip = ClipAudit.CLEAN,
                          wakeFullPcm: ByteArray? = null, wakeVariant: Boolean = false, wakeVoskNbest: List<String> = emptyList()): Boolean {
        if (sessionActive) return true
        if (EnrollGuard.active()) { speaker.log("session: refused (voice enrollment screen is open)"); MediaFocus.release(this); return false }
        // 2.32.47 §146 e: mute mode — no voice conversation opens the mic (typing still works)
        if (!MicMute.micAllowed(prefs.micMuted)) {
            speaker.log("session: refused (microphone muted by the owner, §146)")
            if (!fromWake && showOverlay()) runOnMain { overlay.showError(MicMute.REFUSED) }
            MediaFocus.release(this)
            return false
        }
        // ۲.۲۷.۱: لاگ ۲.۲۷.۰: درخواستِ صف‌شده‌ی ۱۷:۰۷:۵۲ (گفت‌وگوی قبلی) ساعت ۱۷:۰۹:۵۶ وسط گفت‌وگوی تازه‌ی «آهنگ بذار» اجرا شد
        // و سؤال بله/نه روی آهنگ پرسید. صف مال همان گفت‌وگویی است که در آن گفته شد؛ گفت‌وگوی تازه با صف خالی شروع می‌شود.
        QueuePolicy.onSessionStart(turnQueue).takeIf { it > 0 }?.let { speaker.log("queue: dropped $it request(s) left from the previous conversation") }
        // وسط تماس تلفنی میکروفون ولورا باز نمی‌شود (حریم خصوصی طرف تماس). پخش موزیک هرگز «تماس» نیست (AudioModePolicy).
        if (prefs.callAwareMic && CallMonitor.inCall()) {
            speaker.log("session: refused (in call: ${CallMonitor.line})")
            if (!fromWake && showOverlay()) runOnMain { overlay.showError("وسط تماس، میکروفون ولورا خاموش است؛ بعد از تماس دوباره صدام کن.") }
            MediaFocus.release(this)
            return false
        }
        sessionActive = true
        // ۲.۳۲.۱۲ §32 (SessionEvidence): شواهد صدای گفت‌وگوی قبلی برای کار حساس این گفت‌وگو حساب نمی‌شود
        try { security.beginSession() } catch (_: Throwable) {}
        answersIgnored = 0
        StageTiming.app.newSession(); if (!fromWake) SpeechLatency.cancel()
        // ۲.۳۲.۱۲ (SessionWarm): هر گفت‌وگو (نه فقط بیدارباش) اتصال رونویسی را از همین حالا گرم می‌کند. لاگ ۲.۳۲.۱۱ خط ۲۰۶–۲۱۸: گفت‌وگوی دکمه‌ای
        // بعد از ۷ دقیقه بیکاری ⇒ «idle > 270s → fresh connection» و رونویسی ۱٫۱ ثانیه صدا ۵٫۴ ثانیه
        if (!fromWake) try { GeminiClient.prewarm(prefs) } catch (_: Throwable) {}
        // ۲.۳۲.۱۲ §35: فهرست مخاطب‌ها از همین حالا (موازی با گوش دادن) گرم می‌شود؛ resolve تماس/پیام از حافظه
        scope.launch(Dispatchers.IO) { try { actions.comm.prewarmContacts() } catch (_: Throwable) {} }
        turnAlternates = emptyList()
        turnVoskAlts = emptyList()
        firstVoskNbest = wakeVoskNbest
        sessionSpoke = false
        sessionSpeaker = null
        sessionVerified = false
        repeatAsked = false
        repeatsSaid = 0
        shortcutAsk = ask
        sttConfirmPending = null
        endAfterReply = false
        voiceSessionActive = true
        // ۲.۲۵.۱: اسمِ تنظیم‌شده (مثلاً «سارا») برای پارسرهای محلی (تماس، پخش، توقف)، نه «ولورا»ی ثابت
        WakeName.phrase = prefs.wakePhrase.ifBlank { WakeMatcher.DEFAULT_PHRASE }
        speaker.stop()
        speaker.beginSession()
        WakeWordService.pause()
        // طول صدای بیدار شدن: ضبط بعد از تمام شدنش شروع می‌شود تا کالیبراسیون نویز خراب نشود
        val wakeMs = if (!fromWake) Sounds.wake(this) else 0
        if (!WakeWordService.isRunning) startMicHold()
        mediaStarted = false
        callPlaced = false
        // سؤالی که در گفت‌وگوی قبل بی‌جواب ماند (کاربر دیر جواب داد) نگه داشته می‌شود؛ بقیه‌ی کارهای نیمه‌کاره فراموش می‌شوند
        // سؤالی که ولورا پرسیده (تا ۱۰ دقیقه) در گفت‌وگوی صوتی بعدی هم جواب همان سؤال است
        if (!keepPendingOnce && !runner.hasPendingQuestion) runner.clearPending()
        keepPendingOnce = false
        takeFocus()
        // ۲.۳۲.۱: موتور تشخیص صدا، مدل، نمایه و آستانه‌ها در «عیب‌یابی صدا» (یک خط در هر گفت‌وگو)
        // 2.32.39 (latency): the diagnostic engine line is built off the wake path (phone log 21:03:05.924→06.058: 134 ms before the greeting)
        if (prefs.speakerVerify) scope.launch(Dispatchers.IO) { try { speaker.log("owner-lock: ${security.engineLine()}") } catch (_: Throwable) {} }
        val health = try { security.profileHealth() } catch (_: Throwable) { ProfileHealth.Status.OK }
        if (fromWake) try {
            val pl = FastWake.plan(if (wakeFast) FastWake.Path.BARE_NOW else FastWake.Path.CAPTURE, speaker.anyQuickCached(WakeGreeting.ALL.map { it.spoken }), wakeNameOnly, wakeStrong, security.lockOn())
            AudioDiag.log("wake", "plan: serial=${pl.serial.joinToString("→") { it.name.lowercase() }} parallel=${pl.parallel.joinToString(",") { it.name.lowercase() }.ifBlank { "none" }}")
        } catch (_: Throwable) {}
        sessionJob = scope.launch {
            var turns = 0
            // ۲.۳۲.۱: اسم تنها → سلام کوتاه و گوش دادن صبورانه (GreetFlow / WakeGreeting)
            var greeted = false
            var greetListen = false
            var ignoredAfterGreet = 0
            // صدای خود اسم (بیدارباشِ فقط اسم): برای سنجش صدای نوبت دستورِ بعدش به همان صدا چسبانده می‌شود (گفتار بیشتر ← تشخیص مطمئن‌تر)
            var namePcmForGate: ByteArray? = null
            // ۲.۳۲.۴: سلامِ زمینه‌ای که سؤال بله/نه بود («دوباره «…» بذارم؟»): جواب نوبت بعد با یادداشت به مدل می‌رسد
            var greetQ: String? = null
            // ۲.۳۲.۱۶ §83: چند بار در این گفت‌وگو ضبط با صدای پس‌زمینه بسته شد
            var backgroundTimes = 0
            suspend fun greet(why: String) {
                val now = System.currentTimeMillis()
                greetQ = null
                // ۲.۳۲.۴: اول جمله‌ی زمینه‌ای (حافظه/ساعت/آخرین آهنگ…) که صدایش ذخیره است؛ وگرنه سلام عمومی (پایین)
                val ctxLine = if (why != "name again mid-conversation") contextGreeting(now) else null
                // ۲.۳۲.۲: فقط جمله‌هایی که صدایشان ذخیره است (پخش محلی فوری)؛ اگر هیچ‌کدام هنوز نیست: بی سلام گفتاری (بوق زده شد)،
                // همین حالا گوش می‌دهد و صدای سلام‌ها در پس‌زمینه ساخته می‌شود. تا ۲.۳۲.۱ سلام اول هر جمله با Live (۲–۲٫۸ ثانیه).
                // ۲.۳۲.۸: فقط سلام‌هایی که از قانون SelfLine می‌گذرند (≤ ۲ کلمه) انتخاب می‌شوند
                // ۲.۳۲.۱۶ §79 (MidName): اسمِ دوباره وسط گفت‌وگو ⇒ فقط «جانم؟»/«بله؟» (هرگز «سلام…»)
                val cachedIds = MidName.allowed(why == "name again mid-conversation",
                    WakeGreeting.ALL.filter { SelfLine.ok(it.shown, SelfLine.Purpose.GREETING) && speaker.quickCached(it.spoken) }.map { it.id }.toSet())
                val line0 = ctxLine?.let { WakeGreeting.Line(-100 - it.kind.ordinal, it.shown, it.spoken) }
                    ?: WakeGreeting.pick(lastGreetId, lastGreetAt, now, (Math.random() * 1000).toInt(), cachedIds)
                // ۲.۳۲.۷: تنها نقطه‌ی تصمیم برای جمله‌های خود ولورا (SelfLine): ناسالم ⇒ «جانم؟»
                val line = line0?.let { l -> SelfLine.vet(l.shown, l.spoken, SelfLine.Purpose.GREETING, ctxLine?.slots ?: emptyList())!!.let { (sh, sp) -> if (sh == l.shown) l else WakeGreeting.Line(0, sh, sp) } }
                if (ctxLine != null) {
                    rememberGreet(ctxLine.key)
                    if (ctxLine.asks) greetQ = ctxLine.shown
                    AudioDiag.log("wake", "context greeting (${ctxLine.kind.name.lowercase()}) «${ctxLine.shown}»")
                } else if (line != null) rememberGreet("generic:${line.id}")
                greeted = true; greetListen = true
                TurnFallback.log(TurnFallback.Drop.NAME_ONLY)
                if (line == null) {
                    setVoice("listening", "گوش می‌دم…")
                    speaker.log("wake: bare name ($why) → no greeting audio cached yet: listening now ${WakeGreeting.LISTEN_MS}ms (greetings prepared in background)")
                    prefetchGreetings()
                    // بوق هنوز پخش می‌شود؟ ضبط بعد از آن (وگرنه بوق «شروع حرف» حساب می‌شود)
                    val beepLeft = Sounds.wakeEndsAt - System.currentTimeMillis()
                    if (beepLeft > 0) delay(minOf(beepLeft + 80, 1200L))
                    return
                }
                lastGreetId = line.id; lastGreetAt = now
                setVoice("listening", line.shown)
                speaker.log("wake: bare name ($why) → greeting «${line.shown}» (cached), then listening ${WakeGreeting.LISTEN_MS}ms")
                if (!inPhoneCall()) {
                    val t0 = System.currentTimeMillis()
                    sessionSpoke = true
                    speaker.speakQuick(line.spoken, onStarted = { StageTiming.app.greetingAudio(why == "name again mid-conversation")?.let { speaker.log(it) } })
                    awaitSpeechEnd(false)
                    speaker.log("latency: greeting done in ${System.currentTimeMillis() - t0}ms")
                    // نمایه‌ی صدای ناسازگار: یک جمله‌ی روشن برای ثبت دوباره (هر ۱۲ ساعت یک بار)
                    if (ProfileHealth.needsReenroll(health) && now - healthSaidAt > ProfileHealth.SAY_EVERY_MS) {
                        healthSaidAt = now
                        AudioDiag.log("owner-lock", "voice profile not usable (${ProfileHealth.why(health)}) → re-enroll prompt spoken + notification")
                        try { notifyReenroll() } catch (_: Throwable) {}
                        val (shown, spoken) = ProfileHealth.text(health)
                        onReply(shown, spoken); awaitSpeechEnd(false)
                    }
                }
                delay(60)
                setVoice("listening", "گوش می‌دم…")
            }
            // پیشنهاد ادامه‌ی کار نیمه‌کاره (فقط یک بار برای هر کار)
            var offerOpen = false
            suspend fun offerPending(): Boolean {
                if (!prefs.memoryEnabled || runner.hasPendingQuestion) return false
                val o = Continuity.offer(DastyarApp.app.memory.context.pending, System.currentTimeMillis()) ?: return false
                DastyarApp.app.memory.markOffered()
                offerOpen = true
                sayFallback(o.first, o.second, TurnFallback.Drop.NAME_ONLY)
                return true
            }
            var lastActive = System.currentTimeMillis()
            var reprompts = 0
            var micRetries = 0
            var misses = 0   // نوبت‌های پشت‌سرهمِ نفهمیدن/خطای گفتار
            val idleLimit = 120_000L   // دو دقیقه بدون حرف کاربر → پایان خودکار
            // بعد از شروع پخش: یک نوبت کوتاه گوش دادن روی موزیک (بدون نیاز به اسم)، با FollowUpPolicy
            var mediaFollowUp = false
            // ۲.۲۴: جواب قبلی ولورا یک سؤال بله/نه بود (ReplyQuestion): نوبت بعد مسیر تأیید ([confirm]) دارد
            var replyQ: String? = null
            // ۲.۲۵: فقط اسم گفته شد: تأیید مرحله‌ی دوم (رونویسی اسم) هم‌زمان با ضبط دستور اجرا می‌شود، نه پیش از آن
            var nameCheck: kotlinx.coroutines.Deferred<String?>? = null
            // ۲.۳۲.۵: آخرین مرحله‌ی گفت‌وگو برای خط پایان (هر بستن بی‌صدا علتش در «عیب‌یابی صدا» دیده شود)
            var stage = "start"
            try {
                while (sessionActive) {
                    // صبر تا حرف دستیار تمام شود (و کمی بعدش تا صدای خودش ضبط نشود)
                    // ۲.۲۴ گفت‌وگوی هم‌زمان: وسط حرف ولورا هم میکروفون باز است؛ حرف کاربر صدا را قطع و نوبت بعد می‌شود
                    if (speaker.isSpeaking) {
                        val dp = if (bargePcm == null && duplexOn()) duplexWatch(null) else null
                        if (dp != null) bargePcm = dp else { awaitSpeechEnd(); delay(350) }
                    }
                    if (!sessionActive) break
                    // ۲.۳۲.۱۳ §40: راهنمای یک‌باره‌ی اُرب بین دو نوبت (بعد از پایان حرف، پیش از گوش دادن؛ نه وقتی صدای کاربر منتظر است)
                    if (OrbHint.sayNow(orbHintPending, turns, bargePcm != null, turnQueue.size > 0) && prefs.speakReplies && !inPhoneCall()) {
                        orbHintPending = false
                        if (!prefs.orbHintSaid) {
                            prefs.orbHintSaid = true
                            AudioDiag.log("session", "orb hint said once: «${OrbHint.SHOWN}»")
                            runOnMain { if (showOverlay()) overlay.showSpeaking(OrbHint.SHOWN); listeners.toList().forEach { it.onVoiceState("speaking", OrbHint.SHOWN) } }
                            if (speaker.quickCached(OrbHint.SPOKEN)) speaker.speakQuick(OrbHint.SPOKEN) else speaker.speak(OrbHint.SPOKEN)
                            delay(50); awaitSpeechEnd(notice = false); delay(250)
                            if (!sessionActive) break
                        }
                    }
                    setVoice("listening", if (turns == 0 && fromWake) "بفرمایید…" else "گوش می‌دم…")
                    speaker.prewarm()
                    // ۲.۳۲.۱۳ §43: هر نوبت (نه فقط شروع گفت‌وگو) هر دو استخر رونویسی گرم می‌شوند (با سقف PREWARM_EVERY_MS)
                    if (HedgePool.prewarmAtCapture(sessionActive)) try { GeminiClient.prewarm(prefs) } catch (_: Throwable) {}
                    // صدای نوبت قبلی که کاربر وسط حرف دستیار گفت (barge-in) همین‌جا استفاده می‌شود
                    val pre0 = (if (turns == 0) firstPcm?.let { AudioCapture.Result(it) } else null) ?: bargePcm.also { bargePcm = null }
                    // ۲.۲۴: درخواستی که کاربر وسط کار قبلی گفت (صف FIFO، TaskInterrupt) نوبت خودش را بدون ضبط تازه می‌گیرد
                    val queued = if (pre0 == null) turnQueue.poll() else null
                    if (queued != null) {
                        mediaFollowUp = false
                        speaker.log("queue: running queued request (${turnQueue.size} left)")
                        AudioDiag.log("duplex", "queue → next request (${if (queued.text != null) "text «${TurnText.clip(queued.text)}»" else "audio"}, ${turnQueue.size} left)")
                    }
                    val queuedText = queued?.text
                    val pre = pre0 ?: queued?.pcm
                    val pendingQ = runner.hasPendingQuestion || replyQ != null
                    val remaining = idleLimit - (System.currentTimeMillis() - lastActive)
                    if (pre == null && queuedText == null && remaining <= 0 && !pendingQ && !mediaFollowUp) break
                    if (turns == 0 && pre == null && queuedText == null && wakeMs > 0) delay(wakeMs + 80L)
                    // ۲.۲۹.۳: میان‌بر گرد (تماس/آهنگ/زنگ/پیام): سؤال کوتاه، بعد همین نوبت گوش می‌دهد
                    val askNow = shortcutAsk
                    if (turns == 0 && askNow != null && pre == null && queuedText == null) {
                        setVoice("listening", askNow.question)
                        speaker.speak(askNow.spoken); awaitSpeechEnd(false); delay(250)
                        if (!sessionActive) break
                        setVoice("listening", "گوش می‌دم…")
                    } else if (turns == 0 && pre == null && queuedText == null && !fromWake && offerPending()) { /* پرسیده شد؛ حالا گوش می‌دهد */ }
                    if (!sessionActive) break
                    var micFailed = false
                    stage = if (pre != null) "wake clip" else "listen"
                    liveTurnSession = null
                    val heard = if (queuedText != null) AudioCapture.Result(ByteArray(0), voicedMs = 1000L) else if (pre != null) pre else if (mediaFollowUp) (try {
                        // روی موزیک با صدای کامل گوش می‌دهد (حذف پژواک)؛ همین که صحبتی شروع شد موزیک آرام می‌شود
                        AudioCapture.record(
                            waitForSpeechMs = FollowUpPolicy.WINDOW_MS,
                            maxMs = FollowUpPolicy.MAX_MS,
                            onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } },
                            onSpeechStart = { runOnMain { MediaFocus.duck(this@AgentService); setVoice("listening", "دارم گوش می‌دم…") } }
                        )
                    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }) else try {
                        liveTranscriptBegin()
                        // ۲.۳۲.۱۶ §84 (VocabWarm): واژه‌نامه‌ی رونویسی موازی با گوش دادن آماده شود (diag 355–361: ۳٫۵ ثانیه پیش از رونویسی)
                        if (VocabWarm.needed(vocabCache?.first ?: 0L, System.currentTimeMillis())) scope.launch(Dispatchers.IO) { try { sttVocabulary() } catch (_: Throwable) {} }
                        StageTiming.app.listening()?.let { speaker.log(it) }
                        try { AudioCapture.record(
                            // پنجره‌ی هر نوبت کوتاه است تا صدای تلویزیون یا آدم‌های دیگر دستور حساب نشود؛
                            // ولی وقتی دستیار سؤالی پرسیده (مثلاً «همین علی‌ه؟») و منتظر جواب است، تا ۲۰ ثانیه صبر می‌کند
                            // وقتی پخش‌کننده‌ی ولورا به‌خاطر همین گفت‌وگو مکث است، بعد از جواب کوتاه‌تر منتظر می‌ماند تا آهنگ زودتر برگردد
                            waitForSpeechMs = if (runner.hasPendingQuestion) 20_000L
                                else if (greetListen) WakeGreeting.LISTEN_MS
                                else if (replyQ != null) ReplyQuestion.WAIT_MS
                                else if (turns > 0 && MediaFocus.state == ListenHold.State.OWN_PAUSED) minOf(5000L, remaining).coerceAtLeast(3000L)
                                else minOf(9000L, remaining).coerceAtLeast(3000L),
                            onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } },
                            // ۲.۲۷.۱: آهنگ خود ولورا هنوز پخش می‌شود (مثلاً بعد از «آهنگ بذار»): همین که کاربر شروع کرد مکث، مثل نوبت روی موزیک
                            onSpeechStart = { runOnMain { if (LocalPlayer.isPlaying()) MediaFocus.duck(this@AgentService); setVoice("listening", "دارم گوش می‌دم…") } }
                        ) } finally { liveTranscriptEnd() }
                    } catch (e: CancellationException) { throw e } catch (e: AudioCapture.MicSilencedException) {
                        // اندروید میکروفونِ پس‌زمینه را بی‌صدا کرده (بعد از رفتن دستیار به اپ دیگر): یک بار دوباره نگهش دار و باز گوش بده
                        if (inPhoneCall()) { quietEnd = true; null }
                        else if (micRetries < 2) {
                            // دو بار دوباره نگه داشتن میکروفون (دومی از پیش‌زمینه با HelperActivity در startMicHold)، بعد جمله‌ی کوتاه
                            micRetries++; startMicHold(); delay(1500L * micRetries); continue
                        }
                        else {
                            // میکروفون را اپ دیگری گرفته/اندروید بی‌صدا کرده: گفته و نوشته شود، نه فقط بسته شدن بی‌دلیل
                            sayFallback("میکروفون در پس‌زمینه بی‌صدا شده؛ از دکمه‌ها استفاده کن یا دوباره صدام کن.", TurnFallback.MIC_SPOKEN, TurnFallback.Drop.MIC_UNAVAILABLE)
                            Reporter.nonFatal("audio.mic_silenced", e)
                            micFailed = true; null
                        }
                    } catch (e: Exception) {
                        // میکروفون را تماس تلفنی گرفته: گفت‌وگو بی‌سروصدا تمام شود (این خطا نیست)
                        if (inPhoneCall()) { quietEnd = true; null }
                        else { Reporter.nonFatal("audio.capture", e); sayFallback("${TurnFallback.MIC}\n(${e.message})", TurnFallback.MIC_SPOKEN, TurnFallback.Drop.MIC_UNAVAILABLE); micFailed = true; null }
                    }
                    val afterGreeting = greetListen
                    greetListen = false
                    if (heard != null && pre == null && queuedText == null) { StageTiming.app.captureEnded(heard.endSilenceMs); StageTiming.app.speech(heard.pcm.size / 32L) }
                    if (heard == null && afterGreeting) speaker.log("session: nothing heard within ${WakeGreeting.LISTEN_MS / 1000}s after the greeting/repeat request")
                    if (heard == null && mediaFollowUp) {
                        // کسی حرفی نزد: موزیک با صدای کامل ادامه دارد؛ گفت‌وگو بی‌صدا بسته و بیدارباش روی پخش آماده است
                        speaker.log("session: no follow-up over media; closing quietly (wake word armed under playback)")
                        quietEnd = true; break
                    }
                    if (heard == null) {
                        // ۲.۳۲.۱۶ §81 (NothingHeard): پنجره‌ای که خود ولورا باز کرد (سلام/«دوباره بگو») و چیزی نشنید ⇒ یک جمله‌ی کوتاه و صادق، نه بستن بی‌صدا
                        if (NothingHeard.decide(afterGreeting, false, inPhoneCall(), micFailed, pendingQ) == NothingHeard.D.SAY) {
                            speaker.log("session: nothing heard → «${NothingHeard.SHOWN}» and close (§81)")
                            sayFallback(NothingHeard.SHOWN, NothingHeard.SPOKEN, TurnFallback.Drop.NOISE)
                            break
                        }
                        if (inPhoneCall()) { quietEnd = true; break }
                        if (micFailed) break
                        // سؤال بی‌جواب مانده: یک بار دیگر یادآوری کن، بعد بی‌آن‌که سؤال فراموش شود ببند
                        if (replyQ != null) AudioDiag.log("confirm", "no answer to reply question within ${ReplyQuestion.WAIT_MS}ms (reprompt=${reprompts < 1})")
                        if (pendingQ && reprompts < 1) { reprompts++; speaker.speak("مُنتَظِرِ جَوابِتَم."); continue }
                        if (pendingQ) { keepPendingOnce = true; speaker.speak("باشه، هَر وَقت خواستی صِدام کُن؛ اَدامه‌ش می‌دیم."); awaitSpeechEnd() }
                        break // سکوت: پایان گفت‌وگو
                    }
                    reprompts = 0
                    micRetries = 0
                    // ۲.۳۲.۱۶ §83 (BackgroundAudio): صدای پیوسته‌ی پس‌زمینه (آهنگ/تلویزیون) — نه رونویسی، نه سنجش صدا، نه حلقه‌ی «دوباره بگو»
                    if (heard.background && pre == null && queuedText == null) {
                        backgroundTimes++
                        // 2.32.47 §146 d: the voice check says the background is other people talking ⇒ no «صدای پس‌زمینه زیاده» line
                        val bq = BystanderQuiet.background(BystanderQuiet.othersTalking(heard.backgroundWhy), backgroundTimes)
                        if (bq == BystanderQuiet.Bg.LISTEN_SILENT) {
                            AudioDiag.log("turn", "background = other voices (${heard.backgroundWhy.take(80)}) → no line, listening once more (§146)")
                            greetListen = true; turns++; lastActive = System.currentTimeMillis(); continue
                        }
                        if (bq == BystanderQuiet.Bg.CLOSE_SILENT) {
                            AudioDiag.log("turn", "background = other voices again → closing quietly (§146)")
                            quietEnd = true; break
                        }
                        if (BackgroundLine.decide(backgroundTimes) == BackgroundLine.D.SAY_AND_LISTEN) {
                            speaker.log("capture: background audio kept the mic open (${heard.pcm.size / 32}ms, voiced=${heard.voicedMs}ms; voice ${heard.backgroundWhy.ifBlank { "—" }}) → «${BackgroundLine.SHOWN}» and listening again (§83/§90)")
                            sayFallback(BackgroundLine.SHOWN, BackgroundLine.SPOKEN, TurnFallback.Drop.NOISE)
                            greetListen = true
                            turns++; lastActive = System.currentTimeMillis(); continue
                        }
                        speaker.log("capture: background audio again (${heard.pcm.size / 32}ms) → closing; the background line was already said (§83)")
                        break
                    }
                    // ۲.۲۷ (#10 #12): بررسی امنیتی نوبت (صدای صاحب گوشی، پخش دوباره) هم‌زمان با رونویسی؛ «فقط اسم» بررسی نمی‌شود
                    // (کوتاه است؛ نوبت دستورِ بعدش بررسی می‌شود)
                    val wakeTurn = turns == 0 && fromWake && firstPcm != null && heard.pcm === firstPcm
                    val nameOnlyTurn = wakeTurn && wakeNameOnly && queuedText == null
                    // ۲.۳۲.۲: صدای اسم فقط وقتی تمیز بود به دستور چسبانده می‌شود (اسمِ روی آهنگ نه: ۱۴:۰۳:۱۲ → 0.09)
                    val nameClean = !wakeMusic && !wakeClip.whole && !wakeClip.partial
                    // ۲.۳۲.۳: خود دستور هم باید تمیز باشد (وسط سلام/جواب ولورا یا روی پخش‌کننده‌اش نه)؛ وگرنه فقط دستور با ClipAudit خودش
                    val cmdClip = if (wakeTurn) ClipAudit.CLEAN else ClipAudit.forTurn(heard.pcm.size, heard.bargeIn, heard.ownAudioMs, heard.otherAudio, heard.ownSpeechUntilMs)
                    // ۲.۳۲.۸: صدای اسمِ همین بیدارباش جدا سنجیده می‌شود (هم‌زمان با دستور و رونویسی؛ هرگز چسبانده نمی‌شود). اسمِ VERIFIED روی صدای
                    // تمیز برای دستور اول همان «گفت‌وگوی تأییدشده» است: دستور کوتاه ≥ مرز رد پذیرفته (OwnerGate؛ همان قاعده‌ی ادامه‌ی کوتاه)
                    var wakeNameCheck: kotlinx.coroutines.Deferred<VoiceSecurityHub.TurnCheck>? = null
                    val gatePcm = namePcmForGate?.takeIf { !wakeTurn && sessionSpeaker == null && queuedText == null }?.let { n ->
                        namePcmForGate = null
                        // ۲.۳۲.۷: صدای اسم دیگر به دستور چسبانده نمی‌شود: اسمِ صاحب گوشی + دستورِ نفر دوم با هم «صاحب گوشی» درمی‌آمد
                        AudioDiag.log("owner-lock", "first command after a bare-name wake: voice check on the command only (${heard.pcm.size / 32}ms; name ${n.size / 32}ms not joined, scored on its own${if (!nameClean) " — name not clean, not used" else ""})")
                        if (nameClean && security.lockOn()) wakeNameCheck = security.check(this, n, true, ClipAudit.CLEAN)
                        null
                    } ?: heard.pcm
                    // ۲.۳۲.۲: بخش آلوده‌ی صدا (حرف وسط صدای ولورا، آهنگِ پیش‌صدای بیدارباش، پخش‌کننده‌ی ولورا پیش از مکث) سنجیده نمی‌شود
                    val clip = if (wakeTurn) wakeClip else if (gatePcm !== heard.pcm) ClipAudit.CLEAN else cmdClip
                    val secCheck = if (queuedText == null && !nameOnlyTurn) security.check(this, gatePcm, wakeTurn, clip) else null
                    var secResult: VoiceSecurityHub.TurnCheck? = null
                    var secDone = false
                    lastGate = null
                    suspend fun secAwait(): VoiceSecurityHub.TurnCheck? {
                        if (!secDone) {
                            secResult = security.soften(security.await(secCheck), wakeTurn, inSession = !wakeTurn && turns > 0)
                            secDone = true
                            // ۲.۲۸.۱: نمونه‌ی ضعیف و نوبت صاحب گوشی تقریباً رد شد: یک بار (هر ۶ ساعت) پیشنهاد ثبت دوباره‌ی صدا
                            if (secResult?.ev?.softened == true && System.currentTimeMillis() - reenrollSaidAt > 6 * 3600_000L) {
                                reenrollSaidAt = System.currentTimeMillis()
                                AudioDiag.log("security", "re-enroll suggested (weak voice profile)")
                                try { notifyReenroll() } catch (_: Throwable) {}
                            }
                        }
                        return secResult
                    }
                    /** ۲.۳۲.۷: جمله‌ی واحد «دوباره بگو» برای تصمیم REPEAT دروازه‌ی صدا */
                    suspend fun sayRepeat(blank: Boolean = false) {
                        // ۲.۳۲.۹ (RepeatPlan): علت درست — آهنگ خود ولورا روی صدا ⇒ مکث و «بگو»؛ رونویسی خالی ⇒ «نشنیدم»؛ فقط صدای نامطمئن ⇒ «صدات رو…»
                        val ownDirty = lastGateCheck?.let { it.contaminated && it.clipWhy.contains("own playback") } == true
                        val plan = RepeatPlan.of(ownDirty, LocalPlayer.isPlaying(), blank)
                        AudioDiag.log("owner-lock", "repeat plan: ${plan.name.lowercase()} (ownPlaybackDirty=$ownDirty playing=${LocalPlayer.isPlaying()} blank=$blank)")
                        if (!RepeatPlan.consumesRetry(plan)) repeatAsked = false else repeatsSaid++
                        when (plan) {
                            RepeatPlan.Plan.PAUSE_AND_LISTEN -> {
                                AudioDiag.log("owner-lock", "own music over the command → ${MediaFocus.hold(this@AgentService)}; listening again (re-ask not used up)")
                                sayFallback(RepeatPlan.PAUSED_SHOWN, RepeatPlan.PAUSED_SPOKEN, TurnFallback.Drop.NOISE)
                            }
                            RepeatPlan.Plan.SAY_DIDNT_HEAR -> sayFallback(TurnFallback.DIDNT_GET, TurnFallback.DIDNT_GET_SPOKEN, TurnFallback.Drop.EMPTY_TRANSCRIPT)
                            RepeatPlan.Plan.SAY_REPEAT -> { val (sh, sp) = OwnerGate.repeatLine(lastGate?.evidence); sayFallback(sh, sp, TurnFallback.Drop.NOISE) }
                        }
                        greetListen = true
                        lastActive = System.currentTimeMillis()
                    }
                    /** نوبت کنار گذاشته شد (صدای دیگری یا پخش دوباره)؟ */
                    var gateDone: Boolean? = null
                    suspend fun secDropped(hasSpeech: Boolean = true, text: String = ""): Boolean {
                        gateDone?.let { return it }
                        // ۲.۳۲: قفل صدای صاحب گوشی — فقط صاحب گوشی (یا مهمانِ مجاز)؛ صدای دیگر کاملاً بی‌صدا نادیده
                        if (security.lockOn() && queuedText == null) {
                            val c = secAwait()
                            val newSession = sessionSpeaker == null
                            // ۲.۳۲.۸: آلودگی صدا فقط از همین ضبط (ClipAudit: صدای ولورا، آهنگ خودش، اپ دیگر) — تا ۲.۳۲.۷ اینجا «unreliable» از وضعیت
                            // کل گفت‌وگو (mediaFollowUp) هم گرفته می‌شد و امتیاز VERIFIED روی صدای تمیز (پخش مکث بود) دور ریخته شد (لاگ ۱۹:۲۲:۲۸)
                            val unreliable = false
                            // ۲.۳۲.۱۶ §87 (RepeatOnce): «دوباره بگو» فقط یک بار در هر گفت‌وگو (diag 74/88: REPEAT → IGNORE → دوباره REPEAT)
                            val retried = RepeatOnce.retried(repeatAsked, repeatsSaid)
                            val nameC = wakeNameCheck?.let { security.await(it) }
                            val nameOk = nameC != null && nameC.ev.speaker == SpeakerVerify.Verdict.VERIFIED && !nameC.contaminated
                            if (wakeNameCheck != null) AudioDiag.log("owner-lock", "wake name check: ${nameC?.ev?.describe() ?: "no result"} → ${if (nameOk) "owner's name verified" else "not verified"}")
                            val d0 = security.decideTurn(c, newSession, sessionSpeaker, hasSpeech, if (wakeTurn) "wake turn" else if (newSession) "first turn" else "turn ${turns + 1}", unreliable,
                                sessionVerified = sessionVerified, retried = retried, wakeNameVerified = nameOk)
                            // ۲.۳۲.۱۵ §71 (ShortVoiceLow، تصمیم صاحب پروژه ۱۲:۴۴): تایمر/هشدار با صدای کوتاهِ ردنشده ⇒ اجرا؛ امتیاز رد ⇒ همان تکرار
                            val rejectedVoice = c?.ev?.speaker == SpeakerVerify.Verdict.REJECTED || d0.evidence == OwnerGate.Evidence.REJECTED
                            val d = if (d0.repeat && ShortVoiceLow.run(if (rejectedVoice) ShortVoiceLow.Voice.REJECTED else ShortVoiceLow.Voice.UNSURE, ShortVoiceLow.isLowTier(text), rejectedVoice))
                                OwnerGate.Decision(OwnerGate.Who.OWNER, "low-tier command on a short unsure voice → run (§71)", OwnerGate.Evidence.UNSURE).also { AudioDiag.log("owner-lock", it.reason) }
                                else d0
                            lastGate = d
                            lastGateCheck = c
                            repeatAsked = false
                            // ۲.۳۲.۷ (قانون ۵): هر تصمیم قفل در لاگ کوتاه اپ هم، با امتیاز، قاب‌ها و طول صدا
                            speaker.log("owner-lock: ${d.who} (${d.reason}) score=${c?.ev?.score?.takeIf { !it.isNaN() }?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"} frames=${c?.ev?.frames ?: 0}${c?.voicedFrames?.takeIf { it >= 0 && it != c.ev.frames }?.let { " checkSpeech=${it * 10}ms" } ?: ""} " +
                                "audio=${gatePcm.size / 32}ms voicedMs=${heard.voicedMs} clean=${if (c?.contaminated == true) "no(${c.clipWhy.ifBlank { "playback" }}${if (c.ownPlaybackOnly) ", verified over own music" else ""})" else "yes"}" +
                                "${c?.lowBandDb?.takeIf { !it.isNaN() }?.let { " lowBand=${"%.1f".format(java.util.Locale.US, it)}dB" } ?: ""}${if (nameOk) " name=verified" else ""}${if (c?.mixed == true) " mixed" else ""} ${security.tierLine()}")
                            if (d.answer) {
                                sessionSpeaker = if (d.guest) OwnerGate.Who.GUEST else OwnerGate.Who.OWNER
                                if (d.who == OwnerGate.Who.OWNER && d.evidence == OwnerGate.Evidence.VERIFIED) sessionVerified = true
                                gateDone = false; return false
                            }
                            if (d.repeat) repeatAsked = true
                            speaker.log("owner-lock: turn ignored (${d.reason}) ${c?.ev?.describe() ?: "no check"}")
                            TurnFallback.log(TurnFallback.Drop.NOISE, "owner-lock:${d.reason}")
                            noteIgnoredForReenroll(c)
                            gateDone = true; return true
                        }
                        val c = secAwait() ?: run { gateDone = false; return false }
                        if (!VoiceTrust.drop(c.ev)) { gateDone = false; return false }
                        val why = VoiceTrust.dropReason(c.ev)
                        speaker.log("security: turn dropped ($why) ${c.ev.describe()}")
                        AudioDiag.log("security", "turn dropped: $why (${c.ev.describe()}) wakeTurn=$wakeTurn")
                        TurnFallback.log(TurnFallback.Drop.NOISE, why)
                        // ۲.۳۲: دیگر «صدات رو نشناختم» گفته نمی‌شود (صدای دیگر هیچ جوابی نمی‌گیرد)؛ صاحب گوشی با اعلان «ثبت دوباره» باخبر می‌شود
                        gateDone = true; return true
                    }
                    // ۲.۲۵: بیدارباش با «فقط اسم» (WakeCapture.nameOnly): به‌جای ~۲ ثانیه رونویسی اسم و بعد باز کردن میکروفون،
                    // همین حالا نوبت دستور شروع می‌شود و رونویسیِ اسم (تأیید مرحله‌ی دوم) هم‌زمان انجام می‌شود.
                    if (turns == 0 && fromWake && wakeNameOnly && firstPcm != null && heard.pcm === firstPcm && queuedText == null) {
                        val namePcm: ByteArray = firstPcm
                        // ۲.۳۲.۲: مرحله‌ی ۱ مطمئن (اسم بهترین حدس نتیجه‌ی نهایی Vosk) → رونویسی ابری اسم لازم نیست (GreetFlow.nameOnlyRejects
                        // با strong هرگز رد نمی‌کند؛ فقط ۱٫۸–۴٫۶ ثانیه و سهمیه می‌سوزاند)
                        if (wakeStrong) AudioDiag.log("wake", "name only, stage-1 confident → cloud name check skipped")
                        nameCheck = if (prefs.wakeVerify && !wakeStrong) async {
                            try { gemini.transcribe(AudioCapture.wavForStt(namePcm), prefs.wakePhrase) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        } else null
                        AudioDiag.log("wake", "name only (no speech after the name) → command turn starts now; second-stage check runs in parallel (${namePcm.size / 32}ms)")
                        TurnFallback.log(TurnFallback.Drop.NAME_ONLY)
                        namePcmForGate = namePcm
                        // ۲.۳۲.۱۱ §26 (WakeConfirm): بیدارباش ضعیف (مرحله‌ی ۱ نامطمئن: partial، روی پخش، شکل دیگر اسم) پیش از هر صدا/سلام منتظر
                        // رونویسی ابری اسم می‌ماند؛ اسم نبود ⇒ بی‌صدا بسته (لاگ ۲.۳۲.۱۰ ۰۰:۰۵:۴۸: سلام «بیدارم، بگو.» روی آهنگ اپ دیگر)
                        val pendingWeak = nameCheck
                        if (!wakeStrong && pendingWeak != null) {
                            nameCheck = null
                            val nameText = try { withTimeoutOrNull(4500) { pendingWeak.await() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            val why = if (nameText == null) "no transcript" else WakeMatcher.verifyReason(nameText, prefs.wakePhrase)
                            val wd = WakeConfirm.decide(wakeStrong, if (nameText == null) null else why == null)
                            AudioDiag.log("wake", "weak name-only wake: cloud «${TurnText.clip(nameText ?: "")}» → ${wd.name.lowercase()}${if (why != null) " ($why)" else ""}")
                            if (wd == WakeConfirm.D.SILENT) {
                                speaker.log("wake: weak hit not confirmed by the name check → closed silently (no greeting)")
                                TurnFallback.log(TurnFallback.Drop.WAKE_REJECTED)
                                quietEnd = true; break
                            }
                            try { Sounds.wake(this@AgentService) } catch (_: Throwable) {}
                        }
                        if (offerPending()) { turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue }
                        greet("name only")
                        turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue
                    }
                    SpeechLatency.mark("turn")
                    setVoice("thinking", "دارم می‌فهمم چی گفتی…")
                    // نوبت اولِ بیدارباش: تأیید دوم با متن دقیق (اسم باید واقعاً به‌صورت کلمه‌ی کامل گفته شده باشد)
                    val verifyWake = fromWake && turns == 0 && firstPcm != null && heard.pcm === firstPcm && prefs.wakeVerify
                    // فرمان پخش در همان نفسِ اسم («سارا برو بعدی») وسط موزیک: با متن آفلاین Vosk، بدون Gemini و فوری
                    val voskCmd = if (turns == 0 && fromWake && firstPcm != null && heard.pcm === firstPcm && firstVosk.isNotBlank())
                        WakeMatcher.textAfterWake(firstVosk, prefs.wakePhrase)?.takeIf { it.isNotBlank() } else null
                    if (voskCmd != null && (MediaFocus.held || MediaFocus.musicActive(this@AgentService))) {
                        // ۲.۲۷: فرمان پخش محلی هم فقط برای صدای پذیرفته‌شده (۲.۳۲: با قفل، بی صدای پایان)
                        if (secDropped()) { if (lastGate?.repeat == true) { sayRepeat(); turns++; continue }; if (security.lockOn()) quietEnd = true; break }
                        if (tryLocalMedia(voskCmd, offlineText = true)) { quietEnd = true; break }
                    }
                    var sttError: Exception? = null
                    val tStt = System.currentTimeMillis()
                    // Gemini (با فکر کمینه و مدل پشتیبان هم‌زمان) و در صورت وجود، تشخیص فارسی روی خود گوشی؛ اولین جواب معتبر
                    stage = "stt"
                    // ۲.۳۲.۵: CancellationException سرگردان (مثلاً مهلتِ داخلی) دیگر کل گفت‌وگو را بی‌صدا نمی‌بندد؛ فقط لغو واقعی گفت‌وگو
                    // (لاگ ۲.۳۲.۴، ۱۵:۵۸:۵۵: بیدارباش، رونویسی شروع شد، بعد بی هیچ خطی گفت‌وگو تمام شد — علت اثبات‌نشده)
                    val stt = if (queuedText != null) SttOutcome(queuedText, "queued", null) else try { kotlinx.coroutines.coroutineScope {
                        val wake = if (fromWake && turns == 0) prefs.wakePhrase else null
                        // ۲.۲۹.۳: رونویسی با زمینه (نوبت‌های اخیر، سؤال باز، واژه‌نامه) جز نوبت تأیید بیدارباش (که خودِ اسم را می‌خواهد)
                        sttCtx = null
                        // ۲.۳۲.۲۱ (owner, emulator CI only): the exact WAV of the wake turn's cloud STT is saved (SttDump.allowed: emulator kernel AND
                        // debug.velora.sttdump=1) to prove or refute the WakeLead pre-roll truncation hypothesis. Never on a phone.
                        if (wakeTurn && queuedText == null) {
                            val rawW = heard.pcm
                            try { SttDump.save(this@AgentService, "wake", rawW, AudioCapture.wavForStt(rawW, log = false),
                                "wake turn: verifyWake=$verifyWake vosk=«$firstVosk» wake=«${prefs.wakePhrase}» pcm=${rawW.size / 32}ms\n" +
                                "the same WAV goes to the §102 second opinion and the script re-ask of this turn\n") } catch (_: Throwable) {}
                        }
                        val cloud = async { try { Result.success(if (verifyWake) gemini.transcribe(AudioCapture.wavForStt(heard.forStt), wake)
                            else sttInContext(heard.forStt, wake, replyQ ?: if (runner.hasPendingQuestion || sttConfirmPending != null) lastReplyText else null, contaminated = cmdClip.whole || cmdClip.partial, otherVoices = heard.otherVoices)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
                        val local = if (!verifyWake && OnDeviceStt.ready) async { OnDeviceStt.transcribe(this@AgentService, heard.forStt, 8000) } else null
                        // ۲.۳۲.۱۹ §100 (CloudWins، جای «لغو ابری» §95): رونویسی ابری هرگز برای متن زنده یا روی گوشی لغو نمی‌شود؛ ابری موفق ⇒ متن ابری
                        // (اگر با متن زنده فرق داشت هم ابری). فقط اگر ابری شکست خورد، متن نهایی، امن و نه کوتاه جایگزین می‌شود. درستی پیش از سرعت.
                        val liveS = if (queuedText == null && pre == null && !wakeTurn && local == null) liveTurnSession else null
                        val dirty = cmdClip.whole || cmdClip.partial || heard.bargeIn || mediaFollowUp
                        val r = cloud.await()
                        val g = r.getOrNull()
                        if (g != null) {
                            val liveNow = liveS?.fullText()?.trim().orEmpty()
                            val (_, cwhy) = CloudWins.decide(true, true, g, CloudWins.Alt(liveNow, liveS?.finalAfterEnd() == true), null, verifyWake, dirty, prefs.wakePhrase)
                            if (cwhy.startsWith("cloud differs")) AudioDiag.log("stt", "live «${TurnText.clip(liveNow)}» ≠ cloud «${TurnText.clip(g)}» → cloud wins (§100)")
                            // ۲.۲۵.۱: آوانویسی لاتین؟ متن روی گوشی (اگر در راه است) تا ۸۰۰ میلی‌ثانیه جایگزین ممکن است (§7 FinalTranscript تصمیم می‌گیرد)
                            var alt = ""
                            if (local != null && SttScript.strayLatin(g).isNotEmpty())
                                alt = (if (local.isCompleted) local.await() else withTimeoutOrNull(800) { local.await() })?.first?.trim().orEmpty()
                            local?.cancel()
                            // ۲.۳۲.۲۱ §105 (LiveEvidence): متن زنده‌ی بلند (≥ ۶ کلمه بعد از اسم) حتی نانهایی شاهد مستقل §102 است (اجرای 51005222657 API 34)
                            val liveFinal = liveS?.finalAfterEnd() == true
                            val liveEv = LiveEvidence.forSecondOpinion(liveNow, liveFinal, prefs.wakePhrase)
                            if (LiveEvidence.countedNonFinal(liveNow, liveFinal, prefs.wakePhrase)) AudioDiag.log("stt", "live text not final but long (${LiveEvidence.words(liveNow, prefs.wakePhrase)} words) → independent evidence for §102 (§105)")
                            return@coroutineScope SttOutcome(g, gemini.lastSttPath.ifBlank { "gemini" }, null, alt, liveEv)
                        }
                        // ابری شکست خورد: متن زنده (تا نهایی شدن صبر) و روی گوشی، فقط با §100
                        var liveAlt: CloudWins.Alt? = null
                        if (liveS != null) {
                            val tw = System.currentTimeMillis()
                            while (!liveS.finalAfterEnd() && System.currentTimeMillis() - tw < LIVE_FIRST_MAX_WAIT_MS) delay(40)
                            liveAlt = CloudWins.Alt(liveS.fullText(), liveS.finalAfterEnd())
                        }
                        val localRes = local?.let { withTimeoutOrNull(8000) { it.await() } }
                        val devAlt = localRes?.let { CloudWins.Alt(it.first, true, SttPolicy.acceptOnDevice(it.first, it.second)) }
                        val (fd, fwhy) = CloudWins.decide(true, false, null, liveAlt, devAlt, verifyWake, dirty, prefs.wakePhrase)
                        AudioDiag.log("stt", "cloud transcription failed → $fwhy (§100)")
                        when (fd) {
                            CloudWins.D.USE_LIVE -> return@coroutineScope SttOutcome(liveAlt!!.text!!.trim(), "live (cloud failed)", null)
                            CloudWins.D.USE_ON_DEVICE -> return@coroutineScope SttOutcome(localRes!!.first.trim(), "on-device (gemini failed)", null)
                            else -> {}
                        }
                        SttOutcome("", "gemini", r.exceptionOrNull() as? Exception ?: Exception("stt"))
                    } } catch (e: CancellationException) {
                        if (!SessionTrace.strayCancel(kotlinx.coroutines.currentCoroutineContext()[Job]?.isActive == true, sessionActive)) throw e
                        AudioDiag.log("session", "stt: stray cancellation (${e.javaClass.simpleName}: ${e.message?.take(60)}) while the session is active → treated as an stt error")
                        SttOutcome("", "gemini", Exception("stt cancelled"))
                    }
                    stage = "after-stt"
                    var rawText = stt.text
                    sttError = stt.error
                    speaker.log("latency: stt ${System.currentTimeMillis() - tStt}ms (${heard.pcm.size / 32}ms audio) path=${stt.path}${if (sttError != null) " error" else ""}")
                    if (queuedText == null) StageTiming.app.sttDone()?.let { speaker.log(it) }
                    AudioDiag.stt(stt.path, rawText.length, heard.pcm.size / 32L, sttError?.message, rawText)
                    sttError?.let { Reporter.nonFatal("stt", it) }
                    // ۲.۳۲.۲۰ §103 (SttScriptFirst): قانون خط (لاتینِ غیربرند در رونویسی ابری ⇒ متن فارسیِ Vosk/روی گوشی، یا یک بار دوباره) پیش از
                    // §102 اجرا می‌شود؛ §102 متنِ اصلاح‌شده را می‌سنجد. اجرای 50910691295 API 30: «Velora, touch and go» با Vosk «ساعت چنده» → §102 اول
                    // اجرا شد، نظر دوم «ولورا، صبح‌بخیر.» → «سه متن مختلف» → دستور گم شد؛ قانون خطِ ۲.۲۵.۱ هرگز نوبت نگرفت.
                    // ۲.۲۵.۱: Gemini فارسی را لاتین نوشت («سارا hang bizzar»)؟ متن فارسیِ Vosk (نوبت بیدارباش) یا روی گوشی جایگزین؛ وگرنه یک بار دوباره
                    if (sttError == null && SttScript.strayLatin(rawText).isNotEmpty()) {
                        val alt = if (fromWake && turns == 0 && firstPcm != null && heard.pcm === firstPcm && firstVosk.isNotBlank()) firstVosk else stt.alt
                        val (fixed, why) = SttScript.choose(rawText, alt)
                        if (why != null) {
                            AudioDiag.log("stt", "script fix: «$rawText» → «$fixed» ($why)")
                            rawText = fixed
                        } else if (SttScript.needsReask(rawText)) {
                            val again = try { withTimeoutOrNull(4000) { gemini.transcribe(AudioCapture.wavForStt(heard.forStt), if (fromWake && turns == 0) prefs.wakePhrase else null) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            val ok = again != null && again.isNotBlank() && SttScript.strayLatin(again).isEmpty()
                            AudioDiag.log("stt", "script fix: latin «$rawText», re-asked → ${if (ok) "«$again»" else "still latin/failed, kept"}")
                            if (ok) rawText = again!!
                        } else AudioDiag.log("stt", "latin words kept (${SttScript.strayLatin(rawText).joinToString(",")}; no persian alternative)")
                    }
                    // ۲.۳۲.۱۹ §102 (SttSecondOpinion): رونویسی ابری با هیچ متن مستقلِ همین صدا (Vosk بعد از اسم، متن زنده‌ی نهایی، روی گوشی) جور نیست
                    // ⇒ نظر دوم با مدل دیگر؛ دو مدل هم‌نظر ⇒ همان؛ نظر دوم با متن مستقل جور ⇒ نظر دوم؛ سه متن مختلف ⇒ «مطمئن نشدم؛ دوباره بگو» (هیچ اجرا)
                    if (sttError == null && queuedText == null && rawText.isNotBlank() && stt.path.startsWith("gemini:")) {
                        val voskAfterName = if (fromWake && turns == 0 && firstPcm != null && heard.pcm === firstPcm && firstVosk.isNotBlank())
                            WakeMatcher.textAfterWake(firstVosk, prefs.wakePhrase).orEmpty() else ""
                        val others = listOf(voskAfterName, stt.live, stt.alt).filter { it.isNotBlank() }
                        if (SttSecondOpinion.needed(rawText, others, prefs.wakePhrase)) {
                            val t2 = System.currentTimeMillis()
                            val second = try { gemini.transcribeSecond(AudioCapture.wavForStt(heard.forStt), if (fromWake && turns == 0) prefs.wakePhrase else null, stt.path, heard.otherVoices) }
                                catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            val (sd, swhy) = SttSecondOpinion.choose(rawText, second, others, prefs.wakePhrase)
                            AudioDiag.log("stt", "second opinion (§102): first «${TurnText.clip(rawText)}» vs other «${TurnText.clip(others.joinToString(" | "))}» → second «${TurnText.clip(second ?: "")}» in ${System.currentTimeMillis() - t2}ms → ${sd.name.lowercase()} ($swhy)")
                            when (sd) {
                                SttSecondOpinion.D.KEEP_FIRST -> {}
                                SttSecondOpinion.D.USE_SECOND -> { rawText = second!!.trim(); AudioDiag.log("stt", "final text=«$rawText» (§102 second opinion)") }
                                SttSecondOpinion.D.ASK_AGAIN -> { rawText = ""; sttError = Exception(SttSecondOpinion.ERROR) }
                            }
                        }
                    }
                    // ۲.۳۲.۱: نوبت بیدارباشی که فقط اسم است (یا رونویسی خالی): برای بردار صدا خیلی کوتاه است؛ قفل آن را نمی‌سنجد (لحظه‌ی اسم
                    // پیش از بوق سنجیده شد و نوبت دستورِ بعدی با «اسم + دستور» کامل سنجیده می‌شود). تا ۲.۳۲.۰ «too short to verify» → بستن بی‌صدا.
                    // ۲.۳۲.۶: «سارا سارا» / «سارا جان» هم فقط اسم است (stripWake فقط اولین اسم را برمی‌داشت)
                    // ۲.۳۲.۸: قانون پژواک خود ولورا — یک نقطه، پیش از هر تصمیم دیگر (دروازه‌ی صدا، لغو، دستورها). صدایی که هم‌زمان با گفتن ولورا
                    // ضبط شد و رونویسی‌اش همان حرف خود ولوراست، نوبت کاربر نیست: بی «صدات رو نشناختم» و بی مصرف «یک بار دوباره بگو»؛ جواب بریده
                    // دوباره گفته می‌شود. لاگ ۱۹:۲۱:۱۶ ۲.۳۲.۷: رونویسی ۸٫۴ ثانیه‌ایِ جوابِ خود ولورا به دروازه رسید ⇒ REPEAT و نوبت بعدیِ صاحب گوشی نادیده.
                    if (sttError == null && queuedText == null && rawText.isNotBlank() && heard.bargeIn &&
                        SelfEcho.isEcho(rawText, heard.spokenAtBarge, lastReplyText)) {
                        AudioDiag.log("duplex", "interrupt transcript repeats Velora's own words (${rawText.length} chars) → self-echo, ignored before any other rule (no re-ask)")
                        speaker.log("duplex: self-echo transcript ignored (Velora's own words)")
                        TurnFallback.log(TurnFallback.Drop.NOISE, "self-echo")
                        // ۲.۳۲.۶ (A): جوابی که با صدای خود ولورا قطع شد دوباره گفته می‌شود (لاگ ۱۷:۲۵:۱۳: کاربر جواب را از دست داد)
                        val cut = lastInterruption
                        lastInterruption = null
                        val frac = if (cut == null || lastReplyText.isBlank()) 1.0 else (cut.first.length.toDouble() / lastReplyText.length.coerceAtLeast(1))
                        SelfSoundHold.replayText(lastReplyText, cut?.second, frac)?.takeIf { cut != null && !inPhoneCall() }?.let { again ->
                            AudioDiag.log("duplex", "self-echo cut the reply at ${(frac * 100).toInt()}% → replaying ${if (again == lastReplyText) "the whole reply" else "the rest"} (${again.length} chars)")
                            speaker.speak(again); awaitSpeechEnd(false)
                        }
                        turns++; continue
                    }
                    // ۲.۳۲.۸: نوبتی که فقط اسم است (وسط گفت‌وگو هم) درخواستی ندارد و اجرا نمی‌شود: مثل بیدارباشِ «فقط اسم» از دروازه نمی‌گذرد
                    // («جانم؟» و گوش دادن؛ نوبت دستورِ بعدی سنجیده می‌شود). لاگ ۱۹:۲۲:۰۸: «سارا» روی آهنگ ⇒ REPEAT و فرصت «دوباره بگو» سوخت.
                    val nameOnlyMid = !wakeTurn && sttError == null && queuedText == null && prefs.wakePhrase.isNotBlank() && rawText.isNotBlank() &&
                        NameOnly.isNameOnly(rawText, prefs.wakePhrase)
                    if (nameOnlyMid && security.lockOn()) AudioDiag.log("owner-lock", "turn is only the name «${TurnText.clip(rawText)}» → not gated (nothing to execute); the next command is checked")
                    val wakeBare = wakeTurn && sttError == null && queuedText == null &&
                        (WakeMatcher.tokens(NameOnly.stripAll(rawText, prefs.wakePhrase)).isEmpty() || NameOnly.isNameOnly(rawText, prefs.wakePhrase))
                    if (wakeBare && security.lockOn()) { namePcmForGate = heard.pcm; AudioDiag.log("owner-lock", "wake turn is the bare name → not gated; the next command is checked on its own") }
                    // ۲.۳۲.۱۱ §21 (YesNoTurn): جواب بله/نه به هر سؤال خود ولورا (تأیید اقدام، «منظورت … بود؟»، سؤال مدل) با همان قانون تأیید §11
                    // (ConfirmGate)، نه دروازه‌ی نوبت. لاگ ۲.۳۲.۱۰ ۲۳:۴۴:۱۷: «آره» به «آهنگ‌های گوشی رو بذارم؟» (۲۷ قاب) ⇒ REPEAT.
                    if (!wakeBare && !nameOnlyMid && queuedText == null && sttError == null && security.lockOn() &&
                        YesNoTurn.applies(lastQuestion() != null || sttConfirmPending != null || runner.hasPendingQuestion, rawText)) {
                        val (yd, ywhy) = security.confirmFromTurn(secAwait(), confirmSessionVerified(), YesNoTurn.lowRisk(lastQuestion() ?: lastReplyText))
                        speaker.log("owner-lock: yes/no answer ${yd.name} ($ywhy)")
                        when (yd) {
                            ConfirmGate.D.ACCEPT -> { gateDone = false; if (sessionSpeaker == null) sessionSpeaker = OwnerGate.Who.OWNER }
                            ConfirmGate.D.ASK_AGAIN -> if (!yesNoAgainAsked) {
                                yesNoAgainAsked = true
                                sayFallback(ConfirmGate.ASK_AGAIN_SHOWN, ConfirmGate.ASK_AGAIN_SPOKEN, TurnFallback.Drop.NOISE)
                                greetListen = true; lastActive = System.currentTimeMillis(); turns++; continue
                            } else gateDone = true
                            ConfirmGate.D.IGNORE -> gateDone = true
                        }
                        // ۲.۳۲.۱۷ §92 (AnswerIgnored): جواب نادیده‌گرفته‌شده هرگز گفت‌وگو را بی‌صدا تمام نمی‌کند (line 20–21)
                        if (gateDone == true) {
                            val ad = AnswerIgnored.decide(answersIgnored)
                            answersIgnored++
                            if (ad == AnswerIgnored.D.LISTEN_AGAIN) {
                                speaker.log("owner-lock: answer not accepted (${yd.name}) → question stays open, listening again (§92)")
                                greetListen = true; lastActive = System.currentTimeMillis(); turns++; continue
                            }
                            speaker.log("owner-lock: answer not accepted twice → «${ConfirmGate.GIVE_UP_SHOWN}» and close (§92)")
                            runner.clearPending(); sttConfirmPending = null
                            sayFallback(ConfirmGate.GIVE_UP_SHOWN, ConfirmGate.GIVE_UP_SPOKEN, TurnFallback.Drop.NOISE)
                            break
                        }
                        answersIgnored = 0
                    } else { yesNoAgainAsked = false; answersIgnored = 0 }
                    // ۲.۲۷ (#10 #12): صدای کس دیگری یا پخش دوباره‌ی یک ضبط → جوابی داده نمی‌شود
                    if (!wakeBare && !nameOnlyMid && secDropped(rawText.isNotBlank() || sttError != null, rawText)) {
                        // ۲.۳۲.۷: قفل نامطمئن ⇒ فقط یک بار «صدات رو نشناختم…» و گوش دادن (هیچ اجرا/جوابی)
                        if (lastGate?.repeat == true) {
                            // 2.32.47 §146 d (owner 2026-12-25 22:36): «صدات رو نشناختم» only to a turn addressed to Velora (the wake turn, the opening
                            // command of a conversation the name or a button opened, or words starting with the name) and at most once per 90 s; bystanders talking get silence
                            val addressed = BystanderQuiet.addressed(wakeTurn, sessionSpeaker == null && turns <= 1, rawText, prefs.wakePhrase)
                            val nowR = System.currentTimeMillis()
                            if (BystanderQuiet.mayRepeat(addressed, nowR, repeatLineAt)) { repeatLineAt = nowR; sayRepeat(blank = rawText.isBlank() && sttError == null); turns++; continue }
                            repeatAsked = false
                            AudioDiag.log("owner-lock", "repeat line suppressed (§146): addressed=$addressed last=${if (repeatLineAt > 0) "${(nowR - repeatLineAt) / 1000}s ago" else "never"} → silent (${lastGate?.reason})")
                        }
                        // ۲.۳۲: با قفل، نوبت نادیده هیچ صدایی ندارد: گفت‌وگوی تازه بی صدای پایان بسته می‌شود؛ وسط گفت‌وگو فقط ادامه
                        if (security.lockOn()) {
                            if (!wakeTurn && sessionSpeaker == null &&
                                GreetFlow.onFirstTurnIgnored(greeted, lastGate?.reason == "other voice", ignoredAfterGreet) == GreetFlow.Step.KEEP_LISTENING) {
                                // گفت‌وگو با سلام شروع شد و صدا آشکارا دیگری نبود: بی‌جواب، ولی هنوز گوش می‌دهد (صاحب گوشی کامل‌تر بگوید)
                                ignoredAfterGreet++
                                speaker.log("owner-lock: first command after greeting not verified (${lastGate?.reason}) → still listening ($ignoredAfterGreet/${GreetFlow.MAX_UNSURE_AFTER_GREETING})")
                                greetListen = true
                                turns++; continue
                            }
                            if (wakeTurn || sessionSpeaker == null) { quietEnd = true; break }
                            if (mediaFollowUp) { releaseFocus(); quietEnd = true; break }
                            // صدای دیگری وسط جواب ولورا حرف زد و جواب قطع شد: بقیه‌ی جواب برای صاحب گوشی گفته می‌شود
                            lastInterruption?.let { (_, unspoken) -> lastInterruption = null; if (unspoken.isNotBlank() && !inPhoneCall()) { speaker.speak(unspoken); awaitSpeechEnd(false) } }
                            turns++; continue
                        }
                        if (wakeTurn) break
                        if (mediaFollowUp) { releaseFocus(); quietEnd = true; break }
                        turns++; continue
                    }
                    if (sttError != null && voskCmd != null && tryLocalMedia(voskCmd, offlineText = true)) { quietEnd = true; break }
                    if (sttError != null && mediaFollowUp) { speaker.log("session: follow-up over media not transcribed; closing quietly"); releaseFocus(); quietEnd = true; break }
                    // ۲.۳۲.۵: نوبت بیدارباش بی متن (رونویسی نشد/لغو شد) مثل «اسم تنها»: «جانم؟» ذخیره‌شده و ۸ ثانیه گوش دادن، نه بستن بی‌صدا
                    if (WakeEmpty.step(wakeTurn, sttError != null, null) == WakeEmpty.Step.GREET_THEN_LISTEN) {
                        AudioDiag.log("wake", "wake turn: no transcript (${sttError?.message?.take(60)}) → greeting + listening, like a bare-name wake")
                        if (security.lockOn() && sessionSpeaker == null) namePcmForGate = heard.pcm
                        greet("wake command not transcribed")
                        turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue
                    }
                    if (sttError != null) {
                        // خطای رونویسی: جمله‌ی کوتاه گفته و نوشته می‌شود؛ بعد از سه بار پشت‌سرهم گفت‌وگو بسته می‌شود
                        misses++
                        val line = TurnFallback.forError(sttError.message, stt = true)
                        sayFallback(line.first, line.second, TurnFallback.Drop.STT_ERROR)
                        // نوبت بیدارباش را بدون متن نمی‌شود تأیید کرد؛ گفت‌وگو بسته می‌شود (کاربر می‌داند چرا)
                        if (verifyWake || TurnFallback.shouldEndAfter(misses)) break
                        turns++; continue
                    }
                    // ۲.۲۵: نتیجه‌ی تأیید هم‌زمانِ «فقط اسم» (نوبت قبل) پیش از اجرای دستور
                    val pendingName = nameCheck
                    if (pendingName != null) {
                        nameCheck = null
                        val nameText = try { withTimeoutOrNull(4000) { pendingName.await() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        val why = if (nameText == null) null else WakeMatcher.verifyReason(nameText, prefs.wakePhrase)
                        AudioDiag.log("wake", "second-stage (name only, parallel): ${if (nameText == null) "no transcript → accepted" else if (why == null) "ok" else "failed: $why"} text=«${nameText ?: ""}»")
                        // ۲.۳۲.۱: سلام گفته شده و کاربر دستورش را گفته: فقط متن بلندِ بی‌اسم با مرحله‌ی ۱ نامطمئن رد می‌شود (GreetFlow.nameOnlyRejects)
                        if (GreetFlow.nameOnlyRejects(nameText, why, wakeStrong)) {
                            speaker.log("wake: second-stage rejected (name only: $why) text=«${nameText?.take(60)}»")
                            TurnFallback.log(TurnFallback.Drop.WAKE_REJECTED)
                            break
                        }
                    }
                    val verifyWhy0 = if (verifyWake) WakeMatcher.verifyReason(rawText, prefs.wakePhrase) else null
                    // ۲.۳۲.۱۰ (بازبینی e): بیدارباش ضعیف از شکل اول‌پوشیده‌ی اسم روی آهنگ خود ولورا: سنجش ابری واقعاً تصمیم می‌گیرد (VariantWake)
                    val variantD = if (verifyWake && wakeVariant && verifyWhy0 != null) VariantWake.decide(rawText, prefs.wakePhrase) else null
                    if (verifyWake && wakeVariant) AudioDiag.log("wake", "second-stage for a playback-variant hit: ${variantD?.first?.name?.lowercase() ?: "name"} text=«${TurnText.clip(rawText)}»")
                    if (variantD?.first == VariantWake.D.VARIANT_BOTH) rawText = variantD.second
                    val verifyWhy = if (variantD?.first == VariantWake.D.VARIANT_BOTH) null else verifyWhy0
                    if (verifyWake) AudioDiag.log("wake", "second-stage ${if (verifyWhy == null) "ok" else "failed: $verifyWhy"} (${rawText.length} chars, ${heard.pcm.size / 32}ms audio) text=«$rawText» vosk=«$firstVosk»")
                    if (verifyWake && verifyWhy != null) {
                        // 2.32.43 §141: the cloud wrote a similar word where the name would be («لورا», «ولی») ⇒ stage 1 heard everyday speech:
                        // no «confident» shortcut (no Vosk-command acceptance, no greeting). A trusted wake the cloud did not confirm is reported
                        // (reason class only, never the words) so the problem reports show why it woke.
                        val similarWord = WakeTrust.cloudHeardSimilar(verifyWhy, rawText)
                        if (wakeStrong) try { Reporter.problem("wake.unconfirmed", "trusted stage-1 wake, cloud name check: ${verifyWhy.substringBefore(" (")}${if (similarWord) " → treated as not confident" else ""}") } catch (_: Throwable) {}
                        val wakeStrongNow = wakeStrong && !similarWord
                        val voskAfter = WakeMatcher.textAfterWake(firstVosk, prefs.wakePhrase).orEmpty()
                        // ۲.۳۲.۱۱ §26: «روی موزیک اسم لازم نیست» فقط برای مرحله‌ی ۱ مطمئن؛ بیدارباش ضعیف بی اسمِ تأییدشده هرگز اجرا نمی‌شود
                        val musicRule = VariantWake.musicRule(wakeMusic, wakeVariant) && wakeStrongNow
                        val wv = if (!wakeStrongNow && prefs.wakeVerify) WakeVerify.Decision.REJECT else WakeVerify.decideWithVosk(musicRule, rawText, voskAfter)
                        if (!musicRule && wv != WakeVerify.Decision.REJECT) AudioDiag.log("wake", "second-stage: name missing but transcript matches vosk command «$voskAfter» → ${wv.name.lowercase()}")
                        when (wv) {
                            // وسط موزیک رونویسی اسم را اغلب نمی‌نویسد (آهنگ روی صدا): دیگر بی‌صدا دور ریخته نمی‌شود؛ دستور اجرا می‌شود
                            WakeVerify.Decision.ACCEPT -> speaker.log("wake: second-stage skipped (${if (musicRule) "music" else "vosk command matches transcript"})")
                            // ۲.۳۲.۵: رونویسی فقط دنباله‌ی دستور را دارد (لاگ ۱۵:۵۸:۰۶): متن ناقص هرگز اجرا نمی‌شود
                            WakeVerify.Decision.MISSING_START -> {
                                val full = wakeFullPcm?.takeIf { it.size > heard.pcm.size } ?: heard.pcm
                                AudioDiag.log("wake", "second-stage: transcript lacks the start of the vosk command «${voskAfter.take(60)}» → re-transcribing the whole captured audio once (${full.size / 32}ms)")
                                val again = try { withTimeoutOrNull(6000) { gemini.transcribe(AudioCapture.wavForStt(full), prefs.wakePhrase) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                                val againCmd = again?.let { WakeMatcher.textAfterWake(it, prefs.wakePhrase) ?: it }
                                val safeFast = MediaCommands.parse(voskAfter) != null
                                val rec = WakeVerify.recover(againCmd, voskAfter, safeFast)
                                AudioDiag.log("wake", "second-stage recover → ${rec.name.lowercase()} (re-transcript «${again?.take(80) ?: ""}»)")
                                when (rec) {
                                    WakeVerify.Recover.USE_RETRANSCRIPT -> rawText = againCmd!!
                                    WakeVerify.Recover.LOCAL_FAST_INTENT -> {
                                        if (secDropped()) { if (lastGate?.repeat == true) { sayRepeat(); turns++; continue }; if (security.lockOn()) quietEnd = true; break }
                                        if (tryLocalMedia(voskAfter, offlineText = true)) { quietEnd = true; break }
                                        sayFallback(WakeVerify.ASK_SHOWN, WakeVerify.ASK_SPOKEN, TurnFallback.Drop.WAKE_REJECTED)
                                        turns++; lastActive = System.currentTimeMillis(); continue
                                    }
                                    WakeVerify.Recover.ASK -> {
                                        sayFallback(WakeVerify.ASK_SHOWN, WakeVerify.ASK_SPOKEN, TurnFallback.Drop.WAKE_REJECTED)
                                        turns++; lastActive = System.currentTimeMillis(); continue
                                    }
                                }
                            }
                            // وسط موزیک چیزی شنیده نشد: «بله؟» بشنود و دوباره گوش بدهد (نه سکوت)
                            // ۲.۳۲.۵: دستورِ بعد از اسم خالی بود → مثل «اسم تنها»: «جانم؟» ذخیره‌شده (فوری) و ۸ ثانیه گوش دادن
                            WakeVerify.Decision.ASK_AGAIN -> {
                                AudioDiag.log("wake", "wake turn: empty command after the name → greeting + listening, like a bare-name wake")
                                if (security.lockOn() && sessionSpeaker == null) namePcmForGate = heard.pcm
                                greet("empty command after the name")
                                turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue
                            }
                            WakeVerify.Decision.REJECT -> {
                                // ۲.۳۲.۱: متن خالی یا ۱–۲ کلمه (اسمِ بد نوشته‌شده) یا مرحله‌ی ۱ مطمئن → سلام و گوش دادن (متن بی‌اسم اجرا نمی‌شود);
                                // فقط جمله‌ی بلندِ بی‌اسم با مرحله‌ی ۱ نامطمئن (مثلاً تلویزیون) مثل قبل بسته می‌شود. متن همیشه در لاگ.
                                val step = GreetFlow.afterReject(rawText, wakeStrongNow)
                                speaker.log("wake: second-stage rejected ($verifyWhy) text=«${rawText.take(60)}» strong=$wakeStrongNow → ${step.name.lowercase()}")
                                if (step == GreetFlow.Step.GREET_THEN_LISTEN) {
                                    if (security.lockOn() && sessionSpeaker == null) namePcmForGate = heard.pcm
                                    if (turns == 0 && offerPending()) { turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue }
                                    greet("name not in transcript")
                                    turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue
                                }
                                TurnFallback.log(TurnFallback.Drop.WAKE_REJECTED)
                                quietEnd = true  // ۲.۳۲.۱۱ §26: بی‌صدا
                                break
                            }
                        }
                    }
                    // ۲.۲۵.۳: مخاطب تماس به‌صورت عدد کوتاه («سارا 85 زنگ بزن») ولی Vosk اسم را شنیده بود → متن Vosk
                    if (sttError == null) {
                        val alt = if (fromWake && turns == 0 && firstPcm != null && heard.pcm === firstPcm && firstVosk.isNotBlank()) firstVosk else stt.alt
                        SttScript.digitCallee(rawText, alt)?.let { fixed -> AudioDiag.log("stt", "callee fix: digits in «$rawText» → «$fixed» (vosk/on-device heard a name)"); rawText = fixed }
                    }
                    // اسم دستیار را از اول جمله بردار (کاربرها برای دستور دوم هم اغلب اول اسم را می‌گویند)؛
                    // اگر چیزی نماند، فقط صدا زده بود: همان‌جا گوش بده، نه این‌که «ولورا» را دستور حساب کنی
                    // ۲.۳۲.۶ (#۱): نوبت بیدارباش که رونویسی‌اش فقط اسم است ولی Vosk بعد از اسم حرف واقعی شنیده بود (لاگ ۱۷:۱۹:۴۲ «سارا سارا»
                    // در برابر «… سارا سارا داده بود دعای اجبار دروغ»): یک بار کل صدا بی‌زمینه دوباره رونویسی؛ باز هم فقط اسم ⇒ سلام، نه مدل
                    if (wakeTurn && sttError == null && queuedText == null && prefs.wakePhrase.isNotBlank() && NameOnly.isNameOnly(rawText, prefs.wakePhrase)) {
                        val more = NameOnly.voskHadMore(firstVosk, prefs.wakePhrase)
                        var again: String? = null
                        if (NameOnly.step(more, null, prefs.wakePhrase) == NameOnly.Step.RETRANSCRIBE) {
                            val full = wakeFullPcm?.takeIf { it.size > heard.pcm.size } ?: heard.pcm
                            again = try { withTimeoutOrNull(6000) { gemini.transcribe(AudioCapture.wavForStt(full), null) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                        }
                        val st = if (again == null && !more) NameOnly.Step.GREET else NameOnly.step(more, again ?: "", prefs.wakePhrase)
                        AudioDiag.log("wake", "wake transcript is only the name «${TurnText.clip(rawText)}» (vosk after name: «${NameOnly.voskTailWords(firstVosk, prefs.wakePhrase).joinToString(" ").take(60)}») → ${st.name.lowercase()}" +
                            (if (again != null) " (re-transcript without context «${TurnText.clip(again)}»)" else ""))
                        if (st == NameOnly.Step.USE_RETRANSCRIPT) rawText = again!!
                    }
                    val text0 = if (prefs.wakePhrase.isNotBlank()) NameOnly.stripAll(rawText, prefs.wakePhrase).let { if (NameOnly.isNameOnly(it, prefs.wakePhrase) || NameOnly.isNameOnly(rawText, prefs.wakePhrase)) "" else it } else rawText
                    if (rawText.isNotBlank() && text0.isBlank()) {
                        // روی موزیک فقط اسم را گفت: از این‌جا یک نوبت عادی است (موزیک آرام می‌ماند)
                        if (mediaFollowUp) { mediaFollowUp = false; MediaFocus.duck(this@AgentService) }
                        // فقط اسم: با «بله؟» معلوم شود که شنیده و حالا منتظر دستور است
                        // اگر کاری نیمه‌کاره مانده بود (گفت‌وگوی قبلی وسط کار قطع شد)، به‌جای بوق ادامه‌اش پیشنهاد می‌شود
                        if (turns == 0 && offerPending()) { turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue }
                        // ۲.۳۲.۱: به‌جای بوق دوم، سلام کوتاه و متنوع («جانم؟»…) و ~۸ ثانیه گوش دادن؛ اسمِ دوباره وسط گفت‌وگو: فقط «جانم؟»/«بله؟»
                        greet(if (turns == 0) "wake transcript is only the name" else "name again mid-conversation")
                        turns++; misses = 0; firstHeardOnlyName = true; lastActive = System.currentTimeMillis(); continue
                    }
                    if (mediaFollowUp) {
                        mediaFollowUp = false
                        val playbackNow = MediaFocus.held || MediaFocus.playbackActive(this@AgentService)
                        val mc = MediaCommands.parse(text0) != null; val sr = MediaCommands.parseSong(text0) != null
                        val ok = FollowUpPolicy.accept(text0, playbackNow, mc, sr,
                            wakeSaid = rawText.isNotBlank() && text0 != rawText, snr = heard.snr, erleDb = heard.erleDb, rawSnr = heard.rawSnr)
                        val why = FollowUpPolicy.reason(text0, playbackNow, mc, sr, rawText.isNotBlank() && text0 != rawText, heard.snr, heard.erleDb, heard.rawSnr)
                        speaker.log("session: follow-up over media accepted=$ok (snr=${"%.1f".format(heard.snr)} rawSnr=${"%.1f".format(heard.rawSnr)} ERLE=${if (heard.erleDb.isNaN()) "—" else "%.1f".format(heard.erleDb)}dB, $why)")
                        AudioDiag.log("turn", "follow-up over media accepted=$ok ($why) text=«$text0»")
                        if (!ok) { releaseFocus(); quietEnd = true; break }
                    }
                    var text = text0
                    // ۲.۳۲.۹ §7 (FinalTranscript): متن روی صفحه (رونویسی زنده‌ی همین ضبط) و متن اجرا یکی است. هم‌معنا ⇒ رونویسی با زمینه و همان
                    // روی صفحه؛ ناهم‌معنا ⇒ هیچ اجرایی، یک سؤال درباره‌ی همان چیزی که کاربر دید (لاگ ۲.۳۲.۸ ۲۱:۰۸:۳۳: «آهنگو قطع کن» ⇒ «آهنگ‌تونو» ⇒ آهنگ تازه)
                    turnAlternates = emptyList()
                    turnPlainLater = null
                    turnVoskAlts = if (fromWake && turns == 0 && firstPcm != null && heard.pcm === firstPcm)
                        firstVoskNbest.mapNotNull { v -> (WakeMatcher.textAfterWake(v, prefs.wakePhrase) ?: v).trim().takeIf { it.isNotBlank() } }.distinct() else emptyList()
                    val liveT = if (queuedText == null && pre == null) liveTurnText() else null
                    // 2.32.39 §128: this turn's live (raw) words and the transcript forms that are shown as those words
                    turnLive = liveT?.first; turnSaid = java.util.concurrent.CopyOnWriteArrayList(listOf(text))
                    if (queuedText == null) {
                        val fd = FinalTranscript.decide(liveT?.first, liveT?.second ?: false, text, prefs.wakePhrase)
                        // ۲.۳۲.۱۲ §34: رونویسی زنده‌ی نهاییِ همین صدا برای اسم مخاطب (لاگ ۲.۳۲.۱۱ خط ۱۰۹: «به سمانه» در برابر «بسام همونه»)
                        turnAlternates = listOfNotNull(liveT?.takeIf { it.second }?.first?.takeIf { it.isNotBlank() && TurnIntent.norm(it) != TurnIntent.norm(text) })
                        AudioDiag.log("turn", "transcript shown=«${TurnText.clip(liveT?.first ?: "—")}»${if (liveT != null && !liveT.second) " (not final)" else ""} stt=«${TurnText.clip(text)}» → ${fd.pick.name.lowercase()} (${fd.why})")
                        // ۲.۳۲.۱۴ §58 (TurnLog): متن کوتاه‌شده‌ی نوبت در گزارش کوتاه، فقط با کلید تنظیمات
                        TurnLog.line(prefs.logTurnText, "user", text)?.let { speaker.log(it) }
                        if (fd.pick != FinalTranscript.Pick.STT && sttConfirmPending == null) {
                            speaker.log("turn: shown text and transcript disagree (${fd.why}) → nothing executed, asked once")
                            addUser(fd.text)
                            if (fd.pick == FinalTranscript.Pick.ASK) { sttConfirmPending = fd.text; onReply(fd.question, fd.question.replace("منظورت", "مَنظورِت")) }
                            else onReply(FinalTranscript.REPEAT, FinalTranscript.REPEAT_SPOKEN)
                            awaitSpeechEnd(); turns++; lastActive = System.currentTimeMillis(); continue
                        }
                        // 2.32.39 §128: the screen keeps the user's live words; the AI-corrected transcript is never shown (owner 2026-12-23)
                        ShownText.display(liveT?.first, turnSaid, text)?.let { s -> runOnMain { listeners.toList().forEach { it.onPartialTranscript(s) } } }
                    }
                    // ۲.۳۲.۱۱ §27 (Identity): اسم خود دستیار (اسم بیدارباش) در جمله یعنی صدا زدن او — از دستور برداشته می‌شود (هرگز مخاطب/آهنگ/آدم سوم)
                    Identity.stripName(text, prefs.wakePhrase).let { s2 -> if (s2.isNotBlank() && FaText.norm(s2) != FaText.norm(text).trim('،', ',', ' ')) { AudioDiag.log("turn", "identity: assistant name «${Identity.assistantName(prefs.wakePhrase)}» removed from the command"); text = s2; turnSaid.add(s2) } }
                    // ۲.۳۲.۷ قانون ۴ (CancelRule): نفی/لغو پیش از هر تشخیص دستور (میان‌بر، پخش محلی، آلارم، مدل). «آهنگ نذار» در جواب
                    // «چه آهنگی پخش کنم؟» دیگر آهنگ نمی‌گذارد: هر کار/سؤال در انتظار رها و فقط «باشه.».
                    val anyPending = shortcutAsk != null || sttConfirmPending != null || offerOpen || replyQ != null || greetQ != null || runner.hasPendingQuestion
                    var negatedHint = ""
                    when (CancelRule.decide(text, anyPending)) {
                        CancelRule.Kind.CANCEL -> {
                            val retype = sttConfirmPending != null
                            AudioDiag.log("turn", "cancel rule: «${TurnText.clip(text)}» → nothing executed, pending dropped (shortcut=${shortcutAsk != null} confirm=${sttConfirmPending != null} offer=$offerOpen replyQ=${replyQ != null} greetQ=${greetQ != null} runnerQ=${runner.hasPendingQuestion})")
                            speaker.log("route: cancel rule (negation/cancel) → no action")
                            if (offerOpen) try { DastyarApp.app.memory.dropPending() } catch (_: Throwable) {}
                            shortcutAsk = null; sttConfirmPending = null; offerOpen = false; replyQ = null; greetQ = null; runner.clearPending()
                            addUser(text)
                            // تأیید رونویسی («منظورت … بود؟») ← «نه» یعنی «اشتباه شنیدی»
                            if (retype) onReply("باشه، دوباره بگو.", "باشِه، دوبارِه بِگو.") else onReply(CancelRule.SAY, CancelRule.SAY)
                            awaitSpeechEnd(); turns++; lastActive = System.currentTimeMillis(); continue
                        }
                        CancelRule.Kind.NEGATED -> {
                            AudioDiag.log("turn", "cancel rule: negated sentence «${TurnText.clip(text)}» → no local fast path, model decides with a note")
                            negatedHint = CancelRule.HINT
                        }
                        CancelRule.Kind.NONE -> {}
                    }
                    // ۲.۲۹.۳: جواب سؤال میان‌بر («علی») ← درخواست کامل («به علی زنگ بزن»)؛ ۲.۳۲.۷: الگو فقط برای جواب «فقط اسم/مقدار»،
                    // وگرنه همان جمله با یادداشت سؤال به مدل (نیت میان‌بر فقط اشاره است، هرگز اجبار)
                    var shortcutHint = ""
                    shortcutAsk?.let { a -> shortcutAsk = null
                        // ۲.۳۲.۱۴ §47 (ShortcutAnswer): دستور کامل از نوع دیگر جواب سؤال کهنه‌ی میان‌بر نیست (diag 192)
                        val sk = try { ShortcutAnswer.Kind.valueOf(a.shortcut.name) } catch (_: Exception) { null }
                        if (sk != null && ShortcutAnswer.decide(sk, text) == ShortcutAnswer.D.NEW_REQUEST) {
                            AudioDiag.log("turn", "shortcut ${a.shortcut} question dropped: «${TurnText.clip(text)}» is a new ${ShortcutAnswer.kindOf(text)} command (§47)")
                            return@let
                        }
                        val r = ShortcutAsk.request(a, text)
                        if (r.isNotBlank() && r != text) { AudioDiag.log("turn", "shortcut ${a.shortcut} answer → «$r»"); text = r; turnSaid.add(r) }
                        else if (r.isNotBlank()) { shortcutHint = ShortcutAsk.hint(a); AudioDiag.log("turn", "shortcut ${a.shortcut} answer kept as said «${TurnText.clip(text)}» (model decides)") } }
                    // (۲.۳۲.۸: قانون پژواک خود ولورا بالاتر، پیش از دروازه‌ی صدا)
                    if (text.isBlank()) {
                        // رونویسی خالی: اگر واقعاً صحبتی ضبط شده بود «نفهمیدم، دوباره بگو»؛ صدای خیلی کوتاه (تق/سرفه) فقط نادیده
                        if (TurnFallback.shouldSayDidntGet(heard.voicedMs)) {
                            misses++
                            sayFallback(TurnFallback.DIDNT_GET, TurnFallback.DIDNT_GET_SPOKEN, TurnFallback.Drop.EMPTY_TRANSCRIPT)
                            if (TurnFallback.shouldEndAfter(misses)) break
                        } else TurnFallback.log(TurnFallback.Drop.NOISE, "voiced=${heard.voicedMs}ms")
                        turns++; continue
                    }
                    misses = 0
                    lastActive = System.currentTimeMillis()
                    StageTiming.app.commandHeard()
                    // «بعدی/قبلی/قطع کن/پخش کن/صدا رو زیاد کن» وسط موزیک: محلی و فوری، بدون Gemini؛ گفت‌وگو بی‌صدا بسته می‌شود
                    // ۲.۲۷: نوبت پذیرفته شد: شواهدش برای سطح قفل این کار، اثر انگشتش برای ضد پخش دوباره
                    // ۲.۳۲: «به این صدا جواب بده» / «دیگه به اون جواب نده» (فقط صاحب گوشی، محلی و فوری)
                    val gcmd = if (queuedText == null) GuestCommand.parse(text) else null
                    if (gcmd != null) {
                        AudioDiag.log("owner-lock", "guest command $gcmd «$text» by ${lastGate?.who ?: "?"}")
                        addUser(text)
                        val (shown, spoken) = guestCommandReply(gcmd, lastGate)
                        onReply(shown, spoken)
                        awaitSpeechEnd(); turns++; lastActive = System.currentTimeMillis(); continue
                    }
                    // 2.32.47 §146 e: «میکروفون رو خاموش کن» — local, owner-gated like every turn; the mic is released and no voice turns it back on
                    if (queuedText == null && lastGate?.guest != true && MicMute.isMuteCommand(text)) {
                        AudioDiag.log("mic", "mute by voice (§146) by ${lastGate?.who ?: "lock off"}")
                        addUser(text)
                        onReply(MicMute.SHOWN_OFF, MicMute.SPOKEN_OFF)
                        awaitSpeechEnd()
                        MicMuteControl.set(this@AgentService, true, "voice")
                        quietEnd = true; break
                    }
                    if (queuedText == null) security.accept(secAwait(), guestTurn = lastGate?.guest == true, ownerAccepted = lastGate?.who == OwnerGate.Who.OWNER)
                    if (security.takeReenrollSuggestion() && System.currentTimeMillis() - reenrollSaidAt > 6 * 3600_000L) { reenrollSaidAt = System.currentTimeMillis(); try { notifyReenroll() } catch (_: Throwable) {} }
                    // ۲.۳۲.۶ (#۲): اقدام از صدای آلوده یا جمله‌ی «حدسی» مستقیم اجرا نمی‌شود: یک بار بی‌زمینه دوباره، ناهم‌خوان ⇒ یک سؤال کوتاه
                    if (queuedText == null && sttConfirmPending == null && heard.pcm.isNotEmpty()) {
                        val rc = sttCtx?.takeIf { it.text == stt.text }
                        // ۲.۳۲.۷ قانون ۳: یک قاعده برای هر ورودی؛ نوبت بیدارباشِ روی پخش (wakeClip) هم «آلوده» است (تا ۲.۳۲.۶ از این قاعده بیرون بود)
                        val contaminated = if (wakeTurn) (wakeClip.whole || wakeClip.partial) else (cmdClip.whole || cmdClip.partial)
                        val unsure = rc != null && ActionSafety.phraseUncertain(text, rc.uncertain)
                        val action = ActionSafety.isAction(text)
                        // ۲.۳۲.۱۳ §42 (CallVerify): دستور تماس روی صدای تمیز پیش از رونویسی دوم راه می‌افتد؛ قانون تماس (AgentRunner) هم‌زمان با یافتن مخاطب منتظرش می‌ماند
                        val commCmd = CallIntent.parse(text) != null
                        // ۲.۳۲.۱۴ §61 (ShortVerify، پیشنهاد تأییدشده): هر دستور کوتاه روی صدای تمیز ⇒ رونویسی دوم موازی، پیش از اولین اقدام سنجیده می‌شود
                        val svMode = ShortVerify.mode(action || commCmd, contaminated, unsure, WakeMatcher.tokens(text).size)
                        val verify = svMode == ShortVerify.Mode.BLOCKING || (ActionSafety.decide(action, contaminated, unsure) == ActionSafety.Gate.VERIFY && svMode != ShortVerify.Mode.PARALLEL)
                        if (svMode == ShortVerify.Mode.PARALLEL) {
                            val pcmNow = heard.pcm
                            turnPlainLater = scope.async(Dispatchers.IO) {
                                try { withTimeoutOrNull(5000) { gemini.transcribe(AudioCapture.wavForStt(pcmNow), null) }?.let { NameOnly.stripAll(it, prefs.wakePhrase) } }
                                catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            }
                            turnPlainFor = text
                            AudioDiag.log("stt", "action check (${if (unsure) "phrase marked uncertain" else "short command"}): ${if (commCmd) "call" else "action"} «${TurnText.clip(text)}» → routed now; plain transcript in parallel (checked before the first action, §61)")
                        } else if (verify) {
                            val plainRaw = try { withTimeoutOrNull(5000) { gemini.transcribe(AudioCapture.wavForStt(heard.pcm), null) } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                            val plain = plainRaw?.let { NameOnly.stripAll(it, prefs.wakePhrase) }
                            // ۲.۳۲.۱۲ §34: دستور تماس که فقط سر اسم مخاطب ناهم‌خوان است با قانون مخاطب (یک سؤال §28) حل می‌شود، نه با خواندن رونویسی
                            val commOnly = CallIntent.parse(text) != null && (plain == null || CallIntent.parse(plain) != null)
                            plain?.takeIf { it.isNotBlank() }?.let { pl -> turnAlternates = (turnAlternates + pl).distinct() }
                            val after = if (commOnly) ActionSafety.After.Run(text) else ActionSafety.afterVerify(text, plain)
                            AudioDiag.log("stt", "action check (${if (contaminated) "contaminated clip: ${cmdClip.why}" else "phrase marked uncertain"}): context «${TurnText.clip(text)}» vs plain «${TurnText.clip(plain ?: "—")}» → " +
                                (if (after is ActionSafety.After.Confirm) "ask «${after.question}»" else if (commOnly) "run (call: contact decided by the contact rule from all transcripts)" else "run"))
                            if (after is ActionSafety.After.Confirm) {
                                sttConfirmPending = after.text
                                addUser(text)
                                onReply(after.question, after.question)
                                awaitSpeechEnd(); turns++; lastActive = System.currentTimeMillis(); continue
                            }
                        }
                    }
                    // ۲.۳۲.۱۴ §61: پخش محلی هم اقدام است ⇒ اول رونویسی دوم موازی (اگر رفته) سنجیده می‌شود
                    if (turnPlainLater != null && (MediaCommands.parse(text) != null || MediaCommands.parseSong(text) != null)) {
                        val q = plainCheck(text)
                        if (q != null) { addUser(text); askAgreement(q.second, q.second, q.first); awaitSpeechEnd(); turns++; lastActive = System.currentTimeMillis(); continue }
                    }
                    if (tryLocalMedia(text)) { if (turnQueue.isEmpty) { quietEnd = true; break } else { turns++; continue } }
                    // جواب به «ادامه‌ی …؟»
                    if (offerOpen) {
                        offerOpen = false
                        // ۲.۳۲.۱۲ §31 (AnswerKind): دستور کامل («به سمانه زنگ بزن») جواب «آره» به «ادامه بدم؟» نیست (لاگ ۲.۳۲.۱۱ خط ۴۶۸–۴۷۷)
                        val ak = AnswerKind.decide(VoiceText.yesNoVerdict(text), isCommand = ActionSafety.isAction(text) || CallIntent.parse(text) != null || MessageSlots.parse(text) != null, sameAsAsked = false)
                        AudioDiag.log("turn", "continue-offer answer kind=${ak.name.lowercase()} text=«${TurnText.clip(text)}»")
                        when (if (ak == AnswerKind.K.NEW_REQUEST) Continuity.Answer.OTHER else Continuity.answer(text)) {
                            Continuity.Answer.CONTINUE -> { agreementTask = DastyarApp.app.memory.context.pending?.task; text = "ادامه بده" }
                            Continuity.Answer.DROP -> {
                                DastyarApp.app.memory.dropPending()
                                addUser(text)
                                onReply("باشه، ولش کردم. چی کار کنم؟", "باشه، وِلِش کَردَم. چی کار کُنَم؟")
                                awaitSpeechEnd(); turns++; continue
                            }
                            Continuity.Answer.OTHER -> {}
                        }
                    }
                    // ۲.۲۹.۳: تأیید کوتاهِ کلمه‌ی حدسی (فقط اطمینان کم یا کار حساس؛ SttConfirm). جواب بعدی: بله ← همین متن، نه ← دوباره بگو
                    val sc = sttConfirmPending
                    if (sc != null) {
                        sttConfirmPending = null
                        // ۲.۳۲.۱۲ §31: جواب «درست شنیدم؟» که خودش دستور کامل است، همان دستور تازه است (نه «آره» به متن قبلی)
                        val scIsCmd = ActionSafety.isAction(text) || CallIntent.parse(text) != null
                        val scKind = AnswerKind.decide(VoiceText.yesNoVerdict(text), isCommand = scIsCmd, sameAsAsked = scIsCmd && ActionSafety.agree(text, sc))
                        if (scKind == AnswerKind.K.NEW_REQUEST) AudioDiag.log("stt", "context confirm: answer is a new full command «${TurnText.clip(text)}» → used as said")
                        when (if (scKind == AnswerKind.K.NEW_REQUEST) null else VoiceText.yesNoVerdict(text)) {
                            "yes" -> {
                                AudioDiag.log("stt", "context confirm: yes → «$sc»"); text = sc
                                // ۲.۳۲.۶: دستور پخشِ تأییدشده همان مسیر محلی سریع را بگیرد
                                if (tryLocalMedia(text)) { if (turnQueue.isEmpty) { quietEnd = true; break } else { turns++; continue } }
                            }
                            "no" -> { sayFallback("باشه، دوباره بگو.", "باشِه، دوبارِه بِگو.", TurnFallback.Drop.EMPTY_TRANSCRIPT); turns++; continue }
                            else -> {}
                        }
                    } else {
                        val r = sttCtx
                        if (r != null && queuedText == null && r.text == rawText && SttConfirm.decide(r, SttConfirm.sensitive(text)) == SttConfirm.Decision.CONFIRM) {
                            val q = SttConfirm.question(r)
                            AudioDiag.log("stt", "context confirm asked (confidence=${"%.2f".format(r.confidence)}, ${r.uncertain.size} uncertain): $q")
                            sttConfirmPending = text
                            addUser(text)
                            onReply(q, q.replace("منظورت", "مَنظورِت"))
                            awaitSpeechEnd(); turns++; lastActive = System.currentTimeMillis(); continue
                        }
                    }
                    setVoice("thinking", text)
                    var hint = listOf(negatedHint, shortcutHint).filter { it.isNotBlank() }.joinToString("\n")
                    // ۲.۲۹.۱: کاربر پیش از شنیدن سؤالِ ولورا دوباره حرف زد ⇒ جواب آن سؤال نیست (BargeContinuation)
                    if (queuedText == null && BargeContinuation.isContinuation(heard.heardMsAtBarge, runner.hasPendingQuestion || replyQ != null, currentRequest)) {
                        AudioDiag.log("duplex", "interrupt began before the reply was heard (${heard.heardMsAtBarge}ms played) → new request, pending question dropped")
                        speaker.log("route: barge before reply audio → pending question dropped, treated as a new request")
                        hint = BargeContinuation.hint(currentRequest)
                        runner.clearPending(); replyQ = null; lastInterruption = null
                    }
                    val taskInProgress = System.currentTimeMillis() - runner.lastPhoneActionAt < 5 * 60_000
                    // «برو»، «بزن»، «آره برو دیگه» در جواب سؤال دستیار یعنی «انجامش بده»، نه «خاموش شو»
                    // جواب به سؤال بله/نه‌ای که ولورا آخر جوابش پرسید: مثل تأیید سنجیده و ثبت می‌شود
                    val answeredQ = replyQ
                    if (answeredQ != null) {
                        replyQ = null
                        val verdict = VoiceText.yesNoVerdict(text)
                        AudioDiag.log("confirm", "reply-question answer verdict=${verdict ?: "unclear→model"} (${text.length} chars) text=«$text» norm=«${VoiceText.normFa(text)}»" +
                            (if (verdict == null && text.length <= 16) " codepoints=${VoiceText.codepoints(text)}" else ""))
                        hint = (if (hint.isBlank()) "" else "$hint\n") + ReplyQuestion.hint(answeredQ, verdict)
                    }
                    // ۲.۳۲.۴: جواب سؤالِ سلام زمینه‌ای («دوباره «…» بذارم؟» ← «آره»)
                    val greetAsked = greetQ
                    var greetAnswered = false
                    if (greetAsked != null) {
                        greetQ = null
                        if (answeredQ == null) {
                            // ۲.۳۲.۵: «ببین گوش بده» جواب «آره» نیست؛ فقط جواب کوتاهِ خالص بله/نه است (GreetAnswer)
                            val verdict = GreetAnswer.verdict(text)
                            AudioDiag.log("confirm", "context greeting answer verdict=${verdict ?: "none (new request)"} text=«$text»")
                            greetAnswered = verdict != null
                            hint = (if (hint.isBlank()) "" else "$hint\n") + ContextGreeting.answerHint(greetAsked, verdict)
                        }
                    }
                    when (VoiceText.classifyTurn(text, runner.hasPendingQuestion || answeredQ != null || greetAnswered, taskInProgress)) {
                        VoiceText.Turn.END_SESSION -> {
                            speaker.speak(Vary.app.pick("bye", Vary.GOODBYE, prefs.naturalTalk, (Math.random() * 1000).toInt()))
                            awaitSpeechEnd()
                            break
                        }
                        VoiceText.Turn.CANCEL_PENDING -> {
                            runner.clearPending()
                            addUser(text)
                            onReply("باشه، بیخیالش شدم.", "باشه، بیخیالِش شُدَم.")
                            awaitSpeechEnd()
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
                    // کاربر وسط جواب قبلی حرف زد: آن‌چه واقعاً شنیده در حافظه می‌ماند و همراه حرف تازه به مدل می‌رسد
                    lastInterruption?.let { (spoken, unspoken) ->
                        lastInterruption = null
                        if (unspoken.isNotBlank()) {
                            if (prefs.memoryEnabled) try { DastyarApp.app.memory.markLastInterrupted(Interruption.historyText(spoken, unspoken)) } catch (_: Exception) {}
                            hint = (if (hint.isBlank()) "" else "$hint\n") + Interruption.hint(spoken, unspoken)
                        }
                    }
                    // درخواست صف یا اصلاحِ کار قبلی (TaskInterrupt): با یادداشتش به مدل می‌رسد
                    queued?.note?.takeIf { it.isNotBlank() }?.let { n -> hint = (if (hint.isBlank()) "" else "$hint\n") + n }
                    // ۲.۲۴: گفت‌وگوی هم‌زمان — میکروفون در تمام مدت کار و جواب باز است؛ حرف کاربر صدا را فوراً قطع می‌کند و
                    // اگر کاری در جریان است، TaskInterrupt تصمیم می‌گیرد: اصلاح / لغو / صف / جواب (هرگز لغو پیش‌فرض).
                    // خاموش: barge-in قدیمی بعد از جواب.
                    // ۲.۳۲.۵ (personality-voice-spec): حال احتمالی کاربر از متن + نشانه‌ی نرم صدا (سرعت/بلندی نسبت به پایه‌ی خودش)؛
                    // اصلاح «نه نه، منظورم این نبود» → برداشت قبلی کنار. فقط با «گفت‌وگوی طبیعی».
                    if (prefs.naturalTalk && queuedText == null) try {
                        val words = WakeMatcher.tokens(text).size
                        val clean = heard.pcm.isNotEmpty() && !heard.bargeIn && heard.ownAudioMs == 0L && !(wakeTurn && wakeMusic)
                        val dbfs = if (clean) VoiceCues.voicedDbfs(heard.pcm) else Double.NaN
                        val cue = if (clean) VoiceCues.cue(words, heard.voicedMs, dbfs, voiceBaseline) else null
                        val read = UserMood.read(text, cue)
                        lastMoodRead = read
                        if (read.mood != UserMood.Mood.NONE || cue != null)
                            AudioDiag.log("mood", "read ${read.mood.name.lowercase()} (${read.confidence.name.lowercase()}, signals=${read.signals}, voice=${cue?.let { "${it.rate.name.lowercase()}/${it.loud.name.lowercase()} ${"%.1f".format(it.wps)}w/s ${"%.0f".format(it.dbfs)}dBFS" } ?: "—"})")
                        MoodHint.note(read)?.let { hint = (if (hint.isBlank()) "" else "$hint\n") + it }
                        if (RetractCue.detect(text)) {
                            AudioDiag.log("turn", "user retracted the previous interpretation → pending question dropped, model told to drop it")
                            runner.clearPending(); replyQ = null
                            hint = (if (hint.isBlank()) "" else "$hint\n") + RetractCue.HINT
                        }
                        // پایه فقط از نوبت‌های تمیز صاحب گوشی
                        val ownerTurn = lastGate?.guest != true && (!security.lockOn() || lastGate?.who == OwnerGate.Who.OWNER) && security.lastClean
                        if (clean && ownerTurn && words >= VoiceCues.MIN_WORDS && heard.voicedMs >= VoiceCues.MIN_VOICED_MS) {
                            voiceBaseline.update(VoiceCues.wordsPerSecond(words, heard.voicedMs), dbfs)
                            prefs.voiceBaseline = voiceBaseline.encode()
                        }
                    } catch (_: Throwable) {}
                    stage = "task"
                    bargePcm = if (duplexOn()) runTaskDuplex(text, hint) else {
                        runTask(text, inApp(), hint)
                        // barge-in: اگر کاربر وسط جواب حرف زد، صدای دستیار فوراً قطع و حرف کاربر همان‌جا ضبط می‌شود
                        if (canBargeIn()) awaitReplyOrBargeIn() else null
                    }
                    // ۲.۲۴: جواب با سؤال بله/نه تمام شد ← نوبت بعد مسیر تأیید
                    // (وقتی درخواست بعدی در صف است، جواب این کار سؤال نوبت بعد نیست)
                    replyQ = lastReplyText.takeIf { turnQueue.isEmpty && !callPlaced && !mediaStarted && ReplyQuestion.isYesNo(it) }
                    replyQ?.let { AudioDiag.log("confirm", "reply asks yes/no (${it.length} chars) → listening for the answer up to ${ReplyQuestion.WAIT_MS}ms${if (bargePcm != null) " (answered during reply)" else ""}") }
                    // جوابی که دیرتر شروع شد هم با میکروفون باز گفته شود
                    if (bargePcm == null && speaker.isSpeaking && duplexOn()) bargePcm = duplexWatch(null)
                    awaitSpeechEnd()
                    lastActive = System.currentTimeMillis()
                    turns++
                    if (callPlaced) {
                        // تماس شروع شد: میکروفون مال تماس است؛ گفت‌وگو بی‌صدا بسته شود (خاموش شدنِ ناگهانی نیست)
                        quietEnd = true
                        break
                    }
                    if (bargePcm != null) { endAfterReply = false; mediaStarted = false; continue }
                    if (!turnQueue.isEmpty) {
                        // درخواست بعدی صف: گفت‌وگو بسته نمی‌شود؛ آهنگی که همین کار شروع کرد با صدای کامل ادامه دارد
                        endAfterReply = false
                        if (mediaStarted) { mediaStarted = false; releaseFocus() }
                        continue
                    }
                    if (endAfterReply) { awaitSpeechEnd(); break }
                    if (mediaStarted) {
                        // موزیک واقعاً پخش شد (isMusicActive تأیید کرد): گفت‌وگو بسته نمی‌شود؛ چند ثانیه روی موزیک (با حذف پژواک) گوش می‌دهد
                        // تا «بعدی»، «قطع کن» یا درخواست دیگر بدون اسم هم شنیده شود؛ بعد بی‌صدا بسته و بیدارباش روی پخش آماده است.
                        awaitSpeechEnd()
                        mediaStarted = false
                        releaseFocus()   // آهنگ تازه با صدای کامل
                        mediaFollowUp = true
                        speaker.log("session: media started; listening ${FollowUpPolicy.WINDOW_MS}ms for a follow-up over playback")
                        continue
                    }
                }
            } finally {
                nameCheck?.cancel()
                try {
                    val cancelled = kotlinx.coroutines.currentCoroutineContext()[Job]?.isCancelled == true
                    if (SessionTrace.silentEnd(fromWake, turns, greeted, sessionSpoke, quietEnd))
                        AudioDiag.log("session", "ended without any reply: stage=$stage turns=$turns cancelled=$cancelled quiet=$quietEnd (${SessionTrace.lastEndCall})")
                    else AudioDiag.log("session", "ended: stage=$stage turns=$turns cancelled=$cancelled quiet=$quietEnd")
                    // ۲.۳۲.۱۶ §81: پایان با لغو یا بی هیچ جواب در لاگ کوتاه اپ هم (لاگ ۲.۳۲.۱۵ line 74–75: پایان بی هیچ خطی)
                    if (cancelled || SessionTrace.silentEnd(fromWake, turns, greeted, sessionSpoke, quietEnd))
                        speaker.log("session: ended (stage=$stage, turns=$turns, cancelled=$cancelled, quiet=$quietEnd, ${SessionTrace.lastEndCall})")
                } catch (_: Throwable) {}
                finishSession()
                // ۲.۳۲.۲: صدای سلام‌ها برای دفعه‌ی بعد (بی‌صدا، فقط وقتی کاری در جریان نیست)
                main.postDelayed({ prefetchGreetings() }, 4000)
            }
        }
        return true
    }

    @Volatile private var endAfterReply = false
    /** ۲.۳۲.۵: در این گفت‌وگو چیزی گفته شد (برای تشخیص بستن بی‌صدا) */
    @Volatile private var sessionSpoke = false
    /** ۲.۳۲.۵: آخرین برداشت حال کاربر (متن + صدا) برای نگهبان لحن */
    @Volatile private var lastMoodRead: UserMood.Read? = null
    /** ۲.۳۲.۵: پایه‌ی سرعت/بلندی حرف زدن صاحب گوشی */
    private val voiceBaseline: VoiceBaseline by lazy { VoiceBaseline.decode(prefs.voiceBaseline) }
    /** ۲.۳۲.۷: صاحب گوشی در همین گفت‌وگو روی صدای تمیز VERIFIED شد (فقط بعد از آن ادامه‌ی کوتاه پذیرفته است؛ OwnerGate) */
    @Volatile private var sessionVerified = false
    /** ۲.۳۲.۱۳ §40: اولین لمس کوتاه اُرب دیده شد؛ راهنما بین دو نوبت بعدی گفته می‌شود */
    @Volatile private var orbHintPending = false
    fun requestOrbHint() { if (!prefs.orbHintSaid) orbHintPending = true }

    /**
     * ۲.۳۲.۱۳ §37: «کار با صاحب گوشی تأییدشده شروع شد» برای جواب آره/نه — نوبت VERIFIED همین گفت‌وگو یا شواهد صدای همین گفت‌وگو (ALLOW حساس).
     * لاگ ۲.۳۲.۱۱ خط ۳۶۵/۳۹۱: «task not started by a verified owner turn» با 0.42 ≥ رد، چهار ثانیه بعد از ALLOW حساس 0.73 (خط ۳۵۴).
     */
    private fun confirmSessionVerified(): Boolean {
        val ev = try { security.sessionOwnerEvidence() } catch (_: Throwable) { false }
        val v = ConfirmEvidence.sessionVerified(sessionVerified, ev, guest = sessionSpeaker == OwnerGate.Who.GUEST)
        if (v && !sessionVerified) AudioDiag.log("owner-lock", "yes/no: owner evidence from this conversation (verified turn or sensitive ALLOW) → task counts as started by the owner")
        return v
    }
    /** ۲.۳۲.۹: سنجش صدای نوبتی که دروازه آخر بار درباره‌اش تصمیم گرفت (RepeatPlan) */
    @Volatile private var lastGateCheck: VoiceSecurityHub.TurnCheck? = null
    /** ۲.۳۲.۷: همین حالا «صدات رو نشناختم، دوباره بگو» گفته شد؛ نوبت بعد دوباره پرسیده نمی‌شود (OwnerGate.Input.retried) */
    @Volatile private var repeatAsked = false
    /** ۲.۳۲.۱۶ §87: چند بار «دوباره بگو» در همین گفت‌وگو گفته شد (RepeatOnce) */
    @Volatile private var repeatsSaid = 0
    /** ۲.۳۲.۱۱ §21: «صدات واضح نبود؛ آره یا نه؟» یک بار برای هر سؤال */
    @Volatile private var yesNoAgainAsked = false
    /** ۲.۳۲.۱۷ §92: جواب‌های نادیده‌گرفته‌شده به سؤال باز همین گفت‌وگو */
    @Volatile private var answersIgnored = 0

    /**
     * ۲.۳۲.۲: صدای سلام‌های بعد از اسم تنها بی‌صدا ساخته و ذخیره شود (پخش محلی فوری از اولین بار).
     * ۲.۳۲.۴: با «گفت‌وگوی طبیعی»، جمله‌های زمینه‌ای (حافظه/ساعت/آخرین آهنگ) اول، و «یه لحظه…»های متنوع؛ صدای جمله‌های زمینه‌ای کهنه پاک می‌شود.
     */
    fun prefetchGreetings() {
        try {
            val ctx = if (prefs.naturalTalk && prefs.memoryEnabled) ContextGreeting.toPrefetch(ContextGreeting.candidates(greetContext(System.currentTimeMillis()))).map { it.spoken } else emptyList()
            val generic = WakeGreeting.ALL.map { it.spoken } + (if (prefs.naturalTalk) Vary.ACKS.drop(1) else emptyList()) +
                // ۲.۳۲.۸: جمله‌های «دوباره بگو»ی دروازه‌ی صدا هم از پیش ساخته می‌شوند (پخش محلی فوری)
                (if (security.lockOn()) OwnerGate.Evidence.values().map { OwnerGate.repeatLine(it).second }.distinct() else emptyList()) +
                // ۲.۳۲.۱۳ (پیشنهاد ۳c): «کار قبلی نیمه‌کاره موند؛ ادامه بدم؟» و راهنمای یک‌باره‌ی اُرب از پیش ساخته (لاگ ۲.۳۲.۱۱ خط ۴۵۱: ۲٫۳ ثانیه تا اولین صدا)
                (if (prefs.memoryEnabled) listOf(Continuity.offerSpoken()) else emptyList()) +
                (if (!prefs.orbHintSaid) listOf(OrbHint.SPOKEN) else emptyList())
            if (prefs.naturalTalk) speaker.pruneQuick(keep = ctx + generic, maxAgeMs = 3 * 86_400_000L)
            // ۲.۳۲.۵: «بیکار» یعنی بیدارباشی هم در حال ضبط دستور نیست؛ اگر وسطش کاری شروع شد، ۳۰ ثانیه بعد دوباره
            speaker.prefetchQuick(ctx + generic, { !sessionActive && !isRunning && !speaker.isSpeaking && !WakeWordService.hitInProgress }) {
                main.postDelayed({ prefetchGreetings() }, PrefetchDefer.RETRY_MS)
            }
        } catch (_: Throwable) {}
    }

    /** ۲.۳۲.۴: وضعیت فعلی برای سلام زمینه‌ای (از حافظه؛ بی شبکه) */
    private fun greetContext(now: Long): ContextGreeting.Ctx {
        val m = DastyarApp.app.memory
        val c = m.context
        val facts = try { m.facts.items.filter { it.kind != FactKind.OUTDATED }.map { it.text } } catch (_: Throwable) { emptyList() }
        val lastTalk = try { m.history.turns.lastOrNull()?.ts ?: 0L } catch (_: Throwable) { 0L }
        return ContextGreeting.Ctx(now, java.time.LocalTime.now().hour, lastTalk, ContextGreeting.nameFrom(facts),
            c.song?.value, c.song?.ts ?: 0L, c.contact?.value, c.contact?.ts ?: 0L, c.topic?.value, c.topic?.ts ?: 0L,
            playerActive = LocalPlayer.active || MediaFocus.playbackActive(this),
            formal = prefs.naturalTalk && try { m.style.formal } catch (_: Throwable) { false },
            wakeName = prefs.wakePhrase)
    }

    /** ۲.۳۲.۴: سلام زمینه‌ای ذخیره‌شده برای همین لحظه (null = سلام عمومی) */
    private fun contextGreeting(now: Long): ContextGreeting.Cand? {
        if (!prefs.naturalTalk || !prefs.memoryEnabled) return null
        return try {
            val cands = ContextGreeting.candidates(greetContext(now))
            ContextGreeting.pick(cands, { speaker.quickCached(it.spoken) }, synchronized(greetKeys) { greetKeys.toList() },
                if (lastGreetAt <= 0L) -1L else now - lastGreetAt, (Math.random() * 1000).toInt())
        } catch (_: Throwable) { null }
    }

    /** ۲.۳۲.۴: کلید چند سلام آخر (تکرار نشوند) */
    private val greetKeys = ArrayDeque<String>()
    private fun rememberGreet(key: String) = synchronized(greetKeys) { greetKeys.addLast(key); while (greetKeys.size > 6) greetKeys.removeFirst() }
    /** ۲.۳۲: گوینده‌ی پذیرفته‌شده‌ی آخرین نوبت این گفت‌وگو (OWNER/GUEST؛ null = هنوز کسی پذیرفته نشده) */
    @Volatile private var sessionSpeaker: OwnerGate.Who? = null
    /** ۲.۳۲: تصمیم قفل برای نوبت فعلی */
    @Volatile private var lastGate: OwnerGate.Decision? = null
    /** ۲.۳۲: نوبت‌های نادیده با امتیاز نزدیک به صاحب گوشی (احتمال رد اشتباه) */
    private val nearMisses = ArrayDeque<Long>()

    /** ۲.۳۲: سه نوبتِ نادیده با امتیاز در «نوار نامطمئن» در ۱۰ دقیقه → احتمالاً خود صاحب گوشی است: اعلان ثبت دوباره (هر ۶ ساعت) */
    private fun noteIgnoredForReenroll(c: VoiceSecurityHub.TurnCheck?) {
        val ev = c?.ev ?: return
        if (ev.speaker != SpeakerVerify.Verdict.UNSURE || ev.score.isNaN()) return
        val now = System.currentTimeMillis()
        synchronized(nearMisses) {
            nearMisses.addLast(now); while (nearMisses.isNotEmpty() && now - nearMisses.first() > 10 * 60_000L) nearMisses.removeFirst()
            if (nearMisses.size >= 3 && now - reenrollSaidAt > 6 * 3600_000L) {
                reenrollSaidAt = now; nearMisses.clear()
                AudioDiag.log("owner-lock", "3 near-miss turns in 10 min → re-enroll suggested (notification)")
                try { notifyReenroll() } catch (_: Throwable) {}
            }
        }
    }

    /** ۲.۳۲: جواب فرمان مهمان (متن نمایشی، متن گفتاری) */
    private fun guestCommandReply(k: GuestCommand.Kind, d: OwnerGate.Decision?): Pair<String, String> = when {
        !security.lockOn() -> GuestCommand.TEXT_LOCK_OFF to GuestCommand.SAY_LOCK_OFF
        d?.guest == true -> GuestCommand.TEXT_GUEST_CANT_GRANT to GuestCommand.SAY_GUEST_CANT_GRANT
        k == GuestCommand.Kind.GRANT && d?.who == OwnerGate.Who.OWNER && d.reason == "owner verified" -> { security.grantGuest(); GuestCommand.TEXT_GRANTED to GuestCommand.SAY_GRANTED }
        k == GuestCommand.Kind.GRANT -> "صدات رو مطمئن نشناختم؛ یه بار دیگه کامل بگو." to "صِدات رو مُطمَئِن نَشِناختَم؛ یه بارِ دیگه کامِل بِگو."
        security.revokeGuest() -> GuestCommand.TEXT_REVOKED to GuestCommand.SAY_REVOKED
        else -> GuestCommand.TEXT_NOBODY to GuestCommand.SAY_NOBODY
    }

    /** ۲.۳۲: پایان پنج دقیقه‌ی مهمان: با صدا گفته می‌شود (نه وسط تماس) */
    private fun onGuestEvent(ev: GuestPass.Event) {
        if (ev != GuestPass.Event.EXPIRED) return
        scope.launch {
            if (inPhoneCall()) { AudioDiag.log("owner-lock", "guest expiry not spoken (in call)"); return@launch }
            if (speaker.isSpeaking) awaitSpeechEnd(false)
            DastyarApp.app.chat.add("assistant", GuestCommand.TEXT_EXPIRED)
            if (prefs.speakReplies) speaker.speak(GuestCommand.SAY_EXPIRED)
        }
    }
    /** 2.32.47 §146 d: last «صدات رو درست نشناختم…» (any conversation) — at most one per [BystanderQuiet.REPEAT_GAP_MS] */
    @Volatile private var repeatLineAt = 0L
    /** ۲.۲۷: آخرین باری که «صدات رو نشناختم» گفته شد */
    @Volatile private var spkRejectSaidAt = 0L
    @Volatile private var reenrollSaidAt = 0L
    /** ۲.۳۲.۱: آخرین سلام بعد از اسم (برای تنوع و کوتاه کردن صدا زدن‌های پشت‌سرهم) و آخرین بار گفتن «صدات رو دوباره ثبت کن» */
    @Volatile private var lastGreetId = -1
    @Volatile private var lastGreetAt = 0L
    @Volatile private var healthSaidAt = 0L

    /** ۲.۲۸.۱: نمونه‌ی صدا ضعیف است → اعلان «صدات رو دوباره ثبت کن» (صفحه‌ی ثبت صدا)، بی‌وقفه در گفت‌وگو */
    private fun notifyReenroll() {
        val ch = "velora_security"
        val nm = getSystemService(android.app.NotificationManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(android.app.NotificationChannel(ch, "امنیت صدا", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val pi = android.app.PendingIntent.getActivity(this, 7301, android.content.Intent(this, VoiceEnrollActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val n = androidx.core.app.NotificationCompat.Builder(this, ch).setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("صدات رو دوباره ثبت کن")
            .setContentText("نمونه‌ی صدای ثبت‌شده ضعیفه و ولورا صدات رو گاهی نمی‌شناسه. برای دقت بیشتر دوباره ثبتش کن.")
            .setContentIntent(pi).setAutoCancel(true).build()
        try { if (Perms.notif(this)) nm.notify(7301, n) } catch (_: SecurityException) {}
    }
    /** در این نوبت آهنگ/ویدیو واقعاً پخش شد (فقط وقتی isMusicActive تأیید کند): گفت‌وگو بی‌صدا بسته می‌شود. */
    @Volatile var mediaStarted = false
    /** تماس تلفنی شروع شد: میکروفون آزاد شده و گفت‌وگو بی‌صدا بسته می‌شود؛ پاسخ با صدا خوانده نمی‌شود. */
    @Volatile var callPlaced = false
        private set

    /** تماس تلفنی/اینترنتی واقعی (AudioModePolicy: حالت صدایی که ضبط خود ولورا ساخته تماس نیست). */
    fun inPhoneCall(): Boolean = CallMonitor.inCall()

    // ───── تماس
    private val callListener: (Boolean) -> Unit = { inCall -> runOnMain { onPhoneCallChanged(inCall) } }

    private fun onPhoneCallChanged(inCall: Boolean) {
        if (!prefs.callAwareMic) return
        if (inCall) {
            WakeWordService.pause()
            yesNoJob?.cancel()
            if (sessionActive) {
                // میکروفون مال تماس است: گفت‌وگو بی‌صدا بسته شود (بدون صدای پایان روی تماس)
                speaker.log("session: ended quietly (phone call started)")
                quietEnd = true
                endVoiceSession(userStopped = true)
            } else speaker.stop()
        } else if (!sessionActive && !isRunning) {
            WakeWordService.resume(this)
        }
    }

    /** تماسی که ولورا گرفته بود تمام شد: فقط روی صفحه و در گفت‌وگو (بدون صدا) گزارش شود. */
    private fun onTrackedCallEnded(label: String, seconds: Long) {
        val t = CallText.ended(label, seconds)
        DastyarApp.app.chat.add("assistant", t)
        listeners.toList().forEach { it.onReply(t) }
        if (!sessionActive && showOverlay()) overlay.showDone(t, true)
    }

    // ───── قطع حرف دستیار (barge-in)
    @Volatile private var bargePcm: AudioCapture.Result? = null
    @Volatile private var yesNoJob: Job? = null

    /** خروجی صدا الان هدفون/هندزفری است؟ (پژواک صدای دستیار در میکروفون تقریباً صفر) */
    private fun headphonesOut(): Boolean = try {
        val am = getSystemService(android.media.AudioManager::class.java)
        val types = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* TYPE_BLE_HEADSET */, android.media.AudioDeviceInfo.TYPE_HEARING_AID)
        am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    } catch (_: Exception) { false }

    /** متن آخرین جواب (برای بریدن در موقعیت پخش وقتی کاربر وسطش حرف زد) */
    @Volatile private var lastReplyText = ""

    /** ۲.۳۲.۹ §8: آخرین جمله‌ی ولورا اگر سؤال بود (جواب «آره» اقدامش را از همین سؤال می‌گیرد) */
    fun lastQuestion(): String? = lastReplyText.trim().takeIf { it.endsWith("؟") || it.endsWith("?") }

    /**
     * ۲.۳۲.۹ §8: اقدام با متن نهایی جور نبود ⇒ هیچ اجرایی؛ یک سؤال کوتاه. «آره» ⇒ [canonical] (درخواست کاملی که همان اقدام را دارد)
     * از همان مسیر تأیید رونویسی (sttConfirmPending) اجرا می‌شود؛ هر چیز دیگر ⇒ دوباره پرسیده نمی‌شود.
     */
    /** ۲.۳۲.۹ §8: متن کار نیمه‌کاره‌ای که «ادامه بده» به آن برمی‌گردد (یک بار مصرف) */
    @Volatile private var agreementTask: String? = null
    fun takeAgreementTask(): String? { val t = agreementTask; agreementTask = null; return t }

    /** ۲.۳۲.۱۲ §34 (TurnNames): رونویسی‌های دیگرِ همین نوبت (زنده‌ی نهایی، بی‌زمینه) برای اسم مخاطب؛ فقط در RAM، هر نوبت تازه */
    @Volatile var turnAlternates: List<String> = emptyList()
    /** ۲.۳۲.۱۳ §39: حدس‌های Vosk همین صدا (فقط نوبت بیدارباش؛ بی اسم دستیار) — منبع سوم اسم مخاطب */
    @Volatile var turnVoskAlts: List<String> = emptyList()
    @Volatile private var firstVoskNbest: List<String> = emptyList()
    /** ۲.۳۲.۱۳ §42: رونویسی بی‌زمینه‌ی موازی برای دستور تماس/پیام (فقط وقتی اسم رونویسی اجرا به مخاطبی نرسید منتظرش می‌مانیم) */
    @Volatile var turnPlainLater: kotlinx.coroutines.Deferred<String?>? = null
    /** متنی که رونویسی دوم موازی برایش رفت (§61) */
    @Volatile var turnPlainFor: String = ""

    /**
     * ۲.۳۲.۱۴ §61: رونویسی دوم موازی (اگر رفته) را تا [ShortVerify.AWAIT_MS] می‌گیرد و با [ActionSafety.afterVerify] می‌سنجد.
     * ناهم‌خوان ⇒ (متن اجرا با «آره»، سؤال)؛ هم‌خوان یا نرسید ⇒ null (اجرا). یک بار مصرف می‌شود.
     */
    suspend fun plainCheck(text: String): Pair<String, String>? {
        val j = turnPlainLater ?: return null
        turnPlainLater = null
        // رونویسی دوم فقط برای همان جمله‌ای که برایش رفت؛ کهنه (مثلاً نوبت صوتی قبلی بی اقدام و حالا درخواست تایپی) ⇒ دور ریخته
        if (TurnIntent.norm(turnPlainFor) != TurnIntent.norm(text)) {
            j.cancel(); AudioDiag.log("stt", "parallel plain transcript was for another sentence → dropped (§61)"); return null
        }
        val plain = try { withTimeoutOrNull(ShortVerify.AWAIT_MS) { j.await() } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        if (plain.isNullOrBlank()) { AudioDiag.log("stt", "parallel plain transcript did not arrive → run «${TurnText.clip(text)}» (§61)"); return null }
        turnAlternates = (turnAlternates + plain).distinct()
        val after = if (ShortVerify.agree(text, plain)) ActionSafety.After.Run(text) else ActionSafety.afterVerify(text, plain)
        AudioDiag.log("stt", "parallel plain «${TurnText.clip(plain)}» vs «${TurnText.clip(text)}» → ${if (after is ActionSafety.After.Confirm) "ask «${after.question}»" else "run"} (§61)")
        return (after as? ActionSafety.After.Confirm)?.let { it.text to it.question }
    }

    fun askAgreement(question: String, spoken: String, canonical: String) {
        replyCount.incrementAndGet()
        sttConfirmPending = canonical
        onReply(question, spoken)
    }
    @Volatile private var lastInterruption: Pair<String, String>? = null

    private fun canBargeIn(): Boolean {
        if (!sessionActive || callPlaced || mediaStarted || endAfterReply || !speaker.isSpeaking) return false
        if (CallMonitor.inCall()) return false
        return when (prefs.bargeIn) { "on" -> true; "auto" -> headphonesOut(); else -> false }
    }

    // ───── گفت‌وگوی هم‌زمان (۲.۲۴، DuplexPolicy/DuplexMachine)
    private val duplex = DuplexMachine()
    /** ضبط‌های انحصاری (تأیید بله/نه): میکروفون هم‌زمان بسته می‌ماند */
    private val exclusiveCapture = java.util.concurrent.atomic.AtomicInteger()
    /** کاربر وسط کار حرف زد: تا پایان این نوبت، ولورا (روایت/جواب کار قدیمی) با صدا حرف نمی‌زند */
    @Volatile var duplexMuted = false
        private set
    /** ۲.۲۴: درخواست‌هایی که کاربر وسط کار گفت (FIFO؛ اصلاحِ کار جاری جلوی صف) — TaskInterrupt */
    private val turnQueue = RequestQueue<QueuedTurn>()
    /** جواب کار که وقتی کاربر حرف می‌زد آمد (بی‌صدا ماند)؛ اگر کار ادامه پیدا کرد (صف/جواب)، بعد گفته می‌شود */
    @Volatile private var heldReply: String? = null

    private fun duplexOn(): Boolean = DuplexPolicy.enabled(prefs.fullDuplex, prefs.bargeIn, headphonesOut())

    private fun duplexSnapshot(speaking: Boolean, taskActive: Boolean) = DuplexPolicy.Snapshot(
        sessionActive = sessionActive, assistantSpeaking = speaking, taskRunning = taskActive,
        inCall = prefs.callAwareMic && CallMonitor.inCall(), callPlaced = callPlaced,
        exclusiveCapture = exclusiveCapture.get() > 0 || yesNoJob?.isActive == true,
        mediaStarted = mediaStarted,
        otherPlayback = try { MediaFocus.otherAudible(this) } catch (_: Throwable) { false },
        ownPlayerPlaying = LocalPlayer.isPlaying(), ownRefLive = EchoReference.live())

    /** کار را با میکروفون باز اجرا می‌کند. صدای کاربر (نوبت بعد) یا null وقتی کار و جوابش بی‌وقفه تمام شد. */
    private suspend fun runTaskDuplex(text: String, hint: String): AudioCapture.Result? = kotlinx.coroutines.coroutineScope {
        val task = launch { runTask(text, inApp(), hint) }
        val r = try { duplexWatch(task, text) } finally { duplexMuted = false }
        // هرگز لغو پیش‌فرض: صدای کاربری که بدون تصمیم ماند، پشت کار جاری در صف می‌رود
        if (r != null && task.isActive) { turnQueue.add(QueuedTurn(null, r, DuplexNote.queued(text))); task.join(); null }
        else { task.join(); r }
    }

    /**
     * تا وقتی ولورا حرف می‌زند یا [task] در جریان است، میکروفون هم‌زمان باز است (با مکث برای تأییدهای بله/نه و تماس).
     * حرف تأییدشده‌ی کاربر: TTS فوراً قطع، ضبط تا پایان حرف، بعد مسیر (DuplexMachine).
     */
    private suspend fun duplexWatch(task: Job?, request: String = currentRequest): AudioCapture.Result? {
        duplex.reset()
        heldReply = null
        var announced = false
        var idleSince = 0L
        while (sessionActive) {
            val taskActive = task?.isActive == true
            val speaking = speaker.isSpeaking
            duplex.assistantSpeaking(speaking); duplex.taskRunning(taskActive)
            if (!taskActive && !speaking) {
                // جواب کار ممکن است چند صد میلی‌ثانیه بعد از پایان کار شروع شود: کمی صبر تا آن هم با میکروفون باز گفته شود
                if (task == null) return null
                if (idleSince == 0L) idleSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - idleSince > 500) return null
                delay(50); continue
            }
            idleSince = 0L
            if (speaking && speaker.overdue()) { awaitSpeechEnd(); continue }
            if (!DuplexPolicy.shouldListen(duplexSnapshot(speaking, taskActive))) { delay(100); continue }
            if (!announced) { announced = true; AudioDiag.log("duplex", "mic open while ${if (speaking) "speaking" else "working"} (task=$taskActive)") }
            val r = duplexListenOnce(task)
            if (r == null) {
                if (duplex.state == DuplexMachine.State.INTERRUPTED) { AudioDiag.log("duplex", "interrupt capture too short → continuing"); duplexMuted = false }
                duplex.reset(); delay(60); continue
            }
            when (duplex.captured(r.voicedMs, task?.isActive == true)) {
                DuplexMachine.Effect.ROUTE -> {
                    // ۲.۲۷.۱: لاگ ۲.۲۷.۰ (۱۶:۵۹:۴۴، ۱۷:۰۵:۱۵، ۱۷:۱۱:۱۰…): «no vosk words in 3000ms … routed as next turn» وسط آهنگ؛
                    // رونویسیِ آهنگ («God save the Queen») نوبت کاربر شد. بی هیچ کلمه‌ی Vosk روی پخش = موزیک، نه حرف
                    val mediaAudible = LocalPlayer.isPlaying() || try { MediaFocus.otherAudible(this@AgentService) } catch (_: Throwable) { false }
                    if (DuringTaskGate.routeIsNoise(r.voskWords, mediaAudible)) {
                        AudioDiag.log("duplex", "interrupt over playback has no vosk words (${r.voicedMs}ms voiced) → music, not routed")
                        TurnFallback.log(TurnFallback.Drop.NOISE, "music-barge")
                        duplexMuted = false; duplex.reset(); continue
                    }
                    speaker.log("duplex: interrupt routed as next turn (${r.voicedMs}ms voiced)")
                    // ۲.۳۲.۱۵: زمان‌سنج نوبت از همین حرف (app-log-2 خط 137: «end-of-speech→stt 13761ms» از پایان حرفِ نوبت قبل حساب شده بود)
                    StageTiming.app.captureEnded(r.endSilenceMs); StageTiming.app.speech(r.pcm.size / 32L)
                    return r
                }
                DuplexMachine.Effect.DECIDE -> {
                    // ۲.۲۴: ولورا ساکت شد و گوش داد؛ کار جاری کورکورانه لغو نمی‌شود — TaskInterrupt تصمیم می‌گیرد
                    val t = task
                    if (t == null || !t.isActive) { speaker.log("duplex: task ended while user spoke → routed as next turn"); duplexMuted = false; return r }
                    when (decideDuringTask(t, request, r)) {
                        TaskInterrupt.Decision.MODIFY, TaskInterrupt.Decision.CANCEL -> { duplexMuted = false; return null }
                        else -> { duplexMuted = false; duplex.reset(); continue }
                    }
                }
                DuplexMachine.Effect.DROP -> {
                    AudioDiag.log("duplex", "interrupt dropped (only ${r.voicedMs}ms voiced)")
                    duplexMuted = false; duplex.reset(); continue
                }
                else -> return r
            }
        }
        return null
    }

    /**
     * حرف کاربر وسط کار: رونویسی (کار ادامه دارد)، تصمیم TaskInterrupt (پیش‌بررسی گوشی، بعد Gemini؛ خطا → صف) و اجرا.
     * MODIFY/CANCEL کار را فقط در مرز امن (StepGuard: نیمه‌تایپ/نیمه‌لمس رها نمی‌شود) متوقف می‌کنند. null یعنی صدا/نویز (نادیده).
     */
    private suspend fun decideDuringTask(task: Job, request: String, r: AudioCapture.Result): TaskInterrupt.Decision? {
        val tStart = System.currentTimeMillis()
        // ۲.۲۵.۲: بدون هیچ کلمه‌ای از Vosk (وقتی Vosk در دسترس بود) صدای ضبط‌شده نویز/موزیک است، نه حرف کاربر:
        // کار ادامه دارد و هیچ تصمیمی (اصلاح/لغو/صف) گرفته نمی‌شود
        if (DuringTaskGate.isNoise(r.voskWords)) {
            AudioDiag.log("duplex", "during-task capture has no vosk words (${r.voicedMs}ms voiced) → noise, ignored, task continues")
            replayHeldReply()
            return null
        }
        // ۲.۲۷ (#10): حرف وسط کار هم فقط از صاحب گوشی (هم‌زمان با رونویسی)
        // (۲.۳۲.۸: بی ClipAudit مثل قبل — وسط کار فقط VERIFIED اجرا می‌شود و صدای خود ولورا شباهت را فقط کم می‌کند؛ با «آلوده» حساب کردن،
        // «زنگ نزن»ِ صاحب گوشی وسط روایت ولورا نادیده می‌ماند)
        val secD = security.check(scope, r.pcm, false)
        val raw = transcribeDuringTask(r)
        val secC = security.await(secD)
        // ۲.۳۲.۸: قانون پژواک خود ولورا پیش از هر قانون دیگر (همان نقطه‌ی نوبت عادی)
        if (raw != null && r.bargeIn && SelfEcho.isEcho(raw, r.spokenAtBarge, lastReplyText)) {
            AudioDiag.log("duplex", "during-task transcript repeats Velora's own words (${raw.length} chars) → self-echo, ignored, task continues")
            replayHeldReply()
            return null
        }
        // ۲.۳۲: با قفل صدای صاحب گوشی، حرف وسط کار هم فقط از صاحب گوشی (یا مهمان)
        if (security.lockOn()) {
            val d = security.decideTurn(secC, newSession = false, sessionSpeaker = sessionSpeaker, hasSpeech = raw?.isNotBlank() == true, where = "during task", duringTask = true,
                sessionVerified = sessionVerified)
            if (!d.answer) { AudioDiag.log("duplex", "during-task speech ignored by owner-lock (${d.reason}) text=«${TurnText.clip(raw ?: "")}» → task continues"); replayHeldReply(); return null }
        } else secC?.let { c ->
            if (VoiceTrust.drop(c.ev)) {
                AudioDiag.log("duplex", "during-task speech dropped: ${VoiceTrust.dropReason(c.ev)} (${c.ev.describe()}) → task continues")
                replayHeldReply()
                return null
            }
        }
        if (raw == null) {
            // رونویسی نشد: درخواست دور ریخته نمی‌شود؛ صدایش در صف می‌ماند و در نوبت خودش دوباره رونویسی می‌شود
            turnQueue.add(QueuedTurn(null, r, DuplexNote.queued(request)))
            AudioDiag.log("duplex", "during-task speech not transcribed → queued as audio (${turnQueue.size} in queue)")
            replayHeldReply()
            return TaskInterrupt.Decision.ENQUEUE
        }
        val text = if (prefs.wakePhrase.isNotBlank()) WakeMatcher.aliases(prefs.wakePhrase).fold(raw) { t, a -> VoiceText.stripWake(t, a) } else raw
        if (text.isBlank()) { AudioDiag.log("duplex", "during-task speech empty/only name → ignored, task continues"); replayHeldReply(); return null }
        val v = TaskInterrupt.decide(text, request, turnQueue.snapshot().map { it.label() }, recentContext()) { p -> gemini.quickText(p, maxTokens = 200, timeoutMs = TaskInterrupt.LLM_TIMEOUT_MS) }
        val ms = System.currentTimeMillis() - tStart
        speaker.log("duplex: user spoke during task → ${v.decision} (${v.source}, ${ms}ms)")
        AudioDiag.log("duplex", "during-task decision=${v.decision} source=${v.source} ${ms}ms queue=${turnQueue.size} text=«${TurnText.clip(text)}»")
        when (v.decision) {
            TaskInterrupt.Decision.CANCEL -> {
                heldReply = null
                stopTaskSafely(task, "cancel")
                val dropped = if (v.cancelAll) turnQueue.clear() else 0
                // لغو صریح: کار نیمه‌کاره برای «ادامه بدم؟» نگه داشته نمی‌شود
                if (prefs.memoryEnabled) try { DastyarApp.app.memory.dropPending() } catch (_: Exception) {}
                addUser(text)
                duplexMuted = false
                val (t, sp) = DuplexNote.cancelAck(v.cancelAll, dropped)
                onReply(t, sp)
            }
            TaskInterrupt.Decision.MODIFY -> {
                heldReply = null
                stopTaskSafely(task, "modify")
                if (prefs.memoryEnabled) try { DastyarApp.app.memory.dropPending() } catch (_: Exception) {}
                // اصلاح جلوی صف: همان کار با اصلاح، قبل از درخواست‌های بعدی
                turnQueue.addFirst(QueuedTurn(text, note = DuplexNote.modified(request)))
            }
            TaskInterrupt.Decision.ENQUEUE -> {
                AudioDiag.log("duplex", "queued request text=«${TurnText.clip(text)}»")
                turnQueue.add(QueuedTurn(text, note = DuplexNote.queued(request)))
                duplexMuted = false
                val (_, sp) = DuplexNote.enqueueAck(turnQueue.size)
                // ۲.۲۵.۳: جواب نگه‌داشته‌ی کار بعد از همین جمله (speak() تازه جمله‌ی در حال پخش را قطع می‌کرد)
                if (!inPhoneCall()) speaker.speak(sp) { replayHeldReply() } else replayHeldReply()
            }
            TaskInterrupt.Decision.ANSWER -> {
                duplexMuted = false
                if (v.reply.isBlank()) turnQueue.add(QueuedTurn(text, note = DuplexNote.queued(request)))
                else {
                    addUser(text)
                    DastyarApp.app.chat.add("assistant", v.reply)
                    runOnMain { listeners.toList().forEach { it.onReply(v.reply) } }
                }
                // ۲.۲۵.۳: لاگ ۱۵:۰۱:۲۷: «speak: 20 chars» (جواب) و ۵ میلی‌ثانیه بعد «speak: 29 chars» (جواب نگه‌داشته‌ی کار) که جواب را
                // قطع کرد. حالا جواب نگه‌داشته بعد از تمام شدن جواب کاربر گفته می‌شود.
                if (v.reply.isNotBlank() && !inPhoneCall()) speaker.speak(v.reply) { replayHeldReply() } else replayHeldReply()
            }
        }
        return v.decision
    }

    /** جواب کار که وسط حرف کاربر بی‌صدا ماند، حالا که کار ادامه پیدا کرد گفته می‌شود */
    private fun replayHeldReply() {
        val h = heldReply ?: return
        heldReply = null
        if (!inPhoneCall() && prefs.speakReplies) speaker.speak(h)
    }

    /** توقف کار فقط در مرز امن: قدمِ لمس/تایپ در جریان (StepGuard) اول تمام می‌شود، بعد لغو. */
    private suspend fun stopTaskSafely(task: Job, why: String) {
        val t0 = System.currentTimeMillis()
        val midStep = StepGuard.busyNow
        task.cancel()
        val done = withTimeoutOrNull(4000) { task.join() } != null
        AudioDiag.log("duplex", "task stopped for $why at safe boundary (midStep=$midStep, ${System.currentTimeMillis() - t0}ms${if (done) "" else ", still finishing step"})")
    }

    /** رونویسی حرف کاربر وسط کار (کار ادامه دارد): گوشی و Gemini هم‌زمان، اولین جواب معتبر. null یعنی خطا. */
    private suspend fun transcribeDuringTask(r: AudioCapture.Result): String? = try {
        withTimeoutOrNull(8000) {
            kotlinx.coroutines.coroutineScope {
                val cloud = async { try { gemini.transcribe(AudioCapture.wavForStt(r.pcm), null) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }
                val local = if (OnDeviceStt.ready) async { OnDeviceStt.transcribe(this@AgentService, r.pcm, 6000) } else null
                var localRes: Pair<String, Float>? = null
                if (local != null) {
                    val first = kotlinx.coroutines.selects.select<Int> { cloud.onAwait { 0 }; local.onAwait { 1 } }
                    if (first == 1) {
                        localRes = local.await()
                        if (SttPolicy.acceptOnDevice(localRes?.first, localRes?.second ?: -1f)) { cloud.cancel(); return@coroutineScope localRes!!.first.trim() }
                    } else local.cancel()
                }
                cloud.await()?.trim() ?: localRes?.first?.trim()?.takeIf { it.isNotBlank() }
            }
        }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    /** چند نوبت آخر گفت‌وگو برای تصمیم مدل */
    private fun recentContext(): String = try {
        if (!prefs.memoryEnabled) "" else DastyarApp.app.memory.history.turns.toList().takeLast(3)
            .joinToString("\n") { "user: ${it.user.take(100)} / assistant: ${it.assistant.take(100)}" }
    } catch (_: Exception) { "" }

    private suspend fun duplexListenOnce(task: Job?): AudioCapture.Result? {
        val onSpeaker = !headphonesOut()
        val gate = DuplexPolicy.gate(haveRef = speaker.streamsPcm(), onSpeaker = onSpeaker,
            platformAec = android.media.audiofx.AcousticEchoCanceler.isAvailable())
        var snapAt = 0L
        var snapOk = true
        var spokenAt = ""
        var heardAt = -1L
        val cont = {
            val now = System.currentTimeMillis()
            val speaking = speaker.isSpeaking
            val taskActive = task?.isActive == true
            if (now - snapAt > 250) { snapAt = now; snapOk = DuplexPolicy.shouldListen(duplexSnapshot(speaking, taskActive)) }
            // بعد از تأیید حرف کاربر، ضبط تا پایان حرفش ادامه دارد (bargeIn خودش دیگر این را نمی‌پرسد)
            snapOk && (speaking || taskActive) && !speaker.overdue()
        }
        // ۲.۳۲.۱۷ §91 (TtsOverlap): بازه‌هایی که ولورا در طول همین ضبط حرف زد (line 14–20: سؤال وسط ضبطِ حرف کاربر گفته شد)
        val ttsSpans = java.util.Collections.synchronizedList(ArrayList<LongArray>())
        val ttsSampler = scope.launch(Dispatchers.Default) {
            var cur: LongArray? = null
            while (kotlinx.coroutines.currentCoroutineContext()[Job]?.isActive != false) {
                val sp = speaker.isSpeaking; val now = System.currentTimeMillis()
                if (sp && cur == null) { cur = longArrayOf(now, 0L); ttsSpans.add(cur) } else if (!sp && cur != null) { cur[1] = now; cur = null }
                delay(20)
            }
        }
        return try {
            AudioCapture.bargeIn(
                stillSpeaking = cont,
                onBargeIn = {
                    val now = System.currentTimeMillis()
                    val wasSpeaking = speaker.isSpeaking
                    if (wasSpeaking) { spokenAt = speaker.currentText; heardAt = try { speaker.heardMs() } catch (_: Exception) { -1L } }
                    val replyText = lastReplyText
                    val frac = if (wasSpeaking) try { speaker.spokenFraction() } catch (_: Exception) { 1.0 } else 1.0
                    var stopped = false
                    when (duplex.confirmed(now, wasSpeaking)) {
                        DuplexMachine.Effect.STOP_TTS -> {
                            lastInterruption = Interruption.split(replyText, frac)
                            runOnMain { speaker.stop() }
                            stopped = true
                        }
                        else -> {}
                    }
                    // تا پایان این نوبت روایت و جواب کار قدیمی با صدا گفته نمی‌شود
                    duplexMuted = true
                    runOnMain { setVoice("listening", "دارم گوش می‌دم…") }
                    // ۲.۳۲.۸: لاگ فقط آن‌چه واقعاً شد (تا ۲.۳۲.۷ «voice stopped» حتی وقتی STOP_TTS برنگشته بود)
                    speaker.log("duplex: user speech confirmed (windowed VAD) → ${if (stopped) "voice stopped at ${(frac * 100).toInt()}%" else if (wasSpeaking) "voice NOT stopped (state ${duplex.state})" else "listening during task"}" +
                        " cut=${duplex.cutLatencyMs()}ms")
                },
                onOnset = { if (duplex.onset(System.currentTimeMillis(), speaker.isSpeaking) == DuplexMachine.Effect.DUCK) runOnMain { speaker.duck(true) } },
                onCancel = { if (duplex.cancelOnset() == DuplexMachine.Effect.UNDUCK) runOnMain { speaker.duck(false) } },
                playbackRef = { BargeRef.combine(OutputLevel.refRms(), EchoReference.levelNow()) },
                needAec = onSpeaker && speaker.isSpeaking,
                gate = gate,
                onSpeaker = onSpeaker,
                haveRef = speaker.streamsPcm(),
                onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } }
            )?.also { r ->
                r.spokenAtBarge = spokenAt; r.heardMsAtBarge = heardAt
                val until = TtsOverlap.cleanFromMs(r.pcm.size / 32L, System.currentTimeMillis(), synchronized(ttsSpans) { ttsSpans.map { it[0] to it[1] } })
                if (until > 0L) {
                    r.ownSpeechUntilMs = until
                    AudioDiag.log("duplex", "Velora spoke during this capture until ${until}ms of ${r.pcm.size / 32}ms → voice check only after it (§91)")
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { AudioDiag.log("duplex", "capture error: ${e.message?.take(80)}"); delay(300); null }
        finally { ttsSampler.cancel() }
    }

    private suspend fun awaitReplyOrBargeIn(): AudioCapture.Result? {
        delay(200)
        if (!speaker.isSpeaking) return null
        val onSpeaker = !headphonesOut()
        val replyText = lastReplyText
        val spokenNow = speaker.currentText
        var heardAt = -1L
        val r = try {
            AudioCapture.bargeIn(
                stillSpeaking = { speaker.isSpeaking && sessionActive && !speaker.overdue() },
                onBargeIn = {
                    // قبل از قطع، معلوم شود چه مقدار از جواب واقعاً پخش شد (برای ادامه‌ی منسجم حرف)
                    val frac = try { speaker.spokenFraction() } catch (_: Exception) { 1.0 }
                    heardAt = try { speaker.heardMs() } catch (_: Exception) { -1L }
                    lastInterruption = Interruption.split(replyText, frac)
                    runOnMain { speaker.stop(); setVoice("listening", "دارم گوش می‌دم…") }
                    speaker.log("barge-in: user speech confirmed, voice stopped at ${(frac * 100).toInt()}%")
                },
                onOnset = { runOnMain { speaker.duck(true) } },
                onCancel = { runOnMain { speaker.duck(false) } },
                playbackRef = { BargeRef.combine(OutputLevel.refRms(), EchoReference.levelNow()) },
                needAec = onSpeaker,
                onLevel = { lv -> runOnMain { overlay.setLevel(lv); listeners.toList().forEach { it.onLevel(lv) } } }
            )?.also { it.spokenAtBarge = spokenNow; it.heardMsAtBarge = heardAt }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        return r
    }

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
        speaker.log("wake: resume deferred (in call)")
        // با آگاهی از تماس، CallMonitor بعد از پایان تماس خودش بیدارباش را برمی‌گرداند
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
    private fun takeFocus() {
        // اگر موزیک پخش می‌شود (یا از لحظه‌ی بیدار شدن آرام شده)، فقط «آرام» بماند (duck)، نه مکث؛
        // تا «بعدی/قطع کن» روی همان پخش کار کند و بعد از گفت‌وگو آهنگ خودبه‌خود با صدای کامل ادامه پیدا کند
        if (MediaFocus.held || LocalPlayer.heldForListening || MediaFocus.playbackActive(this)) { speaker.log("session: focus ${MediaFocus.hold(this)}"); return }
        try { if (!hasFocus) hasFocus = getSystemService(android.media.AudioManager::class.java).requestAudioFocus(focusReq) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED } catch (_: Exception) {}
    }
    private fun releaseFocus() {
        MediaFocus.release(this)
        try { if (hasFocus) getSystemService(android.media.AudioManager::class.java).abandonAudioFocusRequest(focusReq) } catch (_: Exception) {}; hasFocus = false
    }

    /**
     * فرمان پخش محلی (MediaCommands): بدون Gemini، با پخش‌کننده‌ی داخلی یا کلید رسانه (dispatchMediaKeyEvent به نشست فعال).
     * true یعنی اجرا شد.
     */
    /**
     * [offlineText] (۲.۳۲.۹ §7): متن آفلاین Vosk (هنوز رونویسی ابری نیست) — فقط فرمان کوتاه پخش (هرگز اسم آهنگ از متن آفلاین)،
     * و همان متن پیش از اجرا روی صفحه نشان داده می‌شود (آنچه اجرا می‌شود همان است که دیده می‌شود).
     */
    private suspend fun tryLocalMedia(text: String, offlineText: Boolean = false): Boolean {
        val music = MediaFocus.held || MediaFocus.musicActive(this) || LocalPlayer.isPlaying()
        val since = if (MediaFocus.lastMediaSeenAt == 0L) -1L else System.currentTimeMillis() - MediaFocus.lastMediaSeenAt
        val cmd = MediaCommands.parse(text) ?: return if (offlineText) false else tryLocalSong(text, music, since)
        if (offlineText) { AudioDiag.log("turn", "offline (vosk) media command «${TurnText.clip(text)}» → ${cmd.action}; shown before acting"); runOnMain { listeners.toList().forEach { it.onPartialTranscript(text) } } }
        if (!MediaCommands.shouldHandleLocally(cmd, music, since, runner.hasPendingQuestion)) return false
        // بعدی/قبلی/پخش: اول صدا برگردد؛ مکث: اول مکث بعد برگرداندن؛ صدا: آرام بماند (ListenHold)
        val order = MediaFocus.orderFor(cmd)
        if (order == ListenHold.Order.RELEASE_FIRST) releaseFocus()
        val res = try { actions.music.control(cmd.action) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
        if (order == ListenHold.Order.RELEASE_AFTER) releaseFocus()
        val ok = !res.startsWith("خطا") && !res.startsWith("NOT_PLAYING")
        val label = if (ok) cmd.label else "نشد: ${cmd.label.substringBefore(' ')}"
        speaker.log("local media: ${cmd.action} → ${res.take(60)}")
        AudioDiag.log("action", "local media ${cmd.action} from «${TurnText.clip(text)}» → ${TurnText.clip(res, 60)}")
        addUser(text)
        DastyarApp.app.chat.add("assistant", label)
        if (prefs.memoryEnabled) try {
            val m = DastyarApp.app.memory
            m.beginTurn(text); m.onTool("media_control", org.json.JSONObject().put("action", cmd.action), res); m.endTurn(label, success = ok)
        } catch (_: Exception) {}
        runOnMain {
            listeners.toList().forEach { it.onReply(label) }
            if (showOverlay()) overlay.showDone(label, ok) else overlay.hideAfter(0)
        }
        return true
    }
    /**
     * «آهنگ فلان رو بذار» وسط پخش: بدون مدل، مستقیم با MusicActions (اپ پخش فعلی اگر آنلاین است، وگرنه آهنگ‌های گوشی).
     * اگر پخش تأیید نشد false (درخواست مثل قبل به مدل می‌رود تا بپرسد/راه دیگری برود).
     */
    private suspend fun tryLocalSong(text: String, music: Boolean, since: Long): Boolean {
        val q = MediaCommands.parseSong(text) ?: return false
        if (!MediaCommands.shouldPlaySongLocally(music, since, runner.hasPendingQuestion)) return false
        val pkg = BackgroundMedia.controllerPkg?.takeIf { MediaFocus.lastOwnerLocal == false && MusicIntent.isStreaming(it) && apps.installed(it) }
        // آهنگ تازه: آهنگِ مکث‌شده‌ی قبلی لحظه‌ای ادامه پیدا نکند
        LocalPlayer.cancelHold()
        releaseFocus()
        currentRequest = text
        val res = try { actions.music.play(q, pkg?.let { apps.label(it) } ?: "", "music", text) } catch (e: CancellationException) { throw e } catch (e: Exception) { "خطا: ${e.message}" }
        speaker.log("local song: «$q» via ${pkg ?: "auto"} → ${res.take(60)}")
        if (!res.startsWith(FinishGate.VERIFIED)) { mediaStarted = false; return false }
        mediaStarted = false
        val label = "پخش «$q»"
        addUser(text)
        DastyarApp.app.chat.add("assistant", label)
        runOnMain {
            listeners.toList().forEach { it.onReply(label) }
            if (showOverlay()) overlay.showDone(label, true) else overlay.hideAfter(0)
        }
        return true
    }

    /** مدل تشخیص داد کاربر خداحافظی کرده: بعد از گفتن جواب، گفت‌وگو بسته می‌شود */
    fun requestSessionEnd() { if (sessionActive) endAfterReply = true }

    /** ۲.۳۲.۹: آخرین تأیید صوتی به‌خاطر نامطمئن بودن صدا به نتیجه نرسید (نه «نشنیدن») — جمله‌ی پایان درست انتخاب شود */
    @Volatile var confirmVoiceUnsure = false

    /** گوش دادن به جواب تأیید، مثل یک گفت‌وگوی معمولی. null یعنی جوابی شنیده نشد. */
    fun listenYesNo(question: String, ownerOnly: Boolean = false, onAnswer: (Boolean?) -> Unit): Job = scope.launch {
        // وسط تماس با صدا گوش نمی‌دهیم؛ دکمه‌های تأیید روی صفحه می‌مانند
        if (prefs.callAwareMic && CallMonitor.inCall()) { AudioDiag.log("confirm", "voice skipped: in call (${CallMonitor.line})"); onAnswer(null); return@launch }
        yesNoJob = coroutineContext[Job]
        // میکروفون گفت‌وگوی هم‌زمان برای این تأیید بسته می‌شود
        exclusiveCapture.incrementAndGet()
        coroutineContext[Job]?.invokeOnCompletion { exclusiveCapture.decrementAndGet() }
        WakeWordService.pause()
        // آهنگی که هم‌زمان پخش می‌شود (پخش‌کننده‌ی ولورا یا اپ دیگر) برای شنیدن «آره/نه» مکث شود؛ داخل گفت‌وگو نگه‌داشتنِ خود گفت‌وگو هست
        // ۲.۲۷.۱: آهنگ خود ولورا وسط گفت‌وگو هم برای «بله/نه» مکث می‌کند. لاگ ۲.۲۷.۰ (۱۷:۱۰:۰۱ و ۱۷:۱۰:۱۸): تأیید روی آهنگ پخش‌شونده
        // ۶٫۹ و ۸ ثانیه ضبط شد («level drop over playback»)، متن آهنگ «نه» حساب شد و بار دوم رونویسی خالی بود.
        val heldHere = !MediaFocus.held && (LocalPlayer.isPlaying() || (!sessionActive && MediaFocus.playbackActive(this@AgentService)))
        if (heldHere) AudioDiag.log("confirm", "hold playback: ${MediaFocus.hold(this@AgentService)}")
        coroutineContext[Job]?.invokeOnCompletion {
            // ۲.۲۴: فوکوسی که ضبط خودش پیش از گوش دادن گرفت (prepareCapture) هم رها شود
            if (heldHere || MediaFocus.held) runOnMain { if (!sessionActive || heldHere) MediaFocus.release(this@AgentService) }
            if (!sessionActive) WakeWordService.resume(this@AgentService)
        }
        var answered = false
        var micRetries = 0
        var startedHold = false
        coroutineContext[Job]?.invokeOnCompletion {
            // میکروفونی که فقط برای همین تأیید نگه داشته شد (بیرون از گفت‌وگو و وقتی runTask خودش نگهش نداشته) رها شود
            if (startedHold && WakeWordService.isRunning) runOnMain { if (!sessionActive) MicHoldService.stop(this@AgentService) }
        }
        try {
            // حداکثر یک بار دوباره پرسیدن (کوتاه: «آره یا نه؟»، نه کل سؤال)؛ دکمه‌ها از اول روی صفحه‌اند
            // ۲.۳۲.۱۵ §66 (ConfirmListen): بعد از تنها سؤال هیچ جمله‌ی دیگری گفته نمی‌شود؛ تا ۳۰ ثانیه (حداکثر ۴ ضبط) بی‌صدا گوش داده می‌شود (diag 195–229)
            var attempt = 0
            confirmVoiceUnsure = false
            val listenT0 = System.currentTimeMillis()
            while (ConfirmListen.next(System.currentTimeMillis() - listenT0, attempt) == ConfirmListen.Next.LISTEN) {
                awaitSpeechEnd()
                // ۲.۳۲.۹: بی ۲۵۰ میلی‌ثانیه مکث (لاگ ۲.۳۲.۸ ۲۱:۱۵:۵۲: «آره»ی پشت‌سرهم صاحب گوشی؛ تلاش اول ۹ ثانیه هیچ گفتاری نگرفت)
                delay(60)
                AudioDiag.log("confirm", "listening for yes/no (attempt ${attempt + 1})")
                val r = try {
                    AudioCapture.record(waitForSpeechMs = ConfirmListen.waitMs(System.currentTimeMillis() - listenT0), endSilenceMs = 1000, onLevel = { lv -> runOnMain { overlay.setLevel(lv) } })
                } catch (e: CancellationException) { throw e } catch (e: AudioCapture.MicSilencedException) {
                    // میکروفون در پس‌زمینه بی‌صدا شده (ولورا وسط کار در اپ دیگری است): مثل نوبت گفت‌وگو دوباره نگهش دار و باز گوش بده
                    if (micRetries < ConfirmAsk.MIC_RETRIES && !inPhoneCall()) {
                        micRetries++
                        AudioDiag.log("confirm", "mic silenced → re-holding mic and listening again")
                        startMicHold(); startedHold = true; delay(1200); continue
                    }
                    AudioDiag.log("confirm", "mic silenced; giving up on voice"); null
                } catch (e: Exception) { AudioDiag.log("confirm", "capture error: ${e.message?.take(80)}"); null }
                // ۲.۳۲.۹: هر ضبط جواب در گزارش کوتاه (لاگ ۲.۳۲.۸ فقط «capture:» داشت و معلوم نبود جواب گرفته شد یا نه)
                speaker.log("confirm: attempt ${attempt + 1} ${if (r == null) "nothing captured" else "captured ${r.pcm.size / 32}ms voiced=${r.voicedMs}ms snr=${"%.1f".format(java.util.Locale.US, r.snr)} ownAudio=${r.ownAudioMs}ms"}")
                if (r == null) { attempt++; continue }
                // ۲.۳۲.۹ §11 (ConfirmGate): در کاری که صاحب گوشیِ تأییدشده شروع کرد، جواب پذیرفته است مگر آشکارا صدای دیگر باشد؛ نامطمئن ⇒ یک بار «آره یا نه؟»
                if (security.lockOn()) {
                    val (gd, why) = withContext(Dispatchers.Default) { security.confirmDecision(r.pcm, ownerOnly, confirmSessionVerified(), contaminated = r.ownAudioMs > 0 || r.bargeIn) }
                    speaker.log("confirm: voice ${gd.name} ($why)")
                    when (gd) {
                        ConfirmGate.D.ACCEPT -> {}
                        ConfirmGate.D.IGNORE -> { confirmVoiceUnsure = true; attempt++; continue }
                        ConfirmGate.D.ASK_AGAIN -> {
                            confirmVoiceUnsure = true
                            AudioDiag.log("confirm", "voice unsure → listening again silently (no second question, §66)")
                            attempt++; continue
                        }
                    }
                }
                val stt = answerText(r.pcm)
                AudioDiag.stt(stt.path, stt.text.length, r.pcm.size / 32L, stt.error?.message, stt.text)
                stt.error?.let { Reporter.nonFatal("stt.confirm", it) }
                val t = stt.text
                if (t.isBlank()) { attempt++; continue }
                runOnMain { setVoice("thinking", t) }
                // ۲.۲۵.۱: اول محلی (متن Gemini، بعد متن روی گوشی)، Gemini فقط برای جواب‌های واقعاً آزاد
                val local = ConfirmLocal.verdict(t, stt.alt)
                val src: String
                val verdict = if (local != null) { src = local.source; local.verdict }
                    else if (ConfirmLocal.skipModel(t)) { src = "local:short-question"; "unclear" }
                    else { src = "gemini"; try { gemini.classifyYesNo(question, t) } catch (e: CancellationException) { throw e } catch (_: Exception) { "unclear" } }
                AudioDiag.log("confirm", "verdict=$verdict by $src (${t.length} chars via ${stt.path})" +
                    (if (verdict != "yes" && verdict != "no") " ${ConfirmLocal.describe(t)}${if (stt.alt.isNotBlank()) " alt=«${stt.alt}»" else ""}" else ""))
                when (verdict) {
                    "yes" -> { answered = true; onAnswer(true); return@launch }
                    "no" -> { answered = true; onAnswer(false); return@launch }
                    else -> AudioDiag.log("confirm", "unclear → listening again silently (no second question, §66)")
                }
                attempt++
            }
        } finally {
            if (!answered) onAnswer(null)
        }
    }

    /**
     * ۲.۳۲.۱۰: یک سؤال کوتاه و یک جواب (سیم تماس، نوبت دوم کار حساس). مثل listenYesNo میکروفون را جدا می‌گیرد؛ null = جوابی نیامد.
     * [pcmOut]: صدای جواب (فقط در حافظه، برای امتیاز صدا؛ هرگز ذخیره نمی‌شود).
     * بازبینی (d): وسط کار روی اپ دیگر («این چتو بخون» ⇒ read_page) میکروفون پس‌زمینه ممکن است بی‌صدا شود و آهنگ خود ولورا ممکن است
     * پخش شود: مثل listenYesNo یک بار نگه داشتن میکروفون و دوباره گوش دادن، و مکث آهنگ برای همین یک جواب.
     */
    /**
     * ۲.۳۲.۱۳ §41 (OneAnswer): همان [askOnce] ولی همه‌ی رونویسی‌های همان جواب (ابری، روی گوشی، Vosk آفلاین) به ترتیب اولویت؛ خالی = جوابی نیامد.
     * لاگ ۲.۳۲.۱۲ خط ۳۸–۴۷: جواب اول سیم نامفهوم ⇒ سؤال دوم.
     */
    suspend fun askOnceAll(question: String, spoken: String): List<String> {
        var pcm: ByteArray? = null
        var alt = ""
        val main = askOnce(question, spoken, pcmOut = { pcm = it }, altOut = { alt = it }) ?: return emptyList()
        val vosk = pcm?.let { p -> withContext(Dispatchers.Default) { try { VoskTap.open()?.let { t -> t.feed(p); t.close() } } catch (_: Throwable) { null } } }.orEmpty()
        return listOf(main, alt, vosk).map { it.trim() }.filter { it.isNotBlank() }.distinct().also {
            if (it.size > 1) AudioDiag.log("ask", "answer readings: ${it.size} (cloud + ${if (alt.isNotBlank()) "on-device " else ""}${if (vosk.isNotBlank()) "vosk" else ""})")
        }
    }

    suspend fun askOnce(question: String, spoken: String, pcmOut: ((ByteArray) -> Unit)? = null, altOut: ((String) -> Unit)? = null): String? {
        if (prefs.callAwareMic && CallMonitor.inCall()) return null
        exclusiveCapture.incrementAndGet()
        WakeWordService.pause()
        val heldHere = !MediaFocus.held && LocalPlayer.isPlaying()
        if (heldHere) AudioDiag.log("ask", "hold own playback: ${MediaFocus.hold(this)}")
        var startedHold = false
        try {
            runOnMain { setVoice("listening", question) }
            speaker.speak(spoken)
            awaitSpeechEnd()
            delay(60)
            var r: AudioCapture.Result? = null
            for (attempt in 0..1) {
                AudioDiag.log("ask", "listening for one answer: «${TurnText.clip(question)}»${if (attempt > 0) " (mic re-held)" else ""}")
                r = try { AudioCapture.record(waitForSpeechMs = 8000, endSilenceMs = 900, onLevel = { lv -> runOnMain { overlay.setLevel(lv) } }) }
                    catch (e: CancellationException) { throw e }
                    catch (e: AudioCapture.MicSilencedException) {
                        if (attempt == 0 && !inPhoneCall()) { AudioDiag.log("ask", "mic silenced → re-holding mic and listening again"); startMicHold(); startedHold = true; delay(1200); continue }
                        AudioDiag.log("ask", "mic silenced again; no answer"); null
                    }
                    catch (e: Exception) { AudioDiag.log("ask", "capture error: ${e.message?.take(60)}"); null }
                break
            }
            val rr = r
            speaker.log("ask: ${if (rr == null) "nothing captured" else "captured ${rr.pcm.size / 32}ms voiced=${rr.voicedMs}ms ownAudio=${rr.ownAudioMs}ms"}")
            if (rr == null) return null
            pcmOut?.invoke(rr.pcm)
            val stt = answerText(rr.pcm)
            AudioDiag.stt(stt.path, stt.text.length, rr.pcm.size / 32L, stt.error?.message, stt.text)
            stt.error?.let { Reporter.nonFatal("stt.ask", it) }
            speaker.log("ask: answer ${stt.text.length} chars")
            if (stt.alt.isNotBlank()) altOut?.invoke(stt.alt)
            return stt.text.trim().ifBlank { null }
        } finally {
            exclusiveCapture.decrementAndGet()
            if (heldHere) runOnMain { if (!sessionActive || heldHere) MediaFocus.release(this@AgentService) }
            if (startedHold && WakeWordService.isRunning) runOnMain { if (!sessionActive) MicHoldService.stop(this@AgentService) }
            if (!sessionActive && !taskRunning) WakeWordService.resume(this)
        }
    }

    /** ۲.۳۲.۱۰ §16: نتیجه‌ی نوبت دوم کار حساس (بردار فقط در حافظه) */
    class SecondUtterance(val score: Double, val vector: FloatArray?, val cancelled: Boolean)

    /** ۲.۳۲.۱۰ §16: یک بار کوتاه «یه بار دیگه بگو» + امتیاز و بردار صدای همان جواب؛ «نه/ولش کن» ⇒ لغو */
    suspend fun secondUtterance(): SecondUtterance? {
        var pcm: ByteArray? = null
        val text = askOnce(OwnerGate.SECOND_ASK_TEXT, OwnerGate.SECOND_ASK_SPOKEN, pcmOut = { pcm = it })
        val p = pcm ?: return null
        val cancelled = text != null && CancelRule.decide(text, pendingQuestion = true) == CancelRule.Kind.CANCEL
        val (score, vec) = withContext(Dispatchers.Default) { security.scoreVec(p) }
        return SecondUtterance(score, vec, cancelled)
    }

    /**
     * رونویسی جواب تأیید: مثل نوبت گفت‌وگو هم Gemini و هم تشخیص روی گوشی (هر کدام زودتر و قابل‌قبول). قبلاً فقط Gemini بود و
     * هر خطا/جواب خالی بی‌صدا «نشنیدم» می‌شد؛ «آره»ی تک‌کلمه‌ای روی گوشی هم پذیرفته می‌شود چون جواب بله/نه روشن است.
     */
    private suspend fun answerText(pcm: ByteArray): SttOutcome = kotlinx.coroutines.coroutineScope {
        val cloud = async { try { Result.success(gemini.transcribe(AudioCapture.wavForStt(pcm))) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) } }
        val local = if (OnDeviceStt.ready) async {
            try { OnDeviceStt.transcribe(this@AgentService, pcm, 6000) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        } else null
        var localText = ""
        if (local != null) {
            val first = kotlinx.coroutines.selects.select<Int> { cloud.onAwait { 0 }; local.onAwait { 1 } }
            if (first == 1) {
                localText = local.await()?.first?.trim().orEmpty()
                if (ConfirmAsk.acceptLocal(localText)) { cloud.cancel(); return@coroutineScope SttOutcome(localText, "on-device", null) }
            }
        }
        val c = cloud.await()
        val ct = c.getOrNull()?.trim().orEmpty()
        if (ct.isNotBlank()) {
            // ۲.۲۵.۱: جواب Gemini محلی فهمیده نمی‌شود؟ متن روی گوشی (حداکثر ۶۰۰ میلی‌ثانیه) جایگزین تصمیم محلی
            if (localText.isBlank() && local != null && VoiceText.yesNoVerdict(ct) == null)
                localText = withTimeoutOrNull(600) { local.await() }?.first?.trim().orEmpty()
            local?.cancel()
            return@coroutineScope SttOutcome(ct, gemini.lastSttPath.ifBlank { "gemini" }, null, localText)
        }
        if (localText.isBlank() && local != null) localText = local.await()?.first?.trim().orEmpty()
        if (localText.isNotBlank()) return@coroutineScope SttOutcome(localText, "on-device (gemini ${if (c.isFailure) "failed" else "empty"})", null)
        SttOutcome("", "gemini", c.exceptionOrNull() as? Exception)
    }

    @Volatile private var firstHeardOnlyName = false

    /**
     * به‌جای سکوت، یک جمله‌ی کوتاه هم روی صفحه/گوی و هم با صدا (اگر «خواندن جواب‌ها» روشن است و وسط تماس نیستیم).
     * دلیل فقط در نسخه‌ی debug ثبت می‌شود.
     */
    private suspend fun sayFallback(text0: String, spoken0: String, reason: TurnFallback.Drop) {
        TurnFallback.log(reason)
        // ۲.۳۲.۷: قانون جمله‌های خود ولورا (SelfLine) — فقط خط اول متن (جزئیات خطا در خط دوم فقط نمایش است)
        val purpose = if (reason == TurnFallback.Drop.NAME_ONLY && text0 == Continuity.OFFER_SHOWN) SelfLine.Purpose.CONFIRM else SelfLine.Purpose.FALLBACK
        val (first, spoken) = SelfLine.vet(text0.substringBefore('\n'), spoken0, purpose) ?: (text0 to spoken0)
        val text = if (first == text0.substringBefore('\n')) text0 else first
        runOnMain {
            if (showOverlay()) overlay.showSpeaking(text)
            listeners.toList().forEach { it.onVoiceState("speaking", text) }
        }
        if (prefs.speakReplies && !inPhoneCall()) {
            sessionSpoke = true
            // ۲.۳۲.۸: جمله‌ی ثابتِ ذخیره‌شده (مثل «صدات رو درست نشناختم…») محلی و فوری، بی اتصال Live (لاگ ۲.۳۲.۷: ~۰٫۶۵ ثانیه تا اولین صدا)
            if (speaker.quickCached(spoken)) speaker.speakQuick(spoken) else speaker.speak(spoken)
            delay(50)
            awaitSpeechEnd(notice = false)
        } else delay(1200)
    }

    /**
     * صبر تا پایان حرف دستیار، با سقف (SpeakWatchdog). اگر پخش گیر کند (TurnRearm.kt) و بیش از حد طول بکشد، صدا قطع، موتور گیرکرده کنار گذاشته، یک جمله‌ی کوتاه گفته و میکروفون دوباره باز می‌شود.
     */
    private suspend fun awaitSpeechEnd(notice: Boolean = true) {
        while (speaker.isSpeaking) {
            if (speaker.overdue()) {
                TurnFallback.log(TurnFallback.Drop.PLAYBACK_STALL)
                speaker.recoverStall()
                if (notice && sessionActive && prefs.speakReplies && !inPhoneCall()) {
                    runOnMain {
                        if (showOverlay()) overlay.showSpeaking(TurnFallback.STALL)
                        listeners.toList().forEach { it.onVoiceState("speaking", TurnFallback.STALL) }
                    }
                    speaker.speak(TurnFallback.STALL_SPOKEN)
                    val t0 = System.currentTimeMillis()
                    delay(50)
                    while (speaker.isSpeaking && System.currentTimeMillis() - t0 < 12_000) delay(100)
                    if (speaker.isSpeaking) speaker.stop()
                }
                return
            }
            delay(100)
        }
    }
    @Volatile private var keepPendingOnce = false
    /** ۲.۲۹.۳: نتیجه‌ی رونویسی با زمینه‌ی همین نوبت و متنی که منتظر «بله» است */
    @Volatile private var sttCtx: SttContext.Result? = null
    @Volatile private var sttConfirmPending: String? = null

    /** واژه‌نامه‌ی کوتاه (کش ۵ دقیقه): اسم‌های یادگرفته، مخاطب‌های ستاره‌دار/اول، اپ‌ها، آهنگ‌های اخیر */
    @Volatile private var vocabCache: Pair<Long, List<String>>? = null
    private val vocabLock = Any()
    /** ۲.۳۲.۱۶ §84: گرم‌کردن موازی (VocabWarm) و رونویسی هم‌زمان دوبار پرس‌وجو نمی‌کنند؛ دومی منتظر اولی می‌ماند و از کش می‌خواند */
    private fun sttVocabulary(): List<String> = synchronized(vocabLock) { sttVocabulary0() }
    private fun sttVocabulary0(): List<String> {
        val now = System.currentTimeMillis()
        vocabCache?.let { if (now - it.first < 5 * 60_000L) return it.second }
        val aliases = try { ContactAliases.decode(prefs.contactAliases).flatMap { listOf(it.label, it.key) } } catch (_: Throwable) { emptyList() }
        val contacts = try { if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            contentResolver.query(android.provider.ContactsContract.Contacts.CONTENT_URI, arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME), null, null,
                "${android.provider.ContactsContract.Contacts.STARRED} DESC, ${android.provider.ContactsContract.Contacts.LAST_TIME_CONTACTED} DESC")?.use { c ->
                val l = ArrayList<String>(); while (c.moveToNext() && l.size < 45) c.getString(0)?.let { l.add(it) }; l } ?: emptyList() else emptyList() } catch (_: Throwable) { emptyList() }
        val appNames = try { apps.apps().flatMap { it.labels.take(1) }.take(30) } catch (_: Throwable) { emptyList() }
        val songs = try { listOfNotNull(LocalPlayer.title.takeIf { it.isNotBlank() }) + LocalPlayer.recentTitles(15) } catch (_: Throwable) { emptyList() }
        val v = SttContext.vocabulary(listOfNotNull(prefs.wakePhrase.ifBlank { null }), aliases, contacts, appNames, songs)
        vocabCache = now to v
        return v
    }

    private suspend fun sttInContext(pcm: ByteArray, wake: String?, pendingQuestion: String?, contaminated: Boolean = false, otherVoices: Boolean = false): String {
        val turns0 = try { DastyarApp.app.chat.messages.takeLast(SttContext.MAX_TURNS).map { SttContext.Turn(if (it.role == "user") "user" else "assistant", it.text) } } catch (_: Throwable) { emptyList() }
        // واژه‌نامه (مخاطب‌ها، اپ‌ها) با پرس‌وجوی ContentResolver/PackageManager: بیرون از رشته‌ی اصلی
        val vocab0 = kotlinx.coroutines.withContext(Dispatchers.IO) { sttVocabulary() }
        // ۲.۳۲.۶ (#۲): صدای آلوده (حرف روی صدای خود ولورا/آهنگش): بی آهنگ‌های اخیر و بی نوبت‌های قبلی (لاگ ۱۷:۱۹:۵۶ «آهنگ بذارم»)
        val songs = try { listOfNotNull(LocalPlayer.title.takeIf { it.isNotBlank() }) + LocalPlayer.recentTitles(15) } catch (_: Throwable) { emptyList() }
        val (turns, vocab) = ActionSafety.contextFor(contaminated, turns0, vocab0, songs, otherVoices)
        if (!contaminated && otherVoices && turns0.isNotEmpty()) AudioDiag.log("stt", "other voices in the clip (§109 cut) → context without previous turns (§113, turns ${turns0.size}→0)")
        if (contaminated) AudioDiag.log("stt", "contaminated clip → context without recent songs/turns (vocab ${vocab0.size}→${vocab.size}, turns ${turns0.size}→0)")
        val req = SttContext.Request(turns, if (contaminated) null else pendingQuestion, vocab, wake, otherVoices = otherVoices)
        if (otherVoices) AudioDiag.log("stt", "other voices in the clip (§109 cut) → STT prompt: main speaker only (§124)")
        lastVocab = req.vocabulary
        val r = (gemini as ContextTranscriber).transcribeInContext(AudioCapture.wavForStt(pcm), req)
        sttCtx = r
        AudioDiag.log("stt", "context: confidence=${"%.2f".format(r.confidence)} uncertain=${r.uncertain.joinToString { "${it.heard}→${it.guess}(${"%.2f".format(it.p)})" }} structured=${r.structured} vocab=${req.vocabulary.size} turns=${turns.size}")
        return r.text
    }
    // ───── ۲.۳۰: متن زنده‌ی زیر اُرب (فقط نمایش؛ LiveTranscript.kt)
    @Volatile private var lastVocab: List<String> = emptyList()
    private val liveTranscriber: LiveTranscriber by lazy { GeminiLiveTranscriber(prefs) { speaker.log(it) } }
    @Volatile private var liveSession: LiveTranscriber.Session? = null

    private fun liveTranscriptBegin() {
        liveTranscriptEnd()
        liveTurnSession = null
        OwnerTrackFeed.reset()
        if (!prefs.naturalTalk) return
        // 2.32.39 §129: the subtitle (and every reader of the live text) gets only the words the §109 owner track keeps as the owner's
        var gated: OwnerGatedSession? = null
        val raw = try { liveTranscriber.open((listOf(prefs.wakePhrase) + lastVocab).filter { it.isNotBlank() }.distinct()) { _ ->
            val t = gated?.shown()?.let { LiveOwnerShown.line(it) }
            if (!t.isNullOrBlank()) runOnMain { if (showOverlay()) overlay.showListening(t); listeners.toList().forEach { it.onPartialTranscript(t) } }
        } } catch (_: Throwable) { null } ?: return
        val s = OwnerGatedSession(raw)
        gated = s
        liveSession = s
        val buf = java.io.ByteArrayOutputStream()
        // ۲.۳۲.۱۷ §96: بهره‌ی نرم‌افزاری آرام فقط روی کپیِ صدای متن زنده (میکروفون ضعیف؛ صدای سنجش صدا دست‌نخورده)
        val gain = StreamGain()
        AudioCapture.frameTap = { b -> buf.write(StreamGain.bytes(gain, b)); if (buf.size() >= 3200) { s.feed(buf.toByteArray()); buf.reset() } }
    }

    /** ۲.۳۲.۱۷ §95: حداکثر صبر برای نتیجه‌ی نهایی متن زنده (رونویسی ابری هم‌زمان در جریان است؛ هر کدام زودتر) */
    private val LIVE_FIRST_MAX_WAIT_MS = 4000L

    /** ۲.۳۲.۹ §7: نشست متن زنده‌ی آخرین ضبط نوبت (برای تصمیم متن نهایی؛ بعد از تصمیم پاک می‌شود) */
    @Volatile private var liveTurnSession: LiveTranscriber.Session? = null

    /** ۲.۳۲.۹ §7: متن زنده‌ی همین ضبط و این‌که نتیجه‌ی نهایی رسیده؛ حداکثر [waitMs] برای رسیدن نتیجه‌ی نهایی صبر می‌کند */
    private suspend fun liveTurnText(waitMs: Long = 400): Pair<String, Boolean>? {
        val s = liveTurnSession ?: return null
        liveTurnSession = null
        val t0 = System.currentTimeMillis()
        // بی متن زنده (سرویس خاموش/کند) صبر نمی‌شود؛ با متن، حداکثر [waitMs] تا نتیجه‌ی نهایی برسد (معمولاً پیش از رونویسی رسیده است)
        while (s.fullText().isNotBlank() && !s.finalAfterEnd() && System.currentTimeMillis() - t0 < waitMs) delay(50)
        val txt = s.fullText()
        (s as? OwnerGatedSession)?.dropped?.takeIf { it > 0 }?.let { AudioDiag.log("turn", "live text (§129): $it word(s) of other voices/background left out (not the owner's part)") }
        return txt to s.finalAfterEnd()
    }

    private fun liveTranscriptEnd() {
        AudioCapture.frameTap = null
        val s = liveSession ?: return
        liveSession = null
        liveTurnSession = s
        try { s.end() } catch (_: Throwable) {}
        // نهایی شدن آخرین کلمه‌ها، بعد بستن (فراخوانی پاسخ این نوبت منتظر نمی‌ماند)
        scope.launch { delay(1500); try { s.close() } catch (_: Throwable) {} }
    }

    /** ۲.۲۹.۳: سؤال میان‌بری که نوبت اول این گفت‌وگو می‌پرسد */
    @Volatile private var shortcutAsk: ShortcutAsk.Ask? = null

    /** میان‌بر گرد: گوش دادن فوری با سؤال کوتاه. گفت‌وگوی باز اول کامل بسته می‌شود (finishSession) تا با گفت‌وگوی تازه قاطی نشود. */
    fun startVoiceAsk(ask: ShortcutAsk.Ask) = runOnMain {
        if (!sessionActive) { startVoiceSession(ask = ask); return@runOnMain }
        val j = sessionJob
        endVoiceSession(userStopped = true)
        scope.launch { try { j?.join() } catch (_: Exception) {}; delay(150); runOnMain { if (!sessionActive) startVoiceSession(ask = ask) } }
    }

    private fun setVoice(state: String, text: String) = runOnMain {
        lastVoiceState = state; lastVoiceText = text
        if (showOverlay()) when (state) {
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
        // ۲.۲۹.۱: نوبتی که بی جواب صوتی تمام شد، شمارش «turn→first audio» را برای صدای بعدیِ نامربوط باز نگذارد
        if (!speaker.isSpeaking) SpeechLatency.cancel()
        MicHoldService.stop(this)
        overlay.hideAfter(800)
        lastVoiceState = "idle"; lastVoiceText = ""
        listeners.toList().forEach { it.onVoiceState("idle", "") }
        resumeWakeWhenFree()
    }

    /** 2.32.47 §146 e: mute from the notification/tile/settings closes an open voice conversation (its capture releases the mic) */
    fun endSessionForMute() = runOnMain { if (sessionActive) { AudioDiag.log("mic", "mute → open voice conversation closed (§146)"); endVoiceSession(userStopped = false) } }

    /** پایان گفت‌وگو (✕، «پایان گفت‌وگو» در اعلان یا بستن حالت صوتی). */
    fun endVoiceSession(userStopped: Boolean = false) {
        // ۲.۳۲.۵: چه کسی گفت‌وگو را بست (برای بستن‌های بی‌صدا)
        try { SessionTrace.lastEndCall = "endVoiceSession(userStopped=$userStopped) from " + SessionTrace.caller(Throwable().stackTrace) } catch (_: Throwable) {}
        if (sessionActive) AudioDiag.log("session", SessionTrace.lastEndCall)
        toneGuard.reset()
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
    /** ۲.۳۰: نگهبان لحن (یک نمونه برای کل گفت‌وگو؛ پیوستگی و کم بودن خنده) */
    val toneGuard = ToneGuard()

    /** ۲.۳۲.۱۰ §15: شمار جواب‌ها/سؤال‌های گفته‌شده (برای TaskEnd) */
    val replyCount = java.util.concurrent.atomic.AtomicInteger()

    fun onReply(rawText: String, speech: String? = null, speak: Boolean = true, success: Boolean = true, tone: Tone? = null, userText: String = "") {
        replyCount.incrementAndGet()
        // ۲.۳۰.۱: توضیح صحنه/لحن از خروجی مدل هرگز روی صفحه (گفت‌وگو، گوی، اعلان) دیده یا شنیده نمی‌شود
        // ۲.۳۲.۴: یادداشت برنامه/تگ/جمله‌ی دستورالعمل ابزار هرگز روی صفحه هم نمی‌آید
        // ۲.۳۲.۶ (C): «من می‌تونم کارهای زیادی انجام بدم… هر چی لازم داری بگو» بعد از یک برداشت اشتباه ← یک سؤال کوتاه و مشخص
        val capFix = if (userText.isNotBlank()) CapabilityGuard.replace(rawText, userText, RetractCue.detect(userText) || CorrectionCue.detect(userText)) else null
        if (capFix != null) AudioDiag.log("turn", "capability-list reply replaced by a short question (user «${TurnText.clip(userText)}», model «${TurnText.clip(rawText)}»)")
        val raw1 = capFix?.first ?: rawText
        val speech1 = if (capFix != null) capFix.second else speech
        val shownDir = SafeSpeechText.clean(SafeSpeechText.forDisplay(raw1)) ?: StageDirections.Result(raw1, emptyList(), false)
        val speechDir = speech1?.let { SafeSpeechText.clean(it) ?: StageDirections.Result(it, emptyList(), false) }
        val text = shownDir.text
        TurnLog.line(prefs.logTurnText, "velora", text)?.let { speaker.log(it) }
        if (shownDir.found.isNotEmpty() || speechDir?.found?.isNotEmpty() == true)
            AudioDiag.log("voice", "stage direction in model reply removed (text ${shownDir.found.size}, speech ${speechDir?.found?.size ?: 0})")
        val dirLaugh = shownDir.laughed || speechDir?.laughed == true
        // وسط تماس تلفنی چیزی با صدا خوانده نمی‌شود (روی صدای تماس نیفتد)
        // ۲.۲۴: کاربر وسط کار حرف زد (گفت‌وگوی هم‌زمان): جواب کار قدیمی روی حرفش خوانده نشود
        val doSpeak = speak && !(callPlaced && inPhoneCall()) && !duplexMuted
        // کاربر همین حالا وسط کار حرف می‌زند: جواب بی‌صدا نگه داشته می‌شود؛ اگر کار ادامه پیدا کرد (صف/جواب) بعداً گفته می‌شود
        if (speak && duplexMuted && !(callPlaced && inPhoneCall())) heldReply = speechDir?.text?.ifBlank { text } ?: text
        lastReplyText = text
        try { AudioDiag.log("turn", "reply «${TurnText.clip(text)}» (success=$success)") } catch (_: Throwable) {}
        lastInterruption = null
        lastTaskSuccess = success
        DastyarApp.app.chat.add("assistant", text)
        // ۲.۲۶ (#9): صدای امضا وقتی کاری (با اقدام واقعی) با موفقیت تمام شد
        if (Earcon.playDone(prefs.taskDoneSound, prefs.wakeSound, success, taskRunning, taskTools.isNotEmpty(), callPlaced && inPhoneCall())) Sounds.done(this)
        runOnMain { listeners.toList().forEach { it.onReply(text); it.onTaskResult(text, success) } }
        val inApp = !showOverlay()
        if (doSpeak && prefs.speakReplies) {
            sessionSpoke = true
            if (!inApp) overlay.showSpeaking(text)
            listeners.toList().forEach { it.onVoiceState("speaking", text) }
            var say = speechDir?.text?.ifBlank { text } ?: text
            var t: Tone? = null
            if (prefs.naturalTalk) {
                // «هاها/(خنده)» در متن گفتاری خوانده نمی‌شود؛ خنده فقط از موتور صدا (لحن amused)
                val (clean, laughed) = Expressive.scrubTextLaugh(NaturalTalk.trimStock(say))
                say = clean.ifBlank { say }
                t = toneGuard.decide(if ((laughed || dirLaugh) && tone == null) Tone.AMUSED else tone, userText, lastMoodRead)
                Expressive.currentLaugh = toneGuard.lastLaugh
                // ۲.۳۲.۵: هر تصمیم لحن ثبت می‌شود (لاگ ۲.۳۲.۴ هیچ خط «tone» نداشت چون لحن خنثی ثبت نمی‌شد)
                AudioDiag.log("voice", "tone ${t.id} (model=${tone?.id ?: "none"}, mood=${(lastMoodRead?.takeIf { it.text == userText } ?: UserMood.read(userText)).mood.name.lowercase()}, userText=${userText.isNotBlank()})")
                if (toneGuard.lastLaugh != Laugh.NONE) AudioDiag.log("voice", "tone ${t.id} laugh=${toneGuard.lastLaugh.id}")
            }
            speaker.speak(say, t) {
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
    suspend fun captureScreenshotBase64(maxW: Int = ShotPolicy.MAX_W, quality: Int = ShotPolicy.QUALITY): String? {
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
        /** کار تازه شروع شد (کارت اقدام) */
        fun onTaskStart(request: String) {}
        /** یک ابزار اجرا شد: نام، توضیح کوتاه و نتیجه (کارت اقدام) */
        fun onAction(tool: String, desc: String, result: String, app: String) {}
        /** تأیید در انتظار (کارت تأیید داخل اپ)؛ null یعنی بسته شد */
        fun onConfirm(prompt: ConfirmPrompt?) {}
        /** جواب نهایی با موفق/ناموفق */
        fun onTaskResult(text: String, success: Boolean) {}
        /** ۲.۲۹.۳: کلمه‌ی بیدارباش همین حالا شنیده شد و صفحه‌ی اصلی جلوست (نشان سربرگ فوراً اُرب شود) */
        fun onWake() {}
        /** ۲.۳۰: متن زنده‌ی کلمه‌به‌کلمه‌ی حرف کاربر (فقط نمایش زیر اُرب) */
        fun onPartialTranscript(text: String) {}
    }

    companion object {
        @Volatile var instance: AgentService? = null
            private set
        val listeners = mutableSetOf<Listener>()
    }
}

/** نتیجه‌ی رونویسی یک نوبت: متن، مسیر (برای گزارش صدا) و خطا */
private class SttOutcome(val text: String, val path: String, val error: Exception?, val alt: String = "", val live: String = "")
