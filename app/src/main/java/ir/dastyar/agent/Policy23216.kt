package ir.dastyar.agent

/**
 * ۲.۳۲.۱۶ — رفع‌های لاگ کوتاه گوشی و عیب‌یابی کامل «Velora 2.32.15 (105)»، ۲۰۲۶-۱۲-۲۱ ۱۳:۱۰–۱۳:۳۶.
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §77–§82). منطق خالص با تست جدولی `Policy23216Test`.
 * شواهد: docs/specs/evidence/device-2.32.15-full-diag.txt («diag N») و device-2.32.15-app-log.txt («line N»).
 */

// ───────────────────────────────── §77 «still speaking» on the lowered hold threshold only near real speech

/**
 * line 23/30: ضبط‌های ۷٫۷ و ۸٫۲ ثانیه‌ای با lowBand −۲۸٫۷/−۲۰٫۷ dB (line 25/32؛ صدای گفتار معمولاً −۵ تا −۱۵، line 9: −۱۱٫۷) و
 * «too little speech». در ۲.۳۲.۱۵ (§76) بعد از شروع حرف، هر قاب بالای نویز × ۱٫۶ (≈ ۴ dB) «هنوز حرف» بود، بی هیچ مرزی؛ نوسان
 * عادی نویز اتاق (قاب ۲۰ میلی‌ثانیه‌ای ±۳ dB) هر چند صد میلی‌ثانیه از آن می‌گذرد و سکوت پایانی (۶۰۰–۱۲۰۰ms) هیچ‌وقت کامل نمی‌شد.
 * قانون: آستانه‌ی پایینِ نگه‌داشت فقط تا [BRIDGE_MS] بعد از آخرین قاب «قوی» (بالای آستانه‌ی شروع) معتبر است؛ بعد از آن فقط قاب قوی
 * حرف حساب می‌شود. ته هجاهای آرام (که درست بعد از قاب قوی می‌آیند) هنوز نگه داشته می‌شوند. و آستانه‌ی پایین فقط وقتی کف نویز پایین است
 * ([QUIET_FLOOR])؛ در اتاق پرصدا فقط قاب قوی «هنوز حرف» است.
 */
object HoldBridge {
    const val BRIDGE_MS = 600
    /** ۲.۳۲.۱۶: آستانه‌ی پایین §76 فقط در اتاق ساکت (کف نویز کمتر از این، ≈ −۴۴ dBFS)؛ diag 68/84: کف ۱۰۰۰ و ۲۳۳ با صدای پس‌زمینه */
    const val QUIET_FLOOR = 200.0
    fun holdAllowed(noise: Double): Boolean = noise in 0.0..QUIET_FLOOR
    /** قاب «بلند» برای پایان حرف: قوی، یا بالای آستانه‌ی نگه‌داشت و هنوز نزدیک آخرین قاب قوی */
    fun loud(strong: Boolean, aboveHold: Boolean, sinceStrongMs: Int, bridgeMs: Int = BRIDGE_MS): Boolean =
        strong || (aboveHold && sinceStrongMs <= bridgeMs)
}

// ───────────────────────────────── §78 the speech the logs count is the speech that was measured

/**
 * diag 70/72 (line 23/25 کوتاه): «voiced=6900ms» در برابر «frames=0». لاگ کامل نشان داد کلیپ آهنگ بود (diag 76، 93) و سنجش صدا درست
 * صدای صاحب گوشی را پیدا نکرد. ولی دو عدد گمراه‌کننده بودند: voicedMs هر قاب بالای آستانه‌ی پایین نگه‌داشت را «گفتار» می‌شمرد، و وقتی بردار
 * ساخته نمی‌شد شمار قاب‌های گفتارِ سنجش در لاگ صفر چاپ می‌شد. قانون: voicedMs فقط قاب‌های «قوی» (بالای آستانه‌ی شروع) است و لاگ سنجش
 * شمار واقعی قاب‌های گفتارش را می‌نویسد. سنجش صدا خودش (SpeechSpan، مرزها، حداقل قاب) تغییری ندارد.
 */
