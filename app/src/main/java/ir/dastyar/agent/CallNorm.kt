package ir.dastyar.agent

/**
 * ۲.۲۸.۱: یکسان‌سازی گفتار روزمره (تهرانی) پیش از تشخیص تماس/زمان‌بندی (منطق خالص، با تست).
 *
 * لاگ ۲.۲۸.۰ (۱۹:۱۲–۱۹:۲۳): «ساعت هفت و نیم ب مادرم زنگ بزن» و جمله‌های بلندتر با پرکننده هرگز به مسیر محلی نرسید
 * (هیچ «route: local schedule» نیست) و مدل سبک (flash-lite) زمان را «الان» گذاشت. این‌جا شکل‌های گفتاری به یک شکل پایه
 * برگردانده می‌شوند تا [CallIntent] و [ir.dastyar.agent.schedule.ScheduleIntent] همان الگوهای ساده را ببینند:
 *  - «ب» → «به»، «صب/صُب» → «صبح»، «هفت‌ونیم» → «هفت و نیم»، «زنگبزن» → «زنگ بزن»، «سیمکارت» → «سیم کارت»
 *  - پرکننده‌های اول/آخر: «سارا جان میشه لطفا …»، «… ببینم/مرسی/دیگه»، «یادت باشه/یادت نره …»
 *  - فعل‌های گفتاری: «زنگ بزنی/بزنید/میزنی/بزنین» → «زنگ بزن»، «تماس بگیری…» → «تماس بگیر»
 *  - فعل شکسته: «یه زنگ به X بزن» / «زنگ به X بزن» → «به X زنگ بزن»؛ «یه تماس با X بگیر» → «با X تماس بگیر»
 *  - «شماره (ی) X (رو) بگیر(ش)»، «مامانمو بگیر»، «Xرو بگیر» (فقط برای نسبت‌ها یا با «شماره») → «به X زنگ بزن»
 *  - ساعت بی «ساعت» در اول جمله: «هفت و نیم به مامانم …» → «ساعت هفت و نیم به مامانم …»
 *  - انتخاب سیم‌کارت داخل جمله («با سیم دو»، «با خط دوم»، «با ایرانسل») جدا می‌شود ([SimChoice])
 * خروجی فقط شناسه‌ی الگوها را برای لاگ دارد (نه اسم، نه شماره).
 */
object CallNorm {
    data class Norm(val text: String, val pats: List<String>, val sim: SimChoice.Ref? = null)

    private val leadFillers = listOf("ولورا", "velora", "لطفا", "لطفاً", "میشه", "می شه", "میتونی", "می تونی", "میتونید", "خواهش میکنم", "خواهشا",
        "خب", "خوب", "ببین", "ببخشید", "سلام", "جان", "جون", "عزیزم", "عزیز", "یه لحظه", "اوکی", "اوکی", "باشه", "پس", "حالا", "اره", "آره", "بله",
        "یادت باشه", "یادت نره", "یادت نره که", "یادت باشه که", "یه کاری کن", "یه کاری بکن", "برام", "واسم", "بی زحمت", "قربونت", "ممنون میشم")
    private val tailFillers = listOf("لطفا", "لطفاً", "ممنون", "ممنونم", "مرسی", "ببینم", "دیگه", "باشه", "عزیزم", "میشه", "حتما", "سریع", "قربونت", "خب", "ها",
        "بی زحمت", "ممنون میشم", "اوکی")
    /** نسبت‌های خانوادگی گفتاری (برای «مامانمو بگیر» که بی «شماره» هم تماس است) */
    private val relationWords = Relation.allWords()

    private fun tok(s: String): List<String> =
        FaDigits.toLatin(FaText.norm(s)).replace('٫', ':').replace(Regex("[؟?!،,؛;\"«»()\\[\\]…]"), " ").replace(Regex("(?<=[^0-9])\\.|\\.(?=[^0-9]|$)"), " ")
            .split(' ').map { it.trim('.', ' ', '-') }.filter { it.isNotBlank() }

