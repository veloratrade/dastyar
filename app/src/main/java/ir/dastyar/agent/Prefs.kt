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
        get() = sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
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

    var lastReply: String
        get() = sp.getString("last_reply", "") ?: ""
        set(v) = sp.edit().putString("last_reply", v).apply()

    companion object {
        const val DEFAULT_MODEL = "gemini-3.8-flash"
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        val SUGGESTED_MODELS = listOf(
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-4-hydrogen",
            "gemini-3.6-flash",
            "gemini-3.1-flash-lite"
        )
    }
}
