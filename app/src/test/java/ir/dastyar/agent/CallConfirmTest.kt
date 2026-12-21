package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** یک تأیید برای هر تماس، بدون شماره‌گیری دوباره و فقط با دستور صریح. */
class CallConfirmTest {
    @Test fun callApprovalIsSingleUse() {
        assertEquals(0, ConfirmScope.leftoverUses(Risk.CALL))
        assertEquals(ConfirmScope.MAX_USES - 1, ConfirmScope.leftoverUses(Risk.SEND_MESSAGE))
        // بعد از «آره»، توکن اضافه‌ای برای تماس ساخته نمی‌شود: تلاش دوباره‌ی مدل بی‌سؤال شماره نمی‌گیرد
        val s = ConfirmScope(); s.newTask(1)
        val k = ConfirmScope.Key(Risk.CALL, "direct", "dial:989121234567")
        ConfirmScope.leftoverUses(Risk.CALL).let { if (it > 0) s.approve(k, it) }
        assertFalse(s.consume(k))
    }

    @Test fun questionApprovalCoversTheOneSmartCall() {
        // «آره» به سؤال مدل (هدف ANY) همان تأیید smart_call است و تأیید دوم پرسیده نمی‌شود، ولی فقط یک بار
        val s = ConfirmScope(); s.newTask(1)
        s.approve(ConfirmScope.Key(Risk.CALL, ConfirmScope.ANY, ConfirmScope.ANY), uses = 1)
        assertTrue(s.consume(ConfirmScope.Key(Risk.CALL, "direct", "smartcall:989121234567|بپرس امشب جا دارن")))
        assertFalse(s.consume(ConfirmScope.Key(Risk.CALL, "direct", "dial:989121234567")))
    }

    @Test fun oldCallQuestionAnswerDoesNotApprove() {
        assertTrue(QuestionApproval.stillValid(Risk.CALL, 1_000, 1_000 + 30_000))
        assertFalse(QuestionApproval.stillValid(Risk.CALL, 1_000, 1_000 + QuestionApproval.CALL_APPROVAL_MS + 1))
        assertTrue("other risks unchanged", QuestionApproval.stillValid(Risk.SEND_MESSAGE, 0, 9_000_000))
    }

    @Test fun oneDialPerTask() {
        val g = CallGuard(); g.newTask("زنگ بزن به علی و بپرس فردا میاد")
        assertNull(g.check("زنگ بزن به علی و بپرس فردا میاد"))
        g.onDialed("علی، موبایل")
        val again = g.check("آره")
        assertNotNull(again); assertTrue(again!!.startsWith(CallGuard.ALREADY_CALLED))
        g.newTask("به مامان زنگ بزن")
        assertNull("new command, new call", g.check("به مامان زنگ بزن"))
    }

    @Test fun noCallWithoutExplicitCommand() {
        val g = CallGuard(); g.newTask("ولورا آهنگ بذار")
        assertTrue(g.check("آره")!!.startsWith(CallGuard.NO_CALL_COMMAND))
        g.newTask("علی کیه")
        assertNotNull(g.check("علی کیه"))
        // جواب «آره» به سؤالِ همان کار، دستور اصلی کار را نگه می‌دارد
        g.newTask("یه تماس با رستوران بگیر بپرس جا دارن")
        assertNull(g.check("آره همون"))
        assertTrue(CallGuard.explicitCommand("شماره‌شو بگیر"))
        assertTrue(CallGuard.explicitCommand("call mom"))
        assertFalse(CallGuard.explicitCommand("پیام بده به علی"))
    }

    @Test fun quickPathIsExactlyOneCall() {
        val handoff = setOf("send_message", "camera")
        assertEquals(QuickTurn.Next.REPLY_LOCAL, QuickTurn.next(listOf("play_media" to "${FinishGate.VERIFIED} پخش شد"), handoff))
        assertEquals(QuickTurn.Next.REJECTED, QuickTurn.next(listOf("smart_call" to ActionExecutor.REJECTED), handoff))
        // تماس عادیِ جایگزین گرفته شد: جواب محلی، نه نوبت دوم مدل (که place_call را دوباره می‌زد)
        val unavailable = "SMART_CALL_UNAVAILABLE: دستیار ممتاز روشن نیست. به‌جایش تماس عادی: ${FinishGate.VERIFIED} در حال شماره‌گیری"
        assertEquals(QuickTurn.Next.CALL_FALLBACK, QuickTurn.next(listOf("smart_call" to unavailable, "finish" to "اجرا نشد؛ صفحه عوض شده"), handoff))
        assertTrue(QuickTurn.fallbackReply(unavailable).first.contains("تماس عادی گرفتم"))
        assertEquals(QuickTurn.Next.CALL_BLOCKED, QuickTurn.next(listOf("place_call" to "${CallGuard.ALREADY_CALLED}: x"), handoff))
        // ابهام مخاطب یا خطا: مسیر کار (نه «قدم دوم سریع»)
        assertEquals(QuickTurn.Next.TASK, QuickTurn.next(listOf("smart_call" to "MULTIPLE: چند شماره"), handoff))
        assertEquals(QuickTurn.Next.TASK, QuickTurn.next(listOf("send_message" to "آماده شد"), handoff))
        assertEquals(QuickTurn.Next.TASK, QuickTurn.next(listOf("finish" to "finish پذیرفته نشد: مدرک"), handoff))
    }

