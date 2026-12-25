package ir.dastyar.agent

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 2.32.46 §144 — the edit director (docs/specs/policy-rules.md §144, test EditDirectorTest).
 *
 * Owner 2026-12-25: the user may know nothing about editing, so Velora itself proposes the most professional edit. It does not wait for
 * detailed commands: from what it has (number and length of the clips, their orientation, whether there is music and its beats) it picks a
 * style, a length, the cut points, the audio, a filter and effects; it says the plan in ONE short sentence («این کار رو می‌کنم: …») and
 * starts. Only at decision points that are really uncertain it asks ONE short question carrying its own recommended default, so «باشه»
 * accepts it; nothing it can decide confidently is asked. At most [MAX_QUESTIONS] questions per edit, one at a time.
 *
 * Pure (no Android types): [ActionExecutor] reads the material (MediaMetadataRetriever, [BeatDecode] + [BeatFind]) and runs the plan in any
 * editor with the universal hands (§134–§139). No per-app logic here: effect/filter names are generic and the model maps them to the app's
 * own menu (app knowledge §136 / tutorial workflows §145).
 */
object EditDirector {
    enum class Style(val fa: String) { BEAT("ریتمیک روی ضرب"), CINEMATIC("سینمایی"), VLOG("ولاگ") }
    enum class Q(val key: String) { CLIPS("clips"), MUSIC("music"), SPEECH("speech"), ASPECT("aspect") }

    data class Clip(val id: String, val seconds: Double, val width: Int = 0, val height: Int = 0, val rotation: Int = 0, val hasAudio: Boolean = true) {
        /** null = unknown */
        val portrait: Boolean? get() = if (width <= 0 || height <= 0) null else if (rotation % 180 == 0) height > width else width > height
    }
    data class Music(val id: String?, val name: String, val seconds: Double, val bpm: Double = 0.0, val confidence: Double = 0.0,
                     val beats: List<Double> = emptyList(), val strong: List<Double> = emptyList()) {
        val clearPulse: Boolean get() = confidence >= CLEAR_PULSE && beats.size >= 4
    }
    data class Material(val clips: List<Clip>, val autoPicked: Boolean, val music: Music?, val request: String, val platform: String = "",
                        val talking: String = "unknown", val answers: Map<String, String> = emptyMap())
    data class Segment(val clipId: String, val from: Double, val length: Double, val at: Double)
    data class Question(val q: Q, val text: String, val default: String)
    data class Plan(
        val style: Style, val seconds: Double, val aspect: String, val muteClips: Boolean, val musicLevel: Int,
        val music: String, val musicStart: Double, val cuts: List<Double>, val segments: List<Segment>, val onBeat: Boolean,
        val effects: String, val filter: String, val clipsUsed: List<String>, val question: Question?, val sentence: String, val explicit: Set<String>,
    )

    const val MAX_QUESTIONS = 2
    /** §137: a find_beats confidence below this is «no clear pulse» */
    const val CLEAR_PULSE = 1.5
    const val BEAT_MIN = 0.5
    const val BEAT_MAX = 1.5
    const val BEAT_TARGET = 1.0
    /** auto-picked (latest) clips: more than this ⇒ «which clips?» */
    const val MANY_CLIPS = 8
    const val USE_CLIPS = 8
    /** a clip at least this long may hold speech (short beat clips rarely do) */
    const val SPEECH_CLIP_S = 8.0

    private fun norm(s: String) = FaDigits.toLatin(FaText.norm(s)).lowercase()

    // ---------------- what the user fixed in words ----------------
    fun styleIn(request: String): Style? {
        val t = norm(request)
        return when {
            Regex("ولاگ|vlog|مصاحبه|حرف (می ?زنم|زدم|میزنم)|توضیح می ?دم|صحبت").containsMatchIn(t) -> Style.VLOG
            Regex("سینمایی|cinematic|آروم|اروم|احساسی|اسلو|slow|عاشقانه").containsMatchIn(t) -> Style.CINEMATIC
            Regex("ریتم|بیت|ضرب|beat|تند|پرانرژی|انرژی|edit ?sync|ترند").containsMatchIn(t) -> Style.BEAT
            else -> null
        }
    }

