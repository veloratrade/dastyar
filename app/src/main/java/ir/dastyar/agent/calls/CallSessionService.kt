package ir.dastyar.agent.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import ir.dastyar.agent.R

/** سرویس پیش‌زمینه در طول تماس هوشمند: اعلان با دو دکمه‌ی یک‌لمسی «خودم ادامه می‌دم» و «قطع تماس». */
class CallSessionService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACT_TAKEOVER -> { SmartCall.takeOver(this); return START_NOT_STICKY }
            ACT_STOP -> { SmartCall.stopCall(this); return START_NOT_STICKY }
        }
        val n = build(this, "ولورا داخل تماس با ${SmartCall.contact} حرف می‌زند", "هر وقت خواستید یک لمس: خودتان ادامه دهید یا قطع کنید.", true)
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, n)
        } catch (_: Exception) { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CH = "smart_call"
        private const val ID = 4711
        private const val ID_RESULT = 4712
        const val ACT_TAKEOVER = "ir.dastyar.agent.calls.TAKEOVER"
        const val ACT_STOP = "ir.dastyar.agent.calls.STOP"

        private fun channel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CH) == null)
                nm.createNotificationChannel(NotificationChannel(CH, "تماس هوشمند", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        }

        fun build(ctx: Context, title: String, text: String, actions: Boolean): Notification {
            channel(ctx)
            val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, CallAgentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val b = NotificationCompat.Builder(ctx, CH).setSmallIcon(R.drawable.ic_notif_velora).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setOngoing(actions).setOnlyAlertOnce(true)
            if (actions) {
                fun pi(a: String, rc: Int) = PendingIntent.getService(ctx, rc, Intent(ctx, CallSessionService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
                b.addAction(0, "خودم ادامه می‌دم", pi(ACT_TAKEOVER, 2)).addAction(0, "قطع تماس", pi(ACT_STOP, 3))
            }
            return b.build()
        }

        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, CallSessionService::class.java)) } catch (_: Exception) {}
        }

        fun stop(ctx: Context) { try { ctx.stopService(Intent(ctx, CallSessionService::class.java)) } catch (_: Exception) {} }

        fun notifyResult(ctx: Context, text: String) {
            try { ctx.getSystemService(NotificationManager::class.java).notify(ID_RESULT, build(ctx, "نتیجه‌ی تماس هوشمند", text, false)) } catch (_: Exception) {}
        }
    }
}
