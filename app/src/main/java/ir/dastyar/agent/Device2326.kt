package ir.dastyar.agent

/**
 * ۲.۳۲.۶: رفع‌های لاگ‌های گوشی ۲.۳۲.۵ (۱۷:۱۹–۱۷:۲۶؛ docs/specs/device-2.32.5-fixes.md). همه منطق خالص و با تست (Device2326Test).
 */

/**
 * (#۱) نوبت بیدارباشی که رونویسی‌اش فقط اسم است («سارا سارا»، «سارا جان»). لاگ ۱۷:۱۹:۴۲: رونویسی ابری «سارا سارا» از ۵٫۶ ثانیه صدا،
 * Vosk «بودی سارا سارا داده بود دعای اجبار دروغ». `VoiceText.stripWake` فقط اولین «سارا» را برمی‌داشت ⇒ «سارا» = درخواست یک‌کلمه‌ای به مدل.
 * حالا همه‌ی اسم‌های تکراری و پرکننده‌های خطابی برداشته می‌شوند؛ اگر چیزی نماند و Vosk بعد از اسم کلمه‌ی واقعی داشت، یک بار بی‌زمینه
 * دوباره رونویسی می‌شود؛ باز هم فقط اسم ⇒ «جانم؟» و گوش دادن. هرگز فراخوانی مدل با خودِ اسم.
 */
object NameOnly {
    /** پرکننده‌های خطابی که کنار اسم می‌آیند و خودشان درخواست نیستند */
    private val FILLERS = setOf("جان", "جون", "جونم", "عزیزم", "عزیز", "خب", "خوب", "هی", "اهای", "آهای", "ای", "الو", "بله", "ببین", "ببینم",
        "یه", "لحظه", "دیگه", "hey", "hi", "ok", "okay", "اوه", "اه", "ام", "اوم", "هوم")

    private fun normTokens(t: String): List<String> = WakeMatcher.tokens(t)

    /** همه‌ی اسم‌ها (تکراری) از اول متن برداشته می‌شوند: «سارا سارا آهنگ بذار» → «آهنگ بذار»، «سارا سارا» → «» */
    fun stripAll(text: String, phrase: String): String {
        if (phrase.isBlank()) return text
        var t = text
        repeat(4) {
            val n = WakeMatcher.aliases(phrase).fold(t) { acc, a -> VoiceText.stripWake(acc, a) }
            if (n == t) return t
            t = n
        }
        return t
    }

    /** آیا یک کلمه اسم (یا املای دیگرش) است؟ */
    fun isNameWord(w: String, phrase: String): Boolean {
        val n = WakeMatcher.normWord(w)
        if (n.isEmpty()) return false
        val targets = WakeMatcher.spotTargets(phrase)
        if (WakeMatcher.isTarget(n, targets)) return true
        return !WakeMatcher.isDefaultPhrase(phrase) && WakeMatcher.fuzzyName(listOf(n), phrase)
    }

    /** متن (بعد از برداشتن اسم‌ها) چیزی جز اسم و پرکننده‌ی خطابی ندارد؟ متن خالی = نه (آن «رونویسی خالی» است) */
    fun isNameOnly(text: String, phrase: String): Boolean {
        if (text.isBlank() || phrase.isBlank()) return false
        val toks = normTokens(text)
        if (toks.isEmpty() || toks.none { isNameWord(it, phrase) }) return false
        return toks.all { isNameWord(it, phrase) || it in FILLERS }
    }

    /** کلمه‌های واقعی (نه اسم، نه پرکننده) که Vosk بعد از آخرین اسم شنید */
    fun voskTailWords(voskText: String, phrase: String): List<String> {
        val toks = normTokens(voskText)
        // ۲.۳۲.۲۰ §104: Vosk اسم را گاهی دو تکه می‌نویسد («و لورا تا چنده»؛ اجرای 50911991676 API 30): همان مکان‌یابِ کلمه‌های چسبیده‌ی
        // مرحله‌ی ۱ ([WakeMatcher.lastNameEnd])، وگرنه «بعد از اسم» خالی می‌شد و دستورِ گفته‌شده با «فقط اسم» سلام می‌گرفت
        val last = maxOf(toks.indexOfLast { isNameWord(it, phrase) }, WakeMatcher.lastNameEnd(toks, phrase))
        if (last < 0) return emptyList()
        return toks.drop(last + 1).filter { !isNameWord(it, phrase) && it !in FILLERS }
    }

