package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۴ — پخش اپ دیگر پیش از ضبط و گرفتن فوکوس پیش از باز کردن میکروفون */
class PreCaptureFocusTest {
    private val music = OtherPlayback.Config(OtherPlayback.USAGE_MEDIA, OtherPlayback.CONTENT_MUSIC)
    private val speech = OtherPlayback.Config(OtherPlayback.USAGE_MEDIA, OtherPlayback.CONTENT_SPEECH)

    /** لاگ ۲.۲۳: موزیک بلند ولی otherAudible=false چون صدای خود ولورا تازه پخش شده بود */
    @Test fun otherMusicDetectedWhileVeloraSpeaks() {
        assertTrue(OtherPlayback.detect(listOf(music, speech), ownPlayer = false, ownSpeaking = true, musicActive = true))
    }

    @Test fun ownSoundsAreSubtracted() {
        assertFalse(OtherPlayback.detect(listOf(speech), ownPlayer = false, ownSpeaking = true, musicActive = true))
        assertFalse(OtherPlayback.detect(listOf(music), ownPlayer = true, ownSpeaking = false, musicActive = true))
        assertTrue(OtherPlayback.detect(listOf(music, music), ownPlayer = true, ownSpeaking = false, musicActive = true))
        assertFalse(OtherPlayback.detect(emptyList(), ownPlayer = false, ownSpeaking = false, musicActive = false))
    }

    @Test fun fallbackToIsMusicActiveWithoutConfigs() {
        assertTrue(OtherPlayback.detect(emptyList(), ownPlayer = false, ownSpeaking = false, musicActive = true))
        assertFalse(OtherPlayback.detect(emptyList(), ownPlayer = false, ownSpeaking = true, musicActive = true))
    }

    @Test fun notificationsAndCallsAreNotPlayback() {
        val notif = OtherPlayback.Config(5, 4)
        assertFalse(OtherPlayback.detect(listOf(notif), ownPlayer = false, ownSpeaking = false, musicActive = false))
    }

    @Test fun focusRequestedBeforeCaptureOnlyWhenNeeded() {
        assertEquals(PreCaptureFocus.Action.REQUEST, PreCaptureFocus.decide(otherAudible = true, alreadyHeld = false))
        assertEquals(PreCaptureFocus.Action.NONE, PreCaptureFocus.decide(otherAudible = true, alreadyHeld = true))
        assertEquals(PreCaptureFocus.Action.NONE, PreCaptureFocus.decide(otherAudible = false, alreadyHeld = false))
    }

    @Test fun waitEndsWhenOtherAppPauses() {
        val w = FocusWait()
        assertEquals(FocusWait.Verdict.WAIT, w.feed(true))
        assertEquals(FocusWait.Verdict.WAIT, w.feed(true))
        assertEquals(FocusWait.Verdict.WAIT, w.feed(false))
        assertEquals(FocusWait.Verdict.PAUSED, w.feed(false))
        assertEquals(200L, w.elapsedMs)
    }

    @Test fun waitIsBoundedWhenAppIgnoresFocus() {
        val w = FocusWait()
        var v = FocusWait.Verdict.WAIT
        var n = 0
        while (v == FocusWait.Verdict.WAIT) { v = w.feed(true); n++ }
        assertEquals(FocusWait.Verdict.TIMEOUT, v)
        assertTrue(w.elapsedMs <= PreCaptureFocus.MAX_WAIT_MS)
        assertEquals((PreCaptureFocus.MAX_WAIT_MS / PreCaptureFocus.POLL_MS).toInt(), n)
    }
}
