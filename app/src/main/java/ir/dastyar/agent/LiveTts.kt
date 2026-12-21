package ir.dastyar.agent

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * صدای انسانی با Gemini Live (مدل‌های صوتی بومی). در طرح رایگان سقف روزانه ندارد
 * و صدا تکه‌تکه می‌رسد و همان لحظه پخش می‌شود.
 */
class LiveTts(private val prefs: Prefs, private val log: (String) -> Unit) {
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).pingInterval(10, TimeUnit.SECONDS).build()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var track: AudioTrack? = null
    private var goodModel: String? = null

    /**
     * کلید API فقط با هدر x-goog-api-key فرستاده می‌شود (همان کاری که SDK رسمی می‌کند)، حتی برای Base URL سفارشی (پراکسی).
     * بازگشت قدیمی به ?key= در آدرس حذف شد؛ اگر پراکسی هدر را رد کند، خطای روشن ثبت می‌شود و صدا به پشتیبان می‌رود.
     */
    private fun wsUrl(): String {
        val b = prefs.baseUrl.trimEnd('/').removeSuffix("/v1beta").removeSuffix("/v1")
        val host = b.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://")
        return "$host/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }

    private val customHost get() = !prefs.baseUrl.contains("generativelanguage.googleapis.com")

    private fun wsRequest(): Request = Request.Builder().url(wsUrl()).header("x-goog-api-key", prefs.apiKey).build()

    /** مدل‌هایی که languageCode را در setup نپذیرفتند؛ برای آن‌ها بدون languageCode وصل می‌شویم. */
    private val noLanguageCode = java.util.Collections.synchronizedSet(HashSet<String>())

    /** زبان گفتار: «fa» برای فارسی (بدون آن، مدل‌های Live به‌طور پیش‌فرض با لهجه‌ی en-US شرطی می‌شوند). */
    private fun languageCode(): String = if (prefs.language.startsWith("fa")) "fa" else "en-US"

    private fun style(): String = LivePayload.systemText(prefs.language.startsWith("fa"), strict = leakSeen)

    /**
     * ۲.۳۲.۴: رونوشت صدای خروجی نشان داد مدل Live چیزی جز متن (لحن/توضیح صحنه) گفت ⇒ از اتصال بعد دستورالعمل سخت‌گیرانه‌تر
     * ([LivePayload.STRICT_FA]) و اتصال آماده‌ی فعلی بسته می‌شود تا همین دستورالعمل تازه برسد. تا پایان عمر برنامه می‌ماند.
     */
    @Volatile var leakSeen = false
        private set

    /** ۲.۳۲.۹ §9: آیا آخرین جمله کلمه‌به‌کلمه خوانده شد (رونوشت خروجی)؟ UNKNOWN وقتی مدل رونوشت نداد */
    @Volatile var lastVerbatim: VerbatimCheck.Check = VerbatimCheck.Check(VerbatimCheck.Result.UNKNOWN)
        private set

    /** ۲.۳۲.۹: از اتصال بعد دستورالعمل سخت‌گیرانه (بعد از یک خواندن ناهم‌خوان) */
    fun forceStrict() { if (!leakSeen) { leakSeen = true; try { closeSpare() } catch (_: Exception) {} } }

    /** ۲.۳۰.۱: مدل‌هایی که outputAudioTranscription را در setup نپذیرفتند؛ برای آن‌ها بی رونوشت وصل می‌شویم (صدا مهم‌تر است). */
    private val noTranscription = java.util.Collections.synchronizedSet(HashSet<String>())

    /** آرام کردن صدای در حال پخش (barge-in) */
    fun duck(on: Boolean) { try { track?.setVolume(if (on) 0.25f else 1f) } catch (_: Exception) {} }

    fun stop() {
        OutputLevel.end()
        try { ws?.cancel() } catch (_: Exception) {}
        ws = null
        // track فقط به دست کوروتین پخش (صاحبش) آزاد می‌شود؛ آزاد کردن از این ترد وسط write() خطای
        // «Unable to retrieve AudioTrack pointer for write()» می‌دهد.
        try { track?.pause(); track?.flush() } catch (_: Exception) {}
        track = null
    }

    /** اتصال پیش‌گرم‌شده را ببند (پایان گفت‌وگو، توقف کاربر)، تا در پس‌زمینه باز نماند. */
    fun closeSpare() {
        val s = spare; spare = null
        try { s?.ws?.close(1000, null) } catch (_: Exception) {}
    }

    /** مدلی که در این گفت‌وگو حرف زده؛ تا پایان گفت‌وگو به مدل دیگری نمی‌رود (هر مدل رنگ صدای خودش را دارد). */
    @Volatile private var sessionModel: String? = null
    @Volatile private var inSession = false

    /** اسم صدا در شروع گفت‌وگو ثابت می‌شود (نه این‌که هر جمله دوباره از تنظیمات خوانده شود). */
    @Volatile private var sessionVoice: String? = null
    private fun voice(): String = sessionVoice ?: prefs.ttsVoice

    fun beginSession(voice: String? = null) { inSession = true; sessionModel = null; sessionVoice = voice }
    fun endSession() { inSession = false; sessionModel = null; sessionVoice = null; closeSpare() }

    /** بعد از عوض شدن صدا/مدل در تنظیمات */
    fun reset(voice: String? = null) { goodModel = null; sessionModel = null; if (inSession) sessionVoice = voice; closeSpare() }

    /**
     * کل تلاش (اتصال تا رسیدن اولین تکه‌ی صدا) زیر [budgetMs] می‌ماند تا گفت‌وگو گیر نکند.
     * false یعنی Live الان جواب نداد و Speaker برای بقیه‌ی گفت‌وگو سراغ پشتیبان هم‌جنس می‌رود.
     */
    suspend fun speak(text0: String, budgetMs: Long = 10_000, capture: java.io.ByteArrayOutputStream? = null, silent: Boolean = false): Boolean {
        // ۲.۳۲.۱۵ §62 (SpokenSink): در خود موتور؛ هیچ فراخواننده‌ای نمی‌تواند متن اِعراب‌دار/علامت‌دار بفرستد
        val text = SpokenSink.engineText(text0)
        val deadline = System.currentTimeMillis() + budgetMs
        val pinned = sessionModel
        lastFailHard = false
        var noNetwork = false; var authFails = 0; var tried = 0
        // در وسط گفت‌وگو فقط همان مدل؛ بیرون از آن اول مدلی که قبلاً کار کرده
        val models = if (pinned != null) listOf(pinned)
            else LiveModels.order(goodModel, prefs.liveModel)
        for (m in models) {
            tried++
            for (attempt in 0..1) {
                // اگر این جمله قطع شده (جمله‌ی تازه/قطع با صحبت کاربر)، تلاش دوباره نکن
                kotlinx.coroutines.currentCoroutineContext().let { if (it[kotlinx.coroutines.Job]?.isActive == false) throw kotlinx.coroutines.CancellationException("speak cancelled") }
                val left = deadline - System.currentTimeMillis()
                if (left < 1200) { log("live budget used up"); return false }
                val r = try { speakWith(m, text, deadline, capture, silent) } catch (e: kotlinx.coroutines.CancellationException) { stop(); throw e } catch (e: Exception) {
                    val msg = e.message ?: ""
                    log("live $m try$attempt error: ${msg.take(160)}")
                    // این مدل languageCode را نپذیرفت: همان مدل یک بار دیگر بدون آن — ولی نه وسط گفت‌وگویی که همین مدل با languageCode
                    // حرف زده (لهجه عوض می‌شد)؛ آن‌وقت شکست حساب می‌شود و Speaker پشتیبانِ قفل‌شده را می‌گیرد
                    // ۲.۳۰.۱: رونوشت صدای خروجی را این مدل نپذیرفت → همان مدل بی رونوشت (رونوشت فقط برای عیب‌یابی است)
                    if (msg.contains("transcription", true) && noTranscription.add(m)) -1
                    else if (msg.contains("language", true) && pinned == null && noLanguageCode.add(m)) -1
                    // اسم صدا را این مدل نپذیرفت: سراغ مدل بعدی (صدای کاربر عوض نمی‌شود)
                    else if (LiveModels.isNoNetwork(msg)) { noNetwork = true; 0 }
                    else if (LiveModels.isAuth(msg)) { authFails++; -3 }
                    else if (LiveModels.isFatal(msg)) -2 else if (LiveModels.isSlow(msg)) -3 else -1
                }
                if (r > 0) { goodModel = m; if (inSession) sessionModel = m; return true }
                if (r == 0) { if (noNetwork) lastFailHard = true; return false }
                // کند بود (setup/اولین صدا دیر): بی‌معطلی مدل بعدی، بدون تلاش دوباره روی همین مدل
                if (r == -3) break
                if (r == -2) {
                    // این مدل دیگر قابل استفاده نیست (مثلاً بازنشسته شده) → فراموشش کن
                    if (goodModel == m) goodModel = null
                    if (sessionModel == m) sessionModel = null
                    break
                }
                // خطای گذرا (اتصال/زمان): یک بار دیگر با همین مدل
            }
            // وسط گفت‌وگو مدل را عوض نکن؛ و مدلی که قبلاً کار می‌کرد و الان گذرا جواب نداد هم عوض نشود
            if (pinned != null) { lastFailHard = LiveModels.hardFailure(noNetwork, authFails, tried); return false }
            // بیرون از گفت‌وگوی سنجاق‌شده، هر سه مدل Live به ترتیب امتحان می‌شوند (تا سقف زمان) پیش از صدای گوشی
        }
        lastFailHard = LiveModels.hardFailure(noNetwork, authFails, tried)
        return false
    }

    /** ۲.۲۷.۱: آخرین شکست speak «سخت» بود (بی‌اینترنت یا 401/403 روی همه‌ی مدل‌ها)؟ Speaker قفل صدای گوشی را تا ۶۰ ثانیه نگه می‌دارد */
    @Volatile var lastFailHard = false
        private set

    /** یک اتصال آماده (setup شده) که فقط منتظر متن است؛ تا ۹۰ ثانیه قابل استفاده. */
    private class Conn(val model: String, val voice: String) {
        lateinit var ws: WebSocket
        val at = System.currentTimeMillis()
        val ready = kotlinx.coroutines.CompletableDeferred<Boolean>()
        @Volatile var onMsg: ((String) -> Unit)? = null
        @Volatile var onEnd: ((String?) -> Unit)? = null
        @Volatile var error: String? = null
        /** سرور اتصال آماده را بسته (حتی با کد عادی ۱۰۰۰)؛ دیگر قابل استفاده نیست */
        @Volatile var closed = false
        /** آخرین استفاده و تعداد جمله‌هایی که روی همین اتصال گفته شده (یک اتصال برای چند جمله‌ی یک گفت‌وگو) */
        @Volatile var lastUsed = at
        @Volatile var uses = 0
        fun usable(model: String, voice: String, maxAgeMs: Long) = !closed && error == null && this.model == model && this.voice == voice &&
            System.currentTimeMillis() - lastUsed < maxAgeMs && System.currentTimeMillis() - at < MAX_CONN_AGE_MS && uses < MAX_CONN_USES
    }
    @Volatile private var spare: Conn? = null

    private fun open(model: String): Conn {
        val c = Conn(model, voice())
        val setup = LivePayload.setup(model, c.voice, if (model !in noLanguageCode) languageCode() else null, style(), transcription = model !in noTranscription)
        fun msg(t: String) {
            if (!c.ready.isCompleted && t.contains("setupComplete")) { c.ready.complete(true); return }
            // سرور به‌زودی اتصال را می‌بندد (goAway): برای جمله‌ی بعد دوباره استفاده نشود
            if (t.contains("goAway")) c.closed = true
            c.onMsg?.invoke(t)
        }
        c.ws = http.newWebSocket(wsRequest(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup.toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) = msg(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = msg(bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                val e = if (code != 1000) "close $code $reason" else null
                c.closed = true
                c.error = c.error ?: e; c.ready.complete(false); c.onEnd?.invoke(e)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // پراکسی سفارشی هدر را قبول نکرد: کلید هرگز در آدرس گذاشته نمی‌شود؛ فقط خطای روشن
                val proxyRejected = customHost && response?.code in setOf(400, 401, 403)
                val e = if (proxyRejected) "proxy rejected x-goog-api-key header (${response?.code}); key is never sent in the URL" else "${response?.code ?: ""} ${t.message}"
                c.closed = true
                c.error = e; c.ready.complete(false); c.onEnd?.invoke(e)
            }
        })
        return c
    }

    /** وقتی دستیار شروع به گوش دادن می‌کند، اتصال صدا را از قبل آماده کن تا جواب بی‌معطلی گفته شود. */
    fun prewarm() {
        if (prefs.apiKey.isBlank()) return
        // همان مدلی که speak اول امتحان می‌کند (LiveModels.order)؛ وگرنه اتصال آماده با مدل دیگری باز می‌شد، speak آن را می‌بست و setup دوباره می‌زد
        val m = sessionModel ?: LiveModels.order(goodModel, prefs.liveModel).first()
        val s = spare
        if (s != null && s.usable(m, voice(), 80_000)) return
        try { s?.ws?.close(1000, null) } catch (_: Exception) {}
        spare = try { open(m) } catch (_: Exception) { null }
    }

    companion object {
        const val MAX_CONN_AGE_MS = 4 * 60_000L
        const val MAX_CONN_USES = 6
    }

    /** خروجی: تعداد بایت صدای پخش‌شده، یا ‎-1 اگر مدل در دسترس نبود. */
    /** [silent] (۲.۳۲.۲): فقط ساختن صدا برای ذخیره (سلام‌ها پیش از اولین استفاده)، بی پخش و بی مرجع پژواک */
    /**
     * ۲.۳۲.۴: آخرین جمله کامل و بی‌خطا تمام شد (turnComplete رسید، اتصال وسطش قطع نشد). لاگ ۲.۳۲.۳ (۱۵:۰۳:۵۱): صدای سلامی که با
     * «Socket closed» تمام شد هم ذخیره می‌شد؛ ممکن بود نصفه باشد و برای همیشه نصفه پخش شود.
     */
    @Volatile var lastComplete = false
        private set

    private suspend fun speakWith(model: String, text: String, deadline: Long, capture: java.io.ByteArrayOutputStream? = null, silent: Boolean = false): Int {
        lastComplete = false
        val t0 = System.currentTimeMillis()
        val chunks = Channel<ByteArray>(Channel.UNLIMITED)
        var setupError: String? = null
        var sawTurnComplete = false
        var sawGenerationComplete = false
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        val firstAudio = kotlinx.coroutines.CompletableDeferred<Unit>()
        val lastChunkAt = java.util.concurrent.atomic.AtomicLong(0)

        // ۲.۳۰.۱: نوبت فقط خودِ متن است؛ هیچ یادداشت لحن/دستورالعملی در آن نیست (LivePayload.turn، تست LivePayloadTest)
        val turn = LivePayload.turn(text)
        val heard = StringBuilder()

        val s = spare; spare = null
        // اتصال آماده‌ای که سرور بی‌صدا (کد ۱۰۰۰) بسته بود دوباره استفاده می‌شد → «بی‌صدا تا ته مهلت» → قفل پشتیبان و عوض شدن صدا
        val conn = if (s != null && LiveReuse.takeSpare(s.uses) && s.usable(model, voice(), 90_000)) s
            else { try { s?.ws?.close(1000, null) } catch (_: Exception) {}; open(model) }
        conn.onMsg = { msg ->
            val o = try { JSONObject(msg) } catch (_: Exception) { null }
            if (o != null) {
                o.optJSONObject("error")?.let { setupError = it.optString("message"); done.complete(Unit) }
                val sc = o.optJSONObject("serverContent")
                if (sc != null) {
                    val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
                    if (parts != null) for (i in 0 until parts.length()) {
                        val d = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                        if (d.optString("mimeType").startsWith("audio")) { chunks.trySend(android.util.Base64.decode(d.getString("data"), android.util.Base64.DEFAULT)); lastChunkAt.set(System.currentTimeMillis()); firstAudio.complete(Unit) }
                    }
                    sc.optJSONObject("outputTranscription")?.optString("text")?.let { if (it.isNotEmpty()) synchronized(heard) { heard.append(it) } }
                    if (sc.optBoolean("turnComplete")) { sawTurnComplete = true; done.complete(Unit) }
                    // ۲.۳۲.۱۴ §51 (LiveEnd): generationComplete پیش از turnComplete می‌رسد و رونوشت خروجی بینشان؛ تا TURN_GRACE_MS صبر (diag 302–306)
                    if (sc.optBoolean("generationComplete") && !sawGenerationComplete) {
                        sawGenerationComplete = true
                        Thread { try { Thread.sleep(LiveEnd.TURN_GRACE_MS) } catch (_: InterruptedException) {}; done.complete(Unit) }.apply { isDaemon = true; name = "live-gen-grace" }.start()
                    }
                }
            }
        }
        conn.onEnd = { e -> if (e != null) setupError = setupError ?: e; done.complete(Unit) }
        // مدل کند منتظر نمی‌ماند: setup حداکثر ۲٫۵ ثانیه و اولین صدا حداکثر ۳ ثانیه، بعد مدل بعدی (LiveModels.SETUP_MS/FIRST_AUDIO_MS)
        val setupMs = (deadline - System.currentTimeMillis()).coerceIn(500, LiveModels.SETUP_MS)
        val ok = try { withTimeout(setupMs) { conn.ready.await() } } catch (_: kotlinx.coroutines.TimeoutCancellationException) { false }
        if (!ok) {
            try { conn.ws.cancel() } catch (_: Exception) {}
            throw Exception(conn.error ?: "setup timeout")
        }
        val socket = conn.ws
        ws = socket
        log("live $model ready in ${System.currentTimeMillis() - t0}ms${if (conn === s) " (prewarmed)" else ""}")
        if (!socket.send(turn.toString())) { try { socket.cancel() } catch (_: Exception) {}; throw Exception("socket closed before send") }

        // پخش هم‌زمان با رسیدن تکه‌ها
        var played = 0
        kotlinx.coroutines.coroutineScope {
            val player = launch(kotlinx.coroutines.Dispatchers.IO) {
                var t: AudioTrack? = null
                // ۲.۲۴: PCM همین جمله مرجع حذف پژواک گفت‌وگوی هم‌زمان است (TtsEchoReference)
                val refFeed = TtsRefFeeder(24000)
                for (c in chunks) {
                    if (silent) { if (capture != null && capture.size() + c.size <= AckAudio.MAX_BYTES) capture.write(c); played += c.size; continue }
                    if (t == null) {
                        log("live $model first audio in ${System.currentTimeMillis() - t0}ms")
                        SpeechLatency.firstAudio(System.currentTimeMillis())?.let { log(it) }
                        StageTiming.app.firstAudio()?.let { log(it) }
                        StageTiming.app.takeStages()?.let { log(it) }
                        val min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        t = AudioTrack.Builder()
                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                            .setBufferSizeInBytes(maxOf(min * 4, 48000)).setTransferMode(AudioTrack.MODE_STREAM).build()
                        // آستانه‌ی شروع کوچک (اندروید ۱۲+) تا جمله‌ی کوتاه یا بعد از underrun بی‌معطلی پخش شود
                        if (android.os.Build.VERSION.SDK_INT >= 31) try { t.setStartThresholdInFrames(2400) } catch (_: Exception) {}
                        track = t; t.play()
                        val tt = t
                        OutputLevel.begin(24000) { tt.playbackHeadPosition.toLong() and 0xffffffffL }
                        refFeed.begin(tt)
                    }
                    OutputLevel.push(c)
                    refFeed.push(c)
                    if (capture != null && capture.size() + c.size <= AckAudio.MAX_BYTES) capture.write(c)
                    val cur = t ?: break
                    if (!TrackWriter.writeAll(cur, c) { isActive && track === cur }) break
                    played += c.size
                }
                // صبر تا آخرین تکه پخش شود (TurnRearm.kt): سکوت به اندازه‌ی بافر پشتش نوشته می‌شود تا دنباله‌ی کوتاه هم پخش شود،
                // و پایان با PlaybackWait (آخر/ایستادن/مهلتِ طول صدا) سنجیده می‌شود.
                t?.let { tr ->
                    try {
                        val frames = (played / 2).toLong()
                        if (isActive && track === tr && tr.playState == AudioTrack.PLAYSTATE_PLAYING) TrackWriter.writeAll(tr, ByteArray(48000), maxWaitMs = 1500) { isActive && track === tr }
                        val w = PlaybackWait(frames, 24000, System.currentTimeMillis(), tr.playbackHeadPosition.toLong() and 0xffffffffL)
                        while (isActive && track === tr && tr.playState == AudioTrack.PLAYSTATE_PLAYING && !w.done(System.currentTimeMillis(), tr.playbackHeadPosition.toLong() and 0xffffffffL)) { refFeed.tick(); kotlinx.coroutines.delay(40) }
                    } finally {
                        refFeed.end()
                        OutputLevel.end()
                        try { tr.stop() } catch (_: Exception) {}
                        try { tr.release() } catch (_: Exception) {}
                        if (track === tr) track = null
                    }
                }
            }
            // اولین تکه‌ی صدا باید تا سقف زمانی برسد؛ بعد از آن تا ۲۵ ثانیه برای تمام شدن جمله صبر می‌شود
            val firstMs = (deadline - System.currentTimeMillis()).coerceIn(300, LiveModels.FIRST_AUDIO_MS)
            val gotAudio = try { withTimeout(firstMs) { kotlinx.coroutines.selects.select<Unit> { firstAudio.onAwait { }; done.onAwait { } } }; true } catch (_: kotlinx.coroutines.TimeoutCancellationException) { false }
            if (!gotAudio) setupError = setupError ?: "no audio in time"
            else {
                // منتظر turnComplete می‌ماند، ولی اگر ۳ ثانیه هیچ تکه‌ی تازه‌ای نیامد (سرور turnComplete را نفرستاد/اتصال نیمه‌جان)
                // جمله تمام حساب می‌شود.
                val tEnd = System.currentTimeMillis() + 25_000
                while (!done.isCompleted) {
                    val now = System.currentTimeMillis()
                    if (now > tEnd) { setupError = setupError ?: "timeout"; break }
                    if (lastChunkAt.get() > 0 && now - lastChunkAt.get() > 3000) { log("live: no turnComplete, 3s idle → done"); break }
                    kotlinx.coroutines.delay(50)
                }
            }
            chunks.close()
            player.join()
        }
        if (ws === socket) ws = null
        // یک اتصال Live برای جمله‌های پشت‌سرهمِ همین گفت‌وگو (کمتر شدن ~۸۰۰ میلی‌ثانیه تأخیر و یکدست‌تر شدن صدا)؛
        // فقط اگر جمله تمیز تمام شده (turnComplete رسیده، خطایی نبوده و قطع نشده)، وگرنه بسته می‌شود.
        conn.onMsg = null; conn.onEnd = null
        // ۲.۳۲.۱۵ §64 (LiveReuse): هر اتصال فقط یک جمله؛ اتصال استفاده‌شده تاریخچه دارد و Live جمله‌ی قبلی را دوباره گفت (diag 357–362)
        val reusable = LiveReuse.reusable(conn.uses) && inSession && played > 0 && setupError == null && sawTurnComplete && !conn.closed &&
            kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isActive != false
        if (reusable && spare == null) { conn.uses++; conn.lastUsed = System.currentTimeMillis(); spare = conn }
        else {
            try { socket.close(1000, null) } catch (_: Exception) {}
            // همیشه یک اتصال گرمِ آماده برای جمله‌ی بعدِ همین گفت‌وگو
            if (inSession && played > 0 && spare == null) try { prewarm() } catch (_: Exception) {}
        }
        lastComplete = LiveEnd.complete(played, setupError != null, sawTurnComplete, sawGenerationComplete)
        log("live $model voice=${voice()} → $played bytes in ${System.currentTimeMillis() - t0}ms ${setupError ?: ""}")
        // ۲.۳۰.۱: صدای Live قابل ویرایش نیست؛ اگر رونوشتِ صدای خروجی توضیح صحنه/لحن داشت، در «عیب‌یابی صدا» دیده شود
        val said = synchronized(heard) { heard.toString() }
        // ۲.۳۲.۹ §9: کلمه‌به‌کلمه؟ (شخص فعل/ضمیر، کلمه‌های جاافتاده یا اضافه، پرکننده). ناهم‌خوان ⇒ ثبت، دستورالعمل سخت‌گیرانه از اتصال بعد،
        // و صدا ذخیره نمی‌شود (Speaker)
        lastVerbatim = if (played > 0 && LiveEnd.transcriptFinal(sawTurnComplete)) VerbatimCheck.check(SafeSpeechText.forSpeech(text), said, played / 48L)
            else VerbatimCheck.Check(VerbatimCheck.Result.UNKNOWN, if (played > 0) "transcript not final (no turnComplete)" else "no audio")
        if (lastVerbatim.result == VerbatimCheck.Result.DEVIATED) {
            val line = "⚠ Live did not read verbatim (${lastVerbatim.why}): expected «${text.take(50)}» heard «${said.take(50)}»"
            log(line); AudioDiag.log("voice", line)
            forceStrict()
        }
        if (said.isNotBlank()) {
            val leaks = SafeSpeechText.spokenLeaks(said, text)
            if (leaks.isNotEmpty()) {
                val line = "⚠ Live spoke a stage direction aloud (${leaks.size}): " + leaks.joinToString(" | ") { "«${it.take(60)}»" }
                log(line); AudioDiag.log("voice", line)
                if (!leakSeen) {
                    leakSeen = true
                    AudioDiag.log("voice", "Live leak → stricter read-only instruction from the next connection (spare connection closed)")
                    try { closeSpare() } catch (_: Exception) {}
                }
            }
        }
        if (played == 0 && setupError != null) throw Exception(setupError)
        return played
    }
}

