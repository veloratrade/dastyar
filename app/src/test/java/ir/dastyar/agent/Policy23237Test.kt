package ir.dastyar.agent

import ir.dastyar.agent.FileRef.Source
import ir.dastyar.agent.FileRef.Verification
import ir.dastyar.agent.GoalGate.Goal.DOWNLOAD
import ir.dastyar.agent.GoalGate.Goal.PLAY
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.37 §123: play_file — one exact FileRef by its URI, verified playback as GoalGate PLAY evidence, the user's «پخشش نکن» respected. */
class Policy23237Test {
    private class KV : MemKV { val m = HashMap<String, String>(); override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value } }

    private val V = FinishGate.VERIFIED
    private val t0 = 1_766_400_000_000L

    private fun ref(id: String = "f7", name: String = "خداحافظ.mp3", mime: String = "audio/mpeg", v: Verification = Verification.VERIFIED,
                    uri: String = "content://downloads/all_downloads/41", src: Source = Source.DOWNLOAD) =
        FileRef(id, uri, name, mime, 4_200_000, src, t0, 3, v, sourceUrl = "https://example.org/a.mp3", downloadId = 41)

    /** The three Persian requests of the continuation prompt: goals, and whether play_file agrees with the user's words (ActionAgreement §8). */
    @Test fun requestTable() {
        data class R(val text: String, val required: Set<GoalGate.Goal>, val negated: Set<GoalGate.Goal>, val playFileAgrees: Boolean)
        listOf(
            R("آهنگ خداحافظ رو دانلود کن", setOf(DOWNLOAD), emptySet(), false),          // download only: never played
            R("دانلود کن و پخشش کن", setOf(DOWNLOAD, PLAY), emptySet(), true),            // both: download, then play that file
            R("دانلودش کن ولی پخشش نکن", setOf(DOWNLOAD), setOf(PLAY), false),           // play refused by the user
            R("آهنگ خداحافظ رو دانلود کن و پخشش کن", setOf(DOWNLOAD, PLAY), emptySet(), true),
            R("دانلودش کن ولی فعلاً پخشش نکن", setOf(DOWNLOAD), setOf(PLAY), false),
            R("پخشش کن", setOf(PLAY), emptySet(), true),                                   // a later turn: the newest download
        ).forEach { r ->
            val g = GoalGate.of(r.text)
            assertEquals("required: ${r.text}", r.required, g.required)
            assertEquals("negated: ${r.text}", r.negated, g.negated)
            val agree = ActionAgreement.decide(r.text, null, "play_file", JSONObject().put("file", "f7"))
            assertEquals("play_file agrees: ${r.text} → $agree", r.playFileAgrees, agree == ActionAgreement.Verdict.Agree)
        }
        // the refusal is the user's negation, not a missing word
        val neg = ActionAgreement.decide("دانلودش کن ولی پخشش نکن", null, "play_file", JSONObject()) as ActionAgreement.Verdict.Mismatch
        assertEquals("negated in the transcript", neg.why)
    }

    /** One decision point: which record, and can it be handed to the player? */
    @Test fun checkTable() {
        data class R(val ref: FileRef?, val arg: String, val want: FilePlay.Verdict)
        listOf(
            R(null, "", FilePlay.Verdict.NO_DOWNLOAD),
            R(null, "f9", FilePlay.Verdict.UNKNOWN_ID),
            R(ref(), "f7", FilePlay.Verdict.OK),
            R(ref(), "", FilePlay.Verdict.OK),
            R(ref(v = Verification.PENDING, uri = ""), "f7", FilePlay.Verdict.PENDING),
            R(ref(v = Verification.FAILED), "f7", FilePlay.Verdict.FAILED),
            R(ref(v = Verification.BLOCKED), "f7", FilePlay.Verdict.FAILED),
            R(ref(uri = ""), "f7", FilePlay.Verdict.NO_URI),
            R(ref(name = "clip.mp4", mime = "video/mp4"), "f7", FilePlay.Verdict.NOT_AUDIO),
            R(ref(name = "photo.jpg", mime = "image/jpeg"), "f7", FilePlay.Verdict.NOT_AUDIO),
            R(ref(name = "doc.pdf", mime = "application/pdf"), "f7", FilePlay.Verdict.NOT_AUDIO),
            R(ref(name = "a.mp3", mime = "application/octet-stream"), "f7", FilePlay.Verdict.OK),   // generic type: by extension
            R(ref(name = "a.bin", mime = "application/octet-stream"), "f7", FilePlay.Verdict.NOT_AUDIO),
            R(ref(name = "a.ogg", mime = "application/ogg"), "f7", FilePlay.Verdict.OK),
            R(ref(name = "rec.m4a", mime = "audio/mp4", v = Verification.UNVERIFIED, src = Source.FOUND), "f2", FilePlay.Verdict.OK), // find_file row
        ).forEach { r -> assertEquals("${r.ref?.displayName} ${r.ref?.mime} ${r.ref?.verification} «${r.arg}»", r.want, FilePlay.check(r.ref, r.arg)) }
    }

    /** Ids and «the newest download» resolve from the persistent store (§121), also after a restart. */
    @Test fun resolveFromThePersistentStore() {
        val kv = KV(); var now = t0
        val s = FileRefStore(kv, { now })
        val song = s.add("خداحافظ.mp3", "content://downloads/all_downloads/41", "audio/mpeg", 4_200_000, Source.DOWNLOAD, 3, Verification.VERIFIED,
            sourceUrl = "https://example.org/a.mp3", downloadId = 41)
        now += 60_000
        s.add("next.mp3", "", "audio/mpeg", 0, Source.DOWNLOAD, 4, Verification.PENDING, sourceUrl = "https://example.org/b.mp3", downloadId = 42)
        val restarted = FileRefStore(kv, { now })
        fun res(arg: String) = FilePlay.resolve(arg, { restarted.get(it) }, { restarted.latestDownload(Verification.VERIFIED) })
        assertEquals(song.id, res("")?.id)                         // empty = newest VERIFIED download, not the pending one
        assertEquals(song.id, res(song.id)?.id)
        assertEquals(song.id, res(" ${song.id} ")?.id)
        assertNull(res("f99"))
        assertEquals(FilePlay.Verdict.PENDING, FilePlay.check(res("f2"), "f2"))
        assertEquals(FilePlay.Verdict.OK, FilePlay.check(res(""), ""))
    }

    /** Only a started player is success; every refusal and a player that did not start are failures (ToolOutcome, GoalGate). */
    @Test fun honestTexts() {
        val r = ref()
        val ok = FilePlay.okText(r)
        assertTrue(ok, ok.startsWith(V)); assertTrue(ToolOutcome.success(ok)); assertTrue(ok.contains("f7"))
        for (v in FilePlay.Verdict.values().filter { it != FilePlay.Verdict.OK }) {
            val t = FilePlay.refusal(v, if (v == FilePlay.Verdict.NO_DOWNLOAD || v == FilePlay.Verdict.UNKNOWN_ID) null else r, "f9")
            assertFalse("$v: $t", t.startsWith(V))
            assertEquals("$v: $t", ToolOutcome.Kind.FAILED, ToolOutcome.of(t).kind)
        }
        assertEquals(ToolOutcome.Kind.FAILED, ToolOutcome.of(FilePlay.notStartedText(r)).kind)
        assertEquals("", FilePlay.refusal(FilePlay.Verdict.OK, r, "f7"))
    }

    /** GoalGate §118: a verified download is not playback; only a started play_file (or play_media) is. */
    @Test fun goalEvidenceTable() {
        val dl = "download_file" to DownloadPolicy.okText(ref(), reused = false)
        val played = "play_file" to FilePlay.okText(ref())
        val notStarted = "play_file" to FilePlay.notStartedText(ref())
        val refused = "play_file" to FilePlay.refusal(FilePlay.Verdict.PENDING, ref(v = Verification.PENDING), "f7")
        val both = GoalGate.of("دانلود کن و پخشش کن")
        val onlyDl = GoalGate.of("دانلودش کن ولی پخشش نکن")
        data class R(val goals: GoalGate.Goals, val tools: List<Pair<String, String>>, val unmet: List<GoalGate.Goal>)
        listOf(
            R(both, listOf(dl, played), emptyList()),
            R(both, listOf(dl), listOf(PLAY)),
            R(both, listOf(dl, notStarted), listOf(PLAY)),
            R(both, listOf(dl, refused), listOf(PLAY)),
            R(both, listOf(played), listOf(DOWNLOAD)),
            R(onlyDl, listOf(dl), emptyList()),
        ).forEach { r -> assertEquals("${r.tools.map { it.first }}", r.unmet, GoalGate.unmet(r.goals, GoalGate.Evidence(r.tools, t0))) }
        // first miss holds the finish, second ends honestly — never a success claim
        val ev = GoalGate.Evidence(listOf(dl, notStarted), t0)
        assertEquals(FinishGate.Verdict.RETRY, GoalGate.decide(both, ev, claimedSuccess = true, rejectedBefore = 0).verdict)
        assertEquals(FinishGate.Verdict.DOWNGRADE, GoalGate.decide(both, ev, claimedSuccess = true, rejectedBefore = 1).verdict)
        assertTrue(GoalGate.feedback(both, listOf(PLAY)).contains("play_file"))
    }

    /** The tool is declared, registered honestly, handled, and the download recipe uses it only when playback was asked. */
    @Test fun wiring() {
        var decl: JSONObject? = null
        for (i in 0 until Tools.declarations.length()) Tools.declarations.getJSONObject(i).let { if (it.getString("name") == "play_file") decl = it }
        assertTrue("play_file declared", decl != null)
        val c = CapabilityRegistry.get("play_file")!!
        assertEquals(CapabilityRegistry.Status.IMPLEMENTED, c.status)
        assertEquals(CapabilityRegistry.Verify.AUDIO_PLAYING, c.verify)
        assertEquals(setOf("file"), c.inputs)
        val r = Tools.DOWNLOAD_RULE
        assertTrue(r, r.contains("play_file"))
        assertTrue(r, r.contains("فقط اگر کاربر پخش هم خواسته"))
        assertTrue(r, r.contains("اگر فقط دانلود خواسته (یا گفته پخش نکن) پخش نکن"))
    }
}
