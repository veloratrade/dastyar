package ir.dastyar.agent

/**
 * ۲.۳۲.۲۲ (vc112): §106–§107 — diagnostic log lines only (docs/specs/policy-rules.md). No behaviour change, no decision: every capture,
 * source and focus decision is exactly what 2.32.21 made. Pure formatting with table tests `Policy23222Test`.
 *
 * Why (emulator run 51033414792 API 30, two intermittent FAILs on unchanged app code):
 *  - §90 lock ON speech_flat: «precapture: other playback detected → still audible after 700ms» ⇒ max=12000ms ⇒ the capture closed 6.7 s before
 *    the speech ended, while the only playback in logcat was the app's own. Which playback configuration tripped `OtherPlayback.detect` was not logged.
 *  - §91 echo: the turn's capture-source order was VOICE_COMMUNICATION first although `otherAudible=false` (runs 51033414792 and 51045586795
 *    show «capture start … otherAudible=false … sources=VOICE_COMMUNICATION/VOICE_RECOGNITION/MIC»); the only other input of that order is the
 *    dead-source memory (`MicPolicy.ordered`), which was not logged.
 */

// ───────────────────────────────── §106 the playback configurations behind «otherAudible» are logged at every precapture check

object PlaybackLog {
    /** one active playback configuration as Android reports it (AudioPlaybackConfiguration) */
    data class Entry(val usage: Int, val contentType: Int, val desc: String?)

    private val TYPE = Regex("type:(.+?) u/pid:")
    private val STATE = Regex("state:(\\S+)")
    private val PIID = Regex("piid:(\\d+)")
    private val DEVICE = Regex("deviceId:(-?\\d+)")

    fun usageName(u: Int): String = when (u) {
        0 -> "UNKNOWN"; 1 -> "MEDIA"; 2 -> "VOICE_COMM"; 3 -> "VOICE_COMM_SIGNALLING"; 4 -> "ALARM"; 5 -> "NOTIFICATION"
        6 -> "RINGTONE"; 11 -> "ACCESSIBILITY"; 12 -> "NAVIGATION"; 13 -> "SONIFICATION"; 14 -> "GAME"; 16 -> "ASSISTANT"
        else -> "usage$u"
    }

    fun contentName(c: Int): String = when (c) { 0 -> "UNKNOWN"; 1 -> "SPEECH"; 2 -> "MUSIC"; 3 -> "MOVIE"; 4 -> "SONIFICATION"; else -> "content$c" }

    /** «AudioTrack started piid=23 dev=2» from AudioPlaybackConfiguration.toString() (public; uid/pid are anonymised for apps) */
    fun player(desc: String?): String {
        if (desc.isNullOrBlank()) return "?"
        val type = TYPE.find(desc)?.groupValues?.get(1)?.trim()?.removePrefix("android.media.") ?: "?"
        val state = STATE.find(desc)?.groupValues?.get(1) ?: "?"
        val piid = PIID.find(desc)?.groupValues?.get(1)
        val dev = DEVICE.find(desc)?.groupValues?.get(1)
        return buildString {
            append(type).append(' ').append(state)
            if (piid != null) append(" piid=").append(piid)
            if (dev != null) append(" dev=").append(dev)
        }
    }

    fun entry(e: Entry): String = "${usageName(e.usage)}/${contentName(e.contentType)} ${player(e.desc)}"

    /**
     * @param phase «first» (the check that decides whether focus is requested) or «after Nms» (the last check of the focus wait)
     * @param ownEndedAgoMs ms since Velora's own playback ended (‎-1 = never)
     */
    fun line(phase: String, entries: List<Entry>, ownPlayer: Boolean, ownSpeaking: Boolean, speakingFlag: Boolean, ownEndedAgoMs: Long,
             musicActive: Boolean, otherAudible: Boolean): String =
        "precapture playback (§106) $phase: n=${entries.size} {${entries.joinToString("; ") { entry(it) }}} " +
            "own: player=$ownPlayer speaking=$ownSpeaking (tts=$speakingFlag, ended ${if (ownEndedAgoMs < 0) "never" else "${ownEndedAgoMs}ms ago"}) " +
            "musicActive=$musicActive → otherAudible=$otherAudible"
}

// ───────────────────────────────── §107 the capture-source order is logged with its inputs (base order + dead-source memory)

object SourceOrderLog {
    /** @param base the order the rule chose before the dead-source memory, @param dead the memory at that moment, @param result the order used */
    fun line(base: List<Int>, dead: List<Int>, result: List<Int>): String {
        val n = { l: List<Int> -> l.joinToString("/") { MicPolicy.name(it) } }
        val why = if (base == result) "as chosen" else "reordered by the dead-source memory"
        return "order (§107): base=${n(base)} dead=[${dead.joinToString(",") { MicPolicy.name(it) }}] → ${n(result)} ($why)"
    }
}
