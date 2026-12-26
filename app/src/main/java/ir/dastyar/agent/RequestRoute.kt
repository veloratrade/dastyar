package ir.dastyar.agent

import org.json.JSONObject

/**
 * مسیر درخواست (منطق خالص، با تست):
 *  - QUICK: گپ، سؤال عمومی، یا دستور یک‌قدمی با ابزارهای مستقیم؛ بدون خواندن صفحه و اسکرین‌شات، مدل سبک و بدون فکر.
 *  - TASK: کار چندمرحله‌ای داخل اپ‌های دیگر یا هر چیزی که به دیدن صفحه نیاز دارد.
 */
object RequestRoute {
    enum class Mode { QUICK, TASK }

    private fun n(s: String) = FaDigits.toLatin(FaText.norm(s)).trimEnd('.', '!', '؟', '?', '،', ' ')

    /** اشاره به محتوای صفحه */
    private val screenRef = Regex("(روی|رو|تو|توی|داخل) ?صفحه|این صفحه|صفحه رو|اسکرول|این چیه|این چی ?ه|اینو (بخون|ببین|توضیح)|این پیام|این متن|این عکس|بخونش|چی جوابشو|چی جواب بدم|اینجا چی|چی نوشته")

    /** کار داخل یک اپ (چند قدم روی صفحه) */
    private val inAppVerb = Regex("لایک|کامنت|فالو|آنفالو|استوری|پست|ریپلای|پیدا کن|پیداش کن|بگرد|سرچ|جستجو|جست و جو|خرید|بخر|سفارش|رزرو|دانلود|نصب کن|حذف نصب|پاک کن|حذف کن|ذخیره کن|فوروارد|آپلود|ثبت نام|ثبت کن|لاگین|وارد شو|تنظیمات|فعال کن|غیرفعال کن|وای ?فای|بلوتوث|پیوست|فایل|pdf|اسکرین ?رکورد|ضبط")

    /** پیام‌رسان‌ها و اپ‌هایی که ابزار مستقیم ندارند */
    private val appNames = Regex("تلگرام|ایتا|روبیکا|اینستا|دیوار|اسنپ|تپسی|دیجی ?کالا|باسلام|جیمیل|ایمیل|توییتر|ایکس|یوتیوب|چت ?جی ?پی ?تی|chatgpt|telegram|instagram|gmail")

    /** چند کار پشت‌سرهم */
    private val multiStep = Regex("(^| )(و بعد|بعدش|سپس|بعد از اون|بعد هم|ادامه بده|دوباره|همونو|همون کار)( |$)")

    /** دستورهای یک‌قدمی که ابزار مستقیم دارند */
    private val deviceCmd = Regex("زنگ بزن|تماس بگیر|زنگ بزنی|پیامک|اس ?ام ?اس|sms|آهنگ|موزیک|موسیقی|پخش کن|بعدی|قبلی|قطعش کن|نگهش دار|استپ|pause|play|صدا(ش|شو|ی)? ?(رو )?(زیاد|کم|بیشتر|کمتر)|بی ?صدا|ولوم|چراغ ?قوه|فلش|آلارم|الارم|هشدار|ساعت ?زنگ|کوک کن|بیدارم کن|تایمر|اسکرین ?شات|اسکرینشات|عکس (از )?صفحه|از صفحه عکس|عکس بگیر|دوربین|برو (خونه|صفحه اصلی|عقب)|باز کن|اجرا کن")

    /** گپ و سؤال */
    private val chat = Regex("^(سلام|درود|خوبی|چطوری|مرسی|ممنون|مچکرم|خداحافظ|بای|شب بخیر|صبح بخیر|عالیه|باشه|اوکی|hi|hello|thanks)|کی هستی|اسمت|چه مدلی|چیه$|کیه$|کجاست$|کجاس$|چنده$|چند ?تاست$|چقدره$|یعنی چی|معنی|ترجمه|چطور(ی)? |چرا |کی (بود|هست|میاد|شروع)|چند سال|هوا|دما|جوک|توضیح بده درباره|درباره ")

