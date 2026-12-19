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

    /**
     * ۲.۲۸.۱: نتیجه‌ی کامل تشخیص یک نوبت (برای لاگ [schedule] فقط شناسه‌ی الگوها و تصمیم؛ نه اسم، نه شماره، نه متن)
     * @param immediate تماس همین الان (بی زمان)
     * @param sim انتخاب سیم داخل خود درخواست («… با سیم دو»)
     */
    data class Analysis(val parsed: Parsed?, val immediate: CallIntent.Call?, val sim: ir.dastyar.agent.SimChoice.Ref?, val pats: List<String>, val decision: String) {
        fun logLine(): String = "parse pats=${pats.ifEmpty { listOf("-") }.joinToString(",")} decision=$decision"
    }

    private val goalVerbs = setOf("بپرس", "بپرسی", "بپرسید", "بگو", "بگی", "بگید", "بگین", "سوال", "سئوال", "یاداوری", "یادآوری", "هماهنگ", "رزرو",
        "تشکر", "عذرخواهی", "دعوت", "پیگیری", "ببین", "ازش", "بهش")
    private val callWords = setOf("زنگ", "تماس")
    private val negation = setOf("نزن", "نزنی", "نگیر", "نگیری", "نکن", "بیخیال", "ولش", "لغو", "کنسل")

    fun parse(text: String, now: LocalDateTime): Parsed? = analyze(text, now).parsed

    fun analyze(text: String, now: LocalDateTime, carriers: List<String> = ir.dastyar.agent.SimChoice.KNOWN_CARRIERS): Analysis {
        val norm = ir.dastyar.agent.CallNorm.normalize(text, carriers)
        val pats = ArrayList(norm.pats)
        val t = TimeExprFa.tokens(norm.text)
        val v = t.indexOfFirst { it in callWords }
        if (v < 0) return Analysis(null, null, norm.sim, pats, "none:no-call-verb")
        // پنجره‌ها: کل جمله؛ بعد بی کلمه‌های بی‌ربطِ اول (پژواک/پرکننده‌ی STT)؛ بعد بی دنباله‌ی بی‌زمانِ بعد از فعل
        val verbEnd = (v + 1 until t.size).firstOrNull { t[it] == "بزن" || t[it] == "بگیر" } ?: v
        val tailAfter = t.subList(verbEnd + 1, t.size)
        val tailCuttable = tailAfter.isNotEmpty() && tailAfter.none { TimeExprFa.isTimeToken(it) || it in goalVerbs || it == "و" }
        var timed: Pair<Parsed, String>? = null
        var hadTime = false
        loop@ for (cut in listOf(false, true)) {
            if (cut && !tailCuttable) continue
            val end = if (cut) verbEnd + 1 else t.size
            for (s0 in 0..minOf(v, 8)) {
                val r = core(t.subList(s0, end), now)
                if (r.second) hadTime = true
                if (r.first != null) { timed = r.first!! to ((if (s0 > 0) "win:$s0" else "") + (if (cut) (if (s0 > 0) "+" else "") + "tail-cut" else "")); break@loop }
            }
        }
        timed?.let { (p, w) ->
            if (w.isNotBlank()) pats.add(w)
            val d = when (val r = p.result) { is TimeExprFa.Result.At -> if (r.rec != TimeExprFa.Rec.None) "schedule:At(rec)" else "schedule:At"
                is TimeExprFa.Result.Ask -> "schedule:Ask(${r.kind})"; is TimeExprFa.Result.Past -> "schedule:Past"; TimeExprFa.Result.None -> "schedule:None" }
            return Analysis(p, null, norm.sim, pats, d)
        }
        if (hadTime) return Analysis(null, null, norm.sim, pats, "none:time-but-no-callee")
        // تماس همین الان
        CallIntent.parse(norm.text)?.let { return Analysis(null, it, norm.sim, pats, "call-now") }
        val junkOk = { k: Int -> t.subList(0, k).none { it in negation } }
        for (s0 in 1..minOf(v, 6)) {
            if (!junkOk(s0)) break
            CallIntent.parse(t.subList(s0, t.size).joinToString(" "))?.let { pats.add("win:$s0"); return Analysis(null, it, norm.sim, pats, "call-now") }
        }
        if (tailCuttable) CallIntent.parse(t.subList(0, verbEnd + 1).joinToString(" "))?.let { pats.add("tail-cut"); return Analysis(null, it, norm.sim, pats, "call-now") }
        return Analysis(null, null, norm.sim, pats, if (t.any { it in negation }) "none:negated" else "none:no-callee")
    }

    /** (نتیجه، آیا زمانی دیده شد) */
    private fun core(t: List<String>, now: LocalDateTime): Pair<Parsed?, Boolean> {
        val v = t.indexOfFirst { it in callWords }
        if (v < 0) return null to false
        val g = (v + 1 until t.size).firstOrNull { t[it] in goalVerbs } ?: t.size
        val prefix = t.subList(0, g).joinToString(" ")
        val suffix = t.subList(g, t.size).joinToString(" ")
        if (!CallGuard.explicitCommand(prefix)) return null to false
        val f = TimeExprFa.scan(prefix) ?: return null to false
        // فقط «صبح/شب» بی ساعت و بی روز («شب به علی زنگ بزن») زمان‌بندی نیست؛ مدل/کاربر روشن کند
        val rest = (f.remainder + " " + suffix).trim()
        val call = CallIntent.parse(rest) ?: return null to true
        return Parsed(call, f, TimeExprFa.resolve(f, now)) to true
    }

    private val answerFill = setOf("لطفا", "دیگه", "باشه", "آره", "اره", "نه", "همون", "بذار", "بزن", "بابا", "خب", "گفتم", "که", "منظورم", "اصلا", "نخیر", "یعنی", "بله", "ولی", "عه", "اه")

    /**
     * جواب سؤال زمان («عصر»، «ساعت ۵»، «فردا ۱۰ صبح»، «نه بابا ساعت هشت») همراه کلمه‌های زمانِ درخواست اول.
     * ۲.۲۸.۱: ساعت جواب جای ساعت درخواست اول را می‌گیرد (قبلاً «ساعت» اول جمله‌ی ترکیبی برنده بود)؛ «بابا»ی ندا اسم نیست.
     */
    fun followUp(found: TimeExprFa.Found, answer: String, now: LocalDateTime): Pair<TimeExprFa.Found, TimeExprFa.Result>? {
        val canon = ir.dastyar.agent.CallNorm.normalize(answer).text
        val a = TimeExprFa.scan(canon) ?: run {
            // «هشت»، «هشت و نیم» تنها
            val bare = TimeExprFa.scan("ساعت $canon")
            if (bare?.hour != null && bare.remainder.split(' ').count { it.isNotBlank() && it !in answerFill } == 0) bare else null
        } ?: return null
        // جواب فقط زمان باشد (حداکثر چند کلمه‌ی اضافه)، نه یک دستور تازه
        if (a.remainder.split(' ').count { it.isNotBlank() && it !in answerFill } > 2) return null
        val merged = found.copy(
            dayOffset = a.dayOffset ?: if (a.weekday != null || a.jalali != null) null else found.dayOffset,
            weekday = a.weekday ?: if (a.dayOffset != null || a.jalali != null) null else found.weekday,
            nextWeek = if (a.weekday != null) a.nextWeek else found.nextWeek,
            jalali = a.jalali ?: if (a.dayOffset != null || a.weekday != null) null else found.jalali,
            hour = a.hour ?: found.hour,
            minute = if (a.hour != null) a.minute else found.minute,
            period = if (a.period != TimeExprFa.Period.NONE) a.period else found.period,
            relMinutes = a.relMinutes ?: if (a.hour != null || a.hasDate) null else found.relMinutes,
            rec = if (a.rec != TimeExprFa.Rec.None) a.rec else found.rec,
            consumed = a.consumed.map { it + found.tokens.size }.toSet() + found.consumed,
            tokens = found.tokens + a.tokens)
        return merged to TimeExprFa.resolve(merged, now)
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
            precision = if (exact && Recurrence.of(at.rec).kind != Recurrence.Kind.INTERVAL) Precision.EXACT else Precision.WINDOW,
            policy = if (params.raw) ConfirmPolicy.ASK_AT_RUN else ConfirmPolicy.PREAUTHORIZED,
            actor = actor, sourceText = source,
            graceMs = MisfirePolicy.graceFor(if (call.smart) OpType.SMART_CALL else OpType.CALL, Recurrence.of(at.rec)))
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
        if (rec.kind == Recurrence.Kind.MONTHLY) return TimeExprFa.monthlyLabel(TimeExprFa.Rec.Monthly(rec.dayOfMonth, rec.jalali)) + (if (rec.jalali) " (ماه شمسی)" else "") + " $c (اولین بار ${dayText(at, now)})"
        if (rec.kind == Recurrence.Kind.INTERVAL) return TimeExprFa.intervalLabel(rec.intervalMin) + " (اولین بار ${dayText(at, now)}، $c)"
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
            rec.kind == Recurrence.Kind.MONTHLY -> TimeExprFa.monthlyLabel(TimeExprFa.Rec.Monthly(rec.dayOfMonth, rec.jalali))
            rec.kind == Recurrence.Kind.INTERVAL -> return TimeExprFa.intervalLabel(rec.intervalMin)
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
        val simL = if (p.simLabel.isNotBlank()) "\nبا ${p.simLabel}" else ""
        val text = "زمان‌بندی تماس\n$who\n$whenT ($zone)$simL$goal\n$how$approx$sim"
        val speech = "${spokenWhen(at, d.recurrence, now)} بِه ${if (p.raw) "این شُماره" else p.name} زَنگ بِزَنَم؟" + (if (p.simSlot > 0) " با سیمِ ${LocalFacts.words(p.simSlot)}." else "")
        return Card(text, speech, "زمان‌بندی تماس با ${if (p.raw) "شماره" else p.name}", text.substringAfter('\n'))
    }

    fun reply(d: TaskDraft, at: LocalDateTime, now: LocalDateTime, exact: Boolean): Pair<String, String> {
        val p = d.params
        val whoT = if (p.raw) FaDigits.toFa(p.number) else p.name
        val base = if (p.raw) "باشه، ${whenText(at, d.recurrence, now)} یادت می‌ندازم به $whoT زنگ بزنی (برای شماره‌ی ناشناس باید خودت لمس کنی)."
            else if (d.op == OpType.SMART_CALL) "باشه، ${whenText(at, d.recurrence, now)} به $whoT زنگ می‌زنم و خودم می‌پرسم."
            else "باشه، ${whenText(at, d.recurrence, now)} به $whoT زنگ می‌زنم" + (if (p.simLabel.isNotBlank()) " (با ${p.simLabel})." else ".")
        val warn = if (!exact) " اجازه‌ی آلارم دقیق نیست، پس ممکنه تا ۱۰ دقیقه دیرتر بشه؛ از «کارهای زمان‌بندی‌شده» در تنظیمات اجازه بده." else ""
        val sp = "باشه، ${spokenWhen(at, d.recurrence, now)} ${if (p.raw) "یادِت می‌اَندازَم" else "زَنگ می‌زَنَم"}."
        return base + warn to sp
    }
}

