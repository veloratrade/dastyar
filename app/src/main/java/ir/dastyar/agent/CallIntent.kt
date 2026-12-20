package ir.dastyar.agent

/**
 * تشخیص محلی دستور تماس (منطق خالص، با تست واحد) تا انتخاب ابزار تماس به مدل سپرده نشود:
 *  - «به علی زنگ بزن و بپرس امشب میاد؟» / «زنگ بزن به رستوران بگو …» → smart_call (who + goal)
 *  - «به علی زنگ بزن» / «با مامان تماس بگیر» → place_call
 * اگر جمله با این الگوها جور نبود (ضمیر، چند کار، توضیح اضافه)، null و تصمیم با مدل است.
 */
object CallIntent {
    data class Call(val who: String, val goal: String) {
        val smart: Boolean get() = goal.isNotBlank()
        val tool: String get() = if (smart) "smart_call" else "place_call"
    }

    private const val VERB = "(?:یه |یک )?(?:زنگ بزن(?:ی|ید|ین)?|تماس بگیر(?:ی|ید|ین)?)"
    private const val GOAL_VERB = "(?:بپرس|بپرسی|بپرسید|بگو|بگی|بگید|بگین|سوال کن|سئوال کن|خبر بده|یاداوری کن|یادآوری کن|هماهنگ کن|رزرو کن|وقت بگیر|تشکر کن|عذرخواهی کن|دعوت کن|پیگیری کن|ببین)"
    private const val PRONOUN = "(?:(?:ازش|ازشون|بهش|بهشون|ازش هم|بهش هم|از اون|به اون)\\s+)?"

    private val lead = Regex("^(?:(?:ولورا|velora|لطفا|میشه|می شه|میتونی|می تونی|خواهش میکنم)\\s*[،,]?\\s*)+", RegexOption.IGNORE_CASE)
    private val toWho = Regex("^(?:به|ب)\\s+(.{1,48}?)\\s+$VERB(?:\\s+(.*))?$")
    private val withWho = Regex("^با\\s+(.{1,48}?)\\s+$VERB(?:\\s+(.*))?$")
    private val verbFirst = Regex("^$VERB\\s+(?:به|با)\\s+(.+)$")
    /** ۲.۲۵.۱: «زنگ بزن یوسف» (بی «به»)، «یوسف رو زنگ بزن»، «مامان زنگ بزن» */
    private val verbFirstBare = Regex("^$VERB\\s+(?!به\\s|با\\s|ب\\s)(.+)$")
    private val objRo = Regex("^(.{1,40}?)\\s+(?:رو|را)\\s+$VERB(?:\\s+(.*))?$")
    private val bare = Regex("^(\\S+(?:\\s\\S+)?)\\s+$VERB(?:\\s+(.*))?$")
    private val notWho = setOf("یه", "یک", "دوباره", "الان", "بعدا", "فوری", "سریع", "لطفا", "حتما", "خودت", "برام", "واسم", "بعد", "فردا", "امشب", "بازم", "باز", "میشه", "زود")
    private val goalHead = Regex("^(?:و\\s+)?$PRONOUN$GOAL_VERB(?:\\s|$)")
    private val goalInside = Regex("\\s(?:و\\s+)?$PRONOUN$GOAL_VERB(?:\\s|$)")
    private val soft = setOf("لطفا", "الان", "همین الان", "سریع", "فوری", "ممنون", "مرسی", "دیگه", "برام", "واسم")
    private val badWho = Regex("(زنگ|تماس|بزن|بگو|بپرس|پیام|آهنگ|اهنگ|ساعت|آلارم|الارم)")
    private val pronounOnly = setOf("اون", "او", "بهش", "همون", "همین", "اونا", "ایشون", "طرف")

    private fun n(s: String) = FaDigits.toLatin(FaText.norm(s)).trimEnd('.', '!', '؟', '?', '،', ' ')

    fun parse(text: String): Call? {
        // ۲.۲۵.۱: اسم بیدارباشِ تنظیم‌شده (مثلاً «سارا»)، نه فقط «ولورا»
        // ۲.۲۸.۱: گفتار روزمره به شکل پایه (CallNorm: «ب»، «یه زنگ به X بزن»، «مامانمو بگیر»، پرکننده‌ها …)
        val t = lead.replace(n(CallNorm.normalize(n(WakeName.stripLead(n(text)))).text), "").trim()
        if (t.isEmpty()) return null
        toWho.matchEntire(t)?.let { m -> return build(m.groupValues[1], m.groupValues[2]) }
        withWho.matchEntire(t)?.let { m -> return build(m.groupValues[1], m.groupValues[2]) }
        verbFirst.matchEntire(t)?.let { m -> return splitGoal(m.groupValues[1]) }
        verbFirstBare.matchEntire(t)?.let { m -> return splitGoal(m.groupValues[1]) }
        objRo.matchEntire(t)?.let { m -> return build(m.groupValues[1], m.groupValues[2]) }
        bare.matchEntire(t)?.let { m -> if (m.groupValues[1].split(' ').none { it in notWho }) return build(m.groupValues[1], m.groupValues[2]) }
        return null
    }

