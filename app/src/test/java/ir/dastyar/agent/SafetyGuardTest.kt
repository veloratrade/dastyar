package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyGuardTest {
    private fun d(t: String, p: String = "com.example") = SafetyGuard.detect(t, p)

    @Test fun table() {
        assertEquals(Risk.SEND_MESSAGE, d("ارسال", "org.telegram.messenger"))
        assertEquals(Risk.PAYMENT, d("Pay now"))
        assertEquals(Risk.PAYMENT, d("پرداخت"))
        assertEquals(Risk.INSTALL, d("Install", "com.android.vending"))
        assertEquals(Risk.DELETE, d("حذف", "com.sec.android.gallery3d"))
        assertEquals(Risk.DELETE, d("Reset"))
        assertEquals(Risk.SEND_MESSAGE, d("Repost"))
        // «Subscribe» (دنبال کردن کانال) پرداخت نیست؛ اشتراک پولی با «خرید اشتراک»/«Subscribe now» گرفته می‌شود
        assertEquals(Risk.NONE, d("Subscribe"))
        assertEquals(Risk.PAYMENT, d("Subscribe now"))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.detect("", "org.telegram.messenger", true))
        assertEquals(Risk.INSTALL, d("", "com.google.android.packageinstaller"))
        assertEquals(Risk.SEND_MESSAGE, d("Send feedback", "com.android.settings"))
    }
    @Test fun shareIsNotPayment() {
        assertEquals(Risk.SHARE_FILE, d("اشتراک‌گذاری"))
        assertEquals(Risk.SHARE_FILE, d("Share"))
        assertEquals(Risk.PAYMENT, d("خرید اشتراک"))
    }
    @Test fun call() {
        assertEquals(Risk.CALL, d("تماس", "com.samsung.android.dialer"))
        assertEquals(Risk.CALL, d("Call", "com.google.android.dialer"))
        assertEquals(Risk.CALL, d("com.google.android.dialer:id/call_button", "com.google.android.dialer"))
        assertEquals(Risk.CALL, d("تماس صوتی", "org.telegram.messenger"))
        assertEquals(Risk.NONE, d("Call log", "com.google.android.dialer"))
        assertEquals(Risk.NONE, d("تماس‌ها", "com.google.android.dialer"))
    }
    @Test fun securitySettings() {
        assertEquals(Risk.SETTINGS_SECURITY, d("Screen lock", "com.android.settings"))
        assertEquals(Risk.SETTINGS_SECURITY, d("Allow", "com.google.android.permissioncontroller"))
        assertEquals(Risk.SETTINGS_SECURITY, d("گزینه‌های برنامه‌نویس", "com.android.settings"))
        assertEquals(Risk.NONE, d("Allow", "com.example.notes"))
    }
    @Test fun modelRisk() {
        assertEquals(Risk.CALL, SafetyGuard.parseModelRisk("call"))
        assertEquals(Risk.SHARE_FILE, SafetyGuard.parseModelRisk("share"))
        assertEquals(Risk.SETTINGS_SECURITY, SafetyGuard.parseModelRisk("security_settings"))
    }
    @Test fun listRowException() {
        val longText = "علی رضایی: سلام، فردا ساعت ده بیا دفتر لطفاً، کار مهمی دارم"
        assertTrue(SafetyGuard.isListRow(longText, "View", "android.view.ViewGroup", "org.telegram:id/dialog_cell"))
        assertFalse(SafetyGuard.isListRow(longText, "Button", "android.widget.Button", null))
        assertFalse(SafetyGuard.isListRow(longText, "View", "android.view.ViewGroup", "com.app:id/send_container"))
        assertFalse(SafetyGuard.isListRow("ارسال", "View", null, null))
    }
}
