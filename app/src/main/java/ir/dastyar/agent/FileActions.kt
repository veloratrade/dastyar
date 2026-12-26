package ir.dastyar.agent

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * پیدا کردن فایل در حافظه‌ی گوشی و فرستادنش به یک اپ با Intent اشتراک (بدون گشتن در انتخابگر داخل اپ).
 * دسترسی: اندروید ۱۱+ «دسترسی به همه‌ی فایل‌ها» (برای PDF و اسناد لازم است؛ READ_MEDIA_* فقط عکس/فیلم/صوت را نشان می‌دهد)،
 * اندروید ۱۰ و پایین‌تر READ_EXTERNAL_STORAGE، و در هر صورت انتخابگر فایل سیستم (SAF) به‌عنوان راه بی‌اجازه.
 */
class FileActions(private val service: AgentService) {
    data class Found(val id: String, val name: String, val uri: Uri, val mime: String, val size: Long, val modified: Long, val path: String?, val folder: String)

    /** this process's cache of the rows listed so far; the ids and records themselves are persistent (§121 [FileRefStore]) */
    private val found = LinkedHashMap<String, Found>()
    /** 2.32.34 §121: the task that lists/picks files (ActionExecutor.newTask) */
    @Volatile var taskId: Long = 0L

    /** 2.32.34 §121: the persistent references (ids «f<n>» are never reused and survive a restart) */
    private val refs: FileRefStore? get() = try { DastyarApp.app.memory.files } catch (_: Throwable) { null }

