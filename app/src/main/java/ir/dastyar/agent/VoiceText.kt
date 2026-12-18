package ir.dastyar.agent

/**
 * منطق خالص متن گفتاری (بدون وابستگی به اندروید، با تست واحد):
 * بله/نه، کلمه‌های توقف، خداحافظی، برداشتن اسم دستیار، و تصمیم درباره‌ی هر نوبت گفت‌وگو.
 */
object VoiceText {

    /** یکسان‌سازی: ي/ك عربی، اعراب، نیم‌فاصله و آپوستروف حذف یا یکی می‌شوند. */
    fun normFa(t: String): String = t.replace('ي', 'ی').replace('ك', 'ک').replace("أ", "ا").replace("إ", "ا")
        .replace(Regex("[\\u064B-\\u065F\\u0670'’`]"), "")
        .replace("\u200c", "")
        .replace(Regex("[\\p{Punct}،؟!.«»]"), " ")
        .replace(Regex("\\s+"), " ").trim().lowercase()

    private val noWords = setOf("نه", "نخیر", "نچ", "اصلا", "هرگز", "ولش", "بیخیال", "کنسل", "صبر", "وایسا", "no", "nope", "cancel", "stop", "dont", "not")
    private val negVerb = Regex("^(نکن|نده|نفرست|نزن|نخر|نپرداز|نریز|نکنید|ندید|نفرستید|نفرستش|نکنش|ندش|نزنش|نمی.*|نمیخوا.*|نخواستم|نخوام|نباشه|نذار|نگذار|نرو|نگیر)$")
    private val yesWords = setOf("آره", "اره", "آرره", "بله", "آری", "باشه", "بفرست", "بفرستش", "همینه", "درسته", "اوکی", "حتما", "اوهوم",
        "بزن", "بکن", "بده", "بگیر", "بزنش", "بگیرش", "yes", "ok", "okay", "sure", "yeah", "yep")

    /**
     * جواب بله/نه از روی کلمه‌ها؛ null یعنی مبهم (به مدل سپرده می‌شود).
     * «نه» و هر فعل منفی (نده، نکن، نفرست، نمی‌خوام…) همیشه اول بررسی می‌شود، پس «انجام نده» هرگز «بله» نیست.
     */
    fun yesNoVerdict(heard: String): String? {
        val n = normFa(heard)
        val words = n.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        if (words.any { it in noWords || negVerb.matches(it) } || n.contains("دست نگه دار")) return "no"
        if (words.any { it in yesWords } || n.contains("انجام بده") || n.contains("انجامش بده")) return "yes"
        return null
    }

    val stopWords = listOf("بسه", "کافیه", "تمومه", "تموم شد", "تموم کن", "تمومش کن", "خداحافظ", "خدافظ", "خدانگهدار", "ممنون کافیه", "مرسی کافیه", "مرسی", "ممنون", "فعلا",
        "قطع کن", "قطعش کن", "قطع شو", "برو", "برو دیگه", "برو بیرون", "خاموش شو", "خاموش", "ساکت شو", "ساکت", "ولش کن", "بیخیال", "کنسل", "دیگه کاری ندارم", "کاری ندارم", "نمی‌خوام", "نمیخوام",
        "stop", "bye", "goodbye", "that's all", "cancel")
    private val exactOnly = setOf("برو", "مرسی", "ممنون", "خاموش", "ساکت", "کنسل", "فعلا", "نمیخوام", "cancel", "stop").map { normFa(it) }.toSet()
    private val stopNorm = stopWords.map { normFa(it) }.distinct()

    /** کلمه‌هایی که کنار یک کلمه‌ی توقف معنی جمله را عوض نمی‌کنند («بسه دیگه»، «تمومش کن لطفاً»). */
    private val softWords = (setOf("دیگه", "دیگ", "لطفا", "مرسی", "ممنون", "خب", "باشه", "اره", "آره", "جان", "جون", "عزیزم", "پس", "فعلا", "دستیار", "ولورا", "velora", "please", "thanks", "ok", "okay") +
        stopWords).map { normFa(it) }.toSet()

    /**
     * 2.16 — ریشه‌ی «شنید ولی انجام نداد»: قبلاً هر جمله‌ی کوتاهی که با یک کلمه‌ی توقف شروع/تمام می‌شد گفت‌وگو را می‌بست؛
     * «قطع کن آهنگو»، «بیخیال اون، یه آهنگ بذار»، «خاموش کن چراغ قوه رو» به‌جای اجرا با «باشه، هر وقت کار داشتی صدام کن» تمام می‌شد.
     * حالا پیشوند/پسوند فقط وقتی توقف است که بقیه‌ی جمله کلمه‌های بی‌اثر (دیگه، لطفاً، مرسی…) باشد.
     */
    fun isStop(t: String): Boolean {
        val n = normFa(t)
        if (n.length > 25 || n.isEmpty()) return false
        return stopNorm.any { w ->
            if (n == w || n == "$w دیگه" || n == "دیگه $w") return@any true
            if (w in exactOnly) return@any false
            val restWords = when {
                n.startsWith("$w ") -> n.removePrefix("$w ")
                n.endsWith(" $w") -> n.removeSuffix(" $w")
                else -> return@any false
            }.split(' ').filter { it.isNotBlank() }
            restWords.isNotEmpty() && restWords.all { it in softWords }
        }
    }

