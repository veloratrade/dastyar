package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** تست‌های بازگشتی امنیت: تشخیص اقدام‌های حساس، تأیید و پوشاندن داده‌ی حساس. */
class SecurityRegressionTest {
    private fun d(t: String, p: String = "com.shop.app") = SafetyGuard.detect(t, p)

    // ردیف فهرست نباید بررسی خطرِ دکمه‌های برچسب‌بلند را دور بزند
    @Test fun longPayButtonIsNotListRow() =
        assertFalse(SafetyGuard.isListRow("Pay 1,250,000 Rial now with your saved card", "View", "android.view.View", null))
    @Test fun longSendButtonIsNotListRow() =
        assertFalse(SafetyGuard.isListRow("ارسال پیام به علی رضایی و همه‌ی اعضای گروه خانواده", "View", "android.view.View", null))
    @Test fun longDeleteButtonIsNotListRow() =
        assertFalse(SafetyGuard.isListRow("Delete all 245 photos from this album permanently", "View", "android.view.View", null))
    @Test fun chatRowMentioningSendStaysRow() =
        assertTrue(SafetyGuard.isListRow("علی رضایی: فایل رو برات ارسال کردم، ببین درسته؟", "View", "android.view.ViewGroup", "org.telegram:id/dialog_cell"))

    // Enter/ارسال در type_text در هر اپی تأیید می‌خواهد
    @Test fun submitInAnyApp() {
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.facebook.orca", null, null, ""))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.tencent.mm", null, null, ""))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.unknown.chat", "com.unknown.chat:id/input", "Message", ""))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.submitRisk("com.whatsapp", null, null, ""))
    }
    @Test fun submitInSearchFieldIsSafe() {
        assertEquals(Risk.NONE, SafetyGuard.submitRisk("com.android.chrome", "com.android.chrome:id/url_bar", "Search or type URL", ""))
        assertEquals(Risk.NONE, SafetyGuard.submitRisk("ir.divar", "ir.divar:id/search_input", null, ""))
        assertEquals(Risk.NONE, SafetyGuard.submitRisk("com.example", null, "جست‌وجو", ""))
        assertEquals(Risk.NONE, SafetyGuard.submitRisk("com.example", null, null, "راهنما: جستجو در برنامه"))
    }
    @Test fun moreMessengersKnown() {
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.detect("", "com.facebook.orca", SafetyGuard.isMessagingApp("com.facebook.orca")))
        assertEquals(Risk.SEND_MESSAGE, SafetyGuard.detect("", "com.tencent.mm", SafetyGuard.isMessagingApp("com.tencent.mm")))
    }

    // برچسب‌های رایج پرداخت و یکسان‌سازی متن
    @Test fun paymentLabels() {
        assertEquals(Risk.PAYMENT, d("Payment"))
        assertEquals(Risk.PAYMENT, d("Proceed to payment"))
        assertEquals(Risk.PAYMENT, d("Place your order", "com.amazon.mShop.android.shopping"))
        assertEquals(Risk.PAYMENT, d("تایید و انتقال", "ir.bank.mobile"))
        assertEquals(Risk.PAYMENT, d("واریز"))
    }
    @Test fun normalisedVariants() {
        assertEquals(Risk.PAYMENT, d("خریـد", "ir.shop"))
        assertEquals(Risk.PAYMENT, d("خريد", "ir.shop"))
        assertEquals(Risk.PAYMENT, d("ثبت‌سفارش", "ir.shop"))
        assertEquals(Risk.PAYMENT, d("پرداخت\u200f", "ir.shop"))
        assertEquals(Risk.PAYMENT, d("پرداخـــت", "ir.shop"))
        assertEquals(Risk.DELETE, d("حذفـ", "ir.shop"))
        assertEquals(Risk.PAYMENT, d("پَرداخت", "ir.shop"))
    }

    // «بله؟» پرسشی تأیید نیست
    @Test fun questionYesIsNotYes() {
        assertNotEquals("yes", VoiceText.yesNoVerdict("بله؟"))
        assertNotEquals("yes", VoiceText.yesNoVerdict("آره؟"))
        assertNotEquals("yes", VoiceText.yesNoVerdict("yes?"))
        assertEquals("yes", VoiceText.yesNoVerdict("بله"))
        assertEquals("yes", VoiceText.yesNoVerdict("آره بفرست"))
        assertEquals("no", VoiceText.yesNoVerdict("نه؟"))
    }

    // ماسک با مرز واژه و کارت با هر فاصله
    @Test fun maskWordBoundary() {
        assertTrue(TextMask.maskSensitive("تایید پرداخت 250000 تومان").contains("250000"))
        assertTrue(TextMask.maskSensitive("Shopping total 125000").contains("125000"))
        assertTrue(TextMask.maskSensitive("Barcode scanner 2026").contains("2026"))
        assertFalse(TextMask.maskSensitive("کد تایید شما: ۴۵۸۲۱۹").contains("۴۵۸۲۱۹"))
        assertFalse(TextMask.maskSensitive("483920 is your verification code").contains("483920"))
        assertFalse(TextMask.maskSensitive("Your OTP: 7781").contains("7781"))
    }
    @Test fun cardAnySeparators() {
        assertFalse(TextMask.maskSensitive("6037  9975  1234  5678").contains("1234"))
        assertFalse(TextMask.maskSensitive("6037 - 9975 - 1234 - 5678").contains("1234"))
        assertFalse(TextMask.maskSensitive("6037\t9975\u00a01234 5678").contains("1234"))
        assertTrue(TextMask.maskSensitive("6037  9975  1234  5678").endsWith("5678"))
    }
    @Test fun maskLongInputIsFast() { TextMask.maskSensitive("1 ".repeat(100000)); TextMask.maskSensitive("1".repeat(200000)) }
}
