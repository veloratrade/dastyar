package ir.dastyar.agent

/**
 * «هیچ نوبتی بی‌صدا گم نشود» (منطق خالص، با تست واحد).
 *
 * هر جا یک نوبت کاربر دور ریخته می‌شود یا اقدام شکست می‌خورد، به‌جای سکوت یک جمله‌ی کوتاه گفته و نوشته می‌شود.
 * دلیل دور ریختن فقط در نسخه‌ی debug در logcat ثبت می‌شود و هرگز متن گفته‌شده‌ی کاربر را ندارد.
 */
object TurnFallback {
    enum class Drop {
        /** رونویسی خالی با این‌که صحبت واقعی ضبط شده بود */
        EMPTY_TRANSCRIPT,
        /** صدای خیلی کوتاه و رونویسی خالی (احتمالاً نویز) — فقط نوشته می‌شود، گفته نمی‌شود */
        NOISE,
        /** خطای تشخیص گفتار (شبکه/سهمیه/کلید) */
        STT_ERROR,
        /** میکروفون در دسترس نبود یا بی‌صدا شد */
        MIC_UNAVAILABLE,
        /** مدل پاسخی نداد یا پاسخش خراب بود */
        MODEL_EMPTY,
        /** خطا در اجرای کار (شبکه، سهمیه، استثنا) */
        TASK_ERROR,
        /** فقط اسم دستیار گفته شد */
        NAME_ONLY,
        /** پخش صدای دستیار گیر کرد (watchdog) و میکروفون دوباره باز شد */
        PLAYBACK_STALL,
        /** بیدارباش در تأیید دوم رد شد (بیدار شدن بی‌جا؛ عمداً بی‌صدا) */
        WAKE_REJECTED
    }

    const val DIDNT_GET = "نفهمیدم، دوباره بگو."
    const val DIDNT_GET_SPOKEN = "نَفَهمیدَم، دوبارِه بِگو."
    const val NAME_ONLY = "بله؟"
    const val MODEL_EMPTY = "نفهمیدم باید چی کار کنم؛ یه بار دیگه بگو."
    const val MODEL_EMPTY_SPOKEN = "نَفَهمیدَم بایَد چی کار کُنَم؛ یه بارِ دیگه بِگو."
    const val STALL = "ببخشید، صدام گیر کرد؛ گوش می‌دم."
    const val STALL_SPOKEN = "بِبَخشید، صِدام گیر کَرد؛ گوش می‌دَم."
    const val MIC = "میکروفون در دسترس نیست؛ یه لحظه بعد دوباره صدام کن."
    const val MIC_SPOKEN = "میکروفون دَر دَسترَس نیست؛ یه لَحظه بَعد دوبارِه صِدام کُن."

