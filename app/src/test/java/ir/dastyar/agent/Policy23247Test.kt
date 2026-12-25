package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.32.47 §146 — EditCheck (a–c), BystanderQuiet (d), MicMute (e). */
class Policy23247Test {

    // ── §146 a: edit requests and the goal
    @Test fun editRequests() {
        for (t in listOf("این ویدیو رو ادیت کن", "ویدیومو ادیت کن", "کلیپامو تدوین کن", "یه ویدیو بساز از کلیپام", "ادیتش کن", "edit my video", "فیلممو ویرایش کن"))
            assertTrue(t, EditCheck.isEditRequest(t))
        for (t in listOf("چطوری ویدیو ادیت کنم؟", "آهنگ بذار", "عکسمو بفرست برای علی", "ویدیو رو برای مامان بفرست", ""))
            assertFalse(t, EditCheck.isEditRequest(t))
    }

    @Test fun editGoalReplacesSave() {
        val g = GoalGate.of("این ویدیو رو ادیت کن و ذخیره کن")
        assertTrue(GoalGate.Goal.EDIT in g.required)
        assertFalse(GoalGate.Goal.SAVE in g.required)
        assertTrue(GoalGate.Goal.EDIT !in GoalGate.of("آهنگ بذار").required)
    }

    @Test fun editGoalNeedsVerifiedOutput() {
        val g = GoalGate.of("ویدیومو ادیت کن")
        val tapExport = listOf("tap" to "تپ انجام شد", "wait" to "${FinishGate.VERIFIED} «Saved» دیده شد")
        // phone 2026-12-25: export tapped, «saved» seen — not enough
        assertEquals(FinishGate.Verdict.RETRY, GoalGate.decide(g, GoalGate.Evidence(tapExport, 0L), true, 0).verdict)
        val same = tapExport + (GoalGate.EDIT_TOOL to EditCheck.evidence(EditCheck.Out.SAME_AS_SOURCE, "same length"))
        val d2 = GoalGate.decide(g, GoalGate.Evidence(same, 0L), true, 1)
        assertEquals(FinishGate.Verdict.DOWNGRADE, d2.verdict)
        assertEquals(EditCheck.NOT_EDITED_HONEST, GoalGate.honest(d2.unmet, g, GoalGate.Evidence(same, 0L)))
        val none = tapExport + (GoalGate.EDIT_TOOL to EditCheck.evidence(EditCheck.Out.NO_OUTPUT, "none"))
        assertEquals(EditCheck.NO_OUTPUT_HONEST, GoalGate.honest(listOf(GoalGate.Goal.EDIT), g, GoalGate.Evidence(none, 0L)))
        val ok = tapExport + (GoalGate.EDIT_TOOL to EditCheck.evidence(EditCheck.Out.EDITED, "15000 ms"))
        assertEquals(FinishGate.Verdict.ACCEPT, GoalGate.decide(g, GoalGate.Evidence(ok, 0L), true, 0).verdict)
        assertTrue(GoalGate.feedback(g, listOf(GoalGate.Goal.EDIT)).contains("edit_plan"))
        assertTrue(GoalGate.note(g).contains("ویرایش ویدیو"))
    }

    @Test fun recencyWindowsWidenToAnyAge() {
        assertEquals(listOf(3, 30, 0), EditCheck.RECENT_DAYS)
        assertEquals(listOf("android.intent.action.EDIT", "android.intent.action.VIEW"), EditOpen.actions("video/mp4"))
        assertTrue(EditOpen.actions("application/pdf").isEmpty())
        assertTrue(EditCheck.IMPORT_AND_GATE.contains("share_file"))
    }

    // ── §146 b: labels and the export gate
    @Test fun labels() {
        for (l in listOf("Export", "خروجی", "ذخیره", "Save", "save video", "اکسپورت")) assertTrue(l, EditCheck.isExport(l))
        for (l in listOf("Exported videos", "Save draft settings", "Split", "تنظیمات")) assertFalse(l, EditCheck.isExport(l))
        for (l in listOf("Split", "تقسیم", "برش")) assertTrue(l, EditCheck.isSplit(l))
        for (l in listOf("Audio", "Music", "Sounds", "آهنگ", "موسیقی")) assertTrue(l, EditCheck.isMusic(l))
        for (l in listOf("Filters", "Effects", "فیلتر", "افکت")) assertTrue(l, EditCheck.isLook(l))
        assertTrue(EditCheck.isDelete("Delete"))
    }

