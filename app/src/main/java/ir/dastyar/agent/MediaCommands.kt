package ir.dastyar.agent

/**
 * 2.17 — فرمان‌های سریع پخش که بدون Gemini اجرا می‌شوند («بعدی»، «قبلی»، «قطع کن»، «پخش کن»، «صدا رو زیاد/کم کن»).
 * منطق خالص با تست واحد. فقط جمله‌های کوتاهی که «همه‌ی» کلمه‌هایشان مربوط به پخش است فرمان حساب می‌شوند؛
 * پس «پیام بعدی رو بخون» یا «قطع کن تماسو» به مدل می‌رود، نه به پخش‌کننده.
 */
object MediaCommands {
    enum class Cmd(val action: String, val label: String) {
        NEXT("next", "آهنگ بعدی"), PREVIOUS("previous", "آهنگ قبلی"), PAUSE("pause", "پخش متوقف شد"),
        PLAY("play", "پخش ادامه پیدا کرد"), VOLUME_UP("volume_up", "صدا زیاد شد"), VOLUME_DOWN("volume_down", "صدا کم شد")
    }

    /** کلمه‌هایی که کنار فرمان معنی را عوض نمی‌کنند */
    private val filler = setOf(
        "برو", "بزن", "بذار", "بزار", "بریم", "اهنگ", "آهنگ", "اهنگو", "آهنگو", "موزیک", "موزیکو", "موسیقی", "ترک", "ترکو", "رو", "را", "و", "یه", "یک",
        "لطفا", "دیگه", "خب", "کن", "بکن", "شو", "اینو", "این", "اون", "اونو", "پخش", "اهنگه", "آهنگه", "عزیزم", "جان", "سریع", "فقط", "هم",
        "صدا", "صداشو", "صدای", "صدارو", "ولوم", "ولومو", "یکم", "یکمی", "کمی", "یه کم", "خیلی", "بیشتر", "please", "song", "track", "music", "the", "to"
    )

    private val nextW = setOf("بعدی", "بعدیو", "بعدیه", "بعدیرو", "next", "skip", "اسکیپ", "رد", "ردش", "عوضش", "عوض")
    private val prevW = setOf("قبلی", "قبلیو", "قبلیرو", "previous", "back", "عقبی")
    private val pausePhrases = listOf("قطع کن", "قطعش کن", "قطعش", "استپ", "استاپ", "استپ کن", "نگه دار", "نگهش دار", "نگهدار", "مکث", "مکث کن", "پاز", "پاز کن",
        "pause", "stop", "خاموشش کن", "ساکتش کن", "بسه دیگه اهنگ", "وایسا")
    private val playPhrases = listOf("پخش کن", "پخشش کن", "پلی کن", "پلیش کن", "play", "ادامه پخش", "پخش رو ادامه بده", "دوباره پخش کن")
    private val upW = setOf("زیاد", "زیادش", "زیادتر", "بلند", "بلندش", "بلندتر", "بالا", "بالاتر", "up", "louder")
    private val downW = setOf("کم", "کمش", "کمتر", "یواش", "یواشش", "یواشتر", "پایین", "پایینتر", "آروم", "اروم", "آرومتر", "ارومتر", "آهسته", "اهسته", "آهستهتر", "down", "quieter")

    private fun words(n: String) = n.split(' ').filter { it.isNotBlank() }

    fun parse(text: String): Cmd? {
        val n = (" " + VoiceText.normFa(text) + " ").replace(" یه کم ", " یکم ").replace(" یک کم ", " یکم ").trim()
        if (n.isBlank()) return null
        val w = words(n)
        if (w.size > 6) return null
        fun rest(used: Set<String>) = w.filter { it !in used && it !in filler }
        // صدا
        val isVol = w.any { it in setOf("صدا", "صداشو", "صدای", "صدارو", "ولوم", "ولومو") } || w.any { it in setOf("بلندتر", "یواشتر", "آرومتر", "ارومتر", "louder", "quieter") }
        if (isVol) {
            val up = w.any { it in upW }; val down = w.any { it in downW }
            if (up != down && rest(upW + downW).isEmpty()) return if (up) Cmd.VOLUME_UP else Cmd.VOLUME_DOWN
            return null
        }
        if (w.any { it in nextW } && rest(nextW).isEmpty()) return Cmd.NEXT
        if (w.any { it in prevW } && rest(prevW).isEmpty()) return Cmd.PREVIOUS
        fun phraseHit(list: List<String>): Boolean = list.any { p ->
            val pn = VoiceText.normFa(p)
            if (!(" $n ").contains(" $pn ")) return@any false
            val left = (" $n ").replace(" $pn ", " ").trim()
            words(left).all { it in filler }
        }
        if (phraseHit(pausePhrases)) return Cmd.PAUSE
        if (phraseHit(playPhrases)) return Cmd.PLAY
        return null
    }

