package ir.dastyar.agent

import org.json.JSONObject

/**
 * 2.32.46 §145 — learning an app workflow from a tutorial (docs/specs/policy-rules.md §145, test TutorialTest).
 *
 * Owner 2026-12-25 13:20: if Velora has seen a tutorial (a video/link the user shares, a screen recording on the phone, or a web how-to) it
 * learns the steps and can then do that edit itself. No per-app tool: the steps are extracted once (the model watches/reads the source),
 * stored in the existing self-learning app knowledge (§136) as one WORKFLOW entry tied to the app's package + version, and replayed step by
 * step with the same universal hands (§134–§139). A step whose control cannot be matched on the screen ⇒ ONE short question to the user.
 *
 * Pure here (source kind, page text, extraction prompt, parse, privacy clean, stored format, on-screen match, the question); the network/model
 * part is in [ActionExecutor] (`app_memory op=tutorial` / `op=step`) through [GeminiClient.mediaText].
 */
object Tutorial {
    enum class Source { YOUTUBE, WEB, FILE, PAGE }
    data class Step(val act: String, val target: String = "", val value: String = "")
    data class Learned(val app: String, val goal: String, val steps: List<Step>)

    const val MAX_STEPS = 20
    /** a video sent inline (base64 ⇒ ×4/3, request limit 20 MB) */
    const val MAX_INLINE_BYTES = 14L * 1024 * 1024
    const val MAX_PAGE_CHARS = 20_000
    val ACTS = listOf("tap", "long_press", "swipe", "drag", "pinch", "set_value", "type", "choose", "wait", "other")

    fun sourceOf(s: String): Source? {
        val t = s.trim()
        if (t.isEmpty() || t.equals("page", true) || t == "صفحه") return Source.PAGE
        if (Regex("^[fp]\\d+$").matches(t)) return Source.FILE
        val low = t.lowercase()
        if (!low.startsWith("http://") && !low.startsWith("https://")) return null
        return if (Regex("^https?://(www\\.|m\\.)?(youtube\\.com/(watch|shorts/|live/)|youtu\\.be/)").containsMatchIn(low)) Source.YOUTUBE else Source.WEB
    }

    /** Readable text of an HTML page (scripts, styles and tags removed, common entities decoded, whitespace collapsed), ≤ [max] chars. */
    fun htmlText(html: String, max: Int = MAX_PAGE_CHARS): String {
        var s = html.replace(Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?i)<(br|/p|/li|/h[1-6]|/div|li)[^>]*>"), "\n").replace(Regex("<[^>]+>"), " ")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
        s = s.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").replace(Regex("\\n\\s*\\n+"), "\n").trim()
        return s.take(max)
    }

    /** The extraction instruction (same for a video, a screen recording and a page's text). */
    fun prompt(appHint: String, goalHint: String): String =
        "This is a tutorial (video, screen recording or web how-to) showing how to do something in a phone app" +
            (if (appHint.isNotBlank()) " (the user says the app is: $appHint)" else "") + (if (goalHint.isNotBlank()) " (goal: $goalHint)" else "") + ".\n" +
            "Extract the exact on-screen steps a person performs in the app, in order, so an agent can repeat them with taps and gestures.\n" +
            "Output ONLY JSON: {\"app\":\"app name\",\"goal\":\"short goal in Persian\",\"steps\":[{\"do\":\"tap|long_press|swipe|drag|pinch|set_value|type|choose|wait|other\"," +
            "\"target\":\"the control's label exactly as written in the app UI (keep the UI's language, e.g. English 'Effects')\",\"value\":\"optional: amount/time/option, e.g. 0:01.5, 80%, Halo Blur\"}]}\n" +
            "At most $MAX_STEPS steps; merge trivial ones. UI only: never names, phone numbers, e-mails, links, account or personal content. " +
            "If it is not a tutorial for an app, output {\"steps\":[]}."

    /** The model's answer → steps (lenient: code fences, prose around the JSON, unknown acts ⇒ «other»). null = nothing usable. */
    fun parse(answer: String?): Learned? {
        if (answer.isNullOrBlank()) return null
        val a = answer.indexOf('{'); val b = answer.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try {
            val o = JSONObject(answer.substring(a, b + 1))
            val arr = o.optJSONArray("steps") ?: return null
            val steps = (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                val act = s.optString("do").trim().lowercase().let { if (it in ACTS) it else "other" }
                val st = Step(act, clip(s.optString("target"), 40), clip(s.optString("value"), 40))
                if (st.target.isBlank() && st.value.isBlank()) null else clean(st)
            }.take(MAX_STEPS)
            if (steps.isEmpty()) null else Learned(o.optString("app").trim(), o.optString("goal").trim(), steps)
        } catch (_: Exception) { null }
    }

    private fun clip(s: String, n: Int) = s.replace(Regex("\\s+"), " ").replace("|", "/").replace("«", "").replace("»", "").trim().take(n)

