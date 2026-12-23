package ir.dastyar.agent

/**
 * ۲.۳۲.۹ — قانون‌های کلی با یک نقطه‌ی تصمیم (docs/specs/policy-rules.md §7–§11، تست جدولی Policy2329Test).
 *
 *  §7  [FinalTranscript.decide]  متن نهایی نوبت = همان متنی که روی صفحه است (متن زنده و رونویسی هم‌معنا ⇒ رونویسی؛ ناهم‌معنا ⇒ هیچ کاری، یک سؤال)
 *  §8  [ActionAgreement.decide]  هر اقدامِ دسته‌بندی‌شده (پخش/صدا/باز کردن صفحه) باید از همان متن نهایی درآمدنی باشد؛ وگرنه هیچ کاری، یک سؤال
 *  §9  [SpokenLine]              هر جمله‌ی ولورا خطاب به کاربر (دوم‌شخص) و کلمه‌به‌کلمه خوانده می‌شود ([PersonCheck], [VerbatimCheck])
 *  §10 [WaitSpeech] + [FillerRule] انتظار: هرگز «دارم فکر می‌کنم»؛ فقط بوق نرم + اُرب، و برای کار گوشیِ > ۴ ثانیه یک «یه لحظه»
 *  §11 [ConfirmGate]             جواب «آره/نه» در کاری که صاحب گوشیِ تأییدشده شروع کرد: پذیرفته مگر صدا آشکارا مال دیگری باشد
 *  §1+ [RepeatPlan]              نوبتِ نامطمئن: علت درست (آهنگ خود ولورا ⇒ مکث و گوش دادن؛ متن خالی ⇒ «نشنیدم»)
 */

/** نیت‌های قابل‌سنجش یک جمله (فقط خانواده‌هایی که اقدامشان در [ActionAgreement] جدول دارد). */
object TurnIntent {
    enum class I { STOP, NEXT, PREV, PLAY, VOL_UP, VOL_DOWN, MUTE, OPEN }

    /** [wanted]: خواسته‌شده؛ [negated]: در بندی منفی آمده («قطعش نکن»). */
    data class Read(val wanted: Set<I>, val negated: Set<I>)

    val NONE = Read(emptySet(), emptySet())

    fun norm(t: String): String = VoiceText.normFa(t).replace('آ', 'ا').replace('أ', 'ا')

    private const val STEMS = "ذار|زار|زن|کن|گیر|فرست|ده|خون|خوان|بند|کش|پرس|گو|نویس|گرد|ریز|بر|یار|یاور|شو"
    private val negImp = Regex("^ن($STEMS)(ید|ین)?(ش|شو|شون|شونو)?$")
    private val negWords = setOf("نمیخوام", "نمیخواد", "نمیخوایم", "نخواستم", "نمیخواستم", "نزنی", "نکنی", "نذاری", "نزاری")
    private val clauseSplit = Regex("[،,;؛.!؟?…\\n]+")
    private val conj = Regex(" (ولی|اما|بلکه|بعدش|بعد) ")

    private val stopW = setOf("قطع", "قطعش", "قطعشو", "استپ", "استاپ", "استپش", "stop", "pause", "پاز", "پازش", "مکث", "متوقف", "متوقفش",
        "بسه", "وایسا", "خفش", "خفهش", "خاموش", "خاموشش", "خاموششو", "ساکتش", "نگهش", "نگهدار")
    private val nextW = setOf("بعدی", "بعدیو", "بعدیرو", "بعدیش", "بعدیشو", "بعدیه", "next", "skip", "اسکیپ", "ردش", "عوضش")
    private val prevW = setOf("قبلی", "قبلیو", "قبلیرو", "قبلیش", "previous", "عقبی")
    private val otherW = setOf("دیگه", "دیگر", "دیگهای", "دیگری")
    private val otherObj = setOf("یکی", "چیز", "چیزی", "اهنگ", "اهنگه", "موزیک", "ترک")
    private val mediaNoun = setOf("اهنگ", "اهنگو", "اهنگه", "اهنگی", "اهنگیو", "اهنگشو", "اهنگش", "اهنگا", "اهنگای", "اهنگهای", "اهنگها", "موزیک", "موزیکو", "موسیقی", "ترانه", "ترک", "ترکو",
        "پادکست", "پادکستو", "ویدیو", "ویدئو", "فیلم", "کلیپ", "رادیو", "song", "music", "podcast")
    private val playStrong = setOf("پخش", "پخشش", "پخششو", "پلی", "پلیش", "play")
    private val playSoft = setOf("بذار", "بزار", "بذارش", "بزارش", "بذارم", "بزارم", "بذارین", "بزارین", "بزن", "بزنش", "بزنم", "بخون", "بخونه", "ادامه",
        // ۲.۳۲.۱۱: درخواست مؤدبانه/پرسشی («می‌تونی برام آهنگ بذاری؟» — لاگ ۲.۳۲.۱۰ ۲۳:۴۴:۰۹: «no matching intent» ⇒ سؤال اضافه)
        "بذاری", "بزاری", "بذارید", "بزارید", "میذاری", "میزاری", "میذارین", "میزارین", "بذاریش", "بزاریش", "بخونی")
    private val notMedia = setOf("زنگ", "الارم", "آلارم", "تایمر", "یاداور", "یادآور", "یاداوری", "هشدار", "ساعت", "پیام", "قرار")
    private val volNoun = setOf("صدا", "صداشو", "صدای", "صدارو", "صداش", "صداو", "ولوم", "ولومو", "صدارا")
    private val upW = setOf("زیاد", "زیادش", "زیادتر", "زیادترش", "بلند", "بلندش", "بلندتر", "بلندترش", "بالا", "بالاتر", "بیشتر", "بیشترش", "up")
    private val downW = setOf("کم", "کمش", "کمتر", "کمترش", "یواش", "یواشش", "یواشتر", "اروم", "ارومش", "ارومتر", "پایین", "پایینتر", "اهسته", "down")
    private val volAlone = mapOf("بلندتر" to I.VOL_UP, "بلندترش" to I.VOL_UP, "louder" to I.VOL_UP, "یواشتر" to I.VOL_DOWN, "ارومتر" to I.VOL_DOWN, "quieter" to I.VOL_DOWN)
    // 2.32.25 §115: «دانلود» asks for a page too (phone 2026-12-23 10:55:43: «آهنگ دانلود کن» → «کدوم آهنگ؟» → «خداحافظ از عرفان طهماسبی»;
    // open_url was held as «no matching intent» and asked «صفحه‌ش رو باز کنم؟» once more)
    private val openPhrase = Regex("(^| )(دانلود|دانلودش|download|باز ?(ش|شو)? ?(کن|کنم|کنی|کنید|کنین)|سرچ|جستجو|جست و جو|گوگل|گوگلش|search|لینک|لینکش|سایت|سایتش|نشونم بده|نشون بده|نشان بده|برو به|برو تو|برام بیارش)( |$)")

