package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

private typealias V = SpeakerVerify.Verdict

/**
 * ۲.۳۲: قفل صدای صاحب گوشی، اجازه‌ی پنج‌دقیقه‌ای مهمان (ساعت جعلی)، فرمان‌های اجازه/لغو، تصمیم دروازه و ریاضی آستانه‌ها.
 */
class OwnerLock232Test {

    // ─────────────────────────── فرمان‌ها
    private fun k(t: String) = GuestCommand.parse(t)

    @Test fun grantVariants() {
        for (t in listOf(
            "به صدایی که الان می‌شنوی جواب بده",
            "به صدایی که الان میشنوی جواب بده",
            "به صدایی که الان می شنوی جواب بده.",
            "به این صدا جواب بده",
            "به این شخص جواب بده",
            "به این شخص هم جواب بده",
            "به این آقا هم جواب بده",
            "به این خانم جواب بدی ممنون میشم",
            "جواب این آقا رو هم بده",
            "به مهمونم جواب بده",
            "به مهمان جواب بده",
            "به صدای بعدی جواب بده",
            "به کسی که الان داره حرف میزنه جواب بده",
            "با این آقا صحبت کن",
            "به حرفای این خانم گوش کن",
            "اجازه بده دوستم باهات حرف بزنه",
            "بذار این آقا هم باهات صحبت کنه",
            "به اين شخص جواب بده",                 // ی عربی
            "به این نفر جواب بده",
            "به دوستم که اینجاست جواب بده"
        )) assertEquals(t, GuestCommand.Kind.GRANT, k(t))
    }

    @Test fun revokeVariants() {
        for (t in listOf(
            "دیگه به اون جواب نده",
            "دیگه به او جواب نده",
            "دیگه جوابش رو نده",
            "به اون شخص دیگه جواب نده",
            "جواب اون آقا رو نده",
            "دیگه با اون حرف نزن",
            "به مهمون دیگه جواب نده",
            "فقط به من جواب بده",
            "فقط به صدای خودم جواب بده",
            "اجازه‌ی مهمان رو لغو کن",
            "اجازه مهمون رو قطع کن",
            "به کسی جز من جواب نده",
            "به بقیه جواب نده"
        )) assertEquals(t, GuestCommand.Kind.REVOKE, k(t))
    }

    @Test fun ordinaryRequestsAreNotGuestCommands() {
        for (t in listOf(
            "به علی جواب بده",                       // جواب پیام علی
            "جواب پیام مریم رو بده",
            "به پیام این آقا جواب بده",
            "جواب بده",
            "جواب سوالم رو بده",
            "به این سوال جواب بده",
            "به صدای من گوش کن",
            "صدا رو زیاد کن",
            "صدای آهنگ رو کم کن",
            "ساعت چنده",
            "به مامان زنگ بزن",
            "این آهنگ رو پخش کن",
            "به تلگرام این آقا جواب بده",
            ""
        )) assertNull(t, k(t))
    }

    // ─────────────────────────── اجازه‌ی پنج‌دقیقه‌ای با ساعت جعلی
    private class Clock(var t: Long = 1_000_000L) { fun now() = t }

    @Test fun guestPassExactlyFiveMinutesFromCapture() {
        val c = Clock(); val g = GuestPass { c.now() }
        assertEquals(GuestPass.Phase.IDLE, g.phase)
        g.grant()
        assertTrue(g.awaiting()); assertFalse(g.active())
        c.t += 40_000                                   // مهمان ۴۰ ثانیه بعد حرف زد
        val until = g.capture(floatArrayOf(1f, 0f, 0f))
        assertEquals(c.t + GuestPass.DURATION_MS, until)
        assertTrue(g.active()); assertEquals(GuestPass.DURATION_MS, g.remainingMs())
        c.t += GuestPass.DURATION_MS - 1
        assertTrue(g.active()); assertNull(g.tick()); assertEquals(1L, g.remainingMs())
        c.t += 1
        assertFalse(g.active())
        assertEquals(GuestPass.Event.EXPIRED, g.tick())
        assertEquals(GuestPass.Phase.IDLE, g.phase)
        assertNull(g.tick())                             // فقط یک بار «تموم شد»
    }

