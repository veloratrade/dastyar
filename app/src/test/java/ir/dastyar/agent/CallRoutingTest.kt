package ir.dastyar.agent

import ir.dastyar.agent.SafetyGuard.Risk
import org.junit.Assert.*
import org.junit.Test

/** انتخاب محلی ابزار تماس، تأیید صوتی، سیاست شماره‌گیر و کنارگذاشتن مدل‌ها. */
class CallRoutingTest {
    @Test fun callWithGoalIsSmartCall() {
        val c = CallIntent.parse("به علی زنگ بزن و بپرس امشب میاد یا نه")!!
        assertEquals("علی", c.who)
        assertEquals("smart_call", c.tool)
        assertEquals("بپرس امشب میاد یا نه", c.goal)

        val r = CallIntent.parse("زنگ بزن به رستوران نارنج بپرس امشب جا دارن؟")!!
        assertEquals("رستوران نارنج", r.who)
        assertTrue(r.goal.startsWith("بپرس"))

        val m = CallIntent.parse("ولورا، به مامان زنگ بزن بهش بگو دیر میام")!!
        assertEquals("مامان", m.who)
        assertTrue(m.smart)

        val t = CallIntent.parse("با آقای رضایی تماس بگیر و بگو جلسه فردا ساعت ۱۰ه")!!
        assertEquals("آقای رضایی", t.who)
        assertTrue(t.smart)
    }

    @Test fun plainCallIsPlaceCall() {
        val c = CallIntent.parse("به علی زنگ بزن")!!
        assertEquals("place_call", c.tool)
        assertEquals("علی", c.who)
        assertEquals("place_call", CallIntent.parse("زنگ بزن به مامان")!!.tool)
        assertEquals("place_call", CallIntent.parse("لطفا با بابا تماس بگیر")!!.tool)
        assertEquals("place_call", CallIntent.parse("به ۰۹۱۲۱۲۳۴۵۶۷ زنگ بزن لطفا")!!.tool)
    }

    @Test fun ambiguousCallsGoToModel() {
        assertNull(CallIntent.parse("زنگ بذار برای ساعت هفت"))
        assertNull(CallIntent.parse("به علی بگو زنگ بزنه"))
        assertNull(CallIntent.parse("بهش زنگ بزن"))
        assertNull(CallIntent.parse("به علی زنگ بزن و بپرس"))
        assertNull(CallIntent.parse("به علی زنگ بزن بعد یه آهنگ پخش کن"))
        assertNull(CallIntent.parse("آهنگ بعدی"))
    }

    @Test fun spokenYesAcceptsCallOffer() {
        for (yes in listOf("آره", "بله", "باشه", "بزن", "آره بزن", "باشه زنگ بزن")) assertEquals(yes, "yes", VoiceText.yesNoVerdict(yes))
        val c = CallIntent.afterOffer("به علی زنگ بزن و بپرس کی میاد", "به علی زنگ بزنم و ازش بپرسم کی میاد؟", "آره", 20_000)
        assertNotNull(c); assertTrue(c!!.smart)
        assertNull(CallIntent.afterOffer("به علی زنگ بزن و بپرس کی میاد", "به علی زنگ بزنم؟", "نه", 20_000))
        assertNull(CallIntent.afterOffer("به علی زنگ بزن و بپرس کی میاد", "به علی زنگ بزنم؟", "آره", CallIntent.OFFER_MS + 1))
        assertNull(CallIntent.afterOffer("هوا چطوره", "امروز آفتابیه.", "آره", 5_000))
    }

    @Test fun localReplies() {
        val smart = CallIntent.Call("علی", "بپرس کی میاد")
        assertNull("multiple numbers go back to the model", CallIntent.reply(smart, "MULTIPLE: چند شماره", ActionExecutor.REJECTED))
        assertFalse(CallIntent.reply(smart, ActionExecutor.REJECTED, ActionExecutor.REJECTED)!!.speak)
        assertTrue(CallIntent.reply(smart, "${FinishGate.VERIFIED} تماس هوشمند", ActionExecutor.REJECTED)!!.text.contains("خودم"))
        assertNotNull(CallIntent.reply(CallIntent.Call("علی", ""), "NOT_CONFIRMED: …", ActionExecutor.REJECTED))
    }

