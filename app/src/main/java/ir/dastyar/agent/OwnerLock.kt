package ir.dastyar.agent

/*
 * ۲.۳۲ — قفل صدای صاحب گوشی و اجازه‌ی پنج‌دقیقه‌ای مهمان (منطق خالص، با تست واحد؛ اتصال اندرویدی در AgentService / WakeWordService).
 *
 * «فقط به صدای من جواب بده» (همان کلید قبلی lock.speaker) وقتی روشن است و صدا ثبت شده:
 *  - کلمه‌ی بیدارباش، هر نوبت گفت‌وگو، حرف وسط کار و جواب «آره/نه» فقط از صدای صاحب گوشی (یا مهمانِ مجاز) پذیرفته می‌شود؛
 *  - صدای ناشناس کاملاً نادیده گرفته می‌شود: نه جواب، نه گفتار، نه صدای پایان؛ فقط یک خط با امتیاز در «عیب‌یابی صدا»؛
 *  - صاحب گوشی (فقط با صدای تأییدشده) می‌تواند بگوید «به این صدا جواب بده»: صدای بعدیِ متفاوت گرفته می‌شود و دقیقاً ۵ دقیقه
 *    از همان لحظه پذیرفته است؛ «دیگه به اون جواب نده» زودتر تمامش می‌کند. مهمان نمی‌تواند به کس دیگری اجازه بدهد، تنظیمات را
 *    عوض کند یا کار حساس کند (کار حساس فقط با تأیید صوتی صاحب گوشی؛ [GuestPolicy]).
 * لمس و تایپ داخل اپ برای کسی که گوشی دستش است همیشه کار می‌کند (مرز امنیتی = قفل خود گوشی).
 */

/** فرمان‌های صاحب گوشی برای مهمان («به این صدا جواب بده» / «دیگه به اون جواب نده»). */
object GuestCommand {
    enum class Kind { GRANT, REVOKE }

    private fun norm(t: String): String = VoiceText.normFa(t)
        .replace('ي', 'ی').replace('ك', 'ک').replace('ۀ', 'ه').replace('ة', 'ه')
        .replace(Regex("\\s+"), " ").trim()

    // فعل «جواب دادن/حرف زدن/گوش دادن» مثبت و منفی (بعد از normFa نیم‌فاصله حذف شده است)
    private val posVerb = Regex("(جواب|جوابش|جوابشو|جوابش رو|جوابش را|پاسخ|پاسخش) ?(هم |م )?(بده|بدی|بدین|بدید|بدهید|بدهی)|(حرف|صحبت) ?(هم )?(بزن|کن|بکن)|گوش ?(هم )?(بده|کن|بکن)|" +
        "(جواب|پاسخ) [^ ]+( [^ ]+)?( [^ ]+)? (رو |را |رم |روهم )?(هم )?(بده|بدی|بدین|بدید)( |$)")
    private val negVerb = Regex("(جواب|جوابش|جوابشو|جوابش رو|جوابش را|پاسخ|پاسخش) ?(نده|ندی|ندین|ندید|ندهید)|(حرف|صحبت) ?(نزن|نکن)|گوش ?(نده|نکن)|" +
        "(جواب|پاسخ) [^ ]+( [^ ]+)?( [^ ]+)? (رو |را )?(نده|ندی|ندین|ندید)( |$)")
    /** «به پیام این آقا جواب بده» درباره‌ی پیام است، نه مهمان */
    private val aboutMessage = Regex("پیام|پیامک|ایمیل|اس ?ام ?اس|کامنت|تماس|تلگرام|واتساپ|ایتا|روبیکا|(^| )نامه")

    // هدف «حاضر در اتاق» (نه اسم مخاطب؛ «به علی جواب بده» یعنی جواب پیام علی)
    private val presentTarget = Regex(
        "صدایی که|(این|اون|همین|همون|آن) ?صدا|صدای ?(بعدی|جدید|تازه|دیگه|دیگر|مهمان|مهمون|این|اون|همین)( |$)|" +
        "(این|اون|همین|همون|آن|او) ?(شخص|آدم|نفر|فرد|خانم|خانوم|آقا|اقا|مهمان|مهمون|بنده خدا|دوستم|رفیقم|همکارم|بچه|پسر|دختر)|" +
        "(شخص|آدم|نفر|فرد) ?(بعدی|جدید|کناریم|کنارم|پیشم)|" +
        "مهمان|مهمون|مهمونم|مهمانم|" +
        "کسی که (الان |داره |دارد |همین الان )*(حرف|صحبت)|" +
        "(دوستم|رفیقم|همکارم) ?(که )?(اینجاست|اینجا|پیشمه|کنارمه)")

