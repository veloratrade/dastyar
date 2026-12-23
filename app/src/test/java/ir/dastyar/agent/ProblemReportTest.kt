package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** 2.32.40 §131–§133: automatic problem reports — pure logic (table tests). */
class ProblemReportTest {
    private val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
    private fun src(name: String) = java.io.File(root, name).readText()

    private fun stack(msg: String, line: Int, cause: Boolean = false, top: String = "ir.dastyar.agent.ChatStore.add") = buildString {
        append("java.lang.RuntimeException: wrapper $msg\n\tat ir.dastyar.agent.AgentService.onTurn(AgentService.kt:${line + 7})\n")
        if (cause) append("Caused by: java.lang.IllegalStateException: $msg\n")
        else append("java.lang.IllegalStateException: $msg\n")
        append("\tat $top(ChatStore.kt:$line)\n\tat ir.dastyar.agent.AgentRunner\$runInner\$2\$1.invokeSuspend(AgentRunner.kt:${line * 2})\n")
        append("\tat ir.dastyar.agent.AgentRunner.lambda\$12(AgentRunner.kt:9)\n\tat kotlinx.coroutines.DispatchedTask.run(DispatchedTask.kt:108)\n")
        append("\tat android.os.Handler.handleCallback(Handler.java:959)\n\tat android.os.Looper.loop(Looper.java:288)\n")
    }

    // ───────── §131 signature
    @Test fun signatureTable() {
        data class R(val why: String, val a: String, val b: String, val same: Boolean)
        val base = stack("index 3", 120, cause = true)
        listOf(
            R("other line numbers and message ⇒ same", base, stack("index 9 «سلام»", 133, cause = true), true),
            R("lambda/synthetic numbers ⇒ same", base, base.replace("lambda\$12", "lambda\$40"), true),
            R("another top frame ⇒ different", base, stack("index 3", 120, cause = true, top = "ir.dastyar.agent.ChatStore.remove"), false),
            R("another exception type ⇒ different", base, base.replace("Caused by: java.lang.IllegalStateException", "Caused by: java.lang.NullPointerException"), false),
            R("a frame below the top 5 ⇒ same", base, base.replace("Looper.loop", "Looper.loopOnce"), true),
        ).forEach { r -> assertEquals(r.why, r.same, ReportText.signature(r.a) == ReportText.signature(r.b)) }
        assertTrue(Regex("[0-9a-f]{12}").matches(ReportText.signature(base)))
        assertEquals("java.lang.IllegalStateException", ReportText.rootCause(base).first)
        assertEquals("ir.dastyar.agent.ChatStore.add", ReportText.rootCause(base).second.first())
    }

    @Test fun problemTagSeparatesSyntheticProblems() {
        val s = "ir.dastyar.agent.ReportedProblem: x\n\tat ir.dastyar.agent.DownloadFlow.finish(DownloadFlow.kt:3)\n"
        assertNotEquals(ReportText.signature(s, "download.verify"), ReportText.signature(s, "goalgate"))
        assertEquals(ReportText.signature(s.replace(": x", ": y"), "goalgate"), ReportText.signature(s, "goalgate"))
    }

    @Test fun anrAndNativeSignatures() {
        val anr = "----- pid 4242 at 2026-12-24 -----\nCmd line: ir.dastyar.agent\n\n\"Signal Catcher\" daemon prio=10\n  at x.Y.z(Y.java:1)\n\n" +
            "\"main\" prio=5 tid=1 Sleeping\n  | group=\"main\"\n  at java.lang.Thread.sleep(Native method)\n  - sleeping on <0x0abc>\n" +
            "  at ir.dastyar.agent.Speaker.waitDone(Speaker.kt:310)\n  at ir.dastyar.agent.MainActivity.onResume(MainActivity.kt:88)\n\n\"other\" prio=5\n"
        assertEquals(listOf("java.lang.Thread.sleep", "ir.dastyar.agent.Speaker.waitDone", "ir.dastyar.agent.MainActivity.onResume"), ReportText.anrFrames(anr))
        assertEquals(ReportText.anrSignature(anr), ReportText.anrSignature(anr.replace("Speaker.kt:310", "Speaker.kt:999").replace("4242", "77")))
        val tomb = "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR)\nbacktrace:\n" +
            "      #00 pc 000000000004e3c8  /data/app/~~a==/ir.dastyar.agent-b==/lib/arm64/libsherpa-onnx-jni.so (Embed+44) (BuildId: 0f00)\n" +
            "      #01 pc 0000000000012345  /system/lib64/libc.so (abort+164)\n      #02 pc 00000000000aa000  /apex/com.android.art/lib64/libart.so\n"
        val (sig, frames) = ReportText.nativeFrames(tomb)
        assertEquals("SIGSEGV", sig)
        assertEquals(listOf("libsherpa-onnx-jni.so Embed", "libc.so abort", "libart.so"), frames)
        assertEquals(ReportText.nativeSignature(tomb), ReportText.nativeSignature(tomb.replace("4e3c8", "4e3d0")))
        assertNotEquals(ReportText.killedSignature("LOW_MEMORY", "foreground"), ReportText.killedSignature("SIGNALED", "foreground"))
    }

