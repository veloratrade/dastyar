package ir.dastyar.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private typealias I9 = TurnIntent.I
private typealias V9 = SpeakerVerify.Verdict

/**
 * ۲.۳۲.۹: قانون‌های §7–§11 + افزوده‌های §1 — همه جدولی (قانون × ورودی). docs/specs/device-2.32.8-fixes.md.
 * ردیف‌های «لاگ» از docs/specs/evidence/device-2.32.8-*.txt آمده‌اند.
 */
class Policy2329Test {

    // ───────────── TurnIntent: همه‌ی فعل‌های پخش، شکل‌های محاوره‌ای و نفی
    @Test fun turnIntent_mediaTable() {
        val rows: List<Pair<String, Set<I9>>> = listOf(
            "آهنگو قطع کن" to setOf(I9.STOP),
            "آهنگ رو قطع کن" to setOf(I9.STOP),
            "آهنگ‌و قطع کن" to setOf(I9.STOP),
            "قطعش کن" to setOf(I9.STOP),
            "قطع کن" to setOf(I9.STOP),
            "بسه" to setOf(I9.STOP),
            "بسه دیگه" to setOf(I9.STOP),
            "خاموشش کن" to setOf(I9.STOP),
            "نگه دار" to setOf(I9.STOP),
            "نگهش دار" to setOf(I9.STOP),
            "استپ کن" to setOf(I9.STOP),
            "استاپ" to setOf(I9.STOP),
            "وایسا" to setOf(I9.STOP),
            "مکث کن" to setOf(I9.STOP),
            "سارا آهنگو قطع کن" to setOf(I9.STOP),
            "بعدی" to setOf(I9.NEXT),
            "آهنگ بعدی" to setOf(I9.NEXT),
            "بزن بعدی" to setOf(I9.NEXT),
            "یه آهنگ دیگه" to setOf(I9.NEXT),
            "ردش کن" to setOf(I9.NEXT),
            "قبلی" to setOf(I9.PREV),
            "آهنگ قبلی رو بذار" to setOf(I9.PREV, I9.PLAY),
            "پخش کن" to setOf(I9.PLAY),
            "ادامه بده" to emptySet(),
            "پخش رو ادامه بده" to setOf(I9.PLAY),
            "آهنگ بذار" to setOf(I9.PLAY),
            "برام آهنگ بذار" to setOf(I9.PLAY),
            "یه آهنگ از شادمهر بذار" to setOf(I9.PLAY),
            "سیاوش قمیشی رو پلی کن" to setOf(I9.PLAY),
            "صدا رو زیاد کن" to setOf(I9.VOL_UP),
            "صداشو بلند کن" to setOf(I9.VOL_UP),
            "بلندتر" to setOf(I9.VOL_UP),
            "صدا رو کم کن" to setOf(I9.VOL_DOWN),
            "یواشتر" to setOf(I9.VOL_DOWN),
            "صدا رو کمتر کن" to setOf(I9.VOL_DOWN),
            "بی صدا کن" to setOf(I9.MUTE),
            "سایتش رو باز کن" to setOf(I9.OPEN),
            "تو گوگل سرچ کن" to setOf(I9.OPEN),
            // لاگ ۲.۳۲.۸: هیچ نیت پخش/صدا نیست
            "آهنگ‌تونو" to emptySet(),
            "صدامش قشنگ تر" to emptySet(),
            "صدامش قشنگ‌تره" to emptySet(),
            "هوای الان تهران چطوره؟" to emptySet(),
            "زنگ بزن به علی" to emptySet(),
            "آلارم بذار برای ساعت ۷" to emptySet(),
            "بزن بریم" to emptySet(),
        )
        for ((t, want) in rows) assertEquals("«$t»", want, TurnIntent.of(t).wanted)
    }