    // هدف برای لغو: ضمیر یا هدف حاضر یا «کسی جز من/بقیه»
    private val revokeTarget = Regex("(^| )(اون|او|این|اونو|اینو|اونها|اونا|ایشون|اینا)( |$)|" + presentTarget.pattern + "|کسی ?(جز|غیر|به ?جز|غیر از) ?(من|خودم)|بقیه|دیگران|غریبه")

    private val onlyMe = Regex("فقط (به )?(صدای )?(من|خودم) (جواب|پاسخ) ?(بده|بدی|بدین)|فقط (با )?(صدای )?(من|خودم) (حرف|صحبت) ?(بزن|کن)")
    private val cancelPass = Regex("(اجازه|دسترسی|اجازهی|اجازه ی|دسترسی ?ی?) ?(مهمان|مهمون|اون|او|این|اونو|صدا|شخص)? ?(رو|را)? ?(لغو|قطع|پس|تموم|تمام|باطل)")
    private val allowLet = Regex("(اجازه ?بده|بذار|بگذار|بزار) (که )?(این|اون|همین|ایشون)? ?(شخص|آدم|نفر|خانم|خانوم|آقا|اقا|مهمان|مهمون|دوستم|رفیقم)? ?(هم )?(باهات|با تو|با شما) ?(هم )?(حرف|صحبت)")

    fun parse(text: String): Kind? {
        val t = norm(text)
        if (t.isBlank() || t.length > 140) return null
        if (onlyMe.containsMatchIn(t)) return Kind.REVOKE
        if (aboutMessage.containsMatchIn(t) && !t.contains("مهمان") && !t.contains("مهمون")) return null
        if (negVerb.containsMatchIn(t) && (revokeTarget.containsMatchIn(t) || t.startsWith("دیگه") || t.contains(" دیگه "))) return Kind.REVOKE
        if (cancelPass.containsMatchIn(t) && (t.contains("مهمان") || t.contains("مهمون") || t.contains("اجازه"))) return Kind.REVOKE
        if (negVerb.containsMatchIn(t) || aboutMessage.containsMatchIn(t)) return null
        if (posVerb.containsMatchIn(t) && presentTarget.containsMatchIn(t)) return Kind.GRANT
        if (allowLet.containsMatchIn(t)) return Kind.GRANT
        return null
    }

    // جمله‌های گفتاری (اِعراب‌دار برای Live؛ Speaker برای صدای گوشی خودش پاک می‌کند)
    const val SAY_GRANTED = "باشه؛ به صِدایِ بَعدی که بِشنَوَم، تا پَنج دَقیقه جَواب می‌دَم."
    const val SAY_EXPIRED = "پَنج دَقیقه تَموم شُد؛ از حالا فَقَط به صِدایِ خودِت جَواب می‌دَم."
    const val SAY_REVOKED = "باشه؛ دیگه فَقَط به صِدایِ خودِت جَواب می‌دَم."
    const val SAY_NOBODY = "اَلان به کَسی جُز تو جَواب نِمی‌دَم."
    const val SAY_GUEST_CANT_GRANT = "فَقَط صاحِبِ گوشی می‌تونه اِجازه بِده."
    const val SAY_LOCK_OFF = "اَلان به هَمه‌یِ صِداها جَواب می‌دَم؛ «فَقَط به صِدایِ مَن جَواب بِده» خاموشه."
    const val TEXT_GRANTED = "باشه؛ به صدای بعدی که بشنوم، تا ۵ دقیقه جواب می‌دم."
    const val TEXT_EXPIRED = "۵ دقیقه تموم شد؛ از حالا فقط به صدای خودت جواب می‌دم."
    const val TEXT_REVOKED = "باشه؛ دیگه فقط به صدای خودت جواب می‌دم."
    const val TEXT_NOBODY = "الان به کسی جز تو جواب نمی‌دم."
    const val TEXT_GUEST_CANT_GRANT = "فقط صاحب گوشی می‌تونه اجازه بده."
    const val TEXT_LOCK_OFF = "الان به همه‌ی صداها جواب می‌دم؛ «فقط به صدای من جواب بده» خاموشه."
}

