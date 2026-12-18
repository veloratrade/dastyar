package ir.dastyar.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * 2.17 — حافظه‌ی ولورا (منطق خالص، بدون وابستگی به اندروید، با تست واحد).
 *
 * ریشه‌ی «مثل ChatGPT نمی‌فهمه، باید چند بار توضیح بدم»: تا 2.16 تنها زمینه‌ای که به مدل می‌رسید
 * ۴ پیام آخرِ «۳ دقیقه‌ی اخیر» بود، هر کدام بریده‌شده به ۲۰۰ حرف، بدون نتیجه‌ی ابزارها. بعد از قطع شدن گفت‌وگو
 * (یا بعد از ۳ دقیقه) مدل هیچ چیز از قبل نمی‌دانست؛ «بهش زنگ بزن» برایش بی‌معنی بود و دوباره می‌پرسید.
 *
 * حالا سه لایه، همه در EncryptedSharedPreferences (AES-256-GCM با کلید Android Keystore):
 *  1. [ConversationHistory]: نوبت‌های اخیر (حرف کاربر، جواب ولورا، ابزارها و نتیجه‌شان) کامل، و خلاصه‌ی یک‌خطیِ نوبت‌های قدیمی‌تر؛
 *     با بودجه‌ی توکن به مدل داده می‌شود. بعد از بسته شدن اپ و ری‌استارت گوشی هم می‌ماند.
 *  2. [ContextState]: آخرین شخص (اسم+شماره)، اپ، آهنگ، مکان، موضوع، آخرین اقدام و کار نیمه‌کاره؛
 *     هر نوبت به‌صورت بلوک «زمینه‌ی فعلی» در دستورالعمل سیستم می‌آید و [Coref] ضمیرها («بهش»، «همونو»، «ادامه بده») را با آن حل می‌کند.
 *  3. [UserFacts]: چیزهای پایداری که کاربر گفته (اسم و نسبت آدم‌ها، ترجیح‌ها)؛ در تنظیمات «حافظه ولورا» دیده و پاک می‌شود.
 * هیچ صدایی (نه صدای کاربر، نه صدای تماس) ذخیره نمی‌شود؛ فقط متن.
 */
object MemText {
    fun norm(s: String): String = VoiceText.normFa(s)

    /** تخمین ساده‌ی توکن برای متن فارسی/انگلیسی (حدود ۳ نویسه در هر توکن؛ محافظه‌کارانه). */
    fun tokens(s: String): Int = (s.length + 2) / 3

    fun short(s: String, n: Int): String {
        val t = s.replace(Regex("\\s+"), " ").trim()
        return if (t.length <= n) t else t.take(n - 1).trimEnd() + "…"
    }

    /** «۵ دقیقه پیش» با رقم لاتین (مدل هر دو را می‌فهمد). */
    fun age(now: Long, ts: Long): String {
        val s = ((now - ts) / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "همین الان"
            s < 3600 -> "${s / 60} دقیقه پیش"
            s < 86_400 -> "${s / 3600} ساعت پیش"
            else -> "${s / 86_400} روز پیش"
        }
    }

    /** شماره‌ی تلفن داخل یک متن (نتیجه‌ی ابزار تماس/پیام). */
    fun findNumber(s: String): String? =
        Regex("\\+?[0-9۰-۹][0-9۰-۹ \\-]{6,16}[0-9۰-۹]").find(s)?.value?.let { PhoneUtil.asciiDigits(it).replace(" ", "").replace("-", "") }
}

/** خلاصه‌ی یک فراخوانی ابزار در یک نوبت. */
data class ToolNote(val name: String, val args: String, val result: String) {
    fun render() = "$name(${args}) → $result"
    fun toJson(): JSONObject = JSONObject().put("n", name).put("a", args).put("r", result)
    companion object {
        fun fromJson(o: JSONObject) = ToolNote(o.optString("n"), o.optString("a"), o.optString("r"))
    }
}

/** یک نوبت گفت‌وگو. interrupted یعنی کار وسطش قطع شد (گفت‌وگو بسته شد، اپ کشته شد…). */
data class MemTurn(val ts: Long, val user: String, val assistant: String, val tools: List<ToolNote> = emptyList(), val interrupted: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("ts", ts).put("u", user).put("a", assistant).put("i", interrupted)
        .put("t", JSONArray().apply { tools.forEach { put(it.toJson()) } })

    /** خلاصه‌ی یک‌خطی برای نوبت‌های قدیمی */
    fun line(): String {
        val tl = tools.map { it.name }.filter { it != "say" && it != "finish" && it != "ask_user" }.distinct()
        return "کاربر: «${MemText.short(user, 90)}»" + (if (tl.isNotEmpty()) " [${tl.joinToString("، ")}]" else "") +
            " ← ولورا: «${MemText.short(assistant, 90)}»" + if (interrupted) " (نیمه‌کاره قطع شد)" else ""
    }

    companion object {
        fun fromJson(o: JSONObject): MemTurn {
            val ta = o.optJSONArray("t") ?: JSONArray()
            return MemTurn(o.optLong("ts"), o.optString("u"), o.optString("a"),
                (0 until ta.length()).map { ToolNote.fromJson(ta.getJSONObject(it)) }, o.optBoolean("i"))
        }
    }
}

