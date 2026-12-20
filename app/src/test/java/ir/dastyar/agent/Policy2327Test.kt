package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias VV = SpeakerVerify.Verdict
private typealias W = OwnerGate.Who

/**
 * ۲.۳۲.۷: قانون‌های کلی (docs/specs/policy-rules.md) — همه جدولی (قانون × ورودی)، نه جمله‌ی تکی.
 */
class Policy2327Test {

    // ───────────── قانون ۱: یک دروازه‌ی صدا (OwnerGate) برای همه‌ی مسیرها
    private val acc = 0.40; private val rej = 0.28

    private data class G(
        val name: String, val v: VV, val s: Double, val frames: Int, val expect: W,
        val newSession: Boolean = true, val prev: W? = null, val verified: Boolean = false, val retried: Boolean = false,
        val dirty: Boolean = false, val unreliable: Boolean = false, val duringTask: Boolean = false,
        val awaiting: Boolean = false, val active: Boolean = false, val gs: Double = Double.NaN, val lock: Boolean = true, val replay: Boolean = false,
    )

    private fun run(g: G) = OwnerGate.decide(OwnerGate.Input(g.lock, g.v, g.s, g.frames, acc, rej, g.awaiting, g.active, g.gs, g.newSession, g.prev,
        g.replay, true, contaminated = g.dirty, unreliableAudio = g.unreliable, duringTask = g.duringTask, sessionVerified = g.verified, retried = g.retried))

    private val gateTable = listOf(
        // lock off / replay / engine missing
        G("lock off: anyone", VV.REJECTED, 0.0, 300, W.OPEN, lock = false),
        G("replay", VV.VERIFIED, 0.9, 300, W.IGNORE, replay = true),
        G("engine unavailable", VV.UNAVAILABLE, Double.NaN, 0, W.OPEN),
        // VERIFIED → act, in every path
        G("start verified", VV.VERIFIED, 0.60, 250, W.OWNER),
        G("follow-up verified", VV.VERIFIED, 0.60, 250, W.OWNER, newSession = false, prev = W.OWNER, verified = true),
        G("during task verified", VV.VERIFIED, 0.60, 250, W.OWNER, newSession = false, prev = W.OWNER, verified = true, duringTask = true),
        // باگ ۱ (لاگ ۱۸:۱۷:۳۷): شروع گفت‌وگو نامطمئن ⇒ دیگر «پذیرفته» نیست
        G("BUG1 session start unsure", VV.UNSURE, 0.33, 180, W.REPEAT),
        G("BUG1 unsure after re-ask", VV.UNSURE, 0.33, 180, W.IGNORE, retried = true),
        G("start too short", VV.UNSURE, 0.35, 40, W.REPEAT),
        G("start no vector", VV.UNSURE, Double.NaN, 0, W.REPEAT),
        G("start contaminated", VV.UNSURE, 0.10, 200, W.REPEAT, dirty = true),
        G("start unreliable playback", VV.REJECTED, 0.05, 300, W.REPEAT, unreliable = true),
        // REJECTED long clean → silent; short reject → one re-ask (owner short clean scored 0.04 in logs)
        G("other voice long clean", VV.REJECTED, 0.10, 250, W.IGNORE),
        G("reject short clean", VV.REJECTED, 0.10, 120, W.REPEAT),
        G("reject short clean retried", VV.REJECTED, 0.10, 120, W.IGNORE, retried = true),
        // in session: unsure/contaminated never «owner» (removed lenient branches b, c)
        G("owner session unsure long", VV.UNSURE, 0.33, 250, W.REPEAT, newSession = false, prev = W.OWNER, verified = true),
        G("owner session contaminated", VV.REJECTED, 0.05, 300, W.REPEAT, newSession = false, prev = W.OWNER, verified = true, dirty = true),
        G("owner session reject 118 frames", VV.REJECTED, 0.24, 118, W.REPEAT, newSession = false, prev = W.OWNER, verified = true),
        // short follow-up only after a VERIFIED turn of this session and above reject
        G("short follow-up verified session", VV.UNSURE, 0.30, 40, W.OWNER, newSession = false, prev = W.OWNER, verified = true),
        G("short follow-up below reject", VV.UNSURE, 0.10, 40, W.REPEAT, newSession = false, prev = W.OWNER, verified = true),
        G("short follow-up unverified session", VV.UNSURE, 0.30, 40, W.REPEAT, newSession = false, prev = W.OWNER, verified = false),
        // during task: never asks; anything not verified is ignored
        G("during task unsure", VV.UNSURE, 0.33, 200, W.IGNORE, newSession = false, prev = W.OWNER, verified = true, duringTask = true),
        G("during task contaminated", VV.UNSURE, 0.33, 200, W.IGNORE, newSession = false, prev = W.OWNER, verified = true, duringTask = true, dirty = true),
        G("during task short follow-up", VV.UNSURE, 0.33, 40, W.OWNER, newSession = false, prev = W.OWNER, verified = true, duringTask = true),
        // guest pass keeps working
        G("guest capture", VV.UNSURE, 0.10, 200, W.CAPTURE_GUEST, awaiting = true),
        G("guest capture not on contaminated", VV.UNSURE, 0.10, 200, W.REPEAT, awaiting = true, dirty = true),
        G("guest match", VV.REJECTED, 0.05, 250, W.GUEST, active = true, gs = 0.60),
        G("guest closer but weak", VV.UNSURE, 0.30, 250, W.IGNORE, active = true, gs = 0.33),
        G("owner verified while guest active", VV.VERIFIED, 0.70, 250, W.OWNER, active = true, gs = 0.20),
    )