    /** ۲.۳۲.۶: دستور یک‌قدمی گوشی (برای ActionSafety) */
    fun isDeviceCommand(text: String): Boolean = n(text).let { it.isNotEmpty() && deviceCmd.containsMatchIn(it) }

    fun classify(text: String): Mode {
        val t = n(text)
        if (t.isEmpty()) return Mode.QUICK
        if (screenRef.containsMatchIn(t)) return Mode.TASK
        // 2.32.48 §147 a: making/editing a video is a multi-step job in an editor (edit_plan is not a quick tool)
        if (EditCheck.isEditRequest(text)) return Mode.TASK
        val words = t.split(' ').size
        val multi = multiStep.containsMatchIn(t)
        val inApp = inAppVerb.containsMatchIn(t)
        val app = appNames.containsMatchIn(t)
        if (multi) return Mode.TASK
        // پیام در پیام‌رسان‌ها (تلگرام…) ابزار مستقیم ندارد
        if (app && (inApp || Regex("پیام|بفرست|بنویس|بگو").containsMatchIn(t))) return Mode.TASK
        if (deviceCmd.containsMatchIn(t) && !inApp && words <= 14) return Mode.QUICK
        if (inApp) return Mode.TASK
        if (chat.containsMatchIn(t) && words <= 16) return Mode.QUICK
        return if (words <= 8 && !app) Mode.QUICK else Mode.TASK
    }

    /** ۲.۲۵: چرا [classify] این مسیر را داد (برای لاگ «route: …»؛ همان ترتیب قاعده‌ها) */
    fun why(text: String): String {
        val t = n(text)
        if (t.isEmpty()) return "empty → quick"
        if (screenRef.containsMatchIn(t)) return "refers to the screen"
        if (EditCheck.isEditRequest(text)) return "video make/edit (§147)"
        val words = t.split(' ').size
        val inApp = inAppVerb.containsMatchIn(t)
        val app = appNames.containsMatchIn(t)
        if (multiStep.containsMatchIn(t)) return "multi-step wording"
        if (app && (inApp || Regex("پیام|بفرست|بنویس|بگو").containsMatchIn(t))) return "message/in-app action in a named app"
        if (deviceCmd.containsMatchIn(t) && !inApp && words <= 14) return "device command ($words words)"
        if (inApp) return "in-app verb"
        if (chat.containsMatchIn(t) && words <= 16) return "chat/question ($words words)"
        return if (words <= 8 && !app) "short ($words words)" else if (app) "names an app" else "long request ($words words)"
    }

    /** کار درباره‌ی همین صفحه است؟ (اسکرین‌شات از همان قدم اول) */
    fun aboutScreen(text: String): Boolean = screenRef.containsMatchIn(n(text))
}

/** ارقام فارسی/عربی ↔ لاتین */
object FaDigits {
    private const val FA = "۰۱۲۳۴۵۶۷۸۹"
    private const val AR = "٠١٢٣٤٥٦٧٨٩"
    fun toLatin(s: String): String = buildString(s.length) {
        s.forEach { c -> val i = FA.indexOf(c).takeIf { it >= 0 } ?: AR.indexOf(c); append(if (i >= 0) ('0' + i) else c) }
    }
    fun toFa(n: Int): String = n.toString().map { if (it in '0'..'9') FA[it - '0'] else it }.joinToString("")
    fun toFa(s: String): String = s.map { if (it in '0'..'9') FA[it - '0'] else it }.joinToString("")
}

/**
 * جواب‌هایی که بدون هیچ فراخوانی مدل داده می‌شوند: ساعت، تاریخ، باتری.
 * فقط برای پرسش کوتاه و روشن؛ «آلارم ساعت ۷ بذار» این‌جا نمی‌آید.
 */
object LocalFacts {
    enum class Kind { TIME, DATE, BATTERY }

