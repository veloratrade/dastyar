package ir.dastyar.agent

/**
 * ۲.۳۲.۲۱ (vc111): قانون §105 و قلاب آزمون شبیه‌ساز (docs/specs/policy-rules.md). منطق خالص با تست جدولی `Policy23221Test`.
 */

// ───────────────────────────────── §105 a long live transcript is independent evidence for §102 even when it is not final

/**
 * run 51005222657 API 34 (speech_flat_lock1, 18.7 s of continuous synthetic speech): the live transcript had the whole text
 * («امروز می‌خواستم درباره برنامه سفر آخر هفته با تو صحبت کنم. باید بلیط قطار را بگی…») but was not final when the cloud text arrived;
 * the cloud wrote only the last words «مانیم و برمی‌گردیم.» (§100: cloud wins). §102 had no independent text (2.32.19 counted the live
 * text only when final) ⇒ no second opinion ⇒ the half text ran.
 * Rule (one decision point): the live text counts as §102 evidence when it is final, OR when it is long — at least [LONG_WORDS] words
 * after the assistant's name is removed. A short non-final live text (a cut-off start of a sentence) still does not count.
 * It is evidence only: the turn's text stays the cloud text or the second opinion (§100/§102 unchanged).
 */
object LiveEvidence {
    const val LONG_WORDS = 6

    fun words(text: String, wake: String): Int {
        val body = if (wake.isBlank()) text else try { NameOnly.stripAll(text, wake) } catch (_: Throwable) { text }
        return body.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } }
    }

    /** the live text §102 may compare with ("" = none) */
    fun forSecondOpinion(text: String?, final: Boolean, wake: String): String {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return ""
        if (final) return t
        return if (words(t, wake) >= LONG_WORDS) t else ""
    }

    /** true when [forSecondOpinion] used a non-final text (logged as «(§105)») */
    fun countedNonFinal(text: String?, final: Boolean, wake: String): Boolean = !final && forSecondOpinion(text, false, wake).isNotEmpty()
}

// ───────────────────────────────── emulator test hook: save the wake turn's cloud-STT WAV (owner, 2026-12-22)

/**
 * Owner-approved for the emulator CI only: the WAV the wake turn sends to the cloud STT is saved so the pre-roll truncation hypothesis
 * (WakeLead) can be proven or refuted from the exact bytes. Never on a phone: it needs BOTH an emulator kernel (ro.kernel.qemu=1 or
 * ro.boot.qemu=1, set only by the Android emulator) AND the debug property `debug.velora.sttdump=1`, which only `adb shell setprop`
 * (ci/emulator/smoke.py) sets. App-private storage, at most [MAX_FILES] files, oldest deleted. The product rule «no audio stored» holds
 * on every real device (one decision point: [allowed]).
 */
object SttDump {
    const val PROP = "debug.velora.sttdump"
    const val DIR = "stt-dump"
    const val MAX_FILES = 12

    fun allowed(kernelQemu: String?, bootQemu: String?, dumpProp: String?): Boolean =
        (kernelQemu?.trim() == "1" || bootQemu?.trim() == "1") && dumpProp?.trim() == "1"

    @Volatile private var qemuCache: Boolean? = null

    private fun getprop(name: String): String? = try {
        val p = Runtime.getRuntime().exec(arrayOf("getprop", name))
        val s = p.inputStream.bufferedReader().readText().trim()
        p.waitFor(); s
    } catch (_: Throwable) { null }

    /** reads the properties (the emulator check once per process; the debug property only on an emulator) */
    fun enabled(): Boolean {
        val q = qemuCache ?: (getprop("ro.kernel.qemu") == "1" || getprop("ro.boot.qemu") == "1").also { qemuCache = it }
        if (!q) return false
        return allowed("1", null, getprop(PROP))
    }

    /**
     * saves [raw] (the turn's PCM, 16 kHz mono 16-bit) as `<n>_<tag>_raw.wav` and [stt] (the exact WAV bytes sent to the cloud STT) as
     * `<n>_<tag>_stt.wav`, plus a `.txt` with [note]. Runs on its own thread; failures are only logged.
     */
    fun save(ctx: android.content.Context, tag: String, raw: ByteArray, stt: ByteArray, note: String) {
        Thread {
            try {
                if (!enabled()) return@Thread
                val dir = java.io.File(ctx.filesDir, DIR).apply { mkdirs() }
                val old = dir.listFiles()?.sortedBy { it.name }.orEmpty()
                if (old.size >= MAX_FILES) old.take(old.size - MAX_FILES + 3).forEach { it.delete() }
                val n = "%04d".format((System.currentTimeMillis() / 1000) % 10000)
                val base = "${System.currentTimeMillis()}_${n}_$tag"
                java.io.File(dir, "${base}_raw.wav").writeBytes(AudioCapture.wav(raw))
                java.io.File(dir, "${base}_stt.wav").writeBytes(stt)
                java.io.File(dir, "$base.txt").writeText(note)
                AudioDiag.log("stt-dump", "saved $base (raw ${raw.size / 32}ms, stt wav ${(stt.size - 44).coerceAtLeast(0) / 32}ms) — emulator test build only")
            } catch (e: Throwable) {
                try { AudioDiag.log("stt-dump", "failed: ${e.javaClass.simpleName} ${e.message?.take(60)}") } catch (_: Throwable) {}
            }
        }.apply { name = "stt-dump" }.start()
    }
}
