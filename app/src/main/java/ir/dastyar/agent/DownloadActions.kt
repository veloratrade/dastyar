package ir.dastyar.agent

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * 2.32.35 — §122: Android's DownloadManager behind [DownloadPort] (the decisions are in [DownloadFlow] / [DownloadPolicy]).
 *
 * The file goes to the public Download folder (setDestinationInExternalPublicDir). API 29+: DownloadManager itself inserts the MediaStore
 * Downloads row (IS_PENDING while writing); the app reads it back through that row (or the download's own content URI, which the
 * requesting app may open) and treats IS_PENDING = 1 as «still running». API 26–28: the public folder needs WRITE_EXTERNAL_STORAGE
 * (manifest maxSdkVersion 28, asked at the first download by [DownloadActions]).
 */
class AndroidDownloadPort(private val ctx: Context) : DownloadPort {
    private val dm: DownloadManager get() = ctx.getSystemService(DownloadManager::class.java)

    override fun enqueue(url: String, name: String, mime: String?): Long {
        val r = DownloadManager.Request(Uri.parse(url))
            .setTitle(name)
            .setDescription(Identity.APP_NAME)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        if (mime != null) r.setMimeType(mime)
        if (Build.VERSION.SDK_INT < 29) scanBeforeQ(r)
        return dm.enqueue(r)
    }

    /** API 26–28: the finished file is added to the media library (API 29+ DownloadManager does it through MediaStore itself). */
    @Suppress("DEPRECATION")
    private fun scanBeforeQ(r: DownloadManager.Request) { r.allowScanningByMediaScanner() }

    /** DownloadManager's column «mediaprovider_uri» (Downloads.Impl.COLUMN_MEDIAPROVIDER_URI; in the query projection on API 29+) */
    private val colMediaUri = "mediaprovider_uri"

    private fun Cursor.str(col: String): String? = getColumnIndex(col).takeIf { it >= 0 }?.let { try { getString(it) } catch (_: Exception) { null } }
    private fun Cursor.int(col: String): Int = getColumnIndex(col).takeIf { it >= 0 }?.let { try { getInt(it) } catch (_: Exception) { 0 } } ?: 0
    private fun Cursor.long(col: String): Long = getColumnIndex(col).takeIf { it >= 0 }?.let { try { getLong(it) } catch (_: Exception) { 0L } } ?: 0L

