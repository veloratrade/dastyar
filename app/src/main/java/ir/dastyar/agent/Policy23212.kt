package ir.dastyar.agent

/**
 * ۲.۳۲.۱۲ — قانون‌های تازه از لاگ‌های گوشی ۲.۳۲.۱۱ (SM-A266B، ۰۰:۴۱–۰۰:۵۲) و تصمیم‌های صاحب پروژه (۲۰۲۶-۱۲-۲۱).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §28–§35). منطق خالص، بی اندروید، با تست جدولی `Policy23212Test`.
 */

// ───────────────────────────────── §28 one confirmation policy for every tool (owner-approved 2026-12-21)

/**
 * هر ابزاری که تا ۲.۳۲.۱۱ تأیید می‌خواست (تماس، پیام پیامک/پیام‌رسان، اشتراک فایل، تپ «ارسال» در اپ، پرداخت، حذف، نصب، تنظیم امنیتی…)
 * فقط از همین تابع می‌پرسد: نیت + هدف + پارامترها قطعی و صدا ≥ مرز همان پله ⇒ بی سؤال اجرا. فقط وقتی چیزی نامطمئن یا ناقص است ⇒ **یک** سؤال گفتاری.
 * تأیید دستی (دکمه/کارت/اعلان) وجود ندارد: سؤال باقی‌مانده فقط با صدا جواب داده می‌شود (§29).
 *
 * ۲.۳۲.۱۳ (تصمیم صاحب پروژه، ۲۰۲۶-۱۲-۲۱):
 *  - فهرست ALWAYS_ASK برداشته شد: پرداخت/حذف/نصب/تنظیم امنیتی هم همین قانون کلی را دارند (پله‌های صدا همان که بود).
 *  - **حداکثر یک سؤال برای هر اقدام** ([In.answeredOnce]): وقتی کاربر در همین کار به سؤالی درباره‌ی همین اقدام «آره» گفت، هیچ سؤال دومی
 *    («حذفش کنم؟»، «مطمئنی؟»، «بفرستم؟») دنبالش نمی‌آید؛ همان لحظه انجام می‌شود. هیچ جریانی تأییدها را زنجیر نمی‌کند.
 *  - برای پرداخت/حذف/نصب/تنظیم امنیتی آن یک سؤال **فقط هویت هدف** است («[X]، همینه؟») — [ask] = IDENTITY.
 *  - کارت به کارت (§36): تنها سؤال، یک بار بررسی اسم دارنده‌ی کارت مقصد پیش از زدن دکمه است ([CardTransfer]).
 */
object ConfirmPolicy {
    enum class D { RUN, ASK_ONE, NAME_CHECK, REFUSE }
    /** چیزی که نامطمئن/ناقص است (برای ساختن همان یک سؤال) */
    enum class Gap { TARGET, PARAMS, CHANNEL, VOICE }
    /** شکل همان یک سؤال: ترکیبی (مجهول‌ها)، فقط هویت هدف، یا بررسی اسم کارت به کارت */
    enum class Ask { NONE, COMBINED, IDENTITY, NAME_CHECK }

    /**
     * [targetCertain] مخاطب/اپ/مورد دقیقاً یکی (اسم دقیق، انتخاب کاربر، «بهش» = آخرین نفر)؛ شماره‌ی تازه‌ی بیرون از مخاطبین قطعی نیست.
     * [paramsCertain] متن پیام/فایل/زمان همان است که کاربر گفت. [channelKnown] سیم/اپ معلوم (جایی که لازم است).
     * [voiceOk] صدای همین درخواست ≥ مرز پله‌ی این ابزار (کار حساس: مرز حساس §16؛ تایپ خود صاحب گوشی = بله).
     * [answeredOnce] کاربر در همین کار به سؤالِ همین اقدام (همین خطر) «آره» گفته است. [transfer] گام کارت به کارت (§36)، وگرنه null.
     */
    data class In(val risk: SafetyGuard.Risk, val targetCertain: Boolean, val paramsCertain: Boolean = true,
                  val channelKnown: Boolean = true, val voiceOk: Boolean, val answeredOnce: Boolean = false,
                  val transfer: CardTransfer.In? = null)

