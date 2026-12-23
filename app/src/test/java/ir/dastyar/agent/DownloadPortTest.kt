package ir.dastyar.agent

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDownloadManager
import java.io.File

/**
 * 2.32.35 §122: AndroidDownloadPort against Robolectric's ShadowDownloadManager — the request goes to the public Download folder with a
 * visible completion notification, rows are read with the platform column names, and a finished file is checked on disk (size, type,
 * HTML sniff). The whole download_file flow runs through the real port.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
@Config(sdk = [34], application = android.app.Application::class)
class DownloadPortTest {
    private class KV : MemKV { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val dm: DownloadManager get() = ctx.getSystemService(DownloadManager::class.java)
    private fun req(id: Long): ShadowDownloadManager.ShadowRequest = Shadow.extract(Shadows.shadowOf(dm).getRequest(id))

    @Test fun requestGoesToPublicDownloadsAndRowsAreRead() {
        val port = AndroidDownloadPort(ctx)
        val id = port.enqueue("https://dl.example.com/music/a.mp3", "شادمهر - خداحافظ.mp3", "audio/mpeg")
        val r = req(id)
        assertEquals("شادمهر - خداحافظ.mp3", r.title.toString())
        assertEquals("audio/mpeg", r.mimeType.toString())
        assertEquals(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED, r.notificationVisibility)
        val dest = r.destination
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        assertEquals(File(downloads, "شادمهر - خداحافظ.mp3").absolutePath, File(dest.path!!).absolutePath)
        assertEquals("https://dl.example.com/music/a.mp3", r.uri.toString())

        r.status = DownloadManager.STATUS_RUNNING; r.totalSize = 4096; r.bytesSoFar = 1024
        val running = port.query(id)!!
        assertEquals(DownloadPolicy.ST_RUNNING, running.status)
        assertEquals(1024, running.bytes); assertEquals(4096, running.total)
        assertEquals(dest.toString(), running.localUri)

        File(dest.path!!).apply { parentFile?.mkdirs(); writeBytes(ByteArray(4096) { 7 }) }
        r.status = DownloadManager.STATUS_SUCCESSFUL; r.bytesSoFar = 4096
        val done = port.query(id)!!
        assertEquals(DownloadPolicy.Phase.SUCCESS, DownloadPolicy.phase(done.status))
        val st = port.inspect(id, done)
        assertEquals(4096, st.size)
        assertEquals(dest.path, st.path)
        assertFalse(st.pending); assertFalse(st.looksHtml)
        assertEquals(4096, port.readable(st.uri))
        assertEquals(-1, port.readable(Uri.fromFile(File(downloads, "nothing.mp3")).toString()))
        assertEquals(null, port.query(9_999))
    }

    @Test fun htmlUnderAFileNameIsSniffed() {
        val port = AndroidDownloadPort(ctx)
        val id = port.enqueue("https://example.com/get.php?id=1", "song.mp3", "audio/mpeg")
        val r = req(id)
        File(r.destination.path!!).apply { parentFile?.mkdirs(); writeText("<!DOCTYPE html><html><body>login</body></html>") }
        r.status = DownloadManager.STATUS_SUCCESSFUL
        val st = port.inspect(id, port.query(id)!!)
        assertTrue(st.looksHtml)
        assertEquals(FileRef.Verification.FAILED, DownloadPolicy.verify(st.size, DownloadPolicy.mimeFor("song.mp3", st.mime), 0, "song.mp3", st.looksHtml).verification)
    }

    @Test fun downloadFileThroughTheRealPort() = runBlocking {
        val store = FileRefStore(KV())
        val port = AndroidDownloadPort(ctx)
        // the «network»: the first poll finishes the download and writes the file where DownloadManager would
        val flow = DownloadFlow(store, port, pause = {
            val id = Shadows.shadowOf(dm).requestCount - 1L
            val r = req(id)
            if (r.status != DownloadManager.STATUS_SUCCESSFUL) {
                File(r.destination.path!!).apply { parentFile?.mkdirs(); writeBytes(ByteArray(2048) { 1 }) }
                r.totalSize = 2048; r.bytesSoFar = 2048; r.status = DownloadManager.STATUS_SUCCESSFUL
            }
        })
        val res = flow.start("https://dl.example.com/music/Khodahafez.mp3", "", taskId = 11, refused = false)
        assertTrue(res, res.startsWith(FinishGate.VERIFIED))
        val ref = store.latestDownload()!!
        assertEquals(FileRef.Verification.VERIFIED, ref.verification)
        assertEquals("Khodahafez.mp3", ref.displayName)
        assertEquals("audio/mpeg", ref.mime)
        assertEquals(2048, ref.size)
        assertTrue(GoalGate.satisfied(GoalGate.Goal.DOWNLOAD, GoalGate.Evidence(listOf("download_file" to res), 0)))
        // the same URL again: no second request
        val again = flow.start("https://dl.example.com/music/Khodahafez.mp3", "", taskId = 11, refused = false)
        assertTrue(again, again.startsWith(FinishGate.VERIFIED))
        assertEquals(1, Shadows.shadowOf(dm).requestCount)
    }
}