    /** «۳۰ ثانیه», «15s», «یه دقیقه», «نیم دقیقه», «۲ دقیقه» → seconds; null = not said. */
    fun secondsIn(request: String): Double? {
        val t = norm(request)
        Regex("(\\d+(?:\\.\\d+)?)\\s*(ثانیه|sec|s\\b|ثانیه ای)").find(t)?.let { return it.groupValues[1].toDouble() }
        Regex("(\\d+(?:\\.\\d+)?)\\s*دقیقه").find(t)?.let { return it.groupValues[1].toDouble() * 60 }
        if (t.contains("نیم دقیقه")) return 30.0
        if (Regex("(یه|یک) دقیقه").containsMatchIn(t)) return 60.0
        return null
    }

    /** Platform words → aspect; null = not said. */
    fun aspectFor(platformOrRequest: String): String? {
        val t = norm(platformOrRequest)
        return when {
            Regex("اینستا|instagram|ریلز|reel|استوری|story|تیک ?تاک|tiktok|شورتس|shorts|عمودی|vertical|9:16").containsMatchIn(t) -> "9:16"
            Regex("یوتیوب|youtube|افقی|landscape|horizontal|تلویزیون|16:9").containsMatchIn(t) -> "16:9"
            Regex("مربع|square|1:1|پست").containsMatchIn(t) -> "1:1"
            else -> null
        }
    }

    /** A vague edit request: no style, no length, no cut instructions — the director decides everything (owner: «make a good video»). */
    fun isVague(request: String): Boolean = styleIn(request) == null && secondsIn(request) == null &&
        !Regex("برش|کات|cut|split|ترانزیشن|transition|فیلتر|filter|افکت|effect|سرعت|speed").containsMatchIn(norm(request))

    // ---------------- answers ----------------
    private val YES = Regex("^(باشه|باش|آره|اره|آری|بله|اوکی|اوکیه|ok|okay|yes|yeah|حله|خوبه|عالیه|همین|همینه|همون|همونو|موافقم|بزن بریم|بکن|بذار|بزار|اوهوم|آهان|قبوله|درسته|مشکلی نیست|هر جور خودت|هرچی خودت|خودت بگو|خودت انتخاب کن)")

    /** «باشه», «آره», «اوکی», «همین خوبه», «هرچی خودت» … accept the recommended default. */
    fun accepts(reply: String): Boolean {
        val t = norm(reply).trim(' ', '.', '!', '؟', '?', '،')
        return t.isEmpty() || YES.containsMatchIn(t)
    }

    /** answers text «music=باشه; aspect=16:9» (key=user's reply) */
    fun parseAnswers(s: String): Map<String, String> = s.split(';', '؛', '\n').mapNotNull { p ->
        val i = p.indexOf('='); if (i <= 0) null else p.substring(0, i).trim().lowercase() to p.substring(i + 1).trim()
    }.filter { it.first in Q.values().map { q -> q.key } }.toMap()

    // ---------------- the decision ----------------
    fun chooseStyle(m: Material): Style {
        styleIn(m.request)?.let { return it }
        if (m.talking == "yes") return Style.VLOG
        val mu = m.music
        if (mu != null && mu.clearPulse) return if (mu.bpm >= 85) Style.BEAT else Style.CINEMATIC
        if (mu != null && mu.id != null && !mu.clearPulse) return Style.CINEMATIC
        val avg = if (m.clips.isEmpty()) 0.0 else m.clips.sumOf { it.seconds } / m.clips.size
        return if (m.clips.size >= 3 || avg < 10) Style.BEAT else Style.CINEMATIC
    }

    fun defaultSeconds(style: Style): Double = when (style) { Style.BEAT -> 15.0; Style.CINEMATIC -> 20.0; Style.VLOG -> 45.0 }

    /** Cut times (seconds on the music) from [start], every segment 0.5–1.5 s on a beat, strong beats preferred, until [length]. */
    fun beatCuts(beats: List<Double>, strong: List<Double>, start: Double, length: Double,
                 min: Double = BEAT_MIN, max: Double = BEAT_MAX, target: Double = BEAT_TARGET): List<Double> {
        val sorted = beats.filter { it >= start - 1e-6 }.sorted()
        val strongSet = strong.map { (it * 1000).roundToInt() }.toSet()
        val out = arrayListOf(start)
        var t = start
        val end = start + length
        while (t < end - min / 2) {
            val cand = sorted.filter { it - t >= min - 1e-6 && it - t <= max + 1e-6 }
            val next = if (cand.isEmpty()) t + target
                else (cand.filter { (it * 1000).roundToInt() in strongSet }.minByOrNull { abs(it - t - target) } ?: cand.minByOrNull { abs(it - t - target) }!!)
            out.add(next); t = next
            if (out.size > 400) break
        }
        return out
    }