/**
 * تاریخچه‌ی گفت‌وگو: [verbatimMax] نوبت آخر کامل نگه داشته می‌شوند؛ قدیمی‌ترها به یک خط خلاصه تبدیل می‌شوند
 * (حداکثر [summaryMax] خط؛ قدیمی‌ترین خط‌ها می‌افتند). خروجی [build] هرگز از بودجه‌ی توکن بیشتر نمی‌شود.
 */
class ConversationHistory(private val verbatimMax: Int = 16, private val summaryMax: Int = 40) {
    val turns = mutableListOf<MemTurn>()
    /** (زمان، خط خلاصه) */
    val summary = mutableListOf<Pair<Long, String>>()

    fun add(t: MemTurn) {
        turns.add(t)
        while (turns.size > verbatimMax) {
            val old = turns.removeAt(0)
            summary.add(old.ts to old.line())
        }
        while (summary.size > summaryMax) summary.removeAt(0)
    }

    fun clear() { turns.clear(); summary.clear() }

    val isEmpty get() = turns.isEmpty() && summary.isEmpty()

    private fun renderFull(t: MemTurn, now: Long): String = buildString {
        append("[").append(MemText.age(now, t.ts)).append("]\n")
        append("کاربر: ").append(MemText.short(t.user, 1200)).append('\n')
        t.tools.filter { it.name != "say" }.forEach { append("  ابزار: ").append(it.render()).append('\n') }
        append("ولورا: ").append(MemText.short(t.assistant, 500))
        if (t.interrupted) append(" (این کار نیمه‌کاره قطع شد)")
    }

    /**
     * متن تاریخچه برای مدل در حداکثر [budgetTokens] توکن: نوبت‌های تازه کامل (از آخر به اول)، بعد خلاصه‌ی قدیمی‌ترها.
     * نوبتی که کامل جا نشود به خلاصه‌ی یک‌خطی تبدیل می‌شود؛ خلاصه‌های جانشده از قدیمی‌ترین می‌افتند.
     */
    fun build(now: Long, budgetTokens: Int): String {
        if (isEmpty || budgetTokens <= 0) return ""
        val recent = ArrayDeque<String>()
        var used = 0
        val folded = mutableListOf<Pair<Long, String>>()
        var full = true
        for (t in turns.asReversed()) {
            val r = renderFull(t, now)
            val cost = MemText.tokens(r) + 1
            if (full && used + cost <= budgetTokens * 3 / 4) { recent.addFirst(r); used += cost }
            else { full = false; folded.add(0, t.ts to t.line()) }
        }
        val older = summary + folded
        val sumLines = ArrayDeque<String>()
        for ((ts, l) in older.asReversed()) {
            val s = "- [${MemText.age(now, ts)}] $l"
            val cost = MemText.tokens(s) + 1
            if (used + cost > budgetTokens) break
            sumLines.addFirst(s); used += cost
        }
        return buildString {
            if (sumLines.isNotEmpty()) append("خلاصه‌ی گفت‌وگوهای قبلی‌تر:\n").append(sumLines.joinToString("\n")).append("\n\n")
            if (recent.isNotEmpty()) append("آخرین نوبت‌های گفت‌وگو (کامل، با ابزارها و نتیجه‌شان):\n").append(recent.joinToString("\n\n"))
        }.trim()
    }

    fun toJson(): String = JSONObject()
        .put("turns", JSONArray().apply { turns.forEach { put(it.toJson()) } })
        .put("sum", JSONArray().apply { summary.forEach { put(JSONObject().put("ts", it.first).put("l", it.second)) } })
        .toString()

    companion object {
        fun fromJson(s: String?, verbatimMax: Int = 16, summaryMax: Int = 40): ConversationHistory {
            val h = ConversationHistory(verbatimMax, summaryMax)
            if (s.isNullOrBlank()) return h
            try {
                val o = JSONObject(s)
                val ta = o.optJSONArray("turns") ?: JSONArray()
                for (i in 0 until ta.length()) h.turns.add(MemTurn.fromJson(ta.getJSONObject(i)))
                val sa = o.optJSONArray("sum") ?: JSONArray()
                for (i in 0 until sa.length()) sa.getJSONObject(i).let { h.summary.add(it.optLong("ts") to it.optString("l")) }
            } catch (_: Exception) {}
            return h
        }
    }
}

