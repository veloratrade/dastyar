package ir.dastyar.agent

/**
 * ۲.۲۵.۱: مسیر سریع محلی برای دستورهای رایج (منطق خالص، با تست واحد).
 *
 * لاگ ۲.۲۵: «سارا زنگ بزن یوسف» از بیدارباش تا اولین صدا ۱۴٫۳ ثانیه طول کشید: قدم سریع MULTIPLE گرفت و کار به مدل سنگین
 * (gemini-4-helium، ۹ ثانیه) رفت تا فقط بپرسد «کدوم یوسف؟». حالا:
 *  - تماس («زنگ بزن یوسف»، «یوسف رو زنگ بزن») محلی تجزیه و مخاطب محلی پیدا می‌شود ([CallIntent])؛ چند مخاطب → «کدوم یوسف؟ …»
 *    محلی ([ContactChoice]) و جواب («اولی»، «موبایل»، «آخرش ۴۱۹»، «رضایی») هم محلی؛
 *  - تایمر/آلارم و «یه آهنگ بذار» بی‌مدل ([FastIntent])؛
 *  - کار ساده‌ی یک‌قدمی که جواب ابزارش فقط یک سؤال لازم دارد (MULTIPLE، NOT_FOUND…) با مدل سبک ([ModelRoute])؛ مدل سنگین فقط
 *    برای کار چندقدمی روی صفحه.
 */

/** اسم بیدارباشِ تنظیم‌شده (کاربر ممکن است «ولورا» را مثلاً «سارا» کرده باشد). AgentService مقدارش را از تنظیمات می‌گذارد. */
object WakeName {
    @Volatile var phrase: String = WakeMatcher.DEFAULT_PHRASE

    /** کلمه‌های اسم (نرمال‌شده)؛ «ولورا/velora» همیشه هم اسم حساب می‌شوند (کلمه‌ی پرکننده‌اند، نه دستور) */
    @Volatile private var cache: Pair<String, Set<String>>? = null
    fun words(p: String = phrase): Set<String> {
        cache?.let { if (it.first == p) return it.second }
        val w = (WakeMatcher.aliases(p.ifBlank { WakeMatcher.DEFAULT_PHRASE }) + listOf(WakeMatcher.DEFAULT_PHRASE, "velora"))
            .flatMap { VoiceText.normFa(it).split(' ') }.filter { it.isNotBlank() }.toSet()
        cache = p to w
        return w
    }

    fun isName(word: String, p: String = phrase): Boolean = VoiceText.normFa(word) in words(p)

    /** اسم (و «،» بعدش) از اول جمله برداشته می‌شود: «سارا، زنگ بزن یوسف» → «زنگ بزن یوسف» */
    fun stripLead(text: String, p: String = phrase): String {
        var t = text.trim()
        val names = (WakeMatcher.aliases(p.ifBlank { WakeMatcher.DEFAULT_PHRASE }) + listOf(WakeMatcher.DEFAULT_PHRASE, "velora")).distinct()
            .sortedByDescending { it.length }
        var changed = true
        while (changed) {
            changed = false
            for (n in names) {
                if (n.isBlank()) continue
                if (t.startsWith(n, ignoreCase = true) && (t.length == n.length || !t[n.length].isLetter())) {
                    t = t.substring(n.length).trimStart(' ', '،', ',', '\u200c'); changed = true
                }
            }
        }
        return t
    }
}

/** عدد فارسی به رقم: «۴۱۹»، «419»، «چهارصد و نوزده»، «چهار یک نه» (رقم‌به‌رقم) */
object FaNumber {
    private val ones = mapOf("صفر" to 0, "یک" to 1, "دو" to 2, "سه" to 3, "چهار" to 4, "چار" to 4, "پنج" to 5, "شش" to 6, "شیش" to 6, "هفت" to 7,
        "هشت" to 8, "نه" to 9, "ده" to 10, "یازده" to 11, "دوازده" to 12, "سیزده" to 13, "چهارده" to 14, "پانزده" to 15, "پونزده" to 15,
        "شانزده" to 16, "شونزده" to 16, "هفده" to 17, "هیفده" to 17, "هجده" to 18, "هیجده" to 18, "نوزده" to 19)
    private val tens = mapOf("بیست" to 20, "سی" to 30, "چهل" to 40, "پنجاه" to 50, "شصت" to 60, "هفتاد" to 70, "هشتاد" to 80, "نود" to 90)
    private val hundreds = mapOf("صد" to 100, "یکصد" to 100, "دویست" to 200, "سیصد" to 300, "چهارصد" to 400, "پانصد" to 500, "پونصد" to 500,
        "ششصد" to 600, "شیشصد" to 600, "هفتصد" to 700, "هشتصد" to 800, "نهصد" to 900)

    /** یک کلمه‌ی عددی (۰ تا ۹۰۰) */
    fun word(w: String): Int? = ones[w] ?: tens[w] ?: hundreds[w]

    /** همه‌ی عددهای متن به ترتیب (رقم‌ها، و دنباله‌ی کلمه‌های عددی) */
    fun numbers(text: String): List<String> {
        val t = FaDigits.toLatin(VoiceText.normFa(text))
        val out = ArrayList<String>()
        Regex("[0-9]+").findAll(t).forEach { out.add(it.value) }
        // کلمه‌ها: «چهارصد و نوزده» = 419؛ «چهار یک نه» = 419 (رقم‌به‌رقم)
        val w = t.split(' ').filter { it.isNotBlank() }
        var i = 0
        while (i < w.size) {
            if (w[i] !in ones && w[i] !in tens && w[i] !in hundreds) { i++; continue }
            var j = i
            val seq = ArrayList<String>()
            while (j < w.size && (w[j] in ones || w[j] in tens || w[j] in hundreds || (w[j] == "و" && j + 1 < w.size && (w[j + 1] in ones || w[j + 1] in tens)))) { seq.add(w[j]); j++ }
            val vals = seq.filter { it != "و" }
            val allDigits = vals.size >= 2 && vals.all { (ones[it] ?: 99) <= 9 } && !seq.contains("و")
            if (allDigits) out.add(vals.joinToString("") { ones[it].toString() })
            else {
                var sum = 0
                for (v in vals) sum += hundreds[v] ?: tens[v] ?: ones[v] ?: 0
                out.add(sum.toString())
            }
            i = j
        }
        return out
    }

