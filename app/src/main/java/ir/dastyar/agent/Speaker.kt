package ir.dastyar.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * صدای ولورا.
 * فقط Gemini Live (gemini-4-live، بعد gemini-3.1-flash-live-preview، بعد gemini-2.5-flash-native-audio-latest) با صدای
 * انتخابی کاربر. Gemini TTS و گوینده‌ی مایکروسافت (Edge) حذف شدند. اگر Live جواب نداد: صدای آفلاین گوشی تا آخر همان گفت‌وگو
 * (و اگر گوشی فارسی ندارد، جواب فقط نوشته می‌شود).
 */
class Speaker(context: Context, private val prefs: Prefs) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + DastyarApp.safeHandler("Speaker"))
    private var job: Job? = null
    private var track: AudioTrack? = null

    // ───── گزارش عیب‌یابی صدا (در تنظیمات قابل کپی است)
    private val diag = ArrayDeque<String>()
    fun log(msg: String) {
        val line = java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(java.util.Date()) + " " + msg
        synchronized(diag) { diag.addLast(line); while (diag.size > DIAG_LINES) diag.removeFirst() }
        AudioDiag.log("app", msg)
        // logcat فقط در نسخه‌ی debug (نسخه‌ی release هیچ چیزی در logcat نمی‌نویسد)
        if (BuildConfig.DEBUG) android.util.Log.d("VeloraTTS", msg)
    }
    fun diagnostics(): String {
        val am = appContext.getSystemService(android.media.AudioManager::class.java)
        val head = "volume media=${am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}, " +
            "engine=${profile().engine} (now ${currentEngine()}, session=${lock.inSession}), liveModel=${prefs.liveModel}, voice=${profile().ttsVoice}, systemVoice=$sessionSystemVoice, systemFa=$languageAvailable, lastError=$lastError\n"
        val usage = try { ModelQuota.usageLine(prefs.memKV().get(ModelQuota.K_USAGE), ModelQuota.pacificDay(System.currentTimeMillis())) + "\n" } catch (_: Exception) { "" }
        return head + usage + synchronized(diag) { diag.joinToString("\n") }
    }

    /** اگر صدای مدیا صفر است، صدا شنیده نمی‌شود: تا نصف زیادش کن و خبر بده. */
    private fun ensureVolume() {
        try {
            val am = appContext.getSystemService(android.media.AudioManager::class.java)
            val st = android.media.AudioManager.STREAM_MUSIC
            val v = am.getStreamVolume(st); val max = am.getStreamMaxVolume(st)
            if (v <= max / 8) {
                am.setStreamVolume(st, (max * 0.5).toInt().coerceAtLeast(1), android.media.AudioManager.FLAG_SHOW_UI)
                log("media volume was $v/$max → raised")
                scope.launch { android.widget.Toast.makeText(appContext, "صدای مدیا خیلی کم بود؛ زیادش کردم تا صدای ولورا شنیده شود.", android.widget.Toast.LENGTH_LONG).show() }
            }
        } catch (e: Exception) { log("volume check failed: ${e.message}") }
    }

    /** وضعیت گفتن، برای انیمیشن گوی. */
    val speakingListeners = mutableSetOf<(Boolean) -> Unit>()
    @Volatile var isSpeaking = false
        private set

    /** سقف زمانی جمله‌ی فعلی (SpeakWatchdog) */
    @Volatile private var speakDeadline = 0L
    /** «در حال گفتن» بیش از حد طول کشیده (پخش گیر کرده)؟ */
    fun overdue(): Boolean = SpeakWatchdog.overdue(System.currentTimeMillis(), speakDeadline, isSpeaking)

    /**
     * پخش گیر کرده بود (watchdog): صدا قطع می‌شود و موتوری که گیر کرد برای بقیه‌ی گفت‌وگو کنار می‌رود
     * (یک بار پایین رفتن، طبق قانون صدای یکدست) تا جمله‌ی بعد دوباره گیر نکند.
     */
    fun recoverStall() {
        val e = currentEngine()
        log("watchdog: speaking overdue on $e → stop")
        if (e != "system") lockFallback(e, "playback stalled")
        halt()
    }

    private fun setSpeaking(v: Boolean) {
        if (!v) AudioCapture.ownPlaybackEndedAt = System.currentTimeMillis()
        if (isSpeaking == v) return
        isSpeaking = v
        scope.launch { speakingListeners.toList().forEach { it(v) } }
    }

    // ───── موتور گوشی
    private var sysReady = false
    @Volatile private var sysUtterance: String? = null
    var languageAvailable = true
        private set
    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        sysReady = status == TextToSpeech.SUCCESS
        if (sysReady) applyLanguage()
    }.apply {
        // فقط رویدادهای جمله‌ی فعلی؛ onStart دیرهنگامِ جمله‌ی قطع‌شده دیگر isSpeaking را برای همیشه روشن نمی‌گذارد (onStop هم بود که صدا زده نمی‌شد)
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { if (id != null && id == sysUtterance) setSpeaking(true) }
            override fun onDone(id: String?) { if (id == sysUtterance) { sysUtterance = null; setSpeaking(false) } }
            override fun onStop(id: String?, interrupted: Boolean) { if (id == sysUtterance) { sysUtterance = null; setSpeaking(false) } }
            @Deprecated("") override fun onError(id: String?) { if (id == sysUtterance) { sysUtterance = null; setSpeaking(false) } }
        })
    }

    fun applyLanguage() {
        if (!sysReady) return
        val p = profile()
        val loc = if (p.language.startsWith("fa")) Locale("fa", "IR") else Locale.US
        val r = tts.setLanguage(loc)
        languageAvailable = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
        tts.setSpeechRate(p.rate)
    }

    private fun clean(text: String) = text.replace(Regex("[\\p{So}\\p{Cn}*_#`]"), " ").trim()

    // ───── صدای ثابت (VoiceLock: فقط Live → صدای آفلاین گوشی)
    // در هر گفت‌وگو یا کار: تنظیمات صدا یک‌بار عکس گرفته می‌شود، موتور فقط یک‌بار پایین می‌رود و برنمی‌گردد،
    // و مدل Live و صدای گوشی ثابت می‌ماند (جزئیات در VoiceLock.kt).

    private val lock = VoiceLock()
    @Volatile private var sessionProfile: VoiceProfile? = null
    /** صدای گوشیِ انتخاب‌شده برای این گفت‌وگو (اسم)؛ null یعنی هنوز انتخاب نشده */
    @Volatile private var sessionSystemVoice: String? = null
    @Volatile private var warnedNoFa = false

    private fun snapshot() = VoiceProfile(prefs.ttsEngine, prefs.ttsVoice, prefs.language, prefs.speechRate)
    /** تنظیمات صدای فعلی: داخل گفت‌وگو همان عکس شروع، بیرون از آن تازه. */
    private fun profile(): VoiceProfile = sessionProfile ?: snapshot()

    /** فقط Live؛ بدون کلید API مستقیم صدای آفلاین گوشی. */
    private fun primaryEngine(): String = if (prefs.apiKey.isBlank()) "system" else VoiceLock.speechEngine(profile().engine)

    /** موتوری که الان باید حرف بزند. */
    private fun currentEngine(): String = lock.current(primaryEngine())

    /** ۲.۲۴: صدای فعلی PCM خودمان است (Live) و مرجع حذف پژواک گفت‌وگوی هم‌زمان در دست است */
    fun streamsPcm(): Boolean = try { currentEngine() == "live" } catch (_: Exception) { false }

    private fun lockFallback(failed: String, why: String, hard: Boolean = false): String {
        val next = lock.failed(failed, if (hard) VoiceLock.HARD_FAIL_MS else 0L) ?: "system"
        log("voice locked to $next (${if (lock.inSession) "until end of conversation" else "for ${FALLBACK_COOLDOWN_MS / 60_000} min"}" +
            "${if (hard) "; hard failure → new conversations skip Live for ${VoiceLock.HARD_FAIL_MS / 1000}s" else ""}): $why")
        return next
    }

    /** شروع گفت‌وگوی صوتی یا یک کار: از این‌جا تا endSession متناظر صدا عوض نمی‌شود (تودرتو شمرده می‌شود). */
    fun beginSession() {
        if (lock.begin()) {
            if (lock.hardLocked) log("voice: Live failed hard moments ago (403/offline) → this conversation starts on the phone voice")
            sessionProfile = snapshot()
            sessionSystemVoice = null
            warnedNoFa = false
            primarySpoke = false; noticeGiven = false
            if (primaryEngine() == "live") live.beginSession(sessionProfile!!.ttsVoice)
        }
    }

    fun endSession() {
        if (lock.end()) {
            sessionProfile = null
            sessionSystemVoice = null
            if (liveLazy.isInitialized()) live.endSession()
        }
    }

    private fun wantFemale(p: VoiceProfile = profile()): Boolean = Prefs.isFemale(p.ttsVoice)

    /** متن را می‌خواند؛ onDone بعد از تمام شدن صدا صدا زده می‌شود. */
    /** لایه‌ی دوم ضد تکرار (SpeechDedupe.kt) */
    private val dedupe = SpeechDedupe()
    /** موتور اصلی در این گفت‌وگو دست‌کم یک جمله گفته (برای اعلام کوتاهِ عوض شدن صدا) */
    @Volatile private var primarySpoke = false
    @Volatile private var noticeGiven = false

    fun speak(text: String, onDone: (() -> Unit)? = null) = speakImpl(text, onDone, force = false)

    /**
     * ۲.۳۰: جمله با لحن ([Tone]) و متن گفتاریِ جدا از نمایش ([SpeechPrep]: تلفظ، اعداد، واژه‌های لاتین، واژه‌نامه‌ی کاربر).
     * گوینده همان گوینده‌ی قفل‌شده‌ی گفت‌وگو می‌ماند؛ فقط حالت گفتن (Live: خودش از معنی، بی یادداشت متنی؛ گوشی: زیر و بمی/سرعت).
     */
    fun speak(text: String, tone: Tone?, onDone: (() -> Unit)? = null) = speakImpl(text, onDone, force = false, tone = tone)

    /** متن گفتاری (گفت‌وگوی طبیعی روشن): همان متن نمایش با تلفظ درست؛ خطا ⇒ همان متن */
    private fun spokenForm(t: String): String = if (!prefs.naturalTalk) t else try { SpeechPrep.prepare(t, PronunciationDict.decode(prefs.pronunciationDict)) } catch (_: Throwable) { t }

    /**
     * ۲.۲۹.۱: پیش‌نمایش صدا در تنظیمات (انتخاب صدا/«تست صدا»). لاگ ۲.۲۸.۲ (۲۱:۴۱:۵۰، ۲۱:۴۱:۵۶، ۲۱:۴۱:۵۸): «duplicate skipped (47 chars)»
     * — همان جمله‌ی تست با صدای تازه‌انتخاب‌شده دور ریخته می‌شد چون جمله‌ی تست صدای قبلی هنوز پخش می‌شد؛ کاربر صدای قبلی را می‌شنید.
     * حالا پیش‌نمایش جمله‌ی در حال پخش را قطع و از اول با صدای تازه پخش می‌کند، و زمان‌سنج «turn→first audio» را مصرف نمی‌کند
     * (همان لاگ: «turn→first audio 29933ms» = علامت کهنه‌ی نوبت ۲۱:۴۱:۱۶ که با پیش‌نمایش بسته شد).
     */
    fun preview(text: String, onDone: (() -> Unit)? = null) {
        SpeechLatency.cancel()
        speakImpl(text, onDone, force = true)
    }

    private fun speakImpl(text: String, onDone: (() -> Unit)?, force: Boolean, tone: Tone? = null, cacheFile: java.io.File? = null) {
        // ۲.۳۰.۱: توضیح صحنه («(با خنده)»، «با لحن گرم … گفته شود»، «[لحن: …]») هرگز به هیچ موتوری نمی‌رسد؛ پیش از clean
        // (که «*» را فاصله می‌کند و «*لبخند*» را به «لبخند» تبدیل می‌کرد) برداشته می‌شود.
        // ۲.۳۲.۴: پاک‌کننده‌ی نهایی (SpeechGuard): توضیح صحنه + تگ + یادداشت برنامه + جمله‌ی دستورالعمل ابزار + نشانه/شکلک
        // ۲.۳۲.۹ §10 (FillerRule): تنها جای تصمیم گفتار — بندهای «دارم فکر می‌کنم/بذار ببینم/صبر کن…» از هر منبعی (مدل، say، Live، متن ثابت)
        // گفته نمی‌شوند؛ «یه لحظه»ی خود WaitSpeech تنها استثناست.
        val unfilled = if (WaitSpeech.isOwnAck(text)) text else FillerRule.strip(text)
        if (unfilled != text.trim()) {
            AudioDiag.log("voice", "filler not spoken: «${text.take(60)}» → «${unfilled.take(60)}»")
            if (unfilled.isBlank()) { log("speak: filler only, nothing spoken"); onDone?.invoke(); return }
        }
        val dir = SafeSpeechText.forSpeechResult(unfilled)
        if (dir.removed.isNotEmpty()) AudioDiag.log("voice", "not spoken (${dir.removed.size}): " + dir.removed.take(4).joinToString(" | ") { "«${it.take(60)}»" })
        val t = clean(dir.text)
        val spoken = spokenForm(t)
        val mood = if (prefs.naturalTalk) tone ?: Tone.NEUTRAL else Tone.NEUTRAL
        if (mood != Tone.NEUTRAL) log("tone ${mood.id}")
        // همان جمله همین الان در حال پخش است یا تازه گفته شد: دوباره گفته نمی‌شود (SpeechDedupe.kt)
        if (!force && dedupe.shouldSkip(t, System.currentTimeMillis(), isSpeaking)) {
            log("speak: duplicate skipped (${t.length} chars)")
            if (isSpeaking) scope.launch { while (isSpeaking) kotlinx.coroutines.delay(100); onDone?.invoke() } else onDone?.invoke()
            return
        }
        // پخش‌ها پشت سر هم (نه هم‌پوشان): جمله‌ی تازه اول صبر می‌کند تا جمله‌ی قطع‌شده AudioTrack/اتصالش را کامل آزاد کند
        val prev = job
        halt()
        if (t.isBlank()) { onDone?.invoke(); return }
        dedupe.started(t)
        currentText = t; speakStartedAt = System.currentTimeMillis()
        // همین الان «در حال گفتن» شود تا کسی وسط حرف زدن گوش ندهد
        speakDeadline = SpeakWatchdog.deadlineMs(System.currentTimeMillis(), t.length)
        setSpeaking(true)
        // متن گفته‌شده (ممکن است اسم مخاطب یا متن پیام باشد) در نسخه‌ی release ثبت نمی‌شود؛ فقط طولش
        log(if (BuildConfig.DEBUG) "speak: ${t.take(40)}" else "speak: ${t.length} chars")
        ensureVolume()
        job = scope.launch {
            if (prev != null) kotlinx.coroutines.withTimeoutOrNull(800) { prev.join() }
            var ok = false
            var engine = currentEngine()
            val startEngine = engine
            if (engine == "live") {
                // اولین «یه لحظه…» با Live گفته و صدایش برای پخش فوری دفعه‌های بعد نگه داشته می‌شود
                val cap = if (t == clean(WorkNarrator.ACK) || cacheFile != null) java.io.ByteArrayOutputStream() else null
                // ۲.۳۰.۱: فقط متن (با اِعرابِ تعمیرشده)؛ لحن هیچ‌وقت به شکل متن به Live نمی‌رود (Live خودش از معنی انتخاب می‌کند)
                ok = try { live.speak(Expressive.LIVE.render(if (cap != null && cacheFile == null) t else spoken, mood), capture = cap) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { log("live error ${e.message}"); false }
                // ۲.۳۲.۹ §9: صدایی که کلمه‌به‌کلمه همان متن نبود (رونوشت خروجی Live) هرگز ذخیره نمی‌شود — وگرنه تا ابد همان پخش می‌شد
                if (ok && cap != null && live.lastVerbatim.result != VerbatimCheck.Result.DEVIATED) { if (cacheFile != null) saveCached(cacheFile, cap.toByteArray()) else saveAck(cap.toByteArray()) }
                else if (ok && cap != null) log("quick: not cached — Live did not read it verbatim (${live.lastVerbatim.why})")
                // شکست هر سه مدل Live: همین جمله و بقیه‌ی همین گفت‌وگو با صدای آفلاین گوشی (نه جمله‌به‌جمله عوض شدن)؛ گفت‌وگوی بعد دوباره Live
                if (!ok && isActive) engine = lockFallback("live", "live failed", hard = live.lastFailHard)
            }
            // صدای Live وسط گفت‌وگو کنار رفت: یک بار کوتاه گفته می‌شود که صدا عوض شد (نه بی‌صدا، نه بی‌توضیح)
            var say = Expressive.PLAIN.render(spoken, mood)
            if (!ok && isActive && engine != startEngine && lock.inSession && primarySpoke && !noticeGiven) {
                noticeGiven = true
                say = Expressive.PLAIN.render("صِدام یه لَحظه قَطع شُد؛ با این صِدا اِدامه می‌دَم. $spoken", mood)
            }
            if (!ok && isActive) {
                log("tts system (${lastError?.take(120)}); system fa=$languageAvailable")
                val p = profile()
                if (sysReady) applyLanguage()
                if (!languageAvailable && p.language.startsWith("fa")) {
                    // گوشی صدای فارسی ندارد: متن فارسی با صدای انگلیسی خوانده نمی‌شود (صدای نامفهوم و متفاوت)؛ متن روی صفحه هست
                    if (!warnedNoFa) {
                        warnedNoFa = true
                        android.widget.Toast.makeText(appContext, "صدای ولورا پخش نشد (${lastError?.take(80) ?: "اینترنت در دسترس نیست"})؛ گوشی هم صدای فارسی ندارد. جواب‌ها روی صفحه نوشته می‌شوند.", android.widget.Toast.LENGTH_LONG).show()
                    }
                } else speakSystemAndWait(say, mood)
            }
            if (ok && startEngine == "live" && engine == startEngine && lock.inSession) primarySpoke = true
            dedupe.finished(t, System.currentTimeMillis())
            setSpeaking(false)
            onDone?.invoke()
        }.also { j -> j.invokeOnCompletion { if (job === j || job == null) isSpeaking = false } }
    }

    // ───── «یه لحظه…» فوری
    private fun ackFile(): java.io.File = java.io.File(appContext.filesDir, AckAudio.fileName(profile().ttsVoice))

    private fun saveAck(pcm: ByteArray) {
        if (!AckAudio.keep(pcm.size, pcm.size >= AckAudio.MAX_BYTES)) return
        try { ackFile().writeBytes(pcm); log("ack: cached ${pcm.size / 48}ms for instant playback") } catch (_: Exception) {}
    }

    private fun saveCached(f: java.io.File, pcm0: ByteArray) {
        if (!AckAudio.keep(pcm0.size, pcm0.size >= AckAudio.MAX_BYTES)) return
        // ۲.۳۲.۱۴ §52 (PcmTrim): سکوت ابتدا/انتهای صدای Live ذخیره نمی‌شود (diag 30–31: «جانم؟» ۲٫۳ ثانیه)
        val pcm = PcmTrim.trim(pcm0)
        try { f.parentFile?.mkdirs(); f.writeBytes(pcm); log("quick: cached ${pcm.size / 48}ms (${f.name})") } catch (_: Exception) {}
    }

    /** ۲.۳۲.۱: فایل صدای ذخیره‌شده‌ی یک جمله‌ی کوتاه ثابت (سلام بعد از اسم) برای همین گوینده */
    /**
     * ۲.۳۲.۵ (بازبینی ریشه‌ای): کلید فایل صدای ذخیره‌شده شکلِ گفتاری نهایی را هم دارد (واژه‌نامه‌ی تلفظ، «گفت‌وگوی طبیعی»). تا ۲.۳۲.۴ فقط
     * متن خام بود ⇒ بعد از اصلاح تلفظ («ولورا رو وِلورا بخون») سلام‌های ذخیره‌شده تا ابد با تلفظ قدیمی پخش می‌شدند.
     */
    private fun quickFile(spoken: String): java.io.File =
        // ۲.۳۲.۹: «v9_» — صداهای ذخیره‌شده‌ی پیش از بررسی کلمه‌به‌کلمه (مثلاً «صدامو نشناختم») دیگر پخش نمی‌شوند؛ از نو و سنجیده ساخته می‌شوند
        java.io.File(java.io.File(appContext.filesDir, "quick"), "v14_" + AckAudio.fileName(profile().ttsVoice).removeSuffix(".pcm") + "_" +
            Integer.toHexString(QuickKey.of(spoken, try { spokenForm(clean(SafeSpeechText.forSpeech(spoken))) } catch (_: Throwable) { spoken })) + ".pcm")

    /**
     * ۲.۳۲.۱: جمله‌ی کوتاه ثابت (مثل «جانم؟») بی‌معطلی: اگر صدایش قبلاً از Live گرفته شده، محلی پخش می‌شود (~۵۰ میلی‌ثانیه، بدون شبکه)؛
     * وگرنه مثل جمله‌ی عادی (Live یا پشتیبان‌ها) و صدای Live برای دفعه‌ی بعد نگه داشته می‌شود. [onDone] بعد از پایان پخش.
     */
    fun speakQuick(spoken: String, onDone: (() -> Unit)? = null, onStarted: (() -> Unit)? = null) {
        val f = quickFile(spoken)
        val live = try { currentEngine() == "live" } catch (_: Exception) { false }
        // ۲.۳۲.۴: جمله‌ای که پاک‌کننده‌ی گفتار عوضش می‌کند از صدای ذخیره‌شده پخش نمی‌شود (صدای قدیمی ممکن است نشانه را خوانده باشد)
        val dirty = try { SpeechGuard.residue(spoken).isNotEmpty() } catch (_: Throwable) { false }
        // ۲.۳۲.۱۴ §52: فایل‌های ذخیره‌شده‌ی قبلی هم بی سکوت ابتدا/انتها پخش می‌شوند
        val pcm = if (live && !dirty && f.exists()) try { PcmTrim.trim(f.readBytes()) } catch (_: Exception) { null } else null
        if (pcm == null || pcm.size < AckAudio.MIN_BYTES / 2) { speakImpl(spoken, onDone, force = true, cacheFile = if (live) f else null); return }
        val prev = job
        halt()
        val t0 = System.currentTimeMillis()
        currentText = clean(spoken); speakStartedAt = t0
        speakDeadline = SpeakWatchdog.deadlineMs(t0, currentText.length)
        setSpeaking(true)
        job = scope.launch {
            if (prev != null) kotlinx.coroutines.withTimeoutOrNull(800) { prev.join() }
            val played = playPcm24k(pcm) { onStarted?.invoke() }
            log("latency: quick line ${if (played) "local" else "local failed"} finished after ${System.currentTimeMillis() - t0}ms")
            if (!played && isActive) { setSpeaking(false); speakImpl(spoken, onDone, force = true); return@launch }
            setSpeaking(false)
            onDone?.invoke()
        }.also { j -> j.invokeOnCompletion { if (job === j || job == null) isSpeaking = false } }
    }

    /** ۲.۳۲.۲: صدای ذخیره‌شده‌ی این جمله‌ی کوتاه برای گوینده‌ی فعلی هست (پخش محلی فوری)؟ */
    fun quickCached(spoken: String): Boolean = try {
        currentEngine() == "live" && quickFile(spoken).let { it.exists() && it.length() >= AckAudio.MIN_BYTES / 2 }
    } catch (_: Throwable) { false }

    fun anyQuickCached(lines: List<String>): Boolean = lines.any { quickCached(it) }

    /**
     * ۲.۳۲.۴: صدای جمله‌های کوتاهِ ذخیره‌شده‌ای که دیگر لازم نیستند (سلام‌های زمینه‌ای کهنه) پاک می‌شود: هر فایل پوشه‌ی quick که
     * در [keep] نیست و از [maxAgeMs] قدیمی‌تر است. فایل‌های [keep] (و صداهای دیگر) دست نمی‌خورند.
     */
    fun pruneQuick(keep: List<String>, maxAgeMs: Long) {
        try {
            val dir = java.io.File(appContext.filesDir, "quick")
            val keepNames = keep.map { quickFile(it).name }.toSet()
            val now = System.currentTimeMillis()
            var n = 0
            dir.listFiles()?.forEach { f -> if (f.name !in keepNames && now - f.lastModified() > maxAgeMs && f.delete()) n++ }
            if (n > 0) log("quick: $n old greeting audio file(s) removed")
        } catch (_: Throwable) {}
    }

    @Volatile private var prefetching = false
    /** ۲.۳۲.۱۵ §68: جمله → (دورهای ناموفق، زمان آخرین شکست) در همین اجرای برنامه */
    private val prerenderFails = HashMap<String, Pair<Int, Long>>()
    private fun prerenderFailed(line: String) = synchronized(prerenderFails) {
        val f = prerenderFails[line]; prerenderFails[line] = ((f?.first ?: 0) + 1) to System.currentTimeMillis()
    }

    /**
     * ۲.۳۲.۲: صدای جمله‌های کوتاه ثابت (سلام‌ها) بی‌صدا از Live گرفته و ذخیره می‌شود تا اولین بار هم فوری پخش شود. فقط وقتی ولورا
     * حرف نمی‌زند و گفت‌وگویی باز نیست ([idle]); یکی‌یکی و اگر در این بین حرفی شروع شد، می‌ایستد. تا ۲.۳۲.۱ اولین سلام هر جمله با
     * Live گفته می‌شد (۰٫۷ ثانیه تا اولین صدا، ۲–۲٫۸ ثانیه تا پایان).
     */
    fun prefetchQuick(lines: List<String>, idle: () -> Boolean, onDeferred: () -> Unit = {}) {
        if (prefetching) return
        // ۲.۳۲.۱۵ §68 (PrerenderBudget): جمله‌ای که دو دور ذخیره نشد، تا ۶ ساعت دوباره ساخته نمی‌شود (زنده گفته می‌شود)
        val now0 = System.currentTimeMillis()
        val todo = lines.filter { !quickCached(it) && synchronized(prerenderFails) { prerenderFails[it] }.let { f -> f == null || PrerenderBudget.shouldTry(f.first, f.second, now0) } }
        if (todo.isEmpty() || try { currentEngine() != "live" } catch (_: Throwable) { true }) return
        prefetching = true
        scope.launch(Dispatchers.IO) {
            var made = 0
            var deferred = false
            try {
                for (line in todo) {
                    if (!idle() || isSpeaking) { deferred = true; break }
                    val f = quickFile(line)
                    val text = Expressive.LIVE.render(spokenForm(clean(SafeSpeechText.forSpeech(line))), Tone.NEUTRAL)
                    val cap = java.io.ByteArrayOutputStream()
                    val ok = try { live.speak(text, capture = cap, silent = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
                    val complete = ok && live.lastComplete
                    // ۲.۳۲.۵: بیدارباش/گفت‌وگو وسط ساختن شروع شد (لاگ ۲.۳۲.۴، ۱۵:۵۵:۰۲ و ۱۵:۵۵:۱۵ «Socket closed»): ادامه نده، بعداً دوباره
                    if (!complete && PrefetchDefer.next(complete, idle() && !isSpeaking) == PrefetchDefer.Next.DEFER) {
                        log("quick: background greeting audio deferred (a wake/turn started); retry after the session")
                        deferred = true
                        break
                    }
                    if (!ok) break
                    // ۲.۳۲.۴: صدای نصفه (اتصال وسطش قطع شد) ذخیره نمی‌شود. ۲.۳۲.۱۴ §51: یک بار دوباره (diag 306)، وگرنه همان جمله زنده با Live گفته می‌شود
                    var pcm = cap.toByteArray()
                    if (!live.lastComplete) {
                        log("quick: «${SpokenSink.logText(line, 30)}» incomplete audio → once more")
                        val capR = java.io.ByteArrayOutputStream()
                        val okR = try { live.speak(text, capture = capR, silent = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
                        if (!okR || !live.lastComplete) { log("quick: «${SpokenSink.logText(line, 30)}» not cached (incomplete audio)"); prerenderFailed(line); continue }
                        pcm = capR.toByteArray()
                    }
                    // ۲.۳۲.۹ §9: فقط صدای کلمه‌به‌کلمه (رونوشت خروجی Live)؛ یک بار دوباره با دستورالعمل سخت‌گیرانه، وگرنه ذخیره نمی‌شود
                    if (live.lastVerbatim.result == VerbatimCheck.Result.DEVIATED) {
                        log("quick: «${SpokenSink.logText(line, 30)}» read differently (${live.lastVerbatim.why}) → once more, strict")
                        live.forceStrict()
                        val cap2 = java.io.ByteArrayOutputStream()
                        val ok2 = try { live.speak(text, capture = cap2, silent = true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }
                        if (!ok2 || !live.lastComplete || live.lastVerbatim.result == VerbatimCheck.Result.DEVIATED) { log("quick: «${SpokenSink.logText(line, 30)}» not cached (not verbatim)"); prerenderFailed(line); continue }
                        pcm = cap2.toByteArray()
                    }
                    saveCached(f, pcm); made++
                }
            } finally {
                prefetching = false
                if (made > 0) log("quick: $made greeting(s) prepared in background for instant playback")
                if (deferred) try { onDeferred() } catch (_: Throwable) {}
            }
        }
    }

    /**
     * «یه لحظه، دارم فکر می‌کنم…» بی‌معطلی: اگر صدای همین گوینده قبلاً از Live گرفته شده، همان محلی پخش می‌شود (~۵۰ میلی‌ثانیه)،
     * وگرنه مثل جمله‌ی عادی با Live (و صدایش برای دفعه‌ی بعد نگه داشته می‌شود).
     */
    fun speakAck() {
        // ۲.۳۲.۹ §10: فقط «یه لحظه» (بی جمله‌های جایگزین)؛ صدای ذخیره‌شده با نام تازه (صدای قدیمیِ «دارم فکر می‌کنم» پخش نمی‌شود)
        val f = ackFile()
        val pcm = if (currentEngine() == "live" && f.exists()) try { f.readBytes() } catch (_: Exception) { null } else null
        if (pcm == null || pcm.size < AckAudio.MIN_BYTES) { speak(WorkNarrator.ACK); return }
        val prev = job
        halt()
        val t0 = System.currentTimeMillis()
        currentText = clean(WorkNarrator.ACK); speakStartedAt = t0
        speakDeadline = SpeakWatchdog.deadlineMs(t0, currentText.length)
        setSpeaking(true)
        job = scope.launch {
            if (prev != null) kotlinx.coroutines.withTimeoutOrNull(800) { prev.join() }
            // ۲.۲۵: «started in ~2.9 s» در ۲.۲۴ زمانِ پایانِ پخش بود (بعد از playPcm24k)، نه شروعش؛ حالا شروع واقعی جدا ثبت می‌شود
            val played = playPcm24k(pcm) { log(AckTiming.startedLine(System.currentTimeMillis(), t0)) }
            log("latency: ack ${if (played) "local" else "local failed"} finished after ${System.currentTimeMillis() - t0}ms")
            setSpeaking(false)
        }.also { j -> j.invokeOnCompletion { if (job === j || job == null) isSpeaking = false } }
    }

    private suspend fun playPcm24k(pcm: ByteArray, onStarted: (() -> Unit)? = null): Boolean = withContext(Dispatchers.IO) {
        var bufBytes = 0
        val t = try {
            val min = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            bufBytes = maxOf(min * 4, 48000)
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(bufBytes).setTransferMode(AudioTrack.MODE_STREAM).build()
        } catch (_: Exception) { return@withContext false }
        // ۲.۳۲.۲۳ §112 (ShortClipStart): جمله‌ی کوتاه‌تر از بافر («جانم؟» ۰٫۸ ثانیه در بافر ۱ ثانیه) تا پر شدن بافر شروع نمی‌شد و ۱٫۵ ثانیه
        // معطل می‌ماند؛ ته جریان با سکوت تا اندازه‌ی بافر پر می‌شود (پایان پخش همچنان با قاب‌های خود جمله سنجیده می‌شود)
        val pad = ShortClipStart.padBytes(pcm.size, (t.bufferSizeInFrames.coerceAtLeast(0) * 2).takeIf { it > 0 } ?: bufBytes)
        track = t
        val refFeed = TtsRefFeeder(24000)
        try {
            t.play()
            // ۲.۲۵.۳: «یه لحظه…» مثل جمله‌های Live: سطح پخش (OutputLevel، مرجع انرژی barge-in) و مرجع AEC تکه‌به‌تکه، هم‌زمان با
            // نوشتن در AudioTrack. تا ۲.۲۵.۲ OutputLevel اصلاً پر نمی‌شد (ref=-1 → آستانه‌ی بی‌مرجع ۴۸۹) و پژواک خودِ «یه لحظه…»
            // ۰٫۳–۰٫۶ ثانیه بعد از شروعش «حرف کاربر» تأیید و قطعش می‌کرد؛ Vosk/رونویسی همان پژواک را درخواست تازه می‌دید
            // (لاگ ۱۵:۰۱:۳۶ → MODIFY با ۲۴ نویسه «یه لحظه دارم فکر می‌کنم»). کل PCM هم یک‌جا در مرجع نوشته می‌شد (live() بعد از ۱٫۵ ثانیه false).
            val tt = t
            OutputLevel.begin(24000) { tt.playbackHeadPosition.toLong() and 0xffffffffL }
            refFeed.begin(t)
            var off = 0
            var started = false
            while (off < pcm.size) {
                val len = minOf(AckAudio.CHUNK_BYTES, pcm.size - off)
                OutputLevel.push(pcm, off, len)
                refFeed.push(pcm, off, len)
                if (!TrackWriter.writeAll(t, pcm.copyOfRange(off, off + len)) { isActive && track === t }) return@withContext false
                // اولین تکه نوشته شد = صدا از همین لحظه شروع می‌شود (MODE_STREAM)
                if (!started) { started = true; onStarted?.invoke() }
                off += len
            }
            if (pad > 0 && !TrackWriter.writeAll(t, ByteArray(pad)) { isActive && track === t }) return@withContext false
            val w = PlaybackWait((pcm.size / 2).toLong(), 24000, System.currentTimeMillis(), t.playbackHeadPosition.toLong() and 0xffffffffL)
            while (isActive && track === t && t.playState == AudioTrack.PLAYSTATE_PLAYING && !w.done(System.currentTimeMillis(), t.playbackHeadPosition.toLong() and 0xffffffffL)) { refFeed.tick(); kotlinx.coroutines.delay(40) }
            true
        } catch (_: Exception) { false } finally {
            OutputLevel.end()
            refFeed.end()
            try { t.stop() } catch (_: Exception) {}
            try { t.release() } catch (_: Exception) {}
            if (track === t) track = null
        }
    }

    /** وقتی دستیار شروع به گوش دادن می‌کند، اتصال صدا را از قبل آماده کن (فقط اگر واقعاً با Live حرف می‌زنیم). */
    fun prewarm() { if (currentEngine() == "live") try { live.prewarm() } catch (_: Exception) {} }

    /** بعد از تغییر تنظیمات صدا دوباره از موتور انتخابی شروع شود */
    fun resetEngine() {
        lock.reset(); sessionSystemVoice = null
        // تغییر صدا از تنظیمات وسط گفت‌وگو: عکس تازه (تغییر خواسته‌ی خود کاربر است)
        if (lock.inSession) sessionProfile = snapshot()
        if (liveLazy.isInitialized()) try { live.reset(sessionProfile?.ttsVoice) } catch (_: Exception) {}
    }

    // ───── نوبت‌گیری (barge-in روی بلندگو)
    @Volatile var currentText = ""
        private set
    @Volatile var speakStartedAt = 0L
        private set

    /** چه کسری از جمله‌ی فعلی واقعاً پخش شده (موقعیت پخش؛ برای موتور گوشی تخمین از زمان). قبل از stop() صدا زده شود. */
    /** ۲.۲۹.۱: میلی‌ثانیه‌ی پخش‌شده از جمله‌ی فعلی (۰ = هنوز صدایی پخش نشده)، ‎-1 اگر حرف نمی‌زند */
    fun heardMs(): Long {
        if (!isSpeaking) return -1
        val p = OutputLevel.playedMs()
        if (p >= 0) return p
        return if (streamsPcm()) 0 else System.currentTimeMillis() - speakStartedAt
    }

    fun spokenFraction(): Double {
        val played = OutputLevel.playedMs()
        return if (played >= 0) Interruption.fraction(played, OutputLevel.pushedMs(), currentText)
        else Interruption.fraction(System.currentTimeMillis() - speakStartedAt, -1, currentText)
    }

    /** آرام کردن فوری صدای ولورا وقتی کاربر شروع به حرف زدن کرد (قبل از تأیید کامل). */
    fun duck(on: Boolean) {
        val v = if (on) 0.25f else 1f
        try { track?.setVolume(v) } catch (_: Exception) {}
        try { player?.setVolume(v, v) } catch (_: Exception) {}
        if (liveLazy.isInitialized()) try { live.duck(on) } catch (_: Exception) {}
    }

    /** قطع صدای فعلی (اتصال آماده‌ی Live برای جمله‌ی بعد حفظ می‌شود). */
    private fun halt() {
        OutputLevel.end()
        job?.cancel(); job = null
        try { player?.stop(); player?.release() } catch (_: Exception) {}
        player = null
        if (liveLazy.isInitialized()) try { live.stop() } catch (_: Exception) {}
        // AudioTrack فقط به دست صاحبش (کوروتینِ پخش) آزاد می‌شود؛ این‌جا فقط مکث و خالی. آزاد کردن از ترد دیگر وسط write()
        // باعث «Unable to retrieve AudioTrack pointer for write()» می‌شود.
        try { track?.pause(); track?.flush() } catch (_: Exception) {}
        track = null
        if (sysReady) tts.stop()
        setSpeaking(false)
    }

    /** قطع کامل: صدا و اتصال آماده‌ی Live هر دو بسته می‌شوند. */
    fun stop() {
        halt()
        if (liveLazy.isInitialized()) try { live.closeSpare() } catch (_: Exception) {}
    }

    fun shutdown() { stop(); tts.shutdown() }

    private suspend fun speakSystemAndWait(text: String, tone: Tone = Tone.NEUTRAL) {
        if (!sysReady) return
        applyLanguage()
        pickSystemVoice()
        // ۲.۳۰: صدای گوشی خنده ندارد؛ فقط زیر و بمی/سرعت کمی با لحن (همان صدای قفل‌شده)
        // ۲.۳۲.۵: سطح خنده فقط روی لحن شاد/خندان (صدای گوشی خنده‌ی واقعی ندارد؛ فقط کمی زیرتر و سریع‌تر)
        val lg = if (tone == Tone.AMUSED || tone == Tone.CHEERFUL) Expressive.currentLaugh else Laugh.NONE
        try { tts.setPitch(tone.pitch * lg.pitch); tts.setSpeechRate(profile().rate * tone.rate * lg.rate) } catch (_: Exception) {}
        val id = "d-${System.currentTimeMillis()}"
        sysUtterance = id
        // ۲.۳۲.۴: آخرین لایه پیش از صدای گوشی (متن از Expressive.PLAIN آمده؛ این‌جا دوباره، تا هیچ مسیری بی‌پاک‌سازی نماند)
        tts.speak(SpokenSink.engineText(SafeSpeechText.forSpeech(text)), TextToSpeech.QUEUE_FLUSH, null, id)
        // صبر تا تمام شود (با سقف؛ موتور کندِ گوشی گاهی دیر شروع می‌کند)
        val t0 = System.currentTimeMillis()
        kotlinx.coroutines.delay(300)
        while (System.currentTimeMillis() - t0 < 1500 && !tts.isSpeaking && sysUtterance == id) kotlinx.coroutines.delay(100)
        while (tts.isSpeaking && System.currentTimeMillis() - t0 < 15_000L + text.length * 150L) kotlinx.coroutines.delay(150)
        if (sysUtterance == id) sysUtterance = null
    }

    /** آخرین خطای صدای Live (برای گزارش صدا) */
    @Volatile var lastError: String? = null

    /**
     * صدای گوشی: یک صدای آفلاینِ ثابت (همان در همه‌ی جمله‌های گفت‌وگو). صدای «شبکه‌ای» موتور گوگل بسته به اینترنت
     * جمله‌به‌جمله عوض می‌شود، پس SystemVoicePick فقط صدای آفلاین را انتخاب و با اسم قفل می‌کند.
     */
    private fun pickSystemVoice() {
        try {
            val p = profile()
            val lang = if (p.language.startsWith("fa")) "fa" else "en"
            val all = tts.voices ?: return
            val pinned = sessionSystemVoice
            val v = if (pinned != null) all.firstOrNull { it.name == pinned } else {
                val cands = all.map { SystemVoicePick.V(it.name, it.locale.language, it.isNetworkConnectionRequired, it.quality, it.features ?: emptySet(),
                    it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true) }
                SystemVoicePick.choose(cands, lang, wantFemale(p))?.let { c -> all.firstOrNull { it.name == c.name } }
            } ?: return
            if (lock.inSession) sessionSystemVoice = v.name
            if (tts.voice?.name != v.name) tts.setVoice(v)
            log("system voice ${v.name}")
        } catch (_: Exception) {}
    }

    private var player: android.media.MediaPlayer? = null
    private val liveLazy = lazy { LiveTts(prefs) { log(it) } }
    private val live by liveLazy

    companion object {
        /** بیرون از گفت‌وگو، بعد از شکست Live چند دقیقه با صدای گوشی بماند (بدون تلاش دوباره در هر جمله). */
        const val FALLBACK_COOLDOWN_MS = 3 * 60_000L
        /** خط‌های «کپی گزارش صدا» (یک تماس هوشمند به‌تنهایی چند ده خط دارد) */
        const val DIAG_LINES = 160
    }
}
