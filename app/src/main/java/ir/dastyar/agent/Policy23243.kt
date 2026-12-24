package ir.dastyar.agent

/**
 * 2.32.43 — docs/specs/policy-rules.md §141 (false wakes), table test Policy23243Test (+ the recorded Vosk corpus test WakeCorpusTest).
 *
 *  §141 [WakeTrust.decide]  which stage-1 (Vosk) wake hits may act before the cloud name check: beep + orb at the hit, the bare-name greeting
 *                           with no cloud check, and «the cloud lost the name but the Vosk command matches» acceptance. Every other hit is
 *                           silent until the cloud transcript has the name.
 */

// ───────────────────────────────── §141 a stage-1 hit is trusted only when it cannot be everyday speech

/**
 * Owner 2026-12-24 12:21: «it turns on by itself without being called» (phone, 2.32.39/2.32.40, wake sensitivity 100).
 *
 * Evidence (offline, the app's own wake model vosk-model-small-fa-0.42 with maxAlternatives 7, the app's WakeMatcher.spot rules ported
 * 1:1, synthetic CI voices; corpus /workspace/work/wakeneg, recorded outputs in app/src/test/resources/wake_corpus.json):
 *  - the model has no word «ولورا»: the real name comes out as everyday words — «و لورا» (ganji), «و نورا»/«و لورا» (amir), «ولی او را»/
 *    «وی او را» (gyro); stage 1 accepts the joined forms («و»+«لورا», «ولی»+«و»+«را» = «ولیورا» ∈ the accepted spellings);
 *  - so everyday Persian is a stage-1 hit too: «ولی او را ندیدم» → Vosk «ولی و را ندیده‌ام» (guess #2), «و لورا رفت» (guess #1),
 *    a TV monologue «… و لورا با دوستانش به سفر رفت بچه‌ها ولی اونا رو …» (guess #2): 8 of 156 negative clips (TV speech, similar words,
 *    music, مداحی, with and without music under them) hit stage 1 at sensitivity 60 and 100;
 *  - a hit with the name in guess #1 of a final result counted as «confident» (2.32.1 strongHit): beep + orb at once (§26), the bare
 *    name greeted with NO cloud check at all (2.32.2 FastWake), and when the cloud transcript lacked the name a matching Vosk command was
 *    still accepted (2.27.1 decideWithVosk) — a stage-1 false hit became an audible wake that nothing re-checked.
 * Root cause: stage-1 confidence was «the name is in the best guess», but for this model the best guess for the name IS a sequence of
 * everyday words; the context that tells a call from speech (anything said just before, words before the name, other audio playing,
 * a name made only of function words) was not used.
 *
 * Rule (one decision point): a hit is TRUSTED only when ALL hold — final result; the name in guess #1; not an energy-forced result; no
 * playback; the name opens the utterance (no recognised word before it); nothing recognised in the [QUIET_BEFORE_MS] before the utterance
 * (a call starts after a pause; TV and conversation do not); and the matched name is not made only of everyday function words
 * ([EVERYDAY], e.g. «ولی و را»). Untrusted hits keep everything else: the capture, the pause of music to hear the command, the cloud name
 * check that confirms the name — they only stay silent until the cloud transcript has it, and never take the «Vosk command matches»
 * shortcut. Real wakes are not dropped (the cloud check accepts them, as for every weak hit since 2.32.10); the cost is the instant beep/
 * greeting for a name said right after other speech or over playback.
 */
object WakeTrust {
    /** nothing recognised for this long before the utterance that holds the name */
    const val QUIET_BEFORE_MS = 1500L

    /** everyday function words; a stage-1 name made only of these is ordinary speech («ولی و را» = «ولی او را») */
    val EVERYDAY = setOf("و", "ولی", "او", "را", "رو", "اون", "اونو", "وی", "ول", "لو", "ور", "اورا", "ورا", "وا", "یا")

    enum class Form { SINGLE, SPLIT, SPLIT_EVERYDAY }

