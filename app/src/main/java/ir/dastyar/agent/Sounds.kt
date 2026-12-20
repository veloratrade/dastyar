package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * صداهای مخصوص ولورا (بیدار شدن و پایان گفت‌وگو).
 * ۲.۲۶ (#9): صدای امضای برند (earcon): آرپژ کوتاه شیشه‌ای هنگام بیدار شدن و نت فرود آرام هنگام پایان کار.
 */
object Sounds {
    val WAKE = listOf(Earcon.SIGNATURE to "امضا", "pro" to "ولورا", "chime" to "زنگوله", "soft" to "نرم", "bubble" to "حباب", "none" to "بی‌صدا")

    private fun res(name: String) = when (name) {
        "soft" -> R.raw.wake_soft
        "bubble" -> R.raw.wake_bubble
        "none" -> 0
        "chime" -> R.raw.wake_chime
        Earcon.SIGNATURE -> R.raw.velora_earcon_wake
        else -> R.raw.wake_pro
    }

    /** صدای بیدار شدن را پخش می‌کند و طولش را (میلی‌ثانیه) برمی‌گرداند تا ضبط بعد از تمام شدنش شروع شود. */
    /** ۲.۳۲.۲: پایان صدای بیدار شدن (تا ضبطِ بی‌سلام، بوق را «حرف» حساب نکند) */
    @Volatile var wakeEndsAt = 0L

    fun wake(ctx: Context, name: String = DastyarApp.app.prefs.wakeSound): Int {
        val ms = play(ctx, res(name))
        wakeEndsAt = System.currentTimeMillis() + ms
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

    /**
     * ۲.۳۲.۹ §10 (WaitSpeech): بوق نرم و کوتاه انتظار (۲۲۰ میلی‌ثانیه، آرام) به‌جای «دارم فکر می‌کنم»؛ با «صدای بیدار شدن: بی‌صدا» پخش نمی‌شود.
     * مثل بقیه‌ی صداهای ولورا در [ownSoundUntil] ثبت می‌شود (قطع کاذب با صدای خودش نه).
     */
    fun waitTone(ctx: Context) { if (DastyarApp.app.prefs.wakeSound != "none") play(ctx, R.raw.velora_wait_soft) }

    /** ۲.۲۶ (#9): صدای امضا در پایان کار (اگر روشن باشد) */
    fun done(ctx: Context) { play(ctx, R.raw.velora_earcon_done) }

    /** ۲.۳۲.۶ (A): تا این لحظه صدای خود ولورا (امضا/بوق/پایان) پخش می‌شود و در مرجع barge-in نیست (SelfSoundHold) */
    @Volatile var ownSoundUntil = 0L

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
            mp.duration.coerceIn(0, 2000).also { ownSoundUntil = maxOf(ownSoundUntil, System.currentTimeMillis() + it) }
        } catch (_: Exception) { 0 }
    }

    /** لرزش خیلی کوتاه (تیک) هم‌زمان با تبدیل گوی به لوگوی ولورا در خروج؛ فقط اگر لرزش بیدار شدن روشن باشد. */
    fun tick(ctx: Context) {
        if (!DastyarApp.app.prefs.wakeVibrate) return
        try {
            val v = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
                    else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            else v.vibrate(VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE))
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
