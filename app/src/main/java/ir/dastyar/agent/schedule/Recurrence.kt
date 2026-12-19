package ir.dastyar.agent.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * ۲.۲۸: تکرار کار (منطق خالص). ذخیره: NONE | DAILY | WEEKLY:MON,THU
 * ۲.۲۹: MONTHLY:J:15 (روز ۱۵ هر ماه شمسی) | MONTHLY:G:1 (میلادی) | MONTHLY:J:LAST (آخر ماه) | INTERVAL:30 (هر ۳۰ دقیقه، لحظه‌ی مطلق).
 * روزِ ماه که در ماهی نیست (۳۱ در ماه ۳۰روزه، ۳۰ اسفند غیرکبیسه) ⇒ آخرین روز همان ماه (یک بار در ماه، نه جا انداختن).
 */
data class Recurrence(val kind: Kind, val days: Set<DayOfWeek> = emptySet(), val dayOfMonth: Int = 0, val jalali: Boolean = true, val intervalMin: Int = 0) {
    enum class Kind { NONE, DAILY, WEEKLY, MONTHLY, INTERVAL }

    fun encode(): String = when (kind) {
        Kind.NONE -> "NONE"
        Kind.DAILY -> "DAILY"
        Kind.WEEKLY -> "WEEKLY:" + days.sortedBy { it.value }.joinToString(",") { it.name.take(3) }
        Kind.MONTHLY -> "MONTHLY:" + (if (jalali) "J" else "G") + ":" + (if (dayOfMonth == LAST) "LAST" else dayOfMonth.toString())
        Kind.INTERVAL -> "INTERVAL:$intervalMin"
    }

    val repeating get() = kind != Kind.NONE

    companion object {
        const val LAST = -1
        /** کمترین فاصله‌ی تکرار (باتری؛ هم‌اندازه‌ی حداقل WorkManager) */
        const val MIN_INTERVAL_MIN = 15
        const val MAX_INTERVAL_MIN = 7 * 24 * 60
        val NONE = Recurrence(Kind.NONE)
        val DAILY = Recurrence(Kind.DAILY)
        fun weekly(vararg d: DayOfWeek) = Recurrence(Kind.WEEKLY, d.toSet())
        fun monthly(day: Int, jalali: Boolean = true) = Recurrence(Kind.MONTHLY, dayOfMonth = day, jalali = jalali)
        fun interval(minutes: Int) = Recurrence(Kind.INTERVAL, intervalMin = minutes)

        fun decode(s: String?): Recurrence {
            val v = s.orEmpty().trim()
            return when {
                v == "DAILY" -> DAILY
                v.startsWith("WEEKLY:") -> {
                    val days = v.removePrefix("WEEKLY:").split(',').mapNotNull { c -> DayOfWeek.values().firstOrNull { it.name.take(3) == c.trim() } }.toSet()
                    if (days.isEmpty()) NONE else Recurrence(Kind.WEEKLY, days)
                }
                v.startsWith("MONTHLY:") -> {
                    val parts = v.removePrefix("MONTHLY:").split(':')
                    val j = parts.getOrNull(0) != "G"
                    val d = parts.getOrNull(1)?.let { if (it == "LAST") LAST else it.toIntOrNull() } ?: return NONE
                    if (d != LAST && d !in 1..31) NONE else monthly(d, j)
                }
                v.startsWith("INTERVAL:") -> v.removePrefix("INTERVAL:").toIntOrNull()?.takeIf { it in MIN_INTERVAL_MIN..MAX_INTERVAL_MIN }?.let { interval(it) } ?: NONE
                else -> NONE
            }
        }

        fun of(r: TimeExprFa.Rec): Recurrence = when (r) {
            is TimeExprFa.Rec.Weekly -> Recurrence(Kind.WEEKLY, r.days)
            TimeExprFa.Rec.Daily -> DAILY
            is TimeExprFa.Rec.Monthly -> monthly(r.day, r.jalali)
            is TimeExprFa.Rec.Interval -> interval(r.minutes)
            else -> NONE
        }

        fun toRec(r: Recurrence): TimeExprFa.Rec = when (r.kind) {
            Kind.NONE -> TimeExprFa.Rec.None
            Kind.DAILY -> TimeExprFa.Rec.Daily
            Kind.WEEKLY -> TimeExprFa.Rec.Weekly(r.days)
            Kind.MONTHLY -> TimeExprFa.Rec.Monthly(r.dayOfMonth, r.jalali)
            Kind.INTERVAL -> TimeExprFa.Rec.Interval(r.intervalMin)
        }

        /** روزِ ماهانه در ماهِ تاریخ [d] (شمسی یا میلادی)، با چسباندن به آخر ماه */
        fun monthlyDateIn(r: Recurrence, d: LocalDate): LocalDate? {
            if (!r.jalali) {
                val len = d.lengthOfMonth()
                val day = if (r.dayOfMonth == LAST) len else minOf(r.dayOfMonth, len)
                return d.withDayOfMonth(day)
            }
            val (jy, jm, _) = JalaliCal.fromGregorian(d)
            val len = JalaliCal.monthLength(jy, jm)
            val day = if (r.dayOfMonth == LAST) len else minOf(r.dayOfMonth, len)
            return JalaliCal.toGregorian(jy, jm, day)
        }

        /** اولین روزِ ماه بعدی (شمسی/میلادی) */
        private fun nextMonthStart(r: Recurrence, d: LocalDate): LocalDate {
            if (!r.jalali) return d.withDayOfMonth(1).plusMonths(1)
            val (jy, jm, _) = JalaliCal.fromGregorian(d)
            return if (jm == 12) JalaliCal.toGregorian(jy + 1, 1, 1)!! else JalaliCal.toGregorian(jy, jm + 1, 1)!!
        }

        /**
         * occurrence بعدی (زمان دیواری محلی) که **بعد از** [after] است و از [firstDate] زودتر نیست.
         * NONE: همان firstDate+wall اگر هنوز بعد از after است، وگرنه null.
         * INTERVAL: firstDate+wall + k×فاصله (فقط بعدی؛ occurrenceهای جاافتاده انباشته و پشت‌سرهم اجرا نمی‌شوند).
         */
        fun next(r: Recurrence, firstDate: LocalDate, wall: LocalTime, after: LocalDateTime): LocalDateTime? {
            val start = LocalDateTime.of(firstDate, wall)
            if (r.kind == Kind.NONE) return if (start.isAfter(after)) start else null
            if (r.kind == Kind.INTERVAL) {
                if (r.intervalMin <= 0) return null
                if (start.isAfter(after)) return start
                val mins = java.time.Duration.between(start, after).toMinutes()
                var c = start.plusMinutes((mins / r.intervalMin) * r.intervalMin.toLong())
                while (!c.isAfter(after)) c = c.plusMinutes(r.intervalMin.toLong())
                return c
            }
            if (r.kind == Kind.MONTHLY) {
                var m = if (after.toLocalDate().isAfter(firstDate)) after.toLocalDate() else firstDate
                repeat(15) {
                    val d = monthlyDateIn(r, m) ?: return null
                    val c = LocalDateTime.of(d, wall)
                    if (c.isAfter(after) && !c.isBefore(start)) return c
                    m = nextMonthStart(r, m)
                }
                return null
            }
            var d = if (after.toLocalDate().isAfter(firstDate)) after.toLocalDate() else firstDate
            repeat(9) {
                val c = LocalDateTime.of(d, wall)
                val dayOk = r.kind == Kind.DAILY || d.dayOfWeek in r.days
                if (dayOk && c.isAfter(after) && !c.isBefore(start)) return c
                d = d.plusDays(1)
            }
            return null
        }

        /** همان با منطقه‌ی زمانی: لحظه‌ی بعدی (UTC ms). ساعت دیواری در همان منطقه حساب می‌شود (DST: ساعتِ نبود به جلو می‌رود). */
        fun nextInstant(r: Recurrence, firstDate: LocalDate, wall: LocalTime, zone: ZoneId, afterMs: Long): Long? {
            if (r.kind == Kind.INTERVAL) {
                // فاصله‌ی ثابت در زمان مطلق (DST و تغییر منطقه جابه‌جایش نمی‌کند)
                if (r.intervalMin <= 0) return null
                val start = ZonedDateTime.of(firstDate, wall, zone).toInstant().toEpochMilli()
                if (start > afterMs) return start
                val step = r.intervalMin * 60_000L
                return start + ((afterMs - start) / step + 1) * step
            }
            val afterLocal = LocalDateTime.ofInstant(Instant.ofEpochMilli(afterMs), zone)
            var probe = afterLocal
            repeat(3) {
                val n = next(r, firstDate, wall, probe) ?: return null
                val ms = ZonedDateTime.of(n, zone).toInstant().toEpochMilli()
                if (ms > afterMs) return ms
                probe = n
            }
            return null
        }
    }
}

