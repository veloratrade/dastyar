package ir.dastyar.agent

/**
 * hark-fixes: دنباله‌ی یک تماس (منطق خالص، با تست).
 * مشکل: بعد از «به مامان زنگ بزن»، جمله‌ی «با سیم‌کارت دو تماس بگیر» هیچ مخاطبی نداشت (ScheduleIntent: decision=none:no-callee)،
 * مسیر محلی ردش می‌کرد و به مدل می‌رفت؛ مدل هم (به‌خصوص وقتی حافظه خاموش است یا مدل سبک جایگزین شده) نمی‌دانست «کی»، و
 * CallGuard برای «با سیم دو» (بی فعل تماس) اصلاً اجازه‌ی تماس نمی‌داد. حالا آخرین مقصد تماس (شماره + اسم) چند دقیقه نگه داشته
 * می‌شود ([CommActions.lastTarget]) و این دنباله‌ها همان مقصد را با سیم خواسته‌شده دوباره می‌گیرند:
 *  «با سیم‌کارت دو تماس بگیر»، «با سیم دو بگیرش»، «سیم دوم»، «با خط یک بزن»، «با ایرانسل بگیر»، «دوباره زنگ بزن»، «یه بار دیگه بگیرش».
 */
object CallFollowUp {
    /** دنباله فقط تا این مدت بعد از آخرین تماس معتبر است */
    const val WINDOW_MS = 5 * 60_000L

    sealed class Kind {
        /** همان مخاطب با این سیم */
        data class WithSim(val ref: SimChoice.Ref) : Kind()
        /** همان مخاطب، دوباره (سیم پیش‌فرض/ذخیره‌شده) */
        object Redial : Kind()
    }

    private val simWords = setOf("سیم", "سیمکارت", "کارت", "خط", "sim", "اسلات")
    private val verbs = setOf("زنگ", "بزن", "بزنش", "بزنید", "بزنین", "تماس", "بگیر", "بگیرش", "بگیرید", "بگیرین", "call", "dial")
    private val redialFill = setOf("دوباره", "باز", "یه", "یک", "بار", "دیگه", "دیگر", "مجدد", "مجددا", "همون", "همین", "رو", "را", "بهش", "باهاش", "لطفا", "پس",
        "شماره", "شمارشو", "شمارش", "اون", "again", "redial") + verbs

    private fun words(raw: String) = FaDigits.toLatin(FaText.norm(raw)).lowercase().replace(Regex("[؟?!،,.؛]"), " ").replace("سیمکارت", "سیم کارت")
        .split(Regex("\\s+")).filter { it.isNotBlank() }

    fun parse(raw: String, carriers: List<String> = emptyList()): Kind? {
        val w = words(raw)
        if (w.isEmpty() || w.size > 9) return null
        val ref = SimChoice.parseAnswer(raw, carriers)
        if (ref != null && ref !is SimChoice.Ref.Suggested) {
            // «دو» یا «دومی» تنها جواب سؤال دیگری هم می‌تواند باشد: واژه‌ی سیم/خط، اسم اپراتور یا فعل تماس لازم است
            val carrierSaid = ref is SimChoice.Ref.Carrier
            if (carrierSaid || w.any { it in simWords } || w.any { it in verbs }) return Kind.WithSim(ref)
            return null
        }
        val again = w.contains("دوباره") || w.contains("مجدد") || w.contains("مجددا") || w.contains("again") || w.contains("redial") ||
            (w.contains("بار") && (w.contains("دیگه") || w.contains("دیگر")))
        if (again && w.any { it in verbs } && w.all { it in redialFill }) return Kind.Redial
        return null
    }

    fun valid(at: Long, now: Long = System.currentTimeMillis()) = at > 0 && now - at in 0..WINDOW_MS
}
