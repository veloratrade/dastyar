package ir.dastyar.agent

/*
 * ۲.۳۰.۱: پاک‌سازی متنِ گفتاری و نمایشی (منطق خالص، تست: StageDirectionsTest، DiacriticsTest).
 *
 * باگ ۲.۳۰.۰ (روی گوشی): Speaker برای Live جلوی هر جمله یادداشت لحن می‌گذاشت («⟦گرم و صمیمی، با لبخند ملایم⟧ متن») و مدل Live
 * آن را بلند می‌خواند («با لحن گرم و صمیمی گفته شود»). درس: یادداشت لحن هرگز نباید به شکل متنِ قابل خواندن به موتور گفتار برسد.
 * حالا لحن فقط یک بار در دستورالعمل سیستم Live است و این فایل لایه‌ی دفاعی است: هر توضیح صحنه از خروجی مدل (متن نمایش و گفتار)
 * برداشته می‌شود و برای صدای Live که قابل ویرایش نیست، رونوشتِ صدای خروجی بررسی و در «عیب‌یابی صدا» ثبت می‌شود.
 */
object StageDirections {
    data class Result(val text: String, val found: List<String>, val laughed: Boolean)

    // واژه‌هایی که نشان می‌دهند محتوای داخل پرانتز/کروشه/ستاره «حالت گفتن» است، نه محتوای واقعی
    private const val FA_KEYS = "لحن|خنده|بخند|می‌خند|میخند|خندان|لبخند|آه\\b|آهی|مکث|نفس|زمزمه|آهسته|آرام|آروم|هیجان|تعجب|متعجب|شاد|غمگین|" +
        "ناراحت|جدی|مهربان|همدل|اطمینان|گرم و|صمیمی|صمیمانه|شوق|پرانرژی|کنجکاو|آسوده|سرفه|با صدای|صدای (?:آرام|بلند|آهسته|گرم)|گفته شود|خوانده شود|ادا شود|" +
        "بیان شود|با حالت|حالت گفتن|با لحن|شوخ|بغض|گریه|هق|پچ‌پچ|نجوا|فریاد|داد می‌زند|با ذوق|ذوق‌زده|خمیازه"
    private const val EN_KEYS = "\\b(?:warm(?:ly)?|laugh(?:s|ing|ter)?|chuckl\\w*|giggl\\w*|sigh(?:s|ing)?|smil(?:e|es|ing)|softly|gentl[ey]|cheerful(?:ly)?|" +
        "excited(?:ly)?|pause[sd]?|whisper\\w*|tone|happily|sadly|calm(?:ly)?|seriously|curious(?:ly)?|surprised|reassuring(?:ly)?|playful(?:ly)?|" +
        "enthusiastic(?:ally)?|cough(?:s|ing)?|breath(?:es|ing)?|inhales?|exhales?|grin(?:s|ning)?|friendly|upbeat|energetic(?:ally)?|clears? (?:his |her )?throat|" +
        "sarcastic(?:ally)?|teasing(?:ly)?|nervous(?:ly)?|hesitant(?:ly)?|in an? \\w+ (?:voice|tone))\\b"
    private val keyRe = Regex("(?i)(?:$FA_KEYS|$EN_KEYS)")