/** یک موجودیت به‌یادمانده: مقدار، جزئیات (مثلاً شماره) و زمان. */
data class Ent(val value: String, val detail: String = "", val ts: Long) {
    fun toJson(): JSONObject = JSONObject().put("v", value).put("d", detail).put("ts", ts)
    companion object {
        fun fromJson(o: JSONObject?): Ent? = o?.let { if (it.optString("v").isBlank()) null else Ent(it.optString("v"), it.optString("d"), it.optLong("ts")) }
    }
}

/** کار نیمه‌کاره. offered یعنی یک بار پیشنهاد ادامه داده شده (دوباره اصرار نمی‌شود). */
data class Pending(val task: String, val ts: Long, val offered: Boolean = false)

/** زمینه‌ی فعلی: آخرین شخص، اپ، آهنگ، مکان، موضوع، آخرین اقدام و کار نیمه‌کاره. */
class ContextState {
    /** آدم‌هایی که اخیراً درباره‌شان حرف زده شده، تازه‌ترین اول (حداکثر ۴) */
    val people = mutableListOf<Ent>()
    var app: Ent? = null
    var song: Ent? = null
    var place: Ent? = null
    var topic: Ent? = null
    var lastAction: Ent? = null
    var pending: Pending? = null

    val contact: Ent? get() = people.firstOrNull()

    fun notePerson(name: String, number: String?, ts: Long) {
        val n = name.trim().trim('«', '»', '"')
        if (n.isBlank()) return
        val isNum = PhoneUtil.looksLikeNumber(n)
        val key = MemText.norm(n)
        val prev = people.firstOrNull { MemText.norm(it.value) == key || (number != null && it.detail.isNotBlank() && PhoneUtil.sameNumber(it.detail, number)) }
        val detail = number?.takeIf { it.isNotBlank() } ?: prev?.detail ?: (if (isNum) PhoneUtil.clean(n) else "")
        // اگر قبلاً با اسم ثبت شده و حالا فقط شماره آمده، اسم نگه داشته شود
        val value = if (isNum && prev != null && !PhoneUtil.looksLikeNumber(prev.value)) prev.value else n
        if (prev != null) people.remove(prev)
        people.add(0, Ent(value, detail, ts))
        while (people.size > 4) people.removeAt(people.lastIndex)
    }

    fun clear() { people.clear(); app = null; song = null; place = null; topic = null; lastAction = null; pending = null }

    /**
     * بلوک «زمینه‌ی فعلی» برای دستورالعمل سیستم (فشرده). موجودیت‌های قدیمی‌تر از [maxAgeMs] نشان داده نمی‌شوند.
     */
    fun block(now: Long, maxAgeMs: Long = 3 * 86_400_000L): String {
        fun fresh(e: Ent?) = e != null && now - e.ts <= maxAgeMs
        val lines = mutableListOf<String>()
        val ppl = people.filter { fresh(it) }
        if (ppl.isNotEmpty()) lines.add("- آخرین شخصی که درباره‌اش حرف زدیم: «${ppl[0].value}»" +
            (if (ppl[0].detail.isNotBlank()) " (شماره ${ppl[0].detail})" else "") + "، ${MemText.age(now, ppl[0].ts)}")
        if (ppl.size > 1) lines.add("- آدم‌های قبلی‌تر: " + ppl.drop(1).joinToString("، ") { "«${it.value}»" + if (it.detail.isNotBlank()) " (${it.detail})" else "" })
        if (fresh(topic)) lines.add("- موضوع/هدف آخر: ${topic!!.value} (${MemText.age(now, topic!!.ts)})")
        if (fresh(app)) lines.add("- آخرین اپ: ${app!!.value}")
        if (fresh(song)) lines.add("- آخرین آهنگ/پخش: ${song!!.value}")
        if (fresh(place)) lines.add("- آخرین مکان: ${place!!.value}")
        if (fresh(lastAction)) lines.add("- آخرین اقدام: ${lastAction!!.value} (${MemText.age(now, lastAction!!.ts)})")
        pending?.takeIf { now - it.ts <= 6 * 3_600_000L }?.let { lines.add("- کار نیمه‌کاره: ${it.task} (${MemText.age(now, it.ts)})") }
        return if (lines.isEmpty()) "" else "زمینه‌ی فعلی:\n" + lines.joinToString("\n")
    }

    fun toJson(): String = JSONObject()
        .put("people", JSONArray().apply { people.forEach { put(it.toJson()) } })
        .put("app", app?.toJson()).put("song", song?.toJson()).put("place", place?.toJson())
        .put("topic", topic?.toJson()).put("act", lastAction?.toJson())
        .put("pending", pending?.let { JSONObject().put("t", it.task).put("ts", it.ts).put("o", it.offered) })
        .toString()

