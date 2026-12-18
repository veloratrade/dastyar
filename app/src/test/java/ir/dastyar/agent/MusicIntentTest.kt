package ir.dastyar.agent

import ir.dastyar.agent.MusicIntent.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicIntentTest {
    @Test fun local() {
        listOf("آهنگ‌های گوشی رو پخش کن", "موزیک خود گوشی رو بذار", "برنامه موزیک گوشی رو باز کن", "فایل‌های صوتی رو پخش کن",
            "یه آهنگ از آهنگای خودم بذار", "play songs on my phone").forEach { assertEquals(it, Source.LOCAL, MusicIntent.classify(it)) }
    }
    @Test fun online() {
        listOf("از یوتیوب موزیک پخش کن", "با اسپاتیفای بذار", "آنلاین پخش کن", "موزیک خود گوشی رو از یوتیوب بذار").forEach { assertEquals(it, Source.ONLINE, MusicIntent.classify(it)) }
        assertEquals(Source.ONLINE, MusicIntent.classify("آهنگ دلتنگی", "Spotify"))
    }
    @Test fun auto() { assertEquals(Source.AUTO, MusicIntent.classify("آهنگ دلتنگی از ابی رو پخش کن")) }
    @Test fun localPlayerNames() {
        listOf("موزیک", "موسیقی", "برنامه موزیک گوشی", "موزیک خود گوشی", "music player", "پخش‌کننده").forEach { assertTrue(it, MusicIntent.isLocalPlayerName(it)) }
        listOf("یوتیوب موزیک", "اسپاتیفای", "تلگرام").forEach { assertFalse(it, MusicIntent.isLocalPlayerName(it)) }
    }
    @Test fun pickPlayer() {
        val inst = setOf("com.google.android.apps.youtube.music", "com.sec.android.app.music", "com.spotify.music")
        assertEquals("com.sec.android.app.music", MusicIntent.pickLocalPlayer(null, inst, listOf("com.google.android.apps.youtube.music", "com.sec.android.app.music")))
        assertEquals(null, MusicIntent.pickLocalPlayer(null, setOf("com.google.android.apps.youtube.music"), listOf("com.google.android.apps.youtube.music")))
        assertEquals("com.spotify.music", MusicIntent.pickLocalPlayer("com.spotify.music", inst, emptyList()))
        assertEquals("org.foo.player", MusicIntent.pickLocalPlayer(null, setOf("org.foo.player"), listOf("org.foo.player")))
    }
}