    private const val MAXC = 70
    // پرانتز/کروشه/آکولاد/علامت‌های زاویه/ستاره (یک‌تایی یا دوتایی) با محتوای کوتاه
    private val brackets = listOf(
        Regex("⟦[^⟦⟧]{0,200}⟧"),                       // یادداشت لحن قدیمی ۲.۳۰.۰: همیشه
        Regex("[(（]([^()（）\\n]{1,$MAXC})[)）]"),
        Regex("\\[([^\\[\\]\\n]{1,$MAXC})]"),
        Regex("<([^<>\\n]{1,$MAXC})>"),
        // ۲.۳۰.۲ — علت کرش‌های ۲.۳۰.۱: «}» آزاد (بی‌بک‌اسلش) را JVM می‌پذیرد ولی موتور regex اندروید (ICU) نه؛ کل شیء
        // StageDirections هنگام اولین استفاده PatternSyntaxException می‌داد (ChatStore.add، Speaker، onReply ⇒ «ولورا متوقف شد»).
        Regex("\\{([^{}\\n]{1,$MAXC})\\}"),
        Regex("(?<![*\\w])\\*{1,2}([^*\\n]{1,$MAXC})\\*{1,2}(?![*\\w])"),
    )
    // «با لحن گرم و صمیمی گفته شود»، «با لحنی آرام بخوان»، «لحن: گرم» (بی پرانتز)
    private const val VERB = "گفته\\s*(?:شود|بشه|شه|می‌شود|میشود)|خوانده\\s*(?:شود|بشه)|ادا\\s*(?:شود|بشه)|بیان\\s*(?:شود|بشه)|تلفظ\\s*شود|" +
        "بگو|بگید|بگویید|بخوان|بخون|بخونید|بخوانید|بخونش|بگوش"
    private val toneSentence = Regex("(?:با\\s+)?(?:لحن|لحنی)(?:ِ)?[\\s\u200c][^.!?؟\\n«»():]{0,$MAXC}?(?:$VERB)(?![\\p{L}])\\s*[.:،,!؛]?")
    private val passiveSentence = Regex("(?:با\\s+)(?:صدای|صدایی|حالت|حالتی)[\\s\u200c][^.!?؟\\n«»():]{0,40}?(?:گفته\\s*شود|خوانده\\s*شود|ادا\\s*شود|بیان\\s*شود)(?![\\p{L}])\\s*[.:،,!؛]?")
    private val labelWithBody = Regex("(?im)(?:^|(?<=[.!?؟\\n]))[ \\t]*(?:لحن|حالت گفتن|tone|delivery|style)[ \\t]*[:：][^\\n.!?؟:،]{0,40}[.:،\\n]")
    private val bareLabel = Regex("(?im)(?:^|(?<=[.!?؟\\n]))[ \\t]*(?:لحن|حالت گفتن|tone|delivery)[ \\t]*[:：][ \\t]*")
    private val leadAdverbFa = Regex("(?m)(?:^|(?<=[.!?؟\\n]))[ \\t]*با[ \\t]+(?:لحن[^:\\n]{0,30}|خنده|لبخند|هیجان|مهربانی|ناراحتی|تعجب|شادی|ذوق|آرامش|صدای[^:\\n]{0,20})[ \\t]*:[ \\t]*")
    private val leadAdverbEn = Regex("(?im)(?:^|(?<=[.!?\\n]))[ \\t]*(?:warmly|softly|gently|cheerfully|excitedly|calmly|happily|sadly|seriously|playfully|" +
        "nervously|sarcastically|enthusiastically|laughing|smiling|chuckling|sighing|whispering)[ \\t]*:[ \\t]*")
    private val laughRe = Regex("(?i)خند|laugh|chuckl|giggl")

    private fun isDirection(inner: String): Boolean {
        val t = inner.trim()
        if (t.isEmpty()) return false
        // محتوای واقعی: عدد، ساعت، لینک، اسم فایل، اختصار
        if (Regex("[0-9۰-۹@/]|https?:").containsMatchIn(t)) return false
        if (t.split(Regex("\\s+")).size > 10) return false
        return keyRe.containsMatchIn(t)
    }

