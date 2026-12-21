package ir.dastyar.agent

/**
 * ۲.۲۸.۱: پیدا کردن مخاطب با اسم گفتاری (منطق خالص، با تست). کاربر نباید «اسم دقیق ذخیره‌شده» را بگوید:
 *  - یکسان‌سازی فارسی (ی/ي، ک/ك، نیم‌فاصله، اعراب)، پسوندهای ملکی/گفتاری (ـم/ـت/ـش/ـمون/ـو/ـمو) و «جان/جون/ی»؛
 *  - اسم نمایشی، اسم مستعار (nickname) و شکل لاتین/آوایی (Maman/Mom/Mother)؛
 *  - نسبت‌ها ([Relation]: «مامانم» ⇒ «مامان جون»، «Mom»، یا فیلد Relation روی مخاطب خودِ کاربر)؛
 *  - فاصله‌ی ویرایشی برای غلط STT («مریمم» ⇒ «مریم»، «علیرضا» ⇔ «علی رضا»)؛
 *  - نام مستعارِ یادگرفته (بعد از یک بار انتخاب کاربر: «مامانم» ⇒ همان LOOKUP_KEY) — [ContactAliases].
 * خروجی رتبه‌بندی‌شده؛ فقط یک «تطبیق قوی» بی‌سؤال انتخاب می‌شود، وگرنه حداکثر ۳ نامزد پرسیده می‌شود.
 */
object ContactMatch {
    data class Contact(val name: String, val lookupKey: String, val nickname: String = "", val relationOf: Set<Relation.Kind> = emptySet())
    data class Scored(val c: Contact, val score: Double, val why: String)

    enum class Kind { STRONG, CANDIDATES, NONE }
    data class Result(val kind: Kind, val ranked: List<Scored>) {
        val best get() = ranked.firstOrNull()
        /** برای لاگ: فقط نوع تطبیق و تعداد، نه اسم */
        fun describe() = "match=${kind.name.lowercase()} n=${ranked.size}${best?.let { " top=${it.why}:${"%.2f".format(java.util.Locale.US, it.score)}" } ?: ""}"
    }

    const val STRONG = 0.85
    const val WEAK = 0.55
    const val GAP = 0.12
    /** ۲.۳۲.۱۱: امتیاز هم‌صدایی (زیر STRONG ⇒ همیشه با یک سؤال تأیید) */
    const val PHONETIC = 0.70

    private val honor = setOf("جان", "جون", "جونم", "جانم", "جونی", "عزیز", "عزیزم", "خانم", "خانوم", "آقا", "اقا")
    private val suffixes = listOf("مون", "مو", "تو", "شو", "م", "ت", "ش", "و", "ی")

    /** شکل پایه‌ی یک اسم: حروف یکسان، بی اعراب، بی نیم‌فاصله، کوچک */
    // ۲.۳۲.۱۲ §35: regexها یک بار ساخته می‌شوند (قبلاً هر فراخوانی base دو Regex تازه می‌ساخت؛ resolve با ۸۱۷ مخاطب ۲٫۷–۴٫۶ ثانیه)
    private val nonWord = Regex("[^\\p{L}\\p{N} ]")
    private val spaces = Regex("\\s+")
    fun base(s: String): String = digits(FaText.norm(s)).lowercase().replace('آ', 'ا').replace('ة', 'ه').replace(nonWord, " ").replace(spaces, " ").trim()

    /** ارقام فارسی/عربی → لاتین («علی ۲» = «علی 2») */
    fun digits(s: String): String = buildString(s.length) { for (ch in s) append(when (ch) { in '۰'..'۹' -> '0' + (ch - '۰'); in '٠'..'٩' -> '0' + (ch - '٠'); else -> ch }) }

    /** کلمه‌های اسم بی احترام‌واژه‌ها («مامان جون» ⇒ «مامان») */
    private fun core(s: String): List<String> = base(s).split(' ').filter { it.isNotBlank() && it !in honor }

    /** شکل‌های ممکنِ پرسش: خودش، بی «جون»، بی پسوند ملکی/گفتاری (فقط وقتی دست‌کم ۲ حرف بماند) */
    fun queryVariants(q: String): List<String> {
        val words = core(q).ifEmpty { base(q).split(' ').filter { it.isNotBlank() } }
        val out = LinkedHashSet<String>()
        out.add(words.joinToString(" "))
        if (words.isNotEmpty()) {
            val last = words.last()
            for (suf in suffixes) if (last.length - suf.length >= 2 && last.endsWith(suf)) out.add((words.dropLast(1) + last.removeSuffix(suf)).joinToString(" "))
        }
        return out.filter { it.isNotBlank() }
    }