    private fun clauses(text: String): List<String> = text.split(clauseSplit)
        .flatMap { c -> (" " + norm(c) + " ").split(conj) }
        .map { it.trim() }.filter { it.isNotBlank() }
        // ۲.۳۲.۱۷ §93: «می ذاری» (رونویسی با فاصله به‌جای نیم‌فاصله) = «میذاری»
        .map { it.replace(miSplit, "\$1می") }

    // ───── ۲.۳۲.۱۷ §93 (PlayIntent): فعل‌ها و اسم‌های پخش فارسی با پیشوند/پسوند (line 16: «play_media … no matching intent» برای درخواست پخش ۱۱ کلمه‌ای)
    private val miSplit = Regex("(^| )می (?=ذار|زار|خون|شنو)")
    /** بذار/بزار/میذاری/بذارین/بزارش/بخونه/میخونه — فقط با پیشوند «ب»/«می» (تا «خونه» و «ذاری» تنها فعل نباشند) */
    private val playVerbRx = Regex("^(ب|می)(ذار|زار|خون)(م|ی|ه|ین|ید|یم|ن|ند)?(ش|شو|شون|شونو|شرو)?$")
    /** پلی‌کن/پخش‌کن بی فاصله (نیم‌فاصله حذف می‌شود) */
    private val playJoinedRx = Regex("^(پلی|پخش)(ش|شو)?(کن|کنی|کنید|کنین|بکن|بکنی)$")
    /** گوش بدم/بشنوم/اجرا کن: پخش فقط کنار اسم رسانه */
    private val listenRx = Regex("^((ب|می)?شنو(م|یم|ی|ن)|گوش|اجرا|اجراش)$")
    private val mediaStems = setOf("اهنگ", "موزیک", "موسیقی", "ترانه", "ترک", "پادکست", "ویدیو", "ویدئو", "فیلم", "کلیپ", "رادیو",
        "مداحی", "نوحه", "روضه", "سرود", "تلاوت", "قران", "البوم", "پلیلیست", "پلی لیست", "song", "music", "podcast", "playlist")
    private val nounSuffix = Regex("(هاشو|هاشون|هارو|های|ها|ای|یو|رو|شو|ش|و|ی|ه|ا)$")
    private fun isMediaNoun(w: String): Boolean {
        if (w in mediaNoun) return true
        if (w in mediaStems) return true
        var t = w
        repeat(2) { val u = t.replace(nounSuffix, ""); if (u.length >= 3 && u != t) { t = u; if (t in mediaStems && t != "ترک") return true } }
        return false
    }

    private fun clauseIntents(c: String): Set<I> {
        val w = c.split(' ').filter { it.isNotBlank() }
        val out = LinkedHashSet<I>()
        val p = " $c "
        if (w.any { it in stopW } || p.contains(" نگه دار ") || p.contains(" نگهش دار ")) out.add(I.STOP)
        if (w.any { it in nextW } || (w.any { it in otherW } && w.any { it in otherObj })) out.add(I.NEXT)
        if (w.any { it in prevW }) out.add(I.PREV)
        val media = w.any { isMediaNoun(it) }
        val alarmish = w.any { it in notMedia }
        val strongPlay = w.any { it in playStrong || playJoinedRx.matches(it) }
        val softPlay = w.any { it in playSoft || playVerbRx.matches(it) } || (media && w.any { listenRx.matches(it) })
        if (!alarmish && (strongPlay || (softPlay && (media || w.none { it == "بزن" || it == "بزنم" || it == "بزنش" })))) {
            // «بزن» بی اسم رسانه («زنگ بزن» بیرون رفت) پخش نیست؛ «ادامه» فقط با اسم رسانه یا «پخش»
            val onlyAdama = !strongPlay && w.none { playVerbRx.matches(it) || listenRx.matches(it) } && w.filter { it in playSoft }.all { it == "ادامه" }
            if (!onlyAdama || media) out.add(I.PLAY)
        }
        val vol = w.any { it in volNoun }
        if (vol && w.any { it in upW }) out.add(I.VOL_UP)
        if (vol && w.any { it in downW }) out.add(I.VOL_DOWN)
        w.forEach { t -> volAlone[t]?.let { out.add(it) } }
        if (w.any { it == "بیصدا" || it == "mute" } || p.contains(" بی صدا ")) { out.add(I.MUTE); out.remove(I.VOL_DOWN) }
        if (openPhrase.containsMatchIn(c)) out.add(I.OPEN)
        return out
    }

