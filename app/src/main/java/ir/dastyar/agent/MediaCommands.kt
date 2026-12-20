package ir.dastyar.agent

/**
 * فرمان‌های سریع پخش که بدون Gemini اجرا می‌شوند («بعدی»، «قبلی»، «قطع کن»، «پخش کن»، «صدا رو زیاد/کم کن»).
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
        "صدا", "صداشو", "صدای", "صدارو", "ولوم", "ولومو", "یکم", "یکمی", "کمی", "یه کم", "خیلی", "بیشتر", "please", "song", "track", "music", "the", "to",
        "بیار", "بیارش", "ببر", "ببرش", "بده", "کنش", "بکنش", "برام", "واسم", "الان", "همین", "ولورا"
    )

    private val nextW = setOf("بعدی", "بعدیو", "بعدیه", "بعدیرو", "بعدیش", "بعدیشو", "next", "skip", "اسکیپ", "رد", "ردش", "عوضش", "عوض")
    /** «یه آهنگ دیگه»، «یکی دیگه»، «یه چیز دیگه بذار» = بعدی */
    private val otherW = setOf("دیگه", "دیگر", "دیگهای", "دیگری")
    private val otherObj = setOf("یکی", "چیز", "چیزی", "اهنگ", "آهنگ", "موزیک", "ترک")
    private val prevW = setOf("قبلی", "قبلیو", "قبلیرو", "previous", "back", "عقبی")
    private val pausePhrases = listOf("قطع کن", "قطعش کن", "قطعش", "استپ", "استاپ", "استپ کن", "نگه دار", "نگهش دار", "نگهدار", "مکث", "مکث کن", "پاز", "پاز کن",
        "pause", "stop", "خاموشش کن", "ساکتش کن", "بسه دیگه اهنگ", "وایسا",
        "بسه", "خاموش کن", "متوقف کن", "متوقفش کن", "استپش کن", "قطع", "خفش کن", "ساکت کن")
    private val playPhrases = listOf("پخش کن", "پخشش کن", "پلی کن", "پلیش کن", "play", "ادامه پخش", "پخش رو ادامه بده", "دوباره پخش کن")
    private val upW = setOf("زیاد", "زیادش", "زیادتر", "زیادترش", "بلند", "بلندش", "بلندتر", "بلندترش", "بالا", "بالاتر", "up", "louder")
    private val downW = setOf("کم", "کمش", "کمتر", "کمترش", "یواش", "یواشش", "یواشتر", "یواشترش", "پایین", "پایینتر", "آروم", "اروم", "آرومتر", "ارومتر", "آرومترش", "ارومترش", "آهسته", "اهسته", "آهستهتر", "down", "quieter")

    private fun words(n: String) = n.split(' ').filter { it.isNotBlank() }

    fun parse(text0: String): Cmd? {
        // ۲.۳۲.۱۱ §23 (CommandClause): چند جمله ⇒ فرمان فقط از جمله‌ی آخر («متوجه شدی چیکار کنی؟ آهنگ قبلی رو بذار.»)
        val text = CommandClause.of(text0)
        // ۲.۳۲.۷ قانون ۴: جمله‌ی منفی/لغو هرگز فرمان پخش محلی نیست
        if (CancelRule.blocksLocal(text)) return null
        val n = (" " + VoiceText.normFa(text) + " ").replace(" یه کم ", " یکم ").replace(" یک کم ", " یکم ").trim()
        if (n.isBlank()) return null
        val w = words(n)
        if (w.size > 6) return null
        fun rest(used: Set<String>) = w.filter { it !in used && it !in filler && !WakeName.isName(it) }
        // صدا
        val isVol = w.any { it in setOf("صدا", "صداشو", "صدای", "صدارو", "ولوم", "ولومو") } || w.any { it in setOf("بلندتر", "یواشتر", "آرومتر", "ارومتر", "louder", "quieter") }
        if (isVol) {
            val up = w.any { it in upW }; val down = w.any { it in downW }
            if (up != down && rest(upW + downW).isEmpty()) return if (up) Cmd.VOLUME_UP else Cmd.VOLUME_DOWN
            return null
        }
        if (w.any { it in nextW } && rest(nextW).isEmpty()) return Cmd.NEXT
        if (w.any { it in prevW } && rest(prevW).isEmpty()) return Cmd.PREVIOUS
        if (w.any { it in otherW } && w.any { it in otherObj } && rest(otherW + otherObj).isEmpty()) return Cmd.NEXT
        fun phraseHit(list: List<String>): Boolean = list.any { p ->
            val pn = VoiceText.normFa(p)
            if (!(" $n ").contains(" $pn ")) return@any false
            val left = (" $n ").replace(" $pn ", " ").trim()
            words(left).all { it in filler || WakeName.isName(it) }
        }
        if (phraseHit(pausePhrases)) return Cmd.PAUSE
        if (phraseHit(playPhrases)) return Cmd.PLAY
        return null
    }

    private val songVerbsStrong = listOf("پخش کن", "پخشش کن", "پلی کن", "پلیش کن", "play")
    private val songVerbsSoft = listOf("بذار", "بزار", "بذارش", "بزارش", "بزن", "بخون", "بخونه")
    private val songNoun = setOf("آهنگ", "اهنگ", "آهنگو", "اهنگو", "آهنگای", "اهنگای", "آهنگهای", "اهنگهای", "موزیک", "موزیکو", "موسیقی", "ترک", "ترانه", "song", "music")
    private val songDrop = setOf("رو", "را", "یه", "یک", "از", "لطفا", "برام", "واسم", "برامون", "یکی", "ولورا", "حالا", "دیگه", "یدونه") + songNoun
    /** چیزهایی که «پخش کن» درباره‌شان آهنگ نیست (ویدیو، پیام صوتی…) یا کار دیگری است */
    private val notSong = setOf("ویدیو", "ویدئو", "فیلم", "کلیپ", "سریال", "قسمت", "یوتیوب", "پیام", "ویس", "صوتی", "پادکست", "زنگ", "آلارم", "الارم", "هشدار", "تایمر", "ساعت",
        "تماس", "عکس", "video", "voice", "message", "اینستاگرام", "نتفلیکس")

    /**
     * «آهنگ شادمهر رو پخش کن»، «بذار آهنگ گوگوش»، «یه آهنگ از ابی بذار»، «سیاوش قمیشی رو پلی کن» → اسم آهنگ/خواننده.
     * با «بذار/بزن» فقط وقتی کلمه‌ی آهنگ/موزیک هم هست (تا «زنگ بذار» آهنگ حساب نشود). null یعنی درخواست آهنگ تازه نیست.
     */
    fun parseSong(text0: String): String? {
        // ۲.۳۲.۱۱ §23: اسم آهنگ هرگز از چند جمله ساخته نمی‌شود (لاگ ۲.۳۲.۱۰ ۲۳:۴۶:۲۱: «متوجه شدی چیکار کنی قبلی» ⇒ NOT_FOUND)
        val text = CommandClause.of(text0)
        if (CancelRule.blocksLocal(text)) return null
        val n = VoiceText.normFa(text)
        if (n.isBlank() || parse(text) != null) return null
        val w = words(n)
        if (w.size > 9 || w.any { it in notSong }) return null
        val padded = " $n "
        val strong = songVerbsStrong.firstOrNull { padded.contains(" ${VoiceText.normFa(it)} ") }
        val soft = if (strong == null) songVerbsSoft.firstOrNull { padded.contains(" ${VoiceText.normFa(it)} ") } else null
        val verb = strong ?: soft ?: return null
        if (strong == null && w.none { it in songNoun }) return null
        val left = padded.replaceFirst(" ${VoiceText.normFa(verb)} ", " ")
        val q = words(left).filter { it !in songDrop && !WakeName.isName(it) && it !in setOf("کن", "بکن", "پخش", "پلی") }
        if (q.isEmpty() || q.size > 6) return null
        // «آهنگ بعدی رو بذار» و امثال آن فرمان‌اند، نه اسم آهنگ
        if (q.all { it in nextW || it in prevW || it in otherW || it in filler }) return null
        return q.joinToString(" ")
    }

    /** آهنگ تازه را بدون مدل (Gemini) پخش کنیم؟ فقط وقتی موزیک پخش می‌شود یا تازه (≤ ۱۰ دقیقه) پخش می‌شد و سؤالی در انتظار نیست. */
    fun shouldPlaySongLocally(musicActive: Boolean, msSinceMedia: Long, pendingQuestion: Boolean): Boolean =
        !pendingQuestion && (musicActive || msSinceMedia in 0..10 * 60_000L)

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
 * بیدارباش و گوش دادن وسط پخش موزیک (منطق خالص، با تست):
 *  1. نتیجه‌ی نهایی Vosk به سکوت بعد از جمله نیاز دارد و روی موزیکِ پیوسته سکوتی نیست.
 *     وقتی موزیک پخش می‌شود، «نتیجه‌ی ناتمام» (partial) هم هر ۳۰۰ میلی‌ثانیه با همان تطبیق کلمه‌ی کامل بررسی می‌شود
 *     (تأیید دوم آنلاین بیدارباش سر جایش است) و تشخیص‌گر هر ۸ ثانیه بی‌نتیجه از نو شروع می‌شود.
 *  2. آستانه‌ی ضبط دستور نسبت به صدای اطراف است و صدای آهنگ جزو «اطراف» حساب می‌شود؛
 *     پس لحظه‌ی بیدار شدن موزیک «آرام» می‌شود (AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK) و بعد از کار برمی‌گردد.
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
    /** روی پخش، نتیجه‌ی ناتمام هر قاب (۱۰۰ میلی‌ثانیه) بررسی می‌شود؛ اسم کوتاه بین دو بررسیِ ۳۰۰ میلی‌ثانیه‌ای گم می‌شد */
    const val PARTIAL_EVERY_FRAMES = 1

    /** حساسیت مرحله‌ی ۱ روی پخش (موزیک/ویدیوی هر اپی): یک پله بیشتر، چون حدس‌های Vosk روی صدای پخش امتیاز پایین‌تری دارند. مرحله‌ی ۲ (متن دقیق) همان می‌ماند. */
    fun sensitivity(base: Int, playback: Boolean): Int = if (playback) (base.coerceIn(0, 100) + PLAYBACK_BOOST).coerceAtMost(100) else base.coerceIn(0, 100)
    const val PLAYBACK_BOOST = 20

    /** میکروفون فقط سکوت مطلق می‌دهد (اندروید ضبط پس‌زمینه را بی‌صدا کرده یا اپ دیگری میکروفون را گرفته): بعد از این‌همه قاب گزارش و راه‌اندازی دوباره */
    const val SILENT_FRAMES_LIMIT = 100
    fun isDigitalSilence(rms: Double): Boolean = rms < 1.0

    /**
     * روی موزیک پیوسته، جمله‌ای که بیش از این طول بکشد (بدون نتیجه‌ی نهایی) از نو شروع می‌شود (۸ ثانیه).
     * وقتی AEC خود ولورا پژواک آهنگ را کم کرده، سکوت بین جمله‌ها برمی‌گردد و Vosk خودش جمله را می‌بندد؛ پس ۱۵ ثانیه.
     * بعد از هر شروع دوباره، ثانیه‌ی آخر دوباره به تشخیص‌گر داده می‌شود ([REFEED_FRAMES]) تا اسمی که روی مرز بود گم نشود.
     */
    fun shouldResetUtterance(musicActive: Boolean, utterFrames: Int, aecClean: Boolean = false): Boolean =
        musicActive && utterFrames >= (if (aecClean) 150 else 80)
    const val REFEED_FRAMES = 10

    /** چند قاب از صدای قبل از اسم برای رونویسی نگه داشته شود (روی موزیک کوتاه، تا متن آهنگ رونویسی نشود). */
    fun leadFrames(musicActive: Boolean): Int = if (musicActive) 30 else 150
}


