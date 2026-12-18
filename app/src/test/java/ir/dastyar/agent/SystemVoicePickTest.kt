package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemVoicePickTest {
    private fun v(n: String, lang: String = "fa", net: Boolean = false, q: Int = 300, notInstalled: Boolean = false) = SystemVoicePick.V(n, lang, net, q, emptySet(), notInstalled)

    /** صدای شبکه‌ای گوگل بسته به اینترنت با نسخه‌ی آفلاینش عوض می‌شد؛ هرگز انتخاب نمی‌شود. */
    @Test fun neverNetworkVoice() {
        val r = SystemVoicePick.choose(listOf(v("fa-ir-x-net-network", net = true, q = 500), v("fa-ir-x-local", q = 300)), "fa", true)
        assertEquals("fa-ir-x-local", r?.name)
    }

    @Test fun prefersGenderTag() {
        val vs = listOf(v("fa-IR-language", q = 400), v("fa-ir-x-f1-local"), v("fa-ir-x-m1-local"))
        assertEquals("fa-ir-x-f1-local", SystemVoicePick.choose(vs, "fa", true)?.name)
        assertEquals("fa-ir-x-m1-local", SystemVoicePick.choose(vs, "fa", false)?.name)
    }

    @Test fun deterministicRegardlessOfOrder() {
        val vs = listOf(v("b"), v("a"), v("c", q = 200))
        assertEquals("a", SystemVoicePick.choose(vs, "fa", true)?.name)
        assertEquals("a", SystemVoicePick.choose(vs.reversed(), "fa", true)?.name)
    }

    @Test fun noPersianOrOnlyUninstalled() {
        assertNull(SystemVoicePick.choose(listOf(v("en-us", lang = "en")), "fa", true))
        assertNull(SystemVoicePick.choose(listOf(v("fa-x", notInstalled = true)), "fa", true))
    }
}