    private fun clauseNegated(c: String): Boolean {
        val w = c.split(' ').filter { it.isNotBlank() }
        return w.any { negImp.matches(it) || it in negWords } || c.contains("لازم نیست") || c.contains("نیازی نیست")
    }

    // ───── 2.32.29 §118 (GoalGate): the same clause/negation reading, shared — one decision point for «is this clause negated»
    /** Clauses of [text], normalized ([norm]), split like [of] does. */
    internal fun clausesOf(text: String): List<String> = clauses(text)
    /** The clause is negated («دانلودش نکن»، «ارسال نکن»، «نفرست»، «لازم نیست …»). */
    internal fun negatedClause(c: String): Boolean = clauseNegated(c)
    /** A negated clause read in its positive form («نفرستش» ⇒ «بفرستش»، «نکن» ⇒ «کن») — same rewrite as [of]. */
    internal fun positiveForm(c: String): String =
        c.split(' ').joinToString(" ") { t -> if (negImp.matches(t)) (if (t.startsWith("نکن")) t.drop(1) else "ب" + t.drop(1)) else t }
    /** The clause names a media item («آهنگ»، «ویدیو»، «پادکست»…), with the same suffix rule as the PLAY reading. */
    internal fun mentionsMedia(c: String): Boolean = c.split(' ').any { it.isNotBlank() && isMediaNoun(it) }
    /** The clause has a strong play word («پخش»، «پخشش»، «پلی»، «play»، «پخش‌کن»). */
    internal fun strongPlay(c: String): Boolean = c.split(' ').any { it in playStrong || playJoinedRx.matches(it) }

    fun of(text: String): Read {
        if (text.isBlank()) return NONE
        val wanted = LinkedHashSet<I>(); val neg = LinkedHashSet<I>()
        for (c in clauses(text)) {
            if (clauseNegated(c)) {
                // «آهنگ نذار» ⇒ نیتِ «آهنگ بذار» نفی شده (فعل منفی به شکل مثبتش خوانده می‌شود)
                neg.addAll(clauseIntents(positiveForm(c)))
            } else wanted.addAll(clauseIntents(c))
        }
        return Read(wanted, neg)
    }
}

/**
 * §7 — متن نهایی نوبت. تا ۲.۳۲.۸ متن زیر اُرب (رونویسی زنده) «فقط نمایش» بود و اجرا از رونویسی دیگری (رونویسی با زمینه) می‌آمد؛
 * لاگ ۲.۳۲.۸ (۲۱:۰۸:۳۳): روی صفحه «آهنگو قطع کن»، اجرا از «آهنگ‌تونو» ⇒ آهنگ تازه. حالا یک تصمیم: هم‌معنا ⇒ رونویسی (و همان روی صفحه
 * جایگزین می‌شود)، ناهم‌معنا ⇒ هیچ اجرایی، یک سؤال درباره‌ی همان متنی که کاربر دید.
 */
object FinalTranscript {
    enum class Pick { STT, ASK, ASK_REPEAT }
    data class Decision(val pick: Pick, val text: String, val why: String, val question: String = "")

    const val MAX_ASK_WORDS = 8

    /** ۲.۳۲.۱۱: همان متنی که روی صفحه دیده شد، بی نقطه/علامت آخر (لاگ ۲.۳۲.۱۰ ۲۳:۴۵:۳۲: «منظورت «پخش کن.» بود؟») */
    fun question(shown: String): String = "منظورت «${shown.trim().trimEnd('.', '!', '؟', '?', '،', '؛', ' ')}» بود؟"
    const val REPEAT = "مطمئن نیستم درست شنیده باشم؛ یه بار دیگه بگو."
    const val REPEAT_SPOKEN = "مُطمَئِن نیستَم دُرُست شِنیده باشَم؛ یه بارِ دیگه بِگو."

    /**
     * [live] متن زنده‌ی همین ضبط (null/خالی = نبود)، [liveFinal] نتیجه‌ی نهایی رسید (نه فقط حدس لحظه‌ای)، [stt] رونویسی اجرا،
     * [wake] اسم بیدارباش (از هر دو برداشته می‌شود).
     */
    fun decide(live: String?, liveFinal: Boolean, stt: String, wake: String = ""): Decision {
        val l = strip(live.orEmpty(), wake)
        val s = strip(stt, wake)
        if (l.isBlank()) return Decision(Pick.STT, stt, "no live transcript")
        if (!liveFinal) return Decision(Pick.STT, stt, "live transcript not final")
        if (TurnIntent.norm(l) == TurnIntent.norm(s)) return Decision(Pick.STT, stt, "same text")
        val li = TurnIntent.of(l); val si = TurnIntent.of(s)
        val lc = CancelRule.decide(l, false); val sc = CancelRule.decide(s, false)
        if (li == si && lc == sc) return Decision(Pick.STT, stt, "same intent (${li.wanted.joinToString { it.name }.ifBlank { "none" }})")
        val why = "intent differs: shown=${desc(li, lc)} stt=${desc(si, sc)}"
        val words = TurnIntent.norm(l).split(' ').size
        return if (words <= MAX_ASK_WORDS) Decision(Pick.ASK, l, why, question(l)) else Decision(Pick.ASK_REPEAT, l, why, REPEAT)
    }

