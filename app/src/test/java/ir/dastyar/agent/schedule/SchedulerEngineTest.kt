package ir.dastyar.agent.schedule

import ir.dastyar.agent.CallIntent
import ir.dastyar.agent.FinishGate
import ir.dastyar.agent.LockTier
import ir.dastyar.agent.VoiceTrust
import ir.dastyar.agent.schedule.db.MemoryTaskStore
import ir.dastyar.agent.schedule.db.SoftSealer
import ir.dastyar.agent.schedule.run.ContactResolver
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * ۲.۲۸: موتور زمان‌بندی (P1–P4) روی MemoryTaskStore (همان قرارداد UNIQUE/تراکنش Room) و SoftSealer.
 * سناریوهای مشخصات بند ۱۳ که بدون دستگاه آزمودنی‌اند؛ بقیه در docs/scheduler-device-test.md.
 */
class SchedulerEngineTest {
    private val tehran = ZoneId.of("Asia/Tehran")
    private val dubai = ZoneId.of("Asia/Dubai")
    /** شنبه ۲۰۲۶-۱۲-۱۹ ۱۸:۰۰ تهران */
    private val t0 = ZonedDateTime.of(2026, 12, 19, 18, 0, 0, 0, tehran).toInstant().toEpochMilli()
    private var now = t0
    private var zone: ZoneId = tehran
    private val store = MemoryTaskStore()
    private val sealer = SoftSealer()
    private val repo = TaskRepository(store, sealer, clock = { now }, zone = { zone })

