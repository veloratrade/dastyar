package ir.dastyar.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * ۲.۳۲.۴: سرویس پیش‌زمینه از نوع «پخش رسانه» برای پخش‌کننده‌ی داخلی ولورا ([LocalPlayer]).
 *
 * لاگ ۲.۳۲.۳ روی SM-A266B (اندروید ۱۷): آهنگ داخلی دو بار ۶–۷ ثانیه بعد از بسته شدن گفت‌وگو بی‌هیچ خطایی قطع شد (۱۵:۰۵:۱۳ و
 * ۱۵:۰۶:۲۴: مرجع پژواک بی‌صدا شد، بعد isMusicActive=false). اندروید ۱۷ «Background audio hardening» پخش و فوکوس صدای اپی را که
 * فعالیت دیده‌شده یا سرویس پیش‌زمینه‌ی مناسب ندارد بی‌صدا رد می‌کند؛ راه رسمی، سرویس mediaPlayback است که وقتی اپ هنوز اجازه دارد
 * (وسط گفت‌وگو) شروع شود. این علت روی گوشی ثابت نشده؛ نتیجه‌ی شروع این سرویس و هر گیر کردن پخش در «عیب‌یابی صدا» ثبت می‌شود.
 * اعلانش همان اعلان رسانه‌ی پخش‌کننده است (شناسه‌ی [LocalPlayer.NOTIF_ID]).
 */
class PlayerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { running = false; stopFg(); stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(LocalPlayer.CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(LocalPlayer.CHANNEL, "پخش‌کننده‌ی ولورا", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); setShowBadge(false) })
        val n = LocalPlayer.notification(this) ?: NotificationCompat.Builder(this, LocalPlayer.CHANNEL)
            .setSmallIcon(R.drawable.ic_notif_velora).setContentTitle("پخش‌کننده‌ی ولورا").setOngoing(true).setSilent(true).build()
        running = try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(LocalPlayer.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(LocalPlayer.NOTIF_ID, n)
            AudioDiag.log("player", "media playback service in foreground")
            true
        } catch (e: Exception) {
            AudioDiag.log("player", "media playback service refused: ${e.javaClass.simpleName} ${e.message?.take(80) ?: ""}")
            stopSelf(); false
        }
        return START_NOT_STICKY
    }

    private fun stopFg() { try { stopForeground(STOP_FOREGROUND_DETACH) } catch (_: Throwable) {} }

    override fun onDestroy() { running = false; super.onDestroy() }

    companion object {
        const val ACTION_STOP = "stop"
        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            if (running) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, PlayerService::class.java)) }
            catch (e: Exception) { AudioDiag.log("player", "media playback service not started: ${e.javaClass.simpleName} ${e.message?.take(80) ?: ""}") }
        }

        fun stop(ctx: Context) {
            running = false
            try { ctx.stopService(Intent(ctx, PlayerService::class.java)) } catch (_: Exception) {}
        }
    }
}
