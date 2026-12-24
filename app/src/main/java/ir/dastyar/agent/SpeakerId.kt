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

/**
 * ۲.۳۲: موتور اصلی بردار صدا — CAM++ (3D-Speaker، ۱۶ کیلوهرتز، ۱۹۲ بعدی) روی sherpa-onnx (کتابخانه‌ی بومی arm64 داخل اپ،
 * مدل ۲۷ مگابایتی یک بار از انتشارهای sherpa-onnx در GitHub با بررسی SHA-256). سنجش روی گفتار واقعی (docs/specs/voice-lock-2.32.0.md):
 * خطای برابر ۰–۲٪ در جای آرام و ۲–۱۰٪ با نویز/پژواک، در برابر ۴–۱۲٪ و ۱۷–۲۵٪ برای x-vector تلفنی Vosk.
 * اگر کتابخانه روی گوشی بار نشود (مثلاً گوشی ۳۲ بیتی)، ثبت صدا با Vosk انجام می‌شود.
 */
object SherpaSpeaker {
    const val FILE = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"
    const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$FILE"
    const val SHA256 = "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b"
    const val BYTES = 28281165L
    const val SIZE_MB = 27
    /** کمتر از این تعداد قاب گفتار (۱۰ میلی‌ثانیه): بردار ساخته نمی‌شود */
    const val MIN_SPEECH_FRAMES = 25

    fun file(ctx: Context) = File(File(ctx.filesDir, "spk"), FILE)
    fun isReady(ctx: Context) = try { file(ctx).length() == BYTES } catch (_: Throwable) { false }

    @Volatile private var lib: Boolean? = null
    fun libAvailable(): Boolean {
        lib?.let { return it }
        val ok = try { System.loadLibrary("sherpa-onnx-jni"); true } catch (t: Throwable) {
            AudioDiag.log("security", "sherpa-onnx native library not available (${t.javaClass.simpleName}) → Vosk voiceprint engine"); false }
        lib = ok
        return ok
    }

    private var ex: com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor? = null

    @Synchronized private fun extractor(ctx: Context): com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor? {
        ex?.let { return it }
        if (!libAvailable() || !isReady(ctx)) return null
        return try {
            com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor(config = com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig(
                model = file(ctx).absolutePath, numThreads = 2, debug = false, provider = "cpu")).also { ex = it }
        } catch (t: Throwable) { AudioDiag.log("security", "CAM++ model failed to load: ${t.javaClass.simpleName} ${t.message?.take(80) ?: ""}"); Reporter.nonFatal("voice.model", t); null }
    }

    /** ۲.۳۲.۲: مدل را از پیش بار کن (اولین سنجش لحظه‌ی بیدارباش در ۲.۳۲.۱ ۱٫۴ ثانیه طول کشید) */
    fun warm(ctx: Context) { try { extractor(ctx) } catch (_: Throwable) {} }

    /** بردار صدای بخش گفتارِ یک ضبط ۱۶ کیلوهرتزی ([SpeechSpan]); frames = قاب‌های گفتار */
    @Synchronized fun embed(ctx: Context, pcm: ShortArray): SpeakerEmbedder.Emb {
        val t0 = System.currentTimeMillis()
        val e = extractor(ctx) ?: return SpeakerEmbedder.Emb(null, 0, false, 0)
        // ۲.۳۲.۲: فقط قاب‌های گفتار (SpeechSpan.voiced)، نه کل بازه با مکث‌ها و صداهای بینش
        // 2.32.42 §140: transport dropouts (3–40 ms of exact zeros) are taken out first; the voiced hang would keep them
        val vo = SpeechSpan.voiced(DigitalGap.strip(pcm))
        if (vo.frames < MIN_SPEECH_FRAMES || vo.pcm.size < 16000 / 4) return SpeakerEmbedder.Emb(null, vo.frames, true, System.currentTimeMillis() - t0)
        val f = FloatArray(vo.pcm.size) { vo.pcm[it] / 32768f }
        return try {
            val st = e.createStream()
            try {
                st.acceptWaveform(f, 16000); st.inputFinished()
                if (!e.isReady(st)) SpeakerEmbedder.Emb(null, vo.frames, true, System.currentTimeMillis() - t0)
                else SpeakerEmbedder.Emb(e.compute(st), vo.frames, true, System.currentTimeMillis() - t0)
                    .also { r -> SttDump.cam("voiced", vo.pcm, r.vector) } // 2.32.43: emulator CI dump only (no-op on a phone)
            } finally { try { st.release() } catch (_: Throwable) {} }
        } catch (t: Throwable) {
            AudioDiag.log("security", "CAM++ embed failed: ${t.javaClass.simpleName}")
            SpeakerEmbedder.Emb(null, vo.frames, true, System.currentTimeMillis() - t0)
        }
    }

    /**
     * ۲.۳۲.۱۷ §90: بردار صدای کل یک پنجره (بی انتخاب قاب گفتار با [SpeechSpan]) — برای «این صدای پیوسته مال صاحب گوشی است؟»
     * روی پنجره‌ای که سطحش پیوسته است (حرف پیوسته یا آهنگ) قاب‌گزینی چیزی نمی‌ماند. frames = کل قاب‌های ۱۰ms.
     */
    @Synchronized fun embedWhole(ctx: Context, pcm0: ShortArray): SpeakerEmbedder.Emb {
        val t0 = System.currentTimeMillis()
        // 2.32.42 §140: transport dropouts (3–40 ms of exact zeros, API 30 emulator: 23 % of the samples) are not voice; the same array
        // comes back when there are none (a phone microphone), so nothing changes there
        val pcm = DigitalGap.strip(pcm0)
        val e = extractor(ctx) ?: return SpeakerEmbedder.Emb(null, 0, false, 0)
        val frames = pcm.size / SpeechSpan.FRAME
        if (pcm.size < 16000) return SpeakerEmbedder.Emb(null, frames, true, System.currentTimeMillis() - t0)
        val f = FloatArray(pcm.size) { pcm[it] / 32768f }
        return try {
            val st = e.createStream()
            try {
                st.acceptWaveform(f, 16000); st.inputFinished()
                if (!e.isReady(st)) SpeakerEmbedder.Emb(null, frames, true, System.currentTimeMillis() - t0)
                else SpeakerEmbedder.Emb(e.compute(st), frames, true, System.currentTimeMillis() - t0)
                    .also { r -> SttDump.cam("whole", pcm, r.vector) } // 2.32.43: emulator CI dump only (no-op on a phone)
            } finally { try { st.release() } catch (_: Throwable) {} }
        } catch (t: Throwable) {
            AudioDiag.log("security", "CAM++ embed (whole window) failed: ${t.javaClass.simpleName}")
            SpeakerEmbedder.Emb(null, frames, true, System.currentTimeMillis() - t0)
        }
    }

    /** دانلود یک‌باره‌ی مدل (پوشه‌ی موقت، بررسی اندازه و SHA-256، بعد جابه‌جایی) */
    suspend fun download(ctx: Context, progress: (Int) -> Unit) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val dest = file(ctx); dest.parentFile?.mkdirs()
        val tmp = File(ctx.cacheDir, "$FILE.part")
        val http = okhttp3.OkHttpClient.Builder().connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS).readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build()
        try {
            http.newCall(okhttp3.Request.Builder().url(URL).build()).execute().use { r ->
                if (!r.isSuccessful) throw Exception("دانلود مدل ناموفق بود (${r.code})")
                val body = r.body ?: throw Exception("پاسخ خالی")
                val md = java.security.MessageDigest.getInstance("SHA-256")
                body.byteStream().use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024); var read = 0L; var last = -1
                        while (true) {
                            val k = input.read(buf); if (k < 0) break
                            out.write(buf, 0, k); md.update(buf, 0, k); read += k
                            val p = (read * 100 / BYTES).toInt().coerceIn(0, 100); if (p != last) { last = p; progress(p) }
                        }
                    }
                }
                val hex = md.digest().joinToString("") { "%02x".format(it) }
                if (tmp.length() != BYTES || hex != SHA256) throw Exception("فایل مدل دانلودشده سالم نبود")
            }
            dest.delete()
            if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true) }
            AudioDiag.log("security", "CAM++ speaker model downloaded and verified (${BYTES / 1_000_000} MB)")
        } catch (e: Throwable) {
            if (e !is kotlinx.coroutines.CancellationException) Reporter.nonFatal("download.voice_model", e)
            throw e
        } finally { try { tmp.delete() } catch (_: Throwable) {} }
    }
}

