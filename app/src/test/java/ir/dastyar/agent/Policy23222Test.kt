package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Policy23222Test {
    /** §106: AudioPlaybackConfiguration.toString() → compact player description */
    @Test fun playerDescription() {
        data class Row(val name: String, val desc: String?, val want: String)
        val rows = listOf(
            Row("AudioTrack started (API 30 format)",
                "AudioPlaybackConfiguration piid:23 deviceId:2 type:android.media.AudioTrack u/pid:-1/-1 state:started attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_SPEECH flags=0x800 tags= bundle=null sessionId:177",
                "AudioTrack started piid=23 dev=2"),
            Row("MediaPlayer paused",
                "AudioPlaybackConfiguration piid:7 deviceId:0 type:android.media.MediaPlayer u/pid:10168/6469 state:paused attr:AudioAttributes: usage=USAGE_MEDIA content=CONTENT_TYPE_MUSIC flags=0x0 tags= bundle=null sessionId:9",
                "MediaPlayer paused piid=7 dev=0"),
            Row("type with spaces (OpenSL ES)",
                "AudioPlaybackConfiguration piid:31 deviceId:-1 type:OpenSL ES AudioPlayer (Buffer Queue) u/pid:-1/-1 state:idle attr:x sessionId:0",
                "OpenSL ES AudioPlayer (Buffer Queue) idle piid=31 dev=-1"),
            Row("unknown format", "something else", "? ?"),
            Row("null", null, "?"),
            Row("blank", " ", "?"),
        )
        for (r in rows) assertEquals(r.name, r.want, PlaybackLog.player(r.desc))
    }

    /** §106: the whole log line carries every input of OtherPlayback.detect and its result */
    @Test fun playbackLine() {
        data class Row(val name: String, val entries: List<PlaybackLog.Entry>, val ownPlayer: Boolean, val speaking: Boolean, val tts: Boolean,
                       val endedAgo: Long, val music: Boolean, val audible: Boolean, val parts: List<String>)
        val own = PlaybackLog.Entry(1, 1, "AudioPlaybackConfiguration piid:23 deviceId:2 type:android.media.AudioTrack u/pid:-1/-1 state:started attr:a sessionId:1")
        val game = PlaybackLog.Entry(14, 4, null)
        val rows = listOf(
            Row("run 51033414792 shape: one MEDIA/SPEECH track, own tail over", listOf(own), false, false, false, 2400, true, true,
                listOf("first: n=1", "MEDIA/SPEECH AudioTrack started piid=23 dev=2", "speaking=false (tts=false, ended 2400ms ago)", "musicActive=true → otherAudible=true")),
            Row("nothing playing", emptyList(), false, false, false, -1, false, false, listOf("n=0 {}", "ended never", "otherAudible=false")),
            Row("two configs, unknown usage/content numbers", listOf(game, PlaybackLog.Entry(99, 9, null)), true, true, true, 10, false, false,
                listOf("n=2", "GAME/SONIFICATION ?", "usage99/content9 ?", "player=true speaking=true (tts=true, ended 10ms ago)")),
        )
        for (r in rows) {
            val l = PlaybackLog.line("first", r.entries, r.ownPlayer, r.speaking, r.tts, r.endedAgo, r.music, r.audible)
            assertTrue(l.startsWith("precapture playback (§106) first:"))
            for (p in r.parts) assertTrue("${r.name}: «$p» in «$l»", l.contains(p))
        }
    }

    /** §107: the order line names the base order, the dead-source memory and whether the memory changed the order */
    @Test fun sourceOrderLine() {
        val VR = MicPolicy.VOICE_RECOGNITION; val MIC = MicPolicy.MIC; val VC = MicPolicy.VOICE_COMMUNICATION
        data class Row(val name: String, val other: Boolean, val paused: Boolean, val dead: List<Int>, val want: String)
        val rows = listOf(
            // runs 51033414792 / 51045586795 API 30: otherAudible=false yet VOICE_COMMUNICATION first
            Row("dead VR+MIC (zero captures earlier)", false, false, listOf(VR, MIC),
                "order (§107): base=VOICE_RECOGNITION/MIC/VOICE_COMMUNICATION dead=[VOICE_RECOGNITION,MIC] → VOICE_COMMUNICATION/VOICE_RECOGNITION/MIC (reordered by the dead-source memory)"),
            Row("no memory", false, false, emptyList(),
                "order (§107): base=VOICE_RECOGNITION/MIC/VOICE_COMMUNICATION dead=[] → VOICE_RECOGNITION/MIC/VOICE_COMMUNICATION (as chosen)"),
            Row("other audible", true, false, emptyList(),
                "order (§107): base=VOICE_COMMUNICATION/VOICE_RECOGNITION/MIC dead=[] → VOICE_COMMUNICATION/VOICE_RECOGNITION/MIC (as chosen)"),
            Row("other paused by us", true, true, listOf(MIC),
                "order (§107): base=VOICE_RECOGNITION/MIC/VOICE_COMMUNICATION dead=[MIC] → VOICE_RECOGNITION/VOICE_COMMUNICATION/MIC (reordered by the dead-source memory)"),
            Row("last source dead: order unchanged", false, false, listOf(VC),
                "order (§107): base=VOICE_RECOGNITION/MIC/VOICE_COMMUNICATION dead=[VOICE_COMMUNICATION] → VOICE_RECOGNITION/MIC/VOICE_COMMUNICATION (as chosen)"),
        )
        try {
            for (r in rows) {
                MicPolicy.resetMemory()
                r.dead.forEach { MicPolicy.markDead(it) }
                val used = MicPolicy.forTurn(r.other, r.paused)
                assertEquals(r.name, r.want, SourceOrderLog.line(MicPolicy.baseForTurn(r.other, r.paused), MicPolicy.deadList(), used))
            }
        } finally { MicPolicy.resetMemory() }
    }

    /** logging only: forTurn is still exactly ordered(baseForTurn) for every input */
    @Test fun forTurnUnchanged() {
        data class Row(val other: Boolean, val paused: Boolean, val want: List<Int>)
        val VR = MicPolicy.VOICE_RECOGNITION; val MIC = MicPolicy.MIC; val VC = MicPolicy.VOICE_COMMUNICATION
        val rows = listOf(Row(false, false, listOf(VR, MIC, VC)), Row(true, false, listOf(VC, VR, MIC)), Row(true, true, listOf(VR, MIC, VC)), Row(false, true, listOf(VR, MIC, VC)))
        MicPolicy.resetMemory()
        for (r in rows) assertEquals("$r", r.want, MicPolicy.forTurn(r.other, r.paused))
    }
}
