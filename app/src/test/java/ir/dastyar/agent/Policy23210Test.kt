package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** ۲.۳۲.۱۰ — جدول‌های قانون §12–§17 (docs/specs/policy-rules.md). */
class Policy23210Test {

    // ───────── §12 OwnPlaybackListen.decide
    @Test fun ownPlaybackDecisionTable() {
        val D = OwnPlaybackListen.DUCK_GAIN
        data class Row(val i: OwnPlaybackListen.In, val gain: Double, val r: OwnPlaybackListen.Reason)
        val rows = listOf(
            Row(OwnPlaybackListen.In(false, true, 6, false, 0), 1.0, OwnPlaybackListen.Reason.NOT_OWN),
            Row(OwnPlaybackListen.In(false, true, 6, true, 100), 1.0, OwnPlaybackListen.Reason.NOT_OWN),
            Row(OwnPlaybackListen.In(true, false, 6, false, 0), 1.0, OwnPlaybackListen.Reason.LEARNING),
            Row(OwnPlaybackListen.In(true, true, 3, false, 0), 1.0, OwnPlaybackListen.Reason.IDLE),
            Row(OwnPlaybackListen.In(true, true, 4, false, 0), D, OwnPlaybackListen.Reason.VOICE),
            Row(OwnPlaybackListen.In(true, true, 6, false, 0), D, OwnPlaybackListen.Reason.VOICE),
            Row(OwnPlaybackListen.In(true, true, 0, true, 1000), D, OwnPlaybackListen.Reason.HOLD),
            Row(OwnPlaybackListen.In(true, true, 0, true, 3999), D, OwnPlaybackListen.Reason.HOLD),
            Row(OwnPlaybackListen.In(true, true, 0, true, 4000), 1.0, OwnPlaybackListen.Reason.RELEASE),
            Row(OwnPlaybackListen.In(true, false, 0, true, 500), D, OwnPlaybackListen.Reason.HOLD),
        )
        for (r in rows) { val o = OwnPlaybackListen.decide(r.i); assertEquals(r.toString(), r.gain, o.gain, 1e-9); assertEquals(r.toString(), r.r, o.reason) }
    }

    private fun tone(n: Int, f: Double, a: Double, ph: Double = 0.0) = DoubleArray(n) { a * sin(2 * PI * f * it / 16000 + ph) }

    /** آشکارساز روی بلوک‌های مصنوعی: پژواکِ ثابت (خروجی = ۰٫۱ مرجع) ⇒ هرگز صدا؛ خروجی ناگهان ۱۰ برابر ⇒ صدا */
    @Test fun detectorSyntheticEchoVsVoice() {
        val det = OwnPlaybackListen.Detector()
        var t = 0
        fun blk(refA: Double, outA: Double): Boolean {
            val ref = tone(256, 1000.0, refA, t * 0.3); val out = tone(256, 1000.0, outA, t * 0.7); t++
            return det.feed(out, ref)
        }
        var falses = 0
        repeat(400) { val a = 3000.0 + 2000.0 * sin(it / 20.0); if (blk(a, a * 0.1)) falses++ }
        assertTrue(det.learned); assertEquals(0, falses)
        var voice = 0
        repeat(10) { if (blk(4000.0, 4000.0)) voice++ }
        assertTrue("voice blocks=$voice", voice >= 6)
    }

    @Test fun controllerDucksThenReleasesAfterFixedWindow() {
        var now = 0L
        val c = OwnPlaybackListen.Controller { now }
        var t = 0
        fun step(outA: Double): Double? { now += 16; t++; return c.onBlock(tone(256, 800.0, outA, t * 0.5), tone(256, 800.0, 3000.0, t * 0.2), true) }
        repeat(200) { assertNull(step(300.0)) }
        var g: Double? = null
        repeat(10) { step(3000.0)?.let { g = it } }
        assertEquals(OwnPlaybackListen.DUCK_GAIN, g!!, 1e-9)
        var back: Double? = null
        repeat(400) { step(300.0)?.let { back = it } }
        assertEquals(1.0, back!!, 1e-9)
    }