    /** رقم‌به‌رقم برای گفتن («۴۱۹» → «چهار یک نه») */
    fun spokenDigits(digits: String): String = digits.filter { it.isDigit() }.map { LocalFacts.words(it - '0') }.joinToString(" ")
}

/** انتخاب بین چند مخاطب/شماره‌ی MULTIPLE، بی‌مدل. */
object ContactChoice {
    data class Row(val index: Int, val name: String, val type: String, val last: String, val number: String)

    sealed class Pick {
        data class Index(val index: Int, val why: String) : Pick()
        object Cancel : Pick()
        object Unknown : Pick()
    }

    private val rowRe = Regex("^\\s*(\\d+)\\.\\s+(.+?)\\s+\\((.+?)، آخرش (\\d+)\\)\\s*(.*)$")

    /** ردیف‌های نتیجه‌ی «MULTIPLE: …» (CommActions.rows) */
    fun parseRows(result: String): List<Row> {
        if (!result.startsWith("MULTIPLE")) return emptyList()
        return result.lines().mapNotNull { l -> rowRe.matchEntire(FaDigits.toLatin(l.trim()))?.let { m ->
            Row(m.groupValues[1].toInt(), m.groupValues[2].trim(), m.groupValues[3].trim(), m.groupValues[4], m.groupValues[5].trim())
        } }
    }

    private fun sameNames(rows: List<Row>) = rows.map { FaText.norm(it.name) }.distinct().size == 1

    /** برچسب هر ردیف برای سؤال: اسم (اگر فرق دارند)، نوع (اگر کمک می‌کند)، سه رقم آخر */
    private fun label(r: Row, rows: List<Row>, spoken: Boolean): String {
        val sameName = rows.count { FaText.norm(it.name) == FaText.norm(r.name) } > 1
        val parts = ArrayList<String>()
        if (!sameNames(rows)) parts.add(r.name)
        if (sameName) {
            parts.add(r.type)
            parts.add("آخرش " + if (spoken) FaNumber.spokenDigits(r.last) else FaDigits.toFa(r.last))
        }
        return parts.joinToString(" ")
    }

    /** ۲.۲۸.۱: نامزدهای اسمِ شبیه (نه چند شماره‌ی یک اسم): «منظورت مامان جونه یا مادربزرگ؟» */
    const val CANDIDATES_HEAD = "MULTIPLE (similar names): چند مخاطب شبیه این اسم پیدا شد:"
    fun isCandidates(result: String) = result.startsWith(CANDIDATES_HEAD)

    private fun copula(name: String): String = if (name.endsWith("ه") || name.endsWith("ی") || name.endsWith("ا") || name.endsWith("و")) "$name‌ست" else "${name}ه"

    /** (متن، گفتار): «کدوم یوسف؟ اولی موبایل آخرش ۴۱۹، یا دومی …» */
    fun question(who: String, rows: List<Row>, candidates: Boolean = false): Pair<String, String> {
        if (candidates) {
            val shown = rows.take(3)
            val labels = shown.map { r -> if (shown.count { FaText.norm(it.name) == FaText.norm(r.name) } > 1) "${r.name} ${r.type} آخرش ${FaDigits.toFa(r.last)}" else r.name }
            val spokenL = shown.map { r -> if (shown.count { FaText.norm(it.name) == FaText.norm(r.name) } > 1) "${r.name} ${r.type} آخرش ${FaNumber.spokenDigits(r.last)}" else r.name }
            if (shown.size == 1) return "منظورت ${copula(labels[0])}؟" to "مَنظورِت ${copula(spokenL[0])}؟"
            return "منظورت ${copula(labels[0])} یا ${labels.drop(1).joinToString(" یا ")}؟" to "مَنظورِت ${copula(spokenL[0])} یا ${spokenL.drop(1).joinToString(" یا ")}؟"
        }
        val shown = rows.take(4)
        // ۲.۲۹.۱ (لاگ ۲۱:۰۰:۵۹، سؤال ۷۹ نویسه‌ای): یک مخاطب با چند شماره‌ی هم‌نوع‌نشده («موبایل»، «خانه»…) ⇒ «موبایل یا خونه؟»
        if (sameNames(shown) && rows.size <= 3 && typesDistinct(shown)) {
            val text = "کدوم شماره‌ی ${shown[0].name}؟ " + shown.joinToString(" یا ") { "${it.type} (آخرش ${FaDigits.toFa(it.last)})" } + "؟"
            val speech = "کدوم شماره‌ی ${shown[0].name}؟ " + shown.joinToString(" یا ") { spokenType(it.type) } + "؟"
            return text to speech
        }
        val head = if (sameNames(shown)) "کدوم شماره‌ی ${shown[0].name}؟" else "کدوم $who؟"
        val ords = listOf("اولی", "دومی", "سومی", "چهارمی")
        val text = head + " " + shown.mapIndexed { i, r -> "${ords[i]}: ${label(r, shown, false)}" }.joinToString("، ") + (if (rows.size > 4) "، …" else "") + "؟"
        val speech = head + " " + shown.mapIndexed { i, r -> "${ords[i]} ${label(r, shown, true)}" }.joinToString("، یا ") + "؟"
        return text to speech
    }

