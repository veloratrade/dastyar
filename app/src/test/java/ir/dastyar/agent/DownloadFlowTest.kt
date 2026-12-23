package ir.dastyar.agent

import ir.dastyar.agent.DownloadPolicy.ST_FAILED
import ir.dastyar.agent.DownloadPolicy.ST_PAUSED
import ir.dastyar.agent.DownloadPolicy.ST_RUNNING
import ir.dastyar.agent.DownloadPolicy.ST_SUCCESSFUL
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.35 §122: download_file / await_download — success, failure, duplicates, refusal, unsupported sources, GoalGate evidence. */
class DownloadFlowTest {
    private class KV : MemKV { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    /** DownloadManager stand-in: each query returns the next scripted row (the last one repeats). */
    private class FakePort : DownloadPort {
        var nextId = 100L
        val enqueued = ArrayList<Pair<String, String>>()
        val script = HashMap<Long, ArrayDeque<DownloadPort.Row?>>()
        var plan: List<DownloadPort.Row?> = emptyList()
        var stored: (Long) -> DownloadPort.Stored = { DownloadPort.Stored("content://media/external/downloads/$it", 5_000_000, "audio/mpeg", "/storage/emulated/0/Download/song.mp3", false) }
        val removed = ArrayList<Long>()
        val sizes = HashMap<String, Long>()
        var refuse: Exception? = null
        override fun enqueue(url: String, name: String, mime: String?): Long {
            refuse?.let { throw it }
            enqueued.add(url to name); val id = nextId++; script[id] = ArrayDeque(plan); return id
        }
        override fun query(id: Long): DownloadPort.Row? { val q = script[id] ?: return null; return if (q.size > 1) q.removeFirst() else q.firstOrNull() }
        override fun inspect(id: Long, row: DownloadPort.Row) = stored(id).also { sizes[it.uri] = it.size }
        override fun remove(id: Long) { removed.add(id) }
        override fun readable(uri: String): Long = sizes[uri] ?: -1L
    }

    private fun row(status: Int, bytes: Long = 0, total: Long = 5_000_000, reason: Int = 0) =
        DownloadPort.Row(status, reason, bytes, total, "file:///storage/emulated/0/Download/song.mp3", null, null)

    private var now = 1_766_400_000_000L
    private fun setup(): Triple<FileRefStore, FakePort, DownloadFlow> {
        val store = FileRefStore(KV(), { now })
        val port = FakePort()
        return Triple(store, port, DownloadFlow(store, port, { now }, { now += it }))
    }

    private val url = "https://dl.example.com/music/Shadmehr%20-%20Khodahafez.mp3"
    private val V = FinishGate.VERIFIED

    private fun downloadMet(vararg tools: Pair<String, String>) =
        GoalGate.satisfied(GoalGate.Goal.DOWNLOAD, GoalGate.Evidence(tools.toList(), now - 60_000))

    @Test fun successIsVerifiedAndIsDownloadEvidence() = runBlocking {
        val (store, port, flow) = setup()
        port.plan = listOf(row(ST_RUNNING, 1_000), row(ST_RUNNING, 3_000_000), row(ST_SUCCESSFUL, 5_000_000))
        val res = flow.start(url, "", taskId = 7, refused = false)
        assertTrue(res, res.startsWith(V))
        assertEquals(listOf(url to "Shadmehr - Khodahafez.mp3"), port.enqueued)
        val r = store.latestDownload()!!
        assertEquals(FileRef.Verification.VERIFIED, r.verification)
        assertEquals("song.mp3", r.displayName)            // the name DownloadManager really stored
        assertEquals("content://media/external/downloads/100", r.uri)
        assertEquals("audio/mpeg", r.mime); assertEquals(5_000_000, r.size); assertEquals(7, r.taskId)
        assertTrue(res, res.contains("شناسه ${r.id}") && res.contains("play_file") && res.contains("فقط اگر کاربر پخش هم خواسته"))
        assertTrue(downloadMet("download_file" to res))
        // «آهنگ X رو دانلود کن»: DOWNLOAD is required and now met; opening a page alone never was
        val goals = GoalGate.of("آهنگ خداحافظ شادمهر رو دانلود کن")
        assertTrue(GoalGate.unmet(goals, GoalGate.Evidence(listOf("open_url" to "$V صفحه باز شد", "download_file" to res), now - 60_000)).isEmpty())
        assertEquals(listOf(GoalGate.Goal.DOWNLOAD), GoalGate.unmet(goals, GoalGate.Evidence(listOf("open_url" to "$V صفحه باز شد"), now - 60_000)))
    }

