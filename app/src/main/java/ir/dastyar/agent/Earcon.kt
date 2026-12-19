package ir.dastyar.agent

/** ۲.۲۶ (#9): صدای امضای ولورا (earcon) — منطق خالص، با تست. */
object Earcon {
    /** شناسه‌ی صدای بیدار شدن امضا (res/raw/velora_earcon_wake.wav)؛ پیش‌فرض نصب‌های تازه */
    const val SIGNATURE = "signature"

    /** حداکثر طول صدای بیدار شدن (ضبط بعد از آن شروع می‌شود) */
    const val WAKE_MAX_MS = 500

    /**
     * صدای پایان کار فقط وقتی: روشن است، صداها بی‌صدا نشده‌اند، کار واقعاً اقدامی انجام داده و موفق بوده
     * (نه برای گپ/جواب ساده)، و وسط تماس تلفنی نیستیم.
     */
    fun playDone(enabled: Boolean, wakeSound: String, success: Boolean, taskRunning: Boolean, usedTools: Boolean, inCall: Boolean): Boolean =
        enabled && wakeSound != "none" && success && taskRunning && usedTools && !inCall
}
