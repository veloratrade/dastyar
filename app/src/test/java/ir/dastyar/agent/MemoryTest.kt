package ir.dastyar.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** حافظه‌ی پایدار، حل ضمیر بعد از قطع گفت‌وگو، بودجه‌ی خلاصه، فراموش کردن/پاک کردن. */
class MemoryTest {
    /** شبیه EncryptedSharedPreferences: همان نگاشت بعد از «کشته شدن» اپ زنده می‌ماند. */
    private class DiskKV : MemKV {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
    }

    private var now = 1_800_000_000_000L
    private fun store(kv: DiskKV) = MemoryStore(kv) { now }

    private fun turn(m: MemoryStore, user: String, reply: String, finishArgs: JSONObject = JSONObject(), tool: Pair<String, JSONObject>? = null, toolRes: String = "") {
        m.beginTurn(user)
        tool?.let { m.onTool(it.first, it.second, toolRes) }
        m.onModelContext(finishArgs)
        m.endTurn(reply)
        now += 30_000
    }

    @Test fun pronounResolvesToAliAfterSessionRestart() {
        val disk = DiskKV()
        val m1 = store(disk)
        turn(m1, "علی دیروز گفت شام جمعه رو هماهنگ کنیم", "باشه، یادم می‌مونه.", JSONObject().put("person", "علی").put("topic", "شام جمعه با علی"))
        // گفت‌وگو قطع شد، اپ کشته شد، ۲۰ دقیقه بعد…
        now += 20 * 60_000
        val m2 = store(disk)   // نمونه‌ی تازه از همان دیسک
        val r = m2.resolve("بهش زنگ بزن")
        assertNotNull(r)
        assertFalse(r!!.ambiguous)
        assertEquals("علی", r.person?.value)
        assertTrue(r.hint.contains("علی"))
        // زمینه و تاریخچه هم به مدل می‌رسد
        val block = m2.systemBlock()
        assertTrue(block.contains("علی"))
        assertTrue(block.contains("شام جمعه"))
    }

    @Test fun contactFromCallToolKeepsNumber() {
        val disk = DiskKV()
        val m = store(disk)
        turn(m, "به سارا زنگ بزن", "دارم به سارا زنگ می‌زنم.", tool = "place_call" to JSONObject().put("who", "سارا"), toolRes = "[تأییدشده] در حال شماره‌گیری سارا 0912 345 6789")
        val m2 = store(disk)
        assertEquals("سارا", m2.context.contact?.value)
        assertEquals("09123456789", m2.context.contact?.detail)
        val r = m2.resolve("پیامشو بخون")!!
        assertEquals("سارا", r.person?.value)
    }

    @Test fun pronounWithoutAnyoneIsAmbiguousAndAsksOnce() {
        val m = store(DiskKV())
        val r = m.resolve("بهش بگو دیر میام")!!
        assertTrue(r.ambiguous)
        assertEquals("منظورت کیه؟", r.question)
    }

    @Test fun twoPeopleInSameTurnIsAmbiguous() {
        val m = store(DiskKV())
        turn(m, "علی و رضا فردا میان", "باشه.", JSONObject().put("person", "علی، رضا"))
        val r = m.resolve("بهش زنگ بزن")!!
        assertTrue(r.ambiguous)
        assertTrue(r.question!!.contains("علی") && r.question!!.contains("رضا"))
    }

    @Test fun noPronounNoNote() { assertNull(store(DiskKV()).resolve("ساعت چنده")) }

    @Test fun repeatAndContinueUseContext() {
        val disk = DiskKV()
        val m = store(disk)
        turn(m, "آهنگ شادمهر رو پخش کن", "پخش شد.", tool = "play_media" to JSONObject().put("query", "شادمهر عقیلی"), toolRes = "[تأییدشده] پخش شد")
        assertTrue(m.resolve("دوباره")!!.hint.contains("play_media"))
        assertTrue(m.resolve("همونو بذار")!!.hint.contains("شادمهر"))
        // کار وسطش قطع شد
        m.beginTurn("به مامان پیام بده که دیر میام")
        m.endTurn("(کار وسطش قطع شد)", interrupted = true)
        val m2 = store(disk)
        assertTrue(m2.resolve("ادامه بده")!!.hint.contains("مامان"))
    }

    @Test fun historyPersistsVerbatimWithTools() {
        val disk = DiskKV()
        val m = store(disk)
        val long = "یه پیام بلند: " + "خیلی ".repeat(80) + "تموم"
        turn(m, long, "فرستادم.", tool = "send_message" to JSONObject().put("who", "علی").put("text", "سلام"), toolRes = "[تأییدشده] پیام آماده شد")
        val m2 = store(disk)
        assertEquals(1, m2.history.turns.size)
        assertEquals(long, m2.history.turns[0].user)        // کامل، بدون بریدن
        assertTrue(m2.systemBlock().contains("send_message"))
        assertTrue(m2.systemBlock().contains("تموم"))
    }