    /** همه‌ی ردیف‌ها نوعِ شناخته و متفاوت دارند (موبایل/خانه/محل کار)؛ «دیگر» یا تکراری ⇒ نه */
    fun typesDistinct(rows: List<Row>): Boolean =
        rows.size >= 2 && rows.all { it.type in setOf("موبایل", "خانه", "محل کار") } && rows.map { it.type }.distinct().size == rows.size

    private fun spokenType(t: String) = when (t) { "خانه" -> "خونه"; "محل کار" -> "مَحَلِّ کار"; else -> t }

    /**
     * ۲.۲۹.۱ (لاگ ۲.۲۸.۲، ۲۰:۵۶:۳۷ و ۲۱:۰۱:۱۱: «local contact pick → unclear»): پارسر محلی جواب «کدوم؟» حالا
     *  - ترتیبی با پسوند گفتاری/املایی («اولیشو»، «سومی‌رو»، «دومیه»، «نفر دوم»، «گزینه‌ی سه»، «شماره‌ی ۲ رو بگیر»، first/second)؛
     *  - رقم: سه رقم آخر، «آخرش ۵» (یک رقم)، یا کل شماره با ۰/‎+98 («09121234455»)؛
     *  - نوع شماره با پسوند و هم‌معنی («موبایله»، «مبایلش»، «همراهش»، «خونه‌اش»، «منزل»، «ثابت»، «کارش»، «شرکتش»)؛
     *  - تکه‌ی اسم با همان یکسان‌سازی [ContactMatch] (نیم‌فاصله/فاصله یکی: «مادربزرگ» = «مادر بزرگ»، «مامانم» = «مامان»، اسم کامل
     *    یکی از نامزدها حتی وقتی کلمه‌اش در نامزد دیگر هم هست: «مادر» از بین «مادر» و «مادر بزرگ»).
     */
    private val ordStems = listOf(
        listOf("اول", "یکم", "نخست", "first"), listOf("دوم", "second"), listOf("سوم", "third"),
        listOf("چهارم", "fourth"), listOf("پنجم", "fifth"), listOf("ششم", "sixth"))
    /** پسوندهای گفتاری بعد از ترتیبی/نوع: «ـی»، «ـیه»، «ـیش»، «ـیشو»، «ـیو»، «ـی‌رو» (نیم‌فاصله حذف شده)… */
    private val ordTails = setOf("", "ی", "ین", "یه", "یش", "یشو", "یشه", "یو", "یرو", "یرا", "ه", "و", "ینه", "ینو", "یا", "ش", "شو", "یکه")
    private val lastW = setOf("آخری", "اخری", "آخرین", "اخرین", "آخریه", "آخریش", "اخریش", "آخریشو", "اخریشو", "آخریو", "اخریو", "آخریرو", "اخریرو", "last")
    private val digitCue = setOf("آخرش", "اخرش", "تهش", "آخرشه", "اخرشه", "ته")
    private val rowCue = setOf("شماره", "شمارهی", "شمارهٔ", "ردیف", "ردیفه", "گزینه", "گزینهی", "نفر", "مورد", "number", "row", "option")
    private val cancelW = listOf("هیچکدوم", "هیچ کدوم", "هیچکدام", "هیچ کدام", "بیخیال", "ولش", "کنسل", "نمیخوام", "زنگ نزن")
    /** کلمه‌های پرکننده‌ی جواب («همون که …»، «به … زنگ بزن») که در تطبیق اسم نمی‌آیند */
    private val pickFill = setOf("همون", "همین", "اون", "این", "اونی", "اینی", "که", "به", "با", "رو", "را", "و", "زنگ", "بزن", "بزنم", "بگیر", "بگیرش", "بزنش",
        "تماس", "منظورم", "منظور", "خود", "خودش", "خودم", "آره", "اره", "بله", "نه", "دیگه", "لطفا", "یعنی", "مال", "شماره", "شمارهی", "هست", "هستش", "است", "اینه", "اونه", "گفتم")

    /** «اولیشو» → ۰؛ «دومی» → ۱؛ null اگر کلمه ترتیبی نیست */
    fun ordinalOf(w: String): Int? {
        ordStems.forEachIndexed { i, stems -> for (st in stems) if (w.startsWith(st) && w.removePrefix(st) in ordTails) return i }
        return null
    }

    /** نوع شماره از یک کلمه با پسوند: «موبایله»، «خونه‌اش»، «منزلش»، «ثابت»، «کارش» */
    fun typeOf(w: String): String? {
        fun tail(stem: String) = w.startsWith(stem) && w.removePrefix(stem).let { it.isEmpty() || it in typeTails }
        return when {
            tail("موبایل") || tail("مبایل") || tail("همراه") || w == "mobile" || w == "cell" -> "موبایل"
            tail("خونه") || tail("خانه") || tail("خون") && w != "خون" || tail("منزل") || tail("ثابت") || w == "home" -> "خانه"
            tail("کار") || tail("محلکار") || tail("شرکت") || tail("دفتر") || tail("سرکار") || w == "work" || w == "office" -> "محل کار"
            else -> null
        }
    }
    private val typeTails = setOf("ش", "شه", "شو", "ه", "اش", "هاش", "شون", "شونه", "ی", "یه", "و", "رو", "ست", "هست", "یش", "یشو")

    private fun digitsOf(s: String) = FaDigits.toLatin(s).filter { it.isDigit() }

