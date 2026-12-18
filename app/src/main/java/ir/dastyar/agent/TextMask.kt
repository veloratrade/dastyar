package ir.dastyar.agent

/** ماسک اطلاعات حساس در متن صفحه (منطق خالص، با تست واحد). */
object TextMask {
    private val otpHint = Regex("(کد|رمز|تایید|تأیید|پویا|یکبار|یک‌بار|otp|code|verification|passcode|pin)", RegexOption.IGNORE_CASE)
    private val cardLike = Regex("(?<![0-9۰-۹])(?:[0-9۰-۹][ \\-]?){12,18}[0-9۰-۹](?![0-9۰-۹])")
    private val iban = Regex("IR[0-9۰-۹ ]{24,30}", RegexOption.IGNORE_CASE)
    private val shortCode = Regex("(?<![0-9۰-۹])[0-9۰-۹]{4,8}(?![0-9۰-۹])")

    /** شماره‌ی کارت/شبا همیشه، و عدد ۴ تا ۸ رقمی در متنی که شبیه پیام کد یک‌بارمصرف است، ماسک می‌شود. */
    fun maskSensitive(t: String): String {
        var r = iban.replace(t) { "IR••••(شبا پنهان شد)" }
        r = cardLike.replace(r) { m -> val d = m.value.filter { it.isDigit() }; "••••" + d.takeLast(4) }
        if (otpHint.containsMatchIn(r)) r = shortCode.replace(r) { "••••" }
        return r
    }
}
