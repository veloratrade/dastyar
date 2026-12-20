package ir.dastyar.agent

/*
 * ۲.۳۲.۷ — قانون‌های کلی (docs/specs/policy-rules.md). قانون صاحب پروژه: یک نقطه‌ی تصمیم برای هر رفتار، نه وصله‌ی تک‌جمله‌ای.
 *  - [CancelRule]: نفی/لغو، پیش از هر تشخیص دستور (FastIntent، MediaCommands، ShortcutAsk، مدل).
 *  - [SelfLine]: هر جمله‌ای که ولورا به ابتکار خودش می‌گوید (سلام، پیشنهاد ادامه، جمله‌های جایگزین، «دوباره بگو»).
 * قفل صدا (قانون ۱) در OwnerGate (OwnerLock.kt) است؛ ایمنی اقدام (قانون ۳) در ActionSafety (Device2326.kt).
 */

/**
 * قانون ۴ — نفی و لغو. یک تابع ([decide]) و یک جدول:
 *
 *  | ورودی                                                                 | نتیجه     |
 *  |-----------------------------------------------------------------------|-----------|
 *  | فعل امری منفی (نذار/نزن/نکن/نفرست/…) یا «نمی‌خوام/لازم نیست» بی محتوای تازه | CANCEL    |
 *  | جمله‌ی لغو («بیخیال»، «ولش کن»، «کنسل»، «نه») وقتی ولورا سؤالی پرسیده   | CANCEL    |
 *  | نفی + فعل امری مثبت بعدش، یا نفی + جمله‌ی کامل («نذار گوشی قفل بشه»)    | NEGATED   |
 *  | بقیه                                                                  | NONE      |
 *
 * CANCEL: هیچ اقدامی، کار/سؤال در انتظار رها، فقط «باشه.». NEGATED: هیچ مسیر محلی سریع (پخش، آلارم، الگوی میان‌بر)؛ مدل با یادداشت.
 * پارسرهای محلی ([MediaCommands]، [FastIntent]) هم اول [blocksLocal] را می‌پرسند، تا هر مسیر ورودی (صدا، تایپ، صف) زیر همین قانون باشد.
 */
object CancelRule {
    enum class Kind { NONE, CANCEL, NEGATED }

    /** ریشه‌ی فعل‌های امری رایج (بی «ب»/«ن»). یک فهرست برای هر دو شکل مثبت و منفی. */
    private const val STEMS = "ذار|زار|زن|کن|گیر|فرست|ده|خون|خوان|بند|کش|پرس|گو|نویس|گرد|ریز|بر|یار|یاور|شو"
    /** «نذار»، «نزنش»، «نکنید»، «نفرستین» — کل کلمه */
    private val negImp = Regex("^ن($STEMS)(ید|ین)?(ش|شو|شون|شونو)?$")
    /** «بذار»، «بزنش»، «بکن»، «کن»، «بفرست»، «بده» — کل کلمه */
    private val posImp = Regex("^(ب($STEMS)|کن)(ید|ین)?(ش|شو|شون|شونو)?$")
    /** نفی بی فعل امری («نمی‌خوام»، «لازم نیست») — بعد از normFa نیم‌فاصله‌ها حذف شده‌اند */
    private val negPhrase = listOf("نمیخوام", "نمیخواد", "نمیخوایم", "نخواستم", "لازم نیست", "لازم نکرده", "نیازی نیست", "نمیخواستم")
    /** عبارت‌های لغو که فعل «کن» دارند ولی درخواست تازه نیستند */
    private val cancelVerbs = listOf("ولش کن", "ول کن", "کنسل کن", "کنسلش کن", "لغو کن", "لغوش کن", "بس کن", "تمومش کن")
    /** بیش از این تعداد کلمه بعد از فعل منفی = جمله‌ی کامل (مدل تصمیم می‌گیرد) */
    const val MAX_TAIL_WORDS = 2
    const val SAY = "باشه."
    const val HINT = "(یادداشت برنامه: جمله‌ی کاربر منفی است («نکن/نذار/نمی‌خوام»). کاری را که نفی کرده انجام نده؛ فقط اگر بعدش چیز دیگری خواسته، همان را انجام بده.)"

    private fun words(n: String) = n.split(' ').map { it.trim('،', ',', '.', '!', '؟', '?', '«', '»') }.filter { it.isNotBlank() }

