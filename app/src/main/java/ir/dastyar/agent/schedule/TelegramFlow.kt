package ir.dastyar.agent.schedule

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * ۲.۲۹.۱: پیام زمان‌بندی‌شده با قابلیت خودِ تلگرام («Schedule message»)، همان لحظه‌ی ساخت و با حضور کاربر (منطق خالص، با تست).
 *
 * ولورا سر وقت کاری نمی‌کند: پیام در سرور تلگرام زمان‌بندی می‌شود و در «کارهای زمان‌بندی‌شده» فقط سابقه («سپرده به تلگرام») می‌ماند.
 * «ثبت شد» فقط وقتی گفته می‌شود که (۱) دکمه‌ی تأیید تلگرام همان تاریخ و ساعت را نشان داد، (۲) بعد از زدنش متن از کادر پیام رفت و
 * (۳) نشانه‌ی «پیام‌های زمان‌بندی‌شده» (آیکون تقویم) در چت دیده شد. وگرنه صادقانه گزارش و متن در کادر پیام می‌ماند.
 * برچسب‌های تلگرام فارسی یا انگلیسی‌اند؛ هر دو.
 */
object TelegramFlow {
    /** ترتیب ترجیح: تلگرام رسمی، نسخه‌ی وب‌سایت، Plus، Telegram X */
    val PACKAGES = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus", "org.thunderdog.challegram")

    fun pickPackage(installed: (String) -> Boolean): String? = PACKAGES.firstOrNull(installed)

    /** باز کردن چت: نام کاربری ⇒ tg://resolve?domain=؛ وگرنه شماره‌ی بین‌المللی ⇒ tg://resolve?phone=؛ وگرنه null (جست‌وجو در تلگرام) */
    fun chatUri(username: String?, phone: String?): String? {
        val u = username?.trim()?.removePrefix("@")?.takeIf { Regex("[A-Za-z][A-Za-z0-9_]{3,31}").matches(it) }
        if (u != null) return "tg://resolve?domain=$u"
        val d = phone?.let { ir.dastyar.agent.PhoneUtil.international(it) }?.filter { it.isDigit() }?.takeIf { it.length >= 8 }
        return d?.let { "tg://resolve?phone=$it" }
    }

    private fun n(s: String?): String = ir.dastyar.agent.FaText.base(s.orEmpty()).replace("\u200c", "").replace(" ", "").lowercase()

    private val sendL = listOf("send", "ارسال", "فرستادن", "بفرست")
    private val scheduleL = listOf("schedulemessage", "sendlater", "زمانبندیپیام", "ارسالزمانبندیشده", "ارسالزمانبندی", "زمانبندیارسال", "پیامزمانبندیشده", "ارسالدرزمانمشخص")
    private val scheduledL = listOf("scheduledmessages", "scheduledmessage", "پیامهایزمانبندیشده", "پیامزمانبندیشده", "زمانبندیشدهها", "پیامهایبرنامهریزیشده")
    private val searchL = listOf("search", "جستجو", "جستوجو")

    fun isSendButton(desc: String?): Boolean = n(desc).let { d -> d.isNotEmpty() && sendL.any { d == it || d.startsWith(it) && d.length <= it.length + 2 } }
    fun isScheduleItem(text: String?): Boolean = n(text).let { t -> t.isNotEmpty() && scheduleL.any { t.contains(it) } }
    fun isScheduledIndicator(text: String?): Boolean = n(text).let { t -> t.isNotEmpty() && scheduledL.any { t.contains(it) } }
    fun isSearch(desc: String?): Boolean = n(desc).let { d -> d.isNotEmpty() && searchL.any { d == it } }

    /** عنوان چتِ باز همان مخاطب است؟ (پیش از نوشتن هیچ متنی؛ متن هرگز در چت اشتباه نوشته نمی‌شود) */
    fun titleMatches(screenTexts: List<String>, contactName: String): Boolean {
        val words = ir.dastyar.agent.ContactMatch.base(contactName).split(' ').filter { it.length >= 2 }
        if (words.isEmpty()) return false
        val joined = contactName.let { ir.dastyar.agent.ContactMatch.base(it).replace(" ", "") }
        return screenTexts.any { t -> val b = ir.dastyar.agent.ContactMatch.base(t); b.replace(" ", "").contains(joined) || words.all { b.contains(it) } }
    }

