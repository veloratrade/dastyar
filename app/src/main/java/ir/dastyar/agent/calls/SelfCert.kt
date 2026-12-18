package ir.dastyar.agent.calls

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** ساخت گواهی خودامضای X.509 کوچک (DER دستی) برای TLS با adbd. adbd فقط کلید عمومی گواهی را با کلید جفت‌شده مقایسه می‌کند. */
object SelfCert {
    private fun len(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        n < 0x10000 -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        else -> byteArrayOf(0x83.toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    }
    fun tlv(tag: Int, body: ByteArray): ByteArray = ByteArrayOutputStream().apply { write(tag); write(len(body.size)); write(body) }.toByteArray()
    fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun int(v: BigInteger) = tlv(0x02, v.toByteArray())
    private fun oid(vararg arcs: Long): ByteArray {
        val o = ByteArrayOutputStream(); o.write((arcs[0] * 40 + arcs[1]).toInt())
        for (a in arcs.drop(2)) {
            val stack = ArrayList<Int>(); var v = a
            do { stack.add((v and 0x7f).toInt()); v = v shr 7 } while (v > 0)
            for (i in stack.indices.reversed()) o.write(stack[i] or (if (i > 0) 0x80 else 0))
        }
        return tlv(0x06, o.toByteArray())
    }
    private fun time(d: Date): ByteArray {
        val f = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(0x17, f.format(d).toByteArray(Charsets.US_ASCII))
    }

    fun create(kp: KeyPair, cn: String = "Velora", now: Long = System.currentTimeMillis()): X509Certificate {
        val algo = seq(oid(1, 2, 840, 113549, 1, 1, 11), byteArrayOf(0x05, 0x00))
        val name = seq(set(seq(oid(2, 5, 4, 3), tlv(0x0c, cn.toByteArray(Charsets.UTF_8)))))
        val tbs = seq(
            tlv(0xa0, int(BigInteger.valueOf(2))),
            int(BigInteger.valueOf(now / 1000)),
            algo, name,
            seq(time(Date(now - 86_400_000L)), time(Date(now + 3650L * 86_400_000L))),
            name,
            kp.public.encoded
        )
        val sig = Signature.getInstance("SHA256withRSA").apply { initSign(kp.private); update(tbs) }.sign()
        val der = seq(tbs, algo, tlv(0x03, byteArrayOf(0) + sig))
        return CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
    }
}
