package ir.dastyar.agent

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.42 §140: transport dropouts (3–40 ms of exact digital zeros) are removed before voiceprints and cloud STT (table tests). */
class Policy23242Test {
    private val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
    private fun src(name: String) = java.io.File(root, name).readText()

    /** a 16 kHz «voice» that never hits exact zero (like a live microphone with its noise floor) */
    private fun voice(n: Int, seed: Int = 1): ShortArray {
        val r = java.util.Random(seed.toLong())
        return ShortArray(n) { val v = (Math.sin(it * 0.07) * 3000 + r.nextGaussian() * 30).toInt(); (if (v == 0) 1 else v).toShort() }
    }
    private fun zeros(n: Int) = ShortArray(n)
    private fun cat(vararg p: ShortArray): ShortArray { val o = ShortArray(p.sumOf { it.size }); var k = 0; for (a in p) { a.copyInto(o, k); k += a.size }; return o }

    @Test fun stripTable() {
        val a = voice(800, 1); val b = voice(800, 2)
        data class Row(val name: String, val input: ShortArray, val want: ShortArray, val runs: Int)
        listOf(
            Row("no zeros: unchanged", cat(a, b), cat(a, b), 0),
            Row("API 30 gap 14.5 ms (232 samples) removed", cat(a, zeros(232), b), cat(a, b), 1),
            Row("API 34 HAL insert 16 ms (256) removed", cat(a, zeros(256), b), cat(a, b), 1),
            Row("exactly 3 ms (48) removed", cat(a, zeros(48), b), cat(a, b), 1),
            Row("2.9 ms (47) kept", cat(a, zeros(47), b), cat(a, zeros(47), b), 0),
            Row("exactly 40 ms (640) removed", cat(a, zeros(640), b), cat(a, b), 1),
            Row("41 ms (656) = real digital pause, kept", cat(a, zeros(656), b), cat(a, zeros(656), b), 0),
            Row("300 ms noise-gate pause kept", cat(a, zeros(4800), b), cat(a, zeros(4800), b), 0),
            Row("gap at the start removed", cat(zeros(232), a), a, 1),
            Row("gap at the end removed", cat(a, zeros(232)), a, 1),
            Row("single zero samples (zero crossings) kept", cat(a, zeros(1), b, zeros(3), a), cat(a, zeros(1), b, zeros(3), a), 0),
            Row("muted source (all zeros, 1 s) kept", zeros(16000), zeros(16000), 0),
            Row("two gaps + one long pause", cat(a, zeros(232), b, zeros(4800), a, zeros(240), b), cat(a, b, zeros(4800), a, b), 2),
        ).forEach { r ->
            assertArrayEquals(r.name, r.want, DigitalGap.strip(r.input))
            assertEquals(r.name, r.runs, DigitalGap.stats(r.input).runs)
        }
    }

    @Test fun cleanAudioIsTheSameArray() {
        val a = cat(voice(16000), zeros(20), voice(800, 3), zeros(4800), voice(800, 4))
        assertSame(a, DigitalGap.strip(a))
        val bytes = ByteArray(a.size * 2).also { for (k in a.indices) { it[2 * k] = (a[k].toInt() and 0xff).toByte(); it[2 * k + 1] = (a[k].toInt() shr 8).toByte() } }
        assertSame(bytes, DigitalGap.stripBytes(bytes))
    }

    /** the API 30 emulator pattern of the CI wake dumps: one ≈ 14.5 ms run every ≈ 61 ms ⇒ 23–24 % zeros; all of it comes out */
    @Test fun api30PatternRemovedWhole() {
        val parts = ArrayList<ShortArray>()
        val speech = ArrayList<ShortArray>()
        repeat(65) { k -> val v = voice(744, 10 + k); speech.add(v); parts.add(v); parts.add(zeros(232)) }
        val dump = cat(*parts.toTypedArray())
        val st = DigitalGap.stats(dump)
        assertEquals(65, st.runs)
        assertTrue("≈ 23.8 % zeros", st.samples * 100 / dump.size in 23..24)
        assertArrayEquals(cat(*speech.toTypedArray()), DigitalGap.strip(dump))
    }

