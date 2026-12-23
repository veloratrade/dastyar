package ir.dastyar.agent

import ir.dastyar.agent.FileRef.Source
import ir.dastyar.agent.FileRef.Verification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.34 §121: persistent FileRef — ids, persistence across a restart, lookup, duplicates, eviction, memory line. */
class FileRefTest {
    private class KV : MemKV { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    private var now = 1_766_400_000_000L
    private val clock = { now }

    @Test fun idsSurviveARestartAndAreNeverReused() {
        val kv = KV()
        val a = FileRefStore(kv, clock)
        val f1 = a.add("song.mp3", "content://media/external/file/11", "audio/mpeg", 4_200_000, Source.FOUND, 7, Verification.UNVERIFIED)
        val f2 = a.add("doc.pdf", "content://media/external/file/12", "application/pdf", 90_000, Source.FOUND, 7, Verification.UNVERIFIED)
        assertEquals("f1", f1.id); assertEquals("f2", f2.id)
        // the service restarts: same ids, same fields
        val b = FileRefStore(kv, clock)
        assertEquals(f1, b.get("f1")); assertEquals(f2, b.get("f2"))
        // a new file after the restart gets a new id (the old «seq = 0 per process» would have said f1 again)
        assertEquals("f3", b.add("x.jpg", "content://media/external/file/13", "image/jpeg", 1, Source.FOUND, 8, Verification.UNVERIFIED).id)
        // clearing forgets the records but never the counter
        b.clear(); assertNull(b.get("f1"))
        assertEquals("f4", b.add("y.jpg", "content://media/external/file/14", "image/jpeg", 1, Source.PICKED, 9, Verification.UNVERIFIED).id)
    }

    @Test fun sameUriOrPathIsOneRecord() {
        val s = FileRefStore(KV(), clock)
        val a = s.add("a.mp3", "content://x/1", "audio/mpeg", 10, Source.FOUND, 1, Verification.UNVERIFIED, path = "/sdcard/Download/a.mp3")
        val b = s.add("a.mp3", "content://x/1", "audio/mpeg", 12, Source.FOUND, 2, Verification.UNVERIFIED)
        val c = s.add("a.mp3", "file:///sdcard/Download/a.mp3", "audio/mpeg", 12, Source.FOUND, 2, Verification.UNVERIFIED, path = "/sdcard/Download/a.mp3")
        assertEquals(a.id, b.id); assertEquals(a.id, c.id); assertEquals(1, s.all().size)
        assertEquals(12, s.get(a.id)!!.size)
    }

    @Test fun aListingNeverDowngradesAVerifiedDownload() {
        val s = FileRefStore(KV(), clock)
        val d = s.add("خداحافظ.mp3", "content://media/external/downloads/5", "audio/mpeg", 5_000_000, Source.DOWNLOAD, 3, Verification.VERIFIED,
            sourceUrl = "https://example.com/a.mp3", downloadId = 42)
        val again = s.add("خداحافظ.mp3", "content://media/external/downloads/5", "audio/mpeg", 5_000_000, Source.FOUND, 4, Verification.UNVERIFIED)
        assertEquals(d, again)
        assertEquals(Verification.VERIFIED, s.get(d.id)!!.verification)
    }

    @Test fun lookupByIdUriAndName() {
        val s = FileRefStore(KV(), clock)
        val r = s.add("آهنگ.mp3", "content://media/external/downloads/9", "audio/mpeg", 100, Source.DOWNLOAD, 1, Verification.VERIFIED)
        listOf(r.id, " ${r.id} ", "content://media/external/downloads/9", "آهنگ.mp3", "«آهنگ.mp3»").forEach { assertEquals(it, r.id, s.get(it)?.id) }
        assertNull(s.get("")); assertNull(s.get("f99")); assertNull(s.get("آهنگ دیگر.mp3"))
    }

