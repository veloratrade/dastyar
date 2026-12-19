package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * شبیه‌سازی زمانیِ گفت‌وگو (نوبت ۱ ← جواب Live ← نوبت ۲ … تا ۲۵ نوبت) با مدل AudioTrack در حالت STREAM.
 * مدل AudioTrack طبق مستند رسمی: بعد از play() یا بعد از underrun، پخش فقط وقتی (دوباره) شروع می‌شود که صف به حداقل
 * وابسته به دستگاه برسد. این‌جا بدترین حالت (حداقل = بافر ۱ ثانیه، اندروید قبل از ۱۲) شبیه‌سازی می‌شود.
 */
class SessionTurnsTest {
    private val rate = 24000

    private class FakeTrack(val threshold: Int, val rate: Int) {
        var queue = 0L; var head = 0L; var started = false; var lastMoveAt = 0L
        fun write(frames: Long) { queue += frames }
        fun tick(nowMs: Long, ms: Int) {
            if (!started && queue >= threshold) started = true
            if (started) {
                val adv = minOf(queue, rate.toLong() * ms / 1000)
                if (adv > 0) { head += adv; queue -= adv; lastMoveAt = nowMs }
                if (queue == 0L) started = false   // underrun: برای شروع دوباره باید به آستانه برسد
            }
        }
    }

    /**
     * یک جواب Live: تکه‌های ۱۰۰ میلی‌ثانیه‌ای هر ۵۰ میلی‌ثانیه (سریع‌تر از پخش)، با یک مکث شبکه‌ی [gapMs] بعد از [gapAfterChunk] تکه.
     * خروجی: (زمان آزاد شدن میکروفون، زمان پایان صدای شنیدنی)
     */
    private fun reply(audioMs: Int, fixed: Boolean, gapAfterChunk: Int = -1, gapMs: Long = 0): Pair<Long, Long> {
        val tr = FakeTrack(threshold = rate, rate = rate)   // حداقل شروع = ۱ ثانیه (بافر)
        val chunks = audioMs / 100
        var now = 0L
        var sent = 0
        var nextAt = 0L
        val total = chunks * (rate / 10L)
        while (sent < chunks) {
            if (now >= nextAt) { tr.write(rate / 10L); sent++; nextAt = now + 50 + (if (sent == gapAfterChunk) gapMs else 0) }
            tr.tick(now, 10); now += 10
        }
        // turnComplete رسید
        if (!fixed) {
            // منطق ساده‌ی بدون PlaybackWait: while (playing && head < frames && waited < 30000)
            var waited = 0
            while (tr.head < total && waited < 30000) { tr.tick(now, 40); now += 40; waited += 40 }
            return now to tr.lastMoveAt
        }
        tr.write(rate.toLong())          // سکوت به اندازه‌ی بافر
        val w = PlaybackWait(total, rate, now, tr.head)
        while (!w.done(now, tr.head)) { tr.tick(now, 40); now += 40 }
        return now to now
    }

    /** آیا دستوری که کاربر [startAfterVoiceMs] بعد از تمام شدن صدای دستیار شروع می‌کند ([durMs] طول) ضبط می‌شود؟ */
    private fun heard(micFreeAt: Long, voiceEndAt: Long, startAfterVoiceMs: Long = 1000, durMs: Long = 2000): Boolean {
        val armAt = micFreeAt + 350               // delay(350) بعد از گفتن
        val cmdStart = voiceEndAt + startAfterVoiceMs
        return armAt <= cmdStart + durMs - 300    // دست‌کم ۳۰۰ میلی‌ثانیه از دستور باید ضبط شود
    }

    @Test fun turn2_oldPlaybackWaitBlocksMic_reproducesBug() {
        // جواب ۲٫۵ ثانیه‌ای با یک مکث ۱٫۵ ثانیه‌ای شبکه بعد از ۱٫۷ ثانیه صدا: underrun؛ دنباله‌ی ۰٫۸ ثانیه‌ای کمتر از
        // حداقلِ شروعِ دوباره است و هرگز پخش نمی‌شود
        val (free, voiceEnd) = reply(2500, fixed = false, gapAfterChunk = 17, gapMs = 1500)
        assertTrue("old wait ran to its 30s cap: $free", free > 25_000)
        assertFalse(heard(free, voiceEnd))
        // جواب کوتاه («باشه») اصلاً پخش نمی‌شد
        val (free2, _) = reply(600, fixed = false)
        assertTrue(free2 > 25_000)
    }

