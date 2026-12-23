package ir.dastyar.agent

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 2.32.40 — automatic problem reports (owner spec 2026-12-24: «گزارش خودکار مشکلات», no user action). Pure logic only (no Android
 * types), table test ProblemReportTest; the Android side is ProblemReporter.kt, the facade the code calls is [Reporter].
 * docs/specs/policy-rules.md §131–§133, docs/crash-reports.md.
 *
 *  §131 [ReportText]  what a report holds and what never leaves the phone (redaction BEFORE the local file is written), its signature,
 *                     its folder path, the OS skin.
 *  §132 [ExitFilter]  which historical process exits (API 30+) are problems: ANR, native crash, init failure, excessive resource use,
 *                     a sudden kill of a process in use. Never: user stop, app update, cached/empty processes.
 *  §133 [ReportCaps]  per device: one file per signature per hour, 30 files per UTC day; the rest is only counted into the
 *                     signature folder's summary.md ([ReportSummary]).
 */
enum class ReportKind(val dir: String) { CRASH("crash"), ANR("anr"), NATIVE("native"), KILLED("killed"), NONFATAL("nonfatal") }

// ───────────────────────────────── §131 report text, signature, path, skin

object ReportText {
    const val REPO = "veloratrade/hamzad-reports"
    const val ROOT = "reports/dastyar"
    /** A local pending file and an uploaded report.md are at most this many bytes (UTF-8). */
    const val MAX_BYTES = 64 * 1024
    const val LOG_LINES = 200
    const val SIG_FRAMES = 5
    private const val STACK_CHARS = 24_000
    private const val TRACE_CHARS = 16_000
    private const val LOG_CHARS = 20_000
    private const val LINE_CHARS = 400

    // ───────── signature

    private val FRAME = Regex("""^\s*at\s+([^\s(]+)""")
    private val HEAD = Regex("""^(?:Caused by:\s*)?([A-Za-z_$][\w$]*(?:\.[\w$]+)+)(?::|\s*$)""")
    private val LAMBDA_NO = Regex("""(Lambda|lambda)\$?\d+""")
    private val SYNTH_NO = Regex("\\$\\\$ExternalSynthetic\\w*?(\\d+)")
    private val NATIVE_FRAME = Regex("""#\d+\s+pc\s+[0-9a-fA-F]+\s+(\S+)(?:\s+\(([^)+\s]+)(?:\+\d+)?\))?""")
    private val SIGNAL = Regex("""\b(SIG[A-Z]{3,6})\b""")

    /** The exception class and the frames of the root cause (the last «Caused by:» block), no messages, no line numbers. */
    fun rootCause(stack: String): Pair<String, List<String>> {
        val lines = stack.lines()
        var start = -1
        for (i in lines.indices) if (lines[i].trim().startsWith("Caused by:")) start = i
        if (start < 0) start = lines.indexOfFirst { val t = it.trim(); !t.startsWith("at ") && HEAD.containsMatchIn(t) }
        if (start < 0) return "" to lines.mapNotNull { FRAME.find(it)?.groupValues?.get(1) }
        val cls = HEAD.find(lines[start].trim())?.groupValues?.get(1).orEmpty()
        val frames = ArrayList<String>()
        for (i in start + 1 until lines.size) {
            val l = lines[i].trim()
            if (l.startsWith("Caused by:") || l.startsWith("Suppressed:")) break
            FRAME.find(l)?.let { frames.add(it.groupValues[1]) }
        }
        return cls to frames
    }

    /** One frame without generated-class numbers (stable across builds). */
    fun normalizeFrame(frame: String): String =
        frame.replace(SYNTH_NO) { it.value.dropLast(it.groupValues[1].length) }.replace(LAMBDA_NO) { it.groupValues[1] }

