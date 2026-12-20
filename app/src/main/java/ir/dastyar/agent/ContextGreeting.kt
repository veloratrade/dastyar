package ir.dastyar.agent

/**
 * ۲.۳۲.۴: سلام بعد از اسم («سارا») از روی حافظه و زمینه، نه همیشه همان «بله؟/جانم؟» (درخواست کاربر: «مثل ChatGPT از حافظه‌اش جواب بده»).
 *
 * منطق خالص و بی‌وابستگی به ارائه‌دهنده (با تست): از وضعیت فعلی ([Ctx]: ساعت، مدت از آخرین گفت‌وگو، اسم کاربر از حافظه،
 * آخرین آهنگ/شخص/موضوع) چند جمله‌ی کوتاه ساخته می‌شود ([candidates])؛ صدای آن‌ها بی‌صدا و در پس‌زمینه از همان سازوکار ذخیره‌ی
 * سلام‌ها ساخته می‌شود (Speaker.prefetchQuick)، و لحظه‌ی بیدار شدن فقط از میان جمله‌هایی که صدایشان روی گوشی هست انتخاب می‌شود
 * ([pick]) تا سلام همچنان فوری (پخش محلی) بماند. اگر هیچ جمله‌ی زمینه‌ای هنوز آماده نیست (مثلاً بی‌اینترنت)، همان سلام‌های
 * عمومی [WakeGreeting] استفاده می‌شوند. هر جمله یک جمله‌ی کوتاه است. فقط با «گفت‌وگوی طبیعی» روشن (و حافظه‌ی روشن).
 */
object ContextGreeting {
    enum class Kind { SONG, PERSON, TOPIC, RETURN, NAME_TIME, TIME }

    /** [asks]: جمله سؤال بله/نه است؛ جواب «آره» با یادداشت [answerHint] به مدل می‌رسد */
    data class Cand(val key: String, val kind: Kind, val shown: String, val spoken: String, val asks: Boolean = false,
                    /** ۲.۳۲.۷: تکه‌هایی که از حافظه در جمله گذاشته شده‌اند (برای [SelfLine] قاعده‌ی R3) */
                    val slots: List<SelfLine.Slot> = emptyList())

    data class Ctx(
        val now: Long,
        /** ساعت محلی ۰ تا ۲۳ */
        val hour: Int,
        /** آخرین نوبت گفت‌وگو (۰ = نامعلوم) */
        val lastTalkAt: Long = 0L,
        val name: String? = null,
        val song: String? = null, val songAt: Long = 0L,
        val person: String? = null, val personAt: Long = 0L,
        val topic: String? = null, val topicAt: Long = 0L,
        /** پخش‌کننده‌ی ولورا همین حالا آهنگ دارد (پیشنهاد «دوباره بذارم؟» بی‌معنی است) */
        val playerActive: Boolean = false,
        /** ۲.۳۲.۴: کاربر خودش رسمی حرف می‌زند (StyleProfile.formal): سلام هم رسمی‌تر */
        val formal: Boolean = false,
        /** ۲.۳۲.۵: اسم بیدارباش (لاگ ۲.۳۲.۴: «باز کاری با سارا داری؟» وقتی «سارا» خود ولوراست) — هرگز «شخص» سلام نیست */
        val wakeName: String = "",
    )

    /** [person] همان اسم دستیار است؟ (اسم دلخواه، «ولورا»، املاهای دیگر) */
    fun isAssistant(person: String, wakeName: String): Boolean {
        val p = WakeMatcher.tokens(person).joinToString("")
        if (p.isEmpty()) return false
        val names = (WakeMatcher.aliases(wakeName.ifBlank { WakeMatcher.DEFAULT_PHRASE }) + listOf("ولورا", "Velora", wakeName)).filter { it.isNotBlank() }
        return names.any { WakeMatcher.tokens(it).joinToString("").equals(p, ignoreCase = true) }
    }