    /** تک‌واژه‌های چسبیده/گفتاری */
    private val joined = mapOf(
        "ب" to "به", "صب" to "صبح", "صبحی" to "صبح", "ظهری" to "ظهر", "زنگبزن" to "زنگ بزن", "زنگبزنی" to "زنگ بزنی", "تماسبگیر" to "تماس بگیر",
        "ونیم" to "و نیم", "وربع" to "و ربع", "یهربع" to "یه ربع", "نیمساعت" to "نیم ساعت", "یهساعت" to "یه ساعت", "سیمکارت" to "سیم کارت",
        "سیمکارتم" to "سیم کارت", "پسفردا" to "پسفردا", "فرداصب" to "فردا صبح", "فرداصبح" to "فردا صبح", "امشبی" to "امشب", "عصری" to "عصر",
        "بهش" to "بهش", "بعدازظهر" to "بعدازظهر", "یکربع" to "یک ربع", "دیگ" to "دیگه", "دیگع" to "دیگه", "زنگی" to "زنگ"
    )

    fun normalize(raw: String, carriers: List<String> = SimChoice.KNOWN_CARRIERS): Norm {
        val pats = ArrayList<String>()
        var w = tok(WakeName.stripLead(FaText.norm(raw))).flatMap { t ->
            val j = joined[t]
            if (j != null && j != t) { if (t == "ب") pats.add("ba-short") else if (t == "صب" || t == "صبحی") pats.add("sob") else pats.add("joined"); j.split(' ') }
            else if (Regex("^[0-9]{1,2}و(نیم|ربع)$").matches(t)) { pats.add("joined"); listOf(t.substringBefore('و'), "و", t.substringAfter('و')) }
            else listOf(t)
        }
        if (w.isNotEmpty() && WakeName.isName(w[0])) { w = w.drop(1); pats.add("wake") }
        var s = w.joinToString(" ")
        // سیم‌کارت داخل جمله
        val simX = SimChoice.extract(s, carriers)
        if (simX != null) { s = simX.first; pats.add("sim-in-request") }
        // پرکننده‌های اول و آخر (تکراری: «سارا جان میشه لطفا …»)
        var changed = true
        var lead = false; var tail = false
        while (changed) {
            changed = false
            for (f in leadFillers) if (s == f || s.startsWith("$f ")) { s = s.removePrefix(f).trim(); changed = true; lead = true }
            if (s.isNotEmpty() && WakeName.isName(s.substringBefore(' '))) { s = s.substringAfter(' ', ""); changed = true; lead = true }
            for (f in tailFillers) if (s.endsWith(" $f")) { s = s.removeSuffix(f).trim(); changed = true; tail = true }
        }
        // «یادت باشه» وسط جمله (بعد از زمان): «ساعت هفت و نیم یادت باشه به مامانم زنگ بزنی»
        Regex("\\s(یادت باشه|یادت نره)( که)?\\s").find(" $s ")?.let { s = (" $s ").replace(it.value, " ").trim(); lead = true }
        if (lead) pats.add("lead-filler"); if (tail) pats.add("tail-filler")
        // فعل‌های گفتاری
        val v0 = s
        s = s.replace(Regex("زنگ (?:می ?زنی|می ?زنید|می ?زنین|بزنی|بزنید|بزنین)(?= |$)"), "زنگ بزن")
            .replace(Regex("تماس (?:می ?گیری|می ?گیرید|بگیری|بگیرید|بگیرین)(?= |$)"), "تماس بگیر")
        if (s != v0) pats.add("verb-variant")
        // فعل شکسته: «یه زنگ به X بزن (…)»، «زنگ به X بزن»، «یه تماس با X بگیر»
        Regex("(?:^| )(?:یه |یک )?زنگ (به|با) (.{1,48}?) (?:بزن|بزنی|بزنید|بزنین|می ?زنی)(?= |$)").find(s)?.let { m ->
            s = s.replaceRange(m.range, (if (m.range.first > 0) " " else "") + "به ${m.groupValues[2]} زنگ بزن"); pats.add("split-verb")
        }
        Regex("(?:^| )(?:یه |یک )تماس (با|به) (.{1,48}?) بگیر(?= |$)").find(s)?.let { m ->
            s = s.replaceRange(m.range, (if (m.range.first > 0) " " else "") + "با ${m.groupValues[2]} تماس بگیر"); pats.add("split-verb")
        }
        // «یه زنگ بزن به X» → «زنگ بزن به X» (CallIntent «یه» را می‌پذیرد؛ برای ScheduleIntent یکدست)
        // «شماره (ی) X (رو) بگیر(ش)»
        Regex("(?:^| )شماره (?:ی )?(.{1,40}?)(?: رو| را)? بگیر(?:ش)?(?= |$)").find(s)?.let { m ->
            val who = m.groupValues[1].let { w -> if (w.endsWith("و") && Relation.of(w.dropLast(1)) != null) w.dropLast(1) else w.removeSuffix("مو").let { x -> if (x != w && Relation.of(x + "م") != null) x + "م" else w } }
            s = s.replaceRange(m.range, (if (m.range.first > 0) " " else "") + "به $who زنگ بزن"); pats.add("number-get")
        }
        // «مامانمو بگیر»، «مامانو بگیرش»، «بابامو بگیر»، «مامانم رو بگیر» (فقط نسبت‌ها: «عکس رو بگیر» تماس نیست)
        Regex("(?:^| )(\\S+?)(?:و| رو| را| و) بگیر(?:ش)?(?= |$)").find(s)?.let { m ->
            val who = m.groupValues[1]
            if (Relation.of(who) != null) {
                s = s.replaceRange(m.range, (if (m.range.first > 0) " " else "") + "به $who زنگ بزن"); pats.add("rel-get")
            }
        }
        // «مامانو/مامانمو زنگ بزن»: «و»ی مفعولی گفتاری
        s = s.split(' ').joinToString(" ") { t ->
            if (t.length > 2 && (t.endsWith("و")) && Relation.of(t.dropLast(1)) != null) { pats.add("obj-o"); t.dropLast(1) + " رو" } else t
        }
        // ساعت بی «ساعت» در اول جمله: «هفت و نیم به مامانم …»، «۷:۳۰ به …»، «هشت شب با …»
        Regex("^((?:[0-9]{1,2}|${hourWords})(?: و (?:نیم|ربع|[0-9]{1,2} دقیقه))?(?: (?:صبح|ظهر|بعدازظهر|عصر|غروب|شب))?|[0-9]{1,2}:[0-9]{2}) (به|با) ").find(s)?.let { m ->
            if (!s.startsWith("ساعت")) { s = "ساعت $s"; pats.add("bare-clock") }
        }
        return Norm(s.replace(Regex("\\s+"), " ").trim(), pats.distinct(), simX?.second)
    }