    /** متن بی توضیح صحنه + آن‌چه برداشته شد (برای ثبت در عیب‌یابی) + آیا خنده خواسته شده بود */
    fun clean(text: String): Result {
        if (text.isEmpty()) return Result(text, emptyList(), false)
        val found = ArrayList<String>()
        var t = text
        for ((i, re) in brackets.withIndex()) {
            t = re.replace(t) { m ->
                val inner = if (m.groupValues.size > 1) m.groupValues[1] else m.value
                if (i == 0 || isDirection(inner)) { found.add(m.value.trim()); " " } else m.value
            }
        }
        for (re in listOf(toneSentence, passiveSentence, labelWithBody, leadAdverbFa, leadAdverbEn, bareLabel)) {
            t = re.replace(t) { m -> if (m.value.isBlank()) m.value else { found.add(m.value.trim()); if (m.value.endsWith("\n")) "\n" else " " } }
        }
        if (found.isEmpty()) return Result(text, found, false)
        t = tidy(t)
        return Result(t, found, found.any { laughRe.containsMatchIn(it) })
    }

    fun strip(text: String): String = clean(text).text

    fun find(text: String): List<String> = clean(text).found

    /**
     * رونوشتِ صدای خروجی Live (outputTranscription): آیا مدل توضیح صحنه/لحن را بلند گفته؟ علاوه بر [find]، واژه‌ی «لحن»
     * یا «گفته شود» در رونوشت (رونوشت پرانتز ندارد) هم نشت حساب می‌شود، مگر خودِ متن فرستاده‌شده همان را داشته باشد.
     */
    private val spokenCue = Regex("(?i)(?:با\\s+)?لحن(?:ی|ِ)?\\s+[^.!?؟\\n]{0,40}|گفته\\s*شود|خوانده\\s*شود|\\b(?:warmly|laughs|chuckles|in a \\w+ (?:tone|voice))\\b")
    fun spokenLeaks(transcript: String, sentText: String = ""): List<String> {
        val out = LinkedHashSet<String>()
        out.addAll(find(transcript))
        val sentNorm = Diacritics.strip(sentText)
        for (m in spokenCue.findAll(transcript)) {
            val v = m.value.trim()
            val head = v.split(Regex("\\s+")).take(2).joinToString(" ")
            if (head.isNotBlank() && !sentNorm.contains(Diacritics.strip(head))) out.add(v)
        }
        return out.toList()
    }

    private fun tidy(s: String): String = s
        .replace(Regex("[ \\t\u00a0]+"), " ")
        .replace(Regex(" *\\n *"), "\n")
        .replace(Regex(" +([.,،؛:!?؟…])"), "$1")
        .replace(Regex("([،,؛:])(?:\\s*[،,؛:])+"), "$1")
        .replace(Regex("[،,؛:]\\s*([.!?؟])"), "$1")
        .replace(Regex("^[\\s،,.؛:!\\-–—]+"), "")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
}

/**
 * اِعراب متنِ گفتاری (فقط گفتار؛ متن نمایش هرگز اِعراب نمی‌گیرد).
 * - [Mode.KEEP] (Gemini Live و هر موتور صوتی بومی که از اِعراب برای تلفظ استفاده می‌کند): اِعراب می‌ماند ولی «تعمیر» می‌شود تا
 *   هیچ نشانه‌ای تنها نماند و جدا خوانده نشود (نشانه بعد از فاصله/عدد/علامت، کسره‌ی اضافه روی «ه» بی‌صدا، نشانه روی «ا»ی میانی…).
 * - [Mode.STRIP] (صدای آفلاین/گوشی: Google/Samsung/sherpa): همه‌ی اِعراب برداشته می‌شود، ولی آن‌چه تلفظ را عوض می‌کند با املای
 *   آوایی حفظ می‌شود: تنوین «حتماً» → «حتمن»، اضافه‌ی «ه‌یِ»/«هٔ» → «ه‌ی».
 */
object Diacritics {
    enum class Mode { KEEP, STRIP }

    const val FATHATAN = '\u064B'; const val KASRA = '\u0650'; const val ZWNJ = '\u200C'
    private fun isMark(c: Char) = c in '\u064B'..'\u0652' || c == '\u0670' || c == '\u0654' || c == '\u0655'
    private fun isLetter(c: Char) = c.isLetter() && c != '\u0640'

