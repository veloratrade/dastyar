package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** صحبت با ولورا وسط پخش موزیک (2.22) */
class PlaybackTalkTest {

    // ───── تماس در برابر موزیک
    @Test fun musicWithOwnCaptureIsNeverACall() {
        val m = AudioModePolicy.IN_COMMUNICATION
        // پخش ۶۰ ثانیه بعد از شروع ضبط بیدارباش شروع شد و حالت عوض شد: قبلاً «تماس» بود
        val own = AudioModePolicy.attributeChange(m, changedAt = 70_000, ownActive = true, chainStart = 10_000, ownEndedAt = 0, mediaPlaying = true)
        assertTrue(own)
        assertFalse(AudioModePolicy.isCall(m, ownAttributed = own, voiceCallAudio = false))
    }

    @Test fun handoffFromWakeToSessionKeepsAttribution() {
        val m = AudioModePolicy.IN_COMMUNICATION
        // حالت درست بعد از شروع ضبط بیدارباش عوض شد
        val own = AudioModePolicy.attributeChange(m, changedAt = 10_200, ownActive = true, chainStart = 10_000, ownEndedAt = 0, mediaPlaying = false)
        assertTrue(own)
        // ضبط بیدارباش تمام شد و ضبط گفت‌وگو شروع شد: تصمیم همان لحظه‌ی تغییر می‌ماند
        assertFalse(AudioModePolicy.isCall(m, own, voiceCallAudio = false))
        // تغییر حالت چند ثانیه بعد از پایان ضبط (پیش از شروع ضبط بعدی) هم مال ولوراست
        assertTrue(AudioModePolicy.attributeChange(m, changedAt = 12_000, ownActive = false, chainStart = 10_000, ownEndedAt = 11_000, mediaPlaying = true))
    }

    @Test fun realVoipCallStillDetected() {
        val m = AudioModePolicy.IN_COMMUNICATION
        // ولورا ضبط نمی‌کرد: تماس اپ دیگر
        val own = AudioModePolicy.attributeChange(m, 50_000, ownActive = false, chainStart = 0, ownEndedAt = 0, mediaPlaying = true)
        assertFalse(own)
        assertTrue(AudioModePolicy.isCall(m, own, voiceCallAudio = false))
        // حتی اگر حالت به ولورا نسبت داده شده بود، صدای واقعی تماس (USAGE_VOICE_COMMUNICATION) یعنی تماس
        assertTrue(AudioModePolicy.isCall(m, ownAttributed = true, voiceCallAudio = true))
        // ضبط ولورا خیلی وقت پیش تمام شده، بدون موزیک و دور از شروع
        assertFalse(AudioModePolicy.attributeChange(m, 100_000, ownActive = false, chainStart = 10_000, ownEndedAt = 20_000, mediaPlaying = false))
        // تماس سلولی/زنگ همیشه
        assertTrue(AudioModePolicy.isCall(AudioModePolicy.IN_CALL, ownAttributed = true, voiceCallAudio = false))
        assertTrue(AudioModePolicy.isCall(AudioModePolicy.RINGTONE, ownAttributed = true, voiceCallAudio = false))
        assertFalse(AudioModePolicy.isCall(0, ownAttributed = false, voiceCallAudio = false))
        assertFalse(AudioModePolicy.attributeChange(AudioModePolicy.IN_CALL, 10_100, true, 10_000, 0, true))
    }

    @Test fun playbackUsageClassification() {
        assertTrue(PlaybackUsage.voiceCall(listOf(PlaybackUsage.MEDIA, PlaybackUsage.VOICE_COMMUNICATION)))
        assertTrue(PlaybackUsage.voiceCall(listOf(PlaybackUsage.VOICE_COMMUNICATION_SIGNALLING)))
        assertFalse(PlaybackUsage.voiceCall(listOf(PlaybackUsage.MEDIA, PlaybackUsage.GAME)))
        assertTrue(PlaybackUsage.media(listOf(PlaybackUsage.MEDIA)))
        assertFalse(PlaybackUsage.media(listOf(16 /* USAGE_ASSISTANT */)))
        assertFalse(PlaybackUsage.voiceCall(emptyList()))
    }

