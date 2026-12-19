package ir.dastyar.agent.schedule

import ir.dastyar.agent.FastIntent
import ir.dastyar.agent.schedule.db.MemoryTaskStore
import ir.dastyar.agent.schedule.db.SoftSealer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** ۲.۲۹: پیامک/یادآور/آلارم/وای‌فای/هوا، تکرار ماهانه و فاصله‌دار، ضدتکرار، توقف/ادامه/ویرایش/حذف، و مسیر شکست پیامک. */
class V229TaskEngineTest {
    private val tehran = ZoneId.of("Asia/Tehran")
    /** شنبه ۲۰۲۶-۱۲-۱۹ ۱۸:۰۰ تهران (۲۸ آذر ۱۴۰۵) */
    private val now = LocalDateTime.of(2026, 12, 19, 18, 0)
    private fun ms(d: LocalDateTime) = ZonedDateTime.of(d, tehran).toInstant().toEpochMilli()
    private var clock = ms(now)
    private val store = MemoryTaskStore()
    private val repo = TaskRepository(store, SoftSealer(), clock = { clock }, zone = { tehran })

    private fun at(r: TimeExprFa.Result) = r as TimeExprFa.Result.At

    // ───────── تشخیص جمله‌ها
    @Test fun smsWithTextKeepsTextTimeOutOfSchedule() {
        val p = TaskIntentFa.analyze("جمعه ساعت ۸ صبح به سعید پیام بده که فردا نمیام", now)!!
        assertEquals(TaskIntentFa.Kind.SMS, p.kind)
        assertEquals("سعید", p.who)
        assertEquals("فردا نمیام", p.text)
        // «فردا» مال متن است؛ زمان = جمعه ۸ صبح
        assertEquals(LocalDateTime.of(2026, 12, 25, 8, 0), at(p.result).at)
    }

