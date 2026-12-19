package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۶ (#9): صدای امضا هنگام بیدار شدن و پایان کار. */
class EarconTest {
    @Test fun signatureIsFirstWakeChoice() {
        assertEquals(Earcon.SIGNATURE, Sounds.WAKE.first().first)
    }

    @Test fun doneOnlyForSuccessfulTasksWithActions() {
        assertTrue(Earcon.playDone(true, Earcon.SIGNATURE, success = true, taskRunning = true, usedTools = true, inCall = false))
        assertFalse(Earcon.playDone(false, Earcon.SIGNATURE, true, true, true, false))      // خاموش
        assertFalse(Earcon.playDone(true, "none", true, true, true, false))                 // بی‌صدا
        assertFalse(Earcon.playDone(true, Earcon.SIGNATURE, false, true, true, false))      // ناموفق
        assertFalse(Earcon.playDone(true, Earcon.SIGNATURE, true, false, true, false))      // گپ، نه کار
        assertFalse(Earcon.playDone(true, Earcon.SIGNATURE, true, true, false, false))      // بدون اقدام
        assertFalse(Earcon.playDone(true, Earcon.SIGNATURE, true, true, true, true))        // وسط تماس
    }

    @Test fun earconFilesAreShort() {
        val dir = java.io.File("src/main/res/raw")
        val wake = java.io.File(dir, "velora_earcon_wake.wav"); val done = java.io.File(dir, "velora_earcon_done.wav")
        assertTrue(wake.exists() && done.exists())
        fun ms(f: java.io.File): Int { val b = f.readBytes(); val rate = (b[24].toInt() and 0xFF) or ((b[25].toInt() and 0xFF) shl 8) or ((b[26].toInt() and 0xFF) shl 16)
            return ((b.size - 44) / 2 * 1000L / rate).toInt() }
        assertTrue(ms(wake) <= Earcon.WAKE_MAX_MS)
        assertTrue(ms(done) <= 800)
    }
}