    fun kind(text: String): Kind? {
        val t = FaDigits.toLatin(FaText.norm(text)).trimEnd('.', '!', '؟', '?', ' ')
        if (t.split(' ').size > 7) return null
        if (Regex("آلارم|الارم|هشدار|بذار|بزار|تنظیم|کوک|تایمر|زنگ|بیدار|[0-9]").containsMatchIn(t)) return null
        return when {
            Regex("ساعت (چند|چنده|چندِه)|چه ساعتی|ساعت رو بگو|ساعت چن|الان ساعت|what time").containsMatchIn(t) -> Kind.TIME
            Regex("امروز (چندمه|چندم|چه روزی|چه تاریخی|چیه)|تاریخ (امروز|چنده|رو بگو)|چندم (ماهه|ماه)|امروز چند شنبه|what.?s the date").containsMatchIn(t) -> Kind.DATE
            Regex("(باتری|شارژ)( گوشی| گوشیم)? (چنده|چند درصد|چقدره|چقدر|چند)|چقدر (شارژ|باتری) (دارم|داره|مونده)|battery").containsMatchIn(t) && !t.contains("شارژر") -> Kind.BATTERY
            else -> null
        }
    }

    /**
     * ۲.۲۵.۲: «هستی؟»، «سلام»، «صدامو داری؟» — جواب محلی بی هیچ فراخوانی مدل (لاگ ۲.۲۵.۱: «سارا هستی؟» ۵٫۵ ثانیه مدل سریع و
     * ۲۲٫۵ ثانیه تا اولین صدا). فقط وقتی کل جمله همین است (و حداکثر اسم دستیار/«خانم»/«عزیزم»)، نه «سلام، به مامان زنگ بزن».
     * (متن، گفتار) یا null.
     */
    /** ۲.۳۲.۴: با [natural] جمله از میان چند گونه (هرگز همان جمله‌ی دفعه‌ی قبل، [Vary]) */
    fun presence(text: String, natural: Boolean = false, rnd: Int = 0, vary: Vary = Vary.app): Pair<String, String>? {
        val t = FaText.norm(text).replace(Regex("[؟?!.،,]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return null
        val w = t.split(' ').filter { it.isNotBlank() && !WakeName.isName(it) && it !in presenceFillers }
        if (w.isEmpty() || w.size > 5) return null
        val s = w.joinToString(" ")
        val greet = Regex("^(سلام|درود|سلامم|hi|hello|hey)( (عزیز|خوبی|خوبین|چطوری|وقت بخیر|وقتت بخیر|صبح بخیر|عصر بخیر|شب بخیر))?").find(s)
        val rest = (if (greet != null) s.substring(greet.range.last + 1) else s).trim()
        val hear = Regex("^(صدامو|صدام|صدای منو|منو) (داری|میشنوی|می شنوی|میاد|میره)( یا نه)?$|^(میشنوی|می شنوی)( صدامو)?$").matches(rest)
        val here = Regex("^(هستی|اونجایی|اینجایی|بیداری|حاضری|آماده ای|آماده‌ای|اماده ای)( یا نه)?$").matches(rest)
        return when {
            hear -> vary.pick("hear", Vary.HEAR, natural, rnd)
            here -> vary.pick("here", Vary.HERE, natural, rnd)
            greet != null && rest.isEmpty() ->
                if (Regex("خوبی|خوبین|چطوری").containsMatchIn(s)) vary.pick("hello_how", Vary.HELLO_HOW, natural, rnd)
                else vary.pick("hello", Vary.HELLO, natural, rnd)
            else -> null
        }
    }
    private val presenceFillers = setOf("خانم", "خانوم", "جان", "جون", "عزیزم", "ولورا", "velora", "دیگه", "ببینم")

    private val ones = listOf("صفر", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه", "ده", "یازده", "دوازده", "سیزده",
        "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده")
    private val tens = listOf("", "", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود")

    /** عدد ۰ تا ۱۰۰ به حروف (برای صدا) */
    fun words(n: Int): String = when {
        n < 20 -> ones[n.coerceAtLeast(0)]
        n == 100 -> "صد"
        n % 10 == 0 -> tens[n / 10]
        else -> "${tens[n / 10]} و ${ones[n % 10]}"
    }

    private fun h12(h: Int) = (h % 12).let { if (it == 0) 12 else it }

    /** (متن، صدا)، مثل «ساعت ۱۲ و ۳۵ دقیقه‌ست» */
    fun time(h: Int, m: Int): Pair<String, String> {
        val hh = h12(h)
        return if (m == 0) "ساعت ${FaDigits.toFa(hh)} تمومه." to "ساعَت ${words(hh)} تَمومه."
        else "ساعت ${FaDigits.toFa(hh)} و ${FaDigits.toFa(m)} دقیقه‌ست." to "ساعَت ${words(hh)} و ${words(m)} دَقیقه‌ست."
    }

    private val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
    private val monthsSpoken = listOf("فَروَردین", "اُردیبهِشت", "خُرداد", "تیر", "مُرداد", "شَهریوَر", "مِهر", "آبان", "آذَر", "دِی", "بَهمَن", "اِسفَند")
    private val weekdaysSpoken = listOf("یِکشَنبه", "دوشَنبه", "سه‌شَنبه", "چَهارشَنبه", "پَنجشَنبه", "جُمعه", "شَنبه")
    /** java.util.Calendar.DAY_OF_WEEK: ۱ = یکشنبه */
    private val weekdays = listOf("یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه")

    fun date(gy: Int, gm: Int, gd: Int, dayOfWeek: Int): Pair<String, String> {
        val (jy, jm, jd) = Jalali.fromGregorian(gy, gm, gd)
        val wd = weekdays[(dayOfWeek - 1).coerceIn(0, 6)]
        // ۲.۳۰.۱: «سهِ مهره» → «سه‌یِ مِهره» (اضافه‌ی درست بعد از «ه»ی بی‌صدا، «مِهر» نه «مُهر»)
        return "امروز $wd ${FaDigits.toFa(jd)} ${months[jm - 1]} ${FaDigits.toFa(jy)}ـه." to "اِمروز ${weekdaysSpoken[(dayOfWeek - 1).coerceIn(0, 6)]} ${Ezafe.attach(words(jd))} ${monthsSpoken[jm - 1]}ه."
    }

    fun battery(percent: Int, charging: Boolean): Pair<String, String> {
        val p = percent.coerceIn(0, 100)
        val tail = if (charging) " و داره شارژ می‌شه." else "."
        return "باتری ${FaDigits.toFa(p)} درصده$tail" to "باتری ${words(p)} دَرصَده$tail"
    }
}

/** تبدیل میلادی به شمسی (الگوریتم حسابی استاندارد) */
object Jalali {
    fun fromGregorian(gy: Int, gm: Int, gd: Int): Triple<Int, Int, Int> {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) { jy += (days - 1) / 365; days = (days - 1) % 365 }
        val jm = if (days < 186) 1 + days / 31 else 7 + (days - 186) / 30
        val jd = 1 + if (days < 186) days % 31 else (days - 186) % 30
        return Triple(jy, jm, jd)
    }
}

/**
 * تنظیم «فکر کردن» به تفکیک خانواده‌ی مدل:
 *  - Gemini 2.x: thinkingBudget (۰ = خاموش؛ pro حداقل ۱۲۸).
 *  - Gemini 3 و بعد (و نام‌های دیگر): thinkingLevel؛ اگر minimal پذیرفته نشد، low.
 * هر حالت یک زنجیره‌ی جایگزین دارد؛ هرگز بی‌صدا به «بدون تنظیم» (فکر پیش‌فرض و کند مدل) نمی‌رود.
 */
object ThinkingPolicy {
    enum class Want { MINIMAL, LOW, MEDIUM, HIGH }

    fun isBudgetFamily(model: String): Boolean = Regex("gemini-(1\\.|2\\.)").containsMatchIn(model.lowercase())

    /** سطح فکر کار چندمرحله‌ای: حداقل low (نه پیش‌فرض بالای مدل)؛ انتخاب بالاتر کاربر حفظ می‌شود */
    fun taskWant(pref: String): Want = when (pref) { "medium" -> Want.MEDIUM; "high" -> Want.HIGH; else -> Want.LOW }

    private fun level(l: String) = JSONObject().put("thinkingLevel", l)
    private fun budget(b: Int) = JSONObject().put("thinkingBudget", b)

    /** زنجیره‌ی thinkingConfig به ترتیب ترجیح */
    fun chain(model: String, want: Want): List<JSONObject> {
        val m = model.lowercase()
        if (isBudgetFamily(m)) {
            val pro = m.contains("pro")
            return when (want) {
                Want.MINIMAL -> listOf(budget(if (pro) 128 else 0), budget(128), budget(512))
                Want.LOW -> listOf(budget(1024), budget(512))
                Want.MEDIUM -> listOf(budget(4096), budget(1024))
                Want.HIGH -> listOf(budget(16384), budget(4096))
            }
        }
        return when (want) {
            Want.MINIMAL -> listOf(level("minimal"), level("low"), budget(0))
            Want.LOW -> listOf(level("low"), budget(1024))
            Want.MEDIUM -> listOf(level("medium"), level("high"), budget(4096))
            Want.HIGH -> listOf(level("high"), budget(16384))
        }
    }

    /** خطای ۴۰۰ مربوط به thinkingConfig است؟ */
    fun isThinkingError(code: Int, body: String): Boolean = code == 400 && body.contains("thinking", ignoreCase = true)

    /**
     * ۴۰۰ «INVALID_ARGUMENT» بی‌اسمِ thinking وقتی درخواست thinkingConfig داشت: یک بار بدون آن امتحان می‌شود
     * (بعضی مدل‌ها پیام خطا را کلی می‌دهند)، نه این‌که کار با خطا تمام شود یا مدل کنار برود.
     */
    fun maybeConfigError(code: Int, body: String, hadThinking: Boolean): Boolean =
        hadThinking && code == 400 && !body.contains("API key", ignoreCase = true) &&
            (body.contains("INVALID_ARGUMENT") || body.contains("Unknown name", ignoreCase = true) || body.contains("generation_config", ignoreCase = true) || body.contains("generationConfig"))

    fun cacheKey(model: String, want: Want) = "think_ok_${model.trim()}_${want.name.lowercase()}"
}


/**
 * تاریخچه‌ای که مدل دیگری ساخته: بخش‌های thought حذف و thoughtSignature ها با مقدار رد اعتبارسنجی جایگزین می‌شوند
 * (امضای فکر هر مدل فقط برای همان مدل معتبر است).
 */
object ModelHistory {
    const val SKIP_SIGNATURE = "skip_thought_signature_validator"

    fun forOtherModel(contents: org.json.JSONArray) {
        for (i in 0 until contents.length()) {
            val c = contents.optJSONObject(i) ?: continue
            if (c.optString("role") != "model") continue
            val parts = c.optJSONArray("parts") ?: continue
            val out = org.json.JSONArray()
            var firstCall = true
            for (j in 0 until parts.length()) {
                val p = parts.optJSONObject(j) ?: continue
                if (p.optBoolean("thought", false)) continue
                if (p.has("functionCall")) {
                    if (firstCall || p.has("thoughtSignature")) p.put("thoughtSignature", SKIP_SIGNATURE)
                    firstCall = false
                } else if (p.has("thoughtSignature")) p.remove("thoughtSignature")
                out.put(p)
            }
            if (out.length() == 0) out.put(org.json.JSONObject().put("text", "…"))
            c.put("parts", out)
        }
    }
}


/**
 * مسیر سریع دقیقاً یک فراخوانی مدل است (منطق خالص، با تست): بعد از اجرای ابزارهای همان یک نوبت،
 * یا جواب محلی و پایان، یا رفتن به مسیر کار (با صفحه)؛ هرگز «قدم دوم سریع».
 */
/** ۲.۲۵: خلاصه‌ی نتیجه‌ی ابزارهای مسیر سریع برای لاگ «route: quick → task» (منطق خالص، با تست) */
object RouteLog {
    fun detail(results: List<Pair<String, String>>): String =
        results.joinToString("; ", prefix = "[", postfix = "]") { (name, res) -> "$name → ${res.replace('\n', ' ').take(90)}" }
}

object QuickTurn {
    enum class Next { REPLY_LOCAL, REPLY_FAILED, REJECTED, CALL_FALLBACK, CALL_BLOCKED, CALL_SENT, TASK }

    /** ۲.۳۲.۱۱ §18: موفق فقط با [ToolOutcome] (یک قانون؛ قبلاً فهرست پیشوندهای شکست بود و «SIM_UNANSWERED» در آن نبود ⇒ «انجام شد.» — لاگ ۲۳:۴۸:۰۱) */
    private fun ok(res: String): Boolean = ToolOutcome.success(res)

    const val REJECTED_TEXT = ActionExecutorTexts.REJECTED

    /** @param results (اسم ابزار، نتیجه) به ترتیب اجرا */
    fun next(results: List<Pair<String, String>>, handoff: Set<String>, rejectedText: String = REJECTED_TEXT): Next {
        if (results.isEmpty()) return Next.TASK
        if (results.any { it.second == rejectedText }) return Next.REJECTED
        // تماس عادیِ جایگزین همین الان (با همان یک تأیید) گرفته شد: نوبت دوم مدل فقط خطر شماره‌گیری دوباره دارد
        if (results.any { it.second.startsWith("SMART_CALL_UNAVAILABLE") }) return Next.CALL_FALLBACK
        if (results.any { it.second.startsWith(CallGuard.ALREADY_CALLED) || it.second.startsWith(CallGuard.NO_CALL_COMMAND) }) return Next.CALL_BLOCKED
        // تماس فرستاده شد ولی شروعش هنوز دیده نشد: مسیر کار با صفحه‌ی شماره‌گیر کاری نمی‌کند (خطر تماس دوباره با تپ)
        if (results.any { (it.first == "place_call" || it.first == "smart_call") && it.second.startsWith("NOT_CONFIRMED") }) return Next.CALL_SENT
        // ۲.۳۲.۱۱ §18: نتیجه‌ی ناموفقی که جمله‌ی کاربرش را خودش دارد («زنگ نزدم؛ بگو با سیم یک یا دو.») همان گفته می‌شود، بی مدل
        if (results.any { ToolOutcome.of(it.second, rejectedText).let { o -> o.kind == ToolOutcome.Kind.FAILED && o.line != null } }) return Next.REPLY_FAILED
        if (results.any { it.first in handoff }) return Next.TASK
        if (results.all { ok(it.second) }) return Next.REPLY_LOCAL
        return Next.TASK
    }

    /** جمله‌ی نتیجه‌ی ناموفق برای [Next.REPLY_FAILED] */
    fun failedLine(results: List<Pair<String, String>>, rejectedText: String = REJECTED_TEXT): String =
        results.firstNotNullOfOrNull { ToolOutcome.of(it.second, rejectedText).takeIf { o -> o.kind == ToolOutcome.Kind.FAILED }?.line } ?: ToolOutcome.FAILED_LINE

    /** جواب صادقانه بعد از SMART_CALL_UNAVAILABLE: (متن، گفتار) */
    fun fallbackReply(result: String): Pair<String, String> {
        val why = result.substringAfter("SMART_CALL_UNAVAILABLE:").substringBefore(". به‌جایش").trim().take(160)
        val placed = result.contains(FinishGate.VERIFIED) || result.contains("شماره‌گیر")
        return if (placed) ("این بار خودم نمی‌تونم داخل تماس حرف بزنم ($why)؛ تماس عادی گرفتم، خودت صحبت کن." to
            "این بار خودَم نِمی‌تونَم داخِلِ تَماس حَرف بِزَنَم؛ تَماسِ مَعمولی گِرِفتَم، خودِت صُحبَت کُن.")
        else ("این بار خودم نمی‌تونم داخل تماس حرف بزنم ($why)؛ تماسی گرفته نشد." to "این بار خودَم نِمی‌تونَم داخِلِ تَماس حَرف بِزَنَم؛ تَماسی گِرِفته نَشُد.")
    }
}
