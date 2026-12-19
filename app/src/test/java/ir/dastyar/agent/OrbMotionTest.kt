package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ۲.۲۶ (#5): حالت‌های گوی — آرام / گوش دادن / فکر کردن / حرف زدن. */
class OrbMotionTest {
    private val ts = (0..40).map { it * 0.37f }

    @Test fun idleIsDimAndCalm() {
        ts.forEach { t ->
            val f = OrbMotion.frame(OrbView.Mode.IDLE, t)
            assertTrue(f.brightness < 0.7f)
            assertTrue(kotlin.math.abs(f.scale - 1f) < 0.02f)
            assertEquals(0f, f.rim, 0f)
            assertEquals(0, f.particles)
        }
    }

    @Test fun listeningIsBrighterWithEdgeCrescentThatFollowsMic() {
        val quiet = OrbMotion.frame(OrbView.Mode.LISTENING, 1f, mic = 0f)
        val loud = OrbMotion.frame(OrbView.Mode.LISTENING, 1f, mic = 1f)
        val idle = OrbMotion.frame(OrbView.Mode.IDLE, 1f)
        assertTrue(quiet.brightness > idle.brightness)
        assertTrue(quiet.rim > 0.5f)
        assertTrue(loud.rim > quiet.rim)
        assertTrue(loud.scale > quiet.scale)
    }

    @Test fun thinkingRotatesWithParticles() {
        val a = OrbMotion.frame(OrbView.Mode.THINKING, 1f)
        val b = OrbMotion.frame(OrbView.Mode.THINKING, 2f)
        assertEquals(OrbMotion.PARTICLES, a.particles)
        assertTrue(b.rotation != a.rotation)
        assertTrue(b.particlePhase != a.particlePhase)
    }

    @Test fun speakingPulsesWithTtsLoudness() {
        val soft = OrbMotion.frame(OrbView.Mode.SPEAKING, 1f, out = 0.05f)
        val loud = OrbMotion.frame(OrbView.Mode.SPEAKING, 1f, out = 0.95f)
        assertTrue(loud.scale - soft.scale > 0.08f)
        assertTrue(loud.halo > soft.halo)
    }

    @Test fun reducedMotionIsStillButStatesStayVisible() {
        OrbView.Mode.values().forEach { m ->
            val a = OrbMotion.frame(m, 1f, reduced = true); val b = OrbMotion.frame(m, 7f, reduced = true)
            assertEquals(a, b); assertEquals(1f, a.scale, 0f); assertEquals(0, a.particles)
        }
        assertTrue(OrbMotion.frame(OrbView.Mode.LISTENING, 0f, reduced = true).rim > 0f)
    }

    @Test fun smoothRisesFastFallsSlow() {
        assertTrue(OrbMotion.smooth(0f, 1f) >= 0.6f)
        assertTrue(OrbMotion.smooth(1f, 0f) >= 0.8f)
    }
}
