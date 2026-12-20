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

/**
 * تصمیم «به این نوبت جواب بدهم؟» وقتی قفل صدای صاحب گوشی روشن است — **یک دروازه برای همه‌ی مسیرها** (۲.۳۲.۷).
 *
 * همه‌ی ورودی‌های صوتی از همین [decide] می‌گذرند: نوبت بیدارباش، نوبت بعدی گفت‌وگو، حرف وسط جواب ولورا (barge-in)، حرف وسط کار،
 * جواب آره/نه ([confirmAccepted] همین جدول را صدا می‌زند)، درخواست صف‌شده و مهمان. جدول قانون (docs/specs/policy-rules.md §1):
 *
 *  | شاهد صدا ([Evidence])                    | نتیجه                                                            |
 *  |------------------------------------------|------------------------------------------------------------------|
 *  | VERIFIED                                 | صاحب گوشی → اجرا                                                 |
 *  | REJECTED (تمیز، ≥ [CLEAR_OTHER_FRAMES])  | نادیده، بی‌صدا                                                    |
 *  | VERIFIED روی صدای آلوده فقط به آهنگ خودِ ولورا (۲.۳۲.۸) | صاحب گوشی (آهنگ شباهت را فقط کم می‌کند)               |
 *  | SHORT در گفت‌وگوی «تأییدشده» و ≥ مرز رد   | صاحب گوشی (ادامه‌ی کوتاه؛ فقط بعد از یک نوبت VERIFIED همین گفت‌وگو) |
 *  | SHORT اولِ گفت‌وگو بعد از اسمِ VERIFIED همین بیدارباش (جدا سنجیده) و ≥ مرز رد (۲.۳۲.۸) | صاحب گوشی                    |
 *  | REJECTED بلندی که دو نیمه‌اش هم‌صدا نیستند (۲.۳۲.۸) | UNSURE (یک بار «دوباره بگو»)                                 |
 *  | UNSURE / SHORT / DIRTY / رد کوتاه        | یک بار «صدات رو درست نشناختم…» ([Who.REPEAT])؛ بار دوم یا وسط کار → نادیده |
 *
 * «نامطمئن» و «سنجیده‌نشده» هرگز «صاحب گوشی» نیست. تا ۲.۳۲.۶ پنج شاخه‌ی آسان‌گیر داشت (شروع گفت‌وگوی نامطمئن پذیرفته، «صدای دیگر» فقط
 * با ۲۰۰ قاب، صدای آلوده = صاحب گوشی، …) و لاگ ۱۸:۱۷:۳۷ ۲.۳۲.۶ نشان داد صدای نفر دوم با «session start unsure → accepted» جواب گرفت.
 */
object OwnerGate {
    enum class Who { OPEN, OWNER, GUEST, CAPTURE_GUEST, IGNORE, REPEAT }