    // ───── دکمه‌ی تأیید پنجره‌ی زمان‌بندی: «Send on Dec 26 at 08:00»، «Send today at 20:00»، «ارسال امروز در ۲۰:۰۰»
    data class Shown(val date: LocalDate, val hour: Int, val minute: Int)

    private val enMonths = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val faGregMonths = listOf("ژانویه", "فوریه", "مارس", "آوریل", "مه", "ژوئن", "ژوئیه", "اوت", "سپتامبر", "اکتبر", "نوامبر", "دسامبر")
    private val faGregAlt = mapOf("اپریل" to 4, "می" to 5, "جون" to 6, "جولای" to 7, "ژوییه" to 7, "آگوست" to 8, "اگوست" to 8, "اوت" to 8, "سپتامبر" to 9, "نوامبر" to 11, "دسامبر" to 12, "فبریه" to 2)
    private val jalaliMonths = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

    /** متن دکمه را به تاریخ و ساعت تبدیل می‌کند (null اگر فهمیده نشد ⇒ ادامه نمی‌دهیم) */
    fun parseButton(text: String?, today: LocalDate): Shown? {
        val t0 = ir.dastyar.agent.FaDigits.toLatin(text.orEmpty()).replace('\u200c', ' ')
        val t = t0.lowercase()
        val tm = Regex("(\\d{1,2})[:٫.](\\d{2})(?:\\s*(am|pm|ق\\.?\\s?ظ|ب\\.?\\s?ظ|صبح|عصر|شب|بعدازظهر))?").findAll(t).lastOrNull() ?: return null
        var h = tm.groupValues[1].toInt(); val m = tm.groupValues[2].toInt()
        val ap = tm.groupValues[3]
        if (ap.isNotEmpty()) {
            val pm = ap == "pm" || ap.startsWith("ب") || ap == "عصر" || ap == "شب" || ap == "بعدازظهر"
            if (pm && h < 12) h += 12; if (!pm && h == 12) h = 0
        }
        if (h !in 0..23 || m !in 0..59) return null
        val beforeTime = t.substring(0, tm.range.first)
        val date: LocalDate = when {
            Regex("today|امروز").containsMatchIn(beforeTime) -> today
            Regex("tomorrow|فردا").containsMatchIn(beforeTime) -> today.plusDays(1)
            else -> dateOf(beforeTime, today) ?: return null
        }
        return Shown(date, h, m)
    }

    private fun dateOf(s: String, today: LocalDate): LocalDate? {
        val day = Regex("(?<!\\d)(\\d{1,2})(?!\\d)").findAll(s).map { it.value.toInt() }.firstOrNull { it in 1..31 } ?: return null
        val yearM = Regex("(?<!\\d)(\\d{4})(?!\\d)").find(s)?.value?.toInt()
        jalaliMonths.indexOfFirst { s.contains(it) }.takeIf { it >= 0 }?.let { jm ->
            val jy0 = JalaliCal.fromGregorian(today).first
            for (jy in listOfNotNull(yearM, jy0, jy0 + 1)) JalaliCal.toGregorian(jy, jm + 1, day)?.let { if (!it.isBefore(today)) return it }
            return null
        }
        val month = enMonths.indexOfFirst { Regex("\\b$it").containsMatchIn(s) }.takeIf { it >= 0 }?.plus(1)
            ?: faGregMonths.withIndex().sortedByDescending { it.value.length }.firstOrNull { s.contains(it.value) }?.index?.plus(1)
            ?: faGregAlt.entries.firstOrNull { s.contains(it.key) }?.value ?: return null
        for (y in listOfNotNull(yearM, today.year, today.year + 1)) {
            val d = try { LocalDate.of(y, month, day) } catch (_: Exception) { null } ?: continue
            if (!d.isBefore(today)) return d
        }
        return null
    }

    /** دکمه دقیقاً همان زمانِ خواسته‌شده را نشان می‌دهد؟ */
    fun matches(shown: Shown?, target: LocalDateTime): Boolean =
        shown != null && shown.date == target.toLocalDate() && shown.hour == target.hour && shown.minute == target.minute

    /** چند قدم (و به کدام سو) هر چرخ باید بچرخد: روز، ساعت، دقیقه (مثبت = جلو) */
    data class Steps(val days: Int, val hours: Int, val minutes: Int)
    fun steps(shown: Shown, target: LocalDateTime): Steps =
        Steps(java.time.temporal.ChronoUnit.DAYS.between(shown.date, target.toLocalDate()).toInt(), target.hour - shown.hour, target.minute - shown.minute)