    // ───── میکروفون
    @Test fun micSources() {
        MicPolicy.resetMemory()
        // پخش‌کننده‌ی ولورا مکث است/اپ دیگری شنیده نمی‌شود: صدای خطی و تمیز برای رونویسی
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.forTurn(otherAudible = false).first())
        assertEquals(listOf(MicPolicy.VOICE_RECOGNITION, MicPolicy.MIC, MicPolicy.VOICE_COMMUNICATION), MicPolicy.forTurn(false))
        // اپ دیگری هنوز شنیده می‌شود: حذف پژواک گوشی اول
        assertEquals(MicPolicy.VOICE_COMMUNICATION, MicPolicy.forTurn(otherAudible = true).first())
        // ۲.۲۹.۳: بیدارباش VOICE_RECOGNITION اول؛ VOICE_COMMUNICATION فقط وقتی اپ دیگری شنیده می‌شود
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.wakeSources().first())
        assertEquals(MicPolicy.VOICE_COMMUNICATION, MicPolicy.wakeSources(otherAudible = true).first())
        // AEC خود ولورا روی پخش داخلی: منبع خطی
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.wakeSources(ownAec = true).first())
        assertTrue(MicPolicy.sources(true).contains(MicPolicy.MIC))
    }

    @Test fun deadSourceMovesToTheEnd() {
        MicPolicy.resetMemory()
        MicPolicy.markDead(MicPolicy.VOICE_RECOGNITION)
        assertEquals(listOf(MicPolicy.MIC, MicPolicy.VOICE_COMMUNICATION, MicPolicy.VOICE_RECOGNITION), MicPolicy.forTurn(false))
        MicPolicy.markWorking(MicPolicy.VOICE_RECOGNITION)
        assertEquals(MicPolicy.VOICE_RECOGNITION, MicPolicy.forTurn(false).first())
        MicPolicy.resetMemory()
    }

    // ───── نگه داشتن پخش هنگام گوش دادن (ListenHold)
    @Test fun ownPlayerIsPausedNotDucked() {
        val m = ListenHold()
        assertEquals(ListenHold.State.OWN_PAUSED, m.onListen(ownPlaying = true, ownHeld = false, otherPlaying = false,
            pauseOwn = { true }, pauseOther = { error("not other") }, duckOther = { error("never duck own player") }))
        // دوباره گوش دادن چیزی را دوباره درخواست نمی‌کند
        assertEquals(ListenHold.State.OWN_PAUSED, m.onListen(true, false, false, { error("again") }, { error("again") }, { error("again") }))
        assertEquals(ListenHold.State.OWN_PAUSED, m.onRelease())
        assertEquals(ListenHold.State.IDLE, m.state)
        assertEquals(ListenHold.State.IDLE, m.onRelease())
    }

    @Test fun ownPlayerAlreadyPausedByWakeLoop() {
        val m = ListenHold()
        assertEquals(ListenHold.State.OWN_PAUSED, m.onListen(false, ownHeld = true, otherPlaying = false, { error("x") }, { error("x") }, { error("x") }))
    }

    @Test fun otherAppsPausedThenDuckFallback() {
        val m = ListenHold()
        assertEquals(ListenHold.State.OTHER_PAUSED, m.onListen(false, false, true, { error("x") }, pauseOther = { true }, duckOther = { error("pause first") }))
        val n = ListenHold()
        assertEquals(ListenHold.State.OTHER_DUCKED, n.onListen(false, false, true, { error("x") }, { false }, { true }))
        assertEquals(ListenHold.State.IDLE, ListenHold().onListen(false, false, true, { error("x") }, { false }, { false }))
        assertEquals(ListenHold.State.IDLE, ListenHold().onListen(false, false, false, { error("x") }, { error("x") }, { error("x") }))
    }

    @Test fun commandOrder() {
        val m = ListenHold()
        assertEquals(ListenHold.Order.KEEP, m.beforeCommand(MediaCommands.Cmd.NEXT))
        m.onListen(false, false, true, { false }, { true }, { true })
        assertEquals(ListenHold.Order.RELEASE_FIRST, m.beforeCommand(MediaCommands.Cmd.NEXT))
        assertEquals(ListenHold.Order.RELEASE_FIRST, m.beforeCommand(MediaCommands.Cmd.PREVIOUS))
        assertEquals(ListenHold.Order.RELEASE_AFTER, m.beforeCommand(MediaCommands.Cmd.PAUSE))
        assertEquals(ListenHold.Order.KEEP, m.beforeCommand(MediaCommands.Cmd.VOLUME_UP))
        // پخش‌کننده‌ی خودمان: خود فرمان پخش را تعیین می‌کند، بعد آزاد کردن (بی‌آن‌که آهنگ قبلی لحظه‌ای ادامه پیدا کند)
        val o = ListenHold()
        o.onListen(true, false, false, { true }, { false }, { false })
        assertEquals(ListenHold.Order.RELEASE_AFTER, o.beforeCommand(MediaCommands.Cmd.NEXT))
        assertEquals(ListenHold.Order.RELEASE_AFTER, o.beforeCommand(MediaCommands.Cmd.PAUSE))
        assertEquals(ListenHold.Order.KEEP, o.beforeCommand(MediaCommands.Cmd.VOLUME_DOWN))
    }

    // ───── مسیر فرمان
    @Test fun routeGoesToWhoeverIsPlaying() {
        // اسپاتیفای پخش می‌کند و پخش‌کننده‌ی داخلی صف مکث‌شده دارد: «بعدی» باید به اسپاتیفای برسد
        assertEquals(MediaRoute.Target.OTHER, MediaRoute.target(localActive = true, localPlaying = false, otherPlaying = true, lastOwnerLocal = null))
        assertEquals(MediaRoute.Target.LOCAL, MediaRoute.target(true, true, false, false))
        // هر دو مکث‌اند (مثلاً ولورا موقتاً مکث کرده): صاحب پخش لحظه‌ی مکث
        assertEquals(MediaRoute.Target.OTHER, MediaRoute.target(true, false, false, lastOwnerLocal = false))
        assertEquals(MediaRoute.Target.LOCAL, MediaRoute.target(true, false, false, lastOwnerLocal = true))
        assertEquals(MediaRoute.Target.LOCAL, MediaRoute.target(true, false, false, null))
        assertEquals(MediaRoute.Target.OTHER, MediaRoute.target(false, false, false, true))
    }

    // ───── گوش دادن بعد از شروع پخش
    @Test fun followUpOverMusic() {
        assertTrue(FollowUpPolicy.accept("بعدی", playback = true, mediaCommand = true, songRequest = false, wakeSaid = false, snr = 1.0))
        assertTrue(FollowUpPolicy.accept("آهنگ ابی رو بذار", true, false, songRequest = true, wakeSaid = false, snr = 1.0))
        // متن آهنگ که رونویسی شده (صدای ضعیف نسبت به موزیک) اجرا نمی‌شود
        assertFalse(FollowUpPolicy.accept("دلم برات تنگ شده", true, false, false, wakeSaid = false, snr = 1.5))
        // گوینده‌ی نزدیک یا با اسم ولورا اجرا می‌شود
        assertTrue(FollowUpPolicy.accept("ساعت چنده", true, false, false, wakeSaid = false, snr = 6.0))
        assertTrue(FollowUpPolicy.accept("ساعت چنده", true, false, false, wakeSaid = true, snr = 1.0))
        // بدون پخش هر جمله‌ای
        assertTrue(FollowUpPolicy.accept("ساعت چنده", false, false, false, false, 0.0))
        assertFalse(FollowUpPolicy.accept("", false, false, false, false, 9.0))
    }

    // ───── فرمان‌های تازه‌ی پخش
    @Test fun newMediaPhrases() {
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("اینو عوض کن"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("یه آهنگ دیگه"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("یه آهنگ دیگه بذار"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("یکی دیگه"))
        assertEquals(MediaCommands.Cmd.NEXT, MediaCommands.parse("ولورا بعدی"))
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse("متوقفش کن"))
        assertEquals(MediaCommands.Cmd.PAUSE, MediaCommands.parse("آهنگو خاموش کن"))
        assertEquals(MediaCommands.Cmd.VOLUME_DOWN, MediaCommands.parse("صداشو بیار پایین"))
        assertEquals(MediaCommands.Cmd.VOLUME_UP, MediaCommands.parse("صدا رو ببر بالا"))
        assertEquals(MediaCommands.Cmd.VOLUME_UP, MediaCommands.parse("صداشو زیادترش کن"))
        // همچنان به مدل می‌روند
        assertNull(MediaCommands.parse("یه چیز دیگه بگو"))
        assertNull(MediaCommands.parse("قطع کن تماسو"))
        assertNull(MediaCommands.parse("پیام بعدی رو بخون"))
    }

    @Test fun songRequests() {
        assertEquals("شادمهر", MediaCommands.parseSong("آهنگ شادمهر رو پخش کن"))
        assertEquals("گوگوش", MediaCommands.parseSong("بذار آهنگ گوگوش"))
        assertEquals("ابی", MediaCommands.parseSong("یه آهنگ از ابی بذار"))
        assertEquals("سیاوش قمیشی", MediaCommands.parseSong("سیاوش قمیشی رو پلی کن"))
        assertNull(MediaCommands.parseSong("زنگ بذار برای ساعت هفت"))
        assertNull(MediaCommands.parseSong("ویدیو گربه رو پخش کن"))
        assertNull(MediaCommands.parseSong("پیام صوتی علی رو پخش کن"))
        assertNull(MediaCommands.parseSong("پخش کن"))
        assertNull(MediaCommands.parseSong("آهنگ بعدی رو بذار"))
        assertNull(MediaCommands.parseSong("به مامان زنگ بزن"))
        assertTrue(MediaCommands.shouldPlaySongLocally(true, -1, false))
        assertTrue(MediaCommands.shouldPlaySongLocally(false, 60_000, false))
        assertFalse(MediaCommands.shouldPlaySongLocally(false, -1, false))
        assertFalse(MediaCommands.shouldPlaySongLocally(true, 0, pendingQuestion = true))
    }

    // ───── بیدارباش روی پخش همیشه مسلح است
    @Test fun wakeArmedDuringPlayback() {
        val s = WakeArm.State(serviceRunning = true, alreadyListening = false, screenOn = true, listenScreenOff = false,
            inCall = false, callAware = true, sessionOrTask = false, assistantSpeaking = false, musicActive = true)
        assertEquals(WakeArm.Decision.LISTEN, WakeArm.decide(s))
        assertEquals(WakeArm.Decision.SKIP, WakeArm.decide(s.copy(inCall = true)))
        assertEquals(WakeArm.Decision.LISTEN, WakeArm.decide(s.copy(inCall = true, callAware = false)))
    }
}
