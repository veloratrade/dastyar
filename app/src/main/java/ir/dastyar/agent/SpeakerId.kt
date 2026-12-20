package ir.dastyar.agent

import android.app.KeyguardManager
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import java.io.File

/*
 * ۲.۲۷ — بخش اندرویدی امنیت صدا (#10 #11 #12). منطق تصمیم‌ها در VoiceSecurity.kt (با تست).
 * همه‌چیز روی خود گوشی است: مدل گوینده‌ی Vosk (vosk-model-spk-0.4، حدود ۱۳ مگابایت، یک بار از همان سایت مدل بیدارباش)،
 * بدون سرویس پولی یا کلید تازه.
 */

/** مدل گوینده‌ی Vosk (x-vector). */
object SpeakerModelFiles {
    const val NAME = "vosk-model-spk-0.4"
    const val SIZE_MB = 13

    fun dir(ctx: Context) = File(File(ctx.filesDir, "vosk"), NAME)
    fun isReady(ctx: Context) = File(dir(ctx), "final.ext.raw").exists() && File(dir(ctx), "mfcc.conf").exists()

    suspend fun download(ctx: Context, progress: (Int) -> Unit) = WakeModel.downloadModel(ctx, NAME, progress)
}

/** بردار صدای گوینده‌ی یک ضبط (۱۶ کیلوهرتز، ۱۶ بیتی) با مدل Vosk. */
object SpeakerEmbedder {
    private var spk: SpeakerModel? = null

    @Synchronized fun spkModel(ctx: Context): SpeakerModel? {
        spk?.let { return it }
        if (!SpeakerModelFiles.isReady(ctx)) return null
        return try { SpeakerModel(SpeakerModelFiles.dir(ctx).absolutePath).also { spk = it } } catch (_: Throwable) { null }
    }

    @Synchronized fun closeModel() { try { spk?.close() } catch (_: Throwable) {}; spk = null }

    class Emb(val vector: FloatArray?, val frames: Int, val available: Boolean, val ms: Long)

    /** با یک مدل گفتار مشخص (ثبت صدا) */
    fun embed(ctx: Context, model: Model, pcm: ShortArray): Emb {
        val t0 = System.currentTimeMillis()
        val sm = spkModel(ctx) ?: return Emb(null, 0, false, 0)
        val rec = try { Recognizer(model, 16000f, sm) } catch (_: Throwable) { return Emb(null, 0, false, 0) }
        try {
            val parts = ArrayList<Pair<FloatArray, Int>>()
            var o = 0
            val chunk = 3200
            while (o < pcm.size) {
                val n = minOf(chunk, pcm.size - o)
                val buf = pcm.copyOfRange(o, o + n)
                if (rec.acceptWaveForm(buf, n)) SpeakerVerify.parseSpk(rec.result)?.let { parts.add(it) }
                o += n
            }
            SpeakerVerify.parseSpk(rec.finalResult)?.let { parts.add(it) }
            val c = SpeakerVerify.combine(parts)
            return Emb(c?.first, c?.second ?: 0, true, System.currentTimeMillis() - t0)
        } catch (_: Throwable) {
            return Emb(null, 0, true, System.currentTimeMillis() - t0)
        } finally { try { rec.close() } catch (_: Throwable) {} }
    }

    /** با مدل بیدارباش در حال اجرا ([VoskShare]); available=false یعنی مدل در دسترس نیست */
    fun embedShared(ctx: Context, pcm: ShortArray): Emb {
        val m = VoskShare.acquire() ?: return Emb(null, 0, false, 0)
        try { return embed(ctx, m, pcm) } finally { VoskShare.release() }
    }
}

/** اثر انگشت‌های نوبت‌های پذیرفته‌شده (#12)، در پوشه‌ی بدون پشتیبان‌گیری اپ. */
object ReplayStore {
    private var cache: List<ReplayGuard.Print>? = null
    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "replay_prints.bin")

    @Synchronized fun all(ctx: Context): List<ReplayGuard.Print> =
        cache ?: ReplayGuard.decode(try { file(ctx).takeIf { it.exists() }?.readBytes() } catch (_: Exception) { null }).also { cache = it }

    @Synchronized fun add(ctx: Context, p: ReplayGuard.Print) {
        val l = ReplayGuard.remember(all(ctx), p, System.currentTimeMillis())
        cache = l
        try { file(ctx).writeBytes(ReplayGuard.encode(l)) } catch (_: Exception) {}
    }

    @Synchronized fun clear(ctx: Context) { cache = emptyList(); try { file(ctx).delete() } catch (_: Exception) {} }
}

