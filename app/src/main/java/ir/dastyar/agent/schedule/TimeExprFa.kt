package ir.dastyar.agent.schedule

import ir.dastyar.agent.FaDigits
import ir.dastyar.agent.FaNumber
import ir.dastyar.agent.FaText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * ۲.۲۸: تشخیص زمان در جمله‌ی فارسی (منطق خالص، با تست واحد). منطقه‌ی زمانی = منطقه‌ی دستگاه (فراخوان `now` محلی می‌دهد).
 *
 * پشتیبانی: امروز/امشب/فردا/پس‌فردا، «N روز دیگه»، «یه هفته دیگه»، روزهای هفته (شنبه…جمعه، «جمعه‌ی بعد»)، تاریخ شمسی
 * («۵ دی»، «پنجم دی ماه ۱۴۰۵»)، ساعت («ساعت ۷»، «۷ عصر»، «۶:۳۰»، «هفت و نیم صبح»، «ربع به ۸»)، نسبی («نیم ساعت دیگه»،
 * «۲۰ دقیقه بعد»، «یک ساعت و نیم دیگه»)، تکرار («هر روز»، «هر شب»، «هر دوشنبه»، «دوشنبه‌ها»).
 *
 * ابهام فقط با یک سؤال: «ساعت چند؟» (روز بی ساعت)، «۸ صبح یا ۸ شب؟» (۷ تا ۱۱ بی صبح/شب وقتی هر دو در آینده‌اند)،
 * «امروز یا جمعه‌ی بعد؟» (اسم امروزِ هفته). ۱ تا ۶ بی صبح/شب = بعدازظهر (تماس ساعت ۴ بامداد پیش‌فرض معقولی نیست)، ۱۲ = ظهر.
 */
object TimeExprFa {
    enum class Period { NONE, AM, NOON, PM, NIGHT, MIDNIGHT }

    sealed class Rec {
        object None : Rec() { override fun toString() = "None" }
        object Daily : Rec() { override fun toString() = "Daily" }
        data class Weekly(val days: Set<DayOfWeek>) : Rec()
        /** ۲.۲۹: هر ماه روز [day] (Recurrence.LAST = آخر ماه)؛ پیش‌فرض ماه شمسی */
        data class Monthly(val day: Int, val jalali: Boolean = true) : Rec()
        /** ۲.۲۹: هر [minutes] دقیقه (حداقل Recurrence.MIN_INTERVAL_MIN) */
        data class Interval(val minutes: Int) : Rec()
    }

    /** آنچه در متن پیدا شد (هنوز با «الان» حل نشده) */
    data class Found(
        val dayOffset: Int? = null,
        val weekday: DayOfWeek? = null,
        val nextWeek: Boolean = false,
        val jalali: Triple<Int?, Int, Int>? = null,
        val hour: Int? = null,
        val minute: Int = 0,
        val period: Period = Period.NONE,
        val relMinutes: Int? = null,
        val rec: Rec = Rec.None,
        /** شماره‌ی کلمه‌هایی (در [tokens]) که مال زمان بودند */
        val consumed: Set<Int> = emptySet(),
        val tokens: List<String> = emptyList(),
        /** ۲.۲۹: «هر ۵ دقیقه» به حداقل ۱۵ دقیقه بالا برده شد (باید به کاربر گفته شود) */
        val intervalRaised: Boolean = false
    ) {
        val hasDate get() = dayOffset != null || weekday != null || jalali != null
        /** متن کلمه‌های زمان (برای ترکیب با جواب سؤال بعدی) */
        val timeText get() = tokens.filterIndexed { i, _ -> i in consumed }.joinToString(" ")
        /** بقیه‌ی جمله بدون کلمه‌های زمان */
        val remainder get() = tokens.filterIndexed { i, _ -> i !in consumed }.joinToString(" ")
    }

    enum class AskKind { NEED_TIME, AM_PM, WHICH_DAY }

    sealed class Result {
        /** @param absolute «نیم ساعت دیگه»: یک لحظه‌ی مطلق (با تغییر منطقه جابه‌جا نمی‌شود) */
        data class At(val at: LocalDateTime, val rec: Rec, val absolute: Boolean) : Result()
        data class Ask(val kind: AskKind, val question: String, val speech: String) : Result()
        data class Past(val at: LocalDateTime) : Result()
        object None : Result()
    }

