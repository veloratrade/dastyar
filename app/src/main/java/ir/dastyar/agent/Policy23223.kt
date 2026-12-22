package ir.dastyar.agent

/**
 * ۲.۳۲.۲۳ (vc113) — first real-phone test of 2.32.22 (Samsung SM-A266B, Android 17, 2026-12-22 20:16–20:18 IRST, owner lock ON with CAM++,
 * 8+12 samples, accept 0.45 / reject 0.33). Owner: «only my voice must drive the conversation». One decision point per rule
 * (docs/specs/policy-rules.md §109–§112), pure logic with table tests `Policy23223Test`.
 */

// ───────────────────────────────── §109 the owner's voice ends the capture, not the room's energy (owner lock ON only)

/**
 * Phone log: session 1 (20:16:26) speech onset at 3980 ms, then 16.3 s of capture (voiced 4.5 s) until the owner long-pressed stop —
 * end-of-speech is energy-based ([EndOfSpeech]) and the voices around the owner kept the level up, so it never fired. Session 2 (20:17:35):
 * after 9.58 s §90 scored the LAST 3 s window as a whole (0.11 «other») and threw the whole capture away with «صدای پس‌زمینه زیاده» although
 * the owner had spoken in it (live subtitle shown).
 *
 * Rule (lock ON, CAM++ only; lock OFF unchanged): while capturing, the last [SEG_MS] of audio is scored against the enrolled profile every
 * [HOP_MS] (whole window, as §90). A window is OWNER (≥ accept), ABSENT (< reject: the owner is not speaking in it) or UNSURE. [decide]:
 *  - the owner was heard in this capture (≥ 1 OWNER window) and the last [GONE_WINDOWS] windows are ABSENT ⇒ OWNER_ENDED: the capture ends
 *    and only the audio up to the end of the last non-ABSENT window (plus, when ABSENT windows came before the owner, from the start of the
 *    first non-ABSENT window) goes on to STT and the voice check;
 *  - the level says «maybe background» (§83), the owner was never heard, no window in the last [BackgroundAudio.WINDOW_MS] is OWNER and the
 *    ABSENT ones outnumber the UNSURE ones (at least 2) ⇒ BACKGROUND (the §83 line, as before);
 *  - otherwise CONTINUE (UNSURE never closes anything; an owner window is never «other»).
 * Evidence (synthetic, ci/emulator/clips voices, CAM++ = the app's model, profile from the 8 CI enrollment sentences, loo 0.83 ⇒ accept 0.45 /
 * reject 0.33 as on the phone; /workspace/work/ev/seg.py): 1.5 s whole windows — owner min 0.58, owner + other at −12/−6 dB min 0.51/0.52,
 * other voices max 0.29/0.38, music max 0.19, مداحی max 0.21; 1.0 s windows overlap (owner min 0.49 vs other 0.37) ⇒ [SEG_MS] 1.5 s.
 * Owner + other at −3 dB continuously: longest ABSENT run while the owner spoke = 2 windows ⇒ [GONE_WINDOWS] = 3 (equal level: runs of 7 —
 * there no voice model can separate them; the energy rules still apply). Command + other voice continuing: the capture ended 1.9–2.4 s after
 * the owner's last word and the cut kept the whole command.
 */
object OwnerTrack {
    const val SEG_MS = 1500
    const val HOP_MS = 500
    const val GONE_WINDOWS = 3
    /** BACKGROUND needs at least this many ABSENT windows in the last 3 s */
    const val BG_MIN_ABSENT = 2

    enum class Seg { OWNER, UNSURE, ABSENT }
    enum class D { CONTINUE, OWNER_ENDED, BACKGROUND }

    /** one scored window: it ends [endMs] after the start of the captured audio */
    data class Mark(val endMs: Long, val score: Double, val seg: Seg)

    /** [keepFromMs]/[keepToMs]: the part of the capture that goes on (OWNER_ENDED only) */
    data class Decision(val d: D, val keepFromMs: Long = 0L, val keepToMs: Long = -1L, val why: String = "")

    /** the enrolled profile's bars and a window scorer (null scorer = lock off / not CAM++ / model missing ⇒ the rule is off) */
    class Scorer(val accept: Double, val reject: Double, val score: (ShortArray) -> Double)

    fun classify(score: Double, accept: Double, reject: Double): Seg? = when {
        score.isNaN() || accept.isNaN() || reject.isNaN() -> null
        score >= accept -> Seg.OWNER
        score < reject -> Seg.ABSENT
        else -> Seg.UNSURE
    }