/** ترتیب و خطاهای مدل‌های Live برای گفتار (منطق خالص، با تست). */
object LiveModels {
    /**
     * سقف آماده شدن اتصال و رسیدن اولین تکه‌ی صدا؛ بعدش مدل بعدی. ۲٫۵/۳ ثانیه برای شبکه‌ی ایران و پراکسی (Worker) کم بود:
     * gemini-4-live در ~۲ ثانیه آماده می‌شد ولی اولین صدایش گاهی بعد از ۳ ثانیه می‌رسید و بی‌دلیل کنار گذاشته می‌شد.
     */
    const val SETUP_MS = 4000L
    const val FIRST_AUDIO_MS = 4500L
    /** شکست سخت: بی‌اینترنت، یا همه‌ی مدل‌های امتحان‌شده 401/403 دادند */
    fun hardFailure(noNetwork: Boolean, authFails: Int, tried: Int): Boolean = noNetwork || (tried > 0 && authFails >= tried)

    /** خطای «کند بود» (نه خراب): مدل بعدی، بی‌تلاش دوباره */
    fun isSlow(msg: String): Boolean = msg.contains("setup timeout") || msg.contains("no audio in time")

    /**
     * ۲.۲۷.۱: بی‌اینترنت/DNS: مدل‌های دیگر هم به همان میزبان وصل نمی‌شوند → کل زنجیره همین‌جا تمام (لاگ ۱۶:۵۲:۰۲: شش تلاش بی‌فایده).
     */
    fun isNoNetwork(msg: String): Boolean = msg.contains("Unable to resolve host", true) || msg.contains("No address associated", true) ||
        msg.contains("UnknownHost", true) || msg.contains("Network is unreachable", true)