/**
 * اجازه‌ی مهمان: «منتظر صدای بعدی» ← «فعال تا ۵ دقیقه از لحظه‌ی گرفتن» ← تمام. ساعت تزریقی (تست با ساعت جعلی).
 * بردار صدای مهمان فقط در حافظه‌ی همین اجرا نگه داشته می‌شود (هیچ‌جا ذخیره نمی‌شود).
 */
class GuestPass(private val now: () -> Long = { System.currentTimeMillis() }) {
    enum class Phase { IDLE, AWAITING, ACTIVE }
    enum class Event { EXPIRED, CAPTURE_TIMEOUT }

    var phase = Phase.IDLE; private set
    var grantedAt = 0L; private set
    var capturedAt = 0L; private set
    var until = 0L; private set
    private val vectors = ArrayList<FloatArray>()

    @Synchronized fun grant() { phase = Phase.AWAITING; grantedAt = now(); capturedAt = 0L; until = 0L; vectors.clear() }

    /** صدای بعدیِ متفاوت گرفته شد: از همین لحظه دقیقاً [DURATION_MS] */
    @Synchronized fun capture(v: FloatArray?): Long {
        phase = Phase.ACTIVE; capturedAt = now(); until = capturedAt + DURATION_MS
        vectors.clear(); if (v != null && v.isNotEmpty()) vectors.add(v)
        return until
    }

    /** true یعنی چیزی (منتظر یا فعال) لغو شد */
    @Synchronized fun revoke(): Boolean {
        tick()
        val had = phase != Phase.IDLE
        reset(); return had
    }

    @Synchronized private fun reset() { phase = Phase.IDLE; grantedAt = 0L; capturedAt = 0L; until = 0L; vectors.clear() }

    /** گذر زمان: پایان پنج دقیقه یا پایان مهلت منتظر ماندن */
    @Synchronized fun tick(): Event? {
        val t = now()
        if (phase == Phase.ACTIVE && t >= until) { reset(); return Event.EXPIRED }
        if (phase == Phase.AWAITING && t - grantedAt >= CAPTURE_WINDOW_MS) { reset(); return Event.CAPTURE_TIMEOUT }
        return null
    }

    @Synchronized fun active(): Boolean = phase == Phase.ACTIVE && now() < until
    @Synchronized fun awaiting(): Boolean = phase == Phase.AWAITING && now() - grantedAt < CAPTURE_WINDOW_MS
    @Synchronized fun remainingMs(): Long = if (active()) until - now() else 0L
    @Synchronized fun hasVoice(): Boolean = vectors.isNotEmpty()

    /** شباهت به صدای مهمان (NaN اگر مهمانی فعال نیست یا بردار ندارد) */
    @Synchronized fun score(v: FloatArray?): Double {
        if (v == null || !active() || vectors.isEmpty()) return Double.NaN
        return SpeakerVerify.fused(v, vectors)
    }

    /** نوبت تأییدشده‌ی مهمان: بردارش برای شناختن بهتر نگه داشته می‌شود (حداکثر [MAX_SAMPLES]) */
    @Synchronized fun learn(v: FloatArray?, frames: Int) {
        if (v == null || !active() || frames < SpeakerVerify.MIN_FRAMES) return
        vectors.add(v); while (vectors.size > MAX_SAMPLES) vectors.removeAt(0)
    }

    companion object {
        const val DURATION_MS = 5 * 60_000L
        /** اگر بعد از «به این صدا جواب بده» تا ۲ دقیقه کسی حرف نزد، اجازه بی‌صدا باطل می‌شود */
        const val CAPTURE_WINDOW_MS = 2 * 60_000L
        const val MAX_SAMPLES = 4
    }
}

/** تصمیم «به این نوبت جواب بدهم؟» وقتی قفل صدای صاحب گوشی روشن است. */
object OwnerGate {
    enum class Who { OPEN, OWNER, GUEST, CAPTURE_GUEST, IGNORE }