    /** Vosk بعد از اسم «حرف واقعی» داشت (≥ ۲ کلمه، یا یک کلمه‌ی ≥ ۴ حرفی)؟ */
    fun voskHadMore(voskText: String, phrase: String): Boolean {
        val w = voskTailWords(voskText, phrase)
        return w.size >= 2 || w.any { it.length >= 4 }
    }

    enum class Step { USE_RETRANSCRIPT, RETRANSCRIBE, GREET }

    /**
     * [retranscript] null = هنوز دوباره رونویسی نشده. فقط یک بار دوباره رونویسی؛ نتیجه‌ای که باز هم فقط اسم/خالی است ⇒ سلام.
     */
    fun step(voskHadMore: Boolean, retranscript: String?, phrase: String): Step = when {
        retranscript == null -> if (voskHadMore) Step.RETRANSCRIBE else Step.GREET
        retranscript.isBlank() || isNameOnly(retranscript, phrase) || stripAll(retranscript, phrase).isBlank() -> Step.GREET
        else -> Step.USE_RETRANSCRIPT
    }
}

/**
 * (#۲) ایمنی اقدام از رونویسی با زمینه. لاگ ۱۷:۱۹:۵۶: صدای قطع‌کردن (روی صدای خود ولورا، «آلوده») با زمینه رونویسی شد:
 * «آهنگ بذارم» با `uncertain=آهنگ بذارم→آهنگ بذارم(0.90)` (کل جمله حدسی) و vocab شامل ۱۵ آهنگ اخیر و ۶ نوبت قبلی ⇒ آهنگ پخش شد،
 * درحالی‌که کاربر اسکرین‌شات خواسته بود (*فرضیه*). حالا:
 *  - صدای آلوده: واژه‌نامه بی آهنگ‌ها و بی نوبت‌های قبلی ([contextFor])؛
 *  - هر اقدام (پخش، کنترل پخش، تماس، پیام، اسکرین‌شات، دستور دستگاه) از صدای آلوده یا جمله‌ی «حدسی» مستقیم اجرا نمی‌شود: یک بار بی‌زمینه
 *    دوباره رونویسی ([decide] → VERIFY)؛ هم‌خوان ⇒ اجرا، ناهم‌خوان/ناموفق ⇒ یک سؤال کوتاه («آهنگ بذارم؟»).
 */
object ActionSafety {
    enum class Gate { RUN, VERIFY }
    sealed class After {
        data class Run(val text: String) : After()
        data class Confirm(val text: String, val question: String) : After()
    }

    /** کل جمله (یا بیشترش) «حدسی» علامت خورده؟ */
    fun phraseUncertain(text: String, uncertain: List<SttContext.Guess>): Boolean {
        val n = WakeMatcher.tokens(text).size
        if (n == 0) return false
        return uncertain.any { g ->
            val gw = WakeMatcher.tokens(g.guess).size
            gw >= 2 && gw * 2 >= n || (gw >= 1 && gw == n)
        }
    }

    /** آیا متن یک «اقدام» روی گوشی است (نه گپ/سؤال)؟ */
    fun isAction(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        return MediaCommands.parse(t) != null || MediaCommands.parseSong(t) != null || FastIntent.parse(t) != null ||
            ScreenshotIntent.matches(t) || RequestRoute.isDeviceCommand(t)
    }

    fun decide(isAction: Boolean, contaminated: Boolean, phraseUncertain: Boolean): Gate =
        if (isAction && (contaminated || phraseUncertain)) Gate.VERIFY else Gate.RUN

    /** دو رونویسی هم‌خوان‌اند؟ (کلمه‌ها ≥ ۷۵٪ مشترک، یا هر دو همان دستور پخش/اسکرین‌شات) */
    fun agree(a: String, b: String): Boolean {
        val x = WakeMatcher.tokens(a).toSet(); val y = WakeMatcher.tokens(b).toSet()
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        val inter = x.intersect(y).size.toDouble(); val uni = x.union(y).size.toDouble()
        if (inter / uni >= 0.75) return true
        val ka = actionKey(a); val kb = actionKey(b)
        return ka != null && ka == kb
    }

    private fun actionKey(t: String): String? = MediaCommands.parse(t)?.name
        ?: (if (ScreenshotIntent.matches(t)) "screenshot" else null)
        ?: (if (FastIntent.parse(t) == FastIntent.Intent.PlayAny) "play_any" else null)

