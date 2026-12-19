package ir.dastyar.agent

/*
 * ۲.۳۰: گفت‌وگوی طبیعی، حافظه‌ی ساختاری، تلفظ فارسی و صدای احساسی (docs/specs/plan-2.30.md).
 * همه‌ی منطق این فایل خالص و مستقل از ارائه‌دهنده است (Gemini فقط برای آزمایش؛ OpenAI بعداً): ورودی متن، خروجی متن/تصمیم.
 * هر موتور صدا فقط یک «Renderer» دارد که [Tone] را به قابلیت واقعی خودش ترجمه می‌کند (Live: یادداشت لحن که خوانده نمی‌شود؛
 * صدای گوشی: زیر و بمی/سرعت). صدا (گوینده) هیچ‌وقت عوض نمی‌شود؛ فقط حالت گفتن.
 * تست: NaturalTalkTest.
 */

// ───────────────────────────── صدای احساسی (expressive-voice.md)

/** حالت گفتن یک جمله. liveNote = یادداشت کارگردانی برای موتورهای صوتی بومی (خوانده نمی‌شود)؛ pitch/rate برای صدای گوشی. */
enum class Tone(val id: String, val liveNote: String, val pitch: Float, val rate: Float) {
    NEUTRAL("neutral", "", 1f, 1f),
    WARM("warm", "گرم و صمیمی، با لبخند ملایم", 1.02f, 1f),
    CHEERFUL("cheerful", "شاد و با لبخند در صدا، خبر خوب", 1.05f, 1.03f),
    AMUSED("amused", "سرگرم و خندان؛ اول یک خنده‌ی کوتاه، آرام و واقعی (صدای خنده، نه گفتن کلمه‌ی خنده)، بعد جمله با لبخند", 1.05f, 1.02f),
    EXCITED("excited", "پرانرژی و هیجان‌زده، ولی نه اغراق‌آمیز", 1.07f, 1.06f),
    GENTLE("gentle", "آرام، مهربان و همدل؛ آهسته‌تر و نرم، بدون هیچ خنده", 0.97f, 0.92f),
    REASSURING("reassuring", "آرام و اطمینان‌بخش، نرم و با مکث کوتاه، بدون هیچ خنده", 0.98f, 0.93f),
    FIRM_CALM("firm_calm", "آرام، محکم و خونسرد؛ بدون تندی", 0.98f, 0.96f),
    CURIOUS("curious", "کنجکاو و پرسشی، با آهنگ بالارونده‌ی طبیعی", 1.03f, 1f),
    RELIEVED("relieved", "آسوده و سبک، با یک نفس راحت کوتاه", 1.01f, 0.98f),
    SERIOUS("serious", "جدی، متمرکز و حرفه‌ای", 0.99f, 0.98f),
    SURPRISED("surprised", "متعجب به‌طور طبیعی، با یک مکث کوتاه اول", 1.06f, 1.02f);

    companion object {
        fun of(id: String?): Tone? = values().firstOrNull { it.id == id?.trim()?.lowercase() }
        val IDS = values().map { it.id }
    }
}

/** حال کاربر از روی حرفش (کلیدواژه‌ای؛ فقط برای نگهبان لحن، نه تشخیص پزشکی). */
object UserMood {
    enum class Mood { NONE, SAD, FEAR, ANGER, PAIN, HUMOR, HAPPY, SURPRISE }
    private val sad = listOf("ناراحتم", "غمگینم", "دلم گرفته", "حالم بده", "حالم خوب نیست", "گریه", "افسرده", "فوت", "مرده", "از دست دادم", "تسلیت", "دلتنگ", "تنهام", "شکست خوردم", "اخراج")
    private val fear = listOf("می‌ترسم", "میترسم", "ترسیدم", "نگرانم", "استرس دارم", "وحشت", "اضطراب", "خطر", "دزد", "تصادف")
    private val anger = listOf("عصبانی", "عصبی‌ام", "اعصابم", "حرصم", "لعنتی", "مسخره‌ست", "مسخره است", "کفرم", "خسته شدم از")
    private val pain = listOf("درد دارم", "درد می‌کنه", "دردم", "مریضم", "بیمارستان", "زخمی", "آمبولانس", "اورژانس", "تب دارم")
    private val humor = listOf("خخخ", "هههه", "ههه", "😂", "🤣", "lol", "شوخی", "جوک", "خنده‌دار", "خنده دار", "بامزه", "دیوونه", "مسخره‌بازی", "کرم ریختن")
    private val happy = listOf("خوشحالم", "عالیه", "قبول شدم", "بردیم", "ترفیع", "تولدمه", "تولدم", "خبر خوب", "موفق شدم", "ایول", "دمت گرم")
    private val surprise = listOf("باورم نمیشه", "باورم نمی‌شه", "جدی؟", "واقعا؟", "واقعاً؟", "عجب", "وای")