    /** a new window is due: [audioMs] of audio captured so far, [lastEndMs] end of the last window asked for (‑1 = none) */
    fun due(audioMs: Long, lastEndMs: Long, busy: Boolean): Boolean = !busy && audioMs >= SEG_MS && (lastEndMs < 0 || audioMs - lastEndMs >= HOP_MS)

    fun decide(marks: List<Mark>, levelBackground: Boolean): Decision {
        if (marks.isEmpty()) return Decision(D.CONTINUE)
        val heard = marks.any { it.seg == Seg.OWNER }
        var trailing = 0
        for (i in marks.indices.reversed()) { if (marks[i].seg == Seg.ABSENT) trailing++ else break }
        if (heard && trailing >= GONE_WINDOWS) {
            val lastPresent = marks[marks.size - 1 - trailing]
            val firstPresentIdx = marks.indexOfFirst { it.seg != Seg.ABSENT }
            // ABSENT windows before the owner started (others talking first): start from the first non-ABSENT window
            val from = if (firstPresentIdx >= GONE_WINDOWS) (marks[firstPresentIdx].endMs - SEG_MS).coerceAtLeast(0L) else 0L
            return Decision(D.OWNER_ENDED, from, lastPresent.endMs,
                "owner heard (best ${f2(marks.maxOf { it.score })}), then $trailing windows without the owner (last ${f2(marks.last().score)})")
        }
        if (levelBackground && !heard) {
            val lastEnd = marks.last().endMs
            val win = marks.filter { it.endMs - SEG_MS >= lastEnd - BackgroundAudio.WINDOW_MS }
            val absent = win.count { it.seg == Seg.ABSENT }
            val unsure = win.count { it.seg == Seg.UNSURE }
            if (win.none { it.seg == Seg.OWNER } && absent >= BG_MIN_ABSENT && absent > unsure)
                return Decision(D.BACKGROUND, why = "no owner window in this capture; last ${BackgroundAudio.WINDOW_MS}ms: $absent without the owner, $unsure unsure (${win.joinToString("/") { f2(it.score) }})")
        }
        return Decision(D.CONTINUE)
    }

    /** short log text of the windows (newest last) */
    fun trail(marks: List<Mark>, n: Int = 8): String = marks.takeLast(n).joinToString(" ") { "${it.endMs}:${f2(it.score)}${it.seg.name.first()}" }

    private fun f2(x: Double) = if (x.isNaN()) "—" else "%.2f".format(java.util.Locale.US, x)
}

// ───────────────────────────────── §110 two independent texts with the same command agree, whatever script the app name is in

/**
 * Phone log 20:17:57: live «تلگراممو باز کن.», cloud «Telegram باز کن» — the same command. §102 compared letters only, so the Latin app name
 * made them «disagree»; the second model wrote «تلگرام موباز کو؟», which §102 took («agrees with the independent text»); §7 then found
 * shown=OPEN vs stt=none, asked «منظورت … بود؟» and nothing ran.
 * Rule (one decision point, [agrees], used by §102 [SttSecondOpinion.needed] and [SttSecondOpinion.choose]): two texts agree when
 *  (a) their letters are similar (≥ [SttSecondOpinion.SIMILAR]) after every known app name is written in one canonical (Persian) form
 *      ([AppMatcher.KNOWN]: «Telegram» ≡ «تلگرام»), or
 *  (b) they carry the same non-empty command intent ([TurnIntent]) about the same named app.
 * And [SttSecondOpinion.choose] keeps the first text whenever it agrees with an independent text, so a second opinion can never replace two
 * agreeing texts with a text that has no command.
 */
object SttAgree {
    /** canonical (Persian) name for each known app package, from [AppMatcher.KNOWN] (first non-ASCII key of the package) */
    private val canonByPkg: Map<String, String> by lazy {
        val m = LinkedHashMap<String, String>()
        for ((k, v) in AppMatcher.KNOWN) { val p = v.firstOrNull() ?: continue; if (k.any { it.code > 127 } && p !in m) m[p] = k }
        m
    }
    /** app names of at least this many letters are recognised inside a word («تلگراممو» ⇒ تلگرام); shorter ones («بله», «شاد») only whole */
    const val MIN_PREFIX = 4

