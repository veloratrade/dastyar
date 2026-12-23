package ir.dastyar.agent

/*
 * ۲.۳۲.۱۶ §85–§86 — تاریخچه‌ی گفت‌وگوها مثل ChatGPT و جست‌وجو مثل تلگرام (درخواست صاحب پروژه ۱۳:۴۵–۱۳:۴۸).
 * منطق خالص (تست: ChatHistoryTest). ذخیره فقط محلی و متنی (ChatStore → prefs رمزگذاری‌شده)، محدود؛ هیچ صدایی ذخیره نمی‌شود.
 * حافظه‌ی ولورا همچنان از همه‌ی گفت‌وگوها می‌خواند (ChatArchive.search روی همین بایگانی).
 */

// ───────────────────────────────── §85 chat history

object ChatThreads {
    const val TITLE_CHARS = 40
    const val FALLBACK_TITLE = "گفت‌وگو"

    data class Row(val id: Long, val title: String, val endedAt: Long, val count: Int)

    /** عنوان: نام دلخواه کاربر، وگرنه اولین خط کاربر (کوتاه‌شده)، وگرنه اولین پیام */
    fun title(t: ChatArchive.Thread): String {
        if (t.title.isNotBlank()) return t.title.trim()
        val src = t.msgs.firstOrNull { it.role == "user" && it.text.isNotBlank() } ?: t.msgs.firstOrNull { it.text.isNotBlank() } ?: return FALLBACK_TITLE
        val line = src.text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return FALLBACK_TITLE
        val one = line.replace(Regex("\\s+"), " ")
        return if (one.length <= TITLE_CHARS) one else one.take(TITLE_CHARS).trimEnd() + "…"
    }

    /** فهرست کشو: تازه‌ترین اول */
    fun list(threads: List<ChatArchive.Thread>): List<Row> =
        threads.sortedByDescending { it.endedAt }.map { Row(it.id, title(it), it.endedAt, it.msgs.size) }

    data class Opened(val archive: List<ChatArchive.Thread>, val current: List<ChatArchive.Msg>, val currentId: Long, val currentTitle: String)

    /**
     * باز کردن گفت‌وگوی [id]: گفت‌وگوی فعلی (اگر خالی نیست) بایگانی می‌شود و [id] از بایگانی بیرون می‌آید و رشته‌ی جاری می‌شود (خواندن و ادامه).
     * null اگر چنین گفت‌وگویی نیست.
     */
    fun open(threads: List<ChatArchive.Thread>, current: List<ChatArchive.Msg>, currentId: Long, currentTitle: String, id: Long, now: Long): Opened? {
        val target = threads.firstOrNull { it.id == id } ?: return null
        val rest = threads.filter { it.id != id }
        val archived = ChatArchive.archive(rest, current, now, currentId, currentTitle)
        return Opened(archived, target.msgs, target.id, target.title)
    }

    fun rename(threads: List<ChatArchive.Thread>, id: Long, title: String): List<ChatArchive.Thread> {
        val t = title.replace(Regex("\\s+"), " ").trim().take(60)
        return threads.map { if (it.id == id) it.copy(title = t) else it }
    }

    fun delete(threads: List<ChatArchive.Thread>, id: Long): List<ChatArchive.Thread> = threads.filter { it.id != id }

