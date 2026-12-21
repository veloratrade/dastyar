package ir.dastyar.agent

/*
 * ۲.۳۰: گفت‌وگوی طبیعی، حافظه‌ی ساختاری، تلفظ فارسی و صدای احساسی (docs/specs/plan-2.30.md).
 * همه‌ی منطق این فایل خالص و مستقل از ارائه‌دهنده است (Gemini فقط برای آزمایش؛ OpenAI بعداً): ورودی متن، خروجی متن/تصمیم.
 * هر موتور صدا فقط یک «Renderer» دارد (Live: فقط خودِ متن؛ لحن را مدل از معنی انتخاب می‌کند، ۲.۳۰.۱؛
 * صدای گوشی: زیر و بمی/سرعت). صدا (گوینده) هیچ‌وقت عوض نمی‌شود؛ فقط حالت گفتن.
 * تست: NaturalTalkTest.
 */

// ───────────────────────────── صدای احساسی (expressive-voice.md)

/**
 * حالت گفتن یک جمله. ۲.۳۰.۱: دیگر هیچ «یادداشت کارگردانی» متنی برای موتورهای صوتی ساخته نمی‌شود (مدل Live آن را بلند می‌خواند:
 * «با لحن گرم و صمیمی گفته شود»). Live لحن را خودش از معنی متن انتخاب می‌کند (دستورالعمل سیستمِ یک‌باره، [Expressive.LIVE_RULE])؛
 * صدای گوشی فقط زیر و بمی/سرعت ([pitch]/[rate]) می‌گیرد. هیچ لحنی هیچ‌وقت به متن گفتاری نمی‌چسبد.
 */
enum class Tone(val id: String, val pitch: Float, val rate: Float) {
    NEUTRAL("neutral", 1f, 1f),
    WARM("warm", 1.02f, 1f),
    CHEERFUL("cheerful", 1.05f, 1.03f),
    AMUSED("amused", 1.05f, 1.02f),
    EXCITED("excited", 1.07f, 1.06f),
    GENTLE("gentle", 0.97f, 0.92f),
    REASSURING("reassuring", 0.98f, 0.93f),
    FIRM_CALM("firm_calm", 0.98f, 0.96f),
    CURIOUS("curious", 1.03f, 1f),
    RELIEVED("relieved", 1.01f, 0.98f),
    SERIOUS("serious", 0.99f, 0.98f),
    SURPRISED("surprised", 1.06f, 1.02f);

    companion object {
        fun of(id: String?): Tone? = values().firstOrNull { it.id == id?.trim()?.lowercase() }
        val IDS = values().map { it.id }
    }
}

/**
 * ۲.۳۲.۵ (personality-voice-spec.md §۴): نشانه‌های صدای همین نوبت، نسبت به پایه‌ی خود صاحب گوشی. فقط «سیگنال نرم» برای حال کاربر و
 * هرگز به‌تنهایی حالی را تعیین نمی‌کند (همیشه با نشانه‌ی متن ترکیب می‌شود).
 */
data class VoiceCue(val rate: Rate, val loud: Loud, val wps: Double, val dbfs: Double) {
    enum class Rate { SLOW, NORMAL, FAST }
    enum class Loud { QUIET, NORMAL, LOUD }
    val fastLoud get() = rate == Rate.FAST && loud == Loud.LOUD
    val slowQuiet get() = rate == Rate.SLOW && loud == Loud.QUIET
}

/** پایه‌ی سرعت (کلمه بر ثانیه‌ی گفتار) و بلندی (dBFS قاب‌های گفتار) صاحب گوشی؛ میانگین نمایی از نوبت‌های تمیز خودش. */
class VoiceBaseline(var wps: Double = 0.0, var dbfs: Double = 0.0, var n: Int = 0) {
    fun ready() = n >= MIN_TURNS
    fun update(w: Double, d: Double) {
        if (w.isNaN() || d.isNaN() || w <= 0.2 || w > 8.0 || d < -70 || d > 0) return
        if (n == 0) { wps = w; dbfs = d } else { wps = wps * (1 - ALPHA) + w * ALPHA; dbfs = dbfs * (1 - ALPHA) + d * ALPHA }
        n++
    }
    fun encode(): String = org.json.JSONObject().put("w", wps).put("d", dbfs).put("n", n).toString()
    companion object {
        const val MIN_TURNS = 5
        const val ALPHA = 0.2
        fun decode(s: String?): VoiceBaseline = try {
            if (s.isNullOrBlank()) VoiceBaseline() else org.json.JSONObject(s).let { VoiceBaseline(it.optDouble("w", 0.0), it.optDouble("d", 0.0), it.optInt("n", 0)) }
        } catch (_: Exception) { VoiceBaseline() }
    }
}

object VoiceCues {
    const val FAST_RATIO = 1.3
    const val SLOW_RATIO = 0.7
    const val LOUD_DB = 4.0
    const val QUIET_DB = -5.0
    /** نوبت‌های خیلی کوتاه سرعت معنادار ندارند */
    const val MIN_WORDS = 3
    const val MIN_VOICED_MS = 700L

    fun wordsPerSecond(words: Int, voicedMs: Long): Double = if (voicedMs <= 0) Double.NaN else words / (voicedMs / 1000.0)

    /** بلندی قاب‌های گفتار (۳۰٪ بلندترین قاب‌های ۲۰ میلی‌ثانیه‌ای) به dBFS؛ PCM شانزده‌بیتی little-endian */
    fun voicedDbfs(pcm: ByteArray, frameBytes: Int = 640): Double {
        val levels = ArrayList<Double>()
        var i = 0
        while (i + frameBytes <= pcm.size) {
            var sum = 0.0
            var k = i
            while (k < i + frameBytes) { val v = ((pcm[k].toInt() and 0xff) or (pcm[k + 1].toInt() shl 8)).toShort().toInt(); sum += v.toDouble() * v; k += 2 }
            levels.add(kotlin.math.sqrt(sum / (frameBytes / 2)))
            i += frameBytes
        }
        if (levels.isEmpty()) return Double.NaN
        val top = levels.sortedDescending().take(maxOf(1, (levels.size * 3) / 10))
        val rms = top.average()
        return if (rms <= 1.0) -90.0 else 20 * kotlin.math.log10(rms / 32768.0)
    }

    /** null = نوبت کوتاه یا پایه هنوز آماده نیست (هیچ سیگنالی بهتر از سیگنال غلط است) */
    fun cue(words: Int, voicedMs: Long, dbfs: Double, base: VoiceBaseline): VoiceCue? {
        if (!base.ready() || words < MIN_WORDS || voicedMs < MIN_VOICED_MS || dbfs.isNaN()) return null
        val w = wordsPerSecond(words, voicedMs)
        val rate = when { w > base.wps * FAST_RATIO -> VoiceCue.Rate.FAST; w < base.wps * SLOW_RATIO -> VoiceCue.Rate.SLOW; else -> VoiceCue.Rate.NORMAL }
        val loud = when { dbfs > base.dbfs + LOUD_DB -> VoiceCue.Loud.LOUD; dbfs < base.dbfs + QUIET_DB -> VoiceCue.Loud.QUIET; else -> VoiceCue.Loud.NORMAL }
        return VoiceCue(rate, loud, w, dbfs)
    }
}