    private fun desc(r: TurnIntent.Read, c: CancelRule.Kind) =
        (r.wanted.map { it.name } + r.negated.map { "!" + it.name }).joinToString("+").ifBlank { "none" } + if (c != CancelRule.Kind.NONE) "/${c.name.lowercase()}" else ""

    private fun strip(t: String, wake: String): String =
        if (wake.isBlank()) t.trim() else try { NameOnly.stripAll(t, wake).trim() } catch (_: Throwable) { t.trim() }
}

/**
 * §8 — اقدام باید از متن نهایی درآمدنی باشد. یک تابع ([decide]) برای هر اقدامِ دسته‌بندی‌شده، از هر مسیر (مدل سریع، کار، محلی).
 * لاگ ۲.۳۲.۸: «صدامش قشنگ تر» ⇒ volume_up (۲۰:۱۵:۳۶ و ۲۰:۱۵:۵۷)، «آهنگ‌تونو» ⇒ play_media (۲۱:۰۸:۳۵)، «هوای الان تهران چطوره؟» ⇒ open_url (۲۰:۱۳:۲۲).
 */
object ActionAgreement {
    sealed class Verdict {
        object Agree : Verdict()
        /** ابزار در جدول نیست (تماس/پیام قانون تأیید خودشان را دارند) */
        object NotClassified : Verdict()
        data class Mismatch(val why: String, val ask: TurnIntent.I, val question: String, val spoken: String, val canonical: String) : Verdict()
    }

    /** نیت‌هایی از متن که این اقدام را توجیه می‌کنند؛ null = خارج از جدول، خالی = فقط خواندن (status) */
    fun supports(tool: String, args: org.json.JSONObject?): Set<TurnIntent.I>? {
        val a = args?.optString("action").orEmpty().trim().lowercase()
        return when (tool) {
            "media_control" -> when (a) {
                "pause", "stop" -> setOf(TurnIntent.I.STOP, TurnIntent.I.MUTE)
                "toggle", "play_pause" -> setOf(TurnIntent.I.STOP, TurnIntent.I.PLAY)
                "play", "resume" -> setOf(TurnIntent.I.PLAY)
                "next" -> setOf(TurnIntent.I.NEXT)
                "previous", "prev" -> setOf(TurnIntent.I.PREV)
                "volume_up" -> setOf(TurnIntent.I.VOL_UP)
                "volume_down" -> setOf(TurnIntent.I.VOL_DOWN)
                "mute" -> setOf(TurnIntent.I.MUTE, TurnIntent.I.VOL_DOWN, TurnIntent.I.STOP)
                "unmute" -> setOf(TurnIntent.I.MUTE, TurnIntent.I.VOL_UP, TurnIntent.I.PLAY)
                "status", "" -> emptySet()
                else -> null
            }
            "play_media" -> setOf(TurnIntent.I.PLAY, TurnIntent.I.NEXT)
            "play_file" -> setOf(TurnIntent.I.PLAY)   // 2.32.37 §123: «دانلودش کن ولی پخشش نکن» ⇒ not played
            "open_url" -> setOf(TurnIntent.I.OPEN)
            else -> null
        }
    }

    private fun primary(tool: String, args: org.json.JSONObject?): TurnIntent.I? = when (tool) {
        "play_media" -> TurnIntent.I.PLAY
        "play_file" -> TurnIntent.I.PLAY
        "open_url" -> TurnIntent.I.OPEN
        else -> supports(tool, args)?.firstOrNull()
    }

    /**
     * [transcript] متن نهایی نوبت (همانی که روی صفحه است)، [asked] آخرین سؤال ولورا اگر این نوبت جوابِ «آره» به آن است.
     */
    /**
     * [task]: متن کاری که این نوبت ادامه‌اش است (سؤال خود مدل + درخواست اول، یا کار نیمه‌کاره‌ی «ادامه بده») — هر جوابی به آن سؤال
     * («شادمهر» در جواب «چه آهنگی؟») نیت را از همان کار می‌گیرد.
     */
    fun decide(transcript: String, asked: String?, tool: String, args: org.json.JSONObject?, task: String? = null): Verdict {
        val sup = supports(tool, args) ?: return Verdict.NotClassified
        if (sup.isEmpty()) return Verdict.Agree
        var r = TurnIntent.of(transcript)
        // جواب سؤال ولورا («آره»، یا «شادمهر» در جواب «چه آهنگی بذارم؟»): متنی که خودش نیتی ندارد نیتش را از همان سؤال می‌گیرد
        val no = VoiceText.yesNoVerdict(transcript) == "no"
        if (asked != null && !no && r.wanted.isEmpty()) { val q = TurnIntent.of(asked); r = TurnIntent.Read(q.wanted, r.negated + q.negated) }
        if (!task.isNullOrBlank() && sup.none { it in r.negated }) { val q = TurnIntent.of(task); r = TurnIntent.Read(r.wanted + q.wanted, r.negated) }
        if (sup.any { it in r.wanted }) return Verdict.Agree
        val why = when {
            sup.any { it in r.negated } -> "negated in the transcript"
            r.wanted.isEmpty() -> "no matching intent in the transcript"
            else -> "transcript wants ${r.wanted.joinToString { it.name }}"
        }
        // سؤال درباره‌ی آنچه کاربر گفت (اگر نیتی از همین جدول دارد)، وگرنه درباره‌ی همین اقدام
        val ask = r.wanted.firstOrNull() ?: primary(tool, args) ?: TurnIntent.I.PLAY
        val q = askFor(ask, tool, args, transcript)
        return Verdict.Mismatch(why, ask, q.first, q.second, q.third)
    }

