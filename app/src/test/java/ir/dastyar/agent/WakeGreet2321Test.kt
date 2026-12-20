package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private typealias VD = SpeakerVerify.Verdict

/** ۲.۳۲.۱: اسم دلخواه با املای دیگر، سلام بعد از اسم تنها، ادامه‌ی نامطمئن صاحب گوشی در گفت‌وگوی خودش، نمایه‌ی ناسازگار. */
class WakeGreet2321Test {
    private val sara = "سارا"

    // ───────── ۱) اسم دلخواه: تطبیق آوایی/لاتین در مرحله‌ی ۲
    @Test fun customNameSpellingVariantsPassSecondStage() {
        listOf("سارا", "ساره", "صارا", "ثارا", "سارا جان آهنگ بذار", "ساره آهنگ بذار", "Sara", "sara play music", "Sarah", "SARA",
            "سا را آهنگ بذار", "سلام ساره", "ساراجان", "Saara").forEach {
            assertNull(it, WakeMatcher.verifyReason(it, sara))
        }
    }

    @Test fun customNameStillRejectsOtherWords() {
        listOf("آهنگ بذار", "سوری", "sorry", "sir", "دارا اومد", "سلام", "سر را بالا بگیر", "ستاره").forEach {
            assertTrue(it, WakeMatcher.verifyReason(it, sara) != null)
        }
    }

    @Test fun defaultNameStaysStrict() {
        // «ولورا» عمداً سخت‌گیر می‌ماند
        listOf("لورا", "فلورا", "Valora", "velorah", "ولوراها").forEach { assertFalse(it, WakeMatcher.verifyTranscript(it, WakeMatcher.DEFAULT_PHRASE)) }
        assertTrue(WakeMatcher.verifyTranscript("ولورا آهنگ بذار", WakeMatcher.DEFAULT_PHRASE))
    }

    @Test fun latinAndNameKeys() {
        assertEquals("sara", WakeMatcher.latinOf("سارا"))
        assertTrue(WakeMatcher.latinMatches("maryam", "مریم"))
        assertTrue(WakeMatcher.latinMatches("kiana", "کیانا"))
        assertFalse(WakeMatcher.latinMatches("sorry", "سارا"))
        assertEquals(WakeMatcher.nameKey("سارا"), WakeMatcher.nameKey("ساره"))
        assertEquals(WakeMatcher.nameKey("سارا"), WakeMatcher.nameKey("صارا"))
        // اسم بلند: یک حرف فاصله پذیرفته («کیمیاجان» نه، «کیمیا» ↔ «کیمیه» با واکه‌ی آخر)
        assertNull(WakeMatcher.verifyReason("آناهیتا", "آناهیتا"))
        assertNull(WakeMatcher.verifyReason("اناهیدا ساعت چنده", "آناهیتا"))
    }

    @Test fun stripWakeRemovesMisspelledCustomName() {
        assertEquals("آهنگ بذار", VoiceText.stripWake("ساره آهنگ بذار", sara))
        assertEquals("play music", VoiceText.stripWake("Sara play music", sara))
        assertEquals("", VoiceText.stripWake("ساره", sara))
        assertEquals("آهنگ بذار", VoiceText.stripWake("آهنگ بذار", sara))
        // پیش‌فرض: «لورا» برداشته نمی‌شود
        assertEquals("لورا آهنگ بذار", VoiceText.stripWake("لورا آهنگ بذار", WakeMatcher.DEFAULT_PHRASE))
    }

    @Test fun strongHitIsNameInTopFinalGuess() {
        val alts = listOf("سارا" to 0.9, "ساره" to 0.5)
        assertTrue(WakeMatcher.strongHit(true, alts, sara))
        assertFalse(WakeMatcher.strongHit(false, alts, sara))
        assertFalse(WakeMatcher.strongHit(true, listOf("ستاره" to 0.9, "سارا" to 0.6), sara))
    }