    fun pick(answer: String, rows: List<Row>): Pick {
        if (rows.isEmpty()) return Pick.Unknown
        val n = VoiceText.normFa(FaDigits.toLatin(answer))
        if (n.isBlank()) return Pick.Unknown
        val words = n.split(' ').filter { it.isNotBlank() }
        if (cancelW.any { (" $n ").contains(" ${VoiceText.normFa(it)} ") }) return Pick.Cancel
        val nums = FaNumber.numbers(answer)
        // کل شماره («۰۹۱۲۱۲۳۴۴۵۵» یا «+98…»): با شکل بین‌المللی مقایسه می‌شود (صفر اول ≠ ۹۸)
        for (num in nums) if (num.length >= 7) {
            val key = PhoneUtil.international(num).takeLast(10)
            val hits = rows.filter { PhoneUtil.international(it.number).takeLast(10).endsWith(key) || digitsOf(it.number).endsWith(num) }
            if (hits.size == 1) return Pick.Index(hits[0].index, "number")
        }
        // سه رقم آخر (یا بیشتر)؛ با «آخرش/تهش» حتی یک رقم
        val cued = words.any { it in digitCue }
        for (num in nums) if (num.length >= 2 || (cued && num.length == 1)) {
            val hits = rows.filter { it.last.endsWith(num) || digitsOf(it.number).endsWith(num) }
            if (hits.size == 1) return Pick.Index(hits[0].index, "digits $num")
        }
        // ترتیب: «اولی»، «دومیشو»…، «آخری»
        for (w in words) ordinalOf(w)?.let { i -> return if (i < rows.size) Pick.Index(rows[i].index, "ordinal ${i + 1}") else Pick.Unknown }
        if (words.any { it in lastW }) return Pick.Index(rows.last().index, "last")
        // «شماره‌ی ۲»، «ردیف دو»، «گزینه سه»، یا فقط «دو»
        val small = nums.mapNotNull { it.toIntOrNull() }.filter { it in 1..rows.size }
        if (small.size == 1 && (words.size <= 3 || words.any { it in rowCue })) return Pick.Index(rows[small[0] - 1].index, "row ${small[0]}")
        // نوع شماره (موبایل/خانه/کار) اگر فقط یکی همان نوع است
        val types = words.mapNotNull { typeOf(it) }.distinct()
        if (types.size == 1) {
            val hits = rows.filter { it.type == types[0] }
            if (hits.size == 1) return Pick.Index(hits[0].index, "type ${types[0]}")
        }
        nameHit(words, rows)?.let { return Pick.Index(it.index, "name") }
        // ۲.۲۸.۱: «آره»، «آره همون»، «همون اولی‌ه» (نامزد اول؛ سؤال «منظورت X ـه؟»)
        if (words.size <= 3 && words.any { it in setOf("آره", "اره", "بله", "آرە", "همون", "همین", "اوهوم", "آهان", "yes", "اوکی") } &&
            words.none { it in setOf("نه", "نخیر", "خیر", "نچ") }) return Pick.Index(rows[0].index, "yes-first")
        // فقط «نه» (بی انتخاب): زنگ نزن
        if (words.size <= 3 && words.any { it in setOf("نه", "نخیر", "خیر", "نچ", "no", "na", "nah") }) return Pick.Cancel
        return Pick.Unknown
    }

    /** ردیفی که اسمش (یا تکه‌ی متمایزش) در جواب آمده؛ فقط اگر یکتا باشد */
    private fun nameHit(words: List<String>, rows: List<Row>): Row? {
        val distinctNames = rows.map { ContactMatch.base(it.name) }.distinct()
        if (distinctNames.size < 2) return null
        val content = words.filter { it !in pickFill && !WakeName.isName(it) }
        if (content.isEmpty()) return null
        val joined = content.joinToString("")
        // (۱) اسم کامل یک نامزد (بی فاصله) در جواب؛ بلندترینِ یکتا («مادربزرگ» بر «مادر» می‌چربد)
        val full = rows.filter { r -> ContactMatch.base(r.name).replace(" ", "").let { it.length >= 2 && joined.contains(it) } }
        if (full.isNotEmpty()) {
            val maxLen = full.maxOf { ContactMatch.base(it.name).replace(" ", "").length }
            val top = full.filter { ContactMatch.base(it.name).replace(" ", "").length == maxLen }.distinctBy { ContactMatch.base(it.name) }
            if (top.size == 1) return rows.first { ContactMatch.base(it.name) == ContactMatch.base(top[0].name) }
        }
        // (۲) کلمه‌ی متمایز اسم (یا با پسوند: «رضاییه»، «مامانم») فقط در یک ردیف
        val common = rows.map { ContactMatch.base(it.name).split(' ').toSet() }.reduce { a, b -> a intersect b }
        // پسوند گفتاری «ـه/ـیه» («بزرگه»، «رضاییه») هم
        val variants = content.flatMap { w -> ContactMatch.queryVariants(w) + listOf("یه", "ه").filter { w.length - it.length >= 3 && w.endsWith(it) }.map { w.removeSuffix(it) } }.toSet()
        val wordHits = rows.filter { r ->
            ContactMatch.base(r.name).split(' ').filter { it.isNotBlank() && it !in common }.any { w -> w in variants || variants.any { v -> v.length >= 3 && w.startsWith(v) } }
        }.distinctBy { ContactMatch.base(it.name) }
        if (wordHits.size == 1) return wordHits[0]
        // (۳) امتیاز ContactMatch (نسبت/غلط STT) با برتری روشن
        val scored = rows.distinctBy { ContactMatch.base(it.name) }.mapNotNull { r ->
            var best = 0.0
            for (i in content.indices) for (j in i + 1..minOf(content.size, i + 3)) {
                ContactMatch.score(ContactMatch.Contact(r.name, "row${r.index}"), content.subList(i, j).joinToString(" "))?.let { best = maxOf(best, it.score) }
            }
            if (best > 0) r to best else null
        }.sortedByDescending { it.second }
        if (scored.isNotEmpty() && scored[0].second >= ContactMatch.STRONG && scored[0].second - (scored.getOrNull(1)?.second ?: 0.0) >= ContactMatch.GAP) return scored[0].first
        return null
    }

