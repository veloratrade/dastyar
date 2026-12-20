package ir.dastyar.agent

/**
 * ۲.۲۵.۲: اسم خواننده‌ها در رونویسی (منطق خالص، با تست). رونویسی گاهی اسم را دو تکه می‌نویسد («شاد مهر» به‌جای «شادمهر»)
 * و برچسب فایل‌های گوشی اغلب لاتین است («Shadmehr Aghili»). [normalize] تکه‌ها را به اسم شناخته‌شده می‌چسباند و
 * [variants] برای جست‌وجوی آهنگ‌های گوشی شکل لاتین را هم امتحان می‌کند.
 */
object ArtistNames {
    /** اسم (یک کلمه‌ای، بعد از چسباندن) → شکل لاتین رایج در برچسب فایل‌ها */
    private val latin: Map<String, String> = mapOf(
        "شادمهر" to "Shadmehr", "گوگوش" to "Googoosh", "ابی" to "Ebi", "داریوش" to "Dariush", "معین" to "Moein",
        "هایده" to "Hayedeh", "مهستی" to "Mahasti", "چاوشی" to "Chavoshi", "قمیشی" to "Ghomayshi", "یگانه" to "Yeganeh",
        "بنیامین" to "Benyamin", "سیروان" to "Sirvan", "تتلو" to "Tataloo", "ساسی" to "Sasy", "رستاک" to "Rastak",
        "شجریان" to "Shajarian", "افتخاری" to "Eftekhari", "فلاحی" to "Fallahi", "هیراد" to "Hiraad", "همایون" to "Homayoun",
        "هیدن" to "Hidden", "ماکان" to "Macan", "اندی" to "Andy", "شهره" to "Shohreh", "ستار" to "Sattar", "عارف" to "Aref",
        "فرامرز" to "Faramarz", "مازیار" to "Maziar", "زانیار" to "Zanyar", "ایهام" to "Eham", "پاپیون" to "Papion",
        "ابراهیمزاده" to "Ebrahimzadeh", "اشرفزاده" to "Ashrafzadeh", "زندوکیلی" to "Zand Vakili", "صادقی" to "Sadeghi",
        // ۲.۳۲.۴ (لاگ ۲.۳۲.۳: «بهرام» روی ۱۴۳ آهنگ پیدا نشد)
        "بهرام" to "Bahram", "سالاری" to "Salari", "خواجهامیری" to "Khajeh Amiri", "علیشمس" to "Alishmas", "پویانمختاری" to "Pouyan Mokhtari",
        "محسنیگانه" to "Mohsen Yeganeh", "حامیم" to "Hamim", "امیرتتلو" to "Amir Tataloo", "رضابهرام" to "Reza Bahram", "مهراد" to "Mehrad"
    )
    private fun n(s: String) = FaText.normJoined(s).replace('آ', 'ا').let { it } // «آ» در اسم‌ها گاهی بی‌کلاه نوشته می‌شود
    private val known: Map<String, String> = latin.keys.associateBy { n(it) }

    /** «شاد مهر» → «شادمهر»، «ابراهیم زاده» → «ابراهیمزاده»؛ بقیه‌ی متن دست نمی‌خورد. */
    fun normalize(query: String): String {
        val w = FaText.norm(query).split(' ').filter { it.isNotBlank() }
        if (w.size < 2) return FaText.norm(query)
        val out = ArrayList<String>()
        var i = 0
        while (i < w.size) {
            var joined: String? = null
            for (len in 3 downTo 2) {
                if (i + len > w.size) continue
                val cand = known[n(w.subList(i, i + len).joinToString(""))]
                if (cand != null) { joined = cand; i += len; break }
            }
            if (joined != null) out.add(joined) else { out.add(w[i]); i++ }
        }
        return out.joinToString(" ")
    }

    /** ۲.۳۲.۴: شکل‌های جست‌وجو به‌اضافه‌ی املای «ي/ك» عربی (برچسب فایل‌هایی که با صفحه‌کلید عربی نوشته شده‌اند) */
    fun searchForms(query: String): List<String> {
        val v = variants(query)
        return (v + v.map { it.replace('ی', 'ي').replace('ک', 'ك') }).distinct()
    }

    /** شکل‌های جست‌وجو: اسم چسبانده‌شده، بعد با اسم لاتین خواننده (اگر شناخته‌شده است) */
    fun variants(query: String): List<String> {
        val q = normalize(query)
        val out = linkedSetOf(q)
        val w = q.split(' ')
        val lat = w.map { known[n(it)]?.let { k -> latin[k] } }
        if (lat.any { it != null }) {
            // فقط اسم لاتین خواننده (کلمه‌های دیگر فارسی در برچسب لاتین پیدا نمی‌شوند)
            out.add(lat.filterNotNull().joinToString(" "))
        }
        return out.filter { it.isNotBlank() }
    }
}

