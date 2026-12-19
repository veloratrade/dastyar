package ir.dastyar.agent

import java.util.Calendar
import java.util.TimeZone

/**
 * 2.26 (#7): منطق خالص ابزارک‌های صفحه‌ی خانه به سبک آیفون (بدون اندروید، با تست):
 * ساعت با ارقام فارسی، زنگ بعدی («فردا ۷:۰۰»)، هوا (Open-Meteo، بدون کلید و بدون اجازه‌ی مکان؛ شهر از تنظیمات)،
 * آهنگ در حال پخش، و میان‌برهای تماس / آهنگ / زنگ / پیام.
 */
object HomeWidgets {
    private val WEEKDAYS = arrayOf("یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه")

    fun two(n: Int) = if (n < 10) "0$n" else "$n"

    /** «۰۷:۰۵» */
    fun clock(hour: Int, minute: Int): String = FaDigits.toFa("${two(hour)}:${two(minute)}")

    /** «۷:۰۵» (زنگ) */
    fun shortTime(hour: Int, minute: Int): String = FaDigits.toFa("$hour:${two(minute)}")

    /** زنگ بعدی: «امروز ۷:۰۰» / «فردا ۷:۰۰» / «دوشنبه ۷:۰۰»؛ بدون زنگ: «زنگی تنظیم نشده» */
    fun alarmLabel(nowMs: Long, triggerMs: Long?, tz: TimeZone = TimeZone.getDefault()): String {
        if (triggerMs == null || triggerMs <= 0L) return NO_ALARM
        val now = Calendar.getInstance(tz).apply { timeInMillis = nowMs }
        val at = Calendar.getInstance(tz).apply { timeInMillis = triggerMs }
        val days = dayIndex(at) - dayIndex(now)
        val time = shortTime(at.get(Calendar.HOUR_OF_DAY), at.get(Calendar.MINUTE))
        val day = when {
            days <= 0 -> "امروز"
            days == 1L -> "فردا"
            days < 7 -> WEEKDAYS[at.get(Calendar.DAY_OF_WEEK) - 1]
            else -> "${FaDigits.toFa(days.toInt())} روز دیگر"
        }
        return "$day $time"
    }

    const val NO_ALARM = "زنگی تنظیم نشده"

    private fun dayIndex(c: Calendar): Long {
        val y = c.get(Calendar.YEAR).toLong(); val d = c.get(Calendar.DAY_OF_YEAR).toLong()
        return y * 400 + d
    }

    // ───── هوا (Open-Meteo)
    data class Weather(val tempC: Int, val code: Int, val isDay: Boolean) {
        val label: String get() = weatherFa(code)
        val icon: String get() = weatherIcon(code, isDay)
        val tempFa: String get() = FaDigits.toFa(tempC.toString()).replace("-", "−") + "°"
    }

    const val DEFAULT_CITY = "تهران"

    fun geocodeUrl(city: String): String =
        "https://geocoding-api.open-meteo.com/v1/search?count=1&language=fa&format=json&name=" + java.net.URLEncoder.encode(city.trim().ifBlank { DEFAULT_CITY }, "UTF-8")

    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${"%.4f".format(java.util.Locale.US, lat)}&longitude=${"%.4f".format(java.util.Locale.US, lon)}&current=temperature_2m,weather_code,is_day&timezone=auto"

    /** نتیجه‌ی جست‌وجوی شهر: (عرض، طول، نام) */
    fun parseGeocode(json: String): Triple<Double, Double, String>? = try {
        val r = org.json.JSONObject(json).optJSONArray("results")?.optJSONObject(0)
        if (r == null || !r.has("latitude")) null else Triple(r.getDouble("latitude"), r.getDouble("longitude"), r.optString("name"))
    } catch (_: Exception) { null }

    fun parseCurrent(json: String): Weather? = try {
        val c = org.json.JSONObject(json).optJSONObject("current")
        if (c == null || !c.has("temperature_2m")) null
        else Weather(Math.round(c.getDouble("temperature_2m")).toInt(), c.optInt("weather_code", 0), c.optInt("is_day", 1) == 1)
    } catch (_: Exception) { null }

    /** کدهای WMO به فارسی */
    fun weatherFa(code: Int): String = when (code) {
        0 -> "صاف"
        1, 2 -> "کمی ابری"
        3 -> "ابری"
        45, 48 -> "مه"
        51, 53, 55, 56, 57 -> "نم‌نم باران"
        61, 63, 65, 66, 67, 80, 81, 82 -> "بارانی"
        71, 73, 75, 77, 85, 86 -> "برفی"
        95, 96, 99 -> "رعد و برق"
        else -> "—"
    }

    fun weatherIcon(code: Int, day: Boolean): String = when (code) {
        0 -> if (day) "☀️" else "🌙"
        1, 2 -> if (day) "🌤️" else "☁️"
        3 -> "☁️"
        45, 48 -> "🌫️"
        in 51..67, 80, 81, 82 -> "🌧️"
        in 71..77, 85, 86 -> "❄️"
        95, 96, 99 -> "⛈️"
        else -> "🌡️"
    }

    /** نگه داشتن هوا: ۳۰ دقیقه */
    const val WEATHER_TTL_MS = 30 * 60_000L

    // ───── آهنگ در حال پخش
    data class NowPlaying(val title: String, val playing: Boolean, val own: Boolean)

    /** پخش‌کننده‌ی خود ولورا اسم آهنگ را دارد؛ اپ دیگر فقط «در حال پخش». */
    fun nowPlaying(ownActive: Boolean, ownTitle: String, ownPlaying: Boolean, otherMusicActive: Boolean): NowPlaying? = when {
        ownActive -> NowPlaying(ownTitle.ifBlank { "آهنگ گوشی" }, ownPlaying, own = true)
        otherMusicActive -> NowPlaying("در حال پخش در برنامه‌ی دیگر", true, own = false)
        else -> null
    }

    // ───── میان‌برها: تماس، آهنگ، زنگ، پیام
    enum class Shortcut(val fa: String, val kind: TaskKind) {
        CALL("تماس", TaskKind.CALL), MUSIC("آهنگ", TaskKind.MUSIC), ALARM("زنگ", TaskKind.ALARM), MESSAGE("پیام", TaskKind.MESSAGE)
    }

    /** آهنگ مستقیم اجرا می‌شود؛ بقیه جمله‌ی نیمه‌کاره در نوار پایین می‌گذارند تا کاربر تمامش کند (یا با صدا بگوید). */
    fun shortcutRequest(s: Shortcut): String = when (s) {
        Shortcut.MUSIC -> "یه آهنگ از آهنگ‌های گوشی پخش کن"
        Shortcut.CALL -> "به  زنگ بزن"
        Shortcut.ALARM -> "برای ساعت  زنگ بذار"
        Shortcut.MESSAGE -> "به  پیام بده که "
    }

    fun shortcutRunsDirectly(s: Shortcut) = s == Shortcut.MUSIC

    /** جای مکان‌نما در جمله‌ی نیمه‌کاره (بعد از اولین «به »/«ساعت ») */
    fun shortcutCursor(s: Shortcut): Int {
        val r = shortcutRequest(s)
        return when (s) {
            Shortcut.ALARM -> r.indexOf("ساعت ") + "ساعت ".length
            Shortcut.MUSIC -> r.length
            else -> r.indexOf("به ") + "به ".length
        }
    }
}