    // ───── واژه‌ها
    private val weekdayOne = mapOf(
        "شنبه" to DayOfWeek.SATURDAY, "یکشنبه" to DayOfWeek.SUNDAY, "دوشنبه" to DayOfWeek.MONDAY, "سشنبه" to DayOfWeek.TUESDAY,
        "سهشنبه" to DayOfWeek.TUESDAY, "چهارشنبه" to DayOfWeek.WEDNESDAY, "چارشنبه" to DayOfWeek.WEDNESDAY, "پنجشنبه" to DayOfWeek.THURSDAY,
        "پنشنبه" to DayOfWeek.THURSDAY, "جمعه" to DayOfWeek.FRIDAY
    )
    private val weekdayLead = mapOf("یک" to DayOfWeek.SUNDAY, "یه" to DayOfWeek.SUNDAY, "دو" to DayOfWeek.MONDAY, "سه" to DayOfWeek.TUESDAY,
        "چهار" to DayOfWeek.WEDNESDAY, "چار" to DayOfWeek.WEDNESDAY, "پنج" to DayOfWeek.THURSDAY)
    val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    private val monthIdx: Map<String, Int> = months.mapIndexed { i, m -> FaText.norm(m) to i + 1 }.toMap() + mapOf("ابان" to 8, "اذر" to 9, "امرداد" to 5)
    private val ordinals: Map<String, Int> = run {
        val m = HashMap<String, Int>()
        val base = listOf("اول" to 1, "یکم" to 1, "دوم" to 2, "سوم" to 3, "چهارم" to 4, "پنجم" to 5, "ششم" to 6, "شیشم" to 6, "هفتم" to 7, "هشتم" to 8,
            "نهم" to 9, "دهم" to 10, "یازدهم" to 11, "دوازدهم" to 12, "سیزدهم" to 13, "چهاردهم" to 14, "پانزدهم" to 15, "پونزدهم" to 15,
            "شانزدهم" to 16, "شونزدهم" to 16, "هفدهم" to 17, "هجدهم" to 18, "هیجدهم" to 18, "نوزدهم" to 19, "بیستم" to 20, "سیام" to 30, "سی ام" to 30)
        base.forEach { m[it.first] = it.second }
        m
    }
    private val dayWords = mapOf("امروز" to 0, "امشب" to 0, "فردا" to 1, "پسفردا" to 2, "پس‌فردا" to 2)
    private val laterWords = setOf("دیگه", "دیگر", "بعد", "بعدش", "اینده", "آینده")
    private val fillers = setOf("در", "برای", "واسه", "سر", "تا", "حدود", "حدودا", "طرفای", "طرفهای", "روز", "تاریخ", "ساعت", "ی", "و", "همین", "این")

    /** کلمه‌ای که در اسم مخاطب نباید بیاید (CallIntent): «سارا فردا»، «سارا امشب»، «سارا بعدازظهر» */
    private val timeTokens = setOf("فردا", "امروز", "امشب", "پسفردا", "پس‌فردا", "صبح", "ظهر", "بعدازظهر", "عصر", "غروب", "شب", "نصف", "نیمه",
        "ساعت", "دقیقه", "ربع", "روز", "هفته", "دیگه", "دیگر", "فرداشب", "فرداصبح", "امشبی", "بامداد", "صبحی", "عصری", "هر", "روزانه")

    fun isTimeToken(w: String): Boolean {
        val t = FaDigits.toLatin(FaText.norm(w))
        // رقم کوتاه (ساعت/روز)، نه شماره‌ی تلفن
        return t in timeTokens || t in weekdayOne || (t.any { it.isDigit() } && t.count { it.isDigit() } <= 4) || Regex("^[0-9]{1,2}[:.][0-9]{2}$").matches(t)
    }

    fun tokens(text: String): List<String> =
        FaDigits.toLatin(FaText.norm(text)).replace(Regex("[؟?!،,؛;\"«»()]"), " ").replace("بعد از ظهر", "بعدازظهر").replace("پس فردا", "پسفردا")
            .replace("فردا شب", "فردا شب").split(' ').map { it.trim('.', ' ') }.filter { it.isNotBlank() }

    private fun num(w: String?): Int? = w?.let { it.toIntOrNull() ?: FaNumber.word(it) ?: if (it == "یه") 1 else null }

    /** چند کلمه از i به بعد یک عدد است؟ «بیست و پنج» = (25, 3)؛ «۲۵» = (25, 1) */
    private fun numAt(t: List<String>, i: Int): Pair<Int, Int>? {
        val a = num(t.getOrNull(i)) ?: return null
        if (a in listOf(20, 30, 40, 50) && t.getOrNull(i + 1) == "و") num(t.getOrNull(i + 2))?.let { b -> if (b in 1..9) return (a + b) to 3 }
        return a to 1
    }

    private fun ordinalAt(t: List<String>, i: Int): Pair<Int, Int>? {
        val w = t.getOrNull(i) ?: return null
        ordinals[w]?.let { return it to 1 }
        // «بیست و یکم»، «سی و یکم»
        if ((w == "بیست" || w == "سی") && t.getOrNull(i + 1) == "و") {
            val nx = t.getOrNull(i + 2) ?: return null
            val v = ordinals[nx]
            if (v != null && v in 1..9) return ((if (w == "بیست") 20 else 30) + v) to 3
        }
        // «5ام»، «۵ ام»
        Regex("^([0-9]{1,2})(ام|م)$").matchEntire(w)?.let { return it.groupValues[1].toInt() to 1 }
        if (w.toIntOrNull() != null && t.getOrNull(i + 1) == "ام") return w.toInt() to 2
        return null
    }

