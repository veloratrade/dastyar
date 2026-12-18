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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val c = PrivHelper.connect(ctx) ?: return null to "دستیار ممتاز ولورا روشن نیست (بعد از هر ری‌استارت گوشی، در تنظیمات ← تماس هوشمند «روشن کردن» را بزنید)"
        val info = HelperClient.infoOf(c.info)
        if (info.interceptable == false) { c.close(); return null to "این گوشی مسیر صدای تماس را در اختیار برنامه‌ها نمی‌گذارد" }
        val st = c.request("call_state", timeoutMs = 4000)
        if (st.optBoolean("ok") && st.has("voice_net") && !st.isNull("voice_net") && st.optBoolean("voice_net")) { c.close(); return null to "تماس‌ها از راه وای‌فای (Wi-Fi Calling) می‌روند" }
        return Ready(c) to null
    }

    /** Wi-Fi Calling (IWLAN) فعال است؟ null = نامعلوم (اجازه‌ی وضعیت تلفن نیست). */
    fun wifiCalling(ctx: Context): Boolean? = try {
        if (ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) null
        else ctx.getSystemService(TelephonyManager::class.java)?.voiceNetworkType?.let { it == TelephonyManager.NETWORK_TYPE_IWLAN }
    } catch (_: Exception) { null }

    /**
     * شروع: نشست Gemini باز می‌شود، [place] تماس عادی را می‌گیرد (همان مسیر صادقانه‌ی place_call)،
     * بعد صدای تماس وصل می‌شود. خروجی همان نتیجه‌ی place؛ اگر تماس فرستاده نشد، نشست بسته می‌شود.
     */
    suspend fun start(ctx: Context, ready: Ready, contactLabel: String, goal: String, place: suspend () -> String): String {
        val app = ctx.applicationContext
        val p = CallPrefs.get(app)
        val h = ready.client
        val precise = h.request("call_state").let { it.optBoolean("ok") && it.has("state") && !it.isNull("state") }
        val disclosure = CallBridge.disclosureFor(p.ownerName)
        val b = CallBridge(disclosure, precise)
        bridge = b; helper = h; contact = contactLabel; finalSummary = null; active = true
        setStatus("آماده‌سازی…")
        val log: (String) -> Unit = { m -> android.util.Log.i("VeloraCall", m) }
        val s = CallAgentSession(DastyarApp.app.prefs, log)
        session = s
        var rateUp = 16000
        val down16 = arrayOfNulls<Resampler>(1)
        val up = arrayOfNulls<Resampler>(1)
        val chunker = FrameChunker(3200) // ۱۰۰ میلی‌ثانیه در ۱۶ کیلوهرتز

        fun run(actions: List<CallBridge.Action>) { for (a in actions) act(app, a) }

        h.onAudio = { pcm ->
            val r = down16[0]
            if (r != null && b.forwarding) for (f in chunker.push(r.process(pcm))) s.sendAudio16k(f)
        }
        h.onEvent = { ev -> if (ev.optString("event").endsWith("_error")) run(b.onFailure("صدای تماس از دست رفت.")) }
        h.onClosed = { if (active) run(b.onFailure("ارتباط با دستیار ممتاز قطع شد.")) }
        s.open(CallBridge.systemInstruction(contactLabel, goal, disclosure), object : CallAgentSession.Listener {
            override fun onReady(model: String) { log("ready $model") }
            override fun onAudio(pcm24k: ByteArray) {
                if (b.phase == CallBridge.Phase.HANDED_OVER || b.phase == CallBridge.Phase.ENDED) return
                val r = up[0] ?: return
                h.sendAudio(r.process(pcm24k))
            }
            override fun onInterrupted() = run(b.onInterrupted())
            override fun onFarText(text: String) { run(b.onFarText(text)); ui() }
            override fun onVeloraText(text: String) { run(b.onVeloraText(text)); ui() }
            override fun onTurnComplete() = run(b.onTurnComplete())
            override fun onTool(id: String, name: String, args: JSONObject) {
                s.toolResponse(id, name)
                val m = args.keys().asSequence().associateWith { args.optString(it) }
                // بگذار خداحافظی پخش شود، بعد قطع
                scope.launch { if (name == "end_call") delay(1800); run(b.onTool(name, m)) }
            }
            override fun onClosed(error: String?) { if (active && b.phase != CallBridge.Phase.ENDED) run(b.onFailure("ارتباط ولورا با هوش مصنوعی قطع شد.")) }
        })

        CallSessionService.start(app)
        val placed = place()
        if (!placed.startsWith(ir.dastyar.agent.FinishGate.VERIFIED)) {
            finish(app, "تماس برقرار نشد.", false, silent = true)
            return placed
        }
        job = scope.launch {
            // صدای تماس فقط وقتی گوشی در حالت تماس است باز می‌شود
            var opened = false
            for (i in 0 until 25) {
                if (!active) return@launch
                val r = h.request("start_audio", JSONObject().put("rate", 16000))
                if (r.optBoolean("ok")) {
                    down16[0] = Resampler(r.optInt("rate_down", 16000), 16000)
                    rateUp = r.optInt("rate_up", 16000); up[0] = Resampler(24000, rateUp)
                    opened = true; break
                }
                delay(400)
            }
            if (!opened) { run(b.onFailure("صدای این تماس در دسترس ولورا نیست (شاید Wi-Fi Calling یا محدودیت سازنده‌ی گوشی).")); return@launch }
            if (p.muteMic) h.request("mute_mic", JSONObject().put("on", true))
            run(b.onOffhook())
            val t0 = System.currentTimeMillis()
            var notInCall = 0
            while (isActive && active) {
                delay(700)
                val st = h.request("call_state", timeoutMs = 3000)
                if (st.optBoolean("ok")) {
                    if (!st.isNull("state")) run(b.onPreciseState(st.optInt("state")))
                    if (st.has("voice_net") && !st.isNull("voice_net") && st.optBoolean("voice_net")) run(b.onFailure("تماس از راه وای‌فای است و ولورا صدایش را ندارد."))
                }
                notInCall = if (CallMonitor.inCall()) 0 else notInCall + 1
                if (notInCall >= 3) { run(b.onCallEnded()); break }
                if (System.currentTimeMillis() - t0 > p.maxMinutes * 60_000L) { run(b.onFailure("زمان تماس هوشمند تمام شد.")); }
                ui()
            }
        }
        openUi(app)
        return placed
    }

    private fun act(ctx: Context, a: CallBridge.Action) {
        val s = session; val h = helper
        when (a) {
            CallBridge.Action.ForwardAudio -> {}
            is CallBridge.Action.Prompt -> s?.sendText(a.text)
            CallBridge.Action.FlushUp -> h?.request("flush_up", timeoutMs = 1000)
            CallBridge.Action.HangUp -> h?.request("end_call", timeoutMs = 2000)
            CallBridge.Action.Detach -> { s?.close(); h?.request("stop_audio", timeoutMs = 1500) }
            is CallBridge.Action.Status -> setStatus(a.text)
            is CallBridge.Action.Finish -> finish(ctx, a.summary, a.handedOver)
        }
    }

    private fun setStatus(t: String) { status = t; ui() }

    @Synchronized
    private fun finish(ctx: Context, summary: String, handedOver: Boolean, silent: Boolean = false) {
        if (!active) return
        active = false
        try { session?.close() } catch (_: Exception) {}
        session = null
        val h = helper; helper = null
        scope.launch { try { h?.request("stop_audio", timeoutMs = 1500); h?.request("mute_mic", JSONObject().put("on", false), 1000) } catch (_: Exception) {}; h?.close() }
        job?.cancel(); job = null
        CallSessionService.stop(ctx)
        if (silent) { bridge = null; setStatus(""); return }
        finalSummary = summary
        val text = (if (handedOver) "تماس هوشمند با $contact به شما سپرده شد. " else "تماس هوشمند با $contact تمام شد. ") + "نتیجه: $summary"
        setStatus(if (handedOver) "تماس دست شماست." else "تماس تمام شد.")
        try { DastyarApp.app.chat.add("assistant", text) } catch (_: Exception) {}
        CallSessionService.notifyResult(ctx, text)
    }

    // ───── دکمه‌های کاربر (یک لمس)
    fun takeOver(ctx: Context) { bridge?.let { b -> b.onUserTakeOver().forEach { act(ctx.applicationContext, it) } } }
    fun stopCall(ctx: Context) { bridge?.let { b -> b.onUserStop().forEach { act(ctx.applicationContext, it) } } }

    /** بعد از بستن صفحه‌ی نتیجه، رونویسی از حافظه پاک شود. */
    fun clearTranscript() { if (!active) { bridge = null; finalSummary = null } }

    fun openUi(ctx: Context) {
        try { ctx.startActivity(Intent(ctx, CallAgentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) } catch (_: Exception) {}
    }
}