    /** «ه» پایانی که خوانده می‌شود (نه «ـه»ی بی‌صدا)؛ اضافه‌اش کسره است، نه «ه‌یِ» */
    val PRONOUNCED_H = setOf("ده", "نه", "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "هیجده", "نوزده",
        "به", "که", "مه", "گره", "زره", "فربه", "توجه", "تنبیه", "شبیه", "فقیه", "وجه", "تشبیه", "تنزیه", "تمه")

    fun strip(s: String): String = s.filter { !isMark(it) }

    fun pronouncedH(word: String): Boolean {
        val w = strip(word)
        return w in PRONOUNCED_H || w.endsWith("اه") || w.endsWith("وه")
    }

    /** تعمیر: هیچ نشانه‌ی تنها، تکراری یا بی‌جا نماند (برای هر دو حالت اول اجرا می‌شود) */
    fun repair(s: String): String {
        if (s.none { isMark(it) || it == '\u0640' }) return s
        val sb = StringBuilder()
        var i = 0
        val src = s.replace("\u0640", "")
        while (i < src.length) {
            val c = src[i]
            if (isMark(c)) {
                val prev = sb.lastOrNull()
                // نشانه‌ی تنها (اول متن، بعد از فاصله/عدد/علامت/نیم‌فاصله) جدا خوانده می‌شود → حذف
                if (prev == null || !(isLetter(prev) || isMark(prev))) { i++; continue }
                // دو حرکت پشت سر هم روی یک حرف: آخری می‌ماند (تشدید با یک حرکت مجاز است)
                if (isMark(prev) && prev != '\u0651' && c != '\u0651') { sb.setLength(sb.length - 1); sb.append(c); i++; continue }
                if (isMark(prev) && prev == c) { i++; continue }
                sb.append(c); i++; continue
            }
            sb.append(c); i++
        }
        var t = sb.toString()
        // کسره‌ی اضافه روی «ه»ی بی‌صدا («جمعهِ هفته» → «جمعه‌یِ هفته») و روی «ا/و» پایانی («دوِ» → «دویِ»)
        t = Regex("([\\p{L}\\u064B-\\u0652\\u200c]*?)([هاو])\\u0650(?![\\p{L}\\u064B-\\u0652])").replace(t) { m ->
            val word = m.groupValues[1] + m.groupValues[2]
            when (m.groupValues[2]) {
                "ه" -> if (pronouncedH(word)) m.value else "$word${ZWNJ}ی$KASRA"
                else -> if (word.length == 1) m.value else "${word}ی$KASRA"
            }
        }
        // حرکت روی «ا»ی میانی/پایانی (صدای آ است، حرکت نمی‌گیرد؛ «اً» تنوین مجاز است)
        t = Regex("(?<=[\\p{L}])ا[\\u064E\\u0650\\u064F\\u0652]").replace(t, "ا")
        return t
    }

    private val tanweenWord = Regex("([\\p{L}]+?)ا?\\u064B(?![\\p{L}])|([\\p{L}]+?)\\u064Bا(?![\\p{L}])")