    @Test fun turnIntent_negations() {
        val rows: List<Triple<String, Set<I9>, Set<I9>>> = listOf(
            Triple("آهنگو قطع نکن", emptySet(), setOf(I9.STOP)),
            Triple("قطعش نکن", emptySet(), setOf(I9.STOP)),
            Triple("آهنگ نذار", emptySet(), setOf(I9.PLAY)),
            Triple("آهنگ نذار، پادکست بذار", setOf(I9.PLAY), setOf(I9.PLAY)),
            Triple("صدا رو زیاد نکن", emptySet(), setOf(I9.VOL_UP)),
            Triple("نمی‌خوام آهنگ بعدی", emptySet(), setOf(I9.NEXT)),
            Triple("نه، قطعش کن", setOf(I9.STOP), emptySet()),
            Triple("نه قطعش کن", setOf(I9.STOP), emptySet()),
        )
        for ((t, w, n) in rows) { val r = TurnIntent.of(t); assertEquals("wanted «$t»", w, r.wanted); assertEquals("negated «$t»", n, r.negated) }
    }

    // ───────────── §7 FinalTranscript: متن روی صفحه = متن اجرا
    @Test fun finalTranscript_table() {
        data class R(val live: String?, val final: Boolean, val stt: String, val pick: FinalTranscript.Pick)
        val rows = listOf(
            // لاگ ۲.۳۲.۸ ۲۱:۰۸:۳۳ (صفحه «آهنگو قطع کن»، رونویسی «آهنگ‌تونو») ⇒ هیچ اجرایی، یک سؤال
            R("آهنگو قطع کن", true, "آهنگ‌تونو", FinalTranscript.Pick.ASK),
            R("آهنگو قطع کن", true, "آهنگ رو قطع کن", FinalTranscript.Pick.STT),
            R("قطع کن", true, "آهنگو قطع کن", FinalTranscript.Pick.STT),
            R("آهنگ بعدی", true, "آهنگ قبلی", FinalTranscript.Pick.ASK),
            R("آهنگو قطع نکن", true, "آهنگو قطع کن", FinalTranscript.Pick.ASK),
            R("ساعت چنده", true, "ساعت چند است", FinalTranscript.Pick.STT),
            R("سارا ساعت چنده", true, "ساعت چنده", FinalTranscript.Pick.STT),
            R(null, false, "آهنگو قطع کن", FinalTranscript.Pick.STT),
            R("", true, "آهنگو قطع کن", FinalTranscript.Pick.STT),
            // حدس لحظه‌ای (نه نهایی) هرگز سؤال نمی‌سازد
            R("آهنگو", false, "آهنگو قطع کن", FinalTranscript.Pick.STT),
            R("یه چیزی که خیلی طولانیه و هشت کلمه بیشتر داره صدا رو زیاد کن لطفا", true, "یه چیزی", FinalTranscript.Pick.ASK_REPEAT),
        )
        for (r in rows) assertEquals("${r.live} / ${r.stt}", r.pick, FinalTranscript.decide(r.live, r.final, r.stt, "سارا").pick)
        val d = FinalTranscript.decide("آهنگو قطع کن", true, "آهنگ‌تونو", "سارا")
        assertEquals("آهنگو قطع کن", d.text)
        assertEquals("منظورت «آهنگو قطع کن» بود؟", d.question)
    }

    // ───────────── §8 ActionAgreement: اقدام × متن
    private fun mc(a: String) = JSONObject().put("action", a)

