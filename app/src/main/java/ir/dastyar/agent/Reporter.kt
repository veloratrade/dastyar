package ir.dastyar.agent

/**
 * 2.32.40 §131: the one call the app makes at an important failure point. No Android types here (safe in JVM unit tests: with no sink
 * installed it does nothing). ProblemReporter installs the sink in every process at Application.onCreate; the sink is off (does nothing)
 * when the build has no reports token (debug, PR builds) or on an emulator. Never throws, never blocks: it writes one small redacted local
 * file and WorkManager sends it later.
 */
object Reporter {
    fun interface Sink { fun report(tag: String, t: Throwable?, what: String?) }

    @Volatile private var sink: Sink? = null

    fun install(s: Sink?) { sink = s }

    /** A caught exception on an important path (network/API failure, a screen that did not open, an important catch block). */
    fun nonFatal(tag: String, t: Throwable?) {
        val s = sink ?: return
        try { s.report(tag, t, null) } catch (_: Throwable) {}
    }

    /** A failure with no exception of its own (STT gave nothing, GoalGate gave up, a download failed its check): the stack of this call. */
    fun problem(tag: String, what: String) {
        val s = sink ?: return
        try { s.report(tag, null, what) } catch (_: Throwable) {}
    }
}

/** The synthetic exception of [Reporter.problem]; its frames are the caller's (the reporter's own frames are dropped). */
class ReportedProblem(tag: String, what: String) : Exception("$tag: $what")
