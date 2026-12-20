package ir.dastyar.agent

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
import androidx.core.content.ContextCompat

/**
 * در طول یک گفت‌وگوی صوتی، اجازه‌ی میکروفون را نگه می‌دارد تا وقتی دستیار
 * داخل برنامه‌های دیگر کار می‌کند هم بتواند صدای شما را بشنود.
 */
class MicHoldService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // ۲.۳۰.۲: «پایان گفت‌وگو» از اعلان اول رسیدگی می‌شود. قبلاً اول startForeground(میکروفون) دوباره زده می‌شد؛ اگر اندروید
        // آن را از پس‌زمینه رد می‌کرد، سرویس بی‌آن‌که گفت‌وگو را ببندد تمام می‌شد و دکمه کاری نمی‌کرد.
        if (intent?.action == "stop") {
            try { AgentService.instance?.endVoiceSession(userStopped = true) } catch (_: Throwable) {}
            held = false
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Throwable) {}
            stopSelf(); return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "گفت‌وگوی صوتی", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null) })
        val stop = PendingIntent.getService(this, 2, Intent(this, MicHoldService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notif_velora)
            .setContentTitle("گفت‌وگو با ولورا")
            .setContentText("در حال گوش دادن و کار کردن")
            .setOngoing(true).setSilent(true)
            .addAction(0, "پایان گفت‌وگو", stop)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(ID, n)
            held = true
        } catch (e: Exception) {
            // اندروید ۱۴: شروع سرویس میکروفون از پس‌زمینه رد شد (SecurityException / ForegroundServiceStartNotAllowedException).
            // بی‌صدا تمام شو؛ AgentService از یک اکتیویتی شفاف دوباره امتحان می‌کند (HelperActivity.ACT_HOLD_MIC).
            android.util.Log.w("Dastyar", "mic FGS refused: ${e.javaClass.simpleName} ${e.message}")
            held = false
            try { if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) } catch (_: Exception) {}
            stopSelf(); return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { held = false; super.onDestroy() }

    companion object {
        /** آیا سرویس با نوع میکروفون واقعاً در پیش‌زمینه است؟ */
        @Volatile var held = false
            private set
        private const val CH = "voice_session"
        private const val ID = 7002
        fun start(ctx: Context) { try { ContextCompat.startForegroundService(ctx, Intent(ctx, MicHoldService::class.java)) } catch (_: Exception) {} }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, MicHoldService::class.java)) }
    }
}
