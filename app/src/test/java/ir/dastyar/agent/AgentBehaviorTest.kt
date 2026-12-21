package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * رفتار عامل: تأیید طبیعی، تپ دقیق، بیدارباش زیر موزیک، حافظه‌ی گفت‌وگو و صدا.
 */
class AgentBehaviorTest {

    // ── سؤال کمتر ─────────────────────────────────────────────────────────
    private val naturalYes = listOf("برو", "بفرما", "حله", "اوکیه", "آره دیگه", "آره بفرستش", "بله بله", "حتماً", "انجامش بده",
        "بزن بره", "آره بابا", "ردیفه", "اوکی", "یس", "حتما بفرست", "آره آره", "اره اصلا بفرست", "آره، صبر نکن بفرست", "بفرست بره", "مشکلی نیست", "خوبه بفرست", "درسته بزن")

    @Test fun yesNo_naturalPersianYes() = naturalYes.forEach { assertEquals(it, "yes", VoiceText.yesNoVerdict(it)) }

    @Test fun yesNo_negativesStillNo() {
        listOf("نه", "اصلا", "صبر کن", "نه نفرست", "اصلا نفرست", "هرگز", "وایسا", "آره، نه صبر کن", "فعلاً نه", "نمی‌خوام").forEach { assertEquals(it, "no", VoiceText.yesNoVerdict(it)) }
        // «بله؟» پرسشی هنوز تأیید نیست
        assertNull(VoiceText.yesNoVerdict("بله؟"))
    }

    @Test fun classifier_parsesAnswerTextOnly() {
        assertEquals("yes", GeminiClient.parseYesNo("yes"))
        assertEquals("yes", GeminiClient.parseYesNo(" Yes.\n"))
        assertEquals("no", GeminiClient.parseYesNo("no"))
        assertEquals("unclear", GeminiClient.parseYesNo(""))
        assertEquals("unclear", GeminiClient.parseYesNo("nothing"))
        val raw = """{"candidates":[{"content":{"parts":[{"text":"thinking…","thought":true},{"text":"yes"}]},"finishReason":"STOP"}]}"""
        assertEquals("yes", GeminiClient.answerText(raw))
        assertEquals("", GeminiClient.answerText("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}"""))
        assertEquals("minimal", GeminiClient.thinkingLevelFor("off"))
        assertEquals("low", GeminiClient.thinkingLevelFor("low"))
    }

    @Test fun confirmAsk_atMostOneReask() {
        assertEquals(2, ConfirmAsk.VOICE_ATTEMPTS)
        assertNotNull(ConfirmAsk.reprompt(0, true))
        assertNull(ConfirmAsk.reprompt(1, true))
        assertNull(ConfirmAsk.reprompt(1, false))
        // دوباره‌پرسیدن کوتاه است، نه کل سؤال
        assertTrue(ConfirmAsk.reprompt(0, true)!!.length < 20)
    }

    @Test fun confirmScope_sameButtonMovedIsSameTarget() {
        val s = ConfirmScope(); s.newTask(1)
        val before = ConfirmScope.elementTarget("ارسال", "org.telegram.messenger:id/send")
        val after = ConfirmScope.elementTarget("ارسال ", "org.telegram.messenger:id/send")
        s.approve(ConfirmScope.Key(Risk.DELETE, "org.telegram.messenger", before))
        assertTrue(s.consume(ConfirmScope.Key(Risk.DELETE, "org.telegram.messenger", after)))
        // تلاش دوباره‌ی همان اقدام: یک بار دیگر بی‌سؤال، بعد دوباره می‌پرسد
        assertTrue(s.consume(ConfirmScope.Key(Risk.DELETE, "org.telegram.messenger", before)))
        assertFalse(s.consume(ConfirmScope.Key(Risk.DELETE, "org.telegram.messenger", before)))
        // دکمه‌ی دیگری نه
        s.approve(ConfirmScope.Key(Risk.DELETE, "p", before))
        assertFalse(s.consume(ConfirmScope.Key(Risk.DELETE, "p", ConfirmScope.elementTarget("حذف همه", "p:id/delete_all"))))
    }

    @Test fun confirmScope_draftNormalised() {
        assertEquals(ConfirmScope.draftTarget("فردا میام."), ConfirmScope.draftTarget("فردا میام"))
        assertEquals(ConfirmScope.draftTarget("می‌آم 🙂"), ConfirmScope.draftTarget("میآم"))
        assertEquals(ConfirmScope.draftTarget("سلام،  علی!"), ConfirmScope.draftTarget("سلام علی"))
        assertTrue(ConfirmScope.draftTarget("فردا میام") != ConfirmScope.draftTarget("پول رو بفرست"))
    }

