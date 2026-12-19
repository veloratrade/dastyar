package ir.dastyar.agent

import ir.dastyar.agent.BackgroundPolicy.MusicRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۹.۳: «آهنگ گوشی رو بذار» روی صفحه‌ی قفل (گزارش SM-A266B: جواب «نمی‌شه، گوشی قفله»). */
class LockedMusicTest {
    @Test fun lockedLocalSongUsesInAppPlayerEvenWithBackgroundTasksOff() {
        // «اجرای کارها در پس‌زمینه» خاموش: قبلاً FOREGROUND_INTENT (سامسونگ موزیک پشت keyguard) اول بود
        assertEquals(MusicRoute.FOREGROUND_INTENT, BackgroundPolicy.musicRoutes(false, local = true, haveTracks = true, namedPlayer = false, hasBrowser = true).first())
        assertEquals(listOf(MusicRoute.IN_APP_PLAYER), BackgroundPolicy.musicRoutes(false, local = true, haveTracks = true, namedPlayer = false, hasBrowser = true, locked = true))
        assertEquals(listOf(MusicRoute.IN_APP_PLAYER), BackgroundPolicy.musicRoutes(true, local = true, haveTracks = true, namedPlayer = false, hasBrowser = false, locked = true))
    }

    @Test fun lockedNamedPlayerPrefersBackgroundRoutesAndForegroundLastWithUnlock() {
        val r = BackgroundPolicy.musicRoutes(false, local = true, haveTracks = true, namedPlayer = true, hasBrowser = true, locked = true)
        assertEquals(listOf(MusicRoute.MEDIA_BROWSER, MusicRoute.IN_APP_PLAYER, MusicRoute.FOREGROUND_INTENT), r)
        assertTrue(BackgroundPolicy.needsUnlock(MusicRoute.FOREGROUND_INTENT, locked = true))
        assertFalse(BackgroundPolicy.needsUnlock(MusicRoute.IN_APP_PLAYER, locked = true))
        assertFalse(BackgroundPolicy.needsUnlock(MusicRoute.FOREGROUND_INTENT, locked = false))
        // بی فایل (اجازه نیست/چیزی نیست): فقط اپ، آن هم با باز کردن قفل
        assertEquals(listOf(MusicRoute.FOREGROUND_INTENT), BackgroundPolicy.musicRoutes(false, local = true, haveTracks = false, namedPlayer = false, hasBrowser = false, locked = true))
        // آنلاین روی قفل: MediaBrowser حتی با پس‌زمینه‌ی خاموش
        assertEquals(listOf(MusicRoute.MEDIA_BROWSER, MusicRoute.FOREGROUND_INTENT), BackgroundPolicy.musicRoutes(false, local = false, haveTracks = false, namedPlayer = false, hasBrowser = true, locked = true))
    }

    @Test fun permissionPromptNeverShownBehindKeyguard() {
        assertEquals(LockedMusic.Perm.HAVE, LockedMusic.permission(has = true, locked = true))
        assertEquals(LockedMusic.Perm.UNLOCK_THEN_PROMPT, LockedMusic.permission(has = false, locked = true))
        assertEquals(LockedMusic.Perm.PROMPT, LockedMusic.permission(has = false, locked = false))
    }

    @Test fun failureTextDoesNotSendTheModelToScreenToolsOrBlameTheLock() {
        val locked = LockedMusic.notPlayingText("پخش‌کننده‌ی داخلی ولورا پخش را شروع نکرد.", locked = true)
        assertTrue(locked.startsWith("NOT_PLAYING:"))
        assertFalse("must not say tap on screen while locked", locked.contains("تپش کن"))
        assertTrue(locked.contains("به قفل نسبت نده"))
        assertFalse(locked.startsWith(LockTier.LOCKED_PREFIX))
        assertTrue(LockedMusic.notPlayingText("x", locked = false).contains("تپش کن"))
        assertFalse(LockedMusic.PERM_NEEDS_UNLOCK.startsWith(LockTier.LOCKED_PREFIX))
        assertTrue(LockedMusic.foregroundNeedsUnlock("Samsung Music").contains("Samsung Music"))
    }

    @Test fun lockTierTreatsAllAudioKindsAsOpen() {
        val v = SpeakerVerify.Verdict.UNSURE
        for (k in listOf("", "music", "audio", "song", "Music", " music ", "podcast", "آهنگ"))
            assertEquals("kind=«$k»", LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("play_media", kind = k), true, v))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("play_media", kind = "video"), true, v))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("media_control"), true, v))
        // مدل‌یادداشت قفل: آهنگ پشت قفل کار می‌کند و NOT_PLAYING را به قفل نسبت ندهد
        assertTrue(LockTier.modelHint(false).contains("play_media پشت قفل هم کار می‌کند"))
        // ۲.۲۹.۴: گزارش SM-A266B — «قفل سخت» روشن بود و آهنگ رد شد؛ حالا با قفل سخت هم آزاد است
        for (k in listOf("music", "audio", ""))
            assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("play_media", kind = k), true, v, strict = true, media = LockTier.isMedia("play_media", k)))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("media_control", action = "pause"), true, v, strict = true, media = LockTier.isMedia("media_control", action = "pause")))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("play_media", kind = "video"), true, v, strict = true, media = LockTier.isMedia("play_media", "video")))
    }
}