    /** پیدا کردن کلمه‌های زمان؛ null یعنی هیچ نشانه‌ی زمانی نیست */
    fun scan(text: String): Found? {
        val t = tokens(text)
        if (t.isEmpty()) return null
        val used = HashSet<Int>()
        var dayOffset: Int? = null
        var weekday: DayOfWeek? = null
        var nextWeek = false
        var jalali: Triple<Int?, Int, Int>? = null
        var hour: Int? = null
        var minute = 0
        var period = Period.NONE
        var rel: Int? = null
        var daily = false
        val weekly = LinkedHashSet<DayOfWeek>()
        var everyWeek = false
        var monthly: Rec.Monthly? = null
        var interval: Int? = null
        var tooShortInterval = false

        fun take(vararg idx: Int) { idx.forEach { used.add(it) } }
        fun weekdayAt(i: Int): Pair<DayOfWeek, Int>? {
            val w = t[i]
            weekdayOne[w]?.let { return it to 1 }
            if (w in weekdayLead && t.getOrNull(i + 1) == "شنبه") return weekdayLead.getValue(w) to 2
            return null
        }

        var i = 0
        while (i < t.size) {
            val w = t[i]
            if (i in used) { i++; continue }
            // ── نسبی: «نیم ساعت دیگه»، «۲۰ دقیقه بعد»، «یه ربع دیگه»، «یک ساعت و نیم دیگه»
            var hit = false
            run {
                var j = i; var mins = 0; var ok = false
                if (t[j] == "تا" || t[j] == "تو" || t[j] == "ظرف") j++
                if (t.getOrNull(j) == "نیم" && t.getOrNull(j + 1) == "ساعت") { mins = 30; j += 2; ok = true }
                else if ((t.getOrNull(j) == "یه" || t.getOrNull(j) == "یک") && t.getOrNull(j + 1) == "ربع") { mins = 15; j += 2; ok = true }
                else numAt(t, j)?.let { (v, len) ->
                    val unit = t.getOrNull(j + len)
                    if (unit == "دقیقه" || unit == "ساعت") {
                        mins = if (unit == "ساعت") v * 60 else v; j += len + 1; ok = true
                        if (unit == "ساعت" && t.getOrNull(j) == "و") {
                            when {
                                t.getOrNull(j + 1) == "نیم" -> { mins += 30; j += 2 }
                                t.getOrNull(j + 1) == "ربع" -> { mins += 15; j += 2 }
                                num(t.getOrNull(j + 1)) != null && t.getOrNull(j + 2) == "دقیقه" -> { mins += num(t[j + 1])!!; j += 3 }
                            }
                        }
                    }
                }
                if (ok && t.getOrNull(j) in laterWords && mins in 1..(7 * 24 * 60)) {
                    rel = mins; for (k in i..j) used.add(k); i = j + 1; hit = true
                }
            }
            if (hit) continue
            // ── ۲.۲۹: تکرار ماهانه: «اول هر ماه»، «پانزدهم هر ماه»، «آخر هر ماه»، «هر ماه ۱۵ام»، «هر ماه روز ۱۰»، «ماهانه»، «هر ماه میلادی»
            run {
                var j = i; var day: Int? = null
                if (w == "آخر" || w == "اخر") { day = Recurrence.LAST; j++ }
                else ordinalAt(t, i)?.let { (v, len) -> if (v in 1..31) { day = v; j += len } }
                if (day != null && t.getOrNull(j) == "ی") j++
                if (day != null && t.getOrNull(j) == "هر" && t.getOrNull(j + 1) == "ماه") {
                    var e = j + 2
                    var jal = true
                    if (t.getOrNull(e) in setOf("میلادی", "فرنگی")) { jal = false; e++ } else if (t.getOrNull(e) in setOf("شمسی", "خورشیدی")) e++
                    monthly = Rec.Monthly(day!!, jal); for (k in i until e) used.add(k); i = e; hit = true
                } else if (day == null && (w == "ماهانه" || (w == "هر" && t.getOrNull(i + 1) == "ماه"))) {
                    var e = if (w == "ماهانه") i + 1 else i + 2
                    var jal = true
                    if (t.getOrNull(e) in setOf("میلادی", "فرنگی")) { jal = false; e++ } else if (t.getOrNull(e) in setOf("شمسی", "خورشیدی")) e++
                    var d2: Int? = null
                    var e2 = e
                    if (t.getOrNull(e2) == "روز") e2++
                    if (t.getOrNull(e2) == "اول" || t.getOrNull(e2) == "اولش") { d2 = 1; e2++ }
                    else if (t.getOrNull(e2) == "آخر" || t.getOrNull(e2) == "اخر" || t.getOrNull(e2) == "آخرش") { d2 = Recurrence.LAST; e2++ }
                    else (ordinalAt(t, e2) ?: if (t.getOrNull(e2 - 1) == "روز") numAt(t, e2) else null)?.let { (v, len) ->
                        // «هر ماه ۱۵ام» ولی نه «هر ماه ساعت ۹» (ساعت جدا گرفته می‌شود)
                        if (v in 1..31 && t.getOrNull(e2 + len) !in setOf("صبح", "ظهر", "عصر", "شب", "بعدازظهر", "دقیقه")) { d2 = v; e2 += len }
                    }
                    if (d2 != null) e = e2
                    if (t.getOrNull(e) == "ماه") e++
                    monthly = Rec.Monthly(d2 ?: 0, jal); for (k in i until e) used.add(k); i = e; hit = true
                }
            }
            if (hit) continue
            // ── ۲.۲۹: هر N دقیقه/ساعت: «هر ۳۰ دقیقه»، «هر ۲ ساعت»، «هر نیم ساعت»، «هر یه ساعت»، «هر ساعت»، «ساعتی یه بار»
            if (w == "هر") run {
                var j = i + 1; var mins: Int? = null
                when {
                    t.getOrNull(j) == "نیم" && t.getOrNull(j + 1) == "ساعت" -> { mins = 30; j += 2 }
                    (t.getOrNull(j) == "یه" || t.getOrNull(j) == "یک") && t.getOrNull(j + 1) == "ربع" -> { mins = 15; j += 2 }
                    t.getOrNull(j) == "ساعت" && (t.getOrNull(j + 1)?.let { num(it) } == null) -> { mins = 60; j += 1 }
                    t.getOrNull(j) == "دقیقه" -> { mins = 1; j += 1 }
                    else -> numAt(t, j)?.let { (v, len) ->
                        when (t.getOrNull(j + len)) {
                            "دقیقه" -> { mins = v; j += len + 1 }
                            "ساعت" -> { mins = v * 60; j += len + 1
                                if (t.getOrNull(j) == "و" && t.getOrNull(j + 1) == "نیم") { mins = mins!! + 30; j += 2 } }
                        }
                    }
                }
                val m = mins
                if (m != null) {
                    if (t.getOrNull(j) == "یکبار" || (t.getOrNull(j) in setOf("یه", "یک") && t.getOrNull(j + 1) == "بار")) j += if (t[j] == "یکبار") 1 else 2
                    if (m < Recurrence.MIN_INTERVAL_MIN) tooShortInterval = true
                    interval = m.coerceAtLeast(Recurrence.MIN_INTERVAL_MIN)
                    for (k in i until j) used.add(k); i = j; hit = true
                }
            }
            if (hit) continue
            if (w == "ساعتی" && t.getOrNull(i + 1) in setOf("یه", "یک") && t.getOrNull(i + 2) == "بار") { interval = 60; take(i, i + 1, i + 2); i += 3; continue }
            // ── تکرار
            if (w == "هر" || w == "هرروز" || w == "روزانه") {
                if (w == "هرروز" || w == "روزانه") { daily = true; take(i); i++; continue }
                val nx = t.getOrNull(i + 1)
                when {
                    nx == "روز" -> { daily = true; take(i, i + 1); i += 2; continue }
                    nx == "شب" -> { daily = true; if (period == Period.NONE) period = Period.NIGHT; take(i, i + 1); i += 2; continue }
                    nx == "صبح" -> { daily = true; period = Period.AM; take(i, i + 1); i += 2; continue }
                    nx == "عصر" || nx == "بعدازظهر" -> { daily = true; period = Period.PM; take(i, i + 1); i += 2; continue }
                    nx == "هفته" -> { everyWeek = true; take(i, i + 1); i += 2; continue }
                    nx != null && i + 1 < t.size && weekdayAt(i + 1) != null -> {
                        val (d, len) = weekdayAt(i + 1)!!; weekly.add(d); for (k in i..i + len) used.add(k); i += len + 1; continue
                    }
                }
            }
            // ── روز هفته («دوشنبه»، «سه شنبه»، «دوشنبه‌ها»، «جمعه‌ی بعد»)
            val wd = weekdayAt(i)
            if (wd != null) {
                val (d, len) = wd
                var j = i + len
                for (k in i until j) used.add(k)
                if (t.getOrNull(j) == "ها") { weekly.add(d); used.add(j); j++ }
                else {
                    if (weekday == null) weekday = d
                    if (t.getOrNull(j) == "ی") { used.add(j); j++ }
                    if (t.getOrNull(j) in setOf("بعد", "اینده", "آینده") || (t.getOrNull(j) == "هفته" && t.getOrNull(j + 1) in setOf("بعد", "اینده", "آینده"))) {
                        nextWeek = true
                        val end = if (t[j] == "هفته") j + 1 else j
                        for (k in j..end) used.add(k); j = end + 1
                    }
                }
                i = j
                continue
            }
            // ── «هفته‌ی بعد»، «یه هفته دیگه»
            if ((w == "یه" || w == "یک") && t.getOrNull(i + 1) == "هفته" && t.getOrNull(i + 2) in laterWords) { dayOffset = 7; take(i, i + 1, i + 2); i += 3; continue }
            // ── امروز/فردا/پس‌فردا/امشب
            val dw = dayWords[w]
            if (dw != null) {
                dayOffset = dw; take(i)
                if (w == "امشب" && period == Period.NONE) period = Period.NIGHT
                i++
                continue
            }
            // ── «N روز دیگه»
            val nd = numAt(t, i)
            if (nd != null) {
                val (v, len) = nd
                if (t.getOrNull(i + len) == "روز" && t.getOrNull(i + len + 1) in laterWords && v in 1..366) {
                    dayOffset = v; for (k in i..i + len + 1) used.add(k); i += len + 2; continue
                }
                if (t.getOrNull(i + len) == "هفته" && t.getOrNull(i + len + 1) in laterWords && v in 1..52) {
                    dayOffset = v * 7; for (k in i..i + len + 1) used.add(k); i += len + 2; continue
                }
            }
            // ── تاریخ شمسی: «۵ دی»، «پنجم دی ماه ۱۴۰۵»، «بیست و یکم اسفند»
            run {
                val d = ordinalAt(t, i) ?: numAt(t, i)
                if (d != null) {
                    val mi = i + d.second
                    val m = monthIdx[t.getOrNull(mi) ?: ""]
                    if (m != null && d.first in 1..31) {
                        var j = mi + 1
                        if (t.getOrNull(j) == "ماه") j++
                        var y: Int? = null
                        t.getOrNull(j)?.toIntOrNull()?.let { if (it in 1300..1500) { y = it; j++ } }
                        jalali = Triple(y, m, d.first)
                        for (k in i until j) used.add(k)
                        i = j
                        hit = true
                    }
                }
            }
            if (hit) continue
            // ── دوره‌ی روز
            when (w) {
                "صبح", "بامداد", "صبحی", "فرداصبح" -> { period = Period.AM; take(i); if (w == "فرداصبح") dayOffset = 1; i++; continue }
                "ظهر" -> { period = Period.NOON; take(i); i++; continue }
                "بعدازظهر", "عصر", "غروب", "عصری" -> { period = Period.PM; take(i); i++; continue }
                "شب", "فرداشب" -> { if (period != Period.MIDNIGHT) period = Period.NIGHT; take(i); if (w == "فرداشب") dayOffset = 1; i++; continue }
                "نصف", "نیمه" -> if (t.getOrNull(i + 1) == "شب") { period = Period.MIDNIGHT; take(i, i + 1); i += 2; continue }
            }
            // ── ساعت: «ساعت ۷»، «ساعت ۷ و نیم»، «ساعت ۶:۳۰»، «ربع به ۸»
            if (hour == null) {
                val hm = clock(t, i, used)
                if (hm != null) { hour = hm.first; minute = hm.second; i = hm.third; continue }
            }
            i++
        }
        // عدد بی «ساعت» ولی درست بعد از روز/تکرار: «فردا ۸»، «هر روز ۸»، «دوشنبه‌ها ۱۰»؛ یا درست پیش از دوره‌ی روز: «۷ عصر»
        if (hour == null) {
            for (k in t.indices) {
                if (k in used) continue
                val prevTime = (k - 1) in used && t[k - 1] !in setOf("و")
                val n = numAt(t, k) ?: continue
                val after = k + n.second
                val nextPeriod = t.getOrNull(after) in setOf("صبح", "ظهر", "بعدازظهر", "عصر", "غروب", "شب", "بامداد") ||
                    (t.getOrNull(after) == "و" && t.getOrNull(after + 1) in setOf("نیم", "ربع") && t.getOrNull(after + 2) in setOf("صبح", "ظهر", "بعدازظهر", "عصر", "غروب", "شب"))
                if ((prevTime || nextPeriod) && n.first in 0..23) {
                    val hm = clockFrom(t, k)
                    if (hm != null) {
                        hour = hm.first; minute = hm.second
                        for (q in k until hm.third) used.add(q)
                        // دوره‌ی بعد از عدد: «۷ عصر»
                        when (t.getOrNull(hm.third)) {
                            "صبح", "بامداد" -> { period = Period.AM; used.add(hm.third) }
                            "ظهر" -> { period = Period.NOON; used.add(hm.third) }
                            "بعدازظهر", "عصر", "غروب" -> { period = Period.PM; used.add(hm.third) }
                            "شب" -> { if (period != Period.MIDNIGHT) period = Period.NIGHT; used.add(hm.third) }
                        }
                        break
                    }
                }
            }
        }
        // «۶:۳۰» تنها
        if (hour == null) for (k in t.indices) if (k !in used) Regex("^([0-9]{1,2})[:.]([0-9]{2})$").matchEntire(t[k])?.let { m ->
            val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
            if (h in 0..23 && mm in 0..59 && hour == null) { hour = h; minute = mm; used.add(k) }
        }
        val rec: Rec = when {
            interval != null -> Rec.Interval(interval!!)
            monthly != null -> monthly!!
            weekly.isNotEmpty() -> Rec.Weekly(weekly)
            everyWeek && weekday != null -> Rec.Weekly(setOf(weekday!!))
            daily -> Rec.Daily
            else -> Rec.None
        }
        if (rec is Rec.Weekly && weekday != null && everyWeek) weekday = null
        val anything = interval != null || monthly != null || rel != null || dayOffset != null || weekday != null || jalali != null || hour != null || rec != Rec.None || period != Period.NONE
        if (!anything) return null
        // پرکننده‌های کنار زمان («برای فردا»، «فردا ساعت…»، «در ساعت ۷»)
        var changed = true
        while (changed) {
            changed = false
            for (k in t.indices) if (k !in used && t[k] in fillers && ((k + 1) in used || (k - 1) in used)) {
                // «و» فقط وقتی هر دو طرفش زمان است («فردا و …» نه)
                if (t[k] == "و" && !((k + 1) in used && (k - 1) in used)) continue
                if (t[k] == "این" || t[k] == "همین") { if ((k + 1) !in used) continue }
                used.add(k); changed = true
            }
        }
        return Found(dayOffset, weekday, nextWeek, jalali, hour, minute, period, rel, rec, used, t, tooShortInterval)
    }