    @Test fun gainTimelineRampsAtIndex() {
        val g = GainTimeline(rampSamples = 100)
        assertEquals(1.0, g.at(0), 1e-9)
        g.set(1000, 0.18)
        assertEquals(1.0, g.at(999), 1e-9)
        assertEquals((1.0 + 0.18) / 2, g.at(1050), 1e-9)
        assertEquals(0.18, g.at(1100), 1e-9)
        g.set(5000, 1.0)
        assertEquals(0.18, g.at(4999), 1e-9)
        assertEquals(1.0, g.at(5200), 1e-9)
        assertEquals(1.0, g.at(10), 1e-9)
    }

    @Test fun wakeReopenOnlyWhenSourceChanges() {
        val VR = MicPolicy.VOICE_RECOGNITION; val VC = MicPolicy.VOICE_COMMUNICATION
        data class R(val cur: Int, val want: Int, val ce: Boolean, val we: Boolean, val cap: Boolean, val exp: Boolean)
        val rows = listOf(R(VR, VR, false, false, false, false), R(VR, VC, false, true, false, true), R(VC, VR, true, false, false, true),
            R(VR, VC, false, true, true, false), R(VR, VR, false, true, false, true))
        for (r in rows) assertEquals(r.toString(), r.exp, WakeReopen.needed(r.cur, r.want, r.ce, r.we, r.cap))
    }

    @Test fun playbackVariantsOfTheName() {
        val yes = listOf("لورا", "بلورا", "ولیرا", "ولیاورا", "الورا", "ولورها".dropLast(2) + "را")
        val no = listOf("ولورا", "بلور", "را", "سلام", "فلوراها", "ولی", "باران")
        for (w in yes) assertTrue(w, WakeMatcher.playbackVariant(w, "ولورا"))
        for (w in no) assertFalse(w, WakeMatcher.playbackVariant(w, "ولورا"))
        assertFalse(WakeMatcher.playbackVariant("ارا", "سرا"))   // name < 4 letters: never
        assertTrue(WakeMatcher.spotPlayback(listOf("ولی را آهنگ بعدی رو بذار" to 100.0), "ولورا", 100))
        assertTrue(WakeMatcher.spotPlayback(listOf("ولی او را ساعت چنده" to 100.0), "ولورا", 100))
        assertFalse(WakeMatcher.spotPlayback(listOf("بلور صدا رو کم کن" to 100.0), "ولورا", 100))
        // strict match is unchanged: variants never count as a strong hit
        assertFalse(WakeMatcher.strongHit(true, listOf("لورا آهنگ بعدی" to 100.0), "ولورا"))
    }

    // ───────── §13 SimRule
    private val s1 = SimChoice.Sim(1, 11, "ایرانسل", "comp/a", "acct1")
    private val s2 = SimChoice.Sim(2, 22, "همراه اول", "comp/a", "acct2")

    @Test fun simRuleTable() {
        val both = listOf(s1, s2)
        data class R(val i: SimRule.In, val slot: Int?, val src: SimRule.Source)
        val rows = listOf(
            R(SimRule.In(null, null, null, null, null), null, SimRule.Source.NO_PHONE_STATE),
            R(SimRule.In(both, SimChoice.Ref.Slot(2), s1, s1, s1), 2, SimRule.Source.NAMED),
            R(SimRule.In(both, SimChoice.Ref.Carrier("ایرانسل"), s2, s2, s2), 1, SimRule.Source.NAMED),
            R(SimRule.In(both, SimChoice.Ref.Slot(3), null, null, null), null, SimRule.Source.NAMED_NOT_FOUND),
            R(SimRule.In(listOf(s1), null, null, null, null), 1, SimRule.Source.SINGLE),
            R(SimRule.In(both, null, s2, s1, s1), 2, SimRule.Source.CONTACT_LAST),
            R(SimRule.In(both, null, null, s1, s2), 1, SimRule.Source.SYSTEM_DEFAULT),
            R(SimRule.In(both, null, null, null, s2), 2, SimRule.Source.REMEMBERED),
            R(SimRule.In(both, null, null, null, null), null, SimRule.Source.ASK),
            // stale memory (SIM removed) is ignored
            R(SimRule.In(both, null, SimChoice.Sim(1, 9, "", "comp/x", "gone"), null, null), null, SimRule.Source.ASK),
        )
        for (r in rows) { val o = SimRule.choose(r.i); assertEquals(r.toString(), r.src, o.source); assertEquals(r.toString(), r.slot, o.sim?.slot) }
    }

