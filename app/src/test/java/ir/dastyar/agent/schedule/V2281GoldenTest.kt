package ir.dastyar.agent.schedule

import ir.dastyar.agent.CallNorm
import ir.dastyar.agent.ClaimGuard
import ir.dastyar.agent.ContactAliases
import ir.dastyar.agent.ContactChoice
import ir.dastyar.agent.ContactMatch
import ir.dastyar.agent.OtherPlayback
import ir.dastyar.agent.Relation
import ir.dastyar.agent.SimChoice
import ir.dastyar.agent.SpeakerVerify
import ir.dastyar.agent.VoiceTrust
import ir.dastyar.agent.WakeName
import ir.dastyar.agent.WakePlayback
import ir.dastyar.agent.schedule.db.MemoryTaskStore
import ir.dastyar.agent.schedule.db.SoftSealer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * ۲.۲۸.۱: آزمون‌های طلایی از گزارش دستگاه (SM-A266B، ۲۰۲۶-۱۲-۱۹ ۱۹:۱۲–۱۹:۲۵ تهران):
 * «ساعت هفت و نیم ب مادرم زنگ بزن» ⇒ کارت زمان‌بندی ۱۹:۳۰ (نه ۱۹:۲۳)، گفتار روزمره، سیم دوم، مخاطب نسبی، ادعای بی‌ابزار.
 */
class V2281GoldenTest {
    /** شنبه ۲۸ آذر ۱۴۰۵، ۱۹:۱۲ تهران (لحظه‌ی گزارش) */
    private val now = LocalDateTime.of(2026, 12, 19, 19, 12)

    @Before fun wake() { WakeName.phrase = "سارا" }

    private fun at(text: String, n: LocalDateTime = now): TimeExprFa.Result.At {
        val a = ScheduleIntent.analyze(text, n)
        assertNotNull("no schedule for «$text»: ${a.logLine()}", a.parsed)
        val r = a.parsed!!.result
        assertTrue("«$text» → $r (${a.logLine()})", r is TimeExprFa.Result.At)
        return r as TimeExprFa.Result.At
    }
    private fun who(text: String): String = ScheduleIntent.analyze(text, now).let { it.parsed?.call?.who ?: it.immediate?.who ?: "null:${it.logLine()}" }
    private fun now(text: String): String {
        val a = ScheduleIntent.analyze(text, now)
        assertNull("«$text» must not be scheduled: ${a.logLine()}", a.parsed)
        assertNotNull("«$text» must dial now: ${a.logLine()}", a.immediate)
        assertEquals("call-now", a.decision)
        return a.immediate!!.who
    }