    /** [pendingQuestion]: ولورا همین حالا سؤالی پرسیده و منتظر جواب است (میان‌بر، تأیید، روشن کردن، پیشنهاد ادامه) */
    fun decide(text: String, pendingQuestion: Boolean): Kind {
        val n = VoiceText.normFa(text)
        if (n.isBlank()) return Kind.NONE
        // «دیگه به اون جواب نده» فرمان قفل صدا (GuestCommand) است، نه لغو کار
        if (GuestCommand.parse(text) != null) return Kind.NONE
        if (pendingQuestion && VoiceText.isCancel(text)) return Kind.CANCEL
        val w = words(n)
        // آخرین جای نفی: فعل امری منفی یا عبارت نفی
        var last = -1; var lastLen = 1
        w.forEachIndexed { i, t -> if (negImp.matches(t)) { last = i; lastLen = 1 } }
        for (p in negPhrase) {
            val pw = p.split(' ')
            for (i in 0..(w.size - pw.size)) if (w.subList(i, i + pw.size) == pw && i >= last) { last = i; lastLen = pw.size }
        }
        if (last < 0) return Kind.NONE
        val tail = w.drop(last + lastLen)
        // فعل امری مثبت هر جای جمله (جز خودِ عبارت‌های لغو مثل «ولش کن»): درخواست تازه یا متن دیکته («بهش بگو بهم زنگ نزن») ⇒ مدل
        val rest = (w.subList(0, last) + tail).joinToString(" ").let { r -> cancelVerbs.fold(" $r ") { acc, c -> acc.replace(" $c ", " ") } }
        if (words(rest).any { posImp.matches(it) }) return Kind.NEGATED
        // «نذار گوشی قفل بشه» / «نمی‌خوام زنگ بزنی، پیام بده»: جمله‌ی کامل بعد از نفی
        if (tail.size > MAX_TAIL_WORDS) return Kind.NEGATED
        return Kind.CANCEL
    }

    /** مسیرهای محلی سریع (بی مدل) برای این متن بسته‌اند؟ (نفی یا لغو؛ بی‌وابستگی به سؤال در انتظار) */
    fun blocksLocal(text: String): Boolean = decide(text, false) != Kind.NONE
}

/**
 * قانون ۲ — هر جمله‌ای که ولورا به ابتکار خودش می‌گوید. یک بررسی ([check]) و یک جای خرابی ([vet]):
 *
 *  | قاعده | شرح                                                                          |
 *  |-------|------------------------------------------------------------------------------|
 *  | R1    | بی گیومه/نشانه/تگ/یادداشت برنامه («»"[]{}<>*#…، «یادداشت»)                   |
 *  | R2    | سؤال بله/نه فقط برای تأیید یک اقدام ([Purpose.CONFIRM]); وگرنه جمله‌ی خبری یا سؤال باز (چی/کی/کجا/چه/…) یا صدا زدن تنها («جانم؟»، «بله؟»، «جانم علی؟») |
 *  | R3    | متن آزاد حافظه/ابزار (موضوع، اسم آهنگ، کار نیمه‌کاره) هرگز داخل جمله نیست؛ فقط اسم کوتاه ([Slot.NAME]، ≤ ۲ کلمه) |
 *  | R4    | کوتاه: سلام ≤ [MAX_GREETING_WORDS] کلمه، تأیید/پیشنهاد ≤ [MAX_CONFIRM_WORDS]، جمله‌ی جایگزین ≤ [MAX_FALLBACK_WORDS] |
 *
 * خرابی: سلام → «جانم؟»؛ پیشنهاد → گفته نمی‌شود (null)؛ جمله‌ی جایگزین → «ببخشید، نشد؛ یه بار دیگه بگو.»
 */
object SelfLine {
    enum class Purpose { GREETING, OFFER, CONFIRM, FALLBACK }
    enum class SlotKind { NAME, FREE }
    data class Slot(val kind: SlotKind, val value: String)