    /** بعد از رونویسی دوباره‌ی بی‌زمینه: هم‌خوان ⇒ اجرا؛ وگرنه یک سؤال کوتاه درباره‌ی متن بی‌زمینه (اگر هست) */
    fun afterVerify(ctxText: String, plainText: String?): After {
        val plain = plainText?.trim().orEmpty()
        if (plain.isNotEmpty() && agree(ctxText, plain)) return After.Run(ctxText)
        val ask = if (plain.isNotEmpty() && WakeMatcher.tokens(plain).size <= 8) plain else ctxText
        return After.Confirm(ask, question(ask))
    }

    /** «آهنگ بذارم؟» — جمله‌ی کوتاه خودش با علامت سؤال؛ جمله‌ی بلند: «درست شنیدم؟ «…»» */
    fun question(text: String): String {
        val t = text.trim().trimEnd('.', '!', '؟', '?', '،', ' ')
        return if (WakeMatcher.tokens(t).size <= 5) "$t؟" else "درست شنیدم؟ «${t.take(60)}»"
    }

    /**
     * واژه‌نامه/نوبت‌ها برای رونویسی با زمینه: صدای آلوده بی آهنگ‌ها و بی نوبت‌های قبلی (صدای ولورا در آن است).
     * 2.32.24 §113: [otherVoices] (§109 found other speakers in this capture) ⇒ no previous turns either: a prompt holding earlier sentences
     * makes the model write the OTHER voice when it says something close to them (run 51147826301 API 30, twice: the other voice's
     * «برنامه سفر آخر هفته» was in the last turns, cloud 0.44/0.36 wrote it instead of the owner's «ساعت چنده؟»). Vocabulary stays (names
     * and apps are the owner's), and so does the pending question (the caller's: Velora's own words, not the room's).
     */
    fun contextFor(contaminated: Boolean, turns: List<SttContext.Turn>, vocab: List<String>, songs: Collection<String>, otherVoices: Boolean = false): Pair<List<SttContext.Turn>, List<String>> {
        if (contaminated) {
            val s = songs.map { it.trim().lowercase() }.toSet()
            return emptyList<SttContext.Turn>() to vocab.filter { it.trim().lowercase() !in s }
        }
        if (otherVoices) return emptyList<SttContext.Turn>() to vocab
        return turns to vocab
    }
}

/** (#۲) «اسکرین‌شات بگیر» / «عکس از صفحه» — بی مدل، با global_action(screenshot) */
object ScreenshotIntent {
    private val noun = Regex("(^| )(اسکرین ?شات|اسکرینشات|اسکرین شوت|screenshot|screen shot|عکس (از )?صفحه|از صفحه عکس|تصویر (از )?صفحه|از صفحه تصویر|عکس از روی صفحه)( |$)")
    private val bad = Regex("رکورد|ضبط|فیلم|ویدیو|نشون|نشان|بفرست|پاک|حذف|کجا|گالری|بازش|باز کن|چند ")
    private val verbs = setOf("بگیر", "بگیری", "بگیرید", "بنداز", "بندازی", "بزن", "بکن", "کن", "میگیری", "بگیرین", "بگیره")
    private val fill = setOf("یه", "یک", "لطفا", "برام", "واسم", "از", "رو", "را", "این", "همین", "صفحه", "عکس", "تصویر", "اسکرین", "شات", "اسکرینشات", "screenshot",
        "screen", "shot", "شوت", "روی", "می", "شه", "میشه", "ببین", "خب", "دیگه", "حالا", "سریع", "بی", "زحمت", "زود")

    /** 2.32.25 §114: sentence punctuation is not a word — the cloud STT ends most commands with «.»/«؟»/«!» (phone 2026-12-23 10:51:23:
     *  «از این صفحه اسکرین‌شات بگیر.» missed this rule on «بگیر.» and went to the model: 2 steps, two HTTP 503, 14.4 s instead of at once) */
    private val punct = Regex("[\\p{P}\\p{S}]")
    private val spaces = Regex("\\s+")

    fun matches(text: String): Boolean {
        val n = FaText.norm(WakeName.stripLead(text)).lowercase().replace("‌", " ").replace(punct, " ").replace(spaces, " ").trim()
        if (n.isBlank() || !noun.containsMatchIn(n) || bad.containsMatchIn(n)) return false
        val w = n.split(' ').filter { it.isNotBlank() }
        if (w.size > 9) return false
        return w.all { it in verbs || it in fill || it.startsWith("اسکرین") }
    }
}