object VoicedCount {
    fun add(voicedMs: Long, strong: Boolean, frameMs: Int = 20): Long = if (strong) voicedMs + frameMs else voicedMs
}

// ───────────────────────────────── §83 sustained background audio is not the owner speaking

/**
 * diag 68–76: نویز ۱۰۰۰ (اتاق ساکت ≈ ۶۰، diag 351)، ضبط ۷٫۷ ثانیه، voiced=6900ms، رونویسی «می‌زنه خبردار راهی شده علمدار» (شعر آهنگ)؛
 * diag 84–93: نویز ۲۳۳، ۸٫۲ ثانیه، «عباس، یاسر کرار، یاسر کرار…». صدای پیوسته‌ی پس‌زمینه «حرف» حساب شد، ضبط تمام نشد و بعد قفل صدا
 * (درست) صدای صاحب گوشی نیافت ⇒ IGNORE/REPEAT پشت هم. پخشی از خود گوشی در کار نبود (otherAudible=false، diag 65/81) پس تنها نشانه صوتی است.
 * قانون: بعد از شروع حرف، در هر پنجره‌ی [WINDOW_MS] اگر ≥ [LOUD_FRAC] قاب‌ها بالای کف × ۱٫۶ باشند و عمق تغییر سطح (صدک ۹۰ ÷ صدک ۱۰) کمتر از
 * [MAX_DEPTH] (گفتار بین هجاها و کلمه‌ها افت عمیق دارد؛ آهنگ/تلویزیون پیوسته است) ⇒ صدای پس‌زمینه: ضبط بسته می‌شود، رونویسی و سنجش صدا
 * نمی‌شود و یک بار در گفت‌وگو «صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو.» گفته می‌شود. امنیت سخت‌تر می‌شود، نه سست‌تر (متن آهنگ هرگز دستور نمی‌شود).
 */
class BackgroundAudio(private val windowMs: Int = WINDOW_MS, private val frameMs: Int = 20) {
    companion object {
        const val WINDOW_MS = 3000
        const val LOUD_FRAC = 0.8
        const val MAX_DEPTH = 3.0
        const val FLOOR_FACTOR = 1.6
    }
    private val n = windowMs / frameMs
    private val win = ArrayDeque<Double>()
    private var lastDepth = 0.0
    private var lastFrac = 0.0
    /** true = صدای پیوسته‌ی پس‌زمینه */
    fun feed(rms: Double, noise: Double): Boolean {
        win.addLast(rms); if (win.size > n) win.removeFirst()
        if (win.size < n || noise <= 0.0) return false
        val sorted = win.sorted()
        val p10 = sorted[n / 10]; val p90 = sorted[(n * 9) / 10]
        lastDepth = if (p10 > 0.5) p90 / p10 else Double.MAX_VALUE
        lastFrac = win.count { it > noise * FLOOR_FACTOR }.toDouble() / n
        return lastFrac >= LOUD_FRAC && lastDepth < MAX_DEPTH
    }
    fun why(): String = "loud ${(lastFrac * 100).toInt()}% of ${windowMs}ms, level depth ${"%.1f".format(java.util.Locale.US, lastDepth)}×"
}

/** §83: جمله‌ی یک‌باره‌ی صدای پس‌زمینه در هر گفت‌وگو؛ بار دوم گفت‌وگو بسته می‌شود (جمله قبلاً گفته شده — بی‌صدا نیست) */
object BackgroundLine {
    const val SHOWN = "صدای پس‌زمینه زیاده؛ نزدیک‌تر بگو."
    const val SPOKEN = "صِدایِ پَس‌زَمینه زیادِه؛ نَزدیک‌تَر بِگو."
    enum class D { SAY_AND_LISTEN, CLOSE }
    fun decide(timesThisSession: Int): D = if (timesThisSession <= 1) D.SAY_AND_LISTEN else D.CLOSE
}

// ───────────────────────────────── §84 STT context is ready before the turn ends