    /** «ساعت ۷ …» از i (i روی «ساعت» یا «ربع به»)؛ (ساعت، دقیقه، اندیس بعدی) */
    private fun clock(t: List<String>, i: Int, used: MutableSet<Int>): Triple<Int, Int, Int>? {
        if (t[i] == "ربع" && (t.getOrNull(i + 1) == "به" || t.getOrNull(i + 1) == "کم")) {
            val n = numAt(t, i + 2) ?: return null
            if (n.first !in 1..24) return null
            val end = i + 2 + n.second
            for (k in i until end) used.add(k)
            if (i > 0 && t[i - 1] == "ساعت") used.add(i - 1)
            return Triple((n.first - 1 + 24) % 24, 45, end)
        }
        if (t[i] != "ساعت") return null
        val hm = clockFrom(t, i + 1) ?: return null
        for (k in i until hm.third) used.add(k)
        return hm
    }

    /** عدد ساعت از k: «۷»، «۷ و نیم»، «۷ و ربع»، «۷ و ۲۰ دقیقه»، «۷ ۳۰»، «۶:۳۰»، «بیست و سه» */
    private fun clockFrom(t: List<String>, k: Int): Triple<Int, Int, Int>? {
        val w = t.getOrNull(k) ?: return null
        Regex("^([0-9]{1,2})[:.]([0-9]{2})$").matchEntire(w)?.let { m ->
            val h = m.groupValues[1].toInt(); val mm = m.groupValues[2].toInt()
            return if (h in 0..23 && mm in 0..59) Triple(h, mm, k + 1) else null
        }
        val (h, len) = numAt(t, k) ?: return null
        if (h !in 0..24) return null
        var j = k + len
        var mm = 0
        val nx = t.getOrNull(j)
        if (nx != null && nx.length == 2 && nx.toIntOrNull() in 0..59 && w.toIntOrNull() != null) { mm = nx.toInt(); j++ }
        else if (nx == "و") {
            when {
                t.getOrNull(j + 1) == "نیم" -> { mm = 30; j += 2 }
                t.getOrNull(j + 1) == "ربع" -> { mm = 15; j += 2 }
                else -> numAt(t, j + 1)?.let { (v, l) -> if (v in 1..59) { mm = v; j += 1 + l; if (t.getOrNull(j) == "دقیقه") j++ } }
            }
        }
        if (t.getOrNull(j) == "دقیقه" && mm == 0) return null
        return Triple(h % 24, mm, j)
    }