    data class Input(
        val lockOn: Boolean,
        val verdict: SpeakerVerify.Verdict,
        val ownerScore: Double,
        val frames: Int,
        val accept: Double,
        val reject: Double,
        val guestAwaiting: Boolean = false,
        val guestActive: Boolean = false,
        val guestScore: Double = Double.NaN,
        /** نوبت اولِ یک گفت‌وگوی تازه (بیدارباش یا دکمه): ادامه‌ی کوتاه پذیرفته نیست */
        val newSession: Boolean = false,
        /** گوینده‌ی پذیرفته‌شده‌ی نوبت قبلی همین گفت‌وگو */
        val sessionSpeaker: Who? = null,
        /** پخش دوباره‌ی یک ضبط (ReplayGuard) */
        val replay: Boolean = false,
        /** رونویسی خالی نبود (برای گرفتن مهمان: سرفه/صدای کوتاه مهمان حساب نمی‌شود) */
        val hasSpeech: Boolean = true,
        /** آستانه‌های مهمان برای موتور فعلی ([SpkEngines]) */
        val guestAccept: Double = GUEST_ACCEPT,
        val guestAcceptShort: Double = GUEST_ACCEPT_SHORT,
        val guestReject: Double = GUEST_REJECT,
        /**
         * ۲.۳۲.۱: صدای نوبت برای بردار صدا قابل اعتماد نیست — روی پخش خود ولورا با حذف پژواک ناکافی (ERLE زیر ۳ دسی‌بل): بردار
         * بیشتر مال آهنگ است تا گوینده (لاگ ۱۳:۳۰:۵۰: صاحب گوشی score=-0.03 روی آهنگ).
         */
        val unreliableAudio: Boolean = false,
        /**
         * ۲.۳۲.۲: بردار صدا روی صدای آلوده ساخته شد یا اصلاً بخش تمیزِ کافی نبود ([ClipAudit]): حرف وسط جواب ولورا، اسم روی آهنگ.
         * چنین امتیازی هرگز «صدای دیگر» حساب نمی‌شود.
         */
        val contaminated: Boolean = false,
        /**
         * ۲.۳۲.۶ (#۳): حرف وسط کار (نه نوبت اصلی گفت‌وگو). لاگ ۱۷:۱۹:۵۷–۱۷:۲۰:۰۹: REJECTED با امتیاز 0.24 (< مرز رد 0.33) روی صدای تمیز، ۱۱۸ قاب،
         * «owner session: not clearly another voice» ⇒ در صف و ۱۲ ثانیه بعد به‌عنوان دستور صاحب گوشی اجرا شد. حالا چنین حرفی فقط ثبت می‌شود.
         */
        val duringTask: Boolean = false
    )

    /** [pending]: پذیرفته ولی هنوز تأییدنشده (شروع گفت‌وگو با صدای کوتاه/آلوده)؛ نوبت تمیزِ بعدی دوباره سنجیده می‌شود */
    data class Decision(val who: Who, val reason: String, val pending: Boolean = false) {
        val answer get() = who != Who.IGNORE
        val guest get() = who == Who.GUEST || who == Who.CAPTURE_GUEST
    }

