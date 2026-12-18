package ir.dastyar.agent.calls

import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** اتصال احرازشده‌ی ولورا به فرایند helper روی 127.0.0.1. */
class HelperClient private constructor(private val sock: Socket, val info: JSONObject) : Closeable {
    private val input = DataInputStream(sock.getInputStream().buffered())
    private val out = DataOutputStream(sock.getOutputStream().buffered())
    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableFuture<JSONObject>>()
    @Volatile var onAudio: ((ByteArray) -> Unit)? = null
    @Volatile var onEvent: ((JSONObject) -> Unit)? = null
    @Volatile var onClosed: (() -> Unit)? = null
    @Volatile private var closed = false

    private val readerThread = Thread {
        try {
            while (!closed) {
                val f = HelperProtocol.read(input)
                when (f.type) {
                    HelperProtocol.T_AUDIO_DOWN -> onAudio?.invoke(f.data)
                    HelperProtocol.T_RESP -> { val o = JSONObject(String(f.data)); pending.remove(o.optInt("id"))?.complete(o) }
                    HelperProtocol.T_EVENT -> onEvent?.invoke(JSONObject(String(f.data)))
                }
            }
        } catch (_: Exception) {} finally {
            closed = true
            pending.values.forEach { it.complete(JSONObject().put("ok", false).put("error", "closed")) }
            try { onClosed?.invoke() } catch (_: Exception) {}
        }
    }.apply { isDaemon = true; name = "velora-helper-client" }

    fun request(cmd: String, extra: JSONObject = JSONObject(), timeoutMs: Long = 6000): JSONObject {
        if (closed) return JSONObject().put("ok", false).put("error", "closed")
        val id = ids.getAndIncrement()
        val fut = CompletableFuture<JSONObject>(); pending[id] = fut
        extra.put("id", id).put("cmd", cmd)
        try { HelperProtocol.write(out, HelperProtocol.T_REQ, extra.toString().toByteArray()) } catch (e: Exception) { pending.remove(id); return JSONObject().put("ok", false).put("error", e.toString()) }
        return try { fut.get(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: Exception) { pending.remove(id); JSONObject().put("ok", false).put("error", "timeout") }
    }

    fun sendAudio(pcm: ByteArray) { if (!closed) try { HelperProtocol.write(out, HelperProtocol.T_AUDIO_UP, pcm) } catch (_: Exception) {} }

    val isOpen get() = !closed

    override fun close() { closed = true; try { sock.close() } catch (_: Exception) {} }

    companion object {
        /** null = helper روشن نیست یا توکن نمی‌خواند. */
        fun connect(port: Int, tokenHex: String, timeoutMs: Int = 1500): HelperClient? {
            if (port <= 0) return null
            val token = HelperProtocol.unhex(tokenHex) ?: return null
            val s = Socket()
            return try {
                s.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                s.tcpNoDelay = true; s.soTimeout = 4000
                val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
                val ch = HelperProtocol.read(i)
                if (ch.type != HelperProtocol.T_CHALLENGE) throw java.io.IOException("no challenge")
                HelperProtocol.write(o, HelperProtocol.T_AUTH, HelperProtocol.hmac(token, ch.data))
                val ok = HelperProtocol.read(i)
                if (ok.type != HelperProtocol.T_AUTH_OK) throw java.io.IOException("auth failed")
                s.soTimeout = 0
                HelperClient(s, JSONObject(String(ok.data))).also { it.readerThread.start() }
            } catch (_: Exception) { try { s.close() } catch (_: Exception) {}; null }
        }

        fun infoOf(o: JSONObject) = HelperLifecycle.HelperInfo(o.optInt("sdk"), if (o.isNull("interceptable") || !o.has("interceptable")) null else o.optBoolean("interceptable"), o.optInt("version"), o.optInt("uid"))
    }
}