/**
 * ۲.۲۵.۲: آهنگی که روی گوشی نیست (منطق خالص، با تست). لاگ ۲.۲۵.۱: «شادمهر»/«متی نو» NOT_FOUND → مدل سبک → مدل سنگین با
 * چند لمس روی صفحه. حالا یک سؤال کوتاه محلی («از یوتیوب موزیک پخشش کنم یا اسپاتیفای؟») و جوابش هم محلی؛ هیچ اپی خودسرانه
 * باز نمی‌شود.
 */
object SongOffer {
    data class Offer(val query: String, val apps: List<String>, val at: Long)
    sealed class Answer {
        data class App(val label: String) : Answer()
        object No : Answer()
        object Unknown : Answer()
    }

    /** مهلت جواب */
    const val WAIT_MS = 2 * 60_000L

    /** نتیجه‌ی play_media «آهنگ روی گوشی نیست» (حالت خودکار، نه وقتی کاربر اپ را نام برده) */
    fun isLocalNotFound(tool: String, result: String): Boolean = tool == "play_media" && result.startsWith("NOT_FOUND: آهنگ")

    fun queryOf(result: String): String? = Regex("«([^»]+)»").find(result)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    /** (متن، گفتار) سؤال. [apps] برچسب اپ‌های آنلاین نصب‌شده به ترتیب ترجیح. */
    fun question(query: String, apps: List<String>): Pair<String, String> = when (apps.size) {
        0 -> "«$query» روی گوشیت پیدا نشد و اپ موزیک آنلاینی هم نصب نیست." to "«$query» رویِ گوشیت پِیدا نَشُد و اَپِ موزیکِ آنلاینی هَم نَصب نیست."
        1 -> "«$query» روی گوشیت نیست؛ از ${apps[0]} پخشش کنم؟" to "«$query» رویِ گوشیت نیست؛ اَز ${apps[0]} پَخشِش کُنَم؟"
        else -> "«$query» روی گوشیت نیست؛ از ${apps[0]} پخشش کنم یا ${apps[1]}؟" to "«$query» رویِ گوشیت نیست؛ اَز ${apps[0]} پَخشِش کُنَم یا ${apps[1]}؟"
    }

    private fun mentions(text: String, label: String): Boolean {
        val t = FaText.normJoined(text).lowercase()
        val l = label.lowercase()
        return when {
            l.contains("spotify") || l.contains("اسپاتیفای") -> Regex("اسپاتیفای|اسپاتیفای|اسپوتیفای|spotify").containsMatchIn(t)
            l.contains("youtube") || l.contains("یوتیوب") -> Regex("یوتیوب|یوتوب|youtube").containsMatchIn(t)
            else -> t.contains(FaText.normJoined(label).lowercase())
        }
    }

    fun answer(text: String, offer: Offer): Answer {
        // ۲.۲۹.۱: جوابی که آهنگ دیگری می‌خواهد («آهنگ X رو از یوتیوب موزیک بذار») جواب این پیشنهاد نیست؛ قبلاً «بذار» = آره بود
        // و آهنگِ قبلی پخش می‌شد (لاگ ۲.۲۸.۲، ۲۱:۰۵:۴۷)
        if (asksOtherSong(text, offer)) return Answer.Unknown
        offer.apps.firstOrNull { mentions(text, it) }?.let { return Answer.App(it) }
        return when (VoiceText.yesNoVerdict(text)) {
            "yes" -> offer.apps.firstOrNull()?.let { Answer.App(it) } ?: Answer.No
            "no" -> Answer.No
            else -> Answer.Unknown
        }
    }

    private val appWords = Regex("اسپاتیفای|اسپوتیفای|spotify|یوتیوب|یوتوب|youtube|موزیک|music|از|با|توی|تو|رو|را|پخشش|بذارش|بزارش|همونو|همینو|اونو|اینو|همون|همین|اون|این|آره|اره|بله|لطفا|کن|بکن")

    /** متن، آهنگی جز [Offer.query] را نام می‌برد؟ */
    fun asksOtherSong(text: String, offer: Offer): Boolean {
        val q = MediaCommands.parseSong(text) ?: return false
        val rest = VoiceText.normFa(q).split(' ').filter { it.isNotBlank() && !appWords.matches(it) }
        if (rest.isEmpty()) return false
        val oq = VoiceText.normFa(offer.query).split(' ').filter { it.isNotBlank() }.toSet()
        return rest.any { it !in oq }
    }

    /** ترتیب ترجیح اپ‌های آنلاین برای پیشنهاد (اگر نصب‌اند) */
    val PREFERRED = listOf("com.google.android.apps.youtube.music", "com.spotify.music", "com.google.android.youtube")
}
