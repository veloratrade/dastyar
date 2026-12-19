package ir.dastyar.agent

/** ماسک اطلاعات حساس در متن صفحه (منطق خالص، با تست واحد). */
object TextMask {
    // واژه‌ی کامل (نه وسط Shopping/Barcode)؛ «تایید» تنها نشانه‌ی کد نیست چون روی هر دکمه‌ی تأیید پرداخت هست
    private val otpHint = Regex("(?<![\\p{L}])(کد|رمز|پویا|یکبار|یک‌بار|otp|code|verification|passcode|pin)(?![\\p{L}])", RegexOption.IGNORE_CASE)
    // ارقام کارت با هر فاصله/خط تیره‌ی بین گروه‌ها (حداکثر ۳ نویسه)
    private val cardLike = Regex("(?<![0-9۰-۹])(?:[0-9۰-۹][\\s\\u00a0\\u2007\\u202f\\-]{0,3}){12,18}[0-9۰-۹](?![0-9۰-۹])")
    private val iban = Regex("IR[0-9۰-۹ ]{24,30}", RegexOption.IGNORE_CASE)
    private val shortCode = Regex("(?<![0-9۰-۹])[0-9۰-۹]{4,8}(?![0-9۰-۹])")
    private const val NEAR = 40

    /** شماره‌ی کارت/شبا همیشه، و عدد ۴ تا ۸ رقمی نزدیکِ (۴۰ نویسه) واژه‌ای مثل «کد» یا «رمز» ماسک می‌شود. */
    fun maskSensitive(t: String): String {
        var r = iban.replace(t) { "IR••••(شبا پنهان شد)" }
        r = cardLike.replace(r) { m -> val d = m.value.filter { it.isDigit() }; "••••" + d.takeLast(4) }
        val hints = otpHint.findAll(r).map { it.range }.toList()
        if (hints.isNotEmpty()) r = shortCode.replace(r) { m ->
            val near = hints.any { h -> m.range.first - h.last <= NEAR && h.first - m.range.last <= NEAR }
            if (near) "••••" else m.value
        }
        return r
    }
}
