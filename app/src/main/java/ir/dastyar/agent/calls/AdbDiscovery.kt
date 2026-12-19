package ir.dastyar.agent.calls

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** پیدا کردن سرویس‌های «اشکال‌زدایی بی‌سیم» همین گوشی با mDNS (NsdManager). */
object AdbDiscovery {
    const val PAIRING = "_adb-tls-pairing._tcp"
    const val CONNECT = "_adb-tls-connect._tcp"

    private fun ownAddresses(): Set<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.toSet()
    } catch (_: Exception) { emptySet() }

    /**
     * میزبانی که به آن وصل می‌شویم (منطق خالص، با تست واحد). توکن helper در launchCommand هرگز نباید به میزبان دیگری روی شبکه برسد:
     * فقط loopback یا یکی از نشانی‌های خود گوشی پذیرفته می‌شود. اگر نشانی‌های خود گوشی خوانده نشد، فقط 127.0.0.1
     *. null = این سرویس مال گوشی دیگری است.
     */
    internal fun acceptHost(h: InetAddress, mine: Set<InetAddress>): String? = when {
        h.isLoopbackAddress -> "127.0.0.1"
        h in mine -> if (h is Inet4Address) h.hostAddress ?: "127.0.0.1" else "127.0.0.1"
        mine.isEmpty() -> "127.0.0.1"
        else -> null
    }

    /** (host, port) سرویس روی خود این گوشی، یا null تا پایان مهلت. */
    @Suppress("DEPRECATION")
    suspend fun find(ctx: Context, type: String, timeoutMs: Long): Pair<String, Int>? {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return null
        val result = CompletableDeferred<Pair<String, Int>>()
        val mine = ownAddresses()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String?) {}
            override fun onDiscoveryStopped(t: String?) {}
            override fun onStartDiscoveryFailed(t: String?, e: Int) {}
            override fun onStopDiscoveryFailed(t: String?, e: Int) {}
            override fun onServiceLost(s: NsdServiceInfo?) {}
            override fun onServiceFound(s: NsdServiceInfo) {
                try {
                    nsd.resolveService(s, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(si: NsdServiceInfo?, e: Int) {}
                        override fun onServiceResolved(si: NsdServiceInfo) {
                            val h = si.host ?: return
                            acceptHost(h, mine)?.let { result.complete(it to si.port) }
                        }
                    })
                } catch (_: Exception) {}
            }
        }
        return try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            withTimeoutOrNull(timeoutMs) { result.await() }
        } catch (_: Exception) { null } finally {
            try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
        }
    }
}
