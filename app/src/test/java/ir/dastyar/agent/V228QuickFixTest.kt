package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * ۲.۲۸ گام ۱: باگ‌های probe ممیزی (بخش ۰.۳) به‌صورت تست رگرسیون.
 * «الان» = شنبه ۲۰۲۶-۱۲-۱۹ ساعت ۱۸:۰۰ (فردا یکشنبه، پنجشنبه ۵ روز بعد).
 */
class V228QuickFixTest {
    private val now = LocalDateTime.of(2026, 12, 19, 18, 0)
    private fun fast(t: String, n: LocalDateTime = now) = FastIntent.parse(t, n.hour, n.minute, n)

    @Test fun thursdayAlarmIsNotSilentlyToday() {
        // قبلاً: Alarm(8, 0) برای همین فردا/امروز
        val r = fast("پنجشنبه ساعت ۸ صبح بیدارم کن")
        assertTrue("$r", r is FastIntent.Intent.AlarmLater)
        assertEquals(8, (r as FastIntent.Intent.AlarmLater).hour)
    }

    @Test fun thursdayAlarmWhenThursdayIsTomorrow() {
        // چهارشنبه ۲۰۲۶-۱۲-۲۳ ساعت ۲۲: پنجشنبه ۸ صبح ۱۰ ساعت بعد است → آلارم عادی درست است
        assertEquals(FastIntent.Intent.Alarm(8, 0), fast("پنجشنبه ساعت ۸ صبح بیدارم کن", LocalDateTime.of(2026, 12, 23, 22, 0)))
    }

    @Test fun dailyAlarmBecomesRepeating() {
        // قبلاً: یک‌باره
        assertEquals(FastIntent.Intent.Alarm(8, 0, (1..7).toList()), fast("هر روز ساعت ۸ صبح آلارم بذار"))
        assertEquals(FastIntent.Intent.Alarm(8, 0, (1..7).toList()), fast("هر روز ۸ آلارم بذار"))
        // دوشنبه = Calendar.MONDAY (۲)
        assertEquals(FastIntent.Intent.Alarm(10, 0, listOf(2)), fast("هر دوشنبه ساعت ۱۰ صبح آلارم بذار"))
    }

    @Test fun threeDaysLaterIsNotTonight() {
        // قبلاً: Alarm(21, 0) همین امروز
        val r = fast("سه روز دیگه ساعت ۹ آلارم بذار")
        assertTrue("$r", r is FastIntent.Intent.AlarmLater)
        assertEquals(9, (r as FastIntent.Intent.AlarmLater).hour)
        assertTrue(FastIntent.alarmLaterReply(r).first.contains("نمی‌تونم مستقیم"))
    }

    @Test fun tomorrowMorningAlarm() {
        // ۱۸:۰۰ → فردا ۸ صبح ۱۴ ساعت بعد: آلارم عادی ۸:۰۰ (نه ۲۰:۰۰)
        assertEquals(FastIntent.Intent.Alarm(8, 0), fast("فردا ساعت ۸ بیدارم کن"))
        // ۰۶:۰۰ → فردا ۸ صبح ۲۶ ساعت بعد: اپ ساعت امروز ۸ را می‌گذاشت → صادقانه نه
        assertTrue(fast("فردا ساعت ۸ صبح بیدارم کن", LocalDateTime.of(2026, 12, 19, 6, 0)) is FastIntent.Intent.AlarmLater)
    }

    @Test fun plainAlarmsUnchanged() {
        assertEquals(FastIntent.Intent.Alarm(7, 0), FastIntent.parse("آلارم ساعت ۷ صبح بذار", 22, 0))
        assertEquals(FastIntent.Intent.Alarm(19, 0), FastIntent.parse("آلارم ساعت ۷ بذار", 13, 0))
        assertEquals(FastIntent.Intent.Timer(300), FastIntent.parse("تایمر ۵ دقیقه"))
    }

    @Test fun alarmReplyRepeating() {
        assertTrue(FastIntent.alarmReply(8, 0, (1..7).toList()).first.contains("هر روز"))
        assertTrue(FastIntent.alarmReply(10, 0, listOf(2)).first.contains("هر دوشنبه"))
    }

    @Test fun callParserDoesNotFoldTimeIntoName() {
        // قبلاً: who=«سارا فردا» / «سارا امشب» / «سارا بعدازظهر»
        assertNull(CallIntent.parse("به سارا فردا زنگ بزن"))
        assertNull(CallIntent.parse("زنگ بزن به سارا فردا"))
        assertNull(CallIntent.parse("به سارا امشب زنگ بزن"))
        assertNull(CallIntent.parse("زنگ بزن به سارا بعدازظهر"))
        assertNull(CallIntent.parse("به سارا ساعت ۴ زنگ بزن"))
        assertNull(CallIntent.parse("زنگ بزن به سارا ساعت 5"))
        assertNull(CallIntent.parse("به سارا پنجشنبه زنگ بزن"))
    }

    @Test fun callParserStillWorks() {
        assertEquals(CallIntent.Call("سارا", ""), CallIntent.parse("به سارا زنگ بزن"))
        assertEquals(CallIntent.Call("علی رضایی", ""), CallIntent.parse("به علی رضایی زنگ بزن"))
        assertEquals("09123456789", CallIntent.parse("به ۰۹۱۲۳۴۵۶۷۸۹ زنگ بزن")?.who?.let { FaDigits.toLatin(it) })
        // زمان داخل هدفِ تماس هوشمند همان هدف است (نه زمان‌بندی)
        val c = CallIntent.parse("به سارا زنگ بزن و بپرس ساعت ۴ برنامه داره؟")
        assertEquals("سارا", c?.who)
        assertTrue(c!!.smart)
    }
}