    @Test fun gate_ruleTable() {
        for (g in gateTable) assertEquals(g.name, g.expect, run(g).who)
    }

    @Test fun gate_unsureIsNeverAnAnswer() {
        // هر ترکیب نامطمئن/کوتاه/آلوده در گفت‌وگوی تأییدنشده: هرگز OWNER
        for (v in listOf(VV.UNSURE, VV.REJECTED)) for (s in listOf(Double.NaN, 0.05, 0.25, 0.35, 0.39)) for (f in listOf(0, 40, 79, 80, 150, 199, 250, 500))
            for (dirty in listOf(false, true)) for (prev in listOf(null, W.OWNER)) for (retried in listOf(false, true)) {
                val d = run(G("x", v, s, f, W.IGNORE, newSession = prev == null, prev = prev, dirty = dirty, retried = retried))
                assertFalse("$v $s $f dirty=$dirty prev=$prev", d.answer)
                if (retried) assertEquals(W.IGNORE, d.who)
            }
    }

    @Test fun gate_repeatLineAndConfirmUseTheSameTable() {
        assertTrue(OwnerGate.repeatLine(OwnerGate.Evidence.UNSURE).first.startsWith("صدات رو درست نشناختم"))
        assertTrue(OwnerGate.repeatLine(OwnerGate.Evidence.SHORT).first.contains("کامل‌تر"))
        for (e in OwnerGate.Evidence.values()) assertTrue(SelfLine.ok(OwnerGate.repeatLine(e).first, SelfLine.Purpose.FALLBACK))
        // جواب آره/نه (غیرِ مهمان): کوتاهِ بالای مرز رد ✓، زیر مرز ✗، نامطمئنِ بلند ✗، آلوده ✗، تأییدشده ✓
        data class C(val v: VV, val s: Double, val f: Int, val dirty: Boolean, val ok: Boolean)
        for (c in listOf(C(VV.UNSURE, 0.30, 30, false, true), C(VV.UNSURE, 0.10, 30, false, false), C(VV.UNSURE, 0.33, 200, false, false),
            C(VV.REJECTED, 0.10, 250, false, false), C(VV.UNSURE, 0.30, 30, true, false), C(VV.VERIFIED, 0.6, 200, false, true),
            C(VV.UNSURE, Double.NaN, 0, false, false)))
            assertEquals(c.toString(), c.ok, OwnerGate.confirmAccepted(true, false, c.v, c.s, c.f, rej, Double.NaN, c.dirty))
    }

    @Test fun gate_wakeHitIgnoresOnlyClearRejects() {
        data class H(val s: Double, val f: Int, val dirty: Boolean, val ign: Boolean)
        for (h in listOf(H(0.05, 250, false, true), H(0.05, 150, false, false), H(0.35, 250, false, false), H(0.05, 400, true, false)))
            assertEquals(h.toString(), h.ign, OwnerGate.wakeHitIgnored(true, h.s, h.f, rej, false, false, Double.NaN, contaminated = h.dirty))
    }