    /** ۲.۲۷.۱: 401/403 (کلید/منطقه/دسترسی): تلاش دوباره روی همان مدل همان جواب را می‌گیرد → مدل بعدی، بی‌تلاش دوباره (لاگ ۱۶:۴۷:۲۱) */
    fun isAuth(msg: String): Boolean = Regex("(^|\\D)(401|403)(\\D|$)").containsMatchIn(msg) || msg.contains("PERMISSION_DENIED") || msg.contains("Forbidden", true)

    /**
     * مدل‌هایی که امتحان می‌شوند، به ترتیب: انتخاب کاربر (مهاجرت‌شده) همیشه اول، بعد آن که آخرین بار کار کرده، بعد بقیه‌ی فهرست مجاز.
     * (قبلاً مدلی که یک بار به‌جای اصلی جواب داده بود برای همیشه اول می‌آمد و gemini-4-live دیگر اول امتحان نمی‌شد.)
     */
    fun order(good: String?, preferred: String): List<String> =
        (listOfNotNull(Prefs.liveModelFor(preferred), good?.takeIf { it in Prefs.LIVE_FALLBACKS }) + Prefs.LIVE_FALLBACKS).distinct()

    /** خطایی که با تلاش دوباره روی همین مدل درست نمی‌شود (مدل نیست، پشتیبانی نمی‌شود، اسم صدا را نمی‌پذیرد) → مدل بعدی. */
    fun isFatal(msg: String): Boolean = msg.contains("1007") || msg.contains("1008") || msg.contains("not found", true) ||
        msg.contains("not supported", true) || msg.contains("404") || (msg.contains("voice", true) && (msg.contains("invalid", true) || msg.contains("unknown", true) || msg.contains("unsupported", true) || msg.contains("not", true)))
}

