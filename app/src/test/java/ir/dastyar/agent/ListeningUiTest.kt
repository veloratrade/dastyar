package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۶ (#8): نور لبه هنگام گوش دادن و کارت تأیید پایین صفحه. */
class ListeningUiTest {
    @Test fun edgeGlowOnlyWhileListeningAndFollowsVoice() {
        assertEquals(0f, EdgeGlow.target("idle", 1f), 0f)
        assertEquals(0f, EdgeGlow.target("speaking", 1f), 0f)
        assertTrue(EdgeGlow.target("listening", 0f) >= 0.5f)
        assertTrue(EdgeGlow.target("listening", 1f) > EdgeGlow.target("listening", 0.2f))
        assertTrue(EdgeGlow.target("listening", 5f) <= 1f)
    }

    @Test fun edgeGlowFadesInFasterThanOut() {
        val up = EdgeGlow.step(0f, 1f, 100)
        val down = 1f - EdgeGlow.step(1f, 0f, 100)
        assertTrue(up > down)
        assertEquals(1f, EdgeGlow.step(0f, 1f, 10_000), 1e-3f)
    }

    @Test fun threeButtonsConfirmEditCancel() {
        assertEquals(listOf("بفرست", "ویرایش", "لغو"), ConfirmSheet.buttons(SafetyGuard.Risk.SEND_MESSAGE))
        assertEquals(listOf("زنگ بزن", "ویرایش", "لغو"), ConfirmSheet.buttons(SafetyGuard.Risk.CALL))
    }

    @Test fun contactFromTitle() {
        assertEquals("سارا", ConfirmSheet.contactOf("فرستادن پیام به سارا در واتساپ"))
        assertEquals("مامان", ConfirmSheet.contactOf("تماس با شماره‌ی ذخیره‌شده برای مامان"))
        assertNull(ConfirmSheet.contactOf("پرداخت ۵۰ هزار تومان"))
        assertEquals("س", ConfirmSheet.initial("سارا"))
        assertEquals("", ConfirmSheet.initial(null))
    }

    @Test fun editPrefill() {
        assertEquals("به‌جاش اینو بفرست: «سلام»", ConfirmSheet.editPrefill(SafetyGuard.Risk.SEND_MESSAGE, "سلام", "به سارا بگو سلام"))
        assertEquals("به بابا زنگ بزن", ConfirmSheet.editPrefill(SafetyGuard.Risk.CALL, "", "به بابا زنگ بزن"))
        assertEquals("فایل.pdf", ConfirmSheet.editPrefill(SafetyGuard.Risk.SHARE_FILE, "فایل.pdf", ""))
    }
}
