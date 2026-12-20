package ir.dastyar.agent

import org.json.JSONObject

/**
 * ۲.۳۲.۴: «مثل خودم حرف بزن» — سبک حرف زدن صاحب گوشی از نوبت‌های خودش (منطق خالص، بی‌وابستگی به ارائه‌دهنده، تست Device2324Test).
 *
 * نمایه‌ی فشرده: چند نوبت دیده شده، میانگین نمایی محاوره‌ای/رسمی، طول جمله، سهم کلمه‌های انگلیسی، ادب («لطفاً/مرسی»)،
 * کلمه‌های خودمانی‌ای که خودش به کار می‌برد و این‌که ولورا را چطور صدا می‌زند («سارا جون»، «عزیزم»). فقط از نوبت‌های تمیزِ صاحب
 * گوشی به‌روز می‌شود ([mayLearn]): نه مهمان، نه صدای آلوده (روی آهنگ/وسط حرف ولورا)، نه نوبت نامطمئن با قفل صدا. در حافظه‌ی
 * رمزگذاری‌شده‌ی ولورا (همان EncryptedSharedPreferences حافظه) ذخیره، در «تنظیمات ← حافظه ولورا» دیده و با پاک کردن حافظه پاک
 * می‌شود. با «گفت‌وگوی طبیعی» خاموش به مدل داده نمی‌شود (لحن خنثی).
 */
class StyleProfile(
    var turns: Int = 0,
    /** ۰ تا ۱ */
    var colloquial: Double = 0.5,
    var words: Double = 0.0,
    var english: Double = 0.0,
    var polite: Double = 0.0,
    val slang: LinkedHashMap<String, Int> = LinkedHashMap(),
    val address: LinkedHashMap<String, Int> = LinkedHashMap(),
) {
    fun observe(text: String, alpha: Double = 0.2) {
        val f = StyleMirror.features(text) ?: return
        val a = if (turns == 0) 1.0 else alpha
        colloquial = colloquial * (1 - a) + f.colloquial * a
        words = words * (1 - a) + f.words * a
        english = english * (1 - a) + f.english * a
        polite = polite * (1 - a) + (if (f.polite) 1.0 else 0.0) * a
        for (s in f.slang) slang[s] = (slang[s] ?: 0) + 1
        for (s in f.address) address[s] = (address[s] ?: 0) + 1
        trim(slang); trim(address)
        turns++
    }

    private fun trim(m: LinkedHashMap<String, Int>) {
        if (m.size <= StyleMirror.MAX_TERMS) return
        m.entries.sortedBy { it.value }.take(m.size - StyleMirror.MAX_TERMS).forEach { m.remove(it.key) }
    }

    val ready get() = turns >= StyleMirror.MIN_TURNS
    val formal get() = ready && colloquial < 0.35

    /** یک خط برای دستورالعمل مدل (خالی تا وقتی نوبت کافی دیده نشده) */
    fun promptLine(): String {
        if (!ready) return ""
        val parts = ArrayList<String>()
        parts.add(when { colloquial >= 0.65 -> "خودمانی و محاوره‌ای"; colloquial < 0.35 -> "رسمی و مؤدبانه"; else -> "نیمه‌محاوره‌ای" })
        parts.add(if (words <= 6) "جمله‌های کوتاه" else if (words >= 14) "جمله‌های بلندتر" else "جمله‌های متوسط")
        if (english >= 0.08) parts.add("گاهی کلمه‌ی انگلیسی")
        if (polite >= 0.4) parts.add("مؤدب («لطفاً/مرسی»)")
        val sl = slang.entries.filter { it.value >= 2 }.sortedByDescending { it.value }.take(4).map { it.key }
        val ad = address.entries.filter { it.value >= 2 }.maxByOrNull { it.value }?.key
        return "سبک حرف زدن کاربر (از حرف‌های خودش): " + parts.joinToString("، ") +
            (if (sl.isNotEmpty()) "؛ کلمه‌های خودش: " + sl.joinToString("، ") { "«$it»" } else "") +
            (if (ad != null) "؛ تو را این‌طور صدا می‌زند: «$ad»" else "") +
            ". با همین سبک و اندازه جواب بده (طبیعی، بی‌اغراق و بی‌تقلید مسخره)."
    }

    fun toJson(): String = JSONObject().put("n", turns).put("c", colloquial).put("w", words).put("e", english).put("p", polite)
        .put("s", JSONObject(slang as Map<*, *>)).put("a", JSONObject(address as Map<*, *>)).toString()

    companion object {
        fun fromJson(s: String?): StyleProfile {
            if (s.isNullOrBlank()) return StyleProfile()
            return try {
                val o = JSONObject(s)
                val p = StyleProfile(o.optInt("n"), o.optDouble("c", 0.5), o.optDouble("w", 0.0), o.optDouble("e", 0.0), o.optDouble("p", 0.0))
                o.optJSONObject("s")?.let { j -> j.keys().forEach { k -> p.slang[k] = j.optInt(k) } }
                o.optJSONObject("a")?.let { j -> j.keys().forEach { k -> p.address[k] = j.optInt(k) } }
                p
            } catch (_: Exception) { StyleProfile() }
        }
    }
}