    fun decide(i: Input): Decision {
        if (!i.lockOn) return Decision(Who.OPEN, "lock off")
        if (i.replay) return Decision(Who.IGNORE, "replay")
        val s = i.ownerScore
        // مدل گوینده در دسترس نیست (فایل‌ها پاک شده‌اند): قفل نمی‌تواند تصمیم بگیرد؛ جواب داده می‌شود و در لاگ می‌آید
        if (i.verdict == SpeakerVerify.Verdict.UNAVAILABLE || i.verdict == SpeakerVerify.Verdict.OFF) return Decision(Who.OPEN, "speaker check unavailable")
        if (i.verdict == SpeakerVerify.Verdict.VERIFIED && !(i.guestActive && !i.guestScore.isNaN() && i.guestScore > s + GUEST_MARGIN))
            return Decision(Who.OWNER, "owner verified")
        val short = i.frames < SpeakerVerify.MIN_FRAMES
        // مهمان فعال و صدا به او شبیه‌تر است
        if (i.guestActive && !i.guestScore.isNaN() && (i.guestScore > s || i.verdict != SpeakerVerify.Verdict.VERIFIED)) {
            val thr = if (short) i.guestAcceptShort else i.guestAccept
            if (i.guestScore >= thr) return Decision(Who.GUEST, "guest match")
            if (!i.newSession && i.sessionSpeaker == Who.GUEST && short && i.guestScore >= i.guestReject && i.guestScore > s)
                return Decision(Who.GUEST, "guest short follow-up")
        }
        // «به این صدا جواب بده»: صدای بعدیِ متفاوت (نه صاحب گوشیِ تأییدشده)
        // ۲.۳۲.۳: نه روی صدای آلوده (حرف وسط جواب ولورا، اسم روی آهنگ): بردارش مال ولورا/آهنگ است یا اصلاً نیست و مهمان ۵ دقیقه
        // با صدای غلط/بی صدا «گرفته» می‌شد (بعد هیچ نوبتش شناخته نمی‌شد). منتظر نوبت تمیزِ بعدی می‌ماند.
        if (i.guestAwaiting && i.hasSpeech && !i.contaminated && i.verdict != SpeakerVerify.Verdict.VERIFIED) return Decision(Who.CAPTURE_GUEST, "next different voice")
        val guestCloser = i.guestActive && !i.guestScore.isNaN() && (s.isNaN() || i.guestScore >= s)
        val other = clearlyOther(i)
        // ۲.۳۲.۲ (سیاست امن): در گفت‌وگویی که صاحب گوشی شروع کرده، هیچ نوبتی «صدای دیگر» نیست مگر روی صدای تمیز، با دست‌کم
        // [CLEAR_OTHER_FRAMES] قاب گفتار (۲ ثانیه) و زیر مرز رد. لاگ ۲.۳۲.۱: صاحب گوشی روی صدای آلوده 0.08–0.16 و روی جمله‌ی کوتاهِ
        // تمیز 0.04–0.41 گرفت؛ این امتیازها با صدای دیگران هم‌پوشانی دارند و قابل اتکا نیستند.
        if (!i.newSession && i.sessionSpeaker == Who.OWNER && !guestCloser) {
            if (other) return Decision(Who.IGNORE, "other voice")
            if (i.duringTask && belowRejectClean(i)) return Decision(Who.IGNORE, "during task: below reject on clean audio (not executed)")
            return Decision(Who.OWNER, when {
                i.contaminated || i.unreliableAudio -> "owner session: audio has own playback, not scored"
                i.frames < SpeakerVerify.MIN_FRAMES -> "owner short follow-up"
                else -> "owner session: not clearly another voice"
            })
        }
        if (other) return Decision(Who.IGNORE, "other voice")
        if (guestCloser) return Decision(Who.IGNORE, "closer to the guest than to the owner")
        // شروع گفت‌وگو (یا نوبت بعد از اسم تنها): صدای کوتاه یا آلوده قابل سنجش نیست. پذیرفته می‌شود و نوبت تمیزِ بعدی دوباره سنجیده
        // می‌شود (کار حساس همچنان با «تأییدنشده» گیت می‌شود: قفل گوشی/پرسش). تا ۲.۳۲.۱ این‌جا بی‌صدا نادیده می‌ماند و صاحب گوشی پشت در می‌ماند.
        if (i.newSession || i.sessionSpeaker == null || i.sessionSpeaker == Who.OWNER)
            return Decision(Who.OWNER, when {
                i.contaminated || i.unreliableAudio -> "session start on contaminated audio → accepted, verify on next clean turn"
                i.frames < SpeakerVerify.MIN_FRAMES -> "session start too short to verify → accepted, verify on next clean turn"
                else -> "session start unsure → accepted, verify on next clean turn"
            }, pending = true)
        return Decision(Who.IGNORE, if (i.verdict == SpeakerVerify.Verdict.REJECTED) "other voice" else if (i.frames < SpeakerVerify.MIN_FRAMES) "too short to verify" else "not verified")
    }

    /** ۲.۳۲.۶: رد (زیر مرز رد) روی صدای تمیز با گفتار قابل سنجش ([SpeakerVerify.MIN_FRAMES])، حتی کوتاه‌تر از [CLEAR_OTHER_FRAMES] */
    fun belowRejectClean(i: Input): Boolean = i.verdict == SpeakerVerify.Verdict.REJECTED && !i.contaminated && !i.unreliableAudio &&
        i.frames >= SpeakerVerify.MIN_FRAMES && !i.ownerScore.isNaN() && i.ownerScore < i.reject

    /** «آشکارا صدای دیگر»: رد، روی صدای تمیز، با گفتار کافی */
    fun clearlyOther(i: Input): Boolean = i.verdict == SpeakerVerify.Verdict.REJECTED && !i.contaminated && !i.unreliableAudio &&
        i.frames >= CLEAR_OTHER_FRAMES && !i.ownerScore.isNaN() && i.ownerScore < i.reject

