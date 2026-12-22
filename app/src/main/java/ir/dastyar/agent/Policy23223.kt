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
 *  - the owner was heard in this capture (≥ 1 OWNER window), the last [GONE_WINDOWS] windows are ABSENT and the newest window is quiet
 *    against the owner's own level ([levelDropped], 2.32.23 after run 51118257801) ⇒ OWNER_ENDED: the capture ends
 *    and only the audio up to the end of the last kept window (not ABSENT, or as loud as the owner) — and, when ≥ 3 ABSENT quiet windows came
 *    before the owner, from the start of the first kept window — goes on to STT and the voice check;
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
    /**
     * OWNER_ENDED also needs the LEVEL to say the owner stopped: the newest window's level ≤ [LEVEL_FRAC] × the owner's level (median of the
     * OWNER windows' levels). Run 51118257801 API 34: the owner's command mixed with the other voice scored 0.18/0.15/0.10 («absent») WHILE the
     * owner was speaking (the capture was cut at 1.5 s, STT «لوفت‌هانس رو برام...»); API 30 also scored 0.30/0.29/0.15 there. A voice score
     * of a mixture cannot say «the owner is silent»; the owner's own loudness can. CI clip: owner windows −22.2…−22.9 dBFS (p75 of 20 ms
     * frames), other voice alone −29…−31 dBFS ⇒ −6 dB.
     */
    const val LEVEL_FRAC = 0.5

    enum class Seg { OWNER, UNSURE, ABSENT }
    enum class D { CONTINUE, OWNER_ENDED, BACKGROUND }

    /** one scored window: it ends [endMs] after the start of the captured audio; [level] = p75 of its 20 ms frame RMS ([level]) */
    data class Mark(val endMs: Long, val score: Double, val seg: Seg, val level: Double = Double.NaN)

    /** p75 of the 20 ms frame RMS of a 16 kHz window */
    fun level(pcm: ShortArray): Double {
        val n = pcm.size / 320
        if (n == 0) return Double.NaN
        val r = DoubleArray(n) { f -> var e = 0.0; for (i in 0 until 320) { val v = pcm[f * 320 + i].toDouble(); e += v * v }; Math.sqrt(e / 320) }
        r.sort()
        return r[((n * 3) / 4).coerceAtMost(n - 1)]
    }

    /** the owner's level: median level of the OWNER windows (NaN = none known) */
    fun ownerLevel(marks: List<Mark>): Double {
        val own = marks.filter { it.seg == Seg.OWNER && !it.level.isNaN() }.map { it.level }.sorted()
        return if (own.isEmpty()) Double.NaN else own[own.size / 2]
    }

    /** the newest window is quiet against the owner's own level (unknown levels ⇒ false: never cut on a guess) */
    fun levelDropped(marks: List<Mark>): Boolean {
        val own = ownerLevel(marks)
        val last = marks.lastOrNull()?.level ?: Double.NaN
        if (own.isNaN() || last.isNaN()) return false
        return last <= LEVEL_FRAC * own
    }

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
        if (heard && trailing >= GONE_WINDOWS && levelDropped(marks)) {
            val lastPresent = marks[marks.size - 1 - trailing]
            // a window is kept when the voice does not exclude the owner OR its level is the owner's (a mixed window can score «absent»
            // while the owner speaks — run 51118257801): the cut never removes loud audio
            val bar = LEVEL_FRAC * ownerLevel(marks)
            fun keep(m: Mark) = m.seg != Seg.ABSENT || m.level.isNaN() || m.level > bar
            val lastKept = marks.indexOfLast { keep(it) }
            val firstKept = marks.indexOfFirst { keep(it) }
            val to = maxOf(lastPresent.endMs, if (lastKept >= 0) marks[lastKept].endMs else 0L)
            // ABSENT and quiet windows before the owner started (others talking first): start from the first kept window
            val from = if (firstKept >= GONE_WINDOWS) (marks[firstKept].endMs - SEG_MS).coerceAtLeast(0L) else 0L
            return Decision(D.OWNER_ENDED, from, to,
                "owner heard (best ${f2(marks.maxOf { it.score })}), then $trailing windows without the owner (last ${f2(marks.last().score)}) and the level fell to ${db(marks.last().level)} (owner ${db(ownerLevel(marks))})")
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
    fun trail(marks: List<Mark>, n: Int = 10): String = marks.takeLast(n).joinToString(" ") { "${it.endMs}:${f2(it.score)}${it.seg.name.first()}/${db(it.level)}" }

    private fun f2(x: Double) = if (x.isNaN()) "—" else "%.2f".format(java.util.Locale.US, x)
    /** dBFS of a 16-bit RMS */
    private fun db(x: Double) = if (x.isNaN() || x <= 0) "—" else "%.0f".format(java.util.Locale.US, 20 * Math.log10(x / 32768.0))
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
