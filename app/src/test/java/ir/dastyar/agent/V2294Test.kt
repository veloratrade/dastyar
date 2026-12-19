package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ۲.۲۹.۴/۲.۳۰: قفل سخت + آهنگ، آیکون دوم لانچر. */
class V2294Test {
    private val v = SpeakerVerify.Verdict.UNSURE

    private fun strictGate(tool: String, kind: String = "", action: String = "", who: String = "") =
        LockTier.gate(LockTier.classify(tool, who, kind, action), restricted = true, speaker = SpeakerVerify.Verdict.VERIFIED, strict = true,
            media = LockTier.isMedia(tool, kind, action))

    @Test fun strictLockStillAllowsMusicAndMediaControls() {
        for (k in listOf("", "music", "audio", "song", "آهنگ", "podcast"))
            assertEquals("play_media kind=$k", LockTier.Gate.ALLOW, strictGate("play_media", kind = k))
        for (a in listOf("play", "pause", "toggle", "next", "previous", "stop", "volume_up", "volume_down", "mute", "unmute", "status"))
            assertEquals("media_control $a", LockTier.Gate.ALLOW, strictGate("media_control", action = a))
    }

    @Test fun strictLockBlocksEverythingElse() {
        assertEquals(LockTier.Gate.NEED_UNLOCK, strictGate("play_media", kind = "video"))
        for (t in listOf("say", "set_alarm", "flashlight", "send_message", "tap", "open_app", "read_page", "remember", "camera"))
            assertEquals(t, LockTier.Gate.NEED_UNLOCK, strictGate(t))
        assertEquals(LockTier.Gate.NEED_UNLOCK, strictGate("place_call", who = "مامان"))
        assertEquals(LockTier.Gate.NEED_UNLOCK, strictGate("global_action", action = "lock_screen"))
        // media=true فقط برای ابزارهای پخش معنا دارد (ابزار دیگری با برچسب اشتباه آزاد نمی‌شود)
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.Tier.UNLOCK, true, v, strict = true, media = true))
        assertFalse(LockTier.isMedia("open_app", kind = "music"))
        assertFalse(LockTier.isMedia("media_control", action = "open_youtube"))
    }

    @Test fun nonStrictUnchanged() {
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("set_alarm"), true, v))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("play_media", kind = "music"), true, v, strict = false, media = true))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.Tier.UNLOCK, restricted = false, speaker = v, strict = true))
    }

    @Test fun strictHintTellsTheModelMusicWorks() {
        val h = LockTier.modelHint(true)
        assertTrue(h.contains("play_media")); assertTrue(h.contains("media_control"))
        assertTrue(h.contains("به قفل نسبت نده"))
        assertTrue(h.contains("هر ابزار دیگری اول باز کردن قفل"))
    }

    private fun manifest(): String {
        val root = File(System.getProperty("user.dir")!!).let { if (it.name == "app") it else it.resolve("app") }
        return root.resolve("src/main/AndroidManifest.xml").readText()
    }

    /** فقط یک آیکون در لانچر (MainActivity)؛ VoiceLaunchActivity فقط ASSIST / VOICE_COMMAND */
    @Test fun onlyOneLauncherIcon() {
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(org.xml.sax.InputSource(java.io.StringReader(manifest())))
        val ns = "http://schemas.android.com/apk/res/android"
        val acts = (listOf("activity", "activity-alias")).flatMap { tag -> doc.getElementsByTagName(tag).let { l -> (0 until l.length).map { l.item(it) as org.w3c.dom.Element } } }
        fun values(e: org.w3c.dom.Element, tag: String) = e.getElementsByTagName(tag).let { l -> (0 until l.length).map { (l.item(it) as org.w3c.dom.Element).getAttributeNS(ns, "name") } }
        val launchers = acts.filter { "android.intent.category.LAUNCHER" in values(it, "category") }
        assertEquals(1, launchers.size)
        assertEquals(".MainActivity", launchers.single().getAttributeNS(ns, "name"))
        val voice = acts.single { it.getAttributeNS(ns, "name") == ".VoiceLaunchActivity" }
        val actions = values(voice, "action")
        assertTrue(actions.contains("android.intent.action.ASSIST"))
        assertTrue(actions.contains("android.intent.action.VOICE_COMMAND"))
        assertFalse(actions.contains("android.intent.action.MAIN"))
    }
}