    @Test fun confirmScope_rejectRememberedForTask() {
        val s = ConfirmScope(); s.newTask(1)
        val k = ConfirmScope.Key(Risk.PAYMENT, "ir.shop", ConfirmScope.elementTarget("پرداخت", null))
        s.reject(k)
        assertTrue(s.isRejected(k))
        s.newTask(2)
        assertFalse(s.isRejected(k))
    }

    @Test fun askUserYes_bridgesToApproval() {
        val s = ConfirmScope(); s.newTask(1)
        // «همینو برای علی بفرستم؟» → آره: همان ارسال (هر اپ) یک بار دیگر پرسیده نمی‌شود
        s.approve(ConfirmScope.Key(Risk.SEND_MESSAGE, ConfirmScope.ANY, ConfirmScope.questionTarget("فردا میام")), uses = 1)
        assertTrue(s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, "org.telegram.messenger", ConfirmScope.draftTarget("فردا میام."))))
        assertFalse(s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, "org.telegram.messenger", ConfirmScope.draftTarget("فردا میام"))))
        // متن دیگر را پوشش نمی‌دهد
        s.approve(ConfirmScope.Key(Risk.SEND_MESSAGE, ConfirmScope.ANY, ConfirmScope.questionTarget("فردا میام")), uses = 1)
        assertFalse(s.consume(ConfirmScope.Key(Risk.SEND_MESSAGE, "x", ConfirmScope.draftTarget("پول رو بفرست"))))
        assertFalse(s.consume(ConfirmScope.Key(Risk.PAYMENT, "x", ConfirmScope.draftTarget("فردا میام"))))
        // ریسک از خود سؤال
        assertEquals(Risk.SEND_MESSAGE, QuestionApproval.riskOf(null, "پیامو برای علی بفرستم؟"))
        assertEquals(Risk.CALL, QuestionApproval.riskOf("", "به مامان زنگ بزنم؟"))
        assertEquals(Risk.PAYMENT, QuestionApproval.riskOf("payment", "ادامه بدم؟"))
        assertEquals(Risk.NONE, QuestionApproval.riskOf("none", "کدوم آهنگ؟"))
    }

    @Test fun safetyGuard_benignNavigationIsNotRisky() {
        listOf("سبد خرید" to "com.digikala", "Subscribe" to "com.google.android.youtube", "روش پرداخت" to "com.digikala",
            "تاریخچه خرید" to "com.digikala", "ارسال رایگان" to "com.digikala", "پاک کردن جستجو" to "com.android.chrome",
            "حذف فیلتر" to "ir.divar", "Post" to "com.digikala", "Remove ads" to "com.google.android.youtube").forEach { (l, p) ->
            assertEquals("$l@$p", Risk.NONE, SafetyGuard.detect(l, p))
        }
    }

    @Test fun safetyGuard_realCommitPointsStillConfirmed() {
        assertEquals(Risk.PAYMENT, SafetyGuard.detect("پرداخت", "com.digikala"))
        assertEquals(Risk.PAYMENT, SafetyGuard.detect("ثبت سفارش", "com.digikala"))
        assertEquals(Risk.PAYMENT, SafetyGuard.detect("پرداخت و ثبت سفارش از سبد خرید", "com.digikala"))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.detect("ارسال", "org.telegram.messenger"))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.detect("Post", "com.instagram.android"))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.detect("Post", "com.reddit.frontpage"))
        assertEquals(Risk.DELETE, SafetyGuard.detect("حذف", "com.sec.android.gallery3d"))
        assertEquals(Risk.DELETE, SafetyGuard.detect("Remove from Watch later", "com.google.android.youtube"))
    }

    @Test fun submitRisk_onlyMessageFieldsOrMessengers() {
        listOf(Triple("com.google.android.apps.translate", "com.google.android.apps.translate:id/edit_input", "Enter text"),
            Triple("com.google.android.keep", null, "Title"), Triple("cab.snapp.passenger", null, "کجا می‌روید؟"),
            Triple("com.digikala", null, "دنبال چی می‌گردی؟"), Triple("com.instagram.android", null, "Phone number, username or email"),
            Triple("com.android.calculator2", null, ""), Triple("ir.mservices.market", null, "Search apps"),
            Triple("org.telegram.messenger", null, "Search"), Triple("com.google.android.apps.maps", null, "Search here")).forEach { (p, id, h) ->
            assertEquals("$p[$h]", Risk.NONE, SafetyGuard.submitRisk(p, id, h, ""))
        }
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("org.telegram.messenger", null, "پیام", ""))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.openai.chatgpt", null, "Message", ""))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.google.android.youtube", null, "Add a comment…", ""))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.whatsapp", null, null, ""))
    }

    @Test fun listRow_previewMentioningRiskIsStillARow() {
        assertTrue(SafetyGuard.isListRow("علی رضایی: پیامتو دیدم، پرداخت رو انجام دادم", "View", "android.view.ViewGroup", null))
        assertTrue(SafetyGuard.isListRow("سبد خرید شما ۳ کالا دارد، مجموع ۱٬۲۵۰٬۰۰۰ تومان", "View", "android.view.ViewGroup", null))
        assertFalse(SafetyGuard.isListRow("Pay 1,250,000 Rial now with your saved card", "View", "android.view.View", null))
        assertFalse(SafetyGuard.isListRow("پرداخت قبض برق — مهلت پرداخت ۲۵ آذر ۱۴۰۵", "View", "android.view.ViewGroup", null))
    }

    // ── حرکت دقیق‌تر ─────────────────────────────────────────────────────
    @Test fun tapTarget_noFarClimb() {
        assertTrue(TapTarget.acceptAncestor(100, 100_000, 0))
        assertTrue(TapTarget.acceptAncestor(1000, 2500, 1))
        assertFalse("whole card", TapTarget.acceptAncestor(1000, 50_000, 1))
        assertFalse("too deep", TapTarget.acceptAncestor(1000, 1500, 4))
    }

    @Test fun windowOrder_appFirstKeyboardHidden() {
        val ws = listOf(WindowOrder.W(WindowOrder.INPUT_METHOD, 30, false, false), WindowOrder.W(WindowOrder.SYSTEM, 40, false, false),
            WindowOrder.W(WindowOrder.APPLICATION, 10, true, false), WindowOrder.W(WindowOrder.APPLICATION, 20, false, true),
            WindowOrder.W(WindowOrder.ACCESSIBILITY_OVERLAY, 50, false, false), WindowOrder.W(WindowOrder.APPLICATION, 15, false, false))
        val o = WindowOrder.order(ws)
        assertEquals(listOf(WindowOrder.APPLICATION to 10, WindowOrder.APPLICATION to 15, WindowOrder.SYSTEM to 40), o.map { it.type to it.layer })
        assertTrue(WindowOrder.keyboardOpen(ws))
    }

    @Test fun shotPolicy_wheneverScreenChanged() {
        assertTrue(ShotPolicy.need(true, false, false, 1, null, false))
        assertTrue(ShotPolicy.need(true, false, false, 2, 1, false))
        assertFalse(ShotPolicy.need(true, false, false, 2, 2, false))
        assertTrue(ShotPolicy.need(true, false, false, 2, 2, true))
        assertFalse("password", ShotPolicy.need(true, true, false, 2, 1, false))
        assertFalse("off", ShotPolicy.need(false, false, false, 2, 1, false))
        // کوچک و سبک برای شبکه‌ی کند: حداکثر ۶۴۰ پیکسل، کیفیت حدود ۵۵
        assertTrue(ShotPolicy.MAX_W <= 640 && ShotPolicy.QUALITY in 50..60)
    }

    @Test fun settle_waitsLongerAfterTap() {
        val (q, cap, ev) = Settle.after("tap")
        assertTrue(ev && q >= 300 && cap in 2000..3000)
        assertTrue(Settle.after("open_app").second >= 2500)
    }

    @Test fun triedLog_keepsWhatWasTried() {
        val t = TriedLog(max = 3)
        t.add("tap", "[5] ارسال", "خطا: انجام نشد")
        t.add("tap", "[5] ارسال", "تپ روی [5] انجام شد.")
        assertEquals(2, t.repeats("tap", "[5] ارسال"))
        repeat(5) { t.add("scroll", "down", "اسکرول شد") }
        assertEquals(3, t.lines.size)
        assertTrue(t.block().contains("تکرار نکن"))
    }

    // ── بیدارباش زیر موزیک ────────────────────────────────────────────────
    @Test fun wakeCapture_music_inlineCommandNotCut() {
        val wc = WakeCapture.forWake(2500.0, commandInline = true, music = true)
        var ms = 0
        var ended = false
        while (ms < 3000) { if (wc.feed(4000.0)) { ended = true; break }; ms += 100 }
        assertFalse("still capturing while the user talks", ended)
        // بعد از دستور، آهنگِ آرام‌شده (۹۰۰) سکوت حساب می‌شود
        var end = -1
        repeat(30) { if (end < 0 && wc.feed(900.0)) end = wc.capMs }
        assertTrue(end in 3000..5000)
    }

    @Test fun wakeCapture_music_nameOnlyThenCommand() {
        val wc = WakeCapture.forWake(2500.0, commandInline = false, music = true)
        var ended = false; var t = 0
        while (!ended && t < 10000) { ended = wc.feed(if (t in 800 until 5800) 4000.0 else 900.0); t += 100 }
        assertTrue(wc.commandStarted)
        assertTrue("captured the whole command", wc.capMs >= 5800)
        assertTrue(wc.thr < 4000.0)
    }

    @Test fun wakeCapture_noMusicUnchanged() {
        // ۲.۲۴: دستوری که در همان نفسِ اسم گفته شد با ۷۰۰ میلی‌ثانیه سکوت تمام می‌شود (قبلاً ۱۲۰۰؛ WakeEos)
        val wc = WakeCapture.forWake(100.0, commandInline = true, music = false, learnedPause = 0)
        var end = -1
        repeat(30) { if (end < 0 && wc.feed(100.0)) end = wc.capMs }
        assertEquals(600, end)   // ۲.۳۲.۲: ۷۰۰ → ۶۰۰
    }

    @Test fun wakeVerify_musicNotSilentlyDropped() {
        assertEquals(WakeVerify.Decision.ACCEPT, WakeVerify.decide(true, "آهنگ بعدی"))
        assertEquals(WakeVerify.Decision.ASK_AGAIN, WakeVerify.decide(true, ""))
        assertEquals(WakeVerify.Decision.REJECT, WakeVerify.decide(false, "ولو کن"))
    }

    // ── حافظه‌ی گفت‌وگو ───────────────────────────────────────────────────
    private class KV : MemKV { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    @Test fun memory_recentTurnsSurviveToolNoise() {
        var now = 1_800_000_000_000L
        val st = MemoryStore(KV()) { now }
        fun task(user: String, reply: String, tools: Int) {
            st.beginTurn(user)
            repeat(tools) { i ->
                st.onTool(if (i % 2 == 0) "tap" else "type_text", JSONObject().put("description", "زدن روی دکمه‌ی شماره $i در صفحه").put("text", "سلام علی جان، فردا ساعت ۸ میام دنبالت"),
                    "تپ روی [$i] انجام شد. صفحه عوض شد: المان‌های تازه: «گفت‌وگوها»، «جستجو»، «علی رضایی»، «آخرین بازدید ۵ دقیقه پیش»، «پیام»".repeat(2))
            }
            st.endTurn(reply); now += 60_000
        }
        task("به علی تو تلگرام بگو فردا ساعت ۸ میام دنبالش", "پیامو برای علی فرستادم.", 9)
        task("آهنگ چاووشی رو پخش کن", "داره پخش می‌شه.", 2)
        task("یه پیام هم برای مریم بفرست همینو", "برای مریم هم فرستادم.", 9)
        task("تنظیمات وای‌فای رو باز کن و خاموشش کن", "وای‌فای خاموش شد.", 8)
        val recent = st.recentTurns()
        assertEquals(4, recent.size)
        assertTrue(recent[0].first.contains("به علی تو تلگرام"))
        assertTrue(recent[0].second.contains("[کارها:"))
        // نتیجه‌ی ابزار فشرده است (نه ۲۲۰ نویسه متن صفحه)
        assertTrue(st.history.turns[0].tools.all { it.result.length <= 90 })
        // همان نوبت‌ها در بلوک سیستم تکرار نمی‌شوند
        assertFalse(st.systemBlock(skipRecent = 4).contains("به علی تو تلگرام"))
    }

    @Test fun coref_sameMessageToAnotherPerson() {
        var now = 1_800_000_000_000L
        val st = MemoryStore(KV()) { now }
        st.beginTurn("به علی پیام بده فردا میام")
        st.onTool("send_message", JSONObject().put("who", "علی").put("text", "فردا میام").put("app", "sms"), "[تأییدشده] پیام برای علی رضایی آماده شد")
        st.endTurn("فرستادم.")
        now += 60_000
        val h = st.resolve("همونو برای مریمم بفرست")?.hint.orEmpty()
        assertTrue(h, h.contains("فردا میام") && h.contains("مریم"))
        val h2 = st.resolve("برای مریم هم بفرست")?.hint.orEmpty()
        assertTrue(h2, h2.contains("فردا میام") && h2.contains("مریم"))
        assertEquals("مریم" to true, Coref.recipient("برای مریمم بفرست"))
        assertEquals("مریم" to false, Coref.recipient("برای مریم بفرست"))
        assertEquals("علی" to true, Coref.recipient("واسه علی هم بفرست"))
    }

    @Test fun coref_thatOtherOneFromLastList() {
        var now = 1_800_000_000_000L
        val st = MemoryStore(KV()) { now }
        st.beginTurn("آخرین pdf رو پیدا کن")
        st.onTool("find_file", JSONObject().put("extension", "pdf"), "3 فایل پیدا شد (تازه‌ترین اول):\nf1: «قرارداد.pdf» — دیروز\nf2: «فاکتور.pdf» — پریروز\nf3: «رزومه.pdf» — هفته پیش")
        st.endTurn("سه تا پیدا کردم.", askedQuestion = true)
        now += 30_000
        val h = st.resolve("اون یکی")?.hint.orEmpty()
        assertTrue(h, h.contains("فاکتور.pdf"))
        val h2 = st.resolve("سومی رو بفرست")?.hint.orEmpty()
        assertTrue(h2, h2.contains("رزومه.pdf"))
        assertTrue(st.systemBlock().contains("آخرین فهرست"))
    }

    @Test fun autoFacts_cuesAndParsing() {
        assertFalse(FactCues.shouldExtract("مامانم اسمش مریمه"))
        assertTrue(FactCues.shouldExtract("به خاطر بسپار مامانم اسمش مریمه"))
        assertTrue(FactCues.shouldExtract("یادت باشه من قهوه بدون شکر می‌خورم"))
        assertFalse(FactCues.shouldExtract("آهنگ بعدی"))
        assertEquals(listOf("مامانِ کاربر اسمش مریمه"), FactCues.parse("```json\n[\"مامانِ کاربر اسمش مریمه\"]\n```"))
        assertEquals(emptyList<String>(), FactCues.parse("nothing"))
        val st = MemoryStore(KV()) { 1L }
        val added = st.addAutoFacts(listOf("مامانِ کاربر اسمش مریمه", "رمز کارت کاربر ۱۲۳۴ است"))
        assertEquals(listOf("مامانِ کاربر اسمش مریمه"), added)
    }

    @Test fun sessionSummaryReplacesOldLines() {
        var now = 1_800_000_000_000L
        val st = MemoryStore(KV()) { now }
        repeat(16 + MemoryStore.SUMMARIZE_AT) { i -> st.beginTurn("کار شماره $i"); st.endTurn("باشه $i"); now += 1000 }
        assertTrue(st.needsSummary())
        assertTrue(st.summaryPrompt().contains("کار شماره 0"))
        st.applySummary("- کاربر چند کار کوچک خواست\n- علی دوست کاربر است")
        assertFalse(st.needsSummary())
        assertTrue(st.systemBlock().contains("علی دوست کاربر است"))
    }

    // ── صدا ───────────────────────────────────────────────────────────────
    @Test fun liveModels_onlyUncappedModelsInOrder() {
        assertEquals(listOf("gemini-4-live", "gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-latest"), Prefs.LIVE_FALLBACKS)
        assertEquals("gemini-4-live", Prefs.liveModelFor("gemini-live-1"))
        assertEquals("gemini-4-live", Prefs.liveModelFor("gemini-3.8-live"))
        assertEquals("gemini-4-live", Prefs.liveModelFor(null))
        assertEquals("gemini-2.5-flash-native-audio-latest", Prefs.liveModelFor("gemini-2.5-flash-native-audio-latest"))
        assertFalse(LiveModels.order(null, "gemini-live-1").contains("gemini-live-1"))
        assertEquals("gemini-4-live", LiveModels.order(null, "gemini-live-1").first())
        // انتخاب کاربر همیشه اول؛ مدلی که قبلاً جایش جواب داده دوم
        assertEquals(listOf("gemini-4-live", "gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-latest"), LiveModels.order("gemini-3.1-flash-live-preview", "gemini-4-live"))
        assertEquals(listOf("gemini-2.5-flash-native-audio-latest", "gemini-3.1-flash-live-preview", "gemini-4-live"), LiveModels.order("gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-latest"))
        assertTrue(LiveModels.isFatal("1007 Invalid voice name"))
        assertTrue(LiveModels.isSlow("setup timeout"))
        // سقف‌ها برای پراکسی/شبکه‌ی کند جا دارند ولی گفت‌وگو را معطل نمی‌کنند
        assertTrue(LiveModels.SETUP_MS in 3500..5000 && LiveModels.FIRST_AUDIO_MS in 4000..5000)
    }

    @Test fun speechLatency_wakeToFirstAudio() {
        SpeechLatency.mark("wake", 1000)
        // ۲.۳۲.۱۲ (LatencyMark): پایان حرف کاربر شمارش تازه است (سکوت فکر کردن کاربر جزو تأخیر ولورا نیست؛ لاگ ۲.۳۲.۱۱ خط ۶۳)
        SpeechLatency.mark("turn", 2500)
        assertEquals("latency: turn→first audio 500ms", SpeechLatency.firstAudio(3000))
        SpeechLatency.mark("wake", 1000)
        assertEquals("latency: wake→first audio 2000ms", SpeechLatency.firstAudio(3000))
        assertNull(SpeechLatency.firstAudio(4000))
    }

    @Test fun narrator_throttle() {
        val n = WorkNarrator(minGapMs = 4500, ackAfterMs = 1000)
        n.newTask(0)
        assertFalse(n.ackDue(500, 0))
        assertTrue(n.ackDue(1100, 0))
        assertFalse("ack once", n.ackDue(5000, 0))
        assertFalse("too soon", n.shouldSay("دارَم واتساپ رو باز می‌کُنَم.", 3000))
        assertTrue(n.shouldSay("دارَم واتساپ رو باز می‌کُنَم.", 6000))
        assertFalse("same phrase twice", n.shouldSay("دارَم واتساپ رو باز می‌کُنَم.", 20000))
        assertTrue(n.shouldSay("دارَم پَیام رو می‌نِویسَم.", 20000))
        assertFalse("single-step task", n.shouldSay("دارَم آهَنگ رو پِیدا می‌کُنَم.", 40000, singleStep = true))
        n.finalStarted()
        assertFalse("never over the final answer", n.shouldSay("دارَم می‌فِرِستَم.", 60000))
        n.newTask(100_000)
        assertTrue(n.shouldSay("دارَم می‌فِرِستَم.", 100_100))
        assertFalse("no ack after a status", n.ackDue(102_000, 100_000))
    }

    @Test fun narrator_phrases() {
        assertEquals("دارَم واتساپ رو باز می‌کُنَم.", WorkNarrator.phraseFor("open_app", JSONObject().put("name", "واتساپ")))
        assertEquals("دارَم می‌فِرِستَم.", WorkNarrator.phraseFor("tap", JSONObject().put("risk", "send_message")))
        assertNull(WorkNarrator.phraseFor("tap", JSONObject().put("risk", "none")))
        assertNull(WorkNarrator.phraseFor("scroll", JSONObject()))
        assertEquals("دارَم جُستِجو می‌کُنَم.", WorkNarrator.phraseFor("type_text", JSONObject().put("submit", true)))
        assertEquals("دارَم پَیام رو می‌نِویسَم.", WorkNarrator.phraseFor("type_text", JSONObject().put("description", "نوشتن پیام")))
    }

    @Test fun model_defaultIsStronger() {
        assertEquals("gemini-4-helium", Prefs.DEFAULT_MODEL)
        listOf("gemini-3.8-flash", "gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-3.5-flash", "gemini-3.6-flash", "gemini-3.7-flash",
            "gemini-4-neon", "gemini-4-carbon", "gemini-4-hydrogen", "gemini-4-argon").forEach { assertTrue(it, Prefs.migrateModel(it)) }
        listOf("gemini-4-helium", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest").forEach { assertFalse(it, Prefs.migrateModel(it)) }
        assertTrue(Prefs.modelLabel("gemini-3.8-flash").contains("محدود"))
        assertEquals("gemini-3.1-flash-lite", Prefs.modelLabel("gemini-3.1-flash-lite"))
        assertTrue(Prefs.SUGGESTED_MODELS.first() == Prefs.DEFAULT_MODEL)
        assertTrue(Prefs.SUGGESTED_MODELS.contains(Prefs.OLD_DEFAULT_MODEL))
    }
}
