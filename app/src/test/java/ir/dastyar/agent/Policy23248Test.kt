package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.48 §147 — making a video goes through edit_plan + the EDIT goal; a «made it» claim needs a verified new video. */
class Policy23248Test {

    // ── §147 a: make requests (owner 2026-12-26 14:28: «یک ویدیو تبلیغاتی بساز»)
    @Test fun makeRequests() {
        for (t in listOf("یک ویدیو تبلیغاتی بساز", "یه ویدیوی تبلیغاتی برای کافه‌م بساز", "یه تیزر درست کن", "make a promo video",
                "یه کلیپ کوتاه از عکسام بساز", "یه ریلز بساز", "create an ad for my shop", "یه ویدیو بساز از کلیپام", "یه چیز باحال از فیلمام درست کن"))
            assertTrue(t, MakeVideo.isMakeRequest(t))
        for (t in listOf("یه پوشه برای ویدیوها بساز", "یه متن تبلیغاتی بساز", "چطوری ویدیو بسازم؟", "آهنگ بذار", "یه پلی‌لیست بساز",
                "ویدیو رو برای مامان بفرست", "یه یادآور بساز", "یه عکس تبلیغاتی بساز", "یه آلارم بساز", "میتونی ویدیو بسازی؟", ""))
            assertFalse(t, MakeVideo.isMakeRequest(t))
        // 2.32.47 missed it: the verb was not right after the noun
        assertTrue(EditCheck.isEditRequest("یک ویدیو تبلیغاتی بساز"))
    }

    @Test fun makeGetsEditGoalAndTaskRoute() {
        val g = GoalGate.of("یک ویدیو تبلیغاتی بساز")
        assertTrue(GoalGate.Goal.EDIT in g.required)
        assertFalse(GoalGate.Goal.SAVE in g.required)
        assertFalse(GoalGate.Goal.PLAY in g.required)
        assertTrue(GoalGate.Goal.EDIT in GoalGate.of("یه تیزر بساز و ذخیره کن").required)
        assertEquals(RequestRoute.Mode.TASK, RequestRoute.classify("یک ویدیو تبلیغاتی بساز"))
        assertEquals(RequestRoute.Mode.TASK, RequestRoute.classify("یه ریلز بساز"))
        assertEquals(RequestRoute.Mode.QUICK, RequestRoute.classify("آهنگ بذار"))
    }

    // ── phone 2026-12-26: a saved video + «ساختم» is not a made video
    @Test fun savedVideoIsNotMade() {
        val req = "یک ویدیو تبلیغاتی بساز"
        val g = GoalGate.of(req)
        val saved = listOf("camera" to "${FinishGate.VERIFIED} ویدیو ضبط و ذخیره شد", "tap" to "تپ انجام شد")
        assertEquals(FinishGate.Verdict.RETRY, GoalGate.decide(g, GoalGate.Evidence(saved, 0L), true, 0).verdict)
        val noPlan = saved + (GoalGate.EDIT_TOOL to "${EditCheck.Out.UNKNOWN.name}: no edit_plan in this task (sources unknown)")
        val d = GoalGate.decide(g, GoalGate.Evidence(noPlan, 0L), true, 1)
        assertEquals(FinishGate.Verdict.DOWNGRADE, d.verdict)
        val h = GoalGate.honest(d.unmet, g, GoalGate.Evidence(noPlan, 0L), request = req)
        assertTrue(h, h.startsWith("ویدیو رو نساختم"))
        assertTrue(h, h.contains("فقط یه ویدیو ذخیره شد"))
        assertTrue(h, h.contains("تبلیغاتی"))
        assertTrue(h, h.endsWith("؟"))
        assertFalse(h, MakeVideo.claimsMadeVideo(h, req))
        // the same video again
        val same = saved + (GoalGate.EDIT_TOOL to EditCheck.evidence(EditCheck.Out.SAME_AS_SOURCE, "same bytes"))
        assertTrue(GoalGate.honest(listOf(GoalGate.Goal.EDIT), g, GoalGate.Evidence(same, 0L), request = req).contains("همون ویدیوی قبلی"))
        // a real new edited video ⇒ accepted
        val ok = saved + (GoalGate.EDIT_TOOL to EditCheck.evidence(EditCheck.Out.EDITED, "15000 ms"))
        assertEquals(FinishGate.Verdict.ACCEPT, GoalGate.decide(g, GoalGate.Evidence(ok, 0L), true, 0).verdict)
        // an edit request keeps the 2.32.47 honest line
        val eg = GoalGate.of("ویدیومو ادیت کن")
        assertEquals(EditCheck.NOT_EDITED_HONEST, GoalGate.honest(listOf(GoalGate.Goal.EDIT), eg, GoalGate.Evidence(same, 0L), request = "ویدیومو ادیت کن"))
    }

