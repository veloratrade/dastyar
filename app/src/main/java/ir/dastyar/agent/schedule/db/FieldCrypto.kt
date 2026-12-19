package ir.dastyar.agent.schedule.db

import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * ۲.۲۸: رمزگذاری فیلدی (AES-256-GCM). قالب: «v1:» + base64(IV ۱۲ بایتی ‖ متن رمز + تگ).
 * در اپ کلید در Android Keystore است ([KeystoreSealer]، بدون وابستگی به security-crypto)؛ در تست JVM کلید نرم‌افزاری ([SoftSealer]).
 * کلید «فقط با گوشیِ باز» نیست: تماس زمان‌بندی‌شده باید روی صفحه‌ی قفل هم پارامترهایش را بخواند (تصمیم کاربر).
 */
interface Sealer {
    fun seal(plain: String): String
    /** null یعنی رمزگشایی نشد (کلید عوض شده یا داده دست‌کاری شده) */
    fun open(sealed: String?): String?
    /** HMAC برای مجوز کار (TaskAuthorization) */
    fun mac(data: String): String
}

abstract class GcmSealer : Sealer {
    protected abstract fun encKey(): SecretKey
    protected abstract fun macKey(): SecretKey

    override fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, encKey())
        val iv = c.iv
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return "v1:" + java.util.Base64.getEncoder().encodeToString(iv + ct)
    }

    override fun open(sealed: String?): String? {
        if (sealed.isNullOrBlank() || !sealed.startsWith("v1:")) return null
        return try {
            val all = java.util.Base64.getDecoder().decode(sealed.removePrefix("v1:"))
            if (all.size < 13) return null
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, encKey(), GCMParameterSpec(128, all.copyOfRange(0, 12)))
            String(c.doFinal(all.copyOfRange(12, all.size)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    override fun mac(data: String): String {
        val m = Mac.getInstance("HmacSHA256")
        m.init(macKey())
        return m.doFinal(data.toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) }
    }
}

/** کلید نرم‌افزاری (تست JVM) */
class SoftSealer(private val k: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey(),
                 private val mk: SecretKey = KeyGenerator.getInstance("HmacSHA256").generateKey()) : GcmSealer() {
    override fun encKey() = k
    override fun macKey() = mk
}

/** کلید در Android Keystore (velora_schedule_key / velora_schedule_mac) */
class KeystoreSealer : GcmSealer() {
    private val ks by lazy { java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    @Synchronized override fun encKey(): SecretKey {
        (ks.getKey(ENC, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(android.security.keystore.KeyGenParameterSpec.Builder(ENC,
            android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return g.generateKey()
    }

    @Synchronized override fun macKey(): SecretKey {
        (ks.getKey(MAC, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(android.security.keystore.KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        g.init(android.security.keystore.KeyGenParameterSpec.Builder(MAC, android.security.keystore.KeyProperties.PURPOSE_SIGN).build())
        return g.generateKey()
    }

    companion object { const val ENC = "velora_schedule_key"; const val MAC = "velora_schedule_mac" }
}