/**
 * (A) ولورا صدای خودش را قطع می‌کرد. لاگ ۱۷:۲۵:۰۵ و ۱۷:۲۶:۳۳: `speak:` و ۲۵۰ میلی‌ثانیه بعد «حرف کاربر» با rms ۹–۱۳ هزار، ref=-1، حالت انرژی —
 * **پیش از** اولین صدای Live (۱۷:۲۵:۰۶٫۲۵ و ۱۷:۲۶:۳۴٫۱۱). تنها صدای آن لحظه صدای امضای «پایان کار» است (`Sounds.done`، ۶۲۰ میلی‌ثانیه،
 * در `onReply` درست پیش از `speak`) که در مرجع barge-in نیست. حالا تا پایان صدای خود ولورا (+ حاشیه) و در ۸۰۰ میلی‌ثانیه‌ی اول حرف
 * بی مرجع زنده، شروع حرف پذیرفته نمی‌شود؛ و اگر حرفِ قطع‌کننده بعداً «پژواک خود ولورا» تشخیص داده شد، جواب دوباره گفته می‌شود.
 */
object SelfSoundHold {
    const val MARGIN_MS = 250L
    const val NO_REF_HOLD_MS = 800L
    /** کمتر از این سهم پخش شده بود ⇒ کل جواب دوباره، وگرنه فقط بقیه‌اش */
    const val REPLAY_WHOLE_BELOW = 0.35

    fun hold(now: Long, ownSoundUntil: Long, speaking: Boolean, speakStartedAt: Long, ref: Double): Boolean {
        if (ownSoundUntil > 0 && now < ownSoundUntil + MARGIN_MS) return true
        if (speaking && ref < 0 && speakStartedAt > 0 && now - speakStartedAt < NO_REF_HOLD_MS) return true
        return false
    }

    fun replayText(reply: String, unspoken: String?, fraction: Double): String? {
        if (reply.isBlank()) return null
        if (fraction < REPLAY_WHOLE_BELOW || unspoken.isNullOrBlank()) return reply
        return unspoken
    }
}

/**
 * (C) جواب «من می‌تونم کارهای زیادی انجام بدم… هر چی لازم داری بگو» بعد از یک برداشت اشتباه. هیچ‌وقت فهرست توانایی‌ها مگر وقتی
 * کاربر پرسیده «چه کارایی می‌تونی بکنی». جواب این‌طوری با یک سؤال کوتاه و مشخص عوض می‌شود.
 */
object CapabilityGuard {
    private val listCues = listOf("کارهای زیادی انجام بدم", "کارای زیادی انجام بدم", "کارهای زیادی می‌تونم", "کارای زیادی میتونم", "کارای زیادی می‌تونم",
        "هر چی لازم داری بگو", "هرچی لازم داری بگو", "چه کمکی از دستم برمیاد", "توانایی‌های من", "قابلیت‌های من")
    private val askCaps = Regex("چه کار(ها|ا)یی (می ?تونی|بلدی)|چیکار (می ?تونی|بلدی)|چی (بلدی|کار می ?تونی)|قابلیت|توانایی|چه کمکی (می ?تونی|از دستت)")

    fun isCapabilityList(reply: String): Boolean {
        val r = FaText.norm(reply).replace("‌", "")
        return listCues.any { r.contains(FaText.norm(it).replace("‌", "")) }
    }

    fun userAskedCapabilities(user: String): Boolean = askCaps.containsMatchIn(FaText.norm(user).replace("‌", " "))

    /** جایگزین (متن، گفتار) یا null اگر جواب درست است */
    fun replace(reply: String, user: String, afterCorrection: Boolean): Pair<String, String>? {
        if (!isCapabilityList(reply) || userAskedCapabilities(user)) return null
        return if (afterCorrection) "ببخشید، اشتباه فهمیدم. دقیقا چی می‌خواستی؟" to "ببخشید، اشتباه فهمیدم. دقیقا چی می‌خواستی؟"
        else "دقیقا چی کار برات انجام بدم؟" to "دقیقا چی کار برات انجام بدم؟"
    }
}

/**
 * (wake) سطح صدای هر جمله‌ی Vosk (برای «عیب‌یابی صدا»: نشنیدن به‌خاطر آرام/بلند/بریده یا بد شنیدن اسم) و بهره‌ی ملایم برای صدای آرام.
 * بهره ثابت برای هر جمله (از سطح جمله‌های قبلی)، فقط وقتی صدای گفتار زیر [QUIET_DBFS] است، سقف [MAX_GAIN_DB] با محدودکننده.
 */
object WakeLevel {
    const val QUIET_DBFS = -32.0
    const val TARGET_DBFS = -24.0
    const val MAX_GAIN_DB = 12.0
    const val CLIP_ABS = 32000