    /** گونه‌ی رسمی هر تکه (متن، گفتار) */
    private val formalSwaps = listOf(
        "بفرما." to "بفرمایید.", "بِفَرما." to "بِفَرمایید.", "بگو." to "بفرمایید.", "بِگو." to "بِفَرمایید.",
        "چه خبر؟" to "در خدمتم.", "چه خَبَر؟" to "دَر خِدمَتَم.", "جانم؟" to "بله؟", "جانَم؟" to "بَله؟", "جانم " to "بله ", "جانَم " to "بَله ",
        "بذارم؟" to "پخش کنم؟", "بِذارَم؟" to "پَخش کُنَم؟", "داری؟" to "دارید؟", "عصرت بخیر" to "عصر بخیر", "عَصرِت بِخِیر" to "عَصر بِخِیر",
    )
    private fun formalize(c: Cand): Cand {
        var sh = c.shown; var sp = c.spoken
        for ((a, b) in formalSwaps) { sh = sh.replace(a, b); sp = sp.replace(a, b) }
        return c.copy(shown = sh, spoken = sp)
    }

    const val SONG_FRESH_MS = 24 * 3_600_000L
    const val PERSON_FRESH_MS = 3 * 3_600_000L
    const val TOPIC_FRESH_MS = 6 * 3_600_000L
    /** «سلام، خوش برگشتی» فقط بعد از این مدت بی‌حرفی */
    const val RETURN_GAP_MS = 6 * 3_600_000L
    /** جمله‌های زمینه‌ای فقط وقتی از سلام قبلی دست‌کم این‌قدر گذشته؛ صدا زدن پشت‌سرهم = «جانم؟» کوتاه */
    const val MIN_GAP_MS = WakeGreeting.RECENT_MS
    /** این تعداد سلام آخر تکرار نمی‌شوند */
    const val NO_REPEAT = 3
    /** حداکثر تعداد جمله‌ی زمینه‌ای که صدایشان از پیش ساخته می‌شود */
    const val PREFETCH_MAX = 4
    /** اسم/عنوان طولانی‌تر از این در سلام نمی‌آید (جمله کوتاه بماند) */
    const val MAX_ITEM_CHARS = 22

    enum class Part { MORNING, NOON, AFTERNOON, EVENING, NIGHT }

    fun partOf(hour: Int): Part = when (hour) {
        in 5..10 -> Part.MORNING
        in 11..13 -> Part.NOON
        in 14..17 -> Part.AFTERNOON
        in 18..21 -> Part.EVENING
        else -> Part.NIGHT
    }

    private fun short(s: String?): String? {
        val t = s?.trim()?.trim('«', '»', '"', '\'')?.replace(Regex("\\s+"), " ") ?: return null
        if (t.isBlank() || t.length > MAX_ITEM_CHARS) return null
        // شماره تلفن/آدرس اینترنتی در سلام خوانده نمی‌شود
        if (PhoneUtil.looksLikeNumber(t) || t.contains("://") || t.contains("www.")) return null
        // ۲.۳۲.۴: عنوانی که نشانه/شکلک/تگ دارد در سلام خوانده نمی‌شود (پاک‌کننده‌ی گفتار آن را عوض می‌کرد)
        if (try { SpeechGuard.residue(t).isNotEmpty() } catch (_: Throwable) { true }) return null
        return t
    }

    /** کلید پایدار برای «تکرار نشود» (متن آهنگ/اسم در کلید هست تا آهنگ تازه کلید تازه بگیرد) */
    private fun k(kind: Kind, v: String = "") = kind.name.lowercase() + if (v.isBlank()) "" else ":" + Integer.toHexString(v.hashCode())

    /** جمله‌های ممکن به ترتیب اولویت (مرتبط‌ترین اول). خالی یعنی فقط سلام عمومی. */
    fun candidates(c: Ctx): List<Cand> = raw(c).filter { SelfLine.ok(it.shown, SelfLine.Purpose.GREETING, it.slots) && SelfLine.ok(it.spoken, SelfLine.Purpose.GREETING, it.slots) }