    @Test fun actionAgreement_table() {
        data class R(val text: String, val tool: String, val args: JSONObject?, val agree: Boolean?, val asked: String? = null)
        val rows = listOf(
            R("آهنگو قطع کن", "media_control", mc("pause"), true),
            R("آهنگو قطع کن", "media_control", mc("next"), false),
            R("آهنگو قطع کن", "play_media", JSONObject().put("query", "آهنگ"), false),
            R("بسه", "media_control", mc("stop"), true),
            R("آهنگ بعدی", "media_control", mc("next"), true),
            R("آهنگ بعدی", "play_media", JSONObject(), true),
            R("یه آهنگ دیگه بذار", "play_media", JSONObject(), true),
            R("آهنگ قبلی", "media_control", mc("next"), false),
            R("صدا رو زیاد کن", "media_control", mc("volume_up"), true),
            R("صدا رو زیاد کن", "media_control", mc("volume_down"), false),
            R("قطعش نکن", "media_control", mc("pause"), false),
            // لاگ ۲.۳۲.۸
            R("صدامش قشنگ تر", "media_control", mc("volume_up"), false),        // ۲۰:۱۵:۳۶
            R("صدامش قشنگ‌تره", "media_control", mc("volume_up"), false),       // ۲۰:۱۵:۵۷
            R("آهنگ‌تونو", "play_media", JSONObject().put("query", "آهنگ"), false), // ۲۱:۰۸:۳۵
            R("هوای الان تهران چطوره؟", "open_url", JSONObject().put("url", "https://x"), false), // ۲۰:۱۳:۲۲
            R("آهنگ بذار", "play_media", JSONObject(), true),                   // ۲۱:۰۷:۵۷
            R("سایت دیجی کالا رو باز کن", "open_url", JSONObject(), true),
            // «آره» به سؤال ولورا: نیت از خود سؤال
            R("آره", "media_control", mc("pause"), true, asked = "آهنگ رو قطع کنم؟"),
            R("آره", "play_media", JSONObject(), true, asked = "آهنگ بذارم؟"),
            R("آره", "media_control", mc("next"), false, asked = "آهنگ رو قطع کنم؟"),
            R("آره", "media_control", mc("pause"), false),
            R("نه", "media_control", mc("pause"), false, asked = "آهنگ رو قطع کنم؟"),
            R("شادمهر", "play_media", JSONObject().put("query", "شادمهر"), true, asked = "چه آهنگی بذارم؟"),
            R("صدامش قشنگ تر", "media_control", mc("volume_up"), false, asked = "چه آهنگی بذارم؟"),
            // وضعیت و ابزارهای بیرون از جدول
            R("آهنگ چی بود", "media_control", mc("status"), true),
            R("به علی زنگ بزن", "place_call", JSONObject(), null),
        )
        // جواب سؤال خود مدل (کار در جریان): نیت از درخواست اول/سؤال
        assertTrue(ActionAgreement.decide("شادمهر", null, "play_media", JSONObject(), task = "کدوم خواننده؟ یه آهنگ بذار") == ActionAgreement.Verdict.Agree)
        assertTrue(ActionAgreement.decide("ادامه بده", null, "play_media", JSONObject(), task = "آهنگ شادمهر رو پخش کن") == ActionAgreement.Verdict.Agree)
        assertTrue(ActionAgreement.decide("ادامه بده", null, "play_media", JSONObject()) is ActionAgreement.Verdict.Mismatch)
        assertTrue(ActionAgreement.decide("قطعش نکن", null, "media_control", mc("pause"), task = "آهنگ رو قطع کن") is ActionAgreement.Verdict.Mismatch)
        for (r in rows) {
            val v = ActionAgreement.decide(r.text, r.asked, r.tool, r.args)
            when (r.agree) {
                true -> assertTrue("${r.text} → ${r.tool}: $v", v == ActionAgreement.Verdict.Agree)
                false -> assertTrue("${r.text} → ${r.tool}: $v", v is ActionAgreement.Verdict.Mismatch)
                null -> assertTrue("${r.text} → ${r.tool}: $v", v == ActionAgreement.Verdict.NotClassified)
            }
        }
    }

