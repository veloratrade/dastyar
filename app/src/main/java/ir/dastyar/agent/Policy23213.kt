package ir.dastyar.agent

/**
 * ۲.۳۲.۱۳ — تصمیم‌های صاحب پروژه (۲۰۲۶-۱۲-۲۱) و رفع‌های لاگ گوشی ۲.۳۲.۱۲ (۰۱:۳۸–۰۱:۴۷).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §36–§44). منطق خالص، بی اندروید، با تست جدولی `Policy23213Test`.
 * §28 (ConfirmPolicy) خودش در Policy23212.kt بازنویسی شد (بی ALWAYS_ASK، حداکثر یک سؤال، سؤال هویت برای کارهای پرخطر).
 */

// ───────────────────────────────── §36 card-to-card: one spoken name check before the transfer button

/**
 * کارت به کارت (و هر انتقال پول روی صفحه‌ی بانک): وقتی درخواست قطعی است هیچ سؤالی پیش از صفحه‌ی اسم نیست. تنها سؤال: بعد از آن‌که بانک اسم
 * دارنده‌ی کارت مقصد را نشان داد، ولورا همان اسم را بلند می‌خواند و یک بار می‌پرسد «[اسم]، همینه؟ برای ایشون کارت به کارت کنم؟».
 * «آره»ی روشن با صدا ⇒ دکمه زده می‌شود؛ «نه»/نامفهوم/۳۰ ثانیه بی‌جواب ⇒ انتقال انجام نمی‌شود و همان لحظه صادقانه گفته می‌شود.
 * دکمه‌ی نهایی بی آن‌که اسمی دیده شده باشد (کارت مقصد پر شده) ⇒ زده نمی‌شود (REFUSE). فقط صدا (§29).
 */
object CardTransfer {
    enum class D { RUN, NAME_CHECK, REFUSE }

    /**
     * [nameOnScreen] اسم دارنده‌ی کارت مقصد روی همین صفحه؛ [nameSeen] اسمی که پیش‌تر در همین کار دیده شد؛ [commit] برچسب لمس یک دکمه‌ی
     * پایانیِ انتقال است (واژه‌ی انتقال/پرداخت/واریز، یا خطر پرداخت تشخیص‌داده‌شده)؛ [backOrEdit] بازگشت/ویرایش/انصراف؛ [cardFilled] شماره‌ی کامل ۱۶ رقمی کارت روی صفحه.
     */
    data class In(val nameOnScreen: String?, val nameSeen: String?, val commit: Boolean, val backOrEdit: Boolean, val cardFilled: Boolean)

    /** تنها نقطه‌ی تصمیم (پیش از آن ConfirmPolicy: «آره»ی قبلی همین انتقال ⇒ RUN) */
    fun decide(i: In): D = when {
        i.backOrEdit -> D.RUN
        i.nameOnScreen != null -> D.NAME_CHECK
        i.commit && i.nameSeen != null -> D.NAME_CHECK
        i.commit && i.cardFilled -> D.REFUSE
        else -> D.RUN
    }

    fun name(i: In): String? = i.nameOnScreen ?: i.nameSeen

    const val WAIT_MS = 30_000L

    fun question(name: String): Pair<String, String> {
        val n = name.trim()
        return "$n، همینه؟ برای ایشون کارت به کارت کنم؟" to "$n، هَمینه؟ بَرایِ ایشون کارت بِه کارت کُنَم؟"
    }
    const val NO_SHOWN = "باشه، کارت به کارت نکردم."
    const val NO_SPOKEN = "باشه، کارت بِه کارت نَکَردَم."
    const val GIVE_UP_SHOWN = "جوابت رو نشنیدم؛ کارت به کارت نکردم."
    const val GIVE_UP_SPOKEN = "جَوابِت رو نَشنیدَم؛ کارت بِه کارت نَکَردَم."
    const val REFUSE_LINE = "اسم صاحب کارت مقصد رو روی صفحه ندیدم؛ کارت به کارت نکردم."
    /** نتیجه‌ی ابزار برای مدل (کد ماشینی ⇒ ToolOutcome شکست، با جمله‌ی کاربر) */
    const val REFUSE_RESULT = "NO_HOLDER_NAME: اسم دارنده‌ی کارت مقصد روی صفحه دیده نشد؛ دکمه زده نشد. به کاربر بگو «$REFUSE_LINE»"

