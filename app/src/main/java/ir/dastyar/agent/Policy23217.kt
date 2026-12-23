package ir.dastyar.agent

/**
 * ۲.۳۲.۱۷ — رفع‌های لاگ کوتاه گوشی «2.32.16»، ۲۰۲۶-۱۲-۲۱ ۱۴:۴۴–۱۴:۴۷ (docs/specs/evidence/device-2.32.16-log.txt، «line N»).
 * هر قانون یک تابع تصمیم دارد (docs/specs/policy-rules.md §90–§98). منطق خالص با تست جدولی `Policy23217Test`.
 */

// ───────────────────────────────── §90 background audio closes the capture only after a voice check says «not the owner»

/**
 * line 33: «background audio kept the mic open (3300ms, voiced=3100ms)» روی حرف پیوسته‌ی خود صاحب گوشی؛ نوبت بعد همان دستور OWNER 0.67
 * (line 45). §83 فقط از سطح صدا تصمیم می‌گرفت (۸۰٪ قاب‌ها بلند و عمق p90/p10 < ۳)؛ حرف پیوسته (و NS گوشی، line 30 ns=true) همین شکل را دارد.
 * قانون: سطح صدا فقط «شاید پس‌زمینه» است. بستن ضبط فقط وقتی سنجش صدا روی همان پنجره (کل پنجره، بی انتخاب قاب گفتار — آهنگ را
 * SpeechSpan اصلاً «گفتار» نمی‌بیند، diag 2.32.15 خط 72/89 «frames=0») امتیاز زیر مرز رد بدهد. امتیاز ≥ مرز رد ⇒ ادامه‌ی گوش دادن و
 * دیگر در این ضبط سنجیده نمی‌شود. سنجش در دسترس نیست (قفل خاموش، موتور Vosk، مدل نیست، دیر شد) ⇒ ادامه (هرگز بستن روی حدس).
 * امنیت تغییری نمی‌کند: نوبت هنوز از OwnerGate می‌گذرد.
 */
object BackgroundClose {
    /** UNSURE (۲.۳۲.۱۹ §101): بین مرز رد و پذیرش — فقط [BackgroundRecheck.voice] آن را می‌دهد */
    enum class Voice { OWNER_LIKE, OTHER, UNKNOWN, UNSURE }
    enum class D { CLOSE, KEEP_LISTENING }
    /** کمترین طول پنجره‌ی سنجیده (ms) تا امتیاز «دیگری» معتبر باشد */
    const val MIN_WINDOW_MS = 2000L
    /** حداکثر صبر برای نتیجه‌ی سنجش (بعدش ادامه) */
    const val PROBE_TIMEOUT_MS = 1500L

    fun voice(score: Double, windowMs: Long, reject: Double, available: Boolean): Voice = when {
        !available || score.isNaN() || reject.isNaN() || windowMs < MIN_WINDOW_MS -> Voice.UNKNOWN
        score < reject -> Voice.OTHER
        else -> Voice.OWNER_LIKE
    }

    fun decide(levelBackground: Boolean, voice: Voice): D = if (levelBackground && voice == Voice.OTHER) D.CLOSE else D.KEEP_LISTENING
}

// ───────────────────────────────── §91 a capture that overlapped Velora's own speech is scored only after it

/**
 * line 14–20: حرفِ وسط کار (duplex، ۱۴:۴۵:۵۸) هنوز ضبط می‌شد که ولورا سؤالش را گفت (line 16، ۱۴:۴۵:۵۹)؛ این ضبط «جواب آره/نه» شد و چون
 * لحظه‌ی تأیید حرف ولورا ساکت بود (bargeIn=false) «تمیز» سنجیده شد ⇒ «other voice (below reject on 91 clean frames)» و گفت‌وگو بی‌صدا تمام شد
 * (line 21). ownAec=false (line 3): صدای خود ولورا در ضبط است. قانون: بازه‌هایی که ولورا در طول ضبط حرف زد از روی ساعت پیدا می‌شود؛ فقط بعد
 * از پایان آخرینش (+ حاشیه‌ی [ClipAudit.MARGIN_MS]) سنجیده می‌شود؛ کم بود ⇒ کل ضبط آلوده (هرگز «صدای دیگر»).
 */