/**
 * ۲.۲۸.۱ (رفع باگ ۱۹:۲۳): «ساعت هفت و نیم به مادرم زنگ بزن» با مدل سبک ساعت ۷:۲۳ (= همان لحظه) زمان‌بندی شد: when مدل
 * بی‌بررسی پذیرفته می‌شد، کار با موعدِ «الان» ساخته شد، آلارم فوراً زد و پیش‌بررسی (بی سیم پیش‌فرض) آن را NEEDS_USER کرد؛
 * پس «کارهای فعال» خالی بود. حالا زمانِ خود جمله‌ی کاربر (تجزیه‌ی محلی) بر when مدل مقدم است، when نزدیکِ «الان» پذیرفته
 * نمی‌شود (سؤال)، و زمانی که فهمیده نشد هرگز با «الان» پر نمی‌شود.
 */
object ModelWhen {
    const val NEAR_NOW_S = 120L

    /** (نتیجه، شناسه‌ی الگو برای لاگ) */
    fun reconcile(request: String, whenIso: String, timeText: String, now: LocalDateTime): Pair<TimeExprFa.Result, String> {
        val local = ScheduleIntent.analyze(request, now).parsed?.result ?: run {
            val n = ir.dastyar.agent.CallNorm.normalize(request).text
            TimeExprFa.parse(n.substringBefore(" بپرس").substringBefore(" بگو"), now)
        }
        val iso = whenIso.trim()
        if (local !is TimeExprFa.Result.None) return local to (if (iso.isNotBlank()) "local-time-over-model" else "local-time")
        if (timeText.isNotBlank()) {
            val tt = TimeExprFa.parse(ir.dastyar.agent.CallNorm.normalize(timeText).text, now)
            if (tt !is TimeExprFa.Result.None) return tt to "time-text"
        }
        if (iso.isBlank()) return TimeExprFa.Result.Ask(TimeExprFa.AskKind.NEED_TIME, "ساعت چند؟", "ساعَتِ چَند؟") to "no-time"
        val dt = try { LocalDateTime.parse(iso.take(16)) } catch (_: Exception) {
            return TimeExprFa.Result.Ask(TimeExprFa.AskKind.NEED_TIME, "ساعت چند؟", "ساعَتِ چَند؟") to "model-when-bad"
        }
        val secs = java.time.Duration.between(now, dt).seconds
        if (secs < NEAR_NOW_S) return TimeExprFa.Result.Ask(TimeExprFa.AskKind.NEED_TIME, "ساعت چند زنگ بزنم؟", "ساعَتِ چَند زَنگ بِزَنَم؟") to "model-when-near-now-rejected"
        return TimeExprFa.Result.At(dt, TimeExprFa.Rec.None, false) to "model-when"
    }

    /** موعد کار تازه معتبر است؟ (نه گذشته، نه «همین الان» برای ساعتِ دیواری) */
    fun tooSoon(at: TimeExprFa.Result.At, now: LocalDateTime): Boolean =
        !at.at.isAfter(now) || (!at.absolute && java.time.Duration.between(now, at.at).seconds < 60)
}