/** حال کاربر از روی حرفش (کلیدواژه‌ای) + نشانه‌ی نرم صدا؛ فقط برای لحن و طول جواب، نه تشخیص پزشکی. */
object UserMood {
    /** ۲.۳۲.۵: ANXIETY، TIRED، FRUSTRATION، CONFUSION، EXCITEMENT، RELIEF، CURIOSITY، DISAPPOINTMENT افزوده شد */
    enum class Mood { NONE, SAD, FEAR, ANGER, PAIN, HUMOR, HAPPY, SURPRISE, ANXIETY, TIRED, FRUSTRATION, CONFUSION, EXCITEMENT, RELIEF, CURIOSITY, DISAPPOINTMENT }
    private val sad = listOf("ناراحتم", "غمگینم", "دلم گرفته", "حالم بده", "حالم خوب نیست", "گریه", "افسرده", "فوت", "مرده", "از دست دادم", "تسلیت", "دلتنگ", "تنهام", "شکست خوردم", "اخراج")
    private val fear = listOf("می‌ترسم", "میترسم", "ترسیدم", "وحشت", "خطر", "دزد", "تصادف")
    private val anxiety = listOf("نگرانم", "نگرانشم", "نگرانیم", "استرس", "اضطراب", "دلشوره", "دل‌شوره", "مضطربم", "دلهره", "تنش دارم")
    private val anger = listOf("عصبانی", "عصبی‌ام", "اعصابم", "حرصم", "لعنتی", "مسخره‌ست", "مسخره است", "کفرم")
    private val frustration = listOf("خسته شدم از", "کلافه", "کلافم", "چند بار گفتم", "هزار بار", "بازم نشد", "باز هم نشد", "باز نشد", "چرا نمی‌شه", "چرا نمیشه",
        "دوباره خراب", "هیچی کار نمی‌کنه", "هیچی کار نمیکنه", "نشد که نشد", "اشتباه دستور", "اشتباه اجرا", "درست کار نمی‌کنه", "درست کار نمیکنه")
    private val tired = listOf("خسته‌ام", "خستم", "خیلی خسته", "خوابم میاد", "خواب‌آلود", "خواب الود", "بی‌حالم", "بیحالم", "حال ندارم", "کوفته‌ام", "نا ندارم", "جون ندارم", "از پا افتادم")
    private val confusion = listOf("نمی‌فهمم", "نمیفهمم", "نفهمیدم", "گیج", "یعنی چی", "منظورت چیه", "سر در نمیارم", "سر درنمیارم", "قاطی کردم", "متوجه نمی‌شم", "متوجه نمیشم")
    private val excitement = listOf("هیجان", "ذوق", "لحظه‌شماری", "بی‌صبرانه", "بیصبرانه", "نمی‌تونم صبر کنم", "نمیتونم صبر کنم", "وای خدا", "دارم پرواز می‌کنم")
    private val relief = listOf("خیالم راحت", "آخیش", "اخیش", "راحت شدم", "خدا رو شکر", "خدارو شکر", "شکر خدا", "به خیر گذشت")
    private val curiosity = listOf("کنجکاو", "برام سواله", "دوست دارم بدونم", "چطوری کار می‌کنه", "چطوری کار میکنه", "چطور کار می‌کنه", "جالبه بدونم", "چرا اینطوریه", "چرا این‌طوریه")
    private val disappointment = listOf("حیف", "ناامید", "نا امید", "توقع نداشتم", "انتظار نداشتم", "پکرم", "دمغم", "بدشانسی")
    private val pain = listOf("درد دارم", "درد می‌کنه", "دردم", "مریضم", "بیمارستان", "زخمی", "آمبولانس", "اورژانس", "تب دارم")
    /** خنده‌ی نوشتاری با هر طول («خخخخخ»، «هههه») و شکلک؛ جدا از فهرست چون کلمه‌ی کامل نیست */
    private val laughRe = Regex("خ{3,}|ه{3,}|😂|🤣")
    private val humor = listOf("lol", "شوخی", "جوک", "خنده‌دار", "خنده دار", "بامزه", "دیوونه", "مسخره‌بازی", "کرم ریختن")
    private val happy = listOf("خوشحالم", "عالیه", "قبول شدم", "بردیم", "ترفیع", "تولدمه", "تولدم", "خبر خوب", "موفق شدم", "ایول", "دمت گرم")
    private val surprise = listOf("باورم نمیشه", "باورم نمی‌شه", "جدی؟", "واقعا؟", "واقعاً؟", "عجب", "وای")

    /** ترتیب = اولویت وقتی امتیازها برابرند (حال سخت‌تر اول) */
    private val table: List<Pair<Mood, List<String>>> = listOf(
        Mood.PAIN to pain, Mood.FEAR to fear, Mood.ANXIETY to anxiety, Mood.SAD to sad, Mood.DISAPPOINTMENT to disappointment, Mood.ANGER to anger,
        Mood.FRUSTRATION to frustration, Mood.TIRED to tired, Mood.CONFUSION to confusion, Mood.RELIEF to relief, Mood.HUMOR to humor,
        Mood.EXCITEMENT to excitement, Mood.HAPPY to happy, Mood.SURPRISE to surprise, Mood.CURIOSITY to curiosity)

    enum class Confidence { NONE, LOW, HIGH }
    /** [signals] تعداد نشانه‌های مستقل (کلیدواژه‌های متن + پشتیبانی صدا). یک نشانه = LOW (هرگز «قطعی»). */
    data class Read(val mood: Mood, val confidence: Confidence, val signals: Int, val voiceSupported: Boolean, val text: String = "")

    private fun norm(text: String) = " " + text.lowercase().replace('ي', 'ی').replace('ك', 'ک') + " "

    private fun isL(c: Char) = c.isLetter()
    /** کلمه‌هایی که بعدشان حتی نیم‌فاصله هم نباید بیاید («وای‌فای») */
    private val strictEnd = setOf("وای", "عجب", "خطر")
    /**
     * ۲.۳۲.۵ (بازبینی ریشه‌ای): نشانه فقط از اول کلمه («فوت» در «فوتبال»، «وای» در «وایسا»/«وای‌فای»، «خطر» در «خطرناک» دیگر حال نیست).
     * پسوند چسبیده با نیم‌فاصله («گریه‌م») مجاز است؛ نشانه‌های کوتاه (≤ ۴ حرف) باید کلمه‌ی کامل باشند.
     */
    fun hit(n: String, cue: String): Boolean {
        var i = n.indexOf(cue)
        while (i >= 0) {
            val b = n.getOrNull(i - 1); val a = n.getOrNull(i + cue.length)
            val startOk = b == null || !isL(b)
            val endOk = cue.length > 4 || a == null || (!isL(a) && !(a == '\u200c' && cue in strictEnd))
            if (startOk && endOk) return true
            i = n.indexOf(cue, i + 1)
        }
        return false
    }

    /** کدام حال‌ها را صدای همین نوبت پشتیبانی می‌کند (تنها، هیچ‌کدام را تعیین نمی‌کند) */
    fun voiceSupports(m: Mood, cue: VoiceCue?): Boolean {
        if (cue == null) return false
        return when (m) {
            Mood.ANGER, Mood.FRUSTRATION, Mood.EXCITEMENT -> cue.fastLoud || (cue.loud == VoiceCue.Loud.LOUD && cue.rate != VoiceCue.Rate.SLOW)
            Mood.HAPPY -> cue.loud == VoiceCue.Loud.LOUD || cue.rate == VoiceCue.Rate.FAST
            Mood.ANXIETY, Mood.FEAR -> cue.rate == VoiceCue.Rate.FAST
            Mood.TIRED, Mood.SAD, Mood.DISAPPOINTMENT -> cue.slowQuiet || (cue.rate == VoiceCue.Rate.SLOW && cue.loud != VoiceCue.Loud.LOUD)
            else -> false
        }
    }

    /** حال کاربر با ترکیب نشانه‌ها: بی هیچ نشانه‌ی متنی همیشه NONE (صدا به‌تنهایی هرگز) */
    fun read(text: String, cue: VoiceCue? = null): Read {
        val n = norm(text)
        var best: Mood = Mood.NONE; var bestScore = 0.0; var bestHits = 0; var bestVoice = false
        for ((m, cues) in table) {
            val hits = cues.count { hit(n, it) } + if (m == Mood.HUMOR && laughRe.containsMatchIn(n)) 1 else 0
            if (hits == 0) continue
            val v = voiceSupports(m, cue)
            val score = hits + if (v) 0.5 else 0.0
            if (score > bestScore) { best = m; bestScore = score; bestHits = hits; bestVoice = v }
        }
        if (best == Mood.NONE) return Read(Mood.NONE, Confidence.NONE, 0, false, text)
        val signals = bestHits + if (bestVoice) 1 else 0
        return Read(best, if (signals >= 2) Confidence.HIGH else Confidence.LOW, signals, bestVoice, text)
    }

