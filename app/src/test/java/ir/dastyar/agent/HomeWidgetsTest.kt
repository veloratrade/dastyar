package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** ۲.۲۶ (#7): ابزارک‌های خانه — ساعت و زنگ با ارقام فارسی، هوا، آهنگ، میان‌برها. */
class HomeWidgetsTest {
    private val tz = TimeZone.getTimeZone("Asia/Tehran")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = Calendar.getInstance(tz).apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis

    @Test fun clockUsesPersianDigits() {
        assertEquals("۰۷:۰۵", HomeWidgets.clock(7, 5))
        assertEquals("۲۳:۵۹", HomeWidgets.clock(23, 59))
    }

    @Test fun nextAlarmLabel() {
        val now = at(2026, 12, 19, 22, 0)   // شنبه
        assertEquals("فردا ۷:۰۰", HomeWidgets.alarmLabel(now, at(2026, 12, 20, 7, 0), tz))
        assertEquals("امروز ۲۳:۳۰", HomeWidgets.alarmLabel(now, at(2026, 12, 19, 23, 30), tz))
        assertEquals("سه‌شنبه ۶:۱۵", HomeWidgets.alarmLabel(now, at(2026, 12, 22, 6, 15), tz))
        assertEquals(HomeWidgets.NO_ALARM, HomeWidgets.alarmLabel(now, null, tz))
    }

    @Test fun parsesOpenMeteo() {
        val geo = HomeWidgets.parseGeocode("""{"results":[{"name":"تهران","latitude":35.69,"longitude":51.42}]}""")!!
        assertEquals(35.69, geo.first, 1e-6); assertEquals("تهران", geo.third)
        assertNull(HomeWidgets.parseGeocode("""{"generationtime_ms":0.3}"""))
        val wx = HomeWidgets.parseCurrent("""{"current":{"temperature_2m":-3.6,"weather_code":71,"is_day":0}}""")!!
        assertEquals(-4, wx.tempC); assertEquals("برفی", wx.label); assertEquals("−۴°", wx.tempFa)
        assertNull(HomeWidgets.parseCurrent("garbage"))
        assertTrue(HomeWidgets.forecastUrl(35.6892, 51.389).contains("latitude=35.6892&longitude=51.3890"))
        assertTrue(HomeWidgets.geocodeUrl("").contains("name=%D8%AA%D9%87%D8%B1%D8%A7%D9%86"))
    }

    @Test fun nowPlaying() {
        assertEquals("آهنگ آرام", HomeWidgets.nowPlaying(true, "آهنگ آرام", true, true)!!.title)
        assertEquals(false, HomeWidgets.nowPlaying(false, "", false, true)!!.own)
        assertNull(HomeWidgets.nowPlaying(false, "", false, false))
    }

    @Test fun shortcutsCallMusicAlarmMessage() {
        assertEquals(listOf("تماس", "آهنگ", "زنگ", "پیام"), HomeWidgets.Shortcut.values().map { it.fa })
        assertTrue(HomeWidgets.shortcutRunsDirectly(HomeWidgets.Shortcut.MUSIC))
        HomeWidgets.Shortcut.values().forEach { s ->
            val r = HomeWidgets.shortcutRequest(s); val c = HomeWidgets.shortcutCursor(s)
            assertTrue(c in 0..r.length)
            // میان‌بر کار درستی را نشان می‌دهد
            assertEquals(s.kind, Suggestions.kindOf(r.replace("  ", " مامان ")))
        }
    }
}
