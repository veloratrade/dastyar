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
 *  - the owner was heard in this capture (≥ 1 OWNER window) and the last [GONE_WINDOWS] windows show the owner GONE ([gone]: not OWNER and
 *    ≤ [LEVEL_FRAC] × the owner's own level; 2.32.23 after runs 51118257801 and 51133203104) ⇒ OWNER_ENDED: the capture ends and only the
 *    audio up to the end of the last window that does not show the owner gone — and, when ≥ 3 such windows came before the owner, from the
 *    start of the first one that does not — goes on to STT and the voice check;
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
     * A window shows the owner GONE ([gone], the one decision point of the end and of the cut) when it is not an OWNER window AND its level is
     * ≤ [LEVEL_FRAC] × the owner's level (median of the OWNER windows' levels). Why both:
     *  - the voice score alone: run 51118257801 API 34 scored the owner's command mixed with the other voice 0.18/0.15/0.10 («absent») WHILE
     *    the owner spoke (cut at 1.5 s); API 30 0.30/0.29/0.15 there. A mixed window's score cannot say «the owner is silent»; the owner's loudness can.
     *  - ABSENT only + 0.5 (f09db69): run 51133203104 API 30 — the other voice alone scored 0.34/0.36 (UNSURE) between absent windows and its
     *    level was only −4…−6 dB under the owner (−27…−29 vs −23), so the end came 7.2 s after the owner's last word and the kept part ran to
     *    an UNSURE window of the other voice (STT live text = the other voice, voice check 0.40 ⇒ ask again).
     * CI clip cmd_bg_other_owner (p75 of 20 ms frames, 1.5 s windows): owner windows −21.7…−23.0 dBFS (median −22.6, so ≥ −1 dB), the other
     * voice alone −27.4…−32.1 (−4.8…−9.5 dB), the window holding the owner's last 1.0 s −25.0 (−2.4 dB); API 34 run 51133203104 mixed windows
     * −17 vs owner −16. −3 dB sits between the owner (≥ −1 dB) and the other voice alone (≤ −4.8 dB) with ≈ 2 dB on each side.
     */
    const val LEVEL_FRAC = 0.71

    enum class Seg { OWNER, UNSURE, ABSENT }
    enum class D { CONTINUE, OWNER_ENDED, BACKGROUND }

    /** one scored window: it ends [endMs] after the start of the captured audio; [level] = p75 of its 20 ms frame RMS ([level]) */
    data class Mark(val endMs: Long, val score: Double, val seg: Seg, val level: Double = Double.NaN)

    /**
     * 2.32.44 §142 root cause of the intermittent §109 failure on API 30 (runs 51476800255, 51531892552 red; 51549762376 green by margin):
     * the window was the last [SEG_MS] of CAPTURE time. The API 30 emulator delivers the injected audio ≈ 1.43× slower than real time and
     * fills the shortfall with digital-zero runs (§140; 24 % of owner_bg_lock1's 6.58 s, which held only 4.6 s of the clip), and §140 strips
     * them before CAM++ — so every «1.5 s» window carried only 1.05–1.17 s of speech (SttDump cam.txt, run 51549762376). CAM++ on ≈ 1.1 s
     * of the owner mixed with the −9 dB other voice is unstable: the owner's own windows fell to 0.15/0.22/0.18 («absent») in the middle of
     * his sentence (app vectors = python CAM++ on the same inputs, cos 0.9999; the same clip ranges as clean 1.5 s windows score 0.45–0.66),
     * which is the «owner windows 0.10–0.48, turn 0.31, STT = other voice» of the red runs. Offline with the app's model on the dumped
     * capture, a window of the last 1.5 s of sound keeps the owner present to his end (…0.60O 0.44U 0.53O 0.48O, then 0.03/0.05/0.07 once
     * he stops) instead of 0.15A/0.22A/0.18A mid-sentence; red run 51554892505 the same (3000:0.40U 3500:0.28A → 0.68O 0.22A 0.59O…).
     * [window] = the last [SEG_MS] of [pcm] after [DigitalGap.strip] = the CAM++ input of each window; a source with no transport gap (every
     * phone, API 34/35) gets exactly the old window. The window's level ([level], the «gone» test, the kept range), accept/reject, hop and
     * the decision are unchanged: they still use the capture-time window (a sound-time level ends the capture ≈ 0.6 s later on API 30 and
     * keeps that much more of the other voice alone — offline on both dumps).
     */
    const val LOOKBACK_MS = 3 * SEG_MS

    fun window(pcm: ShortArray): ShortArray {
        val s = DigitalGap.strip(pcm)
        val n = SEG_MS * 16
        return if (s.size <= n) s else s.copyOfRange(s.size - n, s.size)
    }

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

    /** §109 one decision point: the window shows the owner gone (not OWNER and quiet against the owner's own level); unknown levels ⇒ false
     *  (never cut on a guess) */
    fun gone(m: Mark, ownerLevel: Double): Boolean =
        m.seg != Seg.OWNER && !m.level.isNaN() && !ownerLevel.isNaN() && m.level <= LEVEL_FRAC * ownerLevel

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
        val own = ownerLevel(marks)
        var trailing = 0
        for (i in marks.indices.reversed()) { if (gone(marks[i], own)) trailing++ else break }
        if (heard && trailing >= GONE_WINDOWS) {
            // kept: every window that does not show the owner gone (OWNER, or loud = maybe the owner mixed with others) — the cut never removes
            // loud audio and never keeps a quiet non-owner window (run 51133203104 kept an UNSURE window of the other voice)
            val lastKept = marks.size - 1 - trailing
            val firstKept = marks.indexOfFirst { !gone(it, own) }
            val to = marks[lastKept].endMs
            // windows showing the owner gone before the owner started (others talking first): start from the first kept window
            val from = if (firstKept >= GONE_WINDOWS) (marks[firstKept].endMs - SEG_MS).coerceAtLeast(0L) else 0L
            return Decision(D.OWNER_ENDED, from, to,
                "owner heard (best ${f2(marks.maxOf { it.score })}), then $trailing windows without the owner at ≤ ${db(LEVEL_FRAC * own)} (last ${f2(marks.last().score)} at ${db(marks.last().level)}; owner ${db(own)})")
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

    /**
     * 2.32.45 §143 the cloud STT hears the owner's part only. Run 51566923607 API 30 owner_bg_lock1 (SttDump): §109 kept 0–5500 ms
     * (marks 1500:0.54O 2000:0.67O 2500:0.49O 3000:0.24A 3500:0.38U 4000:0.35U 4500:0.47O 5000:0.48O 5500:0.44U, then 3 «gone»), the owner's
     * speech ended at 3.69 s, and the STT wrote the other voice that filled the rest of the kept part. The kept range is the voice check's
     * input and stays as it is; the STT input ([sttSpan]) additionally drops the A/U windows after the owner's LAST OWNER window: it ends
     * [STT_PAD_MS] after that window's end (or after [ownerEndMs] + pad when a later owner end is known), never later than the kept end and
     * never earlier than the kept start. Unsure ⇒ the whole kept span: no OWNER window, no window after the last OWNER one, an unknown kept
     * range, or a span shorter than [STT_MIN_MS]. It never cuts real command speech: an OWNER window ends after the owner's last word, and
     * the pad is ≥ 300 ms after it. The gone tail is already outside the kept range (§109 [decide]).
     */
    const val STT_PAD_MS = 300L
    const val STT_MIN_MS = 1000L

    /**
     * 2.32.45 §143 end rule from the owner's energy (offline: /workspace/work/gemclips an3.py, results_rules.json, rule «E0.35/300»):
     * end = min([sttSpan]'s window end, max(last OWNER window end − [STT_O_BACK_MS], [energyEnd] + [STT_E_TAIL_MS])), where [energyEnd]
     * is the end of the last 20 ms frame inside the kept range whose RMS ≥ [STT_E_FRAC] × the owner's level ([ownerLevel], the median
     * OWNER window level). The start is never moved. Missing inputs (no pcm, no OWNER window in the kept range, unknown owner level, no
     * frame that loud) ⇒ the window end alone (as an3.py); a span shorter than [STT_MIN_MS] ⇒ the whole kept span.
     */
    const val STT_E_FRAC = 0.35
    const val STT_E_TAIL_MS = 300L
    /** last OWNER window end − 1000 ms = the last OWNER window's start + 500 ms: the owner spoke at least that far */
    const val STT_O_BACK_MS = 1000L

    /** end (ms) of the last 20 ms frame of 16 kHz [pcm] (capture start = 0) inside [keep] whose RMS ≥ [frac] × [ownerLevel]; ‑1 = none */
    fun energyEnd(pcm: ShortArray, keep: Pair<Long, Long>, ownerLevel: Double, frac: Double = STT_E_FRAC): Long {
        if (ownerLevel.isNaN() || ownerLevel <= 0.0) return -1L
        val n = pcm.size / 320
        val lo = (keep.first / 20).toInt().coerceAtLeast(0)
        val hi = minOf(n.toLong(), keep.second / 20).toInt()
        val bar = frac * ownerLevel
        for (f in hi - 1 downTo lo) {
            var e = 0.0
            for (i in 0 until 320) { val v = pcm[f * 320 + i].toDouble(); e += v * v }
            if (Math.sqrt(e / 320) >= bar) return (f + 1) * 20L
        }
        return -1L
    }

    /** the part of the capture that goes to STT, inside [keep] (from, to) ms; [ownerEndMs] = a known end of the owner's speech (‑1 = unknown);
     *  [pcm] = the whole capture (16 kHz, from capture start) for the energy end rule (null ⇒ window rule only) */
    fun sttSpan(marks: List<Mark>, keep: Pair<Long, Long>, ownerEndMs: Long = -1L, pcm: ShortArray? = null): Pair<Long, Long> {
        val (from, to) = keep
        if (to <= from || from < 0) return keep
        val cur = windowSpan(marks, keep, ownerEndMs)
        if (pcm == null) return cur
        val lastOwner = marks.lastOrNull { it.endMs in (from + 1)..to && it.seg == Seg.OWNER } ?: return cur
        val e = energyEnd(pcm, keep, ownerLevel(marks))
        if (e < 0) return cur
        var end = minOf(cur.second, maxOf(lastOwner.endMs - STT_O_BACK_MS, e + STT_E_TAIL_MS))
        if (ownerEndMs >= 0) end = maxOf(end, minOf(ownerEndMs + STT_PAD_MS, cur.second))
        if (end - from < STT_MIN_MS) return keep
        return from to end
    }

    /** the window rule: [STT_PAD_MS] after the last OWNER window in [keep] (or after [ownerEndMs]); unsure ⇒ [keep] */
    private fun windowSpan(marks: List<Mark>, keep: Pair<Long, Long>, ownerEndMs: Long): Pair<Long, Long> {
        val (from, to) = keep
        val inKeep = marks.filter { it.endMs in (from + 1)..to }
        val lastOwner = inKeep.indexOfLast { it.seg == Seg.OWNER }
        if (lastOwner < 0 || lastOwner == inKeep.size - 1) return keep
        var end = inKeep[lastOwner].endMs + STT_PAD_MS
        if (ownerEndMs >= 0) end = maxOf(end, ownerEndMs + STT_PAD_MS)
        end = end.coerceAtMost(to)
        if (end >= to || end - from < STT_MIN_MS) return keep
        return from to end
    }

    /** log text of the windows (newest last). 2.32.42: every window of a capture (≤ 59 in the 30 s maximum); the old last-24 cut hid the
     *  windows of the owner's own speech in a 16 s capture (run 51476800255: logged from 4000 ms, the decisive 1500–3500 ms were lost) */
    fun trail(marks: List<Mark>, n: Int = 60): String = marks.takeLast(n).joinToString(" ") { "${it.endMs}:${f2(it.score)}${it.seg.name.first()}/${db(it.level)}" }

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