    fun isGoodbye(t: String): Boolean {
        val n = normFa(t)
        return listOf("خداحافظ", "خدافظ", "خدانگهدار", "bye", "goodbye").any { n == it || n.startsWith("$it ") || n.endsWith(" $it") }
    }

    /** لغو صریح کار در جریان (نه «برو» که در جواب سؤال یعنی «انجامش بده»). */
    fun isCancel(t: String): Boolean {
        val n = normFa(t)
        if (n.length > 25) return false
        val c = listOf("کنسل", "ولش کن", "ولش", "بیخیال", "بیخیالش", "نمیخوام", "نمیخواد", "لازم نیست", "بسه", "کافیه", "cancel", "never mind", "forget it")
        // 2.16: «بیخیال اون، یه آهنگ بذار» درخواست تازه است، نه فقط لغو (قبلاً دور ریخته می‌شد)
        return c.any { w ->
            if (n == w || n == "نه $w") return@any true
            val rest = when { n.startsWith("$w ") -> n.removePrefix("$w "); n.endsWith(" $w") -> n.removeSuffix(" $w"); else -> return@any false }
            rest.split(' ').filter { it.isNotBlank() }.let { r -> r.isNotEmpty() && r.all { it in softWords || it == "نه" } }
        } || n == "نه"
    }

    enum class Turn { RUN, END_SESSION, CANCEL_PENDING, RUN_WITH_STOP_HINT }

    /**
     * تصمیم درباره‌ی یک جمله‌ی کاربر در گفت‌وگوی صوتی.
     * - وقتی دستیار سؤالی پرسیده و منتظر جواب است (مثلاً «همین علی رضاییه؟»)، «برو»، «بزن»، «آره برو دیگه» جواب سؤال‌اند و هرگز گفت‌وگو را نمی‌بندند.
     * - فقط خداحافظی صریح گفت‌وگو را می‌بندد؛ «کنسل/بیخیال» فقط کار در انتظار را رها می‌کند.
     */
    fun classifyTurn(text: String, pendingQuestion: Boolean, taskInProgress: Boolean): Turn {
        if (isGoodbye(text)) return Turn.END_SESSION
        if (pendingQuestion) {
            if (yesNoVerdict(text) == "yes") return Turn.RUN
            val n = normFa(text)
            if (n == "برو" || n == "برو دیگه" || n == "آره برو" || n == "اره برو") return Turn.RUN
            return if (isCancel(text)) Turn.CANCEL_PENDING else Turn.RUN
        }
        if (isStop(text)) return if (taskInProgress) Turn.RUN_WITH_STOP_HINT else Turn.END_SESSION
        return Turn.RUN
    }

    private val fillers = setOf("سلام", "هی", "اهای", "ای", "خب", "hey", "hi", "ok", "okay")
    private fun nw(x: String) = x.replace('ي', 'ی').replace('ك', 'ک').replace("آ", "ا")
        .replace(Regex("[\\u064B-\\u065F\\u200c\\p{Punct}،؟!.]"), "").lowercase()

    /**
     * «سارا، آهنگ فلان رو پخش کن» → «آهنگ فلان رو پخش کن». اسم فقط وقتی برداشته می‌شود که قبلش فقط کلمه‌های پرکننده باشد.
     *
     * 2.16 — ریشه‌ی «دستور را خورد»: قبلاً هر کلمه‌ی ۳+ حرفی که با سه حرف اول اسم شروع می‌شد «اسم» حساب می‌شد؛
     * برای «ولورا» یعنی «ولوم رو زیاد کن» → «رو زیاد کن» و «ولو کن…» → اول جمله بریده می‌شد و مدل دستور ناقص می‌گرفت.
     * حالا فقط تطبیق کامل کلمه (بعد از یکسان‌سازی) یا شکل‌های چندتکه‌ی همان اسم («ولو را»، «و لورا») که WakeMatcher می‌شناسد.
     */
    fun stripWake(t: String, wakePhrase: String): String {
        val phrase = wakePhrase.trim()
        if (phrase.isEmpty()) return t
        val pw = phrase.split(Regex("\\s+")).map { nw(it) }.filter { it.isNotEmpty() }
        if (pw.isEmpty()) return t
        val targets = WakeMatcher.spotTargets(phrase).map { nw(it) }.toSet() + pw.joinToString("")
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        for (start in 0 until minOf(5, words.size)) {
            if (words.take(start).any { nw(it) !in fillers }) break
            // ۱) همان کلمه‌های اسم، دقیق
            val cand = words.drop(start).take(pw.size).map { nw(it) }
            if (cand.size == pw.size && cand == pw) return rest(words, start + pw.size)
            // ۲) اسم که چندتکه نوشته شده («ولو را» / «و لورا»): ۱ تا ۳ کلمه‌ی کامل که چسبیده دقیقاً اسم می‌شوند
            val sb = StringBuilder()
            for (k in 0 until minOf(3, words.size - start)) {
                sb.append(nw(words[start + k]))
                if (sb.toString() in targets) return rest(words, start + k + 1)
            }
        }
        return t
    }

    private fun rest(words: List<String>, from: Int) = words.drop(from).joinToString(" ").trim().trimStart('،', ',', '.', '!').trim()
}
