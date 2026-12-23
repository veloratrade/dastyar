package ir.dastyar.agent

/**
 * 2.32.39 — rules from the first phone test of 2.32.38 (owner's «کپی گزارش صدا», 2026-12-23 21:03–21:05, Samsung SM-A266B, Android 17).
 * docs/specs/policy-rules.md §126–§128, table test Policy23239Test. (§125 stays reserved for chain postconditions.)
 *
 *  §126 [OwnMusicDuckScope.allowed]  which capture may duck Velora's own player before a word is understood.
 *  §127 [BrowserDownload.decide]     which file in Download is this task's browser download (await_download / GoalGate evidence).
 *  §128 [ShownText.display]          what the screen shows for the user's turn: their live (raw) words, never the AI-corrected text.
 */

// ───────────────────────────────── §126 own-music ducking only where speech is expected

/**
 * Phone log 2.32.38 21:05:00–21:05:18: the wake listener ran under Velora's own playback, nobody spoke, and the music still went
 * −15 dB for 4 s, back to full, −15 dB again («own music ducked −15dB (near-end voice +8.5dB over the echo baseline) ERLE≈6.1dB» at
 * 21:05:05.493 and 21:05:14.185). The owner hears it as volume pumping. Third round of the same symptom (2.32.10 §12, 2.32.11 §24,
 * 2.32.28 §117 latch after 2 false ducks): the near-end detector is an energy ratio (AEC output ÷ reference) and with ERLE 6–8 dB at
 * media volume 15/15 the music's own residual echo (speaker non-linearity on loud passages) crosses the +6 dB trigger; §117 only
 * bounded it to 2 dips per wake capture, and a new wake capture (own player started/stopped, every session end) starts the count again.
 * Root cause: a speculative duck runs on the one listener that listens for minutes to music with nobody talking, where no speech is
 * expected and nothing can confirm it before the name. Rule: only a conversation turn capture (the user was just asked / a follow-up
 * window of a few seconds, where speech is expected) may duck the own player before a word is recognized. The wake listener never
 * does; the wake HIT itself still pauses the music (unchanged), and AEC still cleans the wake microphone (unchanged).
 */
object OwnMusicDuckScope {
    /** The capture tags of [OwnAecTap]: "wake", "turn", "barge", "barge-tts". One decision point. */
    fun allowed(tag: String): Boolean = tag == "turn"
}

// ───────────────────────────────── §127 a download the browser made is found and checked by the app

/**
 * Phone log 2.32.38 21:03:36–21:04:13: «آهنگ یه آهنگی از منصور دانلود کن» ⇒ open_url, tap, scroll, scroll, tap [31] (the site's
 * download button — the browser downloaded «Mansour - Arezoomeh.mp3», which find_file listed as the newest audio 26 s later), then
 * await_download ⇒ «خطا: دانلود در جریانی پیدا نشد» (it only knew DownloadManager ids from download_file), GoalGate RETRY, the model
 * finished again without find_file, GoalGate DOWNGRADE ⇒ «… دانلود انجام نشد؛ فایل تازه‌ای توی گوشی ندیدم» — though the app had never
 * looked. A false negative: the evidence depended on the model calling find_file.
 * Rule: a file in the public Download folder whose MediaStore row was added inside this task (DATE_ADDED ≥ task start − slack), complete
 * (not IS_PENDING, not a browser temp name, size > 0, size stable over one poll) and passing the same check as §122
 * ([DownloadPolicy.verify]: not empty, not a web page) is this task's browser download. await_download without a running download_file
 * looks for it, and GoalGate itself looks once before it holds a finish for a missing DOWNLOAD. The user's file is never deleted
 * (it is not the app's download), and the newest such file wins.
 */
object BrowserDownload {
    /** DATE_ADDED is in whole seconds; a row added in the task's first second still counts */
    const val ADDED_SLACK_MS = 2_000L
    /** GoalGate's own look before it holds a finish (a browser download that is just finishing) */
    const val PROBE_WAIT_MS = 6_000L