object StyleMirror {
    const val MIN_TURNS = 4
    const val MAX_TERMS = 12

    data class Features(val colloquial: Double, val words: Int, val english: Double, val polite: Boolean, val slang: List<String>, val address: List<String>)

    private val colloquialCues = listOf("میخوام", "می‌خوام", "میشه", "می‌شه", "بذار", "بزار", "اینو", "اونو", "چیه", "کجاست", "نمیدونم", "نمی‌دونم",
        "آره", "اره", "باشه", "خب", "یه ", "واسه", "واسم", "برام", "بهم", "میکنی", "می‌کنی", "کن دیگه", "دیگه", "چطوری", "مرسی", "بگو", "میاد", "نمیاد", "هست؟")
    private val formalCues = listOf("می‌خواهم", "میخواهم", "لطفاً", "لطفا", "بفرمایید", "خواهشمندم", "هستید", "نمایید", "بنمایید", "آیا", "می‌باشد",
        "میباشد", "بنده", "جنابعالی", "سرکار", "متشکرم", "سپاسگزارم", "ممنونم از شما", "را ")
    val SLANG = listOf("داداش", "حله", "اوکی", "ایول", "دمت گرم", "فدات", "باحال", "خفن", "چاکرم", "نوکرتم", "آبجی", "رفیق", "جیگر", "عشقم", "قربونت", "مخلصیم")
    private val addressTerms = listOf("جون", "جان", "عزیزم", "خانم", "خانوم", "عزیز", "گلم")
    private val politeCues = listOf("لطفاً", "لطفا", "مرسی", "ممنون", "متشکرم", "سپاس", "قربونت", "خواهش")

    private fun isL(ch: Char) = ch.isLetter() || ch == '\u200c'
    /** [cue] به‌صورت کلمه/عبارت کامل در [t] هست؟ (پیش و پس از آن حرف یا نیم‌فاصله نیست) */
    fun hasWord(t: String, cue: String): Boolean {
        val c = cue.trim()
        if (c.isEmpty()) return false
        var i = t.indexOf(c)
        while (i >= 0) {
            val before = t.getOrNull(i - 1); val after = t.getOrNull(i + c.length)
            if ((before == null || !isL(before)) && (after == null || !isL(after))) return true
            i = t.indexOf(c, i + 1)
        }
        return false
    }

    /** ویژگی‌های یک جمله‌ی کاربر؛ null برای جمله‌ی خیلی کوتاه («آره»، «نه») که چیزی درباره‌ی سبک نمی‌گوید */
    fun features(text: String, wakeName: String = WakeName.phrase): Features? {
        val t = " " + text.trim().replace(Regex("\\s+"), " ") + " "
        val ws = t.trim().split(' ').filter { it.isNotBlank() }
        if (ws.size < 2) return null
        // ۲.۳۲.۵ (بازبینی ریشه‌ای): کلمه‌ی کامل، نه زیررشته — «را » در «سارا »/«چرا »/«برا » رسمی شمرده می‌شد و «اره» در «دوباره»
        val c = colloquialCues.count { hasWord(t, it) }
        val f = formalCues.count { hasWord(t, it) }
        val coll = if (c + f == 0) 0.5 else c.toDouble() / (c + f)
        val latin = ws.count { w -> w.any { it in 'A'..'Z' || it in 'a'..'z' } && !w.equals(wakeName, true) }
        val slang = SLANG.filter { t.contains(" $it") || t.contains("$it ") }
        val names = WakeMatcher.aliases(wakeName.ifBlank { WakeMatcher.DEFAULT_PHRASE })
        val addr = ArrayList<String>()
        for (n in names) for (a in addressTerms) if (t.contains(" $n $a ") || t.contains(" $a $n ")) addr.add("$n $a")
        for (a in listOf("عزیزم", "گلم")) if (t.contains(" $a ")) addr.add(a)
        return Features(coll, ws.size, latin.toDouble() / ws.size, politeCues.any { t.contains(it) }, slang, addr.distinct())
    }