    /** 12 hex chars: SHA-256 of the type and the top [SIG_FRAMES] frames. */
    fun hash(type: String, frames: List<String>): String {
        val key = (listOf(type) + frames.take(SIG_FRAMES).map(::normalizeFrame)).joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).take(6).joinToString("") { "%02x".format(it) }
    }

    /**
     * The signature of a Java/Kotlin stack (crash, nonfatal): root-cause exception type + its top 5 frames. A non-fatal with no
     * throwable of its own ([Reporter.problem]) carries its tag in the type, so two problems in one function stay apart.
     */
    fun signature(stack: String, tag: String = ""): String {
        val (cls, frames) = rootCause(stack)
        return hash(if (tag.isEmpty()) cls else "$cls/$tag", frames)
    }

    /** The «main» thread's Java frames of an ANR trace (getTraceInputStream text). */
    fun anrFrames(trace: String): List<String> {
        val lines = trace.lines()
        val i = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (i < 0) return emptyList()
        val out = ArrayList<String>()
        for (j in i + 1 until lines.size) {
            val l = lines[j]
            if (l.isBlank()) break
            FRAME.find(l)?.let { out.add(it.groupValues[1]) }
        }
        return out
    }

    /** Native frames «library function» of a tombstone (text form; the binary form gives library names only), and the signal. */
    fun nativeFrames(trace: String): Pair<String, List<String>> {
        val sig = SIGNAL.find(trace)?.groupValues?.get(1) ?: "SIGNAL"
        val frames = NATIVE_FRAME.findAll(trace).map { m ->
            val lib = m.groupValues[1].substringAfterLast('/')
            val fn = m.groupValues[2]
            if (fn.isEmpty()) lib else "$lib $fn"
        }.toList()
        return sig to frames
    }

    fun anrSignature(trace: String): String = hash("ANR", anrFrames(trace))
    fun nativeSignature(trace: String): String = nativeFrames(trace).let { (s, f) -> hash("native/$s", f) }
    fun killedSignature(reason: String, importance: String): String = hash("killed/$reason/$importance", emptyList())

    /** Printable runs of a binary trace (API 31+ native tombstones are protobuf), so frames/signals can still be read. */
    fun printable(bytes: ByteArray, minRun: Int = 5, max: Int = TRACE_CHARS): String {
        val looksText = bytes.isNotEmpty() && bytes.take(512).count { val b = it.toInt() and 0xff; b == 9 || b == 10 || b == 13 || b in 32..126 || b >= 0x80 } >= minOf(512, bytes.size) * 95 / 100
        if (looksText) return String(bytes, Charsets.UTF_8).take(max)
        val sb = StringBuilder(); val run = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xff
            if (c in 32..126) run.append(c.toChar()) else { if (run.length >= minRun) sb.append(run).append('\n'); run.setLength(0) }
            if (sb.length > max) break
        }
        if (run.length >= minRun) sb.append(run)
        return sb.toString().take(max)
    }

    // ───────── redaction (owner: no personal data, no text of the user's messages/speech)

    private const val FA_LETTERS = "\\u0600-\\u065F\\u066E-\\u06EF\\u06FA-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF\\uFB50-\\uFDFF\\uFE70-\\uFEFF"
    private const val DIGIT = "[0-9\\u06F0-\\u06F9\\u0660-\\u0669]"
    private val SPEECH = Regex("""«[^»\n]*(?:»|(?=\n)|$)|“[^”\n]*(?:”|(?=\n)|$)""")
    private const val TEXT_KEYS = "text|said|heard|live|cloud|plain|transcript|query|q|body|message|msg|request|reply|answer|name|contact|callee|recipient|to|from|title|caption|prompt|question|song|artist|label|subject|address|user|username|userName|accountName|account_name|authAccount|account|email|phone|number"
    private val JSON_TEXT = Regex("\"(" + TEXT_KEYS + ")\"\\s*:\\s*\"(?:[^\"\\\\\\n]|\\\\.)*\"")
    private val KV_TEXT = Regex("(?<![\\w.])(" + TEXT_KEYS + ")\\s*=\\s*(?:\"[^\"\\n]*\"|'[^'\\n]*'|[^\\s,;&)\\]\\}]+)")
    private val QUOTED = Regex("\"([^\"\\n]*)\"")
    private val PLAIN_ID = Regex("[A-Za-z0-9_.\\-/:]{0,48}")
    private val URL = Regex("""\b([a-zA-Z][a-zA-Z0-9+.\-]{1,15})://([^\s/?#"'<>»]*)[^\s"'<>»]*""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val SECRET_KV = Regex("(?i)\\b(api[_-]?key|key|token|access_token|refresh_token|secret|password|passwd|pwd|auth|authorization|cookie|otp|pin)\\s*[=:]\\s*[^\\s,;&)\\]\\}]+")
    private val TOKENS = listOf(
        Regex("""AIza[0-9A-Za-z_\-]{20,}"""),
        Regex("""\bgithub_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}"""),
        Regex("""(?i)\bbearer\s+[A-Za-z0-9._\-~+/=]+"""),
        Regex("""\bsk-[A-Za-z0-9_\-]{16,}"""),
        Regex("""\bya29\.[A-Za-z0-9_.\-]+"""),
        Regex("""\beyJ[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+\.[A-Za-z0-9_\-]+"""),
    )
    private val LONG_MIXED = Regex("""(?<![\w$])(?=[A-Za-z0-9_\-+/=]*\d)(?=[A-Za-z0-9_\-+/=]*[A-Za-z])[A-Za-z0-9_\-+/=]{32,}(?![\w$])""")
    private val LONG_HEX = Regex("""\b[0-9a-fA-F]{16,}\b""")
    private val SHARED = Regex("""(/storage/emulated/\d+|/sdcard|/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}|/mnt/media_rw/[^/\s]+)/[^\n:'")\]«»]+""")
    private val DOWNLOAD_NAME = Regex("""\b(Download|Music|Movies|Pictures|DCIM|Documents|Recordings)/[^\n:'")\]«»]+""")
    private val IPV4 = Regex("""(?<![\w.])(?:\d{1,3}\.){3}\d{1,3}(?![\w.])""")
    private val IPV6 = Regex("""(?<![\w:])(?:[0-9A-Fa-f]{1,4}:){7}[0-9A-Fa-f]{1,4}(?![\w:])|(?<![\w:])(?:[0-9A-Fa-f]{1,4}:){1,6}:(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4}){0,5})?(?![\w:])""")
    private val PHONE = Regex("(?<![\\w.+])(?:\\+|00)?\\(?" + DIGIT + "{2,4}\\)?(?:[ \\-]?" + DIGIT + "{2,5}){1,5}(?![\\w])")
    private val LONG_NUMBER = Regex("""(?<![\w.])\d{7,}(?![\w])""")
    private val FA_NUMBER = Regex("""[\u06F0-\u06F9\u0660-\u0669]{4,}""")
    private val FA_TEXT = Regex("[" + FA_LETTERS + "](?:[" + FA_LETTERS + "\\u200C\\u200F\\s]*[" + FA_LETTERS + "])?")
    private val HANDLE = Regex("""(?<![\w.@])@[A-Za-z0-9_.]{3,}""")

    /**
     * §131: removes from a stack trace, trace or log line what could identify a person or carry what they said: the text of the user's
     * messages and speech («…» quotes, text-like key=value / JSON fields, quoted free text, any Persian/Arabic-script words), e-mail
     * addresses and account names, tokens and secrets, URL paths and queries (scheme and host kept), file names in shared storage,
     * IP addresses (v4/v6), phone numbers and long digit runs (Latin and Persian digits), long ids. Stack frames keep their class,
     * method and line number. Runs BEFORE anything is written on the phone or sent.
     */
    fun redact(text: String): String {
        var s = text
        s = SPEECH.replace(s) { m -> val close = m.value.last(); m.value.first() + "[text]" + (if (close == '»' || close == '”') close.toString() else "") }
        s = JSON_TEXT.replace(s) { "\"" + it.groupValues[1] + "\":\"[text]\"" }
        s = KV_TEXT.replace(s) { it.groupValues[1] + "=[text]" }
        for (t in TOKENS) s = t.replace(s, "[token]")
        s = SECRET_KV.replace(s) { it.groupValues[1] + "=[token]" }
        s = URL.replace(s) { it.groupValues[1] + "://" + it.groupValues[2] + "/[…]" }
        s = QUOTED.replace(s) { m -> if (PLAIN_ID.matches(m.groupValues[1])) m.value else "\"[text]\"" }
        s = EMAIL.replace(s, "[email]")
        s = HANDLE.replace(s, "@[account]")
        s = SHARED.replace(s) { it.groupValues[1] + "/[file]" }
        s = DOWNLOAD_NAME.replace(s) { it.groupValues[1] + "/[file]" }
        s = IPV4.replace(s, "[ip]")
        s = IPV6.replace(s, "[ip]")
        s = PHONE.replace(s) { m -> if (m.value.count { it.isDigit() } >= 10) "[number]" else m.value }
        s = LONG_NUMBER.replace(s, "[number]")
        s = FA_NUMBER.replace(s, "[number]")
        s = FA_TEXT.replace(s, "[fa]")
        s = LONG_MIXED.replace(s, "[id]")
        s = LONG_HEX.replace(s, "[hex]")
        return s
    }

    /** The newest [LOG_LINES] lines of the app's own log, each redacted and clipped. */
    fun logTail(lines: List<String>, max: Int = LOG_LINES): List<String> =
        lines.takeLast(max).map { l -> redact(l).let { if (it.length > LINE_CHARS) it.take(LINE_CHARS) + "…" else it } }

    /** [text] cut to [max] chars: head and tail, marked in the middle. */
    fun clip(text: String, max: Int): String {
        if (text.length <= max) return text
        val mark = "\n…(cut)…\n"
        val head = (max - mark.length) * 2 / 3
        return text.substring(0, head) + mark + text.substring(text.length - (max - mark.length - head))
    }

    // ───────── path

    private val SIG_RE = Regex("[0-9a-f]{12}")
    private val DEV_RE = Regex("[0-9a-f]{8}")

    /** The short device id: the first 8 hex digits of the random install UUID (never IMEI / Android ID). */
    fun shortDevice(uuid: String): String = uuid.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }.take(8).padEnd(8, '0')

    fun utcStamp(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))
    fun utcDay(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** reports/dastyar/<type>/<sig>/<UTC datetime>_<short device id>/report.md */
    fun path(kind: ReportKind, sig: String, timeMs: Long, device: String): String {
        require(SIG_RE.matches(sig) && DEV_RE.matches(device)) { "bad signature or device id" }
        return "$ROOT/${kind.dir}/$sig/${utcStamp(timeMs)}_$device/report.md"
    }

    fun summaryPath(kind: ReportKind, sig: String): String {
        require(SIG_RE.matches(sig)) { "bad signature" }
        return "$ROOT/${kind.dir}/$sig/summary.md"
    }

    // ───────── OS skin

    /** The system properties [osSkin] reads. */
    val SKIN_PROPS = listOf(
        "ro.mi.os.version.incremental", "ro.mi.os.version.name", "ro.miui.ui.version.name", "ro.build.version.incremental",
        "ro.build.version.oneui", "hw_sc.build.platform.version", "ro.build.version.magic", "ro.build.version.emui",
        "ro.build.version.realmeui", "ro.build.version.oplusrom", "ro.build.version.opporom", "ro.tranos.type", "ro.tranos.version",
        "ro.vivo.os.build.display.id", "ro.vivo.os.name", "ro.vivo.os.version", "ro.build.version.ota", "ro.oxygen.version",
    )

    private fun clean(v: String?): String = v.orEmpty().trim().filter { it in ' '..'~' }.take(60)

    /** The OS skin and its version from system properties, or «stock» when none shows (Pixel, emulator). */
    fun osSkin(props: Map<String, String>, manufacturer: String): String {
        fun p(k: String) = clean(props[k])
        val m = manufacturer.trim().lowercase()
        val hyper = p("ro.mi.os.version.incremental").ifEmpty { p("ro.mi.os.version.name") }
        if (hyper.isNotEmpty()) return "HyperOS $hyper"
        val miui = p("ro.miui.ui.version.name")
        if (miui.isNotEmpty()) return "MIUI ${miui.removePrefix("V")}"
        val oneUi = p("ro.build.version.oneui").toIntOrNull()
        if (oneUi != null && oneUi > 0) {
            val major = oneUi / 10000; val minor = (oneUi / 100) % 100; val patch = oneUi % 100
            return "One UI $major.$minor" + if (patch > 0) ".$patch" else ""
        }
        val harmony = p("hw_sc.build.platform.version")
        if (harmony.isNotEmpty()) return "HarmonyOS $harmony"
        val magic = p("ro.build.version.magic")
        if (magic.isNotEmpty()) return magic.replace("MagicUI_", "MagicUI ").replace("MagicOS_", "MagicOS ")
        val emui = p("ro.build.version.emui")
        if (emui.isNotEmpty()) return emui.replace("EmotionUI_", "EMUI ").replace("MagicUI_", "MagicUI ")
        val realme = p("ro.build.version.realmeui")
        if (realme.isNotEmpty()) return "realme UI ${realme.removePrefix("V")}"
        val oplus = p("ro.build.version.oplusrom").ifEmpty { p("ro.build.version.opporom") }
        if (oplus.isNotEmpty()) {
            val name = when { m.contains("realme") -> "realme UI"; m.contains("oneplus") -> "OxygenOS"; else -> "ColorOS" }
            return "$name ${oplus.removePrefix("V")}"
        }
        val oxygen = p("ro.oxygen.version")
        if (oxygen.isNotEmpty()) return "OxygenOS $oxygen"
        val tranType = p("ro.tranos.type").lowercase(); val tranVer = p("ro.tranos.version")
        if (tranType.isNotEmpty() || tranVer.isNotEmpty()) {
            val name = when (tranType) { "hios" -> "HiOS"; "xos" -> "XOS"; "itel" -> "itel OS"; "" -> "Transsion OS"; else -> tranType.uppercase() }
            return listOf(name, tranVer.replace(Regex("(?i)^(hios|xos|itel)\\s*"), "")).filter { it.isNotEmpty() }.joinToString(" ")
        }
        val vivo = p("ro.vivo.os.build.display.id")
        if (vivo.isNotEmpty()) return vivo.replace('_', ' ')
        val vivoName = p("ro.vivo.os.name")
        if (vivoName.isNotEmpty()) return listOf(vivoName, p("ro.vivo.os.version")).filter { it.isNotEmpty() }.joinToString(" ")
        return "stock"
    }

    // ───────── body

    data class Meta(
        val kind: ReportKind, val timeMs: Long, val zone: TimeZone, val process: String, val manufacturer: String, val model: String,
        val androidRelease: String, val sdk: Int, val skin: String, val appVersion: String, val versionCode: Int,
    )

    fun localTime(ms: Long, zone: TimeZone): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).apply { timeZone = zone }.format(Date(ms)) + " (" + zone.id + ")"

    /**
     * report.md: ONLY type, time with zone, process, device maker/model, Android version + skin, app version + versionCode, the stack
     * trace (and for an ANR / native crash the redacted system trace) and at most the last 200 lines of the app's own log. Everything
     * passes [redact]; the whole file stays ≤ [MAX_BYTES].
     */
    fun body(m: Meta, stack: String, log: List<String>, trace: String = ""): String {
        val head = buildString {
            append("# ").append(m.kind.dir).append('\n')
            append("- type: ").append(m.kind.dir).append('\n')
            append("- time: ").append(localTime(m.timeMs, m.zone)).append(" · ").append(utcStamp(m.timeMs)).append('\n')
            append("- process: ").append(clean(redact(m.process))).append('\n')
            append("- device: ").append(clean(m.manufacturer)).append(' ').append(clean(m.model)).append('\n')
            append("- android: ").append(clean(m.androidRelease)).append(" (SDK ").append(m.sdk).append(") · ").append(clean(m.skin).ifEmpty { "stock" }).append('\n')
            append("- app: ").append(clean(m.appVersion)).append(" (").append(m.versionCode).append(")\n")
        }
        val st = redact(clip(stack, STACK_CHARS)).trimEnd()
        val tr = if (trace.isBlank()) "" else redact(clip(trace, TRACE_CHARS)).trimEnd()
        var lines = logTail(log)
        fun render(): String = buildString {
            append(head)
            append("\n## stack trace\n```\n").append(st.ifEmpty { "(none)" }).append("\n```\n")
            if (tr.isNotEmpty()) append("\n## system trace\n```\n").append(tr).append("\n```\n")
            append("\n## app log (last ").append(lines.size).append(" lines)\n```\n").append(lines.joinToString("\n")).append("\n```\n")
        }
        while (lines.joinToString("\n").length > LOG_CHARS && lines.isNotEmpty()) lines = lines.drop(1)
        var out = render()
        while (out.toByteArray(Charsets.UTF_8).size > MAX_BYTES && lines.isNotEmpty()) { lines = lines.drop(maxOf(1, lines.size / 5)); out = render() }
        if (out.toByteArray(Charsets.UTF_8).size > MAX_BYTES) out = String(out.toByteArray(Charsets.UTF_8).copyOf(MAX_BYTES - 16), Charsets.UTF_8).trimEnd('\uFFFD') + "\n…(cut)\n"
        return out
    }
}