    @Test fun guestPassRevokeEarlyAndCaptureTimeout() {
        val c = Clock(); val g = GuestPass { c.now() }
        g.grant(); c.t += 1000; g.capture(floatArrayOf(1f))
        c.t += 60_000
        assertTrue(g.revoke()); assertFalse(g.active()); assertNull(g.tick())
        assertFalse(g.revoke())                         // چیزی برای لغو نیست
        g.grant()
        c.t += GuestPass.CAPTURE_WINDOW_MS - 1; assertTrue(g.awaiting())
        c.t += 1; assertFalse(g.awaiting())
        assertEquals(GuestPass.Event.CAPTURE_TIMEOUT, g.tick())
        assertEquals(GuestPass.Phase.IDLE, g.phase)
    }

    @Test fun regrantReplacesOldGuestAndScoresNeedAnActivePass() {
        val c = Clock(); val g = GuestPass { c.now() }
        val a = floatArrayOf(1f, 0f, 0f); val b = floatArrayOf(0f, 1f, 0f)
        g.grant(); g.capture(a)
        assertEquals(1.0, g.score(a), 1e-6)
        g.grant()                                       // دوباره «به این صدا جواب بده»
        assertTrue(g.score(a).isNaN()); assertFalse(g.hasVoice())
        g.capture(b)
        assertTrue(g.score(a) < 0.1)
        c.t += GuestPass.DURATION_MS
        assertTrue(g.score(b).isNaN())
    }

    @Test fun guestLearnsOnlyLongTurnsAndKeepsFour() {
        val c = Clock(); val g = GuestPass { c.now() }
        g.grant(); g.capture(floatArrayOf(1f, 0f))
        g.learn(floatArrayOf(0f, 1f), SpeakerVerify.MIN_FRAMES - 1)      // کوتاه: یاد گرفته نمی‌شود
        assertEquals(1.0, g.score(floatArrayOf(1f, 0f)), 1e-6)
        repeat(6) { g.learn(floatArrayOf(0f, 1f), 200) }
        assertTrue(g.score(floatArrayOf(0f, 1f)) > 0.99)                   // نمونه‌ی اول بیرون رفت
    }

    // ─────────────────────────── دروازه
    private val acc = 0.40; private val rej = 0.28
    private fun inp(v: SpeakerVerify.Verdict, s: Double, frames: Int = 200, newSession: Boolean = true, prev: OwnerGate.Who? = null,
                    awaiting: Boolean = false, active: Boolean = false, gs: Double = Double.NaN, lock: Boolean = true, replay: Boolean = false, speech: Boolean = true) =
        OwnerGate.decide(OwnerGate.Input(lock, v, s, frames, acc, rej, awaiting, active, gs, newSession, prev, replay, speech))

    @Test fun gateOwnerStrangerAndLockOff() {
        assertEquals(OwnerGate.Who.OPEN, inp(V.OFF, Double.NaN, lock = false).who)
        assertEquals(OwnerGate.Who.OPEN, inp(V.REJECTED, 0.0, lock = false).who)
        assertEquals(OwnerGate.Who.OWNER, inp(V.VERIFIED, 0.55).who)
        assertEquals(OwnerGate.Who.IGNORE, inp(V.REJECTED, 0.10).who)
        // ۲.۳۲.۲: نامطمئن/کوتاه در گفت‌وگوی تازه: پذیرفته با «تأیید در نوبت تمیز بعدی» (تا ۲.۳۲.۱ نادیده؛ صاحب گوشی پشت در می‌ماند)
        assertEquals(OwnerGate.Who.OWNER, inp(V.UNSURE, 0.33).who); assertTrue(inp(V.UNSURE, 0.33).pending)
        assertEquals(OwnerGate.Who.OWNER, inp(V.UNSURE, 0.35, frames = 40).who)
        assertEquals(OwnerGate.Who.IGNORE, inp(V.VERIFIED, 0.9, replay = true).who)       // پخش دوباره
        assertEquals(OwnerGate.Who.OPEN, inp(V.UNAVAILABLE, Double.NaN).who)              // مدل نیست: لاگ، نه قفل کامل
        assertFalse(inp(V.REJECTED, 0.10).answer)
    }

