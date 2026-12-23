package ir.dastyar.agent

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.39 §126–§130: rules from the first phone test of 2.32.38 (table tests, Persian inputs from the phone log). */
class Policy23239Test {
    private val root = listOf(java.io.File("src/main/java/ir/dastyar/agent"), java.io.File("app/src/main/java/ir/dastyar/agent")).first { it.isDirectory }
    private fun src(name: String) = java.io.File(root, name).readText()

    // ───────── §126 own-music ducking only where speech is expected
    @Test fun duckScopeTable() {
        listOf("turn" to true, "wake" to false, "barge" to false, "barge-tts" to false, "" to false).forEach { (tag, want) ->
            assertEquals(tag, want, OwnMusicDuckScope.allowed(tag))
        }
    }

    @Test fun duckScopeWiring() {
        val e = src("EchoReference.kt")
        assertTrue(e.contains("OwnMusicDuckScope.allowed(tag)"))
        assertFalse("the wake listener no longer gets a duck controller", e.contains("tag == \"wake\" || tag == \"turn\""))
    }

    /** the phone scene: music alone, the detector fires twice — on the wake listener nothing may change the player's volume */
    @Test fun wakeListenerNeverDucksOnMusicAlone() {
        // a Controller exists only where allowed; for the wake tag none is made, so no gain change can come from it
        assertFalse(OwnMusicDuckScope.allowed("wake"))
        // the turn capture keeps the §12 behaviour (decide table unchanged)
        val o = OwnPlaybackListen.decide(OwnPlaybackListen.In(ownPlaying = true, learned = true, hits = 4, ducked = false, duckedForMs = 0))
        assertEquals(OwnPlaybackListen.Reason.VOICE, o.reason)
    }

    // ───────── §127 browser download
    private val start = 1_766_500_000_000L
    private fun cand(name: String, addedAgo: Long, size: Long = 4_000_000, pending: Boolean = false, mime: String? = "audio/mpeg") =
        BrowserDownload.Cand("content://media/external/file/${name.hashCode()}", name, mime, size, start + addedAgo, pending, "/storage/emulated/0/Download/$name")

    @Test fun browserDecideTable() {
        data class R(val why: String, val cands: List<BrowserDownload.Cand>, val state: BrowserDownload.State, val name: String? = null)
        listOf(
            R("the phone case: «Mansour - Arezoomeh.mp3» added 47 s into the task", listOf(cand("Mansour - Arezoomeh.mp3", 47_000)), BrowserDownload.State.FOUND, "Mansour - Arezoomeh.mp3"),
            R("an old file in Download is not this task's", listOf(cand("Shadmehr - Khodahafez.mp3", -3_600_000)), BrowserDownload.State.NONE),
            R("added in the task's first second (DATE_ADDED in seconds)", listOf(cand("a.mp3", -1_500)), BrowserDownload.State.FOUND, "a.mp3"),
            R("still being written by the browser", listOf(cand("Mansour - Arezoomeh.mp3.crdownload", 30_000)), BrowserDownload.State.WRITING),
            R("own pending row", listOf(cand("x.mp3", 30_000, pending = true)), BrowserDownload.State.WRITING),
            R("empty file", listOf(cand("x.mp3", 30_000, size = 0)), BrowserDownload.State.WRITING),
            R("newest complete wins", listOf(cand("old.mp3", 10_000), cand("new.mp3", 40_000), cand("tmp.part", 50_000)), BrowserDownload.State.FOUND, "new.mp3"),
            R("nothing", emptyList(), BrowserDownload.State.NONE),
        ).forEach { r ->
            val p = BrowserDownload.decide(r.cands, start)
            assertEquals(r.why, r.state, p.state)
            assertEquals(r.why, r.name, p.cand?.name)
        }
        assertEquals("unknown task start never counts a file", BrowserDownload.State.NONE, BrowserDownload.decide(listOf(cand("a.mp3", 1_000)), 0L).state)
        assertTrue(BrowserDownload.isTemp(".pending-1766-x.mp3")); assertTrue(BrowserDownload.isTemp("song.MP3.PART")); assertFalse(BrowserDownload.isTemp("song.mp3"))
    }

