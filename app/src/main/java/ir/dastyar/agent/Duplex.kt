package ir.dastyar.agent

/**
 * ۲.۲۴: گفت‌وگوی هم‌زمان (full-duplex، مثل حالت صوتی ChatGPT) — منطق خالص، با تست.
 *
 * تا ۲.۲۳ میکروفون وقتی ولورا حرف می‌زد یا کار می‌کرد بسته بود و فقط بعد از پایان کار باز می‌شد. حالا در تمام مدت حرف زدن ولورا
 * و اجرای کار باز است (منبع VOICE_COMMUNICATION + AEC گوشی، و NLMS خودمان با PCM همان TTS/آهنگ به‌عنوان مرجع)، و:
 *   ولورا حرف می‌زند → شروع احتمالی حرف کاربر (ONSET، صدای ولورا آرام) → حرفِ پیوسته‌ی ~۲۰۰ میلی‌ثانیه (CONFIRMED) →
 *   TTS فوراً قطع → ضبط تا پایان حرف → مسیر: نوبت بعدی گفت‌وگو (جواب/دستور تازه)، یا اگر کاری در جریان است تصمیم
 *   TaskInterrupt (اصلاح / لغو / صف / جواب) — کار هرگز کورکورانه لغو نمی‌شود.
 * محافظ خودبیداری: آستانه‌ی پژواک باقی‌مانده (نسبت میکروفون به مرجع پخش، OwnVoiceGate) و لزوم حرف پیوسته.
 */
object DuplexPolicy {

    /** روشن بودن کلی: کلید «گفت‌وگوی هم‌زمان» و «قطع حرف ولورا» (off همه را خاموش می‌کند، auto فقط با هدفون) */
    fun enabled(fullDuplex: Boolean, bargeIn: String, headphones: Boolean): Boolean =
        fullDuplex && when (bargeIn) { "off" -> false; "auto" -> headphones; else -> true }

    data class Snapshot(
        val sessionActive: Boolean,
        val assistantSpeaking: Boolean,
        val taskRunning: Boolean,
        val inCall: Boolean = false,
        val callPlaced: Boolean = false,
        /** تأیید بله/نه یا ضبط دیگری میکروفون را لازم دارد (دو ضبط هم‌زمان روی بعضی گوشی‌ها یکی را بی‌صدا می‌کند) */
        val exclusiveCapture: Boolean = false,
        /** آهنگ/ویدیویی که همین کار شروع کرد پخش می‌شود */
        val mediaStarted: Boolean = false,
        /** اپ دیگری پخش می‌کند (مرجع پژواک نداریم) */
        val otherPlayback: Boolean = false,
        val ownPlayerPlaying: Boolean = false,
        /** مرجع AEC پخش‌کننده‌ی داخلی زنده است */
        val ownRefLive: Boolean = false
    )

    /** میکروفون گفت‌وگوی هم‌زمان همین حالا باز باشد؟ */
    fun shouldListen(s: Snapshot): Boolean {
        if (!s.sessionActive || s.inCall || s.callPlaced || s.exclusiveCapture) return false
        if (!s.assistantSpeaking && !s.taskRunning) return false
        // پخشی که مرجع ندارد (اپ دیگر) یا پخش‌کننده‌ی خودمان بدون مرجع زنده: موزیک «حرف کاربر» حساب می‌شد
        val unreferencedMusic = s.otherPlayback || (s.ownPlayerPlaying && !s.ownRefLive)
        if (unreferencedMusic && !s.assistantSpeaking) return false
        if (s.mediaStarted && !s.assistantSpeaking && !s.ownRefLive) return false
        return true
    }

    /**
     * ۲.۲۵: [minAbs] کف مطلق آستانه. تا ۲.۲۴ همیشه ۹۰۰ بود؛ روی VOICE_COMMUNICATION (AEC + NS گوشی + NLMS خودمان) صدای
     * کاربر بعد از حذف پژواک اغلب زیر ۹۰۰ است و در لاگ دستگاه وسط یک TTS ۱۹٫۹ ثانیه‌ای حتی یک «شروع احتمالی» هم ثبت نشد.
     * با مرجع PCM، آستانه‌ی واقعی را پژواک باقی‌مانده تعیین می‌کند (OwnVoiceGate: ضریب جفت‌شدگی × مرجع × حاشیه)، پس کف پایین‌تر امن است.
     */
    data class Gate(val needMs: Int, val onsetMs: Int, val echoMargin: Double, val strictWhenNoRef: Boolean, val minAbs: Double = 900.0)

    /**
     * پارامترهای VAD گفت‌وگوی هم‌زمان. با مرجع PCM صدای ولورا (و AEC): حرف پیوسته‌ی ۲۰۰ میلی‌ثانیه کافی است (قطع TTS در
     * ~۲۲۰-۲۶۰ میلی‌ثانیه). بدون مرجع روی بلندگو سخت‌گیرتر (۲۵۰ + ۱۰۰ OwnVoiceGate). با هدفون پژواکی نیست.
     */
    fun gate(haveRef: Boolean, onSpeaker: Boolean, platformAec: Boolean): Gate = when {
        !onSpeaker -> Gate(needMs = 160, onsetMs = 60, echoMargin = 1.5, strictWhenNoRef = false, minAbs = 400.0)
        haveRef -> Gate(needMs = 200, onsetMs = 60, echoMargin = if (platformAec) 2.2 else 2.6, strictWhenNoRef = true, minAbs = if (platformAec) 450.0 else 600.0)
        else -> Gate(needMs = 250, onsetMs = 80, echoMargin = if (platformAec) 2.4 else 3.0, strictWhenNoRef = true, minAbs = 900.0)
    }