    @Test fun unconfirmedCallNeverEscalatesToScreen() {
        val handoff = setOf("send_message", "camera")
        assertEquals(QuickTurn.Next.CALL_SENT, QuickTurn.next(listOf("place_call" to "NOT_CONFIRMED: تماس فرستاده شد"), handoff))
        assertEquals(QuickTurn.Next.CALL_SENT, QuickTurn.next(listOf("smart_call" to "NOT_CONFIRMED: …"), handoff))
    }

    @Test fun fallbackOfferIsAlwaysAsked() {
        // «آره» به سؤال تماس مدل (ANY) پیشنهاد تماس عادی به‌جای تماس هوشمند را نمی‌پوشاند
        val s = ConfirmScope(); s.newTask(1)
        s.approve(ConfirmScope.Key(Risk.CALL, ConfirmScope.ANY, ConfirmScope.ANY), uses = 1)
        assertFalse(s.consume(ConfirmScope.Key(Risk.CALL, "direct", SmartCallText.FALLBACK_TARGET + "989121234567")))
        assertTrue(SmartCallText.offerSpeech("دستیار ممتاز ولورا روشن نیست (بعد از هر ری‌استارت…)").contains("روشَن نیست"))
        assertTrue(SmartCallText.offerSpeech("هر چیز").endsWith("بِزَنَم؟"))
    }

    @Test fun dialerCallButtonIsBlocked() {
        assertTrue(DialerPolicy.blocksTap("com.google.android.dialer", "Call com.google.android.dialer:id/dialpad_voice_call_button"))
        assertTrue(DialerPolicy.blocksTap("com.samsung.android.dialer", "تماس"))
        assertFalse("in-call end button stays usable", DialerPolicy.blocksTap("com.google.android.dialer", "End call"))
        assertFalse(DialerPolicy.blocksTap("com.google.android.dialer", "۵"))
        assertFalse("other apps untouched", DialerPolicy.blocksTap("org.telegram.messenger", "Call"))
        assertTrue(DialerPolicy.blocksTapXy("com.android.dialer", ""))
        assertFalse(DialerPolicy.blocksTapXy("com.android.dialer", "Mute"))
    }

    @Test fun onlyDailyQuotaExcludesForTheDay() {
        assertEquals(ModelQuota.Skip.DAY, ModelQuota.skipFor(404, "", false)!!.first)
        assertEquals(ModelQuota.Skip.DAY, ModelQuota.skipFor(429, "GenerateRequestsPerDayPerProjectPerModel-FreeTier", false)!!.first)
        assertEquals(ModelQuota.Skip.COOLDOWN, ModelQuota.skipFor(429, "RESOURCE_EXHAUSTED", false)!!.first)
    }

    @Test fun exclusionsClearedOnUpgrade() {
        val m = mutableMapOf<String, String>()
        val kv = object : MemKV { override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }
        kv.put(ModelQuota.K_EXHAUSTED, "{\"gemini-4-helium\":\"2026-12-18\"}")
        kv.put(ModelQuota.K_APP_VERSION, "32")
        assertTrue(ModelQuota.resetOnUpgrade(kv, 33))
        assertEquals("{}", kv.get(ModelQuota.K_EXHAUSTED))
        assertFalse("same version keeps today's exclusions", ModelQuota.resetOnUpgrade(kv, 33))
    }

    @Test fun sttPolicy() {
        assertEquals(listOf("a", "b"), SttPolicy.plan(listOf("a", "b", "c")))
        assertTrue(SttPolicy.acceptOnDevice("زنگ بزن به علی", 0.8f))
        assertFalse(SttPolicy.acceptOnDevice("زنگ بزن به علی", 0.2f))
        assertTrue(SttPolicy.acceptOnDevice("زنگ بزن به علی", -1f))
        assertFalse(SttPolicy.acceptOnDevice("آ", -1f))
    }
}