    @Test fun actionAgreement_asksAboutWhatWasSaid_andCanonicalAgrees() {
        // آنچه کاربر گفت قطع بود ⇒ سؤال درباره‌ی قطع، نه آهنگ بعدی
        val v = ActionAgreement.decide("آهنگو قطع کن", null, "media_control", mc("next")) as ActionAgreement.Verdict.Mismatch
        assertEquals(I9.STOP, v.ask); assertEquals("آهنگ رو قطع کنم؟", v.question)
        // «آره» ⇒ متن کامل (canonical) که با خودش جور است و محلی اجرا می‌شود
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse(v.canonical))
        // هیچ نیتی در متن ⇒ سؤال درباره‌ی همان اقدام
        val w = ActionAgreement.decide("صدامش قشنگ تر", null, "media_control", mc("volume_up")) as ActionAgreement.Verdict.Mismatch
        assertEquals("صدا رو زیاد کنم؟", w.question)
        assertEquals(MediaCommands.Cmd.VOLUME_UP, MediaCommands.parse(w.canonical))
        // هر سؤال: جمله‌ی تأیید مجاز (SelfLine CONFIRM) و دوم‌شخص
        for (i in I9.values()) {
            val q = ActionAgreement.askFor(i, if (i == I9.OPEN) "open_url" else "media_control", JSONObject(), "هوا چطوره")
            assertTrue("$i ${q.first}", SelfLine.ok(q.first, SelfLine.Purpose.CONFIRM))
            assertTrue("$i canonical agrees", ActionAgreement.decide(q.third, null, if (i == I9.OPEN) "open_url" else "media_control",
                mc(when (i) { I9.STOP -> "pause"; I9.NEXT -> "next"; I9.PREV -> "previous"; I9.PLAY -> "play"; I9.VOL_UP -> "volume_up"; I9.VOL_DOWN -> "volume_down"; I9.MUTE -> "mute"; I9.OPEN -> "" })) == ActionAgreement.Verdict.Agree)
        }
    }

    // ───────────── §9 PersonCheck + VerbatimCheck + SelfLine R5
    @Test fun person_table() {
        val wrong = listOf("صدامو نشناختم", "صدام رو درست نشناختم؛ یه بار دیگه بگو.", "حرفمو نشنیدم", "منو نشناختم")
        val right = listOf("صداتو نشناختم", "صدات رو درست نشناختم؛ یه بار دیگه بگو.", OwnerGate.repeatLine(null).first, OwnerGate.repeatLine(OwnerGate.Evidence.SHORT).first,
            ConfirmGate.GIVE_UP_SHOWN, ConfirmGate.ASK_AGAIN_SHOWN, RepeatPlan.PAUSED_SHOWN, "صدام یه لحظه قطع شد؛ با این صدا ادامه می‌دم.", TurnFallback.DIDNT_GET)
        for (t in wrong) { assertTrue(t, PersonCheck.wrongPerson(t)); assertFalse(t, SelfLine.ok(t, SelfLine.Purpose.FALLBACK)) }
        for (t in right) assertFalse(t, PersonCheck.wrongPerson(t))
    }

    @Test fun verbatim_table() {
        data class R(val expected: String, val heard: String?, val r: VerbatimCheck.Result)
        val rows = listOf(
            // گزارش صاحب گوشی (۲.۳۲.۸): «صدات رو درست نشناختم» خوانده شد «صدامو نشناختم»
            R("صِدات رو دُرُست نَشِناختَم؛ یه بارِ دیگه بِگو.", "صدامو نشناختم، یه بار دیگه بگو.", VerbatimCheck.Result.DEVIATED),
            R("صِدات رو دُرُست نَشِناختَم؛ یه بارِ دیگه بِگو.", "صدات رو درست نشناختم یه بار دیگه بگو", VerbatimCheck.Result.OK),
            R("صِدات رو دُرُست نَشِناختَم؛ یه بارِ دیگه بِگو.", "صداتو درست نشناختم، یه بار دیگه بگو.", VerbatimCheck.Result.OK),
            R("حرفت رو نفهمیدم.", "حرفمو نفهمیدم.", VerbatimCheck.Result.DEVIATED),
            R("جانَم؟", "جانم؟", VerbatimCheck.Result.OK),
            R("جانَم؟", "سلام، چطور می‌تونم کمکت کنم؟ بگو چی کار کنم", VerbatimCheck.Result.DEVIATED),
            R("آهَنگ رو قَطع کُنَم؟", "آهنگ رو قطع کنم؟", VerbatimCheck.Result.OK),
            R("ساعت هفت و ربعه.", "خب بذار ببینم، ساعت هفت و ربعه.", VerbatimCheck.Result.DEVIATED),
            R("ساعت هفت و ربعه.", "", VerbatimCheck.Result.UNKNOWN),
            R("ساعت هفت و ربعه.", null, VerbatimCheck.Result.UNKNOWN),
        )
        for (r in rows) assertEquals("${r.expected} / ${r.heard}", r.r, VerbatimCheck.check(r.expected, r.heard).result)
    }

    /** هیچ متن ثابتی در کد (هر رشته‌ی فارسی) درباره‌ی صدا/حرف کاربر اول‌شخص نیست (R5) */
    @Test fun person_allFixedLinesInSource() {
        val src = File("src/main/java").takeIf { it.exists() } ?: return
        val bad = ArrayList<String>()
        src.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") && it.name != "Policy2329.kt" }.forEach { f ->
            Regex("\"([^\"\\n]*[\\u0600-\\u06FF][^\"\\n]*)\"").findAll(f.readText()).forEach { m ->
                if (PersonCheck.wrongPerson(m.groupValues[1])) bad.add("${f.name}: ${m.groupValues[1]}")
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    // ───────────── §10 FillerRule + WaitSpeech
    @Test fun filler_table() {
        val rows = listOf(
            "دارم فکر می‌کنم…" to "",
            "یه لَحظه، دارَم فِکر می‌کُنَم…" to "",
            "فکر می‌کنم…" to "",
            "بذار ببینم…" to "",
            "بذار ببینم، فردا هوا آفتابیه." to "فردا هوا آفتابیه.",
            "خب بذار فکر کنم. ساعت هفته." to "ساعت هفته.",
            "صبر کن، دارم نگاه می‌کنم…" to "",
            "صَبر کُن، دارَم نِگاه می‌کُنَم…" to "",
            "یه لحظه، الان میگم." to "",
            "امم، باشه." to "باشه.",
            "دارم آهنگ رو پیدا می‌کنم." to "",
            // محتوا دست نمی‌خورد
            "فکر می‌کنم فردا بارون بیاد." to "فکر می‌کنم فردا بارون بیاد.",
            "صبر کن تا آهنگ تموم بشه." to "صبر کن تا آهنگ تموم بشه.",
            "زنگ زدم." to "زنگ زدم.",
            "ساعت هفت و ربعه." to "ساعت هفت و ربعه.",
            "آهنگ رو قطع کردم." to "آهنگ رو قطع کردم.",
        )
        for ((t, want) in rows) assertEquals("«$t»", want, FillerRule.strip(t))
        // «یه لحظه»ی خود قانون: فقط با استثنای صریح
        assertTrue(WaitSpeech.isOwnAck(WaitSpeech.ACK_SPOKEN)); assertTrue(WaitSpeech.isOwnAck(WorkNarrator.ACK))
        assertEquals("", FillerRule.strip(WaitSpeech.ACK_SPOKEN))
        // هیچ جمله‌ی ثابت انتظار/سلام قدیمی «فکر می‌کنم» ندارد
        for (a in Vary.ACKS) assertTrue(a, WaitSpeech.isOwnAck(a))
    }

    @Test fun waitSpeech_table() {
        data class R(val ms: Long, val phone: Boolean, val tone: Boolean, val ack: Boolean, val blocked: Boolean, val act: WaitSpeech.Act)
        val rows = listOf(
            R(500, true, false, false, false, WaitSpeech.Act.NONE),
            R(1300, true, false, false, false, WaitSpeech.Act.TONE),
            R(1300, false, false, false, false, WaitSpeech.Act.TONE),
            R(2500, false, true, false, false, WaitSpeech.Act.NONE),
            R(4100, false, true, false, false, WaitSpeech.Act.NONE),     // پرسش: هرگز «یه لحظه»
            R(4100, true, true, false, false, WaitSpeech.Act.ACK),
            R(4100, true, false, false, false, WaitSpeech.Act.ACK),
            R(9000, true, true, true, false, WaitSpeech.Act.NONE),       // یک بار در هر نوبت
            R(9000, true, false, false, true, WaitSpeech.Act.NONE),      // ولورا حرف می‌زند / جواب نهایی / تماس
        )
        for (r in rows) assertEquals(r.toString(), r.act, WaitSpeech.decide(r.ms, r.phone, r.tone, r.ack, r.blocked))
        val phone = listOf("به علی زنگ بزن", "آهنگ بذار", "تو تلگرام به سارا پیام بده سلام", "اسکرین شات بگیر", "آلارم بذار ساعت ۷")
        val notPhone = listOf("هوای تهران چطوره؟", "پایتخت فرانسه کجاست", "چرا آسمون آبیه", "")
        for (t in phone) assertTrue(t, WaitSpeech.isPhoneTask(t))
        for (t in notPhone) assertFalse(t, WaitSpeech.isPhoneTask(t))
        assertEquals(null, WaitSpeech.narration("دارَم آهَنگ رو پِیدا می‌کُنَم."))
    }

    // ───────────── §11 ConfirmGate
    @Test fun confirmGate_table() {
        val rej = 0.33
        data class R(val name: String, val v: V9, val s: Double, val f: Int, val sv: Boolean, val d: ConfirmGate.D,
                     val dirty: Boolean = false, val ownerOnly: Boolean = false, val lock: Boolean = true)
        val rows = listOf(
            R("verified", V9.VERIFIED, 0.60, 70, true, ConfirmGate.D.ACCEPT),
            R("short «آره» ≥ reject in owner's task", V9.UNSURE, 0.36, 45, true, ConfirmGate.D.ACCEPT),
            R("unsure ≥ reject (80–199 frames) in owner's task — 2.32.8 ignored it", V9.UNSURE, 0.40, 120, true, ConfirmGate.D.ACCEPT),
            R("clearly other voice", V9.REJECTED, 0.10, 120, true, ConfirmGate.D.IGNORE),
            R("clearly other voice, long", V9.REJECTED, 0.05, 260, true, ConfirmGate.D.IGNORE),
            R("short and low — cannot tell", V9.UNSURE, 0.10, 62, true, ConfirmGate.D.ASK_AGAIN),
            R("no vector", V9.UNSURE, Double.NaN, 0, true, ConfirmGate.D.ASK_AGAIN),
            R("overlaps Velora's question", V9.UNSURE, 0.40, 90, true, ConfirmGate.D.ASK_AGAIN, dirty = true),
            R("verified over Velora's sound", V9.VERIFIED, 0.50, 90, true, ConfirmGate.D.ACCEPT, dirty = true),
            R("task not started by a verified owner turn", V9.UNSURE, 0.40, 90, false, ConfirmGate.D.ASK_AGAIN),
            R("not verified task, clearly other", V9.REJECTED, 0.05, 120, false, ConfirmGate.D.IGNORE),
            R("owner-only (guest task): unsure is not enough", V9.UNSURE, 0.40, 120, true, ConfirmGate.D.IGNORE, ownerOnly = true),
            R("owner-only: verified", V9.VERIFIED, 0.60, 120, true, ConfirmGate.D.ACCEPT, ownerOnly = true),
            R("lock off", V9.REJECTED, 0.0, 300, false, ConfirmGate.D.ACCEPT, lock = false),
        )
        for (r in rows) assertEquals(r.name, r.d, ConfirmGate.decide(ConfirmGate.In(r.lock, r.ownerOnly, r.sv, r.v, r.s, r.f, rej, r.dirty)).first)
    }

    /** تضمین: صدای «آشکارا دیگری» (زیر مرز رد با گفتار کافی و تمیز) هرگز تأیید را نمی‌پذیرد — در هر وضعیتی */
    @Test fun confirmGate_clearlyOtherNeverAccepted() {
        for (sv in listOf(true, false)) for (oo in listOf(true, false)) for (f in listOf(80, 120, 200, 400)) for (s in listOf(-0.1, 0.0, 0.1, 0.2, 0.32))
            assertTrue("sv=$sv oo=$oo f=$f s=$s", ConfirmGate.decide(ConfirmGate.In(true, oo, sv, V9.REJECTED, s, f, 0.33)).first != ConfirmGate.D.ACCEPT)
    }

    // ───────────── §1 افزوده: RepeatPlan و RuntimeVoiceHealth و تطبیق
    @Test fun repeatPlan_table() {
        // لاگ ۲.۳۲.۸ ۲۱:۰۸:۰۶ (آهنگ ولورا روی کل دستور، رونویسی خالی) ⇒ مکث و گوش دادن، فرصت دوباره‌پرسیدن مصرف نمی‌شود
        assertEquals(RepeatPlan.Plan.PAUSE_AND_LISTEN, RepeatPlan.of(ownPlaybackDirty = true, playerPlaying = true, transcriptBlank = true))
        assertEquals(RepeatPlan.Plan.SAY_DIDNT_HEAR, RepeatPlan.of(ownPlaybackDirty = true, playerPlaying = false, transcriptBlank = true))
        assertEquals(RepeatPlan.Plan.SAY_DIDNT_HEAR, RepeatPlan.of(false, false, true))
        assertEquals(RepeatPlan.Plan.SAY_REPEAT, RepeatPlan.of(false, false, false))
        assertEquals(RepeatPlan.Plan.SAY_REPEAT, RepeatPlan.of(false, true, false))
        assertFalse(RepeatPlan.consumesRetry(RepeatPlan.Plan.PAUSE_AND_LISTEN)); assertFalse(RepeatPlan.consumesRetry(RepeatPlan.Plan.SAY_DIDNT_HEAR))
        assertTrue(RepeatPlan.consumesRetry(RepeatPlan.Plan.SAY_REPEAT))
    }

    @Test fun profileHealth_table() {
        // لاگ‌های ۲.۳۲.۷/۸: نوبت‌های تمیز صاحب گوشی 0.45–0.75، میانه ~0.6 ⇒ پیشنهاد ثبت دوباره نه
        assertFalse(RuntimeVoiceHealth.suggestReenroll(listOf(0.66, 0.62, 0.45, 0.58, 0.63, 0.46, 0.47, 0.50, 0.72, 0.69), 0.45))
        assertTrue(RuntimeVoiceHealth.suggestReenroll(listOf(0.46, 0.47, 0.49, 0.45, 0.50, 0.48), 0.45))
        assertFalse(RuntimeVoiceHealth.suggestReenroll(listOf(0.46, 0.47), 0.45))  // نمونه کم
    }

    @Test fun adaptation_twoTiers_neverLowersThreshold() {
        val base = FloatArray(192) { if (it == 0) 1f else 0f }
        val p = SpeakerVerify.Profile(List(8) { i -> FloatArray(192) { j -> if (j == 0) 1f else if (j == i + 1) 0.4f else 0f } }, engine = SpkEngines.CAMPP)
        val acc = SpeakerVerify.acceptThreshold(p)
        assertTrue(SpeakerVerify.shouldAdapt(acc + 0.04, 160, p, unlocked = true))
        assertFalse(SpeakerVerify.shouldAdapt(acc + 0.04, 100, p, unlocked = true))   // کوتاه با فاصله‌ی کم
        assertTrue(SpeakerVerify.shouldAdapt(acc + 0.11, 95, p, unlocked = true))     // دستور کوتاه واقعی، فاصله‌ی زیاد
        assertFalse(SpeakerVerify.shouldAdapt(acc + 0.2, 60, p, unlocked = true))     // زیر MIN_FRAMES
        assertFalse(SpeakerVerify.shouldAdapt(acc + 0.2, 300, p, unlocked = false))
        assertFalse(SpeakerVerify.shouldAdapt(acc + 0.2, 300, p, unlocked = true, guestActive = true))
        val after = SpeakerVerify.adapt(p, base)
        assertEquals(acc, SpeakerVerify.acceptThreshold(after), 1e-9)   // آستانه فقط از ثبت
    }
}