    // ── §147 c: success-claim guard
    @Test fun claimGuard() {
        assertTrue(MakeVideo.claimsMadeVideo("ویدیو رو ساختم!"))
        assertTrue(MakeVideo.claimsMadeVideo("کلیپ تبلیغاتی ساخته شد."))
        assertTrue(MakeVideo.claimsMadeVideo("ساختم", "یک ویدیو تبلیغاتی بساز"))
        assertTrue(MakeVideo.claimsMadeVideo("آماده شد", "یه تیزر بساز"))
        assertFalse(MakeVideo.claimsMadeVideo("ساختم"))
        assertFalse(MakeVideo.claimsMadeVideo("یادآور ساختم"))
        assertFalse(MakeVideo.claimsMadeVideo("ویدیو دانلود شد و آماده است", "این ویدیو رو دانلود کن"))
        assertFalse(MakeVideo.claimsMadeVideo("ویدیو رو نساختم؛ فقط همون ویدیو ذخیره شد"))
        // a download task whose reply claims «ویدیو رو ساختم» must show the edit too
        val dl = GoalGate.of("این ویدیو رو دانلود کن")
        val withClaim = GoalGate.withClaim(dl, "ویدیو رو ساختم", "این ویدیو رو دانلود کن")
        assertTrue(GoalGate.Goal.EDIT in withClaim.required)
        assertTrue(GoalGate.Goal.DOWNLOAD in withClaim.required)
        val ev = GoalGate.Evidence(listOf("download_file" to "${FinishGate.VERIFIED} فایل f1 دانلود شد"), 0L)
        assertEquals(FinishGate.Verdict.RETRY, GoalGate.decide(withClaim, ev, true, 0).verdict)
        // no claim ⇒ unchanged
        val plain = GoalGate.withClaim(dl, "دانلود شد", "این ویدیو رو دانلود کن")
        assertEquals(dl, plain)
        // a refused edit stays refused
        val neg = GoalGate.Goals(emptySet(), setOf(GoalGate.Goal.EDIT))
        assertEquals(neg, GoalGate.withClaim(neg, "ویدیو رو ساختم"))
    }

    // ── §147 b: the promo plan
    private fun clips() = (1..5).map { EditDirector.Clip("f$it", 6.0, 1080, 1920) }

    @Test fun promoStyleAndOneQuestion() {
        assertEquals(EditDirector.Style.PROMO, EditDirector.styleIn("یک ویدیو تبلیغاتی بساز"))
        assertEquals(EditDirector.Style.PROMO, EditDirector.styleIn("make a promo video"))
        assertNull(EditDirector.styleIn("یه ویدیو خوب بساز"))
        val p = EditDirector.plan(EditDirector.Material(clips(), true, null, "یک ویدیو تبلیغاتی بساز"))
        assertEquals(EditDirector.Style.PROMO, p.style)
        assertEquals(15.0, p.seconds, 0.01)
        // the brand/product is the one uncertain point; music is decided by the director (no music question)
        assertEquals(EditDirector.Q.TEXT, p.question?.q)
        assertTrue(p.question!!.text.contains("«باشه»"))
        assertEquals(3, p.overlays.size)
        assertTrue(p.overlays.last().contains(EditDirector.GENERIC_CTA))
        assertTrue(p.sentence.contains("تبلیغاتی"))
        assertTrue(p.music.contains("upbeat"))
        // the last piece is the end card
        assertEquals(EditDirector.END_CARD_S, p.cuts.last() - p.cuts[p.cuts.size - 2], 0.05)
        val txt = EditDirector.text(p, false)
        assertTrue(txt.contains("text: "))
        assertTrue(txt.contains("Text: headline"))
    }

    @Test fun promoSubjectAndAnswer() {
        assertEquals("کافه‌م", EditDirector.subjectIn("یه ویدیوی تبلیغاتی برای کافه‌م بساز"))
        assertNull(EditDirector.subjectIn("یه کلیپ کوتاه از عکسام بساز"))
        val named = EditDirector.plan(EditDirector.Material(clips(), false, null, "یه ویدیوی تبلیغاتی برای کافه‌م بساز"))
        assertTrue(named.question?.q != EditDirector.Q.TEXT)
        assertTrue(named.overlays.first().contains("کافه‌م"))
        val ans = EditDirector.plan(EditDirector.Material(clips(), true, null, "یک ویدیو تبلیغاتی بساز", answers = mapOf("text" to "کفش آریا")))
        assertTrue(ans.overlays.first().contains("کفش آریا"))
        val ok = EditDirector.plan(EditDirector.Material(clips(), true, null, "یک ویدیو تبلیغاتی بساز", answers = mapOf("text" to "باشه")))
        assertTrue(ok.overlays.first().contains(EditDirector.GENERIC_HEADLINE))
        assertNull(ok.question?.takeIf { it.q == EditDirector.Q.TEXT })
    }

    @Test fun promoExportNeedsText() {
        assertTrue(EditCheck.isText("Text"))
        assertTrue(EditCheck.isText("افزودن متن"))
        assertFalse(EditCheck.isText("Export"))
        val p = EditCheck.Progress(6, 15.0, 30.0, musicPlanned = true, splits = 5, musicTaps = 1, textPlanned = true)
        val g = EditCheck.beforeExport(p, emptyList())
        assertFalse(g.ok)
        assertEquals(listOf("text"), g.missing)
        assertTrue(EditCheck.blockedText(g, 0).contains("متن"))
        assertTrue(EditCheck.beforeExport(p.copy(textTaps = 1), emptyList()).ok)
        // non-promo plans are unchanged
        assertTrue(EditCheck.beforeExport(p.copy(textPlanned = false), emptyList()).ok)
    }
}
