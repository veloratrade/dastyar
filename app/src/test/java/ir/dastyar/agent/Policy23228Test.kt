package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** 2.32.28 §117: false ducks on the wake listener latch proactive ducking off */
class Policy23228Test {
    private fun d(hits: Int, falseDucks: Int, ducked: Boolean = false, duckedFor: Long = 0L) =
        OwnPlaybackListen.decide(OwnPlaybackListen.In(true, true, hits, ducked, duckedFor, Long.MAX_VALUE, 10.0, falseDucks))

    @Test fun table() {
        data class R(val name: String, val out: OwnPlaybackListen.Out, val gain: Double, val reason: OwnPlaybackListen.Reason)
        listOf(
            R("voice, no false ducks yet → duck", d(5, 0), OwnPlaybackListen.DUCK_GAIN, OwnPlaybackListen.Reason.VOICE),
            R("voice after one false duck → still ducks", d(5, 1), OwnPlaybackListen.DUCK_GAIN, OwnPlaybackListen.Reason.VOICE),
            R("voice after two false ducks → latched, full", d(5, 2), 1.0, OwnPlaybackListen.Reason.FALSE_LATCH),
            R("ducked and holding → hold even if latched count reached", d(5, 2, true, 1000), OwnPlaybackListen.DUCK_GAIN, OwnPlaybackListen.Reason.HOLD),
            R("ducked past DUCK_MS → release", d(0, 1, true, 4001), 1.0, OwnPlaybackListen.Reason.RELEASE),
        ).forEach { assertEquals(it.name, it.gain, it.out.gain, 1e-9); assertEquals(it.name, it.reason, it.out.reason) }
    }
}