    /**
     * تاریخ کوتاه فارسی برای ردیف (امروز: ساعت؛ دیروز؛ امسال: «۳۰ آذر»؛ سال‌های قبل: «۳۰ آذر ۱۴۰۴»).
     * ۲.۳۲.۱۶ §89: فاصله‌ی روزها با روزِ محلی (نه سال×۴۰۰+روزِ سال که سر سال «دیروز» را گم می‌کرد).
     */
    fun dateLabel(at: Long, now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
        val c = java.util.Calendar.getInstance(zone).apply { timeInMillis = at }
        fun localDay(ms: Long) = Math.floorDiv(ms + zone.getOffset(ms), 86_400_000L)
        val d = localDay(now) - localDay(at)
        val y = c.get(java.util.Calendar.YEAR); val m = c.get(java.util.Calendar.MONTH) + 1; val day = c.get(java.util.Calendar.DAY_OF_MONTH)
        val n = java.util.Calendar.getInstance(zone).apply { timeInMillis = now }
        val sameJYear = JalaliLabel.of(y, m, day).first == JalaliLabel.of(n.get(java.util.Calendar.YEAR), n.get(java.util.Calendar.MONTH) + 1, n.get(java.util.Calendar.DAY_OF_MONTH)).first
        return when {
            d == 0L -> FaDigits.toFa("%02d:%02d".format(java.util.Locale.US, c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE)))
            d == 1L -> "دیروز"
            sameJYear -> JalaliLabel.short(y, m, day)
            else -> JalaliLabel.short(y, m, day) + " " + FaDigits.toFa(JalaliLabel.of(y, m, day).first)
        }
    }
}

/** تبدیل میلادی به شمسی (الگوریتم استاندارد) فقط برای برچسب تاریخ */
object JalaliLabel {
    private val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    fun of(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053); days %= 12053
        jy += 4 * (days / 1461); days %= 1461
        if (days > 365) { jy += (days - 1) / 365; days = (days - 1) % 365 }
        val jm = if (days < 186) 1 + days / 31 else 7 + (days - 186) / 30
        val jd = 1 + if (days < 186) days % 31 else (days - 186) % 30
        return Triple(jy, jm, jd)
    }
    fun short(gy: Int, gm: Int, gd: Int): String { val (_, m, d) = of(gy, gm, gd); return "${FaDigits.toFa(d.toString())} ${months[m - 1]}" }
}

// ───────────────────────────────── §86 search like Telegram

/** نرمال‌سازی فارسی برای جست‌وجو با نگاشت جای هر نویسه به متن اصلی (برای پررنگ کردن) */
object FaSearch {
    class Norm(val text: String, val map: IntArray)

    private fun fold(ch: Char): Char? = when (ch) {
        'ي', 'ى', 'ئ' -> 'ی'
        'ك' -> 'ک'
        'ة', 'ۀ' -> 'ه'
        'أ', 'إ', 'ٱ', 'آ' -> 'ا'
        'ؤ' -> 'و'
        '\u200c', '\u200d', '\u200e', '\u200f', '\u0640' -> null           // ZWNJ, ZWJ, marks, tatweel
        in '\u064B'..'\u065F', '\u0670' -> null                           // harakat
        in '۰'..'۹' -> '0' + (ch - '۰')
        in '٠'..'٩' -> '0' + (ch - '٠')
        else -> ch.lowercaseChar()
    }

    /**
     * ۲.۳۲.۱۶ §86: فاصله، نیم‌فاصله و «بی‌فاصله» یکی‌اند («می زنم» = «می‌زنم» = «میزنم»)؛ پس فاصله‌ها در متن نرمال حذف می‌شوند
     * (جست‌وجوی زیررشته‌ای؛ نگاشت هر نویسه به متن اصلی برای پررنگ کردن می‌ماند).
     */
    fun norm(s: String): Norm {
        val sb = StringBuilder(); val map = ArrayList<Int>()
        for ((i, ch) in s.withIndex()) {
            val f = fold(ch) ?: continue
            if (f.isWhitespace()) continue
            sb.append(f); map.add(i)
        }
        return Norm(sb.toString(), map.toIntArray())
    }

    fun key(q: String): String = norm(q).text

    /** همه‌ی جای‌های [q] در [text] به‌صورت بازه‌های متن اصلی [start, end) */
    fun ranges(text: String, q: String): List<IntRange> {
        val k = key(q); if (k.isEmpty()) return emptyList()
        val n = norm(text)
        val out = ArrayList<IntRange>()
        var from = 0
        while (true) {
            val i = n.text.indexOf(k, from); if (i < 0) break
            out.add(n.map[i] until (n.map[i + k.length - 1] + 1))
            from = i + k.length
        }
        return out
    }