    // ───────────── قانون ۴: نفی/لغو پیش از هر تشخیص دستور
    private val cancelTable = listOf(
        // (متن، سؤال در انتظار، نتیجه)
        Triple("آهنگ نذار", true, CancelRule.Kind.CANCEL),          // باگ ۳
        Triple("آهنگ نذار", false, CancelRule.Kind.CANCEL),
        Triple("نه آهنگ نذار", true, CancelRule.Kind.CANCEL),
        Triple("دیگه آهنگ نزار", false, CancelRule.Kind.CANCEL),
        Triple("موزیک پخش نکن", false, CancelRule.Kind.CANCEL),
        Triple("به علی زنگ نزن", false, CancelRule.Kind.CANCEL),
        Triple("پیام نفرست", false, CancelRule.Kind.CANCEL),
        Triple("نمی‌خوام", true, CancelRule.Kind.CANCEL),
        Triple("آهنگ نمی‌خوام", false, CancelRule.Kind.CANCEL),
        Triple("لازم نیست", false, CancelRule.Kind.CANCEL),
        Triple("بی‌خیال", true, CancelRule.Kind.CANCEL),
        Triple("ولش کن", true, CancelRule.Kind.CANCEL),
        Triple("نه", true, CancelRule.Kind.CANCEL),
        Triple("نه", false, CancelRule.Kind.NONE),
        Triple("بیخیال", false, CancelRule.Kind.NONE),               // بی سؤال: همان مسیر قبلی (classifyTurn)
        // نفی + درخواست تازه / جمله‌ی کامل ⇒ مدل، بی مسیر محلی
        Triple("آهنگ نذار، پادکست بذار", false, CancelRule.Kind.NEGATED),
        Triple("به علی زنگ نزن به رضا زنگ بزن", false, CancelRule.Kind.NEGATED),
        Triple("نذار گوشی قفل بشه امشب", false, CancelRule.Kind.NEGATED),
        Triple("بهش بگو بهم زنگ نزن", true, CancelRule.Kind.NEGATED),     // متن دیکته‌ی پیام، نه لغو
        Triple("آهنگ نذار ولش کن", false, CancelRule.Kind.CANCEL),
        // مثبت‌ها و کلمه‌هایی که با «ن» شروع می‌شوند
        Triple("آهنگ بذار", true, CancelRule.Kind.NONE),
        Triple("یه آهنگ از ابی بذار", false, CancelRule.Kind.NONE),
        Triple("نرگس رو پخش کن", false, CancelRule.Kind.NONE),
        Triple("ساعت نه زنگ بذار", false, CancelRule.Kind.NONE),
        Triple("نکنه بارون بیاد؟", false, CancelRule.Kind.NONE),
        Triple("چرا آهنگ نذاشتی", false, CancelRule.Kind.NONE),
        Triple("نشون بده", false, CancelRule.Kind.NONE),
        Triple("نگه دار", false, CancelRule.Kind.NONE),
        Triple("", true, CancelRule.Kind.NONE),
        // فرمان‌های مهمان (قفل صدا) لغو نیستند
        Triple("دیگه به اون جواب نده", true, CancelRule.Kind.NONE),
        Triple("به این صدا جواب بده", false, CancelRule.Kind.NONE),
    )

    @Test fun cancel_ruleTable() {
        for ((t, p, k) in cancelTable) assertEquals("«$t» pending=$p", k, CancelRule.decide(t, p))
    }

    @Test fun cancel_blocksEveryLocalDetector() {
        // هر جمله‌ی منفی/لغو جدول: هیچ پارسر محلی و هیچ الگوی میان‌بر اقدامی نمی‌سازد
        val music = ShortcutAsk.of(HomeWidgets.Shortcut.MUSIC)
        for ((t, _, k) in cancelTable) if (k != CancelRule.Kind.NONE) {
            assertNull(t, MediaCommands.parse(t)); assertNull(t, MediaCommands.parseSong(t)); assertNull(t, FastIntent.parse(t))
            assertEquals(t, t.trim().trimEnd('.', '،'), ShortcutAsk.request(music, t))
        }
        // و مثبت‌ها هنوز کار می‌کنند
        assertEquals(FastIntent.Intent.PlayAny, FastIntent.parse("یه آهنگ بذار"))
        assertNotNull(MediaCommands.parseSong("یه آهنگ از ابی بذار"))
    }