    @Test fun gateOwnerShortFollowUpOnlyInsideOwnSession() {
        assertEquals(OwnerGate.Who.OWNER, inp(V.UNSURE, 0.30, frames = 45, newSession = false, prev = OwnerGate.Who.OWNER).who)   // «آره»
        // ۲.۳۲.۱: کوتاه و نامطمئن در گفت‌وگوی صاحب گوشی پذیرفته است حتی زیر مرز رد (بردار ۰٫۵ ثانیه‌ای قابل اعتماد نیست)
        assertEquals(OwnerGate.Who.OWNER, inp(V.UNSURE, 0.25, frames = 45, newSession = false, prev = OwnerGate.Who.OWNER).who)
        // ۲.۳۲.۲: وسط گفت‌وگوی صاحب گوشی فقط «آشکارا دیگر» (رد، تمیز، ≥ ۲ ثانیه) نادیده است
        assertEquals(OwnerGate.Who.OWNER, inp(V.UNSURE, 0.33, frames = 150, newSession = false, prev = OwnerGate.Who.OWNER).who)
        assertEquals(OwnerGate.Who.IGNORE, inp(V.REJECTED, 0.10, frames = 250, newSession = false, prev = OwnerGate.Who.OWNER).who)
        assertTrue(inp(V.UNSURE, 0.30, frames = 45, newSession = true).pending)
        // مهمان فعال و صدا به او شبیه‌تر: ادامه‌ی کوتاه صاحب گوشی حساب نمی‌شود
        assertEquals(OwnerGate.Who.IGNORE, inp(V.UNSURE, 0.30, frames = 45, newSession = false, prev = OwnerGate.Who.OWNER, active = true, gs = 0.35).who)
    }

    @Test fun gateGuestCaptureMatchAndExpiry() {
        // منتظر مهمان: صدای بعدیِ متفاوت گرفته می‌شود؛ صاحب گوشی همچنان صاحب گوشی است
        assertEquals(OwnerGate.Who.CAPTURE_GUEST, inp(V.REJECTED, 0.05, awaiting = true).who)
        assertEquals(OwnerGate.Who.CAPTURE_GUEST, inp(V.UNSURE, 0.33, awaiting = true, newSession = false, prev = OwnerGate.Who.OWNER).who)
        assertEquals(OwnerGate.Who.OWNER, inp(V.VERIFIED, 0.6, awaiting = true).who)
        assertEquals(OwnerGate.Who.IGNORE, inp(V.REJECTED, 0.05, awaiting = true, speech = false).who)                         // سرفه
        // مهمان فعال
        assertEquals(OwnerGate.Who.GUEST, inp(V.REJECTED, 0.05, active = true, gs = 0.55).who)
        assertTrue(inp(V.REJECTED, 0.05, active = true, gs = 0.55).guest)
        assertEquals(OwnerGate.Who.IGNORE, inp(V.REJECTED, 0.05, active = true, gs = 0.20).who)                                // نفر سوم
        assertEquals(OwnerGate.Who.GUEST, inp(V.REJECTED, 0.05, frames = 40, active = true, gs = 0.45).who)                    // کوتاه ولی شبیه
        assertEquals(OwnerGate.Who.GUEST, inp(V.UNSURE, 0.05, frames = 40, newSession = false, prev = OwnerGate.Who.GUEST, active = true, gs = 0.30).who)
        assertEquals(OwnerGate.Who.OWNER, inp(V.VERIFIED, 0.6, active = true, gs = 0.30).who)
        assertEquals(OwnerGate.Who.GUEST, inp(V.VERIFIED, 0.41, active = true, gs = 0.70).who)                                // بسیار شبیه‌تر به مهمان
        // پنج دقیقه تمام شد (active=false): همان صدا دیگر جوابی نمی‌گیرد
        assertEquals(OwnerGate.Who.IGNORE, inp(V.REJECTED, 0.05, gs = Double.NaN).who)
    }