    /** UI knowledge only (§136 privacy): an e-mail/handle, a link or a digit run ≥ 5 in a step removes that part. */
    fun clean(s: Step): Step? {
        fun bad(x: String) = x.contains('@') || x.contains("://") || Regex("www\\.").containsMatchIn(x.lowercase()) || AppKnowledge.Privacy.longestDigitRun(x) >= 5
        val t = if (bad(s.target)) "" else s.target
        val v = if (bad(s.value)) "" else s.value
        return if (t.isBlank() && v.isBlank()) null else Step(s.act, t, v)
    }

    // ---------------- stored form (one WORKFLOW entry, ≤ AppKnowledge.MAX_WORKFLOW chars) ----------------
    fun format(steps: List<Step>, max: Int = AppKnowledge.MAX_WORKFLOW): String {
        val parts = steps.mapIndexed { i, s -> "${i + 1}) ${s.act}" + (if (s.target.isNotBlank()) " «${s.target}»" else "") + (if (s.value.isNotBlank()) " = ${s.value}" else "") }
        val sb = StringBuilder()
        for (p in parts) { val add = (if (sb.isEmpty()) "" else " | ") + p; if (sb.length + add.length > max) break; sb.append(add) }
        return sb.toString()
    }

    fun stored(text: String): List<Step> = text.split(" | ").mapNotNull { p ->
        val m = Regex("^\\s*\\d+\\) ([a-z_]+)(?: «([^»]*)»)?(?: = (.*))?\\s*$").find(p) ?: return@mapNotNull null
        Step(m.groupValues[1], m.groupValues[2], m.groupValues[3])
    }

    // ---------------- replay ----------------
    private fun n(s: String) = FaText.norm(FaDigits.toLatin(s)).lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /** Index (into [labels]) of the on-screen control for [step]; -1 = not on screen; -2 = the step needs no control (wait). */
    fun match(step: Step, labels: List<String>): Int {
        if (step.target.isBlank() || step.act == "wait") return -2
        val t = n(step.target)
        if (t.isEmpty()) return -2
        val ls = labels.map(::n)
        ls.indexOfFirst { it == t }.takeIf { it >= 0 }?.let { return it }
        if (t.length >= 3) ls.withIndex().filter { (_, l) -> l.isNotEmpty() && (l.startsWith(t) || (l.length >= 3 && t.startsWith(l))) }
            .minByOrNull { abs(it.value.length - t.length) }?.let { return it.index }
        if (t.length >= 3) ls.withIndex().filter { (_, l) -> l.contains(t) }.minByOrNull { it.value.length }?.let { return it.index }
        val tw = t.split(' ').filter { it.length >= 2 }.toSet()
        if (tw.isEmpty()) return -1
        return ls.withIndex().map { (i, l) -> i to l.split(' ').toSet().intersect(tw).size.toDouble() / tw.size }
            .filter { it.second >= 0.6 }.maxByOrNull { it.second }?.first ?: -1
    }

    private fun abs(x: Int) = if (x < 0) -x else x

    /** The one short question when a step's control is not on the screen. */
    fun question(step: Step): String = "تو آموزش این‌جا «${step.target}» رو می‌زد، ولی رو صفحه پیداش نمی‌کنم؛ کجاست، یا ازش بگذرم؟"

    /** The model's view of step [n] (1-based) of a stored workflow against the current screen. */
    fun stepText(goal: String, steps: List<Step>, n: Int, labels: List<String>, indexOf: (Int) -> Int): String {
        if (steps.isEmpty()) return "خطا: روال «$goal» خالی است."
        if (n > steps.size) return "DONE: هر ${steps.size} قدم روال «$goal» انجام شد؛ نتیجه را روی صفحه ببین و فقط با مدرک finish کن."
        val s = steps[(n - 1).coerceAtLeast(0)]
        val head = "مرحله‌ی $n از ${steps.size} روال «$goal»: ${s.act}" + (if (s.target.isNotBlank()) " «${s.target}»" else "") + (if (s.value.isNotBlank()) " = ${s.value}" else "")
        return when (val i = match(s, labels)) {
            -2 -> "$head — کنترلی لازم نیست؛ انجامش بده (مثلاً wait) و بعد op=step با n=${n + 1}."
            -1 -> "NOT_ON_SCREEN: $head — روی این صفحه پیدا نشد. یک بار اسکرول کن یا اسکرین‌شات را نگاه کن؛ اگر باز هم نبود فقط همین را با ask_user بپرس: «${question(s)}» " +
                "(جواب کاربر = راه درست ⇒ بعد از انجامش app_memory op=wrong kind=workflow با fix روال اصلاح‌شده؛ «بگذر» ⇒ n=${n + 1})."
            else -> "$head — روی صفحه: [${indexOf(i)}] «${labels[i]}». با دست‌ها انجامش بده (tap/long_press/swipe/set_value/type_text)، نتیجه را ببین، بعد op=step با n=${n + 1}."
        }
    }
}