    private val hourWords = listOf("یک", "یه", "دو", "سه", "چهار", "چار", "پنج", "شش", "شیش", "هفت", "هشت", "نه", "ده", "یازده", "دوازده").joinToString("|")

    /** متن کاربر (حتی گفتاری) فعل تماس دارد؟ برای لاگ [schedule] و دروازه‌ی ابزارهای تماس مدل */
    fun mentionsCall(raw: String): Boolean = CallGuard.explicitCommand(raw) || CallGuard.explicitCommand(normalize(raw).text)
}

/**
 * ۲.۲۸.۱: مخاطب نسبی («مادرم»، «مامانم»، «بابام»، «داداشم») → اسم‌هایی که معمولاً در مخاطب‌ها ذخیره می‌شوند (منطق خالص).
 * نوع نسبت با ContactsContract.CommonDataKinds.Relation هم جست‌وجو می‌شود (CommActions).
 */
object Relation {
    enum class Kind(val relationType: Int, val fa: String) { MOTHER(6, "مادر"), FATHER(5, "پدر"), BROTHER(2, "برادر"), SISTER(13, "خواهر"), SPOUSE(14, "همسر") }

    private val names: Map<Kind, List<String>> = mapOf(
        Kind.MOTHER to listOf("مامان", "مادر", "مامانی", "مادرجون", "مامان جون", "مادر جون", "ماما", "ننه", "مامی", "mom", "mother", "mommy", "mama", "maman", "madar", "mum"),
        Kind.FATHER to listOf("بابا", "پدر", "بابایی", "پدرجون", "بابا جون", "پدر جون", "بابی", "dad", "father", "daddy", "papa", "baba", "pedar"),
        Kind.BROTHER to listOf("داداش", "برادر", "داداشی", "brother", "bro", "dadash"),
        Kind.SISTER to listOf("خواهر", "آبجی", "ابجی", "خواهری", "آجی", "اجی", "sister", "sis", "abji"),
        Kind.SPOUSE to listOf("همسر", "همسرم", "عشقم", "wife", "husband")
    )
    private val possessive = listOf("م", "ام", "مون", "ی")

