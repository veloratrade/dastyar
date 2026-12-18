package ir.dastyar.agent.calls

import java.math.BigInteger

/**
 * حساب نقطه‌های منحنی edwards25519 (−x² + y² = 1 + d·x²·y²) با BigInteger، فقط برای SPAKE2ی جفت کردن ADB.
 * سرعت مهم نیست (چند ضرب اسکالر در هر جفت کردن)؛ درستی و سادگی مهم است. پیاده‌سازی مستقل از روی تعریف ریاضی منحنی.
 */
object Ed25519 {
    val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    /** مرتبه‌ی زیرگروه اول (l). */
    val L: BigInteger = BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))
    val D: BigInteger = BigInteger.valueOf(-121665).multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val I: BigInteger = BigInteger.valueOf(2).modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    data class Point(val x: BigInteger, val y: BigInteger)

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE)
    val BASE: Point = run {
        val y = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
        val x = recoverX(y) ?: error("base")
        Point(if (x.testBit(0)) P.subtract(x) else x, y)
    }

    private fun recoverX(y: BigInteger): BigInteger? {
        val yy = y.multiply(y).mod(P)
        val num = yy.subtract(BigInteger.ONE).mod(P)
        val den = D.multiply(yy).add(BigInteger.ONE).mod(P)
        val xx = num.multiply(den.modInverse(P)).mod(P)
        var x = xx.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P)
        if (x.multiply(x).subtract(xx).mod(P).signum() != 0) x = x.multiply(I).mod(P)
        if (x.multiply(x).subtract(xx).mod(P).signum() != 0) return null
        return x
    }

    fun isOnCurve(p: Point): Boolean {
        val xx = p.x.multiply(p.x); val yy = p.y.multiply(p.y)
        return yy.subtract(xx).subtract(BigInteger.ONE).subtract(D.multiply(xx).multiply(yy)).mod(P).signum() == 0
    }

    fun add(a: Point, b: Point): Point {
        val t = D.multiply(a.x).multiply(b.x).multiply(a.y).multiply(b.y).mod(P)
        val x = a.x.multiply(b.y).add(a.y.multiply(b.x)).multiply(BigInteger.ONE.add(t).modInverse(P)).mod(P)
        val y = a.y.multiply(b.y).add(a.x.multiply(b.x)).multiply(BigInteger.ONE.subtract(t).mod(P).modInverse(P)).mod(P)
        return Point(x, y)
    }

    fun negate(a: Point) = Point(P.subtract(a.x).mod(P), a.y)

    fun mul(k: BigInteger, p: Point): Point {
        require(k.signum() >= 0)
        var r = IDENTITY
        for (i in k.bitLength() - 1 downTo 0) {
            r = add(r, r)
            if (k.testBit(i)) r = add(r, p)
        }
        return r
    }

    /** کدگذاری استاندارد ۳۲ بایتی: y به ترتیب little-endian و بیت بالا = زوج/فرد بودن x. */
    fun encode(p: Point): ByteArray {
        val out = leBytes(p.y, 32)
        if (p.x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    fun decode(b: ByteArray): Point? {
        if (b.size != 32) return null
        val c = b.copyOf()
        val sign = (c[31].toInt() and 0x80) != 0
        c[31] = (c[31].toInt() and 0x7f).toByte()
        val y = fromLe(c)
        if (y >= P) return null
        var x = recoverX(y) ?: return null
        if (x.signum() == 0 && sign) return null
        if (x.testBit(0) != sign) x = P.subtract(x)
        val pt = Point(x, y)
        return if (isOnCurve(pt)) pt else null
    }

    fun fromLe(b: ByteArray): BigInteger = BigInteger(1, b.reversedArray())

    fun leBytes(v: BigInteger, len: Int): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(len)
        for (i in be.indices) {
            val j = be.size - 1 - i
            if (i < len) out[i] = be[j]
        }
        return out
    }
}