    /** (متن، گفتار، درخواست کامل برای «آره») */
    fun askFor(i: TurnIntent.I, tool: String, args: org.json.JSONObject?, transcript: String): Triple<String, String, String> = when (i) {
        TurnIntent.I.STOP -> Triple("آهنگ رو قطع کنم؟", "آهَنگ رو قَطع کُنَم؟", "آهنگ رو قطع کن")
        TurnIntent.I.NEXT -> Triple("آهنگ بعدی رو بذارم؟", "آهَنگِ بَعدی رو بِذارَم؟", "آهنگ بعدی رو بذار")
        TurnIntent.I.PREV -> Triple("آهنگ قبلی رو بذارم؟", "آهَنگِ قَبلی رو بِذارَم؟", "آهنگ قبلی رو بذار")
        TurnIntent.I.VOL_UP -> Triple("صدا رو زیاد کنم؟", "صِدا رو زیاد کُنَم؟", "صدا رو زیاد کن")
        TurnIntent.I.VOL_DOWN -> Triple("صدا رو کم کنم؟", "صِدا رو کَم کُنَم؟", "صدا رو کم کن")
        TurnIntent.I.MUTE -> Triple("بی‌صدا کنم؟", "بی‌صِدا کُنَم؟", "بی صدا کن")
        TurnIntent.I.OPEN -> Triple("صفحه‌ش رو باز کنم؟", "صَفحه‌ش رو باز کُنَم؟", "${transcript.trim().trimEnd('؟', '?', '.')}؛ صفحه‌ش رو باز کن")
        TurnIntent.I.PLAY -> {
            val q = if (tool == "play_media") args?.optString("query").orEmpty().trim() else ""
            val ok = q.isNotBlank() && TurnIntent.norm(q).split(' ').size <= 3 && !Regex("[«»\"\\[\\]{}<>*#]").containsMatchIn(q)
            if (tool == "media_control") Triple("پخش رو ادامه بدم؟", "پَخش رو اِدامه بِدَم؟", "پخش رو ادامه بده")
            else if (ok) Triple("$q رو بذارم؟", "$q رو بِذارَم؟", "آهنگ $q رو پخش کن")
            else Triple("آهنگ بذارم؟", "آهَنگ بِذارَم؟", "آهنگ بذار")
        }
    }
}

/** §9 — شخص جمله: ولورا درباره‌ی صدا/حرف کاربر با ضمیر اول‌شخص حرف نمی‌زند («صدامو نشناختم» ⇒ غلط؛ «صداتو نشناختم» ⇒ درست). */
object PersonCheck {
    private val perceive = setOf("شنیدم", "نشنیدم", "شناختم", "نشناختم", "فهمیدم", "نفهمیدم", "تشخیص", "شناسم", "نمیشناسم", "میشناسم")
    private val selfObj = setOf("صدام", "صدامو", "صدامرو", "صدامه", "حرفم", "حرفمو", "حرفامو", "منو", "خودمو", "اسمم", "اسممو")

    fun wrongPerson(text: String): Boolean {
        val w = TurnIntent.norm(text).split(' ').filter { it.isNotBlank() }
        return w.any { it in perceive } && w.any { it in selfObj }
    }

    /** ضمیر ملکی دوم‌شخص («صدات»، «حرفتو») در خواندن به اول‌شخص («صدام»، «حرفمو») برگشته؟ */
    fun possessiveFlip(expected: String, heard: String): Boolean {
        val e = TurnIntent.norm(expected).split(' ').filter { it.length >= 3 }
        val h = TurnIntent.norm(heard).split(' ').filter { it.length >= 3 }.toSet()
        val second = Regex("^(.{2,})(ت|تو|ترو|تون|تونو)$")
        for (t in e) {
            val m = second.find(t) ?: continue
            val stem = m.groupValues[1]
            if (h.any { it == stem + "م" || it == stem + "مو" || it == stem + "مرو" || it == stem + "مون" } && t !in h) return true
        }
        return false
    }
}

/** §9 — آیا صدای خروجی Live (رونوشتش) همان متن بود؟ */
object VerbatimCheck {
    enum class Result { OK, DEVIATED, UNKNOWN }
    data class Check(val result: Result, val why: String = "")

    const val MIN_COVERAGE = 0.7

