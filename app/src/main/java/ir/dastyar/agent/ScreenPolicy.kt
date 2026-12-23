package ir.dastyar.agent

/**
 * «حرکت اشتباه»: قانون‌های خالص (بدون اندروید، با تست واحد) برای دیدن صفحه و تپ دقیق‌تر.
 */

/** تپ روی متنِ غیرقابل‌کلیک: تا کجا والدِ قابل‌کلیک پذیرفته شود. */
object TapTarget {
    /** حداکثر سطح بالا رفتن از المان (۰ = خودش). */
    const val MAX_DEPTH = 3
    /** والد حداکثر چند برابر مساحت خود المان باشد (بزرگ‌تر یعنی کل کارت/ردیف است، نه دکمه‌ی دیده‌شده). */
    const val MAX_AREA_RATIO = 3.0

    fun acceptAncestor(childArea: Long, ancestorArea: Long, depth: Int): Boolean {
        if (depth == 0) return true
        if (depth > MAX_DEPTH) return false
        if (childArea <= 0) return depth <= 1
        return ancestorArea <= childArea * MAX_AREA_RATIO
    }
}

/**
 * ترتیب پنجره‌ها در فهرست المان‌ها: اول اپ فعال (پنجره‌ی رویی‌تر، مثل دیالوگ، اول)، بعد بقیه‌ی پنجره‌های اپ، بعد سیستم؛
 * کیبورد فهرست نمی‌شود (فقط یک خط «کیبورد باز است») تا شماره‌ی المان‌های اپ با باز/بسته شدن کیبورد عوض نشود
 * و ۳۰-۴۰ کلید کیبورد سهمیه‌ی ۱۶۰ المان را نخورند.
 */
object WindowOrder {
    // همان مقدارهای AccessibilityWindowInfo.TYPE_*
    const val APPLICATION = 1
    const val INPUT_METHOD = 2
    const val SYSTEM = 3
    const val ACCESSIBILITY_OVERLAY = 4

    data class W(val type: Int, val layer: Int, val active: Boolean, val ownApp: Boolean)

    /** پنجره‌هایی که خوانده می‌شوند، به ترتیب. */
    /** [includeOwn]: only the emulator hands probe (§134, [HandsProbe.active]) reads Velora's own test screen; the orb overlay never. */
    fun order(ws: List<W>, includeOwn: Boolean = false): List<W> = ws
        .filter { (includeOwn || !it.ownApp) && it.type != ACCESSIBILITY_OVERLAY && it.type != INPUT_METHOD }
        .sortedWith(compareBy<W> { when { it.type == APPLICATION && it.active -> 0; it.type == APPLICATION -> 1; else -> 2 } }
            .thenByDescending { it.layer })

    fun keyboardOpen(ws: List<W>) = ws.any { it.type == INPUT_METHOD }
}

/** کِی اسکرین‌شات همراه فهرست المان‌ها فرستاده شود. */
object ShotPolicy {
    const val MAX_W = 640
    const val QUALITY = 55

    /**
     * هر قدمی که صفحه نسبت به آخرین اسکرین‌شات فرستاده‌شده عوض شده، یا بعد از خطا.
     * اسکرین‌شات‌های قدیمی‌تر در تاریخچه‌ی همان کار نگه داشته نمی‌شوند، پس هزینه حداکثر یک تصویر در هر قدم است.
     */
    fun need(enabled: Boolean, passwordField: Boolean, ownApp: Boolean, fingerprint: Int, lastShotFingerprint: Int?, lastWasError: Boolean): Boolean {
        if (!enabled || passwordField || ownApp) return false
        return lastShotFingerprint == null || fingerprint != lastShotFingerprint || lastWasError
    }

    /**
     * حالت کار: اسکرین‌شات فقط بعد از اقدامی که صفحه را عوض کرده (و صفحه واقعاً عوض شده) یا بعد از خطا.
     * اولین نگاه به صفحه فقط وقتی تصویر می‌گیرد که کار درباره‌ی خود صفحه است («این چیه»، «روی صفحه»…).
     */
    fun needInTask(enabled: Boolean, passwordField: Boolean, ownApp: Boolean, fingerprint: Int, lastShotFingerprint: Int?,
                   lastWasError: Boolean, lastActed: Boolean, firstLook: Boolean, aboutScreen: Boolean): Boolean {
        if (!enabled || passwordField || ownApp) return false
        // همان صفحه دوباره فرستاده نمی‌شود
        if (lastShotFingerprint != null && fingerprint == lastShotFingerprint) return false
        if (firstLook) return aboutScreen || lastWasError
        return lastWasError || lastActed
    }
}

