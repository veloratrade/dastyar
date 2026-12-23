package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.32.25 §114: ScreenshotIntent ignores sentence punctuation */
class Policy23225Test {
    @Test fun screenshotPunctuation() {
        listOf(
            "از این صفحه اسکرین‌شات بگیر." to true,   // phone 2026-12-23 10:51:23 (cloud STT text, exact)
            "اسکرین‌شات بگیر!" to true,
            "یه اسکرین شات بگیر، لطفا" to true,
            "«اسکرین‌شات» بگیر؟" to true,
            "اسکرین شات بگیر" to true,
            "اسکرین رکورد بگیر." to false,           // bad word still blocks
            "اسکرین‌شات‌ها رو نشون بده." to false,
            "آهنگ بذار." to false,
        ).forEach { (t, want) -> assertEquals(t, want, ScreenshotIntent.matches(t)) }
    }

    @Test fun downloadSupportsOpen() {
        data class R(val transcript: String, val asked: String?, val task: String?, val agree: Boolean)
        listOf(
            R("خداحافظ از عرفان طهماسبی", "کدوم آهنگ رو می‌خوای دانلود کنی؟", "آهنگ دانلود کن", true),   // phone 2026-12-23 10:55:40
            R("آهنگ خداحافظ رو دانلود کن", null, null, true),
            R("دانلودش کن", null, null, true),
            R("خداحافظ از عرفان طهماسبی", null, null, false),          // no task, no question: still asks
            R("دانلود نکن", null, null, false),
        ).forEach {
            val v = ActionAgreement.decide(it.transcript, it.asked, "open_url", null, it.task)
            assertEquals(it.transcript, it.agree, v is ActionAgreement.Verdict.Agree)
        }
    }
}
