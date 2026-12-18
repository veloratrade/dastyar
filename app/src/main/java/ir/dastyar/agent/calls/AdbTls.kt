package ir.dastyar.agent.calls

import android.net.ssl.SSLSockets
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/** کلید و گواهی ADB خود ولورا (یک بار ساخته و رمزگذاری‌شده نگه داشته می‌شود). */
class AdbIdentity(val key: PrivateKey, val cert: X509Certificate) {
    val publicKey get() = cert.publicKey as RSAPublicKey

    fun sslContext(): SSLContext {
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(t: String?, i: Array<out Principal>?) = arrayOf(ALIAS)
            override fun chooseClientAlias(t: Array<out String>?, i: Array<out Principal>?, s: Socket?) = ALIAS
            override fun chooseEngineClientAlias(t: Array<out String>?, i: Array<out Principal>?, e: SSLEngine?) = ALIAS
            override fun getServerAliases(t: String?, i: Array<out Principal>?) = null
            override fun chooseServerAlias(t: String?, i: Array<out Principal>?, s: Socket?) = null
            override fun getCertificateChain(a: String?) = arrayOf(cert)
            override fun getPrivateKey(a: String?) = key
        }
        // adbd گواهی خودامضا دارد و امنیت جفت کردن از SPAKE2 می‌آید (همان رفتار adb رسمی)
        val tm = object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?, s: Socket?) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?, s: Socket?) {}
            override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?, e: SSLEngine?) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?, e: SSLEngine?) {}
            override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(km), arrayOf(tm), java.security.SecureRandom()) }
    }

    fun tlsWrap(plain: Socket, host: String, port: Int): SSLSocket {
        val s = sslContext().socketFactory.createSocket(plain, host, port, true) as SSLSocket
        s.useClientMode = true
        if (s.supportedProtocols.contains("TLSv1.3")) s.enabledProtocols = arrayOf("TLSv1.3")
        s.startHandshake()
        return s
    }

    companion object {
        const val ALIAS = "velora"

        fun load(p: CallPrefs): AdbIdentity {
            if (p.adbPrivateKey.isNotBlank() && p.adbCert.isNotBlank()) try {
                val k = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(p.adbPrivateKey)))
                val c = CertificateFactory.getInstance("X.509").generateCertificate(Base64.getDecoder().decode(p.adbCert).inputStream()) as X509Certificate
                return AdbIdentity(k, c)
            } catch (_: Exception) {}
            val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val cert = SelfCert.create(kp)
            p.adbPrivateKey = Base64.getEncoder().encodeToString(kp.private.encoded)
            p.adbCert = Base64.getEncoder().encodeToString(cert.encoded)
            p.paired = false
            return AdbIdentity(kp.private, cert)
        }
    }
}

/** جفت کردن با کد ۶ رقمی (پروتکل جفت کردن ADB: TLS 1.3 + SPAKE2 + AES-GCM). */
object AdbPairing {
    class WrongCode : IOException("wrong pairing code")

    @androidx.annotation.RequiresApi(31)
    fun pair(id: AdbIdentity, host: String, port: Int, code: String) {
        Socket().use { raw ->
            raw.connect(InetSocketAddress(host, port), 8000)
            raw.soTimeout = 15000
            val tls = id.tlsWrap(raw, host, port)
            tls.use { s ->
                val ekm = SSLSockets.exportKeyingMaterial(s, "adb-label\u0000", null, 64)
                    ?: throw IOException("no keying material")
                val password = code.toByteArray(Charsets.US_ASCII) + ekm
                val spake = Spake2(true, "adb pair client\u0000".toByteArray(Charsets.US_ASCII), "adb pair server\u0000".toByteArray(Charsets.US_ASCII))
                val msg = spake.generateMessage(password)
                val out = s.outputStream; val inp = s.inputStream
                out.write(AdbWire.pairHeader(AdbWire.PAIR_SPAKE2, msg.size) + msg); out.flush()
                val (t1, n1) = AdbWire.readPairHeader(inp)
                if (t1 != AdbWire.PAIR_SPAKE2) throw IOException("unexpected packet $t1")
                val theirs = ByteArray(n1).also { DataInputStream(inp).readFully(it) }
                val key = spake.processMessage(theirs) ?: throw WrongCode()
                val cipher = PairingCipher(key)
                val enc = cipher.encrypt(AdbWire.peerInfo(AdbWire.pubKeyString(id.publicKey)))
                out.write(AdbWire.pairHeader(AdbWire.PAIR_PEER_INFO, enc.size) + enc); out.flush()
                // اگر کد اشتباه باشد، گوشی بسته‌ی ما را رمزگشایی نمی‌کند و اتصال را می‌بندد
                val (t2, n2) = try { AdbWire.readPairHeader(inp) } catch (_: EOFException) { throw WrongCode() } catch (_: java.net.SocketException) { throw WrongCode() }
                if (t2 != AdbWire.PAIR_PEER_INFO) throw IOException("unexpected packet $t2")
                val body = ByteArray(n2).also { DataInputStream(inp).readFully(it) }
                val plain = cipher.decrypt(body) ?: throw WrongCode()
                if (plain.size != AdbWire.PEER_INFO_SIZE) throw IOException("bad peer info")
            }
        }
    }
}