    /** پرداخت/حذف/نصب/تنظیم امنیتی: سؤالِ (احتمالی) فقط هویت هدف است، نه «انجامش بدم؟» */
    val IDENTITY_ONLY: Set<SafetyGuard.Risk> = setOf(SafetyGuard.Risk.PAYMENT, SafetyGuard.Risk.DELETE, SafetyGuard.Risk.INSTALL, SafetyGuard.Risk.SETTINGS_SECURITY)

    fun gaps(i: In): List<Gap> = buildList {
        if (!i.targetCertain) add(Gap.TARGET)
        if (!i.paramsCertain) add(Gap.PARAMS)
        if (!i.channelKnown) add(Gap.CHANNEL)
        if (!i.voiceOk) add(Gap.VOICE)
    }

    /** تنها نقطه‌ی تصمیم */
    fun decide(i: In): D = when {
        i.risk == SafetyGuard.Risk.NONE && i.transfer == null -> D.RUN
        // حداکثر یک سؤال برای هر اقدام (کارت به کارت هم: «آره» به بررسی اسم ⇒ باقی دکمه‌های همان انتقال بی سؤال)
        i.answeredOnce -> D.RUN
        i.transfer != null -> when (CardTransfer.decide(i.transfer)) {
            CardTransfer.D.RUN -> D.RUN
            CardTransfer.D.NAME_CHECK -> D.NAME_CHECK
            CardTransfer.D.REFUSE -> D.REFUSE
        }
        gaps(i).isEmpty() -> D.RUN
        else -> D.ASK_ONE
    }

    /** شکل همان یک سؤال */
    fun ask(i: In): Ask = when (decide(i)) {
        D.ASK_ONE -> if (i.risk in IDENTITY_ONLY) Ask.IDENTITY else Ask.COMBINED
        D.NAME_CHECK -> Ask.NAME_CHECK
        else -> Ask.NONE
    }

    /** «آره» به سؤال این خطر برای باقی همین کار یادش می‌ماند؟ تماس نه: هر تماس یک شماره‌گیری است (ConfirmScope.leftoverUses) */
    fun remembersYes(risk: SafetyGuard.Risk): Boolean = risk != SafetyGuard.Risk.NONE && risk != SafetyGuard.Risk.CALL

    /** فقط سیم/کانال نامعلوم است (هدف و صدا قطعی): سؤال همان مجهول، نه «زنگ بزنم؟» */
    fun onlyChannel(i: In): Boolean = gaps(i) == listOf(Gap.CHANNEL)

    /** سؤال هویت: «[X]، همینه؟» — X اسم چیزی که پیدا شد (برنامه، فایل، مورد)؛ بی اسم ⇒ برچسب دکمه */
    fun identityQuestion(name: String): Pair<String, String> {
        val x = name.replace(Regex("\\s+"), " ").trim().take(60).ifBlank { "همین" }
        return "$x، همینه؟" to "$x، هَمینه؟"
    }
}

/**
 * §28 برای پیام در پیام‌رسان (تلگرام/واتساپ/… با لمس صفحه): قطعیت از خود درخواست کاربر، نه حدس مدل.
 * قطعی = درخواست این کار گیرنده و متن را دارد ([MessageSlots])، متن آماده‌ی ارسال همان متن است، و اسم گیرنده روی صفحه‌ی گفت‌وگو دیده می‌شود.
 */
object MessageCertainty {
    data class Out(val targetCertain: Boolean, val paramsCertain: Boolean, val recipient: String?)

    private fun n(s: String) = ConfirmScope.normDraft(s)