// ───────────────────────────────── §132 which historical exits are problems

/**
 * API 30+ ActivityManager.getHistoricalProcessExitReasons, read at each start of the main process; only exits newer than the last one
 * seen. Values mirror android.app.ApplicationExitInfo (REASON_*, RunningAppProcessInfo.IMPORTANCE_*). One decision point.
 * - ANR ⇒ anr, CRASH_NATIVE ⇒ native, INITIALIZATION_FAILURE / EXCESSIVE_RESOURCE_USAGE ⇒ killed (whatever the importance).
 * - CRASH (Java) ⇒ none: the uncaught-exception handler of that process already wrote it (no double report).
 * - a kill (SIGNALED, LOW_MEMORY, OTHER, UNKNOWN, DEPENDENCY_DIED, FREEZER) ⇒ killed only for a process in use (importance ≤
 *   PERCEPTIBLE: foreground, foreground service, visible, perceptible) and not a «remove task» (swiped away) or force stop.
 * - USER_REQUESTED, USER_STOPPED, PACKAGE_UPDATED, PACKAGE_STATE_CHANGE, PERMISSION_CHANGE, EXIT_SELF, any cached/empty/background
 *   kill ⇒ none (normal closings).
 */
object ExitFilter {
    const val REASON_UNKNOWN = 0; const val REASON_EXIT_SELF = 1; const val REASON_SIGNALED = 2; const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4; const val REASON_CRASH_NATIVE = 5; const val REASON_ANR = 6; const val REASON_INITIALIZATION_FAILURE = 7
    const val REASON_PERMISSION_CHANGE = 8; const val REASON_EXCESSIVE_RESOURCE_USAGE = 9; const val REASON_USER_REQUESTED = 10
    const val REASON_USER_STOPPED = 11; const val REASON_DEPENDENCY_DIED = 12; const val REASON_OTHER = 13; const val REASON_FREEZER = 14
    const val REASON_PACKAGE_STATE_CHANGE = 15; const val REASON_PACKAGE_UPDATED = 16
    const val IMPORTANCE_FOREGROUND = 100; const val IMPORTANCE_FOREGROUND_SERVICE = 125; const val IMPORTANCE_VISIBLE = 200
    const val IMPORTANCE_PERCEPTIBLE = 230; const val IMPORTANCE_SERVICE = 300; const val IMPORTANCE_CACHED = 400; const val IMPORTANCE_GONE = 1000
    /** At most this many exits are turned into reports per start. */
    const val MAX_PER_START = 10

