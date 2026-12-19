package ir.dastyar.agent

/**
 * ۲.۲۴: جواب ولورا با یک سؤال بله/نه تمام شد؟ (منطق خالص، با تست)
 *
 * در لاگ ۲.۲۳ جواب ۸۱ نویسه‌ای یک سؤال تأیید بود، ولی چون مدل آن را با finish گفته بود (نه ask_user)، نوبت بعد مثل یک دستور
 * معمولی با پنجره‌ی ۹ ثانیه گوش داد و هیچ خط [confirm] ثبت نشد. حالا چنین جوابی «سؤال در انتظار» حساب می‌شود: پنجره‌ی
 * طولانی‌تر، «نه/برو» پایان گفت‌وگو حساب نمی‌شود، و جواب با VoiceText.yesNoVerdict سنجیده و در [confirm] ثبت می‌شود.
 */
object ReplyQuestion {
    private val whWords = setOf("چی", "چیه", "چیو", "چیرو", "چه", "چرا", "کجا", "کجای", "کدوم", "کدام", "کدومش", "کدومو", "کی", "کیه", "چند", "چندتا", "چطور", "چطوری", "چجوری", "چگونه",
        "what", "which", "where", "when", "who", "why", "how")
    private val yesNoCues = listOf("آیا", "ایا", "میخوای", "میخواین", "میخواید", "میخواهی", "میخواهید", "موافقی", "موافقید", "مطمئنی", "مطمئنید", "باشه", "درسته", "اوکیه",
        "خوبه", "بزنم", "بفرستم", "بگیرم", "کنم", "بذارم", "بگذارم", "بخونم", "بخوانم", "بکنم", "بدم", "ببندم", "بازش کنم", "پخش کنم", "زنگ بزنم", "انجام بدم", "ادامه بدم", "بریم",
        "shall i", "should i", "do you want", "want me to")

    /** آخرین جمله‌ی [reply] (بعد از آخرین . ! یا خط تازه) */
    fun lastSentence(reply: String): String {
        val t = reply.trim().trimEnd(' ', '\u200f', '\u200e')
        val cut = t.dropLast(1).indexOfLast { it == '.' || it == '!' || it == '\n' || it == '؛' }
        return (if (cut >= 0) t.substring(cut + 1) else t).trim()
    }

    fun isYesNo(reply: String): Boolean {
        val s = lastSentence(reply)
        if (!(s.endsWith("؟") || s.endsWith("?"))) return false
        val n = VoiceText.normFa(s)
        if (n.isEmpty()) return false
        val words = n.split(' ').filter { it.isNotBlank() }
        // سؤال «چی/کدوم/کجا…» یا انتخاب «الف یا ب؟» بله/نه نیست
        if (words.any { it in whWords }) return false
        if (" $n ".contains(" یا ") || " $n ".contains(" or ")) return false
        val cues = yesNoCues.map { VoiceText.normFa(it) }
        if (cues.any { c -> (" $n ").contains(" $c ") || n.endsWith(" $c") || n == c }) return true
        // فعل اول‌شخص مفرد در آخر سؤال: «…بفرستمش؟»، «…رو باز کنم؟»
        val last = words.last()
        return last.length >= 3 && last.startsWith("ب") && (last.endsWith("م") || last.endsWith("مش"))
    }

    /** پنجره‌ی گوش دادن بعد از سؤال بله/نه (کمتر از ۲۰ ثانیه‌ی ask_user، بیشتر از ۹ ثانیه‌ی دستور معمولی) */
    const val WAIT_MS = 15_000L

    /** یادداشت برای مدل همراه جواب کاربر */
    fun hint(question: String, verdict: String?): String = when (verdict) {
        "yes" -> "(یادداشت برنامه: این جواب «بله»ی کاربر به سؤال آخرت است: «${question.take(120)}». همان کار را انجام بده.)"
        "no" -> "(یادداشت برنامه: این جواب «نه»ی کاربر به سؤال آخرت است: «${question.take(120)}». آن کار را انجام نده.)"
        else -> "(یادداشت برنامه: این حرف کاربر در جواب سؤال آخرت است: «${question.take(120)}».)"
    }
}