    fun allWords(): Set<String> = names.values.flatten().map { FaText.norm(it) }.toSet()

    /** «مادرم» / «مامانم» / «مامان» / «مادر من» → MOTHER؛ «مامان بزرگ» نه */
    fun of(whoRaw: String): Kind? {
        val w = FaText.norm(whoRaw).removeSuffix(" من").removeSuffix(" رو").removeSuffix(" را").trim()
        if (w.contains("بزرگ")) return null
        for ((k, list) in names) for (n in list) {
            val nn = FaText.norm(n)
            if (w == nn || w.lowercase() == nn) return k
            if (possessive.any { w == nn + it }) return k
            // «مامانمو» (STT) پیش از CallNorm
            if (w == nn + "مو" || w == nn + "و") return k
        }
        return null
    }

    /** اسم‌هایی که برای این نسبت در مخاطب‌ها جست‌وجو می‌شوند (ترتیب: رایج‌تر اول) */
    fun aliases(k: Kind): List<String> = names.getValue(k).filter { it != "همسرم" && it != "عشقم" } + (if (k == Kind.SPOUSE) listOf("عشقم", "خانمم", "آقامون") else emptyList())

    /** اسم مخاطب با این نسبت جور است؟ (کل واژه، نه «مامان بزرگ»/«مادربزرگ») */
    fun contactMatches(contactName: String, k: Kind): Boolean {
        val c = FaText.norm(contactName).lowercase()
        if (c.contains("بزرگ") || c.contains("grand")) return false
        val words = c.split(' ', '-', '_', '.').filter { it.isNotBlank() }
        val joined = c.replace(" ", "")
        return aliases(k).any { a -> val an = FaText.norm(a).lowercase(); words.any { it == an || possessive.any { p -> it == an + p } } || joined == an.replace(" ", "") }
    }
}

/**
 * ۲.۲۸.۱: انتخاب سیم‌کارت (منطق خالص). گوشی دوسیم با «هر بار بپرس»: تماس زمان‌بندی‌شده بی‌انتخاب سیم خودکار زده نمی‌شد
 * (لاگ ۱۹:۲۳: «سیم‌کارت پیش‌فرض تنظیم نیست؛ آن موقع فقط خبرت می‌کنم» و جواب «سیم‌کارت دو» فهمیده نشد).
 */
object SimChoice {
    /** سیم فعال روی گوشی (از SubscriptionManager/TelecomManager) */
    data class Sim(val slot: Int, val subId: Int, val carrier: String, val accountComponent: String, val accountId: String) {
        /** «سیم ۲ (ایرانسل)» */
        fun label(): String = "سیم ${FaDigits.toFa(slot)}" + (if (carrier.isNotBlank()) " ($carrier)" else "")
    }

    sealed class Ref {
        data class Slot(val n: Int) : Ref()
        data class Carrier(val name: String) : Ref()
        /** «آره همون» / «همون» به پیشنهاد سؤال */
        object Suggested : Ref()
    }

    val KNOWN_CARRIERS = listOf("ایرانسل", "همراه اول", "همراه", "رایتل", "شاتل", "irancell", "mtn", "mci", "hamrah", "rightel", "ir-mci", "ir-tci")
    private val carrierAlias = mapOf("irancell" to "ایرانسل", "mtn" to "ایرانسل", "mtn irancell" to "ایرانسل", "mci" to "همراه اول", "ir-mci" to "همراه اول",
        "hamrah" to "همراه اول", "hamrah-e aval" to "همراه اول", "همراه" to "همراه اول", "rightel" to "رایتل")

    fun canonCarrier(c: String): String { val n = FaText.norm(c).lowercase(); return carrierAlias[n] ?: carrierAlias.entries.firstOrNull { n.contains(it.key) }?.value ?: n }

    private val ordinal = mapOf("یک" to 1, "یکم" to 1, "اول" to 1, "اولی" to 1, "اولیه" to 1, "1" to 1, "دو" to 2, "دوم" to 2, "دومی" to 2, "دومیه" to 2, "2" to 2)
    private val simWord = "(?:سیم کارت|سیم|خط|اسلات|sim)"