    companion object {
        fun fromJson(s: String?): ContextState {
            val c = ContextState()
            if (s.isNullOrBlank()) return c
            try {
                val o = JSONObject(s)
                val pa = o.optJSONArray("people") ?: JSONArray()
                for (i in 0 until pa.length()) Ent.fromJson(pa.optJSONObject(i))?.let { c.people.add(it) }
                c.app = Ent.fromJson(o.optJSONObject("app")); c.song = Ent.fromJson(o.optJSONObject("song"))
                c.place = Ent.fromJson(o.optJSONObject("place")); c.topic = Ent.fromJson(o.optJSONObject("topic"))
                c.lastAction = Ent.fromJson(o.optJSONObject("act"))
                o.optJSONObject("pending")?.let { p -> if (p.optString("t").isNotBlank()) c.pending = Pending(p.optString("t"), p.optLong("ts"), p.optBoolean("o")) }
            } catch (_: Exception) {}
            return c
        }
    }
}

/** چیزهای پایداری که کاربر گفته («مامانم اسمش مریمه»، «آهنگ‌ها رو با سامسونگ موزیک پخش کن»). */
class UserFacts(private val max: Int = 60) {
    data class Fact(val text: String, val ts: Long)
    val items = mutableListOf<Fact>()

    enum class AddResult { ADDED, UPDATED, EXISTS, REJECTED_SENSITIVE, REJECTED_EMPTY }

    /** رمز، کد یکبارمصرف، شماره‌ی کارت/حساب هرگز ذخیره نمی‌شود. */
    fun isSensitive(fact: String): Boolean {
        val n = MemText.norm(fact)
        val digits = PhoneUtil.asciiDigits(fact).replace(Regex("[\\s-]"), "")
        if (Regex("[0-9]{13,}").containsMatchIn(digits)) return true   // کارت/شبا/حساب
        val words = listOf("رمز", "پسورد", "password", "پین", "pin", "cvv", "cvv2", "کد یکبار", "یکبارمصرف", "otp", "شبا", "کلمه عبور")
        return words.any { n.contains(it) }
    }

    private fun words(s: String) = MemText.norm(s).split(' ').filter { it.length > 1 }.toSet()

    private fun similar(a: String, b: String): Boolean {
        val na = MemText.norm(a); val nb = MemText.norm(b)
        if (na == nb) return true
        val wa = words(a); val wb = words(b)
        if (wa.isEmpty() || wb.isEmpty()) return false
        val inter = wa.intersect(wb).size.toDouble()
        return inter / minOf(wa.size, wb.size) >= 0.8 && inter / maxOf(wa.size, wb.size) >= 0.6
    }

    fun add(fact: String, ts: Long): AddResult {
        val f = MemText.short(fact.trim(), 200)
        if (f.isBlank()) return AddResult.REJECTED_EMPTY
        if (isSensitive(f)) return AddResult.REJECTED_SENSITIVE
        val same = items.indexOfFirst { MemText.norm(it.text) == MemText.norm(f) }
        if (same >= 0) return AddResult.EXISTS
        val sim = items.indexOfFirst { similar(it.text, f) }
        if (sim >= 0) { items[sim] = Fact(f, ts); return AddResult.UPDATED }
        items.add(Fact(f, ts))
        while (items.size > max) items.removeAt(0)
        return AddResult.ADDED
    }

    /** حذف هر واقعیتی که به [query] مربوط است (شامل کلمه/عبارت). خروجی: موارد حذف‌شده. */
    fun forget(query: String): List<Fact> {
        val q = MemText.norm(query)
        if (q.isBlank()) return emptyList()
        val qw = words(query)
        val gone = items.filter { f ->
            val n = MemText.norm(f.text)
            n.contains(q) || q.contains(n) || (qw.isNotEmpty() && qw.intersect(words(f.text)).size.toDouble() / qw.size >= 0.6)
        }
        items.removeAll(gone)
        return gone
    }

    fun removeAt(i: Int) { if (i in items.indices) items.removeAt(i) }
    fun clear() = items.clear()

    fun block(budgetTokens: Int): String {
        if (items.isEmpty()) return ""
        val out = ArrayDeque<String>()
        var used = 0
        for (f in items.asReversed()) {
            val l = "- ${f.text}"
            if (used + MemText.tokens(l) > budgetTokens) break
            out.addFirst(l); used += MemText.tokens(l)
        }
        return "چیزهایی که کاربر خودش گفته (حافظه‌ی بلندمدت):\n" + out.joinToString("\n")
    }

    fun toJson(): String = JSONArray().apply { items.forEach { put(JSONObject().put("t", it.text).put("ts", it.ts)) } }.toString()

    companion object {
        fun fromJson(s: String?, max: Int = 60): UserFacts {
            val u = UserFacts(max)
            if (s.isNullOrBlank()) return u
            try {
                val a = JSONArray(s)
                for (i in 0 until a.length()) a.getJSONObject(i).let { if (it.optString("t").isNotBlank()) u.items.add(Fact(it.optString("t"), it.optLong("ts"))) }
            } catch (_: Exception) {}
            return u
        }
    }
}