/** اتصال ADB روی TLS (درگاه «اشکال‌زدایی بی‌سیم») و اجرای یک فرمان shell. */
class AdbConnection private constructor(private val sock: Socket, private val input: InputStream, private val output: OutputStream) : Closeable {
    private var nextId = 1

    /** اجرای فرمان؛ خروجی متنی (تا سقف) برمی‌گردد. */
    fun shell(cmd: String, timeoutMs: Int = 15000, maxOut: Int = 64 * 1024): String {
        sock.soTimeout = timeoutMs
        val local = nextId++
        AdbWire.write(output, AdbWire.Message(AdbWire.A_OPEN, local, 0, ("shell:$cmd\u0000").toByteArray(Charsets.UTF_8)))
        val sb = StringBuilder()
        var remote = 0
        while (true) {
            val m = try { AdbWire.read(input) } catch (_: java.net.SocketTimeoutException) { break }
            when (m.command) {
                AdbWire.A_OKAY -> remote = m.arg0
                AdbWire.A_WRTE -> {
                    if (sb.length < maxOut) sb.append(String(m.data, Charsets.UTF_8))
                    AdbWire.write(output, AdbWire.Message(AdbWire.A_OKAY, local, m.arg0))
                    // فرمان راه‌اندازی بعد از چاپ نشانه منتظر نمی‌ماند
                    if (sb.contains("VELORA_LAUNCHED")) { AdbWire.write(output, AdbWire.Message(AdbWire.A_CLSE, local, m.arg0)); break }
                }
                AdbWire.A_CLSE -> { if (remote != 0) AdbWire.write(output, AdbWire.Message(AdbWire.A_CLSE, local, remote)); break }
            }
        }
        return sb.toString()
    }

    override fun close() { try { sock.close() } catch (_: Exception) {} }

    companion object {
        class NotAuthorized : IOException("device did not accept Velora's key (pair again)")

        fun open(id: AdbIdentity, host: String, port: Int): AdbConnection {
            val raw = Socket()
            try {
                raw.connect(InetSocketAddress(host, port), 6000)
                raw.soTimeout = 10000
                val o = raw.getOutputStream(); val i = raw.getInputStream()
                AdbWire.write(o, AdbWire.Message(AdbWire.A_CNXN, AdbWire.A_VERSION, AdbWire.MAX_PAYLOAD, "host::\u0000".toByteArray()))
                val first = AdbWire.read(i)
                if (first.command != AdbWire.A_STLS) throw IOException("expected STLS, got $first")
                AdbWire.write(o, AdbWire.Message(AdbWire.A_STLS, AdbWire.A_STLS_VERSION, 0))
                val tls = try { id.tlsWrap(raw, host, port) } catch (e: javax.net.ssl.SSLException) { throw NotAuthorized() }
                tls.soTimeout = 10000
                val ti = tls.inputStream; val to = tls.outputStream
                while (true) {
                    val m = try { AdbWire.read(ti) } catch (e: javax.net.ssl.SSLException) { throw NotAuthorized() } catch (e: EOFException) { throw NotAuthorized() }
                    if (m.command == AdbWire.A_CNXN) return AdbConnection(tls, ti, to)
                    if (m.command == AdbWire.A_AUTH) throw NotAuthorized()
                }
            } catch (e: Exception) { try { raw.close() } catch (_: Exception) {}; throw e }
        }
    }
}