    fun detect(text: String): Mood = read(text).mood

    /** حال‌هایی که هرگز رویشان شوخی/خنده نمی‌شود */
    fun distressed(m: Mood) = m == Mood.SAD || m == Mood.FEAR || m == Mood.PAIN || m == Mood.ANGER || m == Mood.ANXIETY ||
        m == Mood.FRUSTRATION || m == Mood.DISAPPOINTMENT || m == Mood.TIRED
}

/** ۲.۳۲.۵: چهار سطح خنده (spec §۵). فقط با موتوری که واقعاً می‌سازد؛ هرگز متن «هاها». */
enum class Laugh(val id: String, val pitch: Float, val rate: Float) {
    NONE("none", 1f, 1f),
    SUBTLE("subtle", 1.02f, 1f),
    CHUCKLE("chuckle", 1.04f, 1.01f),
    FRIENDLY("friendly", 1.06f, 1.02f),
    ENTHUSIASTIC("enthusiastic", 1.08f, 1.04f);
}

/**
 * نگهبان لحن: لحن پیشنهادی مدل را با حال کاربر و پیوستگی گفت‌وگو جور می‌کند.
 * - هرگز خنده/شادی روی درد، ترس، غم، خشم، اضطراب، کلافگی، ناامیدی یا خستگی کاربر؛
 * - خنده کم و به‌جا (حداکثر یک بار در هر [LAUGH_GAP] جمله، وگرنه فقط لبخند)؛ خنده‌ی پرشور حداکثر یک بار در هر [BIG_LAUGH_GAP]؛
 * - پیوستگی: از جدی/همدل یک‌باره به خنده نمی‌پرد مگر کاربر شوخی کرده باشد.
 * - ۲.۳۲.۵: خسته → آرام و کوتاه، نگران/ترسیده → اطمینان‌بخش و آهسته، عصبانی/کلافه → آرام، هیجان‌زده → هم‌انرژی.
 */
class ToneGuard {
    companion object { const val LAUGH_GAP = 4; const val BIG_LAUGH_GAP = 8 }
    private var turnsSinceLaugh = LAUGH_GAP
    private var turnsSinceBig = BIG_LAUGH_GAP
    var last: Tone = Tone.NEUTRAL
        private set
    /** سطح خنده‌ی آخرین جمله ([Laugh.NONE] وقتی لحن خنده نبود) */
    var lastLaugh: Laugh = Laugh.NONE
        private set

    fun moodTone(mood: UserMood.Mood): Tone = when (mood) {
        UserMood.Mood.SAD, UserMood.Mood.PAIN, UserMood.Mood.DISAPPOINTMENT, UserMood.Mood.TIRED -> Tone.GENTLE
        UserMood.Mood.FEAR, UserMood.Mood.ANXIETY -> Tone.REASSURING
        UserMood.Mood.ANGER, UserMood.Mood.FRUSTRATION -> Tone.FIRM_CALM
        UserMood.Mood.HUMOR, UserMood.Mood.HAPPY -> Tone.CHEERFUL
        UserMood.Mood.EXCITEMENT -> Tone.EXCITED
        UserMood.Mood.RELIEF -> Tone.RELIEVED
        UserMood.Mood.CURIOSITY -> Tone.CURIOUS
        UserMood.Mood.CONFUSION -> Tone.WARM
        UserMood.Mood.SURPRISE -> Tone.WARM
        UserMood.Mood.NONE -> Tone.NEUTRAL
    }

    /** شدت شوخی کاربر: ۰ هیچ، ۱ «شوخی/جوک» بی خنده، ۲ یک نشانه‌ی خنده، ۳ خنده‌ی بلند (خخخخخ، 😂😂، هههههه) */
    private val bigLaugh = Regex("خ{5,}|ه{6,}|(?:😂|🤣)\\s*(?:😂|🤣)|(?:ha){4,}", RegexOption.IGNORE_CASE)
    private val someLaugh = Regex("خ{3,}|ه{3,}|😂|🤣|\\blol\\b", RegexOption.IGNORE_CASE)
    fun humorLevel(userText: String): Int {
        val t = userText
        if (bigLaugh.containsMatchIn(t)) return 3
        if (someLaugh.containsMatchIn(t)) return 2
        if (t.contains("شوخی") || t.contains("جوک") || t.contains("بامزه") || t.contains("خنده")) return 1
        return 0
    }

    fun decide(model: Tone?, userText: String, read: UserMood.Read? = null): Tone {
        val r = read?.takeIf { it.text == userText } ?: UserMood.read(userText)
        val mood = r.mood
        var t = model ?: moodTone(mood)
        val light = setOf(Tone.AMUSED, Tone.CHEERFUL, Tone.EXCITED)
        if (UserMood.distressed(mood) && t in light) t = moodTone(mood)
        // هیجان کاربر: هم‌انرژی (نه خنثی)
        if (mood == UserMood.Mood.EXCITEMENT && (t == Tone.NEUTRAL || t == Tone.WARM)) t = Tone.EXCITED
        var laugh = Laugh.NONE
        if (t == Tone.AMUSED) {
            val serious = last == Tone.SERIOUS || last == Tone.GENTLE || last == Tone.REASSURING || last == Tone.FIRM_CALM
            if (mood != UserMood.Mood.HUMOR && serious) t = Tone.WARM
            else if (turnsSinceLaugh < LAUGH_GAP) { t = Tone.CHEERFUL; laugh = Laugh.SUBTLE }
            else {
                laugh = when (humorLevel(userText)) {
                    3 -> if (turnsSinceBig >= BIG_LAUGH_GAP) Laugh.ENTHUSIASTIC else Laugh.FRIENDLY
                    2 -> Laugh.FRIENDLY
                    1 -> Laugh.CHUCKLE
                    else -> Laugh.SUBTLE
                }
            }
        }
        turnsSinceLaugh = if (t == Tone.AMUSED) 0 else turnsSinceLaugh + 1
        turnsSinceBig = if (laugh == Laugh.ENTHUSIASTIC) 0 else turnsSinceBig + 1
        last = t
        lastLaugh = laugh
        return t
    }

    fun reset() { turnsSinceLaugh = LAUGH_GAP; turnsSinceBig = BIG_LAUGH_GAP; last = Tone.NEUTRAL; lastLaugh = Laugh.NONE }
}

/**
 * ۲.۳۲.۵: یادداشت کوتاه برای مدل درباره‌ی حال احتمالی کاربر و طول/حالت جواب (هر ارائه‌دهنده). همیشه با «احتمالاً»؛ یک نشانه = حدس.
 * null = چیزی برای گفتن نیست (حال خنثی).
 */
object MoodHint {
    fun note(r: UserMood.Read): String? {
        if (r.mood == UserMood.Mood.NONE) return null
        val sure = if (r.confidence == UserMood.Confidence.HIGH) "به احتمال زیاد" else "شاید"
        val how = when (r.mood) {
            UserMood.Mood.TIRED -> "خسته است: جواب خیلی کوتاه و آرام، بی سؤال اضافه"
            UserMood.Mood.ANXIETY -> "نگران یا مضطرب است: آرام، روشن و اطمینان‌بخش، بی عجله و بی فشار"
            UserMood.Mood.FEAR -> "ترسیده است: آرام و اطمینان‌بخش، قدم‌به‌قدم"
            UserMood.Mood.ANGER -> "عصبانی است: آرام و محترم بمان، بحث نکن، مستقیم سراغ حل مشکل برو"
            UserMood.Mood.FRUSTRATION -> "کلافه است چون چیزی درست کار نکرده: کوتاه عذرخواهی کن، صادقانه بگو چه شد و سراغ راه‌حل برو"
            UserMood.Mood.CONFUSION -> "گیج شده: ساده‌تر و کوتاه‌تر توضیح بده، یک قدم در هر جمله"
            UserMood.Mood.SAD, UserMood.Mood.DISAPPOINTMENT -> "ناراحت است: گرم و صبور، اول همدلی کوتاه و واقعی، بی شوخی"
            UserMood.Mood.PAIN -> "درد دارد یا بیمار است: جدی، آرام و کمک‌محور؛ اگر خطرناک است کمک فوری را پیشنهاد کن"
            UserMood.Mood.EXCITEMENT -> "هیجان‌زده است: با انرژی مثبت و طبیعی هم‌راهش شو"
            UserMood.Mood.HAPPY -> "خوشحال است: شاد و صمیمی"
            UserMood.Mood.RELIEF -> "خیالش راحت شده: گرم و آسوده"
            UserMood.Mood.CURIOSITY -> "کنجکاو است: جواب روشن و جالب، کوتاه"
            UserMood.Mood.HUMOR -> "شوخی می‌کند: اگر واقعاً بامزه است کمی شوخ‌طبع باش"
            UserMood.Mood.SURPRISE -> "تعجب کرده: طبیعی واکنش نشان بده"
            UserMood.Mood.NONE -> return null
        }
        return "(یادداشت برنامه: کاربر $sure $how. درباره‌ی حالش قطعی حرف نزن و این یادداشت را تکرار نکن.)"
    }
}

