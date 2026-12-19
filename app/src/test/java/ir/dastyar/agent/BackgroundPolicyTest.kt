package ir.dastyar.agent

import ir.dastyar.agent.BackgroundPolicy.MusicRoute
import ir.dastyar.agent.BackgroundPolicy.Return
import org.junit.Assert.*
import org.junit.Test

/** 2.21: اجرای کارها در پس‌زمینه — ترتیب راه‌های پخش و برگشت به اپ قبلی. */
class BackgroundPolicyTest {
    private val own = "ir.dastyar.agent"
    private val tg = "org.telegram.messenger"
    private val launcher = "com.android.launcher3"
    private val launchers = setOf(launcher)

    @Test fun localMusicNeverOpensAnotherApp() {
        assertEquals(listOf(MusicRoute.IN_APP_PLAYER), BackgroundPolicy.musicRoutes(true, local = true, haveTracks = true, namedPlayer = false, hasBrowser = true))
        // کاربر اسم پخش‌کننده را آورده: اول MediaBrowser همان اپ، بعد Intent، بعد داخلی
        assertEquals(listOf(MusicRoute.MEDIA_BROWSER, MusicRoute.FOREGROUND_INTENT, MusicRoute.IN_APP_PLAYER),
            BackgroundPolicy.musicRoutes(true, local = true, haveTracks = true, namedPlayer = true, hasBrowser = true))
        // پس‌زمینه خاموش: رفتار قدیمی (اول اپ پخش‌کننده)
        assertEquals(MusicRoute.FOREGROUND_INTENT, BackgroundPolicy.musicRoutes(false, local = true, haveTracks = true, namedPlayer = false, hasBrowser = true).first())
    }

    @Test fun onlineMusicTriesBrowserFirst() {
        assertEquals(listOf(MusicRoute.MEDIA_BROWSER, MusicRoute.FOREGROUND_INTENT), BackgroundPolicy.musicRoutes(true, false, false, false, hasBrowser = true))
        assertEquals(listOf(MusicRoute.FOREGROUND_INTENT), BackgroundPolicy.musicRoutes(true, false, false, false, hasBrowser = false))
        assertEquals(listOf(MusicRoute.FOREGROUND_INTENT), BackgroundPolicy.musicRoutes(false, false, false, false, hasBrowser = true))
    }

    private fun ret(origin: String?, current: String?, tools: Set<String>, request: String = "یه آهنگ از شادمهر پخش کن",
                    success: Boolean = true, pending: Boolean = false, enabled: Boolean = true, call: Boolean = false, video: Boolean = false) =
        BackgroundPolicy.returnTo(enabled, origin, current, own, launchers, tools, request, success, pending, call, video)

    @Test fun returnsToTelegramAfterPlayerCameForward() {
        assertEquals(Return.RELAUNCH, ret(tg, "com.spotify.music", setOf("play_media")))
        assertEquals(Return.HOME, ret(launcher, "com.android.settings", setOf("open_app", "tap"), "وای‌فای رو خاموش کن"))
        assertEquals(Return.OWN_APP, ret(own, "com.android.settings", setOf("open_app", "tap"), "وای‌فای رو خاموش کن"))
    }

    @Test fun noReturnWhenNothingMovedOrDisabled() {
        assertEquals(Return.NONE, ret(tg, tg, setOf("send_message", "tap")))
        assertEquals(Return.NONE, ret(tg, "com.spotify.music", setOf("play_media"), enabled = false))
        assertEquals(Return.NONE, ret(null, "com.spotify.music", setOf("play_media")))
        assertEquals(Return.NONE, ret("com.android.systemui", "com.spotify.music", setOf("play_media")))
    }

    @Test fun noReturnWhenUserWantsToSeeTheResult() {
        assertEquals(Return.NONE, ret(tg, "com.instagram.android", setOf("open_app"), "اینستاگرام رو باز کن"))
        assertEquals(Return.NONE, ret(tg, "com.android.chrome", setOf("open_url"), "قیمت دلار رو سرچ کن"))
        assertEquals(Return.NONE, ret(tg, "com.android.dialer", setOf("place_call"), "به علی زنگ بزن"))
        assertEquals(Return.NONE, ret(tg, "com.google.android.youtube", setOf("play_media"), video = true))
        assertEquals(Return.NONE, ret(tg, launcher, setOf(BackgroundPolicy.toolKey("global_action", "home")), "برو صفحه‌ی اصلی"))
        assertEquals(Return.NONE, ret(tg, "com.spotify.music", setOf("play_media"), call = true))
    }

    @Test fun noReturnOnFailureOrOpenQuestion() {
        assertEquals(Return.NONE, ret(tg, "com.spotify.music", setOf("play_media"), success = false))
        assertEquals(Return.NONE, ret(tg, "com.spotify.music", setOf("play_media"), pending = true))
        // کاربر خودش اپ را عوض کرد (ولورا فقط حرف زد)
        assertEquals(Return.NONE, ret(tg, "com.whatsapp", setOf("remember")))
    }

    @Test fun toolKeyAndSeeIntent() {
        assertEquals("global_action_back", BackgroundPolicy.toolKey("global_action", "back"))
        assertEquals("tap", BackgroundPolicy.toolKey("tap", null))
        assertTrue(BackgroundPolicy.wantsToSee("تلگرامو باز کن"))
        assertTrue(BackgroundPolicy.wantsToSee("برو تو تنظیمات"))
        assertFalse(BackgroundPolicy.wantsToSee("یه آهنگ پخش کن"))
        assertFalse(BackgroundPolicy.wantsToSee("فردا ساعت هفت زنگ بذار"))
    }
}
