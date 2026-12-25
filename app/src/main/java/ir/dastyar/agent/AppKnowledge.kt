package ir.dastyar.agent

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.pow

/**
 * 2.32.41 §136 — self-learning app knowledge (docs/specs/policy-rules.md §136, test AppKnowledgeTest).
 *
 * Owner 2026-12-24: on every run the agent records what it learned about an app's screens, controls and working recipes (per package +
 * version), reuses it next time, corrects it on failure and keeps adding knowledge. Pure data + rules here; file I/O in [AppKnowledgeFile],
 * wiring in [AppKnowledgeHub].
 *  - Entry = (kind, key) → one short text, the version code it was last confirmed on, ✓/✗ counts, first/last day, source (model | auto).
 *  - learn: same (kind, key) and same text ⇒ confirmed (version + day refreshed); different text ⇒ CORRECTED (text replaced, counts reset —
 *    the old text is wrong knowledge, not history).
 *  - outcome of a task: entries learned or corrected in it get ✓ on a verified finish, ✗ on a failed one; [wrong] (the model saw a
 *    remembered recipe fail) gives ✗ and optionally a fix. An entry with ✗ ≥ 2 and ✗ > ✓ is dropped (wrong knowledge does not linger).
 *  - version: a new app version keeps the old entries, shown as «from an older version — check first» and scored lower until confirmed.
 *  - bounded: ≤ [MAX_APPS] apps, ≤ [MAX_ENTRIES] entries per app, ≤ [MAX_BYTES] serialized; eviction by score = (✓+1)/(✗+1) × recency
 *    half-life [HALF_LIFE_DAYS] × 0.6 for an older version; apps unused longest go first.
 *  - privacy (one decision point [Privacy.refuse]): no e-mail/handle, no URL path, no digit run ≥ 5 (phones, cards, codes), no long piece of
 *    the user's own words (message texts, names they said) — only UI knowledge. Nothing about who the user talks to is stored.
 */
object AppKnowledge {
    enum class Kind(val id: String, val fa: String) {
        SCREEN("screen", "صفحه"), CONTROL("control", "کنترل"), RECIPE("recipe", "دستورالعمل"), CALIBRATION("calibration", "اندازه‌گیری"),
        /** 2.32.46 §145: the ordered steps of a workflow learned from a tutorial (video, screen recording, web how-to) */
        WORKFLOW("workflow", "روال آموخته");
        companion object { fun of(s: String?): Kind? = values().firstOrNull { it.id == s?.trim()?.lowercase() } }
    }

    data class Entry(val kind: Kind, val key: String, val text: String, val vc: Long, val ok: Int = 0, val fail: Int = 0,
                     val firstDay: Int, val lastDay: Int, val source: String = "model")
    data class App(val pkg: String, val label: String, val versionName: String, val vc: Long, val lastDay: Int, val entries: List<Entry>)
    data class Store(val apps: Map<String, App> = emptyMap())

    enum class Outcome { ADDED, CONFIRMED, CORRECTED, REFUSED, FULL }
    data class Result(val store: Store, val outcome: Outcome, val why: String = "")

    const val MAX_APPS = 40
    const val MAX_ENTRIES = 48
    const val MAX_BYTES = 64 * 1024
    const val MAX_KEY = 48
    const val MAX_TEXT = 240
    /** 2.32.46 §145: a tutorial workflow holds up to 20 steps in one entry */
    const val MAX_WORKFLOW = 720
    fun maxText(kind: Kind): Int = if (kind == Kind.WORKFLOW) MAX_WORKFLOW else MAX_TEXT
    const val HALF_LIFE_DAYS = 60.0
    const val OLD_VERSION_FACTOR = 0.6
    /** Prompt block size per app (chars): a few recipes, not the whole store — every step's prompt pays for it. */
    const val BLOCK_CHARS = 1200

    fun normKey(k: String): String = k.trim().lowercase().replace('ي', 'ی').replace('ك', 'ک').replace(Regex("\\s+"), " ").take(MAX_KEY)
    private fun normText(t: String): String = t.trim().replace(Regex("\\s+"), " ")