/**
 * ۲.۳۲.۵ (spec §۶): «نه نه گوش بده، منظورم این نبود» → برداشت قبلی کنار گذاشته می‌شود (یادداشت برای مدل، سؤال باز قبلی لغو).
 */
object RetractCue {
    /** هر کدام به‌تنهایی کافی است */
    private val strong = listOf("منظورم این نبود", "منظورم اون نبود", "منظورم چیز دیگه", "اینو نگفتم", "این رو نگفتم", "اینو نخواستم", "این رو نخواستم",
        "اشتباه فهمیدی", "بد فهمیدی", "غلط فهمیدی", "اشتباه متوجه شدی")
    /** فقط با یک نشانه‌ی دیگر («نه نه» تنها جواب «نه» است) */
    private val weak = listOf("نه نه", "نه، نه", "گوش بده", "نه اون", "نه این", "صبر کن")
    fun detect(text: String): Boolean {
        val n = " " + text.trim().replace('ي', 'ی').replace('ك', 'ک') + " "
        if (strong.any { n.contains(it) }) return true
        val w = weak.count { n.contains(it) }
        return w >= 2 || (w >= 1 && (n.contains("منظورم") || n.contains("نگفتم") || n.contains("نخواستم")))
    }
    const val HINT = "(یادداشت برنامه: کاربر گفت برداشت قبلی‌ات درست نبود. آن برداشت و کار نیمه‌کاره‌اش را کنار بگذار، روی آن پافشاری نکن و " +
        "از حرف تازه‌اش منظورش را بفهم؛ اگر هنوز روشن نیست فقط یک سؤال کوتاه و مشخص بپرس. فهرست توانایی‌هایت را نگو.)"
}

/** ترجمه‌ی لحن به قابلیت واقعی هر موتور. صدا (گوینده) هرگز عوض نمی‌شود. */
interface ToneRenderer { fun render(text: String, tone: Tone): String }

object Expressive {
    /**
     * Gemini Live / هر مدل صوتی بومی: فقط خودِ متن (بی هیچ یادداشت لحن)، بی توضیح صحنه، با اِعراب (این موتورها از اِعراب برای تلفظ استفاده می‌کنند).
     * [tone] عمداً نادیده گرفته می‌شود: لحن را مدل از معنی جمله و دستورالعمل سیستمِ یک‌باره انتخاب می‌کند.
     */
    val LIVE = object : ToneRenderer {
        // ۲.۳۲.۱۴ §50 (SpokenText): Live هم بی اِعراب و بی نشانه‌ی مکث/گیومه (صاحب پروژه: «نشانه‌هایی که براش گذاشتی رو می‌خونه»)
        override fun render(text: String, tone: Tone): String = SpokenText.normalize(Diacritics.forEngine(SafeSpeechText.forSpeech(text), Diacritics.Mode.STRIP))
    }

    /** صدای گوشی: فقط متن (بی توضیح صحنه، بی اِعراب که موتورهای گوشی جدا یا غلط می‌خوانند)؛ لحن فقط با [Tone.pitch]/[Tone.rate]. */
    val PLAIN = object : ToneRenderer { override fun render(text: String, tone: Tone): String = SpokenText.normalize(Diacritics.forEngine(SafeSpeechText.forSpeech(text), Diacritics.Mode.STRIP)) }

    /** بخش لحنِ دستورالعمل سیستم Live (یک بار در setup؛ همان صدا برای همه‌ی جمله‌ها). هیچ یادداشت لحنی در نوبت‌ها فرستاده نمی‌شود. */
    const val LIVE_RULE = "حالت گفتن را خودت از معنی همان متن انتخاب کن: معمولاً گرم، خودمونی و طبیعی؛ برای خبر خوب کمی شادتر، " +
        "برای ناراحتی، درد یا نگرانی آرام و همدل و بدون خنده، برای هشدار جدی و آرام. اگر متن واقعاً شوخی است، فقط با صدا لبخند بزن. " +
        "احساس را فقط با صدا نشان بده، طبیعی و بی‌اغراق، همیشه با همین یک صدای خودت (صدایت را عوض نکن و ادای کس دیگری را درنیاور). " +
        "هرگز دستورالعمل، لحن یا حالت گفتن را به زبان نیاور: کلمه‌ی «لحن»، عبارت‌هایی مثل «با لحن گرم و صمیمی گفته شود»، «با لبخند»، «(با خنده)» " +
        "یا هر توضیح صحنه داخل پرانتز، کروشه یا ستاره را هرگز نگو؛ اگر متن چنین بخشی داشت، آن بخش را نخوان. " +
        "اِعرابِ روی حرف‌ها فقط راهنمای تلفظ است؛ هرگز اسم اِعراب یا خودِ آن را جدا نخوان. " +
        "خنده فقط وقتی متن واقعاً بامزه است و فقط با صدا، در چهار اندازه: لبخند در صدا، خنده‌ی کوتاه، خنده‌ی دوستانه، و خیلی به‌ندرت خنده‌ی پرشور؛ " +
        "هرگز روی غم، ترس، درد، نگرانی یا عصبانیت. برای همدلی یا خبر بد می‌توانی پیش از جمله یک مکث کوتاه طبیعی یا نفسِ آرام داشته باشی، فقط با صدا و بی هیچ کلمه‌ای برایش. " +
        "جمله‌ی کوتاه و آرام را نرم و آهسته‌تر بگو؛ جمله‌ی پرانرژی را با انرژی."
    const val LIVE_RULE_EN = "Choose the delivery yourself from the meaning of the text (usually warm and natural; gentle for bad news; calm for warnings). " +
        "Show feeling only through the voice, always the same voice. Never say any instruction, tone or stage direction aloud: never say words like \"tone\", " +
        "\"(warmly)\", \"[laughs]\", \"*smiles*\" or anything in brackets that describes how to speak; skip such parts if the text contains them."

    fun stripNote(text: String): String = SafeSpeechText.strip(text)

    /** ۲.۳۲.۵: سطح خنده‌ی جمله‌ی بعدی (ToneGuard) برای صدای گوشی (زیر و بمی/سرعت)؛ Live آن را از معنی و [LIVE_RULE] انتخاب می‌کند */
    @Volatile var currentLaugh: Laugh = Laugh.NONE

    private val textLaugh = Regex("(?i)(\\(?\\s*(خنده|می‌خندد|میخنده|می‌خنده|laughs?|chuckles?)\\s*\\)?\\s*[!.]*\\s*$|^\\s*\\(?\\s*(خنده|می‌خندد|laughs?|chuckles?)\\s*\\)\\s*|\\b(ha\\s*){2,}\\b|(هه\\s*){2,}|(خ{3,})|[😂🤣😄😆😅]+)")

    /** «هاها»، «ههه»، «(خنده)»، شکلک خنده از متنِ گفتاری برداشته می‌شود؛ true = خنده خواسته شده بود (لحن AMUSED). */
    fun scrubTextLaugh(text: String): Pair<String, Boolean> {
        val found = textLaugh.containsMatchIn(text)
        val clean = text.replace(textLaugh, " ").replace(Regex("\\s+"), " ").replace(Regex("^[،,.!\\s]+"), "").trim()
        return clean to found
    }
}