    /**
     * ۲.۳۲.۷: همه‌ی جمله‌های ساخته‌شده پیش از قانون جمله‌های خود ولورا ([SelfLine]). [candidates] فقط آن‌هایی را می‌دهد که قانون را
     * پاس می‌کنند: سؤال بله/نه («دوباره «…» بذارم؟»)، متن آزاد حافظه («درباره‌ی پخش آهنگ بهرام از گوشی بگو») و جمله‌ی بلند حذف می‌شوند.
     */
    fun raw(c: Ctx): List<Cand> = build(c).let { l -> if (c.formal) l.map { formalize(it) } else l }

    private fun build(c: Ctx): List<Cand> {
        val out = ArrayList<Cand>()
        val name = short(c.name)
        val gap = if (c.lastTalkAt <= 0L) Long.MAX_VALUE else c.now - c.lastTalkAt
        val part = partOf(c.hour)
        val song = short(c.song)?.takeIf { !c.playerActive && c.songAt > 0 && c.now - c.songAt in 0..SONG_FRESH_MS }
        if (song != null) out.add(Cand(k(Kind.SONG, song), Kind.SONG, "جانم؟ دوباره «$song» بذارم؟", "جانَم؟ دوبارِه «$song» بِذارَم؟", asks = true, slots = listOf(SelfLine.Slot(SelfLine.SlotKind.FREE, song))))
        val person = short(c.person)?.takeIf { c.personAt > 0 && c.now - c.personAt in 0..PERSON_FRESH_MS && !isAssistant(it, c.wakeName) }
        if (person != null) out.add(Cand(k(Kind.PERSON, person), Kind.PERSON, "جانم؟ اگه با $person کاری داری بگو.", "جانَم؟ اَگه با $person کاری داری بِگو.", slots = listOf(SelfLine.Slot(SelfLine.SlotKind.NAME, person))))
        val topic = short(c.topic)?.takeIf { c.topicAt > 0 && c.now - c.topicAt in 0..TOPIC_FRESH_MS }
        if (topic != null) out.add(Cand(k(Kind.TOPIC, topic), Kind.TOPIC, "جانم؟ درباره‌ی $topic بگو.", "جانَم؟ دَرباره‌یِ $topic بِگو.", slots = listOf(SelfLine.Slot(SelfLine.SlotKind.FREE, topic))))
        if (gap >= RETURN_GAP_MS) out.add(
            if (name != null) Cand(k(Kind.RETURN, name), Kind.RETURN, "سلام $name! چه خبر؟", "سَلام $name! چه خَبَر؟", slots = listOf(SelfLine.Slot(SelfLine.SlotKind.NAME, name)))
            else Cand(k(Kind.RETURN), Kind.RETURN, "سلام! چه خبر؟ بگو.", "سَلام! چه خَبَر؟ بِگو."))
        val (tShown, tSpoken) = when (part) {
            Part.MORNING -> "صبح بخیر" to "صُبح بِخِیر"
            Part.NOON -> "ظهر بخیر" to "ظُهر بِخِیر"
            Part.AFTERNOON -> "عصر بخیر" to "عَصر بِخِیر"
            Part.EVENING -> "شب بخیر" to "شَب بِخِیر"
            Part.NIGHT -> "" to ""
        }
        if (part == Part.NIGHT) {
            if (name != null) out.add(Cand(k(Kind.NAME_TIME, "night:$name"), Kind.NAME_TIME, "جانم $name؟ بیدارم، بگو.", "جانَم $name؟ بیدارَم، بِگو.", slots = listOf(SelfLine.Slot(SelfLine.SlotKind.NAME, name))))
            out.add(Cand(k(Kind.TIME, "night"), Kind.TIME, "بیدارم، بگو.", "بیدارَم، بِگو."))
        } else {
            if (name != null) out.add(Cand(k(Kind.NAME_TIME, "${part.name}:$name"), Kind.NAME_TIME, "$tShown $name، بفرما.", "$tSpoken $name، بِفَرما.", slots = listOf(SelfLine.Slot(SelfLine.SlotKind.NAME, name))))
            // «شب بخیر» در فارسی خداحافظی هم هست؛ عصر/شب فقط با اسم یا «جانم»
            if (part == Part.EVENING) out.add(Cand(k(Kind.TIME, part.name), Kind.TIME, "جانم؟ عصرت بخیر، بگو.", "جانَم؟ عَصرِت بِخِیر، بِگو."))
            else out.add(Cand(k(Kind.TIME, part.name), Kind.TIME, "$tShown! بفرما.", "$tSpoken! بِفَرما."))
        }
        return out
    }

