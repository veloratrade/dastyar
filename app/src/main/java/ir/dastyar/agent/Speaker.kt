package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * صدای ولورا.
 * پیش‌فرض: Gemini TTS (فارسی طبیعی، اعراب را رعایت می‌کند). اگر نشد، موتور TTS گوشی.
 */
class Speaker(context: Context, private val prefs: Prefs) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var track: AudioTrack? = null
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()

    // ───── گزارش عیب‌یابی صدا (در تنظیمات قابل کپی است)
    private val diag = ArrayDeque<String>()
    fun log(msg: String) {
        val line = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date()) + " " + msg
        synchronized(diag) { diag.addLast(line); while (diag.size > 40) diag.removeFirst() }
        // logcat فقط در نسخه‌ی debug (نسخه‌ی release هیچ چیزی در logcat نمی‌نویسد)
        if (BuildConfig.DEBUG) android.util.Log.d("VeloraTTS", msg)
    }
    fun diagnostics(): String {
        val am = appContext.getSystemService(android.media.AudioManager::class.java)
        val head = "volume media=${am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}, " +
            "engine=${profile().engine} (now ${currentEngine()}, session=${lock.inSession}), edgeVoice=${edgeVoice()}, model=${profile().ttsModel}, voice=${profile().ttsVoice}, systemVoice=$sessionSystemVoice, systemFa=$languageAvailable, good=$good, lastError=$lastError\n"
        return head + synchronized(diag) { diag.joinToString("\n") }
    }

    /** اگر صدای مدیا صفر است، صدا شنیده نمی‌شود: تا نصف زیادش کن و خبر بده. */
    private fun ensureVolume() {
        try {
            val am = appContext.getSystemService(android.media.AudioManager::class.java)
            val st = android.media.AudioManager.STREAM_MUSIC
            val v = am.getStreamVolume(st); val max = am.getStreamMaxVolume(st)
            if (v <= max / 8) {
                am.setStreamVolume(st, (max * 0.5).toInt().coerceAtLeast(1), android.media.AudioManager.FLAG_SHOW_UI)
                log("media volume was $v/$max → raised")
                scope.launch { android.widget.Toast.makeText(appContext, "صدای مدیا خیلی کم بود؛ زیادش کردم تا صدای ولورا شنیده شود.", android.widget.Toast.LENGTH_LONG).show() }
            }
        } catch (e: Exception) { log("volume check failed: ${e.message}") }
    }

    /** وضعیت گفتن، برای انیمیشن گوی. */
    val speakingListeners = mutableSetOf<(Boolean) -> Unit>()
    @Volatile var isSpeaking = false
        private set

    /** سقف زمانی جمله‌ی فعلی (SpeakWatchdog) */
    @Volatile private var speakDeadline = 0L
    /** «در حال گفتن» بیش از حد طول کشیده (پخش گیر کرده)؟ */
    fun overdue(): Boolean = SpeakWatchdog.overdue(System.currentTimeMillis(), speakDeadline, isSpeaking)

    /**
     * 2.16: پخش گیر کرده بود (watchdog): صدا قطع می‌شود و موتوری که گیر کرد برای بقیه‌ی گفت‌وگو کنار می‌رود
     * (یک بار پایین رفتن، طبق قانون صدای یکدست) تا جمله‌ی بعد دوباره گیر نکند.
     */
    fun recoverStall() {
        val e = currentEngine()
        log("watchdog: speaking overdue on $e → stop")
        if (e != "system") lockFallback(e, "playback stalled")
        halt()
    }

    private fun setSpeaking(v: Boolean) {
        if (!v) AudioCapture.ownPlaybackEndedAt = System.currentTimeMillis()
        if (isSpeaking == v) return
        isSpeaking = v
        scope.launch { speakingListeners.toList().forEach { it(v) } }
    }

    // ───── موتور گوشی
    private var sysReady = false
    @Volatile private var sysUtterance: String? = null
    var languageAvailable = true
        private set
    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        sysReady = status == TextToSpeech.SUCCESS
        if (sysReady) applyLanguage()
    }.apply {
        // 2.16: فقط رویدادهای جمله‌ی فعلی؛ onStart دیرهنگامِ جمله‌ی قطع‌شده دیگر isSpeaking را برای همیشه روشن نمی‌گذارد (onStop هم بود که صدا زده نمی‌شد)
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { if (id != null && id == sysUtterance) setSpeaking(true) }
            override fun onDone(id: String?) { if (id == sysUtterance) { sysUtterance = null; setSpeaking(false) } }
            override fun onStop(id: String?, interrupted: Boolean) { if (id == sysUtterance) { sysUtterance = null; setSpeaking(false) } }
            @Deprecated("") override fun onError(id: String?) { if (id == sysUtterance) { sysUtterance = null; setSpeaking(false) } }
        })
    }

    fun applyLanguage() {
        if (!sysReady) return
        val p = profile()
        val loc = if (p.language.startsWith("fa")) Locale("fa", "IR") else Locale.US
        val r = tts.setLanguage(loc)
        languageAvailable = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        tts.setSpeechRate(p.rate)
    }

    private fun clean(text: String) = text.replace(Regex("[\\p{So}\\p{Cn}*_#`]"), " ").trim()

    // ───── صدای ثابت (2.16: VoiceLock)
    // علت «پریدن صدا» (تا 2.14): هر جمله جداگانه از اول زنجیره‌ی Live → Edge → گوشی را امتحان می‌کرد. 2.15 پشتیبان را قفل کرد،
    // ولی سه راه باقی ماند (جزئیات در VoiceLock.kt): رفت‌وبرگشت Edge↔گوشی وقتی گوشی فارسی نداشت، خواندن دوباره‌ی تنظیمات صدا
    // در هر جمله، و کارهای بیرون از گفت‌وگو (تایپی/تأییدها) با قفل ۳ دقیقه‌ای. حالا در هر گفت‌وگو یا کار:
    // تنظیمات صدا یک‌بار عکس گرفته می‌شود، موتور فقط یک‌بار پایین می‌رود و برنمی‌گردد، مدل Gemini TTS/Live و صدای گوشی ثابت می‌ماند.

    private val lock = VoiceLock()
    @Volatile private var sessionProfile: VoiceProfile? = null
    /** صدای گوشیِ انتخاب‌شده برای این گفت‌وگو (اسم)؛ null یعنی هنوز انتخاب نشده */
    @Volatile private var sessionSystemVoice: String? = null
    @Volatile private var warnedNoFa = false

    private fun snapshot() = VoiceProfile(prefs.ttsEngine, prefs.ttsVoice, prefs.edgeVoice, prefs.language, prefs.speechRate, prefs.ttsModel)
    /** تنظیمات صدای فعلی: داخل گفت‌وگو همان عکس شروع، بیرون از آن تازه. */
    private fun profile(): VoiceProfile = sessionProfile ?: snapshot()

    private fun primaryEngine(): String {
        val e = profile().engine
        return if ((e == "live" || e == "gemini") && prefs.apiKey.isBlank()) "edge" else e
    }

    /** موتوری که الان باید حرف بزند. */
    private fun currentEngine(): String = lock.current(primaryEngine())

    private fun lockFallback(failed: String, why: String): String {
        val next = lock.failed(failed) ?: "system"
        log("voice locked to $next (${if (lock.inSession) "until end of conversation" else "for ${FALLBACK_COOLDOWN_MS / 60_000} min"}): $why")
        return next
    }

    /** شروع گفت‌وگوی صوتی یا یک کار: از این‌جا تا endSession متناظر صدا عوض نمی‌شود (تودرتو شمرده می‌شود). */
    fun beginSession() {
        if (lock.begin()) {
            sessionProfile = snapshot()
            sessionSystemVoice = null
            warnedNoFa = false
            pinnedInSession = false
            primarySpoke = false; noticeGiven = false
            live.beginSession(sessionProfile!!.ttsVoice)
        }
    }

    fun endSession() {
        if (lock.end()) {
            sessionProfile = null
            sessionSystemVoice = null
            pinnedInSession = false
            live.endSession()
        }
    }

    /** صدای Edge هم‌جنسِ صدایی که کاربر انتخاب کرده. */
    private fun edgeVoice(p: VoiceProfile = profile()): String =
        if (p.engine == "edge") p.edgeVoice
        else if (Prefs.isFemale(p.ttsVoice)) EdgeTts.FEMALE else EdgeTts.MALE

    private fun wantFemale(p: VoiceProfile = profile()): Boolean =
        if (p.engine == "edge") p.edgeVoice != EdgeTts.MALE else Prefs.isFemale(p.ttsVoice)

    /** متن را می‌خواند؛ onDone بعد از تمام شدن صدا صدا زده می‌شود. */
    /** 2.16: لایه‌ی دوم ضد تکرار (SpeechDedupe.kt) */
    private val dedupe = SpeechDedupe()
    /** موتور اصلی در این گفت‌وگو دست‌کم یک جمله گفته (برای اعلام کوتاهِ عوض شدن صدا) */
    @Volatile private var primarySpoke = false
    @Volatile private var noticeGiven = false

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val t = clean(text)
        // همان جمله همین الان در حال پخش است یا تازه گفته شد: دوباره گفته نمی‌شود (ریشه‌ی تکرار در SpeechDedupe.kt)
        if (dedupe.shouldSkip(t, System.currentTimeMillis(), isSpeaking)) {
            log("speak: duplicate skipped (${t.length} chars)")
            if (isSpeaking) scope.launch { while (isSpeaking) kotlinx.coroutines.delay(100); onDone?.invoke() } else onDone?.invoke()
            return
        }
        // 2.16: پخش‌ها پشت سر هم (نه هم‌پوشان): جمله‌ی تازه اول صبر می‌کند تا جمله‌ی قطع‌شده AudioTrack/اتصالش را کامل آزاد کند
        val prev = job
        halt()
        if (t.isBlank()) { onDone?.invoke(); return }
        dedupe.started(t)
        currentText = t; speakStartedAt = System.currentTimeMillis()
        // همین الان «در حال گفتن» شود تا کسی وسط حرف زدن گوش ندهد
        speakDeadline = SpeakWatchdog.deadlineMs(System.currentTimeMillis(), t.length)
        setSpeaking(true)
        // متن گفته‌شده (ممکن است اسم مخاطب یا متن پیام باشد) در نسخه‌ی release ثبت نمی‌شود؛ فقط طولش
        log(if (BuildConfig.DEBUG) "speak: ${t.take(40)}" else "speak: ${t.length} chars")
        ensureVolume()
        job = scope.launch {
            if (prev != null) kotlinx.coroutines.withTimeoutOrNull(800) { prev.join() }
            var ok = false
            var engine = currentEngine()
            val startEngine = engine
            if (engine == "live") {
                ok = try { live.speak(t) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { log("live error ${e.message}"); false }
                // شکست Live: همین جمله و بقیه‌ی گفت‌وگو با پشتیبانِ هم‌جنس (نه بی‌صدا، نه جمله‌به‌جمله عوض شدن)
                if (!ok && isActive) engine = lockFallback("live", "live failed")
            }
            if (engine == "gemini") {
                ok = try { speakGemini(t) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
                if (!ok && isActive) engine = lockFallback("gemini", "gemini tts failed")
            }
            // موتور اصلی وسط گفت‌وگو کنار رفت: یک بار کوتاه گفته می‌شود که صدا عوض شد (نه بی‌صدا، نه بی‌توضیح)
            var say = t
            if (!ok && isActive && engine != startEngine && lock.inSession && primarySpoke && !noticeGiven) {
                noticeGiven = true
                say = "صدام یه لحظه قطع شد؛ با این صدا ادامه می‌دم. $t"
            }
            if (!ok && isActive && engine == "edge") {
                // یک تلاش دوباره‌ی سریع در همان جمله تا یک قطعی لحظه‌ای کل گفت‌وگو را به صدای گوشی نبرد
                val t0 = System.currentTimeMillis()
                for (attempt in 0..1) {
                    ok = try { speakEdge(say) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { log("edge error: ${e.message}"); lastError = e.message; false }
                    if (ok || !isActive || System.currentTimeMillis() - t0 > 6000) break
                }
                // 2.16: صدای گوشی همیشه قفل می‌شود (حتی اگر فارسی بلد نباشد)؛ دیگر Edge↔گوشی جمله‌به‌جمله رفت‌وبرگشت نمی‌کند
                if (!ok && isActive) lockFallback("edge", "edge failed")
            }
            if (!ok && isActive) {
                log("tts system (${lastError?.take(120)}); system fa=$languageAvailable")
                val p = profile()
                if (sysReady) applyLanguage()
                if (!languageAvailable && p.language.startsWith("fa")) {
                    // گوشی صدای فارسی ندارد: متن فارسی با صدای انگلیسی خوانده نمی‌شود (صدای نامفهوم و متفاوت)؛ متن روی صفحه هست
                    if (!warnedNoFa) {
                        warnedNoFa = true
                        android.widget.Toast.makeText(appContext, "صدای ولورا پخش نشد (${lastError?.take(80) ?: "اینترنت در دسترس نیست"})؛ گوشی هم صدای فارسی ندارد. جواب‌ها روی صفحه نوشته می‌شوند.", android.widget.Toast.LENGTH_LONG).show()
                    }
                } else speakSystemAndWait(say)
            }
            if (ok && (startEngine == "live" || startEngine == "gemini") && engine == startEngine && lock.inSession) primarySpoke = true
            dedupe.finished(t, System.currentTimeMillis())
            setSpeaking(false)
            onDone?.invoke()
        }.also { j -> j.invokeOnCompletion { if (job === j || job == null) isSpeaking = false } }
    }

    /** وقتی دستیار شروع به گوش دادن می‌کند، اتصال صدا را از قبل آماده کن (فقط اگر واقعاً با Live حرف می‌زنیم). */
    fun prewarm() { if (currentEngine() == "live") try { live.prewarm() } catch (_: Exception) {} }

    /** بعد از تغییر تنظیمات صدا دوباره از موتور انتخابی شروع شود */
    fun resetEngine() {
        good = null; failUntil = 0L; lock.reset(); sessionSystemVoice = null
        // تغییر صدا از تنظیمات وسط گفت‌وگو: عکس تازه (تغییر خواسته‌ی خود کاربر است)
        if (lock.inSession) sessionProfile = snapshot()
        try { live.reset(sessionProfile?.ttsVoice) } catch (_: Exception) {}
    }

    // ───── 2.17: نوبت‌گیری (barge-in روی بلندگو)
    @Volatile var currentText = ""
        private set
    @Volatile private var speakStartedAt = 0L

    /** چه کسری از جمله‌ی فعلی واقعاً پخش شده (موقعیت پخش؛ برای موتور گوشی تخمین از زمان). قبل از stop() صدا زده شود. */
    fun spokenFraction(): Double {
        val played = OutputLevel.playedMs()
        return if (played >= 0) Interruption.fraction(played, OutputLevel.pushedMs(), currentText)
        else Interruption.fraction(System.currentTimeMillis() - speakStartedAt, -1, currentText)
    }

    /** آرام کردن فوری صدای ولورا وقتی کاربر شروع به حرف زدن کرد (قبل از تأیید کامل). */
    fun duck(on: Boolean) {
        val v = if (on) 0.25f else 1f
        try { track?.setVolume(v) } catch (_: Exception) {}
        try { player?.setVolume(v, v) } catch (_: Exception) {}
        try { live.duck(on) } catch (_: Exception) {}
    }

    /** قطع صدای فعلی (اتصال آماده‌ی Live برای جمله‌ی بعد حفظ می‌شود). */
    private fun halt() {
        OutputLevel.end()
        job?.cancel(); job = null
        try { player?.stop(); player?.release() } catch (_: Exception) {}
        player = null
        try { live.stop() } catch (_: Exception) {}
        // 2.16: AudioTrack فقط به دست صاحبش (کوروتینِ پخش) آزاد می‌شود؛ این‌جا فقط مکث و خالی. آزاد کردن از ترد دیگر وسط write()
        // همان «Unable to retrieve AudioTrack pointer for write()» لاگ واقعی بود.
        try { track?.pause(); track?.flush() } catch (_: Exception) {}
        track = null
        if (sysReady) tts.stop()
        setSpeaking(false)
    }

    /** قطع کامل: صدا و اتصال آماده‌ی Live هر دو بسته می‌شوند. */
    fun stop() {
        halt()
        try { live.closeSpare() } catch (_: Exception) {}
    }

    fun shutdown() { stop(); tts.shutdown() }

    private suspend fun speakSystemAndWait(text: String) {
        if (!sysReady) return
        applyLanguage()
        pickSystemVoice()
        val id = "d-${System.currentTimeMillis()}"
        sysUtterance = id
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        // صبر تا تمام شود (با سقف؛ موتور کندِ گوشی گاهی دیر شروع می‌کند)
        val t0 = System.currentTimeMillis()
        kotlinx.coroutines.delay(300)
        while (System.currentTimeMillis() - t0 < 1500 && !tts.isSpeaking && sysUtterance == id) kotlinx.coroutines.delay(100)
        while (tts.isSpeaking && System.currentTimeMillis() - t0 < 15_000L + text.length * 150L) kotlinx.coroutines.delay(150)
        if (sysUtterance == id) sysUtterance = null
    }

    private fun base(): String {
        val b = prefs.baseUrl.trimEnd('/')
        return if (b.endsWith("/v1beta") || b.endsWith("/v1")) b else "$b/v1beta"
    }

    /** آخرین خطای صدای Gemini (برای نمایش در تنظیمات) */
    @Volatile var lastError: String? = null

    /** Gemini TTS: متن اعراب‌دار → صدا. چند مدل و دو شکل API امتحان می‌شود. */
    private var good: Pair<String, String>? = null
    @Volatile private var pinnedInSession = false
    private var failUntil = 0L

    private suspend fun speakGemini(text: String): Boolean {
        if (System.currentTimeMillis() < failUntil) return false
        val models = listOf(profile().ttsModel, "gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts", "gemini-3.1-flash-tts-preview").distinct()
        // وسط گفت‌وگو فقط مدلی که همین گفت‌وگو با آن حرف زده (هر مدل رنگ صدای خودش را دارد)؛ شکستش = پشتیبانِ قفل‌شده، نه مدل دیگر
        val pinned = good
        val combos = if (lock.inSession && pinned != null && pinnedInSession) listOf(pinned)
            else (listOfNotNull(good) + models.flatMap { m -> listOf(m to "interactions", m to "generate") }).distinct().take(4)
        val started = System.currentTimeMillis()
        val audio = withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            for ((m, style) in combos) {
                // بیشتر از ۲۰ ثانیه منتظر صدا نماند؛ با صدای گوشی ادامه بده
                if (System.currentTimeMillis() - started > 20_000) break
                try {
                    val t0 = System.currentTimeMillis()
                    val r = if (style == "generate") ttsGenerate(m, text) else ttsInteractions(m, text)
                    log("$m/$style → ${r?.first?.size ?: 0} bytes @${r?.second} in ${System.currentTimeMillis() - t0}ms")
                    if (r != null) { lastError = null; good = m to style; if (lock.inSession) pinnedInSession = true; return@withContext r }
                } catch (e: Exception) { log("$m/$style error: ${e.message?.take(150)}"); errors.add("$m/$style: ${e.message}") }
            }
            lastError = errors.lastOrNull() ?: "پاسخ صوتی خالی بود"
            good = null
            failUntil = System.currentTimeMillis() + 5 * 60_000
            null
        } ?: return false
        playPcm(audio.first, audio.second)
        return true
    }

    private fun post(url: String, body: JSONObject): JSONObject {
        val req = Request.Builder().url(url)
            .header("x-goog-api-key", prefs.apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw Exception("HTTP ${r.code} ${txt.take(160)}")
            return JSONObject(txt)
        }
    }

    private fun ttsGenerate(model: String, text: String): Pair<ByteArray, Int>? {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", profile().ttsVoice)))))
        return findAudio(post("${base()}/models/$model:generateContent", body))
    }

    /** لحن: محاوره‌ای و طبیعی، مثل یک آدم واقعی */
    private fun style() = if (profile().language.startsWith("fa"))
        "casual, warm and natural conversational Tehrani Persian, relaxed pace, like chatting with a friend, not reading a book"
    else "casual, warm, natural and conversational, like chatting with a friend"

    private fun ttsInteractions(model: String, text: String): Pair<ByteArray, Int>? {
        val body = JSONObject()
            .put("model", model)
            .put("input", JSONArray().put(JSONObject().put("type", "user_input")
                .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text)
                    .put("annotations", JSONArray().put(JSONObject().put("type", "speech_metadata").put("style", style())))))))
            .put("response_format", JSONObject().put("type", "audio").put("mime_type", "audio/l16").put("sample_rate", 24000))
            .put("generation_config", JSONObject().put("speech_config", JSONArray().put(JSONObject().put("voice", profile().ttsVoice))))
        return findAudio(post("${base()}/interactions", body))
    }

    /** دنبال اولین داده‌ی صوتی base64 در پاسخ می‌گردد (هر دو شکل API). */
    private fun findAudio(o: Any?): Pair<ByteArray, Int>? {
        when (o) {
            is JSONObject -> {
                val inline = o.optJSONObject("inlineData")
                if (inline != null && inline.has("data")) {
                    val mime = inline.optString("mimeType")
                    val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                    return Base64.decode(inline.getString("data"), Base64.DEFAULT) to rate
                }
                val type = o.optString("type")
                if (o.has("data") && (type.contains("audio") || o.optString("mime_type").startsWith("audio") || o.optString("mimeType").startsWith("audio"))) {
                    val rate = o.optInt("sample_rate", 24000)
                    return Base64.decode(o.getString("data"), Base64.DEFAULT) to rate
                }
                for (k in o.keys()) findAudio(o.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until o.length()) findAudio(o.opt(i))?.let { return it }
        }
        return null
    }

    private suspend fun playPcm(raw: ByteArray, defaultRate: Int) {
        var data = raw
        var rate = defaultRate
        if (raw.size > 44 && String(raw, 0, 4) == "RIFF") {
            rate = ByteBuffer.wrap(raw, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
            var off = 12
            while (off + 8 < raw.size) {
                val id = String(raw, off, 4)
                val len = ByteBuffer.wrap(raw, off + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (id == "data") { data = raw.copyOfRange(off + 8, minOf(raw.size, off + 8 + len)); break }
                off += 8 + len
            }
        }
        if (playWithMediaPlayer(data, rate)) return
        log("MediaPlayer failed, using AudioTrack")
        playWithTrack(data, rate)
    }

    /**
     * صدای گوشی: یک صدای آفلاینِ ثابت (همان در همه‌ی جمله‌های گفت‌وگو). صدای «شبکه‌ای» موتور گوگل بسته به اینترنت
     * جمله‌به‌جمله با نسخه‌ی آفلاینش عوض می‌شد؛ حالا با SystemVoicePick فقط صدای آفلاین انتخاب و با اسم قفل می‌شود.
     */
    private fun pickSystemVoice() {
        try {
            val p = profile()
            val lang = if (p.language.startsWith("fa")) "fa" else "en"
            val all = tts.voices ?: return
            val pinned = sessionSystemVoice
            val v = if (pinned != null) all.firstOrNull { it.name == pinned } else {
                val cands = all.map { SystemVoicePick.V(it.name, it.locale.language, it.isNetworkConnectionRequired, it.quality, it.features ?: emptySet(),
                    it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true) }
                SystemVoicePick.choose(cands, lang, wantFemale(p))?.let { c -> all.firstOrNull { it.name == c.name } }
            } ?: return
            if (lock.inSession) sessionSystemVoice = v.name
            if (tts.voice?.name != v.name) tts.setVoice(v)
            log("system voice ${v.name}")
        } catch (_: Exception) {}
    }

    private var player: android.media.MediaPlayer? = null
    private val live by lazy { LiveTts(prefs) { log(it) } }

    /** صدای رایگان مایکروسافت (MP3) */
    private suspend fun speakEdge(text: String): Boolean {
        val t0 = System.currentTimeMillis()
        val voice = edgeVoice()
        val mp3 = EdgeTts.synth(text, voice, ((profile().rate - 1f) * 100).toInt().coerceIn(-50, 50))
        log("edge $voice → ${mp3.size} bytes in ${System.currentTimeMillis() - t0}ms")
        lastError = null
        val f = java.io.File(appContext.cacheDir, "tts.mp3")
        withContext(Dispatchers.IO) { f.writeBytes(mp3) }
        return playFile(f)
    }

    /** پخش با MediaPlayer از یک فایل WAV موقت (روی گوشی‌های سامسونگ مطمئن‌تر است). */
    private suspend fun playWithMediaPlayer(pcm: ByteArray, rate: Int): Boolean {
        val f = java.io.File(appContext.cacheDir, "tts.wav")
        withContext(Dispatchers.IO) { f.writeBytes(AudioCapture.wav(pcm, rate)) }
        // گوی با همین PCM و موقعیت واقعی پخش می‌تپد
        OutputLevel.begin(rate) { (player?.currentPosition ?: 0).toLong() * rate / 1000 }
        OutputLevel.push(pcm)
        return try { playFile(f) } finally { OutputLevel.end() }
    }

    private suspend fun playFile(f: java.io.File): Boolean {
        val am = appContext.getSystemService(android.media.AudioManager::class.java)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
        return try {
            am.requestAudioFocus(focus)
            kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { cont ->
                val mp = android.media.MediaPlayer()
                player = mp
                mp.setAudioAttributes(attrs)
                mp.setDataSource(f.absolutePath)
                mp.setOnCompletionListener { log("played ${f.name}"); it.release(); if (player === it) player = null; if (cont.isActive) cont.resume(true) {} }
                var startedAt = 0L
                // 2.16: خطای MediaPlayer بعد از این‌که صدا واقعاً پخش شده «شکست» نیست؛ قبلاً همان جمله دوباره با AudioTrack/Edge/گوشی گفته می‌شد
                mp.setOnErrorListener { p, w, x ->
                    val audible = startedAt > 0 && System.currentTimeMillis() - startedAt > 300
                    log("MediaPlayer error $w/$x${if (audible) " after playback started → not replayed" else ""}")
                    p.release(); if (player === p) player = null; if (cont.isActive) cont.resume(audible) {}; true }
                mp.setOnPreparedListener { it.start(); startedAt = System.currentTimeMillis() }
                cont.invokeOnCancellation { try { mp.stop(); mp.release() } catch (_: Exception) {}; if (player === mp) player = null }
                mp.prepareAsync()
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { log("MediaPlayer exception ${e.message}"); false
        } finally { am.abandonAudioFocusRequest(focus) }
    }

    private suspend fun playWithTrack(data: ByteArray, rate: Int) = withContext(Dispatchers.IO) {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (android.os.Build.VERSION.SDK_INT >= 31) try { t.setStartThresholdInFrames((rate / 10).coerceAtLeast(1)) } catch (_: Exception) {}
        track = t
        t.play()
        OutputLevel.begin(rate) { t.playbackHeadPosition.toLong() and 0xffffffffL }
        OutputLevel.push(data)
        try {
            if (!TrackWriter.writeAll(t, data) { isActive }) return@withContext Unit
            // 2.16: قبلاً بی‌سقف تا رسیدن موقعیت پخش به آخر صبر می‌کرد؛ دنباله‌ی پخش‌نشده یعنی «در حال گفتن» برای همیشه (TurnRearm.kt)
            val totalFrames = (data.size / 2).toLong()
            TrackWriter.writeAll(t, ByteArray(maxOf(minBuf, 8192)), maxWaitMs = 1500) { isActive }
            val w = PlaybackWait(totalFrames, rate, System.currentTimeMillis(), t.playbackHeadPosition.toLong() and 0xffffffffL)
            while (isActive && t.playState == AudioTrack.PLAYSTATE_PLAYING && !w.done(System.currentTimeMillis(), t.playbackHeadPosition.toLong() and 0xffffffffL)) {
                kotlinx.coroutines.delay(50)
            }
        } finally {
            OutputLevel.end()
            try { t.stop() } catch (_: Exception) {}
            try { t.release() } catch (_: Exception) {}
            if (track === t) track = null
        }
        Unit
    }

    companion object {
        /** بیرون از گفت‌وگو، بعد از شکست موتور اصلی چند دقیقه با پشتیبان بماند (بدون تلاش دوباره در هر جمله). */
        const val FALLBACK_COOLDOWN_MS = 3 * 60_000L
    }
}