/**
 * حل ضمیر و حذف فارسی («بهش زنگ بزن»، «پیامشو بخون»، «همونو بذار»، «دوباره»، «ادامه بده») با [ContextState].
 * خروجی یک یادداشت کوتاه برای مدل است؛ اگر مرجع معلوم نیست، ambiguous=true و یک سؤال کوتاه پیشنهاد می‌شود.
 */
object Coref {
    enum class Kind { PERSON, THING, REPEAT, CONTINUE }
    data class Resolution(val kinds: Set<Kind>, val hint: String, val ambiguous: Boolean, val question: String?, val person: Ent? = null)

    private val personCues = setOf(
        "بهش", "بش", "باهاش", "براش", "واسش", "ازش", "پیشش", "بهشون", "باهاشون", "براشون", "واسشون", "ازشون",
        "شمارش", "شمارشو", "شمارهش", "شمارهشو", "شمارهاش", "شمارهاشو", "پیامش", "پیامشو", "پیامهاش", "پیامهاشو", "پیاماش", "پیاماشو",
        "اسمش", "اسمشو", "زنگش", "صداش", "خودش", "خودشو", "خونش", "خونهش", "حالشو", "حالش", "جوابشو", "جوابش", "اون یارو", "طرف")
    private val thingCues = setOf("اونو", "همون", "همونو", "همینو", "همونه", "همون قبلی", "قبلیه", "قبلیرو", "همون اهنگ", "همون آهنگ")
    private val repeatCues = setOf("دوباره", "دوبار", "یه بار دیگه", "یکبار دیگه", "یک بار دیگه", "باز هم", "بازم", "مجدد", "تکرار کن", "تکرارش کن")
    private val continueCues = setOf("ادامه بده", "ادامه", "ادامش بده", "ادامشو", "ادامه شو", "ادامهش", "بقیش", "بقیشو", "بقیه ش", "ادامه کار", "کارو ادامه بده", "ادامه بدیم")

    private fun has(n: String, words: List<String>, cue: String): Boolean =
        if (cue.contains(' ')) (" $n ").contains(" $cue ") else cue in words

    fun detect(text: String): Set<Kind> {
        val n = MemText.norm(text)
        val w = n.split(' ')
        val out = mutableSetOf<Kind>()
        if (personCues.any { has(n, w, it) }) out.add(Kind.PERSON)
        if (thingCues.any { has(n, w, it) }) out.add(Kind.THING)
        if (repeatCues.any { has(n, w, it) }) out.add(Kind.REPEAT)
        if (continueCues.any { has(n, w, it) }) out.add(Kind.CONTINUE)
        return out
    }