    /** names of a download still being written by a browser (Chrome before Q, Firefox, Opera, Samsung …) or a MediaStore pending/trash name */
    private val tempExt = setOf("crdownload", "part", "partial", "tmp", "download", "opdownload")

    /** One MediaStore row in Download. [addedMs] = DATE_ADDED × 1000; [pending] = IS_PENDING. */
    data class Cand(val uri: String, val name: String, val mime: String?, val size: Long, val addedMs: Long, val pending: Boolean, val path: String? = null)

    enum class State { FOUND, WRITING, NONE }
    data class Pick(val state: State, val cand: Cand? = null)

    fun isTemp(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.substringAfterLast('.', "") in tempExt || n.startsWith(".pending-") || n.startsWith(".trashed-")
    }

    /** The only decision point: FOUND = the newest complete file of this task; WRITING = only files still being written; NONE. */
    fun decide(cands: List<Cand>, taskStartMs: Long): Pick {
        if (taskStartMs <= 0L) return Pick(State.NONE)
        val fresh = cands.filter { it.addedMs >= taskStartMs - ADDED_SLACK_MS }
        val done = fresh.filter { !it.pending && !isTemp(it.name) && it.size > 0L }.maxByOrNull { it.addedMs }
        if (done != null) return Pick(State.FOUND, done)
        return if (fresh.isNotEmpty()) Pick(State.WRITING) else Pick(State.NONE)
    }

    const val WRITING_TEXT = "IN_PROGRESS: یک فایل تازه در پوشه‌ی Download هست که مرورگر هنوز کامل ننوشته. دوباره await_download (بی شناسه) بزن؛ تا [تأییدشده] نیامده نگو «دانلود شد»."
    const val NONE_TEXT = "خطا: نه دانلودی از download_file در جریان است و نه فایل تازه‌ای از همین کار در پوشه‌ی Download پیدا شد. " +
        "اگر دکمه‌ی دانلود را زده‌ای، صفحه را ببین (شاید مرورگر تأیید می‌خواهد) و بعد دوباره await_download بزن. هرگز نگو دانلود شد."
}

// ───────────────────────────────── §128 the screen shows the user's own words, not the AI's rewrite

/**
 * Phone log 2.32.38 21:04:33: the live subtitle showed what the owner said («همین آهنگی که دانلود کردی رو برام پلیش کن.»), then the
 * screen was replaced by the context transcript («خب همین آهنگی که دانلود کردی رو برام پخشش کن») — text the AI corrected (§7 showed
 * «the text that is executed»). Owner 2026-12-23: the live subtitle of what the user said is fine; text the AI rewrites or corrects
 * (the structured/context transcript, a rephrased command, internal context) must not be shown.
 * Rule: for a line that is this turn's transcript or a rewrite of it ([said]), the screen shows the live (raw) words of the same capture;
 * with no live words the line is shown as is (there is nothing else the user said on screen). Lines that are not this turn's transcript
 * (typed text, a queued request, the assistant's replies) are never touched. What the model reads (chat history, STT context) is
 * unchanged — only what is displayed.
 */
object ShownText {
    /** The only decision point: the text to show instead of [line], or null = show [line] unchanged. */
    fun display(live: String?, said: List<String>, line: String): String? {
        val raw = live?.trim().orEmpty()
        if (raw.isBlank() || line.isBlank()) return null
        val n = TurnIntent.norm(line)
        if (said.none { it.isNotBlank() && TurnIntent.norm(it) == n }) return null
        return if (TurnIntent.norm(raw) == n && raw == line.trim()) null else raw
    }
}

// ───────────────────────────────── §129 the live subtitle shows only the owner's speech

