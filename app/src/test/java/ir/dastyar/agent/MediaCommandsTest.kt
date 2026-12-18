package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.17: فرمان‌های پخش محلی و گوش دادن وسط موزیک. */
class MediaCommandsTest {
    @Test fun parsesCommands() {
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("برو بعدی"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("آهنگ بعدی"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("بعدی لطفاً"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("ردش کن"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("آهنگو عوض کن"))
        assertEquals(MediaCommands.Cmd.PREVIOUS, MediaCommands.parse("آهنگ قبلی"))
        assertEquals(MediaCommands.Cmd.PREVIOUS, MediaCommands.parse("برو قبلی"))
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse("قطع کن"))
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse("قطعش کن"))
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse("آهنگو قطع کن"))
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse("نگهش دار"))
        assertEquals(MediaCommands.Cmd.PLAY, MediaCommands.parse("پخش کن"))
        assertEquals(MediaCommands.Cmd.PLAY, MediaCommands.parse("دوباره پخش کن"))
        assertEquals(MediaCommands.Cmd.VOLUME_UP, MediaCommands.parse("صدا رو زیاد کن"))
        assertEquals(MediaCommands.Cmd.VOLUME_UP, MediaCommands.parse("صداشو بلندتر کن"))
        assertEquals(MediaCommands.Cmd.VOLUME_UP, MediaCommands.parse("صدا رو یه کم زیاد کن"))
        assertEquals(MediaCommands.Cmd.VOLUME_DOWN, MediaCommands.parse("صدا رو کم کن"))
        assertEquals(MediaCommands.Cmd.VOLUME_DOWN, MediaCommands.parse("یواش‌تر"))
        assertEquals(MediaCommands.Cmd.VOLUME_DOWN, MediaCommands.parse("صداشو آروم کن"))
    }

    @Test fun otherSentencesGoToModel() {
        assertNull(MediaCommands.parse("پیام بعدی رو بخون"))
        assertNull(MediaCommands.parse("قطع کن تماسو"))
        assertNull(MediaCommands.parse("آهنگ شادمهر رو پخش کن"))
        assertNull(MediaCommands.parse("به علی زنگ بزن"))
        assertNull(MediaCommands.parse("صدا رو زیاد و کم کن"))
        assertNull(MediaCommands.parse(""))
        assertNull(MediaCommands.parse("قسمت بعدی سریال رو تو نتفلیکس بیار"))
    }

    @Test fun wakeWordStrippedWithCustomName() {
        // «سارا برو بعدی» با کلمه‌ی بیدارباش سفارشی «سارا»
        assertEquals("برو بعدی", VoiceText.stripWake("سارا برو بعدی", "سارا"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse(VoiceText.stripWake("سارا برو بعدی", "سارا")))
        assertEquals("برو بعدی", WakeMatcher.textAfterWake("سارا برو بعدی", "سارا"))
        assertEquals("قطع کن", WakeMatcher.textAfterWake("ولو را قطع کن", "ولورا"))
        assertNull(WakeMatcher.textAfterWake("برو بعدی", "سارا"))
        assertEquals("برو بعدی", WakeMatcher.parsePartial("{\"partial\" : \"برو بعدی\"}"))
    }

    @Test fun localOnlyWhenMediaActiveOrRecent() {
        val next = MediaCommands.Cmd.NEXT
        assertTrue(MediaCommands.shouldHandleLocally(next, musicActive = true, msSinceMedia = 0, pendingQuestion = false))
        assertTrue(MediaCommands.shouldHandleLocally(MediaCommands.Cmd.PLAY, false, 3 * 60_000, false))
        assertFalse(MediaCommands.shouldHandleLocally(MediaCommands.Cmd.PLAY, false, -1, false))
        // بدون موزیک «قطع کن» یعنی پایان گفت‌وگو، نه فرمان پخش
        assertFalse(MediaCommands.shouldHandleLocally(MediaCommands.Cmd.PAUSE, false, -1, false))
        assertFalse(MediaCommands.shouldHandleLocally(MediaCommands.Cmd.PAUSE, false, 30 * 60_000, false))
        // جواب سؤال دستیار مقدم است
        assertFalse(MediaCommands.shouldHandleLocally(next, true, 0, pendingQuestion = true))
        assertFalse(MediaCommands.shouldHandleLocally(null, true, 0, false))
    }

    private fun st(music: Boolean, speaking: Boolean = false, session: Boolean = false, inCall: Boolean = false) = WakeArm.State(
        serviceRunning = true, alreadyListening = false, screenOn = true, listenScreenOff = false, inCall = inCall, callAware = true,
        sessionOrTask = session, assistantSpeaking = speaking, musicActive = music)

    @Test fun listeningStaysArmedWhileMediaPlays() {
        assertEquals(WakeArm.Decision.LISTEN, WakeArm.decide(st(music = true)))
        assertEquals(WakeArm.Decision.LISTEN, WakeArm.decide(st(music = false)))
        // بعد از پایان گفت‌وگویی که آهنگ را شروع کرد (session=false) دوباره گوش می‌دهد
        assertEquals(WakeArm.Decision.LISTEN, WakeArm.decide(st(music = true, session = false)))
        assertEquals(WakeArm.Decision.RETRY_SOON, WakeArm.decide(st(music = true, speaking = true)))
        assertEquals(WakeArm.Decision.SKIP, WakeArm.decide(st(music = true, inCall = true)))
        assertEquals(WakeArm.Decision.SKIP, WakeArm.decide(st(music = true, session = true)))
        // روی موزیک نتیجه‌ی ناتمام هم بررسی می‌شود و جمله‌ی بی‌پایان از نو شروع می‌شود
        assertTrue(WakeArm.checkPartial(true, 3)); assertFalse(WakeArm.checkPartial(false, 3))
        assertTrue(WakeArm.shouldResetUtterance(true, 80)); assertFalse(WakeArm.shouldResetUtterance(false, 500))
        assertTrue(WakeArm.leadFrames(true) < WakeArm.leadFrames(false))
    }

    @Test fun wakeSpottedInPartialOverMusic() {
        // روی موزیک فقط partial می‌رسد؛ تطبیق کلمه‌ی کامل همان است
        val p = WakeMatcher.parsePartial("{\"partial\":\"لا لا سارا برو بعدی\"}")
        assertTrue(WakeMatcher.spot(listOf(p to 0.0), "سارا", 60))
        assertTrue(WakeMatcher.hasWordsAfterWake(listOf(p to 0.0), "سارا"))
        assertFalse(WakeMatcher.spot(listOf("ساراها اومدن" to 0.0), "سارا", 60))
    }
}
