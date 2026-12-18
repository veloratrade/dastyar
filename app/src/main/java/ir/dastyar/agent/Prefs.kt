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
            // مهاجرت: مدل پیش‌فرض قبلی کند بود (حدود ۶ ثانیه در هر قدم)
            if (!sp.getBoolean("model_v3", false)) {
                if (sp.getString("model", null) in setOf(null, "gemini-3.8-flash")) sp.edit().putString("model", DEFAULT_MODEL).apply()
                sp.edit().putBoolean("model_v3", true).apply()
            }
            return sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        }
        set(v) = sp.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()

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

    var speakSteps: Boolean
        get() = sp.getBoolean("speak_steps", false)
        set(v) = sp.edit().putBoolean("speak_steps", v).apply()

    /** اعراب‌گذاری کامل متن‌هایی که با صدا خوانده می‌شوند. */
    var diacritics: Boolean
        get() = sp.getBoolean("diacritics", true)
        set(v) = sp.edit().putBoolean("diacritics", v).apply()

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

    // ───── صدا
    /** gemini یا system */
    var ttsEngine: String
        get() {
            // مهاجرت: Gemini TTS در طرح رایگان فقط ۱۰ بار در روز است؛ پیش‌فرض صدای رایگان و نامحدود
            // مهاجرت: پیش‌فرض صدای انسانی Gemini Live (بدون سقف روزانه در طرح رایگان)
            if (!sp.getBoolean("tts_v3", false)) { sp.edit().putString("tts_engine", "live").putBoolean("tts_v3", true).apply() }
            return sp.getString("tts_engine", "live") ?: "live"
        }
        set(v) = sp.edit().putString("tts_engine", v).apply()

    var ttsModel: String
        get() = sp.getString("tts_model", DEFAULT_TTS_MODEL) ?: DEFAULT_TTS_MODEL
        set(v) = sp.edit().putString("tts_model", v.trim().ifEmpty { DEFAULT_TTS_MODEL }).apply()

    var ttsVoice: String
        get() {
            // دستیار اسمش «سارا»ست؛ یک بار صدا را زنانه کن (کاربر بعداً می‌تواند عوض کند)
            if (!sp.getBoolean("voice_v4", false)) sp.edit().putString("tts_voice", "Leda").putBoolean("voice_v4", true).apply()
            return sp.getString("tts_voice", "Leda") ?: "Leda"
        }
        set(v) = sp.edit().putString("tts_voice", v).apply()

    // ───── کلمه‌ی بیدارباش
    var wakeEnabled: Boolean
        get() = sp.getBoolean("wake_enabled", false)
        set(v) = sp.edit().putBoolean("wake_enabled", v).apply()

    var wakePhrase: String
        get() = sp.getString("wake_phrase", "سلام دستیار") ?: "سلام دستیار"
        set(v) = sp.edit().putString("wake_phrase", v.trim().ifEmpty { "سلام دستیار" }).apply()

    /** ۰ تا ۱۰۰؛ بیشتر = حساس‌تر */
    var wakeSensitivity: Int
        get() = sp.getInt("wake_sens", 60)
        set(v) = sp.edit().putInt("wake_sens", v.coerceIn(0, 100)).apply()

    /** گوش دادن حتی وقتی صفحه خاموش است (مصرف باتری بیشتر) */
    var wakeScreenOff: Boolean
        get() = sp.getBoolean("wake_screen_off", false)
        set(v) = sp.edit().putBoolean("wake_screen_off", v).apply()

    var wakeSound: String
        get() = sp.getString("wake_sound", "pro") ?: "pro"
        set(v) = sp.edit().putString("wake_sound", v).apply()

    var wakeVibrate: Boolean
        get() = sp.getBoolean("wake_vibrate", true)
        set(v) = sp.edit().putBoolean("wake_vibrate", v).apply()

    var liveModel: String
        get() = sp.getString("live_model", "gemini-3.8-live") ?: "gemini-3.8-live"
        set(v) = sp.edit().putString("live_model", v).apply()

    var edgeVoice: String
        get() = sp.getString("edge_voice", "fa-IR-DilaraNeural") ?: "fa-IR-DilaraNeural"
        set(v) = sp.edit().putString("edge_voice", v).apply()

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(v) = sp.edit().putBoolean("onboarding_done", v).apply()

    var chatJson: String
        get() = sp.getString("chat_json", "[]") ?: "[]"
        set(v) = sp.edit().putString("chat_json", v).apply()

    var lastReply: String
        get() = sp.getString("last_reply", "") ?: ""
        set(v) = sp.edit().putString("last_reply", v).apply()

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
        /** سریع‌ترین مدل با function calling (زیر یک ثانیه در تست) */
        const val DEFAULT_MODEL = "gemini-3.1-flash-lite"
        const val DEFAULT_TTS_MODEL = "gemini-3.8-flash-lite-tts"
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
            "gemini-3.1-flash-lite",
            "gemini-flash-lite-latest",
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-4-hydrogen",
            "gemini-3.6-flash"
        )
    }
}
