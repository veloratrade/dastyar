package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۴ — مسابقه‌ی «پخش‌کننده‌ی خود ولورا هنوز شروع نشده ولی مسیریاب به کار روی صفحه رفت» */
class OwnPlaybackTest {
    private fun st(active: Boolean = true, started: Boolean = false, playing: Boolean = false, userPaused: Boolean = false,
                   transient: Boolean = false, failed: Boolean = false, since: Long = 0) =
        OwnPlayback.state(active, started, playing, userPaused, transient, failed, since)

    @Test fun startingCountsAsPlaying() {
        val s = st(since = 400)
        assertEquals(OwnPlayback.State.STARTING, s)
        assertTrue(OwnPlayback.countsAsPlaying(s))
    }

    @Test fun startingTooLongIsFailure() {
        assertEquals(OwnPlayback.State.FAILED, st(since = OwnPlayback.START_GRACE_MS + 1))
        assertFalse(OwnPlayback.countsAsPlaying(st(since = OwnPlayback.START_GRACE_MS + 1)))
    }

    @Test fun codecErrorIsFailure() = assertEquals(OwnPlayback.State.FAILED, st(failed = true, since = 100))

    @Test fun transientPauseStillPlayingButUserPauseIsNot() {
        assertTrue(OwnPlayback.countsAsPlaying(st(started = true, transient = true)))
        assertFalse(OwnPlayback.countsAsPlaying(st(started = true, userPaused = true)))
        assertEquals(OwnPlayback.State.IDLE, st(active = false))
    }

    /** لاگ ۲.۲۳: «start #0 via codec» و هم‌زمان ولورا حرف می‌زد → هر نمونه رد می‌شد و ۳ ثانیه بعد NOT_PLAYING */
    @Test fun ownPlayerNotRejectedWhileAssistantSpeaks() {
        assertTrue(OwnPlayback.sample(OwnPlayback.State.STARTING, assistantSpeaking = true, otherMusicActive = false))
        assertTrue(OwnPlayback.sample(OwnPlayback.State.PLAYING, assistantSpeaking = true, otherMusicActive = false))
        // isMusicActive وقتی خود ولورا حرف می‌زند معتبر نیست
        assertFalse(OwnPlayback.sample(OwnPlayback.State.IDLE, assistantSpeaking = true, otherMusicActive = true))
        assertTrue(OwnPlayback.sample(OwnPlayback.State.IDLE, assistantSpeaking = false, otherMusicActive = true))
        assertEquals(1, OwnPlayback.hitsNeeded(OwnPlayback.State.STARTING))
        assertEquals(2, OwnPlayback.hitsNeeded(OwnPlayback.State.IDLE))
    }

    /** مسیریاب: با نتیجه‌ی VERIFIED جواب محلی؛ با NOT_PLAYING به کار روی صفحه می‌رفت (همان باگ) */
    @Test fun routerStaysLocalWhenOwnPlayerIsStarting() {
        val handoff = setOf("send_message", "camera")
        val own = OwnPlayback.State.STARTING
        val raw = "NOT_PLAYING: پخش‌کننده‌ی داخلی ولورا پخش را شروع نکرد."
        val result = if (OwnPlayback.overridesNotPlaying(own, sinceStartMs = 3200)) "${FinishGate.VERIFIED} در حال پخش" else raw
        assertEquals(QuickTurn.Next.REPLY_LOCAL, QuickTurn.next(listOf("play_media" to result), handoff))
        // بدون اصلاح، همان مسیر ۲.۲۳: کار روی صفحه
        assertEquals(QuickTurn.Next.TASK, QuickTurn.next(listOf("play_media" to raw), handoff))
    }

    @Test fun overrideOnlyForFreshStart() {
        assertTrue(OwnPlayback.overridesNotPlaying(OwnPlayback.State.PLAYING, 2000))
        // آهنگ قدیمی خود ولورا وقتی کاربر یوتیوب خواسته: «پخش نشد» درست است
        assertFalse(OwnPlayback.overridesNotPlaying(OwnPlayback.State.PLAYING, 60_000))
        assertFalse(OwnPlayback.overridesNotPlaying(OwnPlayback.State.FAILED, 1000))
        assertFalse(OwnPlayback.overridesNotPlaying(OwnPlayback.State.IDLE, -1))
    }
}
