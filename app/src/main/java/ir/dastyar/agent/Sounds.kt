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
    val WAKE = listOf("chime" to "زنگوله", "soft" to "نرم", "bubble" to "حباب", "none" to "بی‌صدا")

    private fun res(name: String) = when (name) {
        "soft" -> R.raw.wake_soft
        "bubble" -> R.raw.wake_bubble
        "none" -> 0
        else -> R.raw.wake_chime
    }

    fun wake(ctx: Context, name: String = DastyarApp.app.prefs.wakeSound) {
        play(ctx, res(name))
        if (DastyarApp.app.prefs.wakeVibrate) vibrate(ctx)
    }

    fun end(ctx: Context) { if (DastyarApp.app.prefs.wakeSound != "none") play(ctx, R.raw.listen_end) }

    private fun play(ctx: Context, id: Int) {
        if (id == 0) return
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            ctx.resources.openRawResourceFd(id).use { fd -> mp.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
            mp.setOnCompletionListener { it.release() }
            mp.setOnErrorListener { p, _, _ -> p.release(); true }
            mp.prepare(); mp.start()
        } catch (_: Exception) {}
    }

    private fun vibrate(ctx: Context) {
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
                    else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 25, 60, 35), -1))
        } catch (_: Exception) {}
    }
}