    private class KV : MemKV { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    /** a port with no DownloadManager download, only MediaStore rows that appear over time (the browser) */
    private class BrowserPort(var rows: () -> List<BrowserDownload.Cand>, val sizes: HashMap<String, ArrayDeque<Long>> = HashMap(), val html: Set<String> = emptySet()) : DownloadPort {
        val removed = ArrayList<Long>()
        override fun enqueue(url: String, name: String, mime: String?): Long = error("no enqueue in this test")
        override fun query(id: Long): DownloadPort.Row? = null
        override fun inspect(id: Long, row: DownloadPort.Row) = error("no inspect")
        override fun remove(id: Long) { removed.add(id) }
        override fun readable(uri: String): Long { val q = sizes[uri] ?: return -1L; return if (q.size > 1) q.removeFirst() else q.first() }
        override fun recentFiles(sinceMs: Long) = rows().filter { it.addedMs >= sinceMs }
        override fun htmlAt(uri: String) = uri in html
    }

    @Test fun awaitFindsTheBrowserDownload() = runBlocking {
        var now = start + 52_000
        val store = FileRefStore(KV(), { now })
        val c = cand("Mansour - Arezoomeh.mp3", 47_000)
        // the file appears 3 s into the wait and is still growing for one poll
        val port = BrowserPort({ if (now >= start + 55_000) listOf(c) else emptyList() }, hashMapOf(c.uri to ArrayDeque(listOf(3_000_000L, 4_000_000L, 4_000_000L))))
        val flow = DownloadFlow(store, port, { now }, { now += it })
        val res = flow.await("", 60, taskId = 9, taskStartMs = start)
        assertTrue(res, res.startsWith(FinishGate.VERIFIED) && res.contains("Mansour - Arezoomeh.mp3"))
        val r = store.latestDownload(FileRef.Verification.VERIFIED)!!
        assertEquals(c.uri, r.uri); assertEquals(4_000_000L, r.size); assertEquals("audio/mpeg", r.mime); assertEquals(9L, r.taskId); assertEquals("browser", r.sourceUrl)
        // GoalGate: «آهنگ یه آهنگی از منصور دانلود کن» is met by this await_download result, not by the opened page
        val goals = GoalGate.of("آهنگ یه آهنگی از منصور دانلود کن")
        assertEquals(setOf(GoalGate.Goal.DOWNLOAD), goals.required)
        assertTrue(GoalGate.unmet(goals, GoalGate.Evidence(listOf("open_url" to "${FinishGate.VERIFIED} صفحه باز شد", "tap" to "تپ روی [31] انجام شد.", "await_download" to res), start)).isEmpty())
        // and «خب همین آهنگی که دانلود کردی رو برام پخشش کن» can play it by id
        assertTrue(res.contains("play_file") && res.contains("file=${r.id}"))
        assertTrue("never deletes the user's file", port.removed.isEmpty())
    }

    @Test fun awaitHonestWhenNothingCame() = runBlocking {
        var now = start + 10_000
        val flow = DownloadFlow(FileRefStore(KV(), { now }), BrowserPort({ listOf(cand("old.mp3", -86_400_000)) }), { now }, { now += it })
        val res = flow.await("", 5, 1, start)
        assertEquals(BrowserDownload.NONE_TEXT, res)
        assertFalse(res.startsWith(FinishGate.VERIFIED))
        // still being written at the end of the wait ⇒ IN_PROGRESS, never a success
        val w = DownloadFlow(FileRefStore(KV(), { now }), BrowserPort({ listOf(cand("x.mp3.crdownload", 1_000)) }), { now }, { now += it }).await("", 3, 1, start)
        assertEquals(BrowserDownload.WRITING_TEXT, w)
        // no task start known ⇒ the §122 answer as before
        assertEquals(DownloadPolicy.NO_DOWNLOAD_TEXT, DownloadFlow(FileRefStore(KV(), { now }), BrowserPort({ emptyList() }), { now }, { now += it }).await("", 3, 1))
    }

    @Test fun browserPageUnderAFileNameIsNotADownload() = runBlocking {
        var now = start + 20_000
        val c = cand("Mansour - Arezoomeh.mp3", 5_000, size = 30_000, mime = "application/octet-stream")
        val port = BrowserPort({ listOf(c) }, hashMapOf(c.uri to ArrayDeque(listOf(30_000L))), html = setOf(c.uri))
        val store = FileRefStore(KV(), { now })
        val res = DownloadFlow(store, port, { now }, { now += it }).await("", 5, 1, start)
        assertTrue(res, res.startsWith("خطا") && res.contains("HTML"))
        assertNull(store.latestDownload(FileRef.Verification.VERIFIED))
        assertTrue(port.removed.isEmpty())
    }

    @Test fun goalGateLooksItselfWiring() {
        val a = src("AgentRunner.kt")
        assertTrue(a.contains("goalBrowserLook(ev)"))
        assertTrue(a.contains("service.actions.downloads.probe(taskStartedAt"))
        // the look is a small member, not inside runInner
        val inner = a.substringAfter("fun runInner(").substringBefore("\n    private ")
        assertFalse(inner.contains("goalBrowserLook"))
        assertTrue(src("ActionExecutor.kt").contains("files.taskId, taskStartedMs)"))
        assertTrue(Tools.DOWNLOAD_RULE.contains("await_download بی شناسه"))
        assertTrue(Tools.DOWNLOAD_RULE.contains("find_file (days=1)"))
    }