    /** سناریوی کامل با ساعت جعلی: صاحب گوشی اجازه می‌دهد، مهمان ۴:۵۹ جواب می‌گیرد، ۵:۰۰ نه؛ صاحب گوشی همیشه */
    @Test fun scenarioWithFakeClock() {
        val c = Clock(); val g = GuestPass { c.now() }
        val guestVoice = floatArrayOf(0f, 1f, 0.1f)
        fun turn(v: SpeakerVerify.Verdict, s: Double, vec: FloatArray?, prev: OwnerGate.Who?): OwnerGate.Who {
            val d = OwnerGate.decide(OwnerGate.Input(true, v, s, 200, acc, rej, g.awaiting(), g.active(), g.score(vec), prev == null, prev))
            if (d.who == OwnerGate.Who.CAPTURE_GUEST) g.capture(vec)
            if (d.who == OwnerGate.Who.GUEST) g.learn(vec, 200)
            return d.who
        }
        assertEquals(OwnerGate.Who.IGNORE, turn(SpeakerVerify.Verdict.REJECTED, 0.05, guestVoice, null))          // پیش از اجازه
        assertEquals(GuestCommand.Kind.GRANT, k("به این صدا جواب بده")); g.grant()
        c.t += 5_000
        assertEquals(OwnerGate.Who.CAPTURE_GUEST, turn(SpeakerVerify.Verdict.REJECTED, 0.05, guestVoice, OwnerGate.Who.OWNER))
        val captured = c.t
        c.t = captured + 4 * 60_000 + 59_000
        assertEquals(OwnerGate.Who.GUEST, turn(SpeakerVerify.Verdict.REJECTED, 0.06, guestVoice, OwnerGate.Who.GUEST))
        assertEquals(OwnerGate.Who.OWNER, turn(SpeakerVerify.Verdict.VERIFIED, 0.6, floatArrayOf(1f, 0f, 0f), OwnerGate.Who.GUEST))
        c.t = captured + GuestPass.DURATION_MS
        assertEquals(GuestPass.Event.EXPIRED, g.tick())
        assertEquals(OwnerGate.Who.IGNORE, turn(SpeakerVerify.Verdict.REJECTED, 0.06, guestVoice, OwnerGate.Who.GUEST))
        assertEquals(OwnerGate.Who.OWNER, turn(SpeakerVerify.Verdict.VERIFIED, 0.6, floatArrayOf(1f, 0f, 0f), null))
    }