    /**
     * لحظه‌ی شنیدن کلمه‌ی بیدارباش (پیش از بوق و گوی): فقط وقتی صدا آشکارا مال کس دیگری است (به اندازه‌ی کافی گفتار و زیر مرز رد)
     * بی‌صدا نادیده گرفته می‌شود. اسم تنها کوتاه است؛ نوبت دستورِ بعدش به‌طور کامل بررسی می‌شود.
     */
    fun wakeHitIgnored(lockOn: Boolean, score: Double, frames: Int, reject: Double, guestAwaiting: Boolean, guestActive: Boolean, guestScore: Double, guestReject: Double = GUEST_REJECT,
                       contaminated: Boolean = false): Boolean {
        if (!lockOn || score.isNaN() || guestAwaiting) return false
        // ۲.۳۲.۲: روی پخش (آهنگ در بافر بیدارباش) هرگز؛ و فقط با ۲ ثانیه گفتار تمیز (لاگ ۲.۳۲.۱: صاحب گوشی روی آهنگ 0.06–0.15 → بی‌بوق نادیده)
        if (contaminated) return false
        if (frames < CLEAR_OTHER_FRAMES) return false
        if (guestActive && !guestScore.isNaN() && guestScore >= guestReject) return false
        return score < reject
    }

    /**
     * جواب «آره/نه» برای یک کار حساس. با قفل روشن: صدای آشکارا دیگر پذیرفته نیست؛ وقتی مهمان فعال است یا کار را مهمان خواسته
     * ([ownerOnly])، فقط صاحب گوشی: جمله‌ی بلند باید تأیید شود و جمله‌ی کوتاه باید از مرز رد بالاتر و به صاحب گوشی شبیه‌تر از مهمان باشد.
     */
    fun confirmAccepted(lockOn: Boolean, ownerOnly: Boolean, verdict: SpeakerVerify.Verdict, ownerScore: Double, frames: Int, reject: Double, guestScore: Double,
                        contaminated: Boolean = false): Boolean {
        if (!lockOn) return true
        if (verdict == SpeakerVerify.Verdict.UNAVAILABLE || verdict == SpeakerVerify.Verdict.OFF) return !ownerOnly
        // ۲.۳۲.۲: «آره»ی کوتاه صاحب گوشی در گفت‌وگوی خودش: فقط صدای آشکارا دیگر رد می‌شود (امتیاز جمله‌ی کوتاه بی‌اعتبار است)
        if (!ownerOnly) return !(verdict == SpeakerVerify.Verdict.REJECTED && !contaminated && frames >= CLEAR_OTHER_FRAMES)
        if (verdict == SpeakerVerify.Verdict.REJECTED) return false
        if (!guestScore.isNaN() && guestScore + GUEST_MARGIN > ownerScore) return false
        if (frames >= SpeakerVerify.MIN_FRAMES) return verdict == SpeakerVerify.Verdict.VERIFIED
        return ownerScore >= reject
    }

    /** روی پخش با پژواک باقی‌مانده: فقط رد با این‌قدر گفتار (۱٫۵ ثانیه) «آشکارا صدای دیگر» است */
    const val UNRELIABLE_REJECT_FRAMES = 150
    /** کمتر از این تعداد قاب (۱۰ میلی‌ثانیه) در لحظه‌ی بیدارباش: قضاوت نمی‌شود (۲.۳۲.۲: همان [CLEAR_OTHER_FRAMES]) */
    const val WAKE_MIN_FRAMES = 200
    /** ۲.۳۲.۲: «آشکارا صدای دیگر» فقط با دست‌کم این‌قدر گفتار تمیز (۲ ثانیه) */
    const val CLEAR_OTHER_FRAMES = 200
    /** آستانه‌های پیش‌فرض مهمان (موتور اصلی CAM++؛ هر موتور مقدار خودش را دارد: [SpkEngines]) */
    const val GUEST_ACCEPT = 0.36
    const val GUEST_ACCEPT_SHORT = 0.42
    const val GUEST_REJECT = 0.22
    const val GUEST_MARGIN = 0.05
}

/** کارهایی که مهمان می‌تواند بخواهد. */
object GuestPolicy {
    enum class Rule { ALLOW, OWNER_CONFIRM, DENY }