    /** Even cuts when there are no beats: every [step] s. */
    fun gridCuts(start: Double, length: Double, step: Double): List<Double> {
        val n = (length / step).roundToInt().coerceAtLeast(1)
        return (0..n).map { start + it * step }
    }

    /** Each segment takes a fresh piece of the clips in turn (skip the first 0.3 s; a clip too short for a piece is skipped). */
    fun assign(cuts: List<Double>, clips: List<Clip>): List<Segment> {
        if (clips.isEmpty() || cuts.size < 2) return emptyList()
        val used = HashMap<String, Double>()
        val out = ArrayList<Segment>()
        var k = 0
        for (i in 0 until cuts.size - 1) {
            val len = cuts[i + 1] - cuts[i]
            var tries = 0
            var seg: Segment? = null
            while (tries < clips.size && seg == null) {
                val c = clips[(k + tries) % clips.size]
                val from = used[c.id] ?: minOf(0.3, (c.seconds - len).coerceAtLeast(0.0))
                if (from + len <= c.seconds + 1e-6) { seg = Segment(c.id, r2(from), r2(len), r2(cuts[i] - cuts[0])); used[c.id] = from + len + 0.2; k = (k + tries + 1) % clips.size }
                else tries++
            }
            val chosen = seg ?: run {   // every clip used up: start again from the top of the longest one
                val c = clips.maxByOrNull { it.seconds }!!
                used[c.id] = minOf(len, c.seconds) + 0.2
                Segment(c.id, 0.0, r2(minOf(len, c.seconds)), r2(cuts[i] - cuts[0]))
            }
            out.add(chosen)
        }
        return out
    }

    private fun r2(x: Double) = (x * 100).roundToInt() / 100.0

    fun questions(m: Material, style: Style): List<Question> {
        val out = ArrayList<Question>()
        if (m.autoPicked && m.clips.size > MANY_CLIPS)
            out.add(Question(Q.CLIPS, "${spoken(m.clips.size)} تا کلیپ تازه داری؛ ${spoken(USE_CLIPS)} تای آخر رو بذارم؟", "the newest $USE_CLIPS"))
        if (m.music == null && style != Style.VLOG)
            out.add(Question(Q.MUSIC, "آهنگ خاصی مدنظرته، یا خودم یه آهنگ ${if (style == Style.BEAT) "ریتمیک" else "آروم"} از کتابخونه‌ی خود ویرایشگر بذارم؟",
                "editor library ${if (style == Style.BEAT) "upbeat" else "calm"} track"))
        if (style != Style.VLOG && m.talking == "unknown" && m.clips.any { it.hasAudio && it.seconds >= SPEECH_CLIP_S })
            out.add(Question(Q.SPEECH, "اگه تو کلیپ‌ها حرف زدی، صداشون رو قطع کنم که فقط آهنگ باشه؟", "mute clip audio"))
        if (aspectFor(m.platform) == null && aspectFor(m.request) == null) {
            val o = m.clips.mapNotNull { it.portrait }
            if (o.isEmpty() || (o.any { it } && o.any { !it }))
                out.add(Question(Q.ASPECT, "برای اینستا عمودی نُه به شونزده بسازم؟", "9:16"))
        }
        return out
    }

    private fun aspectOf(m: Material): String {
        (m.answers[Q.ASPECT.key]?.let { if (accepts(it)) "9:16" else aspectFor(it) })?.let { return it }
        aspectFor(m.platform)?.let { return it }
        aspectFor(m.request)?.let { return it }
        val o = m.clips.mapNotNull { it.portrait }
        return when { o.isEmpty() -> "9:16"; o.all { it } -> "9:16"; o.none { it } -> "16:9"; else -> "9:16" }
    }

