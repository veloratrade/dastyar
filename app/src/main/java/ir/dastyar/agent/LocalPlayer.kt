package ir.dastyar.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.nio.ByteOrder

/**
 * پخش‌کننده‌ی داخلی برای فایل‌های صوتی خود گوشی، وقتی پخش‌کننده‌ی موزیکی روی گوشی نیست
 * یا پخش‌کننده‌ی گوشی با Intent پخش را شروع نکرد. با media_control (pause/next/previous/stop) کنترل می‌شود.
 * نشست رسانه (MediaSession) دارد تا دکمه‌های هدفون/اعلان رسانه کار کنند، و اعلانش دکمه‌ی «صحبت با ولورا» دارد.
 *
 * از ۲.۲۳: رمزگشایی با MediaExtractor + MediaCodec و پخش با AudioTrack خودمان ([CodecSong])، تا PCM دقیقی که به بلندگو
 * می‌رود را داشته باشیم و از آن مرجع حذف پژواک بسازیم ([EchoReference]) — بیدارباش وسط آهنگِ خود ولورا از بلندگو.
 * اگر فایلی با MediaCodec باز نشد، همان آهنگ با MediaPlayer (بدون مرجع AEC) پخش می‌شود.
 * موقع گوش دادن به دستور پخش کامل مکث می‌شود ([holdForListening]) و بعد ادامه پیدا می‌کند ([releaseHold]، [AssistantHold]).
 */
/**
 * ۲.۳۲.۴: تشخیص پخشی که «در حال پخش» است ولی جلو نمی‌رود (منطق خالص، با تست). [since] لحظه‌ای که جایگاه آخرین بار جلو رفت/ثابت شد.
 */
object StallCheck {
    const val STALL_MS = 2500L
    const val MAX_RECOVERIES = 1
    data class Verdict(val stalled: Boolean, val since: Long)
    fun feed(playing: Boolean, pos: Long, lastPos: Long, since: Long, now: Long): Verdict {
        if (!playing || lastPos < 0 || pos > lastPos + 50) return Verdict(false, now)
        val s = if (since <= 0L) now else since
        return Verdict(now - s >= STALL_MS, s)
    }
}

/** نام خوانای تغییر فوکوس صدا برای لاگ */
object FocusNames {
    fun name(c: Int): String = when (c) {
        1 -> "GAIN"; -1 -> "LOSS"; -2 -> "LOSS_TRANSIENT"; -3 -> "LOSS_TRANSIENT_CAN_DUCK"; else -> c.toString()
    }
}

