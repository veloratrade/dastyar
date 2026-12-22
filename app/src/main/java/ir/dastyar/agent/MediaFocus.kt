package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * لحظه‌ی بیدار شدن (یا تپ «صحبت با ولورا» / گوی) وسط پخش:
 *  - پخش‌کننده‌ی خود ولورا کامل «مکث» می‌شود (نه آرام): روی بلندگو حتی آهنگِ ۲۰٪ حرف کاربر را می‌پوشاند؛
 *  - اپ‌های دیگر با فوکوس موقت (GAIN_TRANSIENT) مکث می‌کنند؛ اگر نشد، آرام (MAY_DUCK).
 * بعد از پایان گفت‌وگو پخش ادامه پیدا می‌کند، مگر این‌که خود دستور پخش را عوض کرده باشد. وضعیت در [ListenHold] (با تست).
 */
object MediaFocus {
    private var req: AudioFocusRequest? = null
    private val machine = ListenHold()
    val held get() = machine.state != ListenHold.State.IDLE
    val state get() = machine.state
    /** آخرین باری که موزیک در حال پخش دیده شد (برای «پخش کن» بعد از توقف) */
    @Volatile var lastMediaSeenAt = 0L
    /** لحظه‌ی نگه داشتن، صاحب پخش پخش‌کننده‌ی داخلی ولورا بود؟ (null = نامعلوم) برای MediaRoute */
    @Volatile var lastOwnerLocal: Boolean? = null

    fun musicActive(ctx: Context): Boolean = try {
        LocalPlayer.isPlaying() || ctx.getSystemService(AudioManager::class.java).isMusicActive
    } catch (_: Exception) { false }.also { if (it) lastMediaSeenAt = System.currentTimeMillis() }

    /**
     * پخش در هر اپی (نه فقط STREAM_MUSIC): ویدیوی اینستاگرام/یوتیوب و بازی هم حساب می‌شود. صدای خود ولورا حساب نمی‌شود.
     */
    fun playbackActive(ctx: Context): Boolean {
        if (LocalPlayer.isPlaying()) { lastMediaSeenAt = System.currentTimeMillis(); return true }
        return try {
            // ۲.۲۸.۱: صدای Live/TTS خود ولورا (USAGE_MEDIA + SPEECH) isMusicActive را روشن می‌کند؛ لاگ ۱۹:۱۴–۱۹:۱۵: هر جمله‌ی ولورا
            // «playback started … other playback without echo reference» شد و بیدارباش به بخش‌بندی انرژی رفت. سهم خود ولورا کم می‌شود.
            val am = ctx.getSystemService(AudioManager::class.java)
            val own = OtherPlayback.ownSpeakingNow(try { DastyarApp.app.speaker.isSpeaking } catch (_: Throwable) { false }, AudioCapture.ownPlaybackEndedAt, System.currentTimeMillis())
            WakePlayback.active(am.activePlaybackConfigurations.map { OtherPlayback.Config(it.audioAttributes.usage, it.audioAttributes.contentType) }, own, am.isMusicActive)
                .also { if (it) lastMediaSeenAt = System.currentTimeMillis() }
        } catch (_: Throwable) { false }
    }

    /**
     * پخشی جز پخش‌کننده‌ی ولورا همین حالا شنیده می‌شود؟ (اپی که فوکوس را نادیده گرفت یا فقط آرام شد)
     * ۲.۲۴: سهم خود ولورا از پیکربندی‌های پخش کم می‌شود ([OtherPlayback])؛ قبلاً وقتی ولورا حرف می‌زد کلاً false بود.
     */
    fun otherAudible(ctx: Context): Boolean = observe(ctx).audible

    /** ۲.۳۲.۲۲ §106: همان تصمیم [otherAudible] (بی هیچ تغییر) به‌همراه ورودی‌هایش برای لاگ */
    private class Obs(val audible: Boolean, val line: (String) -> String)

    private fun observe(ctx: Context): Obs = try {
        val am = ctx.getSystemService(AudioManager::class.java)
        val tts = try { DastyarApp.app.speaker.isSpeaking } catch (_: Throwable) { false }
        val ended = AudioCapture.ownPlaybackEndedAt
        val now = System.currentTimeMillis()
        val speaking = OtherPlayback.ownSpeakingNow(tts, ended, now)
        val raw = am.activePlaybackConfigurations
        val configs = raw.map { OtherPlayback.Config(it.audioAttributes.usage, it.audioAttributes.contentType) }
        val ownPlayer = LocalPlayer.isPlaying()
        val music = am.isMusicActive
        val r = OtherPlayback.detect(configs, ownPlayer = ownPlayer, ownSpeaking = speaking, musicActive = music)
            .also { if (it) lastMediaSeenAt = System.currentTimeMillis() }
        Obs(r) { phase ->
            val entries = raw.map { c -> PlaybackLog.Entry(c.audioAttributes.usage, c.audioAttributes.contentType, try { c.toString() } catch (_: Throwable) { null }) }
            PlaybackLog.line(phase, entries, ownPlayer, speaking, tts, if (ended > 0) now - ended else -1L, music, r)
        }
    } catch (_: Throwable) { Obs(false) { phase -> "precapture playback (§106) $phase: not readable → otherAudible=false" } }