    /** «… با سیم کارت دو» داخل درخواست → (متن بدون آن، انتخاب) */
    fun extract(text: String, carriers: List<String> = KNOWN_CARRIERS): Pair<String, Ref>? {
        val t = " $text "
        Regex("\\s(?:با|از|رو|روی)?\\s?$simWord\\s?(?:ی\\s)?(یک|یکم|اول|اولی|1|دو|دوم|دومی|2)(?:م)?\\s").find(t)?.let { m ->
            val n = ordinal[m.groupValues[1]] ?: return null
            return t.replaceRange(m.range, " ").trim().replace(Regex("\\s+"), " ") to Ref.Slot(n)
        }
        for (c in (carriers + KNOWN_CARRIERS).distinct().sortedByDescending { it.length }) {
            val cn = FaText.norm(c).lowercase()
            if (cn.length < 3) continue
            Regex("\\s(?:با|از)\\s(?:خط |سیم |سیم کارت )?" + Regex.escape(cn) + "(?:ه)?\\s").find(t.lowercase())?.let { m ->
                return (t.substring(0, m.range.first) + " " + t.substring(m.range.last + 1)).trim().replace(Regex("\\s+"), " ") to Ref.Carrier(canonCarrier(c))
            }
        }
        return null
    }

    /**
     * جواب کوتاه به «با کدوم سیم‌کارت؟»: «سیم‌کارت دو»، «سیم ۲»، «دومی»، «دو»، «۲»، «با خط دوم بگیر»، «ایرانسل»، «همون ایرانسله»، «آره همون».
     * null یعنی جواب سیم نبود (دستور تازه یا نامفهوم).
     */
    fun parseAnswer(raw: String, carriers: List<String> = emptyList()): Ref? {
        val t = FaDigits.toLatin(FaText.norm(raw)).lowercase().replace(Regex("[؟?!،,.؛]"), " ").replace("سیمکارت", "سیم کارت").replace(Regex("\\s+"), " ").trim()
        val words = t.split(' ').filter { it.isNotBlank() }
        val fill = setOf("با", "از", "همون", "همین", "آره", "اره", "بله", "اون", "بگیر", "بگیرش", "بزن", "زنگ", "لطفا", "ی", "رو", "اونی", "که", "باشه", "خب", "دیگه", "سیم", "کارت", "خط", "اسلات", "sim", "شماره", "بابا", "یه", "برو")
        // ساعت یا مخاطب نیست: فقط واژه‌های سیم
        for (w in words) {
            val core = w.removeSuffix("ه").let { if (it in ordinal || it in KNOWN_CARRIERS) it else w }
            ordinal[w]?.let { n -> if (words.all { it in fill || it in ordinal || it == w }) return Ref.Slot(n) }
            ordinal[core]?.let { n -> if (words.all { it in fill || it in ordinal || it == w }) return Ref.Slot(n) }
        }
        // اپراتور: «ایرانسل»، «همون ایرانسله»، «با همراه اول»
        for (c in KNOWN_CARRIERS.sortedByDescending { it.length }) {
            val cn = c.lowercase()
            val stripped = words.filter { it !in fill }.joinToString(" ").removeSuffix("ه").removeSuffix(" ه")
            if (stripped == cn || stripped == cn + "ه" || stripped.removeSuffix("ه") == cn) return Ref.Carrier(canonCarrier(c))
        }
        // اپراتورهای دیگر (اسم از SubscriptionManager): متن کوتاه باقی‌مانده
        val rest = words.filter { it !in fill }
        if (rest.isEmpty() && words.any { it == "همون" || it == "همین" || it == "آره" || it == "اره" || it == "بله" }) return Ref.Suggested
        // اسم اپراتورِ خودِ گوشی (SubscriptionManager)، مثلاً «شاتل موبایل»
        val joined = rest.joinToString(" ")
        for (c in carriers.filter { it.isNotBlank() }) {
            val cn = FaText.norm(c).lowercase()
            if (joined.isNotBlank() && (joined == cn || joined.removeSuffix("ه") == cn || (cn.length >= 3 && joined.contains(cn)) || (joined.length >= 3 && cn.contains(joined)))) return Ref.Carrier(c)
        }
        return null
    }