    /** کمترین حرف واقعی برای اجرا: وسط حرف ولورا کوتاه‌تر؛ برای لغو کاری که بی‌صدا در جریان است بیشتر (صدای اتاق کار را نکُشد) */
    const val MIN_VOICED_SPEAKING_MS = 300L
    const val MIN_VOICED_TASK_MS = 500L
}

/** ماشین حالت قطع حرف ولورا (speaking → user speech → TTS stopped → capture → route). */
class DuplexMachine {
    enum class State { IDLE, SPEAKING, WORKING, USER_ONSET, INTERRUPTED, CAPTURED }
    enum class Effect { NONE, DUCK, UNDUCK, STOP_TTS, ROUTE, DECIDE, DROP }

    var state = State.IDLE
        private set
    private var speaking = false
    private var working = false
    /** لحظه‌ی شروع حرف کاربر و لحظه‌ی قطع TTS (برای گزارش تأخیر) */
    var onsetAt = 0L
        private set
    var stoppedAt = 0L
        private set
    /** آیا این قطع، صدای ولورا را برید (برای یادداشت «تا کجا شنید») */
    var cutSpeech = false
        private set

    private fun base() = when { speaking -> State.SPEAKING; working -> State.WORKING; else -> State.IDLE }
    private fun listeningForUser() = state == State.USER_ONSET || state == State.INTERRUPTED

    fun assistantSpeaking(on: Boolean) { speaking = on; if (!listeningForUser() && state != State.CAPTURED) state = base() }
    fun taskRunning(on: Boolean) { working = on; if (!listeningForUser() && state != State.CAPTURED) state = base() }

    /** شروع احتمالی حرف کاربر. [speakingNow]: ولورا همین لحظه حرف می‌زند؟ (۲.۳۲.۸: حالت لحظه‌ی تصمیم، نه حالت لحظه‌ی باز شدن میکروفون) */
    fun onset(now: Long, speakingNow: Boolean = speaking): Effect {
        assistantSpeaking(speakingNow)
        if (state != State.SPEAKING && state != State.WORKING) return Effect.NONE
        onsetAt = now
        val wasSpeaking = state == State.SPEAKING
        state = State.USER_ONSET
        return if (wasSpeaking) Effect.DUCK else Effect.NONE
    }

    /** شروع احتمالی لغو شد (ضربه/سرفه) */
    fun cancelOnset(): Effect {
        if (state != State.USER_ONSET) return Effect.NONE
        state = base()
        return if (speaking) Effect.UNDUCK else Effect.NONE
    }

    /**
     * حرف پیوسته‌ی کاربر تأیید شد: TTS همین حالا قطع می‌شود. [speakingNow] حالتِ همین لحظه (۲.۳۲.۸): لاگ ۱۹:۲۱:۰۴ ۲.۳۲.۷ — میکروفون
     * «وسط کار» باز شد (ولورا هنوز ساکت)، جواب ۳ ثانیه بعد شروع شد و این ماشین هنوز «WORKING» بود ⇒ STOP_TTS برنگشت، صدای ولورا ۸ ثانیه‌ی
     * دیگر ادامه داشت و همان ضبط شد، در حالی که لاگ «voice stopped at 78%» می‌نوشت.
     */
    fun confirmed(now: Long, speakingNow: Boolean = speaking): Effect {
        if (state == State.INTERRUPTED || state == State.CAPTURED) return Effect.NONE
        speaking = speakingNow
        if (onsetAt == 0L || state != State.USER_ONSET) onsetAt = now
        state = State.INTERRUPTED
        cutSpeech = speaking
        stoppedAt = now
        if (speaking) { speaking = false; return Effect.STOP_TTS }
        return Effect.NONE
    }

    /** ضبط حرف کاربر تمام شد. وسط کار: DECIDE (TaskInterrupt تصمیم می‌گیرد؛ لغو پیش‌فرض نیست). */
    fun captured(voicedMs: Long, taskActive: Boolean): Effect {
        if (state != State.INTERRUPTED) return Effect.NONE
        val min = if (cutSpeech) DuplexPolicy.MIN_VOICED_SPEAKING_MS else DuplexPolicy.MIN_VOICED_TASK_MS
        if (voicedMs < min) { state = base(); return Effect.DROP }
        state = State.CAPTURED
        return if (taskActive) Effect.DECIDE else Effect.ROUTE
    }

    /** نوبت بعدی شروع شد */
    fun reset() { state = base(); onsetAt = 0L; stoppedAt = 0L; cutSpeech = false }

    /** تأخیر قطع صدای ولورا از شروع حرف کاربر */
    fun cutLatencyMs(): Long = if (onsetAt > 0 && stoppedAt >= onsetAt) stoppedAt - onsetAt else -1
}
