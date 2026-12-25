package ir.dastyar.agent

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** تنظیمات رمزگذاری‌شده. هیچ کلیدی داخل کد نیست؛ کاربر کلید را در اپ وارد می‌کند. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = run {
        val master = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "dastyar_secure_prefs",
            master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() {
            // مهاجرت قبلی (model_v3) همه را به مدل lite برده بود و ایجنت روی کوچک‌ترین مدل «گیج» می‌زد؛
            // یک بار برعکس می‌شود: کسی که روی lite پیش‌فرض بود به مدل قوی‌تر برمی‌گردد (بعداً از تنظیمات قابل انتخاب است).
            // یک بار: مدل‌هایی با سهمیه‌ی رایگان بسیار کم، بی‌پاسخ یا حذف‌شده ← پیش‌فرض (بعداً دستی قابل انتخاب‌اند)
            if (!sp.getBoolean("model_v6", false)) {
                val cur = sp.getString("model", null)
                if (cur == null || migrateModel(cur)) sp.edit().putString("model", DEFAULT_MODEL).apply()
                sp.edit().putBoolean("model_v3", true).putBoolean("model_v4", true).putBoolean("model_v6", true).apply()
            }
            return sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        }
        set(v) = sp.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()

    /** مدل مسیر سریع (گپ، سؤال، دستور یک‌قدمی) و کارهای کوچک (گفتار به متن، بله/نه) */
    var quickModel: String
        get() {
            val v = sp.getString("quick_model", null)
            if (v == null || migrateModel(v)) return DEFAULT_QUICK_MODEL
            return v
        }
        set(v) = sp.edit().putString("quick_model", v.trim().ifEmpty { DEFAULT_QUICK_MODEL }).apply()

    var baseUrl: String
        get() = sp.getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        set(v) = sp.edit().putString("base_url", v.trim().trimEnd('/').ifEmpty { DEFAULT_BASE_URL }).apply()

    /** fa-IR یا en-US */
    var language: String
        get() = sp.getString("language", "fa-IR") ?: "fa-IR"
        set(v) = sp.edit().putString("language", v).apply()

    var maxSteps: Int
        get() = sp.getInt("max_steps", 25)
        set(v) = sp.edit().putInt("max_steps", v.coerceIn(1, 25)).apply()

    var speakReplies: Boolean
        get() = sp.getBoolean("speak_replies", true)
        set(v) = sp.edit().putBoolean("speak_replies", v).apply()

    /** «گزارش صوتی کارها»: وسط کار، جمله‌های کوتاه با صدا (فقط صدا، نه متن روی صفحه) */
    var narrateWork: Boolean
        get() = sp.getBoolean("narrate_work", true)
        set(v) = sp.edit().putBoolean("narrate_work", v).apply()

    /** «اجرای کارها در پس‌زمینه»: آهنگ/زنگ بدون جلو آوردن اپ، و برگشت به اپ قبلی بعد از کار روی اپ دیگر */
    var backgroundTasks: Boolean
        get() = sp.getBoolean("background_tasks", true)
        set(v) = sp.edit().putBoolean("background_tasks", v).apply()

    /** ۲.۳۲.۱۵ §73: «اعراب‌گذاری کامل» برداشته شد (از §50 هیچ موتوری اِعراب نمی‌گیرد)؛ کلید قدیمی یک بار پاک می‌شود */
    val diacritics: Boolean
        get() { if (RemovedPrefs.KEYS.any { sp.contains(it) }) sp.edit().apply { RemovedPrefs.KEYS.forEach { remove(it) } }.apply(); return false }

    var sendScreenshot: Boolean
        get() = sp.getBoolean("send_screenshot", true)
        set(v) = sp.edit().putBoolean("send_screenshot", v).apply()

    var speechRate: Float
        get() = sp.getFloat("speech_rate", 0.95f)
        set(v) = sp.edit().putFloat("speech_rate", v).apply()

    // ───── سرعت
    /** low = سریع (پیش‌فرض)، medium، high */
    var thinking: String
        get() {
            // پیش‌فرض جدید: بدون «فکر کردن» (حدود دو برابر سریع‌تر)
            if (!sp.getBoolean("think_v2", false)) sp.edit().putString("thinking", "off").putBoolean("think_v2", true).apply()
            return sp.getString("thinking", "off") ?: "off"
        }
        set(v) = sp.edit().putString("thinking", v).apply()

    /** شماره‌ی thinkingConfig پذیرفته‌شده در زنجیره‌ی ThinkingPolicy برای هر مدل و سطح (۰ = اولی) */
    fun thinkingAccepted(key: String): Int = sp.getInt(key, 0)
    fun setThinkingAccepted(key: String, index: Int) = sp.edit().putInt(key, index).apply()

    /** جای گوی کوچک: لبه (۰ چپ، ۱ راست) و y پنجره (-۱ = پیش‌فرض) */
    var orbMiniSide: Int
        get() = sp.getInt("orb_mini_side", 1)
        set(v) = sp.edit().putInt("orb_mini_side", v).apply()
    var orbMiniY: Int
        get() = sp.getInt("orb_mini_y", -1)
        set(v) = sp.edit().putInt("orb_mini_y", v).apply()

    /** 2.26 (#3): گوی انتخاب‌شده (OrbCatalog؛ پیش‌فرض دود طلایی) */
    var orbStyle: String
        get() = OrbCatalog.normalize(sp.getString("orb_style", OrbCatalog.DEFAULT))
        set(v) = sp.edit().putString("orb_style", OrbCatalog.normalize(v)).apply()

    /** 2.26 (#4): رنگ هر گوی (OrbTint.format) */
    var orbTints: String
        get() = sp.getString("orb_tints", "") ?: ""
        set(v) = sp.edit().putString("orb_tints", v).apply()
    fun orbTint(orb: String): String = OrbTint.parse(orbTints)[OrbCatalog.normalize(orb)] ?: OrbTint.ORIGINAL
    fun setOrbTint(orb: String, tint: String) { orbTints = OrbTint.format(OrbTint.with(OrbTint.parse(orbTints), OrbCatalog.normalize(orb), tint)) }

    /** 2.26 (#7): شهر ابزارک هوا (Open-Meteo؛ بدون اجازه‌ی مکان) */
    var weatherCity: String
        get() = (sp.getString("weather_city", HomeWidgets.DEFAULT_CITY) ?: HomeWidgets.DEFAULT_CITY).ifBlank { HomeWidgets.DEFAULT_CITY }
        set(v) = sp.edit().putString("weather_city", v.trim()).apply()
    var weatherCacheJson: String
        get() = sp.getString("weather_cache", "") ?: ""
        set(v) = sp.edit().putString("weather_cache", v).apply()
    var weatherCacheAt: Long
        get() = sp.getLong("weather_cache_at", 0L)
        set(v) = sp.edit().putLong("weather_cache_at", v).apply()
    var weatherCacheCity: String
        get() = sp.getString("weather_cache_city", "") ?: ""
        set(v) = sp.edit().putString("weather_cache_city", v).apply()

    // ───── صدا
    /** gemini یا system */
    var ttsEngine: String
        get() {
            // صدای ولورا فقط Gemini Live (دو مدل صدای بومی که در طرح رایگان سقف روزانه ندارند). Gemini TTS (۱۰ بار در روز)
            // و گوینده‌ی مایکروسافت (Edge) حذف شدند؛ «gemini»/«edge» یک بار به «live» منتقل می‌شوند. آخرین چاره فقط صدای آفلاین گوشی.
            if (!sp.getBoolean("tts_v4", false)) sp.edit().putString("tts_engine", "live").remove("edge_voice").remove("tts_model").putBoolean("tts_v4", true).putBoolean("tts_v3", true).apply()
            return VoiceLock.speechEngine(sp.getString("tts_engine", "live") ?: "live")
        }
        set(v) = sp.edit().putString("tts_engine", VoiceLock.speechEngine(v)).apply()

    var ttsVoice: String
        get() {
            // صدای پیش‌فرض زنانه؛ یک بار (کاربر بعداً می‌تواند عوض کند) (کاربر بعداً می‌تواند عوض کند)
            if (!sp.getBoolean("voice_v4", false)) sp.edit().putString("tts_voice", "Leda").putBoolean("voice_v4", true).apply()
            return sp.getString("tts_voice", "Leda") ?: "Leda"
        }
        set(v) = sp.edit().putString("tts_voice", v).apply()

    /** ۲.۳۲.۱۳ §40: راهنمای یک‌باره‌ی «لمس طولانی یعنی توقف» گفته شد (یک بار برای همیشه) */
    var orbHintSaid: Boolean
        get() = sp.getBoolean("orb_hint_said", false)
        set(v) = sp.edit().putBoolean("orb_hint_said", v).apply()

    // ───── کلمه‌ی بیدارباش
    var wakeEnabled: Boolean
        get() = sp.getBoolean("wake_enabled", false)
        set(v) = sp.edit().putBoolean("wake_enabled", v).apply()

    var wakePhrase: String
        get() {
            // اسم تازه «ولورا». کسی که هنوز پیش‌فرض قدیمی («سلام دستیار») را دارد منتقل می‌شود؛ کلمه‌ی دلخواه کاربر دست نمی‌خورد.
            if (!sp.getBoolean("wake_v215", false)) {
                val cur = sp.getString("wake_phrase", null)
                if (cur == null || cur.trim() == WakeMatcher.OLD_DEFAULT_PHRASE) sp.edit().putString("wake_phrase", WakeMatcher.DEFAULT_PHRASE).apply()
                sp.edit().putBoolean("wake_v215", true).apply()
            }
            return sp.getString("wake_phrase", WakeMatcher.DEFAULT_PHRASE) ?: WakeMatcher.DEFAULT_PHRASE
        }
        set(v) = sp.edit().putString("wake_phrase", v.trim().ifEmpty { WakeMatcher.DEFAULT_PHRASE }).putBoolean("wake_v215", true).apply()

    /** تأیید دوم کلمه‌ی بیدارباش با متن دقیق آنلاین (اگر کلمه در متن نبود، بی‌صدا بسته می‌شود). */
    var wakeVerify: Boolean
        get() = sp.getBoolean("wake_verify", true)
        set(v) = sp.edit().putBoolean("wake_verify", v).apply()

    // ───── تماس و میکروفون
    /** وسط تماس تلفنی/اینترنتی، بیدارباش و گفت‌وگوی صوتی میکروفون را رها کنند. */
    var callAwareMic: Boolean
        get() = sp.getBoolean("call_aware_mic", true)
        set(v) = sp.edit().putBoolean("call_aware_mic", v).apply()

    /** 2.32.47 §146 e: microphone mute mode — Velora does not listen at all (no wake listening, no voice conversation) */
    var micMuted: Boolean
        get() = sp.getBoolean("mic_muted", false)
        set(v) = sp.edit().putBoolean("mic_muted", v).apply()

    /** 2.32.47 §146 e: the owner chose «keep the microphone off after a restart» */
    var micMuteKeep: Boolean
        get() = sp.getBoolean("mic_mute_keep", false)
        set(v) = sp.edit().putBoolean("mic_mute_keep", v).apply()

    /** ۲.۲۸.۱: نام‌های مستعار یادگرفته‌ی مخاطب («مامانم» ⇒ LOOKUP_KEY)؛ JSON ([ContactAliases]) */
    var contactAliases: String
        get() = sp.getString("contact_aliases", "[]") ?: "[]"
        set(v) = sp.edit().putString("contact_aliases", v).apply()

    /** ۲.۲۹.۱: شماره‌ی ترجیحیِ مخاطب‌های چندشماره‌ای (LOOKUP_KEY ⇒ ۱۰ رقم آخر)؛ JSON ([PreferredNumber]) */
    var contactNumberPrefs: String
        get() = sp.getString("contact_number_prefs", "{}") ?: "{}"
        set(v) = sp.edit().putString("contact_number_prefs", v).apply()

    /** ۲.۳۲.۱۰ §13: سیم آخرِ هر مخاطب (JSON: ۱۰ رقم آخر شماره → SimChoice.encode)؛ فقط برای انتخاب سیم، هرگز در لاگ */
    var contactLastSim: String
        get() = sp.getString("contact_last_sim", "{}") ?: "{}"
        set(v) = sp.edit().putString("contact_last_sim", v).apply()

    /** ۲.۳۲.۱۰ §16: امتیازهای نوبت‌های تمیز صاحب گوشی (فقط عدد؛ ۴۰ تای آخر) برای مرز کار حساس */
    var ownerScoreHistory: String
        get() = sp.getString("owner_score_hist", "") ?: ""
        set(v) = sp.edit().putString("owner_score_hist", v).apply()

    /** ۲.۳۲.۱۰ §17: یادگیری صدای صاحب گوشی امروز (yyyyMMdd:count) */
    var adaptDay: String
        get() = sp.getString("adapt_day", "") ?: ""
        set(v) = sp.edit().putString("adapt_day", v).apply()

    /** ۲.۲۸.۱: سیم‌کارت تماسِ ولورا (component|id|slot|subId از [SimChoice.encode])؛ خالی = پیش‌فرض گوشی */
    var callSim: String
        get() = sp.getString("call_sim", "") ?: ""
        set(v) = sp.edit().putString("call_sim", v).apply()

    /** ۲.۲۹: سیمِ هر مخاطب که کاربر صریحاً گفت «یادت بمونه» (JSON: hash شماره → SimChoice.encode)؛ دستور همان نوبت مقدم است */
    var contactSims: String
        get() = sp.getString("contact_sims", "{}") ?: "{}"
        set(v) = sp.edit().putString("contact_sims", v).apply()

    /** اجازه‌ی اختیاری «وضعیت تلفن» یک بار پرسیده شده؟ */
    var phoneStateAsked: Boolean
        get() = sp.getBoolean("phone_state_asked", false)
        set(v) = sp.edit().putBoolean("phone_state_asked", v).apply()

    /**
     * قطع حرف دستیار با صحبت کاربر (barge-in): off، auto (پیش‌فرض: فقط وقتی صدا در هدفون/هندزفری است و پژواکی نیست)،
     * on (همیشه، با حذف پژواک؛ آزمایشی چون روی بلندگو ممکن است صدای خود دستیار را حرف کاربر بگیرد).
     */
    var bargeIn: String
        // پیش‌فرض «همیشه» (روی بلندگو هم، با رد صدای خود ولورا: AEC + مرجع پخش، OwnVoiceGate)
        get() = sp.getString("barge_in", "on") ?: "on"
        set(v) = sp.edit().putString("barge_in", v).apply()

    /**
     * ۲.۲۴: گفت‌وگوی هم‌زمان (مثل حالت صوتی ChatGPT): میکروفون در تمام مدتی که ولورا حرف می‌زند یا کاری را انجام می‌دهد باز است؛
     * همین که کاربر شروع به حرف زدن کند صدای ولورا قطع و حرف تازه شنیده می‌شود (جواب، دستور تازه یا لغو کار جاری).
     * پیش‌فرض روشن؛ «قطع حرف ولورا» (bargeIn=off) هم آن را خاموش می‌کند.
     */
    var fullDuplex: Boolean
        get() = sp.getBoolean("full_duplex", true)
        set(v) = sp.edit().putBoolean("full_duplex", v).apply()

    /** حذف پژواک خود ولورا (مرجع دقیق پخش‌کننده‌ی داخلی) روی میکروفون بیدارباش وقتی آهنگ از بلندگو پخش می‌شود */
    var ownAec: Boolean
        get() = sp.getBoolean("own_aec", true)
        set(v) = sp.edit().putBoolean("own_aec", v).apply()

    /**
     * ۲.۲۵.۲: AEC خود گوشی روی میکروفون گفت‌وگوی هم‌زمان (VOICE_RECOGNITION) به‌عنوان گزینه؛ AecArbiter با ERLE مؤثر بین آن و
     * NLMS خودمان انتخاب می‌کند. خاموش = فقط NLMS خودمان (رفتار ۲.۲۵.۱).
     */
    var platformAecBarge: Boolean
        get() = sp.getBoolean("platform_aec_barge", true)
        set(v) = sp.edit().putBoolean("platform_aec_barge", v).apply()

    /** بلندی پخش‌کننده‌ی ولورا وقتی بیدارباش روشن است (۵۰ تا ۱۰۰٪؛ پیش‌فرض ۱۰۰ = بدون کم کردن) */
    var playerListenVolume: Int
        get() = sp.getInt("player_listen_vol", 100).coerceIn(50, 100)
        set(v) = sp.edit().putInt("player_listen_vol", v.coerceIn(50, 100)).apply()

    /** ۰ تا ۱۰۰؛ بیشتر = حساس‌تر */
    var wakeSensitivity: Int
        get() = sp.getInt("wake_sens", 60)
        set(v) = sp.edit().putInt("wake_sens", v.coerceIn(0, 100)).apply()

    /** گوش دادن حتی وقتی صفحه خاموش است (مصرف باتری بیشتر) */
    var wakeScreenOff: Boolean
        get() = sp.getBoolean("wake_screen_off", false)
        set(v) = sp.edit().putBoolean("wake_screen_off", v).apply()

    var wakeSound: String
        get() = sp.getString("wake_sound", Earcon.SIGNATURE) ?: Earcon.SIGNATURE
        set(v) = sp.edit().putString("wake_sound", v).apply()

    /** ۲.۲۶ (#9): صدای امضا وقتی کاری تمام شد */
    var taskDoneSound: Boolean
        get() = sp.getBoolean("task_done_sound", true)
        set(v) = sp.edit().putBoolean("task_done_sound", v).apply()

    var wakeVibrate: Boolean
        get() = sp.getBoolean("wake_vibrate", true)
        set(v) = sp.edit().putBoolean("wake_vibrate", v).apply()

    var liveModel: String
        get() {
            // مدل پایدار فعلی Live؛ پیش‌فرض قدیمی منتقل می‌شود (مدل‌های قبلی پشتیبان می‌مانند)
            // فقط مدل‌های Live بدون سقف روزانه (LIVE_FALLBACKS)؛ gemini-live-1 / gemini-3.8-live و هر مدل دیگر به gemini-4-live منتقل می‌شود
            val cur = sp.getString("live_model", null)
            if (!sp.getBoolean("live_v218", false) || cur !in LIVE_FALLBACKS) {
                sp.edit().putString("live_model", liveModelFor(cur)).putBoolean("live_v215", true).putBoolean("live_v218", true).apply()
            }
            return liveModelFor(sp.getString("live_model", DEFAULT_LIVE_MODEL))
        }
        set(v) = sp.edit().putString("live_model", v).apply()

    // ───── ۲.۲۷ امنیت و تشخیص صدا
    /** #10: فقط به صدای صاحب گوشی جواب بده (بعد از ثبت صدا روشن می‌شود) */
    var speakerVerify: Boolean
        get() = sp.getBoolean("speaker_verify", false)
        set(v) = sp.edit().putBoolean("speaker_verify", v).apply()

    /** #10: بردارهای صدای ثبت‌شده (SpeakerVerify.encode)؛ رمزگذاری‌شده مثل بقیه‌ی تنظیمات */
    var voiceprint: String
        get() = sp.getString("voiceprint", "") ?: ""
        set(v) = sp.edit().putString("voiceprint", v).apply()

    /** #11: روی صفحه‌ی قفل هیچ کاری بدون باز کردن قفل (پیش‌فرض: کارهای ساده آزاد) */
    var lockStrict: Boolean
        get() = sp.getBoolean("lock_strict", false)
        set(v) = sp.edit().putBoolean("lock_strict", v).apply()

    /** ۲.۳۰: واژه‌نامه‌ی تلفظ کاربر (JSON نوشته → گفته)؛ فقط متن گفتاری را عوض می‌کند */
    var pronunciationDict: String
        get() = sp.getString("pron_dict", "") ?: ""
        set(v) = sp.edit().putString("pron_dict", v).apply()

    /** ۲.۳۰: گفت‌وگوی طبیعی (حافظه‌ی ساختاری، تلفظ، لحن هم‌حال با یک صدای ثابت). پیش‌فرض روشن؛ کلید خاموش برای اطمینان. */
    /** ۲.۳۲.۵: زمان‌های اخیر رونویسی/جواب هر مدل (فقط عدد؛ برای زمان درخواست دوم) */
    var latencyState: String
        get() = sp.getString("latency_v1", "") ?: ""
        set(v) = sp.edit().putString("latency_v1", v).apply()

    /** ۲.۳۲.۵: پایه‌ی سرعت/بلندی حرف زدن صاحب گوشی (VoiceBaseline؛ فقط دو عدد) */
    var voiceBaseline: String
        get() = sp.getString("voice_baseline_v1", "") ?: ""
        set(v) = sp.edit().putString("voice_baseline_v1", v).apply()

    var naturalTalk: Boolean
        get() = sp.getBoolean("natural_talk", true)
        set(v) = sp.edit().putBoolean("natural_talk", v).apply()

    /** #12: ضد پخش دوباره‌ی صدای ضبط‌شده */
    var antiReplay: Boolean
        get() = sp.getBoolean("anti_replay", true)
        set(v) = sp.edit().putBoolean("anti_replay", v).apply()

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(v) = sp.edit().putBoolean("onboarding_done", v).apply()

    var chatJson: String
        get() = sp.getString("chat_json", "[]") ?: "[]"
        set(v) = sp.edit().putString("chat_json", v).apply()

    /** ۲.۳۲.۱۴ §56: گفت‌وگوهای بسته‌شده با «گفت‌وگوی جدید» (بایگانی محدود، ChatArchive) */
    var chatArchiveJson: String
        get() = sp.getString("chat_archive_json", "[]") ?: "[]"
        set(v) = sp.edit().putString("chat_archive_json", v).apply()

    /** ۲.۳۲.۱۶ §85: شناسه و نام دلخواه گفت‌وگوی جاری ("id|title") */
    var chatCurrentMeta: String
        get() = sp.getString("chat_current_meta", "") ?: ""
        set(v) = sp.edit().putString("chat_current_meta", v).apply()

    /** ۲.۳۲.۱۶ §86: جست‌وجوهای اخیر گفت‌وگوها (محلی، حداکثر ۱۰) */
    var chatRecentSearches: String
        get() = sp.getString("chat_recent_searches", "[]") ?: "[]"
        set(v) = sp.edit().putString("chat_recent_searches", v).apply()

    /** ۲.۳۲.۱۴ §58: متن کوتاه‌شده‌ی هر نوبت در «گزارش کوتاه» (پیش‌فرض خاموش؛ حریم خصوصی) */
    var logTurnText: Boolean
        get() = sp.getBoolean("log_turn_text", false)
        set(v) = sp.edit().putBoolean("log_turn_text", v).apply()

    /** حافظه‌ی ولورا روشن است؟ (تنظیمات › حافظه ولورا) */
    var memoryEnabled: Boolean
        get() = sp.getBoolean("memory_enabled", true)
        set(v) = sp.edit().putBoolean("memory_enabled", v).apply()

    /**
     * ذخیره‌ی حافظه داخل همین فایل رمزگذاری‌شده (EncryptedSharedPreferences: کلید و مقدار با AES-256، کلید اصلی در Android Keystore).
     * commit (نه apply) تا اگر اپ همان لحظه بسته/کشته شد، نوبت آخر از دست نرود.
     */
    fun memKV(): MemKV = object : MemKV {
        override fun get(key: String): String? = sp.getString(key, null)
        override fun put(key: String, value: String) { sp.edit().putString(key, value).commit() }
    }

    /** پخش‌کننده‌ی موزیکی که کاربر یک بار انتخاب کرده (پکیج). */
    var musicApp: String
        get() = sp.getString("music_app", "") ?: ""
        set(v) = sp.edit().putString("music_app", v).apply()

    /** انتخاب‌های کاربر برای اسم اپ‌ها: اسم یکسان‌سازی‌شده ← پکیج. */
    var appAliases: Map<String, String>
        get() = try {
            val o = org.json.JSONObject(sp.getString("app_aliases", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (_: Exception) { emptyMap() }
        set(v) = sp.edit().putString("app_aliases", org.json.JSONObject(v.toMap()).toString()).apply()

    /** گزارش اقدام‌ها (بدون محتوا؛ داخل همین فایل رمزگذاری‌شده). */
    var actionLog: String
        get() = sp.getString("action_log", "") ?: ""
        set(v) = sp.edit().putString("action_log", v).apply()

    companion object {
        /** مدل پیش‌فرض کار چندمرحله‌ای (فکر low) */
        const val DEFAULT_MODEL = "gemini-4-helium"
        /** مدل پیش‌فرض مسیر سریع */
        const val DEFAULT_QUICK_MODEL = "gemini-3.5-flash-lite"
        /** مدل سبک کارهای کوچک */
        const val LITE_MODEL = DEFAULT_QUICK_MODEL
        /** پیش‌فرض ۲.۱۸.۳ و قبل از آن؛ در طرح رایگان فقط حدود ۲۰ درخواست در روز */
        const val OLD_DEFAULT_MODEL = "gemini-3.8-flash"
        /** جایگزین‌ها بعد از مدل انتخابی (429، خطای سرور یا بی‌پاسخی) */
        val TASK_FALLBACKS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
        val QUICK_FALLBACKS = listOf("gemini-3.1-flash-lite", "gemini-flash-lite-latest")
        /** سهمیه‌ی رایگان روزانه‌ی بسیار کم (فقط با انتخاب دستی) */
        val LIMITED_MODELS = setOf("gemini-3.8-flash")

        /**
         * مدل ذخیره‌شده‌ای که به پیش‌فرض منتقل می‌شود: سهمیه‌ی بسیار کم (3.8-flash، 4-neon، 4-carbon)، بی‌پاسخ (3.5-flash، 4-hydrogen)،
         * خطای سرور (3.7-flash) یا در دسترس نبودن (4-argon، 2.x).
         */
        fun migrateModel(stored: String): Boolean {
            val m = stored.trim().lowercase()
            return m in setOf("gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.6-flash", "gemini-3.5-flash",
                "gemini-4-neon", "gemini-4-carbon", "gemini-4-hydrogen", "gemini-4-argon") || m.startsWith("gemini-2.") || m.startsWith("gemini-1.")
        }

        /** برچسب فهرست مدل‌ها در تنظیمات */
        fun modelLabel(id: String): String = if (id in LIMITED_MODELS) "$id — محدود (≈۲۰ درخواست در روز)" else id
        /**
         * صدای ولورا فقط Live. اصلی gemini-4-live (در طرح رایگان بدون سقف RPM/RPD)، بعد دو مدل صدای بومی 2.8.
         * gemini-live-1 (فقط ۲۰ بار در روز در طرح رایگان) و gemini-3.8-live دیگر استفاده نمی‌شوند.
         */
        const val DEFAULT_LIVE_MODEL = "gemini-4-live"
        val LIVE_FALLBACKS = listOf("gemini-4-live", "gemini-3.1-flash-live-preview", "gemini-2.5-flash-native-audio-latest")
        /** مدل Live مجاز برای مقدار ذخیره‌شده (مهاجرت) */
        fun liveModelFor(stored: String?): String = if (stored in LIVE_FALLBACKS) stored!! else DEFAULT_LIVE_MODEL
        val VOICES_FEMALE = listOf("Leda" to "لِدا · جوان", "Sulafat" to "سولافات · گرم", "Aoede" to "آئده · راحت", "Kore" to "کوره · محکم",
            "Zephyr" to "زفیر · شاد", "Despina" to "دسپینا · نرم", "Achernar" to "آخرنار · لطیف", "Laomedeia" to "لائومدیا · پرانرژی",
            "Vindemiatrix" to "ویندمیاتریکس · مهربان", "Callirrhoe" to "کالیروئه · آرام", "Autonoe" to "آتونوئه · روشن",
            "Erinome" to "ارینومه · شفاف", "Gacrux" to "گاکروکس · پخته", "Pulcherrima" to "پولکریما · رک")
        val VOICES_MALE = listOf("Puck" to "پاک · شاد", "Achird" to "آکیرد · صمیمی", "Charon" to "خارون · روشنگر", "Orus" to "اوروس · محکم",
            "Umbriel" to "آمبریل · راحت", "Iapetus" to "یاپتوس · شفاف", "Fenrir" to "فنریر · هیجانی", "Algieba" to "الجیبا · نرم",
            "Sadachbia" to "سعدالاخبیه · سرزنده", "Enceladus" to "انسلادوس · نفس‌دار", "Schedar" to "شدار · یکنواخت", "Alnilam" to "النیلام · محکم",
            "Rasalgethi" to "رأس‌الجاثی · روشنگر", "Sadaltager" to "سعدالتاجر · کاربلد", "Algenib" to "الجنیب · خش‌دار")
        val VOICES = (VOICES_FEMALE + VOICES_MALE).map { it.first }
        fun isFemale(v: String) = VOICES_FEMALE.any { it.first == v }
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        val SUGGESTED_MODELS = listOf(
            "gemini-4-helium",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-flash-lite-latest",
            "gemini-3.8-flash"
        )
        val SUGGESTED_QUICK_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-flash-lite-latest")
    }
}