/** تقویم شمسی ↔ میلادی (الگوریتم حسابی استاندارد؛ با بررسی دوطرفه) */
object JalaliCal {
    fun fromGregorian(d: LocalDate): Triple<Int, Int, Int> = ir.dastyar.agent.Jalali.fromGregorian(d.year, d.monthValue, d.dayOfMonth)

    fun toGregorian(jy: Int, jm: Int, jd: Int): LocalDate? {
        if (jm !in 1..12 || jd !in 1..31) return null
        if (jm in 7..12 && jd > 30) return null
        val jy2 = jy + 1595
        var days = -355668 + 365 * jy2 + (jy2 / 33) * 8 + ((jy2 % 33) + 3) / 4 + jd + if (jm < 7) (jm - 1) * 31 else ((jm - 7) * 30) + 186
        var gy = 400 * (days / 146097)
        days %= 146097
        if (days > 36524) { days--; gy += 100 * (days / 36524); days %= 36524; if (days >= 365) days++ }
        gy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) { gy += (days - 1) / 365; days = (days - 1) % 365 }
        var gd = days + 1
        val leap = (gy % 4 == 0 && gy % 100 != 0) || gy % 400 == 0
        val ml = intArrayOf(0, 31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var gm = 1
        while (gm <= 12 && gd > ml[gm]) { gd -= ml[gm]; gm++ }
        if (gm > 12) return null
        val out = try { LocalDate.of(gy, gm, gd) } catch (_: Exception) { return null }
        // اسفند ۳۰ در سال غیرکبیسه و مانند آن: برگشت باید همان تاریخ باشد
        return if (fromGregorian(out) == Triple(jy, jm, jd)) out else null
    }

    /** طول ماه شمسی (اسفند کبیسه ۳۰) */
    fun monthLength(jy: Int, jm: Int): Int = when {
        jm <= 6 -> 31
        jm <= 11 -> 30
        else -> if (toGregorian(jy, 12, 30) != null) 30 else 29
    }

    private val monthsFa = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    fun monthName(m: Int) = monthsFa[(m - 1).coerceIn(0, 11)]
}