    private fun jalaliToDate(j: Triple<Int?, Int, Int>, today: LocalDate): LocalDate? {
        val (jyNow, _, _) = JalaliCal.fromGregorian(today)
        val y = j.first
        if (y != null) return JalaliCal.toGregorian(y, j.second, j.third)
        val d = JalaliCal.toGregorian(jyNow, j.second, j.third) ?: return null
        return if (d.isBefore(today)) JalaliCal.toGregorian(jyNow + 1, j.second, j.third) else d
    }

    private fun nextWeekday(today: LocalDate, d: DayOfWeek): LocalDate {
        var x = today
        while (x.dayOfWeek != d) x = x.plusDays(1)
        return x
    }

    /** روزِ صریح متن (امروز/فردا/N روز دیگه/روز هفته/تاریخ شمسی)؛ null اگر روزی گفته نشده */
    fun dateOf(f: Found, today: LocalDate): LocalDate? = when {
        f.jalali != null -> jalaliToDate(f.jalali, today)
        f.dayOffset != null -> today.plusDays(f.dayOffset.toLong())
        f.weekday != null -> nextWeekday(today, f.weekday).let { if (f.nextWeek && it == today) it.plusDays(7) else it }
        else -> null
    }

    /** ساعت با دوره‌ی روز؛ (ساعت ۲۴، روز +۱؟) یا null وقتی دوره ندارد و ۱ تا ۱۲ است */
    private fun withPeriod(h: Int, p: Period): Pair<Int, Int>? = when (p) {
        Period.AM -> (if (h == 12) 0 else h) to 0
        Period.NOON -> (if (h in 1..5) h + 12 else h) to 0
        Period.PM -> (if (h < 12) h + 12 else h) to 0
        Period.NIGHT -> when { h == 12 || h == 0 -> 0 to 1; h in 1..4 -> h to 1; h in 5..11 -> h + 12 to 0; else -> h to 0 }
        Period.MIDNIGHT -> (if (h == 12 || h == 0) 0 else h) to 1
        Period.NONE -> if (h == 0 || h in 13..23) h to 0 else null
    }