    /** پیام کوتاه گفتنی برای یک خطا (متن کامل خطا روی صفحه می‌ماند). first = نوشتاری، second = گفتاری */
    fun forError(msg: String?, stt: Boolean = false): Pair<String, String> {
        val m = (msg ?: "").lowercase()
        return when {
            m.contains("کلید api") || m.contains("api key") || m.contains("api_key") ->
                "کلید API تنظیم نشده؛ از تنظیمات واردش کن." to "کِلیدِ اِی‌پی‌آی تَنظیم نَشُده؛ اَز تَنظیمات واردِش کُن."
            m.contains("سهمیه‌ی رایگان امروز") -> ModelQuota.TODAY_TEXT to ModelQuota.TODAY_SPEECH
            m.contains("سهمیه") || m.contains("429") || m.contains("quota") || m.contains("resource_exhausted") ->
                "سهمیه‌ی Gemini فعلاً تموم شده؛ کمی بعد دوباره بگو." to "سَهمیه‌یِ جِمِنای فِعلاً تَموم شُده؛ کَمی بَعد دوبارِه بِگو."
            m.contains("اتصال") || m.contains("timeout") || m.contains("timed out") || m.contains("unable to resolve") ||
                m.contains("failed to connect") || m.contains("network") || m.contains("socket") || m.contains("connection") ->
                (if (stt) "اینترنت وصل نیست؛ نتونستم بشنوم چی گفتی." else "اینترنت وصل نیست؛ نتونستم انجامش بدم.") to
                    (if (stt) "اینتِرنِت وَصل نیست؛ نَتونِستَم بِشنَوَم چی گُفتی." else "اینتِرنِت وَصل نیست؛ نَتونِستَم اَنجامِش بِدَم.")
            m.contains("شلوغ") || m.contains("503") || m.contains("500") || m.contains("unavailable") || m.contains("overloaded") ->
                "سرور Gemini الان شلوغه؛ یه بار دیگه بگو." to "سِروِرِ جِمِنای اَلان شُلوغه؛ یه بارِ دیگه بِگو."
            // ۲.۳۲.۱۹ §102: دو مدل و متن مستقل سه چیز مختلف شنیدند — حدس زده نمی‌شود
            stt && m.contains(SttSecondOpinion.ERROR) -> "مطمئن نشدم چی گفتی؛ دوباره بگو." to "مُطمَئِن نَشُدَم چی گُفتی؛ دوبارِه بِگو."
            stt -> "صدات به سرور نرسید؛ دوباره بگو." to "صِدات بِه سِروِر نَرِسید؛ دوبارِه بِگو."
            else -> "یه مشکلی پیش اومد و انجامش ندادم؛ دوباره بگو." to "یه مُشکِلی پیش اومَد و اَنجامِش نَدادَم؛ دوبارِه بِگو."
        }
    }

    /**
     * رونویسی‌هایی که در واقع «چیزی گفته نشد» هستند: «""»، «[silence]»، «(نامفهوم)»، «...»، «empty string».
     * این‌ها نه دستور حساب می‌شوند و نه بی‌صدا رد می‌شوند.
     */
    fun cleanTranscript(raw: String): String {
        var t = raw.trim().trim('"', '\'', '«', '»', '“', '”', '`').trim()
        if (t.isEmpty()) return ""
        // فقط علامت/نقطه‌چین
        if (t.all { !it.isLetterOrDigit() }) return ""
        // کل متن داخل [] یا () یا <> (توضیح مدل، نه گفتار)
        if (Regex("^[\\[(<{][^\\])>}]*[\\])>}]$").matches(t)) return ""
        val low = t.lowercase().trimEnd('.', '!')
        val none = setOf("empty string", "empty", "no speech", "no clear speech", "silence", "inaudible", "unintelligible", "none", "n/a",
            "سکوت", "نامفهوم", "صدایی نیست", "گفتاری نیست", "بدون گفتار", "چیزی گفته نشد", "هیچ")
        if (low in none) return ""
        return t
    }

    /** آیا یک رونویسی خالی ارزش «نفهمیدم، دوباره بگو» دارد؟ (صدای کوتاه‌تر از این احتمالاً سرفه/تق/نویز است) */
    fun shouldSayDidntGet(voicedMs: Long): Boolean = voicedMs >= MIN_VOICED_FOR_REPROMPT_MS
    const val MIN_VOICED_FOR_REPROMPT_MS = 450L

    /** بعد از چند نوبتِ پشت‌سرهمِ نفهمیدن/خطا گفت‌وگو بسته شود (تا در اتاق پرسروصدا بی‌پایان «نفهمیدم» نگوید). */
    fun shouldEndAfter(consecutiveMisses: Int): Boolean = consecutiveMisses >= 3

    /** ثبت دلیل دور ریختن نوبت؛ فقط در debug و بدون متن گفتار. */
    fun log(reason: Drop, detail: String = "") {
        if (BuildConfig.DEBUG) try { android.util.Log.d("VeloraDrop", "$reason ${detail.take(80)}") } catch (_: Throwable) {}
    }
}
