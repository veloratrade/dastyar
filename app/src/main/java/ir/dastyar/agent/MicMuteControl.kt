package ir.dastyar.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat

/**
 * 2.32.47 §146 e — microphone mute mode (owner 2026-12-25 22:36). One switch for every way in: the Settings row, the notification
 * button, the quick-settings tile and the voice order «میکروفون رو خاموش کن» ([MicMute.isMuteCommand]). While muted: the wake loop
 * releases the mic and does not listen ([WakeWordService]), no voice conversation starts ([AgentService.startVoiceSession]); the state
 * is shown in a notification (the wake notification when it runs, else this one) and on the tile. Turning it back on is a button or the
 * tile — never by voice (the mic is off). After a restart it stays muted only when the owner chose «keep» ([Prefs.micMuteKeep]).
 */
object MicMuteControl {
    private const val CH = "velora_mic"
    private const val NID = 7311
    const val ACTION = "ir.dastyar.agent.MIC_MUTE"
    const val EXTRA_ON = "mute"

    fun pending(ctx: Context, mute: Boolean): PendingIntent = PendingIntent.getBroadcast(ctx, if (mute) 7312 else 7313,
        Intent(ctx, MicMuteReceiver::class.java).setAction(ACTION).putExtra(EXTRA_ON, mute), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun set(ctx: Context, mute: Boolean, by: String) {
        val p = DastyarApp.app.prefs
        if (p.micMuted == mute) { refresh(ctx); return }
        p.micMuted = mute
        AudioDiag.log("mic", "microphone ${if (mute) "MUTED" else "on"} by $by (keep after restart=${p.micMuteKeep}) (§146)")
        if (mute && by != "voice") AgentService.instance?.let { s -> try { s.endSessionForMute() } catch (_: Throwable) {} }
        WakeWordService.muteChanged()
        if (!mute && p.wakeEnabled) WakeWordService.start(ctx)
        refresh(ctx)
    }

    /** notification + tile follow the stored state */
    fun refresh(ctx: Context) {
        val p = DastyarApp.app.prefs
        val nm = ctx.getSystemService(NotificationManager::class.java)
        try {
            // the wake notification already shows the muted state when the wake service runs
            if (p.micMuted && !WakeWordService.isRunning) {
                if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
                    nm.createNotificationChannel(NotificationChannel(CH, "میکروفون ولورا", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); setSound(null, null) })
                val n = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora)
                    .setContentTitle(MicMute.NOTIF_TITLE).setContentText(MicMute.NOTIF_TEXT)
                    .setOngoing(true).setSilent(true).setPriority(NotificationCompat.PRIORITY_LOW)
                    .setContentIntent(PendingIntent.getActivity(ctx, 7314, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                    .addAction(0, MicMute.ACTION_ON, pending(ctx, false)).build()
                nm.notify(NID, n)
            } else nm.cancel(NID)
        } catch (_: Throwable) {}
        try { TileService.requestListeningState(ctx, ComponentName(ctx, MicTileService::class.java)) } catch (_: Throwable) {}
    }

    fun onAppStart(ctx: Context) {
        val p = DastyarApp.app.prefs
        val stay = MicMute.onStart(p.micMuted, p.micMuteKeep)
        if (p.micMuted && !stay) { p.micMuted = false; AudioDiag.log("mic", "process start: mute cleared (keep after restart is off) (§146)") }
        if (stay) refresh(ctx)
    }
}

/** the notification buttons «روشن/خاموش کردن میکروفون» */
class MicMuteReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != MicMuteControl.ACTION) return
        MicMuteControl.set(c, i.getBooleanExtra(MicMuteControl.EXTRA_ON, false), "notification")
    }
}

/** quick-settings tile «میکروفون ولورا»: active = listening allowed, inactive = muted; a tap toggles */
class MicTileService : TileService() {
    override fun onStartListening() { super.onStartListening(); draw() }
    override fun onClick() {
        super.onClick()
        MicMuteControl.set(this, !DastyarApp.app.prefs.micMuted, "tile")
        draw()
    }
    private fun draw() {
        val t = qsTile ?: return
        val muted = DastyarApp.app.prefs.micMuted
        t.state = if (muted) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        t.label = "میکروفون ولورا"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (muted) "خاموش" else "روشن"
        t.updateTile()
    }
}
