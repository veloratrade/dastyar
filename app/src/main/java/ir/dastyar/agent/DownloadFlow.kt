package ir.dastyar.agent

/**
 * 2.32.35 — §122 download_file / await_download (docs/specs/policy-rules.md §122, tests DownloadFlowTest, DownloadPortTest).
 *
 * A real download, not a browser navigation: Android's DownloadManager writes the file into the public Download folder, the app waits
 * for the end (bounded), then checks the file itself — it opens, its size is > 0 (and equals the size the server announced), it is not
 * a web page (text/html), and on API 29+ its MediaStore row is no longer IS_PENDING. Only then the result says «[تأییدشده]» and the
 * persistent [FileRef] (§121) becomes VERIFIED; that result is GoalGate's (§118) evidence for DOWNLOAD.
 *
 *  - Same URL again (this task, or verified within 24 h, or still running) ⇒ the same FileRef, no second download.
 *  - Failure ⇒ an honest «خطا: …» with the reason, the partial file is removed, the FileRef is FAILED. Never a success text.
 *  - Copyright / source terms: only a URL that is itself a file is downloaded. Streaming-service pages (YouTube, Spotify, …) are refused
 *    up front — no scraping or extraction around them; a web page that comes back as HTML is not a file and is deleted.
 *  - The user said «دانلودش نکن» ⇒ refused before anything starts ([DownloadPolicy.refused]).
 *
 * Pure Kotlin: Android lives behind [DownloadPort] (AndroidDownloadPort in DownloadActions.kt).
 */
object DownloadPolicy {
    /** download_file waits this long before answering IN_PROGRESS */
    const val FIRST_WAIT_MS = 45_000L
    const val AWAIT_DEFAULT_S = 60
    const val AWAIT_MAX_S = 120
    const val POLL_MS = 500L

    // android.app.DownloadManager.STATUS_* / reasons (same numbers; kept here so this file stays pure)
    const val ST_PENDING = 1
    const val ST_RUNNING = 2
    const val ST_PAUSED = 4
    const val ST_SUCCESSFUL = 8
    const val ST_FAILED = 16

    enum class Phase { RUNNING, SUCCESS, FAILED }

    fun phase(status: Int): Phase = when (status) {
        ST_SUCCESSFUL -> Phase.SUCCESS
        ST_FAILED -> Phase.FAILED
        else -> Phase.RUNNING
    }

    enum class UrlVerdict { OK, NOT_A_URL, STREAMING_PAGE, SEARCH_PAGE }

    /** Streaming services: their pages are players, not files, and their terms do not allow downloading around them. */
    private val streaming = setOf("youtube.com", "youtu.be", "music.youtube.com", "m.youtube.com", "spotify.com", "open.spotify.com",
        "music.apple.com", "soundcloud.com", "deezer.com", "tidal.com", "music.amazon.com", "netflix.com", "instagram.com", "tiktok.com",
        "facebook.com", "fb.watch", "twitter.com", "x.com", "twitch.tv", "vimeo.com", "aparat.com", "filimo.com", "namava.ir")

    fun host(url: String): String? = try { java.net.URI(url.trim()).host?.lowercase()?.removePrefix("www.") } catch (_: Exception) { null }

    fun checkUrl(url: String): UrlVerdict {
        val u = url.trim()
        val scheme = u.substringBefore("://", "").lowercase()
        if (scheme != "http" && scheme != "https") return UrlVerdict.NOT_A_URL
        val h = host(u) ?: return UrlVerdict.NOT_A_URL
        if (streaming.any { h == it || h.endsWith(".$it") }) return UrlVerdict.STREAMING_PAGE
        val path = u.substringAfter("://").substringAfter('/', "").substringBefore('#')
        if ((h.startsWith("google.") || h.contains(".google.") || h == "bing.com" || h == "duckduckgo.com") && (path.startsWith("search") || path.isBlank())) return UrlVerdict.SEARCH_PAGE
        return UrlVerdict.OK
    }

    /** The URL as one key for duplicate prevention: trimmed, scheme/host lower-case, no fragment. */
    fun normUrl(url: String): String {
        val u = url.trim().substringBefore('#')
        val i = u.indexOf("://"); if (i < 0) return u
        val rest = u.substring(i + 3)
        val slash = rest.indexOf('/')
        val auth = if (slash < 0) rest else rest.substring(0, slash)
        val tail = if (slash < 0) "" else rest.substring(slash)
        return u.substring(0, i).lowercase() + "://" + auth.lowercase().removePrefix("www.") + tail.ifBlank { "" }
    }