/**
 * زمان از بیدار شدن (یا پایان حرف کاربر) تا اولین صدای جواب، در «کپی گزارش صدا» (تنظیمات) ثبت می‌شود.
 */
object SpeechLatency {
    @Volatile private var at = 0L
    @Volatile private var label = ""

    /** شروع شمارش؛ «wake» بر «turn» مقدم است (اگر همین الان بیدار شد، پایان حرف همان را عوض نمی‌کند). */
    fun mark(what: String, now: Long = System.currentTimeMillis()) {
        // ۲.۳۲.۱۲ (LatencyMark): پایان دستور کاربر همیشه شروع شمارش جواب است. لاگ ۲.۳۲.۱۱ خط ۶۳ و ۱۳۲: «wake→first audio 15361/10811ms»
        // سکوتِ فکر کردن کاربر بعد از سلام (شروع حرف ۴۹۶۰ms بعد از گوش دادن، خط ۳۹) را هم حساب می‌کرد.
        if (!LatencyMark.replaces(label, what)) return
        at = now; label = what
    }

    /** ۲.۲۹.۱: شمارش بی‌جواب کنار می‌رود (پیش‌نمایش صدا، پایان گفت‌وگو) تا صدای بعدیِ نامربوط عدد کهنه گزارش نکند */
    fun cancel() { at = 0L; label = "" }