    @Test fun binaryTraceKeepsPrintableRuns() {
        val bytes = byteArrayOf(0, 1, 2) + "SIGABRT".toByteArray() + byteArrayOf(0, 7) + "libvosk.so".toByteArray() + byteArrayOf(0)
        val t = ReportText.printable(bytes)
        assertTrue(t, t.contains("SIGABRT") && t.contains("libvosk.so"))
        assertEquals("plain text stays", "a\nb", ReportText.printable("a\nb".toByteArray()))
    }

    // ───────── §131 redaction
    @Test fun redactionTable() {
        data class R(val why: String, val input: String, val gone: List<String>, val kept: List<String> = emptyList())
        listOf(
            R("email / account name", "account Account{name=ali.rezaei@gmail.com, type=com.google} sync", listOf("ali.rezaei", "gmail.com")),
            R("bare email", "user ali@example.org failed", listOf("ali@example.org")),
            R("Iranian mobile (Latin)", "callee 09121234567 not found", listOf("09121234567")),
            R("mobile with spaces", "number +98 912 123 4567 busy", listOf("912 123 4567", "123 4567")),
            R("mobile in Persian digits", "شماره ۰۹۱۲۱۲۳۴۵۶۷", listOf("۰۹۱۲۱۲۳۴۵۶۷")),
            R("card number", "card 6037991234567890", listOf("6037991234567890")),
            R("long number", "id 12345678 done", listOf("12345678")),
            R("Persian 4+ digits (PIN/OTP)", "کد ۴۸۲۱", listOf("۴۸۲۱")),
            R("IPv4", "connect to 185.143.233.120:443 failed", listOf("185.143.233.120")),
            R("IPv6", "route 2001:db8:85a3:0:0:8a2e:370:7334 down", listOf("2001:db8:85a3")),
            R("URL path and query", "GET https://generativelanguage.googleapis.com/v1beta/models/x:generateContent?key=AIzaSyA1234567890abcdefghijk", listOf("v1beta", "generateContent", "AIzaSy"), listOf("generativelanguage.googleapis.com")),
            R("Gemini key alone", "key AIzaSyA1234567890abcdefghijklmnop leaked", listOf("AIzaSyA1234567890")),
            R("GitHub fine-grained token", "github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyz", listOf("github_pat_11ABCDEFG")),
            R("classic GitHub token", "ghp_abcdefghijklmnopqrstuvwxyz0123456789", listOf("ghp_abcdefghij")),
            R("bearer header", "Authorization: Bearer abc.def-ghi", listOf("abc.def-ghi")),
            R("token key=value", "token=s3cr3tValue password=hunter2", listOf("s3cr3tValue", "hunter2")),
            R("user speech in «»", "12:00:01.000 [stt] path=gemini chars=20 text=«به علی پیام بده که دیر میام»", listOf("علی", "دیر میام", "پیام")),
            R("Latin speech in «»", "reply «call John Smith now» (success=true)", listOf("John Smith"), listOf("success=true")),
            R("unclosed «» at line end", "queued request text=«play despacito by luis", listOf("despacito", "luis")),
            R("text= without quotes", "route local call text=hello_world", listOf("hello_world")),
            R("JSON text fields", "{\"text\":\"Meet at 5 with Sara\",\"to\":\"Sara\"}", listOf("Meet at 5", "Sara")),
            R("quoted free text", "tool args \"Hi mom, I'm late\"", listOf("Hi mom")),
            R("any Persian word", "خطا: اپ تلگرام باز نشد", listOf("تلگرام", "باز نشد")),
            R("Telegram handle", "send to @ali_rezaei_92", listOf("ali_rezaei")),
            R("shared storage file name", "open /storage/emulated/0/Download/Mansour - Arezoomeh.mp3", listOf("Mansour", "Arezoomeh")),
            R("content uri path", "uri content://media/external/audio/media/1234", listOf("audio/media/1234")),
            R("stack frames survive", "\tat ir.dastyar.agent.ChatStore.add(ChatStore.kt:1234)", emptyList(), listOf("ir.dastyar.agent.ChatStore.add(ChatStore.kt:1234)")),
            R("log timestamps survive", "00:12:03.456 [turn] latency: stt 1437ms (2860ms audio) path=gemini", emptyList(), listOf("00:12:03.456", "1437ms", "path=gemini")),
            R("dB lists survive", "windows -24 -25 -26 -23 -22 dBFS", emptyList(), listOf("-24 -25 -26 -23 -22")),
            R("versions survive", "Velora 2.32.40 (130) HTTP 503", emptyList(), listOf("2.32.40", "(130)", "503")),
        ).forEach { r ->
            val out = ReportText.redact(r.input)
            r.gone.forEach { assertFalse("${r.why}: «$it» left in «$out»", out.contains(it)) }
            r.kept.forEach { assertTrue("${r.why}: «$it» lost in «$out»", out.contains(it)) }
        }
    }