/**
 * حالت صدای گوشی کِی «تماس» است (منطق خالص، با تست). زنگ/تماس سلولی/غربالگری همیشه؛ تماس اینترنتی (IN_COMMUNICATION)
 * هم، مگر این‌که درست بعد از شروع ضبط خودِ ولورا (منبع VOICE_COMMUNICATION + AEC) پیش آمده باشد. روی بعضی گوشی‌ها همین
 * ضبط با پخش هم‌زمان موزیک، حالت صدا را IN_COMMUNICATION می‌کند؛ ولورا آن را تماس می‌دید، گفت‌وگو را بی‌صدا می‌بست و
 * بیدارباش را تا «پایان تماس» خاموش نگه می‌داشت.
 */
object AudioModePolicy {
    const val RINGTONE = 1
    const val IN_CALL = 2
    const val IN_COMMUNICATION = 3
    const val CALL_SCREENING = 4
    const val CALL_REDIRECT = 5
    const val COMMUNICATION_REDIRECT = 6
    /** پنجره‌ی «همین ضبط ولورا حالت را عوض کرد» */
    const val OWN_WINDOW_MS = 2500L

    /** @param ownCaptureSince شروع ضبطِ در جریانِ خود ولورا (۰ = ضبطی نیست) */
    fun isCall(mode: Int, modeChangedAt: Long, ownCaptureSince: Long): Boolean = when (mode) {
        RINGTONE, IN_CALL, CALL_SCREENING, CALL_REDIRECT -> true
        IN_COMMUNICATION, COMMUNICATION_REDIRECT ->
            !(ownCaptureSince > 0 && modeChangedAt >= ownCaptureSince - 300 && modeChangedAt - ownCaptureSince <= OWN_WINDOW_MS)
        else -> false
    }

