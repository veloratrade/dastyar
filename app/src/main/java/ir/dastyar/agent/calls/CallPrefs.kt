package ir.dastyar.agent.calls

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * تنظیمات «تماس هوشمند» در فایل رمزگذاری‌شده‌ی جدا (تا با Prefs اصلی تداخل نکند).
 * کلید ADB ولورا (RSA)، گواهی، توکن و درگاه helper همین‌جا می‌مانند. هیچ صدایی ذخیره نمی‌شود.
 */
class CallPrefs(context: Context) {
    private val sp: SharedPreferences = run {
        val master = MasterKey.Builder(context.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(context.applicationContext, "velora_calls_secure", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV, EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    }

    var adbPrivateKey: String get() = sp.getString("adb_priv", "") ?: ""; set(v) = sp.edit().putString("adb_priv", v).apply()
    var adbCert: String get() = sp.getString("adb_cert", "") ?: ""; set(v) = sp.edit().putString("adb_cert", v).apply()
    var paired: Boolean get() = sp.getBoolean("paired", false); set(v) = sp.edit().putBoolean("paired", v).apply()
    var helperPort: Int get() = sp.getInt("helper_port", 0); set(v) = sp.edit().putInt("helper_port", v).apply()
    var helperToken: String get() = sp.getString("helper_token", "") ?: ""; set(v) = sp.edit().putString("helper_token", v).apply()
    var lastConnectPort: Int get() = sp.getInt("connect_port", 0); set(v) = sp.edit().putInt("connect_port", v).apply()
    /** کلید اصلی «تماس هوشمند» (پیش‌فرض روشن؛ اگر helper نباشد خودش تماس عادی می‌گیرد). */
    var enabled: Boolean get() = sp.getBoolean("enabled", true); set(v) = sp.edit().putBoolean("enabled", v).apply()
    /** اسمی که ولورا در معرفی اول تماس می‌گوید («از طرف …»). */
    var ownerName: String get() = sp.getString("owner_name", "") ?: ""; set(v) = sp.edit().putString("owner_name", v.trim().take(40)).apply()
    /** آزمایشی: بی‌صدا کردن میکروفون گوشی وقتی ولورا حرف می‌زند. روی بعضی گوشی‌ها صدای ولورا را هم قطع می‌کند؛ پیش‌فرض خاموش. */
    var muteMic: Boolean get() = sp.getBoolean("mute_mic", false); set(v) = sp.edit().putBoolean("mute_mic", v).apply()
    /** سقف طول تماس هوشمند (دقیقه). Gemini Live هر نشست را حدود ۱۵ دقیقه نگه می‌دارد. */
    var maxMinutes: Int get() = sp.getInt("max_min", 8); set(v) = sp.edit().putInt("max_min", v.coerceIn(1, 14)).apply()

    companion object {
        @Volatile private var inst: CallPrefs? = null
        fun get(ctx: Context): CallPrefs = inst ?: synchronized(this) { inst ?: CallPrefs(ctx).also { inst = it } }
    }
}
