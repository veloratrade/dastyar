package ir.dastyar.agent

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * 2.32.40 §131: writes report files into the private repo with the GitHub Contents API (plain JVM: HttpURLConnection, java.util.Base64;
 * tested against a local server in ReportUploadTest). PUT /repos/<repo>/contents/<path> {message, content(base64)[, sha]}.
 * A 409 (another write landed on the branch at the same moment) is retried with a growing delay.
 */
class ReportUpload(
    private val token: String,
    private val api: String = "https://api.github.com",
    private val repo: String = ReportText.REPO,
    private val userAgent: String = "Velora-reports",
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {
    enum class Outcome { DONE, RETRY_LATER, REJECTED, DROP }

    data class Resp(val code: Int, val body: String)

    companion object {
        const val ATTEMPTS = 4
        fun delayMs(attempt: Int): Long = 1500L * (attempt + 1)

        /** What an HTTP answer to a write means. 401/403/404: the token cannot write there (revoked, rotated, no Contents write). */
        fun classify(code: Int): Outcome = when {
            code in 200..299 -> Outcome.DONE
            code == 409 || code == 429 || code >= 500 || code <= 0 -> Outcome.RETRY_LATER
            code == 401 || code == 403 || code == 404 -> Outcome.REJECTED
            else -> Outcome.DROP
        }

        private val SHA = Regex(""""sha"\s*:\s*"([0-9a-f]{40})"""")
        private val CONTENT = Regex(""""content"\s*:\s*"([^"]*)"""")

        fun jsonString(s: String): String = buildString {
            append('"')
            for (c in s) when (c) {
                '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
                else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
            }
            append('"')
        }

        fun putBody(message: String, text: String, sha: String?): String =
            "{\"message\":" + jsonString(message) + ",\"content\":\"" + Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8)) + "\"" +
                (if (sha != null) ",\"sha\":\"$sha\"" else "") + "}"

        /** sha and decoded text of a GET contents answer. */
        fun parseFile(body: String): Pair<String, String>? {
            val sha = SHA.find(body)?.groupValues?.get(1) ?: return null
            val b64 = CONTENT.find(body)?.groupValues?.get(1)?.replace("\\n", "")?.replace("\n", "") ?: return null
            return try { sha to String(Base64.getMimeDecoder().decode(b64), Charsets.UTF_8) } catch (_: IllegalArgumentException) { null }
        }
    }

    private fun url(path: String) = "$api/repos/$repo/contents/" + path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun http(method: String, path: String, body: String?): Resp {
        val c = URL(url(path)).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20_000; c.readTimeout = 30_000
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", userAgent)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val text = try { (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty() } catch (_: IOException) { "" }
            return Resp(code, text)
        } finally { c.disconnect() }
    }

    /** A new report file. 422 = the path already exists (the same report was written by an earlier attempt) ⇒ done. Network error ⇒ RETRY_LATER. */
    fun writeNew(path: String, text: String, message: String): Outcome {
        for (attempt in 0 until ATTEMPTS) {
            val r = try { http("PUT", path, putBody(message, text, null)) } catch (_: IOException) { return Outcome.RETRY_LATER }
            if (r.code == 422) return Outcome.DONE
            val o = classify(r.code)
            if (r.code == 409 && attempt < ATTEMPTS - 1) { sleep(delayMs(attempt)); continue }
            return o
        }
        return Outcome.RETRY_LATER
    }

    /** Read–change–write of a shared file (summary.md): a 409/422 (sha changed by another device) re-reads and retries with a delay. */
    fun upsert(path: String, message: String, change: (String?) -> String): Outcome {
        for (attempt in 0 until ATTEMPTS) {
            val got = try { http("GET", path, null) } catch (_: IOException) { return Outcome.RETRY_LATER }
            val cur = when (got.code) {
                200 -> parseFile(got.body) ?: return Outcome.DROP
                404 -> null
                else -> return classify(got.code).let { if (it == Outcome.DONE) Outcome.DROP else it }
            }
            val r = try { http("PUT", path, putBody(message, change(cur?.second), cur?.first)) } catch (_: IOException) { return Outcome.RETRY_LATER }
            if ((r.code == 409 || r.code == 422) && attempt < ATTEMPTS - 1) { sleep(delayMs(attempt)); continue }
            return classify(r.code)
        }
        return Outcome.RETRY_LATER
    }
}