    @Test fun turn2_fixedPlaybackWaitReArmsMic() {
        for ((ms, gap) in listOf(600 to 0L, 1000 to 0L, 2500 to 1500L, 3700 to 800L, 8000 to 2000L, 1800 to 1500L)) {
            val (free, voiceEnd) = reply(ms, fixed = true, gapAfterChunk = 17, gapMs = gap)
            assertTrue("reply $ms: mic free at $free", free < ms * 1.3 + gap + 2500)
            assertTrue("reply $ms", heard(free, voiceEnd))
        }
    }

    /** یک نوبت گوش دادن: ته‌صدای دستیار، مکث [gapMs]، دستور با افت هجاها. خروجی: شنیده شد؟ */
    private fun listen(gapMs: Int, speechLevel: Double = 2200.0): Boolean {
        val prior = if (AudioCapturePrior.value > 0) AudioCapturePrior.value else 0.0
        val g = VadGate(prior = prior)
        val o = SpeechOnset()
        val frames = List(10) { 1400.0 - it * 60 } + List(gapMs / 20) { 120.0 } + (0 until 60).map { if (it % 3 == 2) 200.0 else speechLevel }
        var hit = false
        for (f in frames) { val loud = g.feed(f, hit); if (!hit && o.feed(loud)) hit = true }
        AudioCapturePrior.value = NoisePrior.next(prior, g.floor)
        return hit
    }
    private object AudioCapturePrior { var value = 0.0 }

    @Test fun twentyFiveTurns_neverStopsHearing() {
        AudioCapturePrior.value = 0.0
        var lastFree = 0L
        repeat(25) { turn ->
            val (free, voiceEnd) = reply(listOf(600, 1500, 2600, 900, 4200)[turn % 5], fixed = true, gapAfterChunk = 8, gapMs = if (turn % 3 == 0) 1200L else 0L)
            assertTrue("turn ${turn + 2}: mic re-armed in time", heard(free, voiceEnd))
            // کاربر گاهی بلافاصله و روی ته‌صدای دستیار حرف می‌زند (بدترین حالت برای کالیبراسیون)
            assertTrue("turn ${turn + 2}: speech detected (prior=${AudioCapturePrior.value})", listen(gapMs = if (turn % 2 == 0) 0 else 400))
            assertTrue(AudioCapturePrior.value <= NoisePrior.MAX)
            lastFree = free
        }
        assertTrue(lastFree > 0)
    }

    @Test fun noisePriorCannotRunAway() {
        var p = 120.0
        repeat(30) { p = NoisePrior.next(p, p * 2) }   // هر نوبت اندازه‌گیری دو برابر (ته‌صدا)
        assertEquals(NoisePrior.MAX, p, 0.001)
        assertEquals(150.0, NoisePrior.next(400.0, 150.0), 0.001)   // پایین آمدن آزاد
    }

    @Test fun watchdogBreaksAnyStuckSpeaking() {
        val start = 1_000L
        val d = SpeakWatchdog.deadlineMs(start, 40)
        assertFalse(SpeakWatchdog.overdue(start + 20_000, d, true))
        assertTrue(SpeakWatchdog.overdue(d + 1, d, true))
        assertFalse(SpeakWatchdog.overdue(d + 1, d, false))
        // سقف حتی برای متن خیلی بلند محدود است
        assertTrue(SpeakWatchdog.deadlineMs(0, 100_000) <= 20_000 + 600 * 150)
    }

    @Test fun playbackWaitStallAndDeadline() {
        val w = PlaybackWait(totalFrames = 24000, rate = 24000, startMs = 0, headAtStart = 0)
        assertFalse(w.done(100, 2400))
        assertFalse(w.done(500, 12000))
        assertTrue(w.done(1300, 12000))            // ۷۰۰+ میلی‌ثانیه بی‌حرکت
        val never = PlaybackWait(totalFrames = 24000, rate = 24000, startMs = 0)
        assertFalse(never.done(2000, 0))
        assertTrue(never.done(2600, 0))            // هرگز شروع نشد: طول صدا + ۱٫۵ ثانیه
        assertTrue(PlaybackWait(10, 24000, 0).done(0, 10))
    }
}