    @Test fun cancel_duringTaskIsLocalCancel() {
        // حرف وسط کار: نفی/لغو محلی CANCEL (تا ۲.۳۲.۶ «زنگ نزن» به مدل با مهلت ۱٫۲ ثانیه ⇒ ENQUEUE ⇒ تماس ادامه می‌یافت)
        val table = listOf(
            "زنگ نزن" to TaskInterrupt.Decision.CANCEL, "به علی زنگ نزن" to TaskInterrupt.Decision.CANCEL, "پیام نفرست" to TaskInterrupt.Decision.CANCEL,
            "آهنگ نذار" to TaskInterrupt.Decision.CANCEL, "نه نمی‌خوام" to TaskInterrupt.Decision.CANCEL, "لازم نیست" to TaskInterrupt.Decision.CANCEL,
            "ولش کن" to TaskInterrupt.Decision.CANCEL,
        )
        for ((t, d) in table) assertEquals(t, d, TaskInterrupt.precheck(t)?.decision)
        // نفی + درخواست تازه: محلی لغو نمی‌شود (مدل: اصلاح)
        assertTrue(TaskInterrupt.precheck("به علی زنگ نزن به رضا زنگ بزن")?.decision != TaskInterrupt.Decision.CANCEL)
        assertTrue(TaskInterrupt.precheck("یه تلگرام رو هم نگاه کن")?.decision != TaskInterrupt.Decision.CANCEL)
    }

    @Test fun shortcut_intentIsOnlyAHint() {
        val music = ShortcutAsk.of(HomeWidgets.Shortcut.MUSIC); val call = ShortcutAsk.of(HomeWidgets.Shortcut.CALL)
        val table = listOf(
            Triple(music, "شادمهر", "آهنگ شادمهر رو پخش کن"),
            Triple(call, "علی", "به علی زنگ بزن"),
            Triple(music, "نمی‌دونم", "نمی‌دونم"),
            Triple(music, "تو چی پیشنهاد می‌کنی", "تو چی پیشنهاد می‌کنی"),
            Triple(music, "نه", "نه"),
            Triple(call, "آره", "آره"),
            Triple(music, "آهنگ نذار", "آهنگ نذار"),
            Triple(music, "یه چیز شاد از گوگوش یا ابی یا هر کی", "یه چیز شاد از گوگوش یا ابی یا هر کی"),
        )
        for ((a, ans, want) in table) assertEquals(ans, want, ShortcutAsk.request(a, ans))
        assertTrue(ShortcutAsk.hint(music).contains(music.question))
    }

    // ───────────── قانون ۲: جمله‌های خود ولورا
    @Test fun selfLine_ruleTable() {
        data class L(val text: String, val p: SelfLine.Purpose, val ok: Boolean, val slots: List<SelfLine.Slot> = emptyList())
        val name = listOf(SelfLine.Slot(SelfLine.SlotKind.NAME, "علی"))
        val table = listOf(
            L("جانم؟", SelfLine.Purpose.GREETING, true),
            L("بله، بفرمایید.", SelfLine.Purpose.GREETING, true),
            L("سلام، چه کاری انجام بدم؟", SelfLine.Purpose.GREETING, false),
            // ۲.۳۲.۸: سلام فقط صدا زدن (≤ ۲ کلمه؛ لاگ ۲.۳۲.۷ ۱۹:۲۰:۳۶ «جانم؟ عصرت بخیر، بگو.» ۳٫۱ ثانیه) — این دو حالا رد می‌شوند
            L("جانم علی؟ بیدارم، بگو.", SelfLine.Purpose.GREETING, false, name),
            L("سلام علی! چه خبر؟", SelfLine.Purpose.GREETING, false, name),
            L("جانم علی؟", SelfLine.Purpose.GREETING, true, name),
            // باگ ۲: سؤال بله/نه با گیومه، متن خام حافظه، جمله‌ی بلند
            L("جانم؟ دوباره «آهنگ» بذارم؟", SelfLine.Purpose.GREETING, false, listOf(SelfLine.Slot(SelfLine.SlotKind.FREE, "آهنگ"))),
            L("جانم؟ دوباره آهنگ بذارم؟", SelfLine.Purpose.GREETING, false),
            L("جانم؟ درباره‌ی پخش آهنگ بهرام از گوشی بگو.", SelfLine.Purpose.GREETING, false, listOf(SelfLine.Slot(SelfLine.SlotKind.FREE, "پخش آهنگ بهرام از گوشی"))),
            L("جانم؟ اگه با مریم کاری داری بگو.", SelfLine.Purpose.GREETING, false, listOf(SelfLine.Slot(SelfLine.SlotKind.NAME, "مریم"))),
            L("(یادداشت برنامه: …)", SelfLine.Purpose.FALLBACK, false),
            L("ادامه‌ی «پخش آهنگ»؟", SelfLine.Purpose.CONFIRM, false),
            L("کار قبلی نیمه‌کاره موند؛ ادامه بدم؟", SelfLine.Purpose.CONFIRM, true),
            L("کار قبلی نیمه‌کاره موند؛ ادامه بدم؟", SelfLine.Purpose.FALLBACK, false),
            L("نفهمیدم، دوباره بگو.", SelfLine.Purpose.FALLBACK, true),
        )
        for (l in table) assertEquals("«${l.text}» ${l.p}", l.ok, SelfLine.ok(l.text, l.p, l.slots))
        assertEquals(SelfLine.SAFE_GREETING, SelfLine.vet("جانم؟ دوباره آهنگ بذارم؟", "جانَم؟ دوبارِه آهَنگ بِذارَم؟", SelfLine.Purpose.GREETING)!!.first)
        assertNull(SelfLine.vet("ادامه‌ی «x»؟", "x", SelfLine.Purpose.OFFER))
    }