    @Test fun failuresAreHonestAndRemoveThePartialFile() = runBlocking {
        data class R(val name: String, val plan: List<DownloadPort.Row?>, val stored: DownloadPort.Stored?, val why: String, val removes: Boolean)
        val mp3 = "/storage/emulated/0/Download/song.mp3"
        listOf(
            R("HTTP 404", listOf(row(ST_RUNNING), row(ST_FAILED, reason = 404)), null, "404", true),
            R("no space", listOf(row(ST_FAILED, reason = 1006)), null, "جای خالی", true),
            R("a web page", listOf(row(ST_SUCCESSFUL, 30_000, 0)), DownloadPort.Stored("content://d/1", 30_000, "text/html", "/storage/emulated/0/Download/x.html", false), "HTML", true),
            R("HTML under an mp3 name", listOf(row(ST_SUCCESSFUL, 30_000, 0)), DownloadPort.Stored("content://d/2", 30_000, "application/octet-stream", mp3, false, looksHtml = true), "HTML", true),
            R("empty", listOf(row(ST_SUCCESSFUL, 0, 0)), DownloadPort.Stored("content://d/3", 0, "audio/mpeg", mp3, false), "خالی", true),
            R("incomplete", listOf(row(ST_SUCCESSFUL, 1_000, 5_000_000)), DownloadPort.Stored("content://d/4", 1_000, "audio/mpeg", mp3, false), "کامل", true),
            R("cancelled from the notification", listOf(null), null, "لغو", false),
        ).forEach { r ->
            val (store, port, flow) = setup()
            port.plan = r.plan
            r.stored?.let { s -> port.stored = { s } }
            val res = flow.start(url, "", 3, false)
            assertTrue("${r.name}: $res", res.startsWith("خطا") && res.contains(r.why) && res.contains("هرگز نگو دانلود شد"))
            assertFalse(r.name, res.contains(V))
            assertEquals(r.name, if (r.removes) listOf(100L) else emptyList<Long>(), port.removed)
            assertEquals(r.name, FileRef.Verification.FAILED, store.latestDownload()!!.verification)
            assertFalse(r.name, downloadMet("download_file" to res))
        }
    }

    @Test fun pendingMediaRowIsAwaited() = runBlocking {
        val (store, port, flow) = setup()
        port.plan = listOf(row(ST_SUCCESSFUL, 5_000_000))
        var calls = 0
        port.stored = { DownloadPort.Stored("content://media/external/downloads/$it", 5_000_000, "audio/mpeg", "/storage/emulated/0/Download/song.mp3", pending = ++calls < 3) }
        val res = flow.start(url, "", 1, false)
        assertTrue(res, res.startsWith(V)); assertEquals(3, calls)
        assertEquals(FileRef.Verification.VERIFIED, store.latestDownload()!!.verification)
    }