    private fun n(s: String) = FaText.norm(s).lowercase()

    private val taskRe = Regex("(کارت ?به ?کارت|انتقال (وجه|پول)|واریز|پول (بریز|بفرست|بزن|واریز کن)|بریز (به|تو|توی) (کارت|حساب)|card to card|money transfer|transfer money)")

    /** درخواست این کار انتقال پول است؟ */
    fun isTask(requests: List<String>): Boolean = requests.any { taskRe.containsMatchIn(n(it)) }

    private val labelRe = Regex("^(?:نام(?:\\s*ی)?\\s+)?(?:دارنده|صاحب)(?:\\s*ی)?\\s+(?:کارت|حساب)(?:\\s+مقصد)?\\s*[:：]?\\s*(.*)$")
    private val receiverRe = Regex("^(?:نام\\s+)?(?:گیرنده|مقصد)\\s*[:：]\\s*(.*)$")
    private val toNameRe = Regex("(?:^|\\s)(?:به\\s+نام|بنام)\\s*[:：]?\\s*(.+)$")
    private val latinRe = Regex("^(?:card\\s*holder|holder\\s*name|recipient|beneficiary)(?:\\s*name)?\\s*[:：]?\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val stop = listOf("کارت", "مبلغ", "ریال", "تومان", "بانک", "شماره", "ادامه", "تایید", "تأیید", "انتقال", "پرداخت", "رمز", "حساب", "مقصد", "شبا")
    private val digitRe = Regex("[0-9۰-۹]")
    private val nameChars = Regex("^[\\p{L}\\p{M} .\u200c]+$")

    /** شکل یک اسم آدم: ۲ تا ۴۰ نویسه، فقط حرف، ۱ تا ۵ کلمه، بی واژه‌های فرم */
    fun looksLikeName(s: String): Boolean {
        val t = s.trim().trimEnd('.', ':', '：')
        if (t.length !in 2..40 || digitRe.containsMatchIn(t) || !nameChars.matches(t)) return false
        val w = n(t).split(' ').filter { it.isNotBlank() }
        return w.size in 1..5 && w.none { it in stop }
    }

    /** اسم دارنده‌ی کارت مقصد از برچسب‌های صفحه (به ترتیب صفحه)؛ null = دیده نشد */
    fun holderName(labels: List<String>): String? {
        val ls = labels.map { it.replace('\u200c', ' ').replace(Regex("\\s+"), " ").trim() }
        for ((i, l) in ls.withIndex()) {
            val m = labelRe.find(l) ?: receiverRe.find(l) ?: latinRe.find(l)
            if (m != null) {
                val inline = m.groupValues[1].trim()
                if (inline.isNotEmpty()) { if (looksLikeName(inline)) return inline.trimEnd('.') else continue }
                val next = ls.getOrNull(i + 1) ?: continue
                if (looksLikeName(next)) return next.trimEnd('.')
                continue
            }
            // ۲.۳۲.۱۴ §60 (BankLabels): برچسب‌های اپ‌های بانکی رایج («نام صاحب کارت»، «متعلق به»، «انتقال به»…)
            BankLabels.after(l)?.let { inline ->
                if (inline.isNotEmpty()) { if (looksLikeName(inline)) return inline.trimEnd('.') }
                else ls.getOrNull(i + 1)?.let { if (looksLikeName(it)) return it.trimEnd('.') }
            }
            toNameRe.find(l)?.groupValues?.get(1)?.trim()?.let { if (looksLikeName(it)) return it.trimEnd('.') }
        }
        return null
    }

    private val commitWords = listOf("انتقال", "پرداخت", "تایید", "تأیید", "واریز", "ارسال", "ادامه", "ثبت", "بعدی", "confirm", "transfer", "pay", "continue", "submit", "next", "ok")
    private val backWords = listOf("بازگشت", "برگشت", "انصراف", "لغو", "ویرایش", "اصلاح", "back", "cancel", "edit")

    private fun hasWord(label: String, words: List<String>): Boolean {
        val t = " " + n(label) + " "
        return words.any { w -> val nw = n(w); if (nw.all { it.code < 128 }) Regex("(^|[^a-z])" + Regex.escape(nw) + "($|[^a-z])").containsMatchIn(t) else t.contains(nw) }
    }

    fun backLabel(label: String): Boolean = hasWord(label, backWords)
    fun commitLabel(label: String): Boolean = !backLabel(label) && hasWord(label, commitWords)
    /** واژه‌ی خودِ انتقال پول (نه «ادامه/تایید/استعلام» فرم پیش از صفحه‌ی اسم) — فقط همین بی اسم دیده‌شده رد می‌شود */
    private val finalWords = listOf("انتقال", "پرداخت", "واریز", "transfer", "pay")
    fun finalLabel(label: String): Boolean = !backLabel(label) && hasWord(label, finalWords)

    /** شماره‌ی کامل کارت (۱۶ رقم، با فاصله/خط تیره) — شماره‌ی ستاره‌دار کارت مبدأ حساب نمی‌شود */
    private val cardRe = Regex("(?<![0-9۰-۹])[0-9۰-۹]{4}[ -]?[0-9۰-۹]{4}[ -]?[0-9۰-۹]{4}[ -]?[0-9۰-۹]{4}(?![0-9۰-۹])")
    fun cardFilled(labels: List<String>): Boolean = labels.any { cardRe.containsMatchIn(it) }
}

// ───────────────────────────────── §37 yes/no answer: same-conversation owner evidence (proposal 3a)

/**
 * لاگ ۲.۳۲.۱۱ خط ۳۶۵ و ۳۹۱: «confirm answer ASK_AGAIN (task not started by a verified owner turn)» با امتیاز 0.42 ≥ رد 0.33، در حالی که
 * همان گفت‌وگو ۴ ثانیه پیش «owner-lock: tier=sensitive tool=type_text ALLOW (0.73)» داشت (خط ۳۵۴). قانون: «کار با صاحب گوشی تأییدشده
 * شروع شد» از شواهد صدای **همین گفت‌وگو** هم می‌آید (§32: با شروع هر گفت‌وگو پاک می‌شود): نوبت VERIFIED همین گفت‌وگو (بهترین امتیاز در
 * پنجره‌ی زمان) یا ALLOW پله‌ی حساس همین گفت‌وگو. امنیت کم نمی‌شود: صدای آشکارا دیگری هنوز IGNORE است و جواب زیر مرز رد پذیرفته نمی‌شود.
 */
object ConfirmEvidence {
    fun sessionVerified(turnVerified: Boolean, sessionOwnerEvidence: Boolean, guest: Boolean): Boolean = !guest && (turnVerified || sessionOwnerEvidence)
}

// ───────────────────────────────── §38 local "contact not found" question (proposal 3b)

/**
 * لاگ ۲.۳۲.۱۱ خط ۱۱۸–۱۲۶: مخاطب پیدا نشد ⇒ یک فراخوانی مدل سریع (۱٫۲ ثانیه) فقط برای «… به چه اسمی سیو شده؟». حالا همان سؤال محلی و بی مدل،
 * و جواب کاربر (اسم/شماره) همان تماس را دوباره می‌زند؛ «نه/ولش کن» ⇒ لغو؛ دستور تازه ⇒ نوبت عادی.
 */
object MissingContact {
    sealed class A { data class Name(val who: String) : A(); object Cancel : A(); object NewRequest : A(); object Unclear : A() }