/** نشانه‌های لحظه‌ی بیدار شدن (از WakeWordService، پیش از آن‌که پخش‌ها برای گوش دادن مکث کنند) */
object WakeEvidence {
    @Volatile var deviceSpeechAt = 0L
    const val FRESH_MS = 20_000L

    fun deviceSpeechNow(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        val configs = am.activePlaybackConfigurations.map { OtherPlayback.Config(it.audioAttributes.usage, it.audioAttributes.contentType) }
        val own = OtherPlayback.ownSpeakingNow(try { DastyarApp.app.speaker.isSpeaking } catch (_: Throwable) { false }, AudioCapture.ownPlaybackEndedAt, System.currentTimeMillis())
        DeviceSpeech.playing(configs, ownSpeaking = own || LocalPlayer.isPlaying(), headphones = Headphones.connected(ctx))
    } catch (_: Throwable) { false }

    /** در لحظه‌ی بیدار شدن صدا زده می‌شود */
    fun noteWake(ctx: Context) {
        val s = deviceSpeechNow(ctx)
        deviceSpeechAt = if (s) System.currentTimeMillis() else 0L
        if (s) AudioDiag.log("security", "wake while this phone plays speech on its speaker (possible replay of a recorded voice) → simple tasks only until unlock")
    }

    fun recentDeviceSpeech(now: Long = System.currentTimeMillis()) = deviceSpeechAt > 0 && now - deviceSpeechAt < FRESH_MS
}

object Headphones {
    fun connected(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        val types = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* TYPE_BLE_HEADSET */, android.media.AudioDeviceInfo.TYPE_HEARING_AID)
        am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    } catch (_: Exception) { false }
}

/**
 * امنیت هر نوبت صوتی و دروازه‌ی ابزارها روی صفحه‌ی قفل. یکی برای AgentService.
 *  - [check]: هم‌زمان با رونویسی، بردار صدا (#10) و اثر انگشت (#12) نوبت را می‌سازد؛
 *  - [accept]: نوبت پذیرفته شد → اثر انگشتش نگه داشته می‌شود (و نمونه‌ی تطبیقی صدا)؛
 *  - [gate]: پیش از هر ابزار؛ کار حساس روی گوشیِ قفل → صفحه‌ی باز کردن قفل ([UnlockGate]) (#11).
 */
class VoiceSecurityHub(private val ctx: Context) {
    private val prefs get() = DastyarApp.app.prefs

    class TurnCheck(val ev: VoiceTrust.Evidence, val print: ReplayGuard.Print?, val vector: FloatArray?)

    /** شواهد نوبتی که کار فعلی از آن شروع شد */
    @Volatile var current: VoiceTrust.Evidence = VoiceTrust.TYPED
    /** کاربر در همین کار قفل را باز نکرد: ابزار حساس بعدی دوباره صفحه‌ی قفل را نشان نمی‌دهد */
    @Volatile private var unlockDeclined = false

    fun locked(): Boolean = try { ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked } catch (_: Throwable) { false }

    fun speakerOn() = prefs.speakerVerify && !SpeakerVerify.decode(prefs.voiceprint).isEmpty
    fun enabled() = speakerOn() || prefs.antiReplay

    fun beginTask() { unlockDeclined = false }

    /** شروع بررسی یک نوبت صوتی (null اگر هر دو بررسی خاموش‌اند) */
    fun check(scope: CoroutineScope, pcm: ByteArray, wakeTurn: Boolean): Deferred<TurnCheck>? {
        if (!enabled() || pcm.size < 3200) return null
        // لحظه‌ی بیدار شدن (پیش از مکث پخش‌ها) تا ۲۰ ثانیه برای همه‌ی نوبت‌ها؛ نوبت‌های دیگر: همین حالا
        val deviceSpeech = prefs.antiReplay && (WakeEvidence.recentDeviceSpeech() || (!wakeTurn && WakeEvidence.deviceSpeechNow(ctx)))
        return scope.async(Dispatchers.Default) { compute(pcm, deviceSpeech) }
    }

