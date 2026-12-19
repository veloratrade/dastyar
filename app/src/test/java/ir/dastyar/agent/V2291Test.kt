package ir.dastyar.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ir.dastyar.agent.schedule.TelegramFlow

/** ۲.۲۹.۱: جواب «کدوم؟» محلی، شماره‌ی ترجیحی، حرفِ پیش از شنیدن سؤال، پیشنهاد آهنگ، پیش‌نمایش صدا (لاگ ۲.۲۸.۲ ۲۰:۵۶–۲۱:۴۲). */
class V2291Test {
    @After fun reset() { WakeName.phrase = WakeMatcher.DEFAULT_PHRASE }

    private fun r(i: Int, name: String, type: String, number: String) =
        ContactChoice.Row(i, name, type, number.filter { it.isDigit() }.takeLast(3), number)

    // سه نامزدِ «مادر» (rel=mother) مثل ۲۰:۵۶:۲۵
    private val moms = listOf(
        r(1, "مادر", "موبایل", "+98 912 123 4455"),
        r(2, "مامان جون", "موبایل", "+98 912 765 4321"),
        r(3, "مادر بزرگ", "خانه", "+98 21 2222 3388"))

    // یک مخاطب، دو شماره، مثل ۲۱:۰۰:۵۹ (match=strong n=1 → MULTIPLE)
    private val oneContact = listOf(
        r(1, "مادر", "موبایل", "+98 912 123 4455"),
        r(2, "مادر", "خانه", "+98 21 8888 1234"))

    private fun idx(a: String, rows: List<ContactChoice.Row>) = (ContactChoice.pick(a, rows) as? ContactChoice.Pick.Index)?.index

    @Test fun ordinalsWithSpokenSuffixes() {
        for ((a, want) in listOf("اولی" to 1, "اولیشو" to 1, "اولی‌رو بگیر" to 1, "یکمی" to 1, "دومیه" to 2, "دومیشو بزن" to 2, "دومی." to 2,
                "سومی‌رو" to 3, "سومین" to 3, "نفر سوم" to 3, "آخریشو" to 3, "first" to 1, "second one" to 2))
            assertEquals(a, want, idx(a, moms))
    }

    @Test fun numbersAndDigits() {
        assertEquals(1, idx("یک", moms)); assertEquals(2, idx("دو", moms)); assertEquals(3, idx("۳", moms)); assertEquals(1, idx("1", moms))
        assertEquals(2, idx("به شماره‌ی دو زنگ بزن لطفا", moms))
        assertEquals(2, idx("گزینه ۲ رو بگیر برام", moms))
        assertEquals(1, idx("همون که آخرش ۴۵۵ـه", moms))
        assertEquals(3, idx("آخرش ۸", moms))   // یک رقم با «آخرش»
        assertEquals(1, idx("09121234455", moms))   // کل شماره با صفر اول
        assertEquals(1, idx("۰۹۱۲۱۲۳۴۴۵۵", moms))
        assertEquals(2, idx("4321", moms))
    }

    @Test fun nameFragments() {
        assertEquals(1, idx("مادر", moms))           // اسم کامل، با این‌که «مادر» در «مادر بزرگ» هم هست
        assertEquals(1, idx("همون مادر خودم", moms))
        assertEquals(3, idx("مادربزرگ", moms))       // بی فاصله
        assertEquals(3, idx("مادر‌بزرگ رو", moms))     // نیم‌فاصله
        assertEquals(3, idx("بزرگه", moms))
        assertEquals(2, idx("مامان جون", moms))
        assertEquals(2, idx("مامانم", moms))
        assertEquals(2, idx("به مامان جون زنگ بزن", moms))
    }

    @Test fun labelsMobileHomeWork() {
        for ((a, want) in listOf("موبایل" to 1, "موبایله" to 1, "موبایلش" to 1, "مبایلش" to 1, "همراهش" to 1,
                "خونه" to 2, "خونه‌اش" to 2, "خونش" to 2, "منزل" to 2, "ثابت" to 2, "تلفن ثابتش" to 2, "home" to 2))
            assertEquals(a, want, idx(a, oneContact))
        val work = oneContact + r(3, "مادر", "محل کار", "+98 21 4444 5678")
        assertEquals(3, idx("کارش", work)); assertEquals(3, idx("شرکتش", work)); assertEquals(3, idx("محل کار", work))
    }

