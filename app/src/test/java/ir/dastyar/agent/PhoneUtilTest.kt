package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUtilTest {
    @Test fun numbers() {
        assertEquals("989121234567", PhoneUtil.international("۰۹۱۲ ۱۲۳ ۴۵۶۷"))
        assertEquals("989121234567", PhoneUtil.international("+98 912 123 4567"))
        assertTrue(PhoneUtil.sameNumber("09121234567", "+989121234567"))
        assertTrue(PhoneUtil.looksLikeNumber("0912-123-4567"))
        assertEquals(false, PhoneUtil.looksLikeNumber("علی"))
    }
    @Test fun names() { assertEquals(PhoneUtil.normName("علي رضايي"), PhoneUtil.normName("علی  رضایی")) }
}