/**
 * Owner 2026-12-23: while the user speaks, other people, TV, dogs, birds, any surrounding sound must be ignored — the live subtitle and the
 * user's words are only the owner's own speech, verified first. Phone log 2.32.38 21:04:20–21:04:30: the §109 owner track scored the
 * capture (windows «7500:0.03A/-20 … 9500:0.12A/-35» after the owner's command) and cut the STT audio to the owner's part, but the live
 * subtitle (and the live text §7/§100/§105 read as independent evidence) was fed by the whole microphone stream.
 * Rule (one decision point [LiveOwnerGate.decide], applied per word of the live text by [LiveOwnerText]): a live word is placed at the
 * audio position it was heard at (arrival − [LIVE_LAG_MS]) and judged by the §109 windows that cover that position, with what is known now:
 *  - lock/track off (no owner model, own playback — §109 is off there too) ⇒ SHOW, as before;
 *  - no window covers it yet ⇒ HOLD (not shown until the owner check has scored it);
 *  - any covering window is the OWNER ⇒ SHOW;
 *  - the owner has not been heard in this capture ⇒ UNSURE windows HOLD, ABSENT windows DROP (nobody verified, a non-owner voice);
 *  - the owner was heard and every covering window shows the owner GONE ([OwnerTrack.gone]: not OWNER and ≥ 3 dB under the owner's level)
 *    ⇒ DROP — the same audio §109 cuts away from STT;
 *  - otherwise (owner heard, a loud window — the owner, maybe mixed) ⇒ SHOW, the same audio §109 keeps.
 * HOLD words are never shown and never used as the user's words. Execution is unchanged: STT gets the §109 owner part (§124 main
 * speaker), the owner-lock voice check still decides; nothing here loosens a check.
 */
object LiveOwnerGate {
    enum class Show { SHOW, HOLD, DROP }
    /** live input transcription lag: a word arrives ≈ this long after it was spoken (phone log: live ready 677–709 ms, words follow speech) */
    const val LIVE_LAG_MS = 700L

    /** [trackOn] null = this capture's owner track state is not known yet; [covering] = the §109 windows that contain the word's position. */
    fun decide(trackOn: Boolean?, covering: List<OwnerTrack.Mark>, ownerHeard: Boolean, ownerLevel: Double): Show = when {
        trackOn == null -> Show.HOLD
        !trackOn -> Show.SHOW
        covering.isEmpty() -> Show.HOLD
        covering.any { it.seg == OwnerTrack.Seg.OWNER } -> Show.SHOW
        !ownerHeard -> if (covering.any { it.seg == OwnerTrack.Seg.UNSURE }) Show.HOLD else Show.DROP
        covering.all { OwnerTrack.gone(it, ownerLevel) } -> Show.DROP
        else -> Show.SHOW
    }
}

/** §129: what the current capture's §109 owner track knows (AudioCapture publishes, the live subtitle reads). */
object OwnerTrackFeed {
    @Volatile var on: Boolean? = null
        private set
    /** wall clock of the capture's first audio sample (0 = unknown) */
    @Volatile var startedAt: Long = 0L
        private set
    @Volatile var marks: List<OwnerTrack.Mark> = emptyList()
        private set

    fun reset() { on = null; startedAt = 0L; marks = emptyList() }
    fun begin(trackOn: Boolean, startedAtMs: Long) { marks = emptyList(); startedAt = startedAtMs; on = trackOn }
    fun publish(m: List<OwnerTrack.Mark>) { marks = m }
}

/** §129: the live text of one capture with each word's audio position; [text] keeps only the words [LiveOwnerGate] shows. Pure. */
class LiveOwnerText {
    private var raw = ""
    /** audio position (ms from the capture's start) of each character of [raw], when it arrived */
    private val pos = ArrayList<Long>()
    var dropped = 0; private set

    /** the whole live text so far ([full]) as of wall clock [nowMs]; [startedAt] the capture's first sample (0 = unknown ⇒ position 0) */
    fun feed(full: String, nowMs: Long, startedAt: Long) {
        var p = 0
        val n = minOf(raw.length, full.length)
        while (p < n && raw[p] == full[p]) p++
        while (pos.size > p) pos.removeAt(pos.size - 1)
        val at = if (startedAt <= 0L) 0L else (nowMs - startedAt - LiveOwnerGate.LIVE_LAG_MS).coerceAtLeast(0L)
        for (i in p until full.length) pos.add(at)
        raw = full
    }