    /** انتخاب → سیم واقعی (اسم اپراتور با اسم SubscriptionManager جور می‌شود) */
    fun resolve(ref: Ref, sims: List<Sim>, suggested: Sim? = null): Sim? = when (ref) {
        is Ref.Slot -> sims.firstOrNull { it.slot == ref.n }
        is Ref.Carrier -> {
            val want = canonCarrier(ref.name)
            sims.filter { s -> canonCarrier(s.carrier) == want || FaText.norm(s.carrier).lowercase().contains(want) || want.contains(FaText.norm(s.carrier).lowercase().ifBlank { "\u0000" }) }
                .singleOrNull()
        }
        Ref.Suggested -> suggested
    }

    fun question(sims: List<Sim>, suggested: Sim?): Pair<String, String> {
        val list = sims.joinToString("، ") { it.label() }
        return if (suggested != null) "با ${suggested.label()}؟ (سیم‌ها: $list)" to "با ${spoken(suggested)}؟"
        else "با کدوم سیم‌کارت؟ $list" to "با کُدوم سیم‌کارت؟ " + sims.joinToString(" یا ") { spoken(it) }
    }

    private fun spoken(s: Sim) = "سیمِ ${LocalFacts.words(s.slot)}" + (if (s.carrier.isNotBlank()) "، ${s.carrier}" else "")

    /** ذخیره‌ی «سیم پیش‌فرض ولورا برای تماس»: component|id|slot */
    fun encode(s: Sim) = "${s.accountComponent}|${s.accountId}|${s.slot}|${s.subId}"
    fun decode(v: String?): Triple<String, String, Int>? {
        val p = v?.split('|') ?: return null
        if (p.size < 3 || p[1].isBlank()) return null
        return Triple(p[0], p[1], p[2].toIntOrNull() ?: 0)
    }
    fun findSaved(saved: String?, sims: List<Sim>): Sim? = decode(saved)?.let { (c, id, slot) -> sims.firstOrNull { it.accountId == id && it.accountComponent == c } ?: sims.firstOrNull { it.slot == slot && slot > 0 && it.accountId == id } }
}

/**
 * ۲.۲۸.۱: مدل (به‌ویژه flash-lite) در متن می‌گوید «ساعت ۷ زنگ می‌زنم» یا «دارم زنگ می‌زنم» بی‌آن‌که ابزاری زده باشد.
 * چنین ادعایی بی نتیجه‌ی تأییدشده‌ی place_call/smart_call/schedule_task پذیرفته نمی‌شود (منطق خالص).
 */
object ClaimGuard {
    enum class Kind { CALL, SCHEDULE }
    private val sched = Regex("(زمان ?بندی (کردم|شد|می ?کنم)|یاد(م|ت) (می ?مونه|می ?ندازم)|(ساعت|فردا|امشب|دیگه|بعد).{0,40}(زنگ می ?زنم|تماس می ?گیرم)|سر ?وقت.{0,30}(زنگ|تماس)|گذاشتم.{0,20}(زنگ|تماس))")
    private val call = Regex("(زنگ می ?زنم|زنگ زدم|دارم زنگ|دارم شماره|تماس می ?گیرم|تماس گرفتم|شماره ?گیری (کردم|شد)|باهاش تماس)")

    fun claims(text: String): Kind? {
        val t = FaText.norm(text)
        // سؤال یا پیشنهاد ادعا نیست («زنگ بزنم؟»، «می‌خوای زنگ بزنم؟»)
        if (t.trimEnd().endsWith("؟") || t.trimEnd().endsWith("?")) return null
        if (Regex("(نتونستم|نمی ?تونم|نشد|نزدم|نکردم|پیدا نکردم)").containsMatchIn(t)) return null
        return when { sched.containsMatchIn(t) -> Kind.SCHEDULE; call.containsMatchIn(t) -> Kind.CALL; else -> null }
    }

    /** ادعا با نتیجه‌ی واقعی جور است؟ */
    fun unbacked(text: String, dialed: Boolean, scheduled: Boolean): Kind? = when (claims(text)) {
        Kind.CALL -> if (dialed || scheduled) null else Kind.CALL
        Kind.SCHEDULE -> if (scheduled) null else Kind.SCHEDULE
        null -> null
    }
}
