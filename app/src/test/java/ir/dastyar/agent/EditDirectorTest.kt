package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.46 §144: the edit director — style, length, cuts, audio, look, the one plan sentence and the few questions. */
class EditDirectorTest {
    private fun clip(id: String, s: Double, portrait: Boolean = true, audio: Boolean = true) =
        EditDirector.Clip(id, s, if (portrait) 1080 else 1920, if (portrait) 1920 else 1080, 0, audio)
    private fun beats(bpm: Double, n: Int, from: Double = 0.5) = (0 until n).map { from + it * 60.0 / bpm }
    private fun music120(sec: Double = 60.0): EditDirector.Music {
        val b = beats(120.0, (sec * 2).toInt())
        return EditDirector.Music("f9", "«song.mp3»", sec, 120.0, 3.2, b, b.filterIndexed { i, _ -> i % 4 == 0 })
    }
    private fun six() = (1..6).map { clip("f$it", 6.0) }

    @Test fun vagueRequestsAreRecognised() {
        for (t in listOf("یه ویدیوی خوب بساز", "اینا رو ادیت کن", "make a good video", "یه چیز باحال از فیلمام درست کن"))
            assertTrue(t, EditDirector.isVague(t))
        for (t in listOf("یه ادیت ریتمی بساز", "۳۰ ثانیه‌ای بساز", "روی ضرب برش بزن", "فیلتر سینمایی بزن"))
            assertFalse(t, EditDirector.isVague(t))
    }

    @Test fun wordsTheUserFixed() {
        assertEquals(EditDirector.Style.BEAT, EditDirector.styleIn("یه ادیت ریتمی و پرانرژی"))
        assertEquals(EditDirector.Style.CINEMATIC, EditDirector.styleIn("یه چیز سینمایی و آروم"))
        assertEquals(EditDirector.Style.VLOG, EditDirector.styleIn("ولاگ امروزمو ادیت کن"))
        assertNull(EditDirector.styleIn("یه ویدیو خوب بساز"))
        assertEquals(30.0, EditDirector.secondsIn("۳۰ ثانیه‌ای")!!, 1e-9)
        assertEquals(15.0, EditDirector.secondsIn("15s please")!!, 1e-9)
        assertEquals(60.0, EditDirector.secondsIn("یه دقیقه باشه")!!, 1e-9)
        assertEquals(30.0, EditDirector.secondsIn("نیم دقیقه")!!, 1e-9)
        assertNull(EditDirector.secondsIn("یه ویدیو خوب"))
        assertEquals("9:16", EditDirector.aspectFor("برای اینستا ریلز"))
        assertEquals("16:9", EditDirector.aspectFor("برای یوتیوب"))
        assertEquals("1:1", EditDirector.aspectFor("مربعی"))
        assertNull(EditDirector.aspectFor("یه ویدیو"))
    }

    @Test fun yesAcceptsTheDefault() {
        for (t in listOf("باشه", "آره", "اوکی", "باشه همین خوبه", "هرچی خودت", "ok", "بله.", ""))
            assertTrue("«$t»", EditDirector.accepts(t))
        for (t in listOf("نه", "یه آهنگ از شادمهر", "افقی بساز", "16:9"))
            assertFalse("«$t»", EditDirector.accepts(t))
        assertEquals(mapOf("music" to "باشه", "aspect" to "16:9"), EditDirector.parseAnswers("music=باشه; aspect=16:9; junk=1"))
    }