    @Test fun wakeHitOnlyIgnoresClearOtherVoices() {
        // ۲.۳۲.۲: فقط با ۲ ثانیه گفتار تمیز (قبلاً ۵۰ قاب)
        assertTrue(OwnerGate.wakeHitIgnored(true, 0.05, 250, rej, false, false, Double.NaN))
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.05, 80, rej, false, false, Double.NaN))
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.05, OwnerGate.WAKE_MIN_FRAMES - 1, rej, false, false, Double.NaN))   // اسم تنها کوتاه است
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.30, 250, rej, false, false, Double.NaN))                              // نامطمئن: نوبت بعد تصمیم می‌گیرد
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.05, 250, rej, true, false, Double.NaN))                               // منتظر مهمان
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.05, 250, rej, false, true, 0.5))                                      // مهمان فعال
        assertTrue(OwnerGate.wakeHitIgnored(true, 0.05, 250, rej, false, true, 0.05))
        assertFalse(OwnerGate.wakeHitIgnored(false, 0.05, 250, rej, false, false, Double.NaN))
        assertFalse(OwnerGate.wakeHitIgnored(true, Double.NaN, 250, rej, false, false, Double.NaN))
    }

    @Test fun confirmAnswersFromOwnerOnly() {
        assertTrue(OwnerGate.confirmAccepted(false, true, V.REJECTED, 0.0, 30, rej, 0.9))
        assertFalse(OwnerGate.confirmAccepted(true, false, V.REJECTED, 0.1, 200, rej, Double.NaN))
        assertTrue(OwnerGate.confirmAccepted(true, false, V.UNSURE, 0.30, 30, rej, Double.NaN))       // «آره» کوتاهِ صاحب گوشی
        // ۲.۳۲.۲: «آره»ی کوتاه با امتیاز پایین هم پذیرفته (امتیاز ۰٫۳ ثانیه بی‌اعتبار است؛ صاحب گوشی 0.04–0.41 روی جمله‌ی کوتاه)
        assertTrue(OwnerGate.confirmAccepted(true, false, V.UNSURE, 0.20, 30, rej, Double.NaN))
        // کار حساس مهمان: فقط صاحب گوشی
        assertFalse(OwnerGate.confirmAccepted(true, true, V.UNSURE, 0.30, 30, rej, 0.50))             // شبیه مهمان
        assertTrue(OwnerGate.confirmAccepted(true, true, V.UNSURE, 0.35, 30, rej, 0.10))
        assertFalse(OwnerGate.confirmAccepted(true, true, V.UNSURE, 0.35, 200, rej, 0.10))            // بلند ولی تأییدنشده
        assertTrue(OwnerGate.confirmAccepted(true, true, V.VERIFIED, 0.6, 200, rej, 0.10))
        assertFalse(OwnerGate.confirmAccepted(true, true, V.UNAVAILABLE, Double.NaN, 0, rej, Double.NaN))
        assertTrue(OwnerGate.confirmAccepted(true, false, V.UNAVAILABLE, Double.NaN, 0, rej, Double.NaN))
    }

    @Test fun guestPolicy() {
        for (t in listOf("say", "wait", "finish", "media_control", "set_alarm", "flashlight")) assertEquals(t, GuestPolicy.Rule.ALLOW, GuestPolicy.rule(t))
        assertEquals(GuestPolicy.Rule.ALLOW, GuestPolicy.rule("play_media", "music"))
        assertEquals(GuestPolicy.Rule.OWNER_CONFIRM, GuestPolicy.rule("play_media", "video"))
        for (t in listOf("place_call", "smart_call", "send_message", "share_file")) assertEquals(t, GuestPolicy.Rule.OWNER_CONFIRM, GuestPolicy.rule(t))
        for (t in listOf("tap", "type_text", "open_app", "global_action", "remember", "forget", "find_file", "cancel_task", "list_tasks", "swipe", "read_page"))
            assertEquals(t, GuestPolicy.Rule.DENY, GuestPolicy.rule(t))
        assertTrue(GuestPolicy.DENIED_RESULT.startsWith(GuestPolicy.DENIED_PREFIX))
        assertTrue(GuestPolicy.ownerQuestion("place_call", "علی").first.contains("علی"))
    }

    // ─────────────────────────── ریاضی امتیاز و آستانه
    private fun unitNoise(seed: Long, base: FloatArray?, noise: Double, dim: Int = 192): FloatArray {
        val r = Random(seed)
        return FloatArray(dim) { i -> ((base?.get(i) ?: 0f) + r.nextGaussian() * noise).toFloat() }
    }

    @Test fun centroidAndFusedScore() {
        val a = floatArrayOf(3f, 0f); val b = floatArrayOf(0f, 1f)
        val c = SpeakerVerify.centroid(listOf(a, b))!!
        assertEquals(1.0, sqrt((c[0] * c[0] + c[1] * c[1]).toDouble()), 1e-6)
        assertEquals(c[0], c[1], 1e-6f)                                       // هر نمونه هم‌وزن (نه بزرگ‌تر = مهم‌تر)
        val s = SpeakerVerify.fused(a, listOf(a, b))
        assertEquals(0.7 * sqrt(0.5) + 0.3 * 1.0, s, 1e-6)
        assertEquals(0.0, SpeakerVerify.fused(a, emptyList()), 0.0)
        assertNull(SpeakerVerify.centroid(emptyList()))
    }

    @Test fun centroidBeatsSingleSamplesForNoisyOwner() {
        // نمونه‌های پرنویز یک گوینده: شباهت نوبت تازه به مرکز بیشتر از میانگین شباهت به تک‌نمونه‌هاست (دلیل امتیاز ترکیبی)
        val owner = unitNoise(1, null, 1.0)
        val enr = (10L..17L).map { unitNoise(it, owner, 1.2) }
        val turn = unitNoise(99, owner, 1.2)
        val single = enr.map { SpeakerVerify.cosine(turn, it) }.average()
        assertTrue(SpeakerVerify.cosine(turn, SpeakerVerify.centroid(enr)!!) > single + 0.1)
    }

    @Test fun calibrationPerEngineAndBounds() {
        val owner = unitNoise(1, null, 1.0)
        val tight = SpeakerVerify.Profile((10L..17L).map { unitNoise(it, owner, 0.3) }, engine = SpkEngines.CAMPP)
        val loose = SpeakerVerify.Profile((10L..17L).map { unitNoise(it, owner, 4.0) }, engine = SpkEngines.CAMPP)
        val ct = SpeakerVerify.calibrate(tight); val cl = SpeakerVerify.calibrate(loose)
        assertEquals(SpkEngines.CAMPP_PARAMS.acceptMax, ct.accept, 1e-9)       // یکدست: سقف
        assertEquals(SpkEngines.CAMPP_PARAMS.acceptMin, cl.accept, 1e-9)       // پراکنده: کف
        assertTrue(SpeakerVerify.weak(loose)); assertFalse(SpeakerVerify.weak(tight))
        assertEquals(ct.accept - SpkEngines.CAMPP_PARAMS.rejectMargin, ct.reject, 1e-9)
        val mid = SpeakerVerify.Profile((10L..17L).map { unitNoise(it, owner, 0.9) }, engine = SpkEngines.CAMPP)
        val cm = SpeakerVerify.calibrate(mid)
        val expect = (cm.mean - SpeakerVerify.ACCEPT_K * cm.sd).coerceIn(SpkEngines.CAMPP_PARAMS.acceptMin, SpkEngines.CAMPP_PARAMS.acceptMax)
        assertEquals(expect, cm.accept, 1e-9)
        // Vosk محدوده‌ی خودش را دارد
        val v = SpeakerVerify.Profile(loose.enrolled, engine = SpkEngines.VOSK)
        assertEquals(SpkEngines.VOSK_PARAMS.acceptMin, SpeakerVerify.acceptThreshold(v), 1e-9)
        // نمایه‌ی خالی
        assertEquals(SpeakerVerify.Verdict.OFF, SpeakerVerify.decide(0.9, 300, SpeakerVerify.Profile(emptyList())))
    }

    @Test fun ownerVerifiedOtherRejectedWithV2Profile() {
        val owner = unitNoise(1, null, 1.0); val other = unitNoise(2, null, 1.0)
        val p = SpeakerVerify.Profile((10L..17L).map { unitNoise(it, owner, 0.8) }, engine = SpkEngines.CAMPP)
        assertEquals(SpeakerVerify.Verdict.VERIFIED, SpeakerVerify.decide(SpeakerVerify.score(unitNoise(50, owner, 0.8), p), 200, p))
        assertEquals(SpeakerVerify.Verdict.REJECTED, SpeakerVerify.decide(SpeakerVerify.score(unitNoise(51, other, 0.8), p), 200, p))
        // کوتاه: هرگز «رد» نیست، فقط نامطمئن (دروازه تصمیم می‌گیرد)
        assertEquals(SpeakerVerify.Verdict.UNSURE, SpeakerVerify.decide(SpeakerVerify.score(unitNoise(51, other, 0.8), p), 40, p))
    }

    @Test fun encodeDecodeV2AndLegacy() {
        val p = SpeakerVerify.Profile(listOf(floatArrayOf(0.5f, -1f), floatArrayOf(0.25f, 2f)), listOf(floatArrayOf(1f, 1f)), engine = SpkEngines.CAMPP)
        val e = SpeakerVerify.encode(p)
        assertTrue(e.startsWith("2#${SpkEngines.CAMPP}#"))
        val q = SpeakerVerify.decode(e)
        assertEquals(SpkEngines.CAMPP, q.engine); assertEquals(2, q.version); assertFalse(q.legacy)
        assertEquals(2, q.enrolled.size); assertEquals(1, q.adapted.size); assertEquals(-1f, q.enrolled[0][1], 1e-5f)
        // قالب ۲.۲۷–۲.۳۱ (بدون پیشوند) = Vosk قدیمی
        val legacy = SpeakerVerify.decode("0.10000,0.20000;0.30000,0.40000|")
        assertTrue(legacy.legacy); assertEquals(SpkEngines.VOSK, legacy.engine); assertEquals(2, legacy.enrolled.size)
        assertTrue(SpeakerVerify.weak(legacy))
        // موتور ناشناخته: خالی (ثبت دوباره)
        assertTrue(SpeakerVerify.decode("2#future-engine#0.1,0.2|").isEmpty)
        // تطبیق موتور را نگه می‌دارد
        assertEquals(SpkEngines.CAMPP, SpeakerVerify.adapt(q, floatArrayOf(0f, 1f)).engine)
    }

    @Test fun badEnrollSampleByLeaveOneOut() {
        val owner = unitNoise(1, null, 1.0)
        val good = (10L..16L).map { unitNoise(it, owner, 0.6) }
        assertNull(SpeakerVerify.badEnrollSample(good))
        val withStranger = good.take(3) + unitNoise(77, unitNoise(2, null, 1.0), 0.6) + good.drop(3)
        assertEquals(3, SpeakerVerify.badEnrollSample(withStranger))
        assertNull(SpeakerVerify.badEnrollSample(good.take(2)))
    }

    @Test fun adaptationNeedsMarginLongSpeechUnlockedAndNoGuest() {
        val owner = unitNoise(1, null, 1.0)
        val p = SpeakerVerify.Profile((10L..17L).map { unitNoise(it, owner, 0.8) }, engine = SpkEngines.CAMPP)
        val hi = SpeakerVerify.acceptThreshold(p) + SpeakerVerify.ADAPT_MARGIN + 0.01
        assertTrue(SpeakerVerify.shouldAdapt(hi, 200, p, unlocked = true))
        assertFalse(SpeakerVerify.shouldAdapt(hi, 200, p, unlocked = true, guestActive = true))
        assertFalse(SpeakerVerify.shouldAdapt(hi, 100, p, unlocked = true))
        assertFalse(SpeakerVerify.shouldAdapt(hi, 200, p, unlocked = false))
        assertFalse(SpeakerVerify.shouldAdapt(SpeakerVerify.acceptThreshold(p), 200, p, unlocked = true))
        var a = p; repeat(12) { a = SpeakerVerify.adapt(a, unitNoise(100L + it, owner, 0.8)) }
        assertEquals(SpeakerVerify.ADAPT_MAX, a.adapted.size)
        assertEquals(8, a.enrolled.size)
    }

    // ─────────────────────────── بخش گفتار (حداقل طول گفتار)
    @Test fun speechSpanFindsVoicedPartWithMargin() {
        val fs = 16000
        val pcm = ShortArray(fs * 3)
        val r = Random(3)
        for (i in pcm.indices) pcm[i] = (r.nextGaussian() * 30).toInt().toShort()                     // نویز کم
        for (i in fs until 2 * fs) pcm[i] = (pcm[i] + 8000 * sin(2 * PI * 180 * i / fs)).toInt().toShort() // یک ثانیه «گفتار»
        val s = SpeechSpan.analyze(pcm)
        assertTrue(s.speechFrames in 95..101)
        assertEquals(fs - 15 * SpeechSpan.FRAME, s.start)
        assertEquals(2 * fs + 15 * SpeechSpan.FRAME, s.end)
        assertEquals(0, SpeechSpan.analyze(ShortArray(fs)).speechFrames)                              // سکوت دیجیتال
        assertEquals(0, SpeechSpan.analyze(ShortArray(10)).speechFrames)
    }
}