    /** پیش‌شرط‌ها پیش از کارت تأیید: (کد، متن صادقانه) یا null اگر می‌شود */
    enum class Block { NOT_INSTALLED, LOCKED, NO_TEXT, REPEATING, TOO_SOON, TOO_FAR, NO_ACCESSIBILITY }
    fun precheck(pkg: String?, locked: Boolean, text: String, repeating: Boolean, at: LocalDateTime, now: LocalDateTime, a11y: Boolean): Block? = when {
        text.isBlank() -> Block.NO_TEXT
        repeating -> Block.REPEATING
        pkg == null -> Block.NOT_INSTALLED
        !a11y -> Block.NO_ACCESSIBILITY
        locked -> Block.LOCKED
        java.time.Duration.between(now, at).toMinutes() < 2 -> Block.TOO_SOON
        java.time.Duration.between(now, at).toDays() >= 365 -> Block.TOO_FAR
        else -> null
    }

    fun blockText(b: Block): String = when (b) {
        Block.NO_TEXT -> "NEED_TEXT: متن پیام تلگرام معلوم نیست؛ با ask_user بپرس چه بنویسم."
        Block.REPEATING -> "UNSUPPORTED: «زمان‌بندی پیام» تلگرام فقط یک‌باره است (تکرار ندارد)؛ چیزی ثبت نشد. صادقانه بگو و پیشنهاد بده یک‌باره باشد."
        Block.NOT_INSTALLED -> "NOT_INSTALLED: تلگرام روی گوشی نصب نیست؛ چیزی زمان‌بندی نشد."
        Block.NO_ACCESSIBILITY -> "NEED_PERMISSION: سرویس دسترسی‌پذیری ولورا خاموش است؛ بدون آن نمی‌شود در تلگرام زمان‌بندی کرد."
        Block.LOCKED -> "LOCKED: گوشی قفل است؛ زمان‌بندی در تلگرام همین الان و با گوشیِ باز انجام می‌شود. از کاربر بخواه قفل را باز کند و دوباره بگوید."
        Block.TOO_SOON -> "PAST: این زمان کمتر از دو دقیقه‌ی دیگر است؛ زمان‌بندی تلگرام نمی‌شود. بپرس همین الان بفرستم یا زمان دیگری بگوید."
        Block.TOO_FAR -> "TOO_FAR: تلگرام فقط تا یک سال بعد زمان‌بندی می‌کند."
    }

    /** مرحله‌ای که شکست خورد ⇒ متن صادقانه برای مدل/کاربر */
    enum class Stage { OPEN_CHAT, WRONG_CHAT, TYPE_TEXT, SEND_BUTTON, MENU, PICKER, CONFIRM, VERIFY }
    fun failText(stage: Stage, textLeft: Boolean): String {
        val what = when (stage) {
            Stage.OPEN_CHAT -> "چت این مخاطب در تلگرام باز نشد (شاید شماره‌اش در تلگرام نیست یا پیدا نشد)"
            Stage.WRONG_CHAT -> "چتی که باز شد مال همین مخاطب نبود؛ برای امنیت چیزی ننوشتم"
            Stage.TYPE_TEXT -> "نوشتن متن در کادر پیام تلگرام ممکن نشد"
            Stage.SEND_BUTTON -> "دکمه‌ی ارسال تلگرام پیدا نشد"
            Stage.MENU -> "گزینه‌ی «زمان‌بندی پیام» بعد از لمس طولانی ارسال پیدا نشد"
            Stage.PICKER -> "تنظیم تاریخ/ساعت در پنجره‌ی زمان‌بندی تلگرام ممکن نشد"
            Stage.CONFIRM -> "دکمه‌ی تأیید زمان‌بندی تلگرام زده نشد"
            Stage.VERIFY -> "بعد از تأیید، نشانه‌ی «پیام‌های زمان‌بندی‌شده» در چت دیده نشد؛ نمی‌توانم بگویم ثبت شد"
        }
        return "TELEGRAM_FAILED: $what؛ پیام زمان‌بندی نشد." + (if (textLeft) " متن در کادر پیام تلگرام مانده تا خودت بفرستی یا زمان‌بندی کنی." else "") +
            " صادقانه همین را بگو؛ نگو زمان‌بندی شد."
    }
}
