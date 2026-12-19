package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * لحظه‌ی بیدار شدن (یا تپ «صحبت با ولورا») وسط موزیک، موزیک قطع نمی‌شود بلکه «آرام» می‌شود (GAIN_TRANSIENT_MAY_DUCK)
 * تا دستور شنیده شود؛ اگر آرام کردن پذیرفته نشد مکث موقت (GAIN_TRANSIENT). بعد از پایان گفت‌وگو صدا برمی‌گردد/پخش ادامه پیدا می‌کند.
 * پخش‌کننده‌ی داخلی ولورا مستقیم آرام می‌شود (نه فقط از راه فوکوس). وضعیت در [DuckMachine] (با تست).
 */
object MediaFocus {
    private var req: AudioFocusRequest? = null
    private val machine = DuckMachine()
    val held get() = machine.state != DuckMachine.State.IDLE
    val state get() = machine.state
    /** آخرین باری که موزیک در حال پخش دیده شد (برای «پخش کن» بعد از توقف) */
    @Volatile var lastMediaSeenAt = 0L
    /** لحظه‌ی آرام/مکث کردن، صاحب پخش پخش‌کننده‌ی داخلی ولورا بود؟ (null = نامعلوم) برای MediaRoute */
    @Volatile var lastOwnerLocal: Boolean? = null

    fun musicActive(ctx: Context): Boolean = try {
        LocalPlayer.isPlaying() || ctx.getSystemService(AudioManager::class.java).isMusicActive
    } catch (_: Exception) { false }.also { if (it) lastMediaSeenAt = System.currentTimeMillis() }

    /**
     * پخش در هر اپی (نه فقط STREAM_MUSIC): ویدیوی اینستاگرام/یوتیوب و بازی هم حساب می‌شود. صدای خود ولورا حساب نمی‌شود.
     */
    fun playbackActive(ctx: Context): Boolean {
        if (musicActive(ctx)) return true
        return try {
            if (DastyarApp.app.speaker.isSpeaking) return false
            PlaybackUsage.media(ctx.getSystemService(AudioManager::class.java).activePlaybackConfigurations.map { it.audioAttributes.usage })
                .also { if (it) lastMediaSeenAt = System.currentTimeMillis() }
        } catch (_: Throwable) { false }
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
        val local = LocalPlayer.isPlaying()
        if (local) lastOwnerLocal = true
        else if (musicActive(ctx) || playbackActive(ctx)) lastOwnerLocal = false
    }

    /** آرام کردن پخش (اگر چیزی پخش می‌شود یا همین حالا آرام شده) */
    @Synchronized fun duck(ctx: Context): Boolean {
        if (held) return true
        duckOrPause(ctx)
        return held
    }

    /** آرام کردن پخش؛ اگر پذیرفته نشد، مکث موقت (GAIN_TRANSIENT). خروجی برای گزارش. */
    @Synchronized fun duckOrPause(ctx: Context): String {
        if (held) return "already held"
        noteOwner(ctx)
        val localPlaying = LocalPlayer.isPlaying()
        val playing = localPlaying || playbackActive(ctx)
        val st = machine.onListen(playing,
            duck = {
                val r = request(ctx, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                if (r != null) { req = r; if (localPlaying) LocalPlayer.setDucked(true); true } else false
            },
            pause = {
                val r = request(ctx, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                if (r != null) { req = r; true } else false
            })
        return when (st) {
            DuckMachine.State.DUCKED -> "duck granted${if (localPlaying) " (Velora player volume lowered)" else ""}"
            DuckMachine.State.PAUSED -> "duck denied → transient pause"
            DuckMachine.State.IDLE -> if (playing) "duck and pause denied" else "nothing playing"
        }
    }

    /** ترتیب آزاد کردن فوکوس نسبت به فرمان سریع پخش (DuckMachine) */
    fun orderFor(cmd: MediaCommands.Cmd): DuckMachine.Order = machine.beforeCommand(cmd)

    @Synchronized fun release(ctx: Context) {
        LocalPlayer.setDucked(false)
        val had = machine.onRelease()
        val r = req
        req = null
        if (r != null) try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(r) } catch (_: Exception) {}
        if (had) log("focus: music restored")
    }
}