    private val USER_ACTION = Regex("(?i)remove task|force[ -]?stop|user request|stop user|swipe|clear data|uninstall|install package|package update")

    fun decide(reason: Int, importance: Int, timestamp: Long, lastSeen: Long, description: String?): ReportKind? {
        if (timestamp <= lastSeen) return null
        return when (reason) {
            REASON_ANR -> ReportKind.ANR
            REASON_CRASH_NATIVE -> ReportKind.NATIVE
            REASON_INITIALIZATION_FAILURE, REASON_EXCESSIVE_RESOURCE_USAGE -> ReportKind.KILLED
            REASON_SIGNALED, REASON_LOW_MEMORY, REASON_OTHER, REASON_UNKNOWN, REASON_DEPENDENCY_DIED, REASON_FREEZER ->
                if (importance in 1..IMPORTANCE_PERCEPTIBLE && !USER_ACTION.containsMatchIn(description.orEmpty())) ReportKind.KILLED else null
            else -> null
        }
    }

    fun reasonName(reason: Int): String = when (reason) {
        REASON_EXIT_SELF -> "EXIT_SELF"; REASON_SIGNALED -> "SIGNALED"; REASON_LOW_MEMORY -> "LOW_MEMORY"; REASON_CRASH -> "CRASH"
        REASON_CRASH_NATIVE -> "CRASH_NATIVE"; REASON_ANR -> "ANR"; REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"; REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        REASON_USER_REQUESTED -> "USER_REQUESTED"; REASON_USER_STOPPED -> "USER_STOPPED"; REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        REASON_OTHER -> "OTHER"; REASON_FREEZER -> "FREEZER"; REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"; else -> "UNKNOWN"
    }

