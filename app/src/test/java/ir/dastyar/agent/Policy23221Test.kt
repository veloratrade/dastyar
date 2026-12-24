package ir.dastyar.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class Policy23221Test {
    private val W = "سارا"   // a user-configured name: the rules never hardcode the app's default name
    private val D = WakeMatcher.DEFAULT_PHRASE

    /** §105: which live text §102 may use as independent evidence */
    @Test fun liveEvidence() {
        data class Row(val name: String, val live: String?, val final: Boolean, val phrase: String, val counted: Boolean, val nonFinalUsed: Boolean)
        val longLive = "امروز می‌خواستم درباره برنامه سفر آخر هفته با تو صحبت کنم. باید بلیط قطار را بگی"
        val rows = listOf(
            // run 51005222657 API 34 speech_flat_lock1: long, not final ⇒ counts (new in 2.32.21)
            Row("long non-final (run 51005222657 API 34)", longLive, false, D, true, true),
            Row("long final", longLive, true, D, true, false),
            Row("short final «ساعت چنده»", "ساعت چنده", true, W, true, false),
            Row("short non-final (cut start of a sentence)", "ساعت چن", false, W, false, false),
            Row("5 words non-final: still short", "یه آهنگ آروم برام بذار", false, W, false, false),
            Row("6 words non-final", "یه آهنگ آروم و شاد بذار", false, W, true, true),
            // the name does not count as a word: name + 5 words is short
            Row("name + 5 words non-final", "$W یه آهنگ آروم برام بذار", false, W, false, false),
            Row("name + 6 words non-final", "$W یه آهنگ آروم و شاد بذار", false, W, true, true),
            Row("punctuation is not a word", "یه ، آهنگ ، آروم ، برام ، بذار ، .", false, W, false, false),
            Row("empty", "", true, W, false, false),
            Row("null", null, false, W, false, false),
        )
        for (r in rows) {
            val t = LiveEvidence.forSecondOpinion(r.live, r.final, r.phrase)
            assertEquals(r.name, r.counted, t.isNotEmpty())
            assertEquals(r.name + " (non-final used)", r.nonFinalUsed, LiveEvidence.countedNonFinal(r.live, r.final, r.phrase))
        }
    }

    /** §105 feeds §102: the API 34 cloud tail now gets a second opinion; a cloud text that agrees with the long live text does not */
    @Test fun liveEvidenceTriggersSecondOpinion() {
        data class Row(val name: String, val cloud: String, val live: String, val final: Boolean, val wantSecond: Boolean)
        val longLive = "امروز می‌خواستم درباره برنامه سفر آخر هفته با تو صحبت کنم. باید بلیط قطار را بگیریم"
        val rows = listOf(
            Row("cloud tail vs long non-final live (run 51005222657)", "مانیم و برمی‌گردیم.", longLive, false, true),
            Row("cloud agrees with the long non-final live", longLive, longLive, false, false),
            Row("short non-final live is no evidence", "صبح بخیر", "ساعت چن", false, false),
        )
        for (r in rows) {
            val ev = LiveEvidence.forSecondOpinion(r.live, r.final, D)
            val others = listOf(ev).filter { it.isNotBlank() }
            assertEquals(r.name, r.wantSecond, SttSecondOpinion.needed(r.cloud, others, D))
        }
    }

    /** emulator-only STT dump: only an emulator kernel AND the debug property enable it */
    @Test fun sttDumpOnlyOnEmulatorWithProperty() {
        data class Row(val name: String, val kq: String?, val bq: String?, val prop: String?, val want: Boolean)
        val rows = listOf(
            Row("API 30 emulator + prop", "1", null, "1", true),
            Row("API 34/35 emulator (ro.boot.qemu) + prop", "", "1", "1", true),
            Row("emulator without prop", "1", "1", "", false),
            Row("emulator, prop 0", "1", null, "0", false),
            Row("phone with prop set over adb", "", "", "1", false),
            Row("phone (no props)", null, null, null, false),
            Row("phone, qemu 0", "0", "0", "1", false),
        )
        for (r in rows) assertEquals(r.name, r.want, SttDump.allowed(r.kq, r.bq, r.prop))
    }

    /** 2.32.43: one CAM++ input's index line in cam.txt */
    @Test fun camLineTable() {
        data class Row(val kind: String, val pcm: Int, val vec: FloatArray?, val off: Int, val want: String)
        val rows = listOf(
            Row("whole", 3, floatArrayOf(0.5f, -0.25f), 0, "whole at=7 off=0 len=3 vec=0.50000,-0.25000"),
            Row("voiced", 2, null, 3, "voiced at=7 off=3 len=2 vec=none"),
        )
        for (r in rows) assertEquals(r.want, SttDump.camLine(SttDump.Cam(r.kind, 7, ShortArray(r.pcm), r.vec), r.off))
    }
}
