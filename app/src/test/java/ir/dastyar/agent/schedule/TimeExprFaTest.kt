package ir.dastyar.agent.schedule

import ir.dastyar.agent.schedule.TimeExprFa.AskKind
import ir.dastyar.agent.schedule.TimeExprFa.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** ۲.۲۸: زمان فارسی (P2) — «الان» ثابت: شنبه ۲۰۲۶-۱۲-۱۹ (۲۸ آذر ۱۴۰۵)، ساعت ۱۸:۰۰ */
class TimeExprFaTest {
    private val now = LocalDateTime.of(2026, 12, 19, 18, 0)
    private fun at(text: String, n: LocalDateTime = now): LocalDateTime {
        val r = TimeExprFa.parse(text, n)
        assertTrue("$text → $r", r is Result.At)
        return (r as Result.At).at
    }
    private fun ask(text: String, n: LocalDateTime = now): AskKind {
        val r = TimeExprFa.parse(text, n)
        assertTrue("$text → $r", r is Result.Ask)
        return (r as Result.Ask).kind
    }

    @Test fun todaySaturday() { assertEquals(DayOfWeek.SATURDAY, now.dayOfWeek) }

    @Test fun tomorrowAt7WithPeriod() {
        assertEquals(LocalDateTime.of(2026, 12, 20, 7, 0), at("فردا ساعت ۷ صبح"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 19, 0), at("فردا ساعت ۷ عصر"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 19, 0), at("فردا ۷ عصر"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 19, 30), at("فردا ساعت هفت و نیم شب"))
        assertEquals(LocalDateTime.of(2026, 12, 21, 16, 0), at("پس‌فردا ساعت ۴ بعد از ظهر"))
        assertEquals(LocalDateTime.of(2026, 12, 21, 16, 0), at("پس فردا ساعت ۱۶"))
    }

    @Test fun ambiguousTomorrow7AsksAmPm() {
        assertEquals(AskKind.AM_PM, ask("فردا ساعت ۷"))
        assertEquals(AskKind.AM_PM, ask("فردا ساعت 8"))
    }

    @Test fun oneToSixWithoutPeriodIsAfternoon() {
        assertEquals(LocalDateTime.of(2026, 12, 20, 16, 0), at("فردا ساعت ۴"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 12, 0), at("فردا ساعت ۱۲"))
    }

    @Test fun onlyHourTodayOrTomorrow() {
        // ۱۸:۰۰؛ «ساعت ۸» → ۸ صبح گذشته، ۲۰:۰۰ امروز
        assertEquals(LocalDateTime.of(2026, 12, 19, 20, 0), at("ساعت ۸"))
        // ساعت ۰۶:۰۰ هر دو هنوز جلوتر → یک سؤال
        assertEquals(AskKind.AM_PM, ask("ساعت ۸", LocalDateTime.of(2026, 12, 19, 6, 0)))
        // ۴ → ۱۶ امروز گذشته → فردا ۱۶
        assertEquals(LocalDateTime.of(2026, 12, 20, 16, 0), at("ساعت ۴"))
        assertEquals(LocalDateTime.of(2026, 12, 19, 21, 15), at("ساعت ۲۱:۱۵"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 6, 30), at("ساعت ۶:۳۰ صبح"))
    }

    @Test fun dayWithoutTimeAsksTime() {
        assertEquals(AskKind.NEED_TIME, ask("فردا"))
        assertEquals(AskKind.NEED_TIME, ask("پنجشنبه"))
        val r = TimeExprFa.parse("فردا", now) as Result.Ask
        assertEquals("فردا ساعت چند؟", r.question)
    }