    private fun splitGoal(rest: String): Call? {
        if (goalHead.containsMatchIn(rest)) return null
        val g = goalInside.find(rest)
        return if (g == null) build(rest, "") else build(rest.substring(0, g.range.first), rest.substring(g.range.first))
    }

    private fun build(whoRaw: String, tailRaw: String): Call? {
        val who = whoRaw.trim().trimEnd('،', ',')
        if (who.isEmpty() || who in pronounOnly || who in notWho || badWho.containsMatchIn(who) || who.split(' ').size > 5) return null
        // ۲.۳۲.۱۱ §27: اسم خود دستیار هرگز مخاطب نیست
        if (Identity.isSelf(who, try { DastyarApp.app.prefs.wakePhrase } catch (_: Throwable) { "" })) return null
        // ۲.۲۸ (رفع باگ ممیزی): زمان داخل اسم مخاطب نرود («به سارا فردا زنگ بزن» → who=«سارا فردا»)؛ تماسِ زمان‌دار مال ScheduleIntent است
        // (عدد تنها مثل «۸۵» همان مخاطب/شماره است و SttScript.digitCallee جایگزینش می‌کند؛ فقط کنار اسم، زمان حساب می‌شود)
        val whoWords = who.split(' ')
        if (whoWords.size > 1 && whoWords.any { ir.dastyar.agent.schedule.TimeExprFa.isTimeToken(it) }) return null
        if (whoWords.size == 1 && whoWords[0].none { it.isDigit() || it in '۰'..'۹' } && ir.dastyar.agent.schedule.TimeExprFa.isTimeToken(whoWords[0])) return null
        val tail = tailRaw.trim()
        if (tail.isEmpty() || tail.split(' ').all { it in soft }) return Call(who, "")
        if (!goalHead.containsMatchIn(tail)) return null
        val goal = tail.removePrefix("و ").trim()
        // «بپرس» تنها هدف ندارد: مدل باید بپرسد چه چیزی
        if (goal.split(' ').size < 2) return null
        return Call(who, goal)
    }

    /**
     * «آره» به پیشنهاد تماسی که در جواب قبلی (متنی، بدون ask_user) آمده بود: همان دستور قبلی کاربر دوباره محلی خوانده می‌شود.
     * فقط تا [OFFER_MS] بعد از پیشنهاد معتبر است.
     */
    const val OFFER_MS = 2 * 60_000L
    private val offer = Regex("(زنگ بزنم|تماس بگیرم|بپرسم|بگیرمش|شماره ?گیری کنم)")

    fun afterOffer(prevUser: String, assistant: String, answer: String, ageMs: Long): Call? {
        if (ageMs !in 0..OFFER_MS) return null
        if (VoiceText.yesNoVerdict(answer) != "yes") return null
        if (!offer.containsMatchIn(FaText.norm(assistant))) return null
        return parse(prevUser)
    }

    /** پاسخ محلی بعد از اجرای تماس؛ null یعنی نتیجه به مدل داده شود (چند شماره، پیدا نشد، …). */
    data class Reply(val text: String, val speech: String?, val speak: Boolean = true, val success: Boolean = true)

    fun reply(call: Call, result: String, rejected: String): Reply? = when {
        result == rejected -> Reply("باشه، زنگ نزدم.", null, speak = false, success = false)
        // ۲.۲۷ (#11): تماس با شماره‌ی ناشناس (یا با صدای تأییدنشده) روی صفحه‌ی قفل و قفل باز نشد
        result.startsWith(LockTier.SUSPECT_PREFIX) -> Reply("این دستور وسط پخش صدا از خود گوشی شنیده شد؛ برای امنیت زنگ نزدم. وقتی پخشی نیست دوباره بگو.",
            "وَسَطِ پَخشِ صِدا شِنیدَم؛ بَرایِ اَمنیَّت زَنگ نَزَدَم. وَقتی پَخشی نیست دوباره بِگو.", success = false)
        result.startsWith(LockTier.LOCKED_PREFIX) -> Reply("گوشی قفله؛ برای این تماس اول قفل گوشی رو باز کن و دوباره بگو.",
            "گوشی قُفلِه؛ بَرایِ این تَماس اَوَّل قُفل رو باز کُن و دوباره بِگو.", success = false)
        result.startsWith("SMART_CALL_UNAVAILABLE") -> QuickTurn.fallbackReply(result).let { Reply(it.first, it.second, success = false) }
        result.startsWith(CallGuard.ALREADY_CALLED) -> Reply("تماس همین الان گرفته شده؛ دوباره زنگ نمی‌زنم.", null, success = false)
        result.startsWith(FinishGate.VERIFIED) && call.smart -> Reply("دارم به ${call.who} زنگ می‌زنم و خودم باهاش حرف می‌زنم؛ نتیجه رو بعد از تماس می‌گم.",
            "دارَم زَنگ می‌زَنَم و خودَم باهاش حَرف می‌زَنَم؛ نَتیجه رو بَعد اَز تَماس می‌گَم.")
        result.startsWith(FinishGate.VERIFIED) -> Reply("دارم به ${call.who} زنگ می‌زنم.", null)
        // ۲.۳۲.۱۰ §13: سیم همیشه انتخاب‌شده است؛ «خودت انتخاب کن» دیگر گفته نمی‌شود (لاگ ۲.۳۲.۹ ۲۲:۱۸:۰۳)
        result.startsWith("SIM_UNANSWERED") -> Reply("زنگ نزدم؛ بگو با سیم یک یا دو.", null, success = false)
        result.startsWith("NOT_CONFIRMED") -> Reply("شماره رو گرفتم ولی هنوز شروع تماس رو ندیدم.",
            "شُماره رو گِرِفتَم وَلی هَنوز شُروعِ تَماس رو نَدیدَم.", success = false)
        result.startsWith("شماره‌گیر با شماره") -> Reply("شماره‌گیر باز شد؛ دکمه‌ی سبز تماس رو خودت بزن (اجازه‌ی تماس مستقیم داده نشده).",
            "شُماره‌گیر باز شُد؛ دُکمه‌یِ سَبزِ تَماس رو خودِت بِزَن.", success = false)
        else -> null
    }
}