/** بردار صدای گوینده‌ی یک ضبط (۱۶ کیلوهرتز، ۱۶ بیتی) با مدل Vosk. */
object SpeakerEmbedder {
    /** ۲.۳۲: موتور ثبت صدای تازه: CAM++ اگر کتابخانه‌اش روی این گوشی بار می‌شود، وگرنه Vosk */
    fun enrollEngine(): String = if (SherpaSpeaker.libAvailable()) SpkEngines.CAMPP else SpkEngines.VOSK

    /** مدل موتور [engine] روی گوشی هست؟ */
    fun engineReady(ctx: Context, engine: String): Boolean = if (engine == SpkEngines.CAMPP) SherpaSpeaker.isReady(ctx) && SherpaSpeaker.libAvailable() else SpeakerModelFiles.isReady(ctx)

    /** بردار صدا با همان موتوری که نمایه با آن ثبت شده */
    fun embedFor(ctx: Context, pcm: ShortArray, engine: String): Emb = if (engine == SpkEngines.CAMPP) SherpaSpeaker.embed(ctx, pcm) else embedForTurn(ctx, pcm)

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

    /**
     * ۲.۳۲: بردار صدای یک نوبت؛ با مدل بیدارباش در حال اجرا، وگرنه (بیدارباش خاموش، گفت‌وگو از دکمه) همان مدل گفتار
     * یک بار بارگذاری و تا ۳ دقیقه بعد از آخرین استفاده نگه داشته می‌شود. قبلاً در این حالت «UNAVAILABLE» برمی‌گشت و
     * قفل صدای صاحب گوشی بی‌اثر بود.
     */
    fun embedForTurn(ctx: Context, pcm: ShortArray): Emb {
        val shared = embedShared(ctx, pcm)
        if (shared.available) return shared
        val m = fallbackModel(ctx) ?: return shared
        try { return embed(ctx, m, pcm) } finally { releaseFallbackLater() }
    }

    private var ownModel: Model? = null
    @Volatile private var ownUsers = 0
    @Volatile private var ownLastUse = 0L
    private val closer = android.os.Handler(android.os.Looper.getMainLooper())
    private const val OWN_KEEP_MS = 3 * 60_000L

    @Synchronized private fun fallbackModel(ctx: Context): Model? {
        ownUsers++; ownLastUse = System.currentTimeMillis()
        ownModel?.let { return it }
        val dir = try { WakeModel.dir(ctx, DastyarApp.app.prefs.wakePhrase) } catch (_: Throwable) { null }
        if (dir == null || !dir.exists()) { ownUsers--; return null }
        return try { Model(dir.absolutePath).also { ownModel = it; AudioDiag.log("security", "speech model loaded for voice check (wake word not running)") } }
            catch (_: Throwable) { ownUsers--; null }
    }

    @Synchronized private fun releaseFallbackLater() {
        ownUsers = (ownUsers - 1).coerceAtLeast(0); ownLastUse = System.currentTimeMillis()
        closer.postDelayed({ closeIdleFallback() }, OWN_KEEP_MS + 100)
    }

