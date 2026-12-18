package ir.dastyar.agent.calls

import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

class PairingCryptoTest {
    private val cn = "adb pair client\u0000".toByteArray()
    private val sn = "adb pair server\u0000".toByteArray()

    @Test fun mAndNMatchPublishedBoringSslPoints() {
        assertEquals(BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232"), Spake2.M.x)
        assertEquals(BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114"), Spake2.M.y)
        assertEquals(BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424"), Spake2.N.x)
        assertEquals(BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000"), Spake2.N.y)
    }

    @Test fun basePointHasPrimeOrderAndRoundTrips() {
        assertEquals(Ed25519.IDENTITY, Ed25519.mul(Ed25519.L, Ed25519.BASE))
        // کدگذاری استاندارد نقطه‌ی پایه: 5866…66
        assertEquals("5866666666666666666666666666666666666666666666666666666666666666",
            Ed25519.encode(Ed25519.BASE).joinToString("") { "%02x".format(it) })
        val p = Ed25519.mul(BigInteger.valueOf(123456789), Ed25519.BASE)
        assertEquals(p, Ed25519.decode(Ed25519.encode(p)))
    }

    @Test fun aliceAndBobAgreeOnlyWithSamePassword() {
        val pw = "123456".toByteArray() + ByteArray(64) { it.toByte() }
        val a = Spake2(true, cn, sn); val b = Spake2(false, sn, cn)
        val ma = a.generateMessage(pw); val mb = b.generateMessage(pw)
        val ka = a.processMessage(mb)!!; val kb = b.processMessage(ma)!!
        assertEquals(64, ka.size)
        assertArrayEquals(ka, kb)
        val c = Spake2(true, cn, sn); val d = Spake2(false, sn, cn)
        val mc = c.generateMessage(pw); val md = d.generateMessage("654321".toByteArray() + ByteArray(64) { it.toByte() })
        assertFalse(c.processMessage(md)!!.contentEquals(d.processMessage(mc)!!))
    }

    @Test fun passwordScalarIsMultipleOfEightAndCongruent() {
        for (i in 0 until 20) {
            val h = java.security.MessageDigest.getInstance("SHA-512").digest(byteArrayOf(i.toByte()))
            val s = Spake2.passwordScalarOf(h)
            assertEquals(0, s.mod(BigInteger.valueOf(8)).toInt())
            assertEquals(Ed25519.fromLe(h).mod(Ed25519.L), s.mod(Ed25519.L))
            assertTrue(s.bitLength() <= 256)
        }
    }

    @Test fun invalidPeerPointRejected() {
        val a = Spake2(true, cn, sn); a.generateMessage("1".toByteArray())
        val bad = ByteArray(32) { 0xff.toByte() }.also { it[31] = 0x7f }
        assertNull(a.processMessage(bad))
        assertNull(a.processMessage(ByteArray(31)))
    }

    @Test fun hkdfRfc5869Case1() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = Spake2.hex("000102030405060708090a0b0c")
        val info = Spake2.hex("f0f1f2f3f4f5f6f7f8f9")
        val okm = Hkdf.derive(ikm, salt, info, 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.joinToString("") { "%02x".format(it) })
    }

    @Test fun cipherRoundTripWithCountersAndTamperDetection() {
        val k = ByteArray(64) { (it * 7).toByte() }
        val tx = PairingCipher(k); val rx = PairingCipher(k)
        val m1 = ByteArray(8192) { 1 }; val m2 = ByteArray(8192) { 2 }
        val c1 = tx.encrypt(m1); val c2 = tx.encrypt(m2)
        assertEquals(8192 + 16, c1.size)
        assertFalse(c1.contentEquals(tx.let { PairingCipher(k).encrypt(m2) }))
        assertArrayEquals(m1, rx.decrypt(c1)); assertArrayEquals(m2, rx.decrypt(c2))
        val rx2 = PairingCipher(k)
        val t = c1.copyOf(); t[5] = (t[5].toInt() xor 1).toByte()
        assertNull(rx2.decrypt(t))
        assertNull(PairingCipher(ByteArray(64)).decrypt(c1))
    }

    @Test fun androidPubKeyLayout() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = kp.public as RSAPublicKey
        val b = AdbWire.androidPubKey(pub)
        assertEquals(524, b.size)
        fun le(off: Int) = (0 until 4).fold(0L) { a, i -> a or ((b[off + i].toLong() and 0xff) shl (8 * i)) }
        assertEquals(64L, le(0))
        val n0inv = BigInteger.valueOf(le(4))
        val r32 = BigInteger.ONE.shiftLeft(32)
        // n * n0inv ≡ -1 (mod 2^32)
        assertEquals(r32.subtract(BigInteger.ONE), pub.modulus.multiply(n0inv).mod(r32))
        assertEquals(pub.modulus, Ed25519.fromLe(b.copyOfRange(8, 264)))
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(pub.modulus), Ed25519.fromLe(b.copyOfRange(264, 520)))
        assertEquals(65537L, le(520))
        val s = AdbWire.pubKeyString(pub)
        assertTrue(s.endsWith(" velora@ir.dastyar.agent"))
        val info = AdbWire.peerInfo(s)
        assertEquals(8192, info.size); assertEquals(0, info[0].toInt()); assertEquals(0, info[1 + s.length].toInt())
    }

    @Test fun selfSignedCertParsesAndVerifies() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val c = SelfCert.create(kp)
        c.verify(kp.public); c.checkValidity()
        assertEquals(kp.public, c.publicKey)
        assertTrue(c.subjectX500Principal.name.contains("Velora"))
    }

    @Test fun adbMessageRoundTrip() {
        val m = AdbWire.Message(AdbWire.A_OPEN, 3, 0, "shell:id\u0000".toByteArray())
        val enc = AdbWire.encode(m)
        assertEquals(24 + 9, enc.size)
        val d = AdbWire.read(enc.inputStream())
        assertEquals(AdbWire.A_OPEN, d.command); assertEquals(3, d.arg0); assertEquals("OPEN", AdbWire.name(d.command))
        assertArrayEquals(m.data, d.data)
        enc[20] = 0
        try { AdbWire.read(enc.inputStream()); fail() } catch (_: java.io.IOException) {}
        val h = AdbWire.pairHeader(AdbWire.PAIR_PEER_INFO, 8208)
        assertEquals(AdbWire.PAIR_PEER_INFO to 8208, AdbWire.readPairHeader(h.inputStream()))
    }
}
