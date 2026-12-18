package ir.dastyar.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * حلقه‌ی ایجنت: درخواست ← فهرست المان‌ها + اسکرین‌شات ← Gemini (function calling) ← یک اقدام ← تکرار.
 */
class AgentRunner(private val service: AgentService, private val prefs: Prefs) {

    private val gemini = GeminiClient(prefs)

    /** اگر قدم قبلی ask_user بود، گفت‌وگو ادامه پیدا می‌کند. */
    private var pending: JSONArray? = null
    private var pendingCall: FunctionCall? = null
    private var pendingAt = 0L

    suspend fun run(request: String) {
        val maxSteps = prefs.maxSteps.coerceIn(1, 25)
        val continuing = pending != null && pendingCall != null && System.currentTimeMillis() - pendingAt < 10 * 60_000
        val memory = if (!continuing && prefs.lastReply.isNotBlank()) "آخرین پاسخ تو: ${prefs.lastReply}" else ""
        val contents: JSONArray = if (continuing) pending!! else JSONArray()

        val system = Tools.systemPrompt(prefs, memory)
        var lastCall: FunctionCall? = if (continuing) pendingCall else null
        var lastResult = if (continuing) "پاسخ کاربر: $request" else ""
        var firstUserText = if (continuing) "" else "درخواست کاربر: $request"
        pending = null; pendingCall = null

        service.overlay.showRunning(request)
        delay(700) // فرصت برای کنار رفتن اپ خودمان

        for (step in 1..maxSteps) {
            service.overlay.setStep(step, maxSteps)

            // ۱) دیدن صفحه
            val state = service.readScreen()
            val shot = if (prefs.sendScreenshot && !state.hasPasswordField) service.captureScreenshotBase64() else null

            val parts = JSONArray()
            if (lastCall != null) {
                val fr = JSONObject().put("name", lastCall.name)
                    .put("response", JSONObject().put("result", lastResult))
                lastCall.id?.let { fr.put("id", it) }
                parts.put(JSONObject().put("functionResponse", fr))
            }
            val obs = StringBuilder()
            if (firstUserText.isNotEmpty()) { obs.append(firstUserText).append("\n\n"); firstUserText = "" }
            obs.append("قدم $step از $maxSteps.\n").append(state.description)
            if (state.hasPasswordField) obs.append("\n(یک فیلد رمز روی صفحه است؛ به همین دلیل اسکرین‌شات فرستاده نشد.)")
            else if (shot == null && prefs.sendScreenshot) obs.append("\n(اسکرین‌شات در دسترس نیست؛ فقط از فهرست استفاده کن.)")
            parts.put(JSONObject().put("text", obs.toString()))
            if (shot != null) parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", shot)))
            contents.put(JSONObject().put("role", "user").put("parts", parts))

            // ۲) فکر کردن
            service.overlay.setStatus("در حال فکر کردن…")
            val turn = gemini.generate(system, trimmed(contents), Tools.declarations)
            contents.put(turn.rawContent)

            val call = turn.call
            if (call == null) {
                val msg = turn.text.ifBlank { "پاسخی دریافت نشد." }
                finish(msg, msg, true)
                return
            }

            // ۳) انجام دادن
            val desc = call.args.optString("description").ifBlank { call.name }
            service.overlay.setStatus(desc)
            if (prefs.speakSteps && call.name != "finish" && call.name != "ask_user") service.speaker.speak(desc)

            when (call.name) {
                "finish" -> {
                    finish(call.args.optString("message"), call.args.optString("speech"), call.args.optBoolean("success", true))
                    return
                }
                "ask_user" -> {
                    val q = call.args.optString("question")
                    pending = contents
                    pendingCall = call
                    pendingAt = System.currentTimeMillis()
                    prefs.lastReply = q
                    service.overlay.showQuestion(q)
                    if (prefs.speakReplies) service.speaker.speak(call.args.optString("speech").ifBlank { q })
                    service.onReply(q)
                    return
                }
            }

            lastResult = try {
                service.actions.execute(call, state)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "خطا: ${e.message}"
            }
            lastCall = call
            if (lastResult.startsWith("REJECTED")) {
                service.overlay.setStatus("کاربر تأیید نکرد.")
            }
            delay(900)
        }
        finish("به سقف $maxSteps قدم رسیدم و کار کامل نشد.", "بِه سَقفِ قَدَم‌ها رِسیدَم و کار کامِل نَشُد.", false)
    }

    private fun finish(message: String, speech: String, success: Boolean) {
        val msg = message.ifBlank { if (success) "انجام شد." else "نشد." }
        prefs.lastReply = msg
        service.overlay.showDone(msg, success)
        if (prefs.speakReplies) service.speaker.speak(speech.ifBlank { msg })
        service.onReply(msg)
    }

    /**
     * فقط آخرین اسکرین‌شات فرستاده می‌شود و تاریخچه کوتاه نگه داشته می‌شود تا سهمیه‌ی رایگان زود تمام نشود.
     * ترتیب: [user(درخواست)] + آخرین ۱۲ پیام، طوری که اولین پیامِ بعد از درخواست از نوع model باشد.
     */
    private fun trimmed(all: JSONArray): JSONArray {
        val list = (0 until all.length()).map { all.getJSONObject(it) }
        val keep = if (list.size <= 13) list else {
            var tail = list.takeLast(12)
            if (tail.first().optString("role") != "model") tail = tail.drop(1)
            listOf(list.first()) + tail
        }
        val out = JSONArray()
        keep.forEachIndexed { i, c ->
            if (i == keep.lastIndex) { out.put(c); return@forEachIndexed }
            if (c.optString("role") != "user") { out.put(c); return@forEachIndexed }
            val parts = c.optJSONArray("parts") ?: JSONArray()
            val np = JSONArray()
            for (j in 0 until parts.length()) {
                val p = parts.getJSONObject(j)
                if (p.has("inlineData")) continue
                if (p.has("text") && i != 0) {
                    // فهرست المان‌های قدیمی را کوتاه کن
                    np.put(JSONObject().put("text", p.getString("text").take(400) + if (p.getString("text").length > 400) "\n…(فهرست قدیمی خلاصه شد)" else ""))
                } else np.put(p)
            }
            out.put(JSONObject().put("role", "user").put("parts", np))
        }
        return out
    }

    fun clearSession() { pending = null; pendingCall = null }
}