    class Segment {
        private val levels = ArrayList<Double>()
        var peak = 0
            private set
        var clipped = 0
            private set
        var samples = 0
            private set
        fun feed(buf: ShortArray, n: Int) {
            var sum = 0.0
            for (i in 0 until n) { val v = buf[i].toInt(); sum += v.toDouble() * v; val a = kotlin.math.abs(v); if (a > peak) peak = a; if (a >= CLIP_ABS) clipped++ }
            samples += n
            if (n > 0) { levels.add(kotlin.math.sqrt(sum / n)); if (levels.size > 300) levels.removeAt(0) }
        }
        /** سطح گفتار: RMS بلندترین ۳۰٪ قاب‌ها */
        fun voicedDbfs(): Double {
            if (levels.isEmpty()) return -120.0
            val s = levels.sortedDescending()
            val k = maxOf(1, s.size * 3 / 10)
            val r = kotlin.math.sqrt(s.take(k).sumOf { it * it } / k)
            return SoftAgc.dbfs(r)
        }
        fun clipPct(): Double = if (samples == 0) 0.0 else clipped * 100.0 / samples
        fun reset() { levels.clear(); peak = 0; clipped = 0; samples = 0 }
        fun describe(gainDb: Double): String = "voiced ${"%.1f".format(java.util.Locale.US, voicedDbfs())} dBFS, peak ${"%.1f".format(java.util.Locale.US, SoftAgc.dbfs(peak.toDouble()))} dBFS, clipped ${"%.2f".format(java.util.Locale.US, clipPct())}%" +
            (if (gainDb > 0.05) ", vosk gain +${"%.1f".format(java.util.Locale.US, gainDb)}dB" else "")
    }

    /** بهره برای جمله‌ی بعد از سطح گفتار جمله‌های اخیر (میانه) */
    fun gainDb(recentVoicedDbfs: List<Double>): Double {
        val xs = recentVoicedDbfs.filter { it > -70 }
        if (xs.size < 2) return 0.0
        val med = xs.sorted()[xs.size / 2]
        if (med >= QUIET_DBFS) return 0.0
        return (TARGET_DBFS - med).coerceIn(0.0, MAX_GAIN_DB)
    }

    fun apply(buf: ShortArray, n: Int, gainDb: Double, out: ShortArray): ShortArray {
        if (gainDb <= 0.05) { System.arraycopy(buf, 0, out, 0, n); return out }
        val g = SoftAgc.fromDb(gainDb)
        for (i in 0 until n) out[i] = SoftAgc.limit(buf[i] * g).toInt().coerceIn(-32768, 32767).toShort()
        return out
    }

    /** خط «عیب‌یابی صدا» برای جمله‌ای که اسم در آن نبود: ۵ حدس اول (هر کدام ۴۰ نویسه) */
    fun guesses(alts: List<Pair<String, Double>>, k: Int = 5): String =
        alts.take(k).joinToString(" | ") { "«${it.first.take(40)}»" }

    /**
     * کف نویز برای آستانه‌ی ضبط دستور بعد از اسم. لاگ ۱۷:۱۹:۳۶: thr=1016 (= ۲٫۵ × صدک ۲۵ سه ثانیه‌ی آخر که خودش حرف بود) ⇒ دستورِ آرام بعد از
     * اسم «سکوت» حساب می‌شد (*فرضیه*). حالا کمینه‌ی آن و کف بلندمدت (صدک ۱۰ پانزده ثانیه‌ی اخیر).
     */
    fun noiseFloor(shortP25: Double, longP10: Double?): Double =
        if (longP10 == null || longP10 <= 0) shortP25 else minOf(shortP25, maxOf(longP10, 20.0))
}

/** (B) چه کسی «توقف» زد: هر مسیر رابط کاربری نام خودش را می‌دهد؛ لاگ با وضعیت لحظه */
object StopTrace {
    fun line(source: String, running: Boolean, sessionActive: Boolean, speaking: Boolean, stage: String, queued: Int, request: String): String =
        "stopAgent from $source (task running=$running, session=$sessionActive, speaking=$speaking, voice=$stage, queue=$queued, request=«${request.take(60)}»)"
}

/** (#۵) خط متن نهایی هر نوبت (۸۰ نویسه، یک خط) */
object TurnText {
    fun clip(t: String, n: Int = 80): String = t.replace('\n', ' ').trim().let { if (it.length > n) it.take(n) + "…" else it }
}