    /**
     * ۲.۳۲.۸: ۵ → ۲ (فقط صدا زدن: «جانم؟»، «بله؟»، «در خدمتم.»). لاگ ۱۹:۲۰:۳۶ ۲.۳۲.۷: «جانم؟ عصرت بخیر، بگو.» (۴ کلمه) ۳٫۱ ثانیه طول کشید و
     * گوش دادن ۳٫۷ ثانیه بعد از اسم شروع شد. سلام فقط اعلام «شنیدم» است؛ هر چیز بیشتر تأخیر است.
     */
    const val MAX_GREETING_WORDS = 2
    const val MAX_CONFIRM_WORDS = 8
    const val MAX_FALLBACK_WORDS = 16
    const val SAFE_GREETING = "جانم؟"
    const val SAFE_GREETING_SPOKEN = "جانَم؟"
    const val SAFE_FALLBACK = "ببخشید، نشد؛ یه بار دیگه بگو."
    const val SAFE_FALLBACK_SPOKEN = "بِبَخشید، نَشُد؛ یه بارِ دیگه بِگو."

    private val markers = Regex("[«»\"“”„\\[\\]\\{\\}<>*#_|~`⟦⟧]|یادداشت|\\(یاد")
    private val whWords = setOf("چی", "چیه", "چیو", "چیرو", "چه", "کی", "کیه", "کجا", "کجاست", "کدوم", "کدام", "چطور", "چطوری", "چجوری", "چرا", "چند", "چقدر", "چیکار", "چکار", "کو")
    private val vocative = setOf("جانم", "جونم", "بله", "بلی", "سلام", "هان", "بفرما", "بفرمایید", "ولورا")

    private fun words(n: String) = n.split(Regex("[\\s،,.!؛;:؟?]+")).filter { it.isNotBlank() }

    /** null = سالم؛ وگرنه علت (برای لاگ و تست) */
    fun check(text: String, purpose: Purpose, slots: List<Slot> = emptyList()): String? {
        val t = text.trim()
        if (t.isBlank()) return "empty"
        if (markers.containsMatchIn(t)) return "R1 marker/quote"
        // ۲.۳۲.۹ R5: خطاب به کاربر (دوم‌شخص) — «صدامو نشناختم» (اول‌شخص درباره‌ی صدای کاربر) هرگز
        if (PersonCheck.wrongPerson(t)) return "R5 first person about the user"
        val free = slots.firstOrNull { it.kind == SlotKind.FREE || words(VoiceText.normFa(it.value)).size > 2 }
        if (free != null) return "R3 memory/tool text in the line"
        val names = slots.filter { it.kind == SlotKind.NAME }.flatMap { words(VoiceText.normFa(it.value)) }.toSet()
        val n = Diacritics.strip(t)
        if (purpose != Purpose.CONFIRM) {
            // هر جمله‌ی پرسشی: باز (کلمه‌ی پرسشی) یا فقط صدا زدن
            for (q in Regex("[^.!؛;؟?]*[؟?]").findAll(n)) {
                val qw = words(VoiceText.normFa(q.value))
                if (qw.isEmpty()) continue
                if (qw.any { it in whWords }) continue
                if (qw.all { it in vocative || it in names }) continue
                return "R2 yes/no question"
            }
        }
        val count = words(n).size
        val max = when (purpose) { Purpose.GREETING -> MAX_GREETING_WORDS; Purpose.OFFER, Purpose.CONFIRM -> MAX_CONFIRM_WORDS; Purpose.FALLBACK -> MAX_FALLBACK_WORDS }
        if (count > max) return "R4 too long ($count > $max words)"
        return null
    }

    fun ok(text: String, purpose: Purpose, slots: List<Slot> = emptyList()) = check(text, purpose, slots) == null

    /**
     * تنها جای تصمیم: جمله (متن، گفتار) یا جایگزین امنش. گفتار اِعراب‌دار است؛ هر دو بررسی می‌شوند. null فقط برای [Purpose.OFFER] (نگو).
     */
    fun vet(shown: String, spoken: String, purpose: Purpose, slots: List<Slot> = emptyList()): Pair<String, String>? {
        val why = check(shown, purpose, slots) ?: check(spoken, purpose, slots)
        if (why == null) return shown to spoken
        try { AudioDiag.log("self-line", "${purpose.name.lowercase()} rejected ($why): «${TurnText.clip(shown)}»") } catch (_: Throwable) {}
        return when (purpose) {
            Purpose.GREETING -> SAFE_GREETING to SAFE_GREETING_SPOKEN
            Purpose.OFFER -> null
            Purpose.CONFIRM, Purpose.FALLBACK -> SAFE_FALLBACK to SAFE_FALLBACK_SPOKEN
        }
    }
}