    @Test fun slowDownloadIsInProgressThenAwaited() = runBlocking {
        val (store, port, flow) = setup()
        port.plan = listOf(row(ST_RUNNING, 1_000_000))
        val t0 = now
        val first = flow.start(url, "", 4, false)
        assertTrue(first, first.startsWith("IN_PROGRESS") && first.contains("await_download"))
        assertTrue("bounded wait", now - t0 in DownloadPolicy.FIRST_WAIT_MS until DownloadPolicy.FIRST_WAIT_MS + 2 * DownloadPolicy.POLL_MS)
        assertFalse(downloadMet("download_file" to first))
        val id = store.latestDownload()!!.id
        assertEquals(FileRef.Verification.PENDING, store.get(id)!!.verification)
        // still running: await answers IN_PROGRESS after the asked seconds (capped at 120)
        val t1 = now
        assertTrue(flow.await(id, 500, 4).startsWith("IN_PROGRESS"))
        assertTrue(now - t1 <= DownloadPolicy.AWAIT_MAX_S * 1000L + DownloadPolicy.POLL_MS)
        // finishes
        port.script[100] = ArrayDeque(listOf(row(ST_SUCCESSFUL, 5_000_000)))
        val done = flow.await("", 60, 4)
        assertTrue(done, done.startsWith(V))
        assertTrue(downloadMet("download_file" to first, "await_download" to done))
        // waiting on a verified file answers at once, and on nothing gives an honest error
        assertTrue(flow.await(id, 60, 4).startsWith(V))
        assertEquals(DownloadPolicy.NO_DOWNLOAD_TEXT, flow.await("f999", 60, 4))
    }

    @Test fun pausedForNetworkSaysSo() = runBlocking {
        val (_, port, flow) = setup()
        port.plan = listOf(row(ST_PAUSED, 0, 0, reason = 2))
        val res = flow.start(url, "", 1, false)
        assertTrue(res, res.startsWith("IN_PROGRESS") && res.contains("منتظر اینترنت"))
    }

    @Test fun sameUrlIsNotDownloadedTwice() = runBlocking {
        val (store, port, flow) = setup()
        port.plan = listOf(row(ST_SUCCESSFUL, 5_000_000))
        val a = flow.start(url, "", 5, false)
        val b = flow.start("  HTTPS://WWW.dl.example.com/music/Shadmehr%20-%20Khodahafez.mp3#x ", "", 5, false)
        assertEquals(1, port.enqueued.size)
        assertTrue(b, b.startsWith(V) && b.contains("دوباره دانلود نشد"))
        assertEquals(1, store.all().size)
        assertTrue(downloadMet("download_file" to b))
        // the file was deleted meanwhile ⇒ downloaded again
        port.sizes.clear()
        val c = flow.start(url, "", 6, false)
        assertEquals(2, port.enqueued.size); assertTrue(c, c.startsWith(V))
        // a still-running download of the same URL is awaited, not started again
        val (_, p2, f2) = setup()
        p2.plan = listOf(row(ST_RUNNING, 10))
        assertTrue(f2.start(url, "", 9, false).startsWith("IN_PROGRESS"))
        assertTrue(f2.start(url, "", 9, false).startsWith("IN_PROGRESS"))
        assertEquals(1, p2.enqueued.size)
        assertTrue(a, a.startsWith(V))
    }

    @Test fun refusedAndUnsupportedNeverStart() = runBlocking {
        data class R(val url: String, val refused: Boolean, val prefix: String)
        listOf(
            R(url, true, "رد شد"),
            R("شادمهر خداحافظ", false, "خطا: download_file فقط لینک مستقیم"),
            R("www.example.com/a.mp3", false, "خطا: download_file فقط لینک مستقیم"),
            R("ftp://example.com/a.mp3", false, "خطا: download_file فقط لینک مستقیم"),
            R("https://www.youtube.com/watch?v=abc", false, "خطا (UNSUPPORTED_SOURCE)"),
            R("https://youtu.be/abc", false, "خطا (UNSUPPORTED_SOURCE)"),
            R("https://open.spotify.com/track/1", false, "خطا (UNSUPPORTED_SOURCE)"),
            R("https://www.google.com/search?q=shadmehr+mp3", false, "خطا: این لینک صفحه‌ی جستجوست"),
        ).forEach { r ->
            val (store, port, flow) = setup()
            port.plan = listOf(row(ST_SUCCESSFUL, 5_000_000))
            val res = flow.start(r.url, "", 1, r.refused)
            assertTrue("${r.url}: $res", res.startsWith(r.prefix))
            assertTrue(r.url, port.enqueued.isEmpty()); assertTrue(store.all().isEmpty())
            assertFalse(downloadMet("download_file" to res))
        }
        val (_, port, flow) = setup()
        port.refuse = SecurityException("denied")
        val res = flow.start(url, "", 1, false)
        assertTrue(res, res.startsWith("خطا: دانلود شروع نشد") && res.contains("SecurityException"))
    }