    private val sara = CallParams("سارا رضایی", "موبایل", "09121234567", CallParams.hashNumber("09121234567"), "lk-sara", raw = false)
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, z: ZoneId = tehran) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, z).toInstant().toEpochMilli()

    private fun draft(date: LocalDate, wall: LocalTime, rec: Recurrence = Recurrence.NONE, p: CallParams = sara, op: OpType = OpType.CALL,
                      anchor: Anchor = Anchor.WALL, abs: Long? = null) =
        TaskDraft(op, p, "Asia/Tehran", date, wall, anchor, rec, abs, Precision.EXACT,
            if (p.raw) ConfirmPolicy.ASK_AT_RUN else ConfirmPolicy.PREAUTHORIZED, Actor.USER_VOICE, "فردا ساعت ۷ به سارا زنگ بزن")

    private fun ok(c: TaskRepository.Claim) = c as TaskRepository.Claim.Ok

    // ───── ۱. یک‌باره
    @Test fun oneTimeTask() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(7, 0)))!!
        assertEquals(TaskStatus.SCHEDULED, t.status)
        assertEquals(ms(2026, 12, 20, 7, 0), t.e.nextRunAt)
        assertEquals(sara, t.params)
        // پارامترها رمزگذاری‌شده‌اند (نه اسم، نه شماره در متن ستون)
        assertFalse(t.e.paramsEnc.contains("سارا") || t.e.paramsEnc.contains("0912"))
        assertTrue(repo.authValid(t))
        now = ms(2026, 12, 20, 7, 0)
        val c = ok(repo.claim(t.id, t.e.nextRunAt!!))
        val done = repo.finish(t.id, c.run.id, TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED, "LINE_OFFHOOK", "شماره‌گیری شد"))!!
        assertEquals(TaskStatus.COMPLETED, done.status)
        assertNull(done.e.fireAt)
        assertTrue(repo.claim(t.id, t.e.nextRunAt!!) is TaskRepository.Claim.NotRunnable)
        assertEquals(RunStage.INITIATED.name, repo.runs(t.id).single().stage)
    }

    @Test fun pastTimeIsRejected() = runBlocking {
        assertNull(repo.create(draft(LocalDate.of(2026, 12, 19), LocalTime.of(7, 0))))
    }

    // ───── ۲. روزانه
    @Test fun dailyTask() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0), Recurrence.DAILY))!!
        var occ = t.e.nextRunAt!!
        assertEquals(ms(2026, 12, 20, 8, 0), occ)
        for (day in 20..22) {
            now = occ + 5_000
            val c = ok(repo.claim(t.id, occ))
            val d = repo.finish(t.id, c.run.id, TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED))!!
            assertEquals(TaskStatus.SCHEDULED, d.status)
            assertEquals(ms(2026, 12, day + 1, 8, 0), d.e.nextRunAt)
            assertEquals(d.e.nextRunAt, d.e.fireAt)
            occ = d.e.nextRunAt!!
        }
        assertEquals(3, repo.runs(t.id).size)
    }

    // ───── ۳. هفتگی
    @Test fun weeklyTask() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 19), LocalTime.of(10, 0), Recurrence.weekly(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)))!!
        val occs = ArrayList<Long>()
        var occ = t.e.nextRunAt!!
        repeat(3) {
            occs.add(occ)
            now = occ + 1000
            val c = ok(repo.claim(t.id, occ))
            occ = repo.finish(t.id, c.run.id, TaskRepository.Outcome(RunState.COMPLETED))!!.e.nextRunAt!!
        }
        assertEquals(listOf(ms(2026, 12, 21, 10, 0), ms(2026, 12, 24, 10, 0), ms(2026, 12, 28, 10, 0)), occs)
    }

    // ───── ۴. زمان مبهم (یک سؤال؛ هیچ اجرای فوری)
    @Test fun ambiguousTimeAsksOnce() {
        val n = LocalDateTime.of(2026, 12, 19, 18, 0)
        val p = ScheduleIntent.parse("فردا ساعت ۷ به سارا زنگ بزن", n)!!
        assertEquals("سارا", p.call.who)
        val ask = p.result as TimeExprFa.Result.Ask
        assertEquals(TimeExprFa.AskKind.AM_PM, ask.kind)
        val (_, r) = ScheduleIntent.followUp(p.found, "عصر", n)!!
        assertEquals(LocalDateTime.of(2026, 12, 20, 19, 0), (r as TimeExprFa.Result.At).at)
        val p2 = ScheduleIntent.parse("به سارا فردا زنگ بزن", n)!!
        assertEquals(TimeExprFa.AskKind.NEED_TIME, (p2.result as TimeExprFa.Result.Ask).kind)
        val (_, r2) = ScheduleIntent.followUp(p2.found, "ساعت ۱۰ صبح", n)!!
        assertEquals(LocalDateTime.of(2026, 12, 20, 10, 0), (r2 as TimeExprFa.Result.At).at)
        // جواب نامربوط (دستور تازه) جواب سؤال حساب نمی‌شود
        assertNull(ScheduleIntent.followUp(p2.found, "یه آهنگ شاد بذار", n))
    }

    @Test fun localScheduleIntent() {
        val n = LocalDateTime.of(2026, 12, 19, 18, 0)
        val a = ScheduleIntent.parse("فردا ساعت ۷ صبح به سارا زنگ بزن", n)!!
        assertEquals(CallIntent.Call("سارا", ""), a.call)
        assertEquals(LocalDateTime.of(2026, 12, 20, 7, 0), (a.result as TimeExprFa.Result.At).at)
        val b = ScheduleIntent.parse("ساعت ۴ به سارا زنگ بزن و بپرس برنامه داره", n)!!
        assertTrue(b.call.smart)
        assertEquals("سارا", b.call.who)
        assertEquals(LocalDateTime.of(2026, 12, 20, 16, 0), (b.result as TimeExprFa.Result.At).at)
        val c = ScheduleIntent.parse("نیم ساعت دیگه زنگ بزن به علی", n)!!
        assertTrue((c.result as TimeExprFa.Result.At).absolute)
        val d = ScheduleIntent.parse("هر روز ساعت ۹ صبح به مامان زنگ بزن", n)!!
        assertEquals(TimeExprFa.Rec.Daily, (d.result as TimeExprFa.Result.At).rec)
        // بدون زمان یا با زمانِ داخل هدف: زمان‌بندی نیست (تماس همین الان)
        assertNull(ScheduleIntent.parse("به سارا زنگ بزن", n))
        assertNull(ScheduleIntent.parse("به سارا زنگ بزن و بپرس ساعت ۴ برنامه داره؟", n))
        assertNull(ScheduleIntent.parse("فردا ساعت ۷ بیدارم کن", n))
    }

    // ───── ۶. تغییر منطقه‌ی زمانی
    @Test fun timezoneChangeKeepsWallTimeButNotAbsolute() = runBlocking {
        val wall = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(7, 0)))!!
        val absAt = t0 + 30 * 60_000
        val abs = repo.create(draft(LocalDate.of(2026, 12, 19), LocalTime.of(18, 30), anchor = Anchor.ABSOLUTE, abs = absAt))!!
        assertEquals(absAt, abs.e.nextRunAt)
        zone = dubai
        val out = repo.onClockOrZoneChange()
        assertEquals(2, out.size)
        val w = repo.get(wall.id)!!
        assertEquals(ms(2026, 12, 20, 7, 0, dubai), w.e.nextRunAt)
        assertEquals("Asia/Dubai", w.e.zoneId)
        assertEquals(absAt, repo.get(abs.id)!!.e.nextRunAt)
        // آلارم occurrence قدیمی دیگر اجرا نمی‌شود
        assertTrue(repo.claim(wall.id, wall.e.nextRunAt!!) is TaskRepository.Claim.NotRunnable)
        assertTrue(repo.events(wall.id).any { it.event == "RESCHEDULED" })
    }

    // ───── ۷ و ۸. ری‌استارت / مرگ فرایند: اجرای یتیم بسته، تماس دوباره زده نمی‌شود
    @Test fun rebootRecoversOrphanWithoutRedial() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0), Recurrence.DAILY))!!
        now = t.e.nextRunAt!! + 2000
        ok(repo.claim(t.id, t.e.nextRunAt!!))
        // فرایند تازه ۳۰ ثانیه بعد شروع شد
        now += 30_000
        val rec = repo.recoverOrphans(processStart = now - 1000)
        assertEquals(1, rec.size)
        val run = repo.runs(t.id).single()
        assertEquals(RunState.FAILED.name, run.state)
        assertEquals("INTERRUPTED", run.errorCode)
        val after = repo.get(t.id)!!
        assertEquals(TaskStatus.SCHEDULED, after.status)
        assertEquals(ms(2026, 12, 21, 8, 0), after.e.nextRunAt)
        // همان occurrence دوباره گرفته نمی‌شود
        assertTrue(repo.claim(t.id, t.e.nextRunAt!!) !is TaskRepository.Claim.Ok)
        // بعد از ری‌استارت همه‌ی کارهای فعال دوباره آلارم می‌گیرند
        assertEquals(listOf(t.id), repo.active().map { it.id })
    }

    @Test fun freshRunInSameProcessIsNotOrphan() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0)))!!
        now = t.e.nextRunAt!!
        ok(repo.claim(t.id, t.e.nextRunAt!!))
        assertTrue(repo.recoverOrphans(processStart = now - 60_000).isEmpty())
        assertEquals(TaskStatus.RUNNING, repo.get(t.id)!!.status)
    }

    @Test fun missedWhileOffIsExpiredNotCalled() {
        val occ = t0
        assertEquals(MisfirePolicy.Decision.RUN, MisfirePolicy.decide(occ, occ + 9 * 60_000, MisfirePolicy.CALL_GRACE_MS))
        assertEquals(MisfirePolicy.Decision.EXPIRE, MisfirePolicy.decide(occ, occ + 11 * 60_000, MisfirePolicy.CALL_GRACE_MS))
        assertEquals(MisfirePolicy.Decision.EXPIRE, MisfirePolicy.decide(occ, occ + 3 * 3600_000, MisfirePolicy.CALL_GRACE_MS))
        assertEquals(MisfirePolicy.Decision.TOO_EARLY, MisfirePolicy.decide(occ, occ - 5 * 60_000, MisfirePolicy.CALL_GRACE_MS))
    }

    // ───── ۹. لغو اجازه
    @Test fun permissionRevokedBlocks() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0)))!!
        val good = ScheduledCallPolicy.Probe(accessibility = true, callPhone = true, contacts = true, inCall = false, sim = SimPolicy.Verdict.OK, locked = true)
        assertEquals(ScheduledCallPolicy.Pre.Go, ScheduledCallPolicy.pre(t, good, repo.authValid(t)))
        assertEquals("CALL_PHONE", (ScheduledCallPolicy.pre(t, good.copy(callPhone = false), true) as ScheduledCallPolicy.Pre.Blocked).code)
        assertEquals("READ_CONTACTS", (ScheduledCallPolicy.pre(t, good.copy(contacts = false), true) as ScheduledCallPolicy.Pre.Blocked).code)
        assertEquals("ACCESSIBILITY_OFF", (ScheduledCallPolicy.pre(t, good.copy(accessibility = false), true) as ScheduledCallPolicy.Pre.Blocked).code)
        assertTrue(ScheduledCallPolicy.pre(t, good.copy(inCall = true), true) is ScheduledCallPolicy.Pre.Busy)
        assertEquals("NO_DEFAULT_SIM", (ScheduledCallPolicy.pre(t, good.copy(sim = SimPolicy.Verdict.NEEDS_USER), true) as ScheduledCallPolicy.Pre.NeedsUser).code)
        now = t.e.nextRunAt!!
        val c = ok(repo.claim(t.id, t.e.nextRunAt!!))
        val d = repo.finish(t.id, c.run.id, TaskRepository.Outcome(RunState.BLOCKED_BY_PERMISSION, summary = "x", error = "CALL_PHONE"))!!
        assertEquals(TaskStatus.BLOCKED_BY_PERMISSION, d.status)
    }

    @Test fun rawNumberAndTamperedTaskNeedTheUser() = runBlocking {
        val raw = CallParams("09351112233", "", "09351112233", CallParams.hashNumber("09351112233"), "", raw = true)
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0), p = raw))!!
        assertEquals(ConfirmPolicy.ASK_AT_RUN, t.policy)
        assertFalse(repo.authValid(t))
        val probe = ScheduledCallPolicy.Probe(true, true, true, false, SimPolicy.Verdict.OK, locked = true)
        val pre = ScheduledCallPolicy.pre(t, probe, false) as ScheduledCallPolicy.Pre.NeedsUser
        assertEquals("ASK_AT_RUN", pre.code); assertTrue(pre.offerTapToCall)
        // مجوز بسته به همان شماره: کار دست‌کاری‌شده (شماره‌ی دیگر) مجوز ندارد
        val s = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(9, 0)))!!
        val forged = s.copy(params = s.params!!.copy(number = "09129999999"))
        assertFalse(repo.authValid(forged))
        assertEquals("AUTH", (ScheduledCallPolicy.pre(forged, probe, repo.authValid(forged)) as ScheduledCallPolicy.Pre.NeedsUser).code)
    }

    @Test fun scheduledLockGate() {
        assertEquals(LockTier.Gate.ALLOW, LockTier.gateScheduled(LockTier.Tier.CONTACT_CALL, preauthorized = true))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gateScheduled(LockTier.Tier.CONTACT_CALL, preauthorized = false))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gateScheduled(LockTier.Tier.UNLOCK, preauthorized = true))
        // فقط شاهدِ SCHEDULED؛ شاهد تایپ/صدا این دروازه را باز نمی‌کند
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gateScheduled(LockTier.Tier.CONTACT_CALL, true, VoiceTrust.TYPED))
        assertTrue(VoiceTrust.SCHEDULED.describe().contains("scheduled"))
        assertEquals(LockTier.Tier.CONTACT_CALL, LockTier.classify("schedule_task", "سارا"))
        assertEquals(LockTier.Tier.UNLOCK, LockTier.classify("schedule_task", "09121234567"))
        assertEquals(LockTier.Tier.UNLOCK, LockTier.classify("list_tasks"))
        assertEquals(LockTier.Tier.UNLOCK, LockTier.classify("cancel_task"))
    }

    // ───── ۱۰. جلوگیری از اجرای تکراری
    @Test fun duplicateDeliveryRunsOnce() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0)))!!
        now = t.e.nextRunAt!!
        val results = (1..8).map { async { repo.claim(t.id, t.e.nextRunAt!!) } }.awaitAll()
        assertEquals(1, results.count { it is TaskRepository.Claim.Ok })
        assertEquals(7, results.count { it is TaskRepository.Claim.Duplicate })
        assertEquals(1, repo.runs(t.id).size)
    }

    // ───── ۱۱. لغو
    @Test fun cancelStopsFutureRuns() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0), Recurrence.DAILY))!!
        val c = repo.cancel(t.id, Actor.USER_TOUCH)!!
        assertEquals(TaskStatus.CANCELLED, c.status)
        assertNull(c.e.fireAt)
        assertFalse(repo.authValid(c))
        now = t.e.nextRunAt!!
        assertTrue(repo.claim(t.id, t.e.nextRunAt!!) is TaskRepository.Claim.NotRunnable)
        assertTrue(repo.active().isEmpty())
    }

    @Test fun cancelWhileRunningHasNoNextOccurrence() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0), Recurrence.DAILY))!!
        now = t.e.nextRunAt!!
        val c = ok(repo.claim(t.id, t.e.nextRunAt!!))
        repo.cancel(t.id, Actor.USER_TOUCH)
        val d = repo.finish(t.id, c.run.id, TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED))!!
        assertEquals(TaskStatus.CANCELLED, d.status)
        assertNull(d.e.fireAt)
    }

    // ───── ۱۴. جست‌وجوی مخاطب (قفل‌شده هنگام زمان‌بندی)
    @Test fun contactLookupByHash() {
        val h = CallParams.hashNumber("09121234567")
        assertEquals(h, CallParams.hashNumber("+989121234567"))
        assertEquals(h, CallParams.hashNumber("۰۹۱۲ ۱۲۳ ۴۵۶۷"))
        assertEquals("+98 912 123 4567", ContactResolver.pickByHash(listOf("02188776655", "+98 912 123 4567"), h))
        // شماره‌ی مخاطب عوض شد ⇒ null (NEEDS_USER؛ با شماره‌ی تازه زنگ زده نمی‌شود)
        assertNull(ContactResolver.pickByHash(listOf("09120000000"), h))
        assertEquals("سارا رضایی (موبایل، آخرش ۵۶۷)", sara.label())
        assertEquals(sara, CallParams.fromJson(sara.toJson()))
    }

    // ───── ۱۵. تماس ناموفق؛ مرحله هرگز بالاتر از مدرک نیست
    @Test fun callOutcomesAreHonest() {
        val v = ScheduledCallPolicy.outcomeOf("${FinishGate.VERIFIED} در حال شماره‌گیری با سارا؛ تماس برقرار است (off-hook). یعنی تماس فرستاده شد", false, "سارا")
        assertEquals(RunState.COMPLETED, v.state); assertEquals(RunStage.INITIATED, v.stage); assertEquals("LINE_OFFHOOK", v.evidence)
        assertFalse(v.summary.contains("وصل شد"))
        val nc = ScheduledCallPolicy.outcomeOf("NOT_CONFIRMED: تماس فرستاده شد ولی شروع تماس دیده نشد", false, "سارا")
        assertEquals(RunState.NEEDS_USER, nc.state); assertEquals(RunStage.NONE, nc.stage)
        val f = ScheduledCallPolicy.outcomeOf("خطا: صفحه‌ی تماس باز نشد.", false, "سارا")
        assertEquals(RunState.FAILED, f.state); assertEquals("DIAL_FAILED", f.error)
        val sm = ScheduledCallPolicy.outcomeOf("SMART_CALL_UNAVAILABLE: helper روشن نیست. به‌جایش تماس عادی: ${FinishGate.VERIFIED} در حال شماره‌گیری با سارا (گوشی به حالت تماس رفت).", true, "سارا")
        assertEquals(RunStage.INITIATED, sm.stage); assertTrue(sm.summary.contains("سؤال پرسیده نشد")); assertEquals("SMART_FALLBACK", sm.error)
        val smart = ScheduledCallPolicy.outcomeOf("${FinishGate.VERIFIED} تماس هوشمند با سارا فرستاده شد", true, "سارا")
        assertEquals(RunStage.INITIATED, smart.stage)
        assertEquals(RunState.NEEDS_USER, ScheduledCallPolicy.outcomeOf(LockTier.LOCKED_RESULT, false, "سارا").state)
    }

    @Test fun stageOnlyGoesUp() = runBlocking {
        val t = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0)))!!
        now = t.e.nextRunAt!!
        val c = ok(repo.claim(t.id, t.e.nextRunAt!!))
        repo.finish(t.id, c.run.id, TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED, "LINE_OFFHOOK"))
        repo.upgradeStage(t.id, c.run.id, RunStage.CALL_COMPLETED, "LINE_IDLE", "تمام شد")
        repo.upgradeStage(t.id, c.run.id, RunStage.INITIATED, "X", null)
        assertEquals(RunStage.CALL_COMPLETED.name, repo.runs(t.id).single().stage)
    }

    // ───── ۱۸. چند کار هم‌زمان: یکی در حال تماس ⇒ دیگری دوباره امتحان (پیش از شماره‌گیری) تا پایان مهلت
    @Test fun multipleTasksSameMinute() = runBlocking {
        val a = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0)))!!
        val b = repo.create(draft(LocalDate.of(2026, 12, 20), LocalTime.of(8, 0), p = sara.copy(name = "علی", number = "09125550000", numberHash = CallParams.hashNumber("09125550000"), lookupKey = "lk-ali")))!!
        val occ = a.e.nextRunAt!!
        assertEquals(occ, b.e.nextRunAt)
        now = occ
        ok(repo.claim(a.id, occ))
        val cb = ok(repo.claim(b.id, occ))
        val at = MisfirePolicy.retryAt(occ, now, MisfirePolicy.CALL_GRACE_MS)!!
        val rb = repo.retryLater(b.id, cb.run.id, at, "IN_CALL")!!
        assertEquals(TaskStatus.RETRY_PENDING, rb.status)
        assertEquals(occ, rb.e.nextRunAt)
        assertEquals(at, rb.e.fireAt)
        now = at
        val again = ok(repo.claim(b.id, occ))
        assertEquals(2, again.run.attempt)
        assertEquals(1, repo.runs(b.id).size)
        // بعد از پایان مهلت دیگر دوباره امتحان نمی‌شود
        assertNull(MisfirePolicy.retryAt(occ, occ + 9 * 60_000, MisfirePolicy.CALL_GRACE_MS))
        // اجرایی که شماره گرفته (INITIATED) هرگز «دوباره امتحان» نمی‌شود
        repo.finish(b.id, again.run.id, TaskRepository.Outcome(RunState.COMPLETED, RunStage.INITIATED))
        assertNull(repo.retryLater(b.id, again.run.id, at + 60_000, "IN_CALL"))
    }

    @Test fun sealerRoundTripAndTamper() {
        val s = sealer.seal("سارا 09121234567")
        assertTrue(s.startsWith("v1:"))
        assertEquals("سارا 09121234567", sealer.open(s))
        val bad = s.dropLast(2) + (if (s.last() == 'A') "BB" else "AA")
        assertNull(sealer.open(bad))
        assertNull(SoftSealer().open(s))
        assertEquals(sealer.mac("x"), sealer.mac("x"))
    }

    @Test fun plannerCardShowsWhoAndExactTime() {
        val n = LocalDateTime.of(2026, 12, 19, 18, 0)
        val at = TimeExprFa.Result.At(LocalDateTime.of(2026, 12, 20, 19, 0), TimeExprFa.Rec.None, false)
        val d = TaskPlanner.draft(CallIntent.Call("سارا", ""), sara, at, tehran, exact = true, actor = Actor.USER_VOICE, source = "")
        assertEquals(ConfirmPolicy.PREAUTHORIZED, d.policy)
        val c = TaskPlanner.card(d, at.at, n, simWarning = false)
        assertTrue(c.text, c.text.contains("سارا رضایی (موبایل، آخرش ۵۶۷)"))
        assertTrue(c.text, c.text.contains("فردا یکشنبه ۲۹ آذر"))
        assertTrue(c.text, c.text.contains("۷:۰۰ عصر"))
        assertTrue(c.text.contains("Asia/Tehran"))
        assertTrue(c.text.contains("بدون پرسیدن دوباره"))
        assertTrue(c.detail.contains("۷:۰۰ عصر") && c.detail.contains("بدون پرسیدن"))
        // دکمه‌ی کارت «زمان‌بندی کن» است، نه «زنگ بزن» (که یعنی همین الان)
        assertEquals("زمان‌بندی کن", ir.dastyar.agent.ConfirmPrompt(1, ir.dastyar.agent.SafetyGuard.Risk.CALL, c.desc, c.detail, c.text).primary)
        assertEquals("زنگ بزن", ir.dastyar.agent.ConfirmPrompt(1, ir.dastyar.agent.SafetyGuard.Risk.CALL, "تماس", "", "").primary)
        val w = TaskPlanner.draft(CallIntent.Call("سارا", ""), sara, at, tehran, exact = false, actor = Actor.USER_VOICE, source = "")
        assertTrue(TaskPlanner.card(w, at.at, n, false).text.contains("۱۰ دقیقه دیرتر"))
        assertTrue(TaskPlanner.reply(w, at.at, n, false).first.contains("۱۰ دقیقه دیرتر"))
        val smart = TaskPlanner.draft(CallIntent.Call("سارا", "بپرس برنامه داره"), sara, at, tehran, true, Actor.USER_VOICE, "")
        assertEquals(OpType.SMART_CALL, smart.op)
        assertTrue(TaskPlanner.card(smart, at.at, n, false).text.contains("سؤال پرسیده نشد"))
    }

    @Test fun simPolicy() {
        assertEquals(SimPolicy.Verdict.OK, SimPolicy.decide(true, 2, 2))
        assertEquals(SimPolicy.Verdict.NEEDS_USER, SimPolicy.decide(false, 2, 2))
        assertEquals(SimPolicy.Verdict.OK, SimPolicy.decide(false, 1, 2))
        assertEquals(SimPolicy.Verdict.NEEDS_USER, SimPolicy.decide(false, null, 2))
        assertEquals(SimPolicy.Verdict.OK, SimPolicy.decide(false, null, 1))
    }

    @Test fun nowLineForModel() {
        val l = ir.dastyar.agent.Tools.nowLine(LocalDateTime.of(2026, 12, 19, 18, 5), tehran)
        assertTrue(l, l.contains("شنبه ۲۸ آذر ۱۴۰۵"))
        assertTrue(l.contains("2026-12-19"))
        assertTrue(l.contains("18:05"))
        assertTrue(l.contains("Asia/Tehran"))
        assertNotNull(ir.dastyar.agent.Tools.declarations.let { d -> (0 until d.length()).map { d.getJSONObject(it).getString("name") }.firstOrNull { it == "schedule_task" } })
    }
}