    fun plan(m0: Material): Plan {
        var m = m0
        // which clips: auto-picked and many ⇒ the newest USE_CLIPS unless the user said «همه» / a number
        val clipAns = m.answers[Q.CLIPS.key]
        if (m.autoPicked && m.clips.size > MANY_CLIPS) {
            val n = when {
                clipAns == null || accepts(clipAns) -> USE_CLIPS
                Regex("همه|all|همشون|همه‌ش").containsMatchIn(norm(clipAns)) -> m.clips.size
                else -> Regex("\\d+").find(FaDigits.toLatin(clipAns))?.value?.toInt()?.coerceIn(1, m.clips.size) ?: USE_CLIPS
            }
            if (clipAns != null || m.answers.size >= MAX_QUESTIONS) m = m.copy(clips = m.clips.take(n))
        }
        val style = chooseStyle(m)
        val explicit = buildSet {
            if (styleIn(m.request) != null) add("style"); if (secondsIn(m.request) != null) add("length")
            if (aspectFor(m.platform) != null || aspectFor(m.request) != null) add("aspect"); if (m.music?.id != null) add("music")
        }
        val material = m.clips.sumOf { it.seconds }
        val music = m.music
        val want = secondsIn(m.request) ?: defaultSeconds(style)
        var length = minOf(want, if (style == Style.VLOG) material else material * 0.9).coerceAtLeast(minOf(3.0, material))
        if (music != null && music.seconds > 0) length = minOf(length, music.seconds)
        val speechAns = m.answers[Q.SPEECH.key]
        val mute = when {
            style == Style.VLOG || m.talking == "yes" -> false
            speechAns == null -> true
            Regex("نگه|بمونه|keep|قطع نکن|^نه|نخیر").containsMatchIn(norm(speechAns)) -> false
            else -> true   // «باشه» / «قطع کن» / anything else: the recommended default (mute)
        }
        val musicStart = music?.beats?.firstOrNull { it >= 0.1 } ?: 0.0
        val beats = music?.takeIf { it.clearPulse }?.beats.orEmpty()
        val strong = music?.strong.orEmpty()
        val cuts = when (style) {
            Style.BEAT -> if (beats.isNotEmpty()) beatCuts(beats, strong, musicStart, length) else gridCuts(0.0, length, 1.0)
            Style.CINEMATIC -> if (beats.isNotEmpty()) beatCuts(beats, strong, musicStart, length, 2.0, 3.5, 2.6) else gridCuts(0.0, length, 2.5)
            Style.VLOG -> vlogCuts(m.clips, length)
        }
        val segs = if (style == Style.VLOG) vlogSegments(m.clips, length) else assign(cuts, m.clips)
        val onBeat = beats.isNotEmpty() && style != Style.VLOG
        val musicName = when {
            music?.id != null -> music.name
            m.answers[Q.MUSIC.key]?.let { !accepts(it) } == true -> "«${m.answers[Q.MUSIC.key]}» (find_file kind=audio, then find_beats and edit_plan again)"
            style == Style.VLOG -> "editor library calm track, under the speech"
            else -> "editor library ${if (style == Style.BEAT) "upbeat" else "calm"} track"
        }
        val effects = when (style) {
            Style.BEAT -> "short flash/shake (or zoom-punch) on up to 4 strong beats" + (if (onBeat) " at ${strongIn(strong, musicStart, length).joinToString(", ") { fmt(it) }} s" else "") + "; no slow transitions"
            Style.CINEMATIC -> "soft cross-fade between shots, optional slight slow motion (0.8×); no busy effects"
            Style.VLOG -> "jump-cut the pauses; no effects"
        }
        val filter = when (style) { Style.BEAT -> "a vivid/warm colour filter at ~60 %"; Style.CINEMATIC -> "a film/teal-orange filter at ~50 %"; Style.VLOG -> "a light natural filter at ~30 %" }
        val asked = m.answers.size
        val qs = questions(m0, style).filter { it.q.key !in m.answers }
        val q = if (asked >= MAX_QUESTIONS) null else qs.firstOrNull()
        val p = Plan(style, r2(length), aspectOf(m), mute, if (style == Style.VLOG) 20 else 100, musicName, r2(musicStart), cuts.map(::r2), segs, onBeat,
            effects, filter, segs.map { it.clipId }.distinct().ifEmpty { m.clips.map { it.id } }, q, "", explicit)
        return p.copy(sentence = sentence(p, m.clips.size))
    }

    private fun strongIn(strong: List<Double>, start: Double, length: Double) = strong.filter { it >= start && it <= start + length }.take(4).map { r2(it - start) }

    private fun vlogCuts(clips: List<Clip>, length: Double): List<Double> {
        val out = arrayListOf(0.0); var t = 0.0
        for (c in clips) { if (t >= length) break; t += minOf(c.seconds, 8.0, length - t); out.add(r2(t)) }
        return out
    }
    private fun vlogSegments(clips: List<Clip>, length: Double): List<Segment> {
        val out = ArrayList<Segment>(); var t = 0.0
        for (c in clips) { if (t >= length - 0.05) break; val l = minOf(c.seconds, 8.0, length - t); out.add(Segment(c.id, 0.0, r2(l), r2(t))); t += l }
        return out
    }

