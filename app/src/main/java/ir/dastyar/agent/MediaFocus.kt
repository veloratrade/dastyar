package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * 2.17: لحظه‌ی بیدار شدن وسط موزیک، موزیک قطع نمی‌شود بلکه «آرام» می‌شود (GAIN_TRANSIENT_MAY_DUCK) تا دستور شنیده شود؛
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

    @Synchronized fun duck(ctx: Context): Boolean {
        if (held) return true
        return try {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).setOnAudioFocusChangeListener { }.build()
            held = ctx.getSystemService(AudioManager::class.java).requestAudioFocus(r) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (held) req = r
            held
        } catch (_: Exception) { false }
    }

    @Synchronized fun release(ctx: Context) {
        val r = req ?: run { held = false; return }
        try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(r) } catch (_: Exception) {}
        req = null; held = false
    }
}
