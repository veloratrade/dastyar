package ir.dastyar.agent

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.Base64

/** 2.32.40 §131: the Contents API writer against a local fake GitHub (PUT base64, 409 retry with delay, summary read–change–write). */
class ReportUploadTest {
    private data class Req(val method: String, val path: String, val body: String, val auth: String?)
    private val reqs = mutableListOf<Req>()
    private var answers = ArrayDeque<Pair<Int, String>>()
    /** a tiny HTTP/1.1 server on a real socket (com.sun.net.httpserver is not on the Android unit-test classpath) */
    private val server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    private val loop = Thread {
        while (!server.isClosed) {
            val sock = try { server.accept() } catch (_: Exception) { break }
            sock.use { so ->
                val inp = java.io.BufferedInputStream(so.getInputStream())
                fun line(): String { val b = java.io.ByteArrayOutputStream(); while (true) { val c = inp.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.write(c) }; return b.toString("UTF-8") }
                val (method, path) = line().split(' ').let { it[0] to it[1] }
                var len = 0; var auth: String? = null
                while (true) { val h = line(); if (h.isEmpty()) break; val k = h.substringBefore(':').trim().lowercase(); val v = h.substringAfter(':').trim()
                    if (k == "content-length") len = v.toInt(); if (k == "authorization") auth = v }
                val body = ByteArray(len).also { var o = 0; while (o < len) { val n = inp.read(it, o, len - o); if (n < 0) break; o += n } }.toString(Charsets.UTF_8)
                synchronized(reqs) { reqs.add(Req(method, path.substringBefore('?'), body, auth)) }
                val (code, text) = synchronized(reqs) { answers.removeFirstOrNull() } ?: (500 to "{}")
                val b = text.toByteArray()
                so.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
            }
        }
    }.apply { isDaemon = true; start() }
    private val sleeps = mutableListOf<Long>()
    private val up = ReportUpload("tok_test_0123456789abcdef", api = "http://127.0.0.1:${server.localPort}", sleep = { sleeps.add(it) })

    @After fun stop() = server.close()

    private fun decoded(body: String) = String(Base64.getDecoder().decode(Regex("\"content\":\"([^\"]+)\"").find(body)!!.groupValues[1]))

    @Test fun writeNewPutsBase64WithMessage() {
        answers.add(201 to "{\"content\":{\"sha\":\"" + "a".repeat(40) + "\"}}")
        val path = "reports/dastyar/crash/abcdefabcdef/2026-12-23T213005Z_0f1e2d3c/report.md"
        assertEquals(ReportUpload.Outcome.DONE, up.writeNew(path, "# crash\nسلام?\n", "report crash abcdefabcdef"))
        val r = reqs.single()
        assertEquals("PUT", r.method)
        assertEquals("/repos/veloratrade/hamzad-reports/contents/$path", r.path)
        assertEquals("Bearer tok_test_0123456789abcdef", r.auth)
        assertEquals("# crash\nسلام?\n", decoded(r.body))
        assertTrue(r.body.contains("\"message\":\"report crash abcdefabcdef\""))
        assertTrue(!r.body.contains("\"sha\""))
    }

    @Test fun conflictIsRetriedWithDelay() {
        answers.addAll(listOf(409 to "{}", 409 to "{}", 201 to "{}"))
        assertEquals(ReportUpload.Outcome.DONE, up.writeNew("reports/dastyar/anr/abcdefabcdef/x/report.md", "a", "m"))
        assertEquals(3, reqs.size)
        assertEquals(listOf(1500L, 3000L), sleeps)
    }

    @Test fun answersTable() {
        listOf(
            422 to ReportUpload.Outcome.DONE,          // same path already written by an earlier attempt
            401 to ReportUpload.Outcome.REJECTED, 403 to ReportUpload.Outcome.REJECTED, 404 to ReportUpload.Outcome.REJECTED,
            500 to ReportUpload.Outcome.RETRY_LATER, 429 to ReportUpload.Outcome.RETRY_LATER, 400 to ReportUpload.Outcome.DROP,
        ).forEach { (code, want) ->
            reqs.clear(); answers.clear(); answers.add(code to "{\"message\":\"x\"}")
            assertEquals("HTTP $code", want, up.writeNew("reports/dastyar/crash/abcdefabcdef/y/report.md", "a", "m"))
        }
    }

    @Test fun networkDownIsRetryLater() {
        val dead = ReportUpload("t", api = "http://127.0.0.1:1", sleep = {})
        assertEquals(ReportUpload.Outcome.RETRY_LATER, dead.writeNew("a/b.md", "x", "m"))
    }

    @Test fun summaryReadChangeWriteWithShaAndConflict() {
        val sha1 = "1".repeat(40); val sha2 = "2".repeat(40)
        val old = ReportSummary.merge(null, ReportKind.NONFATAL, "abcdefabcdef", "2026-12-24", "aaaaaaaa", 4, 0L)
        fun file(sha: String, text: String) = "{\"sha\":\"$sha\",\"content\":\"" + Base64.getMimeEncoder().encodeToString(text.toByteArray()).replace("\r\n", "\\n") + "\"}"
        answers.addAll(listOf(200 to file(sha1, old), 409 to "{}", 200 to file(sha2, old), 200 to "{}"))
        val path = ReportText.summaryPath(ReportKind.NONFATAL, "abcdefabcdef")
        val o = up.upsert(path, "summary") { ReportSummary.merge(it, ReportKind.NONFATAL, "abcdefabcdef", "2026-12-24", "0f1e2d3c", 2, 0L) }
        assertEquals(ReportUpload.Outcome.DONE, o)
        assertEquals(listOf("GET", "PUT", "GET", "PUT"), reqs.map { it.method })
        assertTrue(reqs[1].body.contains("\"sha\":\"$sha1\"")); assertTrue(reqs[3].body.contains("\"sha\":\"$sha2\""))
        val rows = ReportSummary.rows(decoded(reqs[3].body))
        assertEquals(setOf("aaaaaaaa" to 4, "0f1e2d3c" to 2), rows.map { it.device to it.count }.toSet())
    }

    @Test fun summaryCreatedWhenMissing() {
        answers.addAll(listOf(404 to "{\"message\":\"Not Found\"}", 201 to "{}"))
        assertEquals(ReportUpload.Outcome.DONE, up.upsert("reports/dastyar/crash/abcdefabcdef/summary.md", "s") { "new" })
        assertTrue(!reqs[1].body.contains("\"sha\""))
        assertEquals("new", decoded(reqs[1].body))
    }
}
