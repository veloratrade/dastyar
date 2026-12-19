package ir.dastyar.agent.calls

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * پروتکل ساده‌ی بین ولورا و فرایند helper (روی 127.0.0.1):
 * هر قاب = نوع (۱ بایت) + طول (۴ بایت big-endian) + داده.
 * احراز هویت: helper یک چالش تصادفی می‌فرستد؛ ولورا HMAC-SHA256(توکن، چالش) را برمی‌گرداند.
 * توکن را خود ولورا هنگام راه‌اندازی helper می‌سازد و هیچ اپ دیگری آن را ندارد.
 */
object HelperProtocol {
    const val VERSION = 1
    const val T_CHALLENGE = 1
    const val T_AUTH = 2
    const val T_AUTH_OK = 3
    const val T_REQ = 4
    const val T_RESP = 5
    const val T_AUDIO_DOWN = 6
    const val T_AUDIO_UP = 7
    const val T_EVENT = 8
    const val MAX_FRAME = 256 * 1024

    class Frame(val type: Int, val data: ByteArray)

    fun write(out: DataOutputStream, type: Int, data: ByteArray) {
        synchronized(out) {
            out.writeByte(type); out.writeInt(data.size); out.write(data); out.flush()
        }
    }

    fun read(input: DataInputStream): Frame {
        val t = input.readUnsignedByte()
        val n = input.readInt()
        if (n < 0 || n > MAX_FRAME) throw IOException("bad frame $n")
        val d = ByteArray(n); input.readFully(d)
        return Frame(t, d)
    }

    fun hmac(token: ByteArray, challenge: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(token, "HmacSHA256")) }.doFinal(challenge)

    fun verify(token: ByteArray, challenge: ByteArray, answer: ByteArray): Boolean =
        MessageDigest.isEqual(hmac(token, challenge), answer)

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray? = if (s.length % 2 != 0 || !s.all { it in '0'..'9' || it in 'a'..'f' }) null
        else ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }

    /** فرمان راه‌اندازی helper با کاربر shell (از راه adb). همه‌ی مقدارها قبلاً اعتبارسنجی شده‌اند تا در shell تزریق نشوند. */
    fun launchCommand(apkPath: String, mainClass: String, port: Int, tokenHex: String, appUid: Int, pkg: String): String {
        require(apkPath.matches(Regex("^/[A-Za-z0-9._/=+~-]+\\.apk$"))) { "bad apk path" }
        require(port in 1024..65535)
        require(tokenHex.matches(Regex("^[0-9a-f]{32,128}$")))
        require(pkg.matches(Regex("^[A-Za-z0-9._]+$")))
        return "pkill -x velora_helper >/dev/null 2>&1; " +
            "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS >/dev/null 2>&1; " +
            "CLASSPATH='$apkPath' nohup setsid app_process /system/bin --nice-name=velora_helper $mainClass $port $tokenHex $appUid " +
            "</dev/null >/data/local/tmp/velora_helper.log 2>&1 & " +
            // پیش از بستن نشست adb صبر می‌کند تا فرایند واقعاً جدا و بالا آمده باشد
            "sleep 2; if pidof velora_helper >/dev/null 2>&1; then echo VELORA_LAUNCHED; " +
            "else echo NOPROC; tail -n 3 /data/local/tmp/velora_helper.log 2>&1; fi"
    }
}