    /**
     * جمله‌ی امروز: اولین جمله‌ی مرتبطِ ذخیره‌شده که در [NO_REPEAT] سلام آخر نبوده. null یعنی سلام عمومی ([WakeGreeting]):
     * صدا زدن پشت‌سرهم (کمتر از [MIN_GAP_MS])، یا هیچ جمله‌ی زمینه‌ای ذخیره‌شده‌ی تازه‌ای نیست (بی‌اینترنت/هنوز ساخته نشده).
     * [rnd] بین چند جمله‌ی هم‌اولویت (بی‌ربط به آهنگ/شخص) تنوع می‌دهد.
     */
    fun pick(cands: List<Cand>, cached: (Cand) -> Boolean, recentKeys: List<String>, sinceLastGreetMs: Long, rnd: Int): Cand? {
        if (sinceLastGreetMs in 0 until MIN_GAP_MS) return null
        val recent = recentKeys.takeLast(NO_REPEAT).toSet()
        val ok = cands.filter { it.key !in recent && cached(it) }
        if (ok.isEmpty()) return null
        // آهنگ/شخص/موضوع تازه مهم‌ترند؛ بین سلام‌های زمانی/بازگشت تصادفی
        val specific = ok.filter { it.kind == Kind.SONG || it.kind == Kind.PERSON || it.kind == Kind.TOPIC || it.kind == Kind.RETURN }
        if (specific.isNotEmpty()) return specific.first()
        return ok[Math.floorMod(rnd, ok.size)]
    }

    /** جمله‌هایی که صدایشان از پیش ساخته شود (مرتبط‌ترین‌ها) */
    fun toPrefetch(cands: List<Cand>): List<Cand> = cands.take(PREFETCH_MAX)

    /** یادداشت برنامه برای مدل وقتی سلام سؤال بود و کاربر جواب داد */
    fun answerHint(question: String, verdict: String?): String = when (verdict) {
        "yes" -> "(یادداشت برنامه: ولورا در سلام پرسید «${question.take(80)}» و کاربر گفت بله؛ همان کار را انجام بده.)"
        "no" -> "(یادداشت برنامه: ولورا در سلام پرسید «${question.take(80)}» و کاربر گفت نه؛ آن کار را نکن و کوتاه بپرس چه می‌خواهد.)"
        else -> "(یادداشت برنامه: ولورا در سلام پرسیده بود «${question.take(80)}»؛ اگر حرف کاربر به آن ربطی ندارد، یک درخواست تازه است.)"
    }

    private val namePatterns = listOf(
        Regex("(?:اسم من|اسمم|اسم کاربر|کاربر اسمش)\\s*(?:هست\\s*)?[«\"]?([\\p{L}\\u200c]{2,15})"),
        Regex("(?:منو|من رو|من را|مرا)\\s+[«\"]?([\\p{L}\\u200c]{2,15})[»\"]?\\s+صدا\\s*(?:کن|بزن)"),
        Regex("(?:my name is|call me)\\s+([A-Za-z]{2,15})", RegexOption.IGNORE_CASE),
    )
    private val notNames = setOf("چیه", "چیست", "هست", "است", "رو", "را", "اینه", "اینجا", "خودم")

    /** اسم کاربر از واقعیت‌های حافظه (تازه‌ترین اول). null اگر پیدا نشد. */
    fun nameFrom(facts: List<String>): String? {
        for (f in facts.asReversed()) for (p in namePatterns) {
            val m = p.find(f) ?: continue
            val v = cleanName(m.groupValues[1])
            if (v.length >= 2 && v !in notNames) return v
        }
        return null
    }

