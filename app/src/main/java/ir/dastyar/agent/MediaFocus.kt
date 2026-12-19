package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * لحظه‌ی بیدار شدن وسط موزیک، موزیک قطع نمی‌شود بلکه «آرام» می‌شود (GAIN_TRANSIENT_MAY_DUCK) تا دستور شنیده شود؛
 * بعد از پایان گفت‌وگو صدا برمی‌گردد. چون پخش‌کننده‌ها با duck مکث نمی‌کنند، «بعدی/قطع کن» بعد از رها کردن فوکوس
 * دوباره خودبه‌خود پخش را از سر نمی‌گیرد.
 */
object MediaFocus {
    private var req: AudioFocusRequest? = null
    @Volatile var held = false
        private set
    /** آخرین باری که موزیک در حال پخش دیده شد (برای «پخش کن» بعد از توقف) */
    @Volatile var lastMediaSeenAt = 0L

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
            ctx.getSystemService(AudioManager::class.java).activePlaybackConfigurations.any {
                val u = it.audioAttributes.usage
                u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_GAME || u == AudioAttributes.USAGE_UNKNOWN
            }.also { if (it) lastMediaSeenAt = System.currentTimeMillis() }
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

    @Synchronized fun duck(ctx: Context): Boolean {
        if (held) return true
        val r = request(ctx, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        held = r != null
        if (held) req = r
        return held
    }

    /** آرام کردن پخش؛ اگر پذیرفته نشد، مکث موقت (GAIN_TRANSIENT). خروجی برای گزارش. */
    @Synchronized fun duckOrPause(ctx: Context): String {
        if (held) return "already held"
        if (duck(ctx)) return "duck granted"
        val r = request(ctx, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) ?: return "duck and pause denied"
        req = r; held = true
        return "duck denied → transient pause"
    }

    @Synchronized fun release(ctx: Context) {
        val r = req ?: run { held = false; return }
        try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(r) } catch (_: Exception) {}
        req = null; held = false
    }
}