    override fun query(id: Long): DownloadPort.Row? = try {
        dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) null
            else DownloadPort.Row(c.int(DownloadManager.COLUMN_STATUS), c.int(DownloadManager.COLUMN_REASON),
                c.long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR), c.long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                c.str(DownloadManager.COLUMN_LOCAL_URI), c.str(DownloadManager.COLUMN_MEDIA_TYPE),
                if (Build.VERSION.SDK_INT >= 29) c.str(colMediaUri) else null)
        }
    } catch (_: Exception) { null }

    override fun readable(uri: String): Long = try {
        val u = Uri.parse(uri)
        when (u.scheme) {
            "file" -> File(u.path ?: "").let { if (it.isFile) it.length() else -1L }
            "content" -> ctx.contentResolver.openFileDescriptor(u, "r")?.use { it.statSize } ?: -1L
            else -> -1L
        }
    } catch (_: Exception) { -1L }

    private fun head(uri: String): String = try {
        val u = Uri.parse(uri)
        val ins = if (u.scheme == "file") File(u.path ?: "").inputStream() else ctx.contentResolver.openInputStream(u)
        ins?.use { s -> val b = ByteArray(256); val n = s.read(b); if (n > 0) String(b, 0, n, Charsets.ISO_8859_1) else "" } ?: ""
    } catch (_: Exception) { "" }

    private fun isPending(media: String): Boolean = Build.VERSION.SDK_INT >= 29 && try {
        ctx.contentResolver.query(Uri.parse(media), arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, null)?.use { c ->
            c.moveToFirst() && c.getInt(0) == 1
        } ?: false
    } catch (_: Exception) { false }

    override fun inspect(id: Long, row: DownloadPort.Row): DownloadPort.Stored {
        val path = row.localUri?.let { Uri.parse(it) }?.takeIf { it.scheme == "file" }?.path
        val media = row.mediaUri?.takeIf { it.startsWith("content://") }
        val own = try { dm.getUriForDownloadedFile(id)?.toString() } catch (_: Exception) { null }
        val candidates = listOfNotNull(media, own, row.localUri?.takeIf { it.startsWith("content://") }, path?.let { Uri.fromFile(File(it)).toString() }).distinct()
        var chosen: String? = null; var size = -1L
        for (u in candidates) { val s = readable(u); if (s >= 0) { chosen = u; size = s; if (s > 0) break } }
        val mime = row.mediaType?.takeIf { it.isNotBlank() } ?: try { dm.getMimeTypeForDownloadedFile(id) } catch (_: Exception) { null }
            ?: chosen?.let { try { ctx.contentResolver.getType(Uri.parse(it)) } catch (_: Exception) { null } }
        return DownloadPort.Stored(chosen ?: candidates.firstOrNull().orEmpty(), size, mime, path, pending = media != null && isPending(media),
            looksHtml = chosen != null && size > 0 && DownloadPolicy.htmlHead(head(chosen)))
    }

    override fun remove(id: Long) { try { dm.remove(id) } catch (_: Exception) {} }

    override fun htmlAt(uri: String): Boolean = DownloadPolicy.htmlHead(head(uri))

    /**
     * 2.32.39 §127: MediaStore rows in the public Download folder added at or after [sinceMs] (newest first, ≤ 20). Another app's
     * download (the browser's) is visible here through READ_MEDIA_* for media files (API 33+) / READ_EXTERNAL_STORAGE (≤ 32), or any
     * file with all-files access; its IS_PENDING rows are not (MediaStore hides other apps' pending rows), so a file appears when complete.
     * The URI is the Files collection's (the same as find_file's, which play_file opens).
     */
    @Suppress("DEPRECATION")
    override fun recentFiles(sinceMs: Long): List<BrowserDownload.Cand> {
        val out = ArrayList<BrowserDownload.Cand>()
        val coll = MediaStore.Files.getContentUri("external")
        val q = Build.VERSION.SDK_INT >= 29
        val sel = StringBuilder("${MediaStore.MediaColumns.DATE_ADDED} >= ?")
        val args = arrayListOf((sinceMs / 1000).toString())
        if (q) { sel.append(" AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"); args.add("${Environment.DIRECTORY_DOWNLOADS}/%") }
        else { sel.append(" AND ${MediaStore.MediaColumns.DATA} LIKE ?"); args.add("%/${Environment.DIRECTORY_DOWNLOADS}/%") }
        val proj = arrayListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATA)
        if (q) proj.add(MediaStore.MediaColumns.IS_PENDING)
        try {
            ctx.contentResolver.query(coll, proj.toTypedArray(), sel.toString(), args.toTypedArray(), "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < 20) {
                    val id = c.getLong(0); val name = c.getString(1) ?: continue
                    val pending = q && c.getInt(6) == 1
                    out.add(BrowserDownload.Cand(android.content.ContentUris.withAppendedId(coll, id).toString(), name, c.getString(4),
                        if (c.isNull(2)) 0L else c.getLong(2), c.getLong(3) * 1000L, pending, c.getString(5)))
                }
            }
        } catch (_: Exception) {}
        return out
    }
}

/** download_file / await_download for ActionExecutor: the user's refusal, the API 26–28 storage permission, then [DownloadFlow]. */
class DownloadActions(private val service: AgentService) {
    private val flow by lazy { DownloadFlow(DastyarApp.app.memory.files, AndroidDownloadPort(service)) }

    suspend fun download(url: String, name: String, taskId: Long, taskTexts: List<String>): String {
        if (DownloadPolicy.refused(taskTexts)) return DownloadPolicy.REFUSED_TEXT
        if (Build.VERSION.SDK_INT < 29 && !HelperActivity.has(service, Manifest.permission.WRITE_EXTERNAL_STORAGE) &&
            !HelperActivity.ensure(service, "${Identity.APP_NAME} برای ذخیره‌ی فایل دانلودی در پوشه‌ی Download به اجازه‌ی حافظه نیاز دارد", Manifest.permission.WRITE_EXTERNAL_STORAGE))
            return "NEED_PERMISSION: اجازه‌ی حافظه برای ذخیره در پوشه‌ی Download داده نشد؛ دانلود انجام نشد. به کاربر کوتاه بگو برای دانلود باید این اجازه را بدهد."
        return flow.start(url, name, taskId, refused = false)
    }

    suspend fun await(ref: String, seconds: Int, taskId: Long, taskStartMs: Long = 0L): String = flow.await(ref, seconds, taskId, taskStartMs)

    /** 2.32.39 §127: GoalGate's own look for this task's browser download before it holds a finish (bounded wait) */
    suspend fun probe(taskStartMs: Long, taskId: Long): String = flow.browser(taskStartMs, BrowserDownload.PROBE_WAIT_MS, taskId)
}