    // ───────── §128 the screen shows the user's own words
    @Test fun shownTextTable() {
        data class R(val why: String, val live: String?, val said: List<String>, val line: String, val want: String?)
        val live = "همین آهنگی که دانلود کردی رو برام پلیش کن."
        val stt = "خب همین آهنگی که دانلود کردی رو برام پخشش کن"
        listOf(
            R("phone 21:04:33: the corrected transcript is replaced by the live words", live, listOf(stt), stt, live),
            R("a rewrite of the same turn (assistant name removed) too", "ولورا آهنگ بذار", listOf("ولورا آهنگ بذار", "آهنگ بذار"), "آهنگ بذار", "ولورا آهنگ بذار"),
            R("shortcut answer rewritten into a full request", "علی", listOf("علی", "به علی زنگ بزن"), "به علی زنگ بزن", "علی"),
            R("no live words ⇒ the line as is", null, listOf("برام آهنگ دانلود کن."), "برام آهنگ دانلود کن.", null),
            R("blank live ⇒ the line as is", "  ", listOf("ساعت چنده؟"), "ساعت چنده؟", null),
            R("a line that is not this turn's transcript (queued / typed)", live, listOf(stt), "یه آهنگ از منصور دانلود کن", null),
            R("live and line identical ⇒ nothing to replace", "ساعت چنده؟", listOf("ساعت چنده؟"), "ساعت چنده؟", null),
        ).forEach { r -> assertEquals(r.why, r.want, ShownText.display(r.live, r.said, r.line)) }
    }

    @Test fun shownTextWiring() {
        val s = src("AgentService.kt")
        assertFalse("the executed transcript is no longer pushed to the subtitle", s.contains("// همان متنی که اجرا می‌شود روی صفحه"))
        assertTrue(s.contains("ShownText.display(liveT?.first, turnSaid, text)"))
        assertFalse(s.contains("DastyarApp.app.chat.add(\"user\", text)"))
        val c = src("ChatStore.kt")
        assertTrue(c.contains("val display: List<ChatMessage>"))
        assertTrue(src("MainActivity.kt").contains("app.chat.display"))
        // the model keeps reading the transcript
        assertTrue(src("AgentRunner.kt").contains("DastyarApp.app.chat.messages"))
    }

    // ───────── §129 the live subtitle shows only the owner's speech
    private fun m(end: Long, score: Double, seg: OwnerTrack.Seg, db: Double) = OwnerTrack.Mark(end, score, seg, 32768.0 * Math.pow(10.0, db / 20.0))

    @Test fun liveOwnerGateTable() {
        val owner = m(3000, 0.54, OwnerTrack.Seg.OWNER, -23.0)
        val otherQuiet = m(9500, 0.12, OwnerTrack.Seg.ABSENT, -35.0)
        val otherLoud = m(7500, 0.03, OwnerTrack.Seg.ABSENT, -20.0)
        val unsure = m(6500, 0.43, OwnerTrack.Seg.UNSURE, -23.0)
        val own = OwnerTrack.ownerLevel(listOf(owner))
        data class R(val why: String, val on: Boolean?, val cov: List<OwnerTrack.Mark>, val heard: Boolean, val want: LiveOwnerGate.Show)
        listOf(
            R("track state unknown (capture not begun)", null, listOf(owner), true, LiveOwnerGate.Show.HOLD),
            R("lock off / own playback: as before", false, emptyList(), false, LiveOwnerGate.Show.SHOW),
            R("not scored yet", true, emptyList(), false, LiveOwnerGate.Show.HOLD),
            R("an owner window", true, listOf(otherQuiet, owner), true, LiveOwnerGate.Show.SHOW),
            R("nobody verified yet, unsure", true, listOf(unsure), false, LiveOwnerGate.Show.HOLD),
            R("nobody verified yet, a non-owner voice (TV, another person)", true, listOf(m(1500, 0.21, OwnerTrack.Seg.ABSENT, -34.0)), false, LiveOwnerGate.Show.DROP),
            R("owner heard, the voice after is quiet and not the owner (crow, TV in the next room)", true, listOf(otherQuiet), true, LiveOwnerGate.Show.DROP),
            R("owner heard, loud window (the owner mixed with others): kept like §109", true, listOf(otherLoud), true, LiveOwnerGate.Show.SHOW),
            R("owner heard, unsure at the owner's level", true, listOf(unsure), true, LiveOwnerGate.Show.SHOW),
        ).forEach { r -> assertEquals(r.why, r.want, LiveOwnerGate.decide(r.on, r.cov, r.heard, own)) }
    }