    fun of(requests: List<String>, draft: String?, screenText: String): Out {
        val slots = requests.asSequence().mapNotNull { r -> try { MessageSlots.parse(r) } catch (_: Throwable) { null } }
            .firstOrNull { it.recipient != null && it.text != null } ?: return Out(false, false, null)
        val who = slots.recipient!!
        val d = n(draft.orEmpty()); val t = n(slots.text!!)
        val params = d.isNotEmpty() && (d == t || (t.length >= 2 && d.contains(t) && d.length <= t.length + 12))
        val screen = n(screenText)
        val core = n(who).split(' ').filter { it.length >= 2 && it !in setOf("جان", "جون", "خانم", "آقا") }
        val target = core.isNotEmpty() && core.all { w -> (" $screen ").contains(" $w") }
        return Out(target, params, who)
    }
}

// ───────────────────────────────── §29 voice-only confirmation (owner, 2026-12-21)

/**
 * هیچ تأیید دستی (دکمه، کارت پایین صفحه، کارت شناور، دکمه‌ی اعلان) نیست. سؤال باقی‌مانده‌ی §28 فقط با صدا: حداکثر [ATTEMPTS] بار گوش دادن؛
 * جوابِ روشن نیامد ⇒ کار انجام نمی‌شود و همان لحظه صادقانه گفته می‌شود (هیچ جریانی منتظر لمسی که نمی‌آید نمی‌ماند).
 */
object VoiceConfirm {
    enum class D { YES, NO, LISTEN_AGAIN, GIVE_UP }
    const val ATTEMPTS = 2
    /** سقف کل انتظار (بی دکمه دیگر ۹۰ ثانیه لازم نیست) */
    const val MAX_WAIT_MS = 30_000L

    /** [answer] جواب صوتی این بار (null = نشنید/نامطمئن)؛ [attempt] شماره‌ی همین بار (از ۱) */
    fun decide(answer: Boolean?, attempt: Int): D = when {
        answer == true -> D.YES
        answer == false -> D.NO
        attempt < ATTEMPTS -> D.LISTEN_AGAIN
        else -> D.GIVE_UP
    }

    const val GIVE_UP_TEXT = "جوابت رو نشنیدم؛ انجامش ندادم."
    const val GIVE_UP_SPOKEN = "جَوابِت رو نَشنیدَم؛ اَنجامِش نَدادَم."
}

// ───────────────────────────────── §30 orb touch (owner-approved 2026-12-21)

/**
 * اُرب داخل اپ (نشان سربرگ که هنگام صدا زدن پایین می‌آید). لمس کوتاه ⇒ اُرب به جای نشان برمی‌گردد و حرف/کار ادامه دارد؛
 * لمس طولانی (≥ [LONG_MS]) ⇒ اُرب بسته و حرف/کار متوقف (با لرزش کوتاه). کف دست / سطح بزرگ و چند انگشت ⇒ نادیده.
 * لاگ ۲.۳۲.۱۱ (۰۰:۴۲:۰۸، ۰۰:۴۲:۳۳، ۰۰:۴۲:۵۹، ۰۰:۴۳:۰۹، ۰۰:۵۰:۱۹): هر لمس بیرون اُرب گفت‌وگو را در لحظه‌ی ACTION_DOWN می‌بست.
 */
object OrbTouch {
    enum class D { IGNORE, DOCK, STOP, START }
    const val LONG_MS = 550L
    /** قطر لمس (touchMajor) بزرگ‌تر از این (dp) = کف دست/گونه. نوک انگشت ~۷–۱۲ میلی‌متر ≈ ۴۵–۷۵dp؛ ۱۲۰dp ≈ ۱۹ میلی‌متر */
    const val PALM_DP = 120f
    /** MotionEvent.getSize (۰..۱، نسبی به بیشینه‌ی صفحه‌ی لمسی) بزرگ‌تر از این = سطح بزرگ (انگشت معمولاً ۰٫۰۵–۰٫۲) */
    const val PALM_SIZE = 0.45f