    /** null یعنی جمله ضمیر/ارجاعی ندارد. */
    fun resolve(text: String, ctx: ContextState, now: Long, maxAgeMs: Long = 3 * 86_400_000L): Resolution? {
        val kinds = detect(text)
        if (kinds.isEmpty()) return null
        val notes = mutableListOf<String>()
        var ambiguous = false
        var question: String? = null
        var person: Ent? = null
        val ppl = ctx.people.filter { now - it.ts <= maxAgeMs }
        if (Kind.PERSON in kinds) {
            if (ppl.isEmpty()) {
                ambiguous = true; question = "منظورت کیه؟"
                notes.add("ضمیر شخص («بهش/باهاش/پیامشو…») هست ولی در حافظه کسی نیست؛ حدس نزن و فقط کوتاه بپرس: «منظورت کیه؟»")
            } else {
                person = ppl[0]
                // دو نفر تقریباً هم‌زمان (در یک نوبت) مطرح شده‌اند: مبهم
                val rival = ppl.getOrNull(1)?.takeIf { kotlin.math.abs(it.ts - ppl[0].ts) < 20_000 && MemText.norm(it.value) != MemText.norm(ppl[0].value) }
                if (rival != null) {
                    ambiguous = true; question = "منظورت ${ppl[0].value}ـه یا ${rival.value}؟"
                    notes.add("ضمیر شخص می‌تواند «${ppl[0].value}» یا «${rival.value}» باشد؛ با یک سؤال کوتاه بپرس: «$question»")
                } else notes.add("«بهش/باهاش/…» یعنی «${ppl[0].value}»" + (if (ppl[0].detail.isNotBlank()) " (شماره ${ppl[0].detail})" else "") +
                    " — آخرین کسی که درباره‌اش حرف زدیم (${MemText.age(now, ppl[0].ts)}). همین را در ابزار بگذار؛ دوباره نپرس که منظورش کیست.")
            }
        }
        if (Kind.THING in kinds) {
            val cands = listOfNotNull(ctx.song?.let { "آهنگ «${it.value}»" }, ctx.app?.let { "اپ «${it.value}»" },
                ctx.topic?.let { "موضوع «${it.value}»" }, ctx.place?.let { "مکان «${it.value}»" }, if (Kind.PERSON !in kinds) ppl.firstOrNull()?.let { "شخص «${it.value}»" } else null)
            if (cands.isEmpty()) notes.add("«اونو/همون» به چیزی اشاره دارد ولی در حافظه چیزی نیست؛ اگر از جمله معلوم نیست، کوتاه بپرس منظورش چیست.")
            else notes.add("«اونو/همون» به احتمال زیاد به یکی از این‌ها برمی‌گردد (اولی محتمل‌تر بر اساس فعل جمله): ${cands.joinToString("، ")}.")
        }
        if (Kind.REPEAT in kinds) {
            val la = ctx.lastAction?.takeIf { now - it.ts <= maxAgeMs }
            if (la != null) notes.add("«دوباره» یعنی تکرار آخرین اقدام: ${la.value} (${MemText.age(now, la.ts)})، مگر جمله چیز دیگری بگوید.")
            else notes.add("«دوباره» گفته شده ولی اقدام قبلی در حافظه نیست؛ از تاریخچه بفهم یا کوتاه بپرس.")
        }
        if (Kind.CONTINUE in kinds) {
            val p = ctx.pending?.takeIf { now - it.ts <= 6 * 3_600_000L }
            if (p != null) notes.add("«ادامه بده» یعنی ادامه‌ی کار نیمه‌کاره: ${p.task} (${MemText.age(now, p.ts)}). همان را از جایی که مانده ادامه بده.")
            else {
                val la = ctx.lastAction ?: ctx.topic
                if (la != null) notes.add("«ادامه بده»: کار نیمه‌کاره‌ای ثبت نشده؛ احتمالاً منظور ادامه‌ی «${la.value}» است.")
                else { ambiguous = true; question = question ?: "ادامه‌ی چی؟"; notes.add("«ادامه بده» ولی کار قبلی‌ای در حافظه نیست؛ کوتاه بپرس «ادامه‌ی چی؟»") }
            }
        }
        val hint = "یادداشت حافظه برای فهم همین جمله: " + notes.joinToString(" ")
        return Resolution(kinds, hint, ambiguous, question, person)
    }
}

/** ادامه‌ی کار نیمه‌کاره بعد از قطع شدن گفت‌وگو. */
object Continuity {
    const val OFFER_WINDOW_MS = 30 * 60_000L

    /** جمله‌ی پیشنهاد (نمایش، گفتار) یا null اگر کار نیمه‌کاره‌ی تازه‌ای نیست یا قبلاً پیشنهاد شده. */
    fun offer(p: Pending?, now: Long): Pair<String, String>? {
        if (p == null || p.offered || now - p.ts > OFFER_WINDOW_MS || p.task.isBlank()) return null
        val t = MemText.short(p.task, 60)
        return "ادامه‌ی «$t»؟" to "اِدامه‌یِ $t؟"
    }

    enum class Answer { CONTINUE, DROP, OTHER }

    fun answer(text: String): Answer {
        val n = MemText.norm(text)
        if (n.isBlank()) return Answer.OTHER
        if (Coref.detect(text).contains(Coref.Kind.CONTINUE) && VoiceText.yesNoVerdict(text) != "no") return Answer.CONTINUE
        return when (VoiceText.yesNoVerdict(text)) {
            "yes" -> if (n.split(' ').size <= 4) Answer.CONTINUE else Answer.OTHER
            "no" -> if (n.split(' ').size <= 4) Answer.DROP else Answer.OTHER
            else -> Answer.OTHER
        }
    }
}

/** ذخیره‌ی کلید-مقدار (در اپ: EncryptedSharedPreferences؛ در تست: Map). */
interface MemKV {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

/**
 * نقطه‌ی ورود حافظه: بارگذاری/ذخیره، ثبت نوبت‌ها، به‌روزرسانی زمینه از ابزارها، ساخت بلوک حافظه برای مدل.
 * همه‌ی متدها synchronized اند (سرویس و صفحه‌ی تنظیمات هم‌زمان استفاده می‌کنند).
 */
class MemoryStore(private val kv: MemKV, private val clock: () -> Long = { System.currentTimeMillis() }) {
    companion object {
        const val K_HISTORY = "mem_history"
        const val K_CONTEXT = "mem_context"
        const val K_FACTS = "mem_facts"
        const val HISTORY_BUDGET = 1800
        const val FACTS_BUDGET = 450
        /** ابزارهایی که «آخرین اقدام» حساب نمی‌شوند */
        private val notActions = setOf("say", "finish", "ask_user", "read_page", "wait", "remember", "forget", "scroll", "find_file")
    }

