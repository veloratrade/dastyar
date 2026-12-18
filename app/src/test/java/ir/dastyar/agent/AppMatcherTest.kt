package ir.dastyar.agent

import ir.dastyar.agent.AppMatcher.App
import ir.dastyar.agent.AppMatcher.Result
import ir.dastyar.agent.AppMatcher.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppMatcherTest {
    private val apps = listOf(
        App("org.telegram.messenger", listOf("Telegram", "تلگرام")),
        App("org.thunderdog.challegram", listOf("Telegram X")),
        App("com.whatsapp", listOf("WhatsApp", "واتساپ")),
        App("com.google.android.apps.youtube.music", listOf("YT Music", "YouTube Music")),
        App("com.google.android.youtube", listOf("YouTube", "یوتیوب")),
        App("com.sec.android.app.music", listOf("Samsung Music", "Music", "موسیقی")),
        App("com.google.android.apps.messaging", listOf("Messages", "پیام‌ها")),
        App("com.samsung.android.messaging", listOf("Messages", "پیام‌ها")),
        App("com.openai.chatgpt", listOf("ChatGPT")),
        App("ir.nasim", listOf("Bale", "بله")),
        App("org.rajman.neshan.traffic", listOf("Neshan", "نشان")),
        App("ir.balad", listOf("Balad", "بلد")),
        App("com.sec.android.app.camera", listOf("Camera", "دوربین"))
    )
    private val roles = mapOf(
        "music" to Role(null, listOf("com.sec.android.app.music")),
        "sms" to Role("com.google.android.apps.messaging", listOf("com.google.android.apps.messaging", "com.samsung.android.messaging")),
        "maps" to Role(null, listOf("org.rajman.neshan.traffic", "ir.balad")),
        "camera" to Role("com.sec.android.app.camera", listOf("com.sec.android.app.camera"))
    )
    private fun found(q: String, r: Map<String, Role> = roles, rem: Map<String, String> = emptyMap()) =
        (AppMatcher.match(q, apps, r, rem) as? Result.Found)?.pkg

    @Test fun persianNames() {
        assertEquals("org.telegram.messenger", found("تلگرام"))
        assertEquals("org.telegram.messenger", found("Telegram"))
        assertEquals("org.telegram.messenger", found("برنامه‌ی تلگرام"))
        assertEquals("org.telegram.messenger", found("تلگرامو"))
        assertEquals("com.whatsapp", found("واتس‌اپ"))
        assertEquals("com.google.android.youtube", found("یوتیوب"))
        assertEquals("com.google.android.apps.youtube.music", found("یوتیوب موزیک"))
        assertEquals("com.openai.chatgpt", found("چت جی پی تی"))
        assertEquals("ir.nasim", found("بله"))
        assertEquals("org.telegram.messenger", found("تلگرم"))
    }
    @Test fun rolesAndDefaults() {
        assertEquals("com.sec.android.app.music", found("موزیک"))
        assertEquals("com.sec.android.app.music", found("برنامه موزیک گوشی"))
        assertEquals("com.google.android.apps.messaging", found("پیام‌ها"))
        assertEquals("com.sec.android.app.camera", found("دوربین"))
    }
    @Test fun ambiguousAsks() {
        val noDefault = roles + ("sms" to Role(null, listOf("com.google.android.apps.messaging", "com.samsung.android.messaging")))
        assertTrue(AppMatcher.match("پیام‌ها", apps, noDefault) is Result.Ambiguous)
        assertTrue(AppMatcher.match("نقشه", apps, roles) is Result.Ambiguous)
    }
    @Test fun notFound() { assertTrue(AppMatcher.match("xyzabc", apps, roles) is Result.NotFound) }
    @Test fun remembered() { assertEquals("ir.balad", found("نقشه", rem = mapOf(AppMatcher.norm("نقشه") to "ir.balad"))) }
}