    fun lev(a: String, b: String): Int {
        if (a == b) return 0
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) { val tmp = d[j]; d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1); prev = tmp }
        }
        return d[b.length]
    }

    private fun sim(a: String, b: String): Double { val m = maxOf(a.length, b.length); return if (m == 0) 0.0 else 1.0 - lev(a, b).toDouble() / m }

    /** امتیاز یک اسم (نمایشی یا مستعار) برابر یک شکل پرسش */
    private fun nameScore(name: String, qv: String): Pair<Double, String> {
        val n = core(name).joinToString(" "); val nj = n.replace(" ", ""); val qj = qv.replace(" ", "")
        if (n.isEmpty() || qv.isEmpty()) return 0.0 to ""
        if (n == qv || nj == qj) return 1.0 to "exact"
        val nw = n.split(' '); val qw = qv.split(' ')
        if (qw.all { w -> nw.any { it == w } }) return 0.9 to "words"
        if (qw.size == 1 && nw.any { it.startsWith(qw[0]) && qw[0].length >= 3 }) return 0.72 to "prefix"
        if (qj.length >= 3 && nj.contains(qj)) return 0.68 to "contains"
        // غلط STT: هر کلمه‌ی پرسش با یک کلمه‌ی اسم (یا کل اسم چسبیده) نزدیک است
        val per = qw.map { w -> (nw.map { sim(it, w) } + sim(nj, w)).maxOrNull() ?: 0.0 }
        val s = minOf(per.average(), sim(nj, qj).coerceAtLeast(per.minOrNull() ?: 0.0))
        val fz = if (s >= 0.75 && qj.length >= 3) (0.55 + (s - 0.75) * 1.2).coerceAtMost(0.84) to "fuzzy" else 0.0 to ""
        // ۲.۳۲.۱۱ §22 (PhoneticName): «زمان» برای «سمانه» (لاگ ۲.۳۲.۱۰ ۲۳:۴۷:۱۷) — هم‌صدا ⇒ نامزد مبهم (هرگز STRONG؛ یک سؤال)
        val ph = if (qw.size == 1 && (PhoneticName.same(qv, nj) || nw.any { PhoneticName.same(it, qv) })) PHONETIC to "phonetic" else 0.0 to ""
        return if (ph.first > fz.first) ph else fz
    }

    fun score(c: Contact, query: String): Scored? {
        var best = 0.0; var why = ""
        val rel = Relation.of(query)
        for (qv in queryVariants(query)) for (nm in listOf(c.name, c.nickname).filter { it.isNotBlank() }) {
            val (s, w) = nameScore(nm, qv)
            if (s > best) { best = s; why = if (nm == c.nickname && nm != c.name) "nick-$w" else w }
        }
        if (rel != null) {
            if (rel in c.relationOf && 0.95 > best) { best = 0.95; why = "relation-field" }
            else if (Relation.contactMatches(c.name, rel) || (c.nickname.isNotBlank() && Relation.contactMatches(c.nickname, rel))) { if (0.9 > best) { best = 0.9; why = "relation-name" } }
            else if (!rel.grand && best >= 0.68 && base(c.name).contains("بزرگ")) { best = minOf(best, 0.6); why = "relation-grand" }
        }
        return if (best >= WEAK) Scored(c, best, why) else null
    }

    /**
     * @param aliasKey LOOKUP_KEY یادگرفته برای همین پرسش ([ContactAliases])
     */
    fun rank(query: String, contacts: List<Contact>, aliasKey: String? = null): Result {
        if (aliasKey != null) contacts.firstOrNull { it.lookupKey == aliasKey }?.let { return Result(Kind.STRONG, listOf(Scored(it, 1.1, "alias"))) }
        val byContact = contacts.groupBy { it.lookupKey.ifBlank { it.name } }.map { (_, cs) -> cs.first() }
        val ranked = byContact.mapNotNull { score(it, query) }.sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.c.name.length })
        if (ranked.isEmpty()) return Result(Kind.NONE, emptyList())
        val top = ranked[0]
        val second = ranked.getOrNull(1)?.score ?: 0.0
        // چند مخاطب با همان اسم دقیق (دو «سارا»): همه نامزدند (سؤال «کدوم سارا؟»)
        val exactSame = ranked.count { it.score >= 1.0 }
        // hark-fixes: یک تطبیق دقیق یکتا («مامان» و مخاطبی دقیقاً «مامان») بر نزدیک‌های «کلمه‌ای/نسبی» می‌چربد؛ قبلاً با فاصله‌ی ۰٫۱
        // («مریم» ⇔ «خاله مریم») باز هم سؤال می‌شد
        // ولی وقتی نفر دوم هم با همان نسبت جور است («مامان جون» و «مامانی» برای «مامانم») باز هم پرسیده می‌شود
        val secondRel = ranked.getOrNull(1)?.why?.let { it == "relation-name" || it == "relation-field" } == true
        val uniqueExact = top.score >= 1.0 && exactSame == 1 && !secondRel && top.why.let { it == "exact" || it == "nick-exact" || it == "alias" }
        return if (uniqueExact || (top.score >= STRONG && exactSame <= 1 && top.score - second >= GAP)) Result(Kind.STRONG, listOf(top))
        else Result(Kind.CANDIDATES, ranked.take(3))
    }
}

