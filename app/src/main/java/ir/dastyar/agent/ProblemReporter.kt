package ir.dastyar.agent

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 2.32.40 §131–§133: automatic problem reports, Android side (pure logic: ProblemReport.kt; facade: [Reporter]).
 *
 * - Every process: an uncaught crash ([onCrash], called from DastyarApp's handler next to CrashLog) and every [Reporter] call write ONE
 *   small redacted file (≤ 64 KB) in the app's private `files/reports/pending/` (one file per type+signature; a repeat only raises its
 *   count; at most [MAX_PENDING] files). Nothing is sent at that moment; a crash inside the reporter cannot re-enter it.
 * - Main process start ([onAppStart]): on API 30+ the new ApplicationExitInfo entries since the last one seen (§132; the first start of
 *   this version only records where it starts), then [schedule]: WorkManager, network required, exponential backoff. No battery
 *   exemption needed (works with Samsung «بهینه» and Xiaomi's default saver: the job runs whenever the system allows it).
 * - [SendWorker] applies the per-device caps (§133) and writes `reports/dastyar/<type>/<sig>/<UTC>_<device>/report.md` in
 *   veloratrade/hamzad-reports; over the caps only the signature's summary.md is updated.
 * - Off (nothing written, nothing sent) without BuildConfig.REPORTS_TOKEN (debug/PR builds, a release build without the secret) and on an
 *   emulator (CI runs the release APK; it must not fill the reports repo). On an emulator `adb shell setprop debug.velora.reports 1` turns
 *   it on for one CI self-test; `debug.velora.reports.selftest 1` then files one synthetic non-fatal at start.
 */
object ProblemReporter {
    private const val DIR = "reports"
    private const val PENDING = "pending"
    private const val STATE = "state.txt"
    private const val PREFS = "velora_reports"
    private const val WORK = "velora-problem-reports"
    const val MAX_PENDING = 20
    private const val MAX_AGE_MS = 14L * 24 * 60 * 60 * 1000

    @Volatile private var app: Application? = null
    @Volatile private var on = false
    @Volatile private var mainProcess = false
    @Volatile private var deviceShort = "00000000"
    private val busy = ThreadLocal<Boolean>()
    private val lock = Any()
    private val io by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "velora-reports").apply { isDaemon = true } } }

    val tokenPresent: Boolean get() = BuildConfig.REPORTS_TOKEN.isNotEmpty()

    private fun prop(name: String): String = try {
        val c = Class.forName("android.os.SystemProperties")
        (c.getMethod("get", String::class.java).invoke(null, name) as? String).orEmpty()
    } catch (_: Throwable) { "" }

    fun isEmulator(): Boolean = prop("ro.kernel.qemu") == "1" || prop("ro.boot.qemu") == "1" ||
        Build.HARDWARE.orEmpty().let { it == "ranchu" || it == "goldfish" } || Build.FINGERPRINT.orEmpty().startsWith("generic")

    /** Application.onCreate of every process. Never throws. */
    fun install(a: Application) {
        try {
            app = a
            on = tokenPresent && (!isEmulator() || prop("debug.velora.reports") == "1")
            if (!on) { Reporter.install(null); return }
            mainProcess = processName() == a.packageName
            deviceShort = ReportText.shortDevice(deviceId(a))
            Reporter.install { tag, t, what -> nonFatal(tag, t, what) }
            if (mainProcess) onAppStart(a)
        } catch (_: Throwable) { Reporter.install(null) }
    }

    private fun deviceId(c: Context): String {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getString("device_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("device_id", it).apply() }
    }

    private fun processName(): String = try {
        if (Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else File("/proc/self/cmdline").readText().trim { it <= ' ' || it == '\u0000' }
    } catch (_: Throwable) { "" }

    private fun dir(c: Context) = File(c.filesDir, DIR)
    private fun pendingDir(c: Context) = File(dir(c), PENDING)

    private fun skin(): String = try {
        ReportText.osSkin(ReportText.SKIN_PROPS.associateWith { prop(it) }.filterValues { it.isNotBlank() }, Build.MANUFACTURER.orEmpty())
    } catch (_: Throwable) { "" }

    private fun meta(kind: ReportKind, time: Long, process: String) = ReportText.Meta(
        kind, time, TimeZone.getDefault(), process, Build.MANUFACTURER.orEmpty(), Build.MODEL.orEmpty(), Build.VERSION.RELEASE.orEmpty(),
        Build.VERSION.SDK_INT, skin(), BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
    )

    private fun stackOf(t: Throwable): String {
        val sw = java.io.StringWriter()
        t.printStackTrace(java.io.PrintWriter(sw))
        return sw.toString()
    }

    /** Writes (or counts) one pending report. Runs in a crash handler too: no network, no WorkManager, never throws. */
    private fun save(c: Context, kind: ReportKind, sig: String, time: Long, body: () -> String): Boolean {
        if (busy.get() == true) return false
        busy.set(true)
        try {
            synchronized(lock) {
                val d = pendingDir(c); d.mkdirs()
                val f = File(d, PendingReport.fileName(kind, sig))
                val old = if (f.isFile && f.length() in 1..(ReportText.MAX_BYTES + 512L)) PendingReport.decode(f.readText()) else null
                if (old == null && (d.list()?.count { PendingReport.isName(it) } ?: 0) >= MAX_PENDING) return false
                val next = old?.let(PendingReport::again) ?: PendingReport.P(kind, sig, time, 1, body())
                val tmp = File(d, f.name + "." + android.os.Process.myPid() + ".tmp")
                tmp.writeText(PendingReport.encode(next))
                if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) { tmp.delete(); return false } }
                return true
            }
        } catch (_: Throwable) { return false } finally { busy.set(false) }
    }

    private fun logLines(): List<String> = try { AudioDiag.lines().takeLast(ReportText.LOG_LINES) } catch (_: Throwable) { emptyList() }

    /** From DastyarApp's uncaught-exception handler (any process, any thread), before the process dies. */
    fun onCrash(thread: Thread, e: Throwable) {
        if (!on) return
        val c = app ?: return
        try {
            val stack = "thread: " + thread.name + "\n" + stackOf(e)
            val sig = ReportText.signature(ReportText.redact(stack))
            val now = System.currentTimeMillis()
            save(c, ReportKind.CRASH, sig, now) { ReportText.body(meta(ReportKind.CRASH, now, processName()), stack, logLines()) }
        } catch (_: Throwable) {}
    }

    private fun nonFatal(tag: String, t: Throwable?, what: String?) {
        if (!on || busy.get() == true) return
        val c = app ?: return
        val now = System.currentTimeMillis()
        val ex = t ?: ReportedProblem(tag, what.orEmpty()).apply {
            stackTrace = stackTrace.filterNot { it.className.startsWith("ir.dastyar.agent.Reporter") || it.className.startsWith("ir.dastyar.agent.ProblemReporter") }.toTypedArray()
        }
        val stack = "tag: " + tag + "\n" + stackOf(ex)
        val logs = logLines()
        val process = processName()
        // off the caller's thread (it may be the main thread or a capture loop): redaction and the file write cost a few ms
        io.execute {
            val sig = ReportText.signature(ReportText.redact(stack), if (t == null) tag else "")
            if (save(c, ReportKind.NONFATAL, sig, now) { ReportText.body(meta(ReportKind.NONFATAL, now, process), stack, logs) } && mainProcess) schedule(c)
        }
    }

    /** Main process start: new exit reasons (API 30+), the CI self-test problem (emulator only), then the send job. */
    private fun onAppStart(c: Application) {
        io.execute {
            try { if (Build.VERSION.SDK_INT >= 30) readExits(c) } catch (_: Throwable) {}
            if (isEmulator() && prop("debug.velora.reports.selftest") == "1") Reporter.problem("ci-selftest", "emulator self-test of the report path")
            schedule(c)
        }
    }

    @android.annotation.TargetApi(30)
    private fun readExits(c: Context) {
        val am = c.getSystemService(ActivityManager::class.java) ?: return
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val exits = am.getHistoricalProcessExitReasons(c.packageName, 0, 0)
        val newest = exits.maxOfOrNull { it.timestamp } ?: 0L
        // a version whose reporter never ran before only records where it starts: old exits are not this version's problems
        if (!p.contains("exit_seen")) { p.edit().putLong("exit_seen", newest).apply(); return }
        val seen = p.getLong("exit_seen", 0L)
        var made = 0
        for (x in exits.sortedBy { it.timestamp }) {
            val kind = ExitFilter.decide(x.reason, x.importance, x.timestamp, seen, x.description) ?: continue
            if (made++ >= ExitFilter.MAX_PER_START) break
            val trace = if (kind == ReportKind.ANR || kind == ReportKind.NATIVE) try {
                x.traceInputStream?.use { s -> ReportText.printable(readAtMost(s, 512 * 1024)) }.orEmpty()
            } catch (_: Throwable) { "" } else ""
            val head = ExitFilter.headline(x.reason, x.importance, x.status) + "\npid: " + x.pid
            val sig = when (kind) {
                ReportKind.ANR -> ReportText.anrSignature(ReportText.redact(trace))
                ReportKind.NATIVE -> ReportText.nativeSignature(ReportText.redact(trace))
                else -> ReportText.killedSignature(ExitFilter.reasonName(x.reason), ExitFilter.importanceName(x.importance))
            }
            save(c, kind, sig, x.timestamp) { ReportText.body(meta(kind, x.timestamp, x.processName.orEmpty()), head, emptyList(), trace) }
        }
        if (newest > seen) p.edit().putLong("exit_seen", newest).apply()
    }

    private fun readAtMost(s: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024)
        while (out.size() < max) { val n = s.read(buf, 0, minOf(buf.size, max - out.size())); if (n < 0) break; out.write(buf, 0, n) }
        return out.toByteArray()
    }

    fun schedule(c: Context) {
        if (!on || !mainProcess) return
        try {
            if (pendingDir(c).list()?.none { PendingReport.isName(it) } != false && ReportCaps.decode(readState(c)).counts.isEmpty()) return
            val req = OneTimeWorkRequestBuilder<SendWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(c.applicationContext).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
        } catch (_: Throwable) {}
    }

    private fun readState(c: Context): String? = try { File(dir(c), STATE).takeIf { it.isFile }?.readText() } catch (_: Throwable) { null }
    private fun writeState(c: Context, s: ReportCaps.State) { try { File(dir(c), STATE).writeText(ReportCaps.encode(s)) } catch (_: Throwable) {} }

    enum class Pass { DONE, LATER, REJECTED }

    /** DONE = nothing left that can go now; LATER = try again (network, 409 after retries, 5xx); REJECTED = the token cannot write. */
    fun sendAll(c: Context): Pass {
        if (!on) return Pass.DONE
        val up = ReportUpload(BuildConfig.REPORTS_TOKEN, userAgent = "Velora/" + BuildConfig.VERSION_NAME)
        val d = pendingDir(c)
        var state = ReportCaps.decode(readState(c))
        var later = false
        try {
            val now = System.currentTimeMillis()
            val files = d.listFiles().orEmpty()
            files.filter { it.name.endsWith(".tmp") && now - it.lastModified() > 3_600_000 }.forEach { it.delete() }
            val pending = files.filter { PendingReport.isName(it.name) }.mapNotNull { f ->
                if (f.length() > ReportText.MAX_BYTES + 512L) { f.delete(); return@mapNotNull null }
                val p = try { PendingReport.decode(f.readText()) } catch (_: Throwable) { null }
                if (p == null || now - p.timeMs > MAX_AGE_MS) { f.delete(); null } else f to p
            }.sortedBy { it.second.timeMs }
            for ((f, p) in pending) {
                val key = p.kind.dir + "/" + p.sig
                if (ReportCaps.admit(state, key, now) == ReportCaps.Verdict.COUNT) { state = ReportCaps.count(state, key, now, p.n); f.delete(); continue }
                val path = ReportText.path(p.kind, p.sig, p.timeMs, deviceShort)
                when (up.writeNew(path, p.body, "report ${p.kind.dir} ${p.sig}")) {
                    ReportUpload.Outcome.DONE -> { state = ReportCaps.count(ReportCaps.sent(state, key, now), key, now, p.n - 1); f.delete() }
                    ReportUpload.Outcome.DROP -> f.delete()
                    ReportUpload.Outcome.RETRY_LATER -> { later = true; break }
                    ReportUpload.Outcome.REJECTED -> return Pass.REJECTED // token revoked/rotated or without Contents write: files wait (bounded) for a later build
                }
            }
            if (!later) for (ck in ReportCaps.summariesDue(state, now)) {
                val key = ck.substringBefore('|'); val day = ck.substringAfter('|')
                val kind = ReportKind.values().firstOrNull { it.dir == key.substringBefore('/') } ?: run { state = state.copy(counts = state.counts - ck); null } ?: continue
                val sig = key.substringAfter('/')
                val n = state.counts[ck] ?: 0
                when (up.upsert(ReportText.summaryPath(kind, sig), "summary ${kind.dir} $sig") { ReportSummary.merge(it, kind, sig, day, deviceShort, n, now) }) {
                    ReportUpload.Outcome.DONE -> state = ReportCaps.summaryWritten(state, ck, now)
                    ReportUpload.Outcome.DROP -> state = state.copy(counts = state.counts - ck)
                    ReportUpload.Outcome.RETRY_LATER -> { later = true; break }
                    ReportUpload.Outcome.REJECTED -> return Pass.REJECTED
                }
            }
        } finally { writeState(c, state) }
        return if (later) Pass.LATER else Pass.DONE
    }

    class SendWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
        override fun doWork(): Result = try {
            when (sendAll(applicationContext)) {
                Pass.REJECTED -> Result.success() // files wait (bounded, 14 days) for a build with a working token
                Pass.LATER -> if (runAttemptCount < 20) Result.retry() else Result.success()
                Pass.DONE -> {
                    // a report that arrived while this job ran (KEEP kept this job) is sent by the next attempt
                    val more = pendingDir(applicationContext).list()?.any { PendingReport.isName(it) } == true
                    if (more && runAttemptCount < 20) Result.retry() else Result.success()
                }
            }
        } catch (_: Throwable) { Result.success() }
    }
}