    fun importanceName(importance: Int): String = when {
        importance <= 0 -> "unknown"
        importance <= IMPORTANCE_FOREGROUND -> "foreground"
        importance <= IMPORTANCE_FOREGROUND_SERVICE -> "foreground-service"
        importance <= IMPORTANCE_VISIBLE -> "visible"
        importance <= IMPORTANCE_PERCEPTIBLE -> "perceptible"
        importance < IMPORTANCE_CACHED -> "service"
        else -> "cached"
    }

    /** The «stack» line of a report made from an exit (no description text: it can hold a package/file name; it is redacted anyway). */
    fun headline(reason: Int, importance: Int, status: Int): String =
        "ApplicationExitInfo: ${reasonName(reason)} (importance ${importanceName(importance)}, status $status)"
}

// ───────────────────────────────── §133 per-device caps

/**
 * Per device, so a crash loop can never get the token blocked: each signature at most one file per hour, at most 30 files per UTC day;
 * everything over that is only counted and written into the signature folder's summary.md (at most one summary write per signature
 * per hour, at most [SUMMARY_PER_DAY] summary writes per day). One decision point: [admit].
 */
object ReportCaps {
    const val PER_SIG_MS = 60L * 60 * 1000
    const val PER_DAY = 30
    const val SUMMARY_PER_DAY = 30