    @Test fun noPersianLetterEverSurvives() {
        val phrases = listOf("آهنگ یه آهنگی از منصور دانلود کن", "به مامان زنگ بزن", "ساعت چنده؟", "پیام بده به رضا که فردا ساعت ۵ میام")
        val fa = Regex("[\\u0600-\\u065F\\u066E-\\u06EF\\u06FA-\\u06FF]")
        phrases.forEach { p -> listOf("text=$p", "«$p»", p, "\"$p\"", "q: $p end").forEach { assertFalse(ReportText.redact(it), fa.containsMatchIn(ReportText.redact(it))) } }
    }

    @Test fun logTailIsAtMost200RedactedLines() {
        val lines = (1..450).map { "00:00:${it % 60} [stt] text=«جمله $it» to 0912000${"%04d".format(it)}" }
        val t = ReportText.logTail(lines)
        assertEquals(200, t.size)
        assertTrue(t.last().contains("[stt]"))
        assertTrue(t.none { it.contains("جمله") || it.contains("0912000") })
    }

    // ───────── §131 body
    private fun meta(kind: ReportKind = ReportKind.CRASH) = ReportText.Meta(kind, 1_798_061_405_000L, TimeZone.getTimeZone("Asia/Tehran"), "ir.dastyar.agent",
        "samsung", "SM-A266B", "17", 37, "One UI 8.5", "2.32.40", 130)

    @Test fun bodyHoldsOnlyTheAllowedFields() {
        val b = ReportText.body(meta(), stack("boom ali@x.com", 10), listOf("00:00:01 [turn] reply «سلام علی»"))
        listOf("- type: crash", "+0330 (Asia/Tehran)", "- process: ir.dastyar.agent", "- device: samsung SM-A266B", "- android: 17 (SDK 37) · One UI 8.5",
            "- app: 2.32.40 (130)", "## stack trace", "## app log (last 1 lines)").forEach { assertTrue(it, b.contains(it)) }
        assertFalse(b.contains("ali@x.com")); assertFalse(b.contains("سلام"))
        assertEquals("only the listed header fields", 6, b.lines().count { it.startsWith("- ") && it.contains(": ") && !it.contains("[turn]") })
    }

    @Test fun bodyStaysUnder64KB() {
        val huge = (1..4000).joinToString("\n") { "\tat a.b.C.m$it(C.kt:$it)" }
        val log = (1..5000).map { "00:00:00.000 [turn] " + "x".repeat(380) }
        val b = ReportText.body(meta(ReportKind.ANR), huge, log, trace = "y".repeat(100_000))
        assertTrue(b.toByteArray().size <= ReportText.MAX_BYTES)
        assertTrue(b.contains("## system trace"))
    }

