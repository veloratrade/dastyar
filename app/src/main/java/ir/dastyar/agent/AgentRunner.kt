package ir.dastyar.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * حلقه‌ی ایجنت: درخواست ← فهرست المان‌ها (+ اسکرین‌شات در صورت نیاز) ← Gemini ← یک اقدام ← تکرار.
 * برای سرعت: فکرِ کم، اسکرین‌شات فقط وقتی لازم است، و تاریخچه‌ی کوتاه.
 */
class AgentRunner(private val service: AgentService, private val prefs: Prefs) {

    private val gemini = GeminiClient(prefs)
    private var pending: JSONArray? = null
    private var pendingCall: FunctionCall? = null
    private var pendingAt = 0L

    /** اگر درخواست فقط «باز کردن یک برنامه» است، اسم برنامه را برمی‌گرداند. */
    private fun openAppTarget(req: String): String? {
        val t = req.trim().trimEnd('.', '!', '؟', '?').replace("\u200c", " ")
        val patterns = listOf(
            Regex("^(?:لطفا\\s+)?(?:برنامه(?:ی)?|اپ(?:لیکیشن)?|اپلیکیشن)?\\s*(.{2,30}?)\\s*(?:رو|را|و)?\\s*(?:باز|اجرا)\\s*(?:کن|بکن|کن ببینم)$"),
            Regex("^(?:برو|بریم)\\s+(?:تو|توی|داخل)\\s+(?:برنامه(?:ی)?\\s+|اپ\\s+)?(.{2,30})$"),
            Regex("^(?:open|launch|start)\\s+(.{2,30})$", RegexOption.IGNORE_CASE)
        )
        for (p in patterns) {
            val m = p.find(t) ?: continue
            val name = m.groupValues[1].trim()
            if (name.split(Regex("\\s+")).size <= 3 && !name.contains("و ") ) return name
        }
        return null
    }

    /** آخرین باری که ایجنت روی گوشی کاری کرد (تپ، تایپ، باز کردن اپ…). برای فهمیدن این‌که «کافیه/تموم کن» به یک کار در جریان مربوط است. */
    @Volatile var lastPhoneActionAt = 0L
        private set

    /** اقدام‌هایی که صفحه را عوض می‌کنند؛ finish هم‌نوبت با این‌ها پذیرفته نمی‌شود تا نتیجه اول دیده شود. */
    private val screenChanging = setOf("tap", "long_press", "tap_xy", "swipe", "type_text", "scroll")

    /** گفت‌وگوی تازه: سؤال نیمه‌کاره‌ی قبلی فراموش شود تا دستور جدید با کار قدیمی قاطی نشود. */
    fun clearPending() { pending = null; pendingCall = null }

