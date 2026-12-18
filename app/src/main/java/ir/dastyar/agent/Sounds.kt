package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** صداهای مخصوص دستیار (بیدار شدن و پایان گفت‌وگو). */
object Sounds {
    val WAKE = listOf("pro" to "دستیار", "chime" to "زنگوله", "soft" to "نرم", "bubble" to "حباب", "none" to "بی‌صدا")

    private fun res(name: String) = when (name) {
        "soft" -> R.raw.wake_soft
        "bubble" -> R.raw.wake_bubble
        "none" -> 0
        "chime" -> R.raw.wake_chime
        else -> R.raw.wake_pro
    }

    /** صدای بیدار شدن را پخش می‌کند و طولش را (میلی‌ثانیه) برمی‌گرداند تا ضبط بعد از تمام شدنش شروع شود. */
    fun wake(ctx: Context, name: String = DastyarApp.app.prefs.wakeSound): Int {
        val ms = play(ctx, res(name))
        if (DastyarApp.app.prefs.wakeVibrate) vibrate(ctx)
        return ms
    }

    fun end(ctx: Context) {
        when (DastyarApp.app.prefs.wakeSound) {
            "none" -> {}
            "pro" -> play(ctx, R.raw.listen_end_pro)
            else -> play(ctx, R.raw.listen_end)
        }
    }

    /** نگه داشتن ارجاع تا پایان پخش، تا GC وسط صدا پاکش نکند. */
    private val live = java.util.Collections.synchronizedSet(mutableSetOf<MediaPlayer>())

    private fun play(ctx: Context, id: Int): Int {
        if (id == 0) return 0
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            ctx.resources.openRawResourceFd(id).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            live.add(mp)
            mp.setOnCompletionListener { live.remove(it); it.release() }
            mp.setOnErrorListener { p, _, _ -> live.remove(p); p.release(); true }
            mp.prepare(); mp.start()
            mp.duration.coerceIn(0, 2000)
        } catch (_: Exception) { 0 }
    }

    private fun vibrate(ctx: Context) {
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
                    else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 25, 60, 35), -1))
        } catch (_: Exception) {}
    }
}