    fun forEngine(s: String, mode: Mode): String {
        val r = repair(s)
        if (mode == Mode.KEEP) return r
        var t = r
        // تنوین: «حتماً» → «حتمن» (موتورهای گوشی «حتما» را گاهی «حَتما» می‌خوانند)
        t = tanweenWord.replace(t) { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).let { strip(it) } + "ن" }
        // اضافه‌ی بعد از «ه»ی بی‌صدا: «هٔ» → «ه‌ی»
        t = t.replace("ه\u0654", "ه${ZWNJ}ی").replace("ۀ", "ه${ZWNJ}ی")
        return strip(t).replace(Regex("\u200c{2,}"), "\u200c")
    }

    /** آیا متن نشانه‌ای دارد که جدا خوانده شود؟ (برای تست‌ها و بازبینی رشته‌های ثابت) */
    fun problems(s: String): List<String> {
        val out = ArrayList<String>()
        val t = s.replace(Regex("\\$\\{[^}]*\\}|\\$[A-Za-z_]+"), "X")
        for ((i, c) in t.withIndex()) if (isMark(c)) {
            val p = t.getOrNull(i - 1)
            if (p == null || !(isLetter(p) || isMark(p)) || p == 'X') out.add("orphan mark at $i")
        }
        if (Regex("\\u0640[\\u064B-\\u0652]").containsMatchIn(s)) out.add("mark on tatweel")
        Regex("([\\p{L}\\u064B-\\u0652\\u200c]*?)ه\\u0650(?![\\p{L}\\u064B-\\u0652])").findAll(t).forEach { m -> if (!pronouncedH(m.value.dropLast(1))) out.add("ezafe kasra on silent he: ${m.value}") }
        if (Regex("(?<=[\\p{L}])ا[\\u064E\\u0650\\u064F\\u0652]").containsMatchIn(t)) out.add("vowel mark on medial alef")
        if (Regex("[\\u064E\\u0650\\u064F\\u0652]{2,}").containsMatchIn(t)) out.add("double vowel mark")
        return out
    }
}

/** اضافه‌ی گفتاری (کسره‌ی اضافه) با املای درست برای پایان هر واژه. */
object Ezafe {
    /** «و» پایانی با صدای «او» (نه «و» صامت مثل «سرو»، «گاو») */
    private val VOWEL_U = setOf("دو", "جو", "مو", "رو", "بو", "سو", "پتو", "زانو", "بازو", "ابرو", "دارو", "آهو", "پالتو", "رادیو", "ویدیو", "استودیو", "کادو", "پیانو", "تابلو", "پارو", "هلو", "لیمو", "کندو", "ترازو", "جادو", "بانو", "گیسو", "سبو", "زالو", "چاقو", "اتو", "منو", "ژاکو", "بیو", "شامپو")

    /** «ساعت» → «ساعَتِ»؛ «جمعه» → «جمعه‌یِ»؛ «دو» → «دویِ»؛ «ده» → «دهِ»؛ «صدای» → «صدایِ» */
    fun attach(word: String): String {
        val w = word.trimEnd()
        if (w.isEmpty()) return w
        val base = Diacritics.strip(w)
        if (base.isEmpty()) return w
        val last = base.last()
        if (w.endsWith("\u0650") || w.endsWith("ی\u0650") || w.endsWith("\u0654")) return w
        return when {
            last == 'ه' -> if (Diacritics.pronouncedH(base)) w + Diacritics.KASRA else w + Diacritics.ZWNJ + "ی" + Diacritics.KASRA
            last == 'ا' -> w + "ی" + Diacritics.KASRA
            last == 'و' && (base in VOWEL_U || base.endsWith("او")) -> w + "ی" + Diacritics.KASRA
            // «ی» صامت («صدای»، «جای») کسره می‌گیرد؛ «ی» کشیده («باتری»، «سی») «‌یِ»
            last == 'ی' -> if (base.length >= 2 && base[base.length - 2] in "اوئ") w + Diacritics.KASRA else w + Diacritics.ZWNJ + "ی" + Diacritics.KASRA
            else -> w + Diacritics.KASRA
        }
    }
}

/**
 * ۲.۳۰.۲: لایه‌ی بی‌خطر روی [StageDirections] (بیرون از خود object تا اگر مقداردهی اولیه‌ی آن روزی شکست خورد —
 * مثل ۲.۳۰.۱ — متن دست‌نخورده برگردد و نمایش/گفتار/گپ هرگز اپ را نبندد). خطا یک بار در «عیب‌یابی صدا» ثبت می‌شود.
 */