    fun question(who: String): Pair<String, String> {
        val w = who.trim().take(40)
        return "«$w» رو توی مخاطب‌ها پیدا نکردم؛ به چه اسمی سیو شده؟" to "$w رو توی مُخاطَب‌ها پِیدا نَکَردَم؛ بِه چه اسمی سِیو شُده؟"
    }

    private val fillers = listOf("اسمش", "اسم", "به اسم", "با اسم", "سیو شده", "سیو کردم", "سیوه", "ذخیره شده", "ذخیره کردم", "ذخیرس", "ذخیره است",
        "توی گوشی", "تو گوشی", "توی مخاطبین", "تو مخاطبین", "هست", "است", "فکر کنم", "احتمالا", "زدم", "نوشتم", "بزن", "بگیر", "زنگ بزن")

    /** [parsedWho] اسمی که پارسر تماس از همین جمله درآورد (اگر جمله خودش «به فلانی زنگ بزن» است)؛ [cancel] لغو صریح؛ [command] دستور دیگری است */
    fun answer(text: String, parsedWho: String?, cancel: Boolean, command: Boolean): A {
        if (cancel) return A.Cancel
        if (!parsedWho.isNullOrBlank()) return A.Name(parsedWho.trim())
        if (command) return A.NewRequest
        var t = " " + FaText.norm(text).replace(Regex("[.،,!؟?«»]"), " ") + " "
        for (f in fillers.sortedByDescending { it.length }) t = t.replace(" ${FaText.norm(f)} ", " ")
        t = t.replace(Regex("\\s+"), " ").trim()
        val words = t.split(' ').filter { it.isNotBlank() }
        return if (words.size in 1..4 && t.length >= 2) A.Name(t) else A.Unclear
    }
}

// ───────────────────────────────── §39 Vosk n-best as a third source for the contact name (proposal 3d)

/**
 * Vosk بیدارباش ۷ حدس برای هر بخش جمله دارد. متن‌های جایگزین: بهترین متن، و برای هر بخش هر حدس دیگرش با بهترین حدس بقیه‌ی بخش‌ها
 * (به ترتیب رتبه، بی تکرار، حداکثر [MAX]). فقط وقتی رونویسی ابری و زنده هر دو به مخاطبی نرسیدند استفاده می‌شود (TurnNames.pick)؛
 * مخاطبی که از این راه پیدا شد همیشه «نامطمئن» است ⇒ یک سؤال §28 («به سمانه؟») جلوی اسم اشتباه را می‌گیرد.
 */
object VoskNbest {
    const val MAX = 7
    fun texts(segments: List<List<String>>, max: Int = MAX): List<String> {
        val segs = segments.map { s -> s.map { it.trim() } }.filter { s -> s.any { it.isNotBlank() } }
        if (segs.isEmpty()) return emptyList()
        val best = segs.map { it.first() }
        val out = LinkedHashSet<String>()
        fun add(parts: List<String>) { parts.filter { it.isNotBlank() }.joinToString(" ").replace(Regex("\\s+"), " ").trim().takeIf { it.isNotBlank() }?.let { out.add(it) } }
        add(best)
        val maxAlts = segs.maxOf { it.size }
        for (rank in 1 until maxAlts) for ((i, s) in segs.withIndex()) {
            if (out.size >= max) break
            val alt = s.getOrNull(rank) ?: continue
            add(best.toMutableList().also { it[i] = alt })
        }
        return out.take(max)
    }
}

// ───────────────────────────────── §40 one-time orb hint (proposal 3e)

/** اولین لمس کوتاه اُرب (DOCK) ⇒ یک بار برای همیشه «لمس طولانی یعنی توقف.» — بین دو نوبت گفت‌وگو، نه وسط حرف یا ضبط. */
object OrbHint {
    const val SHOWN = "لمس طولانی یعنی توقف."
    const val SPOKEN = "لَمسِ طولانی یَعنی تَوَقُّف."
    fun decide(alreadySaid: Boolean, gesture: OrbTouch.D): Boolean = !alreadySaid && gesture == OrbTouch.D.DOCK
    /** گفتنش همین حالا: فقط بین نوبت‌ها (نه اولین نوبت، نه صدای ضبط‌شده‌ی منتظر، نه صف) */
    fun sayNow(pending: Boolean, turns: Int, audioWaiting: Boolean, queued: Boolean): Boolean = pending && turns > 0 && !audioWaiting && !queued
}

// ───────────────────────────────── §41 an answer is read from every transcript of that answer (log 2.32.12 lines 38–47)

/**
 * لاگ ۲.۳۲.۱۲ خط ۳۱→۴۷: «با سیمِ یک یا دو؟» (۱۷ نویسه، خط ۳۱) ⇒ جواب اول ۹ نویسه (خط ۳۹) نامفهوم ⇒ «سیمِ یک یا دو؟» (۱۵ نویسه، خط ۴۰) ⇒ جواب
 * دوم ⇒ سیم ۲ (خط ۴۷). دو سؤال برای یک تماس. قانون: جواب یک سؤال ولورا از همه‌ی رونویسی‌های همان صدا خوانده می‌شود (ابری، روی گوشی، Vosk)؛
 * جواب روشن رونویسی اصلی ⇒ همان؛ وگرنه دقیقاً یک جواب روشن در بقیه ⇒ همان، بی سؤال دوباره؛ جواب‌های روشنِ متفاوت ⇒ نامفهوم.
 */
object OneAnswer {
    /** [primary] جواب روشن رونویسی اصلی (اگر بود همان)؛ وگرنه دقیقاً یک جواب روشن در بقیه‌ی رونویسی‌ها */
    fun <T> pick(primary: T?, others: List<T?>): T? = primary ?: others.filterNotNull().distinct().singleOrNull()
}

// ───────────────────────────────── §42 a call command does not wait for the second transcription before routing

/**
 * لاگ ۲.۳۲.۱۲ خط ۲۸→۲۹: ۲ ثانیه بین پایان رونویسی و «route: local place_call» (فرضیه: رونویسی دوم بی‌زمینه‌ی ActionSafety برای جمله‌ی «نامطمئن»).
 * برای دستور تماس روی صدای تمیز آن رونویسی موازی با یافتن مخاطب می‌رود ([Mode.PARALLEL])؛ قانون تماس (AgentRunner) حداکثر [AWAIT_MS] منتظرش
 * می‌ماند و: رونویسی دوم هم تماس است ⇒ منبع دوم اسم (§34)؛ رونویسی دوم تماس نیست ⇒ مخاطب «نامطمئن» (یک سؤال §28 «به سمانه؟»)، هرگز تماس بی سؤال.
 * صدای آلوده یا دستور دیگر ⇒ مثل قبل پیش از هر اجرا ([Mode.BLOCKING]).
 */
object CallVerify {
    enum class Mode { BLOCKING, PARALLEL }
    fun mode(isCall: Boolean, contaminated: Boolean): Mode = if (isCall && !contaminated) Mode.PARALLEL else Mode.BLOCKING
    const val AWAIT_MS = 4000L
    /** رونویسی دوم آمد و تماس نیست ⇒ نامطمئن؛ تماس است یا نیامد (همان قاعده‌ی ۲.۳۲.۱۲) ⇒ قطعیت از قانون مخاطب */
    fun uncertain(plainArrived: Boolean, plainIsCall: Boolean): Boolean = plainArrived && !plainIsCall
}

// ───────────────────────────────── §43 the hedge request uses a warm connection (log 2.32.12 lines 4, 81, 152)

/**
 * لاگ ۲.۳۲.۱۲: درخواست دوم رونویسی «(fresh connection)» ۱٫۲ ثانیه (خط ۴–۵)، ۳٫۹ ثانیه (خط ۸۱–۸۲) و ۱٫۷ ثانیه (خط ۱۵۲–۱۵۳) طول کشید.
 * استخر اتصال درخواست دوم فقط ۳۰ ثانیه زنده می‌ماند و فقط در شروع گفت‌وگو گرم می‌شد؛ خط ۸۱ ۳۱ ثانیه بعد از شروع گفت‌وگو (۰۱:۴۵:۴۰) بود ⇒
 * دست‌دهی TLS سرد (فرضیه، با همین زمان‌ها سازگار). قانون: استخر جدا می‌ماند (مستقل از اتصال مرده‌ی اصلی) ولی [KEEP_ALIVE_S] زنده و در شروع
 * هر ضبط نوبت (نه فقط گفت‌وگو) گرم می‌شود (با همان سقف [GeminiClient.PREWARM_EVERY_MS]).
 */
object HedgePool {
    const val KEEP_ALIVE_S = 300L
    fun prewarmAtCapture(sessionActive: Boolean): Boolean = sessionActive
}

// ───────────────────────────────── §44 target of a payment / delete / install / security-setting action (for §28's identity question)

/**
 * پرداخت/حذف/نصب/تنظیم امنیتی روی صفحه: هدف «قطعی» است وقتی همه‌ی کلمه‌های مفعولِ درخواست خود کاربر (بی فعل‌ها و حرف‌های اضافه) روی همین صفحه
 * دیده می‌شوند ⇒ بی سؤال (§28). وگرنه تنها سؤال: «[X]، همینه؟» که X اسم چیزی است که پیدا شد (توضیح خود اقدام بی فعل، وگرنه برچسب دکمه).
 */
object RiskTarget {
    private val drop = setOf(
        "حذف", "پاک", "پاکش", "حذفش", "نصب", "نصبش", "پرداخت", "بپرداز", "خرید", "بخر", "بخرش", "کن", "بکن", "کنید", "بکنید", "کنم", "رو", "را", "از", "به", "برای",
        "برنامه", "برنامه ی", "اپ", "اپلیکیشن", "لطفا", "و", "یه", "یک", "این", "اون", "آن", "تنظیمات", "تنظیم", "رمز", "قفل", "اجازه", "مجوز", "بده", "بدی", "کردن",
        "صفحه", "عوض", "روشن", "خاموش", "فعال", "غیرفعال", "دسترسی", "گوشیم", "گوشی", "من", "منو", "مال", "تو", "توی", "با", "هم", "همه", "رو", "ش", "اشتراک", "سفارش", "ثبت")