    /** بی‌خطر: جواب، آهنگ و کنترل پخش، تایمر/آلارم، چراغ‌قوه */
    private val allow = setOf("say", "wait", "finish", "ask_user", "media_control", "set_alarm", "flashlight")
    /** حساس ولی قابل انجام با تأیید صوتی صاحب گوشی */
    private val ownerConfirm = setOf("place_call", "smart_call", "send_message", "share_file", "schedule_task", "open_url", "camera")

    fun rule(tool: String, kind: String = ""): Rule = when {
        tool in allow -> Rule.ALLOW
        tool == "play_media" -> if (kind.trim().lowercase() in LockTier.AUDIO_KINDS) Rule.ALLOW else Rule.OWNER_CONFIRM
        tool in ownerConfirm -> Rule.OWNER_CONFIRM
        // کار روی صفحه (لمس، تایپ، باز کردن اپ، تنظیمات)، حافظه، فایل‌ها، کارهای زمان‌بندی‌شده: هرگز برای مهمان
        else -> Rule.DENY
    }

    const val DENIED_PREFIX = "GUEST_DENIED:"
    const val DENIED_RESULT = "$DENIED_PREFIX این درخواست از صدای مهمان است (صاحب گوشی موقتاً اجازه داده) و این کار برای مهمان مجاز نیست " +
        "(تغییر تنظیمات، کار روی صفحه، حافظه و فایل‌ها فقط با صاحب گوشی). کوتاه و مؤدبانه بگو این کار را فقط صاحب گوشی می‌تواند بخواهد. ابزار دیگری امتحان نکن؛ finish کن."
    const val REFUSED_RESULT = "$DENIED_PREFIX صاحب گوشی این کارِ درخواستیِ مهمان را تأیید نکرد. کوتاه بگو انجام نشد. ابزار دیگری امتحان نکن؛ finish کن."

    /** یادداشت برای مدل در نوبت مهمان */
    const val MODEL_HINT = "(یادداشت برنامه: این نوبت از صدای مهمان است که صاحب گوشی موقتاً اجازه داده؛ جواب بده ولی اطلاعات شخصی صاحب گوشی " +
        "(حافظه، مخاطب‌ها، پیام‌ها، برنامه‌ها) را نگو. کار روی صفحه و تغییر تنظیمات برای مهمان مجاز نیست.)"

    /** پرسش از صاحب گوشی برای کار حساس مهمان (اِعراب‌دار برای گفتار) */
    fun ownerQuestion(tool: String, who: String): Pair<String, String> {
        val w = who.trim().take(40)
        return when (tool) {
            "place_call", "smart_call" -> if (w.isNotBlank()) "مهمان می‌خواد به «$w» زنگ بزنه؛ اجازه می‌دی؟" to "مِهمان می‌خواد به $w زَنگ بِزَنه؛ اِجازه می‌دی؟"
                else "مهمان می‌خواد زنگ بزنه؛ اجازه می‌دی؟" to "مِهمان می‌خواد زَنگ بِزَنه؛ اِجازه می‌دی؟"
            "send_message" -> if (w.isNotBlank()) "مهمان می‌خواد به «$w» پیام بده؛ اجازه می‌دی؟" to "مِهمان می‌خواد به $w پَیام بِده؛ اِجازه می‌دی؟"
                else "مهمان می‌خواد پیام بفرسته؛ اجازه می‌دی؟" to "مِهمان می‌خواد پَیام بِفرِسته؛ اِجازه می‌دی؟"
            else -> "مهمان یه کار حساس خواسته؛ اجازه می‌دی؟" to "مِهمان یه کارِ حَساس خواسته؛ اِجازه می‌دی؟"
        }
    }
}

/** ۲.۳۲: پارامترهای هر موتور بردار صدا (اندازه‌ها از سنجش در docs/specs/voice-lock-2.32.0.md §3). */
data class SpkParams(
    val acceptMin: Double, val acceptMax: Double, val defaultAccept: Double,
    val rejectMargin: Double, val rejectFloor: Double, val weakLoo: Double,
    val guestAccept: Double, val guestAcceptShort: Double, val guestReject: Double
)