    @Test fun transientModelErrorsDoNotDropModelForTheDay() {
        assertEquals(ModelQuota.Skip.COOLDOWN, ModelQuota.skipFor(0, "", timeout = true)!!.first)
        assertEquals(ModelQuota.Skip.COOLDOWN, ModelQuota.skipFor(503, "", false)!!.first)
        assertEquals(ModelQuota.Skip.DAY, ModelQuota.skipFor(429, "GenerateRequestsPerDay", false)!!.first)
        assertNull("per-minute is not a skip", ModelQuota.skipFor(429, "GenerateRequestsPerMinute", false))
        assertNull("config error never skips", ModelQuota.skipFor(400, "Invalid thinking level", false))
        val now = 1_000_000L
        val j = ModelQuota.markCooldown(null, "gemini-4-helium", now + ModelQuota.COOLDOWN_TIMEOUT_MS, now)
        assertEquals(setOf("gemini-4-helium"), ModelQuota.cooling(j, now + 1000))
        assertTrue(ModelQuota.cooling(j, now + ModelQuota.COOLDOWN_TIMEOUT_MS + 1).isEmpty())
        // منقضی‌ها پاک می‌شوند
        val j2 = ModelQuota.markCooldown(j, "x", now + 2 * ModelQuota.COOLDOWN_TIMEOUT_MS, now + ModelQuota.COOLDOWN_TIMEOUT_MS + 5)
        assertFalse(JSONObject(j2).has("gemini-4-helium"))
    }

    @Test fun genericThinking400RetriesWithoutConfig() {
        assertTrue(ThinkingPolicy.maybeConfigError(400, """{"error":{"status":"INVALID_ARGUMENT","message":"Invalid value"}}""", hadThinking = true))
        assertFalse(ThinkingPolicy.maybeConfigError(400, """{"error":{"status":"INVALID_ARGUMENT"}}""", hadThinking = false))
        assertFalse(ThinkingPolicy.maybeConfigError(400, "API key not valid. INVALID_ARGUMENT", hadThinking = true))
        assertFalse(ThinkingPolicy.maybeConfigError(500, "INVALID_ARGUMENT", hadThinking = true))
    }

    @Test fun audioModeCallPolicy() {
        assertTrue(AudioModePolicy.isCall(AudioModePolicy.IN_CALL, 0, 0))
        assertTrue(AudioModePolicy.isCall(AudioModePolicy.RINGTONE, 0, 5_000))
        assertTrue("VoIP call of another app", AudioModePolicy.isCall(AudioModePolicy.IN_COMMUNICATION, 10_000, 0))
        // حالت IN_COMMUNICATION که درست بعد از شروع ضبط خود ولورا آمد، تماس نیست
        assertFalse(AudioModePolicy.isCall(AudioModePolicy.IN_COMMUNICATION, 10_400, 10_000))
        assertTrue("came long after our capture started", AudioModePolicy.isCall(AudioModePolicy.IN_COMMUNICATION, 60_000, 10_000))
        assertFalse(AudioModePolicy.isCall(0, 0, 0))
    }

    @Test fun wakeUnderPlayback() {
        assertEquals(80, WakeArm.sensitivity(60, playback = true))
        assertEquals(60, WakeArm.sensitivity(60, playback = false))
        assertEquals(100, WakeArm.sensitivity(95, playback = true))
        assertTrue(WakeArm.checkPartial(true, 1) && WakeArm.checkPartial(true, 2))
        assertFalse(WakeArm.checkPartial(false, 2))
        assertTrue(WakeArm.isDigitalSilence(0.0)); assertFalse(WakeArm.isDigitalSilence(35.0))
        // پخش موزیک هرگز مانع گوش دادن نیست
        assertEquals(WakeArm.Decision.LISTEN, WakeArm.decide(WakeArm.State(true, false, true, false, false, true, false, false, musicActive = true)))
    }

    @Test fun ackAudioCache() {
        assertTrue(AckAudio.keep(48_000, capped = false))
        assertFalse(AckAudio.keep(AckAudio.MAX_BYTES, capped = true))
        assertFalse(AckAudio.keep(100, capped = false))
        assertEquals("ack14_Kore.pcm", AckAudio.fileName("Kore"))  // ۲.۳۲.۹: نام تازه (صدای قدیمی «دارم فکر می‌کنم» پخش نشود)
        assertEquals("ack14_default.pcm", AckAudio.fileName("../"))
    }
}
