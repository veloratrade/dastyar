package ir.dastyar.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * 2.32.34 — §121 FileRef (docs/specs/policy-rules.md §121, test FileRefTest).
 *
 * One persistent record per file the assistant has touched: found (find_file), picked (pick_file) or downloaded (download_file).
 * Before this, file ids («f1») lived only in `FileActions.found` (process memory): after the service restarted, «f1» meant nothing and
 * a downloaded file could not be handed to the player. Ids keep the old «f<n>» form (prompts, GoalGate's find_file listing and the
 * model's habits stay valid) but the counter and the records are stored in the encrypted memory store ([MemKV], key [K_FILES]),
 * so an id is never reused and survives a restart.
 *
 * Pure Kotlin (org.json only): the Android side ([FileActions], [DownloadActions]) creates the records.
 */
data class FileRef(
    val id: String,
    /** content:// or file:// URI as a string ("" while a download is still pending) */
    val uri: String,
    val displayName: String,
    val mime: String,
    val size: Long,
    val source: Source,
    val createdAt: Long,
    /** the task (ActionExecutor.newTask id) that created or last verified it; 0 = unknown */
    val taskId: Long,
    val verification: Verification,
    /** download only: the normalized source URL (duplicate prevention) */
    val sourceUrl: String = "",
    /** download only: the DownloadManager id (-1 = none) */
    val downloadId: Long = -1L,
    /** file system path when one is known (FileProvider sharing) */
    val path: String? = null,
    val folder: String = "",
    /** last failure reason code (download), "" = none */
    val why: String = "",
) {
    enum class Source(val key: String) { DOWNLOAD("download"), FOUND("found"), PICKED("picked");
        companion object { fun of(k: String?) = values().firstOrNull { it.key == k } ?: FOUND } }

    /** Evidence-based state of the file (master prompt §3F). FOUND/PICKED are UNVERIFIED: a query row, not a re-checked file. */
    enum class Verification { VERIFIED, PARTIALLY_VERIFIED, UNVERIFIED, PENDING, FAILED, BLOCKED;
        companion object { fun of(k: String?) = values().firstOrNull { it.name == k } ?: UNVERIFIED } }

    val isAudio: Boolean get() = mime.startsWith("audio/") || mime == "application/ogg"
    val isVideo: Boolean get() = mime.startsWith("video/")

    fun toJson(): JSONObject = JSONObject().put("id", id).put("u", uri).put("n", displayName).put("m", mime).put("s", size)
        .put("src", source.key).put("t", createdAt).put("task", taskId).put("v", verification.name)
        .apply {
            if (sourceUrl.isNotBlank()) put("url", sourceUrl)
            if (downloadId >= 0) put("dl", downloadId)
            if (path != null) put("p", path)
            if (folder.isNotBlank()) put("f", folder)
            if (why.isNotBlank()) put("w", why)
        }

    companion object {
        fun fromJson(o: JSONObject?): FileRef? {
            if (o == null) return null
            val id = o.optString("id"); if (id.isBlank()) return null
            return FileRef(id, o.optString("u"), o.optString("n"), o.optString("m", "application/octet-stream"), o.optLong("s"),
                Source.of(o.optString("src")), o.optLong("t"), o.optLong("task"), Verification.of(o.optString("v")),
                o.optString("url"), o.optLong("dl", -1L), if (o.has("p")) o.optString("p") else null, o.optString("f"), o.optString("w"))
        }
    }
}

/**
 * The persistent file references (one decision point for ids, lookup, duplicates and eviction). Thread-safe.
 * Persisted as {"seq": n, "items": [...]} under [K_FILES]; [save] is explicit so a find_file listing of 40 rows is one write.
 */
class FileRefStore(private val kv: MemKV, private val clock: () -> Long = { System.currentTimeMillis() }, private val max: Int = MAX) {
    companion object {
        const val K_FILES = "mem_files"
        /** records kept; FOUND/PICKED rows are evicted before downloads */
        const val MAX = 80
        /** a VERIFIED download of the same URL newer than this is reused instead of downloading again (any task) */
        const val REUSE_MS = 24 * 3_600_000L
        /** a PENDING download older than this is not awaited any more (DownloadManager lost it or it was cancelled) */
        const val PENDING_STALE_MS = 3_600_000L
        /** the prompt line shows downloads this recent */
        const val SHOW_MS = 3 * 86_400_000L
    }

    private val items = LinkedHashMap<String, FileRef>()
    private var seq = 0

    init { load(kv.get(K_FILES)) }

    private fun load(s: String?) {
        if (s.isNullOrBlank()) return
        try {
            val o = JSONObject(s)
            seq = o.optInt("seq")
            val a = o.optJSONArray("items") ?: JSONArray()
            for (i in 0 until a.length()) FileRef.fromJson(a.optJSONObject(i))?.let { items[it.id] = it }
            // a damaged counter never reuses an id
            items.keys.mapNotNull { it.removePrefix("f").toIntOrNull() }.maxOrNull()?.let { if (it > seq) seq = it }
        } catch (_: Exception) { items.clear(); seq = 0 }
    }

    @Synchronized fun save() {
        kv.put(K_FILES, JSONObject().put("seq", seq).put("items", JSONArray().apply { items.values.forEach { put(it.toJson()) } }).toString())
    }

    @Synchronized fun all(): List<FileRef> = items.values.toList()

    /**
     * Records a file. The same URI (or the same path) is the same record: its id is kept and its fields are refreshed — except that a
     * FOUND/PICKED row never downgrades a VERIFIED download of the same file.
     */
    @Synchronized fun add(name: String, uri: String, mime: String, size: Long, source: FileRef.Source, taskId: Long,
                          verification: FileRef.Verification, sourceUrl: String = "", downloadId: Long = -1L, path: String? = null,
                          folder: String = "", createdAt: Long = clock(), persist: Boolean = true): FileRef {
        val prev = items.values.firstOrNull { (uri.isNotBlank() && it.uri == uri) || (path != null && it.path == path) }
        val ref = if (prev != null) {
            if (prev.source == FileRef.Source.DOWNLOAD && source != FileRef.Source.DOWNLOAD) prev
            else prev.copy(displayName = name, uri = uri, mime = mime, size = size, source = source, taskId = taskId, verification = verification,
                sourceUrl = sourceUrl.ifBlank { prev.sourceUrl }, downloadId = if (downloadId >= 0) downloadId else prev.downloadId,
                path = path ?: prev.path, folder = folder.ifBlank { prev.folder }, createdAt = createdAt)
        } else FileRef("f${++seq}", uri, name, mime, size, source, createdAt, taskId, verification, sourceUrl, downloadId, path, folder)
        items.remove(ref.id); items[ref.id] = ref
        evict()
        if (persist) save()
        return ref
    }

    /** Replaces a record's fields (same id). Unknown id ⇒ null. */
    @Synchronized fun update(id: String, persist: Boolean = true, change: (FileRef) -> FileRef): FileRef? {
        val cur = items[id] ?: return null
        val n = change(cur).copy(id = cur.id)
        items[id] = n
        if (persist) save()
        return n
    }

    @Synchronized fun remove(id: String) { if (items.remove(id) != null) save() }

    private fun evict() {
        while (items.size > max) {
            val victim = items.values.firstOrNull { it.source != FileRef.Source.DOWNLOAD } ?: items.values.firstOrNull { it.verification != FileRef.Verification.PENDING }
                ?: items.values.first()
            items.remove(victim.id)
        }
    }

    /** By id («f3»), then by URI, then by exact display name (newest). */
    @Synchronized fun get(ref: String): FileRef? {
        val r = ref.trim().trim('«', '»', '"')
        if (r.isBlank()) return null
        return items[r] ?: items.values.lastOrNull { it.uri == r } ?: items.values.lastOrNull { it.displayName == r }
    }

    /**
     * Duplicate prevention for download_file: a record of the same (normalized) URL that is either VERIFIED (this task, or within
     * [REUSE_MS]) or still PENDING (younger than [PENDING_STALE_MS]). FAILED records are never reused (a retry downloads again).
     */
    @Synchronized fun reusableDownload(normUrl: String, taskId: Long, now: Long = clock()): FileRef? =
        items.values.lastOrNull { r ->
            r.source == FileRef.Source.DOWNLOAD && r.sourceUrl == normUrl && when (r.verification) {
                FileRef.Verification.VERIFIED -> (taskId != 0L && r.taskId == taskId) || now - r.createdAt in 0..REUSE_MS
                FileRef.Verification.PENDING -> now - r.createdAt in 0..PENDING_STALE_MS
                else -> false
            }
        }

    /** The newest download record (any state), for «await_download» without an id and for the memory line. */
    @Synchronized fun latestDownload(state: FileRef.Verification? = null): FileRef? =
        items.values.lastOrNull { it.source == FileRef.Source.DOWNLOAD && (state == null || it.verification == state) }

    /** One line for the memory block: the newest verified download (so «پخشش کن» in a later turn finds it). */
    @Synchronized fun block(now: Long = clock()): String {
        val d = latestDownload(FileRef.Verification.VERIFIED)?.takeIf { now - it.createdAt in 0..SHOW_MS } ?: return ""
        return "- آخرین فایل دانلودشده: «${d.displayName}» (شناسه ${d.id}، ${d.mime}، ${MemText.age(now, d.createdAt)})"
    }

    @Synchronized fun clear() { items.clear(); save() }
}