    @Test fun summaryStaysWithinBudget() {
        val h = ConversationHistory(verbatimMax = 6, summaryMax = 30)
        for (i in 1..60) h.add(MemTurn(now + i * 1000, "درخواست شماره $i " + "متن ".repeat(40), "جواب $i " + "متن ".repeat(40)))
        assertEquals(6, h.turns.size)
        assertEquals(30, h.summary.size)
        for (budget in listOf(100, 400, 1800)) {
            val out = h.build(now + 100_000, budget)
            assertTrue("budget $budget → ${MemText.tokens(out)}", MemText.tokens(out) <= budget + 40)
        }
        // تازه‌ترین نوبت همیشه هست
        assertTrue(h.build(now + 100_000, 1800).contains("درخواست شماره 60"))
        // خلاصه‌ی قدیمی‌ها هم هست
        assertTrue(h.build(now + 100_000, 1800).contains("خلاصه"))
    }

    @Test fun rememberForgetAndClear() {
        val disk = DiskKV()
        val m = store(disk)
        assertTrue(MemoryTools.remember("خواهر کاربر اسمش ساراست", m, true).startsWith(FinishGate.VERIFIED))
        MemoryTools.remember("کاربر گیاه‌خوار است", m, true)
        assertEquals(UserFacts.AddResult.EXISTS, m.remember("خواهر کاربر اسمش ساراست"))
        // اطلاعات حساس
        assertTrue(MemoryTools.remember("رمز بانک کاربر 1234 است", m, true).startsWith("رد"))
        assertTrue(MemoryTools.remember("شماره کارت 6037991234567890", m, true).startsWith("رد"))
        assertTrue(MemoryTools.remember("x", m, false).contains("خاموش"))
        assertEquals(2, store(disk).facts.items.size)
        // فراموش کردن یکی
        val r = MemoryTools.forget("سارا", m)
        assertTrue(r.contains("سارا"))
        assertEquals(1, store(disk).facts.items.size)
        // گفت‌وگوی جدید: تاریخچه پاک، واقعیت‌ها می‌مانند
        turn(m, "به علی زنگ بزن", "باشه", JSONObject().put("person", "علی"))
        m.clearConversation()
        val m3 = store(disk)
        assertTrue(m3.history.isEmpty)
        assertNull(m3.context.contact)
        assertEquals(1, m3.facts.items.size)
        // پاک کردن همه
        MemoryTools.forget("همه", m3)
        val m4 = store(disk)
        assertTrue(m4.facts.items.isEmpty())
        assertEquals("", m4.systemBlock())
    }

    @Test fun pendingOfferedOnceAndAnswers() {
        val disk = DiskKV()
        val m = store(disk)
        m.beginTurn("به علی زنگ بزن")
        m.endTurn("(کار وسطش قطع شد)", interrupted = true)
        val o = Continuity.offer(store(disk).context.pending, now + 60_000)
        assertNotNull(o); assertFalse(o!!.first.contains("علی"))   // ۲.۳۲.۷ (SelfLine R3): متن خام کار در جمله نمی‌آید
        m.markOffered()
        assertNull(Continuity.offer(store(disk).context.pending, now + 60_000))
        assertNull(Continuity.offer(Pending("x", now), now + 31 * 60_000))
        assertEquals(Continuity.Answer.CONTINUE, Continuity.answer("آره"))
        assertEquals(Continuity.Answer.CONTINUE, Continuity.answer("ادامه بده"))
        assertEquals(Continuity.Answer.DROP, Continuity.answer("نه ولش"))
        assertEquals(Continuity.Answer.OTHER, Continuity.answer("ساعت چنده"))
        // کار تمام شد: کار نیمه‌کاره پاک می‌شود
        now += 1000
        m.beginTurn("ادامه بده"); m.endTurn("زنگ زدم.", success = true)
        assertNull(store(disk).context.pending)
    }

    @Test fun interruptedReplyIsTruncatedInHistory() {
        val disk = DiskKV()
        val m = store(disk)
        turn(m, "درباره‌ی هوای فردا بگو", "فردا هوا آفتابیه و دما بیست درجه‌ست ولی عصر باد میاد.")
        val (spoken, unspoken) = Interruption.split("فردا هوا آفتابیه و دما بیست درجه‌ست ولی عصر باد میاد.", 0.4)
        m.markLastInterrupted(Interruption.historyText(spoken, unspoken))
        val a = store(disk).history.turns.last().assistant
        assertTrue(a.startsWith(spoken))
        assertTrue(a.contains("قطع کرد"))
    }
}