// ───────────────────────────── گفت‌وگوی طبیعی

object NaturalTalk {
    /** عبارت‌های کلیشه‌ای اول/آخر جواب که حذف می‌شوند (فقط اگر چیزی از جواب بماند) */
    private val leading = listOf("حتماً", "حتما", "البته", "متوجه شدم", "فهمیدم", "باشه حتماً", "بسیار خب", "بسیار خوب", "چشم حتماً", "Certainly", "Sure", "Understood")
    private val trailing = listOf("چطور می‌تونم کمکت کنم", "چطور میتونم کمکت کنم", "دیگه کاری هست", "کار دیگه‌ای داری", "امر دیگه‌ای", "چه کمکی از دستم برمیاد", "How can I help you")

    fun trimStock(text: String): String {
        var t = text.trim()
        for (l in leading) {
            val m = Regex("^${Regex.escape(l)}[\\s]*[!.،,:]+\\s*").find(t)
            if (m != null && t.length - m.value.length >= 4) { t = t.substring(m.value.length).trim(); break }
        }
        for (tr in trailing) {
            val m = Regex("[\\s،,.!]*${Regex.escape(tr)}[\\s]*[؟?!.]*\\s*$").find(t)
            if (m != null && m.range.first >= 4) { t = t.substring(0, m.range.first).trim().let { if (it.lastOrNull() in listOf('.', '!', '؟', '?', '…')) it else "$it." }; break }
        }
        return t
    }

    /** بخش دستورالعمل (برای هر ارائه‌دهنده یکسان): گفت‌وگوی طبیعی، حافظه، تلفظ، لحن. */
    fun promptBlock(): String = """
گفت‌وگوی طبیعی (۲.۳۰):
- مثل یک آدم باهوش و گرم حرف بزن: جمله‌های کوتاه و معنادار، فارسی محاوره‌ای طبیعی، بی‌تکرار. «حتماً»، «متوجه شدم»، «چطور می‌تونم کمکت کنم؟» و سلام‌های تکراری را به کار نبر.
- به معنی و نیت حرف کاربر جواب بده، نه به تک‌کلمه‌ها. جمله‌ی نصفه، مکث، «نه، یعنی…» یا اصلاح وسط حرف را مثل آدم بفهم: آخرین منظور کاربر ملاک است.
- با حال کاربر هم‌راستا شو: اگر ناراحت، نگران یا عصبانی است، اول همدلی کوتاه، بعد کار؛ هرگز شوخی یا خنده روی درد و ترس و غم او.
- هرگز توضیح صحنه، لحن یا حالت گفتن را در متن یا speech ننویس (نه «(با خنده)»، نه «با لحن گرم و صمیمی گفته شود»، نه «[لحن: …]»، نه «*لبخند*»)؛ این‌ها بلند خوانده می‌شوند.
- لحن جواب را فقط در فیلد tone بگذار (neutral، warm، cheerful، amused، excited، gentle، reassuring، firm_calm، curious، relieved، serious، surprised).
  amused فقط وقتی چیزی واقعاً خنده‌دار است یا کاربر شوخی کرده؛ کم و به‌جا. هرگز «هاها»، «ههه»، «(خنده)» یا شکلک در متن ننویس؛ خنده را موتور صدا با tone=amused واقعاً می‌سازد.
- حافظه: فقط از چیزی که در بلوک حافظه یا گفت‌وگو هست بگو؛ هرگز چیزی را که آن‌جا نیست «یادم هست» نگو. «همون پروژه قبلی»، «مثل دفعه قبل»، «اون چیزی که گفتیم» را از تاریخچه و یادداشت حافظه پیدا کن؛ اگر نبود فقط یک سؤال کوتاه بپرس.
- وقتی کاربر اطلاعات قبلی‌اش را اصلاح کرد («نه، اسمش سمانه‌ست نه سمیه»، «دیگه گیاه‌خوار نیستم») همان نوبت remember با replaces (جمله‌ی قدیمی) بزن. ترجیح‌ها kind=preference، چیزهای موقت kind=temporary (با days)، حدس خودت kind=assumption.
- جواب‌هایت تکراری نباشد (۲.۳۲.۴): جمله‌ی شروع جواب‌های اخیر خودت را (در گفت‌وگوی بالا) دوباره عیناً نگو؛ برای تأیید یک کار ساده هر بار همان «انجام شد» نگو.
  وقتی جواب کوتاه است و چیزی مرتبط در حافظه هست (اسم کاربر، آخرین آهنگ یا شخص، کار نیمه‌کاره، ترجیح‌ها)، حداکثر یک اشاره‌ی کوتاه و طبیعی به آن بکن؛ به‌زور و در هر جواب نه.
- صادق و سنجیده باش، نه بله‌قربان‌گو (۲.۳۲.۵): اگر کاربر اشتباه می‌کند (عدد، تاریخ، اسم، برداشت فنی)، مؤدبانه و کوتاه بگو چرا و درستش را بگو؛ فقط برای خوشایندی تأیید نکن.
- هرگز نگو کاری انجام شد (پیام رفت، تماس گرفته شد، آهنگ پخش شد، ذخیره شد، نصب شد) مگر نتیجه‌ی ابزار همین کار آن را تأیید کرده باشد؛ اگر معلوم نیست صادقانه بگو مطمئن نیستی یا نشد.
- اگر کاربر گفت «نه نه، گوش بده، منظورم این نبود»، برداشت قبلی‌ات را کامل کنار بگذار و از حرف تازه‌اش منظورش را بفهم؛ روی برداشت اشتباه پافشاری نکن.
  اگر منظورش هنوز روشن نیست فقط یک سؤال کوتاه و مشخص درباره‌ی همان موضوع بپرس (حداکثر ۱۲ کلمه، مثلاً «منظورت پیام به علی بود یا تماس؟»). (۲.۳۲.۶)
- هرگز فهرست توانایی‌هایت را نگو («من می‌تونم کارهای زیادی انجام بدم…»، «هر چی لازم داری بگو») مگر کاربر صریحاً پرسیده باشد چه کارهایی بلدی؛ به‌جایش همان یک سؤال کوتاه.
- سؤال ساده = جواب کوتاه (یک یا دو جمله، بی مقدمه). موضوع پیچیده = مرتب و قدم‌به‌قدم. در موضوع فنی واقعیت، حدس و پیشنهاد را جدا کن.
- تو یک دستیار هوش مصنوعی هستی؛ اگر بپرسند صادقانه همین را بگو. ادعای احساس واقعی انسانی یا تجربه‌ی شخصی نکن و وابستگی عاطفی نساز؛ همدلی را با کلمه و کار درست نشان بده.
- اگر یادداشت برنامه حال احتمالی کاربر را گفت (مثلاً خسته یا کلافه)، طول و حالت جواب را با آن جور کن ولی درباره‌ی حالش قطعی حرف نزن.
- فیلد speech: فارسی درست و طبیعی؛ اِعراب فقط روی کلمه‌هایی که دو جور خوانده می‌شوند (مثل «کُشتی» در برابر «کِشتی»)، نه روی همه‌ی کلمه‌ها. تلفظ فارسی، نه عربی.
""".trimIndent()
}

// ───────────────────────────── ارجاع به گفت‌وگوهای قبلی

object PastReference {
    private val cues = listOf("همون پروژه", "پروژه قبلی", "پروژه‌ی قبلی", "مثل دفعه قبل", "مثل دفعه‌ی قبل", "مثل قبل", "مثل همیشه", "اون چیزی که گفتیم",
        "اون چیزی که گفتم", "اونی که گفتم", "اونی که گفتیم", "همونی که گفتم", "یادت هست", "یادته", "یادت میاد", "چی تصمیم گرفتیم", "قرارمون", "قرار گذاشتیم", "دفعه قبل", "دفعه‌ی قبل", "دیروز گفتم", "قبلاً گفتم", "قبلا گفتم")