    fun objectWords(request: String, wakePhrase: String = ""): List<String> {
        val wake = FaText.norm(wakePhrase).split(' ').filter { it.isNotBlank() }.toSet()
        return FaText.norm(request).lowercase().replace(Regex("[.،,!؟?«»:]"), " ").split(' ')
            .map { it.trim() }.filter { it.length >= 2 && it !in drop && it !in wake }
    }

    fun certain(requests: List<String>, screen: String, wakePhrase: String = ""): Boolean {
        val words = requests.firstOrNull()?.let { objectWords(it, wakePhrase) }.orEmpty()
        if (words.isEmpty()) return false
        val sc = " " + FaText.norm(screen).lowercase() + " "
        return words.all { w -> sc.contains(" $w") }
    }

    private val verbs = Regex("(حذف نصب|حذف|پاک کردن|نصب|پرداخت|خرید|تغییر|خاموش کردن|روشن کردن|دکمه|تپ روی|زدن|uninstall|install|delete|pay|buy)\\s*(ی\\s+)?(برنامه\\s*(ی\\s+)?)?", RegexOption.IGNORE_CASE)

    /** اسم هدف برای سؤال هویت */
    fun name(desc: String, label: String): String {
        val d = verbs.replace(desc.replace('\u200c', ' '), " ").replace(Regex("[«»\"]"), " ").split(Regex("\\s+"))
            .filter { it.isNotBlank() && it != "ی" && it != "برنامه" && it != "اپ" }.joinToString(" ").trim()
        return d.ifBlank { label.replace(Regex("\\s+"), " ").trim() }.take(60)
    }
}