/**
 * diag 355–361: ضبط ۱۳:۳۵:۵۷٫۳۴۴ تمام شد ولی رونویسی (خط gain/hedge که درست پیش از ارسال است) ۱۳:۳۶:۰۰٫۹۰۲ شروع شد — ۳٫۵ ثانیه؛ تنها کارِ
 * بینشان در کد ساختن واژه‌نامه‌ی رونویسی است (پرس‌وجوی مخاطبین و اپ‌ها، کش ۵ دقیقه؛ آخرین گفت‌وگو ۲۴ دقیقه پیش بود). صاحب گوشی ۱۳:۳۶:۰۱٫۷
 * در حالت «فکر» لمس طولانی کرد. قانون: کش واژه‌نامه در شروع هر ضبط نوبت (موازی با گوش دادن) گرم می‌شود اگر کهنه است.
 */
object VocabWarm {
    const val TTL_MS = 5 * 60_000L
    fun needed(cachedAt: Long, now: Long): Boolean = cachedAt <= 0L || now - cachedAt >= TTL_MS - 30_000L
}

// ───────────────────────────────── §79 the name again mid-conversation: a short «بله؟», never a hello

/**
 * line 17: وسط گفت‌وگو (بعد از «دوباره بگو»)، فقط اسم ⇒ «سلام، بفرمایید.». کامنت ۲.۳۲.۱ می‌گفت «اسمِ دوباره وسط گفت‌وگو: فقط
 * «جانم؟»/«بله؟»» ولی انتخاب از همه‌ی سلام‌ها بود. قانون: وسط گفت‌وگو فقط جمله‌های کوتاه ([WakeGreeting.SHORT]).
 */
object MidName {
    fun allowed(midConversation: Boolean, ids: Set<Int>): Set<Int> =
        if (!midConversation) ids else ids.filter { id -> WakeGreeting.SHORT.any { it.id == id } }.toSet()
}

// ───────────────────────────────── §80 greeting timing from this turn, not from an old wake

/**
 * line 18 (diag 62): «hit→greeting audio 12946ms» برای سلامِ وسط گفت‌وگو، از بیدارباش ۱۳:۱۱:۲۱. قانون: برای اسمِ دوباره وسط گفت‌وگو،
 * زمان سلام از پایان همان حرف است («end-of-speech→greeting audio»)؛ فقط سلامِ خود بیدارباش از لحظه‌ی بیدارباش.
 */
object GreetTiming {
    fun line(hitAt: Long, speechEndAt: Long, now: Long): String? = when {
        speechEndAt > 0L -> "timing: end-of-speech→greeting audio ${now - speechEndAt}ms"
        hitAt > 0L -> "timing: hit→greeting audio ${now - hitAt}ms"
        else -> null
    }
}

// ───────────────────────────────── §81 a listening window that heard nothing ends with an honest short line

/**
 * line 68–75: سلام «بله؟»، ضبط شروع شد (۱۳:۳۵:۵۳) و ۹ ثانیه بعد بیدارباش دوباره گوش می‌داد، بی هیچ جمله‌ای. کد ۲.۳۲.۱۵: بعد از سلام/«دوباره
 * بگو» اگر کسی حرف نزد، گفت‌وگو بی‌صدا بسته می‌شد. قانون: پنجره‌ای که خود ولورا باز کرد (سلام یا خواهش تکرار) و چیزی نشنید، با یک جمله‌ی
 * کوتاه و صادق بسته می‌شود. روی موزیک (نوبت پیگیری بی اسم)، در تماس، و وقتی میکروفون خطا داد (جمله‌ی خودش را گفته) بی‌صدا می‌ماند.
 */
object NothingHeard {
    const val SHOWN = "چیزی نشنیدم."
    const val SPOKEN = "چیزی نَشِنیدَم."
    enum class D { SAY, QUIET }
    fun decide(windowOpenedByVelora: Boolean, mediaFollowUp: Boolean, inCall: Boolean, micFailed: Boolean, pendingQuestion: Boolean): D = when {
        mediaFollowUp || inCall || micFailed || pendingQuestion -> D.QUIET   // سؤال باز: مسیر خودش («منتظر جوابتم») را دارد
        windowOpenedByVelora -> D.SAY
        else -> D.QUIET
    }
}

// ───────────────────────────────── §82 the wake beep waits for the owner check: label it