    suspend fun run(request: String, fromApp: Boolean, hint: String = "") {
        val maxSteps = prefs.maxSteps.coerceIn(1, 25)
        val continuing = pending != null && pendingCall != null && System.currentTimeMillis() - pendingAt < 2 * 60_000
        val memory = if (!continuing) DastyarApp.app.chat.contextText() else ""
        val contents: JSONArray = if (continuing) pending!! else JSONArray()

        val system = Tools.systemPrompt(prefs, memory)
        var lastCalls: List<Pair<FunctionCall, String>> =
            if (continuing) listOf(pendingCall!! to "پاسخ کاربر: $request\n(اگر این پاسخ ربطی به سؤالت ندارد، آن را یک درخواست جدید حساب کن و کار قبلی را ول کن.)" + (if (hint.isNotBlank()) "\n$hint" else "")) else emptyList()
        var lastResult = if (continuing) "پاسخ کاربر: $request" else ""
        var firstUserText = if (continuing) "" else "درخواست کاربر: $request" + (if (hint.isNotBlank()) "\n$hint" else "")
        pending = null; pendingCall = null

        if (!fromApp) service.overlay.showRunning(request)

        // «فلان برنامه رو باز کن» بدون فکر کردن و بدون گشتن داخل اپ فعلی، مستقیم باز می‌شود
        if (!continuing) openAppTarget(request)?.let { target ->
            val r = service.actions.openApp(target)
            if (r.startsWith("اپ «")) {
                val name = r.substringAfter("«").substringBefore("»")
                service.onReply("$name رو باز کردم.", "$name رو باز کَردَم.")
                return
            }
        }

        for (step in 1..maxSteps) {
            service.overlay.setStep(step, maxSteps)

            val state = service.readScreen()
            val inOwnApp = state.packageName == service.packageName
            val needShot = prefs.sendScreenshot && !state.hasPasswordField && !inOwnApp &&
                (state.elements.size < 15 || lastResult.startsWith("خطا") || step % 4 == 0)
            val shot = if (needShot) service.captureScreenshotBase64() else null

            val parts = JSONArray()
            lastCalls.forEach { (lc, res) ->
                val fr = JSONObject().put("name", lc.name).put("response", JSONObject().put("result", res))
                lc.id?.let { fr.put("id", it) }
                parts.put(JSONObject().put("functionResponse", fr))
            }
            val obs = StringBuilder()
            if (firstUserText.isNotEmpty()) { obs.append(firstUserText).append("\n\n"); firstUserText = "" }
            obs.append("قدم $step از $maxSteps.\n")
            if (inOwnApp) obs.append("کاربر الان داخل اپ دستیار (صفحه‌ی گفت‌وگو) است. اگر کار به گوشی نیاز دارد open_app یا global_action(home) بزن؛ اگر فقط سؤال یا گپ است، مستقیم finish کن.\n")
            else obs.append(state.description)
            if (state.hasPasswordField) obs.append("\n(فیلد رمز روی صفحه است؛ اسکرین‌شات فرستاده نشد.)")
            parts.put(JSONObject().put("text", obs.toString()))
            if (shot != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", shot)))
            contents.put(JSONObject().put("role", "user").put("parts", parts))

            service.overlay.setStatus("در حال فکر کردن…")
            service.notifyStep("در حال فکر کردن…")
            val t0 = System.currentTimeMillis()
            val ticker = kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext).launch {
                while (true) {
                    delay(1000)
                    val sec = (System.currentTimeMillis() - t0) / 1000
                    val msg = if (sec < 15) "در حال فکر کردن… $sec ثانیه" else "اینترنت کند است… $sec ثانیه"
                    service.overlay.setStatus(msg); service.notifyStep(msg)
                }
            }
            val turn = try { gemini.generate(system, trimmed(contents), Tools.declarations) } finally { ticker.cancel() }
            contents.put(turn.rawContent)

            val calls = turn.calls
            if (calls.isEmpty()) {
                service.onReply(turn.text.ifBlank { "پاسخی دریافت نشد." })
                return
            }

            val results = mutableListOf<Pair<FunctionCall, String>>()
            var stopBatch = false
            var lastName = ""
            var changedScreen = false
            for ((i, call) in calls.withIndex()) {
                if (i >= 3) stopBatch = true
                // بعد از یک اقدام یک‌قدمیِ موفق (پخش آهنگ، باز کردن لینک، دوربین…) اجازه‌ی finish در همان نوبت
                val quickFinish = stopBatch && call.name == "finish" && lastName in setOf("play_media", "media_control", "open_url", "camera", "global_action", "open_app") &&
                    results.lastOrNull()?.second?.let { !it.startsWith("خطا") && !it.startsWith("رد") && it != ActionExecutor.REJECTED && !it.contains("پیدا نشد") } == true
                if (stopBatch && !quickFinish) { results.add(call to "اجرا نشد؛ صفحه عوض شده، دوباره نگاه کن."); continue }
                // ادعای «انجام شد/ذخیره شد» بدون دیدن نتیجه پذیرفته نمی‌شود: بعد از تپ/تایپ/کشیدن اول صفحه‌ی تازه خوانده شود
                if (call.name == "finish" && changedScreen) {
                    results.add(call to "finish پذیرفته نشد: همین الان روی صفحه کاری کردی و نتیجه‌اش را ندیده‌ای. صفحه‌ی تازه را ببین؛ فقط اگر نشانه‌ی انجام شدن (فایل ذخیره‌شده، پیام «ذخیره شد/Saved»، پیام فرستاده‌شده…) روی صفحه هست finish کن، وگرنه ادامه بده (مثلاً دکمه‌ی ذخیره/Save/Done را بزن) یا بپرس.")
                    stopBatch = true
                    continue
                }
                if (call.name == "finish" || call.name == "ask_user") {
                    // اگر هنوز جمله‌ی say در حال پخش است، تمام شود
                    var w = 0
                    while (service.speaker.isSpeaking && w < 80) { delay(100); w++ }
                }
                when (call.name) {
                    "finish" -> {
                        if (call.args.optBoolean("end_conversation", false)) service.requestSessionEnd()
                        service.onReply(
                            call.args.optString("message").ifBlank { "انجام شد." },
                            call.args.optString("speech"),
                            success = call.args.optBoolean("success", true)
                        )
                        return
                    }
                    "ask_user" -> {
                        pending = contents; pendingCall = call; pendingAt = System.currentTimeMillis()
                        service.onReply(call.args.optString("question"), call.args.optString("speech"))
                        return
                    }
                }
                val desc = if (call.name == "say") call.args.optString("text") else call.args.optString("description").ifBlank { call.name }
                service.overlay.setStatus(desc)
                service.notifyStep(desc)
                if (prefs.speakSteps && call.name != "say" && !service.speaker.isSpeaking) service.speaker.speak(desc)
                val res = try {
                    service.actions.execute(call, state)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "خطا: ${e.message}"
                }
                results.add(call to res)
                if (call.name == "say") continue
                if (call.name != "read_page" && call.name != "wait") lastPhoneActionAt = System.currentTimeMillis()
                if (call.name in screenChanging || (call.name == "global_action" && call.args.optString("action") == "back")) changedScreen = true
                lastName = call.name
                if (res.startsWith("خطا") || res.startsWith("رد") || res == ActionExecutor.REJECTED || call.name in setOf("open_app", "global_action", "wait", "play_media", "open_url", "camera")) stopBatch = true
                else if (calls.size > 1) delay(350)
            }
            // اگر مدل چند تابع فرستاد ولی بعضی اجرا نشدند (بعد از finish و ...)، برایشان هم پاسخ بده
            lastCalls = results
            lastResult = results.lastOrNull()?.second ?: ""
            delay(if (lastName in setOf("open_app", "play_media", "open_url", "camera")) 1300 else 400)
        }
        service.onReply("به سقف $maxSteps قدم رسیدم و کار کامل نشد.", "بِه سَقفِ قَدَم‌ها رِسیدَم و کار کامِل نَشُد.", success = false)
    }

    private fun trimmed(all: JSONArray): JSONArray {
        val list = (0 until all.length()).map { all.getJSONObject(it) }
        val keep = if (list.size <= 11) list else {
            var tail = list.takeLast(10)
            if (tail.first().optString("role") != "model") tail = tail.drop(1)
            listOf(list.first()) + tail
        }
        val out = JSONArray()
        keep.forEachIndexed { i, c ->
            if (i == keep.lastIndex || c.optString("role") != "user") { out.put(c); return@forEachIndexed }
            val parts = c.optJSONArray("parts") ?: JSONArray()
            val np = JSONArray()
            for (j in 0 until parts.length()) {
                val p = parts.getJSONObject(j)
                if (p.has("inlineData")) continue
                if (p.has("text") && i != 0) {
                    val t = p.getString("text")
                    np.put(JSONObject().put("text", if (t.length > 300) t.take(300) + "\n…(خلاصه شد)" else t))
                } else np.put(p)
            }
            out.put(JSONObject().put("role", "user").put("parts", np))
        }
        return out
    }

    fun clearSession() { pending = null; pendingCall = null }
}