    private fun toks(t: String) = TurnIntent.norm(t).split(' ').filter { it.isNotBlank() }
    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        if (a.length < 3 || b.length < 3) return false
        var k = 0
        while (k < a.length && k < b.length && a[k] == b[k]) k++
        return k >= 3 && kotlin.math.abs(a.length - b.length) <= 2 && k >= minOf(a.length, b.length) - 1
    }

    /**
     * ۲.۳۲.۱۳: فاصله‌ی بین دو کلمه در رونوشت Live «خوانده نشدن» نیست. لاگ ۲.۳۲.۱۲ خط ۹۵: «چه کاری» ⇒ «چهکاری» ⇒ «۶۷٪ خوانده شد».
     * کلمه‌ی شنیده‌شده‌ای که چسبیده‌ی دو کلمه‌ی پشت‌سرهم مورد انتظار است دو کلمه حساب می‌شود و دو کلمه‌ی شنیده‌شده‌ای که چسبیده‌شان یک کلمه‌ی
     * مورد انتظار است یکی.
     */
    private fun joinAware(e: List<String>, h: List<String>): List<String> {
        val pairs = (0 until e.size - 1).associate { (e[it] + e[it + 1]) to listOf(e[it], e[it + 1]) }
        val single = e.toSet()
        val out = ArrayList<String>()
        var i = 0
        while (i < h.size) {
            val t = h[i]
            val split = if (t !in single) pairs[t] else null
            when {
                split != null -> { out.addAll(split); i++ }
                i + 1 < h.size && t !in single && (t + h[i + 1]) in single -> { out.add(t + h[i + 1]); i += 2 }
                else -> { out.add(t); i++ }
            }
        }
        return out
    }

    fun check(expected: String, heard: String?): Check = check(expected, heard, -1L)

    /** ۲.۳۲.۱۵ §63: [audioMs] طول صدای خروجی؛ رونوشت پیشوندِ متن با صدای کافی ⇒ UNKNOWN (رونوشت عقب ماند، diag 43–60) */
    fun check(expected: String, heard: String?, audioMs: Long): Check {
        if (heard.isNullOrBlank()) return Check(Result.UNKNOWN, "no output transcription")
        if (PersonCheck.wrongPerson(heard) && !PersonCheck.wrongPerson(expected)) return Check(Result.DEVIATED, "person changed (first person about the user)")
        if (PersonCheck.possessiveFlip(expected, heard)) return Check(Result.DEVIATED, "possessive changed from 'your' to 'my'")
        val e = toks(expected); val h = joinAware(e, toks(heard))
        if (e.isEmpty()) return Check(Result.OK)
        var j = 0; var hit = 0
        val used = BooleanArray(h.size)
        for (t in e) {
            var k = j
            while (k < h.size && !same(t, h[k])) k++
            if (k < h.size) { hit++; used[k] = true; j = k + 1 }
        }
        val cov = hit.toDouble() / e.size
        val extra = used.count { !it }
        if (cov < MIN_COVERAGE && TranscriptLag.isLag(expected, heard, audioMs)) return Check(Result.UNKNOWN, "transcript is a prefix; audio ${audioMs}ms covers the whole line (§63)")
        if (cov < MIN_COVERAGE) return Check(Result.DEVIATED, "only ${"%.0f".format(java.util.Locale.US, cov * 100)}% of the words read")
        if (extra > maxOf(2, e.size / 2)) return Check(Result.DEVIATED, "$extra extra words")
        if (FillerRule.strip(heard).let { TurnIntent.norm(it) } != TurnIntent.norm(heard) && FillerRule.strip(expected) == expected.trim()) return Check(Result.DEVIATED, "filler added")
        return Check(Result.OK)
    }
}

/**
 * §10 — جمله‌های پرکننده‌ی «فکر کردن/صبر» هرگز گفته نمی‌شوند. یک بند کامل که فقط پرکننده است برداشته می‌شود؛ «فکر می‌کنم فردا بارون بیاد»
 * (نظر، با محتوا) دست نمی‌خورد. [Speaker] پیش از هر گفتن صدا می‌زند (تنها جای تصمیم گفتار).
 */
object FillerRule {
    private val fillers: List<Regex> = listOf(
        "(خب |خوب |اوکی |باشه )?(یه|یک) لحظه( صبر کن| صبر کنید| لطفا)?",
        "(خب |خوب )?(لطفا )?صبر کن(ید|ین)?( لطفا)?",
        "(خب |خوب )?(الان )?(دارم|الان)( برات| براتون)? (\\S+ ){0,3}(فکر|نگاه|بررسی|چک|پیدا|جستجو|سرچ) (میکنم|می کنم)",
        "(خب |خوب )?(نگاه|بررسی|چک) (میکنم|می کنم)",
        "(خب |خوب )?(بذار|بزار|بگذار|اجازه بده) (یه لحظه |یکم )?(فکر کنم|ببینم|نگاه کنم|چک کنم|بررسی کنم|پیدا کنم)",
        "(خب |خوب )?فکر (میکنم|کنم)",
        "(خب |خوب )?ببینم",
        "(خب |خوب )?(الان|الان بهت|الان برات) (میگم|می گم)",
        "(خب |خوب )?(در حال )?فکر کردن",
        "(هوم|هومم|امم|اممم|اوم|اومم)"
    ).map { Regex("^$it$") }

    private val split = Regex("(?<=[،,;؛.!؟?…:\\n])")

    fun isFiller(clause: String): Boolean {
        val n = TurnIntent.norm(clause)
        return n.isNotBlank() && fillers.any { it.matches(n) }
    }

    /** متن بدون بندهای پرکننده (نشانه‌گذاری بقیه می‌ماند). خالی یعنی «هیچ چیز گفته نشود». */
    fun strip(text: String): String {
        if (text.isBlank()) return ""
        val parts = text.split(split)
        val kept = parts.filter { p -> !isFiller(p) }
        if (kept.size == parts.size) return text.trim()
        return kept.joinToString("").trim().trimStart('،', ',', '؛', ';', '.', '…', ' ')
    }
}