/**
 * line 6: «hit→feedback 535ms (beep + orb)» در برابر line 66: «52ms (orb, cached greeting next)». کد: با قفل صدای صاحب گوشی، بوق و گوی
 * بعد از سنجش صدای لحظه‌ی بیدارباش (CAM++، روی رشته‌ی جدا) می‌آیند تا صدای دیگری بوق نگیرد؛ مسیر «فقط اسم» (BARE_NOW) این سنجش را ندارد.
 * رفتار عوض نشد (امنیت)؛ برچسب لاگ علت را می‌گوید.
 */
object FeedbackLabel {
    fun of(bare: Boolean, cached: Boolean, afterOwnerCheck: Boolean): String = when {
        bare && cached -> "orb, cached greeting next"
        afterOwnerCheck -> "beep + orb, after the owner voice check"
        else -> "beep + orb"
    }
}

// ───────────────────────────────── §87 one «say it again» per conversation

/**
 * diag 59–96: «دوباره بگو» (۱۳:۱۱:۲۴، نوبت بیدارباش) → اسم → سلام → IGNORE (retried، ۱۳:۱۱:۴۵) → باز REPEAT و «دوباره بگو» (۱۳:۱۱:۵۶).
 * علت در کد: پرچم repeatAsked بعد از هر تصمیم دروازه پاک می‌شد، پس بعد از یک IGNORE نوبت بعدی دوباره «اولین بار» حساب می‌شد و حلقه
 * «دوباره بگو → نادیده → دوباره بگو» ساخته می‌شد. قانون: در هر گفت‌وگو حداکثر [MAX_PER_SESSION] بار «دوباره بگو» (همان جمله‌ی SAY_REPEAT)؛
 * بعد از آن نوبت نامطمئن مثل «بار دوم» نادیده می‌ماند (GreetFlow تا سقف خودش گوش می‌دهد و بعد می‌بندد). امنیت همان است: هیچ نوبت نامطمئنی اجرا نمی‌شود.
 */
object RepeatOnce {
    const val MAX_PER_SESSION = 1
    fun retried(askedLastTurn: Boolean, saidThisSession: Int): Boolean = askedLastTurn || saidThisSession >= MAX_PER_SESSION
}

// ───────────────────────────────── §88 a chat reopened from history continues with its own context

/**
 * درخواست صاحب پروژه (B، ۱۳:۴۵): باز کردن چت قبلی و «ادامه» مثل ChatGPT. تا این‌جا مدل فقط نوبت‌های حافظه از شروع رشته (startThread
 * هنگام باز کردن) یا، با حافظه‌ی خاموش، پیام‌های ۲۰ دقیقه‌ی اخیر را می‌دید؛ پس ادامه‌ی یک چت دیروزی بی زمینه بود. قانون: وقتی گفت‌وگوی
 * جاری از تاریخچه باز شده، چند جفت آخر همان گفت‌وگو (بی مرز سنی) زمینه‌ی مدل است؛ «گفت‌وگوی جدید» این حالت را تمام می‌کند. حافظه‌ی
 * بلندمدت ولورا (واقعیت‌ها، بایگانی همه‌ی چت‌ها) مثل قبل برای همه‌ی گفت‌وگوها مشترک است.
 */
object ReopenedContext {
    enum class Src { NONE, MEMORY, CHAT_RECENT, CHAT_ANY_AGE }
    fun source(continuing: Boolean, memOn: Boolean, reopened: Boolean): Src = when {
        continuing -> Src.NONE
        reopened -> Src.CHAT_ANY_AGE
        memOn -> Src.MEMORY
        else -> Src.CHAT_RECENT
    }
    fun pick(continuing: Boolean, memOn: Boolean, reopened: Boolean, memRecent: () -> List<Pair<String, String>>,
             chatRecent: (anyAge: Boolean) -> List<Pair<String, String>>): List<Pair<String, String>> = when (source(continuing, memOn, reopened)) {
        Src.NONE -> emptyList()
        Src.MEMORY -> memRecent()
        Src.CHAT_RECENT -> chatRecent(false)
        Src.CHAT_ANY_AGE -> chatRecent(true)
    }
}