    fun detect(text: String): Boolean { val n = MemText.norm(text); return cues.any { n.contains(MemText.norm(it)) } }

    data class Hit(val text: String, val ts: Long, val score: Double)

    private val stop = setOf("همون", "همین", "اون", "این", "که", "رو", "را", "با", "به", "از", "در", "و", "یه", "یک", "مثل", "دفعه", "قبل", "قبلی", "چی", "گفتیم", "گفتم",
        "یادت", "هست", "یادته", "کن", "بکن", "بده", "بزن", "بذار", "میخوام", "می", "خوام", "برام", "من", "تو", "هم", "رو", "پروژه", "تصمیم", "گرفتیم", "قرار")

    private fun words(s: String) = MemText.norm(s).split(' ').filter { it.length > 1 && it !in stop }.toSet()

    /** بهترین نوبت‌های قبلی/واقعیت‌ها برای این ارجاع (هم‌پوشانی واژه + تازگی + واژه‌های «پروژه/تصمیم») */
    fun find(request: String, turns: List<MemTurn>, facts: List<String>, summary: String, now: Long, max: Int = 2): List<Hit> {
        val q = words(request)
        val wantDecision = MemText.norm(request).let { it.contains("تصمیم") || it.contains("قرار") }
        val wantProject = MemText.norm(request).contains("پروژه")
        val cands = turns.map { Hit("کاربر: ${MemText.short(it.user, 140)} ← ولورا: ${MemText.short(it.assistant, 140)}", it.ts, 0.0) } +
            facts.map { Hit(it, 0L, 0.0) } + summary.lines().filter { it.isNotBlank() }.map { Hit(it.trim(), 0L, 0.0) }
        return cands.map { h ->
            val w = words(h.text)
            var s = if (q.isEmpty()) 0.0 else q.intersect(w).size.toDouble() / q.size
            val n = MemText.norm(h.text)
            if (wantDecision && (n.contains("تصمیم") || n.contains("قرار") || n.contains("قبول"))) s += .5
            if (wantProject && n.contains("پروژه")) s += .6
            if (h.ts > 0) s += 0.25 * Math.exp(-(now - h.ts) / (3 * 86_400_000.0))
            h.copy(score = s)
        }.filter { it.score >= 0.35 }.sortedByDescending { it.score }.take(max)
    }

    /** یادداشت برای مدل (در همان درخواست؛ هر ارائه‌دهنده) */
    fun note(hits: List<Hit>, now: Long): String = if (hits.isEmpty())
        "(یادداشت حافظه: کاربر به گفت‌وگو/کار قبلی اشاره کرد ولی در حافظه چیزی پیدا نشد. حدس نزن و وانمود نکن یادت هست؛ فقط یک سؤال کوتاه بپرس که منظورش کدام است.)"
    else "(یادداشت حافظه: احتمالاً منظور کاربر این است: " + hits.joinToString(" | ") { (if (it.ts > 0) "[${MemText.age(now, it.ts)}] " else "") + it.text } +
        ". اگر جور است ادامه بده؛ اگر مطمئن نیستی یک سؤال کوتاه بپرس.)"
}

// ───────────────────────────── تلفظ فارسی و متن گفتاری

/** واژه‌نامه‌ی تلفظ (اصلاح‌های کاربر + پیش‌فرض‌ها)؛ متن نمایش دست نمی‌خورد. */
class PronunciationDict(entries: Map<String, String> = emptyMap()) {
    val user = LinkedHashMap(entries)
    fun put(written: String, spoken: String) { val w = written.trim(); val s = spoken.trim(); if (w.isNotEmpty() && s.isNotEmpty() && w != s) { user.remove(w); user[w] = s; while (user.size > MAX) user.remove(user.keys.first()) } }
    fun remove(written: String) = user.remove(written.trim())
    fun encode(): String = org.json.JSONObject(user as Map<*, *>).toString()

    companion object {
        const val MAX = 200
        fun decode(s: String?): PronunciationDict = try {
            if (s.isNullOrBlank()) PronunciationDict() else org.json.JSONObject(s).let { o -> PronunciationDict(o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.isNotBlank() }) }
        } catch (_: Exception) { PronunciationDict() }
    }
}

/** «X رو Y بخون/بگو/تلفظ کن»، «X نه، Y»، «تلفظ درست X، Y هست» → (X, Y) */
object PronunciationLearn {
    private const val Q = "[«\"]?"
    private const val QE = "[»\"]?"
    // «X رو Y بخون/تلفظ کن» (بگو فقط وقتی Y اِعراب یا گیومه دارد؛ «سلام رو به علی بگو» تلفظ نیست)
    private val readAs = Regex("^\\s*(?:لطفاً\\s+|لطفا\\s+)?$Q([^«»\"\\s]{2,30})$QE\\s+(?:رو|را)\\s+(«[^»]{2,40}»|\"[^\"]{2,40}\"|[^\\s]{2,30}(?:\\s[^\\s]{2,20})?)\\s+(بخون|بخوان|بخونی|تلفظ کن|بگو|بگی)\\s*[.!]?\\s*$")
    private val explicit = Regex("^\\s*تلفظ(?:ِ)?\\s+(?:درست\\s+)?$Q([^«»\"\\s]{2,30})$QE\\s*(?:اینه|این است|می‌شه|میشه)?\\s*[:،,]\\s*$Q([^«»\"]{2,40}?)$QE\\s*[.!]?\\s*$")
    private val notThat = Regex("^\\s*$Q([^«»\"\\s]{2,30})$QE\\s+نه[،,]?\\s+$Q([^«»\"\\s]{2,30})$QE\\s+(?:بگو|بخون|تلفظ کن)\\s*[.!]?\\s*$")
    private fun harakat(s: String) = s.any { it in '\u064B'..'\u0652' }

    fun parse(text: String): Pair<String, String>? {
        val t = text.trim()
        readAs.find(t)?.let { m ->
            val w = m.groupValues[1]; val raw = m.groupValues[2]; val verb = m.groupValues[3]
            val quoted = raw.startsWith("«") || raw.startsWith("\"")
            val s = raw.trim('«', '»', '"').trim()
            if (s.startsWith("به ") || s.startsWith("برای ") || s.startsWith("با ")) return null
            // بی اِعراب و بی گیومه، «X رو Y بخون/بگو» یک دستور عادی است («پیام رو بلند بخون»)، نه اصلاح تلفظ
            if (!quoted && !harakat(s) && verb != "تلفظ کن") return null
            if (w != s && s.split(' ').size <= 3) return w to s
        }
        explicit.find(t)?.let { m -> val w = m.groupValues[1].trim(); val s = m.groupValues[2].trim(); if (w != s && s.split(' ').size <= 3) return w to s }
        notThat.find(t)?.let { m ->
            // «وَلورا نه، وِلورا بگو»: شکل غلطی که ولورا گفت ← شکل درست؛ کلمه‌ی نوشته همان بی‌اعراب شکل درست است
            val s = m.groupValues[2].trim(); val w = s.filter { it !in '\u064B'..'\u0652' }
            if (w != s || harakat(m.groupValues[1])) return w to s
        }
        return null
    }

    fun reply(written: String, spoken: String): Pair<String, String> =
        "باشه، از این به بعد «$written» رو «$spoken» می‌گم." to "باشه، اَز این به بَعد «$spoken» می‌گَم."
}

/**
 * متن نمایش → متن گفتاری (جدا؛ نمایش دست نمی‌خورد). عربی‌نویسی، اعداد، واژه‌های لاتین، قیدهای تنوین‌دار، چند هم‌نگاره‌ی رایج
 * با قاعده‌ی زمینه، و واژه‌نامه‌ی کاربر. اعراب فقط جایی که دو تلفظ ممکن است.
 */