    /**
     * The words shown with what the track knows now ([trackOn], [marks]); HOLD and DROP words are left out. [final] = the capture has
     * ended: a word that arrived after the last window (finalization lag) is placed at the last window's end, inside the captured audio.
     */
    fun text(trackOn: Boolean?, marks: List<OwnerTrack.Mark>, final: Boolean = false): String {
        val lastEnd = marks.maxOfOrNull { it.endMs }
        val heard = marks.any { it.seg == OwnerTrack.Seg.OWNER }
        val own = OwnerTrack.ownerLevel(marks)
        val out = StringBuilder()
        var drop = 0
        var i = 0
        while (i < raw.length) {
            if (raw[i].isWhitespace()) { i++; continue }
            var j = i
            while (j < raw.length && !raw[j].isWhitespace()) j++
            val at0 = pos.getOrElse(i) { 0L }
            val at = if (final && lastEnd != null) minOf(at0, lastEnd) else at0
            val covering = marks.filter { at >= it.endMs - OwnerTrack.SEG_MS && at <= it.endMs }
            when (LiveOwnerGate.decide(trackOn, covering, heard, own)) {
                LiveOwnerGate.Show.SHOW -> { if (out.isNotEmpty()) out.append(' '); out.append(raw, i, j) }
                LiveOwnerGate.Show.DROP -> drop++
                LiveOwnerGate.Show.HOLD -> {}
            }
            i = j
        }
        dropped = drop
        return out.toString()
    }
}

/** §129: a live session whose text is the owner-only text ([LiveOwnerText]) — every reader (subtitle, §7, §100, §105) gets the gated text. */
class OwnerGatedSession(private val inner: LiveTranscriber.Session) : LiveTranscriber.Session by inner {
    private val gate = LiveOwnerText()
    @Volatile private var ended = false
    val dropped: Int get() = gate.dropped

    /** the subtitle line while listening (words not yet scored are not shown) */
    @Synchronized fun shown(nowMs: Long = System.currentTimeMillis()): String {
        gate.feed(inner.fullText(), nowMs, OwnerTrackFeed.startedAt)
        return gate.text(OwnerTrackFeed.on, OwnerTrackFeed.marks, ended)
    }

    override fun end() { ended = true; inner.end() }
    @Synchronized override fun fullText(): String = shown()
}

/** §129: the subtitle line of the owner-only live text (the last [max] characters, as the live line was before). */
object LiveOwnerShown {
    fun line(s: String, max: Int = 64): String = s.trim().let { if (it.length <= max) it else "…" + it.takeLast(max - 1).trimStart() }
}

// ───────────────────────────────── §130 a model that keeps answering 5xx rests longer

/**
 * Phone log 2.32.38 21:03:14–21:03:22 (first task step 7799 ms): gemini-4-helium answered HTTP 503 after 2594 ms, gemini-3.5-flash-lite
 * 503 at +3954 ms, only then gemini-3.1-flash-lite answered (≈ 3.8 s more) — ≈ 4 s of the step were spent on models that were down.
 * A 5xx rested a model a flat 5 minutes ([ModelQuota.COOLDOWN_5XX_MS]); a model that is down for longer was tried first again every
 * 5 minutes and cost the user the same 2.6–4 s each time (helium had 6 calls today on this phone, all of the evening's 503s).
 * Rule: the n-th 5xx of the same model in the same PT day rests it [cooldownMs] (1st 5 min as before, 2nd 15 min, 3rd and later 45 min).
 * A resting model still stays at the end of the chain ([ModelQuota.usable]) — it is never skipped when nothing else answers, so no
 * request loses a model; a timeout and 429s keep their own rules.
 */
object ServerBusyBackoff {
    const val K_5XX_HITS = "quota_5xx_hits"
    fun cooldownMs(hitsToday: Int): Long = when {
        hitsToday <= 1 -> ModelQuota.COOLDOWN_5XX_MS
        hitsToday == 2 -> 15 * 60_000L
        else -> 45 * 60_000L
    }
}
