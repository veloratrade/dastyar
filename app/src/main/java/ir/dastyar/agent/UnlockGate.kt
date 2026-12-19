package ir.dastyar.agent

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * ۲.۲۷ (#11): کار حساس روی صفحه‌ی قفل → صفحه‌ی باز کردن قفل خود اندروید (اثر انگشت/چهره/رمز) نشان داده می‌شود؛
 * کار فقط بعد از باز شدن قفل ادامه پیدا می‌کند. ولورا هیچ‌وقت خودش قفل را دور نمی‌زند.
 */
object UnlockGate {
    const val TIMEOUT_MS = 30_000L
    @Volatile private var pending: CompletableDeferred<Boolean>? = null

    fun locked(ctx: Context): Boolean = try { ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked } catch (_: Throwable) { false }

    internal fun result(ok: Boolean) { pending?.complete(ok) }

    /** true = گوشی (حالا) باز است */
    suspend fun request(ctx: Context, timeoutMs: Long = TIMEOUT_MS): Boolean {
        if (!locked(ctx)) return true
        val d = CompletableDeferred<Boolean>()
        pending = d
        try {
            ctx.startActivity(Intent(ctx, UnlockActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        } catch (e: Throwable) {
            AudioDiag.log("security", "unlock screen could not open: ${e.javaClass.simpleName}")
        }
        val r = withTimeoutOrNull(timeoutMs) {
            var res: Boolean? = null
            while (res == null) {
                if (!locked(ctx)) res = true
                // انصراف از صفحه‌ی قفل: کمی صبر (گاهی «لغو» پیش از به‌روز شدن وضعیت قفل می‌رسد)
                else if (d.isCompleted && !d.await()) { delay(400); res = !locked(ctx) }
                else delay(250)
            }
            res
        } ?: false
        pending = null
        return r
    }
}

/** اکتیویتی شفاف روی صفحه‌ی قفل که فقط درخواست باز کردن قفل را به اندروید می‌دهد. */
class UnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isDeviceLocked) { UnlockGate.result(true); finish(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { UnlockGate.result(true); finish() }
            override fun onDismissCancelled() { UnlockGate.result(false); finish() }
            override fun onDismissError() { UnlockGate.result(false); finish() }
        })
    }
}
