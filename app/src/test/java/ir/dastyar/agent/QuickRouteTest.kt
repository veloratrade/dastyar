package ir.dastyar.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickRouteTest {
    private val quick = listOf("سلام", "ساعت چنده؟", "پایتخت فرانسه کجاست", "به مامان زنگ بزن", "آهنگ بعدی", "آلارم ساعت ۷ بذار",
        "خوبی؟", "صداشو زیاد کن", "چراغ قوه رو روشن کن", "تایمر ده دقیقه بذار", "یه آهنگ از شادمهر پخش کن", "به علی پیامک بده دارم میام",
        "زنگ بزن به رستوران و بپرس امشب جا دارن", "مرسی", "اسکرین شات بگیر", "معنی serendipity چیه")
    private val task = listOf("تو اینستاگرام پست آخر علی رو لایک کن", "تو دیوار یه پراید زیر ۳۰۰ پیدا کن", "این چیه روی صفحه",
        "به علی تو تلگرام پیام بده فردا میام", "اینو بخون", "وای فای رو خاموش کن", "آخرین pdf رو بفرست برای چت جی پی تی",
        "تلگرام رو باز کن و به سارا بگو سلام", "تو دیجی کالا یه هدفون ارزون بخر", "ادامه بده")

    @Test fun classify_quick() = quick.forEach { assertEquals(it, RequestRoute.Mode.QUICK, RequestRoute.classify(it)) }
    @Test fun classify_task() = task.forEach { assertEquals(it, RequestRoute.Mode.TASK, RequestRoute.classify(it)) }

    @Test fun aboutScreen() {
        assertTrue(RequestRoute.aboutScreen("این چیه روی صفحه"))
        assertTrue(RequestRoute.aboutScreen("اینو بخون"))
        assertFalse(RequestRoute.aboutScreen("تو دیوار یه پراید زیر ۳۰۰ پیدا کن"))
        assertFalse(RequestRoute.aboutScreen("به مامان زنگ بزن"))
    }

    @Test fun localFacts_kind() {
        assertEquals(LocalFacts.Kind.TIME, LocalFacts.kind("ساعت چنده؟"))
        assertEquals(LocalFacts.Kind.TIME, LocalFacts.kind("الان ساعت چنده"))
        assertEquals(LocalFacts.Kind.DATE, LocalFacts.kind("امروز چندمه؟"))
        assertEquals(LocalFacts.Kind.BATTERY, LocalFacts.kind("باتری چند درصده"))
        assertEquals(LocalFacts.Kind.BATTERY, LocalFacts.kind("شارژ گوشیم چقدره"))
        assertNull(LocalFacts.kind("آلارم ساعت ۷ بذار"))
        assertNull(LocalFacts.kind("ساعت ۷ بیدارم کن"))
        assertNull(LocalFacts.kind("سلام"))
        assertNull(LocalFacts.kind("شارژر کجاست"))
    }

    @Test fun localFacts_text() {
        assertEquals("ساعت ۱۲ و ۳۵ دقیقه‌ست.", LocalFacts.time(0, 35).first)
        assertEquals("ساعت ۳ و ۵ دقیقه‌ست.", LocalFacts.time(15, 5).first)
        assertEquals("ساعت ۷ تمومه.", LocalFacts.time(7, 0).first)
        assertTrue(LocalFacts.time(12, 35).second.contains("دَوازدَه") || LocalFacts.time(12, 35).second.contains("دوازده"))
        assertEquals("سی و پنج", LocalFacts.words(35))
        assertEquals("باتری ۸۵ درصده.", LocalFacts.battery(85, false).first)
        assertTrue(LocalFacts.battery(40, true).first.contains("شارژ"))
    }

    @Test fun jalali() {
        assertEquals(Triple(1405, 9, 28), Jalali.fromGregorian(2026, 12, 19))
        assertEquals(Triple(1403, 1, 1), Jalali.fromGregorian(2024, 3, 20))
        assertEquals(Triple(1404, 12, 29), Jalali.fromGregorian(2026, 3, 20))
        assertEquals("امروز شنبه ۲۸ آذر ۱۴۰۵ـه.", LocalFacts.date(2026, 12, 19, 7).first)
    }

    @Test fun digits() {
        assertEquals("300", FaDigits.toLatin("۳۰۰"))
        assertEquals("۱۲", FaDigits.toFa(12))
    }

    private fun cfg(model: String, want: ThinkingPolicy.Want) = ThinkingPolicy.chain(model, want)

    @Test fun thinking_gemini25UsesBudget() {
        assertEquals(0, cfg("gemini-2.5-flash-lite", ThinkingPolicy.Want.MINIMAL).first().getInt("thinkingBudget"))
        assertEquals(0, cfg("gemini-2.5-flash", ThinkingPolicy.Want.MINIMAL).first().getInt("thinkingBudget"))
        assertEquals(128, cfg("gemini-2.5-pro", ThinkingPolicy.Want.MINIMAL).first().getInt("thinkingBudget"))
        assertFalse(cfg("gemini-2.5-flash", ThinkingPolicy.Want.LOW).any { it.has("thinkingLevel") })
        assertTrue(cfg("gemini-2.5-flash", ThinkingPolicy.Want.LOW).first().getInt("thinkingBudget") in 1..2048)
    }

    @Test fun thinking_gemini3UsesLevelWithLowFallback() {
        for (m in listOf("gemini-3.1-flash-lite", "gemini-3.8-flash", "gemini-4-hydrogen", "gemini-flash-lite-latest")) {
            val c = cfg(m, ThinkingPolicy.Want.MINIMAL)
            assertEquals(m, "minimal", c[0].getString("thinkingLevel"))
            assertEquals(m, "low", c[1].getString("thinkingLevel"))
            assertEquals(m, "low", cfg(m, ThinkingPolicy.Want.LOW)[0].getString("thinkingLevel"))
        }
    }

    @Test fun thinking_neverEmptyAndTaskIsLow() {
        for (m in listOf("gemini-2.5-flash", "gemini-3.8-flash")) for (w in ThinkingPolicy.Want.values()) {
            val c = cfg(m, w)
            assertTrue(c.isNotEmpty())
            c.forEach { assertTrue(it.has("thinkingLevel") || it.has("thinkingBudget")) }
        }
        assertEquals(ThinkingPolicy.Want.LOW, ThinkingPolicy.taskWant("off"))
        assertEquals(ThinkingPolicy.Want.LOW, ThinkingPolicy.taskWant("low"))
        assertEquals(ThinkingPolicy.Want.HIGH, ThinkingPolicy.taskWant("high"))
        assertTrue(ThinkingPolicy.isThinkingError(400, "Invalid thinking level"))
        assertFalse(ThinkingPolicy.isThinkingError(400, "API key not valid"))
        assertTrue(ThinkingPolicy.cacheKey("gemini-3.8-flash", ThinkingPolicy.Want.MINIMAL) != ThinkingPolicy.cacheKey("gemini-3.8-flash", ThinkingPolicy.Want.LOW))
    }

    @Test fun quickModel() {
        assertEquals("gemini-3.5-flash-lite", Prefs.DEFAULT_QUICK_MODEL)
        assertEquals("gemini-4-helium", Prefs.DEFAULT_MODEL)
        assertEquals(ThinkingPolicy.Want.LOW, ThinkingPolicy.taskWant("off"))
        assertEquals("low", ThinkingPolicy.chain(Prefs.DEFAULT_MODEL, ThinkingPolicy.Want.LOW)[0].getString("thinkingLevel"))
    }

    @Test fun shotPolicy_task() {
        assertFalse("first look", ShotPolicy.needInTask(true, false, false, 1, null, false, false, true, false))
        assertTrue("about screen", ShotPolicy.needInTask(true, false, false, 1, null, false, false, true, true))
        assertTrue("after action", ShotPolicy.needInTask(true, false, false, 2, 1, false, true, false, false))
        assertFalse("no change", ShotPolicy.needInTask(true, false, false, 2, 2, false, true, false, false))
        assertFalse("read only", ShotPolicy.needInTask(true, false, false, 3, 2, false, false, false, false))
        assertFalse("identical never resent", ShotPolicy.needInTask(true, false, false, 2, 2, true, false, false, false))
        assertTrue("error, new screen", ShotPolicy.needInTask(true, false, false, 3, 2, true, false, false, false))
        assertFalse("password", ShotPolicy.needInTask(true, true, false, 2, 1, true, true, false, true))
    }

    @Test fun quickTools() {
        val names = (0 until Tools.quickDeclarations.length()).map { Tools.quickDeclarations.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.containsAll(listOf("finish", "ask_user", "escalate", "place_call", "set_alarm", "media_control")))
        assertFalse(names.contains("tap"))
        assertFalse(names.contains("read_page"))
    }

    @Test fun history_signaturesReplacedForOtherModel() {
        val c = JSONArray()
            .put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "x"))))
            .put(JSONObject().put("role", "model").put("parts", JSONArray()
                .put(JSONObject().put("text", "t").put("thought", true))
                .put(JSONObject().put("functionCall", JSONObject().put("name", "finish")).put("thoughtSignature", "abc"))))
        ModelHistory.forOtherModel(c)
        val parts = c.getJSONObject(1).getJSONArray("parts")
        assertEquals(1, parts.length())
        assertEquals(ModelHistory.SKIP_SIGNATURE, parts.getJSONObject(0).getString("thoughtSignature"))
    }
}

