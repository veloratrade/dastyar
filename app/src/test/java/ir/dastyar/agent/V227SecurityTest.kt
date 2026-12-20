package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** ۲.۲۷ (#10 #11 #12): تشخیص صدای صاحب گوشی، سطوح قفل، ضد پخش دوباره. */
class V227SecurityTest {
    private val fs = 16000

    // ─── #10 SpeakerVerify
    private fun vec(seed: Long, base: FloatArray? = null, noise: Double = 0.3): FloatArray {
        val r = Random(seed)
        return FloatArray(128) { i -> ((base?.get(i) ?: 0f) + r.nextGaussian() * noise).toFloat() }
    }
    private val owner = vec(1, null, 1.0)
    private val stranger = vec(99, null, 1.0)

    @Test fun cosineBasics() {
        assertEquals(1.0, SpeakerVerify.cosine(owner, owner), 1e-6)
        assertEquals(0.0, SpeakerVerify.cosine(owner, FloatArray(5)), 1e-9)
        assertTrue(SpeakerVerify.cosine(owner, stranger) < 0.3)
    }

    @Test fun ownerVerifiedStrangerRejected() {
        val p = SpeakerVerify.Profile((2L..5L).map { vec(it, owner, 0.6) })
        val thr = SpeakerVerify.acceptThreshold(p)
        assertTrue(thr in p.params.acceptMin..p.params.acceptMax)
        val mine = vec(42, owner, 0.6)
        assertEquals(SpeakerVerify.Verdict.VERIFIED, SpeakerVerify.decide(SpeakerVerify.score(mine, p), 300, p))
        val other = vec(43, stranger, 0.6)
        assertEquals(SpeakerVerify.Verdict.REJECTED, SpeakerVerify.decide(SpeakerVerify.score(other, p), 300, p))
    }

    @Test fun shortUtteranceNeverRejected() {
        val p = SpeakerVerify.Profile((2L..5L).map { vec(it, owner, 0.6) })
        assertEquals(SpeakerVerify.Verdict.UNSURE, SpeakerVerify.decide(0.05, 40, p))
        assertEquals(SpeakerVerify.Verdict.OFF, SpeakerVerify.decide(0.9, 300, SpeakerVerify.Profile(emptyList())))
    }

    @Test fun uncertainBand() {
        val p = SpeakerVerify.Profile((2L..5L).map { vec(it, owner, 0.6) })
        val thr = SpeakerVerify.acceptThreshold(p)
        assertEquals(SpeakerVerify.Verdict.UNSURE, SpeakerVerify.decide(thr - p.params.rejectMargin / 2, 300, p))
        assertEquals(SpeakerVerify.Verdict.REJECTED, SpeakerVerify.decide(thr - p.params.rejectMargin - 0.01, 300, p))
    }

    @Test fun badEnrollSampleFound() {
        val good = (2L..4L).map { vec(it, owner, 0.5) }
        assertNull(SpeakerVerify.badEnrollSample(good))
        assertEquals(3, SpeakerVerify.badEnrollSample(good + vec(7, stranger, 0.5)))
    }

    @Test fun parseVoskSpk() {
        val j = """{"text":"سارا ساعت","spk":[0.5, -1.25, 2.0],"spk_frames":212}"""
        val (v, f) = SpeakerVerify.parseSpk(j)!!
        assertEquals(3, v.size); assertEquals(-1.25f, v[1], 1e-6f); assertEquals(212, f)
        assertNull(SpeakerVerify.parseSpk("""{"text":""}"""))
        val c = SpeakerVerify.combine(listOf(floatArrayOf(1f, 0f) to 100, floatArrayOf(0f, 1f) to 300))!!
        assertEquals(0.25f, c.first[0], 1e-6f); assertEquals(400, c.second)
    }

    @Test fun profileRoundTripAndAdapt() {
        val p = SpeakerVerify.Profile(listOf(owner, vec(2, owner, 0.5)))
        val q = SpeakerVerify.decode(SpeakerVerify.encode(p))
        assertEquals(2, q.enrolled.size); assertEquals(owner[5], q.enrolled[0][5], 1e-4f)
        var a = q
        repeat(SpeakerVerify.ADAPT_MAX + 1) { a = SpeakerVerify.adapt(a, vec(10L + it, owner, 0.5)) }
        assertEquals(SpeakerVerify.ADAPT_MAX, a.adapted.size)
        assertEquals(2, SpeakerVerify.decode(SpeakerVerify.encode(a)).enrolled.size)
        assertTrue(SpeakerVerify.decode("").isEmpty)
        // تطبیق فقط با گوشیِ باز و فاصله‌ی زیاد
        assertFalse(SpeakerVerify.shouldAdapt(0.99, 400, p, unlocked = false))
        assertTrue(SpeakerVerify.shouldAdapt(0.99, 400, p, unlocked = true))
        assertFalse(SpeakerVerify.shouldAdapt(SpeakerVerify.acceptThreshold(p), 400, p, unlocked = true))
    }

    // ─── #11 LockTier
    @Test fun simpleTasksAllowedOnLockScreen() {
        val v = SpeakerVerify.Verdict.UNSURE
        for (t in listOf("say", "set_alarm", "media_control", "flashlight"))
            assertEquals(t, LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify(t), restricted = true, speaker = v))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("play_media", kind = "music"), true, v))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("play_media", kind = "video"), true, v))
    }

    @Test fun sensitiveTasksNeedUnlock() {
        val v = SpeakerVerify.Verdict.VERIFIED
        for (t in listOf("send_message", "tap", "type_text", "open_app", "open_url", "share_file", "read_page", "find_file", "remember", "forget", "camera"))
            assertEquals(t, LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify(t), restricted = true, speaker = v))
        // تماس با غریبه (شماره)
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("place_call", who = "۰۹۱۲۳۴۵۶۷۸۹"), true, v))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("place_call", who = "0912 345 6789"), true, v))
        // تماس با مخاطب: با صدای تأییدشده (یا تشخیص صدا خاموش) آزاد، با صدای نامطمئن قفل
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("place_call", who = "مامان"), true, v))
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.classify("place_call", who = "مامان"), true, SpeakerVerify.Verdict.OFF))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("place_call", who = "مامان"), true, SpeakerVerify.Verdict.UNSURE))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.classify("smart_call", who = "مامان"), true, SpeakerVerify.Verdict.UNAVAILABLE))
        assertEquals(LockTier.Tier.OPEN, LockTier.classify("global_action", action = "lock_screen"))
        assertEquals(LockTier.Tier.UNLOCK, LockTier.classify("global_action", action = "notifications"))
    }

    @Test fun unlockedOrStrict() {
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.Tier.UNLOCK, restricted = false, speaker = SpeakerVerify.Verdict.UNSURE))
        assertEquals(LockTier.Gate.NEED_UNLOCK, LockTier.gate(LockTier.Tier.OPEN, restricted = true, speaker = SpeakerVerify.Verdict.VERIFIED, strict = true))
        // ۲.۲۹.۴ (تأیید کاربر): با قفل سخت، پخش آهنگ و کنترل پخش آزاد
        assertEquals(LockTier.Gate.ALLOW, LockTier.gate(LockTier.Tier.OPEN, restricted = true, speaker = SpeakerVerify.Verdict.VERIFIED, strict = true, media = true))
        assertFalse(LockTier.isRawNumber("علی 2"))
        assertTrue(LockTier.modelHint(false).contains("قفل"))
    }

    @Test fun lockedReplyForLocalCall() {
        val r = CallIntent.reply(CallIntent.Call("مامان", ""), LockTier.LOCKED_RESULT, ActionExecutor.REJECTED)
        assertNotNull(r); assertFalse(r!!.success)
        val q = CallIntent.reply(CallIntent.Call("مامان", ""), LockTier.SUSPECT_RESULT, ActionExecutor.REJECTED)
        assertNotNull(q); assertFalse(q!!.success)
    }

    // ─── #12 ReplayGuard / DeviceSpeech / VoiceTrust
    private fun talker(n: Int, f0: Double, amp: Double, seed: Long, rate: Double = 1.0, lead: Int = 4000): ShortArray {
        val rnd = Random(seed); val out = DoubleArray(n + lead); var p = 0.0
        for (t in 0 until n) {
            val ts = t.toDouble() / fs * rate
            val syl = ts % 0.26
            if (syl > 0.2) { out[t + lead] = rnd.nextGaussian() * 20; continue }
            // صداهای (واکه‌ها) متفاوت در هر هجا: ساختار طیفی که در زمان عوض می‌شود
            val idx = (ts / 0.26).toInt()
            val formant = 500.0 + 300 * ((idx * 7) % 5)
            p += 2 * PI * f0 * (1 + 0.06 * sin(2 * PI * 1.7 * ts)) / fs
            var v = 0.0
            for (h in 1..30) { val fh = h * f0; if (fh > 7000) break; v += sin(h * p) / h * (1.0 + 3.0 * exp(-((fh - formant) / 200).let { it * it })) }
            out[t + lead] = v * amp * sin(PI * syl / 0.2) + rnd.nextGaussian() * 20
        }
        return ShortArray(out.size) { out[it].coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    /** پخش از بلندگو در اتاق: بی‌بم (بالاگذر)، طنین، بلندی دیگر، نویز */
    private fun replayed(x: ShortArray, gain: Double, seed: Long, pad: Int): ShortArray {
        val rnd = Random(seed)
        val y = DoubleArray(x.size + pad)
        var hp = 0.0; var prev = 0.0
        for (t in x.indices) { val v = x[t].toDouble(); hp = 0.93 * (hp + v - prev); prev = v; y[t + pad] = hp * gain }
        val z = DoubleArray(y.size)
        for (t in y.indices) { var s = y[t]; if (t >= 160) s += 0.35 * y[t - 160]; if (t >= 410) s += 0.15 * y[t - 410]; z[t] = s + rnd.nextGaussian() * 30 }
        return ShortArray(z.size) { z[it].coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    @Test fun replayOfSameRecordingDetected() {
        val orig = talker(fs * 2, 140.0, 4000.0, 1)
        val a = ReplayGuard.fingerprint(orig, 1000)!!
        val r = ReplayGuard.fingerprint(replayed(orig, 0.6, 5, 2300), 2000)!!
        val s = ReplayGuard.similarity(r, a)
        assertTrue("replay similarity $s", s >= ReplayGuard.THRESHOLD)
        assertTrue(ReplayGuard.check(r, listOf(a), 3000).replay)
    }

    @Test fun liveRepetitionIsNotReplay() {
        val first = ReplayGuard.fingerprint(talker(fs * 2, 140.0, 4000.0, 1), 1000)!!
        // همان آدم، همان جمله، دوباره و زنده: کمی تندتر و با آهنگ صدای دیگر
        val again = ReplayGuard.fingerprint(talker(fs * 2, 146.0, 3500.0, 2, rate = 1.07), 2000)!!
        val s = ReplayGuard.similarity(again, first)
        assertTrue("live repeat similarity $s", s < ReplayGuard.THRESHOLD)
        assertFalse(ReplayGuard.check(again, listOf(first), 3000).replay)
    }

    @Test fun shortOrSilentNotFingerprinted() {
        assertNull(ReplayGuard.fingerprint(ShortArray(fs / 2)))
        assertNull(ReplayGuard.fingerprint(ShortArray(fs * 2)))
    }

    @Test fun replayHistoryRoundTripAndTtl() {
        val a = ReplayGuard.fingerprint(talker(fs * 2, 140.0, 4000.0, 1), 1000)!!
        val back = ReplayGuard.decode(ReplayGuard.encode(listOf(a)))
        assertEquals(1, back.size)
        assertTrue(ReplayGuard.similarity(a, back[0]) > 0.97)
        val old = ReplayGuard.Print(a.frames, 1L)
        assertEquals(1, ReplayGuard.remember(listOf(old), a, ReplayGuard.TTL_MS + 10).size)
        assertTrue(ReplayGuard.decode(byteArrayOf(1, 2)).isEmpty())
        var h = emptyList<ReplayGuard.Print>()
        repeat(40) { h = ReplayGuard.remember(h, a, 1000) }
        assertEquals(ReplayGuard.KEEP, h.size)
    }

    @Test fun deviceSpeechPlayback() {
        val speech = OtherPlayback.Config(OtherPlayback.USAGE_MEDIA, OtherPlayback.CONTENT_SPEECH)
        val music = OtherPlayback.Config(OtherPlayback.USAGE_MEDIA, OtherPlayback.CONTENT_MUSIC)
        assertTrue(DeviceSpeech.playing(listOf(music, speech), ownSpeaking = false, headphones = false))
        assertFalse(DeviceSpeech.playing(listOf(speech), ownSpeaking = true, headphones = false))
        assertFalse(DeviceSpeech.playing(listOf(speech), ownSpeaking = false, headphones = true))
        assertFalse(DeviceSpeech.playing(listOf(music), ownSpeaking = false, headphones = false))
    }

    @Test fun trustDecisions() {
        val rej = VoiceTrust.Evidence(speaker = SpeakerVerify.Verdict.REJECTED)
        assertTrue(VoiceTrust.drop(rej)); assertEquals("speaker-mismatch", VoiceTrust.dropReason(rej))
        assertTrue(VoiceTrust.drop(VoiceTrust.Evidence(replay = VoiceTrust.Replay.DUPLICATE)))
        assertFalse(VoiceTrust.drop(VoiceTrust.Evidence(speaker = SpeakerVerify.Verdict.UNSURE)))
        assertFalse(VoiceTrust.drop(VoiceTrust.TYPED))
        val dev = VoiceTrust.Evidence(replay = VoiceTrust.Replay.DEVICE_SPEECH)
        assertTrue(VoiceTrust.restricted(false, dev))
        assertFalse(VoiceTrust.restricted(false, VoiceTrust.Evidence()))
        assertTrue(VoiceTrust.restricted(true, VoiceTrust.TYPED))
        assertTrue(rej.describe().contains("REJECTED"))
    }

    @Test fun fftMatchesDft() {
        val n = 16; val r = Random(3)
        val x = DoubleArray(n) { r.nextGaussian() }
        val re = x.copyOf(); val im = DoubleArray(n)
        ReplayGuard.fft(re, im)
        for (k in 0 until n) {
            var sr = 0.0; var si = 0.0
            for (t in 0 until n) { sr += x[t] * kotlin.math.cos(2 * PI * k * t / n); si -= x[t] * kotlin.math.sin(2 * PI * k * t / n) }
            assertEquals(sr, re[k], 1e-9); assertEquals(si, im[k], 1e-9)
        }
    }

    @Test fun enrollEndpoint() {
        val e = EnrollEndpoint()
        repeat(3) { e.feed(60.0) }
        repeat(5) { e.feed(70.0) }
        assertEquals(EnrollEndpoint.State.WAITING, e.state)
        repeat(12) { e.feed(2000.0) }
        assertEquals(EnrollEndpoint.State.SPEAKING, e.state)
        repeat(9) { e.feed(80.0) }
        assertEquals(EnrollEndpoint.State.DONE, e.state)
        val q = EnrollEndpoint()
        repeat(60) { q.feed(50.0) }
        assertEquals(EnrollEndpoint.State.NO_SPEECH, q.state)
        // پیوسته حرف زد: در سقف زمان تمام می‌شود
        val c = EnrollEndpoint(maxMs = 3000)
        repeat(3) { c.feed(60.0) }; repeat(40) { c.feed(3000.0) }
        assertEquals(EnrollEndpoint.State.DONE, c.state)
    }
}