    @Test fun simColloquialPhrases() {
        data class R(val text: String, val ref: SimChoice.Ref?, val rest: String?)
        val rows = listOf(
            R("به علی با سیم دو زنگ بزن", SimChoice.Ref.Slot(2), "به علی زنگ بزن"),
            R("به علی با سیم ۲ زنگ بزن", SimChoice.Ref.Slot(2), "به علی زنگ بزن"),
            R("با سیم‌کارت یک به مامان زنگ بزن", SimChoice.Ref.Slot(1), null),
            R("با خط دوم بگیر مامانو", SimChoice.Ref.Slot(2), null),
            R("با ایرانسل به سارا زنگ بزن", SimChoice.Ref.Carrier("ایرانسل"), null),
            R("از خط ایرانسلم به سارا زنگ بزن", SimChoice.Ref.Carrier("ایرانسل"), null),
            R("با همراه اول زنگ بزن به بابا", SimChoice.Ref.Carrier("همراه اول"), null),
            R("با همراهم زنگ بزن به بابا", SimChoice.Ref.Carrier("همراه اول"), null),
            R("با MTN به علی زنگ بزن", SimChoice.Ref.Carrier("ایرانسل"), null),
            R("به علی زنگ بزن", null, null),
            R("به سیمین زنگ بزن", null, null),
        )
        for (r in rows) {
            val e = SimPhrase.extract(r.text)
            assertEquals(r.text, r.ref, e?.second)
            if (r.rest != null) assertEquals(r.text, r.rest, e?.first)
        }
        data class A(val text: String, val ref: SimChoice.Ref?)
        val answers = listOf(A("دو", SimChoice.Ref.Slot(2)), A("۲", SimChoice.Ref.Slot(2)), A("سیم یک", SimChoice.Ref.Slot(1)), A("دومی", SimChoice.Ref.Slot(2)),
            A("ایرانسل", SimChoice.Ref.Carrier("ایرانسل")), A("با ایرانسلم", SimChoice.Ref.Carrier("ایرانسل")), A("همراه اول", SimChoice.Ref.Carrier("همراه اول")),
            A("فردا ساعت پنج", null))
        for (a in answers) assertEquals(a.text, a.ref, SimPhrase.answer(a.text))
    }

    @Test fun simChooserPicksByCarrierThenSlot() {
        assertEquals(1, SimChooser.pick(listOf("Cancel", "Irancell", "MCI"), s1.copy(carrier = "irancell")))
        assertEquals(2, SimChooser.pick(listOf("لغو", "سیم‌کارت ۱", "سیم‌کارت ۲"), s2.copy(carrier = "")))
        assertEquals(2, SimChooser.pick(listOf("Cancel", "SIM 1 Irancell", "SIM 2 Irancell"), s2.copy(carrier = "ایرانسل")))
        assertNull(SimChooser.pick(listOf("Cancel", "OK"), s1))
        assertTrue(SimChooser.looksLikeChooser(listOf("SIM 1", "SIM 2", "Cancel"), listOf(s1, s2)))
        assertFalse(SimChooser.looksLikeChooser(listOf("Calling…", "Mute"), listOf(s1, s2)))
    }

    @Test fun contactLastSimMemory() {
        var m = "{}"
        m = SimRule.putContact(m, "+98 912 123 4567", s2)
        assertEquals(s2, SimRule.getContact(m, "09121234567", listOf(s1, s2)))
        assertNull(SimRule.getContact(m, "09350000000", listOf(s1, s2)))
        assertNull(SimRule.getContact(m, "09121234567", listOf(s1)))
    }

