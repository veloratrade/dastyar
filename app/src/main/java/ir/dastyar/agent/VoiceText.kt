package ir.dastyar.agent

/**
 * منطق خالص متن گفتاری (بدون وابستگی به اندروید، با تست واحد):
 * بله/نه، کلمه‌های توقف، خداحافظی، برداشتن اسم دستیار، و تصمیم درباره‌ی هر نوبت گفت‌وگو.
 */
object VoiceText {

    /** یکسان‌سازی: ي/ك عربی، اعراب، نیم‌فاصله و آپوستروف حذف یا یکی می‌شوند. */
    /**
     * ۲.۲۵: بر پایه‌ی [FaText.base] (ى/ۀ عربی، کشیده، نویسه‌های جهت LRM/RLM، ZWSP/BOM هم حذف یا یکی می‌شوند) و همه‌ی علامت‌های
     * یونیکد (\p{P}/\p{S}: «…»، «؛»، «٫»، «!»…) فاصله می‌شوند؛ در ۲.۲۴ جواب ۳ نویسه‌ای رونویسی Gemini با یکی از این‌ها «مبهم» می‌ماند.
     */
    fun normFa(t: String): String = FaText.base(t)
        .replace(Regex("[\\u064B-\\u065F\\u0670'’`]"), "")
        .replace("\u200c", "")
        .replace(Regex("[\\p{Punct}\\p{P}\\p{S}،؟!.«»]"), " ")
        .replace(Regex("\\s+"), " ").trim().lowercase()

    /** کشیدگی گفتاری («بلههه»، «نههه»، «آررره») → شکل پایه برای جست‌وجو در واژه‌نامه */
    fun squeeze(w: String): String = w.replace(Regex("(.)\\1+"), "$1")

    /** نویسه‌ها به‌صورت U+XXXX (برای لاگ جواب‌های کوتاهِ مبهم: نویسه‌ی نامرئی/عربی معلوم شود) */
    fun codepoints(t: String): String = t.take(24).map { "U+%04X".format(it.code) }.joinToString(" ")

    private fun inSet(w: String, set: Set<String>) = w in set || squeeze(w) in set

    /** «نه»ی قطعی: هر جا بیاید جواب «نه» است. */
    private val noWords = setOf("نه", "نخیر", "نهخیر", "نخیرم", "خیر", "نچ", "نوچ", "نع", "ولش", "بیخیال", "کنسل", "وایسا", "no", "nope", "nah", "cancel", "stop", "dont", "not", "na", "nakhir", "kheyr", "kheir", "nach")
    /** «اصلا/هرگز/صبر» فقط وقتی «نه»اند که هیچ کلمه‌ی «آره»/فعل امری در جمله نباشد («اره اصلا بفرست» = آره). */
    private val softNoWords = setOf("اصلا", "هرگز", "صبر")
    /** عبارت‌های تأکیدی که فعل منفی دارند ولی معنی‌شان «زودتر انجام بده» است. */
    private val urgeYes = listOf("صبر نکن", "معطل نکن", "معطلش نکن", "دست دست نکن", "لفتش نده", "شک نکن", "تردید نکن", "نگران نباش")
    private val negVerb = Regex("^(نکن|نده|نفرست|نزن|نخر|نپرداز|نریز|نکنید|ندید|نفرستید|نفرستش|نکنش|ندش|نزنش|نزنید|نزنیدش|نزنین|نگیرید|نکنین|نفرستین|ندین|نمی.*|نمیخوا.*|نخواستم|نخوام|نباشه|نذار|نگذار|نرو|نگیر)$")
    private val yesWords = setOf("آره", "اره", "آرره", "ارره", "بله", "آری", "باشه", "بفرست", "بفرستش", "همینه", "درسته", "اوکی", "اوکیه", "اکی", "حتما", "اوهوم",
        "بزن", "بکن", "بده", "بگیر", "بزنش", "بگیرش", "بکنش", "بدش", "برو", "بفرما", "بفرمایید", "حله", "ردیفه", "ردیف", "یس", "خوبه", "عالیه", "موافقم", "صحیحه", "اوهوم",
        // جمع/مؤدبانه و «بزنگ» (زنگ بزن)
        "بزنگ", "بزنگش", "بزنید", "بزنیدش", "بکنید", "بدید", "بدین", "بگیرید", "بفرستید", "بفرستین", "بفرستیدش", "آرررره", "ارررره", "بعله", "بلی",
        // ۲.۲۵: جواب‌های کوتاهِ رایج دیگر
        "آها", "اها", "آهان", "اهان", "چشم", "قبول", "قبوله", "البته", "دقیقا", "صددرصد", "آرههه", "اوهوم", "اوکیه", "باشهه",
        "yes", "ok", "okay", "sure", "yeah", "yep", "yup", "go",
        // ۲.۲۵.۱: آوانویسی لاتین رونویسی («bale»، «areh»)
        "bale", "baleh", "bali", "balle", "are", "areh", "aareh", "aare", "ari", "chashm", "bashe", "hatman", "doroste")
    private val yesPhrases = listOf("انجام بده", "انجامش بده", "مشکلی نیست", "مشکل نداره", "بزن بریم", "بزن بره", "بفرست بره", "اره دیگه", "آره دیگه", "انجام بدید", "انجامش بدید", "زنگ بزنید", "تماس بگیرید", "بله لطفا", "آره لطفا", "اره لطفا", "بله حتما", "go ahead")

