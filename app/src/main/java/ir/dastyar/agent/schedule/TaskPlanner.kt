package ir.dastyar.agent.schedule

import ir.dastyar.agent.CallGuard
import ir.dastyar.agent.CallIntent
import ir.dastyar.agent.FaDigits
import ir.dastyar.agent.LocalFacts
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * ۲.۲۸ (P2): تشخیص محلی «تماسِ آینده» پیش از localFast/localCall (منطق خالص).
 * زمانِ بعد از فعل هدف («… و بپرس ساعت ۴ برنامه داره؟») مال هدف است، نه زمان‌بندی؛ پس فقط بخش پیش از فعل هدف بررسی می‌شود.
 */
object ScheduleIntent {
    data class Parsed(val call: CallIntent.Call, val found: TimeExprFa.Found, val result: TimeExprFa.Result)

    private val goalVerbs = setOf("بپرس", "بپرسی", "بپرسید", "بگو", "بگی", "بگید", "بگین", "سوال", "سئوال", "یاداوری", "یادآوری", "هماهنگ", "رزرو",
        "تشکر", "عذرخواهی", "دعوت", "پیگیری", "ببین", "ازش", "بهش")
    private val callWords = setOf("زنگ", "تماس")

    fun parse(text: String, now: LocalDateTime): Parsed? {
        val t = TimeExprFa.tokens(text)
        val v = t.indexOfFirst { it in callWords }
        if (v < 0) return null
        val g = (v + 1 until t.size).firstOrNull { t[it] in goalVerbs } ?: t.size
        val prefix = t.subList(0, g).joinToString(" ")
        val suffix = t.subList(g, t.size).joinToString(" ")
        if (!CallGuard.explicitCommand(prefix)) return null
        val f = TimeExprFa.scan(prefix) ?: return null
        val rest = (f.remainder + " " + suffix).trim()
        val call = CallIntent.parse(rest) ?: return null
        return Parsed(call, f, TimeExprFa.resolve(f, now))
    }

    /** جواب سؤال زمان («عصر»، «ساعت ۵»، «فردا ۱۰ صبح») همراه کلمه‌های زمانِ درخواست اول */
    fun followUp(found: TimeExprFa.Found, answer: String, now: LocalDateTime): Pair<TimeExprFa.Found, TimeExprFa.Result>? {
        val a = TimeExprFa.scan(answer) ?: return null
        // جواب فقط زمان باشد (حداکثر چند کلمه‌ی اضافه)، نه یک دستور تازه
        if (a.remainder.split(' ').count { it.isNotBlank() && it !in setOf("لطفا", "دیگه", "باشه", "آره", "اره", "نه", "همون", "بذار", "بزن") } > 2) return null
        val combined = TimeExprFa.scan(found.timeText + " " + a.timeText) ?: return null
        return combined to TimeExprFa.resolve(combined, now)
    }
}

/** ۲.۲۸ (P2): ساختن پیش‌نویس، کارت تأیید و جواب (منطق خالص) */
object TaskPlanner {
    data class Card(val text: String, val speech: String, val desc: String, val detail: String)

    fun draft(call: CallIntent.Call, params: CallParams, at: TimeExprFa.Result.At, zone: ZoneId, exact: Boolean, actor: Actor, source: String): TaskDraft {
        val absMs = if (at.absolute) ZonedDateTime.of(at.at, zone).toInstant().toEpochMilli() else null
        return TaskDraft(
            op = if (call.smart) OpType.SMART_CALL else OpType.CALL,
            params = params.copy(goal = call.goal),
            zoneId = zone.id, firstDate = at.at.toLocalDate(), wall = at.at.toLocalTime(),
            anchor = if (at.absolute) Anchor.ABSOLUTE else Anchor.WALL,
            recurrence = Recurrence.of(at.rec), absoluteAt = absMs,
            precision = if (exact) Precision.EXACT else Precision.WINDOW,
            policy = if (params.raw) ConfirmPolicy.ASK_AT_RUN else ConfirmPolicy.PREAUTHORIZED,
            actor = actor, sourceText = source)
    }

    /** «۷:۰۰ صبح» / «۱۹:۳۰ (۷ و نیم عصر)» */
    fun clock(h: Int, m: Int): String {
        val part = when (h) { in 4..11 -> "صبح"; in 12..15 -> "ظهر"; in 16..19 -> "عصر"; else -> "شب" }
        val h12 = (h % 12).let { if (it == 0) 12 else it }
        return "${FaDigits.toFa("%d:%02d".format(h12, m))} $part"
    }

    private fun spokenClock(h: Int, m: Int): String {
        val part = when (h) { in 4..11 -> "صُبح"; in 12..15 -> "ظُهر"; in 16..19 -> "عَصر"; else -> "شَب" }
        val h12 = (h % 12).let { if (it == 0) 12 else it }
        val mm = when (m) { 0 -> ""; 30 -> " و نیم"; 15 -> " و رُبع"; else -> " و ${LocalFacts.words(m)} دَقیقه" }
        return "ساعَتِ ${LocalFacts.words(h12)}$mm $part"
    }