    data class Snippet(val text: String, val highlights: List<IntRange>)

    /** تکه‌ی کوتاه دور اولین جای [q] (حداکثر [width] نویسه) با بازه‌های پررنگ نسبت به خود تکه */
    fun snippet(text: String, q: String, width: Int = 70): Snippet? {
        val line = text.replace('\n', ' ')
        val rs = ranges(line, q); if (rs.isEmpty()) return null
        val first = rs.first()
        val start = (first.first - width / 3).coerceAtLeast(0).let { s -> if (s > 0) (line.lastIndexOf(' ', s).takeIf { it >= 0 }?.plus(1) ?: s) else 0 }
        val end = (start + width).coerceAtMost(line.length)
        val pre = if (start > 0) "…" else ""; val post = if (end < line.length) "…" else ""
        val body = line.substring(start, end)
        val hs = rs.filter { it.first >= start && it.last < end }.map { (it.first - start + pre.length)..(it.last - start + pre.length) }
        return Snippet(pre + body + post, hs)
    }

    enum class Kind { CHAT, MESSAGE }
    data class Hit(val kind: Kind, val threadId: Long, val title: String, val msgIndex: Int, val role: String, val time: Long, val snippet: Snippet)

    /**
     * نتیجه‌ها مثل تلگرام: اول «گفت‌وگوها» (عنوان می‌خورد)، بعد «پیام‌ها» (تازه‌ترین اول). [threads] شامل گفت‌وگوی جاری هم می‌تواند باشد.
     */
    fun search(q: String, threads: List<ChatArchive.Thread>, maxMessages: Int = 100): List<Hit> {
        if (key(q).isEmpty()) return emptyList()
        val sorted = threads.sortedByDescending { it.endedAt }
        val chats = sorted.mapNotNull { t ->
            val title = ChatThreads.title(t)
            snippet(title, q, 200)?.let { Hit(Kind.CHAT, t.id, title, -1, "", t.endedAt, it) }
        }
        val msgs = sorted.flatMap { t ->
            val title = ChatThreads.title(t)
            t.msgs.mapIndexedNotNull { i, m -> snippet(m.text, q)?.let { Hit(Kind.MESSAGE, t.id, title, i, m.role, if (m.time > 0) m.time else t.endedAt, it) } }
        }.sortedByDescending { it.time }.take(maxMessages)
        return chats + msgs
    }

    /** جای‌های [q] در پیام‌های یک گفت‌وگو (برای ↑↓ داخل گفت‌وگو): اندیس پیام‌ها، قدیمی به جدید */
    fun inChat(q: String, msgs: List<String>): List<Int> = if (key(q).isEmpty()) emptyList() else msgs.indices.filter { ranges(msgs[it], q).isNotEmpty() }

    /** «۳ از ۱۲» */
    fun counter(pos: Int, total: Int): String = if (total == 0) "نتیجه‌ای نیست" else "${FaDigits.toFa((pos + 1).toString())} از ${FaDigits.toFa(total.toString())}"

    /** جابه‌جایی بین نتیجه‌ها (↑ قبلی، ↓ بعدی) با چرخش */
    fun step(pos: Int, total: Int, up: Boolean): Int = if (total == 0) 0 else Math.floorMod(pos + if (up) -1 else 1, total)
}

/** جست‌وجوهای اخیر (محلی، حداکثر [MAX]) */
object RecentSearches {
    const val MAX = 10
    fun add(list: List<String>, q: String): List<String> {
        val t = q.trim(); if (t.isEmpty()) return list
        val k = FaSearch.key(t)
        return (listOf(t) + list.filter { FaSearch.key(it) != k }).take(MAX)
    }
    fun encode(list: List<String>): String = org.json.JSONArray(list).toString()
    fun decode(s: String?): List<String> = try { val a = org.json.JSONArray(s ?: "[]"); (0 until a.length()).map { a.getString(it) } } catch (_: Exception) { emptyList() }
}
