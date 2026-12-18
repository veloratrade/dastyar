package ir.dastyar.agent.calls

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.interfaces.RSAPublicKey

/** قالب‌های سیمی ADB که برای جفت کردن و اتصال لازم است (منطق خالص، تست‌پذیر). */
object AdbWire {
    const val A_CNXN = 0x4e584e43
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_AUTH = 0x48545541
    const val A_STLS = 0x534C5453
    const val A_VERSION = 0x01000001
    const val A_STLS_VERSION = 0x01000000
    const val MAX_PAYLOAD = 1024 * 1024

    class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray = ByteArray(0)) {
        override fun toString() = "${name(command)}($arg0,$arg1,${data.size}b)"
    }

    fun name(cmd: Int): String = String(ByteArray(4) { i -> (cmd ushr (8 * i)).toByte() }, Charsets.US_ASCII)

    private fun putLe(b: ByteArray, off: Int, v: Int) { for (i in 0 until 4) b[off + i] = (v ushr (8 * i)).toByte() }
    private fun getLe(b: ByteArray, off: Int): Int = (0 until 4).fold(0) { acc, i -> acc or ((b[off + i].toInt() and 0xff) shl (8 * i)) }

    fun checksum(d: ByteArray): Int = d.fold(0) { acc, x -> acc + (x.toInt() and 0xff) }

    fun encode(m: Message): ByteArray {
        val out = ByteArray(24 + m.data.size)
        putLe(out, 0, m.command); putLe(out, 4, m.arg0); putLe(out, 8, m.arg1)
        putLe(out, 12, m.data.size); putLe(out, 16, checksum(m.data)); putLe(out, 20, m.command xor -1)
        System.arraycopy(m.data, 0, out, 24, m.data.size)
        return out
    }

    fun read(input: InputStream): Message {
        val din = DataInputStream(input)
        val h = ByteArray(24); din.readFully(h)
        val cmd = getLe(h, 0); val len = getLe(h, 12); val magic = getLe(h, 20)
        if (magic != (cmd xor -1)) throw java.io.IOException("bad adb magic")
        if (len < 0 || len > MAX_PAYLOAD) throw java.io.IOException("bad adb length $len")
        val d = ByteArray(len); din.readFully(d)
        return Message(cmd, getLe(h, 4), getLe(h, 8), d)
    }

    fun write(out: OutputStream, m: Message) { out.write(encode(m)); out.flush() }

    // ───── بسته‌ی جفت کردن: نسخه (۱ بایت)، نوع (۱ بایت)، طول (۴ بایت big-endian)
    const val PAIR_VERSION = 1
    const val PAIR_SPAKE2 = 0
    const val PAIR_PEER_INFO = 1
    const val PEER_INFO_SIZE = 8192
    const val PEER_RSA_PUB_KEY = 0

    fun pairHeader(type: Int, len: Int) = byteArrayOf(PAIR_VERSION.toByte(), type.toByte(),
        (len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte())

    /** (نوع، طول) یا خطا. */
    fun readPairHeader(input: InputStream): Pair<Int, Int> {
        val h = ByteArray(6)
        try { DataInputStream(input).readFully(h) } catch (e: EOFException) { throw e }
        val ver = h[0].toInt() and 0xff
        if (ver != PAIR_VERSION) throw java.io.IOException("pairing header version $ver")
        val len = ((h[2].toInt() and 0xff) shl 24) or ((h[3].toInt() and 0xff) shl 16) or ((h[4].toInt() and 0xff) shl 8) or (h[5].toInt() and 0xff)
        if (len <= 0 || len > PEER_INFO_SIZE * 2) throw java.io.IOException("pairing payload $len")
        return (h[1].toInt() and 0xff) to len
    }

    fun peerInfo(pubKeyString: String): ByteArray {
        val out = ByteArray(PEER_INFO_SIZE)
        out[0] = PEER_RSA_PUB_KEY.toByte()
        val b = pubKeyString.toByteArray(Charsets.UTF_8)
        require(b.size < PEER_INFO_SIZE - 1)
        System.arraycopy(b, 0, out, 1, b.size)
        return out
    }

    /**
     * کلید عمومی RSA در قالب adb (۵۲۴ بایت): تعداد کلمه‌ها، n0inv = −1/n[0] mod 2³²،
     * پیمانه و R² mod n هر دو little-endian، و نما.
     */
    fun androidPubKey(k: RSAPublicKey): ByteArray {
        val n = k.modulus
        require(n.bitLength() <= 2048 && n.bitLength() > 2040) { "need 2048-bit RSA" }
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).toLong().toInt()
        val rr = BigInteger.ONE.shiftLeft(2048).modPow(BigInteger.valueOf(2), n)
        val out = ByteArray(524)
        putLe(out, 0, 64); putLe(out, 4, n0inv)
        System.arraycopy(Ed25519.leBytes(n, 256), 0, out, 8, 256)
        System.arraycopy(Ed25519.leBytes(rr, 256), 0, out, 264, 256)
        putLe(out, 520, k.publicExponent.toInt())
        return out
    }

    fun pubKeyString(k: RSAPublicKey, name: String = "velora@ir.dastyar.agent"): String =
        java.util.Base64.getEncoder().encodeToString(androidPubKey(k)) + " " + name
}