    private val badChars = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private val spaces = Regex("\\s+")

    private fun decode(s: String): String = try { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { s }

    /** A safe file name: the model's name (when given) or the URL's last path segment; an extension from the URL/mime when missing. */
    fun fileName(given: String, url: String, now: Long = System.currentTimeMillis()): String {
        val fromUrl = decode(url.trim().substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/'))
        val urlExt = fromUrl.substringAfterLast('.', "").lowercase().takeIf { it.length in 1..5 && it.all { c -> c.isLetterOrDigit() } && mimeOf("x.$it") != null }
        fun clean(s: String) = s.replace(badChars, " ").replace(spaces, " ").trim().trim('.').take(120)
        var name = clean(given).ifBlank { clean(fromUrl).takeIf { it.contains('.') || it.length >= 3 }.orEmpty() }
        if (name.isBlank() || name.equals(host(url) ?: "", true)) name = "download-$now"
        val ext = name.substringAfterLast('.', "").lowercase()
        if ((ext.isBlank() || mimeOf(name) == null) && urlExt != null) name = "$name.$urlExt"
        return name
    }

    private val mimes = mapOf(
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus",
        "wav" to "audio/wav", "flac" to "audio/flac", "amr" to "audio/amr", "wma" to "audio/x-ms-wma",
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "3gp" to "video/3gpp", "mov" to "video/quicktime", "avi" to "video/x-msvideo",
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp", "heic" to "image/heic",
        "pdf" to "application/pdf", "txt" to "text/plain", "csv" to "text/csv", "epub" to "application/epub+zip",
        "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed", "apk" to "application/vnd.android.package-archive",
    )

    fun mimeOf(name: String): String? = mimes[name.substringAfterLast('.', "").lowercase()]

    /** The first bytes of a file are an HTML document (case-insensitive, leading whitespace/BOM ignored). */
    fun htmlHead(head: String): Boolean = head.trimStart('\uFEFF', ' ', '\n', '\r', '\t').lowercase().let { it.startsWith("<!doctype html") || it.startsWith("<html") }

    /** The stored file's type: the platform's answer unless it is generic, then the extension's. */
    fun mimeFor(name: String, reported: String?): String {
        val r = reported?.trim()?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (r.isNotBlank() && r != "application/octet-stream" && r != "binary/octet-stream") return r
        return mimeOf(name) ?: r.ifBlank { "application/octet-stream" }
    }

    data class Check(val verification: FileRef.Verification, val why: String = "")

    /** The one check of a finished download: a real, complete, non-HTML file. */
    fun verify(bytes: Long, mime: String, announced: Long, name: String, looksHtml: Boolean = false): Check = when {
        bytes <= 0L -> Check(FileRef.Verification.FAILED, "EMPTY")
        looksHtml || mime.startsWith("text/html") || mime == "application/xhtml+xml" || (mimeOf(name) == null && name.substringAfterLast('.', "").lowercase() in setOf("html", "htm", "php", "asp", "aspx")) ->
            Check(FileRef.Verification.FAILED, "NOT_A_FILE")
        announced > 0L && bytes < announced -> Check(FileRef.Verification.FAILED, "INCOMPLETE")
        else -> Check(FileRef.Verification.VERIFIED)
    }

    /**
     * The user refused the download («دانلودش نکن») in this task: in their latest words, or earlier in the task without asking for it
     * again in the latest words.
     */
    fun refused(texts: List<String>): Boolean {
        val t = texts.filter { it.isNotBlank() }
        if (t.isEmpty()) return false
        val last = GoalGate.of(t.last())
        if (GoalGate.Goal.DOWNLOAD in last.negated) return true
        return GoalGate.Goal.DOWNLOAD in GoalGate.of(t.joinToString("\n")).negated && GoalGate.Goal.DOWNLOAD !in last.wanted
    }

    fun human(n: Long): String = when {
        n >= 1_048_576 -> String.format(java.util.Locale.US, "%.1fMB", n / 1_048_576.0)
        n >= 1024 -> "${n / 1024}KB"
        else -> "${n}B"
    }

    /** DownloadManager failure reasons (ERROR_* or an HTTP status). */
    fun reasonText(code: Int): String = when (code) {
        1001 -> "خطای نوشتن فایل در حافظه"
        1002, 1004 -> "خطای HTTP/داده از سرور"
        1005 -> "تغییر مسیرهای زیادی"
        1006 -> "جای خالی کافی در حافظه نیست"
        1007 -> "حافظه‌ی خارجی پیدا نشد"
        1008 -> "دانلود قابل ادامه نبود"
        1009 -> "فایلی با همین اسم از قبل هست"
        in 400..599 -> "سرور خطای HTTP $code داد"
        else -> "خطای ناشناخته ($code)"
    }

    fun pausedText(reason: Int): String = when (reason) {
        2 -> "منتظر اینترنت"
        3 -> "منتظر وای‌فای (حجم زیاد)"
        1 -> "منتظر تلاش دوباره"
        else -> "متوقف"
    }

    fun whyText(why: String): String = when {
        why == "EMPTY" -> "فایل خالی بود (۰ بایت)"
        why == "NOT_A_FILE" -> "لینک به یک صفحه‌ی وب (HTML) رسید، نه به خود فایل"
        why == "INCOMPLETE" -> "فایل کامل دانلود نشد"
        why == "CANCELLED" -> "دانلود لغو شد یا در مدیر دانلود اندروید پیدا نشد"
        why == "GONE" -> "فایل قبلی دیگر در گوشی نیست"
        why.startsWith("REASON_") -> reasonText(why.removePrefix("REASON_").toIntOrNull() ?: 0)
        else -> why
    }

    // ───── texts (the model reads these; only VERIFIED is a success)
    fun okText(r: FileRef, reused: Boolean): String = FinishGate.VERIFIED + (if (reused) " این فایل قبلاً دانلود و بررسی شده و دوباره دانلود نشد: " else " دانلود تمام شد و فایل بررسی شد: ") +
        "«${r.displayName}» در پوشه‌ی Download (${human(r.size)}، ${r.mime}، شناسه ${r.id}). " +
        (if (r.isAudio || r.isVideo) "فقط اگر کاربر پخش هم خواسته، همین فایل را با play_file و file=${r.id} پخش کن؛ وگرنه پخش نکن. " else "") +
        "برای فرستادن: share_file با file=${r.id}."

    fun inProgressText(r: FileRef, bytes: Long, total: Long, paused: String?): String =
        "IN_PROGRESS: دانلود «${r.displayName}» هنوز تمام نشده" + (if (total > 0) " (${human(bytes)} از ${human(total)})" else if (bytes > 0) " (${human(bytes)} تا حالا)" else "") +
            (paused?.let { "، $it" } ?: "") + ". شناسه ${r.id}. await_download با file=${r.id} بزن تا تمام شود؛ تا [تأییدشده] نیامده نگو «دانلود شد»."

    fun failedText(why: String): String = "خطا: دانلود نشد — ${whyText(why)}. هرگز نگو دانلود شد. " +
        (if (why == "NOT_A_FILE") "این لینک خود فایل نبود: با open_url صفحه را باز کن و لینک مستقیم فایل (مثلاً …/name.mp3) را پیدا کن و download_file را با همان بزن. " else "") +
        "اگر راه دیگری نیست، finish با success=false و دلیل را کوتاه بگو."

    const val REFUSED_TEXT = "رد شد: کاربر گفته دانلود نکن؛ download_file نزن و کار دیگری را که خواسته (مثلاً فقط باز کردن صفحه) انجام بده."
    const val NOT_URL_TEXT = "خطا: download_file فقط لینک مستقیم یک فایل (http/https) می‌گیرد، نه اسم یا عبارت جستجو. اگر لینک را نداری، با open_url جستجو کن، " +
        "یک صفحه‌ی معتبر را باز کن، لینک مستقیم فایل را پیدا کن و download_file را با همان لینک بزن."
    const val SEARCH_PAGE_TEXT = "خطا: این لینک صفحه‌ی جستجوست، نه فایل. صفحه را با open_url باز کن و لینک مستقیم فایل را پیدا کن."
    fun streamingText(host: String) = "خطا (UNSUPPORTED_SOURCE): «$host» سرویس پخش آنلاین است و فایل مستقیم برای دانلود نمی‌دهد؛ دانلود از آن پشتیبانی نمی‌شود " +
        "(دور زدن محدودیتش مجاز نیست). به کاربر صادقانه بگو. اگر کاربر بخواهد می‌توانی همان‌جا پخشش کنی (play_media با app همان سرویس)."
    const val NO_DOWNLOAD_TEXT = "خطا: دانلود در جریانی پیدا نشد؛ اول download_file با لینک فایل بزن."
}

/** Android's side of a download (DownloadManager + ContentResolver), behind an interface so [DownloadFlow] is tested without a device. */
interface DownloadPort {
    /** A DownloadManager row. */
    data class Row(val status: Int, val reason: Int, val bytes: Long, val total: Long, val localUri: String?, val mediaType: String?, val mediaUri: String?)
    /**
     * The stored file as the app can open it: [size] < 0 = could not be opened; [pending] = MediaStore IS_PENDING is still 1 (API 29+);
     * [looksHtml] = its first bytes are an HTML document (a server that answered a page under a file name).
     */
    data class Stored(val uri: String, val size: Long, val mime: String?, val path: String?, val pending: Boolean, val looksHtml: Boolean = false)

    /** Starts the download into the public Download folder; the DownloadManager id. Throws when the platform refuses the request. */
    fun enqueue(url: String, name: String, mime: String?): Long
    fun query(id: Long): Row?
    fun inspect(id: Long, row: Row): Stored
    /** Removes the download and its file (failed or not a file). */
    fun remove(id: Long)
    /** Size of the file behind [uri], -1 when it cannot be opened. */
    fun readable(uri: String): Long
    /** 2.32.39 §127: rows of the public Download folder added at or after [sinceMs] (any app — a browser download). */
    fun recentFiles(sinceMs: Long): List<BrowserDownload.Cand> = emptyList()
    /** 2.32.39 §127: the first bytes of the file behind [uri] are an HTML document. */
    fun htmlAt(uri: String): Boolean = false
}

/** The one place that runs download_file / await_download (the decision of every outcome is [DownloadPolicy]). */
class DownloadFlow(
    private val store: FileRefStore,
    private val port: DownloadPort,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val pause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
) {
    /** download_file */
    suspend fun start(url: String, givenName: String, taskId: Long, refused: Boolean): String {
        if (refused) return DownloadPolicy.REFUSED_TEXT
        when (DownloadPolicy.checkUrl(url)) {
            DownloadPolicy.UrlVerdict.NOT_A_URL -> return DownloadPolicy.NOT_URL_TEXT
            DownloadPolicy.UrlVerdict.SEARCH_PAGE -> return DownloadPolicy.SEARCH_PAGE_TEXT
            DownloadPolicy.UrlVerdict.STREAMING_PAGE -> return DownloadPolicy.streamingText(DownloadPolicy.host(url) ?: url)
            DownloadPolicy.UrlVerdict.OK -> {}
        }
        val key = DownloadPolicy.normUrl(url)
        store.reusableDownload(key, taskId, clock())?.let { prev ->
            if (prev.verification == FileRef.Verification.PENDING) return awaitRef(prev, DownloadPolicy.FIRST_WAIT_MS, taskId)
            if (port.readable(prev.uri) > 0) return DownloadPolicy.okText(prev, reused = true)
            store.update(prev.id) { it.copy(verification = FileRef.Verification.FAILED, why = "GONE") }
        }
        val name = DownloadPolicy.fileName(givenName, url, clock())
        val id = try { port.enqueue(url.trim(), name, DownloadPolicy.mimeOf(name)) } catch (e: Exception) {
            return "خطا: دانلود شروع نشد (${e.javaClass.simpleName}${e.message?.let { ": " + it.take(120) } ?: ""}). هرگز نگو دانلود شد."
        }
        val ref = store.add(name, "", DownloadPolicy.mimeOf(name) ?: "application/octet-stream", 0L, FileRef.Source.DOWNLOAD, taskId,
            FileRef.Verification.PENDING, sourceUrl = key, downloadId = id)
        return awaitRef(ref, DownloadPolicy.FIRST_WAIT_MS, taskId)
    }

    /**
     * await_download: [ref] an id from download_file (blank = the newest pending download). 2.32.39 §127: with no download_file to wait
     * for, the browser's download of this task ([taskStartMs]; 0 = unknown ⇒ the old «no download» answer) is looked for and checked.
     */
    suspend fun await(ref: String, seconds: Int, taskId: Long, taskStartMs: Long = 0L): String {
        val r = (if (ref.isBlank()) store.latestDownload(FileRef.Verification.PENDING) else store.get(ref))
            ?.takeIf { it.source == FileRef.Source.DOWNLOAD }
            ?: return browser(taskStartMs, seconds.coerceIn(1, DownloadPolicy.AWAIT_MAX_S) * 1000L, taskId)
        return when (r.verification) {
            FileRef.Verification.VERIFIED -> if (port.readable(r.uri) > 0) DownloadPolicy.okText(r, reused = true) else {
                store.update(r.id) { it.copy(verification = FileRef.Verification.FAILED, why = "GONE") }; DownloadPolicy.failedText("GONE") }
            FileRef.Verification.PENDING -> awaitRef(r, seconds.coerceIn(1, DownloadPolicy.AWAIT_MAX_S) * 1000L, taskId)
            else -> DownloadPolicy.failedText(r.why.ifBlank { "CANCELLED" })
        }
    }

    /**
     * 2.32.39 §127: the browser's download of this task — the decision is [BrowserDownload.decide]; the file must keep its size over one
     * poll (still growing ⇒ keep waiting) and pass [DownloadPolicy.verify]. Never deletes the file (it is not the app's download).
     */
    suspend fun browser(taskStartMs: Long, timeoutMs: Long, taskId: Long): String {
        if (taskStartMs <= 0L) return DownloadPolicy.NO_DOWNLOAD_TEXT
        val t0 = clock()
        var writing = false
        while (true) {
            val cands = try { port.recentFiles(taskStartMs - BrowserDownload.ADDED_SLACK_MS) } catch (_: Exception) { emptyList() }
            val p = BrowserDownload.decide(cands, taskStartMs)
            writing = p.state != BrowserDownload.State.NONE
            val c = p.cand
            if (c != null) {
                val s1 = port.readable(c.uri)
                if (s1 > 0L) {
                    pause(DownloadPolicy.POLL_MS)
                    if (port.readable(c.uri) == s1) return browserFinish(c, s1, taskId)
                }
            }
            if (clock() - t0 >= timeoutMs) break
            pause(DownloadPolicy.POLL_MS)
        }
        return if (writing) BrowserDownload.WRITING_TEXT else BrowserDownload.NONE_TEXT
    }

    private fun browserFinish(c: BrowserDownload.Cand, size: Long, taskId: Long): String {
        val mime = DownloadPolicy.mimeFor(c.name, c.mime)
        val check = DownloadPolicy.verify(size, mime, 0L, c.name, port.htmlAt(c.uri))
        if (check.verification != FileRef.Verification.VERIFIED) { Reporter.problem("download.verify", "browser ${check.why}"); return DownloadPolicy.failedText(check.why) }
        val ref = store.add(c.name, c.uri, mime, size, FileRef.Source.DOWNLOAD, taskId, FileRef.Verification.VERIFIED,
            sourceUrl = "browser", path = c.path, folder = "Download", createdAt = clock())
        return DownloadPolicy.okText(ref, reused = false)
    }

    private suspend fun awaitRef(ref: FileRef, timeoutMs: Long, taskId: Long): String {
        val t0 = clock()
        var last: DownloadPort.Row? = null
        while (true) {
            val row = port.query(ref.downloadId) ?: return fail(ref, "CANCELLED", remove = false)
            last = row
            when (DownloadPolicy.phase(row.status)) {
                DownloadPolicy.Phase.FAILED -> return fail(ref, "REASON_${row.reason}", remove = true)
                DownloadPolicy.Phase.SUCCESS -> {
                    val s = port.inspect(ref.downloadId, row)
                    if (!s.pending) return finish(ref, row, s, taskId)
                }
                DownloadPolicy.Phase.RUNNING -> {}
            }
            if (clock() - t0 >= timeoutMs) break
            pause(DownloadPolicy.POLL_MS)
        }
        val r = last!!
        return DownloadPolicy.inProgressText(ref, r.bytes, r.total, if (r.status == DownloadPolicy.ST_PAUSED) DownloadPolicy.pausedText(r.reason) else null)
    }

    private fun finish(ref: FileRef, row: DownloadPort.Row, s: DownloadPort.Stored, taskId: Long): String {
        val name = s.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: ref.displayName
        val mime = DownloadPolicy.mimeFor(name, s.mime ?: row.mediaType)
        val check = DownloadPolicy.verify(s.size, mime, row.total, name, s.looksHtml)
        if (check.verification != FileRef.Verification.VERIFIED) { Reporter.problem("download.verify", "manager ${check.why}"); return fail(ref, check.why, remove = true) }
        val done = store.update(ref.id) {
            it.copy(uri = s.uri, displayName = name, mime = mime, size = s.size, path = s.path, folder = "Download", taskId = taskId,
                verification = FileRef.Verification.VERIFIED, createdAt = clock(), why = "")
        } ?: return fail(ref, "CANCELLED", remove = false)
        return DownloadPolicy.okText(done, reused = false)
    }

    private fun fail(ref: FileRef, why: String, remove: Boolean): String {
        if (remove) try { port.remove(ref.downloadId) } catch (_: Exception) {}
        store.update(ref.id) { it.copy(verification = FileRef.Verification.FAILED, why = why) }
        return DownloadPolicy.failedText(why)
    }
}