    @Synchronized private fun closeIdleFallback() {
        if (ownUsers > 0 || System.currentTimeMillis() - ownLastUse < OWN_KEEP_MS) return
        try { ownModel?.close() } catch (_: Throwable) {}
        ownModel = null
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

    class TurnCheck(val ev: VoiceTrust.Evidence, val print: ReplayGuard.Print?, val vector: FloatArray?, val guestScore: Double = Double.NaN,
                    /** ۲.۳۲.۲: امتیاز روی صدای آلوده یا بی بخش تمیزِ کافی ([ClipAudit]) — هرگز «صدای دیگر» */
                    val contaminated: Boolean = false, val clipWhy: String = "",
                    /** ۲.۳۲.۸: آلودگی فقط آهنگ خود ولورا و امتیاز از کل صدا ([OwnerGate.Input.ownPlaybackOnly]) */
                    val ownPlaybackOnly: Boolean = false,
                    /** ۲.۳۲.۸: دو نیمه‌ی صدای بلندِ «رد» هم‌صدا نبودند ([OwnerGate.Input.mixedSpeakers]) */
                    val mixed: Boolean = false,
                    /** ۲.۳۲.۸: انرژی باند پایین نسبت به کل (dB) برای لاگ کوتاه (صدای دیگر / فاصله) */
                    val lowBandDb: Double = Double.NaN,
                    /** ۲.۳۲.۱۰ §17: نسبت گفتار به کف (dB) از قاب‌های ۲۰ میلی‌ثانیه‌ای همین صدا */
                    val snrDb: Double = Double.NaN,
                    /** ۲.۳۲.۱۶ §78: قاب‌های گفتاری که سنجش دید (۱۰ms)، حتی وقتی بردار ساخته نشد (‎-1 = سنجیده نشد) — فقط لاگ */
                    val voicedFrames: Int = -1)

    // ───── ۲.۳۲ قفل صدای صاحب گوشی + مهمان پنج‌دقیقه‌ای (OwnerLock.kt)
    /** اجازه‌ی مهمان؛ بردار صدای مهمان فقط در حافظه‌ی همین اجرا */
    val guest = GuestPass()
    /** پایان اجازه‌ی مهمان (گفتن «پنج دقیقه تموم شد») — AgentService تنظیمش می‌کند */
    @Volatile var onGuestEvent: ((GuestPass.Event) -> Unit)? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val guestTick = Runnable { guestTimer() }

    /** قفل روشن است؟ کلید «فقط به صدای من جواب بده» + صدای ثبت‌شده (با همین موتور) */
    fun lockOn() = speakerOn()

    private fun guestTimer() {
        main.removeCallbacks(guestTick)
        val ev = guest.tick()
        if (ev != null) {
            AudioDiag.log("owner-lock", "guest pass ${if (ev == GuestPass.Event.EXPIRED) "expired (5 min)" else "not used: nobody spoke within ${GuestPass.CAPTURE_WINDOW_MS / 1000}s"}")
            try { onGuestEvent?.invoke(ev) } catch (_: Throwable) {}
            return
        }
        val next = when (guest.phase) {
            GuestPass.Phase.ACTIVE -> guest.until - System.currentTimeMillis()
            GuestPass.Phase.AWAITING -> guest.grantedAt + GuestPass.CAPTURE_WINDOW_MS - System.currentTimeMillis()
            GuestPass.Phase.IDLE -> return
        }
        main.postDelayed(guestTick, next.coerceAtLeast(50L) + 30L)
    }

    /** صاحب گوشی گفت «به این صدا جواب بده» */
    fun grantGuest() { guest.grant(); AudioDiag.log("owner-lock", "guest pass granted by the owner → waiting up to ${GuestPass.CAPTURE_WINDOW_MS / 1000}s for the next different voice"); guestTimer() }

    /** صاحب گوشی گفت «دیگه به اون جواب نده»؛ true اگر چیزی لغو شد */
    fun revokeGuest(): Boolean { val had = guest.revoke(); main.removeCallbacks(guestTick); AudioDiag.log("owner-lock", "guest pass revoked by the owner (had=$had)"); return had }

    private fun f2(x: Double) = if (x.isNaN()) "—" else "%.2f".format(java.util.Locale.US, x)

    /**
     * تصمیم قفل برای یک نوبت صوتی ([OwnerGate]). CAPTURE_GUEST همین‌جا صدای مهمان را می‌گیرد و پنج دقیقه از همین لحظه شروع می‌شود.
     * هر تصمیم با امتیازها در «عیب‌یابی صدا» ثبت می‌شود (برچسب owner-lock).
     */
    fun decideTurn(c: TurnCheck?, newSession: Boolean, sessionSpeaker: OwnerGate.Who?, hasSpeech: Boolean, where: String, unreliableAudio: Boolean = false, duringTask: Boolean = false,
                   sessionVerified: Boolean = false, retried: Boolean = false, wakeNameVerified: Boolean = false): OwnerGate.Decision {
        val on = lockOn()
        val p = if (on) SpeakerVerify.decode(prefs.voiceprint) else null
        val cal = p?.let { SpeakerVerify.calibrate(it) }
        val ev = c?.ev
        val d = OwnerGate.decide(OwnerGate.Input(
            lockOn = on,
            verdict = ev?.speaker ?: if (on) SpeakerVerify.Verdict.UNSURE else SpeakerVerify.Verdict.OFF,
            ownerScore = ev?.score ?: Double.NaN, frames = ev?.frames ?: 0,
            accept = cal?.accept ?: SpeakerVerify.DEFAULT_ACCEPT, reject = cal?.reject ?: SpeakerVerify.REJECT_FLOOR,
            guestAwaiting = guest.awaiting(), guestActive = guest.active(), guestScore = c?.guestScore ?: Double.NaN,
            newSession = newSession, sessionSpeaker = sessionSpeaker,
            replay = ev?.replay == VoiceTrust.Replay.DUPLICATE, hasSpeech = hasSpeech,
            guestAccept = p?.params?.guestAccept ?: OwnerGate.GUEST_ACCEPT, guestAcceptShort = p?.params?.guestAcceptShort ?: OwnerGate.GUEST_ACCEPT_SHORT,
            guestReject = p?.params?.guestReject ?: OwnerGate.GUEST_REJECT, unreliableAudio = unreliableAudio,
            contaminated = c?.contaminated == true, duringTask = duringTask, sessionVerified = sessionVerified, retried = retried,
            ownPlaybackOnly = c?.ownPlaybackOnly == true, wakeNameVerified = wakeNameVerified, mixedSpeakers = c?.mixed == true))
        if (on) AudioDiag.log("owner-lock", "$where: ${d.who} (${d.reason}) score=${f2(ev?.score ?: Double.NaN)} frames=${ev?.frames ?: 0} " +
            "accept=${f2(cal?.accept ?: Double.NaN)} reject=${f2(cal?.reject ?: Double.NaN)} guest=${guest.phase}${if (c != null && !c.guestScore.isNaN()) " guestScore=${f2(c.guestScore)}" else ""}" +
            "${if (guest.active()) " guestLeft=${guest.remainingMs() / 1000}s" else ""} newSession=$newSession prev=$sessionSpeaker${if (unreliableAudio) " audio=unreliable(own playback, weak AEC)" else ""} engine=${p?.engine ?: "—"}${if (c?.contaminated == true) " clip=contaminated(${c.clipWhy})" else ""} evidence=${d.evidence?.name?.lowercase() ?: "—"} sessionVerified=$sessionVerified${if (wakeNameVerified) " wakeNameVerified" else ""}${if (c?.ownPlaybackOnly == true) " ownPlaybackOnly" else ""}${if (c?.mixed == true) " mixed" else ""}${if (retried) " retried" else ""}")
        when (d.who) {
            OwnerGate.Who.CAPTURE_GUEST -> {
                guest.capture(c?.vector)
                AudioDiag.log("owner-lock", "guest voice captured (${ev?.frames ?: 0} frames${if (c?.vector == null) ", no vector" else ""}) → allowed for ${GuestPass.DURATION_MS / 1000}s from now")
                guestTimer()
            }
            OwnerGate.Who.GUEST -> guest.learn(c?.vector, ev?.frames ?: 0)
            else -> {}
        }
        return d
    }

    /** ۲.۳۲.۱: نمایه‌ی ثبت‌شده با موتور این گوشی جور است؟ ([ProfileHealth]) */
    fun profileHealth(): ProfileHealth.Status {
        val raw = prefs.voiceprint
        val p = SpeakerVerify.decode(raw)
        val lib = if (p.engine == SpkEngines.CAMPP) SherpaSpeaker.libAvailable() else true
        val model = if (p.engine == SpkEngines.CAMPP) SherpaSpeaker.isReady(ctx) else SpeakerModelFiles.isReady(ctx)
        return ProfileHealth.check(prefs.speakerVerify, raw, p, lib, model)
    }

    /**
     * ۲.۳۲.۱: یک خط روشن برای «عیب‌یابی صدا»: موتور در حال استفاده (CAM++/Vosk)، کتابخانه و مدل روی گوشی، نمایه (نسخه/موتور/طول
     * بردار/تعداد نمونه) و آستانه‌ها. لاگ ۲.۳۲.۰ این را نداشت و از «score=-0.03» معلوم نبود CAM++ کار می‌کند یا نه.
     */
    /** ۲.۳۲.۱۰ §16/§17: مرزهای پله‌ای و تعداد نمونه‌های یادگرفته، برای خط کوتاه owner-lock */
    fun tierLine(): String = try {
        val p = SpeakerVerify.decode(prefs.voiceprint)
        if (p.isEmpty) "" else if (!SensitiveBar.applies(p.engine)) "tiers: off (engine ${p.engine}; 2.32.9 rules)" else {
            val acc = SpeakerVerify.acceptThreshold(p)
            "tiers: low≥${"%.2f".format(java.util.Locale.US, acc)} sensitive≥${"%.2f".format(java.util.Locale.US, SensitiveBar.bar(ownerHistory(), acc))} learned=${AdaptRule.prune(p.adapted, p.enrolled).size}/${AdaptRule.POOL}"
        }
    } catch (_: Throwable) { "" }

    fun engineLine(): String {
        val raw = prefs.voiceprint
        val p = SpeakerVerify.decode(raw)
        val lib = SherpaSpeaker.libAvailable()
        val camModel = SherpaSpeaker.isReady(ctx)
        val voskModel = SpeakerModelFiles.isReady(ctx)
        val inUse = when {
            !prefs.speakerVerify -> "off (switch)"
            p.isEmpty -> "none (no usable profile)"
            p.engine == SpkEngines.CAMPP -> if (lib && camModel) "CAM++" else "CAM++ unavailable → turns answered unverified"
            else -> if (voskModel) "Vosk (weak fallback)" else "Vosk unavailable → turns answered unverified"
        }
        val cal = if (p.isEmpty) null else SpeakerVerify.calibrate(p)
        val h = profileHealth()
        return "engine=$inUse lib=${if (lib) "loaded" else "missing"} campp-model=${if (camModel) "present" else "absent"} vosk-spk=${if (voskModel) "present" else "absent"} " +
            "profile=v${p.version}/${p.engine}/dim${p.enrolled.firstOrNull()?.size ?: 0}/${p.enrolled.size}+${p.adapted.size} " +
            "accept=${f2(cal?.accept ?: Double.NaN)} reject=${f2(cal?.reject ?: Double.NaN)} loo=${f2(cal?.mean ?: Double.NaN)}±${f2(cal?.sd ?: Double.NaN)}" +
            "${if (!p.isEmpty && SpeakerVerify.weak(p)) " weak" else ""} health=${h.name.lowercase()}${if (h != ProfileHealth.Status.OK) " (${ProfileHealth.why(h)})" else ""}"
    }

    /** بردار صدا برای یک تکه صدا (لحظه‌ی بیدارباش یا جواب آره/نه)؛ null اگر قفل خاموش است */
    private fun quickCheck(pcm: ByteArray): TurnCheck? {
        if (!lockOn() || pcm.size < 3200) return null
        val s = ReplayGuard.pcm16(pcm)
        val p = SpeakerVerify.decode(prefs.voiceprint)
        val e = SpeakerEmbedder.embedFor(ctx, s, p.engine)
        val v = e.vector
        val verdict = when { !e.available -> SpeakerVerify.Verdict.UNAVAILABLE; v == null -> SpeakerVerify.Verdict.UNSURE; else -> null }
        if (verdict != null) return TurnCheck(VoiceTrust.Evidence(verdict, Double.NaN, 0), null, null)
        val sc = SpeakerVerify.score(v!!, p)
        return TurnCheck(VoiceTrust.Evidence(SpeakerVerify.decide(sc, e.frames, p), sc, e.frames), null, v, guest.score(v))
    }

    /**
     * ۲.۳۲.۱۷ §90 (BackgroundClose): صدای پیوسته‌ی یک پنجره‌ی ضبط (که سطحش «پس‌زمینه» به نظر می‌رسد) مال صاحب گوشی است؟
     * فقط با قفل روشن و موتور CAM++ (مرزها روی توزیع CAM++ سنجیده شده‌اند)؛ وگرنه UNKNOWN (ضبط بسته نمی‌شود).
     */
    fun backgroundProbe(pcm: ByteArray): Pair<BackgroundClose.Voice, String> {
        if (!lockOn()) return BackgroundClose.Voice.UNKNOWN to "owner lock off"
        val p = SpeakerVerify.decode(prefs.voiceprint)
        if (p.engine != SpkEngines.CAMPP) return BackgroundClose.Voice.UNKNOWN to "engine ${p.engine}"
        val e = SherpaSpeaker.embedWhole(ctx, ReplayGuard.pcm16(pcm))
        val v = e.vector ?: return BackgroundClose.Voice.UNKNOWN to if (!e.available) "engine unavailable" else "no vector"
        val sc = SpeakerVerify.score(v, p)
        val rej = SpeakerVerify.rejectThreshold(p)
        val acc = SpeakerVerify.acceptThreshold(p)
        // ۲.۳۲.۱۹ §101: بین رد و پذیرش = نامطمئن (دوباره سنجیده می‌شود)، نه «شبیه صاحب گوشی»
        val voice = BackgroundRecheck.voice(sc, pcm.size / 32L, rej, acc, true)
        val why = "score=${f2(sc)} reject=${f2(rej)} accept=${f2(acc)} on the whole ${pcm.size / 32}ms window, ${e.ms}ms"
        AudioDiag.log("owner-lock", "background check: ${voice.name.lowercase()} ($why)")
        return voice to why
    }

    /**
     * ۲.۳۲.۲۳ §109 (OwnerTrack): امتیاز صاحب گوشی برای پنجره‌های کوتاه پشت‌سرهم یک ضبط (کل پنجره، مثل §90). فقط با قفل روشن و موتور CAM++
     * آماده؛ وگرنه null ⇒ رفتار ضبط همان قبلی (قفل خاموش دست نمی‌خورد).
     */
    fun ownerScorer(): OwnerTrack.Scorer? {
        if (!lockOn()) return null
        val p = SpeakerVerify.decode(prefs.voiceprint)
        if (p.isEmpty || p.engine != SpkEngines.CAMPP || !SherpaSpeaker.libAvailable() || !SherpaSpeaker.isReady(ctx)) return null
        val cal = SpeakerVerify.calibrate(p)
        return OwnerTrack.Scorer(cal.accept, cal.reject) { s ->
            val v = SherpaSpeaker.embedWhole(ctx, s).vector
            if (v == null) Double.NaN else SpeakerVerify.score(v, p)
        }
    }

    /**
     * لحظه‌ی شنیدن کلمه‌ی بیدارباش (پیش از بوق و گوی): true یعنی صدا آشکارا مال کس دیگری است → بی‌صدا نادیده.
     * روی رشته‌ی جدا صدا زده می‌شود (حلقه‌ی بیدارباش ادامه دارد).
     */
    fun wakeHitIgnored(pcm: ByteArray, contaminated: Boolean = false): Boolean {
        if (!lockOn()) return false
        val t0 = System.currentTimeMillis()
        val c = try { quickCheck(pcm) } catch (_: Throwable) { null } ?: return false
        val vp = SpeakerVerify.decode(prefs.voiceprint)
        val cal = SpeakerVerify.calibrate(vp)
        val ign = OwnerGate.wakeHitIgnored(true, c.ev.score, c.ev.frames, cal.reject, guest.awaiting(), guest.active(), c.guestScore, vp.params.guestReject, contaminated)
        AudioDiag.log("owner-lock", "wake hit: ${if (ign) "IGNORED (other voice, no beep)" else "continue"} score=${f2(c.ev.score)} frames=${c.ev.frames} reject=${f2(cal.reject)} " +
            "guest=${guest.phase}${if (!c.guestScore.isNaN()) " guestScore=${f2(c.guestScore)}" else ""}${if (contaminated) " audio=playback (not judged here; the command turn is gated)" else ""} (${pcm.size / 32}ms audio, ${System.currentTimeMillis() - t0}ms)")
        return ign
    }

    /**
     * ۲.۳۲.۹ §11: جواب «آره/نه» — تنها جای تصمیم [ConfirmGate.decide]. [sessionVerified]: کار با نوبتِ VERIFIED صاحب گوشی شروع شد؛
     * [contaminated]: صدای خود ولورا (سؤال/آهنگ) در همین ضبط بود.
     */
    fun confirmDecision(pcm: ByteArray, ownerOnly: Boolean, sessionVerified: Boolean, contaminated: Boolean): Pair<ConfirmGate.D, String> {
        if (!lockOn()) return ConfirmGate.D.ACCEPT to "lock off"
        val strict = ownerOnly || guest.active()
        val c = try { quickCheck(pcm) } catch (_: Throwable) { null }
        val cal = SpeakerVerify.calibrate(SpeakerVerify.decode(prefs.voiceprint))
        val d = if (c == null) (ConfirmGate.D.ASK_AGAIN to "no voice check (too little audio)")
            else ConfirmGate.decide(ConfirmGate.In(true, strict, sessionVerified, c.ev.speaker, c.ev.score, c.ev.frames, cal.reject, contaminated, c.guestScore))
        AudioDiag.log("owner-lock", "confirm answer ${d.first} (${d.second}) ownerOnly=$strict sessionVerified=$sessionVerified contaminated=$contaminated ${c?.ev?.describe() ?: "no check"}" +
            "${if (c != null && !c.guestScore.isNaN()) " guestScore=${f2(c.guestScore)}" else ""} reject=${f2(cal.reject)}")
        return d.first to "${d.second} score=${c?.ev?.score?.takeIf { !it.isNaN() }?.let { f2(it) } ?: "—"} frames=${c?.ev?.frames ?: 0}"
    }

    /**
     * ۲.۳۲.۱۱ §21: جواب بله/نه به هر سؤال ولورا که در نوبت عادی رسید — همان [ConfirmGate.decide]، با سنجش همان نوبت (بی سنجش دوباره).
     */
    fun confirmFromTurn(c: TurnCheck?, sessionVerified: Boolean, lowRisk: Boolean): Pair<ConfirmGate.D, String> {
        if (!lockOn()) return ConfirmGate.D.ACCEPT to "lock off"
        val strict = guest.active()
        val cal = SpeakerVerify.calibrate(SpeakerVerify.decode(prefs.voiceprint))
        val ev = c?.ev
        val d = ConfirmGate.decide(ConfirmGate.In(true, strict, sessionVerified, ev?.speaker ?: SpeakerVerify.Verdict.UNSURE, ev?.score ?: Double.NaN, ev?.frames ?: 0,
            cal.reject, c?.contaminated == true, c?.guestScore ?: Double.NaN, lowRisk))
        AudioDiag.log("owner-lock", "yes/no turn ${d.first} (${d.second}) lowRisk=$lowRisk sessionVerified=$sessionVerified ${ev?.describe() ?: "no check"}")
        return d
    }

    /** جواب «آره/نه» برای کار حساس از چه کسی بود؟ true = پذیرفته ([OwnerGate.confirmAccepted]) */
    fun confirmAccepted(pcm: ByteArray, ownerOnly: Boolean): Boolean {
        if (!lockOn()) return true
        val strict = ownerOnly || guest.active()
        val c = try { quickCheck(pcm) } catch (_: Throwable) { null }
        val cal = SpeakerVerify.calibrate(SpeakerVerify.decode(prefs.voiceprint))
        // ۲.۳۲.۷: «سنجیده‌نشده» هرگز صاحب گوشی نیست
        val ok = if (c == null) false else OwnerGate.confirmAccepted(true, strict, c.ev.speaker, c.ev.score, c.ev.frames, cal.reject, c.guestScore)
        AudioDiag.log("owner-lock", "confirm answer ${if (ok) "accepted" else "IGNORED (not the owner)"} ownerOnly=$strict ${c?.ev?.describe() ?: "no check"}" +
            "${if (c != null && !c.guestScore.isNaN()) " guestScore=${f2(c.guestScore)}" else ""} reject=${f2(cal.reject)}")
        return ok
    }

    /** ۲.۳۲: کار حساسِ مهمان که صاحب گوشی با صدا تأیید کرد: تأیید دوم ActionExecutor پرسیده نمی‌شود (یک بار) */
    @Volatile private var ownerApprovedTool: String? = null
    fun consumeOwnerApproval(tool: String): Boolean { if (ownerApprovedTool != tool) return false; ownerApprovedTool = null; return true }

    /** شواهد نوبتی که کار فعلی از آن شروع شد */
    @Volatile var current: VoiceTrust.Evidence = VoiceTrust.TYPED
    /** کاربر در همین کار قفل را باز نکرد: ابزار حساس بعدی دوباره صفحه‌ی قفل را نشان نمی‌دهد */
    @Volatile private var unlockDeclined = false

    fun locked(): Boolean = try { ctx.getSystemService(KeyguardManager::class.java).isDeviceLocked } catch (_: Throwable) { false }

    fun speakerOn() = prefs.speakerVerify && !SpeakerVerify.decode(prefs.voiceprint).isEmpty
    fun enabled() = speakerOn() || prefs.antiReplay

    fun beginTask() { unlockDeclined = false; unlockAskedThisTask = false }
    @Volatile private var unlockAskedThisTask = false

    // ۲.۳۲.۱۰ §16: بهترین امتیاز VERIFIED همین گفت‌وگو و تاریخچه‌ی امتیازهای تمیز صاحب گوشی (فقط عدد، نه صدا)
    @Volatile private var sessionBest = Double.NaN
    @Volatile private var sessionBestAt = 0L
    private val SESSION_BEST_MS = 120_000L
    /** ۲.۳۲.۱۲ §32 (SessionEvidence): شناسه‌ی گفت‌وگوی صوتی جاری و گفت‌وگویی که sessionBest از آن است */
    @Volatile private var sessionId = 0L
    @Volatile private var sessionBestSession = -1L
    /** شروع هر گفت‌وگوی صوتی (بیدارباش، دکمه، میان‌بر): شواهد صدای گفت‌وگوی قبلی برای کار حساس کنار می‌رود */
    fun beginSession() {
        sessionId++
        sessionBest = Double.NaN; sessionBestAt = 0L; sessionBestSession = -1L
        synchronized(sessionVecs) { sessionVecs.clear() }
        sensitiveOkTool = null; sensitiveOkAt = 0L
        AudioDiag.log("owner-lock", "session ${sessionId}: voice evidence of the previous conversation cleared")
    }
    /**
     * ۲.۳۲.۱۳ §37 (ConfirmEvidence): در همین گفت‌وگو (پاک‌شده با [beginSession]) صدای صاحب گوشی تأیید شده است؟ نوبت VERIFIED در پنجره‌ی
     * [SESSION_BEST_MS] یا ALLOW پله‌ی حساس. فقط برای «کار با صاحب گوشی شروع شد» در جواب آره/نه؛ خود جواب هنوز با ConfirmGate سنجیده می‌شود.
     */
    fun sessionOwnerEvidence(now: Long = System.currentTimeMillis()): Boolean =
        !current.guest && (!sessionBestNow(now).isNaN() || (sensitiveOkTool != null && now - sensitiveOkAt in 0..SESSION_BEST_MS))

    private fun sessionBestNow(now: Long): Double =
        if (SessionEvidence.usable(sessionBestAt, sessionBestSession, sessionId, now, SESSION_BEST_MS)) sessionBest else Double.NaN
    /** ۲.۳۲.۱۰ (تنظیم): بردار نوبت جاری و نوبت‌های VERIFIED تمیز همین گفت‌وگو (فقط در حافظه؛ برای «شواهد ترکیبی») */
    @Volatile private var turnVec: FloatArray? = null
    private val sessionVecs = ArrayDeque<Pair<Long, FloatArray>>()
    /** بردار تأییدشده‌ی قبلی (غیر از نوبت جاری) در [SESSION_BEST_MS] */
    private fun prevVerifiedVec(): FloatArray? = synchronized(sessionVecs) {
        val now = System.currentTimeMillis(); val cur = turnVec
        sessionVecs.lastOrNull { (t, v) -> now - t < SESSION_BEST_MS && v !== cur }?.second
    }
    fun ownerHistory(): List<Double> = prefs.ownerScoreHistory.split(',').mapNotNull { it.toDoubleOrNull() }
    private fun noteOwnerScore(x: Double) {
        val h = (ownerHistory() + x).takeLast(40)
        prefs.ownerScoreHistory = h.joinToString(",") { "%.3f".format(java.util.Locale.US, it) }
    }

    /** شروع بررسی یک نوبت صوتی (null اگر هر دو بررسی خاموش‌اند) */
    fun check(scope: CoroutineScope, pcm: ByteArray, wakeTurn: Boolean, clip: ClipAudit.Clip = ClipAudit.CLEAN): Deferred<TurnCheck>? {
        if (!enabled() || pcm.size < 3200) return null
        // لحظه‌ی بیدار شدن (پیش از مکث پخش‌ها) تا ۲۰ ثانیه برای همه‌ی نوبت‌ها؛ نوبت‌های دیگر: همین حالا
        val deviceSpeech = prefs.antiReplay && (WakeEvidence.recentDeviceSpeech() || (!wakeTurn && WakeEvidence.deviceSpeechNow(ctx)))
        return scope.async(Dispatchers.Default) { compute(pcm, deviceSpeech, clip) }
    }

    /** ۲.۳۲.۱۰ §16: امتیاز و بردار صاحب گوشی برای نوبت دوم (کار حساس)؛ NaN/null اگر سنجیده نشد. بردار فقط در حافظه. */
    fun scoreVec(pcm: ByteArray): Pair<Double, FloatArray?> = try {
        if (pcm.size < 3200) Double.NaN to null else compute(pcm, false).let { it.ev.score to it.vector }
    } catch (_: Throwable) { Double.NaN to null }

    private fun compute(pcm: ByteArray, deviceSpeech: Boolean, clip: ClipAudit.Clip = ClipAudit.CLEAN): TurnCheck {
        val s = ReplayGuard.pcm16(pcm)
        // ۲.۳۲.۲: بردار صدا فقط از بخش تمیز (بعد از توقف پخش؛ هیچ‌چیز از حرفِ وسط صدای خود ولورا)
        val clean = if (clip.whole) ShortArray(0) else if (clip.cleanFromBytes > 0) s.copyOfRange((clip.cleanFromBytes / 2).coerceAtMost(s.size), s.size) else s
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
        var seenFrames = -1
        if (speakerOn()) {
            val p = SpeakerVerify.decode(prefs.voiceprint)
            val e = if (clean.size >= 1600) SpeakerEmbedder.embedFor(ctx, clean, p.engine) else SpeakerEmbedder.Emb(null, 0, SpeakerEmbedder.engineReady(ctx, p.engine), 0)
            seenFrames = e.frames
            ms = e.ms
            verdict = when {
                !e.available -> SpeakerVerify.Verdict.UNAVAILABLE
                e.vector == null -> SpeakerVerify.Verdict.UNSURE
                else -> { vec = e.vector; frames = e.frames; score = SpeakerVerify.score(e.vector, p); SpeakerVerify.decide(score, e.frames, p) }
            }
        }
        val dirty0 = clip.whole || (clip.partial && frames < ClipAudit.MIN_CLEAN_FRAMES)
        var ownOnly = false
        var mixed = false
        if (speakerOn() && verdict != SpeakerVerify.Verdict.UNAVAILABLE) {
            val p = SpeakerVerify.decode(prefs.voiceprint)
            // ۲.۳۲.۸: آلوده فقط به آهنگ خود ولورا (مرجع پخش زنده): کل صدا سنجیده می‌شود؛ فقط «پذیرش» از آن قبول است (OwnerGate)
            if (dirty0 && clip.ownPlaybackOnly && s.size >= 1600) {
                val e = SpeakerEmbedder.embedFor(ctx, s, p.engine)
                if (e.available && e.vector != null) {
                    val sc = SpeakerVerify.score(e.vector, p)
                    val vd = SpeakerVerify.decide(sc, e.frames, p)
                    AudioDiag.log("owner-lock", "own-playback clip: whole clip scored ${"%.2f".format(java.util.Locale.US, sc)} frames=${e.frames} → ${vd.name.lowercase()} (only a VERIFIED score counts; Velora's own music can only lower it)")
                    if (vd == SpeakerVerify.Verdict.VERIFIED) { verdict = vd; score = sc; frames = e.frames; ownOnly = true }
                }
            }
            // ۲.۳۲.۸: «رد» روی صدای بلند: دو نیمه جدا؛ اگر یکی ≥ مرز رد، صدا آمیخته است (صاحب گوشی + صدای دیگر/تلویزیون) ⇒ نه «آشکارا دیگری»
            if (!dirty0 && verdict == SpeakerVerify.Verdict.REJECTED && frames >= 2 * OwnerGate.CLEAR_OTHER_FRAMES) {
                val mid = SpeechSpan.halfSplit(clean)
                if (mid > 1600 && clean.size - mid > 1600) {
                    val rej = SpeakerVerify.rejectThreshold(p)
                    val halves = listOf(clean.copyOfRange(0, mid), clean.copyOfRange(mid, clean.size)).map { h ->
                        SpeakerEmbedder.embedFor(ctx, h, p.engine).let { e -> if (e.vector != null) SpeakerVerify.score(e.vector, p) else Double.NaN } }
                    mixed = halves.any { !it.isNaN() && it >= rej }
                    AudioDiag.log("owner-lock", "long rejected clip: halves ${halves.joinToString("/") { if (it.isNaN()) "—" else "%.2f".format(java.util.Locale.US, it) }} reject=${"%.2f".format(java.util.Locale.US, rej)} → ${if (mixed) "mixed (not 'clearly other')" else "consistent"}")
                }
            }
            // ۲.۳۲.۲۳ §111 (MixedOwner): صدای آمیخته ⇒ پنجره‌های ۱٫۵ ثانیه‌ای جدا سنجیده می‌شوند؛ اگر صاحب گوشی نوبت را باز کرد، فقط بخش او
            if (mixed && p.engine == SpkEngines.CAMPP) {
                val w = MixedOwner.WINDOW_MS * 16
                val n = minOf(clean.size / w, MixedOwner.MAX_WINDOWS)
                val acc = SpeakerVerify.acceptThreshold(p)
                val scores = (0 until n).map { i -> SherpaSpeaker.embedWhole(ctx, clean.copyOfRange(i * w, (i + 1) * w)).vector?.let { SpeakerVerify.score(it, p) } ?: Double.NaN }
                val pick = MixedOwner.decide(scores, acc)
                var outcome = "whole-clip verdict kept"
                if (pick.use) {
                    val part = ShortArray(pick.windows.size * w)
                    pick.windows.forEachIndexed { k, i -> System.arraycopy(clean, i * w, part, k * w, w) }
                    val e = SherpaSpeaker.embedWhole(ctx, part)
                    if (e.vector != null) {
                        val sc = SpeakerVerify.score(e.vector, p)
                        val vd = SpeakerVerify.decide(sc, e.frames, p)
                        outcome = "owner part ${part.size / 16}ms scored ${"%.2f".format(java.util.Locale.US, sc)} → ${vd.name.lowercase()}"
                        if (vd == SpeakerVerify.Verdict.VERIFIED) { verdict = vd; score = sc; frames = e.frames; vec = e.vector }
                    }
                }
                AudioDiag.log("owner-lock", "mixed clip (§111): windows ${scores.joinToString("/") { if (it.isNaN()) "—" else "%.2f".format(java.util.Locale.US, it) }} accept=${"%.2f".format(java.util.Locale.US, acc)} → ${pick.why}; $outcome")
            }
        }
        val ev = VoiceTrust.Evidence(verdict, score, frames, replay, replayScore)
        val offWhy = if (verdict == SpeakerVerify.Verdict.OFF) SpeakerVerify.decode(prefs.voiceprint).let { p -> SpeakerVerify.offReason(prefs.speakerVerify, !p.isEmpty, SpeakerEmbedder.engineReady(ctx, p.engine)) } else null
        val noVec = if (speakerOn() && vec == null && verdict == SpeakerVerify.Verdict.UNSURE) " (no x-vector: too little speech, checkSpeech=${seenFrames * 10}ms)" else ""
        AudioDiag.log("security", "turn check: ${ev.describe()}${if (offWhy != null) " ($offWhy)" else ""}$noVec lowBand=${"%.1f".format(java.util.Locale.US, ReplayGuard.lowBandDb(s))}dB " +
            "(${pcm.size / 32}ms audio, spk compute ${ms}ms${if (speakerOn()) SpeakerVerify.decode(prefs.voiceprint).let { p -> ", thr=${"%.2f".format(java.util.Locale.US, SpeakerVerify.acceptThreshold(p))} reject<${"%.2f".format(java.util.Locale.US, SpeakerVerify.rejectThreshold(p))}${if (SpeakerVerify.weak(p)) " weakProfile" else ""}" } else ""})")
        val gs = guest.score(vec)
        if (!gs.isNaN()) AudioDiag.log("owner-lock", "guest score ${f2(gs)} (guest left ${guest.remainingMs() / 1000}s)")
        val dirty = dirty0
        if (clip.whole || clip.partial) AudioDiag.log("owner-lock", "clip audit: ${clip.why} → ${if (clip.whole) "not scored" else "scored ${(s.size - clean.size) / 16}ms later (clean part ${clean.size / 16}ms)"}${if (dirty) " → contaminated (never 'other voice')" else ""}${if (ownOnly) "; whole clip verified over own playback" else ""}")
        return TurnCheck(ev, print, vec, gs, contaminated = dirty, clipWhy = clip.why, ownPlaybackOnly = ownOnly, mixed = mixed, lowBandDb = ReplayGuard.lowBandDb(s), snrDb = ClipSnr.db(s), voicedFrames = seenFrames)
    }

    /** نتیجه‌ی بررسی (حداکثر [timeoutMs]؛ دیر شد = نامطمئن، نه رد) */
    suspend fun await(d: Deferred<TurnCheck>?, timeoutMs: Long = 2500): TurnCheck? {
        if (d == null) return null
        // ۲.۳۲: با قفل روشن نتیجه لازم است (بی آن نوبت نادیده می‌ماند): کمی بیشتر صبر
        val limit = if (lockOn()) maxOf(timeoutMs, 4500L) else timeoutMs
        return try { withTimeoutOrNull(limit) { d.await() } ?: run {
            AudioDiag.log("security", "turn check not ready after ${limit}ms → unsure (not rejected)")
            TurnCheck(VoiceTrust.Evidence(if (speakerOn()) SpeakerVerify.Verdict.UNSURE else SpeakerVerify.Verdict.OFF), null, null)
        } } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
    }

    /** ۲.۲۸.۱: نمونه‌ی صدای فعلی ضعیف است؟ */
    fun weakProfile(): Boolean = speakerOn() && SpeakerVerify.weak(SpeakerVerify.decode(prefs.voiceprint))

    /** ۲.۲۸.۱: [VoiceTrust.softenWeak] روی نتیجه‌ی بررسی نوبت */
    fun soften(c: TurnCheck?, wakeTurn: Boolean, inSession: Boolean): TurnCheck? {
        if (c == null) return null
        // ۲.۳۲: با قفل صدای صاحب گوشی، OwnerGate تصمیم می‌گیرد (ادامه‌ی کوتاه صاحب گوشی پذیرفته است)
        if (lockOn()) return c
        val ev = VoiceTrust.softenWeak(c.ev, weakProfile(), wakeTurn, inSession)
        if (ev === c.ev) return c
        AudioDiag.log("security", "turn kept: speaker REJECTED softened to UNSURE (weak profile, follow-up in active session; sensitive actions still gated) ${ev.describe()}")
        return TurnCheck(ev, c.print, c.vector, c.guestScore, c.contaminated, c.clipWhy, c.ownPlaybackOnly, c.mixed, c.lowBandDb, c.snrDb, c.voicedFrames)
    }

    /** نوبت پذیرفته شد و کار با آن شروع می‌شود */
    fun accept(c: TurnCheck?, guestTurn: Boolean = false, ownerAccepted: Boolean = false) {
        if (c == null) { current = VoiceTrust.Evidence(if (speakerOn()) SpeakerVerify.Verdict.UNAVAILABLE else SpeakerVerify.Verdict.OFF, guest = guestTurn); lastClean = !speakerOn(); return }
        current = VoiceTrust.ownerSessionEvidence(c.ev, ownerAccepted).copy(guest = guestTurn)
        lastClean = !c.contaminated && c.clipWhy.isEmpty()
        if (guestTurn) { c.print?.let { if (c.ev.replay != VoiceTrust.Replay.DUPLICATE) ReplayStore.add(ctx, it) }; return }
        c.print?.let { if (c.ev.replay != VoiceTrust.Replay.DUPLICATE) ReplayStore.add(ctx, it) }
        val v = c.vector
        // ۲.۳۲.۹ RuntimeVoiceHealth: امتیاز نوبت‌های تمیز صاحب گوشی (نه مهمان) برای پیشنهاد ثبت دوباره
        turnVec = if (ownerAccepted) v else null
        if (ownerAccepted && v != null && c.ev.speaker == SpeakerVerify.Verdict.VERIFIED && !c.contaminated && c.clipWhy.isEmpty())
            synchronized(sessionVecs) { sessionVecs.addLast(System.currentTimeMillis() to v); while (sessionVecs.size > 4) sessionVecs.removeFirst() }
        if (ownerAccepted && c.ev.speaker == SpeakerVerify.Verdict.VERIFIED && !c.ev.score.isNaN()) {
            if (sessionBestNow(System.currentTimeMillis()).isNaN() || c.ev.score > sessionBest) { sessionBest = c.ev.score; sessionBestAt = System.currentTimeMillis(); sessionBestSession = sessionId }
            if (!c.contaminated && c.clipWhy.isEmpty() && c.ev.frames >= SpeakerVerify.MIN_FRAMES) noteOwnerScore(c.ev.score)
        }
        if (ownerAccepted && speakerOn() && !c.contaminated && c.ev.frames >= SpeakerVerify.MIN_FRAMES && !c.ev.score.isNaN()) synchronized(ownerScores) {
            ownerScores.addLast(c.ev.score); while (ownerScores.size > RuntimeVoiceHealth.WINDOW) ownerScores.removeFirst()
            val acc = SpeakerVerify.acceptThreshold(SpeakerVerify.decode(prefs.voiceprint))
            if (RuntimeVoiceHealth.suggestReenroll(ownerScores.toList(), acc)) {
                AudioDiag.log("owner-lock", "profile health: median of the owner's last ${ownerScores.size} clean scores ${"%.2f".format(java.util.Locale.US, RuntimeVoiceHealth.median(ownerScores.toList()))} is within ${RuntimeVoiceHealth.NEAR} of accept ${"%.2f".format(java.util.Locale.US, acc)} → re-enroll suggested")
                reenrollSuggested = true; ownerScores.clear()
            }
        }
        if (v != null && speakerOn()) {
            val p = SpeakerVerify.decode(prefs.voiceprint)
            if (!SensitiveBar.applies(p.engine)) {
                // ۲.۳۲.۱۰ (بازبینی c): AdaptRule و مرز کار حساس روی توزیع CAM++ سنجیده شده‌اند؛ Vosk همان قاعده‌ی ۲.۳۲.۹
                if (SpeakerVerify.shouldAdapt(c.ev.score, c.ev.frames, p, unlocked = !locked(), guestActive = guest.active() || guest.awaiting(), clean = !c.contaminated && c.clipWhy.isEmpty())) {
                    prefs.voiceprint = SpeakerVerify.encode(SpeakerVerify.adapt(p, v))
                    AudioDiag.log("security", "voiceprint adapted from a clean runtime turn (${p.engine}, 2.32.9 rule; ${minOf(p.adapted.size + 1, SpeakerVerify.ADAPT_MAX)} adaptive samples, score ${"%.2f".format(java.util.Locale.US, c.ev.score)}, ${c.ev.frames} frames)")
                }
                return
            }
            // ۲.۳۲.۱۰ §17 (AdaptRule): فقط بردار؛ لنگرهای ثبت ثابت؛ مرز کار حساس + ۰٫۰۵؛ هم‌خوان با لنگرها؛ سقف روزانه؛ استخر ۱۲
            val acc = SpeakerVerify.acceptThreshold(p)
            val bar = SensitiveBar.bar(ownerHistory(), acc)
            val pruned = AdaptRule.prune(p.adapted, p.enrolled)
            val prunedAny = pruned.size != p.adapted.size
            if (prunedAny) AudioDiag.log("security", "voiceprint pool: ${p.adapted.size - pruned.size} learned sample(s) disagreed with the enrolment anchors → removed")
            val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
            val today = prefs.adaptDay.split(':').let { if (it.size == 2 && it[0] == day) it[1].toIntOrNull() ?: 0 else 0 }
            val anchor = SpeakerVerify.fused(v, p.enrolled)
            val weakest = pruned.minOfOrNull { SpeakerVerify.fused(it, p.enrolled) } ?: Double.NaN
            val d = AdaptRule.decide(AdaptRule.In(c.ev.score, anchor, c.ev.frames, !c.contaminated && c.clipWhy.isEmpty(), c.snrDb, current.speaker == SpeakerVerify.Verdict.VERIFIED,
                ownerAccepted, guest.active() || guest.awaiting(), !locked(), today, pruned.size, weakest, bar))
            val next = AdaptRule.apply(pruned, p.enrolled, v, d.d)
            if (d.d != AdaptRule.D.SKIP) prefs.adaptDay = "$day:${today + 1}"
            // ۲.۳۲.۱۰ (بازبینی b): نمایه‌ی صدا فقط وقتی واقعاً عوض شد نوشته می‌شود (نه هر نوبت؛ apply/prune همیشه فهرست تازه می‌سازند)
            if (AdaptRule.changed(d.d, prunedAny)) prefs.voiceprint = SpeakerVerify.encode(SpeakerVerify.Profile(p.enrolled, next, p.version, p.engine))
            learnedCount = next.size
            AudioDiag.log("security", "voiceprint learn: ${d.d.name.lowercase()} (${d.why}) score=${"%.2f".format(java.util.Locale.US, c.ev.score)} anchors=${"%.2f".format(java.util.Locale.US, anchor)} bar=${"%.2f".format(java.util.Locale.US, bar)} learned=${next.size}/${AdaptRule.POOL} today=${today + if (d.d != AdaptRule.D.SKIP) 1 else 0}/${AdaptRule.PER_DAY}${if (AdaptRule.changed(d.d, prunedAny)) " (profile saved)" else ""}")
        }
    }

    /** ۲.۳۲.۱۰ §17: تعداد نمونه‌های یادگرفته (برای خط کوتاه owner-lock) */
    @Volatile var learnedCount = -1
        private set

    fun typed() { current = VoiceTrust.TYPED; lastClean = true }

    @Volatile private var sensitiveOkTool: String? = null
    @Volatile private var sensitiveOkAt = 0L

    /**
     * ۲.۳۲.۱۱ §20: صدای همین درخواست برای [tool] کافی است (بی «زنگ بزنم؟»): تایپ خود صاحب گوشی، یا قفل روشن و پله‌ی حساس همین الان ALLOW داد
     * (CAM++)، یا موتور بی پله‌ی حساس و نوبت VERIFIED. قفل خاموش ⇒ false (صدایی سنجیده نشده؛ تأیید می‌ماند). مهمان ⇒ false.
     */
    fun voiceOkFor(tool: String): Boolean {
        if (current.guest) return false
        if (current.typed) return true
        if (!lockOn()) return false
        val p = SpeakerVerify.decode(prefs.voiceprint)
        if (!p.isEmpty && SensitiveBar.applies(p.engine)) return (sensitiveOkTool == tool && System.currentTimeMillis() - sensitiveOkAt < 60_000L) || sensitiveVoiceNow(p)
        return current.speaker == SpeakerVerify.Verdict.VERIFIED
    }

    /**
     * ۲.۳۲.۱۲ §28: صدای همین گفت‌وگو الان از مرز کار حساس می‌گذرد؟ (همان OwnerGate.forAction، بی «یه بار دیگه بگو»). برای تپ «ارسال»
     * در پیام‌رسان که مدل risk نگذاشته بود و پله‌ی حساس پیش از آن اجرا نشد (لاگ ۲.۳۲.۱۱ خط ۳۴۵–۳۵۸).
     */
    private fun sensitiveVoiceNow(p: SpeakerVerify.Profile): Boolean {
        if (current.guest || current.scheduled) return false
        val acc = SpeakerVerify.acceptThreshold(p)
        val bar = SensitiveBar.bar(ownerHistory(), acc)
        val cont = VoiceCombine.mean(listOf(prevVerifiedVec(), turnVec))?.let { SpeakerVerify.score(it, p) } ?: Double.NaN
        val d = OwnerGate.forAction(OwnerGate.ActionIn(lockOn(), current.typed, RiskTier.T.SENSITIVE, current.score, sessionBestNow(System.currentTimeMillis()), bar, acc, continuity = cont))
        return d.first == OwnerGate.ActionD.ALLOW
    }

    /** ۲.۳۲.۱۲ §28: صدای کافی برای هر ابزار حساسِ همین کار (تپ ارسال، اشتراک) */
    fun voiceOkNow(): Boolean {
        if (current.guest) return false
        if (current.typed) return true
        if (!lockOn()) return false
        val p = SpeakerVerify.decode(prefs.voiceprint)
        if (!p.isEmpty && SensitiveBar.applies(p.engine)) return (sensitiveOkTool != null && System.currentTimeMillis() - sensitiveOkAt < 120_000L) || sensitiveVoiceNow(p)
        return current.speaker == SpeakerVerify.Verdict.VERIFIED
    }

    private val ownerScores = ArrayDeque<Double>()
    @Volatile private var reenrollSuggested = false
    /** ۲.۳۲.۹: یک بار true وقتی ProfileHealth ثبت دوباره را پیشنهاد کرد */
    fun takeReenrollSuggestion(): Boolean { val r = reenrollSuggested; reenrollSuggested = false; return r }

    /** ۲.۳۲.۴: صدای نوبت پذیرفته‌شده تمیز بود (نه روی آهنگ/وسط حرف ولورا) — برای یادگیری سبک/حافظه (StyleMirror.mayLearn) */
    @Volatile var lastClean = true
        private set

    fun restricted() = VoiceTrust.restricted(locked(), current)

    fun hint(): String = listOf(if (restricted()) LockTier.modelHint(prefs.lockStrict) else "", if (current.guest) GuestPolicy.MODEL_HINT else "").filter { it.isNotBlank() }.joinToString("\n")

    /**
     * پیش از هر ابزار: null = آزاد؛ وگرنه متن نتیجه برای مدل ([LockTier.LOCKED_RESULT]).
     * کار حساس روی گوشیِ قفل → گفته می‌شود و صفحه‌ی باز کردن قفل نشان داده می‌شود؛ بعد از باز شدن ادامه می‌دهد.
     */
    suspend fun gate(tool: String, args: org.json.JSONObject?): String? {
        val kind = args?.optString("kind").orEmpty(); val action = args?.optString("action").orEmpty()
        // ۲.۳۲: درخواست مهمان — فقط کارهای بی‌خطر؛ کار حساس با تأیید صوتی صاحب گوشی؛ صفحه/تنظیمات/حافظه هرگز
        if (current.guest && !current.typed) {
            when (GuestPolicy.rule(tool, kind)) {
                GuestPolicy.Rule.DENY -> { AudioDiag.log("owner-lock", "guest asked for $tool → denied (owner only)"); return GuestPolicy.DENIED_RESULT }
                GuestPolicy.Rule.OWNER_CONFIRM -> {
                    val (text, spoken) = GuestPolicy.ownerQuestion(tool, args?.optString("who").orEmpty())
                    AudioDiag.log("owner-lock", "guest asked for $tool → asking the owner by voice")
                    val ok = try { AgentService.instance?.overlay?.askConfirmation(text, spoken, SafetyGuard.Risk.NONE, "تأیید صاحب گوشی", "", ownerOnly = true) ?: false } catch (e: CancellationException) { throw e } catch (_: Throwable) { false }
                    AudioDiag.log("owner-lock", "owner ${if (ok) "approved" else "did not approve"} guest's $tool")
                    if (!ok) return GuestPolicy.REFUSED_RESULT
                    ownerApprovedTool = tool
                }
                GuestPolicy.Rule.ALLOW -> {}
            }
        }
        // ۲.۳۲.۱۰ §16: پذیرش پله‌ای (OwnerGate.forAction) — کار حساس مرز بالاتر، پیوستگی، یا یک «یه بار دیگه بگو» با شواهد ترکیبی
        if (!current.guest && !current.scheduled) {
            val risk = RiskTier.of(tool, args?.optString("risk").orEmpty(), args?.optString("name").orEmpty() + " " + args?.optString("app").orEmpty())
            val p = SpeakerVerify.decode(prefs.voiceprint)
            if (risk == RiskTier.T.SENSITIVE && !p.isEmpty && SensitiveBar.applies(p.engine)) {
                val acc = SpeakerVerify.acceptThreshold(p)
                val bar = SensitiveBar.bar(ownerHistory(), acc)
                val sb = sessionBestNow(System.currentTimeMillis())
                val cur = turnVec
                val cont = VoiceCombine.mean(listOf(prevVerifiedVec(), cur))?.let { SpeakerVerify.score(it, p) } ?: Double.NaN
                val base = OwnerGate.ActionIn(lockOn(), current.typed, risk, current.score, sb, bar, acc, continuity = cont)
                var d = OwnerGate.forAction(base)
                if (d.first == OwnerGate.ActionD.ASK_SECOND) {
                    AudioDiag.log("owner-lock", "tier sensitive $tool: ${d.second}")
                    AgentService.instance?.speaker?.log("owner-lock: tier=sensitive tool=$tool bar=${"%.2f".format(java.util.Locale.US, bar)} accept=${"%.2f".format(java.util.Locale.US, acc)} → second utterance")
                    val r = try { AgentService.instance?.secondUtterance() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                    val comb = VoiceCombine.mean(listOf(cur, r?.vector))?.let { SpeakerVerify.score(it, p) } ?: Double.NaN
                    d = OwnerGate.forAction(base.copy(second = r?.score ?: Double.NaN, combined = comb, secondCancelled = r?.cancelled == true))
                    if (d.first == OwnerGate.ActionD.ALLOW) { sessionBest = maxOf(if (sb.isNaN()) 0.0 else sb, bar); sessionBestAt = System.currentTimeMillis(); sessionBestSession = sessionId }
                }
                if (d.first == OwnerGate.ActionD.ALLOW) { sensitiveOkTool = tool; sensitiveOkAt = System.currentTimeMillis() }
                AgentService.instance?.speaker?.log("owner-lock: tier=sensitive tool=$tool ${d.first.name} (${d.second}) bar=${"%.2f".format(java.util.Locale.US, bar)} accept=${"%.2f".format(java.util.Locale.US, acc)} history=${ownerHistory().size}")
                if (d.first == OwnerGate.ActionD.DENY) return if (d.second.contains("cancelled")) OwnerGate.SENSITIVE_CANCELLED else OwnerGate.SENSITIVE_DENIED
            }
        }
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
            AgentService.instance?.notifyStep(LockedPath.UNLOCK_TEXT)
            // ۲.۳۲.۱۰ §14: یک جمله برای همه‌ی کارهای قفل؛ یک بار در هر کار (unlockDeclined)
            if (!unlockAskedThisTask) sp.speak(LockedPath.UNLOCK_SPOKEN)
            unlockAskedThisTask = true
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