    object Privacy {
        private fun fold(s: String): String = buildString {
            for (ch in s.lowercase()) when {
                ch in '۰'..'۹' -> append('0' + (ch - '۰'))
                ch in '٠'..'٩' -> append('0' + (ch - '٠'))
                ch == 'ي' -> append('ی'); ch == 'ك' -> append('ک')
                ch.isLetterOrDigit() -> append(ch)
            }
        }

        /** Longest run of digits (Latin/Persian/Arabic), spaces and dashes between digits ignored (phone «0912 345 6789» = 11). */
        fun longestDigitRun(s: String): Int {
            var best = 0; var cur = 0
            for (ch in s) when {
                ch.isDigit() -> { cur++; if (cur > best) best = cur }
                ch == ' ' || ch == '-' || ch == '\u00a0' -> {}
                else -> cur = 0
            }
            return best
        }

        /** Why this text may not be stored, or null if it is UI knowledge only. [userTexts] = the user's own words in this task. */
        fun refuse(kind: Kind, key: String, text: String, userTexts: List<String>): String? {
            val all = "$key $text"
            if (all.contains('@')) return "e-mail/handle"
            val low = all.lowercase()
            val url = low.indexOf("://")
            if (url >= 0) { val rest = low.substring(url + 3); val slash = rest.indexOf('/'); if (slash >= 0 && slash < rest.length - 1 && !rest[slash + 1].isWhitespace()) return "URL path" }
            if (kind == Kind.CALIBRATION) {
                if (TimelineMath.parseCalibration(text) == null) return "calibration format"
            } else if (longestDigitRun(all) >= 5) return "digit run (phone/card/code)"
            val t = fold(text)
            for (u in userTexts) {
                val f = fold(u)
                if (f.length < USER_CHUNK) continue
                var i = 0
                while (i + USER_CHUNK <= f.length) { if (t.contains(f.substring(i, i + USER_CHUNK))) return "the user's own words"; i += 2 }
            }
            return null
        }
        /** Letters/digits (spaces and punctuation removed) shared with the user's words that make a text «their content». */
        const val USER_CHUNK = 16
    }

    private fun weight(e: Entry): Double = when (e.kind) { Kind.RECIPE -> 1.2; Kind.WORKFLOW -> 1.3; Kind.CALIBRATION -> 1.1; else -> 1.0 }

    fun score(e: Entry, day: Int, appVc: Long): Double {
        val age = (day - e.lastDay).coerceAtLeast(0)
        val recency = 0.5.pow(age / HALF_LIFE_DAYS)
        val ver = if (e.vc != appVc) OLD_VERSION_FACTOR else 1.0
        return (e.ok + 1.0) / (e.fail + 1.0) * recency * ver * weight(e)
    }

    private fun app(s: Store, pkg: String, label: String, versionName: String, vc: Long, day: Int): App =
        s.apps[pkg]?.let { it.copy(label = label.ifBlank { it.label }, versionName = versionName.ifBlank { it.versionName }, vc = if (vc > 0) vc else it.vc, lastDay = maxOf(day, it.lastDay)) }
            ?: App(pkg, label, versionName, vc, day, emptyList())

    fun learn(s: Store, pkg: String, label: String, versionName: String, vc: Long, kind: Kind, key: String, text: String, day: Int,
              userTexts: List<String> = emptyList(), source: String = "model"): Result {
        val k = normKey(key); val t = normText(text).take(maxText(kind))
        if (pkg.isBlank() || k.isEmpty() || t.isEmpty()) return Result(s, Outcome.REFUSED, "empty package/key/text")
        Privacy.refuse(kind, k, t, userTexts)?.let { return Result(s, Outcome.REFUSED, it) }
        val a = app(s, pkg, label, versionName, vc, day)
        val old = a.entries.firstOrNull { it.kind == kind && it.key == k }
        val (entries, out) = when {
            old == null -> (a.entries + Entry(kind, k, t, a.vc, firstDay = day, lastDay = day, source = source)) to Outcome.ADDED
            old.text == t -> a.entries.map { if (it === old) it.copy(vc = a.vc, lastDay = day) else it } to Outcome.CONFIRMED
            else -> a.entries.map { if (it === old) Entry(kind, k, t, a.vc, firstDay = old.firstDay, lastDay = day, source = source) else it } to Outcome.CORRECTED
        }
        return Result(evict(s.copy(apps = s.apps + (pkg to a.copy(entries = entries))), day), out)
    }