    @Test fun refusalTable() {
        data class R(val texts: List<String>, val refused: Boolean)
        listOf(
            R(listOf("دانلودش نکن، فقط صفحه رو باز کن."), true),
            R(listOf("آهنگ خداحافظ رو دانلود کن."), false),
            R(listOf("آهنگ خداحافظ رو دانلود کن و پخشش کن."), false),
            R(listOf("دانلودش کن ولی فعلاً پخشش نکن."), false),
            R(listOf("لازم نیست دانلودش کنی"), true),
            R(listOf("دانلودش نکن", "صفحه‌ش رو باز کن"), true),
            R(listOf("دانلودش نکن", "نه، دانلودش کن"), false),
            R(listOf("", " "), false),
            R(emptyList(), false),
        ).forEach { r -> assertEquals(r.texts.toString(), r.refused, DownloadPolicy.refused(r.texts)) }
    }

    @Test fun namesUrlsAndTypes() {
        assertEquals("Shadmehr - Khodahafez.mp3", DownloadPolicy.fileName("", url, 1))
        assertEquals("خداحافظ.mp3", DownloadPolicy.fileName("خداحافظ", url, 1))
        assertEquals("شادمهر - خداحافظ.mp3", DownloadPolicy.fileName("شادمهر - خداحافظ.mp3", url, 1))
        assertEquals("report.PDF", DownloadPolicy.fileName("", "https://cdn.x.com/files/report.PDF?token=1", 1))
        assertEquals("download-1", DownloadPolicy.fileName("", "https://cdn.x.com/dl?id=5", 1))
        val bad = DownloadPolicy.fileName("a/b:c*?<>|\"d.pdf", "https://x.com/f", 1)
        assertTrue(bad, bad.none { it in "/\\:*?\"<>|" } && bad.endsWith(".pdf"))
        assertEquals(DownloadPolicy.normUrl("https://example.com/A.mp3"), DownloadPolicy.normUrl(" HTTPS://WWW.Example.COM/A.mp3#t=1"))
        assertFalse(DownloadPolicy.normUrl("https://example.com/A.mp3") == DownloadPolicy.normUrl("https://example.com/a.mp3"))
        assertEquals(DownloadPolicy.UrlVerdict.OK, DownloadPolicy.checkUrl("https://dl.musicsite.ir/1402/Shadmehr.mp3"))
        assertEquals("audio/mpeg", DownloadPolicy.mimeFor("a.mp3", "application/octet-stream"))
        assertEquals("audio/mpeg", DownloadPolicy.mimeFor("a.mp3", null))
        assertEquals("audio/mp4", DownloadPolicy.mimeFor("a.bin", "audio/mp4; charset=binary"))
        assertEquals("application/octet-stream", DownloadPolicy.mimeFor("a.bin", ""))
        assertTrue(DownloadPolicy.htmlHead("\uFEFF  <!DOCTYPE html><html>")); assertTrue(DownloadPolicy.htmlHead("<HTML>"))
        assertFalse(DownloadPolicy.htmlHead("ID3\u0004")); assertFalse(DownloadPolicy.htmlHead(""))
        assertEquals(FileRef.Verification.VERIFIED, DownloadPolicy.verify(10, "audio/mpeg", 10, "a.mp3").verification)
        assertEquals(FileRef.Verification.VERIFIED, DownloadPolicy.verify(10, "audio/mpeg", 0, "a.mp3").verification)   // size not announced
        assertNull(IcuRegexLint.check("[\\\\/:*?\"<>|\\p{Cntrl}]")); assertNull(IcuRegexLint.check("\\s+"))
    }
}