    data class State(val day: String = "", val files: Int = 0, val summaries: Int = 0, val lastBySig: Map<String, Long> = emptyMap(),
                     val summaryAt: Map<String, Long> = emptyMap(), val counts: Map<String, Int> = emptyMap())

    enum class Verdict { SEND, COUNT }

    private fun today(s: State, now: Long): State {
        val d = ReportText.utcDay(now)
        return if (s.day == d) s else s.copy(day = d, files = 0, summaries = 0)
    }

    private fun recent(last: Long?, now: Long) = last != null && now - last in 0 until PER_SIG_MS

    /** [key] = «<type>/<sig>». */
    fun admit(s0: State, key: String, now: Long): Verdict {
        val s = today(s0, now)
        return if (s.files >= PER_DAY || recent(s.lastBySig[key], now)) Verdict.COUNT else Verdict.SEND
    }

    fun sent(s0: State, key: String, now: Long): State {
        val s = today(s0, now)
        return s.copy(files = s.files + 1, lastBySig = (s.lastBySig + (key to now)).filterValues { now - it < 2 * PER_SIG_MS })
    }

    /** One occurrence (or [n]) over the caps: counted for today's summary row of [key]. */
    fun count(s0: State, key: String, now: Long, n: Int = 1): State {
        val s = today(s0, now)
        if (n <= 0) return s
        val k = "$key|${s.day}"
        return s.copy(counts = s.counts + (k to (s.counts[k] ?: 0) + n))
    }