    // ───────── §131 path
    @Test fun pathTable() {
        val t = 1_798_061_405_000L // 2026-12-23T21:30:05Z
        listOf(
            Triple(ReportKind.CRASH, "a1b2c3d4e5f6", "reports/dastyar/crash/a1b2c3d4e5f6/2026-12-23T213005Z_0f1e2d3c/report.md"),
            Triple(ReportKind.ANR, "000000000001", "reports/dastyar/anr/000000000001/2026-12-23T213005Z_0f1e2d3c/report.md"),
            Triple(ReportKind.NATIVE, "abcdefabcdef", "reports/dastyar/native/abcdefabcdef/2026-12-23T213005Z_0f1e2d3c/report.md"),
            Triple(ReportKind.KILLED, "abcdefabcdef", "reports/dastyar/killed/abcdefabcdef/2026-12-23T213005Z_0f1e2d3c/report.md"),
            Triple(ReportKind.NONFATAL, "abcdefabcdef", "reports/dastyar/nonfatal/abcdefabcdef/2026-12-23T213005Z_0f1e2d3c/report.md"),
        ).forEach { (k, s, want) -> assertEquals(want, ReportText.path(k, s, t, ReportText.shortDevice("0F1E2D3C-4B5A-4978-8695-a4b3c2d1e0f9"))) }
        assertEquals("reports/dastyar/nonfatal/abcdefabcdef/summary.md", ReportText.summaryPath(ReportKind.NONFATAL, "abcdefabcdef"))
        listOf("../../etc", "ABCDEFABCDEF", "abc").forEach { bad -> assertTrue(runCatching { ReportText.path(ReportKind.CRASH, bad, t, "0f1e2d3c") }.isFailure) }
    }

    // ───────── §131 skin
    @Test fun skinTable() {
        data class R(val maker: String, val props: Map<String, String>, val want: String)
        listOf(
            R("samsung", mapOf("ro.build.version.oneui" to "80500"), "One UI 8.5"),
            R("samsung", mapOf("ro.build.version.oneui" to "50101"), "One UI 5.1.1"),
            R("Xiaomi", mapOf("ro.mi.os.version.incremental" to "OS2.0.5.0.VNOMIXM"), "HyperOS OS2.0.5.0.VNOMIXM"),
            R("Xiaomi", mapOf("ro.miui.ui.version.name" to "V14"), "MIUI 14"),
            R("OPPO", mapOf("ro.build.version.oplusrom" to "V14.0"), "ColorOS 14.0"),
            R("realme", mapOf("ro.build.version.realmeui" to "V5.0"), "realme UI 5.0"),
            R("OnePlus", mapOf("ro.build.version.oplusrom" to "V14.0"), "OxygenOS 14.0"),
            R("TECNO", mapOf("ro.tranos.type" to "hios", "ro.tranos.version" to "hios14.0.0"), "HiOS 14.0.0"),
            R("Infinix", mapOf("ro.tranos.type" to "xos", "ro.tranos.version" to "14.0"), "XOS 14.0"),
            R("HUAWEI", mapOf("ro.build.version.emui" to "EmotionUI_12.0.0"), "EMUI 12.0.0"),
            R("HUAWEI", mapOf("hw_sc.build.platform.version" to "4.0.0"), "HarmonyOS 4.0.0"),
            R("HONOR", mapOf("ro.build.version.magic" to "MagicOS_8.0"), "MagicOS 8.0"),
            R("vivo", mapOf("ro.vivo.os.build.display.id" to "OriginOS_4"), "OriginOS 4"),
            R("Google", emptyMap(), "stock"),
        ).forEach { r -> assertEquals(r.maker, r.want, ReportText.osSkin(r.props, r.maker)) }
    }