    // ───────── §14 LockedPath
    @Test fun lockedPathTable() {
        val N = LockedPath.Need.values()
        for (n in N) assertEquals(LockedPath.D.RUN, LockedPath.decide(n, locked = false, askedThisTurn = false))
        assertEquals(LockedPath.D.RUN, LockedPath.decide(LockedPath.Need.NONE, true, false))
        assertEquals(LockedPath.D.RUN, LockedPath.decide(LockedPath.Need.MEDIA, true, true))
        assertEquals(LockedPath.D.ASK_UNLOCK, LockedPath.decide(LockedPath.Need.SCREEN, true, false))
        assertEquals(LockedPath.D.ASK_UNLOCK, LockedPath.decide(LockedPath.Need.SENSITIVE, true, false))
        assertEquals(LockedPath.D.REFUSE, LockedPath.decide(LockedPath.Need.SCREEN, true, true))
        assertEquals(LockedPath.D.REFUSE, LockedPath.decide(LockedPath.Need.SENSITIVE, true, true))
        assertEquals("اول قفل گوشی رو باز کن.", LockedPath.UNLOCK_TEXT)
    }

    // ───────── §15 TaskEnd + MessageSlots
    @Test fun taskEndTable() {
        assertNull(TaskEnd.decide(TaskEnd.State.REPLIED, "open_app", "تلگرام"))
        assertNull(TaskEnd.decide(TaskEnd.State.ASKED, null, null))
        assertNull(TaskEnd.decide(TaskEnd.State.USER_STOPPED, "tap", null))
        assertTrue(TaskEnd.decide(TaskEnd.State.ENDED_SILENT, "open_app", "تلگرام")!!.text.startsWith("تلگرام رو باز کردم"))
        assertEquals("کار نیمه‌کاره موند؛ انجامش ندادم.", TaskEnd.decide(TaskEnd.State.ENDED_SILENT, "type_text", "تلگرام")!!.text)
        assertEquals("نتونستم انجامش بدم؛ یه بار دیگه بگو.", TaskEnd.decide(TaskEnd.State.FAILED_SILENT, null, null)!!.text)
        // every line is short and second person-free of filler
        for (st in TaskEnd.State.values()) for (t in listOf(null, "open_app", "tap")) TaskEnd.decide(st, t, "تلگرام")?.let { assertTrue(it.text.split(' ').size <= 14) }
    }

    @Test fun messageSlotsTable() {
        data class R(val req: String, val app: String?, val who: String?, val text: String?, val ask: MessageSlots.Ask?)
        val rows = listOf(
            R("تو تلگرام به علی پیام بده", "تلگرام", "علی", null, MessageSlots.Ask.TEXT),
            R("به سارا تو تلگرام پیام بده که دیر میام", "تلگرام", "سارا", "دیر میام", MessageSlots.Ask.NONE),
            R("تو تلگرام پیام بده", "تلگرام", null, null, MessageSlots.Ask.RECIPIENT),
            R("تو واتساپ به مامان بگو رسیدم", "واتساپ", "مامان", "رسیدم", MessageSlots.Ask.NONE),
            R("به علی تو ایتا پیام بفرست", "ایتا", "علی", null, MessageSlots.Ask.TEXT),
            R("تلگرام رو باز کن", null, null, null, null),
            R("آهنگ بذار", null, null, null, null),
            // «بله» is an app only after تو/توی/در/با (review a)
            R("بله، به علی پیام بده که میام", null, null, null, null),
            R("بله به سارا بگو رسیدم", null, null, null, null),
            R("تو بله به علی پیام بده", "بله", "علی", null, MessageSlots.Ask.TEXT),
            R("با بله به سارا پیام بده که دیر میام", "بله", "سارا", "دیر میام", MessageSlots.Ask.NONE),
            R("توی بله پیام بده", "بله", null, null, MessageSlots.Ask.RECIPIENT),
            R("به علی زنگ بزن", null, null, null, null),
        )
        for (r in rows) {
            val s = MessageSlots.parse(r.req)
            if (r.app == null) { assertNull(r.req, s); continue }
            assertEquals(r.req, r.app, s!!.app); assertEquals(r.req, r.who, s.recipient); assertEquals(r.req, r.text, s.text)
            assertEquals(r.req, r.ask, MessageSlots.missing(s))
        }
        val s = MessageSlots.parse("تو تلگرام به علی پیام بده")!!
        assertEquals("به علی چی بنویسم؟", MessageSlots.question(s, MessageSlots.Ask.TEXT).first)
        val full = MessageSlots.complete(s, MessageSlots.Ask.TEXT, "فردا ساعت ده میام")
        assertEquals(MessageSlots.Ask.NONE, MessageSlots.missing(MessageSlots.parse(full)!!))
    }