/** صبر بعد از اقدام تا صفحه آرام شود (لیست‌هایی که از شبکه پر می‌شوند، اسپینرها). */
object Settle {
    /** (آرامش لازم، سقف، رویداد لازم است؟) */
    fun after(tool: String): Triple<Long, Long, Boolean> = when (tool) {
        "open_app", "play_media", "open_url", "camera", "share_file", "send_message" -> Triple(500L, 3000L, true)
        "tap", "long_press", "tap_xy", "swipe", "global_action", "pinch" -> Triple(400L, 2500L, true)
        "type_text", "scroll" -> Triple(300L, 1500L, true)
        else -> Triple(250L, 1200L, false)
    }
}

/** تأیید با صدا: حداکثر یک بار دوباره پرسیدن (کوتاه)، بعد دکمه‌ها. دکمه‌ها از همان اول روی صفحه‌اند. */
object ConfirmAsk {
    const val VOICE_ATTEMPTS = 2
    /** میکروفون بی‌صداشده (پس‌زمینه) چند بار دوباره نگه داشته شود؛ این تلاش‌ها جزو [VOICE_ATTEMPTS] حساب نمی‌شوند */
    const val MIC_RETRIES = 1

    /** متن تشخیص روی گوشی برای جواب تأیید کافی است؟ هر جوابی که بله/نه‌اش روشن است، حتی تک‌کلمه‌ای («آره»، «نه»، «بزن»). */
    fun acceptLocal(text: String): Boolean = text.isNotBlank() && VoiceText.yesNoVerdict(text) != null

    /** جمله‌ی دوباره‌پرسیدن بعد از تلاش [attempt] (۰ = اولی)؛ null یعنی دیگر نپرس. */
    fun reprompt(attempt: Int, heardSomething: Boolean): String? =
        if (attempt >= VOICE_ATTEMPTS - 1) null else if (heardSomething) "آرِه یا نَه؟" else "مُنتَظِرِ جَوابِتَم؛ آرِه یا نَه؟"
}

/** «آنچه در همین کار امتحان شده» (یک خط برای هر اقدام) تا در کار طولانی دور خودش نچرخد. */
class TriedLog(private val max: Int = 20) {
    val lines = ArrayDeque<String>()
    fun add(tool: String, target: String, result: String) {
        val ok = when {
            result.startsWith(FinishGate.VERIFIED) -> "✓"
            result.startsWith("خطا") || result.startsWith("رد") || result.startsWith("STALE") || result.startsWith("NOT_") || result == ActionExecutorTexts.REJECTED -> "✗"
            else -> "•"
        }
        lines.addLast("$tool(${MemText.short(target, 50)}) $ok ${MemText.short(result, 60)}")
        while (lines.size > max) lines.removeFirst()
    }
    /** تعداد دفعه‌هایی که دقیقاً همین اقدام روی همین هدف امتحان شده */
    fun repeats(tool: String, target: String): Int = lines.count { it.startsWith("$tool(${MemText.short(target, 50)})") }
    fun block(): String = if (lines.isEmpty()) "" else "کارهایی که در همین کار تا الان کرده‌ای (تکرار نکن؛ اگر جواب نداد راه دیگری برو):\n" + lines.joinToString("\n") { "- $it" }
}

/** تأیید دوم بیدارباش (رونویسی آنلاین باید اسم را داشته باشد) وقتی متن اسم را نداشت. */
object WakeVerify {
    /** ۲.۳۲.۵: [MISSING_START] = رونویسی با دستور Vosk جور است ولی اولِ دستور را ندارد (فقط دنباله را شنیده) → اجرا نمی‌شود */
    enum class Decision { ACCEPT, ASK_AGAIN, REJECT, MISSING_START }

    /**
     * بیرون از موزیک: رد (بیدار شدن بی‌جا). وسط موزیک: رونویسی اسم را زیر آهنگ اغلب نمی‌نویسد، پس اگر حرفی شنیده شد اجرا می‌شود،
     * و اگر هیچ نشنید «بله؟» می‌گوید و دوباره گوش می‌دهد.
     */
    fun decide(music: Boolean, transcript: String): Decision = when {
        !music -> Decision.REJECT
        transcript.isBlank() -> Decision.ASK_AGAIN
        else -> Decision.ACCEPT
    }