    // ───────── §132 exit filter
    @Test fun exitFilterTable() {
        val X = ExitFilter
        data class R(val why: String, val reason: Int, val importance: Int, val want: ReportKind?, val desc: String? = null, val ts: Long = 2000)
        listOf(
            R("ANR in the foreground", X.REASON_ANR, X.IMPORTANCE_FOREGROUND, ReportKind.ANR),
            R("ANR in the background still a problem", X.REASON_ANR, X.IMPORTANCE_CACHED, ReportKind.ANR),
            R("native crash", X.REASON_CRASH_NATIVE, X.IMPORTANCE_FOREGROUND_SERVICE, ReportKind.NATIVE),
            R("Java crash: the uncaught handler already wrote it", X.REASON_CRASH, X.IMPORTANCE_FOREGROUND, null),
            R("init failure", X.REASON_INITIALIZATION_FAILURE, X.IMPORTANCE_CACHED, ReportKind.KILLED),
            R("excessive resource use", X.REASON_EXCESSIVE_RESOURCE_USAGE, X.IMPORTANCE_SERVICE, ReportKind.KILLED),
            R("low memory kill of the wake service (fg service)", X.REASON_LOW_MEMORY, X.IMPORTANCE_FOREGROUND_SERVICE, ReportKind.KILLED),
            R("signaled while visible", X.REASON_SIGNALED, X.IMPORTANCE_VISIBLE, ReportKind.KILLED),
            R("OEM kill of a perceptible process", X.REASON_OTHER, X.IMPORTANCE_PERCEPTIBLE, ReportKind.KILLED, "oem battery kill"),
            R("swiped from recents (remove task)", X.REASON_OTHER, X.IMPORTANCE_FOREGROUND_SERVICE, null, "remove task"),
            R("cached process kill", X.REASON_LOW_MEMORY, X.IMPORTANCE_CACHED, null),
            R("empty process kill", X.REASON_OTHER, X.IMPORTANCE_GONE, null),
            R("background service kill", X.REASON_SIGNALED, X.IMPORTANCE_SERVICE, null),
            R("user stopped (force stop)", X.REASON_USER_STOPPED, X.IMPORTANCE_FOREGROUND, null),
            R("user requested", X.REASON_USER_REQUESTED, X.IMPORTANCE_FOREGROUND, null),
            R("app update", X.REASON_PACKAGE_UPDATED, X.IMPORTANCE_FOREGROUND_SERVICE, null),
            R("package state change", X.REASON_PACKAGE_STATE_CHANGE, X.IMPORTANCE_FOREGROUND, null),
            R("permission revoked by the user", X.REASON_PERMISSION_CHANGE, X.IMPORTANCE_FOREGROUND, null),
            R("exit self", X.REASON_EXIT_SELF, X.IMPORTANCE_FOREGROUND, null),
            R("already seen", X.REASON_ANR, X.IMPORTANCE_FOREGROUND, null, ts = 1000),
        ).forEach { r -> assertEquals(r.why, r.want, X.decide(r.reason, r.importance, r.ts, 1000, r.desc)) }
    }

    // ───────── §133 caps
    @Test fun capsTable() {
        val t0 = 1_798_070_400_000L // 2026-12-24T00:00:00Z
        var s = ReportCaps.State()
        val k = "nonfatal/abcdefabcdef"
        assertEquals(ReportCaps.Verdict.SEND, ReportCaps.admit(s, k, t0))
        s = ReportCaps.sent(s, k, t0)
        data class R(val why: String, val key: String, val at: Long, val want: ReportCaps.Verdict)
        listOf(
            R("same signature within the hour", k, t0 + 59 * 60_000, ReportCaps.Verdict.COUNT),
            R("same signature after an hour", k, t0 + 60 * 60_000, ReportCaps.Verdict.SEND),
            R("another signature at once", "crash/111111111111", t0 + 1000, ReportCaps.Verdict.SEND),
            R("clock moved back far", k, t0 - 2 * 3_600_000, ReportCaps.Verdict.SEND),
        ).forEach { r -> assertEquals(r.why, r.want, ReportCaps.admit(s, r.key, r.at)) }
        // 30 files a UTC day, then only counting; the next UTC day starts again
        var d = ReportCaps.State()
        repeat(30) { i -> val key = "crash/%012x".format(i); assertEquals(ReportCaps.Verdict.SEND, ReportCaps.admit(d, key, t0 + i)); d = ReportCaps.sent(d, key, t0 + i) }
        assertEquals(ReportCaps.Verdict.COUNT, ReportCaps.admit(d, "crash/ffffffffffff", t0 + 100))
        assertEquals(ReportCaps.Verdict.SEND, ReportCaps.admit(d, "crash/ffffffffffff", t0 + 24 * 3_600_000))
    }

    @Test fun capsCountSummaryAndRoundTrip() {
        val t0 = 1_798_070_400_000L
        val k = "nonfatal/abcdefabcdef"
        var s = ReportCaps.count(ReportCaps.count(ReportCaps.State(), k, t0), k, t0, 4)
        assertEquals(5, s.counts["$k|2026-12-24"])
        assertEquals(listOf("$k|2026-12-24"), ReportCaps.summariesDue(s, t0))
        s = ReportCaps.summaryWritten(s, "$k|2026-12-24", t0)
        s = ReportCaps.count(s, k, t0 + 60_000)
        assertTrue("one summary write per signature per hour", ReportCaps.summariesDue(s, t0 + 60_000).isEmpty())
        assertEquals(1, ReportCaps.summariesDue(s, t0 + 3_600_000).size)
        assertEquals(s, ReportCaps.decode(ReportCaps.encode(s)))
        assertEquals(ReportCaps.State(), ReportCaps.decode("garbage"))
    }

