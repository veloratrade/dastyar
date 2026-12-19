package ir.dastyar.agent.schedule

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** ۲.۲۸: تکرار کار (منطق خالص). ذخیره: NONE | DAILY | WEEKLY:MON,THU */
data class Recurrence(val kind: Kind, val days: Set<DayOfWeek> = emptySet()) {
    enum class Kind { NONE, DAILY, WEEKLY }

    fun encode(): String = when (kind) {
        Kind.NONE -> "NONE"
        Kind.DAILY -> "DAILY"
        Kind.WEEKLY -> "WEEKLY:" + days.sortedBy { it.value }.joinToString(",") { it.name.take(3) }
    }

    val repeating get() = kind != Kind.NONE

    companion object {
        val NONE = Recurrence(Kind.NONE)
        val DAILY = Recurrence(Kind.DAILY)
        fun weekly(vararg d: DayOfWeek) = Recurrence(Kind.WEEKLY, d.toSet())

        fun decode(s: String?): Recurrence {
            val v = s.orEmpty().trim()
            return when {
                v == "DAILY" -> DAILY
                v.startsWith("WEEKLY:") -> {
                    val days = v.removePrefix("WEEKLY:").split(',').mapNotNull { c -> DayOfWeek.values().firstOrNull { it.name.take(3) == c.trim() } }.toSet()
                    if (days.isEmpty()) NONE else Recurrence(Kind.WEEKLY, days)
                }
                else -> NONE
            }
        }

        fun of(r: TimeExprFa.Rec): Recurrence = when (r) {
            is TimeExprFa.Rec.Weekly -> Recurrence(Kind.WEEKLY, r.days)
            TimeExprFa.Rec.Daily -> DAILY
            else -> NONE
        }

        /**
         * occurrence بعدی (زمان دیواری محلی) که **بعد از** [after] است و از [firstDate] زودتر نیست.
         * NONE: همان firstDate+wall اگر هنوز بعد از after است، وگرنه null.
         */
        fun next(r: Recurrence, firstDate: LocalDate, wall: LocalTime, after: LocalDateTime): LocalDateTime? {
            val start = LocalDateTime.of(firstDate, wall)
            if (r.kind == Kind.NONE) return if (start.isAfter(after)) start else null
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

    private val monthsFa = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    fun monthName(m: Int) = monthsFa[(m - 1).coerceIn(0, 11)]
}