object SafeSpeechText {
    @Volatile private var reported = false
    private fun report(e: Throwable) {
        if (reported) return
        reported = true
        try { AudioDiag.log("crash", "stage-direction filter unavailable (${e.javaClass.simpleName}: ${e.message?.take(100)}) → text kept as is") } catch (_: Throwable) {}
    }
    fun clean(text: String): StageDirections.Result? = try { StageDirections.clean(text) } catch (e: Throwable) { report(e); null }
    fun strip(text: String): String = try { StageDirections.strip(text) } catch (e: Throwable) { report(e); text }
    fun spokenLeaks(transcript: String, sentText: String): List<String> = try { StageDirections.spokenLeaks(transcript, sentText) } catch (e: Throwable) { report(e); emptyList() }

    /** ۲.۳۲.۴: پاک‌کننده‌ی نهایی گفتار ([SpeechGuard.forSpeech])؛ خطا ⇒ فقط [strip] */
    fun forSpeech(text: String): String = try { SpeechGuard.forSpeech(text).text } catch (e: Throwable) { report(e); strip(text) }
    fun forSpeechResult(text: String): SpeechGuard.Out = try { SpeechGuard.forSpeech(text) } catch (e: Throwable) { report(e); SpeechGuard.Out(strip(text), emptyList()) }
    /** ۲.۳۲.۴: متن نمایش (گفت‌وگو/گوی): یادداشت برنامه، تگ و جمله‌ی دستورالعمل ابزار برداشته می‌شود؛ نشانه‌های قالب‌بندی می‌مانند */
    fun forDisplay(text: String): String = try { SpeechGuard.forDisplay(text) } catch (e: Throwable) { report(e); text }
}

/**
 * ۲.۳۲.۴: پاک‌کننده‌ی نهاییِ هر متنی که به صدا تبدیل می‌شود (Live، صدای گوشی، صدای ذخیره‌شده‌ی سلام/«یه لحظه…»). گزارش کاربر روی ۲.۳۲.۳:
 * «جاهایی نشانه‌ها و یادداشت‌هایی که برای خودش نوشته شده را بلند می‌خواند». علاوه بر [StageDirections]:
 *  - تگ‌های SSML/HTML («<break time="1s"/>»، «<speak>») — قبلاً چون عدد داشتند «محتوای واقعی» حساب می‌شدند؛
 *  - یادداشت برنامه برای مدل («(یادداشت برنامه: …)»، «[note: …]»)؛
 *  - جمله‌هایی که متن نتیجه‌ی ابزار/دستورالعمل مدل را تکرار می‌کنند («NOT_PLAYING: …»، «هرگز نگو …»، «ابزار دیگری نزن»، «success=false»)؛
 *  - نشانه‌ها: ⟦ ⟧ 【 】 • ★ ✓ | ` ~ ^ و ستاره/خط‌زیر/# قالب‌بندی؛ شکلک‌ها (emoji، ZWJ، انتخاب‌گر گونه). نیم‌فاصله (U+200C) دست نمی‌خورد.
 * منطق خالص، الگوها ICU-امن (تست Device2324Test و RegexInventoryTest).
 */
object SpeechGuard {
    data class Out(val text: String, val removed: List<String>)