    /** یادداشت برای مدل وقتی جواب محلی فهمیده نشد */
    fun hint(request: String, rows: List<Row>, tool: String): String =
        "(یادداشت برنامه: این جواب کاربر به سؤال «کدوم؟» برای درخواست «$request» است. ردیف‌ها:\n" +
            rows.joinToString("\n") { "${it.index}. ${it.name} (${it.type}، آخرش ${it.last})" } +
            "\nاگر معلوم است کدام ردیف، $tool را با choice همان ردیف بزن (انتخاب کاربر همان تأیید است)؛ وگرنه کوتاه دوباره بپرس.)"
}

/** دستورهای یک‌قدمیِ بی‌مدل: تایمر، آلارم، «یه آهنگ بذار» (بی‌اسم). */
object FastIntent {
    sealed class Intent {
        data class Timer(val seconds: Int) : Intent()
        /** @param days ۲.۲۸: آلارم تکراری هفتگی (java.util.Calendar.SUNDAY=1 … SATURDAY=7) برای AlarmClock.EXTRA_DAYS */
        data class Alarm(val hour: Int, val minute: Int, val days: List<Int> = emptyList()) : Intent()
        /** ۲.۲۸: آلارم برای روزی بیش از ۲۴ ساعت بعد («سه روز دیگه ساعت ۹»، «پنجشنبه» وقتی فردا نیست): اپ ساعت تاریخ نمی‌گیرد؛ جواب صادقانه */
        data class AlarmLater(val hour: Int, val minute: Int, val whenLabel: String) : Intent()
        /** آهنگ بی‌اسم: آهنگ‌های گوشی (درهم) */
        object PlayAny : Intent()
        /** ۲.۳۲.۶: «اسکرین‌شات بگیر» / «عکس از صفحه» (ScreenshotIntent) */
        object Screenshot : Intent()
    }

    private val playNoun = setOf("آهنگ", "اهنگ", "موزیک", "موسیقی", "آهنگی", "اهنگی", "موزیکی", "ترانه", "music", "song")
    private val playVerb = setOf("بذار", "بزار", "بذارید", "بزارید", "پخش", "پلی", "play", "بزن", "بخون")
    private val playFill = setOf("یه", "یک", "یدونه", "کن", "بکن", "لطفا", "برام", "واسم", "برامون", "دیگه", "خب", "حالا", "رو", "را")

    fun parse(text: String, nowH: Int = 12, nowM: Int = 0, now: java.time.LocalDateTime? = null): Intent? {
        // ۲.۳۲.۷ قانون ۴: جمله‌ی منفی/لغو («آهنگ نذار»، «زنگ نزن») هرگز فرمان سریع محلی نیست
        if (CancelRule.blocksLocal(text)) return null
        val t = WakeName.stripLead(text)
        val n = FaDigits.toLatin(VoiceText.normFa(t))
        if (n.isBlank()) return null
        val w = n.split(' ').filter { it.isNotBlank() && !WakeName.isName(it) }
        if (w.isEmpty() || w.size > 12) return null
        if (ScreenshotIntent.matches(t)) return Intent.Screenshot
        // «یه آهنگ بذار» / «موزیک پخش کن»: فقط کلمه‌های پخش و پرکننده
        if (w.any { it in playNoun } && w.any { it in playVerb } && w.all { it in playNoun || it in playVerb || it in playFill }) return Intent.PlayAny
        timer(n)?.let { return Intent.Timer(it) }
        val nowDt = now ?: java.time.LocalDate.now().atTime(nowH, nowM)
        alarm(n, nowDt.hour, nowDt.minute)?.let { a -> return withDate(n, a, nowDt) }
        return null
    }

    /**
     * ۲.۲۸ (رفع باگ ممیزی): تاریخ و تکرار دیگر بی‌صدا دور انداخته نمی‌شود.
     *  - «هر روز ۸»، «هر دوشنبه ۱۰» → آلارم تکراری هفتگی (EXTRA_DAYS)؛
     *  - «فردا ۸ صبح»، «پنجشنبه ۸»: فقط اگر همان زمان ۲۴ ساعت آینده است (اپ ساعت نزدیک‌ترین «۸:۰۰» را می‌گذارد) آلارم عادی؛
     *  - وگرنه AlarmLater (جواب صادقانه؛ آلارم اشتباه گذاشته نمی‌شود).
     */
    fun withDate(n: String, a: Intent.Alarm, now: java.time.LocalDateTime): Intent {
        val f = ir.dastyar.agent.schedule.TimeExprFa.scan(n) ?: return a
        val explicitPeriod = f.period != ir.dastyar.agent.schedule.TimeExprFa.Period.NONE || Regex("صبح|بامداد|ظهر|عصر|شب").containsMatchIn(n)
        // تاریخ/تکرار بی صبح/شب: ۱ تا ۱۱ = صبح (آلارم)، نه «نزدیک‌ترین» به الان
        fun h(): Int = if (!explicitPeriod && f.hour != null && f.hour in 1..11) f.hour else a.hour
        when (val r = f.rec) {
            is ir.dastyar.agent.schedule.TimeExprFa.Rec.Weekly -> return Intent.Alarm(h(), a.minute, r.days.map { calDay(it) }.sorted())
            ir.dastyar.agent.schedule.TimeExprFa.Rec.Daily -> return Intent.Alarm(h(), a.minute, (1..7).toList())
            // ۲.۲۹: ماهانه/فاصله‌دار: اپ ساعت ندارد ⇒ آلارم خود ولورا (موتور زمان‌بندی)
            is ir.dastyar.agent.schedule.TimeExprFa.Rec.Monthly, is ir.dastyar.agent.schedule.TimeExprFa.Rec.Interval ->
                return Intent.AlarmLater(h(), a.minute, ir.dastyar.agent.schedule.TimeExprFa.dayLabel(f, now.toLocalDate()))
            else -> {}
        }
        if (!f.hasDate) return a
        val date = ir.dastyar.agent.schedule.TimeExprFa.dateOf(f, now.toLocalDate()) ?: return Intent.AlarmLater(h(), a.minute, ir.dastyar.agent.schedule.TimeExprFa.dayLabel(f, now.toLocalDate()))
        val target = date.atTime(h(), a.minute)
        val mins = java.time.Duration.between(now, target).toMinutes()
        return if (mins in 1..24 * 60) Intent.Alarm(h(), a.minute) else Intent.AlarmLater(h(), a.minute, ir.dastyar.agent.schedule.TimeExprFa.dayLabel(f, now.toLocalDate()))
    }