    private fun dropWrong(e: Entry) = e.fail >= 2 && e.fail > e.ok

    /** Task outcome for the entries learned/used in it ([keys] = kind:key). */
    fun outcome(s: Store, pkg: String, keys: Collection<String>, success: Boolean, day: Int): Store {
        val a = s.apps[pkg] ?: return s
        if (keys.isEmpty()) return s
        val entries = a.entries.map { e ->
            if ("${e.kind.id}:${e.key}" !in keys) e
            else if (success) e.copy(ok = e.ok + 1, vc = a.vc, lastDay = day) else e.copy(fail = e.fail + 1, lastDay = day)
        }.filterNot(::dropWrong)
        return s.copy(apps = s.apps + (pkg to a.copy(entries = entries, lastDay = maxOf(day, a.lastDay))))
    }

    /** The model saw a remembered entry fail: ✗ + 1, optional [fix] replaces the text (counts reset). */
    fun wrong(s: Store, pkg: String, kind: Kind?, key: String, fix: String?, day: Int, userTexts: List<String> = emptyList()): Result {
        val a = s.apps[pkg] ?: return Result(s, Outcome.REFUSED, "nothing stored for this app")
        val k = normKey(key)
        val old = a.entries.firstOrNull { it.key == k && (kind == null || it.kind == kind) } ?: return Result(s, Outcome.REFUSED, "no entry «$k»")
        if (!fix.isNullOrBlank()) return learn(s, pkg, a.label, a.versionName, a.vc, old.kind, k, fix, day, userTexts, old.source)
        val entries = a.entries.map { if (it === old) it.copy(fail = it.fail + 1, lastDay = day) else it }.filterNot(::dropWrong)
        return Result(s.copy(apps = s.apps + (pkg to a.copy(entries = entries))), Outcome.CORRECTED)
    }

    fun forget(s: Store, pkg: String?, key: String?): Store = when {
        pkg.isNullOrBlank() -> Store()
        key.isNullOrBlank() -> s.copy(apps = s.apps - pkg)
        else -> s.apps[pkg]?.let { a -> s.copy(apps = s.apps + (pkg to a.copy(entries = a.entries.filterNot { it.key == normKey(key) }))) } ?: s
    }

    /** The app is open at [vc]: remember the version (entries keep their own vc ⇒ «older version» until confirmed). */
    fun seen(s: Store, pkg: String, label: String, versionName: String, vc: Long, day: Int): Store =
        s.apps[pkg]?.let { s.copy(apps = s.apps + (pkg to app(s, pkg, label, versionName, vc, day))) } ?: s

    fun evict(s: Store, day: Int): Store {
        var apps = s.apps.mapValues { (_, a) ->
            if (a.entries.size <= MAX_ENTRIES) a else a.copy(entries = a.entries.sortedByDescending { score(it, day, a.vc) }.take(MAX_ENTRIES))
        }
        if (apps.size > MAX_APPS) apps = apps.values.sortedByDescending { it.lastDay }.take(MAX_APPS).associateBy { it.pkg }
        var out = Store(apps)
        while (toJson(out).length > MAX_BYTES) {
            val worst = out.apps.values.flatMap { a -> a.entries.map { a to it } }.minByOrNull { (a, e) -> score(e, day, a.vc) } ?: break
            val a = worst.first
            out = out.copy(apps = out.apps + (a.pkg to a.copy(entries = a.entries.filterNot { it === worst.second })))
        }
        return out
    }