    // ───────── §16 risk tiers
    @Test fun riskTierTable() {
        for (t in listOf("place_call", "smart_call", "send_message", "share_file", "remember", "forget", "read_page", "schedule_task")) assertEquals(t, RiskTier.T.SENSITIVE, RiskTier.of(t))
        for (t in listOf("media_control", "play_media", "set_alarm", "flashlight", "open_url", "say", "finish", "scroll")) assertEquals(t, RiskTier.T.LOW, RiskTier.of(t))
        assertEquals(RiskTier.T.SENSITIVE, RiskTier.of("tap", "send_message"))
        assertEquals(RiskTier.T.LOW, RiskTier.of("tap", "none"))
        assertEquals(RiskTier.T.SENSITIVE, RiskTier.of("open_app", "", "تنظیمات"))
        assertEquals(RiskTier.T.LOW, RiskTier.of("open_app", "", "ماشین حساب"))
    }

    @Test fun sensitiveBarFromHistory() {
        assertEquals(0.55, SensitiveBar.bar(emptyList(), 0.45), 1e-9)
        assertEquals(0.58, SensitiveBar.bar(emptyList(), 0.48), 1e-9)
        val owner = listOf(0.63, 0.68, 0.72, 0.58, 0.77, 0.61, 0.66, 0.73, 0.70, 0.65)
        val b = SensitiveBar.bar(owner, 0.45)
        assertTrue(b in 0.55..0.65)
        assertEquals(0.65, SensitiveBar.bar(List(12) { 0.9 }, 0.45), 1e-9)   // capped
    }