    /** Summary rows due now: a counted key whose summary was not written in the last hour (an older day's count is due at once). */
    fun summariesDue(s0: State, now: Long): List<String> {
        val s = today(s0, now)
        if (s.summaries >= SUMMARY_PER_DAY) return emptyList()
        return s.counts.filter { it.value > 0 }.keys.filter { k ->
            val key = k.substringBefore('|'); val day = k.substringAfter('|')
            day != s.day || !recent(s.summaryAt[key], now)
        }.sorted().take(SUMMARY_PER_DAY - s.summaries)
    }

    fun summaryWritten(s0: State, countKey: String, now: Long): State {
        val s = today(s0, now)
        val key = countKey.substringBefore('|')
        return s.copy(summaries = s.summaries + 1, counts = s.counts - countKey,
            summaryAt = (s.summaryAt + (key to now)).filterValues { now - it < 2 * PER_SIG_MS })
    }

    // tiny line format (state.txt in the app's private reports folder)
    fun encode(s: State): String = buildString {
        append("v=1\nday=").append(s.day).append("\nfiles=").append(s.files).append("\nsummaries=").append(s.summaries).append('\n')
        s.lastBySig.forEach { (k, v) -> append("last=").append(k).append(' ').append(v).append('\n') }
        s.summaryAt.forEach { (k, v) -> append("sum=").append(k).append(' ').append(v).append('\n') }
        s.counts.forEach { (k, v) -> append("count=").append(k).append(' ').append(v).append('\n') }
    }