    /** Prompt block for the app on screen (empty when nothing is known). Best first, cut at [maxChars]. */
    fun block(s: Store, pkg: String, day: Int, maxChars: Int = BLOCK_CHARS): Pair<String, List<String>> {
        val a = s.apps[pkg] ?: return "" to emptyList()
        if (a.entries.isEmpty()) return "" to emptyList()
        val head = "دانسته‌های خودت از اجراهای قبلی درباره‌ی همین اپ (${a.label.ifBlank { pkg }}${if (a.versionName.isNotBlank()) "، نسخه‌ی ${a.versionName}" else ""}). " +
            "راهنماست نه حقیقت: اول با صفحه‌ی فعلی تطبیق بده؛ اگر یکی غلط بود app_memory با op=wrong (و اگر راه درست را دیدی با fix) بزن؛ چیز تازه‌ای که کار کرد با op=learn ثبت کن.\n"
        val sb = StringBuilder(head)
        val shown = ArrayList<String>()
        for (e in a.entries.sortedByDescending { score(it, day, a.vc) }) {
            val line = "- ${e.kind.fa} «${e.key}»: ${e.text} [✓${e.ok} ✗${e.fail}${if (e.vc != a.vc) "، از نسخه‌ی قبلی — اول بررسی کن" else ""}]\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line); shown.add("${e.kind.id}:${e.key}")
        }
        return (if (shown.isEmpty()) "" else sb.toString().trimEnd()) to shown
    }

    /** What is stored (for «what did you learn about X?»): one app or a one-line list of all apps. */
    fun show(s: Store, pkg: String?, day: Int): String {
        if (pkg != null) {
            val b = block(s, pkg, day, maxChars = 4000).first
            return b.ifBlank { "چیزی درباره‌ی این اپ ذخیره نشده." }
        }
        if (s.apps.isEmpty()) return "هنوز درباره‌ی هیچ اپی چیزی یاد نگرفته‌ام."
        return "اپ‌هایی که درباره‌شان چیزی یاد گرفته‌ام: " + s.apps.values.sortedByDescending { it.lastDay }
            .joinToString("، ") { "${it.label.ifBlank { it.pkg }} (${it.entries.size})" }
    }

    fun toJson(s: Store): String {
        val apps = JSONObject()
        for (a in s.apps.values) {
            val arr = JSONArray()
            for (e in a.entries) arr.put(JSONObject().put("k", e.kind.id).put("key", e.key).put("t", e.text).put("vc", e.vc).put("ok", e.ok)
                .put("fail", e.fail).put("d0", e.firstDay).put("d1", e.lastDay).put("src", e.source))
            apps.put(a.pkg, JSONObject().put("label", a.label).put("ver", a.versionName).put("vc", a.vc).put("last", a.lastDay).put("e", arr))
        }
        return JSONObject().put("v", 1).put("apps", apps).toString()
    }

    /** Lenient: a broken file or entry is skipped, never a crash (the store is a hint, not state the task depends on). */
    fun fromJson(json: String?): Store {
        if (json.isNullOrBlank()) return Store()
        return try {
            val apps = JSONObject(json).optJSONObject("apps") ?: return Store()
            val out = LinkedHashMap<String, App>()
            for (pkg in apps.keys()) {
                val o = apps.optJSONObject(pkg) ?: continue
                val arr = o.optJSONArray("e") ?: JSONArray()
                val entries = (0 until arr.length()).mapNotNull { i ->
                    val e = arr.optJSONObject(i) ?: return@mapNotNull null
                    val kind = Kind.of(e.optString("k")) ?: return@mapNotNull null
                    val key = e.optString("key"); val t = e.optString("t")
                    if (key.isBlank() || t.isBlank()) null
                    else Entry(kind, key.take(MAX_KEY), t.take(maxText(kind)), e.optLong("vc"), e.optInt("ok"), e.optInt("fail"), e.optInt("d0"), e.optInt("d1"), e.optString("src", "model"))
                }
                out[pkg] = App(pkg, o.optString("label"), o.optString("ver"), o.optLong("vc"), o.optInt("last"), entries)
            }
            Store(out)
        } catch (_: Exception) { Store() }
    }
}

/** The store's file: app-private, atomic replace (temp + rename), read leniently. No Android types (unit-tested on a temp dir). */
class AppKnowledgeFile(private val file: java.io.File) {
    @Synchronized fun load(): AppKnowledge.Store = try { AppKnowledge.fromJson(if (file.exists()) file.readText() else null) } catch (_: Exception) { AppKnowledge.Store() }
    @Synchronized fun save(s: AppKnowledge.Store): Boolean = try {
        file.parentFile?.mkdirs()
        val tmp = java.io.File(file.parentFile, file.name + ".tmp")
        tmp.writeText(AppKnowledge.toJson(s))
        tmp.renameTo(file) || run { file.delete(); tmp.renameTo(file) }
    } catch (_: Exception) { false }
}