    @Test fun relative() {
        assertEquals(LocalDateTime.of(2026, 12, 19, 18, 30), at("نیم ساعت دیگه"))
        assertEquals(LocalDateTime.of(2026, 12, 19, 18, 20), at("۲۰ دقیقه دیگه"))
        assertEquals(LocalDateTime.of(2026, 12, 19, 18, 15), at("یه ربع دیگه"))
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), at("یک ساعت و نیم دیگه"))
        assertEquals(LocalDateTime.of(2026, 12, 19, 20, 0), at("دو ساعت بعد"))
        assertTrue((TimeExprFa.parse("نیم ساعت دیگه", now) as Result.At).absolute)
    }

    @Test fun nDaysLater() {
        assertEquals(LocalDateTime.of(2026, 12, 22, 9, 0), at("سه روز دیگه ساعت ۹ صبح"))
        assertEquals(LocalDateTime.of(2026, 12, 26, 10, 0), at("یه هفته دیگه ساعت ۱۰ صبح"))
    }

    @Test fun weekdays() {
        // امروز شنبه؛ پنجشنبه = ۲۴ دسامبر
        assertEquals(LocalDateTime.of(2026, 12, 24, 8, 0), at("پنجشنبه ۸ صبح"))
        assertEquals(LocalDateTime.of(2026, 12, 24, 8, 0), at("پنج شنبه ساعت ۸ صبح"))
        assertEquals(LocalDateTime.of(2026, 12, 22, 17, 0), at("سه‌شنبه ساعت ۵"))
        assertEquals(LocalDateTime.of(2026, 12, 25, 10, 0), at("جمعه ساعت ۱۰ صبح"))
        // «شنبه» وقتی امروز شنبه است و ساعت هنوز نرسیده: یک سؤال
        assertEquals(AskKind.WHICH_DAY, ask("شنبه ساعت ۲۱"))
        // ساعت گذشته: شنبه‌ی بعد
        assertEquals(LocalDateTime.of(2026, 12, 26, 9, 0), at("شنبه ساعت ۹ صبح"))
        assertEquals(LocalDateTime.of(2026, 12, 26, 21, 0), at("شنبه‌ی بعد ساعت ۲۱"))
    }

    @Test fun jalaliDates() {
        // ۵ دی ۱۴۰۵ = ۲۶ دسامبر ۲۰۲۶
        assertEquals(LocalDateTime.of(2026, 12, 26, 10, 0), at("۵ دی ساعت ۱۰ صبح"))
        assertEquals(LocalDateTime.of(2026, 12, 26, 10, 0), at("پنجم دی ماه ساعت ۱۰ صبح"))
        // ۱ فروردین ۱۴۰۶ = ۲۱ مارس ۲۰۲۷
        assertEquals(LocalDateTime.of(2027, 3, 21, 9, 0), at("اول فروردین ساعت ۹ صبح"))
        // ۲۰ آذر گذشته → سال بعد
        assertEquals(2027, at("۲۰ آذر ساعت ۹ صبح").year)
        assertEquals(LocalDate.of(2026, 12, 19), JalaliCal.toGregorian(1405, 9, 28))
        assertNull(JalaliCal.toGregorian(1405, 7, 31))
    }

    @Test fun recurrence() {
        val d = TimeExprFa.parse("هر روز ساعت ۸ صبح", now) as Result.At
        assertEquals(TimeExprFa.Rec.Daily, d.rec)
        assertEquals(LocalDateTime.of(2026, 12, 20, 8, 0), d.at)
        val d2 = TimeExprFa.parse("هر روز ۸", now) as Result.At
        assertEquals(LocalDateTime.of(2026, 12, 20, 8, 0), d2.at)
        val w = TimeExprFa.parse("هر دوشنبه ساعت ۱۰ صبح", now) as Result.At
        assertEquals(TimeExprFa.Rec.Weekly(setOf(DayOfWeek.MONDAY)), w.rec)
        assertEquals(LocalDateTime.of(2026, 12, 21, 10, 0), w.at)
        val w2 = TimeExprFa.parse("دوشنبه‌ها ساعت ۱۰ صبح", now) as Result.At
        assertEquals(TimeExprFa.Rec.Weekly(setOf(DayOfWeek.MONDAY)), w2.rec)
        val n = TimeExprFa.parse("هر شب ساعت ۱۱", now) as Result.At
        assertEquals(LocalDateTime.of(2026, 12, 19, 23, 0), n.at)
    }

    @Test fun pastTimeToday() {
        assertTrue(TimeExprFa.parse("امروز ساعت ۷ صبح", now) is Result.Past)
    }

    @Test fun tonight() {
        assertEquals(LocalDateTime.of(2026, 12, 19, 21, 0), at("امشب ساعت ۹"))
        assertEquals(LocalDateTime.of(2026, 12, 20, 0, 0), at("امشب ساعت ۱۲"))
    }

    @Test fun remainderKeepsTheRest() {
        assertEquals("به سارا زنگ بزن", TimeExprFa.scan("فردا ساعت ۷ به سارا زنگ بزن")!!.remainder)
        assertEquals("به سارا زنگ بزن", TimeExprFa.scan("به سارا فردا ساعت ۷ صبح زنگ بزن")!!.remainder)
        assertEquals("به سارا زنگ بزن", TimeExprFa.scan("برای فردا ساعت ۷ به سارا زنگ بزن")!!.remainder)
        assertEquals("زنگ بزن به سارا", TimeExprFa.scan("زنگ بزن به سارا پنجشنبه ساعت ۵ عصر")!!.remainder)
    }

    @Test fun noTimeWords() {
        assertNull(TimeExprFa.scan("به سارا زنگ بزن"))
        assertNull(TimeExprFa.scan("به مهر زنگ بزن"))
        assertNull(TimeExprFa.scan("به ۰۹۱۲۳۴۵۶۷۸۹ زنگ بزن"))
    }

    @Test fun timeTokens() {
        assertTrue(TimeExprFa.isTimeToken("فردا"))
        assertTrue(TimeExprFa.isTimeToken("بعدازظهر"))
        assertTrue(TimeExprFa.isTimeToken("۴"))
        assertTrue(!TimeExprFa.isTimeToken("۰۹۱۲۳۴۵۶۷۸۹"))
        assertTrue(!TimeExprFa.isTimeToken("سارا"))
    }

    @Test fun recurrenceCodec() {
        val r = Recurrence.weekly(DayOfWeek.THURSDAY, DayOfWeek.MONDAY)
        assertEquals("WEEKLY:MON,THU", r.encode())
        assertEquals(r, Recurrence.decode(r.encode()))
        assertEquals(Recurrence.DAILY, Recurrence.decode("DAILY"))
        assertEquals(Recurrence.NONE, Recurrence.decode("garbage"))
    }
}
