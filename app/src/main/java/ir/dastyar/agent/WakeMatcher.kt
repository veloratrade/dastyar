package ir.dastyar.agent

/**
 * تطبیق دقیق کلمه‌ی بیدارباش (منطق خالص، با تست واحد).
 *
 * هدف: جلوگیری از بیدار شدن با تکه‌ای از دو کلمه‌ی کنار هم یا کلمه‌های هم‌آوا («لورا»، «فلورا»، «ولی راستش…»).
 * تطبیق تقریبی و زیررشته‌ای عمداً استفاده نمی‌شود.
 *
 *  - مرحله‌ی ۱ (آفلاین، Vosk): فقط «نتیجه‌ی نهایی» هر جمله و چند حدس برتر آن (n-best) بررسی می‌شود. کلمه‌ها کامل‌اند:
 *    فقط وقتی بیدار می‌شود که یک یا چند «کلمه‌ی کامل» پشت سر هم دقیقاً برابر کلمه‌ی بیدارباش شوند
 *    (بعد از یکسان‌سازی اعراب، نیم‌فاصله، ی/ي، ک/ك). هیچ تطبیق تقریبی یا زیررشته‌ای در کار نیست.
 *    «ولورا» در واژگان مدل کوچک فارسی Vosk نیست، پس مدل آن را به شکل چند کلمه می‌نویسد («ولو را»، «و لورا»، «ول و را»)؛
 *    این شکل‌ها با چسباندنِ کلمه‌های کامل دوباره «ولورا» می‌شوند. چند املای هم‌آوای دیگرِ همین اسم هم جداگانه پذیرفته می‌شود.
 *  - مرحله‌ی ۲ (آنلاین، اختیاری و پیش‌فرض روشن): متن دقیق همان صدا (رونویسی Gemini) باید خودِ کلمه را به‌صورت یک کلمه‌ی کامل
 *    داشته باشد؛ وگرنه گفت‌وگو بی‌صدا بسته می‌شود. این مرحله هم‌آواهایی مثل «و لورا هم اومد» را که مرحله‌ی ۱ از هم جدا نمی‌کند رد می‌کند.
 */
object WakeMatcher {
    const val DEFAULT_PHRASE = "ولورا"
    const val DEFAULT_LATIN = "velora"
    /** پیش‌فرض قدیمی؛ کسی که هنوز همین را دارد به پیش‌فرض تازه منتقل می‌شود. */
    const val OLD_DEFAULT_PHRASE = "سلام دستیار"

