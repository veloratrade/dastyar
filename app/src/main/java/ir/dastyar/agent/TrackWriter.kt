package ir.dastyar.agent

import android.media.AudioTrack

/**
 * 2.16: نوشتن غیرمسدود در AudioTrack (تنها صاحب track همان کوروتین پخش است).
 * write مسدود روی track مکث‌شده هرگز برنمی‌گشت و آزاد کردن track از ترد دیگر وسط write خطای
 * «Unable to retrieve AudioTrack pointer for write()» می‌داد. false یعنی نوشتن قطع شد (توقف یا track از دست رفته).
 */
object TrackWriter {
    suspend fun writeAll(t: AudioTrack, data: ByteArray, maxWaitMs: Long = 30_000, active: () -> Boolean): Boolean {
        var p = 0
        var idleSince = 0L
        while (p < data.size) {
            if (!active()) return false
            val n = try { t.write(data, p, data.size - p, AudioTrack.WRITE_NON_BLOCKING) } catch (_: IllegalStateException) { return false }
            if (n < 0) return false
            if (n == 0) {
                val now = System.currentTimeMillis()
                if (idleSince == 0L) idleSince = now else if (now - idleSince > maxWaitMs) return false
                kotlinx.coroutines.delay(10)
            } else { p += n; idleSince = 0L }
        }
        return true
    }
}