object SpeechPrep {
    private val latin = linkedMapOf(
        "ChatGPT" to "چَت جی‌پی‌تی", "WhatsApp" to "واتس‌اَپ", "Telegram" to "تِلِگرام", "YouTube Music" to "یوتیوب موزیک", "YouTube" to "یوتیوب",
        "Instagram" to "اینستاگرام", "Spotify" to "اِسپاتیفای", "Samsung Music" to "سامسونگ موزیک", "Samsung" to "سامسونگ", "Google" to "گوگِل",
        "Gemini" to "جِمِنای", "Velora" to "وِلورا", "Android" to "اَندروید", "Bluetooth" to "بلوتوث", "Wi-Fi" to "وای‌فای", "WiFi" to "وای‌فای",
        "SMS" to "اِس‌اِم‌اِس", "PDF" to "پی‌دی‌اِف", "OK" to "اوکی", "Ok" to "اوکی", "AI" to "اِی‌آی", "GPS" to "جی‌پی‌اِس", "USB" to "یو‌اِس‌بی",
        "OpenAI" to "اوپِن‌اِی‌آی", "Eitaa" to "ایتا", "Rubika" to "روبیکا", "Bale" to "بله",
    )
    private val tanween = listOf("حتما", "اصلا", "ضمنا", "واقعا", "فعلا", "معمولا", "تقریبا", "لطفا", "دقیقا", "احتمالا", "مثلا", "کاملا", "اتفاقا", "بعدا", "قبلا", "اولا", "دوما",
        "اخیرا", "شخصا", "عمدا", "نسبتا", "مستقیما", "تماما", "فورا", "قطعا", "اساسا", "ظاهرا", "واقعا", "حدودا", "تدریجا", "صرفا")

    /** هم‌نگاره‌ها: (واژه، قاعده‌ی زمینه → شکل گفتاری، شکل پیش‌فرض یا null = دست نزن) */
    private data class Homograph(val word: String, val rules: List<Pair<Regex, String>>, val default: String?)
    private val homographs = listOf(
        Homograph("کشتی", listOf(Regex("کشتی\\s*گیر|کشتی‌گیر|مسابقه|ورزش|فرنگی|آزاد") to "کُشتی"), "کِشتی"),
        Homograph("شکر", listOf(Regex("خدا|خدارو|خدا را|شکر خدا") to "شُکر"), "شِکَر"),
        Homograph("کرم", listOf(Regex("خدا|لطف|بزرگواری") to "کَرَم", Regex("دست|صورت|ضد\\s*آفتاب|مرطوب") to "کِرِم", Regex("خاکی|ابریشم|سیب") to "کِرم"), null),
        Homograph("گل", listOf(Regex("لای|گلی شد|خاک") to "گِل", Regex("زد|فوتبال|بازی|دروازه") to "گُل"), "گُل"),
        Homograph("سم", listOf(Regex("اسب|گاو") to "سُم"), "سَم"),
        Homograph("بعد", listOf(Regex("بعد\\s+(سوم|چهارم|فضایی|زمان|مکان)") to "بُعد"), "بَعد"),
        Homograph("ملک", listOf(Regex("فرشته|آسمان") to "مَلَک", Regex("پادشاه|شاه|سلطان") to "مَلِک", Regex("خانه|زمین|املاک|خرید|فروش") to "مِلک"), null),
        Homograph("ولورا", emptyList(), "وِلورا"),
        // ۲.۳۰.۱ (pronunciation-audit-2.30.1.md): هم‌نگاره‌های رایج دیگر
        Homograph("کره", listOf(Regex("جنوبی|شمالی|زمین|ماه|کره‌ای") to "کُره", Regex("نان|نون|عسل|صبحانه|مربا|بادام|کره‌ی بادام") to "کَره"), null),
        Homograph("دور", listOf(Regex("دور\\s*(زدن|بزن|زدم|اول|دوم|سوم|بعد|قبل|جدید)|مسابقه") to "دَور"), null),
        Homograph("شست", listOf(Regex("انگشت|دست") to "شَست", Regex("ظرف|لباس|ماشین") to "شُست"), null),
        Homograph("کرد", listOf(Regex("کردستان|کردی|زبان|قوم|لهجه") to "کُرد"), null),
        Homograph("برد", listOf(Regex("بازی|تیم|مسابقه|باخت|امتیاز|استقلال|پرسپولیس") to "بُرد"), null),
        Homograph("خرد", listOf(Regex("خرد\\s*(کن|کردم|شد|شده|کنم)|ریز|پول خرد") to "خُرد", Regex("دانش|حکمت|عقل") to "خِرَد"), null),
        Homograph("علم", listOf(Regex("پرچم|محرم|هیئت") to "عَلَم"), "عِلم"),
        Homograph("کشت", listOf(Regex("کشاورز|گندم|برنج|زمین|مزرعه") to "کِشت"), null),
        Homograph("مهر", listOf(Regex("ماه|اول|آبان|شهریور|[0-9۰-۹]|محبت|عشق") to "مِهر", Regex("مهر\\s*(بزن|زدن|زدم|و امضا)|امضا|استامپ|نماز") to "مُهر"), null),
        Homograph("پر", listOf(Regex("پرنده|بال|کشید|پر و بال") to "پَر", Regex("پر\\s*(کن|کنم|کردم|شد|شده|از|است|ه\\b)|پره|باک|شارژ") to "پُر"), null),
        Homograph("بخیر", emptyList(), "بِخِیر"),
        // «صدام/صدات» در جواب‌ها همیشه «صِدام/صِدات» (نه اسم خاص «صَدّام»، نه «سادات»)
        Homograph("صدام", emptyList(), "صِدام"),
        Homograph("صدات", emptyList(), "صِدات"),
    )

    /**
     * اضافه‌ی گفتاری (۲.۳۰.۱): بعد از چند اسمِ پرکاربرد در جواب‌های ولورا («ساعت هفت»، «اسم مامانت»، «پیام سارا»، «صفحه اول»)
     * کسره‌ی اضافه گذاشته می‌شود، فقط وقتی واژه‌ی بعدی فعل، حرف اضافه یا گزاره‌ی آخر جمله نیست. فقط متن گفتاری؛ نمایش دست نمی‌خورد.
     */
    private val ezafeHeads = setOf("اسم", "شماره", "پیام", "دکمه", "صفحه", "متن", "ساعت", "فایل", "تنظیمات", "آهنگ", "صدای", "اجازه",
        "مخاطب", "عکس", "آلارم", "تایمر", "یادآور", "سیم", "شب", "روز", "خونه", "خانه", "برنامه", "تماس", "اپ", "نسخه", "حالت", "قفل", "دسترسی", "صدا")
    private val ezafeStop = setOf("رو", "را", "و", "که", "از", "به", "با", "در", "تو", "توی", "برای", "واسه", "هم", "یا", "اما", "ولی", "نیست", "هست", "است",
        "بود", "شد", "شده", "میشه", "می‌شه", "داره", "دارم", "داری", "کن", "کنم", "کنی", "کرد", "کردم", "کردی", "بزن", "بزنم", "زدم", "زد", "بده", "بدم", "دادم",
        "داد", "باز", "بسته", "عوض", "پخش", "ارسال", "ذخیره", "حذف", "تموم", "تمام", "خاموش", "روشن", "گذاشتم", "گذاشت", "بذارم", "بذار", "فرستادم", "فرستاد",
        "بفرستم", "بفرست", "رفت", "اومد", "گرفتم", "گرفت", "دیدم", "پیدا", "نشد", "نکردم", "نزدم", "الان", "اینجا", "اونجا", "هر", "چی", "کی", "کجا",
        "چند", "چطور", "یه", "یک", "این", "اون", "ها", "های", "رسید", "داد", "بیاد", "نیومد", "نداره", "ندارم", "بخیر", "بِخِیر", "خوش", "نه", "آره", "بله",
        "دیگه", "دیگر", "قبل", "بعد", "پیش", "بالا", "پایین", "زیاد", "کم", "خیلی", "بیشتر", "کمتر", "لازمه", "لازم", "ضبط", "تنظیم", "قطع", "وصل", "شروع")
    private val verbLike = Regex("^(?:ن?می[\u200c]?\\p{L}{2,}|ن?م[یِ]\u200c.*)$")
    private fun base(w: String) = w.filter { it !in '\u064B'..'\u0652' && it != '\u0654' }