object LocalPlayer {
    private var song: CodecSong? = null
    private var mp: MediaPlayer? = null
    private var queue: List<Uri> = emptyList()
    private var pos = 0
    private var focus: AudioFocusRequest? = null
    private var appCtx: Context? = null
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())
    private val hold = AssistantHold()
    @Volatile var title: String = ""
        private set

    val active get() = song != null || mp != null

    /** مکث‌شده به‌خاطر گوش دادن ولورا (در پایان خودکار ادامه می‌دهد) */
    val heldForListening get() = hold.held

    /** آرام شدن به درخواست فوکوس اپ دیگر */
    @Volatile private var ducked = false
    @Volatile private var focusDucked = false
    private const val DUCK_VOL = 0.2f

    private fun log(m: String) { AudioDiag.log("player", m) }

    @Volatile private var listenVol = 100
    @Volatile private var listenVolAt = 0L

    private fun volume(): Float {
        if (ducked || focusDucked) return DUCK_VOL
        // اختیاری: کمی آرام‌تر وقتی بیدارباش گوش می‌دهد (تنظیمات «عیب‌یابی صدا»؛ پیش‌فرض بدون تغییر). هر ۲ ثانیه از تنظیمات
        val now = System.currentTimeMillis()
        if (now - listenVolAt > 2000) {
            listenVolAt = now
            listenVol = try { if (WakeWordService.isRunning) DastyarApp.app.prefs.playerListenVolume else 100 } catch (_: Throwable) { 100 }
        }
        return listenVol / 100f
    }

    /** تنظیم بلندی عوض شد: فوراً اعمال شود */
    fun refreshVolume() { listenVolAt = 0L; applyVolume() }

    private fun applyVolume() {
        val v = volume()
        try { mp?.setVolume(v, v) } catch (_: Exception) {}
        song?.applyVolume()
    }

    /**
     * ۲.۳۲.۱۰ §12 (OwnPlaybackListen): آرام کردن پیش‌دستانه وقتی صدای کاربر روی آهنگ بالا می‌آید. فقط بلندی AudioTrack (همین حالا روی
     * ترکیب) و همان بهره روی مرجع AEC از اندیسی که به بلندگو می‌رسد ([PlaybackEchoRef.gainChange]); مرجعِ رمزگشایی بی این بهره نوشته می‌شود.
     * MediaPlayer (بی مرجع AEC) آرام نمی‌شود.
     */
    @Volatile var listenGain = 1.0
        private set
    fun listenDuck(gain: Double, owner: String) {
        val g = gain.coerceIn(0.05, 1.0)
        if (g < 1.0) listenKeep()
        if (g == listenGain) return
        listenGain = g
        EchoReference.gainChange(g)
        try { song?.applyVolume() } catch (_: Throwable) {}
        if (g < 1.0) armDuckWatch()
    }
    @Volatile private var listenKeepAt = 0L
    /** ضبطی که آهنگ را آرام کرده هنوز زنده است (هر بلوک) */
    fun listenKeep() { listenKeepAt = System.currentTimeMillis() }
    private val duckHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    /** ضبط بی خبر تمام شد (بستن میکروفون، خطا): آهنگ بیش از ۱٫۵ ثانیه بی صاحب آرام نمی‌ماند */
    private fun armDuckWatch() {
        try {
            duckHandler.postDelayed(object : Runnable { override fun run() {
                if (listenGain >= 1.0) return
                if (System.currentTimeMillis() - listenKeepAt > 1500) { log("listen duck released (capture ended)"); listenDuck(1.0, "watch") } else duckHandler.postDelayed(this, 700)
            } }, 700)
        } catch (_: Throwable) {}
    }

    fun setDucked(on: Boolean) { if (ducked != on) { ducked = on; applyVolume() } }

    /** کاربر (یا فرمان) صریحاً مکث کرد؛ مکث موقت فوکوس/گوش دادن نیست */
    @Volatile private var userPaused = false
    /** لحظه‌ی درخواست شروع آهنگ فعلی (برای مهلت «در حال شروع») */
    @Volatile private var startRequestedAt = 0L

    /**
     * ۲.۲۴: وضعیت دقیق پخش‌کننده برای بررسی پخش؛ «در حال شروع» (رمزگشا هنوز اولین بافر را نداده) هم پخش حساب می‌شود
     * تا مسیریاب پیش از شروع واقعی سراغ کار روی صفحه (و پخش‌کننده‌ی گوشی) نرود. [OwnPlayback]
     */
    fun ownState(now: Long = System.currentTimeMillis()): OwnPlayback.State {
        val s = song; val p = mp
        return OwnPlayback.state(
            active = s != null || p != null,
            started = s?.hasStarted ?: (p != null),
            playing = isPlaying(),
            userPaused = userPaused,
            transientPaused = pausedByFocus || hold.held,
            failed = s?.failed == true && p == null,
            sinceStartMs = now - startRequestedAt)
    }

    /**
     * صبر تا اولین صدای واقعی (اولین بافر در AudioTrack یا شروع MediaPlayer)، حداکثر [timeoutMs].
     * true یعنی پخش شروع شد، یا هنوز بی‌خطا «در حال شروع» است (رمزگشای کند)؛ false یعنی شکست خورد/متوقف شد.
     */
    suspend fun awaitStarted(timeoutMs: Long): Boolean {
        val t0 = System.currentTimeMillis()
        var idleSince = 0L
        var retriedFocus = false
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            when (ownState()) {
                OwnPlayback.State.PLAYING -> { log("first audio confirmed after ${System.currentTimeMillis() - t0}ms"); return true }
                OwnPlayback.State.FAILED -> { log("start failed while waiting"); return false }
                OwnPlayback.State.PAUSED -> {
                    // ۲.۳۲.۴: فوکوس صدا همین لحظه‌ی شروع به اپ دیگری رفت: یک بار فوکوس دوباره و ادامه (لاگ ۲.۳۲.۳، ۱۵:۰۵:۴۸: «شروع نکرد» در ۱۰۰ میلی‌ثانیه)
                    val lost = lostFocusAt > 0 && lostFocusAt >= startRequestedAt
                    log("start wait: paused after ${System.currentTimeMillis() - t0}ms (${if (lost) "audio focus lost right after start" else "paused by a command"})")
                    if (lost && !retriedFocus) {
                        retriedFocus = true
                        resume()
                        log("start wait: focus re-requested and resumed once (focus=${if (focusHeld) "granted" else "not granted"})")
                        continue
                    }
                    return false
                }
                // بین شکست رمزگشا و جایگزینی MediaPlayer لحظه‌ای هیچ موتوری نیست؛ کمی صبر
                OwnPlayback.State.IDLE -> { if (idleSince == 0L) idleSince = System.currentTimeMillis() else if (System.currentTimeMillis() - idleSince > 800 || queue.isEmpty()) { log("start wait: no engine (idle ${System.currentTimeMillis() - idleSince}ms, queue=${queue.size})"); return false } }
                else -> idleSince = 0L
            }
            kotlinx.coroutines.delay(50)
        }
        val st = ownState()
        log("start wait ${timeoutMs}ms ended in $st")
        return OwnPlayback.countsAsPlaying(st)
    }

    /** چند میلی‌ثانیه از درخواست شروع آهنگ فعلی گذشته (‎-1 اگر چیزی شروع نشده) */
    fun sinceStartMs(): Long = if (startRequestedAt == 0L || !active) -1L else System.currentTimeMillis() - startRequestedAt

    fun engineName(): String = when { song != null -> "codec+AudioTrack"; mp != null -> "MediaPlayer"; else -> "none" }

    @Synchronized fun play(ctx: Context, uris: List<Uri>, titles: List<String>, start: Int = 0): Boolean {
        stop(ctx)
        if (uris.isEmpty()) return false
        appCtx = ctx.applicationContext
        queue = uris; pos = start.coerceIn(0, uris.lastIndex); names = titles
        val am = ctx.getSystemService(AudioManager::class.java)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setWillPauseWhenDucked(false).setOnAudioFocusChangeListener { c ->
            // ۲.۳۲.۴: هر تغییر فوکوس در «عیب‌یابی صدا» (لاگ ۲.۳۲.۳: آهنگ بی‌هیچ ردی قطع می‌شد)
            log("audio focus change ${FocusNames.name(c)} (playing=${isPlaying()}, ${sinceStartMs()}ms after start)")
            when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> { focusHeld = false; lostFocusAt = System.currentTimeMillis(); pause() }
                // فقط پخشی که به‌خاطر فوکوس مکث کرده بود بعداً ادامه پیدا می‌کند؛ «قطع کن»ِ کاربر با برگشتن فوکوس لغو نمی‌شود
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (isPlaying()) { pauseEngine(); pausedByFocus = true; publish() }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { focusDucked = true; applyVolume() }
                AudioManager.AUDIOFOCUS_GAIN -> { focusHeld = true; focusDucked = false; applyVolume(); if (pausedByFocus && !hold.held) { pausedByFocus = false; resumeEngine(); publish() } }
            }
        }.build()
        val fr = am.requestAudioFocus(focus!!)
        focusHeld = fr == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!focusHeld) log("audio focus request ${if (fr == AudioManager.AUDIOFOCUS_REQUEST_FAILED) "FAILED (background audio restriction?)" else "result $fr"}")
        lostFocusAt = 0L
        ensureSession(ctx)
        // ۲.۳۲.۴: سرویس پیش‌زمینه‌ی «پخش رسانه» (PlayerService) تا پخش بعد از بسته شدن گفت‌وگو هم مجاز بماند (اندروید ۱۷)
        PlayerService.start(ctx.applicationContext)
        return startAt(ctx, pos).also { publish(); watchStall() }
    }

    private var names: List<String> = emptyList()
    /** ۲.۲۹.۳: عنوان‌های صف فعلی (واژه‌نامه‌ی رونویسی با زمینه) */
    fun recentTitles(n: Int): List<String> = names.filter { it.isNotBlank() }.take(n)

    @Synchronized private fun startAt(ctx: Context, i: Int, startMs: Long = 0L, tried: Int = 0): Boolean {
        song?.stop(); song = null
        mp?.let { try { it.release() } catch (_: Exception) {} }
        mp = null
        EchoReference.setPlaying(false)
        if (i !in queue.indices || tried >= queue.size) return false
        pos = i; title = names.getOrNull(i) ?: ""
        userPaused = false
        startRequestedAt = System.currentTimeMillis()
        val app = ctx.applicationContext
        val s = CodecSong(app, queue[i], startMs, ::volume) { which, producedAudio ->
            main.post { onSongEnd(app, which, producedAudio, i, tried) }
        }
        song = s
        s.start()
        log("start #$i via codec")
        return true
    }

    /** پایان (یا خطای) یک آهنگ روی رشته‌ی اصلی */
    @Synchronized private fun onSongEnd(ctx: Context, which: CodecSong, producedAudio: Boolean, i: Int, tried: Int) {
        if (song !== which) return
        song = null
        EchoReference.setPlaying(false)
        if (!producedAudio && !which.userStopped) {
            // MediaCodec این فایل را باز نکرد: همان آهنگ با MediaPlayer (بدون مرجع AEC)
            log("codec failed for #$i (${which.error ?: "?"}) → MediaPlayer fallback")
            if (!startMediaPlayer(ctx, i)) { if (i + 1 < queue.size) startAt(ctx, i + 1, 0L, tried + 1) }
            publish(); return
        }
        if (queue.isNotEmpty()) startAt(ctx, (pos + 1) % queue.size)
        publish()
    }

    private fun startMediaPlayer(ctx: Context, i: Int): Boolean = try {
        val p = MediaPlayer()
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        p.setDataSource(ctx.applicationContext, queue[i])
        p.setOnCompletionListener { synchronized(this) { if (mp === p) { mp = null; try { p.release() } catch (_: Exception) {}; startAt(ctx, (pos + 1) % queue.size); publish() } } }
        p.prepare(); p.start(); mp = p; pos = i; applyVolume(); true
    } catch (e: Exception) { log("MediaPlayer failed #$i: ${e.javaClass.simpleName}"); false }

    @Volatile private var pausedByFocus = false

    private fun pauseEngine() { song?.pause(); try { mp?.takeIf { it.isPlaying }?.pause() } catch (_: Exception) {} }
    private fun resumeEngine() { song?.resume(); try { mp?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {} }

    // فرمان‌های صریح (کاربر، اعلان، دستور): مکثِ «گوش دادن» دیگر خودکار ادامه داده نمی‌شود
    @Synchronized fun pause() { hold.userAction(); pausedByFocus = false; userPaused = true; pauseEngine(); publish() }
    @Synchronized fun resume() { hold.userAction(); pausedByFocus = false; userPaused = false; regainFocus(); resumeEngine(); publish() }
    @Synchronized fun next(ctx: Context) { hold.userAction(); regainFocus(); if (queue.isNotEmpty()) startAt(ctx, (pos + 1) % queue.size); publish() }
    @Synchronized fun previous(ctx: Context) { hold.userAction(); regainFocus(); if (queue.isNotEmpty()) startAt(ctx, if (pos == 0) queue.lastIndex else pos - 1); publish() }

    /**
     * ۲.۳۰.۲: فوکوس صدا بعد از AUDIOFOCUS_LOSS (اپ دیگری پخش کرد) از دست رفته بود و «ادامه بده»/«بعدی» آهنگ را بدون گرفتن دوباره‌ی
     * فوکوس پخش می‌کرد: دو آهنگ هم‌زمان، و اپ دیگر دیگر خبر نمی‌شد. حالا قبل از هر پخش صریح دوباره درخواست می‌شود.
     */
    @Volatile private var focusHeld = false
    private fun regainFocus() {
        if (focusHeld) return
        val f = focus ?: return
        val ctx = appCtx ?: return
        focusHeld = try { ctx.getSystemService(AudioManager::class.java).requestAudioFocus(f) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED } catch (_: Exception) { false }
        log("audio focus re-requested: ${if (focusHeld) "granted" else "denied"}")
    }
    @Synchronized fun seekTo(ctx: Context, ms: Long) {
        if (queue.isEmpty()) return
        val wasPaused = !isPlaying()
        if (song != null) { startAt(ctx, pos, ms.coerceAtLeast(0)); if (wasPaused) song?.pause() }
        else try { mp?.seekTo(ms.toInt()) } catch (_: Exception) {}
        publish()
    }
    fun positionMs(): Long = song?.positionMs() ?: try { mp?.currentPosition?.toLong() ?: 0L } catch (_: Exception) { 0L }
    fun isPlaying() = song?.isPlaying == true || try { mp?.isPlaying == true } catch (_: Exception) { false }

    /** مکث کامل برای شنیدن دستور (بیدارباش، تپ گوی، «صحبت با ولورا»). true یعنی همین الان مکث شد. */
    @Synchronized fun holdForListening(): Boolean {
        if (!hold.hold(isPlaying())) return false
        pauseEngine()
        log("paused for listening")
        publish()
        return true
    }

    /** دستور، پخش را خودش عوض می‌کند (آهنگ تازه): مکثِ گوش دادن در پایان ادامه داده نشود */
    @Synchronized fun cancelHold() { hold.userAction() }

    /** پایان گوش دادن: اگر هنوز به‌خاطر گوش دادن مکث است، ادامه. true یعنی ادامه داده شد. */
    @Synchronized fun releaseHold(): Boolean {
        if (!hold.release()) return false
        if (song == null && mp == null) return false
        listenDuck(1.0, "resume")
        resumeEngine()
        log("resumed after listening")
        publish()
        return true
    }

    @Synchronized fun stop(ctx: Context) {
        hold.userAction()
        stallJob?.let { main.removeCallbacks(it) }; stallJob = null
        PlayerService.stop(ctx.applicationContext)
        song?.stop(); song = null
        EchoReference.setPlaying(false)
        mp?.let { try { it.stop(); it.release() } catch (_: Exception) {} }
        mp = null
        focus?.let { try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } catch (_: Exception) {} }
        focus = null
        focusHeld = false
        focusDucked = false
        try { session?.isActive = false; session?.release() } catch (_: Exception) {}
        session = null
        try { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) } catch (_: Exception) {}
    }

    // ───── نشست رسانه و اعلان

    const val CHANNEL = "velora_player"
    private const val CH = CHANNEL
    const val NOTIF_ID = 7003

    /** آخرین بار فوکوس صدا برای همیشه از دست رفت (اپ دیگری پخش کرد) */
    @Volatile private var lostFocusAt = 0L

    // ───── ۲.۳۲.۴: نگهبان گیر کردن پخش (لاگ ۲.۳۲.۳: آهنگ ۶–۷ ثانیه بعد از گفت‌وگو بی‌هیچ خطایی ساکت شد)
    private var stallJob: Runnable? = null
    private var stallLastPos = -1L
    private var stallSince = 0L
    private var stallRecovered = 0
    private var stallSongStart = 0L

    /** هر ثانیه: آهنگ «در حال پخش» است ولی جایگاه پخش جلو نمی‌رود ← در لاگ، و یک بار ساختن دوباره‌ی AudioTrack از همان‌جا */
    private fun watchStall() {
        stallJob?.let { main.removeCallbacks(it) }
        stallLastPos = -1L; stallSince = 0L; stallSongStart = startRequestedAt; stallRecovered = 0
        val r = object : Runnable {
            override fun run() {
                if (!active) { stallJob = null; return }
                val now = System.currentTimeMillis()
                // آهنگ تازه (بعدی/قبلی/شروع): شمارش بازیابی از نو
                if (stallSongStart != startRequestedAt) { stallSongStart = startRequestedAt; stallRecovered = 0; stallLastPos = -1L; stallSince = 0L }
                val posMs = positionMs()
                val v = StallCheck.feed(isPlaying() && song != null, posMs, stallLastPos, stallSince, now)
                stallLastPos = posMs; stallSince = v.since
                if (v.stalled) {
                    val fg = PlayerService.running
                    log("playback stalled: position stuck at ${posMs}ms for ${now - v.since}ms while playing (media service=${if (fg) "on" else "off"}; Android background-audio restriction or audio route)")
                    stallSince = now
                    val ctx = appCtx
                    if (ctx != null && stallRecovered < StallCheck.MAX_RECOVERIES) {
                        val n = stallRecovered + 1
                        if (!fg) PlayerService.start(ctx)
                        regainFocus()
                        synchronized(this@LocalPlayer) { if (song != null) startAt(ctx, pos, posMs) }
                        stallSongStart = startRequestedAt; stallRecovered = n; stallLastPos = -1L; stallSince = 0L
                        log("playback stalled → new audio track from ${posMs}ms (recovery $n/${StallCheck.MAX_RECOVERIES})")
                    }
                }
                main.postDelayed(this, 1000)
            }
        }
        stallJob = r
        main.postDelayed(r, 1000)
    }

    /** ۲.۳۲.۴: اعلان رسانه‌ی فعلی (برای سرویس پیش‌زمینه)؛ null اگر نشست/صف نیست */
    fun notification(ctx: Context): Notification? {
        val s = session ?: return null
        return try { buildNotification(ctx, s, isPlaying()) } catch (_: Throwable) { null }
    }
    const val ACTION = "ir.dastyar.agent.PLAYER"
    const val EXTRA_CMD = "cmd"

    private fun ensureSession(ctx: Context) {
        if (session != null) return
        session = try {
            MediaSession(ctx.applicationContext, "VeloraLocalPlayer").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = resume()
                    override fun onPause() = pause()
                    override fun onSkipToNext() = next(ctx.applicationContext)
                    override fun onSkipToPrevious() = previous(ctx.applicationContext)
                    override fun onStop() = stop(ctx.applicationContext)
                    override fun onSeekTo(pos: Long) = seekTo(ctx.applicationContext, pos)
                })
                isActive = true
            }
        } catch (_: Exception) { null }
    }

    /** وضعیت نشست و اعلان رسانه (با «صحبت با ولورا») به‌روز شود. */
    private fun publish() {
        val ctx = appCtx ?: return
        val s = session ?: return
        if (!active) return
        val playing = isPlaying()
        try {
            s.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, positionMs(), if (playing) 1f else 0f)
                .build())
        } catch (_: Exception) {}
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "پخش‌کننده‌ی ولورا", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); setShowBadge(false) })
            nm.notify(NOTIF_ID, buildNotification(ctx, s, playing))
        } catch (_: Exception) {}
    }

    private fun buildNotification(ctx: Context, s: MediaSession, playing: Boolean): Notification {
        run {
            fun cmd(c: String, code: Int) = PendingIntent.getBroadcast(ctx, code,
                Intent(ctx, LocalPlayerReceiver::class.java).setAction(ACTION).putExtra(EXTRA_CMD, c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val talk = PendingIntent.getActivity(ctx, 41, VoiceLaunchActivity.talkIntent(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            @Suppress("DEPRECATION")
            val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else Notification.Builder(ctx))
                .setSmallIcon(if (playing) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
                .setLargeIcon(UiKit.logoBitmap(ctx))
                .setContentTitle(title.ifBlank { "پخش‌کننده‌ی ولورا" })
                .setContentText("ولورا")
                .setOngoing(playing)
                .setShowWhen(false)
                .addAction(Notification.Action.Builder(null, "قبلی", cmd("previous", 31)).build())
                .addAction(Notification.Action.Builder(null, if (playing) "مکث" else "پخش", cmd(if (playing) "pause" else "play", 32)).build())
                .addAction(Notification.Action.Builder(null, "بعدی", cmd("next", 33)).build())
                .addAction(Notification.Action.Builder(null, "صحبت با ولورا", talk).build())
                .setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(1, 2, 3))
            return b.build()
        }
    }

    /** از رشته‌ی پخش: وضعیت تازه (شروع واقعی صدا) در اعلان */
    internal fun onSongStarted() {
        log("first buffer playing after ${System.currentTimeMillis() - startRequestedAt}ms (AEC reference live=${EchoReference.live()})")
        main.post { publish() }
    }
}

/**
 * یک آهنگ: MediaExtractor → MediaCodec → PCM شانزده‌بیتی → AudioTrack (USAGE_MEDIA)، روی رشته‌ی خودش.
 * هم‌زمان نسخه‌ی تک‌کاناله و ۱۶ کیلوهرتزِ همان PCM (ضرب در بلندی) در [EchoReference] نوشته و مُهر زمانی پخش منتشر می‌شود.
 */
internal class CodecSong(
    private val ctx: Context,
    private val uri: Uri,
    private val startMs: Long,
    private val volume: () -> Float,
    private val onEnd: (CodecSong, Boolean) -> Unit
) {
    @Volatile var userStopped = false
        private set
    @Volatile private var paused = false
    @Volatile private var started = false
    @Volatile var error: String? = null
        private set
    private val lock = Object()
    @Volatile private var track: AudioTrack? = null
    @Volatile private var trackRate = 44100
    private var epoch = 0
    private var resampler: Resampler16k? = null
    private val thread = Thread({ run() }, "velora-player")

    val isPlaying get() = started && !paused && !userStopped
    /** اولین بافر به AudioTrack رسید */
    val hasStarted get() = started
    val failed get() = error != null

    fun start() = thread.start()

    fun pause() {
        paused = true
        try { track?.pause() } catch (_: Throwable) {}
        EchoReference.setPlaying(false)
    }

    fun resume() {
        synchronized(lock) { paused = false; lock.notifyAll() }
        try { track?.play() } catch (_: Throwable) {}
    }

    fun stop() {
        userStopped = true
        synchronized(lock) { lock.notifyAll() }
        try { track?.pause(); track?.flush() } catch (_: Throwable) {}
        EchoReference.setPlaying(false)
    }

    fun applyVolume() { try { track?.setVolume((volume() * LocalPlayer.listenGain).toFloat()) } catch (_: Throwable) {} }

    fun positionMs(): Long {
        val t = track ?: return startMs
        val head = try { t.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: Throwable) { 0L }
        return startMs + head * 1000L / trackRate.coerceAtLeast(1)
    }

    private fun waitIfPaused() {
        synchronized(lock) { while (paused && !userStopped) lock.wait(250) }
        if (!userStopped) try { val t = track; if (t != null && t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play() } catch (_: Throwable) {}
    }

    private fun ensureTrack(rate: Int, outCh: Int) {
        val cur = track
        if (cur != null && trackRate == rate && cur.channelCount == outCh) return
        cur?.let { try { it.pause(); it.flush(); it.release() } catch (_: Throwable) {} }
        val mask = if (outCh == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(min * 2, rate * outCh * 2 / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        trackRate = rate
        t.setVolume((volume() * LocalPlayer.listenGain).toFloat())
        epoch = EchoReference.newEpoch(rate)
        resampler = Resampler16k(rate)
        track = t
        if (!paused) t.play()
    }

    private fun run() {
        var ex: MediaExtractor? = null
        var codec: MediaCodec? = null
        var framesWritten = 0L
        try {
            ex = MediaExtractor()
            ex.setDataSource(ctx, uri, null)
            var ti = -1
            for (i in 0 until ex.trackCount) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { ti = i; break }
            if (ti < 0) throw IllegalStateException("no audio track")
            ex.selectTrack(ti)
            val fmt = ex.getTrackFormat(ti)
            val mime = fmt.getString(MediaFormat.KEY_MIME)!!
            if (startMs > 0) ex.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var channels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            var rate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var enc = AudioFormat.ENCODING_PCM_16BIT
            val info = MediaCodec.BufferInfo()
            var inEos = false
            var outEos = false
            var pcm = ShortArray(8192)
            var mono = DoubleArray(4096)
            val ref = DoubleArray(4096)
            val ts = AudioTimestamp()
            var lastTs = 0L
            while (!userStopped && !outEos) {
                waitIfPaused()
                if (userStopped) break
                if (!inEos) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(buf, 0)
                        if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                        else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = codec.outputFormat
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    enc = if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    continue
                }
                if (oi < 0) continue
                val ob = codec.getOutputBuffer(oi)
                if (ob != null && info.size > 0) {
                    val outCh = channels.coerceIn(1, 2)
                    ensureTrack(rate, outCh)
                    ob.position(info.offset); ob.limit(info.offset + info.size)
                    val slice = ob.slice().order(ByteOrder.nativeOrder())
                    val inSamples = if (enc == AudioFormat.ENCODING_PCM_FLOAT) info.size / 4 else info.size / 2
                    val frames = inSamples / channels.coerceAtLeast(1)
                    if (pcm.size < frames * outCh) pcm = ShortArray(frames * outCh)
                    if (mono.size < frames) mono = DoubleArray(frames)
                    if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
                        val fb = slice.asFloatBuffer()
                        for (f in 0 until frames) {
                            val l = (fb.get(f * channels) * 32767f).coerceIn(-32768f, 32767f)
                            val r = if (channels > 1) (fb.get(f * channels + 1) * 32767f).coerceIn(-32768f, 32767f) else l
                            if (outCh == 1) pcm[f] = l.toInt().toShort() else { pcm[2 * f] = l.toInt().toShort(); pcm[2 * f + 1] = r.toInt().toShort() }
                            mono[f] = (l + r) * 0.5
                        }
                    } else {
                        val sb = slice.asShortBuffer()
                        for (f in 0 until frames) {
                            val l = sb.get(f * channels)
                            val r = if (channels > 1) sb.get(f * channels + 1) else l
                            if (outCh == 1) pcm[f] = l else { pcm[2 * f] = l; pcm[2 * f + 1] = r }
                            mono[f] = (l.toDouble() + r.toDouble()) * 0.5
                        }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    // مرجع AEC: همان چیزی که الان در صف بلندگو می‌رود، با همان بلندی
                    val rs = resampler
                    if (rs != null) {
                        var off = 0
                        val gain = volume().toDouble()
                        while (off < frames) {
                            val take = minOf(frames - off, 2048)
                            val chunk = if (off == 0) mono else mono.copyOfRange(off, off + take)
                            val got = rs.process(chunk, take, ref)
                            EchoReference.append(epoch, ref, got, gain)
                            off += take
                        }
                    }
                    var written = 0
                    val total = frames * outCh
                    val t = track!!
                    while (written < total && !userStopped) {
                        waitIfPaused()
                        val w = t.write(pcm, written, total - written, AudioTrack.WRITE_BLOCKING)
                        if (w < 0) throw IllegalStateException("AudioTrack.write $w")
                        if (w == 0) Thread.sleep(5)
                        written += w
                    }
                    framesWritten += frames
                    // مرجع AEC پیش از اعلام شروع زنده شود (بیدارباش/ضبط همان لحظه حذف پژواک را روشن کند)
                    if (!paused) EchoReference.setPlaying(true)
                    if (!started && !userStopped) { started = true; LocalPlayer.onSongStarted() }
                    val now = System.nanoTime()
                    if (now - lastTs > 100_000_000L) {
                        lastTs = now
                        val ok = try { t.getTimestamp(ts) } catch (_: Throwable) { false }
                        if (ok && ts.nanoTime > 0) EchoReference.timestamp(epoch, ts.framePosition, ts.nanoTime, true)
                        else EchoReference.timestamp(epoch, t.playbackHeadPosition.toLong() and 0xffffffffL, now, false)
                    }
                } else codec.releaseOutputBuffer(oi, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
            }
            // پایان فایل: صبر تا AudioTrack همه را پخش کند
            val t = track
            if (outEos && !userStopped && t != null) {
                var waited = 0L
                val maxWait = framesWritten * 1000L / trackRate.coerceAtLeast(1) + 3000
                while (!userStopped && waited < maxWait) {
                    if (paused) { waitIfPaused(); continue }
                    val head = t.playbackHeadPosition.toLong() and 0xffffffffL
                    if (head >= framesWritten) break
                    Thread.sleep(50); waited += 50
                }
            }
        } catch (e: Throwable) {
            error = "${e.javaClass.simpleName}: ${e.message?.take(60) ?: ""}"
            AudioDiag.log("player", "codec error $error")
        } finally {
            EchoReference.setPlaying(false)
            try { codec?.stop() } catch (_: Throwable) {}
            try { codec?.release() } catch (_: Throwable) {}
            try { ex?.release() } catch (_: Throwable) {}
            try { track?.pause(); track?.flush() } catch (_: Throwable) {}
            try { track?.release() } catch (_: Throwable) {}
            track = null
        }
        if (!userStopped) onEnd(this, started)
    }
}

/** دکمه‌های اعلان پخش‌کننده‌ی داخلی */
class LocalPlayerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != LocalPlayer.ACTION) return
        when (i.getStringExtra(LocalPlayer.EXTRA_CMD)) {
            "play" -> LocalPlayer.resume()
            "pause" -> LocalPlayer.pause()
            "next" -> LocalPlayer.next(ctx)
            "previous" -> LocalPlayer.previous(ctx)
        }
    }
}