    /**
     * فقط نوبت تمیزِ صاحب گوشی سبک (و حافظه‌ی خودکار) را تغییر می‌دهد: تایپ خود کاربر، یا صدای «تأییدشده»، یا قفل صدا خاموش
     * (OFF: تشخیص گوینده‌ای نیست، گوشی مال خود کاربر فرض می‌شود). هرگز مهمان، صدای آلوده، نامطمئن/رد، یا پخش دوباره.
     */
    fun mayLearn(guest: Boolean, typed: Boolean, verdict: SpeakerVerify.Verdict, contaminated: Boolean, replay: Boolean = false): Boolean {
        if (guest || replay) return false
        if (typed) return true
        if (contaminated) return false
        return verdict == SpeakerVerify.Verdict.VERIFIED || verdict == SpeakerVerify.Verdict.OFF
    }
}

/**
 * ۲.۳۲.۴: یادگیری تدریجی — کدام حرف کاربر ارزش استخراج حافظه دارد (منطق خالص). تا ۲.۳۲.۳ فقط «یادت باشه…» و اصلاح صریح؛
 * حالا حرف درباره‌ی خودش/آدم‌هایش/ترجیح‌هایش و کلمه‌های تازه‌ای که تعریف می‌کند هم، با سقف یک استخراج در [SELF_GAP_MS]
 * (هر استخراج یک فراخوانی سبک مدل است). نتیجه در همان حافظه‌ی ساختاری (UserFacts/FactKind، با حذف تکراری و تازه‌ترین).
 */
object LearnCues {
    enum class Kind { NONE, EXPLICIT, CORRECTION, SELF, VOCAB }
    const val SELF_GAP_MS = 3 * 60_000L

    private val self = Regex("(?:^|\\s)(?:اسمم|اسم من|مامانم|مادرم|بابام|پدرم|خواهرم|برادرم|داداشم|آبجیم|همسرم|زنم|شوهرم|بچه‌م|بچم|پسرم|دخترم|" +
        "دوستم|رفیقم|کارم|شغلم|محل کارم|خونه‌م|خونم|تولدم|حساسیت دارم|آلرژی دارم|رژیم|گیاه‌خوار|گیاهخوار)(?:\\s|$|[،.!؟?])" +
        "|(?:دوست دارم|دوست ندارم|بدم میاد|بدم می‌آد|عاشق\\s|خوشم میاد|خوشم نمیاد|همیشه\\s|معمولاً|معمولا|هر روز\\s)")
    private val vocab = Regex("(?:منظورم از|وقتی میگم|وقتی می‌گم|بهش میگم|بهش می‌گم|بهش میگیم|بهش می‌گیم|اسمش رو گذاشتم|اسمشو گذاشتم|یعنی همون)")

    fun kind(text: String, natural: Boolean): Kind {
        if (FactCues.shouldExtract(text)) return Kind.EXPLICIT
        if (!natural) return Kind.NONE
        // تعریف کلمه («وقتی میگم … منظورم …») پیش از اصلاح («نه، منظورم این بود…»)
        if (text.trim().length >= 8 && vocab.containsMatchIn(text)) return Kind.VOCAB
        if (CorrectionCue.detect(text)) return Kind.CORRECTION
        if (text.trim().length < 8) return Kind.NONE
        if (self.containsMatchIn(" $text ")) return Kind.SELF
        return Kind.NONE
    }

    /** صریح و اصلاح همیشه؛ بقیه حداکثر یک بار در [SELF_GAP_MS] */
    fun allow(k: Kind, lastAt: Long, now: Long): Boolean = when (k) {
        Kind.NONE -> false
        Kind.EXPLICIT, Kind.CORRECTION -> true
        else -> lastAt <= 0L || now - lastAt >= SELF_GAP_MS
    }

    /** بخش افزوده‌ی پرامپت استخراج برای کلمه‌ها و اسم‌های تازه */
    const val VOCAB_RULE = " Also keep the user's own new words, nicknames and phrases with their meaning, as one sentence like «کاربر به … می‌گوید …» (kind=preference)."
}
