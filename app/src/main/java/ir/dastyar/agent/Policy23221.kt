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
    /** 2.32.43: every turn is dumped now (not only the wake turn), the harness pulls and clears the folder after each turn */
    const val MAX_FILES = 120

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

    @Volatile private var onAt = 0L
    @Volatile private var onVal = false

    /** [enabled], re-read at most every 3 s (the CAM++ hook runs every 500 ms during a capture) */
    fun on(): Boolean {
        val now = System.currentTimeMillis()
        if (now - onAt > 3000) { onVal = enabled(); onAt = now }
        return onVal
    }

    /** one CAM++ model input (2.32.43 §109 diagnosis): what the voiceprint model really got and the vector it returned */
    class Cam(val kind: String, val at: Long, val pcm: ShortArray, val vec: FloatArray?)

    private val cams = ArrayDeque<Cam>()
    const val MAX_CAMS = 80

    /** records a CAM++ input; nothing at all unless [on] (emulator kernel + debug property) */
    fun cam(kind: String, pcm: ShortArray, vec: FloatArray?) {
        if (!on()) return
        synchronized(cams) { cams.addLast(Cam(kind, System.currentTimeMillis(), pcm.copyOf(), vec?.copyOf())); while (cams.size > MAX_CAMS) cams.removeFirst() }
    }

    /** the recorded CAM++ inputs since the last call (and clears them) */
    fun takeCams(): List<Cam> = synchronized(cams) { cams.toList().also { cams.clear() } }

    /** pure: the index line of one CAM++ input inside the concatenated `cam.wav` (table test) */
    fun camLine(c: Cam, offset: Int): String =
        "${c.kind} at=${c.at} off=$offset len=${c.pcm.size} vec=" + (c.vec?.joinToString(",") { "%.5f".format(java.util.Locale.US, it) } ?: "none")

    fun pcmBytes(s: ShortArray): ByteArray {
        val b = ByteArray(s.size * 2)
        for (k in s.indices) { b[2 * k] = (s[k].toInt() and 0xff).toByte(); b[2 * k + 1] = (s[k].toInt() shr 8).toByte() }
        return b
    }

    /**
     * 2.32.43 (owner 2026-12-24 12:06, §109 on API 30): saves named files `<n>_<tag>_<name>` (WAV bytes or text) on its own thread, plus
     * the CAM++ inputs recorded since the last save (`cam.wav` + `cam.txt`, model input samples + vector per call) when [withCams].
     * Same gate as [save]: emulator kernel AND the debug property; on a phone nothing runs (checked again inside the thread).
     */
    fun saveFiles(ctx: android.content.Context, tag: String, files: Map<String, ByteArray>, note: String, withCams: Boolean = false) {
        if (!on()) return
        val cs = if (withCams) takeCams() else emptyList()
        Thread {
            try {
                if (!enabled()) return@Thread
                val dir = java.io.File(ctx.filesDir, DIR).apply { mkdirs() }
                val old = dir.listFiles()?.sortedBy { it.name }.orEmpty()
                if (old.size >= MAX_FILES) old.take(old.size - MAX_FILES + files.size + 3).forEach { it.delete() }
                val base = "${System.currentTimeMillis()}_${"%04d".format((System.currentTimeMillis() / 1000) % 10000)}_$tag"
                for ((n, b) in files) java.io.File(dir, "${base}_$n").writeBytes(b)
                val idx = StringBuilder()
                if (cs.isNotEmpty()) {
                    var off = 0
                    val all = java.io.ByteArrayOutputStream()
                    for (c in cs) { idx.append(camLine(c, off)).append('\n'); all.write(pcmBytes(c.pcm)); off += c.pcm.size }
                    java.io.File(dir, "${base}_cam.wav").writeBytes(AudioCapture.wav(all.toByteArray()))
                    java.io.File(dir, "${base}_cam.txt").writeText(idx.toString())
                }
                java.io.File(dir, "$base.txt").writeText(note)
                AudioDiag.log("stt-dump", "saved $base (${files.keys.joinToString(",")}${if (cs.isNotEmpty()) ", ${cs.size} CAM++ inputs" else ""}) — emulator test build only")
            } catch (e: Throwable) {
                try { AudioDiag.log("stt-dump", "failed: ${e.javaClass.simpleName} ${e.message?.take(60)}") } catch (_: Throwable) {}
            }
        }.apply { name = "stt-dump" }.start()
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