/**
 * سیاست شماره‌گیر (منطق خالص، با تست): مسیر کار هرگز با تپ روی صفحه‌ی شماره‌گیر/مخاطبین تماس نمی‌گیرد؛
 * تماس فقط با place_call یا smart_call. دکمه‌های داخل تماس (قطع، بلندگو، بی‌صدا) آزادند.
 */
object DialerPolicy {
    private val known = setOf(
        "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.samsung.android.incallui",
        "com.android.incallui", "com.android.contacts", "com.samsung.android.app.contacts", "com.google.android.contacts",
        "com.android.phone", "com.android.server.telecom", "com.oneplus.dialer", "com.miui.contacts", "com.asus.contacts", "com.huawei.contacts"
    )
    private val callButton = Regex("(^|[^a-z])(call|dial)|تماس|شماره ?گیری|برقراری|زنگ", RegexOption.IGNORE_CASE)
    private val inCallControl = Regex("(end|hang|decline|mute|speaker|hold|keypad)|پایان|قطع|رد کردن|بی ?صدا|بلندگو|نگه داشتن|صفحه کلید", RegexOption.IGNORE_CASE)

    const val REFUSAL = "رد شد: گرفتن تماس با تپ روی صفحه‌ی شماره‌گیر مجاز نیست. برای تماس فقط place_call (تماس عادی) یا smart_call (ولورا خودش حرف بزند) را بزن."

    fun isDialer(pkg: String): Boolean = pkg in known || pkg.contains("dialer", ignoreCase = true) || pkg.endsWith(".incallui")

    fun blocksTap(pkg: String, label: String): Boolean {
        if (!isDialer(pkg)) return false
        val l = FaText.norm(label)
        return callButton.containsMatchIn(l) && !inCallControl.containsMatchIn(l)
    }

    /** تپ مختصاتی در شماره‌گیر: هدف معلوم نیست؛ فقط کنترل‌های داخل تماس مجازند. */
    fun blocksTapXy(pkg: String, labelUnder: String): Boolean =
        isDialer(pkg) && !inCallControl.containsMatchIn(FaText.norm(labelUnder))
}

/** متن‌های تماس هوشمند ناموجود (منطق خالص، با تست). */
object SmartCallText {
    const val FALLBACK_TARGET = ConfirmScope.NEVER_PREAPPROVED + "plaincall:"

    /** یک جمله‌ی گفتاری: چرا تماس هوشمند نمی‌شود + پیشنهاد تماس عادی */
    fun offerSpeech(why: String): String {
        val reason = when {
            why.contains("خاموش است") -> "تَماسِ هوشمَند توی تَنظیماتِ وِلورا خاموشه."
            why.contains("روشن نیست") -> "دَستیارِ تَماسِ هوشمَند روشَن نیست؛ بَعد اَز ری‌اِستارت بایَد اَز تَنظیمات روشَنِش کُنی."
            why.contains("وای‌فای") || why.contains("Wi-Fi", ignoreCase = true) -> "تَماس‌ها اَلان اَز راهِ وای‌فای می‌رَن و مَن به صِداش دَسترِسی نَدارَم."
            why.contains("اندروید") -> "این نُسخه‌یِ اَندروید تَماسِ هوشمَند رو پُشتیبانی نِمی‌کُنه."
            why.contains("مسیر صدای تماس") -> "این گوشی صِدایِ تَماس رو دَر اِختیارِ مَن نِمی‌ذارِه."
            else -> "اَلان نِمی‌تونَم خودَم توی تَماس حَرف بِزَنَم."
        }
        return "$reason زَنگِ مَعمولی بِزَنَم؟"
    }
}