    fun dayLabel(f: Found, today: LocalDate): String = when {
        f.rec == Rec.Daily -> "هر روز"
        f.rec is Rec.Weekly -> "هر " + (f.rec as Rec.Weekly).days.joinToString(" و ") { weekdayFa(it) }
        f.rec is Rec.Monthly -> monthlyLabel(f.rec as Rec.Monthly)
        f.rec is Rec.Interval -> intervalLabel((f.rec as Rec.Interval).minutes)
        f.dayOffset == 0 -> if (f.tokens.contains("امشب")) "امشب" else "امروز"
        f.dayOffset == 1 -> "فردا"
        f.dayOffset == 2 -> "پس‌فردا"
        f.dayOffset != null -> "${FaDigits.toFa(f.dayOffset)} روز دیگه"
        f.weekday != null -> weekdayFa(f.weekday!!)
        f.jalali != null -> "${FaDigits.toFa(f.jalali!!.third)} ${months[f.jalali!!.second - 1]}"
        else -> ""
    }

    /** «هر ماه (شمسی) روز ۱۵ام» / «آخر هر ماه» */
    fun monthlyLabel(m: Rec.Monthly): String {
        val cal = if (m.jalali) "" else " میلادی"
        return when (m.day) { Recurrence.LAST -> "آخر هر ماه$cal"; 0 -> "هر ماه$cal"; 1 -> "اول هر ماه$cal"; else -> "روز ${FaDigits.toFa(m.day)}ام هر ماه$cal" }
    }