object SpkEngines {
    /** Vosk x-vector (تلفنی ۸ کیلوهرتز، callhome): پشتیبان وقتی موتور اصلی در دسترس نیست */
    const val VOSK = "vosk-spk-0.4"
    /** CAM++ (3D-Speaker، ۱۶ کیلوهرتز) روی sherpa-onnx: موتور اصلی ۲.۳۲ */
    const val CAMPP = "campplus-zh-en-v1"

    val VOSK_PARAMS = SpkParams(acceptMin = 0.34, acceptMax = 0.50, defaultAccept = 0.40, rejectMargin = 0.10, rejectFloor = 0.12, weakLoo = 0.40,
        guestAccept = 0.40, guestAcceptShort = 0.46, guestReject = 0.26)
    val CAMPP_PARAMS = SpkParams(acceptMin = 0.30, acceptMax = 0.45, defaultAccept = 0.40, rejectMargin = 0.12, rejectFloor = 0.15, weakLoo = 0.50,
        guestAccept = 0.36, guestAcceptShort = 0.42, guestReject = 0.22)

    fun params(engine: String): SpkParams = if (engine == CAMPP) CAMPP_PARAMS else VOSK_PARAMS
    fun known(engine: String) = engine == VOSK || engine == CAMPP
}

/**
 * ۲.۳۲: بخش گفتارِ یک ضبط با انرژی (قاب‌های ۱۰ میلی‌ثانیه‌ای): کف نویز = صدک ۲۰، گفتار = ۱۰ دسی‌بل بالاتر از کف و بالاتر از کمینه‌ی مطلق.
 * بردار صدا فقط روی همین بخش (با کمی حاشیه) ساخته می‌شود و «قاب گفتار» برای حداقل طول گفتار شمرده می‌شود.
 */
object SpeechSpan {
    const val FRAME = 160
    data class Span(val start: Int, val end: Int, val speechFrames: Int)

    fun analyze(pcm: ShortArray, marginFrames: Int = 15): Span {
        val n = pcm.size / FRAME
        if (n == 0) return Span(0, 0, 0)
        val db = DoubleArray(n) { f ->
            var e = 0.0; val o = f * FRAME
            for (i in 0 until FRAME) { val v = pcm[o + i] / 32768.0; e += v * v }
            10 * kotlin.math.log10(e / FRAME + 1e-10)
        }
        val floor = db.sorted()[(n * 0.2).toInt().coerceAtMost(n - 1)]
        val thr = maxOf(floor + 10.0, -55.0)
        val sp = db.indices.filter { db[it] > thr }
        if (sp.isEmpty()) return Span(0, 0, 0)
        val a = (sp.first() - marginFrames).coerceAtLeast(0)
        val z = (sp.last() + marginFrames + 1).coerceAtMost(n)
        return Span(a * FRAME, z * FRAME, sp.size)
    }

    /**
     * ۲.۳۲.۲: فقط قاب‌های گفتار (با [hang] قاب حاشیه دو طرف هر تکه) پشت هم، برای بردار صدا. تا ۲.۳۲.۱ کل بازه‌ی اولین تا آخرین قاب
     * بلند (با مکث‌ها و هر صدای دیگری بین‌شان) به مدل داده می‌شد. [frames] = قاب‌های گفتار.
     */
    data class Voiced(val pcm: ShortArray, val frames: Int)

    fun voiced(pcm: ShortArray, hang: Int = 3): Voiced {
        val n = pcm.size / FRAME
        if (n == 0) return Voiced(ShortArray(0), 0)
        val db = DoubleArray(n) { f ->
            var e = 0.0; val o = f * FRAME
            for (i in 0 until FRAME) { val v = pcm[o + i] / 32768.0; e += v * v }
            10 * kotlin.math.log10(e / FRAME + 1e-10)
        }
        val floor = db.sorted()[(n * 0.2).toInt().coerceAtMost(n - 1)]
        val thr = maxOf(floor + 10.0, -55.0)
        val keep = BooleanArray(n)
        var speech = 0
        for (f in 0 until n) if (db[f] > thr) {
            speech++
            for (k in (f - hang).coerceAtLeast(0)..(f + hang).coerceAtMost(n - 1)) keep[k] = true
        }
        if (speech == 0) return Voiced(ShortArray(0), 0)
        val out = ShortArray(keep.count { it } * FRAME)
        var o = 0
        for (f in 0 until n) if (keep[f]) { System.arraycopy(pcm, f * FRAME, out, o, FRAME); o += FRAME }
        return Voiced(out, speech)
    }
}