    private val tags = Regex("</?[A-Za-z][A-Za-z0-9:_-]{0,20}(?:\\s[^<>\\n]{0,160})?/?>")
    private val programNote = Regex("(?i)[(（\\[]\\s*(?:یادداشت(?:\\s*(?:برنامه|سیستم))?|note|system|instruction|hint)\\s*[:：][^)）\\]\\n]{0,400}[)）\\]]")
    /** جمله‌ای که خطاب به مدل است، نه کاربر */
    private val instruction = Regex("(?i)NOT_PLAYING|NOT_FOUND|LOCKED:|SUSPECT:|STALE:|REJECTED:|\\[تأییدشده\\]|success\\s*=|finish\\s*(?:با|\\(|with)|ask_user|media_control|play_media|read_screen|tap_xy|open_app\\(|" +
        "ابزار دیگری|ابزار صفحه|هرگز نگو|یادداشت برنامه|صادقانه و کوتاه بگو|به کاربر (?:کوتاه )?بگو|کوتاه بگو:")
    private val emoji = Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE00}-\\x{FE0F}\\x{200D}\\x{20E3}\\x{E0020}-\\x{E007F}\\x{2190}-\\x{21FF}\\x{25A0}-\\x{25FF}]")
    private val marks = Regex("[⟦⟧【】〔〕〖〗〘〙❰❱❮❯•·★☆✓✔✗✘|`~^\\\\]")
    private val mdHeading = Regex("(?m)^[ \\t]*#{1,6}[ \\t]+")
    private val mdBullet = Regex("(?m)^[ \\t]*(?:[-*+•▪]|\\d{1,2}[.)])[ \\t]+")
    private val mdEmph = Regex("\\*{1,3}|_{2,}|#")
    private val sentences = Regex("(?<=[.!?؟\\n])")

    private fun dropInstructionSentences(t: String, removed: MutableList<String>): String {
        if (!instruction.containsMatchIn(t)) return t
        return t.split(sentences).filter { s ->
            val bad = instruction.containsMatchIn(s)
            if (bad && s.isNotBlank()) removed.add(s.trim().take(80))
            !bad
        }.joinToString("")
    }

    /** متن نهاییِ گفتار. [Out.text] خالی یعنی چیزی برای گفتن نماند (فقط یادداشت/نشانه بود). */
    fun forSpeech(text: String): Out {
        if (text.isEmpty()) return Out(text, emptyList())
        val removed = ArrayList<String>()
        var t = programNote.replace(text) { removed.add(it.value.take(80)); " " }
        t = tags.replace(t) { removed.add(it.value.take(40)); " " }
        val sd = StageDirections.clean(t)
        removed.addAll(sd.found)
        t = dropInstructionSentences(sd.text, removed)
        t = emoji.replace(t) { removed.add("emoji"); " " }
        t = marks.replace(t, " ")
        t = mdHeading.replace(t, "")
        t = mdBullet.replace(t, "")
        t = mdEmph.replace(t, "")
        t = t.replace(Regex("[ \\t\u00a0]+"), " ").replace(Regex(" *\\n *"), "\n").replace(Regex(" +([.,،؛:!?؟…])"), "$1").trim()
        // فقط علامت ماند؟ چیزی گفته نمی‌شود
        if (t.none { it.isLetterOrDigit() }) t = ""
        return Out(t, removed.distinct())
    }

    /** متن نمایش: فقط چیزهایی که هرگز نباید به کاربر برسد (یادداشت برنامه، تگ، جمله‌ی دستورالعمل ابزار) */
    fun forDisplay(text: String): String {
        if (text.isEmpty()) return text
        val removed = ArrayList<String>()
        var t = programNote.replace(text, " ")
        t = tags.replace(t, " ")
        t = dropInstructionSentences(t, removed)
        val out = t.replace(Regex("[ \\t]+"), " ").trim()
        return if (out.isBlank()) text.trim() else out
    }

    /** برای تست‌ها: آیا متن هنوز چیزی دارد که نباید بلند خوانده شود؟ */
    fun residue(spoken: String): List<String> {
        val out = ArrayList<String>()
        if (tags.containsMatchIn(spoken)) out.add("tag")
        if (programNote.containsMatchIn(spoken)) out.add("program note")
        if (instruction.containsMatchIn(spoken)) out.add("instruction")
        if (emoji.containsMatchIn(spoken)) out.add("emoji")
        if (marks.containsMatchIn(spoken) || spoken.contains('*') || spoken.contains('#')) out.add("marker")
        if (StageDirections.find(spoken).isNotEmpty()) out.add("stage direction")
        return out
    }
}