    /** «هر ۳۰ دقیقه» / «هر ۲ ساعت» */
    fun intervalLabel(minutes: Int): String = when {
        minutes % 60 == 0 && minutes >= 60 -> if (minutes == 60) "هر ساعت" else "هر ${FaDigits.toFa(minutes / 60)} ساعت"
        else -> "هر ${FaDigits.toFa(minutes)} دقیقه"
    }

    /** ۲.۳۰.۱: شکل گفتاری با اِعراب (اضافه با Ezafe.attach: «جمعه‌یِ»، نه «جمعهِ» که جدا/غلط خوانده می‌شد) */
    fun weekdaySpoken(d: DayOfWeek): String = when (d) {
        DayOfWeek.SATURDAY -> "شَنبه"; DayOfWeek.SUNDAY -> "یِکشَنبه"; DayOfWeek.MONDAY -> "دوشَنبه"; DayOfWeek.TUESDAY -> "سه‌شَنبه"
        DayOfWeek.WEDNESDAY -> "چَهارشَنبه"; DayOfWeek.THURSDAY -> "پَنجشَنبه"; DayOfWeek.FRIDAY -> "جُمعه"
    }

    fun weekdayFa(d: DayOfWeek): String = when (d) {
        DayOfWeek.SATURDAY -> "شنبه"; DayOfWeek.SUNDAY -> "یکشنبه"; DayOfWeek.MONDAY -> "دوشنبه"; DayOfWeek.TUESDAY -> "سه‌شنبه"
        DayOfWeek.WEDNESDAY -> "چهارشنبه"; DayOfWeek.THURSDAY -> "پنجشنبه"; DayOfWeek.FRIDAY -> "جمعه"
    }