    /** طبقه‌ی شاهد صدای یک نوبت (برای جدول قانون) */
    enum class Evidence { VERIFIED, REJECTED, UNSURE, SHORT, DIRTY }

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
        /** نوبت اولِ یک گفت‌وگوی تازه (بیدارباش یا دکمه) */
        val newSession: Boolean = false,
        /** گوینده‌ی پذیرفته‌شده‌ی نوبت قبلی همین گفت‌وگو */
        val sessionSpeaker: Who? = null,
        /** پخش دوباره‌ی یک ضبط (ReplayGuard) */
        val replay: Boolean = false,
        /** رونویسی خالی نبود (برای گرفتن مهمان: سرفه/صدای کوتاه مهمان حساب نمی‌شود) */
        val hasSpeech: Boolean = true,
        val guestAccept: Double = GUEST_ACCEPT,
        val guestAcceptShort: Double = GUEST_ACCEPT_SHORT,
        val guestReject: Double = GUEST_REJECT,
        /** روی پخش خود ولورا با حذف پژواک ناکافی: بردار بیشتر مال آهنگ است */
        val unreliableAudio: Boolean = false,
        /** بردار روی صدای آلوده ساخته شد یا بخش تمیزِ کافی نبود ([ClipAudit]) */
        val contaminated: Boolean = false,
        /** حرف وسط کار: نمی‌شود پرسید «دوباره بگو»؛ هر چیز جز تأیید/مهمان نادیده */
        val duringTask: Boolean = false,
        /** ۲.۳۲.۷: صاحب گوشی در همین گفت‌وگو دست‌کم یک بار روی صدای تمیز VERIFIED شده است */
        val sessionVerified: Boolean = false,
        /** ۲.۳۲.۷: این نوبت جواب «صدات رو نشناختم، دوباره بگو» است — دوباره پرسیده نمی‌شود */
        val retried: Boolean = false,
        /**
         * ۲.۳۲.۸: تنها آلودگیِ صدا پخش‌کننده‌ی خود ولوراست (مرجع پخش زنده) و [verdict]/[ownerScore] از کل صدا (با آن بخش) است.
         * آهنگ خود ولورا صدای صاحب گوشی نیست و شباهت را فقط کم می‌کند؛ پس امتیاز ≥ پذیرش روی آن هنوز شاهد صاحب گوشی است (لاگ ۱۹:۲۲:۲۸
         * ۲.۳۲.۷: امتیاز 0.50 «VERIFIED» دور ریخته شد). زیر پذیرش همان DIRTY می‌ماند (هرگز رد).
         */
        val ownPlaybackOnly: Boolean = false,
        /** ۲.۳۲.۸: صدای اسمِ همین بیدارباش (جدا، بی چسباندن) روی صدای تمیز VERIFIED شد ⇒ مثل گفت‌وگوی تأییدشده برای دستور اول */
        val wakeNameVerified: Boolean = false,
        /** ۲.۳۲.۸: صدای بلند (≥ ۲ × [CLEAR_OTHER_FRAMES]) که دو نیمه‌اش هم‌صدا نیستند (یک نیمه ≥ مرز رد) ⇒ «آشکارا دیگری» نیست */
        val mixedSpeakers: Boolean = false,
    )

    data class Decision(val who: Who, val reason: String, val evidence: Evidence? = null) {
        /** فقط OPEN/OWNER/GUEST/CAPTURE_GUEST جواب می‌گیرند؛ REPEAT فقط جمله‌ی «دوباره بگو» */
        val answer get() = who != Who.IGNORE && who != Who.REPEAT
        val guest get() = who == Who.GUEST || who == Who.CAPTURE_GUEST
        val repeat get() = who == Who.REPEAT
    }

    /** طبقه‌ی شاهد (یک تعریف برای همه) */
    fun evidence(i: Input): Evidence {
        val dirty = i.contaminated || i.unreliableAudio
        // ۲.۳۲.۸: آلودگی فقط با آهنگ خود ولورا: امتیاز پذیرش هنوز شاهد است (آهنگ شباهت را فقط کم می‌کند)
        val ownOnly = i.contaminated && i.ownPlaybackOnly && !i.unreliableAudio
        if (i.verdict == SpeakerVerify.Verdict.VERIFIED && !dirty) return Evidence.VERIFIED
        if (i.verdict == SpeakerVerify.Verdict.VERIFIED && ownOnly && !i.ownerScore.isNaN() && i.ownerScore >= i.accept) return Evidence.VERIFIED
        if (dirty || i.ownerScore.isNaN()) return if (dirty) Evidence.DIRTY else Evidence.SHORT
        if (i.frames < SpeakerVerify.MIN_FRAMES) return Evidence.SHORT
        if (i.verdict == SpeakerVerify.Verdict.REJECTED && i.ownerScore < i.reject && i.frames >= CLEAR_OTHER_FRAMES && !i.mixedSpeakers) return Evidence.REJECTED
        return Evidence.UNSURE
    }

    fun decide(i: Input): Decision {
        if (!i.lockOn) return Decision(Who.OPEN, "lock off")
        if (i.replay) return Decision(Who.IGNORE, "replay")
        // مدل گوینده روی گوشی نیست (کتابخانه/فایل): قفل نمی‌تواند کار کند؛ «عیب‌یابی صدا» و اعلان ثبت دوباره این را نشان می‌دهند
        if (i.verdict == SpeakerVerify.Verdict.UNAVAILABLE || i.verdict == SpeakerVerify.Verdict.OFF) return Decision(Who.OPEN, "speaker check unavailable")
        val s = i.ownerScore
        val ev = evidence(i)
        val short = i.frames < SpeakerVerify.MIN_FRAMES
        // ── مهمان (همان قاعده‌های ۲.۳۲.۰؛ صدای آلوده هرگز مهمان را نمی‌گیرد و «مهمان» حساب نمی‌شود)
        val guestCloser = i.guestActive && !i.guestScore.isNaN() && (s.isNaN() || i.guestScore >= s)
        if (ev == Evidence.VERIFIED && !(i.guestActive && !i.guestScore.isNaN() && i.guestScore > s + GUEST_MARGIN)) return Decision(Who.OWNER, "owner verified", ev)
        if (ev != Evidence.DIRTY && i.guestActive && !i.guestScore.isNaN() && (i.guestScore > s || i.verdict != SpeakerVerify.Verdict.VERIFIED)) {
            val thr = if (short) i.guestAcceptShort else i.guestAccept
            if (i.guestScore >= thr) return Decision(Who.GUEST, "guest match", ev)
            if (!i.newSession && i.sessionSpeaker == Who.GUEST && short && i.guestScore >= i.guestReject && i.guestScore > s)
                return Decision(Who.GUEST, "guest short follow-up", ev)
        }
        if (i.guestAwaiting && i.hasSpeech && ev != Evidence.DIRTY && i.verdict != SpeakerVerify.Verdict.VERIFIED) return Decision(Who.CAPTURE_GUEST, "next different voice", ev)
        // ── صاحب گوشی: جدول قانون
        return when (ev) {
            Evidence.VERIFIED -> Decision(Who.IGNORE, "closer to the guest than to the owner", ev)
            Evidence.REJECTED -> Decision(Who.IGNORE, "other voice", ev)
            Evidence.SHORT -> if (i.sessionVerified && !guestCloser && i.sessionSpeaker == Who.OWNER && !s.isNaN() && s >= i.reject)
                Decision(Who.OWNER, "short follow-up in a verified owner session", ev)
                // ۲.۳۲.۸: دستور کوتاهِ اول بعد از اسمِ تأییدشده‌ی همین بیدارباش (هر دو جدا سنجیده؛ دستور هم ≥ مرز رد) — همان قاعده‌ی «ادامه‌ی کوتاه»
                else if (i.wakeNameVerified && i.newSession && i.sessionSpeaker == null && !guestCloser && !s.isNaN() && s >= i.reject)
                Decision(Who.OWNER, "short command after the owner's verified wake name", ev)
                else unsure(i, ev, if (s.isNaN()) "no voiceprint (too little speech)" else "too short to verify")
            Evidence.UNSURE -> if (guestCloser) Decision(Who.IGNORE, "closer to the guest than to the owner", ev) else unsure(i, ev, "unsure")
            Evidence.DIRTY -> unsure(i, ev, "audio overlaps Velora's own sound (not scored)")
        }
    }

    /** نامطمئن: یک بار «دوباره بگو»؛ دوباره نامطمئن یا وسط کار → نادیده. هرگز «صاحب گوشی». */
    private fun unsure(i: Input, ev: Evidence, why: String): Decision = when {
        i.duringTask -> Decision(Who.IGNORE, "during task: $why (not executed)", ev)
        i.retried -> Decision(Who.IGNORE, "$why again after asking to repeat", ev)
        else -> Decision(Who.REPEAT, "$why → ask to repeat once", ev)
    }

    /**
     * ۲.۳۲.۱۰ §16 — پذیرش پله‌ای به‌خاطر خطر کار (همان دروازه‌ی صدا، پیش از هر ابزار). کار کم‌خطر ([RiskTier.T.LOW]) با همان پذیرش نوبت.
     * کار حساس (فقط موتور CAM++، [SensitiveBar.applies]):
     *  ۱) امتیاز همین نوبت یا بهترین نوبتِ VERIFIED همین گفت‌وگو ≥ [bar] ([SensitiveBar.bar]) ⇒ انجام؛
     *  ۲) پیوستگی: میانگین بردار نوبتِ تأییدشده‌ی قبلی همین گفت‌وگو و این نوبت ≥ مرز + [SensitiveBar.COMBINED_MARGIN] ⇒ انجام؛
     *  ۳) وگرنه یک بار کوتاه «یه بار دیگه بگو» و نوبت دوم: نوبت دوم ≥ پذیرش، نوبت اول ≥ پذیرش و میانگین بردار دو صدا ≥ مرز + حاشیه ⇒ انجام؛
     *     بی بردار (نشد ترکیب کرد) ⇒ نوبت دوم به‌تنهایی ≥ مرز؛ نوبت دوم «نه/ولش کن» ⇒ لغو؛ وگرنه انجام نمی‌شود.
     * تایپ داخل اپ، قفل صدا خاموش، کار زمان‌بندی‌شده و مهمانِ مجاز (قاعده‌ی خودش) از این‌جا نمی‌گذرند.
     */
    enum class ActionD { ALLOW, ASK_SECOND, DENY }
    data class ActionIn(val lockOn: Boolean, val typed: Boolean, val tier: RiskTier.T, val turnScore: Double, val sessionBest: Double,
                        val bar: Double, val accept: Double, val second: Double? = null,
                        /** میانگین بردار نوبت تأییدشده‌ی قبلی همین گفت‌وگو و این نوبت (NaN = نیست) */
                        val continuity: Double = Double.NaN,
                        /** میانگین بردار این نوبت و نوبت دوم (NaN = بردار نبود) */
                        val combined: Double = Double.NaN,
                        /** نوبت دوم «نه/ولش کن» بود */
                        val secondCancelled: Boolean = false)
    fun forAction(i: ActionIn): Pair<ActionD, String> {
        fun f(x: Double) = if (x.isNaN()) "—" else "%.2f".format(java.util.Locale.US, x)
        if (!i.lockOn || i.typed) return ActionD.ALLOW to "lock off/typed"
        if (i.tier == RiskTier.T.LOW) return ActionD.ALLOW to "low risk (accept ${f(i.accept)})"
        val comb = i.bar + SensitiveBar.COMBINED_MARGIN
        val best = listOf(i.turnScore, i.sessionBest).filter { !it.isNaN() }.maxOrNull() ?: Double.NaN
        if (!best.isNaN() && best >= i.bar) return ActionD.ALLOW to "sensitive: ${f(best)} ≥ bar ${f(i.bar)}"
        if (!i.continuity.isNaN() && i.continuity >= comb) return ActionD.ALLOW to "sensitive: continuity ${f(i.continuity)} ≥ ${f(comb)}"
        val s2 = i.second ?: return ActionD.ASK_SECOND to "sensitive: ${f(best)} < bar ${f(i.bar)} → one «یه بار دیگه بگو»"
        if (i.secondCancelled) return ActionD.DENY to "sensitive: second utterance cancelled"
        if (s2.isNaN()) return ActionD.DENY to "sensitive: no second utterance"
        val first = if (best.isNaN()) Double.NaN else best
        val ok = if (!i.combined.isNaN() && !first.isNaN()) first >= i.accept && s2 >= i.accept && i.combined >= comb
            else s2 >= i.bar
        return (if (ok) ActionD.ALLOW else ActionD.DENY) to
            (if (!i.combined.isNaN() && !first.isNaN()) "sensitive: ${f(first)}+${f(s2)} combined ${f(i.combined)} vs ${f(comb)} (each ≥ ${f(i.accept)})"
             else "sensitive: second ${f(s2)} vs bar ${f(i.bar)} (no vectors to combine)")
    }
    const val SECOND_ASK_TEXT = "یه بار دیگه بگو."
    const val SECOND_ASK_SPOKEN = "یه بارِ دیگه بِگو."
    const val SENSITIVE_DENIED = "OWNER_NOT_SURE: صدای صاحب گوشی برای این کار حساس مطمئن شناخته نشد؛ کار انجام نشد. به کاربر کوتاه بگو صدایش برای این کار مطمئن شناخته نشد و می‌تواند قفل گوشی را باز کند یا تایپ کند. دوباره امتحان نکن."
    const val SENSITIVE_CANCELLED = "USER_CANCELLED: کاربر در نوبت دوم گفت نه؛ کار انجام نشد. فقط بگو «باشه.» و دوباره امتحان نکن."

    /** جمله‌ی «دوباره بگو» (متن، گفتار) برای [Who.REPEAT] — یک جمله برای همه‌ی مسیرها */
    fun repeatLine(ev: Evidence?): Pair<String, String> =
        if (ev == Evidence.SHORT) "صدات رو درست نشناختم؛ یه کم کامل‌تر بگو." to "صِدات رو دُرُست نَشِناختَم؛ یه کَم کامِل‌تَر بِگو."
        else "صدات رو درست نشناختم؛ یه بار دیگه بگو." to "صِدات رو دُرُست نَشِناختَم؛ یه بارِ دیگه بِگو."

    /** ۲.۳۲.۶: رد (زیر مرز رد) روی صدای تمیز با گفتار قابل سنجش */
    fun belowRejectClean(i: Input): Boolean = i.verdict == SpeakerVerify.Verdict.REJECTED && !i.contaminated && !i.unreliableAudio &&
        i.frames >= SpeakerVerify.MIN_FRAMES && !i.ownerScore.isNaN() && i.ownerScore < i.reject

    /** «آشکارا صدای دیگر»: همان [Evidence.REJECTED] */
    fun clearlyOther(i: Input): Boolean = evidence(i) == Evidence.REJECTED

    /**
     * لحظه‌ی شنیدن کلمه‌ی بیدارباش (پیش از بوق): فقط [Evidence.REJECTED] بی‌صدا نادیده می‌ماند. این تصمیم «پذیرش» نیست: هر چه از این‌جا
     * بگذرد، نوبت دستورش دوباره با [decide] سنجیده می‌شود (۲.۳۲.۷: «continue» دیگر یعنی «صاحب گوشی» نیست).
     */
    fun wakeHitIgnored(lockOn: Boolean, score: Double, frames: Int, reject: Double, guestAwaiting: Boolean, guestActive: Boolean, guestScore: Double, guestReject: Double = GUEST_REJECT,
                       contaminated: Boolean = false): Boolean {
        if (!lockOn || score.isNaN() || guestAwaiting) return false
        if (guestActive && !guestScore.isNaN() && guestScore >= guestReject) return false
        val v = if (score < reject) SpeakerVerify.Verdict.REJECTED else SpeakerVerify.Verdict.UNSURE
        return evidence(Input(true, v, score, frames, 1.0, reject, contaminated = contaminated)) == Evidence.REJECTED
    }

    /**
     * جواب «آره/نه» — همان [decide] (گفت‌وگو تا این‌جا تأییدشده است، چون سؤال فقط بعد از نوبت پذیرفته پرسیده می‌شود؛ دوباره پرسیدن
     * کار حلقه‌ی تأیید است، پس [Input.retried]). وقتی مهمان فعال است یا کار را مهمان خواسته ([ownerOnly]): فقط صاحب گوشیِ VERIFIED،
     * یا جمله‌ی کوتاه بالای مرز رد که به صاحب گوشی شبیه‌تر از مهمان است.
     */
    fun confirmAccepted(lockOn: Boolean, ownerOnly: Boolean, verdict: SpeakerVerify.Verdict, ownerScore: Double, frames: Int, reject: Double, guestScore: Double,
                        contaminated: Boolean = false): Boolean {
        if (!lockOn) return true
        if (verdict == SpeakerVerify.Verdict.UNAVAILABLE || verdict == SpeakerVerify.Verdict.OFF) return !ownerOnly
        if (ownerOnly) {
            if (contaminated || verdict == SpeakerVerify.Verdict.REJECTED) return false
            if (!guestScore.isNaN() && guestScore + GUEST_MARGIN > ownerScore) return false
            if (frames >= SpeakerVerify.MIN_FRAMES) return verdict == SpeakerVerify.Verdict.VERIFIED
            return !ownerScore.isNaN() && ownerScore >= reject
        }
        val d = decide(Input(true, verdict, ownerScore, frames, 1.0, reject, guestScore = guestScore, sessionSpeaker = Who.OWNER,
            contaminated = contaminated, sessionVerified = true, retried = true))
        return d.who == Who.OWNER
    }

    const val UNRELIABLE_REJECT_FRAMES = 150
    const val WAKE_MIN_FRAMES = 200
    /** «آشکارا صدای دیگر» (بی‌صدا نادیده) فقط با دست‌کم این‌قدر گفتار تمیز (۲ ثانیه)؛ رد کوتاه‌تر = نامطمئن → «دوباره بگو» */
    const val CLEAR_OTHER_FRAMES = 200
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

    /**
     * ۲.۳۲.۸: جای نمونه‌ای که نیمی از قاب‌های گفتار (همان تعریف [voiced]) پیش از آن است؛ برای سنجش جدای دو نیمه‌ی یک صدای بلند
     * (صاحب گوشی + تلویزیون/نفر دیگر پشت‌سرش). ۰ اگر گفتاری نیست.
     */
    fun halfSplit(pcm: ShortArray): Int {
        val n = pcm.size / FRAME
        if (n == 0) return 0
        val db = DoubleArray(n) { f ->
            var e = 0.0; val o = f * FRAME
            for (i in 0 until FRAME) { val v = pcm[o + i] / 32768.0; e += v * v }
            10 * kotlin.math.log10(e / FRAME + 1e-10)
        }
        val floor = db.sorted()[(n * 0.2).toInt().coerceAtMost(n - 1)]
        val thr = maxOf(floor + 10.0, -55.0)
        val total = db.count { it > thr }
        if (total == 0) return 0
        var c = 0
        for (f in 0 until n) if (db[f] > thr && ++c * 2 >= total) return (f + 1) * FRAME
        return n * FRAME
    }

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
