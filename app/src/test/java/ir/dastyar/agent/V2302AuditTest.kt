package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ۲.۳۰.۲: بازبینی کامل — تست‌های منطق خالص برای هر رفع (docs/specs/audit-2.30.2.md) */
class V2302AuditTest {

    // ───── کرش اصلی ۲.۳۰.۱: StageDirections روی ICU
    @Test fun stageDirections_braceNoteRemoved_andPatternIcuSafe() {
        val r = StageDirections.clean("باشه {با خنده} انجام شد")
        assertFalse(r.text.contains("{"))
        assertTrue(r.found.isNotEmpty())
        // متن واقعی داخل آکولاد (کد/عدد) دست نمی‌خورد
        assertEquals("مقدار {42} است", StageDirections.clean("مقدار {42} است").text)
    }

    @Test fun safeSpeechText_neverThrows() {
        for (t in listOf("", " ", "(", ")", "{", "}", "⟦", "**", "*a*", "[]", "<>", "\n\n\n", "x".repeat(5000)))
            SafeSpeechText.strip(t)
    }

    // ───── دسترس‌پذیری: روشن در تنظیمات ≠ اجرا
    private val PKG = "ir.dastyar.agent"; private val CLS = "ir.dastyar.agent.AgentService"
    @Test fun a11y_enabledParsing() {
        assertTrue(A11yCheck.enabledIn("$PKG/$CLS", PKG, CLS))
        assertTrue(A11yCheck.enabledIn("$PKG/.AgentService", PKG, CLS))                       // شکل کوتاه
        assertTrue(A11yCheck.enabledIn("com.x/.Svc: $PKG/$CLS :", PKG, CLS))                    // فاصله و جداکننده‌ی خالی
        assertTrue(A11yCheck.enabledIn("IR.DASTYAR.AGENT/ir.dastyar.agent.agentservice", PKG, CLS))
        assertFalse(A11yCheck.enabledIn(null, PKG, CLS))
        assertFalse(A11yCheck.enabledIn("", PKG, CLS))
        assertFalse(A11yCheck.enabledIn("$PKG/.OtherService", PKG, CLS))
        assertFalse(A11yCheck.enabledIn("ir.dastyar.agentx/$CLS", PKG, CLS))
        assertFalse(A11yCheck.enabledIn("garbage::/", PKG, CLS))
    }

    @Test fun a11y_states() {
        assertEquals(A11yCheck.State.RUNNING, A11yCheck.state(running = true, enabled = false, sinceProcessStartMs = 0))
        assertEquals(A11yCheck.State.STARTING, A11yCheck.state(false, true, 1000))
        assertEquals(A11yCheck.State.ENABLED_NOT_RUNNING, A11yCheck.state(false, true, 60_000))
        assertEquals(A11yCheck.State.DISABLED, A11yCheck.state(false, false, 1000))
        // متن‌ها: «روشن ولی اجرا نمی‌شود» ⇒ خاموش/روشن؛ «خاموش» در اندروید ۱۳+ ⇒ تنظیمات محدودشده پیش از روشن کردن
        assertTrue(A11yCheck.userText(A11yCheck.State.ENABLED_NOT_RUNNING).contains("خاموش و دوباره روشن"))
        val off = A11yCheck.userText(A11yCheck.State.DISABLED, sdk = 34)
        assertTrue(off.contains("اجازه دادن به تنظیمات محدودشده"))
        assertFalse(A11yCheck.userText(A11yCheck.State.DISABLED, sdk = 30).contains("محدودشده"))
        assertTrue(A11yCheck.bannerText(A11yCheck.State.ENABLED_NOT_RUNNING) != A11yCheck.bannerText(A11yCheck.State.DISABLED))
        assertEquals("⚠  کنترل صفحه خاموش است؛ برای فعال‌سازی بزنید", A11yCheck.bannerText(A11yCheck.State.DISABLED))  // متن تأییدشده
    }