    /** form of the matched name tokens (from [WakeMatcher.nameTokens]); null when there is no match */
    fun form(nameTokens: List<String>): Form? = when {
        nameTokens.isEmpty() -> null
        nameTokens.size == 1 -> Form.SINGLE
        nameTokens.all { it in EVERYDAY } -> Form.SPLIT_EVERYDAY
        else -> Form.SPLIT
    }

    data class In(
        val final: Boolean,
        /** 0-based guess that holds the name; -1 = a partial result */
        val guess: Int,
        val form: Form?,
        /** recognised words before the name in that guess */
        val wordsBefore: Int,
        val playback: Boolean,
        /** ms from the last recognised words to the start of this utterance; null = none since the listener started */
        val quietBeforeMs: Long?,
        val forced: Boolean = false,
    )

    data class Out(val trusted: Boolean, val why: String)

    fun decide(i: In): Out {
        val no = when {
            !i.final -> "partial result"
            i.forced -> "energy-forced result"
            i.guess < 0 -> "fuzzy or playback-variant match"
            i.guess != 0 -> "name in guess #${i.guess + 1}, not #1"
            i.form == null -> "no name match"
            i.playback -> "other audio playing"
            i.form == Form.SPLIT_EVERYDAY -> "name made only of everyday words"
            i.wordsBefore > 0 -> "${i.wordsBefore} word(s) before the name"
            i.quietBeforeMs != null && i.quietBeforeMs < QUIET_BEFORE_MS -> "speech ${i.quietBeforeMs}ms before (< ${QUIET_BEFORE_MS}ms)"
            else -> null
        }
        return if (no == null) Out(true, "final, guess #1, ${i.form!!.name.lowercase()}, nothing before, quiet ${i.quietBeforeMs?.let { "${it}ms" } ?: "since start"}")
        else Out(false, no)
    }

    /** words the cloud writes for ordinary speech that stage 1 joins into the name («و لورا», «ولی و را») */
    val SIMILAR = setOf("لورا", "فلورا", "ولی", "لاورا", "laura", "flora", "nora", "نورا")

    /**
     * The cloud transcript did not have the name ([verifyWhy] != null) and wrote an everyday word where stage 1 found it: «similar word …»,
     * or the name only as several words one of which is such a word («و لورا رفت»). The CI wake fixture shows the cloud writes the real
     * name as one word («ولورا ساعت چنده؟», runs 51438520436 / 51531892552), so this is ordinary speech, never «confident».
     */
    fun cloudHeardSimilar(verifyWhy: String?, transcript: String = ""): Boolean {
        if (verifyWhy == null) return false
        if (verifyWhy.startsWith("similar word")) return true
        return verifyWhy.startsWith("split") && WakeMatcher.tokens(transcript).any { it in SIMILAR }
    }

    /** the gap between the last recognised words and the start of the utterance that ended now ([utterMs] long); never negative */
    fun quietBefore(nowMs: Long, utterMs: Long, lastWordsAtMs: Long): Long? =
        if (lastWordsAtMs <= 0L) null else (nowMs - utterMs - lastWordsAtMs).coerceAtLeast(0L)

    /**
     * One line for the voice log and the problem reports: why stage 1 fired and what it was allowed to do. Never the words heard (only
     * counts, guess numbers, the name form and levels), so it can go into automatic reports (§131).
     */
    fun line(i: In, o: Out, alts: Int, sensitivity: Int, owner: String): String =
        "WAKE ${if (o.trusted) "trusted" else "untrusted"} (${o.why}) · ${if (i.final) "final" else "partial"} guess #${i.guess + 1}/$alts " +
            "form=${i.form?.name?.lowercase() ?: "—"} before=${i.wordsBefore} quiet=${i.quietBeforeMs?.let { "${it}ms" } ?: "—"} playback=${i.playback} " +
            "sens=$sensitivity owner=$owner → ${if (o.trusted) "beep/orb now" else "silent until the cloud name check confirms"}"
}