    private fun calDay(d: java.time.DayOfWeek): Int = (d.value % 7) + 1   // MONDAY(1)→2 … SUNDAY(7)→1

    fun alarmLaterReply(a: Intent.AlarmLater): Pair<String, String> {
        val hh = FaDigits.toFa("%02d:%02d".format(a.hour, a.minute))
        return "آلارم ${a.whenLabel} ساعت $hh رو نمی‌تونم مستقیم بذارم؛ اپ ساعت فقط آلارم ۲۴ ساعت آینده یا آلارم تکراری هفتگی رو قبول می‌کنه. نزدیک‌تر بهش دوباره بگو، یا خودت توی اپ ساعت بذار." to
            "آلارمِ ${a.whenLabel} رو نِمی‌تونَم مُستَقیم بِذارَم؛ اَپِ ساعَت فَقَط بَرایِ بیست و چهار ساعَتِ آینده قَبول می‌کُنه."
    }

    private fun num(s: String): Int? = s.toIntOrNull() ?: FaNumber.numbers(s).singleOrNull()?.toIntOrNull()

    /** «تایمر ۵ دقیقه»، «یه تایمر ده دقیقه‌ای بذار»، «۲۰ ثانیه تایمر»، «تایمر نیم ساعت»، «تایمر یک ساعت و نیم» */
    fun timer(n0: String): Int? {
        val n = (" $n0 ").replace(" یه ", " یک ").trim()
        if (!n.contains("تایمر") && !Regex("دیگه (بیدارم|خبرم|صدام) کن").containsMatchIn(n)) return null
        if (n.contains("آلارم") || n.contains("الارم")) return null
        var total = 0
        var found = false
        if (Regex("(^| )نیم ساعت").containsMatchIn(n) && !Regex("ساعت و نیم").containsMatchIn(n)) { total += 1800; found = true }
        if (Regex("(یه|یک) ربع").containsMatchIn(n)) { total += 900; found = true }
        val unit = Regex("([0-9]+|[^ ]+(?: و [^ ]+)?) ?(ساعت|دقیقه|ثانیه)(?:ای|ه ای|یی)?( و نیم)?")
        for (m in unit.findAll(n)) {
            val raw = m.groupValues[1]
            val v = num(raw) ?: num(raw.substringAfterLast(' ')) ?: continue
            val mul = when (m.groupValues[2]) { "ساعت" -> 3600; "دقیقه" -> 60; else -> 1 }
            total += v * mul + (if (m.groupValues[3].isNotEmpty()) mul / 2 else 0)
            found = true
        }
        return if (found && total in 1..24 * 3600) total else null
    }

    /** «آلارم ساعت ۷ بذار»، «ساعت شش و نیم صبح بیدارم کن»، «آلارم ۶:۳۰» → ساعت ۲۴ساعته (نزدیک‌ترین زمانِ بعد از الان اگر صبح/شب نگفت) */
    fun alarm(n: String, nowH: Int, nowM: Int): Intent.Alarm? {
        val cue = Regex("آلارم|الارم|هشدار|ساعت ?زنگ|بیدارم کن|کوک کن").containsMatchIn(n)
        if (!cue || n.contains("تایمر")) return null
        val w = n.split(' ').filter { it.isNotBlank() }
        fun numAt(i: Int): Int? = w.getOrNull(i)?.let { it.toIntOrNull() ?: FaNumber.word(it) }
        var h: Int? = null
        var min = 0
        Regex("(^| )([0-9]{1,2})[:.]([0-9]{2})( |$)").find(n)?.let { m -> h = m.groupValues[2].toInt(); min = m.groupValues[3].toInt() }
        if (h == null) {
            val si = w.indices.firstOrNull { w[it] == "ساعت" && numAt(it + 1) != null }
            var k = if (si != null) si + 1 else w.indices.firstOrNull { w[it].toIntOrNull() != null } ?: return null
            var hv = numAt(k) ?: return null
            // «بیست و سه»
            if (hv == 20 && w.getOrNull(k + 1) == "و" && (numAt(k + 2) ?: 99) in 1..3) { hv += numAt(k + 2)!!; k += 2 }
            h = hv
            // «۶:۳۰» (دونقطه در نرمال‌سازی فاصله شد): «6 30»
            val nextDigits = w.getOrNull(k + 1)
            if (nextDigits != null && nextDigits.length == 2 && nextDigits.toIntOrNull() in 0..59 && w[k].toIntOrNull() != null) min = nextDigits.toInt()
            else if (w.getOrNull(k + 1) == "و") {
                val nx = w.getOrNull(k + 2)
                when {
                    nx == "نیم" -> min = 30
                    nx == "ربع" -> min = 15
                    numAt(k + 2) != null -> {
                        var mv = numAt(k + 2)!!
                        if (mv >= 20 && mv % 10 == 0 && w.getOrNull(k + 3) == "و" && (numAt(k + 4) ?: 99) in 1..9) mv += numAt(k + 4)!!
                        min = mv
                    }
                }
            }
            if (Regex("ربع (به|کم)").containsMatchIn(n) && min == 0) { min = 45; hv -= 1; h = (hv + 24) % 24 }
        }
        var hh = h ?: return null
        if (hh !in 0..23 || min !in 0..59) return null
        val period = when {
            Regex("صبح|بامداد").containsMatchIn(n) -> "am"
            Regex("بعدازظهر|بعد از ظهر|عصر").containsMatchIn(n) -> "pm"
            n.contains("ظهر") -> "noon"
            n.contains("شب") -> "night"
            else -> ""
        }
        hh = when (period) {
            "am" -> if (hh == 12) 0 else hh
            "pm" -> if (hh < 12) hh + 12 else hh
            "noon" -> if (hh in 1..4) hh + 12 else hh
            "night" -> when { hh == 12 -> 0; hh in 5..11 -> hh + 12; else -> hh }
            else -> if (hh in 1..12) nearest(hh, min, nowH, nowM) else hh
        }
        return Intent.Alarm(hh % 24, min)
    }

