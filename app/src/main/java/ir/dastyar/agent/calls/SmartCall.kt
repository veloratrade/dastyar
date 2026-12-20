package ir.dastyar.agent.calls

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager
import ir.dastyar.agent.CallMonitor
import ir.dastyar.agent.DastyarApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet

/**
 * هماهنگ‌کننده‌ی یک «تماس هوشمند»: helper (صدای تماس) ↔ CallBridge (منطق) ↔ CallAgentSession (Gemini Live).
 * فقط یک تماس هوشمند در هر لحظه. هیچ صدایی ذخیره نمی‌شود؛ رونویسی فقط در حافظه تا بسته شدن صفحه‌ی تماس می‌ماند.
 */
object SmartCall {
    interface Ui { fun onUpdate() }
    private val uis = CopyOnWriteArraySet<Ui>()
    fun addUi(u: Ui) { uis.add(u) }
    fun removeUi(u: Ui) { uis.remove(u) }
    private fun ui() = uis.forEach { try { it.onUpdate() } catch (_: Exception) {} }

    @Volatile var active = false
        private set
    @Volatile var contact: String = ""
        private set
    @Volatile var status: String = ""
        private set
    @Volatile var finalSummary: String? = null
        private set
    @Volatile private var bridge: CallBridge? = null
    fun transcript(): List<CallBridge.Line> = bridge?.transcript() ?: emptyList()
    val phase get() = bridge?.phase

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + ir.dastyar.agent.DastyarApp.safeHandler("calls"))
    private var job: Job? = null
    @Volatile private var helper: HelperClient? = null
    @Volatile private var session: CallAgentSession? = null

    // ───── پیش‌بررسی (قبل از تأیید کاربر)
    class Ready(val client: HelperClient)

    /** خروجی: (اتصال آماده، یا دلیلِ روشن و فارسیِ ممکن نبودن). */
    fun preflight(ctx: Context): Pair<Ready?, String?> {
        val p = CallPrefs.get(ctx)
        if (!p.enabled) return null to "تماس هوشمند در تنظیمات ولورا خاموش است"
        if (Build.VERSION.SDK_INT < HelperLifecycle.MIN_SDK_CALL_AUDIO) return null to "این قابلیت به اندروید ۱۳ یا بالاتر نیاز دارد"
        if (DastyarApp.app.prefs.apiKey.isBlank()) return null to "کلید Gemini تنظیم نشده"
        if (active) return null to "یک تماس هوشمند دیگر در جریان است"
        if (CallMonitor.inCall()) return null to "الان یک تماس دیگر در جریان است"
        if (wifiCalling(ctx) == true) return null to "تماس‌ها الان از راه وای‌فای (Wi-Fi Calling) می‌روند و ولورا به صدای این نوع تماس دسترسی ندارد"
        val tc = System.currentTimeMillis()
        val c = PrivHelper.connect(ctx)
        clog(if (c != null) "helper connect ok in ${System.currentTimeMillis() - tc}ms" else "helper connect failed in ${System.currentTimeMillis() - tc}ms (not running)")
        c ?: return null to "دستیار ممتاز ولورا روشن نیست (بعد از هر ری‌استارت گوشی، در تنظیمات ← تماس هوشمند «روشن کردن» را بزنید)"
        val info = HelperClient.infoOf(c.info)
        if (info.interceptable == false) { clog("preflight: call audio not interceptable"); c.close(); return null to "این گوشی مسیر صدای تماس را در اختیار برنامه‌ها نمی‌گذارد" }
        val st = c.request("call_state", timeoutMs = 4000)
        if (st.optBoolean("ok") && st.has("voice_net") && !st.isNull("voice_net") && st.optBoolean("voice_net")) { clog("preflight: wifi calling"); c.close(); return null to "تماس‌ها از راه وای‌فای (Wi-Fi Calling) می‌روند" }
        clog("preflight ok (helper v${info.version}, sdk ${info.sdk})")
        return Ready(c) to null
    }

    /** Wi-Fi Calling (IWLAN) فعال است؟ null = نامعلوم (اجازه‌ی وضعیت تلفن نیست). */
    fun wifiCalling(ctx: Context): Boolean? = try {
        if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) null
        else ctx.getSystemService(TelephonyManager::class.java)?.voiceNetworkType?.let { it == TelephonyManager.NETWORK_TYPE_IWLAN }
    } catch (_: Exception) { null }

    // ───── وضعیت یک تماس
    @Volatile private var system = ""
    @Volatile private var down16: Resampler? = null
    @Volatile private var upR: Resampler? = null
    private val chunker = FrameChunker(3200) // ۱۰۰ میلی‌ثانیه در ۱۶ کیلوهرتز
    @Volatile private var audioOpen = false
    @Volatile private var audioTries = 0
    @Volatile private var audioRestarts = 0
    @Volatile private var audioWaitFrom = 0L
    private val restarting = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var helperReconnects = 0
    @Volatile private var liveReconnects = 0
    @Volatile private var dialAt = 0L
    @Volatile private var answeredAt = 0L
    @Volatile private var firstIn = false
    @Volatile private var firstOut = false

    /** خط‌های تماس در «کپی گزارش صدا» (بدون اسم و شماره و محتوای گفت‌وگو) */
    private fun clog(m: String) {
        try { DastyarApp.app.speaker.log("call: $m") } catch (_: Throwable) {}
        if (ir.dastyar.agent.BuildConfig.DEBUG) android.util.Log.d("VeloraCall", m)
    }

    private fun sinceAnswer(): String = if (answeredAt > 0) "+${System.currentTimeMillis() - answeredAt}ms after answer" else "+${System.currentTimeMillis() - dialAt}ms after dial"

    private fun run(ctx: Context, actions: List<CallBridge.Action>) { for (a in actions) act(ctx, a) }

    /**
     * شروع: نشست Gemini باز می‌شود (در صف تا آماده شدن)، [place] تماس عادی را می‌گیرد (همان مسیر صادقانه‌ی place_call)،
     * بعد صدای تماس وصل می‌شود. خروجی همان نتیجه‌ی place؛ اگر تماس فرستاده نشد، نشست بسته می‌شود.
     * هیچ خطای ولورا تماس را قطع نمی‌کند: ولورا کنار می‌رود و تماس با پیام روشن دست کاربر می‌ماند (HangupPolicy).
     */
    suspend fun start(ctx: Context, ready: Ready, contactLabel: String, goal: String, place: suspend () -> String): String {
        val app = ctx.applicationContext
        val p = CallPrefs.get(app)
        val h = ready.client
        val precise = h.request("call_state").let { it.optBoolean("ok") && it.has("state") && !it.isNull("state") }
        val me = try { ir.dastyar.agent.DastyarApp.app.prefs.wakePhrase } catch (_: Throwable) { ir.dastyar.agent.WakeMatcher.DEFAULT_PHRASE }
        val disclosure = CallBridge.disclosureFor(p.ownerName, me)
        val b = CallBridge(disclosure, precise)
        bridge = b; helper = h; contact = contactLabel; finalSummary = null; active = true
        down16 = null; upR = null; audioOpen = false; audioTries = 0; audioRestarts = 0; helperReconnects = 0; liveReconnects = 0
        answeredAt = 0L; firstIn = false; firstOut = false; dialAt = System.currentTimeMillis(); audioWaitFrom = dialAt
        clog("start (precise state=${precise}, max ${p.maxMinutes} min, muteMic=${p.muteMic})")
        setStatus("آماده‌سازی…")
        system = CallBridge.systemInstruction(contactLabel, goal, disclosure, me)
        attachHelper(app, h)
        openLive(app, false)

        CallSessionService.start(app)
        val tPlace = System.currentTimeMillis()
        val placed = place()
        // شروع تماس گاهی دیرتر از پنجره‌ی بررسی دیده می‌شود: اگر خط کمی بعد off-hook شد، نشست زنده می‌ماند
        val ok = placed.startsWith(ir.dastyar.agent.FinishGate.VERIFIED) || (placed.startsWith("NOT_CONFIRMED") && awaitInCall(4000))
        clog("dial ${if (ok) "placed" else "failed"} in ${System.currentTimeMillis() - tPlace}ms")
        if (!ok) {
            finish(app, "تماس برقرار نشد.", false, silent = true)
            return placed
        }
        dialAt = System.currentTimeMillis(); audioWaitFrom = dialAt
        job = scope.launch { monitor(app, p) }
        openUi(app)
        return placed
    }

    private suspend fun awaitInCall(ms: Long): Boolean {
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < ms) { if (CallMonitor.inCall()) return true; delay(150) }
        return CallMonitor.inCall()
    }

    private fun attachHelper(app: Context, c: HelperClient) {
        c.onAudio = { pcm ->
            val r = down16; val b = bridge
            if (r != null && b != null && b.forwarding) {
                if (!firstIn) { firstIn = true; clog("first audio in (far party → Gemini) ${sinceAnswer()}") }
                for (f in chunker.push(r.process(pcm))) session?.sendAudio16k(f)
            }
        }
        c.onEvent = { ev ->
            val e = ev.optString("event")
            if (e.endsWith("_error")) {
                clog("helper $e ${ev.optString("error").take(80)} ${if (ev.has("code")) "code=" + ev.optInt("code") else ""}".trim())
                scope.launch { restartAudio(app, "helper $e") }
            }
        }
        c.onClosed = { if (active && helper === c) { clog("helper socket closed"); scope.launch { reconnectHelper(app) } } }
    }

    /** صدای تماس افتاد (خطای helper): تا [AudioStartPolicy.MAX_RESTARTS] بار دوباره باز می‌شود، بعد ولورا کنار می‌رود. */
    private suspend fun restartAudio(app: Context, why: String) {
        if (!active || !restarting.compareAndSet(false, true)) return
        try {
            val b = bridge ?: return
            if (audioRestarts >= AudioStartPolicy.MAX_RESTARTS) { run(app, b.onFailure("صدای تماس از دست رفت.", why)); return }
            audioRestarts++
            clog("audio restart ${audioRestarts}/${AudioStartPolicy.MAX_RESTARTS} ($why)")
            helper?.request("stop_audio", timeoutMs = 1500)
            delay(300)
            audioOpen = false; audioWaitFrom = System.currentTimeMillis()
        } finally { restarting.set(false) }
    }

    /** اتصال به helper افتاد: یک بار دوباره وصل می‌شود و صدا از نو باز می‌شود. */
    private suspend fun reconnectHelper(app: Context) {
        val b = bridge ?: return
        if (helperReconnects >= 1) { run(app, b.onFailure("ارتباط با دستیار ممتاز قطع شد.", "helper socket closed")); return }
        helperReconnects++
        val c = kotlinx.coroutines.withContext(Dispatchers.IO) { PrivHelper.connect(app) }
        if (c == null || !active) { clog("helper reconnect failed"); c?.close(); run(app, b.onFailure("ارتباط با دستیار ممتاز قطع شد.", "helper reconnect failed")); return }
        clog("helper reconnected")
        helper = c; attachHelper(app, c)
        audioOpen = false; audioWaitFrom = System.currentTimeMillis()
    }

    private fun openLive(app: Context, reconnect: Boolean) {
        val s = CallAgentSession(DastyarApp.app.prefs) { m -> clog(m) }
        session = s
        s.open(system, object : CallAgentSession.Listener {
            private fun mine() = session === s && active
            override fun onReady(model: String) {
                if (!mine()) return
                val b = bridge ?: return
                clog("live ready on $model (${if (reconnect) "reconnect" else "initial"}), phase=${b.phase}")
                if (reconnect) {
                    b.resumePrompt()?.let { s.sendText(it) }
                    if (b.phase == CallBridge.Phase.CONVERSING) setStatus("ولورا دوباره وصل شد و ادامه می‌دهد")
                }
            }
            override fun onAudio(pcm24k: ByteArray) {
                if (!mine()) return
                val b = bridge ?: return
                if (!b.mayInject()) return
                val r = upR ?: return
                if (!firstOut) { firstOut = true; clog("first audio out (Gemini → call) ${sinceAnswer()}") }
                helper?.sendAudio(r.process(pcm24k))
            }
            override fun onInterrupted() { if (mine()) bridge?.let { run(app, it.onInterrupted()) } }
            override fun onFarText(text: String) {
                if (!mine()) return
                val b = bridge ?: return
                val was = b.phase
                run(app, b.onFarText(text))
                if (was == CallBridge.Phase.DIALING && b.phase != CallBridge.Phase.DIALING && answeredAt == 0L) {
                    answeredAt = System.currentTimeMillis(); clog("callee answered (first speech) +${answeredAt - dialAt}ms after dial")
                }
                ui()
            }
            override fun onVeloraText(text: String) { if (mine()) bridge?.let { run(app, it.onVeloraText(text)); ui() } }
            override fun onTurnComplete() { if (mine()) bridge?.let { run(app, it.onTurnComplete()) } }
            override fun onTool(id: String, name: String, args: JSONObject) {
                if (!mine()) return
                s.toolResponse(id, name)
                val m = args.keys().asSequence().associateWith { args.optString(it) }
                clog("model tool $name")
                // بگذار خداحافظی پخش شود، بعد قطع
                scope.launch { if (name == "end_call") delay(1800); bridge?.let { run(app, it.onTool(name, m)) } }
            }
            override fun onClosed(error: String?) {
                if (!mine()) return
                val b = bridge ?: return
                if (b.phase == CallBridge.Phase.ENDED || b.phase == CallBridge.Phase.HANDED_OVER) return
                clog("live session dropped mid-call: ${error ?: "-"} (phase=${b.phase})")
                if (liveReconnects < LiveRetry.MAX_RECONNECTS) {
                    liveReconnects++
                    if (b.phase != CallBridge.Phase.DIALING) setStatus("صدای ولورا لحظه‌ای قطع شد؛ در حال وصل دوباره…")
                    try { s.close() } catch (_: Exception) {}
                    openLive(app, true)
                } else run(app, b.onFailure("ولورا دیگر نتوانست به هوش مصنوعی وصل بماند (${LiveRetry.userText(error)}).", "live dropped x${liveReconnects + 1}: $error"))
            }
            override fun onSetupFailed(error: String) {
                if (!mine()) return
                val b = bridge ?: return
                clog("live setup failed: $error")
                run(app, b.onFailure("ولورا نتوانست وارد گفت‌وگو شود: ${LiveRetry.userText(error)}.", "live setup failed: $error"))
            }
        })
    }

    private fun stateName(s: Int?): String = when (s) {
        null -> "unknown"; 0 -> "IDLE"; 1 -> "ACTIVE"; 2 -> "HOLDING"; 3 -> "DIALING"; 4 -> "ALERTING"
        5 -> "INCOMING"; 6 -> "WAITING"; 7 -> "DISCONNECTED"; 8 -> "DISCONNECTING"; else -> "state$s"
    }

    /** یک تلاش برای باز کردن صدای تماس. */
    private fun startAudioOnce(app: Context, p: CallPrefs): Boolean {
        val h = helper ?: return false
        val b = bridge ?: return false
        val r = h.request("start_audio", JSONObject().put("rate", 16000), timeoutMs = 4000)
        audioTries++
        if (!r.optBoolean("ok")) {
            if (audioTries == 1 || audioTries % 10 == 0) clog("start_audio not ready (try $audioTries): ${r.optString("error").take(80)}")
            return false
        }
        down16 = Resampler(r.optInt("rate_down", 16000), 16000)
        upR = Resampler(24000, r.optInt("rate_up", 16000))
        audioOpen = true
        clog("audio open (down ${r.optInt("rate_down")} Hz, up ${r.optInt("rate_up")} Hz) after $audioTries tries ${sinceAnswer()}")
        if (p.muteMic) h.request("mute_mic", JSONObject().put("on", true))
        run(app, b.onOffhook())
        return true
    }

    /** پایش تماس: باز کردن صدا (تا جواب دادن طرف و کمی بعد)، وضعیت دقیق، پایان تماس و سقف زمان. */
    private suspend fun monitor(app: Context, p: CallPrefs) {
        val tracker = CallEndTracker()
        var lastPrecise: Int? = -99
        var timedOut = false
        var gaveUpAudio = false
        while (kotlin.coroutines.coroutineContext.isActive && active) {
            val b = bridge ?: break
            val now = System.currentTimeMillis()
            if (!audioOpen && !gaveUpAudio && !restarting.get()) {
                val ansAgo = if (answeredAt > 0) now - maxOf(answeredAt, audioWaitFrom) else null
                if (!AudioStartPolicy.keepTrying(now - audioWaitFrom, ansAgo)) {
                    gaveUpAudio = true
                    clog("start_audio gave up after $audioTries tries ${sinceAnswer()}")
                    run(app, b.onFailure("صدای این تماس در دسترس ولورا نیست (شاید Wi-Fi Calling یا محدودیت سازنده‌ی گوشی).", "start_audio failed"))
                } else startAudioOnce(app, p)
            }
            val st = helper?.request("call_state", timeoutMs = 3000)
            var precise: Int? = null
            if (st != null && st.optBoolean("ok")) {
                if (st.has("state") && !st.isNull("state")) precise = st.optInt("state")
                if (st.has("voice_net") && !st.isNull("voice_net") && st.optBoolean("voice_net")) run(app, b.onFailure("تماس از راه وای‌فای است و ولورا صدایش را ندارد.", "wifi calling"))
            }
            if (precise != lastPrecise) { clog("call state ${stateName(precise)} +${System.currentTimeMillis() - dialAt}ms after dial"); lastPrecise = precise }
            if (precise == 1 && answeredAt == 0L) {
                answeredAt = System.currentTimeMillis()
                clog("callee answered (ACTIVE) +${answeredAt - dialAt}ms after dial; live ready=${session?.ready == true}, audio open=$audioOpen")
            }
            if (precise != null) run(app, b.onPreciseState(precise))
            val inCall = CallMonitor.inCall()
            if (tracker.onPoll(precise, inCall)) {
                clog("call ended (state ${stateName(precise)}, line in call=$inCall)")
                run(app, b.onCallEnded()); break
            }
            if (!timedOut && System.currentTimeMillis() - dialAt > p.maxMinutes * 60_000L) {
                timedOut = true
                run(app, b.onFailure("زمان تماس هوشمند (${p.maxMinutes} دقیقه) تمام شد؛ تماس قطع نشد.", "TIMEOUT ${p.maxMinutes} min"))
            }
            ui()
            delay(if (audioOpen) 700 else AudioStartPolicy.RETRY_MS)
        }
    }

    private fun act(ctx: Context, a: CallBridge.Action) {
        val s = session; val h = helper
        when (a) {
            CallBridge.Action.ForwardAudio -> clog("forwarding far audio to Gemini")
            is CallBridge.Action.Prompt -> { clog("prompt to model (${if (a.text.contains("گوشی را برداشت")) "greeting" else "system note"}; live ready=${s?.ready == true})"); s?.sendText(a.text) }
            CallBridge.Action.FlushUp -> h?.request("flush_up", timeoutMs = 1000)
            is CallBridge.Action.HangUp -> { clog("hangup by ${a.by}"); h?.request("end_call", timeoutMs = 2000) }
            CallBridge.Action.Detach -> { clog("assistant detached; call left to user (${bridge?.endReason})"); s?.close(); h?.request("stop_audio", timeoutMs = 1500) }
            is CallBridge.Action.Status -> setStatus(a.text)
            is CallBridge.Action.Finish -> finish(ctx, a.summary, a.handedOver)
        }
    }

    private fun setStatus(t: String) { status = t; ui() }

    @Synchronized
    private fun finish(ctx: Context, summary: String, handedOver: Boolean, silent: Boolean = false) {
        if (!active) return
        active = false
        clog("finish handedOver=$handedOver silent=$silent reason=${bridge?.endReason?.ifBlank { "-" } ?: "-"} (live reconnects=$liveReconnects, audio restarts=$audioRestarts)")
        try { session?.close() } catch (_: Exception) {}
        session = null
        val h = helper; helper = null
        scope.launch { try { h?.request("stop_audio", timeoutMs = 1500); h?.request("mute_mic", JSONObject().put("on", false), 1000) } catch (_: Exception) {}; h?.close() }
        job?.cancel(); job = null
        CallSessionService.stop(ctx)
        if (silent) { bridge = null; setStatus(""); return }
        finalSummary = summary
        // دلیل کنار رفتن ولورا (آخرین وضعیت) هم گفته می‌شود، نه فقط «سپرده شد»
        val why = status.trim().takeIf { handedOver && it.isNotBlank() && it != "تماس دست شماست." }
        val text = (if (handedOver) "ولورا از تماس با $contact کنار رفت؛ تماس برقرار است و دست شماست. " + (why?.let { "($it) " } ?: "") else "تماس هوشمند با $contact تمام شد. ") + "نتیجه: $summary"
        setStatus(if (handedOver) "تماس دست شماست." else "تماس تمام شد.")
        try { DastyarApp.app.chat.add("assistant", text) } catch (_: Exception) {}
        CallSessionService.notifyResult(ctx, text)
    }

    // ───── دکمه‌های کاربر (یک لمس)
    fun takeOver(ctx: Context) { bridge?.let { b -> clog("user: take over"); b.onUserTakeOver().forEach { act(ctx.applicationContext, it) } } }
    fun stopCall(ctx: Context) { bridge?.let { b -> clog("user: stop call"); b.onUserStop().forEach { act(ctx.applicationContext, it) } } }

    /** بعد از بستن صفحه‌ی نتیجه، رونویسی از حافظه پاک شود. */
    fun clearTranscript() { if (!active) { bridge = null; finalSummary = null } }

    fun openUi(ctx: Context) {
        try { ctx.startActivity(Intent(ctx, CallAgentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } catch (_: Exception) {}
    }
}
