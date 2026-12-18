package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri

/**
 * پخش‌کننده‌ی داخلی ساده برای فایل‌های صوتی خود گوشی، وقتی پخش‌کننده‌ی موزیکی روی گوشی نیست
 * یا پخش‌کننده‌ی گوشی با Intent پخش را شروع نکرد. با media_control (pause/next/previous/stop) کنترل می‌شود.
 */
object LocalPlayer {
    private var mp: MediaPlayer? = null
    private var queue: List<Uri> = emptyList()
    private var pos = 0
    private var focus: AudioFocusRequest? = null
    @Volatile var title: String = ""
        private set

    val active get() = mp != null

    fun play(ctx: Context, uris: List<Uri>, titles: List<String>, start: Int = 0): Boolean {
        stop(ctx)
        if (uris.isEmpty()) return false
        queue = uris; pos = start.coerceIn(0, uris.lastIndex); names = titles
        val am = ctx.getSystemService(AudioManager::class.java)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setOnAudioFocusChangeListener { c ->
            when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> pause()
                // 2.17: فقط پخشی که به‌خاطر فوکوس مکث کرده بود بعداً ادامه پیدا می‌کند؛ «قطع کن»ِ کاربر با برگشتن فوکوس لغو نمی‌شود
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (isPlaying()) { pause(); pausedByFocus = true }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> try { mp?.setVolume(0.25f, 0.25f) } catch (_: Exception) {}
                AudioManager.AUDIOFOCUS_GAIN -> { try { mp?.setVolume(1f, 1f) } catch (_: Exception) {}; if (pausedByFocus) resume() }
            }
        }.build()
        am.requestAudioFocus(focus!!)
        return startAt(ctx, pos)
    }

    private var names: List<String> = emptyList()

    private fun startAt(ctx: Context, i: Int): Boolean {
        mp?.let { try { it.release() } catch (_: Exception) {} }
        mp = null
        if (i !in queue.indices) return false
        pos = i; title = names.getOrNull(i) ?: ""
        return try {
            val p = MediaPlayer()
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setDataSource(ctx.applicationContext, queue[i])
            p.setOnCompletionListener { startAt(ctx, (pos + 1) % queue.size) }
            p.prepare(); p.start(); mp = p; true
        } catch (_: Exception) { if (i + 1 < queue.size && i + 1 != pos) startAt(ctx, i + 1) else false }
    }

    @Volatile private var pausedByFocus = false
    fun pause() { pausedByFocus = false; try { mp?.takeIf { it.isPlaying }?.pause() } catch (_: Exception) {} }
    fun resume() { pausedByFocus = false; try { mp?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {} }
    fun next(ctx: Context) { if (queue.isNotEmpty()) startAt(ctx, (pos + 1) % queue.size) }
    fun previous(ctx: Context) { if (queue.isNotEmpty()) startAt(ctx, if (pos == 0) queue.lastIndex else pos - 1) }
    fun isPlaying() = try { mp?.isPlaying == true } catch (_: Exception) { false }

    fun stop(ctx: Context) {
        mp?.let { try { it.stop(); it.release() } catch (_: Exception) {} }
        mp = null
        focus?.let { try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } catch (_: Exception) {} }
        focus = null
    }
}
