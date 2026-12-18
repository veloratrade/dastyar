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
    /** 2.16: جمله‌ای که در همین کار با say گفته شده، با finish/ask_user دوباره گفته نمی‌شود (SpeechDedupe.kt) */
    private val spoken = SpeechDedupe()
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

    /** دستیار سؤالی پرسیده (ask_user) و منتظر جواب است؟ */
    val hasPendingQuestion: Boolean get() = pending != null && pendingCall != null && System.currentTimeMillis() - pendingAt < 2 * 60_000

    /** اقدام‌هایی که صفحه را عوض می‌کنند؛ finish هم‌نوبت با این‌ها پذیرفته نمی‌شود تا نتیجه اول دیده شود. */
    private val screenChanging = setOf("tap", "long_press", "tap_xy", "swipe", "type_text", "scroll")
    /** اقدام‌هایی که فقط می‌خوانند و مدرک پایان لازم ندارند */
    private val readOnly = setOf("read_page", "say", "wait", "find_file", "remember", "forget")
    /** ابزارهای یک‌قدمی Intent: بعدشان finish هم‌نوبت مجاز است (نتیجه‌شان با resolve/بررسی خودِ ابزار تأیید می‌شود) */
    private val oneStep = setOf("play_media", "media_control", "open_url", "camera", "global_action", "open_app", "place_call", "smart_call", "remember", "forget")

    /** گفت‌وگوی تازه: سؤال نیمه‌کاره‌ی قبلی فراموش شود تا دستور جدید با کار قدیمی قاطی نشود. */
    fun clearPending() { pending = null; pendingCall = null }

    private fun log(tool: String, pkg: String, res: String) {
        try {
            val p = DastyarApp.app.prefs
            p.actionLog = ActionLog.append(p.actionLog, ActionLog.line(System.currentTimeMillis(), tool, pkg, service.actions.lastRisk, ActionLog.outcomeOf(res)))
        } catch (_: Exception) {}
    }

    private var taskSeq = 0L

    /** 2.17: حافظه‌ی پایدار (Memory.kt) */
    private val mem get() = DastyarApp.app.memory

    suspend fun run(request: String, fromApp: Boolean, hint: String = "") {
        val memOn = prefs.memoryEnabled
        if (memOn) mem.beginTurn(request)
        try {
            runInner(request, fromApp, hint, memOn)
        } finally {
            // کار وسطش قطع شد (گفت‌وگو بسته شد، خطای شبکه، اپ بسته شد…): به‌عنوان کار نیمه‌کاره ثبت می‌شود تا دفعه‌ی بعد ادامه‌اش پیشنهاد شود
            if (memOn && mem.turnOpen) try { mem.endTurn("(کار وسطش قطع شد)", interrupted = true) } catch (_: Exception) {}
        }
    }

    /** ثبت ابزار در حافظه */
    private fun memTool(memOn: Boolean, call: FunctionCall, res: String) { if (memOn) try { mem.onTool(call.name, call.args, res) } catch (_: Exception) {} }
    private fun memEnd(memOn: Boolean, text: String, success: Boolean = true, asked: Boolean = false, args: JSONObject? = null) {
        if (!memOn) return
        try { args?.let { mem.onModelContext(it) }; mem.endTurn(text, success = success, askedQuestion = asked) } catch (_: Exception) {}
    }

    private suspend fun runInner(request: String, fromApp: Boolean, hint: String, memOn: Boolean) {
        val maxSteps = prefs.maxSteps.coerceIn(1, 25)
        val continuing = pending != null && pendingCall != null && System.currentTimeMillis() - pendingAt < 2 * 60_000
        // 2.17: به‌جای ۴ پیام بریده‌شده‌ی ۳ دقیقه‌ی اخیر: تاریخچه‌ی پایدار + زمینه + واقعیت‌های کاربر (با بودجه‌ی توکن)
        val memory = if (memOn) mem.systemBlock() else ""
        val coref = if (memOn) mem.resolve(request) else null
        val corefNote = coref?.let { "\n(${it.hint})" } ?: ""
        val contents: JSONArray = if (continuing) pending!! else JSONArray()
        // درخواست تازه: هیچ تأییدی از کار قبلی به این کار منتقل نمی‌شود (جواب سؤال همان کار را ادامه می‌دهد)
        if (!continuing) { service.actions.newTask(++taskSeq); phoneActions = false; finishRejects = 0; spoken.newTask() }

        val system = Tools.systemPrompt(prefs, memory)
        var lastCalls: List<Pair<FunctionCall, String>> =
            if (continuing) listOf(pendingCall!! to "پاسخ کاربر: $request\n(اگر این پاسخ ربطی به سؤالت ندارد، آن را یک درخواست جدید حساب کن و کار قبلی را ول کن.)" + (if (hint.isNotBlank()) "\n$hint" else "") + corefNote) else emptyList()
        var lastResult = if (continuing) "پاسخ کاربر: $request" else ""
        // متن کامل درخواست (بدون بریدن) همیشه اول همین نوبت به مدل می‌رسد
        var firstUserText = if (continuing) "" else "درخواست کاربر: $request" + (if (hint.isNotBlank()) "\n$hint" else "") + corefNote
        pending = null; pendingCall = null
        var prevSnap: ScreenSnap? = null

        if (!fromApp) service.overlay.showRunning(request)

        // «فلان برنامه رو باز کن» بدون فکر کردن مستقیم باز می‌شود؛ فقط اگر اپ قطعی پیدا شد و واقعاً جلو آمد
        if (!continuing) openAppTarget(request)?.let { target ->
            val r = service.actions.openApp(target, "")
            log("open_app", service.foregroundPackage() ?: "", r)
            memTool(memOn, FunctionCall(null, "open_app", JSONObject().put("name", target)), r)
            if (r.startsWith(FinishGate.VERIFIED)) {
                val name = r.substringAfter("«").substringBefore("»")
                memEnd(memOn, "$name رو باز کردم.")
                service.onReply("$name رو باز کردم.", "$name رو باز کَردَم.")
                return
            }
            // مبهم یا پیدا نشد: مدل از کاربر می‌پرسد (نتیجه در اولین قدم به مدل داده می‌شود)
            firstUserText += "\n(نتیجه‌ی تلاش برنامه برای باز کردن «$target»: $r)"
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
            obs.append(StepLabels.modelHeader(step, maxSteps))
            // خلاصه‌ی تغییر صفحه نسبت به قدم قبل (ScreenDiff)
            if (prevSnap != null && lastCalls.any { it.first.name !in readOnly }) obs.append("نتیجه‌ی اقدام قبلی روی صفحه: ").append(ScreenDiff.summarize(prevSnap, state.snap)).append('\n')
            prevSnap = state.snap
            if (inOwnApp) obs.append("کاربر الان داخل اپ ولورا (صفحه‌ی گفت‌وگو) است. اگر کار به گوشی نیاز دارد open_app یا global_action(home) بزن؛ اگر فقط سؤال یا گپ است، مستقیم finish کن.\n")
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
                // 2.16: پاسخ بی‌ابزار و بی‌متن قبلاً «پاسخی دریافت نشد.» بود؛ حالا روشن می‌گوید چه کند
                if (turn.text.isBlank()) { TurnFallback.log(TurnFallback.Drop.MODEL_EMPTY); memEnd(memOn, TurnFallback.MODEL_EMPTY, success = false); service.onReply(TurnFallback.MODEL_EMPTY, TurnFallback.MODEL_EMPTY_SPOKEN, success = false) }
                else { memEnd(memOn, turn.text); service.onReply(turn.text) }
                return
            }

            val results = mutableListOf<Pair<FunctionCall, String>>()
            var stopBatch = false
            var lastName = ""
            var changedScreen = false
            // محافظ گره‌ی کهنه: بعد از هر اقدام تغییردهنده در همین نوبت، اقدام‌های بعدی اعتبارسنجی می‌شوند
            var screenTouched = false
            val snapBefore = state.snap.fingerprint()
            for ((i, call) in calls.withIndex()) {
                if (i >= 3) stopBatch = true
                // بعد از یک اقدام یک‌قدمیِ موفق (پخش آهنگ، باز کردن لینک، دوربین…) اجازه‌ی finish در همان نوبت (از دروازه‌ی مدرک هم رد می‌شود)
                val quickFinish = stopBatch && call.name == "finish" && lastName in oneStep &&
                    results.lastOrNull()?.second?.let { !it.startsWith("خطا") && !it.startsWith("رد") && it != ActionExecutor.REJECTED && !it.startsWith("NOT_") && !it.startsWith("STALE") } == true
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
                        val claimed = call.args.optBoolean("success", true)
                        val evidence = call.args.optString("evidence")
                        val recent = lastCalls.map { it.second } + results.map { it.second }
                        val lastAct = (results.filter { it.first.name != "say" }.lastOrNull() ?: lastCalls.filter { it.first.name != "say" }.lastOrNull())?.second ?: ""
                        val verdict = FinishGate.check(claimed, evidence, state.description, recent, phoneActions, finishRejects, lastAct.startsWith(FinishGate.VERIFIED))
                        // موزیک: «در حال پخش» فقط با isMusicActive()==true
                        val musicTried = service.actions.music.lastVerified != null
                        if (claimed && musicTried && service.actions.music.lastVerified != true && !service.actions.music.waitPlaying(1500)) {
                            if (finishRejects == 0) {
                                finishRejects++
                                results.add(call to "finish پذیرفته نشد: موزیک الان واقعاً پخش نمی‌شود (AudioManager.isMusicActive=false). دکمه‌ی پخش یا اولین آهنگ را بزن و media_control(status) بزن؛ اگر نشد صادقانه با success=false بگو نتونستی پخش کنی.")
                                stopBatch = true; continue
                            }
                            memEnd(memOn, "نتونستم پخش رو شروع کنم.", success = false, args = call.args)
                            service.onReply("نتونستم پخش رو شروع کنم؛ اپ باز شد ولی آهنگی پخش نمی‌شه.", "نَتونِستَم پَخش رو شُروع کُنَم؛ اَپ باز شُد وَلی آهَنگی پَخش نِمی‌شه.", success = false)
                            return
                        }
                        when (verdict) {
                            FinishGate.Verdict.RETRY -> {
                                finishRejects++
                                results.add(call to "finish پذیرفته نشد: برای success=true باید evidence بدهی، یعنی متن یا المانی که همین الان روی صفحه (یا در نتیجه‌ی تأییدشده‌ی ابزار) موفقیت را نشان می‌دهد، مثلاً متن پیام فرستاده‌شده در چت، «ذخیره شد»، اسم فایل پیوست‌شده. اگر چنین نشانه‌ای نیست، بیشتر بررسی کن یا success=false بگذار.")
                                stopBatch = true; continue
                            }
                            FinishGate.Verdict.DOWNGRADE -> {
                                if (call.args.optBoolean("end_conversation", false)) service.requestSessionEnd()
                                memEnd(memOn, "مطمئن نیستم کامل انجام شده باشه.", success = false, args = call.args)
                                service.onReply("مطمئن نیستم کامل انجام شده باشه؛ نشونه‌ش رو روی صفحه ندیدم. یه نگاه بنداز.",
                                    "مُطمَئِن نیستَم کامِل اَنجام شُدِه باشه؛ نِشونه‌ش رو رویِ صَفحه نَدیدَم. یه نِگاه بِنداز.", success = false)
                                return
                            }
                            FinishGate.Verdict.ACCEPT -> {}
                        }
                        if (call.args.optBoolean("end_conversation", false)) service.requestSessionEnd()
                        val msg = StepLabels.clean(call.args.optString("message")).ifBlank { "انجام شد." }
                        val sp = call.args.optString("speech")
                        // همان جمله‌ای که say همین الان گفت دوباره گفته نشود (فقط نوشته می‌شود)
                        val repeat = spoken.alreadySaid(sp.ifBlank { msg }) || spoken.alreadySaid(msg)
                        if (repeat) service.speaker.log("finish: same as say → not spoken twice")
                        memEnd(memOn, msg, success = claimed, args = call.args)
                        service.onReply(msg, sp, speak = !repeat, success = claimed)
                        return
                    }
                    "ask_user" -> {
                        pending = contents; pendingCall = call; pendingAt = System.currentTimeMillis()
                        val q = StepLabels.clean(call.args.optString("question"))
                        val qs = call.args.optString("speech")
                        val repeat = spoken.alreadySaid(qs.ifBlank { q }) || spoken.alreadySaid(q)
                        memEnd(memOn, q, asked = true, args = call.args)
                        service.onReply(q, qs, speak = !repeat)
                        return
                    }
                }
                val desc = StepLabels.clean(if (call.name == "say") call.args.optString("text") else call.args.optString("description").ifBlank { call.name })
                service.overlay.setStatus(desc)
                service.notifyStep(desc)
                if (prefs.speakSteps && call.name != "say" && !service.speaker.isSpeaking) service.speaker.speak(desc)
                // اگر اقدام قبلی همین نوبت صفحه را واقعاً عوض کرده، اقدام‌های بعدی (که روی صفحه‌ی قدیمی انتخاب شده‌اند) اجرا نمی‌شوند
                if (screenTouched && call.name in screenChanging) {
                    val now = service.readScreen()
                    if (now.packageName != state.packageName || (now.snap.fingerprint() != snapBefore && call.name != "tap" && call.name != "long_press")) {
                        results.add(call to ActionExecutorTexts.STALE); stopBatch = true; continue
                    }
                }
                // say تکراری در همین کار (مدل گاهی هر نوبت همان جمله را می‌فرستد) دوباره گفته نمی‌شود
                if (call.name == "say") {
                    val st = call.args.optString("text")
                    if (spoken.alreadySaid(st)) { results.add(call to "گفته شد."); continue }
                    spoken.noteSaid(st)
                }
                val res = try {
                    service.actions.execute(call, state, afterChange = screenTouched)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "خطا: ${e.message}"
                }
                results.add(call to res)
                log(call.name, state.packageName, res)
                memTool(memOn, call, res)
                if (call.name == "say") continue
                if (call.name !in readOnly) { lastPhoneActionAt = System.currentTimeMillis(); phoneActions = true }
                if (call.name in screenChanging || (call.name == "global_action" && call.args.optString("action") == "back")) { changedScreen = true; screenTouched = true }
                lastName = call.name
                if (res.startsWith("خطا") || res.startsWith("رد") || res.startsWith("STALE") || res.startsWith("NEED_") || res.startsWith("AMBIGUOUS") || res.startsWith("MULTIPLE") || res == ActionExecutor.REJECTED ||
                    call.name in setOf("open_app", "global_action", "wait", "play_media", "open_url", "camera", "share_file", "place_call", "smart_call", "send_message", "pick_file")) stopBatch = true
                else if (calls.size > 1 && call.name in screenChanging) service.waitForUiIdle(200, 1200, needEvent = false)
            }
            // اگر مدل چند تابع فرستاد ولی بعضی اجرا نشدند (بعد از finish و ...)، برایشان هم پاسخ بده
            lastCalls = results
            lastResult = results.lastOrNull()?.second ?: ""
            // به‌جای تأخیر ثابت: صبر تا رویداد تغییر پنجره/محتوا و آرام شدن رابط (با سقف)
            if (lastName in setOf("open_app", "play_media", "open_url", "camera", "share_file", "send_message")) service.waitForUiIdle(450, 2500, needEvent = true)
            else if (lastName.isNotEmpty()) service.waitForUiIdle(250, 1200, needEvent = lastName in screenChanging)
        }
        memEnd(memOn, StepLabels.maxReached.first, success = false)
        service.onReply(StepLabels.maxReached.first, StepLabels.maxReached.second, success = false)
    }

    private var phoneActions = false
    private var finishRejects = 0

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