    fun decode(text: String?): State {
        if (text.isNullOrBlank() || !text.startsWith("v=1")) return State()
        var s = State()
        for (l in text.lines()) {
            val i = l.indexOf('='); if (i <= 0) continue
            val k = l.substring(0, i); val v = l.substring(i + 1)
            fun pair(): Pair<String, String>? = v.lastIndexOf(' ').takeIf { it > 0 }?.let { v.substring(0, it) to v.substring(it + 1) }
            when (k) {
                "day" -> s = s.copy(day = v)
                "files" -> s = s.copy(files = v.toIntOrNull() ?: 0)
                "summaries" -> s = s.copy(summaries = v.toIntOrNull() ?: 0)
                "last" -> pair()?.let { (a, b) -> b.toLongOrNull()?.let { s = s.copy(lastBySig = s.lastBySig + (a to it)) } }
                "sum" -> pair()?.let { (a, b) -> b.toLongOrNull()?.let { s = s.copy(summaryAt = s.summaryAt + (a to it)) } }
                "count" -> pair()?.let { (a, b) -> b.toIntOrNull()?.let { s = s.copy(counts = s.counts + (a to it)) } }
            }
        }
        return s
    }
}

/** summary.md of one signature folder: one row per UTC day and device with the occurrences that were not sent as files. */
object ReportSummary {
    const val MAX_ROWS = 120
    private val ROW = Regex("""^\| (\d{4}-\d{2}-\d{2}) \| ([0-9a-f]{8}) \| (\d+) \| ([^|]*) \|$""")

    data class Row(val day: String, val device: String, val count: Int, val updated: String)

    fun rows(md: String?): List<Row> = md.orEmpty().lines().mapNotNull { l ->
        ROW.matchEntire(l.trim())?.groupValues?.let { Row(it[1], it[2], it[3].toIntOrNull() ?: 0, it[4].trim()) }
    }

    fun merge(existing: String?, kind: ReportKind, sig: String, day: String, device: String, add: Int, nowMs: Long): String {
        val now = ReportText.utcStamp(nowMs)
        val old = rows(existing)
        val mine = old.firstOrNull { it.day == day && it.device == device }
        val next = (old.filterNot { it.day == day && it.device == device } + Row(day, device, (mine?.count ?: 0) + add, now))
            .sortedWith(compareByDescending<Row> { it.day }.thenBy { it.device }).take(MAX_ROWS)
        return buildString {
            append("# summary · ").append(kind.dir).append('/').append(sig).append('\n')
            append("Occurrences not sent as their own file (per device: 1 file per signature per hour, 30 files per UTC day).\n\n")
            append("| day (UTC) | device | not sent | updated (UTC) |\n|---|---|---|---|\n")
            next.forEach { append("| ").append(it.day).append(" | ").append(it.device).append(" | ").append(it.count).append(" | ").append(it.updated).append(" |\n") }
        }
    }
}

/** The local pending file: one header line, then the redacted report.md. One file per type+signature; a repeat only raises n. */
object PendingReport {
    private val HEAD = Regex("""^velora-report v1 kind=([a-z]+) sig=([0-9a-f]{12}) t=(\d+) n=(\d+)$""")

    data class P(val kind: ReportKind, val sig: String, val timeMs: Long, val n: Int, val body: String)

    fun fileName(kind: ReportKind, sig: String) = "${kind.dir}-$sig.md"
    fun isName(name: String) = Regex("""^(crash|anr|native|killed|nonfatal)-[0-9a-f]{12}\.md$""").matches(name)

    fun encode(p: P): String = "velora-report v1 kind=${p.kind.dir} sig=${p.sig} t=${p.timeMs} n=${p.n}\n" + p.body

    fun decode(text: String): P? {
        val nl = text.indexOf('\n'); if (nl <= 0) return null
        val m = HEAD.matchEntire(text.substring(0, nl)) ?: return null
        val kind = ReportKind.values().firstOrNull { it.dir == m.groupValues[1] } ?: return null
        return P(kind, m.groupValues[2], m.groupValues[3].toLong(), m.groupValues[4].toInt(), text.substring(nl + 1))
    }

    /** The same type+signature again before it was sent: one more occurrence, the first report kept. */
    fun again(old: P): P = old.copy(n = old.n + 1)
}
