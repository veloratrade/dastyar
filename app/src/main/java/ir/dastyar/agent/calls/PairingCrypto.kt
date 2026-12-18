package ir.dastyar.agent.calls

import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** HKDF-SHA256 (RFC 5869). */
object Hkdf {
    fun derive(ikm: ByteArray, salt: ByteArray?, info: ByteArray, len: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (salt == null || salt.isEmpty()) ByteArray(32) else salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = java.io.ByteArrayOutputStream()
        var t = ByteArray(0); var i = 1
        while (out.size() < len) {
            mac.update(t); mac.update(info); mac.update(i.toByte())
            t = mac.doFinal(); out.write(t); i++
        }
        return out.toByteArray().copyOf(len)
    }
}

/**
 * رمزگذاری PeerInfo در جفت کردن ADB: کلید AES-128-GCM از HKDF روی کلید SPAKE2،
 * nonce دوازده‌بایتی = شمارنده‌ی ۶۴ بیتی little-endian (جدا برای ارسال و دریافت).
 */
class PairingCipher(spakeKey: ByteArray) {
    private val key = SecretKeySpec(Hkdf.derive(spakeKey, null, "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII), 16), "AES")
    private var encSeq = 0L
    private var decSeq = 0L

    private fun nonce(seq: Long) = ByteArray(12).also { n -> for (i in 0 until 8) n[i] = (seq ushr (8 * i)).toByte() }

    fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce(encSeq)))
        encSeq++
        return c.doFinal(plain)
    }

    /** null = رمزگشایی نشد (کد اشتباه یا داده‌ی دست‌خورده). */
    fun decrypt(data: ByteArray): ByteArray? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce(decSeq)))
        c.doFinal(data).also { decSeq++ }
    } catch (_: Exception) { null }
}