    @Test fun summaryMergeTable() {
        val t = 1_798_070_400_000L
        val one = ReportSummary.merge(null, ReportKind.NONFATAL, "abcdefabcdef", "2026-12-24", "0f1e2d3c", 3, t)
        assertEquals(listOf(ReportSummary.Row("2026-12-24", "0f1e2d3c", 3, "2026-12-24T000000Z")), ReportSummary.rows(one))
        val two = ReportSummary.merge(one, ReportKind.NONFATAL, "abcdefabcdef", "2026-12-24", "0f1e2d3c", 2, t + 3_600_000)
        val three = ReportSummary.merge(two, ReportKind.NONFATAL, "abcdefabcdef", "2026-12-24", "aaaaaaaa", 7, t)
        val four = ReportSummary.merge(three, ReportKind.NONFATAL, "abcdefabcdef", "2026-12-25", "0f1e2d3c", 1, t)
        val rows = ReportSummary.rows(four)
        assertEquals(listOf("2026-12-25/0f1e2d3c/1", "2026-12-24/0f1e2d3c/5", "2026-12-24/aaaaaaaa/7"), rows.map { "${it.day}/${it.device}/${it.count}" })
        assertTrue(four.startsWith("# summary · nonfatal/abcdefabcdef"))
    }

    @Test fun pendingRoundTripAndRepeat() {
        val p = PendingReport.P(ReportKind.ANR, "abcdefabcdef", 123L, 1, "# anr\nbody\n")
        assertEquals(p, PendingReport.decode(PendingReport.encode(p)))
        assertEquals(2, PendingReport.again(p).n)
        assertNull(PendingReport.decode("not a report"))
        assertTrue(PendingReport.isName("anr-abcdefabcdef.md")); assertFalse(PendingReport.isName("anr-abcdefabcdef.md.1.tmp"))
    }

    // ───────── wiring (one line each, so a refactor cannot drop a report point silently)
    @Test fun wiring() {
        listOf(
            "DastyarApp.kt" to "ProblemReporter.install(this)", "DastyarApp.kt" to "ProblemReporter.onCrash(t, e)", "DastyarApp.kt" to "Reporter.nonFatal(\"recovered\", e)",
            "AgentService.kt" to "Reporter.nonFatal(\"stt\", it)", "AgentService.kt" to "Reporter.nonFatal(\"audio.capture\", e)",
            "GeminiClient.kt" to "Reporter.nonFatal(\"model.chain\", it)", "AgentRunner.kt" to "Reporter.problem(\"goalgate\"",
            "DownloadFlow.kt" to "Reporter.problem(\"download.verify\"", "WakeWordService.kt" to "Reporter.nonFatal(\"audio.wake\", e)",
            "ActionExecutor.kt" to "Reporter.nonFatal(\"screen.open_app\", e)",
        ).forEach { (f, s) -> assertTrue("$f: $s", src(f).contains(s)) }
        val r = src("ProblemReporter.kt")
        assertTrue("token only from BuildConfig", r.contains("BuildConfig.REPORTS_TOKEN") && !Regex("github_pat_|ghp_").containsMatchIn(r))
        assertTrue("network constraint", r.contains("NetworkType.CONNECTED") && r.contains("BackoffPolicy.EXPONENTIAL"))
        assertFalse("no battery exemption", r.contains("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS") || r.contains("ignoreBatteryOptimizations"))
    }

    @Test fun reporterWithoutSinkDoesNothing() {
        Reporter.install(null)
        Reporter.nonFatal("x", RuntimeException("y")); Reporter.problem("x", "y")
        var got: String? = null
        Reporter.install { tag, _, what -> got = "$tag/$what" }
        Reporter.problem("goalgate", "unmet DOWNLOAD")
        assertEquals("goalgate/unmet DOWNLOAD", got)
        Reporter.install { _, _, _ -> throw IllegalStateException("sink broke") }
        Reporter.nonFatal("x", null) // never throws
        Reporter.install(null)
    }
}