    /**
     * ۲.۲۷.۱: بیرون از موزیک، با متن Vosk بعد از اسم ([voskAfterName]). لاگ ۲.۲۷.۰: ۱۷:۰۹:۲۱ Gemini «آهنگ بذار» نوشت (اسم را
     * از اول جمله انداخت) و Vosk «سارا آهنگ بذار» شنیده بود → رد شد؛ ۱۷:۰۹:۳۳ رونویسی خالی برگشت (Vosk «سارا آهنگ بزار») → بی‌صدا رد.
     *  - رونویسی دست‌کم [MIN_SHARED] کلمه‌ی Vosk بعد از اسم را دارد → همان دستور است، پذیرفته می‌شود (بیدار شدن بی‌جا روی تلویزیون
     *    باید هم اسم را غلط شنیده باشد و هم دو کلمه‌ی بعد را در هر دو رونویسی یکسان؛ نادر)؛
     *  - رونویسی خالی ولی Vosk بعد از اسم کلمه شنیده → «بله؟ نشنیدم، دوباره بگو» (نه سکوت)؛
     *  - وگرنه رد، مثل قبل.
     */
    const val MIN_SHARED = 2
    fun decideWithVosk(music: Boolean, transcript: String, voskAfterName: String): Decision {
        if (music) return decide(true, transcript)
        val after = WakeMatcher.tokens(voskAfterName).filter { it.length >= 2 }
        if (after.isEmpty()) return Decision.REJECT
        val heard = WakeMatcher.tokens(transcript)
        if (heard.isEmpty()) return Decision.ASK_AGAIN
        val shared = after.distinct().count { w -> heard.any { same(it, w) } }
        if (shared < MIN_SHARED) return Decision.REJECT
        // ۲.۳۲.۵ (لاگ ۲.۳۲.۴، ۱۵:۵۸:۰۶): «اینا تایپ کرده بود…» با دنباله‌ی Vosk «…آهنگ رو قطع کن برو توی تلگرام درحالی‌که اینو تایپ
        // کرده…» جور بود و پذیرفته شد؛ دستور اول جمله گم شده بود و متن ناقص اجرا شد. شباهت دنباله کافی نیست: اولِ دستور هم باید باشد.
        return if (coversStart(transcript, voskAfterName)) Decision.ACCEPT else Decision.MISSING_START
    }

    private fun same(a: String, b: String) = a == b || (a.length >= 3 && b.length >= 3 && (a.startsWith(b) || b.startsWith(a)))

    /** کلمه‌های دستوری که در هر جمله‌ای هستند و نشانه‌ی «همان دستور» نیستند */
    private val FUNCTION_WORDS = setOf("رو", "را", "و", "که", "به", "از", "با", "در", "تو", "توی", "این", "اون", "یه", "یک", "کن", "بکن", "هم", "دیگه", "من", "اینو", "اونو")

    /** چند کلمه‌ی اول دستور Vosk که دست‌کم یکی‌شان باید در رونویسی باشد */
    const val PREFIX_WORDS = 3
    /** اولین کلمه‌ی مشترک نباید دیرتر از این سهم دستور Vosk باشد */
    const val MAX_SKIPPED_SHARE = 0.25

    /**
     * رونویسی اولِ دستور Vosk ([voskAfterName]) را دارد؟ دست‌کم یکی از [PREFIX_WORDS] کلمه‌ی اول (کلمه‌های ≥ ۲ حرف) در رونویسی باشد
     * و اولین کلمه‌ی Vosk که در رونویسی پیدا می‌شود بیش از [MAX_SKIPPED_SHARE] دستور را جا نینداخته باشد. دستور ۱–۲ کلمه‌ای همیشه true.
     */
    fun coversStart(transcript: String, voskAfterName: String): Boolean {
        val after = WakeMatcher.tokens(voskAfterName).filter { it.length >= 2 && it !in FUNCTION_WORDS }
        if (after.size <= 2) return true
        val heard = WakeMatcher.tokens(transcript).filter { it !in FUNCTION_WORDS }
        if (heard.isEmpty()) return false
        val first = after.indexOfFirst { w -> heard.any { same(it, w) } }
        if (first < 0) return false
        val head = after.take(PREFIX_WORDS)
        val headSeen = head.any { w -> heard.any { same(it, w) } }
        return headSeen && first <= maxOf(1, (after.size * MAX_SKIPPED_SHARE).toInt())
    }

    /** ۲.۳۲.۵: بعد از [Decision.MISSING_START] چه کنیم */
    enum class Recover { USE_RETRANSCRIPT, LOCAL_FAST_INTENT, ASK }

    /**
     * [retranscript] رونویسی دوباره‌ی کل صدای ضبط‌شده (null = نشد). اگر اولِ دستور را دارد همان؛ وگرنه فقط وقتی متن Vosk یک فرمان
     * سریع و بی‌خطر پخش است ([safeFastIntent]، مثل «آهنگ رو قطع کن») همان محلی اجرا می‌شود؛ وگرنه یک سؤال کوتاه (هیچ کار ناقصی اجرا نمی‌شود).
     */
    fun recover(retranscript: String?, voskAfterName: String, safeFastIntent: Boolean): Recover = when {
        retranscript != null && retranscript.isNotBlank() && coversStart(retranscript, voskAfterName) -> Recover.USE_RETRANSCRIPT
        safeFastIntent -> Recover.LOCAL_FAST_INTENT
        else -> Recover.ASK
    }

    /** سؤال کوتاه وقتی اولِ دستور شنیده نشد (متن، گفتار) */
    const val ASK_SHOWN = "اولِ حرفت رو درست نشنیدم؛ یه بار دیگه بگو."
    const val ASK_SPOKEN = "اَوَّلِ حَرفِت رو دُرُست نَشنیدَم؛ یه بار دیگه بِگو."
}