    data class In(val downMs: Long, val pointers: Int, val touchMajorDp: Float, val size: Float, val sessionOrTask: Boolean, val orbOut: Boolean)

    fun palm(i: In): Boolean = i.touchMajorDp > PALM_DP || i.size > PALM_SIZE

    /** تنها نقطه‌ی تصمیم */
    fun decide(i: In): D = when {
        i.pointers > 1 || palm(i) -> D.IGNORE
        !i.sessionOrTask && !i.orbOut -> D.START
        i.downMs >= LONG_MS -> D.STOP
        else -> D.DOCK
    }
}

// ───────────────────────────────── §31 a full command is never a «yes»

/**
 * لاگ ۲.۳۲.۱۱ ۰۰:۵۲:۲۰ (خط ۴۶۸–۴۷۷): بعد از «کار قبلی نیمه‌کاره موند؛ ادامه بدم؟» جمله‌ی کامل «به سمانه زنگ بزن» به‌خاطر «بزن» = «آره» شد
 * و به‌جای تماس «ادامه بده» اجرا شد. قانون: جوابی که خودش یک دستور کامل است (فعل + مفعول/مخاطب) درخواست تازه است، نه «آره»؛
 * مگر همان اقدامِ پرسیده‌شده باشد («زنگ بزنم؟» ⇒ «آره زنگ بزن»).
 */
object AnswerKind {
    enum class K { YES, NO, NEW_REQUEST, OTHER }

    /** [verdict] = VoiceText.yesNoVerdict؛ [isCommand] = جمله یک دستور کامل است (ActionSafety.isAction / CallIntent / MessageSlots)؛ [sameAsAsked] همان اقدام سؤال */
    fun decide(verdict: String?, isCommand: Boolean, sameAsAsked: Boolean): K = when {
        verdict == "no" -> K.NO
        isCommand && !sameAsAsked -> K.NEW_REQUEST
        verdict == "yes" -> K.YES
        else -> K.OTHER
    }
}

// ───────────────────────────────── §32 voice evidence lives in one conversation

/**
 * لاگ ۲.۳۲.۱۱ خط ۱۷۰ و ۱۸۳: گفت‌وگوی تازه (newSession=true) با امتیاز 0.60 < مرز 0.65، ولی place_call با «0.68» از گفت‌وگوی قبلی
 * (خط ۱۰۷، بسته‌شده در ۱۴۹–۱۵۰) ALLOW شد. بهترین امتیاز/بردار «همین گفت‌وگو» با شروع هر گفت‌وگو پاک می‌شود.
 */
object SessionEvidence {
    /** امتیازی که برای کار حساس پذیرفته است: فقط از همین گفت‌وگو و تا سقف زمان */
    fun usable(scoreAt: Long, scoreSession: Long, currentSession: Long, now: Long, maxAgeMs: Long): Boolean =
        scoreSession == currentSession && now - scoreAt in 0..maxAgeMs
}

// ───────────────────────────────── §33 the asking model answers its own question

/**
 * لاگ ۲.۳۲.۱۱ خط ۱۲۶ → ۱۷۶/۱۸۲: سؤال مسیر سریع («… به چه اسمی سیو شده؟») ⇒ جواب کاربر با مدل سنگین کار (۶٫۲ ثانیه) رفت.
 * جواب سؤالی که مدل سبک (سریع یا light) پرسید با همان مدل سبک ادامه می‌یابد؛ اگر صفحه لازم شد، [ModelRoute.staysLight] سنگینش می‌کند.
 */
object ContinueModel {
    fun light(askedInQuick: Boolean, askedLight: Boolean): Boolean = askedInQuick || askedLight
}

// ───────────────────────────────── §34 contact from every transcript of the same turn