    // ───────── ۲) جریان سلام (state machine)
    @Test fun greetFlowBareNameGreetsCommandRuns() {
        assertEquals(GreetFlow.Step.GREET_THEN_LISTEN, GreetFlow.onWakeTurn(true, "سارا", "", strong = false))
        assertEquals(GreetFlow.Step.RUN_COMMAND, GreetFlow.onWakeTurn(true, "سارا آهنگ بذار", "آهنگ بذار", strong = false))
        // ۲.۳۲.۱۱ §26 (قانون صاحب پروژه، جای ردیف‌های ۲.۳۲.۱): مرحله‌ی ۱ نامطمئن و اسم تأیید نشد ⇒ بی‌صدا (لاگ بیدار شدن کاذب ۰۰:۰۵:۴۸)
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.onWakeTurn(false, "", "", strong = false))
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.onWakeTurn(false, "بله", "بله", strong = false))
        assertEquals(GreetFlow.Step.GREET_THEN_LISTEN, GreetFlow.onWakeTurn(false, "بله", "بله", strong = true))
        // جمله‌ی بلند بی‌اسم: با مرحله‌ی ۱ مطمئن سلام، وگرنه (تلویزیون) بستن بی‌صدا
        val tv = "امروز هوا خیلی خوبه بریم بیرون"
        assertEquals(GreetFlow.Step.GREET_THEN_LISTEN, GreetFlow.onWakeTurn(false, tv, tv, strong = true))
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.onWakeTurn(false, tv, tv, strong = false))
    }

    @Test fun nameOnlyParallelCheckRarelyRejects() {
        // ۲.۳۲.۱۱ §26: ضعیف + اسم تأیید نشد (رونویسی نیامد / بی‌اسم / خالی) ⇒ رد (بی‌صدا)
        assertTrue(GreetFlow.nameOnlyRejects(null, null, false))
        assertTrue(GreetFlow.nameOnlyRejects("ساره", "name absent from transcript", false))
        assertTrue(GreetFlow.nameOnlyRejects("", "empty transcript", false))
        assertFalse(GreetFlow.nameOnlyRejects("سارا", null, false))                     // اسم تأیید شد
        assertFalse(GreetFlow.nameOnlyRejects(null, null, true))                         // مرحله‌ی ۱ مطمئن
        assertFalse(GreetFlow.nameOnlyRejects("امروز هوا خیلی خوبه", "name absent from transcript", true))
        assertTrue(GreetFlow.nameOnlyRejects("امروز هوا خیلی خوبه", "name absent from transcript", false))
    }

    @Test fun firstTurnIgnoredAfterGreetingKeepsListeningTwice() {
        assertEquals(GreetFlow.Step.KEEP_LISTENING, GreetFlow.onFirstTurnIgnored(greeted = true, otherVoice = false, ignoredSoFar = 0))
        assertEquals(GreetFlow.Step.KEEP_LISTENING, GreetFlow.onFirstTurnIgnored(true, false, 1))
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.onFirstTurnIgnored(true, false, 2))
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.onFirstTurnIgnored(true, otherVoice = true, ignoredSoFar = 0))
        assertEquals(GreetFlow.Step.CLOSE_QUIET, GreetFlow.onFirstTurnIgnored(false, false, 0))
    }

    @Test fun greetingVariesAndStaysShortWhenRepeated() {
        val now = 10_000_000L
        var last = -1; var lastAt = 0L
        val seen = HashSet<Int>()
        for (r in 0 until 40) {
            val l = WakeGreeting.pick(last, lastAt, now + r * 2 * 3600_000L, r * 7)
            assertNotEquals(last, l.id)          // هرگز دو بار پشت‌سرهم همان جمله
            seen.add(l.id); last = l.id; lastAt = now + r * 2 * 3600_000L
        }
        assertTrue(seen.size >= 4)
        // صدا زدن دوباره در کمتر از یک دقیقه: فقط کوتاه
        for (r in 0 until 20) {
            val l = WakeGreeting.pick(2, now, now + 20_000L, r)
            assertTrue(l.id in WakeGreeting.SHORT.map { it.id })
        }
        // «سلام…» نه در فاصله‌ی کمتر از نیم ساعت
        for (r in 0 until 30) assertNotEquals(WakeGreeting.HELLO_ID, WakeGreeting.pick(0, now, now + 10 * 60_000L, r).id)
        // جمله‌ها کوتاه‌اند و متن گفتاری با متن نمایشی هم‌خوان است
        WakeGreeting.ALL.forEach { assertTrue(it.shown.length <= 26); assertTrue(it.spoken.isNotBlank()) }
        assertEquals(8000L, WakeGreeting.LISTEN_MS)
    }

    // ───────── ۳) قفل صدا: نوبت نامطمئنِ کوتاه/روی پخش در گفت‌وگوی صاحب گوشی
    private fun gate(v: VD, s: Double, frames: Int, newSession: Boolean, prev: OwnerGate.Who?, unreliable: Boolean = false,
                     active: Boolean = false, gs: Double = Double.NaN) =
        OwnerGate.decide(OwnerGate.Input(true, v, s, frames, 0.40, 0.28, false, active, gs, newSession, prev, false, true, unreliableAudio = unreliable))

    @Test fun ownerUnsureInsideOwnSessionAccepted() {
        // ۲.۳۲.۷: نامطمئنِ کوتاه فقط بعد از یک نوبت VERIFIED همین گفت‌وگو و بالای مرز رد پذیرفته است (Policy2327Test)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.UNSURE, -0.03, 51, newSession = false, prev = OwnerGate.Who.OWNER).who)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.UNSURE, -0.03, 51, newSession = true, prev = null).who)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.UNSURE, -0.03, 51, newSession = false, prev = OwnerGate.Who.GUEST).who)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.UNSURE, 0.10, 51, false, OwnerGate.Who.OWNER, active = true, gs = 0.20).who)
        assertEquals(OwnerGate.Who.IGNORE, gate(VD.REJECTED, 0.05, 200, false, OwnerGate.Who.OWNER).who)
    }

    @Test fun followUpOverOwnPlaybackWithWeakAec() {
        // ۲.۳۲.۷: روی پخش با ERLE ضعیف بردار بی‌اعتبار است ⇒ «سنجیده‌نشده» = «دوباره بگو»، هرگز صاحب گوشی
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.REJECTED, 0.05, 100, false, OwnerGate.Who.OWNER, unreliable = true).who)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.UNSURE, 0.31, 120, false, OwnerGate.Who.OWNER, unreliable = true).who)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.REJECTED, 0.02, 200, false, OwnerGate.Who.OWNER, unreliable = true).who)
        assertEquals(OwnerGate.Who.REPEAT, gate(VD.UNSURE, 0.31, 120, false, OwnerGate.Who.OWNER).who)
        assertEquals(OwnerGate.Who.IGNORE, gate(VD.REJECTED, 0.05, 250, false, OwnerGate.Who.OWNER).who)
    }

    // ───────── ۵) نمایه‌ی ناسازگار
    private fun prof(engine: String, dim: Int, legacy: Boolean = false) =
        SpeakerVerify.Profile(List(8) { i -> FloatArray(dim) { j -> ((i + j) % 7).toFloat() + 1f } }, emptyList(), if (legacy) 1 else 2, engine)

    @Test fun profileHealthStatuses() {
        val ok = prof(SpkEngines.CAMPP, 192)
        assertEquals(ProfileHealth.Status.OK, ProfileHealth.check(true, "x", ok, libOk = true, modelReady = true))
        assertEquals(ProfileHealth.Status.OK, ProfileHealth.check(false, "", SpeakerVerify.Profile(emptyList()), false, false))
        assertEquals(ProfileHealth.Status.NOT_ENROLLED, ProfileHealth.check(true, "", SpeakerVerify.Profile(emptyList()), true, true))
        assertEquals(ProfileHealth.Status.ENGINE_UNAVAILABLE, ProfileHealth.check(true, "x", ok, libOk = false, modelReady = true))
        assertEquals(ProfileHealth.Status.MODEL_MISSING, ProfileHealth.check(true, "x", ok, libOk = true, modelReady = false))
        assertEquals(ProfileHealth.Status.DIM_MISMATCH, ProfileHealth.check(true, "x", prof(SpkEngines.CAMPP, 128), true, true))
        assertEquals(ProfileHealth.Status.DIM_MISMATCH, ProfileHealth.check(true, "x", prof(SpkEngines.VOSK, 192), true, true))
        assertEquals(ProfileHealth.Status.LEGACY, ProfileHealth.check(true, "x", prof(SpkEngines.VOSK, 128, legacy = true), true, true))
        val unknown = SpeakerVerify.decode("2#ecapa-x#1,2,3;1,2,3|")
        assertEquals(ProfileHealth.Status.UNKNOWN_ENGINE, ProfileHealth.check(true, "2#ecapa-x#1,2,3;1,2,3|", unknown, true, true))
        assertTrue(ProfileHealth.needsReenroll(ProfileHealth.Status.MODEL_MISSING))
        assertFalse(ProfileHealth.needsReenroll(ProfileHealth.Status.OK))
        assertTrue(ProfileHealth.SHOWN.contains("ثبت"))
        // جمله‌ی گفتاری از پاک‌کن گفتار سالم می‌گذرد
        assertEquals(ProfileHealth.SPOKEN, StageDirections.clean(ProfileHealth.SPOKEN).text)
    }

    // ───────── ۴) سرعت
    @Test fun hedgeAndTrim() {
        assertEquals(2200L, SttPolicy.hedgeMs(1380))
        assertEquals(3125L, SttPolicy.hedgeMs(5300))
        assertEquals(3500L, SttPolicy.hedgeMs(16880))
        // ۱۰ ثانیه: ۲ ثانیه سکوت، ۲ ثانیه گفتار، ۶ ثانیه سکوت → بریده می‌شود و گفتار (با حاشیه) می‌ماند
        val pcm = ShortArray(16000 * 10) { i ->
            val t = i / 16000.0
            if (t in 2.0..4.0) (8000 * kotlin.math.sin(2 * Math.PI * 220 * t)).toInt().toShort() else ((i * 7919) % 41 - 20).toShort()
        }
        val b = SttTrim.bounds(pcm)!!
        assertTrue(b.first <= 2 * 16000 && b.first >= 16000)
        assertTrue(b.last >= 4 * 16000 && b.last <= 5 * 16000)
        // کوتاه یا بی‌سکوت: دست نمی‌خورد
        assertNull(SttTrim.bounds(ShortArray(16000 * 3)))
        assertNull(SttTrim.bounds(ShortArray(16000 * 6) { i -> (8000 * kotlin.math.sin(i / 10.0)).toInt().toShort() }))
    }
}