    @Test fun screenTimes() {
        assertEquals(listOf(15.0, 42.0), EditCheck.times("00:15 / 00:42"))
        assertEquals(42.0, EditCheck.screenTotal(listOf("Play", "00:03 / 00:42"))!!, 1e-9)
        assertEquals(15.5, EditCheck.screenTotal(listOf("۰۰:۰۳ / ۰۰:۱۵.۵"))!!, 1e-9)
        assertNull(EditCheck.screenTotal(listOf("00:15")))
        assertEquals(true, EditCheck.lengthChanged(listOf("00:00 / 00:15"), 42.0))
        assertEquals(false, EditCheck.lengthChanged(listOf("00:00 / 00:42"), 42.2))
        assertNull(EditCheck.lengthChanged(listOf("nothing"), 42.0))
    }

    @Test fun exportGate() {
        val p = EditCheck.Progress(plannedPieces = 14, planSeconds = 15.0, sourceSeconds = 42.0, musicPlanned = true)
        // the phone case: nothing done, export pressed on the unchanged 42 s project
        val g0 = EditCheck.beforeExport(p, listOf("00:00 / 00:42"))
        assertFalse(g0.ok); assertEquals(listOf("cuts", "music"), g0.missing)
        assertTrue(EditCheck.blockedText(g0, 0).startsWith("BLOCKED_EXPORT"))
        assertTrue(EditCheck.blockedText(g0, 1).contains("ask_user"))
        // splits + music ⇒ ok
        assertTrue(EditCheck.beforeExport(p.copy(splits = 3, musicTaps = 1), emptyList()).ok)
        // the app's own trim changed the length (no Split tapped) ⇒ cuts count as done
        assertTrue(EditCheck.beforeExport(p.copy(musicTaps = 1), listOf("00:00 / 00:15")).ok)
        // music not planned («بی آهنگ»)
        assertTrue(EditCheck.beforeExport(p.copy(musicPlanned = false, splits = 1), emptyList()).ok)
        // one piece only (vlog of one short clip): no Split needed
        assertTrue(EditCheck.beforeExport(p.copy(plannedPieces = 1, musicTaps = 1), emptyList()).ok)
        // no plan in this task: not the gate's business
        assertTrue(EditCheck.beforeExport(null, emptyList()).ok)
    }

    // ── §146 c: output vs source
    @Test fun outputCheck() {
        val src = EditCheck.Media(42_000, 30_000_000, "aa")
        assertEquals(EditCheck.Out.NO_OUTPUT, EditCheck.output(null, listOf(src), 15.0).first)
        assertEquals(EditCheck.Out.SAME_AS_SOURCE, EditCheck.output(EditCheck.Media(42_000, 30_000_000, "aa"), listOf(src), 15.0).first)
        // re-encoded unchanged video (phone case): same length, other size, plan 15 s
        assertEquals(EditCheck.Out.SAME_AS_SOURCE, EditCheck.output(EditCheck.Media(42_100, 21_000_000, "bb"), listOf(src), 15.0).first)
        // two clips joined untouched = their sum
        val s2 = listOf(EditCheck.Media(10_000, 1), EditCheck.Media(8_000, 2))
        assertEquals(EditCheck.Out.SAME_AS_SOURCE, EditCheck.output(EditCheck.Media(18_050, 5), s2, 12.0).first)
        // real edit
        assertEquals(EditCheck.Out.EDITED, EditCheck.output(EditCheck.Media(15_020, 9_000_000, "cc"), listOf(src), 15.0).first)
        // plan ≈ source length: same length is not proof of «unchanged» ⇒ edited (the export gate already required the edits)
        assertEquals(EditCheck.Out.EDITED, EditCheck.output(EditCheck.Media(15_000, 9_000_000), listOf(EditCheck.Media(15_200, 10_000_000)), 15.0).first)
        assertEquals(EditCheck.Out.UNKNOWN, EditCheck.output(EditCheck.Media(1, 1), emptyList(), 15.0).first)
        assertTrue(EditCheck.evidence(EditCheck.Out.EDITED, "x").startsWith(FinishGate.VERIFIED))
        assertFalse(EditCheck.evidence(EditCheck.Out.SAME_AS_SOURCE, "x").startsWith(FinishGate.VERIFIED))
    }

