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
                            if (mine.isEmpty() || h in mine || h.isLoopbackAddress) {
                                val host = if (h is Inet4Address) h.hostAddress ?: "127.0.0.1" else "127.0.0.1"
                                result.complete(host to si.port)
                            }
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