    fun spoken(n: Int): String = if (n in 0..100) LocalFacts.words(n) else FaDigits.toFa(n.toString())
    private fun fmt(x: Double) = String.format(java.util.Locale.US, "%.2f", x)

    /** ONE short Persian sentence, numbers in words (it is spoken). */
    fun sentence(p: Plan, clipCount: Int): String {
        val secs = spoken(p.seconds.roundToInt())
        val what = when (p.style) {
            Style.BEAT -> "یه ویدیوی ریتمیک $secs ثانیه‌ای از ${spoken(clipCount.coerceAtMost(p.clipsUsed.size.coerceAtLeast(1)))} تا کلیپ می‌سازم، برش‌ها ${if (p.onBeat) "روی ضرب آهنگ" else "تند و یکی‌یه‌ثانیه‌ای"}"
            Style.CINEMATIC -> "یه ویدیوی سینمایی $secs ثانیه‌ای با شات‌های آروم ${if (p.onBeat) "روی ضرب‌های قوی آهنگ" else "و محو شدن نرم"} می‌سازم"
            Style.VLOG -> "یه ولاگ $secs ثانیه‌ای می‌سازم، مکث‌ها رو می‌برم و صدای حرفت می‌مونه با یه آهنگ ملایم زیرش"
        }
        val audio = if (p.style == Style.VLOG) "" else if (p.muteClips) "، صدای کلیپ‌ها قطع" else "، صدای کلیپ‌ها می‌مونه"
        val look = when (p.style) { Style.BEAT -> "، با فیلتر گرم و فلش روی ضرب‌های قوی"; Style.CINEMATIC -> "، با فیلتر سینمایی"; Style.VLOG -> "" }
        val shape = when (p.aspect) { "9:16" -> "، عمودی"; "16:9" -> "، افقی"; else -> "، مربعی" }
        return "این کار رو می‌کنم: $what$audio$look$shape."
    }

    /** The tool's answer to the model: what to say or ask, then the steps for the universal hands. */
    fun text(p: Plan, announced: Boolean): String = buildString {
        if (p.question != null) {
            append("ASK: یک سؤال با ask_user (plan+question در یک جمله‌ی کوتاه): «${p.sentence.removeSuffix(".")}؛ ${p.question.text}» — ")
            append("پیش‌فرض خودت اگر گفت «باشه»: ${p.question.default}. بعد از جواب، edit_plan را با همان clips/music و answers «${p.question.q.key}=<جواب کاربر>» دوباره بزن (answers قبلی را نگه دار).\n")
        } else if (!announced) append("SAY: با say همین یک جمله را بگو و در همان نوبت قدم اول را شروع کن (سؤال دیگری نپرس): «${p.sentence}»\n")
        else append("START: برنامه قبلاً به کاربر گفته شد؛ دوباره نگو و همین حالا شروع کن.\n")
        append("plan: style=${p.style.name.lowercase()} length=${fmt(p.seconds)}s aspect=${p.aspect} clips=${p.clipsUsed.joinToString(",")} ")
        append("clip_audio=${if (p.muteClips) "mute" else "keep"} music=${p.music}${if (p.musicStart > 0) " from ${fmt(p.musicStart)}s" else ""} level=${p.musicLevel}%\n")
        if (p.explicit.isNotEmpty()) append("user fixed: ${p.explicit.joinToString(",")} (never change these)\n")
        append("cuts (video time, s): ${p.cuts.map { it - p.cuts.firstOrNull().orZero() }.joinToString(" ") { fmt(it) }}${if (p.onBeat) " — on the music's beats" else " — no beat data: if the editor has beat marks/Auto beat, snap to them"}\n")
        if (p.segments.isNotEmpty()) append("pieces: " + p.segments.take(40).joinToString(" | ") { "${it.clipId} ${fmt(it.from)}+${fmt(it.length)}" } + "\n")
        append("effects: ${p.effects}; filter: ${p.filter}\n")
        append("steps: new project → import ${p.clipsUsed.joinToString(",")} in this order (the app's Import/picker, or share_file) → ratio ${p.aspect} → ")
        append(if (p.muteClips) "mute clip audio → " else "")
        append("add the music → for each cut: set_value kind=timeline to the time, then Split; trim each piece to its length, delete the rest → effects/filter from the app's menus → Export (1080p) → wait until_text until saved. ")
        append("If a recipe/workflow for this app is in «دانسته‌های خودت», follow it. Ask nothing else unless a step is impossible.")
    }

    private fun Double?.orZero() = this ?: 0.0
}