    /** ۷ بدون صبح/شب: نزدیک‌ترین ۷:۰۰ یا ۱۹:۰۰ بعد از الان */
    fun nearest(h12: Int, min: Int, nowH: Int, nowM: Int): Int {
        val now = nowH * 60 + nowM
        val a = (h12 % 12) * 60 + min
        val b = a + 12 * 60
        fun ahead(x: Int) = (x - now + 24 * 60) % (24 * 60)
        return if (ahead(a) <= ahead(b)) h12 % 12 else h12 % 12 + 12
    }

    /** (متن، گفتار) برای تایمر */
    fun timerReply(sec: Int): Pair<String, String> {
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        val parts = ArrayList<Pair<String, String>>()
        if (h > 0) parts.add("${FaDigits.toFa(h)} ساعت" to "${LocalFacts.words(h)} ساعَت")
        if (m > 0) parts.add("${FaDigits.toFa(m)} دقیقه" to "${LocalFacts.words(m)} دَقیقه")
        if (s > 0) parts.add("${FaDigits.toFa(s)} ثانیه" to "${LocalFacts.words(s)} ثانیه")
        return "تایمر ${parts.joinToString(" و ") { it.first }} گذاشتم." to "تایمِرِ ${parts.joinToString(" و ") { it.second }} گُذاشتَم."
    }

    fun alarmReply(h: Int, m: Int, days: List<Int> = emptyList()): Pair<String, String> {
        if (days.isNotEmpty()) {
            val (t, sp) = alarmReply(h, m)
            val which = if (days.size == 7) "هر روز" else "هر " + days.joinToString(" و ") { listOf("یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه")[it - 1] }
            return t.replace("آلارم ساعت", "آلارم $which ساعت") to sp.replace("آلارمِ ساعَتِ", "آلارمِ $which ساعَتِ")
        }
        val hh = "%02d:%02d".format(h, m)
        val h12 = (h % 12).let { if (it == 0) 12 else it }
        val part = when (h) { in 4..11 -> "صبح"; in 12..15 -> "ظهر"; in 16..19 -> "عصر"; else -> "شب" }
        val spokenMin = if (m == 0) "" else if (m == 30) " و نیم" else " و ${LocalFacts.words(m)} دَقیقه"
        return "آلارم ساعت ${FaDigits.toFa(hh)} گذاشتم." to "آلارمِ ساعَتِ ${LocalFacts.words(h12)}$spokenMin $part رو گُذاشتَم."
    }
}

/**
 * کدام مدل برای این قدم (منطق خالص، با تست): مسیر سریع و «کار سبک» با مدل سریع (gemini-3.5-flash-lite)؛ مدل سنگین فقط برای
 * کار چندقدمی روی صفحه. کار سبک = مسیر سریع به‌خاطر نتیجه‌ای به مسیر کار رفته که فقط یک سؤال یا انتخاب لازم دارد.
 */
object ModelRoute {
    private val askPrefixes = listOf("MULTIPLE", "NOT_FOUND", "AMBIGUOUS", "BAD_CHOICE", "NEED_PERMISSION", "NEED_")

    /** نتیجه‌های ابزارِ قدم سریع فقط سؤال/انتخاب می‌خواهند؟ (بدون ابزار handoff مثل send_message/camera) */
    fun lightFollowUp(results: List<Pair<String, String>>, handoff: Set<String>): Boolean =
        results.isNotEmpty() && results.none { it.first in handoff } && results.any { r -> askPrefixes.any { r.second.startsWith(it) } } &&
            results.all { r -> askPrefixes.any { r.second.startsWith(it) } || r.second.startsWith(FinishGate.VERIFIED) || r.first == "say" }

    /** کار سبک دیگر سبک نیست: مدل صفحه خواست، یا روی صفحه کاری کرد */
    private val heavyTools = setOf("tap", "tap_xy", "long_press", "swipe", "type_text", "scroll", "read_page", "escalate", "global_action", "find_file", "pick_file", "share_file",
        "pinch", "set_value", "find_beats", "app_memory")
    fun staysLight(calls: List<String>): Boolean = calls.none { it in heavyTools }

    fun model(quick: Boolean, light: Boolean, quickModel: String, taskModel: String): String = if (quick || light) quickModel else taskModel
}