    @Test fun selfLine_everyFixedSelfLinePasses() {
        val fixed = WakeGreeting.ALL.flatMap { listOf(it.shown to SelfLine.Purpose.GREETING, it.spoken to SelfLine.Purpose.GREETING) } +
            listOf(TurnFallback.DIDNT_GET, TurnFallback.DIDNT_GET_SPOKEN, TurnFallback.MODEL_EMPTY, TurnFallback.MODEL_EMPTY_SPOKEN, TurnFallback.STALL,
                TurnFallback.STALL_SPOKEN, TurnFallback.MIC, TurnFallback.MIC_SPOKEN, WakeVerify.ASK_SHOWN, WakeVerify.ASK_SPOKEN,
                "میکروفون در پس‌زمینه بی‌صدا شده؛ از دکمه‌ها استفاده کن یا دوباره صدام کن.", "باشه، دوباره بگو.").map { it to SelfLine.Purpose.FALLBACK } +
            listOf(null, "timeout", "429 quota", "network", "500").map { TurnFallback.forError(it, stt = true).let { p -> p.first.substringBefore('\n') } to SelfLine.Purpose.FALLBACK } +
            listOf(Continuity.OFFER_SHOWN to SelfLine.Purpose.CONFIRM, Continuity.OFFER_SPOKEN to SelfLine.Purpose.CONFIRM)
        for ((t, p) in fixed) assertNull("«$t» $p: ${SelfLine.check(t, p)}", SelfLine.check(t, p))
    }

    @Test fun selfLine_contextGreetingsNeverAskOrQuoteMemory() {
        val now = 1_000_000_000L; val h = 3_600_000L
        // همه‌ی ترکیب‌ها: هیچ سلامی سؤال بله/نه، گیومه، متن آزاد حافظه یا بیش از ۵ کلمه نیست
        for (hour in listOf(1, 9, 12, 15, 19)) for (formal in listOf(false, true)) for (name in listOf(null, "علی"))
            for (topic in listOf(null, "پخش آهنگ بهرام از گوشی")) for (song in listOf(null, "آهنگ")) {
                val c = ContextGreeting.Ctx(now, hour, now - 20 * h, name, song, if (song != null) now - h else 0L, "مریم", now - 60_000L,
                    topic, if (topic != null) now - h else 0L, formal = formal)
                val cands = ContextGreeting.candidates(c)
                // ۲.۳۲.۸: با سلامِ ≤ ۲ کلمه بیشتر سلام‌های زمینه‌ای کنار می‌روند (خالی ⇒ سلام کوتاه عمومی)؛ هر چه بماند باید از قانون بگذرد
                for (k in cands) {
                    assertFalse(k.shown, k.asks)
                    assertTrue(k.kind != ContextGreeting.Kind.SONG && k.kind != ContextGreeting.Kind.TOPIC && k.kind != ContextGreeting.Kind.PERSON)
                    assertNull(k.shown, SelfLine.check(k.shown, SelfLine.Purpose.GREETING, k.slots))
                    assertNull(k.spoken, SelfLine.check(k.spoken, SelfLine.Purpose.GREETING, k.slots))
                }
            }
        // پیشنهاد ادامه: بی متن خام کار
        val o = Continuity.offer(Pending("پخش آهنگ بهرام از گوشی", now), now + 60_000)!!
        assertFalse(o.first.contains("بهرام")); assertFalse(o.first.contains("«"))
    }
}