    private fun kindMime(kind: String, ext: String): String? = when {
        ext.isNotBlank() -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase().trimStart('.'))
        kind == "pdf" -> "application/pdf"
        kind == "image" -> "image/*"; kind == "video" -> "video/*"; kind == "audio" -> "audio/*"
        else -> null
    }

    private fun mediaOnly(kind: String, ext: String): String? {
        val m = kindMime(kind, ext) ?: return null
        return when { m.startsWith("image") -> Manifest.permission.READ_MEDIA_IMAGES; m.startsWith("video") -> Manifest.permission.READ_MEDIA_VIDEO; m.startsWith("audio") -> Manifest.permission.READ_MEDIA_AUDIO; else -> null }
    }

    fun hasFullAccess(): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else HelperActivity.has(service, Manifest.permission.READ_EXTERNAL_STORAGE)

    /** اجازه‌ی لازم را می‌گیرد؛ برای اسناد در اندروید ۱۱+ صفحه‌ی «دسترسی به همه‌ی فایل‌ها» را باز می‌کند و تا ۶۰ ثانیه منتظر می‌ماند. */
    private suspend fun ensureAccess(kind: String, ext: String): Boolean {
        if (hasFullAccess()) return true
        if (Build.VERSION.SDK_INT >= 33) mediaOnly(kind, ext)?.let { p ->
            return HelperActivity.ensure(service, "${Identity.APP_NAME} برای پیدا کردن فایل به اجازه‌ی دسترسی نیاز دارد", p)
        }
        if (Build.VERSION.SDK_INT < 30) return HelperActivity.ensure(service, "${Identity.APP_NAME} برای پیدا کردن فایل‌ها به اجازه‌ی حافظه نیاز دارد", Manifest.permission.READ_EXTERNAL_STORAGE)
        if (Build.VERSION.SDK_INT < 33 && mediaOnly(kind, ext) != null)
            return HelperActivity.ensure(service, "${Identity.APP_NAME} برای پیدا کردن فایل به اجازه‌ی حافظه نیاز دارد", Manifest.permission.READ_EXTERNAL_STORAGE)
        // اسناد (PDF، Word…) در اندروید ۱۱+: فقط با «دسترسی به همه‌ی فایل‌ها»
        val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${service.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = try { service.startActivity(i); true } catch (_: Exception) {
            try { service.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Exception) { false }
        }
        if (!opened) return false
        service.runOnMain { android.widget.Toast.makeText(service, "برای پیدا کردن فایل، «اجازه‌ی دسترسی برای مدیریت همه‌ی فایل‌ها» را برای ${Identity.APP_NAME} روشن کنید", android.widget.Toast.LENGTH_LONG).show() }
        service.speaker.speak("بَرایِ پِیدا کَردَنِ فایل، اِجازه‌یِ دَسترِسی بِه فایل‌ها رو روشَن کُن.")
        val t0 = System.currentTimeMillis()
        while (System.currentTimeMillis() - t0 < 60_000) {
            delay(500)
            if (Environment.isExternalStorageManager()) {
                delay(300); service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                return true
            }
        }
        return false
    }

    /** A listed/picked file: one persistent [FileRef] (same URI or path ⇒ same id), cached here for this process. */
    private fun register(name: String, uri: Uri, mime: String, size: Long, modified: Long, path: String?, folder: String,
                         source: FileRef.Source = FileRef.Source.FOUND, persist: Boolean = true): Found {
        found.values.firstOrNull { it.uri == uri || (path != null && it.path == path) }?.let { return it }
        val id = refs?.add(name, uri.toString(), mime, size, source, taskId, FileRef.Verification.UNVERIFIED, path = path, folder = folder,
            createdAt = modified, persist = persist)?.id ?: "p${found.size + 1}"
        val f = Found(id, name, uri, mime, size, modified, path, folder)
        found[f.id] = f
        return f
    }

    private fun human(n: Long) = when { n >= 1_048_576 -> String.format(Locale.US, "%.1fMB", n / 1_048_576.0); n >= 1024 -> "${n / 1024}KB"; else -> "${n}B" }

    /** find_file: جستجو در MediaStore (و پوشه‌های Download/Documents) بر اساس اسم، پسوند و تازگی. */
    suspend fun findFile(query: String, ext: String, kind: String, days: Int, limit: Int): String {
        if (!ensureAccess(kind, ext)) return "NEED_PERMISSION: اجازه‌ی دسترسی به فایل‌ها داده نشد. با ask_user کوتاه بگو «برای پیدا کردن فایل باید اجازه‌ی دسترسی به فایل‌ها رو بدی؛ بدی یا خودت از انتخابگر فایل انتخابش می‌کنی؟». اگر کاربر خواست خودش انتخاب کند pick_file بزن. خودت کلید اجازه را نزن."
        val e = ext.lowercase().trimStart('.').ifBlank { if (kind == "pdf") "pdf" else "" }
        val words = query.trim().split(Regex("\\s+")).filter { it.length >= 2 && !it.equals(e, true) && it.lowercase() !in setOf("pdf", "فایل", "file", "آخرین", "اخرین", "latest", "جدیدترین") }
        val results = withContext(Dispatchers.IO) { queryStore(words, e, kind, days) }
        if (results.isEmpty() && words.isNotEmpty()) {
            val recent = withContext(Dispatchers.IO) { queryStore(emptyList(), e, kind, days) }.take(limit)
            if (recent.isEmpty()) return "NOT_FOUND: هیچ فایلی${if (e.isNotBlank()) " با پسوند .$e" else ""} در حافظه‌ی گوشی پیدا نشد. به کاربر بگو و بپرس کجاست، یا pick_file بزن تا خودش انتخاب کند."
            return "فایلی با اسم «$query» پیدا نشد. تازه‌ترین فایل‌های${if (e.isNotBlank()) " .$e" else ""}:\n" + fmt(recent) + "\nاگر معلوم نیست کدام است با ask_user بپرس (۲ یا ۳ اسم را بگو)."
        }
        if (results.isEmpty()) return "NOT_FOUND: هیچ فایلی${if (e.isNotBlank()) " .$e" else ""} در حافظه‌ی گوشی پیدا نشد. به کاربر بگو، یا pick_file بزن تا خودش انتخاب کند."
        val top = results.take(limit.coerceIn(1, 8))
        return "${results.size} فایل پیدا شد (تازه‌ترین اول):\n" + fmt(top) +
            "\nبرای فرستادن، share_file با شناسه (مثلاً ${top[0].id}) بزن. اگر کاربر دقیقاً نگفته کدام و بیش از یکی مناسب است، اول با ask_user بپرس."
    }

    /** 2.32.46 §144: the newest files of a kind (registered ids), or null when access was refused. */
    suspend fun recent(kind: String, days: Int, limit: Int): List<Found>? {
        if (!ensureAccess(kind, "")) return null
        return withContext(Dispatchers.IO) { queryStore(emptyList(), "", kind, days) }.take(limit)
    }

    private fun fmt(list: List<Found>): String {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return list.joinToString("\n") { "${it.id}: «${it.name}» — ${df.format(Date(it.modified))}، ${human(it.size)}، پوشه: ${it.folder}" }
    }

    @Suppress("DEPRECATION")
    private fun queryStore(words: List<String>, ext: String, kind: String, days: Int): List<Found> {
        val out = ArrayList<Found>()
        val cr = service.contentResolver
        val uri = MediaStore.Files.getContentUri("external")
        val sel = StringBuilder("${MediaStore.MediaColumns.SIZE} > 0")
        val args = ArrayList<String>()
        if (ext.isNotBlank()) { sel.append(" AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"); args.add("%.$ext") }
        else kindMime(kind, "")?.let { m -> sel.append(" AND ${MediaStore.MediaColumns.MIME_TYPE} LIKE ?"); args.add(m.replace("*", "%")) }
        for (w in words) { sel.append(" AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"); args.add("%$w%") }
        if (days > 0) { sel.append(" AND ${MediaStore.MediaColumns.DATE_MODIFIED} >= ?"); args.add(((System.currentTimeMillis() / 1000) - days * 86400L).toString()) }
        val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATA)
        try {
            cr.query(uri, proj, sel.toString(), args.toTypedArray(), "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < 40) {
                    val id = c.getLong(0); val name = c.getString(1) ?: continue
                    val path = c.getString(5)
                    val mime = c.getString(4) ?: kindMime("", name.substringAfterLast('.', "")) ?: "application/octet-stream"
                    out.add(register(name, android.content.ContentUris.withAppendedId(uri, id), mime, c.getLong(2), c.getLong(3) * 1000, path,
                        path?.let { File(it).parentFile?.name } ?: "?", persist = false))
                }
            }
        } catch (_: Exception) {}
        // فایل‌هایی که هنوز در MediaStore ثبت نشده‌اند (فقط با دسترسی کامل)
        if (hasFullAccess()) {
            val roots = listOf(Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_DOCUMENTS).map { Environment.getExternalStoragePublicDirectory(it) } +
                File(Environment.getExternalStorageDirectory(), "Telegram")
            var scanned = 0
            fun walk(d: File, depth: Int) {
                if (depth > 3 || scanned > 3000) return
                d.listFiles()?.forEach { f ->
                    scanned++
                    if (f.isDirectory) walk(f, depth + 1)
                    else if ((ext.isBlank() || f.name.endsWith(".$ext", true)) && words.all { f.name.contains(it, true) } &&
                        (days <= 0 || f.lastModified() >= System.currentTimeMillis() - days * 86_400_000L) && f.length() > 0 &&
                        (ext.isNotBlank() || kindMime(kind, "") == null || (kindMime("", f.extension) ?: "").startsWith(kindMime(kind, "")!!.substringBefore("*")))) {
                        if (out.none { it.path == f.absolutePath })
                            out.add(register(f.name, Uri.fromFile(f), kindMime("", f.extension) ?: "application/octet-stream", f.length(), f.lastModified(), f.absolutePath, d.name, persist = false))
                    }
                }
            }
            roots.forEach { if (it.exists()) walk(it, 0) }
        }
        // §121: one write for the whole listing
        try { refs?.save() } catch (_: Exception) {}
        return out.sortedByDescending { it.modified }
    }

    /** pick_file: انتخابگر فایل سیستم؛ کاربر خودش انتخاب می‌کند (بدون اجازه‌ی گسترده). */
    suspend fun pickFile(mime: String): String {
        service.overlay.setStatus("منتظر انتخاب فایل…")
        val u = HelperActivity.pick(service, mime.ifBlank { "*/*" }) ?: return "NOT_FOUND: کاربر فایلی انتخاب نکرد."
        var name = "file"; var size = 0L
        try { service.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) { name = c.getString(0) ?: name; size = c.getLong(1) } } } catch (_: Exception) {}
        val f = register(name, u, service.contentResolver.getType(u) ?: mime.ifBlank { "application/octet-stream" }, size, System.currentTimeMillis(), null, "انتخاب کاربر", FileRef.Source.PICKED)
        return "کاربر فایل «${f.name}» را انتخاب کرد (شناسه ${f.id}). حالا share_file با همین شناسه بزن."
    }

    /**
     * A file by id («f3»), URI or name: this process's listing first, then the persistent [FileRef]s (§121) — so an id from an earlier
     * turn, or a file downloaded by download_file, still resolves after the service restarted.
     */
    /** 2.32.48 §147 e: every file this process has listed so far (the task's possible inputs) */
    fun known(): List<Found> = synchronized(found) { found.values.toList() }

    fun get(ref: String): Found? {
        val r = ref.trim()
        found[r]?.let { return it }
        found.values.firstOrNull { it.uri.toString() == r || it.name == r }?.let { return it }
        val fr = refs?.get(r)?.takeIf { it.uri.isNotBlank() && it.verification != FileRef.Verification.PENDING && it.verification != FileRef.Verification.FAILED } ?: return null
        return Found(fr.id, fr.displayName, Uri.parse(fr.uri), fr.mime, fr.size, fr.createdAt, fr.path, fr.folder.ifBlank { "?" }).also { found[it.id] = it }
    }

    /** Uri قابل‌اشتراک: برای فایل مسیردار از FileProvider خودمان (مطمئن‌ترین راه با اجازه‌ی خواندن موقت). */
    fun shareUri(f: Found): Uri {
        val p = f.path
        if (p != null) try {
            val file = File(p)
            if (file.canRead()) return FileProvider.getUriForFile(service, "${service.packageName}.files", file)
        } catch (_: Exception) {}
        return f.uri
    }

    /**
     * share_file: ACTION_SEND با EXTRA_STREAM و اجازه‌ی خواندن؛ اگر اپ مقصد معلوم است مستقیم به همان اپ، وگرنه انتخابگر اشتراک.
     * خروجی: (پیام نتیجه، پکیج مقصد یا null)
     */
    /** 2.32.41 §139: ACTION_SEND_MULTIPLE with every file's read grant; direct to [targetPkg] when it accepts it, else the chooser. */
    fun shareMany(list: List<Found>, targetPkg: String?, message: String): Pair<String, String?> {
        val uris = ArrayList(list.map { shareUri(it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType(FileShareMany.mime(list.map { it.mime }))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        send.clipData = ClipData.newRawUri(list[0].name, uris[0]).apply { for (u in uris.drop(1)) addItem(ClipData.Item(u)) }
        if (message.isNotBlank()) send.putExtra(Intent.EXTRA_TEXT, message)
        if (targetPkg != null) {
            val direct = Intent(send).setPackage(targetPkg)
            if (direct.resolveActivity(service.packageManager) != null) {
                for (u in uris) try { service.grantUriPermission(targetPkg, u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                return try { service.startActivity(direct); "${list.size} فایل با اشتراک‌گذاری مستقیم به اپ ${service.apps.label(targetPkg)} داده شد." to targetPkg }
                catch (e: Exception) { "خطا: اپ مقصد فایل‌ها را نپذیرفت (${e.message})." to null }
            }
        }
        val chooser = Intent.createChooser(send, "فرستادن ${list.size} فایل با…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            service.startActivity(chooser)
            (if (targetPkg != null) "اپ مقصد اشتراک چندفایلی این نوع را قبول نکرد؛ " else "") + "انتخابگر اشتراک باز شد؛ اپ مقصد را در فهرست تپ کن." to null
        } catch (e: Exception) { "خطا: انتخابگر اشتراک باز نشد (${e.message})." to null }
    }

    fun share(f: Found, targetPkg: String?, message: String): Pair<String, String?> {
        val uri = shareUri(f)
        val send = Intent(Intent.ACTION_SEND).setType(f.mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        send.clipData = ClipData.newRawUri(f.name, uri)
        if (message.isNotBlank()) send.putExtra(Intent.EXTRA_TEXT, message)
        if (targetPkg != null) {
            val direct = Intent(send).setPackage(targetPkg)
            if (direct.resolveActivity(service.packageManager) != null) {
                try { service.grantUriPermission(targetPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                return try { service.startActivity(direct); "فایل «${f.name}» با اشتراک‌گذاری مستقیم به اپ ${service.apps.label(targetPkg)} داده شد." to targetPkg }
                catch (e: Exception) { "خطا: اپ مقصد فایل را نپذیرفت (${e.message})." to null }
            }
            // 2.32.47 §146 a: an app that takes no SEND of this type may still open it to edit/view (general Android intents, no per-app code)
            for (act in EditOpen.actions(f.mime)) {
                val open = Intent(act).setDataAndType(uri, f.mime).setPackage(targetPkg)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                if (open.resolveActivity(service.packageManager) == null) continue
                try { service.grantUriPermission(targetPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                try { service.startActivity(open); return "فایل «${f.name}» با ${act.substringAfterLast('.')} در اپ ${service.apps.label(targetPkg)} باز شد." to targetPkg } catch (_: Exception) {}
            }
        }
        val chooser = Intent.createChooser(send, "فرستادن «${f.name}» با…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            service.startActivity(chooser)
            (if (targetPkg != null) "اپ مقصد اشتراک مستقیم این نوع فایل را قبول نکرد؛ " else "") + "انتخابگر اشتراک باز شد؛ اپ مقصد را در فهرست تپ کن." to null
        } catch (e: Exception) { "خطا: انتخابگر اشتراک باز نشد (${e.message})." to null }
    }
}

/** 2.32.47 §146 a (pure, test Policy23247Test): the general intents that open a media file in a named app when SEND is not taken */
object EditOpen {
    fun actions(mime: String): List<String> =
        if (mime.startsWith("video/") || mime.startsWith("image/") || mime.startsWith("audio/")) listOf(Intent.ACTION_EDIT, Intent.ACTION_VIEW) else emptyList()
}

/** 2.32.41 §139 (pure, test HandsTest): the ids of a multi-file share and the one MIME type that covers them. */
object FileShareMany {
    const val MAX = 30
    fun ids(ref: String): List<String> = ref.split(',', '،', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX)
    // the exact type when all are equal, else the family wildcard (video, image…), else the any-type wildcard
    fun mime(types: List<String>): String {
        val t = types.map { it.lowercase().ifBlank { "*/*" } }.distinct()
        if (t.size == 1) return t[0]
        val fam = t.map { it.substringBefore('/') }.distinct()
        return if (fam.size == 1 && fam[0] != "*") "${fam[0]}/*" else "*/*"
    }
}