    /** «فردا یکشنبه ۳۰ آذر، ساعت ۷:۰۰ صبح» / «هر روز ساعت ۸:۰۰ صبح» */
    fun whenText(at: LocalDateTime, rec: Recurrence, now: LocalDateTime): String {
        val c = "ساعت ${clock(at.hour, at.minute)}"
        if (rec.kind == Recurrence.Kind.DAILY) return "هر روز $c (اولین بار ${dayText(at, now)})"
        if (rec.kind == Recurrence.Kind.WEEKLY) return "هر " + rec.days.sortedBy { (it.value + 1) % 7 }.joinToString(" و ") { TimeExprFa.weekdayFa(it) } + " $c (اولین بار ${dayText(at, now)})"
        return "${dayText(at, now)}، $c"
    }

    fun dayText(at: LocalDateTime, now: LocalDateTime): String {
        val d = at.toLocalDate(); val today = now.toLocalDate()
        val (_, jm, jd) = JalaliCal.fromGregorian(d)
        val wd = TimeExprFa.weekdayFa(d.dayOfWeek)
        val date = "$wd ${FaDigits.toFa(jd)} ${JalaliCal.monthName(jm)}"
        return when (d) {
            today -> "امروز $date"
            today.plusDays(1) -> "فردا $date"
            today.plusDays(2) -> "پس‌فردا $date"
            else -> date
        }
    }

    private fun spokenWhen(at: LocalDateTime, rec: Recurrence, now: LocalDateTime): String {
        val c = spokenClock(at.hour, at.minute)
        val d = at.toLocalDate(); val today = now.toLocalDate()
        val day = when {
            rec.kind == Recurrence.Kind.DAILY -> "هَر روز"
            rec.kind == Recurrence.Kind.WEEKLY -> "هَر " + rec.days.joinToString(" و ") { TimeExprFa.weekdayFa(it) }
            d == today -> "اِمروز"
            d == today.plusDays(1) -> "فَردا"
            d == today.plusDays(2) -> "پَس‌فَردا"
            else -> TimeExprFa.weekdayFa(d.dayOfWeek) + " " + LocalFacts.words(JalaliCal.fromGregorian(d).third) + "ِ " + JalaliCal.monthName(JalaliCal.fromGregorian(d).second)
        }
        return "$day $c"
    }

    fun card(d: TaskDraft, at: LocalDateTime, now: LocalDateTime, simWarning: Boolean): Card {
        val p = d.params
        val whenT = whenText(at, d.recurrence, now)
        val who = p.label()
        val zone = d.zoneId
        val how = when {
            p.raw -> "سر وقت اعلان می‌آید؛ چون شماره در مخاطب‌ها نیست، باید قفل را باز کنی و «زنگ بزن» را بزنی."
            d.op == OpType.SMART_CALL -> "سر وقت بدون پرسیدن دوباره زنگ می‌زنم (حتی با گوشی قفل). اگر آن موقع تماس هوشمند در دسترس نبود، تماس عادی می‌زنم و خبر می‌دهم که سؤال پرسیده نشد."
            else -> "سر وقت بدون پرسیدن دوباره زنگ می‌زنم، حتی اگر گوشی قفل باشد."
        }
        val goal = if (d.op == OpType.SMART_CALL && p.goal.isNotBlank()) "\nهدف: «${p.goal.take(140)}»" else ""
        val approx = if (d.precision == Precision.WINDOW) "\n⚠ اجازه‌ی «آلارم و یادآور» نیست؛ ممکن است تا ۱۰ دقیقه دیرتر اجرا شود." else ""
        val sim = if (simWarning) "\n⚠ سیم‌کارت پیش‌فرض تماس تنظیم نیست؛ آن موقع خودکار زنگ نمی‌زنم و فقط خبر می‌دهم." else ""
        val text = "زمان‌بندی تماس\n$who\n$whenT ($zone)$goal\n$how$approx$sim"
        val speech = "${spokenWhen(at, d.recurrence, now)} بِه ${if (p.raw) "این شُماره" else p.name} زَنگ بِزَنَم؟"
        return Card(text, speech, "زمان‌بندی تماس با ${if (p.raw) "شماره" else p.name}", text.substringAfter('\n'))
    }

    fun reply(d: TaskDraft, at: LocalDateTime, now: LocalDateTime, exact: Boolean): Pair<String, String> {
        val p = d.params
        val whoT = if (p.raw) FaDigits.toFa(p.number) else p.name
        val base = if (p.raw) "باشه، ${whenText(at, d.recurrence, now)} یادت می‌ندازم به $whoT زنگ بزنی (برای شماره‌ی ناشناس باید خودت لمس کنی)."
            else if (d.op == OpType.SMART_CALL) "باشه، ${whenText(at, d.recurrence, now)} به $whoT زنگ می‌زنم و خودم می‌پرسم."
            else "باشه، ${whenText(at, d.recurrence, now)} به $whoT زنگ می‌زنم."
        val warn = if (!exact) " اجازه‌ی آلارم دقیق نیست، پس ممکنه تا ۱۰ دقیقه دیرتر بشه؛ از «کارهای زمان‌بندی‌شده» در تنظیمات اجازه بده." else ""
        val sp = "باشه، ${spokenWhen(at, d.recurrence, now)} ${if (p.raw) "یادِت می‌اَندازَم" else "زَنگ می‌زَنَم"}."
        return base + warn to sp
    }
}