    @Test fun liveOwnerTextDropsBackgroundWords() {
        val t0 = 1_000_000L
        val g = LiveOwnerText()
        val lag = LiveOwnerGate.LIVE_LAG_MS
        // background words heard at ~0.5 s (nobody verified), the owner's command at 3 s, a quiet other voice at 9 s
        g.feed("بچه کوچولو", t0 + 500 + lag, t0)
        g.feed("بچه کوچولو همین آهنگی که دانلود کردی رو برام پلیش کن", t0 + 3200 + lag, t0)
        g.feed("بچه کوچولو همین آهنگی که دانلود کردی رو برام پلیش کن دیگه وقت دور دور", t0 + 9000 + lag, t0)
        val marks = listOf(
            m(1500, 0.21, OwnerTrack.Seg.ABSENT, -34.0), m(2000, 0.23, OwnerTrack.Seg.ABSENT, -34.0),
            m(3000, 0.54, OwnerTrack.Seg.OWNER, -23.0), m(3500, 0.57, OwnerTrack.Seg.OWNER, -23.0), m(4000, 0.60, OwnerTrack.Seg.OWNER, -22.0),
            m(8500, 0.09, OwnerTrack.Seg.ABSENT, -31.0), m(9000, 0.11, OwnerTrack.Seg.ABSENT, -34.0), m(9500, 0.12, OwnerTrack.Seg.ABSENT, -35.0))
        assertEquals("همین آهنگی که دانلود کردی رو برام پلیش کن", g.text(true, marks, final = true))
        assertEquals(2 + 4, g.dropped)
        // while listening: words not yet scored are held, never shown
        assertEquals("", LiveOwnerText().also { it.feed("صدای تلویزیون", t0 + 400 + lag, t0) }.text(true, emptyList()))
        // lock off: everything as before
        assertEquals("ساعت چنده", LiveOwnerText().also { it.feed("ساعت چنده", t0 + 900 + lag, t0) }.text(false, emptyList()))
        // a last word that arrived after the capture ended belongs to the last window (finalization lag)
        val late = LiveOwnerText().apply { feed("پخشش", t0 + 1600 + lag, t0); feed("پخشش کن", t0 + 6000 + lag, t0) }
        assertEquals("پخشش کن", late.text(true, listOf(m(2000, 0.6, OwnerTrack.Seg.OWNER, -22.0)), final = true))
        assertEquals("پخشش", late.text(true, listOf(m(2000, 0.6, OwnerTrack.Seg.OWNER, -22.0)), final = false))
    }

    @Test fun liveOwnerWiring() {
        val s = src("AgentService.kt")
        assertTrue(s.contains("OwnerGatedSession(raw)"))
        assertTrue(s.contains("OwnerTrackFeed.reset()"))
        val a = src("AudioCapture.kt")
        assertTrue(a.contains("OwnerTrackFeed.begin(track != null"))
        assertTrue(a.contains("OwnerTrackFeed.publish(marks.toList())"))
        assertEquals("abc", LiveOwnerShown.line("abc"))
        assertEquals(64, LiveOwnerShown.line("ا".repeat(100)).length)
    }

    // ───────── §130 5xx backoff
    @Test fun serverBusyBackoffTable() {
        listOf(0 to 5L, 1 to 5L, 2 to 15L, 3 to 45L, 7 to 45L).forEach { (n, min) -> assertEquals("hit $n", min * 60_000L, ServerBusyBackoff.cooldownMs(n)) }
        // a resting model is still tried last, never dropped
        assertEquals(listOf("gemini-3.1-flash-lite", "gemini-4-helium"), ModelQuota.usable(listOf("gemini-4-helium", "gemini-3.1-flash-lite"), emptySet(), setOf("gemini-4-helium")))
        // the count is per model and per PT day (same memo format as the 429 count)
        val (j1, n1) = ModelQuota.noteQuotaHit(null, "gemini-4-helium", "2026-12-23")
        val (j2, n2) = ModelQuota.noteQuotaHit(j1, "gemini-4-helium", "2026-12-23")
        val (_, n3) = ModelQuota.noteQuotaHit(j2, "gemini-4-helium", "2026-12-24")
        assertEquals(listOf(1, 2, 1), listOf(n1, n2, n3))
        assertTrue(src("GeminiClient.kt").contains("ServerBusyBackoff.cooldownMs(n)"))
    }
}