object TtsOverlap {
    /**
     * @param pcmMs طول صدای ضبط، [endAt] لحظه‌ی پایان ضبط (ساعت دیواری)، [spans] بازه‌های حرف زدن ولورا (شروع، پایان؛ پایان ۰ = هنوز).
     * @return میلی‌ثانیه‌ای از ابتدای صدا که بعدش صدای ولورا نیست؛ ۰ = هم‌پوشانی نبود.
     */
    fun cleanFromMs(pcmMs: Long, endAt: Long, spans: List<Pair<Long, Long>>): Long {
        if (pcmMs <= 0) return 0L
        val startAt = endAt - pcmMs
        var last = 0L
        for ((s, e0) in spans) {
            val e = if (e0 <= 0L) endAt else e0
            if (e <= startAt || s >= endAt) continue
            last = maxOf(last, (e - startAt).coerceIn(0L, pcmMs))
        }
        return last
    }
}

// ───────────────────────────────── §92 an ignored answer never ends the conversation silently

/**
 * line 20–21: «yes/no answer IGNORE» و بلافاصله «wake: listening» — گفت‌وگو بی هیچ جمله‌ای تمام شد. قانون: جواب نادیده‌گرفته‌شده به سؤال ولورا
 * (۱) بار اول: سؤال باز می‌ماند و ولورا بی‌صدا دوباره گوش می‌دهد (پنجره‌ی §81 — اگر چیزی نشنید «چیزی نشنیدم.»)؛ (۲) بار دوم: جمله‌ی صادق
 * «صدات رو مطمئن نشناختم؛ انجامش ندادم.» و پایان. هیچ‌کدام اجرا نمی‌کند (امنیت همان).
 */
object AnswerIgnored {
    enum class D { LISTEN_AGAIN, SAY_NOT_DONE }
    fun decide(ignoredBefore: Int): D = if (ignoredBefore <= 0) D.LISTEN_AGAIN else D.SAY_NOT_DONE
}

// ───────────────────────────────── §94 the quick model is hedged early on a different model

/**
 * line 10–15: مسیر سریع «no answer from gemini-3.5-flash-lite after 2804ms → hedged second request» (همان مدل)، بعد 503 و کل گام ۷۰۸۳ms.
 * درخواست دوم به همان مدلِ گرفتار کمکی نمی‌کند. قانون: اگر مدل دیگری در زنجیره‌ی سریع آماده است (خنک‌نشده)، درخواست دوم به آن مدل و زود:
 * صدک ۷۵ زمان همین مدل + ۲۰۰ms، بین [MIN_MS] و [MAX_MS]؛ خطای زودِ مدل اول (5xx/429) ⇒ همان لحظه. اولین جواب درست برنده و دیگری لغو.
 * بی مدل دیگر ⇒ رفتار قبلی (همان مدل، کلاینت جدا).
 */
object QuickHedge {
    const val MIN_MS = 1200L
    const val MAX_MS = 2000L
    const val MARGIN_MS = 200L
    fun at(p75Ms: Long?): Long = ((p75Ms ?: MIN_MS) + MARGIN_MS).coerceIn(MIN_MS, MAX_MS)
    /** مدل دوم: اولین مدل دیگر زنجیره که خنک‌شده نیست؛ null = هیچ */
    fun second(models: List<String>, primary: String, cooling: Set<String>): String? = models.firstOrNull { it != primary && it !in cooling }
}

// ───────────────────────────────── §95 the live transcript is the turn's text when it is final and safe