    @Test fun bytesFollowTheSameRule() {
        val a = voice(800, 5); val b = voice(800, 6)
        val s = cat(a, zeros(232), b)
        val bytes = ByteArray(s.size * 2).also { for (k in s.indices) { it[2 * k] = (s[k].toInt() and 0xff).toByte(); it[2 * k + 1] = (s[k].toInt() shr 8).toByte() } }
        val out = DigitalGap.stripBytes(bytes)
        val back = ShortArray(out.size / 2) { ((out[2 * it].toInt() and 0xff) or (out[2 * it + 1].toInt() shl 8)).toShort() }
        assertArrayEquals(cat(a, b), back)
    }

    /** wiring: every CAM++ voiceprint and the cloud STT audio go through the one rule; the §109 log shows every window */
    @Test fun wiring() {
        val spk = src("SpeakerId.kt")
        assertTrue("embed (enrolment, turn check, §111)", spk.contains("SpeechSpan.voiced(DigitalGap.strip(pcm))"))
        assertTrue("embedWhole (§109 windows, §90)", spk.contains("val pcm = DigitalGap.strip(pcm0)"))
        val cap = src("AudioCapture.kt")
        assertTrue("cloud STT audio", cap.contains("DigitalGap.stripBytes(pcm)"))
        assertTrue("trail default covers a 30 s capture", src("Policy23223.kt").contains("fun trail(marks: List<Mark>, n: Int = 60)"))
        // the §109 decision, its bars and the owner lock are unchanged
        assertEquals(3, OwnerTrack.GONE_WINDOWS)
        assertEquals(0.71, OwnerTrack.LEVEL_FRAC, 0.0)
        assertEquals(0.45, SpkEngines.CAMPP_PARAMS.acceptMax, 0.0)
    }

    @Test fun trailShowsEveryWindowOfA16sCapture() {
        val marks = (0 until 29).map { OwnerTrack.Mark(1500L + it * 500L, 0.3, OwnerTrack.Seg.ABSENT, 1000.0) }
        val t = OwnerTrack.trail(marks)
        assertTrue(t.startsWith("1500:"))
        assertTrue(t.contains("15500:"))
    }

    /** §142: the owner-track window is the last 1.5 s of SOUND — transport gaps (§140) do not count; a gap-free source gets the old window */
    @Test fun ownerTrackWindowIsSoundNotCaptureTime() {
        val n = OwnerTrack.SEG_MS * 16
        // gap-free (phones, API 34/35): exactly the last SEG_MS of the look-back
        val clean = ShortArray(OwnerTrack.LOOKBACK_MS * 16) { (1000 + it % 97).toShort() }
        val w0 = OwnerTrack.window(clean)
        assertEquals(n, w0.size)
        assertTrue(w0.contentEquals(clean.copyOfRange(clean.size - n, clean.size)))
        // API 30 pattern: 14.5 ms of exact zeros every 61 ms (232 of 976 samples) — the window still holds 1.5 s of sound, no zero run
        val gappy = ShortArray(OwnerTrack.LOOKBACK_MS * 16) { if (it % 976 < 232) 0 else (500 + it % 89).toShort() }
        val w1 = OwnerTrack.window(gappy)
        assertEquals(n, w1.size)
        assertEquals(0, DigitalGap.stats(w1).runs)
        // the old capture-time window of the same audio carried only ≈ 76 % sound
        val old = DigitalGap.strip(gappy.copyOfRange(gappy.size - n, gappy.size))
        assertTrue("old window ${old.size} samples of sound", old.size < n * 0.8)
        // short input (start of a capture): everything there is, stripped
        assertEquals(DigitalGap.strip(gappy.copyOfRange(0, n)).size, OwnerTrack.window(gappy.copyOfRange(0, n)).size)
        // the capture loop scores the voice on window() over the look-back; the level stays on the capture-time window
        val ac = src("AudioCapture.kt")
        assertTrue(ac.contains("val voiceWin = OwnerTrack.window(ReplayGuard.pcm16(all.copyOfRange(maxOf(0, all.size - OwnerTrack.LOOKBACK_MS * 32)"))
        assertTrue(ac.contains("track.score(voiceWin)") && ac.contains("OwnerTrack.level(win)"))
    }
}