    @Test fun cancelAndUnclear() {
        assertEquals(ContactChoice.Pick.Cancel, ContactChoice.pick("هیچکدوم", moms))
        assertEquals(ContactChoice.Pick.Cancel, ContactChoice.pick("نه بیخیال", moms))
        assertEquals(ContactChoice.Pick.Unknown, ContactChoice.pick("نمی‌دونم والا", moms))
        assertEquals(ContactChoice.Pick.Unknown, ContactChoice.pick("هوا چطوره", moms))
        // «موبایل» در دو ردیف: نامعلوم
        assertEquals(ContactChoice.Pick.Unknown, ContactChoice.pick("موبایلش", moms))
    }

    @Test fun oneContactTwoNumbersAsksByType() {
        val (text, speech) = ContactChoice.question("مادر", oneContact)
        assertEquals("کدوم شماره‌ی مادر؟ موبایل (آخرش ۴۵۵) یا خانه (آخرش ۲۳۴)؟", text)
        assertEquals("کدوم شماره‌ی مادر؟ موبایل یا خونه؟", speech)
        // هر دو موبایل: همان سؤال ترتیبی با سه رقم آخر
        val twoMob = listOf(r(1, "مادر", "موبایل", "+98 912 123 4455"), r(2, "مادر", "موبایل", "+98 935 000 1234"))
        assertTrue(ContactChoice.question("مادر", twoMob).second.contains("اولی"))
    }

    @Test fun preferredNumber() {
        data class N(val lk: String, val num: String, val prim: Boolean)
        val nums = listOf(N("lk1", "+98 912 123 4455", false), N("lk1", "021 8888 1234", true))
        fun pick(json: String) = PreferredNumber.choose(nums, json, { it.lk }, { it.num }, { it.prim })
        assertEquals("021 8888 1234" to "default number", pick("{}").let { it!!.first.num to it.second })
        val remembered = PreferredNumber.put("{}", "lk1", "09121234455")
        assertEquals("+98 912 123 4455", pick(remembered)!!.first.num)
        assertEquals("remembered", pick(remembered)!!.second)
        assertEquals("021 8888 1234", pick(PreferredNumber.remove(remembered, "lk1"))!!.first.num)
        // بی پیش‌فرض و بی یادگرفته: سؤال
        assertNull(PreferredNumber.choose(nums.map { it.copy(prim = false) }, "{}", { it.lk }, { it.num }, { it.prim }))
        // چند مخاطب مختلف: هرگز بی‌سؤال
        assertNull(PreferredNumber.choose(listOf(N("a", "0912", true), N("b", "0913", false)), "{}", { it.lk }, { it.num }, { it.prim }))
    }

    @Test fun bargeBeforeReplyAudioIsNotAnAnswer() {
        // ۲۰:۵۶:۲۵: قطع ۰ میلی‌ثانیه پس از شروع صدای سؤال (هنوز صدایی پخش نشده بود)
        assertTrue(BargeContinuation.isContinuation(0, true, "به مادر زنگ بزن"))
        assertTrue(BargeContinuation.isContinuation(400, true, "به مادر زنگ بزن"))
        // سؤال شنیده شد ⇒ جواب همان سؤال است
        assertFalse(BargeContinuation.isContinuation(2500, true, "به مادر زنگ بزن"))
        // قطع وسط جواب نبود / سؤالی در انتظار نیست
        assertFalse(BargeContinuation.isContinuation(-1, true, "به مادر زنگ بزن"))
        assertFalse(BargeContinuation.isContinuation(0, false, "به مادر زنگ بزن"))
        assertTrue(BargeContinuation.hint("به مادر زنگ بزن").contains("«به مادر زنگ بزن»"))
    }

    @Test fun songOfferAnswerWithAnotherSongIsNotYes() {
        val offer = SongOffer.Offer("گل سنگم", listOf("YouTube Music", "Spotify"), 0L)
        assertEquals(SongOffer.Answer.Unknown, SongOffer.answer("آهنگ بارون از شادمهر رو بذار", offer))
        assertEquals(SongOffer.Answer.App("YouTube Music"), SongOffer.answer("آره از یوتیوب موزیک پخشش کن", offer))
        assertEquals(SongOffer.Answer.App("Spotify"), SongOffer.answer("از اسپاتیفای", offer))
        assertEquals(SongOffer.Answer.App("YouTube Music"), SongOffer.answer("آره", offer))
        assertEquals(SongOffer.Answer.No, SongOffer.answer("نه", offer))
    }