    /** یکسان‌سازی یک کلمه: حروف کوچک، ی/ي، ک/ك، ه/ة، الف‌ها، حذف اعراب، کشیده و نیم‌فاصله. */
    fun normWord(s: String): String = s.lowercase()
        .replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').replace('ة', 'ه').replace('ۀ', 'ه')
        .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا')
        .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640\\u200c\\u200d\\u200e\\u200f]"), "")

    /** کلمه‌های کامل متن (علامت‌ها جداکننده‌اند). */
    fun tokens(text: String): List<String> = normWord(text)
        .replace(Regex("[\\p{Punct}،؛؟«»…–—\"'’`]"), " ")
        .split(Regex("\\s+")).filter { it.isNotBlank() }

    private fun skeleton(phrase: String) = tokens(phrase).joinToString("")

    fun isDefaultPhrase(phrase: String) = isDefault(phrase)

    private fun isDefault(phrase: String) = skeleton(phrase).let { it == DEFAULT_PHRASE || it == DEFAULT_LATIN }

    /**
     * املاهای دیگری که مدل Vosk فارسی برای همین صدای «وِلورا» می‌نویسد (بعد از چسباندن کلمه‌های کامل).
     * فقط شکل‌هایی که در گفت‌وگوی عادی فارسی کلمه‌ی واقعی نیستند؛ «لورا»، «فلورا» یا «ولی او را» عمداً نیستند.
     */
    private val VELORA_SPELLINGS = setOf("ولورا", "ولوورا", "ولیورا", "ولاورا", "ولوارا")

    /** شکل‌هایی که در مرحله‌ی ۱ (Vosk) پذیرفته می‌شوند. */
    fun spotTargets(phrase: String): Set<String> {
        val s = skeleton(phrase)
        if (s.isEmpty()) return emptySet()
        return if (isDefault(phrase)) VELORA_SPELLINGS + DEFAULT_LATIN else setOf(s)
    }

    /** آیا یک رشته کلمه‌ی کامل پشت سر هم دقیقاً یکی از targets می‌شود؟ (مرز کلمه همیشه رعایت می‌شود) */
    fun containsJoined(text: String, targets: Set<String>): Boolean {
        if (targets.isEmpty()) return false
        val t = tokens(text)
        val maxLen = targets.maxOf { it.length }
        for (i in t.indices) {
            val sb = StringBuilder()
            for (j in i until minOf(t.size, i + 4)) {
                sb.append(t[j])
                if (sb.length > maxLen + 2) break
                if (isTarget(sb.toString(), targets)) return true
            }
        }
        return false
    }

    /**
     * مرحله‌ی ۱: حدس‌های Vosk برای یک جمله‌ی کامل (به ترتیب، با امتیاز). حساسیت ۰ تا ۱۰۰ فقط تعیین می‌کند
     * چند حدس برتر و تا چه فاصله‌ای از بهترین حدس بررسی شوند؛ تطبیق خودش همیشه دقیق است.
     */
    fun spot(alternatives: List<Pair<String, Double>>, phrase: String, sensitivity: Int): Boolean {
        if (alternatives.isEmpty()) return false
        val targets = spotTargets(phrase)
        val s = sensitivity.coerceIn(0, 100)
        val k = 2 + s / 20                     // ۰ → ۲ حدس، ۶۰ → ۵، ۱۰۰ → ۷
        val margin = 1.0 + s / 60.0            // فاصله‌ی امتیاز از بهترین حدس
        val top = alternatives.first().second
        return alternatives.take(k).any { (text, score) -> score >= top - margin && containsJoined(text, targets) }
    }

    /** 2.32.43 §141: which guess (0-based) [spot] accepted, -1 when none — same k / margin / match as [spot] */
    fun spotIndex(alternatives: List<Pair<String, Double>>, phrase: String, sensitivity: Int): Int {
        if (alternatives.isEmpty()) return -1
        val targets = spotTargets(phrase)
        val s = sensitivity.coerceIn(0, 100)
        val k = 2 + s / 20
        val margin = 1.0 + s / 60.0
        val top = alternatives.first().second
        return alternatives.take(k).indexOfFirst { (text, score) -> score >= top - margin && containsJoined(text, targets) }
    }

    /** 2.32.43 §141: token span [first, last] of the first name match in [text] (the join rule of [containsJoined]), null if none */
    fun nameSpan(text: String, phrase: String): Pair<Int, Int>? {
        val targets = spotTargets(phrase)
        if (targets.isEmpty()) return null
        val t = tokens(text)
        val maxLen = targets.maxOf { it.length }
        for (i in t.indices) {
            val sb = StringBuilder()
            for (j in i until minOf(t.size, i + 4)) {
                sb.append(t[j])
                if (sb.length > maxLen + 2) break
                if (isTarget(sb.toString(), targets)) return i to j
            }
        }
        return null
    }

    /** 2.32.43 §141: the matched tokens of [nameSpan] */
    fun nameTokens(text: String, phrase: String): List<String> = nameSpan(text, phrase)?.let { (a, b) -> tokens(text).subList(a, b + 1) } ?: emptyList()

    /** کلید آوایی: حروف هم‌صدای فارسی یکی (ص/ث→س، ذ/ض/ظ→ز، ط→ت، ح→ه، ع→ا، ق→غ)، حرف تکراری یکی */
    fun phonetic(w: String): String {
        val m = normWord(w).map { c -> when (c) { 'ص', 'ث' -> 'س'; 'ذ', 'ض', 'ظ' -> 'ز'; 'ط' -> 'ت'; 'ح' -> 'ه'; 'ع' -> 'ا'; 'ق' -> 'غ'; else -> c } }
        val sb = StringBuilder()
        for (c in m) if (sb.isEmpty() || sb[sb.length - 1] != c) sb.append(c)
        return sb.toString()
    }

    /**
     * ۲.۲۵.۳: کلمه(های) چسبیده‌ی [joined] همان اسم است؟ دقیق، ولی در فضای آوایی ([phonetic]): «صارا»/«ثارا» = «سارا»،
     * «طاها» = «تاها». هنوز کلمه‌ی کامل است، نه تقریبی: «کیان» برای «کیانا» یا «ساراها» برای «سارا» رد می‌ماند.
     * لاگ ۲.۲۵.۲: ده‌ها «name not in 7 guesses» برای «سارا» (اسم دلخواه فقط یک املا داشت).
     */
    fun isTarget(joined: String, targets: Set<String>): Boolean =
        joined in targets || phonetic(joined).let { p -> p.isNotEmpty() && targets.any { phonetic(it) == p } }

    /**
     * ۲.۳۲.۶: اسم دلخواه با واکه‌ی آخر دیگر در مرحله‌ی ۱ («ساره»، «ساری» برای «سارا»؛ «صارا» از قبل با [phonetic] پذیرفته بود).
     * تا ۲.۳۲.۵ کلید اسم ([nameKey]) فقط در مرحله‌ی ۲ بود و مرحله‌ی ۱ این املاها را «name not in 7 guesses» رد می‌کرد. فقط برای اسم
     * دلخواه (پیش‌فرض «ولورا» سخت‌گیر می‌ماند)، فقط یک کلمه یا دو کلمه‌ی چسبیده، و چنین بیدارباشی هرگز «مطمئن» نیست (رونویسی ابری اسم را
     * تأیید می‌کند: [strongHit] همچنان فقط با [containsJoined]).
     */
    fun nameKeyMatch(joined: String, phrase: String): Boolean {
        if (isDefault(phrase)) return false
        val sk = skeleton(phrase)
        if (sk.length < 3 || joined.length < 3) return false
        if (joined.all { it in 'a'..'z' }) return false
        return nameKey(joined) == nameKey(sk)
    }

    /** نام (دقیق، آوایی یا با کلید اسم) */
    fun isNameish(joined: String, targets: Set<String>, phrase: String): Boolean = isTarget(joined, targets) || nameKeyMatch(joined, phrase)

    /** ۲.۳۲.۶: مرحله‌ی ۱ با کلید اسم (همان حدس‌ها و حاشیه‌ی [spot])؛ فقط وقتی [spot] نیافت و رونویسی ابری اسم را تأیید می‌کند */
    fun spotFuzzy(alternatives: List<Pair<String, Double>>, phrase: String, sensitivity: Int): Boolean {
        if (alternatives.isEmpty() || isDefault(phrase)) return false
        val s = sensitivity.coerceIn(0, 100)
        val k = 2 + s / 20
        val margin = 1.0 + s / 60.0
        val top = alternatives.first().second
        return alternatives.take(k).any { (text, score) -> score >= top - margin && tokens(text).let { t ->
            t.indices.any { i -> (i until minOf(t.size, i + 2)).any { j -> nameKeyMatch(t.subList(i, j + 1).joinToString(""), phrase) } }
        } }
    }

    /**
     * ۲.۳۲.۱۰ §12 — روی آهنگ خود ولورا ته‌مانده‌ی پژواک اولِ اسم را می‌پوشاند (شبیه‌سازی: «لورا»، «بلورا»، «ولی را»، «ولی او را» به‌جای
     * «ولورا»؛ بقیه‌ی جمله درست). فقط وقتی پخش‌کننده‌ی خود ولورا با AEC زنده پخش می‌کند و مرحله‌ی ۲ (رونویسی ابری اسم) روشن است:
     * یک تا سه کلمه‌ی چسبیده با طول ±۲، فاصله‌ی ویرایش ≤ ۲ از اسم و همان دو حرف آخر اسم ⇒ «بیدارباش ضعیف»؛ آهنگ مکث می‌شود و مرحله‌ی ۲
     * تصمیم می‌گیرد (هرگز «مطمئن» نیست). اسم کوتاه‌تر از ۴ حرف هرگز.
     */
    fun playbackVariant(joined: String, phrase: String): Boolean {
        val name = skeleton(phrase)
        if (name.length < 4 || joined == name || joined.isEmpty()) return false
        if (kotlin.math.abs(joined.length - name.length) > 2) return false
        if (joined.takeLast(2) != name.takeLast(2)) return false
        return levenshtein(joined, name) <= 2
    }

    fun spotPlayback(alternatives: List<Pair<String, Double>>, phrase: String, sensitivity: Int): Boolean {
        if (alternatives.isEmpty()) return false
        val s = sensitivity.coerceIn(0, 100)
        val k = 2 + s / 20
        val margin = 1.0 + s / 60.0
        val top = alternatives.first().second
        return alternatives.take(k).any { (text, score) -> score >= top - margin && tokens(text).let { t ->
            t.indices.any { i -> (i until minOf(t.size, i + 3)).any { j -> playbackVariant(t.subList(i, j + 1).joinToString(""), phrase) } }
        } }
    }

    /** ۲.۲۵.۳: کمترین فاصله‌ی کلمه‌های حدس‌ها تا اسم (فقط عدد، برای «عیب‌یابی صدا»؛ متن ثبت نمی‌شود) */
    fun closestDistance(alternatives: List<Pair<String, Double>>, phrase: String): Int? {
        val pt = phonetic(skeleton(phrase))
        if (pt.isEmpty()) return null
        var best: Int? = null
        for ((text, _) in alternatives) {
            val t = tokens(text)
            for (i in t.indices) for (j in i until minOf(t.size, i + 2)) {
                val d = levenshtein(phonetic(t.subList(i, j + 1).joinToString("")), pt)
                if (best == null || d < best) best = d
            }
        }
        return best
    }

    private fun levenshtein(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) { val tmp = d[j]; d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1); prev = tmp }
        }
        return d[b.length]
    }

    /** برای «عیب‌یابی صدا»: اسم در چندمین حدس Vosk بود و فاصله‌ی امتیازش از بهترین حدس (بدون خود متن) */
    fun describeScore(alternatives: List<Pair<String, Double>>, phrase: String): String {
        if (alternatives.isEmpty()) return "no result"
        val targets = spotTargets(phrase)
        val top = alternatives.first().second
        val i = alternatives.indexOfFirst { containsJoined(it.first, targets) }
        return if (i < 0) "name not in ${alternatives.size} guesses (top score ${"%.2f".format(top)}${closestDistance(alternatives, phrase)?.let { ", closest word distance $it" } ?: ""})"
        else "name in guess #${i + 1}/${alternatives.size}, score gap ${"%.2f".format(top - alternatives[i].second)}"
    }

    /**
     * مرحله‌ی ۲: متن دقیق (رونویسی آنلاین) باید خود کلمه را داشته باشد، به‌صورت کلمه(های) کامل و پشت سر هم.
     * «و لورا»، «فلورا»، «ولوراها» یا «لورا» قبول نیست. برای پیش‌فرض، «Velora» لاتین هم قبول است.
     */
    fun verifyTranscript(text: String, phrase: String): Boolean = verifyReason(text, phrase) == null

    /**
     * ۲.۲۵: پسوندهای خطابی که رونویسی گاهی به اسم می‌چسباند («ولوراجان»، «ولورای عزیز» → «ولورای»).
     * فقط برای خود اسم پیش‌فرض و املاهای غیرواژه‌ی آن ([VELORA_SPELLINGS])؛ «لورا»/«فلورا» همچنان رد می‌شوند.
     */
    private val ADDRESS_SUFFIXES = listOf("جان", "جون", "ی", "یی", "ه", "خانم", "خانوم")

    /**
     * دلیل رد شدن مرحله‌ی ۲ (null یعنی قبول). برای لاگ «عیب‌یابی صدا»: empty / split (اسم چندتکه نوشته شده، مثل «و لورا») /
     * similar (کلمه‌ی هم‌آوا مثل «لورا»، «فلورا») / absent.
     * ۲.۲۵: املاهای غیرواژه‌ی Vosk («ولوورا»، «ولیورا»…) و اسم با پسوند خطابی هم وقتی یک کلمه‌ی کامل‌اند پذیرفته می‌شوند
     * (دستورِ همان نفس اغلب «ولوراجان آهنگ بذار» یا «ولیورا …» رونویسی می‌شد و بی‌صدا رد می‌شد).
     */
    fun verifyReason(text: String, phrase: String): String? {
        val t = tokens(text)
        if (t.isEmpty()) return "empty transcript"
        val accepted = mutableListOf(tokens(phrase))
        if (isDefault(phrase)) { accepted.add(listOf(DEFAULT_PHRASE)); accepted.add(listOf(DEFAULT_LATIN)) }
        val exact = accepted.filter { it.isNotEmpty() }.any { p ->
            (0..t.size - p.size).any { i -> p.indices.all { j -> t[i + j] == p[j] } }
        }
        if (exact) return null
        val single = spotTargets(phrase)
        if (single.isNotEmpty() && t.any { w -> w in single || single.any { n -> w.startsWith(n) && w.removePrefix(n) in ADDRESS_SUFFIXES } }) return null
        // ۲.۳۲.۱: اسم دلخواه («سارا») با املای دیگر: «ساره»، «صارا»، «Sara»/«Sarah»، دو تکه («سا را») — رونویسی Gemini اسم را
        // گاهی این‌طور می‌نویسد و تا ۲.۳۲.۰ بیدار شدن درست بی‌صدا بسته می‌شد (لاگ ۱۳:۳۰:۲۳ «name absent from transcript»).
        // پیش‌فرض «ولورا» عمداً سخت‌گیر می‌ماند («لورا»/«فلورا»/«Valora» رد).
        if (!isDefault(phrase) && fuzzyName(t, phrase)) return null
        if (containsJoined(text, single)) return "split (name written as several words)"
        val similar = setOf("لورا", "فلورا", "ولو", "ولی", "لاورا", "laura", "flora")
        if (t.any { it in similar }) return "similar word (${t.first { it in similar }}) instead of the name"
        return "name absent from transcript"
    }

    /** ۲.۳۲.۱: کلید اسم: آوایی ([phonetic]) + واکه‌ی آخر یکسان (ه/ی/ا/ئ آخر کلمه → ا): «ساره»=«سارا»=«صارا» */
    fun nameKey(w: String): String {
        val p = phonetic(w)
        if (p.length < 2) return p
        val last = p.last()
        return if (last == 'ه' || last == 'ی' || last == 'ئ' || last == 'ا') p.dropLast(1) + "ا" else p
    }

    /** نویسه‌نگاری لاتین تقریبی اسم فارسی (فقط واکه‌های بلند نوشته می‌شوند): «سارا» → sara، «کیانا» → kiana، «مریم» → mrim */
    fun latinOf(persian: String): String {
        val w = normWord(persian).filter { !it.isWhitespace() }
        val sb = StringBuilder()
        for ((i, c) in w.withIndex()) {
            val first = i == 0; val last = i == w.length - 1
            sb.append(when (c) {
                'ا' -> if (first) "a" else "a"
                'ب' -> "b"; 'پ' -> "p"; 'ت', 'ط' -> "t"; 'ث', 'س', 'ص' -> "s"; 'ج' -> "j"; 'چ' -> "ch"; 'ح' -> "h"
                'خ' -> "kh"; 'د' -> "d"; 'ذ', 'ز', 'ض', 'ظ' -> "z"; 'ر' -> "r"; 'ژ' -> "zh"; 'ش' -> "sh"; 'ع' -> ""
                'غ', 'ق' -> "gh"; 'ف' -> "f"; 'ک' -> "k"; 'گ' -> "g"; 'ل' -> "l"; 'م' -> "m"; 'ن' -> "n"
                'و' -> if (first) "v" else "o"
                'ی' -> if (first) "y" else "i"
                'ه' -> if (last) "a" else "h"
                else -> if (c in 'a'..'z') c.toString() else ""
            })
        }
        return latinNorm(sb.toString())
    }

    /** یکسان‌سازی املای لاتین: w→v، ee/y→i، oo/ou/u→o، حرف تکراری یکی، h آخر بعد از واکه حذف، واکه‌ی آخر e→a */
    fun latinNorm(s: String): String {
        var t = s.lowercase().filter { it in 'a'..'z' }
        t = t.replace("ee", "i").replace("oo", "o").replace("ou", "o").replace('u', 'o').replace('w', 'v').replace('y', 'i').replace("q", "gh")
        val sb = StringBuilder()
        for (c in t) if (sb.isEmpty() || sb[sb.length - 1] != c) sb.append(c)
        var r = sb.toString()
        if (r.length > 2 && r.endsWith("h") && r[r.length - 2] in "aeio") r = r.dropLast(1)
        if (r.length > 1 && r.last() == 'e') r = r.dropLast(1) + "a"
        return r
    }

    /** واژه‌ی لاتین [latin] همان اسم فارسی است؟ فارسی واکه‌های کوتاه را نمی‌نویسد: اسم = لاتین با حذف چند واکه‌ی کوتاه (a/e/o/i) */
    fun latinMatches(latin: String, persianName: String): Boolean {
        val l = latinNorm(latin); val p = latinOf(persianName)
        if (l.length < 3 || p.length < 2) return false
        // همه‌ی همخوان‌ها باید یکی باشند؛ فقط واکه‌ها می‌توانند در فارسی نوشته نشده باشند
        var i = 0; var j = 0
        while (i < l.length) {
            if (j < p.length && l[i] == p[j]) { i++; j++; continue }
            if (l[i] in "aeio") { i++; continue }
            return false
        }
        return j == p.length
    }

    /**
     * ۲.۳۲.۱: اسم دلخواه با املای دیگر در یک یا دو کلمه‌ی کنار هم: کلید اسم یکی ([nameKey])، لاتین ([latinMatches])، یا برای اسم‌های
     * بلند (≥۵ حرف در کلید) یک حرف فاصله. فقط برای مرحله‌ی ۲ (صدایی که مرحله‌ی ۱ آفلاین قبلاً اسم را در آن شنیده بود).
     */
    fun fuzzyName(tokens: List<String>, phrase: String): Boolean {
        val sk = skeleton(phrase)
        if (sk.isEmpty()) return false
        val key = nameKey(sk)
        for (i in tokens.indices) for (j in i until minOf(tokens.size, i + 2)) {
            val joined = tokens.subList(i, j + 1).joinToString("")
            if (joined.all { it in 'a'..'z' }) { if (latinMatches(joined, sk)) return true; continue }
            val k = nameKey(joined)
            if (k == key) return true
            if (key.length >= 5 && kotlin.math.abs(k.length - key.length) <= 1 && levenshtein(k, key) <= 1) return true
        }
        return false
    }

    /** ۲.۳۲.۱: مرحله‌ی ۱ مطمئن بود؟ نتیجه‌ی نهایی و اسم در بهترین حدس */
    fun strongHit(final: Boolean, alternatives: List<Pair<String, Double>>, phrase: String): Boolean =
        final && alternatives.isNotEmpty() && containsJoined(alternatives.first().first, spotTargets(phrase))

    /**
     * آیا در حدسِ برنده‌ی Vosk (اولین حدسی که اسم را دارد) بعد از اسم کلمه‌ی دیگری هم هست؟
     * یعنی کاربر دستور را در همان نفس گفته («ولورا آهنگ بذار») و ضبط می‌تواند زود تمام شود؛
     * وگرنه فقط اسم را گفته و باید چند ثانیه منتظر شروع دستور ماند.
     */
    fun hasWordsAfterWake(alternatives: List<Pair<String, Double>>, phrase: String): Boolean {
        val targets = spotTargets(phrase)
        if (targets.isEmpty()) return false
        val maxLen = targets.maxOf { it.length }
        for ((text, _) in alternatives) {
            val t = tokens(text)
            for (i in t.indices) {
                val sb = StringBuilder()
                for (j in i until minOf(t.size, i + 4)) {
                    sb.append(t[j])
                    if (sb.length > maxLen + 2) break
                    if (isNameish(sb.toString(), targets, phrase)) return j < t.size - 1
                }
            }
        }
        return false
    }

    /** متن «نتیجه‌ی ناتمام» Vosk: {"partial":"..."} */
    fun parsePartial(json: String?): String = try { org.json.JSONObject(json ?: "").optString("partial") } catch (_: Exception) { "" }

    /**
     * کلمه‌های بعد از اسم در یک متن («سارا برو بعدی» → «برو بعدی»)؛ null یعنی اسم در متن نیست.
     * برای اجرای آفلاینِ فرمان‌های پخش وقتی رونویسی آنلاین در دسترس نیست.
     */
    fun textAfterWake(text: String, phrase: String): String? {
        val t = tokens(text)
        val e = lastNameEnd(t, phrase)
        return if (e < 0) null else t.drop(e + 1).joinToString(" ")
    }

    /**
     * ۲.۳۲.۲۰ §104: اندیسِ آخرین کلمه‌ی آخرین اسم در [t] (۱ تا ۴ کلمه‌ی چسبیده، مثل مرحله‌ی ۱: «و لورا» = اسم)، یا -1.
     * تنها محلِ «اسم کجای متن است» برای «کلمه‌های بعد از اسم» (هم [textAfterWake] و هم NameOnly.voskTailWords).
     */
    fun lastNameEnd(t: List<String>, phrase: String): Int {
        val targets = spotTargets(phrase)
        if (targets.isEmpty()) return -1
        val maxLen = targets.maxOf { it.length }
        var found = -1
        for (i in t.indices) {
            val sb = StringBuilder()
            for (j in i until minOf(t.size, i + 4)) {
                sb.append(t[j])
                if (sb.length > maxLen + 2) break
                if (isNameish(sb.toString(), targets, phrase) && j > found) found = j
            }
        }
        return found
    }

    /** اسم‌هایی که از اول جمله برداشته می‌شوند («ولورا، آهنگ بذار» / «Velora, …»). */
    fun aliases(phrase: String): List<String> =
        if (isDefault(phrase)) listOf(phrase.trim(), DEFAULT_PHRASE, "Velora").distinct() else listOf(phrase.trim())

    /** خواندن حدس‌های n-best از JSON نتیجه‌ی Vosk: {"alternatives":[{"confidence":..,"text":".."}]} یا {"text":".."}. */
    fun parseAlternatives(json: String?): List<Pair<String, Double>> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val o = org.json.JSONObject(json)
            val arr = o.optJSONArray("alternatives")
            val list = if (arr != null) (0 until arr.length()).mapNotNull { i ->
                val a = arr.optJSONObject(i) ?: return@mapNotNull null
                // حدس خالی (سکوت) هم نگه داشته می‌شود تا «بهترین امتیاز» درست بماند
                a.optString("text") to a.optDouble("confidence", 0.0)
            } else o.optString("text").takeIf { it.isNotBlank() }?.let { listOf(it to 0.0) } ?: emptyList()
            if (list.all { it.first.isBlank() }) emptyList() else list
        } catch (_: Exception) { emptyList() }
    }
}