    private fun compute(pcm: ByteArray, deviceSpeech: Boolean): TurnCheck {
        val s = ReplayGuard.pcm16(pcm)
        var replay = if (deviceSpeech) VoiceTrust.Replay.DEVICE_SPEECH else VoiceTrust.Replay.NONE
        var replayScore = Double.NaN
        var print: ReplayGuard.Print? = null
        if (prefs.antiReplay) {
            print = ReplayGuard.fingerprint(s, System.currentTimeMillis())
            if (print != null) {
                val m = ReplayGuard.check(print, ReplayStore.all(ctx), System.currentTimeMillis())
                replayScore = m.score
                if (m.replay) replay = VoiceTrust.Replay.DUPLICATE
            }
        }
        var verdict = SpeakerVerify.Verdict.OFF; var score = Double.NaN; var frames = 0; var vec: FloatArray? = null
        var ms = 0L
        if (speakerOn()) {
            val p = SpeakerVerify.decode(prefs.voiceprint)
            val e = SpeakerEmbedder.embedShared(ctx, s)
            ms = e.ms
            verdict = when {
                !e.available -> SpeakerVerify.Verdict.UNAVAILABLE
                e.vector == null -> SpeakerVerify.Verdict.UNSURE
                else -> { vec = e.vector; frames = e.frames; score = SpeakerVerify.score(e.vector, p); SpeakerVerify.decide(score, e.frames, p) }
            }
        }
        val ev = VoiceTrust.Evidence(verdict, score, frames, replay, replayScore)
        val offWhy = if (verdict == SpeakerVerify.Verdict.OFF) SpeakerVerify.offReason(prefs.speakerVerify, !SpeakerVerify.decode(prefs.voiceprint).isEmpty, SpeakerModelFiles.isReady(ctx)) else null
        val noVec = if (speakerOn() && vec == null && verdict == SpeakerVerify.Verdict.UNSURE) " (no x-vector: too little speech)" else ""
        AudioDiag.log("security", "turn check: ${ev.describe()}${if (offWhy != null) " ($offWhy)" else ""}$noVec lowBand=${"%.1f".format(java.util.Locale.US, ReplayGuard.lowBandDb(s))}dB " +
            "(${pcm.size / 32}ms audio, spk compute ${ms}ms${if (speakerOn()) SpeakerVerify.decode(prefs.voiceprint).let { p -> ", thr=${"%.2f".format(java.util.Locale.US, SpeakerVerify.acceptThreshold(p))} reject<${"%.2f".format(java.util.Locale.US, SpeakerVerify.rejectThreshold(p))}${if (SpeakerVerify.weak(p)) " weakProfile" else ""}" } else ""})")
        return TurnCheck(ev, print, vec)
    }