    @Test fun beatCutsAreOnBeatsAndHalfToOneAndAHalfSeconds() {
        for (bpm in listOf(90.0, 120.0, 128.0, 150.0, 174.0)) {
            val b = beats(bpm, 120)
            val strong = b.filterIndexed { i, _ -> i % 4 == 0 }
            val cuts = EditDirector.beatCuts(b, strong, b[0], 15.0)
            assertEquals(b[0], cuts.first(), 1e-9)
            assertTrue("$bpm reaches the length", cuts.last() - cuts.first() >= 15.0 - EditDirector.BEAT_MIN / 2)
            for (i in 1 until cuts.size) {
                val d = cuts[i] - cuts[i - 1]
                assertTrue("$bpm segment $d", d >= 0.5 - 1e-6 && d <= 1.5 + 1e-6)
                assertTrue("$bpm cut ${cuts[i]} is a beat", b.any { kotlin.math.abs(it - cuts[i]) < 1e-9 })
            }
        }
        // strong beats preferred: beats every 0.5 s, strong every 1 s ⇒ the strong beat nearest 1 s each time
        val b = beats(120.0, 60, 0.0)
        val cuts = EditDirector.beatCuts(b, b.filterIndexed { i, _ -> i % 2 == 0 }, 0.0, 6.0)
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0), cuts.map { Math.round(it * 100) / 100.0 })
    }

    @Test fun noBeatsMeansAnEvenGrid() {
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0), EditDirector.gridCuts(0.0, 3.0, 1.0))
        // a gap in the beats (> 1.5 s) falls back to the target step instead of stopping
        val cuts = EditDirector.beatCuts(listOf(0.0, 0.5, 5.0, 5.5, 6.0), emptyList(), 0.0, 6.0)
        assertTrue(cuts.last() >= 5.75)
        for (i in 1 until cuts.size) assertTrue(cuts[i] - cuts[i - 1] <= 1.5 + 1e-9)
    }

    @Test fun piecesComeFromTheClipsInTurnAndFit() {
        val clips = listOf(clip("a", 3.0), clip("b", 0.6), clip("c", 10.0))
        val segs = EditDirector.assign(listOf(0.0, 1.0, 2.0, 3.0, 4.0, 5.0, 6.0), clips)
        assertEquals(6, segs.size)
        assertEquals("a", segs[0].clipId)
        assertEquals("c", segs[1].clipId)  // b (0.6 s) is too short for a 1 s piece
        for (s in segs) { val c = clips.first { it.id == s.clipId }; assertTrue("${s}", s.from + s.length <= c.seconds + 1e-6) }
        // a piece never reuses the same part of a clip
        val byClip = segs.groupBy { it.clipId }
        for ((_, l) in byClip) for (i in 1 until l.size) assertTrue(l[i].from >= l[i - 1].from + l[i - 1].length)
    }

    @Test fun vagueWithMusicGivesTheBeatEditWithNoQuestion() {
        val m = EditDirector.Material(six(), autoPicked = false, music = music120(), request = "یه ویدیوی خوب بساز")
        val p = EditDirector.plan(m)
        assertEquals(EditDirector.Style.BEAT, p.style)
        assertEquals(15.0, p.seconds, 1e-9)
        assertTrue(p.muteClips)
        assertTrue(p.onBeat)
        assertEquals("9:16", p.aspect)          // every clip is portrait: decided, not asked
        assertNull("nothing uncertain ⇒ no question", p.question)
        assertTrue(p.sentence.startsWith("این کار رو می‌کنم: "))
        assertEquals("one sentence", 1, p.sentence.count { it == '.' })
        assertFalse("numbers are spoken as words", p.sentence.any { it.isDigit() })
        val t = EditDirector.text(p, announced = false)
        assertTrue(t.startsWith("SAY: "))
        assertTrue(t.contains("set_value kind=timeline") && t.contains("Split") && t.contains("until_text"))
    }

    @Test fun noMusicIsTheOneQuestionWithADefault() {
        val m = EditDirector.Material(six(), false, null, "اینا رو ادیت کن")
        val p = EditDirector.plan(m)
        assertEquals(EditDirector.Style.BEAT, p.style)
        assertEquals(EditDirector.Q.MUSIC, p.question!!.q)
        assertTrue(p.question!!.default.contains("library"))
        val t = EditDirector.text(p, announced = false)
        assertTrue(t.startsWith("ASK: ") && t.contains("music=<جواب کاربر>"))
        // «باشه» ⇒ the default, no further question, plan already said
        val p2 = EditDirector.plan(m.copy(answers = mapOf("music" to "باشه")))
        assertNull(p2.question)
        assertTrue(p2.music.contains("library"))
        assertTrue(EditDirector.text(p2, announced = true).startsWith("START: "))
        // a song name ⇒ find it, beats, plan again
        val p3 = EditDirector.plan(m.copy(answers = mapOf("music" to "یه آهنگ از شادمهر")))
        assertTrue(p3.music.contains("find_file"))
    }

    @Test fun questionsAreFewAndOnlyWhenUncertain() {
        // many auto-picked clips, no music, long clips with audio, mixed orientation: four open points, but only one at a time and ≤ 2 in all
        val clips = (1..12).map { clip("f$it", 12.0, portrait = it % 2 == 0) }
        val m = EditDirector.Material(clips, autoPicked = true, music = null, request = "یه ویدیو خوب بساز")
        assertEquals(listOf(EditDirector.Q.CLIPS, EditDirector.Q.MUSIC, EditDirector.Q.SPEECH, EditDirector.Q.ASPECT),
            EditDirector.questions(m, EditDirector.Style.BEAT).map { it.q })
        val p1 = EditDirector.plan(m)
        assertEquals(EditDirector.Q.CLIPS, p1.question!!.q)
        val p2 = EditDirector.plan(m.copy(answers = mapOf("clips" to "باشه")))
        assertEquals(EditDirector.Q.MUSIC, p2.question!!.q)
        assertTrue(p2.clipsUsed.size <= EditDirector.USE_CLIPS)
        val p3 = EditDirector.plan(m.copy(answers = mapOf("clips" to "باشه", "music" to "باشه")))
        assertNull("cap of ${EditDirector.MAX_QUESTIONS} questions", p3.question)
        assertTrue("speech default = mute", p3.muteClips)
        assertEquals("aspect default", "9:16", p3.aspect)
        // said by the user ⇒ never asked
        val said = EditDirector.Material(six(), false, music120(), "یه ادیت ریتمی ۲۰ ثانیه‌ای برای یوتیوب")
        val ps = EditDirector.plan(said)
        assertNull(ps.question)
        assertEquals("16:9", ps.aspect); assertEquals(20.0, ps.seconds, 1e-9)
        assertTrue(ps.explicit.containsAll(listOf("style", "length", "aspect", "music")))
        // short beat clips (< 8 s) ⇒ no speech question
        assertTrue(EditDirector.questions(EditDirector.Material(six(), false, music120(), "x"), EditDirector.Style.BEAT).none { it.q == EditDirector.Q.SPEECH })
    }

    @Test fun speechAnswerKeepsOrMutes() {
        val clips = listOf(clip("a", 20.0), clip("b", 15.0), clip("c", 12.0))
        val m = EditDirector.Material(clips, false, music120(), "یه ویدیو خوب بساز")
        assertEquals(EditDirector.Q.SPEECH, EditDirector.plan(m).question!!.q)
        assertTrue(EditDirector.plan(m.copy(answers = mapOf("speech" to "باشه"))).muteClips)
        assertFalse(EditDirector.plan(m.copy(answers = mapOf("speech" to "نه، صدامو نگه دار"))).muteClips)
        assertFalse(EditDirector.plan(m.copy(answers = mapOf("speech" to "قطع نکن"))).muteClips)
        // talking said up front ⇒ a vlog, speech kept, nothing asked about it
        val v = EditDirector.plan(m.copy(talking = "yes"))
        assertEquals(EditDirector.Style.VLOG, v.style)
        assertFalse(v.muteClips)
        assertTrue(v.question == null || v.question!!.q != EditDirector.Q.SPEECH)
    }

    @Test fun styleFollowsTheMaterial() {
        val slow = music120().copy(bpm = 72.0)
        assertEquals(EditDirector.Style.CINEMATIC, EditDirector.chooseStyle(EditDirector.Material(six(), false, slow, "x")))
        val noPulse = music120().copy(confidence = 1.1)
        assertEquals(EditDirector.Style.CINEMATIC, EditDirector.chooseStyle(EditDirector.Material(six(), false, noPulse, "x")))
        assertEquals(EditDirector.Style.CINEMATIC, EditDirector.chooseStyle(EditDirector.Material(listOf(clip("a", 40.0)), false, null, "x")))
        assertEquals(EditDirector.Style.BEAT, EditDirector.chooseStyle(EditDirector.Material(six(), false, null, "x")))
        // never longer than the material or the music
        val p = EditDirector.plan(EditDirector.Material(listOf(clip("a", 5.0), clip("b", 4.0)), false, music120(), "x"))
        assertTrue(p.seconds <= 9.0 * 0.9 + 1e-6)
        val p2 = EditDirector.plan(EditDirector.Material(six(), false, music120(8.0), "x"))
        assertTrue(p2.seconds <= 8.0)
        assertNotNull(p2.sentence)
    }

    @Test fun declarationAndPromptCarryTheDirector() {
        val names = (0 until Tools.declarations.length()).map { Tools.declarations.getJSONObject(it).getString("name") }
        assertTrue("edit_plan" in names)
        assertFalse("edit_plan is task-route only", "edit_plan" in Tools.QUICK_TOOLS)
        assertTrue(Tools.HANDS_RULE.contains("edit_plan") && Tools.HANDS_RULE.contains("ask_user") && Tools.HANDS_RULE.contains("op=tutorial"))
        assertNotNull(CapabilityRegistry.get("edit_plan"))
    }
}
