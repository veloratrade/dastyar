package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMaskTest {
    @Test fun card() { assertEquals("••••7890", TextMask.maskSensitive("6037-9912-3456-7890")) }
    @Test fun persianCard() { val r = TextMask.maskSensitive("۶۰۳۷۹۹۱۲۳۴۵۶۷۸۹۰"); assertTrue(r.startsWith("••••")); assertFalse(r.contains("۶۰۳۷")) }
    @Test fun iban() { val r = TextMask.maskSensitive("IR120170000000123456789012"); assertTrue(r.startsWith("IR••••")) }
    @Test fun otp() { assertFalse(TextMask.maskSensitive("کد تایید شما 48213 است").contains("48213")) }
    @Test fun normalNumberKept() { assertEquals("ساعت 1400 جلسه داریم", TextMask.maskSensitive("ساعت 1400 جلسه داریم")) }
}