/** خط فارسی در رونویسی Gemini (لاگ ۲.۲۵: «سارا hang bizzar» به‌جای «سارا آهنگ بذار»). */
object SttScript {
    /** اسم‌های برند/اپ که لاتینشان طبیعی است */
    private val brands = setOf("youtube", "telegram", "instagram", "whatsapp", "spotify", "google", "gmail", "chrome", "chatgpt", "gemini", "wifi", "wi-fi",
        "bluetooth", "sms", "pdf", "ok", "okay", "app", "android", "samsung", "iphone", "x", "twitter", "netflix", "snapp", "digikala", "eitaa", "rubika",
        "soundcloud", "velora", "play", "music", "yt", "tv", "gps", "usb", "dm", "ai")

    private fun latinWords(t: String): List<String> = Regex("[A-Za-z][A-Za-z'\\-]*").findAll(t).map { it.value.lowercase() }.toList()
    private fun hasPersian(t: String) = t.any { it in '\u0600'..'\u06FF' }

    /** کلمه‌های لاتینی که برند نیستند (حرف فارسیِ آوانویسی‌شده) */
    fun strayLatin(t: String, wake: String = WakeName.phrase): List<String> {
        val wakeLatin = latinWords(wake).toSet()
        return latinWords(t).filter { it !in brands && it !in wakeLatin && it.length >= 2 }
    }

    /**
     * متن نهایی: اگر Gemini کلمه‌ی لاتینِ غیربرند دارد و متن فارسیِ جایگزین (Vosk/روی گوشی) هست، جایگزین؛ وگرنه همان Gemini.
     * @return (متن، دلیل یا null)
     */
    fun choose(gemini: String, alt: String?): Pair<String, String?> {
        val stray = strayLatin(gemini)
        if (stray.isEmpty()) return gemini to null
        val a = alt?.trim().orEmpty()
        if (a.isNotBlank() && hasPersian(a) && strayLatin(a).isEmpty()) return a to "latin in gemini (${stray.take(3).joinToString(",")}) → persian alternative"
        return gemini to null
    }

    /** باید دوباره (با دستور سخت‌گیرتر) رونویسی شود؟ وقتی بیشترِ متن لاتینِ غیربرند است و جایگزینی نیست */
    fun needsReask(gemini: String): Boolean {
        val stray = strayLatin(gemini)
        if (stray.isEmpty()) return false
        val total = gemini.split(Regex("\\s+")).count { it.isNotBlank() }
        return stray.size * 2 >= total || !hasPersian(gemini.replace(Regex("[A-Za-z'\\-]"), "").let { s -> WakeName.words().fold(s) { acc, w -> acc.replace(w, "") } })
    }

    /**
     * ۲.۲۵.۳: لاگ ۲.۲۵.۲ (۱۵:۰۱:۰۳، وسط آهنگ): Gemini «سارا 85 زنگ بزن.» نوشت و Vosk «سارا به یاسین زنگ بزن». مخاطبِ تماس
     * عدد کوتاه (نه شماره تلفن) و در متن جایگزین (Vosk) اسم واقعی: متن جایگزین. null یعنی همان Gemini.
     */
    fun digitCallee(gemini: String, alt: String?): String? {
        val a = alt?.trim().orEmpty()
        if (a.isBlank() || !hasPersian(a)) return null
        val g = CallIntent.parse(gemini) ?: return null
        val who = FaDigits.toLatin(g.who).replace(" ", "")
        if (who.isEmpty() || !who.all { it.isDigit() } || who.length > 4) return null
        val o = CallIntent.parse(a) ?: return null
        return if (o.who.any { it.isLetter() } && FaDigits.toLatin(o.who).none { it.isDigit() }) a else null
    }

    const val PROMPT_RULE = " Write Persian speech ONLY in Persian (Arabic) script — never transliterate Persian words into Latin letters " +
        "(e.g. write «آهنگ بذار», never «ahang bezar» or «hang bizzar»). Keep Latin letters only for genuine English brand or app names (YouTube, Telegram)."
}

/**
 * ۲.۲۵.۱: جواب بله/نه‌ی تأیید، اول محلی (منطق خالص، با تست). لاگ ۲.۲۵: «verdict=unclear (4 chars via gemini)» بدون متن؛
 * احتمالاً «بله؟» (پرسشی) یا آوانویسی لاتین («bale»، «areh»). حالا: (۱) متن Gemini با واژه‌نامه (شامل آوانویسی لاتین)،
 * (۲) متن روی گوشی اگر Gemini پرسشی ننوشته بود، (۳) «بله؟/آره؟» کوتاهِ پرسشی بی‌فراخوانی مدل دوباره پرسیده می‌شود،
 * (۴) فقط بقیه به Gemini.
 */
object ConfirmLocal {
    data class Local(val verdict: String, val source: String)

    private fun isShortQuestion(t: String): Boolean {
        val raw = t.trim()
        return (raw.endsWith("؟") || raw.endsWith("?")) && VoiceText.normFa(raw).split(' ').count { it.isNotBlank() } <= 2
    }

    fun verdict(text: String, alt: String = ""): Local? {
        VoiceText.yesNoVerdict(text)?.let { return Local(it, "local:text") }
        if (alt.isNotBlank() && !isShortQuestion(text)) VoiceText.yesNoVerdict(alt)?.let { return Local(it, "local:on-device") }
        return null
    }

    /** مدل هم برای «بله؟» تنها «unclear» می‌گوید: بی‌معطلی دوباره بپرس */
    fun skipModel(text: String): Boolean = isShortQuestion(text)

    /** متن، نرمال‌شده و نویسه‌ها برای لاگ جواب مبهم */
    fun describe(text: String): String = "text=«$text» norm=«${VoiceText.normFa(text)}» codepoints=${VoiceText.codepoints(text)}"
}