    // ───── (۱) جمله‌ی دقیق کاربر و گونه‌های STT
    @Test fun exactUserSentenceSchedules1930() {
        for (s in listOf("ساعت هفت و نیم ب مادرم زنگ بزن", "ساعت هفت و نیم به مادرم زنگ بزن", "ساعت ۷:۳۰ به مادرم زنگ بزن", "هفت و نیم به مامانم زنگ بزن",
            "ساعت ٧:٣٠ به مادرم زنگ بزن", "ساعت 7:30، به مادرم زنگ بزن.", "ساعت هفت‌ونیم به مادرم زنگ‌بزن", "سارا، ساعت هفت و نیم ب مادرم زنگ بزن!")) {
            val r = at(s)
            assertEquals(s, LocalDateTime.of(2026, 12, 19, 19, 30), r.at)
            assertFalse(r.absolute)
        }
        assertEquals("مادرم", who("ساعت هفت و نیم ب مادرم زنگ بزن"))
        assertEquals("مامانم", who("هفت و نیم به مامانم زنگ بزن"))
        // پژواک/کلمه‌ی اضافه‌ی STT پیش از دستور (۶۹ نویسه در ۱۹:۱۲:۳۵)
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), at("دقیقه شب ساعت هفت و نیم ب مادرم زنگ بزن").at)
    }

    @Test fun confirmCardShows1930() {
        val p = ScheduleIntent.analyze("ساعت هفت و نیم ب مادرم زنگ بزن", now).parsed!!
        val params = CallParams("مامان جون", "موبایل", "09121234567", CallParams.hashNumber("09121234567"), "lk-mom", raw = false)
        val d = TaskPlanner.draft(p.call, params, p.result as TimeExprFa.Result.At, ZoneId.of("Asia/Tehran"), true, Actor.USER_VOICE, "x")
        val card = TaskPlanner.card(d, (p.result as TimeExprFa.Result.At).at, now, simWarning = false)
        assertTrue(card.text, card.text.contains("۷:۳۰ عصر"))
        assertTrue(card.text, card.text.startsWith("زمان‌بندی تماس"))
        assertFalse(card.text.contains("۷:۲۳"))
    }

    // ───── (۲) صبح/شب: فقط وقتی هر دو امروز پیش رو هستند پرسیده می‌شود
    @Test fun amPmPicksOnlyUpcoming() {
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), at("ساعت هفت و نیم به مادرم زنگ بزن").at)
        val early = ScheduleIntent.analyze("ساعت هفت و نیم به مادرم زنگ بزن", LocalDateTime.of(2026, 12, 19, 6, 0)).parsed!!.result
        assertTrue(early is TimeExprFa.Result.Ask && early.kind == TimeExprFa.AskKind.AM_PM)
        assertEquals(LocalDateTime.of(2026, 12, 19, 21, 0), at("ساعت نه به علی زنگ بزن").at)
    }

    // ───── (A) زمان مدل «همین الان» هرگز پذیرفته نمی‌شود؛ زمانِ جمله‌ی کاربر مقدم است
    @Test fun modelWhenNeverNow() {
        val n = LocalDateTime.of(2026, 12, 19, 19, 22, 40)
        val (r, why) = ModelWhen.reconcile("ساعت هفت و نیم به مادرم زنگ بزن", "2026-12-19T19:23", "", n)
        assertEquals("local-time-over-model", why)
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), (r as TimeExprFa.Result.At).at)
        val (r2, why2) = ModelWhen.reconcile("به مادرم زنگ بزن", "2026-12-19T19:23", "", n)
        assertTrue(r2 is TimeExprFa.Result.Ask); assertEquals("model-when-near-now-rejected", why2)
        val (r3, _) = ModelWhen.reconcile("به مادرم زنگ بزن", "", "", n)
        assertTrue("unparsed time must ask, not default to now", r3 is TimeExprFa.Result.Ask)
        val (r4, w4) = ModelWhen.reconcile("به مادرم زنگ بزن", "", "ساعت هفت و نیم", n)
        assertEquals("time-text", w4); assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), (r4 as TimeExprFa.Result.At).at)
        assertTrue(ModelWhen.tooSoon(TimeExprFa.Result.At(LocalDateTime.of(2026, 12, 19, 19, 23), TimeExprFa.Rec.None, false), n))
        assertFalse(ModelWhen.tooSoon(TimeExprFa.Result.At(LocalDateTime.of(2026, 12, 19, 19, 30), TimeExprFa.Rec.None, false), n))
    }

    // ───── (B) کاری که موعدش «الان» است ساخته شود فوراً اجرا و NEEDS_USER می‌شد (فهرست خالی): حالا قبل از ساخت رد می‌شود
    @Test fun nowTaskWouldVanishFromActiveList() = runBlocking {
        val z = ZoneId.of("Asia/Tehran")
        var clock = ZonedDateTime.of(2026, 12, 19, 19, 23, 0, 0, z).toInstant().toEpochMilli()
        val repo = TaskRepository(MemoryTaskStore(), SoftSealer(), clock = { clock }, zone = { z })
        val p = CallParams("مادر", "موبایل", "09121234567", CallParams.hashNumber("09121234567"), "lk", raw = false)
        val ok = repo.create(TaskDraft(OpType.CALL, p, "Asia/Tehran", java.time.LocalDate.of(2026, 12, 19), java.time.LocalTime.of(19, 30), Anchor.WALL, Recurrence.NONE,
            null, Precision.EXACT, ConfirmPolicy.PREAUTHORIZED, Actor.USER_VOICE, "x"))!!
        assertTrue(ok.status.active)
        assertEquals(1, repo.active().size)
        // موعد ۱۹:۲۳ (= الان) را ModelWhen.tooSoon پیش از ساخت رد می‌کند
        assertTrue(ModelWhen.tooSoon(TimeExprFa.Result.At(LocalDateTime.of(2026, 12, 19, 19, 23), TimeExprFa.Rec.None, false), LocalDateTime.of(2026, 12, 19, 19, 23, 5)))
    }

    // ───── (C) سیم‌کارت
    private val sims = listOf(SimChoice.Sim(1, 11, "همراه اول", "com.android.phone/X", "acc1"), SimChoice.Sim(2, 12, "ایرانسل", "com.android.phone/X", "acc2"))

    @Test fun simInsideRequest() {
        val a = ScheduleIntent.analyze("ساعت هفت و نیم به مادرم زنگ بزن با سیم‌کارت دو", now)
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), (a.parsed!!.result as TimeExprFa.Result.At).at)
        assertEquals("مادرم", a.parsed!!.call.who)
        assertEquals(2, SimChoice.resolve(a.sim!!, sims)!!.slot)
        for ((s, slot) in listOf("به مامان زنگ بزن با سیم دو" to 2, "با خط دوم به بابام زنگ بزن" to 2, "با سیم ۲ به علی زنگ بزن" to 2, "به علی زنگ بزن با سیمکارت دوم" to 2,
            "به علی زنگ بزن با ایرانسل" to 2, "با همراه اول به علی زنگ بزن" to 1, "به علی با سیم یک زنگ بزن" to 1)) {
            val x = ScheduleIntent.analyze(s, now)
            assertNotNull(s, x.sim); assertEquals(s, slot, SimChoice.resolve(x.sim!!, sims)!!.slot)
            assertNotNull("$s: ${x.logLine()}", x.immediate ?: x.parsed)
        }
    }

    @Test fun simAnswers() {
        val sug = sims[1]
        for ((ans, slot) in listOf("سیم‌کارت دو" to 2, "سیمکارت دو" to 2, "دومی" to 2, "دو" to 2, "۲" to 2, "2" to 2, "با خط دوم بگیر" to 2, "با سیم دو" to 2,
            "همون ایرانسله" to 2, "ایرانسل" to 2, "همراه اول" to 1, "اولی" to 1, "سیم ۱" to 1, "آره همون" to 2)) {
            val ref = SimChoice.parseAnswer(ans)
            assertNotNull(ans, ref)
            assertEquals(ans, slot, SimChoice.resolve(ref!!, sims, sug)!!.slot)
        }
        assertNull(SimChoice.parseAnswer("ساعت هشت"))
        assertNull(SimChoice.parseAnswer("به علی زنگ بزن"))
        // اپراتورِ خود گوشی (SubscriptionManager)
        assertEquals("شاتل موبایل", (SimChoice.parseAnswer("با شاتل موبایل", listOf("شاتل موبایل")) as SimChoice.Ref.Carrier).name)
    }

    /** دو نوبت: «ساعت هفت و نیم به مادرم زنگ بزن» → «با کدوم سیم‌کارت؟» → «سیم‌کارت دو» ⇒ کار ۱۹:۳۰ با سیم ۲ */
    @Test fun twoTurnSimFlow() = runBlocking {
        val p = ScheduleIntent.analyze("ساعت هفت و نیم به مادرم زنگ بزن", now).parsed!!
        val (q, _) = SimChoice.question(sims, null)
        assertTrue(q, q.startsWith("با کدوم سیم‌کارت؟") && q.contains("سیم ۲ (ایرانسل)"))
        val sim = SimChoice.resolve(SimChoice.parseAnswer("سیم‌کارت دو")!!, sims)!!
        val params = CallParams("مامان جون", "موبایل", "09121234567", CallParams.hashNumber("09121234567"), "lk-mom", raw = false,
            simSlot = sim.slot, simAccountComponent = sim.accountComponent, simAccountId = sim.accountId, simCarrier = sim.carrier)
        val at = p.result as TimeExprFa.Result.At
        val d = TaskPlanner.draft(p.call, params, at, ZoneId.of("Asia/Tehran"), true, Actor.USER_VOICE, "x")
        assertTrue(TaskPlanner.card(d, at.at, now, false).text.contains("با سیم ۲ (ایرانسل)"))
        assertTrue(TaskPlanner.reply(d, at.at, now, true).first.contains("سیم ۲"))
        // ذخیره/بازخوانی و پیش‌بررسی لحظه‌ی اجرا: «هر بار بپرس» دیگر مانع نیست
        assertEquals(params, CallParams.fromJson(params.toJson()))
        val z = ZoneId.of("Asia/Tehran")
        val repo = TaskRepository(MemoryTaskStore(), SoftSealer(), clock = { ZonedDateTime.of(2026, 12, 19, 19, 12, 0, 0, z).toInstant().toEpochMilli() }, zone = { z })
        val t = repo.create(d)!!
        assertEquals(2, t.params!!.simSlot)
        val probe = ScheduledCallPolicy.Probe(true, true, true, false, SimPolicy.Verdict.NEEDS_USER, locked = true, simAccounts = setOf("acc1", "acc2"))
        assertEquals(ScheduledCallPolicy.Pre.Go, ScheduledCallPolicy.pre(t, probe, true))
        assertEquals("SIM_GONE", (ScheduledCallPolicy.pre(t, probe.copy(simAccounts = setOf("acc1")), true) as ScheduledCallPolicy.Pre.NeedsUser).code)
        // بی سیمِ انتخاب‌شده همان رفتار قبلی
        val t2 = repo.create(d.copy(params = params.copy(simSlot = 0, simAccountId = "", simAccountComponent = "")))!!
        assertEquals("NO_DEFAULT_SIM", (ScheduledCallPolicy.pre(t2, probe, true) as ScheduledCallPolicy.Pre.NeedsUser).code)
        // «یادم بمونه»
        assertEquals(sim, SimChoice.findSaved(SimChoice.encode(sim), sims))
    }

    // ───── گفتار روزمره (تهرانی)
    @Test fun colloquialImmediate() {
        assertEquals("مامانم", now("یه زنگ به مامانم بزن"))
        assertEquals("مامانم", now("زنگ بزن مامانم"))
        assertEquals("مامان", now("شماره مامانو بگیر"))
        assertEquals("مامانم", now("با مامانم تماس بگیر"))
        assertEquals("مادرم", now("به مادرم زنگ بزن"))
        assertEquals("مادرم", now("ب مادرم زنگ بزن"))
        assertEquals("مامانم", now("زنگ میزنی به مامانم؟"))
        assertEquals("مامان", now("مامانو بگیرش"))
        assertEquals("مامان", now("خب سارا یه زنگ به مامان بزن ببینم"))
        assertEquals("علی", now("میشه یه زنگ به علی بزنی"))
        assertEquals("none:no-call-verb", ScheduleIntent.analyze("یه عکس بگیر", now).decision)
        assertEquals("none:negated", ScheduleIntent.analyze("به علی زنگ نزن", now).decision)
        assertTrue(CallNorm.mentionsCall("هفت و نیم شب مامانمو بگیر"))
        assertTrue(CallNorm.mentionsCall("شماره‌ی بابامو بگیر"))
    }

    @Test fun colloquialScheduled() {
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), at("به مامان زنگ بزن ساعت هفت و نیم").at)
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), at("ساعت هفت و نیم یادت باشه به مامانم زنگ بزنی").at)
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 30), at("هفت و نیم شب مامانمو بگیر").at)
        assertEquals("مامانم", who("هفت و نیم شب مامانمو بگیر"))
        at("یه ربع دیگه به داداشم زنگ بزن").let { assertEquals(LocalDateTime.of(2026, 12, 19, 19, 27), it.at); assertTrue(it.absolute) }
        assertEquals("داداشم", who("یه ربع دیگه به داداشم زنگ بزن"))
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 42), at("نیم ساعت دیگه زنگ بزن به علی").at)
        assertEquals(LocalDateTime.of(2026, 12, 20, 8, 0), at("فردا صب ساعت هشت به بابام زنگ بزن").at)
        assertEquals(LocalDateTime.of(2026, 12, 20, 8, 0), at("فردا صُب ساعت ۸ به بابام زنگ بزن").at)
        assertEquals(LocalDateTime.of(2026, 12, 19, 19, 27), at("سارا یه ربع دیگه به مامان زنگ بزن").at)
        assertEquals(LocalDateTime.of(2026, 12, 20, 8, 0), at("میشه فردا ساعت هشت صبح یه زنگ به علی بزنی").at)
        val g = ScheduleIntent.analyze("سارا جان میشه لطفا فردا ساعت هفت شب به علی زنگ بزنی بپرسی برنامه‌ش چیه", now).parsed!!
        assertEquals("علی", g.call.who); assertTrue(g.call.smart)
        assertEquals(LocalDateTime.of(2026, 12, 20, 19, 0), (g.result as TimeExprFa.Result.At).at)
    }

    /** «ساعت هفت به مامانم زنگ بزن» (۱۹:۱۲ ⇒ «فردا ۷ صبح یا شب؟») → «نه بابا ساعت هشت» ⇒ امشب ۲۰:۰۰ (نه لغو، نه «بابا» = پدر) */
    @Test fun correctionAnswer() {
        val p = ScheduleIntent.analyze("ساعت هفت به مامانم زنگ بزن", now).parsed!!
        assertTrue(p.result is TimeExprFa.Result.Ask)
        val (_, r) = ScheduleIntent.followUp(p.found, "نه بابا ساعت هشت", now)!!
        assertEquals(LocalDateTime.of(2026, 12, 19, 20, 0), (r as TimeExprFa.Result.At).at)
        val p2 = ScheduleIntent.analyze("فردا ساعت هفت به علی زنگ بزن", now).parsed!!
        assertEquals(LocalDateTime.of(2026, 12, 20, 19, 0), (ScheduleIntent.followUp(p2.found, "شب", now)!!.second as TimeExprFa.Result.At).at)
        assertEquals(LocalDateTime.of(2026, 12, 20, 20, 30), (ScheduleIntent.followUp(p2.found, "نه، هشت و نیم شب", now)!!.second as TimeExprFa.Result.At).at)
    }

    @Test fun logLineHasNoNamesOrNumbers() {
        val a = ScheduleIntent.analyze("ساعت هفت و نیم ب مادرم زنگ بزن با سیم دو", now)
        val l = a.logLine()
        assertTrue(l, l.startsWith("parse pats=") && l.contains("decision=schedule:At"))
        assertFalse(l.contains("مادر") || l.contains("7") || l.contains("۷"))
    }

    // ───── مخاطب گفتاری/نسبی و نام مستعار
    private fun c(n: String, k: String, nick: String = "", rel: Set<Relation.Kind> = emptySet()) = ContactMatch.Contact(n, k, nick, rel)

    @Test fun motherResolvesToMamanJoon() {
        val book = listOf(c("مامان جون", "lk-mom"), c("مادربزرگ", "lk-gm"), c("علی رضایی", "lk-ali"), c("مریم", "lk-maryam"))
        for (q in listOf("مادرم", "مامانم", "مامان", "مادر", "مامانمو", "مادر من")) {
            val m = ContactMatch.rank(q, book)
            assertEquals(q, ContactMatch.Kind.STRONG, m.kind); assertEquals(q, "lk-mom", m.best!!.c.lookupKey)
        }
        assertEquals("lk-mom", ContactMatch.rank("مادرم", listOf(c("Mom", "lk-mom"), c("Ali", "lk-ali"))).best!!.c.lookupKey)
        assertEquals("lk-mom", ContactMatch.rank("مامانم", listOf(c("Maman", "lk-mom"), c("Ali", "lk-ali"))).best!!.c.lookupKey)
        assertEquals("lk-mom", ContactMatch.rank("مادرم", listOf(c("مادرجون", "lk-mom"))).best!!.c.lookupKey)
        // فیلد Relation روی مخاطب‌ها
        val m2 = ContactMatch.rank("مادرم", listOf(c("مریم احمدی", "lk-m", rel = setOf(Relation.Kind.MOTHER)), c("سارا", "lk-s")))
        assertEquals("lk-m", m2.best!!.c.lookupKey); assertEquals("relation-field", m2.best!!.why)
        // nickname
        assertEquals("lk-n", ContactMatch.rank("مامانم", listOf(c("نسرین کریمی", "lk-n", nick = "مامان"))).best!!.c.lookupKey)
        // پسوند و غلط STT
        assertEquals("lk-maryam", ContactMatch.rank("مریم جون", book).best!!.c.lookupKey)
        assertEquals("lk-ali", ContactMatch.rank("علیرضایی", book).best!!.c.lookupKey)
        assertEquals(ContactMatch.Kind.NONE, ContactMatch.rank("پرویز", book).kind)
    }

    @Test fun ambiguousGivesCandidatesNotExactNameDemand() {
        val book = listOf(c("مامان جون", "lk-mom"), c("مامانی", "lk-mom2"), c("مادربزرگ", "lk-gm"))
        val m = ContactMatch.rank("مامانم", book)
        assertEquals(ContactMatch.Kind.CANDIDATES, m.kind)
        assertTrue(m.ranked.size in 2..3)
        val rows = listOf(ContactChoice.Row(1, "مامان جون", "موبایل", "567", "09121234567"), ContactChoice.Row(2, "مادر بزرگ", "موبایل", "890", "09127777890"))
        val (q, _) = ContactChoice.question("مامانم", rows, candidates = true)
        assertEquals("منظورت مامان جونه یا مادر بزرگ؟", q)
        assertEquals(1, (ContactChoice.pick("آره همون", rows) as ContactChoice.Pick.Index).index)
        assertEquals(2, (ContactChoice.pick("دومی", rows) as ContactChoice.Pick.Index).index)
        assertEquals(1, (ContactChoice.pick("اولی", rows) as ContactChoice.Pick.Index).index)
        assertEquals(2, (ContactChoice.pick("مادر بزرگ", rows) as ContactChoice.Pick.Index).index)
    }

    @Test fun aliasReuse() {
        val book = listOf(c("مامان جون", "lk-mom"), c("مامانی", "lk-mom2"))
        assertEquals(ContactMatch.Kind.CANDIDATES, ContactMatch.rank("مامانم", book).kind)
        // کاربر یک بار «مامانی» را انتخاب کرد
        var store = ContactAliases.put("[]", "مامانم", "lk-mom2", "مامانی")
        val a = ContactAliases.find(store, "مامانم")!!
        val m = ContactMatch.rank("مامانم", book, a.lookupKey)
        assertEquals(ContactMatch.Kind.STRONG, m.kind); assertEquals("lk-mom2", m.best!!.c.lookupKey); assertEquals("alias", m.best!!.why)
        assertNotNull(ContactAliases.find(store, "مامانم،"))
        store = ContactAliases.rename(store, "مامانم", "مامان خوشگلم")
        assertNull(ContactAliases.find(store, "مامانم")); assertNotNull(ContactAliases.find(store, "مامان خوشگلم"))
        store = ContactAliases.remove(store, ContactAliases.keyOf("مامان خوشگلم"))
        assertTrue(ContactAliases.decode(store).isEmpty())
    }

    // ───── ادعای بی‌ابزار
    @Test fun claimWithoutToolIsFailure() {
        assertEquals(ClaimGuard.Kind.SCHEDULE, ClaimGuard.unbacked("باشه، ساعت هفت و نیم به مادرت زنگ می‌زنم.", dialed = false, scheduled = false))
        assertEquals(ClaimGuard.Kind.CALL, ClaimGuard.unbacked("دارم به مامان زنگ می‌زنم.", dialed = false, scheduled = false))
        assertNull(ClaimGuard.unbacked("دارم به مامان زنگ می‌زنم.", dialed = true, scheduled = false))
        assertNull(ClaimGuard.unbacked("باشه، فردا ساعت ۷ به سارا زنگ می‌زنم.", dialed = false, scheduled = true))
        assertNull(ClaimGuard.unbacked("به مامان زنگ بزنم؟", dialed = false, scheduled = false))
        assertNull(ClaimGuard.unbacked("نتونستم زنگ بزنم.", dialed = false, scheduled = false))
        assertNull(ClaimGuard.unbacked("الان ساعت هفت و دوازده دقیقه است.", dialed = false, scheduled = false))
    }

    // ───── بیدارباش: صدای خود ولورا «پخش اپ دیگر» نیست
    @Test fun ownTtsIsNotOtherPlayback() {
        val tts = OtherPlayback.Config(OtherPlayback.USAGE_MEDIA, OtherPlayback.CONTENT_SPEECH)
        val music = OtherPlayback.Config(OtherPlayback.USAGE_MEDIA, OtherPlayback.CONTENT_MUSIC)
        assertFalse(WakePlayback.active(listOf(tts), ownSpeaking = true, musicActive = true))
        assertFalse(WakePlayback.active(listOf(tts, tts), ownSpeaking = true, musicActive = true))
        assertFalse(WakePlayback.active(emptyList(), ownSpeaking = true, musicActive = true))
        assertTrue(WakePlayback.active(listOf(tts, music), ownSpeaking = true, musicActive = true))
        assertTrue(WakePlayback.active(listOf(music), ownSpeaking = false, musicActive = true))
        assertTrue(WakePlayback.active(emptyList(), ownSpeaking = false, musicActive = true))
        assertFalse(WakePlayback.active(emptyList(), ownSpeaking = false, musicActive = false))
    }

    // ───── تأیید صدا با نمونه‌ی ضعیف
    @Test fun weakProfileNeverDropsFollowUp() {
        val rej = VoiceTrust.Evidence(SpeakerVerify.Verdict.REJECTED, 0.10, 90)
        val soft = VoiceTrust.softenWeak(rej, weakProfile = true, wakeTurn = false, inSession = true)
        assertEquals(SpeakerVerify.Verdict.UNSURE, soft.speaker); assertTrue(soft.softened)
        assertFalse(VoiceTrust.drop(soft))
        // کار حساس با گوشی قفل همچنان باز کردن قفل می‌خواهد
        assertTrue(VoiceTrust.restricted(true, soft))
        assertEquals(ir.dastyar.agent.LockTier.Gate.NEED_UNLOCK, ir.dastyar.agent.LockTier.gate(ir.dastyar.agent.LockTier.Tier.CONTACT_CALL, true, soft.speaker))
        // نوبت بیدارباش، نمونه‌ی قوی، یا پخش دوباره: مثل قبل
        assertTrue(VoiceTrust.drop(VoiceTrust.softenWeak(rej, true, wakeTurn = true, inSession = false)))
        assertTrue(VoiceTrust.drop(VoiceTrust.softenWeak(rej, false, wakeTurn = false, inSession = true)))
        assertTrue(VoiceTrust.drop(VoiceTrust.softenWeak(rej.copy(speaker = SpeakerVerify.Verdict.UNSURE, replay = VoiceTrust.Replay.DUPLICATE), true, false, true)))
    }
}