    val history: ConversationHistory = ConversationHistory.fromJson(kv.get(K_HISTORY))
    val context: ContextState = ContextState.fromJson(kv.get(K_CONTEXT))
    val facts: UserFacts = UserFacts.fromJson(kv.get(K_FACTS))

    private var curUser: String? = null
    private var curTs = 0L
    private val curTools = mutableListOf<ToolNote>()

    @Synchronized fun save() {
        kv.put(K_HISTORY, history.toJson()); kv.put(K_CONTEXT, context.toJson()); kv.put(K_FACTS, facts.toJson())
    }

    /** شروع یک نوبت تازه (درخواست کاربر). اگر نوبت قبلی بسته نشده بود، به‌عنوان نیمه‌کاره ثبت می‌شود. */
    @Synchronized fun beginTurn(user: String) {
        if (curUser != null) endTurn("(بی‌جواب ماند)", interrupted = true)
        curUser = user.trim(); curTs = clock(); curTools.clear()
    }

    val turnOpen: Boolean @Synchronized get() = curUser != null

    /** نتیجه‌ی یک ابزار: در نوبت ثبت و زمینه به‌روز می‌شود. */
    @Synchronized fun onTool(name: String, args: JSONObject, result: String) {
        val now = clock()
        val a = argSummary(name, args)
        if (name != "say") curTools.add(ToolNote(name, a, MemText.short(result, 220)))
        val failed = result.startsWith("خطا") || result.startsWith("رد") || result.startsWith("NOT_FOUND") || result.startsWith("REJECTED")
        when (name) {
            "place_call", "smart_call", "send_message" -> {
                val who = args.optString("who")
                if (who.isNotBlank() && !result.startsWith("NOT_FOUND")) {
                    // اسم کامل مخاطب از نتیجه (مثلاً «… به علی رضایی، موبایل …») اگر بود
                    context.notePerson(who, MemText.findNumber(result), now)
                }
                if (name == "smart_call") context.topic = Ent("تماس هوشمند با $who: ${MemText.short(args.optString("goal"), 80)}", ts = now)
            }
            "open_app" -> if (!failed) context.app = Ent(args.optString("name"), ts = now)
            "play_media" -> context.song = Ent(args.optString("query"), args.optString("app"), now)
            "open_url" -> {
                val u = args.optString("url")
                if (u.contains("maps") || u.startsWith("geo:") || u.contains("neshan") || u.contains("balad")) context.place = Ent(MemText.short(u, 120), ts = now)
            }
        }
        if (name !in notActions && !failed) context.lastAction = Ent("$name($a)", ts = now)
    }

    /** فیلدهای اختیاری زمینه که مدل در finish/ask_user می‌فرستد (person, topic, place, pending_task). */
    @Synchronized fun onModelContext(args: JSONObject) {
        val now = clock()
        args.optString("person").takeIf { it.isNotBlank() }?.split('،', ',')?.map { it.trim() }?.filter { it.isNotBlank() }?.reversed()?.forEach {
            context.notePerson(it, null, now)
        }
        args.optString("topic").takeIf { it.isNotBlank() }?.let { context.topic = Ent(MemText.short(it, 120), ts = now) }
        args.optString("place").takeIf { it.isNotBlank() }?.let { context.place = Ent(MemText.short(it, 120), ts = now) }
        if (args.has("pending_task")) {
            val p = args.optString("pending_task").trim()
            context.pending = if (p.isBlank()) null else Pending(MemText.short(p, 120), now)
        }
    }

    /**
     * پایان نوبت. interrupted: کار وسطش قطع شد (کار نیمه‌کاره ثبت می‌شود). success=true بدون pending_task صریح کار نیمه‌کاره را پاک می‌کند.
     */
    @Synchronized fun endTurn(assistant: String, interrupted: Boolean = false, success: Boolean = true, askedQuestion: Boolean = false) {
        val u = curUser ?: return
        history.add(MemTurn(curTs, u, assistant, curTools.toList(), interrupted))
        val now = clock()
        when {
            interrupted -> context.pending = Pending(MemText.short(u, 120), now)
            askedQuestion -> context.pending = context.pending?.takeIf { it.ts >= curTs } ?: Pending(MemText.short("$u (منتظر جواب: $assistant)", 140), now)
            success && (context.pending?.ts ?: 0) < curTs -> context.pending = null
        }
        curUser = null; curTools.clear()
        save()
    }

    /** 2.17: جواب آخر وسطش قطع شد (barge-in): فقط بخشی که واقعاً گفته شد در تاریخچه می‌ماند. */
    @Synchronized fun markLastInterrupted(text: String) {
        val last = history.turns.lastOrNull() ?: return
        history.turns[history.turns.lastIndex] = last.copy(assistant = text)
        save()
    }

    @Synchronized fun markOffered() { context.pending = context.pending?.copy(offered = true); save() }
    @Synchronized fun dropPending() { context.pending = null; save() }