    private fun logObs(tag: String, o: Obs, phase: String) { try { AudioDiag.log(tag, o.line(phase)) } catch (_: Throwable) {} }

    /**
     * ۲.۲۴: پیش از باز کردن میکروفون. اگر اپ دیگری پخش می‌کند و فوکوس هنوز گرفته نشده، فوکوس موقت گرفته و حداکثر
     * [PreCaptureFocus.MAX_WAIT_MS] صبر می‌شود تا مکث کند/آرام شود. خروجی: آیا بعد از صبر هنوز پخش شنیده می‌شود.
     */
    suspend fun prepareCapture(ctx: Context, tag: String): Boolean {
        val first = observe(ctx)
        val before = first.audible
        logObs(tag, first, "first")
        if (PreCaptureFocus.decide(before, held) == PreCaptureFocus.Action.NONE) {
            if (before) AudioDiag.log(tag, "precapture: other playback audible, focus already held ($state)")
            return before
        }
        val r = hold(ctx)
        val w = FocusWait()
        var v: FocusWait.Verdict
        var last: Obs  // assigned on every pass of the do-while (2.32.22 build warning: a `= first` initializer was redundant)
        do {
            kotlinx.coroutines.delay(PreCaptureFocus.POLL_MS)
            last = observe(ctx)
            v = w.feed(last.audible)
        } while (v == FocusWait.Verdict.WAIT)
        logObs(tag, last, "after ${w.elapsedMs}ms")
        val after = v != FocusWait.Verdict.PAUSED
        AudioDiag.log(tag, "precapture: other playback detected → focus: $r → ${if (after) "still audible after ${w.elapsedMs}ms (ducked/ignored)" else "quiet after ${w.elapsedMs}ms"}")
        return after
    }

    private fun log(m: String) { try { DastyarApp.app.speaker.log(m) } catch (_: Throwable) {} }

    /** تغییر فوکوس فقط ثبت می‌شود؛ هیچ چیزی (گوش دادن، نشست صدا، گفت‌وگو) با از دست رفتن فوکوس بسته نمی‌شود. */
    private val listener = AudioManager.OnAudioFocusChangeListener { c -> log("focus: assistant focus change $c (nothing torn down)") }

    private fun request(ctx: Context, gain: Int): AudioFocusRequest? = try {
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val r = AudioFocusRequest.Builder(gain).setAudioAttributes(attrs).setOnAudioFocusChangeListener(listener).build()
        if (ctx.getSystemService(AudioManager::class.java).requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) r else null
    } catch (_: Exception) { null }

    private fun noteOwner(ctx: Context) {
        if (LocalPlayer.isPlaying() || LocalPlayer.heldForListening) lastOwnerLocal = true
        else if (musicActive(ctx) || playbackActive(ctx)) lastOwnerLocal = false
    }

    /** نگه داشتن پخش برای شنیدن کاربر (اگر چیزی پخش می‌شود یا همین حالا نگه داشته شده) */
    @Synchronized fun duck(ctx: Context): Boolean {
        if (held) return true
        hold(ctx)
        return held
    }

    /** نگه داشتن پخش برای گوش دادن؛ خروجی برای گزارش. */
    @Synchronized fun hold(ctx: Context): String {
        if (held) return "already held (${machine.state})"
        noteOwner(ctx)
        val ownPlaying = LocalPlayer.isPlaying()
        val ownHeld = LocalPlayer.heldForListening
        val other = !ownPlaying && !ownHeld && playbackActive(ctx)
        val st = machine.onListen(ownPlaying, ownHeld, other,
            pauseOwn = { LocalPlayer.holdForListening() },
            pauseOther = { request(ctx, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)?.also { req = it } != null },
            duckOther = { request(ctx, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)?.also { req = it } != null })
        val r = when (st) {
            ListenHold.State.OWN_PAUSED -> "Velora player paused for listening"
            ListenHold.State.OTHER_PAUSED -> "other app paused (transient focus)"
            ListenHold.State.OTHER_DUCKED -> "pause denied → other app ducked"
            ListenHold.State.IDLE -> if (other) "pause and duck denied" else "nothing playing"
        }
        AudioDiag.log("focus", r)
        return r
    }

    /** نام قدیمی (سازگاری) */
    fun duckOrPause(ctx: Context): String = hold(ctx)

    /** ترتیب آزاد کردن نسبت به فرمان سریع پخش (ListenHold) */
    fun orderFor(cmd: MediaCommands.Cmd): ListenHold.Order = machine.beforeCommand(cmd)

    @Synchronized fun release(ctx: Context) {
        val had = machine.onRelease()
        // پخش‌کننده‌ی ولورا: فقط اگر هنوز «به‌خاطر گوش دادن» مکث است ادامه می‌دهد
        val resumed = LocalPlayer.releaseHold()
        val r = req
        req = null
        if (r != null) try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(r) } catch (_: Exception) {}
        if (had != ListenHold.State.IDLE || resumed) {
            log("focus: playback restored ($had${if (resumed) ", Velora player resumed" else ""})")
            AudioDiag.log("focus", "released $had resumedOwn=$resumed")
        }
    }
}