    /** حل با «الان» (زمان محلی دستگاه) */
    fun resolve(f: Found, now: LocalDateTime): Result {
        f.relMinutes?.let { return Result.At(now.plusMinutes(it.toLong()).withSecond(0).withNano(0), Rec.None, absolute = true) }
        val today = now.toLocalDate()
        // ۲.۲۹: «هر ۳۰ دقیقه» بی ساعت: اولین بار یک فاصله بعد از الان (لحظه‌ی مطلق)
        (f.rec as? Rec.Interval)?.let { iv ->
            if (f.hour == null) return Result.At(now.plusMinutes(iv.minutes.toLong()).withSecond(0).withNano(0), iv, absolute = true)
        }
        // «هر ماه ساعت ۹» بی روز: همان روزِ امروز در ماه (شمسی/میلادی)
        val f = (f.rec as? Rec.Monthly)?.takeIf { it.day == 0 }?.let { m ->
            f.copy(rec = m.copy(day = if (m.jalali) JalaliCal.fromGregorian(today).third else today.dayOfMonth))
        } ?: f
        val label = dayLabel(f, today)
        val h0 = f.hour ?: return Result.Ask(AskKind.NEED_TIME, if (label.isNotBlank()) "$label ساعت چند؟" else "ساعت چند؟",
            if (label.isNotBlank()) "$label ساعَتِ چَند؟" else "ساعَتِ چَند؟")
        // تاریخ پایه
        var date: LocalDate? = when {
            f.jalali != null -> jalaliToDate(f.jalali, today) ?: return Result.None
            f.dayOffset != null -> today.plusDays(f.dayOffset.toLong())
            f.weekday != null -> nextWeekday(today, f.weekday).let { if (f.nextWeek && it == today) it.plusDays(7) else it }
            else -> null
        }
        val hp = withPeriod(h0, f.period)
        fun at(d: LocalDate, h: Int, extraDay: Int) = LocalDateTime.of(d.plusDays(extraDay.toLong()), LocalTime.of(h, f.minute))
        if (f.rec != Rec.None) {
            val (h, _) = hp ?: (if (h0 in 1..4) h0 + 12 to 0 else if (h0 == 12) 12 to 0 else h0 to 0)
            val wall = LocalTime.of(h, f.minute)
            val first = Recurrence.next(Recurrence.of(f.rec), today, wall, now) ?: return Result.None
            return Result.At(first, f.rec, absolute = false)
        }
        // ساعت بدون صبح/شب
        val candidates: List<Pair<Int, Int>> = if (hp != null) listOf(hp) else when (h0) {
            12 -> listOf(12 to 0)
            in 1..6 -> listOf(h0 + 12 to 0)
            else -> listOf(h0 to 0, h0 + 12 to 0)
        }
        if (date == null) {
            // فقط ساعت: امروز اگر هنوز نگذشته، وگرنه فردا
            val todayAhead = candidates.map { at(today, it.first, it.second) }.filter { it.isAfter(now) }
            if (todayAhead.size == 2) return amPm(h0, "")
            if (todayAhead.size == 1) return Result.At(todayAhead[0], Rec.None, false)
            date = today.plusDays(1)
            if (candidates.size == 2) return amPm(h0, "فردا")
            return Result.At(at(date, candidates[0].first, candidates[0].second), Rec.None, false)
        }
        // روز هفته‌ی امروز («جمعه» وقتی امروز جمعه است): امروز یا هفته‌ی بعد؟
        if (f.weekday != null && !f.nextWeek && date == today) {
            val ahead = candidates.map { at(today, it.first, it.second) }.filter { it.isAfter(now) }
            if (ahead.isEmpty()) date = today.plusDays(7)
            else if (candidates.size == 1) return Result.Ask(AskKind.WHICH_DAY, "امروز یا ${weekdayFa(f.weekday)} هفته‌ی بعد؟", "اِمروز یا ${ir.dastyar.agent.Ezafe.attach(weekdaySpoken(f.weekday))} هَفته‌یِ بَعد؟")
        }
        val all = candidates.map { at(date!!, it.first, it.second) }
        val ahead = all.filter { it.isAfter(now) }
        return when {
            ahead.isEmpty() -> Result.Past(all.last())
            ahead.size == 2 -> amPm(h0, label)
            else -> Result.At(ahead[0], Rec.None, false)
        }
    }

    private fun amPm(h: Int, label: String): Result.Ask {
        val hf = FaDigits.toFa(h)
        val pre = if (label.isNotBlank()) "$label " else ""
        return Result.Ask(AskKind.AM_PM, "${pre}ساعت $hf صبح یا $hf شب؟", "${pre}ساعَتِ ${ir.dastyar.agent.Ezafe.attach(ir.dastyar.agent.LocalFacts.words(h))} صُبح یا شَب؟")
    }

    fun parse(text: String, now: LocalDateTime): Result = scan(text)?.let { resolve(it, now) } ?: Result.None

    /** متن نشانه‌ی زمان آینده دارد؟ (برای جلوگیری از ساختن کار از محتوای بیرونی: درخواست خود کاربر باید زمان داشته باشد) */
    fun mentionsTime(text: String): Boolean = scan(text) != null
}