    /** متن کامل حافظه برای دستورالعمل سیستم. */
    @Synchronized fun systemBlock(): String {
        val now = clock()
        return listOf(facts.block(FACTS_BUDGET), context.block(now), history.build(now, HISTORY_BUDGET))
            .filter { it.isNotBlank() }.joinToString("\n\n")
    }

    @Synchronized fun resolve(text: String): Coref.Resolution? = Coref.resolve(text, context, clock())

    @Synchronized fun remember(fact: String): UserFacts.AddResult = facts.add(fact, clock()).also { save() }
    @Synchronized fun forget(query: String): List<UserFacts.Fact> {
        val gone = facts.forget(query)
        // اگر درباره‌ی یک شخص بود، از زمینه هم برود
        val q = MemText.norm(query)
        context.people.removeAll { q.isNotBlank() && (MemText.norm(it.value).contains(q) || q.contains(MemText.norm(it.value))) }
        save(); return gone
    }
    @Synchronized fun removeFactAt(i: Int) { facts.removeAt(i); save() }
    @Synchronized fun addFact(text: String): UserFacts.AddResult = remember(text)

    /** «گفت‌وگوی جدید»: تاریخچه و زمینه پاک می‌شود، واقعیت‌های بلندمدت می‌مانند. */
    @Synchronized fun clearConversation() { history.clear(); context.clear(); curUser = null; curTools.clear(); save() }

    /** پاک کردن همه‌ی حافظه (تنظیمات › حافظه ولورا › پاک کردن همه). */
    @Synchronized fun clearAll() { clearConversation(); facts.clear(); save() }

    private fun argSummary(name: String, a: JSONObject): String {
        val keys = when (name) {
            "place_call" -> listOf("who", "choice"); "smart_call" -> listOf("who", "goal"); "send_message" -> listOf("who", "text", "app")
            "open_app" -> listOf("name"); "play_media" -> listOf("query", "app"); "media_control" -> listOf("action")
            "open_url" -> listOf("url"); "type_text" -> listOf("text"); "find_file" -> listOf("query", "extension")
            "share_file" -> listOf("file", "app"); "remember", "forget" -> listOf("fact"); "global_action" -> listOf("action")
            "camera" -> listOf("mode")
            else -> listOf("description")
        }
        return keys.mapNotNull { k -> a.opt(k)?.toString()?.takeIf { it.isNotBlank() && it != "0" }?.let { "$k=${MemText.short(it, 80)}" } }.joinToString(", ")
    }
}

/** اجرای ابزارهای remember / forget (مشترک بین ActionExecutor و تست). */
object MemoryTools {
    private val allWords = setOf("همه", "همه چیز", "همه چی", "همشو", "همه رو", "کل حافظه", "all", "everything")

    fun remember(fact: String, store: MemoryStore = DastyarApp.app.memory, enabled: Boolean = DastyarApp.app.prefs.memoryEnabled): String {
        if (!enabled) return "حافظه‌ی ولورا در تنظیمات خاموش است؛ چیزی ذخیره نشد. به کاربر بگو اگر می‌خواهد از تنظیمات › حافظه ولورا روشنش کند."
        return when (store.remember(fact)) {
            UserFacts.AddResult.ADDED -> "${FinishGate.VERIFIED} در حافظه ذخیره شد: «${MemText.short(fact, 120)}»"
            UserFacts.AddResult.UPDATED -> "${FinishGate.VERIFIED} حافظه به‌روز شد: «${MemText.short(fact, 120)}»"
            UserFacts.AddResult.EXISTS -> "${FinishGate.VERIFIED} این از قبل در حافظه بود."
            UserFacts.AddResult.REJECTED_SENSITIVE -> "رد شد: رمز، کد یا شماره‌ی کارت/حساب در حافظه ذخیره نمی‌شود. به کاربر بگو این را ذخیره نکردی."
            UserFacts.AddResult.REJECTED_EMPTY -> "خطا: متن خالی بود."
        }
    }

    fun forget(fact: String, store: MemoryStore = DastyarApp.app.memory): String {
        val n = MemText.norm(fact)
        if (n in allWords.map { MemText.norm(it) }) { store.clearAll(); return "${FinishGate.VERIFIED} همه‌ی حافظه (گفت‌وگوها، زمینه و چیزهای ذخیره‌شده) پاک شد." }
        val gone = store.forget(fact)
        return if (gone.isEmpty()) "${FinishGate.VERIFIED} چیزی با این مضمون در حافظه‌ی بلندمدت نبود (اگر درباره‌ی یک شخص بود، از زمینه هم پاک شد)."
        else "${FinishGate.VERIFIED} از حافظه پاک شد: " + gone.joinToString("؛ ") { "«${MemText.short(it.text, 80)}»" }
    }
}