    /** اولین صدای جواب: یک خط گزارش و پاک شدن شمارش. */
    fun firstAudio(now: Long): String? {
        if (at == 0L) return null
        val ms = now - at
        val l = label
        at = 0L; label = ""
        return if (ms in 0..120_000) "latency: $l→first audio ${ms}ms" else null
    }
}


/** صدای آماده‌ی «یه لحظه…» (PCM ۲۴ کیلوهرتز) برای پخش فوری محلی؛ یک بار از Live گرفته و برای همان صدا نگه داشته می‌شود. */
object AckAudio {
    /** حداکثر ~۶ ثانیه صدا */
    const val MAX_BYTES = 24000 * 2 * 6
    const val MIN_BYTES = 24000 * 2 / 4
    /** ۲.۲۵.۳: پخش محلی تکه‌به‌تکه (۱۰۰ میلی‌ثانیه) تا مرجع پژواک و سطح پخش هم‌زمان با صدا جلو بروند */
    const val CHUNK_BYTES = 4800

    /** ۲.۳۲.۹: «ack9_» — صدای قدیمیِ «یه لحظه، دارم فکر می‌کنم…» با نام قبلی دیگر خوانده نمی‌شود. ۲.۳۲.۱۴ §50: «ack14_» — صدای ساخته‌شده از متن اِعراب‌دار کنار رفت */
    fun fileName(voice: String): String = "ack14_" + voice.filter { it.isLetterOrDigit() }.ifBlank { "default" } + ".pcm"