    /**
     * فرمان را محلی اجرا کنیم؟ توقف/بعدی/قبلی/صدا فقط وقتی موزیک در حال پخش است یا تازه (≤ ۱۰ دقیقه) پخش می‌شد؛
     * «پخش کن» فقط وقتی تازه پخشی بوده (وگرنه «پخش کن» بدون مفعول به مدل می‌رود تا بپرسد چه چیزی).
     * وقتی ولورا منتظر جواب سؤال است، هیچ‌وقت (جواب سؤال بر فرمان پخش مقدم است).
     */
    fun shouldHandleLocally(cmd: Cmd?, musicActive: Boolean, msSinceMedia: Long, pendingQuestion: Boolean): Boolean {
        if (cmd == null || pendingQuestion) return false
        val recent = msSinceMedia in 0..10 * 60_000L
        return when (cmd) {
            Cmd.PLAY -> recent || musicActive
            else -> musicActive || recent
        }
    }
}

/**
 * 2.17 — ریشه‌ی «بعد از پخش آهنگ دیگه صدامو نمی‌شنوه / «سارا برو بعدی» کاری نمی‌کنه» (منطق خالص، با تست):
 *  1. Vosk فقط «نتیجه‌ی نهایی» جمله را بررسی می‌کرد. نتیجه‌ی نهایی وقتی می‌آید که سکوتی بعد از جمله باشد؛
 *     روی موزیکِ پیوسته سکوتی نیست، پس جمله هیچ‌وقت تمام نمی‌شد و اسم هرگز شناخته نمی‌شد.
 *     حالا وقتی موزیک پخش می‌شود، «نتیجه‌ی ناتمام» (partial) هم هر ۳۰۰ میلی‌ثانیه با همان تطبیق کلمه‌ی کامل بررسی می‌شود
 *     (تأیید دوم آنلاین بیدارباش سر جایش است) و تشخیص‌گر هر ۸ ثانیه بی‌نتیجه از نو شروع می‌شود.
 *  2. آستانه‌ی ضبط دستور بعد از اسم ۲٫۵ برابر سطح صدای اطراف بود و صدای آهنگ همان «اطراف» حساب می‌شد؛
 *     حالا لحظه‌ی بیدار شدن موزیک «آرام» می‌شود (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK) و بعد از کار برمی‌گردد.
 *  3. هیچ شرطی «موزیک در حال پخش است» را مانع گوش دادن نمی‌کند ([decide]).
 */
object WakeArm {
    data class State(
        val serviceRunning: Boolean, val alreadyListening: Boolean, val screenOn: Boolean, val listenScreenOff: Boolean,
        val inCall: Boolean, val callAware: Boolean, val sessionOrTask: Boolean, val assistantSpeaking: Boolean, val musicActive: Boolean
    )

    enum class Decision { LISTEN, SKIP, RETRY_SOON }

    fun decide(s: State): Decision = when {
        !s.serviceRunning || s.alreadyListening -> Decision.SKIP
        !s.listenScreenOff && !s.screenOn -> Decision.SKIP
        s.callAware && s.inCall -> Decision.SKIP
        s.sessionOrTask -> Decision.SKIP
        s.assistantSpeaking -> Decision.RETRY_SOON
        // موزیکِ در حال پخش عمداً هیچ اثری ندارد: باید بشود وسط آهنگ صدا زد
        else -> Decision.LISTEN
    }

    /** وقتی موزیک پخش می‌شود نتیجه‌ی ناتمام Vosk هم بررسی می‌شود (هر [PARTIAL_EVERY_FRAMES] قاب ۱۰۰ میلی‌ثانیه‌ای). */
    fun checkPartial(musicActive: Boolean, frame: Int): Boolean = musicActive && frame % PARTIAL_EVERY_FRAMES == 0
    const val PARTIAL_EVERY_FRAMES = 3

    /** روی موزیک پیوسته، جمله‌ای که بیش از این طول بکشد (بدون نتیجه‌ی نهایی) از نو شروع می‌شود. */
    fun shouldResetUtterance(musicActive: Boolean, utterFrames: Int): Boolean = musicActive && utterFrames >= 80

    /** چند قاب از صدای قبل از اسم برای رونویسی نگه داشته شود (روی موزیک کوتاه، تا متن آهنگ رونویسی نشود). */
    fun leadFrames(musicActive: Boolean): Int = if (musicActive) 30 else 150
}
