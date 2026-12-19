package ir.dastyar.agent.calls

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class CallsLogicTest {
    // ───── ماشین حالت جفت کردن
    @Test fun pairingHappyPath() {
        var s: PairingFlow.State = PairingFlow.State.Idle
        s = PairingFlow.next(s, PairingFlow.Event.Start).first
        assertEquals(PairingFlow.State.Searching, s)
        s = PairingFlow.next(s, PairingFlow.Event.ServiceFound("192.168.1.5", 37001)).first
        assertEquals(PairingFlow.State.AwaitingCode("192.168.1.5", 37001), s)
        val (s2, code) = PairingFlow.next(s, PairingFlow.Event.CodeEntered("۴۸۲ ۹۱۷"))
        assertEquals("482917", code); assertTrue(s2 is PairingFlow.State.Pairing)
        assertEquals(PairingFlow.State.Paired, PairingFlow.next(s2, PairingFlow.Event.Success).first)
    }

    @Test fun pairingFailures() {
        val wait = PairingFlow.State.AwaitingCode("h", 1)
        assertEquals(PairingFlow.State.Failed(PairingFlow.Failure.BAD_CODE_FORMAT), PairingFlow.next(wait, PairingFlow.Event.CodeEntered("12345")).first)
        assertNull(PairingFlow.normalizeCode("12a456"))
        val pairing = PairingFlow.State.Pairing("h", 1, 1)
        assertEquals(PairingFlow.Failure.WRONG_CODE, (PairingFlow.next(pairing, PairingFlow.Event.Error(PairingFlow.Failure.WRONG_CODE)).first as PairingFlow.State.Failed).why)
        assertEquals(PairingFlow.State.Failed(PairingFlow.Failure.NO_SERVICE), PairingFlow.next(PairingFlow.State.Searching, PairingFlow.Event.SearchTimeout).first)
        // بعد از پیدا نشدن، اگر سرویس دیر پیدا شد، دوباره منتظر کد
        assertTrue(PairingFlow.next(PairingFlow.State.Failed(PairingFlow.Failure.NO_SERVICE), PairingFlow.Event.ServiceFound("h", 2)).first is PairingFlow.State.AwaitingCode)
        // کد بدون پنجره‌ی باز هیچ کاری نمی‌کند
        assertEquals(PairingFlow.State.Idle, PairingFlow.next(PairingFlow.State.Idle, PairingFlow.Event.CodeEntered("123456")).first)
        assertTrue(PairingFlow.next(PairingFlow.State.Idle, PairingFlow.Event.ManualEntry("h", 70000, "123456")).first is PairingFlow.State.Failed)
        assertEquals("123456", PairingFlow.next(PairingFlow.State.Idle, PairingFlow.Event.ManualEntry("h", 4000, "123456")).second)
    }

    // ───── چرخه‌ی عمر helper
    private val info = HelperLifecycle.HelperInfo(34, true, 1, 2000)

    @Test fun helperStartSequence() {
        var s: HelperLifecycle.State = HelperLifecycle.State.Stopped
        s = HelperLifecycle.next(s, HelperLifecycle.Event.Check(34, true, null)); assertEquals(HelperLifecycle.State.Stopped, s)
        s = HelperLifecycle.next(s, HelperLifecycle.Event.StartPressed); assertEquals(HelperLifecycle.State.Starting(HelperLifecycle.Step.ENABLING_WIRELESS), s)
        // رویداد خارج از ترتیب نادیده
        assertEquals(s, HelperLifecycle.next(s, HelperLifecycle.Event.Launched))
        for (e in listOf(HelperLifecycle.Event.WirelessOn, HelperLifecycle.Event.PortFound, HelperLifecycle.Event.AdbConnected, HelperLifecycle.Event.Launched)) s = HelperLifecycle.next(s, e)
        assertEquals(HelperLifecycle.State.Starting(HelperLifecycle.Step.VERIFYING), s)
        s = HelperLifecycle.next(s, HelperLifecycle.Event.Verified(info)); assertEquals(HelperLifecycle.State.Running(info), s)
        // ری‌استارت: helper دیگر جواب نمی‌دهد
        s = HelperLifecycle.next(s, HelperLifecycle.Event.Check(34, true, null)); assertEquals(HelperLifecycle.State.Stopped, s)
    }

    @Test fun helperFailuresAndChecks() {
        var s: HelperLifecycle.State = HelperLifecycle.State.Starting(HelperLifecycle.Step.CONNECTING)
        s = HelperLifecycle.next(s, HelperLifecycle.Event.StepFailed("x")); assertEquals(HelperLifecycle.State.Failed(HelperLifecycle.Step.CONNECTING, "x"), s)
        assertEquals(HelperLifecycle.State.Starting(HelperLifecycle.Step.ENABLING_WIRELESS), HelperLifecycle.next(s, HelperLifecycle.Event.StartPressed))
        assertTrue(HelperLifecycle.next(HelperLifecycle.State.Stopped, HelperLifecycle.Event.Check(29, true, null)) is HelperLifecycle.State.Unsupported)
        assertEquals(HelperLifecycle.State.NotPaired, HelperLifecycle.next(HelperLifecycle.State.Stopped, HelperLifecycle.Event.Check(34, false, null)))
        assertEquals(HelperLifecycle.State.NotPaired, HelperLifecycle.next(HelperLifecycle.State.NotPaired, HelperLifecycle.Event.StartPressed))
        assertTrue(HelperLifecycle.message(HelperLifecycle.State.Running(info.copy(sdk = 31))).contains("۱۳"))
    }

    // ───── پروتکل helper
    @Test fun helperAuthAndFrames() {
        val token = ByteArray(32) { it.toByte() }; val ch = ByteArray(32) { 9 }
        assertTrue(HelperProtocol.verify(token, ch, HelperProtocol.hmac(token, ch)))
        assertFalse(HelperProtocol.verify(ByteArray(32), ch, HelperProtocol.hmac(token, ch)))
        val bo = ByteArrayOutputStream()
        HelperProtocol.write(DataOutputStream(bo), HelperProtocol.T_AUDIO_UP, ByteArray(640) { 3 })
        val f = HelperProtocol.read(DataInputStream(ByteArrayInputStream(bo.toByteArray())))
        assertEquals(HelperProtocol.T_AUDIO_UP, f.type); assertEquals(640, f.data.size)
        assertArrayEquals(token, HelperProtocol.unhex(HelperProtocol.hex(token)))
        assertNull(HelperProtocol.unhex("zz"))
    }

    @Test fun launchCommandRejectsInjection() {
        val tok = "ab".repeat(32)
        val ok = HelperProtocol.launchCommand("/data/app/~~x==/ir.dastyar.agent-1/base.apk", "a.B", 30000, tok, 10123, "ir.dastyar.agent")
        assertTrue(ok.contains("--nice-name=velora_helper")); assertTrue(ok.contains("echo VELORA_LAUNCHED")); assertTrue(ok.contains("pidof velora_helper"))
        for (bad in listOf("/data/app/x;rm -rf /.apk", "/data/app/x'.apk", "relative.apk"))
            try { HelperProtocol.launchCommand(bad, "a.B", 30000, tok, 1, "p"); fail(bad) } catch (_: IllegalArgumentException) {}
        try { HelperProtocol.launchCommand("/a/b.apk", "a.B", 30000, "x; reboot", 1, "p"); fail() } catch (_: IllegalArgumentException) {}
        try { HelperProtocol.launchCommand("/a/b.apk", "a.B", 80, tok, 1, "p"); fail() } catch (_: IllegalArgumentException) {}
    }

    // ───── صدا
    @Test fun resamplerLengthsAndContinuity() {
        val r = Resampler(24000, 16000)
        var total = 0
        repeat(10) { total += r.process(ByteArray(960)).size / 2 } // ۱۰ × ۲۰ms
        assertTrue("got $total", total in 3195..3205)
        val up = Resampler(8000, 16000)
        val ramp = ByteArray(320).also { b -> for (i in 0 until 160) { val v = i * 100; b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() } }
        val o = up.process(ramp)
        assertTrue(o.size / 2 in 318..321)
        // درون‌یابی خطی: نمونه‌ی وسط بین ۰ و ۱۰۰ حدود ۵۰
        val s1 = ((o[3].toInt() shl 8) or (o[2].toInt() and 0xff)).toShort().toInt()
        assertEquals(50, s1)
        assertEquals(640, Resampler(16000, 16000).process(ByteArray(640)).size)
    }

    @Test fun chunkerKeepsRemainder() {
        val c = FrameChunker(100)
        assertTrue(c.push(ByteArray(60)).isEmpty())
        val f = c.push(ByteArray(150)); assertEquals(2, f.size)
        assertEquals(10, c.flush().size)
    }

    @Test fun preciseCallParsing() {
        assertEquals(1, PreciseCallParser.foregroundState("mPreciseCallState=Ringing call state: 0, Foreground call state: 1, Background call state: 0"))
        assertEquals(4, PreciseCallParser.foregroundState("Foreground call state: 0 ... Foreground call state: 4"))
        assertEquals(0, PreciseCallParser.foregroundState("mForegroundCallState=0"))
        assertNull(PreciseCallParser.foregroundState("nothing here"))
    }

    // ───── پل تماس
    private val disc = CallBridge.disclosureFor("آقای جهان")

    @Test fun preciseAnswerStartsAnnouncement() {
        val b = CallBridge(disc, hasPreciseState = true)
        assertFalse(b.onOffhook().any { it is CallBridge.Action.ForwardAudio }); assertFalse(b.forwarding)
        assertTrue(b.onPreciseState(4).isEmpty())
        val a = b.onPreciseState(1)
        assertTrue(a.any { it is CallBridge.Action.ForwardAudio })
        assertTrue(a.filterIsInstance<CallBridge.Action.Prompt>().single().text.contains(disc))
        assertEquals(CallBridge.Phase.ANNOUNCING, b.phase)
        b.onVeloraText("سلام، من ولورا هستم، دستیار هوش‌"); b.onVeloraText(" مصنوعیِ آقای جهان.")
        assertTrue(b.disclosed)
        assertTrue(b.onTurnComplete().any { it is CallBridge.Action.Status })
        assertEquals(CallBridge.Phase.CONVERSING, b.phase)
        assertTrue(b.onPreciseState(1).isEmpty())
    }

    @Test fun missingDisclosureIsCorrectedThenHandedOver() {
        val b = CallBridge(disc, hasPreciseState = false)
        assertTrue(b.onOffhook().any { it is CallBridge.Action.ForwardAudio })
        b.onFarText("الو بفرمایید")
        assertEquals(CallBridge.Phase.ANNOUNCING, b.phase)
        b.onVeloraText("سلام، امشب جا دارید؟")
        assertTrue(b.onTurnComplete().single() is CallBridge.Action.Prompt)
        b.onVeloraText("ببخشید، باز هم سلام")
        val a = b.onTurnComplete()
        assertTrue(a.any { it is CallBridge.Action.Detach }); assertTrue(a.any { it is CallBridge.Action.Finish && it.handedOver })
        assertEquals(CallBridge.Phase.HANDED_OVER, b.phase)
        // بعد از تحویل، حرف ولورا دیگر حساب نمی‌شود
        assertTrue(b.onVeloraText("x").isEmpty())
    }

    @Test fun toolsAndUserButtons() {
        val b = CallBridge(disc, false); b.onOffhook(); b.onFarText("الو"); b.onVeloraText(disc); b.onTurnComplete()
        val e = b.onTool("end_call", mapOf("summary" to "امشب ساعت ۹ جا دارند."))
        assertTrue(e.first() is CallBridge.Action.HangUp)
        assertEquals("امشب ساعت ۹ جا دارند.", (e.last() as CallBridge.Action.Finish).summary)
        assertTrue(b.onUserStop().isEmpty())

        val c = CallBridge(disc, false); c.onOffhook()
        val t = c.onUserTakeOver()
        assertTrue(t.first() is CallBridge.Action.Detach); assertFalse(c.forwarding)
        assertTrue(c.onUserTakeOver().isEmpty())
        assertTrue(c.onCallEnded().isEmpty())

        val d = CallBridge(disc, false); d.onOffhook(); d.onFarText("الو، سلام")
        val f = d.onCallEnded().single() as CallBridge.Action.Finish
        assertTrue(f.summary.contains("الو"))
        assertTrue(d.onInterrupted().single() is CallBridge.Action.FlushUp)
    }

    @Test fun disclosureDetection() {
        assertTrue(CallBridge.containsDisclosure("من دستیار هوش\u200cمصنوعی هستم".replace("\u200c", " ")))
        assertTrue(CallBridge.containsDisclosure("I am an AI assistant"))
        assertFalse(CallBridge.containsDisclosure("سلام، من ولورا هستم"))
        assertTrue(CallBridge.systemInstruction("رستوران", "بپرس جا دارن", disc).contains(disc))
        assertTrue(CallBridge.disclosureFor("").contains("صاحب این شماره"))
    }
}