    @Test fun smsWithoutHourAsksTime() {
        val p = TaskIntentFa.analyze("جمعه به سعید پیام بده که فردا نمیام", now)!!
        assertEquals(TaskIntentFa.Kind.SMS, p.kind)
        assertTrue(p.result is TimeExprFa.Result.Ask)
        val fu = ScheduleIntent.followUp(p.found, "ساعت ۹ صبح", now)!!
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 0), at(fu.second).at)
    }

    @Test fun smsOtherShapes() {
        val a = TaskIntentFa.analyze("فردا ساعت ۹ صبح پیامک بده به مامانم که تولدت مبارک", now)!!
        assertEquals(TaskIntentFa.Kind.SMS, a.kind); assertEquals("مامانم", a.who); assertEquals("تولدت مبارک", a.text)
        val w = TaskIntentFa.analyze("فردا ساعت ۱۰ صبح تو واتساپ به علی پیام بده که جلسه کنسله", now)!!
        assertEquals(TaskIntentFa.Kind.MESSENGER, w.kind); assertEquals("علی", w.who)
        // بی زمان: مسیر فوری send_message (این‌جا نه)
        assertNull(TaskIntentFa.analyze("به سعید پیام بده که دیر میام", now))
    }

    @Test fun reminderShapes() {
        val r = TaskIntentFa.analyze("سه روز دیگه یادم بنداز اشتراکمو تمدید کنم", now)!!
        assertEquals(TaskIntentFa.Kind.REMINDER, r.kind)
        assertEquals("اشتراکمو تمدید کنم", r.text)
        assertTrue(r.result is TimeExprFa.Result.Ask)   // «ساعت چند؟»
        val fu = ScheduleIntent.followUp(r.found, "ساعت ده صبح", now)!!
        assertEquals(LocalDateTime.of(2026, 12, 22, 10, 0), at(fu.second).at)

        val b = TaskIntentFa.analyze("یادم بنداز فردا ساعت ۵ عصر به علی زنگ بزنم", now)!!
        assertEquals(TaskIntentFa.Kind.REMINDER, b.kind)
        assertEquals("به علی زنگ بزنم", b.text)
        assertEquals(LocalDateTime.of(2026, 12, 20, 17, 0), at(b.result).at)

        val m = TaskIntentFa.analyze("اول هر ماه ساعت ۹ یادم بنداز قبض برق رو بدم", now)!!
        assertEquals(TimeExprFa.Rec.Monthly(1, true), at(m.result).rec)
        assertEquals(LocalDateTime.of(2026, 12, 22, 9, 0), at(m.result).at)   // ۱ دی ۱۴۰۵
        assertEquals("قبض برق رو بدم", m.text)
    }

    @Test fun alarmWifiWeather() {
        val a = TaskIntentFa.analyze("پنجشنبه ساعت ۸ بیدارم کن", now)!!
        assertEquals(TaskIntentFa.Kind.ALARM, a.kind)
        assertEquals(LocalDateTime.of(2026, 12, 24, 8, 0), at(a.result).at)   // بی صبح/شب = صبح
        val w = TaskIntentFa.analyze("هر شب ساعت ۱۱ وای‌فای رو خاموش کن", now)!!
        assertEquals(TaskIntentFa.Kind.WIFI_OFF, w.kind)
        assertEquals(TimeExprFa.Rec.Daily, at(w.result).rec); assertEquals(23, at(w.result).at.hour)
        val h = TaskIntentFa.analyze("هر روز ۹ صبح هوا رو چک کن و اگه بارون میاد بگو", now)!!
        assertEquals(TaskIntentFa.Kind.WEATHER, h.kind)
        assertEquals(LocalDateTime.of(2026, 12, 20, 9, 0), at(h.result).at)
        assertEquals(TimeExprFa.Rec.Daily, at(h.result).rec)
    }

    @Test fun clockAppStillHandlesNearAlarmsButNotMonthly() {
        // ۲۴ ساعت آینده: اپ ساعت (بی‌تغییر)؛ ماهانه: آلارم خود ولورا
        assertTrue(FastIntent.parse("فردا ساعت ۸ صبح بیدارم کن", now = now) is FastIntent.Intent.Alarm)
        assertTrue(FastIntent.parse("اول هر ماه ساعت ۷ بیدارم کن", now = now) is FastIntent.Intent.AlarmLater)
        assertTrue(FastIntent.parse("سه روز دیگه ساعت ۹ صبح بیدارم کن", now = now) is FastIntent.Intent.AlarmLater)
    }

    // ───────── تکرار ماهانه و فاصله‌دار در متن
    @Test fun monthlyAndIntervalParsing() {
        assertEquals(TimeExprFa.Rec.Monthly(15, true), TimeExprFa.scan("هر ماه ۱۵ام ساعت ۱۰ صبح")!!.rec)
        assertEquals(TimeExprFa.Rec.Monthly(15, true), TimeExprFa.scan("پانزدهم هر ماه ساعت ۱۰")!!.rec)
        assertEquals(TimeExprFa.Rec.Monthly(Recurrence.LAST, true), TimeExprFa.scan("آخر هر ماه ساعت ۸ شب")!!.rec)
        assertEquals(TimeExprFa.Rec.Monthly(31, false), TimeExprFa.scan("هر ماه میلادی روز ۳۱ ساعت ۹")!!.rec)
        val f = TimeExprFa.scan("هر ماه ساعت ۹")!!
        assertEquals(9, f.hour)
        assertEquals(TimeExprFa.Rec.Monthly(28, true), at(TimeExprFa.resolve(f, now)).rec)   // روز امروز (۲۸ آذر)
        assertEquals(TimeExprFa.Rec.Interval(30), TimeExprFa.scan("هر ۳۰ دقیقه")!!.rec)
        assertEquals(TimeExprFa.Rec.Interval(120), TimeExprFa.scan("هر ۲ ساعت")!!.rec)
        assertEquals(TimeExprFa.Rec.Interval(60), TimeExprFa.scan("هر ساعت")!!.rec)
        assertEquals(TimeExprFa.Rec.Interval(30), TimeExprFa.scan("هر نیم ساعت")!!.rec)
        val short = TimeExprFa.scan("هر ۵ دقیقه")!!
        assertEquals(TimeExprFa.Rec.Interval(Recurrence.MIN_INTERVAL_MIN), short.rec)
        assertTrue(short.intervalRaised)
        val r = at(TimeExprFa.resolve(TimeExprFa.scan("هر ۳۰ دقیقه")!!, now))
        assertEquals(now.plusMinutes(30), r.at); assertTrue(r.absolute)
        // روزانه/هفتگی قبلی دست نخورده
        assertEquals(TimeExprFa.Rec.Daily, TimeExprFa.scan("هر روز ساعت ۸")!!.rec)
        assertEquals(TimeExprFa.Rec.Weekly(setOf(DayOfWeek.MONDAY)), TimeExprFa.scan("هر دوشنبه ساعت ۱۰")!!.rec)
    }

    // ───────── Recurrence: آخر ماه
    @Test fun monthlyGregorianClampsToMonthEnd() {
        val r = Recurrence.monthly(31, jalali = false)
        val wall = LocalTime.of(9, 0)
        var after = LocalDateTime.of(2027, 1, 31, 10, 0)
        val n1 = Recurrence.next(r, LocalDate.of(2027, 1, 1), wall, after)!!
        assertEquals(LocalDateTime.of(2027, 2, 28, 9, 0), n1)   // فوریه ۲۸ روز
        after = n1
        assertEquals(LocalDateTime.of(2027, 3, 31, 9, 0), Recurrence.next(r, LocalDate.of(2027, 1, 1), wall, after))
        assertEquals(LocalDateTime.of(2028, 2, 29, 9, 0), Recurrence.next(r, LocalDate.of(2027, 1, 1), wall, LocalDateTime.of(2028, 2, 1, 0, 0)))  // کبیسه
    }

    @Test fun monthlyJalaliClampsToMonthEnd() {
        // ۳۱ام هر ماه شمسی: مهر (۳۰ روز) ⇒ ۳۰ مهر؛ اسفند ⇒ آخر اسفند
        val r = Recurrence.monthly(31, jalali = true)
        val wall = LocalTime.of(9, 0)
        val mehr = Recurrence.next(r, LocalDate.of(2026, 1, 1), wall, JalaliCal.toGregorian(1405, 7, 1)!!.atStartOfDay())!!
        assertEquals(Triple(1405, 7, 30), JalaliCal.fromGregorian(mehr.toLocalDate()))
        val esf = Recurrence.next(Recurrence.monthly(Recurrence.LAST, true), LocalDate.of(2026, 1, 1), wall, JalaliCal.toGregorian(1405, 12, 1)!!.atStartOfDay())!!
        val (y, m, d) = JalaliCal.fromGregorian(esf.toLocalDate())
        assertEquals(1405, y); assertEquals(12, m); assertEquals(JalaliCal.monthLength(1405, 12), d)
        // فروردین ۳۱ روز دارد
        val far = Recurrence.next(r, LocalDate.of(2026, 1, 1), wall, JalaliCal.toGregorian(1406, 1, 1)!!.atStartOfDay())!!
        assertEquals(Triple(1406, 1, 31), JalaliCal.fromGregorian(far.toLocalDate()))
        assertEquals(29 + 1, JalaliCal.monthLength(1403, 12))   // ۱۴۰۳ کبیسه
    }

    @Test fun recurrenceEncodeDecode() {
        for (r in listOf(Recurrence.monthly(15), Recurrence.monthly(Recurrence.LAST, false), Recurrence.interval(30), Recurrence.DAILY, Recurrence.weekly(DayOfWeek.MONDAY)))
            assertEquals(r, Recurrence.decode(r.encode()))
        assertEquals(Recurrence.NONE, Recurrence.decode("INTERVAL:5"))   // زیر حداقل پذیرفته نمی‌شود
        assertEquals(Recurrence.NONE, Recurrence.decode("MONTHLY:J:40"))
    }

    @Test fun intervalNextNoBacklog() {
        val r = Recurrence.interval(30)
        val start = ms(now)
        assertEquals(start, Recurrence.nextInstant(r, now.toLocalDate(), now.toLocalTime(), tehran, start - 1))
        // گوشی ۳ ساعت خاموش بود: فقط occurrence بعدی، نه ۶ اجرای پشت‌سرهم
        val after = start + 3 * 3600_000L + 60_000L
        assertEquals(start + 7 * 30 * 60_000L, Recurrence.nextInstant(r, now.toLocalDate(), now.toLocalTime(), tehran, after))
    }

    // ───────── موتور: ضدتکرار، توقف/ادامه، ویرایش، حذف
    private val saeed = CallParams("سعید", "موبایل", "09121112233", CallParams.hashNumber("09121112233"), "lk-saeed", raw = false, text = "فردا نمیام")

    private fun smsDraft(text: String = "فردا نمیام", whenAt: LocalDateTime = LocalDateTime.of(2026, 12, 25, 9, 0)) =
        TaskTexts.draft(OpType.SMS, saeed.copy(text = text), TimeExprFa.Result.At(whenAt, TimeExprFa.Rec.None, false), tehran, true, Actor.USER_VOICE, "جمعه به سعید پیام بده")

    @Test fun duplicatePrevention() = runBlocking {
        val a = repo.createOrExisting(smsDraft())!!
        assertFalse(a.duplicate)
        val b = repo.createOrExisting(smsDraft())!!
        assertTrue(b.duplicate); assertEquals(a.task.id, b.task.id)
        assertEquals(1, repo.all().size)
        // متن دیگر ⇒ کار تازه
        assertFalse(repo.createOrExisting(smsDraft("دیر میام"))!!.duplicate)
        // فاصله‌دار: همان یادآور «هر ۳۰ دقیقه» دوباره ⇒ تکراری
        val iv = TaskTexts.draft(OpType.REMINDER, CallParams.noContact("آب بخور"), TimeExprFa.Result.At(now.plusMinutes(30), TimeExprFa.Rec.Interval(30), true), tehran, true, Actor.USER_VOICE, "")
        assertFalse(repo.createOrExisting(iv)!!.duplicate)
        clock += 5 * 60_000L
        val iv2 = iv.copy(firstDate = now.plusMinutes(35).toLocalDate(), wall = now.plusMinutes(35).toLocalTime(), absoluteAt = ms(now.plusMinutes(35)))
        assertTrue(repo.createOrExisting(iv2)!!.duplicate)
        assertEquals(3, repo.all().size)
    }

    @Test fun pauseResume() = runBlocking {
        val d = TaskTexts.draft(OpType.REMINDER, CallParams.noContact("دارو"), TimeExprFa.Result.At(LocalDateTime.of(2026, 12, 20, 9, 0), TimeExprFa.Rec.Daily, false), tehran, true, Actor.USER_VOICE, "")
        val t = repo.create(d)!!
        val occ = t.e.nextRunAt!!
        val p = repo.pause(t.id, Actor.USER_TOUCH)!!
        assertEquals(TaskStatus.PAUSED, p.status); assertNull(p.e.fireAt)
        // آلارم قدیمی که برسد اجرا نمی‌شود
        clock = occ
        assertTrue(repo.claim(t.id, occ) is TaskRepository.Claim.NotRunnable)
        // سه روز بعد ادامه: occurrence بعدی از الان (جاافتاده‌ها اجرا نمی‌شوند)
        clock = ms(LocalDateTime.of(2026, 12, 23, 12, 0))
        val r = repo.resume(t.id, Actor.USER_TOUCH)!!
        assertEquals(TaskStatus.SCHEDULED, r.status)
        assertEquals(ms(LocalDateTime.of(2026, 12, 24, 9, 0)), r.e.nextRunAt)
        assertEquals(r.e.nextRunAt, r.e.fireAt)
        clock = r.e.nextRunAt!!
        assertTrue(repo.claim(t.id, r.e.nextRunAt!!) is TaskRepository.Claim.Ok)
        // یک‌باره‌ای که در توقف موعدش گذشت ⇒ EXPIRED
        clock = ms(now)
        val once = repo.create(smsDraft())!!
        repo.pause(once.id, Actor.USER_TOUCH)
        clock = ms(LocalDateTime.of(2026, 12, 26, 0, 0))
        assertEquals(TaskStatus.EXPIRED, repo.resume(once.id, Actor.USER_TOUCH)!!.status)
    }

    @Test fun rescheduleAndDelete() = runBlocking {
        val t = repo.create(smsDraft())!!
        assertTrue(repo.authValid(t))
        val u = repo.reschedule(t.id, LocalDate.of(2026, 12, 26), LocalTime.of(10, 30), Recurrence.monthly(5), Actor.USER_TOUCH)!!
        assertEquals("MONTHLY:J:5", u.e.recurrence)
        assertEquals(t.e.version + 1, u.e.version)
        assertTrue(repo.authValid(u))   // مجوز با نسخه‌ی تازه دوباره امضا شد (گیرنده/متن همان)
        assertNotEquals(t.e.authHash, u.e.authHash)
        // ۵ دی ۱۴۰۵ = ۲۶ دسامبر ۲۰۲۶
        assertEquals(ms(LocalDateTime.of(2026, 12, 26, 10, 30)), u.e.nextRunAt)
        assertNull(repo.reschedule(t.id, LocalDate.of(2026, 12, 1), LocalTime.of(9, 0), Recurrence.NONE, Actor.USER_TOUCH))   // گذشته
        assertTrue(repo.delete(t.id))
        assertNull(repo.get(t.id))
        assertTrue(repo.runs(t.id).isEmpty())
    }

    @Test fun authBackwardCompatibleForOldCallTasks() = runBlocking {
        // کار تماسِ ۲.۲۸ (بی متن): همان رشته‌ی مجوز قبلی
        val sealer = SoftSealer()
        val r = TaskRepository(MemoryTaskStore(), sealer, clock = { clock }, zone = { tehran })
        val p = CallParams("سارا", "موبایل", "09121234567", CallParams.hashNumber("09121234567"), "lk", raw = false)
        assertEquals(sealer.mac("id1|1|CALL|${ir.dastyar.agent.PhoneUtil.international(p.number)}|"), r.authFor("id1", 1, OpType.CALL, p))
        // متن پیامک عوض شود ⇒ مجوز باطل
        assertNotEquals(r.authFor("id1", 1, OpType.SMS, saeed), r.authFor("id1", 1, OpType.SMS, saeed.copy(text = "متن دیگر")))
    }

    @Test fun paramsRoundTripAndOldJson() {
        val p = saeed.copy(simSubId = 3, extra = "x")
        assertEquals(p, CallParams.fromJson(p.toJson()))
        // JSON قدیمی ۲.۲۸ بی فیلدهای تازه
        val old = CallParams.fromJson("""{"name":"a","type":"b","number":"0912","hash":"h","lookup":"l","raw":false,"goal":""}""")!!
        assertEquals("", old.text); assertEquals(-1, old.simSubId)
    }

    @Test fun graceAndPrecisionPerOp() {
        assertEquals(12 * 3600_000L, MisfirePolicy.graceFor(OpType.REMINDER, Recurrence.NONE))
        assertEquals(15 * 30_000L, MisfirePolicy.graceFor(OpType.REMINDER, Recurrence.interval(15)))
        val d = TaskTexts.draft(OpType.REMINDER, CallParams.noContact("x"), TimeExprFa.Result.At(now.plusMinutes(30), TimeExprFa.Rec.Interval(30), true), tehran, true, Actor.USER_VOICE, "")
        assertEquals(Precision.WINDOW, d.precision)   // فاصله‌دار همیشه غیردقیق (باتری)
        assertEquals(Anchor.ABSOLUTE, d.anchor)
        val raw = TaskTexts.draft(OpType.SMS, saeed.copy(raw = true), TimeExprFa.Result.At(now.plusDays(1), TimeExprFa.Rec.None, false), tehran, true, Actor.USER_VOICE, "")
        assertEquals(ConfirmPolicy.ASK_AT_RUN, raw.policy)
        assertEquals(ConfirmPolicy.PREAUTHORIZED, smsDraft().policy)
    }

    // ───────── پیامک: «فرستاده شد» فقط با گزارش واقعی
    @Test fun smsVerifyPaths() {
        val ok = SmsOutcome.of(listOf(-1, -1), "سعید")
        assertEquals(RunState.COMPLETED, ok.state); assertEquals(RunStage.SENT, ok.stage); assertTrue(ok.verified)
        val fail = SmsOutcome.of(listOf(-1, 4), "سعید")
        assertEquals(RunState.FAILED, fail.state); assertEquals("SMS_NO_SERVICE", fail.error); assertFalse(fail.verified)
        assertFalse(fail.summary.contains("فرستاده شد ("))
        val radio = SmsOutcome.of(listOf(2), "سعید")
        assertEquals("SMS_RADIO_OFF", radio.error)
        val timeout = SmsOutcome.of(listOf(-1, null), "سعید")
        assertEquals(RunState.NEEDS_USER, timeout.state); assertEquals("SMS_UNCONFIRMED", timeout.error); assertFalse(timeout.verified)
        val ex = SmsOutcome.of(emptyList(), "سعید", "SecurityException")
        assertEquals(RunState.FAILED, ex.state); assertEquals(RunStage.NONE, ex.stage)
    }

    @Test fun smsFailureFinishesTaskHonestly() = runBlocking {
        val t = repo.create(smsDraft())!!
        clock = t.e.nextRunAt!!
        val c = repo.claim(t.id, t.e.nextRunAt!!) as TaskRepository.Claim.Ok
        val done = repo.finish(t.id, c.run.id, SmsOutcome.of(listOf(4), "سعید"))!!
        assertEquals(TaskStatus.FAILED, done.status)
        assertEquals(RunStage.NONE.name, repo.runs(t.id).single().stage)
        assertFalse(repo.runs(t.id).single().verified)
        assertTrue(repo.claim(t.id, t.e.nextRunAt!!) is TaskRepository.Claim.NotRunnable)   // دوباره فرستاده نمی‌شود
    }

    // ───────── هوا، سیم، گارد
    @Test fun weatherRule() {
        val wet = WeatherRule.parse("""{"daily":{"weather_code":[61],"precipitation_probability_max":[80],"precipitation_sum":[3.2]}}""")!!
        assertTrue(WeatherRule.verdict(wet, "تهران").wet)
        val dry = WeatherRule.parse("""{"daily":{"weather_code":[1],"precipitation_probability_max":[10],"precipitation_sum":[0.0]}}""")!!
        assertFalse(WeatherRule.verdict(dry, "تهران").wet)
        val snow = WeatherRule.parse("""{"daily":{"weather_code":[73],"precipitation_probability_max":[null],"precipitation_sum":[null]}}""")!!
        assertTrue(WeatherRule.verdict(snow, "تهران").snow)
        assertNull(WeatherRule.parse("{}"))
    }

    @Test fun simMemoryNeverOverridesExplicit() {
        assertEquals("explicit" to SimMemory.Source.EXPLICIT, SimMemory.pick("explicit", "contact", "velora", true))
        assertEquals("contact" to SimMemory.Source.CONTACT_MEMORY, SimMemory.pick(null, "contact", "velora", false))
        assertEquals("velora" to SimMemory.Source.VELORA_DEFAULT, SimMemory.pick<String>(null, null, "velora", true))
        assertEquals(null to SimMemory.Source.NONE, SimMemory.pick<String>(null, null, "velora", false))
        val j = SimMemory.put("{}", "h1", "c|id|2|5")
        assertEquals("c|id|2|5", SimMemory.get(j, "h1")); assertNull(SimMemory.get(SimMemory.remove(j, "h1"), "h1"))
    }

    @Test fun modelGuardOnlyUserRequest() {
        assertTrue(TaskIntentFa.userAsked(OpType.SMS, "جمعه به سعید پیام بده که فردا نمیام"))
        assertTrue(TaskIntentFa.userAsked(OpType.REMINDER, "سه روز دیگه یادم بنداز"))
        // درخواست «اینو بخون» (محتوای صفحه می‌گوید «فردا پیامک بده») کار نمی‌سازد
        assertFalse(TaskIntentFa.userAsked(OpType.SMS, "اینو بخون"))
        assertFalse(TaskIntentFa.userAsked(OpType.SMS, "یادم بنداز فردا"))
        assertFalse(TaskIntentFa.userAsked(OpType.ALARM, "به سعید پیام بده"))
        assertTrue(TaskIntentFa.userAsked(OpType.WIFI_OFF, "هر شب ساعت ۱۱ وای‌فای رو خاموش کن"))
    }

    @Test fun cardsAreHonest() {
        val c = TaskTexts.card(smsDraft(), LocalDateTime.of(2026, 12, 25, 9, 0), now)
        assertTrue(c.text.contains("سعید")); assertTrue(c.text.contains("فردا نمیام"))
        assertTrue(c.text.contains("فقط اگر شبکه"))
        assertTrue(WifiPolicy.mode(29) == WifiPolicy.Mode.NOTIFY_PANEL && WifiPolicy.mode(28) == WifiPolicy.Mode.DIRECT)
        assertNotNull(TaskPlanner.whenText(LocalDateTime.of(2026, 12, 22, 9, 0), Recurrence.monthly(1), now).takeIf { it.contains("هر ماه") })
        assertTrue(TaskPlanner.whenText(now.plusMinutes(30), Recurrence.interval(30), now).startsWith("هر ۳۰ دقیقه"))
    }
}
