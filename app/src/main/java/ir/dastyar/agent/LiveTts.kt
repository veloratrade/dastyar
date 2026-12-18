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
     * 2.15: بازگشت قدیمی به ?key= در آدرس حذف شد؛ اگر پراکسی هدر را رد کند، خطای روشن ثبت می‌شود و صدا به پشتیبان می‌رود.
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

    private fun style(): String = if (prefs.language.startsWith("fa"))
        "تو فقط صدای یک آدم واقعی هستی، نه دستیار. هر متنی که کاربر می‌فرستد را دقیقاً همان‌طور، کلمه‌به‌کلمه و بدون اضافه یا کم کردن، " +
        "با لحن گرم، خودمونی و طبیعیِ تهرانی، مثل وقتی با دوستت حرف می‌زنی، بلند بخوان. صدا و لحنت همیشه یکی باشد؛ " +
        "ادای کسی را درنیاور و صدایت را عوض نکن. جواب نده، توضیح نده، فقط همان متن را بگو."
    else "You are only a human voice. Read the user's text aloud exactly, word for word, warm, casual and natural, like a friend talking. Never answer or add anything."

    /** 2.17: آرام کردن صدای در حال پخش (barge-in) */
    fun duck(on: Boolean) { try { track?.setVolume(if (on) 0.25f else 1f) } catch (_: Exception) {} }

    fun stop() {
        OutputLevel.end()
        try { ws?.cancel() } catch (_: Exception) {}
        ws = null
        // 2.16: track فقط به دست کوروتین پخش (صاحبش) آزاد می‌شود؛ آزاد کردن از این ترد وسط write() خطای
        // «Unable to retrieve AudioTrack pointer for write()» لاگ واقعی 20:58:26 بود.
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

    /** 2.16: اسم صدا در شروع گفت‌وگو ثابت می‌شود (نه این‌که هر جمله دوباره از تنظیمات خوانده شود). */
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
    suspend fun speak(text: String, budgetMs: Long = 7500): Boolean {
        val deadline = System.currentTimeMillis() + budgetMs
        val pinned = sessionModel
        // در وسط گفت‌وگو فقط همان مدل؛ بیرون از آن اول مدلی که قبلاً کار کرده
        val models = if (pinned != null) listOf(pinned)
            else (listOfNotNull(goodModel, prefs.liveModel) + Prefs.LIVE_FALLBACKS).distinct()
        for (m in models) {
            for (attempt in 0..1) {
                // 2.16: اگر این جمله قطع شده (جمله‌ی تازه/قطع با صحبت کاربر)، تلاش دوباره نکن؛ قبلاً «try1 error: setup timeout»
                // یک تلاش بیهوده روی کوروتینِ لغوشده بود
                kotlinx.coroutines.currentCoroutineContext().let { if (it[kotlinx.coroutines.Job]?.isActive == false) throw kotlinx.coroutines.CancellationException("speak cancelled") }
                val left = deadline - System.currentTimeMillis()
                if (left < 1200) { log("live budget used up"); return false }
                val r = try { speakWith(m, text, deadline) } catch (e: kotlinx.coroutines.CancellationException) { stop(); throw e } catch (e: Exception) {
                    val msg = e.message ?: ""
                    log("live $m try$attempt error: ${msg.take(160)}")
                    // این مدل languageCode را نپذیرفت: همان مدل یک بار دیگر بدون آن — ولی نه وسط گفت‌وگویی که همین مدل با languageCode
                    // حرف زده (لهجه عوض می‌شد)؛ آن‌وقت شکست حساب می‌شود و Speaker پشتیبانِ قفل‌شده را می‌گیرد
                    if (msg.contains("language", true) && pinned == null && noLanguageCode.add(m)) -1
                    else if (msg.contains("1007") || msg.contains("1008") || msg.contains("not found", true) || msg.contains("not supported", true) || msg.contains("404")) -2 else -1
                }
                if (r > 0) { goodModel = m; if (inSession) sessionModel = m; return true }
                if (r == 0) return false
                if (r == -2) {
                    // این مدل دیگر قابل استفاده نیست (مثلاً بازنشسته شده) → فراموشش کن
                    if (goodModel == m) goodModel = null
                    if (sessionModel == m) sessionModel = null
                    break
                }
                // خطای گذرا (اتصال/زمان): یک بار دیگر با همین مدل
            }
            // وسط گفت‌وگو مدل را عوض نکن؛ و مدلی که قبلاً کار می‌کرد و الان گذرا جواب نداد هم عوض نشود
            if (pinned != null) return false
            if (goodModel == m) return false
        }
        return false
    }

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
        /** 2.16: آخرین استفاده و تعداد جمله‌هایی که روی همین اتصال گفته شده (یک اتصال برای چند جمله‌ی یک گفت‌وگو) */
        @Volatile var lastUsed = at
        @Volatile var uses = 0
        fun usable(model: String, voice: String, maxAgeMs: Long) = !closed && error == null && this.model == model && this.voice == voice &&
            System.currentTimeMillis() - lastUsed < maxAgeMs && System.currentTimeMillis() - at < MAX_CONN_AGE_MS && uses < MAX_CONN_USES
    }
    @Volatile private var spare: Conn? = null

    private fun open(model: String): Conn {
        val c = Conn(model, voice())
        val setup = JSONObject().put("setup", JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("temperature", 0.4)
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", c.voice)))
                    .apply { if (model !in noLanguageCode) put("languageCode", languageCode()) }))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", style())))))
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
        val m = sessionModel ?: goodModel ?: prefs.liveModel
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
    private suspend fun speakWith(model: String, text: String, deadline: Long): Int {
        val t0 = System.currentTimeMillis()
        val chunks = Channel<ByteArray>(Channel.UNLIMITED)
        var setupError: String? = null
        var sawTurnComplete = false
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        val firstAudio = kotlinx.coroutines.CompletableDeferred<Unit>()
        val lastChunkAt = java.util.concurrent.atomic.AtomicLong(0)

        val turn = JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("turnComplete", true))

        val s = spare; spare = null
        // 2.16: اتصال آماده‌ای که سرور بی‌صدا (کد ۱۰۰۰) بسته بود دوباره استفاده می‌شد → «بی‌صدا تا ته مهلت» → قفل پشتیبان و عوض شدن صدا
        val conn = if (s != null && s.usable(model, voice(), 90_000)) s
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
                    if (sc.optBoolean("turnComplete")) sawTurnComplete = true
                    if (sc.optBoolean("turnComplete") || sc.optBoolean("generationComplete")) done.complete(Unit)
                }
            }
        }
        conn.onEnd = { e -> if (e != null) setupError = setupError ?: e; done.complete(Unit) }
        val setupMs = (deadline - System.currentTimeMillis()).coerceIn(500, 8000)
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
                for (c in chunks) {
                    if (t == null) {
                        log("live $model first audio in ${System.currentTimeMillis() - t0}ms")
                        val min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        t = AudioTrack.Builder()
                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                            .setBufferSizeInBytes(maxOf(min * 4, 48000)).setTransferMode(AudioTrack.MODE_STREAM).build()
                        // 2.16: آستانه‌ی شروع کوچک (اندروید ۱۲+) تا جمله‌ی کوتاه یا بعد از underrun بی‌معطلی پخش شود
                        if (android.os.Build.VERSION.SDK_INT >= 31) try { t.setStartThresholdInFrames(2400) } catch (_: Exception) {}
                        track = t; t.play()
                        val tt = t
                        OutputLevel.begin(24000) { tt.playbackHeadPosition.toLong() and 0xffffffffL }
                    }
                    OutputLevel.push(c)
                    val cur = t ?: break
                    if (!TrackWriter.writeAll(cur, c) { isActive && track === cur }) break
                    played += c.size
                }
                // صبر تا آخرین تکه پخش شود — 2.16: ریشه‌ی «دستور دوم شنیده نمی‌شود» (TurnRearm.kt). دنباله‌ی کمتر از «حداقل
                // داده‌ی شروع» AudioTrack هرگز پخش نمی‌شد و موقعیت پخش به آخر نمی‌رسید ← تا ۳۰ ثانیه «در حال گفتن» و میکروفون بسته.
                // حالا سکوت به اندازه‌ی بافر پشتش نوشته می‌شود و پایان با PlaybackWait (آخر/ایستادن/مهلتِ طول صدا) سنجیده می‌شود.
                t?.let { tr ->
                    try {
                        val frames = (played / 2).toLong()
                        if (isActive && track === tr && tr.playState == AudioTrack.PLAYSTATE_PLAYING) TrackWriter.writeAll(tr, ByteArray(48000), maxWaitMs = 1500) { isActive && track === tr }
                        val w = PlaybackWait(frames, 24000, System.currentTimeMillis(), tr.playbackHeadPosition.toLong() and 0xffffffffL)
                        while (isActive && track === tr && tr.playState == AudioTrack.PLAYSTATE_PLAYING && !w.done(System.currentTimeMillis(), tr.playbackHeadPosition.toLong() and 0xffffffffL)) kotlinx.coroutines.delay(40)
                    } finally {
                        OutputLevel.end()
                        try { tr.stop() } catch (_: Exception) {}
                        try { tr.release() } catch (_: Exception) {}
                        if (track === tr) track = null
                    }
                }
            }
            // اولین تکه‌ی صدا باید تا سقف زمانی برسد؛ بعد از آن تا ۲۵ ثانیه برای تمام شدن جمله صبر می‌شود
            val firstMs = (deadline - System.currentTimeMillis()).coerceAtLeast(300)
            val gotAudio = try { withTimeout(firstMs) { kotlinx.coroutines.selects.select<Unit> { firstAudio.onAwait { }; done.onAwait { } } }; true } catch (_: kotlinx.coroutines.TimeoutCancellationException) { false }
            if (!gotAudio) setupError = setupError ?: "no audio in time"
            else {
                // 2.16: منتظر turnComplete می‌ماند، ولی اگر ۳ ثانیه هیچ تکه‌ی تازه‌ای نیامد (سرور turnComplete را نفرستاد/اتصال نیمه‌جان)
                // جمله تمام حساب می‌شود؛ قبلاً تا ۲۵ ثانیه «در حال گفتن» می‌ماند و میکروفون نوبت بعد باز نمی‌شد.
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
        // 2.16: یک اتصال Live برای جمله‌های پشت‌سرهمِ همین گفت‌وگو (کمتر شدن ~۸۰۰ میلی‌ثانیه تأخیر و یکدست‌تر شدن صدا)؛
        // فقط اگر جمله تمیز تمام شده (turnComplete رسیده، خطایی نبوده و قطع نشده)، وگرنه بسته می‌شود.
        conn.onMsg = null; conn.onEnd = null
        val reusable = inSession && played > 0 && setupError == null && sawTurnComplete && !conn.closed &&
            kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isActive != false
        if (reusable && spare == null) { conn.uses++; conn.lastUsed = System.currentTimeMillis(); spare = conn }
        else try { socket.close(1000, null) } catch (_: Exception) {}
        log("live $model voice=${voice()} → $played bytes in ${System.currentTimeMillis() - t0}ms ${setupError ?: ""}")
        if (played == 0 && setupError != null) throw Exception(setupError)
        return played
    }
}
