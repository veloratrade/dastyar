package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** 2.32.41 §137: beat finding on synthetic music — table tests. */
class BeatFindTest {
    private val rate = 11025

    /** clicks (or kick-like decaying tones) at [bpm] starting at [first] s, optional off-beat hats and a sustained pad underneath */
    private fun track(bpm: Double, seconds: Double, first: Double = 0.3, kick: Boolean = false, hats: Boolean = false, pad: Boolean = false): FloatArray {
        val n = (seconds * rate).toInt()
        val x = FloatArray(n)
        val period = 60.0 / bpm
        if (pad) for (i in 0 until n) x[i] += (0.15 * sin(2 * PI * 220 * i / rate) + 0.1 * sin(2 * PI * 330 * i / rate)).toFloat()
        var t = first
        while (t < seconds) {
            val s = (t * rate).toInt()
            val len = if (kick) (0.12 * rate).toInt() else (0.01 * rate).toInt()
            for (k in 0 until len) if (s + k < n) {
                val env = 1 - k.toDouble() / len
                x[s + k] += if (kick) (0.9 * env * sin(2 * PI * (60 + 90 * env) * k / rate)).toFloat() else ((if (k % 6 < 3) 0.8 else -0.8) * env).toFloat()
            }
            if (hats) { val h = ((t + period / 2) * rate).toInt(); for (k in 0 until (0.005 * rate).toInt()) if (h + k < n) x[h + k] += ((if (k % 2 == 0) 0.25 else -0.25)).toFloat() }
            t += period
        }
        return x
    }

    @Test fun fftMagnitudeOfASine() {
        val n = 512
        val m = BeatFind.magnitudes(DoubleArray(n) { sin(2 * PI * 32 * it / n) })
        assertEquals(32, m.indices.maxByOrNull { m[it] })
        assertEquals(n / 2.0, m[32], 1e-6)
    }

    @Test fun tempoAndBeatTable() {
        data class C(val bpm: Double, val kick: Boolean, val hats: Boolean, val pad: Boolean, val first: Double)
        listOf(
            C(120.0, false, false, false, 0.3),
            C(90.0, true, false, true, 0.5),
            C(128.0, true, true, true, 0.2),    // dance tempo with off-beat hats (must not double to 256 or halve)
            C(100.0, true, false, false, 0.25),
            C(150.0, false, false, true, 0.1),
        ).forEach { c ->
            val r = BeatFind.find(track(c.bpm, 14.0, c.first, c.kick, c.hats, c.pad), rate)!!
            assertEquals("$c bpm ${r.bpm}", c.bpm, r.bpm, c.bpm * 0.03)
            val period = 60.0 / c.bpm
            // every found beat (after the first second) sits within 35 ms of a true beat
            val off = r.beats.filter { it > 1.0 && it < 13.5 }.map { b -> val k = Math.round((b - c.first) / period); abs(b - (c.first + k * period)) }
            assertTrue("$c offsets $off", off.isNotEmpty() && off.all { it < 0.035 })
            // and almost every true beat is found
            val want = ((14.0 - c.first) / period).toInt()
            assertTrue("$c found ${r.beats.size} of $want", r.beats.size >= want - 2)
            assertTrue("$c strong ⊂ beats", r.strong.all { it in r.beats } && r.strong.isNotEmpty())
            assertTrue("$c confidence ${r.confidence}", r.confidence > 1.5)
            assertEquals(14.0, r.seconds, 0.01)
        }
    }

    @Test fun silenceAndTooShortGiveNothing() {
        assertNull(BeatFind.find(FloatArray(200), rate))
        val silent = BeatFind.find(FloatArray(rate * 5), rate)
        assertTrue("silence → no confident beat", silent == null || silent.confidence < 1.5 || silent.beats.isEmpty())
    }

    @Test fun textForTheModelIsBoundedAndWindowed() {
        val r = BeatFind.Result(120.0, (0 until 40).map { 0.25 + it * 0.5 }, listOf(0.25, 2.25), 3.2, 20.0)
        val t = BeatFind.text(r, 1.0, 5.0, 3)
        assertTrue(t, t.contains("120 BPM") && t.contains("1.25, 1.75, 2.25") && !t.contains("2.75") && t.contains("ضرب‌های قوی: 2.25"))
    }
}
