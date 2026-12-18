package ir.dastyar.agent.calls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class AdbDiscoveryHostTest {
    private fun ip(s: String) = InetAddress.getByName(s)

    @Test fun ownIpv4Accepted() =
        assertEquals("192.168.1.20", AdbDiscovery.acceptHost(ip("192.168.1.20"), setOf(ip("192.168.1.20"), ip("127.0.0.1"))))
    @Test fun foreignHostRejected() =
        assertNull(AdbDiscovery.acceptHost(ip("192.168.1.66"), setOf(ip("192.168.1.20"))))
    @Test fun loopbackAccepted() =
        assertEquals("127.0.0.1", AdbDiscovery.acceptHost(ip("127.0.0.1"), setOf(ip("192.168.1.20"))))
    /** نشانی‌های خود گوشی خوانده نشد: میزبان روی شبکه هرگز؛ فقط 127.0.0.1 */
    @Test fun unknownOwnAddressesGoToLoopbackOnly() =
        assertEquals("127.0.0.1", AdbDiscovery.acceptHost(ip("192.168.1.66"), emptySet()))
    @Test fun ownIpv6GoesToLoopback() =
        assertEquals("127.0.0.1", AdbDiscovery.acceptHost(ip("fe80::1"), setOf(ip("fe80::1"))))
}
