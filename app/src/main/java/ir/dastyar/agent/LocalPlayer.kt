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
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build

/**
 * پخش‌کننده‌ی داخلی ساده برای فایل‌های صوتی خود گوشی، وقتی پخش‌کننده‌ی موزیکی روی گوشی نیست
 * یا پخش‌کننده‌ی گوشی با Intent پخش را شروع نکرد. با media_control (pause/next/previous/stop) کنترل می‌شود.
 * نشست رسانه (MediaSession) دارد تا دکمه‌های هدفون/اعلان رسانه کار کنند، و اعلانش دکمه‌ی «صحبت با ولورا» دارد.
 */
object LocalPlayer {
    private var mp: MediaPlayer? = null
    private var queue: List<Uri> = emptyList()
    private var pos = 0
    private var focus: AudioFocusRequest? = null
    private var appCtx: Context? = null
    private var session: MediaSession? = null
    @Volatile var title: String = ""
        private set

    val active get() = mp != null

    /** آرام شدن برای شنیدن صدای کاربر (MediaFocus) */
    @Volatile private var ducked = false
    @Volatile private var focusDucked = false
    private const val DUCK_VOL = 0.2f

    private fun applyVolume() {
        val v = if (ducked || focusDucked) DUCK_VOL else 1f
        try { mp?.setVolume(v, v) } catch (_: Exception) {}
    }

    fun setDucked(on: Boolean) { if (ducked != on) { ducked = on; applyVolume() } }

    fun play(ctx: Context, uris: List<Uri>, titles: List<String>, start: Int = 0): Boolean {
        stop(ctx)
        if (uris.isEmpty()) return false
        appCtx = ctx.applicationContext
        queue = uris; pos = start.coerceIn(0, uris.lastIndex); names = titles
        val am = ctx.getSystemService(AudioManager::class.java)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attrs).setWillPauseWhenDucked(false).setOnAudioFocusChangeListener { c ->
            when (c) {
                AudioManager.AUDIOFOCUS_LOSS -> pause()
                // فقط پخشی که به‌خاطر فوکوس مکث کرده بود بعداً ادامه پیدا می‌کند؛ «قطع کن»ِ کاربر با برگشتن فوکوس لغو نمی‌شود
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (isPlaying()) { pause(); pausedByFocus = true }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { focusDucked = true; applyVolume() }
                AudioManager.AUDIOFOCUS_GAIN -> { focusDucked = false; applyVolume(); if (pausedByFocus) resume() }
            }
        }.build()
        am.requestAudioFocus(focus!!)
        ensureSession(ctx)
        return startAt(ctx, pos).also { publish() }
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
            p.setOnCompletionListener { startAt(ctx, (pos + 1) % queue.size); publish() }
            p.prepare(); p.start(); mp = p; applyVolume(); true
        } catch (_: Exception) { if (i + 1 < queue.size && i + 1 != pos) startAt(ctx, i + 1) else false }
    }

    @Volatile private var pausedByFocus = false
    fun pause() { pausedByFocus = false; try { mp?.takeIf { it.isPlaying }?.pause() } catch (_: Exception) {}; publish() }
    fun resume() { pausedByFocus = false; try { mp?.takeIf { !it.isPlaying }?.start() } catch (_: Exception) {}; publish() }
    fun next(ctx: Context) { if (queue.isNotEmpty()) startAt(ctx, (pos + 1) % queue.size); publish() }
    fun previous(ctx: Context) { if (queue.isNotEmpty()) startAt(ctx, if (pos == 0) queue.lastIndex else pos - 1); publish() }
    fun isPlaying() = try { mp?.isPlaying == true } catch (_: Exception) { false }

    fun stop(ctx: Context) {
        mp?.let { try { it.stop(); it.release() } catch (_: Exception) {} }
        mp = null
        focus?.let { try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } catch (_: Exception) {} }
        focus = null
        focusDucked = false
        try { session?.isActive = false; session?.release() } catch (_: Exception) {}
        session = null
        try { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) } catch (_: Exception) {}
    }

    // ───── نشست رسانه و اعلان

    private const val CH = "velora_player"
    private const val NOTIF_ID = 7003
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
                    PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build())
        } catch (_: Exception) {}
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "پخش‌کننده‌ی ولورا", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); setShowBadge(false) })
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
            nm.notify(NOTIF_ID, b.build())
        } catch (_: Exception) {}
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