    @Test fun duplicateDownloadTable() {
        val url = "https://example.com/music/song.mp3"
        data class R(val name: String, val verification: Verification, val refTask: Long, val ageMs: Long, val askTask: Long, val reused: Boolean)
        listOf(
            R("verified, same task", Verification.VERIFIED, 5, 10 * 60_000L, 5, true),
            R("verified, other task, 2 h ago", Verification.VERIFIED, 4, 2 * 3_600_000L, 5, true),
            R("verified, other task, 2 days ago", Verification.VERIFIED, 4, 2 * 86_400_000L, 5, false),
            R("verified, same task, 2 days ago", Verification.VERIFIED, 5, 2 * 86_400_000L, 5, true),
            R("pending, 5 min", Verification.PENDING, 4, 5 * 60_000L, 5, true),
            R("pending, 2 h (stale)", Verification.PENDING, 4, 2 * 3_600_000L, 5, false),
            R("failed is retried", Verification.FAILED, 5, 60_000L, 5, false),
        ).forEach { r ->
            val s = FileRefStore(KV(), clock)
            s.add("song.mp3", "content://d/1", "audio/mpeg", 1, Source.DOWNLOAD, r.refTask, r.verification, sourceUrl = url, createdAt = now - r.ageMs)
            assertEquals(r.name, r.reused, s.reusableDownload(url, r.askTask, now) != null)
            assertNull(r.name, s.reusableDownload("https://example.com/other.mp3", r.askTask, now))
        }
        // a FOUND file is never a reusable download
        val s = FileRefStore(KV(), clock)
        s.add("song.mp3", "content://m/1", "audio/mpeg", 1, Source.FOUND, 5, Verification.UNVERIFIED, sourceUrl = url)
        assertNull(s.reusableDownload(url, 5, now))
    }

    @Test fun evictionKeepsDownloads() {
        val s = FileRefStore(KV(), clock, max = 5)
        val d = s.add("d.mp3", "content://d/1", "audio/mpeg", 1, Source.DOWNLOAD, 1, Verification.VERIFIED)
        for (i in 1..10) s.add("x$i.pdf", "content://m/$i", "application/pdf", 1, Source.FOUND, 1, Verification.UNVERIFIED)
        assertEquals(5, s.all().size)
        assertNotNull(s.get(d.id))
        assertNotNull(s.get("x10.pdf")); assertNull(s.get("x1.pdf"))
    }

    @Test fun updateAndMemoryLine() {
        val s = FileRefStore(KV(), clock)
        assertEquals("", s.block(now))
        val p = s.add("song.mp3", "", "audio/mpeg", 0, Source.DOWNLOAD, 1, Verification.PENDING, sourceUrl = "https://e.com/s.mp3", downloadId = 3)
        assertEquals("", s.block(now))   // pending is not offered as a file
        s.update(p.id) { it.copy(uri = "content://media/external/downloads/3", size = 3_000_000, verification = Verification.VERIFIED) }
        val line = s.block(now)
        assertTrue(line, line.contains("«song.mp3»") && line.contains(p.id))
        now += 4 * 86_400_000L
        assertEquals("", s.block(now))
        assertNull(s.update("f404") { it })
    }

    @Test fun damagedStoreStartsEmpty() {
        val kv = KV(); kv.m[FileRefStore.K_FILES] = "{not json"
        val s = FileRefStore(kv, clock)
        assertTrue(s.all().isEmpty())
        assertEquals("f1", s.add("a", "content://a", "text/plain", 1, Source.FOUND, 1, Verification.UNVERIFIED).id)
        // a counter lower than the stored ids is repaired (never reuse an id)
        kv.m[FileRefStore.K_FILES] = """{"seq":1,"items":[{"id":"f7","u":"content://b","n":"b","m":"text/plain","s":1,"src":"found","t":1,"task":1,"v":"UNVERIFIED"}]}"""
        assertEquals("f8", FileRefStore(kv, clock).add("c", "content://c", "text/plain", 1, Source.FOUND, 1, Verification.UNVERIFIED).id)
    }

    @Test fun memoryStoreKeepsFilesAndClearsThemWithTheConversation() {
        val kv = KV()
        val m = MemoryStore(kv, clock)
        val r = m.files.add("آهنگ.mp3", "content://media/external/downloads/2", "audio/mpeg", 10, Source.DOWNLOAD, 1, Verification.VERIFIED)
        assertEquals(r, MemoryStore(kv, clock).files.get(r.id))
        assertTrue(MemoryStore(kv, clock).systemBlock().contains("آخرین فایل دانلودشده"))
        // share_file remembers the file's name, not its id
        m.beginTurn("اینو برای علی بفرست")
        m.onTool("share_file", org.json.JSONObject().put("file", r.id).put("app", "تلگرام"), "فایل «آهنگ.mp3» با اشتراک‌گذاری مستقیم به اپ تلگرام داده شد.")
        assertEquals("آهنگ.mp3", m.context.lastFile?.value)
        m.clearConversation()
        assertNull(MemoryStore(kv, clock).files.get(r.id))
        assertFalse(FileRef.fromJson(null) != null)
    }
}