    /** فاصله‌ی مجاز بین پایان یک ضبط ولورا و شروع ضبط بعدی (بیدارباش → نوبت گفت‌وگو) که هنوز «همان ضبط» حساب شود */
    const val HANDOFF_MS = 6000L

    fun isCommunication(mode: Int) = mode == IN_COMMUNICATION || mode == COMMUNICATION_REDIRECT

    /**
     * همان لحظه‌ای که حالت صدا عوض شد تصمیم گرفته می‌شود که این تغییر کارِ خود ولوراست یا نه (و تا تغییر بعدی حالت می‌ماند).
     * قبلاً این تصمیم هر بار از نو با «ضبط فعلی» گرفته می‌شد: با تمام شدن ضبط بیدارباش و شروع ضبط گفت‌وگو (یا وقتی
     * موزیک بیش از ۲٫۵ ثانیه بعد از شروع ضبط پخش می‌شد) همان حالت IN_COMMUNICATION ناگهان «تماس» می‌شد.
     * خود ولورا: ضبطِ ولورا باز است (یا همین الان بسته شد) و تغییر یا درست بعد از شروعش بود یا هم‌زمان با پخش موزیک.
     */
    fun attributeChange(newMode: Int, changedAt: Long, ownActive: Boolean, chainStart: Long, ownEndedAt: Long, mediaPlaying: Boolean): Boolean {
        if (!isCommunication(newMode)) return false
        val ownRecent = ownActive || (ownEndedAt > 0 && changedAt - ownEndedAt in 0..HANDOFF_MS)
        if (!ownRecent) return false
        val nearStart = chainStart > 0 && changedAt >= chainStart - 300 && changedAt - chainStart <= OWN_WINDOW_MS
        return nearStart || mediaPlaying
    }

    /**
     * تماس است؟ زنگ/تماس سلولی/غربالگری همیشه. IN_COMMUNICATION فقط اگر صدای واقعی تماس (USAGE_VOICE_COMMUNICATION) پخش شود
     * یا تغییر حالت کار ولورا نبوده باشد. پخش موزیک هرگز تماس نیست.
     */
    fun isCall(mode: Int, ownAttributed: Boolean, voiceCallAudio: Boolean): Boolean = when (mode) {
        RINGTONE, IN_CALL, CALL_SCREENING, CALL_REDIRECT -> true
        IN_COMMUNICATION, COMMUNICATION_REDIRECT -> voiceCallAudio || !ownAttributed
        else -> false
    }
}