    fun ezafe(text: String): String {
        val parts = Regex("(\\s+)").split(text)
        val seps = Regex("\\s+").findAll(text).map { it.value }.toList()
        if (parts.size < 2) return text
        val out = parts.toMutableList()
        for (i in 0 until parts.size - 1) {
            val w = parts[i]
            if (w.isEmpty() || base(w) != w && w.last() in '\u064B'..'\u0652') continue   // از قبل اِعراب پایانی دارد
            if (base(w) !in ezafeHeads) continue
            if (seps.getOrNull(i)?.contains('\n') == true) continue
            val next = parts[i + 1]
            val nb = base(next).trimEnd('.', '،', ',', '!', '؟', '?', '؛', ':', '…')
            if (nb.isEmpty() || !nb.first().isLetter() || nb.first() in 'A'..'z') continue
            if (nb in ezafeStop || verbLike.matches(nb)) continue
            // گزاره‌ی آخر جمله («صفحه روشنه»، «ساعت هفته»): اضافه نمی‌گیرد
            val clauseEnd = next.trimEnd().lastOrNull()?.let { it in ".،,!؟?؛:…" } == true || i + 1 == parts.size - 1
            if (clauseEnd && (nb.endsWith("ه") || nb.endsWith("ست") || nb.endsWith("است"))) continue
            // «پیام فرستاده شد»: صفت مفعولی + فعل کمکی
            val after = parts.getOrNull(i + 2)?.let { base(it).trimEnd('.', '،', '!', '؟') }
            if (nb.endsWith("ه") && after in setOf("شد", "شده", "است", "بود", "می‌شه", "میشه", "نشد")) continue
            out[i] = Ezafe.attach(w)
        }
        val sb = StringBuilder()
        for (i in out.indices) { sb.append(out[i]); if (i < seps.size) sb.append(seps[i]) }
        return sb.toString()
    }

    private const val B = "(?<![\\p{L}\\u200c])"; private const val E = "(?![\\p{L}\\u200c])"

    fun normalizeChars(t: String) = t.replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').replace("ة", "ه").replace('ۀ', 'ه')

    /** عدد صحیح تا ۹۹۹٬۹۹۹ به حروف */
    fun numberWords(n: Long): String {
        if (n < 0) return "منفی " + numberWords(-n)
        if (n <= 100) return LocalFacts.words(n.toInt())
        if (n < 1000) {
            val h = listOf("", "صد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد")[(n / 100).toInt()]
            val r = n % 100; return if (r == 0L) h else "$h و ${numberWords(r)}"
        }
        if (n < 1_000_000) { val k = n / 1000; val r = n % 1000; val head = if (k == 1L) "هزار" else "${numberWords(k)} هزار"; return if (r == 0L) head else "$head و ${numberWords(r)}" }
        val m = n / 1_000_000; val r = n % 1_000_000; val head = "${numberWords(m)} میلیون"; return if (r == 0L) head else "$head و ${numberWords(r)}"
    }

    private fun numbers(t: String): String {
        var s = FaDigits.toLatin(t)
        // ساعت ۷:۳۰
        s = Regex("(?<![0-9])([0-2]?[0-9]):([0-5][0-9])(?![0-9])").replace(s) { m ->
            val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].toInt()
            if (mi == 0) numberWords(h.toLong()) else if (mi == 30) "${numberWords(h.toLong())} و نیم" else "${numberWords(h.toLong())} و ${numberWords(mi.toLong())} دقیقه"
        }
        s = Regex("([0-9]+)\\s*[٪%]").replace(s) { m -> "${numberWords(m.groupValues[1].toLong())} درصد" }
        s = Regex("(?<![0-9.,٫])([0-9]{1,9})(?![0-9.,٫])").replace(s) { m -> m.groupValues[1].toLongOrNull()?.takeIf { it < 1_000_000_000 }?.let { numberWords(it) } ?: m.value }
        // باقی‌مانده‌ها (شماره تلفن، اعشار) فارسی‌نویسی می‌شوند
        return FaDigits.toFa(s)
    }

    fun prepare(display: String, dict: PronunciationDict = PronunciationDict()): String {
        var t = display
        t = t.replace(Regex("https?://\\S+|www\\.\\S+"), "لینک")
        t = t.replace(Regex("[*_#`>|]+"), " ")
        t = normalizeChars(t)
        // واژه‌نامه‌ی کاربر اول (اصلاح خود کاربر بر همه‌چیز مقدم است)
        for ((w, s) in dict.user.entries.sortedByDescending { it.key.length }) t = t.replace(Regex(B + Regex.escape(w) + E), Regex.escapeReplacement(s))
        for ((w, s) in latin) t = t.replace(Regex("(?i)(?<![A-Za-z])" + Regex.escape(w) + "(?![A-Za-z])"), s)
        for (w in tanween) t = t.replace(Regex(B + w + "(?![\\p{L}\\u200c\\u064B])"), w + "ً")
        for (h in homographs) {
            if (!Regex(B + h.word + E).containsMatchIn(t)) continue
            val spoken = h.rules.firstOrNull { (r, _) -> r.containsMatchIn(t) }?.second ?: h.default ?: continue
            if (dict.user.containsKey(h.word)) continue
            t = t.replace(Regex(B + h.word + E), spoken)
        }
        t = numbers(t)
        t = ezafe(t)
        t = t.replace(Regex("\\.{3,}"), "…").replace(Regex("\\s+"), " ").trim()
        return t
    }
}

// ───────────────────────────── حافظه‌ی ساختاری

/** نوع هر چیزی که در حافظه‌ی بلندمدت است (spec: confirmed facts / preferences / temporary / assumptions / outdated). */
enum class FactKind(val id: String, val fa: String) {
    FACT("fact", "واقعیت‌های تأییدشده (خود کاربر گفته)"),
    PREFERENCE("preference", "ترجیح‌ها و خواسته‌های همیشگی"),
    TEMPORARY("temporary", "موقت (تا تاریخ انقضا)"),
    ASSUMPTION("assumption", "حدس (تأییدنشده؛ مطمئن شو)"),
    OUTDATED("outdated", "قدیمی؛ دیگر درست نیست (فقط برای این‌که اشتباه تکرار نشود)");
    companion object { fun of(id: String?): FactKind = values().firstOrNull { it.id == id?.trim()?.lowercase() } ?: FACT }
}

/** نشانه‌های اصلاح صریح در حرف کاربر */
object CorrectionCue {
    /**
     * ۲.۳۲.۵ (بازبینی ریشه‌ای): تا ۲.۳۲.۴ «نه » به‌صورت زیررشته جست‌وجو می‌شد ⇒ «خونه »، «می‌تونه »، «دونه »، «بمونه » هم «اصلاح»
     * حساب می‌شد، و «نه»ی تنها (جواب سؤال بله/نه) هم. هر «اصلاح» بی سقف زمانی یک فراخوانی مدل استخراج حافظه می‌زد (LearnCues).
     * حالا «نه» فقط به‌صورت کلمه‌ی جدا و با دست‌کم دو کلمه‌ی دیگر؛ بقیه‌ی نشانه‌ها عبارت‌های روشن اصلاح‌اند.
     */
    private val cues = listOf("اشتباه", "غلطه", "درستش اینه", "درستش این", "دیگه نیستم", "دیگه نمی", "از این به بعد", "عوض شده", "عوضش کن", "منظورم", "نه اون", "قبلاً گفتم اشتباه")
    private val noLonger = Regex("دیگه\\s+.{0,30}?(نیستم|نیست|نمی|ندارم|نداره)|(نیستم|ندارم)\\s+دیگه")
    private val noWord = Regex("(?<![\\p{L}\\u200c])نه(?![\\p{L}\\u200c])")
    fun detect(text: String): Boolean {
        val n = " " + text.trim() + " "
        if (cues.any { n.contains(it) } || noLonger.containsMatchIn(n)) return true
        if (!noWord.containsMatchIn(n)) return false
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() && it.trim('،', ',', '.', '!') != "نه" }
        return words.size >= 2
    }
}
