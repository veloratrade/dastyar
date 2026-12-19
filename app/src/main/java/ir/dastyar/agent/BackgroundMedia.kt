package ir.dastyar.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * پخش در پس‌زمینه بدون جلو آوردن اپ پخش‌کننده: اتصال MediaBrowser به سرویس پخش اپ (MediaBrowserService)،
 * گرفتن MediaController از نشست آن و transportControls.playFromSearch. خیلی از اپ‌ها فقط به تماس‌گیرنده‌های مجاز
 * اجازه‌ی اتصال می‌دهند؛ در آن صورت اتصال رد می‌شود و راه قدیمی (Intent) امتحان می‌شود.
 */
object BackgroundMedia {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var held: MediaBrowser? = null

    /** سرویس MediaBrowser این اپ (اگر دارد). */
    fun browserService(ctx: Context, pkg: String): ComponentName? = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.queryIntentServices(Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(pkg), 0)
            .firstOrNull()?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
    } catch (_: Exception) { null }

    /**
     * true یعنی دستور پخش به نشست اپ رسید (بررسی واقعی پخش با waitPlaying در MusicActions است).
     * اتصال تا چند ثانیه نگه داشته می‌شود تا پخش شروع شود، بعد بسته می‌شود.
     */
    suspend fun playFromSearch(ctx: Context, pkg: String, query: String, timeoutMs: Long = 4000): Boolean {
        val cn = browserService(ctx, pkg) ?: return false
        val browser = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<MediaBrowser?> { cont ->
                    var b: MediaBrowser? = null
                    val cb = object : MediaBrowser.ConnectionCallback() {
                        override fun onConnected() { if (cont.isActive) cont.resume(b) }
                        override fun onConnectionFailed() { if (cont.isActive) cont.resume(null) }
                        override fun onConnectionSuspended() { if (cont.isActive) cont.resume(null) }
                    }
                    try {
                        val nb = MediaBrowser(ctx, cn, cb, null)
                        b = nb
                        nb.connect()
                    } catch (_: Exception) { if (cont.isActive) cont.resume(null) }
                    cont.invokeOnCancellation { try { b?.disconnect() } catch (_: Exception) {} }
                }
            }
        } ?: return false
        return withContext(Dispatchers.Main) {
            try {
                val c = MediaController(ctx, browser.sessionToken)
                if (query.isBlank()) c.transportControls.play() else c.transportControls.playFromSearch(query, Bundle())
                controller = c; controllerPkg = pkg
                hold(browser)
                true
            } catch (_: Exception) {
                try { browser.disconnect() } catch (_: Exception) {}
                false
            }
        }
    }

    /** کنترل نشست آخرین اپی که ولورا در آن پخش کرد (بعد از بسته شدن اتصال MediaBrowser هم معتبر است تا نشست زنده است). */
    @Volatile private var controller: MediaController? = null
    @Volatile var controllerPkg: String? = null
        private set

    /** آن اپ الان پخش می‌کند (طبق نشست خودش)؟ */
    fun controllerPlaying(): Boolean = try {
        controller?.playbackState?.state.let { it == android.media.session.PlaybackState.STATE_PLAYING || it == android.media.session.PlaybackState.STATE_BUFFERING }
    } catch (_: Exception) { false }

    /**
     * فرمان پخش مستقیم به نشست همان اپ (مطمئن‌تر از کلید رسانه که به «آخرین نشست» می‌رسد و بعضی اپ‌ها نادیده‌اش می‌گیرند).
     * فقط وقتی آن اپ همین الان صاحب پخش است ([onlyIfPlaying]). true یعنی فرستاده شد.
     */
    fun transport(action: String, onlyIfPlaying: Boolean = true): Boolean {
        val c = controller ?: return false
        return try {
            val st = c.playbackState?.state ?: return false
            if (st == android.media.session.PlaybackState.STATE_NONE || st == android.media.session.PlaybackState.STATE_STOPPED || st == android.media.session.PlaybackState.STATE_ERROR) return false
            if (onlyIfPlaying && !controllerPlaying() && action != "play") return false
            val t = c.transportControls
            when (action) {
                "next" -> t.skipToNext(); "previous" -> t.skipToPrevious(); "pause" -> t.pause(); "stop" -> t.stop(); "play" -> t.play()
                "toggle" -> if (controllerPlaying()) t.pause() else t.play()
                else -> return false
            }
            true
        } catch (_: Exception) { controller = null; false }
    }

    /** اتصال قبلی بسته و این یکی ۳۰ ثانیه نگه داشته می‌شود (بعضی اپ‌ها با قطع فوری اتصال پخش را رها می‌کنند). */
    private fun hold(b: MediaBrowser) {
        val old = held
        held = b
        if (old != null && old !== b) try { old.disconnect() } catch (_: Exception) {}
        main.postDelayed({ if (held === b) { held = null; try { b.disconnect() } catch (_: Exception) {} } }, 30_000)
    }
}
