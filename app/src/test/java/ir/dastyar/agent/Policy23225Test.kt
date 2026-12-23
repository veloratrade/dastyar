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
}