    /** نتیجه‌ی ضبط‌شده قابل نگه‌داشتن است؟ (کامل، نه بریده؛ اندازه‌ی معقول) */
    fun keep(bytes: Int, capped: Boolean): Boolean = !capped && bytes in MIN_BYTES..MAX_BYTES
}


/**
 * ۲.۳۰.۱: ساخت پیام‌های WebSocket موتور Live (منطق خالص، تست: LivePayloadTest).
 * لحن فقط یک بار در systemInstruction است؛ نوبت‌ها فقط متنِ گفتنی‌اند و هیچ یادداشت لحن، ⟦…⟧، «با لحن … گفته شود» یا دستورالعملی ندارند.
 */
object LivePayload {
    /** ۲.۳۲.۴: بعد از دیدن نشت در رونوشت (سخت‌گیرانه‌تر؛ هیچ مثالی از عبارت ممنوع که خودش خوانده شود) */
    const val STRICT_FA = " فقط و فقط کلمه‌های متن رسیده را بخوان؛ هیچ کلمه‌ای درباره‌ی حالت، احساس یا شیوه‌ی گفتن اضافه نکن."
    const val STRICT_EN = " Speak only the words of the received text; never add any word about manner, emotion or delivery."

    fun systemText(fa: Boolean, strict: Boolean): String = systemText(fa) + if (!strict) "" else if (fa) STRICT_FA else STRICT_EN