    @Test fun speechLatencyCancel() {
        SpeechLatency.mark("turn", 1000L)
        SpeechLatency.cancel()
        assertNull(SpeechLatency.firstAudio(31_000L))
        SpeechLatency.mark("turn", 1000L)
        assertEquals("latency: turn→first audio 2000ms", SpeechLatency.firstAudio(3000L))
    }

    // ───── نام آهنگ (اعلان پخش «??? @A_z9_Danc ????????»)
    @Test fun trackTitleNeverShowsQuestionMarks() {
        assertEquals("Day Night 05 – آهنگ رقص", TrackTitle.label("Day Night 05", "??? @A_z9_Danc ????????", "Day Night 05 – آهنگ رقص.mp3"))
        assertEquals("Day Night 05", TrackTitle.label("Day Night 05", "????", null))
        // UTF-8 خوانده‌شده با Latin-1 تعمیر می‌شود
        val moj = String("سارا".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("سارا", TrackTitle.repair(moj))
        assertEquals("گل سنگم – سارا", TrackTitle.label("گل سنگم", moj, "x.mp3"))
        assertEquals("Hello – Adele", TrackTitle.label("Hello", "Adele", "hello.mp3"))
        assertEquals("Hello", TrackTitle.label("Hello", "<unknown>", "hello.mp3"))
        assertFalse(TrackTitle.broken("What? Really"))
    }

    // ───── تلگرام: تجزیه‌ی جمله و تصمیم‌های روند
    private val now = java.time.LocalDateTime.of(2026, 12, 19, 22, 0)

    @Test fun telegramParsed() {
        val p = ir.dastyar.agent.schedule.TaskIntentFa.analyze("جمعه ساعت ۸ شب تو تلگرام به سعید بگو فردا جلسه داریم", now)!!
        assertEquals(ir.dastyar.agent.schedule.TaskIntentFa.Kind.TELEGRAM, p.kind)
        assertEquals("سعید", p.who)
        assertEquals("فردا جلسه داریم", p.text)
        val at = p.result as ir.dastyar.agent.schedule.TimeExprFa.Result.At
        assertEquals(java.time.LocalDateTime.of(2026, 12, 25, 20, 0), at.at)
        val q = ir.dastyar.agent.schedule.TaskIntentFa.analyze("فردا ساعت ۹ صبح تو تلگرام به مامانم پیام بده که تولدت مبارک", now)!!
        assertEquals(ir.dastyar.agent.schedule.TaskIntentFa.Kind.TELEGRAM, q.kind)
        assertEquals("تولدت مبارک", q.text)
        // واتساپ و پیامک دست نخورده
        assertEquals(ir.dastyar.agent.schedule.TaskIntentFa.Kind.MESSENGER, ir.dastyar.agent.schedule.TaskIntentFa.analyze("فردا ساعت ۹ تو واتساپ به سعید پیام بده که میام", now)!!.kind)
        assertEquals(ir.dastyar.agent.schedule.TaskIntentFa.Kind.SMS, ir.dastyar.agent.schedule.TaskIntentFa.analyze("فردا ساعت ۹ به سعید پیام بده که میام", now)!!.kind)
        assertTrue(ir.dastyar.agent.schedule.TaskIntentFa.userAsked(ir.dastyar.agent.schedule.OpType.TELEGRAM, "جمعه ساعت ۸ تو تلگرام به سعید بگو سلام"))
        assertFalse(ir.dastyar.agent.schedule.TaskIntentFa.userAsked(ir.dastyar.agent.schedule.OpType.TELEGRAM, "جمعه ساعت ۸ به سعید پیام بده"))
    }

    @Test fun telegramFlowDecisions() {
        val tf = ir.dastyar.agent.schedule.TelegramFlow
        assertEquals("org.telegram.messenger.web", tf.pickPackage { it == "org.telegram.messenger.web" || it == "org.thunderdog.challegram" })
        assertNull(tf.pickPackage { false })
        assertEquals("tg://resolve?domain=saeed_k", tf.chatUri("@saeed_k", "09121234567"))
        assertEquals("tg://resolve?phone=989121234567", tf.chatUri(null, "0912 123 4567"))
        assertNull(tf.chatUri(null, "12"))
        val at = java.time.LocalDateTime.of(2026, 12, 25, 20, 0)
        assertNull(tf.precheck("org.telegram.messenger", false, "سلام", false, at, now, true))
        assertEquals(TelegramFlow.Block.LOCKED, tf.precheck("org.telegram.messenger", true, "سلام", false, at, now, true))
        assertEquals(TelegramFlow.Block.NOT_INSTALLED, tf.precheck(null, false, "سلام", false, at, now, true))
        assertEquals(TelegramFlow.Block.REPEATING, tf.precheck("org.telegram.messenger", false, "سلام", true, at, now, true))
        assertEquals(TelegramFlow.Block.NO_TEXT, tf.precheck("org.telegram.messenger", false, " ", false, at, now, true))
        assertEquals(TelegramFlow.Block.TOO_SOON, tf.precheck("org.telegram.messenger", false, "سلام", false, now.plusMinutes(1), now, true))
        // برچسب‌های فارسی و انگلیسی
        assertTrue(tf.isScheduleItem("Schedule Message")); assertTrue(tf.isScheduleItem("زمان‌بندی پیام")); assertTrue(tf.isScheduleItem("ارسال زمان‌بندی‌شده"))
        assertFalse(tf.isScheduleItem("Send without sound")); assertFalse(tf.isScheduleItem("ارسال بی‌صدا"))
        assertTrue(tf.isSendButton("Send")); assertTrue(tf.isSendButton("ارسال")); assertFalse(tf.isSendButton("Send without sound"))
        assertTrue(tf.isScheduledIndicator("Scheduled Messages")); assertTrue(tf.isScheduledIndicator("پیام‌های زمان‌بندی‌شده"))
        assertTrue(tf.titleMatches(listOf("Back", "سعید کریمی", "last seen recently"), "سعید کریمی"))
        assertFalse(tf.titleMatches(listOf("Saved Messages", "علی"), "سعید کریمی"))
        assertTrue(tf.failText(TelegramFlow.Stage.VERIFY, true).contains("نگو زمان‌بندی شد"))
    }

    @Test fun telegramConfirmButtonParsing() {
        val tf = ir.dastyar.agent.schedule.TelegramFlow
        val today = java.time.LocalDate.of(2026, 12, 19)
        assertEquals(TelegramFlow.Shown(today, 20, 0), tf.parseButton("Send today at 20:00", today))
        assertEquals(TelegramFlow.Shown(today.plusDays(1), 8, 5), tf.parseButton("Send tomorrow at 8:05 AM", today))
        assertEquals(TelegramFlow.Shown(java.time.LocalDate.of(2026, 12, 25), 20, 0), tf.parseButton("Send on Dec 25 at 8:00 PM", today))
        assertEquals(TelegramFlow.Shown(java.time.LocalDate.of(2027, 1, 3), 9, 30), tf.parseButton("Send on Jan 3 at 09:30", today))
        assertEquals(TelegramFlow.Shown(today, 20, 0), tf.parseButton("ارسال امروز ساعت ۲۰:۰۰", today))
        assertEquals(TelegramFlow.Shown(java.time.LocalDate.of(2026, 12, 25), 20, 0), tf.parseButton("ارسال در ۲۵ دسامبر ساعت ۲۰:۰۰", today))
        // ۴ دی ۱۴۰۵ = ۲۵ دسامبر ۲۰۲۶
        assertEquals(TelegramFlow.Shown(java.time.LocalDate.of(2026, 12, 25), 20, 0), tf.parseButton("ارسال در ۴ دی ساعت ۲۰:۰۰", today))
        assertNull(tf.parseButton("Schedule message", today))
        val target = java.time.LocalDateTime.of(2026, 12, 25, 20, 0)
        assertTrue(tf.matches(tf.parseButton("Send on Dec 25 at 20:00", today), target))
        assertFalse(tf.matches(tf.parseButton("Send on Dec 25 at 20:01", today), target))
        assertEquals(TelegramFlow.Steps(6, -2, 30), tf.steps(TelegramFlow.Shown(today, 22, 30), java.time.LocalDateTime.of(2026, 12, 25, 20, 0)).let { TelegramFlow.Steps(it.days, it.hours, -it.minutes) })
    }
}