    fun detect(text: String): Mood {
        val n = " " + text.lowercase().replace('ي', 'ی').replace('ك', 'ک') + " "
        fun any(l: List<String>) = l.any { n.contains(it) }
        return when {
            any(pain) -> Mood.PAIN
            any(fear) -> Mood.FEAR
            any(sad) -> Mood.SAD
            any(anger) -> Mood.ANGER
            any(humor) -> Mood.HUMOR
            any(happy) -> Mood.HAPPY
            any(surprise) -> Mood.SURPRISE
            else -> Mood.NONE
        }
    }
    fun distressed(m: Mood) = m == Mood.SAD || m == Mood.FEAR || m == Mood.PAIN || m == Mood.ANGER
}

/**
 * نگهبان لحن: لحن پیشنهادی مدل را با حال کاربر و پیوستگی گفت‌وگو جور می‌کند.
 * - هرگز خنده/شادی روی درد، ترس، غم یا خشم کاربر؛
 * - خنده کم و به‌جا (حداکثر یک بار در هر [LAUGH_GAP] جمله، وگرنه فقط لبخند)؛
 * - پیوستگی: از جدی/همدل یک‌باره به خنده نمی‌پرد مگر کاربر شوخی کرده باشد.
 */
class ToneGuard {
    companion object { const val LAUGH_GAP = 4 }
    private var turnsSinceLaugh = LAUGH_GAP
    var last: Tone = Tone.NEUTRAL
        private set

    fun decide(model: Tone?, userText: String): Tone {
        val mood = UserMood.detect(userText)
        var t = model ?: when (mood) {
            UserMood.Mood.SAD, UserMood.Mood.PAIN -> Tone.GENTLE
            UserMood.Mood.FEAR -> Tone.REASSURING
            UserMood.Mood.ANGER -> Tone.FIRM_CALM
            UserMood.Mood.HUMOR -> Tone.CHEERFUL
            UserMood.Mood.HAPPY -> Tone.CHEERFUL
            UserMood.Mood.SURPRISE -> Tone.WARM
            UserMood.Mood.NONE -> Tone.NEUTRAL
        }
        val light = setOf(Tone.AMUSED, Tone.CHEERFUL, Tone.EXCITED)
        if (UserMood.distressed(mood) && t in light) t = when (mood) {
            UserMood.Mood.FEAR -> Tone.REASSURING; UserMood.Mood.ANGER -> Tone.FIRM_CALM; else -> Tone.GENTLE
        }
        if (t == Tone.AMUSED) {
            val serious = last == Tone.SERIOUS || last == Tone.GENTLE || last == Tone.REASSURING || last == Tone.FIRM_CALM
            if (mood != UserMood.Mood.HUMOR && serious) t = Tone.WARM
            else if (turnsSinceLaugh < LAUGH_GAP) t = Tone.CHEERFUL
        }
        turnsSinceLaugh = if (t == Tone.AMUSED) 0 else turnsSinceLaugh + 1
        last = t
        return t
    }

    fun reset() { turnsSinceLaugh = LAUGH_GAP; last = Tone.NEUTRAL }
}

/** ترجمه‌ی لحن به قابلیت واقعی هر موتور. صدا (گوینده) هرگز عوض نمی‌شود. */
interface ToneRenderer { fun render(text: String, tone: Tone): String }

object Expressive {
    const val NOTE_OPEN = "⟦"
    const val NOTE_CLOSE = "⟧"