/**
 * line 18: «stt 5375ms (2020ms audio)»، line 43/59/67: ۱٫۷–۲٫۲ ثانیه؛ هم‌زمان رونویسی زنده‌ی همان صدا (gemini transcribe-live) در جریان است
 * (line 31/42/58/66: اتصالش ۶۵۰–۸۶۰ms بعد از شروع ضبط آماده). قانون: رونویسی ابری و انتظار برای نتیجه‌ی نهایی رونویسی زنده هم‌زمان؛ اگر
 * متن زنده زودتر نهایی شد و [accept] آن را امن دانست، همان متن نوبت است و رونویسی ابری لغو (فقط پشتیبان). هرگز برای: نوبت تأیید اسم
 * بیدارباش، صدای آلوده، متن لاتین، و دستورهایی که اسم/عدد دقیق لازم دارند (تماس، پیام، پرداخت، حذف، نصب — واژه‌نامه‌ی مخاطبین فقط در رونویسی
 * با زمینه است). §7 (FinalTranscript) همچنان روی همان متن اجرا می‌شود.
 */
/** ۲.۳۲.۱۹: دیگر رونویسی ابری را لغو نمی‌کند؛ فقط مرزهای امنیِ متن جایگزین برای §100 (CloudWins) */
object LiveFirst {
    enum class D { USE_LIVE, WAIT_STT }
    private val precise = Regex("(زنگ|تماس|شماره|پیام|پیامک|اس ?ام ?اس|بنویس|بفرست|ارسال|واتس ?اپ|تلگرام|ایتا|روبیکا|کارت|پرداخت|واریز|انتقال|پول|تومن|تومان|ریال|حذف|پاک|نصب|رمز|قفل|[0-9۰-۹])")
    private val latin = Regex("[A-Za-z]")

    fun decide(text: String?, final: Boolean, verifyWake: Boolean, contaminated: Boolean, wake: String = ""): Pair<D, String> {
        val t = text?.trim().orEmpty()
        val body = if (wake.isBlank()) t else try { NameOnly.stripAll(t, wake).trim() } catch (_: Throwable) { t }
        return when {
            verifyWake -> D.WAIT_STT to "wake turn needs the name check"
            contaminated -> D.WAIT_STT to "contaminated audio"
            !final -> D.WAIT_STT to "live transcript not final"
            t.isBlank() -> D.WAIT_STT to "no live text"
            // فقط اسم (line 59–61: اسمِ وسط گفت‌وگو ۲٫۷ ثانیه منتظر رونویسی ماند): چیزی اجرا نمی‌شود، همان «بله؟»
            body.isBlank() -> D.USE_LIVE to "name only"
            latin.containsMatchIn(body) -> D.WAIT_STT to "latin in the live text"
            precise.containsMatchIn(VoiceText.normFa(body)) -> D.WAIT_STT to "needs exact names/numbers"
            else -> D.USE_LIVE to "final, safe"
        }
    }
}

// ───────────────────────────────── §96 one capture profile for every turn

/**
 * line 30: «capture: VOICE_RECOGNITION aec=true ns=true agc=false» در برابر ns=false در همه‌ی ضبط‌های دیگر (line 41، 57، 65، 77) و بیدارباش
 * (line 3). §76 (NsChoice) NS گوشی را بسته به کف نویز نوبت قبل روشن می‌کرد؛ همان ضبطِ ns=true همان است که §83 روی حرف صاحب گوشی بسته شد
 * (line 33). قانون: یک نمایه برای ضبط نوبت روی VOICE_RECOGNITION/MIC: AEC گوشی روشن، NS و AGC گوشی خاموش (مثل بیدارباش)؛ بلندی با بهره‌ی
 * نرم‌افزاری (SoftAgc) فقط برای رونویسی/متن زنده درست می‌شود، صدای سنجش صدا دست‌نخورده می‌ماند. VOICE_COMMUNICATION پردازش خودش را دارد.
 */
object CaptureProfile {
    data class Fx(val aec: Boolean, val ns: Boolean, val agc: Boolean)
    fun forTurn(voiceCommunication: Boolean, ownAec: Boolean): Fx = when {
        voiceCommunication -> Fx(aec = true, ns = true, agc = true)
        // AEC گوشی همیشه (مثل ۲.۳۲.۱۶؛ با AEC خود ولورا هم)؛ [ownAec] فقط برای لاگ/خوانایی
        else -> Fx(aec = true, ns = false, agc = false)
    }
}