    /** the package a token names, or null */
    fun appOf(token: String): String? {
        val n = AppMatcher.norm(token)
        if (n.isEmpty()) return null
        AppMatcher.KNOWN[n]?.firstOrNull()?.let { return it }
        if (n.length < MIN_PREFIX) return null
        val k = AppMatcher.KNOWN.keys.filter { it.length >= MIN_PREFIX && n.startsWith(it) }.maxByOrNull { it.length } ?: return null
        return AppMatcher.KNOWN[k]?.firstOrNull()
    }

    /** every word that is exactly a known app name in Latin letters is written as its canonical Persian name */
    fun canonical(text: String): String = text.split(' ').joinToString(" ") { w ->
        val n = AppMatcher.norm(w)
        if (n.isNotEmpty() && n.all { it.code < 128 }) AppMatcher.KNOWN[n]?.firstOrNull()?.let { canonByPkg[it] } ?: w else w
    }

    /** the apps the text names (packages) */
    fun apps(text: String): Set<String> = VoiceText.normFa(text).split(' ').mapNotNull { appOf(it) }.toSet()

    fun agrees(a: String?, b: String?, wake: String): Boolean {
        val ka = SttSecondOpinion.key(canonical(a.orEmpty()), wake)
        val kb = SttSecondOpinion.key(canonical(b.orEmpty()), wake)
        if (ka.isEmpty() || kb.isEmpty()) return false
        if (SttSecondOpinion.similarity(ka, kb) >= SttSecondOpinion.SIMILAR) return true
        val ia = TurnIntent.of(a.orEmpty()).wanted; val ib = TurnIntent.of(b.orEmpty()).wanted
        if (ia.isEmpty() || ia != ib) return false
        val pa = apps(a.orEmpty()); val pb = apps(b.orEmpty())
        return pa.isNotEmpty() && pa == pb
    }
}

// ───────────────────────────────── §111 a long clip with the owner in one part is judged on the owner's part

/**
 * Phone log 20:18:20: a 16.9 s answer with people talking around the owner scored 0.27 as a whole (REJECTED); its halves scored 0.37/0.17
 * («mixed»). Rule (one decision point, [decide]): a REJECTED long clip is cut into [WINDOW_MS] windows (at most [MAX_WINDOWS]) and scored
 * per window. If a window reaches accept and the owner opens the turn (window 0 or 1 is ≥ accept: the person who was asked is the one who
 * answers), the windows ≥ accept are joined and scored again; that score decides the verdict (VERIFIED only if it reaches accept).
 * Otherwise the whole-clip verdict stays (with §8's «mixed» flag as before).
 */
object MixedOwner {
    const val WINDOW_MS = 1500
    const val MAX_WINDOWS = 20
    const val OPEN_WINDOWS = 2

    data class Pick(val use: Boolean, val windows: List<Int>, val why: String)

    fun decide(scores: List<Double>, accept: Double): Pick {
        val own = scores.indices.filter { !scores[it].isNaN() && scores[it] >= accept }
        if (own.isEmpty()) return Pick(false, emptyList(), "no window reaches accept")
        if (own.first() >= OPEN_WINDOWS) return Pick(false, own, "the owner does not open the turn (first owner window #${own.first()})")
        return Pick(true, own, "owner windows ${own.joinToString(",")} of ${scores.size}")
    }
}

// ───────────────────────────────── §112 a cached line shorter than the track buffer starts at once

/**
 * Phone log: cached «جانم؟» «quick line local finished after 2462ms», «بله؟» 2279 ms ⇒ hit→listening ≈ 2.95 s. CI run 51033414792 API 34
 * logcat: the cached «جانم؟» was 19680 frames (0.82 s, «stop(153): called with 19680 frames delivered») in a 24000-frame track
 * («frameCount 24000»), AudioFlinger «BUFFER TIMEOUT: remove(125) from active list» 0.57 s after the start and the line «finished» after
 * 2343 ms = 0.82 s + the 1.5 s PlaybackWait margin; a cached line longer than the buffer finished on time (79440 frames, 3.31 s → 3368 ms).
 * A streaming AudioTrack does not start until its buffer is filled (start threshold = buffer size), so a line shorter than the buffer sat
 * silent until the wait gave up and stop() drained it. Rule ([padBytes]): the written stream is padded with silence up to the buffer size;
 * the end of the line is still judged on the line's own frames.
 */
object ShortClipStart {
    fun padBytes(clipBytes: Int, bufferBytes: Int): Int = if (clipBytes <= 0 || bufferBytes <= 0 || clipBytes >= bufferBytes) 0 else (bufferBytes - clipBytes) and 1.inv()
}