    /** نتیجه‌ی بررسی (حداکثر [timeoutMs]؛ دیر شد = نامطمئن، نه رد) */
    suspend fun await(d: Deferred<TurnCheck>?, timeoutMs: Long = 2500): TurnCheck? {
        if (d == null) return null
        return try { withTimeoutOrNull(timeoutMs) { d.await() } ?: run {
            AudioDiag.log("security", "turn check not ready after ${timeoutMs}ms → unsure (not rejected)")
            TurnCheck(VoiceTrust.Evidence(if (speakerOn()) SpeakerVerify.Verdict.UNSURE else SpeakerVerify.Verdict.OFF), null, null)
        } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }

    /** ۲.۲۸.۱: نمونه‌ی صدای فعلی ضعیف است؟ */
    fun weakProfile(): Boolean = speakerOn() && SpeakerVerify.weak(SpeakerVerify.decode(prefs.voiceprint))

    /** ۲.۲۸.۱: [VoiceTrust.softenWeak] روی نتیجه‌ی بررسی نوبت */
    fun soften(c: TurnCheck?, wakeTurn: Boolean, inSession: Boolean): TurnCheck? {
        if (c == null) return null
        val ev = VoiceTrust.softenWeak(c.ev, weakProfile(), wakeTurn, inSession)
        if (ev === c.ev) return c
        AudioDiag.log("security", "turn kept: speaker REJECTED softened to UNSURE (weak profile, follow-up in active session; sensitive actions still gated) ${ev.describe()}")
        return TurnCheck(ev, c.print, c.vector)
    }

    /** نوبت پذیرفته شد و کار با آن شروع می‌شود */
    fun accept(c: TurnCheck?) {
        if (c == null) { current = VoiceTrust.Evidence(if (speakerOn()) SpeakerVerify.Verdict.UNAVAILABLE else SpeakerVerify.Verdict.OFF); return }
        current = c.ev
        c.print?.let { if (c.ev.replay != VoiceTrust.Replay.DUPLICATE) ReplayStore.add(ctx, it) }
        val v = c.vector
        if (v != null && speakerOn()) {
            val p = SpeakerVerify.decode(prefs.voiceprint)
            if (SpeakerVerify.shouldAdapt(c.ev.score, c.ev.frames, p, unlocked = !locked())) {
                prefs.voiceprint = SpeakerVerify.encode(SpeakerVerify.adapt(p, v))
                AudioDiag.log("security", "voiceprint adapted (${p.adapted.size + 1} adaptive samples, score ${"%.2f".format(java.util.Locale.US, c.ev.score)})")
            }
        }
    }

    fun typed() { current = VoiceTrust.TYPED }

    fun restricted() = VoiceTrust.restricted(locked(), current)

    fun hint(): String = if (restricted()) LockTier.modelHint(prefs.lockStrict) else ""

    /**
     * پیش از هر ابزار: null = آزاد؛ وگرنه متن نتیجه برای مدل ([LockTier.LOCKED_RESULT]).
     * کار حساس روی گوشیِ قفل → گفته می‌شود و صفحه‌ی باز کردن قفل نشان داده می‌شود؛ بعد از باز شدن ادامه می‌دهد.
     */
    suspend fun gate(tool: String, args: org.json.JSONObject?): String? {
        val kind = args?.optString("kind").orEmpty(); val action = args?.optString("action").orEmpty()
        val tier = LockTier.classify(tool, args?.optString("who").orEmpty(), kind, action)
        val locked = locked()
        val restricted = VoiceTrust.restricted(locked, current)
        val g = LockTier.gate(tier, restricted, current.speaker, prefs.lockStrict, media = LockTier.isMedia(tool, kind, action), harmless = tool in LockTier.HARMLESS)
        if (g == LockTier.Gate.ALLOW) return null
        AudioDiag.log("security", "tool $tool tier=$tier needs unlock (locked=$locked ${current.describe()}${if (unlockDeclined) ", already declined in this task" else ""})")
        // گوشی باز است ولی نوبت هم‌زمان با پخش گفتار از خود گوشی بود: باز کردن قفل چیزی را ثابت نمی‌کند؛ کار حساس انجام نمی‌شود
        if (!locked) return LockTier.SUSPECT_RESULT
        if (unlockDeclined) return LockTier.LOCKED_RESULT
        val sp = DastyarApp.app.speaker
        try {
            AgentService.instance?.notifyStep("برای این کار قفل گوشی را باز کنید…")
            sp.speak("بَرایِ این کار، قُفلِ گوشی رو باز کُن.")
        } catch (_: Throwable) {}
        val ok = UnlockGate.request(ctx)
        AudioDiag.log("security", "unlock for $tool: ${if (ok) "unlocked → continuing" else "not unlocked → refused"}")
        if (!ok) { unlockDeclined = true; return LockTier.LOCKED_RESULT }
        // قفل با اثر انگشت/رمز باز شد: صاحب گوشی حاضر است
        current = current.copy(replay = if (current.replay == VoiceTrust.Replay.DEVICE_SPEECH) VoiceTrust.Replay.NONE else current.replay,
            speaker = if (current.speaker == SpeakerVerify.Verdict.UNSURE || current.speaker == SpeakerVerify.Verdict.UNAVAILABLE) SpeakerVerify.Verdict.VERIFIED else current.speaker)
        return null
    }
}
