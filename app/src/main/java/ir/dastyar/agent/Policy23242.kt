package ir.dastyar.agent

/**
 * 2.32.42 — transport dropouts measured on the API 30 emulator microphone (runs 51465736903 and 51476800255), owner-approved rule.
 * NOT the root cause of the §109 failure on API 30: CI run 51531892552 (this rule active, every run removed) still failed §109 — see
 * docs/specs/policy-rules.md §140 (2.32.43 correction) and §142. Table test Policy23242Test.
 *
 *  §140 [DigitalGap.strip]  transport dropouts (short runs of exact digital zeros) are not sound: they are removed before every
 *                           voiceprint (CAM++) and before the cloud transcription audio.
 */

// ───────────────────────────────── §140 transport dropouts are not sound

/**
 * Evidence (CI artifacts, every API 30 run compared, green and red): the API 30 emulator microphone delivers the injected clip with one
 * run of EXACT digital zeros of ≈ 14.5 ms (13.7–14.9) every ≈ 61 ms — 63–64 runs, 23–24 % of the samples, in every wake STT dump of runs
 * 51375181717, 51400856659, 51438520436 (green) and 51465736903, 51476800255 (red); the samples between the runs are the clip itself,
 * contiguous (block correlation 0.95–0.999 once the runs are taken out, constant offset; the content is delayed, not lost, ≈ 1.35×
 * stretch). API 34's HAL inserts 16 ms of digital zeros the same way when «pcm_readi was late delivering frames». An acoustic microphone
 * never gives ≥ 3 ms of exact zeros (its own noise floor is ≥ 1 LSB), so such a run is a gap in the transport, not a pause.
 *
 * 2.32.43 correction: the 2.32.42 text below called this «the root cause»; the CI check of that prediction refuted it for §109 (run
 * 51531892552: owner windows 0.10–0.48 with every run removed). The API 30 wake dump of run 51531892552 (ci/emulator/turn_dump_check.py) also shows that at each run the emulator REPEATS
 * ≈ 1.4 ms of the clip (the next segment starts ≈ 23 samples before the previous one ended), so removing the run leaves a small splice.
 * The rule stays (owner-approved): exact-zero runs are not sound, and a phone microphone never produces them (same array returned).
 *
 * Original 2.32.42 hypothesis: these runs went straight into the voiceprint model — [SherpaSpeaker.embedWhole] (§109 owner-track windows, §90) uses no
 * frame selection, and [SpeechSpan.voiced] keeps them (its ±3-frame hang around the 10 ms speech frames covers a 14.5 ms gap) — and into
 * the cloud STT audio ([AudioCapture.wavForStt]). A 16 Hz chopping pattern is shared by every voice that passed through the same channel
 * (the enrolment too), so CAM++ scores every voice toward the middle: offline, with the app's model file and the CI clips (scripts
 * /workspace/work/sim109): the owner's best mixed §109 window (owner + other voice at −9 dB) min 0.66 clean → 0.50 with the API 30 gaps
 * (accept 0.45; CI measured 0.47–0.59 when green and below 0.45 in run 51476800255, where the owner track never started and the capture
 * ran 13.4 s past the owner to «silence»), while other voices rose (other-voice windows max 0.30 → 0.41, a stranger's turn 0.14 → 0.25).
 * The same gaps turned «لطفاً ساعت…» into «لوفتانزا» / «لوت فان…» / «روز هم…» in the cloud STT (every §109 text failure on API 30 since
 * 2.32.24 is the OWNER's sentence misheard, not the other voice); an offline recogniser shows the same («دوز فن ساد», «لوز هم ساد») and
 * hears «لطفاً سات رو به هم بگو» again once the runs are removed. With the runs removed the windows come back (owner min 0.65, other-voice
 * max 0.33, stranger 0.08).
 *
 * Rule (one decision point): a run of exact zeros of [MIN_RUN]…[MAX_RUN] samples (3–40 ms at 16 kHz) is removed. Longer digital silence
 * (a muted source, a phone's noise gate between words) is kept as it was: it is a real pause, removing it would join words for the STT.
 * Audio without such runs (every normal phone capture) is returned unchanged — the same array, so nothing differs on a clean microphone.
 * Thresholds, accept/reject bars, the owner lock and the §109 decision are unchanged.
 */
object DigitalGap {
    /** shortest run removed: 3 ms at 16 kHz (a live microphone never gives this many exact zeros in a row) */
    const val MIN_RUN = 48
    /** longest run removed: 40 ms (two HAL inserts of 16 ms + slack; API 30 runs are ≤ 15 ms). Longer = a real digital pause, kept */
    const val MAX_RUN = 640

    data class Stats(val runs: Int, val samples: Int)

    /** the runs [strip] would remove */
    fun stats(pcm: ShortArray, minRun: Int = MIN_RUN, maxRun: Int = MAX_RUN): Stats {
        var runs = 0; var samples = 0; var i = 0
        while (i < pcm.size) {
            if (pcm[i].toInt() != 0) { i++; continue }
            var j = i
            while (j < pcm.size && pcm[j].toInt() == 0) j++
            val n = j - i
            if (n in minRun..maxRun) { runs++; samples += n }
            i = j
        }
        return Stats(runs, samples)
    }

    /** [pcm] without its transport gaps; the same array when there is none */
    fun strip(pcm: ShortArray, minRun: Int = MIN_RUN, maxRun: Int = MAX_RUN): ShortArray {
        val st = stats(pcm, minRun, maxRun)
        if (st.runs == 0) return pcm
        val out = ShortArray(pcm.size - st.samples)
        var o = 0; var i = 0
        while (i < pcm.size) {
            if (pcm[i].toInt() != 0) { out[o++] = pcm[i++]; continue }
            var j = i
            while (j < pcm.size && pcm[j].toInt() == 0) j++
            val n = j - i
            if (n !in minRun..maxRun) { System.arraycopy(pcm, i, out, o, n); o += n }
            i = j
        }
        return out
    }

    /** 16-bit little-endian PCM bytes: same rule; the same array when there is no gap */
    fun stripBytes(pcm: ByteArray, minRun: Int = MIN_RUN, maxRun: Int = MAX_RUN): ByteArray {
        val sh = ShortArray(pcm.size / 2) { ((pcm[2 * it].toInt() and 0xff) or (pcm[2 * it + 1].toInt() shl 8)).toShort() }
        val st = strip(sh, minRun, maxRun)
        if (st === sh) return pcm
        val out = ByteArray(st.size * 2)
        for (k in st.indices) { out[2 * k] = (st[k].toInt() and 0xff).toByte(); out[2 * k + 1] = (st[k].toInt() shr 8).toByte() }
        return out
    }
}