    /** Gemini Live / هر مدل صوتی بومی: یادداشت لحن اول متن (دستورالعمل سیستم می‌گوید هرگز خوانده نشود). */
    val LIVE = object : ToneRenderer {
        override fun render(text: String, tone: Tone): String = if (tone == Tone.NEUTRAL || text.isBlank()) text else "$NOTE_OPEN${tone.liveNote}$NOTE_CLOSE $text"
    }

    /** صدای گوشی: فقط متن (خنده یا یادداشت خوانده نمی‌شود؛ زیر و بمی/سرعت جدا از [Tone.pitch]/[Tone.rate]). */
    val PLAIN = object : ToneRenderer { override fun render(text: String, tone: Tone): String = stripNote(text) }

    /** قاعده‌ی دستورالعمل سیستم موتور Live (یک بار در setup؛ همان صدا برای همه‌ی جمله‌ها). */
    const val LIVE_RULE = "اگر اول متن یادداشتی داخل ⟦ ⟧ آمد، آن را هرگز بلند نخوان؛ فقط حالت گفتنِ همان متن را طبق آن تنظیم کن، با همین صدای همیشگی خودت " +
        "(صدایت را عوض نکن و ادای کس دیگری را درنیاور). اگر یادداشت خنده خواست، یک خنده‌ی کوتاه، آرام و واقعی با صدا بکن، نه گفتن کلمه‌ی «خنده» یا «هه». " +
        "احساس را طبیعی و بی‌اغراق نشان بده."

    fun stripNote(text: String): String = text.replace(Regex("⟦[^⟧]*⟧\\s*"), "").trim()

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
- لحن جواب را در فیلد tone بگذار (neutral، warm، cheerful، amused، excited، gentle، reassuring، firm_calm، curious، relieved، serious، surprised).
  amused فقط وقتی چیزی واقعاً خنده‌دار است یا کاربر شوخی کرده؛ کم و به‌جا. هرگز «هاها»، «ههه»، «(خنده)» یا شکلک در متن ننویس؛ خنده را موتور صدا با tone=amused واقعاً می‌سازد.
- حافظه: فقط از چیزی که در بلوک حافظه یا گفت‌وگو هست بگو؛ هرگز چیزی را که آن‌جا نیست «یادم هست» نگو. «همون پروژه قبلی»، «مثل دفعه قبل»، «اون چیزی که گفتیم» را از تاریخچه و یادداشت حافظه پیدا کن؛ اگر نبود فقط یک سؤال کوتاه بپرس.
- وقتی کاربر اطلاعات قبلی‌اش را اصلاح کرد («نه، اسمش سمانه‌ست نه سمیه»، «دیگه گیاه‌خوار نیستم») همان نوبت remember با replaces (جمله‌ی قدیمی) بزن. ترجیح‌ها kind=preference، چیزهای موقت kind=temporary (با days)، حدس خودت kind=assumption.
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
        Homograph("پر", listOf(Regex("پرنده|بال|کشید|پر و بال") to "پَر"), null),
        Homograph("سم", listOf(Regex("اسب|گاو") to "سُم"), "سَم"),
        Homograph("بعد", listOf(Regex("بعد\\s+(سوم|چهارم|فضایی|زمان|مکان)") to "بُعد"), "بَعد"),
        Homograph("ملک", listOf(Regex("فرشته|آسمان") to "مَلَک", Regex("پادشاه|شاه|سلطان") to "مَلِک", Regex("خانه|زمین|املاک|خرید|فروش") to "مِلک"), null),
        Homograph("مهر", listOf(Regex("ماه|اول|آبان|شهریور|[0-9۰-۹]") to "مِهر"), null),
        Homograph("ولورا", emptyList(), "وِلورا"),
    )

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
    private val cues = listOf("نه،", "نه ", "اشتباه", "غلطه", "درستش", "دیگه نه", "دیگه نیستم", "دیگه نمی", "از این به بعد", "عوض شده", "عوضش کن", "منظورم", "نه اون", "قبلاً گفتم اشتباه")
    private val noLonger = Regex("دیگه\\s+.{0,30}?(نیستم|نیست|نمی|ندارم|نداره)|(نیستم|ندارم)\\s+دیگه")
    fun detect(text: String): Boolean { val n = " " + text.trim() + " "; return cues.any { n.contains(it) } || noLonger.containsMatchIn(n) }
}
