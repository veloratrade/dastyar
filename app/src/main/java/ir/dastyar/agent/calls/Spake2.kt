package ir.dastyar.agent.calls

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * SPAKE2 روی edwards25519 با همان قرارهای سیم‌پیامی که adbd اندروید (BoringSSL) انتظار دارد:
 *  - نقطه‌های M و N از هش «edwards25519 point generation seed (M|N)» (مقادیر منتشرشده)،
 *  - اسکالر رمز = SHA-512(رمز) به پیمانه‌ی l، به‌اضافه‌ی مضرب‌هایی از l تا مضرب ۸ شود،
 *  - کلید خصوصی = ۸ × (تصادفی به پیمانه‌ی l)،
 *  - کلید نهایی = SHA-512 روی (اسم‌ها، پیام‌ها، نقطه‌ی مشترک، هش رمز) هر کدام با طول ۸ بایتی little-endian.
 * این فایل پیاده‌سازی مستقل از روی توضیح پروتکل است.
 */
class Spake2(private val alice: Boolean, private val myName: ByteArray, private val theirName: ByteArray, private val rnd: SecureRandom = SecureRandom()) {
    private var privateKey: BigInteger = BigInteger.ZERO
    private var passwordScalar: BigInteger = BigInteger.ZERO
    private var passwordHash: ByteArray = ByteArray(0)
    private var myMsg: ByteArray? = null

    fun generateMessage(password: ByteArray): ByteArray {
        check(myMsg == null) { "already generated" }
        val r = ByteArray(64).also { rnd.nextBytes(it) }
        privateKey = Ed25519.fromLe(r).mod(Ed25519.L).shiftLeft(3)
        passwordHash = MessageDigest.getInstance("SHA-512").digest(password)
        passwordScalar = passwordScalarOf(passwordHash)
        val p = Ed25519.mul(privateKey, Ed25519.BASE)
        val mask = Ed25519.mul(passwordScalar, if (alice) M else N)
        return Ed25519.encode(Ed25519.add(p, mask)).also { myMsg = it }
    }

    /** null = پیام طرف مقابل روی منحنی نیست. */
    fun processMessage(theirMsg: ByteArray): ByteArray? {
        val mine = myMsg ?: error("generate first")
        if (theirMsg.size != 32) return null
        val q = Ed25519.decode(theirMsg) ?: return null
        val peersMask = Ed25519.mul(passwordScalar, if (alice) N else M)
        val qExt = Ed25519.add(q, Ed25519.negate(peersMask))
        val shared = Ed25519.encode(Ed25519.mul(privateKey, qExt))
        val sha = MessageDigest.getInstance("SHA-512")
        fun upd(b: ByteArray) { sha.update(le64(b.size.toLong())); sha.update(b) }
        if (alice) { upd(myName); upd(theirName); upd(mine); upd(theirMsg) }
        else { upd(theirName); upd(myName); upd(theirMsg); upd(mine) }
        upd(shared); upd(passwordHash)
        return sha.digest()
    }

    companion object {
        val M: Ed25519.Point = Ed25519.decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))!!
        val N: Ed25519.Point = Ed25519.decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))!!

        fun passwordScalarOf(hash: ByteArray): BigInteger {
            var s = Ed25519.fromLe(hash).mod(Ed25519.L)
            if (s.testBit(0)) s = s.add(Ed25519.L)
            if (s.testBit(1)) s = s.add(Ed25519.L.shiftLeft(1))
            if (s.testBit(2)) s = s.add(Ed25519.L.shiftLeft(2))
            return s
        }

        fun le64(v: Long) = ByteArray(8) { i -> (v ushr (8 * i)).toByte() }
        fun hex(s: String) = ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }
}