    /**
     * جواب بله/نه از روی کلمه‌ها؛ null یعنی مبهم (به مدل سپرده می‌شود).
     * «نه» و هر فعل منفی (نده، نکن، نفرست، نمی‌خوام…) همیشه اول بررسی می‌شود، پس «انجام نده» هرگز «بله» نیست.
     * «برو، حله، اوکیه، ردیفه، یس، مشکلی نیست…» بله‌اند؛ «آره، صبر نکن بفرست» دیگر «نه» نیست.
     */
    fun yesNoVerdict(heard: String): String? {
        var n = normFa(heard)
        if (n.isEmpty()) return null
        // «صبر نکن/معطل نکن» تأکید بر انجام است: پیش از بررسی فعل منفی برداشته می‌شود
        var urged = false
        for (u in urgeYes.map { normFa(it) }) if ((" $n ").contains(" $u ")) { n = (" $n ").replace(" $u ", " ").trim(); urged = true }
        val words = n.split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return if (urged) "yes" else null
        if (words.any { inSet(it, noWords) || negVerb.matches(it) } || n.contains("دست نگه دار")) return "no"
        val yes = urged || words.any { inSet(it, yesWords) } || yesPhrases.any { (" $n ").contains(" ${normFa(it)} ") }
        if (words.any { it in softNoWords } && !yes) return "no"
        // «بله؟» / «آره؟» کوتاهِ پرسشی یعنی «چی؟/بفرمایید؟»، نه تأیید: مبهم است و به مدل/دکمه سپرده می‌شود
        val raw = heard.trim()
        if ((raw.endsWith("؟") || raw.endsWith("?")) && words.size <= 2) return null
        return if (yes) "yes" else null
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
     * پیشوند/پسوند توقف فقط وقتی جمله را «توقف» می‌کند که بقیه‌ی جمله کلمه‌های بی‌اثر (دیگه، لطفاً، مرسی…) باشد؛
     * پس «قطع کن آهنگو» یا «بیخیال اون، یه آهنگ بذار» دستور حساب می‌شوند، نه پایان گفت‌وگو.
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
            restWords.isNotEmpty() && restWords.all { it in softWords || WakeName.isName(it) }
        }
    }

    /** خداحافظی فقط وقتی که بقیه‌ی جمله کلمه‌های بی‌اثر باشد؛ «خداحافظ ولی اول آهنگ رو قطع کن» یک دستور است و دور ریخته نمی‌شود. */
    fun isGoodbye(t: String): Boolean {
        val n = normFa(t)
        return listOf("خداحافظ", "خدافظ", "خدانگهدار", "bye", "goodbye").any { w ->
            if (n == w) return@any true
            val rest = when { n.startsWith("$w ") -> n.removePrefix("$w "); n.endsWith(" $w") -> n.removeSuffix(" $w"); else -> return@any false }
            rest.split(' ').filter { it.isNotBlank() }.all { it in softWords || WakeName.isName(it) }
        }
    }

    /** لغو صریح کار در جریان (نه «برو» که در جواب سؤال یعنی «انجامش بده»). */
    fun isCancel(t: String): Boolean {
        val n = normFa(t)
        if (n.length > 25) return false
        val c = listOf("کنسل", "ولش کن", "ولش", "بیخیال", "بیخیالش", "نمیخوام", "نمیخواد", "لازم نیست", "بسه", "کافیه", "cancel", "never mind", "forget it")
        // «بیخیال اون، یه آهنگ بذار» درخواست تازه است، نه فقط لغو
        return c.any { w ->
            if (n == w || n == "نه $w") return@any true
            val rest = when { n.startsWith("$w ") -> n.removePrefix("$w "); n.endsWith(" $w") -> n.removeSuffix(" $w"); else -> return@any false }
            rest.split(' ').filter { it.isNotBlank() }.let { r -> r.isNotEmpty() && r.all { it in softWords || it == "نه" || WakeName.isName(it) } }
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
    // یکسان‌سازی مشترک (FaText): کشیده و نویسه‌های جهت هم حذف می‌شوند، مثل WakeMatcher («ولـورا» = «ولورا»)
    private fun nw(x: String) = FaText.base(x).replace("آ", "ا")
        .replace(Regex("[\\u200c\\p{Punct}،؟!.]"), "")

    /**
     * «سارا، آهنگ فلان رو پخش کن» → «آهنگ فلان رو پخش کن». اسم فقط وقتی برداشته می‌شود که قبلش فقط کلمه‌های پرکننده باشد.
     *
     * فقط تطبیق کامل کلمه (بعد از یکسان‌سازی) یا شکل‌های چندتکه‌ی همان اسم («ولو را»، «و لورا») که WakeMatcher می‌شناسد؛
     * پس «ولوم رو زیاد کن» دست نمی‌خورد.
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
            // ۳) ۲.۳۲.۱: اسم دلخواه با املای دیگر («ساره»، «Sara»، «صارا»)، همان که مرحله‌ی ۲ بیدارباش می‌پذیرد
            if (!WakeMatcher.isDefaultPhrase(phrase)) for (k in 0 until minOf(2, words.size - start)) {
                val joined = words.subList(start, start + k + 1).joinToString("") { nw(it) }
                if (WakeMatcher.fuzzyName(listOf(WakeMatcher.normWord(joined)), phrase)) return rest(words, start + k + 1)
            }
        }
        return t
    }

    private fun rest(words: List<String>, from: Int) = words.drop(from).joinToString(" ").trim().trimStart('،', ',', '.', '!').trim()
}