/**
 * §96: بهره‌ی نرم‌افزاری پیوسته برای متن زنده (قاب‌های ۲۰ میلی‌ثانیه‌ای): هدف −۲۰ dBFS برای قاب‌های گفتار، حداکثر +۱۸ dB، تغییر آرام
 * (حمله ۶ dB/قاب پایین، رهایی ۰٫۵ dB/قاب بالا) و محدودکننده‌ی نرم. فقط روی کپیِ صدایی که به رونویسی زنده می‌رود.
 */
class StreamGain {
    private var gainDb = 0.0
    fun process(pcm: ShortArray): ShortArray {
        if (pcm.isEmpty()) return pcm
        var s = 0.0; for (v in pcm) s += v.toDouble() * v
        val rms = kotlin.math.sqrt(s / pcm.size)
        if (rms >= SoftAgc.MIN_VOICED_RMS * 2) {
            val want = (SoftAgc.TARGET_DBFS - SoftAgc.dbfs(rms)).coerceIn(0.0, SoftAgc.MAX_GAIN_DB)
            gainDb = if (want < gainDb) maxOf(want, gainDb - 6.0) else minOf(want, gainDb + 0.5)
        }
        val g = SoftAgc.fromDb(gainDb)
        val lim = SoftAgc.fromDb(SoftAgc.LIMIT_DBFS) * 32767.0
        return ShortArray(pcm.size) { i ->
            val x = pcm[i] * g
            val y = if (kotlin.math.abs(x) <= lim) x else kotlin.math.sign(x) * (lim + (32767.0 - lim) * kotlin.math.tanh((kotlin.math.abs(x) - lim) / (32767.0 - lim)))
            y.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
    }
    val currentDb get() = gainDb

    companion object {
        /** PCM ۱۶ بیتی little-endian → همان قالب، با بهره */
        fun bytes(g: StreamGain, b: ByteArray): ByteArray {
            val n = b.size / 2
            val x = ShortArray(n) { i -> ((b[2 * i].toInt() and 0xff) or (b[2 * i + 1].toInt() shl 8)).toShort() }
            val y = g.process(x)
            val out = ByteArray(n * 2)
            for (i in 0 until n) { out[2 * i] = (y[i].toInt() and 0xff).toByte(); out[2 * i + 1] = (y[i].toInt() shr 8).toByte() }
            return out
        }
    }
}

// ───────────────────────────────── §97 the settings footer (version line) never overlaps content

/**
 * درخواست صاحب پروژه (۱۴:۵۰): «یه جایی که توی تنظیماته داره شماره نسخه رو میگه، شماره نسخه با متن‌ها روی هم افتاده». پانویس صفحه‌ی اصلی
 * تنظیمات («ولورا ۲.۳۲.۱۶، نسخه‌ی شخصی»)، بخش‌ها و منوی ≡ در جای ثابت ته صفحه کشیده می‌شد؛ وقتی محتوا از صفحه بلندتر بود (۸ بخش در صفحه‌ی
 * اصلی، یا ردیف تازه‌ی «گفت‌وگوهای قبلی» در منو، صفحه‌ی کوتاه/اندازه‌ی نمایش بزرگ) کارت آخر زیر آن می‌رفت و با اسکرول، پانویس روی کارت‌ها
 * می‌آمد. قانون: پانویس جای ثابتش را دارد مگر محتوا به آن برسد؛ آن‌وقت بعد از محتوا (با فاصله) و جزو طول اسکرول.
 */
object FooterPlace {
    /** مرکز عمودی پانویس: [fixedY] جای همیشگی، [contentBottom] پایین آخرین کارت، [gap] فاصله‌ی لازم تا مرکز متن */
    fun y(fixedY: Float, contentBottom: Float, gap: Float): Float = maxOf(fixedY, contentBottom + gap)
    /** طول اسکرول لازم (۰ = جا می‌شود) */
    fun contentHeight(footerY: Float, fixedY: Float, below: Float): Float = if (footerY > fixedY) footerY + below else 0f
}
