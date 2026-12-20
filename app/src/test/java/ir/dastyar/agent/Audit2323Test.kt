package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ۲.۳۲.۳: بازبینی ایستای ۲.۳۲.۰–۲.۳۲.۲ (docs/specs/audit-2.32.3.md).
 *  1. اسم + دستور فقط وقتی هر دو تمیزند به سنجش صدا می‌روند (دستورِ وسط سلام/جواب ولورا دیگر «تمیز» حساب نمی‌شود).
 *  2. «به این صدا جواب بده»: صدای آلوده مهمان را نمی‌گیرد (بی‌بردار/بردار ولورا).
 *  3. سنجش دیررس لحظه‌ی بیدارباش: یک تصمیم برای هر بیدارباش (HitCheckToken).
 */
class Audit2323Test {
    private val acc = 0.45
    private val rej = 0.33
    private val V = SpeakerVerify.Verdict.UNSURE

    @Test fun nameJoinedOnlyWhenCommandIsClean() {
        val clean = ClipAudit.forTurn(96_000, bargeIn = false, ownAudioMs = 0)
        assertEquals(ClipAudit.CLEAN, clean)
        assertTrue(ClipAudit.joinName(nameClean = true, command = clean))
        // دستور وسط سلام/جواب ولورا (barge-in): نه چسباندن، نه سنجش «تمیز»
        val barge = ClipAudit.forTurn(96_000, bargeIn = true, ownAudioMs = 0)
        assertTrue(barge.whole)
        assertFalse(ClipAudit.joinName(nameClean = true, command = barge))
        // پخش‌کننده‌ی ولورا در ۸۰۰ میلی‌ثانیه‌ی اول هنوز صدا داشت
        val own = ClipAudit.forTurn(96_000, bargeIn = false, ownAudioMs = 800)
        assertTrue(own.partial)
        assertNotEquals(ClipAudit.CLEAN, own)
        assertFalse(ClipAudit.joinName(nameClean = true, command = own))
        // اسمِ روی آهنگ: مثل ۲.۳۲.۲ چسبانده نمی‌شود
        assertFalse(ClipAudit.joinName(nameClean = false, command = clean))
    }

    private fun gate(contaminated: Boolean, verdict: SpeakerVerify.Verdict = V, score: Double = 0.30, frames: Int = 250,
                     newSession: Boolean = false, prev: OwnerGate.Who? = OwnerGate.Who.OWNER) =
        OwnerGate.decide(OwnerGate.Input(lockOn = true, verdict = verdict, ownerScore = score, frames = frames, accept = acc, reject = rej,
            guestAwaiting = true, newSession = newSession, sessionSpeaker = prev, contaminated = contaminated))

    @Test fun guestNotCapturedOnContaminatedAudio() {
        // تمیز و متفاوت: مثل قبل گرفته می‌شود
        assertEquals(OwnerGate.Who.CAPTURE_GUEST, gate(contaminated = false).who)
        assertEquals(OwnerGate.Who.CAPTURE_GUEST, gate(contaminated = false, verdict = SpeakerVerify.Verdict.REJECTED, score = 0.05).who)
        // حرف وسط جواب ولورا (صدای آلوده): گرفته نمی‌شود؛ در گفت‌وگوی صاحب گوشی جواب داده می‌شود و منتظر نوبت تمیز می‌ماند
        val d = gate(contaminated = true, frames = 0, score = Double.NaN)
        assertEquals(OwnerGate.Who.OWNER, d.who)
        val d2 = gate(contaminated = true, verdict = SpeakerVerify.Verdict.REJECTED, score = 0.08, newSession = true, prev = null)
        assertNotEquals(OwnerGate.Who.CAPTURE_GUEST, d2.who)
        // صاحب گوشیِ تأییدشده هیچ‌وقت مهمان نمی‌شود
        assertEquals(OwnerGate.Who.OWNER, gate(contaminated = false, verdict = SpeakerVerify.Verdict.VERIFIED, score = 0.55).who)
    }

    @Test fun hitCheckDecidedOnce() {
        val t = HitCheckToken()
        assertTrue(t.claim())
        assertFalse(t.claim())
        // دو رشته هم‌زمان: دقیقاً یکی برنده
        repeat(50) {
            val k = HitCheckToken()
            val wins = java.util.concurrent.atomic.AtomicInteger()
            val th = List(4) { Thread { if (k.claim()) wins.incrementAndGet() } }
            th.forEach { it.start() }; th.forEach { it.join() }
            assertEquals(1, wins.get())
        }
    }
}