    @Test fun ownerGateForActionTable() {
        val A = OwnerGate.ActionD.ALLOW; val Q = OwnerGate.ActionD.ASK_SECOND; val X = OwnerGate.ActionD.DENY
        data class R(val i: OwnerGate.ActionIn, val d: OwnerGate.ActionD)
        val S = RiskTier.T.SENSITIVE; val L = RiskTier.T.LOW; val nan = Double.NaN
        val rows = listOf(
            R(OwnerGate.ActionIn(false, false, S, 0.20, nan, 0.55, 0.45), A),        // lock off
            R(OwnerGate.ActionIn(true, true, S, nan, nan, 0.55, 0.45), A),           // typed in the app
            R(OwnerGate.ActionIn(true, false, L, 0.46, nan, 0.55, 0.45), A),         // low risk keeps current acceptance
            R(OwnerGate.ActionIn(true, false, S, 0.62, nan, 0.55, 0.45), A),
            R(OwnerGate.ActionIn(true, false, S, 0.50, 0.70, 0.55, 0.45), A),        // session's verified best
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45), Q),
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.58), A),
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.47), X),   // second below accept+0.05
            // no vectors to combine ⇒ the second utterance alone must clear the bar
            R(OwnerGate.ActionIn(true, false, S, 0.46, nan, 0.55, 0.45, second = 0.70), A),
            R(OwnerGate.ActionIn(true, false, S, 0.51, nan, 0.60, 0.45, second = 0.52), X),
            R(OwnerGate.ActionIn(true, false, S, nan, nan, 0.55, 0.45, second = 0.70), A),
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = Double.NaN), X),            // nothing captured
            // combined evidence (mean of the two voice vectors) must clear bar + COMBINED_MARGIN (0.63 here), each clip ≥ accept
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.50, combined = 0.64), A),
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.50, combined = 0.62), X),
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.44, combined = 0.70), X),  // second below accept
            R(OwnerGate.ActionIn(true, false, S, 0.44, nan, 0.55, 0.45, second = 0.60, combined = 0.70), X),  // first below accept
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.70, combined = 0.70, secondCancelled = true), X),
            // continuity: previous verified clip of this conversation + this clip
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, continuity = 0.63), A),
            R(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, continuity = 0.60), Q),
            R(OwnerGate.ActionIn(true, false, L, 0.20, nan, 0.55, 0.45, continuity = 0.10), A),
            // similar-voice impostor: 0.48 passes the low tier but not the sensitive one even twice
            R(OwnerGate.ActionIn(true, false, L, 0.48, nan, 0.55, 0.45), A),
            R(OwnerGate.ActionIn(true, false, S, 0.48, nan, 0.55, 0.45, second = 0.49), X),
        )
        for (r in rows) assertEquals(r.toString(), r.d, OwnerGate.forAction(r.i).first)
        assertEquals("یه بار دیگه بگو.", OwnerGate.SECOND_ASK_TEXT)
        assertTrue(OwnerGate.forAction(OwnerGate.ActionIn(true, false, S, 0.50, nan, 0.55, 0.45, second = 0.70, secondCancelled = true)).second.contains("cancelled"))
    }

    @Test fun tiersOnlyForCamPlusPlus() {
        assertTrue(SensitiveBar.applies(SpkEngines.CAMPP))
        assertFalse(SensitiveBar.applies(SpkEngines.VOSK))
        assertFalse(SensitiveBar.applies(""))
    }

    @Test fun voiceCombineMean() {
        val a = floatArrayOf(1f, 0f, 0f); val b = floatArrayOf(0f, 2f, 0f)
        val m = VoiceCombine.mean(listOf(a, b))!!
        assertEquals(0.7071, m[0].toDouble(), 1e-3); assertEquals(0.7071, m[1].toDouble(), 1e-3)
        assertNull(VoiceCombine.mean(listOf(a, null)))
        assertNull(VoiceCombine.mean(listOf(a, floatArrayOf(1f, 0f))))
        // averaging two noisy clips of one voice scores higher than either clip alone (the reason for COMBINED_MARGIN)
        val owner = vec(1); val anchors = (10..17).map { vec(it, owner, 0.35) }
        var gain = 0.0
        for (k in 0 until 20) { val x = vec(500 + k, owner, 0.9); val y = vec(600 + k, owner, 0.9)
            gain += SpeakerVerify.fused(VoiceCombine.mean(listOf(x, y))!!, anchors) - maxOf(SpeakerVerify.fused(x, anchors), SpeakerVerify.fused(y, anchors)) }
        assertTrue("combined gain ${gain / 20}", gain / 20 > 0)
    }

    @Test fun variantWakeDecision() {
        // the music shortcut («over music the cloud check is skipped») never covers a weak variant hit
        assertTrue(VariantWake.musicRule(music = true, variant = false))
        assertFalse(VariantWake.musicRule(music = true, variant = true))
        assertFalse(VariantWake.musicRule(music = false, variant = false))
        data class R(val t: String, val d: VariantWake.D, val rest: String?)
        val rows = listOf(
            R("ولورا آهنگ بعدی رو بذار", VariantWake.D.NAME, null),
            R("لورا آهنگ بعدی رو بذار", VariantWake.D.VARIANT_BOTH, "آهنگ بعدی رو بذار"),
            R("ولی را صدا رو کم کن", VariantWake.D.VARIANT_BOTH, "صدا رو کم کن"),
            R("بلورا ساعت چنده", VariantWake.D.VARIANT_BOTH, "ساعت چنده"),
            R("لورا", VariantWake.D.NOT_HEARD, null),                         // nothing after it: normal stage-2 failure path (greeting)
            R("آهنگ بعدی رو بذار", VariantWake.D.NOT_HEARD, null),
            R("امروز هوا خیلی سرده و باران میاد", VariantWake.D.NOT_HEARD, null),
            R("بلور صدا رو کم کن", VariantWake.D.NOT_HEARD, null),
        )
        for (r in rows) { val (d, rest) = VariantWake.decide(r.t, "ولورا"); assertEquals(r.t, r.d, d); if (r.rest != null) assertEquals(r.t, r.rest, rest) }
        // stage 1 → stage 2 chain for the variant: never a strong hit (so never the bare fast path, never skipped as name-only confident)
        assertFalse(WakeMatcher.strongHit(true, listOf("لورا آهنگ بعدی" to 1.0), "ولورا"))
        assertEquals(FastWake.Path.CAPTURE, FastWake.decide(final = true, strong = false, nameOnlyUtt = true, playback = true))
        // the wake-moment voice check on playback audio never ignores (contaminated ⇒ the command turn is gated instead)
        assertFalse(OwnerGate.wakeHitIgnored(true, 0.05, 200, 0.33, false, false, Double.NaN, 0.26, true))
    }

    @Test fun adaptWritesOnlyOnChange() {
        assertFalse(AdaptRule.changed(AdaptRule.D.SKIP, pruned = false))
        assertTrue(AdaptRule.changed(AdaptRule.D.SKIP, pruned = true))
        for (d in AdaptRule.D.values().filter { it != AdaptRule.D.SKIP }) assertTrue(AdaptRule.changed(d, false))
    }

    // ───────── §17 AdaptRule
    private fun vec(seed: Int, base: FloatArray? = null, noise: Double = 0.3): FloatArray {
        val r = java.util.Random(seed.toLong())
        return FloatArray(64) { i -> ((base?.get(i)?.toDouble() ?: 0.0) + r.nextGaussian() * (if (base == null) 1.0 else noise)).toFloat() }
    }

    @Test fun adaptRuleTable() {
        fun inp(score: Double = 0.70, anchor: Double = 0.65, frames: Int = 200, clean: Boolean = true, snr: Double = 20.0, cont: Boolean = true,
                guest: Boolean = false, today: Int = 0, pool: Int = 5, weakest: Double = 0.6, bar: Double = 0.55) =
            AdaptRule.In(score, anchor, frames, clean, snr, true, cont, guest, true, today, pool, weakest, bar)
        data class R(val i: AdaptRule.In, val d: AdaptRule.D)
        val rows = listOf(
            R(inp(), AdaptRule.D.ADD),
            R(inp(guest = true), AdaptRule.D.SKIP),
            R(inp(clean = false), AdaptRule.D.SKIP),
            R(inp(snr = 8.0), AdaptRule.D.SKIP),
            R(inp(frames = 100), AdaptRule.D.SKIP),
            R(inp(cont = false), AdaptRule.D.SKIP),
            R(inp(score = 0.59), AdaptRule.D.SKIP),                 // < bar + 0.05
            R(inp(anchor = 0.50), AdaptRule.D.SKIP),                // anchors disagree (pulled by the adaptive cluster)
            R(inp(today = AdaptRule.PER_DAY), AdaptRule.D.SKIP),
            R(inp(pool = AdaptRule.POOL, weakest = 0.58, anchor = 0.70), AdaptRule.D.ADD_REPLACE_WEAKEST),
            R(inp(pool = AdaptRule.POOL, weakest = 0.75, anchor = 0.70), AdaptRule.D.ADD_REPLACE_OLDEST),
        )
        for (r in rows) assertEquals(r.toString(), r.d, AdaptRule.decide(r.i).d)
    }

    /**
     * مسمومیت: صدای شبیه (میانگین امتیاز زیر مرز کار حساس) ۴۰ بار پشت‌سرهم پذیرفته می‌شود (مثلاً کار کم‌خطر). قانون ۲.۳۲.۹ (پذیرش + ۰٫۰۳،
     * خوشه‌ی تطبیقی جدا) او را به نمایه می‌کشید؛ [AdaptRule] (مرز + ۰٫۰۵ و هم‌خوانی با لنگرها) نه.
     */
    private fun poison(w: Float, newRule: Boolean): Triple<Double, Double, Int> {
        val owner = vec(1); val other = vec(2)
        val mix = FloatArray(64) { (w * owner[it] + (1 - w) * other[it]) }
        val anchors = (10..17).map { vec(it, owner, 0.35) }
        val probes = (900 until 920).map { vec(it, mix, 0.35) }
        fun score(v: FloatArray, pool: List<FloatArray>) = maxOf(SpeakerVerify.fused(v, anchors + pool), if (pool.size >= 3) SpeakerVerify.fused(v, pool) else 0.0)
        val before = probes.map { score(it, emptyList()) }.average()
        var pool = emptyList<FloatArray>(); var added = 0
        for (k in 0 until 40) {
            val v = vec(200 + k, mix, 0.35)
            val sc = score(v, pool)
            if (newRule) {
                val d = AdaptRule.decide(AdaptRule.In(sc, SpeakerVerify.fused(v, anchors), 200, true, 20.0, true, true, false, true, 0, pool.size, pool.minOfOrNull { SpeakerVerify.fused(it, anchors) } ?: Double.NaN, 0.55))
                if (d.d != AdaptRule.D.SKIP) added++
                pool = AdaptRule.apply(pool, anchors, v, d.d)
            } else if (sc >= 0.45 + 0.03) { pool = (pool + v).takeLast(12); added++ }
        }
        val after = probes.map { score(it, pool) }.average()
        return Triple(before, after, added)
    }

    @Test fun poisoningScenario() {
        // find a mix that sits below the sensitive bar but above the low-risk accept (the owner's concern)
        val w = (20..60).map { it / 100f }.first { poison(it, true).first >= 0.47 }
        val (b0, a0, n0) = poison(w, false)
        val (b1, a1, n1) = poison(w, true)
        println("poisoning mix=$w old rule: ${"%.3f".format(b0)}→${"%.3f".format(a0)} added=$n0 | AdaptRule: ${"%.3f".format(b1)}→${"%.3f".format(a1)} added=$n1")
        assertTrue(b1 < 0.55)
        assertTrue("old rule drifted toward the borderline voice", a0 - b0 >= 0.05)
        assertTrue("AdaptRule kept the profile: ${a1 - b1}", a1 - b1 <= 0.01)
        assertTrue(a1 < 0.55)
        // the owner's clear turns are learned (bounded by the pool and the daily cap)
        val owner = vec(1); val anchors = (10..17).map { vec(it, owner, 0.35) }
        var today = 0; var ownPool = emptyList<FloatArray>()
        for (k in 0 until 20) {
            val v = vec(400 + k, owner, 0.35)
            val sc = SpeakerVerify.fused(v, anchors + ownPool); val anchor = SpeakerVerify.fused(v, anchors)
            val d = AdaptRule.decide(AdaptRule.In(sc, anchor, 200, true, 20.0, true, true, false, true, today, ownPool.size, ownPool.minOfOrNull { SpeakerVerify.fused(it, anchors) } ?: Double.NaN, 0.55))
            if (d.d != AdaptRule.D.SKIP) today++
            ownPool = AdaptRule.apply(ownPool, anchors, v, d.d)
        }
        assertEquals(AdaptRule.PER_DAY, today)
        assertTrue(ownPool.size <= AdaptRule.POOL)
        // pruning drops pool samples that disagree with the anchors (e.g. learned by 2.32.9 with a lower margin)
        assertEquals(0, AdaptRule.prune(listOf(vec(300, vec(2), 0.35)), anchors).size)
    }

    @Test fun clipSnr() {
        val s = ShortArray(16000) { if (it in 4000..12000) (8000 * sin(2 * PI * 300 * it / 16000)).toInt().toShort() else (if (it % 2 == 0) 20 else -20).toShort() }
        assertTrue(ClipSnr.db(s) > 30)
    }
}