/** §10 — صدای انتظار: بوق نرم یک بار، و فقط برای کار روی گوشی (نه سؤال) بعد از ۴ ثانیه یک «یه لحظه». هیچ جمله‌ی دیگری. */
object WaitSpeech {
    const val TONE_AFTER_MS = 1200L
    const val ACK_AFTER_MS = 4000L
    const val ACK = "یه لحظه"
    const val ACK_SPOKEN = "یه لَحظه."

    enum class Act { NONE, TONE, ACK }

    /** [blocked]: ولورا الان حرف می‌زند، جواب نهایی شروع شده، تماس، یا میکروفون/گفتار بسته است */
    fun decide(elapsedMs: Long, phoneTask: Boolean, toneDone: Boolean, ackDone: Boolean, blocked: Boolean): Act = when {
        blocked -> Act.NONE
        phoneTask && !ackDone && elapsedMs >= ACK_AFTER_MS -> Act.ACK
        !toneDone && elapsedMs >= TONE_AFTER_MS -> Act.TONE
        else -> Act.NONE
    }

    private val wh = setOf("چی", "چیه", "چه", "کی", "کیه", "کجا", "کجاست", "کدوم", "چطور", "چطوره", "چطوری", "چجوری", "چرا", "چند", "چنده", "چقدر", "چقدره", "ایا", "مگه")

    fun isQuestion(request: String): Boolean {
        val t = request.trim()
        if (t.endsWith("؟") || t.endsWith("?")) return true
        val w = TurnIntent.norm(t).split(' ').filter { it.isNotBlank() }
        return w.isNotEmpty() && (w.first() in wh || w.last() in wh)
    }

    /** کار روی گوشی (دستور یا کار چندمرحله‌ای)، نه پرسش */
    fun isPhoneTask(request: String): Boolean {
        if (request.isBlank()) return false
        val device = RequestRoute.isDeviceCommand(request)
        if (!device && isQuestion(request)) return false
        return device || RequestRoute.classify(request) == RequestRoute.Mode.TASK
    }

    /** گزارش‌های میانه‌ی کار («دارم آهنگ رو پیدا می‌کنم») گفته نمی‌شوند؛ فقط همین قانون حرف می‌زند. */
    fun narration(@Suppress("UNUSED_PARAMETER") phrase: String?): String? = null

    /** همین متن «یه لحظه»ی خود قانون است (از پاک‌کننده‌ی پرکننده عبور می‌کند) */
    fun isOwnAck(text: String): Boolean = TurnIntent.norm(text) == TurnIntent.norm(ACK)
}

/**
 * §11 — جواب «آره/نه». تا ۲.۳۲.۸ همان جدول نوبت با «دوباره پرسیده شد» صدا زده می‌شد: نامطمئن/آلوده ⇒ بی‌صدا نادیده و تأیید تماس هرگز رد نمی‌شد
 * (لاگ ۲.۳۲.۸ ۲۱:۱۵:۵۲–۲۱:۱۶:۰۹). حالا: در کاری که با نوبتِ VERIFIED صاحب گوشی شروع شد، جواب پذیرفته است مگر صدا آشکارا مال دیگری باشد.
 */
object ConfirmGate {
    enum class D { ACCEPT, ASK_AGAIN, IGNORE }
    data class In(
        val lockOn: Boolean, val ownerOnly: Boolean, val sessionVerified: Boolean,
        val verdict: SpeakerVerify.Verdict, val score: Double, val frames: Int, val reject: Double,
        val contaminated: Boolean = false, val guestScore: Double = Double.NaN,
        /** ۲.۳۲.۱۱ §21: سؤالِ کارِ کم‌خطر (پخش، باز کردن…) — نه تماس/پیام/حذف/پرداخت */
        val lowRisk: Boolean = false
    )

    const val ASK_AGAIN_SHOWN = "صدات واضح نبود؛ آره یا نه؟"
    const val ASK_AGAIN_SPOKEN = "صِدات واضِح نَبود؛ آرِه یا نَه؟"
    const val GIVE_UP_SHOWN = "صدات رو مطمئن نشناختم؛ انجامش ندادم."  // ۲.۳۲.۱۳: §29 دکمه‌ای نیست
    const val GIVE_UP_SPOKEN = "صِدات رو مُطمَئِن نَشِناختَم؛ اَنجامِش نَدادَم."