/**
 * لاگ ۲.۳۲.۱۱ خط ۱۰۵–۱۲۶: رونویسی «بسام همونه زنگ بزن» (مخاطب پیدا نشد) در حالی که رونویسی زنده‌ی همان صدا «به سمانه زنگ بزن» بود
 * (خط ۱۰۹) ⇒ سؤال اضافه‌ی «بسام توی گوشی به چه اسمی سیو شده؟». قانون: اسم مخاطب از همه‌ی رونویسی‌های همین نوبت (اجرا، زنده‌ی نهایی، بی‌زمینه)
 * سنجیده می‌شود. رونویسی اجرا اول؛ اگر مخاطب نداشت و دقیقاً یک رونویسی دیگر به یک مخاطب رسید ⇒ همان، ولی «نامطمئن» (یک سؤال §28).
 */
object TurnNames {
    enum class Hit { STRONG, WEAK, NONE }
    data class Cand(val who: String, val hit: Hit, val key: String = "")
    data class Pick(val who: String, val certain: Boolean, val why: String)

    /**
     * [primary] اسم از رونویسی اجرا؛ [alternates] اسم‌های رونویسی‌های دیگر همین صدا (زنده، بی‌زمینه)؛ [vosk] ۲.۳۲.۱۳ §39: اسم‌های حدس‌های
     * Vosk همین صدا به ترتیب رتبه — منبع سوم، فقط وقتی دو منبع اول هیچ مخاطبی ندادند: یک مخاطب (یا تنها مخاطب «قوی») ⇒ همان، نامطمئن.
     */
    fun pick(primary: Cand, alternates: List<Cand>, vosk: List<Cand> = emptyList()): Pick {
        if (primary.hit != Hit.NONE) return Pick(primary.who, primary.hit == Hit.STRONG, "primary transcript")
        val found = alternates.filter { it.hit != Hit.NONE }.distinctBy { it.key.ifBlank { it.who } }
        if (found.size == 1) return Pick(found[0].who, false, "other transcript of the same turn")
        if (found.size > 1) return Pick(primary.who, false, "transcripts name different contacts")
        val v = vosk.filter { it.hit != Hit.NONE }.distinctBy { it.key.ifBlank { it.who } }
        val strong = v.filter { it.hit == Hit.STRONG }
        return when {
            v.size == 1 -> Pick(v[0].who, false, "vosk n-best of the same turn")
            strong.size == 1 -> Pick(strong[0].who, false, "vosk n-best of the same turn (only strong match)")
            v.isEmpty() -> Pick(primary.who, false, "no transcript names a contact")
            else -> Pick(primary.who, false, "vosk guesses name different contacts")
        }
    }
}

// ───────────────────────────────── §35 contact index built once per contacts change

/**
 * لاگ ۲.۳۲.۱۱ خط ۱۱۵→۱۱۸ (۲٫۷ ثانیه) و ۱۸۳→۱۸۶ (۴٫۶ ثانیه) بین شروع place_call و نتیجه‌ی resolve با ۸۱۷ مخاطب. هر resolve همه‌ی مخاطب‌ها را
 * می‌خواند و برای هر کدام چند بار regex می‌ساخت. قانون: فهرست مخاطب‌ها و شکل پایه‌ی اسم‌ها یک بار ساخته و تا تغییر مخاطبین (یا [TTL_MS])
 * دوباره استفاده می‌شود؛ زمان خواندن و رتبه‌بندی در لاگ.
 */
object ContactCache {
    const val TTL_MS = 10 * 60_000L
    fun fresh(builtAt: Long, now: Long, changedAt: Long): Boolean = builtAt > 0 && changedAt <= builtAt && now - builtAt in 0..TTL_MS
}

// ───────────────────────────────── latency marks (diagnostics only)

/** «wake→first audio» فقط برای اولین صدای بعد از بیدارباش (سلام)؛ پایان هر دستور کاربر شمارش تازه‌ی «turn» است */
object LatencyMark {
    fun replaces(current: String, incoming: String): Boolean = incoming == "turn" || current != "wake" || incoming == "wake"
}