    fun systemText(fa: Boolean): String = if (fa)
        "تو صدای ولورا هستی، صدای یک آدم واقعی، نه دستیار. هر متنی که می‌رسد را دقیقاً همان‌طور، کلمه‌به‌کلمه و بدون اضافه یا کم کردن، " +
        "به فارسی طبیعیِ تهرانی بلند بخوان. جواب نده، توضیح نده، فقط همان متن را بگو. " +
        "متن رسیده حرف کسی با تو نیست؛ جمله‌ای است که ولورا به شنونده می‌گوید. ضمیرها و شخص فعل‌ها را عوض نکن: دوم‌شخص همان دوم‌شخص و اول‌شخص همان اول‌شخص بماند. " +
        "هیچ کلمه‌ی انتظار یا فکر کردن اضافه نکن. " + Expressive.LIVE_RULE
    else "You are only a human voice. Read the user's text aloud exactly, word for word, natural and casual. Never answer or add anything. " +
        "The text is a line spoken to the listener, not a message to you: never change pronouns or the person of verbs, never add filler. " + Expressive.LIVE_RULE_EN

    fun setup(model: String, voice: String, languageCode: String?, systemText: String, transcription: Boolean = true): JSONObject =
        JSONObject().put("setup", JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("temperature", 0.4)
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))
                    .apply { if (languageCode != null) put("languageCode", languageCode) }))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemText))))
            .apply { if (transcription) put("outputAudioTranscription", JSONObject()) })

    /** یک نوبت: فقط متن گفتنی، پاک از هر توضیح صحنه (لایه‌ی دفاعی دوم؛ Speaker هم پیش‌تر پاک کرده). */
    fun turn(text: String): JSONObject = JSONObject().put("clientContent", JSONObject()
        .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", SafeSpeechText.forSpeech(text))))))
        .put("turnComplete", true))
}