    fun decide(i: In): Pair<D, String> {
        if (!i.lockOn) return D.ACCEPT to "lock off"
        if (i.verdict == SpeakerVerify.Verdict.UNAVAILABLE || i.verdict == SpeakerVerify.Verdict.OFF)
            return if (i.ownerOnly) D.IGNORE to "engine unavailable, owner-only" else D.ACCEPT to "engine unavailable"
        if (i.ownerOnly) {
            val ok = OwnerGate.confirmAccepted(true, true, i.verdict, i.score, i.frames, i.reject, i.guestScore, i.contaminated)
            return if (ok) D.ACCEPT to "owner-only: owner" else D.IGNORE to "owner-only: not clearly the owner"
        }
        // VERIFIED حتی روی صدای آلوده (صدای ولورا/آهنگش شباهت را فقط کم می‌کند؛ همان قاعده‌ی ۲.۳۲.۸ §1)
        if (i.verdict == SpeakerVerify.Verdict.VERIFIED) return D.ACCEPT to if (i.contaminated) "verified over Velora's own sound" else "verified"
        val scored = !i.contaminated && !i.score.isNaN()
        val clearlyOther = scored && i.score < i.reject && i.frames >= SpeakerVerify.MIN_FRAMES
        if (clearlyOther) return D.IGNORE to "other voice (below reject on ${i.frames} clean frames)"
        if (!i.sessionVerified) return D.ASK_AGAIN to "task not started by a verified owner turn"
        if (scored && i.score >= i.reject) return D.ACCEPT to "continuity: verified owner's task, score ≥ reject"
        // ۲.۳۲.۱۱ §21: «آره» کوتاه (زیر ۸۰ قاب، قابل سنجش نیست) به سؤالِ کار کم‌خطر در کار صاحب گوشیِ تأییدشده (لاگ ۲.۳۲.۱۰ ۲۳:۴۴:۱۷: ۲۷ قاب ⇒ REPEAT)
        if (i.lowRisk && !i.contaminated && i.frames < SpeakerVerify.MIN_FRAMES) return D.ACCEPT to "low-risk question in the verified owner's task (${i.frames} frames, too short to judge)"
        return D.ASK_AGAIN to if (i.contaminated) "overlaps Velora's own sound" else if (i.score.isNaN()) "no voiceprint (too little speech)" else "too short to tell"
    }
}

/**
 * §1 (افزوده‌ی ۲.۳۲.۹) — نوبتی که دروازه‌ی صدا REPEAT داد: کدام جمله و چه کاری. لاگ ۲.۳۲.۸ ۲۱:۰۸:۰۶/۱۴: دو دستور صاحب گوشی روی آهنگ
 * خود ولورا اصلاً سنجیده نشد (کل صدا با آهنگ هم‌پوشان، رونویسی خالی)، «صدات رو نشناختم» گفته شد و بار دوم نادیده ⇒ هرگز موفق نمی‌شد.
 */
object RepeatPlan {
    enum class Plan { PAUSE_AND_LISTEN, SAY_DIDNT_HEAR, SAY_REPEAT }
    const val PAUSED_SHOWN = "آهنگ رو نگه داشتم؛ بگو."
    const val PAUSED_SPOKEN = "آهَنگ رو نِگه داشتَم؛ بِگو."

    /**
     * [ownPlaybackDirty]: آلودگی فقط از آهنگ خود ولورا، [playerPlaying]: آهنگ ولورا الان پخش می‌شود، [transcriptBlank]: رونویسی خالی.
     * PAUSE_AND_LISTEN و SAY_DIDNT_HEAR فرصت یک‌باره‌ی «دوباره بگو» را مصرف نمی‌کنند (درباره‌ی صدای کاربر چیزی نمی‌گویند).
     */
    fun of(ownPlaybackDirty: Boolean, playerPlaying: Boolean, transcriptBlank: Boolean): Plan = when {
        ownPlaybackDirty && playerPlaying -> Plan.PAUSE_AND_LISTEN
        transcriptBlank -> Plan.SAY_DIDNT_HEAR
        else -> Plan.SAY_REPEAT
    }

    fun consumesRetry(p: Plan) = p == Plan.SAY_REPEAT
}


/**
 * §1 (افزوده‌ی ۲.۳۲.۹) — سلامت نمایه‌ی صدا از نوبت‌های واقعیِ پذیرفته‌شده‌ی صاحب گوشی (نه از ثبت). ثبت 0.85 در برابر استفاده‌ی واقعی 0.45–0.75
 * (لاگ‌های ۲.۳۲.۷/۸): اگر میانه‌ی امتیازهای واقعی نزدیک مرز پذیرش است، ثبت دوباره «با همان فاصله و لحن همیشگی» پیشنهاد می‌شود. آستانه عوض نمی‌شود.
 */
object RuntimeVoiceHealth {
    const val WINDOW = 10
    const val MIN_SAMPLES = 6
    const val NEAR = 0.08

    fun median(xs: List<Double>): Double { val s = xs.sorted(); val n = s.size; return if (n == 0) Double.NaN else if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2 }

    /** [ownerScores]: امتیاز نوبت‌های تمیز صاحب گوشی (VERIFIED یا UNSURE که بعد پذیرفته شد)، آخرین‌ها آخر */
    fun suggestReenroll(ownerScores: List<Double>, accept: Double): Boolean {
        val w = ownerScores.filter { !it.isNaN() }.takeLast(WINDOW)
        return w.size >= MIN_SAMPLES && median(w) < accept + NEAR
    }
}


/**
 * §5 (افزوده‌ی ۲.۳۲.۹) — گفتار جواب یک‌قدمی مسیر سریع (نتیجه‌ی ابزار). لاگ ۲.۳۲.۸ ۲۱:۰۸:۳۶: نتیجه‌ی play_media («… از آهنگ‌های خود گوشی در
 * پس‌زمینه با پخش‌کننده‌ی داخلی ولورا پخش…»، ۱۶۰ نویسه) روی همان آهنگ بلند خوانده شد. یک قانون: اقدام پخش/کنترل پخشِ تأییدشده بی گفتار (خود
 * آهنگ تأیید است، مثل مسیر محلی)؛ بقیه با [QuickSpeech.fit]. متن کامل روی صفحه می‌ماند.
 */
object ActionReply {
    private val silentOnSuccess = setOf("play_media", "media_control")

    /** گفتار جواب؛ null = چیزی گفته نشود */
    fun spoken(tool: String, verified: Boolean, text: String): String? {
        if (verified && tool in silentOnSuccess) return null
        return QuickSpeech.fit(text).text
    }
}