    // ── §146 d: bystanders
    @Test fun repeatOnlyWhenAddressed() {
        assertTrue(BystanderQuiet.addressed(wakeTurn = true, openingTurn = false, text = "", wakePhrase = "ولورا"))
        assertTrue(BystanderQuiet.addressed(false, true, "", "ولورا"))
        assertTrue(BystanderQuiet.addressed(false, false, "ولورا ساعت چنده", "ولورا"))
        // a follow-up turn of other people talking
        assertFalse(BystanderQuiet.addressed(false, false, "آره دیروز رفتیم بازار", "ولورا"))
        assertFalse(BystanderQuiet.addressed(false, false, "", "ولورا"))
        val t = 1_000_000L
        assertTrue(BystanderQuiet.mayRepeat(true, t, 0L))
        assertFalse(BystanderQuiet.mayRepeat(true, t + 30_000, t))
        assertTrue(BystanderQuiet.mayRepeat(true, t + BystanderQuiet.REPEAT_GAP_MS, t))
        assertFalse(BystanderQuiet.mayRepeat(false, t, 0L))
    }

    @Test fun backgroundOfOthersIsSilent() {
        // the AudioCapture verdict strings (owner track §109 / §101 probe)
        assertTrue(BystanderQuiet.othersTalking("other (owner track §109: no owner window in this capture; …)"))
        assertTrue(BystanderQuiet.othersTalking("other (score 0.12)"))
        assertFalse(BystanderQuiet.othersTalking("unknown (check failed)"))
        assertFalse(BystanderQuiet.othersTalking(""))
        assertEquals(BystanderQuiet.Bg.LISTEN_SILENT, BystanderQuiet.background(true, 1))
        assertEquals(BystanderQuiet.Bg.CLOSE_SILENT, BystanderQuiet.background(true, 2))
        assertEquals(BystanderQuiet.Bg.SAY_AND_LISTEN, BystanderQuiet.background(false, 1))
        assertEquals(BystanderQuiet.Bg.CLOSE, BystanderQuiet.background(false, 2))
    }

    @Test fun ownerGateUnchanged() {
        // §146 keeps the owner lock: an unsure first turn is still REPEAT in OwnerGate (the line is suppressed later for unaddressed turns)
        val i = OwnerGate.Input(true, SpeakerVerify.Verdict.UNSURE, 0.40, 150, 0.45, 0.33)
        assertTrue(OwnerGate.decide(i).repeat)
        assertEquals(OwnerGate.Who.IGNORE, OwnerGate.decide(i.copy(verdict = SpeakerVerify.Verdict.REJECTED, ownerScore = 0.10, frames = 250)).who)
    }

    // ── §146 e: mute
    @Test fun muteCommand() {
        for (t in listOf("میکروفون رو خاموش کن", "میکروفونتو قطع کن", "مایک رو ببند", "mute the mic", "دیگه گوش نده"))
            assertTrue(t, MicMute.isMuteCommand(t))
        for (t in listOf("میکروفون رو روشن کن", "میکروفون رو خاموش نکن", "چراغ قوه رو خاموش کن", "آهنگ رو قطع کن", "گوش کن"))
            assertFalse(t, MicMute.isMuteCommand(t))
    }

    @Test fun muteState() {
        assertFalse(MicMute.micAllowed(true)); assertTrue(MicMute.micAllowed(false))
        assertTrue(MicMute.onStart(muted = true, keep = true))
        assertFalse(MicMute.onStart(muted = true, keep = false))
        assertFalse(MicMute.onStart(muted = false, keep = true))
        assertEquals(Ctrl.Sw(true), SettingsState.ctrl("voice.mute", SettingsEnv.SAMPLE.copy(micMuted = true)))
        assertEquals(Ctrl.Sw(false, dim = true), SettingsState.ctrl("voice.mutekeep", SettingsEnv.SAMPLE))
    }
}