    /** «علی‌ه»/«علی‌است» → «علی» (فقط پسوندی که با نیم‌فاصله چسبیده؛ «فاطمه» دست نمی‌خورد) */
    fun cleanName(n: String): String {
        var t = n.trim('\u200c', '.', '،', ',', ' ')
        for (suf in listOf("\u200cاست", "\u200cه", "\u200cست")) if (t.endsWith(suf) && t.length > suf.length + 1) { t = t.dropLast(suf.length); break }
        return t
    }
}

/**
 * ۲.۳۲.۴: تنوع جمله‌های ثابت محلی (جواب «هستی؟»، «باز کردم»، خداحافظی، «یه لحظه…»): هرگز همان جمله‌ی دفعه‌ی قبل برای همان
 * موقعیت. فقط با «گفت‌وگوی طبیعی»؛ وگرنه همیشه گزینه‌ی اول (رفتار قبلی). منطق خالص با حافظه‌ی کوچک داخل حافظه‌ی برنامه.
 */
class Vary {
    private val last = HashMap<String, Int>()

    @Synchronized fun <T> pick(key: String, options: List<T>, natural: Boolean, rnd: Int): T {
        if (!natural || options.size < 2) return options.first()
        val prev = last[key] ?: -1
        var i = Math.floorMod(rnd, options.size)
        if (i == prev) i = (i + 1) % options.size
        last[key] = i
        return options[i]
    }

    companion object {
        val app = Vary()

        /** «باز کردم» (متن، گفتار) برای اپ [name] */
        fun openedApp(name: String): List<Pair<String, String>> = listOf(
            "$name رو باز کردم." to "$name رو باز کَردَم.",
            "$name باز شد." to "$name باز شُد.",
            "بفرما، $name." to "بِفَرما، $name.",
        )

        val GOODBYE: List<String> = listOf(
            "باشه، هَر وَقت کار داشتی صِدام کُن.",
            "باشه، من هَمین‌جام.",
            "باشه، هَر وَقت خواستی صِدام کُن.",
        )

        val HEAR: List<Pair<String, String>> = listOf(
            "آره، صداتو دارم. بگو." to "آره، صِداتو دارَم. بِگو.",
            "صدات واضحه، بگو." to "صِدات واضِحه، بِگو.",
            "می‌شنوم، بفرما." to "می‌شِنَوَم، بِفَرما.",
        )
        val HERE: List<Pair<String, String>> = listOf(
            "بله، اینجام. بگو." to "بَله، اینجام. بِگو.",
            "هستم، بفرما." to "هَستَم، بِفَرما.",
            "آره، در خدمتم." to "آره، دَر خِدمَتَم.",
        )
        val HELLO: List<Pair<String, String>> = listOf(
            "سلام! بگو چی کار کنم." to "سَلام! بِگو چی کار کُنَم.",
            "سلام! بفرما." to "سَلام! بِفَرما.",
            "سلام، جانم؟" to "سَلام، جانَم؟",
        )
        val HELLO_HOW: List<Pair<String, String>> = listOf(
            "سلام، ممنون! بگو چی کار کنم." to "سَلام، مَمنون! بِگو چی کار کُنَم.",
            "سلام، خوبم مرسی! تو چطوری؟" to "سَلام، خوبَم مِرسی! تو چِطوری؟",
            "مرسی، خوبم. بگو چی کار کنم." to "مِرسی، خوبَم. بِگو چی کار کُنَم.",
        )
        /** «یه لحظه…» (فقط گفتار؛ صدایشان مثل سلام‌ها ذخیره می‌شود) */
        val ACKS: List<String> = listOf(
            WorkNarrator.ACK,
            "یه لَحظه، اَلان میگَم.",
            "صَبر کُن، دارَم نِگاه می‌کُنَم…",
        )
    }
}