/**
 * ۲.۲۸.۱: نام مستعار یادگرفته‌ی مخاطب («مامانم» ⇒ LOOKUP_KEY) در تنظیمات رمزگذاری‌شده؛ در تنظیمات دیدنی/ویرایش/حذف‌شدنی.
 * کلید = شکل پایه‌ی پرسش (بی پسوند)، مقدار = (lookupKey، اسم نمایشی برای فهرست تنظیمات).
 */
object ContactAliases {
    data class Alias(val key: String, val lookupKey: String, val label: String)

    fun keyOf(query: String): String = ContactMatch.queryVariants(query).firstOrNull() ?: ContactMatch.base(query)

    fun decode(json: String?): List<Alias> = try {
        val a = org.json.JSONArray(json ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { Alias(it.optString("k"), it.optString("l"), it.optString("n")) }.filter { it.key.isNotBlank() && it.lookupKey.isNotBlank() }
    } catch (_: Exception) { emptyList() }

    fun encode(list: List<Alias>): String = org.json.JSONArray().apply { list.forEach { put(org.json.JSONObject().put("k", it.key).put("l", it.lookupKey).put("n", it.label)) } }.toString()

    fun find(json: String?, query: String): Alias? {
        val all = decode(json)
        val vs = ContactMatch.queryVariants(query)
        return all.firstOrNull { it.key == keyOf(query) } ?: all.firstOrNull { it.key in vs }
    }

    fun put(json: String?, query: String, lookupKey: String, label: String): String {
        val k = keyOf(query)
        return encode(decode(json).filter { it.key != k } + Alias(k, lookupKey, label))
    }

    fun remove(json: String?, key: String): String = encode(decode(json).filter { it.key != key })

    fun rename(json: String?, key: String, newQuery: String): String {
        val all = decode(json); val a = all.firstOrNull { it.key == key } ?: return encode(all)
        val nk = keyOf(newQuery)
        return encode(all.filter { it.key != key && it.key != nk } + a.copy(key = nk))
    }
}

/**
 * ۲.۲۹.۱: کدام شماره‌ی یک مخاطبِ چندشماره‌ای بی‌سؤال انتخاب شود (منطق خالص، با تست).
 * اول شماره‌ای که کاربر قبلاً برای همین مخاطب انتخاب کرد، بعد شماره‌ی پیش‌فرض اپ مخاطبین (IS_SUPER_PRIMARY)؛ وگرنه null (سؤال).
 */
object PreferredNumber {
    private fun key(number: String) = PhoneUtil.international(number).takeLast(10)

    fun decode(json: String?): Map<String, String> = try {
        val o = org.json.JSONObject(json ?: "{}"); o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }
    } catch (_: Exception) { emptyMap() }

    fun put(json: String?, lookupKey: String, number: String): String {
        val m = decode(json).toMutableMap(); m.remove(lookupKey); m[lookupKey] = key(number)
        // سقف ۲۰۰ مخاطب (قدیمی‌ترها حذف)
        val o = org.json.JSONObject(); m.entries.toList().takeLast(200).forEach { o.put(it.key, it.value) }
        return o.toString()
    }

    fun remove(json: String?, lookupKey: String): String { val o = org.json.JSONObject(); decode(json).filterKeys { it != lookupKey }.forEach { (k, v) -> o.put(k, v) }; return o.toString() }

    fun <T> choose(nums: List<T>, json: String?, lookupKey: (T) -> String, number: (T) -> String, primary: (T) -> Boolean): Pair<T, String>? {
        if (nums.size < 2) return null
        val lk = lookupKey(nums[0])
        if (lk.isBlank() || nums.any { lookupKey(it) != lk }) return null
        decode(json)[lk]?.let { k -> nums.firstOrNull { key(number(it)) == k }?.let { return it to "remembered" } }
        val prim = nums.filter(primary)
        if (prim.size == 1) return prim[0] to "default number"
        return null
    }
}
