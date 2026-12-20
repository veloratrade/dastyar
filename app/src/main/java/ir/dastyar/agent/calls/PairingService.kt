package ir.dastyar.agent.calls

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
import androidx.core.app.RemoteInput
import ir.dastyar.agent.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * جفت کردن بدون ترک صفحه‌ی تنظیمات: سرویس سرویسِ «جفت کردن با کد» را در شبکه پیدا می‌کند و اعلانی با کادر پاسخ نشان می‌دهد؛
 * کاربر کد ۶ رقمی را همان‌جا در اعلان می‌نویسد و پنجره‌ی کد در تنظیمات باز می‌ماند.
 */
class PairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + ir.dastyar.agent.DastyarApp.safeHandler("calls"))
    private var search: Job? = null
    @Volatile private var target: Pair<String, Int>? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_CODE) {
            val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY)?.toString().orEmpty()
            val t = target
            if (t == null) { post("هنوز پنجره‌ی کد پیدا نشده", "اول «جفت کردن دستگاه با کد» را در اشکال‌زدایی بی‌سیم بزنید.", false); return START_NOT_STICKY }
            val c = PrivHelper.movePairing(PairingFlow.Event.CodeEntered(code))
            if (c == null) { post("کد باید ۶ رقم باشد", "دوباره از همین اعلان وارد کنید.", true); PrivHelper.movePairing(PairingFlow.Event.ServiceFound(t.first, t.second)); return START_NOT_STICKY }
            post("در حال جفت کردن…", "", false)
            scope.launch {
                val ok = PrivHelper.pair(this@PairingService, t.first, t.second, c)
                post(if (ok) "✓ ولورا جفت شد" else "جفت نشد", PairingFlow.message(PrivHelper.pairing), false)
                if (ok) { stopForegroundCompat(); stopSelf() }
            }
            return START_NOT_STICKY
        }
        if (intent?.action == ACT_CANCEL) { PrivHelper.movePairing(PairingFlow.Event.Cancel); stopForegroundCompat(); stopSelf(); return START_NOT_STICKY }
        val n = notif("ولورا منتظر کد جفت کردن است", "در «اشکال‌زدایی بی‌سیم» روی «جفت کردن دستگاه با کد» بزنید.", false)
        try { if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, n) } catch (_: Exception) {}
        PrivHelper.movePairing(PairingFlow.Event.Start)
        search?.cancel()
        search = scope.launch {
            val found = AdbDiscovery.find(this@PairingService, AdbDiscovery.PAIRING, 180_000)
            if (found == null) { PrivHelper.movePairing(PairingFlow.Event.SearchTimeout); post("پنجره‌ی کد پیدا نشد", PairingFlow.message(PrivHelper.pairing), false); return@launch }
            target = found
            PrivHelper.movePairing(PairingFlow.Event.ServiceFound(found.first, found.second))
            post("کد ۶ رقمی را این‌جا وارد کنید", "همان کدی که در پنجره‌ی «جفت کردن دستگاه با کد» نوشته شده.", true)
        }
        return START_NOT_STICKY
    }

    private fun stopForegroundCompat() { try { stopForeground(STOP_FOREGROUND_DETACH) } catch (_: Exception) {} }

    private fun notif(title: String, text: String, withInput: Boolean): android.app.Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH) == null) nm.createNotificationChannel(NotificationChannel(CH, "جفت کردن ولورا", NotificationManager.IMPORTANCE_HIGH))
        val b = NotificationCompat.Builder(this, CH).setSmallIcon(R.drawable.ic_notif_velora).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setOnlyAlertOnce(false).setPriority(NotificationCompat.PRIORITY_HIGH)
        if (withInput) {
            val ri = RemoteInput.Builder(KEY).setLabel("کد ۶ رقمی").build()
            val pi = PendingIntent.getService(this, 10, Intent(this, PairingService::class.java).setAction(ACT_CODE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            b.addAction(NotificationCompat.Action.Builder(0, "وارد کردن کد", pi).addRemoteInput(ri).build())
        }
        val cancel = PendingIntent.getService(this, 11, Intent(this, PairingService::class.java).setAction(ACT_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        b.addAction(0, "لغو", cancel)
        return b.build()
    }

    private fun post(title: String, text: String, withInput: Boolean) {
        try { getSystemService(NotificationManager::class.java).notify(ID, notif(title, text, withInput)) } catch (_: Exception) {}
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val CH = "velora_pairing"
        private const val ID = 4720
        private const val KEY = "code"
        private const val ACT_CODE = "ir.dastyar.agent.calls.PAIR_CODE"
        private const val ACT_CANCEL = "ir.dastyar.agent.calls.PAIR_CANCEL"
        fun start(ctx: Context) { try { ctx.startForegroundService(Intent(ctx, PairingService::class.java)) } catch (_: Exception) {} }
    }
}