    // ───── گزارش خطا
    @Test fun crashLog_keepsLastFive_andLegacy() {
        val d = createTempDir()
        try {
            for (i in 1..8) CrashLog.record(d, 1000L + i, fatal = i % 2 == 0, text = CrashLog.format(1000L + i, i % 2 == 0, "t$i", "2.30.2 (89)", "dev",
                "java.lang.IllegalStateException: boom $i\n\tat ir.dastyar.agent.Foo.bar(Foo.kt:$i)"))
            val l = CrashLog.list(d)
            assertEquals(CrashLog.KEEP, l.size)
            assertEquals(1008L, l.first().at)
            assertTrue(l.first().fatal)
            assertTrue(File(d, CrashLog.LEGACY).readText().contains("boom 8"))
            val s = CrashLog.summary(l.first())
            assertTrue(s, s.contains("IllegalStateException") && s.contains("ir.dastyar.agent.Foo.bar"))
            assertTrue(CrashLog.report(l).contains("boom 4"))
            CrashLog.clear(d)
            assertTrue(CrashLog.list(d).isEmpty())
        } finally { d.deleteRecursively() }
    }

    // ───── 429 و زنجیره‌ی پشتیبان
    @Test fun quota_minuteCooldownFromRetryDelay() {
        assertEquals(37_000L, ModelQuota.minuteCooldownMs("{\"error\":{\"details\":[{\"retryDelay\": \"37s\"}]}}"))
        assertEquals(5_000L, ModelQuota.minuteCooldownMs("\"retryDelay\":\"0.4s\""))
        assertEquals(60_000L, ModelQuota.minuteCooldownMs("\"retryDelay\":\"600s\""))
        assertEquals(ModelQuota.COOLDOWN_MINUTE_DEFAULT_MS, ModelQuota.minuteCooldownMs("RESOURCE_EXHAUSTED"))
    }

    @Test fun quota_usableNeverEmptyForCooldownOnly() {
        val chain = listOf("a", "b", "c")
        assertEquals(listOf("b", "c", "a"), ModelQuota.usable(chain, emptySet(), setOf("a")))
        assertEquals(listOf("a", "b", "c"), ModelQuota.usable(chain, emptySet(), setOf("a", "b", "c")))   // همه خنک ⇒ باز هم تلاش
        assertEquals(listOf("c"), ModelQuota.usable(chain, setOf("a", "b"), emptySet()))
        assertTrue(ModelQuota.usable(chain, setOf("a", "b", "c"), emptySet()).isEmpty())
    }

    @Test fun quota_allOutMessage() {
        val chain = listOf("a", "b")
        assertEquals(ModelQuota.AllOut.DAY, ModelQuota.allOut(chain, setOf("a", "b"), anyQuota = true))
        // فقط سقف دقیقه‌ای (یا یک مدل روزانه و دیگری دقیقه‌ای) ⇒ «کمی بعد»، نه «فردا»
        assertEquals(ModelQuota.AllOut.MINUTE, ModelQuota.allOut(chain, setOf("a"), anyQuota = true))
        assertEquals(ModelQuota.AllOut.BUSY, ModelQuota.allOut(chain, emptySet(), anyQuota = false))
        val (shown, _) = TurnFallback.forError(ModelQuota.MINUTE_TEXT)
        assertFalse(shown.contains("فردا"))
        assertTrue(shown.contains("کمی بعد"))
    }

    @Test fun stt_backupModel() {
        assertEquals(listOf("c"), SttPolicy.backup(listOf("a", "b", "c", "d")))
        assertTrue(SttPolicy.backup(listOf("a", "b")).isEmpty())
    }

    // ───── قفل سخت: say/wait آزاد، بقیه مثل قبل
    @Test fun strictLock_sayAndWaitAllowed() {
        for (t in LockTier.HARMLESS) {
            val tier = LockTier.classify(t)
            assertEquals(t, LockTier.Gate.ALLOW, LockTier.gate(tier, restricted = true, speaker = SpeakerVerify.Verdict.OFF, strict = true, harmless = true))
        }
        for (t in listOf("set_alarm", "flashlight", "open_app", "place_call", "send_message"))
            assertEquals(t, LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify(t, who = "علی"), true, SpeakerVerify.Verdict.VERIFIED, strict = true, harmless = t in LockTier.HARMLESS))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("media_control", action = "pause"), true, SpeakerVerify.Verdict.OFF, strict = true, media = true))
    }
}
