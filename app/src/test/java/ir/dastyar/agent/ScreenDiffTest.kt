package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenDiffTest {
    private fun it(l: String, checked: Boolean = false, editable: Boolean = false, text: String = "") = ScreenSnap.Item("View", l, checked, editable, text)
    @Test fun packageChanged() {
        val r = ScreenDiff.summarize(ScreenSnap("a", listOf(it("x"))), ScreenSnap("b", listOf(it("x"))))
        assertTrue(r.contains("a ← b"))
    }
    @Test fun newElement() { assertTrue(ScreenDiff.summarize(ScreenSnap("a", listOf(it("x"))), ScreenSnap("a", listOf(it("x"), it("ذخیره شد")))).contains("ذخیره شد")) }
    @Test fun checkedChanged() { assertTrue(ScreenDiff.summarize(ScreenSnap("a", listOf(it("حالت تاریک"))), ScreenSnap("a", listOf(it("حالت تاریک", checked = true)))).contains("روشن")) }
    @Test fun fieldChanged() { assertTrue(ScreenDiff.summarize(ScreenSnap("a", listOf(it("f", editable = true))), ScreenSnap("a", listOf(it("f", editable = true, text = "سلام")))).contains("فیلد")) }
    @Test fun noChange() {
        val s = ScreenSnap("a", listOf(it("x")))
        assertEquals("هیچ تغییری روی صفحه دیده نشد.", ScreenDiff.summarize(s, s))
        assertEquals(s.fingerprint(), ScreenSnap("a", listOf(it("x"))).fingerprint())
    }
}