class ModelQuotaTest {
    @Test fun chain() {
        assertEquals(listOf("gemini-4-helium", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"), ModelQuota.taskChain(Prefs.DEFAULT_MODEL))
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest"), ModelQuota.quickChain(Prefs.DEFAULT_QUICK_MODEL))
        assertEquals(listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite"), ModelQuota.taskChain("gemini-3.1-flash-lite"))
        val banned = listOf("gemini-4-neon", "gemini-4-carbon", "gemini-4-hydrogen", "gemini-4-argon", "gemini-3.7-flash", "gemini-3.5-flash", "gemini-3.8-flash")
        (Prefs.TASK_FALLBACKS + Prefs.QUICK_FALLBACKS + Prefs.DEFAULT_MODEL + Prefs.DEFAULT_QUICK_MODEL).forEach { m ->
            assertFalse(m, m in banned || m.startsWith("gemini-2."))
            assertFalse(m, Prefs.migrateModel(m))
        }
    }

    @Test fun pacificMidnight() {
        // 2026-12-19 07:59 UTC = 23:59 PST (18th); 08:00 UTC = 00:00 PST (19th)
        assertEquals("2026-12-18", ModelQuota.pacificDay(java.time.Instant.parse("2026-12-19T07:59:00Z").toEpochMilli()))
        assertEquals("2026-12-19", ModelQuota.pacificDay(java.time.Instant.parse("2026-12-19T08:00:00Z").toEpochMilli()))
    }

    @Test fun exhaustedUntilNextDay() {
        val j = ModelQuota.markExhausted(null, "gemini-3.8-flash", "2026-12-18")
        assertEquals(setOf("gemini-3.8-flash"), ModelQuota.exhausted(j, "2026-12-18"))
        assertTrue(ModelQuota.exhausted(j, "2026-12-19").isEmpty())
        val j2 = ModelQuota.markExhausted(j, "gemini-3.6-flash", "2026-12-19")
        assertEquals(setOf("gemini-3.6-flash"), ModelQuota.exhausted(j2, "2026-12-19"))
        val ch = ModelQuota.taskChain("gemini-3.8-flash")
        assertEquals("gemini-3.5-flash-lite", ModelQuota.available(ch, ModelQuota.exhausted(j, "2026-12-18")).first())
        assertTrue(ModelQuota.available(ch, ch.toSet()).isEmpty())
    }

    @Test fun quotaErrors() {
        assertTrue(ModelQuota.isQuotaError(429, "{}"))
        assertTrue(ModelQuota.isQuotaError(400, "RESOURCE_EXHAUSTED"))
        assertFalse(ModelQuota.isQuotaError(400, "INVALID_ARGUMENT"))
        assertTrue(ModelQuota.isPerMinute("GenerateRequestsPerMinutePerProjectPerModel-FreeTier"))
        assertFalse(ModelQuota.isPerMinute("GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        assertFalse(ModelQuota.isPerMinute("Resource has been exhausted"))
    }

    @Test fun usageCounts() {
        var u = ModelQuota.addUsage(null, "2026-12-19", "a")
        u = ModelQuota.addUsage(u, "2026-12-19", "a")
        u = ModelQuota.addUsage(u, "2026-12-19", "b")
        assertEquals("calls today (PT 2026-12-19): a=2, b=1 (total 3)", ModelQuota.usageLine(u, "2026-12-19"))
        assertTrue(ModelQuota.usageLine(ModelQuota.addUsage(u, "2026-12-20", "c"), "2026-12-20").contains("c=1 (total 1)"))
        assertTrue(TurnFallback.forError(ModelQuota.TODAY_TEXT).first.contains("امروز"))
    }
}
